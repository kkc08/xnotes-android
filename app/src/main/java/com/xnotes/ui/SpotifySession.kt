package com.xnotes.ui

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.core.content.ContextCompat
import com.xnotes.R
import com.xnotes.platform.SpotifyPlaybackService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val SPOTIFY_HOME_URL = "https://music.youtube.com/"
internal const val SPOTIFY_SURFACE_ARGB = 0xFF030303.toInt()
private const val MEDIA_BRIDGE_NAME = "NitepadMedia"
private const val MAX_MEDIA_DURATION_MS = 24L * 60L * 60L * 1000L
private const val MEDIA_SESSION_TAG = "NitepadMusic"

/** How long one sign-in attempt may keep every navigation in-page before normal rules resume. */
private const val AUTH_FLOW_TIMEOUT_MS = 10 * 60 * 1000L

/** Hosts an imported browser cookie is planted on, so the whole YouTube/Google trio sees it. */
private val COOKIE_IMPORT_ORIGINS = listOf(
    "https://music.youtube.com",
    "https://www.youtube.com",
    "https://youtube.com",
    "https://accounts.google.com",
    "https://google.com",
)

/** The page Google serves when it refuses an embedded browser. */
private const val SIGNIN_REJECTED_PATH = "/signin/rejected"
private const val MEDIA_SESSION_ACTIVITY_REQ = 44

/**
 * Read-only JS bridge carrying playback state and metadata from `music.youtube.com` into
 * [SpotifySession]'s Android `MediaSession`. Kept out of R8 stripping in `proguard-rules.pro`.
 * Calls arrive on Chromium's JavaBridge thread; the receiver hops to the main thread and verifies
 * that the WebView is currently on `https://music.youtube.com`.
 */
internal class SpotifyMediaBridge(
    private val onReport: (
        playingState: Int,
        metaTitle: String?,
        metaArtist: String?,
        metaAlbum: String?,
        positionMs: Double,
        durationMs: Double,
        canPrev: Boolean,
        canNext: Boolean,
    ) -> Unit,
) {
    @JavascriptInterface
    fun onState(
        playingState: Int,
        metaTitle: String?,
        metaArtist: String?,
        metaAlbum: String?,
        positionMs: Double,
        durationMs: Double,
        canPrev: Boolean,
        canNext: Boolean,
    ) {
        onReport(playingState, metaTitle, metaArtist, metaAlbum, positionMs, durationMs, canPrev, canNext)
    }
}

internal fun spotifyAccent(isDark: Boolean): Color =
    if (isDark) Color(0xFF1ED760) else Color(0xFF169C46)

/**
 * [WebView] subclass that keeps reporting [View.VISIBLE] to Chromium's window-visibility hook while
 * [keepAliveInBackground] is enabled, preventing Chromium from freezing JS timers and pausing audio
 * when the user switches apps or turns off the screen.
 */
private class SpotifyWebView(context: Context) : WebView(context) {
    var keepAliveInBackground: Boolean = true

    override fun onWindowVisibilityChanged(visibility: Int) {
        if (keepAliveInBackground && visibility != View.VISIBLE) {
            super.onWindowVisibilityChanged(View.VISIBLE)
        } else {
            super.onWindowVisibilityChanged(visibility)
        }
    }
}

/**
 * Holds a single live [WebView] for the YouTube Music (`music.youtube.com`) plus an optional
 * in-app sign-in popup [WebView] for `window.open` / federated OAuth flows.
 *
 * Lazily created on first open (no network traffic or memory overhead beforehand). Once [started],
 * [SpotifyKeepAliveHost] keeps the [WebView] attached offscreen whenever the visible pane is hidden
 * or replaced by ExamSIDE, and [SpotifyPlaybackService] runs as a `mediaPlayback` foreground
 * service (when [backgroundPlayback] is on and a track is playing or Nitepad moves to the
 * background) so music keeps playing while switching apps or locking the screen.
 */
@Stable
class SpotifySession(context: Context) {
    private val appContext = context.applicationContext

    var currentUrl by mutableStateOf(SPOTIFY_HOME_URL)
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
    var backgroundPlayback by mutableStateOf(true)
        private set
    var signedIn by mutableStateOf(false)
        private set
    /** True when Google answered the sign-in with its "browser or app may not be secure" page. */
    var authBlocked by mutableStateOf(false)
        private set
    /** True after the user was handed to the system browser to sign in, until they import or dismiss. */
    var pendingExternalLogin by mutableStateOf(false)
        private set
    var started by mutableStateOf(false)
        private set
    var popupWebView by mutableStateOf<WebView?>(null)
        private set
    var popupUrl by mutableStateOf("")
        private set
    var popupTitle by mutableStateOf("")
        private set
    internal var viewGeneration by mutableIntStateOf(0)
        private set
    internal var webViewAlive by mutableStateOf(false)
        private set

    val isOnAuthPage: Boolean
        get() = SpotifyUrl.isAuthPage(currentUrl)

    val canHandleBack: Boolean
        get() = popupWebView != null || canGoBack

    internal var onOpenExternal: ((String) -> Unit)? = null
    internal var onExternalStop: (() -> Unit)? = null
    internal var notificationPrompted: Boolean = false
    internal var lastWidthPx: Int = 0
        private set
    internal var lastHeightPx: Int = 0
        private set

