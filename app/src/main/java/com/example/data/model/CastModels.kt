package com.example.data.model

enum class AppMode {
    SENDER,
    RECEIVER
}

enum class CastProtocol(val label: String) {
    CHROMECAST("Chromecast"),
    UPNP_DLNA("UPnP / DLNA"),
    LOCAL_RECEIVER("BeamCast LAN"),
    AIRPLAY("AirPlay"),
    DIAL("DIAL Smart TV"),
    ON_DEVICE_TV("This TV Receiver")
}

data class CastDevice(
    val id: String,
    val name: String,
    val host: String,
    val port: Int,
    val protocol: CastProtocol,
    val modelName: String = "",
    val manufacturer: String = "",
    val avTransportControlUrl: String? = null,
    val renderingControlUrl: String? = null,
    val locationUrl: String? = null,
    val webSocketUrl: String? = null,
    val isAvailable: Boolean = true,
    val lastSeenMs: Long = System.currentTimeMillis()
)

enum class MediaStreamKind(val badge: String) {
    HLS("HLS"),
    DASH("DASH"),
    MP4("MP4"),
    WEBM("WEBM"),
    LOCAL_FILE("LOCAL"),
    SUBTITLE_VTT("VTT"),
    SUBTITLE_SRT("SRT")
}

data class DetectedStream(
    val id: String,
    val url: String,
    val title: String,
    val kind: MediaStreamKind,
    val mimeType: String,
    val sourcePageUrl: String = "",
    val qualityHint: String = "Adaptive",
    val subtitleUrl: String? = null,
    val detectedAtMs: Long = System.currentTimeMillis()
)

data class QualityOption(
    val id: String,
    val label: String,
    val bitrateKbps: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val groupIndex: Int = -1,
    val trackIndex: Int = -1,
    val isSelected: Boolean = false
)

data class SubtitleOption(
    val id: String,
    val label: String,
    val language: String = "und",
    val url: String? = null,
    val groupIndex: Int = -1,
    val trackIndex: Int = -1,
    val isSelected: Boolean = false
)

data class PlaybackState(
    val isConnected: Boolean = false,
    val activeDevice: CastDevice? = null,
    val currentStreamUrl: String = "",
    val currentTitle: String = "No media loaded",
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val volume: Float = 0.85f,
    val isMuted: Boolean = false,
    val playbackSpeed: Float = 1.0f,
    val bitrateKbps: Int = 0,
    val resolutionWidth: Int = 0,
    val resolutionHeight: Int = 0,
    val activeQualityLabel: String = "Auto (ABR)",
    val availableQualities: List<QualityOption> = emptyList(),
    val activeSubtitleLabel: String = "Off",
    val activeSubtitleUrl: String? = null,
    val availableSubtitles: List<SubtitleOption> = emptyList(),
    val errorMessage: String? = null,
    val statusText: String = "Idle"
)

data class DeveloperConfig(
    val receiverName: String = "BeamCast Living Room TV",
    val receiverPort: Int = 8080,
    val enableCorsProxy: Boolean = true,
    val advertiseMdns: Boolean = true,
    val enableSsdpDiscovery: Boolean = true,
    val desktopUserAgent: Boolean = false,
    val maxBitrateKbps: Int = 0,
    val lowLatencyHls: Boolean = false,
    val githubOwnerRepo: String = "video-dev/hls.js",
    val altStoreSourceTitle: String = "BeamCast Companion Source",
    val altStoreBundleId: String = "com.beamcast.ios.companion",
    val darkTheme: Boolean = true
)

data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val contentType: String
)

data class GitHubReleaseInfo(
    val tagName: String,
    val title: String,
    val notes: String,
    val publishedAt: String,
    val htmlUrl: String,
    val isPrerelease: Boolean,
    val assets: List<ReleaseAsset>
)

data class GitHubActionsRunInfo(
    val id: Long,
    val name: String,
    val status: String,
    val conclusion: String,
    val headBranch: String,
    val createdAt: String,
    val htmlUrl: String
)

data class NetworkDiagnostics(
    val localIpAddress: String = "127.0.0.1",
    val serverRunning: Boolean = false,
    val serverPort: Int = 8080,
    val connectedWebReceivers: Int = 0,
    val mdnsRegistered: Boolean = false,
    val multicastLockHeld: Boolean = false,
    val ssdpResponsesCount: Int = 0,
    val castSdkAvailable: Boolean = false
)
