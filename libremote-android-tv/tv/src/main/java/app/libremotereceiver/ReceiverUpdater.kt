package app.libremotereceiver

import android.app.Activity
import android.app.AlertDialog
import android.text.format.Formatter
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * Checks the repository's latest GitHub Release so the TV/projector can update Libremote Receiver directly
 * even without pushing the APK from a paired phone.
 */
object ReceiverUpdater {

    private data class ReleaseApk(
        val version: String,
        val versionCode: Long,
        val notes: String,
        val url: String,
        val size: Long,
        val sha256: String?,
    )

    private val ASSET_NAME = Regex("""libremote-receiver-(\d+\.\d+\.\d+)\.apk""", RegexOption.IGNORE_CASE)
    private const val MAX_APK_BYTES = 30L * 1024 * 1024

    fun checkNow(activity: Activity) {
        Toast.makeText(activity, R.string.receiver_checking_update, Toast.LENGTH_SHORT).show()
        thread(name = "receiver-self-update") {
            val result = runCatching { fetchLatest() }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                result.onSuccess { release ->
                    if (release != null && release.versionCode > BuildConfig.VERSION_CODE) {
                        confirmUpdate(activity, release)
                    } else {
                        Toast.makeText(
                            activity,
                            activity.getString(R.string.receiver_up_to_date, BuildConfig.VERSION_NAME),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }.onFailure { err ->
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.receiver_update_check_failed, err.message ?: err.javaClass.simpleName),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    private fun confirmUpdate(activity: Activity, release: ReleaseApk) {
        val size = Formatter.formatShortFileSize(activity, release.size.coerceAtLeast(0))
        val msg = listOf(release.notes, activity.getString(R.string.receiver_update_size, size))
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
        AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.receiver_update_found_title, release.version))
            .setMessage(msg)
            .setPositiveButton(R.string.receiver_update_install) { _, _ -> downloadAndInstall(activity, release) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun downloadAndInstall(activity: Activity, release: ReleaseApk) {
        Toast.makeText(activity, activity.getString(R.string.receiver_downloading_update, release.version), Toast.LENGTH_SHORT).show()
        thread(name = "receiver-download-update") {
            val result = runCatching {
                val apk = downloadApk(activity, release)
                try {
                    SelfUpdate.verifyUpdate(activity, apk)
                    apk
                } catch (t: Throwable) {
                    apk.delete()
                    throw t
                }
            }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                result.onSuccess { apk ->
                    val file = ReceivedFile(
                        FilesProvider.updateUri(activity),
                        apk.name,
                        apk.length(),
                        APK_TYPE,
                        System.currentTimeMillis(),
                        apk,
                    )
                    Downloads.open(activity, file)
                }.onFailure { err ->
                    Toast.makeText(
                        activity,
                        activity.getString(R.string.receiver_update_check_failed, err.message ?: err.javaClass.simpleName),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    private fun fetchLatest(): ReleaseApk? {
        val conn = URL(BuildConfig.UPDATE_URL).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        conn.setRequestProperty("User-Agent", "LibremoteReceiver")
        try {
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val notes = if (json.isNull("body")) "" else json.optString("body").trim().take(600)
            val assets = json.optJSONArray("assets") ?: return null
            val candidates = (0 until assets.length()).mapNotNull { idx ->
                val a = assets.getJSONObject(idx)
                val name = a.optString("name")
                val match = ASSET_NAME.matchEntire(name) ?: return@mapNotNull null
                val ver = match.groupValues[1]
                val code = parseVersionCode(ver) ?: return@mapNotNull null
                val digest = a.optString("digest").takeIf { it.startsWith("sha256:", ignoreCase = true) }
                    ?.substring(7)?.lowercase()
                ReleaseApk(ver, code, notes, a.getString("browser_download_url"), a.optLong("size", -1), digest)
            }
            return candidates.maxByOrNull { it.versionCode }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadApk(activity: Activity, release: ReleaseApk): File {
        val apk = SelfUpdate.file(activity)
        apk.parentFile?.apply {
            deleteRecursively()
            mkdirs()
        }
        val part = File(apk.parentFile, "${apk.name}.part")
        val conn = URL(release.url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("User-Agent", "LibremoteReceiver")
        try {
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            val sha = MessageDigest.getInstance("SHA-256")
            var total = 0L
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        sha.update(buf, 0, n)
                        total += n
                        if (total > MAX_APK_BYTES) throw IOException("APK too large")
                    }
                }
            }
            if (release.size > 0 && total != release.size) throw IOException("Incomplete download")
            val expectedSha = release.sha256
            if (expectedSha != null) {
                val actual = sha.digest().joinToString("") { "%02x".format(it) }
                if (actual != expectedSha) throw IOException("Checksum mismatch")
            }
            if (!part.renameTo(apk)) throw IOException("Failed to save APK")
            return apk
        } catch (t: Throwable) {
            part.delete()
            apk.delete()
            throw t
        } finally {
            conn.disconnect()
        }
    }

    private fun parseVersionCode(version: String): Long? {
        val parts = version.split('.').mapNotNull { it.toIntOrNull() }
        if (parts.size != 3 || parts.drop(1).any { it > 99 }) return null
        return parts[0] * 10000L + parts[1] * 100L + parts[2]
    }
}
