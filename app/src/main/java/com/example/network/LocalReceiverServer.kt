package com.example.network

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.data.model.DeveloperConfig
import com.example.data.model.GitHubReleaseInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import android.util.Base64

sealed class ReceiverCommand {
    data class Load(
        val url: String,
        val title: String,
        val subtitleUrl: String? = null
    ) : ReceiverCommand()
    data object Play : ReceiverCommand()
    data object Pause : ReceiverCommand()
    data object Stop : ReceiverCommand()
    data class Seek(val positionMs: Long) : ReceiverCommand()
    data class SetVolume(val volume: Float) : ReceiverCommand()
    data class SetSpeed(val speed: Float) : ReceiverCommand()
    data class SetSubtitle(val url: String?) : ReceiverCommand()
}

data class RemoteStatusTelemetry(
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 0.85f,
    val qualityLabel: String = "Auto (ABR)"
)

class LocalReceiverServer(
    private val context: Context,
    private val gitHubRepo: GitHubReleaseRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val proxyClient = OkHttpClient.Builder().followRedirects(true).build()
    private val udnUuid = UUID.randomUUID().toString()

    private var serverSocket: ServerSocket? = null
    private val wsClients = CopyOnWriteArrayList<WebSocketSession>()
    private val localMediaMap = ConcurrentHashMap<String, Uri>()

    private var currentConfig = DeveloperConfig()
    private var latestRelease: GitHubReleaseInfo? = null

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _boundPort = MutableStateFlow(8080)
    val boundPort: StateFlow<Int> = _boundPort.asStateFlow()

    private val _connectedClients = MutableStateFlow(0)
    val connectedClients: StateFlow<Int> = _connectedClients.asStateFlow()

    private val _incomingCommands = MutableSharedFlow<ReceiverCommand>(extraBufferCapacity = 32)
    val incomingCommands: SharedFlow<ReceiverCommand> = _incomingCommands.asSharedFlow()

    private val _remoteTelemetry = MutableSharedFlow<RemoteStatusTelemetry>(extraBufferCapacity = 32)
    val remoteTelemetry: SharedFlow<RemoteStatusTelemetry> = _remoteTelemetry.asSharedFlow()

    fun updateMetadata(config: DeveloperConfig, release: GitHubReleaseInfo?) {
        currentConfig = config
        latestRelease = release
    }

    fun start(port: Int = 8080) {
        if (_isRunning.value && _boundPort.value == port) return
        stop()
        scope.launch {
            val chosenPort = bindServerSocket(port) ?: return@launch
            _boundPort.value = chosenPort
            _isRunning.value = true

            while (scope.isActive) {
                val socket = runCatching { serverSocket?.accept() }.getOrNull() ?: break
                scope.launch { handleClient(socket) }
            }
            _isRunning.value = false
        }
    }

    private fun bindServerSocket(preferredPort: Int): Int? {
        return runCatching {
            serverSocket = ServerSocket(preferredPort, 32, InetAddress.getByName("0.0.0.0"))
            preferredPort
        }.getOrElse {
            runCatching {
                serverSocket = ServerSocket(0, 32, InetAddress.getByName("0.0.0.0"))
                serverSocket?.localPort
            }.getOrNull()
        }
    }

    fun stop() {
        wsClients.forEach { it.close() }
        wsClients.clear()
        _connectedClients.value = 0
        runCatching { serverSocket?.close() }
        serverSocket = null
        _isRunning.value = false
    }

    fun registerLocalUri(uri: Uri): Pair<String, String> {
        val id = UUID.randomUUID().toString().take(8)
        localMediaMap[id] = uri
        val name = queryFileName(uri) ?: "local_media_$id"
        val ip = NetworkUtils.getLocalIpv4Address()
        return name to "http://$ip:${_boundPort.value}/local-media/$id"
    }

    fun broadcastCommand(jsonCommand: String) {
        scope.launch {
            val dead = mutableListOf<WebSocketSession>()
            wsClients.forEach { session ->
                if (!session.sendText(jsonCommand)) {
                    dead.add(session)
                }
            }
            if (dead.isNotEmpty()) {
                wsClients.removeAll(dead.toSet())
                _connectedClients.value = wsClients.size
            }
        }
    }

    fun sendLoadToWebReceivers(url: String, title: String, subtitleUrl: String? = null) {
        val obj = JSONObject().apply {
            put("type", "LOAD")
            put("url", url)
            put("title", title)
            put("subtitleUrl", subtitleUrl ?: "")
        }
        broadcastCommand(obj.toString())
    }

    fun sendControlToWebReceivers(type: String, value: Any? = null) {
        val obj = JSONObject().apply {
            put("type", type)
            if (value != null) put("value", value)
        }
        broadcastCommand(obj.toString())
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 0
            val input = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())

            val requestLine = readHttpLine(input) ?: run {
                socket.close()
                return
            }
            val parts = requestLine.split(" ")
            if (parts.size < 2) {
                socket.close()
                return
            }
            val method = parts[0].uppercase()
            val rawPath = parts[1]

            val headers = mutableMapOf<String, String>()
            while (true) {
                val line = readHttpLine(input) ?: break
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase()] =
                        line.substring(colon + 1).trim()
                }
            }

            val path = rawPath.substringBefore("?")
            val query = rawPath.substringAfter("?", "")

            if (headers["upgrade"]?.equals("websocket", ignoreCase = true) == true && path == "/ws") {
                handleWebSocketUpgrade(socket, input, output, headers)
                return
            }

            when {
                path == "/" || path == "/receiver" -> {
                    val html = buildWebReceiverHtml(currentConfig.receiverName)
                    writeHttpResponse(output, 200, "text/html; charset=utf-8", html.toByteArray(StandardCharsets.UTF_8))
                }
                path == "/description.xml" -> {
                    val xml = buildUpnpDescriptionXml(currentConfig.receiverName)
                    writeHttpResponse(output, 200, "text/xml; charset=utf-8", xml.toByteArray(StandardCharsets.UTF_8))
                }
                path == "/status" -> {
                    val statusJson = JSONObject().apply {
                        put("name", currentConfig.receiverName)
                        put("port", _boundPort.value)
                        put("clients", wsClients.size)
                        put("ip", NetworkUtils.getLocalIpv4Address())
                    }.toString()
                    writeHttpResponse(output, 200, "application/json", statusJson.toByteArray(StandardCharsets.UTF_8))
                }
                path == "/source.json" || path == "/altstore.json" -> {
                    val json = gitHubRepo.buildIpaRepoSourceJson(currentConfig, latestRelease)
                    writeHttpResponse(output, 200, "application/json", json.toByteArray(StandardCharsets.UTF_8))
                }
                path == "/install" -> {
                    val html = buildTvInstallHtml(
                        receiverName = currentConfig.receiverName,
                        hostIp = NetworkUtils.getLocalIpv4Address(),
                        port = _boundPort.value
                    )
                    writeHttpResponse(output, 200, "text/html; charset=utf-8", html.toByteArray(StandardCharsets.UTF_8))
                }
                path == "/beamcast-tv.apk" -> {
                    serveInstalledApk(headers["range"], headOnly = (method == "HEAD"), output = output)
                }
                path.startsWith("/local-media/") -> {
                    val mediaId = path.removePrefix("/local-media/")
                    val uri = localMediaMap[mediaId]
                    if (uri != null) {
                        serveContentUri(uri, headers["range"], output)
                    } else {
                        writeHttpResponse(output, 404, "text/plain", "Not Found".toByteArray())
                    }
                }
                path == "/proxy" && currentConfig.enableCorsProxy -> {
                    val targetUrl = extractQueryParam(query, "url")
                    if (targetUrl != null) {
                        serveProxiedUrl(targetUrl, headers["range"], output)
                    } else {
                        writeHttpResponse(output, 400, "text/plain", "Missing url param".toByteArray())
                    }
                }
                method == "OPTIONS" -> {
                    writeHttpResponse(output, 204, "text/plain", ByteArray(0))
                }
                else -> {
                    writeHttpResponse(output, 404, "text/plain", "Not Found".toByteArray())
                }
            }
            output.flush()
            socket.close()
        } catch (_: Exception) {
            runCatching { socket.close() }
        }
    }

    private fun handleWebSocketUpgrade(
        socket: Socket,
        input: InputStream,
        output: OutputStream,
        headers: Map<String, String>
    ) {
        val key = headers["sec-websocket-key"] ?: run {
            socket.close()
            return
        }
        val magic = "${key}258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        val sha1 = MessageDigest.getInstance("SHA-1").digest(magic.toByteArray(StandardCharsets.UTF_8))
        val acceptKey = Base64.encodeToString(sha1, Base64.NO_WRAP)

        val handshake = buildString {
            append("HTTP/1.1 101 Switching Protocols\r\n")
            append("Upgrade: websocket\r\n")
            append("Connection: Upgrade\r\n")
            append("Sec-WebSocket-Accept: $acceptKey\r\n")
            append("\r\n")
        }
        output.write(handshake.toByteArray(StandardCharsets.US_ASCII))
        output.flush()

        val session = WebSocketSession(socket, output)
        wsClients.add(session)
        _connectedClients.value = wsClients.size

        try {
            while (scope.isActive && !socket.isClosed) {
                val text = readWebSocketFrame(input) ?: break
                handleIncomingWsMessage(text)
            }
        } catch (_: Exception) {
        } finally {
            wsClients.remove(session)
            _connectedClients.value = wsClients.size
            session.close()
        }
    }

    private fun handleIncomingWsMessage(raw: String) {
        runCatching {
            val json = JSONObject(raw)
            when (json.optString("type")) {
                "LOAD" -> _incomingCommands.tryEmit(
                    ReceiverCommand.Load(
                        url = json.optString("url"),
                        title = json.optString("title", "Remote Stream"),
                        subtitleUrl = json.optString("subtitleUrl").takeIf { it.isNotBlank() }
                    )
                )
                "PLAY" -> _incomingCommands.tryEmit(ReceiverCommand.Play)
                "PAUSE" -> _incomingCommands.tryEmit(ReceiverCommand.Pause)
                "STOP" -> _incomingCommands.tryEmit(ReceiverCommand.Stop)
                "SEEK" -> _incomingCommands.tryEmit(ReceiverCommand.Seek(json.optLong("value", 0L)))
                "SET_VOLUME" -> _incomingCommands.tryEmit(ReceiverCommand.SetVolume(json.optDouble("value", 0.85).toFloat()))
                "SET_SPEED" -> _incomingCommands.tryEmit(ReceiverCommand.SetSpeed(json.optDouble("value", 1.0).toFloat()))
                "SET_SUBTITLE" -> _incomingCommands.tryEmit(
                    ReceiverCommand.SetSubtitle(json.optString("value").takeIf { it.isNotBlank() })
                )
                "STATUS_UPDATE" -> {
                    _remoteTelemetry.tryEmit(
                        RemoteStatusTelemetry(
                            isPlaying = json.optBoolean("isPlaying", false),
                            isBuffering = json.optBoolean("isBuffering", false),
                            positionMs = json.optLong("positionMs", 0L),
                            durationMs = json.optLong("durationMs", 0L),
                            volume = json.optDouble("volume", 0.85).toFloat(),
                            qualityLabel = json.optString("quality", "Auto (ABR)")
                        )
                    )
                }
            }
        }
    }

    private fun readWebSocketFrame(input: InputStream): String? {
        val b1 = input.read()
        if (b1 == -1) return null
        val opcode = b1 and 0x0F
        if (opcode == 0x8) return null // Close frame

        val b2 = input.read()
        if (b2 == -1) return null
        val masked = (b2 and 0x80) != 0
        var length = (b2 and 0x7F).toLong()

        if (length == 126L) {
            val ext1 = input.read()
            val ext2 = input.read()
            if (ext1 == -1 || ext2 == -1) return null
            length = ((ext1 shl 8) or ext2).toLong()
        } else if (length == 127L) {
            var len = 0L
            for (i in 0 until 8) {
                val next = input.read()
                if (next == -1) return null
                len = (len shl 8) or next.toLong()
            }
            length = len
        }

        val maskKey = if (masked) {
            ByteArray(4).also { key ->
                var read = 0
                while (read < 4) {
                    val r = input.read(key, read, 4 - read)
                    if (r == -1) return null
                    read += r
                }
            }
        } else null

        if (length > 1024 * 1024) return null
        val payload = ByteArray(length.toInt())
        var offset = 0
        while (offset < payload.size) {
            val r = input.read(payload, offset, payload.size - offset)
            if (r == -1) return null
            offset += r
        }

        if (maskKey != null) {
            for (i in payload.indices) {
                payload[i] = (payload[i].toInt() xor maskKey[i % 4].toInt()).toByte()
            }
        }
        return if (opcode == 0x1) String(payload, StandardCharsets.UTF_8) else ""
    }

    private fun serveContentUri(uri: Uri, rangeHeader: String?, output: OutputStream) {
        val mime = context.contentResolver.getType(uri) ?: "video/mp4"
        val pfd = context.contentResolver.openAssetFileDescriptor(uri, "r")
        val totalLen = pfd?.length ?: -1L
        pfd?.close()

        val input = context.contentResolver.openInputStream(uri) ?: run {
            writeHttpResponse(output, 404, "text/plain", "Unavailable".toByteArray())
            return
        }

        input.use { stream ->
            if (rangeHeader != null && rangeHeader.startsWith("bytes=") && totalLen > 0) {
                val range = rangeHeader.removePrefix("bytes=").split("-")
                val start = range.getOrNull(0)?.toLongOrNull() ?: 0L
                val end = range.getOrNull(1)?.toLongOrNull() ?: (totalLen - 1)
                val clampedEnd = end.coerceAtMost(totalLen - 1)
                val chunkLen = (clampedEnd - start + 1).coerceAtLeast(0L)

                stream.skip(start)
                val header = buildString {
                    append("HTTP/1.1 206 Partial Content\r\n")
                    append("Content-Type: $mime\r\n")
                    append("Content-Length: $chunkLen\r\n")
                    append("Content-Range: bytes $start-$clampedEnd/$totalLen\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(header.toByteArray(StandardCharsets.US_ASCII))
                copyBounded(stream, output, chunkLen)
            } else {
                val header = buildString {
                    append("HTTP/1.1 200 OK\r\n")
                    append("Content-Type: $mime\r\n")
                    if (totalLen > 0) append("Content-Length: $totalLen\r\n")
                    append("Accept-Ranges: bytes\r\n")
                    append("Access-Control-Allow-Origin: *\r\n")
                    append("Connection: close\r\n\r\n")
                }
                output.write(header.toByteArray(StandardCharsets.US_ASCII))
                stream.copyTo(output, 16384)
            }
        }
    }

    private fun serveInstalledApk(rangeHeader: String?, headOnly: Boolean, output: OutputStream) {
        val sourcePath = runCatching { context.applicationInfo?.sourceDir }.getOrNull()
        val apkFile = sourcePath?.let(::File)
        if (apkFile == null || !apkFile.exists() || !apkFile.canRead()) {
            writeHttpResponse(output, 404, "text/plain", "APK package unavailable".toByteArray())
            return
        }

        val totalLen = apkFile.length()
        val mime = "application/vnd.android.package-archive"
        val disposition = "attachment; filename=\"BeamCast-tv.apk\""

        if (rangeHeader != null && rangeHeader.startsWith("bytes=") && totalLen > 0) {
            val range = rangeHeader.removePrefix("bytes=").split("-")
            val start = (range.getOrNull(0)?.toLongOrNull() ?: 0L).coerceIn(0L, totalLen - 1)
            val end = (range.getOrNull(1)?.toLongOrNull() ?: (totalLen - 1)).coerceIn(start, totalLen - 1)
            val chunkLen = (end - start + 1).coerceAtLeast(0L)

            val header = buildString {
                append("HTTP/1.1 206 Partial Content\r\n")
                append("Content-Type: $mime\r\n")
                append("Content-Disposition: $disposition\r\n")
                append("Content-Length: $chunkLen\r\n")
                append("Content-Range: bytes $start-$end/$totalLen\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(header.toByteArray(StandardCharsets.US_ASCII))
            if (!headOnly) {
                FileInputStream(apkFile).use { stream ->
                    var skipped = 0L
                    while (skipped < start) {
                        val s = stream.skip(start - skipped)
                        if (s <= 0) break
                        skipped += s
                    }
                    copyBounded(stream, output, chunkLen)
                }
            }
        } else {
            val header = buildString {
                append("HTTP/1.1 200 OK\r\n")
                append("Content-Type: $mime\r\n")
                append("Content-Disposition: $disposition\r\n")
                append("Content-Length: $totalLen\r\n")
                append("Accept-Ranges: bytes\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(header.toByteArray(StandardCharsets.US_ASCII))
            if (!headOnly) {
                FileInputStream(apkFile).use { stream ->
                    stream.copyTo(output, 16384)
                }
            }
        }
    }

    private fun serveProxiedUrl(targetUrl: String, rangeHeader: String?, output: OutputStream) {
        val reqBuilder = Request.Builder().url(targetUrl).get()
        if (!rangeHeader.isNullOrBlank()) reqBuilder.header("Range", rangeHeader)

        proxyClient.newCall(reqBuilder.build()).execute().use { resp ->
            val contentType = resp.header("Content-Type") ?: "application/octet-stream"
            val bodyStream = resp.body?.byteStream() ?: run {
                writeHttpResponse(output, 502, "text/plain", "Bad Gateway".toByteArray())
                return
            }
            val header = buildString {
                append("HTTP/1.1 ${resp.code} ${resp.message.ifBlank { "OK" }}\r\n")
                append("Content-Type: $contentType\r\n")
                resp.header("Content-Length")?.let { append("Content-Length: $it\r\n") }
                resp.header("Content-Range")?.let { append("Content-Range: $it\r\n") }
                append("Accept-Ranges: bytes\r\n")
                append("Access-Control-Allow-Origin: *\r\n")
                append("Connection: close\r\n\r\n")
            }
            output.write(header.toByteArray(StandardCharsets.US_ASCII))
            bodyStream.copyTo(output, 16384)
        }
    }

    private fun copyBounded(input: InputStream, output: OutputStream, bytesToCopy: Long) {
        val buffer = ByteArray(16384)
        var remaining = bytesToCopy
        while (remaining > 0) {
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (read == -1) break
            output.write(buffer, 0, read)
            remaining -= read
        }
    }

    private fun writeHttpResponse(output: OutputStream, code: Int, contentType: String, body: ByteArray) {
        val statusText = when (code) {
            200 -> "OK"
            204 -> "No Content"
            400 -> "Bad Request"
            404 -> "Not Found"
            else -> "Error"
        }
        val headers = buildString {
            append("HTTP/1.1 $code $statusText\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Access-Control-Allow-Methods: GET, POST, OPTIONS\r\n")
            append("Connection: close\r\n\r\n")
        }
        output.write(headers.toByteArray(StandardCharsets.US_ASCII))
        if (body.isNotEmpty()) output.write(body)
    }

    private fun readHttpLine(input: InputStream): String? {
        val baos = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val cur = input.read()
            if (cur == -1) {
                return if (baos.size() == 0) null else baos.toString("UTF-8")
            }
            if (cur == '\n'.code) {
                val bytes = baos.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, StandardCharsets.UTF_8)
            }
            baos.write(cur)
            prev = cur
        }
    }

    private fun extractQueryParam(query: String, key: String): String? {
        return query.split("&")
            .mapNotNull {
                val eq = it.indexOf('=')
                if (eq > 0 && it.substring(0, eq) == key) {
                    URLDecoder.decode(it.substring(eq + 1), "UTF-8")
                } else null
            }
            .firstOrNull()
    }

    private fun queryFileName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun buildUpnpDescriptionXml(receiverName: String): String = """
        <?xml version="1.0" encoding="utf-8"?>
        <root xmlns="urn:schemas-upnp-org:device-1-0">
          <specVersion><major>1</major><minor>0</minor></specVersion>
          <device>
            <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
            <friendlyName>$receiverName</friendlyName>
            <manufacturer>BeamCast</manufacturer>
            <modelName>BeamCast Smart Receiver</modelName>
            <UDN>uuid:$udnUuid</UDN>
          </device>
        </root>
    """.trimIndent()

    private fun buildWebReceiverHtml(receiverName: String): String = """
        <!DOCTYPE html>
        <html lang="en">
        <head>
          <meta charset="UTF-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0" />
          <title>$receiverName — Web Receiver</title>
          <script src="https://cdn.jsdelivr.net/npm/hls.js@latest"></script>
          <style>
            * { box-sizing: border-box; margin: 0; padding: 0; }
            body { background: #0B0E14; color: #F1F5F9; font-family: system-ui, -apple-system, sans-serif; height: 100vh; overflow: hidden; display: flex; flex-direction: column; justify-content: center; align-items: center; }
            #stage { position: relative; width: 100%; height: 100%; display: flex; align-items: center; justify-content: center; background: radial-gradient(circle at 20% 20%, #0C2D42 0%, #0B0E14 65%); }
            video { width: 100%; height: 100%; object-fit: contain; background: #000; display: none; }
            #idle { text-align: center; padding: 32px; max-width: 680px; }
            .badge { display: inline-block; padding: 6px 14px; border-radius: 999px; background: rgba(56,189,248,0.16); color: #38BDF8; font-size: 13px; font-weight: 600; letter-spacing: 0.06em; margin-bottom: 18px; }
            h1 { font-size: 36px; margin-bottom: 12px; }
            p { color: #94A3B8; font-size: 17px; line-height: 1.5; }
            #hud { position: absolute; bottom: 24px; left: 24px; right: 24px; display: flex; justify-content: space-between; align-items: center; padding: 14px 20px; border-radius: 16px; background: rgba(19, 24, 34, 0.85); border: 1px solid #2B374D; backdrop-filter: blur(12px); transition: opacity 0.3s; }
            .dot { width: 10px; height: 10px; border-radius: 50%; background: #10B981; display: inline-block; margin-right: 8px; }
            #title { font-weight: 600; font-size: 16px; }
            #meta { color: #38BDF8; font-family: monospace; font-size: 13px; }
          </style>
        </head>
        <body>
          <div id="stage">
            <div id="idle">
              <div class="badge">BEAMCAST SMART TV WEB RECEIVER</div>
              <h1>$receiverName</h1>
              <p>Connected on local network. Cast any HLS, DASH, MP4, or local video stream from the BeamCast sender app.</p>
            </div>
            <video id="video" controls playsinline crossorigin="anonymous"></video>
            <div id="hud">
              <div><span class="dot" id="dot"></span><span id="title">Ready for cast stream…</span></div>
              <div id="meta">WS: Connecting</div>
            </div>
          </div>
          <script>
            const video = document.getElementById('video');
            const idle = document.getElementById('idle');
            const titleEl = document.getElementById('title');
            const metaEl = document.getElementById('meta');
            const dotEl = document.getElementById('dot');
            let hls = null;
            let ws = null;

            function connectWs() {
              const proto = location.protocol === 'https:' ? 'wss:' : 'ws:';
              ws = new WebSocket(proto + '//' + location.host + '/ws');
              ws.onopen = () => { metaEl.textContent = 'WS: Live Sync'; dotEl.style.background = '#10B981'; };
              ws.onclose = () => { metaEl.textContent = 'WS: Reconnecting…'; dotEl.style.background = '#F59E0B'; setTimeout(connectWs, 2000); };
              ws.onmessage = (ev) => {
                const msg = JSON.parse(ev.data);
                if (msg.type === 'LOAD') loadStream(msg.url, msg.title, msg.subtitleUrl);
                if (msg.type === 'PLAY') video.play();
                if (msg.type === 'PAUSE') video.pause();
                if (msg.type === 'STOP') { video.pause(); video.style.display = 'none'; idle.style.display = 'block'; }
                if (msg.type === 'SEEK') video.currentTime = (msg.value || 0) / 1000;
                if (msg.type === 'SET_VOLUME') video.volume = Math.max(0, Math.min(1, msg.value || 1));
                if (msg.type === 'SET_SPEED') video.playbackRate = msg.value || 1;
                if (msg.type === 'SET_SUBTITLE') attachSubtitle(msg.value);
              };
            }

            function attachSubtitle(subUrl) {
              while (video.firstChild) video.removeChild(video.firstChild);
              if (!subUrl) return;
              const track = document.createElement('track');
              track.kind = 'subtitles';
              track.label = 'Subtitles';
              track.srclang = 'en';
              track.src = subUrl;
              track.default = true;
              video.appendChild(track);
              if (video.textTracks[0]) video.textTracks[0].mode = 'showing';
            }

            function loadStream(url, title, subUrl) {
              idle.style.display = 'none';
              video.style.display = 'block';
              titleEl.textContent = title || 'Streaming Media';
              if (hls) { hls.destroy(); hls = null; }
              if (url.includes('.m3u8') && window.Hls && Hls.isSupported()) {
                hls = new Hls();
                hls.loadSource(url);
                hls.attachMedia(video);
                hls.on(Hls.Events.MANIFEST_PARSED, () => video.play().catch(() => {}));
                hls.on(Hls.Events.LEVEL_SWITCHED, (_, data) => {
                  const lvl = hls.levels[data.level];
                  if (lvl) metaEl.textContent = 'HLS • ' + (lvl.height || '?') + 'p • ' + Math.round((lvl.bitrate || 0)/1000) + ' kbps';
                });
              } else {
                video.src = url;
                video.play().catch(() => {});
              }
              attachSubtitle(subUrl);
            }

            setInterval(() => {
              if (ws && ws.readyState === 1 && video.style.display === 'block') {
                ws.send(JSON.stringify({
                  type: 'STATUS_UPDATE',
                  isPlaying: !video.paused,
                  isBuffering: video.readyState < 3,
                  positionMs: Math.round((video.currentTime || 0) * 1000),
                  durationMs: Math.round((video.duration || 0) * 1000),
                  volume: video.volume
                }));
              }
            }, 1000);

            connectWs();
          </script>
        </body>
        </html>
    """.trimIndent()

    private class WebSocketSession(
        private val socket: Socket,
        private val output: OutputStream
    ) {
        @Synchronized
        fun sendText(text: String): Boolean {
            return runCatching {
                val data = text.toByteArray(StandardCharsets.UTF_8)
                val header = ByteArrayOutputStream()
                header.write(0x81)
                when {
                    data.size <= 125 -> header.write(data.size)
                    data.size <= 65535 -> {
                        header.write(126)
                        header.write((data.size shr 8) and 0xFF)
                        header.write(data.size and 0xFF)
                    }
                    else -> {
                        header.write(127)
                        val len = data.size.toLong()
                        for (shift in 56 downTo 0 step 8) {
                            header.write(((len ushr shift) and 0xFF).toInt())
                        }
                    }
                }
                output.write(header.toByteArray())
                output.write(data)
                output.flush()
                true
            }.getOrElse { false }
        }

        fun close() {
            runCatching { socket.close() }
        }
    }

    companion object {
        fun buildTvInstallHtml(receiverName: String, hostIp: String, port: Int): String {
            val apkUrl = "http://$hostIp:$port/beamcast-tv.apk"
            val receiverUrl = "http://$hostIp:$port/receiver"
            return """
                <!DOCTYPE html>
                <html lang="en">
                <head>
                  <meta charset="UTF-8" />
                  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
                  <title>Install $receiverName on Google TV</title>
                  <style>
                    * { box-sizing: border-box; margin: 0; padding: 0; }
                    body { background: #0B0E14; color: #F1F5F9; font-family: system-ui, -apple-system, sans-serif; padding: 32px 20px; display: flex; justify-content: center; }
                    .card { max-width: 720px; width: 100%; background: #131822; border: 1px solid #2B374D; border-radius: 20px; padding: 28px; }
                    .badge { display: inline-block; padding: 6px 12px; border-radius: 999px; background: rgba(56,189,248,0.16); color: #38BDF8; font-size: 12px; font-weight: 700; letter-spacing: 0.06em; margin-bottom: 14px; }
                    h1 { font-size: 28px; margin-bottom: 10px; }
                    p { color: #94A3B8; font-size: 15px; line-height: 1.55; margin-bottom: 18px; }
                    .btn { display: inline-block; background: #38BDF8; color: #0B0E14; font-weight: 700; text-decoration: none; padding: 14px 22px; border-radius: 12px; margin-right: 12px; margin-bottom: 12px; }
                    .btn-secondary { display: inline-block; background: #1D2535; color: #F1F5F9; border: 1px solid #2B374D; font-weight: 600; text-decoration: none; padding: 14px 20px; border-radius: 12px; margin-bottom: 12px; }
                    .steps { margin-top: 18px; background: #0B0E14; border: 1px solid #232D40; border-radius: 14px; padding: 18px; }
                    .steps li { margin-left: 20px; margin-bottom: 10px; color: #CBD5E1; font-size: 14px; line-height: 1.5; }
                    code { background: #1D2535; color: #38BDF8; padding: 2px 6px; border-radius: 6px; font-family: monospace; }
                  </style>
                </head>
                <body>
                  <div class="card">
                    <div class="badge">CHROMECAST WITH GOOGLE TV SIDELOAD</div>
                    <h1>Install BeamCast TV Receiver</h1>
                    <p>Download the BeamCast Android TV APK directly over your local Wi-Fi network without Google Play Store.</p>
                    <a class="btn" href="/beamcast-tv.apk">Download BeamCast-tv.apk</a>
                    <a class="btn-secondary" href="/receiver">Open Instant Web Receiver</a>
                    <div class="steps">
                      <ol>
                        <li>On Chromecast with Google TV, open <strong>Settings &gt; System &gt; About</strong> and click <strong>Android TV OS build</strong> 7 times to enable Developer Options.</li>
                        <li>Enable <strong>Install unknown apps</strong> for your TV browser or the <em>Downloader</em> app, then download <code>$apkUrl</code>.</li>
                        <li>Once installed, launch <strong>BeamCast</strong> from your Apps row and switch to <strong>TV Receiver</strong> mode (or connect via <code>$receiverUrl</code> without installing).</li>
                      </ol>
                    </div>
                  </div>
                </body>
                </html>
            """.trimIndent()
        }
    }
}
