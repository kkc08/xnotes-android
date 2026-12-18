package com.xnotes.ui

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebChromeClient
import android.webkit.ValueCallback
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.xnotes.platform.BackgroundDownloadManager
import com.xnotes.platform.DownloadItem
import com.xnotes.platform.DownloadStatus
import com.xnotes.platform.GitHubPdfImporter
import com.xnotes.platform.RepoPdfListing
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.launch

internal enum class RepoImportTab { GITHUB, WEB, PW, STUDY_TUBE, VIDEO_PLAYER, DOWNLOADS }

private const val ANNAS_ARCHIVE_URL = "https://annas-archive.is/"
private val ALLOWED_BROWSE_HOSTS = listOf("annas-archive.is")

private fun isAllowedBrowseHost(host: String?): Boolean {
    val h = host?.lowercase() ?: return false
    return ALLOWED_BROWSE_HOSTS.any { allowed -> h == allowed || h.endsWith(".$allowed") }
}

private fun looksLikeDownloadUrl(url: String): Boolean {
    val lower = url.lowercase().substringBefore('?')
    return lower.endsWith(".pdf") ||
        lower.endsWith(".epub") ||
        lower.endsWith(".djvu") ||
        lower.endsWith(".zip") ||
        lower.contains("/download/") ||
        lower.contains("/d3/") ||
        lower.contains("dl.php") ||
        lower.contains("fast_download") ||
        lower.contains("slow_download")
}

/** Hidden section (opened by tapping "Notepad" 3 times) for GitHub PDF import, web/PW browsing, and Downloads. */
@Composable
internal fun RepoImportPane(
    editor: Editor,
    onBack: () -> Unit,
    initialTab: RepoImportTab = RepoImportTab.GITHUB,
    onFullscreenChanged: (Boolean) -> Unit = {},
) {
    val palette = LocalPalette.current
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }
    var pwFullscreen by remember { mutableStateOf(false) }
    val downloads by BackgroundDownloadManager.items.collectAsState()

    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val accentColor = palette.accent.toComposeColor()
    val onAccentColor = palette.onAccent.toComposeColor()

    Column(Modifier.fillMaxSize()) {
        if (!pwFullscreen) {
            // Top bar with Back, Title, and top-right DownloadStatusPill
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(XnotesIcons.prev, contentDescription = "Back", tint = textColor, modifier = Modifier.size(24.dp))
                }
                Spacer(Modifier.width(4.dp))
                Text("PDF Importer", color = textColor, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                Spacer(Modifier.weight(1f))
                DownloadStatusPill(
                    onClick = { activeTab = RepoImportTab.DOWNLOADS },
                    modifier = Modifier.padding(end = 8.dp),
                )
            }

            // Hidden app tools: GitHub PDF import, Anna's Archive, PW, and in-app downloads.
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val doneCount = downloads.count { it.status == DownloadStatus.DONE }
                val activeCount = downloads.count { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
                val dlLabel = when {
                    activeCount > 0 -> "Downloads ($activeCount)"
                    doneCount > 0 -> "Downloads ($doneCount)"
                    else -> "Downloads"
                }
                TabChip("GitHub", activeTab == RepoImportTab.GITHUB, accentColor, onAccentColor, textColor, palette.surface.toComposeColor()) {
                    activeTab = RepoImportTab.GITHUB
                }
                TabChip("Pull from Web", activeTab == RepoImportTab.WEB, accentColor, onAccentColor, textColor, palette.surface.toComposeColor()) {
                    activeTab = RepoImportTab.WEB
                }
                TabChip("PW", activeTab == RepoImportTab.PW, accentColor, onAccentColor, textColor, palette.surface.toComposeColor()) {
                    activeTab = RepoImportTab.PW
                }
                TabChip("Study Tube", activeTab == RepoImportTab.STUDY_TUBE, accentColor, onAccentColor, textColor, palette.surface.toComposeColor()) {
                    activeTab = RepoImportTab.STUDY_TUBE
                }
                TabChip("Video Player", activeTab == RepoImportTab.VIDEO_PLAYER, accentColor, onAccentColor, textColor, palette.surface.toComposeColor()) {
                    activeTab = RepoImportTab.VIDEO_PLAYER
                }
                TabChip(dlLabel, activeTab == RepoImportTab.DOWNLOADS, accentColor, onAccentColor, textColor, palette.surface.toComposeColor()) {
                    activeTab = RepoImportTab.DOWNLOADS
                }
            }
        }

        if (!pwFullscreen) Spacer(Modifier.height(6.dp))

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (activeTab) {
                RepoImportTab.GITHUB -> GitHubTab(
                    onDownloadsStarted = { activeTab = RepoImportTab.DOWNLOADS },
                )
                RepoImportTab.WEB -> PullFromWebTab(
                    onDownloadStarted = { /* stays in web view; top-right pill shows live progress */ },
                )
                RepoImportTab.PW -> PWBrowserTab(
                    onDownloads = { activeTab = RepoImportTab.DOWNLOADS },
                    onFullscreenChanged = {
                        pwFullscreen = it
                        onFullscreenChanged(it)
                    },
                )
                RepoImportTab.STUDY_TUBE -> StudyTubeTab()
                RepoImportTab.VIDEO_PLAYER -> NewPipeVideoPlayerTab(editor)
                RepoImportTab.DOWNLOADS -> DownloadsTab(
                    editor = editor,
                    downloads = downloads,
                    onImported = onBack,
                )
            }
        }
    }
}

