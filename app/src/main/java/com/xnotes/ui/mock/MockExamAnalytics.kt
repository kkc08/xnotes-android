package com.xnotes.ui.mock

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure-Kotlin post-mock analytics engine: overall performance diagnosis, negative-marking and
 * pacing stats, chronological comparison against previous mocks of the same exam, and adaptive
 * subject-priority calculation (including priority-increase detection and study-time split).
 */

enum class PriorityLevel(val label: String, val shortLabel: String, val rank: Int) {
    HIGH("High priority", "High", 2),
    MEDIUM("Medium priority", "Medium", 1),
    LOW("Maintain", "Maintain", 0),
}

enum class PriorityShift(val label: String) {
    INCREASED("Priority increased"),
    DECREASED("Priority eased"),
    UNCHANGED("Unchanged"),
    NEW("Baseline"),
}

enum class InsightTone { POSITIVE, WARNING, ACTION, NEUTRAL }

data class PerformanceInsight(
    val title: String,
    val detail: String,
    val tone: InsightTone,
)

data class SubjectAnalysis(
    val subject: JeeSubject,
    val stats: BucketStats,
    val scorePct: Double,
    val attemptPct: Double,
    val negativeMarksLost: Int,
    val grossPositiveMarks: Int,
    val avgSecondsPerAttempt: Int,
    val avgSecondsCorrect: Int?,
    val avgSecondsWrong: Int?,
    val deltaPctVsPrev: Double?,
    val deltaMarksVsPrev: Int?,
    val deltaAccVsPrev: Double?,
    val priority: PriorityLevel,
    val previousPriority: PriorityLevel?,
    val priorityShift: PriorityShift,
    val priorityScore: Double,
    val studySharePct: Int,
    val statusLabel: String,
    val reason: String,
    val weakChapters: List<BucketStats>,
    val weakChapterKeys: Set<String>,
)

data class MockTrendPoint(
    val attemptId: String,
    val title: String,
    val shortLabel: String,
    val timestampMs: Long,
    val marks: Int,
    val maxMarks: Int,
    val scorePct: Double,
    val accuracyPct: Double?,
    val attempted: Int,
    val total: Int,
    val deltaPctFromPrior: Double?,
    val isCurrent: Boolean,
    val subjectPct: Map<JeeSubject, Double>,
)

data class PreviousComparison(
    val priorCount: Int,
    val previousTitle: String?,
    val previousMarks: Int?,
    val previousMaxMarks: Int?,
    val previousScorePct: Double?,
    val previousAccuracyPct: Double?,
    val deltaScorePctVsPrev: Double?,
    val deltaMarksVsPrev: Int?,
    val deltaAccuracyVsPrev: Double?,
    val averageScorePct: Double?,
    val deltaScorePctVsAvg: Double?,
    val bestScorePct: Double?,
    val isNewBest: Boolean,
    val streakImproving: Int,
    val trend: List<MockTrendPoint>,
)

data class StudyPriorityPlan(
    val exam: JeeExam,
    val basedOnTitle: String,
    val mockCount: Int,
    val subjects: List<SubjectAnalysis>,
    val raisedSubjects: List<SubjectAnalysis>,
    val recommendedChapterKeys: Set<String>,
)

data class MockAnalytics(
    val attempt: MockAttempt,
    val report: AttemptReport,
    val performanceBand: String,
    val bandSummary: String,
    val negativeMarksLost: Int,
    val grossPositiveMarks: Int,
    val attemptRatePct: Double,
    val avgSecondsPerAttempt: Int,
    val avgSecondsCorrect: Int?,
    val avgSecondsWrong: Int?,
    val strongestSubject: JeeSubject?,
    val weakestSubject: JeeSubject?,
    val comparison: PreviousComparison,
    val subjects: List<SubjectAnalysis>,
    val byDifficulty: List<BucketStats>,
    val insights: List<PerformanceInsight>,
    val recommendedFocusKeys: Set<String>,
    val raisedPriorities: List<SubjectAnalysis>,
)

object MockExamAnalytics {

    private const val MAX_TREND_POINTS = 8

    fun targetPctFor(exam: JeeExam): Double = if (exam == JeeExam.MAIN) 75.0 else 50.0

