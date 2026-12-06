package com.felipe.localdrop.storage

import android.content.Context
import com.felipe.localdrop.model.ReceivedFile
import com.felipe.localdrop.util.FileOpenHelper
import org.json.JSONObject
import java.io.File

class ReceivedFilesRepository(private val context: Context) {

    fun getReceivedDir(): File {
        val base = context.getExternalFilesDir("received") ?: File(context.filesDir, "received")
        if (!base.exists()) {
            base.mkdirs()
        }
        return base
    }

    fun createTempPartFile(baseName: String): File {
        val sanitized = sanitizeFileName(baseName)
        return File(getReceivedDir(), ".part_${System.currentTimeMillis()}_$sanitized")
    }

    fun commitReceivedFile(
        partFile: File,
        desiredName: String,
        mimeType: String,
        senderName: String
    ): ReceivedFile {
        val dir = getReceivedDir()
        val safeName = sanitizeFileName(desiredName)
        val finalFile = resolveUniqueFile(dir, safeName)

        if (!partFile.renameTo(finalFile)) {
            partFile.copyTo(finalFile, overwrite = true)
            partFile.delete()
        }

        val resolvedMime = FileOpenHelper.guessMimeType(finalFile.name, mimeType)
        val receivedAt = System.currentTimeMillis()
        writeMetadata(finalFile, senderName, resolvedMime, receivedAt)

        return ReceivedFile(
            id = finalFile.absolutePath,
            fileName = finalFile.name,
            filePath = finalFile.absolutePath,
            fileSize = finalFile.length(),
            mimeType = resolvedMime,
            senderName = senderName,
            receivedAtMs = receivedAt
        )
    }

    fun listReceivedFiles(): List<ReceivedFile> {
        val dir = getReceivedDir()
        val files = dir.listFiles() ?: return emptyList()
        return files
            .filter { file ->
                file.isFile &&
                    !file.name.startsWith(".part_") &&
                    !file.name.endsWith(".ldmeta")
            }
            .map { file ->
                val meta = readMetadata(file)
                val mime = FileOpenHelper.guessMimeType(file.name, meta?.optString("mimeType"))
                val sender = meta?.optString("senderName")?.takeIf { it.isNotBlank() } ?: "Dispositivo da rede"
                val receivedAt = meta?.optLong("receivedAtMs", 0L)?.takeIf { it > 0L } ?: file.lastModified()
                ReceivedFile(
                    id = file.absolutePath,
                    fileName = file.name,
                    filePath = file.absolutePath,
                    fileSize = file.length(),
                    mimeType = mime,
                    senderName = sender,
                    receivedAtMs = receivedAt
                )
            }
            .sortedByDescending { it.receivedAtMs }
    }

    fun deleteFile(filePath: String): Boolean {
        val file = File(filePath)
        val metaFile = metadataFileFor(file)
        if (metaFile.exists()) {
            metaFile.delete()
        }
        return if (file.exists()) file.delete() else true
    }

    private fun metadataFileFor(file: File): File {
        return File(file.parentFile, "${file.name}.ldmeta")
    }

    private fun writeMetadata(file: File, senderName: String, mimeType: String, receivedAtMs: Long) {
        try {
            val json = JSONObject().apply {
                put("senderName", senderName)
                put("mimeType", mimeType)
                put("receivedAtMs", receivedAtMs)
            }
            metadataFileFor(file).writeText(json.toString())
        } catch (_: Exception) {
        }
    }

    private fun readMetadata(file: File): JSONObject? {
        val meta = metadataFileFor(file)
        if (!meta.exists()) return null
        return try {
            JSONObject(meta.readText())
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveUniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate

        val dotIndex = name.lastIndexOf('.')
        val stem = if (dotIndex > 0) name.substring(0, dotIndex) else name
        val ext = if (dotIndex > 0) name.substring(dotIndex) else ""

        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "${stem} ($counter)$ext")
            counter++
        }
        return candidate
    }

    companion object {
        fun sanitizeFileName(raw: String): String {
            val trimmed = raw.substringAfterLast('/').substringAfterLast('\\').trim()
            val cleaned = trimmed.replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1F]"), "_")
            return if (cleaned.isBlank() || cleaned == "." || cleaned == "..") {
                "arquivo_${System.currentTimeMillis()}"
            } else {
                cleaned
            }
        }
    }
}
