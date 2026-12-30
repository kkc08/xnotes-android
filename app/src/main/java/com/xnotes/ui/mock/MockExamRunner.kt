package com.xnotes.ui.mock

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.xnotes.R
import com.xnotes.ui.ExamSideUrl
import com.xnotes.ui.ExplorerIcon
import com.xnotes.ui.SheetButton
import com.xnotes.ui.SheetDialog
import com.xnotes.ui.Tooltip
import com.xnotes.ui.icons.XnotesIcons
import java.util.Locale

private val OPTION_LETTERS = listOf("A", "B", "C", "D")
private val NtaAnsweredShape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
private val NtaNotAnsweredShape = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 12.dp, bottomEnd = 12.dp)

/** Live NTA JEE Main / IIT JEE Advanced CBT exam screen. */
@Composable
internal fun MockRunnerScreen(
    session: MockExamSession,
    attempt: MockAttempt,
    compactPane: Boolean,
    mounted: Boolean,
    handleBack: Boolean,
    onOpenThemePicker: () -> Unit = {},
    onOpenRoughSheet: (() -> Unit)?,
    onVerifyExamSide: (() -> Unit)? = null,
    onSwapSides: (() -> Unit)?,
    onExpand: (() -> Unit)?,
    onClose: (() -> Unit)?,
) {
    val c = mockColors()
    val accent = c.accent
    val textCol = c.ink
    val dimCol = c.inkMuted
    val borderCol = c.border
    val headerBg = if (compactPane) c.headerCompact else c.header

    var paletteDrawerOpen by remember { mutableStateOf(false) }
    var showSubmitDialog by remember { mutableStateOf(false) }
    var showExitDialog by remember { mutableStateOf(false) }
    var showInfoDialog by remember { mutableStateOf(false) }

    val q = attempt.questions.getOrNull(attempt.currentIndex) ?: return
    val isPaused = attempt.phase == AttemptPhase.PAUSED
    val securityBlocked = session.securitySnapshot.hasBlocker
    val humanChallenge = session.pendingHumanChallenge
    val inputsEnabled = !isPaused && !securityBlocked && humanChallenge == null
    val webMounted = mounted && inputsEnabled
    var showShieldDialog by remember { mutableStateOf(false) }

    LaunchedEffect(attempt.attemptId, attempt.currentIndex, attempt.phase, webMounted) {
        if (webMounted && attempt.phase == AttemptPhase.RUNNING) {
            session.ensureQuestionLoaded(attempt, attempt.currentIndex, reveal = false)
        }
    }

    BackHandler(enabled = handleBack) {
        when {
            paletteDrawerOpen -> paletteDrawerOpen = false
            showShieldDialog -> showShieldDialog = false
            showSubmitDialog -> showSubmitDialog = false
            showInfoDialog -> showInfoDialog = false
            showExitDialog -> showExitDialog = false
            else -> showExitDialog = true
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val showPinnedPalette = maxWidth >= 820.dp && !compactPane
        val narrow = maxWidth < 460.dp

        Column(Modifier.fillMaxSize()) {
            // --- Top CBT status & timer bar ---
            val haptics = LocalHapticFeedback.current
            LaunchedEffect(session.optionHapticTick) {
                if (session.optionHapticTick > 0) {
                    runCatching { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
                }
            }
            val timerUrgent = attempt.remainingSeconds <= 300
            val timerCritical = attempt.phase == AttemptPhase.RUNNING && attempt.remainingSeconds in 1..60 && !session.hideMainTimer
            val timerWarn = !timerUrgent && attempt.remainingSeconds <= 900
            val timerColor by animateColorAsState(
                targetValue = when {
                    session.hideMainTimer -> dimCol
                    timerUrgent -> c.danger
                    timerWarn -> c.warning
                    else -> textCol
                },
                animationSpec = MockMotion.mediumTween(280),
                label = "timerFg",
            )
            val timerBg by animateColorAsState(
                targetValue = when {
                    session.hideMainTimer -> c.surfaceSubtle
                    timerUrgent -> c.danger.copy(alpha = 0.12f)
                    timerWarn -> c.warning.copy(alpha = 0.10f)
                    else -> c.surfaceSubtle
                },
                animationSpec = MockMotion.mediumTween(280),
                label = "timerBg",
            )
            val timerBorder by animateColorAsState(
                targetValue = when {
                    session.hideMainTimer -> borderCol
                    timerUrgent -> c.danger.copy(alpha = 0.50f)
                    timerWarn -> c.warning.copy(alpha = 0.40f)
                    else -> borderCol
                },
                animationSpec = MockMotion.mediumTween(280),
                label = "timerBorder",
            )
            val timerPulseAlpha = if (timerCritical) {
                val pulse = rememberInfiniteTransition(label = "timerPulse")
                val a by pulse.animateFloat(
                    initialValue = 1f,
                    targetValue = 0.70f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 650, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "timerPulseAlpha",
                )
                a
            } else 1f
            val timerInteraction = remember { MutableInteractionSource() }
            val barShape = MaterialTheme.shapes.small
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (compactPane) 46.dp else 52.dp)
                    .background(headerBg)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ExplorerIcon(XnotesIcons.prev, stringResource(R.string.mock_exit_exam)) {
                    showExitDialog = true
                }
                if (!narrow) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            attempt.title,
                            color = textCol,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            attempt.patternTitle,
                            color = dimCol,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }

                // Live Exam Shield indicator
                IntegrityStatusPill(
                    report = session.activeIntegrity.takeIf { it.isRecorded } ?: attempt.integrity,
                    blocked = securityBlocked,
                    compact = narrow || compactPane,
                    onClick = { showShieldDialog = true },
                )

                // Live countdown chip (tap to hide/show during exam)
                Tooltip(stringResource(R.string.mock_timer_toggle_hint)) {
                    Box(
                        Modifier
                            .graphicsLayer { alpha = timerPulseAlpha }
                            .mockPressScale(timerInteraction, pressedScale = 0.95f)
                            .clip(barShape)
                            .background(timerBg)
                            .border(1.dp, timerBorder, barShape)
                            .clickable(
                                interactionSource = timerInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = session::toggleHideMainTimer,
                            )
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                    ) {
                        AnimatedContent(
                            targetState = session.hideMainTimer,
                            transitionSpec = {
                                (fadeIn(MockMotion.fastTween(160)) + scaleIn(initialScale = 0.92f, animationSpec = MockMotion.fastTween(160)))
                                    .togetherWith(fadeOut(MockMotion.fastTween(120)) + scaleOut(targetScale = 0.92f, animationSpec = MockMotion.fastTween(120)))
                                    .using(SizeTransform(clip = false))
                            },
                            label = "timerToggle",
                        ) { hidden ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    if (hidden) XnotesIcons.eyeOff else XnotesIcons.clock,
                                    null,
                                    tint = if (!hidden && (timerUrgent || timerWarn)) timerColor else dimCol,
                                    modifier = Modifier.size(13.5.dp),
                                )
                                Text(
                                    if (hidden) stringResource(R.string.mock_timer_hidden) else MockExamEngine.formatClock(attempt.remainingSeconds),
                                    color = timerColor,
                                    fontSize = if (hidden) 12.sp else 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = if (hidden) FontFamily.Default else FontFamily.Monospace,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }

                ExplorerIcon(
                    icon = if (isPaused) XnotesIcons.play else XnotesIcons.pause,
                    desc = stringResource(if (isPaused) R.string.mock_resume else R.string.mock_pause),
                ) {
                    if (isPaused) session.resumeExam() else session.pauseExam()
                }

                if (!compactPane && onOpenRoughSheet != null) {
                    Tooltip(stringResource(R.string.mock_rough_sheet_hint)) {
                        Row(
                            Modifier
                                .height(32.dp)
                                .clip(barShape)
                                .background(c.surfaceSubtle)
                                .border(1.dp, borderCol, barShape)
                                .clickable(role = Role.Button, onClick = onOpenRoughSheet)
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(XnotesIcons.split, null, tint = textCol, modifier = Modifier.size(14.dp))
                            if (!narrow) {
                                Text(stringResource(R.string.mock_rough_sheet), color = textCol, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }

                if (!narrow) {
                    ExplorerIcon(
                        XnotesIcons.palette,
                        stringResource(R.string.mock_switch_theme),
                        tint = if (session.themeStyle != MockThemeStyle.APP) accent else null,
                        onClick = onOpenThemePicker,
                    )
                    ExplorerIcon(
                        XnotesIcons.contrast,
                        stringResource(R.string.mock_night_invert),
                        tint = if (session.nightInvert) accent else null,
                    ) { session.toggleNightInvert() }
                    ExplorerIcon(XnotesIcons.info, stringResource(R.string.mock_instructions_title)) {
                        showInfoDialog = true
                    }
                }

                if (!showPinnedPalette) {
                    val answered = attempt.questions.count { it.isAnswered }
                    Row(
                        Modifier
                            .height(32.dp)
                            .clip(barShape)
                            .background(c.surfaceSubtle)
                            .border(1.dp, borderCol, barShape)
                            .clickable(role = Role.Button) { paletteDrawerOpen = true }
                            .padding(horizontal = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(XnotesIcons.list, null, tint = textCol, modifier = Modifier.size(14.dp))
                        Text("$answered/${attempt.questions.size}", color = textCol, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                if (compactPane) {
                    if (onSwapSides != null) ExplorerIcon(XnotesIcons.swapSides, stringResource(R.string.examside_swap_sides), onClick = onSwapSides)
                    if (onExpand != null) ExplorerIcon(XnotesIcons.fullscreen, stringResource(R.string.examside_expand), onClick = onExpand)
                    if (onClose != null) ExplorerIcon(XnotesIcons.close, stringResource(R.string.mock_close_pane), onClick = onClose)
                } else {
                    MockButton(stringResource(R.string.mock_submit), primary = true, compact = true, horizontalPadding = 14.dp) {
                        showSubmitDialog = true
                    }
                }
            }
            // Subtle 2dp answered-progress rail across the entire test
            val progressFrac = if (attempt.questions.isNotEmpty()) {
                attempt.questions.count { it.isAnswered }.toFloat() / attempt.questions.size.toFloat()
            } else 0f
            val animatedProgress by animateFloatAsState(
                targetValue = progressFrac.coerceIn(0f, 1f),
                animationSpec = MockMotion.gentleSpring(),
                label = "progressRail",
            )
            Box(Modifier.fillMaxWidth().height(2.dp).background(c.borderSubtle)) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(animatedProgress)
                        .clip(RoundedCornerShape(topEnd = 2.dp, bottomEnd = 2.dp))
                        .background(accent),
                )
            }

            // --- Subject & Section strip ---
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(c.surface)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (subj in attempt.subjects) {
                    val subjQs = attempt.questions.filter { it.subject == subj }
                    val ans = subjQs.count { it.isAnswered }
                    val active = q.subject == subj
                    MockChip(
                        label = "${if (narrow) subj.shortLabel else subj.label} $ans/${subjQs.size}",
                        selected = active,
                    ) { session.jumpToSubject(subj) }
                }
                val sections = attempt.questions
                    .filter { it.subject == q.subject }
                    .distinctBy { it.sectionIndex }
                    .sortedBy { it.sectionIndex }
                if (sections.size > 1) {
                    Box(Modifier.width(1.dp).height(18.dp).background(borderCol))
                    for (sec in sections) {
                        val active = q.sectionIndex == sec.sectionIndex
                        val secQs = attempt.questions.filter { it.sectionKey == sec.sectionKey }
                        val capHint = if (sec.maxAttemptInSection < secQs.size) {
                            val used = attempt.answeredCountInSection(sec.sectionKey)
                            " ($used/${sec.maxAttemptInSection})"
                        } else ""
                        MockChip(
                            label = "${sec.sectionCode} · ${sec.kind.shortLabel}$capHint",
                            selected = active,
                        ) { session.jumpToSection(q.subject, sec.sectionIndex) }
                    }
                }
            }
            HorizontalDivider(color = c.borderSubtle)

            // --- Body: Question Pane (+ optional pinned right Palette) ---
            Row(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    // Question metadata strip
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(c.surfaceSubtle)
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "Q${q.number}",
                            color = textCol,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "${q.sectionCode} · ${q.kind.label}",
                            color = dimCol,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!narrow) {
                            MockTag(difficultyTierLabel(q.difficultyTier))
                        }
                        Text(
                            q.marking.compactSummary(),
                            color = dimCol,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                        Spacer(Modifier.weight(1f))
                        if (!attempt.hideMetaDuringTest && q.chapterTitle.isNotBlank() && !narrow) {
                            Text(
                                q.chapterTitle + if (q.year > 0) " · ${q.year}" else "",
                                color = dimCol,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 220.dp),
                            )
                        }
                        val spentSec = q.spentSeconds
                        val spentUrgent = spentSec >= 300
                        val spentWarn = !spentUrgent && spentSec >= 180
                        val spentBg by animateColorAsState(
                            targetValue = when {
                                spentUrgent -> c.danger.copy(alpha = 0.13f)
                                spentWarn -> c.warning.copy(alpha = 0.14f)
                                else -> c.chipFill
                            },
                            animationSpec = MockMotion.mediumTween(300),
                            label = "spentBg",
                        )
                        val spentFg by animateColorAsState(
                            targetValue = when {
                                spentUrgent -> c.danger
                                spentWarn -> c.warning
                                else -> c.inkMuted
                            },
                            animationSpec = MockMotion.mediumTween(300),
                            label = "spentFg",
                        )
                        val spentBorder by animateColorAsState(
                            targetValue = when {
                                spentUrgent -> c.danger.copy(alpha = 0.36f)
                                spentWarn -> c.warning.copy(alpha = 0.36f)
                                else -> c.borderSubtle
                            },
                            animationSpec = MockMotion.mediumTween(300),
                            label = "spentBorder",
                        )
                        Row(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(spentBg)
                                .border(1.dp, spentBorder, RoundedCornerShape(999.dp))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Icon(XnotesIcons.clock, null, tint = spentFg, modifier = Modifier.size(10.5.dp))
                            Text(
                                MockExamEngine.formatClock(spentSec),
                                color = spentFg,
                                fontSize = 10.5.sp,
                                fontWeight = if (spentWarn || spentUrgent) FontWeight.SemiBold else FontWeight.Medium,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                        QuestionTextZoomControl(
                            zoom = session.questionTextZoom,
                            onSmaller = { session.adjustQuestionTextZoom(-10) },
                            onLarger = { session.adjustQuestionTextZoom(10) },
                            onReset = session::resetQuestionTextZoom,
                        )
                        if (narrow) {
                            ExplorerIcon(
                                XnotesIcons.contrast,
                                stringResource(R.string.mock_night_invert),
                                tint = if (session.nightInvert) accent else null,
                            ) { session.toggleNightInvert() }
                        }
                        ExplorerIcon(XnotesIcons.rotateRight, stringResource(R.string.examside_retry)) {
                            session.reloadCurrentQuestion()
                        }
                    }
                    HorizontalDivider(color = c.borderSubtle)

                    // Live spoiler-free ExamSIDE WebView
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        MockQuestionWebView(
                            session = session,
                            mounted = webMounted,
                            onVerifyExamSide = onVerifyExamSide,
                            modifier = Modifier.fillMaxSize(),
                        )
                        androidx.compose.animation.AnimatedVisibility(
                            visible = isPaused && !securityBlocked && humanChallenge == null,
                            enter = fadeIn(MockMotion.mediumTween(220)) + scaleIn(initialScale = 0.96f, animationSpec = MockMotion.snappySpring()),
                            exit = fadeOut(MockMotion.fastTween(160)) + scaleOut(targetScale = 0.97f, animationSpec = MockMotion.fastTween(160)),
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .background(c.canvas.copy(alpha = 0.98f))
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        onClick = {},
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.padding(24.dp),
                                ) {
                                    Icon(XnotesIcons.pause, null, tint = accent, modifier = Modifier.size(36.dp))
                                    Text(stringResource(R.string.mock_paused_title), color = textCol, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                    Text(stringResource(R.string.mock_paused_body), color = dimCol, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 360.dp))
                                    Spacer(Modifier.height(4.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        MockButton(stringResource(R.string.mock_save_exit), primary = false) {
                                            session.saveAndPauseToHub()
                                        }
                                        MockButton(stringResource(R.string.mock_resume), primary = true) {
                                            session.resumeExam()
                                        }
                                    }
                                }
                            }
                        }
                    }

                    val hasInlineOptions = q.kind != QuestionKind.NUMERICAL &&
                        session.questionReady &&
                        session.questionInlineOptions.size >= 4
                    val showFallbackOptionBar = q.kind != QuestionKind.NUMERICAL &&
                        session.questionReady &&
                        session.questionInlineOptions.size < 4
                    val accentHex = remember(accent, session.nightInvert) {
                        if (session.nightInvert) null
                        else String.format(Locale.US, "#%06X", accent.toArgb() and 0xFFFFFF)
                    }
                    val currentEliminated = session.eliminatedOptions[q.id].orEmpty()
                    LaunchedEffect(
                        attempt.attemptId,
                        attempt.currentIndex,
                        session.draftResponse.selectedOptions,
                        currentEliminated,
                        session.questionReady,
                        session.questionInlineOptions,
                        accentHex,
                    ) {
                        if (session.questionReady) {
                            session.syncSelectedOptionsToWebView(
                                selected = session.draftResponse.selectedOptions,
                                accentHex = accentHex,
                                eliminated = currentEliminated,
                            )
                        }
                    }

                    // Inline MCQ options live directly inside the WebView; keep the native bar for
                    // numerical questions or as an automatic fallback when fewer than 4 options bind.
                    val responseBarMode = when {
                        q.kind == QuestionKind.NUMERICAL || showFallbackOptionBar -> 1
                        hasInlineOptions -> 2
                        else -> 0
                    }
                    Box(Modifier.fillMaxWidth()) {
                        AnimatedContent(
                            targetState = responseBarMode,
                            transitionSpec = {
                                fadeIn(MockMotion.fastTween(130))
                                    .togetherWith(fadeOut(MockMotion.fastTween(90)))
                                    .using(SizeTransform(clip = false))
                            },
                            label = "responseBarMode",
                        ) { mode ->
                            when (mode) {
                                1 -> Column(Modifier.fillMaxWidth()) {
                                    HorizontalDivider(color = borderCol)
                                    ResponseInputBar(
                                        question = q,
                                        draft = session.draftResponse,
                                        eliminated = currentEliminated,
                                        enabled = inputsEnabled,
                                        onToggleOption = session::toggleOption,
                                        onToggleEliminate = session::toggleEliminateOption,
                                        onAppendNumeric = session::appendNumericChar,
                                        onBackspaceNumeric = session::backspaceNumeric,
                                        onClearNumeric = { session.setNumericText("") },
                                    )
                                }
                                2 -> Column(Modifier.fillMaxWidth()) {
                                    HorizontalDivider(color = c.borderSubtle)
                                    val hasDraft = !session.draftResponse.isBlank
                                    val pillAlpha by animateFloatAsState(
                                        targetValue = if (hasDraft) 1f else 0f,
                                        animationSpec = MockMotion.fastTween(110),
                                        label = "inlineAnsPillAlpha",
                                    )
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 28.dp)
                                            .background(c.surface)
                                            .padding(horizontal = 12.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        Text(
                                            if (q.kind == QuestionKind.MULTI_MCQ) stringResource(R.string.mock_select_multi_hint)
                                            else stringResource(R.string.mock_select_single_hint),
                                            color = c.inkSubtle,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                        Box(
                                            Modifier
                                                .graphicsLayer { alpha = pillAlpha }
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(accent.copy(alpha = 0.12f))
                                                .border(1.dp, accent.copy(alpha = 0.28f), RoundedCornerShape(999.dp))
                                                .padding(horizontal = 8.dp, vertical = 2.dp),
                                        ) {
                                            Text(
                                                if (hasDraft) "${stringResource(R.string.mock_your_answer)}: ${session.draftResponse.display(q.kind)}" else "",
                                                color = accent,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                            )
                                        }
                                    }
                                }
                                else -> Spacer(Modifier.fillMaxWidth())
                            }
                        }
                    }
                    HorizontalDivider(color = borderCol)

                    // Bottom NTA action buttons
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(headerBg)
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        val isLast = attempt.currentIndex >= attempt.questions.lastIndex
                        MockButton(
                            if (narrow) "Prev" else stringResource(R.string.mock_prev),
                            primary = false,
                            enabled = inputsEnabled && attempt.questions.size > 1,
                            compact = true,
                            horizontalPadding = if (narrow) 10.dp else 14.dp,
                        ) { session.goPrevious() }
                        MockButton(
                            label = if (narrow) "Clear" else stringResource(R.string.mock_clear_response),
                            primary = false,
                            tint = c.danger,
                            enabled = inputsEnabled && (!session.draftResponse.isBlank || q.isAnswered),
                            compact = true,
                            horizontalPadding = if (narrow) 10.dp else 14.dp,
                        ) { session.clearResponse() }
                        Spacer(Modifier.weight(1f))
                        MockButton(
                            label = if (narrow) "Mark" else stringResource(R.string.mock_mark_next),
                            primary = false,
                            tint = if (q.markedForReview) c.review else null,
                            enabled = inputsEnabled,
                            compact = true,
                            horizontalPadding = if (narrow) 10.dp else 14.dp,
                        ) { session.markForReviewAndNext() }
                        MockButton(
                            label = if (narrow || isLast) "Save" else stringResource(R.string.mock_save_next),
                            primary = true,
                            enabled = inputsEnabled,
                            compact = true,
                            horizontalPadding = if (narrow) 14.dp else 16.dp,
                        ) { session.saveAndNext() }
                    }
                }

                if (showPinnedPalette) {
                    VerticalDivider(color = borderCol)
                    QuestionPalettePanel(
                        attempt = attempt,
                        activeSubject = q.subject,
                        onJump = { session.jumpTo(it) },
                        onSubmit = { showSubmitDialog = true },
                        onClose = null,
                        modifier = Modifier.width(256.dp).fillMaxHeight(),
                    )
                }
            }
        }

        // Slide-over Palette drawer for phones & split-screen
        val drawerVisible = !showPinnedPalette && paletteDrawerOpen
        Box(Modifier.fillMaxSize()) {
            AnimatedVisibility(
                visible = drawerVisible,
                enter = fadeIn(MockMotion.mediumTween(220)),
                exit = fadeOut(MockMotion.fastTween(180)),
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.45f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { paletteDrawerOpen = false },
                        ),
                )
            }
            AnimatedVisibility(
                visible = drawerVisible,
                enter = slideInHorizontally(initialOffsetX = { it }, animationSpec = MockMotion.snappySpring()) +
                    fadeIn(MockMotion.fastTween(160)),
                exit = slideOutHorizontally(targetOffsetX = { it }, animationSpec = MockMotion.fastTween(200)) +
                    fadeOut(MockMotion.fastTween(160)),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .widthIn(max = 300.dp)
                    .fillMaxWidth(0.86f)
                    .fillMaxHeight(),
            ) {
                QuestionPalettePanel(
                    attempt = attempt,
                    activeSubject = q.subject,
                    onJump = { idx ->
                        paletteDrawerOpen = false
                        session.jumpTo(idx)
                    },
                    onSubmit = {
                        paletteDrawerOpen = false
                        showSubmitDialog = true
                    },
                    onClose = { paletteDrawerOpen = false },
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        ),
                )
            }
        }
        if (securityBlocked) {
            ExamShieldBlockerOverlay(
                snapshot = session.securitySnapshot,
                onRecheck = {
                    session.refreshSecurityEnvironment()
                    if (!session.securitySnapshot.hasBlocker && session.pendingHumanChallenge == null) {
                        session.resumeExam()
                    }
                },
                onSubmitExam = { showSubmitDialog = true },
                modifier = Modifier.fillMaxSize(),
            )
        } else if (humanChallenge != null) {
            HumanCheckOverlay(
                challenge = humanChallenge,
                onPassed = { session.resolveHumanChallenge() },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    if (showShieldDialog) {
        SheetDialog(
            title = stringResource(R.string.mock_shield_title),
            text = stringResource(R.string.mock_shield_summary_protections),
            width = 400.dp,
            onDismiss = { showShieldDialog = false },
            foot = {
                SheetButton(
                    label = stringResource(R.string.done),
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { showShieldDialog = false },
                )
            },
        ) {
            val liveReport = session.activeIntegrity.takeIf { it.isRecorded } ?: attempt.integrity
            IntegrityReportCard(
                attemptId = attempt.attemptId,
                report = liveReport,
            )
        }
    }

    if (showSubmitDialog) {
        SubmitConfirmDialog(
            attempt = attempt,
            onDismiss = { showSubmitDialog = false },
            onConfirm = {
                showSubmitDialog = false
                session.submitExam(autoSubmitted = false)
            },
        )
    }

    if (showExitDialog) {
        SheetDialog(
            title = stringResource(R.string.mock_exit_dialog_title),
            onDismiss = { showExitDialog = false },
            text = stringResource(R.string.mock_exit_dialog_body),
            width = 360.dp,
            action = {
                MockButton(stringResource(R.string.mock_discard), primary = false, tint = c.danger, compact = true) {
                    showExitDialog = false
                    session.discardResumable()
                }
                Spacer(Modifier.width(6.dp))
                MockButton(stringResource(R.string.mock_save_pause), primary = true, compact = true) {
                    showExitDialog = false
                    session.saveAndPauseToHub()
                }
            },
        )
    }

    if (showInfoDialog) {
        SheetDialog(
            title = stringResource(R.string.mock_marking_scheme_heading),
            onDismiss = { showInfoDialog = false },
            width = 400.dp,
            action = {
                MockButton(stringResource(R.string.mock_close), primary = true, compact = true) { showInfoDialog = false }
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(attempt.patternTitle, color = textCol, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Current: ${q.sectionCode} · ${q.kind.label} (${q.marking.compactSummary()})",
                    color = accent,
                    fontSize = 12.5.sp,
                )
                if (attempt.questions.any { it.marking.hasPartial }) {
                    val pen = attempt.questions.first { it.marking.hasPartial }.marking.wrongDisplay()
                    Text(stringResource(R.string.mock_partial_marking_rules, pen), color = dimCol, fontSize = 12.sp, lineHeight = 16.sp)
                }
                HorizontalDivider(color = borderCol)
                PaletteLegendRows(counts = attempt.countByState(), verbose = false)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ResponseInputBar(
    question: MockQuestion,
    draft: UserResponse,
    eliminated: Set<String> = emptySet(),
    enabled: Boolean = true,
    onToggleOption: (String) -> Unit,
    onToggleEliminate: (String) -> Unit = {},
    onAppendNumeric: (Char) -> Unit,
    onBackspaceNumeric: () -> Unit,
    onClearNumeric: () -> Unit,
) {
    val c = mockColors()
    val textCol = c.ink
    val dimCol = c.inkMuted
    val borderCol = c.border
    val controlShape = MaterialTheme.shapes.small

    Column(
        Modifier
            .fillMaxWidth()
            .background(c.surface)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (question.kind == QuestionKind.NUMERICAL) {
            var keypadExpanded by remember { mutableStateOf(true) }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.mock_your_answer), color = dimCol, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Box(
                    Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(controlShape)
                        .background(c.surfaceSubtle)
                        .border(if (draft.numericalText.isNotEmpty()) 1.5.dp else 1.dp, if (draft.numericalText.isNotEmpty()) c.accent else borderCol, controlShape)
                        .clickable { keypadExpanded = !keypadExpanded }
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        draft.numericalText.ifEmpty { stringResource(R.string.mock_numeric_placeholder) },
                        color = if (draft.numericalText.isEmpty()) c.inkSubtle else textCol,
                        fontSize = 15.sp,
                        fontWeight = if (draft.numericalText.isEmpty()) FontWeight.Normal else FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                MockChip(if (keypadExpanded) "Hide pad" else "Keypad", keypadExpanded) {
                    keypadExpanded = !keypadExpanded
                }
            }
            AnimatedVisibility(
                visible = keypadExpanded,
                enter = fadeIn(MockMotion.fastTween(180)) + expandVertically(animationSpec = MockMotion.snappySpring()),
                exit = fadeOut(MockMotion.fastTween(140)) + shrinkVertically(animationSpec = MockMotion.fastTween(160)),
            ) {
                val row1 = listOf("7", "8", "9", "4", "5", "6", "⌫")
                val row2 = listOf("1", "2", "3", "0", ".", "−", "C")
                val keyShape = MaterialTheme.shapes.small
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    for (row in listOf(row1, row2)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            for (keyLabel in row) {
                                val isAction = keyLabel == "⌫" || keyLabel == "C"
                                val keyInteraction = remember { MutableInteractionSource() }
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .mockPressScale(keyInteraction, enabled = enabled, pressedScale = 0.91f)
                                        .height(36.dp)
                                        .clip(keyShape)
                                        .background(if (isAction) c.danger.copy(alpha = 0.10f) else c.surfaceSubtle)
                                        .border(1.dp, if (isAction) c.danger.copy(alpha = 0.35f) else borderCol, keyShape)
                                        .clickable(
                                            interactionSource = keyInteraction,
                                            indication = null,
                                            enabled = enabled,
                                            role = Role.Button,
                                        ) {
                                            when (keyLabel) {
                                                "⌫" -> onBackspaceNumeric()
                                                "C" -> onClearNumeric()
                                                "−" -> onAppendNumeric('-')
                                                else -> onAppendNumeric(keyLabel[0])
                                            }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        keyLabel,
                                        color = if (isAction) c.danger else textCol,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            val isMulti = question.kind == QuestionKind.MULTI_MCQ
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    if (isMulti) stringResource(R.string.mock_select_multi_hint)
                    else stringResource(R.string.mock_select_single_hint),
                    color = dimCol,
                    fontSize = 11.5.sp,
                )
                if (!draft.isBlank) {
                    Text(
                        "Selected: ${draft.display(question.kind)}",
                        color = c.accent,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (letter in OPTION_LETTERS) {
                    val checked = letter in draft.selectedOptions
                    val isElim = letter in eliminated && !checked
                    val optInteraction = remember { MutableInteractionSource() }
                    val optBg by animateColorAsState(
                        targetValue = when {
                            checked -> c.accent
                            isElim -> c.surfaceSubtle.copy(alpha = 0.45f)
                            else -> c.surfaceSubtle
                        },
                        animationSpec = MockMotion.fastTween(180),
                        label = "optBg",
                    )
                    val optFg by animateColorAsState(
                        targetValue = when {
                            checked -> c.onAccent
                            isElim -> c.inkSubtle
                            else -> textCol
                        },
                        animationSpec = MockMotion.fastTween(180),
                        label = "optFg",
                    )
                    val optBorder by animateColorAsState(
                        targetValue = if (checked) Color.Transparent else c.borderSubtle,
                        animationSpec = MockMotion.fastTween(180),
                        label = "optBorder",
                    )
                    val optAlpha by animateFloatAsState(
                        targetValue = if (isElim) 0.52f else 1f,
                        animationSpec = MockMotion.fastTween(180),
                        label = "optAlpha",
                    )
                    Row(
                        Modifier
                            .weight(1f)
                            .graphicsLayer { alpha = optAlpha }
                            .mockPressScale(optInteraction, enabled = enabled, pressedScale = 0.94f)
                            .height(40.dp)
                            .clip(controlShape)
                            .background(optBg)
                            .border(1.dp, optBorder, controlShape)
                            .combinedClickable(
                                enabled = enabled,
                                interactionSource = optInteraction,
                                indication = null,
                                role = if (isMulti) Role.Checkbox else Role.RadioButton,
                                onClick = { onToggleOption(letter) },
                                onLongClick = { onToggleEliminate(letter) },
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        AnimatedVisibility(
                            visible = checked,
                            enter = fadeIn(MockMotion.fastTween(140)) + scaleIn(initialScale = 0.5f, animationSpec = MockMotion.snappySpring()),
                            exit = fadeOut(MockMotion.fastTween(100)) + scaleOut(targetScale = 0.5f, animationSpec = MockMotion.fastTween(100)),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(XnotesIcons.check, null, tint = optFg, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(5.dp))
                            }
                        }
                        if (!checked && isMulti) {
                            Box(
                                Modifier
                                    .size(13.dp)
                                    .clip(MaterialTheme.shapes.extraSmall)
                                    .background(c.track),
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            letter,
                            color = optFg,
                            textDecoration = if (isElim) TextDecoration.LineThrough else TextDecoration.None,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestionPalettePanel(
    attempt: MockAttempt,
    activeSubject: JeeSubject,
    onJump: (Int) -> Unit,
    onSubmit: () -> Unit,
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val c = mockColors()
    val textCol = c.ink
    val dimCol = c.inkMuted
    val borderCol = c.border
    var showAllSubjects by remember { mutableStateOf(false) }
    val counts = remember(attempt.questions) { attempt.countByState() }

    Column(modifier.background(c.surface)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.mock_palette_title),
                color = textCol,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (attempt.subjects.size > 1) {
                MockChip(if (showAllSubjects) "All" else activeSubject.shortLabel, showAllSubjects) {
                    showAllSubjects = !showAllSubjects
                }
            }
            if (onClose != null) {
                Spacer(Modifier.width(4.dp))
                ExplorerIcon(XnotesIcons.close, stringResource(R.string.mock_close), onClick = onClose)
            }
        }
        HorizontalDivider(color = borderCol)

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PaletteLegendRows(counts = counts, verbose = false)
            var paletteFilter by remember(attempt.attemptId) { mutableStateOf(PaletteFilter.ALL) }
            val subjectsToShow = if (showAllSubjects) attempt.subjects else listOf(activeSubject)
            val scopedQuestions = remember(attempt.questions, subjectsToShow) {
                attempt.questions.mapIndexedNotNull { i, q -> if (q.subject in subjectsToShow) i to q else null }
            }
            val leftCount = scopedQuestions.count { (_, q) ->
                q.paletteState == PaletteState.NOT_ANSWERED || q.paletteState == PaletteState.NOT_VISITED || q.paletteState == PaletteState.MARKED
            }
            val markedCount = scopedQuestions.count { (_, q) ->
                q.paletteState == PaletteState.MARKED || q.paletteState == PaletteState.ANSWERED_AND_MARKED
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                MockChip(
                    "${stringResource(R.string.mock_palette_filter_all)} (${scopedQuestions.size})",
                    paletteFilter == PaletteFilter.ALL,
                ) { paletteFilter = PaletteFilter.ALL }
                MockChip(
                    "${stringResource(R.string.mock_palette_filter_unanswered)} ($leftCount)",
                    paletteFilter == PaletteFilter.UNANSWERED,
                ) { paletteFilter = PaletteFilter.UNANSWERED }
                MockChip(
                    "${stringResource(R.string.mock_palette_filter_marked)} ($markedCount)",
                    paletteFilter == PaletteFilter.MARKED,
                ) { paletteFilter = PaletteFilter.MARKED }
            }
            HorizontalDivider(color = c.borderSubtle)

            var anyShown = false
            for (subj in subjectsToShow) {
                val indexed = scopedQuestions.filter { (_, q) ->
                    q.subject == subj && when (paletteFilter) {
                        PaletteFilter.ALL -> true
                        PaletteFilter.UNANSWERED -> q.paletteState == PaletteState.NOT_ANSWERED || q.paletteState == PaletteState.NOT_VISITED || q.paletteState == PaletteState.MARKED
                        PaletteFilter.MARKED -> q.paletteState == PaletteState.MARKED || q.paletteState == PaletteState.ANSWERED_AND_MARKED
                    }
                }
                if (indexed.isEmpty()) continue
                anyShown = true
                val bySection = indexed.groupBy { it.second.sectionIndex }.toSortedMap()
                for ((_, list) in bySection) {
                    val sample = list.first().second
                    Text(
                        if (showAllSubjects) "${subj.shortLabel} · ${sample.sectionCode}" else "${sample.sectionCode} — ${sample.kind.shortLabel}",
                        color = dimCol,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for ((idx, q) in list) {
                            PaletteBadgeTile(
                                state = q.paletteState,
                                label = q.number.toString(),
                                active = idx == attempt.currentIndex,
                                size = 36.dp,
                                onClick = { onJump(idx) },
                            )
                        }
                    }
                }
            }
            if (!anyShown) {
                Text(
                    stringResource(R.string.mock_no_matching_questions),
                    color = c.inkSubtle,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
            }
        }

        HorizontalDivider(color = borderCol)
        Box(Modifier.fillMaxWidth().padding(10.dp), contentAlignment = Alignment.Center) {
            MockButton(
                stringResource(R.string.mock_submit_test),
                primary = true,
                modifier = Modifier.fillMaxWidth(),
                onClick = onSubmit,
            )
        }
    }
}

@Composable
internal fun PaletteLegendRows(counts: Map<PaletteState, Int>?, verbose: Boolean) {
    val c = mockColors()
    val entries = listOf(
        Triple(PaletteState.ANSWERED, "Answered", "You have answered the question."),
        Triple(PaletteState.NOT_ANSWERED, "Not answered", "Visited, no answer saved yet."),
        Triple(PaletteState.NOT_VISITED, "Not visited", "Not opened yet."),
        Triple(PaletteState.MARKED, "Marked", "Marked for review (no answer saved)."),
        Triple(PaletteState.ANSWERED_AND_MARKED, "Ans & marked", "Answered & marked for review — evaluated on submit."),
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for ((state, shortLabel, longLabel) in entries) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PaletteBadgeTile(
                    state = state,
                    label = counts?.get(state)?.toString() ?: "1",
                    active = false,
                    size = 24.dp,
                    onClick = null,
                )
                Text(
                    if (verbose) "$shortLabel — $longLabel" else shortLabel,
                    color = if (verbose) c.ink else c.inkMuted,
                    fontSize = if (verbose) 12.sp else 11.5.sp,
                    lineHeight = 16.sp,
                )
            }
        }
    }
}

@Composable
private fun PaletteBadgeTile(
    state: PaletteState,
    label: String,
    active: Boolean,
    size: Dp,
    onClick: (() -> Unit)?,
) {
    val c = mockColors()
    val targetBg = if (active && state == PaletteState.NOT_VISITED) c.selBg else when (state) {
        PaletteState.NOT_VISITED -> c.surfaceSubtle
        PaletteState.NOT_ANSWERED -> c.badgeUnanswered
        PaletteState.ANSWERED -> c.badgeAnswered
        PaletteState.MARKED, PaletteState.ANSWERED_AND_MARKED -> c.badgeMarked
    }
    val targetFg = when {
        active && state == PaletteState.NOT_VISITED -> c.selFg
        state == PaletteState.NOT_VISITED -> c.ink
        else -> Color.White
    }
    val bg by animateColorAsState(targetBg, MockMotion.fastTween(180), label = "palBg")
    val fg by animateColorAsState(targetFg, MockMotion.fastTween(180), label = "palFg")
    val activeScale by animateFloatAsState(
        targetValue = if (active && onClick != null) 1.06f else 1f,
        animationSpec = MockMotion.snappySpring(),
        label = "palScale",
    )
    val shape = when (state) {
        PaletteState.MARKED, PaletteState.ANSWERED_AND_MARKED -> CircleShape
        PaletteState.ANSWERED -> NtaAnsweredShape
        PaletteState.NOT_ANSWERED -> NtaNotAnsweredShape
        PaletteState.NOT_VISITED -> MaterialTheme.shapes.extraSmall
    }
    val borderColor = if (state == PaletteState.NOT_VISITED) c.border else Color.Transparent
    val interactionSource = remember { MutableInteractionSource() }
    val tile: @Composable () -> Unit = {
        Box(
            Modifier
                .graphicsLayer { scaleX = activeScale; scaleY = activeScale }
                .then(if (onClick != null) Modifier.mockPressScale(interactionSource, pressedScale = 0.90f) else Modifier)
                .size(size)
                .clip(shape)
                .background(bg)
                .then(if (!active && borderColor != Color.Transparent) Modifier.border(1.dp, borderColor, shape) else Modifier)
                .then(
                    if (onClick != null) Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        role = Role.Button,
                        onClick = onClick,
                    ) else Modifier
                ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                color = fg,
                fontSize = if (size >= 34.dp) 12.5.sp else 10.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            if (state == PaletteState.ANSWERED_AND_MARKED) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(2.dp)
                        .size(if (size >= 34.dp) 9.dp else 7.dp)
                        .clip(CircleShape)
                        .background(c.badgeMarkedDot)
                        .border(1.dp, c.badgeMarked, CircleShape),
                )
            }
        }
    }
    if (onClick != null) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            tile()
            Box(
                Modifier
                    .width(if (active) 16.dp else 0.dp)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(if (active) c.accent else Color.Transparent),
            )
        }
    } else {
        tile()
    }
}

@Composable
private fun SubmitConfirmDialog(
    attempt: MockAttempt,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val c = mockColors()
    val textCol = c.ink
    val dimCol = c.inkMuted
    val borderCol = c.border

    SheetDialog(
        title = stringResource(R.string.mock_submit_dialog_title),
        onDismiss = onDismiss,
        width = 460.dp,
        text = stringResource(R.string.mock_submit_dialog_body, MockExamEngine.formatClock(attempt.remainingSeconds)),
        action = {
            MockButton(stringResource(R.string.mock_keep_going), primary = false, compact = true, onClick = onDismiss)
            Spacer(Modifier.width(8.dp))
            MockButton(stringResource(R.string.mock_submit_confirm), primary = true, compact = true, onClick = onConfirm)
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth()) {
                TableCell("Subject", Modifier.weight(1.4f), bold = true, color = dimCol, align = TextAlign.Start)
                TableCell("Ans", Modifier.weight(0.7f), bold = true, color = c.positive)
                TableCell("Unans", Modifier.weight(0.8f), bold = true, color = c.danger)
                TableCell("Mark", Modifier.weight(0.7f), bold = true, color = c.review)
                TableCell("Left", Modifier.weight(0.7f), bold = true, color = dimCol)
            }
            HorizontalDivider(color = borderCol)
            for (subj in attempt.subjects) {
                val list = attempt.questions.filter { it.subject == subj }
                val ans = list.count { it.paletteState == PaletteState.ANSWERED || it.paletteState == PaletteState.ANSWERED_AND_MARKED }
                val unans = list.count { it.paletteState == PaletteState.NOT_ANSWERED }
                val marked = list.count { it.paletteState == PaletteState.MARKED }
                val notVis = list.count { it.paletteState == PaletteState.NOT_VISITED }
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                    TableCell(subj.shortLabel, Modifier.weight(1.4f), color = textCol, align = TextAlign.Start)
                    TableCell(ans.toString(), Modifier.weight(0.7f), color = textCol, bold = true)
                    TableCell(unans.toString(), Modifier.weight(0.8f), color = textCol)
                    TableCell(marked.toString(), Modifier.weight(0.7f), color = textCol)
                    TableCell(notVis.toString(), Modifier.weight(0.7f), color = dimCol)
                }
            }
            val totalAns = attempt.questions.count { it.isAnswered }
            HorizontalDivider(color = borderCol)
            Text(
                "Total attempted (incl. Ans & Marked): $totalAns / ${attempt.questions.size}",
                color = textCol,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

private enum class ReviewTab { ANALYSIS, ANSWER_KEY, SOLUTIONS }
internal enum class ReviewFilter(val label: String) {
    ALL("All"),
    WRONG("Wrong"),
    UNATTEMPTED("Skipped"),
    PARTIAL("Partial"),
    CORRECT("Correct"),
    MARKED("Marked"),
    PENDING("Needs key"),
}

internal fun matchesReviewFilter(qs: QuestionScore, filter: ReviewFilter): Boolean = when (filter) {
    ReviewFilter.ALL -> true
    ReviewFilter.WRONG -> qs.outcome == GradeOutcome.WRONG
    ReviewFilter.UNATTEMPTED -> qs.outcome == GradeOutcome.UNATTEMPTED
    ReviewFilter.PARTIAL -> qs.outcome == GradeOutcome.PARTIAL
    ReviewFilter.CORRECT -> qs.outcome == GradeOutcome.CORRECT
    ReviewFilter.MARKED -> qs.question.markedForReview
    ReviewFilter.PENDING -> qs.outcome == GradeOutcome.PENDING_KEY
}

/** Post-submission scorecard and live ExamSIDE solution review screen. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MockReviewScreen(
    session: MockExamSession,
    attempt: MockAttempt,
    compactPane: Boolean,
    mounted: Boolean,
    onBack: () -> Unit,
    onRetake: () -> Unit,
    onOpenThemePicker: () -> Unit = {},
    onOpenRoughSheet: (() -> Unit)?,
    onOpenExamSideUrl: ((String) -> Unit)?,
    onSwapSides: (() -> Unit)?,
    onExpand: (() -> Unit)?,
    onClose: (() -> Unit)?,
) {
    val c = mockColors()
    val accent = c.accent
    val textCol = c.ink
    val dimCol = c.inkMuted
    val borderCol = c.border
    val headerBg = if (compactPane) c.headerCompact else c.header

    val report = remember(attempt.questions) { MockExamEngine.evaluate(attempt) }
    val analytics = remember(attempt, session.history, report) {
        MockExamAnalytics.analyze(attempt, session.history, precomputedReport = report)
    }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val shareTitle = stringResource(R.string.mock_share_report)
    val copiedMsg = stringResource(R.string.mock_report_copied)
    var tab by remember(attempt.attemptId) { mutableStateOf(ReviewTab.ANALYSIS) }
    var filter by remember(attempt.attemptId) { mutableStateOf(ReviewFilter.ALL) }
    var reviewIndex by remember(attempt.attemptId) { mutableIntStateOf(0) }

    LaunchedEffect(attempt.attemptId, tab, reviewIndex, mounted) {
        if (mounted && tab == ReviewTab.SOLUTIONS && reviewIndex in attempt.questions.indices) {
            session.jumpTo(reviewIndex)
        }
    }

    Column(Modifier.fillMaxSize().background(c.canvas)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = if (compactPane) 48.dp else 54.dp)
                .background(headerBg)
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ExplorerIcon(XnotesIcons.prev, stringResource(R.string.back), onClick = onBack)
            Column(Modifier.weight(1f)) {
                Text(attempt.title, color = textCol, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val deltaSuffix = analytics.comparison.deltaMarksVsPrev?.let { " (${MockExamAnalytics.formatSignedInt(it)})" } ?: ""
                Text("${report.totalMarks}/${report.maxMarks}$deltaSuffix · ${attempt.exam.label}", color = dimCol, fontSize = 11.sp, maxLines = 1)
            }
            ExplorerIcon(XnotesIcons.share, shareTitle) {
                val summary = MockExamAnalytics.formatSummaryText(analytics)
                val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_SUBJECT, attempt.title)
                    putExtra(android.content.Intent.EXTRA_TEXT, summary)
                }
                val launched = runCatching {
                    ctx.startActivity(
                        android.content.Intent.createChooser(intent, shareTitle)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }.isSuccess
                if (!launched) {
                    runCatching {
                        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText(attempt.title, summary))
                        android.widget.Toast.makeText(ctx, copiedMsg, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            ExplorerIcon(XnotesIcons.rotateRight, stringResource(R.string.mock_retake), onClick = onRetake)
            if (!compactPane) {
                ExplorerIcon(
                    XnotesIcons.palette,
                    stringResource(R.string.mock_switch_theme),
                    tint = if (session.themeStyle != MockThemeStyle.APP) accent else dimCol,
                    onClick = onOpenThemePicker,
                )
            }
            if (!compactPane && onOpenRoughSheet != null) {
                ExplorerIcon(XnotesIcons.split, stringResource(R.string.mock_rough_sheet_hint), onClick = onOpenRoughSheet)
            }
            if (compactPane) {
                if (onSwapSides != null) ExplorerIcon(XnotesIcons.swapSides, stringResource(R.string.examside_swap_sides), onClick = onSwapSides)
                if (onExpand != null) ExplorerIcon(XnotesIcons.fullscreen, stringResource(R.string.examside_expand), onClick = onExpand)
                if (onClose != null) ExplorerIcon(XnotesIcons.close, stringResource(R.string.mock_close_pane), onClick = onClose)
            }
        }
        // Dedicated 3-tab switcher so titles never truncate on narrow phones or split screen.
        Row(
            Modifier
                .fillMaxWidth()
                .background(headerBg)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            MockSegmented(
                options = listOf(
                    ReviewTab.ANALYSIS to stringResource(R.string.mock_review_summary),
                    ReviewTab.ANSWER_KEY to stringResource(R.string.mock_review_answer_key),
                    ReviewTab.SOLUTIONS to stringResource(R.string.mock_review_solutions),
                ),
                selected = tab,
                onSelect = { tab = it },
                fillWidth = true,
                modifier = Modifier.widthIn(max = 520.dp),
            )
        }
        HorizontalDivider(color = borderCol)

        AnimatedContent(
            targetState = tab,
            transitionSpec = {
                val forward = targetState.ordinal >= initialState.ordinal
                val shift = if (forward) 1 else -1
                (fadeIn(MockMotion.mediumTween(220)) + slideInHorizontally(MockMotion.mediumTween(240)) { it / 12 * shift })
                    .togetherWith(fadeOut(MockMotion.fastTween(150)) + slideOutHorizontally(MockMotion.fastTween(180)) { -it / 14 * shift })
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            label = "reviewTab",
        ) { activeTab ->
            when (activeTab) {
                ReviewTab.ANALYSIS -> {
                    Box(Modifier.fillMaxSize()) {
                        MockAnalysisTab(
                            analytics = analytics,
                            session = session,
                            compactPane = compactPane,
                            onOpenAnswerKey = { tab = ReviewTab.ANSWER_KEY },
                            onReviewPending = {
                                filter = ReviewFilter.PENDING
                                reviewIndex = report.byQuestion.firstOrNull { it.outcome == GradeOutcome.PENDING_KEY }?.index ?: 0
                                tab = ReviewTab.SOLUTIONS
                            },
                            onReviewWrong = {
                                filter = ReviewFilter.WRONG
                                reviewIndex = report.byQuestion.firstOrNull { it.outcome == GradeOutcome.WRONG }?.index ?: 0
                                tab = ReviewTab.SOLUTIONS
                            },
                            onRetryWrong = { session.startMistakeDrill(attempt) },
                            onRetryWrongAndSkipped = { session.startMistakeDrill(attempt, includeSkipped = true) },
                            onOpenSolutions = {
                                filter = ReviewFilter.ALL
                                tab = ReviewTab.SOLUTIONS
                            },
                            onDrillSubject = { subj, keys -> session.focusSubjectPriority(attempt.exam, subj, keys) },
                            onDrillChapters = { keys -> session.focusWeakChapters(attempt.exam, keys) },
                            onVerifyExamSide = onOpenExamSideUrl?.let { open -> { open(ExamSideUrl.HOME_URL) } },
                        )
                    }
                }
                ReviewTab.ANSWER_KEY -> {
                    Box(Modifier.fillMaxSize()) {
                        MockAnswerKeyTab(
                            attempt = attempt,
                            report = report,
                            session = session,
                            onOpenQuestion = { idx ->
                                filter = ReviewFilter.ALL
                                reviewIndex = idx
                                tab = ReviewTab.SOLUTIONS
                            },
                            onVerifyExamSide = onOpenExamSideUrl?.let { open -> { open(ExamSideUrl.HOME_URL) } },
                        )
                    }
                }
                ReviewTab.SOLUTIONS -> {
                    // Solutions review tab
                    val filtered = remember(report.byQuestion, filter) {
                        report.byQuestion.filter { matchesReviewFilter(it, filter) }
                    }
                    val selectedScore = report.byQuestion.getOrNull(reviewIndex)
                    val filteredPos = filtered.indexOfFirst { it.index == reviewIndex }
                    Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(c.surfaceSubtle)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (f in ReviewFilter.entries) {
                        val cnt = report.byQuestion.count { matchesReviewFilter(it, f) }
                        if (f != ReviewFilter.ALL && cnt == 0) continue
                        MockChip("${f.label} ($cnt)", filter == f) {
                            filter = f
                            val first = report.byQuestion.firstOrNull { matchesReviewFilter(it, f) }
                            if (first != null) reviewIndex = first.index
                        }
                    }
                }
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(c.surface)
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    val numShape = MaterialTheme.shapes.extraSmall
                    for (qs in filtered) {
                        val col = outcomeColor(qs.outcome, c)
                        val active = qs.index == reviewIndex
                        val tileMarks = MockExamEngine.formatMarksCompact(qs)
                        val tileInteraction = remember { MutableInteractionSource() }
                        val tileBg by animateColorAsState(
                            targetValue = if (active) c.accent else col.copy(alpha = if (c.isDark) 0.16f else 0.10f),
                            animationSpec = MockMotion.fastTween(180),
                            label = "revTileBg",
                        )
                        val tileBorder by animateColorAsState(
                            targetValue = if (active) Color.Transparent else col.copy(alpha = 0.28f),
                            animationSpec = MockMotion.fastTween(180),
                            label = "revTileBorder",
                        )
                        val tileNumCol by animateColorAsState(
                            targetValue = if (active) c.onAccent else c.ink,
                            animationSpec = MockMotion.fastTween(180),
                            label = "revTileNum",
                        )
                        val tileMarkCol by animateColorAsState(
                            targetValue = if (active) c.onAccent.copy(alpha = 0.92f) else col,
                            animationSpec = MockMotion.fastTween(180),
                            label = "revTileMark",
                        )
                        Column(
                            Modifier
                                .mockPressScale(tileInteraction, pressedScale = 0.92f)
                                .widthIn(min = 42.dp)
                                .heightIn(min = 44.dp)
                                .clip(numShape)
                                .background(tileBg)
                                .border(1.dp, tileBorder, numShape)
                                .clickable(
                                    interactionSource = tileInteraction,
                                    indication = null,
                                ) { reviewIndex = qs.index }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                qs.question.number.toString(),
                                color = tileNumCol,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                            )
                            Text(
                                tileMarks,
                                color = tileMarkCol,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                HorizontalDivider(color = borderCol)

                if (selectedScore != null) {
                    val q = selectedScore.question
                    val col = outcomeColor(selectedScore.outcome, c)
                    var editingSolutionKey by remember(attempt.attemptId) { mutableStateOf(false) }
                    val reviewAccentHex = remember(accent, session.nightInvert) {
                        if (session.nightInvert) null
                        else String.format(Locale.US, "#%06X", accent.toArgb() and 0xFFFFFF)
                    }
                    LaunchedEffect(
                        attempt.attemptId,
                        q.id,
                        q.answerKey,
                        q.response,
                        session.questionReady,
                        tab,
                        reviewAccentHex,
                    ) {
                        if (tab == ReviewTab.SOLUTIONS && session.questionReady) {
                            val correct = (q.answerKey as? AnswerKey.Options)?.correct.orEmpty()
                            session.syncReviewToWebView(
                                chosen = q.response.selectedOptions,
                                correct = correct,
                                accentHex = reviewAccentHex,
                            )
                        }
                    }
                    if (editingSolutionKey) {
                        SetAnswerKeyDialog(
                            question = q,
                            onDismiss = { editingSolutionKey = false },
                            onSave = { key ->
                                session.setManualAnswerKey(selectedScore.index, key)
                                editingSolutionKey = false
                            },
                        )
                    }
                    val verdictText = when (selectedScore.outcome) {
                        GradeOutcome.CORRECT -> "${outcomeLabel(selectedScore.outcome)} · +${selectedScore.marks} gained"
                        GradeOutcome.PARTIAL -> "${outcomeLabel(selectedScore.outcome)} · +${selectedScore.marks}/${selectedScore.maxMarks} gained"
                        GradeOutcome.WRONG -> if (selectedScore.marks < 0) "${outcomeLabel(selectedScore.outcome)} · \u2212${kotlin.math.abs(selectedScore.marks)} lost" else "${outcomeLabel(selectedScore.outcome)} · 0 marks"
                        GradeOutcome.UNATTEMPTED -> "${outcomeLabel(selectedScore.outcome)} · 0 marks"
                        GradeOutcome.PENDING_KEY -> "${outcomeLabel(selectedScore.outcome)} · ?"
                    }
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .background(c.surfaceSubtle)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (filteredPos > 0) {
                                ExplorerIcon(XnotesIcons.prev, stringResource(R.string.mock_prev)) {
                                    reviewIndex = filtered[filteredPos - 1].index
                                }
                            }
                            Text("Q${q.number}", color = textCol, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            if (filteredPos in 0 until filtered.lastIndex) {
                                ExplorerIcon(XnotesIcons.next, stringResource(R.string.mock_next)) {
                                    reviewIndex = filtered[filteredPos + 1].index
                                }
                            }
                            MockTag(verdictText, col)
                            Spacer(Modifier.weight(1f))
                            QuestionTextZoomControl(
                                zoom = session.questionTextZoom,
                                onSmaller = { session.adjustQuestionTextZoom(-10) },
                                onLarger = { session.adjustQuestionTextZoom(10) },
                                onReset = session::resetQuestionTextZoom,
                            )
                            ExplorerIcon(
                                XnotesIcons.contrast,
                                stringResource(R.string.mock_night_invert),
                                tint = if (session.nightInvert) accent else null,
                            ) { session.toggleNightInvert() }
                            if (onOpenExamSideUrl != null) {
                                ExplorerIcon(XnotesIcons.externalLink, stringResource(R.string.mock_open_examside)) {
                                    onOpenExamSideUrl(q.url)
                                }
                            }
                        }
                        val metaLine = buildList {
                            add(q.subject.shortLabel)
                            add(MockExamEngine.formatDurationShort(q.spentSeconds))
                            if (q.chapterTitle.isNotBlank()) add(q.chapterTitle)
                            if (q.examLabel.isNotBlank() && q.examLabel != q.chapterTitle) add(q.examLabel)
                            add(q.marking.compactSummary())
                        }.joinToString(" · ")
                        Text(
                            metaLine,
                            color = dimCol,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        // Side-by-side Yours vs. Correct comparison strip + jump-to-solution / edit key.
                        val boxShape = RoundedCornerShape(8.dp)
                        val yourAnswer = if (q.isAnswered) q.response.display(q.kind) else stringResource(R.string.mock_score_skipped)
                        val hasKey = q.answerKey != null
                        val keyAnswer = q.answerKey?.display() ?: when {
                            session.refreshingKeys -> stringResource(R.string.mock_key_checking)
                            q.manualOverride == ManualOverride.CORRECT -> "Marked right"
                            q.manualOverride == ManualOverride.WRONG -> "Marked wrong"
                            else -> stringResource(R.string.mock_key_tap_to_set)
                        }
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(boxShape)
                                    .background(col.copy(alpha = if (c.isDark) 0.14f else 0.08f))
                                    .border(1.dp, col.copy(alpha = if (c.isDark) 0.28f else 0.20f), boxShape)
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                            ) {
                                Text(stringResource(R.string.mock_your_answer), color = dimCol, fontSize = 10.sp)
                                Text(
                                    yourAnswer,
                                    color = if (q.isAnswered) col else dimCol,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = if (q.isAnswered) FontFamily.Monospace else FontFamily.Default,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Column(
                                Modifier
                                    .weight(1f)
                                    .clip(boxShape)
                                    .background(
                                        if (hasKey) c.positive.copy(alpha = if (c.isDark) 0.14f else 0.08f)
                                        else c.surface,
                                    )
                                    .border(
                                        1.dp,
                                        if (hasKey) c.positive.copy(alpha = if (c.isDark) 0.30f else 0.22f)
                                        else borderCol,
                                        boxShape,
                                    )
                                    .clickable(role = Role.Button) { editingSolutionKey = true }
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                            ) {
                                val keyLabelSuffix = when {
                                    hasKey && q.keyAutoDetected -> " · ${stringResource(R.string.mock_key_verified)}"
                                    hasKey -> " · ${stringResource(R.string.mock_key_manual)}"
                                    else -> ""
                                }
                                Text("${stringResource(R.string.mock_correct_answer)}$keyLabelSuffix", color = dimCol, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    keyAnswer,
                                    color = if (hasKey) c.positive else dimCol,
                                    fontSize = 13.sp,
                                    fontWeight = if (hasKey) FontWeight.Bold else FontWeight.Medium,
                                    fontFamily = if (hasKey) FontFamily.Monospace else FontFamily.Default,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            MockButton(
                                label = stringResource(R.string.mock_jump_to_solution),
                                primary = true,
                                compact = true,
                                horizontalPadding = 10.dp,
                            ) { session.scrollToSolutionInWebView() }
                        }
                        if (!hasKey || q.manualOverride != ManualOverride.NONE) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                itemVerticalAlignment = Alignment.CenterVertically,
                            ) {
                                MockButton(
                                    label = stringResource(R.string.mock_set_key),
                                    primary = false,
                                    compact = true,
                                    horizontalPadding = 10.dp,
                                ) { editingSolutionKey = true }
                                MockButton(
                                    label = "Mark right",
                                    primary = q.manualOverride == ManualOverride.CORRECT,
                                    tint = c.positive,
                                    compact = true,
                                    horizontalPadding = 10.dp,
                                ) {
                                    session.setManualOverride(selectedScore.index, if (q.manualOverride == ManualOverride.CORRECT) ManualOverride.NONE else ManualOverride.CORRECT)
                                }
                                MockButton(
                                    label = "Mark wrong",
                                    primary = q.manualOverride == ManualOverride.WRONG,
                                    tint = c.danger,
                                    compact = true,
                                    horizontalPadding = 10.dp,
                                ) {
                                    session.setManualOverride(selectedScore.index, if (q.manualOverride == ManualOverride.WRONG) ManualOverride.NONE else ManualOverride.WRONG)
                                }
                                if (q.manualOverride != ManualOverride.NONE) {
                                    MockButton(
                                        label = "Auto",
                                        primary = false,
                                        compact = true,
                                        horizontalPadding = 10.dp,
                                    ) {
                                        session.setManualOverride(selectedScore.index, ManualOverride.NONE)
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = borderCol)
                    MockQuestionWebView(
                        session = session,
                        mounted = mounted && tab == ReviewTab.SOLUTIONS,
                        onVerifyExamSide = onOpenExamSideUrl?.let { open -> { open(ExamSideUrl.HOME_URL) } },
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            }
            }
        }
        }
    }
}

@Composable
internal fun BreakdownTable(rows: List<BucketStats>) {
    val c = mockColors()
    val textCol = c.ink
    val dimCol = c.inkMuted
    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Row(
            Modifier.fillMaxWidth().background(c.surfaceSubtle).padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            TableCell("Name", Modifier.weight(2.0f), bold = true, color = dimCol, align = TextAlign.Start)
            TableCell("Score", Modifier.weight(0.95f), bold = true, color = dimCol, align = TextAlign.End)
            TableCell("C/P/W", Modifier.weight(0.95f), bold = true, color = dimCol, align = TextAlign.End)
            TableCell("Acc", Modifier.weight(0.7f), bold = true, color = dimCol, align = TextAlign.End)
            TableCell("Time", Modifier.weight(0.8f), bold = true, color = dimCol, align = TextAlign.End)
        }
        for (r in rows) {
            HorizontalDivider(color = c.borderSubtle)
            val acc = r.accuracyPct?.let { String.format(Locale.US, "%.0f%%", it) } ?: "—"
            val cpx = "${r.correct}/${r.partial}/${r.wrong}"
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TableCell(r.label, Modifier.weight(2.0f), color = textCol, align = TextAlign.Start)
                TableCell("${r.marks}/${r.maxMarks}", Modifier.weight(0.95f), color = textCol, bold = true, align = TextAlign.End)
                TableCell(cpx, Modifier.weight(0.95f), color = dimCol, align = TextAlign.End)
                TableCell(acc, Modifier.weight(0.7f), color = dimCol, align = TextAlign.End)
                TableCell(MockExamEngine.formatDurationShort(r.spentSeconds), Modifier.weight(0.8f), color = c.inkSubtle, align = TextAlign.End)
            }
        }
    }
}

@Composable
private fun TableCell(
    text: String,
    modifier: Modifier,
    color: Color,
    bold: Boolean = false,
    align: TextAlign = TextAlign.Center,
) {
    Text(
        text = text,
        color = color,
        fontSize = 12.sp,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
        textAlign = align,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(horizontal = 2.dp),
    )
}

internal fun outcomeColor(outcome: GradeOutcome, c: MockPalette): Color = when (outcome) {
    GradeOutcome.CORRECT -> c.positive
    GradeOutcome.PARTIAL -> c.warning
    GradeOutcome.WRONG -> c.danger
    GradeOutcome.PENDING_KEY -> c.review
    GradeOutcome.UNATTEMPTED -> c.inkMuted
}

internal fun outcomeLabel(outcome: GradeOutcome): String = when (outcome) {
    GradeOutcome.CORRECT -> "Correct"
    GradeOutcome.PARTIAL -> "Partial"
    GradeOutcome.WRONG -> "Wrong"
    GradeOutcome.PENDING_KEY -> "Needs key"
    GradeOutcome.UNATTEMPTED -> "Skipped"
}

@Composable
internal fun MockQuestionWebView(
    session: MockExamSession,
    mounted: Boolean,
    modifier: Modifier = Modifier,
    onVerifyExamSide: (() -> Unit)? = null,
) {
    val c = mockColors()
    Box(modifier.background(c.canvas)) {
        if (mounted && (session.webViewAlive || session.questionError == null)) {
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
        val overlayState = when {
            session.questionError != null -> 1
            session.questionNeedsChallenge -> 2
            session.questionIsolationFailed -> 3
            session.questionLoading || !session.questionReady -> 4
            else -> 0
        }
        AnimatedContent(
            targetState = overlayState,
            transitionSpec = {
                (fadeIn(MockMotion.mediumTween(200)) + scaleIn(initialScale = 0.97f, animationSpec = MockMotion.fastTween(200)))
                    .togetherWith(fadeOut(MockMotion.fastTween(150)) + scaleOut(targetScale = 0.98f, animationSpec = MockMotion.fastTween(150)))
            },
            modifier = Modifier.fillMaxSize(),
            label = "webViewOverlay",
        ) { state ->
            when (state) {
                1 -> {
                    val err = session.questionError.orEmpty()
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(XnotesIcons.graduationCap, null, tint = c.danger, modifier = Modifier.size(34.dp))
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.mock_question_load_error), color = c.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        if (err.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(err, color = c.inkMuted, fontSize = 12.sp, textAlign = TextAlign.Center)
                        }
                        Spacer(Modifier.height(12.dp))
                        MockButton(stringResource(R.string.examside_retry), primary = true) {
                            session.reloadCurrentQuestion()
                        }
                    }
                }
                2 -> {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(XnotesIcons.shield, null, tint = c.warning, modifier = Modifier.size(34.dp))
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.mock_question_challenge_title), color = c.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.mock_question_challenge_body), color = c.inkMuted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 360.dp))
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (onVerifyExamSide != null) {
                                MockButton(stringResource(R.string.mock_open_examside_btn), primary = false) {
                                    onVerifyExamSide()
                                }
                            }
                            MockButton(stringResource(R.string.examside_retry), primary = true) {
                                session.reloadCurrentQuestion()
                            }
                        }
                    }
                }
                3 -> {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(XnotesIcons.shieldAlert, null, tint = c.warning, modifier = Modifier.size(34.dp))
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.mock_question_isolate_error_title), color = c.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.mock_question_isolate_error_body), color = c.inkMuted, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 360.dp))
                        val diag = session.questionDiagnostic
                        if (!diag.isNullOrBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                diag,
                                color = c.inkSubtle,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.widthIn(max = 340.dp),
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        MockButton(stringResource(R.string.examside_retry), primary = true) {
                            session.reloadCurrentQuestion()
                        }
                    }
                }
                4 -> {
                    Column(
                        Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp, color = c.accent)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            stringResource(R.string.mock_loading_question),
                            color = c.inkMuted,
                            fontSize = 12.5.sp,
                        )
                    }
                }
                else -> Unit
            }
        }
    }
}

private enum class PaletteFilter { ALL, UNANSWERED, MARKED }

@Composable
private fun QuestionTextZoomControl(
    zoom: Int,
    onSmaller: () -> Unit,
    onLarger: () -> Unit,
    onReset: () -> Unit,
) {
    val c = mockColors()
    val pillShape = RoundedCornerShape(999.dp)
    val canSmaller = zoom > 85
    val canLarger = zoom < 150
    val decInt = remember { MutableInteractionSource() }
    val incInt = remember { MutableInteractionSource() }
    Row(
        Modifier
            .clip(pillShape)
            .background(c.chipFill)
            .border(1.dp, if (zoom != 100) c.accent.copy(alpha = 0.35f) else c.borderSubtle, pillShape)
            .padding(horizontal = 2.dp, vertical = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Tooltip(stringResource(R.string.mock_text_smaller)) {
            Box(
                Modifier
                    .mockPressScale(decInt, enabled = canSmaller, pressedScale = 0.88f)
                    .clip(pillShape)
                    .clickable(
                        interactionSource = decInt,
                        indication = null,
                        enabled = canSmaller,
                        role = Role.Button,
                        onClick = onSmaller,
                    )
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "A\u2212",
                    color = if (canSmaller) c.inkMuted else c.inkSubtle.copy(alpha = 0.45f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        if (zoom != 100) {
            Tooltip(stringResource(R.string.mock_text_reset)) {
                Text(
                    "$zoom%",
                    color = c.accent,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .clip(pillShape)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Button,
                            onClick = onReset,
                        )
                        .padding(horizontal = 3.dp, vertical = 2.dp),
                )
            }
        }
        Tooltip(stringResource(R.string.mock_text_larger)) {
            Box(
                Modifier
                    .mockPressScale(incInt, enabled = canLarger, pressedScale = 0.88f)
                    .clip(pillShape)
                    .clickable(
                        interactionSource = incInt,
                        indication = null,
                        enabled = canLarger,
                        role = Role.Button,
                        onClick = onLarger,
                    )
                    .padding(horizontal = 5.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "A+",
                    color = if (canLarger) c.inkMuted else c.inkSubtle.copy(alpha = 0.45f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
