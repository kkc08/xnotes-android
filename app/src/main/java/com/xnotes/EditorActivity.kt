package com.xnotes

import com.xnotes.ui.glass.glassSource
import android.app.KeyguardManager
import android.app.assist.AssistContent
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.DisplayMetrics
import android.view.Display
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.focusable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.IntentCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.xnotes.R
import com.xnotes.canvas.StylusButtonLatch
import com.xnotes.ui.DialogButton
import com.xnotes.ui.Editor
import com.xnotes.ui.Toolbar
import com.xnotes.ui.ReadingIslands
import com.xnotes.ui.ToolbarAround
import com.xnotes.ui.ZoomPill
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.XnotesTheme
import com.xnotes.ui.theme.toComposeColor
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Which companion web pane is currently docked beside the open note. */
private enum class CompanionPane { EXAMSIDE, MOCK_TEST, SPOTIFY }

/** Held outside [CompanionSplitLayout] so ratio/side persist across Home switches while being read only in layout/gesture phases. */
@Stable
private class CompanionSplitState {
    var ratio by mutableFloatStateOf(0.44f)
    var leading by mutableStateOf(true)
}

/** Minimum time the Classic icon's launch loader stays up, so its animation is seen even when the session restores at once. */
private const val MIN_LOADER_MS = 600L

/** How long the maths waits for the font bytes it measures with before going without. */
private const val MATH_FONT_WAIT_MS = 1500L

/** Whether the display has a camera cutout (notch/hole-punch). False below API 29, which has no
 *  cutout API; such devices fall back to fullscreen by default. Also false for a context with no
 *  display of its own, which cannot answer the question. */
internal fun deviceHasDisplayCutout(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    val display = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) context.display
        else @Suppress("DEPRECATION")
            (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay
    }.getOrNull()
    return display?.cutout != null
}

/** The whole screen's shorter side in dp, the same in any orientation, window or split; 0 if unknown. */
internal fun deviceShortSideDp(context: Context): Double {
    val metrics = runCatching {
        DisplayMetrics().also {
            @Suppress("DEPRECATION")
            context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
        }
    }.getOrNull() ?: return 0.0
    return minOf(metrics.widthPixels, metrics.heightPixels) / metrics.density.toDouble()
}

/** The standard touch action an old One UI S-Pen-button code stands in for, or -1 for anything else. */
private fun standardPenAction(action: Int): Int = when (action) {
    211 -> MotionEvent.ACTION_DOWN
    212 -> MotionEvent.ACTION_UP
    213 -> MotionEvent.ACTION_MOVE
    else -> -1
}

class EditorActivity : ComponentActivity() {

    // The editor owns the fullscreen state (persisted preference, default depends on the display
    // cutout); this activity just applies it to the window. Fullscreen draws edge to edge and lets
    // the swipe-in transient bars overlay (no resize), non-fullscreen insets under the bars.
    private var editor: Editor? = null
    // An inbound note-creation request, shared plain text, or file handed to us by another app; consumed once ready.
    private var pendingAction by mutableStateOf<com.xnotes.ui.IncomingNoteAction?>(null)
    private var pendingActionSeq by mutableStateOf(0)
    // True only when opened from the lock screen via ACTION_CREATE_NOTE until the user unlocks; keeps existing notes hidden.
    private var lockedQuickNote by mutableStateOf(false)
    // Whether the editor has composed; the first frame, and with it the system splash, waits for it.
    private var launched = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTheme(com.xnotes.R.style.Theme_Xnotes) // leave the launch theme behind
        enableHighRefreshRate()
        applyFullscreen(!deviceHasDisplayCutout(this)) // provisional; reconciled once the editor loads prefs
        // The intent that started the task comes back whenever Android rebuilds it, from a saved state
        // or from Recents after the process died or the app was updated; it was handled the first time.
        val rebuilt = savedInstanceState != null || (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0
        // Drop showWhenLocked immediately for every normal launch so existing notes stay behind the lock screen.
        applyLockScreenPolicy(if (rebuilt) null else intent)
        if (!rebuilt) {
            parseIncomingAction(intent)?.let {
                pendingAction = it
                pendingActionSeq++
            }
        }
        // Run synchronous disk/asset catalog initialization off the main thread and wait for any
        // retiring editor's pending save before composing the UI.
        val app = applicationContext
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                com.xnotes.platform.FontCatalog.init(app)
                com.xnotes.platform.TemplateLibrary.init(app)
                com.xnotes.ui.AudioPlayback.init(app)
                com.xnotes.ui.AudioRecording.init(app)
                runCatching { com.xnotes.platform.AppShortcuts.publish(app) }
            }
            com.xnotes.ui.RetiredEditors.inProcess.await()
            compose()
        }
        val content = findViewById<View>(android.R.id.content)
        content.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (launched) content.viewTreeObserver.removeOnPreDrawListener(this)
                return launched
            }
        })
    }

    private fun compose() {
        setContent {
            val context = LocalContext.current
            // The tabs hear of every document the panes show, the restored session's included.
            val ed = remember { Editor(context).also { editor = it; it.tabs } }
            LaunchedEffect(ed.fullscreen) { applyFullscreen(ed.fullscreen) }
            LaunchedEffect(ed.palette.desk, ed.palette.isDark) { tintSystemBars(ed.palette.desk.toComposeColor().toArgb(), light = !ed.palette.isDark) }
            var ready by remember { mutableStateOf(false) }
            // The Classic icon launches on its glitch loader instead of holding the system splash.
            val glitch = remember { com.xnotes.platform.AppIcons.shows(context, com.xnotes.platform.AppIcon.CLASSIC) }
            if (glitch) SideEffect { launched = true }
            LaunchedEffect(Unit) {
                val start = android.os.SystemClock.uptimeMillis()
                ed.tabs.restore() // every tab back unloaded, under Home
                ed.adoptLaunchSession(ed.tabs::adoptSession) // unsaved edits left on screen wait in their tab
                ed.tabs.restored()
                com.xnotes.platform.PdfExports.resume() // PDFs the last run left with pages behind, or half copied
                val elapsed = android.os.SystemClock.uptimeMillis() - start
                if (glitch && elapsed < MIN_LOADER_MS) delay(MIN_LOADER_MS - elapsed)
                ready = true
                ed.prewarmBackstage() // warm recents/explorer caches so the first backstage open is instant
            }
            XnotesTheme(ed.palette, ed.cornerStyle) {
                CompositionLocalProvider(com.xnotes.ui.LocalToolbarLook provides ed.toolbarLook, com.xnotes.ui.glass.LocalGlassLook provides ed.glassLook) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        if (ready) {
                            EditorScreen(
                                ed,
                                fullscreen = ed.fullscreen,
                                onToggleFullscreen = ed::toggleFullscreen,
                                incomingAction = pendingAction,
                                incomingActionSeq = pendingActionSeq,
                                onIncomingActionConsumed = { pendingAction = null },
                                lockedQuickNote = lockedQuickNote,
                                onRequestUnlock = ::requestUnlockThen,
                                onBindMockSession = { activeMockSession = it },
                                onMockVisibleChanged = { mockExamWindowVisible = it },
                            )
                            SideEffect { launched = true }
                        }
                        if (glitch) {
                            androidx.compose.animation.AnimatedVisibility(
                                visible = !ready,
                                enter = androidx.compose.animation.EnterTransition.None,
                                exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(280)),
                            ) {
                                com.xnotes.ui.XnotesLoader()
                            }
                        }
                        com.xnotes.ui.EyedropperOverlay()
                    }
                }
            }
        }
    }

    private var activeMockSession: com.xnotes.ui.mock.MockExamSession? = null
    private var mockExamWindowVisible: Boolean = false

    private fun isExamShieldLocked(): Boolean =
        mockExamWindowVisible && activeMockSession?.isSecurityLocked == true

    private fun isExamShieldRunning(): Boolean =
        mockExamWindowVisible && activeMockSession?.isActivelyRunning == true

    override fun onProvideAssistData(data: Bundle?) {
        if (isExamShieldLocked()) {
            data?.clear()
            return
        }
        super.onProvideAssistData(data)
    }

    override fun onProvideAssistContent(outContent: AssistContent?) {
        if (isExamShieldLocked()) {
            outContent?.webUri = null
            outContent?.clipData = null
            outContent?.structuredData = null
            return
        }
        super.onProvideAssistContent(outContent)
    }

    // Stylus side-button keys (Bluetooth/USI pens report the button only this way) are caught here,
    // before Compose focus routing, so the controller sees both press and release regardless of
    // which view holds focus. Other keys fall through to the normal dispatch.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (isExamShieldRunning()) {
            val blockedReason = com.xnotes.ui.mock.MockExamSecurityProbe.blockedExamKeyReason(event)
            if (blockedReason != null) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    activeMockSession?.onSecurityKey(blockedReason)
                }
                return true
            }
        }
        // The pen writes in whichever pane has the focus, so its button keys go to that pane too.
        if (editor?.active?.onStylusButtonKey(event) == true) return true
        if (editor?.active?.onVolumeKey(event) == true) return true
        // Ctrl+Shift+T brings back the tab closed last, wherever the keyboard is.
        val tabs = editor?.tabs
        if (tabs != null && tabs.enabled && event.keyCode == KeyEvent.KEYCODE_T && event.isCtrlPressed && event.isShiftPressed) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) tabs.reopenClosed()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private val eyedropperTouch by lazy { com.xnotes.ui.EyedropperTouch(window) }
    private val superTouch: (MotionEvent) -> Boolean = { super.dispatchTouchEvent(it) }

    // Older Samsung builds (seen on a Tab S6 Lite, Android 13; gone by Android 15) tag a stylus
    // stroke made with the S-Pen button held with proprietary action codes instead of DOWN/MOVE/UP,
    // so the view tree never opens a touch target and the whole stroke is dropped. Rewrite them
    // here, the last point they are intact, and dispatch normally. A no-op on every other device.
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (isExamShieldRunning() && ev.actionMasked != MotionEvent.ACTION_CANCEL) {
            val verdict = com.xnotes.ui.mock.MockExamSecurityProbe.inspectTouch(ev)
            if (verdict != com.xnotes.ui.mock.TouchVerdict.OK) {
                activeMockSession?.onSecurityTouch(verdict)
                return true
            }
        }
        StylusButtonLatch.clicks.onTouch(ev) // a side-button press with the pen tip down is a hold, never a click
        val standard = standardPenAction(ev.actionMasked)
        if (standard < 0 || ev.getToolType(0) != MotionEvent.TOOL_TYPE_STYLUS) {
            return eyedropperTouch.dispatch(ev, superTouch)
        }
        val rewritten = MotionEvent.obtain(ev)
        rewritten.action = standard
        try {
            return eyedropperTouch.dispatch(rewritten, superTouch)
        } finally {
            rewritten.recycle()
        }
    }

    // A note action or file arriving while we're already running: singleTask reuses this instance via onNewIntent.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyLockScreenPolicy(intent)
        parseIncomingAction(intent)?.let {
            pendingAction = it
            pendingActionSeq++
        }
    }

    private fun isDeviceLocked(): Boolean =
        runCatching { getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true }.getOrDefault(false)

    private fun setLockScreenVisibility(allow: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(allow)
            setTurnScreenOn(allow)
        }
    }

    private fun clearLockScreenMode() {
        lockedQuickNote = false
        setLockScreenVisibility(false)
    }

    private fun applyLockScreenPolicy(intent: Intent?) {
        val allowLocked = com.xnotes.ui.IncomingNoteIntent.isCreateNoteAction(intent?.action) && isDeviceLocked()
        lockedQuickNote = allowLocked
        setLockScreenVisibility(allowLocked)
    }

    private fun syncLockScreenMode() {
        if (lockedQuickNote && !isDeviceLocked()) clearLockScreenMode()
    }

    private fun requestUnlockThen(after: () -> Unit) {
        if (!isDeviceLocked()) {
            clearLockScreenMode()
            after()
            return
        }
        val km = getSystemService(KeyguardManager::class.java)
        if (km == null) {
            clearLockScreenMode()
            after()
            return
        }
        km.requestDismissKeyguard(
            this,
            object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    clearLockScreenMode()
                    after()
                }
            },
        )
    }

    private fun parseIncomingAction(intent: Intent?): com.xnotes.ui.IncomingNoteAction? {
        if (intent == null) return null
        val data = intent.data
        val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        val mime = com.xnotes.ui.IncomingNoteIntent.normalizeMime(intent.type)
        val resolvedDataMime = if (mime == null && data != null) {
            runCatching { contentResolver.getType(data) }.getOrNull()
        } else null
        val resolvedStreamMime = if (mime == null && stream != null) {
            runCatching { contentResolver.getType(stream) }.getOrNull()
        } else null
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
            ?: intent.getStringExtra(Intent.EXTRA_TITLE)
            ?: intent.getStringExtra(com.xnotes.ui.IncomingNoteIntent.EXTRA_GMS_NAME)
        val extraText = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        val useStylus = intent.getBooleanExtra(com.xnotes.ui.IncomingNoteIntent.EXTRA_USE_STYLUS_MODE, false)
        return com.xnotes.ui.IncomingNoteIntent.classify(
            action = intent.action,
            mimeType = intent.type,
            dataUri = data?.toString(),
            dataScheme = data?.scheme,
            resolvedDataMime = resolvedDataMime,
            dataDisplayName = data?.let { displayNameOf(contentResolver, it) },
            streamUri = stream?.toString(),
            streamScheme = stream?.scheme,
            resolvedStreamMime = resolvedStreamMime,
            streamDisplayName = stream?.let { displayNameOf(contentResolver, it) },
            subject = subject,
            extraText = extraText,
            useStylusMode = useStylus,
            defaultSharedTitle = getString(R.string.shared_note_default),
            defaultNoteTitle = getString(R.string.untitled),
        )
    }

    // uiMode is in configChanges, so a system dark/light flip lands here instead of recreating us.
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val night = newConfig.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        editor?.onSystemDarkModeChanged(night == android.content.res.Configuration.UI_MODE_NIGHT_YES)
        if (mockExamWindowVisible) {
            activeMockSession?.refreshSecurityEnvironment(isInMultiWindowMode, isInPictureInPictureMode)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) StylusButtonLatch.releaseKey() // a held pen key's key-up may not come back to this window
        if (hasFocus) {
            syncLockScreenMode()
            if (editor?.fullscreen == true) applyFullscreen(true) // re-hide transient bars after they swipe in
        }
    }

    override fun onPause() {
        super.onPause()
        editor?.persist()
    }

    override fun onDestroy() {
        editor?.retire() // the next activity waits for the saves this one began on pause
        super.onDestroy()
    }

    // Playback never goes on with Nitepad off screen; a split window that only lost focus is still on it.
    override fun onStart() {
        super.onStart()
        syncLockScreenMode()
        editor?.returnedToApp()
    }

    override fun onStop() {
        super.onStop()
        if (!isDeviceLocked()) clearLockScreenMode()
        com.xnotes.ui.AudioPlayback.pause()
        // The last moment Android lets a foreground service start, which a PDF's export runs under.
        editor?.leftApp()
    }

    @Suppress("DEPRECATION") // RUNNING_* still arrive below Android 14
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // The canvas keeps its rendered pages, so PDFium's pages and glyph caches and the decoded
        // images can go while the UI is hidden; they load again when something new is drawn.
        if (level >= TRIM_MEMORY_UI_HIDDEN || level == TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_RUNNING_CRITICAL) {
            com.xnotes.platform.PdfiumDocument.trimAll()
            com.xnotes.platform.ImageDecoder.trim()
        }
        // Hiding the UI is no reason to unload a tab; only memory running low is.
        if (level == TRIM_MEMORY_RUNNING_LOW || level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_MODERATE) {
            editor?.tabs?.trim()
        }
    }

    /** The status and navigation bars in the theme's desk colour, which Android 15 and later already show behind them. */
    private fun tintSystemBars(color: Int, light: Boolean) {
        @Suppress("DEPRECATION")
        window.statusBarColor = color
        @Suppress("DEPRECATION")
        window.navigationBarColor = color
        WindowInsetsControllerCompat(window, window.decorView).run {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }

    /** Prefers the highest refresh-rate display mode matching the current physical resolution (90/120/144 Hz). */
    private fun enableHighRefreshRate() {
        runCatching {
            val currentDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            } ?: return
            val active = currentDisplay.mode ?: return
            val best = currentDisplay.supportedModes
                .filter { it.physicalWidth == active.physicalWidth && it.physicalHeight == active.physicalHeight }
                .maxByOrNull { it.refreshRate } ?: return
            if (best.refreshRate > active.refreshRate + 0.5f) {
                val attrs = window.attributes
                if (attrs.preferredDisplayModeId != best.modeId) {
                    attrs.preferredDisplayModeId = best.modeId
                    window.attributes = attrs
                }
            }
        }
    }

    private fun applyFullscreen(fullscreen: Boolean) {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (fullscreen) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }
}

