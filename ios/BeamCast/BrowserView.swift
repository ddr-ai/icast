import AVKit
import SwiftUI
import WebKit

struct BrowserView: View {
    @ObservedObject var store: BeamCastStore
    @State private var addressInput: String = ""
    @State private var centeredSearchInput: String = ""
    @State private var showStreamSheet: Bool = false
    @State private var showTabsSheet: Bool = false
    @State private var showLibrarySheet: Bool = false
    @FocusState private var isCenteredSearchFocused: Bool

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if store.activeTab.isHomeTab {
                    centeredHomeTabView
                } else {
                    activeWebsiteTopBar
                    ZStack(alignment: .top) {
                        PersistentTabWebContainer(
                            webView: store.getOrCreateWebView(for: store.activeTab.id)
                        )
                        if store.activeTab.isLoading {
                            ProgressView()
                                .progressViewStyle(.linear)
                                .tint(BeamCastTheme.cyan)
                        }
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                }

                bottomBrowserToolbar
            }
            .background(BeamCastTheme.background.ignoresSafeArea())
            .toolbar(.hidden, for: .navigationBar)
            .onChange(of: store.activeTabId) { _ in
                addressInput = store.activeTab.urlString ?? ""
                centeredSearchInput = ""
            }
            .onChange(of: store.activeTab.urlString) { newVal in
                addressInput = newVal ?? ""
            }
            .onAppear {
                addressInput = store.activeTab.urlString ?? ""
            }
            .sheet(isPresented: $showStreamSheet) {
                DetectedStreamsSheet(store: store, isPresented: $showStreamSheet)
                    .presentationDetents([.medium, .large])
            }
            .sheet(isPresented: $showTabsSheet) {
                TabsManagerSheet(store: store, isPresented: $showTabsSheet)
                    .presentationDetents([.medium, .large])
            }
            .sheet(isPresented: $showLibrarySheet) {
                LibrarySheet(store: store, isPresented: $showLibrarySheet)
                    .presentationDetents([.medium, .large])
            }
            .sheet(isPresented: $store.showQuickDiscoverySheet) {
                QuickCastDiscoverySheet(store: store, isPresented: $store.showQuickDiscoverySheet)
                    .presentationDetents([.medium, .large])
            }
        }
    }

    // MARK: - Default & New Tab View (Centered Search Bar, Zero Demo Data)

    private var centeredHomeTabView: some View {
        VStack(spacing: 20) {
            // Top cast status pill
            HStack {
                castDiscoveryPillButton
                Spacer()
                Button {
                    showLibrarySheet = true
                } label: {
                    Image(systemName: "book")
                        .foregroundColor(BeamCastTheme.textPrimary)
                        .padding(10)
                        .background(BeamCastTheme.surface)
                        .clipShape(Circle())
                }
            }
            .padding(.horizontal)
            .padding(.top, 10)

            Spacer()

            // Centered Brand & Search Bar
            VStack(spacing: 18) {
                VStack(spacing: 6) {
                    Image(systemName: "tv.and.mediabox")
                        .font(.system(size: 38))
                        .foregroundColor(BeamCastTheme.cyan)
                    Text("BeamCast")
                        .font(.title.bold())
                        .foregroundColor(BeamCastTheme.textPrimary)
                    Text(
                        store.selectedDevice != nil
                        ? "Connected to \(store.selectedDevice!.name)"
                        : (store.isScanning ? "Searching for Android TV Receiver…" : "Search the web or enter a video URL")
                    )
                    .font(.caption)
                    .foregroundColor(store.selectedDevice != nil ? BeamCastTheme.emerald : BeamCastTheme.textMuted)
                }

                HStack(spacing: 10) {
                    Image(systemName: "magnifyingglass")
                        .foregroundColor(BeamCastTheme.cyan)
                    TextField("Search Google or enter URL", text: $centeredSearchInput)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled(true)
                        .keyboardType(.webSearch)
                        .submitLabel(.go)
                        .focused($isCenteredSearchFocused)
                        .foregroundColor(BeamCastTheme.textPrimary)
                        .onSubmit {
                            submitCenteredSearch()
                        }

                    if !centeredSearchInput.isEmpty {
                        Button {
                            centeredSearchInput = ""
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundColor(BeamCastTheme.textMuted)
                        }
                    }

                    Button {
                        submitCenteredSearch()
                    } label: {
                        Image(systemName: "arrow.right.circle.fill")
                            .font(.title2)
                            .foregroundColor(BeamCastTheme.cyan)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 14)
                .background(BeamCastTheme.surface)
                .cornerRadius(24)
                .overlay(
                    RoundedRectangle(cornerRadius: 24)
                        .stroke(BeamCastTheme.cyan.opacity(0.45), lineWidth: 1.2)
                )
                .padding(.horizontal, 20)
            }

            if !store.bookmarks.isEmpty {
                VStack(alignment: .leading, spacing: 10) {
                    Text("Bookmarks")
                        .font(.caption.bold())
                        .foregroundColor(BeamCastTheme.textMuted)
                        .padding(.horizontal, 22)

                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 10) {
                            ForEach(store.bookmarks) { item in
                                Button {
                                    store.navigateActiveTab(to: item.urlString)
                                } label: {
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(item.title)
                                            .font(.caption.bold())
                                            .foregroundColor(BeamCastTheme.textPrimary)
                                            .lineLimit(1)
                                        Text(URL(string: item.urlString)?.host ?? item.urlString)
                                            .font(.caption2)
                                            .foregroundColor(BeamCastTheme.cyan)
                                            .lineLimit(1)
                                    }
                                    .frame(width: 140, alignment: .leading)
                                    .padding(12)
                                    .background(BeamCastTheme.surface)
                                    .cornerRadius(12)
                                    .overlay(
                                        RoundedRectangle(cornerRadius: 12)
                                            .stroke(BeamCastTheme.outline, lineWidth: 1)
                                    )
                                }
                            }
                        }
                        .padding(.horizontal, 20)
                    }
                }
            }

            Spacer()
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }

    // MARK: - Active Website Address Bar

    private var activeWebsiteTopBar: some View {
        HStack(spacing: 8) {
            HStack(spacing: 6) {
                Image(systemName: "lock.fill")
                    .font(.caption)
                    .foregroundColor(BeamCastTheme.cyan)
                TextField("Search or enter URL", text: $addressInput)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled(true)
                    .keyboardType(.webSearch)
                    .submitLabel(.go)
                    .font(.subheadline)
                    .foregroundColor(BeamCastTheme.textPrimary)
                    .onSubmit {
                        store.navigateActiveTab(to: addressInput)
                    }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 9)
            .background(BeamCastTheme.surface)
            .cornerRadius(12)
            .overlay(
                RoundedRectangle(cornerRadius: 12)
                    .stroke(BeamCastTheme.outline, lineWidth: 1)
            )

            Button {
                store.toggleBookmarkForActiveTab()
            } label: {
                Image(systemName: store.isCurrentPageBookmarked ? "star.fill" : "star")
                    .font(.body)
                    .foregroundColor(store.isCurrentPageBookmarked ? BeamCastTheme.amber : BeamCastTheme.textPrimary)
                    .padding(9)
                    .background(BeamCastTheme.surface)
                    .cornerRadius(10)
            }

            castDiscoveryPillButton
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 8)
        .background(BeamCastTheme.background)
    }

    private var castDiscoveryPillButton: some View {
        Button {
            store.startDiscovery(manualTrigger: true)
            store.showQuickDiscoverySheet = true
        } label: {
            HStack(spacing: 6) {
                Circle()
                    .fill(
                        store.selectedDevice != nil
                        ? BeamCastTheme.emerald
                        : (store.isScanning ? BeamCastTheme.amber : BeamCastTheme.textMuted)
                    )
                    .frame(width: 8, height: 8)
                Image(systemName: "tv.and.mediabox")
                    .font(.caption.bold())
                Text(store.selectedDevice?.name ?? "Cast")
                    .font(.caption.bold())
                    .lineLimit(1)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 8)
            .background(
                (store.selectedDevice != nil ? BeamCastTheme.emerald : BeamCastTheme.cyan).opacity(0.18)
            )
            .foregroundColor(store.selectedDevice != nil ? BeamCastTheme.emerald : BeamCastTheme.cyan)
            .cornerRadius(999)
        }
    }

    // MARK: - Persistent Bottom Browser Toolbar

    private var bottomBrowserToolbar: some View {
        HStack {
            Button {
                store.goBackActiveTab()
            } label: {
                Image(systemName: "chevron.backward")
                    .frame(width: 36, height: 36)
            }
            .disabled(!store.activeTab.canGoBack)

            Button {
                store.goForwardActiveTab()
            } label: {
                Image(systemName: "chevron.forward")
                    .frame(width: 36, height: 36)
            }
            .disabled(!store.activeTab.canGoForward)

            if !store.activeTab.isHomeTab {
                Button {
                    store.reloadOrStopActiveTab()
                } label: {
                    Image(systemName: store.activeTab.isLoading ? "xmark" : "arrow.clockwise")
                        .frame(width: 36, height: 36)
                }
            }

            Spacer()

            Button {
                showStreamSheet = true
            } label: {
                HStack(spacing: 5) {
                    Image(systemName: "waveform")
                        .font(.caption)
                    Text("\(store.detectedStreams.count)")
                        .font(.caption.bold())
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(
                    (store.detectedStreams.isEmpty ? BeamCastTheme.surfaceElevated : BeamCastTheme.cyan.opacity(0.22))
                )
                .foregroundColor(store.detectedStreams.isEmpty ? BeamCastTheme.textMuted : BeamCastTheme.cyan)
                .cornerRadius(999)
            }

            Spacer()

            Button {
                showLibrarySheet = true
            } label: {
                Image(systemName: "book")
                    .frame(width: 36, height: 36)
            }

            Button {
                store.createNewTab()
            } label: {
                Image(systemName: "plus.square")
                    .frame(width: 36, height: 36)
            }

            Button {
                showTabsSheet = true
            } label: {
                ZStack {
                    RoundedRectangle(cornerRadius: 6)
                        .stroke(BeamCastTheme.textPrimary, lineWidth: 1.5)
                        .frame(width: 22, height: 22)
                    Text("\(store.tabs.count)")
                        .font(.caption2.bold())
                }
                .frame(width: 36, height: 36)
            }
        }
        .foregroundColor(BeamCastTheme.textPrimary)
        .padding(.horizontal, 12)
        .padding(.vertical, 6)
        .background(BeamCastTheme.surface)
        .overlay(
            Rectangle()
                .frame(height: 1)
                .foregroundColor(BeamCastTheme.outline),
            alignment: .top
        )
    }

    private func submitCenteredSearch() {
        let trimmed = centeredSearchInput.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return }
        store.navigateActiveTab(to: trimmed)
        centeredSearchInput = ""
    }
}

