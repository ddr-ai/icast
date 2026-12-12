package com.example.network

import android.annotation.SuppressLint
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

data class CastV2Status(
    val connected: Boolean = false,
    val transportId: String? = null,
    val sessionId: String? = null,
    val mediaSessionId: Long? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 0.85f,
    val statusText: String = "Idle"
)

internal data class CastProtobufMessage(
    val protocolVersion: Int = 0,
    val sourceId: String,
    val destinationId: String,
    val namespace: String,
    val payloadType: Int = 0,
    val payloadUtf8: String
)

/**
 * Direct CastV2 (port 8009 TLS protobuf) client for casting to Chromecast and Google TV
 * devices on the local Wi-Fi network without requiring Play Services route binding.
 */
class CastV2Client {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requestCounter = AtomicInteger(1)

    private var socket: SSLSocket? = null
    private var outputStream: OutputStream? = null
    private var readerJob: Job? = null
    private var heartbeatJob: Job? = null

    @Volatile
    private var pendingLoad: PendingCastMedia? = null

    private val _status = MutableStateFlow(CastV2Status())
    val status: StateFlow<CastV2Status> = _status.asStateFlow()

    private data class PendingCastMedia(
        val url: String,
        val title: String,
        val subtitleUrl: String?
    )

    fun connect(host: String, port: Int = 8009) {
        disconnect()
        if (host.isBlank() || host == "cast-route") return

        scope.launch {
            runCatching {
                val sslSocket = createTrustAllSslSocket(host, port)
                socket = sslSocket
                outputStream = sslSocket.outputStream

                _status.value = CastV2Status(connected = true, statusText = "Connected (CastV2)")
                sendConnect("receiver-0")
                sendGetStatus()

                startReader(sslSocket.inputStream)
                startHeartbeat()
            }.onFailure { err ->
                Log.w("BeamCastV2", "CastV2 connect failed ($host:$port): ${err.message}")
                _status.value = CastV2Status(connected = false, statusText = "CastV2 unavailable")
            }
        }
    }

    fun loadMedia(
        host: String,
        port: Int = 8009,
        url: String,
        title: String,
        subtitleUrl: String? = null
    ) {
        val current = _status.value
        if (!current.connected || socket == null || socket?.isClosed == true) {
            pendingLoad = PendingCastMedia(url, title, subtitleUrl)
            connect(host, port)
            return
        }

        val transportId = current.transportId
        if (transportId.isNullOrBlank()) {
            pendingLoad = PendingCastMedia(url, title, subtitleUrl)
            launchDefaultMediaReceiver()
        } else {
            scope.launch {
                sendMediaLoad(transportId, url, title, subtitleUrl)
            }
        }
    }

    fun play() {
        val tId = _status.value.transportId ?: return
        val mId = _status.value.mediaSessionId ?: return
        scope.launch {
            sendJson(
                destinationId = tId,
                namespace = NS_MEDIA,
                payload = JSONObject().apply {
                    put("type", "PLAY")
                    put("mediaSessionId", mId)
                    put("requestId", requestCounter.getAndIncrement())
                }
            )
        }
    }

    fun pause() {
        val tId = _status.value.transportId ?: return
        val mId = _status.value.mediaSessionId ?: return
        scope.launch {
            sendJson(
                destinationId = tId,
                namespace = NS_MEDIA,
                payload = JSONObject().apply {
                    put("type", "PAUSE")
                    put("mediaSessionId", mId)
                    put("requestId", requestCounter.getAndIncrement())
                }
            )
        }
    }

    fun stop() {
        val tId = _status.value.transportId ?: return
        val mId = _status.value.mediaSessionId ?: return
        scope.launch {
            sendJson(
                destinationId = tId,
                namespace = NS_MEDIA,
                payload = JSONObject().apply {
                    put("type", "STOP")
                    put("mediaSessionId", mId)
                    put("requestId", requestCounter.getAndIncrement())
                }
            )
        }
    }

