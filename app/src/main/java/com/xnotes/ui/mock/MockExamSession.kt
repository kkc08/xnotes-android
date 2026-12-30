package com.xnotes.ui.mock

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.ActionMode
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xnotes.R
import com.xnotes.platform.QuickSearchGuard
import com.xnotes.ui.ExamSideUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStreamReader
import java.io.Reader
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.GZIPInputStream

private const val BRIDGE_NAME = "NitepadMock"
private const val INDEX_CACHE_TTL_MS = 24L * 60L * 60L * 1000L
private const val MAX_HISTORY_ENTRIES = 40
private const val MAX_SEEN_IDS = 5000
private const val MAX_CACHE_FILE_BYTES = 2L * 1024L * 1024L
private const val MAX_BRIDGE_PAYLOAD_CHARS = 262_144
private const val MAX_REDIRECTS = 4
private const val FULL_SYLLABUS_CHAPTERS_PER_SUBJECT = 10
private const val FULL_SYLLABUS_RESERVE_PER_SUBJECT = 6
private const val FULL_SYLLABUS_MIN_CHAPTERS_BEFORE_EARLY_STOP = 5
private const val FULL_SYLLABUS_WEBVIEW_CAP_PER_SUBJECT = 4
private const val MAX_CONCURRENT_FETCHES = 2
private const val MAX_CONSECUTIVE_WEBVIEW_FAILURES = 3
private const val FETCH_PACE_MS = 80L
private const val RATE_LIMIT_BACKOFF_MS = 700L
private const val REVEAL_HARD_TIMEOUT_MS = 12_000L
private const val REVEAL_PRE_FINISH_TIMEOUT_MS = 22_000L
private const val MIN_ISOLATION_FAIL_MS = 4_500L
private const val MAX_ISOLATION_RETRIES = 8
private const val CLOCK_JUMP_THRESHOLD_MS = 15_000L
private const val WEBVIEW_FETCH_TIMEOUT_MS = 10_000L
private const val INVERT_STYLE_ID = "nitepad-mock-invert"
private const val LOG_TAG = "MockExamSession"
private val HEX_COLOR_RE = Regex("^#[0-9a-fA-F]{6}$")
private const val HTTP_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

private sealed class StreamFetchResult<out T> {
    data class Ok<T>(val data: T) : StreamFetchResult<T>()
    data object Challenge : StreamFetchResult<Nothing>()
    data object RateLimited : StreamFetchResult<Nothing>()
    data object Failed : StreamFetchResult<Nothing>()
}

private enum class LoaderExtractMode {
    CHAPTER,
    PAPER,
    YEAR_INDEX,
    QUESTION_KEY,
}

/**
 * Origin-checked JavaScript bridge exposed strictly to the mock-exam [WebView].
 * Kept via ProGuard rule in `app/proguard-rules.pro`.
 */
class MockExamBridge(
    private val isTrustedOrigin: () -> Boolean,
    private val onReady: (String) -> Unit,
    private val onHtmlCaptured: (Int, String) -> Unit,
    private val onSecurity: (String, String) -> Unit = { _, _ -> },
    private val onOptionSelect: (String, Int) -> Unit = { _, _ -> },
    private val onOptionElim: (String, Int) -> Unit = { _, _ -> },
) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun onQuestionReady(payloadJson: String) {
        if (payloadJson.length > MAX_BRIDGE_PAYLOAD_CHARS) return
        main.post {
            runCatching { if (isTrustedOrigin()) onReady(payloadJson) }
        }
    }

    @JavascriptInterface
    fun onOptionToggle(letter: String, seq: Int) {
        val clean = letter.trim().uppercase(Locale.US)
        if (clean.length != 1 || clean[0] !in 'A'..'D') return
        main.post {
            runCatching { if (isTrustedOrigin()) onOptionSelect(clean, seq) }
        }
    }

    @JavascriptInterface
    fun onOptionEliminate(letter: String, seq: Int) {
        val clean = letter.trim().uppercase(Locale.US)
        if (clean.length != 1 || clean[0] !in 'A'..'D') return
        main.post {
            runCatching { if (isTrustedOrigin()) onOptionElim(clean, seq) }
        }
    }

    @JavascriptInterface
    fun onPageHtml(token: Int, payload: String) {
        // Always resolve the pending deferred so the loader never stalls until timeout.
        val safe = if (payload.length > MAX_BRIDGE_PAYLOAD_CHARS) "" else payload
        main.post {
            runCatching { onHtmlCaptured(token, if (isTrustedOrigin()) safe else "") }
        }
    }

    @JavascriptInterface
    fun onSecurityEvent(kindId: String, detail: String) {
        val safeKind = kindId.take(40)
        val safeDetail = detail.take(180)
        main.post {
            runCatching { if (isTrustedOrigin()) onSecurity(safeKind, safeDetail) }
        }
    }
}

/** [WebView] subclass that suppresses Android's floating Copy/Share/Search action mode while an exam is locked. */
private class ProtectedExamWebView(context: Context) : WebView(context) {
    @Volatile
    var examLocked: Boolean = false

    override fun startActionMode(callback: ActionMode.Callback?): ActionMode? =
        if (examLocked) null else super.startActionMode(callback)

    override fun startActionMode(callback: ActionMode.Callback?, type: Int): ActionMode? =
        if (examLocked) null else super.startActionMode(callback, type)
}

/**
 * Holds mock-test configuration, active attempt state, countdown timer, history persistence,
 * memory-safe streaming ExamSIDE index fetching (with 24h JSON disk cache and lightweight compact-DOM
 * WebView fallback), and a single reusable spoiler-free Exam Mode [WebView] shared across
 * full-screen and split-screen rough-work mode.
 */
@Stable
class MockExamSession(context: Context) {
    private val appContext = context.applicationContext
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.w(LOG_TAG, "Unhandled mock exam coroutine error", throwable)
        mainHandler.post {
            buildProgress = null
            buildJob = null
            loadingPapers = false
            refreshingKeys = false
            keysFetchProgress = null
            if (buildError == null) {
                buildError = appContext.getString(R.string.mock_err_unexpected)
            }
            destroyLoaderWebView()
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + exceptionHandler)
    private val storeDir = File(appContext.filesDir, "mock_tests").apply { mkdirs() }
    private val cacheDir = File(appContext.cacheDir, "mock_index").apply { mkdirs() }
    private val activeFile = File(storeDir, "active.json")
    private val historyFile = File(storeDir, "history.json")
    private val seenFile = File(storeDir, "seen.json")
    private val prefs = appContext.getSharedPreferences("mock_tests_prefs", Context.MODE_PRIVATE)

    internal var themeStyle by mutableStateOf(MockThemeStyle.fromId(prefs.getString("theme_style", null)))
        private set

    internal var questionTextZoom by mutableIntStateOf(prefs.getInt("question_text_zoom", 100).coerceIn(85, 150))
        private set

    internal var hideMainTimer by mutableStateOf(prefs.getBoolean("hide_main_timer", false))
        private set

    internal fun setThemeStyle(style: MockThemeStyle) {
        if (themeStyle == style) return
        themeStyle = style
        runCatching { prefs.edit().putString("theme_style", style.id).apply() }
    }

    internal fun adjustQuestionTextZoom(delta: Int) {
        val next = (questionTextZoom + delta).coerceIn(85, 150)
        if (next == questionTextZoom) return
        questionTextZoom = next
        runCatching { prefs.edit().putInt("question_text_zoom", next).apply() }
        runCatching { webView?.settings?.textZoom = next }
    }

    internal fun resetQuestionTextZoom() {
        adjustQuestionTextZoom(100 - questionTextZoom)
    }

    internal fun toggleHideMainTimer() {
        val next = !hideMainTimer
        hideMainTimer = next
        runCatching { prefs.edit().putBoolean("hide_main_timer", next).apply() }
    }

    internal fun toggleThemeStyle() {
        setThemeStyle(themeStyle.next())
    }

    var config by mutableStateOf(MockConfig())
        private set

    var focusSubjectHint by mutableStateOf<JeeSubject?>(null)
        private set

    fun clearFocusSubjectHint() {
        focusSubjectHint = null
    }

    /** The attempt currently open on screen (Instructions, Running, Paused, or Submitted review). */
    var currentAttempt by mutableStateOf<MockAttempt?>(null)
        private set

    /** Saved unfinished attempt shown on the Builder's Resume banner when [currentAttempt] is null. */
    var resumableAttempt by mutableStateOf<MockAttempt?>(null)
        private set

    var history by mutableStateOf<List<MockAttempt>>(emptyList())
        private set

    var seenIds by mutableStateOf<Set<String>>(emptySet())
        private set

    var papersMain by mutableStateOf(MockSyllabus.SEEDED_MAIN_PAPERS)
        private set
    var papersAdvanced by mutableStateOf(MockSyllabus.SEEDED_ADVANCED_PAPERS)
        private set
    var loadingPapers by mutableStateOf(false)
        private set

    var buildProgress by mutableStateOf<BuildProgress?>(null)
        private set
    var buildError by mutableStateOf<String?>(null)
        private set
    var buildNeedsVerification by mutableStateOf(false)
        private set
    var refreshingKeys by mutableStateOf(false)
        private set
    var keysFetchProgress by mutableStateOf<Pair<Int, Int>?>(null)
        private set
    var keysFetchBlocked by mutableStateOf(false)
        private set
    var keysFetchStatus by mutableStateOf<String?>(null)
        private set

    /** Draft selection while viewing the current question (commits on Save & Next / Mark / Nav). */
    var draftResponse by mutableStateOf(UserResponse())
        private set

    // --- Exam Mode WebView state ---
    var questionLoading by mutableStateOf(false)
        private set
    var questionError by mutableStateOf<String?>(null)
        private set
    var questionReady by mutableStateOf(false)
        private set
    var questionInlineOptions by mutableStateOf<Set<String>>(emptySet())
        private set
    var eliminatedOptions by mutableStateOf<Map<String, Set<String>>>(emptyMap())
        private set
    internal var optionHapticTick by mutableIntStateOf(0)
        private set
    private var lastAccentHex: String? = null
    private var lastSyncedKey: String? = null
    private var lastSyncedReviewKey: String? = null
    var questionIsolationFailed by mutableStateOf(false)
        private set
    var questionNeedsChallenge by mutableStateOf(false)
        private set
    var questionDiagnostic by mutableStateOf<String?>(null)
        private set
    var nightInvert by mutableStateOf(false)
        private set
    internal var viewGeneration by mutableIntStateOf(0)
        private set
    internal var webViewAlive by mutableStateOf(false)
        private set

    // --- Exam Shield / anti-automation integrity state ---
    var securitySnapshot by mutableStateOf(EnvironmentSnapshot.EMPTY)
        private set
    var pendingHumanChallenge by mutableStateOf<HumanChallenge?>(null)
        private set
    var activeIntegrity by mutableStateOf(IntegrityReport.EMPTY)
        private set

    val isActivelyRunning: Boolean
        get() = currentAttempt?.phase == AttemptPhase.RUNNING

    val isSecurityLocked: Boolean
        get() = currentAttempt?.phase.let { it == AttemptPhase.RUNNING || it == AttemptPhase.PAUSED } == true

    private var webView: WebView? = null
    private var loaderWebView: WebView? = null
    private val webViewFetchMutex = Mutex()
    private var loaderTokenSeq = AtomicInteger(1)
    private var loaderExtractMode = LoaderExtractMode.CHAPTER
    private var loaderPaperPrefix = ""
    private var loaderExamSlug = "jee-main"
    private var loaderPending: Pair<Int, CompletableDeferred<String?>>? = null
    private var hostToken = 0
    private var loadSeq = 0
    private var loadedUrl: String = ""
    private var loadedReveal: Boolean = false
    private var loadedHideMeta: Boolean = true
    private var loadedQuestionId: String = ""
    private var darkTheme = true
    private var bgArgb = 0xFF000000.toInt()
    private var webTint = MockWebTint.NONE
    private var nightInvertInitialized = false
    private var isolationRetryCount = 0
    private var loadStartedAtMs: Long = 0L
    private var pageFinishedAtMs: Long = 0L
    private var lastHttpErrorStatus: Int = 0
    private var lastIsolationDiagnostic: String? = null
    private var lastReadySig: String = ""

    private var ledger: IntegrityLedger? = null
    private var questionShownAtMs: Long = 0L
    private var lastMultiWindow: Boolean = false
    private var lastInPip: Boolean = false
    private var lastTickElapsedRtMs: Long = 0L
    private var lastTickWallMs: Long = 0L
    private var challengeNonce: Long = 0L
    private var securityTickCounter = 0

    private val mainHandler = Handler(Looper.getMainLooper())
    private var timerJob: Job? = null
    private var buildJob: Job? = null
    private var refreshKeysJob: Job? = null
    private var revealJob: Job? = null
    private var isolationRetryJob: Job? = null
    private var hydrationGuardJob: Job? = null
    private var persistTickCounter = 0

    internal var onMessage: ((String) -> Unit)? = null

    init {
        loadPersistedState()
    }

    private fun loadPersistedState() {
        scope.launch(Dispatchers.IO) {
            // Reclaim any legacy raw-HTML or v1 cache files left by older app versions.
            runCatching {
                cacheDir.listFiles()?.forEach { f ->
                    if (f.name.startsWith("html_") || f.name.startsWith("ch_")) f.delete()
                }
            }
            val savedActive = runCatching {
                readBoundedText(activeFile)?.let { MockExamParser.decodeAttempt(JSONObject(it)) }
            }.getOrNull()?.takeIf { it.phase != AttemptPhase.SUBMITTED && it.questions.isNotEmpty() }

            val savedHistory = runCatching {
                readBoundedText(historyFile)?.let { MockExamParser.decodeHistory(it) } ?: emptyList()
            }.getOrDefault(emptyList())

            val savedSeen = runCatching {
                if (!seenFile.isFile) emptySet()
                else {
                    val arr = JSONArray(seenFile.readText())
                    LinkedHashSet<String>(arr.length()).apply {
                        for (i in 0 until arr.length()) add(arr.optString(i))
                    }
                }
            }.getOrDefault(emptySet())

            withContext(Dispatchers.Main.immediate) {
                if (currentAttempt == null) resumableAttempt = savedActive
                history = savedHistory
                seenIds = savedSeen
            }
        }
    }

    fun updateConfig(transform: (MockConfig) -> MockConfig) {
        buildError = null
        buildNeedsVerification = false
        config = transform(config)
    }

    fun selectExam(exam: JeeExam) {
        selectExamAndMode(exam, config.mode)
    }

    fun selectExamAndMode(exam: JeeExam, mode: MockSourceMode) {
        val pattern = if (config.exam == exam) config.pattern else ExamPatterns.defaultFor(exam)
        val sameExam = config.exam == exam
        buildError = null
        buildNeedsVerification = false
        config = config.copy(
            exam = exam,
            mode = mode,
            pattern = pattern,
            selectedChapterKeys = if (sameExam) config.selectedChapterKeys else emptySet(),
            selectedPaper = if (sameExam) config.selectedPaper else null,
            includeOutOfSyllabus = if (sameExam) config.includeOutOfSyllabus else false,
            // Custom counts/timer apply only inside Custom Chapters; never leak a shorter drill
            // (e.g. 45 Q / 110 min) back into Full Syllabus or across exams.
            useCustomCounts = if (sameExam && mode == MockSourceMode.CUSTOM_CHAPTERS) config.useCustomCounts else false,
            customSinglePerSubject = if (sameExam) config.customSinglePerSubject else if (exam == JeeExam.MAIN) 10 else 4,
            customMultiPerSubject = if (sameExam) config.customMultiPerSubject else if (exam == JeeExam.MAIN) 0 else 4,
            customNumericalPerSubject = if (sameExam) config.customNumericalPerSubject else if (exam == JeeExam.MAIN) 5 else 4,
            customMatchPerSubject = if (sameExam) config.customMatchPerSubject else 0,
            customDurationMinutes = if (sameExam) config.customDurationMinutes else MockExamEngine.recommendedDurationMinutes(
                exam,
                (if (exam == JeeExam.MAIN) 15 else 12) * 3,
            ),
        )
    }

    fun papersFor(exam: JeeExam): List<PastPaperRef> =
        if (exam == JeeExam.MAIN) papersMain else papersAdvanced

