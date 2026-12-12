package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.local.CastHistoryEntity
import com.example.data.model.DeveloperConfig
import com.example.data.model.GitHubActionsRunInfo
import com.example.data.model.NetworkDiagnostics
import com.example.network.NetworkUtils
import com.example.ui.ReleaseUiState
import com.example.ui.theme.BroadcastAmber
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.SignalEmerald

@Composable
fun SettingsScreen(
    config: DeveloperConfig,
    diagnostics: NetworkDiagnostics,
    releaseState: ReleaseUiState,
    workflowRuns: List<GitHubActionsRunInfo>,
    altStoreJson: String,
    castHistory: List<CastHistoryEntity>,
    onUpdateConfig: ((DeveloperConfig) -> DeveloperConfig) -> Unit,
    onCheckReleases: () -> Unit,
    onClearHistory: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current

    var receiverNameInput by remember(config.receiverName) { mutableStateOf(config.receiverName) }
    var portInput by remember(config.receiverPort) { mutableStateOf(config.receiverPort.toString()) }
    var repoInput by remember(config.githubOwnerRepo) { mutableStateOf(config.githubOwnerRepo) }
    var altBundleInput by remember(config.altStoreBundleId) { mutableStateOf(config.altStoreBundleId) }
    var showAltJson by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Text("Developer & Receiver Settings", style = MaterialTheme.typography.headlineMedium)
            Text(
                text = "App v${BuildConfig.VERSION_NAME} • Configure LAN streaming, ABR caps, GitHub Releases & iOS IPA signer feeds",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        // Receiver & Streaming Engine Settings
        item {
            SettingsCard(
                title = "Receiver & Streaming Engine",
                icon = Icons.Rounded.Settings
            ) {
                OutlinedTextField(
                    value = receiverNameInput,
                    onValueChange = { receiverNameInput = it },
                    label = { Text("Receiver Broadcast Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = portInput,
                        onValueChange = { portInput = it.filter { ch -> ch.isDigit() } },
                        label = { Text("HTTP / WS Port") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val parsedPort = portInput.toIntOrNull()?.coerceIn(1024, 65535) ?: 8080
                            onUpdateConfig {
                                it.copy(
                                    receiverName = receiverNameInput.ifBlank { "BeamCast TV" },
                                    receiverPort = parsedPort
                                )
                            }
                            onShowMessage("Receiver settings applied")
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan),
                        modifier = Modifier.testTag("apply_receiver_settings_button")
                    ) {
                        Text("Apply", color = MaterialTheme.colorScheme.onPrimary)
                    }
                }

                SettingToggleRow(
                    title = "CORS Media Relay Proxy",
                    subtitle = "Relay cross-origin HLS/MP4 streams with Access-Control-Allow-Origin headers",
                    checked = config.enableCorsProxy,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(enableCorsProxy = v) } }
                )
                SettingToggleRow(
                    title = "Advertise mDNS Receiver (_beamcast._tcp.)",
                    subtitle = "Make this device auto-discoverable on Wi-Fi",
                    checked = config.advertiseMdns,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(advertiseMdns = v) } }
                )
                SettingToggleRow(
                    title = "UPnP / DLNA SSDP Discovery",
                    subtitle = "Send 239.255.255.250:1900 multicast scans for Smart TVs",
                    checked = config.enableSsdpDiscovery,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(enableSsdpDiscovery = v) } }
                )
                SettingToggleRow(
                    title = "Desktop Browser User-Agent",
                    subtitle = "Request desktop video players on streaming sites",
                    checked = config.desktopUserAgent,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(desktopUserAgent = v) } }
                )
                SettingToggleRow(
                    title = "Cinema Dark Theme",
                    subtitle = "Obsidian dark palette for TV & night viewing",
                    checked = config.darkTheme,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(darkTheme = v) } }
                )

                Text("Max ABR Bitrate Cap", style = MaterialTheme.typography.labelLarge)
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        0 to "Unlimited",
                        8000 to "8 Mbps",
                        4000 to "4 Mbps",
                        1500 to "1.5 Mbps"
                    ).forEach { (kbps, label) ->
                        FilterChip(
                            selected = config.maxBitrateKbps == kbps,
                            onClick = { onUpdateConfig { it.copy(maxBitrateKbps = kbps) } },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        // GitHub Releases Checker
        item {
            SettingsCard(
                title = "GitHub Releases & Updates",
                icon = Icons.Rounded.SystemUpdate
            ) {
                OutlinedTextField(
                    value = repoInput,
                    onValueChange = { repoInput = it },
                    label = { Text("GitHub Repository (owner/repo)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("github_repo_input")
                )

                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("video-dev/hls.js", "androidx/media").forEach { preset ->
                        AssistChip(
                            onClick = {
                                repoInput = preset
                                onUpdateConfig { it.copy(githubOwnerRepo = preset) }
                            },
                            label = { Text(preset) }
                        )
                    }
                }

                Button(
                    onClick = {
                        onUpdateConfig { it.copy(githubOwnerRepo = repoInput.trim()) }
                        onCheckReleases()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("check_github_releases_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan)
                ) {
                    Icon(Icons.Rounded.NewReleases, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(8.dp))
                    Text("Check GitHub Releases", color = MaterialTheme.colorScheme.onPrimary)
                }

                when (releaseState) {
                    ReleaseUiState.Idle -> {
                        Text(
                            text = "Tap Check GitHub Releases to fetch live release tags, notes, and APK/IPA assets from GitHub.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    ReleaseUiState.Loading -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(22.dp), color = ElectricCyan)
                            Spacer(Modifier.width(10.dp))
                            Text("Querying api.github.com…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    is ReleaseUiState.Error -> {
                        Text(
                            text = releaseState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    is ReleaseUiState.Success -> {
                        val rel = releaseState.release
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.background,
                            border = BorderStroke(1.dp, SignalEmerald.copy(alpha = 0.4f))
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(rel.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                    Surface(
                                        color = SignalEmerald.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = rel.tagName,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = SignalEmerald,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                                if (rel.publishedAt.isNotBlank()) {
                                    Text(
                                        text = "Published ${rel.publishedAt.take(10)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = rel.notes.take(280),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                if (rel.assets.isNotEmpty()) {
                                    Text("Release Assets (${rel.assets.size})", style = MaterialTheme.typography.labelLarge)
                                    rel.assets.take(4).forEach { asset ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = asset.name,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = NetworkUtils.formatBytes(asset.sizeBytes),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Row {
                                                IconButton(
                                                    onClick = {
                                                        clipboard.setText(AnnotatedString(asset.downloadUrl))
                                                        onShowMessage("Copied ${asset.name} link")
                                                    }
                                                ) {
                                                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy asset URL", modifier = Modifier.size(18.dp))
                                                }
                                                IconButton(
                                                    onClick = {
                                                        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(asset.downloadUrl))
                                                        context.startActivity(intent)
                                                    }
                                                ) {
                                                    Icon(Icons.Rounded.Download, contentDescription = "Download asset in browser", tint = ElectricCyan)
                                                }
                                            }
                                        }
                                    }
                                }

                                OutlinedButton(
                                    onClick = {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(rel.htmlUrl)))
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(Icons.Rounded.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text("Open Release in Browser")
                                }
                            }
                        }
                    }
                }

                if (workflowRuns.isNotEmpty()) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text("GitHub Actions IPA Builds", style = MaterialTheme.typography.labelLarge, color = ElectricCyan)
                    workflowRuns.take(3).forEach { run ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.background,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = run.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${run.headBranch} • ${run.conclusion}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (run.conclusion.equals("success", true)) SignalEmerald else BroadcastAmber
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(run.htmlUrl)))
                                    }
                                ) {
                                    Icon(Icons.Rounded.OpenInBrowser, contentDescription = "Open workflow run", tint = ElectricCyan)
                                }
                            }
                        }
                    }
                }
            }
        }

        // Universal iOS IPA Signer Repo Feed
        item {
            SettingsCard(
                title = "iOS IPA CI & Signer Repo Feed",
                icon = Icons.Rounded.Code
            ) {
                Text(
                    text = "Includes .github/workflows/build-ios-ipa.yml to build an unsigned .ipa on macos-latest for ESign, FlareStore, Feather, Scarlet, Sideloadly, TrollStore, or AltStore. Download the .ipa from GitHub Releases or import this live LAN source.json URL.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                OutlinedTextField(
                    value = altBundleInput,
                    onValueChange = { altBundleInput = it },
                    label = { Text("Companion iOS Bundle Identifier") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                val repoFeedUrl = "http://${diagnostics.localIpAddress}:${diagnostics.serverPort}/source.json"
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = repoFeedUrl,
                        style = MaterialTheme.typography.labelMedium,
                        color = BroadcastAmber,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    IconButton(
                        onClick = {
                            onUpdateConfig { it.copy(altStoreBundleId = altBundleInput.trim()) }
                            clipboard.setText(AnnotatedString(repoFeedUrl))
                            onShowMessage("Signer repo URL copied")
                        }
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy signer repo URL")
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showAltJson = !showAltJson }) {
                        Text(if (showAltJson) "Hide source.json" else "Preview source.json")
                    }
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(altStoreJson))
                            onShowMessage("Repo source.json copied")
                        }
                    ) {
                        Text("Copy JSON")
                    }
                }

                if (showAltJson) {
                    Surface(
                        color = MaterialTheme.colorScheme.background,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Text(
                            text = altStoreJson,
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }

        // Network Diagnostics
        item {
            SettingsCard(
                title = "Network & Protocol Diagnostics",
                icon = Icons.Rounded.Router
            ) {
                DiagnosticRow("LAN IPv4 Address", diagnostics.localIpAddress)
                DiagnosticRow("Receiver HTTP / WS", if (diagnostics.serverRunning) "Listening :${diagnostics.serverPort}" else "Stopped")
                DiagnosticRow("Paired Web TVs", "${diagnostics.connectedWebReceivers} active WebSocket(s)")
                DiagnosticRow("mDNS Service", if (diagnostics.mdnsRegistered) "_beamcast._tcp. registered" else "Inactive")
                DiagnosticRow("SSDP Multicast", "${diagnostics.ssdpResponsesCount} UPnP/DLNA responses")
                DiagnosticRow("Google Cast Framework", if (diagnostics.castSdkAvailable) "Available" else "Play Services Cast inactive")
            }
        }

        // Cast History
        if (castHistory.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Recent Cast History", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = onClearHistory) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Clear")
                    }
                }
            }
            items(castHistory, key = { it.id }) { entry ->
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(entry.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = "${entry.deviceName} (${entry.protocol})",
                            style = MaterialTheme.typography.labelSmall,
                            color = ElectricCyan
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = ElectricCyan, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            content()
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelMedium, color = ElectricCyan)
    }
}
