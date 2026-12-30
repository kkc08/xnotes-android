package com.xnotes.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xnotes.R
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val EXAMSIDE_HOME_URL = "https://questions.examside.com/"
private const val EXAMSIDE_PREFS = "nitepad_examside"
private const val PREF_NIGHT_INVERT = "night_invert"
private const val PREF_TEXT_ZOOM = "text_zoom"
private const val DEFAULT_TEXT_ZOOM = 100
private const val MIN_TEXT_ZOOM = 70
private const val MAX_TEXT_ZOOM = 150
private const val TEXT_ZOOM_STEP = 10
private const val INVERT_STYLE_ID = "nitepad-examside-night"
private const val MAX_PDF_BYTES = 64L * 1024L * 1024L
private const val CACHE_MAX_AGE_MS = 60L * 60L * 1000L

/**
 * Holds a single live [WebView] for ExamSIDE so switching between the full-screen Home tab and the
 * split pane beside an open note preserves scroll position, filters and history without reloading.
 */
@Stable
class ExamSideSession(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(EXAMSIDE_PREFS, Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    var currentUrl by mutableStateOf(EXAMSIDE_HOME_URL)
        private set
    var title by mutableStateOf("")
        private set
    var progress by mutableIntStateOf(0)
        private set
    var loading by mutableStateOf(false)
        private set
    var canGoBack by mutableStateOf(false)
        private set
    var canGoForward by mutableStateOf(false)
        private set
    var errorText by mutableStateOf<String?>(null)
        private set
    var nightInvert by mutableStateOf(prefs.getBoolean(PREF_NIGHT_INVERT, false))
        private set
    var textZoom by mutableIntStateOf(
        prefs.getInt(PREF_TEXT_ZOOM, DEFAULT_TEXT_ZOOM).coerceIn(MIN_TEXT_ZOOM, MAX_TEXT_ZOOM),
    )
        private set
    var downloading by mutableStateOf(false)
        private set

    internal var onOpenExternal: ((String) -> Unit)? = null
    internal var onImportPdf: ((stem: String, uri: String) -> Unit)? = null
    internal var onMessage: ((String) -> Unit)? = null

    private var webView: WebView? = null
    private var hostToken = 0
    internal var viewGeneration by mutableIntStateOf(0)
        private set
    internal var webViewAlive by mutableStateOf(false)
        private set

    private var darkTheme = true
    private var bgArgb = 0xFF000000.toInt()

    internal fun syncTheme(isDark: Boolean, backgroundArgb: Int) {
        if (darkTheme == isDark && bgArgb == backgroundArgb) return
        darkTheme = isDark
        bgArgb = backgroundArgb
        webView?.let(::applyThemeTo)
    }

    /**
     * Returns the shared [WebView] (or a harmless placeholder [View] if Android System WebView is
     * missing or disabled), paired with a monotonic token so an outgoing slot's delayed [release]
     * cannot detach the view after a newer slot has claimed it.
     */
    internal fun acquire(context: Context): Pair<Int, View> {
        val wv = webView ?: runCatching { buildWebView(context) }.onFailure {
            loading = false
            progress = 0
            webViewAlive = false
            errorText = appContext.getString(R.string.webview_unavailable)
        }.getOrNull()?.also {
            webView = it
            webViewAlive = true
        } ?: return 0 to View(context)
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        wv.onResume()
        val token = ++hostToken
        return token to wv
    }

    internal fun release(token: Int) {
        if (token != 0 && hostToken == token) {
            val wv = webView ?: return
            (wv.parent as? ViewGroup)?.removeView(wv)
            // Halt Chromium JS timers & rendering immediately when ExamSIDE is closed/hidden.
            wv.onPause()
        }
    }

    fun onPause() {
        webView?.onPause()
    }

    fun onResume() {
        webView?.onResume()
    }

    fun goBack() {
        val wv = webView ?: return
        if (wv.canGoBack()) {
            errorText = null
            wv.goBack()
        }
    }

    fun goForward() {
        val wv = webView ?: return
        if (wv.canGoForward()) {
            errorText = null
            wv.goForward()
        }
    }

    fun reloadOrStop() {
        val wv = webView
        if (wv == null) {
            errorText = null
            viewGeneration++
            return
        }
        if (loading) {
            wv.stopLoading()
            loading = false
        } else {
            errorText = null
            if (wv.url.isNullOrBlank()) wv.loadUrl(currentUrl) else wv.reload()
        }
    }

    fun goHome() {
        errorText = null
        currentUrl = EXAMSIDE_HOME_URL
        webView?.loadUrl(EXAMSIDE_HOME_URL)
    }

    fun openUrl(url: String) {
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return
        if (!parsed.scheme.equals("https", ignoreCase = true) || !ExamSideUrl.isBrowseHost(parsed.host)) return
        errorText = null
        currentUrl = url
        webView?.loadUrl(url)
    }

    fun toggleNightInvert() {
        nightInvert = !nightInvert
        prefs.edit().putBoolean(PREF_NIGHT_INVERT, nightInvert).apply()
        webView?.let { wv ->
            applyThemeTo(wv)
            injectNightInvert(wv, nightInvert)
        }
    }

    fun adjustTextZoom(delta: Int) {
        val next = (textZoom + delta).coerceIn(MIN_TEXT_ZOOM, MAX_TEXT_ZOOM)
        if (next == textZoom) return
        textZoom = next
        prefs.edit().putInt(PREF_TEXT_ZOOM, next).apply()
        webView?.settings?.textZoom = next
    }

    fun resetTextZoom() {
        if (textZoom == DEFAULT_TEXT_ZOOM) return
        textZoom = DEFAULT_TEXT_ZOOM
        prefs.edit().putInt(PREF_TEXT_ZOOM, DEFAULT_TEXT_ZOOM).apply()
        webView?.settings?.textZoom = DEFAULT_TEXT_ZOOM
    }

    fun destroy() {
        scope.cancel()
        webView?.let { wv ->
            wv.stopLoading()
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.destroy()
        }
        webView = null
        webViewAlive = false
        onOpenExternal = null
        onImportPdf = null
        onMessage = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(context: Context): WebView {
        val wv = WebView(context)
        with(wv.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            setSupportZoom(true)
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
            setSupportMultipleWindows(false)
            textZoom = this@ExamSideSession.textZoom
        }
        applyThemeTo(wv)
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(wv, false)
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                return when (val decision = ExamSideUrl.classifyNavigation(url, request.isForMainFrame)) {
                    ExamSideNavigation.Allow -> false
                    ExamSideNavigation.Block -> true
                    is ExamSideNavigation.UpgradeHttps -> {
                        view?.loadUrl(decision.url)
                        true
                    }
                    is ExamSideNavigation.DownloadPdf -> {
                        handleDownload(decision.url, view?.settings?.userAgentString, null, "application/pdf")
                        true
                    }
                    is ExamSideNavigation.OpenExternal -> {
                        onOpenExternal?.invoke(decision.url)
                        true
                    }
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                loading = true
                progress = 10
                errorText = null
                if (!url.isNullOrBlank()) currentUrl = url
                syncNav(view)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                loading = false
                progress = 100
                if (!url.isNullOrBlank()) currentUrl = url
                view?.title?.takeIf { it.isNotBlank() && it != url }?.let { title = it }
                syncNav(view)
                if (view != null && nightInvert && errorText == null) {
                    injectNightInvert(view, true)
                }
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                if (!url.isNullOrBlank()) currentUrl = url
                view?.title?.takeIf { it.isNotBlank() && it != url }?.let { title = it }
                syncNav(view)
                if (view != null && nightInvert && errorText == null) {
                    injectNightInvert(view, true)
                }
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    loading = false
                    progress = 0
                    errorText = error?.description?.toString()?.takeIf { it.isNotBlank() } ?: ""
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                if (view === webView) {
                    webView = null
                    webViewAlive = false
                    loading = false
                    progress = 0
                    errorText = appContext.getString(R.string.webview_crashed)
                    (view?.parent as? ViewGroup)?.removeView(view)
                    runCatching { view?.destroy() }
                    hostToken++
                    viewGeneration++
                }
                return true
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress != progress && (loading || newProgress >= 100)) progress = newProgress
                if (newProgress >= 100 && loading) loading = false
            }

            override fun onReceivedTitle(view: WebView?, newTitle: String?) {
                if (!newTitle.isNullOrBlank()) title = newTitle
            }
        }

        wv.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            // A download that passed through onPageStarted may not receive onPageFinished.
            loading = false
            progress = 0
            handleDownload(url, userAgent, contentDisposition, mimeType)
        }

        wv.loadUrl(currentUrl)
        return wv
    }

    private fun applyThemeTo(wv: WebView) {
        wv.setBackgroundColor(bgArgb)
        // Disable Chromium's algorithmic darkening while the manual CSS invert filter is active
        // so the two cannot double-invert the page back to light.
        val autoDark = darkTheme && !nightInvert
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            wv.settings.isAlgorithmicDarkeningAllowed = autoDark
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            @Suppress("DEPRECATION")
            wv.settings.forceDark = if (autoDark) WebSettings.FORCE_DARK_ON else WebSettings.FORCE_DARK_OFF
        }
    }

    private fun syncNav(view: WebView?) {
        canGoBack = view?.canGoBack() == true
        canGoForward = view?.canGoForward() == true
    }

    private fun handleDownload(url: String?, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        if (url.isNullOrBlank()) return
        val parsed = runCatching { Uri.parse(url) }.getOrNull() ?: return
        val scheme = parsed.scheme?.lowercase()
        if (scheme != "https" && scheme != "http") return
        val host = parsed.host.orEmpty()
        val isPdf = ExamSideUrl.looksLikePdf(url, mimeType)
        if (!ExamSideUrl.isDownloadHost(host) || !isPdf) {
            onOpenExternal?.invoke(url)
            return
        }
        val targetUrl = if (scheme == "http") "https://" + url.substring(7) else url
        if (downloading) return
        downloading = true
        onMessage?.invoke(appContext.getString(R.string.examside_downloading_pdf))
        val referer = currentUrl.takeIf { ExamSideUrl.isBrowseHost(runCatching { Uri.parse(it).host }.getOrNull()) }
        scope.launch {
            val result = try {
                withContext(Dispatchers.IO) { downloadPdfToCache(appContext, targetUrl, userAgent, referer) }
            } finally {
                downloading = false
            }
            if (result != null) {
                val stem = ExamSideUrl.derivePdfStem(
                    originalUrl = targetUrl,
                    finalUrl = result.finalUrl,
                    contentDisposition = result.contentDisposition ?: contentDisposition,
                )
                onImportPdf?.invoke(stem, result.contentUri)
            } else {
                onMessage?.invoke(appContext.getString(R.string.examside_pdf_browser_fallback))
                onOpenExternal?.invoke(targetUrl)
            }
        }
    }
}

