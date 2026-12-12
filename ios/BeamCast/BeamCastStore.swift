import AVFoundation
import AVKit
import Combine
import Foundation
import Network
import SwiftUI
import WebKit

@MainActor
final class BeamCastStore: ObservableObject {
    // Persistent Multi-Tab Browser State
    @Published var tabs: [BrowserTab] = []
    @Published var activeTabId: UUID
    @Published var bookmarks: [BookmarkItem] = []
    @Published var history: [HistoryEntry] = []

    // Detected Media Streams (strictly real streams detected during browsing/input)
    @Published var detectedStreams: [DetectedStream] = []
    @Published var activeSubtitleUrl: String? = nil

    // Receiver Discovery & Casting State
    @Published var discoveredDevices: [CastDevice] = []
    @Published var selectedDevice: CastDevice? = nil
    @Published var isScanning: Bool = false
    @Published var showQuickDiscoverySheet: Bool = false

    // Playback & Settings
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

    // Persistent live WKWebView pool keyed by tab ID so open websites stay active until closed
    private var webViews: [UUID: WKWebView] = [:]
    private var webCoordinators: [UUID: TabWebCoordinator] = [:]

    private var browsers: [NWBrowser] = []
    private var webSocketTask: URLSessionWebSocketTask?
    private let castV2Client = CastV2Client()
    private let dlnaService = DlnaDiscoveryAndSoapService()
    private var timeObserver: Any?
    private var userManuallyDisconnected: Bool = false

    private let configDefaultsKey = "beamcast_ios_developer_config_v2"
    private let tabsDefaultsKey = "beamcast_ios_tabs_v1"
    private let activeTabDefaultsKey = "beamcast_ios_active_tab_v1"
    private let bookmarksDefaultsKey = "beamcast_ios_bookmarks_v1"
    private let historyDefaultsKey = "beamcast_ios_history_v1"

    init() {
        let defaultTab = BrowserTab()
        self.tabs = [defaultTab]
        self.activeTabId = defaultTab.id

        loadConfig()
        loadBrowserState()

        castV2Client.onStatusUpdate = { [weak self] status in
            guard let self, self.selectedDevice?.protocolType == .chromecast else { return }
            self.playback.isPlaying = status.isPlaying
            self.playback.isBuffering = status.isBuffering
            self.playback.positionMs = status.positionMs
            self.playback.durationMs = status.durationMs
            self.playback.volume = status.volume
        }

        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
        observeLocalPlayer()
        startDiscovery()
    }

    var activeTab: BrowserTab {
        tabs.first(where: { $0.id == activeTabId }) ?? tabs.first ?? BrowserTab()
    }

