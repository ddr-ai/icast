package com.example.network

import com.example.data.model.CastDevice
import com.example.data.model.CastProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.net.URI
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

data class DlnaPositionInfo(
    val positionMs: Long,
    val durationMs: Long,
    val trackUri: String
)

class DlnaSoapClient {
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()

    suspend fun fetchDeviceDescriptor(
        locationUrl: String,
        fallbackHost: String,
        protocolHint: CastProtocol = CastProtocol.UPNP_DLNA
    ): CastDevice? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder().url(locationUrl).get().build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val xml = response.body?.string() ?: return@withContext null
                parseUpnpDescriptor(xml, locationUrl, fallbackHost, protocolHint)
            }
        }.getOrNull()
    }

    internal fun parseUpnpDescriptor(
        xml: String,
        locationUrl: String,
        fallbackHost: String,
        protocolHint: CastProtocol
    ): CastDevice? {
        val doc = runCatching {
            val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = false }
            factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        }.getOrNull() ?: return null

        fun firstTagText(tag: String): String {
            val nodes = doc.getElementsByTagName(tag)
            return if (nodes.length > 0) nodes.item(0).textContent?.trim().orEmpty() else ""
        }

        val friendlyName = firstTagText("friendlyName")
        val manufacturer = firstTagText("manufacturer")
        val modelName = firstTagText("modelName")
        val udn = firstTagText("UDN")
        val deviceType = firstTagText("deviceType")

        var avTransportUrl: String? = null
        var renderingControlUrl: String? = null

        val services = doc.getElementsByTagName("service")
        for (i in 0 until services.length) {
            val serviceEl = services.item(i) as? Element ?: continue
            val sType = serviceEl.getElementsByTagName("serviceType")
                .let { if (it.length > 0) it.item(0).textContent?.trim().orEmpty() else "" }
            val cUrl = serviceEl.getElementsByTagName("controlURL")
                .let { if (it.length > 0) it.item(0).textContent?.trim().orEmpty() else "" }
            if (sType.contains("AVTransport", ignoreCase = true) && cUrl.isNotBlank()) {
                avTransportUrl = resolveUrl(locationUrl, cUrl)
            } else if (sType.contains("RenderingControl", ignoreCase = true) && cUrl.isNotBlank()) {
                renderingControlUrl = resolveUrl(locationUrl, cUrl)
            }
        }

        val uri = runCatching { URI(locationUrl) }.getOrNull()
        val host = uri?.host ?: fallbackHost
        val port = if (uri != null && uri.port > 0) uri.port else 80
        val resolvedProtocol = when {
            avTransportUrl != null -> CastProtocol.UPNP_DLNA
            deviceType.contains("dial", ignoreCase = true) || protocolHint == CastProtocol.DIAL -> CastProtocol.DIAL
            else -> protocolHint
        }

        val displayName = friendlyName.ifBlank { modelName.ifBlank { "UPnP Receiver ($host)" } }
        return CastDevice(
            id = udn.ifBlank { "${resolvedProtocol.name}:$host:$port" },
            name = displayName,
            host = host,
            port = port,
            protocol = resolvedProtocol,
            modelName = modelName,
            manufacturer = manufacturer,
            avTransportControlUrl = avTransportUrl,
            renderingControlUrl = renderingControlUrl,
            locationUrl = locationUrl
        )
    }

    suspend fun setAvTransportUri(
        controlUrl: String,
        mediaUrl: String,
        title: String,
        subtitleUrl: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val escapedUrl = escapeXml(mediaUrl)
        val escapedTitle = escapeXml(title)
        val subTag = if (!subtitleUrl.isNullOrBlank()) {
            val escSub = escapeXml(subtitleUrl)
            """&lt;res protocolInfo="http-get:*:text/vtt:*"&gt;$escSub&lt;/res&gt;&lt;sec:CaptionInfoEx sec:type="vtt"&gt;$escSub&lt;/sec:CaptionInfoEx&gt;"""
        } else ""

        val didl = """&lt;DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/" xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:upnp="urn:schemas-upnp-org:metadata-1-0/upnp/" xmlns:sec="http://www.sec.co.kr/"&gt;&lt;item id="0" parentID="-1" restricted="1"&gt;&lt;dc:title&gt;$escapedTitle&lt;/dc:title&gt;&lt;upnp:class&gt;object.item.videoItem&lt;/upnp:class&gt;&lt;res protocolInfo="http-get:*:*:*"&gt;$escapedUrl&lt;/res&gt;$subTag&lt;/item&gt;&lt;/DIDL-Lite&gt;"""

        val body = """
            <?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:SetAVTransportURI xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  <InstanceID>0</InstanceID>
                  <CurrentURI>$escapedUrl</CurrentURI>
                  <CurrentURIMetaData>$didl</CurrentURIMetaData>
                </u:SetAVTransportURI>
              </s:Body>
            </s:Envelope>
        """.trimIndent()

        sendSoapAction(
            controlUrl = controlUrl,
            serviceType = "urn:schemas-upnp-org:service:AVTransport:1",
            action = "SetAVTransportURI",
            bodyXml = body
        ) != null
    }

    suspend fun play(controlUrl: String): Boolean = sendSimpleTransportAction(controlUrl, "Play", "<Speed>1</Speed>")
    suspend fun pause(controlUrl: String): Boolean = sendSimpleTransportAction(controlUrl, "Pause", "")
    suspend fun stop(controlUrl: String): Boolean = sendSimpleTransportAction(controlUrl, "Stop", "")

    suspend fun seek(controlUrl: String, positionMs: Long): Boolean {
        val target = formatDlnaTime(positionMs)
        return sendSimpleTransportAction(
            controlUrl,
            "Seek",
            "<Unit>REL_TIME</Unit><Target>$target</Target>"
        )
    }

    suspend fun setVolume(renderingControlUrl: String, volumePercent: Int): Boolean = withContext(Dispatchers.IO) {
        val clamped = volumePercent.coerceIn(0, 100)
        val body = """
            <?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:SetVolume xmlns:u="urn:schemas-upnp-org:service:RenderingControl:1">
                  <InstanceID>0</InstanceID>
                  <Channel>Master</Channel>
                  <DesiredVolume>$clamped</DesiredVolume>
                </u:SetVolume>
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        sendSoapAction(
            controlUrl = renderingControlUrl,
            serviceType = "urn:schemas-upnp-org:service:RenderingControl:1",
            action = "SetVolume",
            bodyXml = body
        ) != null
    }

    suspend fun getPositionInfo(controlUrl: String): DlnaPositionInfo? = withContext(Dispatchers.IO) {
        val body = """
            <?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:GetPositionInfo xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  <InstanceID>0</InstanceID>
                </u:GetPositionInfo>
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        val xml = sendSoapAction(
            controlUrl = controlUrl,
            serviceType = "urn:schemas-upnp-org:service:AVTransport:1",
            action = "GetPositionInfo",
            bodyXml = body
        ) ?: return@withContext null

        val relTime = extractXmlTag(xml, "RelTime")
        val duration = extractXmlTag(xml, "TrackDuration")
        val trackUri = extractXmlTag(xml, "TrackURI")
        DlnaPositionInfo(
            positionMs = parseDlnaTime(relTime),
            durationMs = parseDlnaTime(duration),
            trackUri = trackUri
        )
    }

    private suspend fun sendSimpleTransportAction(
        controlUrl: String,
        action: String,
        extraXml: String
    ): Boolean = withContext(Dispatchers.IO) {
        val body = """
            <?xml version="1.0" encoding="utf-8"?>
            <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
              <s:Body>
                <u:$action xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
                  <InstanceID>0</InstanceID>
                  $extraXml
                </u:$action>
              </s:Body>
            </s:Envelope>
        """.trimIndent()
        sendSoapAction(
            controlUrl = controlUrl,
            serviceType = "urn:schemas-upnp-org:service:AVTransport:1",
            action = action,
            bodyXml = body
        ) != null
    }

    private fun sendSoapAction(
        controlUrl: String,
        serviceType: String,
        action: String,
        bodyXml: String
    ): String? {
        return runCatching {
            val request = Request.Builder()
                .url(controlUrl)
                .header("SOAPAction", "\"$serviceType#$action\"")
                .header("Content-Type", "text/xml; charset=\"utf-8\"")
                .post(bodyXml.toRequestBody("text/xml; charset=utf-8".toMediaType()))
                .build()
            httpClient.newCall(request).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        }.getOrNull()
    }

    private fun resolveUrl(baseUrl: String, relativeOrFull: String): String {
        return runCatching {
            URI(baseUrl).resolve(relativeOrFull).toString()
        }.getOrDefault(relativeOrFull)
    }

    private fun escapeXml(input: String): String =
        input.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

    private fun extractXmlTag(xml: String, tag: String): String {
        val start = xml.indexOf("<$tag>")
        val end = xml.indexOf("</$tag>")
        if (start != -1 && end > start) {
            return xml.substring(start + tag.length + 2, end).trim()
        }
        return ""
    }

    private fun formatDlnaTime(ms: Long): String {
        val total = (ms / 1000L).coerceAtLeast(0L)
        val h = total / 3600L
        val m = (total % 3600L) / 60L
        val s = total % 60L
        return String.format(java.util.Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    private fun parseDlnaTime(str: String): Long {
        val parts = str.split(":")
        if (parts.size != 3) return 0L
        val h = parts[0].toLongOrNull() ?: 0L
        val m = parts[1].toLongOrNull() ?: 0L
        val s = parts[2].substringBefore(".").toLongOrNull() ?: 0L
        return ((h * 3600L) + (m * 60L) + s) * 1000L
    }
}
