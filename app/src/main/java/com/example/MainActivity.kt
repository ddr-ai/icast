package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.model.AppMode
import com.example.ui.MainViewModel
import com.example.ui.components.CastStatusMiniBar
import com.example.ui.components.RemoteControlSheet
import com.example.ui.navigation.BrowserRoute
import com.example.ui.navigation.DevicesRoute
import com.example.ui.navigation.ReceiverRoute
import com.example.ui.navigation.SettingsRoute
import com.example.ui.screens.BrowserScreen
import com.example.ui.screens.DevicesScreen
import com.example.ui.screens.ReceiverScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.BeamCastTheme

private data class NavDestinationItem<T : Any>(
    val route: T,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val tag: String
)

class MainActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val windowSizeClass = calculateWindowSizeClass(this)
            val mainViewModel: MainViewModel = viewModel()
            BeamCastApp(
                viewModel = mainViewModel,
                widthSizeClass = windowSizeClass.widthSizeClass
            )
        }
    }
}

@Composable
fun BeamCastApp(
    viewModel: MainViewModel,
    widthSizeClass: WindowWidthSizeClass
) {
    val config by viewModel.config.collectAsStateWithLifecycle()
    val appMode by viewModel.appMode.collectAsStateWithLifecycle()
    val browserUrl by viewModel.browserUrl.collectAsStateWithLifecycle()
    val bookmarks by viewModel.bookmarks.collectAsStateWithLifecycle()
    val castHistory by viewModel.castHistory.collectAsStateWithLifecycle()
    val detectedStreams by viewModel.detectedStreams.collectAsStateWithLifecycle()
    val discoveredDevices by viewModel.discoveredDevices.collectAsStateWithLifecycle()
    val selectedDevice by viewModel.selectedDevice.collectAsStateWithLifecycle()
    val isScanning by viewModel.isScanning.collectAsStateWithLifecycle()
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val subtitleCues by viewModel.subtitleCues.collectAsStateWithLifecycle()
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    val releaseState by viewModel.releaseState.collectAsStateWithLifecycle()
    val workflowRuns by viewModel.workflowRuns.collectAsStateWithLifecycle()
    val altStoreJson by viewModel.altStoreJson.collectAsStateWithLifecycle()
    val toastMessage by viewModel.toastMessage.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    var showRemoteSheet by remember { mutableStateOf(false) }

    LaunchedEffect(toastMessage) {
        val msg = toastMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearMessage()
    }

    BeamCastTheme(darkTheme = config.darkTheme) {
        if (appMode == AppMode.RECEIVER) {
            ReceiverScreen(
                player = viewModel.playbackController.exoPlayer,
                playbackState = playbackState,
                subtitleCues = subtitleCues,
                config = config,
                diagnostics = diagnostics,
                onPlayStream = { stream -> viewModel.castStream(stream) },
                onTogglePlayPause = viewModel::togglePlayPause,
                onStop = viewModel::stopPlayback,
                onSeekTo = viewModel::seekTo,
                onSelectQuality = viewModel::selectQuality,
                onSelectSubtitle = viewModel::selectSubtitle,
                onExitReceiverMode = { viewModel.setAppMode(AppMode.SENDER) }
            )
        } else {
            val navController = rememberNavController()
            val navBackStackEntry by navController.currentBackStackEntryAsState()
            val currentDestination = navBackStackEntry?.destination
            val useRail = widthSizeClass != WindowWidthSizeClass.Compact

            val destinations = listOf(
                NavDestinationItem(BrowserRoute, "Browser", Icons.Rounded.Language, Icons.Outlined.Language, "nav_browser"),
                NavDestinationItem(DevicesRoute, "Devices", Icons.Rounded.Devices, Icons.Outlined.Devices, "nav_devices"),
                NavDestinationItem(ReceiverRoute, "TV Mode", Icons.Rounded.Tv, Icons.Outlined.Tv, "nav_receiver"),
                NavDestinationItem(SettingsRoute, "Settings", Icons.Rounded.Settings, Icons.Outlined.Settings, "nav_settings")
            )

            fun navigateTo(route: Any) {
                if (route == ReceiverRoute) {
                    viewModel.setAppMode(AppMode.RECEIVER)
                    return
                }
                navController.navigate(route) {
                    popUpTo(navController.graph.findStartDestination().id) {
                        saveState = true
                    }
                    launchSingleTop = true
                    restoreState = true
                }
            }

            Scaffold(
                modifier = Modifier.fillMaxSize(),
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = {
                    if (!useRail) {
                        Column {
                            CastStatusMiniBar(
                                playbackState = playbackState,
                                onTogglePlayPause = viewModel::togglePlayPause,
                                onOpenRemote = { showRemoteSheet = true }
                            )
                            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                                destinations.forEach { item ->
                                    val selected = currentDestination?.hasRoute(item.route::class) == true
                                    NavigationBarItem(
                                        selected = selected,
                                        onClick = { navigateTo(item.route) },
                                        icon = {
                                            Icon(
                                                imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                                contentDescription = item.label
                                            )
                                        },
                                        label = { Text(item.label) },
                                        modifier = Modifier.testTag(item.tag)
                                    )
                                }
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail) {
                        NavigationRail(
                            modifier = Modifier.fillMaxHeight(),
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            destinations.forEach { item ->
                                val selected = currentDestination?.hasRoute(item.route::class) == true
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { navigateTo(item.route) },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                            contentDescription = item.label
                                        )
                                    },
                                    label = { Text(item.label) },
                                    modifier = Modifier.testTag(item.tag)
                                )
                            }
                        }
                    }

                    Column(modifier = Modifier.fillMaxSize()) {
                        if (useRail) {
                            CastStatusMiniBar(
                                playbackState = playbackState,
                                onTogglePlayPause = viewModel::togglePlayPause,
                                onOpenRemote = { showRemoteSheet = true }
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .weight(1f),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            NavHost(
                                navController = navController,
                                startDestination = BrowserRoute,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .widthIn(max = 1100.dp)
                            ) {
                                composable<BrowserRoute> {
                                    BrowserScreen(
                                        currentUrl = browserUrl,
                                        desktopUserAgent = config.desktopUserAgent,
                                        bookmarks = bookmarks,
                                        detectedStreams = detectedStreams,
                                        selectedDevice = selectedDevice,
                                        onNavigateUrl = viewModel::navigateBrowser,
                                        onStreamDetected = viewModel::recordDetectedStream,
                                        onClearStreams = viewModel::clearDetectedStreams,
                                        onCastStream = { stream -> viewModel.castStream(stream) },
                                        onCastLocalVideoUri = viewModel::castLocalMediaUri,
                                        onAttachLocalSubtitleUri = viewModel::attachLocalSubtitleUri,
                                        onAddBookmark = viewModel::addBookmark,
                                        onRemoveBookmark = viewModel::removeBookmark,
                                        onOpenDevicesTab = { navigateTo(DevicesRoute) }
                                    )
                                }

                                composable<DevicesRoute> {
                                    DevicesScreen(
                                        devices = discoveredDevices,
                                        selectedDevice = selectedDevice,
                                        isScanning = isScanning,
                                        diagnostics = diagnostics,
                                        onScanNetwork = viewModel::startDiscovery,
                                        onSelectDevice = viewModel::selectDevice,
                                        onDisconnectDevice = viewModel::disconnectDevice,
                                        onAddManualDevice = viewModel::addManualDevice,
                                        onOpenTvReceiverMode = { viewModel.setAppMode(AppMode.RECEIVER) },
                                        onShowMessage = viewModel::showMessage
                                    )
                                }

                                composable<ReceiverRoute> {
                                    ReceiverScreen(
                                        player = viewModel.playbackController.exoPlayer,
                                        playbackState = playbackState,
                                        subtitleCues = subtitleCues,
                                        config = config,
                                        diagnostics = diagnostics,
                                        onPlayStream = { stream -> viewModel.castStream(stream) },
                                        onTogglePlayPause = viewModel::togglePlayPause,
                                        onStop = viewModel::stopPlayback,
                                        onSeekTo = viewModel::seekTo,
                                        onSelectQuality = viewModel::selectQuality,
                                        onSelectSubtitle = viewModel::selectSubtitle,
                                        onExitReceiverMode = { viewModel.setAppMode(AppMode.SENDER) }
                                    )
                                }

                                composable<SettingsRoute> {
                                    SettingsScreen(
                                        config = config,
                                        diagnostics = diagnostics,
                                        releaseState = releaseState,
                                        workflowRuns = workflowRuns,
                                        altStoreJson = altStoreJson,
                                        castHistory = castHistory,
                                        onUpdateConfig = viewModel::updateDeveloperConfig,
                                        onCheckReleases = viewModel::checkGitHubReleases,
                                        onClearHistory = viewModel::clearHistory,
                                        onShowMessage = viewModel::showMessage
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showRemoteSheet) {
            RemoteControlSheet(
                playbackState = playbackState,
                onDismiss = { showRemoteSheet = false },
                onTogglePlayPause = viewModel::togglePlayPause,
                onStop = viewModel::stopPlayback,
                onSeekTo = viewModel::seekTo,
                onVolumeChange = viewModel::setVolume,
                onSpeedChange = viewModel::setPlaybackSpeed,
                onSelectQuality = viewModel::selectQuality,
                onSelectSubtitle = viewModel::selectSubtitle,
                onAttachSubtitleUri = viewModel::attachLocalSubtitleUri,
                onAttachSubtitleUrl = { url -> viewModel.applySubtitleUrl(url, "External URL") },
                onDisconnect = viewModel::disconnectDevice
            )
        }
    }
}