    /**
     * Evaluates [attempt] against strictly earlier submitted mocks of the same exam in [history].
     * Viewing an older mock from history cleanly excludes newer attempts from its comparison.
     */
    fun analyze(
        attempt: MockAttempt,
        history: List<MockAttempt>,
        precomputedReport: AttemptReport? = null,
    ): MockAnalytics {
        val report = precomputedReport ?: MockExamEngine.evaluate(attempt)
        val curTs = effectiveTimestamp(attempt)

        val priorSameExam = history
            .asSequence()
            .filter { it.attemptId != attempt.attemptId && it.exam == attempt.exam && it.phase == AttemptPhase.SUBMITTED && it.questions.isNotEmpty() }
            .filter { effectiveTimestamp(it) <= curTs }
            .sortedBy { effectiveTimestamp(it) }
            .map { it to MockExamEngine.evaluate(it) }
            .toList()

        val negativeLost = report.byQuestion.filter { it.marks < 0 }.sumOf { -it.marks }
        val grossPos = report.byQuestion.filter { it.marks > 0 }.sumOf { it.marks }
        val attemptRate = if (report.totalMaxAttempt <= 0) 0.0
        else (report.attempted * 100.0 / report.totalMaxAttempt).coerceAtMost(100.0)

        val avgAttempt = if (report.attempted <= 0) 0 else report.totalSpentSeconds / report.attempted
        val correctQs = report.byQuestion.filter { it.outcome == GradeOutcome.CORRECT }
        val wrongQs = report.byQuestion.filter { it.outcome == GradeOutcome.WRONG }
        val avgCorrect = correctQs.takeIf { it.isNotEmpty() }?.let { it.sumOf { q -> q.question.spentSeconds } / it.size }
        val avgWrong = wrongQs.takeIf { it.isNotEmpty() }?.let { it.sumOf { q -> q.question.spentSeconds } / it.size }

        val (band, bandSummary) = classifyBand(attempt.exam, report.scorePct, report.accuracyPct)
        val comparison = buildComparison(attempt, report, priorSameExam)

        // Compute previous priority levels per subject from the most recent prior mock that had it.
        val prevPriorityBySubj = computePreviousSubjectPriorities(attempt.exam, priorSameExam)
        val subjects = buildSubjectAnalyses(attempt, report, priorSameExam, prevPriorityBySubj)

        val byPctDesc = subjects.sortedByDescending { it.scorePct }
        val strongest = byPctDesc.firstOrNull()?.takeIf { subjects.size > 1 }?.subject
        val weakest = byPctDesc.lastOrNull()?.takeIf { subjects.size > 1 }?.subject
        val raised = subjects.filter { it.priorityShift == PriorityShift.INCREASED }

        val recommendedKeys = LinkedHashSet<String>()
        for (sa in subjects) {
            if (sa.priority == PriorityLevel.HIGH || sa.priorityShift == PriorityShift.INCREASED) {
                recommendedKeys.addAll(sa.weakChapterKeys.take(3))
            }
        }
        if (recommendedKeys.isEmpty()) {
            for (sa in subjects) {
                recommendedKeys.addAll(sa.weakChapterKeys.take(2))
                if (recommendedKeys.size >= 6) break
            }
        }
        val cappedKeys = recommendedKeys.take(6).toSet()

        val insights = buildInsights(
            attempt = attempt,
            report = report,
            negativeLost = negativeLost,
            grossPos = grossPos,
            attemptRate = attemptRate,
            avgCorrect = avgCorrect,
            avgWrong = avgWrong,
            comparison = comparison,
            subjects = subjects,
            raised = raised,
        )

        val byDifficulty = listOf(1, 2, 3).mapNotNull { tier ->
            val list = report.byQuestion.filter { it.question.difficultyTier == tier }
            if (list.isEmpty()) return@mapNotNull null
            BucketStats(
                key = tier.toString(),
                label = difficultyTierLabel(tier),
                total = list.size,
                maxAttempt = list.size,
                attempted = list.count { it.outcome != GradeOutcome.UNATTEMPTED },
                correct = list.count { it.outcome == GradeOutcome.CORRECT },
                partial = list.count { it.outcome == GradeOutcome.PARTIAL },
                wrong = list.count { it.outcome == GradeOutcome.WRONG },
                unattempted = list.count { it.outcome == GradeOutcome.UNATTEMPTED },
                pendingKey = list.count { it.outcome == GradeOutcome.PENDING_KEY },
                marks = list.sumOf { it.marks },
                maxMarks = list.sumOf { it.maxMarks },
                spentSeconds = list.sumOf { it.question.spentSeconds },
            )
        }

        return MockAnalytics(
            attempt = attempt,
            report = report,
            performanceBand = band,
            bandSummary = bandSummary,
            negativeMarksLost = negativeLost,
            grossPositiveMarks = grossPos,
            attemptRatePct = attemptRate,
            avgSecondsPerAttempt = avgAttempt,
            avgSecondsCorrect = avgCorrect,
            avgSecondsWrong = avgWrong,
            strongestSubject = strongest,
            weakestSubject = weakest,
            comparison = comparison,
            subjects = subjects,
            byDifficulty = byDifficulty,
            insights = insights,
            recommendedFocusKeys = cappedKeys,
            raisedPriorities = raised,
        )
    }

