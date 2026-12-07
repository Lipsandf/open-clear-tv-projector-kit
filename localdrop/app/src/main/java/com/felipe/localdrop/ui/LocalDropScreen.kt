package com.felipe.localdrop.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.felipe.localdrop.model.DeviceType
import com.felipe.localdrop.BuildConfig
import com.felipe.localdrop.model.FileCategory
import com.felipe.localdrop.model.InstalledAppItem
import com.felipe.localdrop.model.PeerDevice
import com.felipe.localdrop.model.ReceivedFile
import com.felipe.localdrop.model.TransferItemSource
import com.felipe.localdrop.model.TransferProgress
import com.felipe.localdrop.network.Protocol
import com.felipe.localdrop.update.AvailableAppUpdate
import com.felipe.localdrop.util.DeviceUtils
import com.felipe.localdrop.util.FileOpenHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LocalDropScreen(
    viewModel: MainViewModel,
    isTv: Boolean,
    canInstallApks: Boolean,
    canDrawOverlays: Boolean,
    onPickFilesClick: () -> Unit,
    onPickMediaToCastClick: () -> Unit,
    onStartScreenMirrorClick: () -> Unit,
    onOpenInstallPermissionSettings: () -> Unit,
    onOpenOverlayPermissionSettings: () -> Unit,
    onOpenBatteryOptimizationSettings: () -> Unit
) {
    val selectedTab by viewModel.selectedTab.collectAsState()
    val selectedCategory by viewModel.selectedCategory.collectAsState()
    val peers by viewModel.peers.collectAsState()
    val selectedPeerId by viewModel.selectedPeerId.collectAsState()
    val receivedFiles by viewModel.receivedFiles.collectAsState()
    val sendProgress by viewModel.sendProgress.collectAsState()
    val incomingProgress by viewModel.incomingProgress.collectAsState()
    val serviceRunning by viewModel.serviceRunning.collectAsState()
    val standbyEnabled by viewModel.standbyEnabled.collectAsState()
    val dlnaEnabled by viewModel.dlnaEnabled.collectAsState()
    val autoStartBoot by viewModel.autoStartBoot.collectAsState()
    val overlayPopupEnabled by viewModel.overlayPopupEnabled.collectAsState()
    val deviceName by viewModel.deviceName.collectAsState()
    val localIps by viewModel.localIps.collectAsState()
    val pendingSharedItems by viewModel.pendingSharedItems.collectAsState()
    val pendingMediaUrl by viewModel.pendingMediaUrl.collectAsState()
    val mirroringPeerName by viewModel.mirroringPeerName.collectAsState()
    val promptReceivedFile by viewModel.promptReceivedFile.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()
    val installedApps by viewModel.installedApps.collectAsState()
    val isLoadingApps by viewModel.isLoadingApps.collectAsState()
    val availableUpdate by viewModel.availableUpdate.collectAsState()
    val isCheckingUpdate by viewModel.isCheckingUpdate.collectAsState()
    val updateDownloadProgress by viewModel.updateDownloadProgress.collectAsState()
    val updateBannerDismissed by viewModel.updateBannerDismissed.collectAsState()

    val snackbarHostState = remember { SnackbarHostState() }
    var showAddIpDialog by remember { mutableStateOf(false) }
    var showAppPickerDialog by remember { mutableStateOf(false) }
    var showCastUrlDialog by remember { mutableStateOf(false) }
    var filePendingDelete by remember { mutableStateOf<ReceivedFile?>(null) }
    var fileOptionsTarget by remember { mutableStateOf<ReceivedFile?>(null) }

    LaunchedEffect(statusMessage) {
        val msg = statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatus()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(
                    horizontal = if (isTv) 20.dp else 14.dp,
                    vertical = if (isTv) 8.dp else 10.dp
                )
        ) {
            HeaderStatusCard(
                deviceName = deviceName,
                isTv = isTv,
                localIp = localIps.firstOrNull() ?: "Sem Wi-Fi",
                standbyActive = serviceRunning,
                standbyEnabled = standbyEnabled,
                onToggleStandby = { viewModel.setStandbyEnabled(it) }
            )

            Spacer(modifier = Modifier.height(if (isTv) 6.dp else 10.dp))

            TabSelectorRow(
                selectedTab = selectedTab,
                isTv = isTv,
                peersCount = peers.size,
                receivedCount = receivedFiles.size,
                onSelectTab = { viewModel.selectTab(it) }
            )

            val pendingUpdate = availableUpdate
            if (pendingUpdate != null && (!updateBannerDismissed || updateDownloadProgress != null)) {
                Spacer(modifier = Modifier.height(6.dp))
                UpdateAvailableBanner(
                    update = pendingUpdate,
                    downloadProgress = updateDownloadProgress,
                    compact = isTv,
                    onUpdateNow = { viewModel.downloadAndInstallUpdate() },
                    onDismiss = { viewModel.dismissUpdateBanner() }
                )
            }

            if (isTv && !canDrawOverlays && overlayPopupEnabled) {
                Spacer(modifier = Modifier.height(6.dp))
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Ative 'Sobrepor a outros apps' para abrir o aviso por cima de filmes quando chegar um arquivo.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        FocusableActionChip(
                            label = "Ativar",
                            isPrimary = true,
                            compact = true,
                            onClick = onOpenOverlayPermissionSettings
                        )
                    }
                }
            }

            val activeProgress = sendProgress ?: incomingProgress
            if (activeProgress != null && activeProgress.isActive) {
                Spacer(modifier = Modifier.height(if (isTv) 6.dp else 10.dp))
                TransferProgressCard(
                    progress = activeProgress,
                    isTv = isTv,
                    onCancel = if (activeProgress.isSending) {
                        { viewModel.cancelSending() }
                    } else null
                )
            }

            Spacer(modifier = Modifier.height(if (isTv) 6.dp else 10.dp))

            Box(modifier = Modifier.weight(1f)) {
                when (selectedTab) {
                    AppTab.HUB -> TvHubContent(
                        deviceName = deviceName,
                        localIp = localIps.firstOrNull() ?: "Sem Wi-Fi",
                        standbyEnabled = standbyEnabled,
                        standbyActive = serviceRunning,
                        dlnaEnabled = dlnaEnabled,
                        receivedFiles = receivedFiles,
                        peersCount = peers.size,
                        onOpenSend = { viewModel.selectTab(AppTab.SEND) },
                        onOpenReceived = { viewModel.openCategory(FileCategory.ALL) },
                        onOpenCategory = { cat -> viewModel.openCategory(cat) },
                        onOpenSendApp = {
                            viewModel.loadInstalledApps()
                            showAppPickerDialog = true
                        },
                        onOpenSettings = { viewModel.selectTab(AppTab.SETTINGS) }
                    )

                    AppTab.SEND -> SendTabContent(
                        isTv = isTv,
                        peers = peers,
                        selectedPeerId = selectedPeerId,
                        pendingSharedItems = pendingSharedItems,
                        pendingMediaUrl = pendingMediaUrl,
                        mirroringPeerName = mirroringPeerName,
                        onClearPendingShared = { viewModel.clearPendingSharedItems() },
                        onCastPendingShared = { viewModel.castPendingSharedToSelectedPeer() },
                        onSendPendingShared = { viewModel.sendPendingSharedToSelectedPeer() },
                        onSelectPeer = { viewModel.selectPeer(it) },
                        onRemoveManualPeer = { viewModel.removeManualPeer(it) },
                        onRefresh = { viewModel.refreshDiscovery() },
                        onAddIpClick = { showAddIpDialog = true },
                        onSendFilesClick = onPickFilesClick,
                        onSendAppClick = {
                            viewModel.loadInstalledApps()
                            showAppPickerDialog = true
                        },
                        onCastMediaClick = { showCastUrlDialog = true },
                        onScreenMirrorClick = {
                            if (mirroringPeerName != null) {
                                viewModel.stopScreenMirror()
                            } else {
                                onStartScreenMirrorClick()
                            }
                        }
                    )

                    AppTab.RECEIVED -> ReceivedTabContent(
                        isTv = isTv,
                        files = receivedFiles,
                        selectedCategory = selectedCategory,
                        onSelectCategory = { viewModel.selectCategory(it) },
                        onPlayMedia = { viewModel.playLocalFileInBuiltInPlayer(it) },
                        onOpenDirect = { viewModel.openReceivedFile(it, forceChooser = false) },
                        onMoreActions = { fileOptionsTarget = it },
                        onRequestDelete = { filePendingDelete = it }
                    )

                    AppTab.SETTINGS -> SettingsTabContent(
                        isTv = isTv,
                        deviceName = deviceName,
                        localIps = localIps,
                        standbyEnabled = standbyEnabled,
                        dlnaEnabled = dlnaEnabled,
                        autoStartBoot = autoStartBoot,
                        overlayPopupEnabled = overlayPopupEnabled,
                        canInstallApks = canInstallApks,
                        canDrawOverlays = canDrawOverlays,
                        availableUpdate = availableUpdate,
                        isCheckingUpdate = isCheckingUpdate,
                        updateDownloadProgress = updateDownloadProgress,
                        onSaveDeviceName = { viewModel.updateDeviceName(it) },
                        onToggleStandby = { viewModel.setStandbyEnabled(it) },
                        onToggleDlna = { viewModel.setDlnaEnabled(it) },
                        onToggleAutoStartBoot = { viewModel.setAutoStartBoot(it) },
                        onToggleOverlayPopup = { viewModel.setOverlayPopupEnabled(it) },
                        onCheckUpdates = { viewModel.checkForUpdates(manual = true) },
                        onInstallUpdate = { viewModel.downloadAndInstallUpdate() },
                        onOpenInstallSettings = onOpenInstallPermissionSettings,
                        onOpenOverlaySettings = onOpenOverlayPermissionSettings,
                        onOpenBatterySettings = onOpenBatteryOptimizationSettings
                    )
                }
            }
        }
    }

    if (showAddIpDialog) {
        val ipPrefix = remember(localIps) {
            val ip = localIps.firstOrNull() ?: ""
            val lastDot = ip.lastIndexOf('.')
            if (lastDot > 0) ip.substring(0, lastDot + 1) else "192.168.2."
        }
        AddIpDialog(
            initialIp = ipPrefix,
            onDismiss = { showAddIpDialog = false },
            onConfirm = { ip, name ->
                viewModel.addManualPeer(ip, name)
                showAddIpDialog = false
            }
        )
    }

    if (showCastUrlDialog) {
        CastUrlDialog(
            targetName = peers.firstOrNull { it.id == selectedPeerId }?.name ?: peers.firstOrNull()?.name ?: "TV",
            onPickLocalMedia = {
                showCastUrlDialog = false
                onPickMediaToCastClick()
            },
            onPlayUrl = { url, title ->
                showCastUrlDialog = false
                viewModel.castMediaUrlToSelectedPeer(url, title)
            },
            onDismiss = { showCastUrlDialog = false }
        )
    }

    if (showAppPickerDialog) {
        InstalledAppsPickerDialog(
            apps = installedApps,
            isLoading = isLoadingApps,
            isTv = isTv,
            onDismiss = { showAppPickerDialog = false },
            onSelectApp = { app ->
                showAppPickerDialog = false
                viewModel.sendInstalledApp(app)
            }
        )
    }

    promptReceivedFile?.let { file ->
        IncomingFileActionDialog(
            file = file,
            onOpenSuggested = { viewModel.openReceivedFile(file, forceChooser = false) },
            onOpenWithChooser = { viewModel.openReceivedFile(file, forceChooser = true) },
            onKeepInList = {
                viewModel.dismissPromptFile()
                viewModel.selectTab(AppTab.RECEIVED)
            },
            onDelete = { viewModel.deleteReceivedFile(file) }
        )
    }

    fileOptionsTarget?.let { file ->
        ReceivedFileOptionsDialog(
            file = file,
            onOpenSuggested = {
                fileOptionsTarget = null
                viewModel.openReceivedFile(file, forceChooser = false)
            },
            onOpenWithChooser = {
                fileOptionsTarget = null
                viewModel.openReceivedFile(file, forceChooser = true)
            },
            onExportDownloads = {
                fileOptionsTarget = null
                viewModel.exportToDownloads(file)
            },
            onDelete = {
                fileOptionsTarget = null
                filePendingDelete = file
            },
            onDismiss = { fileOptionsTarget = null }
        )
    }

    filePendingDelete?.let { file ->
        AlertDialog(
            onDismissRequest = { filePendingDelete = null },
            title = { Text("Apagar arquivo?") },
            text = { Text("Deseja apagar \"${file.fileName}\" permanentemente deste dispositivo?") },
            confirmButton = {
                FocusableButton(
                    label = "Apagar",
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                    onClick = {
                        viewModel.deleteReceivedFile(file)
                        filePendingDelete = null
                    }
                )
            },
            dismissButton = {
                FocusableActionChip(
                    label = "Cancelar",
                    onClick = { filePendingDelete = null }
                )
            }
        )
    }
}

