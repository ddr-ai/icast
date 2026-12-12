import SwiftUI
import WebKit

struct BrowserView: View {
    @ObservedObject var store: BeamCastStore
    @State private var urlInput: String = ""
    @State private var showStreamSheet: Bool = false
    @State private var webCommand: WebNavigationCommand? = nil

    var body: some View {
        NavigationStack {
            VStack(spacing: 10) {
                HStack(spacing: 8) {
                    HStack(spacing: 6) {
                        Image(systemName: "globe")
                            .foregroundColor(BeamCastTheme.cyan)
                        TextField("Enter URL or .m3u8 / .mp4 stream", text: $urlInput)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled(true)
                            .keyboardType(.URL)
                            .foregroundColor(BeamCastTheme.textPrimary)
                            .onSubmit {
                                store.navigateBrowser(to: urlInput)
                            }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 10)
                    .background(BeamCastTheme.surface)
                    .cornerRadius(12)
                    .overlay(
                        RoundedRectangle(cornerRadius: 12)
                            .stroke(BeamCastTheme.outline, lineWidth: 1)
                    )

                    Button {
                        store.navigateBrowser(to: urlInput)
                    } label: {
                        Image(systemName: "arrow.right.circle.fill")
                            .font(.title2)
                            .foregroundColor(BeamCastTheme.cyan)
                    }
                }
                .padding(.horizontal)

                // Quick controls & stream badge
                HStack(spacing: 10) {
                    Button { webCommand = .back } label: {
                        Image(systemName: "chevron.backward")
                    }
                    .buttonStyle(.bordered)

                    Button { webCommand = .reload } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                    .buttonStyle(.bordered)

                    Spacer()

                    Button {
                        showStreamSheet = true
                    } label: {
                        HStack(spacing: 6) {
                            Circle()
                                .fill(BeamCastTheme.emerald)
                                .frame(width: 8, height: 8)
                            Text("Streams (\(store.detectedStreams.count))")
                                .font(.caption.bold())
                        }
                        .padding(.horizontal, 12)
                        .padding(.vertical, 7)
                        .background(BeamCastTheme.cyan.opacity(0.18))
                        .foregroundColor(BeamCastTheme.cyan)
                        .cornerRadius(999)
                    }
                }
                .padding(.horizontal)

                ZStack(alignment: .top) {
                    SniffingWebView(
                        urlToLoad: $store.pendingLoadUrl,
                        command: $webCommand,
                        desktopUserAgent: store.config.desktopUserAgent,
                        onUrlChanged: { newUrl, title in
                            urlInput = newUrl
                            store.browserUrlString = newUrl
                            if !title.isEmpty { store.pageTitle = title }
                        },
                        onLoadingChanged: { loading in
                            store.isLoadingPage = loading
                        },
                        onStreamDetected: { urlString in
                            if let detected = StreamClassifier.classify(urlString: urlString, titleHint: store.pageTitle) {
                                store.recordDetectedStream(detected)
                            }
                        }
                    )
                    .cornerRadius(14)
                    .padding(.horizontal, 8)

                    if store.isLoadingPage {
                        ProgressView()
                            .progressViewStyle(.linear)
                            .tint(BeamCastTheme.cyan)
                            .padding(.horizontal, 16)
                    }
                }
            }
            .background(BeamCastTheme.background.ignoresSafeArea())
            .navigationTitle("Media Browser")
            .navigationBarTitleDisplayMode(.inline)
            .onAppear {
                if urlInput.isEmpty {
                    urlInput = store.browserUrlString
                    store.pendingLoadUrl = store.browserUrlString
                }
            }
            .sheet(isPresented: $showStreamSheet) {
                DetectedStreamsSheet(store: store, isPresented: $showStreamSheet)
                    .presentationDetents([.medium, .large])
            }
        }
    }
}

private struct DetectedStreamsSheet: View {
    @ObservedObject var store: BeamCastStore
    @Binding var isPresented: Bool

