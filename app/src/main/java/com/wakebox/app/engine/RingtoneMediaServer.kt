package com.wakebox.app.engine

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.AssetFileDescriptor
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID

interface RingtoneMediaServer {
    fun startFor(ringtoneUri: String?): String?
    fun stop()
}

object NoopRingtoneMediaServer : RingtoneMediaServer {
    override fun startFor(ringtoneUri: String?): String? = null
    override fun stop() = Unit
}

/**
 * Lightweight ephemeral LAN HTTP server active only during an alarm ring cycle.
 * Allows smart speakers (Google Cast, Sonos, etc.) to pull the user's chosen audio file directly
 * from the phone without manual uploads to Home Assistant.
 */
class AndroidRingtoneMediaServer(private val context: Context) : RingtoneMediaServer {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val openClients = OpenClients()
    private var activePath: String = ""
    private var activeUri: String? = null
    private var activeMimeType: String = "audio/mpeg"

    @Synchronized
    override fun startFor(ringtoneUri: String?): String? {
        stop()
        if (ringtoneUri == "") return null
        val lanIp = findLanIpv4Address() ?: return null
        val sourceInfo = inspectSource(ringtoneUri) ?: return null

        val socket = runCatching { ServerSocket(0) }.getOrNull() ?: return null
        val token = UUID.randomUUID().toString().replace("-", "").take(10)
        val ext = extensionForMime(sourceInfo.mimeType)
        val path = "/alarm_$token.$ext"

        serverSocket = socket
        activePath = path
        activeUri = ringtoneUri
        activeMimeType = sourceInfo.mimeType

        acceptJob = scope.launch {
            while (isActive && !socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                openClients.add(client)
                // stop() may have run between accept() and add().
                if (socket.isClosed) openClients.closeAll()
                launch {
                    try {
                        handleClient(client)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Client (e.g. smart speaker) disconnected, reset, or timed out mid-stream.
                    } finally {
                        openClients.remove(client)
                    }
                }
            }
        }
        return "http://$lanIp:${socket.localPort}$path"
    }

