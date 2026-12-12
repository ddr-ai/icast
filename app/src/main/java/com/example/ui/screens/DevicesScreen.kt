package com.example.ui.screens

import android.content.Intent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Airplay
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DevicesOther
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.view.ContextThemeWrapper
import androidx.compose.ui.viewinterop.AndroidView
import androidx.mediarouter.app.MediaRouteButton
import com.example.R
import com.example.data.model.CastDevice
import com.example.data.model.CastProtocol
import com.example.data.model.NetworkDiagnostics
import com.example.ui.components.GoogleTvSideloadCard
import com.example.ui.theme.BroadcastAmber
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.SignalEmerald
import com.google.android.gms.cast.framework.CastButtonFactory

@Composable
fun DevicesScreen(
    devices: List<CastDevice>,
    selectedDevice: CastDevice?,
    isScanning: Boolean,
    diagnostics: NetworkDiagnostics,
    onScanNetwork: () -> Unit,
    onSelectDevice: (CastDevice) -> Unit,
    onDisconnectDevice: () -> Unit,
    onAddManualDevice: (host: String, port: Int, name: String, protocol: CastProtocol) -> Unit,
    onOpenTvReceiverMode: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var selectedFilter by remember { mutableStateOf<CastProtocol?>(null) }
    var showManualDialog by remember { mutableStateOf(false) }

    val filteredDevices = remember(devices, selectedFilter) {
        if (selectedFilter == null) devices
        else devices.filter { it.protocol == selectedFilter }
    }

    val receiverUrl = "http://${diagnostics.localIpAddress}:${diagnostics.serverPort}/receiver"

    val pulseTransition = rememberInfiniteTransition(label = "radar_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "pulse_alpha"
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Header Row
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(
                        text = "Cast & LAN Receivers",
                        style = MaterialTheme.typography.headlineMedium
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (isScanning) BroadcastAmber else SignalEmerald)
                                .alpha(if (isScanning) pulseAlpha else 1f)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (isScanning) {
                                "Discovering Chromecast, UPnP/DLNA & mDNS…"
                            } else {
                                "${devices.size} endpoints ready • ${diagnostics.ssdpResponsesCount} SSDP packets"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (diagnostics.castSdkAvailable) {
                        AndroidView(
                            factory = { ctx ->
                                val themed = ContextThemeWrapper(ctx, android.R.style.Theme_DeviceDefault)
                                MediaRouteButton(themed).apply {
                                    contentDescription = "Google Cast route picker"
                                    runCatching { CastButtonFactory.setUpMediaRouteButton(themed, this) }
                                }
                            },
                            modifier = Modifier
                                .size(42.dp)
                                .testTag("google_cast_route_button")
                        )
                    }
                    OutlinedButton(
                        onClick = { showManualDialog = true },
                        modifier = Modifier.testTag("manual_device_button")
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("IP")
                    }
                    FilledTonalButton(
                        onClick = onScanNetwork,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = ElectricCyan,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        modifier = Modifier.testTag("scan_devices_button")
                    ) {
                        Icon(
                            if (isScanning) Icons.Rounded.Radar else Icons.Rounded.Refresh,
                            contentDescription = "Scan network",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (isScanning) "Scanning" else "Scan")
                    }
                }
            }
        }

        // Smart TV Web Receiver Card
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainer,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, ElectricCyan.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
            ) {
                Box(
                    modifier = Modifier.background(
                        Brush.linearGradient(
                            colors = listOf(
                                ElectricCyan.copy(alpha = 0.14f),
                                BroadcastAmber.copy(alpha = 0.06f)
                            )
                        )
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.Tv, contentDescription = null, tint = ElectricCyan)
                                Spacer(Modifier.width(8.dp))
                                Text("Smart TV Web Receiver", style = MaterialTheme.typography.titleMedium)
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = SignalEmerald.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = "${diagnostics.connectedWebReceivers} TV Online",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = SignalEmerald,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Text(
                            text = "Open this URL on any Smart TV, Fire TV, Apple TV, or streaming stick browser to cast wirelessly over Wi-Fi:",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.background,
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = receiverUrl,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ElectricCyan,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                IconButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(receiverUrl))
                                        onShowMessage("Receiver URL copied")
                                    }
                                ) {
                                    Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy receiver URL", modifier = Modifier.size(18.dp))
                                }
                                IconButton(
                                    onClick = {
                                        val share = Intent(Intent.ACTION_SEND).apply {
                                            type = "text/plain"
                                            putExtra(Intent.EXTRA_TEXT, receiverUrl)
                                        }
                                        context.startActivity(Intent.createChooser(share, "Share BeamCast Web Receiver"))
                                    }
                                ) {
                                    Icon(Icons.Rounded.Share, contentDescription = "Share receiver URL", modifier = Modifier.size(18.dp))
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = onOpenTvReceiverMode,
                                modifier = Modifier.testTag("switch_to_tv_mode_button")
                            ) {
                                Text("Launch On-Device TV Mode")
                            }
                        }
                    }
                }
            }
        }

        // Install on Chromecast with Google TV (Direct Sideload)
        item {
            GoogleTvSideloadCard(
                diagnostics = diagnostics,
                onShowMessage = onShowMessage
            )
        }

        // Protocol Filter Chips
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedFilter == null,
                    onClick = { selectedFilter = null },
                    label = { Text("All (${devices.size})") }
                )
                CastProtocol.entries.forEach { proto ->
                    val count = devices.count { it.protocol == proto }
                    if (count > 0 || proto == CastProtocol.CHROMECAST || proto == CastProtocol.UPNP_DLNA) {
                        FilterChip(
                            selected = selectedFilter == proto,
                            onClick = { selectedFilter = if (selectedFilter == proto) null else proto },
                            label = { Text("${proto.label} ($count)") }
                        )
                    }
                }
            }
        }

        if (filteredDevices.isEmpty()) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_cast_empty_state),
                        contentDescription = "No cast devices found",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth(0.85f)
                            .height(180.dp)
                            .clip(RoundedCornerShape(20.dp))
                    )
                    Text("No devices match this protocol yet", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Ensure your Chromecast, Smart TV (UPnP/DLNA), or AirPlay screen is on the same Wi-Fi network.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(filteredDevices, key = { it.id }) { device ->
                val isSelected = selectedDevice?.id == device.id
                DeviceCard(
                    device = device,
                    isSelected = isSelected,
                    onClick = {
                        if (isSelected) onDisconnectDevice() else onSelectDevice(device)
                    }
                )
            }
        }
    }

    if (showManualDialog) {
        ManualEndpointDialog(
            onDismiss = { showManualDialog = false },
            onAdd = { host, port, name, proto ->
                onAddManualDevice(host, port, name, proto)
                showManualDialog = false
            }
        )
    }
}