    fun refreshPastPapers(exam: JeeExam, force: Boolean = false) {
        if (loadingPapers) return
        val existing = papersFor(exam)
        if (!force && existing.size > MockSyllabus.seededPapersFor(exam).size) return
        loadingPapers = true
        scope.launch {
            try {
                val cached = if (!force) readCachedPapers(exam) else null
                val parsed: List<PastPaperRef>? = if (!cached.isNullOrEmpty()) {
                    cached
                } else {
                    val outcome = withContext(Dispatchers.IO) {
                        streamExamSide(exam.yearWiseIndexUrl) { r -> MockExamParser.parseYearWiseIndexStream(r, exam) }
                    }
                    when (outcome) {
                        is StreamFetchResult.Ok -> outcome.data.takeIf { it.isNotEmpty() }
                        is StreamFetchResult.Challenge -> {
                            val json = fetchCompactJsonViaWebView(
                                url = exam.yearWiseIndexUrl,
                                mode = LoaderExtractMode.YEAR_INDEX,
                                examSlug = exam.slug,
                            )
                            json?.takeIf { it != "CF" }?.let {
                                withContext(Dispatchers.Default) { MockExamParser.parseExtractedYearIndexJson(it, exam) }
                            }?.takeIf { it.isNotEmpty() }
                        }
                        is StreamFetchResult.Failed, is StreamFetchResult.RateLimited -> null
                    }?.also { writeCachedPapers(exam, it) }
                }
                if (!parsed.isNullOrEmpty()) {
                    val merged = LinkedHashMap<String, PastPaperRef>()
                    for (p in parsed) merged[p.slug] = p
                    for (p in MockSyllabus.seededPapersFor(exam)) merged.putIfAbsent(p.slug, p)
                    val list = merged.values.sortedWith(compareByDescending<PastPaperRef> { it.year })
                    if (exam == JeeExam.MAIN) papersMain = list else papersAdvanced = list
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Keep seeded papers visible if network/parser fails.
            } finally {
                loadingPapers = false
                if (buildJob == null) destroyLoaderWebView()
            }
        }
    }

    fun focusWeakChapters(exam: JeeExam, chapterKeys: Set<String>) {
        if (chapterKeys.isEmpty()) return
        val pattern = ExamPatterns.defaultFor(exam)
        val countPerSubj = if (exam == JeeExam.MAIN) 10 else 4
        val numPerSubj = if (exam == JeeExam.MAIN) 5 else 3
        val multiPerSubj = if (exam == JeeExam.MAIN) 0 else 3
        val subjs = MockSyllabus.chaptersFor(exam).filter { it.key in chapterKeys }.map { it.subject }.distinct().size.coerceAtLeast(1)
        val totalQ = (countPerSubj + numPerSubj + multiPerSubj) * subjs
        config = config.copy(
            exam = exam,
            pattern = pattern,
            mode = MockSourceMode.CUSTOM_CHAPTERS,
            selectedChapterKeys = chapterKeys,
            samplingMode = SamplingMode.BALANCED,
            useCustomCounts = true,
            customSinglePerSubject = countPerSubj,
            customMultiPerSubject = multiPerSubj,
            customNumericalPerSubject = numPerSubj,
            customMatchPerSubject = 0,
            customDurationMinutes = MockExamEngine.recommendedDurationMinutes(exam, totalQ),
        )
        closeCurrentAttemptToHub()
    }

    /**
     * Opens the Builder pre-loaded with a focused drill for [subject] (using [weakChapterKeys]
     * from a chapter mock, or falling back to top-weightage in-syllabus chapters for past papers).
     */
    fun focusSubjectPriority(exam: JeeExam, subject: JeeSubject, weakChapterKeys: Set<String>) {
        val valid = weakChapterKeys.filter { MockSyllabus.chapterByKey(it) != null }.toSet()
        val chosen = valid.ifEmpty {
            MockSyllabus.chaptersFor(exam)
                .filter { it.subject == subject && it.status != SyllabusStatus.OUT_OF_SYLLABUS }
                .sortedByDescending { it.weight2026 }
                .take(5)
                .map { it.key }
                .toSet()
        }
        focusSubjectHint = subject
        focusWeakChapters(exam, chosen)
    }

    fun cancelBuild() {
        buildJob?.cancel()
        buildJob = null
        buildProgress = null
        destroyLoaderWebView()
    }

    fun startBuild(overridePaper: PastPaperRef? = null) {
        buildJob?.cancel()
        buildError = null
        buildNeedsVerification = false
        val snap = if (overridePaper != null) {
            config.copy(exam = overridePaper.exam, mode = MockSourceMode.PAST_PAPER, selectedPaper = overridePaper)
        } else {
            config
        }
        buildJob = scope.launch {
            try {
                if (snap.mode == MockSourceMode.PAST_PAPER) {
                    val paper = snap.selectedPaper ?: run {
                        buildError = appContext.getString(R.string.mock_err_pick_paper)
                        return@launch
                    }
                    buildPastPaper(snap, paper)
                } else {
                    buildChapterMock(snap)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: OutOfMemoryError) {
                buildError = appContext.getString(R.string.mock_err_low_memory)
            } catch (t: Throwable) {
                Log.w(LOG_TAG, "Failed to build mock test (mode=${snap.mode}, exam=${snap.exam})", t)
                if (buildError == null) {
                    buildError = appContext.getString(R.string.mock_err_unexpected)
                }
            } finally {
                buildProgress = null
                buildJob = null
                if (!loadingPapers) destroyLoaderWebView()
            }
        }
    }

    private suspend fun buildPastPaper(snap: MockConfig, paper: PastPaperRef) {
        buildProgress = BuildProgress(0, 1, paper.title, stage = "Loading paper…")
        val cacheKey = "paper_${paper.exam.id}_${paper.slug}"
        val cached = readCachedIndexByFileKey(cacheKey)
        var sawChallenge = false
        val items: List<IndexedPyq>? = if (!cached.isNullOrEmpty()) {
            cached
        } else {
            val outcome = withContext(Dispatchers.IO) {
                streamExamSide(paper.url) { r -> MockExamParser.parseYearWisePaperStream(r, paper) }
            }
            when (outcome) {
                is StreamFetchResult.Ok -> outcome.data
                is StreamFetchResult.Challenge -> {
                    sawChallenge = true
                    buildProgress = BuildProgress(0, 1, paper.title, stage = "Verifying with ExamSIDE…")
                    val json = fetchCompactJsonViaWebView(
                        url = paper.url,
                        mode = LoaderExtractMode.PAPER,
                        paperPrefix = "/past-years/year-wise/jee/${paper.exam.slug}/${paper.slug}/",
                    )
                    if (json != null && json != "CF") {
                        sawChallenge = false
                        withContext(Dispatchers.Default) { MockExamParser.parseExtractedPaperLinksJson(json, paper) }
                    } else {
                        null
                    }
                }
                is StreamFetchResult.RateLimited -> {
                    delay(RATE_LIMIT_BACKOFF_MS)
                    when (
                        val retry = withContext(Dispatchers.IO) {
                            streamExamSide(paper.url) { r -> MockExamParser.parseYearWisePaperStream(r, paper) }
                        }
                    ) {
                        is StreamFetchResult.Ok -> retry.data
                        else -> null
                    }
                }
                is StreamFetchResult.Failed -> null
            }?.also { if (it.isNotEmpty()) writeCachedIndexByFileKey(cacheKey, it) }
        }
        if (items == null) {
            buildNeedsVerification = sawChallenge
            buildError = appContext.getString(if (sawChallenge) R.string.mock_err_verify_examside else R.string.mock_err_network)
            return
        }
        if (items.isEmpty()) {
            buildError = appContext.getString(R.string.mock_err_no_questions)
            return
        }
        buildProgress = BuildProgress(1, 1, paper.title, stage = "Assembling paper…", collectedCount = items.size)
        val questions = withContext(Dispatchers.Default) { MockExamEngine.assemblePastPaper(paper, items) }
        val pattern = when {
            paper.exam == JeeExam.MAIN && paper.year in 2021..2024 -> ExamPatterns.JEE_MAIN_LEGACY
            paper.exam == JeeExam.MAIN -> ExamPatterns.JEE_MAIN_2026
            paper.slug.contains("paper-2", true) -> ExamPatterns.JEE_ADV_2026_P2
            paper.year == 2025 -> ExamPatterns.JEE_ADV_2025_P1
            else -> ExamPatterns.JEE_ADV_2026_P1
        }
        val durationSec = pattern.durationMinutes * 60
        openFreshAttempt(
            MockAttempt(
                attemptId = UUID.randomUUID().toString(),
                title = paper.title,
                exam = paper.exam,
                patternId = pattern.id,
                patternTitle = pattern.title,
                createdAtMs = System.currentTimeMillis(),
                submittedAtMs = null,
                durationSeconds = durationSec,
                remainingSeconds = durationSec,
                hideMetaDuringTest = snap.hideMetaDuringTest,
                phase = AttemptPhase.INSTRUCTIONS,
                currentIndex = 0,
                questions = questions,
                warnings = listOf(appContext.getString(R.string.mock_paper_auto_detect_note)),
                difficulty = DifficultyLevel.NORMAL,
            ),
        )
    }

    private suspend fun buildChapterMock(snap: MockConfig) {
        val targetChapters = MockExamEngine.resolveTargetChapters(snap)
        if (targetChapters.isEmpty()) {
            buildError = appContext.getString(R.string.mock_err_pick_chapters)
            return
        }
        val rawSelected = if (snap.mode == MockSourceMode.FULL_SYLLABUS) {
            MockSyllabus.chooseChaptersToFetch(targetChapters, FULL_SYLLABUS_CHAPTERS_PER_SUBJECT, snap.samplingMode)
        } else {
            targetChapters
        }
        // Interleave [P1, C1, M1, P2, C2, M2, ...] so every subject progresses together and early-stop stays balanced.
        val interleaved = interleaveBySubject(rawSelected)
        val sections = MockExamEngine.resolveSections(snap)

        val pool = ConcurrentHashMap<String, List<IndexedPyq>>()
        val fetchedPerSubject = ConcurrentHashMap<JeeSubject, AtomicInteger>()
        val collectedTotal = AtomicInteger(0)
        val failedCount = AtomicInteger(0)
        val doneCount = AtomicInteger(0)
        val consecutiveWebViewFails = AtomicInteger(0)
        val abortChallenge = AtomicBoolean(false)
        val useWebViewFallback = AtomicBoolean(false)
        val anyChallenge = AtomicBoolean(false)

        // Step 1: Read cached chapters first (instant, zero network).
        val uncached = ArrayList<SyllabusChapter>(interleaved.size)
        for (ch in interleaved) {
            val cached = readCachedChapterIndex(ch.key)
            if (cached != null && cached.isNotEmpty()) {
                pool[ch.key] = cached
                fetchedPerSubject.getOrPut(ch.subject) { AtomicInteger(0) }.incrementAndGet()
                collectedTotal.addAndGet(cached.size)
                doneCount.incrementAndGet()
            } else {
                uncached.add(ch)
            }
        }

        val initialTotal = interleaved.size
        buildProgress = BuildProgress(
            completed = doneCount.get(),
            total = initialTotal,
            label = uncached.firstOrNull()?.title ?: interleaved.first().title,
            stage = if (uncached.isEmpty()) "Loaded from cache" else "Connecting to ExamSIDE…",
            collectedCount = collectedTotal.get(),
        )

        fun matchesSection(pyq: IndexedPyq, sec: SectionTemplate): Boolean =
            pyq.kind == sec.kind ||
                (sec.kind == QuestionKind.MATCH_LIST && pyq.kind == QuestionKind.SINGLE_MCQ) ||
                (sec.kind == QuestionKind.SINGLE_MCQ && snap.exam == JeeExam.MAIN && pyq.kind == QuestionKind.MATCH_LIST)

        fun subjectHasMinimum(subject: JeeSubject, chapters: List<SyllabusChapter>): Boolean {
            val subjItems = chapters.asSequence()
                .filter { it.subject == subject }
                .flatMap { pool[it.key].orEmpty().asSequence() }
                .toList()
            return sections.all { sec ->
                sec.count <= 0 || subjItems.count { matchesSection(it, sec) } >= sec.count
            }
        }

        fun subjectHasEnough(subject: JeeSubject): Boolean {
            if (snap.mode != MockSourceMode.FULL_SYLLABUS) return false
            val cap = if (useWebViewFallback.get()) FULL_SYLLABUS_WEBVIEW_CAP_PER_SUBJECT else FULL_SYLLABUS_CHAPTERS_PER_SUBJECT
            val count = fetchedPerSubject[subject]?.get() ?: 0
            if (count >= cap) return true
            if (count < FULL_SYLLABUS_MIN_CHAPTERS_BEFORE_EARLY_STOP) return false
            val subjItems = interleaved.asSequence()
                .filter { it.subject == subject }
                .flatMap { pool[it.key].orEmpty().asSequence() }
                .filter { snap.yearFilter.minYear == 0 || it.year >= snap.yearFilter.minYear }
                .toList()
            return sections.all { sec ->
                sec.count <= 0 || subjItems.count { matchesSection(it, sec) } >= sec.count * 2
            }
        }

        suspend fun fetchOneChapter(ch: SyllabusChapter): List<IndexedPyq>? {
            if (!useWebViewFallback.get()) {
                var outcome = withContext(Dispatchers.IO) {
                    streamExamSide(ch.url) { r -> MockExamParser.parseChapterStream(r, ch) }
                }
                if (outcome is StreamFetchResult.RateLimited) {
                    delay(RATE_LIMIT_BACKOFF_MS)
                    outcome = withContext(Dispatchers.IO) {
                        streamExamSide(ch.url) { r -> MockExamParser.parseChapterStream(r, ch) }
                    }
                }
                when (outcome) {
                    is StreamFetchResult.Ok -> {
                        if (outcome.data.isNotEmpty()) {
                            writeCachedChapterIndex(ch.key, outcome.data)
                            consecutiveWebViewFails.set(0)
                            return outcome.data
                        }
                        // Only switch to the offscreen WebView if direct HTTP hasn't returned any
                        // questions yet; an isolated empty chapter should not slow down the run.
                        if (collectedTotal.get() > 0) return emptyList()
                        useWebViewFallback.set(true)
                    }
                    is StreamFetchResult.Challenge -> {
                        anyChallenge.set(true)
                        useWebViewFallback.set(true)
                    }
                    is StreamFetchResult.RateLimited, is StreamFetchResult.Failed -> return null
                }
            }
            if (abortChallenge.get()) return null
            val json = fetchCompactJsonViaWebView(url = ch.url, mode = LoaderExtractMode.CHAPTER)
            if (json == "CF" || json.isNullOrBlank()) {
                if (json == "CF") anyChallenge.set(true)
                if (consecutiveWebViewFails.incrementAndGet() >= MAX_CONSECUTIVE_WEBVIEW_FAILURES) {
                    abortChallenge.set(true)
                }
                return null
            }
            val parsed = withContext(Dispatchers.Default) { MockExamParser.parseExtractedLinksJson(json, ch) }
            if (parsed.isNotEmpty()) {
                consecutiveWebViewFails.set(0)
                writeCachedChapterIndex(ch.key, parsed)
            }
            return parsed
        }

        // Step 2: Probe the first uncached chapter before launching concurrency.
        val remaining = ArrayList<SyllabusChapter>()
        if (uncached.isNotEmpty()) {
            val probe = uncached.first()
            buildProgress = BuildProgress(
                completed = doneCount.get(),
                total = initialTotal,
                label = probe.title,
                stage = "Fetching ${probe.subject.shortLabel}…",
                collectedCount = collectedTotal.get(),
            )
            val probeItems = try {
                fetchOneChapter(probe)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.w(LOG_TAG, "Skipping probe chapter ${probe.key} after error", t)
                null
            }
            if (probeItems != null) {
                pool[probe.key] = probeItems
                if (probeItems.isNotEmpty()) {
                    fetchedPerSubject.getOrPut(probe.subject) { AtomicInteger(0) }.incrementAndGet()
                    collectedTotal.addAndGet(probeItems.size)
                }
            } else {
                failedCount.incrementAndGet()
            }
            doneCount.incrementAndGet()
            remaining.addAll(uncached.drop(1))
        }

        // Step 3: Fetch remaining chapters with bounded concurrency, early-stop, and WebView cap.
        if (remaining.isNotEmpty() && !abortChallenge.get()) {
            val sem = Semaphore(MAX_CONCURRENT_FETCHES)
            val displayTotal = if (useWebViewFallback.get() && snap.mode == MockSourceMode.FULL_SYLLABUS) {
                minOf(initialTotal, doneCount.get() + FULL_SYLLABUS_WEBVIEW_CAP_PER_SUBJECT * 3)
            } else {
                initialTotal
            }
            suspend fun markSkipped() {
                val done = doneCount.incrementAndGet()
                withContext(Dispatchers.Main.immediate) {
                    buildProgress = buildProgress?.copy(
                        completed = done.coerceAtMost(displayTotal),
                        total = displayTotal.coerceAtLeast(done),
                    )
                }
            }
            coroutineScope {
                remaining.map { ch ->
                    async {
                        sem.withPermit {
                            if (abortChallenge.get() || subjectHasEnough(ch.subject)) {
                                markSkipped()
                                return@withPermit
                            }
                            delay(FETCH_PACE_MS)
                            if (abortChallenge.get() || subjectHasEnough(ch.subject)) {
                                markSkipped()
                                return@withPermit
                            }
                            val items = try {
                                fetchOneChapter(ch)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (t: Throwable) {
                                Log.w(LOG_TAG, "Skipping chapter ${ch.key} after error", t)
                                null
                            }
                            if (items != null) {
                                pool[ch.key] = items
                                if (items.isNotEmpty()) {
                                    fetchedPerSubject.getOrPut(ch.subject) { AtomicInteger(0) }.incrementAndGet()
                                    collectedTotal.addAndGet(items.size)
                                }
                            } else {
                                failedCount.incrementAndGet()
                            }
                            val done = doneCount.incrementAndGet()
                            withContext(Dispatchers.Main.immediate) {
                                buildProgress = BuildProgress(
                                    completed = done.coerceAtMost(displayTotal),
                                    total = displayTotal.coerceAtLeast(done),
                                    label = ch.title,
                                    stage = if (useWebViewFallback.get()) "Syncing via browser…" else "Fetching ${ch.subject.shortLabel}…",
                                    collectedCount = collectedTotal.get(),
                                )
                            }
                        }
                    }
                }.awaitAll()
            }
        }

        // Step 4: If a full-syllabus subject is still strictly short of any section's target count
        // (e.g. a few chapters failed or lacked numericals), pull extra unfetched chapters so the
        // mock still fills every section (such as 20 MCQ + 5 Numerical per subject = 75 Q).
        val allChapters = rawSelected.toMutableList()
        if (snap.mode == MockSourceMode.FULL_SYLLABUS && !abortChallenge.get() && !useWebViewFallback.get()) {
            val shortSubjects = JeeSubject.entries.filter { s ->
                targetChapters.any { it.subject == s } && !subjectHasMinimum(s, allChapters)
            }
            if (shortSubjects.isNotEmpty()) {
                val chosenKeys = allChapters.mapTo(HashSet()) { it.key }
                val reserveCandidates = targetChapters.filter { it.subject in shortSubjects && it.key !in chosenKeys }
                val reserve = interleaveBySubject(
                    MockSyllabus.chooseChaptersToFetch(reserveCandidates, FULL_SYLLABUS_RESERVE_PER_SUBJECT, snap.samplingMode),
                )
                for (ch in reserve) {
                    if (abortChallenge.get() || useWebViewFallback.get()) break
                    if (subjectHasMinimum(ch.subject, allChapters)) continue
                    val cached = readCachedChapterIndex(ch.key)
                    val items = if (!cached.isNullOrEmpty()) {
                        cached
                    } else {
                        delay(FETCH_PACE_MS)
                        try {
                            fetchOneChapter(ch)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (t: Throwable) {
                            Log.w(LOG_TAG, "Skipping reserve chapter ${ch.key} after error", t)
                            null
                        }
                    }
                    if (!items.isNullOrEmpty()) {
                        pool[ch.key] = items
                        allChapters.add(ch)
                        collectedTotal.addAndGet(items.size)
                    }
                }
            }
        }

        val totalFound = collectedTotal.get()
        if (totalFound == 0) {
            val challenge = anyChallenge.get()
            buildNeedsVerification = challenge
            buildError = appContext.getString(
                when {
                    challenge -> R.string.mock_err_verify_examside
                    failedCount.get() > 0 -> R.string.mock_err_network
                    else -> R.string.mock_err_no_questions
                },
            )
            return
        }

        buildProgress = BuildProgress(
            completed = initialTotal,
            total = initialTotal,
            label = "Selecting ${snap.difficulty.label} PYQs…",
            stage = "Building paper",
            collectedCount = totalFound,
        )
        val (questions, baseWarnings) = withContext(Dispatchers.Default) {
            MockExamEngine.assembleCustomPaper(snap, allChapters, pool, seenIds)
        }
        if (questions.isEmpty()) {
            buildError = appContext.getString(R.string.mock_err_no_questions)
            return
        }

        val warnings = baseWarnings.toMutableList()
        val anyFailed = failedCount.get()
        if (anyFailed > 0) {
            warnings.add(appContext.resources.getQuantityString(R.plurals.mock_warn_chapters_failed, anyFailed, anyFailed))
        }
        if (useWebViewFallback.get() && snap.mode == MockSourceMode.FULL_SYLLABUS) {
            warnings.add("Loaded a compact high-weightage chapter set while ExamSIDE requested browser verification.")
        }

        val durationMin = MockExamEngine.resolveDurationMinutes(snap, questions.size)
        val durationSec = durationMin * 60
        openFreshAttempt(
            MockAttempt(
                attemptId = UUID.randomUUID().toString(),
                title = MockExamEngine.defaultTitle(snap),
                exam = snap.exam,
                patternId = snap.pattern.id,
                patternTitle = snap.pattern.title,
                createdAtMs = System.currentTimeMillis(),
                submittedAtMs = null,
                durationSeconds = durationSec,
                remainingSeconds = durationSec,
                hideMetaDuringTest = snap.hideMetaDuringTest,
                phase = AttemptPhase.INSTRUCTIONS,
                currentIndex = 0,
                questions = questions,
                warnings = warnings,
                difficulty = snap.difficulty,
            ),
        )
    }

    private fun interleaveBySubject(chapters: List<SyllabusChapter>): List<SyllabusChapter> {
        val buckets = JeeSubject.entries.map { s -> ArrayDeque(chapters.filter { it.subject == s }) }
        val out = ArrayList<SyllabusChapter>(chapters.size)
        while (out.size < chapters.size) {
            var added = false
            for (b in buckets) {
                val next = b.removeFirstOrNull()
                if (next != null) {
                    out.add(next)
                    added = true
                }
            }
            if (!added) break
        }
        return out
    }

    // --- Exam Shield lifecycle & security hooks ---

    private fun ensureLedger(attempt: MockAttempt): IntegrityLedger {
        val existing = ledger
        if (existing != null) return existing
        return IntegrityLedger(attempt.attemptId, attempt.integrity).also {
            ledger = it
            activeIntegrity = it.snapshot()
        }
    }

    private fun elapsedSecondsOf(a: MockAttempt): Int =
        (a.durationSeconds - a.remainingSeconds).coerceAtLeast(0)

    private fun currentQuestionNumber(a: MockAttempt?): Int =
        a?.questions?.getOrNull(a.currentIndex)?.number ?: 0

    private fun syncExamLockFlags() {
        val running = isActivelyRunning
        QuickSearchGuard.blockedForActiveExam = running
        QuickSearchGuard.onBlocked = if (running) {
            { mainHandler.post { onQuickSearchBlocked() } }
        } else {
            null
        }
        val lockWeb = isSecurityLocked && !loadedReveal
        webView?.let { wv ->
            (wv as? ProtectedExamWebView)?.examLocked = lockWeb
            MockExamSecurityProbe.applyWebViewProtection(wv, locked = lockWeb)
        }
    }

    private fun updateIntegrityOnCurrent(snap: IntegrityReport) {
        activeIntegrity = snap
        val a = currentAttempt ?: return
        if (a.integrity == snap) return
        val updated = a.copy(integrity = snap)
        currentAttempt = updated
        if (updated.phase == AttemptPhase.SUBMITTED) {
            val nextHistory = history.map { if (it.attemptId == updated.attemptId) updated else it }
            history = nextHistory
        } else {
            resumableAttempt = updated
        }
    }

    private fun queueHumanChallenge(reason: String, attempt: MockAttempt) {
        if (pendingHumanChallenge != null) return
        challengeNonce++
        pendingHumanChallenge = HumanChallenge.generate(
            seed = attempt.attemptId,
            reason = reason,
            nonce = System.currentTimeMillis() + challengeNonce,
        )
    }

    private fun recordEnvironmentFindings(a: MockAttempt, snapshot: EnvironmentSnapshot, isInitial: Boolean) {
        val l = ensureLedger(a)
        val now = System.currentTimeMillis()
        val elapsed = elapsedSecondsOf(a)
        val qNum = currentQuestionNumber(a)
        for (f in snapshot.findings) {
            val kind = when (f.code) {
                "MULTI_WINDOW" -> IntegrityEventKind.MULTI_WINDOW
                "VIRTUAL_DISPLAY" -> IntegrityEventKind.VIRTUAL_DISPLAY
                "AUTOMATION_SERVICE" -> IntegrityEventKind.AUTOMATION_SERVICE
                "ACCESSIBILITY_TOOL" -> IntegrityEventKind.ACCESSIBILITY_TOOL
                "DEBUGGER_ATTACHED" -> IntegrityEventKind.DEBUGGER_ATTACHED
                "ADB_ENABLED" -> IntegrityEventKind.ADB_ENABLED
                "EMULATOR_DETECTED" -> IntegrityEventKind.EMULATOR_DETECTED
                else -> continue
            }
            val cooldown = if (isInitial) 0L else if (f.blocking) 5_000L else 60_000L
            l.record(kind, now, elapsed, detail = f.detail, questionNumber = qNum, cooldownMs = cooldown)
        }
    }

    fun refreshSecurityEnvironment(
        isMultiWindow: Boolean = lastMultiWindow,
        isInPip: Boolean = lastInPip,
    ) {
        lastMultiWindow = isMultiWindow
        lastInPip = isInPip
        val wasBlocked = securitySnapshot.hasBlocker
        val snap = MockExamSecurityProbe.inspectEnvironment(appContext, isMultiWindow, isInPip)
        securitySnapshot = snap
        val a = currentAttempt ?: return
        if (a.phase == AttemptPhase.RUNNING) {
            recordEnvironmentFindings(a, snap, isInitial = false)
            val l = ensureLedger(a)
            if (snap.hasBlocker) {
                val reasons = snap.blockers.joinToString("; ") { it.title }
                l.record(
                    IntegrityEventKind.SHIELD_LOCK_TRIGGERED,
                    System.currentTimeMillis(),
                    elapsedSecondsOf(a),
                    detail = reasons,
                    questionNumber = currentQuestionNumber(a),
                    cooldownMs = 3_000L,
                )
                updateIntegrityOnCurrent(l.snapshot())
                pauseExam(recordLeave = false)
            } else {
                updateIntegrityOnCurrent(l.snapshot())
            }
        } else if (a.phase == AttemptPhase.PAUSED && wasBlocked && !snap.hasBlocker) {
            val l = ensureLedger(a)
            l.record(
                IntegrityEventKind.SHIELD_LOCK_CLEARED,
                System.currentTimeMillis(),
                elapsedSecondsOf(a),
                questionNumber = currentQuestionNumber(a),
                cooldownMs = 2_000L,
            )
            updateIntegrityOnCurrent(l.snapshot())
        }
    }

    fun onSecurityTouch(verdict: TouchVerdict) {
        val a = currentAttempt ?: return
        if (a.phase != AttemptPhase.RUNNING) return
        val kind = when (verdict) {
            TouchVerdict.OBSCURED -> IntegrityEventKind.OBSCURED_TOUCH
            TouchVerdict.SYNTHETIC -> IntegrityEventKind.SYNTHETIC_TOUCH
            TouchVerdict.OK -> return
        }
        val l = ensureLedger(a)
        val ev = l.record(
            kind = kind,
            nowMs = System.currentTimeMillis(),
            elapsedSec = elapsedSecondsOf(a),
            questionNumber = currentQuestionNumber(a),
            cooldownMs = 600L,
        ) ?: return
        val snap = l.snapshot()
        updateIntegrityOnCurrent(snap)
        onMessage?.invoke(appContext.getString(R.string.mock_shield_touch_blocked))
        if (snap.blockedTouches >= 2 && snap.blockedTouches % 2 == 0) {
            val reason = if (ev.kind == IntegrityEventKind.SYNTHETIC_TOUCH) {
                "Repeated synthetic/virtual touch events were detected."
            } else {
                "Repeated touches through a floating overlay were blocked."
            }
            l.record(
                IntegrityEventKind.HUMAN_CHECK_REQUIRED,
                System.currentTimeMillis(),
                elapsedSecondsOf(a),
                detail = reason,
                questionNumber = currentQuestionNumber(a),
            )
            val updatedSnap = l.snapshot()
            updateIntegrityOnCurrent(updatedSnap)
            queueHumanChallenge(reason, currentAttempt ?: a)
            pauseExam(recordLeave = false)
        }
    }

    fun onSecurityKey(reason: String) {
        val a = currentAttempt ?: return
        if (a.phase != AttemptPhase.RUNNING) return
        val l = ensureLedger(a)
        l.record(
            kind = IntegrityEventKind.BLOCKED_SHORTCUT,
            nowMs = System.currentTimeMillis(),
            elapsedSec = elapsedSecondsOf(a),
            detail = reason,
            questionNumber = currentQuestionNumber(a),
            cooldownMs = 800L,
        ) ?: return
        updateIntegrityOnCurrent(l.snapshot())
        onMessage?.invoke(appContext.getString(R.string.mock_shield_shortcut_blocked))
    }

    private fun onWebSecurityEvent(kindId: String, detail: String) {
        val a = currentAttempt ?: return
        if (a.phase != AttemptPhase.RUNNING) return
        val kind = if (kindId == IntegrityEventKind.BLOCKED_SHORTCUT.id) {
            IntegrityEventKind.BLOCKED_SHORTCUT
        } else {
            IntegrityEventKind.COPY_ATTEMPT
        }
        val l = ensureLedger(a)
        l.record(
            kind = kind,
            nowMs = System.currentTimeMillis(),
            elapsedSec = elapsedSecondsOf(a),
            detail = detail,
            questionNumber = currentQuestionNumber(a),
            cooldownMs = 1_200L,
        ) ?: return
        updateIntegrityOnCurrent(l.snapshot())
        onMessage?.invoke(appContext.getString(R.string.mock_shield_copy_blocked))
    }

    private fun onQuickSearchBlocked() {
        val a = currentAttempt ?: return
        if (a.phase != AttemptPhase.RUNNING) return
        val l = ensureLedger(a)
        l.record(
            kind = IntegrityEventKind.QUICK_SEARCH_BLOCKED,
            nowMs = System.currentTimeMillis(),
            elapsedSec = elapsedSecondsOf(a),
            questionNumber = currentQuestionNumber(a),
            cooldownMs = 1_500L,
        )
        updateIntegrityOnCurrent(l.snapshot())
        onMessage?.invoke(appContext.getString(R.string.mock_shield_search_blocked))
    }

    fun resolveHumanChallenge() {
        val a = currentAttempt
        pendingHumanChallenge = null
        if (a != null && a.phase != AttemptPhase.SUBMITTED) {
            val l = ensureLedger(a)
            l.record(
                IntegrityEventKind.HUMAN_CHECK_PASSED,
                System.currentTimeMillis(),
                elapsedSecondsOf(a),
                questionNumber = currentQuestionNumber(a),
            )
            val snap = l.snapshot()
            val updated = a.copy(integrity = snap)
            activeIntegrity = snap
            currentAttempt = updated
            resumableAttempt = updated
            persistActiveAsync(updated)
            if (updated.phase == AttemptPhase.PAUSED && !securitySnapshot.hasBlocker) {
                resumeExam()
            }
        }
    }

    private fun resetQuestionLoadState() {
        revealJob?.cancel()
        isolationRetryJob?.cancel()
        hydrationGuardJob?.cancel()
        loadedUrl = ""
        loadedQuestionId = ""
        loadedReveal = false
        isolationRetryCount = 0
        loadStartedAtMs = 0L
        pageFinishedAtMs = 0L
        lastHttpErrorStatus = 0
        lastIsolationDiagnostic = null
        lastReadySig = ""
        lastSyncedKey = null
        lastSyncedReviewKey = null
        questionLoading = false
        questionReady = false
        questionInlineOptions = emptySet()
        questionError = null
        questionIsolationFailed = false
        questionNeedsChallenge = false
        questionDiagnostic = null
        hideWebViewImmediate(webView)
    }

    private fun openFreshAttempt(attempt: MockAttempt) {
        stopTimer()
        resetQuestionLoadState()
        pendingHumanChallenge = null
        ledger = null
        activeIntegrity = IntegrityReport.EMPTY
        currentAttempt = attempt
        resumableAttempt = attempt
        draftResponse = UserResponse()
        eliminatedOptions = emptyMap()
        persistActiveAsync(attempt)
        syncExamLockFlags()
        refreshSecurityEnvironment()
    }

    fun beginExam() {
        val a = currentAttempt ?: return
        if (a.questions.isEmpty()) return
        val env = MockExamSecurityProbe.inspectEnvironment(appContext, lastMultiWindow, lastInPip)
        securitySnapshot = env
        if (env.hasBlocker) {
            onMessage?.invoke(appContext.getString(R.string.mock_shield_resolve_before_start))
            return
        }
        val idx = a.currentIndex.coerceIn(0, a.questions.lastIndex)
        val updated = a.questions.toMutableList()
        updated[idx] = updated[idx].copy(visited = true)
        val l = IntegrityLedger(a.attemptId)
        ledger = l
        l.record(IntegrityEventKind.SESSION_STARTED, System.currentTimeMillis(), 0, questionNumber = updated[idx].number)
        val nextBase = a.copy(phase = AttemptPhase.RUNNING, currentIndex = idx, questions = updated)
        recordEnvironmentFindings(nextBase, env, isInitial = true)
        val snap = l.snapshot()
        activeIntegrity = snap
        val next = nextBase.copy(integrity = snap)
        currentAttempt = next
        resumableAttempt = next
        draftResponse = updated[idx].response
        questionShownAtMs = System.currentTimeMillis()
        persistActiveAsync(next)
        syncExamLockFlags()
        startTimer()
        ensureQuestionLoaded(next, idx, reveal = false)
    }

    fun pauseExam(recordLeave: Boolean = false, leaveReason: String = "") {
        val a = currentAttempt ?: return
        if (a.phase != AttemptPhase.RUNNING) return
        stopTimer()
        var integrity = a.integrity
        if (recordLeave) {
            val l = ensureLedger(a)
            l.record(
                kind = IntegrityEventKind.PANE_SWITCH,
                nowMs = System.currentTimeMillis(),
                elapsedSec = elapsedSecondsOf(a),
                detail = leaveReason,
                questionNumber = currentQuestionNumber(a),
                cooldownMs = 1_500L,
            )
            integrity = l.snapshot()
            activeIntegrity = integrity
        }
        val next = a.copy(phase = AttemptPhase.PAUSED, integrity = integrity)
        currentAttempt = next
        resumableAttempt = next
        persistActiveAsync(next)
        syncExamLockFlags()
    }

    fun resumeExam() {
        val a = currentAttempt ?: resumableAttempt ?: return
        if (a.phase == AttemptPhase.SUBMITTED) {
            currentAttempt = a
            syncExamLockFlags()
            return
        }
        val idx = a.currentIndex.coerceIn(0, (a.questions.size - 1).coerceAtLeast(0))
        val updated = a.questions.toMutableList()
        if (updated.isNotEmpty() && a.phase != AttemptPhase.INSTRUCTIONS) {
            updated[idx] = updated[idx].copy(visited = true)
        }
        if (a.phase == AttemptPhase.INSTRUCTIONS) {
            val next = a.copy(phase = AttemptPhase.INSTRUCTIONS, currentIndex = idx, questions = updated)
            currentAttempt = next
            resumableAttempt = next
            draftResponse = updated.getOrNull(idx)?.response ?: UserResponse()
            syncExamLockFlags()
            refreshSecurityEnvironment()
            return
        }
        val l = IntegrityLedger(a.attemptId, a.integrity).also {
            if (ledger == null) ledger = it
        }
        val activeLedger = ledger ?: l
        val env = MockExamSecurityProbe.inspectEnvironment(appContext, lastMultiWindow, lastInPip)
        securitySnapshot = env
        if (env.hasBlocker || pendingHumanChallenge != null) {
            val paused = a.copy(phase = AttemptPhase.PAUSED, currentIndex = idx, questions = updated, integrity = activeLedger.snapshot())
            activeIntegrity = paused.integrity
            currentAttempt = paused
            resumableAttempt = paused
            draftResponse = updated.getOrNull(idx)?.response ?: UserResponse()
            persistActiveAsync(paused)
            syncExamLockFlags()
            return
        }
        val next = a.copy(phase = AttemptPhase.RUNNING, currentIndex = idx, questions = updated, integrity = activeLedger.snapshot())
        recordEnvironmentFindings(next, env, isInitial = false)
        val snap = activeLedger.snapshot()
        activeIntegrity = snap
        val committed = next.copy(integrity = snap)
        currentAttempt = committed
        resumableAttempt = committed
        draftResponse = updated.getOrNull(idx)?.response ?: UserResponse()
        questionShownAtMs = System.currentTimeMillis()
        persistActiveAsync(committed)
        syncExamLockFlags()
        startTimer()
        ensureQuestionLoaded(committed, idx, reveal = false)
    }

    fun onAppPause() {
        val a = currentAttempt
        if (a != null && a.phase == AttemptPhase.RUNNING) {
            stopTimer()
            val l = ensureLedger(a)
            l.record(
                kind = IntegrityEventKind.APP_SWITCH,
                nowMs = System.currentTimeMillis(),
                elapsedSec = elapsedSecondsOf(a),
                detail = "App moved to background",
                questionNumber = currentQuestionNumber(a),
                cooldownMs = 1_500L,
            )
            var snap = l.snapshot()
            if (snap.focusLosses >= 2) {
                val reason = "Left the app ${snap.focusLosses} times during this exam."
                l.record(
                    IntegrityEventKind.HUMAN_CHECK_REQUIRED,
                    System.currentTimeMillis(),
                    elapsedSecondsOf(a),
                    detail = reason,
                    questionNumber = currentQuestionNumber(a),
                    cooldownMs = 3_000L,
                )
                snap = l.snapshot()
                queueHumanChallenge(reason, a)
            }
            activeIntegrity = snap
            val paused = a.copy(phase = AttemptPhase.PAUSED, integrity = snap)
            currentAttempt = paused
            resumableAttempt = paused
            persistActiveAsync(paused)
            syncExamLockFlags()
        }
        webView?.onPause()
        loaderWebView?.onPause()
    }

    fun onAppResume() {
        webView?.onResume()
        refreshSecurityEnvironment()
    }

    fun saveAndPauseToHub() {
        pauseExam(recordLeave = false)
        currentAttempt = null
        syncExamLockFlags()
    }

    fun closeCurrentAttemptToHub() {
        val a = currentAttempt
        if (a != null && a.phase == AttemptPhase.RUNNING) {
            pauseExam(recordLeave = false)
        }
        stopTimer()
        currentAttempt = null
        pendingHumanChallenge = null
        syncExamLockFlags()
    }

    fun discardResumable() {
        stopTimer()
        if (currentAttempt?.phase != AttemptPhase.SUBMITTED) {
            resetQuestionLoadState()
            currentAttempt = null
        }
        resumableAttempt = null
        eliminatedOptions = emptyMap()
        pendingHumanChallenge = null
        ledger = null
        activeIntegrity = IntegrityReport.EMPTY
        syncExamLockFlags()
        scope.launch(Dispatchers.IO) { activeFile.delete() }
    }

    fun openHistoryAttempt(attempt: MockAttempt) {
        stopTimer()
        resetQuestionLoadState()
        pendingHumanChallenge = null
        ledger = null
        activeIntegrity = attempt.integrity
        keysFetchBlocked = false
        keysFetchStatus = null
        currentAttempt = attempt
        syncExamLockFlags()
        // Review opens on the Analysis tab; Solutions loads the selected question when mounted.
    }

    fun deleteHistoryAttempt(attemptId: String) {
        val next = history.filterNot { it.attemptId == attemptId }
        history = next
        if (currentAttempt?.attemptId == attemptId && currentAttempt?.phase == AttemptPhase.SUBMITTED) {
            currentAttempt = null
        }
        persistHistoryAsync(next)
    }

    fun startMistakeDrill(source: MockAttempt, includeSkipped: Boolean = false): Boolean {
        val drill = MockExamEngine.buildMistakeAttempt(
            source = source,
            attemptId = UUID.randomUUID().toString(),
            nowMs = System.currentTimeMillis(),
            includeSkipped = includeSkipped,
        ) ?: return false
        openFreshAttempt(drill)
        return true
    }

    fun retakeAttempt(source: MockAttempt) {
        val resetQs = source.questions.map {
            it.copy(
                visited = false,
                markedForReview = false,
                response = UserResponse(),
                spentSeconds = 0,
                manualOverride = ManualOverride.NONE,
            )
        }
        openFreshAttempt(
            source.copy(
                attemptId = UUID.randomUUID().toString(),
                createdAtMs = System.currentTimeMillis(),
                submittedAtMs = null,
                remainingSeconds = source.durationSeconds,
                phase = AttemptPhase.INSTRUCTIONS,
                currentIndex = 0,
                questions = resetQs,
                integrity = IntegrityReport.EMPTY,
            ),
        )
    }

    fun clearSeenHistory() {
        seenIds = emptySet()
        scope.launch(Dispatchers.IO) { seenFile.delete() }
        onMessage?.invoke(appContext.getString(R.string.mock_seen_cleared))
    }

    // --- Live question response & navigation ---

    private fun canMutateActiveAttempt(a: MockAttempt?): Boolean =
        a != null && a.phase == AttemptPhase.RUNNING && pendingHumanChallenge == null && !securitySnapshot.hasBlocker

    fun toggleOption(letter: String) {
        val a = currentAttempt ?: return
        if (!canMutateActiveAttempt(a)) {
            syncSelectedOptionsToWebView(force = true)
            return
        }
        val q = a.questions.getOrNull(a.currentIndex) ?: return
        val upper = letter.uppercase(Locale.US)
        if (upper.length != 1 || upper[0] !in 'A'..'D') return
        val nextResp = when (q.kind) {
            QuestionKind.MULTI_MCQ -> {
                val next = draftResponse.selectedOptions.toMutableSet()
                if (!next.add(upper)) next.remove(upper)
                UserResponse(selectedOptions = next)
            }
            QuestionKind.SINGLE_MCQ, QuestionKind.MATCH_LIST -> {
                val next = if (upper in draftResponse.selectedOptions) emptySet() else setOf(upper)
                UserResponse(selectedOptions = next)
            }
            QuestionKind.NUMERICAL -> draftResponse
        }
        if (nextResp != draftResponse) {
            draftResponse = nextResp
            if (upper in nextResp.selectedOptions) {
                val curElim = eliminatedOptions[q.id]
                if (curElim != null && upper in curElim) {
                    val trimmed = curElim - upper
                    eliminatedOptions = if (trimmed.isEmpty()) eliminatedOptions - q.id else eliminatedOptions + (q.id to trimmed)
                }
            }
            optionHapticTick++
        }
        syncSelectedOptionsToWebView()
    }

    fun toggleEliminateOption(letter: String) {
        val a = currentAttempt ?: return
        if (!canMutateActiveAttempt(a)) {
            syncSelectedOptionsToWebView(force = true)
            return
        }
        val q = a.questions.getOrNull(a.currentIndex) ?: return
        if (q.kind == QuestionKind.NUMERICAL) return
        val upper = letter.uppercase(Locale.US)
        if (upper.length != 1 || upper[0] !in 'A'..'D') return
        val cur = eliminatedOptions[q.id].orEmpty()
        val nowElim = upper !in cur
        val updated = if (nowElim) cur + upper else cur - upper
        eliminatedOptions = if (updated.isEmpty()) eliminatedOptions - q.id else eliminatedOptions + (q.id to updated)
        if (nowElim && upper in draftResponse.selectedOptions) {
            draftResponse = UserResponse(selectedOptions = draftResponse.selectedOptions - upper)
        }
        optionHapticTick++
        syncSelectedOptionsToWebView()
    }

    internal fun currentEliminatedOptions(): Set<String> {
        val a = currentAttempt ?: return emptySet()
        val q = a.questions.getOrNull(a.currentIndex) ?: return emptySet()
        return eliminatedOptions[q.id].orEmpty()
    }

    fun appendNumericChar(ch: Char) {
        if (!canMutateActiveAttempt(currentAttempt)) return
        val cur = draftResponse.numericalText
        val next = when (ch) {
            '-' -> if (cur.startsWith('-')) cur.removePrefix("-") else "-$cur"
            '.' -> if ('.' in cur) cur else if (cur.isEmpty() || cur == "-") "${cur}0." else "$cur."
            in '0'..'9' -> if (cur.length < 12) "$cur$ch" else cur
            else -> cur
        }
        draftResponse = UserResponse(numericalText = next)
    }

    fun backspaceNumeric() {
        if (!canMutateActiveAttempt(currentAttempt)) return
        val cur = draftResponse.numericalText
        if (cur.isNotEmpty()) {
            draftResponse = UserResponse(numericalText = cur.dropLast(1))
        }
    }

    fun setNumericText(raw: String) {
        if (!canMutateActiveAttempt(currentAttempt)) return
        val filtered = buildString {
            var dot = false
            for ((i, c) in raw.trim().replace(',', '.').replace('−', '-').withIndex()) {
                when {
                    c == '-' && i == 0 -> append(c)
                    c == '.' && !dot -> {
                        dot = true
                        append(c)
                    }
                    c in '0'..'9' && length < 12 -> append(c)
                }
            }
        }
        draftResponse = UserResponse(numericalText = filtered)
    }

    fun clearResponse() {
        val a = currentAttempt ?: return
        if (!canMutateActiveAttempt(a)) return
        val idx = a.currentIndex.takeIf { it in a.questions.indices } ?: return
        draftResponse = UserResponse()
        val updated = a.questions.toMutableList()
        updated[idx] = updated[idx].copy(response = UserResponse(), visited = true)
        commitAttempt(a.copy(questions = updated))
        syncSelectedOptionsToWebView()
    }

    private fun checkCadenceOnSave(a: MockAttempt, idx: Int, wasBlank: Boolean): Pair<IntegrityReport, String?> {
        val l = ledger ?: return a.integrity to null
        if (!wasBlank || draftResponse.isBlank || a.phase != AttemptPhase.RUNNING) {
            return l.snapshot() to null
        }
        val q = a.questions[idx]
        val res = l.recordAnswerSaved(
            nowMs = System.currentTimeMillis(),
            elapsedSec = elapsedSecondsOf(a),
            questionNumber = q.number,
            questionShownAtMs = questionShownAtMs,
            priorSpentSeconds = q.spentSeconds,
        )
        val snap = l.snapshot()
        activeIntegrity = snap
        return snap to if (res.requireHumanCheck) res.reason else null
    }

    fun saveAndNext() {
        val a = currentAttempt ?: return
        if (!canMutateActiveAttempt(a)) return
        val idx = a.currentIndex.takeIf { it in a.questions.indices } ?: return
        if (!draftResponse.isBlank && !MockExamEngine.canSaveAnswerInSection(a, idx)) {
            val q = a.questions[idx]
            onMessage?.invoke(appContext.getString(R.string.mock_section_cap_reached, q.maxAttemptInSection, q.sectionCode))
            return
        }
        val wasBlank = a.questions[idx].response.isBlank
        val (integritySnap, challengeReason) = checkCadenceOnSave(a, idx, wasBlank)
        val updated = a.questions.toMutableList()
        updated[idx] = updated[idx].copy(
            response = draftResponse,
            markedForReview = false,
            visited = true,
        )
        if (challengeReason != null) {
            val next = a.copy(questions = updated, integrity = integritySnap)
            commitAttempt(next)
            queueHumanChallenge(challengeReason, next)
            pauseExam(recordLeave = false)
            return
        }
        val nextIdx = (idx + 1) % updated.size
        jumpInternal(a.copy(questions = updated, integrity = integritySnap), nextIdx, saveDraft = false)
    }

    fun markForReviewAndNext() {
        val a = currentAttempt ?: return
        if (!canMutateActiveAttempt(a)) return
        val idx = a.currentIndex.takeIf { it in a.questions.indices } ?: return
        val canSave = draftResponse.isBlank || MockExamEngine.canSaveAnswerInSection(a, idx)
        if (!canSave) {
            val q = a.questions[idx]
            onMessage?.invoke(appContext.getString(R.string.mock_section_cap_reached, q.maxAttemptInSection, q.sectionCode))
            return
        }
        val wasBlank = a.questions[idx].response.isBlank
        val (integritySnap, challengeReason) = checkCadenceOnSave(a, idx, wasBlank)
        val updated = a.questions.toMutableList()
        updated[idx] = updated[idx].copy(
            response = draftResponse,
            markedForReview = true,
            visited = true,
        )
        if (challengeReason != null) {
            val next = a.copy(questions = updated, integrity = integritySnap)
            commitAttempt(next)
            queueHumanChallenge(challengeReason, next)
            pauseExam(recordLeave = false)
            return
        }
        val nextIdx = (idx + 1) % updated.size
        jumpInternal(a.copy(questions = updated, integrity = integritySnap), nextIdx, saveDraft = false)
    }

    fun goPrevious() {
        val a = currentAttempt ?: return
        if (a.questions.isEmpty()) return
        val prev = (a.currentIndex - 1 + a.questions.size) % a.questions.size
        jumpInternal(a, prev, saveDraft = true)
    }

    fun jumpTo(index: Int) {
        val a = currentAttempt ?: return
        if (index !in a.questions.indices) return
        jumpInternal(a, index, saveDraft = a.phase == AttemptPhase.RUNNING)
    }

    fun jumpToSubject(subject: JeeSubject) {
        val a = currentAttempt ?: return
        val idx = a.questions.indexOfFirst { it.subject == subject }
        if (idx >= 0) jumpTo(idx)
    }

    fun jumpToSection(subject: JeeSubject, sectionIndex: Int) {
        val a = currentAttempt ?: return
        val idx = a.questions.indexOfFirst { it.subject == subject && it.sectionIndex == sectionIndex }
        if (idx >= 0) jumpTo(idx)
    }

    private fun jumpInternal(base: MockAttempt, targetIndex: Int, saveDraft: Boolean) {
        if (base.phase != AttemptPhase.RUNNING && base.phase != AttemptPhase.SUBMITTED) return
        if (base.phase == AttemptPhase.RUNNING && (pendingHumanChallenge != null || securitySnapshot.hasBlocker)) return
        val updated = base.questions.toMutableList()
        val cur = base.currentIndex
        if (saveDraft && base.phase == AttemptPhase.RUNNING && cur in updated.indices && draftResponse != updated[cur].response) {
            if (draftResponse.isBlank || MockExamEngine.canSaveAnswerInSection(base, cur)) {
                updated[cur] = updated[cur].copy(response = draftResponse, visited = true)
            }
        }
        val reveal = base.phase == AttemptPhase.SUBMITTED
        if (!reveal) {
            updated[targetIndex] = updated[targetIndex].copy(visited = true)
        }
        val next = base.copy(currentIndex = targetIndex, questions = updated)
        if (reveal) {
            currentAttempt = next
        } else {
            commitAttempt(next)
            draftResponse = updated[targetIndex].response
        }
        ensureQuestionLoaded(next, targetIndex, reveal = reveal)
    }

    fun submitExam(autoSubmitted: Boolean = false) {
        val a = currentAttempt ?: return
        if (a.phase == AttemptPhase.SUBMITTED) return
        stopTimer()
        eliminatedOptions = emptyMap()
        val updated = a.questions.toMutableList()
        val cur = a.currentIndex
        if (cur in updated.indices && draftResponse != updated[cur].response) {
            if (draftResponse.isBlank || MockExamEngine.canSaveAnswerInSection(a, cur)) {
                updated[cur] = updated[cur].copy(response = draftResponse, visited = true)
            }
        }
        val l = ensureLedger(a)
        l.record(
            kind = IntegrityEventKind.SESSION_SUBMITTED,
            nowMs = System.currentTimeMillis(),
            elapsedSec = elapsedSecondsOf(a),
            detail = if (autoSubmitted) "Time expired" else "User submitted",
            questionNumber = currentQuestionNumber(a),
        )
        val finalIntegrity = l.snapshot()
        activeIntegrity = finalIntegrity
        pendingHumanChallenge = null
        val submitted = a.copy(
            phase = AttemptPhase.SUBMITTED,
            submittedAtMs = System.currentTimeMillis(),
            questions = updated,
            integrity = finalIntegrity,
        )
        ledger = null
        currentAttempt = submitted
        resumableAttempt = null
        syncExamLockFlags()

        val newSeen = LinkedHashSet(seenIds).apply {
            updated.forEach { if (it.id.isNotBlank()) add(it.id) }
        }
        val trimmedSeen = if (newSeen.size > MAX_SEEN_IDS) newSeen.toList().takeLast(MAX_SEEN_IDS).toSet() else newSeen
        seenIds = trimmedSeen
        persistSeenAsync(trimmedSeen)

        val nextHistory = (listOf(submitted) + history.filterNot { it.attemptId == submitted.attemptId })
            .take(MAX_HISTORY_ENTRIES)
        history = nextHistory
        scope.launch(Dispatchers.IO) { activeFile.delete() }
        persistHistoryAsync(nextHistory)

        if (autoSubmitted) {
            onMessage?.invoke(appContext.getString(R.string.mock_time_up_submitted))
        }
        // Reset cached exam-mode DOM state so opening Solutions performs a fresh spoiler-revealed load
        // once the WebView is mounted (Review opens on Analysis with the WebView detached).
        resetQuestionLoadState()
        keysFetchBlocked = false
        keysFetchStatus = null
        // Automatically harvest keys for all questions missing one (attempted first so the net score
        // updates right away, followed by skipped questions so the full Answer Key populates).
        if (submitted.questions.any { it.answerKey == null }) {
            refreshMissingKeys(includeUnattempted = true)
        }
    }

    fun setManualOverride(questionIndex: Int, override: ManualOverride) {
        val a = currentAttempt ?: return
        if (questionIndex !in a.questions.indices) return
        val updated = a.questions.toMutableList()
        updated[questionIndex] = updated[questionIndex].copy(manualOverride = override)
        val next = a.copy(questions = updated)
        commitAttempt(next)
    }

    fun setManualAnswerKey(questionIndex: Int, key: AnswerKey?) {
        val a = currentAttempt ?: return
        if (questionIndex !in a.questions.indices) return
        val updated = a.questions.toMutableList()
        updated[questionIndex] = updated[questionIndex].copy(
            answerKey = key,
            keyAutoDetected = false,
            manualOverride = ManualOverride.NONE,
        )
        commitAttempt(a.copy(questions = updated))
        if (loadedReveal && updated[questionIndex].id == loadedQuestionId) {
            val q = updated[questionIndex]
            val correct = (q.answerKey as? AnswerKey.Options)?.correct.orEmpty()
            lastSyncedReviewKey = null
            syncReviewToWebView(q.response.selectedOptions, correct, lastAccentHex)
        }
    }

    private fun applyDetectedKeyToAttempt(
        targetAttemptId: String,
        idx: Int,
        key: AnswerKey,
        detectedKind: QuestionKind?,
        markingPair: Pair<Int, Int>?,
        allowOverwriteAuto: Boolean,
    ): Boolean {
        val live = currentAttempt?.takeIf { it.attemptId == targetAttemptId }
            ?: history.firstOrNull { it.attemptId == targetAttemptId }
            ?: return false
        val q = live.questions.getOrNull(idx) ?: return false
        if (q.answerKey != null && (!allowOverwriteAuto || !q.keyAutoDetected)) return false
        var nextQ = q.copy(answerKey = key, keyAutoDetected = true)
        if (':' in q.id && detectedKind != null && detectedKind != q.kind &&
            !(q.kind == QuestionKind.MATCH_LIST && detectedKind == QuestionKind.SINGLE_MCQ)
        ) {
            val isAdv = live.exam == JeeExam.ADVANCED
            val newMarking = when {
                isAdv && detectedKind == QuestionKind.MULTI_MCQ ->
                    if (markingPair != null && markingPair.second == -2) MarkingScheme.ADV_MULTI_2025 else MarkingScheme.ADV_MULTI_2026
                markingPair != null -> MarkingScheme(markingPair.first, markingPair.second)
                isAdv && detectedKind == QuestionKind.NUMERICAL -> MarkingScheme.ADV_NUMERICAL
                isAdv -> MarkingScheme.ADV_SINGLE
                else -> MarkingScheme.MAIN_STANDARD
            }
            nextQ = nextQ.copy(kind = detectedKind, sectionTitle = detectedKind.label, marking = newMarking)
        }
        val updated = live.questions.toMutableList()
        updated[idx] = nextQ
        val merged = live.copy(questions = updated)
        if (currentAttempt?.attemptId == targetAttemptId) {
            commitAttempt(merged)
        } else {
            val nextHistory = history.map { if (it.attemptId == targetAttemptId) merged else it }
            history = nextHistory
            persistHistoryAsync(nextHistory)
        }
        return true
    }

    private fun parseWebViewQuestionKey(rawJson: String, q: MockQuestion): MockExamParser.ExtractedQuestionMeta? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val badge = obj.optString("badge")
        val detectedKind = MockExamParser.detectKindFromBadge(badge)
        val effKind = detectedKind ?: q.kind
        val markingPair = MockExamParser.detectMarkingFromBadge(badge)
        val domOpts = ArrayList<String>()
        obj.optJSONArray("options")?.let { arr ->
            for (i in 0 until arr.length()) domOpts.add(arr.optString(i))
        }
        val optTexts = LinkedHashMap<String, String>()
        obj.optJSONObject("optionTexts")?.let { ot ->
            val keys = ot.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = ot.optString(k)
                if (v.isNotBlank()) optTexts[k] = v
            }
        }
        val answerText = obj.optString("answer")
        val expText = obj.optString("explanation")
        val scriptSnippet = obj.optString("scriptSnippet")
        val qid = q.id.substringAfterLast(':')
        val key = MockExamParser.parseAnswerKey(effKind, domOpts, answerText, expText, optTexts)
            ?: MockExamParser.extractAnswerFromScript(scriptSnippet, qid, effKind)
        return MockExamParser.ExtractedQuestionMeta(detectedKind, markingPair, key, false)
    }

    fun refreshMissingKeys(includeUnattempted: Boolean = true, forceRecheck: Boolean = false) {
        val a = currentAttempt ?: return
        if (a.phase != AttemptPhase.SUBMITTED || refreshingKeys) return
        val targets = a.questions.mapIndexedNotNull { i, q ->
            val eligibleScope = if (includeUnattempted) true else q.isAnswered
            val eligibleKey = if (forceRecheck) {
                q.answerKey == null || q.keyAutoDetected
            } else {
                q.answerKey == null && q.manualOverride == ManualOverride.NONE
            }
            if (eligibleScope && eligibleKey) i to q else null
        }.sortedByDescending { (_, q) -> q.isAnswered }
        if (targets.isEmpty()) {
            keysFetchBlocked = false
            keysFetchStatus = null
            return
        }
        refreshingKeys = true
        keysFetchBlocked = false
        keysFetchProgress = 0 to targets.size
        keysFetchStatus = "Checking 0/${targets.size}…"
        val targetAttemptId = a.attemptId
        val done = AtomicInteger(0)
        val foundCount = AtomicInteger(0)
        val sawChallenge = AtomicInteger(0)
        val sawHttpFail = AtomicInteger(0)
        val needsWebView = java.util.Collections.synchronizedList(ArrayList<Pair<Int, MockQuestion>>())
        refreshKeysJob?.cancel()
        refreshKeysJob = scope.launch {
            try {
                // Stage 1: fast concurrent streaming SSR fetch (HTML + non-heading labels + bounded Next.js payloads).
                val sem = Semaphore(MAX_CONCURRENT_FETCHES)
                coroutineScope {
                    targets.map { (idx, q) ->
                        async {
                            sem.withPermit {
                                delay(FETCH_PACE_MS)
                                val qid = q.id.substringAfterLast(':')
                                val res = withContext(Dispatchers.IO) {
                                    streamExamSide(q.url) { r ->
                                        val m = MockExamParser.extractFirstQuestionFromStream(r, q.kind, questionId = qid)
                                        MockExamParser.StreamParseResult(listOf(m), m.sawChallenge, 0)
                                    }
                                }
                                var resolved = false
                                when (res) {
                                    is StreamFetchResult.Ok -> {
                                        val meta = res.data.firstOrNull()
                                        if (meta?.answerKey != null) {
                                            resolved = true
                                            if (applyDetectedKeyToAttempt(targetAttemptId, idx, meta.answerKey, meta.kind, meta.marking, forceRecheck)) {
                                                foundCount.incrementAndGet()
                                            }
                                        } else {
                                            if (meta?.sawChallenge == true) sawChallenge.incrementAndGet()
                                            needsWebView.add(idx to q)
                                        }
                                    }
                                    is StreamFetchResult.Challenge -> {
                                        sawChallenge.incrementAndGet()
                                        needsWebView.add(idx to q)
                                    }
                                    is StreamFetchResult.RateLimited, is StreamFetchResult.Failed -> {
                                        sawHttpFail.incrementAndGet()
                                        needsWebView.add(idx to q)
                                    }
                                }
                                if (resolved) {
                                    val d = done.incrementAndGet()
                                    keysFetchProgress = d to targets.size
                                    keysFetchStatus = "Checking $d/${targets.size} (${foundCount.get()} found)…"
                                }
                            }
                        }
                    }.awaitAll()
                }

                // Stage 2: offscreen WebView fallback (reuses ExamSIDE cookies + executes JS/expands solutions).
                val orderedFallback = needsWebView.sortedByDescending { (_, q) -> q.isAnswered }
                val maxFallback = 35
                var consecutiveCf = 0
                var blockedByCf = false
                for ((fbIdx, pair) in orderedFallback.withIndex()) {
                    val (idx, q) = pair
                    if (blockedByCf || fbIdx >= maxFallback) {
                        done.incrementAndGet()
                        continue
                    }
                    val payload = fetchCompactJsonViaWebView(
                        url = q.url,
                        mode = LoaderExtractMode.QUESTION_KEY,
                        paperPrefix = q.id.substringAfterLast(':'),
                    )
                    if (payload == "CF") {
                        sawChallenge.incrementAndGet()
                        consecutiveCf++
                        if (consecutiveCf >= 2) blockedByCf = true
                    } else {
                        consecutiveCf = 0
                        if (!payload.isNullOrBlank()) {
                            val meta = parseWebViewQuestionKey(payload, q)
                            if (meta?.answerKey != null) {
                                if (applyDetectedKeyToAttempt(targetAttemptId, idx, meta.answerKey, meta.kind, meta.marking, forceRecheck)) {
                                    foundCount.incrementAndGet()
                                }
                            }
                        }
                    }
                    val d = done.incrementAndGet()
                    keysFetchProgress = d to targets.size
                    keysFetchStatus = "Checking $d/${targets.size} (${foundCount.get()} found)…"
                }

                val liveAfter = currentAttempt?.takeIf { it.attemptId == targetAttemptId }
                val stillMissing = liveAfter?.questions?.count { it.answerKey == null && it.manualOverride == ManualOverride.NONE } ?: 0
                keysFetchBlocked = stillMissing > 0 && (blockedByCf || sawChallenge.get() > 0)
                keysFetchStatus = when {
                    stillMissing == 0 -> "All ${liveAfter?.questions?.size ?: targets.size} keys verified"
                    blockedByCf -> "Paused · ExamSIDE verification needed ($stillMissing missing)"
                    sawChallenge.get() > 0 -> "${foundCount.get()} found · $stillMissing still missing (verification needed)"
                    sawHttpFail.get() > 0 -> "${foundCount.get()} found · $stillMissing couldn't be loaded"
                    else -> "${foundCount.get()} found · $stillMissing not published in page text"
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                keysFetchStatus = "Key check interrupted · tap Re-check"
            } finally {
                refreshingKeys = false
                keysFetchProgress = null
                refreshKeysJob = null
            }
        }
    }

    private fun commitAttempt(next: MockAttempt) {
        currentAttempt = next
        if (next.phase == AttemptPhase.SUBMITTED) {
            val nextHistory = history.map { if (it.attemptId == next.attemptId) next else it }
            history = nextHistory
            persistHistoryAsync(nextHistory)
        } else {
            resumableAttempt = next
            persistActiveAsync(next)
        }
    }

    private fun startTimer() {
        timerJob?.cancel()
        persistTickCounter = 0
        securityTickCounter = 0
        lastTickElapsedRtMs = SystemClock.elapsedRealtime()
        lastTickWallMs = System.currentTimeMillis()
        timerJob = scope.launch {
            while (isActive) {
                delay(1000L)
                val a = currentAttempt ?: break
                if (a.phase != AttemptPhase.RUNNING) break
                val nowRt = SystemClock.elapsedRealtime()
                val nowWall = System.currentTimeMillis()
                val drift = kotlin.math.abs((nowWall - lastTickWallMs) - (nowRt - lastTickElapsedRtMs))
                lastTickElapsedRtMs = nowRt
                lastTickWallMs = nowWall
                if (drift > CLOCK_JUMP_THRESHOLD_MS) {
                    val l = ensureLedger(a)
                    l.record(
                        kind = IntegrityEventKind.CLOCK_ANOMALY,
                        nowMs = nowWall,
                        elapsedSec = elapsedSecondsOf(a),
                        detail = "Wall clock shifted by ${drift / 1000L}s",
                        questionNumber = currentQuestionNumber(a),
                        cooldownMs = 30_000L,
                    )
                    updateIntegrityOnCurrent(l.snapshot())
                }
                val live = currentAttempt ?: break
                if (live.phase != AttemptPhase.RUNNING) break
                val nextRem = (live.remainingSeconds - 1).coerceAtLeast(0)
                val idx = live.currentIndex
                val updated = live.questions.toMutableList()
                if (idx in updated.indices) {
                    updated[idx] = updated[idx].copy(spentSeconds = updated[idx].spentSeconds + 1)
                }
                val next = live.copy(remainingSeconds = nextRem, questions = updated)
                currentAttempt = next
                resumableAttempt = next
                if (nextRem == 0) {
                    submitExam(autoSubmitted = true)
                    break
                }
                if (++securityTickCounter >= 2) {
                    securityTickCounter = 0
                    refreshSecurityEnvironment()
                    if (currentAttempt?.phase != AttemptPhase.RUNNING) break
                }
                if (++persistTickCounter >= 10) {
                    persistTickCounter = 0
                    persistActiveAsync(currentAttempt ?: next)
                }
            }
        }
    }

    private fun stopTimer() {
        timerJob?.cancel()
        timerJob = null
    }

    private fun persistActiveAsync(attempt: MockAttempt) {
        val json = runCatching { MockExamParser.encodeAttempt(attempt).toString() }.getOrNull() ?: return
        scope.launch(Dispatchers.IO) { runCatching { activeFile.writeText(json) } }
    }

    private fun persistHistoryAsync(list: List<MockAttempt>) {
        val json = runCatching { MockExamParser.encodeHistory(list) }.getOrNull() ?: return
        scope.launch(Dispatchers.IO) { runCatching { historyFile.writeText(json) } }
    }

    private fun persistSeenAsync(set: Set<String>) {
        val json = runCatching { JSONArray(set.toList()).toString() }.getOrNull() ?: return
        scope.launch(Dispatchers.IO) { runCatching { seenFile.writeText(json) } }
    }

    // --- Live Exam Mode WebView ---

    internal fun syncTheme(isDark: Boolean, backgroundArgb: Int, tint: MockWebTint = MockWebTint.NONE) {
        if (!nightInvertInitialized) {
            nightInvertInitialized = true
            nightInvert = isDark
        }
        if (darkTheme == isDark && bgArgb == backgroundArgb && webTint == tint) return
        darkTheme = isDark
        bgArgb = backgroundArgb
        webTint = tint
        webView?.let { wv ->
            wv.setBackgroundColor(backgroundArgb)
            applyInvertCss(wv, nightInvert, webTint)
        }
    }

    private fun hideWebViewImmediate(wv: WebView?) {
        wv ?: return
        wv.animate().cancel()
        wv.alpha = 0f
        wv.translationY = 0f
    }

    private fun revealWebViewSmooth(wv: WebView?, animate: Boolean) {
        wv ?: return
        wv.animate().cancel()
        if (!animate || wv.alpha >= 0.99f) {
            wv.alpha = 1f
            wv.translationY = 0f
            return
        }
        val shift = wv.resources.displayMetrics.density * 8f
        wv.alpha = 0f
        wv.translationY = shift
        wv.animate()
            .alpha(1f)
            .translationY(0f)
            .setDuration(220L)
            .setInterpolator(DecelerateInterpolator(1.8f))
            .start()
    }

    fun toggleNightInvert() {
        nightInvert = !nightInvert
        webView?.let { applyInvertCss(it, nightInvert, webTint) }
    }

    fun reloadCurrentQuestion() {
        val a = currentAttempt ?: return
        if (a.phase != AttemptPhase.RUNNING && a.phase != AttemptPhase.SUBMITTED) return
        if (a.phase == AttemptPhase.RUNNING && (pendingHumanChallenge != null || securitySnapshot.hasBlocker)) return
        val idx = a.currentIndex.takeIf { it in a.questions.indices } ?: return
        questionError = null
        questionIsolationFailed = false
        questionNeedsChallenge = false
        questionDiagnostic = null
        lastIsolationDiagnostic = null
        lastReadySig = ""
        loadedUrl = ""
        ensureQuestionLoaded(a, idx, reveal = a.phase == AttemptPhase.SUBMITTED, force = true)
    }

    internal fun acquire(context: Context): Pair<Int, View> {
        val wv = webView ?: runCatching { buildExamWebView(context) }.onFailure {
            webViewAlive = false
            questionLoading = false
            questionError = appContext.getString(R.string.webview_unavailable)
        }.getOrNull()?.also {
            webView = it
            webViewAlive = true
        } ?: return 0 to View(context)
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        wv.visibility = View.VISIBLE
        wv.translationX = 0f
        wv.translationY = 0f
        wv.scaleX = 1f
        wv.scaleY = 1f
        if (questionReady && questionError == null && !questionIsolationFailed && !questionNeedsChallenge) {
            revealWebViewSmooth(wv, animate = false)
        } else {
            hideWebViewImmediate(wv)
        }
        wv.onResume()
        val token = ++hostToken
        mainHandler.post {
            if (hostToken != token || webView !== wv) return@post
            currentAttempt?.let { a ->
                if ((a.phase == AttemptPhase.RUNNING || a.phase == AttemptPhase.SUBMITTED) && a.questions.isNotEmpty()) {
                    ensureQuestionLoaded(a, a.currentIndex.coerceIn(0, a.questions.lastIndex), reveal = a.phase == AttemptPhase.SUBMITTED)
                }
            }
        }
        return token to wv
    }

    internal fun release(token: Int) {
        if (token != 0 && hostToken == token) {
            revealJob?.cancel()
            isolationRetryJob?.cancel()
            hydrationGuardJob?.cancel()
            val wv = webView ?: return
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.onPause()
        }
    }

    private fun isTrustedWebViewUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val host = runCatching { Uri.parse(url).host }.getOrNull()
        return ExamSideUrl.isBrowseHost(host)
    }

    private fun isSameQuestionUrl(candidateNorm: String, currentLoaded: String, questionId: String): Boolean {
        if (candidateNorm.equals(currentLoaded, ignoreCase = true)) return true
        val candSlug = candidateNorm.substringAfterLast('/')
        val curSlug = currentLoaded.substringAfterLast('/')
        val candId = MockExamParser.extractQuestionId(candSlug)
        if (candId.length < 10) return false
        val curId = MockExamParser.extractQuestionId(curSlug)
        val rawQid = questionId.substringAfterLast(':')
        return candId.equals(curId, ignoreCase = true) ||
            (rawQid.length >= 10 && candId.equals(rawQid, ignoreCase = true))
    }

    private fun decodeJsString(raw: String?): String? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return runCatching { JSONArray("[$raw]").optString(0, "") }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    internal fun ensureQuestionLoaded(attempt: MockAttempt, index: Int, reveal: Boolean, force: Boolean = false) {
        val q = attempt.questions.getOrNull(index) ?: return
        val wv = webView ?: return
        val hideMeta = attempt.hideMetaDuringTest && !reveal
        val lockWeb = !reveal
        (wv as? ProtectedExamWebView)?.examLocked = lockWeb
        MockExamSecurityProbe.applyWebViewProtection(wv, locked = lockWeb)
        // Reload whenever `reveal` changes so spoilers scrubbed from the DOM during an active exam
        // return cleanly in post-submit Solutions mode.
        val sameTargetUrl = loadedUrl == q.url || (loadedUrl.isNotEmpty() && isSameQuestionUrl(loadedUrl, q.url, q.id))
        if (!force && sameTargetUrl && loadedReveal == reveal && questionError == null && !questionIsolationFailed && !questionNeedsChallenge) {
            if (questionReady) {
                if (loadedHideMeta != hideMeta || loadedQuestionId != q.id) {
                    loadedHideMeta = hideMeta
                    loadedQuestionId = q.id
                    lastReadySig = ""
                    hydrationGuardJob?.cancel()
                    injectExamMode(wv, reveal, hideMeta, lockWeb, loadSeq)
                    scheduleHydrationGuard(wv, q.id, reveal, hideMeta, lockWeb, loadSeq)
                }
                if (!questionLoading && questionReady) revealWebViewSmooth(wv, animate = false)
                return
            }
            // Recover an in-flight or stuck load (e.g. interrupted by pause/resume or Rough Sheet switch).
            loadedHideMeta = hideMeta
            loadedQuestionId = q.id
            val curNorm = MockExamParser.normalizeExamSideUrl(wv.url.orEmpty())
            val sameLoaded = curNorm != null && isSameQuestionUrl(curNorm, q.url, q.id)
            val elapsedSinceStart = if (loadStartedAtMs > 0L) SystemClock.elapsedRealtime() - loadStartedAtMs else Long.MAX_VALUE
            if (sameLoaded && (wv.progress >= 100 || pageFinishedAtMs > 0L)) {
                if (pageFinishedAtMs == 0L) pageFinishedAtMs = SystemClock.elapsedRealtime()
                questionLoading = true
                hideWebViewImmediate(wv)
                injectExamMode(wv, reveal, hideMeta, lockWeb, loadSeq)
                scheduleHydrationGuard(wv, q.id, reveal, hideMeta, lockWeb, loadSeq)
                startRevealWatchdog(wv, loadSeq, reveal, hideMeta, lockWeb, postFinish = true)
                return
            }
            if (sameLoaded || (questionLoading && elapsedSinceStart < 3_000L && revealJob?.isActive == true)) {
                if (revealJob?.isActive != true) {
                    startRevealWatchdog(wv, loadSeq, reveal, hideMeta, lockWeb, postFinish = false)
                }
                return
            }
        }
        val prevNorm = MockExamParser.normalizeExamSideUrl(wv.url.orEmpty())
        val reloadingSameInReveal = reveal && prevNorm != null && isSameQuestionUrl(prevNorm, q.url, q.id)
        val seq = if (loadSeq >= Int.MAX_VALUE - 1) 1 else loadSeq + 1
        loadSeq = seq
        loadedUrl = q.url
        loadedReveal = reveal
        loadedHideMeta = hideMeta
        loadedQuestionId = q.id
        isolationRetryCount = 0
        loadStartedAtMs = SystemClock.elapsedRealtime()
        pageFinishedAtMs = 0L
        lastHttpErrorStatus = 0
        lastIsolationDiagnostic = null
        lastReadySig = ""
        lastSyncedKey = null
        lastSyncedReviewKey = null
        questionError = null
        questionIsolationFailed = false
        questionNeedsChallenge = false
        questionDiagnostic = null
        questionLoading = true
        questionReady = false
        questionInlineOptions = emptySet()
        revealJob?.cancel()
        isolationRetryJob?.cancel()
        hydrationGuardJob?.cancel()
        // Keep the WebView hidden until single-question isolation succeeds (never flash Q2–Q4 or answers).
        // When entering Solutions on the same URL previously scrubbed in live mode, reload so wiped nodes return.
        hideWebViewImmediate(wv)
        if (reloadingSameInReveal) wv.reload() else wv.loadUrl(q.url)
        startRevealWatchdog(wv, seq, reveal, hideMeta, lockWeb, postFinish = false)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildExamWebView(context: Context): WebView {
        val wv = ProtectedExamWebView(context)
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
            textZoom = questionTextZoom
        }
        wv.setBackgroundColor(bgArgb)
        hideWebViewImmediate(wv)
        val lockWeb = isSecurityLocked && !loadedReveal
        wv.examLocked = lockWeb
        MockExamSecurityProbe.applyWebViewProtection(wv, locked = lockWeb)
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(wv, false)
        }
        val bridge = MockExamBridge(
            isTrustedOrigin = { isTrustedWebViewUrl(wv.url) },
            onReady = { payload -> handleQuestionReady(payload, fromDirectReturn = false) },
            onHtmlCaptured = { token, html -> handleLoaderPayload(token, html) },
            onSecurity = { kindId, detail -> onWebSecurityEvent(kindId, detail) },
            onOptionSelect = { letter, seq ->
                if (seq == loadSeq && !loadedReveal && questionReady) {
                    toggleOption(letter)
                }
            },
            onOptionElim = { letter, seq ->
                if (seq == loadSeq && !loadedReveal && questionReady) {
                    toggleEliminateOption(letter)
                }
            },
        )
        wv.addJavascriptInterface(bridge, BRIDGE_NAME)
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return true
                if (request.isForMainFrame) {
                    val norm = MockExamParser.normalizeExamSideUrl(url)
                    if (norm != null && norm == loadedUrl) return false
                    if (norm != null && request.isRedirect) {
                        loadedUrl = norm
                        return false
                    }
                    if (norm != null && !request.hasGesture() && isSameQuestionUrl(norm, loadedUrl, loadedQuestionId)) {
                        loadedUrl = norm
                        return false
                    }
                    val host = runCatching { Uri.parse(url).host }.getOrNull().orEmpty().lowercase(Locale.US)
                    if (host == "challenges.cloudflare.com" || host.endsWith(".cloudflare.com")) {
                        markQuestionNeedsChallenge("redirect_cf")
                    }
                    // During a live mock, keep navigation locked to the active question URL so accidental taps can't browse away.
                    return true
                }
                return false
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                val target = view ?: return
                if (target !== webView || url == "about:blank") return
                questionLoading = true
                questionReady = false
                questionInlineOptions = emptySet()
                questionIsolationFailed = false
                questionNeedsChallenge = false
                questionDiagnostic = null
                isolationRetryCount = 0
                pageFinishedAtMs = 0L
                lastHttpErrorStatus = 0
                lastIsolationDiagnostic = null
                lastReadySig = ""
                isolationRetryJob?.cancel()
                hydrationGuardJob?.cancel()
                hideWebViewImmediate(target)
                startRevealWatchdog(target, loadSeq, loadedReveal, loadedHideMeta, !loadedReveal, postFinish = false)
            }

            override fun onPageCommitVisible(view: WebView?, url: String?) {
                val target = view ?: return
                if (target !== webView || questionReady || questionError != null) return
                if (url.isNullOrBlank() || url == "about:blank" || !isTrustedWebViewUrl(url)) return
                applyInvertCss(target, nightInvert, webTint)
                injectExamMode(target, loadedReveal, loadedHideMeta, !loadedReveal, loadSeq)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                val target = view ?: return
                if (target !== webView || questionError != null || url.isNullOrBlank() || url == "about:blank") return
                if (!isTrustedWebViewUrl(url)) {
                    val host = runCatching { Uri.parse(url).host }.getOrNull().orEmpty().lowercase(Locale.US)
                    if (host == "challenges.cloudflare.com" || host.endsWith(".cloudflare.com")) {
                        markQuestionNeedsChallenge("finish_cf")
                    }
                    return
                }
                val seq = loadSeq
                val reveal = loadedReveal
                val hideMeta = loadedHideMeta
                val lockWeb = !reveal
                val qId = loadedQuestionId
                pageFinishedAtMs = SystemClock.elapsedRealtime()
                applyInvertCss(target, nightInvert, webTint)
                injectExamMode(target, reveal, hideMeta, lockWeb, seq)
                scheduleHydrationGuard(target, qId, reveal, hideMeta, lockWeb, seq)
                startRevealWatchdog(target, seq, reveal, hideMeta, lockWeb, postFinish = true)
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?,
            ) {
                if (view === webView && request?.isForMainFrame == true && errorResponse != null) {
                    lastHttpErrorStatus = errorResponse.statusCode
                }
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                if (view === webView && request?.isForMainFrame == true) {
                    revealJob?.cancel()
                    isolationRetryJob?.cancel()
                    hydrationGuardJob?.cancel()
                    questionLoading = false
                    questionReady = false
                    questionInlineOptions = emptySet()
                    questionIsolationFailed = false
                    questionNeedsChallenge = false
                    questionDiagnostic = null
                    questionError = error?.description?.toString()?.takeIf { it.isNotBlank() } ?: ""
                    hideWebViewImmediate(view)
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                if (view === webView) {
                    revealJob?.cancel()
                    isolationRetryJob?.cancel()
                    hydrationGuardJob?.cancel()
                    webView = null
                    webViewAlive = false
                    questionLoading = false
                    questionReady = false
                    questionInlineOptions = emptySet()
                    questionIsolationFailed = false
                    questionNeedsChallenge = false
                    questionDiagnostic = null
                    lastReadySig = ""
                    pageFinishedAtMs = 0L
                    loadedUrl = ""
                    questionError = appContext.getString(R.string.webview_crashed)
                    (view?.parent as? ViewGroup)?.removeView(view)
                    runCatching { view?.destroy() }
                    hostToken++
                    viewGeneration++
                    return true
                }
                return false
            }
        }
        return wv
    }

