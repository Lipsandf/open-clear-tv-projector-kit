package com.felipe.localdrop.service

import com.felipe.localdrop.model.ReceivedFile
import com.felipe.localdrop.model.TransferProgress
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

object TransferEventBus {
    private val _serviceRunning = MutableStateFlow(false)
    val serviceRunning: StateFlow<Boolean> = _serviceRunning.asStateFlow()

    private val _incomingProgress = MutableStateFlow<TransferProgress?>(null)
    val incomingProgress: StateFlow<TransferProgress?> = _incomingProgress.asStateFlow()

    private val _fileReceivedEvents = MutableSharedFlow<ReceivedFile>(extraBufferCapacity = 16)
    val fileReceivedEvents: SharedFlow<ReceivedFile> = _fileReceivedEvents.asSharedFlow()

    private val _filesChangedEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val filesChangedEvents: SharedFlow<Unit> = _filesChangedEvents.asSharedFlow()

    @Volatile
    var isUiForeground: Boolean = false

    fun setServiceRunning(running: Boolean) {
        _serviceRunning.value = running
    }

    fun updateIncomingProgress(progress: TransferProgress?) {
        _incomingProgress.value = progress
    }

    fun emitFileReceived(file: ReceivedFile) {
        _fileReceivedEvents.tryEmit(file)
        _filesChangedEvents.tryEmit(Unit)
    }

    fun emitFilesChanged() {
        _filesChangedEvents.tryEmit(Unit)
    }
}
