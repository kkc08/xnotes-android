package com.xnotes.ui.mock

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Debug
import android.provider.Settings
import android.view.Display
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Exam Integrity & Anti-Automation Shield for JEE Mock Tests.
 *
 * Combines OS-level display/input protection, WebView/assist/accessibility hardening,
 * environment anomaly detection, behavioral cadence analysis, a periodic human-verification
 * challenge on suspicious bursts, and a tamper-evident SHA-256 hash chain stored with each attempt.
 *
 * All core data models and [IntegrityLedger] are pure JVM/Kotlin (no Android framework calls)
 * so they remain deterministic and unit-testable.
 *
 * Note on security boundaries: client-side defenses block automated AI/UI-agent tools, screenshot
 * and screen-capture bots, overlay tapjacking, Google Assistant/Gemini screen scraping, copy/paste
 * exfiltration, and split-screen lookups on standard devices, but no offline client-only app can
 * guarantee immunity against an external camera or a rooted/modified OS.
 */

enum class IntegrityStatus(val id: String, val label: String) {
    VERIFIED("verified", "Verified"),
    CAUTION("caution", "Caution"),
    FLAGGED("flagged", "Flagged"),
    ;

    companion object {
        fun fromId(id: String?): IntegrityStatus = entries.firstOrNull { it.id == id } ?: VERIFIED
    }
}

enum class IntegritySeverity(val id: String) {
    INFO("info"),
    WARN("warn"),
    CRITICAL("critical"),
    ;

    companion object {
        fun fromId(id: String?): IntegritySeverity = entries.firstOrNull { it.id == id } ?: INFO
    }
}

enum class IntegrityEventKind(
    val id: String,
    val label: String,
    val severity: IntegritySeverity,
    val penalty: Int,
) {
    SESSION_STARTED("session_started", "Exam shield armed", IntegritySeverity.INFO, 0),
    APP_SWITCH("app_switch", "Left app during exam", IntegritySeverity.WARN, 12),
    PANE_SWITCH("pane_switch", "Switched away from mock test", IntegritySeverity.WARN, 10),
    MULTI_WINDOW("multi_window", "Split-screen or PiP detected", IntegritySeverity.CRITICAL, 18),
    VIRTUAL_DISPLAY("virtual_display", "External or capture display detected", IntegritySeverity.CRITICAL, 22),
    AUTOMATION_SERVICE("automation_service", "Automation accessibility service active", IntegritySeverity.CRITICAL, 25),
    ACCESSIBILITY_TOOL("accessibility_tool", "Third-party accessibility tool active", IntegritySeverity.WARN, 6),
    DEBUGGER_ATTACHED("debugger_attached", "Debugger attached", IntegritySeverity.CRITICAL, 30),
    ADB_ENABLED("adb_enabled", "USB/wireless debugging enabled", IntegritySeverity.WARN, 8),
    EMULATOR_DETECTED("emulator_detected", "Emulator environment detected", IntegritySeverity.WARN, 10),
    OBSCURED_TOUCH("obscured_touch", "Blocked overlay/obscured touch", IntegritySeverity.CRITICAL, 16),
    SYNTHETIC_TOUCH("synthetic_touch", "Blocked injected/virtual touch", IntegritySeverity.CRITICAL, 20),
    BLOCKED_SHORTCUT("blocked_shortcut", "Blocked shortcut key", IntegritySeverity.WARN, 6),
    COPY_ATTEMPT("copy_attempt", "Blocked copy/selection attempt", IntegritySeverity.WARN, 8),
    QUICK_SEARCH_BLOCKED("quick_search_blocked", "Blocked Quick Search during exam", IntegritySeverity.WARN, 10),
    SUPERHUMAN_SPEED("superhuman_speed", "Unusually rapid answering burst", IntegritySeverity.WARN, 10),
    ROBOTIC_CADENCE("robotic_cadence", "Uniform automated answering rhythm", IntegritySeverity.CRITICAL, 18),
    CLOCK_ANOMALY("clock_anomaly", "System clock drift detected", IntegritySeverity.WARN, 10),
    SHIELD_LOCK_TRIGGERED("shield_lock_triggered", "Exam paused by security shield", IntegritySeverity.INFO, 0),
    SHIELD_LOCK_CLEARED("shield_lock_cleared", "Security block cleared", IntegritySeverity.INFO, 0),
    HUMAN_CHECK_REQUIRED("human_check_required", "Human verification requested", IntegritySeverity.INFO, 0),
    HUMAN_CHECK_PASSED("human_check_passed", "Human verification passed", IntegritySeverity.INFO, 0),
    SESSION_SUBMITTED("session_submitted", "Exam submitted & receipt sealed", IntegritySeverity.INFO, 0),
    ;

    companion object {
        fun fromId(id: String?): IntegrityEventKind = entries.firstOrNull { it.id == id } ?: COPY_ATTEMPT
    }
}

