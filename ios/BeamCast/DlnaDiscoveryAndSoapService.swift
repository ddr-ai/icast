import Darwin
import Foundation

final class DlnaDiscoveryAndSoapService {

    func discoverMediaRenderers() async -> [CastDevice] {
        let locations = await sendSsdpDiscoverBurst()
        var found: [CastDevice] = []
        for loc in locations {
            if let device = await fetchDescriptor(locationUrl: loc) {
                found.append(device)
            }
        }
        return found
    }

    private func sendSsdpDiscoverBurst() async -> [String] {
        await withCheckedContinuation { continuation in
            DispatchQueue.global(qos: .utility).async {
                var locations = Set<String>()
                let fd = Darwin.socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
                guard fd >= 0 else {
                    continuation.resume(returning: [])
                    return
                }
                defer { Darwin.close(fd) }

                var reuse: Int32 = 1
                setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &reuse, socklen_t(MemoryLayout<Int32>.size))
                var timeout = timeval(tv_sec: 1, tv_usec: 0)
                setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &timeout, socklen_t(MemoryLayout<timeval>.size))

                var dest = sockaddr_in()
                dest.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
                dest.sin_family = sa_family_t(AF_INET)
                dest.sin_port = UInt16(1900).bigEndian
                dest.sin_addr.s_addr = inet_addr("239.255.255.250")

                let targets = [
                    "urn:schemas-upnp-org:device:MediaRenderer:1",
                    "urn:schemas-upnp-org:service:AVTransport:1",
                    "ssdp:all"
                ]

                for st in targets {
                    let msg = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: \(st)\r\nUSER-AGENT: BeamCast-iOS/1.0 UPnP/1.1\r\n\r\n"
                    let bytes = Array(msg.utf8)
                    bytes.withUnsafeBytes { rawBuf in
                        guard let base = rawBuf.baseAddress else { return }
                        var addrCopy = dest
                        withUnsafePointer(to: &addrCopy) { ptr in
                            ptr.withMemoryRebound(to: sockaddr.self, capacity: 1) { saPtr in
                                _ = Darwin.sendto(fd, base, bytes.count, 0, saPtr, socklen_t(MemoryLayout<sockaddr_in>.size))
                            }
                        }
                    }
                }

                let deadline = Date().addingTimeInterval(2.5)
                var buffer = [UInt8](repeating: 0, count: 4096)
                while Date() < deadline {
                    var sender = sockaddr_storage()
                    var senderLen = socklen_t(MemoryLayout<sockaddr_storage>.size)
                    let n = buffer.withUnsafeMutableBytes { bufPtr -> Int in
                        guard let base = bufPtr.baseAddress else { return -1 }
                        return withUnsafeMutablePointer(to: &sender) { sPtr in
                            sPtr.withMemoryRebound(to: sockaddr.self, capacity: 1) { saPtr in
                                Darwin.recvfrom(fd, base, 4096, 0, saPtr, &senderLen)
                            }
                        }
                    }
                    if n <= 0 { break }
                    if let text = String(bytes: buffer[0..<n], encoding: .utf8) {
                        for line in text.components(separatedBy: "\r\n") {
                            let lower = line.lowercased()
                            if lower.hasPrefix("location:") {
                                let loc = line.dropFirst("location:".count).trimmingCharacters(in: .whitespacesAndNewlines)
                                if !loc.isEmpty { locations.insert(loc) }
                            }
                        }
                    }
                }

                continuation.resume(returning: Array(locations))
            }
        }
    }

    func fetchDescriptor(locationUrl: String) async -> CastDevice? {
        guard let url = URL(string: locationUrl) else { return nil }
        var req = URLRequest(url: url)
        req.timeoutInterval = 3.5
        guard let (data, resp) = try? await URLSession.shared.data(for: req),
              let http = resp as? HTTPURLResponse, (200..<300).contains(http.statusCode) else {
            return nil
        }

        let parser = UpnpXmlParser(baseUrl: url)
        let parsed = parser.parse(data: data)
        guard let avUrl = parsed.avTransportControlUrl else { return nil }

        let host = url.host ?? "dlna-tv"
        let port = url.port ?? 80
        let name = parsed.friendlyName.isEmpty ? (parsed.modelName.isEmpty ? "DLNA TV (\(host))" : parsed.modelName) : parsed.friendlyName
        return CastDevice(
            id: "dlna:\(parsed.udn.isEmpty ? locationUrl : parsed.udn)",
            name: name,
            host: host,
            port: port,
            protocolType: .upnpDlna,
            subtitle: "UPnP / DLNA • \(host):\(port)",
            avTransportControlUrl: avUrl,
            renderingControlUrl: parsed.renderingControlUrl
        )
    }

    func setAvTransportUri(controlUrl: String, mediaUrl: String, title: String) async -> Bool {
        let escUrl = escapeXml(mediaUrl)
        let escTitle = escapeXml(title)
        let didl = "&lt;DIDL-Lite xmlns=&quot;urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/&quot; xmlns:dc=&quot;http://purl.org/dc/elements/1.1/&quot; xmlns:upnp=&quot;urn:schemas-upnp-org:metadata-1-0/upnp/&quot;&gt;&lt;item id=&quot;0&quot; parentID=&quot;-1&quot; restricted=&quot;1&quot;&gt;&lt;dc:title&gt;\(escTitle)&lt;/dc:title&gt;&lt;upnp:class&gt;object.item.videoItem&lt;/upnp:class&gt;&lt;res protocolInfo=&quot;http-get:*:*:*&quot;&gt;\(escUrl)&lt;/res&gt;&lt;/item&gt;&lt;/DIDL-Lite&gt;"

        let body = """
        <?xml version="1.0" encoding="utf-8"?>
        <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
          <s:Body>
            <u:SetAVTransportURI xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
              <InstanceID>0</InstanceID>
              <CurrentURI>\(escUrl)</CurrentURI>
              <CurrentURIMetaData>\(didl)</CurrentURIMetaData>
            </u:SetAVTransportURI>
          </s:Body>
        </s:Envelope>
        """
        return await sendSoap(controlUrl: controlUrl, serviceType: "urn:schemas-upnp-org:service:AVTransport:1", action: "SetAVTransportURI", bodyXml: body)
    }

    func play(controlUrl: String) async -> Bool {
        await sendSimpleTransport(controlUrl: controlUrl, action: "Play", extra: "<Speed>1</Speed>")
    }

    func pause(controlUrl: String) async -> Bool {
        await sendSimpleTransport(controlUrl: controlUrl, action: "Pause", extra: "")
    }

    func stop(controlUrl: String) async -> Bool {
        await sendSimpleTransport(controlUrl: controlUrl, action: "Stop", extra: "")
    }

    func seek(controlUrl: String, positionMs: Double) async -> Bool {
        let total = max(0, Int(positionMs / 1000.0))
        let h = total / 3600
        let m = (total % 3600) / 60
        let s = total % 60
        let target = String(format: "%02d:%02d:%02d", h, m, s)
        return await sendSimpleTransport(controlUrl: controlUrl, action: "Seek", extra: "<Unit>REL_TIME</Unit><Target>\(target)</Target>")
    }

    func setVolume(renderingControlUrl: String, percent: Int) async -> Bool {
        let clamped = min(100, max(0, percent))
        let body = """
        <?xml version="1.0" encoding="utf-8"?>
        <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
          <s:Body>
            <u:SetVolume xmlns:u="urn:schemas-upnp-org:service:RenderingControl:1">
              <InstanceID>0</InstanceID>
              <Channel>Master</Channel>
              <DesiredVolume>\(clamped)</DesiredVolume>
            </u:SetVolume>
          </s:Body>
        </s:Envelope>
        """
        return await sendSoap(controlUrl: renderingControlUrl, serviceType: "urn:schemas-upnp-org:service:RenderingControl:1", action: "SetVolume", bodyXml: body)
    }

    private func sendSimpleTransport(controlUrl: String, action: String, extra: String) async -> Bool {
        let body = """
        <?xml version="1.0" encoding="utf-8"?>
        <s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
          <s:Body>
            <u:\(action) xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
              <InstanceID>0</InstanceID>
              \(extra)
            </u:\(action)>
          </s:Body>
        </s:Envelope>
        """
        return await sendSoap(controlUrl: controlUrl, serviceType: "urn:schemas-upnp-org:service:AVTransport:1", action: action, bodyXml: body)
    }

    private func sendSoap(controlUrl: String, serviceType: String, action: String, bodyXml: String) async -> Bool {
        guard let url = URL(string: controlUrl) else { return false }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = 5.0
        req.setValue("\"\(serviceType)#\(action)\"", forHTTPHeaderField: "SOAPAction")
        req.setValue("text/xml; charset=\"utf-8\"", forHTTPHeaderField: "Content-Type")
        req.httpBody = Data(bodyXml.utf8)

        guard let (_, resp) = try? await URLSession.shared.data(for: req),
              let http = resp as? HTTPURLResponse else {
            return false
        }
        return (200..<300).contains(http.statusCode)
    }

    private func escapeXml(_ input: String) -> String {
        input.replacingOccurrences(of: "&", with: "&amp;")
            .replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
            .replacingOccurrences(of: "\"", with: "&quot;")
            .replacingOccurrences(of: "'", with: "&apos;")
    }
}