    /** Returns the latest adaptive subject-priority plan for [exam] from completed [history], if any. */
    fun computeLatestPriorityPlan(exam: JeeExam, history: List<MockAttempt>): StudyPriorityPlan? {
        val submitted = history
            .filter { it.exam == exam && it.phase == AttemptPhase.SUBMITTED && it.questions.isNotEmpty() }
            .sortedByDescending { effectiveTimestamp(it) }
        val latest = submitted.firstOrNull() ?: return null
        val analysis = analyze(latest, submitted)
        return StudyPriorityPlan(
            exam = exam,
            basedOnTitle = latest.title,
            mockCount = submitted.size,
            subjects = analysis.subjects,
            raisedSubjects = analysis.raisedPriorities,
            recommendedChapterKeys = analysis.recommendedFocusKeys,
        )
    }

    private fun effectiveTimestamp(a: MockAttempt): Long = a.submittedAtMs ?: a.createdAtMs

    private fun classifyBand(exam: JeeExam, scorePct: Double, accuracyPct: Double?): Pair<String, String> {
        val accText = accuracyPct?.let { String.format(Locale.US, "%.0f%% accuracy", it) } ?: "ungraded so far"
        return if (exam == JeeExam.MAIN) {
            when {
                scorePct >= 85.0 -> "Top Tier" to "Outstanding score ($accText). Focus on eliminating minor slips and keeping speed sharp."
                scorePct >= 70.0 -> "Strong" to "Strong command ($accText). Tightening your lowest subject will unlock the next tier."
                scorePct >= 50.0 -> "Solid Progress" to "Good footing ($accText). Cut negative marking and revisit weak high-weightage chapters."
                scorePct >= 30.0 -> "Building Up" to "Core ideas are taking shape ($accText). Prioritize accuracy on familiar chapters before raising attempts."
                else -> "Needs Revision" to "Heavy concept or accuracy gaps ($accText). Drill targeted chapter-wise mocks first."
            }
        } else {
            when {
                scorePct >= 65.0 -> "Top Tier" to "Outstanding JEE Advanced score ($accText). Keep multi-correct discipline and speed steady."
                scorePct >= 48.0 -> "Strong" to "Strong Advanced performance ($accText). Protect partial credit and push your weakest subject."
                scorePct >= 32.0 -> "Solid Progress" to "Solid footing ($accText). Avoid guessing on negative-marked multi-correct questions."
                scorePct >= 18.0 -> "Building Up" to "Fundamentals are developing ($accText). Focus on Single MCQ and no-negative NAT accuracy."
                else -> "Needs Revision" to "Early stage ($accText). Build depth with smaller chapter-wise JEE Advanced drills."
            }
        }
    }

    private fun buildComparison(
        attempt: MockAttempt,
        report: AttemptReport,
        prior: List<Pair<MockAttempt, AttemptReport>>,
    ): PreviousComparison {
        val combined = prior + (attempt to report)
        val trend = ArrayList<MockTrendPoint>(minOf(combined.size, MAX_TREND_POINTS))
        val sliceStart = (combined.size - MAX_TREND_POINTS).coerceAtLeast(0)
        for (i in sliceStart until combined.size) {
            val (att, rep) = combined[i]
            val prevRep = if (i > 0) combined[i - 1].second else null
            val subjMap = LinkedHashMap<JeeSubject, Double>()
            for (sb in rep.bySubject) {
                val subj = JeeSubject.entries.firstOrNull { it.id == sb.key } ?: continue
                subjMap[subj] = if (sb.maxMarks <= 0) 0.0 else sb.marks * 100.0 / sb.maxMarks
            }
            val shortLbl = if (i == combined.lastIndex) "Now" else "M${i + 1}"
            trend.add(
                MockTrendPoint(
                    attemptId = att.attemptId,
                    title = att.title,
                    shortLabel = shortLbl,
                    timestampMs = effectiveTimestamp(att),
                    marks = rep.totalMarks,
                    maxMarks = rep.maxMarks,
                    scorePct = rep.scorePct,
                    accuracyPct = rep.accuracyPct,
                    attempted = rep.attempted,
                    total = rep.totalQuestions,
                    deltaPctFromPrior = prevRep?.let { rep.scorePct - it.scorePct },
                    isCurrent = i == combined.lastIndex,
                    subjectPct = subjMap,
                ),
            )
        }

        if (prior.isEmpty()) {
            return PreviousComparison(
                priorCount = 0,
                previousTitle = null,
                previousMarks = null,
                previousMaxMarks = null,
                previousScorePct = null,
                previousAccuracyPct = null,
                deltaScorePctVsPrev = null,
                deltaMarksVsPrev = null,
                deltaAccuracyVsPrev = null,
                averageScorePct = null,
                deltaScorePctVsAvg = null,
                bestScorePct = report.scorePct,
                isNewBest = false,
                streakImproving = 0,
                trend = trend,
            )
        }

        val (prevAtt, prevRep) = prior.last()
        val avgPct = prior.map { it.second.scorePct }.average()
        val priorBest = prior.maxOf { it.second.scorePct }
        val isNewBest = report.scorePct > priorBest + 0.05
        var streak = 0
        for (i in combined.lastIndex downTo 1) {
            if (combined[i].second.scorePct > combined[i - 1].second.scorePct + 0.05) streak++
            else break
        }
        val curAcc = report.accuracyPct
        val prevAcc = prevRep.accuracyPct
        val deltaAcc = if (curAcc != null && prevAcc != null) curAcc - prevAcc else null

        return PreviousComparison(
            priorCount = prior.size,
            previousTitle = prevAtt.title,
            previousMarks = prevRep.totalMarks,
            previousMaxMarks = prevRep.maxMarks,
            previousScorePct = prevRep.scorePct,
            previousAccuracyPct = prevRep.accuracyPct,
            deltaScorePctVsPrev = report.scorePct - prevRep.scorePct,
            deltaMarksVsPrev = report.totalMarks - prevRep.totalMarks,
            deltaAccuracyVsPrev = deltaAcc,
            averageScorePct = avgPct,
            deltaScorePctVsAvg = report.scorePct - avgPct,
            bestScorePct = maxOf(priorBest, report.scorePct),
            isNewBest = isNewBest,
            streakImproving = streak,
            trend = trend,
        )
    }