    fun seek(positionMs: Long) {
        val tId = _status.value.transportId ?: return
        val mId = _status.value.mediaSessionId ?: return
        scope.launch {
            sendJson(
                destinationId = tId,
                namespace = NS_MEDIA,
                payload = JSONObject().apply {
                    put("type", "SEEK")
                    put("mediaSessionId", mId)
                    put("currentTime", positionMs.coerceAtLeast(0L) / 1000.0)
                    put("requestId", requestCounter.getAndIncrement())
                }
            )
        }
    }

    fun setVolume(volume: Float) {
        val level = volume.coerceIn(0f, 1f).toDouble()
        scope.launch {
            sendJson(
                destinationId = "receiver-0",
                namespace = NS_RECEIVER,
                payload = JSONObject().apply {
                    put("type", "SET_VOLUME")
                    put("volume", JSONObject().put("level", level))
                    put("requestId", requestCounter.getAndIncrement())
                }
            )
        }
    }

    fun disconnect() {
        pendingLoad = null
        heartbeatJob?.cancel()
        readerJob?.cancel()
        runCatching { socket?.close() }
        socket = null
        outputStream = null
        _status.value = CastV2Status()
    }

    private fun startReader(input: InputStream) {
        readerJob?.cancel()
        readerJob = scope.launch {
            val dataIn = DataInputStream(input)
            try {
                while (isActive) {
                    val len = dataIn.readInt()
                    if (len <= 0 || len > 1024 * 1024) break
                    val bytes = ByteArray(len)
                    dataIn.readFully(bytes)
                    val msg = decodeCastMessage(bytes) ?: continue
                    handleIncomingMessage(msg)
                }
            } catch (_: Exception) {
            } finally {
                _status.update { it.copy(connected = false, statusText = "Disconnected") }
            }
        }
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch {
            while (isActive && _status.value.connected) {
                delay(5000)
                sendJson("receiver-0", NS_HEARTBEAT, JSONObject().put("type", "PING"))
                if (pendingLoad != null && _status.value.transportId == null) {
                    launchDefaultMediaReceiver()
                }
            }
        }
    }

    private fun handleIncomingMessage(msg: CastProtobufMessage) {
        val json = runCatching { JSONObject(msg.payloadUtf8) }.getOrNull() ?: return
        when (json.optString("type")) {
            "PING" -> {
                scope.launch {
                    sendJson("receiver-0", NS_HEARTBEAT, JSONObject().put("type", "PONG"))
                }
            }
            "RECEIVER_STATUS" -> {
                val statusObj = json.optJSONObject("status") ?: return
                val volObj = statusObj.optJSONObject("volume")
                val volLevel = volObj?.optDouble("level", _status.value.volume.toDouble())?.toFloat()
                    ?: _status.value.volume

                val apps = statusObj.optJSONArray("applications")
                var foundTransport: String? = null
                var foundSession: String? = null
                if (apps != null) {
                    for (i in 0 until apps.length()) {
                        val app = apps.optJSONObject(i) ?: continue
                        if (app.optString("appId") == DEFAULT_MEDIA_RECEIVER_APP_ID) {
                            foundTransport = app.optString("transportId").takeIf { it.isNotBlank() }
                            foundSession = app.optString("sessionId").takeIf { it.isNotBlank() }
                            break
                        }
                    }
                }

                val previousTransport = _status.value.transportId
                _status.update {
                    it.copy(
                        transportId = foundTransport,
                        sessionId = foundSession,
                        volume = volLevel
                    )
                }

                if (foundTransport != null && foundTransport != previousTransport) {
                    scope.launch {
                        sendConnect(foundTransport)
                        pendingLoad?.let { media ->
                            pendingLoad = null
                            sendMediaLoad(foundTransport, media.url, media.title, media.subtitleUrl)
                        }
                    }
                }
            }
            "MEDIA_STATUS" -> {
                val statusArr = json.optJSONArray("status") ?: return
                val mediaObj = statusArr.optJSONObject(0) ?: return
                val mSessionId = mediaObj.optLong("mediaSessionId", 0L).takeIf { it > 0L }
                val playerState = mediaObj.optString("playerState")
                val currentSec = mediaObj.optDouble("currentTime", 0.0)
                val durationSec = mediaObj.optJSONObject("media")?.optDouble("duration", 0.0) ?: 0.0

                _status.update {
                    it.copy(
                        mediaSessionId = mSessionId ?: it.mediaSessionId,
                        isPlaying = playerState == "PLAYING",
                        isBuffering = playerState == "BUFFERING",
                        positionMs = (currentSec * 1000.0).toLong().coerceAtLeast(0L),
                        durationMs = (durationSec * 1000.0).toLong().coerceAtLeast(0L),
                        statusText = when (playerState) {
                            "PLAYING" -> "Casting to Chromecast"
                            "BUFFERING" -> "Buffering on Cast"
                            "PAUSED" -> "Paused"
                            else -> it.statusText
                        }
                    )
                }
            }
        }
    }

