package com.example.network

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import androidx.mediarouter.media.MediaControlIntent
import androidx.mediarouter.media.MediaRouteSelector
import androidx.mediarouter.media.MediaRouter
import com.example.data.model.CastDevice
import com.example.data.model.CastProtocol
import com.google.android.gms.cast.CastMediaControlIntent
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
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap

class DeviceDiscoveryManager(
    private val context: Context,
    private val dlnaSoapClient: DlnaSoapClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nsdManager: NsdManager? =
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager
    private val wifiManager: WifiManager? =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private val discoveredMap = ConcurrentHashMap<String, CastDevice>()
    private val routeMap = ConcurrentHashMap<String, MediaRouter.RouteInfo>()

    private val _devices = MutableStateFlow<List<CastDevice>>(emptyList())
    val devices: StateFlow<List<CastDevice>> = _devices.asStateFlow()

    private val _isScanning = MutableStateFlow(false)
    val isScanning: StateFlow<Boolean> = _isScanning.asStateFlow()

    private val _ssdpResponseCount = MutableStateFlow(0)
    val ssdpResponseCount: StateFlow<Int> = _ssdpResponseCount.asStateFlow()

    private val _mdnsRegistered = MutableStateFlow(false)
    val mdnsRegistered: StateFlow<Boolean> = _mdnsRegistered.asStateFlow()

    private val _multicastLockHeld = MutableStateFlow(false)
    val multicastLockHeld: StateFlow<Boolean> = _multicastLockHeld.asStateFlow()

    private val _castSdkAvailable = MutableStateFlow(false)
    val castSdkAvailable: StateFlow<Boolean> = _castSdkAvailable.asStateFlow()

    private val activeDiscoveryListeners = mutableListOf<NsdManager.DiscoveryListener>()
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var scanJob: Job? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var mediaRouter: MediaRouter? = null
    private var mediaRouteCallback: MediaRouter.Callback? = null

    init {
        initCastAndMediaRouter()
    }

    private fun initCastAndMediaRouter() {
        runCatching {
            val castCtx = CastContext.getSharedInstance(context)
            _castSdkAvailable.value = castCtx != null
        }.onFailure {
            _castSdkAvailable.value = false
        }

        scope.launch(Dispatchers.Main) {
            runCatching {
                val router = MediaRouter.getInstance(context)
                mediaRouter = router
                val selector = MediaRouteSelector.Builder()
                    .addControlCategory(
                        CastMediaControlIntent.categoryForCast(
                            CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID
                        )
                    )
                    .addControlCategory(MediaControlIntent.CATEGORY_REMOTE_PLAYBACK)
                    .build()

                val callback = object : MediaRouter.Callback() {
                    override fun onRouteAdded(router: MediaRouter, route: MediaRouter.RouteInfo) {
                        addMediaRouteDevice(route)
                    }

                    override fun onRouteChanged(router: MediaRouter, route: MediaRouter.RouteInfo) {
                        addMediaRouteDevice(route)
                    }

                    override fun onRouteRemoved(router: MediaRouter, route: MediaRouter.RouteInfo) {
                        routeMap.remove(route.id)
                        discoveredMap.remove("route:${route.id}")
                        publishDevices()
                    }
                }
                mediaRouteCallback = callback
                router.addCallback(selector, callback, MediaRouter.CALLBACK_FLAG_REQUEST_DISCOVERY)
                router.routes.forEach { addMediaRouteDevice(it) }
            }
        }
    }

    private fun addMediaRouteDevice(route: MediaRouter.RouteInfo) {
        if (route.isDefault || route.isBluetooth) return
        routeMap[route.id] = route
        val device = CastDevice(
            id = "route:${route.id}",
            name = route.name.orEmpty().ifBlank { "Cast Receiver" },
            host = "cast-route",
            port = 8009,
            protocol = CastProtocol.CHROMECAST,
            modelName = route.description.orEmpty().ifBlank { "Google Cast / Google TV" }
        )
        discoveredMap[device.id] = device
        publishDevices()
    }

    fun selectCastRoute(device: CastDevice): Boolean {
        val directRoute = routeMap[device.id.removePrefix("route:")]
        val byName = routeMap.values.firstOrNull {
            it.name.equals(device.name, ignoreCase = true)
        }
        val target = directRoute ?: byName ?: return false
        scope.launch(Dispatchers.Main) {
            runCatching { target.select() }
        }
        return true
    }

    fun unselectCastRoute() {
        scope.launch(Dispatchers.Main) {
            runCatching {
                mediaRouter?.unselect(MediaRouter.UNSELECT_REASON_DISCONNECTED)
            }
        }
    }

    fun startDiscovery(enableSsdp: Boolean = true) {
        stopDiscovery()
        _isScanning.value = true
        _ssdpResponseCount.value = 0

        startNsdDiscovery("_googlecast._tcp.", CastProtocol.CHROMECAST)
        startNsdDiscovery("_beamcast._tcp.", CastProtocol.LOCAL_RECEIVER)
        startNsdDiscovery("_airplay._tcp.", CastProtocol.AIRPLAY)

        if (enableSsdp) {
            scanJob = scope.launch {
                runSsdpDiscoveryBurst()
                // Keep scanning briefly then update state
                delay(6500)
                _isScanning.value = false
            }
        } else {
            scanJob = scope.launch {
                delay(4500)
                _isScanning.value = false
            }
        }
    }

    fun stopDiscovery() {
        scanJob?.cancel()
        scanJob = null
        activeDiscoveryListeners.forEach { listener ->
            runCatching { nsdManager?.stopServiceDiscovery(listener) }
        }
        activeDiscoveryListeners.clear()
        releaseMulticastLock()
        _isScanning.value = false
    }

    fun registerLocalReceiverService(serviceName: String, port: Int) {
        unregisterLocalReceiverService()
        val manager = nsdManager ?: return
        val info = NsdServiceInfo().apply {
            this.serviceName = serviceName.take(32)
            this.serviceType = "_beamcast._tcp."
            this.port = port
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(nsdServiceInfo: NsdServiceInfo) {
                _mdnsRegistered.value = true
            }

            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                _mdnsRegistered.value = false
            }

            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {
                _mdnsRegistered.value = false
            }

            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = listener
        runCatching {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            _mdnsRegistered.value = false
        }
    }

    fun unregisterLocalReceiverService() {
        val listener = registrationListener ?: return
        runCatching { nsdManager?.unregisterService(listener) }
        registrationListener = null
        _mdnsRegistered.value = false
    }

    fun addManualDevice(host: String, port: Int, name: String, protocol: CastProtocol) {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) return
        val device = CastDevice(
            id = "manual:${protocol.name}:$cleanHost:$port",
            name = name.ifBlank { "${protocol.label} ($cleanHost)" },
            host = cleanHost,
            port = port,
            protocol = protocol,
            modelName = "Manual Endpoint",
            webSocketUrl = if (protocol == CastProtocol.LOCAL_RECEIVER) "ws://$cleanHost:$port/ws" else null
        )
        discoveredMap[device.id] = device
        publishDevices()
    }

    private fun startNsdDiscovery(serviceType: String, protocol: CastProtocol) {
        val manager = nsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {}

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolveNsdService(serviceInfo, protocol)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val matchingKeys = discoveredMap.keys.filter { it.endsWith(":${serviceInfo.serviceName}") }
                matchingKeys.forEach { discoveredMap.remove(it) }
                publishDevices()
            }

            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                runCatching { manager.stopServiceDiscovery(this) }
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        activeDiscoveryListeners.add(listener)
        runCatching {
            manager.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    @Suppress("DEPRECATION")
    private fun resolveNsdService(serviceInfo: NsdServiceInfo, protocol: CastProtocol) {
        val manager = nsdManager ?: return
        val resolveListener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}

            override fun onServiceResolved(info: NsdServiceInfo) {
                val hostAddr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    info.hostAddresses.firstOrNull()?.hostAddress ?: info.host?.hostAddress
                } else {
                    info.host?.hostAddress
                } ?: return

                val friendlyName = info.attributes["fn"]
                    ?.let { String(it, StandardCharsets.UTF_8) }
                    ?.takeIf { it.isNotBlank() }
                    ?: info.serviceName

                val model = info.attributes["md"]
                    ?.let { String(it, StandardCharsets.UTF_8) }
                    .orEmpty()

                val key = "nsd:${protocol.name}:$hostAddr:${info.serviceName}"
                discoveredMap[key] = CastDevice(
                    id = key,
                    name = friendlyName,
                    host = hostAddr,
                    port = info.port,
                    protocol = protocol,
                    modelName = model.ifBlank { protocol.label },
                    webSocketUrl = if (protocol == CastProtocol.LOCAL_RECEIVER) {
                        "ws://$hostAddr:${info.port}/ws"
                    } else null
                )
                publishDevices()
            }
        }
        runCatching {
            manager.resolveService(serviceInfo, resolveListener)
        }
    }

    private suspend fun runSsdpDiscoveryBurst() {
        acquireMulticastLock()
        val seenLocations = ConcurrentHashMap.newKeySet<String>()
        var socket: DatagramSocket? = null

        try {
            socket = DatagramSocket(null).apply {
                reuseAddress = true
                bind(InetSocketAddress(0))
                soTimeout = 1200
            }

            val multicastAddress = InetAddress.getByName("239.255.255.250")
            val searchTargets = listOf(
                "urn:schemas-upnp-org:device:MediaRenderer:1",
                "urn:schemas-upnp-org:service:AVTransport:1",
                "urn:dial-multiscreen-org:service:dial:1",
                "ssdp:all"
            )

            // Send two multicast M-SEARCH waves for reliable UDP delivery
            repeat(2) {
                searchTargets.forEach { st ->
                    val query = buildString {
                        append("M-SEARCH * HTTP/1.1\r\n")
                        append("HOST: 239.255.255.250:1900\r\n")
                        append("MAN: \"ssdp:discover\"\r\n")
                        append("MX: 2\r\n")
                        append("ST: $st\r\n")
                        append("USER-AGENT: BeamCast/1.0 UPnP/1.1\r\n")
                        append("\r\n")
                    }.toByteArray(StandardCharsets.UTF_8)

                    val packet = DatagramPacket(query, query.size, multicastAddress, 1900)
                    runCatching { socket.send(packet) }
                }
                delay(350)
            }

            val deadline = System.currentTimeMillis() + 5000L
            val buf = ByteArray(4096)

            while (scope.isActive && System.currentTimeMillis() < deadline) {
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                    val payload = String(packet.data, 0, packet.length, StandardCharsets.UTF_8)
                    val headers = parseSsdpHeaders(payload)
                    val location = headers["location"] ?: continue
                    val st = headers["st"] ?: headers["nt"] ?: ""

                    _ssdpResponseCount.update { it + 1 }

                    if (seenLocations.add(location)) {
                        val senderHost = packet.address.hostAddress ?: ""
                        val protocolHint = when {
                            st.contains("dial", ignoreCase = true) -> CastProtocol.DIAL
                            else -> CastProtocol.UPNP_DLNA
                        }
                        scope.launch {
                            val parsed = dlnaSoapClient.fetchDeviceDescriptor(
                                locationUrl = location,
                                fallbackHost = senderHost,
                                protocolHint = protocolHint
                            )
                            if (parsed != null) {
                                // Prioritize devices with AVTransport, DIAL, or MediaRenderer capabilities
                                val isMediaRelevant = parsed.avTransportControlUrl != null ||
                                    parsed.protocol == CastProtocol.DIAL ||
                                    st.contains("MediaRenderer", ignoreCase = true) ||
                                    st.contains("AVTransport", ignoreCase = true)
                                if (isMediaRelevant) {
                                    discoveredMap[parsed.id] = parsed
                                    publishDevices()
                                }
                            }
                        }
                    }
                } catch (_: SocketTimeoutException) {
                    // Continue waiting until deadline
                }
            }
        } catch (e: Exception) {
            Log.d("BeamCastSSDP", "SSDP scan ended: ${e.message}")
        } finally {
            runCatching { socket?.close() }
            releaseMulticastLock()
        }
    }

    private fun parseSsdpHeaders(payload: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        payload.lines().drop(1).forEach { line ->
            val idx = line.indexOf(':')
            if (idx > 0) {
                val key = line.substring(0, idx).trim().lowercase()
                val value = line.substring(idx + 1).trim()
                map[key] = value
            }
        }
        return map
    }

    private fun acquireMulticastLock() {
        runCatching {
            if (multicastLock == null) {
                multicastLock = wifiManager?.createMulticastLock("BeamCastDiscoveryLock")?.apply {
                    setReferenceCounted(false)
                }
            }
            multicastLock?.takeIf { !it.isHeld }?.acquire()
            _multicastLockHeld.value = multicastLock?.isHeld == true
        }
    }

    private fun releaseMulticastLock() {
        runCatching {
            if (multicastLock?.isHeld == true) {
                multicastLock?.release()
            }
        }
        _multicastLockHeld.value = false
    }

    private fun publishDevices() {
        _devices.value = discoveredMap.values
            .sortedWith(compareBy<CastDevice> { it.protocol.ordinal }.thenBy { it.name.lowercase() })
    }

    fun release() {
        stopDiscovery()
        unregisterLocalReceiverService()
        mediaRouteCallback?.let { cb ->
            scope.launch(Dispatchers.Main) {
                runCatching { mediaRouter?.removeCallback(cb) }
            }
        }
    }
}
