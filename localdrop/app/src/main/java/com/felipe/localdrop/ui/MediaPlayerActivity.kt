package com.felipe.localdrop.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.felipe.localdrop.media.MediaPlaybackController
import java.io.DataInputStream
import java.net.Socket
import java.net.URL
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/**
 * Full-screen player launched on demand for video/audio/image casting (DLNA or LocalDrop stream)
 * and low-latency hardware H.264 screen mirroring. All decoders and players are released immediately
 * when the user exits so standby memory remains near zero.
 */
class MediaPlayerActivity : Activity(), MediaPlaybackController.PlaybackListener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private var titleBanner: TextView? = null
    private var playerView: PlayerView? = null
    private var exoPlayer: ExoPlayer? = null
    private var imageView: ImageView? = null
    private var mirrorSurface: SurfaceView? = null

    private var mirrorThread: Thread? = null
    @Volatile
    private var mirrorRunning = false
    private var mirrorSocket: Socket? = null

    private val positionTicker = object : Runnable {
        override fun run() {
            val player = exoPlayer
            if (player != null && !isFinishing) {
                MediaPlaybackController.positionMs = player.currentPosition.coerceAtLeast(0L)
                MediaPlaybackController.durationMs = player.duration.coerceAtLeast(0L)
                mainHandler.postDelayed(this, 800L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        setContentView(root)
        MediaPlaybackController.addListener(this)
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onDestroy() {
        MediaPlaybackController.removeListener(this)
        mainHandler.removeCallbacks(positionTicker)
        releaseAllMedia()
        MediaPlaybackController.transportState = MediaPlaybackController.TransportState.STOPPED
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val player = exoPlayer
        if (player != null) {
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_RIGHT -> {
                    player.seekTo((player.currentPosition + 10_000L).coerceAtMost(player.duration.coerceAtLeast(0L)))
                    playerView?.showController()
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> {
                    player.seekTo((player.currentPosition - 10_000L).coerceAtLeast(0L))
                    playerView?.showController()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE -> {
                    if (player.isPlaying) player.pause() else player.play()
                    playerView?.showController()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    player.pause()
                    playerView?.showController()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PLAY -> {
                    player.play()
                    playerView?.showController()
                    return true
                }
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent == null) {
            finish()
            return
        }
        val mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_MEDIA
        if (mode == MODE_MIRROR) {
            startMirrorMode()
        } else {
            val url = intent.getStringExtra(EXTRA_URL).orEmpty()
            val title = intent.getStringExtra(EXTRA_TITLE).orEmpty().ifBlank { "Mídia" }
            val mime = intent.getStringExtra(EXTRA_MIME).orEmpty().ifBlank { "*/*" }
            if (url.isBlank()) {
                finish()
                return
            }
            playMediaUrl(url, title, mime)
        }
    }

    private fun playMediaUrl(url: String, title: String, mime: String) {
        stopMirrorOnly()
        if (mime.startsWith("image/")) {
            releaseExoPlayerOnly()
            showImageUrl(url, title)
            return
        }
        imageView?.visibility = View.GONE

        if (playerView == null) {
            playerView = PlayerView(this).apply {
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                useController = true
                controllerAutoShow = true
                controllerShowTimeoutMs = 3500
            }
            root.addView(playerView)
        }
        playerView?.visibility = View.VISIBLE

        val player = exoPlayer ?: ExoPlayer.Builder(this).build().also { created ->
            created.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    MediaPlaybackController.transportState = when (playbackState) {
                        Player.STATE_BUFFERING -> MediaPlaybackController.TransportState.TRANSITIONING
                        Player.STATE_READY -> if (created.isPlaying) {
                            MediaPlaybackController.TransportState.PLAYING
                        } else {
                            MediaPlaybackController.TransportState.PAUSED_PLAYBACK
                        }
                        Player.STATE_ENDED -> MediaPlaybackController.TransportState.STOPPED
                        else -> MediaPlaybackController.TransportState.STOPPED
                    }
                    if (playbackState == Player.STATE_ENDED) {
                        finish()
                    }
                }

                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    if (created.playbackState == Player.STATE_READY) {
                        MediaPlaybackController.transportState = if (isPlaying) {
                            MediaPlaybackController.TransportState.PLAYING
                        } else {
                            MediaPlaybackController.TransportState.PAUSED_PLAYBACK
                        }
                    }
                }

                override fun onPlayerError(error: PlaybackException) {
                    Toast.makeText(
                        this@MediaPlayerActivity,
                        "Não foi possível reproduzir mídia: ${error.localizedMessage ?: error.errorCodeName}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            })
            exoPlayer = created
            playerView?.player = created
        }

        player.setMediaItem(MediaItem.fromUri(url))
        player.prepare()
        player.playWhenReady = true
        showOverlayBanner("Reproduzindo: $title")
        mainHandler.removeCallbacks(positionTicker)
        mainHandler.post(positionTicker)
    }

    private fun showImageUrl(url: String, title: String) {
        playerView?.visibility = View.GONE
        val iv = imageView ?: ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
        }.also {
            imageView = it
            root.addView(it)
        }
        iv.visibility = View.VISIBLE
        showOverlayBanner(title)
        MediaPlaybackController.transportState = MediaPlaybackController.TransportState.PLAYING

        thread(name = "dlna-image-loader") {
            val bmp = runCatching {
                URL(url).openStream().use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
            mainHandler.post {
                if (!isFinishing && !isDestroyed) {
                    if (bmp != null) {
                        iv.setImageBitmap(bmp)
                    } else {
                        Toast.makeText(this, "Não foi possível abrir imagem.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun startMirrorMode() {
        releaseExoPlayerOnly()
        imageView?.visibility = View.GONE
        stopMirrorOnly()

        val session = MediaPlaybackController.consumeMirrorSession() ?: run {
            finish()
            return
        }
        mirrorSocket = session.socket

        val surfaceView = SurfaceView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        }
        mirrorSurface = surfaceView
        root.addView(surfaceView, 0)
        showOverlayBanner("Espelhando tela de ${session.sender}")

        surfaceView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                startMirrorDecoderThread(session, holder)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                stopMirrorOnly()
            }
        })
    }

    private fun startMirrorDecoderThread(session: MediaPlaybackController.MirrorSession, holder: SurfaceHolder) {
        mirrorRunning = true
        mirrorThread = thread(name = "localdrop-mirror-rx") {
            var decoder: MediaCodec? = null
            try {
                val input: DataInputStream = session.stream
                val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, session.width, session.height)
                decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC).apply {
                    configure(format, holder.surface, null, 0)
                    start()
                }

                val info = MediaCodec.BufferInfo()
                while (mirrorRunning) {
                    val len = input.readInt()
                    if (len <= 0 || len > 4 * 1024 * 1024) break
                    val flags = input.readUnsignedByte()
                    val data = ByteArray(len)
                    input.readFully(data)

                    val inIdx = decoder.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf: ByteBuffer? = decoder.getInputBuffer(inIdx)
                        buf?.clear()
                        buf?.put(data)
                        val codecFlags = when (flags) {
                            1 -> MediaCodec.BUFFER_FLAG_CODEC_CONFIG
                            2 -> MediaCodec.BUFFER_FLAG_KEY_FRAME
                            else -> 0
                        }
                        decoder.queueInputBuffer(inIdx, 0, data.size, System.nanoTime() / 1000L, codecFlags)
                    }

                    var outIdx = decoder.dequeueOutputBuffer(info, 0)
                    while (outIdx >= 0) {
                        decoder.releaseOutputBuffer(outIdx, true)
                        outIdx = decoder.dequeueOutputBuffer(info, 0)
                    }
                }
            } catch (_: Exception) {
            } finally {
                mirrorRunning = false
                runCatching { decoder?.stop() }
                runCatching { decoder?.release() }
                runCatching { session.socket.close() }
                mainHandler.post {
                    if (!isFinishing && !isDestroyed) finish()
                }
            }
        }
    }

    private fun showOverlayBanner(text: String) {
        val banner = titleBanner ?: TextView(this).apply {
            setBackgroundColor(Color.argb(170, 20, 22, 28))
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(28, 14, 28, 14)
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply {
                setMargins(32, 28, 32, 0)
            }
        }.also {
            titleBanner = it
            root.addView(it)
        }
        banner.text = text
        banner.visibility = View.VISIBLE
        mainHandler.removeCallbacks(hideBannerRunnable)
        mainHandler.postDelayed(hideBannerRunnable, 4000L)
    }

    private val hideBannerRunnable = Runnable {
        titleBanner?.visibility = View.GONE
    }

    private fun releaseExoPlayerOnly() {
        mainHandler.removeCallbacks(positionTicker)
        playerView?.player = null
        exoPlayer?.release()
        exoPlayer = null
    }

    private fun stopMirrorOnly() {
        mirrorRunning = false
        runCatching { mirrorSocket?.close() }
        mirrorSocket = null
        mirrorThread?.interrupt()
        mirrorThread = null
        mirrorSurface?.let { root.removeView(it) }
        mirrorSurface = null
    }

    private fun releaseAllMedia() {
        mainHandler.removeCallbacks(hideBannerRunnable)
        stopMirrorOnly()
        releaseExoPlayerOnly()
    }

    // MediaPlaybackController.PlaybackListener (bridged from DLNA SOAP calls)

    override fun onCommandPlay() {
        mainHandler.post { exoPlayer?.play() }
    }

    override fun onCommandPause() {
        mainHandler.post { exoPlayer?.pause() }
    }

    override fun onCommandStop() {
        mainHandler.post {
            releaseAllMedia()
            finish()
        }
    }

    override fun onCommandSeek(positionMs: Long) {
        mainHandler.post { exoPlayer?.seekTo(positionMs) }
    }

    override fun onNewMedia(url: String, title: String, mimeType: String, senderName: String) {
        mainHandler.post {
            if (!isFinishing && !isDestroyed) {
                playMediaUrl(url, title, mimeType)
            }
        }
    }

    override fun onNewMirrorSession() {
        mainHandler.post {
            if (!isFinishing && !isDestroyed) {
                startMirrorMode()
            }
        }
    }

    companion object {
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_URL = "url"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_MIME = "mime"
        private const val MODE_MEDIA = "media"
        private const val MODE_MIRROR = "mirror"

        fun launchMedia(context: Context, url: String, title: String, mimeType: String, senderName: String) {
            val intent = Intent(context, MediaPlayerActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_MEDIA)
                putExtra(EXTRA_URL, url)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_MIME, mimeType)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            context.startActivity(intent)
        }

        fun launchMirror(context: Context) {
            val intent = Intent(context, MediaPlayerActivity::class.java).apply {
                putExtra(EXTRA_MODE, MODE_MIRROR)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            context.startActivity(intent)
        }
    }
}
