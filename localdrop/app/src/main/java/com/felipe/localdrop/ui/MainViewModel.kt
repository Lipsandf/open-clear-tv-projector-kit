package com.felipe.localdrop.ui

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.felipe.localdrop.model.FileCategory
import com.felipe.localdrop.model.InstalledAppItem
import com.felipe.localdrop.model.PeerDevice
import com.felipe.localdrop.model.ReceivedFile
import com.felipe.localdrop.model.TransferItemSource
import com.felipe.localdrop.model.TransferProgress
import com.felipe.localdrop.network.DiscoveryManager
import com.felipe.localdrop.network.LocalMediaHttpServer
import com.felipe.localdrop.network.SendResult
import com.felipe.localdrop.network.TransferClient
import com.felipe.localdrop.service.ScreenMirrorService
import com.felipe.localdrop.service.TransferEventBus
import com.felipe.localdrop.service.TransferForegroundService
import com.felipe.localdrop.storage.ReceivedFilesRepository
import com.felipe.localdrop.update.AppUpdater
import com.felipe.localdrop.update.AvailableAppUpdate
import com.felipe.localdrop.update.UpdateCheckResult
import com.felipe.localdrop.util.DeviceUtils
import com.felipe.localdrop.util.FileOpenHelper
import com.felipe.localdrop.util.OpenFileResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

enum class AppTab {
    HUB,
    SEND,
    RECEIVED,
    SETTINGS
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val ctx = application.applicationContext
    private val repository = ReceivedFilesRepository(ctx)
    private val discoveryManager = DiscoveryManager(ctx)
    private val transferClient = TransferClient(ctx)

    val peers: StateFlow<List<PeerDevice>> = discoveryManager.peers
    val isScanning: StateFlow<Boolean> = discoveryManager.isScanning
    val serviceRunning: StateFlow<Boolean> = TransferEventBus.serviceRunning
    val incomingProgress: StateFlow<TransferProgress?> = TransferEventBus.incomingProgress
    val mirroringPeerName: StateFlow<String?> = ScreenMirrorService.mirroringPeerName

    private val _selectedTab = MutableStateFlow(AppTab.SEND)
    val selectedTab: StateFlow<AppTab> = _selectedTab.asStateFlow()

    private val _selectedCategory = MutableStateFlow(FileCategory.ALL)
    val selectedCategory: StateFlow<FileCategory> = _selectedCategory.asStateFlow()

    private var defaultTabInitialized = false

    private val _selectedPeerId = MutableStateFlow<String?>(null)
    val selectedPeerId: StateFlow<String?> = _selectedPeerId.asStateFlow()

    private val _receivedFiles = MutableStateFlow<List<ReceivedFile>>(emptyList())
    val receivedFiles: StateFlow<List<ReceivedFile>> = _receivedFiles.asStateFlow()

    private val _sendProgress = MutableStateFlow<TransferProgress?>(null)
    val sendProgress: StateFlow<TransferProgress?> = _sendProgress.asStateFlow()

    private val _installedApps = MutableStateFlow<List<InstalledAppItem>>(emptyList())
    val installedApps: StateFlow<List<InstalledAppItem>> = _installedApps.asStateFlow()

    private val _isLoadingApps = MutableStateFlow(false)
    val isLoadingApps: StateFlow<Boolean> = _isLoadingApps.asStateFlow()

    private val _pendingSharedItems = MutableStateFlow<List<TransferItemSource>>(emptyList())
    val pendingSharedItems: StateFlow<List<TransferItemSource>> = _pendingSharedItems.asStateFlow()

    private val _pendingMediaUrl = MutableStateFlow<TransferItemSource.MediaUrl?>(null)
    val pendingMediaUrl: StateFlow<TransferItemSource.MediaUrl?> = _pendingMediaUrl.asStateFlow()

    private val _promptReceivedFile = MutableStateFlow<ReceivedFile?>(null)
    val promptReceivedFile: StateFlow<ReceivedFile?> = _promptReceivedFile.asStateFlow()