private data class DownloadedPdf(
    val contentUri: String,
    val finalUrl: String,
    val contentDisposition: String?,
)

private fun injectNightInvert(view: WebView, enabled: Boolean) {
    val js = if (enabled) {
        // html's own background is inverted by the filter, so #fff becomes dark (~#141414).
        // Images stay inverted once so black-ink physics/chemistry PNG diagrams (including
        // transparent ones from cdn.examgoal.net) remain crisp white-on-dark instead of disappearing.
        """
        (function(){
          var id = '$INVERT_STYLE_ID';
          if (document.getElementById(id)) return;
          var s = document.createElement('style');
          s.id = id;
          s.textContent = 'html{filter:invert(0.92) hue-rotate(180deg)!important;background:#fff!important;}video,picture{filter:invert(1) hue-rotate(180deg)!important;}';
          (document.head || document.documentElement).appendChild(s);
        })();
        """.trimIndent()
    } else {
        "(function(){var e=document.getElementById('$INVERT_STYLE_ID');if(e)e.remove();})();"
    }
    view.evaluateJavascript(js, null)
}

private fun downloadPdfToCache(context: Context, url: String, userAgent: String?, referer: String?): DownloadedPdf? {
    val dir = File(context.cacheDir, "share").apply { mkdirs() }
    val cutoff = System.currentTimeMillis() - CACHE_MAX_AGE_MS
    dir.listFiles()?.forEach { f ->
        if (f.name.startsWith("examside-") && f.name.endsWith(".pdf") && f.lastModified() < cutoff) f.delete()
    }
    val dest = File(dir, "examside-${System.currentTimeMillis()}.pdf")
    return runCatching {
        var current = URL(url)
        var active: HttpURLConnection? = null
        var redirects = 0
        try {
            while (true) {
                val conn = (current.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    setRequestProperty("Accept", "application/pdf,*/*;q=0.8")
                    if (!userAgent.isNullOrBlank()) setRequestProperty("User-Agent", userAgent)
                    if (!referer.isNullOrBlank()) setRequestProperty("Referer", referer)
                    if (ExamSideUrl.shouldSendCookiesTo(current.host)) {
                        CookieManager.getInstance().getCookie(current.toString())
                            ?.takeIf { it.isNotBlank() }
                            ?.let { setRequestProperty("Cookie", it) }
                    }
                }
                val code = conn.responseCode
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    val location = conn.getHeaderField("Location")
                    conn.disconnect()
                    if (location.isNullOrBlank() || redirects >= ExamSideUrl.MAX_REDIRECTS) return@runCatching null
                    val next = URL(current, location)
                    if (!ExamSideUrl.isSafeRedirectTarget(next.protocol, next.host)) return@runCatching null
                    current = next
                    redirects++
                    continue
                }
                active = conn
                break
            }
            val conn = active ?: return@runCatching null
            if (conn.responseCode !in 200..299) return@runCatching null
            val declared = conn.contentLengthLong
            if (declared > MAX_PDF_BYTES) return@runCatching null
            var total = 0L
            val header = ByteArray(4)
            var headerRead = 0
            conn.inputStream.use { input ->
                dest.outputStream().use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        if (headerRead < 4) {
                            val take = minOf(4 - headerRead, n)
                            System.arraycopy(buf, 0, header, headerRead, take)
                            headerRead += take
                        }
                        total += n
                        if (total > MAX_PDF_BYTES) return@runCatching null
                        output.write(buf, 0, n)
                    }
                }
            }
            val isPdf = headerRead == 4 &&
                header[0] == 0x25.toByte() && header[1] == 0x50.toByte() &&
                header[2] == 0x44.toByte() && header[3] == 0x46.toByte()
            if (!isPdf) return@runCatching null
            val contentUri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", dest).toString()
            DownloadedPdf(
                contentUri = contentUri,
                finalUrl = current.toString(),
                contentDisposition = conn.getHeaderField("Content-Disposition"),
            )
        } finally {
            active?.disconnect()
        }
    }.getOrNull().also { downloaded ->
        if (downloaded == null) dest.delete()
    }
}