    var body: some View {
        NavigationStack {
            List {
                ForEach(store.detectedStreams) { stream in
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text(stream.kind.rawValue)
                                .font(.caption2.bold())
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3)
                                .background(
                                    (stream.kind.isSubtitle ? BeamCastTheme.amber : BeamCastTheme.cyan).opacity(0.18)
                                )
                                .foregroundColor(stream.kind.isSubtitle ? BeamCastTheme.amber : BeamCastTheme.cyan)
                                .cornerRadius(6)
                            Spacer()
                            Button(stream.kind.isSubtitle ? "Attach Sub" : "Cast") {
                                store.castStream(stream)
                                isPresented = false
                            }
                            .buttonStyle(.borderedProminent)
                            .tint(BeamCastTheme.cyan)
                        }
                        Text(stream.title)
                            .font(.subheadline.bold())
                        Text(stream.url)
                            .font(.caption2)
                            .foregroundColor(.secondary)
                            .lineLimit(2)
                    }
                    .padding(.vertical, 4)
                }
            }
            .navigationTitle("Detected Streams")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { isPresented = false }
                }
            }
        }
    }
}

enum WebNavigationCommand {
    case back
    case reload
}

struct SniffingWebView: UIViewRepresentable {
    @Binding var urlToLoad: String?
    @Binding var command: WebNavigationCommand?
    let desktopUserAgent: Bool
    let onUrlChanged: (String, String) -> Void
    let onLoadingChanged: (Bool) -> Void
    let onStreamDetected: (String) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(self)
    }

    func makeUIView(context: Context) -> WKWebView {
        let contentController = WKUserContentController()
        contentController.add(context.coordinator, name: "beamcastStream")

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

        let config = WKWebViewConfiguration()
        config.userContentController = contentController
        config.allowsInlineMediaPlayback = true
        config.allowsAirPlayForMediaPlayback = true

        let webView = WKWebView(frame: .zero, configuration: config)
        webView.navigationDelegate = context.coordinator
        webView.allowsBackForwardNavigationGestures = true
        if desktopUserAgent {
            webView.customUserAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 14_0) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Safari/605.1.15"
        }
        return webView
    }

    func updateUIView(_ uiView: WKWebView, context: Context) {
        if let pending = urlToLoad, let url = URL(string: pending) {
            if context.coordinator.lastLoadedUrl != pending {
                context.coordinator.lastLoadedUrl = pending
                uiView.load(URLRequest(url: url))
            }
            DispatchQueue.main.async {
                urlToLoad = nil
            }
        }
        if let cmd = command {
            switch cmd {
            case .back:
                if uiView.canGoBack { uiView.goBack() }
            case .reload:
                uiView.reload()
            }
            DispatchQueue.main.async {
                command = nil
            }
        }
    }

    final class Coordinator: NSObject, WKNavigationDelegate, WKScriptMessageHandler {
        var parent: SniffingWebView
        var lastLoadedUrl: String? = nil

        init(_ parent: SniffingWebView) {
            self.parent = parent
        }

        func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
            if message.name == "beamcastStream", let urlStr = message.body as? String {
                DispatchQueue.main.async {
                    self.parent.onStreamDetected(urlStr)
                }
            }
        }

        func webView(_ webView: WKWebView, didStartProvisionalNavigation navigation: WKNavigation!) {
            parent.onLoadingChanged(true)
        }

        func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
            parent.onLoadingChanged(false)
            if let current = webView.url?.absoluteString {
                parent.onUrlChanged(current, webView.title ?? "")
                parent.onStreamDetected(current)
            }
        }

        func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
            parent.onLoadingChanged(false)
        }

        func webView(
            _ webView: WKWebView,
            decidePolicyFor navigationAction: WKNavigationAction,
            decisionHandler: @escaping (WKNavigationActionPolicy) -> Void
        ) {
            if let urlStr = navigationAction.request.url?.absoluteString {
                parent.onStreamDetected(urlStr)
            }
            decisionHandler(.allow)
        }
    }
}
