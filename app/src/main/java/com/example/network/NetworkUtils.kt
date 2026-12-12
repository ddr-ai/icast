package com.example.network

import android.content.Context
import android.content.res.Configuration
import com.example.data.model.DetectedStream
import com.example.data.model.MediaStreamKind
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale

object NetworkUtils {

    fun getLocalIpv4Address(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            val candidates = mutableListOf<Pair<Int, String>>()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        val priority = when {
                            iface.name.startsWith("wlan") -> 0
                            iface.name.startsWith("eth") -> 1
                            iface.name.startsWith("ap") -> 2
                            else -> 3
                        }
                        candidates.add(priority to ip)
                    }
                }
            }
            candidates.minByOrNull { it.first }?.second ?: "127.0.0.1"
        } catch (_: Exception) {
            "127.0.0.1"
        }
    }

    fun isTvDevice(context: Context): Boolean {
        val uiMode = context.resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
        return uiMode == Configuration.UI_MODE_TYPE_TELEVISION
    }

    fun classifyStreamUrl(url: String, mimeHint: String? = null, pageUrl: String = ""): DetectedStream? {
        val lower = url.lowercase(Locale.US).substringBefore("?")
        val mime = mimeHint?.lowercase(Locale.US).orEmpty()

        val kind = when {
            lower.endsWith(".m3u8") || mime.contains("mpegurl") || mime.contains("x-mpegurl") -> MediaStreamKind.HLS
            lower.endsWith(".mpd") || mime.contains("dash+xml") -> MediaStreamKind.DASH
            lower.endsWith(".mp4") || mime.contains("video/mp4") -> MediaStreamKind.MP4
            lower.endsWith(".webm") || mime.contains("video/webm") -> MediaStreamKind.WEBM
            lower.endsWith(".vtt") || mime.contains("text/vtt") -> MediaStreamKind.SUBTITLE_VTT
            lower.endsWith(".srt") || mime.contains("subrip") -> MediaStreamKind.SUBTITLE_SRT
            else -> return null
        }

        val resolvedMime = when (kind) {
            MediaStreamKind.HLS -> "application/x-mpegURL"
            MediaStreamKind.DASH -> "application/dash+xml"
            MediaStreamKind.MP4 -> "video/mp4"
            MediaStreamKind.WEBM -> "video/webm"
            MediaStreamKind.LOCAL_FILE -> "video/mp4"
            MediaStreamKind.SUBTITLE_VTT -> "text/vtt"
            MediaStreamKind.SUBTITLE_SRT -> "application/x-subrip"
        }

        val cleanName = url.substringAfterLast('/').substringBefore('?')
            .ifBlank { "${kind.badge} Stream" }
            .take(48)

        val qualityHint = when (kind) {
            MediaStreamKind.HLS, MediaStreamKind.DASH -> "Adaptive ABR"
            MediaStreamKind.SUBTITLE_VTT, MediaStreamKind.SUBTITLE_SRT -> "Subtitle Track"
            else -> "Direct Stream"
        }

        return DetectedStream(
            id = url.hashCode().toString(),
            url = url,
            title = cleanName,
            kind = kind,
            mimeType = resolvedMime,
            sourcePageUrl = pageUrl,
            qualityHint = qualityHint
        )
    }

    fun formatDuration(ms: Long): String {
        if (ms <= 0L) return "00:00"
        val totalSeconds = ms / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0) {
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = bytes / 1024.0
        val mb = kb / 1024.0
        return when {
            mb >= 1.0 -> String.format(Locale.US, "%.1f MB", mb)
            kb >= 1.0 -> String.format(Locale.US, "%.0f KB", kb)
            else -> "$bytes B"
        }
    }
}