    private fun launchDefaultMediaReceiver() {
        scope.launch {
            sendJson(
                destinationId = "receiver-0",
                namespace = NS_RECEIVER,
                payload = JSONObject().apply {
                    put("type", "LAUNCH")
                    put("appId", DEFAULT_MEDIA_RECEIVER_APP_ID)
                    put("requestId", requestCounter.getAndIncrement())
                }
            )
        }
    }

    private fun sendConnect(destinationId: String) {
        sendJson(
            destinationId = destinationId,
            namespace = NS_CONNECTION,
            payload = JSONObject().put("type", "CONNECT")
        )
    }

    private fun sendGetStatus() {
        sendJson(
            destinationId = "receiver-0",
            namespace = NS_RECEIVER,
            payload = JSONObject().apply {
                put("type", "GET_STATUS")
                put("requestId", requestCounter.getAndIncrement())
            }
        )
    }

    private fun sendMediaLoad(
        transportId: String,
        url: String,
        title: String,
        subtitleUrl: String?
    ) {
        val contentType = inferContentType(url)
        val mediaObj = JSONObject().apply {
            put("contentId", url)
            put("streamType", "BUFFERED")
            put("contentType", contentType)
            put(
                "metadata",
                JSONObject().apply {
                    put("metadataType", 0)
                    put("title", title)
                }
            )
            if (!subtitleUrl.isNullOrBlank()) {
                put(
                    "tracks",
                    JSONArray().put(
                        JSONObject().apply {
                            put("trackId", 1)
                            put("type", "TEXT")
                            put("trackContentId", subtitleUrl)
                            put("trackContentType", "text/vtt")
                            put("name", "Subtitles")
                            put("language", "en-US")
                            put("subtype", "SUBTITLES")
                        }
                    )
                )
            }
        }

        val loadPayload = JSONObject().apply {
            put("type", "LOAD")
            put("autoplay", true)
            put("currentTime", 0)
            put("media", mediaObj)
            if (!subtitleUrl.isNullOrBlank()) {
                put("activeTrackIds", JSONArray().put(1))
            }
            put("requestId", requestCounter.getAndIncrement())
        }
        sendJson(transportId, NS_MEDIA, loadPayload)
    }

    @Synchronized
    private fun sendJson(destinationId: String, namespace: String, payload: JSONObject) {
        val out = outputStream ?: return
        runCatching {
            val encoded = encodeCastMessage(
                CastProtobufMessage(
                    sourceId = "sender-0",
                    destinationId = destinationId,
                    namespace = namespace,
                    payloadUtf8 = payload.toString()
                )
            )
            val frame = ByteBuffer.allocate(4 + encoded.size)
                .order(ByteOrder.BIG_ENDIAN)
                .putInt(encoded.size)
                .put(encoded)
                .array()
            out.write(frame)
            out.flush()
        }
    }

