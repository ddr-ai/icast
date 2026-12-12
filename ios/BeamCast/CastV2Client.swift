import Foundation
import Network
import Security

struct CastV2PlaybackSnapshot {
    var connected: Bool = false
    var transportId: String? = nil
    var mediaSessionId: Int? = nil
    var isPlaying: Bool = false
    var isBuffering: Bool = false
    var positionMs: Double = 0
    var durationMs: Double = 0
    var volume: Double = 0.85
}

@MainActor
final class CastV2Client {
    static let defaultMediaReceiverAppId = "CC1AD845"
    private static let nsConnection = "urn:x-cast:com.google.cast.tp.connection"
    private static let nsHeartbeat = "urn:x-cast:com.google.cast.tp.heartbeat"
    private static let nsReceiver = "urn:x-cast:com.google.cast.receiver"
    private static let nsMedia = "urn:x-cast:com.google.cast.media"

    var onStatusUpdate: ((CastV2PlaybackSnapshot) -> Void)?

    private var connection: NWConnection?
    private var heartbeatTask: Task<Void, Never>?
    private var requestCounter: Int = 1
    private var snapshot = CastV2PlaybackSnapshot()
    private var pendingLoad: (url: String, title: String, subtitleUrl: String?)?

    func connect(host: String, port: Int = 8009) {
        disconnect()
        guard let nwPort = NWEndpoint.Port(rawValue: UInt16(clamping: port)) else { return }

        let tlsOptions = NWProtocolTLS.Options()
        sec_protocol_options_set_verify_block(
            tlsOptions.securityProtocolOptions,
            { _, _, completion in completion(true) },
            DispatchQueue.global(qos: .userInitiated)
        )
        let params = NWParameters(tls: tlsOptions, tcp: NWProtocolTCP.Options())
        let conn = NWConnection(host: NWEndpoint.Host(host), port: nwPort, using: params)
        self.connection = conn

        conn.stateUpdateHandler = { [weak self] state in
            Task { @MainActor [weak self] in
                guard let self, self.connection === conn else { return }
                switch state {
                case .ready:
                    self.snapshot.connected = true
                    self.onStatusUpdate?(self.snapshot)
                    self.sendConnect(destination: "receiver-0")
                    self.sendGetStatus()
                    self.receiveNextFrame(on: conn)
                    self.startHeartbeat()
                case .failed, .cancelled:
                    self.snapshot.connected = false
                    self.snapshot.transportId = nil
                    self.onStatusUpdate?(self.snapshot)
                default:
                    break
                }
            }
        }
        conn.start(queue: .global(qos: .userInitiated))
    }

    func loadMedia(host: String, port: Int = 8009, url: String, title: String, subtitleUrl: String?) {
        if !snapshot.connected || connection == nil {
            pendingLoad = (url, title, subtitleUrl)
            connect(host: host, port: port)
            return
        }

        if let transportId = snapshot.transportId {
            sendMediaLoad(transportId: transportId, url: url, title: title, subtitleUrl: subtitleUrl)
        } else {
            pendingLoad = (url, title, subtitleUrl)
            launchDefaultMediaReceiver()
        }
    }

    func play() {
        guard let tId = snapshot.transportId, let mId = snapshot.mediaSessionId else { return }
        sendJson(destination: tId, namespace: Self.nsMedia, dict: [
            "type": "PLAY",
            "mediaSessionId": mId,
            "requestId": nextRequestId()
        ])
    }

    func pause() {
        guard let tId = snapshot.transportId, let mId = snapshot.mediaSessionId else { return }
        sendJson(destination: tId, namespace: Self.nsMedia, dict: [
            "type": "PAUSE",
            "mediaSessionId": mId,
            "requestId": nextRequestId()
        ])
    }

    func stop() {
        guard let tId = snapshot.transportId, let mId = snapshot.mediaSessionId else { return }
        sendJson(destination: tId, namespace: Self.nsMedia, dict: [
            "type": "STOP",
            "mediaSessionId": mId,
            "requestId": nextRequestId()
        ])
    }

    func seek(toMs ms: Double) {
        guard let tId = snapshot.transportId, let mId = snapshot.mediaSessionId else { return }
        sendJson(destination: tId, namespace: Self.nsMedia, dict: [
            "type": "SEEK",
            "mediaSessionId": mId,
            "currentTime": max(0, ms) / 1000.0,
            "requestId": nextRequestId()
        ])
    }

    func setVolume(_ volume: Double) {
        let clamped = min(1.0, max(0.0, volume))
        sendJson(destination: "receiver-0", namespace: Self.nsReceiver, dict: [
            "type": "SET_VOLUME",
            "volume": ["level": clamped],
            "requestId": nextRequestId()
        ])
    }