@Composable
private fun TabChip(
    label: String,
    selected: Boolean,
    accent: androidx.compose.ui.graphics.Color,
    onAccent: androidx.compose.ui.graphics.Color,
    text: androidx.compose.ui.graphics.Color,
    surface: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) accent else surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (selected) onAccent else text,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    }
}

private const val QUICK_REPO_JEE = "https://github.com/rishabnayakai28/IIT-JEE-Materials"

@Composable
private fun GitHubTab(
    onDownloadsStarted: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var repoInput by remember { mutableStateOf("") }
    var panToken by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }

    var scanning by remember { mutableStateOf(false) }
    var queuing by remember { mutableStateOf(false) }
    var listing by remember { mutableStateOf<RepoPdfListing?>(null) }
    var currentFolder by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }
    var selectedPaths by remember { mutableStateOf<Set<String>>(emptySet()) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val accentColor = palette.accent.toComposeColor()
    val onAccentColor = palette.onAccent.toComposeColor()
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = textColor,
        unfocusedTextColor = textColor,
        focusedBorderColor = accentColor,
        unfocusedBorderColor = palette.border.toComposeColor(),
        focusedLabelColor = accentColor,
        unfocusedLabelColor = dimColor,
        cursorColor = accentColor,
    )

    fun startScan(targetRepo: String) {
        if (targetRepo.isBlank() || scanning) return
        errorText = null
        statusText = "Scanning repository…"
        scanning = true
        listing = null
        currentFolder = ""
        searchQuery = ""
        selectedPaths = emptySet()
        scope.launch {
            try {
                val res = GitHubPdfImporter.listPdfs(targetRepo, panToken)
                listing = res
                statusText = "Found ${res.paths.size} PDF(s) in ${res.owner}/${res.repo} (${res.branch})."
            } catch (e: Exception) {
                errorText = e.message ?: "Failed to scan repository."
                statusText = null
            } finally {
                scanning = false
            }
        }
    }

    // Compute immediate subfolders and files in currentFolder (or search results if searching)
    val folderEntries = remember(listing, currentFolder, searchQuery) {
        val paths = listing?.paths ?: return@remember Pair<List<Pair<String, List<String>>>, List<String>>(emptyList(), emptyList())
        val q = searchQuery.trim().lowercase()
        if (q.isNotEmpty()) {
            val matchedFiles = paths.filter { it.lowercase().contains(q) }
            return@remember Pair(emptyList<Pair<String, List<String>>>(), matchedFiles)
        }
        val prefix = if (currentFolder.isEmpty()) "" else "$currentFolder/"
        val subFolders = linkedMapOf<String, MutableList<String>>()
        val files = mutableListOf<String>()
        for (p in paths) {
            if (!p.startsWith(prefix)) continue
            val rest = p.removePrefix(prefix)
            val slash = rest.indexOf('/')
            if (slash > 0) {
                val dirName = rest.substring(0, slash)
                subFolders.getOrPut(dirName) { mutableListOf() }.add(p)
            } else {
                files.add(p)
            }
        }
        val sortedDirs = subFolders.entries.sortedBy { it.key.lowercase() }.map { it.key to it.value.toList() }
        val sortedFiles = files.sortedBy { it.lowercase() }
        Pair(sortedDirs, sortedFiles)
    }

    val subFolders = folderEntries.first
    val directFiles = folderEntries.second

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "header_inputs") {
            Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = repoInput,
                    onValueChange = { repoInput = it; errorText = null },
                    label = { Text("Repository (owner/repo or URL)") },
                    placeholder = { Text("e.g. username/my-pdfs", color = dimColor) },
                    singleLine = true,
                    enabled = !scanning && !queuing,
                    colors = fieldColors,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth(),
                )

                // Quick-pick repository chip
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Quick:", color = dimColor, fontSize = 12.sp)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(palette.surface.toComposeColor())
                            .border(1.dp, accentColor, RoundedCornerShape(8.dp))
                            .clickable(enabled = !scanning && !queuing) {
                                repoInput = QUICK_REPO_JEE
                                startScan(QUICK_REPO_JEE)
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        Text("IIT-JEE-Materials", color = accentColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                OutlinedTextField(
                    value = panToken,
                    onValueChange = { panToken = it; errorText = null },
                    label = { Text("PAN / Personal Access Token (optional for public)") },
                    placeholder = { Text("ghp_… or github_pat_…", color = dimColor) },
                    singleLine = true,
                    enabled = !scanning && !queuing,
                    colors = fieldColors,
                    visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { showToken = !showToken }) {
                            Icon(XnotesIcons.eye, contentDescription = "Toggle token", tint = dimColor, modifier = Modifier.size(20.dp))
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )

                Button(
                    onClick = { startScan(repoInput) },
                    enabled = !scanning && !queuing && repoInput.isNotBlank(),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                ) {
                    Text(if (scanning) "Scanning…" else "Scan Repository", fontWeight = FontWeight.SemiBold)
                }

                if (scanning || queuing) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = accentColor)
                }
                statusText?.let { Text(it, color = accentColor, fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                errorText?.let { Text(it, color = palette.danger.toComposeColor(), fontSize = 13.sp) }
            }
        }

        if (listing != null) {
            item(key = "browser_controls") {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Quick search inside repo
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Quick search PDFs in repo…", color = dimColor, fontSize = 13.sp) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // Folder breadcrumb + Back button (when not searching)
                    if (searchQuery.isBlank()) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.surface.toComposeColor())
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (currentFolder.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        currentFolder = currentFolder.substringBeforeLast('/', "")
                                    },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(XnotesIcons.prev, contentDescription = "Up", tint = accentColor, modifier = Modifier.size(18.dp))
                                }
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(
                                text = if (currentFolder.isEmpty()) "Root" else "Root / $currentFolder",
                                color = textColor,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }

                    // Selection summary + Download Selected button
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            "Selected: ${selectedPaths.size}",
                            color = textColor,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                val inView = directFiles + subFolders.flatMap { it.second }
                                selectedPaths = selectedPaths + inView
                            }) {
                                Text("Select folder", color = accentColor, fontSize = 12.sp)
                            }
                            if (selectedPaths.isNotEmpty()) {
                                TextButton(onClick = { selectedPaths = emptySet() }) {
                                    Text("Clear", color = dimColor, fontSize = 12.sp)
                                }
                            }
                        }
                    }

                    if (selectedPaths.isNotEmpty()) {
                        Button(
                            onClick = {
                                val res = listing ?: return@Button
                                val chosen = selectedPaths.toList()
                                queuing = true
                                statusText = "Starting background download for ${chosen.size} PDF(s)…"
                                scope.launch {
                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        GitHubPdfImporter.enqueueSelected(context, res, chosen, panToken)
                                    }
                                    queuing = false
                                    selectedPaths = emptySet()
                                    onDownloadsStarted()
                                }
                            },
                            enabled = !queuing,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                            modifier = Modifier.fillMaxWidth().height(44.dp),
                        ) {
                            Icon(XnotesIcons.importDoc, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Download Selected (${selectedPaths.size})", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            // Subfolders in current directory
            items(subFolders, key = { "dir:${currentFolder}/${it.first}" }) { (dirName, dirPdfs) ->
                val allChecked = dirPdfs.isNotEmpty() && dirPdfs.all { it in selectedPaths }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.surface.toComposeColor())
                        .border(1.dp, palette.border.toComposeColor(), RoundedCornerShape(10.dp))
                        .clickable {
                            currentFolder = if (currentFolder.isEmpty()) dirName else "$currentFolder/$dirName"
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = allChecked,
                        onCheckedChange = { c ->
                            selectedPaths = if (c) selectedPaths + dirPdfs else selectedPaths - dirPdfs.toSet()
                        },
                    )
                    Icon(XnotesIcons.folder, contentDescription = null, tint = accentColor, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(dirName, color = textColor, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${dirPdfs.size} PDF(s)", color = dimColor, fontSize = 11.sp)
                    }
                }
            }

            // PDF files in current directory (or matching search)
            items(directFiles, key = { "file:$it" }) { path ->
                val checked = path in selectedPaths
                val fileName = path.substringAfterLast('/')
                val parentPath = path.substringBeforeLast('/', "")
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.surface.toComposeColor())
                        .border(1.dp, palette.border.toComposeColor(), RoundedCornerShape(10.dp))
                        .clickable {
                            selectedPaths = if (checked) selectedPaths - path else selectedPaths + path
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { c ->
                            selectedPaths = if (c) selectedPaths + path else selectedPaths - path
                        },
                    )
                    Icon(XnotesIcons.pdfFile, contentDescription = null, tint = dimColor, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(fileName, color = textColor, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (searchQuery.isNotBlank() && parentPath.isNotEmpty()) {
                            Text(parentPath, color = dimColor, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            item(key = "bottom_spacer") { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PullFromWebTab(
    onDownloadStarted: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentUrl by remember { mutableStateOf(ANNAS_ARCHIVE_URL) }
    var bannerMsg by remember { mutableStateOf<String?>(null) }

    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val accentColor = palette.accent.toComposeColor()
    val onAccentColor = palette.onAccent.toComposeColor()

    Column(Modifier.fillMaxSize()) {
        // Site bar: Anna's Archive | Back
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TabChip("Anna's Archive", true, accentColor, onAccentColor, textColor, palette.surface.toComposeColor()) {
                bannerMsg = null
                currentUrl = ANNAS_ARCHIVE_URL
                webViewRef?.loadUrl(ANNAS_ARCHIVE_URL)
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = { if (webViewRef?.canGoBack() == true) webViewRef?.goBack() }) {
                Icon(XnotesIcons.prev, contentDescription = "Back", tint = textColor, modifier = Modifier.size(20.dp))
            }
        }

        bannerMsg?.let { msg ->
            Text(
                text = msg,
                color = accentColor,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surface.toComposeColor())
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }

        AndroidView(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val uri = request?.url ?: return false
                            val urlStr = uri.toString()
                            if (isAllowedBrowseHost(uri.host)) {
                                currentUrl = urlStr
                                bannerMsg = null
                                return false
                            }
                            // Never block download links/domains: hand them to BackgroundDownloadManager!
                            if (looksLikeDownloadUrl(urlStr)) {
                                val cookies = CookieManager.getInstance().getCookie(urlStr)
                                val ua = view?.settings?.userAgentString
                                BackgroundDownloadManager.enqueueUrl(
                                    context = context,
                                    url = urlStr,
                                    cookies = cookies,
                                    userAgent = ua,
                                )
                                bannerMsg = "Background download started."
                                onDownloadStarted()
                                return true
                            }
                            bannerMsg = "Blocked: only annas-archive.is is allowed."
                            return true
                        }
                    }

                    setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
                        val cookies = CookieManager.getInstance().getCookie(url)
                        val guessed = URLUtil.guessFileName(url, contentDisposition, mimetype)
                        BackgroundDownloadManager.enqueueUrl(
                            context = context,
                            url = url,
                            suggestedFileName = guessed,
                            cookies = cookies,
                            userAgent = userAgent,
                            mimeType = mimetype,
                        )
                        bannerMsg = "Downloading $guessed in background…"
                        onDownloadStarted()
                    }

                    loadUrl(ANNAS_ARCHIVE_URL)
                    webViewRef = this
                }
            },
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PWBrowserTab(
    onDownloads: () -> Unit,
    onFullscreenChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var browser by remember { mutableStateOf<WebView?>(null) }
    var host by remember { mutableStateOf<FrameLayout?>(null) }
    var customView by remember { mutableStateOf<View?>(null) }
    var customViewCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }
    var downloadNotice by remember { mutableStateOf<String?>(null) }
    var pendingFileChooser by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        pendingFileChooser?.onReceiveValue(uris.takeIf { it.isNotEmpty() }?.toTypedArray() ?: emptyArray())
        pendingFileChooser = null
    }

    val dimColor = LocalPalette.current.textDim.toComposeColor()
    val accentColor = LocalPalette.current.accent.toComposeColor()
    val surface = LocalPalette.current.surface.toComposeColor()

    fun setFullscreen(value: Boolean) {
        fullscreen = value
        onFullscreenChanged(value)
    }

    fun closeCustomView() {
        customView?.let { view -> host?.removeView(view) }
        customView = null
        browser?.visibility = View.VISIBLE
        customViewCallback?.onCustomViewHidden()
        customViewCallback = null
        setFullscreen(false)
    }

    androidx.activity.compose.BackHandler(enabled = fullscreen) {
        if (customView != null) closeCustomView() else setFullscreen(false)
    }

    Column(Modifier.fillMaxSize().background(surface)) {
        if (!fullscreen) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                TextButton(onClick = { browser?.takeIf { it.canGoBack() }?.goBack() }, enabled = canGoBack) { Text("Back") }
                TextButton(onClick = { browser?.takeIf { it.canGoForward() }?.goForward() }, enabled = canGoForward) { Text("Forward") }
                TextButton(onClick = { browser?.reload() }) { Text("Reload") }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDownloads) { Text("Downloads") }
                TextButton(onClick = { setFullscreen(true) }) { Text("Fullscreen") }
            }
        }
        if (progress in 1..99 && !fullscreen) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth(), color = accentColor)
        }
        downloadNotice?.let { notice ->
            if (!fullscreen) Text(
                notice,
                color = dimColor,
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    FrameLayout(ctx).apply {
                        setBackgroundColor(AndroidColor.BLACK)
                        val container = this
                        val page = WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.javaScriptCanOpenWindowsAutomatically = true
                            settings.setSupportMultipleWindows(false)
                            settings.allowFileAccess = false
                            settings.allowContentAccess = true
                            settings.mediaPlaybackRequiresUserGesture = false
                            if (android.os.Build.VERSION.SDK_INT >= 26) settings.safeBrowsingEnabled = true
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val uri = request?.url ?: return false
                                    // Keep navigation inside Notepad for normal web pages, but never
                                    // hand javascript:, file:, or arbitrary intent: URLs to a WebView.
                                    return uri.scheme?.lowercase() !in setOf("http", "https")
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                    canGoBack = view?.canGoBack() == true
                                    canGoForward = view?.canGoForward() == true
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    canGoBack = view?.canGoBack() == true
                                    canGoForward = view?.canGoForward() == true
                                    progress = 100
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                    canGoBack = view?.canGoBack() == true
                                    canGoForward = view?.canGoForward() == true
                                }

                                override fun onShowFileChooser(
                                    webView: WebView?,
                                    filePathCallback: ValueCallback<Array<Uri>>?,
                                    fileChooserParams: FileChooserParams?,
                                ): Boolean {
                                    if (filePathCallback == null) return false
                                    pendingFileChooser?.onReceiveValue(null)
                                    pendingFileChooser = filePathCallback
                                    val acceptTypes = fileChooserParams?.acceptTypes
                                        ?.filter { it.isNotBlank() }
                                        ?.toTypedArray()
                                        ?.takeIf { it.isNotEmpty() } ?: arrayOf("*/*")
                                    filePicker.launch(acceptTypes)
                                    return true
                                }

                                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                                    val fullscreenView = view ?: return
                                    if (customView != null) {
                                        callback?.onCustomViewHidden()
                                        return
                                    }
                                    (fullscreenView.parent as? ViewGroup)?.removeView(fullscreenView)
                                    browser?.visibility = View.GONE
                                    container.addView(fullscreenView, FrameLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                    ))
                                    customView = fullscreenView
                                    customViewCallback = callback
                                    setFullscreen(true)
                                }

                                override fun onHideCustomView() {
                                    closeCustomView()
                                }
                            }
                            setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                                val scheme = runCatching { Uri.parse(url).scheme?.lowercase() }.getOrNull()
                                if (scheme !in setOf("http", "https")) {
                                    downloadNotice = "This download link cannot be opened safely."
                                    return@setDownloadListener
                                }
                                val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
                                BackgroundDownloadManager.enqueueUrl(
                                    context = context,
                                    url = url,
                                    suggestedFileName = fileName,
                                    cookies = CookieManager.getInstance().getCookie(url),
                                    userAgent = userAgent,
                                    mimeType = mimeType,
                                )
                                downloadNotice = "Saved to in-app Downloads: $fileName. Open Downloads to import it into Notepad."
                            }
                            loadUrl("https://pw.live/")
                        }
                        browser = page
                        host = container
                        addView(page, FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        ))
                    }
                },
                update = { frame ->
                    if (host !== frame) host = frame
                },
                onRelease = { frame ->
                    browser?.let { page ->
                        (page.parent as? ViewGroup)?.removeView(page)
                        page.stopLoading()
                        page.destroy()
                    }
                    browser = null
                    pendingFileChooser?.onReceiveValue(null)
                    pendingFileChooser = null
                    customView?.let(frame::removeView)
                    host = null
                    customView = null
                    customViewCallback?.onCustomViewHidden()
                    customViewCallback = null
                },
            )
            if (fullscreen && customView == null) {
                Button(
                    onClick = { setFullscreen(false) },
                    modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                ) { Text("Exit fullscreen", color = LocalPalette.current.onAccent.toComposeColor()) }
            }
        }
    }
}