    private fun computePreviousSubjectPriorities(
        exam: JeeExam,
        prior: List<Pair<MockAttempt, AttemptReport>>,
    ): Map<JeeSubject, PriorityLevel> {
        val result = LinkedHashMap<JeeSubject, PriorityLevel>()
        if (prior.isEmpty()) return result
        val target = targetPctFor(exam)
        for (subj in JeeSubject.entries) {
            val idx = prior.indexOfLast { (_, rep) -> rep.bySubject.any { it.key == subj.id } }
            if (idx < 0) continue
            val (_, rep) = prior[idx]
            val earlier = prior.subList(0, idx)
            val scores = rep.bySubject.mapNotNull { sb ->
                val s = JeeSubject.entries.firstOrNull { it.id == sb.key } ?: return@mapNotNull null
                val pct = if (sb.maxMarks <= 0) 0.0 else sb.marks * 100.0 / sb.maxMarks
                val prevSubj = earlier.lastOrNull { (_, r) -> r.bySubject.any { it.key == s.id } }
                    ?.second?.bySubject?.firstOrNull { it.key == s.id }
                val prevPct = prevSubj?.let { if (it.maxMarks <= 0) 0.0 else it.marks * 100.0 / it.maxMarks }
                val neg = rep.byQuestion.filter { it.question.subject == s && it.marks < 0 }.sumOf { -it.marks }
                Triple(s, pct, rawPriorityScore(target, pct, sb.accuracyPct, neg, sb.maxMarks, prevPct?.let { pct - it }))
            }
            val map = assignPriorityLevels(target, scores, emptyMap())
            map[subj]?.let { result[subj] = it }
        }
        return result
    }

