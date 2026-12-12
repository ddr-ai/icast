package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ExitToApp
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_SURFACE_VIEW
import com.example.R
import com.example.data.model.DetectedStream
import com.example.data.model.DeveloperConfig
import com.example.data.model.MediaStreamKind
import com.example.data.model.NetworkDiagnostics
import com.example.data.model.PlaybackState
import com.example.data.model.QualityOption
import com.example.data.model.SubtitleOption
import com.example.network.NetworkUtils
import com.example.ui.components.TelemetryBadge
import com.example.ui.theme.BroadcastAmber
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.SignalEmerald
import kotlinx.coroutines.delay

@OptIn(UnstableApi::class)
@Composable
fun ReceiverScreen(
    player: Player,
    playbackState: PlaybackState,
    subtitleCues: List<String>,
    config: DeveloperConfig,
    diagnostics: NetworkDiagnostics,
    onPlayStream: (DetectedStream) -> Unit,
    onTogglePlayPause: () -> Unit,
    onStop: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onSelectQuality: (QualityOption) -> Unit,
    onSelectSubtitle: (SubtitleOption) -> Unit,
    onExitReceiverMode: () -> Unit
) {
    BackHandler {
        onExitReceiverMode()
    }

    val hasActiveVideo = playbackState.currentStreamUrl.isNotBlank()
    var showHud by remember { mutableStateOf(true) }
    var showTrackPanel by remember { mutableStateOf(false) }

    LaunchedEffect(showHud, playbackState.isPlaying, showTrackPanel) {
        if (hasActiveVideo && playbackState.isPlaying && showHud && !showTrackPanel) {
            delay(5000L)
            showHud = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBg)
            .onPreviewKeyEvent { keyEvent ->
                if (keyEvent.type == KeyEventType.KeyDown) {
                    showHud = true
                    when (keyEvent.key) {
                        Key.MediaPlayPause, Key.Spacebar -> {
                            onTogglePlayPause()
                            true
                        }
                        Key.DirectionLeft -> {
                            onSeekTo((playbackState.positionMs - 15_000L).coerceAtLeast(0L))
                            true
                        }
                        Key.DirectionRight -> {
                            onSeekTo(playbackState.positionMs + 15_000L)
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                showHud = !showHud
            }
    ) {
        if (!hasActiveVideo) {
            // Smart TV Idle Ambient Pairing View
            Image(
                painter = painterResource(id = R.drawable.img_receiver_backdrop),
                contentDescription = "Smart TV ambient cinema backdrop",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                ObsidianBg.copy(alpha = 0.55f),
                                ObsidianBg.copy(alpha = 0.90f)
                            )
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                    border = BorderStroke(1.dp, ElectricCyan.copy(alpha = 0.35f)),
                    modifier = Modifier.widthIn(max = 680.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(if (diagnostics.serverRunning) SignalEmerald else BroadcastAmber)
                            )
                            Text(
                                text = if (diagnostics.mdnsRegistered) "TV RECEIVER ONLINE • mDNS READY" else "TV RECEIVER READY",
                                style = MaterialTheme.typography.labelLarge,
                                color = ElectricCyan
                            )
                        }

                        Text(
                            text = config.receiverName,
                            style = MaterialTheme.typography.headlineLarge,
                            textAlign = TextAlign.Center
                        )

                        Text(
                            text = "Cast from the BeamCast mobile browser, or open the Web Receiver URL from any device on Wi-Fi:",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = ObsidianBg,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "http://${diagnostics.localIpAddress}:${diagnostics.serverPort}/receiver",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = ElectricCyan
                                )
                                Text(
                                    text = "WebSocket ws://${diagnostics.localIpAddress}:${diagnostics.serverPort}/ws • ${diagnostics.connectedWebReceivers} paired",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        // Quick Test Playback on TV
                        Text(
                            text = "Instant Adaptive Bitrate Demo Playback",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
                        ) {
                            Button(
                                onClick = {
                                    onPlayStream(
                                        DetectedStream(
                                            id = "tv_demo_sintel",
                                            url = "https://bitdash-a.akamaihd.net/content/sintel/hls/playlist.m3u8",
                                            title = "Sintel (HLS ABR + Subtitles)",
                                            kind = MediaStreamKind.HLS,
                                            mimeType = "application/x-mpegURL"
                                        )
                                    )
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan),
                                modifier = Modifier
                                    .focusable()
                                    .testTag("tv_demo_sintel_button")
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Sintel HLS + Subs", color = ObsidianBg)
                            }

                            OutlinedButton(
                                onClick = {
                                    onPlayStream(
                                        DetectedStream(
                                            id = "tv_demo_bbb",
                                            url = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8",
                                            title = "Big Buck Bunny (Mux HLS)",
                                            kind = MediaStreamKind.HLS,
                                            mimeType = "application/x-mpegURL"
                                        )
                                    )
                                },
                                modifier = Modifier.focusable()
                            ) {
                                Text("Big Buck Bunny HLS")
                            }

                            OutlinedButton(
                                onClick = onExitReceiverMode,
                                modifier = Modifier
                                    .focusable()
                                    .testTag("tv_exit_button")
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.ExitToApp, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Sender Mode")
                            }
                        }
                    }
                }
            }
        } else {
            // Active 10-foot Media3 Video Surface
            PlayerSurface(
                player = player,
                surfaceType = SURFACE_TYPE_SURFACE_VIEW,
                modifier = Modifier.fillMaxSize()
            )

            // Live Compose Subtitle Cue Overlay
            if (subtitleCues.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 32.dp)
                        .padding(bottom = if (showHud) 170.dp else 44.dp)
                ) {
                    Surface(
                        color = Color.Black.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text(
                            text = subtitleCues.joinToString("\n"),
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            if (playbackState.isBuffering) {
                CircularProgressIndicator(
                    color = ElectricCyan,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(56.dp)
                )
            }

            // TV On-Screen Display (OSD) Controls
            AnimatedVisibility(
                visible = showHud,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier.fillMaxSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = 0.7f),
                                    Color.Transparent,
                                    Color.Black.copy(alpha = 0.85f)
                                )
                            )
                        )
                        .safeDrawingPadding()
                        .padding(20.dp)
                ) {
                    // Top Telemetry Header
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Rounded.CastConnected, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(18.dp))
                                Text(
                                    text = config.receiverName,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = ElectricCyan
                                )
                            }
                            Text(
                                text = playbackState.currentTitle,
                                style = MaterialTheme.typography.headlineMedium,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (playbackState.resolutionHeight > 0) {
                                TelemetryBadge("${playbackState.resolutionHeight}p", ElectricCyan)
                            }
                            if (playbackState.bitrateKbps > 0) {
                                TelemetryBadge("${playbackState.bitrateKbps} kbps", BroadcastAmber)
                            }
                            OutlinedButton(
                                onClick = onExitReceiverMode,
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                                modifier = Modifier.focusable()
                            ) {
                                Text("Exit TV", color = Color.White)
                            }
                        }
                    }

                    // Bottom Transport & Track Controls
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.BottomCenter),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (playbackState.errorMessage != null) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(
                                    text = playbackState.errorMessage,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                )
                            }
                        }

                        AnimatedVisibility(visible = showTrackPanel) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    if (playbackState.availableQualities.isNotEmpty()) {
                                        Text("Video Quality (ABR)", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
                                        Row(
                                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            playbackState.availableQualities.forEach { q ->
                                                FilterChip(
                                                    selected = q.isSelected || q.label == playbackState.activeQualityLabel,
                                                    onClick = { onSelectQuality(q) },
                                                    label = { Text(q.label) }
                                                )
                                            }
                                        }
                                    }
                                    if (playbackState.availableSubtitles.isNotEmpty()) {
                                        Text("Subtitles", style = MaterialTheme.typography.labelLarge, color = BroadcastAmber)
                                        Row(
                                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            playbackState.availableSubtitles.forEach { sub ->
                                                FilterChip(
                                                    selected = sub.isSelected || sub.label == playbackState.activeSubtitleLabel,
                                                    onClick = { onSelectSubtitle(sub) },
                                                    label = { Text(sub.label) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        val duration = playbackState.durationMs.coerceAtLeast(1L)
                        val fraction = (playbackState.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
                        Slider(
                            value = fraction,
                            onValueChange = { onSeekTo((it * duration).toLong()) },
                            colors = SliderDefaults.colors(
                                thumbColor = ElectricCyan,
                                activeTrackColor = ElectricCyan
                            )
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${NetworkUtils.formatDuration(playbackState.positionMs)} / ${NetworkUtils.formatDuration(playbackState.durationMs)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White
                            )

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = { onSeekTo((playbackState.positionMs - 15_000L).coerceAtLeast(0L)) },
                                    modifier = Modifier.focusable()
                                ) {
                                    Icon(Icons.Rounded.Replay10, contentDescription = "Rewind 15s", tint = Color.White)
                                }
                                FilledIconButton(
                                    onClick = onTogglePlayPause,
                                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = ElectricCyan),
                                    modifier = Modifier
                                        .size(54.dp)
                                        .focusable()
                                        .testTag("tv_play_pause_button")
                                ) {
                                    Icon(
                                        imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = "Play or pause",
                                        tint = ObsidianBg
                                    )
                                }
                                IconButton(
                                    onClick = { onSeekTo(playbackState.positionMs + 15_000L) },
                                    modifier = Modifier.focusable()
                                ) {
                                    Icon(Icons.Rounded.Forward10, contentDescription = "Forward 15s", tint = Color.White)
                                }
                                IconButton(
                                    onClick = onStop,
                                    modifier = Modifier.focusable()
                                ) {
                                    Icon(Icons.Rounded.Stop, contentDescription = "Stop", tint = MaterialTheme.colorScheme.error)
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                IconButton(
                                    onClick = { showTrackPanel = !showTrackPanel },
                                    modifier = Modifier.focusable()
                                ) {
                                    Icon(
                                        Icons.Rounded.HighQuality,
                                        contentDescription = "Quality and subtitles",
                                        tint = if (showTrackPanel) ElectricCyan else Color.White
                                    )
                                }
                                IconButton(
                                    onClick = { showTrackPanel = !showTrackPanel },
                                    modifier = Modifier.focusable()
                                ) {
                                    Icon(
                                        Icons.Rounded.ClosedCaption,
                                        contentDescription = "Subtitles",
                                        tint = if (playbackState.activeSubtitleLabel != "Off") BroadcastAmber else Color.White
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