enum class FindingAction {
    NONE,
    ACCESSIBILITY_SETTINGS,
    DISPLAY_SETTINGS,
    DEV_SETTINGS,
}

enum class TouchVerdict {
    OK,
    OBSCURED,
    SYNTHETIC,
}

data class IntegrityEvent(
    val timestampMs: Long,
    val elapsedSec: Int,
    val kind: IntegrityEventKind,
    val detail: String = "",
    val questionNumber: Int = 0,
    val digest: String = "",
)

data class IntegrityReport(
    val status: IntegrityStatus,
    val score: Int,
    val events: List<IntegrityEvent>,
    val totalEventCount: Int,
    val chainHead: String,
    val blockedTouches: Int,
    val focusLosses: Int,
    val humanChecksPassed: Int,
    val fastAnswerStreakMax: Int,
    val environmentFlags: Set<String>,
) {
    val shortReceipt: String
        get() = if (chainHead.length >= 12) chainHead.take(12).uppercase(Locale.US) else chainHead.uppercase(Locale.US)

    val isRecorded: Boolean
        get() = chainHead.isNotEmpty() || events.isNotEmpty()

    val warningOrCriticalCount: Int
        get() = events.count { it.kind.severity != IntegritySeverity.INFO }

    fun encode(): JSONObject = JSONObject().apply {
        put("status", status.id)
        put("score", score)
        put("totalEventCount", totalEventCount)
        put("chainHead", chainHead)
        put("blockedTouches", blockedTouches)
        put("focusLosses", focusLosses)
        put("humanChecksPassed", humanChecksPassed)
        put("fastAnswerStreakMax", fastAnswerStreakMax)
        put("envFlags", JSONArray(environmentFlags.sorted()))
        put(
            "events",
            JSONArray().apply {
                for (ev in events) {
                    put(
                        JSONObject().apply {
                            put("ts", ev.timestampMs)
                            put("el", ev.elapsedSec)
                            put("k", ev.kind.id)
                            if (ev.detail.isNotEmpty()) put("d", ev.detail)
                            if (ev.questionNumber > 0) put("q", ev.questionNumber)
                            if (ev.digest.isNotEmpty()) put("h", ev.digest)
                        },
                    )
                }
            },
        )
    }

    companion object {
        val EMPTY = IntegrityReport(
            status = IntegrityStatus.VERIFIED,
            score = 100,
            events = emptyList(),
            totalEventCount = 0,
            chainHead = "",
            blockedTouches = 0,
            focusLosses = 0,
            humanChecksPassed = 0,
            fastAnswerStreakMax = 0,
            environmentFlags = emptySet(),
        )

        fun decode(obj: JSONObject?): IntegrityReport {
            if (obj == null) return EMPTY
            return runCatching {
                val evArr = obj.optJSONArray("events")
                val events = ArrayList<IntegrityEvent>(evArr?.length() ?: 0)
                if (evArr != null) {
                    for (i in 0 until evArr.length()) {
                        val eo = evArr.optJSONObject(i) ?: continue
                        events.add(
                            IntegrityEvent(
                                timestampMs = eo.optLong("ts", 0L),
                                elapsedSec = eo.optInt("el", 0),
                                kind = IntegrityEventKind.fromId(eo.optString("k")),
                                detail = eo.optString("d", ""),
                                questionNumber = eo.optInt("q", 0),
                                digest = eo.optString("h", ""),
                            ),
                        )
                    }
                }
                val flagArr = obj.optJSONArray("envFlags")
                val flags = LinkedHashSet<String>()
                if (flagArr != null) {
                    for (i in 0 until flagArr.length()) {
                        val f = flagArr.optString(i)
                        if (f.isNotBlank()) flags.add(f)
                    }
                }
                IntegrityReport(
                    status = IntegrityStatus.fromId(obj.optString("status")),
                    score = obj.optInt("score", 100).coerceIn(0, 100),
                    events = events,
                    totalEventCount = obj.optInt("totalEventCount", events.size).coerceAtLeast(events.size),
                    chainHead = obj.optString("chainHead", ""),
                    blockedTouches = obj.optInt("blockedTouches", 0).coerceAtLeast(0),
                    focusLosses = obj.optInt("focusLosses", 0).coerceAtLeast(0),
                    humanChecksPassed = obj.optInt("humanChecksPassed", 0).coerceAtLeast(0),
                    fastAnswerStreakMax = obj.optInt("fastAnswerStreakMax", 0).coerceAtLeast(0),
                    environmentFlags = flags,
                )
            }.getOrDefault(EMPTY)
        }
    }
}