    private val _deviceName = MutableStateFlow(DeviceUtils.getDeviceName(ctx))
    val deviceName: StateFlow<String> = _deviceName.asStateFlow()

    private val _localIps = MutableStateFlow(DeviceUtils.getLocalIpAddresses())
    val localIps: StateFlow<List<String>> = _localIps.asStateFlow()

    private val _standbyEnabled = MutableStateFlow(DeviceUtils.isStandbyEnabled(ctx))
    val standbyEnabled: StateFlow<Boolean> = _standbyEnabled.asStateFlow()

    private val _dlnaEnabled = MutableStateFlow(DeviceUtils.isDlnaEnabled(ctx))
    val dlnaEnabled: StateFlow<Boolean> = _dlnaEnabled.asStateFlow()

    private var pendingMirrorPeer: PeerDevice? = null

    private val _autoStartBoot = MutableStateFlow(DeviceUtils.isAutoStartOnBoot(ctx))
    val autoStartBoot: StateFlow<Boolean> = _autoStartBoot.asStateFlow()

    private val _overlayPopupEnabled = MutableStateFlow(DeviceUtils.isOverlayPopupEnabled(ctx))
    val overlayPopupEnabled: StateFlow<Boolean> = _overlayPopupEnabled.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _availableUpdate = MutableStateFlow<AvailableAppUpdate?>(null)
    val availableUpdate: StateFlow<AvailableAppUpdate?> = _availableUpdate.asStateFlow()

    private val _isCheckingUpdate = MutableStateFlow(false)
    val isCheckingUpdate: StateFlow<Boolean> = _isCheckingUpdate.asStateFlow()

    private val _updateDownloadProgress = MutableStateFlow<Float?>(null)
    val updateDownloadProgress: StateFlow<Float?> = _updateDownloadProgress.asStateFlow()

    private val _updateBannerDismissed = MutableStateFlow(false)
    val updateBannerDismissed: StateFlow<Boolean> = _updateBannerDismissed.asStateFlow()

    private var sendJob: Job? = null

    init {
        refreshReceivedFiles()

        viewModelScope.launch {
            TransferEventBus.filesChangedEvents.collect {
                refreshReceivedFiles()
            }
        }

        viewModelScope.launch {
            TransferEventBus.fileReceivedEvents.collect { received ->
                refreshReceivedFiles()
                if (TransferEventBus.isUiForeground) {
                    _promptReceivedFile.value = received
                }
            }
        }

        viewModelScope.launch {
            peers.collect { list ->
                if (_selectedPeerId.value == null && list.isNotEmpty()) {
                    _selectedPeerId.value = list.first().id
                } else if (_selectedPeerId.value != null && list.none { it.id == _selectedPeerId.value }) {
                    _selectedPeerId.value = list.firstOrNull()?.id
                }
            }
        }
    }

    override fun onCleared() {
        discoveryManager.stopScanning()
        super.onCleared()
    }

    fun initDefaultTab(isTv: Boolean) {
        if (!defaultTabInitialized) {
            defaultTabInitialized = true
            _selectedTab.value = if (isTv) AppTab.HUB else AppTab.SEND
        }
    }

    fun selectTab(tab: AppTab) {
        _selectedTab.value = tab
        if (tab == AppTab.RECEIVED) {
            refreshReceivedFiles()
        }
    }

    fun openCategory(category: FileCategory) {
        _selectedCategory.value = category
        _selectedTab.value = AppTab.RECEIVED
        refreshReceivedFiles()
    }

    fun selectCategory(category: FileCategory) {
        _selectedCategory.value = category
    }

    fun onUiStarted() {
        discoveryManager.startScanning()
        _localIps.value = DeviceUtils.getLocalIpAddresses()
        refreshReceivedFiles()
        if (_standbyEnabled.value) {
            ensureServiceRunning()
        }
        if (AppUpdater.shouldAutoCheck(ctx) && _availableUpdate.value == null && !_isCheckingUpdate.value) {
            checkForUpdates(manual = false)
        }
    }