@Composable
private fun EditorScreen(
    editor: Editor,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    incomingAction: com.xnotes.ui.IncomingNoteAction? = null,
    incomingActionSeq: Int = 0,
    onIncomingActionConsumed: () -> Unit = {},
    lockedQuickNote: Boolean = false,
    onRequestUnlock: (() -> Unit) -> Unit = { it() },
    onBindMockSession: (com.xnotes.ui.mock.MockExamSession?) -> Unit = {},
    onMockVisibleChanged: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    // The LaTeX renderer resolves its fonts through the composition, so this is the
    // only place it can be built; the flow reaches it through MathRendering after.
    val mathDensity = LocalDensity.current
    // A formula is set one glyph run at a time, and runs like "x" and "=" recur across a note, so
    // the text measurer keeps far more layouts than its default eight.
    val mathText = androidx.compose.ui.text.rememberTextMeasurer(cacheSize = 256)
    val mathFonts = com.xnotes.platform.LatexInternals.defaultFonts()
    LaunchedEffect(mathDensity, mathText, mathFonts) {
        // The fonts come a moment before the bytes that measure them exactly; setting formulas between would set them twice.
        if (mathFonts.mainBytes == null) kotlinx.coroutines.delay(MATH_FONT_WAIT_MS)
        com.xnotes.platform.MathRendering.install(mathDensity, mathText, mathFonts)
        editor.refreshFlowMath()
    }
    // Backstage is the root of the stack; the editor is pushed on top only when a note is open
    // (editor.noteOpen). Every launch starts on backstage.
    var backstageView by remember { mutableStateOf(com.xnotes.ui.BackstageView.HOME) }
    val examSideSession = remember(context) { com.xnotes.ui.ExamSideSession(context) }
    DisposableEffect(examSideSession) { onDispose { examSideSession.destroy() } }
    val spotifySession = remember(context) {
        if (BuildConfig.ENABLE_SPOTIFY) com.xnotes.ui.SpotifySession(context) else null
    }
    if (BuildConfig.ENABLE_SPOTIFY && spotifySession != null) {
        DisposableEffect(spotifySession) { onDispose { spotifySession.destroy() } }
    }
    val mockExamSession = remember(context) { com.xnotes.ui.mock.MockExamSession(context) }
    DisposableEffect(mockExamSession) {
        onBindMockSession(mockExamSession)
        onDispose {
            onBindMockSession(null)
            onMockVisibleChanged(false)
            mockExamSession.destroy()
        }
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(mockExamSession, lifecycleOwner) {
        val act = context as? android.app.Activity
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
                mockExamSession.onAppPause()
            } else if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                mockExamSession.refreshSecurityEnvironment(
                    act?.isInMultiWindowMode == true,
                    act?.isInPictureInPictureMode == true,
                )
                mockExamSession.onAppResume()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var activeCompanion by remember { mutableStateOf<CompanionPane?>(null) }
    val examSideOpen = activeCompanion == CompanionPane.EXAMSIDE
    val mockTestOpen = activeCompanion == CompanionPane.MOCK_TEST
    val spotifyOpen = BuildConfig.ENABLE_SPOTIFY && activeCompanion == CompanionPane.SPOTIFY
    val sidePaneState = remember { CompanionSplitState() }
    var showShareChooser by remember { mutableStateOf(false) }
    var guardAction by remember { mutableStateOf<GuardRequest?>(null) }
    var pendingAfterSave by remember { mutableStateOf<(() -> Unit)?>(null) }
    // The pane an image was picked for, and where a long-press menu asked it to land. Held together
    // so the picker's result lands in the pane that opened it, whatever the focus does meanwhile.
    var pendingInsert by remember { mutableStateOf<PendingInsert?>(null) }
    // The same, for the infinite canvas.
    var pendingCanvasInsert by remember { mutableStateOf<PendingInsert?>(null) }
    // The pane and page a side-panel "Insert PDF" picked a file for.
    var pendingPdfInsert by remember { mutableStateOf<PendingPdfInsert?>(null) }
    var pendingShareUri by remember { mutableStateOf<String?>(null) }
    var pendingSaveCopyUri by remember { mutableStateOf<String?>(null) }
    // A finished PDF render awaiting a SAF "Save as" destination (open-note / file / pages export).
    var pendingExportTemp by remember { mutableStateOf<java.io.File?>(null) }
    // In-flight PDF render; drives the progress dialog, null hides it.
    var exportProgress by remember { mutableStateOf<ExportProgress?>(null) }
    // The running export's coroutine and its own cancel flag. Each export gets a fresh flag so a new
    // export can abort the previous one (set its flag, then join it) without un-cancelling itself.
    var exportJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var exportCancel by remember { mutableStateOf<java.util.concurrent.atomic.AtomicBoolean?>(null) }
    // The pane whose page indices await a SAF "Save as" destination (side-panel page export).
    var pendingExportPages by remember { mutableStateOf<PendingPages?>(null) }
    val scope = rememberCoroutineScope()
    val resolver = context.contentResolver
    val rwFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    // Which pane a "Save as" writes: the focused one at the moment the picker opened.
    var savePane by remember { mutableStateOf(editor) }
    val createLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        uri?.let {
            runCatching { resolver.takePersistableUriPermission(it, rwFlags) }
            val name = displayNameOf(resolver, it)
            runCatching { resolver.openOutputStream(it, "wt")?.use { o -> savePane.save(o, it.toString(), name) } }
                .onSuccess { val p = pendingAfterSave; pendingAfterSave = null; p?.invoke() }
                .onFailure { editor.message = context.getString(R.string.err_save_note); pendingAfterSave = null }
        }
    }

    // "Save as" for a note that is a PDF: the copy is an xnotes PDF too, exported off the main thread.
    val createPdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri ->
        uri?.let {
            runCatching { resolver.takePersistableUriPermission(it, rwFlags) }
            savePane.savePdfAs(it.toString(), displayNameOf(resolver, it)) { ok ->
                val p = pendingAfterSave
                pendingAfterSave = null
                if (ok) p?.invoke()
            }
        }
    }

    // "Import PDF" takes one file or many. One keeps the old flow: remember the pick and show the name
    // dialog at once, with the (possibly large) copy happening at Save under the "Importing PDF…" loader.
    // Many skips naming altogether (each note takes its source file's name) and the explorer imports
    // them one at a time, so the picked list never becomes a list of open PDFs.
    val importPdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        fun stemOf(u: android.net.Uri) = com.xnotes.core.util.Paths.stem(displayNameOf(resolver, u) ?: "Document")
        when {
            uris.isEmpty() -> Unit
            uris.size == 1 -> editor.requestImport(stemOf(uris[0]), uris[0].toString())
            else -> editor.requestImports(uris.map { com.xnotes.ui.PendingImport(stemOf(it), it.toString()) })
        }
        if (uris.isNotEmpty()) {
            backstageView = com.xnotes.ui.BackstageView.HOME
            editor.tabs.showHome() // land on backstage to name the single pick, or to run the batch
        }
    }
    // A PDF "Save as" destination. The note is already rendered into [pendingExportTemp]
    // (off-thread, behind the progress dialog), so the picker just chooses where to copy it —
    // shared by the open-note export, the explorer-file export, and side-panel page saves.
    val savePdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri ->
        val temp = pendingExportTemp; pendingExportTemp = null
        if (temp != null) {
            if (uri != null) {
                val ok = runCatching { resolver.openOutputStream(uri)?.use { o -> temp.inputStream().use { it.copyTo(o) } } != null }.getOrDefault(false)
                editor.message = if (ok) context.getString(R.string.exported_pdf) else context.getString(R.string.err_export_pdf)
            }
            temp.delete() // discard the temp whether saved or the picker was dismissed
        }
    }

    // Explorer picks waiting on their destination, chosen first so a big zip streams straight to it rather than through the cache.
    var pendingPdfs by remember { mutableStateOf<PendingPdfs?>(null) }
    fun exportPicked(uri: Uri?) {
        val pending = pendingPdfs; pendingPdfs = null
        val root = editor.browseRoot
        if (uri == null || pending == null || root == null) return
        pending.onStarted()
        scope.launch {
            val r = editor.exportPdfsAsync(root, pending.picked, uri.toString())
            when {
                r.cancelled -> null
                r.found == 0 -> context.getString(R.string.no_notes_to_export)
                !r.kept -> context.getString(R.string.err_export_pdf)
                com.xnotes.ui.lonePdf(pending.picked) != null -> context.getString(R.string.exported_pdf)
                r.written < r.found -> context.getString(R.string.exported_some_pdfs, r.written, r.found)
                else -> context.resources.getQuantityString(R.plurals.exported_pdfs, r.written, r.written)
            }?.let { editor.message = it }
        }
    }
    val exportPdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { exportPicked(it) }
    val exportZipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { exportPicked(it) }

    // Save a copy of an explorer file (a note or a canvas) elsewhere.
    val saveCopyLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        val src = pendingSaveCopyUri; pendingSaveCopyUri = null
        if (uri != null && src != null) {
            runCatching { resolver.openOutputStream(uri)?.use { o -> editor.copyFileTo(src, o) } }
                .onFailure { editor.message = context.getString(R.string.err_save_copy) }
        }
    }

    // Save a single selected page as a PNG.
    val savePageImageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png"),
    ) { uri ->
        val pending = pendingExportPages; pendingExportPages = null
        val index = pending?.pages?.firstOrNull()
        if (uri != null && pending != null && index != null) {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val ok = runCatching {
                    val png = pending.editor.pageImagePng(index) ?: return@runCatching false
                    resolver.openOutputStream(uri)?.use { it.write(png) } != null
                }.getOrDefault(false)
                if (!ok) editor.message = context.getString(R.string.err_save_image)
            }
        }
    }

    // Save several selected pages as individual PNGs into a folder the user picks.
    val savePagesImagesTreeLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { treeUri ->
        val pending = pendingExportPages; pendingExportPages = null
        if (treeUri != null && pending != null && pending.pages.isNotEmpty()) {
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val stem = pending.editor.title
                val saved = runCatching {
                    val parent = android.provider.DocumentsContract.buildDocumentUriUsingTree(
                        treeUri, android.provider.DocumentsContract.getTreeDocumentId(treeUri),
                    )
                    var n = 0
                    for (index in pending.pages) {
                        val png = pending.editor.pageImagePng(index) ?: continue
                        val name = "%s-p%02d.png".format(stem, index + 1)
                        val file = android.provider.DocumentsContract.createDocument(resolver, parent, "image/png", name) ?: continue
                        resolver.openOutputStream(file)?.use { it.write(png) }
                        n++
                    }
                    n
                }.getOrDefault(0)
                editor.message = if (saved > 0) context.resources.getQuantityString(R.plurals.saved_images, saved, saved) else context.getString(R.string.err_save_images)
            }
        }
    }

    val insertImageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val pending = pendingInsert; pendingInsert = null
        if (uri != null && pending != null) {
            runCatching {
                resolver.openInputStream(uri)?.use { s -> pending.editor.insertImageAt(s.readBytes(), pending.at) }
            }.onFailure { editor.message = context.getString(R.string.err_read_image) }
        }
    }

    // Recording asks for the microphone the first time, and on Android 13 and later for notifications
    // too, since the recording shows one while xnotes is off screen. Refusing notifications still records.
    // A PDF's pages are drawn again after xnotes leaves the screen, under a notification that Android 13
    // and later only show when allowed. Asked once, for the first PDF edited, and not before that note is
    // closed: a system dialog over the page would take the pen mid-stroke.
    val pdfNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { editor.pdfNotificationsAsked() }
    LaunchedEffect(editor.askPdfNotifications, editor.noteOpen, editor.tabs.home) {
        if (!editor.askPdfNotifications || (editor.noteOpen && !editor.tabs.home)) return@LaunchedEffect
        val missing = android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (missing) pdfNotifications.launch(android.Manifest.permission.POST_NOTIFICATIONS) else editor.pdfNotificationsAsked()
    }
    var pendingRecordPane by remember { mutableStateOf<Editor?>(null) }
    // Notifications are asked for once a run when only they are missing; the system stops asking after two refusals anyway.
    var askedNotifications by remember { mutableStateOf(false) }
    val activity = context as? android.app.Activity
    val recordPermissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val pane = pendingRecordPane
        pendingRecordPane = null
        if (pane == null) return@rememberLauncherForActivityResult
        if (grants[android.Manifest.permission.RECORD_AUDIO] == true) {
            pane.startRecording()
        } else {
            // Once Android stops asking, only Settings can grant it, so the message offers the way there.
            val asks = activity?.let { androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(it, android.Manifest.permission.RECORD_AUDIO) } == true
            val settings = context.getString(R.string.mic_settings) to {
                runCatching {
                    context.startActivity(
                        Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                Unit
            }
            pane.say(context.getString(R.string.err_mic_needed), if (asks) null else settings)
        }
    }

    // A recording saved out of the note: its file copied as it is, off the main thread.
    var pendingSaveAudio by remember { mutableStateOf<Pair<Editor, com.xnotes.core.model.AudioItem>?>(null) }
    val saveAudioLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pending = pendingSaveAudio
        pendingSaveAudio = null
        if (uri == null || pending == null) return@rememberLauncherForActivityResult
        val (pane, item) = pending
        val file = item.audio.file
        scope.launch {
            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } != null }.getOrDefault(false)
            }
            pane.say(context.getString(if (ok) R.string.audio_saved else R.string.err_save_audio))
        }
    }

    // An audio file to attach, for the pane that asked; the editor copies it off the main thread.
    var pendingAudioPane by remember { mutableStateOf<Editor?>(null) }
    val attachAudioLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val pane = pendingAudioPane
        pendingAudioPane = null
        if (uri != null && pane != null) pane.attachAudio(uri)
    }

    // A PDF picked from a page's menu in the side panel; its pages go in right after that page.
    val insertPdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val pending = pendingPdfInsert; pendingPdfInsert = null
        if (uri != null && pending != null) scope.launch { pending.editor.insertPdfAfter(pending.after, uri.toString()) }
    }

    // Images picked for the sticker library (multi-select), stored on disk by the editor.
    val addStickersLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { uri ->
            runCatching { resolver.openInputStream(uri)?.use { s -> editor.addSticker(s.readBytes()) } }
                .onFailure { editor.message = context.getString(R.string.err_read_image) }
        }
    }

    // A user Helix code theme (.toml), parsed + stored by the editor.
    val importCodeThemeLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { resolver.openInputStream(uri)?.use { it.readBytes() } }
                .getOrNull()
                ?.let { editor.importCodeTheme(it, displayNameOf(resolver, uri)) }
                ?: run { editor.message = context.getString(R.string.err_read_file) }
        }
    }

    // A user page template (.xtemplate, plain or packaged), checked and stored in the template library.
    val importTemplateLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) editor.importTemplate(uri)
    }

    // A picture made into a one-image cover or page template, whichever the New note screen asked for.
    var pendingTemplateKind by remember { mutableStateOf(com.xnotes.core.template.TemplateKind.PAGE) }
    val templateFromImageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) editor.templateFromImage(uri, pendingTemplateKind)
    }

    // A user font (.ttf/.otf), stored + registered by the editor.
    val importFontLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { resolver.openInputStream(uri)?.use { it.readBytes() } }
                .getOrNull()
                ?.let { editor.importFont(it, displayNameOf(resolver, uri)) }
                ?: run { editor.message = context.getString(R.string.err_read_file) }
        }
    }

    // Grant a folder for the in-app explorer (a one-time system folder picker).
    val pickRootLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let {
            runCatching { resolver.takePersistableUriPermission(it, rwFlags) }
            editor.updateBrowseRoot(it.toString())
        }
    }

    /** Open the "Save as" picker for [target], remembering which pane its result belongs to. */
    fun launchSaveAs(target: Editor) {
        savePane = target
        if (target.openIsPdf) createPdfLauncher.launch("${target.title}.pdf") else createLauncher.launch("${target.title}.xnote")
    }

    fun saveOrPrompt() {
        val target = editor.active
        val uri = target.currentUri
        if (uri == null) { launchSaveAs(target); return }
        // The write is off the main thread now, so the Save-As fallback fires from its callback.
        target.saveToThen(uri) { ok -> if (!ok) launchSaveAs(target) }
    }

    // The prompt is about one pane's note, so it asks about — and saves — the pane being acted on.
    fun guarded(target: Editor = editor.active, action: () -> Unit) {
        when {
            // A canvas keeps its own autosave, and dirty/autosaveUri describe the paged buffer
            // underneath it, so asking about those here would prompt over a note nobody is looking at.
            target.canvasOpen -> action()
            target.autosaveUri != null -> action() // autosaved notes are flushed on doc-swap; no prompt
            target.dirty -> guardAction = GuardRequest(target, action)
            else -> action()
        }
    }

    /** Run [action] once every open pane has settled its unsaved changes, prompting one at a time. */
    fun guardedAll(action: () -> Unit) {
        val panes = editor.openPanes
        fun step(i: Int) {
            if (i >= panes.size) action() else guarded(panes[i]) { step(i + 1) }
        }
        step(0)
    }

    // A settings backup written where the user picks, or read and held for the go-ahead to apply it.
    val exportSettingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { resolver.openOutputStream(uri, "wt")?.use { editor.exportSettings(it) } != null }.getOrDefault(false)
            }
            editor.message = context.getString(if (ok) R.string.settings_exported else R.string.err_export_settings)
        }
    }
    var pendingBackup by remember { mutableStateOf<Editor.SettingsBackup?>(null) }
    val importSettingsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val backup = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { resolver.openInputStream(uri)?.use { editor.readSettingsBackup(it) } }.getOrNull()
            }
            if (backup == null) editor.message = context.getString(R.string.err_import_settings) else pendingBackup = backup
        }
    }

    // A photo the camera app is taking, into a cache file handed to it, for the pane that asked.
    // Stored as a saveable path so activity recreation while the camera is open does not drop it.
    var pendingPhotoPath by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingPhotoSecondary by rememberSaveable { mutableStateOf(false) }
    val takePhotoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        val path = pendingPhotoPath ?: return@rememberLauncherForActivityResult
        val isSecondary = pendingPhotoSecondary
        pendingPhotoPath = null
        pendingPhotoSecondary = false
        val file = java.io.File(path)
        val pane = (if (isSecondary) editor.secondary else null) ?: editor
        scope.launch {
            val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                (if (taken) runCatching { file.readBytes() }.getOrNull() else null).also { file.delete() }
            }
            if (bytes == null || bytes.isEmpty()) {
                if (taken) pane.say(context.getString(R.string.err_take_photo))
                return@launch
            }
            if (!pane.noteOpen) {
                pane.newNote()
                pane.selectTool(com.xnotes.core.tools.Tool.PEN)
            }
            if (pane.canvasOpen) pane.infinite.insertImage(bytes) else pane.insertImageAt(bytes, null)
        }
    }

    fun takePhoto(pane: Editor) {
        val file = runCatching {
            val dir = java.io.File(context.cacheDir, "camera").apply { mkdirs() }
            java.io.File(dir, "photo-${System.currentTimeMillis()}.jpg")
        }.getOrNull() ?: return
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        pendingPhotoPath = file.absolutePath
        pendingPhotoSecondary = pane === editor.secondary
        try {
            takePhotoLauncher.launch(uri)
        } catch (_: android.content.ActivityNotFoundException) {
            pendingPhotoPath = null
            pendingPhotoSecondary = false
            file.delete()
            pane.message = context.getString(R.string.err_no_camera)
        } catch (_: SecurityException) {
            pendingPhotoPath = null
            pendingPhotoSecondary = false
            file.delete()
            pane.message = context.getString(R.string.err_no_camera)
        }
    }

    fun startPhotoNote() {
        activeCompanion = null
        val launch = {
            editor.newNote()
            editor.selectTool(com.xnotes.core.tools.Tool.PEN)
            takePhoto(editor)
        }
        if (editor.tabs.enabled || lockedQuickNote) {
            editor.persist()
            launch()
        } else {
            guarded { launch() }
        }
    }

    // An image picked for the infinite canvas: read the bytes and hand them straight over.
    val insertCanvasImageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val pending = pendingCanvasInsert; pendingCanvasInsert = null
        if (uri == null || pending == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { resolver.openInputStream(uri)?.use { input -> input.readBytes() } }.getOrNull()
            }
            if (bytes != null) pending.editor.infinite.insertImage(bytes, pending.at)
        }
    }

    val tabs = editor.tabs

    /** Open a stored file in a tab; with tabs off it takes the place of what was open, asked about first. */
    fun openTreeFile(uriStr: String, onShown: ((Editor) -> Unit)? = null) {
        if (tabs.enabled) tabs.open(uriStr, onShown = onShown) else guardedAll { tabs.openOnly(uriStr, onShown = onShown) }
    }

    /** Open two picked files together as a split pair, focused on the first. */
    fun openSplit(firstUri: String, secondUri: String) {
        editor.splitRatio = 0.5f
        if (tabs.enabled) tabs.openPair(firstUri, secondUri) else guardedAll { tabs.openPair(firstUri, secondUri, only = true) }
    }

    /** Closes the tabs [ids], asking about each that would lose edits, shown first so the user sees what is asked about. */
    fun closeTabs(ids: List<Long>) {
        val ask = ids.filter { tabs.needsSaving(it) }
        tabs.close(ids - ask.toSet())
        val first = ask.firstOrNull() ?: return
        tabs.reveal(first) { pane -> guarded(pane) { tabs.close(listOf(first)); closeTabs(ask.drop(1)) } }
    }

    val tabBar = remember { com.xnotes.ui.TabBarState() }

    /** Home, every tab set aside; with tabs off in place of what was open, asked about first. */
    fun goHome() {
        val show = { if (tabs.enabled) tabs.showHome() else guardedAll { tabs.closeAll() } }
        if (lockedQuickNote) onRequestUnlock(show) else show()
    }

    fun stemOf(uriStr: String): String =
        com.xnotes.core.util.Paths.stem(displayNameOf(resolver, Uri.parse(uriStr)) ?: "Note")

    /**
     * The kind of the stored document at [uriStr], read from its file name, falling back to a note
     * for anything unrecognizable. Every place that has to name a copy of that file goes through
     * here: spelling an extension at the call site is how an `.xcanvas` ended up shared as `.xnote`.
     */
    fun kindOf(uriStr: String): com.xnotes.core.util.DocumentKind =
        com.xnotes.core.util.DocumentKind.ofName(displayNameOf(resolver, Uri.parse(uriStr)).orEmpty())
            ?: com.xnotes.core.util.DocumentKind.NOTE

    /** What the export dialog counts for the stored document at [uriStr]: a note's pages, a canvas's items. */
    fun countingOf(uriStr: String): String = ExportProgress.countingFor(kindOf(uriStr))

    // Render a PDF off the main thread into a temp file behind a cancellable progress dialog;
    // only once it finishes does [onReady] run — opening the SAF picker or a share sheet.
    // Dismissing the dialog flips this export's cancel flag, which aborts the page loop AND the
    // write stream, so the half-written temp is discarded. A fresh export first aborts and joins any
    // previous one, so they never overlap. [shareDir] picks the cache subdir: FileProvider only
    // exposes cache/share, so shares render there; plain "save" exports use cache/export.
    fun runPdfExport(
        stem: String,
        shareDir: Boolean,
        counting: String = "page",
        render: (java.io.OutputStream, (Int, Int) -> Unit, () -> Boolean) -> Unit,
        onReady: (java.io.File) -> Unit,
    ) {
        val prevJob = exportJob
        val prevCancel = exportCancel
        val cancel = java.util.concurrent.atomic.AtomicBoolean(false)
        exportCancel = cancel // the dialog's Cancel flips THIS export's flag
        exportProgress = ExportProgress(0, 0, counting) // show the dialog at once; the render fills in the real total
        exportJob = scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            // Abort any still-running previous export (its write stream throws on the next buffer) and
            // wait for it to fully unwind before we touch the shared temp dir — no overlapping saves.
            prevCancel?.set(true)
            prevJob?.join()
            val dir = java.io.File(context.cacheDir, if (shareDir) "share" else "export").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() } // keep only the file this export produces
            val temp = java.io.File(dir, "$stem.pdf")
            val ok = runCatching {
                java.io.FileOutputStream(temp).use { fo ->
                    // Abort the (otherwise uninterruptible) PdfBox save the moment Cancel is tapped.
                    val o = com.xnotes.platform.CancellableOutputStream(fo) { cancel.get() }
                    render(o, { done, total -> if (!cancel.get()) exportProgress = ExportProgress(done, total, counting) }, { cancel.get() })
                }
            }.isSuccess
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (exportCancel === cancel) exportProgress = null // only the latest export owns the dialog
                when {
                    cancel.get() -> temp.delete()
                    ok -> onReady(temp)
                    else -> { temp.delete(); if (exportCancel === cancel) editor.message = context.getString(R.string.err_export_pdf) }
                }
            }
        }
    }

    fun launchShare(file: java.io.File, stem: String, mime: String) {
        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, context.getString(R.string.share_named, stem)))
    }

    /**
     * Bring the pages of the PDFs among [uris] level with their notes, behind the export dialog
     * when any is behind, then run [then] off the main thread: what leaves xnotes as a PDF shows
     * what the note holds. Cancelling the dialog, or an export that fails, stops short of [then].
     */
    fun freshenThen(uris: List<String>, then: suspend () -> Unit) {
        val cancel = java.util.concurrent.atomic.AtomicBoolean(false)
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val behind = uris.filter { runCatching { editor.pdfNeedsExport(it) }.getOrDefault(false) }
            var level = true
            if (behind.isNotEmpty()) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    exportCancel = cancel
                    exportProgress = ExportProgress(0, -1, "page")
                }
                for (u in behind) {
                    if (cancel.get()) break
                    val shown = { f: Float -> if (!cancel.get()) exportProgress = ExportProgress((f * 1000).toInt().coerceIn(0, 999), -1, "page") }
                    level = editor.freshenPdf(u, shown) { cancel.get() } && level
                }
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    if (exportCancel === cancel) exportProgress = null
                }
            }
            when {
                cancel.get() -> Unit
                !level -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { editor.message = context.getString(R.string.err_share_note) }
                else -> then()
            }
        }
    }

    fun shareFile(uriStr: String, asPdf: Boolean) {
        val stem = stemOf(uriStr)
        // A PDF goes out as the file it is, its pages drawn again first when they are behind its note.
        if (kindOf(uriStr) == com.xnotes.core.util.DocumentKind.PDF) {
            freshenThen(listOf(uriStr)) {
                val file = runCatching {
                    val dir = java.io.File(context.cacheDir, "share").apply { mkdirs() }
                    dir.listFiles()?.forEach { it.delete() }
                    java.io.File(dir, "$stem.pdf").also { f -> java.io.FileOutputStream(f).use { o -> editor.copyFileTo(uriStr, o) } }
                }.getOrNull()
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    if (file == null || runCatching { launchShare(file, stem, "application/pdf") }.isFailure) {
                        editor.message = context.getString(R.string.err_share_note)
                    }
                }
            }
            return
        }
        if (asPdf) {
            // Render with progress, then share the finished PDF (writes into cache/share for FileProvider).
            runPdfExport(stem, shareDir = true, counting = countingOf(uriStr),
                render = { o, prog, cancel -> editor.exportFileToPdf(uriStr, o, prog, cancel) },
                onReady = { temp -> runCatching { launchShare(temp, stem, "application/pdf") }.onFailure { editor.message = context.getString(R.string.err_share_note) } })
        } else {
            // Sharing the bundle itself is just a fast byte copy — no render, no dialog needed. It
            // keeps the source's own extension, so a canvas is shared as a canvas.
            runCatching {
                val dir = java.io.File(context.cacheDir, "share").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() } // keep only the file we're about to share
                val file = java.io.File(dir, "$stem${kindOf(uriStr).suffix}")
                java.io.FileOutputStream(file).use { o -> editor.copyFileTo(uriStr, o) }
                launchShare(file, stem, "application/octet-stream")
            }.onFailure { editor.message = context.getString(R.string.err_share_note) }
        }
    }

    // Share several stored files at once, each as the bundle it is (no PDF render for a batch).
    fun shareFiles(uris: List<String>) {
        if (uris.isEmpty()) return
        // The PDFs among them have their pages drawn again first, where they are behind.
        freshenThen(uris) {
            val intent = runCatching {
                val dir = java.io.File(context.cacheDir, "share").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val auth = "${context.packageName}.fileprovider"
                val taken = HashSet<String>()
                val out = ArrayList<Uri>()
                var allPdf = true
                for (u in uris) {
                    val stem = stemOf(u)
                    val kind = kindOf(u)
                    if (kind != com.xnotes.core.util.DocumentKind.PDF) allPdf = false
                    val suffix = kind.suffix
                    var name = "$stem$suffix"
                    var n = 2
                    while (!taken.add(name.lowercase())) name = "$stem (${n++})$suffix"
                    val file = java.io.File(dir, name)
                    java.io.FileOutputStream(file).use { o -> editor.copyFileTo(u, o) }
                    out.add(androidx.core.content.FileProvider.getUriForFile(context, auth, file))
                }
                Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = if (allPdf) "application/pdf" else "application/octet-stream"
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, out)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }.getOrNull()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (intent != null) context.startActivity(Intent.createChooser(intent, context.resources.getQuantityString(R.plurals.share_n_notes, uris.size, uris.size))) else editor.message = context.getString(R.string.err_share_notes)
            }
        }
    }

    // Share the selected side-panel pages: as one PDF, or as one/many PNGs (ACTION_SEND_MULTIPLE).
    fun sharePages(from: Editor, pages: List<Int>, asPdf: Boolean) {
        if (pages.isEmpty()) return
        val stem = from.title
        if (asPdf) {
            runPdfExport(stem, shareDir = true,
                render = { o, prog, cancel -> from.exportPagesToPdf(pages, o, prog, cancel) },
                onReady = { temp -> runCatching { launchShare(temp, stem, "application/pdf") }.onFailure { editor.message = context.getString(R.string.err_share_pages) } })
            return
        }
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val auth = "${context.packageName}.fileprovider"
            val intent = runCatching {
                val dir = java.io.File(context.cacheDir, "share").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                val uris = ArrayList<Uri>()
                for (index in pages) {
                    val png = from.pageImagePng(index) ?: continue
                    val file = java.io.File(dir, "%s-p%02d.png".format(stem, index + 1))
                    java.io.FileOutputStream(file).use { it.write(png) }
                    uris.add(androidx.core.content.FileProvider.getUriForFile(context, auth, file))
                }
                when {
                    uris.isEmpty() -> null
                    uris.size == 1 -> Intent(Intent.ACTION_SEND).apply { type = "image/png"; putExtra(Intent.EXTRA_STREAM, uris[0]); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                    else -> Intent(Intent.ACTION_SEND_MULTIPLE).apply { type = "image/png"; putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                }
            }.getOrNull()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (intent != null) context.startActivity(Intent.createChooser(intent, context.getString(R.string.share_named, stem))) else editor.message = context.getString(R.string.err_share_pages)
            }
        }
    }

    fun savePagesAsPdf(from: Editor, pages: List<Int>) {
        if (pages.isEmpty()) return
        runPdfExport(from.title, shareDir = false,
            render = { o, prog, cancel -> from.exportPagesToPdf(pages, o, prog, cancel) },
            onReady = { temp -> pendingExportTemp = temp; savePdfLauncher.launch("${from.title}.pdf") })
    }

    // One page -> a single PNG (CreateDocument); several -> a folder the user picks (one PNG per page).
    fun savePagesAsImages(from: Editor, pages: List<Int>) {
        if (pages.isEmpty()) return
        pendingExportPages = PendingPages(from, pages)
        if (pages.size == 1) savePageImageLauncher.launch("%s-p%02d.png".format(from.title, pages[0] + 1))
        else savePagesImagesTreeLauncher.launch(null)
    }

    // Every shortcut acts on the focused pane, so the same KeyActions serve both of them.
    editor.keyActions = remember {
        Editor.KeyActions(
            newNote = { guarded { editor.active.newNote() } },
            open = { backstageView = com.xnotes.ui.BackstageView.HOME; goHome() },
            save = { saveOrPrompt() },
            saveAs = { launchSaveAs(editor.active) },
            exportPdf = {
                val from = editor.active
                runPdfExport(from.title, shareDir = false,
                    render = { o, prog, cancel -> from.exportPdf(o, prog, cancel) },
                    onReady = { temp -> pendingExportTemp = temp; savePdfLauncher.launch("${from.title}.pdf") })
            },
            preferences = { backstageView = com.xnotes.ui.BackstageView.PREFERENCES; goHome() },
            fullscreen = onToggleFullscreen,
        )
    }

    // A window over this screen that shows messages itself takes them while it is open.
    LaunchedEffect(editor.message, editor.messageHosts) {
        if (editor.messageHosts == 0) editor.showMessage(snackbar)
    }
    // The second pane raises its own messages; surface them through the same snackbar.
    val secondaryMessage = editor.secondary?.message
    val secondaryHosts = editor.secondary?.messageHosts ?: 0
    LaunchedEffect(secondaryMessage, secondaryHosts) {
        if (secondaryMessage != null && secondaryHosts == 0) {
            snackbar.showSnackbar(secondaryMessage)
            editor.secondary?.message = null
        }
    }

    var pendingTextImport by remember { mutableStateOf<com.xnotes.ui.PendingTextImport?>(null) }
    var readingIncomingText by remember { mutableStateOf(false) }
    var savingIncomingText by remember { mutableStateOf(false) }
    var appendTargets by remember { mutableStateOf<List<com.xnotes.ui.AppendNoteTarget>>(emptyList()) }
    var loadingAppendTargets by remember { mutableStateOf(false) }

    // Handles inbound ACTION_CREATE_NOTE, shared plain text (ACTION_SEND text/plain),
    // opened .txt files (ACTION_VIEW text/plain), and existing PDF/markdown imports.
    LaunchedEffect(incomingActionSeq, incomingAction) {
        val action = incomingAction ?: return@LaunchedEffect
        onIncomingActionConsumed()
        when (action) {
            is com.xnotes.ui.IncomingNoteAction.ImportFile -> {
                val src = Uri.parse(action.uri)
                val name = withContext(Dispatchers.IO) { displayNameOf(resolver, src) }
                val resolvedMime = withContext(Dispatchers.IO) {
                    com.xnotes.ui.IncomingNoteIntent.normalizeMime(runCatching { resolver.getType(src) }.getOrNull())
                }
                val markdown = resolvedMime in com.xnotes.ui.IncomingNoteIntent.MARKDOWN_TYPES ||
                    name?.substringAfterLast('.', "")?.lowercase() in com.xnotes.ui.IncomingNoteIntent.MARKDOWN_EXTENSIONS
                val stem = com.xnotes.core.util.Paths.stem(name ?: "Document")
                if (editor.browseRoot == null) editor.useInternalStorage()
                editor.requestImport(stem, src.toString(), markdown)
                backstageView = com.xnotes.ui.BackstageView.HOME
                goHome()
            }
            is com.xnotes.ui.IncomingNoteAction.CreateNote -> {
                activeCompanion = null
                val openFresh = {
                    editor.newNote()
                    editor.selectTool(
                        if (action.useStylusMode) com.xnotes.core.tools.Tool.PEN
                        else com.xnotes.core.tools.Tool.TEXT,
                    )
                    if (!action.initialText.isNullOrBlank()) {
                        editor.appendPlainText(action.initialText, separatorBlankLine = false)
                    }
                    if (action.launchCamera) {
                        takePhoto(editor)
                    }
                }
                if (tabs.enabled || lockedQuickNote) {
                    editor.persist()
                    openFresh()
                } else {
                    guarded { openFresh() }
                }
            }
            is com.xnotes.ui.IncomingNoteAction.ImportImage -> {
                val src = Uri.parse(action.uri)
                val maxBytes = 32 * 1024 * 1024
                val bytes = withContext(Dispatchers.IO) {
                    runCatching {
                        resolver.openInputStream(src)?.use { input ->
                            val out = java.io.ByteArrayOutputStream()
                            val buf = ByteArray(16 * 1024)
                            var total = 0
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                total += n
                                if (total > maxBytes) return@use null
                                out.write(buf, 0, n)
                            }
                            out.toByteArray()
                        }
                    }.getOrNull()
                }
                if (bytes == null || bytes.isEmpty()) {
                    editor.say(context.getString(R.string.err_import_image))
                } else {
                    activeCompanion = null
                    val openFresh = {
                        editor.newNote()
                        editor.selectTool(com.xnotes.core.tools.Tool.PEN)
                        editor.insertImageAt(bytes, null)
                        if (!action.caption.isNullOrBlank()) {
                            editor.appendPlainText(action.caption, separatorBlankLine = true)
                        }
                    }
                    if (tabs.enabled || lockedQuickNote) {
                        editor.persist()
                        openFresh()
                    } else {
                        guarded { openFresh() }
                    }
                }
            }
            is com.xnotes.ui.IncomingNoteAction.ImportText -> {
                if (action.text != null) {
                    pendingTextImport = com.xnotes.ui.PendingTextImport(
                        defaultTitle = action.defaultTitle,
                        text = action.text,
                        fromFile = action.fromFile,
                    )
                } else if (action.streamUri != null) {
                    readingIncomingText = true
                    val loaded = try {
                        withContext(Dispatchers.IO) { editor.readPlainText(action.streamUri) }
                    } finally {
                        // readingIncomingText stays checked below so Cancel aborts opening the dialog.
                    }
                    val stillWaiting = readingIncomingText
                    readingIncomingText = false
                    if (!stillWaiting) return@LaunchedEffect
                    if (loaded == null) {
                        editor.say(context.getString(R.string.err_import_text))
                    } else {
                        pendingTextImport = com.xnotes.ui.PendingTextImport(
                            defaultTitle = action.defaultTitle,
                            text = loaded,
                            fromFile = action.fromFile,
                        )
                    }
                }
            }
        }
    }

    LaunchedEffect(pendingTextImport, lockedQuickNote) {
        if (pendingTextImport == null || lockedQuickNote) {
            appendTargets = emptyList()
            loadingAppendTargets = false
            return@LaunchedEffect
        }
        loadingAppendTargets = true
        val initial = mutableListOf<com.xnotes.ui.AppendNoteTarget>()
        for (pane in listOfNotNull(editor, editor.secondary)) {
            if (pane.noteOpen && !pane.canvasOpen && !pane.readOnly) {
                initial.add(
                    com.xnotes.ui.AppendNoteTarget(
                        uri = pane.shownUri,
                        title = pane.shownName ?: context.getString(R.string.untitled),
                        subtitle = null,
                        isOpen = true,
                        pane = pane,
                    ),
                )
            }
        }
        appendTargets = initial.toList()
        val root = editor.browseRoot
        if (root != null) {
            val stored = withContext(Dispatchers.IO) { editor.listAppendableNotes(root) }
            val merged = initial.toMutableList()
            for ((entry, where) in stored) {
                if (merged.any { t -> t.uri != null && editor.isSameDocument(t.uri, entry.documentUri) }) continue
                merged.add(
                    com.xnotes.ui.AppendNoteTarget(
                        uri = entry.documentUri,
                        title = com.xnotes.core.util.Paths.stem(entry.name),
                        subtitle = where,
                        isOpen = false,
                        pane = null,
                    ),
                )
            }
            appendTargets = merged
        }
        loadingAppendTargets = false
    }

    // In fullscreen the window runs edge to edge and the swipe-in system bars are transient, so
    // zero the content insets: otherwise their inset animates 0 -> N -> 0 and resizes the canvas,
    // forcing a re-render every time the bars hide. Non-fullscreen keeps the normal bar insets.
    // A DOCKED keyboard lifts only the open panes (the bottom format bar rides right above it) and
    // the snackbar; Home stays put and the keyboard slides over it. A floating keyboard reports no
    // inset. Insets are consumed below so inner imePadding only adds what the bars don't cover.
    val contentInsets = if (fullscreen) WindowInsets(0, 0, 0, 0) else WindowInsets.systemBars
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar, Modifier.windowInsetsPadding(WindowInsets.ime.exclude(contentInsets))) },
        contentWindowInsets = contentInsets,
    ) { inner ->
        // Preferences reach these from Home and from the tray's sheet over a note.
        val importCodeTheme = { importCodeThemeLauncher.launch(arrayOf("*/*")) }
        val importFont = { importFontLauncher.launch(arrayOf("*/*")) }
        val backup = { export: Boolean ->
            if (export) {
                val slug = context.getString(R.string.app_name).lowercase(java.util.Locale.US)
                exportSettingsLauncher.launch("$slug-settings-${java.time.LocalDate.now()}.zip")
            }
            else importSettingsLauncher.launch(arrayOf("application/zip", "application/octet-stream"))
        }
        val editorVisible = !tabs.home && (editor.noteOpen || editor.secondary?.noteOpen == true)
        fun importExamSidePdf(stem: String, uriStr: String) {
            if (editor.browseRoot == null) editor.useInternalStorage()
            editor.requestImport(stem, uriStr, markdown = false)
            if (activeCompanion == CompanionPane.EXAMSIDE) activeCompanion = null
            backstageView = com.xnotes.ui.BackstageView.HOME
            tabs.showHome() // match importPdfLauncher: land on Home to name the PDF without closing the open note
        }
        fun openNoteWith(pane: CompanionPane) {
            activeCompanion = pane
            val tabId = tabs.strip.current ?: tabs.strip.order.firstOrNull()
            if (tabId != null) tabs.select(tabId)
            else guarded { editor.newNote() }
        }
        val spotifyVisiblyMounted = BuildConfig.ENABLE_SPOTIFY && (
            (!editorVisible && backstageView == com.xnotes.ui.BackstageView.SPOTIFY) ||
                (editorVisible && spotifyOpen)
            )
        val mockVisible = (!editorVisible && backstageView == com.xnotes.ui.BackstageView.MOCK_TESTS) ||
            (editorVisible && activeCompanion == CompanionPane.MOCK_TEST)
        var hadMockVisible by remember { mutableStateOf(false) }
        LaunchedEffect(mockVisible) {
            onMockVisibleChanged(mockVisible)
            val act = context as? android.app.Activity
            if (mockVisible) {
                hadMockVisible = true
                mockExamSession.refreshSecurityEnvironment(
                    act?.isInMultiWindowMode == true,
                    act?.isInPictureInPictureMode == true,
                )
            } else if (hadMockVisible) {
                // Brief debounce so Rough Sheet / expand pane transitions that flip editorVisible
                // and activeCompanion across adjacent frames do not count as leaving the exam.
                kotlinx.coroutines.delay(220L)
                mockExamSession.pauseExam(recordLeave = true, leaveReason = "Switched away from Mock Tests")
            }
        }
        val prefKeepAwake = remember(editor.prefsVersion) { editor.preferences.keepScreenOn }
        val mockRunning = mockVisible && mockExamSession.isActivelyRunning
        val mockSecure = mockVisible && mockExamSession.isSecurityLocked
        val keepAwake = (editorVisible && prefKeepAwake) || mockRunning
        val hostView = androidx.compose.ui.platform.LocalView.current
        DisposableEffect(hostView, keepAwake) {
            hostView.keepScreenOn = keepAwake
            onDispose { hostView.keepScreenOn = false }
        }
        DisposableEffect(hostView, mockSecure) {
            val act = context as? android.app.Activity
            val win = act?.window
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            var displayListener: DisplayManager.DisplayListener? = null
            if (mockSecure) {
                win?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    runCatching { win?.setHideOverlayWindows(true) }
                }
                win?.decorView?.filterTouchesWhenObscured = true
                val listener = object : DisplayManager.DisplayListener {
                    private fun refresh() = mockExamSession.refreshSecurityEnvironment(
                        act?.isInMultiWindowMode == true,
                        act?.isInPictureInPictureMode == true,
                    )
                    override fun onDisplayAdded(displayId: Int) = refresh()
                    override fun onDisplayRemoved(displayId: Int) = refresh()
                    override fun onDisplayChanged(displayId: Int) = refresh()
                }
                displayListener = listener
                runCatching {
                    dm?.registerDisplayListener(listener, android.os.Handler(android.os.Looper.getMainLooper()))
                }
            }
            onDispose {
                if (mockSecure) {
                    win?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        runCatching { win?.setHideOverlayWindows(false) }
                    }
                    win?.decorView?.filterTouchesWhenObscured = false
                    displayListener?.let { runCatching { dm?.unregisterDisplayListener(it) } }
                }
            }
        }
        Box(modifier = Modifier.fillMaxSize().padding(inner).consumeWindowInsets(contentInsets)) {
            if (BuildConfig.ENABLE_SPOTIFY && spotifySession != null) {
                com.xnotes.ui.SpotifyKeepAliveHost(
                    session = spotifySession,
                    parked = spotifySession.started && !spotifyVisiblyMounted,
                    onExternalStop = {
                        spotifySession.stopAndReset()
                        if (activeCompanion == CompanionPane.SPOTIFY) activeCompanion = null
                        if (backstageView == com.xnotes.ui.BackstageView.SPOTIFY) {
                            backstageView = com.xnotes.ui.BackstageView.HOME
                        }
                    },
                )
            }
            // BASE LAYER: backstage stays composed underneath to preserve scroll state, while
            // skipping draw commands whenever an opaque open note occludes it or during a locked quick note.
            val deskColor = editor.palette.desk.toComposeColor()
            Box(
                Modifier
                    .fillMaxSize()
                    .drawWithContent {
                        when {
                            editorVisible -> Unit
                            lockedQuickNote -> drawRect(deskColor)
                            else -> drawContent()
                        }
                    },
            ) {
            com.xnotes.ui.Backstage(
                editor = editor,
                view = backstageView,
                onSelectView = { backstageView = it },
                onExitApp = { (context as? android.app.Activity)?.finish() },
                onImportCodeTheme = importCodeTheme,
                onImportFont = importFont,
                onBackup = backup,
                onImportPdf = { importPdfLauncher.launch(arrayOf("application/pdf")) },
                onPhotoNote = { startPhotoNote() },
                onOpenFile = { uri -> openTreeFile(uri) },
                onPickRoot = { pickRootLauncher.launch(null) },
                // A PDF is shared as the file it is; only a note or a canvas has a second form to offer.
                onShareFile = { uri ->
                    if (kindOf(uri) == com.xnotes.core.util.DocumentKind.PDF) {
                        shareFile(uri, asPdf = false)
                    } else {
                        pendingShareUri = uri
                        showShareChooser = true
                    }
                },
                onSaveCopyFile = { uri -> pendingSaveCopyUri = uri; saveCopyLauncher.launch("${stemOf(uri)}${kindOf(uri).suffix}") },
                onExportFilePdf = { uri ->
                    runPdfExport(stemOf(uri), shareDir = false, counting = countingOf(uri),
                        render = { o, prog, cancel -> editor.exportFileToPdf(uri, o, prog, cancel) },
                        onReady = { temp -> pendingExportTemp = temp; savePdfLauncher.launch("${stemOf(uri)}.pdf") })
                },
                onOpenSplit = { first, second -> guardedAll { openSplit(first, second) } },
                onShareFiles = { uris -> shareFiles(uris) },
                onOpenBeside = { uri ->
                    val first = tabs.strip.current?.let { tabs[it]?.uri }
                    when {
                        first == null || editor.isSameDocument(first, uri) -> null
                        tabs.enabled -> { { tabs.openBeside(uri) } }
                        else -> { { openSplit(first, uri) } }
                    }
                },
                onExportPdfs = { picked, name, onStarted ->
                    pendingPdfs = PendingPdfs(picked, onStarted)
                    val lone = com.xnotes.ui.lonePdf(picked)
                    if (lone != null) exportPdfLauncher.launch("${com.xnotes.core.util.DocumentKind.stripSuffix(lone.name)}.pdf")
                    else exportZipLauncher.launch("$name.zip")
                },
                onImportTemplate = { importTemplateLauncher.launch(arrayOf("*/*")) },
                onTemplateFromImage = { kind ->
                    pendingTemplateKind = kind
                    templateFromImageLauncher.launch(arrayOf("image/*"))
                },
                examSide = examSideSession,
                examSideMounted = !editorVisible,
                onSolveWithNote = { openNoteWith(CompanionPane.EXAMSIDE) },
                onImportExamSidePdf = ::importExamSidePdf,
                spotify = spotifySession,
                spotifyMounted = !editorVisible,
                onListenWithNote = { openNoteWith(CompanionPane.SPOTIFY) },
                mockExam = mockExamSession,
                mockExamMounted = !editorVisible,
                onMockRoughSheet = { openNoteWith(CompanionPane.MOCK_TEST) },
                onOpenExamSideUrl = { url ->
                    examSideSession.openUrl(url)
                    backstageView = com.xnotes.ui.BackstageView.EXAMSIDE
                },
            )
            }

            // TOP LAYER: the open panes (toolbar + canvas each), pushed over backstage. Back acts on
            // the focused pane; its handlers live here so — composed after backstage — they win while
            // a note is open. Compose runs the last enabled handler first.
            val focused = editor.active
            if (editorVisible) {
                // With no inner editor or companion pane up, Back returns to the lock screen during a
                // locked quick note, or goes Home (closing the pane when tabs are off) once unlocked.
                BackHandler(enabled = activeCompanion == null && focused.editingField == null && !focused.flowEditingActive) {
                    if (lockedQuickNote) {
                        editor.persist()
                        (context as? android.app.Activity)?.moveTaskToBack(true)
                    } else if (tabs.enabled) {
                        tabs.showHome()
                    } else {
                        guarded(focused) { tabs.tabIn(focused)?.let { tabs.close(listOf(it.id)) } }
                    }
                }
                // While ExamSIDE is docked beside the note, Back steps through its history first, then closes the pane.
                BackHandler(enabled = examSideOpen && focused.editingField == null && !focused.flowEditingActive) {
                    if (examSideSession.canGoBack) examSideSession.goBack() else activeCompanion = null
                }
                // While a mock test is docked beside the rough sheet, Back pauses the clock and returns to the note.
                BackHandler(enabled = mockTestOpen && focused.editingField == null && !focused.flowEditingActive) {
                    mockExamSession.pauseExam()
                    activeCompanion = null
                }
                // While Spotify is docked beside the note, Back steps through its popup/history first, then hides the pane.
                if (BuildConfig.ENABLE_SPOTIFY && spotifySession != null) {
                    BackHandler(enabled = spotifyOpen && focused.editingField == null && !focused.flowEditingActive) {
                        if (spotifySession.canHandleBack) spotifySession.goBack() else activeCompanion = null
                    }
                }
                // A live flow caret session ends next (flushing its typing burst).
                BackHandler(enabled = focused.flowEditingActive) { focused.flowText.endSession() }
                // While a text box is open, Back commits-or-dismisses it (and hides the keyboard).
                BackHandler(enabled = focused.editingField != null) { focused.commitText() }
            }

            var splitPickerPane by remember { mutableStateOf<Editor?>(null) }
            var aiSheetOpen by remember { mutableStateOf(false) }
            var aiHistoryMode by remember { mutableStateOf(false) }
            var aiRequest by remember { mutableStateOf<com.xnotes.ui.AiRequest?>(null) }
            var aiCropFrame by remember { mutableStateOf<android.graphics.Bitmap?>(null) }

            val openAiWithText: (String) -> Unit = { txt ->
                aiHistoryMode = false
                aiRequest = com.xnotes.ui.AiRequest(text = txt)
                aiSheetOpen = true
            }
            SideEffect {
                editor.onAskAiText = openAiWithText
                editor.secondary?.onAskAiText = openAiWithText
            }

            fun captureFrameForAi() {
                val act = context as? android.app.Activity ?: return
                val win = act.window ?: return
                val decor = win.decorView
                if (decor.width <= 0 || decor.height <= 0) return
                val bmp = android.graphics.Bitmap.createBitmap(decor.width, decor.height, android.graphics.Bitmap.Config.ARGB_8888)
                fun fallbackDraw() {
                    runCatching {
                        val c = android.graphics.Canvas(bmp)
                        decor.draw(c)
                        aiCropFrame = bmp
                    }
                }
                val started = runCatching {
                    android.view.PixelCopy.request(
                        win,
                        bmp,
                        { result ->
                            if (result == android.view.PixelCopy.SUCCESS) {
                                aiCropFrame = bmp
                            } else {
                                fallbackDraw()
                            }
                        },
                        android.os.Handler(android.os.Looper.getMainLooper()),
                    )
                }.isSuccess
                if (!started) fallbackDraw()
            }

            val latestToggleFullscreen by rememberUpdatedState(onToggleFullscreen)
            val spotifyStarted = BuildConfig.ENABLE_SPOTIFY && spotifySession?.started == true
            val actions = remember(fullscreen, examSideOpen, spotifyOpen, spotifyStarted, lockedQuickNote, editor, tabs, context) {
            PaneActions(
                fullscreen = fullscreen,
                onToggleFullscreen = { latestToggleFullscreen() },
                examSideOpen = examSideOpen,
                onToggleExamSide = {
                    val toggle = { activeCompanion = if (activeCompanion == CompanionPane.EXAMSIDE) null else CompanionPane.EXAMSIDE }
                    if (lockedQuickNote) onRequestUnlock(toggle) else toggle()
                },
                spotifyOpen = spotifyOpen,
                spotifyRunning = spotifyStarted,
                onToggleSpotify = if (BuildConfig.ENABLE_SPOTIFY) {
                    {
                        val toggle = { activeCompanion = if (activeCompanion == CompanionPane.SPOTIFY) null else CompanionPane.SPOTIFY }
                        if (lockedQuickNote) onRequestUnlock(toggle) else toggle()
                    }
                } else null,
                onOpenBackstage = {
                    val open = {
                        backstageView = com.xnotes.ui.BackstageView.HOME
                        if (tabs.enabled) tabs.showHome() else guardedAll { tabs.closeAll() }
                    }
                    if (lockedQuickNote) onRequestUnlock(open) else open()
                },
                // The pane's ✕ takes its tab out of the split; with tabs off it closes it, as before.
                onClosePane = { pane ->
                    if (tabs.enabled) tabs.separatePane(pane)
                    else guarded(pane) { tabs.tabIn(pane)?.let { tabs.close(listOf(it.id)) } }
                },
                onOpenSplitPicker = { pane -> splitPickerPane = pane },
                onAskAiCrop = { captureFrameForAi() },
                onOpenAiHistory = {
                    aiHistoryMode = true
                    aiRequest = null
                    aiSheetOpen = true
                },
                onInsertImage = { pane, at ->
                    pendingInsert = PendingInsert(pane, at)
                    insertImageLauncher.launch(arrayOf("image/*"))
                },
                onInsertCanvasImage = { pane, at ->
                    pendingCanvasInsert = PendingInsert(pane, at)
                    insertCanvasImageLauncher.launch(arrayOf("image/*"))
                },
                onTakePhoto = { pane -> takePhoto(pane) },
                onShareImage = { file ->
                    runCatching { launchShare(file, file.nameWithoutExtension, "image/png") }
                        .onFailure { editor.message = context.getString(R.string.err_share_image) }
                },
                onOpenFile = { _, uri -> openTreeFile(uri) },
                onAddStickers = { addStickersLauncher.launch(arrayOf("image/*")) },
                onInsertAudio = { pane ->
                    pendingAudioPane = pane
                    attachAudioLauncher.launch(arrayOf("audio/*", "application/ogg"))
                },
                onSaveAudio = { pane, item ->
                    pendingSaveAudio = pane to item
                    saveAudioLauncher.launch(audioFileName(item))
                },
                onShareAudio = { pane, item ->
                    scope.launch {
                        val shared = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching {
                                val dir = java.io.File(context.cacheDir, "share").apply { mkdirs() }
                                java.io.File(dir, audioFileName(item)).also { item.audio.file.copyTo(it, overwrite = true) }
                            }.getOrNull()
                        }
                        if (shared == null) pane.say(context.getString(R.string.err_share_audio))
                        else runCatching { launchShare(shared, item.name, audioMime(item.audio.ext)) }.onFailure { pane.say(context.getString(R.string.err_share_audio)) }
                    }
                },
                onRecordAudio = { pane ->
                    val mic = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                    val wanted = buildList {
                        if (!mic) add(android.Manifest.permission.RECORD_AUDIO)
                        if (android.os.Build.VERSION.SDK_INT >= 33 &&
                            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) !=
                            android.content.pm.PackageManager.PERMISSION_GRANTED
                        ) add(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                    if (mic && wanted.isEmpty()) {
                        pane.startRecording()
                    } else if (mic && !askedNotifications) {
                        askedNotifications = true
                        pendingRecordPane = pane
                        recordPermissions.launch(arrayOf(android.Manifest.permission.RECORD_AUDIO) + wanted)
                    } else if (mic) {
                        pane.startRecording()
                    } else {
                        pendingRecordPane = pane
                        recordPermissions.launch(wanted.toTypedArray())
                    }
                },
                onImportTemplate = { importTemplateLauncher.launch(arrayOf("*/*")) },
                onTemplateFromImage = { kind ->
                    pendingTemplateKind = kind
                    templateFromImageLauncher.launch(arrayOf("image/*"))
                },
                onSharePages = { pane, pages, asPdf -> sharePages(pane, pages, asPdf) },
                onSavePagesAsPdf = { pane, pages -> savePagesAsPdf(pane, pages) },
                onSavePagesAsImages = { pane, pages -> savePagesAsImages(pane, pages) },
                onInsertPdf = { pane, after ->
                    pendingPdfInsert = PendingPdfInsert(pane, after)
                    insertPdfLauncher.launch(arrayOf("application/pdf"))
                },
            )
            }
            if (editorVisible) {
                Box(Modifier.fillMaxSize().then(SwallowTouches)) {
                    Column(Modifier.fillMaxSize()) {
                        if (!lockedQuickNote && com.xnotes.ui.stripShown(tabs, editor.tray)) com.xnotes.ui.TabBar(editor, tabBar, onClose = ::closeTabs)
                        CompanionSplitLayout(
                            state = sidePaneState,
                            activeCompanion = activeCompanion,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            note = {
                                CompositionLocalProvider(
                                    com.xnotes.ui.LocalClosePaneLabel provides if (tabs.enabled) R.string.tab_out_of_split else R.string.close_pane,
                                ) { SplitHost(editor, actions) }
                            },
                            companion = { companion ->
                                when (companion) {
                                    CompanionPane.EXAMSIDE -> com.xnotes.ui.ExamSidePane(
                                        session = examSideSession,
                                        compactPane = true,
                                        onSwapSides = { sidePaneState.leading = !sidePaneState.leading },
                                        onExpand = {
                                            activeCompanion = null
                                            backstageView = com.xnotes.ui.BackstageView.EXAMSIDE
                                            goHome()
                                        },
                                        onClose = { activeCompanion = null },
                                        onImportPdf = ::importExamSidePdf,
                                        onMessage = { editor.say(it) },
                                        mounted = true,
                                        handleBack = false,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    CompanionPane.MOCK_TEST -> com.xnotes.ui.mock.MockExamPane(
                                        session = mockExamSession,
                                        compactPane = true,
                                        onSwapSides = { sidePaneState.leading = !sidePaneState.leading },
                                        onExpand = {
                                            activeCompanion = null
                                            backstageView = com.xnotes.ui.BackstageView.MOCK_TESTS
                                            goHome()
                                        },
                                        onClose = {
                                            mockExamSession.pauseExam()
                                            activeCompanion = null
                                        },
                                        onOpenExamSideUrl = { url ->
                                            examSideSession.openUrl(url)
                                            activeCompanion = CompanionPane.EXAMSIDE
                                        },
                                        onMessage = { editor.say(it) },
                                        mounted = true,
                                        handleBack = false,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                    CompanionPane.SPOTIFY -> if (BuildConfig.ENABLE_SPOTIFY && spotifySession != null) {
                                        com.xnotes.ui.SpotifyPane(
                                            session = spotifySession,
                                            compactPane = true,
                                            onSwapSides = { sidePaneState.leading = !sidePaneState.leading },
                                            onExpand = {
                                                activeCompanion = null
                                                backstageView = com.xnotes.ui.BackstageView.SPOTIFY
                                                goHome()
                                            },
                                            onClose = { activeCompanion = null },
                                            onStopAndClose = {
                                                spotifySession.stopAndReset()
                                                activeCompanion = null
                                            },
                                            onMessage = { editor.say(it) },
                                            mounted = true,
                                            handleBack = false,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                            },
                        )
                    }
                    if (!lockedQuickNote && com.xnotes.ui.stripShown(tabs, editor.tray)) com.xnotes.ui.TabDragLayer(editor, tabBar)
                    if (editor.tray.preferencesOpen) {
                        com.xnotes.ui.PreferencesSheet(
                            editor,
                            top = if (com.xnotes.ui.stripShown(tabs, editor.tray)) com.xnotes.ui.STRIP_H else 0.dp,
                            onImportCodeTheme = importCodeTheme,
                            onImportFont = importFont,
                            onBackup = backup,
                        )
                    }
                    splitPickerPane?.let { pane ->
                        val curUri = pane.currentUri
                        com.xnotes.ui.SplitNotePickerDialog(
                            editor = editor,
                            currentUri = curUri,
                            onPick = { pickedUri ->
                                splitPickerPane = null
                                if (tabs.enabled) {
                                    tabs.openBeside(pickedUri)
                                } else if (curUri != null) {
                                    openSplit(curUri, pickedUri)
                                } else {
                                    openTreeFile(pickedUri)
                                }
                            },
                            onDismiss = { splitPickerPane = null },
                        )
                    }
                    aiCropFrame?.let { frame ->
                        com.xnotes.ui.AiCropOverlay(
                            frame = frame,
                            onConfirm = { cropped ->
                                aiCropFrame = null
                                aiHistoryMode = false
                                aiRequest = com.xnotes.ui.AiRequest(image = cropped)
                                aiSheetOpen = true
                            },
                            onCancel = { aiCropFrame = null },
                        )
                    }
                    if (aiSheetOpen) {
                        com.xnotes.ui.AiAssistantSheet(
                            request = aiRequest,
                            showHistoryInitially = aiHistoryMode,
                            onDismiss = { aiSheetOpen = false },
                        )
                    }
                }
            }
        }
    }
    // A PDF another app has written to since Nitepad last did: which version it opens as is asked first.
    listOfNotNull(editor, editor.secondary).forEach { pane ->
        if (pane.pdfConflict != null) {
            com.xnotes.ui.SheetDialog(
                title = stringResource(R.string.pdf_changed_title),
                onDismiss = { pane.leavePdfConflict() },
                width = 360.dp,
                text = stringResource(R.string.pdf_changed_body),
                gap = 8.dp,
                foot = { com.xnotes.ui.SheetButton(stringResource(R.string.cancel), Modifier.fillMaxWidth()) { pane.leavePdfConflict() } },
            ) {
                com.xnotes.ui.DialogChoice(stringResource(R.string.pdf_changed_keep_theirs), stringResource(R.string.pdf_changed_keep_theirs_detail)) {
                    scope.launch { pane.keepTheirPdf() }
                }
                com.xnotes.ui.DialogChoice(stringResource(R.string.pdf_changed_keep_ours), stringResource(R.string.pdf_changed_keep_ours_detail)) {
                    scope.launch { pane.keepOurPdf() }
                }
            }
        }
        // The same of a PDF being made into a note: which version the note is made from.
        pane.pdfVersionQuestion?.let { asked ->
            com.xnotes.ui.SheetDialog(
                title = stringResource(if (asked.several) R.string.pdf_changed_some_title else R.string.pdf_changed_title),
                onDismiss = { pane.answerPdfVersion(null) },
                width = 360.dp,
                text = stringResource(if (asked.several) R.string.pdf_changed_notes_body else R.string.pdf_changed_note_body),
                gap = 8.dp,
                foot = { com.xnotes.ui.SheetButton(stringResource(R.string.cancel), Modifier.fillMaxWidth()) { pane.answerPdfVersion(null) } },
            ) {
                com.xnotes.ui.DialogChoice(stringResource(R.string.pdf_changed_keep_theirs), stringResource(R.string.pdf_changed_keep_theirs_detail)) {
                    pane.answerPdfVersion(com.xnotes.ui.PdfVersion.THEIRS)
                }
                com.xnotes.ui.DialogChoice(stringResource(R.string.pdf_changed_note_ours), stringResource(R.string.pdf_changed_note_ours_detail)) {
                    pane.answerPdfVersion(com.xnotes.ui.PdfVersion.OURS)
                }
            }
        }
    }
    if (showShareChooser) {
        val shareUri = pendingShareUri
        // Remembered because resolving the kind is a SAF query, and this is composition.
        val shareSuffix = remember(shareUri) {
            shareUri?.let { kindOf(it).suffix } ?: com.xnotes.core.util.DocumentKind.NOTE.suffix
        }
        val share = { asPdf: Boolean -> showShareChooser = false; pendingShareUri = null; shareUri?.let { shareFile(it, asPdf) } }
        com.xnotes.ui.SheetDialog(
            title = stringResource(R.string.share_note),
            onDismiss = { showShareChooser = false; pendingShareUri = null },
            text = stringResource(R.string.share_as, shareUri?.let { stemOf(it) } ?: ""),
            foot = {
                com.xnotes.ui.DialogButtons {
                    DialogButton(stringResource(R.string.file_of_kind, shareSuffix), com.xnotes.ui.ButtonKind.CHOICE) { share(false) }
                    DialogButton("PDF", com.xnotes.ui.ButtonKind.CHOICE) { share(true) }
                }
                com.xnotes.ui.SheetButton(stringResource(R.string.cancel), Modifier.fillMaxWidth()) { showShareChooser = false; pendingShareUri = null }
            },
        )
    }
    pendingBackup?.let { backup ->
        com.xnotes.ui.SheetDialog(
            title = stringResource(R.string.import_settings_title),
            onDismiss = { pendingBackup = null },
            text = stringResource(R.string.import_settings_confirm),
            foot = {
                com.xnotes.ui.ConfirmButtons(stringResource(R.string.replace), { pendingBackup = null }) {
                    pendingBackup = null
                    editor.applySettingsBackup(backup)
                }
            },
        )
    }
    // The memory budget would unload a tab whose edits nothing else keeps: Discard or Save, and no Cancel.
    tabs.unloadAsk?.let { id ->
        val title = tabs.titleOf(id)
        com.xnotes.ui.SheetDialog(
            title = title,
            onDismiss = {},
            text = stringResource(R.string.tab_unload_body, title),
            foot = {
                com.xnotes.ui.DialogButtons {
                    DialogButton(stringResource(R.string.discard), com.xnotes.ui.ButtonKind.DISCARD) { tabs.answerUnload(save = false) {} }
                    DialogButton(stringResource(R.string.save), com.xnotes.ui.ButtonKind.CONFIRM) {
                        tabs.answerUnload(save = true) { unsaved -> tabs.reveal(unsaved) { pane -> launchSaveAs(pane) } }
                    }
                }
            },
        )
    }
    guardAction?.let { request ->
        val guarded = request.editor
        val action = request.action
        com.xnotes.ui.SheetDialog(
            title = stringResource(R.string.unsaved_changes),
            onDismiss = { guardAction = null },
            text = stringResource(R.string.unsaved_changes_prompt, guarded.title),
            foot = {
                com.xnotes.ui.DialogButtons {
                    DialogButton(stringResource(R.string.discard), com.xnotes.ui.ButtonKind.DISCARD) { guardAction = null; action() }
                    DialogButton(stringResource(R.string.cancel)) { guardAction = null }
                    DialogButton(stringResource(R.string.save), com.xnotes.ui.ButtonKind.CONFIRM) {
                        guardAction = null
                        val uri = guarded.currentUri
                        if (uri != null) {
                            // Off-thread: what the prompt was guarding runs once the bytes have landed.
                            guarded.saveToThen(uri) { action() }
                        } else {
                            pendingAfterSave = action
                            launchSaveAs(guarded)
                        }
                    }
                }
            },
        )
    }
    exportProgress?.let { p ->
        PdfExportDialog(done = p.done, total = p.total, counting = p.counting, onCancel = {
            exportCancel?.set(true) // abort this export's page loop AND its write stream
            exportProgress = null   // hide at once; the job then discards the half-written temp
        })
    }
    editor.batchExport?.let { p -> PdfBatchExportDialog(p) { editor.cancelBatchExport() } }
    // Either pane may be importing: a PDF inserted into its note.
    if (readingIncomingText) {
        SpinnerDialog(stringResource(R.string.import_text_reading), onCancel = { readingIncomingText = false })
    }
    val textImport = pendingTextImport
    if (textImport != null) {
        com.xnotes.ui.IncomingTextImportDialog(
            pending = textImport,
            targets = appendTargets,
            loadingTargets = loadingAppendTargets,
            saving = savingIncomingText,
            allowAppendExisting = !lockedQuickNote,
            onDismiss = {
                if (!savingIncomingText) pendingTextImport = null
            },
            onCreateNew = { chosenName ->
                if (savingIncomingText) return@IncomingTextImportDialog
                savingIncomingText = true
                scope.launch {
                    val result = try {
                        if (editor.browseRoot == null) editor.useInternalStorage()
                        val root = editor.browseRoot
                        if (root == null) {
                            null
                        } else {
                            withContext(Dispatchers.IO) {
                                val rootDocId = editor.browseRootDocId(root)
                                val created = editor.createPlainTextNoteFile(root, rootDocId, chosenName, textImport.text)
                                created?.let { it to stemOf(it) }
                            }
                        }
                    } finally {
                        savingIncomingText = false
                    }
                    if (result != null) {
                        val (createdUri, savedLabel) = result
                        editor.refreshTree()
                        pendingTextImport = null
                        openTreeFile(createdUri)
                        editor.say(context.getString(R.string.note_text_saved, savedLabel))
                    } else {
                        editor.say(context.getString(R.string.err_save_text_note))
                    }
                }
            },
            onAppendTo = { target ->
                if (savingIncomingText) return@IncomingTextImportDialog
                val livePane = target.pane
                val matchesLive = livePane != null &&
                    livePane.noteOpen &&
                    !livePane.canvasOpen &&
                    (target.uri == null || livePane.shownUri?.let { editor.isSameDocument(it, target.uri) } == true)
                if (livePane != null && matchesLive) {
                    tabs.tabIn(livePane)?.let { tabs.select(it.id) }
                    val ok = livePane.appendPlainText(textImport.text)
                    pendingTextImport = null
                    editor.say(
                        if (ok) context.getString(R.string.note_text_appended, target.title)
                        else context.getString(R.string.err_append_text_note),
                    )
                } else if (target.uri != null) {
                    val payload = textImport.text
                    val targetTitle = target.title
                    val targetUri = target.uri
                    pendingTextImport = null
                    openTreeFile(targetUri) { pane ->
                        val ok = pane.appendPlainText(payload)
                        editor.say(
                            if (ok) context.getString(R.string.note_text_appended, targetTitle)
                            else context.getString(R.string.err_append_text_note),
                        )
                    }
                }
            },
        )
    }
    val importer = editor.takeIf { it.importing } ?: editor.secondary?.takeIf { it.importing }
    // Not while it waits on which version of a changed PDF to take: that dialog stands alone.
    if (importer != null && importer.pdfVersionQuestion == null) {
        // A batch counts files, so it gets a determinate ring; a single import has nothing to count.
        val batch = importer.importProgress
        if (batch != null) PdfImportBatchDialog(batch.done, batch.total) { importer.cancelImportInProgress() }
        else PdfImportDialog(
            label = importer.busyWith ?: if (importer.pendingImport?.markdown == true) R.string.importing_markdown else R.string.importing_pdf,
            onCancel = { importer.cancelImportInProgress() }, // the stream-copy stops at its next buffer
        )
    }
    // Tapping a note reads it off-thread (editor.opening). Only show the spinner once the read has run
    // long enough to matter, so opening a small note never flashes a dialog; a big PDF gets the loader.
    var showOpening by remember { mutableStateOf(false) }
    val opening = editor.opening || editor.secondary?.opening == true
    LaunchedEffect(opening) {
        if (opening) { delay(160); showOpening = opening } else showOpening = false
    }
    if (showOpening && opening) {
        SpinnerDialog(stringResource(R.string.opening_note), onCancel = {
            // Discard whichever pane's note is still being read when it returns.
            editor.cancelOpenInProgress()
            editor.secondary?.cancelOpenInProgress()
            showOpening = false // dismiss at once; opening clears as the reads unwind
        })
    }
    // A dirty note is flushed off-thread on close/pause; show the saving overlay only once the write is
    // slow enough to matter, so closing a small note never flashes a dialog.
    var showSaving by remember { mutableStateOf(false) }
    val saving = editor.savingNote || editor.secondary?.savingNote == true
    LaunchedEffect(saving) {
        if (saving) { delay(160); showSaving = saving } else showSaving = false
    }
    if (showSaving && saving) SavingDialog()
}

/** A pending "unsaved changes" prompt: the pane it asks about, and what to run once it's settled. */
private class GuardRequest(val editor: Editor, val action: () -> Unit)

/** A picked image on its way into [editor], at [at] when a long-press chose the spot. */
private class PendingInsert(val editor: Editor, val at: com.xnotes.core.geometry.Pt?)

/** Side-panel pages of [editor] waiting on a SAF "Save as" destination. */
private class PendingPages(val editor: Editor, val pages: List<Int>)

/** A side-panel "Insert PDF" waiting on the picker: the pane, and the page its pages go after. */
private class PendingPdfInsert(val editor: Editor, val after: Int)

/** Explorer picks waiting on the file their PDFs go to; [onStarted] runs once one is chosen. */
private class PendingPdfs(val picked: List<com.xnotes.ui.BrowseEntry>, val onStarted: () -> Unit)

/**
 * A running PDF export's progress: [done] of [total], and what those are. [counting] exists because
 * a canvas has no pages to count — it exports as one, and reports the items it is drawing instead —
 * so the dialog cannot assume the unit. `total < 0` marks the final write phase, where [done] is a
 * 0..1000 permille of the output bytes.
 */
private class ExportProgress(val done: Int, val total: Int, val counting: String) {
    companion object {
        /** What a document of [kind] counts on its way out. */
        fun countingFor(kind: com.xnotes.core.util.DocumentKind): String =
            if (kind == com.xnotes.core.util.DocumentKind.CANVAS) "item" else "page"
    }
}

/**
 * A tap here, or any pen stroke, lets the side panel's page selection go; a finger that scrolls or
 * pinches keeps it. Watched on the way in and never consumed, so whatever is under it still acts.
 */
private fun Modifier.endsPageSelection(editor: Editor): Modifier = pointerInput(editor) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (!editor.inPageSelectionMode) return@awaitEachGesture
        if (down.type == PointerType.Stylus || down.type == PointerType.Eraser) {
            editor.clearPageSelection()
            return@awaitEachGesture
        }
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.changes.any { it.id != down.id && it.pressed }) return@awaitEachGesture
            val c = e.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
            if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
            if (!c.pressed) {
                editor.clearPageSelection()
                return@awaitEachGesture
            }
        }
    }
}

