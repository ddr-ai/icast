import AVKit
import SwiftUI

struct RemoteView: View {
    @ObservedObject var store: BeamCastStore
    @State private var subtitleInput: String = ""

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    // Embedded AVPlayer + AirPlay Video Stage
                    AVPlayerStage(player: store.player)
                        .frame(height: 220)
                        .cornerRadius(16)
                        .overlay(
                            RoundedRectangle(cornerRadius: 16)
                                .stroke(BeamCastTheme.outline, lineWidth: 1)
                        )

                    // Status Card
                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Text(store.playback.title)
                                .font(.headline)
                                .foregroundColor(BeamCastTheme.textPrimary)
                            Spacer()
                            Text(store.playback.qualityLabel)
                                .font(.caption.bold())
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(BeamCastTheme.cyan.opacity(0.18))
                                .foregroundColor(BeamCastTheme.cyan)
                                .cornerRadius(8)
                        }
                        Text(store.selectedDevice.map { "Casting to \($0.name)" } ?? "Local / AirPlay Playback")
                            .font(.caption)
                            .foregroundColor(BeamCastTheme.textMuted)
                    }
                    .padding()
                    .background(BeamCastTheme.surface)
                    .cornerRadius(16)

                    // Transport Controls
                    VStack(spacing: 14) {
                        if store.playback.durationMs > 0 {
                            Slider(
                                value: Binding(
                                    get: { store.playback.positionMs },
                                    set: { store.seek(toMs: $0) }
                                ),
                                in: 0...max(1, store.playback.durationMs)
                            )
                            .tint(BeamCastTheme.cyan)
                        }

                        HStack(spacing: 24) {
                            Button {
                                store.seek(toMs: store.playback.positionMs - 15_000)
                            } label: {
                                Image(systemName: "gobackward.15")
                                    .font(.title2)
                            }

                            Button {
                                store.togglePlayPause()
                            } label: {
                                Image(systemName: store.playback.isPlaying ? "pause.circle.fill" : "play.circle.fill")
                                    .font(.system(size: 54))
                                    .foregroundColor(BeamCastTheme.cyan)
                            }

                            Button {
                                store.seek(toMs: store.playback.positionMs + 15_000)
                            } label: {
                                Image(systemName: "goforward.15")
                                    .font(.title2)
                            }

                            Button {
                                store.stopPlayback()
                            } label: {
                                Image(systemName: "stop.circle")
                                    .font(.title2)
                                    .foregroundColor(BeamCastTheme.amber)
                            }
                        }

                        HStack {
                            Image(systemName: "speaker.wave.2.fill")
                                .foregroundColor(BeamCastTheme.textMuted)
                            Slider(
                                value: Binding(
                                    get: { store.playback.volume },
                                    set: { store.setVolume($0) }
                                ),
                                in: 0...1
                            )
                            .tint(BeamCastTheme.cyan)
                        }

                        HStack(spacing: 8) {
                            ForEach([0.75, 1.0, 1.25, 1.5, 2.0], id: \.self) { rate in
                                Button("\(String(format: "%.2gx", rate))") {
                                    store.setSpeed(rate)
                                }
                                .font(.caption.bold())
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(store.playback.speed == rate ? BeamCastTheme.cyan : BeamCastTheme.surfaceElevated)
                                .foregroundColor(store.playback.speed == rate ? .black : BeamCastTheme.textPrimary)
                                .cornerRadius(8)
                            }
                        }
                    }
                    .padding()
                    .background(BeamCastTheme.surface)
                    .cornerRadius(16)

                    // Subtitle Sideload
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Subtitle Track (.vtt / .srt)")
                            .font(.subheadline.bold())
                            .foregroundColor(BeamCastTheme.textPrimary)
                        HStack {
                            TextField("https://.../captions.vtt", text: $subtitleInput)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled(true)
                                .padding(10)
                                .background(BeamCastTheme.background)
                                .cornerRadius(10)
                            Button("Load") {
                                let stream = DetectedStream(
                                    url: subtitleInput,
                                    title: "Custom Subtitle",
                                    kind: subtitleInput.lowercased().hasSuffix(".srt") ? .subtitleSrt : .subtitleVtt
                                )
                                store.castStream(stream)
                            }
                            .buttonStyle(.borderedProminent)
                            .tint(BeamCastTheme.cyan)
                        }
                    }
                    .padding()
                    .background(BeamCastTheme.surface)
                    .cornerRadius(16)
                }
                .padding()
            }
            .background(BeamCastTheme.background.ignoresSafeArea())
            .navigationTitle("Remote Control")
        }
    }
}

private struct AVPlayerStage: UIViewControllerRepresentable {
    let player: AVPlayer

    func makeUIViewController(context: Context) -> AVPlayerViewController {
        let vc = AVPlayerViewController()
        vc.player = player
        vc.allowsPictureInPicturePlayback = true
        return vc
    }

    func updateUIViewController(_ uiViewController: AVPlayerViewController, context: Context) {
        if uiViewController.player !== player {
            uiViewController.player = player
        }
    }
}