@Composable
private fun FocusableActionChip(
    label: String,
    modifier: Modifier = Modifier,
    isDanger: Boolean = false,
    isPrimary: Boolean = false,
    compact: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val bgColor = when {
        focused && isDanger -> MaterialTheme.colorScheme.error
        focused && isPrimary -> MaterialTheme.colorScheme.primary
        focused -> Color(0xFF334155)
        isPrimary -> MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
        isDanger -> MaterialTheme.colorScheme.error.copy(alpha = 0.14f)
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val textColor = when {
        focused && isDanger -> MaterialTheme.colorScheme.onError
        focused && isPrimary -> MaterialTheme.colorScheme.onPrimary
        focused -> Color.White
        isDanger -> MaterialTheme.colorScheme.error
        isPrimary -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val borderColor = when {
        focused -> Color.White
        isDanger -> MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
        isPrimary -> MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
        else -> MaterialTheme.colorScheme.outline
    }

    Surface(
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = bgColor,
        border = BorderStroke(if (focused) 2.dp else 1.dp, borderColor)
    ) {
        Box(
            modifier = Modifier.padding(
                horizontal = if (compact) 10.dp else 12.dp,
                vertical = if (compact) 6.dp else 8.dp
            ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = textColor,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun FocusableButton(
    label: String,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.primary,
    contentColor: Color = MaterialTheme.colorScheme.onPrimary,
    compact: Boolean = false,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Button(
        onClick = onClick,
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .height(if (compact) 38.dp else 48.dp),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = if (compact) 12.dp else 16.dp, vertical = 4.dp),
        border = if (focused) BorderStroke(2.dp, Color.White) else null,
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor
        )
    ) {
        Text(label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun HeaderStatusCard(
    deviceName: String,
    isTv: Boolean,
    localIp: String,
    standbyActive: Boolean,
    standbyEnabled: Boolean,
    onToggleStandby: (Boolean) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(if (isTv) 12.dp else 16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (isTv) 12.dp else 16.dp,
                    vertical = if (isTv) 6.dp else 10.dp
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "LocalDrop",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = if (isTv) "TV" else "Celular",
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (isTv) {
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "$deviceName • IP: $localIp",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (!isTv) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "$deviceName • IP: $localIp",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = if (standbyActive) "Em espera" else "Pausado",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (standbyActive) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Porta ${Protocol.TCP_PORT}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(6.dp))
                Switch(
                    checked = standbyEnabled,
                    onCheckedChange = onToggleStandby,
                    modifier = if (isTv) Modifier.scale(0.8f) else Modifier
                )
            }
        }
    }
}

@Composable
private fun TabSelectorRow(
    selectedTab: AppTab,
    isTv: Boolean,
    peersCount: Int,
    receivedCount: Int,
    onSelectTab: (AppTab) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (isTv) {
            TabChipButton(
                label = "Início",
                selected = selectedTab == AppTab.HUB,
                isTv = true,
                modifier = Modifier.weight(0.85f),
                onClick = { onSelectTab(AppTab.HUB) }
            )
        }
        TabChipButton(
            label = "Enviar ($peersCount)",
            selected = selectedTab == AppTab.SEND,
            isTv = isTv,
            modifier = Modifier.weight(1f),
            onClick = { onSelectTab(AppTab.SEND) }
        )
        TabChipButton(
            label = "Histórico ($receivedCount)",
            selected = selectedTab == AppTab.RECEIVED,
            isTv = isTv,
            modifier = Modifier.weight(1f),
            onClick = { onSelectTab(AppTab.RECEIVED) }
        )
        TabChipButton(
            label = "Ajustes",
            selected = selectedTab == AppTab.SETTINGS,
            isTv = isTv,
            modifier = Modifier.weight(0.8f),
            onClick = { onSelectTab(AppTab.SETTINGS) }
        )
    }
}

@Composable
private fun TabChipButton(
    label: String,
    selected: Boolean,
    isTv: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier
            .onFocusChanged { focused = it.isFocused }
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(
            width = if (focused) 2.dp else 1.dp,
            color = if (focused) Color.White else if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        )
    ) {
        Box(
            modifier = Modifier.padding(
                vertical = if (isTv) 6.dp else 10.dp,
                horizontal = 8.dp
            ),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TransferProgressCard(
    progress: TransferProgress,
    isTv: Boolean,
    onCancel: (() -> Unit)?
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
    ) {
        Column(modifier = Modifier.padding(if (isTv) 10.dp else 14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${progress.statusMessage} (${progress.fileIndex}/${progress.totalFiles}) • ${progress.fileName}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (onCancel != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    FocusableActionChip(
                        label = "Cancelar",
                        isDanger = true,
                        compact = isTv,
                        onClick = onCancel
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { progress.fraction },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (isTv) 6.dp else 8.dp)
                    .clip(RoundedCornerShape(4.dp))
            )
            Spacer(modifier = Modifier.height(4.dp))
            val pct = (progress.fraction * 100).toInt()
            val speed = if (progress.bytesPerSecond > 0) "${DeviceUtils.formatBytes(progress.bytesPerSecond)}/s" else ""
            Text(
                text = "$pct% • ${DeviceUtils.formatBytes(progress.bytesTransferred)} / ${DeviceUtils.formatBytes(progress.totalBytes)} $speed",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun TvHubContent(
    deviceName: String,
    localIp: String,
    standbyEnabled: Boolean,
    standbyActive: Boolean,
    dlnaEnabled: Boolean,
    receivedFiles: List<ReceivedFile>,
    peersCount: Int,
    onOpenSend: () -> Unit,
    onOpenReceived: () -> Unit,
    onOpenCategory: (FileCategory) -> Unit,
    onOpenSendApp: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val dlnaSubtitle = when {
        !dlnaEnabled -> "Desativado nos ajustes"
        !standbyEnabled -> "Ative 'Em espera' nos ajustes"
        standbyActive -> "Pronto · $deviceName"
        else -> "Iniciando · $localIp"
    }
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Spacer(modifier = Modifier.height(6.dp))

        // Top hero cards: Enviar / Receber (bidirecional), DLNA / Cast, Enviar App
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HubHeroCard(
                symbol = "⇅",
                title = "Enviar / Receber",
                subtitle = "$peersCount na rede · $localIp",
                accent = Color(0xFF38BDF8),
                modifier = Modifier.weight(1.25f),
                onClick = onOpenSend
            )
            HubHeroCard(
                symbol = "▶",
                title = "DLNA / Cast",
                subtitle = dlnaSubtitle,
                accent = Color(0xFF34D399),
                modifier = Modifier.weight(1f),
                onClick = onOpenSettings
            )
            HubHeroCard(
                symbol = "APK",
                title = "Enviar App",
                subtitle = "Apps instalados",
                accent = Color(0xFFA78BFA),
                modifier = Modifier.weight(1f),
                onClick = onOpenSendApp
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Bottom 6 quick categories modeled after TV File Transfer
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FileCategory.entries.forEach { cat ->
                val count = remember(receivedFiles, cat) {
                    receivedFiles.count { matchesCategory(it, cat) }
                }
                HubCategoryTile(
                    category = cat,
                    count = count,
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenCategory(cat) }
                )
            }
        }

        Spacer(modifier = Modifier.height(4.dp))
    }
}

@Composable
private fun HubHeroCard(
    symbol: String,
    title: String,
    subtitle: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier
            .height(148.dp)
            .onFocusChanged { focused = it.isFocused }
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = if (focused) Color(0xFF1E293B) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (focused) 2.5.dp else 1.dp,
            color = if (focused) Color.White else accent.copy(alpha = 0.45f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                color = accent.copy(alpha = 0.16f),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.size(56.dp),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = symbol,
                        fontSize = if (symbol.length > 2) 15.sp else 24.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = accent
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun HubCategoryTile(
    category: FileCategory,
    count: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val (glyph, tint) = when (category) {
        FileCategory.ALL -> "📁" to Color(0xFF38BDF8)
        FileCategory.VIDEO -> "🎬" to Color(0xFFA855F7)
        FileCategory.IMAGE -> "🖼" to Color(0xFF3B82F6)
        FileCategory.AUDIO -> "🎵" to Color(0xFFF59E0B)
        FileCategory.APK -> "🤖" to Color(0xFF22C55E)
        FileCategory.DOCUMENT -> "📄" to Color(0xFFEF4444)
    }
    Surface(
        modifier = modifier
            .height(92.dp)
            .onFocusChanged { focused = it.isFocused }
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (focused) Color(0xFF1E293B) else MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = if (focused) 2.dp else 1.dp,
            color = if (focused) Color.White else MaterialTheme.colorScheme.outline
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(text = glyph, fontSize = 22.sp)
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = category.label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = tint,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "$count",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SendTabContent(
    isTv: Boolean,
    peers: List<PeerDevice>,
    selectedPeerId: String?,
    pendingSharedItems: List<TransferItemSource>,
    pendingMediaUrl: TransferItemSource.MediaUrl?,
    mirroringPeerName: String?,
    onClearPendingShared: () -> Unit,
    onCastPendingShared: () -> Unit,
    onSendPendingShared: () -> Unit,
    onSelectPeer: (PeerDevice) -> Unit,
    onRemoveManualPeer: (PeerDevice) -> Unit,
    onRefresh: () -> Unit,
    onAddIpClick: () -> Unit,
    onSendFilesClick: () -> Unit,
    onSendAppClick: () -> Unit,
    onCastMediaClick: () -> Unit,
    onScreenMirrorClick: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (pendingMediaUrl != null || pendingSharedItems.isNotEmpty()) {
            val firstMediaLike = pendingSharedItems.firstOrNull()?.let { item ->
                item is TransferItemSource.ContentUri && (
                    item.mimeType.startsWith("video/") ||
                        item.mimeType.startsWith("audio/") ||
                        item.mimeType.startsWith("image/")
                    )
            } == true
            val canCast = pendingMediaUrl != null || firstMediaLike
            val labelText = when {
                pendingMediaUrl != null -> "Link pronto: ${pendingMediaUrl.title}"
                else -> "${pendingSharedItems.size} arquivo(s) prontos!"
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = labelText,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        FocusableActionChip(label = "Cancelar", isDanger = true, compact = true, onClick = onClearPendingShared)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (canCast) {
                            FocusableButton(
                                label = "▶ Reproduzir na TV",
                                compact = true,
                                modifier = Modifier.weight(1f),
                                onClick = onCastPendingShared
                            )
                        }
                        if (pendingSharedItems.isNotEmpty()) {
                            FocusableButton(
                                label = "Enviar arquivo",
                                compact = true,
                                containerColor = MaterialTheme.colorScheme.secondary,
                                contentColor = MaterialTheme.colorScheme.onSecondary,
                                modifier = Modifier.weight(1f),
                                onClick = onSendPendingShared
                            )
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "Dispositivos próximos",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FocusableActionChip(label = "Buscar", compact = isTv, onClick = onRefresh)
                FocusableActionChip(label = "+ IP", isPrimary = true, compact = isTv, onClick = onAddIpClick)
            }
        }

        Spacer(modifier = Modifier.height(if (isTv) 6.dp else 8.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(if (isTv) 6.dp else 8.dp)
        ) {
            if (peers.isEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(modifier = Modifier.padding(if (isTv) 12.dp else 16.dp)) {
                            Text(
                                text = "Procurando dispositivos na mesma rede Wi-Fi...",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Abra o LocalDrop (ou deixe em modo espera) no outro aparelho. Se preferir, toque em '+ IP' e informe o IP.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(peers, key = { it.id }) { peer ->
                    PeerDeviceCard(
                        peer = peer,
                        isTv = isTv,
                        selected = peer.id == selectedPeerId,
                        onClick = { onSelectPeer(peer) },
                        onRemove = if (peer.isManual) {
                            { onRemoveManualPeer(peer) }
                        } else null
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(if (isTv) 6.dp else 10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FocusableButton(
                label = "Enviar Arquivos",
                compact = isTv,
                modifier = Modifier.weight(1f),
                onClick = onSendFilesClick
            )
            FocusableButton(
                label = "Enviar App (APK)",
                compact = isTv,
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = MaterialTheme.colorScheme.onSecondary,
                modifier = Modifier.weight(1f),
                onClick = onSendAppClick
            )
        }
        if (!isTv) {
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FocusableButton(
                    label = "▶ Transmitir Mídia / Link",
                    compact = false,
                    containerColor = Color(0xFF0F766E),
                    contentColor = Color.White,
                    modifier = Modifier.weight(1f),
                    onClick = onCastMediaClick
                )
                FocusableButton(
                    label = if (mirroringPeerName != null) "⏹ Parar Espelhamento" else "📺 Espelhar Tela",
                    compact = false,
                    containerColor = if (mirroringPeerName != null) MaterialTheme.colorScheme.error else Color(0xFF4338CA),
                    contentColor = Color.White,
                    modifier = Modifier.weight(1f),
                    onClick = onScreenMirrorClick
                )
            }
        }
    }
}

@Composable
private fun PeerDeviceCard(
    peer: PeerDevice,
    isTv: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onRemove: (() -> Unit)?
) {
    var rowFocused by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surface
            }
        ),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(if (isTv) 6.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left focusable/clickable target kept separate from sibling Remove button so TV D-Pad works cleanly
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .onFocusChanged { rowFocused = it.isFocused }
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onClick),
                shape = RoundedCornerShape(10.dp),
                color = if (rowFocused) Color(0xFF1E293B) else Color.Transparent,
                border = if (rowFocused) BorderStroke(2.dp, Color.White) else null
            ) {
                Row(
                    modifier = Modifier.padding(if (isTv) 6.dp else 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = if (peer.deviceType == DeviceType.TV) Color(0xFF1D4ED8) else Color(0xFF0F766E),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.size(if (isTv) 32.dp else 42.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = if (peer.deviceType == DeviceType.TV) "TV" else "CEL",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = peer.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${peer.host}:${peer.port} • ${if (peer.isManual) "IP salvo" else "Descoberto na rede"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (selected) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.primary,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "Destino",
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            if (onRemove != null) {
                Spacer(modifier = Modifier.width(8.dp))
                FocusableActionChip(
                    label = "Remover",
                    isDanger = true,
                    compact = isTv,
                    onClick = onRemove
                )
            }
        }
    }
}

@Composable
private fun ReceivedTabContent(
    isTv: Boolean,
    files: List<ReceivedFile>,
    selectedCategory: FileCategory,
    onSelectCategory: (FileCategory) -> Unit,
    onPlayMedia: (ReceivedFile) -> Unit,
    onOpenDirect: (ReceivedFile) -> Unit,
    onMoreActions: (ReceivedFile) -> Unit,
    onRequestDelete: (ReceivedFile) -> Unit
) {
    val filtered = remember(files, selectedCategory) {
        files.filter { matchesCategory(it, selectedCategory) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(FileCategory.entries) { cat ->
                val active = cat == selectedCategory
                FocusableActionChip(
                    label = cat.label,
                    isPrimary = active,
                    compact = true,
                    onClick = { onSelectCategory(cat) }
                )
            }
        }

        Spacer(modifier = Modifier.height(if (isTv) 6.dp else 8.dp))

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (files.isEmpty()) {
                        "Nenhum arquivo recebido ainda.\nOs arquivos e APKs recebidos aparecerão aqui."
                    } else {
                        "Nenhum arquivo na categoria ${selectedCategory.label}."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
            }
            return
        }

        val formatter = remember { SimpleDateFormat("dd/MM HH:mm", Locale.getDefault()) }

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(if (isTv) 6.dp else 8.dp)
        ) {
            items(filtered, key = { it.id }) { file ->
                var mainFocused by remember { mutableStateOf(false) }
                val badge = FileOpenHelper.fileTypeBadge(file.fileName, file.mimeType)
                val actionLabel = FileOpenHelper.suggestedActionLabel(file.fileName, file.mimeType)
                val isMediaPlayable = badge == "VID" || badge == "AUD" || badge == "IMG"
                val dateText = formatter.format(Date(file.receivedAtMs))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(if (isTv) 6.dp else 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            modifier = Modifier
                                .weight(1f)
                                .onFocusChanged { mainFocused = it.isFocused }
                                .clip(RoundedCornerShape(10.dp))
                                .clickable {
                                    if (isTv && isMediaPlayable) onPlayMedia(file) else onOpenDirect(file)
                                },
                            shape = RoundedCornerShape(10.dp),
                            color = if (mainFocused) Color(0xFF1E293B) else Color.Transparent,
                            border = if (mainFocused) BorderStroke(2.dp, Color.White) else null
                        ) {
                            Row(
                                modifier = Modifier.padding(if (isTv) 6.dp else 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    color = badgeColor(badge),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.size(if (isTv) 34.dp else 42.dp)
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
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${DeviceUtils.formatBytes(file.fileSize)} • De ${file.senderName} • $dateText",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (isTv && isMediaPlayable) "▶ Reproduzir aqui" else actionLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        if (isMediaPlayable && !isTv) {
                            Spacer(modifier = Modifier.width(6.dp))
                            FocusableActionChip(
                                label = "▶ Tocar",
                                isPrimary = true,
                                compact = isTv,
                                onClick = { onPlayMedia(file) }
                            )
                        }

                        Spacer(modifier = Modifier.width(6.dp))

                        FocusableActionChip(
                            label = "Abrir com",
                            compact = isTv,
                            onClick = { onMoreActions(file) }
                        )

                        Spacer(modifier = Modifier.width(6.dp))

                        FocusableActionChip(
                            label = "Apagar",
                            isDanger = true,
                            compact = isTv,
                            onClick = { onRequestDelete(file) }
                        )
                    }
                }
            }
        }
    }
}

private fun matchesCategory(file: ReceivedFile, cat: FileCategory): Boolean {
    if (cat == FileCategory.ALL) return true
    val badge = FileOpenHelper.fileTypeBadge(file.fileName, file.mimeType)
    return when (cat) {
        FileCategory.ALL -> true
        FileCategory.VIDEO -> badge == "VID"
        FileCategory.IMAGE -> badge == "IMG"
        FileCategory.AUDIO -> badge == "AUD"
        FileCategory.APK -> badge == "APK"
        FileCategory.DOCUMENT -> badge != "VID" && badge != "IMG" && badge != "AUD" && badge != "APK"
    }
}

@Composable
private fun SettingsTabContent(
    isTv: Boolean,
    deviceName: String,
    localIps: List<String>,
    standbyEnabled: Boolean,
    dlnaEnabled: Boolean,
    autoStartBoot: Boolean,
    overlayPopupEnabled: Boolean,
    canInstallApks: Boolean,
    canDrawOverlays: Boolean,
    availableUpdate: AvailableAppUpdate?,
    isCheckingUpdate: Boolean,
    updateDownloadProgress: Float?,
    onSaveDeviceName: (String) -> Unit,
    onToggleStandby: (Boolean) -> Unit,
    onToggleDlna: (Boolean) -> Unit,
    onToggleAutoStartBoot: (Boolean) -> Unit,
    onToggleOverlayPopup: (Boolean) -> Unit,
    onCheckUpdates: () -> Unit,
    onInstallUpdate: () -> Unit,
    onOpenInstallSettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit,
    onOpenBatterySettings: () -> Unit
) {
    var nameInput by remember(deviceName) { mutableStateOf(deviceName) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(if (isTv) 8.dp else 12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(if (isTv) 10.dp else 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Atualizações (GitHub Releases)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = when {
                            updateDownloadProgress != null -> "Baixando atualização (${(updateDownloadProgress * 100).toInt()}%)..."
                            availableUpdate != null -> "Versão atual: v${BuildConfig.VERSION_NAME} · Nova versão v${availableUpdate.version} disponível"
                            isCheckingUpdate -> "Versão atual: v${BuildConfig.VERSION_NAME} · Verificando..."
                            else -> "Versão atual: v${BuildConfig.VERSION_NAME} · Repositório open-clear-tv-projector-kit"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (availableUpdate != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (updateDownloadProgress != null) {
                        LinearProgressIndicator(
                            progress = { updateDownloadProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FocusableActionChip(
                                label = if (isCheckingUpdate) "Verificando..." else "Verificar atualização",
                                compact = isTv,
                                enabled = !isCheckingUpdate,
                                onClick = onCheckUpdates
                            )
                            if (availableUpdate != null) {
                                FocusableButton(
                                    label = "Atualizar v${availableUpdate.version}",
                                    compact = isTv,
                                    onClick = onInstallUpdate
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(if (isTv) 10.dp else 14.dp)) {
                    Text("Identificação deste dispositivo", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text("Nome visível na rede") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "IPs locais: ${localIps.joinToString(", ").ifBlank { "Nenhum" }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        FocusableButton(
                            label = "Salvar",
                            compact = isTv,
                            onClick = { onSaveDeviceName(nameInput) }
                        )
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(modifier = Modifier.padding(if (isTv) 10.dp else 14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Modo espera em segundo plano", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "Mantém o receptor passivo ativo com consumo mínimo de bateria e notifica quando chegar arquivo.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = standbyEnabled,
                            onCheckedChange = onToggleStandby,
                            modifier = if (isTv) Modifier.scale(0.85f) else Modifier
                        )
                    }
                    Spacer(modifier = Modifier.height(if (isTv) 8.dp else 12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Receptor DLNA / WebCast em segundo plano", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "Anuncia 'LocalDrop ($deviceName)' via DLNA para apps como Web Video Caster, VLC e BubbleUPnP sem consumir CPU parado.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = dlnaEnabled,
                            onCheckedChange = onToggleDlna,
                            modifier = if (isTv) Modifier.scale(0.85f) else Modifier
                        )
                    }
                    Spacer(modifier = Modifier.height(if (isTv) 8.dp else 12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Iniciar ao ligar o aparelho", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "Recomendado na Android TV para receber APKs sem precisar abrir o app.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = autoStartBoot,
                            onCheckedChange = onToggleAutoStartBoot,
                            modifier = if (isTv) Modifier.scale(0.85f) else Modifier
                        )
                    }
                    Spacer(modifier = Modifier.height(if (isTv) 8.dp else 12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Receptor DLNA / WebCast em segundo plano", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "Anuncia 'LocalDrop ($deviceName)' via DLNA para apps como Web Video Caster, VLC e BubbleUPnP sem consumir CPU parado.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = dlnaEnabled,
                            onCheckedChange = onToggleDlna,
                            modifier = if (isTv) Modifier.scale(0.85f) else Modifier
                        )
                    }
                    Spacer(modifier = Modifier.height(if (isTv) 8.dp else 12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Abrir aviso sobre outros apps", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "Mostra a janela de ação por cima de filmes/apps assim que um arquivo chega.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = overlayPopupEnabled,
                            onCheckedChange = onToggleOverlayPopup,
                            modifier = if (isTv) Modifier.scale(0.85f) else Modifier
                        )
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(if (isTv) 10.dp else 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("Permissões úteis", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Sobrepor a outros apps (Popup na TV)", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = if (canDrawOverlays) "Permitido" else "Toque para liberar janela sobre filmes",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (canDrawOverlays) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
                            )
                        }
                        FocusableActionChip(label = "Configurar", compact = isTv, onClick = onOpenOverlaySettings)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Instalar aplicativos (APKs)", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = if (canInstallApks) "Permitido" else "Toque para autorizar fontes desconhecidas",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (canInstallApks) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
                            )
                        }
                        FocusableActionChip(label = "Configurar", compact = isTv, onClick = onOpenInstallSettings)
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Otimização de bateria", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                text = "Evita que o sistema encerre o modo espera após horas inativo.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        FocusableActionChip(label = "Ajustar", compact = isTv, onClick = onOpenBatterySettings)
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateAvailableBanner(
    update: AvailableAppUpdate,
    downloadProgress: Float?,
    compact: Boolean,
    onUpdateNow: () -> Unit,
    onDismiss: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = if (compact) 10.dp else 12.dp, vertical = if (compact) 6.dp else 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (downloadProgress != null) {
                        "Baixando LocalDrop v${update.version} (${(downloadProgress * 100).toInt()}%)..."
                    } else {
                        "Atualização disponível: LocalDrop v${update.version}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.weight(1f)
                )
                if (downloadProgress == null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    FocusableActionChip(label = "Depois", compact = true, onClick = onDismiss)
                    Spacer(modifier = Modifier.width(6.dp))
                    FocusableActionChip(label = "Atualizar", isPrimary = true, compact = true, onClick = onUpdateNow)
                }
            }
            if (downloadProgress != null) {
                LinearProgressIndicator(
                    progress = { downloadProgress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun IncomingFileActionDialog(
    file: ReceivedFile,
    onOpenSuggested: () -> Unit,
    onOpenWithChooser: () -> Unit,
    onKeepInList: () -> Unit,
    onDelete: () -> Unit
) {
    val actionLabel = FileOpenHelper.suggestedActionLabel(file.fileName, file.mimeType)
    AlertDialog(
        onDismissRequest = onKeepInList,
        title = { Text("Arquivo recebido!") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = file.fileName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Enviado por: ${file.senderName}\nTamanho: ${DeviceUtils.formatBytes(file.fileSize)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text("O que deseja fazer com este arquivo?")
            }
        },
        confirmButton = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FocusableButton(
                    label = actionLabel,
                    compact = true,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenSuggested
                )
                FocusableActionChip(
                    label = "Abrir com outro app...",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenWithChooser
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    FocusableActionChip(label = "Apagar", isDanger = true, compact = true, onClick = onDelete)
                    FocusableActionChip(label = "Manter na lista", compact = true, onClick = onKeepInList)
                }
            }
        }
    )
}

@Composable
private fun ReceivedFileOptionsDialog(
    file: ReceivedFile,
    onOpenSuggested: () -> Unit,
    onOpenWithChooser: () -> Unit,
    onExportDownloads: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val actionLabel = FileOpenHelper.suggestedActionLabel(file.fileName, file.mimeType)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = file.fileName,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FocusableButton(
                    label = actionLabel,
                    compact = true,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenSuggested
                )
                FocusableActionChip(
                    label = "Escolher app (Abrir com...)",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onOpenWithChooser
                )
                FocusableActionChip(
                    label = "Salvar cópia em Downloads",
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onExportDownloads
                )
                FocusableActionChip(
                    label = "Apagar arquivo",
                    isDanger = true,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onDelete
                )
            }
        },
        confirmButton = {
            FocusableActionChip(label = "Fechar", compact = true, onClick = onDismiss)
        }
    )
}

@Composable
private fun AddIpDialog(
    initialIp: String,
    onDismiss: () -> Unit,
    onConfirm: (String, String) -> Unit
) {
    var ip by remember { mutableStateOf(initialIp) }
    var name by remember { mutableStateOf("Minha Android TV") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Adicionar dispositivo por IP") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = ip,
                    onValueChange = { ip = it },
                    label = { Text("Endereço IP (ex.: 192.168.2.50)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Apelido (opcional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            FocusableButton(label = "Adicionar", compact = true, onClick = { onConfirm(ip, name) })
        },
        dismissButton = {
            FocusableActionChip(label = "Cancelar", compact = true, onClick = onDismiss)
        }
    )
}

@Composable
private fun InstalledAppsPickerDialog(
    apps: List<InstalledAppItem>,
    isLoading: Boolean,
    isTv: Boolean,
    onDismiss: () -> Unit,
    onSelectApp: (InstalledAppItem) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(apps, query) {
        if (query.isBlank()) apps
        else apps.filter {
            it.appName.contains(query, ignoreCase = true) ||
                it.packageName.contains(query, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Enviar aplicativo instalado") },
        text = {
            Column(modifier = Modifier.height(if (isTv) 260.dp else 380.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Buscar app...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(8.dp))
                if (isLoading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(filtered, key = { it.packageName }) { app ->
                            var itemFocused by remember { mutableStateOf(false) }
                            val bitmap = remember(app.packageName) {
                                app.icon?.let { drawableToBitmap(it, 64) }
                            }
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .onFocusChanged { itemFocused = it.isFocused }
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onSelectApp(app) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (itemFocused) Color(0xFF334155) else MaterialTheme.colorScheme.surfaceVariant,
                                border = if (itemFocused) BorderStroke(2.dp, Color.White) else null
                            ) {
                                Row(
                                    modifier = Modifier.padding(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (bitmap != null) {
                                        Image(
                                            bitmap = bitmap.asImageBitmap(),
                                            contentDescription = app.appName,
                                            modifier = Modifier.size(if (isTv) 28.dp else 36.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = app.appName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${DeviceUtils.formatBytes(app.apkSize)} • v${app.versionName}" +
                                                if (app.isSplitApk) " (base APK)" else "",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            FocusableActionChip(label = "Fechar", compact = true, onClick = onDismiss)
        }
    )
}

@Composable
private fun CastUrlDialog(
    targetName: String,
    onPickLocalMedia: () -> Unit,
    onPlayUrl: (String, String) -> Unit,
    onDismiss: () -> Unit
) {
    var urlInput by remember { mutableStateOf("") }
    var titleInput by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Transmitir para $targetName") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FocusableButton(
                    label = "Escolher vídeo / foto do celular",
                    compact = true,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onPickLocalMedia
                )
                Text(
                    text = "Ou cole um link direto (.mp4 / .m3u8):",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = { urlInput = it },
                    label = { Text("URL do vídeo / stream") },
                    placeholder = { Text("https://.../video.mp4") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = titleInput,
                    onValueChange = { titleInput = it },
                    label = { Text("Título (opcional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            FocusableButton(
                label = "▶ Reproduzir",
                compact = true,
                onClick = { onPlayUrl(urlInput, titleInput) }
            )
        },
        dismissButton = {
            FocusableActionChip(label = "Cancelar", compact = true, onClick = onDismiss)
        }
    )
}

private fun badgeColor(badge: String): Color {
    return when (badge) {
        "APK" -> Color(0xFF16A34A)
        "PDF" -> Color(0xFFDC2626)
        "IMG" -> Color(0xFF2563EB)
        "VID" -> Color(0xFF9333EA)
        "AUD" -> Color(0xFFD97706)
        else -> Color(0xFF475569)
    }
}

private fun drawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap {
    val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bmp
}
