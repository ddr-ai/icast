package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.ClearAll
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.local.BookmarkEntity
import com.example.data.model.CastDevice
import com.example.data.model.DetectedStream
import com.example.data.model.MediaStreamKind
import com.example.network.NetworkUtils
import com.example.ui.theme.BroadcastAmber
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.SignalEmerald
import org.json.JSONArray

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    currentUrl: String,
    desktopUserAgent: Boolean,
    bookmarks: List<BookmarkEntity>,
    detectedStreams: List<DetectedStream>,
    selectedDevice: CastDevice?,
    onNavigateUrl: (String) -> Unit,
    onStreamDetected: (DetectedStream) -> Unit,
    onClearStreams: () -> Unit,
    onCastStream: (DetectedStream) -> Unit,
    onCastLocalVideoUri: (Uri) -> Unit,
    onAttachLocalSubtitleUri: (Uri) -> Unit,
    onAddBookmark: (String, String) -> Unit,
    onRemoveBookmark: (Int) -> Unit,
    onOpenDevicesTab: () -> Unit
) {
    val focusManager = LocalFocusManager.current
    var urlInput by remember(currentUrl) { mutableStateOf(currentUrl) }
    var pageTitle by remember { mutableStateOf("BeamCast Browser") }
    var pageProgress by remember { mutableIntStateOf(100) }
    var showStreamsSheet by remember { mutableStateOf(false) }
    var showBookmarksBar by remember { mutableStateOf(true) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri -> uri?.let(onCastLocalVideoUri) }
    )

    val subtitlePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> uri?.let(onAttachLocalSubtitleUri) }
    )

    val isBookmarked = bookmarks.any { it.url == currentUrl }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Omnibox & Actions
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp
            ) {
                Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(
                            onClick = { webViewRef?.goBack() },
                            modifier = Modifier.testTag("browser_back_button")
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }

                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            placeholder = { Text("URL or .m3u8 / .mpd / .mp4", maxLines = 1) },
                            singleLine = true,
                            leadingIcon = {
                                Icon(Icons.Rounded.Language, contentDescription = null, modifier = Modifier.size(18.dp))
                            },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(
                                onGo = {
                                    focusManager.clearFocus()
                                    onNavigateUrl(urlInput)
                                }
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("browser_url_input"),
                            shape = RoundedCornerShape(14.dp)
                        )

                        IconButton(
                            onClick = {
                                if (isBookmarked) {
                                    bookmarks.firstOrNull { it.url == currentUrl }?.let { onRemoveBookmark(it.id) }
                                } else {
                                    onAddBookmark(pageTitle, currentUrl)
                                }
                            },
                            modifier = Modifier.testTag("browser_bookmark_button")
                        ) {
                            Icon(
                                imageVector = if (isBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                                contentDescription = "Toggle bookmark",
                                tint = if (isBookmarked) BroadcastAmber else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        IconButton(
                            onClick = { webViewRef?.reload() },
                            modifier = Modifier.testTag("browser_refresh_button")
                        ) {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Reload page")
                        }
                    }

                    // Quick Action Strip: Target Receiver Pill + Local Video Cast + Bookmarks toggle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AssistChip(
                            onClick = onOpenDevicesTab,
                            label = {
                                Text(
                                    text = selectedDevice?.name ?: "Select Receiver",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Tv,
                                    contentDescription = null,
                                    tint = if (selectedDevice != null) SignalEmerald else ElectricCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            modifier = Modifier.testTag("browser_target_device_chip")
                        )

                        AssistChip(
                            onClick = {
                                videoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                                )
                            },
                            label = { Text("Local Video") },
                            leadingIcon = {
                                Icon(Icons.Rounded.VideoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            modifier = Modifier.testTag("cast_local_video_chip")
                        )

                        AssistChip(
                            onClick = {
                                subtitlePicker.launch(arrayOf("text/vtt", "application/x-subrip", "text/plain", "*/*"))
                            },
                            label = { Text("Load Subtitle") },
                            leadingIcon = {
                                Icon(Icons.Rounded.ClosedCaption, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        )

                        AssistChip(
                            onClick = { showBookmarksBar = !showBookmarksBar },
                            label = { Text(if (showBookmarksBar) "Hide Streams" else "Quick Streams") },
                            leadingIcon = {
                                Icon(Icons.Rounded.Bookmark, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        )
                    }
                }
            }

            if (pageProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { pageProgress / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = ElectricCyan
                )
            }

            // Collapsible Bookmarks & Public Test Streams Ribbon
            AnimatedVisibility(visible = showBookmarksBar && bookmarks.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    bookmarks.forEach { bm ->
                        val directStream = NetworkUtils.classifyStreamUrl(bm.url)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier
                                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(12.dp))
                                .clickable {
                                    if (directStream != null) {
                                        onStreamDetected(directStream.copy(title = bm.title))
                                        onCastStream(directStream.copy(title = bm.title))
                                    } else {
                                        onNavigateUrl(bm.url)
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    color = ElectricCyan.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = bm.category,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ElectricCyan,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Text(
                                    text = bm.title,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    imageVector = if (directStream != null) Icons.Rounded.Cast else Icons.Rounded.PlayArrow,
                                    contentDescription = "Open or cast",
                                    tint = ElectricCyan,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Embedded WebView Media Browser with Real-Time Network & DOM Stream Sniffer
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            mediaPlaybackRequiresUserGesture = false
                            useWideViewPort = true
                            loadWithOverviewMode = true
                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            if (desktopUserAgent) {
                                userAgentString = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
                            }
                        }
                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun onMediaUrlsFound(jsonArrayStr: String) {
                                    runCatching {
                                        val arr = JSONArray(jsonArrayStr)
                                        for (i in 0 until arr.length()) {
                                            val item = arr.getJSONObject(i)
                                            val mediaUrl = item.optString("url")
                                            val mime = item.optString("type")
                                            NetworkUtils.classifyStreamUrl(mediaUrl, mime, currentUrl)?.let {
                                                onStreamDetected(it)
                                            }
                                        }
                                    }
                                }
                            },
                            "BeamCastSniffer"
                        )

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                pageProgress = newProgress
                            }

                            override fun onReceivedTitle(view: WebView?, title: String?) {
                                if (!title.isNullOrBlank()) pageTitle = title
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                if (!url.isNullOrBlank()) {
                                    urlInput = url
                                    NetworkUtils.classifyStreamUrl(url, pageUrl = url)?.let(onStreamDetected)
                                }
                            }

                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                val reqUrl = request?.url?.toString().orEmpty()
                                val accept = request?.requestHeaders?.get("Accept")
                                NetworkUtils.classifyStreamUrl(reqUrl, accept, urlInput)?.let {
                                    onStreamDetected(it)
                                }
                                return super.shouldInterceptRequest(view, request)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                val jsScan = """
                                    (function() {
                                      try {
                                        var out = [];
                                        document.querySelectorAll('video, source, track').forEach(function(el) {
                                          var src = el.currentSrc || el.src;
                                          if (src && src.startsWith('http')) {
                                            out.push({ url: src, type: el.type || '' });
                                          }
                                        });
                                        if (out.length > 0 && window.BeamCastSniffer) {
                                          window.BeamCastSniffer.onMediaUrlsFound(JSON.stringify(out));
                                        }
                                      } catch(e) {}
                                    })();
                                """.trimIndent()
                                view?.evaluateJavascript(jsScan, null)
                            }
                        }
                        loadUrl(currentUrl)
                        webViewRef = this
                    }
                },
                update = { view ->
                    if (view.url != currentUrl && currentUrl.startsWith("http")) {
                        val isDirectMedia = NetworkUtils.classifyStreamUrl(currentUrl) != null
                        if (!isDirectMedia) {
                            view.loadUrl(currentUrl)
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        }

        // Floating Stream Sniffer FAB
        ExtendedFloatingActionButton(
            onClick = { showStreamsSheet = true },
            containerColor = if (detectedStreams.isNotEmpty()) ElectricCyan else MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = if (detectedStreams.isNotEmpty()) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .testTag("detected_streams_fab")
        ) {
            BadgedBox(
                badge = {
                    if (detectedStreams.isNotEmpty()) {
                        Badge(containerColor = BroadcastAmber) {
                            Text("${detectedStreams.size}")
                        }
                    }
                }
            ) {
                Icon(Icons.Rounded.Movie, contentDescription = "Detected media streams")
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = if (detectedStreams.isEmpty()) "Streams" else "Cast (${detectedStreams.size})",
                style = MaterialTheme.typography.labelLarge
            )
        }
    }

    if (showStreamsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showStreamsSheet = false },
            containerColor = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Detected Streams & Subtitles",
                        style = MaterialTheme.typography.titleLarge
                    )
                    if (detectedStreams.isNotEmpty()) {
                        TextButton(onClick = onClearStreams) {
                            Icon(Icons.Rounded.ClearAll, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Clear")
                        }
                    }
                }

                if (detectedStreams.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "No streams sniffed from this tab yet.",
                            style = MaterialTheme.typography.titleMedium
                        )
                        Text(
                            text = "Start playing a video in the browser, paste a direct .m3u8/.mpd/.mp4 URL above, or cast a quick sample stream.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val demo = DetectedStream(
                                        id = "bbb_hls",
                                        url = "https://test-streams.mux.dev/x36xhzz/x36xhzz.m3u8",
                                        title = "Big Buck Bunny (HLS ABR)",
                                        kind = MediaStreamKind.HLS,
                                        mimeType = "application/x-mpegURL",
                                        qualityHint = "Adaptive ABR"
                                    )
                                    onStreamDetected(demo)
                                    onCastStream(demo)
                                    showStreamsSheet = false
                                }
                            ) {
                                Text("Cast Mux HLS Demo")
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        contentPadding = PaddingValues(bottom = 16.dp)
                    ) {
                        items(detectedStreams, key = { it.id + it.url }) { stream ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(16.dp))
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Surface(
                                        color = if (stream.kind == MediaStreamKind.SUBTITLE_VTT || stream.kind == MediaStreamKind.SUBTITLE_SRT) {
                                            BroadcastAmber.copy(alpha = 0.16f)
                                        } else {
                                            ElectricCyan.copy(alpha = 0.16f)
                                        },
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text(
                                            text = stream.kind.badge,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (stream.kind == MediaStreamKind.SUBTITLE_VTT || stream.kind == MediaStreamKind.SUBTITLE_SRT) {
                                                BroadcastAmber
                                            } else {
                                                ElectricCyan
                                            },
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        )
                                    }

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stream.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = stream.url,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    FilledTonalButton(
                                        onClick = {
                                            onCastStream(stream)
                                            showStreamsSheet = false
                                        },
                                        colors = ButtonDefaults.filledTonalButtonColors(
                                            containerColor = ElectricCyan,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        )
                                    ) {
                                        Icon(Icons.Rounded.Cast, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Cast")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