// MARK: - Persistent Tab WebView Container

private struct PersistentTabWebContainer: UIViewRepresentable {
    let webView: WKWebView

    func makeUIView(context: Context) -> UIView {
        let container = UIView()
        container.backgroundColor = .clear
        pinWebView(webView, into: container)
        return container
    }

    func updateUIView(_ uiView: UIView, context: Context) {
        pinWebView(webView, into: uiView)
    }

    private func pinWebView(_ wv: WKWebView, into container: UIView) {
        if wv.superview === container { return }
        container.subviews.forEach { $0.removeFromSuperview() }
        wv.translatesAutoresizingMaskIntoConstraints = false
        container.addSubview(wv)
        NSLayoutConstraint.activate([
            wv.topAnchor.constraint(equalTo: container.topAnchor),
            wv.bottomAnchor.constraint(equalTo: container.bottomAnchor),
            wv.leadingAnchor.constraint(equalTo: container.leadingAnchor),
            wv.trailingAnchor.constraint(equalTo: container.trailingAnchor)
        ])
    }
}

// MARK: - Tabs Switcher Sheet

private struct TabsManagerSheet: View {
    @ObservedObject var store: BeamCastStore
    @Binding var isPresented: Bool

    var body: some View {
        NavigationStack {
            List {
                ForEach(store.tabs) { tab in
                    HStack(spacing: 12) {
                        Button {
                            store.switchToTab(tab.id)
                            isPresented = false
                        } label: {
                            HStack(spacing: 10) {
                                Image(systemName: tab.isHomeTab ? "magnifyingglass.circle.fill" : "globe")
                                    .foregroundColor(tab.id == store.activeTabId ? BeamCastTheme.cyan : BeamCastTheme.textMuted)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(tab.title)
                                        .font(.subheadline.bold())
                                        .foregroundColor(BeamCastTheme.textPrimary)
                                        .lineLimit(1)
                                    Text(tab.urlString ?? "Search & New Tab")
                                        .font(.caption2)
                                        .foregroundColor(BeamCastTheme.textMuted)
                                        .lineLimit(1)
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading)
                        }
                        .buttonStyle(.plain)

                        Button {
                            store.closeTab(tab.id)
                        } label: {
                            Image(systemName: "xmark.circle.fill")
                                .foregroundColor(BeamCastTheme.textMuted)
                        }
                        .buttonStyle(.plain)
                    }
                    .listRowBackground(
                        tab.id == store.activeTabId
                        ? BeamCastTheme.cyan.opacity(0.12)
                        : BeamCastTheme.surface
                    )
                }
            }
            .scrollContentBackground(.hidden)
            .background(BeamCastTheme.background)
            .navigationTitle("Open Tabs (\(store.tabs.count))")
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button {
                        store.createNewTab()
                        isPresented = false
                    } label: {
                        Label("New Tab", systemImage: "plus")
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { isPresented = false }
                }
            }
        }
    }
}