    fun checkForUpdates(manual: Boolean = true) {
        if (_isCheckingUpdate.value || _updateDownloadProgress.value != null) return
        _isCheckingUpdate.value = true
        viewModelScope.launch(Dispatchers.IO) {
            when (val res = AppUpdater.checkLatest(ctx)) {
                is UpdateCheckResult.Available -> {
                    _availableUpdate.value = res.update
                    _updateBannerDismissed.value = false
                    if (manual) showStatus("Atualização disponível: LocalDrop v${res.update.version}")
                }
                is UpdateCheckResult.UpToDate -> {
                    _availableUpdate.value = null
                    if (manual) showStatus("Você já está na versão mais recente.")
                }
                is UpdateCheckResult.Failed -> {
                    if (manual) showStatus("Não foi possível verificar atualizações: ${res.reason}")
                }
            }
            _isCheckingUpdate.value = false
        }
    }

    fun dismissUpdateBanner() {
        _updateBannerDismissed.value = true
    }

    fun downloadAndInstallUpdate() {
        val update = _availableUpdate.value ?: return
        if (_updateDownloadProgress.value != null) return
        _updateDownloadProgress.value = 0f
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val apkFile = AppUpdater.downloadAndVerify(ctx, update) { progress ->
                    _updateDownloadProgress.value = progress
                }
                withContext(Dispatchers.Main) {
                    _updateDownloadProgress.value = null
                    openReceivedFile(apkFile, forceChooser = false)
                }
            } catch (t: Throwable) {
                _updateDownloadProgress.value = null
                showStatus("Falha ao baixar atualização: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    fun onUiStopped() {
        discoveryManager.stopScanning()
    }

    fun ensureServiceRunning() {
        try {
            TransferForegroundService.start(ctx)
        } catch (_: Exception) {
        }
    }

    fun setStandbyEnabled(enabled: Boolean) {
        _standbyEnabled.value = enabled
        DeviceUtils.setStandbyEnabled(ctx, enabled)
        if (enabled) {
            ensureServiceRunning()
            showStatus("Modo de espera em segundo plano ativado.")
        } else {
            TransferForegroundService.stop(ctx)
            showStatus("Modo de espera em segundo plano pausado.")
        }
    }

    fun setAutoStartBoot(enabled: Boolean) {
        _autoStartBoot.value = enabled
        DeviceUtils.setAutoStartOnBoot(ctx, enabled)
    }

    fun setOverlayPopupEnabled(enabled: Boolean) {
        _overlayPopupEnabled.value = enabled
        DeviceUtils.setOverlayPopupEnabled(ctx, enabled)
    }

    fun setDlnaEnabled(enabled: Boolean) {
        _dlnaEnabled.value = enabled
        DeviceUtils.setDlnaEnabled(ctx, enabled)
        if (_standbyEnabled.value) {
            TransferForegroundService.refreshDlna(ctx)
        }
        showStatus(
            if (enabled) "Receptor DLNA / WebCast ativado em segundo plano."
            else "Receptor DLNA desativado."
        )
    }

    fun updateDeviceName(newName: String) {
        val cleaned = newName.trim()
        if (cleaned.isBlank()) return
        DeviceUtils.setDeviceName(ctx, cleaned)
        _deviceName.value = DeviceUtils.getDeviceName(ctx)
        if (_standbyEnabled.value) {
            TransferForegroundService.refreshConfig(ctx)
        }
        showStatus("Nome atualizado para ${_deviceName.value}")
    }

    fun refreshDiscovery() {
        _localIps.value = DeviceUtils.getLocalIpAddresses()
        discoveryManager.refreshNow()
    }

    fun selectPeer(peer: PeerDevice) {
        _selectedPeerId.value = peer.id
        val pendingUrl = _pendingMediaUrl.value
        if (pendingUrl != null) {
            _pendingMediaUrl.value = null
            playUrlOnPeer(peer, pendingUrl.url, pendingUrl.title, pendingUrl.mimeType)
            return
        }
        if (_pendingSharedItems.value.isNotEmpty()) {
            val items = _pendingSharedItems.value
            _pendingSharedItems.value = emptyList()
            sendItemsToPeer(peer, items)
        }
    }

    fun getSelectedPeer(): PeerDevice? {
        val id = _selectedPeerId.value ?: return peers.value.firstOrNull()
        return peers.value.firstOrNull { it.id == id }
    }

    fun addManualPeer(ip: String, name: String) {
        val cleanIp = ip.trim()
        if (cleanIp.isBlank()) return
        discoveryManager.addManualPeer(cleanIp, name)
        _selectedPeerId.value = "manual:$cleanIp"
        showStatus("Dispositivo $cleanIp adicionado.")
    }

    fun removeManualPeer(peer: PeerDevice) {
        discoveryManager.removeManualPeer(peer)
    }

    fun queueSharedUris(uris: List<Uri>) {
        viewModelScope.launch(Dispatchers.IO) {
            val items = uris.mapNotNull { resolveUriItem(it) }
            if (items.isNotEmpty()) {
                _pendingMediaUrl.value = null
                _pendingSharedItems.value = items
                _selectedTab.value = AppTab.SEND
            }
        }
    }

    fun queueSharedUrl(url: String, title: String) {
        _pendingSharedItems.value = emptyList()
        _pendingMediaUrl.value = TransferItemSource.MediaUrl(url = url, title = title, mimeType = "video/*")
        _selectedTab.value = AppTab.SEND
    }

    fun clearPendingSharedItems() {
        _pendingSharedItems.value = emptyList()
        _pendingMediaUrl.value = null
    }

    fun castPendingSharedToSelectedPeer() {
        val peer = getSelectedPeer()
        if (peer == null) {
            showStatus("Selecione ou adicione a TV de destino primeiro.")
            return
        }
        val mediaUrl = _pendingMediaUrl.value
        if (mediaUrl != null) {
            _pendingMediaUrl.value = null
            playUrlOnPeer(peer, mediaUrl.url, mediaUrl.title, mediaUrl.mimeType)
            return
        }
        val first = _pendingSharedItems.value.firstOrNull()
        if (first is TransferItemSource.ContentUri) {
            _pendingSharedItems.value = emptyList()
            castContentItemToPeer(peer, first)
        }
    }

    fun sendPendingSharedToSelectedPeer() {
        val peer = getSelectedPeer()
        if (peer == null) {
            showStatus("Selecione ou adicione o dispositivo de destino primeiro.")
            return
        }
        val items = _pendingSharedItems.value
        if (items.isNotEmpty()) {
            _pendingSharedItems.value = emptyList()
            sendItemsToPeer(peer, items)
        }
    }

    fun castMediaUriToSelectedPeer(uri: Uri) {
        val peer = getSelectedPeer()
        if (peer == null) {
            showStatus("Selecione ou adicione a TV de destino primeiro.")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val item = resolveUriItem(uri)
            if (item == null) {
                showStatus("Não foi possível ler o arquivo de mídia.")
                return@launch
            }
            castContentItemToPeer(peer, item)
        }
    }

    fun castMediaUrlToSelectedPeer(url: String, title: String = "Vídeo Web") {
        val clean = url.trim()
        if (clean.isBlank()) return
        val peer = getSelectedPeer()
        if (peer == null) {
            showStatus("Selecione ou adicione a TV de destino primeiro.")
            return
        }
        playUrlOnPeer(peer, clean, title.ifBlank { "Vídeo Web" }, "video/*")
    }

    private fun castContentItemToPeer(peer: PeerDevice, item: TransferItemSource.ContentUri) {
        val myIp = DeviceUtils.getLocalIpAddresses().firstOrNull()
        if (myIp.isNullOrBlank()) {
            showStatus("Sem IP Wi-Fi local para transmitir mídia.")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val streamUrl = LocalMediaHttpServer.hostContentUri(
                context = ctx,
                uri = Uri.parse(item.uriString),
                mimeType = item.mimeType,
                sizeBytes = item.fileSize,
                myIp = myIp
            )
            playUrlOnPeer(peer, streamUrl, item.fileName, item.mimeType)
        }
    }

    private fun playUrlOnPeer(peer: PeerDevice, url: String, title: String, mimeType: String) {
        viewModelScope.launch {
            showStatus("Iniciando reprodução em ${peer.name}...")
            val res = transferClient.playMedia(peer, url, title, mimeType)
            when (res) {
                is SendResult.Success -> showStatus("Reproduzindo em ${peer.name}!")
                is SendResult.Failure -> showStatus(res.errorMessage)
            }
        }
    }

    fun prepareScreenMirror(): Boolean {
        val peer = getSelectedPeer()
        if (peer == null) {
            showStatus("Selecione a TV/projetor de destino primeiro.")
            return false
        }
        pendingMirrorPeer = peer
        return true
    }

    fun onScreenMirrorPermissionResult(resultCode: Int, data: Intent?) {
        val peer = pendingMirrorPeer ?: getSelectedPeer()
        pendingMirrorPeer = null
        if (peer == null || resultCode != Activity.RESULT_OK || data == null) {
            showStatus("Permissão de espelhamento cancelada.")
            return
        }
        ScreenMirrorService.start(ctx, peer, resultCode, data)
        showStatus("Espelhando tela para ${peer.name}...")
    }

    fun stopScreenMirror() {
        ScreenMirrorService.stop(ctx)
        showStatus("Espelhamento encerrado.")
    }

    fun playLocalFileInBuiltInPlayer(file: ReceivedFile) {
        MediaPlayerActivity.launchMedia(
            context = ctx,
            url = Uri.fromFile(File(file.filePath)).toString(),
            title = file.fileName,
            mimeType = file.mimeType,
            senderName = file.senderName
        )
    }

    fun sendSelectedUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val target = getSelectedPeer()
        if (target == null) {
            showStatus("Selecione ou adicione um dispositivo de destino primeiro.")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            val items = uris.mapNotNull { resolveUriItem(it) }
            if (items.isEmpty()) {
                showStatus("Não foi possível ler os arquivos selecionados.")
                return@launch
            }
            sendItemsToPeer(target, items)
        }
    }