    private fun buildSubjectAnalyses(
        attempt: MockAttempt,
        report: AttemptReport,
        prior: List<Pair<MockAttempt, AttemptReport>>,
        prevPriorities: Map<JeeSubject, PriorityLevel>,
    ): List<SubjectAnalysis> {
        if (report.bySubject.isEmpty()) return emptyList()
        val target = targetPctFor(attempt.exam)
        val isRealChapterMock = attempt.questions.any { ':' !in it.id }

        data class Raw(
            val subj: JeeSubject,
            val stats: BucketStats,
            val scorePct: Double,
            val attemptPct: Double,
            val negLost: Int,
            val grossPos: Int,
            val avgAtt: Int,
            val avgOk: Int?,
            val avgBad: Int?,
            val dPct: Double?,
            val dMarks: Int?,
            val dAcc: Double?,
            val pScore: Double,
        )

        val raws = report.bySubject.mapNotNull { sb ->
            val subj = JeeSubject.entries.firstOrNull { it.id == sb.key } ?: return@mapNotNull null
            val pct = if (sb.maxMarks <= 0) 0.0 else sb.marks * 100.0 / sb.maxMarks
            val attPct = if (sb.maxAttempt <= 0) 0.0 else (sb.attempted * 100.0 / sb.maxAttempt).coerceAtMost(100.0)
            val qs = report.byQuestion.filter { it.question.subject == subj }
            val neg = qs.filter { it.marks < 0 }.sumOf { -it.marks }
            val pos = qs.filter { it.marks > 0 }.sumOf { it.marks }
            val avgAtt = if (sb.attempted <= 0) 0 else sb.spentSeconds / sb.attempted
            val ok = qs.filter { it.outcome == GradeOutcome.CORRECT }
            val bad = qs.filter { it.outcome == GradeOutcome.WRONG }
            val avgOk = ok.takeIf { it.isNotEmpty() }?.let { it.sumOf { q -> q.question.spentSeconds } / it.size }
            val avgBad = bad.takeIf { it.isNotEmpty() }?.let { it.sumOf { q -> q.question.spentSeconds } / it.size }

            val prevSb = prior.lastOrNull { (_, r) -> r.bySubject.any { it.key == subj.id } }
                ?.second?.bySubject?.firstOrNull { it.key == subj.id }
            val dPct = prevSb?.let {
                val pp = if (it.maxMarks <= 0) 0.0 else it.marks * 100.0 / it.maxMarks
                pct - pp
            }
            val dMarks = prevSb?.let { sb.marks - it.marks }
            val curSbAcc = sb.accuracyPct
            val prevSbAcc = prevSb?.accuracyPct
            val dAcc = if (curSbAcc != null && prevSbAcc != null) curSbAcc - prevSbAcc else null
            val pScore = rawPriorityScore(target, pct, sb.accuracyPct, neg, sb.maxMarks, dPct)
            Raw(subj, sb, pct, attPct, neg, pos, avgAtt, avgOk, avgBad, dPct, dMarks, dAcc, pScore)
        }

        val deltaMap = raws.associate { it.subj to it.dPct }
        val levelMap = assignPriorityLevels(target, raws.map { Triple(it.subj, it.scorePct, it.pScore) }, deltaMap)
        val shareMap = allocateShares(raws.associate { it.subj to it.pScore })

        return raws.map { r ->
            val level = levelMap[r.subj] ?: PriorityLevel.MEDIUM
            val prevLevel = prevPriorities[r.subj]
            val shift = when {
                prevLevel == null -> PriorityShift.NEW
                level.rank > prevLevel.rank -> PriorityShift.INCREASED
                level.rank < prevLevel.rank -> PriorityShift.DECREASED
                else -> PriorityShift.UNCHANGED
            }
            val weakCh = if (isRealChapterMock) {
                report.byChapter
                    .filter { it.key.startsWith("${r.subj.id}/") && (it.wrong > 0 || it.marks < it.maxMarks) }
                    .take(4)
            } else emptyList()
            val weakKeys = weakCh
                .map { "${attempt.exam.id}/${it.key}" }
                .filter { MockSyllabus.chapterByKey(it) != null }
                .toSet()

            val status = when {
                r.scorePct >= target + 5.0 -> "Strength"
                r.scorePct >= target * 0.8 -> "On track"
                r.scorePct >= target * 0.55 -> "Needs work"
                else -> "Weak spot"
            }
            val reason = buildSubjectReason(r.scorePct, target, r.stats.accuracyPct, r.negLost, r.dPct, shift, level)
            SubjectAnalysis(
                subject = r.subj,
                stats = r.stats,
                scorePct = r.scorePct,
                attemptPct = r.attemptPct,
                negativeMarksLost = r.negLost,
                grossPositiveMarks = r.grossPos,
                avgSecondsPerAttempt = r.avgAtt,
                avgSecondsCorrect = r.avgOk,
                avgSecondsWrong = r.avgBad,
                deltaPctVsPrev = r.dPct,
                deltaMarksVsPrev = r.dMarks,
                deltaAccVsPrev = r.dAcc,
                priority = level,
                previousPriority = prevLevel,
                priorityShift = shift,
                priorityScore = r.pScore,
                studySharePct = shareMap[r.subj] ?: 0,
                statusLabel = status,
                reason = reason,
                weakChapters = weakCh,
                weakChapterKeys = weakKeys,
            )
        }.sortedWith(
            compareByDescending<SubjectAnalysis> { it.priority.rank }
                .thenByDescending { it.priorityScore }
                .thenBy { it.subject.ordinal },
        )
    }

    private fun rawPriorityScore(
        targetPct: Double,
        scorePct: Double,
        accuracyPct: Double?,
        negLost: Int,
        maxMarks: Int,
        deltaPctVsPrev: Double?,
    ): Double {
        val deficit = (targetPct - scorePct).coerceIn(-15.0, 80.0)
        val acc = accuracyPct ?: scorePct
        val accPenalty = (80.0 - acc).coerceAtLeast(0.0) * 0.45
        val negPenalty = (negLost.toDouble() / maxMarks.coerceAtLeast(1)) * 60.0
        val dropPenalty = if (deltaPctVsPrev != null && deltaPctVsPrev < -2.0) {
            (-deltaPctVsPrev).coerceAtMost(25.0) * 0.8
        } else 0.0
        return (deficit + accPenalty + negPenalty + dropPenalty + 12.0).coerceAtLeast(5.0)
    }