private final class UpnpXmlParser: NSObject, XMLParserDelegate {
    struct Result {
        var friendlyName = ""
        var modelName = ""
        var udn = ""
        var avTransportControlUrl: String?
        var renderingControlUrl: String?
    }

    private let baseUrl: URL
    private var result = Result()
    private var currentElement = ""
    private var currentText = ""
    private var inService = false
    private var currentServiceType = ""
    private var currentControlUrl = ""

    init(baseUrl: URL) {
        self.baseUrl = baseUrl
    }

    func parse(data: Data) -> Result {
        let parser = XMLParser(data: data)
        parser.delegate = self
        parser.parse()
        return result
    }

    func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?, qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
        currentElement = elementName
        currentText = ""
        if elementName == "service" {
            inService = true
            currentServiceType = ""
            currentControlUrl = ""
        }
    }

    func parser(_ parser: XMLParser, foundCharacters string: String) {
        currentText += string
    }

    func parser(_ parser: XMLParser, didEndElement elementName: String, namespaceURI: String?, qualifiedName qName: String?) {
        let trimmed = currentText.trimmingCharacters(in: .whitespacesAndNewlines)
        if inService {
            if elementName == "serviceType" {
                currentServiceType = trimmed
            } else if elementName == "controlURL" {
                currentControlUrl = trimmed
            } else if elementName == "service" {
                inService = false
                if currentServiceType.lowercased().contains("avtransport"), !currentControlUrl.isEmpty {
                    result.avTransportControlUrl = URL(string: currentControlUrl, relativeTo: baseUrl)?.absoluteString
                } else if currentServiceType.lowercased().contains("renderingcontrol"), !currentControlUrl.isEmpty {
                    result.renderingControlUrl = URL(string: currentControlUrl, relativeTo: baseUrl)?.absoluteString
                }
            }
        } else {
            if elementName == "friendlyName" && result.friendlyName.isEmpty {
                result.friendlyName = trimmed
            } else if elementName == "modelName" && result.modelName.isEmpty {
                result.modelName = trimmed
            } else if elementName == "UDN" && result.udn.isEmpty {
                result.udn = trimmed
            }
        }
        currentText = ""
    }
}