    fun sendInstalledApp(app: InstalledAppItem) {
        val target = getSelectedPeer()
        if (target == null) {
            showStatus("Selecione ou adicione um dispositivo de destino primeiro.")
            return
        }
        val cleanName = app.appName.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifBlank { app.packageName }
        val fileName = "${cleanName}_v${app.versionName}.apk"
        val item = TransferItemSource.LocalApkFile(
            filePath = app.apkPath,
            fileName = fileName,
            fileSize = app.apkSize
        )
        sendItemsToPeer(target, listOf(item))
    }

    private fun sendItemsToPeer(peer: PeerDevice, items: List<TransferItemSource>) {
        if (sendJob?.isActive == true) {
            showStatus("Já existe um envio em andamento.")
            return
        }
        sendJob = viewModelScope.launch {
            val result = transferClient.sendItems(peer, items) { progress ->
                _sendProgress.value = progress
            }
            _sendProgress.value = null
            when (result) {
                is SendResult.Success -> {
                    val count = result.filesSent
                    showStatus(
                        if (count == 1) "Arquivo enviado para ${peer.name}!"
                        else "$count arquivos enviados para ${peer.name}!"
                    )
                }
                is SendResult.Failure -> {
                    showStatus(result.errorMessage)
                }
            }
        }
    }

