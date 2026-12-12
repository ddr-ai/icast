import AVFoundation
import AVKit
import Combine
import Foundation
import Network
import SwiftUI

@MainActor
final class BeamCastStore: ObservableObject {
    @Published var browserUrlString: String = "https://demo.unified-streaming.com"
    @Published var pendingLoadUrl: String? = nil
    @Published var isLoadingPage: Bool = false
    @Published var pageTitle: String = "Media Browser"
    @Published var detectedStreams: [DetectedStream] = StreamClassifier.sampleStreams
    @Published var activeSubtitleUrl: String? = nil

    @Published var discoveredDevices: [CastDevice] = []
    @Published var selectedDevice: CastDevice? = nil
    @Published var isScanning: Bool = false

    @Published var playback: PlaybackStatus = PlaybackStatus()
    @Published var config: DeveloperConfig = DeveloperConfig()

    @Published var latestRelease: GitHubReleaseDTO? = nil
    @Published var isCheckingRelease: Bool = false
    @Published var releaseError: String? = nil
    @Published var toastMessage: String? = nil

    let player: AVPlayer = {
        let p = AVPlayer()
        p.allowsExternalPlayback = true
        p.usesExternalPlaybackWhileExternalScreenIsActive = true
        return p
    }()

    private var browsers: [NWBrowser] = []
    private var webSocketTask: URLSessionWebSocketTask?
    private var timeObserver: Any?
    private let configDefaultsKey = "beamcast_ios_developer_config_v1"

    init() {
        loadConfig()
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
        observeLocalPlayer()
        startDiscovery()
    }