@Composable
private fun DeviceCard(
    device: CastDevice,
    isSelected: Boolean,
    onClick: () -> Unit
) {
    val accent = when (device.protocol) {
        CastProtocol.CHROMECAST -> ElectricCyan
        CastProtocol.UPNP_DLNA, CastProtocol.DIAL -> BroadcastAmber
        CastProtocol.LOCAL_RECEIVER, CastProtocol.ON_DEVICE_TV -> SignalEmerald
        CastProtocol.AIRPLAY -> ElectricCyan
    }

    val icon = when (device.protocol) {
        CastProtocol.CHROMECAST -> if (isSelected) Icons.Rounded.CastConnected else Icons.Rounded.Cast
        CastProtocol.UPNP_DLNA, CastProtocol.DIAL, CastProtocol.ON_DEVICE_TV -> Icons.Rounded.Tv
        CastProtocol.AIRPLAY -> Icons.Rounded.Airplay
        CastProtocol.LOCAL_RECEIVER -> Icons.Rounded.DevicesOther
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isSelected) accent.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = if (isSelected) 1.5.dp else 1.dp,
                color = if (isSelected) accent else MaterialTheme.colorScheme.outline,
                shape = RoundedCornerShape(18.dp)
            )
            .clickable(onClick = onClick)
            .testTag("device_card_${device.id}")
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(accent.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = device.protocol.label, tint = accent, modifier = Modifier.size(26.dp))
            }

            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = device.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = buildString {
                        append(device.protocol.label)
                        if (device.manufacturer.isNotBlank()) append(" • ${device.manufacturer}")
                        if (device.modelName.isNotBlank()) append(" • ${device.modelName}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${device.host}:${device.port}",
                    style = MaterialTheme.typography.labelSmall,
                    color = accent
                )
            }

            if (isSelected) {
                Icon(
                    Icons.Rounded.CheckCircle,
                    contentDescription = "Connected",
                    tint = SignalEmerald,
                    modifier = Modifier.size(24.dp)
                )
            } else {
                Text(
                    text = "Connect",
                    style = MaterialTheme.typography.labelLarge,
                    color = accent
                )
            }
        }
    }
}

@Composable
private fun ManualEndpointDialog(
    onDismiss: () -> Unit,
    onAdd: (host: String, port: Int, name: String, protocol: CastProtocol) -> Unit
) {
    var host by remember { mutableStateOf("") }
    var portStr by remember { mutableStateOf("8080") }
    var name by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf(CastProtocol.LOCAL_RECEIVER) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add LAN Receiver Manually") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = host,
                    onValueChange = { host = it },
                    label = { Text("Host / IPv4 Address (e.g. 192.168.1.42)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = portStr,
                    onValueChange = { portStr = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Port") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Friendly Name (Optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = protocol == CastProtocol.LOCAL_RECEIVER,
                        onClick = {
                            protocol = CastProtocol.LOCAL_RECEIVER
                            if (portStr == "8009") portStr = "8080"
                        },
                        label = { Text("BeamCast (:8080)") }
                    )
                    FilterChip(
                        selected = protocol == CastProtocol.CHROMECAST,
                        onClick = {
                            protocol = CastProtocol.CHROMECAST
                            if (portStr == "8080") portStr = "8009"
                        },
                        label = { Text("Chromecast / Google TV (:8009)") }
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val port = portStr.toIntOrNull() ?: 8080
                    if (host.isNotBlank()) onAdd(host, port, name, protocol)
                }
            ) {
                Text("Add Receiver")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
