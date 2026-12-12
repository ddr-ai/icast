import SwiftUI

@main
struct BeamCastApp: App {
    @StateObject private var store = BeamCastStore()

    var body: some Scene {
        WindowGroup {
            ZStack(alignment: .top) {
                TabView {
                    BrowserView(store: store)
                        .tabItem {
                            Label("Browser", systemImage: "safari")
                        }

                    DevicesView(store: store)
                        .tabItem {
                            Label("Devices", systemImage: "tv.and.mediabox")
                        }

                    RemoteView(store: store)
                        .tabItem {
                            Label("Remote", systemImage: "play.tv")
                        }

                    SettingsView(store: store)
                        .tabItem {
                            Label("Settings", systemImage: "gearshape.2")
                        }
                }
                .tint(BeamCastTheme.cyan)
                .preferredColorScheme(.dark)

                if let toast = store.toastMessage {
                    Text(toast)
                        .font(.caption.bold())
                        .padding(.horizontal, 14)
                        .padding(.vertical, 8)
                        .background(BeamCastTheme.surfaceElevated)
                        .foregroundColor(BeamCastTheme.cyan)
                        .cornerRadius(999)
                        .overlay(
                            RoundedRectangle(cornerRadius: 999)
                                .stroke(BeamCastTheme.cyan.opacity(0.45), lineWidth: 1)
                        )
                        .padding(.top, 8)
                        .transition(.move(edge: .top).combined(with: .opacity))
                }
            }
        }
    }
}
