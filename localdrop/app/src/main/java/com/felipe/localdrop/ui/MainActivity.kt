package com.felipe.localdrop.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.felipe.localdrop.service.TransferEventBus
import com.felipe.localdrop.service.TransferForegroundService
import com.felipe.localdrop.ui.theme.LocalDropTheme
import com.felipe.localdrop.util.DeviceUtils

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private var canInstallApksState by mutableStateOf(true)
    private var canDrawOverlaysState by mutableStateOf(false)

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val filePickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (!uris.isNullOrEmpty()) {
                viewModel.sendSelectedUris(uris)
            }
        }

    private val mediaCastPickerLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                viewModel.castMediaUriToSelectedPeer(uri)
            }
        }

    private val screenMirrorLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            viewModel.onScreenMirrorPermissionResult(result.resultCode, result.data)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestNotificationPermissionIfNeeded()
        val isTv = DeviceUtils.isAndroidTv(this)
        viewModel.initDefaultTab(isTv)
        handleIncomingIntent(intent)

        canInstallApksState = packageManager.canRequestPackageInstalls()
        canDrawOverlaysState = Settings.canDrawOverlays(this)

        setContent {
            LocalDropTheme(compactForTv = isTv) {
                LocalDropScreen(
                    viewModel = viewModel,
                    isTv = isTv,
                    canInstallApks = canInstallApksState,
                    canDrawOverlays = canDrawOverlaysState,
                    onPickFilesClick = {
                        filePickerLauncher.launch(arrayOf("*/*"))
                    },
                    onPickMediaToCastClick = {
                        mediaCastPickerLauncher.launch(arrayOf("video/*", "audio/*", "image/*"))
                    },
                    onStartScreenMirrorClick = {
                        if (viewModel.prepareScreenMirror()) {
                            val mpm = getSystemService(MediaProjectionManager::class.java)
                            screenMirrorLauncher.launch(mpm.createScreenCaptureIntent())
                        }
                    },
                    onOpenInstallPermissionSettings = {
                        openUnknownAppSourcesSettings()
                    },
                    onOpenOverlayPermissionSettings = {
                        openOverlayPermissionSettings()
                    },
                    onOpenBatteryOptimizationSettings = {
                        openBatteryOptimizationSettings()
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        TransferEventBus.isUiForeground = true
        viewModel.onUiStarted()
    }

    override fun onResume() {
        super.onResume()
        TransferEventBus.isUiForeground = true
        canInstallApksState = packageManager.canRequestPackageInstalls()
        canDrawOverlaysState = Settings.canDrawOverlays(this)
    }

    override fun onStop() {
        TransferEventBus.isUiForeground = false
        viewModel.onUiStopped()
        super.onStop()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return

        val notifId = intent.getIntExtra(TransferForegroundService.EXTRA_NOTIFICATION_ID, 0)
        if (notifId != 0) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(notifId)
        }

        when (intent.action) {
            TransferForegroundService.ACTION_PROMPT_RECEIVED_FILE -> {
                val path = intent.getStringExtra(TransferForegroundService.EXTRA_FILE_PATH)
                if (!path.isNullOrBlank()) {
                    viewModel.promptFileByPath(path, autoOpen = false)
                }
            }
            TransferForegroundService.ACTION_OPEN_RECEIVED_FILE -> {
                val path = intent.getStringExtra(TransferForegroundService.EXTRA_FILE_PATH)
                if (!path.isNullOrBlank()) {
                    viewModel.promptFileByPath(path, autoOpen = true)
                }
            }
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                if (uri != null) {
                    viewModel.queueSharedUris(listOf(uri))
                } else {
                    val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                    val urlMatch = Regex("""https?://\S+""").find(sharedText)?.value
                    if (urlMatch != null) {
                        val title = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().ifBlank { "Vídeo compartilhado" }
                        viewModel.queueSharedUrl(urlMatch, title)
                    }
                }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                if (!uris.isNullOrEmpty()) {
                    viewModel.queueSharedUris(uris)
                }
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun openUnknownAppSourcesSettings() {
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        } catch (_: Exception) {
        }
    }

    private fun openOverlayPermissionSettings() {
        val candidates = listOf(
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
        )
        for (candidate in candidates) {
            try {
                if (candidate.resolveActivity(packageManager) != null) {
                    startActivity(candidate)
                    return
                }
            } catch (_: Exception) {
            }
        }
        viewModel.showStatus("Abra Configurações -> Apps -> Acesso especial -> Sobrepor a outros apps -> LocalDrop.")
    }

    @SuppressLint("BatteryLife")
    private fun openBatteryOptimizationSettings() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } else {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        } catch (_: Exception) {
        }
    }
}