/**
 * What a pane can ask the screen around it to do: open a SAF picker, run an export, or change the
 * window. Each callback takes the pane it is acting for, because in a split there are two of them
 * and a picker's result has to come back to the one that opened it.
 */
@Immutable
private class PaneActions(
    val fullscreen: Boolean,
    val onToggleFullscreen: () -> Unit,
    val examSideOpen: Boolean,
    val onToggleExamSide: () -> Unit,
    val spotifyOpen: Boolean,
    val spotifyRunning: Boolean,
    val onToggleSpotify: (() -> Unit)?,
    /** Leave for the backstage, closing every open pane. */
    val onOpenBackstage: () -> Unit,
    /** Close just this pane, leaving the other one to fill the window. */
    val onClosePane: (Editor) -> Unit,
    /** Open the note picker to launch a second note side-by-side in split screen. */
    val onOpenSplitPicker: (Editor) -> Unit,
    /** Capture current app frame and crop a question for NVIDIA AI. */
    val onAskAiCrop: () -> Unit,
    /** Open saved NVIDIA AI chat history. */
    val onOpenAiHistory: () -> Unit,
    val onInsertImage: (Editor, com.xnotes.core.geometry.Pt?) -> Unit,
    val onInsertCanvasImage: (Editor, com.xnotes.core.geometry.Pt?) -> Unit,
    /** Take a photo with the camera app and place it like an inserted picture, on the canvas when [Editor.canvasOpen]. */
    val onTakePhoto: (Editor) -> Unit,
    val onAddStickers: () -> Unit,
    val onInsertAudio: (Editor) -> Unit,
    val onRecordAudio: (Editor) -> Unit,
    val onSaveAudio: (Editor, com.xnotes.core.model.AudioItem) -> Unit,
    val onShareAudio: (Editor, com.xnotes.core.model.AudioItem) -> Unit,
    /** Hand a PNG the pane rendered (a selection or a capture) to the share sheet. */
    val onShareImage: (java.io.File) -> Unit,
    /** Open a stored note in [Editor]'s pane, as a tap on it in the explorer would. */
    val onOpenFile: (Editor, String) -> Unit,
    val onImportTemplate: () -> Unit,
    val onTemplateFromImage: (com.xnotes.core.template.TemplateKind) -> Unit,
    val onSharePages: (Editor, List<Int>, Boolean) -> Unit,
    val onSavePagesAsPdf: (Editor, List<Int>) -> Unit,
    val onSavePagesAsImages: (Editor, List<Int>) -> Unit,
    val onInsertPdf: (Editor, Int) -> Unit,
)

