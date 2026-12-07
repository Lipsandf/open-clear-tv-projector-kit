package com.felipe.localdrop.model

import android.graphics.drawable.Drawable

enum class DeviceType {
    TV,
    PHONE;

    companion object {
        fun fromWire(value: String?): DeviceType {
            return if (value.equals("tv", ignoreCase = true)) TV else PHONE
        }
    }

    fun toWire(): String = if (this == TV) "tv" else "phone"
}

data class PeerDevice(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val deviceType: DeviceType,
    val isManual: Boolean = false,
    val lastSeenMs: Long = System.currentTimeMillis(),
    val isReachable: Boolean = true
)

data class ReceivedFile(
    val id: String,
    val fileName: String,
    val filePath: String,
    val fileSize: Long,
    val mimeType: String,
    val senderName: String,
    val receivedAtMs: Long
)

data class TransferProgress(
    val isActive: Boolean = false,
    val isSending: Boolean = true,
    val peerName: String = "",
    val fileName: String = "",
    val fileIndex: Int = 0,
    val totalFiles: Int = 1,
    val bytesTransferred: Long = 0L,
    val totalBytes: Long = 0L,
    val bytesPerSecond: Long = 0L,
    val statusMessage: String = ""
) {
    val fraction: Float
        get() = if (totalBytes > 0L) {
            (bytesTransferred.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        } else 0f
}

data class InstalledAppItem(
    val appName: String,
    val packageName: String,
    val versionName: String,
    val apkPath: String,
    val apkSize: Long,
    val isSplitApk: Boolean,
    val isSystemApp: Boolean,
    val icon: Drawable? = null
)

sealed class TransferItemSource {
    data class ContentUri(
        val uriString: String,
        val fileName: String,
        val fileSize: Long,
        val mimeType: String
    ) : TransferItemSource()

    data class LocalApkFile(
        val filePath: String,
        val fileName: String,
        val fileSize: Long,
        val mimeType: String = "application/vnd.android.package-archive"
    ) : TransferItemSource()

    data class MediaUrl(
        val url: String,
        val title: String,
        val mimeType: String = "*/*"
    ) : TransferItemSource()
}

enum class FileCategory(val label: String) {
    ALL("Meus arquivos"),
    VIDEO("Vídeos"),
    IMAGE("Imagens"),
    AUDIO("Música"),
    APK("APK"),
    DOCUMENT("Documentos")
}

