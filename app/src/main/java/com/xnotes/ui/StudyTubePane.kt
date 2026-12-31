package com.xnotes.ui

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.xnotes.platform.AiMessage
import com.xnotes.platform.NvidiaAiClient
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

private val NEWPIPE_RED = Color(0xFFCD201F)
private val STUDY_PLAYBACK_SPEEDS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f)

private enum class StudyResizeMode(val label: String) {
    FIT("Fit"),
    FILL("Fill"),
    ZOOM("Zoom"),
}

private data class StudyVideoItem(
    val videoId: String,
    val title: String,
    val channel: String,
    val duration: String,
    val views: String,
    val thumbnailUrl: String,
)

/**
 * Native YouTube InnerTube search (NewPipe-style, zero WebView).
 */
private suspend fun searchYouTubeNative(query: String): List<StudyVideoItem> = withContext(Dispatchers.IO) {
    val payload = JSONObject()
        .put(
            "context",
            JSONObject().put(
                "client",
                JSONObject()
                    .put("clientName", "WEB")
                    .put("clientVersion", "2.20250101.00.00")
                    .put("hl", "en")
                    .put("gl", "IN"),
            ),
        )
        .put("query", query)

    val conn = (URL("https://www.youtube.com/youtubei/v1/search?prettyPrint=false").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = 15_000
        readTimeout = 20_000
        doOutput = true
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
    }
    try {
        conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.use { it.readText() }.orEmpty()
        if (code !in 200..299) return@withContext emptyList()

        val root = JSONObject(body)
        val sections = root
            .optJSONObject("contents")
            ?.optJSONObject("twoColumnSearchResultsRenderer")
            ?.optJSONObject("primaryContents")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents") ?: JSONArray()

        val out = ArrayList<StudyVideoItem>()
        for (i in 0 until sections.length()) {
            val items = sections.optJSONObject(i)
                ?.optJSONObject("itemSectionRenderer")
                ?.optJSONArray("contents") ?: continue
            for (j in 0 until items.length()) {
                val row = items.optJSONObject(j) ?: continue
                // Full rows use videoRenderer; condensed shelves (common for music searches) use
                // compactVideoRenderer with simpleText fields.
                val compact = row.optJSONObject("compactVideoRenderer") != null
                val vr = row.optJSONObject("videoRenderer") ?: row.optJSONObject("compactVideoRenderer") ?: continue
                val vid = vr.optString("videoId").trim()
                if (vid.isEmpty()) continue
                if (out.any { it.videoId == vid }) continue
                val title = if (compact) {
                    vr.optJSONObject("title")?.optString("simpleText").orEmpty()
                } else {
                    vr.optJSONObject("title")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text").orEmpty()
                }
                if (title.isEmpty()) continue
                val channel = vr.optJSONObject("ownerText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                    ?: vr.optJSONObject("longBylineText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                    ?: vr.optJSONObject("shortBylineText")?.optJSONArray("runs")?.optJSONObject(0)?.optString("text")
                    ?: "YouTube"
                val duration = vr.optJSONObject("lengthText")?.optString("simpleText").orEmpty()
                val views = vr.optJSONObject("shortViewCountText")?.optString("simpleText").orEmpty()
                val thumb = "https://i.ytimg.com/vi/$vid/hqdefault.jpg"
                out.add(StudyVideoItem(vid, title, channel, duration, views, thumb))
                if (out.size >= 25) return@withContext out
            }
        }
        out
    } finally {
        conn.disconnect()
    }
}

/**
 * Native YouTube stream URL extractor (NewPipe-style InnerTube player API, zero WebView).
 * Tries ANDROID_VR, then IOS, then ANDROID client for progressive MP4 stream.
 */
private suspend fun extractStreamUrl(videoId: String): String? = withContext(Dispatchers.IO) {
    val clients = listOf(
        Triple("ANDROID_VR", "1.60.19", "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"),
        Triple("IOS", "20.03.02", "com.google.ios.youtube/20.03.02 (iPhone16,2; U; CPU iOS 18_2_1 like Mac OS X;)"),
        Triple("ANDROID", "20.03.35", "com.google.android.youtube/20.03.35 (Linux; U; Android 14) gzip"),
    )
    for ((clientName, clientVersion, ua) in clients) {
        val url = runCatching {
            val payload = JSONObject()
                .put(
                    "context",
                    JSONObject().put(
                        "client",
                        JSONObject()
                            .put("clientName", clientName)
                            .put("clientVersion", clientVersion)
                            .put("hl", "en")
                            .put("gl", "IN"),
                    ),
                )
                .put("videoId", videoId)
                .put("contentCheckOk", true)
                .put("racyCheckOk", true)

            val conn = (URL("https://www.youtube.com/youtubei/v1/player?prettyPrint=false").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 20_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", ua)
            }
            try {
                conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode !in 200..299) return@runCatching null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val sd = JSONObject(body).optJSONObject("streamingData") ?: return@runCatching null
                val formats = sd.optJSONArray("formats") ?: JSONArray()
                // Prefer highest-res progressive mp4 (has both video + audio)
                var bestUrl: String? = null
                var bestHeight = -1
                for (i in 0 until formats.length()) {
                    val f = formats.optJSONObject(i) ?: continue
                    val u = f.optString("url").trim()
                    if (u.isEmpty()) continue
                    val h = f.optInt("height", 0)
                    if (h >= bestHeight) {
                        bestHeight = h
                        bestUrl = u
                    }
                }
                bestUrl ?: sd.optString("hlsManifestUrl").trim().takeIf { it.isNotEmpty() }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
        if (!url.isNullOrBlank()) return@withContext url
    }
    null
}

private fun studyFormatDuration(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L) / 1000L)
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return if (hours > 0) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, mins, secs)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", mins, secs)
    }
}