    private fun assignPriorityLevels(
        targetPct: Double,
        entries: List<Triple<JeeSubject, Double, Double>>,
        deltas: Map<JeeSubject, Double?>,
    ): Map<JeeSubject, PriorityLevel> {
        val out = LinkedHashMap<JeeSubject, PriorityLevel>()
        if (entries.isEmpty()) return out
        if (entries.size == 1) {
            val (s, pct, _) = entries.first()
            val d = deltas[s]
            out[s] = when {
                pct < targetPct * 0.65 || (d != null && d <= -8.0 && pct < targetPct) -> PriorityLevel.HIGH
                pct < targetPct -> PriorityLevel.MEDIUM
                else -> PriorityLevel.LOW
            }
            return out
        }
        val sorted = entries.sortedByDescending { it.third }
        val maxPct = entries.maxOf { it.second }
        sorted.forEachIndexed { rankIdx, (subj, pct, _) ->
            val d = deltas[subj]
            val gapFromBest = maxPct - pct
            val level = when {
                rankIdx == 0 && (pct < targetPct + 5.0 || gapFromBest >= 10.0) -> PriorityLevel.HIGH
                pct < targetPct * 0.6 -> PriorityLevel.HIGH
                d != null && d <= -6.0 && pct < targetPct -> PriorityLevel.HIGH
                pct < targetPct * 0.92 || gapFromBest >= 8.0 -> PriorityLevel.MEDIUM
                else -> PriorityLevel.LOW
            }
            out[subj] = level
        }
        return out
    }

    /** Allocates integer percentages summing strictly to 100 using the largest-remainder method. */
    private fun allocateShares(weights: Map<JeeSubject, Double>): Map<JeeSubject, Int> {
        val out = LinkedHashMap<JeeSubject, Int>()
        if (weights.isEmpty()) return out
        val total = weights.values.sum().coerceAtLeast(1e-6)
        val exact = weights.entries.map { (k, v) -> k to (v * 100.0 / total) }
        val floors = exact.map { (k, e) -> k to e.toInt() }.toMap(LinkedHashMap())
        var rem = 100 - floors.values.sum()
        val remainders = exact.sortedWith(
            compareByDescending<Pair<JeeSubject, Double>> { it.second - it.second.toInt() }
                .thenBy { it.first.ordinal },
        )
        for ((k, _) in remainders) {
            if (rem <= 0) break
            floors[k] = (floors[k] ?: 0) + 1
            rem--
        }
        out.putAll(floors)
        return out
    }

    private fun buildSubjectReason(
        scorePct: Double,
        targetPct: Double,
        accuracyPct: Double?,
        negLost: Int,
        deltaPct: Double?,
        shift: PriorityShift,
        level: PriorityLevel,
    ): String {
        val parts = ArrayList<String>(3)
        if (shift == PriorityShift.INCREASED) parts.add("moved up to ${level.label.lowercase(Locale.US)}")
        else if (shift == PriorityShift.DECREASED) parts.add("improved vs previous mock")
        if (deltaPct != null && abs(deltaPct) >= 1.5) {
            parts.add(String.format(Locale.US, "%+.1f%% vs last mock", deltaPct))
        }
        if (negLost >= 4) parts.add("lost $negLost marks to wrong answers")
        if (accuracyPct != null && accuracyPct < 70.0 && parts.size < 3) {
            parts.add(String.format(Locale.US, "%.0f%% accuracy", accuracyPct))
        }
        if (parts.isEmpty()) {
            parts.add(
                if (scorePct >= targetPct) "holding above the ${targetPct.roundToInt()}% target"
                else String.format(Locale.US, "%.1f%% below the %.0f%% target", targetPct - scorePct, targetPct),
            )
        }
        return parts.joinToString(" · ").replaceFirstChar { it.uppercase(Locale.US) } + "."
    }

