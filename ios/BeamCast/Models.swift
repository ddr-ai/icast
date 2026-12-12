import Foundation
import SwiftUI

enum BeamCastTheme {
    static let background = Color(red: 0.043, green: 0.055, blue: 0.078)
    static let surface = Color(red: 0.075, green: 0.094, blue: 0.133)
    static let surfaceElevated = Color(red: 0.114, green: 0.145, blue: 0.208)
    static let outline = Color(red: 0.169, green: 0.216, blue: 0.302)
    static let cyan = Color(red: 0.220, green: 0.741, blue: 0.973)
    static let amber = Color(red: 0.961, green: 0.620, blue: 0.043)
    static let emerald = Color(red: 0.063, green: 0.725, blue: 0.506)
    static let textPrimary = Color(red: 0.945, green: 0.961, blue: 0.976)
    static let textMuted = Color(red: 0.580, green: 0.639, blue: 0.722)
}

enum CastProtocol: String, CaseIterable, Codable, Identifiable {
    case localReceiver = "BeamCast WS"
    case chromecast = "Chromecast"
    case airPlay = "AirPlay"
    case upnpDlna = "UPnP / DLNA"

    var id: String { rawValue }
}

enum MediaStreamKind: String, Codable {
    case hls = "HLS (.m3u8)"
    case dash = "DASH (.mpd)"
    case mp4 = "MP4 / Direct"
    case subtitleVtt = "WebVTT (.vtt)"
    case subtitleSrt = "SubRip (.srt)"

    var isSubtitle: Bool {
        self == .subtitleVtt || self == .subtitleSrt
    }
}

struct CastDevice: Identifiable, Hashable, Codable {
    let id: String
    var name: String
    var host: String
    var port: Int
    var protocolType: CastProtocol
    var subtitle: String
}

struct DetectedStream: Identifiable, Hashable {
    let id: UUID
    let url: String
    let title: String
    let kind: MediaStreamKind
    let detectedAt: Date

    init(id: UUID = UUID(), url: String, title: String, kind: MediaStreamKind, detectedAt: Date = Date()) {
        self.id = id
        self.url = url
        self.title = title
        self.kind = kind
        self.detectedAt = detectedAt
    }
}

struct PlaybackStatus: Equatable {
    var title: String = "No Active Stream"
    var streamUrl: String = ""
    var subtitleUrl: String? = nil
    var isPlaying: Bool = false
    var isBuffering: Bool = false
    var positionMs: Double = 0
    var durationMs: Double = 0
    var volume: Double = 0.85
    var speed: Double = 1.0
    var qualityLabel: String = "Auto (ABR)"
}

struct DeveloperConfig: Codable, Equatable {
    var receiverPort: Int = 8080
    var githubOwnerRepo: String = ""
    var bundleIdentifier: String = Bundle.main.bundleIdentifier ?? "com.beamcast.ios.companion"
    var signerApp: String = "ESign / FlareStore"
    var provisioningNote: String = "Personal / Enterprise Cert (Re-sign on device)"
    var desktopUserAgent: Bool = true
    var autoCastDetected: Bool = false
}

struct GitHubAssetDTO: Codable, Identifiable {
    var id: String { name + browserDownloadUrl }
    let name: String
    let browserDownloadUrl: String
    let size: Int64

    enum CodingKeys: String, CodingKey {
        case name
        case browserDownloadUrl = "browser_download_url"
        case size
    }
}

struct GitHubReleaseDTO: Codable {
    let tagName: String
    let name: String?
    let body: String?
    let publishedAt: String?
    let htmlUrl: String
    let assets: [GitHubAssetDTO]

    enum CodingKeys: String, CodingKey {
        case tagName = "tag_name"
        case name
        case body
        case publishedAt = "published_at"
        case htmlUrl = "html_url"
        case assets
    }
}

enum StreamClassifier {
    static func classify(urlString: String, titleHint: String? = nil) -> DetectedStream? {
        let lower = urlString.lowercased()
        guard lower.hasPrefix("http://") || lower.hasPrefix("https://") else { return nil }
        let pathOnly = lower.components(separatedBy: "?").first ?? lower

        let kind: MediaStreamKind?
        if pathOnly.hasSuffix(".m3u8") || lower.contains(".m3u8") {
            kind = .hls
        } else if pathOnly.hasSuffix(".mpd") || lower.contains(".mpd") {
            kind = .dash
        } else if pathOnly.hasSuffix(".mp4") || pathOnly.hasSuffix(".mov") || pathOnly.hasSuffix(".webm") {
            kind = .mp4
        } else if pathOnly.hasSuffix(".vtt") {
            kind = .subtitleVtt
        } else if pathOnly.hasSuffix(".srt") {
            kind = .subtitleSrt
        } else {
            kind = nil
        }

        guard let resolvedKind = kind else { return nil }
        let fallbackName = URL(string: urlString)?.lastPathComponent.nilIfEmpty ?? "Network Stream"
        return DetectedStream(
            url: urlString,
            title: titleHint?.nilIfEmpty ?? fallbackName,
            kind: resolvedKind
        )
    }

    static let sampleStreams: [DetectedStream] = [
        DetectedStream(
            url: "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8",
            title: "Big Buck Bunny (Adaptive HLS)",
            kind: .hls
        ),
        DetectedStream(
            url: "https://commondatastorage.googleapis.com/gtv-videos-bucket/sample/Sintel.mp4",
            title: "Sintel (1080p MP4)",
            kind: .mp4
        ),
        DetectedStream(
            url: "https://bitdash-a.akamaihd.net/content/sintel/subtitles/subtitles_en.vtt",
            title: "Sintel English Subtitles (.vtt)",
            kind: .subtitleVtt
        )
    ]
}

private extension String {
    var nilIfEmpty: String? {
        let trimmed = trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }
}
