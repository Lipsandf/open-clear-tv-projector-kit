package com.felipe.localdrop.ui

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.felipe.localdrop.model.ReceivedFile
import com.felipe.localdrop.service.TransferEventBus
import com.felipe.localdrop.service.TransferForegroundService
import com.felipe.localdrop.storage.ReceivedFilesRepository
import com.felipe.localdrop.ui.theme.LocalDropTheme
import com.felipe.localdrop.util.DeviceUtils
import com.felipe.localdrop.util.FileOpenHelper
import com.felipe.localdrop.util.OpenFileResult
import java.io.File

class IncomingPromptActivity : ComponentActivity() {

    private var currentFileState by mutableStateOf<ReceivedFile?>(null)
    private var currentNotifId: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        loadFromIntent(intent)

        val isTv = DeviceUtils.isAndroidTv(this)
        setContent {
            LocalDropTheme(compactForTv = isTv) {
                val file = currentFileState
                if (file == null) {
                    LaunchedEffect(Unit) { finish() }
                } else {
                    IncomingOverlayContent(
                        file = file,
                        isTv = isTv,
                        onOpenSuggested = { handleOpen(file, forceChooser = false) },
                        onOpenWithChooser = { handleOpen(file, forceChooser = true) },
                        onDelete = { handleDelete(file) },
                        onDismissKeep = {
                            cancelNotification()
                            finish()
                        }
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        loadFromIntent(intent)
    }

    private fun loadFromIntent(intent: Intent?) {
        if (intent == null) {
            finish()
            return
        }
        currentNotifId = intent.getIntExtra(TransferForegroundService.EXTRA_NOTIFICATION_ID, 0)
        val path = intent.getStringExtra(TransferForegroundService.EXTRA_FILE_PATH)
        if (path.isNullOrBlank()) {
            finish()
            return
        }
        val repo = ReceivedFilesRepository(this)
        val fromRepo = repo.listReceivedFiles().firstOrNull { it.filePath == path }
        currentFileState = fromRepo ?: File(path).takeIf { it.exists() }?.let { f ->
            val name = intent.getStringExtra(EXTRA_FILE_NAME) ?: f.name
            val mime = intent.getStringExtra(EXTRA_MIME_TYPE) ?: FileOpenHelper.guessMimeType(name)
            val sender = intent.getStringExtra(EXTRA_SENDER_NAME) ?: "Dispositivo da rede"
            ReceivedFile(
                id = f.absolutePath,
                fileName = name,
                filePath = f.absolutePath,
                fileSize = f.length(),
                mimeType = mime,
                senderName = sender,
                receivedAtMs = f.lastModified()
            )
        }
        if (currentFileState == null) {
            finish()
        }
    }

    private fun handleOpen(file: ReceivedFile, forceChooser: Boolean) {
        cancelNotification()
        when (val result = FileOpenHelper.openFile(this, file, forceChooser)) {
            is OpenFileResult.Opened -> finish()
            is OpenFileResult.NeedsInstallPermission -> {
                Toast.makeText(
                    this,
                    "Permita 'Instalar apps desconhecidos' para o LocalDrop e toque novamente.",
                    Toast.LENGTH_LONG
                ).show()
            }
            is OpenFileResult.Error -> {
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun handleDelete(file: ReceivedFile) {
        cancelNotification()
        ReceivedFilesRepository(this).deleteFile(file.filePath)
        TransferEventBus.emitFilesChanged()
        Toast.makeText(this, "Arquivo apagado.", Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun cancelNotification() {
        if (currentNotifId != 0) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(currentNotifId)
        }
    }

    companion object {
        const val EXTRA_FILE_NAME = "extra_file_name"
        const val EXTRA_MIME_TYPE = "extra_mime_type"
        const val EXTRA_SENDER_NAME = "extra_sender_name"
    }
}

@Composable
private fun IncomingOverlayContent(
    file: ReceivedFile,
    isTv: Boolean,
    onOpenSuggested: () -> Unit,
    onOpenWithChooser: () -> Unit,
    onDelete: () -> Unit,
    onDismissKeep: () -> Unit
) {
    val primaryFocus = remember { FocusRequester() }
    val badge = FileOpenHelper.fileTypeBadge(file.fileName, file.mimeType)
    val actionLabel = FileOpenHelper.suggestedActionLabel(file.fileName, file.mimeType)

    LaunchedEffect(file.id) {
        try {
            primaryFocus.requestFocus()
        } catch (_: Exception) {
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(onClick = onDismissKeep),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .padding(16.dp)
                .widthIn(max = if (isTv) 440.dp else 400.dp)
                .fillMaxWidth()
                .clickable(enabled = false) {},
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
        ) {
            Column(
                modifier = Modifier.padding(if (isTv) 16.dp else 18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            text = "LocalDrop",
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Arquivo recebido!",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = overlayBadgeColor(badge),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.size(if (isTv) 38.dp else 42.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = badge,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = file.fileName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "De ${file.senderName} • ${DeviceUtils.formatBytes(file.fileSize)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Text(
                    text = "O que deseja fazer agora?",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                var primaryFocused by remember { mutableStateOf(false) }
                Button(
                    onClick = onOpenSuggested,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(primaryFocus)
                        .onFocusChanged { primaryFocused = it.isFocused }
                        .height(if (isTv) 40.dp else 46.dp),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    border = if (primaryFocused) BorderStroke(2.dp, Color.White) else null
                ) {
                    Text(actionLabel, fontWeight = FontWeight.Bold)
                }

                OverlayChipButton(
                    label = "Abrir com outro app...",
                    modifier = Modifier.fillMaxWidth(),
                    compact = isTv,
                    onClick = onOpenWithChooser
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OverlayChipButton(
                        label = "Apagar",
                        isDanger = true,
                        compact = isTv,
                        modifier = Modifier.weight(1f),
                        onClick = onDelete
                    )
                    OverlayChipButton(
                        label = "Manter e voltar",
                        compact = isTv,
                        modifier = Modifier.weight(1.3f),
                        onClick = onDismissKeep
                    )
                }
            }
        }
    }
}

@Composable
private fun OverlayChipButton(
    label: String,
    modifier: Modifier = Modifier,
    isDanger: Boolean = false,
    compact: Boolean = false,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val bgColor = when {
        focused && isDanger -> MaterialTheme.colorScheme.error
        focused -> Color(0xFF334155)
        isDanger -> MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val textColor = when {
        focused && isDanger -> MaterialTheme.colorScheme.onError
        focused -> Color.White
        isDanger -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = bgColor,
        border = BorderStroke(
            width = if (focused) 2.dp else 1.dp,
            color = if (focused) Color.White else if (isDanger) MaterialTheme.colorScheme.error.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outline
        )
    ) {
        Box(
            modifier = Modifier.padding(vertical = if (compact) 8.dp else 10.dp, horizontal = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = textColor,
                maxLines = 1
            )
        }
    }
}

private fun overlayBadgeColor(badge: String): Color {
    return when (badge) {
        "APK" -> Color(0xFF16A34A)
        "PDF" -> Color(0xFFDC2626)
        "IMG" -> Color(0xFF2563EB)
        "VID" -> Color(0xFF9333EA)
        "AUD" -> Color(0xFFD97706)
        else -> Color(0xFF475569)
    }
}