data class EnvironmentFinding(
    val code: String,
    val title: String,
    val detail: String,
    val blocking: Boolean,
    val action: FindingAction = FindingAction.NONE,
)

data class EnvironmentSnapshot(
    val findings: List<EnvironmentFinding>,
    val checkedAtMs: Long,
) {
    val blockers: List<EnvironmentFinding> get() = findings.filter { it.blocking }
    val warnings: List<EnvironmentFinding> get() = findings.filter { !it.blocking }
    val hasBlocker: Boolean get() = findings.any { it.blocking }
    val isClean: Boolean get() = findings.isEmpty()

    companion object {
        val EMPTY = EnvironmentSnapshot(emptyList(), 0L)
    }
}

/**
 * Lightweight two-step human verification shown only when suspicious automation signals occur
 * (e.g. a rapid-fire answering burst, uniform robotic timing, repeated blocked touches, or
 * repeated app switches). Honest students solving normally never see it.
 */
data class HumanChallenge(
    val id: String,
    val reason: String,
    val left: Int,
    val right: Int,
    val correctAnswer: Int,
    val choices: List<Int>,
    val holdMillis: Long = 1200L,
) {
    val expression: String get() = "$left + $right"

    companion object {
        fun generate(seed: String, reason: String, nonce: Long): HumanChallenge {
            val bytes = sha256Bytes("$seed|$reason|$nonce")
            val a = 4 + (abs(bytes[0].toInt()) % 15) // 4..18
            val b = 3 + (abs(bytes[1].toInt()) % 14) // 3..16
            val ans = a + b
            val set = LinkedHashSet<Int>(4)
            set.add(ans)
            val offsets = listOf(-3, -2, -1, 1, 2, 3, 4, -4, 5)
            var idx = abs(bytes[2].toInt()) % offsets.size
            while (set.size < 4) {
                val cand = ans + offsets[idx % offsets.size]
                if (cand > 1) set.add(cand)
                idx++
            }
            val list = set.toMutableList()
            // Deterministic Fisher-Yates shuffle driven by digest bytes.
            for (i in list.lastIndex downTo 1) {
                val j = abs(bytes[3 + i].toInt()) % (i + 1)
                val tmp = list[i]
                list[i] = list[j]
                list[j] = tmp
            }
            val id = bytes.take(6).joinToString("") { "%02x".format(Locale.US, it) }
            return HumanChallenge(
                id = id,
                reason = reason,
                left = a,
                right = b,
                correctAnswer = ans,
                choices = list,
            )
        }
    }
}

data class AnswerCadenceResult(
    val dwellMs: Long,
    val flaggedFast: Boolean,
    val flaggedRobotic: Boolean,
    val requireHumanCheck: Boolean,
    val reason: String = "",
)

/**
 * Append-only, hash-chained integrity ledger for a single mock attempt.
 * Keeps up to [MAX_STORED_EVENTS] events in full (while preserving exact cumulative counters)
 * and tracks answering cadence to spot automated solvers without penalizing normal revision.
 */