    private var webView: SpotifyWebView? = null
    private var defaultUserAgent: String? = null
    private var hostToken = 0
    private var wasInteractive = false
    private var inBackground = false
    private var stoppedWithoutBg = false
    private var serviceStarted = false
    private var lastAuthCheckMs: Long = 0L
    /** Uptime deadline until which every HTTP(S) navigation is kept in-page (a sign-in is running). */
    private var authFlowUntil: Long = 0L
    private var loginPrepDone = false
    private var postLoginReload = false
    private var mediaSession: MediaSession? = null
    private var noisyRegistered = false
    private var lastMediaSnapshot: SpotifyUrl.MediaSnapshot? = null
    private var lastMediaPushElapsedMs: Long = 0L
    private var lastOptimisticUntilMs: Long = 0L
    private var lastNotifiedSnapshot: SpotifyUrl.MediaSnapshot? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val cookieScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val mediaBridge = SpotifyMediaBridge { playingState, metaTitle, metaArtist, metaAlbum, positionMs, durationMs, canPrev, canNext ->
        mainHandler.post {
            handleJsMediaState(playingState, metaTitle, metaArtist, metaAlbum, positionMs, durationMs, canPrev, canNext)
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                if (lastMediaSnapshot?.playing == true) {
                    pause()
                }
            }
        }
    }

    /**
     * Returns the shared [WebView] (or a harmless placeholder [View] if Android System WebView is
     * unavailable/disabled), paired with a monotonic token so an outgoing slot's delayed [release]
     * cannot detach it after a newer slot has claimed it. Pass [interactive] = false when parking
     * offscreen for playback while hidden.
     */
    internal fun acquire(context: Context, interactive: Boolean): Pair<Int, View> {
        val wv = webView ?: runCatching { buildWebView(context) }.onFailure {
            loading = false
            progress = 0
            webViewAlive = false
            errorText = appContext.getString(R.string.webview_unavailable)
        }.getOrNull()?.also {
            webView = it
            webViewAlive = true
        } ?: return 0 to View(context)

        if (wasInteractive && wv.width > 0 && wv.height > 0) {
            lastWidthPx = wv.width
            lastHeightPx = wv.height
        }
        wasInteractive = interactive
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        wv.visibility = View.VISIBLE
        wv.alpha = 1f
        wv.translationX = 0f
        wv.translationY = 0f
        wv.scaleX = 1f
        wv.scaleY = 1f
        wv.isFocusable = interactive
        wv.isFocusableInTouchMode = interactive
        wv.importantForAccessibility = if (interactive) {
            View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        } else {
            View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        if (!interactive) wv.clearFocus()
        started = true
        if (!stoppedWithoutBg) {
            wv.onResume()
            wv.resumeTimers()
        }
        if (interactive) {
            wv.post {
                wv.requestLayout()
                wv.invalidate()
            }
        }
        val token = ++hostToken
        return token to wv
    }

    internal fun release(token: Int) {
        if (token != 0 && hostToken == token) {
            val wv = webView ?: return
            if (wasInteractive && wv.width > 0 && wv.height > 0) {
                lastWidthPx = wv.width
                lastHeightPx = wv.height
            }
            (wv.parent as? ViewGroup)?.removeView(wv)
        }
    }

    fun onActivityResume() {
        val wasStopped = stoppedWithoutBg
        inBackground = false
        stoppedWithoutBg = false
        SpotifyPlaybackService.setInBackground(false)
        webView?.onResume()
        if (wasStopped && started && SpotifyUrl.isWebPlayerUrl(currentUrl)) {
            mediaSession?.let { ms ->
                if (lastMediaSnapshot?.metadata?.hasTrack == true) {
                    ms.isActive = true
                }
            }
            requestMediaReport(200L)
        }
    }

    fun onActivityPause() {
        inBackground = true
        if (!started) return
        flushCookies()
        if (backgroundPlayback) {
            // Start the foreground service right before backgrounding if the player is open (not on
            // a login screen) so Android 14+ preserves network/audio across app switch & screen off.
            if (!serviceStarted && !isOnAuthPage && isOnSpotifyHost()) {
                ensureServiceStarted()
            }
            if (serviceStarted) {
                SpotifyPlaybackService.setInBackground(true)
            }
        }
    }

    fun onActivityStop() {
        if (!started) return
        flushCookies()
        if (!backgroundPlayback) {
            stoppedWithoutBg = true
            webView?.onPause()
            // Deactivate the MediaSession while the WebView is frozen in the background so earbud
            // taps are not swallowed by a paused player that cannot run with the screen off.
            mediaSession?.let { ms ->
                val prev = lastMediaSnapshot
                if (prev != null && prev.playing) {
                    val paused = prev.copy(playing = false)
                    lastMediaSnapshot = paused
                    pushMediaSessionState(ms, paused, SystemClock.elapsedRealtime())
                }
                ms.isActive = false
            }
        }
    }

    fun goBack() {
        val popup = popupWebView
        if (popup != null) {
            if (popup.canGoBack()) popup.goBack() else closePopup()
            return
        }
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
        closePopup()
        load(SPOTIFY_HOME_URL)
    }

    fun openWebPlayerRoot() {
        closePopup()
        load(SpotifyUrl.WEB_PLAYER_ROOT_URL)
    }

    /** Marks the start of an out-of-app sign-in; the pane itself launches the browser. */
    fun startExternalLogin() {
        pendingExternalLogin = true
        authBlocked = false
        errorText = null
        endAuthFlow()
    }

    fun dismissExternalLogin() {
        pendingExternalLogin = false
    }

    /**
     * Plants a session exported from another browser into this WebView's cookie jar.
     *
     * Android keeps each app's cookies private, so a login completed in Chrome can never reach this
     * app by itself; the only bridge is to copy the cookie values over. Everything stays on the
     * device — the values are written straight into `CookieManager` and never logged or stored
     * anywhere else.
     *
     * @return number of cookies planted (0 when the paste contained no usable pairs).
     */
    fun importSessionCookies(raw: String?): Int {
        val pairs = SpotifyUrl.parseCookieExport(raw)
        if (pairs.isEmpty()) return 0
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        for ((name, value) in pairs) {
            for (origin in COOKIE_IMPORT_ORIGINS) {
                val host = runCatching { java.net.URI(origin).host }.getOrNull().orEmpty()
                if (host.isEmpty()) continue
                // `__Host-` cookies may not carry a Domain attribute; everything else is planted for
                // the exact host and for the parent domain so subdomains (music./www.) both see it.
                val attrs = "Path=/; Secure; SameSite=None"
                if (!name.startsWith("__Host-")) {
                    runCatching { cm.setCookie(origin, "$name=$value; Domain=.$host; $attrs") }
                }
                runCatching { cm.setCookie(origin, "$name=$value; $attrs") }
            }
        }
        runCatching { cm.flush() }
        pendingExternalLogin = false
        loginPrepDone = false
        signedIn = false
        refreshAuthState(force = true)
        load(SPOTIFY_HOME_URL)
        return pairs.size
    }

    fun openLogin() {
        closePopup()
        // A half-cleared jar from an earlier attempt (or an aborted sign-out) makes Google reject the
        // new flow, so start a fresh one from a clean Google/YouTube cookie set.
        if (!signedIn && !loginPrepDone) {
            loginPrepDone = true
            clearPlayerCookies()
        }
        beginAuthFlow()
        errorText = null
        load(SpotifyUrl.LOGIN_URL)
    }

    fun openAccount() {
        closePopup()
        load(SpotifyUrl.ACCOUNT_URL)
    }

    /** Clears the player's Google/YouTube cookies and origin storage (other panes keep their sessions). */
    private fun clearPlayerCookies() {
        runCatching {
            val cm = CookieManager.getInstance()
            for (origin in SpotifyUrl.COOKIE_ORIGINS) {
                val host = runCatching { java.net.URI(origin).host }.getOrNull().orEmpty()
                for (name in SpotifyUrl.extractCookieNames(cm.getCookie(origin))) {
                    cm.setCookie(origin, "$name=; Max-Age=0; Path=/; Secure")
                    if (host.isNotEmpty()) {
                        cm.setCookie(origin, "$name=; Max-Age=0; Domain=.$host; Path=/; Secure")
                    }
                    cm.setCookie(origin, "$name=; Max-Age=0; Path=/")
                }
            }
            cm.flush()
            val storage = WebStorage.getInstance()
            storage.deleteOrigin("https://music.youtube.com")
            storage.deleteOrigin("https://www.youtube.com")
            storage.deleteOrigin("https://accounts.google.com")
            storage.deleteOrigin("https://myaccount.google.com")
        }
    }

    /** Signs the player out: drops its cookies, stops playback and returns to a signed-out player. */
    fun signOut() {
        closePopup()
        stopService()
        releaseMediaSession()
        clearPlayerCookies()
        loginPrepDone = false
        postLoginReload = false
        authBlocked = false
        endAuthFlow()
        signedIn = false
        title = ""
        load(SPOTIFY_HOME_URL)
    }

    fun toggleBackgroundPlayback() {
        backgroundPlayback = !backgroundPlayback
        webView?.let { wv ->
            wv.keepAliveInBackground = backgroundPlayback
            runCatching { wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, !backgroundPlayback) }
        }
        if (started) {
            if (backgroundPlayback) {
                val hasActive = lastMediaSnapshot?.let { it.playing || it.metadata.hasTrack } == true
                if (hasActive || SpotifyUrl.hasTrackTitle(title) || inBackground) {
                    ensureServiceStarted()
                    SpotifyPlaybackService.setInBackground(inBackground)
                }
            } else {
                stopService()
            }
        }
    }

    private fun prepareBackgroundControl(wv: WebView) {
        if (inBackground) {
            if (backgroundPlayback && serviceStarted) {
                SpotifyPlaybackService.setInBackground(true)
            }
            if (!stoppedWithoutBg) {
                wv.onResume()
                wv.resumeTimers()
            }
        }
    }

    private fun handleExternalStop() {
        val external = onExternalStop
        if (external != null) external() else stopAndReset()
    }

    private fun optimisticPlayingUpdate(nowPlaying: Boolean) {
        val base = lastMediaSnapshot ?: buildFallbackSnapshot(playing = nowPlaying)
        val now = SystemClock.elapsedRealtime()
        lastOptimisticUntilMs = now + 1_500L
        val updated = base.copy(playing = nowPlaying, positionMs = extrapolatedPositionMs(base, now))
        applyMediaSnapshot(updated, forceSession = true)
    }

    fun play() {
        val wv = webView ?: return
        if (stoppedWithoutBg || !isOnSpotifyHost()) return
        prepareBackgroundControl(wv)
        val knownPlaying = lastMediaSnapshot?.playing == true
        val js = """
            (function(){
              var state = (typeof window.__nitepadDetectPlaying === 'function') ? window.__nitepadDetectPlaying() : null;
              if (state === true) {
                if (typeof window.__nitepadMediaReport === 'function') window.__nitepadMediaReport();
                return;
              }
              if (state === null && $knownPlaying) return;
              var btn = document.querySelector('button[data-testid="control-button-playpause"]') ||
                        document.querySelector('footer button[data-testid="play-button"]');
              if (btn) { btn.click(); return; }
              var m = document.querySelector('audio, video');
              if (m && m.paused) { try { m.play(); } catch (e) {} }
            })();
        """.trimIndent()
        wv.evaluateJavascript(js, null)
        optimisticPlayingUpdate(true)
        requestMediaReport(250L)
        requestMediaReport(900L)
    }

    fun pause() {
        val wv = webView ?: return
        if (stoppedWithoutBg || !isOnSpotifyHost()) return
        prepareBackgroundControl(wv)
        val knownPlaying = lastMediaSnapshot?.playing == true
        val js = """
            (function(){
              var state = (typeof window.__nitepadDetectPlaying === 'function') ? window.__nitepadDetectPlaying() : null;
              if (state === false) {
                if (typeof window.__nitepadMediaReport === 'function') window.__nitepadMediaReport();
                return;
              }
              if (state === null && !$knownPlaying) return;
              var btn = document.querySelector('button[data-testid="control-button-playpause"]') ||
                        document.querySelector('footer button[data-testid="play-button"]');
              if (btn) { btn.click(); return; }
              var list = document.querySelectorAll('audio, video');
              for (var i = 0; i < list.length; i++) {
                try { if (!list[i].paused) list[i].pause(); } catch (e) {}
              }
            })();
        """.trimIndent()
        wv.evaluateJavascript(js, null)
        optimisticPlayingUpdate(false)
        requestMediaReport(250L)
        requestMediaReport(900L)
    }

    fun togglePlayPause() {
        val wv = webView ?: return
        if (stoppedWithoutBg || !isOnSpotifyHost()) return
        prepareBackgroundControl(wv)
        val js = """
            (function(){
              var btn = document.querySelector('button[data-testid="control-button-playpause"]') ||
                        document.querySelector('footer button[data-testid="play-button"]');
              if (btn) { btn.click(); return; }
              var m = document.querySelector('audio, video');
              if (m) { try { if (m.paused) m.play(); else m.pause(); } catch (e) {} }
            })();
        """.trimIndent()
        wv.evaluateJavascript(js, null)
        optimisticPlayingUpdate(lastMediaSnapshot?.playing != true)
        requestMediaReport(250L)
        requestMediaReport(900L)
    }

    fun skipNext() {
        val wv = webView ?: return
        if (stoppedWithoutBg || !isOnSpotifyHost()) return
        prepareBackgroundControl(wv)
        wv.evaluateJavascript(
            "(function(){var b=document.querySelector('button[data-testid=\"control-button-skip-forward\"]');if(b && !b.disabled && b.getAttribute('aria-disabled')!=='true')b.click();})();",
            null,
        )
        requestMediaReport(300L)
        requestMediaReport(1_000L)
    }

    fun skipPrevious() {
        val wv = webView ?: return
        if (stoppedWithoutBg || !isOnSpotifyHost()) return
        prepareBackgroundControl(wv)
        wv.evaluateJavascript(
            "(function(){var b=document.querySelector('button[data-testid=\"control-button-skip-back\"]');if(b && !b.disabled && b.getAttribute('aria-disabled')!=='true')b.click();})();",
            null,
        )
        requestMediaReport(300L)
        requestMediaReport(1_000L)
    }

    fun closePopup() {
        val popup = popupWebView ?: return
        popupWebView = null
        popupUrl = ""
        popupTitle = ""
        runCatching { popup.stopLoading() }
        (popup.parent as? ViewGroup)?.removeView(popup)
        runCatching { popup.destroy() }
        flushCookies()
        refreshAuthState(force = true)
    }

    /** Stops playback, tears down the live [WebView] and service, keeping [currentUrl] for next open. */
    fun stopAndReset() {
        closePopup()
        stopService()
        releaseMediaSession()
        webView?.let { wv ->
            wv.keepAliveInBackground = false
            flushCookies()
            runCatching { wv.stopLoading() }
            (wv.parent as? ViewGroup)?.removeView(wv)
            runCatching { wv.destroy() }
        }
        webView = null
        webViewAlive = false
        started = false
        loading = false
        progress = 0
        canGoBack = false
        canGoForward = false
        errorText = null
        wasInteractive = false
        stoppedWithoutBg = false
        hostToken++
    }

    fun destroy() {
        stopAndReset()
        mainHandler.removeCallbacksAndMessages(null)
        cookieScope.cancel()
        onOpenExternal = null
        onExternalStop = null
    }

    private fun load(url: String) {
        errorText = null
        currentUrl = url
        val wv = webView
        if (wv == null) viewGeneration++ else wv.loadUrl(url)
    }

    /** True while a sign-in flow is in flight, or while an auth page is on screen. */
    private val authFlowActive: Boolean
        get() = SystemClock.uptimeMillis() < authFlowUntil || SpotifyUrl.isAuthPage(currentUrl)

    private fun beginAuthFlow() {
        authFlowUntil = SystemClock.uptimeMillis() + AUTH_FLOW_TIMEOUT_MS
        authBlocked = false
    }

    private fun endAuthFlow() {
        authFlowUntil = 0L
    }

    private fun isOnSpotifyHost(): Boolean =
        SpotifyUrl.isSpotifyHost(runCatching { Uri.parse(currentUrl).host }.getOrNull())

    private fun flushCookies() {
        cookieScope.launch {
            runCatching { CookieManager.getInstance().flush() }
        }
    }

    private fun refreshAuthState(force: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastAuthCheckMs < 2_000L) return
        // Do not re-read cookies while Google's own pages are on screen: they legitimately carry
        // partial state and would flip the pane back to "signed out" mid-flow.
        if (authFlowActive && !isOnSpotifyHost()) return
        lastAuthCheckMs = now
        cookieScope.launch {
            val authed = runCatching {
                val cm = CookieManager.getInstance()
                SpotifyUrl.hasSessionCookie(
                    cm.getCookie("https://music.youtube.com"),
                    cm.getCookie("https://www.youtube.com"),
                    cm.getCookie("https://accounts.google.com"),
                    cm.getCookie("https://google.com"),
                )
            }.getOrNull() ?: return@launch
            withContext(Dispatchers.Main.immediate) {
                if (authed != signedIn) signedIn = authed
                if (authed) {
                    loginPrepDone = false
                    if (authFlowActive && !isOnSpotifyHost()) {
                        // Signed in on a Google/YouTube page: go back to the player so YouTube's own
                        // LOGIN_INFO cookie is minted and the library appears.
                        endAuthFlow()
                        if (!postLoginReload) {
                            postLoginReload = true
                            load(SPOTIFY_HOME_URL)
                        }
                    }
                }
            }
        }
    }

    private fun ensureMediaSession(): MediaSession? {
        mediaSession?.let { return it }
        val session = runCatching {
            MediaSession(appContext, MEDIA_SESSION_TAG).apply {
                // Bind to STREAM_MUSIC without requesting AUDIOFOCUS_GAIN separately: Chromium
                // WebView manages its own AudioFocusDelegateAndroid, and a second listener in the
                // same process would steal focus from WebView and immediately pause playback.
                setPlaybackToLocal(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                appContext.packageManager.getLaunchIntentForPackage(appContext.packageName)?.let { launch ->
                    setSessionActivity(
                        PendingIntent.getActivity(
                            appContext,
                            MEDIA_SESSION_ACTIVITY_REQ,
                            launch,
                            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                        ),
                    )
                }
                setCallback(
                    object : MediaSession.Callback() {
                        override fun onPlay() = play()
                        override fun onPause() = pause()
                        override fun onSkipToNext() = skipNext()
                        override fun onSkipToPrevious() = skipPrevious()
                        override fun onStop() = handleExternalStop()
                    },
                    mainHandler,
                )
            }
        }.getOrNull() ?: return null
        mediaSession = session
        SpotifyPlaybackService.mediaSessionToken = session.sessionToken
        if (!noisyRegistered) {
            runCatching {
                ContextCompat.registerReceiver(
                    appContext,
                    noisyReceiver,
                    IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                noisyRegistered = true
            }
        }
        return session
    }

    private fun releaseMediaSession() {
        mainHandler.removeCallbacksAndMessages(null)
        lastMediaSnapshot = null
        lastNotifiedSnapshot = null
        lastMediaPushElapsedMs = 0L
        lastOptimisticUntilMs = 0L
        SpotifyPlaybackService.mediaSessionToken = null
        mediaSession?.let { ms ->
            runCatching {
                ms.setPlaybackState(
                    PlaybackState.Builder()
                        .setState(PlaybackState.STATE_STOPPED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 0f)
                        .setActions(0L)
                        .build(),
                )
                ms.isActive = false
                ms.release()
            }
        }
        mediaSession = null
        if (noisyRegistered) {
            runCatching { appContext.unregisterReceiver(noisyReceiver) }
            noisyRegistered = false
        }
    }

    private fun extrapolatedPositionMs(snapshot: SpotifyUrl.MediaSnapshot, nowElapsedMs: Long): Long {
        if (snapshot.positionMs < 0L) return -1L
        val dt = if (snapshot.playing && lastMediaPushElapsedMs > 0L) {
            (nowElapsedMs - lastMediaPushElapsedMs).coerceAtLeast(0L)
        } else {
            0L
        }
        val pos = snapshot.positionMs + dt
        return if (snapshot.durationMs > 0L) pos.coerceAtMost(snapshot.durationMs) else pos
    }

    private fun pushMediaSessionState(ms: MediaSession, snapshot: SpotifyUrl.MediaSnapshot, nowElapsedMs: Long) {
        val meta = snapshot.metadata
        val md = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, meta.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, meta.artist)
            .apply {
                if (meta.album.isNotEmpty()) putString(MediaMetadata.METADATA_KEY_ALBUM, meta.album)
                if (snapshot.durationMs > 0L) putLong(MediaMetadata.METADATA_KEY_DURATION, snapshot.durationMs)
            }
            .build()
        ms.setMetadata(md)

        var actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_STOP
        if (snapshot.canPrev) actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if (snapshot.canNext) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT

        val stateCode = if (snapshot.playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        val pos = if (snapshot.positionMs >= 0L) snapshot.positionMs else PlaybackState.PLAYBACK_POSITION_UNKNOWN
        val speed = if (snapshot.playing) 1f else 0f
        ms.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(stateCode, pos, speed, nowElapsedMs)
                .build(),
        )
        lastMediaPushElapsedMs = nowElapsedMs
    }

    private fun toServiceState(snapshot: SpotifyUrl.MediaSnapshot): SpotifyPlaybackService.MediaState {
        val subtitle = if (snapshot.metadata.hasTrack) {
            snapshot.metadata.artist
        } else {
            appContext.getString(
                if (snapshot.playing) R.string.spotify_notification_subtitle
                else R.string.spotify_notification_paused,
            )
        }
        return SpotifyPlaybackService.MediaState(
            title = snapshot.metadata.title,
            subtitle = subtitle,
            playing = snapshot.playing,
            canPrev = snapshot.canPrev,
            canNext = snapshot.canNext,
        )
    }

    private fun buildFallbackSnapshot(playing: Boolean): SpotifyUrl.MediaSnapshot {
        val spotifyName = appContext.getString(R.string.spotify)
        val defaultArtist = "${appContext.getString(R.string.app_name)} · $spotifyName"
        val meta = SpotifyUrl.parseTrackMetadata(
            rawTitle = title,
            metaTitle = null,
            metaArtist = null,
            metaAlbum = null,
            fallbackTitle = spotifyName,
            fallbackArtist = defaultArtist,
        )
        return SpotifyUrl.MediaSnapshot(playing = playing, metadata = meta)
    }

    private fun applyMediaSnapshot(snapshot: SpotifyUrl.MediaSnapshot, forceSession: Boolean = false) {
        val prev = lastMediaSnapshot
        val now = SystemClock.elapsedRealtime()
        val hasRelevantMedia = snapshot.playing || snapshot.metadata.hasTrack
        if (hasRelevantMedia && !isOnAuthPage && !stoppedWithoutBg) {
            val ms = ensureMediaSession()
            if (ms != null) {
                if (forceSession || SpotifyUrl.shouldPushMediaSessionUpdate(prev, lastMediaPushElapsedMs, snapshot, now)) {
                    pushMediaSessionState(ms, snapshot, now)
                }
                if (!ms.isActive) ms.isActive = true
            }
        } else if (mediaSession != null && prev != null && (prev.playing != snapshot.playing || forceSession)) {
            mediaSession?.let { pushMediaSessionState(it, snapshot, now) }
        }
        lastMediaSnapshot = snapshot

        if (!started || !backgroundPlayback) return
        if (!serviceStarted) {
            if (hasRelevantMedia && !isOnAuthPage) {
                ensureServiceStarted()
            }
            return
        }
        if (SpotifyUrl.shouldUpdateNotification(lastNotifiedSnapshot, snapshot)) {
            lastNotifiedSnapshot = snapshot
            SpotifyPlaybackService.update(appContext, toServiceState(snapshot))
        }
    }

    private fun handleJsMediaState(
        playingState: Int,
        metaTitle: String?,
        metaArtist: String?,
        metaAlbum: String?,
        positionMs: Double,
        durationMs: Double,
        canPrev: Boolean,
        canNext: Boolean,
    ) {
        if (!started || webView == null || !SpotifyUrl.isWebPlayerUrl(currentUrl)) return
        val now = SystemClock.elapsedRealtime()
        val playing = when (playingState) {
            1 -> true
            0 -> false
            else -> when {
                SpotifyUrl.hasTrackTitle(title) -> true
                now < lastOptimisticUntilMs -> lastMediaSnapshot?.playing ?: false
                else -> false
            }
        }
        val spotifyName = appContext.getString(R.string.spotify)
        val defaultArtist = "${appContext.getString(R.string.app_name)} · $spotifyName"
        val parsed = SpotifyUrl.parseTrackMetadata(
            rawTitle = title,
            metaTitle = metaTitle,
            metaArtist = metaArtist,
            metaAlbum = metaAlbum,
            fallbackTitle = spotifyName,
            fallbackArtist = defaultArtist,
        )
        // When YouTube Music is paused it resets document.title to the bare shell name; keep the last
        // known structured track title/artist if the DOM metadata briefly reads empty.
        val prev = lastMediaSnapshot
        val effectiveMeta = if (!parsed.hasTrack && !playing && prev != null && prev.metadata.hasTrack) {
            prev.metadata
        } else {
            parsed
        }
        val safePos = if (positionMs.isFinite() && positionMs >= 0.0) {
            positionMs.toLong().coerceAtMost(MAX_MEDIA_DURATION_MS)
        } else {
            -1L
        }
        val safeDur = if (durationMs.isFinite() && durationMs > 0.0) {
            durationMs.toLong().coerceAtMost(MAX_MEDIA_DURATION_MS)
        } else if (!parsed.hasTrack && prev != null) {
            prev.durationMs
        } else {
            0L
        }
        applyMediaSnapshot(
            SpotifyUrl.MediaSnapshot(
                playing = playing,
                metadata = effectiveMeta,
                positionMs = safePos,
                durationMs = safeDur,
                canPrev = canPrev,
                canNext = canNext,
            ),
        )
    }

    private fun requestMediaReport(delayMs: Long) {
        val run = Runnable {
            val wv = webView ?: return@Runnable
            if (stoppedWithoutBg || !SpotifyUrl.isWebPlayerUrl(currentUrl)) return@Runnable
            wv.evaluateJavascript(
                "if(typeof window.__nitepadMediaReport==='function')window.__nitepadMediaReport();",
                null,
            )
        }
        if (delayMs <= 0L) mainHandler.post(run) else mainHandler.postDelayed(run, delayMs)
    }

    /**
     * Installs an idempotent, event-driven playback/metadata observer strictly on
     * `https://music.youtube.com` so Android's `MediaSession` tracks play/pause, track metadata,
     * and seek position for Bluetooth earbuds and wearables without continuous polling.
     */
    private fun applyMediaObserver(view: WebView?, url: String?) {
        val wv = view ?: return
        if (!SpotifyUrl.isWebPlayerUrl(url)) return
        val js = """
            (function(){
              if (window.__nitepadMediaHooked) {
                if (typeof window.__nitepadAttachFooter === 'function') window.__nitepadAttachFooter();
                if (typeof window.__nitepadMediaReport === 'function') window.__nitepadMediaReport();
                return;
              }
              window.__nitepadMediaHooked = true;
              var lastPosSec = -1;
              var lastDurSec = 0;
              var lastPosAt = 0;
              var lastRate = 1;
              var timer = null;
              var footerObs = null;
              var observedFooter = null;

              function parseClock(txt) {
                if (!txt) return -1;
                var parts = String(txt).trim().split(':');
                if (parts.length < 2 || parts.length > 3) return -1;
                var sec = 0;
                for (var i = 0; i < parts.length; i++) {
                  var n = parseInt(parts[i], 10);
                  if (!isFinite(n) || n < 0) return -1;
                  sec = sec * 60 + n;
                }
                return sec * 1000;
              }

              function isEnabled(btn) {
                if (!btn) return true;
                return !btn.disabled && btn.getAttribute('aria-disabled') !== 'true';
              }

              function detectPlaying() {
                try {
                  var ms = navigator.mediaSession;
                  if (ms) {
                    if (ms.playbackState === 'playing') return true;
                    if (ms.playbackState === 'paused') return false;
                  }
                } catch (e) {}
                var media = document.querySelectorAll('audio, video');
                var sawReady = false;
                for (var i = 0; i < media.length; i++) {
                  var m = media[i];
                  if (m.readyState > 0 || m.currentSrc || m.src) {
                    sawReady = true;
                    if (!m.paused && !m.ended) return true;
                  }
                }
                if (sawReady) return false;
                var btn = document.querySelector('#play-pause-button, ytmusic-play-pause-button');
                if (btn) {
                  var lbl = (btn.getAttribute('aria-label') || '').trim().toLowerCase();
                  if (lbl === 'pause') return true;
                  if (lbl === 'play') return false;
                }
                return null;
              }
              window.__nitepadDetectPlaying = detectPlaying;

              function report() {
                timer = null;
                if (!window.NitepadMedia || typeof window.NitepadMedia.onState !== 'function') return;
                var p = detectPlaying();
                var pCode = (p === true) ? 1 : (p === false ? 0 : -1);
                var mTitle = '';
                var mArtist = '';
                var mAlbum = '';
                try {
                  var md = navigator.mediaSession && navigator.mediaSession.metadata;
                  if (md) {
                    if (md.title) mTitle = String(md.title);
                    if (md.artist) mArtist = String(md.artist);
                    if (md.album) mAlbum = String(md.album);
                  }
                } catch (e) {}
                if (!mTitle) {
                  var tEl = document.querySelector('ytmusic-player-bar .title, #layout .title');
                  if (tEl && tEl.textContent) mTitle = tEl.textContent.trim();
                }
                if (!mArtist) {
                  var aEls = document.querySelectorAll('ytmusic-player-bar .byline a, #layout .byline a');
                  if (aEls && aEls.length > 0) {
                    var names = [];
                    for (var j = 0; j < aEls.length; j++) {
                      var nm = (aEls[j].textContent || '').trim();
                      if (nm) names.push(nm);
                    }
                    mArtist = names.join(', ');
                  }
                }
                if (!mAlbum) {
                  var by = document.querySelector('ytmusic-player-bar .byline');
                  if (by) {
                    var bTxt = (by.textContent || '').replace(/\s+/g, ' ').trim();
                    if (bTxt && bTxt !== mArtist) mAlbum = bTxt;
                  }
                }
                var posMs = -1;
                var durMs = 0;
                var media = document.querySelectorAll('audio, video');
                for (var k = 0; k < media.length; k++) {
                  var el = media[k];
                  if (isFinite(el.duration) && el.duration > 0) {
                    durMs = el.duration * 1000;
                    if (isFinite(el.currentTime) && el.currentTime >= 0) posMs = el.currentTime * 1000;
                    break;
                  }
                }
                if (durMs <= 0 && lastDurSec > 0) {
                  durMs = lastDurSec * 1000;
                  if (lastPosSec >= 0) {
                    var elapsed = (p === true && lastPosAt > 0) ? Math.max(0, (Date.now() - lastPosAt) / 1000) * lastRate : 0;
                    posMs = Math.min(lastDurSec, lastPosSec + elapsed) * 1000;
                  }
                }
                if (durMs <= 0) {
                  // YouTube Music renders "1:23 / 4:56" in the player bar's time info.
                  var ti = document.querySelector('ytmusic-player-bar .time-info, #layout .time-info');
                  if (ti && ti.textContent) {
                    var halves = String(ti.textContent).split('/');
                    if (halves.length === 2) {
                      var dp = parseClock(halves[0]);
                      var dd = parseClock(halves[1]);
                      if (dd > 0) durMs = dd;
                      if (dp >= 0) posMs = dp;
                    }
                  }
                }
                var prevBtn = document.querySelector('ytmusic-player-bar .previous-button, #previous-button');
                var nextBtn = document.querySelector('ytmusic-player-bar .next-button, #next-button');
                try {
                  window.NitepadMedia.onState(pCode, mTitle, mArtist, mAlbum, posMs, durMs, isEnabled(prevBtn), isEnabled(nextBtn));
                } catch (e) {}
              }
              window.__nitepadMediaReport = report;

              function schedule() {
                if (timer !== null) return;
                timer = setTimeout(report, 140);
              }

              try {
                var ms = navigator.mediaSession;
                if (ms) {
                  var proto = Object.getPrototypeOf(ms);
                  ['metadata', 'playbackState'].forEach(function(prop) {
                    try {
                      var desc = Object.getOwnPropertyDescriptor(proto, prop);
                      if (desc && desc.set && desc.configurable !== false) {
                        Object.defineProperty(ms, prop, {
                          configurable: true,
                          get: function() { return desc.get ? desc.get.call(this) : undefined; },
                          set: function(v) { desc.set.call(this, v); schedule(); }
                        });
                      }
                    } catch (e) {}
                  });
                  if (typeof ms.setPositionState === 'function') {
                    var origPos = ms.setPositionState.bind(ms);
                    ms.setPositionState = function(st) {
                      try {
                        if (st && isFinite(st.duration) && st.duration > 0) {
                          lastDurSec = st.duration;
                          lastPosSec = (isFinite(st.position) && st.position >= 0) ? st.position : 0;
                          lastRate = (isFinite(st.playbackRate) && st.playbackRate >= 0) ? st.playbackRate : 1;
                          lastPosAt = Date.now();
                          schedule();
                        }
                      } catch (e) {}
                      return origPos(st);
                    };
                  }
                }
              } catch (e) {}

              ['play', 'pause', 'ended', 'loadedmetadata', 'seeked'].forEach(function(ev) {
                document.addEventListener(ev, schedule, true);
              });

              var head = document.head || document.documentElement;
              if (head && typeof MutationObserver === 'function') {
                try {
                  new MutationObserver(schedule).observe(head, { childList: true, subtree: true, characterData: true });
                } catch (e) {}
              }

              function attachFooter() {
                if (typeof MutationObserver !== 'function') return false;
                var footer = document.querySelector('ytmusic-player-bar') || document.querySelector('footer');
                if (!footer || footer === observedFooter) return !!footer;
                if (footerObs) footerObs.disconnect();
                observedFooter = footer;
                footerObs = new MutationObserver(schedule);
                try {
                  footerObs.observe(footer, { attributes: true, attributeFilter: ['aria-label', 'aria-disabled', 'disabled'], childList: true, subtree: true, characterData: true });
                } catch (e) {}
                return true;
              }
              window.__nitepadAttachFooter = attachFooter;

              if (!attachFooter()) {
                var tries = 0;
                var finder = setInterval(function() {
                  tries++;
                  if (attachFooter() || tries >= 40) {
                    clearInterval(finder);
                    schedule();
                  }
                }, 500);
              }
              report();
            })();
        """.trimIndent()
        wv.evaluateJavascript(js, null)
    }

    private fun ensureServiceStarted() {
        ensureMediaSession()?.let { ms ->
            val snap = lastMediaSnapshot ?: buildFallbackSnapshot(playing = SpotifyUrl.hasTrackTitle(title))
            if (lastMediaSnapshot == null) {
                lastMediaSnapshot = snap
                pushMediaSessionState(ms, snap, SystemClock.elapsedRealtime())
            }
            if (!ms.isActive && !stoppedWithoutBg) ms.isActive = true
        }
        val state = toServiceState(lastMediaSnapshot ?: buildFallbackSnapshot(playing = SpotifyUrl.hasTrackTitle(title)))
        SpotifyPlaybackService.bridge = SpotifyPlaybackService.Bridge(
            onPlay = ::play,
            onPause = ::pause,
            onPlayPause = ::togglePlayPause,
            onNext = ::skipNext,
            onPrevious = ::skipPrevious,
            onStop = ::handleExternalStop,
        )
        SpotifyPlaybackService.start(appContext, state)
        lastNotifiedSnapshot = lastMediaSnapshot
        serviceStarted = true
    }

    private fun stopService() {
        serviceStarted = false
        lastNotifiedSnapshot = null
        SpotifyPlaybackService.bridge = null
        SpotifyPlaybackService.stop(appContext)
    }

    private fun syncNotificationTitle() {
        if (!started) return
        val hasTrack = SpotifyUrl.hasTrackTitle(title)
        if (hasTrack && !isOnAuthPage) {
            val prev = lastMediaSnapshot
            val spotifyName = appContext.getString(R.string.spotify)
            val defaultArtist = "${appContext.getString(R.string.app_name)} · $spotifyName"
            val parsed = SpotifyUrl.parseTrackMetadata(title, null, null, null, spotifyName, defaultArtist)
            val snap = SpotifyUrl.MediaSnapshot(
                playing = true,
                metadata = parsed,
                positionMs = if (prev?.metadata?.title == parsed.title) prev.positionMs else -1L,
                durationMs = if (prev?.metadata?.title == parsed.title) prev.durationMs else 0L,
                canPrev = prev?.canPrev ?: true,
                canNext = prev?.canNext ?: true,
            )
            applyMediaSnapshot(snap)
        } else if (SpotifyUrl.isWebPlayerUrl(currentUrl)) {
            requestMediaReport(0L)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildWebView(context: Context): SpotifyWebView {
        val wv = SpotifyWebView(context)
        wv.keepAliveInBackground = backgroundPlayback
        wv.setInitialScale(0)
        wv.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        runCatching { wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, !backgroundPlayback) }
        defaultUserAgent = wv.settings.userAgentString
        with(wv.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = true
            loadWithOverviewMode = false
            useWideViewPort = true
            builtInZoomControls = false
            displayZoomControls = false
            setSupportZoom(true)
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
        }
        // One consistent identity: UA + client hints + no `X-Requested-With` package header.
        MusicBrowserIdentity.apply(wv, defaultUserAgent)
        // YouTube Music is natively dark; keep algorithmic darkening off so album art and
        // dark surfaces are never inverted.
        wv.setBackgroundColor(SPOTIFY_SURFACE_ARGB)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            wv.settings.isAlgorithmicDarkeningAllowed = false
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            @Suppress("DEPRECATION")
            wv.settings.forceDark = WebSettings.FORCE_DARK_OFF
        }
        // Enable third-party cookies solely on the music WebView so `accounts.google.com`
        // anti-bot challenges (reCAPTCHA / Turnstile) and Storage Access API calls can complete.
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(wv, true)
        }
        wv.addJavascriptInterface(mediaBridge, MEDIA_BRIDGE_NAME)
        refreshAuthState()

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                // While a sign-in runs, keep every HTTP(S) hop in-page: Google bounces through
                // consent, captcha and country hosts, and leaving the pane drops the cookie.
                val decision = if (authFlowActive) {
                    SpotifyUrl.classifyAuthNavigation(url)
                } else {
                    SpotifyUrl.classifyNavigation(url, request.isForMainFrame)
                }
                return when (decision) {
                    SpotifyNavigation.Allow -> false
                    SpotifyNavigation.Block -> true
                    is SpotifyNavigation.UpgradeHttps -> {
                        // Only upgrade a deliberate, user-initiated load. Re-issuing a server redirect
                        // (http -> https) can drop the Set-Cookie on the response that triggered it.
                        if (request.hasGesture()) {
                            view?.loadUrl(decision.url)
                            true
                        } else {
                            false
                        }
                    }
                    is SpotifyNavigation.OpenExternal -> {
                        onOpenExternal?.invoke(decision.url)
                        true
                    }
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                loading = true
                progress = 10
                errorText = null
                if (!url.isNullOrBlank()) {
                    currentUrl = url
                    if (url.contains(SIGNIN_REJECTED_PATH)) {
                        authBlocked = true
                        endAuthFlow()
                    }
                    if (SpotifyUrl.isAuthPage(url)) {
                        beginAuthFlow()
                        stopService()
                        releaseMediaSession()
                        // Auth pages are the one place a lenient mixed-content policy and full
                        // renderer priority are worth it: Google's flow loads resources from many
                        // hosts and a throttled renderer stalls the flow.
                        val settings = view?.settings
                        if (settings != null) {
                            runCatching { settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE }
                        }
                        runCatching {
                            view?.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                        }
                        // Google flushes cookies between hops; on the JVM side they only persist on
                        // flush(), so pin them at every transition.
                        flushCookies()
                    } else {
                        authBlocked = false
                        val settings = view?.settings
                        if (settings != null) {
                            runCatching { settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW }
                        }
                    }
                    if (view != null) MusicBrowserIdentity.applyRequestedWithPolicy(view)
                }
                syncNav(view)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                loading = false
                progress = 100
                if (!url.isNullOrBlank() && SpotifyUrl.isSpotifyHost(runCatching { Uri.parse(url).host }.getOrNull())) {
                    postLoginReload = false
                    // Back on the player: the flow is over, so the pane returns to its locked-down
                    // navigation policy immediately instead of after the timeout.
                    endAuthFlow()
                }
                if (!url.isNullOrBlank()) {
                    currentUrl = url
                    if (SpotifyUrl.shouldFlushCookies(url)) flushCookies()
                }
                view?.title?.takeIf { it.isNotBlank() && it != url }?.let { title = it }
                refreshAuthState(force = true)
                syncNotificationTitle()
                syncNav(view)
                val targetUrl = url ?: currentUrl
                applyMediaObserver(view, targetUrl)
            }

            override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                if (!url.isNullOrBlank()) currentUrl = url
                view?.title?.takeIf { it.isNotBlank() && it != url }?.let { title = it }
                refreshAuthState()
                syncNotificationTitle()
                syncNav(view)
                val targetUrl = url ?: currentUrl
                applyMediaObserver(view, targetUrl)
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (request?.isForMainFrame == true) {
                    loading = false
                    progress = 0
                    // Keep the failing host visible: a blocked host and a dead network look identical
                    // in the overlay otherwise.
                    val reason = error?.description?.toString()?.takeIf { it.isNotBlank() } ?: ""
                    errorText = listOf(reason, request.url.toString())
                        .filter { it.isNotBlank() }
                        .joinToString("\n")
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                if (view === webView) {
                    stopService()
                    releaseMediaSession()
                    webView = null
                    webViewAlive = false
                    loading = false
                    progress = 0
                    canGoBack = false
                    canGoForward = false
                    errorText = if (authFlowActive) null else appContext.getString(R.string.webview_crashed)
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
                if (!newTitle.isNullOrBlank()) {
                    title = newTitle
                    syncNotificationTitle()
                }
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val origin = request.origin?.toString()
                val resources = request.resources ?: emptyArray()
                // Grant strictly PROTECTED_MEDIA_ID (Widevine EME) to HTTPS YouTube/Google origins; deny
                // camera, microphone, MIDI, or any other protected resource.
                if (SpotifyUrl.isProtectedMediaOrigin(origin) &&
                    PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID in resources
                ) {
                    request.grant(arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID))
                } else {
                    request.deny()
                }
            }

            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?,
            ): Boolean {
                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                val hostContext = view?.context ?: return false
                closePopup()
                val popup = runCatching { buildPopupWebView(hostContext) }.getOrNull() ?: return false
                popupWebView = popup
                popupUrl = ""
                popupTitle = ""
                transport.webView = popup
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView?) {
                if (window === popupWebView) closePopup()
            }
        }

        wv.setDownloadListener { url, _, _, _, _ ->
            loading = false
            progress = 0
            if (!url.isNullOrBlank()) {
                val scheme = runCatching { Uri.parse(url).scheme?.lowercase() }.getOrNull()
                if (scheme == "https" || scheme == "http") onOpenExternal?.invoke(url)
            }
        }

        wv.loadUrl(currentUrl)
        return wv
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildPopupWebView(context: Context): WebView {
        val popup = WebView(context)
        with(popup.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(false)
            loadWithOverviewMode = false
            useWideViewPort = true
            builtInZoomControls = false
            displayZoomControls = false
            setSupportZoom(true)
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(popup, true)
        }
        MusicBrowserIdentity.apply(popup, defaultUserAgent)

        popup.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return false
                if (!request.isForMainFrame || url == "about:blank") return false
                // The popup exists only for Google's flow. The moment it lands back on a YouTube
                // Music page, commit the navigation in the main pane instead: that keeps the
                // callback's Set-Cookie, which closing the popup would throw away.
                val popupHost = runCatching { Uri.parse(url).host }.getOrNull()
                if (SpotifyUrl.isBrowseHost(popupHost) && authFlowActive) {
                    closePopup()
                    endAuthFlow()
                    load(url)
                    return true
                }
                return when (val decision = SpotifyUrl.classifyPopupNavigation(url)) {
                    SpotifyNavigation.Allow -> false
                    SpotifyNavigation.Block -> {
                        closePopup()
                        true
                    }
                    is SpotifyNavigation.UpgradeHttps -> {
                        view?.loadUrl(decision.url)
                        true
                    }
                    is SpotifyNavigation.OpenExternal -> {
                        onOpenExternal?.invoke(decision.url)
                        closePopup()
                        true
                    }
                }
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (url.isNullOrBlank() || url == "about:blank") return
                when (val decision = SpotifyUrl.classifyPopupNavigation(url)) {
                    SpotifyNavigation.Allow -> popupUrl = url
                    is SpotifyNavigation.UpgradeHttps -> {
                        view?.stopLoading()
                        view?.loadUrl(decision.url)
                    }
                    is SpotifyNavigation.OpenExternal -> {
                        view?.stopLoading()
                        onOpenExternal?.invoke(decision.url)
                        closePopup()
                    }
                    SpotifyNavigation.Block -> {
                        view?.stopLoading()
                        closePopup()
                    }
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (!url.isNullOrBlank()) {
                    popupUrl = url
                    if (SpotifyUrl.shouldFlushCookies(url)) flushCookies()
                }
                view?.title?.takeIf { it.isNotBlank() && it != url }?.let { popupTitle = it }
                refreshAuthState()
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                if (view === popupWebView) closePopup()
                return true
            }
        }

        popup.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView?, newTitle: String?) {
                if (!newTitle.isNullOrBlank()) popupTitle = newTitle
            }

            override fun onCloseWindow(window: WebView?) {
                closePopup()
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                request?.deny()
            }
        }

        return popup
    }

    private fun syncNav(view: WebView?) {
        canGoBack = view?.canGoBack() == true
        canGoForward = view?.canGoForward() == true
    }
}
