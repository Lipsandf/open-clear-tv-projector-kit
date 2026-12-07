package com.felipe.localdrop.network

import android.content.Context
import android.net.Uri
import com.felipe.localdrop.model.PeerDevice
import com.felipe.localdrop.model.TransferItemSource
import com.felipe.localdrop.model.TransferProgress
import com.felipe.localdrop.util.DeviceUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.coroutines.coroutineContext

sealed class SendResult {
    data class Success(val filesSent: Int) : SendResult()
    data class Failure(val errorMessage: String) : SendResult()
}

class TransferClient(private val context: Context) {

    suspend fun sendItems(
        peer: PeerDevice,
        items: List<TransferItemSource>,
        onProgress: (TransferProgress) -> Unit
    ): SendResult = withContext(Dispatchers.IO) {
        if (items.isEmpty()) {
            return@withContext SendResult.Failure("Nenhum arquivo selecionado para enviar.")
        }

        val senderName = DeviceUtils.getDeviceName(context)
        val senderId = DeviceUtils.getDeviceId(context)

        try {
            items.forEachIndexed { index, item ->
                coroutineContext.ensureActive()

                val fileName: String
                val fileSize: Long
                val mimeType: String

                when (item) {
                    is TransferItemSource.ContentUri -> {
                        fileName = item.fileName
                        fileSize = item.fileSize
                        mimeType = item.mimeType
                    }
                    is TransferItemSource.LocalApkFile -> {
                        fileName = item.fileName
                        fileSize = item.fileSize
                        mimeType = item.mimeType
                    }
                    is TransferItemSource.MediaUrl -> {
                        return@withContext playMedia(peer, item.url, item.title, item.mimeType)
                    }
                }

                onProgress(
                    TransferProgress(
                        isActive = true,
                        isSending = true,
                        peerName = peer.name,
                        fileName = fileName,
                        fileIndex = index + 1,
                        totalFiles = items.size,
                        bytesTransferred = 0L,
                        totalBytes = fileSize,
                        bytesPerSecond = 0L,
                        statusMessage = "Conectando a ${peer.name}..."
                    )
                )

                val inputStream: InputStream = when (item) {
                    is TransferItemSource.ContentUri -> {
                        context.contentResolver.openInputStream(Uri.parse(item.uriString))
                            ?: return@withContext SendResult.Failure("Não foi possível ler o arquivo $fileName.")
                    }
                    is TransferItemSource.LocalApkFile -> {
                        val file = File(item.filePath)
                        if (!file.exists()) {
                            return@withContext SendResult.Failure("APK não encontrado: $fileName")
                        }
                        FileInputStream(file)
                    }
                    is TransferItemSource.MediaUrl -> {
                        return@withContext SendResult.Failure("URL deve ser reproduzida via Transmitir.")
                    }
                }

                inputStream.use { rawIn ->
                    Socket().use { socket ->
                        socket.connect(InetSocketAddress(peer.host, peer.port), 8000)
                        socket.soTimeout = 30000
                        socket.tcpNoDelay = true

                        val dataOut = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), Protocol.BUFFER_SIZE))
                        val sockIn = socket.getInputStream()

                        val header = JSONObject().apply {
                            put("senderId", senderId)
                            put("senderName", senderName)
                            put("fileName", fileName)
                            put("fileSize", fileSize)
                            put("mimeType", mimeType)
                            put("fileIndex", index + 1)
                            put("totalFiles", items.size)
                        }.toString().toByteArray(Charsets.UTF_8)

                        dataOut.writeInt(header.size)
                        dataOut.write(header)
                        dataOut.flush()

                        val ack = readLineAscii(sockIn)
                        if (!ack.startsWith("OK")) {
                            return@withContext SendResult.Failure("Destino recusou o arquivo: $ack")
                        }

                        val bufferedIn = BufferedInputStream(rawIn, Protocol.BUFFER_SIZE)
                        val buffer = ByteArray(Protocol.BUFFER_SIZE)
                        var sentTotal = 0L
                        var lastUiUpdate = System.currentTimeMillis()
                        val startTime = lastUiUpdate

                        while (true) {
                            coroutineContext.ensureActive()
                            val read = bufferedIn.read(buffer)
                            if (read == -1) break
                            dataOut.write(buffer, 0, read)
                            sentTotal += read

                            val now = System.currentTimeMillis()
                            if (now - lastUiUpdate >= 120L || sentTotal == fileSize) {
                                val elapsedSec = ((now - startTime).coerceAtLeast(1L)) / 1000.0
                                val speed = (sentTotal / elapsedSec).toLong()
                                onProgress(
                                    TransferProgress(
                                        isActive = true,
                                        isSending = true,
                                        peerName = peer.name,
                                        fileName = fileName,
                                        fileIndex = index + 1,
                                        totalFiles = items.size,
                                        bytesTransferred = sentTotal,
                                        totalBytes = fileSize.coerceAtLeast(sentTotal),
                                        bytesPerSecond = speed,
                                        statusMessage = "Enviando para ${peer.name}..."
                                    )
                                )
                                lastUiUpdate = now
                            }
                        }
                        dataOut.flush()

                        val doneAck = readLineAscii(sockIn)
                        if (!doneAck.startsWith("DONE")) {
                            return@withContext SendResult.Failure("Confirmação final falhou: $doneAck")
                        }
                    }
                }
            }

            SendResult.Success(items.size)
        } catch (e: Exception) {
            SendResult.Failure(
                "Falha ao enviar para ${peer.name} (${peer.host}): ${e.message ?: "verifique se o app está aberto ou em espera no destino"}"
            )
        }
    }

    suspend fun playMedia(
        peer: PeerDevice,
        mediaUrl: String,
        title: String,
        mimeType: String
    ): SendResult = withContext(Dispatchers.IO) {
        val senderName = DeviceUtils.getDeviceName(context)
        val senderId = DeviceUtils.getDeviceId(context)
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(peer.host, peer.port), 8000)
                socket.soTimeout = 10000
                socket.tcpNoDelay = true

                val dataOut = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), 8192))
                val sockIn = socket.getInputStream()

                val header = JSONObject().apply {
                    put("command", Protocol.CMD_PLAY_MEDIA)
                    put("senderId", senderId)
                    put("senderName", senderName)
                    put("mediaUrl", mediaUrl)
                    put("title", title)
                    put("mimeType", mimeType)
                }.toString().toByteArray(Charsets.UTF_8)

                dataOut.writeInt(header.size)
                dataOut.write(header)
                dataOut.flush()

                val ack = readLineAscii(sockIn)
                if (!ack.startsWith("OK")) {
                    return@withContext SendResult.Failure("Destino recusou reprodução: $ack")
                }
            }
            SendResult.Success(1)
        } catch (e: Exception) {
            SendResult.Failure(
                "Falha ao reproduzir em ${peer.name} (${peer.host}): ${e.message ?: "verifique se o LocalDrop está em espera no destino"}"
            )
        }
    }

    private fun readLineAscii(input: InputStream): String {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b == -1 || b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }
}