    func disconnect() {
        pendingLoad = nil
        heartbeatTask?.cancel()
        heartbeatTask = nil
        connection?.cancel()
        connection = nil
        snapshot = CastV2PlaybackSnapshot()
    }

    private func nextRequestId() -> Int {
        defer { requestCounter += 1 }
        return requestCounter
    }

    private func startHeartbeat() {
        heartbeatTask?.cancel()
        heartbeatTask = Task { @MainActor [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 5_000_000_000)
                guard let self, self.snapshot.connected else { break }
                self.sendJson(destination: "receiver-0", namespace: Self.nsHeartbeat, dict: ["type": "PING"])
                if self.pendingLoad != nil && self.snapshot.transportId == nil {
                    self.launchDefaultMediaReceiver()
                }
            }
        }
    }

    private func receiveNextFrame(on conn: NWConnection) {
        conn.receive(minimumIncompleteLength: 4, maximumLength: 4) { [weak self] headerData, _, isComplete, error in
            guard let headerData, headerData.count == 4, error == nil else {
                Task { @MainActor [weak self] in
                    self?.snapshot.connected = false
                    self?.onStatusUpdate?(self?.snapshot ?? CastV2PlaybackSnapshot())
                }
                return
            }

            let b0 = UInt32(headerData[headerData.startIndex])
            let b1 = UInt32(headerData[headerData.startIndex + 1])
            let b2 = UInt32(headerData[headerData.startIndex + 2])
            let b3 = UInt32(headerData[headerData.startIndex + 3])
            let length = Int((b0 << 24) | (b1 << 16) | (b2 << 8) | b3)

            guard length > 0 && length <= 1_048_576 else { return }

            conn.receive(minimumIncompleteLength: length, maximumLength: length) { [weak self] payload, _, _, payloadError in
                if let payload, payloadError == nil {
                    Task { @MainActor [weak self] in
                        self?.handleIncomingPacket(payload)
                    }
                }
                if !isComplete && payloadError == nil {
                    Task { @MainActor [weak self] in
                        self?.receiveNextFrame(on: conn)
                    }
                }
            }
        }
    }

    private func handleIncomingPacket(_ data: Data) {
        guard let decoded = decodeCastMessage(data),
              let jsonData = decoded.payloadUtf8.data(using: .utf8),
              let json = try? JSONSerialization.jsonObject(with: jsonData) as? [String: Any],
              let type = json["type"] as? String else { return }

        switch type {
        case "PING":
            sendJson(destination: "receiver-0", namespace: Self.nsHeartbeat, dict: ["type": "PONG"])
        case "RECEIVER_STATUS":
            guard let status = json["status"] as? [String: Any] else { return }
            if let vol = status["volume"] as? [String: Any], let level = vol["level"] as? Double {
                snapshot.volume = level
            }
            if let apps = status["applications"] as? [[String: Any]],
               let mediaApp = apps.first(where: { ($0["appId"] as? String) == Self.defaultMediaReceiverAppId }),
               let tId = mediaApp["transportId"] as? String, !tId.isEmpty {
                let isNew = snapshot.transportId != tId
                snapshot.transportId = tId
                if isNew {
                    sendConnect(destination: tId)
                    if let pending = pendingLoad {
                        pendingLoad = nil
                        sendMediaLoad(transportId: tId, url: pending.url, title: pending.title, subtitleUrl: pending.subtitleUrl)
                    }
                }
            }
            onStatusUpdate?(snapshot)
        case "MEDIA_STATUS":
            guard let arr = json["status"] as? [[String: Any]], let first = arr.first else { return }
            if let mId = first["mediaSessionId"] as? Int {
                snapshot.mediaSessionId = mId
            }
            let playerState = (first["playerState"] as? String) ?? ""
            snapshot.isPlaying = (playerState == "PLAYING")
            snapshot.isBuffering = (playerState == "BUFFERING")
            if let cur = first["currentTime"] as? Double {
                snapshot.positionMs = max(0, cur * 1000.0)
            }
            if let media = first["media"] as? [String: Any], let dur = media["duration"] as? Double {
                snapshot.durationMs = max(0, dur * 1000.0)
            }
            onStatusUpdate?(snapshot)
        default:
            break
        }
    }

    private func sendConnect(destination: String) {
        sendJson(destination: destination, namespace: Self.nsConnection, dict: ["type": "CONNECT"])
    }

    private func sendGetStatus() {
        sendJson(destination: "receiver-0", namespace: Self.nsReceiver, dict: [
            "type": "GET_STATUS",
            "requestId": nextRequestId()
        ])
    }

    private func launchDefaultMediaReceiver() {
        sendJson(destination: "receiver-0", namespace: Self.nsReceiver, dict: [
            "type": "LAUNCH",
            "appId": Self.defaultMediaReceiverAppId,
            "requestId": nextRequestId()
        ])
    }

    private func sendMediaLoad(transportId: String, url: String, title: String, subtitleUrl: String?) {
        var media: [String: Any] = [
            "contentId": url,
            "streamType": "BUFFERED",
            "contentType": inferContentType(url),
            "metadata": [
                "metadataType": 0,
                "title": title
            ]
        ]

        if let subtitleUrl, !subtitleUrl.isEmpty {
            media["tracks"] = [[
                "trackId": 1,
                "type": "TEXT",
                "trackContentId": subtitleUrl,
                "trackContentType": "text/vtt",
                "name": "Subtitles",
                "language": "en-US",
                "subtype": "SUBTITLES"
            ]]
        }

        var loadDict: [String: Any] = [
            "type": "LOAD",
            "autoplay": true,
            "currentTime": 0,
            "media": media,
            "requestId": nextRequestId()
        ]
        if let subtitleUrl, !subtitleUrl.isEmpty {
            loadDict["activeTrackIds"] = [1]
        }

        sendJson(destination: transportId, namespace: Self.nsMedia, dict: loadDict)
    }

    private func inferContentType(_ url: String) -> String {
        let lower = url.lowercased().components(separatedBy: "?").first ?? url.lowercased()
        if lower.hasSuffix(".m3u8") { return "application/x-mpegURL" }
        if lower.hasSuffix(".mpd") { return "application/dash+xml" }
        if lower.hasSuffix(".webm") { return "video/webm" }
        return "video/mp4"
    }

    private func sendJson(destination: String, namespace: String, dict: [String: Any]) {
        guard let conn = connection,
              let jsonData = try? JSONSerialization.data(withJSONObject: dict),
              let jsonString = String(data: jsonData, encoding: .utf8) else { return }

        let proto = encodeCastMessage(
            sourceId: "sender-0",
            destinationId: destination,
            namespace: namespace,
            payloadUtf8: jsonString
        )
        var length = UInt32(proto.count).bigEndian
        var frame = Data(bytes: &length, count: 4)
        frame.append(proto)

        conn.send(content: frame, completion: .contentProcessed { _ in })
    }

    private func encodeCastMessage(
        sourceId: String,
        destinationId: String,
        namespace: String,
        payloadUtf8: String
    ) -> Data {
        var out = Data()
        out.append(0x08)
        appendVarint(0, to: &out)
        appendStringField(tag: 0x12, value: sourceId, to: &out)
        appendStringField(tag: 0x1A, value: destinationId, to: &out)
        appendStringField(tag: 0x22, value: namespace, to: &out)
        out.append(0x28)
        appendVarint(0, to: &out)
        appendStringField(tag: 0x32, value: payloadUtf8, to: &out)
        return out
    }

    private func decodeCastMessage(_ data: Data) -> (namespace: String, payloadUtf8: String)? {
        var idx = data.startIndex
        var ns = ""
        var utf8 = ""

        while idx < data.endIndex {
            guard let (tag, nextIdx) = readVarint(data, from: idx) else { return nil }
            idx = nextIdx
            let fieldNumber = Int(tag >> 3)
            let wireType = Int(tag & 0x07)

            switch wireType {
            case 0:
                guard let (_, after) = readVarint(data, from: idx) else { return nil }
                idx = after
            case 2:
                guard let (len, afterLen) = readVarint(data, from: idx) else { return nil }
                let length = Int(len)
                guard length >= 0, afterLen + length <= data.endIndex else { return nil }
                let slice = data[afterLen..<(afterLen + length)]
                let str = String(data: slice, encoding: .utf8) ?? ""
                idx = afterLen + length
                if fieldNumber == 4 { ns = str }
                if fieldNumber == 6 { utf8 = str }
            default:
                return nil
            }
        }
        return (ns, utf8)
    }

    private func appendStringField(tag: UInt8, value: String, to out: inout Data) {
        let bytes = Data(value.utf8)
        out.append(tag)
        appendVarint(UInt64(bytes.count), to: &out)
        out.append(bytes)
    }

    private func appendVarint(_ value: UInt64, to out: inout Data) {
        var v = value
        while true {
            if (v & ~0x7F) == 0 {
                out.append(UInt8(v))
                return
            }
            out.append(UInt8((v & 0x7F) | 0x80))
            v >>= 7
        }
    }

    private func readVarint(_ data: Data, from start: Data.Index) -> (UInt64, Data.Index)? {
        var idx = start
        var shift: UInt64 = 0
        var result: UInt64 = 0
        while idx < data.endIndex && shift < 64 {
            let b = UInt64(data[idx])
            idx += 1
            result |= (b & 0x7F) << shift
            if (b & 0x80) == 0 {
                return (result, idx)
            }
            shift += 7
        }
        return nil
    }
}
