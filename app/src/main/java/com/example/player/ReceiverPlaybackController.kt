package com.example.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.SessionAvailabilityListener
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import com.example.data.model.PlaybackState
import com.example.data.model.QualityOption
import com.example.data.model.SubtitleOption
import com.google.android.gms.cast.framework.CastContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class ReceiverPlaybackController(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val trackSelector = DefaultTrackSelector(context)

    val exoPlayer: ExoPlayer = ExoPlayer.Builder(context)
        .setTrackSelector(trackSelector)
        .build()

    private var castPlayer: CastPlayer? = null
    private val _castSessionActive = MutableStateFlow(false)
    val castSessionActive: StateFlow<Boolean> = _castSessionActive.asStateFlow()

    private val _playbackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = _playbackState.asStateFlow()

    private val _subtitleCues = MutableStateFlow<List<String>>(emptyList())
    val subtitleCues: StateFlow<List<String>> = _subtitleCues.asStateFlow()

    private var progressPollingJob: Job? = null
    private var currentTracks: Tracks = Tracks.EMPTY
    private var lastSubtitleUrl: String? = null

    private val activePlayer: Player
        get() = if (_castSessionActive.value && castPlayer != null) castPlayer!! else exoPlayer

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(playbackState: Int) {
            updatePlayerSnapshot()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updatePlayerSnapshot()
        }

        override fun onTracksChanged(tracks: Tracks) {
            currentTracks = tracks
            parseTracks(tracks)
            updatePlayerSnapshot()
        }

        override fun onCues(cueGroup: CueGroup) {
            _subtitleCues.value = cueGroup.cues.mapNotNull { it.text?.toString()?.trim() }
                .filter { it.isNotEmpty() }
        }

        override fun onPlayerError(error: PlaybackException) {
            _playbackState.update {
                it.copy(
                    isBuffering = false,
                    isPlaying = false,
                    errorMessage = error.localizedMessage ?: "Playback failed (${error.errorCodeName})",
                    statusText = "Error"
                )
            }
        }
    }

    init {
        exoPlayer.addListener(playerListener)
        initCastPlayer()
        startProgressPolling()
    }

    private fun initCastPlayer() {
        runCatching {
            val castContext = CastContext.getSharedInstance(context)
            castPlayer = CastPlayer(castContext).apply {
                setSessionAvailabilityListener(object : SessionAvailabilityListener {
                    override fun onCastSessionAvailable() {
                        _castSessionActive.value = true
                        addListener(playerListener)
                        updatePlayerSnapshot()
                    }

                    override fun onCastSessionUnavailable() {
                        removeListener(playerListener)
                        _castSessionActive.value = false
                        updatePlayerSnapshot()
                    }
                })
            }
        }
    }

    fun loadMedia(
        url: String,
        title: String,
        subtitleUrl: String? = null,
        maxBitrateKbps: Int = 0
    ) {
        if (url.isBlank()) return
        lastSubtitleUrl = subtitleUrl?.takeIf { it.isNotBlank() }

        if (maxBitrateKbps > 0) {
            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                .buildUpon()
                .setMaxVideoBitrate(maxBitrateKbps * 1000)
                .build()
        } else {
            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                .buildUpon()
                .setMaxVideoBitrate(Int.MAX_VALUE)
                .build()
        }

        val mimeType = inferMedia3MimeType(url)
        val itemBuilder = MediaItem.Builder()
            .setUri(Uri.parse(url))
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())

        if (mimeType != null) {
            itemBuilder.setMimeType(mimeType)
        }

        if (!lastSubtitleUrl.isNullOrBlank()) {
            val subMime = if (lastSubtitleUrl!!.lowercase().contains(".srt")) {
                MimeTypes.APPLICATION_SUBRIP
            } else {
                MimeTypes.TEXT_VTT
            }
            val subConfig = MediaItem.SubtitleConfiguration.Builder(Uri.parse(lastSubtitleUrl))
                .setMimeType(subMime)
                .setLanguage("en")
                .setLabel("External Subtitle")
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
            itemBuilder.setSubtitleConfigurations(listOf(subConfig))
        }

        _subtitleCues.value = emptyList()
        _playbackState.update {
            it.copy(
                currentStreamUrl = url,
                currentTitle = title,
                activeSubtitleUrl = lastSubtitleUrl,
                activeSubtitleLabel = if (lastSubtitleUrl != null) "External Subtitle" else "Off",
                errorMessage = null,
                isBuffering = true,
                statusText = "Buffering"
            )
        }

        val player = activePlayer
        player.setMediaItem(itemBuilder.build())
        player.prepare()
        player.play()
    }

    fun attachSubtitle(subtitleUrl: String?) {
        val currentUrl = _playbackState.value.currentStreamUrl
        val currentTitle = _playbackState.value.currentTitle
        if (currentUrl.isBlank()) return
        val pos = activePlayer.currentPosition
        loadMedia(currentUrl, currentTitle, subtitleUrl)
        if (pos > 0L) activePlayer.seekTo(pos)
    }

    fun play() {
        activePlayer.play()
    }

    fun pause() {
        activePlayer.pause()
    }

    fun stop() {
        activePlayer.stop()
        activePlayer.clearMediaItems()
        _subtitleCues.value = emptyList()
        _playbackState.update {
            it.copy(
                isPlaying = false,
                isBuffering = false,
                currentStreamUrl = "",
                currentTitle = "No media loaded",
                positionMs = 0L,
                durationMs = 0L,
                statusText = "Idle"
            )
        }
    }

    fun seekTo(positionMs: Long) {
        activePlayer.seekTo(positionMs.coerceAtLeast(0L))
        updatePlayerSnapshot()
    }

    fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        exoPlayer.volume = clamped
        _playbackState.update { it.copy(volume = clamped, isMuted = clamped == 0f) }
    }

    fun setPlaybackSpeed(speed: Float) {
        activePlayer.setPlaybackSpeed(speed.coerceIn(0.5f, 2.0f))
        _playbackState.update { it.copy(playbackSpeed = speed) }
    }

    fun selectQuality(option: QualityOption) {
        val builder = activePlayer.trackSelectionParameters.buildUpon()
        if (option.groupIndex < 0 || option.trackIndex < 0) {
            builder.clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        } else {
            val group = currentTracks.groups.getOrNull(option.groupIndex)
            if (group != null) {
                builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
            }
        }
        activePlayer.trackSelectionParameters = builder.build()
        _playbackState.update { it.copy(activeQualityLabel = option.label) }
    }

    fun selectSubtitle(option: SubtitleOption) {
        val builder = activePlayer.trackSelectionParameters.buildUpon()
        if (option.groupIndex < 0 || option.trackIndex < 0) {
            builder.clearOverridesOfType(C.TRACK_TYPE_TEXT)
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            _subtitleCues.value = emptyList()
        } else {
            val group = currentTracks.groups.getOrNull(option.groupIndex)
            if (group != null) {
                builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, option.trackIndex))
            }
        }
        activePlayer.trackSelectionParameters = builder.build()
        _playbackState.update { it.copy(activeSubtitleLabel = option.label) }
    }

    private fun parseTracks(tracks: Tracks) {
        val qualities = mutableListOf(
            QualityOption(
                id = "auto",
                label = "Auto (ABR)",
                isSelected = !activePlayer.trackSelectionParameters.overrides.keys.any {
                    it.type == C.TRACK_TYPE_VIDEO
                }
            )
        )
        val subtitles = mutableListOf(
            SubtitleOption(
                id = "off",
                label = "Off",
                isSelected = activePlayer.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
            )
        )

        var activeBitrate = 0
        var activeW = 0
        var activeH = 0

        tracks.groups.forEachIndexed { gIdx, group ->
            when (group.type) {
                C.TRACK_TYPE_VIDEO -> {
                    for (tIdx in 0 until group.length) {
                        if (!group.isTrackSupported(tIdx)) continue
                        val format = group.getTrackFormat(tIdx)
                        val kbps = (format.bitrate.takeIf { it > 0 } ?: 0) / 1000
                        val h = format.height.takeIf { it > 0 } ?: 0
                        val w = format.width.takeIf { it > 0 } ?: 0
                        val selected = group.isTrackSelected(tIdx)
                        if (selected) {
                            activeBitrate = kbps
                            activeW = w
                            activeH = h
                        }
                        val label = buildString {
                            if (h > 0) append("${h}p") else append("Video")
                            if (kbps > 0) append(" • ${kbps} kbps")
                        }
                        qualities.add(
                            QualityOption(
                                id = "v_${gIdx}_$tIdx",
                                label = label,
                                bitrateKbps = kbps,
                                width = w,
                                height = h,
                                groupIndex = gIdx,
                                trackIndex = tIdx,
                                isSelected = selected
                            )
                        )
                    }
                }
                C.TRACK_TYPE_TEXT -> {
                    for (tIdx in 0 until group.length) {
                        if (!group.isTrackSupported(tIdx)) continue
                        val format = group.getTrackFormat(tIdx)
                        val lang = format.language ?: "und"
                        val label = format.label ?: lang.uppercase()
                        subtitles.add(
                            SubtitleOption(
                                id = "s_${gIdx}_$tIdx",
                                label = label,
                                language = lang,
                                groupIndex = gIdx,
                                trackIndex = tIdx,
                                isSelected = group.isTrackSelected(tIdx)
                            )
                        )
                    }
                }
            }
        }

        val activeQuality = qualities.firstOrNull { it.isSelected && it.id != "auto" }?.label
            ?: if (activeH > 0) "Auto (${activeH}p)" else "Auto (ABR)"
        val activeSub = subtitles.firstOrNull { it.isSelected && it.id != "off" }?.label ?: "Off"

        _playbackState.update {
            it.copy(
                availableQualities = qualities.distinctBy { q -> q.label },
                availableSubtitles = subtitles,
                bitrateKbps = activeBitrate,
                resolutionWidth = activeW,
                resolutionHeight = activeH,
                activeQualityLabel = activeQuality,
                activeSubtitleLabel = activeSub
            )
        }
    }

    private fun startProgressPolling() {
        progressPollingJob = scope.launch {
            while (isActive) {
                updatePlayerSnapshot()
                delay(500L)
            }
        }
    }

    private fun updatePlayerSnapshot() {
        val player = activePlayer
        val duration = player.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: 0L
        val pos = player.currentPosition.coerceAtLeast(0L)
        val buffered = player.bufferedPosition.coerceAtLeast(0L)
        val isBuffering = player.playbackState == Player.STATE_BUFFERING
        val isPlaying = player.isPlaying
        val status = when {
            _playbackState.value.errorMessage != null -> "Error"
            isBuffering -> "Buffering"
            isPlaying -> "Playing"
            player.playbackState == Player.STATE_ENDED -> "Ended"
            _playbackState.value.currentStreamUrl.isNotBlank() -> "Paused"
            else -> "Idle"
        }
        val format = exoPlayer.videoFormat
        _playbackState.update {
            it.copy(
                isPlaying = isPlaying,
                isBuffering = isBuffering,
                positionMs = pos,
                durationMs = duration,
                bufferedPositionMs = buffered,
                bitrateKbps = (format?.bitrate?.takeIf { b -> b > 0 }?.div(1000)) ?: it.bitrateKbps,
                resolutionWidth = format?.width?.takeIf { w -> w > 0 } ?: it.resolutionWidth,
                resolutionHeight = format?.height?.takeIf { h -> h > 0 } ?: it.resolutionHeight,
                statusText = status
            )
        }
    }

    private fun inferMedia3MimeType(url: String): String? {
        val clean = url.lowercase().substringBefore("?")
        return when {
            clean.endsWith(".m3u8") -> MimeTypes.APPLICATION_M3U8
            clean.endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
            clean.endsWith(".mp4") -> MimeTypes.VIDEO_MP4
            clean.endsWith(".webm") -> MimeTypes.VIDEO_WEBM
            else -> null
        }
    }

    fun release() {
        progressPollingJob?.cancel()
        exoPlayer.removeListener(playerListener)
        exoPlayer.release()
        castPlayer?.release()
    }
}
