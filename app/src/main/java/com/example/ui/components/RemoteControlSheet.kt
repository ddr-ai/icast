package com.example.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.VolumeOff
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.PlaybackState
import com.example.data.model.QualityOption
import com.example.data.model.SubtitleOption
import com.example.network.NetworkUtils
import com.example.ui.theme.BroadcastAmber
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.SignalEmerald

@Composable
fun CastStatusMiniBar(
    playbackState: PlaybackState,
    onTogglePlayPause: () -> Unit,
    onOpenRemote: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeDevice = playbackState.activeDevice
    val hasContent = playbackState.currentStreamUrl.isNotBlank() || activeDevice != null
    if (!hasContent) return

    val indicatorColor by animateColorAsState(
        targetValue = when {
            playbackState.isBuffering -> BroadcastAmber
            playbackState.isPlaying -> SignalEmerald
            else -> ElectricCyan
        },
        label = "status_dot"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(16.dp))
            .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
            .clickable(onClick = onOpenRemote)
            .testTag("cast_mini_bar"),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 4.dp
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(indicatorColor)
                )
                Spacer(Modifier.width(10.dp))
                Icon(
                    imageVector = Icons.Rounded.CastConnected,
                    contentDescription = "Active cast session",
                    tint = ElectricCyan,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = playbackState.currentTitle,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subtitleLine = buildString {
                        append(activeDevice?.name ?: "Local Player")
                        append(" • ")
                        append(playbackState.statusText)
                        if (playbackState.resolutionHeight > 0) {
                            append(" • ${playbackState.resolutionHeight}p")
                        }
                    }
                    Text(
                        text = subtitleLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier.testTag("mini_bar_play_pause")
                ) {
                    Icon(
                        imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playbackState.isPlaying) "Pause" else "Play"
                    )
                }
            }
            if (playbackState.durationMs > 0L) {
                val progress = (playbackState.positionMs.toFloat() / playbackState.durationMs.toFloat())
                    .coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp),
                    color = ElectricCyan,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteControlSheet(
    playbackState: PlaybackState,
    onDismiss: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onStop: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onSelectQuality: (QualityOption) -> Unit,
    onSelectSubtitle: (SubtitleOption) -> Unit,
    onAttachSubtitleUri: (Uri) -> Unit,
    onAttachSubtitleUrl: (String) -> Unit,
    onDisconnect: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var customSubUrl by remember { mutableStateOf("") }
    var showSubInput by remember { mutableStateOf(false) }

    val subPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> uri?.let(onAttachSubtitleUri) }
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = playbackState.activeDevice?.name ?: "Receiver Playback",
                        style = MaterialTheme.typography.labelLarge,
                        color = ElectricCyan
                    )
                    Text(
                        text = playbackState.currentTitle,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (playbackState.activeDevice != null) {
                    OutlinedButton(
                        onClick = {
                            onDisconnect()
                            onDismiss()
                        },
                        modifier = Modifier.testTag("remote_disconnect_button")
                    ) {
                        Text("Disconnect")
                    }
                }
            }

            // Real-time Telemetry Pills
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TelemetryBadge(label = playbackState.statusText, accent = SignalEmerald)
                if (playbackState.resolutionHeight > 0) {
                    TelemetryBadge(
                        label = "${playbackState.resolutionWidth}x${playbackState.resolutionHeight}",
                        accent = ElectricCyan
                    )
                }
                if (playbackState.bitrateKbps > 0) {
                    TelemetryBadge(label = "${playbackState.bitrateKbps} kbps", accent = BroadcastAmber)
                }
                TelemetryBadge(label = playbackState.activeQualityLabel, accent = ElectricCyan)
            }

            // Timeline Scrubber
            Column {
                val duration = playbackState.durationMs.coerceAtLeast(1L)
                var scrubbing by remember { mutableStateOf(false) }
                var scrubFraction by remember { mutableFloatStateOf(0f) }
                val currentFraction = if (scrubbing) {
                    scrubFraction
                } else {
                    (playbackState.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
                }

                Slider(
                    value = currentFraction,
                    onValueChange = {
                        scrubbing = true
                        scrubFraction = it
                    },
                    onValueChangeFinished = {
                        scrubbing = false
                        onSeekTo((scrubFraction * duration).toLong())
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = ElectricCyan,
                        activeTrackColor = ElectricCyan
                    ),
                    modifier = Modifier.testTag("remote_seek_slider")
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = NetworkUtils.formatDuration(playbackState.positionMs),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = NetworkUtils.formatDuration(playbackState.durationMs),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Primary Transport Deck
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = { onSeekTo((playbackState.positionMs - 15_000L).coerceAtLeast(0L)) },
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("remote_seek_back")
                ) {
                    Icon(Icons.Rounded.Replay10, contentDescription = "Rewind 15 seconds", modifier = Modifier.size(30.dp))
                }

                FilledIconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier
                        .size(64.dp)
                        .testTag("remote_play_pause"),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = ElectricCyan,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Icon(
                        imageVector = if (playbackState.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (playbackState.isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(34.dp)
                    )
                }

                IconButton(
                    onClick = { onSeekTo(playbackState.positionMs + 15_000L) },
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("remote_seek_forward")
                ) {
                    Icon(Icons.Rounded.Forward10, contentDescription = "Forward 15 seconds", modifier = Modifier.size(30.dp))
                }

                IconButton(
                    onClick = onStop,
                    modifier = Modifier
                        .size(52.dp)
                        .testTag("remote_stop")
                ) {
                    Icon(
                        Icons.Rounded.Stop,
                        contentDescription = "Stop playback",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            // Volume Control
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { onVolumeChange(if (playbackState.volume > 0f) 0f else 0.85f) }) {
                    Icon(
                        imageVector = if (playbackState.volume == 0f) Icons.Rounded.VolumeOff else Icons.Rounded.VolumeUp,
                        contentDescription = "Toggle mute"
                    )
                }
                Slider(
                    value = playbackState.volume,
                    onValueChange = onVolumeChange,
                    modifier = Modifier.weight(1f),
                    colors = SliderDefaults.colors(
                        thumbColor = BroadcastAmber,
                        activeTrackColor = BroadcastAmber
                    )
                )
                Text(
                    text = "${(playbackState.volume * 100).toInt()}%",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.width(44.dp)
                )
            }

            // Playback Speed
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(18.dp), tint = ElectricCyan)
                    Spacer(Modifier.width(8.dp))
                    Text("Playback Speed", style = MaterialTheme.typography.titleSmall)
                }
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { spd ->
                        FilterChip(
                            selected = playbackState.playbackSpeed == spd,
                            onClick = { onSpeedChange(spd) },
                            label = { Text("${spd}x") }
                        )
                    }
                }
            }

            // Adaptive Bitrate / Quality Tracks
            if (playbackState.availableQualities.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.HighQuality, contentDescription = null, modifier = Modifier.size(18.dp), tint = ElectricCyan)
                        Spacer(Modifier.width(8.dp))
                        Text("Adaptive Bitrate & Quality", style = MaterialTheme.typography.titleSmall)
                    }
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        playbackState.availableQualities.forEach { option ->
                            FilterChip(
                                selected = option.isSelected || option.label == playbackState.activeQualityLabel,
                                onClick = { onSelectQuality(option) },
                                label = { Text(option.label) }
                            )
                        }
                    }
                }
            }

            // Subtitles & Sideloading
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.ClosedCaption, contentDescription = null, modifier = Modifier.size(18.dp), tint = BroadcastAmber)
                        Spacer(Modifier.width(8.dp))
                        Text("Subtitles (${playbackState.activeSubtitleLabel})", style = MaterialTheme.typography.titleSmall)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AssistChip(
                            onClick = { subPickerLauncher.launch(arrayOf("text/vtt", "application/x-subrip", "text/plain", "*/*")) },
                            label = { Text(".VTT/.SRT") },
                            leadingIcon = { Icon(Icons.Rounded.Subtitles, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
                        AssistChip(
                            onClick = { showSubInput = !showSubInput },
                            label = { Text("URL") }
                        )
                    }
                }

                if (showSubInput) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = customSubUrl,
                            onValueChange = { customSubUrl = it },
                            label = { Text("Subtitle .vtt or .srt URL") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        FilledTonalButton(
                            onClick = {
                                if (customSubUrl.isNotBlank()) {
                                    onAttachSubtitleUrl(customSubUrl.trim())
                                    showSubInput = false
                                }
                            },
                            colors = ButtonDefaults.filledTonalButtonColors(containerColor = ElectricCyan)
                        ) {
                            Text("Load", color = MaterialTheme.colorScheme.onPrimary)
                        }
                    }
                }

                if (playbackState.availableSubtitles.isNotEmpty()) {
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
}

@Composable
fun TelemetryBadge(
    label: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = accent.copy(alpha = 0.14f),
        border = androidx.compose.foundation.BorderStroke(1.dp, accent.copy(alpha = 0.35f))
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = accent,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}