    private fun startRevealWatchdog(
        target: WebView,
        seq: Int,
        reveal: Boolean,
        hideMeta: Boolean,
        lockWeb: Boolean,
        postFinish: Boolean,
    ) {
        revealJob?.cancel()
        revealJob = scope.launch {
            val started = SystemClock.elapsedRealtime()
            val deadline = if (postFinish) REVEAL_HARD_TIMEOUT_MS else REVEAL_PRE_FINISH_TIMEOUT_MS
            val schedule = if (postFinish) {
                longArrayOf(1_200L, 2_800L, 5_500L, 9_000L, REVEAL_HARD_TIMEOUT_MS)
            } else {
                longArrayOf(1_200L, 2_400L, 4_000L, 6_000L, 8_500L, 11_500L, 15_000L, 18_500L, REVEAL_PRE_FINISH_TIMEOUT_MS)
            }
            for (checkpoint in schedule) {
                val wait = (started + checkpoint) - SystemClock.elapsedRealtime()
                if (wait > 0L) delay(wait)
                if (seq != loadSeq || webView !== target) return@launch
                if (questionReady || questionError != null || questionNeedsChallenge || questionIsolationFailed) return@launch
                if (checkpoint < deadline) {
                    if (target.isAttachedToWindow && isTrustedWebViewUrl(target.url)) {
                        applyInvertCss(target, nightInvert, webTint)
                        injectExamMode(target, reveal, hideMeta, lockWeb, seq)
                    }
                } else {
                    if (!target.isAttachedToWindow) return@launch
                    val fallback = if (postFinish) "timeout_${REVEAL_HARD_TIMEOUT_MS / 1000}s" else "timeout_pre_finish"
                    val base = lastIsolationDiagnostic ?: fallback
                    val diag = if (lastHttpErrorStatus > 0 && "http=" !in base) "$base http=$lastHttpErrorStatus" else base
                    failQuestionIsolation(diag)
                }
            }
        }
    }