internal class IntegrityLedger(
    private val attemptId: String,
    initial: IntegrityReport = IntegrityReport.EMPTY,
) {
    private val events = ArrayList<IntegrityEvent>(initial.events)
    private var totalEventCount = initial.totalEventCount
    private var chainHead = initial.chainHead
    private var blockedTouches = initial.blockedTouches
    private var focusLosses = initial.focusLosses
    private var humanChecksPassed = initial.humanChecksPassed
    private var fastAnswerStreakMax = initial.fastAnswerStreakMax
    private val environmentFlags = LinkedHashSet<String>(initial.environmentFlags)
    private val lastEventByKind = HashMap<IntegrityEventKind, Long>()

    private var fastAnswerStreak = 0
    private var lastAnswerAtMs = 0L
    private val recentIntervalsMs = ArrayDeque<Long>(CADENCE_WINDOW + 1)
    private var totalPenalty = initial.events.sumOf { it.kind.penalty }.coerceAtLeast(100 - initial.score)
    private var hasCritical = initial.events.any { it.kind.severity == IntegritySeverity.CRITICAL } ||
        (initial.totalEventCount > initial.events.size && initial.status != IntegrityStatus.VERIFIED && initial.score >= 85)

    fun record(
        kind: IntegrityEventKind,
        nowMs: Long,
        elapsedSec: Int,
        detail: String = "",
        questionNumber: Int = 0,
        cooldownMs: Long = 0L,
    ): IntegrityEvent? {
        if (cooldownMs > 0L) {
            val prev = lastEventByKind[kind]
            if (prev != null && nowMs - prev < cooldownMs) return null
        }
        lastEventByKind[kind] = nowMs
        val cleanDetail = detail.trim().replace('\n', ' ').replace('|', '/').take(MAX_DETAIL_CHARS)
        val digest = computeEventDigest(chainHead, attemptId, nowMs, elapsedSec, kind, questionNumber, cleanDetail)
        val ev = IntegrityEvent(
            timestampMs = nowMs,
            elapsedSec = elapsedSec,
            kind = kind,
            detail = cleanDetail,
            questionNumber = questionNumber,
            digest = digest,
        )
        chainHead = digest
        totalEventCount++
        totalPenalty += kind.penalty
        if (kind.severity == IntegritySeverity.CRITICAL) hasCritical = true
        when (kind) {
            IntegrityEventKind.OBSCURED_TOUCH, IntegrityEventKind.SYNTHETIC_TOUCH -> blockedTouches++
            IntegrityEventKind.APP_SWITCH, IntegrityEventKind.PANE_SWITCH -> focusLosses++
            IntegrityEventKind.HUMAN_CHECK_PASSED -> humanChecksPassed++
            IntegrityEventKind.ADB_ENABLED,
            IntegrityEventKind.EMULATOR_DETECTED,
            IntegrityEventKind.AUTOMATION_SERVICE,
            IntegrityEventKind.ACCESSIBILITY_TOOL,
            IntegrityEventKind.VIRTUAL_DISPLAY,
            IntegrityEventKind.MULTI_WINDOW,
            IntegrityEventKind.DEBUGGER_ATTACHED,
            -> environmentFlags.add(kind.id)
            else -> Unit
        }
        events.add(ev)
        if (events.size > MAX_STORED_EVENTS) {
            events.removeAt(0)
        }
        return ev
    }

    /**
     * Evaluates a newly saved (non-blank) answer for superhuman speed and metronomic timing.
     * Questions the student previously spent at least [PRIOR_DWELL_EXEMPT_SEC] seconds reviewing
     * are exempt from the rapid-answer check so later revision never triggers false alarms.
     */
    fun recordAnswerSaved(
        nowMs: Long,
        elapsedSec: Int,
        questionNumber: Int,
        questionShownAtMs: Long,
        priorSpentSeconds: Int,
    ): AnswerCadenceResult {
        val dwellMs = if (questionShownAtMs > 0L) (nowMs - questionShownAtMs).coerceAtLeast(0L) else FAST_DWELL_MS + 1L
        var flaggedFast = false
        var flaggedRobotic = false
        var requireCheck = false
        var reason = ""

        if (priorSpentSeconds < PRIOR_DWELL_EXEMPT_SEC && dwellMs < FAST_DWELL_MS) {
            fastAnswerStreak++
            if (fastAnswerStreak > fastAnswerStreakMax) fastAnswerStreakMax = fastAnswerStreak
            if (fastAnswerStreak >= FAST_WARN_STREAK) {
                flaggedFast = true
                record(
                    kind = IntegrityEventKind.SUPERHUMAN_SPEED,
                    nowMs = nowMs,
                    elapsedSec = elapsedSec,
                    detail = "$fastAnswerStreak consecutive answers under ${FAST_DWELL_MS}ms (last ${dwellMs}ms)",
                    questionNumber = questionNumber,
                    cooldownMs = 4_000L,
                )
            }
            if (fastAnswerStreak >= FAST_CHALLENGE_STREAK) {
                requireCheck = true
                reason = "Several answers were submitted faster than human reading speed."
                fastAnswerStreak = 0
            }
        } else {
            fastAnswerStreak = 0
        }

        if (lastAnswerAtMs > 0L) {
            val interval = nowMs - lastAnswerAtMs
            if (interval in ROBOTIC_MIN_INTERVAL_MS..ROBOTIC_MAX_INTERVAL_MS) {
                if (recentIntervalsMs.size >= CADENCE_WINDOW) recentIntervalsMs.removeFirst()
                recentIntervalsMs.addLast(interval)
                if (recentIntervalsMs.size >= CADENCE_MIN_SAMPLES) {
                    val sd = stdDev(recentIntervalsMs)
                    if (sd < ROBOTIC_STDDEV_MS) {
                        flaggedRobotic = true
                        requireCheck = true
                        reason = "Answering intervals were unusually uniform (${"%.0f".format(Locale.US, sd)} ms spread)."
                        record(
                            kind = IntegrityEventKind.ROBOTIC_CADENCE,
                            nowMs = nowMs,
                            elapsedSec = elapsedSec,
                            detail = "σ=${"%.0f".format(Locale.US, sd)}ms over ${recentIntervalsMs.size} saves",
                            questionNumber = questionNumber,
                            cooldownMs = 20_000L,
                        )
                        recentIntervalsMs.clear()
                    }
                }
            } else if (interval > ROBOTIC_MAX_INTERVAL_MS) {
                recentIntervalsMs.clear()
            }
        }
        lastAnswerAtMs = nowMs

        if (requireCheck) {
            record(
                kind = IntegrityEventKind.HUMAN_CHECK_REQUIRED,
                nowMs = nowMs,
                elapsedSec = elapsedSec,
                detail = reason,
                questionNumber = questionNumber,
            )
        }
        return AnswerCadenceResult(dwellMs, flaggedFast, flaggedRobotic, requireCheck, reason)
    }

    fun snapshot(): IntegrityReport {
        val score = (100 - totalPenalty).coerceIn(0, 100)
        val status = when {
            score >= 85 && !hasCritical -> IntegrityStatus.VERIFIED
            score >= 60 -> IntegrityStatus.CAUTION
            else -> IntegrityStatus.FLAGGED
        }
        return IntegrityReport(
            status = status,
            score = score,
            events = events.toList(),
            totalEventCount = totalEventCount,
            chainHead = chainHead,
            blockedTouches = blockedTouches,
            focusLosses = focusLosses,
            humanChecksPassed = humanChecksPassed,
            fastAnswerStreakMax = fastAnswerStreakMax,
            environmentFlags = environmentFlags.toSet(),
        )
    }

    companion object {
        private const val MAX_STORED_EVENTS = 200
        private const val MAX_DETAIL_CHARS = 180
        const val FAST_DWELL_MS = 1_500L
        const val PRIOR_DWELL_EXEMPT_SEC = 3
        const val FAST_WARN_STREAK = 2
        const val FAST_CHALLENGE_STREAK = 3
        const val CADENCE_WINDOW = 8
        const val CADENCE_MIN_SAMPLES = 6
        const val ROBOTIC_MIN_INTERVAL_MS = 1_500L
        const val ROBOTIC_MAX_INTERVAL_MS = 20_000L
        const val ROBOTIC_STDDEV_MS = 180.0

        /**
         * Verifies that every stored event's SHA-256 digest links consecutively to [report.chainHead].
         * Returns `true` for unrecorded/empty reports and `false` if any stored field was altered.
         * When older events were trimmed past [MAX_STORED_EVENTS], verification starts from the
         * oldest retained event's digest.
         */
        fun verifyChain(attemptId: String, report: IntegrityReport): Boolean {
            if (!report.isRecorded) return true
            if (report.events.isEmpty()) return false
            val trimmed = report.totalEventCount > report.events.size
            var prev = ""
            report.events.forEachIndexed { idx, ev ->
                if (trimmed && idx == 0) {
                    if (ev.digest.length != 64) return false
                    prev = ev.digest
                    return@forEachIndexed
                }
                val expected = computeEventDigest(prev, attemptId, ev.timestampMs, ev.elapsedSec, ev.kind, ev.questionNumber, ev.detail)
                if (ev.digest != expected) return false
                prev = ev.digest
            }
            return prev == report.chainHead
        }

        private fun computeEventDigest(
            prevDigest: String,
            attemptId: String,
            timestampMs: Long,
            elapsedSec: Int,
            kind: IntegrityEventKind,
            questionNumber: Int,
            detail: String,
        ): String {
            val payload = "$prevDigest|$attemptId|$timestampMs|$elapsedSec|${kind.id}|$questionNumber|$detail"
            return sha256Hex(payload)
        }

        private fun stdDev(values: Collection<Long>): Double {
            if (values.size < 2) return Double.MAX_VALUE
            val mean = values.sum().toDouble() / values.size
            var acc = 0.0
            for (v in values) {
                val d = v - mean
                acc += d * d
            }
            return sqrt(acc / values.size)
        }
    }
}