    fun cancelSending() {
        sendJob?.cancel()
        sendJob = null
        _sendProgress.value = null
        showStatus("Envio cancelado.")
    }

    fun loadInstalledApps(includeSystem: Boolean = false) {
        viewModelScope.launch {
            _isLoadingApps.value = true
            val loaded = withContext(Dispatchers.IO) {
                val pm = ctx.packageManager
                val apps = pm.getInstalledApplications(PackageManager.GET_META_DATA)
                apps.mapNotNull { info ->
                    val isSystem = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
                    if (!includeSystem && isSystem) return@mapNotNull null
                    val sourcePath = info.sourceDir ?: return@mapNotNull null
                    val apkFile = File(sourcePath)
                    if (!apkFile.exists() || !apkFile.canRead()) return@mapNotNull null
                    val label = pm.getApplicationLabel(info)?.toString()?.trim().orEmpty()
                        .ifBlank { info.packageName }
                    val pkgInfo = try {
                        pm.getPackageInfo(info.packageName, 0)
                    } catch (_: Exception) {
                        null
                    }
                    val icon = try {
                        pm.getApplicationIcon(info)
                    } catch (_: Exception) {
                        null
                    }
                    InstalledAppItem(
                        appName = label,
                        packageName = info.packageName,
                        versionName = pkgInfo?.versionName ?: "1.0",
                        apkPath = sourcePath,
                        apkSize = apkFile.length(),
                        isSplitApk = !info.splitSourceDirs.isNullOrEmpty(),
                        isSystemApp = isSystem,
                        icon = icon
                    )
                }.sortedBy { it.appName.lowercase() }
            }
            _installedApps.value = loaded
            _isLoadingApps.value = false
        }
    }