    private fun markQuestionNeedsChallenge(reason: String = "cf_challenge") {
        revealJob?.cancel()
        isolationRetryJob?.cancel()
        hydrationGuardJob?.cancel()
        questionLoading = false
        questionReady = false
        questionInlineOptions = emptySet()
        questionIsolationFailed = false
        questionNeedsChallenge = true
        questionDiagnostic = null
        hideWebViewImmediate(webView)
        Log.w(LOG_TAG, "Question requires ExamSIDE verification (seq=$loadSeq, reason=$reason)")
    }

    private fun failQuestionIsolation(diag: String) {
        if (lastHttpErrorStatus == 403 || lastHttpErrorStatus == 503) {
            markQuestionNeedsChallenge("http_$lastHttpErrorStatus")
            return
        }
        revealJob?.cancel()
        isolationRetryJob?.cancel()
        hydrationGuardJob?.cancel()
        questionLoading = false
        questionReady = false
        questionInlineOptions = emptySet()
        questionNeedsChallenge = false
        hideWebViewImmediate(webView)
        if (lastHttpErrorStatus == 404 || lastHttpErrorStatus == 410 || lastHttpErrorStatus == 429 || lastHttpErrorStatus in 500..599) {
            questionIsolationFailed = false
            questionDiagnostic = null
            questionError = "HTTP $lastHttpErrorStatus"
            Log.w(LOG_TAG, "Question load HTTP error (seq=$loadSeq, status=$lastHttpErrorStatus, diag=$diag)")
            return
        }
        questionIsolationFailed = true
        questionDiagnostic = diag.take(120)
        Log.w(LOG_TAG, "Question isolation failed (seq=$loadSeq): $diag")
    }

    private fun formatIsolationDiagnostic(reason: String, qCount: Int, visLen: Int, tier: Int, httpStatus: Int): String {
        val parts = ArrayList<String>(5)
        parts.add(reason.ifBlank { "unknown" })
        parts.add("q=$qCount")
        if (visLen >= 0) parts.add("len=$visLen")
        if (tier > 0) parts.add("t=$tier")
        if (httpStatus > 0) parts.add("http=$httpStatus")
        return parts.joinToString(" ")
    }

    private fun handleQuestionReady(payloadJson: String, fromDirectReturn: Boolean = false) {
        val parsed = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return
        val seq = parsed.optInt("seq", loadSeq)
        if (seq != loadSeq) return

        val reason = parsed.optString("reason")
        val qCount = parsed.optInt("qCount", parsed.optInt("visibleMarkers", 0))
        val visLen = parsed.optInt("visLen", -1)
        val tier = parsed.optInt("tier", 0)
        val challenge = parsed.optBoolean("challenge", false)
        if (challenge) {
            markQuestionNeedsChallenge(reason.ifBlank { "cf_dom" })
            return
        }

        val isolated = parsed.optBoolean("isolated", false)
        if (!isolated) {
            if (questionReady || questionError != null || questionNeedsChallenge || questionIsolationFailed) return
            val pending = parsed.optBoolean("pending", false)
            val diag = formatIsolationDiagnostic(reason, qCount, visLen, tier, lastHttpErrorStatus)
            lastIsolationDiagnostic = diag
            val wv = webView ?: return
            val finished = pageFinishedAtMs > 0L
            val sinceFinish = if (finished) SystemClock.elapsedRealtime() - pageFinishedAtMs else 0L
            if (finished && sinceFinish >= REVEAL_HARD_TIMEOUT_MS) {
                failQuestionIsolation(diag)
                return
            }
            if (finished && !pending && sinceFinish >= MIN_ISOLATION_FAIL_MS && isolationRetryCount >= 3) {
                failQuestionIsolation(diag)
                return
            }
            // Coalesce retries so simultaneous hydration/bridge/direct-return callbacks never burn the retry budget.
            if (isolationRetryJob?.isActive != true && isolationRetryCount < MAX_ISOLATION_RETRIES) {
                isolationRetryCount++
                val attemptSeq = loadSeq
                val waitMs = minOf(400L + isolationRetryCount * 250L, 2_000L)
                val reveal = loadedReveal
                val hideMeta = loadedHideMeta
                isolationRetryJob = scope.launch {
                    delay(waitMs)
                    if (attemptSeq == loadSeq && webView === wv && wv.isAttachedToWindow &&
                        !questionReady && questionError == null && !questionNeedsChallenge && !questionIsolationFailed
                    ) {
                        injectExamMode(wv, reveal, hideMeta, !reveal, attemptSeq)
                    }
                }
            } else if (finished && !pending && isolationRetryCount >= MAX_ISOLATION_RETRIES && isolationRetryJob?.isActive != true && sinceFinish >= MIN_ISOLATION_FAIL_MS) {
                failQuestionIsolation(diag)
            }
            return
        }

        val badge = parsed.optString("badge")
        val answerText = parsed.optString("answer")
        val explanationText = parsed.optString("explanation")
        val boundArr = if (loadedReveal) null else parsed.optJSONArray("boundOptions")
        val parsedBound = buildSet {
            if (boundArr != null) {
                for (i in 0 until boundArr.length()) {
                    val lt = boundArr.optString(i).trim().uppercase(Locale.US)
                    if (lt.length == 1 && lt[0] in 'A'..'D') add(lt)
                }
            }
        }
        val readySig = "$seq|${if (loadedReveal) 1 else 0}|${if (loadedHideMeta) 1 else 0}|$badge|${answerText.hashCode()}|${explanationText.hashCode()}|${parsed.optJSONArray("options")?.toString().orEmpty()}|${parsedBound.sorted().joinToString(",")}|${if (parsed.optBoolean("hasRevOpts", false)) 1 else 0}"
        if (questionReady && readySig == lastReadySig) {
            revealWebViewSmooth(webView, animate = false)
            return
        }
        lastReadySig = readySig

        revealJob?.cancel()
        isolationRetryJob?.cancel()
        questionDiagnostic = null
        lastIsolationDiagnostic = null
        val a = currentAttempt
        var activeQuestionForReview: MockQuestion? = null
        if (a != null) {
            val domOpts = ArrayList<String>()
            parsed.optJSONArray("options")?.let { arr ->
                for (i in 0 until arr.length()) domOpts.add(arr.optString(i))
            }
            val optionTexts = LinkedHashMap<String, String>()
            parsed.optJSONObject("optionTexts")?.let { ot ->
                val keys = ot.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = ot.optString(k)
                    if (v.isNotBlank()) optionTexts[k] = v
                }
            }
            val idx = a.questions.indexOfFirst { it.id == loadedQuestionId }.takeIf { it >= 0 } ?: a.currentIndex
            val q = a.questions.getOrNull(idx)
            if (q != null) {
                var updatedQ = q
                var changed = false
                // Refine kind & marking automatically for year-wise past-paper questions (`paperSlug:qid`) whose live badge is now known.
                if (':' in q.id) {
                    val detectedKind = MockExamParser.detectKindFromBadge(badge)
                    if (detectedKind != null && detectedKind != q.kind && !(q.kind == QuestionKind.MATCH_LIST && detectedKind == QuestionKind.SINGLE_MCQ)) {
                        val isAdv = a.exam == JeeExam.ADVANCED
                        val pair = MockExamParser.detectMarkingFromBadge(badge)
                        val newMarking = when {
                            isAdv && detectedKind == QuestionKind.MULTI_MCQ ->
                                if (pair != null && pair.second == -2) MarkingScheme.ADV_MULTI_2025 else MarkingScheme.ADV_MULTI_2026
                            pair != null -> MarkingScheme(pair.first, pair.second)
                            isAdv && detectedKind == QuestionKind.NUMERICAL -> MarkingScheme.ADV_NUMERICAL
                            isAdv -> MarkingScheme.ADV_SINGLE
                            else -> MarkingScheme.MAIN_STANDARD
                        }
                        updatedQ = updatedQ.copy(
                            kind = detectedKind,
                            sectionTitle = detectedKind.label,
                            marking = newMarking,
                        )
                        if (idx == a.currentIndex && updatedQ.response.isBlank) {
                            draftResponse = UserResponse()
                        }
                        changed = true
                    }
                }
                val canReplaceKey = updatedQ.answerKey == null || (loadedReveal && updatedQ.keyAutoDetected && (domOpts.isNotEmpty() || answerText.isNotBlank()))
                if (canReplaceKey) {
                    val key = MockExamParser.parseAnswerKey(updatedQ.kind, domOpts, answerText, explanationText, optionTexts)
                    if (key != null && key != updatedQ.answerKey) {
                        updatedQ = updatedQ.copy(answerKey = key, keyAutoDetected = true)
                        changed = true
                    }
                }
                if (changed) {
                    val list = a.questions.toMutableList()
                    list[idx] = updatedQ
                    commitAttempt(a.copy(questions = list))
                }
                activeQuestionForReview = updatedQ
            }
        }
        val wasReady = questionReady
        val effectiveBound = if (!loadedReveal && currentLoadedKind() != QuestionKind.NUMERICAL && parsedBound.size >= 4) parsedBound else emptySet()
        questionInlineOptions = effectiveBound
        questionIsolationFailed = false
        questionNeedsChallenge = false
        questionLoading = false
        questionReady = true
        if (!loadedReveal && effectiveBound.isNotEmpty()) {
            lastSyncedKey = null
            syncSelectedOptionsToWebView()
        } else if (loadedReveal && activeQuestionForReview != null) {
            val rq = activeQuestionForReview
            val correct = (rq.answerKey as? AnswerKey.Options)?.correct.orEmpty()
            lastSyncedReviewKey = null
            syncReviewToWebView(rq.response.selectedOptions, correct, lastAccentHex)
        }
        if (!wasReady && tier == 3) {
            Log.w(LOG_TAG, "Isolated question via anchorless fallback (seq=$seq, reason=$reason, len=$visLen, direct=$fromDirectReturn)")
        }
        if (!wasReady && !loadedReveal) {
            questionShownAtMs = System.currentTimeMillis()
        }
        webView?.let { wv ->
            if (!wasReady) wv.scrollTo(0, 0)
            revealWebViewSmooth(wv, animate = !wasReady)
        }
    }

    private fun scheduleHydrationGuard(
        wv: WebView,
        questionId: String,
        reveal: Boolean,
        hideMeta: Boolean,
        lockInput: Boolean,
        seq: Int,
    ) {
        hydrationGuardJob?.cancel()
        val delays = if (reveal) longArrayOf(400L, 900L, 1400L) else longArrayOf(350L, 800L, 1400L)
        hydrationGuardJob = scope.launch {
            for (d in delays) {
                delay(d)
                if (seq != loadSeq || webView !== wv || !wv.isAttachedToWindow ||
                    loadedQuestionId != questionId || questionError != null || questionNeedsChallenge
                ) {
                    break
                }
                injectExamMode(wv, reveal, hideMeta, lockInput, seq)
            }
        }
    }

    private fun currentLoadedKind(): QuestionKind? {
        val a = currentAttempt ?: return null
        val q = loadedQuestionId?.let { id -> a.questions.firstOrNull { it.id == id } }
            ?: a.questions.getOrNull(a.currentIndex)
        return q?.kind
    }

    internal fun syncSelectedOptionsToWebView(
        selected: Set<String> = draftResponse.selectedOptions,
        force: Boolean = false,
    ) {
        syncSelectedOptionsToWebView(selected, lastAccentHex, force = force)
    }

    internal fun syncSelectedOptionsToWebView(
        selected: Set<String>,
        accentHex: String?,
        eliminated: Set<String> = currentEliminatedOptions(),
        force: Boolean = false,
    ) {
        val safeHex = accentHex?.takeIf { HEX_COLOR_RE.matches(it) }
        lastAccentHex = safeHex
        val wv = webView ?: return
        if (loadedReveal || !questionReady) return
        val clean = selected.asSequence()
            .map { it.trim().uppercase(Locale.US) }
            .filter { it.length == 1 && it[0] in 'A'..'D' }
            .sorted()
            .joinToString(",") { "'$it'" }
        val elimClean = eliminated.asSequence()
            .map { it.trim().uppercase(Locale.US) }
            .filter { it.length == 1 && it[0] in 'A'..'D' }
            .sorted()
            .joinToString(",") { "'$it'" }
        val hexArg = safeHex?.let { "'$it'" } ?: "null"
        val sig = "$loadSeq|$clean|$elimClean|$hexArg"
        if (!force && sig == lastSyncedKey) return
        lastSyncedKey = sig
        runCatching {
            wv.evaluateJavascript("(function(){try{if(window.__npSetSelected)window.__npSetSelected([$clean],$hexArg,[$elimClean]);}catch(e){}})();", null)
        }
    }

    internal fun syncReviewToWebView(
        chosen: Set<String>,
        correct: Set<String>,
        accentHex: String?,
    ) {
        val safeHex = accentHex?.takeIf { HEX_COLOR_RE.matches(it) }
        lastAccentHex = safeHex
        val wv = webView ?: return
        if (!loadedReveal || !questionReady) return
        val chosenJs = chosen.asSequence()
            .map { it.trim().uppercase(Locale.US) }
            .filter { it.length == 1 && it[0] in 'A'..'D' }
            .sorted()
            .joinToString(",") { "'$it'" }
        val correctJs = correct.asSequence()
            .map { it.trim().uppercase(Locale.US) }
            .filter { it.length == 1 && it[0] in 'A'..'D' }
            .sorted()
            .joinToString(",") { "'$it'" }
        val hexArg = safeHex?.let { "'$it'" } ?: "null"
        val sig = "$loadSeq|$chosenJs|$correctJs|$hexArg"
        if (sig == lastSyncedReviewKey) return
        lastSyncedReviewKey = sig
        runCatching {
            wv.evaluateJavascript("(function(){try{if(window.__npSetReview)window.__npSetReview([$chosenJs],[$correctJs],$hexArg);}catch(e){}})();", null)
        }
    }

    internal fun scrollToSolutionInWebView() {
        val wv = webView ?: return
        if (!loadedReveal || !questionReady) return
        runCatching {
            wv.evaluateJavascript("(function(){try{if(window.__npScrollToSolution)window.__npScrollToSolution();}catch(e){}})();", null)
        }
    }

    private fun injectExamMode(wv: WebView, revealSolution: Boolean, hideMeta: Boolean, lockInput: Boolean, seq: Int) {
        val kind = currentLoadedKind()
        val allowSelect = !revealSolution && lockInput && kind != QuestionKind.NUMERICAL
        val isMulti = kind == QuestionKind.MULTI_MCQ
        val script = "($EXAM_MODE_JS)(${if (revealSolution) "true" else "false"}, ${if (hideMeta) "true" else "false"}, ${if (lockInput) "true" else "false"}, $seq, ${if (allowSelect) "true" else "false"}, ${if (isMulti) "true" else "false"});"
        runCatching {
            wv.evaluateJavascript(script) { raw ->
                if (seq != loadSeq || webView !== wv) return@evaluateJavascript
                val decoded = decodeJsString(raw) ?: return@evaluateJavascript
                if (decoded.length <= MAX_BRIDGE_PAYLOAD_CHARS && isTrustedWebViewUrl(wv.url)) {
                    handleQuestionReady(decoded, fromDirectReturn = true)
                }
            }
        }.onFailure { err ->
            Log.w(LOG_TAG, "evaluateJavascript failed (seq=$seq)", err)
        }
    }

    private fun applyInvertCss(wv: WebView, enabled: Boolean, tint: MockWebTint) {
        val css = when {
            enabled -> "html{filter:invert(0.92) hue-rotate(180deg)!important;background:#fff!important;}video,picture{filter:invert(1) hue-rotate(180deg)!important;}"
            tint == MockWebTint.SEPIA -> "html{filter:sepia(0.24) brightness(0.97) contrast(0.98)!important;background:#fff!important;}"
            tint == MockWebTint.HIGH_CONTRAST -> "html{filter:contrast(1.18)!important;background:#fff!important;}"
            else -> ""
        }
        val js = if (css.isNotEmpty()) {
            "(function(){var id='$INVERT_STYLE_ID';var s=document.getElementById(id);if(!s){s=document.createElement('style');s.id=id;(document.head||document.documentElement).appendChild(s);}s.textContent='$css';})();"
        } else {
            "(function(){var e=document.getElementById('$INVERT_STYLE_ID');if(e)e.remove();})();"
        }
        wv.evaluateJavascript(js, null)
    }

    // --- Memory-safe streaming HTTP fetch + 24h JSON disk cache + compact-DOM WebView fallback ---

    private fun safeCacheFile(prefix: String, key: String): File {
        val safe = key.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(140)
        return File(cacheDir, "${prefix}_$safe.json")
    }

    private fun readBoundedText(file: File): String? {
        if (!file.isFile) return null
        val len = file.length()
        if (len <= 0L || len > MAX_CACHE_FILE_BYTES) {
            runCatching { file.delete() }
            return null
        }
        return runCatching { file.readText() }.onFailure { runCatching { file.delete() } }.getOrNull()
    }

    private suspend fun readCachedChapterIndex(key: String): List<IndexedPyq>? =
        readCachedIndexByFileKey("ch_$key")

    private suspend fun writeCachedChapterIndex(key: String, items: List<IndexedPyq>) =
        writeCachedIndexByFileKey("ch_$key", items)

    private suspend fun readCachedIndexByFileKey(key: String): List<IndexedPyq>? = withContext(Dispatchers.IO) {
        val f = safeCacheFile("idx", key)
        val raw = readBoundedText(f) ?: return@withContext null
        val decoded = MockExamParser.decodeIndexCache(raw, System.currentTimeMillis(), INDEX_CACHE_TTL_MS)
        if (decoded == null) runCatching { f.delete() }
        decoded
    }

    private suspend fun writeCachedIndexByFileKey(key: String, items: List<IndexedPyq>) = withContext(Dispatchers.IO) {
        runCatching {
            safeCacheFile("idx", key).writeText(MockExamParser.encodeIndexCache(System.currentTimeMillis(), items))
        }
    }

    private suspend fun readCachedPapers(exam: JeeExam): List<PastPaperRef>? = withContext(Dispatchers.IO) {
        val f = safeCacheFile("papers", exam.id)
        val raw = readBoundedText(f) ?: return@withContext null
        val decoded = MockExamParser.decodePapersCache(raw, System.currentTimeMillis(), INDEX_CACHE_TTL_MS)
        if (decoded == null) runCatching { f.delete() }
        decoded
    }

    private suspend fun writeCachedPapers(exam: JeeExam, papers: List<PastPaperRef>) = withContext(Dispatchers.IO) {
        runCatching {
            safeCacheFile("papers", exam.id).writeText(MockExamParser.encodePapersCache(System.currentTimeMillis(), papers))
        }
    }

    /**
     * Streams an HTTPS `questions.examside.com` response straight into [parse] using a small rolling
     * buffer (with gzip decompression) without buffering the full HTML document on the heap.
     */
    private fun <T> streamExamSide(
        initialUrl: String,
        parse: (Reader) -> MockExamParser.StreamParseResult<T>,
    ): StreamFetchResult<List<T>> {
        var current = initialUrl
        for (hop in 0..MAX_REDIRECTS) {
            if (Thread.currentThread().isInterrupted) return StreamFetchResult.Failed
            val uri = runCatching { URI(current) }.getOrNull() ?: return StreamFetchResult.Failed
            if (!uri.scheme.equals("https", true) || !ExamSideUrl.isBrowseHost(uri.host)) {
                return StreamFetchResult.Failed
            }
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(current).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 8_000
                    readTimeout = 12_000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", HTTP_USER_AGENT)
                    setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                    setRequestProperty("Accept-Encoding", "gzip")
                    if (ExamSideUrl.shouldSendCookiesTo(uri.host)) {
                        val cookie = runCatching { CookieManager.getInstance().getCookie(current) }.getOrNull()
                        if (!cookie.isNullOrBlank()) setRequestProperty("Cookie", cookie)
                    }
                }
                val code = conn.responseCode
                if (code in 301..308 && code != 304) {
                    val loc = conn.getHeaderField("Location") ?: return StreamFetchResult.Failed
                    current = runCatching { uri.resolve(loc).toString() }.getOrNull() ?: return StreamFetchResult.Failed
                    continue
                }
                if (code == 429) {
                    return StreamFetchResult.RateLimited
                }
                if (code == 403 || code == 503) {
                    return StreamFetchResult.Challenge
                }
                if (code != HttpURLConnection.HTTP_OK) {
                    return StreamFetchResult.Failed
                }
                val isGzip = conn.contentEncoding?.contains("gzip", ignoreCase = true) == true
                val rawStream = conn.inputStream ?: return StreamFetchResult.Failed
                val decodedStream = if (isGzip) GZIPInputStream(BufferedInputStream(rawStream, 16_384)) else BufferedInputStream(rawStream, 16_384)
                val parsed = BufferedReader(InputStreamReader(decodedStream, Charsets.UTF_8), 16_384).use { reader ->
                    parse(reader)
                }
                return if (parsed.sawChallenge && parsed.items.isEmpty()) {
                    StreamFetchResult.Challenge
                } else {
                    StreamFetchResult.Ok(parsed.items)
                }
            } catch (_: Throwable) {
                return StreamFetchResult.Failed
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
        return StreamFetchResult.Failed
    }

    /**
     * Lightweight offscreen WebView fallback invoked only when Cloudflare blocks direct HTTP.
     * Extracts ONLY a tiny compact JSON array of `<h2>` + `<a href>` entries (~10–25 KB) rather
     * than copying multi-megabyte `outerHTML` across the JS bridge, and blocks extraneous assets.
     */
    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun fetchCompactJsonViaWebView(
        url: String,
        mode: LoaderExtractMode,
        paperPrefix: String = "",
        examSlug: String = "jee-main",
    ): String? = webViewFetchMutex.withLock {
        withContext(Dispatchers.Main.immediate) {
            val token = loaderTokenSeq.incrementAndGet()
            val deferred = CompletableDeferred<String?>()
            loaderPending?.second?.cancel()
            loaderExtractMode = mode
            loaderPaperPrefix = paperPrefix
            loaderExamSlug = examSlug
            loaderPending = token to deferred

            val wv = loaderWebView ?: runCatching {
                val created = WebView(appContext)
                with(created.settings) {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    loadsImagesAutomatically = false
                    blockNetworkImage = true
                    allowFileAccess = false
                    allowContentAccess = false
                    cacheMode = WebSettings.LOAD_DEFAULT
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                }
                runCatching {
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(created, false)
                }
                val bridge = MockExamBridge(
                    isTrustedOrigin = {
                        val host = runCatching { URI(created.url.orEmpty()).host }.getOrNull()
                        ExamSideUrl.isBrowseHost(host)
                    },
                    onReady = {},
                    onHtmlCaptured = { t, payload -> handleLoaderPayload(t, payload) },
                )
                created.addJavascriptInterface(bridge, BRIDGE_NAME)
                created.webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                        val reqUrl = request?.url ?: return null
                        if (request.isForMainFrame) return null
                        val host = reqUrl.host?.lowercase(Locale.US).orEmpty()
                        val path = reqUrl.path?.lowercase(Locale.US).orEmpty()
                        val isAllowedHost = ExamSideUrl.isBrowseHost(host) ||
                            host.endsWith(".cloudflare.com") || host == "challenges.cloudflare.com"
                        val isHeavyAsset = path.endsWith(".css") || path.endsWith(".woff") || path.endsWith(".woff2") ||
                            path.endsWith(".ttf") || path.endsWith(".png") || path.endsWith(".jpg") ||
                            path.endsWith(".jpeg") || path.endsWith(".webp") || path.endsWith(".gif") ||
                            path.endsWith(".svg") || path.endsWith(".mp4")
                        return if (!isAllowedHost || isHeavyAsset) {
                            WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                        } else {
                            null
                        }
                    }

                    override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                        val activeToken = loaderPending?.first ?: return
                        if (finishedUrl.isNullOrBlank() || finishedUrl == "about:blank") return
                        val host = runCatching { URI(finishedUrl).host }.getOrNull()
                        if (!ExamSideUrl.isBrowseHost(host)) return
                        val w = view ?: return
                        dispatchLoaderExtract(w, activeToken, allowRetry = true)
                    }

                    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                        if (request?.isForMainFrame == true) {
                            val pending = loaderPending
                            loaderPending = null
                            pending?.second?.complete(null)
                        }
                    }

                    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                        val pending = loaderPending
                        loaderPending = null
                        pending?.second?.complete(null)
                        loaderWebView = null
                        runCatching { view?.destroy() }
                        return true
                    }
                }
                created
            }.getOrNull()?.also { loaderWebView = it } ?: return@withContext null

            try {
                wv.onResume()
                wv.loadUrl(url)
                withTimeoutOrNull(WEBVIEW_FETCH_TIMEOUT_MS) { deferred.await() }
            } finally {
                if (loaderPending?.first == token) loaderPending = null
                runCatching {
                    wv.stopLoading()
                    wv.onPause()
                }
            }
        }
    }

    private fun dispatchLoaderExtract(wv: WebView, token: Int, allowRetry: Boolean) {
        val script = when (loaderExtractMode) {
            LoaderExtractMode.CHAPTER -> "($EXTRACT_CHAPTER_LINKS_JS)();"
            LoaderExtractMode.PAPER -> "($EXTRACT_PAPER_LINKS_JS)(${JSONObject.quote(loaderPaperPrefix)});"
            LoaderExtractMode.YEAR_INDEX -> "($EXTRACT_YEAR_INDEX_JS)(${JSONObject.quote(loaderExamSlug)});"
            LoaderExtractMode.QUESTION_KEY -> "($EXTRACT_QUESTION_KEY_JS)(${JSONObject.quote(loaderPaperPrefix)});"
        }
        runCatching {
            wv.evaluateJavascript(script) { raw ->
                val pending = loaderPending
                if (pending == null || pending.first != token) return@evaluateJavascript
                val decoded = runCatching {
                    if (raw.isNullOrBlank() || raw == "null") "" else JSONArray("[$raw]").optString(0, "")
                }.getOrDefault("")
                val needsRetry = decoded == "CF" || decoded == "[]" ||
                    (loaderExtractMode == LoaderExtractMode.QUESTION_KEY && (decoded.isEmpty() || decoded.contains("\"ready\":false")))
                if (needsRetry && allowRetry) {
                    val waitMs = if (decoded == "CF" || decoded == "[]" || decoded.isEmpty()) 2200L else 1500L
                    mainHandler.postDelayed({
                        if (loaderPending?.first == token && loaderWebView === wv) {
                            dispatchLoaderExtract(wv, token, allowRetry = false)
                        }
                    }, waitMs)
                } else {
                    handleLoaderPayload(token, decoded)
                }
            }
        }.onFailure {
            handleLoaderPayload(token, "")
        }
    }

    private fun handleLoaderPayload(token: Int, payload: String) {
        val pending = loaderPending
        if (pending != null && pending.first == token) {
            loaderPending = null
            val safe = payload.takeIf { it.isNotBlank() && it.length <= MAX_BRIDGE_PAYLOAD_CHARS }
            pending.second.complete(safe)
        }
    }

    private fun destroyLoaderWebView() {
        val pending = loaderPending
        loaderPending = null
        pending?.second?.complete(null)
        val wv = loaderWebView ?: return
        loaderWebView = null
        runCatching {
            wv.stopLoading()
            (wv.parent as? ViewGroup)?.removeView(wv)
            wv.destroy()
        }
    }

    fun destroy() {
        stopTimer()
        buildJob?.cancel()
        refreshKeysJob?.cancel()
        revealJob?.cancel()
        isolationRetryJob?.cancel()
        hydrationGuardJob?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        QuickSearchGuard.blockedForActiveExam = false
        QuickSearchGuard.onBlocked = null
        currentAttempt?.takeIf { it.phase == AttemptPhase.RUNNING || it.phase == AttemptPhase.PAUSED }?.let { a ->
            val snap = ledger?.snapshot() ?: a.integrity
            val paused = if (a.phase == AttemptPhase.RUNNING) a.copy(phase = AttemptPhase.PAUSED, integrity = snap) else a.copy(integrity = snap)
            runCatching { activeFile.writeText(MockExamParser.encodeAttempt(paused).toString()) }
        }
        ledger = null
        scope.cancel()
        webView?.let { wv ->
            runCatching {
                wv.animate().cancel()
                wv.stopLoading()
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.destroy()
            }
        }
        webView = null
        destroyLoaderWebView()
        webViewAlive = false
        onMessage = null
    }
}