private fun sha256Bytes(input: String): ByteArray =
    MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))

private fun sha256Hex(input: String): String =
    sha256Bytes(input).joinToString("") { "%02x".format(Locale.US, it) }

internal enum class AccessibilityVerdict {
    ALLOW,
    WARN,
    BLOCK,
}

/** Android runtime security probes & view hardening used by [MockExamSession] and [com.xnotes.EditorActivity]. */
internal object MockExamSecurityProbe {

    private val CAPTURE_DISPLAY_KEYWORDS = arrayOf(
        "capture", "cast", "mirror", "scrcpy", "projection", "record",
        "displaylink", "screenrecord", "miracast", "chromecast", "vysor",
        "anydesk", "teamviewer", "airplay", "hdmi", "wireless", "stream",
        "secondscreen", "second_screen", "wfd", "virtual_display",
    )

    private val KNOWN_ASSISTIVE_PACKAGES = setOf(
        "com.google.android.marvin.talkback",
        "com.samsung.android.accessibility.talkback",
        "com.google.android.apps.accessibility.voiceaccess",
        "com.google.android.apps.accessibility.switchaccess",
        "com.android.talkback",
        "com.nirenr.talkman",
        "com.bjbyhd.screenreader_huawei",
        "com.google.android.accessibility.soundamplifier",
        "com.google.android.accessibility.accessibilitymenu",
    )