    private fun buildInsights(
        attempt: MockAttempt,
        report: AttemptReport,
        negativeLost: Int,
        grossPos: Int,
        attemptRate: Double,
        avgCorrect: Int?,
        avgWrong: Int?,
        comparison: PreviousComparison,
        subjects: List<SubjectAnalysis>,
        raised: List<SubjectAnalysis>,
    ): List<PerformanceInsight> {
        val list = ArrayList<PerformanceInsight>(5)

        if (raised.isNotEmpty()) {
            val names = raised.joinToString(" & ") { it.subject.label }
            val top = raised.first()
            list.add(
                PerformanceInsight(
                    title = "Priority increased for $names",
                    detail = "${top.subject.label} moved from ${top.previousPriority?.shortLabel ?: "previous"} to ${top.priority.shortLabel} (${top.reason.trimEnd('.')}). Allocate ${top.studySharePct}% of your revision here next.",
                    tone = InsightTone.ACTION,
                ),
            )
        }

        if (comparison.priorCount == 0) {
            list.add(
                PerformanceInsight(
                    title = "Baseline mock recorded",
                    detail = "Take a second ${attempt.exam.label} mock to unlock score-trend deltas and automatic priority-shift tracking.",
                    tone = InsightTone.NEUTRAL,
                ),
            )
        } else {
            val dp = comparison.deltaScorePctVsPrev ?: 0.0
            val dm = comparison.deltaMarksVsPrev ?: 0
            val tone = when {
                comparison.isNewBest || dp >= 2.0 -> InsightTone.POSITIVE
                dp <= -2.0 -> InsightTone.WARNING
                else -> InsightTone.NEUTRAL
            }
            val headline = when {
                comparison.isNewBest -> "New personal best (${String.format(Locale.US, "%+.1f%%", dp)} vs last)"
                dp >= 1.0 -> "Up ${String.format(Locale.US, "%+.1f%%", dp)} (${if (dm >= 0) "+$dm" else "$dm"} marks) vs last mock"
                dp <= -1.0 -> "Down ${String.format(Locale.US, "%.1f%%", abs(dp))} (${dm} marks) vs last mock"
                else -> "Steady score vs previous mock"
            }
            val avgDelta = comparison.deltaScorePctVsAvg?.let {
                String.format(Locale.US, " %+.1f%% vs your %.1f%% average across %d prior mock(s).", it, comparison.averageScorePct ?: 0.0, comparison.priorCount)
            } ?: ""
            val streak = if (comparison.streakImproving >= 2) " ${comparison.streakImproving}-mock upward streak!" else ""
            list.add(PerformanceInsight(headline, "Compared with ${comparison.previousTitle ?: "your last mock"}.$avgDelta$streak", tone))
        }

        if (negativeLost >= 4 && (negativeLost >= 8 || (grossPos > 0 && negativeLost * 100.0 / grossPos >= 10.0))) {
            list.add(
                PerformanceInsight(
                    title = "$negativeLost marks lost to negative marking",
                    detail = "You scored +$grossPos gross marks but gave back $negativeLost on ${report.wrong} wrong answer(s). Skipping uncertain guesses would have lifted your score immediately.",
                    tone = InsightTone.WARNING,
                ),
            )
        }

        if (avgCorrect != null && avgWrong != null && avgWrong >= avgCorrect + 30) {
            list.add(
                PerformanceInsight(
                    title = "Time trap on wrong questions",
                    detail = "Wrong answers averaged ${MockExamEngine.formatDurationShort(avgWrong)} vs ${MockExamEngine.formatDurationShort(avgCorrect)} on correct ones. Mark tough questions for review and move on sooner.",
                    tone = InsightTone.WARNING,
                ),
            )
        } else if (attempt.remainingSeconds > attempt.durationSeconds * 0.2 && report.unattempted > 0) {
            list.add(
                PerformanceInsight(
                    title = "${MockExamEngine.formatDurationShort(attempt.remainingSeconds)} left unused",
                    detail = "You left ${report.unattempted} question(s) unattempted with plenty of clock remaining — do a second pass on marked and skipped questions.",
                    tone = InsightTone.NEUTRAL,
                ),
            )
        } else if (attemptRate < 60.0 && (report.accuracyPct ?: 0.0) >= 80.0 && report.attempted >= 3) {
            list.add(
                PerformanceInsight(
                    title = "High accuracy — room to attempt more",
                    detail = String.format(Locale.US, "%.0f%% accuracy on %.0f%% attempt rate. Slightly faster pacing will convert your accuracy into higher marks.", report.accuracyPct ?: 0.0, attemptRate),
                    tone = InsightTone.POSITIVE,
                ),
            )
        }

        val topPriority = subjects.firstOrNull()
        val topWeakCh = topPriority?.weakChapters?.firstOrNull()
        if (topPriority != null && topWeakCh != null) {
            list.add(
                PerformanceInsight(
                    title = "Top chapter to revise: ${topWeakCh.label}",
                    detail = "${topWeakCh.marks}/${topWeakCh.maxMarks} (${topWeakCh.wrong} wrong, ${topWeakCh.unattempted} skipped) in ${topPriority.subject.label}. Tap Drill ${topPriority.subject.shortLabel} below to practice weak chapters.",
                    tone = InsightTone.ACTION,
                ),
            )
        } else if (subjects.size > 1) {
            val best = subjects.maxByOrNull { it.scorePct }
            val worst = subjects.minByOrNull { it.scorePct }
            if (best != null && worst != null && best.subject != worst.subject && best.scorePct - worst.scorePct >= 10.0) {
                list.add(
                    PerformanceInsight(
                        title = "${String.format(Locale.US, "%.0f%%", best.scorePct - worst.scorePct)} gap between ${best.subject.shortLabel} and ${worst.subject.shortLabel}",
                        detail = "${best.subject.label} leads at ${String.format(Locale.US, "%.1f%%", best.scorePct)} while ${worst.subject.label} sits at ${String.format(Locale.US, "%.1f%%", worst.scorePct)}. Shift extra hours toward ${worst.subject.label}.",
                        tone = InsightTone.ACTION,
                    ),
                )
            }
        }

        return list
    }