/**
 * Built-in ExamSIDE question bank viewer (`questions.examside.com`).
 * Used full-screen from the Home sidebar ([compactPane] = false) and docked beside an open note
 * ([compactPane] = true) for side-by-side PYQ solving.
 */
@Composable
internal fun ExamSidePane(
    session: ExamSideSession,
    compactPane: Boolean,
    sidebarOpen: Boolean = true,
    onShowSidebar: () -> Unit = {},
    onSolveWithNote: (() -> Unit)? = null,
    onSwapSides: (() -> Unit)? = null,
    onExpand: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    onImportPdf: (stem: String, uri: String) -> Unit,
    onMessage: (String) -> Unit,
    mounted: Boolean = true,
    handleBack: Boolean = !compactPane,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val deskArgb = palette.desk.toComposeColor().toArgb()

    LaunchedEffect(palette.isDark, deskArgb) {
        session.syncTheme(palette.isDark, deskArgb)
    }

    DisposableEffect(lifecycleOwner, session, mounted) {
        if (!mounted) return@DisposableEffect onDispose {}
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> session.onPause()
                Lifecycle.Event.ON_RESUME -> session.onResume()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun openExternal(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            onMessage(context.getString(R.string.examside_open_failed))
        }
    }

    fun copyCurrentLink() {
        runCatching {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return@runCatching
            cm.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.examside), session.currentUrl))
            onMessage(context.getString(R.string.examside_link_copied))
        }
    }

    SideEffect {
        if (mounted) {
            session.onOpenExternal = ::openExternal
            session.onImportPdf = onImportPdf
            session.onMessage = onMessage
        }
    }

    BackHandler(enabled = mounted && handleBack && session.canGoBack) { session.goBack() }

    val frameShape = MaterialTheme.shapes.large
    val containerModifier = if (compactPane) {
        modifier.fillMaxSize().background(palette.desk.toComposeColor())
    } else {
        modifier
            .fillMaxSize()
            .clip(frameShape)
            .background(palette.desk.toComposeColor())
            .border(1.dp, palette.border.toComposeColor(), frameShape)
    }
    val headerBg = (if (compactPane) palette.panel else palette.menuBg).toComposeColor()
    val headerHeight = if (compactPane) 44.dp else 54.dp

    Column(containerModifier) {
        BoxWithConstraints(Modifier.fillMaxWidth().background(headerBg)) {
            val width = maxWidth
            val showForward = if (compactPane) width >= 360.dp else width >= 480.dp
            val showHome = !compactPane && width >= 540.dp
            val showNight = !compactPane && width >= 500.dp
            val showSolveLabel = width >= 400.dp
            val showTitle = !compactPane || width >= 260.dp
            val showSwap = compactPane && onSwapSides != null && width >= 330.dp
            val showExpand = compactPane && onExpand != null && width >= 390.dp
            var menuOpen by remember { mutableStateOf(false) }

            Row(
                Modifier
                    .fillMaxWidth()
                    .height(headerHeight)
                    .padding(horizontal = if (compactPane) 4.dp else 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!compactPane && !sidebarOpen) {
                    Tooltip(stringResource(R.string.show_sidebar)) {
                        IconButton(onClick = onShowSidebar, modifier = Modifier.size(40.dp)) {
                            Icon(
                                XnotesIcons.menu,
                                stringResource(R.string.show_sidebar),
                                tint = palette.text.toComposeColor(),
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
                if (compactPane) {
                    ExplorerIcon(XnotesIcons.prev, stringResource(R.string.back), enabled = session.canGoBack) { session.goBack() }
                    if (showForward) {
                        ExplorerIcon(XnotesIcons.next, stringResource(R.string.examside_forward), enabled = session.canGoForward) { session.goForward() }
                    }
                    ExplorerIcon(
                        if (session.loading) XnotesIcons.close else XnotesIcons.rotateRight,
                        stringResource(if (session.loading) R.string.examside_stop else R.string.examside_reload),
                    ) { session.reloadOrStop() }
                } else {
                    Spacer(Modifier.width(if (!sidebarOpen) 2.dp else 8.dp))
                    Box(
                        Modifier
                            .size(30.dp)
                            .clip(MaterialTheme.shapes.small)
                            .background(palette.accent.toComposeColor().copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            XnotesIcons.graduationCap,
                            contentDescription = null,
                            tint = palette.accent.toComposeColor(),
                            modifier = Modifier.size(17.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                }

                if (showTitle) {
                    Column(
                        Modifier.weight(1f).padding(horizontal = if (compactPane) 4.dp else 0.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Text(
                            text = session.title.ifBlank { stringResource(R.string.examside) },
                            color = palette.text.toComposeColor(),
                            fontSize = if (compactPane) 13.5.sp else 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!compactPane) {
                            Text(
                                text = ExamSideUrl.displayLocation(session.currentUrl),
                                color = palette.textDim.toComposeColor(),
                                fontSize = 11.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }

                if (!compactPane) {
                    ExplorerIcon(XnotesIcons.prev, stringResource(R.string.back), enabled = session.canGoBack) { session.goBack() }
                    if (showForward) {
                        ExplorerIcon(XnotesIcons.next, stringResource(R.string.examside_forward), enabled = session.canGoForward) { session.goForward() }
                    }
                    ExplorerIcon(
                        if (session.loading) XnotesIcons.close else XnotesIcons.rotateRight,
                        stringResource(if (session.loading) R.string.examside_stop else R.string.examside_reload),
                    ) { session.reloadOrStop() }
                    if (showHome) {
                        ExplorerIcon(XnotesIcons.home, stringResource(R.string.examside_home)) { session.goHome() }
                    }
                    if (showNight) {
                        ExplorerIcon(
                            XnotesIcons.contrast,
                            stringResource(if (session.nightInvert) R.string.examside_night_off else R.string.examside_night_on),
                            tint = (if (session.nightInvert) palette.accent else palette.text).toComposeColor(),
                        ) { session.toggleNightInvert() }
                    }
                    onSolveWithNote?.let { solve ->
                        Spacer(Modifier.width(4.dp))
                        val pillShape = CircleShape
                        val solveDesc = stringResource(R.string.examside_solve_with_note)
                        Tooltip(solveDesc) {
                            Row(
                                Modifier
                                    .height(34.dp)
                                    .clip(pillShape)
                                    .background(palette.selectionBackground.toComposeColor())
                                    .clickable(role = Role.Button, onClick = solve)
                                    .padding(horizontal = if (showSolveLabel) 12.dp else 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    XnotesIcons.split,
                                    contentDescription = if (showSolveLabel) null else solveDesc,
                                    tint = palette.selectionForeground.toComposeColor(),
                                    modifier = Modifier.size(16.dp),
                                )
                                if (showSolveLabel) {
                                    Text(
                                        stringResource(R.string.examside_solve),
                                        color = palette.selectionForeground.toComposeColor(),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    if (showSwap) {
                        ExplorerIcon(XnotesIcons.swapSides, stringResource(R.string.examside_swap_sides)) { onSwapSides?.invoke() }
                    }
                    if (showExpand) {
                        ExplorerIcon(XnotesIcons.fullscreen, stringResource(R.string.examside_expand)) { onExpand?.invoke() }
                    }
                }

                Box {
                    ExplorerIcon(XnotesIcons.more, stringResource(R.string.more)) { menuOpen = true }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        if (!showForward) {
                            MenuItem(stringResource(R.string.examside_forward), XnotesIcons.next, enabled = session.canGoForward) {
                                menuOpen = false; session.goForward()
                            }
                        }
                        if (!showHome) {
                            MenuItem(stringResource(R.string.examside_home), XnotesIcons.home) {
                                menuOpen = false; session.goHome()
                            }
                        }
                        if (!showNight) {
                            MenuItem(
                                stringResource(if (session.nightInvert) R.string.examside_night_off else R.string.examside_night_on),
                                XnotesIcons.contrast,
                            ) {
                                menuOpen = false; session.toggleNightInvert()
                            }
                        }
                        if (compactPane && onSwapSides != null && !showSwap) {
                            MenuItem(stringResource(R.string.examside_swap_sides), XnotesIcons.swapSides) {
                                menuOpen = false; onSwapSides()
                            }
                        }
                        if (compactPane && onExpand != null && !showExpand) {
                            MenuItem(stringResource(R.string.examside_expand), XnotesIcons.fullscreen) {
                                menuOpen = false; onExpand()
                            }
                        }
                        val hasOverflowActions = !showForward || !showHome || !showNight ||
                            (compactPane && ((onSwapSides != null && !showSwap) || (onExpand != null && !showExpand)))
                        if (hasOverflowActions) MenuDivider()
                        MenuItem(
                            stringResource(R.string.examside_text_larger, session.textZoom),
                            XnotesIcons.zoomIn,
                            enabled = session.textZoom < MAX_TEXT_ZOOM,
                        ) {
                            session.adjustTextZoom(TEXT_ZOOM_STEP)
                        }
                        MenuItem(
                            stringResource(R.string.examside_text_smaller),
                            XnotesIcons.zoomOut,
                            enabled = session.textZoom > MIN_TEXT_ZOOM,
                        ) {
                            session.adjustTextZoom(-TEXT_ZOOM_STEP)
                        }
                        if (session.textZoom != DEFAULT_TEXT_ZOOM) {
                            MenuItem(stringResource(R.string.examside_text_reset), XnotesIcons.rotateLeft) {
                                menuOpen = false; session.resetTextZoom()
                            }
                        }
                        MenuDivider()
                        MenuItem(stringResource(R.string.examside_open_browser), XnotesIcons.externalLink) {
                            menuOpen = false; openExternal(session.currentUrl)
                        }
                        MenuItem(stringResource(R.string.examside_copy_link), XnotesIcons.copy) {
                            menuOpen = false; copyCurrentLink()
                        }
                    }
                }

                if (compactPane && onClose != null) {
                    ExplorerIcon(XnotesIcons.close, stringResource(R.string.examside_close)) { onClose() }
                }
            }
        }

        // Hairline separator with slim loading / download progress bar overlaid along its edge.
        // Isolated into its own composable + drawBehind so progress/pulse updates never recompose
        // or relayout the rest of ExamSidePane or allocate an offscreen alpha layer.
        ExamSideProgressBar(
            downloading = { session.downloading },
            loading = { session.loading },
            progress = { session.progress },
            trackColor = palette.border.toComposeColor().copy(alpha = 0.65f),
            barColor = palette.accent.toComposeColor(),
        )

        Box(Modifier.weight(1f).fillMaxWidth().background(palette.desk.toComposeColor())) {
            if (mounted && (session.webViewAlive || session.errorText == null)) {
                key(session.viewGeneration) {
                    val tokenHolder = remember { intArrayOf(0) }
                    AndroidView(
                        factory = { ctx ->
                            val (token, wv) = session.acquire(ctx)
                            tokenHolder[0] = token
                            wv
                        },
                        onRelease = { session.release(tokenHolder[0]) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            val err = session.errorText
            if (err != null) {
                ExamSideErrorOverlay(
                    detail = err,
                    onRetry = session::reloadOrStop,
                    onOpenBrowser = { openExternal(session.currentUrl) },
                )
            }
        }
    }
}

@Composable
private fun ExamSideProgressBar(
    downloading: () -> Boolean,
    loading: () -> Boolean,
    progress: () -> Int,
    trackColor: Color,
    barColor: Color,
) {
    val isDownloading = downloading()
    val isLoading = !isDownloading && loading()
    val pulseState = if (isDownloading) {
        rememberInfiniteTransition(label = "examPdfPulse").animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(650), RepeatMode.Reverse),
            label = "examPdfAlpha",
        )
    } else {
        null
    }
    val fractionState = if (isLoading) {
        animateFloatAsState((progress() / 100f).coerceIn(0.08f, 1f), tween(160), label = "examProgress")
    } else {
        null
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(2.dp)
            .drawBehind {
                drawRect(trackColor)
                when {
                    pulseState != null -> drawRect(barColor, alpha = pulseState.value)
                    fractionState != null -> drawRect(barColor, size = Size(size.width * fractionState.value, size.height))
                }
            },
    )
}

@Composable
private fun ExamSideErrorOverlay(
    detail: String,
    onRetry: () -> Unit,
    onOpenBrowser: () -> Unit,
) {
    val palette = LocalPalette.current
    Column(
        Modifier
            .fillMaxSize()
            .background(palette.desk.toComposeColor())
            .clickable(remember { MutableInteractionSource() }, indication = null) {}
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier
                .size(56.dp)
                .clip(CircleShape)
                .background(palette.accent.toComposeColor().copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                XnotesIcons.graduationCap,
                contentDescription = null,
                tint = palette.accent.toComposeColor(),
                modifier = Modifier.size(28.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            stringResource(R.string.examside_error_title),
            color = palette.text.toComposeColor(),
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.examside_error_body),
            color = palette.textDim.toComposeColor(),
            fontSize = 13.5.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp),
        )
        if (detail.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                detail,
                color = palette.textDim.toComposeColor().copy(alpha = 0.75f),
                fontSize = 11.5.sp,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 320.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .height(40.dp)
                    .clip(CircleShape)
                    .background(palette.selectionBackground.toComposeColor())
                    .clickable(role = Role.Button, onClick = onRetry)
                    .padding(horizontal = 20.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.examside_retry),
                    color = palette.selectionForeground.toComposeColor(),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Box(
                Modifier
                    .height(40.dp)
                    .clip(CircleShape)
                    .background(Color.Transparent)
                    .border(1.dp, palette.border.toComposeColor(), CircleShape)
                    .clickable(role = Role.Button, onClick = onOpenBrowser)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.examside_open_browser),
                    color = palette.text.toComposeColor(),
                    fontSize = 14.sp,
                )
            }
        }
    }
}