/** A recording's file name when it leaves the app: its name, made safe for any folder, and its format. */
private fun audioFileName(item: com.xnotes.core.model.AudioItem): String {
    val stem = item.name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().ifEmpty { "recording" }.take(96)
    return "$stem.${item.audio.ext}"
}

/** The type another app is told a recording's file is. */
private fun audioMime(ext: String): String = when (ext.lowercase()) {
    "m4a", "mp4" -> "audio/mp4"
    "aac" -> "audio/aac"
    "mp3" -> "audio/mpeg"
    "ogg" -> "audio/ogg"
    "opus" -> "audio/opus"
    "flac" -> "audio/flac"
    "wav" -> "audio/wav"
    "amr" -> "audio/amr"
    "3gp" -> "audio/3gpp"
    "webm" -> "audio/webm"
    else -> "audio/*"
}

/** Neither pane of a split may be squeezed below this share of the split axis. */
private const val MIN_PANE_RATIO = 0.18f

/** How wide the divider is to a finger. Mostly empty around the line, so it is easy to catch. */
private val DIVIDER = 16.dp

/** The line drawn down the middle of the divider, the same weight as a pane's focus line. */
private val DIVIDER_LINE = 2.dp

/** The hairline along the top of each split pane, in the accent over the focused one. */
private val FOCUS_LINE = 2.dp