    func showToast(_ message: String) {
        toastMessage = message
        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 2_800_000_000)
            if toastMessage == message {
                toastMessage = nil
            }
        }
    }

    func updateConfig(_ mutate: (inout DeveloperConfig) -> Void) {
        mutate(&config)
        if let encoded = try? JSONEncoder().encode(config) {
            UserDefaults.standard.set(encoded, forKey: configDefaultsKey)
        }
    }

    private func loadConfig() {
        if let data = UserDefaults.standard.data(forKey: configDefaultsKey),
           let decoded = try? JSONDecoder().decode(DeveloperConfig.self, from: data) {
            config = decoded
        }
    }

    func navigateBrowser(to rawInput: String) {
        let trimmed = rawInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        let normalized = (trimmed.hasPrefix("http://") || trimmed.hasPrefix("https://"))
            ? trimmed
            : "https://\(trimmed)"
        browserUrlString = normalized
        pendingLoadUrl = normalized
        if let direct = StreamClassifier.classify(urlString: normalized, titleHint: pageTitle) {
            recordDetectedStream(direct)
        }
    }

    func recordDetectedStream(_ stream: DetectedStream) {
        if let idx = detectedStreams.firstIndex(where: { $0.url == stream.url }) {
            detectedStreams[idx] = stream
        } else {
            detectedStreams.insert(stream, at: 0)
            if detectedStreams.count > 40 {
                detectedStreams.removeLast()
            }
        }
    }

    func startDiscovery() {
        browsers.forEach { $0.cancel() }
        browsers.removeAll()
        isScanning = true

        let serviceTypes: [(String, CastProtocol, Int)] = [
            ("_beamcast._tcp", .localReceiver, config.receiverPort),
            ("_googlecast._tcp", .chromecast, 8009),
            ("_airplay._tcp", .airPlay, 7000)
        ]

        for (serviceType, proto, defaultPort) in serviceTypes {
            let params = NWParameters()
            params.includePeerToPeer = true
            let browser = NWBrowser(for: .bonjour(type: serviceType, domain: nil), using: params)
            browser.browseResultsChangedHandler = { [weak self] results, _ in
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    for result in results {
                        if case let .service(name, _, _, _) = result.endpoint {
                            let hostGuess = name
                                .replacingOccurrences(of: " ", with: "-")
                                .appending(".local")
                            let device = CastDevice(
                                id: "\(proto.rawValue):\(name)",
                                name: name,
                                host: hostGuess,
                                port: defaultPort,
                                protocolType: proto,
                                subtitle: "\(proto.rawValue) • Bonjour"
                            )
                            self.upsertDevice(device)
                            self.resolveServiceEndpoint(result.endpoint, baseDevice: device)
                        }
                    }
                }
            }
            browser.start(queue: .main)
            browsers.append(browser)
        }

        Task { @MainActor in
            try? await Task.sleep(nanoseconds: 5_000_000_000)
            isScanning = false
        }
    }

    private func resolveServiceEndpoint(_ endpoint: NWEndpoint, baseDevice: CastDevice) {
        let connection = NWConnection(to: endpoint, using: .tcp)
        connection.stateUpdateHandler = { [weak self] state in
            if case .ready = state {
                if let remote = connection.currentPath?.remoteEndpoint,
                   case let .hostPort(host, port) = remote {
                    let hostString = "\(host)".components(separatedBy: "%").first ?? baseDevice.host
                    Task { @MainActor [weak self] in
                        var resolved = baseDevice
                        resolved.host = hostString
                        resolved.port = Int(port.rawValue)
                        resolved.subtitle = "\(baseDevice.protocolType.rawValue) • \(hostString):\(port.rawValue)"
                        self?.upsertDevice(resolved)
                    }
                }
                connection.cancel()
            } else if case .failed = state {
                connection.cancel()
            }
        }
        connection.start(queue: .global(qos: .utility))
    }

    func addManualDevice(name: String, host: String, port: Int, protocolType: CastProtocol) {
        let cleanHost = host.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanHost.isEmpty else { return }
        let device = CastDevice(
            id: "\(protocolType.rawValue):\(cleanHost):\(port)",
            name: name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? "TV (\(cleanHost))" : name,
            host: cleanHost,
            port: port,
            protocolType: protocolType,
            subtitle: "\(protocolType.rawValue) • Manual IP"
        )
        upsertDevice(device)
        selectDevice(device)
    }

    private func upsertDevice(_ device: CastDevice) {
        if let idx = discoveredDevices.firstIndex(where: { $0.id == device.id }) {
            discoveredDevices[idx] = device
        } else {
            discoveredDevices.append(device)
        }
    }

    func selectDevice(_ device: CastDevice) {
        selectedDevice = device
        connectWebSocketIfSupported(device)
        showToast("Connected to \(device.name)")
    }

    func disconnectDevice() {
        webSocketTask?.cancel(with: .normalClosure, reason: nil)
        webSocketTask = nil
        selectedDevice = nil
        showToast("Disconnected receiver")
    }

    private func connectWebSocketIfSupported(_ device: CastDevice) {
        webSocketTask?.cancel(with: .normalClosure, reason: nil)
        webSocketTask = nil
        guard device.protocolType == .localReceiver else { return }
        guard let url = URL(string: "ws://\(device.host):\(device.port)/ws") else { return }

        let task = URLSession.shared.webSocketTask(with: url)
        webSocketTask = task
        task.resume()
        listenForWebSocketMessages(task)
    }

    private func listenForWebSocketMessages(_ task: URLSessionWebSocketTask) {
        task.receive { [weak self] result in
            switch result {
            case .success(let message):
                if case .string(let text) = message,
                   let data = text.data(using: .utf8),
                   let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                   (obj["type"] as? String) == "STATUS_UPDATE" {
                    Task { @MainActor [weak self] in
                        guard let self else { return }
                        self.playback.isPlaying = (obj["isPlaying"] as? Bool) ?? self.playback.isPlaying
                        self.playback.isBuffering = (obj["isBuffering"] as? Bool) ?? false
                        if let pos = obj["positionMs"] as? Double { self.playback.positionMs = pos }
                        if let dur = obj["durationMs"] as? Double { self.playback.durationMs = dur }
                        if let vol = obj["volume"] as? Double { self.playback.volume = vol }
                    }
                }
                Task { @MainActor [weak self] in
                    self?.listenForWebSocketMessages(task)
                }
            case .failure:
                break
            }
        }
    }

    func castStream(_ stream: DetectedStream) {
        if stream.kind.isSubtitle {
            activeSubtitleUrl = stream.url
            playback.subtitleUrl = stream.url
            sendWsCommand(["type": "SET_SUBTITLE", "value": stream.url])
            showToast("Attached subtitle track")
            return
        }

        playback.title = stream.title
        playback.streamUrl = stream.url
        playback.subtitleUrl = activeSubtitleUrl
        playback.qualityLabel = stream.kind == .hls ? "Adaptive HLS" : stream.kind.rawValue
        playback.isPlaying = true

        // Always load in native AVPlayer as well so AirPlay routing works immediately
        if let mediaUrl = URL(string: stream.url) {
            let item = AVPlayerItem(url: mediaUrl)
            player.replaceCurrentItem(with: item)
            player.play()
        }

        if let device = selectedDevice, device.protocolType == .localReceiver {
            var payload: [String: Any] = [
                "type": "LOAD",
                "url": stream.url,
                "title": stream.title
            ]
            if let sub = activeSubtitleUrl {
                payload["subtitleUrl"] = sub
            }
            sendWsCommand(payload)
            showToast("Casting to \(device.name)")
        } else {
            showToast("Playing in AirPlay / Local Player")
        }
    }

    func togglePlayPause() {
        if playback.isPlaying {
            player.pause()
            playback.isPlaying = false
            sendWsCommand(["type": "PAUSE"])
        } else {
            player.play()
            playback.isPlaying = true
            sendWsCommand(["type": "PLAY"])
        }
    }

    func stopPlayback() {
        player.pause()
        player.replaceCurrentItem(with: nil)
        playback.isPlaying = false
        playback.positionMs = 0
        sendWsCommand(["type": "STOP"])
    }

    func seek(toMs targetMs: Double) {
        let clamped = targetMs.isFinite ? max(0, targetMs) : 0
        playback.positionMs = clamped
        let cmTime = CMTime(seconds: clamped / 1000.0, preferredTimescale: 600)
        player.seek(to: cmTime)
        sendWsCommand(["type": "SEEK", "value": Int(clamped)])
    }

    func setVolume(_ value: Double) {
        let clamped = min(1.0, max(0.0, value))
        playback.volume = clamped
        player.volume = Float(clamped)
        sendWsCommand(["type": "SET_VOLUME", "value": clamped])
    }

    func setSpeed(_ speed: Double) {
        playback.speed = speed
        if playback.isPlaying {
            player.rate = Float(speed)
        }
        sendWsCommand(["type": "SET_SPEED", "value": speed])
    }

    private func sendWsCommand(_ dict: [String: Any]) {
        guard let task = webSocketTask,
              let data = try? JSONSerialization.data(withJSONObject: dict),
              let json = String(data: data, encoding: .utf8) else { return }
        task.send(.string(json)) { _ in }
    }

    private func observeLocalPlayer() {
        let interval = CMTime(seconds: 0.5, preferredTimescale: 600)
        timeObserver = player.addPeriodicTimeObserver(forInterval: interval, queue: .main) { [weak self] time in
            Task { @MainActor [weak self] in
                guard let self, self.selectedDevice?.protocolType != .localReceiver else { return }
                let posMs = time.seconds * 1000.0
                if posMs.isFinite {
                    self.playback.positionMs = max(0, posMs)
                }
                if let dur = self.player.currentItem?.duration.seconds, dur.isFinite, dur > 0 {
                    self.playback.durationMs = dur * 1000.0
                }
                self.playback.isPlaying = self.player.timeControlStatus == .playing
            }
        }
    }

    func checkGitHubReleases() async {
        let repo = config.githubOwnerRepo.trimmingCharacters(in: .whitespacesAndNewlines)
        guard repo.contains("/") else {
            releaseError = "Enter GitHub repository as owner/repo"
            return
        }
        isCheckingRelease = true
        releaseError = nil
        defer { isCheckingRelease = false }

        do {
            let latestUrl = URL(string: "https://api.github.com/repos/\(repo)/releases/latest")!
            var req = URLRequest(url: latestUrl)
            req.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
            let (data, response) = try await URLSession.shared.data(for: req)
            if let http = response as? HTTPURLResponse, http.statusCode == 200 {
                latestRelease = try JSONDecoder().decode(GitHubReleaseDTO.self, from: data)
                return
            }
            let listUrl = URL(string: "https://api.github.com/repos/\(repo)/releases")!
            var listReq = URLRequest(url: listUrl)
            listReq.setValue("application/vnd.github+json", forHTTPHeaderField: "Accept")
            let (listData, _) = try await URLSession.shared.data(for: listReq)
            let items = try JSONDecoder().decode([GitHubReleaseDTO].self, from: listData)
            if let first = items.first {
                latestRelease = first
            } else {
                releaseError = "No releases found for \(repo)"
            }
        } catch {
            releaseError = error.localizedDescription
        }
    }

    func buildUniversalSignerSourceJson() -> String {
        let version = (latestRelease?.tagName ?? "1.0.0")
            .replacingOccurrences(of: "ios-v", with: "")
            .replacingOccurrences(of: "v", with: "")
        let ipa = latestRelease?.assets.first { $0.name.lowercased().hasSuffix(".ipa") }
        let downloadUrl = ipa?.browserDownloadUrl ?? "https://github.com/\(config.githubOwnerRepo)/releases/latest"
        let size = ipa?.size ?? 0
        let date = String((latestRelease?.publishedAt ?? "2026-12-12").prefix(10))

        return """
        {
          "name": "BeamCast iOS Releases",
          "identifier": "\(config.bundleIdentifier).source",
          "apps": [
            {
              "name": "BeamCast",
              "bundleIdentifier": "\(config.bundleIdentifier)",
              "developerName": "BeamCast",
              "subtitle": "Web video browser & Chromecast/AirPlay caster",
              "tintColor": "#38BDF8",
              "versions": [
                {
                  "version": "\(version.isEmpty ? "1.0.0" : version)",
                  "date": "\(date)",
                  "localizedDescription": "Unsigned IPA compatible with ESign, FlareStore, Feather, Scarlet, Sideloadly, and AltStore.",
                  "downloadURL": "\(downloadUrl)",
                  "size": \(size)
                }
              ]
            }
          ]
        }
        """
    }
}
