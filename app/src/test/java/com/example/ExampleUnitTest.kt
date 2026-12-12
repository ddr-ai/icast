package com.example

import com.example.data.model.CastProtocol
import com.example.data.model.DeveloperConfig
import com.example.data.model.GitHubReleaseInfo
import com.example.data.model.MediaStreamKind
import com.example.data.model.ReleaseAsset
import com.example.network.CastProtobufMessage
import com.example.network.CastV2Client
import com.example.network.DlnaSoapClient
import com.example.network.GitHubReleaseRepository
import com.example.network.LocalReceiverServer
import com.example.network.NetworkUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun `classifyStreamUrl detects HLS DASH MP4 and subtitles`() {
        val hls = NetworkUtils.classifyStreamUrl("https://example.com/live/master.m3u8?token=123")
        assertNotNull(hls)
        assertEquals(MediaStreamKind.HLS, hls?.kind)

        val dash = NetworkUtils.classifyStreamUrl("https://example.com/manifest.mpd")
        assertNotNull(dash)
        assertEquals(MediaStreamKind.DASH, dash?.kind)

        val vtt = NetworkUtils.classifyStreamUrl("https://example.com/captions/en.vtt")
        assertNotNull(vtt)
        assertEquals(MediaStreamKind.SUBTITLE_VTT, vtt?.kind)

        val html = NetworkUtils.classifyStreamUrl("https://example.com/index.html")
        assertNull(html)
    }

    @Test
    fun `DlnaSoapClient parses UPnP MediaRenderer descriptor XML`() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <root xmlns="urn:schemas-upnp-org:device-1-0">
              <device>
                <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
                <friendlyName>Living Room OLED TV</friendlyName>
                <manufacturer>LG Electronics</manufacturer>
                <modelName>webOS TV C3</modelName>
                <UDN>uuid:1234-5678</UDN>
                <serviceList>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                    <controlURL>/AVTransport/control</controlURL>
                  </service>
                  <service>
                    <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
                    <controlURL>/RenderingControl/control</controlURL>
                  </service>
                </serviceList>
              </device>
            </root>
        """.trimIndent()

        val client = DlnaSoapClient()
        val device = client.parseUpnpDescriptor(
            xml = xml,
            locationUrl = "http://192.168.1.50:1901/description.xml",
            fallbackHost = "192.168.1.50",
            protocolHint = CastProtocol.UPNP_DLNA
        )

        assertNotNull(device)
        assertEquals("Living Room OLED TV", device?.name)
        assertEquals(CastProtocol.UPNP_DLNA, device?.protocol)
        assertEquals("http://192.168.1.50:1901/AVTransport/control", device?.avTransportControlUrl)
        assertEquals("http://192.168.1.50:1901/RenderingControl/control", device?.renderingControlUrl)
    }

    @Test
    fun `Universal IPA signer source JSON includes release asset download URL`() {
        val repo = GitHubReleaseRepository()
        val json = repo.buildIpaRepoSourceJson(
            config = DeveloperConfig(altStoreSourceTitle = "Test Source", altStoreBundleId = "com.test.cast"),
            release = GitHubReleaseInfo(
                tagName = "ios-v2.1.0",
                title = "v2.1.0",
                notes = "Added DLNA discovery",
                publishedAt = "2026-12-12T00:00:00Z",
                htmlUrl = "https://github.com/example/repo/releases/tag/ios-v2.1.0",
                isPrerelease = false,
                assets = listOf(
                    ReleaseAsset(
                        name = "BeamCast.ipa",
                        downloadUrl = "https://github.com/example/repo/releases/download/ios-v2.1.0/BeamCast.ipa",
                        sizeBytes = 12345678L,
                        contentType = "application/octet-stream"
                    )
                )
            )
        )
        assertTrue(json.contains("\"version\": \"2.1.0\""))
        assertTrue(json.contains("BeamCast.ipa"))
        assertTrue(json.contains("com.test.cast"))
        assertTrue(json.contains("/source.json"))
    }

    @Test
    fun `TV install HTML includes LAN APK download and receiver links`() {
        val html = LocalReceiverServer.buildTvInstallHtml(
            receiverName = "Living Room Google TV",
            hostIp = "192.168.1.42",
            port = 8080
        )
        assertTrue(html.contains("http://192.168.1.42:8080/beamcast-tv.apk"))
        assertTrue(html.contains("http://192.168.1.42:8080/receiver"))
        assertTrue(html.contains("Living Room Google TV"))
    }

    @Test
    fun `CastV2Client encodes and decodes CastMessage protobuf packets`() {
        val original = CastProtobufMessage(
            protocolVersion = 0,
            sourceId = "sender-0",
            destinationId = "receiver-0",
            namespace = "urn:x-cast:com.google.cast.receiver",
            payloadType = 0,
            payloadUtf8 = """{"type":"LAUNCH","appId":"CC1AD845","requestId":1}"""
        )
        val encoded = CastV2Client.encodeCastMessage(original)
        val decoded = CastV2Client.decodeCastMessage(encoded)
        assertNotNull(decoded)
        assertEquals(original, decoded)
    }
}
