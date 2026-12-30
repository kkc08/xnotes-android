// Adapted from brillaintpala/xnotes-modified (MIT License).
package com.xnotes.ui

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

private const val VIDEO_PREFS = "notepad_video_player"
private const val KEY_RECENT_VIDEOS = "recent_videos"
private val VIDEO_EXTENSIONS = setOf("mp4", "mkv", "webm", "mov", "3gp", "m4v", "avi", "ts", "m3u8", "mpeg", "mpg", "flv", "wmv", "ogv")
private val PLAYBACK_SPEEDS = listOf(1.0f, 2.0f, 2.5f, 3.0f, 3.5f, 4.0f, 4.5f)

private enum class VideoResizeMode(val label: String) {
    FIT("Fit"),
    FILL("Fill"),
    ZOOM("Zoom"),
}

private data class LocalVideoItem(
    val uri: Uri,
    val title: String,
    val subtitle: String,
)

private data class VideoBrowserEntry(
    val documentId: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val mimeType: String?,
)

private fun listVideoBrowserEntries(context: Context, treeUri: String, folderId: String): List<VideoBrowserEntry> {
    val tree = Uri.parse(treeUri)
    val childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(tree, folderId)
    val entries = ArrayList<VideoBrowserEntry>()
    runCatching {
        context.contentResolver.query(
            childrenUri,
            arrayOf(
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE,
                android.provider.DocumentsContract.Document.COLUMN_SIZE,
            ),
            null,
            null,
            null,
        )?.use { cursor ->
            val idCol = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameCol = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeCol = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE)
            val sizeCol = cursor.getColumnIndex(android.provider.DocumentsContract.Document.COLUMN_SIZE)
            while (cursor.moveToNext()) {
                if (idCol < 0 || nameCol < 0) continue
                val id = cursor.getString(idCol) ?: continue
                val name = cursor.getString(nameCol) ?: continue
                val mime = if (mimeCol >= 0) cursor.getString(mimeCol) else null
                val isDirectory = mime == android.provider.DocumentsContract.Document.MIME_TYPE_DIR
                val isVideo = mime?.startsWith("video/", ignoreCase = true) == true ||
                    name.substringAfterLast('.', "").lowercase(Locale.ROOT) in VIDEO_EXTENSIONS
                if (isDirectory || isVideo) {
                    entries += VideoBrowserEntry(
                        documentId = id,
                        name = name,
                        isDirectory = isDirectory,
                        size = if (sizeCol >= 0 && !cursor.isNull(sizeCol)) cursor.getLong(sizeCol) else 0L,
                        mimeType = mime,
                    )
                }
            }
        }
    }
    return entries.sortedWith(compareByDescending<VideoBrowserEntry> { it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
}

private fun loadRecentVideos(context: Context): List<LocalVideoItem> {
    val raw = context.getSharedPreferences(VIDEO_PREFS, Context.MODE_PRIVATE)
        .getString(KEY_RECENT_VIDEOS, null) ?: return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                add(
                    LocalVideoItem(
                        uri = Uri.parse(obj.getString("uri")),
                        title = obj.getString("title"),
                        subtitle = obj.optString("subtitle", "Recent video"),
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())
}

private fun saveRecentVideo(context: Context, item: LocalVideoItem) {
    val current = loadRecentVideos(context).filterNot { it.uri == item.uri }
    val updated = (listOf(item) + current).take(20)
    val arr = JSONArray()
    updated.forEach { v ->
        arr.put(
            JSONObject()
                .put("uri", v.uri.toString())
                .put("title", v.title)
                .put("subtitle", v.subtitle),
        )
    }
    context.getSharedPreferences(VIDEO_PREFS, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_RECENT_VIDEOS, arr.toString())
        .apply()
}

private fun scanDownloadedVideos(context: Context): List<LocalVideoItem> {
    val dirs = listOfNotNull(
        context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
        context.getExternalFilesDir(Environment.DIRECTORY_MOVIES),
        File(context.filesDir, "downloads"),
        com.xnotes.platform.BackgroundDownloadManager.downloadsDir(context),
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
    )
    val found = LinkedHashMap<String, LocalVideoItem>()
    for (dir in dirs) {
        if (!dir.exists() || !dir.isDirectory || !dir.canRead()) continue
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.forEach { file ->
            if (file.isFile && file.extension.lowercase(Locale.ROOT) in VIDEO_EXTENSIONS) {
                val key = file.absolutePath
                if (!found.containsKey(key)) {
                    found[key] = LocalVideoItem(
                        uri = Uri.fromFile(file),
                        title = file.name,
                        subtitle = "${formatFileSize(file.length())} • ${dir.name}",
                    )
                }
            }
        }
    }
    return found.values.toList()
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    if (uri.scheme == "file") {
        return uri.lastPathSegment ?: "Video"
    }
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return c.getString(idx)
            }
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "Downloaded Video"
}

private fun formatFileSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.ROOT, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.ROOT, "%.1f MB", mb)
    return String.format(Locale.ROOT, "%.2f GB", mb / 1024.0)
}