/**
 * Pure ES5 script (no Kotlin template interpolation markers) that strictly isolates question #1
 * on a live `questions.examside.com` page across both nested-card and flat-sibling DOM layouts,
 * guards against Next.js hydration re-renders via a debounced `MutationObserver`, strips site
 * chrome & promo banners, hides (and in locked mode scrubs) answers & explanations during an
 * active test (`reveal = false`), blocks copy/selection/shortcut exfiltration (`lockInput = true`),
 * auto-expands solutions in review (`reveal = true`), and reports extracted key signals back to
 * [MockExamBridge.onQuestionReady]. Never falls back to revealing `document.body`.
 */
internal val EXAM_MODE_JS_PART1 = """
function(reveal, hideMeta, lockInput, seq, allowSelect, isMulti) {
  try {
    var root = document.documentElement;
    var styleId = 'nitepad-mock-exam-style';
    var styleEl = document.getElementById(styleId);
    if (!styleEl) {
      styleEl = document.createElement('style');
      styleEl.id = styleId;
      styleEl.textContent = [
        'html, body { margin: 0 !important; padding: 0 !important; background: #ffffff !important; overflow-x: hidden !important; }',
        'html.nitepad-exam-pending body { opacity: 0 !important; pointer-events: none !important; }',
        '.nitepad-mock-hidden, [data-np-hide="1"] { display: none !important; visibility: hidden !important; height: 0 !important; max-height: 0 !important; overflow: hidden !important; margin: 0 !important; padding: 0 !important; border: 0 !important; }',
        'html.nitepad-exam-locked .nitepad-exam-spoiler, html.nitepad-exam-locked [data-np-spoiler="1"] { display: none !important; visibility: hidden !important; }',
        'html.nitepad-exam-locked, html.nitepad-exam-locked * { -webkit-user-select: none !important; user-select: none !important; -webkit-touch-callout: none !important; }',
        'html.nitepad-exam-locked .nitepad-exam-nolick, html.nitepad-exam-locked .nitepad-mock-card a { pointer-events: none !important; }',
        'html.nitepad-exam-locked .nitepad-exam-nolick { background: var(--np-opt-bg, #f8fafc) !important; border-color: var(--np-opt-border, #cbd5e1) !important; box-shadow: none !important; }',
        'html.nitepad-exam-locked [data-np-opt] { position: relative !important; overflow: hidden !important; contain: layout style paint !important; pointer-events: auto !important; cursor: pointer !important; -webkit-tap-highlight-color: transparent !important; background-color: var(--np-opt-bg, #f8fafc) !important; background-image: none !important; border: 1.5px solid var(--np-opt-border, #cbd5e1) !important; border-radius: 12px !important; padding-right: 44px !important; box-shadow: none !important; outline: none !important; transform: translate3d(0,0,0) scale(1) !important; opacity: 1 !important; transition: transform 110ms cubic-bezier(0.2,0,0,1), opacity 130ms ease !important; }',
        'html.nitepad-exam-locked [data-np-opt]::before { content: "" !important; position: absolute !important; left: 0 !important; top: 8px !important; bottom: 8px !important; width: 4px !important; border-radius: 0 4px 4px 0 !important; background-color: var(--np-opt-sel-border, #2563eb) !important; opacity: 0 !important; transform: translate3d(-4px,0,0) scaleY(0.25) !important; transform-origin: center !important; pointer-events: none !important; transition: transform 160ms cubic-bezier(0.22,1,0.36,1), opacity 120ms ease !important; }',
        'html.nitepad-exam-locked [data-np-opt]::after { content: "" !important; position: absolute !important; top: 0 !important; right: 0 !important; bottom: 0 !important; left: 0 !important; border-radius: inherit !important; background-color: var(--np-opt-sel-bg, rgba(37,99,235,0.13)) !important; opacity: 0 !important; pointer-events: none !important; transition: opacity 140ms ease !important; }',
        'html.nitepad-exam-locked [data-np-opt] * { pointer-events: none !important; }',
        'html.nitepad-exam-locked [data-np-opt][data-np-pressed="1"] { transform: translate3d(0,0,0) scale(0.985) !important; transition-duration: 55ms !important; }',
        'html.nitepad-exam-locked [data-np-opt][data-np-selected="1"] { border-color: var(--np-opt-sel-border, #2563eb) !important; }',
        'html.nitepad-exam-locked [data-np-opt][data-np-selected="1"]::before { opacity: 1 !important; transform: translate3d(0,0,0) scaleY(1) !important; }',
        'html.nitepad-exam-locked [data-np-opt][data-np-selected="1"]::after { opacity: 1 !important; }',
        'html.nitepad-exam-locked [data-np-opt] [data-np-badge="1"] { border-radius: 6px !important; transition: transform 140ms cubic-bezier(0.22,1,0.36,1) !important; }',
        'html.nitepad-exam-locked [data-np-opt][data-np-selected="1"] [data-np-badge="1"] { background-color: var(--np-opt-sel-border, #2563eb) !important; border-color: var(--np-opt-sel-border, #2563eb) !important; color: #ffffff !important; transform: translate3d(0,0,0) scale(1.04) !important; }',
        'html.nitepad-exam-locked [data-np-opt] [data-np-elim-btn] { pointer-events: auto !important; position: absolute !important; right: 8px !important; top: 50% !important; width: 28px !important; height: 28px !important; margin-top: -14px !important; border-radius: 50% !important; display: flex !important; align-items: center !important; justify-content: center !important; color: #64748b !important; background-color: transparent !important; opacity: 0.58 !important; font-size: 16px !important; line-height: 1 !important; font-weight: 500 !important; z-index: 2 !important; text-decoration: none !important; transition: opacity 130ms ease, transform 150ms cubic-bezier(0.22,1,0.36,1) !important; }',
        'html.nitepad-exam-locked [data-np-opt] [data-np-elim-btn]::before { content: "\\00d7" !important; display: block !important; line-height: 1 !important; }',
        'html.nitepad-exam-locked [data-np-opt] [data-np-elim-btn]:active { transform: translate3d(0,0,0) scale(0.86) !important; }',
        'html.nitepad-exam-locked [data-np-opt][data-np-elim="1"] { opacity: 0.42 !important; }',
        'html.nitepad-exam-locked [data-np-opt][data-np-elim="1"] * { text-decoration: line-through !important; }',
        'html.nitepad-exam-locked [data-np-opt][data-np-elim="1"] [data-np-elim-btn] { opacity: 0.92 !important; text-decoration: none !important; transform: translate3d(0,0,0) rotate(45deg) !important; }',
        '@media (prefers-reduced-motion: reduce) { html.nitepad-exam-locked [data-np-opt], html.nitepad-exam-locked [data-np-opt]::before, html.nitepad-exam-locked [data-np-opt]::after, html.nitepad-exam-locked [data-np-opt] [data-np-badge="1"], html.nitepad-exam-locked [data-np-opt] [data-np-elim-btn] { transition-duration: 1ms !important; } }',
        'html.nitepad-exam-revealed [data-np-rev-opt] { position: relative !important; border-radius: 10px !important; border: 1.5px solid #e2e8f0 !important; padding-right: 98px !important; }',
        'html.nitepad-exam-revealed [data-np-rev-opt][data-np-rev="correct"] { border-color: #16a34a !important; background-color: rgba(22,163,74,0.11) !important; }',
        'html.nitepad-exam-revealed [data-np-rev-opt][data-np-rev="wrong"] { border-color: #dc2626 !important; background-color: rgba(220,38,38,0.10) !important; }',
        'html.nitepad-exam-revealed [data-np-rev-opt][data-np-rev="chosen"] { border-color: var(--np-opt-sel-border, #2563eb) !important; background-color: var(--np-opt-sel-bg, rgba(37,99,235,0.10)) !important; }',
        'html.nitepad-exam-revealed [data-np-rev-tag] { position: absolute !important; right: 10px !important; top: 50% !important; transform: translate3d(0,-50%,0) !important; font-size: 11px !important; font-weight: 700 !important; line-height: 1 !important; padding: 4px 7px !important; border-radius: 6px !important; white-space: nowrap !important; pointer-events: none !important; z-index: 2 !important; }',
        'html.nitepad-exam-revealed [data-np-rev-tag]::before { content: attr(data-np-rev-tag) !important; }',
        'html.nitepad-exam-revealed [data-np-rev-tone="correct"] { background-color: #16a34a !important; color: #ffffff !important; }',
        'html.nitepad-exam-revealed [data-np-rev-tone="correct-soft"] { background-color: rgba(22,163,74,0.16) !important; color: #15803d !important; border: 1px solid rgba(22,163,74,0.4) !important; }',
        'html.nitepad-exam-revealed [data-np-rev-tone="wrong"] { background-color: #dc2626 !important; color: #ffffff !important; }',
        'html.nitepad-exam-revealed [data-np-rev-tone="chosen"] { background-color: var(--np-opt-sel-border, #2563eb) !important; color: #ffffff !important; }',
        'html.nitepad-exam-revealed [data-np-rev-hide="1"] { display: none !important; }',
        'html.nitepad-exam-revealed .nitepad-exam-solution { display: block !important; visibility: visible !important; opacity: 1 !important; max-height: none !important; height: auto !important; overflow: visible !important; margin-top: 12px !important; padding: 12px 14px !important; border-radius: 10px !important; background-color: #f8fafc !important; border: 1px solid #e2e8f0 !important; }',
        'html.nitepad-exam-revealed .nitepad-exam-stale, html.nitepad-exam-revealed [data-np-stale="1"] { display: none !important; }',
        'nav, aside, body > header, body > footer { display: none !important; }',
        '.nitepad-mock-card { max-width: 100% !important; width: 100% !important; margin: 0 !important; padding: 14px 16px 24px 16px !important; box-shadow: none !important; border: none !important; }',
        '.nitepad-mock-card img { max-width: 100% !important; height: auto !important; -webkit-user-drag: none !important; }',
        '.nitepad-mock-card table { max-width: 100% !important; overflow-x: auto !important; display: block !important; }'
      ].join('\n');
      (document.head || root).appendChild(styleEl);
    }

    var prevCfg = window.__npMockCfg;
    var lockVal = lockInput === undefined ? !reveal : !!lockInput;
    var cfg = {
      reveal: !!reveal,
      hideMeta: !!hideMeta,
      lockInput: lockVal,
      allowSelect: allowSelect === undefined ? (!reveal && lockVal) : (!!allowSelect && !reveal && lockVal),
      isMulti: !!isMulti,
      seq: typeof seq === 'number' ? seq : (prevCfg ? prevCfg.seq : 0),
      lastSig: (prevCfg && prevCfg.seq === seq && prevCfg.reveal === !!reveal && prevCfg.hideMeta === !!hideMeta && prevCfg.allowSelect === (allowSelect === undefined ? (!reveal && lockVal) : (!!allowSelect && !reveal && lockVal))) ? prevCfg.lastSig : '',
      scrubbed: (prevCfg && prevCfg.seq === seq && prevCfg.reveal === !!reveal) ? prevCfg.scrubbed : false,
      scrubTimer: prevCfg ? prevCfg.scrubTimer : 0,
      lastSecAt: prevCfg ? prevCfg.lastSecAt : 0
    };
    window.__npMockCfg = cfg;
    var freshQ = !prevCfg || prevCfg.seq !== cfg.seq || cfg.reveal;
    if (!window.__npSelected || freshQ) window.__npSelected = {};
    if (!window.__npElim || freshQ) window.__npElim = {};
    if (!prevCfg || prevCfg.seq !== cfg.seq || !cfg.reveal) window.__npRevState = null;
    var gcs = (typeof window !== 'undefined' && typeof window.getComputedStyle === 'function') ? window.getComputedStyle : null;

    function applyAccentCss(accentHex) {
      var key = (accentHex && /^#[0-9a-fA-F]{6}$/.test(accentHex)) ? accentHex : '';
      if (window.__npLastAccent === key) return;
      window.__npLastAccent = key;
      if (!root || !root.style || !root.style.setProperty) return;
      var wasApp = !!window.__npMockApplying;
      window.__npMockApplying = true;
      try {
        if (key) {
          var rgb = parseInt(key.slice(1, 3), 16) + ',' + parseInt(key.slice(3, 5), 16) + ',' + parseInt(key.slice(5, 7), 16);
          root.style.setProperty('--np-opt-sel-border', key);
          root.style.setProperty('--np-opt-sel-bg', 'rgba(' + rgb + ',0.13)');
        } else if (root.style.removeProperty) {
          root.style.removeProperty('--np-opt-sel-border');
          root.style.removeProperty('--np-opt-sel-bg');
        }
      } finally {
        window.__npMockApplying = wasApp;
      }
    }
    function mapSame(a, b) {
      var ka = 0, kb = 0;
      for (var k in a) { if (a[k]) { ka++; if (!b || !b[k]) return false; } }
      for (var k2 in b) { if (b[k2]) kb++; }
      return ka === kb;
    }
    function setAttrDiff(el, name, val) {
      if (!el || !el.getAttribute) return;
      var cur = el.getAttribute(name);
      if (val === null) {
        if (cur !== null && el.removeAttribute) el.removeAttribute(name);
      } else if (cur !== val && el.setAttribute) {
        el.setAttribute(name, val);
      }
    }
    function applySelection() {
      var c = window.__npMockCfg;
      if (!c || c.reveal) return;
      var sel = window.__npSelected || {};
      var elim = window.__npElim || {};
      var wasApplying = !!window.__npMockApplying;
      window.__npMockApplying = true;
      try {
        var nodes = (window.__npOptNodes && window.__npOptNodes.length) ? window.__npOptNodes : document.querySelectorAll('[data-np-opt]');
        for (var i = 0; i < nodes.length; i++) {
          var lt = nodes[i].getAttribute('data-np-opt');
          var isSel = !!sel[lt];
          var isEl = !!elim[lt] && !isSel;
          setAttrDiff(nodes[i], 'data-np-selected', isSel ? '1' : null);
          setAttrDiff(nodes[i], 'data-np-elim', isEl ? '1' : null);
          setAttrDiff(nodes[i], 'aria-pressed', isSel ? 'true' : 'false');
        }
        var ebtns = (window.__npElimNodes && window.__npElimNodes.length) ? window.__npElimNodes : document.querySelectorAll('[data-np-elim-btn]');
        for (var j = 0; j < ebtns.length; j++) {
          var elt = ebtns[j].getAttribute('data-np-elim-btn');
          setAttrDiff(ebtns[j], 'aria-pressed', (elim[elt] && !sel[elt]) ? 'true' : 'false');
        }
      } finally {
        window.__npMockApplying = wasApplying;
      }
    }
    window.__npSetSelected = function(list, accentHex, elimList) {
      var next = {};
      if (list && list.length) {
        for (var i = 0; i < list.length; i++) {
          var lt = String(list[i] || '').toUpperCase();
          if (/^[A-D]$/.test(lt)) next[lt] = 1;
        }
      }
      var nextElim = window.__npElim || {};
      if (elimList !== undefined) {
        nextElim = {};
        if (elimList && elimList.length) {
          for (var j = 0; j < elimList.length; j++) {
            var elt = String(elimList[j] || '').toUpperCase();
            if (/^[A-D]$/.test(elt) && !next[elt]) nextElim[elt] = 1;
          }
        }
      }
      if (accentHex !== undefined) applyAccentCss(accentHex);
      var unchanged = mapSame(window.__npSelected || {}, next) && mapSame(window.__npElim || {}, nextElim);
      window.__npSelected = next;
      window.__npElim = nextElim;
      if (!unchanged) applySelection();
    };
    function applyReviewHighlights() {
      var c = window.__npMockCfg;
      if (!c || !c.reveal) return;
      var rev = window.__npRevState;
      if (!rev) return;
      var chosen = rev.chosen || {}, correct = rev.correct || {};
      var hasKey = false;
      for (var ck in correct) { if (correct[ck]) { hasKey = true; break; } }
      var wasApp = !!window.__npMockApplying;
      window.__npMockApplying = true;
      try {
        var rNodes = document.querySelectorAll('[data-np-rev-opt]');
        for (var i = 0; i < rNodes.length; i++) {
          var rn = rNodes[i];
          var lt = rn.getAttribute('data-np-rev-opt');
          var isCh = !!chosen[lt], isCo = !!correct[lt];
          var state = null, tagTxt = null, tagTone = null;
          if (isCo && isCh) { state = 'correct'; tagTxt = 'Correct \u00b7 Yours'; tagTone = 'correct'; }
          else if (isCo) { state = 'correct'; tagTxt = 'Correct'; tagTone = 'correct-soft'; }
          else if (isCh && hasKey) { state = 'wrong'; tagTxt = 'Your answer'; tagTone = 'wrong'; }
          else if (isCh) { state = 'chosen'; tagTxt = 'Your answer'; tagTone = 'chosen'; }
          setAttrDiff(rn, 'data-np-rev', state);
          var existingTag = rn.querySelector ? rn.querySelector('[data-np-rev-tag]') : null;
          if (tagTxt) {
            if (!existingTag && document.createElement && rn.appendChild) {
              existingTag = document.createElement('span');
              existingTag.setAttribute('data-np-ui', '1');
              rn.appendChild(existingTag);
            }
            if (existingTag) {
              setAttrDiff(existingTag, 'data-np-rev-tag', tagTxt);
              setAttrDiff(existingTag, 'data-np-rev-tone', tagTone);
            }
          } else if (existingTag && existingTag.parentNode && existingTag.parentNode.removeChild) {
            existingTag.parentNode.removeChild(existingTag);
          }
        }
      } finally {
        window.__npMockApplying = wasApp;
      }
    }
    window.__npSetReview = function(chosenList, correctList, accentHex) {
      var ch = {}, co = {};
      if (chosenList && chosenList.length) {
        for (var i = 0; i < chosenList.length; i++) {
          var a = String(chosenList[i] || '').toUpperCase();
          if (/^[A-D]$/.test(a)) ch[a] = 1;
        }
      }
      if (correctList && correctList.length) {
        for (var j = 0; j < correctList.length; j++) {
          var b = String(correctList[j] || '').toUpperCase();
          if (/^[A-D]$/.test(b)) co[b] = 1;
        }
      }
      if (accentHex !== undefined) applyAccentCss(accentHex);
      window.__npRevState = { chosen: ch, correct: co };
      applyReviewHighlights();
    };
    window.__npScrollToSolution = function() {
      var el = document.querySelector('.nitepad-exam-solution');
      if (el && el.scrollIntoView) {
        try { el.scrollIntoView({ behavior: 'smooth', block: 'start' }); }
        catch (e) { el.scrollIntoView(true); }
      }
    };

    function reportSec(kind, detail) {
      var now = Date.now ? Date.now() : 0;
      if (now && now - cfg.lastSecAt < 900) return;
      cfg.lastSecAt = now;
      try {
        if (window.NitepadMock && window.NitepadMock.onSecurityEvent) {
          window.NitepadMock.onSecurityEvent(String(kind), String(detail || '').slice(0, 120));
        }
      } catch (e) {}
    }

    if (!window.__npMockListenersInstalled && document.addEventListener) {
      window.__npMockListenersInstalled = true;
      var blockEv = function(e) {
        var c = window.__npMockCfg;
        if (!c || !c.lockInput) return;
        if (e.preventDefault) e.preventDefault();
        if (e.stopPropagation) e.stopPropagation();
        if (e.type !== 'selectstart') reportSec('copy_attempt', e.type);
        return false;
      };
      var evNames = ['copy', 'cut', 'contextmenu', 'dragstart', 'selectstart', 'beforecopy'];
      for (var ei = 0; ei < evNames.length; ei++) document.addEventListener(evNames[ei], blockEv, true);
      function findOptTarget(t) {
        var el = t;
        while (el && el !== root && el !== document) {
          if (el.getAttribute && el.getAttribute('data-np-opt')) return el;
          el = el.parentElement || el.parentNode;
        }
        return null;
      }
      function findElimTarget(t) {
        var el = t;
        while (el && el !== root && el !== document) {
          if (el.getAttribute && el.getAttribute('data-np-elim-btn')) return el;
          el = el.parentElement || el.parentNode;
        }
        return null;
      }
      function isInteractiveNode(t) {
        var el = t;
        while (el && el !== root && el !== document) {
          var tag = el.tagName;
          if (tag === 'BUTTON' || tag === 'A' || tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT' || tag === 'SUMMARY' || tag === 'LABEL' || tag === 'DETAILS') return true;
          var rl = el.getAttribute && el.getAttribute('role');
          if (rl === 'button' || rl === 'radio' || rl === 'checkbox' || rl === 'link' || rl === 'tab' || rl === 'switch') return true;
          el = el.parentElement || el.parentNode;
        }
        return false;
      }
      function killEv(e) {
        if (e.preventDefault) e.preventDefault();
        if (e.stopPropagation) e.stopPropagation();
        if (e.stopImmediatePropagation) e.stopImmediatePropagation();
      }
      var pressedEl = null, pressX = 0, pressY = 0;
      function clearPressed() {
        if (pressedEl && pressedEl.removeAttribute) pressedEl.removeAttribute('data-np-pressed');
        pressedEl = null;
      }
      function toggleOptNode(opt, c) {
        clearPressed();
        var lt = opt.getAttribute('data-np-opt');
        if (!/^[A-D]$/.test(lt)) return;
        var cur = window.__npSelected || {};
        var next = {};
        if (c.isMulti) {
          for (var k in cur) { if (cur[k]) next[k] = 1; }
          if (next[lt]) delete next[lt]; else next[lt] = 1;
        } else {
          if (!cur[lt]) next[lt] = 1;
        }
        window.__npSelected = next;
        if (next[lt] && window.__npElim && window.__npElim[lt]) delete window.__npElim[lt];
        applySelection();
        try {
          if (window.NitepadMock && window.NitepadMock.onOptionToggle) window.NitepadMock.onOptionToggle(lt, c.seq);
        } catch (be) {}
      }
      function toggleElimNode(btn, c) {
        clearPressed();
        var lt = btn.getAttribute('data-np-elim-btn');
        if (!/^[A-D]$/.test(lt)) return;
        if (!window.__npElim) window.__npElim = {};
        if (window.__npElim[lt]) {
          delete window.__npElim[lt];
        } else {
          window.__npElim[lt] = 1;
          if (window.__npSelected && window.__npSelected[lt]) delete window.__npSelected[lt];
        }
        applySelection();
        try {
          if (window.NitepadMock && window.NitepadMock.onOptionEliminate) window.NitepadMock.onOptionEliminate(lt, c.seq);
        } catch (be) {}
      }
      document.addEventListener('pointerdown', function(e) {
        var c = window.__npMockCfg;
        if (!c || !c.lockInput || c.reveal || !c.allowSelect) return;
        if (findElimTarget(e.target)) return;
        var opt = findOptTarget(e.target);
        if (opt) {
          clearPressed();
          pressedEl = opt;
          pressX = typeof e.clientX === 'number' ? e.clientX : 0;
          pressY = typeof e.clientY === 'number' ? e.clientY : 0;
          if (opt.setAttribute) opt.setAttribute('data-np-pressed', '1');
        }
      }, true);
      document.addEventListener('pointermove', function(e) {
        if (!pressedEl) return;
        var dx = Math.abs((typeof e.clientX === 'number' ? e.clientX : pressX) - pressX);
        var dy = Math.abs((typeof e.clientY === 'number' ? e.clientY : pressY) - pressY);
        if (dx > 10 || dy > 10) clearPressed();
      }, true);
      document.addEventListener('pointercancel', clearPressed, true);
      document.addEventListener('scroll', clearPressed, true);
      document.addEventListener('click', function(e) {
        clearPressed();
        var c = window.__npMockCfg;
        if (!c || !c.lockInput || c.reveal) return;
        var eb = findElimTarget(e.target);
        if (eb) {
          killEv(e);
          if (c.allowSelect) toggleElimNode(eb, c);
          return false;
        }
        var opt = findOptTarget(e.target);
        if (opt) {
          killEv(e);
          if (c.allowSelect) toggleOptNode(opt, c, e);
          return false;
        }
        var t = e.target;
        var inCard = false;
        for (var p = t; p && p !== root && p !== document; p = p.parentElement || p.parentNode) {
          if (p.classList && p.classList.contains('nitepad-mock-card')) { inCard = true; break; }
        }
        if (inCard || isInteractiveNode(t)) { killEv(e); return false; }
      }, true);
      var ptrEvs = ['mousedown', 'mouseup', 'pointerup'];
      for (var pe = 0; pe < ptrEvs.length; pe++) {
        document.addEventListener(ptrEvs[pe], function(e) {
          if (e.type === 'pointerup' || e.type === 'mouseup') clearPressed();
          var c = window.__npMockCfg;
          if (!c || !c.lockInput || c.reveal) return;
          if (findOptTarget(e.target) || findElimTarget(e.target) || isInteractiveNode(e.target)) {
            if (e.stopPropagation) e.stopPropagation();
            if (e.stopImmediatePropagation) e.stopImmediatePropagation();
          }
        }, true);
      }
      var formEvs = ['submit', 'change'];
      for (var fe = 0; fe < formEvs.length; fe++) {
        document.addEventListener(formEvs[fe], function(e) {
          var c = window.__npMockCfg;
          if (!c || !c.lockInput || c.reveal) return;
          killEv(e);
          return false;
        }, true);
      }
      document.addEventListener('keydown', function(e) {
        var c = window.__npMockCfg;
        if (!c || !c.lockInput) return;
        var k = (e.key || '').toLowerCase();
        var mod = !!(e.ctrlKey || e.metaKey);
        if (k === 'f12' || k === 'printscreen' || (mod && 'cxavspufij'.indexOf(k) >= 0 && k.length === 1)) {
          if (e.preventDefault) e.preventDefault();
          if (e.stopPropagation) e.stopPropagation();
          reportSec('blocked_shortcut', 'web:' + k);
          return false;
        }
        if (!c.reveal && !mod && (k === 'enter' || k === ' ')) {
          var kt = e.target || document.activeElement;
          var kElim = findElimTarget(kt);
          if (kElim) {
            killEv(e);
            if (c.allowSelect) toggleElimNode(kElim, c);
            return false;
          }
          var kOpt = findOptTarget(kt);
          if (kOpt) {
            killEv(e);
            if (c.allowSelect) toggleOptNode(kOpt, c, e);
            return false;
          }
          if (isInteractiveNode(kt)) { killEv(e); return false; }
        }
      }, true);
    }

    var SEP_OPT = '\\s*[\\u2022\\u00B7|\\-:;,\\/]?\\s*';
    var MARK_CHAIN = '[+\\uFF0B]\\s*\\d+(?:\\s*(?:\\/|\\||,|[-\\u2212\\u2013\\u2014+\\uFF0B])\\s*[-\\u2212\\u2013\\u2014+\\uFF0B]?\\s*\\d+)*(?:\\s*marks?)?';
    var MARK_WRAP = '[\\(\\[]?\\s*' + MARK_CHAIN + '\\s*[\\)\\]]?';
    var DIFF_WORD = '[\\(\\[]?\\s*(?:Easy|Medium|Moderate|Hard|Tough|PYQ|Bonus|Dropped)\\s*[\\)\\]]?';
    var TRAIL_MOD = '(?:' + SEP_OPT + '(?:' + MARK_WRAP + '|' + DIFF_WORD + ')){0,3}';
    var LEAD_NUM = '(?:(?:Q\\.?\\s*|#)?\\d{1,3}[\\.\\):\\-]?\\s+)?';
    var LEAD_MARK = '(?:' + MARK_WRAP + SEP_OPT + ')?';
    var BADGE_CORE = '(?:MCQ\\s*\\((?:Single|More\\s+than\\s+One|Multiple|One\\s+or\\s+More|Multi)[^)]*\\)' +
      '|Single\\s+(?:Correct|Choice)(?:\\s+(?:MCQ|Answer|Question|Type|Choice))?' +
      '|(?:Multiple|Multi|One\\s+or\\s+More)\\s+(?:Correct|Choice)(?:\\s+(?:MCQ|Answer|Question|Type|Choice))?' +
      '|Numeric(?:al)?(?:\\s+(?:Value|Type|Answer))?' +
      '|(?:Single\\s+Digit\\s+)?Integer(?:\\s+(?:Value|Type|Answer))?' +
      '|Decimal(?:\\s+(?:Value|Type|Answer))?' +
      '|Match(?:ing)?\\s+(?:the\\s+)?(?:List|Column|Matrix)s?(?:\\s+(?:MCQ|Type))?' +
      '|Matrix\\s+Match(?:\\s+Type)?' +
      '|(?:Linked\\s+)?(?:Paragraph|Comprehension|Passage)(?:\\s+(?:Based|Type))?' +
      '|Assertion[\\s\\-&]+Reason(?:ing)?' +
      '|Statement(?:\\s+(?:Based|Type|I|II|1|2))(?:\\s*(?:&|and)\\s*(?:II|2))?' +
      '|Fill\\s+in\\s+the\\s+Blank(?:s)?|Subjective(?:\\s+(?:Type|Question))?|True\\s*(?:\\/|or)\\s*False)';
    var strictBadgeRe = new RegExp('^' + LEAD_NUM + LEAD_MARK + BADGE_CORE + TRAIL_MOD + '$', 'i');
    var inlineBadgeRe = new RegExp('(' + BADGE_CORE + TRAIL_MOD + ')', 'i');
    var hasMarkRe = /[+\uFF0B]\s*\d+/;
    var badgeExcludeTailRe = /(?:questions|per\s+paper|series|subjects?|chapter\s+test|mock\s+test|problems?|solutions?|archive)$/i;
    var EXAM_NAME = '(?:JEE\\s*(?:\\(\\s*(?:Main|Advanced)\\s*\\)|(?:Main|Advanced))|IIT[\\s\\-]+JEE|AIEEE)';
    var metaAnchorRe = new RegExp(
      '^(?:(?:Asked\\s+in|From)\\s+|' + LEAD_NUM + ')(?:' +
        EXAM_NAME + '(?:\\s*[\\-\\u2013\\u2014\\u2022\\u00B7|:]?\\s*(?:\\d{1,2}(?:st|nd|rd|th)?\\s+[A-Za-z]{3,9}\\s+)?)?(?:19|20)\\d{2}(?:\\s|$|\\(|\\-|\\u2013|:|,|\\u2022|\\u00B7|\\|)' +
        '|(?:19|20)\\d{2}\\s+' + EXAM_NAME + '(?:\\s|$|\\(|\\-|\\u2013|:|,))',
      'i'
    );
    var metaExcludeRe = /(?:Test\s+Series|Ultimate\s+Online|ExamGOAL|Syllabus|subjects|Mock\s+Test|Plans\s+start|Access\s+valid|questions\s+per\s+paper|Chapter[\s\-]?wise|Previous\s+Year|PYQs?\s+with\s+Solutions|Free\s+chapter\s+test|Rank\s+Booster|Crash\s+Course)/i;
    var promoRe = /(?:Ultimate\s+Online\s+Test\s+Series|Transform\s+Your\s+JEE|Plans\s+start\s+at|Start\s+free\s+trial|Free\s+chapter\s+test|Test\s+yourself\s+on|Access\s+valid\s+till|Predictive\s+Percentile)/i;
    var stopHeadingRe = /^(?:Free\s+chapter\s+test|Test\s+yourself\s+on|Start\s+a\s+\d+-question\s+test|Similar\s+questions|Related\s+questions|More\s+questions|Recommended(?:\s+questions)?|Questions\s+Asked\s+from|Previous\s+Question|Next\s+Question|JEE\s+(?:Main|Advanced)\s+subjects|Browse\s+every\s+chapter|.+?\s+by\s+paper|(?:MCQ|Numerical|Integer|Match).*questions\s+per\s+paper)$/i;
    var expandBtnRe = /^(?:(?:show|view|see|reveal|check|open|expand|toggle|read)\s+(?:the\s+|full\s+|detailed\s+|step[\s-]by[\s-]step\s+|complete\s+)?(?:answer|ans\.?|solution|explanation|key)(?:\s*(?:&|and)\s*(?:solution|explanation|answer|key))?|solution|explanation|answer|answer\s*(?:&|and)\s*solution|detailed\s+solution)$/i;
    var revClutterRe = /^(?:bookmark|saved?|save\s+question|report(?:\s+(?:error|issue|bug|question))?|share|copy(?:\s+link)?|like|dislike|upvote|downvote|add\s+to\s+.*|discuss(?:ion)?|ask\s+(?:a\s+)?doubt|(?:view\s+)?comments?|previous\s+question|next\s+question)$/i;
    var spoilerActionRe = /^(?:(?:show|view|see|reveal|check|open|verify|hide|watch|get|read|toggle)\s+(?:the\s+|my\s+)?(?:answer|ans\.?|solution|explanation|hint|video(?:\s+solution)?|answer\s+key|key|result|doubt|discussion|notes?)(?:\s*(?:&|and)\s*(?:solution|explanation|hint))?|check(?:\s+my)?(?:\s+answer)?|submit(?:\s+answer)?|verify|hint|solution|explanation|answer|bookmark|saved?|report(?:\s+(?:error|issue|bug|question))?|share|discuss(?:ion)?|ask\s+(?:a\s+)?doubt|like|dislike|upvote|downvote|copy(?:\s+link)?|add\s+to\s+.*|save\s+question|(?:view\s+)?comments?|clear(?:\s+response)?|reset|try\s+again|re-?attempt|practice|start\s+test)$/i;
    var spoilerAriaRe = /(?:check|show|view|reveal|verify|answer|solution|explanation|bookmark|report|share|doubt|comment|hint|video|like|dislike|copy|reset|clear|submit)/i;
    var inlinePromptRe = /^(?:enter\s+(?:your\s+)?(?:answer|value|number)|type\s+(?:your\s+)?answer|your\s+response|numerical\s+input)\s*:?$/i;
    var statsChipRe = /^(?:accuracy|difficulty|avg\.?\s*time|attempted\s+by|you\s+scored|your\s+status|status\s*:|\d+%\s*(?:got\s+it\s+right|correct|accuracy|students|users))/i;
    var nonHeadAnsRe = /^(?:(?:correct|official)\s+)?(?:answer|ans\.?|key)\s*(?:is|:|=|-|\u2212)?\s*(?:\(\s*[A-Da-d1-4]\s*\)|[A-Da-d](?![a-zA-Z0-9])|[+\-]?\d)/i;
    var structuralSkip = { SCRIPT: 1, STYLE: 1, LINK: 1, NOSCRIPT: 1, TEMPLATE: 1, META: 1 };
    var textSkip = { SCRIPT: 1, STYLE: 1, LINK: 1, NOSCRIPT: 1, TEMPLATE: 1, META: 1, SVG: 1 };
    var MEDIA_SEL = 'img, table, .katex, math, canvas, button, input, textarea, [role="radio"], [role="checkbox"], h2, h3';
    var VIS_MEDIA_SEL = 'img, table, .katex, math, canvas';
    var OPT_SEL = 'button, label, li, [role="radio"], [role="checkbox"], [data-option], [data-correct], [data-is-correct]';
    var CRUMB_SEL = '[aria-label*="breadcrumb"], [aria-label*="Breadcrumb"], .breadcrumb, .breadcrumbs';

    function rawCleanText(n) {
      if (!n) return '';
      if (n.nodeType === 3) return String(n.data !== undefined ? n.data : (n.textContent || ''));
      if (n.nodeType !== 1 || textSkip[n.tagName]) return '';
      var kids = n.childNodes, out = '';
      for (var i = 0; kids && i < kids.length; i++) out += rawCleanText(kids[i]);
      return out;
    }

    function normText(el) {
      if (!el) return '';
      var raw = (el.querySelector && el.querySelector('script, style, noscript, template, svg'))
        ? rawCleanText(el)
        : (el.textContent !== undefined && el.textContent !== null ? el.textContent : '');
      return String(raw).replace(/\s+/g, ' ').trim();
    }

    function isHidden(el) {
      for (var cur = el; cur && cur !== root; cur = cur.parentElement) {
        if ((cur.getAttribute && cur.getAttribute('data-np-hide') === '1') || (cur.classList && cur.classList.contains('nitepad-mock-hidden'))) return true;
      }
      return false;
    }

    function isSelfDisplayNone(el) {
      if (!el || el.nodeType !== 1) return false;
      if (el.getAttribute && el.getAttribute('hidden') !== null) return true;
      if (el.style && el.style.display === 'none') return true;
      if (gcs) {
        try { var cs = gcs(el); if (cs && cs.display === 'none') return true; } catch (e) {}
      } else if (el.classList && el.classList.contains('hidden')) {
        if (!/(?:^|\s)(?:sm|md|lg|xl|2xl):(?:block|flex|inline|grid|table)/.test(el.className || '')) return true;
      }
      return false;
    }

    function isCssDisplayNone(el) {
      for (var cur = el; cur && cur !== document.body && cur !== root; cur = cur.parentElement) {
        if (isSelfDisplayNone(cur)) return true;
      }
      return false;
    }

    function hideNode(el) {
      if (!el || el === document.body || el === root || structuralSkip[el.tagName]) return;
      if (el.classList) el.classList.add('nitepad-mock-hidden');
      if (el.setAttribute) el.setAttribute('data-np-hide', '1');
    }

    function clearMarks() {
      var prevSp = document.querySelectorAll('[data-np-spoiler="1"]');
      for (var si = 0; si < prevSp.length; si++) {
        if (prevSp[si].getAttribute && prevSp[si].getAttribute('aria-hidden') === 'true' && prevSp[si].removeAttribute) prevSp[si].removeAttribute('aria-hidden');
      }
      var cls = ['nitepad-mock-hidden', 'nitepad-exam-spoiler', 'nitepad-exam-solution', 'nitepad-exam-stale', 'nitepad-exam-nolick', 'nitepad-mock-card'];
      for (var ci = 0; ci < cls.length; ci++) {
        var ns = document.querySelectorAll('.' + cls[ci]);
        for (var ni = 0; ni < ns.length; ni++) ns[ni].classList.remove(cls[ci]);
      }
      var uiNodes = document.querySelectorAll('[data-np-ui="1"]');
      for (var ui = 0; ui < uiNodes.length; ui++) {
        var un = uiNodes[ui];
        var up = un.parentElement || un.parentNode;
        if (up && up.removeChild) up.removeChild(un);
        else if (un.remove) un.remove();
      }
      var attrs = ['data-np-hide', 'data-np-spoiler', 'data-np-stale', 'data-np-opt', 'data-np-rev-opt', 'data-np-rev', 'data-np-rev-hide', 'data-np-selected', 'data-np-pressed', 'data-np-pulse', 'data-np-elim', 'data-np-badge'];
      window.__npOptNodes = null;
      window.__npElimNodes = null;
      for (var ai = 0; ai < attrs.length; ai++) {
        var an = document.querySelectorAll('[' + attrs[ai] + ']');
        for (var aj = 0; aj < an.length; aj++) {
          if (an[aj].__npPulseTimer) { clearTimeout(an[aj].__npPulseTimer); an[aj].__npPulseTimer = 0; }
          an[aj].removeAttribute(attrs[ai]);
        }
      }
    }

    function detectChallengeReason() {
      var ttl = (document.title || '').toLowerCase();
      if (ttl.indexOf('just a moment') >= 0 || ttl.indexOf('attention required') >= 0 || ttl.indexOf('checking your browser') >= 0) return 'cf_title';
      if (document.getElementById('cf-browser-verification')) return 'cf_dom';
      if (document.querySelector('iframe[src*="challenges.cloudflare.com"], .cf-turnstile')) return 'cf_turnstile';
      return '';
    }

    function isSiteChromeTag(n) {
      if (!n || !n.tagName) return false;
      var tg = n.tagName;
      if (tg === 'NAV' || tg === 'ASIDE') return true;
      if (tg === 'HEADER' || tg === 'FOOTER') {
        var role = n.getAttribute ? (n.getAttribute('role') || '').toLowerCase() : '';
        if (role === 'banner' || role === 'contentinfo') return true;
        if (n.closest && n.closest('article')) return false;
        var p = n.parentElement;
        if (p === document.body || (p && (p.id === '__next' || p.id === 'root' || p.id === 'app'))) return true;
        if (n.querySelector && n.querySelector('nav, a[href="/"]')) return true;
      }
      return false;
    }

    function isInsideIgnoredChrome(el) {
      if (!el) return false;
      if (el.closest && el.closest('nav, aside, script, style, noscript, svg, template, .katex, math, code, pre, [data-np-promo="1"]')) return true;
      for (var cur = el; cur && cur !== document.body && cur !== root; cur = cur.parentElement) {
        if (isSiteChromeTag(cur)) return true;
      }
      return false;
    }

    function isBefore(a, b) {
      return !!(a && b && a !== b && a.compareDocumentPosition && (a.compareDocumentPosition(b) & 4) !== 0);
    }

    function findLCA(a, b) {
      if (!a || !b) return document.body;
      for (var cur = a; cur && cur !== root; cur = cur.parentElement) {
        if (cur === b || (cur.contains && cur.contains(b))) return cur;
      }
      return document.body;
    }

    function directChildContaining(parent, node) {
      if (!parent || !node) return null;
      var cur = node;
      while (cur && cur.parentElement && cur.parentElement !== parent) cur = cur.parentElement;
      return (cur && cur.parentElement === parent) ? cur : null;
    }

    function childIndex(parent, child) {
      var kids = parent.children;
      for (var i = 0; i < kids.length; i++) if (kids[i] === child) return i;
      return -1;
    }

    function hideAncestorsSiblings(el) {
      for (var w = el; w && w !== document.body && w.parentElement; w = w.parentElement) {
        var p = w.parentElement, kids = p.children;
        for (var k = 0; k < kids.length; k++) if (kids[k] !== w) hideNode(kids[k]);
        if (p.style) { p.style.margin = '0'; p.style.padding = '0'; p.style.maxWidth = '100%'; }
      }
    }

    function normPath(href) {
      return href ? String(href).replace(/^https?:\/\/[^\/]+/i, '').split('#')[0].split('?')[0].replace(/\/+$/, '').toLowerCase() : '';
    }

    function slugQuestionId(pathStr) {
      if (!pathStr) return '';
      var parts = (pathStr.split('/').pop() || '').split('-');
      var tail = parts.length ? parts[parts.length - 1] : '';
      return (tail.length >= 10 && /^[a-z0-9]+$/i.test(tail)) ? tail.toLowerCase() : '';
    }

    function hasAnswerHeading(el) {
      if (!el || !el.querySelectorAll) return false;
      var hs = el.querySelectorAll('h1, h2, h3, h4, h5');
      for (var i = 0; i < hs.length; i++) {
        var ht = normText(hs[i]).toLowerCase();
        if (ht === 'answer' || ht === 'correct answer' || ht === 'explanation' || ht === 'solution') return true;
      }
      return false;
    }

    function hasStemContent(node, excludeAnchor) {
      if (!node || hasAnswerHeading(node)) return !!node;
      if (node.querySelector && node.querySelector('img, table, .katex, math, canvas, [data-option], [role="radio"], [role="checkbox"], article')) return true;
      if (node.tagName === 'P') {
        if (excludeAnchor) return !(node === excludeAnchor || (node.contains && node.contains(excludeAnchor)));
        if (normText(node).length > 36) return true;
      }
      if (node.querySelectorAll) {
        var ps = node.querySelectorAll('p');
        for (var i = 0; i < ps.length; i++) {
          if (excludeAnchor) {
            if (ps[i] !== excludeAnchor && (!ps[i].contains || !ps[i].contains(excludeAnchor))) return true;
          } else if (normText(ps[i]).length > 36) {
            return true;
          }
        }
      }
      return false;
    }

    function hasBodyBeyond(container, hdr) {
      if (!container || !hdr) return false;
      if (normText(container).length - normText(hdr).length >= 18) return true;
      var mc = container.querySelectorAll ? container.querySelectorAll(MEDIA_SEL).length : 0;
      var hc = hdr.querySelectorAll ? hdr.querySelectorAll(MEDIA_SEL).length : 0;
      return mc > hc;
    }

    function containsPromoOrHeading(el, excludeEl) {
      if (!el || (excludeEl && el.contains && el.contains(excludeEl))) return false;
      if (el.tagName === 'H1') return true;
      if (el.querySelector && el.querySelector('h1, a[href*="room.examgoal.com"], a[href*="promotion_banner"], a[href*="/test?"]')) return true;
      var t = normText(el);
      return t.length > 0 && t.length < 1800 && promoRe.test(t);
    }

    function isInsidePromoBox(el) {
      if (promoRe.test(normText(el))) return true;
      if (el.closest && el.closest('a[href*="room.examgoal.com"], a[href*="promotion_banner"], a[href*="/test?"]')) return true;
      for (var cur = el.parentElement; cur && cur !== document.body && cur.tagName !== 'MAIN' && cur.tagName !== 'ARTICLE'; cur = cur.parentElement) {
        var t = normText(cur);
        if (t.length >= 380 || hasStemContent(cur, null)) break;
        if (cur.querySelector && cur.querySelector('h1, [data-option], [role="radio"], [role="checkbox"], table, .katex')) break;
        var kl = cur.children ? cur.children.length : 0;
        if (kl <= 5 && cur.querySelector && cur.querySelector('a[href*="room.examgoal.com"], a[href*="promotion_banner"]')) return true;
        if (kl <= 4 && promoRe.test(t)) return true;
      }
      return false;
    }

    function markerNodes(mk) {
      if (!mk) return [];
      var arr = [];
      if (mk.headerEl) arr.push(mk.headerEl);
      if (mk.metaEl) arr.push(mk.metaEl);
      if (mk.badgeEl) arr.push(mk.badgeEl);
      for (var i = 0; mk.extraEls && i < mk.extraEls.length; i++) arr.push(mk.extraEls[i]);
      return arr;
    }

    function containsAnyAnchor(box, mk) {
      if (!box || !box.contains || !mk) return false;
      var ns = markerNodes(mk);
      for (var i = 0; i < ns.length; i++) if (box.contains(ns[i])) return true;
      return false;
    }

    function isInsideMarker(node, mk) {
      if (!node || !mk) return false;
      var ns = markerNodes(mk);
      for (var i = 0; i < ns.length; i++) if (node === ns[i] || (ns[i].contains && ns[i].contains(node))) return true;
      return false;
    }

    function markerHeaderTextLen(mk) {
      if (!mk) return 0;
      var best = mk.headerEl ? normText(mk.headerEl).length : 0;
      if (mk.metaEl && mk.badgeEl && (!mk.headerEl.contains || !mk.headerEl.contains(mk.badgeEl) || !mk.headerEl.contains(mk.metaEl))) {
        var sum = normText(mk.metaEl).length + normText(mk.badgeEl).length;
        if (sum > best) best = sum;
      }
      return best;
    }

    function sliceHasBody(lcaRoot, q1Idx, bIdx, mk) {
      if (!lcaRoot || !lcaRoot.children || q1Idx < 0 || bIdx <= q1Idx) return false;
      var kids = lcaRoot.children, total = 0, mc = 0;
      for (var i = q1Idx; i < bIdx && i < kids.length; i++) {
        var kn = kids[i];
        if (structuralSkip[kn.tagName] || isSiteChromeTag(kn)) continue;
        total += normText(kn).length;
        if (kn.querySelectorAll) mc += kn.querySelectorAll(MEDIA_SEL).length;
      }
      if (total - markerHeaderTextLen(mk) >= 18) return true;
      var hm = mk && mk.headerEl && mk.headerEl.querySelectorAll ? mk.headerEl.querySelectorAll(MEDIA_SEL).length : 0;
      return mc > hm;
    }

    function countVisibleContent(scope, skipSpoilers) {
      var len = 0, hasMedia = false;
      function walk(n) {
        if (!n) return;
        if (n.nodeType === 3) {
          len += String(n.data !== undefined ? n.data : (n.textContent || '')).replace(/\s+/g, ' ').trim().length;
          return;
        }
        if (n.nodeType !== 1 || textSkip[n.tagName] || isHidden(n) || isSelfDisplayNone(n)) return;
        if (skipSpoilers && ((n.classList && n.classList.contains('nitepad-exam-spoiler')) || (n.getAttribute && n.getAttribute('data-np-spoiler') === '1'))) return;
        if (n.tagName === 'IMG' || n.tagName === 'TABLE' || n.tagName === 'MATH' || n.tagName === 'CANVAS' || (n.classList && n.classList.contains('katex'))) hasMedia = true;
        for (var i = 0; n.childNodes && i < n.childNodes.length; i++) walk(n.childNodes[i]);
      }
      walk(scope);
      return { len: len, hasMedia: hasMedia };
    }

    function extractOptLetter(el, strict) {
      if (!el) return null;
      if (el.getAttribute) {
        var attr = (el.getAttribute('data-option') || el.getAttribute('value') || '').trim().toUpperCase();
        if (/^[A-D]$/.test(attr)) return attr;
      }
      var ot = normText(el);
      if (ot.length > 900) return null;
      var kids = el.children;
      if (kids && kids.length >= 1) {
        var fk = kids[0];
        if (!strict || kids.length >= 2 || fk.tagName !== 'P') {
          var fm = normText(fk).match(/^\(?([A-D])\)?[\.\):]?$/);
          if (fm) return fm[1];
          if (strict && el.tagName !== 'P' && el.tagName !== 'TR' && el.tagName !== 'TABLE') {
            var leaf = fk;
            for (var dep = 0; dep < 3 && leaf && leaf.children && leaf.children.length >= 1; dep++) {
              leaf = leaf.children[0];
              if (leaf.tagName !== 'P') {
                var lfm = normText(leaf).match(/^\(?([A-D])\)?[\.\):]?$/);
                if (lfm) return lfm[1];
              }
            }
          }
        }
      }
      if (ot.length < 1) return null;
      if (/^\(?([A-D])\)?$/.test(ot)) return ot.replace(/[^A-D]/g, '');
      if (strict) {
        if (el.tagName === 'TR' || el.tagName === 'TABLE' || el.tagName === 'THEAD' || el.tagName === 'TBODY') return null;
        var sm = ot.match(/^(?:\(?([A-D])\)?[\.\):]|\(([A-D])\))\s+\S/);
        return sm ? (sm[1] || sm[2]) : null;
      }
      var lead = ot.match(/^\(?([A-D])\)?(?:\s|\)|\.|:)/);
      return lead ? lead[1] : null;
    }

    function countDistinctOptionLetters(scope) {
      if (!scope || !scope.querySelectorAll) return { distinct: 0, aNodes: [] };
      var nodes = scope.querySelectorAll(OPT_SEL), seen = {}, distinct = 0, aNodes = [];
      for (var i = 0; i < nodes.length; i++) {
        var on = nodes[i];
        if (isHidden(on)) continue;
        var letter = extractOptLetter(on, false);
        if (letter) {
          if (!seen[letter]) { seen[letter] = 1; distinct++; }
          if (letter === 'A') {
            var nested = false;
            for (var ai = 0; ai < aNodes.length; ai++) {
              if ((aNodes[ai].contains && aNodes[ai].contains(on)) || (on.contains && on.contains(aNodes[ai]))) { nested = true; break; }
            }
            if (!nested) aNodes.push(on);
          }
        }
      }
      return { distinct: distinct, aNodes: aNodes };
    }

    function emit(obj) {
      obj.seq = cfg.seq;
      if (obj.reason === undefined) obj.reason = '';
      if (obj.qCount === undefined) obj.qCount = obj.visibleMarkers || 0;
      if (obj.visLen === undefined) obj.visLen = -1;
      if (obj.tier === undefined) obj.tier = 0;
      if (obj.boundOptions === undefined) obj.boundOptions = [];
      var json = JSON.stringify(obj);
      window.__npMockLastPayload = json;
      var expStr = obj.explanation || '';
      var sig = [
        obj.isolated ? '1' : '0', obj.challenge ? '1' : '0', obj.pending ? '1' : '0',
        obj.badge || '', obj.answer || '', expStr.length + ':' + expStr.slice(0, 40) + ':' + expStr.slice(-40),
        (obj.options || []).join(','), (obj.boundOptions || []).join(','), obj.hasRevOpts ? '1' : '0',
        obj.visibleMarkers || 0,
        obj.reason || '', cfg.reveal ? '1' : '0', cfg.hideMeta ? '1' : '0', cfg.allowSelect ? '1' : '0', cfg.seq
      ].join('|');
      // Only suppress redundant bridge emissions once isolation succeeded; failed/pending passes always emit.
      if (obj.isolated && sig === cfg.lastSig) return json;
      cfg.lastSig = obj.isolated ? sig : '';
      try {
        if (window.NitepadMock && window.NitepadMock.onQuestionReady) window.NitepadMock.onQuestionReady(json);
      } catch (be) {}
      return json;
    }

    function emitFail(reason, pending, challenge, visMarkers, qCount, visLen, tier) {
      root.classList.add('nitepad-exam-pending');
      return emit({
        isolated: false, challenge: !!challenge, pending: !!pending, reason: reason || '',
        badge: '', answer: '', explanation: '', options: [], boundOptions: [],
        visibleMarkers: visMarkers || 0, qCount: qCount || 0, visLen: visLen || 0, tier: tier || 0
      });
    }

    function scheduleSpoilerScrub() {
      if (cfg.reveal || !cfg.lockInput || cfg.scrubbed) return;
      if (cfg.scrubTimer) clearTimeout(cfg.scrubTimer);
      cfg.scrubTimer = setTimeout(function() {
        var c = window.__npMockCfg;
        if (!c || c.reveal || !c.lockInput || c.scrubbed) return;
        window.__npMockApplying = true;
        try {
          c.scrubbed = true;
          var sp = document.querySelectorAll('[data-np-spoiler="1"]');
          for (var i = 0; i < sp.length; i++) {
            var node = sp[i];
            if (node.classList && node.classList.contains('nitepad-mock-card')) continue;
            if (node.querySelector && node.querySelector('[data-np-opt]')) continue;
            if (node.setAttribute) node.setAttribute('aria-hidden', 'true');
            var kids = node.querySelectorAll ? node.querySelectorAll('*') : [];
            if (kids.length === 0) node.textContent = '';
            else for (var j = 0; j < kids.length; j++) if (!kids[j].children || kids[j].children.length === 0) kids[j].textContent = '';
          }
        } finally {
          window.__npMockApplying = false;
        }
      }, 800);
    }
""".trimIndent()