/**
 * Makes the open panes opaque to touch. Compose stops hit-testing lower siblings once a higher one
 * is hit, so this node — hit anywhere over the panes — keeps a tap that no child handled from
 * reaching the backstage composed underneath. It never consumes, so children still see every event.
 */
private val SwallowTouches = Modifier.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) awaitPointerEvent(PointerEventPass.Initial)
    }
}

/**
 * Lays the open panes over the backstage. Both open is a split: side by side in landscape, stacked
 * in portrait, with a draggable divider between them. One open is that pane full-screen, and none
 * leaves the backstage showing.
 *
 * The panes are placed by offset and size inside one Box rather than by a Row that becomes a Column,
 * so a pane keeps its composition node — and with it its canvas view, raster caches and GL context —
 * when the split opens, closes or the device turns.
 *
 * Side by side, the panes share one bar along the window's edge, holding the focused pane's tools,
 * and one layer of in-window menus over it all. Stacked, each pane keeps a bar of its own.
 */
@Composable
private fun SplitHost(editor: Editor, actions: PaneActions) {
    val second = editor.secondary
    val split = editor.noteOpen && second?.noteOpen == true
    // The tabs release the second pane once its split is off screen.
    if (editor.tabs.home || (!editor.noteOpen && second?.noteOpen != true)) return

    val sideBySide = LocalConfiguration.current.orientation ==
        android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val shared = split && sideBySide
    val splitBar = remember { com.xnotes.ui.SplitBar() }
    val firstSeat = remember(splitBar) { com.xnotes.ui.SplitSeat(splitBar, first = true) }
    val secondSeat = remember(splitBar) { com.xnotes.ui.SplitSeat(splitBar, first = false) }
    val window = androidx.compose.ui.platform.LocalView.current
    val sharedMenus = remember(window) { com.xnotes.ui.glass.GlassMenus(window) }
    val ratio = editor.splitRatio.coerceIn(MIN_PANE_RATIO, 1f - MIN_PANE_RATIO)
    BoxWithConstraints(Modifier.fillMaxSize().then(SwallowTouches).imePadding()) {
        val fullW = maxWidth
        val fullH = maxHeight
        val full = if (sideBySide) fullW else fullH
        // The panes meet along the split axis and take all of it; the divider is not a gap between
        // them but a handle floating over the seam, so there is no strip of its own colour to show
        // beside the toolbars. Across the axis both run full.
        val firstExtent = if (split) full * ratio else full
        val secondExtent = if (split) full - firstExtent else full

        /** Sizes a pane to [extent] along the split axis and the whole window across it. */
        fun paneSize(extent: Dp) = Modifier.size(
            if (sideBySide) extent else fullW,
            if (sideBySide) fullH else extent,
        )

        /** Offsets a pane [along] the split axis from the top-left of the editor area. */
        fun paneOffset(along: Dp) = Modifier.offset(
            x = if (sideBySide) along else 0.dp,
            y = if (sideBySide) 0.dp else along,
        )

        if (editor.noteOpen) {
            EditorPane(
                editor = editor,
                app = editor,
                actions = actions,
                closable = split,
                seat = firstSeat.takeIf { shared },
                menus = sharedMenus.takeIf { shared },
                modifier = paneSize(firstExtent),
            )
        }
        if (second?.noteOpen == true) {
            EditorPane(
                editor = second,
                app = editor,
                actions = actions,
                closable = split,
                seat = secondSeat.takeIf { shared },
                menus = sharedMenus.takeIf { shared },
                modifier = paneOffset(if (split) firstExtent else 0.dp).then(paneSize(secondExtent)),
            )
        }
        // Composed after the panes so it sits over both and catches the drag before either of them.
        if (split) {
            SplitDivider(
                sideBySide = sideBySide,
                extentPx = with(LocalDensity.current) { full.toPx() },
                ratio = editor.splitRatio,
                onRatio = { editor.splitRatio = it },
                modifier = paneOffset((firstExtent - DIVIDER / 2).coerceAtLeast(0.dp))
                    .then(paneSize(DIVIDER)),
            )
        }
        if (shared) {
            val active = editor.active
            val reading = !active.canvasOpen && active.readOnly
            // Fading away for a read-only pane, the bar keeps the tools it last showed.
            var last by remember { mutableStateOf(active) }
            SideEffect { if (!reading) last = active }
            val shown = if (reading && last.noteOpen) last else active
            com.xnotes.ui.SplitToolbar(
                splitBar,
                bar = {
                    key(shown) {
                        CompositionLocalProvider(com.xnotes.ui.glass.LocalGlassMenus provides sharedMenus.takeUnless { shown.canvasOpen }) {
                            PaneBar(shown, actions, closable = true)
                        }
                    }
                },
                reading = reading || com.xnotes.ui.toolbarAway(editor),
                onPlace = editor::placeToolbar,
                modifier = Modifier.padding(top = FOCUS_LINE),
            )
            com.xnotes.ui.glass.GlassMenuLayer(sharedMenus)
        }
    }
}