    @Synchronized
    override fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        openClients.closeAll()
        activePath = ""
        activeUri = null
    }

    private fun handleClient(client: Socket) {
        client.use { socket ->
            socket.soTimeout = 10_000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
            val requestLine = reader.readLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val rawPath = parts[1].substringBefore("?")

            var rangeHeader: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isBlank()) break
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(":").trim()
                }
            }

            val out = socket.getOutputStream()
            if (rawPath != activePath || (method != "GET" && method != "HEAD")) {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                return
            }

            val source = openSource(activeUri) ?: run {
                out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                out.flush()
                return
            }

            source.use { streamSource ->
                val totalLen = streamSource.length
                val range = parseRange(rangeHeader, totalLen)
                if (range != null && totalLen > 0L) {
                    val (start, end) = range
                    val sliceLen = (end - start) + 1L
                    val headers = buildString {
                        append("HTTP/1.1 206 Partial Content\r\n")
                        append("Content-Type: $activeMimeType\r\n")
                        append("Accept-Ranges: bytes\r\n")
                        append("Content-Range: bytes $start-$end/$totalLen\r\n")
                        append("Content-Length: $sliceLen\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(headers.toByteArray(Charsets.UTF_8))
                    if (method == "GET") {
                        copyRange(streamSource.inputStream, out, start, sliceLen)
                    }
                    out.flush()
                } else {
                    val headers = buildString {
                        append("HTTP/1.1 200 OK\r\n")
                        append("Content-Type: $activeMimeType\r\n")
                        append("Accept-Ranges: bytes\r\n")
                        if (totalLen > 0L) {
                            append("Content-Length: $totalLen\r\n")
                        }
                        append("Connection: close\r\n\r\n")
                    }
                    out.write(headers.toByteArray(Charsets.UTF_8))
                    if (method == "GET") {
                        streamSource.inputStream.copyTo(out, DEFAULT_BUFFER_SIZE)
                    }
                    out.flush()
                }
            }
        }
    }

    private fun copyRange(input: InputStream, output: OutputStream, start: Long, count: Long) {
        var toSkip = start
        val skipBuf = ByteArray(8192)
        while (toSkip > 0L) {
            val skipped = input.skip(toSkip)
            if (skipped > 0L) {
                toSkip -= skipped
            } else {
                val read = input.read(skipBuf, 0, minOf(skipBuf.size.toLong(), toSkip).toInt())
                if (read <= 0) return
                toSkip -= read
            }
        }
        var remaining = count
        val buf = ByteArray(8192)
        while (remaining > 0L) {
            val read = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
            if (read <= 0) break
            output.write(buf, 0, read)
            remaining -= read
        }
    }

    private fun parseRange(header: String?, totalLen: Long): Pair<Long, Long>? {
        if (header.isNullOrBlank() || totalLen <= 0L) return null
        if (!header.startsWith("bytes=", ignoreCase = true)) return null
        val spec = header.substringAfter("bytes=").substringBefore(",").trim()
        val parts = spec.split("-", limit = 2)
        if (parts.size != 2) return null
        val start = parts[0].toLongOrNull() ?: return null
        val end = parts[1].toLongOrNull()?.coerceAtMost(totalLen - 1L) ?: (totalLen - 1L)
        if (start < 0L || start > end) return null
        return start to end
    }

    @SuppressLint("DiscouragedApi")
    private fun inspectSource(ringtoneUri: String?): SourceMeta? {
        if (!ringtoneUri.isNullOrBlank()) {
            val uri = Uri.parse(ringtoneUri)
            val mime = context.contentResolver.getType(uri)?.takeIf { it.startsWith("audio/") } ?: "audio/mpeg"
            return SourceMeta(mime)
        }
        val rawId = context.resources.getIdentifier("morning_alarm", "raw", context.packageName)
        return if (rawId != 0) SourceMeta("audio/mpeg") else null
    }

    @SuppressLint("DiscouragedApi")
    private fun openSource(ringtoneUri: String?): OpenedSource? {
        if (!ringtoneUri.isNullOrBlank()) {
            val uri = Uri.parse(ringtoneUri)
            val afd = runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r") }.getOrNull()
            if (afd != null) {
                val len = afd.length.takeIf { it > 0L } ?: -1L
                return OpenedSource(afd.createInputStream(), len, afd)
            }
            val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull() ?: return null
            return OpenedSource(stream, -1L, null)
        }
        val rawId = context.resources.getIdentifier("morning_alarm", "raw", context.packageName)
        if (rawId != 0) {
            val afd = runCatching { context.resources.openRawResourceFd(rawId) }.getOrNull() ?: return null
            return OpenedSource(afd.createInputStream(), afd.length, afd)
        }
        return null
    }

    private fun extensionForMime(mime: String): String = when {
        mime.contains("mp4") || mime.contains("m4a") || mime.contains("aac") -> "m4a"
        mime.contains("ogg") || mime.contains("vorbis") || mime.contains("opus") -> "ogg"
        mime.contains("wav") -> "wav"
        mime.contains("flac") -> "flac"
        else -> "mp3"
    }

    private fun findLanIpv4Address(): String? {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces()?.toList() }.getOrNull() ?: return null
        val candidates = interfaces
            .filter { runCatching { it.isUp && !it.isLoopback && !it.isVirtual }.getOrDefault(false) }
            .sortedByDescending { it.name.startsWith("wlan") }
        for (iface in candidates) {
            val addrs = iface.inetAddresses.toList()
            for (addr in addrs) {
                if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                    return addr.hostAddress
                }
            }
        }
        return null
    }

    private data class SourceMeta(val mimeType: String)

    private class OpenedSource(
        val inputStream: InputStream,
        val length: Long,
        private val afd: AssetFileDescriptor?
    ) : AutoCloseable {
        override fun close() {
            runCatching { inputStream.close() }
            runCatching { afd?.close() }
        }
    }
}