internal val EXAM_MODE_JS_PART2 = """
    function apply() {
      if (window.__npMockApplying) return window.__npMockLastPayload || null;
      window.__npMockApplying = true;
      try {
        var c = window.__npMockCfg || cfg;
        root.classList.remove(c.reveal ? 'nitepad-exam-locked' : 'nitepad-exam-revealed');
        root.classList.add(c.reveal ? 'nitepad-exam-revealed' : 'nitepad-exam-locked');

        var cfReason = detectChallengeReason();
        if (cfReason) return emitFail(cfReason, false, true, 0, 0, 0, 0);
        if (document.readyState === 'loading') return emitFail('dom_loading', true, false, 0, 0, 0, 0);
        clearMarks();
        var body = document.body;
        if (!body) return emitFail('no_body', true, false, 0, 0, 0, 0);

        var curPath = normPath((window.location && window.location.pathname) || '');
        var curQid = slugQuestionId(curPath);
        function isOtherQHref(href) {
          var qp = normPath(href);
          if (!qp || qp.indexOf('/past-years/jee/question/') < 0 || qp === curPath) return false;
          var qid = slugQuestionId(qp);
          return !(curQid && qid && curQid === qid);
        }

        // 1. Collect raw question-start anchors (allowing <header> inside cards and linked shift/badge labels).
        var badgeEls = [], metaEls = [];
        var allEls = body.querySelectorAll('div, span, p, h1, h2, h3, h4, h5, li, section, article, button, a, header, time, small, strong, label, b');
        for (var i = 0; i < allEls.length; i++) {
          var el = allEls[i];
          if ((el.children && el.children.length > 14) || isInsideIgnoredChrome(el) || isCssDisplayNone(el)) continue;
          var txt = normText(el);
          if (txt.length < 6 || txt.length > 160) continue;
          if (txt.length <= 130 && strictBadgeRe.test(txt) && !badgeExcludeTailRe.test(txt) && !isInsidePromoBox(el)) badgeEls.push(el);
          if (txt.length >= 10 && el.tagName !== 'H1' && metaAnchorRe.test(txt) && !metaExcludeRe.test(txt) && !isInsidePromoBox(el)) metaEls.push(el);
        }

        function keepDeepest(list) {
          var out = [];
          for (var a = 0; a < list.length; a++) {
            var hasDesc = false;
            for (var b = 0; b < list.length; b++) if (a !== b && list[a].contains && list[a].contains(list[b])) { hasDesc = true; break; }
            if (!hasDesc) out.push(list[a]);
          }
          return out;
        }

        var deepBadges = keepDeepest(badgeEls), deepMetas = keepDeepest(metaEls), rawAnchors = [];
        function pushAnchor(type, el, text) {
          var lnk = el.closest ? el.closest('a') : null;
          rawAnchors.push({
            type: type, el: el, text: text, hasMark: hasMarkRe.test(text),
            otherLink: !!(lnk && isOtherQHref(lnk.getAttribute('href'))),
            crumb: !!(el.closest && el.closest(CRUMB_SEL))
          });
        }
        for (var bi = 0; bi < deepBadges.length; bi++) {
          var bel = deepBadges[bi], btxt = normText(bel), bp = bel.parentElement;
          if (!hasMarkRe.test(btxt) && bp && bp !== body && !isSiteChromeTag(bp)) {
            var ptxt = normText(bp);
            if (ptxt.length <= 130 && strictBadgeRe.test(ptxt) && hasMarkRe.test(ptxt)) { btxt = ptxt; bel = bp; }
          }
          pushAnchor('badge', bel, btxt);
        }
        for (var mi = 0; mi < deepMetas.length; mi++) pushAnchor('meta', deepMetas[mi], normText(deepMetas[mi]));
        rawAnchors.sort(function(x, y) { return x.el === y.el ? (x.type === 'meta' ? -1 : 1) : (isBefore(x.el, y.el) ? -1 : 1); });

        function branchHasOwn(branch, anchorEl, list) {
          if (!branch || branch === anchorEl || !branch.contains) return false;
          for (var j = 0; j < list.length; j++) {
            var w = list[j];
            if (w !== anchorEl && (!anchorEl.contains || !anchorEl.contains(w)) && branch.contains(w)) return true;
          }
          return false;
        }

        // 2. Coalesce adjacent (meta, badge) pairs and responsive duplicate headers without crossing into a separate card.
        function isAdjacentHeaderPair(nodeA, typeA, nodeB, typeB, sameType, wide) {
          if (!nodeA || !nodeB) return { ok: false, tightLca: null };
          if (nodeA === nodeB || (nodeA.contains && nodeA.contains(nodeB)) || (nodeB.contains && nodeB.contains(nodeA))) {
            return { ok: true, tightLca: (nodeA.contains && nodeA.contains(nodeB)) ? nodeA : nodeB };
          }
          var lca = findLCA(nodeA, nodeB);
          if (!lca || lca === root) return { ok: false, tightLca: null };
          var b1 = directChildContaining(lca, nodeA), b2 = directChildContaining(lca, nodeB);
          if (!b1 || !b2 || b1 === b2) return { ok: false, tightLca: null };
          var i1 = childIndex(lca, b1), i2 = childIndex(lca, b2);
          if (i1 < 0 || i2 < 0) return { ok: false, tightLca: null };
          var lo = i1 < i2 ? i1 : i2, hi = i1 < i2 ? i2 : i1;
          var maxGap = sameType ? 2 : (wide ? 8 : 5);
          var maxExtra = sameType ? 18 : (wide ? 90 : 45);
          var maxMid = sameType ? 12 : (wide ? 160 : 100);
          if (hi - lo > maxGap) return { ok: false, tightLca: null };
          if (normText(b1).length - normText(nodeA).length > maxExtra || normText(b2).length - normText(nodeB).length > maxExtra) return { ok: false, tightLca: null };
          if (hasStemContent(b1, nodeA) || hasStemContent(b2, nodeB)) return { ok: false, tightLca: null };
          if (!sameType) {
            if (branchHasOwn(b2, nodeB, typeA === 'badge' ? deepBadges : deepMetas)) return { ok: false, tightLca: null };
            if (branchHasOwn(b1, nodeA, typeB === 'badge' ? deepBadges : deepMetas)) return { ok: false, tightLca: null };
          }
          var kids = lca.children, midSum = 0;
          for (var mid = lo + 1; mid < hi; mid++) {
            var mn = kids[mid];
            if (hasStemContent(mn, null) || (sameType && mn.tagName === 'P')) return { ok: false, tightLca: null };
            midSum += normText(mn).length;
            if (midSum > maxMid) return { ok: false, tightLca: null };
          }
          var lcaExtra = normText(lca).length - normText(b1).length - normText(b2).length;
          var lcaHasOtherP = false;
          if (lca.querySelectorAll) {
            var lps = lca.querySelectorAll('p');
            for (var lpi = 0; lpi < lps.length; lpi++) {
              var lp = lps[lpi];
              var inA = lp === nodeA || (lp.contains && lp.contains(nodeA)) || (nodeA.contains && nodeA.contains(lp));
              var inB = lp === nodeB || (lp.contains && lp.contains(nodeB)) || (nodeB.contains && nodeB.contains(lp));
              if (!inA && !inB && normText(lp).length >= 5) { lcaHasOtherP = true; break; }
            }
          }
          var isTight = lca !== body && lca.tagName !== 'MAIN' && lca.tagName !== 'ARTICLE' &&
            !lcaHasOtherP && !hasStemContent(lca, null) && lcaExtra <= 32 && !(lca.querySelector && lca.querySelector('h1'));
          return { ok: true, tightLca: isTight ? lca : null };
        }

        var markers = [];
        for (var ri = 0; ri < rawAnchors.length; ri++) {
          var ra = rawAnchors[ri], last = markers.length ? markers[markers.length - 1] : null, merged = false;
          if (last) {
            var diffType = (ra.type === 'badge' && !last.badgeEl) || (ra.type === 'meta' && !last.metaEl);
            var nestedSame = (last.headerEl.contains && last.headerEl.contains(ra.el)) || (ra.el.contains && ra.el.contains(last.headerEl));
            var sameTypeDup = !diffType && !nestedSame && ra.otherLink === last.otherLink;
            if (diffType || nestedSame || sameTypeDup) {
              var lastType = last.metaEl && !last.badgeEl ? 'meta' : 'badge';
              var adj = isAdjacentHeaderPair(last.headerEl, lastType, ra.el, ra.type, sameTypeDup, false);
              if (adj.ok) {
                if (adj.tightLca) last.headerEl = adj.tightLca;
                if (ra.type === 'badge' && (!last.badgeEl || (ra.hasMark && !last.hasMark))) {
                  last.badgeEl = ra.el; last.badgeText = ra.text; last.hasMark = last.hasMark || ra.hasMark;
                } else if (ra.type === 'meta' && !last.metaEl) {
                  last.metaEl = ra.el; last.metaText = ra.text;
                } else {
                  last.extraEls.push(ra.el);
                }
                last.paired = !!(last.badgeEl && last.metaEl);
                last.otherLink = last.otherLink && ra.otherLink;
                last.crumb = last.crumb && ra.crumb;
                merged = true;
              }
            }
          }
          if (!merged) {
            var inlineBadge = '', inlinePaired = false, inlineMark = ra.hasMark;
            if (ra.type === 'meta') {
              var ibm = ra.text.match(inlineBadgeRe);
              if (ibm && ibm[1] && !badgeExcludeTailRe.test(ibm[1])) {
                inlineBadge = ibm[1].replace(/\s+/g, ' ').trim();
                inlinePaired = true;
                inlineMark = inlineMark || hasMarkRe.test(inlineBadge);
              }
            }
            markers.push({
              headerEl: ra.el, badgeEl: ra.type === 'badge' ? ra.el : null, metaEl: ra.type === 'meta' ? ra.el : null,
              badgeText: ra.type === 'badge' ? ra.text : inlineBadge, metaText: ra.type === 'meta' ? ra.text : '',
              hasMark: inlineMark, paired: inlinePaired, otherLink: ra.otherLink, crumb: ra.crumb, extraEls: []
            });
          }
        }

        // 3. Pick M0 (prefer earliest non-crumb, non-other-question paired marker or strong marker with its own body).
        function hasBodyBetween(mkA, mkB) {
          var lca = findLCA(mkA.headerEl, mkB.headerEl);
          var b1 = directChildContaining(lca, mkA.headerEl), b2 = directChildContaining(lca, mkB.headerEl);
          if (!b1 || !b2 || b1 === b2) return false;
          var i1 = childIndex(lca, b1), i2 = childIndex(lca, b2);
          return i1 >= 0 && i2 > i1 && sliceHasBody(lca, i1, i2, mkA);
        }
        function pickM0(allowWeak) {
          for (var pass = 0; pass < 4; pass++) {
            for (var pi = 0; pi < markers.length; pi++) {
              var mk = markers[pi];
              if (!allowWeak && (mk.otherLink || mk.crumb)) continue;
              if (pass === 0 && (mk.paired || ((mk.metaEl || mk.hasMark) && (pi + 1 === markers.length || hasBodyBetween(mk, markers[pi + 1]))))) return pi;
              if (pass === 1 && mk.hasMark) return pi;
              if (pass === 2 && mk.metaEl) return pi;
              if (pass === 3) return pi;
            }
          }
          return -1;
        }
        var m0Idx = pickM0(false);
        if (m0Idx < 0) m0Idx = pickM0(true);

        var card = null, q1Branch = null, m0 = null, subsequentMarkers = [], stops = [], earlyInlineHide = [];
        var tier = 0, isoReason = '', totalMarkers = markers.length;

        if (m0Idx >= 0) {
          m0 = markers[m0Idx];
          // Absorb a directly following complementary marker (e.g. meta and badge split by a wide toolbar) into M0.
          if (!m0.paired && m0Idx + 1 < markers.length) {
            var nmk = markers[m0Idx + 1];
            var isComp = (!m0.badgeEl && !!nmk.badgeEl) || (!m0.metaEl && !!nmk.metaEl);
            if (isComp && !nmk.otherLink) {
              var tA = m0.metaEl ? 'meta' : 'badge', tB = nmk.metaEl ? 'meta' : 'badge';
              var wAdj = isAdjacentHeaderPair(m0.headerEl, tA, nmk.headerEl, tB, false, true);
              if (wAdj.ok) {
                if (!m0.badgeEl && nmk.badgeEl) { m0.badgeEl = nmk.badgeEl; m0.badgeText = nmk.badgeText; m0.hasMark = m0.hasMark || nmk.hasMark; }
                if (!m0.metaEl && nmk.metaEl) { m0.metaEl = nmk.metaEl; m0.metaText = nmk.metaText; }
                m0.extraEls.push(nmk.headerEl);
                m0.paired = !!(m0.badgeEl && m0.metaEl);
                markers.splice(m0Idx + 1, 1);
              }
            }
          }

          for (var sm = m0Idx + 1; sm < markers.length; sm++) {
            var cand = markers[sm];
            if (!isInsideMarker(cand.headerEl, m0) && !containsAnyAnchor(cand.headerEl, m0) && isBefore(m0.headerEl, cand.headerEl)) {
              subsequentMarkers.push(cand);
            }
          }

          // 4. Collect trailing stop markers strictly after M0.
          function addStop(node, hard) {
            if (!node || node === body || node === root || isSiteChromeTag(node) || isInsideIgnoredChrome(node)) return;
            if (isInsideMarker(node, m0) || containsAnyAnchor(node, m0)) return;
            if (m0.metaEl && m0.badgeEl) {
              var fa = isBefore(m0.metaEl, m0.badgeEl) ? m0.metaEl : m0.badgeEl;
              var sa = fa === m0.metaEl ? m0.badgeEl : m0.metaEl;
              if (isBefore(fa, node) && isBefore(node, sa)) { if (!hard) earlyInlineHide.push(node); return; }
            }
            if (isBefore(m0.headerEl, node)) stops.push({ node: node, hard: !!hard });
          }
          for (var si = 0; si < subsequentMarkers.length; si++) addStop(subsequentMarkers[si].headerEl, true);
          var tLinks = body.querySelectorAll('a[href*="/test?"]');
          for (var tl = 0; tl < tLinks.length; tl++) addStop(tLinks[tl], false);
          var qLinks = body.querySelectorAll('a[href*="/past-years/jee/question/"]');
          for (var ql = 0; ql < qLinks.length; ql++) if (isOtherQHref(qLinks[ql].getAttribute('href'))) addStop(qLinks[ql], false);

          var ansC = 0, expC = 0;
          var allH = body.querySelectorAll('h1, h2, h3, h4, h5, div, span, p');
          for (var hi = 0; hi < allH.length; hi++) {
            var hn = allH[hi];
            if (!isBefore(m0.headerEl, hn) || (hn.children && hn.children.length > 3) || isInsideIgnoredChrome(hn)) continue;
            var htxt = normText(hn);
            if (htxt.length < 4 || htxt.length > 200) continue;
            var hlow = htxt.toLowerCase();
            if (/^H[1-5]$/.test(hn.tagName)) {
              if ((hlow === 'answer' || hlow === 'correct answer') && ++ansC >= 2) addStop(hn, true);
              else if ((hlow === 'explanation' || hlow === 'solution') && ++expC >= 2) addStop(hn, true);
            }
            if (stopHeadingRe.test(htxt)) addStop(hn, false);
          }

          stops.sort(function(x, y) { return x.node === y.node ? (x.hard === y.hard ? 0 : (x.hard ? -1 : 1)) : (isBefore(x.node, y.node) ? -1 : 1); });

          var boundary = null;
          for (var st = 0; st < stops.length; st++) {
            var cs = stops[st], cLca = findLCA(m0.headerEl, cs.node);
            var cQ1 = directChildContaining(cLca, m0.headerEl), cB = directChildContaining(cLca, cs.node);
            var qi = (cQ1 && cB && cQ1 !== cB) ? childIndex(cLca, cQ1) : -1;
            var bi2 = (cQ1 && cB && cQ1 !== cB) ? childIndex(cLca, cB) : -1;
            var hb = (qi >= 0 && bi2 > qi) ? sliceHasBody(cLca, qi, bi2, m0) : false;
            if (!cs.hard && !hb) { earlyInlineHide.push(cs.node); continue; }
            if (hb || cs.hard) { boundary = cs.node; break; }
          }

          // 5a. Tier 1: Exact LCA slice [q1Branch, boundaryBranch).
          if (boundary) {
            var lcaRoot = findLCA(m0.headerEl, boundary);
            var t1Q1 = directChildContaining(lcaRoot, m0.headerEl), t1B = directChildContaining(lcaRoot, boundary);
            if (t1Q1 && t1B && t1Q1 !== t1B) {
              var q1Idx = childIndex(lcaRoot, t1Q1), bIdx = childIndex(lcaRoot, t1B);
              if (q1Idx >= 0 && bIdx > q1Idx && sliceHasBody(lcaRoot, q1Idx, bIdx, m0)) {
                for (var lk = 0; lk < lcaRoot.children.length; lk++) if (lk < q1Idx || lk >= bIdx) hideNode(lcaRoot.children[lk]);
                if (lcaRoot !== body) hideAncestorsSiblings(lcaRoot);
                card = (bIdx === q1Idx + 1) ? t1Q1 : lcaRoot;
                q1Branch = t1Q1; tier = 1; isoReason = 'lca_slice';
              }
            }
          }

          // 5b. Tier 2: Single-question wrapper (prefer container without any other marker; trim any Q2+ in place).
          if (!card) {
            var cleanBest = null, noOtherBest = null, bodyBest = null;
            for (var cur = m0.headerEl; cur && cur !== body; cur = cur.parentElement) {
              if (normText(cur).length > 80000 || !hasBodyBeyond(cur, m0.headerEl)) {
                var anchorLen = (m0.metaEl ? normText(m0.metaEl).length : 0) + (m0.badgeEl && m0.badgeEl !== m0.metaEl ? normText(m0.badgeEl).length : 0);
                var hasVisMedia = !!(cur.querySelector && cur.querySelector(VIS_MEDIA_SEL));
                if (normText(cur).length > 80000 || (normText(cur).length - anchorLen < 12 && !hasVisMedia)) continue;
              }
              var hasOther = false;
              for (var s2 = 0; s2 < markers.length; s2++) {
                if (markers[s2] === m0) continue;
                var omEl = markers[s2].headerEl;
                if (!isInsideMarker(omEl, m0) && cur.contains && cur.contains(omEl)) { hasOther = true; break; }
              }
              if (!hasOther && !containsPromoOrHeading(cur, null)) cleanBest = cur;
              if (!hasOther) noOtherBest = cur;
              if (!bodyBest) bodyBest = cur;
            }
            card = cleanBest || noOtherBest || bodyBest || null;
            if (card && card !== body) {
              hideAncestorsSiblings(card);
              q1Branch = card; tier = 2;
              isoReason = cleanBest ? 'wrapper_clean' : (noOtherBest ? 'wrapper_nosub' : 'wrapper_trim');
            }
          }
        } else {
          // 5c. Tier 3: Anchorless <article> / <main> fallback when wording changed; never reveals document.body or skeletons.
          function qualifies(box) {
            if (!box || box === body || isSiteChromeTag(box)) return false;
            var tlen = normText(box).length, hm = !!(box.querySelector && box.querySelector(VIS_MEDIA_SEL));
            if (tlen < 40 && !hm) return false;
            if (countDistinctOptionLetters(box).distinct >= 2 || hasAnswerHeading(box)) return true;
            if (box.querySelector && box.querySelector('input, textarea')) return true;
            var bs = box.querySelectorAll ? box.querySelectorAll('button, [role="button"], summary') : [];
            for (var j = 0; j < bs.length; j++) if (expandBtnRe.test(normText(bs[j]))) return true;
            return false;
          }
          var arts = body.querySelectorAll('article');
          for (var a3 = 0; a3 < arts.length; a3++) if (!isInsideIgnoredChrome(arts[a3]) && qualifies(arts[a3])) { card = arts[a3]; isoReason = 'anchorless_article'; tier = 3; break; }
          if (!card) {
            var mains = body.querySelectorAll('main');
            for (var m3 = 0; m3 < mains.length; m3++) if (qualifies(mains[m3])) { card = mains[m3]; isoReason = 'anchorless_main'; tier = 3; break; }
          }
          if (card && card !== body) {
            hideAncestorsSiblings(card);
            var ac3 = 0, ec3 = 0, hs3 = card.querySelectorAll('h1, h2, h3, h4, h5, div, span, p');
            for (var h3 = 0; h3 < hs3.length; h3++) {
              var n3 = hs3[h3];
              if ((n3.children && n3.children.length > 3) || isInsideIgnoredChrome(n3)) continue;
              var ht3 = normText(n3), hl3 = ht3.toLowerCase();
              if (/^H[1-5]$/.test(n3.tagName)) {
                if ((hl3 === 'answer' || hl3 === 'correct answer') && ++ac3 >= 2) stops.push({ node: n3, hard: true });
                else if ((hl3 === 'explanation' || hl3 === 'solution') && ++ec3 >= 2) stops.push({ node: n3, hard: true });
              }
              if (stopHeadingRe.test(ht3)) stops.push({ node: n3, hard: false });
            }
            var tl3 = card.querySelectorAll('a[href*="/test?"]');
            for (var t3 = 0; t3 < tl3.length; t3++) stops.push({ node: tl3[t3], hard: false });
            var ql3 = card.querySelectorAll('a[href*="/past-years/jee/question/"]');
            for (var q3 = 0; q3 < ql3.length; q3++) if (isOtherQHref(ql3[q3].getAttribute('href'))) stops.push({ node: ql3[q3], hard: false });
            var oc3 = countDistinctOptionLetters(card);
            if (oc3.aNodes.length >= 2) stops.push({ node: oc3.aNodes[1], hard: true });
          }
        }

        if (!card || (card === body && tier !== 1)) {
          return emitFail(m0Idx < 0 ? 'no_anchors' : 'no_card', true, false, 0, totalMarkers, 0, tier);
        }
        if (card.classList) card.classList.add('nitepad-mock-card');

        // 6. Trim leading promos, chapter H1, site chrome, standalone "1" pill, and header-inline soft stops.
        if (m0 && q1Branch) {
          for (var lw = m0.headerEl; lw && lw !== q1Branch.parentElement && lw !== body; lw = lw.parentElement) {
            for (var sp = lw.previousElementSibling; sp; ) {
              var pn = sp.previousElementSibling, spt = normText(sp);
              if (isSiteChromeTag(sp) || containsPromoOrHeading(sp, m0.headerEl) ||
                (/^Q?\.?\s*1$/i.test(spt) && spt.length <= 4 && (!sp.closest || !sp.closest('.katex, math, table, button, li, p')))) hideNode(sp);
              sp = pn;
            }
          }
        }
        var firstA = m0 ? (m0.metaEl || m0.badgeEl) : null;
        if (m0 && firstA && m0.headerEl) {
          var hks = m0.headerEl.querySelectorAll('div, span, p');
          for (var hk = 0; hk < hks.length; hk++) {
            var hkn = hks[hk];
            if (hkn !== firstA && (!hkn.contains || !hkn.contains(firstA)) && (!hkn.children || hkn.children.length === 0) && isBefore(hkn, firstA) && /^Q?\.?\s*1$/i.test(normText(hkn))) hideNode(hkn);
          }
        }
        for (var eih = 0; eih < earlyInlineHide.length; eih++) {
          var en = earlyInlineHide[eih];
          if (en && !isHidden(en) && !containsAnyAnchor(en, m0) && !hasStemContent(en, null)) hideNode(en);
        }

        // 7. Defense-in-depth inside card: hide site chrome, promo links/blocks, H1, and surviving stop nodes.
        var cNodes = card.querySelectorAll('header, footer, nav, aside');
        for (var cn = 0; cn < cNodes.length; cn++) {
          if (cNodes[cn] !== card && !isHidden(cNodes[cn]) && !containsAnyAnchor(cNodes[cn], m0) && isSiteChromeTag(cNodes[cn])) hideNode(cNodes[cn]);
        }
        var pLinks = card.querySelectorAll('a[href*="room.examgoal.com"], a[href*="promotion_banner"], a[href*="/test?"]');
        for (var pl = 0; pl < pLinks.length; pl++) {
          if (isHidden(pLinks[pl])) continue;
          var best = pLinks[pl], box = pLinks[pl].parentElement;
          while (box && box !== card && box !== body && !containsAnyAnchor(box, m0) && !hasStemContent(box, null) && normText(box).length < 500 && !(box.querySelector && box.querySelector('h2, h3'))) {
            best = box; box = box.parentElement;
          }
          hideNode(best);
        }
        var blks = card.querySelectorAll('section, article, div, aside, h1');
        for (var bl = 0; bl < blks.length; bl++) {
          var blk = blks[bl];
          if (blk === card || isHidden(blk) || containsAnyAnchor(blk, m0)) continue;
          if (blk.tagName === 'H1') { hideNode(blk); continue; }
          if (!hasStemContent(blk, null)) {
            var bt = normText(blk);
            if (bt.length > 0 && bt.length < 900 && promoRe.test(bt)) hideNode(blk);
          }
        }

        function trimTailFrom(sn, hard) {
          if (!sn || !card.contains || !card.contains(sn) || isHidden(sn)) return;
          if (m0 && (isInsideMarker(sn, m0) || containsAnyAnchor(sn, m0))) return;
          var cut = sn;
          while (cut.parentElement && cut.parentElement !== card && (!m0 || !containsAnyAnchor(cut.parentElement, m0))) {
            if (!hard && hasStemContent(cut.parentElement, null) && normText(cut.parentElement).length > normText(cut).length + 60) break;
            cut = cut.parentElement;
          }
          if (!hard) {
            var bv = countVisibleContent(card, false), tLen = 0;
            for (var ts = cut; ts; ts = ts.nextElementSibling) if (!isHidden(ts)) tLen += normText(ts).length;
            if (bv.len - tLen - markerHeaderTextLen(m0) < 15 && !bv.hasMedia) { hideNode(sn); return; }
          }
          for (var tail = cut; tail; tail = tail.nextElementSibling) if (!m0 || !containsAnyAnchor(tail, m0)) hideNode(tail);
        }
        for (var ds = 0; ds < stops.length; ds++) trimTailFrom(stops[ds].node, stops[ds].hard);

        // 8. Extract & guard Q1's own Answer, Explanation, and option signals.
        var answerText = '', explanationText = '', domOptions = [];
        function markSolution(node) {
          if (!node || node === card || node === body || isHidden(node) || (m0 && containsAnyAnchor(node, m0))) return;
          node.classList.add('nitepad-exam-spoiler');
          node.classList.add('nitepad-exam-solution');
          if (node.setAttribute) {
            node.setAttribute('data-np-spoiler', '1');
            if (!c.reveal) node.setAttribute('aria-hidden', 'true');
          }
          if (c.reveal) {
            for (var anc = node; anc && anc !== card && anc !== body && !isHidden(anc); anc = anc.parentElement) {
              anc.classList.remove('hidden');
              if (anc.removeAttribute) anc.removeAttribute('hidden');
              if (anc.getAttribute && anc.getAttribute('aria-hidden') === 'true') anc.setAttribute('aria-hidden', 'false');
            }
          }
        }
        function markSpoiler(node, stale, allowMeta) {
          if (!node || node === card || node === body || isHidden(node) || (m0 && !allowMeta && containsAnyAnchor(node, m0))) return false;
          if (node.getAttribute && node.getAttribute('data-np-opt')) return false;
          if (node.querySelector && node.querySelector('[data-np-opt]')) return false;
          node.classList.add('nitepad-exam-spoiler');
          if (node.setAttribute) {
            node.setAttribute('data-np-spoiler', '1');
            if (!c.reveal) node.setAttribute('aria-hidden', 'true');
          }
          if (stale) {
            node.classList.add('nitepad-exam-stale');
            if (node.setAttribute) node.setAttribute('data-np-stale', '1');
          }
          return true;
        }
        function markSolutionFromHeading(hd, ht) {
          var sBox = hd.parentElement, collected = '';
          var wrapOk = sBox && sBox !== card && sBox !== body && (!m0 || !containsAnyAnchor(sBox, m0)) &&
            normText(sBox).length < 65000 && !(sBox.querySelector && sBox.querySelector('[data-option], [role="radio"], [role="checkbox"], [data-np-opt]'));
          if (wrapOk) { markSolution(sBox); collected = normText(sBox); }
          else {
            markSolution(hd);
            for (var sib = hd.nextElementSibling; sib; sib = sib.nextElementSibling) {
              if (isHidden(sib)) continue;
              var stt = normText(sib);
              if (/^(?:answer|correct\s+answer|explanation|solution)\s*:?$/i.test(stt) || strictBadgeRe.test(stt) || metaAnchorRe.test(stt)) break;
              markSolution(sib); collected += ' ' + stt;
            }
          }
          if (ht.indexOf('answer') !== -1 && !answerText) answerText = collected;
          if ((ht.indexOf('explanation') === 0 || ht.indexOf('solution') === 0) && !explanationText) explanationText = collected;
        }
        var headings = card.querySelectorAll('h1, h2, h3, h4, h5');
        for (var h = 0; h < headings.length; h++) {
          var hd = headings[h];
          if (isHidden(hd)) continue;
          var ht = normText(hd).toLowerCase().replace(/:$/, '');
          if (ht === 'answer' || ht === 'correct answer' || ht === 'explanation' || ht === 'solution') {
            markSolutionFromHeading(hd, ht);
          }
        }
        var rawBadgeTxt = m0 ? (m0.badgeText || '') : '';
        var isNumericBadge = /\b(?:numeric(?:al)?|integer|decimal|subjective|fill\s+in\s+the\s+blank)\b/i.test(rawBadgeTxt) && !/\bmcq\b/i.test(rawBadgeTxt);
        var canBindInline = !!(c.allowSelect && !isNumericBadge);
        var canDetectOpts = !isNumericBadge && (canBindInline || c.reveal);
        var optNodes = card.querySelectorAll(OPT_SEL);
        var seenOpt = {}, visCorrect = [], optMap = { A: null, B: null, C: null, D: null }, optPrio = { A: 0, B: 0, C: 0, D: 0 };
        var correctClsRe = /\b(?:correct[-_]?option|option[-_]?correct|is[-_]?correct|answer[-_]?correct|right[-_]?option)\b/i;
        for (var o = 0; o < optNodes.length; o++) {
          var on = optNodes[o];
          if (isHidden(on) || (on.closest && on.closest('.nitepad-exam-spoiler'))) continue;
          var letter = extractOptLetter(on, false);
          if (!letter) continue;
          if (!c.reveal && on.tagName !== 'INPUT') on.classList.add('nitepad-exam-nolick');
          var oCls = String(on.className || '');
          var oState = on.getAttribute ? String(on.getAttribute('data-state') || on.getAttribute('data-status') || on.getAttribute('data-result') || '').toLowerCase() : '';
          var marked = on.getAttribute && (
            on.getAttribute('data-correct') === 'true' ||
            on.getAttribute('data-is-correct') === 'true' ||
            on.getAttribute('data-answer') === 'true' ||
            oState === 'correct' ||
            (c.reveal && on.getAttribute('aria-checked') === 'true' && oState !== 'wrong' && oState !== 'incorrect') ||
            (!c.reveal && on.getAttribute('aria-checked') === 'true') ||
            (c.reveal && correctClsRe.test(oCls) && oCls.toLowerCase().indexOf('incorrect') === -1)
          );
          if (marked && !seenOpt[letter]) { seenOpt[letter] = 1; visCorrect.push(letter); }
          if (!c.reveal && on.removeAttribute) {
            on.removeAttribute('data-correct'); on.removeAttribute('data-is-correct');
            on.removeAttribute('data-answer'); on.removeAttribute('data-status'); on.removeAttribute('data-result');
            on.removeAttribute('aria-checked'); on.removeAttribute('aria-selected');
            on.removeAttribute('data-selected'); on.removeAttribute('data-state');
          }
          if (canDetectOpts && on.tagName !== 'INPUT' && on !== card && (!m0 || !containsAnyAnchor(on, m0))) {
            var prio = (on.tagName === 'LI') ? 1 : 2;
            var multi = false;
            if (on.querySelectorAll) {
              var sub = on.querySelectorAll(OPT_SEL);
              for (var sbi = 0; sbi < sub.length; sbi++) {
                var sl = extractOptLetter(sub[sbi], false);
                if (sl && sl !== letter) { multi = true; break; }
              }
            }
            if (!multi) {
              var cur = optMap[letter];
              if (!cur || prio > optPrio[letter] || (prio === optPrio[letter] && on.contains && on.contains(cur))) {
                optMap[letter] = on; optPrio[letter] = prio;
              }
            }
          }
        }
        if (visCorrect.length >= 1 && visCorrect.length <= 4) domOptions = visCorrect;

        // Pass 2: if semantic selectors didn't find all 4 options, detect sibling A-D containers (incl. 2x2 grids).
        if (canDetectOpts && !(optMap.A && optMap.B && optMap.C && optMap.D)) {
          var boxes = [card];
          var subBoxes = card.querySelectorAll('div, ul, ol, section, form');
          for (var bi = 0; bi < subBoxes.length; bi++) boxes.push(subBoxes[bi]);
          var bestBox = null;
          for (var bj = 0; bj < boxes.length; bj++) {
            var box = boxes[bj];
            if (isHidden(box) || (box.closest && box.closest('.nitepad-exam-spoiler'))) continue;
            var bKids = box.children;
            if (!bKids || bKids.length < 2 || bKids.length > (box === card ? 24 : 16)) continue;
            var flat = [];
            for (var fi = 0; fi < bKids.length; fi++) {
              var fk2 = bKids[fi];
              if (isHidden(fk2) || (fk2.classList && fk2.classList.contains('nitepad-exam-spoiler'))) continue;
              var subOpts = [];
              if (bKids.length <= 4 && fk2.children && fk2.children.length >= 2 && fk2.children.length <= 4 && fk2.tagName !== 'TABLE') {
                for (var fj = 0; fj < fk2.children.length; fj++) {
                  if (extractOptLetter(fk2.children[fj], true)) subOpts.push(fk2.children[fj]);
                }
              }
              if (subOpts.length >= 2) {
                for (var fk3 = 0; fk3 < subOpts.length; fk3++) flat.push(subOpts[fk3]);
              } else if (extractOptLetter(fk2, true)) {
                flat.push(fk2);
              }
            }
            if (flat.length < 4) continue;
            var cand = { A: null, B: null, C: null, D: null }, ord = '', ok = true;
            for (var bk = 0; bk < flat.length; bk++) {
              var kd = flat[bk];
              if (isHidden(kd) || (kd.classList && kd.classList.contains('nitepad-exam-spoiler'))) continue;
              if (m0 && containsAnyAnchor(kd, m0)) { ok = false; break; }
              var klt = extractOptLetter(kd, true);
              if (!klt) continue;
              if (cand[klt]) { ok = false; break; }
              cand[klt] = kd; ord += klt;
            }
            if (ok && ord === 'ABCD') bestBox = cand;
          }
          if (bestBox) optMap = bestBox;
        }

        var boundOptions = [];
        var optionTexts = {};
        var hasRevOpts = false;
        if (canDetectOpts && optMap.A && optMap.B && optMap.C && optMap.D) {
          var letters = ['A', 'B', 'C', 'D'];
          var distinctNodes = true;
          for (var li = 0; li < 4; li++) {
            for (var lj = li + 1; lj < 4; lj++) {
              if (optMap[letters[li]] === optMap[letters[lj]] ||
                (optMap[letters[li]].contains && optMap[letters[li]].contains(optMap[letters[lj]])) ||
                (optMap[letters[lj]].contains && optMap[letters[lj]].contains(optMap[letters[li]]))) {
                distinctNodes = false; break;
              }
            }
          }
          if (distinctNodes) {
            if (canBindInline) {
              var badgeRe = /^\(?\s*([A-D])\s*[.):]?\s*$/i;
              var cachedOpts = [], cachedElims = [];
              for (var lk = 0; lk < 4; lk++) {
                var lch = letters[lk], node = optMap[lch];
                optionTexts[lch] = normText(node).slice(0, 160);
                node.classList.remove('nitepad-exam-nolick');
                if (node.setAttribute) {
                  node.setAttribute('data-np-opt', lch);
                  if (node.tagName !== 'BUTTON' && !node.getAttribute('tabindex')) node.setAttribute('tabindex', '0');
                  if (node.querySelectorAll) {
                    var bKids2 = node.querySelectorAll('span, div, p, strong, b, label');
                    for (var bki = 0; bki < bKids2.length; bki++) {
                      var bc = bKids2[bki];
                      if (bc.children && bc.children.length > 0) continue;
                      var bm = badgeRe.exec(String(bc.textContent || ''));
                      if (bm && bm[1].toUpperCase() === lch) {
                        bc.setAttribute('data-np-badge', '1');
                        break;
                      }
                    }
                  }
                  if (document.createElement && node.appendChild) {
                    var eb = document.createElement('span');
                    eb.setAttribute('data-np-elim-btn', lch);
                    eb.setAttribute('data-np-ui', '1');
                    eb.setAttribute('role', 'button');
                    eb.setAttribute('tabindex', '0');
                    eb.setAttribute('aria-label', 'Eliminate option ' + lch);
                    node.appendChild(eb);
                    cachedElims.push(eb);
                  }
                }
                cachedOpts.push(node);
                boundOptions.push(lch);
              }
              window.__npOptNodes = cachedOpts;
              window.__npElimNodes = cachedElims;
              applySelection();
            } else if (c.reveal) {
              for (var rk = 0; rk < 4; rk++) {
                var rch = letters[rk], rnode = optMap[rch];
                optionTexts[rch] = normText(rnode).slice(0, 160);
                if (rnode.setAttribute) rnode.setAttribute('data-np-rev-opt', rch);
              }
              hasRevOpts = true;
            }
          }
        }

        var inputs = card.querySelectorAll('input, textarea');
        for (var ip = 0; ip < inputs.length; ip++) {
          var inp = inputs[ip];
          if (isHidden(inp)) continue;
          var itype = ((inp.getAttribute && inp.getAttribute('type')) || '').toLowerCase();
          if (itype === 'radio' || itype === 'checkbox') {
            inp.classList.add('nitepad-exam-spoiler');
            if (inp.setAttribute) { inp.setAttribute('data-np-spoiler', '1'); inp.setAttribute('aria-hidden', 'true'); }
            continue;
          }
          var wrap = inp.closest ? (inp.closest('form') || inp.parentElement) : inp.parentElement;
          var hasOpt = !!(wrap && wrap.querySelector && wrap.querySelector('[data-np-opt]'));
          var tgt = (wrap && wrap !== card && wrap !== body && !hasOpt && (!m0 || !containsAnyAnchor(wrap, m0)) && !hasStemContent(wrap, null)) ? wrap : inp;
          markSpoiler(tgt, true);
        }

        function isInsideOpt(el) {
          for (var p = el; p && p !== card && p !== body; p = p.parentElement) {
            if (p.getAttribute && (p.getAttribute('data-np-opt') || p.getAttribute('data-np-rev-opt'))) return true;
          }
          return false;
        }
        var micro = card.querySelectorAll('span, div, p, a, time, small, strong, b, label, dt');
        for (var m = 0; m < micro.length; m++) {
          var me = micro[m];
          if (isHidden(me) || (me.children && me.children.length > 3)) continue;
          var mt = normText(me);
          if (mt === 'Your answer' || mt === 'Your answer \u2014' || mt === 'Your answer\u2014' || mt === 'Your answer -' || mt === 'Your answer-') {
            markSpoiler(me, true);
          } else if (mt === 'Correct' || mt === 'Incorrect' || mt === 'CorrectYour answer' || mt === 'Your answerCorrect' || mt === 'Correct Your answer' || mt === 'IncorrectYour answer' || mt === 'Incorrect Your answer') {
            markSpoiler(me, false);
          } else if (c.hideMeta && !c.reveal && metaAnchorRe.test(mt) && mt.length <= 160 && (!m0 || !m0.badgeEl || !me.contains || !me.contains(m0.badgeEl)) && !hasStemContent(me, (m0 && m0.metaEl && me.contains && me.contains(m0.metaEl)) ? m0.metaEl : me)) {
            markSpoiler(me, false, true);
          } else if (!isInsideOpt(me) && (!me.children || me.children.length <= 2) && (!me.querySelector || !me.querySelector(VIS_MEDIA_SEL)) && (!m0 || !containsAnyAnchor(me, m0))) {
            var ml = mt.toLowerCase().replace(/:$/, '');
            if (ml === 'answer' || ml === 'correct answer' || ml === 'official answer' || ml === 'explanation' || ml === 'solution' || ml === 'detailed solution') {
              markSolutionFromHeading(me, ml);
            } else if (mt.length <= 120 && nonHeadAnsRe.test(mt)) {
              if (!answerText) answerText = mt;
              if (c.reveal) markSolution(me); else markSpoiler(me, false);
            } else if (!c.reveal && ((mt.length <= 45 && spoilerActionRe.test(mt)) || (mt.length <= 60 && inlinePromptRe.test(mt)) || (mt.length <= 90 && statsChipRe.test(mt)))) {
              markSpoiler(me, inlinePromptRe.test(mt));
            }
          }
        }

        if (c.reveal) {
          var dets = card.querySelectorAll('details');
          for (var d = 0; d < dets.length; d++) {
            if (!isHidden(dets[d])) {
              dets[d].open = true;
              if (dets[d].classList) dets[d].classList.add('nitepad-exam-solution');
            }
          }
          var clickedExpand = 0;
          var btns = card.querySelectorAll('button, [role="button"], summary');
          for (var bti = 0; bti < btns.length; bti++) {
            var btn = btns[bti];
            if (isHidden(btn) || isInsideOpt(btn)) continue;
            if (btn.tagName === 'SUMMARY' && btn.parentElement && btn.parentElement.tagName === 'DETAILS' && btn.parentElement.open) continue;
            var btx = normText(btn);
            var bAria = String((btn.getAttribute && (btn.getAttribute('aria-label') || btn.getAttribute('title'))) || '');
            var bExpAttr = btn.getAttribute ? btn.getAttribute('aria-expanded') : null;
            if (btn.getAttribute && btn.getAttribute('data-nitepad-expanded') !== '1') {
              var isExpandText = btx.length > 0 && btx.length <= 48 && expandBtnRe.test(btx);
              var isExpandAria = bExpAttr === 'false' && /(?:answer|solution|explanation|key)/i.test(btx + ' ' + bAria);
              if (isExpandText || isExpandAria) {
                if (btn.setAttribute) btn.setAttribute('data-nitepad-expanded', '1');
                try { btn.click(); clickedExpand++; } catch (ce) {}
                continue;
              }
            }
            if (btx.length > 0 && btx.length <= 40 && revClutterRe.test(btx) && btn.setAttribute) {
              btn.setAttribute('data-np-rev-hide', '1');
            }
          }
          if (clickedExpand > 0) {
            setTimeout(function() {
              try { if (window.__npMockCfg && window.__npMockCfg.reveal) apply(); } catch (re2) {}
            }, 180);
          }
          applyReviewHighlights();
        } else {
          var hDets = card.querySelectorAll('details');
          for (var hd2 = 0; hd2 < hDets.length; hd2++) {
            var dt = hDets[hd2];
            if (isHidden(dt) || isInsideOpt(dt)) continue;
            dt.open = false;
            markSpoiler(dt, false);
          }
          var actNodes = card.querySelectorAll('button, [role="button"], summary, a, [type="submit"], [type="button"]');
          for (var ai2 = 0; ai2 < actNodes.length; ai2++) {
            var ab = actNodes[ai2];
            if (isHidden(ab) || isInsideOpt(ab)) continue;
            if (m0 && containsAnyAnchor(ab, m0)) continue;
            if (ab.querySelector && ab.querySelector('[data-np-opt]')) continue;
            if (extractOptLetter(ab, false)) continue;
            var atx = normText(ab);
            var aType = ((ab.getAttribute && ab.getAttribute('type')) || '').toLowerCase();
            var aAria = ((ab.getAttribute && (ab.getAttribute('aria-label') || ab.getAttribute('title'))) || '');
            var isBtn = ab.tagName === 'BUTTON' || ab.tagName === 'SUMMARY' || aType === 'submit' || aType === 'button' || (ab.getAttribute && ab.getAttribute('role') === 'button');
            var hasVisMedia = !!(ab.querySelector && ab.querySelector(VIS_MEDIA_SEL));
            var shouldHide = aType === 'submit' ||
              (atx.length > 0 && atx.length <= 48 && spoilerActionRe.test(atx)) ||
              (aAria && spoilerAriaRe.test(aAria)) ||
              (isBtn && !hasVisMedia && (atx.length === 0 || /^[^a-zA-Z0-9]{1,3}$/.test(atx) || atx.length <= 45));
            if (shouldHide && markSpoiler(ab, false)) {
              var par = ab.parentElement;
              if (par && par !== card && par !== body && !isHidden(par) && !isInsideOpt(par) && (!m0 || !containsAnyAnchor(par, m0)) && !(par.querySelector && par.querySelector('[data-np-opt]'))) {
                var allSpoiled = true;
                var pk = par.children || [];
                for (var pki = 0; pki < pk.length; pki++) {
                  if (!isHidden(pk[pki]) && !(pk[pki].classList && pk[pki].classList.contains('nitepad-exam-spoiler'))) { allSpoiled = false; break; }
                }
                if (allSpoiled && par.childNodes) {
                  for (var pni = 0; pni < par.childNodes.length; pni++) {
                    var pcn = par.childNodes[pni];
                    if (pcn.nodeType === 3 && String(pcn.nodeValue || pcn.data || '').trim()) { allSpoiled = false; break; }
                  }
                }
                if (allSpoiled && pk.length > 0 && normText(par).length <= 180) markSpoiler(par, false);
              }
            }
          }
        }

        // 9. Verify strictly 1 question remains visible and the card has non-empty visible content.
        var visibleMarkers = 1;
        for (var vm = 0; vm < subsequentMarkers.length; vm++) {
          var smEl = subsequentMarkers[vm].headerEl;
          if (!isHidden(smEl) && !isCssDisplayNone(smEl)) {
            trimTailFrom(smEl, true);
            if (!isHidden(smEl) && !isCssDisplayNone(smEl) && m0) {
              var fLca = findLCA(m0.headerEl, smEl), fB = directChildContaining(fLca, smEl);
              if (fB && !containsAnyAnchor(fB, m0)) {
                for (var ft = fB; ft; ft = ft.nextElementSibling) if (!containsAnyAnchor(ft, m0)) hideNode(ft);
              }
            }
            if (!isHidden(smEl) && !isCssDisplayNone(smEl)) visibleMarkers++;
          }
        }
        if (visibleMarkers > 1) return emitFail('visible_markers_' + visibleMarkers, false, false, visibleMarkers, totalMarkers, 0, tier);
        if (tier === 3) {
          var oa = countDistinctOptionLetters(card);
          if (oa.aNodes.length >= 2) return emitFail('multi_unanchored', false, false, oa.aNodes.length, oa.aNodes.length, 0, tier);
        }
        var visInfo = countVisibleContent(card, !c.reveal);
        if (visInfo.len < 5 && !visInfo.hasMedia) return emitFail('empty_card', true, false, 0, totalMarkers, visInfo.len, tier);

        root.classList.remove('nitepad-exam-pending');
        var reportedBadge = m0 ? (m0.badgeText || m0.metaText || '') : '';
        var cleanExp = explanationText.trim();
        if (cleanExp.length > 2800) cleanExp = cleanExp.slice(0, 1200) + '\n' + cleanExp.slice(-1500);
        var payloadJson = emit({
          isolated: true, challenge: false, pending: false, reason: isoReason,
          badge: reportedBadge.slice(0, 120), answer: answerText.trim().slice(0, 500),
          explanation: cleanExp, options: domOptions, optionTexts: optionTexts,
          boundOptions: boundOptions, hasRevOpts: hasRevOpts,
          visibleMarkers: 1, qCount: 1, visLen: visInfo.len, tier: tier
        });
        scheduleSpoilerScrub();
        return payloadJson;
      } finally {
        window.__npMockApplying = false;
      }
    }

    var resultJson = apply();
    if (!window.__npMockObserver && typeof MutationObserver !== 'undefined') {
      var obsTimer = 0;
      window.__npMockObserver = new MutationObserver(function() {
        if (window.__npMockApplying) return;
        if (obsTimer) clearTimeout(obsTimer);
        obsTimer = setTimeout(apply, 20);
      });
      window.__npMockObserver.observe(root, { childList: true, subtree: true, attributes: true, attributeFilter: ['class', 'style', 'hidden', 'data-np-hide'] });
    }
    return resultJson;
  } catch (err) {
    try {
      if (document && document.documentElement) document.documentElement.classList.add('nitepad-exam-pending');
      var errMsg = (err && err.message) ? String(err.message).replace(/[^a-zA-Z0-9_ :.-]/g, '').slice(0, 48) : 'exception';
      var errJson = JSON.stringify({
        isolated: false, challenge: false, pending: false, reason: 'js_error:' + errMsg,
        badge: '', answer: '', explanation: '', options: [], boundOptions: [], visibleMarkers: 0, qCount: 0, visLen: 0, tier: 0,
        seq: typeof seq === 'number' ? seq : 0
      });
      window.__npMockLastPayload = errJson;
      if (window.NitepadMock && window.NitepadMock.onQuestionReady) window.NitepadMock.onQuestionReady(errJson);
      return errJson;
    } catch (e2) {
      return null;
    }
  }
}
""".trimIndent()