/**
 * Native NewPipe-style Study Tube inside the 3-tap secret menu.
 * Zero WebView: native YouTube search, always-active AI Study Gate, and native gesture video player.
 */
@Composable
internal fun StudyTubeTab() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = LocalPalette.current

    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val cardBg = palette.surface.toComposeColor()
    val borderColor = palette.border.toComposeColor()

    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<StudyVideoItem>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var checkingVideo by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf("Study Gate always active · Search lectures or music to begin") }
    // Music videos are allowed by default; the gate then only blocks genuinely off-task content.
    var musicAllowed by rememberSaveable { mutableStateOf(true) }
    var activeStream by remember { mutableStateOf<Pair<StudyVideoItem, String>?>(null) }

    fun doSearch(q: String) {
        val clean = q.trim()
        if (clean.isEmpty() || searching) return
        searching = true
        statusMsg = "Searching YouTube for \"$clean\"..."
        scope.launch {
            val found = runCatching { searchYouTubeNative(clean) }.getOrDefault(emptyList())
            results = found
            searching = false
            statusMsg = if (found.isEmpty()) {
                "No results found. Try another study topic."
            } else {
                "Found ${found.size} videos · Study Gate checks every tap"
            }
        }
    }

    fun openWithStudyGate(item: StudyVideoItem) {
        if (checkingVideo) return
        checkingVideo = true
        statusMsg = "Study Gate checking: ${item.title.take(48)}..."
        scope.launch {
            try {
                val apiKey = NvidiaAiClient.getApiKey(context)
                val approved = if (apiKey.isEmpty()) {
                    true
                } else {
                    val prompt = if (musicAllowed) {
                        "Is this YouTube video either educational / study material (lecture, math, physics, chemistry, " +
                            "coding, exam prep, tutorial, documentary) OR a music video / song / instrumental track? " +
                            "Reply ONLY with YES or NO.\nTitle: ${item.title}\nChannel: ${item.channel}"
                    } else {
                        "Is this YouTube video educational / study-related (lecture, math, physics, chemistry, coding, " +
                            "exam prep, tutorial, documentary)? Reply ONLY with YES or NO.\n" +
                            "Title: ${item.title}\nChannel: ${item.channel}"
                    }
                    val res = NvidiaAiClient.streamChat(
                        context = context,
                        history = listOf(AiMessage(isUser = true, text = prompt)),
                    )
                    res.answer.trim().uppercase().startsWith("YES")
                }

                if (!approved) {
                    statusMsg = "Blocked distraction · ${item.title.take(50)}"
                    return@launch
                }

                statusMsg = "Approved · Extracting native stream..."
                val streamUrl = extractStreamUrl(item.videoId)
                if (streamUrl != null) {
                    statusMsg = "Playing · ${item.title.take(50)}"
                    activeStream = item to streamUrl
                } else {
                    statusMsg = "Could not extract stream for this video. Try another lecture."
                }
            } catch (e: Exception) {
                statusMsg = "Gate/Stream error: ${e.message?.take(60)}"
            } finally {
                checkingVideo = false
            }
        }
    }

    var isFullscreen by remember { mutableStateOf(false) }

    val playing = activeStream
    if (playing != null) {
        if (isFullscreen) {
            Dialog(
                onDismissRequest = { isFullscreen = false },
                properties = DialogProperties(
                    usePlatformDefaultWidth = false,
                    decorFitsSystemWindows = false,
                ),
            ) {
                NativeStudyTubePlayer(
                    video = playing.first,
                    streamUrl = playing.second,
                    isFullscreen = true,
                    onToggleFullscreen = { isFullscreen = false },
                    onClose = {
                        isFullscreen = false
                        activeStream = null
                    },
                )
            }
        } else {
            NativeStudyTubePlayer(
                video = playing.first,
                streamUrl = playing.second,
                isFullscreen = false,
                onToggleFullscreen = { isFullscreen = true },
                onClose = { activeStream = null },
            )
        }
        return
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 4.dp)) {
        // NewPipe-style Search Bar + Always-Active Gate Badge
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = {
                    Text(
                        if (musicAllowed) "Search lectures or music (Physics, JEE, lofi, songs...)"
                        else "Search lectures (Physics, JEE, Calculus...)",
                        fontSize = 12.5.sp,
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { doSearch(query) }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = textColor,
                    unfocusedTextColor = textColor,
                    focusedBorderColor = NEWPIPE_RED,
                    unfocusedBorderColor = borderColor,
                ),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = { doSearch(query) },
                enabled = !searching,
                colors = ButtonDefaults.buttonColors(containerColor = NEWPIPE_RED),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(if (searching) "..." else "Search", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(6.dp))

        // Always-active Study Gate status bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(cardBg)
                .border(1.dp, borderColor, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "Gate: Active",
                color = NEWPIPE_RED,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(NEWPIPE_RED.copy(alpha = 0.14f))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            )
            Text(
                text = statusMsg,
                color = dimColor,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (searching || checkingVideo) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = NEWPIPE_RED)
            }
            // Music videos on/off: when on, the gate also approves songs and instrumental tracks.
            Text(
                text = if (musicAllowed) "Music: On" else "Music: Off",
                color = if (musicAllowed) NEWPIPE_RED else dimColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (musicAllowed) NEWPIPE_RED.copy(alpha = 0.14f) else borderColor.copy(alpha = 0.35f))
                    .clickable {
                        musicAllowed = !musicAllowed
                        statusMsg = if (musicAllowed) {
                            "Music videos allowed · gate still blocks other distractions"
                        } else {
                            "Study only · music videos are blocked"
                        }
                    }
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }

        Spacer(Modifier.height(8.dp))

        // Quick topic chips when empty
        if (results.isEmpty() && !searching) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(12.dp))
                    .background(cardBg)
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text("Study Tube · Native Player", color = textColor, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text(
                    if (musicAllowed) {
                        "Ad-free native YouTube client · lectures and music videos, gated by the AI Study Gate."
                    } else {
                        "Ad-free native YouTube client with an always-active AI Study Gate."
                    },
                    color = dimColor,
                    fontSize = 12.5.sp,
                )
                Spacer(Modifier.height(14.dp))
                val studyTopics = listOf("JEE Physics", "Organic Chemistry", "Calculus")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    studyTopics.forEach { topic ->
                        Text(
                            text = topic,
                            color = NEWPIPE_RED,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(NEWPIPE_RED.copy(alpha = 0.12f))
                                .clickable {
                                    query = topic
                                    doSearch(topic)
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
                if (musicAllowed) {
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Lofi study mix", "Instrumental", "Hindi songs").forEach { topic ->
                            Text(
                                text = topic,
                                color = NEWPIPE_RED,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(NEWPIPE_RED.copy(alpha = 0.12f))
                                    .clickable {
                                        query = topic
                                        doSearch(topic)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(results, key = { it.videoId }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(cardBg)
                            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                            .clickable { openWithStudyGate(item) }
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(124.dp)
                                .height(72.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.Black),
                        ) {
                            StudyThumbnail(item.thumbnailUrl)
                            if (item.duration.isNotEmpty()) {
                                Text(
                                    text = item.duration,
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(4.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xCC000000))
                                        .padding(horizontal = 5.dp, vertical = 1.dp),
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                color = textColor,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = buildString {
                                    append(item.channel)
                                    if (item.views.isNotEmpty()) append(" • ${item.views}")
                                },
                                color = dimColor,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StudyThumbnail(url: String) {
    var bmp by remember(url) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(url) {
        bmp = withContext(Dispatchers.IO) {
            runCatching {
                URL(url).openStream().use { BitmapFactory.decodeStream(it) }
            }.getOrNull()
        }
    }
    val image = bmp
    if (image != null) {
        Image(
            bitmap = image.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun NativeStudyTubePlayer(
    video: StudyVideoItem,
    streamUrl: String,
    isFullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxVolume = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }

    // True immersive landscape fullscreen when toggled ON
    DisposableEffect(isFullscreen) {
        if (isFullscreen && activity != null) {
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            val win = activity.window
            WindowCompat.getInsetsController(win, win.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        onDispose {
            if (isFullscreen && activity != null) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                val win = activity.window
                WindowCompat.getInsetsController(win, win.decorView).show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }
    var isPrepared by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(false) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var videoWidth by remember { mutableIntStateOf(16) }
    var videoHeight by remember { mutableIntStateOf(9) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var showControls by remember { mutableStateOf(true) }
    var isLocked by remember { mutableStateOf(false) }
    var isLooping by remember { mutableStateOf(false) }
    var resizeMode by remember { mutableStateOf(StudyResizeMode.FIT) }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var showSpeedMenu by remember { mutableStateOf(false) }

    var seekHudText by remember { mutableStateOf<String?>(null) }
    var hudLabel by remember { mutableStateOf<String?>(null) }
    var hudPercent by remember { mutableFloatStateOf(0f) }
    var currentBrightness by remember {
        mutableFloatStateOf(
            activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: 0.5f,
        )
    }

    LaunchedEffect(showControls, isPlaying, isLocked) {
        if (showControls && isPlaying && !isLocked) {
            delay(3500)
            showControls = false
        }
    }
    LaunchedEffect(seekHudText) {
        if (seekHudText != null) {
            delay(800)
            seekHudText = null
        }
    }
    LaunchedEffect(hudLabel, hudPercent) {
        if (hudLabel != null) {
            delay(900)
            hudLabel = null
        }
    }
    LaunchedEffect(isPrepared, isPlaying, mediaPlayer) {
        while (isPrepared) {
            mediaPlayer?.let { mp ->
                runCatching {
                    positionMs = mp.currentPosition.toLong()
                    isPlaying = mp.isPlaying
                }
            }
            delay(250)
        }
    }

    val initialBrightness = remember { activity?.window?.attributes?.screenBrightness ?: -1f }
    DisposableEffect(streamUrl) {
        onDispose {
            runCatching {
                mediaPlayer?.stop()
                mediaPlayer?.release()
            }
            mediaPlayer = null
            activity?.window?.let { win ->
                val lp = win.attributes
                lp.screenBrightness = initialBrightness
                win.attributes = lp
            }
        }
    }

    fun seekBy(deltaMs: Long) {
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        val target = (mp.currentPosition.toLong() + deltaMs).coerceIn(0L, durationMs.coerceAtLeast(1L))
        mp.seekTo(target.toInt())
        positionMs = target
        seekHudText = if (deltaMs > 0) "+${deltaMs / 1000}s" else "${deltaMs / 1000}s"
    }

    fun togglePlayPause() {
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        if (mp.isPlaying) {
            mp.pause()
            isPlaying = false
        } else {
            mp.start()
            isPlaying = true
        }
    }

    fun applySpeed(speed: Float) {
        playbackSpeed = speed
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        runCatching {
            val params: PlaybackParams = mp.playbackParams
            params.speed = speed
            mp.playbackParams = params
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(if (isFullscreen) Modifier else Modifier.clip(RoundedCornerShape(12.dp)))
            .background(Color.Black)
            .pointerInput(isLocked) {
                detectTapGestures(
                    onTap = { if (!isLocked) showControls = !showControls },
                    onDoubleTap = { offset ->
                        if (isLocked) return@detectTapGestures
                        if (offset.x < size.width / 2f) seekBy(-10_000L) else seekBy(10_000L)
                    },
                )
            }
            .pointerInput(isLocked) {
                detectVerticalDragGestures { change, dragAmount ->
                    if (isLocked) return@detectVerticalDragGestures
                    change.consume()
                    val delta = -dragAmount / size.height.coerceAtLeast(1)
                    if (change.position.x < size.width / 2f) {
                        currentBrightness = (currentBrightness + delta).coerceIn(0.05f, 1.0f)
                        activity?.window?.let { win ->
                            val lp = win.attributes
                            lp.screenBrightness = currentBrightness
                            win.attributes = lp
                        }
                        hudLabel = "Brightness"
                        hudPercent = currentBrightness
                    } else {
                        val curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maxVolume
                        val nextVol = (curVol + delta).coerceIn(0f, 1f)
                        audioManager.setStreamVolume(
                            AudioManager.STREAM_MUSIC,
                            (nextVol * maxVolume).toInt().coerceIn(0, maxVolume),
                            0,
                        )
                        hudLabel = "Volume"
                        hudPercent = nextVol
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val ratio = (videoWidth.toFloat() / videoHeight.coerceAtLeast(1).toFloat()).coerceIn(0.4f, 3.0f)
        val surfaceModifier = when (resizeMode) {
            StudyResizeMode.FIT -> Modifier.fillMaxWidth().aspectRatio(ratio)
            StudyResizeMode.FILL -> Modifier.fillMaxSize()
            StudyResizeMode.ZOOM -> Modifier.fillMaxHeight().aspectRatio(ratio)
        }

        AndroidView(
            modifier = surfaceModifier,
            factory = { ctx ->
                SurfaceView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    )
                    holder.addCallback(
                        object : SurfaceHolder.Callback {
                            override fun surfaceCreated(holder: SurfaceHolder) {
                                runCatching {
                                    mediaPlayer?.release()
                                    val mp = MediaPlayer().apply {
                                        setDataSource(streamUrl)
                                        setDisplay(holder)
                                        setOnPreparedListener { prepared ->
                                            videoWidth = prepared.videoWidth.coerceAtLeast(1)
                                            videoHeight = prepared.videoHeight.coerceAtLeast(1)
                                            durationMs = prepared.duration.toLong().coerceAtLeast(0L)
                                            isPrepared = true
                                            prepared.isLooping = isLooping
                                            prepared.start()
                                            isPlaying = true
                                        }
                                        setOnCompletionListener {
                                            if (!isLooping) {
                                                isPlaying = false
                                                showControls = true
                                            }
                                        }
                                        setOnErrorListener { _, what, extra ->
                                            errorMessage = "Stream error ($what/$extra)"
                                            true
                                        }
                                        prepareAsync()
                                    }
                                    mediaPlayer = mp
                                }.onFailure { err ->
                                    errorMessage = err.message ?: "Unable to play stream"
                                }
                            }

                            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                runCatching { mediaPlayer?.setDisplay(null) }
                            }
                        },
                    )
                }
            },
        )

        if (!isPrepared && errorMessage == null) {
            CircularProgressIndicator(color = NEWPIPE_RED)
        }

        errorMessage?.let { err ->
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xCC000000))
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(err, color = Color.White, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Button(onClick = onClose, colors = ButtonDefaults.buttonColors(containerColor = NEWPIPE_RED)) {
                    Text("Back", color = Color.White)
                }
            }
        }

        AnimatedVisibility(visible = seekHudText != null, enter = fadeIn(), exit = fadeOut()) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xAA000000))
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Text(seekHudText.orEmpty(), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }

        AnimatedVisibility(visible = hudLabel != null, enter = fadeIn(), exit = fadeOut()) {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xAA000000))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("${hudLabel.orEmpty()} ${(hudPercent * 100).toInt()}%", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Box(
                    modifier = Modifier
                        .width(120.dp)
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(Color.White.copy(alpha = 0.25f)),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(hudPercent.coerceIn(0f, 1f))
                            .background(NEWPIPE_RED),
                    )
                }
            }
        }

        if (isLocked) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(14.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xAA000000))
                    .clickable {
                        isLocked = false
                        showControls = true
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text("Unlock", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        AnimatedVisibility(
            visible = showControls && !isLocked,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xBB000000), Color(0x33000000), Color(0xCC000000)),
                        ),
                    ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StudyPill("←") { onClose() }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = video.title,
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(6.dp))
                    Box {
                        StudyPill("${playbackSpeed}x") { showSpeedMenu = true }
                        DropdownMenu(expanded = showSpeedMenu, onDismissRequest = { showSpeedMenu = false }) {
                            STUDY_PLAYBACK_SPEEDS.forEach { spd ->
                                DropdownMenuItem(
                                    text = { Text("${spd}x") },
                                    onClick = {
                                        applySpeed(spd)
                                        showSpeedMenu = false
                                    },
                                )
                            }
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    StudyPill(resizeMode.label) {
                        val all = StudyResizeMode.entries
                        resizeMode = all[(resizeMode.ordinal + 1) % all.size]
                    }
                    Spacer(Modifier.width(6.dp))
                    StudyPill(if (isLooping) "Loop: On" else "Loop") {
                        isLooping = !isLooping
                        mediaPlayer?.isLooping = isLooping
                    }
                    Spacer(Modifier.width(6.dp))
                    StudyPill("Lock") {
                        isLocked = true
                        showControls = false
                    }
                    Spacer(Modifier.width(6.dp))
                    StudyPill(if (isFullscreen) "Exit Full" else "Full") {
                        onToggleFullscreen()
                    }
                }

                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(CircleShape)
                            .background(Color(0x88000000))
                            .clickable { seekBy(-10_000L) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("-10s", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(NEWPIPE_RED)
                            .clickable { togglePlayPause() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(if (isPlaying) "❚❚" else "▶", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(CircleShape)
                            .background(Color(0x88000000))
                            .clickable { seekBy(10_000L) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("+10s", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    val maxDur = durationMs.coerceAtLeast(1L).toFloat()
                    Slider(
                        value = positionMs.coerceIn(0L, durationMs.coerceAtLeast(1L)).toFloat(),
                        onValueChange = { positionMs = it.toLong() },
                        onValueChangeFinished = { if (isPrepared) mediaPlayer?.seekTo(positionMs.toInt()) },
                        valueRange = 0f..maxDur,
                        colors = SliderDefaults.colors(
                            thumbColor = NEWPIPE_RED,
                            activeTrackColor = NEWPIPE_RED,
                            inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                        ),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(studyFormatDuration(positionMs), color = Color.White, fontSize = 12.sp)
                        Text(studyFormatDuration(durationMs), color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun StudyPill(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x88000000))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}
