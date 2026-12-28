package ir.localcast.sender

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.FileInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class StreamingServer(
    private val context: Context,
    private val port: Int,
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

    fun start(): Boolean {
        if (!running.compareAndSet(false, true)) return true
        try {
            serverSocket = ServerSocket().apply {
                reuseAddress = true
                bind(java.net.InetSocketAddress(port))
            }
        } catch (_: Exception) {
            running.set(false)
            return false
        }
        executor.execute {
            try {
                while (running.get()) {
                    val socket = try { serverSocket?.accept() ?: break } catch (_: Exception) { break }
                    executor.execute { handleClient(socket) }
                }
            } catch (_: Exception) {}
        }
        return true
    }

    fun stop() {
        running.set(false)
        try { serverSocket?.close() } catch (_: Exception) {}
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
                val fullTarget = parts[1]
                val path = fullTarget.substringBefore("?")
                val queryParams = parseQuery(fullTarget.substringAfter("?", ""))
                val requestedId = queryParams["id"]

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
                val tvName = try {
                    URLDecoder.decode(headers["x-localcast-name"] ?: "TV", "UTF-8").take(40)
                } catch (_: Exception) {
                    "TV"
                }
                if (!PairingStore.check(context, headers["x-localcast-token"], tvName)) {
                    sendSimpleError(out, 403, "Forbidden")
                    out.flush()
                    return
                }
                when (path) {
                    "/playlist" -> sendPlaylist(out)
                    "/status" -> sendStatus(out, requestedId)
                    "/delete" -> {
                        // Removes the entry from the shared list only; the file stays on the phone
                        val all = PlaylistStore.loadItems(context)
                        if (all.removeAll { it.id == requestedId }) {
                            PlaylistStore.saveItems(context, all)
                            android.os.Handler(android.os.Looper.getMainLooper()).post { ShareActivity.onImported?.invoke() }
                            out.write("HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                        } else sendSimpleError(out, 404, "Not Found")
                    }
                    "/thumb" -> sendThumbnail(out, requestedId)
                    "/remote/poll" -> sendRemotePoll(out)
                    "/remote/status" -> receiveRemoteStatus(out, queryParams)
                    "/subtitle" -> sendSubtitle(out, requestedId, method == "HEAD")
                    "/video" -> sendVideo(out, requestedId, headers["range"], method == "HEAD")
                    else -> sendSimpleError(out, 404, "Not Found")
                }
                out.flush()
            } catch (_: Exception) {}
        }
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isBlank()) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (pair in query.split("&")) {
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = URLDecoder.decode(pair.substring(0, eq), "UTF-8")
                val v = URLDecoder.decode(pair.substring(eq + 1), "UTF-8")
                map[k] = v
            }
        }
        return map
    }

    private fun sendPlaylist(out: OutputStream) {
        val items = PlaylistStore.loadItems(context)
        val folders = PlaylistStore.loadFolders(context)
        val activeId = PlaylistStore.getActiveId(context) ?: items.firstOrNull()?.id ?: ""
        val arr = JSONArray()
        for (entry in items) {
            arr.put(entry.toPublicJson(entry.id == activeId))
        }
        val fArr = JSONArray()
        for (f in folders) fArr.put(f)

        val payload = JSONObject().apply {
            put("activeId", activeId)
            put("count", items.size)
            put("folders", fArr)
            put("items", arr)
        }.toString().toByteArray(StandardCharsets.UTF_8)
        writeJson(out, payload)
    }

    private fun sendStatus(out: OutputStream, requestedId: String?) {
        val entry = PlaylistStore.findById(context, requestedId)
        if (entry == null) {
            sendSimpleError(out, 404, "Playlist is empty")
            return
        }
        val payload = entry.toPublicJson(true).apply {
            put("playlistCount", PlaylistStore.loadItems(context).size)
        }.toString().toByteArray(StandardCharsets.UTF_8)
        writeJson(out, payload)
    }

    private fun inferIsAudioFromTitle(title: String): Boolean {
        val low = title.lowercase()
        return listOf(".mp3", ".m4a", ".flac", ".wav", ".ogg", ".aac", ".opus").any { low.endsWith(it) }
    }

    private fun receiveRemoteStatus(out: OutputStream, q: Map<String, String>) {
        val title = q["title"] ?: ""
        val pos = q["pos"]?.toLongOrNull() ?: 0L
        val dur = q["dur"]?.toLongOrNull() ?: 0L
        val playing = q["playing"] == "1"
        val particles = q["particles"]?.let { it == "1" } ?: RemoteCommandBus.isStatusParticles()
        val isAudio = q["isAudio"]?.let { it == "1" } ?: inferIsAudioFromTitle(title)
        val audioTracks = q["audioTracks"] ?: RemoteCommandBus.getStatusAudioTracks()
        val subTracks = q["subTracks"] ?: RemoteCommandBus.getStatusSubTracks()
        RemoteCommandBus.updateStatus(title, pos, dur, playing, particles, isAudio, audioTracks, subTracks)
        RemoteCommandBus.statusSettings = q["st"] ?: ""
        val body = """{"ok":true}""".toByteArray(StandardCharsets.UTF_8)
        val resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${body.size}\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n"
        out.write(resp.toByteArray(StandardCharsets.US_ASCII))
        out.write(body)
    }

    private fun sendRemotePoll(out: OutputStream) {
        val cmd = RemoteCommandBus.poll() ?: ""
        val payload = JSONObject().apply {
            put("cmd", cmd)
        }.toString().toByteArray(StandardCharsets.UTF_8)
        writeJson(out, payload)
    }

    private fun sendThumbnail(out: OutputStream, requestedId: String?) {
        val entry = if (!requestedId.isNullOrBlank()) PlaylistStore.findExactById(context, requestedId)
        else PlaylistStore.findById(context, null)
        if (entry == null) {
            sendSimpleError(out, 404, "Not found")
            return
        }
        val thumbFile = ThumbnailHelper.getOrCreateThumbnailFile(context, entry)
        if (thumbFile == null || !thumbFile.exists()) {
            sendSimpleError(out, 404, "No thumbnail")
            return
        }
        val bytes = thumbFile.readBytes()
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: image/jpeg\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Cache-Control: max-age=86400\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(StandardCharsets.US_ASCII))
        out.write(bytes)
    }

    private fun writeJson(out: OutputStream, bytes: ByteArray) {
        val response = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: application/json; charset=utf-8\r\n")
            append("Content-Length: ${bytes.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(response.toByteArray(StandardCharsets.US_ASCII))
        out.write(bytes)
    }

    private fun sendSubtitle(out: OutputStream, requestedId: String?, headOnly: Boolean) {
        val entry = if (!requestedId.isNullOrBlank()) PlaylistStore.findExactById(context, requestedId)
        else PlaylistStore.findById(context, null)
        val subUriStr = entry?.subtitleUri
        if (entry == null || subUriStr.isNullOrBlank()) {
            sendSimpleError(out, 404, "No subtitle")
            return
        }
        val rawBytes = context.contentResolver.openInputStream(Uri.parse(subUriStr))?.use { it.readBytes() }
        if (rawBytes == null) {
            sendSimpleError(out, 404, "Subtitle unreadable")
            return
        }
        val utf8Bytes = normalizeSubtitleToUtf8(rawBytes)
        val mime = entry.resolveSubtitleMime()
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

    private fun normalizeSubtitleToUtf8(raw: ByteArray): ByteArray {
        if (raw.size >= 3 && raw[0] == 0xEF.toByte() && raw[1] == 0xBB.toByte() && raw[2] == 0xBF.toByte()) {
            return raw.copyOfRange(3, raw.size)
        }
        if (raw.size >= 2 && raw[0] == 0xFF.toByte() && raw[1] == 0xFE.toByte()) {
            return Charset.forName("UTF-16LE").decode(ByteBuffer.wrap(raw, 2, raw.size - 2)).toString()
                .toByteArray(StandardCharsets.UTF_8)
        }
        if (raw.size >= 2 && raw[0] == 0xFE.toByte() && raw[1] == 0xFF.toByte()) {
            return Charset.forName("UTF-16BE").decode(ByteBuffer.wrap(raw, 2, raw.size - 2)).toString()
                .toByteArray(StandardCharsets.UTF_8)
        }
        return try {
            val decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            decoder.decode(ByteBuffer.wrap(raw))
            raw
        } catch (_: Exception) {
            Charset.forName("windows-1256").decode(ByteBuffer.wrap(raw)).toString()
                .toByteArray(StandardCharsets.UTF_8)
        }
    }

    private fun markActivity() {
        lastActivityMs.set(System.currentTimeMillis())
        onActivityChanged(true)
    }

    private fun sendVideo(out: OutputStream, requestedId: String?, rangeHeader: String?, headOnly: Boolean) {
        val entry = if (!requestedId.isNullOrBlank()) PlaylistStore.findExactById(context, requestedId)
        else PlaylistStore.findById(context, null)
        if (entry == null) {
            sendSimpleError(out, 404, "Playlist is empty")
            return
        }
        val videoUri = Uri.parse(entry.uri)
        markActivity()

        val totalLength = resolveVideoSize(videoUri, entry.sizeBytes)
        if (totalLength <= 0L) {
            sendStreamWithoutLength(out, videoUri, entry.mimeType, headOnly)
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
            append("Content-Type: ${entry.mimeType}\r\n")
            append("Accept-Ranges: bytes\r\n")
            append("Content-Length: $contentLength\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(StandardCharsets.US_ASCII))
        out.flush()
        if (headOnly) return

        streamRange(videoUri, start, contentLength, out)
    }

    private fun sendStreamWithoutLength(out: OutputStream, videoUri: Uri, mime: String, headOnly: Boolean) {
        val header = buildString {
            append("HTTP/1.1 200 OK\r\n")
            append("Content-Type: $mime\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(StandardCharsets.US_ASCII))
        out.flush()
        if (headOnly) return

        context.contentResolver.openInputStream(videoUri)?.use { input ->
            val buf = ByteArray(256 * 1024)
            while (running.get()) {
                val read = input.read(buf)
                if (read <= 0) break
                out.write(buf, 0, read)
                lastActivityMs.set(System.currentTimeMillis())
            }
        }
    }

    private fun streamRange(videoUri: Uri, start: Long, length: Long, out: OutputStream) {
        val pfd = try { context.contentResolver.openFileDescriptor(videoUri, "r") } catch (_: Exception) { null }
        if (pfd != null) {
            pfd.use { fd ->
                FileInputStream(fd.fileDescriptor).use { fis ->
                    try { fis.channel.position(start) } catch (_: Exception) { skipFully(fis, start) }
                    copyLimited(fis, length, out)
                }
            }
        } else {
            context.contentResolver.openInputStream(videoUri)?.use { input ->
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
            if (skipped > 0L) remaining -= skipped
            else {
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

    private fun resolveVideoSize(videoUri: Uri, sizeHint: Long): Long {
        if (sizeHint > 0L) return sizeHint
        return try {
            context.contentResolver.openAssetFileDescriptor(videoUri, "r")?.use { it.length } ?: -1L
        } catch (_: Exception) { -1L }
    }

    private fun sendSimpleError(out: OutputStream, code: Int, message: String) {
        val body = message.toByteArray(StandardCharsets.UTF_8)
        val response = "HTTP/1.1 $code $message\r\nContent-Type: text/plain\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(response.toByteArray(StandardCharsets.US_ASCII))
        out.write(body)
    }
}