private fun formatDuration(ms: Long): String {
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

@Composable
internal fun NewPipeVideoPlayerTab(editor: Editor) {
    val context = LocalContext.current
    val palette = LocalPalette.current
    val textColor = palette.text.toComposeColor()
    val subtleColor = palette.textDim.toComposeColor()
    val surfaceColor = palette.surface.toComposeColor()
    val accentColor = palette.accent.toComposeColor()
    val onAccentColor = palette.onAccent.toComposeColor()

    var activeVideo by remember { mutableStateOf<LocalVideoItem?>(null) }
    var recentVideos by remember { mutableStateOf(loadRecentVideos(context)) }
    var scannedVideos by remember { mutableStateOf(scanDownloadedVideos(context)) }
    var showBrowser by remember { mutableStateOf(false) }
    var showStreamDialog by remember { mutableStateOf(false) }
    var streamUrl by remember { mutableStateOf("") }
    var streamError by remember { mutableStateOf<String?>(null) }
    val treeUri = editor.browseRoot
    val rootFolderId = remember(treeUri) {
        treeUri?.let { runCatching { editor.browseRootDocId(it) }.getOrNull() }
    }
    var folderStack by remember(treeUri) { mutableStateOf(emptyList<Pair<String, String>>()) }
    val currentFolderId = folderStack.lastOrNull()?.first ?: rootFolderId
    var browserEntries by remember { mutableStateOf<List<VideoBrowserEntry>>(emptyList()) }
    var browserLoading by remember { mutableStateOf(false) }

    LaunchedEffect(treeUri, currentFolderId, showBrowser) {
        val tree = treeUri
        val folder = currentFolderId
        browserLoading = showBrowser && tree != null && folder != null
        browserEntries = if (showBrowser && tree != null && folder != null) {
            withContext(Dispatchers.IO) { listVideoBrowserEntries(context, tree, folder) }
        } else {
            emptyList()
        }
        browserLoading = false
    }

    val current = activeVideo
    if (current != null) {
        NativeNewPipePlayer(
            video = current,
            destinationTreeUri = treeUri,
            onClose = { activeVideo = null },
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Offline Video Player",
                    color = textColor,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Local video files and direct HTTP or HLS stream URLs",
                    color = subtleColor,
                    fontSize = 12.sp,
                )
            }
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = { showBrowser = true },
                colors = ButtonDefaults.buttonColors(
                    containerColor = accentColor,
                    contentColor = onAccentColor,
                ),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text("Browse", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
            Text(
                "Stream URL", color = accentColor, fontSize = 13.sp,
                modifier = Modifier.clickable { showStreamDialog = true }.padding(horizontal = 6.dp, vertical = 10.dp),
            )
        }

        val combined = remember(recentVideos, scannedVideos) {
            val seen = HashSet<String>()
            buildList {
                recentVideos.forEach {
                    if (seen.add(it.uri.toString())) add(it)
                }
                scannedVideos.forEach {
                    if (seen.add(it.uri.toString())) add(it)
                }
            }
        }

        if (showBrowser) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (folderStack.isEmpty()) "‹ Back" else "‹ Parent folder",
                        color = accentColor,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable {
                            if (folderStack.isEmpty()) showBrowser = false
                            else folderStack = folderStack.dropLast(1)
                        }.padding(8.dp),
                    )
                    Text(
                        text = folderStack.lastOrNull()?.second ?: "Video files",
                        color = textColor,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    )
                    Text(
                        text = "Recent",
                        color = accentColor,
                        fontSize = 13.sp,
                        modifier = Modifier.clickable { showBrowser = false }.padding(8.dp),
                    )
                }

                if (treeUri == null || rootFolderId == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            "Choose a folder in the app's File area first. Its videos will appear here in the built-in browser.",
                            color = subtleColor,
                            fontSize = 14.sp,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                } else if (browserLoading) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("Looking for videos…", color = subtleColor)
                    }
                } else if (browserEntries.isEmpty()) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text("No videos or folders in this location.", color = subtleColor)
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(browserEntries, key = { it.documentId }) { entry ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(surfaceColor)
                                    .clickable {
                                        if (entry.isDirectory) {
                                            folderStack = folderStack + (entry.documentId to entry.name)
                                        } else {
                                            val uri = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                                                Uri.parse(treeUri), entry.documentId,
                                            )
                                            val item = LocalVideoItem(
                                                uri = uri,
                                                title = entry.name,
                                                subtitle = if (entry.size > 0) "${formatFileSize(entry.size)} · In-app browser" else "In-app browser",
                                            )
                                            saveRecentVideo(context, item)
                                            recentVideos = loadRecentVideos(context)
                                            activeVideo = item
                                            showBrowser = false
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (entry.isDirectory) "📁" else "▶",
                                    color = accentColor,
                                    fontSize = 18.sp,
                                    modifier = Modifier.padding(end = 12.dp),
                                )
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = entry.name,
                                        color = textColor,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = if (entry.isDirectory) "Folder" else if (entry.size > 0) formatFileSize(entry.size) else entry.mimeType ?: "Video",
                                        color = subtleColor,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else if (combined.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(14.dp))
                    .background(surfaceColor),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.padding(24.dp),
                ) {
                    Text(
                        text = "No downloaded videos found yet",
                        color = textColor,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Use Stream URL for direct web streams, or Browse for the app folder and PW downloads.",
                        color = subtleColor,
                        fontSize = 13.sp,
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(combined, key = { it.uri.toString() }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(surfaceColor)
                            .clickable {
                                saveRecentVideo(context, item)
                                recentVideos = loadRecentVideos(context)
                                activeVideo = item
                            }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(accentColor.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("▶", color = accentColor, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                color = textColor,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = item.subtitle,
                                color = subtleColor,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }

    if (showStreamDialog) {
        AlertDialog(
            onDismissRequest = { showStreamDialog = false; streamError = null },
            title = { Text("Play a video stream") },
            text = {
                Column {
                    OutlinedTextField(
                        value = streamUrl,
                        onValueChange = { streamUrl = it; streamError = null },
                        singleLine = true,
                        label = { Text("HTTP, HTTPS, or HLS URL") },
                        placeholder = { Text("https://example.com/video.m3u8") },
                    )
                    streamError?.let { Text(it, color = palette.danger.toComposeColor(), fontSize = 12.sp) }
                    Text("Playback depends on the Android device's supported codecs and stream format.", color = subtleColor, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = streamUrl.trim()
                    val scheme = runCatching { Uri.parse(target).scheme?.lowercase(Locale.ROOT) }.getOrNull()
                    if (scheme !in setOf("http", "https")) {
                        streamError = "Enter a valid HTTP or HTTPS video URL."
                    } else {
                        val title = Uri.parse(target).lastPathSegment?.substringAfterLast('/')?.ifBlank { null } ?: "Network stream"
                        val item = LocalVideoItem(Uri.parse(target), title, target)
                        saveRecentVideo(context, item)
                        recentVideos = loadRecentVideos(context)
                        activeVideo = item
                        showStreamDialog = false
                    }
                }) { Text("Play") }
            },
            dismissButton = { TextButton(onClick = { showStreamDialog = false; streamError = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun NativeNewPipePlayer(
    video: LocalVideoItem,
    destinationTreeUri: String?,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val audioManager = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val maxVolume = remember { audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }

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
    var resizeMode by remember { mutableStateOf(VideoResizeMode.FIT) }
    var playbackSpeed by remember { mutableStateOf(1.0) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var trackedDownloadId by remember(video.uri) { mutableStateOf<String?>(null) }
    val downloadItems by com.xnotes.platform.BackgroundDownloadManager.items.collectAsState()

    LaunchedEffect(trackedDownloadId, downloadItems) {
        val id = trackedDownloadId ?: return@LaunchedEffect
        val item = downloadItems.firstOrNull { it.id == id } ?: return@LaunchedEffect
        when (item.status) {
            com.xnotes.platform.DownloadStatus.DONE -> {
                Toast.makeText(context, "Saved ${item.fileName} to the selected folder.", Toast.LENGTH_LONG).show()
                trackedDownloadId = null
            }
            com.xnotes.platform.DownloadStatus.FAILED -> {
                Toast.makeText(context, "Download failed: ${item.error ?: "unknown error"}", Toast.LENGTH_LONG).show()
                trackedDownloadId = null
            }
            else -> Unit
        }
    }

    // Gesture HUD state
    var seekHudText by remember { mutableStateOf<String?>(null) }
    var hudLabel by remember { mutableStateOf<String?>(null) }
    var hudPercent by remember { mutableFloatStateOf(0f) }
    var currentBrightness by remember {
        mutableFloatStateOf(
            activity?.window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: 0.5f,
        )
    }

    // Auto-hide controls while playing
    LaunchedEffect(showControls, isPlaying, isLocked) {
        if (showControls && isPlaying && !isLocked) {
            delay(3500)
            showControls = false
        }
    }

    // Auto-hide seek HUD
    LaunchedEffect(seekHudText) {
        if (seekHudText != null) {
            delay(800)
            seekHudText = null
        }
    }

    // Auto-hide volume/brightness HUD
    LaunchedEffect(hudLabel, hudPercent) {
        if (hudLabel != null) {
            delay(900)
            hudLabel = null
        }
    }

    // Poll playback position
    LaunchedEffect(isPrepared, isPlaying, mediaPlayer) {
        while (isPrepared) {
            val mp = mediaPlayer
            if (mp != null) {
                runCatching {
                    positionMs = mp.currentPosition.toLong()
                    isPlaying = mp.isPlaying
                }
            }
            delay(250)
        }
    }

    // Restore original window brightness and release MediaPlayer on dispose
    val initialBrightness = remember { activity?.window?.attributes?.screenBrightness ?: -1f }
    DisposableEffect(video.uri) {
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

    fun applySpeed(speed: Double) {
        if (!speed.isFinite() || speed <= 0.0) return
        playbackSpeed = speed
        val mp = mediaPlayer ?: return
        if (!isPrepared) return
        val playerSpeed = speed.toFloat()
        if (!playerSpeed.isFinite() || playerSpeed <= 0f) {
            errorMessage = "The device cannot represent ${speed}x playback speed."
            return
        }
        runCatching {
            val params: PlaybackParams = mp.playbackParams
            params.speed = playerSpeed
            mp.playbackParams = params
        }.onFailure {
            errorMessage = "This device cannot apply ${speed}x playback speed to this stream."
        }
    }

    fun adjustSpeed(delta: Double) {
        val adjusted = (playbackSpeed + delta).coerceAtLeast(0.2)
        applySpeed(kotlin.math.round(adjusted * 10.0) / 10.0)
    }

    fun downloadCurrentVideo() {
        val source = video.uri.toString()
        val scheme = video.uri.scheme?.lowercase(Locale.ROOT)
        if (scheme !in setOf("http", "https")) {
            Toast.makeText(context, "This video is already a local file.", Toast.LENGTH_SHORT).show()
            return
        }
        val selectedFolder = destinationTreeUri?.takeIf { it.isNotBlank() }
        if (selectedFolder == null) {
            Toast.makeText(context, "Choose a download folder on the Home tab first.", Toast.LENGTH_LONG).show()
            return
        }
        val fileName = android.webkit.URLUtil.guessFileName(source, null, null).ifBlank { video.title }
        trackedDownloadId = com.xnotes.platform.BackgroundDownloadManager.enqueueUrl(
            context = context,
            url = source,
            suggestedFileName = fileName,
            headers = mapOf("Accept" to "video/*,application/octet-stream,*/*;q=0.8"),
            cookies = android.webkit.CookieManager.getInstance().getCookie(source),
            userAgent = android.webkit.WebSettings.getDefaultUserAgent(context),
            mimeType = java.net.URLConnection.guessContentTypeFromName(fileName),
            destinationTreeUri = selectedFolder,
        )
        Toast.makeText(context, "Download requested. Saving to the selected folder…", Toast.LENGTH_SHORT).show()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black)
            .pointerInput(isLocked) {
                detectTapGestures(
                    onTap = {
                        if (!isLocked) showControls = !showControls
                    },
                    onDoubleTap = { offset ->
                        if (isLocked) return@detectTapGestures
                        if (offset.x < size.width / 2f) {
                            seekBy(-10_000L)
                        } else {
                            seekBy(10_000L)
                        }
                    },
                )
            }
            .pointerInput(isLocked) {
                detectVerticalDragGestures { change, dragAmount ->
                    if (isLocked) return@detectVerticalDragGestures
                    change.consume()
                    val delta = -dragAmount / size.height.coerceAtLeast(1)
                    if (change.position.x < size.width / 2f) {
                        // Left half: Brightness
                        currentBrightness = (currentBrightness + delta).coerceIn(0.05f, 1.0f)
                        activity?.window?.let { win ->
                            val lp = win.attributes
                            lp.screenBrightness = currentBrightness
                            win.attributes = lp
                        }
                        hudLabel = "Brightness"
                        hudPercent = currentBrightness
                    } else {
                        // Right half: Volume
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
        // Video Surface
        val ratio = (videoWidth.toFloat() / videoHeight.coerceAtLeast(1).toFloat()).coerceIn(0.4f, 3.0f)
        val surfaceModifier = when (resizeMode) {
            VideoResizeMode.FIT -> Modifier.fillMaxWidth().aspectRatio(ratio)
            VideoResizeMode.FILL -> Modifier.fillMaxSize()
            VideoResizeMode.ZOOM -> Modifier.fillMaxHeight().aspectRatio(ratio)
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
                                        setDataSource(ctx, video.uri)
                                        setDisplay(holder)
                                        setOnPreparedListener { prepared ->
                                            videoWidth = prepared.videoWidth.coerceAtLeast(1)
                                            videoHeight = prepared.videoHeight.coerceAtLeast(1)
                                            durationMs = prepared.duration.toLong().coerceAtLeast(0L)
                                            isPrepared = true
                                            prepared.isLooping = isLooping
                                            prepared.start()
                                            if (playbackSpeed != 1.0) {
                                                runCatching {
                                                    val params = prepared.playbackParams
                                                    params.speed = playbackSpeed.toFloat()
                                                    prepared.playbackParams = params
                                                }.onFailure {
                                                    errorMessage = "This device cannot apply ${playbackSpeed}x playback speed to this stream."
                                                }
                                            }
                                            isPlaying = true
                                        }
                                        setOnCompletionListener {
                                            if (!isLooping) {
                                                isPlaying = false
                                                showControls = true
                                            }
                                        }
                                        setOnErrorListener { _, what, extra ->
                                            errorMessage = "Playback error ($what/$extra)"
                                            true
                                        }
                                        prepareAsync()
                                    }
                                    mediaPlayer = mp
                                }.onFailure { err ->
                                    errorMessage = err.message ?: "Unable to open video"
                                }
                            }

                            override fun surfaceChanged(
                                holder: SurfaceHolder,
                                format: Int,
                                width: Int,
                                height: Int,
                            ) = Unit

                            override fun surfaceDestroyed(holder: SurfaceHolder) {
                                runCatching { mediaPlayer?.setDisplay(null) }
                            }
                        },
                    )
                }
            },
        )

        // Error overlay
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
                Button(onClick = onClose) { Text("Back") }
            }
        }

        // Double-tap seek HUD
        AnimatedVisibility(visible = seekHudText != null, enter = fadeIn(), exit = fadeOut()) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color(0xAA000000))
                    .padding(horizontal = 20.dp, vertical = 10.dp),
            ) {
                Text(
                    text = seekHudText.orEmpty(),
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        // Volume / Brightness HUD
        AnimatedVisibility(visible = hudLabel != null, enter = fadeIn(), exit = fadeOut()) {
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xAA000000))
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = "${hudLabel.orEmpty()} ${(hudPercent * 100).toInt()}%",
                    color = Color.White,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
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
                            .background(Color(0xFFE53935)),
                    )
                }
            }
        }

        // Locked pill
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

        // Full NewPipe-style overlay controls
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
                            colors = listOf(
                                Color(0xBB000000),
                                Color(0x33000000),
                                Color(0xCC000000),
                            ),
                        ),
                    ),
            ) {
                // Top bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerPillButton("←") { onClose() }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = video.title,
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(6.dp))
                    PlayerPillButton(resizeMode.label) {
                        val all = VideoResizeMode.entries
                        resizeMode = all[(resizeMode.ordinal + 1) % all.size]
                    }
                    Spacer(Modifier.width(6.dp))
                    PlayerPillButton(if (isLooping) "Loop: On" else "Loop") {
                        isLooping = !isLooping
                        mediaPlayer?.isLooping = isLooping
                    }
                    Spacer(Modifier.width(6.dp))
                    PlayerPillButton("Lock") {
                        isLocked = true
                        showControls = false
                    }
                }

                // Center transport controls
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
                            .background(Color(0xFFE53935))
                            .clickable { togglePlayPause() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (isPlaying) "❚❚" else "▶",
                            color = Color.White,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                        )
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

                // Bottom seekbar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    val maxDur = durationMs.coerceAtLeast(1L).toFloat()
                    Slider(
                        value = positionMs.coerceIn(0L, durationMs.coerceAtLeast(1L)).toFloat(),
                        onValueChange = { newVal ->
                            positionMs = newVal.toLong()
                        },
                        onValueChangeFinished = {
                            if (isPrepared) {
                                mediaPlayer?.seekTo(positionMs.toInt())
                            }
                        },
                        valueRange = 0f..maxDur,
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFFE53935),
                            activeTrackColor = Color(0xFFE53935),
                            inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                        ),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(formatDuration(positionMs), color = Color.White, fontSize = 12.sp)
                        Spacer(Modifier.width(6.dp))
                        Text(formatDuration(durationMs), color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp)
                        Spacer(Modifier.weight(1f))
                        PlayerPillButton("▼") { adjustSpeed(-0.2) }
                        Spacer(Modifier.width(4.dp))
                        PlayerPillButton("▲") { adjustSpeed(0.2) }
                        if (video.uri.scheme?.lowercase(Locale.ROOT) in setOf("http", "https")) {
                            Spacer(Modifier.width(4.dp))
                            PlayerPillButton("↓ Download") { downloadCurrentVideo() }
                        }
                        Spacer(Modifier.width(4.dp))
                        Box {
                            PlayerPillButton("${String.format(Locale.US, "%.1f", playbackSpeed)}x") { showSpeedMenu = true }
                            DropdownMenu(
                                expanded = showSpeedMenu,
                                onDismissRequest = { showSpeedMenu = false },
                            ) {
                                PLAYBACK_SPEEDS.forEach { spd ->
                                    DropdownMenuItem(
                                        text = { Text("${spd}x") },
                                        onClick = {
                                            applySpeed(spd.toDouble())
                                            showSpeedMenu = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlayerPillButton(
    label: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x88000000))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