    /**
     * Formats a plain-text summary of [analytics] suitable for Android's share sheet (including
     * saving straight back into a Nitepad note as a revision log).
     */
    fun formatSummaryText(analytics: MockAnalytics): String {
        val a = analytics.attempt
        val r = analytics.report
        val sb = StringBuilder(512)
        sb.append(a.title).append('\n')
        sb.append(a.exam.label).append(" · ").append(a.difficulty.label)
            .append(" · ").append(analytics.performanceBand).append('\n')
        sb.append("Score: ").append(r.totalMarks).append('/').append(r.maxMarks)
            .append(" (").append(String.format(Locale.US, "%.1f%%", r.scorePct)).append(')')
        analytics.comparison.deltaMarksVsPrev?.let { dm ->
            sb.append(" [").append(formatSignedInt(dm)).append(" vs prev]")
        }
        sb.append('\n')
        val acc = r.accuracyPct?.let { String.format(Locale.US, "%.0f%%", it) } ?: "—"
        sb.append("Accuracy: ").append(acc)
            .append(" · Attempted: ").append(r.attempted).append('/').append(r.totalMaxAttempt)
            .append(" · Time: ").append(MockExamEngine.formatDurationShort(r.totalSpentSeconds))
            .append('\n')
        sb.append("Correct: ").append(r.correct)
        if (r.partial > 0) sb.append(" · Partial: ").append(r.partial)
        sb.append(" · Wrong: ").append(r.wrong)
            .append(" · Skipped: ").append(r.unattempted)
            .append(" · Earned +").append(analytics.grossPositiveMarks)
            .append(" / Lost -").append(analytics.negativeMarksLost).append('\n')
        if (a.integrity.isRecorded) {
            sb.append("Integrity: ").append(a.integrity.status.label)
                .append(" (").append(a.integrity.score).append("/100")
            if (a.integrity.shortReceipt.isNotEmpty()) {
                sb.append(" · #").append(a.integrity.shortReceipt)
            }
            sb.append(")\n")
        }

        if (analytics.subjects.isNotEmpty()) {
            sb.append("\nSubjects:\n")
            for (s in analytics.subjects.sortedBy { it.subject.ordinal }) {
                val sAcc = s.stats.accuracyPct?.let { String.format(Locale.US, "%.0f%%", it) } ?: "—"
                sb.append("- ").append(s.subject.label).append(": ")
                    .append(s.stats.marks).append('/').append(s.stats.maxMarks)
                    .append(" (acc ").append(sAcc)
                    .append(", ").append(s.stats.wrong).append(" wrong, ")
                    .append(s.priority.shortLabel).append(')').append('\n')
            }
        }
        if (analytics.byDifficulty.isNotEmpty()) {
            sb.append("\nDifficulty:\n")
            for (b in analytics.byDifficulty) {
                val dAcc = b.accuracyPct?.let { String.format(Locale.US, "%.0f%%", it) } ?: "—"
                sb.append("- ").append(b.label).append(": ")
                    .append(b.correct).append('/').append(b.gradedAttempted)
                    .append(" correct (").append(dAcc).append(')').append('\n')
            }
        }
        val weak = analytics.subjects.flatMap { it.weakChapters }.distinctBy { it.key }.take(5)
        if (weak.isNotEmpty()) {
            sb.append("\nChapters to revise:\n")
            for (c in weak) {
                sb.append("- ").append(c.label).append(" (")
                    .append(c.marks).append('/').append(c.maxMarks).append(")\n")
            }
        }
        val wrongQs = r.byQuestion.filter { it.outcome == GradeOutcome.WRONG }.take(30)
        if (wrongQs.isNotEmpty()) {
            sb.append("\nWrong questions:\n")
            for (qs in wrongQs) {
                val q = qs.question
                sb.append("- Q").append(q.number).append(" [").append(q.subject.shortLabel).append("] ")
                    .append(q.chapterTitle)
                if (q.examLabel.isNotBlank()) sb.append(" (").append(q.examLabel).append(')')
                if (q.url.isNotBlank()) sb.append('\n').append("  ").append(q.url)
                sb.append('\n')
            }
        }
        return sb.toString().trimEnd()
    }

    fun formatSignedDelta(value: Double, suffix: String = "%"): String =
        String.format(Locale.US, "%+.1f%s", value, suffix)

    fun formatSignedInt(value: Int): String = if (value >= 0) "+$value" else value.toString()
}