// MARK: - Bookmarks & Persistent History Sheet

private struct LibrarySheet: View {
    @ObservedObject var store: BeamCastStore
    @Binding var isPresented: Bool
    @State private var selectedSection = 0

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                Picker("Library", selection: $selectedSection) {
                    Text("Bookmarks (\(store.bookmarks.count))").tag(0)
                    Text("History (\(store.history.count))").tag(1)
                }
                .pickerStyle(.segmented)
                .padding()

                if selectedSection == 0 {
                    if store.bookmarks.isEmpty {
                        emptyMessage("No bookmarks yet. Tap the star icon while on a website to save it.")
                    } else {
                        List {
                            ForEach(store.bookmarks) { item in
                                Button {
                                    store.navigateActiveTab(to: item.urlString)
                                    isPresented = false
                                } label: {
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(item.title).font(.subheadline.bold()).foregroundColor(BeamCastTheme.textPrimary)
                                        Text(item.urlString).font(.caption2).foregroundColor(BeamCastTheme.cyan).lineLimit(1)
                                    }
                                }
                                .listRowBackground(BeamCastTheme.surface)
                            }
                            .onDelete { offsets in
                                offsets.map { store.bookmarks[$0].id }.forEach(store.removeBookmark)
                            }
                        }
                        .scrollContentBackground(.hidden)
                    }
                } else {
                    if store.history.isEmpty {
                        emptyMessage("No browsing history yet.")
                    } else {
                        List {
                            ForEach(store.history) { entry in
                                Button {
                                    store.navigateActiveTab(to: entry.urlString)
                                    isPresented = false
                                } label: {
                                    VStack(alignment: .leading, spacing: 3) {
                                        Text(entry.title).font(.subheadline.bold()).foregroundColor(BeamCastTheme.textPrimary)
                                        Text(entry.urlString).font(.caption2).foregroundColor(BeamCastTheme.textMuted).lineLimit(1)
                                    }
                                }
                                .listRowBackground(BeamCastTheme.surface)
                            }
                            .onDelete { offsets in
                                offsets.map { store.history[$0].id }.forEach(store.deleteHistoryEntry)
                            }
                        }
                        .scrollContentBackground(.hidden)
                    }
                }
            }
            .background(BeamCastTheme.background)
            .navigationTitle(selectedSection == 0 ? "Bookmarks" : "History")
            .toolbar {
                if selectedSection == 1 && !store.history.isEmpty {
                    ToolbarItem(placement: .topBarLeading) {
                        Button("Clear") { store.clearHistory() }
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { isPresented = false }
                }
            }
        }
    }

    private func emptyMessage(_ text: String) -> some View {
        VStack {
            Spacer()
            Text(text)
                .font(.subheadline)
                .foregroundColor(BeamCastTheme.textMuted)
                .multilineTextAlignment(.center)
                .padding(32)
            Spacer()
        }
    }
}