/** The bar of [editor]'s document: the canvas's own on a canvas, the note's on a note. */
@Composable
private fun PaneBar(editor: Editor, actions: PaneActions, closable: Boolean) {
    val onClose = if (closable) ({ actions.onClosePane(editor) }) else null
    if (editor.canvasOpen) {
        // The canvas is drawn by OpenGL, which glass cannot see through, so its chrome stays solid.
        CompositionLocalProvider(com.xnotes.ui.glass.LocalGlassLook provides com.xnotes.ui.glass.GlassLook()) {
            com.xnotes.ui.InfiniteToolbar(
                editor.infinite,
                fullscreen = actions.fullscreen,
                onToggleFullscreen = actions.onToggleFullscreen,
                onOpenBackstage = actions.onOpenBackstage,
                onInsertImage = { actions.onInsertCanvasImage(editor, null) },
                onClosePane = onClose,
                onOpenSplitPicker = { actions.onOpenSplitPicker(editor) },
                onAskAiCrop = actions.onAskAiCrop,
                onOpenAiHistory = actions.onOpenAiHistory,
                onInsertAudio = { actions.onInsertAudio(editor) },
                onRecordAudio = { actions.onRecordAudio(editor) },
                onTakePhoto = { actions.onTakePhoto(editor) },
                tabs = editor.tabs,
                examSideOpen = actions.examSideOpen,
                onToggleExamSide = actions.onToggleExamSide,
                spotifyOpen = actions.spotifyOpen,
                spotifyRunning = actions.spotifyRunning,
                onToggleSpotify = actions.onToggleSpotify,
            )
        }
    } else {
        Box(Modifier.endsPageSelection(editor)) {
            Toolbar(
                editor,
                fullscreen = actions.fullscreen,
                onToggleFullscreen = actions.onToggleFullscreen,
                onOpenBackstage = actions.onOpenBackstage,
                onInsertImage = { actions.onInsertImage(editor, null) },
                onAddStickers = actions.onAddStickers,
                onClosePane = onClose,
                onOpenSplitPicker = { actions.onOpenSplitPicker(editor) },
                onAskAiCrop = actions.onAskAiCrop,
                onOpenAiHistory = actions.onOpenAiHistory,
                onImportTemplate = actions.onImportTemplate,
                onInsertAudio = { actions.onInsertAudio(editor) },
                onRecordAudio = { actions.onRecordAudio(editor) },
                onTakePhoto = { actions.onTakePhoto(editor) },
                examSideOpen = actions.examSideOpen,
                onToggleExamSide = actions.onToggleExamSide,
                spotifyOpen = actions.spotifyOpen,
                spotifyRunning = actions.spotifyRunning,
                onToggleSpotify = actions.onToggleSpotify,
            )
        }
    }
}

