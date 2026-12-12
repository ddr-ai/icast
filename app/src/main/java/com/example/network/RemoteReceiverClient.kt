package com.example.network

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class RemoteReceiverClient {
    private val client = OkHttpClient.Builder()
        .pingInterval(15, TimeUnit.SECONDS)
        .build()

    private var webSocket: WebSocket? = null

    private val _isConnected = MutableStateFlow(false)
    val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

    private val _telemetry = MutableSharedFlow<RemoteStatusTelemetry>(extraBufferCapacity = 32)
    val telemetry: SharedFlow<RemoteStatusTelemetry> = _telemetry.asSharedFlow()

    fun connect(wsUrl: String) {
        disconnect()
        val request = Request.Builder().url(wsUrl).build()
        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                _isConnected.value = true
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching {
                    val json = JSONObject(text)
                    if (json.optString("type") == "STATUS_UPDATE") {
                        _telemetry.tryEmit(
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

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                _isConnected.value = false
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                _isConnected.value = false
            }
        })
    }

    fun sendLoad(url: String, title: String, subtitleUrl: String? = null) {
        val json = JSONObject().apply {
            put("type", "LOAD")
            put("url", url)
            put("title", title)
            put("subtitleUrl", subtitleUrl ?: "")
        }
        webSocket?.send(json.toString())
    }

    fun sendControl(type: String, value: Any? = null) {
        val json = JSONObject().apply {
            put("type", type)
            if (value != null) put("value", value)
        }
        webSocket?.send(json.toString())
    }

    fun disconnect() {
        runCatching { webSocket?.close(1000, "Disconnected") }
        webSocket = null
        _isConnected.value = false
    }
}
