import SwiftUI
import UIKit

struct SettingsView: View {
    @ObservedObject var store: BeamCastStore
    @State private var showRepoJson = false

    private let signerOptions = [
        "ESign / FlareStore",
        "Feather / Scarlet",
        "Sideloadly / TrollStore",
        "AltStore / SideStore"
    ]

    var body: some View {
        NavigationStack {
            Form {
                Section("Developer & Provisioning Profile") {
                    TextField("Bundle Identifier", text: Binding(
                        get: { store.config.bundleIdentifier },
                        set: { val in store.updateConfig { $0.bundleIdentifier = val } }
                    ))
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled(true)

                    Picker("Target IPA Signer", selection: Binding(
                        get: { store.config.signerApp },
                        set: { val in store.updateConfig { $0.signerApp = val } }
                    )) {
                        ForEach(signerOptions, id: \.self) { option in
                            Text(option).tag(option)
                        }
                    }

                    TextField("Provisioning Profile / Cert Note", text: Binding(
                        get: { store.config.provisioningNote },
                        set: { val in store.updateConfig { $0.provisioningNote = val } }
                    ))

                    Stepper("Receiver Port: \(store.config.receiverPort)", value: Binding(
                        get: { store.config.receiverPort },
                        set: { val in store.updateConfig { $0.receiverPort = val } }
                    ), in: 1024...65535)

                    Toggle("Auto-connect Android TV Receiver on LAN", isOn: Binding(
                        get: { store.config.autoConnectReceiver },
                        set: { val in store.updateConfig { $0.autoConnectReceiver = val } }
                    ))

                    Toggle("Desktop Browser User-Agent", isOn: Binding(
                        get: { store.config.desktopUserAgent },
                        set: { val in store.updateConfig { $0.desktopUserAgent = val } }
                    ))
                }
                .listRowBackground(BeamCastTheme.surface)

                Section("GitHub Releases & Universal IPA Updates") {
                    TextField("GitHub Repo (owner/repo)", text: Binding(
                        get: { store.config.githubOwnerRepo },
                        set: { val in store.updateConfig { $0.githubOwnerRepo = val } }
                    ))
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled(true)

                    Button {
                        Task { await store.checkGitHubReleases() }
                    } label: {
                        HStack {
                            Image(systemName: "arrow.triangle.2.circlepath")
                            Text(store.isCheckingRelease ? "Checking GitHub…" : "Check GitHub Releases")
                        }
                    }
                    .disabled(store.isCheckingRelease)

                    if let error = store.releaseError {
                        Text(error)
                            .font(.caption)
                            .foregroundColor(BeamCastTheme.amber)
                    }

                    if let release = store.latestRelease {
                        VStack(alignment: .leading, spacing: 6) {
                            Text("\(release.name ?? release.tagName) (\(release.tagName))")
                                .font(.subheadline.bold())
                            ForEach(release.assets) { asset in
                                if let url = URL(string: asset.browserDownloadUrl) {
                                    Link("Download \(asset.name)", destination: url)
                                        .font(.caption.bold())
                                        .foregroundColor(BeamCastTheme.cyan)
                                }
                            }
                        }
                    }

                    Button(showRepoJson ? "Hide Signer Repo JSON" : "Preview Signer Repo JSON") {
                        showRepoJson.toggle()
                    }
                    if showRepoJson {
                        let json = store.buildUniversalSignerSourceJson()
                        Text(json)
                            .font(.caption2.monospaced())
                            .foregroundColor(BeamCastTheme.cyan)
                        Button("Copy source.json") {
                            UIPasteboard.general.string = json
                            store.showToast("Signer source.json copied")
                        }
                    }
                }
                .listRowBackground(BeamCastTheme.surface)
            }
            .scrollContentBackground(.hidden)
            .background(BeamCastTheme.background)
            .navigationTitle("Developer Settings")
        }
    }
}
