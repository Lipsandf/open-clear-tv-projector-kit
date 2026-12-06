package app.libremotereceiver

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.view.KeyEvent

/**
 * Adjusts media volume with proportional steps so 0..100 devices (like HY320 projectors) respond noticeably
 * per button press instead of moving 1% at a time, while keeping 0..15 devices at 1 step per press.
 */
internal object VolumeControl {
    const val DIR_RAISE = 0
    const val DIR_LOWER = 1
    const val DIR_TOGGLE_MUTE = 2

    fun adjust(context: Context, direction: Int) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        if (direction == DIR_TOGGLE_MUTE) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
            showOemVolumeOsd(context, direction)
            return
        }

        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val step = if (max >= 50) (max / 20).coerceAtLeast(1) else 1
        if (step <= 1) {
            val adj = if (direction == DIR_RAISE) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, adj, AudioManager.FLAG_SHOW_UI)
            showOemVolumeOsd(context, direction)
            return
        }

        val current = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (direction == DIR_RAISE && audio.isStreamMute(AudioManager.STREAM_MUSIC)) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
        }
        val target = when (direction) {
            DIR_RAISE -> (current + step).coerceAtMost(max)
            DIR_LOWER -> (current - step).coerceAtLeast(0)
            else -> return
        }
        val applied = runCatching {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
            audio.getStreamVolume(AudioManager.STREAM_MUSIC) != current || target == current
        }.getOrDefault(false)

        if (!applied) {
            val adj = if (direction == DIR_RAISE) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            repeat(step - 1) {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, adj, 0)
            }
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, adj, AudioManager.FLAG_SHOW_UI)
        }
        showOemVolumeOsd(context, direction)
    }

    /**
     * Triggers and immediately updates the projector's circular Droidlogic volume dialog (`VolumeService`),
     * which only refreshes an already-open dialog when passed a `KeyEvent` extra under `"keyevent"`.
     */
    private fun showOemVolumeOsd(context: Context, direction: Int) {
        val keyCode = when (direction) {
            DIR_RAISE -> KeyEvent.KEYCODE_VOLUME_UP
            DIR_LOWER -> KeyEvent.KEYCODE_VOLUME_DOWN
            DIR_TOGGLE_MUTE -> KeyEvent.KEYCODE_VOLUME_MUTE
            else -> return
        }
        val intent = Intent("com.droidlogic.tvvolume.VolumeService").apply {
            component = ComponentName("com.droidlogic", "com.droidlogic.tvvolume.VolumeService")
            putExtra("keyevent", KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }
        runCatching { context.startService(intent) }
    }
}
