package com.example.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.BeamCastDatabase
import com.example.data.local.BookmarkEntity
import com.example.data.local.CastHistoryEntity
import com.example.data.local.MediaLibraryRepository
import com.example.data.local.SettingsRepository
import com.example.data.model.AppMode
import com.example.data.model.CastDevice
import com.example.data.model.CastProtocol
import com.example.data.model.DetectedStream
import com.example.data.model.DeveloperConfig
import com.example.data.model.GitHubActionsRunInfo
import com.example.data.model.GitHubReleaseInfo
import com.example.data.model.MediaStreamKind
import com.example.data.model.NetworkDiagnostics
import com.example.data.model.PlaybackState
import com.example.data.model.QualityOption
import com.example.data.model.SubtitleOption
import com.example.network.CastV2Client
import com.example.network.CastV2Status
import com.example.network.DeviceDiscoveryManager
import com.example.network.DlnaSoapClient
import com.example.network.GitHubReleaseRepository
import com.example.network.LocalReceiverServer
import com.example.network.NetworkUtils
import com.example.network.ReceiverCommand
import com.example.network.RemoteReceiverClient
import com.example.player.ReceiverPlaybackController
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.URLEncoder

sealed class ReleaseUiState {
    data object Idle : ReleaseUiState()
    data object Loading : ReleaseUiState()
    data class Success(val release: GitHubReleaseInfo) : ReleaseUiState()
    data class Error(val message: String) : ReleaseUiState()
}

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val db = BeamCastDatabase.getInstance(application)
    private val mediaRepo = MediaLibraryRepository(db.bookmarkDao(), db.castHistoryDao())
    private val settingsRepo = SettingsRepository(application)
    private val dlnaClient = DlnaSoapClient()
    private val gitHubRepo = GitHubReleaseRepository()

    val discoveryManager = DeviceDiscoveryManager(application, dlnaClient)
    val localServer = LocalReceiverServer(application, gitHubRepo)
    private val remoteWsClient = RemoteReceiverClient()
    private val castV2Client = CastV2Client()
    val playbackController = ReceiverPlaybackController(application)

    private val _appMode = MutableStateFlow(
        if (NetworkUtils.isTvDevice(application)) AppMode.RECEIVER else AppMode.SENDER
    )
    val appMode: StateFlow<AppMode> = _appMode.asStateFlow()

    val config: StateFlow<DeveloperConfig> = settingsRepo.configFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = DeveloperConfig()
    )

    val bookmarks: StateFlow<List<BookmarkEntity>> = mediaRepo.bookmarks.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val castHistory: StateFlow<List<CastHistoryEntity>> = mediaRepo.castHistory.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _browserUrl = MutableStateFlow("beamcast://home")
    val browserUrl: StateFlow<String> = _browserUrl.asStateFlow()

    private val _detectedStreams = MutableStateFlow<List<DetectedStream>>(emptyList())
    val detectedStreams: StateFlow<List<DetectedStream>> = _detectedStreams.asStateFlow()

    private val _selectedDevice = MutableStateFlow<CastDevice?>(null)
    val selectedDevice: StateFlow<CastDevice?> = _selectedDevice.asStateFlow()

    private val _remotePlaybackState = MutableStateFlow(PlaybackState())
    val playbackState: StateFlow<PlaybackState> = combine(
        _selectedDevice,
        playbackController.playbackState,
        playbackController.castSessionActive,
        castV2Client.status,
        _remotePlaybackState
    ) { device, localState, castSessionActive, castV2State, remoteState ->
        when (device?.protocol) {
            null, CastProtocol.ON_DEVICE_TV -> {
                localState.copy(
                    isConnected = device != null || localState.currentStreamUrl.isNotBlank(),
                    activeDevice = device
                )
            }
            CastProtocol.CHROMECAST -> {
                if (castSessionActive) {
                    localState.copy(isConnected = true, activeDevice = device)
                } else if (castV2State.connected || castV2State.isPlaying || castV2State.isBuffering || castV2State.mediaSessionId != null) {
                    remoteState.copy(
                        isConnected = true,
                        activeDevice = device,
                        isPlaying = castV2State.isPlaying,
                        isBuffering = castV2State.isBuffering,
                        positionMs = castV2State.positionMs,
                        durationMs = castV2State.durationMs,
                        volume = castV2State.volume,
                        statusText = castV2State.statusText
                    )
                } else {
                    remoteState.copy(activeDevice = device)
                }
            }
            else -> remoteState.copy(activeDevice = device)
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = PlaybackState()
    )

    val subtitleCues: StateFlow<List<String>> = playbackController.subtitleCues
    val isScanning: StateFlow<Boolean> = discoveryManager.isScanning

    val discoveredDevices: StateFlow<List<CastDevice>> = combine(
        discoveryManager.devices,
        localServer.isRunning,
        localServer.boundPort,
        config
    ) { networkDevices, serverUp, port, cfg ->
        val ip = NetworkUtils.getLocalIpv4Address()
        val builtInTargets = buildList {
            add(
                CastDevice(
                    id = "builtin:on_device_tv",
                    name = "${cfg.receiverName} (This Device)",
                    host = ip,
                    port = port,
                    protocol = CastProtocol.ON_DEVICE_TV,
                    modelName = "Media3 ExoPlayer ABR Receiver"
                )
            )
            if (serverUp) {
                add(
                    CastDevice(
                        id = "builtin:web_receiver",
                        name = "Smart TV Web Browser Receiver",
                        host = ip,
                        port = port,
                        protocol = CastProtocol.LOCAL_RECEIVER,
                        modelName = "Open http://$ip:$port/receiver on any TV",
                        webSocketUrl = "ws://$ip:$port/ws"
                    )
                )
            }
        }
        builtInTargets + networkDevices
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val diagnostics: StateFlow<NetworkDiagnostics> = combine<Any, NetworkDiagnostics>(
        localServer.isRunning,
        localServer.boundPort,
        localServer.connectedClients,
        discoveryManager.mdnsRegistered,
        discoveryManager.multicastLockHeld,
        discoveryManager.ssdpResponseCount,
        discoveryManager.castSdkAvailable
    ) { values ->
        NetworkDiagnostics(
            localIpAddress = NetworkUtils.getLocalIpv4Address(),
            serverRunning = values[0] as Boolean,
            serverPort = values[1] as Int,
            connectedWebReceivers = values[2] as Int,
            mdnsRegistered = values[3] as Boolean,
            multicastLockHeld = values[4] as Boolean,
            ssdpResponsesCount = values[5] as Int,
            castSdkAvailable = values[6] as Boolean
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = NetworkDiagnostics()
    )

    private val _releaseState = MutableStateFlow<ReleaseUiState>(ReleaseUiState.Idle)
    val releaseState: StateFlow<ReleaseUiState> = _releaseState.asStateFlow()

    private val _workflowRuns = MutableStateFlow<List<GitHubActionsRunInfo>>(emptyList())
    val workflowRuns: StateFlow<List<GitHubActionsRunInfo>> = _workflowRuns.asStateFlow()

    private val _altStoreJson = MutableStateFlow("")
    val altStoreJson: StateFlow<String> = _altStoreJson.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    private var dlnaPollingJob: Job? = null

    init {
        startNetworkServices()
        observeIncomingReceiverCommands()
        observeRemoteTelemetry()
        refreshAltStoreJson()
        startDiscovery()
    }

    private fun startNetworkServices() {
        viewModelScope.launch {
            config.collect { cfg ->
                val release = (_releaseState.value as? ReleaseUiState.Success)?.release
                localServer.updateMetadata(cfg, release)
                localServer.start(cfg.receiverPort)
                if (cfg.advertiseMdns) {
                    discoveryManager.registerLocalReceiverService(cfg.receiverName, localServer.boundPort.value)
                } else {
                    discoveryManager.unregisterLocalReceiverService()
                }
                _altStoreJson.value = gitHubRepo.buildAltStoreSourceJson(cfg, release)
            }
        }
    }

    private fun observeIncomingReceiverCommands() {
        viewModelScope.launch {
            localServer.incomingCommands.collect { cmd ->
                when (cmd) {
                    is ReceiverCommand.Load -> {
                        _appMode.value = AppMode.RECEIVER
                        playbackController.loadMedia(
                            url = cmd.url,
                            title = cmd.title,
                            subtitleUrl = cmd.subtitleUrl,
                            maxBitrateKbps = config.value.maxBitrateKbps
                        )
                    }
                    ReceiverCommand.Play -> playbackController.play()
                    ReceiverCommand.Pause -> playbackController.pause()
                    ReceiverCommand.Stop -> playbackController.stop()
                    is ReceiverCommand.Seek -> playbackController.seekTo(cmd.positionMs)
                    is ReceiverCommand.SetVolume -> playbackController.setVolume(cmd.volume)
                    is ReceiverCommand.SetSpeed -> playbackController.setPlaybackSpeed(cmd.speed)
                    is ReceiverCommand.SetSubtitle -> playbackController.attachSubtitle(cmd.url)
                }
            }
        }
    }

    private fun observeRemoteTelemetry() {
        viewModelScope.launch {
            localServer.remoteTelemetry.collect { telemetry ->
                if (_selectedDevice.value?.id == "builtin:web_receiver") {
                    _remotePlaybackState.update {
                        it.copy(
                            isPlaying = telemetry.isPlaying,
                            isBuffering = telemetry.isBuffering,
                            positionMs = telemetry.positionMs,
                            durationMs = telemetry.durationMs,
                            volume = telemetry.volume,
                            activeQualityLabel = telemetry.qualityLabel,
                            statusText = if (telemetry.isPlaying) "Casting" else "Paused"
                        )
                    }
                }
            }
        }
        viewModelScope.launch {
            remoteWsClient.telemetry.collect { telemetry ->
                if (_selectedDevice.value?.protocol == CastProtocol.LOCAL_RECEIVER &&
                    _selectedDevice.value?.id != "builtin:web_receiver"
                ) {
                    _remotePlaybackState.update {
                        it.copy(
                            isPlaying = telemetry.isPlaying,
                            isBuffering = telemetry.isBuffering,
                            positionMs = telemetry.positionMs,
                            durationMs = telemetry.durationMs,
                            volume = telemetry.volume,
                            activeQualityLabel = telemetry.qualityLabel,
                            statusText = if (telemetry.isPlaying) "Casting" else "Paused"
                        )
                    }
                }
            }
        }
    }

    fun setAppMode(mode: AppMode) {
        _appMode.value = mode
    }

    fun startDiscovery() {
        discoveryManager.startDiscovery(enableSsdp = config.value.enableSsdpDiscovery)
    }

    fun addManualDevice(host: String, port: Int, name: String, protocol: CastProtocol) {
        discoveryManager.addManualDevice(host, port, name, protocol)
        showMessage("Added ${name.ifBlank { host }}")
    }

    fun selectDevice(device: CastDevice) {
        dlnaPollingJob?.cancel()
        remoteWsClient.disconnect()
        castV2Client.disconnect()
        _selectedDevice.value = device

        when (device.protocol) {
            CastProtocol.LOCAL_RECEIVER -> {
                if (device.id != "builtin:web_receiver") {
                    device.webSocketUrl?.let { remoteWsClient.connect(it) }
                }
            }
            CastProtocol.CHROMECAST -> {
                val routeSelected = discoveryManager.selectCastRoute(device)
                if (!routeSelected && device.host.isNotBlank() && device.host != "cast-route") {
                    castV2Client.connect(device.host, device.port)
                } else if (device.host.isNotBlank() && device.host != "cast-route" && !playbackController.castSessionActive.value) {
                    castV2Client.connect(device.host, device.port)
                }
            }
            else -> {}
        }

        _remotePlaybackState.update {
            it.copy(
                isConnected = true,
                activeDevice = device,
                statusText = "Connected to ${device.name}"
            )
        }
        showMessage("Connected to ${device.name}")
    }

    fun disconnectDevice() {
        dlnaPollingJob?.cancel()
        remoteWsClient.disconnect()
        castV2Client.disconnect()
        discoveryManager.unselectCastRoute()
        _selectedDevice.value = null
        _remotePlaybackState.update { PlaybackState() }
        showMessage("Disconnected receiver")
    }

    fun navigateBrowser(rawInput: String) {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty() || trimmed == "beamcast://home") {
            _browserUrl.value = "beamcast://home"
            return
        }
        val normalized = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) {
            trimmed
        } else if (trimmed.contains(".") && !trimmed.contains(" ")) {
            "https://$trimmed"
        } else {
            "https://duckduckgo.com/?q=${URLEncoder.encode(trimmed, "UTF-8")}"
        }
        _browserUrl.value = normalized

        // Also inspect if direct stream URL was pasted into the omnibox
        NetworkUtils.classifyStreamUrl(normalized, pageUrl = normalized)?.let { stream ->
            recordDetectedStream(stream)
        }
    }

    fun recordDetectedStream(stream: DetectedStream) {
        _detectedStreams.update { existing ->
            if (existing.any { it.url == stream.url }) existing
            else (listOf(stream) + existing).take(40)
        }
    }

    fun clearDetectedStreams() {
        _detectedStreams.value = emptyList()
    }

    fun castStream(stream: DetectedStream, overrideDevice: CastDevice? = null) {
        val target = overrideDevice ?: _selectedDevice.value ?: discoveredDevices.value.firstOrNull()
        if (target == null) {
            showMessage("No receiver selected")
            return
        }
        if (overrideDevice != null && _selectedDevice.value?.id != overrideDevice.id) {
            selectDevice(overrideDevice)
        }

        val subtitle = stream.subtitleUrl ?: _detectedStreams.value.firstOrNull {
            it.kind == MediaStreamKind.SUBTITLE_VTT || it.kind == MediaStreamKind.SUBTITLE_SRT
        }?.url

        val castUrl = if (
            target.protocol == CastProtocol.LOCAL_RECEIVER &&
            config.value.enableCorsProxy &&
            !stream.url.startsWith("http://${NetworkUtils.getLocalIpv4Address()}")
        ) {
            val encoded = URLEncoder.encode(stream.url, "UTF-8")
            "http://${NetworkUtils.getLocalIpv4Address()}:${localServer.boundPort.value}/proxy?url=$encoded"
        } else {
            stream.url
        }

        viewModelScope.launch {
            mediaRepo.recordCast(stream.title, stream.url, target.name, target.protocol.label)
        }

        when (target.protocol) {
            CastProtocol.ON_DEVICE_TV -> {
                _appMode.value = AppMode.RECEIVER
                playbackController.loadMedia(
                    url = stream.url,
                    title = stream.title,
                    subtitleUrl = subtitle,
                    maxBitrateKbps = config.value.maxBitrateKbps
                )
                showMessage("Streaming to ${target.name}")
            }
            CastProtocol.CHROMECAST -> {
                val resolvedHostDevice = if (target.host == "cast-route" || target.host.isBlank()) {
                    discoveredDevices.value.firstOrNull {
                        it.protocol == CastProtocol.CHROMECAST &&
                            it.host.isNotBlank() &&
                            it.host != "cast-route" &&
                            it.name.equals(target.name, ignoreCase = true)
                    } ?: target
                } else {
                    target
                }

                if (playbackController.castSessionActive.value) {
                    playbackController.loadMedia(
                        url = stream.url,
                        title = stream.title,
                        subtitleUrl = subtitle,
                        maxBitrateKbps = config.value.maxBitrateKbps
                    )
                    showMessage("Casting to ${target.name}")
                } else if (resolvedHostDevice.host.isNotBlank() && resolvedHostDevice.host != "cast-route") {
                    _remotePlaybackState.update {
                        it.copy(
                            isConnected = true,
                            activeDevice = resolvedHostDevice,
                            currentStreamUrl = stream.url,
                            currentTitle = stream.title,
                            activeSubtitleUrl = subtitle,
                            isBuffering = true,
                            statusText = "Launching Cast Media Receiver…"
                        )
                    }
                    castV2Client.loadMedia(
                        host = resolvedHostDevice.host,
                        port = resolvedHostDevice.port,
                        url = stream.url,
                        title = stream.title,
                        subtitleUrl = subtitle
                    )
                    showMessage("Casting to ${resolvedHostDevice.name}")
                } else {
                    discoveryManager.selectCastRoute(target)
                    showMessage("Tap the Cast button in Devices to connect ${target.name}")
                }
            }
            CastProtocol.LOCAL_RECEIVER -> {
                _remotePlaybackState.update {
                    it.copy(
                        isConnected = true,
                        activeDevice = target,
                        currentStreamUrl = stream.url,
                        currentTitle = stream.title,
                        activeSubtitleUrl = subtitle,
                        activeSubtitleLabel = if (subtitle != null) "WebVTT" else "Off",
                        isPlaying = true,
                        statusText = "Casting via LAN WebSocket"
                    )
                }
                if (target.id == "builtin:web_receiver") {
                    localServer.sendLoadToWebReceivers(castUrl, stream.title, subtitle)
                } else {
                    remoteWsClient.sendLoad(castUrl, stream.title, subtitle)
                }
                showMessage("Sent to ${target.name}")
            }
            CastProtocol.UPNP_DLNA, CastProtocol.DIAL -> {
                val avControl = target.avTransportControlUrl
                if (avControl != null) {
                    viewModelScope.launch {
                        _remotePlaybackState.update {
                            it.copy(
                                isConnected = true,
                                activeDevice = target,
                                currentStreamUrl = stream.url,
                                currentTitle = stream.title,
                                isBuffering = true,
                                statusText = "Negotiating DLNA AVTransport…"
                            )
                        }
                        val setOk = dlnaClient.setAvTransportUri(avControl, stream.url, stream.title, subtitle)
                        val playOk = if (setOk) dlnaClient.play(avControl) else false
                        _remotePlaybackState.update {
                            it.copy(
                                isBuffering = false,
                                isPlaying = playOk,
                                statusText = if (playOk) "Casting via DLNA" else "DLNA device rejected URI"
                            )
                        }
                        if (playOk) startDlnaPolling(avControl)
                    }
                } else {
                    showMessage("Device ${target.name} does not expose DLNA AVTransport")
                }
            }
            CastProtocol.AIRPLAY -> {
                // AirPlay devices discovered on LAN: offer local Web Receiver URL or relay info
                _remotePlaybackState.update {
                    it.copy(
                        isConnected = true,
                        activeDevice = target,
                        currentStreamUrl = stream.url,
                        currentTitle = stream.title,
                        statusText = "AirPlay target paired (${target.host})"
                    )
                }
                localServer.sendLoadToWebReceivers(castUrl, stream.title, subtitle)
                showMessage("Stream queued for ${target.name} / Web Receiver")
            }
        }
    }

    fun castLocalMediaUri(uri: Uri) {
        val (name, httpUrl) = localServer.registerLocalUri(uri)
        val stream = DetectedStream(
            id = uri.toString().hashCode().toString(),
            url = httpUrl,
            title = name,
            kind = MediaStreamKind.LOCAL_FILE,
            mimeType = "video/mp4",
            qualityHint = "Local LAN Relay"
        )
        recordDetectedStream(stream)
        castStream(stream)
    }

    fun attachLocalSubtitleUri(uri: Uri) {
        val (name, httpUrl) = localServer.registerLocalUri(uri)
        val subStream = DetectedStream(
            id = uri.toString().hashCode().toString(),
            url = httpUrl,
            title = name,
            kind = if (name.endsWith(".srt", true)) MediaStreamKind.SUBTITLE_SRT else MediaStreamKind.SUBTITLE_VTT,
            mimeType = "text/vtt",
            qualityHint = "Local Subtitle"
        )
        recordDetectedStream(subStream)
        applySubtitleUrl(httpUrl, name)
    }

    fun applySubtitleUrl(url: String?, label: String = "External") {
        val device = _selectedDevice.value
        when (device?.protocol) {
            null, CastProtocol.ON_DEVICE_TV, CastProtocol.CHROMECAST -> {
                playbackController.attachSubtitle(url)
            }
            CastProtocol.LOCAL_RECEIVER -> {
                if (device.id == "builtin:web_receiver") {
                    localServer.sendControlToWebReceivers("SET_SUBTITLE", url ?: "")
                } else {
                    remoteWsClient.sendControl("SET_SUBTITLE", url ?: "")
                }
                _remotePlaybackState.update {
                    it.copy(
                        activeSubtitleUrl = url,
                        activeSubtitleLabel = if (url != null) label else "Off"
                    )
                }
            }
            else -> showMessage("External subtitle sideload saved for next cast")
        }
    }

    fun togglePlayPause() {
        val current = playbackState.value
        val device = _selectedDevice.value
        when (device?.protocol) {
            null, CastProtocol.ON_DEVICE_TV -> {
                if (current.isPlaying) playbackController.pause() else playbackController.play()
            }
            CastProtocol.CHROMECAST -> {
                if (playbackController.castSessionActive.value) {
                    if (current.isPlaying) playbackController.pause() else playbackController.play()
                } else {
                    if (current.isPlaying) castV2Client.pause() else castV2Client.play()
                }
            }
            CastProtocol.LOCAL_RECEIVER -> {
                val cmd = if (current.isPlaying) "PAUSE" else "PLAY"
                if (device.id == "builtin:web_receiver") localServer.sendControlToWebReceivers(cmd)
                else remoteWsClient.sendControl(cmd)
                _remotePlaybackState.update { it.copy(isPlaying = !current.isPlaying) }
            }
            CastProtocol.UPNP_DLNA -> {
                val ctrl = device.avTransportControlUrl ?: return
                viewModelScope.launch {
                    val ok = if (current.isPlaying) dlnaClient.pause(ctrl) else dlnaClient.play(ctrl)
                    if (ok) _remotePlaybackState.update { it.copy(isPlaying = !current.isPlaying) }
                }
            }
            else -> {}
        }
    }

    fun stopPlayback() {
        val device = _selectedDevice.value
        when (device?.protocol) {
            null, CastProtocol.ON_DEVICE_TV -> playbackController.stop()
            CastProtocol.CHROMECAST -> {
                if (playbackController.castSessionActive.value) playbackController.stop()
                else castV2Client.stop()
                _remotePlaybackState.update { it.copy(isPlaying = false, positionMs = 0L, statusText = "Stopped") }
            }
            CastProtocol.LOCAL_RECEIVER -> {
                if (device.id == "builtin:web_receiver") localServer.sendControlToWebReceivers("STOP")
                else remoteWsClient.sendControl("STOP")
                _remotePlaybackState.update { it.copy(isPlaying = false, positionMs = 0L, statusText = "Stopped") }
            }
            CastProtocol.UPNP_DLNA -> {
                val ctrl = device.avTransportControlUrl ?: return
                dlnaPollingJob?.cancel()
                viewModelScope.launch {
                    dlnaClient.stop(ctrl)
                    _remotePlaybackState.update { it.copy(isPlaying = false, positionMs = 0L, statusText = "Stopped") }
                }
            }
            else -> {}
        }
    }

    fun seekTo(positionMs: Long) {
        val clamped = positionMs.coerceAtLeast(0L)
        val device = _selectedDevice.value
        when (device?.protocol) {
            null, CastProtocol.ON_DEVICE_TV -> playbackController.seekTo(clamped)
            CastProtocol.CHROMECAST -> {
                if (playbackController.castSessionActive.value) playbackController.seekTo(clamped)
                else castV2Client.seek(clamped)
                _remotePlaybackState.update { it.copy(positionMs = clamped) }
            }
            CastProtocol.LOCAL_RECEIVER -> {
                if (device.id == "builtin:web_receiver") localServer.sendControlToWebReceivers("SEEK", clamped)
                else remoteWsClient.sendControl("SEEK", clamped)
                _remotePlaybackState.update { it.copy(positionMs = clamped) }
            }
            CastProtocol.UPNP_DLNA -> {
                val ctrl = device.avTransportControlUrl ?: return
                viewModelScope.launch {
                    dlnaClient.seek(ctrl, clamped)
                    _remotePlaybackState.update { it.copy(positionMs = clamped) }
                }
            }
            else -> {}
        }
    }

    fun setVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        val device = _selectedDevice.value
        when (device?.protocol) {
            null, CastProtocol.ON_DEVICE_TV -> playbackController.setVolume(clamped)
            CastProtocol.CHROMECAST -> {
                if (playbackController.castSessionActive.value) playbackController.setVolume(clamped)
                else castV2Client.setVolume(clamped)
                _remotePlaybackState.update { it.copy(volume = clamped, isMuted = clamped == 0f) }
            }
            CastProtocol.LOCAL_RECEIVER -> {
                if (device.id == "builtin:web_receiver") localServer.sendControlToWebReceivers("SET_VOLUME", clamped)
                else remoteWsClient.sendControl("SET_VOLUME", clamped)
                _remotePlaybackState.update { it.copy(volume = clamped, isMuted = clamped == 0f) }
            }
            CastProtocol.UPNP_DLNA -> {
                val ctrl = device.renderingControlUrl ?: return
                viewModelScope.launch {
                    dlnaClient.setVolume(ctrl, (clamped * 100).toInt())
                    _remotePlaybackState.update { it.copy(volume = clamped, isMuted = clamped == 0f) }
                }
            }
            else -> {}
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        val device = _selectedDevice.value
        when (device?.protocol) {
            null, CastProtocol.ON_DEVICE_TV, CastProtocol.CHROMECAST -> playbackController.setPlaybackSpeed(speed)
            CastProtocol.LOCAL_RECEIVER -> {
                if (device.id == "builtin:web_receiver") localServer.sendControlToWebReceivers("SET_SPEED", speed)
                else remoteWsClient.sendControl("SET_SPEED", speed)
                _remotePlaybackState.update { it.copy(playbackSpeed = speed) }
            }
            else -> {}
        }
    }

    fun selectQuality(option: QualityOption) {
        playbackController.selectQuality(option)
    }

    fun selectSubtitle(option: SubtitleOption) {
        playbackController.selectSubtitle(option)
    }

    fun addBookmark(title: String, url: String) {
        viewModelScope.launch {
            val cat = NetworkUtils.classifyStreamUrl(url)?.kind?.badge ?: "Web"
            mediaRepo.addBookmark(title.ifBlank { url }, url, cat)
            showMessage("Bookmark saved")
        }
    }

    fun removeBookmark(id: Int) {
        viewModelScope.launch { mediaRepo.removeBookmark(id) }
    }

    fun clearHistory() {
        viewModelScope.launch { mediaRepo.clearHistory() }
    }

    fun updateDeveloperConfig(transform: (DeveloperConfig) -> DeveloperConfig) {
        viewModelScope.launch {
            settingsRepo.updateConfig(transform)
        }
    }

    fun checkGitHubReleases() {
        val repo = config.value.githubOwnerRepo
        _releaseState.value = ReleaseUiState.Loading
        viewModelScope.launch {
            gitHubRepo.fetchWorkflowRuns(repo)
                .onSuccess { runs -> _workflowRuns.value = runs }
            gitHubRepo.fetchLatestRelease(repo)
                .onSuccess { release ->
                    _releaseState.value = ReleaseUiState.Success(release)
                    localServer.updateMetadata(config.value, release)
                    _altStoreJson.value = gitHubRepo.buildAltStoreSourceJson(config.value, release)
                }
                .onFailure { err ->
                    _releaseState.value = ReleaseUiState.Error(
                        err.localizedMessage ?: "Failed to fetch GitHub releases"
                    )
                }
        }
    }

    private fun refreshAltStoreJson() {
        _altStoreJson.value = gitHubRepo.buildAltStoreSourceJson(config.value, null)
    }

    private fun startDlnaPolling(controlUrl: String) {
        dlnaPollingJob?.cancel()
        dlnaPollingJob = viewModelScope.launch {
            while (isActive) {
                delay(1500)
                val info = dlnaClient.getPositionInfo(controlUrl)
                if (info != null) {
                    _remotePlaybackState.update {
                        it.copy(
                            positionMs = info.positionMs,
                            durationMs = info.durationMs
                        )
                    }
                }
            }
        }
    }

    fun showMessage(msg: String) {
        _toastMessage.value = msg
    }

    fun clearMessage() {
        _toastMessage.value = null
    }

    override fun onCleared() {
        super.onCleared()
        dlnaPollingJob?.cancel()
        remoteWsClient.disconnect()
        castV2Client.disconnect()
        discoveryManager.release()
        localServer.stop()
        playbackController.release()
    }
}