    private fun inferContentType(url: String): String {
        val clean = url.lowercase().substringBefore("?")
        return when {
            clean.endsWith(".m3u8") -> "application/x-mpegURL"
            clean.endsWith(".mpd") -> "application/dash+xml"
            clean.endsWith(".webm") -> "video/webm"
            else -> "video/mp4"
        }
    }

    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private fun createTrustAllSslSocket(host: String, port: Int): SSLSocket {
        val trustManagers = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        val sslContext = SSLContext.getInstance("TLS")
        sslContext.init(null, trustManagers, SecureRandom())
        val sock = sslContext.socketFactory.createSocket() as SSLSocket
        sock.connect(InetSocketAddress(host, port), 5000)
        sock.startHandshake()
        return sock
    }

    companion object {
        const val DEFAULT_MEDIA_RECEIVER_APP_ID = "CC1AD845"
        private const val NS_CONNECTION = "urn:x-cast:com.google.cast.tp.connection"
        private const val NS_HEARTBEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
        private const val NS_RECEIVER = "urn:x-cast:com.google.cast.receiver"
        private const val NS_MEDIA = "urn:x-cast:com.google.cast.media"

        internal fun encodeCastMessage(msg: CastProtobufMessage): ByteArray {
            val out = ByteArrayOutputStream()
            // Field 1: protocol_version (varint, tag = 0x08)
            out.write(0x08)
            writeVarint(out, msg.protocolVersion.toLong())
            // Field 2: source_id (string, tag = 0x12)
            writeStringField(out, 0x12, msg.sourceId)
            // Field 3: destination_id (string, tag = 0x1A)
            writeStringField(out, 0x1A, msg.destinationId)
            // Field 4: namespace (string, tag = 0x22)
            writeStringField(out, 0x22, msg.namespace)
            // Field 5: payload_type (varint, tag = 0x28)
            out.write(0x28)
            writeVarint(out, msg.payloadType.toLong())
            // Field 6: payload_utf8 (string, tag = 0x32)
            writeStringField(out, 0x32, msg.payloadUtf8)
            return out.toByteArray()
        }

        internal fun decodeCastMessage(data: ByteArray): CastProtobufMessage? {
            var idx = 0
            var version = 0
            var source = ""
            var dest = ""
            var ns = ""
            var payloadType = 0
            var utf8 = ""

            while (idx < data.size) {
                val (tag, nextIdx) = readVarint(data, idx) ?: return null
                idx = nextIdx
                val fieldNumber = (tag ushr 3).toInt()
                val wireType = (tag and 0x07).toInt()
                when (wireType) {
                    0 -> {
                        val (v, after) = readVarint(data, idx) ?: return null
                        idx = after
                        if (fieldNumber == 1) version = v.toInt()
                        if (fieldNumber == 5) payloadType = v.toInt()
                    }
                    2 -> {
                        val (len, afterLen) = readVarint(data, idx) ?: return null
                        val length = len.toInt()
                        if (length < 0 || afterLen + length > data.size) return null
                        val str = String(data, afterLen, length, StandardCharsets.UTF_8)
                        idx = afterLen + length
                        when (fieldNumber) {
                            2 -> source = str
                            3 -> dest = str
                            4 -> ns = str
                            6 -> utf8 = str
                        }
                    }
                    else -> return null
                }
            }
            return CastProtobufMessage(version, source, dest, ns, payloadType, utf8)
        }

        private fun writeStringField(out: ByteArrayOutputStream, tag: Int, value: String) {
            val bytes = value.toByteArray(StandardCharsets.UTF_8)
            out.write(tag)
            writeVarint(out, bytes.size.toLong())
            out.write(bytes)
        }

        private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
            var v = value
            while (true) {
                if ((v and 0x7FL.inv()) == 0L) {
                    out.write(v.toInt())
                    return
                }
                out.write(((v and 0x7FL) or 0x80L).toInt())
                v = v ushr 7
            }
        }

        private fun readVarint(data: ByteArray, start: Int): Pair<Long, Int>? {
            var idx = start
            var shift = 0
            var result = 0L
            while (idx < data.size && shift < 64) {
                val b = data[idx++].toInt() and 0xFF
                result = result or ((b.toLong() and 0x7FL) shl shift)
                if ((b and 0x80) == 0) return result to idx
                shift += 7
            }
            return null
        }
    }
}