    fun refreshReceivedFiles() {
        viewModelScope.launch(Dispatchers.IO) {
            _receivedFiles.value = repository.listReceivedFiles()
        }
    }

    fun promptFileByPath(filePath: String, autoOpen: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            val list = repository.listReceivedFiles()
            _receivedFiles.value = list
            val target = list.firstOrNull { it.filePath == filePath } ?: return@launch
            if (autoOpen) {
                withContext(Dispatchers.Main) {
                    openReceivedFile(target, forceChooser = false)
                }
            } else {
                _selectedTab.value = AppTab.RECEIVED
                _promptReceivedFile.value = target
            }
        }
    }

    fun dismissPromptFile() {
        _promptReceivedFile.value = null
    }

    fun openReceivedFile(file: ReceivedFile, forceChooser: Boolean = false) {
        when (val result = FileOpenHelper.openFile(ctx, file, forceChooser)) {
            is OpenFileResult.Opened -> {
                _promptReceivedFile.value = null
            }
            is OpenFileResult.NeedsInstallPermission -> {
                showStatus("Permita 'Instalar apps desconhecidos' para o LocalDrop e toque novamente em Instalar.")
            }
            is OpenFileResult.Error -> {
                showStatus(result.message)
            }
        }
    }

    fun exportToDownloads(file: ReceivedFile) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = FileOpenHelper.exportToPublicDownloads(ctx, file)
            showStatus(
                if (ok) "Salvo em Downloads/LocalDrop/${file.fileName}"
                else "Não foi possível exportar para Downloads."
            )
        }
    }

    fun deleteReceivedFile(file: ReceivedFile) {
        viewModelScope.launch(Dispatchers.IO) {
            val deleted = repository.deleteFile(file.filePath)
            if (_promptReceivedFile.value?.filePath == file.filePath) {
                _promptReceivedFile.value = null
            }
            refreshReceivedFiles()
            showStatus(if (deleted) "Arquivo apagado." else "Não foi possível apagar o arquivo.")
        }
    }

    fun showStatus(message: String) {
        _statusMessage.value = message
    }

    fun clearStatus() {
        _statusMessage.value = null
    }

    private fun resolveUriItem(uri: Uri): TransferItemSource.ContentUri? {
        var name = "arquivo_${System.currentTimeMillis()}"
        var size = -1L

        try {
            ctx.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIdx >= 0) {
                        cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { name = it }
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx)
                    }
                }
            }
        } catch (_: Exception) {
        }

        if (size < 0L) {
            size = try {
                ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            } catch (_: Exception) {
                -1L
            }
        }

        if (size < 0L) {
            size = try {
                ctx.contentResolver.openInputStream(uri)?.use { stream ->
                    var count = 0L
                    val buf = ByteArray(16384)
                    while (true) {
                        val r = stream.read(buf)
                        if (r == -1) break
                        count += r
                    }
                    count
                } ?: 0L
            } catch (_: Exception) {
                0L
            }
        }

        val mime = FileOpenHelper.guessMimeType(name, ctx.contentResolver.getType(uri))
        return TransferItemSource.ContentUri(
            uriString = uri.toString(),
            fileName = name,
            fileSize = size,
            mimeType = mime
        )
    }
}