/**
 * One pane: its toolbar over its canvas, with the menus and overlays that belong to that document.
 * A paged note and an infinite canvas get different chrome, since the paged toolbar is mostly pages,
 * viewing modes and text, none of which mean anything on a canvas.
 *
 * [app] is the primary editor, which owns the split; [editor] is this pane's own. Touching anywhere
 * in the pane gives it the focus, so the keyboard and the file actions follow the pen. With a
 * [seat], the window draws the bar across the split and [menus] over both panes.
 */
@Composable
private fun EditorPane(
    editor: Editor,
    app: Editor,
    actions: PaneActions,
    closable: Boolean,
    seat: com.xnotes.ui.SplitSeat? = null,
    menus: com.xnotes.ui.glass.GlassMenus? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    val focusRequester = remember { FocusRequester() }
    val focused = app.active === editor
    val chrome = remember(editor) { com.xnotes.ui.ReadingChrome() }
    val barAway = com.xnotes.ui.toolbarAway(app)
    SideEffect { editor.openInPane = { uri -> actions.onOpenFile(editor, uri) } }
    // This pane owns the keyboard while it is the focused one; (re)grab it as that changes.
    LaunchedEffect(focused, editor.noteOpen) {
        if (focused && editor.noteOpen) runCatching { focusRequester.requestFocus() }
    }
    val takeFocus = Modifier.pointerInput(editor) {
        awaitPointerEventScope {
            while (true) {
                // Initial pass and never consumed: the pane notices the touch, the canvas still gets it.
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press) app.focusPane(editor.pane)
            }
        }
    }
    // The colour a swatch drag carries rides over the whole pane, toolbar and page alike.
    Box(modifier) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(palette.desk.toComposeColor())
                .then(takeFocus)
                .focusRequester(focusRequester)
                .focusable()
                .onPreviewKeyEvent { ke ->
                    ke.type == KeyEventType.KeyDown && editor.handleKeyDown(ke.nativeKeyEvent)
                },
        ) {
            val onClose = if (closable) ({ actions.onClosePane(editor) }) else null
            // In a split, a hairline over the toolbar marks the pane the pen and the keyboard are in.
            if (closable) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(FOCUS_LINE)
                        .background((if (focused) palette.accent else palette.border).toComposeColor()),
                )
            }
            val bar: @Composable () -> Unit = { PaneBar(editor, actions, closable) }
            if (editor.canvasOpen) {
                val canvas = editor.infinite
                // The canvas is drawn by OpenGL, which glass cannot see through, so its chrome stays solid.
                CompositionLocalProvider(com.xnotes.ui.glass.LocalGlassLook provides com.xnotes.ui.glass.GlassLook()) {
                ToolbarAround(bar, onCover = canvas::setToolbarCover, onPlace = app::placeToolbar, seat = seat, hidden = barAway) { floatingBar ->
                    Box(modifier = Modifier.fillMaxSize().clipToBounds()) {
                        AndroidView(
                            factory = { detached(canvas.surfaces) },
                            modifier = Modifier.fillMaxSize(),
                            update = { canvas.view.publish() },
                        )
                        canvas.editingField?.let { field ->
                            com.xnotes.ui.TextEditorOverlay(canvas, field)
                        }
                        floatingBar()
                        com.xnotes.ui.SelectionMenu(
                            canvas,
                            onSaveAudio = { actions.onSaveAudio(editor, it) },
                            onShareAudio = { actions.onShareAudio(editor, it) },
                            onShareImage = actions.onShareImage,
                        )
                        com.xnotes.ui.CropOverlay(canvas)
                        com.xnotes.ui.TextStyleBar(canvas)
                        com.xnotes.ui.LongPressMenu(canvas, onInsertImageAt = { c -> actions.onInsertCanvasImage(editor, c) })
                        ZoomPill(canvas)
                        com.xnotes.ui.CanvasDebugOverlay(canvas)
                    }
                }
                }
            } else {
                // The format bar runs along the bottom of the resized column, so right over the soft keyboard.
                val strip: @Composable () -> Unit = { com.xnotes.ui.TextFormatBar(editor) }
                val islands: @Composable BoxScope.() -> Unit = {
                    ReadingIslands(
                        editor,
                        chrome,
                        fullscreen = actions.fullscreen,
                        onToggleFullscreen = actions.onToggleFullscreen,
                        onImportTemplate = actions.onImportTemplate,
                        onHome = actions.onOpenBackstage,
                        onClose = onClose,
                        refocus = { runCatching { focusRequester.requestFocus() } },
                        focused = seat == null || focused,
                    )
                }
                // Glass in this pane sees the page view through its backdrop.
                val glassShown = com.xnotes.ui.glass.LocalGlassLook.current.shown
                val backdrop = com.xnotes.ui.glass.rememberGlassBackdrop()
                val paneWindow = androidx.compose.ui.platform.LocalView.current
                val ownMenus = remember(paneWindow) { com.xnotes.ui.glass.GlassMenus(paneWindow) }
                val glassMenus = menus ?: ownMenus
                CompositionLocalProvider(
                    com.xnotes.ui.glass.LocalGlassBackdrop provides backdrop.takeIf { glassShown },
                    com.xnotes.ui.glass.LocalGlassMenus provides glassMenus,
                ) {
                ToolbarAround(bar, onCover = editor::setToolbarCover, onPlace = app::placeToolbar, strip = strip, reading = editor.readOnly, islands = islands, seat = seat, hidden = barAway) { floatingBar ->
                    val panel: @Composable (Modifier) -> Unit = { m ->
                        com.xnotes.ui.SidePanel(
                            editor,
                            onSharePages = { pages, asPdf -> actions.onSharePages(editor, pages, asPdf) },
                            onSavePagesAsPdf = { pages -> actions.onSavePagesAsPdf(editor, pages) },
                            onSavePagesAsImages = { pages -> actions.onSavePagesAsImages(editor, pages) },
                            onInsertPdf = { after -> actions.onInsertPdf(editor, after) },
                            onImportTemplate = actions.onImportTemplate,
                            onTemplateFromImage = actions.onTemplateFromImage,
                            modifier = m,
                        )
                    }
                    val page: @Composable (Modifier) -> Unit = { m ->
                        Box(modifier = m.fillMaxHeight().clipToBounds().endsPageSelection(editor)) {
                            Box(Modifier.fillMaxSize().then(if (glassShown) Modifier.glassSource(backdrop) else Modifier)) {
                                AndroidView(
                                    factory = { detached(editor.surfaces) },
                                    modifier = Modifier.fillMaxSize(),
                                    update = { editor.view.requestRender() }, // repaint on (re)attach so a push never flashes blank
                                )
                            }
                            editor.editingField?.let { field ->
                                com.xnotes.ui.TextEditorOverlay(editor, field)
                            }
                            floatingBar()
                            com.xnotes.ui.SelectionMenu(
                                editor,
                                onSaveAudio = { actions.onSaveAudio(editor, it) },
                                onShareAudio = { actions.onShareAudio(editor, it) },
                                onShareImage = actions.onShareImage,
                            )
                            com.xnotes.ui.CropOverlay(editor)
                            com.xnotes.ui.ScreenshotMenu(editor, onShare = actions.onShareImage)
                            com.xnotes.ui.TextStyleBar(editor)
                            com.xnotes.ui.LongPressMenu(editor, onInsertImageAt = { c -> actions.onInsertImage(editor, c) })
                            com.xnotes.ui.FlowEditMenu(editor)
                            com.xnotes.ui.FlowLinkChip(editor)
                            com.xnotes.ui.PdfSelectionMenu(editor)
                            com.xnotes.ui.MarkupNotePeek(editor)
                            com.xnotes.ui.MarkupMenu(editor)
                            com.xnotes.ui.MarkupNoteDialog(editor)
                            com.xnotes.ui.SlashMenu(editor)
                            com.xnotes.ui.EmojiMenu(editor)
                            com.xnotes.ui.FlowTableMenu(editor)
                            com.xnotes.ui.TableChrome(editor)
                            ZoomPill(editor)
                        }
                    }
                    // The panel follows the toolbar: floating beside a floating bar, docked beside a docked one.
                    // Docked, it lies over the page's left edge and the pages keep clear of it as they do of the bar.
                    val floatingPanel = com.xnotes.ui.LocalToolbarLook.current.floating
                    val panelPx = if (!floatingPanel && editor.sidebarVisible) with(LocalDensity.current) { com.xnotes.ui.SIDE_PANEL_WIDTH.toPx().toDouble() } else 0.0
                    SideEffect { editor.setPanelCover(panelPx) }
                    Box(Modifier.fillMaxSize()) {
                        page(Modifier.fillMaxWidth())
                        if (editor.sidebarVisible) {
                            val clear = Modifier.padding(com.xnotes.ui.LocalToolbarCover.current)
                            panel(if (floatingPanel) clear.padding(8.dp) else clear)
                        }
                        if (menus == null) com.xnotes.ui.glass.GlassMenuLayer(glassMenus)
                    }
                }
                }
            }
        }
        com.xnotes.ui.ColorDropOverlay(if (editor.canvasOpen) editor.infinite else editor)
    }
}