// MARK: - Detected Streams Sheet (Real Sniffed Streams Only)

private struct DetectedStreamsSheet: View {
    @ObservedObject var store: BeamCastStore
    @Binding var isPresented: Bool

    var body: some View {
        NavigationStack {
            Group {
                if store.detectedStreams.isEmpty {
                    VStack(spacing: 10) {
                        Spacer()
                        Image(systemName: "waveform.path.ecg")
                            .font(.largeTitle)
                            .foregroundColor(BeamCastTheme.cyan)
                        Text("No Streams Detected Yet")
                            .font(.headline)
                            .foregroundColor(BeamCastTheme.textPrimary)
                        Text("Navigate to a website with HTML5 video, HLS (.m3u8), DASH (.mpd), or MP4 media to detect castable streams.")
                            .font(.caption)
                            .foregroundColor(BeamCastTheme.textMuted)
                            .multilineTextAlignment(.center)
                            .padding(.horizontal, 28)
                        Spacer()
                    }
                } else {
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
                            .listRowBackground(BeamCastTheme.surface)
                        }
                    }
                    .scrollContentBackground(.hidden)
                }
            }
            .background(BeamCastTheme.background)
            .navigationTitle("Detected Streams")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { isPresented = false }
                }
            }
        }
    }
}

// MARK: - Quick Cast & Discovery Sheet