@Composable
private fun DownloadsTab(
    editor: Editor,
    downloads: List<DownloadItem>,
    onImported: () -> Unit,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val accentColor = palette.accent.toComposeColor()
    val onAccentColor = palette.onAccent.toComposeColor()

    var renamingItem by remember { mutableStateOf<DownloadItem?>(null) }
    var renameText by remember { mutableStateOf("") }

    val doneItems = downloads.filter { it.status == DownloadStatus.DONE && it.file?.exists() == true }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        if (doneItems.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = {
                        if (editor.browseRoot == null) editor.useInternalStorage()
                        val imports = doneItems.mapNotNull { item ->
                            val f = item.file ?: return@mapNotNull null
                            BackgroundDownloadManager.markImported(item.id)
                            PendingImport(f.nameWithoutExtension, Uri.fromFile(f).toString())
                        }
                        if (imports.isNotEmpty()) {
                            editor.requestImports(imports)
                            onImported()
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Import All Done (${doneItems.size})", fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = { BackgroundDownloadManager.clearCompleted(context) },
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text("Clear", color = textColor)
                }
            }
        }

        if (downloads.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No downloads yet. Pull PDFs from GitHub or Web.", color = dimColor, fontSize = 14.sp)
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(downloads, key = { it.id }) { item ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(palette.surface.toComposeColor())
                            .border(1.dp, palette.border.toComposeColor(), RoundedCornerShape(12.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.fileName,
                                    color = textColor,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 14.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val subtitle = when (item.status) {
                                    DownloadStatus.QUEUED -> "Queued…"
                                    DownloadStatus.DOWNLOADING -> {
                                        val pct = item.progress?.let { "${(it * 100).toInt()}%" } ?: ""
                                        "Downloading $pct (${formatBytes(item.bytesDownloaded)})"
                                    }
                                    DownloadStatus.DONE -> if (item.imported) "Done · Imported (${formatBytes(item.bytesDownloaded)})" else "Done (${formatBytes(item.bytesDownloaded)})"
                                    DownloadStatus.FAILED -> "Failed: ${item.error ?: "error"}"
                                }
                                Text(
                                    subtitle,
                                    color = when (item.status) {
                                        DownloadStatus.DONE -> accentColor
                                        DownloadStatus.FAILED -> palette.danger.toComposeColor()
                                        else -> dimColor
                                    },
                                    fontSize = 12.sp,
                                )
                            }
                            IconButton(onClick = { BackgroundDownloadManager.deleteItem(context, item.id) }) {
                                Icon(XnotesIcons.trash, contentDescription = "Delete", tint = dimColor, modifier = Modifier.size(18.dp))
                            }
                        }

                        if (item.status == DownloadStatus.DOWNLOADING || item.status == DownloadStatus.QUEUED) {
                            val p = item.progress
                            if (p != null) {
                                LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth(), color = accentColor)
                            } else {
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = accentColor)
                            }
                        }

                        if (item.status == DownloadStatus.DONE && item.file?.exists() == true) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        renamingItem = item
                                        renameText = item.fileName
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                ) {
                                    Icon(XnotesIcons.edit, contentDescription = null, tint = textColor, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Rename", color = textColor, fontSize = 12.sp)
                                }
                                Button(
                                    onClick = {
                                        val f = item.file
                                        if (f != null && f.exists()) {
                                            if (editor.browseRoot == null) editor.useInternalStorage()
                                            BackgroundDownloadManager.markImported(item.id)
                                            editor.requestImports(
                                                listOf(PendingImport(f.nameWithoutExtension, Uri.fromFile(f).toString()))
                                            )
                                            onImported()
                                        }
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = onAccentColor),
                                ) {
                                    Icon(XnotesIcons.importDoc, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Import to Notepad", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    renamingItem?.let { item ->
        AlertDialog(
            onDismissRequest = { renamingItem = null },
            title = { Text("Rename file") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("File name") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        BackgroundDownloadManager.renameFile(item.id, renameText)
                        renamingItem = null
                    },
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingItem = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format("%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}
