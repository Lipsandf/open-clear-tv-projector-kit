package com.felipe.localdrop.update

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import com.felipe.localdrop.BuildConfig
import com.felipe.localdrop.model.ReceivedFile
import com.felipe.localdrop.util.FileOpenHelper
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class AvailableAppUpdate(
    val version: String,
    val notes: String,
    val fileName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val sha256: String?,
)

sealed interface UpdateCheckResult {
    data object UpToDate : UpdateCheckResult
    data class Available(val update: AvailableAppUpdate) : UpdateCheckResult
    data class Failed(val reason: String) : UpdateCheckResult
}

/**
 * Checks GitHub Releases (`Lipsandf/open-clear-tv-projector-kit`) for `localdrop-<version>.apk`,
 * verifies SHA-256 digest (when supplied) and signing certificate parity, and prepares it for install.
 */
object AppUpdater {

    private val ASSET_NAME = Regex("""localdrop-(\d+(?:\.\d+)*)\.apk""", RegexOption.IGNORE_CASE)
    private const val PREFS = "localdrop_updates"
    private const val KEY_LAST_CHECK = "last_check_ms"
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val MAX_APK_BYTES = 50L * 1024 * 1024

    fun shouldAutoCheck(context: Context): Boolean {
        val last = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST_CHECK, 0L)
        return System.currentTimeMillis() - last >= DAY_MS
    }

    fun markChecked(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
            .apply()
    }

    fun checkLatest(context: Context): UpdateCheckResult {
        return try {
            val release = fetchLatestRelease()
            markChecked(context)
            if (release != null && isNewerVersion(release.version, BuildConfig.VERSION_NAME)) {
                UpdateCheckResult.Available(release)
            } else {
                UpdateCheckResult.UpToDate
            }
        } catch (t: Throwable) {
            UpdateCheckResult.Failed(t.message ?: t.javaClass.simpleName)
        }
    }

    fun downloadAndVerify(
        context: Context,
        update: AvailableAppUpdate,
        onProgress: (Float) -> Unit,
    ): ReceivedFile {
        val dir = File(context.cacheDir, "updates").apply {
            deleteRecursively()
            mkdirs()
        }
        val part = File(dir, "localdrop-update.apk.part")
        val target = File(dir, "localdrop-update.apk")

        val conn = (URL(update.downloadUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", "LocalDrop/${BuildConfig.VERSION_NAME}")
        }
        try {
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            val expectedTotal = conn.contentLengthLong.takeIf { it > 0L } ?: update.sizeBytes
            val sha = MessageDigest.getInstance("SHA-256")
            var downloaded = 0L
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        out.write(buf, 0, read)
                        sha.update(buf, 0, read)
                        downloaded += read
                        if (downloaded > MAX_APK_BYTES) throw IOException("Arquivo excede o limite de tamanho.")
                        if (expectedTotal > 0L) {
                            onProgress((downloaded.toFloat() / expectedTotal).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            if (update.sizeBytes > 0L && downloaded != update.sizeBytes) {
                throw IOException("Download incompleto.")
            }
            if (update.sha256 != null) {
                val actual = sha.digest().joinToString("") { "%02x".format(it) }
                if (!actual.equals(update.sha256, ignoreCase = true)) {
                    throw IOException("Falha na verificação SHA-256 do APK.")
                }
            }
            if (!part.renameTo(target)) throw IOException("Não foi possível preparar o APK baixado.")
            verifyArchive(context, target)
            return ReceivedFile(
                id = "update-${update.version}",
                fileName = update.fileName,
                filePath = target.absolutePath,
                fileSize = target.length(),
                mimeType = FileOpenHelper.guessMimeType(update.fileName, null),
                senderName = "GitHub Releases",
                receivedAtMs = System.currentTimeMillis(),
            )
        } catch (t: Throwable) {
            part.delete()
            target.delete()
            throw t
        } finally {
            conn.disconnect()
        }
    }

    private fun fetchLatestRelease(): AvailableAppUpdate? {
        val conn = (URL(BuildConfig.UPDATE_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "LocalDrop/${BuildConfig.VERSION_NAME}")
        }
        try {
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val notes = if (json.isNull("body")) "" else json.optString("body").trim().take(500)
            val assets = json.optJSONArray("assets") ?: return null
            val candidates = (0 until assets.length()).mapNotNull { i ->
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                val match = ASSET_NAME.matchEntire(name) ?: return@mapNotNull null
                val ver = match.groupValues[1]
                val digest = a.optString("digest")
                    .takeIf { it.startsWith("sha256:", ignoreCase = true) }
                    ?.substring(7)
                    ?.lowercase()
                AvailableAppUpdate(
                    version = ver,
                    notes = notes,
                    fileName = name,
                    downloadUrl = a.getString("browser_download_url"),
                    sizeBytes = a.optLong("size", -1L),
                    sha256 = digest,
                )
            }
            return candidates.maxWithOrNull { a, b -> compareVersions(a.version, b.version) }
        } finally {
            conn.disconnect()
        }
    }

    private fun verifyArchive(context: Context, apk: File) {
        val info = archiveInfo(context, apk) ?: throw IOException("APK inválido ou corrompido.")
        if (info.packageName != context.packageName) {
            throw IOException("O APK baixado pertence a outro aplicativo.")
        }
        val installed = installedInfo(context)
        if (versionCode(info) <= versionCode(installed)) {
            throw IOException("O dispositivo já está com a versão mais recente.")
        }
        val candidateCerts = certificates(info)
        val currentCerts = certificates(installed)
        if (candidateCerts.isEmpty() || !candidateCerts.containsAll(currentCerts)) {
            throw IOException("Assinatura do APK incompatível com a versão instalada.")
        }
    }

    @SuppressLint("PackageManagerGetSignatures")
    @Suppress("DEPRECATION")
    private val SIGNATURE_FLAGS =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_SIGNATURES
        } else {
            PackageManager.GET_SIGNATURES
        }

    @Suppress("DEPRECATION")
    private fun archiveInfo(context: Context, apk: File): PackageInfo? =
        runCatching { context.packageManager.getPackageArchiveInfo(apk.path, SIGNATURE_FLAGS) }.getOrNull()

    private fun installedInfo(context: Context): PackageInfo =
        context.packageManager.getPackageInfo(context.packageName, SIGNATURE_FLAGS)

    @Suppress("DEPRECATION")
    private fun certificates(info: PackageInfo): Set<String> {
        val signing = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.let {
                if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory
            }
        } else null
        return (signing ?: info.signatures).orEmpty()
            .map { cert ->
                MessageDigest.getInstance("SHA-256").digest(cert.toByteArray()).joinToString("") { "%02x".format(it) }
            }
            .toSet()
    }

    @Suppress("DEPRECATION")
    private fun versionCode(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()

    private fun isNewerVersion(candidate: String, current: String): Boolean =
        compareVersions(candidate, current) > 0

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