struct QuickCastDiscoverySheet: View {
    @ObservedObject var store: BeamCastStore
    @Binding var isPresented: Bool

    var body: some View {
        NavigationStack {
            List {
                if let active = store.selectedDevice {
                    Section("Currently Casting To") {
                        HStack {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(active.name)
                                    .font(.headline)
                                    .foregroundColor(BeamCastTheme.emerald)
                                Text(active.subtitle)
                                    .font(.caption)
                                    .foregroundColor(BeamCastTheme.textMuted)
                            }
                            Spacer()
                            Button("Disconnect") {
                                store.disconnectDevice()
                            }
                            .buttonStyle(.bordered)
                            .tint(BeamCastTheme.amber)
                        }
                    }
                    .listRowBackground(BeamCastTheme.surface)
                }

                Section("Apple AirPlay") {
                    HStack {
                        Text("Select AirPlay TV / Speaker")
                            .font(.subheadline)
                            .foregroundColor(BeamCastTheme.textPrimary)
                        Spacer()
                        AirPlayRouteButton()
                            .frame(width: 44, height: 44)
                    }
                }
                .listRowBackground(BeamCastTheme.surface)

                Section("Discovered Receivers on Wi-Fi") {
                    if store.discoveredDevices.isEmpty {
                        Text(store.isScanning ? "Scanning for Android TV & Chromecast receivers…" : "No receivers found yet. Ensure BeamCast TV Receiver is open on the same Wi-Fi.")
                            .font(.caption)
                            .foregroundColor(BeamCastTheme.textMuted)
                    } else {
                        ForEach(store.discoveredDevices) { device in
                            let isSelected = store.selectedDevice?.id == device.id
                            Button {
                                if isSelected {
                                    store.disconnectDevice()
                                } else {
                                    store.selectDevice(device)
                                    isPresented = false
                                }
                            } label: {
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(device.name)
                                            .font(.subheadline.bold())
                                            .foregroundColor(BeamCastTheme.textPrimary)
                                        Text(device.subtitle)
                                            .font(.caption)
                                            .foregroundColor(BeamCastTheme.textMuted)
                                    }
                                    Spacer()
                                    Text(isSelected ? "Active" : "Connect")
                                        .font(.caption.bold())
                                        .foregroundColor(isSelected ? BeamCastTheme.emerald : BeamCastTheme.cyan)
                                }
                            }
                        }
                    }
                }
                .listRowBackground(BeamCastTheme.surface)
            }
            .scrollContentBackground(.hidden)
            .background(BeamCastTheme.background)
            .navigationTitle("Cast & Discovery")
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button {
                        store.startDiscovery(manualTrigger: true)
                    } label: {
                        Label(store.isScanning ? "Scanning…" : "Scan", systemImage: "antenna.radiowaves.left.and.right")
                    }
                }
                ToolbarItem(placement: .topBarTrailing) {
                    Button("Done") { isPresented = false }
                }
            }
        }
    }
}
