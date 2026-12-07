package com.felipe.localdrop.media

import java.io.DataInputStream
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Lightweight coordinator bridging background DLNA / TCP cast triggers and the active [MediaPlayerActivity].
 * Releases heavy sockets and decoder references as soon as playback finishes.
 */
object MediaPlaybackController {

    enum class TransportState {
        STOPPED,
        TRANSITIONING,
        PLAYING,
        PAUSED_PLAYBACK
    }

    interface PlaybackListener {
        fun onCommandPlay()
        fun onCommandPause()
        fun onCommandStop()
        fun onCommandSeek(positionMs: Long)
        fun onNewMedia(url: String, title: String, mimeType: String, senderName: String)
        fun onNewMirrorSession()
    }

    @Volatile
    var currentUrl: String = ""
    @Volatile
    var currentTitle: String = ""
    @Volatile
    var currentMimeType: String = "*/*"
    @Volatile
    var transportState: TransportState = TransportState.STOPPED
    @Volatile
    var positionMs: Long = 0L
    @Volatile
    var durationMs: Long = 0L

    private val lock = Any()
    private var activeMirrorSocket: Socket? = null
    private var activeMirrorStream: DataInputStream? = null
    private var activeMirrorWidth: Int = 1280
    private var activeMirrorHeight: Int = 720
    private var activeMirrorSender: String = "Celular"

    private val listeners = CopyOnWriteArrayList<PlaybackListener>()

    fun addListener(listener: PlaybackListener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: PlaybackListener) {
        listeners.remove(listener)
    }

    fun setPendingMedia(url: String, title: String, mimeType: String, senderName: String) {
        currentUrl = url
        currentTitle = title
        currentMimeType = mimeType
        positionMs = 0L
        durationMs = 0L
        transportState = TransportState.TRANSITIONING
        listeners.forEach { it.onNewMedia(url, title, mimeType, senderName) }
    }

    fun setMirrorSession(socket: Socket, stream: DataInputStream, width: Int, height: Int, sender: String) {
        synchronized(lock) {
            runCatching { activeMirrorSocket?.close() }
            activeMirrorSocket = socket
            activeMirrorStream = stream
            activeMirrorWidth = width.coerceIn(320, 1920)
            activeMirrorHeight = height.coerceIn(240, 1920)
            activeMirrorSender = sender
        }
        transportState = TransportState.PLAYING
        listeners.forEach { it.onNewMirrorSession() }
    }

    data class MirrorSession(
        val socket: Socket,
        val stream: DataInputStream,
        val width: Int,
        val height: Int,
        val sender: String
    )

    fun consumeMirrorSession(): MirrorSession? = synchronized(lock) {
        val sock = activeMirrorSocket ?: return null
        val inp = activeMirrorStream ?: return null
        activeMirrorSocket = null
        activeMirrorStream = null
        MirrorSession(sock, inp, activeMirrorWidth, activeMirrorHeight, activeMirrorSender)
    }

    fun requestPlay() {
        listeners.forEach { it.onCommandPlay() }
    }

    fun requestPause() {
        listeners.forEach { it.onCommandPause() }
    }

    fun requestStop() {
        transportState = TransportState.STOPPED
        positionMs = 0L
        synchronized(lock) {
            runCatching { activeMirrorSocket?.close() }
            activeMirrorSocket = null
            activeMirrorStream = null
        }
        listeners.forEach { it.onCommandStop() }
    }

    fun requestSeek(posMs: Long) {
        listeners.forEach { it.onCommandSeek(posMs.coerceAtLeast(0L)) }
    }
}
