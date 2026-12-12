import AVKit
import SwiftUI

struct DevicesView: View {
    @ObservedObject var store: BeamCastStore
    @State private var showManualSheet = false
    @State private var manualName = ""
    @State private var manualHost = ""
    @State private var manualPort = "8080"
    @State private var manualProtocol: CastProtocol = .localReceiver

    var body: some View {
        NavigationStack {
            List {
                Section {
                    HStack {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("Apple AirPlay Route")
                                .font(.headline)
                                .foregroundColor(BeamCastTheme.textPrimary)
                            Text("Stream adaptive HLS/MP4 directly to Apple TV or AirPlay 2 speakers.")
                                .font(.caption)
                                .foregroundColor(BeamCastTheme.textMuted)
                        }
                        Spacer()
                        AirPlayRouteButton()
                            .frame(width: 44, height: 44)
                    }
                    .padding(.vertical, 6)
                }
                .listRowBackground(BeamCastTheme.surface)

                Section {
                    if store.discoveredDevices.isEmpty {
                        VStack(alignment: .leading, spacing: 8) {
                            Text(store.isScanning ? "Scanning Bonjour & LAN endpoints…" : "No local receivers discovered yet.")
                                .font(.subheadline)
                                .foregroundColor(BeamCastTheme.textPrimary)
                            Text("Tap + to connect directly to a BeamCast TV Receiver IP or Chromecast host on Wi-Fi.")
                                .font(.caption)
                                .foregroundColor(BeamCastTheme.textMuted)
                        }
                        .padding(.vertical, 8)
                    } else {
                        ForEach(store.discoveredDevices) { device in
                            let isSelected = store.selectedDevice?.id == device.id
                            Button {
                                if isSelected {
                                    store.disconnectDevice()
                                } else {
                                    store.selectDevice(device)
                                }
                            } label: {
                                HStack(spacing: 12) {
                                    Image(systemName: iconForProtocol(device.protocolType))
                                        .font(.title3)
                                        .foregroundColor(isSelected ? BeamCastTheme.emerald : BeamCastTheme.cyan)
                                        .frame(width: 36, height: 36)
                                        .background(BeamCastTheme.surfaceElevated)
                                        .cornerRadius(10)

                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(device.name)
                                            .font(.subheadline.bold())
                                            .foregroundColor(BeamCastTheme.textPrimary)
                                        Text(device.subtitle)
                                            .font(.caption)
                                            .foregroundColor(BeamCastTheme.textMuted)
                                    }

                                    Spacer()

                                    Text(isSelected ? "Connected" : "Connect")
                                        .font(.caption.bold())
                                        .foregroundColor(isSelected ? BeamCastTheme.emerald : BeamCastTheme.cyan)
                                }
                            }
                        }
                    }
                } header: {
                    Text("Discovered Cast & LAN Receivers")
                }
                .listRowBackground(BeamCastTheme.surface)
            }
            .scrollContentBackground(.hidden)
            .background(BeamCastTheme.background)
            .navigationTitle("Receivers")
            .toolbar {
                ToolbarItem(placement: .topBarTrailing) {
                    HStack {
                        Button {
                            showManualSheet = true
                        } label: {
                            Image(systemName: "plus")
                        }
                        Button {
                            store.startDiscovery(manualTrigger: true)
                        } label: {
                            Image(systemName: store.isScanning ? "antenna.radiowaves.left.and.right" : "arrow.clockwise")
                        }
                    }
                }
            }
            .sheet(isPresented: $showManualSheet) {
                NavigationStack {
                    Form {
                        TextField("Receiver Name (optional)", text: $manualName)
                        TextField(
                            manualProtocol == .upnpDlna
                                ? "IP or http://.../description.xml"
                                : "IPv4 Address (e.g. 192.168.1.42)",
                            text: $manualHost
                        )
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled(true)
                        .keyboardType(.URL)
                        TextField("Port", text: $manualPort)
                            .keyboardType(.numberPad)
                        Picker("Protocol", selection: $manualProtocol) {
                            ForEach(CastProtocol.allCases) { proto in
                                Text(proto.rawValue).tag(proto)
                            }
                        }
                        .onChange(of: manualProtocol) { newProto in
                            switch newProto {
                            case .localReceiver: manualPort = "8080"
                            case .chromecast: manualPort = "8009"
                            case .airPlay: manualPort = "7000"
                            case .upnpDlna: manualPort = "80"
                            }
                        }
                    }
                    .navigationTitle("Add Receiver IP")
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Cancel") { showManualSheet = false }
                        }
                        ToolbarItem(placement: .confirmationAction) {
                            Button("Add") {
                                store.addManualDevice(
                                    name: manualName,
                                    host: manualHost,
                                    port: Int(manualPort) ?? 8080,
                                    protocolType: manualProtocol
                                )
                                showManualSheet = false
                            }
                        }
                    }
                }
            }
        }
    }

    private func iconForProtocol(_ proto: CastProtocol) -> String {
        switch proto {
        case .chromecast: return "tv.and.mediabox"
        case .airPlay: return "airplayvideo"
        case .upnpDlna: return "tv"
        case .localReceiver: return "dot.radiowaves.left.and.right"
        }
    }
}

struct AirPlayRouteButton: UIViewRepresentable {
    func makeUIView(context: Context) -> AVRoutePickerView {
        let picker = AVRoutePickerView()
        picker.activeTintColor = UIColor(red: 0.22, green: 0.74, blue: 0.97, alpha: 1.0)
        picker.tintColor = UIColor.white
        picker.prioritizesVideoDevices = true
        return picker
    }

    func updateUIView(_ uiView: AVRoutePickerView, context: Context) {}
}