/** Combined pure-ES5 exam-isolation script (split across two literals to stay well below the 65,535-byte JVM CONSTANT_Utf8 limit). */
internal val EXAM_MODE_JS: String = buildString(EXAM_MODE_JS_PART1.length + EXAM_MODE_JS_PART2.length + 1) {
    append(EXAM_MODE_JS_PART1)
    append('\n')
    append(EXAM_MODE_JS_PART2)
}

/**
 * Compact pure-ES5 extractor run inside the offscreen cookie-sharing WebView when streaming SSR
 * fails or omits an answer key (e.g. client-hydrated or Cloudflare-protected pages).
 */
private val EXTRACT_QUESTION_KEY_JS = """
function(qid) {
  try {
    var title = String(document.title || '');
    var bodyText = String((document.body && (document.body.innerText || document.body.textContent)) || '');
    if (/just a moment|attention required|checking your browser|cloudflare/i.test(title) ||
        (/cf-browser-verification|verify you are human/i.test(bodyText) && bodyText.length < 4000)) {
      return 'CF';
    }
    function norm(el) {
      return String((el && el.textContent) || '').replace(/\s+/g, ' ').trim();
    }
    var badgeRe = /(?:MCQ\s*\([^)]+\)|Numerical(?:\s*Value)?|Integer(?:\s*Type)?|Match\s*List|One\s+or\s+more\s+than\s+one\s+correct|Single\s+Correct(?:\s+Answer)?)(?:\s*[+\-−–]?\s*\d+\s*[−\-–]?\s*\d*)?/i;
    var bm = badgeRe.exec(bodyText.slice(0, 6000));
    var badge = bm ? bm[0].slice(0, 120) : '';
    var dets = document.querySelectorAll('details');
    for (var d = 0; d < dets.length && d < 6; d++) dets[d].open = true;
    var expRe = /^(?:(?:show|view|see|reveal|check|open|expand|toggle|read)\s+(?:the\s+|full\s+|detailed\s+)?(?:answer|ans\.?|solution|explanation|key)(?:\s*(?:&|and)\s*(?:solution|explanation))?|solution|explanation|answer|answer\s*(?:&|and)\s*solution)$/i;
    var btns = document.querySelectorAll('button, [role="button"]');
    var clicked = 0;
    for (var b = 0; b < btns.length && b < 40; b++) {
      var bt = btns[b];
      if (bt.getAttribute && bt.getAttribute('data-np-loader-clicked') === '1') continue;
      var btx = norm(bt);
      if ((btx.length > 0 && btx.length <= 48 && expRe.test(btx)) ||
          (bt.getAttribute && bt.getAttribute('aria-expanded') === 'false' && /answer|solution|explanation/i.test(btx + ' ' + (bt.getAttribute('aria-label') || '')))) {
        if (bt.setAttribute) bt.setAttribute('data-np-loader-clicked', '1');
        try { bt.click(); clicked++; } catch (ce) {}
        if (clicked >= 2) break;
      }
    }
    var opts = [];
    var seen = {};
    var oNodes = document.querySelectorAll('button, label, li, [role="radio"], [role="checkbox"], [data-option], [data-correct], [data-is-correct]');
    var optTexts = {};
    var optStartRe = /^\(?\s*([A-D])\s*[.):]\s*/i;
    var clsRe = /\b(?:correct[-_]?option|option[-_]?correct|is[-_]?correct|answer[-_]?correct|right[-_]?option)\b/i;
    for (var o = 0; o < oNodes.length && o < 80; o++) {
      var on = oNodes[o];
      var ot = norm(on);
      if (!ot || ot.length > 260) continue;
      var attrLt = on.getAttribute ? String(on.getAttribute('data-option') || '').toUpperCase() : '';
      var om = /^[A-D]$/.test(attrLt) ? [attrLt, attrLt] : optStartRe.exec(ot);
      if (!om) continue;
      var lt = om[1].toUpperCase();
      if (!optTexts[lt] && ot.length > 2) optTexts[lt] = ot.slice(0, 160);
      var st = on.getAttribute ? String(on.getAttribute('data-state') || on.getAttribute('data-status') || on.getAttribute('data-result') || '').toLowerCase() : '';
      var oc = String(on.className || '');
      if ((on.getAttribute && (on.getAttribute('data-correct') === 'true' || on.getAttribute('data-is-correct') === 'true' || on.getAttribute('data-answer') === 'true' || st === 'correct')) ||
          (clsRe.test(oc) && oc.toLowerCase().indexOf('incorrect') === -1)) {
        if (!seen[lt]) { seen[lt] = 1; opts.push(lt); }
      }
    }
    var answer = '', explanation = '';
    var heads = document.querySelectorAll('h1, h2, h3, h4, h5, strong, b, div, p, span');
    var ansLineRe = /^(?:(?:correct|official)\s+)?(?:answer|ans\.?|key)\s*(?:is|:|=|-|\u2212)?\s*(?:\(\s*[A-Da-d1-4]\s*\)|[A-Da-d](?![a-zA-Z0-9])|[+\-]?\d)/i;
    for (var h = 0; h < heads.length && h < 450; h++) {
      var el = heads[h];
      if (el.children && el.children.length > 3) continue;
      var tx = norm(el);
      if (!tx || tx.length > 160) continue;
      var low = tx.toLowerCase().replace(/:$/, '');
      if (!answer && (low === 'answer' || low === 'correct answer' || low === 'official answer')) {
        var par = el.parentElement;
        var pt = par ? norm(par) : '';
        if (pt.length > tx.length && pt.length <= 260) answer = pt;
        else if (el.nextElementSibling) answer = norm(el.nextElementSibling).slice(0, 260);
      } else if (!answer && ansLineRe.test(tx)) {
        answer = tx;
      } else if (!explanation && (low === 'explanation' || low === 'solution' || low === 'detailed solution')) {
        var ep = el.parentElement;
        var et = ep ? norm(ep) : '';
        if (et.length > tx.length + 10 && et.length <= 4000) explanation = et;
        else if (el.nextElementSibling) explanation = norm(el.nextElementSibling).slice(0, 2800);
      }
      if (answer && explanation) break;
    }
    var scriptSnippet = '';
    if (!answer && opts.length === 0) {
      var scripts = document.querySelectorAll('script');
      var needle = String(qid || '');
      for (var s = 0; s < scripts.length && scriptSnippet.length < 18000; s++) {
        var stxt = String(scripts[s].textContent || '');
        if (stxt.length < 20) continue;
        if (stxt.indexOf('correct') === -1 && stxt.indexOf('answer') === -1) continue;
        if (needle.length >= 4) {
          var pos = stxt.indexOf(needle);
          if (pos >= 0) {
            scriptSnippet += stxt.slice(Math.max(0, pos - 800), pos + 14000) + '\n';
            continue;
          }
        }
        if (scripts[s].id === '__NEXT_DATA__' || stxt.indexOf('__next_f') >= 0) {
          scriptSnippet += stxt.slice(0, 6000) + '\n';
        }
      }
    }
    if (explanation.length > 2600) explanation = explanation.slice(0, 1000) + '\n' + explanation.slice(-1400);
    var ready = !!(answer || opts.length > 0 || scriptSnippet.length > 0 || (explanation.length > 40 && clicked === 0));
    return JSON.stringify({
      ready: ready,
      badge: badge,
      answer: answer.slice(0, 400),
      explanation: explanation,
      options: opts,
      optionTexts: optTexts,
      scriptSnippet: scriptSnippet.slice(0, 20000)
    });
  } catch (e) {
    return '';
  }
}
""".trimIndent()

