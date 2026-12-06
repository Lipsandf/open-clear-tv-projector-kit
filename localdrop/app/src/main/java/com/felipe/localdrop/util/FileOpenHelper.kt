package com.felipe.localdrop.util

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.felipe.localdrop.model.ReceivedFile
import java.io.File
import java.io.FileInputStream
import java.util.Locale

sealed class OpenFileResult {
    data object Opened : OpenFileResult()
    data object NeedsInstallPermission : OpenFileResult()
    data class Error(val message: String) : OpenFileResult()
}

object FileOpenHelper {

    fun guessMimeType(fileName: String, fallbackMime: String? = null): String {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val byExt = when (ext) {
            "apk" -> "application/vnd.android.package-archive"
            "pdf" -> "application/pdf"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "bmp" -> "image/bmp"
            "heic" -> "image/heic"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "avi" -> "video/x-msvideo"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            "flac" -> "audio/flac"
            "m4a", "aac" -> "audio/mp4"
            "txt", "log" -> "text/plain"
            "json" -> "application/json"
            "xml" -> "text/xml"
            "csv" -> "text/csv"
            "html", "htm" -> "text/html"
            "zip" -> "application/zip"
            "rar" -> "application/x-rar-compressed"
            "7z" -> "application/x-7z-compressed"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ppt" -> "application/vnd.ms-powerpoint"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
        }
        return byExt
            ?: fallbackMime?.takeIf { it.isNotBlank() && it != "application/octet-stream" }
            ?: "*/*"
    }

    fun isApk(fileName: String, mimeType: String? = null): Boolean {
        return fileName.endsWith(".apk", ignoreCase = true) ||
            mimeType == "application/vnd.android.package-archive"
    }

    fun suggestedActionLabel(fileName: String, mimeType: String): String {
        val resolved = guessMimeType(fileName, mimeType)
        return when {
            isApk(fileName, resolved) -> "Instalar App"
            resolved == "application/pdf" -> "Abrir PDF"
            resolved.startsWith("image/") -> "Ver Imagem"
            resolved.startsWith("video/") -> "Assistir Vídeo"
            resolved.startsWith("audio/") -> "Reproduzir Áudio"
            resolved.startsWith("text/") ||
                resolved.contains("word") ||
                resolved.contains("excel") ||
                resolved.contains("powerpoint") -> "Abrir Documento"
            else -> "Abrir Arquivo"
        }
    }

    fun fileTypeBadge(fileName: String, mimeType: String): String {
        val resolved = guessMimeType(fileName, mimeType)
        return when {
            isApk(fileName, resolved) -> "APK"
            resolved == "application/pdf" -> "PDF"
            resolved.startsWith("image/") -> "IMG"
            resolved.startsWith("video/") -> "VID"
            resolved.startsWith("audio/") -> "AUD"
            resolved == "application/zip" || resolved.contains("compressed") -> "ZIP"
            resolved.startsWith("text/") -> "TXT"
            else -> fileName.substringAfterLast('.', "ARQ").uppercase(Locale.ROOT).take(4)
        }
    }

    fun getContentUri(context: Context, file: File): Uri {
        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
    }

    fun buildOpenIntent(context: Context, receivedFile: ReceivedFile, forceChooser: Boolean = false): Intent? {
        val file = File(receivedFile.filePath)
        if (!file.exists()) return null

        val mime = guessMimeType(receivedFile.fileName, receivedFile.mimeType)
        val uri = getContentUri(context, file)
        val viewIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        return if (forceChooser) {
            Intent.createChooser(viewIntent, "Abrir ${receivedFile.fileName} com...").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            viewIntent
        }
    }

    fun openFile(context: Context, receivedFile: ReceivedFile, forceChooser: Boolean = false): OpenFileResult {
        val file = File(receivedFile.filePath)
        if (!file.exists()) {
            return OpenFileResult.Error("O arquivo não foi encontrado no armazenamento.")
        }

        val mime = guessMimeType(receivedFile.fileName, receivedFile.mimeType)
        if (isApk(receivedFile.fileName, mime) && !context.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(settingsIntent)
            } catch (_: Exception) {
            }
            return OpenFileResult.NeedsInstallPermission
        }

        val intent = buildOpenIntent(context, receivedFile, forceChooser)
            ?: return OpenFileResult.Error("Não foi possível preparar o arquivo.")

        return try {
            if (!forceChooser && intent.resolveActivity(context.packageManager) == null) {
                val chooser = buildOpenIntent(context, receivedFile, forceChooser = true)
                    ?: return OpenFileResult.Error("Nenhum aplicativo encontrado para abrir este arquivo.")
                context.startActivity(chooser)
            } else {
                context.startActivity(intent)
            }
            OpenFileResult.Opened
        } catch (_: ActivityNotFoundException) {
            OpenFileResult.Error("Nenhum aplicativo compatível instalado para abrir ${receivedFile.fileName}.")
        } catch (e: Exception) {
            OpenFileResult.Error("Erro ao abrir arquivo: ${e.message ?: "desconhecido"}")
        }
    }

    fun exportToPublicDownloads(context: Context, receivedFile: ReceivedFile): Boolean {
        val source = File(receivedFile.filePath)
        if (!source.exists()) return false
        val mime = guessMimeType(receivedFile.fileName, receivedFile.mimeType)

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, receivedFile.fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/LocalDrop")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return false
                resolver.openOutputStream(itemUri)?.use { out ->
                    FileInputStream(source).use { input ->
                        input.copyTo(out, bufferSize = 65536)
                    }
                } ?: return false
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
                true
            } else {
                @Suppress("DEPRECATION")
                val downloadsDir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "LocalDrop"
                )
                downloadsDir.mkdirs()
                val dest = File(downloadsDir, receivedFile.fileName)
                source.copyTo(dest, overwrite = true)
                true
            }
        } catch (_: Exception) {
            false
        }
    }
}