/**
 * The handle over the seam between two split panes. Dragging it moves the boundary along the split
 * axis, keeping both panes at least [MIN_PANE_RATIO] of it; double-tapping puts it back in the
 * middle. Only the line is painted — the margin either side of it is what the finger catches, and it
 * stays transparent so the panes it lies over show through.
 */
@Composable
private fun SplitDivider(
    sideBySide: Boolean,
    extentPx: Float,
    ratio: Float,
    onRatio: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalPalette.current
    // Read inside the long-lived drag gesture, which does not restart as the ratio moves.
    val ratioNow = rememberUpdatedState(ratio)
    val onRatioNow = rememberUpdatedState(onRatio)
    var dragged by remember { mutableStateOf(0f) }
    Box(
        modifier = modifier
            .pointerInput(sideBySide, extentPx) {
                detectDragGestures(
                    onDragStart = { dragged = ratioNow.value },
                    onDrag = { change, drag ->
                        change.consume()
                        if (extentPx <= 0f) return@detectDragGestures
                        val along = if (sideBySide) drag.x else drag.y
                        dragged = (dragged + along / extentPx).coerceIn(MIN_PANE_RATIO, 1f - MIN_PANE_RATIO)
                        onRatioNow.value(dragged)
                    },
                )
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { onRatioNow.value(0.5f) })
            },
        contentAlignment = Alignment.Center,
    ) {
        // The line itself: thin, in the border colour, and running the whole way, so only the focus
        // line along the top is accent. Stacked, the lower pane's focus line is the seam, so none is
        // drawn over it. The empty margin either side is what the finger actually catches.
        if (sideBySide) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = (DIVIDER - DIVIDER_LINE) / 2)
                    .clip(RoundedCornerShape(DIVIDER_LINE / 2))
                    .background(palette.border.toComposeColor()),
            )
            Box(
                Modifier
                    .width(4.dp)
                    .height(30.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(palette.textDim.toComposeColor().copy(alpha = 0.35f)),
            )
        }
    }
}

@Stable
private class CompanionSplitMetrics {
    var sideBySide by mutableStateOf(true)
    var extentPx: Float = 0f
}

/**
 * Lays out the note pane and optional companion pane (ExamSIDE or Spotify) plus drag divider in a
 * single [Layout] pass. Reading [CompanionSplitState.ratio] and [CompanionSplitState.leading]
 * strictly inside measurement avoids recomposing [EditorScreen] or the panes while dragging.
 */
@Composable
private fun CompanionSplitLayout(
    state: CompanionSplitState,
    activeCompanion: CompanionPane?,
    modifier: Modifier = Modifier,
    note: @Composable () -> Unit,
    companion: @Composable (CompanionPane) -> Unit,
) {
    val metrics = remember { CompanionSplitMetrics() }
    val wideThresholdPx = with(LocalDensity.current) { 600.dp.roundToPx() }
    val dividerPx = with(LocalDensity.current) { DIVIDER.roundToPx() }
    Layout(
        modifier = modifier,
        content = {
            Box(Modifier.fillMaxSize().clipToBounds()) { note() }
            if (activeCompanion != null) {
                Box(Modifier.fillMaxSize().clipToBounds().imePadding()) { companion(activeCompanion) }
                CompanionSplitDivider(
                    state = state,
                    metrics = metrics,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        },
    ) { measurables, constraints ->
        val fullW = constraints.maxWidth
        val fullH = constraints.maxHeight
        val sideBySide = fullW >= wideThresholdPx && fullW >= fullH
        val full = if (sideBySide) fullW else fullH
        if (metrics.sideBySide != sideBySide) metrics.sideBySide = sideBySide
        metrics.extentPx = full.toFloat()

        if (measurables.size == 1) {
            val notePlaceable = measurables[0].measure(Constraints.fixed(fullW, fullH))
            return@Layout layout(fullW, fullH) { notePlaceable.placeRelative(0, 0) }
        }

        val clamped = state.ratio.coerceIn(0.24f, 0.76f)
        val leading = state.leading
        val sidePx = (full * clamped).roundToInt().coerceIn(0, full)
        val notePx = (full - sidePx).coerceAtLeast(0)
        val divPx = dividerPx.coerceAtMost(full)
        val noteStart = if (leading) sidePx else 0
        val sideStart = if (leading) 0 else notePx
        val seam = if (leading) sidePx else notePx
        val divStart = (seam - divPx / 2).coerceIn(0, (full - divPx).coerceAtLeast(0))

        val notePlaceable = measurables[0].measure(
            Constraints.fixed(if (sideBySide) notePx else fullW, if (sideBySide) fullH else notePx),
        )
        val sidePlaceable = measurables[1].measure(
            Constraints.fixed(if (sideBySide) sidePx else fullW, if (sideBySide) fullH else sidePx),
        )
        val divPlaceable = measurables[2].measure(
            Constraints.fixed(if (sideBySide) divPx else fullW, if (sideBySide) fullH else divPx),
        )

        layout(fullW, fullH) {
            if (sideBySide) {
                notePlaceable.placeRelative(noteStart, 0)
                sidePlaceable.placeRelative(sideStart, 0)
                divPlaceable.placeRelative(divStart, 0)
            } else {
                notePlaceable.placeRelative(0, noteStart)
                sidePlaceable.placeRelative(0, sideStart)
                divPlaceable.placeRelative(0, divStart)
            }
        }
    }
}

/**
 * Resizable seam between the open note and the docked ExamSIDE or Spotify pane. Shows a crisp hairline
 * in both orientations plus a subtle pill grip; double-tapping returns to the balanced 45/55 split.
 */
@Composable
private fun CompanionSplitDivider(
    state: CompanionSplitState,
    metrics: CompanionSplitMetrics,
    modifier: Modifier,
) {
    val palette = com.xnotes.ui.theme.LocalPalette.current
    var dragging by remember { mutableStateOf(false) }
    val sideBySide = metrics.sideBySide
    val minRatio = 0.24f
    val maxRatio = 0.76f
    val lineColor = (if (dragging) palette.accent else palette.border).toComposeColor()
    val pillColor = (if (dragging) palette.accent else palette.textDim).toComposeColor().copy(alpha = if (dragging) 0.95f else 0.45f)
    val lineModifier = if (sideBySide) {
        Modifier.width(if (dragging) 2.dp else DIVIDER_LINE).fillMaxHeight()
    } else {
        Modifier.height(if (dragging) 2.dp else DIVIDER_LINE).fillMaxWidth()
    }
    val pillModifier = if (sideBySide) {
        Modifier.width(4.dp).height(34.dp)
    } else {
        Modifier.width(34.dp).height(4.dp)
    }
    Box(
        modifier
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { state.ratio = 0.45f }) }
            .pointerInput(state, metrics) {
                var dragged = 0f
                detectDragGestures(
                    onDragStart = { dragging = true; dragged = state.ratio },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        val extent = metrics.extentPx
                        if (extent <= 0f) return@detectDragGestures
                        val sign = if (state.leading) 1f else -1f
                        val along = if (metrics.sideBySide) dragAmount.x else dragAmount.y
                        dragged = (dragged + sign * along / extent).coerceIn(minRatio, maxRatio)
                        state.ratio = dragged
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(lineModifier.background(lineColor))
        Box(pillModifier.clip(RoundedCornerShape(2.dp)).background(pillColor))
    }
}

/**
 * Hands a reused View back to [AndroidView]. A pane's canvas can move to a fresh composition node
 * when the split opens or closes, and the new node parents the view itself, so it has to leave the
 * old parent first rather than throw.
 */
private fun <T : android.view.View> detached(view: T): T =
    view.also { (it.parent as? android.view.ViewGroup)?.removeView(it) }

/**
 * "Exporting to PDF…" dialog shown while a (possibly large) note is flattened to a PDF off the main
 * thread. An animated spinner runs through the preparing/page phases (where there's no meaningful
 * percentage), then a determinate ring fills 0→100% during the final write. Dismissing it (Cancel,
 * back, or tapping outside) aborts the export via [onCancel].
 */
@Composable
private fun PdfExportDialog(done: Int, total: Int, counting: String, onCancel: () -> Unit) {
    // Only the final PDF write has a meaningful, moving percentage (reported as byte progress with
    // total = -1, done a 0..1000 permille). Preparing and the page phase sit at 0% (the page loop is
    // near-instant on the common path), so show an animated spinner there instead of a frozen 0% ring,
    // and switch to the determinate ring + percentage once writing begins.
    val writing = total < 0
    val fraction = if (writing) (done / 1000f).coerceIn(0f, 1f) else 0f
    com.xnotes.ui.ProgressDialog(
        title = stringResource(R.string.exporting_pdf),
        detail = when {
            writing -> stringResource(R.string.writing_pdf)
            total == 0 -> stringResource(R.string.preparing)
            done < total -> stringResource(if (counting == "item") R.string.export_item_progress else R.string.export_page_progress, done, total)
            else -> pluralStringResource(if (counting == "item") R.plurals.export_writing_items else R.plurals.export_writing_pages, total, total)
        },
        fraction = fraction.takeIf { writing },
        inRing = "${(fraction * 100).roundToInt()}%",
        onCancel = onCancel,
    )
}

/**
 * Indeterminate spinner dialog: a turning ring, a [title], a "This may take a moment." line, and a
 * Cancel button. Shared by the "Importing…" (PDF/note copy) and "Opening note…" (off-thread read)
 * flows, neither of which has a meaningful percentage. Dismissing it (Cancel, back, or tapping
 * outside) calls [onCancel].
 */
@Composable
private fun SpinnerDialog(title: String, onCancel: () -> Unit) {
    com.xnotes.ui.ProgressDialog(title, stringResource(R.string.may_take_moment), onCancel = onCancel)
}

/**
 * Non-cancelable "Saving your notes…" dialog shown while a dirty note is flushed off the main thread
 * on close or pause, so quitting a large note shows progress instead of a frozen (ANR) screen.
 */
@Composable
private fun SavingDialog() {
    com.xnotes.ui.ProgressDialog(stringResource(R.string.saving_notes), stringResource(R.string.may_take_moment), onCancel = null)
}

/**
 * Indeterminate "Importing PDF…"/"Importing note…" dialog shown while a picked PDF (or `.xnote`) is
 * streamed into a new note off the main thread. Import has no natural page-by-page progress — the
 * cost is copying the (possibly large) source bytes — so it shows an animated spinner.
 */
@Composable
private fun PdfImportDialog(label: Int, onCancel: () -> Unit) = SpinnerDialog(stringResource(label), onCancel)

/**
 * Determinate "Importing PDFs…" dialog for a multi-file import: a ring filled by files finished plus
 * a running "%d of %d imported" line, so the count stays visible for the whole batch. Cancel stops
 * after the file in flight and keeps the ones already imported.
 */
@Composable
private fun PdfImportBatchDialog(done: Int, total: Int, onCancel: () -> Unit) {
    com.xnotes.ui.ProgressDialog(
        title = stringResource(R.string.importing_pdfs),
        detail = stringResource(R.string.import_progress, done, total),
        fraction = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f,
        inRing = "$done/$total",
        onCancel = onCancel,
    )
}

/**
 * Progress of an export of explorer picks. It keeps the screen on, since a sleeping device stalls a
 * long batch, and ignores taps beside it, so a stray one can't throw the export away.
 */
@Composable
private fun PdfBatchExportDialog(p: com.xnotes.platform.PdfBatch.Progress, onCancel: () -> Unit) {
    val canvas = com.xnotes.core.util.DocumentKind.ofName(p.name) == com.xnotes.core.util.DocumentKind.CANVAS
    val step = when {
        p.total < 0 || (p.total > 0 && p.done >= p.total) -> stringResource(R.string.export_writing_short)
        p.total > 0 -> stringResource(if (canvas) R.string.export_item_progress else R.string.export_page_progress, p.done + 1, p.total)
        else -> null
    }
    com.xnotes.ui.ProgressDialog(
        title = stringResource(if (p.count == 1) R.string.exporting_pdf else R.string.exporting_pdfs),
        detail = if (p.count == 0) stringResource(R.string.preparing)
        else listOfNotNull(com.xnotes.core.util.DocumentKind.stripSuffix(p.name), step).joinToString(" · "),
        fraction = p.fraction.takeIf { p.count != 0 },
        inRing = if (p.count > 1) "${p.index + 1}/${p.count}" else "${(p.fraction * 100).roundToInt()}%",
        dismissOnClickOutside = false,
        keepScreenOn = true,
        onCancel = onCancel,
    )
}

/** Queries the storage provider for a document's user-visible file name, if available. */
private fun displayNameOf(resolver: android.content.ContentResolver, uri: Uri): String? = runCatching {
    resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) {
            val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (i >= 0) c.getString(i) else null
        } else null
    }
}.getOrNull()