    fun isCaptureDisplayName(name: String?): Boolean {
        val lower = name?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (lower.isEmpty()) return false
        return CAPTURE_DISPLAY_KEYWORDS.any { it in lower }
    }

    fun shouldFlagDisplay(
        isDefault: Boolean,
        isActiveState: Boolean,
        isPresentation: Boolean,
        isPrivate: Boolean,
        isSecure: Boolean,
        name: String?,
    ): Boolean {
        if (isDefault || !isActiveState) return false
        // OEM tablets (e.g. ZUI/OneUI) and Play Services can keep private internal displays alive;
        // only block a private display when its name indicates casting, mirroring, or capture.
        if (isPrivate) return isCaptureDisplayName(name)
        return isPresentation || !isSecure
    }

    fun classifyAccessibilityService(
        sdkInt: Int,
        isSystem: Boolean,
        isDeclaredTool: Boolean,
        packageName: String,
        canGestures: Boolean,
        canRead: Boolean,
        canScreenshot: Boolean,
    ): AccessibilityVerdict {
        if (isSystem) return AccessibilityVerdict.ALLOW
        if (!canGestures && !canRead && !canScreenshot) return AccessibilityVerdict.ALLOW
        if (packageName.lowercase(Locale.ROOT) in KNOWN_ASSISTIVE_PACKAGES) {
            return if (canGestures || canScreenshot) AccessibilityVerdict.WARN else AccessibilityVerdict.ALLOW
        }
        return if (sdkInt >= Build.VERSION_CODES.S) {
            when {
                !isDeclaredTool -> AccessibilityVerdict.BLOCK
                canGestures || canScreenshot -> AccessibilityVerdict.WARN
                else -> AccessibilityVerdict.ALLOW
            }
        } else {
            // Android 8–11 lacks `AccessibilityServiceInfo.isAccessibilityTool`, so avoid blocking
            // read-only helpers (e.g. password managers or screen-reading utilities) while still
            // blocking services capable of injecting gestures or taking screenshots.
            if (canGestures || canScreenshot) AccessibilityVerdict.BLOCK else AccessibilityVerdict.WARN
        }
    }

