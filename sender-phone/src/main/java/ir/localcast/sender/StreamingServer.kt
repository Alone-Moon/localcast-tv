package ir.localcast.sender

import android.content.ContentResolver
import android.net.Uri
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.FileInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight HTTP/1.1 streaming server with Byte-Range (206 Partial Content) support.
 * - Uses direct ParcelFileDescriptor channel when available for fast O(1) seeking on 4K files.
 * - Auto-converts legacy Windows-1256 (ANSI) Persian subtitles to UTF-8 on the fly.
 * - Tracks last streaming activity timestamp to avoid UI status flicker.
 */
class StreamingServer(
    private val contentResolver: ContentResolver,
    private val port: Int,
    private val videoId: String,
    private val videoUri: Uri,
    private val videoName: String,
    private val videoMime: String,
    private val videoSizeHint: Long,
    private val subtitleUri: Uri?,
    private val subtitleName: String?,
    private val onActivityChanged: (Boolean) -> Unit
) {
    private val running = AtomicBoolean(false)
    private val lastActivityMs = AtomicLong(0L)
    private var serverSocket: ServerSocket? = null
    private val executor = Executors.newCachedThreadPool()

    fun isRecentlyActive(windowMs: Long = 5_000L): Boolean {
        val last = lastActivityMs.get()
        return last > 0L && (System.currentTimeMillis() - last) <= windowMs
    }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        executor.execute {
            try {
                serverSocket = ServerSocket(port).apply {
                    reuseAddress = true
                }
                while (running.get()) {
                    val socket = try {
                        serverSocket?.accept() ?: break
                    } catch (_: Exception) {
                        break
                    }
                    executor.execute { handleClient(socket) }
                }
            } catch (_: Exception) {
                // Socket closed
            }
        }
    }

    fun stop() {
        running.set(false)
        try {
            serverSocket?.close()
        } catch (_: Exception) {}
        executor.shutdownNow()
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            try {
                s.soTimeout = 30_000
                s.tcpNoDelay = true
                s.sendBufferSize = 512 * 1024

                val reader = BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII))
                val requestLine = reader.readLine() ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0].uppercase(Locale.ROOT)
                val path = parts[1].substringBefore("?")

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        headers[line.substring(0, idx).trim().lowercase(Locale.ROOT)] =
                            line.substring(idx + 1).trim()
                    }
                }

                val out = BufferedOutputStream(s.getOutputStream(), 128 * 1024)
                when (path) {
                    "/status" -> sendStatus(out)
                    "/subtitle" -> sendSubtitle(out, method == "HEAD")
                    "/video" -> sendVideo(out, headers["range"], method == "HEAD")
                    else -> sendSimpleError(out, 404, "Not Found")
                }
                out.flush()
            } catch (_: Exception) {
                // Client disconnected or aborted seek; completely normal for ExoPlayer
            }
        }
    }

    private fun sendStatus(out: OutputStream) {
        val json = JSONObject().apply {
            put("videoId", videoId)
            put("title", videoName)
            put("mimeType", videoMime)
            put("isAudio", videoMime.startsWith("audio/"))
            put("size", resolveVideoSize())
            put("hasSubtitle", subtitleUri != null)
            put("subtitleName", subtitleName ?: "")
            put("subtitleMimeType", resolveSubtitleMime())
        }.toString().toByteArray(StandardCharsets.UTF_8)

        val response = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${json.size}\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(response.toByteArray(StandardCharsets.US_ASCII))
        out.write(json)
    }

    private fun sendSubtitle(out: OutputStream, headOnly: Boolean) {
        val uri = subtitleUri
        if (uri == null) {
            sendSimpleError(out, 404, "No subtitle")
            return
        }
        val rawBytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
        if (rawBytes == null) {
            sendSimpleError(out, 404, "Subtitle unreadable")
            return
        }
        val utf8Bytes = normalizeSubtitleToUtf8(rawBytes)
        val mime = resolveSubtitleMime()
        val response = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $mime; charset=utf-8\r\n")
            append("Content-Length: ${utf8Bytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(response.toByteArray(StandardCharsets.US_ASCII))
        if (!headOnly) out.write(utf8Bytes)
    }

    /**
     * Detects UTF-8 (with or without BOM) vs legacy Windows-1256 (Arabic/Persian ANSI).
     * If raw bytes are not valid UTF-8, decodes using Windows-1256 and re-encodes to UTF-8.
     */
    private fun normalizeSubtitleToUtf8(raw: ByteArray): ByteArray {
        if (raw.size >= 3 &&
            raw[0] == 0xEF.toByte() &&
            raw[1] == 0xBB.toByte() &&
            raw[2] == 0xBF.toByte()
        ) {
            return raw.copyOfRange(3, raw.size)
        }
        return try {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(raw))
            raw
        } catch (_: Exception) {
            val decoded = Charset.forName("windows-1256").decode(ByteBuffer.wrap(raw)).toString()
            decoded.toByteArray(StandardCharsets.UTF_8)
        }
    }

    private fun markActivity() {
        lastActivityMs.set(System.currentTimeMillis())
        onActivityChanged(true)
    }

    private fun sendVideo(out: OutputStream, rangeHeader: String?, headOnly: Boolean) {
        markActivity()
        val totalLength = resolveVideoSize()
        if (totalLength <= 0L) {
            sendStreamWithoutLength(out, headOnly)
            return
        }

        var start = 0L
        var end = totalLength - 1L
        var isPartial = false

        if (!rangeHeader.isNullOrBlank() && rangeHeader.startsWith("bytes=")) {
            val spec = rangeHeader.removePrefix("bytes=").substringBefore(",").trim()
            val dash = spec.indexOf('-')
            if (dash >= 0) {
                val startStr = spec.substring(0, dash).trim()
                val endStr = spec.substring(dash + 1).trim()
                if (startStr.isNotEmpty()) {
                    start = startStr.toLongOrNull() ?: 0L
                    end = if (endStr.isNotEmpty()) endStr.toLongOrNull() ?: (totalLength - 1L) else totalLength - 1L
                } else if (endStr.isNotEmpty()) {
                    val suffix = endStr.toLongOrNull() ?: 0L
                    start = (totalLength - suffix).coerceAtLeast(0L)
                    end = totalLength - 1L
                }
                start = start.coerceIn(0L, totalLength - 1L)
                end = end.coerceIn(start, totalLength - 1L)
                isPartial = true
            }
        }

        val contentLength = end - start + 1L
        val header = buildString {
            if (isPartial) {
                append("HTTP/1.1 206 Partial Content\r\n")
                append("Content-Range: bytes $start-$end/$totalLength\r\n")
            } else {
                append("HTTP/1.1 200 OK\r\n")
            }
            append("Content-Type: $videoMime\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: $contentLength\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(StandardCharsets.US_ASCII))
        out.flush()
        if (headOnly) return

        streamRange(start, contentLength, out)
    }

    private fun sendStreamWithoutLength(out: OutputStream, headOnly: Boolean) {
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $videoMime\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(StandardCharsets.US_ASCII))
        out.flush()
        if (headOnly) return

        contentResolver.openInputStream(videoUri)?.use { input ->
            val buf = ByteArray(256 * 1024)
            while (running.get()) {
                val read = input.read(buf)
                if (read <= 0) break
                out.write(buf, 0, read)
                lastActivityMs.set(System.currentTimeMillis())
            }
        }
    }

    private fun streamRange(start: Long, length: Long, out: OutputStream) {
        val pfd = try {
            contentResolver.openFileDescriptor(videoUri, "r")
        } catch (_: Exception) {
            null
        }

        if (pfd != null) {
            pfd.use { fd ->
                FileInputStream(fd.fileDescriptor).use { fis ->
                    try {
                        fis.channel.position(start)
                    } catch (_: Exception) {
                        skipFully(fis, start)
                    }
                    copyLimited(fis, length, out)
                }
            }
        } else {
            contentResolver.openInputStream(videoUri)?.use { input ->
                skipFully(input, start)
                copyLimited(input, length, out)
            }
        }
    }

    private fun skipFully(input: InputStream, bytesToSkip: Long) {
        var remaining = bytesToSkip
        val scratch = ByteArray(64 * 1024)
        while (remaining > 0L && running.get()) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val read = input.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                if (read <= 0) break
                remaining -= read
            }
        }
    }

    private fun copyLimited(input: InputStream, length: Long, out: OutputStream) {
        val buffer = ByteArray(256 * 1024)
        var remaining = length
        while (remaining > 0L && running.get()) {
            val toRead = minOf(buffer.size.toLong(), remaining).toInt()
            val read = input.read(buffer, 0, toRead)
            if (read <= 0) break
            out.write(buffer, 0, read)
            remaining -= read
            lastActivityMs.set(System.currentTimeMillis())
        }
    }

    private fun resolveVideoSize(): Long {
        if (videoSizeHint > 0L) return videoSizeHint
        return try {
            contentResolver.openAssetFileDescriptor(videoUri, "r")?.use { it.length } ?: -1L
        } catch (_: Exception) {
            -1L
        }
    }

    private fun resolveSubtitleMime(): String {
        val ext = subtitleName?.substringAfterLast('.', "")?.lowercase(Locale.ROOT) ?: ""
        return when (ext) {
            "vtt" -> "text/vtt"
            "ass", "ssa" -> "text/x-ssa"
            else -> "application/x-subrip"
        }
    }

    private fun sendSimpleError(out: OutputStream, code: Int, message: String) {
        val body = message.toByteArray(StandardCharsets.UTF_8)
        val response = "HTTP/1.1 $code $message\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(response.toByteArray(StandardCharsets.US_ASCII))
        out.write(body)
    }
}