    var isCurrentPageBookmarked: Bool {
        guard let currentUrl = activeTab.urlString, !currentUrl.isEmpty else { return false }
        return bookmarks.contains(where: { $0.urlString == currentUrl })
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

    // MARK: - Persistence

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

    private func loadBrowserState() {
        if let data = UserDefaults.standard.data(forKey: tabsDefaultsKey),
           let decodedTabs = try? JSONDecoder().decode([BrowserTab].self, from: data),
           !decodedTabs.isEmpty {
            tabs = decodedTabs.map {
                var copy = $0
                copy.isLoading = false
                return copy
            }
            if let savedActive = UserDefaults.standard.string(forKey: activeTabDefaultsKey),
               let activeUuid = UUID(uuidString: savedActive),
               tabs.contains(where: { $0.id == activeUuid }) {
                activeTabId = activeUuid
            } else {
                activeTabId = tabs[0].id
            }
        }

        if let data = UserDefaults.standard.data(forKey: bookmarksDefaultsKey),
           let decodedBookmarks = try? JSONDecoder().decode([BookmarkItem].self, from: data) {
            bookmarks = decodedBookmarks
        }

        if let data = UserDefaults.standard.data(forKey: historyDefaultsKey),
           let decodedHistory = try? JSONDecoder().decode([HistoryEntry].self, from: data) {
            history = decodedHistory
        }
    }

    private func saveTabs() {
        if let encoded = try? JSONEncoder().encode(tabs) {
            UserDefaults.standard.set(encoded, forKey: tabsDefaultsKey)
        }
        UserDefaults.standard.set(activeTabId.uuidString, forKey: activeTabDefaultsKey)
    }

    private func saveBookmarks() {
        if let encoded = try? JSONEncoder().encode(bookmarks) {
            UserDefaults.standard.set(encoded, forKey: bookmarksDefaultsKey)
        }
    }

    private func saveHistory() {
        if let encoded = try? JSONEncoder().encode(history) {
            UserDefaults.standard.set(encoded, forKey: historyDefaultsKey)
        }
    }

    // MARK: - Multi-Tab Management & Persistent WebViews

    func createNewTab(urlString: String? = nil) {
        let resolvedUrl = urlString.flatMap { StreamClassifier.resolveInputToUrl($0)?.absoluteString }
        let tab = BrowserTab(
            title: resolvedUrl ?? "New Tab",
            urlString: resolvedUrl
        )
        tabs.append(tab)
        activeTabId = tab.id
        saveTabs()
        if let target = resolvedUrl, let url = URL(string: target) {
            getOrCreateWebView(for: tab.id).load(URLRequest(url: url))
        }
    }

    func switchToTab(_ tabId: UUID) {
        guard tabs.contains(where: { $0.id == tabId }) else { return }
        activeTabId = tabId
        saveTabs()
    }

    func closeTab(_ tabId: UUID) {
        destroyWebView(for: tabId)
        tabs.removeAll(where: { $0.id == tabId })
        if tabs.isEmpty {
            let fresh = BrowserTab()
            tabs = [fresh]
            activeTabId = fresh.id
        } else if !tabs.contains(where: { $0.id == activeTabId }) {
            activeTabId = tabs.last!.id
        }
        saveTabs()
    }

    func navigateActiveTab(to rawInput: String) {
        guard let url = StreamClassifier.resolveInputToUrl(rawInput) else { return }
        let urlString = url.absoluteString

        if let direct = StreamClassifier.classify(urlString: urlString, titleHint: nil) {
            recordDetectedStream(direct)
        }

        updateTab(activeTabId) { tab in
            tab.urlString = urlString
            tab.title = url.host ?? urlString
            tab.isLoading = true
        }
        getOrCreateWebView(for: activeTabId).load(URLRequest(url: url))
    }

    func goBackActiveTab() {
        let wv = webViews[activeTabId]
        if wv?.canGoBack == true {
            wv?.goBack()
        }
    }

    func goForwardActiveTab() {
        let wv = webViews[activeTabId]
        if wv?.canGoForward == true {
            wv?.goForward()
        }
    }

    func reloadOrStopActiveTab() {
        guard let wv = webViews[activeTabId] else { return }
        if wv.isLoading {
            wv.stopLoading()
            updateTab(activeTabId) { $0.isLoading = false }
        } else {
            wv.reload()
        }
    }

    func getOrCreateWebView(for tabId: UUID) -> WKWebView {
        if let existing = webViews[tabId] {
            return existing
        }

        let contentController = WKUserContentController()
        let coordinator = TabWebCoordinator(tabId: tabId, store: self)
        contentController.add(coordinator, name: "beamcastStream")

        let hookJs = """
        (function() {
          function report(u) {
            if (!u || typeof u !== 'string') return;
            if (/\\.(m3u8|mpd|mp4|mov|webm|vtt|srt)(\\?|$)/i.test(u)) {
              window.webkit.messageHandlers.beamcastStream.postMessage(u);
            }
          }
          function scanDom() {
            document.querySelectorAll('video, source, track').forEach(function(el) {
              report(el.currentSrc || el.src);
            });
          }
          var origFetch = window.fetch;
          window.fetch = function() {
            try {
              var arg = arguments[0];
              report(typeof arg === 'string' ? arg : (arg && arg.url));
            } catch (e) {}
            return origFetch.apply(this, arguments);
          };
          setInterval(scanDom, 2000);
        })();
        """
        let script = WKUserScript(source: hookJs, injectionTime: .atDocumentEnd, forMainFrameOnly: false)
        contentController.addUserScript(script)

        let wkConfig = WKWebViewConfiguration()
        wkConfig.userContentController = contentController
        wkConfig.allowsInlineMediaPlayback = true
        wkConfig.allowsAirPlayForMediaPlayback = true

        let webView = WKWebView(frame: .zero, configuration: wkConfig)
        webView.navigationDelegate = coordinator
        webView.allowsBackForwardNavigationGestures = true
        if config.desktopUserAgent {
            webView.customUserAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_0) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"
        }

        webViews[tabId] = webView
        webCoordinators[tabId] = coordinator

        // Load persisted URL on first instantiation of this tab's WKWebView
        if let tab = tabs.first(where: { $0.id == tabId }),
           let urlStr = tab.urlString,
           let url = URL(string: urlStr) {
            webView.load(URLRequest(url: url))
        }

        return webView
    }

