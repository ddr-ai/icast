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
    case localReceiver = "BeamCast TV"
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
    var avTransportControlUrl: String? = nil
    var renderingControlUrl: String? = nil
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

struct BrowserTab: Identifiable, Codable, Equatable {
    let id: UUID
    var title: String
    var urlString: String?
    var canGoBack: Bool
    var canGoForward: Bool
    var isLoading: Bool

    init(
        id: UUID = UUID(),
        title: String = "New Tab",
        urlString: String? = nil,
        canGoBack: Bool = false,
        canGoForward: Bool = false,
        isLoading: Bool = false
    ) {
        self.id = id
        self.title = title
        self.urlString = urlString
        self.canGoBack = canGoBack
        self.canGoForward = canGoForward
        self.isLoading = isLoading
    }

    var isHomeTab: Bool {
        urlString == nil || urlString?.isEmpty == true
    }
}

struct BookmarkItem: Identifiable, Codable, Equatable {
    let id: UUID
    var title: String
    var urlString: String
    var createdAt: Date

    init(id: UUID = UUID(), title: String, urlString: String, createdAt: Date = Date()) {
        self.id = id
        self.title = title
        self.urlString = urlString
        self.createdAt = createdAt
    }
}

struct HistoryEntry: Identifiable, Codable, Equatable {
    let id: UUID
    var title: String
    var urlString: String
    var visitedAt: Date

    init(id: UUID = UUID(), title: String, urlString: String, visitedAt: Date = Date()) {
        self.id = id
        self.title = title
        self.urlString = urlString
        self.visitedAt = visitedAt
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
    var autoConnectReceiver: Bool = true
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

    static func resolveInputToUrl(_ rawInput: String) -> URL? {
        let trimmed = rawInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }

        if trimmed.hasPrefix("http://") || trimmed.hasPrefix("https://") {
            return URL(string: trimmed)
        }
        if !trimmed.contains(" "), trimmed.contains("."), let url = URL(string: "https://\(trimmed)") {
            return url
        }
        let encoded = trimmed.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? trimmed
        return URL(string: "https://www.google.com/search?q=\(encoded)")
    }
}

private extension String {
    var nilIfEmpty: String? {
        let trimmed = trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }
}
