package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.DeveloperConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "beamcast_prefs")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val RECEIVER_NAME = stringPreferencesKey("receiver_name")
        val RECEIVER_PORT = intPreferencesKey("receiver_port")
        val ENABLE_CORS_PROXY = booleanPreferencesKey("enable_cors_proxy")
        val ADVERTISE_MDNS = booleanPreferencesKey("advertise_mdns")
        val ENABLE_SSDP = booleanPreferencesKey("enable_ssdp")
        val DESKTOP_UA = booleanPreferencesKey("desktop_ua")
        val MAX_BITRATE_KBPS = intPreferencesKey("max_bitrate_kbps")
        val LOW_LATENCY_HLS = booleanPreferencesKey("low_latency_hls")
        val GITHUB_OWNER_REPO = stringPreferencesKey("github_owner_repo")
        val ALTSTORE_SOURCE_TITLE = stringPreferencesKey("altstore_source_title")
        val ALTSTORE_BUNDLE_ID = stringPreferencesKey("altstore_bundle_id")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
    }

    val configFlow: Flow<DeveloperConfig> = context.dataStore.data.map { prefs ->
        DeveloperConfig(
            receiverName = prefs[Keys.RECEIVER_NAME] ?: "BeamCast Living Room TV",
            receiverPort = prefs[Keys.RECEIVER_PORT] ?: 8080,
            enableCorsProxy = prefs[Keys.ENABLE_CORS_PROXY] ?: true,
            advertiseMdns = prefs[Keys.ADVERTISE_MDNS] ?: true,
            enableSsdpDiscovery = prefs[Keys.ENABLE_SSDP] ?: true,
            desktopUserAgent = prefs[Keys.DESKTOP_UA] ?: false,
            maxBitrateKbps = prefs[Keys.MAX_BITRATE_KBPS] ?: 0,
            lowLatencyHls = prefs[Keys.LOW_LATENCY_HLS] ?: false,
            githubOwnerRepo = prefs[Keys.GITHUB_OWNER_REPO] ?: "video-dev/hls.js",
            altStoreSourceTitle = prefs[Keys.ALTSTORE_SOURCE_TITLE] ?: "BeamCast Companion Source",
            altStoreBundleId = prefs[Keys.ALTSTORE_BUNDLE_ID] ?: "com.beamcast.ios.companion",
            darkTheme = prefs[Keys.DARK_THEME] ?: true
        )
    }

    suspend fun updateConfig(transform: (DeveloperConfig) -> DeveloperConfig) {
        context.dataStore.edit { prefs ->
            val current = DeveloperConfig(
                receiverName = prefs[Keys.RECEIVER_NAME] ?: "BeamCast Living Room TV",
                receiverPort = prefs[Keys.RECEIVER_PORT] ?: 8080,
                enableCorsProxy = prefs[Keys.ENABLE_CORS_PROXY] ?: true,
                advertiseMdns = prefs[Keys.ADVERTISE_MDNS] ?: true,
                enableSsdpDiscovery = prefs[Keys.ENABLE_SSDP] ?: true,
                desktopUserAgent = prefs[Keys.DESKTOP_UA] ?: false,
                maxBitrateKbps = prefs[Keys.MAX_BITRATE_KBPS] ?: 0,
                lowLatencyHls = prefs[Keys.LOW_LATENCY_HLS] ?: false,
                githubOwnerRepo = prefs[Keys.GITHUB_OWNER_REPO] ?: "video-dev/hls.js",
                altStoreSourceTitle = prefs[Keys.ALTSTORE_SOURCE_TITLE] ?: "BeamCast Companion Source",
                altStoreBundleId = prefs[Keys.ALTSTORE_BUNDLE_ID] ?: "com.beamcast.ios.companion",
                darkTheme = prefs[Keys.DARK_THEME] ?: true
            )
            val updated = transform(current)
            prefs[Keys.RECEIVER_NAME] = updated.receiverName
            prefs[Keys.RECEIVER_PORT] = updated.receiverPort
            prefs[Keys.ENABLE_CORS_PROXY] = updated.enableCorsProxy
            prefs[Keys.ADVERTISE_MDNS] = updated.advertiseMdns
            prefs[Keys.ENABLE_SSDP] = updated.enableSsdpDiscovery
            prefs[Keys.DESKTOP_UA] = updated.desktopUserAgent
            prefs[Keys.MAX_BITRATE_KBPS] = updated.maxBitrateKbps
            prefs[Keys.LOW_LATENCY_HLS] = updated.lowLatencyHls
            prefs[Keys.GITHUB_OWNER_REPO] = updated.githubOwnerRepo
            prefs[Keys.ALTSTORE_SOURCE_TITLE] = updated.altStoreSourceTitle
            prefs[Keys.ALTSTORE_BUNDLE_ID] = updated.altStoreBundleId
            prefs[Keys.DARK_THEME] = updated.darkTheme
        }
    }
}