    private func destroyWebView(for tabId: UUID) {
        if let wv = webViews.removeValue(forKey: tabId) {
            wv.stopLoading()
            wv.navigationDelegate = nil
            wv.configuration.userContentController.removeScriptMessageHandler(forName: "beamcastStream")
        }
        webCoordinators.removeValue(forKey: tabId)
    }

    fileprivate func handleTabNavigationUpdate(
        tabId: UUID,
        urlString: String?,
        title: String?,
        isLoading: Bool,
        canGoBack: Bool,
        canGoForward: Bool,
        didFinish: Bool
    ) {
        updateTab(tabId) { tab in
            if let urlString, !urlString.isEmpty {
                tab.urlString = urlString
            }
            if let title, !title.isEmpty {
                tab.title = title
            }
            tab.isLoading = isLoading
            tab.canGoBack = canGoBack
            tab.canGoForward = canGoForward
        }

        if let urlString, !urlString.isEmpty {
            if let detected = StreamClassifier.classify(urlString: urlString, titleHint: title) {
                recordDetectedStream(detected)
            }
            if didFinish {
                recordHistory(title: title ?? urlString, urlString: urlString)
            }
        }
    }

    private func updateTab(_ tabId: UUID, mutate: (inout BrowserTab) -> Void) {
        guard let idx = tabs.firstIndex(where: { $0.id == tabId }) else { return }
        mutate(&tabs[idx])
        saveTabs()
    }

    // MARK: - Bookmarks & Persistent History

    func toggleBookmarkForActiveTab() {
        guard let urlStr = activeTab.urlString, !urlStr.isEmpty else { return }
        if let idx = bookmarks.firstIndex(where: { $0.urlString == urlStr }) {
            bookmarks.remove(at: idx)
            showToast("Bookmark removed")
        } else {
            let item = BookmarkItem(
                title: activeTab.title.isEmpty ? urlStr : activeTab.title,
                urlString: urlStr
            )
            bookmarks.insert(item, at: 0)
            showToast("Bookmark saved")
        }
        saveBookmarks()
    }

    func removeBookmark(_ id: UUID) {
        bookmarks.removeAll(where: { $0.id == id })
        saveBookmarks()
    }

    func recordHistory(title: String, urlString: String) {
        guard urlString.hasPrefix("http://") || urlString.hasPrefix("https://") else { return }
        if let latest = history.first, latest.urlString == urlString {
            history[0].visitedAt = Date()
            if !title.isEmpty { history[0].title = title }
        } else {
            history.insert(HistoryEntry(title: title.isEmpty ? urlString : title, urlString: urlString), at: 0)
            if history.count > 200 {
                history = Array(history.prefix(200))
            }
        }
        saveHistory()
    }

    func deleteHistoryEntry(_ id: UUID) {
        history.removeAll(where: { $0.id == id })
        saveHistory()
    }

    func clearHistory() {
        history.removeAll()
        saveHistory()
        showToast("History cleared")
    }