    fun inspectEnvironment(
        context: Context,
        isMultiWindow: Boolean,
        isInPip: Boolean,
    ): EnvironmentSnapshot {
        val findings = ArrayList<EnvironmentFinding>()
        val now = System.currentTimeMillis()
        val appPkg = context.packageName

        if (isMultiWindow || isInPip) {
            findings.add(
                EnvironmentFinding(
                    code = "MULTI_WINDOW",
                    title = "Split-screen or PiP is active",
                    detail = "Return to full screen to continue the mock test. Use Nitepad's built-in Rough Sheet for scratch work.",
                    blocking = true,
                    action = FindingAction.NONE,
                ),
            )
        }

        if (runCatching { Debug.isDebuggerConnected() || Debug.waitingForDebugger() }.getOrDefault(false)) {
            findings.add(
                EnvironmentFinding(
                    code = "DEBUGGER_ATTACHED",
                    title = "Debugger is attached",
                    detail = "Disconnect the debugger before starting or resuming a protected mock test.",
                    blocking = true,
                    action = FindingAction.DEV_SETTINGS,
                ),
            )
        }

        runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager ?: return@runCatching
            for (d in dm.displays) {
                val activeState = d.state == Display.STATE_ON ||
                    d.state == Display.STATE_DOZE ||
                    d.state == Display.STATE_DOZE_SUSPEND ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && d.state == Display.STATE_ON_SUSPEND)
                val flags = d.flags
                val suspicious = shouldFlagDisplay(
                    isDefault = d.displayId == Display.DEFAULT_DISPLAY,
                    isActiveState = activeState,
                    isPresentation = (flags and Display.FLAG_PRESENTATION) != 0,
                    isPrivate = (flags and Display.FLAG_PRIVATE) != 0,
                    isSecure = (flags and Display.FLAG_SECURE) != 0,
                    name = d.name,
                )
                if (suspicious) {
                    val label = d.name?.takeIf { it.isNotBlank() } ?: "Display #${d.displayId}"
                    findings.add(
                        EnvironmentFinding(
                            code = "VIRTUAL_DISPLAY",
                            title = "External or capture display active",
                            detail = "Disconnect screen casting, recording, or mirror display ($label) to continue.",
                            blocking = true,
                            action = FindingAction.DISPLAY_SETTINGS,
                        ),
                    )
                    break
                }
            }
        }

        runCatching {
            val am = context.getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return@runCatching
            val enabled = am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            val pm = context.packageManager
            val blockingNames = LinkedHashSet<String>()
            val warnNames = LinkedHashSet<String>()
            for (info in enabled) {
                val svcInfo = info.resolveInfo?.serviceInfo ?: continue
                if (svcInfo.packageName == appPkg) continue
                val appFlags = svcInfo.applicationInfo?.flags ?: 0
                val isSystem = (appFlags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0
                val caps = info.capabilities
                val canGestures = (caps and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) != 0
                val canRead = (caps and AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT) != 0
                val canScreenshot = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    (caps and AccessibilityServiceInfo.CAPABILITY_CAN_TAKE_SCREENSHOT) != 0
                val isDeclaredTool = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && info.isAccessibilityTool
                val verdict = classifyAccessibilityService(
                    sdkInt = Build.VERSION.SDK_INT,
                    isSystem = isSystem,
                    isDeclaredTool = isDeclaredTool,
                    packageName = svcInfo.packageName,
                    canGestures = canGestures,
                    canRead = canRead,
                    canScreenshot = canScreenshot,
                )
                if (verdict == AccessibilityVerdict.ALLOW) continue
                val label = runCatching { svcInfo.loadLabel(pm)?.toString() }.getOrNull()
                    ?.takeIf { it.isNotBlank() } ?: svcInfo.packageName
                if (verdict == AccessibilityVerdict.BLOCK) {
                    blockingNames.add(label)
                } else {
                    warnNames.add(label)
                }
            }
            if (blockingNames.isNotEmpty()) {
                val preview = blockingNames.take(3).joinToString(", ")
                findings.add(
                    EnvironmentFinding(
                        code = "AUTOMATION_SERVICE",
                        title = "Automation accessibility service active",
                        detail = "Turn off non-accessibility automation service(s) in Settings: $preview.",
                        blocking = true,
                        action = FindingAction.ACCESSIBILITY_SETTINGS,
                    ),
                )
            }
            if (warnNames.isNotEmpty()) {
                val preview = warnNames.take(3).joinToString(", ")
                findings.add(
                    EnvironmentFinding(
                        code = "ACCESSIBILITY_TOOL",
                        title = "Third-party accessibility tool enabled",
                        detail = "Noted on the attempt's integrity receipt: $preview.",
                        blocking = false,
                        action = FindingAction.ACCESSIBILITY_SETTINGS,
                    ),
                )
            }
        }

        val adbOn = runCatching {
            val cr = context.contentResolver
            Settings.Global.getInt(cr, Settings.Global.ADB_ENABLED, 0) == 1 ||
                Settings.Global.getInt(cr, "adb_wifi_enabled", 0) == 1
        }.getOrDefault(false)
        if (adbOn) {
            findings.add(
                EnvironmentFinding(
                    code = "ADB_ENABLED",
                    title = "USB / wireless debugging is on",
                    detail = "Recorded on your integrity receipt. Synthetic ADB taps remain blocked during exams.",
                    blocking = false,
                    action = FindingAction.DEV_SETTINGS,
                ),
            )
        }

        if (isProbablyEmulator()) {
            findings.add(
                EnvironmentFinding(
                    code = "EMULATOR_DETECTED",
                    title = "Emulator detected",
                    detail = "This test is running inside an emulated Android device and will be noted on the integrity receipt.",
                    blocking = false,
                    action = FindingAction.NONE,
                ),
            )
        }

        return EnvironmentSnapshot(findings = findings, checkedAtMs = now)
    }

    fun isProbablyEmulator(): Boolean {
        val fp = Build.FINGERPRINT.orEmpty().lowercase(Locale.US)
        val model = Build.MODEL.orEmpty().lowercase(Locale.US)
        val mfr = Build.MANUFACTURER.orEmpty().lowercase(Locale.US)
        val hw = Build.HARDWARE.orEmpty().lowercase(Locale.US)
        val product = Build.PRODUCT.orEmpty().lowercase(Locale.US)
        return fp.startsWith("generic") ||
            fp.startsWith("unknown") ||
            "google_sdk" in model ||
            "emulator" in model ||
            "android sdk built for x86" in model ||
            "genymotion" in mfr ||
            hw == "goldfish" ||
            hw == "ranchu" ||
            product == "sdk_gphone" ||
            product == "google_sdk" ||
            product == "vbox86p"
    }

    fun inspectTouch(ev: MotionEvent): TouchVerdict {
        val flags = ev.flags
        val obscured = (flags and MotionEvent.FLAG_WINDOW_IS_OBSCURED) != 0 ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && (flags and MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED) != 0)
        if (obscured) return TouchVerdict.OBSCURED

        val action = ev.actionMasked
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            val isVirtual = ev.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD || ev.deviceId < 0
            if (isVirtual && runCatching { InputDevice.getDevice(ev.deviceId) }.getOrNull() == null) {
                val tool = if (ev.pointerCount > 0) ev.getToolType(0) else MotionEvent.TOOL_TYPE_UNKNOWN
                if (tool != MotionEvent.TOOL_TYPE_STYLUS &&
                    tool != MotionEvent.TOOL_TYPE_ERASER &&
                    tool != MotionEvent.TOOL_TYPE_MOUSE
                ) {
                    return TouchVerdict.SYNTHETIC
                }
            }
        }
        return TouchVerdict.OK
    }

    fun blockedExamKeyReason(event: KeyEvent): String? {
        val code = event.keyCode
        if (code == KeyEvent.KEYCODE_SYSRQ) return "Screenshot key"
        if (code == KeyEvent.KEYCODE_ASSIST || code == KeyEvent.KEYCODE_VOICE_ASSIST) return "Assistant key"
        if (code == KeyEvent.KEYCODE_SEARCH) return "Search key"
        if (code == KeyEvent.KEYCODE_F12) return "Developer tools key"
        if (event.isCtrlPressed || event.isMetaPressed) {
            return when (code) {
                KeyEvent.KEYCODE_C -> "Copy shortcut (Ctrl+C)"
                KeyEvent.KEYCODE_X -> "Cut shortcut (Ctrl+X)"
                KeyEvent.KEYCODE_A -> "Select-all shortcut (Ctrl+A)"
                KeyEvent.KEYCODE_V -> "Paste shortcut (Ctrl+V)"
                KeyEvent.KEYCODE_S -> "Save shortcut (Ctrl+S)"
                KeyEvent.KEYCODE_P -> "Print shortcut (Ctrl+P)"
                KeyEvent.KEYCODE_U -> "View-source shortcut (Ctrl+U)"
                KeyEvent.KEYCODE_F -> "Find shortcut (Ctrl+F)"
                KeyEvent.KEYCODE_I, KeyEvent.KEYCODE_J -> "Inspect shortcut"
                else -> null
            }
        }
        return null
    }

    fun applyWebViewProtection(webView: WebView, locked: Boolean) {
        if (locked) {
            runCatching { WebView.setWebContentsDebuggingEnabled(false) }
        }
        webView.filterTouchesWhenObscured = locked
        webView.isLongClickable = !locked
        webView.isHapticFeedbackEnabled = !locked
        webView.setOnLongClickListener(if (locked) View.OnLongClickListener { true } else null)
        webView.setOnDragListener(if (locked) View.OnDragListener { _, _ -> true } else null)
        webView.importantForAutofill = if (locked) {
            View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        } else {
            View.IMPORTANT_FOR_AUTOFILL_AUTO
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            webView.importantForContentCapture = if (locked) {
                View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
            } else {
                View.IMPORTANT_FOR_CONTENT_CAPTURE_AUTO
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            webView.setAccessibilityDataSensitive(
                if (locked) View.ACCESSIBILITY_DATA_SENSITIVE_YES else View.ACCESSIBILITY_DATA_SENSITIVE_AUTO,
            )
        }
    }

    fun openFindingSettings(context: Context, action: FindingAction) {
        val intentAction = when (action) {
            FindingAction.ACCESSIBILITY_SETTINGS -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            FindingAction.DISPLAY_SETTINGS -> Settings.ACTION_CAST_SETTINGS
            FindingAction.DEV_SETTINGS -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
            FindingAction.NONE -> return
        }
        val intent = Intent(intentAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(intent) }.isFailure) {
            runCatching {
                context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
}