/** Compact pure-ES5 DOM walker for ExamSIDE chapter pages (returns `"CF"` on Cloudflare challenge). */
private val EXTRACT_CHAPTER_LINKS_JS = """
function() {
  try {
    var ttl = (document.title || '').toLowerCase();
    if (ttl.indexOf('just a moment') >= 0 || ttl.indexOf('attention required') >= 0 || document.getElementById('cf-browser-verification')) {
      return 'CF';
    }
    var nodes = document.querySelectorAll('h2, a[href*="/past-years/jee/question/"]');
    var heading = '';
    var out = [];
    var seen = {};
    var maxItems = 420;
    for (var i = 0; i < nodes.length && out.length < maxItems; i++) {
      var el = nodes[i];
      if (el.tagName === 'H2') {
        heading = (el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 120);
        continue;
      }
      if (!heading) continue;
      var href = el.getAttribute('href') || '';
      if (!href || seen[href]) continue;
      seen[href] = 1;
      var txt = (el.textContent || '').replace(/\s+/g, ' ').trim();
      if (txt.length > 360) txt = txt.slice(0, 260) + ' ' + txt.slice(-90);
      out.push({
        h: heading,
        u: href,
        t: txt,
        im: !!el.querySelector('img'),
        tb: !!el.querySelector('table'),
        kx: el.querySelectorAll ? Math.min(el.querySelectorAll('.katex').length, 40) : 0
      });
    }
    return JSON.stringify(out);
  } catch (e) {
    return '[]';
  }
}
""".trimIndent()

/** Compact pure-ES5 DOM walker for ExamSIDE year-wise paper pages. */
private val EXTRACT_PAPER_LINKS_JS = """
function(prefix) {
  try {
    var ttl = (document.title || '').toLowerCase();
    if (ttl.indexOf('just a moment') >= 0 || ttl.indexOf('attention required') >= 0 || document.getElementById('cf-browser-verification')) {
      return 'CF';
    }
    var nodes = document.querySelectorAll('h2, a[href*="/past-years/"]');
    var heading = '';
    var out = [];
    var seen = {};
    for (var i = 0; i < nodes.length && out.length < 240; i++) {
      var el = nodes[i];
      if (el.tagName === 'H2') {
        heading = (el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 80);
        continue;
      }
      if (!heading) continue;
      var href = el.getAttribute('href') || '';
      if (!href || seen[href]) continue;
      if (href.indexOf(prefix) < 0 && href.indexOf('/past-years/jee/question/') < 0) continue;
      seen[href] = 1;
      var txt = (el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 240);
      out.push({
        h: heading,
        u: href,
        t: txt,
        im: !!el.querySelector('img'),
        tb: !!el.querySelector('table'),
        kx: el.querySelectorAll ? Math.min(el.querySelectorAll('.katex').length, 40) : 0
      });
    }
    return JSON.stringify(out);
  } catch (e) {
    return '[]';
  }
}
""".trimIndent()

/** Compact pure-ES5 DOM walker for ExamSIDE year-wise index pages. */
private val EXTRACT_YEAR_INDEX_JS = """
function(examSlug) {
  try {
    var ttl = (document.title || '').toLowerCase();
    if (ttl.indexOf('just a moment') >= 0 || ttl.indexOf('attention required') >= 0 || document.getElementById('cf-browser-verification')) {
      return 'CF';
    }
    var needle = '/past-years/year-wise/jee/' + examSlug + '/';
    var nodes = document.querySelectorAll('a[href*="' + needle + '"]');
    var out = [];
    var seen = {};
    for (var i = 0; i < nodes.length && out.length < 360; i++) {
      var el = nodes[i];
      var href = el.getAttribute('href') || '';
      if (!href || seen[href]) continue;
      seen[href] = 1;
      var txt = (el.textContent || '').replace(/\s+/g, ' ').trim().slice(0, 140);
      out.push({ u: href, t: txt });
    }
    return JSON.stringify(out);
  } catch (e) {
    return '[]';
  }
}
""".trimIndent()