    // MARK: - Stream Sniffer

    func recordDetectedStream(_ stream: DetectedStream) {
        if let idx = detectedStreams.firstIndex(where: { $0.url == stream.url }) {
            detectedStreams[idx] = stream
        } else {
            detectedStreams.insert(stream, at: 0)
            if detectedStreams.count > 50 {
                detectedStreams.removeLast()
            }
        }
    }

    // MARK: - Network Discovery & Auto-Connect Android TV Receiver

    func startDiscovery(manualTrigger: Bool = false) {
        if manualTrigger {
            userManuallyDisconnected = false
        }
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
                                subtitle: "\(proto.rawValue) • Resolving…"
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

        Task { @MainActor [weak self] in
            guard let self else { return }
            let dlnaDevices = await self.dlnaService.discoverMediaRenderers()
            for dev in dlnaDevices {
                self.upsertDevice(dev)
            }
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
                    let rawHost = "\(host)".components(separatedBy: "%").first ?? baseDevice.host
                    let cleanHost = rawHost.contains(":") ? "[\(rawHost)]" : rawHost
                    let resolvedPort = Int(port.rawValue)
                    Task { @MainActor [weak self] in
                        guard let self else { return }
                        var resolved = baseDevice
                        resolved.host = cleanHost
                        resolved.port = resolvedPort
                        resolved.subtitle = "\(baseDevice.protocolType.rawValue) • \(cleanHost):\(resolvedPort)"
                        self.upsertDevice(resolved)
                        self.attemptAutoConnectIfEligible(resolved)
                    }
                }
                connection.cancel()
            } else if case .failed = state {
                connection.cancel()
            }
        }
        connection.start(queue: .global(qos: .utility))
    }

    private func attemptAutoConnectIfEligible(_ device: CastDevice) {
        guard config.autoConnectReceiver,
              !userManuallyDisconnected,
              device.protocolType == .localReceiver else { return }

        if selectedDevice == nil {
            selectDevice(device, isAutoConnect: true)
        } else if selectedDevice?.id == device.id && selectedDevice?.host != device.host {
            // Update resolved IP and reconnect WebSocket seamlessly
            selectDevice(device, isAutoConnect: true)
        }
    }

    func addManualDevice(name: String, host: String, port: Int, protocolType: CastProtocol) {
        let cleanHost = host.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleanHost.isEmpty else { return }

        if protocolType == .upnpDlna && (cleanHost.hasPrefix("http://") || cleanHost.hasPrefix("https://")) {
            Task { @MainActor [weak self] in
                guard let self else { return }
                if let parsed = await self.dlnaService.fetchDescriptor(locationUrl: cleanHost) {
                    self.upsertDevice(parsed)
                    self.selectDevice(parsed)
                } else {
                    self.showToast("Could not reach DLNA descriptor URL")
                }
            }
            return
        }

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

    func selectDevice(_ device: CastDevice, isAutoConnect: Bool = false) {
        userManuallyDisconnected = false
        webSocketTask?.cancel(with: .normalClosure, reason: nil)
        webSocketTask = nil
        castV2Client.disconnect()
        selectedDevice = device

        switch device.protocolType {
        case .localReceiver:
            connectWebSocketIfSupported(device)
        case .chromecast:
            castV2Client.connect(host: device.host, port: device.port)
        case .upnpDlna, .airPlay:
            break
        }

        showToast(isAutoConnect ? "Auto-connected to \(device.name)" : "Connected to \(device.name)")
    }

    func disconnectDevice() {
        userManuallyDisconnected = true
        webSocketTask?.cancel(with: .normalClosure, reason: nil)
        webSocketTask = nil
        castV2Client.disconnect()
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

    // MARK: - Cast & Playback Controls

    func castStream(_ stream: DetectedStream) {
        if stream.kind.isSubtitle {
            activeSubtitleUrl = stream.url
            playback.subtitleUrl = stream.url
            if selectedDevice?.protocolType == .localReceiver {
                sendWsCommand(["type": "SET_SUBTITLE", "value": stream.url])
            }
            showToast("Attached subtitle track")
            return
        }

        playback.title = stream.title
        playback.streamUrl = stream.url
        playback.subtitleUrl = activeSubtitleUrl
        playback.qualityLabel = stream.kind == .hls ? "Adaptive HLS" : stream.kind.rawValue
        playback.isPlaying = true

        guard let device = selectedDevice else {
            playLocallyOrAirPlay(urlString: stream.url)
            showToast("Playing in AirPlay / Local Player")
            return
        }

        switch device.protocolType {
        case .localReceiver:
            player.pause()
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

        case .chromecast:
            player.pause()
            castV2Client.loadMedia(
                host: device.host,
                port: device.port,
                url: stream.url,
                title: stream.title,
                subtitleUrl: activeSubtitleUrl
            )
            showToast("Casting to \(device.name)")

        case .upnpDlna:
            player.pause()
            if let controlUrl = device.avTransportControlUrl {
                Task { @MainActor [weak self] in
                    guard let self else { return }
                    let setOk = await self.dlnaService.setAvTransportUri(controlUrl: controlUrl, mediaUrl: stream.url, title: stream.title)
                    let playOk = setOk ? await self.dlnaService.play(controlUrl: controlUrl) : false
                    self.playback.isPlaying = playOk
                    self.showToast(playOk ? "Casting via DLNA to \(device.name)" : "DLNA device rejected stream")
                }
            } else {
                showToast("Device lacks DLNA AVTransport URL (enter http://.../description.xml)")
            }

        case .airPlay:
            playLocallyOrAirPlay(urlString: stream.url)
            showToast("Playing for AirPlay (\(device.name))")
        }
    }

    private func playLocallyOrAirPlay(urlString: String) {
        if let mediaUrl = URL(string: urlString) {
            let item = AVPlayerItem(url: mediaUrl)
            player.replaceCurrentItem(with: item)
            player.play()
        }
    }

    func togglePlayPause() {
        let willPlay = !playback.isPlaying
        switch selectedDevice?.protocolType {
        case .localReceiver:
            playback.isPlaying = willPlay
            sendWsCommand(["type": willPlay ? "PLAY" : "PAUSE"])
        case .chromecast:
            playback.isPlaying = willPlay
            if willPlay { castV2Client.play() } else { castV2Client.pause() }
        case .upnpDlna:
            guard let ctrl = selectedDevice?.avTransportControlUrl else { return }
            Task { @MainActor [weak self] in
                guard let self else { return }
                let ok = willPlay ? await self.dlnaService.play(controlUrl: ctrl) : await self.dlnaService.pause(controlUrl: ctrl)
                if ok { self.playback.isPlaying = willPlay }
            }
        case .airPlay, nil:
            if willPlay { player.play() } else { player.pause() }
            playback.isPlaying = willPlay
        }
    }

    func stopPlayback() {
        switch selectedDevice?.protocolType {
        case .localReceiver:
            sendWsCommand(["type": "STOP"])
        case .chromecast:
            castV2Client.stop()
        case .upnpDlna:
            if let ctrl = selectedDevice?.avTransportControlUrl {
                Task { _ = await dlnaService.stop(controlUrl: ctrl) }
            }
        case .airPlay, nil:
            player.pause()
            player.replaceCurrentItem(with: nil)
        }
        playback.isPlaying = false
        playback.positionMs = 0
    }

    func seek(toMs targetMs: Double) {
        let clamped = targetMs.isFinite ? max(0, targetMs) : 0
        playback.positionMs = clamped
        switch selectedDevice?.protocolType {
        case .localReceiver:
            sendWsCommand(["type": "SEEK", "value": Int(clamped)])
        case .chromecast:
            castV2Client.seek(toMs: clamped)
        case .upnpDlna:
            if let ctrl = selectedDevice?.avTransportControlUrl {
                Task { _ = await dlnaService.seek(controlUrl: ctrl, positionMs: clamped) }
            }
        case .airPlay, nil:
            let cmTime = CMTime(seconds: clamped / 1000.0, preferredTimescale: 600)
            player.seek(to: cmTime)
        }
    }

    func setVolume(_ value: Double) {
        let clamped = min(1.0, max(0.0, value))
        playback.volume = clamped
        switch selectedDevice?.protocolType {
        case .localReceiver:
            sendWsCommand(["type": "SET_VOLUME", "value": clamped])
        case .chromecast:
            castV2Client.setVolume(clamped)
        case .upnpDlna:
            if let ctrl = selectedDevice?.renderingControlUrl {
                Task { _ = await dlnaService.setVolume(renderingControlUrl: ctrl, percent: Int(clamped * 100)) }
            }
        case .airPlay, nil:
            player.volume = Float(clamped)
        }
    }

    func setSpeed(_ speed: Double) {
        playback.speed = speed
        if playback.isPlaying {
            player.rate = Float(speed)
        }
        if selectedDevice?.protocolType == .localReceiver {
            sendWsCommand(["type": "SET_SPEED", "value": speed])
        }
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
                guard let self else { return }
                let proto = self.selectedDevice?.protocolType
                guard proto == nil || proto == .airPlay else { return }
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

    // MARK: - GitHub Releases & Universal Signer Manifest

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

@MainActor
private final class TabWebCoordinator: NSObject, WKNavigationDelegate, WKScriptMessageHandler {
    let tabId: UUID
    weak var store: BeamCastStore?

    init(tabId: UUID, store: BeamCastStore) {
        self.tabId = tabId
        self.store = store
    }

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        if message.name == "beamcastStream", let urlStr = message.body as? String {
            Task { @MainActor [weak self] in
                guard let self, let store = self.store else { return }
                let hint = store.tabs.first(where: { $0.id == self.tabId })?.title
                if let detected = StreamClassifier.classify(urlString: urlStr, titleHint: hint) {
                    store.recordDetectedStream(detected)
                }
            }
        }
    }

    func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
        Task { @MainActor [weak self] in
            guard let self, let store = self.store else { return }
            store.handleTabNavigationUpdate(
                tabId: self.tabId,
                urlString: webView.url?.absoluteString,
                title: webView.title,
                isLoading: true,
                canGoBack: webView.canGoBack,
                canGoForward: webView.canGoForward,
                didFinish: false
            )
        }
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        Task { @MainActor [weak self] in
            guard let self, let store = self.store else { return }
            store.handleTabNavigationUpdate(
                tabId: self.tabId,
                urlString: webView.url?.absoluteString,
                title: webView.title,
                isLoading: false,
                canGoBack: webView.canGoBack,
                canGoForward: webView.canGoForward,
                didFinish: true
            )
        }
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        Task { @MainActor [weak self] in
            guard let self, let store = self.store else { return }
            store.handleTabNavigationUpdate(
                tabId: self.tabId,
                urlString: webView.url?.absoluteString,
                title: webView.title,
                isLoading: false,
                canGoBack: webView.canGoBack,
                canGoForward: webView.canGoForward,
                didFinish: false
            )
        }
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        Task { @MainActor [weak self] in
            guard let self, let store = self.store else { return }
            store.handleTabNavigationUpdate(
                tabId: self.tabId,
                urlString: webView.url?.absoluteString,
                title: webView.title,
                isLoading: false,
                canGoBack: webView.canGoBack,
                canGoForward: webView.canGoForward,
                didFinish: false
            )
        }
    }

    func webView(
        _ webView: WKWebView,
        decidePolicyFor navigationAction: WKNavigationAction,
        decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
    ) {
        if let urlStr = navigationAction.request.url?.absoluteString {
            Task { @MainActor [weak self] in
                guard let self, let store = self.store else { return }
                let hint = store.tabs.first(where: { $0.id == self.tabId })?.title
                if let detected = StreamClassifier.classify(urlString: urlStr, titleHint: hint) {
                    store.recordDetectedStream(detected)
                }
            }
        }
        decisionHandler(.allow)
    }
}
