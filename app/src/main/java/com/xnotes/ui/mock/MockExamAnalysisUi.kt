package com.xnotes.ui.mock

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.ui.SheetDialog
import java.util.Locale

private val TrendBarShape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)

private fun priorityColor(level: PriorityLevel, c: MockPalette): Color = when (level) {
    PriorityLevel.HIGH -> c.danger
    PriorityLevel.MEDIUM -> c.warning
    PriorityLevel.LOW -> c.positive
}

private fun bandColor(band: String, c: MockPalette): Color = when (band) {
    "Top Tier" -> c.positive
    "Strong" -> c.accent
    "Solid Progress" -> c.accent
    "Building Up" -> c.warning
    else -> c.danger
}

private fun signedColor(delta: Double?, c: MockPalette): Color? = when {
    delta == null -> null
    delta > 0.05 -> c.positive
    delta < -0.05 -> c.danger
    else -> c.inkMuted
}

/**
 * Post-mock Analysis tab: score summary, negative-marking & pacing metrics, insights,
 * comparison & trend chart vs previous mocks, adaptive subject priorities, and breakdowns.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MockAnalysisTab(
    analytics: MockAnalytics,
    session: MockExamSession,
    compactPane: Boolean,
    onOpenAnswerKey: () -> Unit,
    onReviewPending: () -> Unit,
    onReviewWrong: () -> Unit,
    onRetryWrong: () -> Unit,
    onRetryWrongAndSkipped: (() -> Unit)? = null,
    onOpenSolutions: () -> Unit,
    onDrillSubject: (JeeSubject, Set<String>) -> Unit,
    onDrillChapters: (Set<String>) -> Unit,
    onVerifyExamSide: (() -> Unit)? = null,
) {
    val c = mockColors()
    val report = analytics.report
    val attempt = analytics.attempt
    val comp = analytics.comparison
    val bColor = bandColor(analytics.performanceBand, c)
    var barsRevealed by remember(attempt.attemptId) { mutableStateOf(false) }
    LaunchedEffect(attempt.attemptId) { barsRevealed = true }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.canvas)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = if (compactPane) 12.dp else 20.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.fillMaxWidth().widthIn(max = 820.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // 1. Score overview card
            MockCard(padding = 18.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                itemVerticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(stringResource(R.string.mock_total_score), color = c.inkMuted, fontSize = 12.sp)
                                MockTag(analytics.performanceBand, bColor)
                                MockTag(attempt.difficulty.shortLabel)
                                if (comp.isNewBest) {
                                    MockTag(stringResource(R.string.mock_new_best), c.positive)
                                }
                                if (attempt.integrity.isRecorded) {
                                    MockTag(
                                        label = "${attempt.integrity.status.label} ${attempt.integrity.score}",
                                        color = integrityStatusColor(attempt.integrity.status, c),
                                    )
                                }
                            }
                            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    report.totalMarks.toString(),
                                    color = c.ink,
                                    fontSize = 34.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    "/ ${report.maxMarks}",
                                    color = c.inkMuted,
                                    fontSize = 15.sp,
                                    modifier = Modifier.padding(bottom = 6.dp),
                                )
                                comp.deltaMarksVsPrev?.let { dm ->
                                    val dc = signedColor(dm.toDouble(), c) ?: c.inkMuted
                                    Text(
                                        "${MockExamAnalytics.formatSignedInt(dm)} vs last",
                                        color = dc,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.padding(bottom = 7.dp),
                                    )
                                }
                            }
                        }
                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                String.format(Locale.US, "%.1f%%", report.scorePct),
                                color = c.accent,
                                fontSize = 21.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            comp.deltaScorePctVsPrev?.let { dp ->
                                Text(
                                    MockExamAnalytics.formatSignedDelta(dp),
                                    color = signedColor(dp, c) ?: c.inkMuted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            val acc = report.accuracyPct?.let { String.format(Locale.US, "Acc %.1f%%", it) } ?: "Not yet graded"
                            Text(acc, color = c.inkMuted, fontSize = 12.sp)
                        }
                    }

                    val targetScoreFrac = (report.scorePct / 100.0).toFloat().coerceIn(0f, 1f)
                    val animatedScoreFrac by animateFloatAsState(
                        targetValue = if (barsRevealed) targetScoreFrac else 0f,
                        animationSpec = tween(durationMillis = 560, easing = MockMotion.EaseOut),
                        label = "overallScoreBar",
                    )
                    LinearProgressIndicator(
                        progress = { animatedScoreFrac },
                        modifier = Modifier.fillMaxWidth().height(5.dp).clip(CircleShape),
                        color = c.accent,
                        trackColor = c.track,
                    )

                    Text(analytics.bandSummary, color = c.inkMuted, fontSize = 12.5.sp, lineHeight = 18.sp)

                    MockScoreBreakdownStrip(
                        netMarks = report.totalMarks,
                        maxMarks = report.maxMarks,
                        gainedMarks = analytics.grossPositiveMarks,
                        lostMarks = analytics.negativeMarksLost,
                        rightCount = report.correct + report.partial,
                        wrongCount = report.wrong,
                        skippedCount = report.unattempted,
                        pendingCount = report.pendingKey,
                    )

                    if (report.partial > 0 || report.pendingKey > 0) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            InlineStat("${report.correct} correct", c.positive)
                            if (report.partial > 0) InlineStat("${report.partial} partial", c.warning)
                            if (report.pendingKey > 0) InlineStat("${report.pendingKey} needs key", c.review)
                        }
                    }

                    val pacingParts = buildList {
                        add(stringResource(R.string.mock_attempt_rate_fmt, String.format(Locale.US, "%.0f%%", analytics.attemptRatePct)))
                        add(MockExamEngine.formatDurationShort(report.totalSpentSeconds))
                        if (report.attempted > 0) {
                            add("${MockExamEngine.formatDurationShort(analytics.avgSecondsPerAttempt)}/Q")
                        }
                        if (analytics.avgSecondsCorrect != null && analytics.avgSecondsWrong != null) {
                            add("right ${MockExamEngine.formatDurationShort(analytics.avgSecondsCorrect)}, wrong ${MockExamEngine.formatDurationShort(analytics.avgSecondsWrong)}")
                        }
                    }
                    Text(
                        pacingParts.joinToString(" · "),
                        color = c.inkSubtle,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp,
                    )

                    HorizontalDivider(color = c.borderSubtle)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MockButton(stringResource(R.string.mock_review_solutions), primary = true, compact = true, onClick = onOpenSolutions)
                        MockButton(stringResource(R.string.mock_review_answer_key), primary = false, compact = true, onClick = onOpenAnswerKey)
                        if (report.wrong > 0) {
                            MockButton(stringResource(R.string.mock_review_wrong_fmt, report.wrong), primary = false, compact = true, onClick = onReviewWrong)
                            MockButton(stringResource(R.string.mock_retry_wrong_fmt, report.wrong), primary = false, compact = true, onClick = onRetryWrong)
                        }
                        if (report.unattempted > 0 && onRetryWrongAndSkipped != null) {
                            val totalDrill = report.wrong + report.unattempted
                            MockButton(
                                label = if (report.wrong == 0) {
                                    stringResource(R.string.mock_retry_skipped_fmt, report.unattempted)
                                } else {
                                    stringResource(R.string.mock_retry_wrong_skipped_fmt, totalDrill)
                                },
                                primary = false,
                                compact = true,
                                onClick = onRetryWrongAndSkipped,
                            )
                        }
                    }
                }
            }

            if (attempt.integrity.isRecorded) {
                IntegrityReportCard(
                    attemptId = attempt.attemptId,
                    report = attempt.integrity,
                )
            }

            // 2. Difficulty-wise accuracy breakdown
            if (analytics.byDifficulty.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MockSectionHeader(stringResource(R.string.mock_difficulty_breakdown))
                    MockCard(padding = 0.dp) {
                        Row(Modifier.fillMaxWidth().background(c.surfaceSubtle).padding(horizontal = 14.dp, vertical = 8.dp)) {
                            Text("Level", color = c.inkMuted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1.4f))
                            Text("Accuracy", color = c.inkMuted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.weight(0.9f))
                            Text("C / W", color = c.inkMuted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.weight(0.9f))
                            Text("Total", color = c.inkMuted, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.weight(0.7f))
                        }
                        for (b in analytics.byDifficulty) {
                            HorizontalDivider(color = c.borderSubtle)
                            val accText = b.accuracyPct?.let { String.format(Locale.US, "%.0f%%", it) } ?: "—"
                            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(b.label, color = c.ink, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1.4f))
                                Text(accText, color = c.ink, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.weight(0.9f))
                                Text("${b.correct} / ${b.wrong}", color = c.inkMuted, fontSize = 12.sp, textAlign = TextAlign.End, modifier = Modifier.weight(0.9f))
                                Text("${b.total} Q", color = c.inkSubtle, fontSize = 12.sp, textAlign = TextAlign.End, modifier = Modifier.weight(0.7f))
                            }
                        }
                    }
                }
            }

            // 3. Pending keys / key-check status banner
            if (report.pendingKey > 0 || session.refreshingKeys || session.keysFetchBlocked) {
                MockCallout(stripeColor = if (session.keysFetchBlocked) c.warning else c.review) {
                    val bannerText = when {
                        session.keysFetchBlocked -> stringResource(R.string.mock_keys_blocked_banner)
                        report.pendingKey > 0 -> stringResource(R.string.mock_pending_keys_banner, report.pendingKey)
                        else -> session.keysFetchStatus.orEmpty()
                    }
                    if (bannerText.isNotEmpty()) {
                        Text(bannerText, color = c.ink, fontSize = 12.5.sp, lineHeight = 17.sp)
                    }
                    val statusLine = session.keysFetchStatus
                    if (!statusLine.isNullOrBlank() && statusLine != bannerText) {
                        Text(statusLine, color = c.inkMuted, fontSize = 11.5.sp, lineHeight = 16.sp)
                    }
                    if (session.refreshingKeys) {
                        val prog = session.keysFetchProgress
                        if (prog != null && prog.second > 0) {
                            LinearProgressIndicator(
                                progress = { (prog.first.toFloat() / prog.second.toFloat()).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                                color = c.accent,
                                trackColor = c.track,
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (session.refreshingKeys) {
                            val prog = session.keysFetchProgress
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = c.accent)
                                if (prog != null) {
                                    Text("${prog.first}/${prog.second}", color = c.inkMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                }
                            }
                        } else {
                            if (session.keysFetchBlocked && onVerifyExamSide != null) {
                                MockButton(stringResource(R.string.mock_verify_examside), primary = true, compact = true, horizontalPadding = 12.dp, onClick = onVerifyExamSide)
                            }
                            MockButton(
                                if (session.keysFetchBlocked) stringResource(R.string.mock_recheck_keys) else stringResource(R.string.mock_fetch_keys),
                                primary = false,
                                compact = true,
                                horizontalPadding = 12.dp,
                            ) {
                                session.refreshMissingKeys(includeUnattempted = true)
                            }
                        }
                        if (report.pendingKey > 0) {
                            MockButton(stringResource(R.string.mock_review_now), primary = !session.keysFetchBlocked, compact = true, horizontalPadding = 12.dp, onClick = onReviewPending)
                        }
                    }
                }
            }

            // 4. Priority-increased callout banner
            if (analytics.raisedPriorities.isNotEmpty()) {
                MockCallout(stripeColor = c.danger) {
                    Text(
                        stringResource(R.string.mock_priority_raised_title),
                        color = c.ink,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    for (sa in analytics.raisedPriorities) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                Text(
                                    "↑ ${sa.subject.label}: ${sa.previousPriority?.shortLabel ?: "Prev"} → ${sa.priority.shortLabel} (${sa.studySharePct}% study time)",
                                    color = c.ink,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(sa.reason, color = c.inkMuted, fontSize = 11.5.sp, lineHeight = 16.sp)
                            }
                            MockButton(
                                stringResource(R.string.mock_drill_subject_fmt, sa.subject.shortLabel),
                                primary = false,
                                compact = true,
                                horizontalPadding = 12.dp,
                            ) { onDrillSubject(sa.subject, sa.weakChapterKeys) }
                        }
                    }
                }
            }

            // 5. Actionable insights
            if (analytics.insights.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MockSectionHeader(stringResource(R.string.mock_overall_insights))
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (ins in analytics.insights) {
                            val stripe = when (ins.tone) {
                                InsightTone.POSITIVE -> c.positive
                                InsightTone.WARNING -> c.warning
                                InsightTone.ACTION -> c.accent
                                InsightTone.NEUTRAL -> c.borderStrong
                            }
                            MockCallout(stripeColor = stripe) {
                                Text(ins.title, color = c.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                Text(ins.detail, color = c.inkMuted, fontSize = 12.sp, lineHeight = 17.sp)
                            }
                        }
                    }
                }
            }

            // 6. Comparison with previous mocks + visual trend chart
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MockSectionHeader(stringResource(R.string.mock_comparison_title, attempt.exam.label))
                MockCard {
                    PreviousComparisonBody(
                        exam = attempt.exam,
                        comparison = comp,
                    )
                }
            }

            // 7. Subject-wise analysis & adaptive study priorities
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MockSectionHeader(stringResource(R.string.mock_subject_priorities_title))
                SubjectPrioritiesBody(
                    subjects = analytics.subjects,
                    onDrillSubject = onDrillSubject,
                )
            }

            // 8. Section-wise breakdown
            if (report.bySection.size > 1) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MockSectionHeader(stringResource(R.string.mock_section_breakdown))
                    MockCard(padding = 0.dp) {
                        BreakdownTable(rows = report.bySection)
                    }
                }
            }

            // 9. Chapter-wise breakdown (weakest first)
            val isRealChapterTest = attempt.questions.any { ':' !in it.id }
            if (isRealChapterTest && report.byChapter.isNotEmpty()) {
                val weakKeys = remember(report.byChapter, attempt.exam) {
                    report.byChapter
                        .filter { it.wrong > 0 || (it.attempted > 0 && it.marks < it.maxMarks) }
                        .take(6)
                        .map { "${attempt.exam.id}/${it.key}" }
                        .filter { MockSyllabus.chapterByKey(it) != null }
                        .toSet()
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MockSectionHeader(
                        title = stringResource(R.string.mock_chapter_breakdown),
                        trailing = if (weakKeys.isNotEmpty()) {
                            {
                                Text(
                                    stringResource(R.string.mock_practice_weak, weakKeys.size),
                                    color = c.accent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier
                                        .clip(MaterialTheme.shapes.extraSmall)
                                        .clickable { onDrillChapters(weakKeys) }
                                        .padding(horizontal = 4.dp, vertical = 2.dp),
                                )
                            }
                        } else null,
                    )
                    MockCard(padding = 0.dp) {
                        BreakdownTable(rows = report.byChapter)
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineStat(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(color))
        Text(label, color = color, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
internal fun PreviousComparisonBody(
    exam: JeeExam,
    comparison: PreviousComparison,
) {
    val c = mockColors()

    if (comparison.priorCount == 0) {
        Text(
            stringResource(R.string.mock_comparison_first_note, exam.label),
            color = c.inkMuted,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
        )
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val dp = comparison.deltaScorePctVsPrev ?: 0.0
        val da = comparison.deltaScorePctVsAvg ?: 0.0
        MockMetricStrip(
            listOf(
                Triple(stringResource(R.string.mock_vs_last), MockExamAnalytics.formatSignedDelta(dp), signedColor(dp, c)),
                Triple(stringResource(R.string.mock_vs_avg), MockExamAnalytics.formatSignedDelta(da), signedColor(da, c)),
                Triple(stringResource(R.string.mock_personal_best), String.format(Locale.US, "%.1f%%", comparison.bestScorePct ?: 0.0), null),
                Triple(stringResource(R.string.mock_avg_score), String.format(Locale.US, "%.1f%%", comparison.averageScorePct ?: 0.0), null),
            ),
        )

        if (comparison.trend.size >= 2) {
            ScoreTrendChart(points = comparison.trend)
        }

        val recent = comparison.trend.takeLast(5).reversed()
        val tableShape = MaterialTheme.shapes.small
        Column(Modifier.fillMaxWidth().clip(tableShape).border(1.dp, c.borderSubtle, tableShape)) {
            Row(Modifier.fillMaxWidth().background(c.surfaceSubtle).padding(horizontal = 10.dp, vertical = 7.dp)) {
                Text("Mock", color = c.inkMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(2.1f))
                Text("Score", color = c.inkMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.weight(1.0f))
                Text("%", color = c.inkMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.weight(0.75f))
                Text("Acc", color = c.inkMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.weight(0.75f))
                Text("Δ", color = c.inkMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.weight(0.8f))
            }
            for (pt in recent) {
                HorizontalDivider(color = c.borderSubtle)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(if (pt.isCurrent) c.rowTint else Color.Transparent)
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        if (pt.isCurrent) "${pt.title} (this)" else pt.title,
                        color = c.ink,
                        fontSize = 11.5.sp,
                        fontWeight = if (pt.isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(2.1f),
                    )
                    Text("${pt.marks}/${pt.maxMarks}", color = c.ink, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.End, modifier = Modifier.weight(1.0f))
                    Text(String.format(Locale.US, "%.1f%%", pt.scorePct), color = c.inkMuted, fontSize = 11.5.sp, textAlign = TextAlign.End, modifier = Modifier.weight(0.75f))
                    Text(pt.accuracyPct?.let { String.format(Locale.US, "%.0f%%", it) } ?: "—", color = c.inkMuted, fontSize = 11.5.sp, textAlign = TextAlign.End, modifier = Modifier.weight(0.75f))
                    val dStr = pt.deltaPctFromPrior?.let { MockExamAnalytics.formatSignedDelta(it) } ?: "—"
                    Text(dStr, color = signedColor(pt.deltaPctFromPrior, c) ?: c.inkSubtle, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.End, modifier = Modifier.weight(0.8f))
                }
            }
        }
    }
}

@Composable
internal fun ScoreTrendChart(points: List<MockTrendPoint>) {
    val c = mockColors()
    val maxPct = maxOf(100.0, points.maxOfOrNull { it.scorePct } ?: 100.0)
    val shape = MaterialTheme.shapes.small

    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(c.surfaceSubtle)
            .border(1.dp, c.border, shape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.mock_score_trend_label, points.size),
            color = c.inkMuted,
            fontSize = 11.5.sp,
        )
        var trendRevealed by remember(points.size, points.lastOrNull()?.shortLabel) { mutableStateOf(false) }
        LaunchedEffect(points.size, points.lastOrNull()?.shortLabel) { trendRevealed = true }
        Row(
            Modifier.fillMaxWidth().height(104.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            points.forEachIndexed { idx, pt ->
                val frac = (pt.scorePct.coerceAtLeast(0.0) / maxPct).toFloat().coerceIn(0.06f, 1f)
                val animFrac by animateFloatAsState(
                    targetValue = if (trendRevealed) frac else 0.02f,
                    animationSpec = tween(
                        durationMillis = 480,
                        delayMillis = (idx * 35).coerceAtMost(280),
                        easing = MockMotion.EaseOut,
                    ),
                    label = "trendBar",
                )
                val barColor = when {
                    pt.isCurrent -> c.accent
                    pt.scorePct < 0 -> c.danger.copy(alpha = 0.7f)
                    else -> c.accent.copy(alpha = 0.35f)
                }
                Column(
                    Modifier.weight(1f).fillMaxHeight(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Bottom,
                ) {
                    Text(
                        String.format(Locale.US, "%.0f%%", pt.scorePct),
                        color = if (pt.isCurrent) c.ink else c.inkMuted,
                        fontSize = 10.sp,
                        fontWeight = if (pt.isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(3.dp))
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.BottomCenter) {
                        Box(
                            Modifier
                                .widthIn(max = 28.dp)
                                .fillMaxWidth(0.68f)
                                .fillMaxHeight(animFrac)
                                .clip(TrendBarShape)
                                .background(barColor),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        pt.shortLabel,
                        color = if (pt.isCurrent) c.ink else c.inkSubtle,
                        fontSize = 10.sp,
                        fontWeight = if (pt.isCurrent) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SubjectPrioritiesBody(
    subjects: List<SubjectAnalysis>,
    onDrillSubject: (JeeSubject, Set<String>) -> Unit,
) {
    val c = mockColors()
    if (subjects.isEmpty()) return

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (subjects.size > 1) {
            MockCard(padding = 14.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.mock_study_split_caption),
                        color = c.inkMuted,
                        fontSize = 12.sp,
                    )
                    Row(
                        Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(c.track),
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        for (sa in subjects) {
                            Box(
                                Modifier
                                    .weight(sa.studySharePct.coerceAtLeast(1).toFloat())
                                    .fillMaxHeight()
                                    .background(subjectSeriesColor(sa.subject, c)),
                            )
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (sa in subjects) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(subjectSeriesColor(sa.subject, c)))
                                Text("${sa.subject.shortLabel} ${sa.studySharePct}%", color = c.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            }
        }

        MockCard(padding = 0.dp) {
            subjects.forEachIndexed { idx, sa ->
                if (idx > 0) HorizontalDivider(color = c.borderSubtle, modifier = Modifier.padding(horizontal = 16.dp))
                val sCol = subjectSeriesColor(sa.subject, c)
                val pCol = priorityColor(sa.priority, c)
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(sa.subject.label, color = c.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        MockTag(sa.priority.label, pCol)
                        if (sa.priorityShift == PriorityShift.INCREASED) {
                            MockTag("↑ Raised", c.danger)
                        } else if (sa.priorityShift == PriorityShift.DECREASED) {
                            MockTag("↓ Eased", c.positive)
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            "${sa.stats.marks}/${sa.stats.maxMarks} (${String.format(Locale.US, "%.0f%%", sa.scorePct)})",
                            color = c.ink,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    var subjRevealed by remember(sa.subject) { mutableStateOf(false) }
                    LaunchedEffect(sa.subject) { subjRevealed = true }
                    val animSubjFrac by animateFloatAsState(
                        targetValue = if (subjRevealed) (sa.scorePct / 100.0).toFloat().coerceIn(0f, 1f) else 0f,
                        animationSpec = tween(durationMillis = 520, easing = MockMotion.EaseOut),
                        label = "subjectScoreBar",
                    )
                    LinearProgressIndicator(
                        progress = { animSubjFrac },
                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                        color = sCol,
                        trackColor = c.track,
                    )

                    val meta = buildList {
                        add("${sa.statusLabel} · ${sa.studySharePct}% share")
                        sa.stats.accuracyPct?.let { add(String.format(Locale.US, "Acc %.0f%%", it)) }
                        add("${sa.stats.correct}C ${sa.stats.wrong}W ${sa.stats.unattempted}S")
                        if (sa.negativeMarksLost > 0) add("−${sa.negativeMarksLost} neg")
                        if (sa.stats.attempted > 0) add("${MockExamEngine.formatDurationShort(sa.avgSecondsPerAttempt)}/Q")
                        sa.deltaPctVsPrev?.let { add("${MockExamAnalytics.formatSignedDelta(it)} vs last") }
                    }
                    Text(meta.joinToString(" · "), color = c.inkMuted, fontSize = 11.5.sp, lineHeight = 16.sp)
                    Text(sa.reason, color = c.inkMuted, fontSize = 12.sp, lineHeight = 17.sp)

                    if (sa.weakChapters.isNotEmpty()) {
                        Text(
                            stringResource(
                                R.string.mock_focus_chapters_fmt,
                                sa.weakChapters.take(3).joinToString(", ") { it.label },
                            ),
                            color = c.inkSubtle,
                            fontSize = 11.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        val btnLabel = if (sa.weakChapterKeys.isNotEmpty()) {
                            stringResource(R.string.mock_drill_subject_ch_fmt, sa.subject.shortLabel, sa.weakChapterKeys.size)
                        } else {
                            stringResource(R.string.mock_drill_subject_fmt, sa.subject.shortLabel)
                        }
                        MockButton(
                            btnLabel,
                            primary = sa.priority == PriorityLevel.HIGH,
                            compact = true,
                            horizontalPadding = 12.dp,
                        ) { onDrillSubject(sa.subject, sa.weakChapterKeys) }
                    }
                }
            }
        }
    }
}

/** Four-tile Net / Gained / Lost / Skipped scoreboard shared by Analysis and Answer Key. */
@Composable
internal fun MockScoreBreakdownStrip(
    netMarks: Int,
    maxMarks: Int,
    gainedMarks: Int,
    lostMarks: Int,
    rightCount: Int,
    wrongCount: Int,
    skippedCount: Int,
    pendingCount: Int,
    modifier: Modifier = Modifier,
) {
    val c = mockColors()
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ScoreBreakdownTile(
            label = stringResource(R.string.mock_score_net),
            value = "$netMarks/$maxMarks",
            sub = if (maxMarks > 0) "${((netMarks * 100f) / maxMarks).toInt()}%" else "—",
            tint = when {
                netMarks > 0 -> c.accent
                netMarks < 0 -> c.danger
                else -> c.inkMuted
            },
            modifier = Modifier.weight(1.1f),
        )
        ScoreBreakdownTile(
            label = stringResource(R.string.mock_score_gained),
            value = "+$gainedMarks",
            sub = "$rightCount right",
            tint = c.positive,
            modifier = Modifier.weight(1f),
        )
        ScoreBreakdownTile(
            label = stringResource(R.string.mock_score_lost),
            value = if (lostMarks > 0) "\u2212$lostMarks" else "0",
            sub = "$wrongCount wrong",
            tint = if (lostMarks > 0) c.danger else c.inkMuted,
            modifier = Modifier.weight(1f),
        )
        ScoreBreakdownTile(
            label = stringResource(R.string.mock_score_skipped),
            value = skippedCount.toString(),
            sub = if (pendingCount > 0) "$pendingCount pending" else "0 marks",
            tint = if (pendingCount > 0) c.review else c.inkMuted,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ScoreBreakdownTile(
    label: String,
    value: String,
    sub: String,
    tint: Color,
    modifier: Modifier = Modifier,
) {
    val c = mockColors()
    val shape = RoundedCornerShape(10.dp)
    val bg = tint.copy(alpha = if (c.isDark) 0.14f else 0.08f)
    Column(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .border(1.dp, tint.copy(alpha = if (c.isDark) 0.28f else 0.18f), shape)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(1.dp),
    ) {
        Text(label, color = c.inkMuted, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(value, color = tint, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sub, color = c.inkSubtle, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Compact dialog to enter or edit the exact official answer key for a single question. */
@Composable
internal fun SetAnswerKeyDialog(
    question: MockQuestion,
    onDismiss: () -> Unit,
    onSave: (AnswerKey?) -> Unit,
) {
    val c = mockColors()
    val isNum = question.kind == QuestionKind.NUMERICAL
    val isMulti = question.kind == QuestionKind.MULTI_MCQ
    val existingOpts = (question.answerKey as? AnswerKey.Options)?.correct.orEmpty()
    val existingNum = (question.answerKey as? AnswerKey.Numerical)?.display().orEmpty()
    var pickedOpts by remember(question.id) { mutableStateOf(existingOpts) }
    var numInput by remember(question.id) { mutableStateOf(existingNum) }
    val parsedNum = remember(numInput) { if (isNum) MockExamParser.parseManualNumericalKey(numInput) else null }
    val canSave = if (isNum) parsedNum != null else pickedOpts.isNotEmpty()

    SheetDialog(
        title = stringResource(R.string.mock_set_key_title_fmt, question.number),
        text = "${question.subject.label} · ${question.kind.label} (+${question.marking.full} / ${question.marking.wrongDisplay()})",
        onDismiss = onDismiss,
        foot = {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (question.answerKey != null) {
                    MockButton(
                        stringResource(R.string.mock_set_key_clear),
                        primary = false,
                        compact = true,
                        tint = c.danger,
                        horizontalPadding = 10.dp,
                    ) { onSave(null) }
                    Spacer(Modifier.weight(1f))
                }
                MockButton(
                    stringResource(android.R.string.cancel),
                    primary = false,
                    compact = true,
                    horizontalPadding = 12.dp,
                    onClick = onDismiss,
                )
                MockButton(
                    stringResource(R.string.mock_set_key_save),
                    primary = true,
                    compact = true,
                    enabled = canSave,
                    horizontalPadding = 14.dp,
                ) {
                    val key: AnswerKey? = if (isNum) parsedNum else AnswerKey.Options(pickedOpts.toSortedSet())
                    if (key != null) onSave(key)
                }
            }
        },
    ) {
        if (isNum) {
            val shape = RoundedCornerShape(10.dp)
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(c.surfaceSubtle)
                    .border(1.dp, if (parsedNum != null || numInput.isEmpty()) c.border else c.danger, shape)
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                if (numInput.isEmpty()) {
                    Text(stringResource(R.string.mock_set_key_num_hint), color = c.inkSubtle, fontSize = 14.sp)
                }
                BasicTextField(
                    value = numInput,
                    onValueChange = { if (it.length <= 32) numInput = it },
                    singleLine = true,
                    textStyle = TextStyle(color = c.ink, fontSize = 15.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    cursorBrush = SolidColor(c.accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (lt in listOf("A", "B", "C", "D")) {
                    val selected = lt in pickedOpts
                    val shape = RoundedCornerShape(10.dp)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clip(shape)
                            .background(if (selected) c.positive else c.surfaceSubtle)
                            .border(1.5.dp, if (selected) c.positive else c.border, shape)
                            .clickable(role = Role.Button) {
                                pickedOpts = if (isMulti) {
                                    if (selected) pickedOpts - lt else pickedOpts + lt
                                } else {
                                    setOf(lt)
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            lt,
                            color = if (selected) Color.White else c.ink,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
        }
    }
}

/** Filterable Answer Key sheet; tapping any row jumps directly to its ExamSIDE solution. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MockAnswerKeyTab(
    attempt: MockAttempt,
    report: AttemptReport,
    session: MockExamSession,
    onOpenQuestion: (Int) -> Unit,
    onVerifyExamSide: (() -> Unit)? = null,
) {
    val c = mockColors()
    var subjFilter by remember(attempt.attemptId) { mutableStateOf<JeeSubject?>(null) }
    var outcomeFilter by remember(attempt.attemptId) { mutableStateOf<ReviewFilter>(ReviewFilter.ALL) }
    var editingQuestionIdx by remember(attempt.attemptId) { mutableStateOf<Int?>(null) }

    val availableSubjects = remember(attempt.questions) { attempt.questions.map { it.subject }.distinct() }
    val loadedCount = remember(attempt.questions) { attempt.questions.count { it.answerKey != null } }
    val missingCount = attempt.questions.size - loadedCount
    val gainedMarks = remember(report.byQuestion) { report.byQuestion.sumOf { if (it.marks > 0) it.marks else 0 } }
    val lostMarks = remember(report.byQuestion) { report.byQuestion.sumOf { if (it.marks < 0) -it.marks else 0 } }

    val rows = remember(report.byQuestion, subjFilter, outcomeFilter) {
        report.byQuestion.filter { qs ->
            (subjFilter == null || qs.question.subject == subjFilter) && matchesReviewFilter(qs, outcomeFilter)
        }
    }

    val editingQ = editingQuestionIdx?.let { attempt.questions.getOrNull(it) }
    if (editingQ != null && editingQuestionIdx != null) {
        val targetIdx = editingQuestionIdx!!
        SetAnswerKeyDialog(
            question = editingQ,
            onDismiss = { editingQuestionIdx = null },
            onSave = { key ->
                session.setManualAnswerKey(targetIdx, key)
                editingQuestionIdx = null
            },
        )
    }

    Column(Modifier.fillMaxSize().background(c.canvas)) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(c.surface)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MockScoreBreakdownStrip(
                netMarks = report.totalMarks,
                maxMarks = report.maxMarks,
                gainedMarks = gainedMarks,
                lostMarks = lostMarks,
                rightCount = report.correct + report.partial,
                wrongCount = report.wrong,
                skippedCount = report.unattempted,
                pendingCount = report.pendingKey,
            )
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        stringResource(R.string.mock_keys_loaded_fmt, loadedCount, attempt.questions.size),
                        color = c.ink,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val subtitle = session.keysFetchStatus?.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.mock_answer_key_tap_hint)
                    Text(
                        subtitle,
                        color = if (session.keysFetchBlocked) c.warning else c.inkMuted,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (session.refreshingKeys) {
                    val prog = session.keysFetchProgress
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = c.accent)
                        Text(
                            if (prog != null) "${prog.first}/${prog.second}" else stringResource(R.string.mock_loading_keys),
                            color = c.inkMuted,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (session.keysFetchBlocked && onVerifyExamSide != null) {
                            MockButton(
                                stringResource(R.string.mock_verify_examside),
                                primary = true,
                                compact = true,
                                horizontalPadding = 10.dp,
                                onClick = onVerifyExamSide,
                            )
                        }
                        if (missingCount > 0) {
                            MockButton(
                                stringResource(R.string.mock_check_missing_fmt, missingCount),
                                primary = !session.keysFetchBlocked,
                                compact = true,
                                horizontalPadding = 10.dp,
                            ) { session.refreshMissingKeys(includeUnattempted = true) }
                        } else if (attempt.questions.any { it.keyAutoDetected }) {
                            MockButton(
                                stringResource(R.string.mock_recheck_keys),
                                primary = false,
                                compact = true,
                                horizontalPadding = 10.dp,
                            ) { session.refreshMissingKeys(includeUnattempted = true, forceRecheck = true) }
                        }
                    }
                }
            }
            if (session.refreshingKeys) {
                val prog = session.keysFetchProgress
                if (prog != null && prog.second > 0) {
                    LinearProgressIndicator(
                        progress = { (prog.first.toFloat() / prog.second.toFloat()).coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
                        color = c.accent,
                        trackColor = c.track,
                    )
                }
            }
        }
        HorizontalDivider(color = c.border)

        Row(
            Modifier
                .fillMaxWidth()
                .background(c.surfaceSubtle)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (availableSubjects.size > 1) {
                MockChip(stringResource(R.string.mock_all_subjects), subjFilter == null) { subjFilter = null }
                for (s in availableSubjects) {
                    MockChip(s.shortLabel, subjFilter == s) { subjFilter = if (subjFilter == s) null else s }
                }
                Spacer(Modifier.width(4.dp))
            }
            for (f in listOf(ReviewFilter.ALL, ReviewFilter.WRONG, ReviewFilter.UNATTEMPTED, ReviewFilter.CORRECT, ReviewFilter.PARTIAL, ReviewFilter.PENDING)) {
                val cnt = report.byQuestion.count { (subjFilter == null || it.question.subject == subjFilter) && matchesReviewFilter(it, f) }
                if (f != ReviewFilter.ALL && cnt == 0) continue
                MockChip("${f.label} ($cnt)", outcomeFilter == f) { outcomeFilter = f }
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .background(c.surface)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Q#", color = c.inkMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(38.dp))
            Text("Subj", color = c.inkMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(44.dp))
            Text("Yours", color = c.inkMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.mock_correct_answer), color = c.inkMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.weight(1.1f))
            Text("Marks", color = c.inkMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.width(54.dp))
            Text("Time", color = c.inkMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.width(46.dp))
        }
        HorizontalDivider(color = c.border)

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
        ) {
            if (rows.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(stringResource(R.string.mock_no_matching_questions), color = c.inkMuted, fontSize = 13.sp)
                }
            } else {
                for (qs in rows) {
                    val q = qs.question
                    val col = outcomeColor(qs.outcome, c)
                    val markStr = MockExamEngine.formatMarksCompact(qs)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 46.dp)
                            .background(c.surface)
                            .clickable(role = Role.Button) { onOpenQuestion(qs.index) }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier.width(38.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(col))
                            Text(q.number.toString(), color = c.ink, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Text(
                            q.subject.shortLabel,
                            color = c.inkMuted,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.width(44.dp),
                        )
                        Text(
                            if (q.isAnswered) q.response.display(q.kind) else "—",
                            color = if (q.isAnswered) col else c.inkSubtle,
                            fontSize = 12.5.sp,
                            fontWeight = if (q.isAnswered) FontWeight.Bold else FontWeight.Normal,
                            fontFamily = FontFamily.Monospace,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        val keyText = q.answerKey?.display() ?: when (q.manualOverride) {
                            ManualOverride.CORRECT -> "Right"
                            ManualOverride.WRONG -> "Wrong"
                            ManualOverride.SKIP -> "Skipped"
                            ManualOverride.NONE -> if (session.refreshingKeys) "…" else stringResource(R.string.mock_set_key)
                        }
                        val keyShape = RoundedCornerShape(6.dp)
                        val hasKey = q.answerKey != null
                        Box(
                            modifier = Modifier
                                .weight(1.1f)
                                .padding(horizontal = 2.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(keyShape)
                                    .background(
                                        if (hasKey) c.positive.copy(alpha = if (c.isDark) 0.14f else 0.09f)
                                        else c.surfaceSubtle,
                                    )
                                    .border(
                                        1.dp,
                                        if (hasKey) c.positive.copy(alpha = if (c.isDark) 0.28f else 0.22f)
                                        else c.borderSubtle,
                                        keyShape,
                                    )
                                    .clickable(role = Role.Button) { editingQuestionIdx = qs.index }
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    keyText,
                                    color = if (hasKey) c.positive else c.inkMuted,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (hasKey) FontWeight.SemiBold else FontWeight.Medium,
                                    fontFamily = if (hasKey) FontFamily.Monospace else FontFamily.Default,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Column(
                            modifier = Modifier.width(54.dp),
                            horizontalAlignment = Alignment.End,
                        ) {
                            Text(
                                markStr,
                                color = col,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                            )
                            val deltaHint = when (qs.outcome) {
                                GradeOutcome.CORRECT, GradeOutcome.PARTIAL -> "gained"
                                GradeOutcome.WRONG -> if (qs.marks < 0) "lost" else "wrong"
                                GradeOutcome.UNATTEMPTED -> "skip"
                                GradeOutcome.PENDING_KEY -> "check"
                            }
                            Text(
                                deltaHint,
                                color = col.copy(alpha = 0.78f),
                                fontSize = 9.5.sp,
                                maxLines = 1,
                            )
                        }
                        Text(
                            if (q.spentSeconds > 0) MockExamEngine.formatDurationShort(q.spentSeconds) else "—",
                            color = c.inkSubtle,
                            fontSize = 11.sp,
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(46.dp),
                        )
                    }
                    HorizontalDivider(color = c.borderSubtle)
                }
            }
        }
    }
}

/** Compact adaptive subject-priority banner shown in Builder & History when prior mocks exist. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PriorityPlanBanner(
    plan: StudyPriorityPlan,
    onDrillTopPriority: () -> Unit,
    onDrillSubject: (JeeSubject, Set<String>) -> Unit,
) {
    val c = mockColors()
    val hasRaised = plan.raisedSubjects.isNotEmpty()
    val chipShape = MaterialTheme.shapes.small

    MockCallout(stripeColor = if (hasRaised) c.warning else c.accent) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    if (hasRaised) stringResource(R.string.mock_plan_raised_header, plan.exam.label)
                    else stringResource(R.string.mock_plan_header, plan.exam.label),
                    color = c.ink,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    stringResource(R.string.mock_plan_sub_fmt, plan.basedOnTitle, plan.mockCount),
                    color = c.inkMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (plan.subjects.isNotEmpty()) {
                MockButton(
                    stringResource(R.string.mock_practice_priority),
                    primary = false,
                    compact = true,
                    horizontalPadding = 12.dp,
                    onClick = onDrillTopPriority,
                )
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (sa in plan.subjects) {
                val arrow = when (sa.priorityShift) {
                    PriorityShift.INCREASED -> " ↑"
                    PriorityShift.DECREASED -> " ↓"
                    else -> ""
                }
                Row(
                    Modifier
                        .clip(chipShape)
                        .background(c.surfaceSubtle)
                        .border(1.dp, c.border, chipShape)
                        .clickable { onDrillSubject(sa.subject, sa.weakChapterKeys) }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(priorityColor(sa.priority, c)))
                    Text(
                        "${sa.subject.shortLabel}: ${sa.priority.shortLabel} (${sa.studySharePct}%)$arrow",
                        color = c.ink,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}
