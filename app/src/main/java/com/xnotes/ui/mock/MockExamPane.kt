package com.xnotes.ui.mock

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.ui.ExamSideUrl
import com.xnotes.ui.ExplorerIcon
import com.xnotes.ui.Tooltip
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.nested
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class HubTab { BUILDER, HISTORY }

/**
 * Built-in JEE Main & JEE Advanced CBT Mock Tests pane powered by live PYQs from ExamSIDE.com.
 * Follows Nitepad's active palette (Light, Dark, OLED, dynamic/custom accent) and corner style,
 * matching [com.xnotes.ui.ExamSidePane]'s container and header geometry.
 */
@Composable
internal fun MockExamPane(
    session: MockExamSession,
    compactPane: Boolean,
    sidebarOpen: Boolean = true,
    onShowSidebar: (() -> Unit)? = null,
    onOpenRoughSheet: (() -> Unit)? = null,
    onOpenExamSideUrl: ((String) -> Unit)? = null,
    onSwapSides: (() -> Unit)? = null,
    onExpand: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    onMessage: ((String) -> Unit)? = null,
    mounted: Boolean = true,
    handleBack: Boolean = false,
    modifier: Modifier = Modifier,
) {
    CompositionLocalProvider(LocalMockThemeStyle provides session.themeStyle) {
        val c = mockColors()
        val deskArgb = c.canvas.toArgb()
        val webTint = session.themeStyle.webTint
        LaunchedEffect(c.isDark, deskArgb, webTint) {
            session.syncTheme(c.isDark, deskArgb, webTint)
        }
        SideEffect {
            session.onMessage = onMessage
        }
        var showThemePicker by remember { mutableStateOf(false) }

        val frameShape = MaterialTheme.shapes.large
        val containerMod = if (compactPane) {
            modifier.fillMaxSize().background(c.canvas)
        } else {
            modifier
                .fillMaxSize()
                .clip(frameShape)
                .background(c.canvas)
                .border(1.dp, c.border, frameShape)
        }

        Box(containerMod) {
        val attempt = session.currentAttempt
        val currentPhaseKey = when (attempt?.phase) {
            null -> "HUB"
            AttemptPhase.INSTRUCTIONS -> "INST:${attempt.attemptId}"
            AttemptPhase.RUNNING, AttemptPhase.PAUSED -> "RUN:${attempt.attemptId}"
            AttemptPhase.SUBMITTED -> "REV:${attempt.attemptId}"
        }
        AnimatedContent(
            targetState = currentPhaseKey to attempt,
            contentKey = { it.first },
            transitionSpec = {
                (fadeIn(MockMotion.mediumTween(260)) + scaleIn(initialScale = 0.985f, animationSpec = MockMotion.mediumTween(260)))
                    .togetherWith(fadeOut(MockMotion.fastTween(180)) + scaleOut(targetScale = 0.99f, animationSpec = MockMotion.fastTween(180)))
            },
            modifier = Modifier.fillMaxSize(),
            label = "mockPhase",
        ) { (slotKey, slotAttempt) ->
            val slotActive = slotKey == currentPhaseKey
            when {
                slotAttempt == null -> MockHubScreen(
                    session = session,
                    compactPane = compactPane,
                    sidebarOpen = sidebarOpen,
                    onShowSidebar = onShowSidebar,
                    onOpenThemePicker = { showThemePicker = true },
                    onOpenExamSideUrl = onOpenExamSideUrl,
                    onSwapSides = onSwapSides,
                    onExpand = onExpand,
                    onClose = onClose,
                )
                slotAttempt.phase == AttemptPhase.INSTRUCTIONS -> {
                    BackHandler(enabled = handleBack && slotActive) { session.discardResumable() }
                    MockInstructionsScreen(
                        attempt = slotAttempt,
                        securitySnapshot = session.securitySnapshot,
                        compactPane = compactPane,
                        onRecheckSecurity = { session.refreshSecurityEnvironment() },
                        onBack = { session.discardResumable() },
                        onStart = { session.beginExam() },
                    )
                }
                slotAttempt.phase == AttemptPhase.SUBMITTED -> {
                    BackHandler(enabled = handleBack && slotActive) { session.closeCurrentAttemptToHub() }
                    MockReviewScreen(
                        session = session,
                        attempt = slotAttempt,
                        compactPane = compactPane,
                        mounted = mounted && slotActive,
                        onBack = { session.closeCurrentAttemptToHub() },
                        onRetake = { session.retakeAttempt(slotAttempt) },
                        onOpenThemePicker = { showThemePicker = true },
                        onOpenRoughSheet = onOpenRoughSheet,
                        onOpenExamSideUrl = onOpenExamSideUrl,
                        onSwapSides = onSwapSides,
                        onExpand = onExpand,
                        onClose = onClose,
                    )
                }
                else -> MockRunnerScreen(
                    session = session,
                    attempt = slotAttempt,
                    compactPane = compactPane,
                    mounted = mounted && slotActive,
                    handleBack = handleBack && slotActive,
                    onOpenThemePicker = { showThemePicker = true },
                    onOpenRoughSheet = onOpenRoughSheet,
                    onVerifyExamSide = onOpenExamSideUrl?.let { open ->
                        {
                            // Pause without recording a leave and open the ExamSIDE home page (never q.url)
                            // so the user can pass Cloudflare verification without exposing solutions.
                            session.pauseExam(recordLeave = false)
                            open(ExamSideUrl.HOME_URL)
                        }
                    },
                    onSwapSides = onSwapSides,
                    onExpand = onExpand,
                    onClose = onClose,
                )
            }
        }
        if (showThemePicker) {
            MockThemePickerDialog(
                selected = session.themeStyle,
                onSelect = { session.setThemeStyle(it) },
                onDismiss = { showThemePicker = false },
            )
        }
        }
    }
}

@Composable
private fun MockHubScreen(
    session: MockExamSession,
    compactPane: Boolean,
    sidebarOpen: Boolean,
    onShowSidebar: (() -> Unit)?,
    onOpenThemePicker: () -> Unit,
    onOpenExamSideUrl: ((String) -> Unit)?,
    onSwapSides: (() -> Unit)?,
    onExpand: (() -> Unit)?,
    onClose: (() -> Unit)?,
) {
    val c = mockColors()
    var tab by remember { mutableStateOf(HubTab.BUILDER) }
    val cfg = session.config

    LaunchedEffect(cfg.exam, cfg.mode) {
        if (cfg.mode == MockSourceMode.PAST_PAPER) {
            session.refreshPastPapers(cfg.exam)
        }
    }

    val headerBg = if (compactPane) c.headerCompact else c.header
    val headerHeight = if (compactPane) 48.dp else 54.dp

    Column(Modifier.fillMaxSize().background(c.canvas)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(headerHeight)
                .background(headerBg)
                .padding(horizontal = if (compactPane) 6.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!compactPane && !sidebarOpen && onShowSidebar != null) {
                Tooltip(stringResource(R.string.show_sidebar)) {
                    IconButton(onClick = onShowSidebar, modifier = Modifier.size(40.dp)) {
                        Icon(
                            XnotesIcons.menu,
                            stringResource(R.string.show_sidebar),
                            tint = c.ink,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            } else if (!compactPane) {
                Spacer(Modifier.width(4.dp))
            }

            if (!compactPane) {
                Box(
                    Modifier
                        .size(30.dp)
                        .clip(MaterialTheme.shapes.small)
                        .background(c.accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        XnotesIcons.clipboardCheck,
                        contentDescription = null,
                        tint = c.accent,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }

            Text(
                text = stringResource(R.string.mock_tests),
                color = c.ink,
                fontSize = if (compactPane) 14.sp else 15.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )

            val isCustomTheme = session.themeStyle != MockThemeStyle.APP
            val themeTooltip = stringResource(R.string.mock_switch_theme)
            if (compactPane) {
                ExplorerIcon(
                    XnotesIcons.palette,
                    themeTooltip,
                    tint = if (isCustomTheme) c.accent else c.inkMuted,
                    onClick = onOpenThemePicker,
                )
            } else {
                Tooltip(themeTooltip) {
                    Row(
                        Modifier
                            .heightIn(min = 32.dp)
                            .clip(CircleShape)
                            .background(if (isCustomTheme) c.selBg else c.surfaceSubtle)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                role = Role.Button,
                                onClick = onOpenThemePicker,
                            )
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            XnotesIcons.palette,
                            contentDescription = null,
                            tint = if (isCustomTheme) c.selFg else c.inkMuted,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = mockThemeLabel(session.themeStyle),
                            color = if (isCustomTheme) c.selFg else c.inkMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }

            MockSegmented(
                options = listOf(
                    HubTab.BUILDER to stringResource(R.string.mock_tab_new),
                    HubTab.HISTORY to if (session.history.isEmpty() || compactPane) stringResource(R.string.mock_tab_history)
                    else "${stringResource(R.string.mock_tab_history)} (${session.history.size})",
                ),
                selected = tab,
                onSelect = { tab = it },
            )

            if (compactPane) {
                if (onSwapSides != null) ExplorerIcon(XnotesIcons.swapSides, stringResource(R.string.examside_swap_sides), onClick = onSwapSides)
                if (onExpand != null) ExplorerIcon(XnotesIcons.fullscreen, stringResource(R.string.examside_expand), onClick = onExpand)
                if (onClose != null) ExplorerIcon(XnotesIcons.close, stringResource(R.string.mock_close_pane), onClick = onClose)
            }
        }
        HorizontalDivider(color = c.border)

        AnimatedContent(
            targetState = tab,
            transitionSpec = {
                val shift = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                (fadeIn(MockMotion.mediumTween(220)) + slideInHorizontally(MockMotion.mediumTween(240)) { it / 14 * shift })
                    .togetherWith(fadeOut(MockMotion.fastTween(150)) + slideOutHorizontally(MockMotion.fastTween(180)) { -it / 16 * shift })
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
            label = "hubTab",
        ) { activeTab ->
            when (activeTab) {
                HubTab.BUILDER -> MockBuilderTab(
                    session = session,
                    compactPane = compactPane,
                    onOpenExamSideUrl = onOpenExamSideUrl,
                )
                HubTab.HISTORY -> MockHistoryTab(
                    history = session.history,
                    compactPane = compactPane,
                    onOpen = { session.openHistoryAttempt(it) },
                    onRetake = { session.retakeAttempt(it) },
                    onDelete = { session.deleteHistoryAttempt(it.attemptId) },
                    onDrillSubject = { exam, subj, keys ->
                        session.focusSubjectPriority(exam, subj, keys)
                        tab = HubTab.BUILDER
                    },
                    onDrillTopPriority = { plan ->
                        val top = plan.subjects.firstOrNull() ?: return@MockHistoryTab
                        if (plan.recommendedChapterKeys.isNotEmpty()) {
                            session.focusWeakChapters(plan.exam, plan.recommendedChapterKeys)
                        } else {
                            session.focusSubjectPriority(plan.exam, top.subject, top.weakChapterKeys)
                        }
                        tab = HubTab.BUILDER
                    },
                    onStartNew = { tab = HubTab.BUILDER },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MockBuilderTab(
    session: MockExamSession,
    compactPane: Boolean,
    onOpenExamSideUrl: ((String) -> Unit)?,
) {
    val c = mockColors()
    val cfg = session.config
    val targetChapters = remember(cfg.exam, cfg.mode, cfg.selectedChapterKeys, cfg.includeOutOfSyllabus) {
        MockExamEngine.resolveTargetChapters(cfg)
    }
    val activeSubjects = remember(targetChapters) {
        JeeSubject.entries.count { s -> targetChapters.any { it.subject == s } }
    }
    val sections = remember(cfg) { MockExamEngine.resolveSections(cfg) }
    val plannedQuestions = sections.sumOf { it.count } * activeSubjects
    val plannedMaxMarks = sections.sumOf { it.maxAttempt * it.marking.full } * activeSubjects
    val plannedDuration = MockExamEngine.resolveDurationMinutes(cfg, plannedQuestions)

    val canGenerate = session.buildProgress == null && when (cfg.mode) {
        MockSourceMode.PAST_PAPER -> cfg.selectedPaper != null
        MockSourceMode.FULL_SYLLABUS -> true
        MockSourceMode.CUSTOM_CHAPTERS -> targetChapters.isNotEmpty() && plannedQuestions > 0
    }

    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (compactPane) 12.dp else 20.dp, vertical = if (compactPane) 12.dp else 18.dp),
            contentAlignment = Alignment.TopCenter,
        ) {
            val wide = maxWidth >= 600.dp
            val narrow = maxWidth < 360.dp

            Column(
                Modifier.fillMaxWidth().widthIn(max = 760.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                // Resume unfinished mock strip.
                session.resumableAttempt?.let { saved ->
                    MockCallout(stripeColor = c.warning) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    stringResource(R.string.mock_resume_title, saved.title),
                                    color = c.ink,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val answered = saved.questions.count { it.isAnswered }
                                Text(
                                    "$answered/${saved.questions.size} answered · ${MockExamEngine.formatClock(saved.remainingSeconds)} left · ${saved.difficulty.shortLabel}",
                                    color = c.inkMuted,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            MockButton(stringResource(R.string.mock_resume), primary = true, horizontalPadding = 14.dp) {
                                session.resumeExam()
                            }
                            ExplorerIcon(XnotesIcons.trash, stringResource(R.string.mock_discard)) {
                                session.discardResumable()
                            }
                        }
                    }
                }

                // Error strip when generation fails.
                session.buildError?.let { err ->
                    MockCallout(stripeColor = c.danger) {
                        Text(err, color = c.ink, fontSize = 13.sp, lineHeight = 18.sp)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (session.buildNeedsVerification && onOpenExamSideUrl != null) {
                                MockButton(stringResource(R.string.mock_open_examside_btn), primary = true) {
                                    onOpenExamSideUrl(cfg.exam.chapterIndexUrl)
                                }
                            }
                            MockButton(stringResource(R.string.mock_retry), primary = !session.buildNeedsVerification) {
                                session.startBuild()
                            }
                        }
                    }
                }

                // Exam & Mode selectors (clean, flat, zero nested double borders).
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ExamSwitcher(
                        selected = cfg.exam,
                        onSelect = { session.selectExam(it) },
                    )
                    MockSegmented(
                        options = listOf(
                            MockSourceMode.FULL_SYLLABUS to if (narrow) "Full" else stringResource(R.string.mock_mode_full),
                            MockSourceMode.CUSTOM_CHAPTERS to if (narrow) "Chapters" else stringResource(R.string.mock_mode_chapters),
                            MockSourceMode.PAST_PAPER to if (narrow) "Papers" else stringResource(R.string.mock_mode_papers),
                        ),
                        selected = cfg.mode,
                        onSelect = { mode -> session.selectExamAndMode(cfg.exam, mode) },
                        fillWidth = true,
                        prominent = true,
                    )
                }

                // Adaptive subject priority callout from recent completed mocks.
                val priorityPlan = remember(cfg.exam, session.history) {
                    MockExamAnalytics.computeLatestPriorityPlan(cfg.exam, session.history)
                }
                if (priorityPlan != null) {
                    PriorityPlanBanner(
                        plan = priorityPlan,
                        onDrillTopPriority = {
                            val top = priorityPlan.subjects.firstOrNull() ?: return@PriorityPlanBanner
                            if (priorityPlan.recommendedChapterKeys.isNotEmpty()) {
                                session.focusWeakChapters(priorityPlan.exam, priorityPlan.recommendedChapterKeys)
                            } else {
                                session.focusSubjectPriority(priorityPlan.exam, top.subject, top.weakChapterKeys)
                            }
                        },
                        onDrillSubject = { subj, keys ->
                            session.focusSubjectPriority(priorityPlan.exam, subj, keys)
                        },
                    )
                }

                // Difficulty selector (compact, restrained, matching Nitepad chips).
                if (cfg.mode != MockSourceMode.PAST_PAPER) {
                    val mixHint = when (cfg.difficulty) {
                        DifficultyLevel.NORMAL -> if (cfg.exam == JeeExam.ADVANCED) {
                            "20% easy · 45% medium · 35% hard"
                        } else {
                            "30% easy · 50% medium · 20% hard"
                        }
                        else -> cfg.difficulty.description
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MockSectionHeader(stringResource(R.string.mock_difficulty_heading))
                        if (narrow) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                for (lvl in DifficultyLevel.entries) {
                                    MockChip(lvl.shortLabel, cfg.difficulty == lvl) {
                                        session.updateConfig { it.copy(difficulty = lvl) }
                                    }
                                }
                            }
                        } else {
                            MockSegmented(
                                options = DifficultyLevel.entries.map { it to it.shortLabel },
                                selected = cfg.difficulty,
                                onSelect = { lvl -> session.updateConfig { it.copy(difficulty = lvl) } },
                                fillWidth = true,
                            )
                        }
                        Text(
                            text = mixHint,
                            color = c.inkMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 2.dp),
                        )
                    }
                }

                // Exam Pattern (single hairline-divided grouped card).
                if (cfg.mode != MockSourceMode.PAST_PAPER) {
                    val patterns = remember(cfg.exam) { ExamPatterns.forExam(cfg.exam) }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MockSectionHeader(stringResource(R.string.mock_pattern_heading))
                        MockCard(padding = 0.dp) {
                            patterns.forEachIndexed { idx, p ->
                                if (idx > 0) HorizontalDivider(color = c.borderSubtle, modifier = Modifier.padding(horizontal = 16.dp))
                                val sel = cfg.pattern.id == p.id
                                val sectionLine = "Per subject · " + p.sectionsPerSubject.joinToString("  ·  ") { s ->
                                    val cap = if (s.maxAttempt < s.count) " (any ${s.maxAttempt})" else ""
                                    "${s.code}: ${s.count} ${s.kind.shortLabel}$cap (${s.marking.compactSummary()})"
                                }
                                val rowBg by animateColorAsState(
                                    targetValue = if (sel) c.rowTint else Color.Transparent,
                                    animationSpec = tween(150),
                                    label = "patBg",
                                )
                                val barColor by animateColorAsState(
                                    targetValue = if (sel) c.accent else Color.Transparent,
                                    animationSpec = tween(150),
                                    label = "patBar",
                                )
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .height(IntrinsicSize.Min)
                                        .background(rowBg)
                                        .semantics { this.selected = sel }
                                        .clickable(role = Role.RadioButton) {
                                            session.updateConfig { it.copy(pattern = p) }
                                        }
                                        .padding(start = 10.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        Modifier
                                            .width(3.dp)
                                            .fillMaxHeight()
                                            .clip(CircleShape)
                                            .background(barColor),
                                    )
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                p.title,
                                                color = c.ink,
                                                fontSize = 14.sp,
                                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (!narrow) {
                                                Text(
                                                    "${p.totalQuestions} Q · ${p.totalMarks} M · ${p.durationMinutes} min",
                                                    color = c.inkMuted,
                                                    fontSize = 12.sp,
                                                )
                                            }
                                            if (sel) {
                                                Icon(XnotesIcons.check, null, tint = c.accent, modifier = Modifier.size(16.dp))
                                            }
                                        }
                                        if (narrow) {
                                            Text(
                                                "${p.totalQuestions} Q · ${p.totalMarks} M · ${p.durationMinutes} min",
                                                color = c.inkMuted,
                                                fontSize = 12.sp,
                                            )
                                        }
                                        Text(
                                            sectionLine,
                                            color = c.inkMuted,
                                            fontSize = 12.sp,
                                            lineHeight = 16.sp,
                                        )
                                    }
                                }
                            }

                            if (cfg.mode == MockSourceMode.CUSTOM_CHAPTERS) {
                                HorizontalDivider(color = c.border)
                                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                                    OptionSwitchRow(
                                        title = stringResource(R.string.mock_custom_counts_toggle),
                                        subtitle = stringResource(R.string.mock_custom_counts_hint),
                                        checked = cfg.useCustomCounts,
                                    ) { checked ->
                                        session.updateConfig { cur ->
                                            if (checked) {
                                                val isAdv = cur.exam == JeeExam.ADVANCED
                                                val s = if (cur.customSinglePerSubject == 0 && cur.customNumericalPerSubject == 0) (if (isAdv) 4 else 10) else cur.customSinglePerSubject
                                                val mu = if (isAdv && cur.customMultiPerSubject == 0) 4 else cur.customMultiPerSubject
                                                val n = if (cur.customNumericalPerSubject == 0) (if (isAdv) 4 else 5) else cur.customNumericalPerSubject
                                                val tot = (s + mu + n + cur.customMatchPerSubject) * activeSubjects.coerceAtLeast(1)
                                                cur.copy(
                                                    useCustomCounts = true,
                                                    customSinglePerSubject = s,
                                                    customMultiPerSubject = mu,
                                                    customNumericalPerSubject = n,
                                                    customDurationMinutes = MockExamEngine.recommendedDurationMinutes(cur.exam, tot.coerceAtLeast(5)),
                                                )
                                            } else {
                                                cur.copy(useCustomCounts = false)
                                            }
                                        }
                                    }
                                    if (cfg.useCustomCounts) {
                                        Spacer(Modifier.height(6.dp))
                                        CustomCountsEditor(
                                            cfg = cfg,
                                            activeSubjects = activeSubjects.coerceAtLeast(1),
                                            onChange = { session.updateConfig(it) },
                                        )
                                        Spacer(Modifier.height(6.dp))
                                    }
                                }
                            }
                        }
                    }
                }

                // Chapter Picker or Past Paper Picker.
                when (cfg.mode) {
                    MockSourceMode.CUSTOM_CHAPTERS -> ChapterPickerSection(
                        session = session,
                        twoColumns = wide,
                    )
                    MockSourceMode.PAST_PAPER -> PastPaperPickerSection(
                        session = session,
                    )
                    MockSourceMode.FULL_SYLLABUS -> Unit
                }

                // Sampling & Exam Options.
                if (cfg.mode != MockSourceMode.PAST_PAPER) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MockSectionHeader(stringResource(R.string.mock_options_heading))
                        MockCard(padding = 16.dp) {
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(stringResource(R.string.mock_year_range), color = c.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        for (yf in YearFilter.entries) {
                                            MockChip(yf.label, cfg.yearFilter == yf) {
                                                session.updateConfig { it.copy(yearFilter = yf) }
                                            }
                                        }
                                    }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(stringResource(R.string.mock_sampling_label), color = c.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        MockChip(stringResource(R.string.mock_sampling_weighted), cfg.samplingMode == SamplingMode.WEIGHTED) {
                                            session.updateConfig { it.copy(samplingMode = SamplingMode.WEIGHTED) }
                                        }
                                        MockChip(stringResource(R.string.mock_sampling_balanced), cfg.samplingMode == SamplingMode.BALANCED) {
                                            session.updateConfig { it.copy(samplingMode = SamplingMode.BALANCED) }
                                        }
                                    }
                                }
                                HorizontalDivider(color = c.borderSubtle)
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    OptionSwitchRow(
                                        title = stringResource(R.string.mock_skip_seen),
                                        subtitle = if (session.seenIds.isEmpty()) stringResource(R.string.mock_skip_seen_hint)
                                        else stringResource(R.string.mock_skip_seen_count, session.seenIds.size),
                                        checked = cfg.skipSeen,
                                        trailingLabel = if (session.seenIds.isNotEmpty()) stringResource(R.string.mock_reset) else null,
                                        onTrailing = { session.clearSeenHistory() },
                                        onCheckedChange = { on -> session.updateConfig { it.copy(skipSeen = on) } },
                                    )
                                    OptionSwitchRow(
                                        title = stringResource(R.string.mock_hide_meta),
                                        subtitle = stringResource(R.string.mock_hide_meta_hint),
                                        checked = cfg.hideMetaDuringTest,
                                        onCheckedChange = { on -> session.updateConfig { it.copy(hideMetaDuringTest = on) } },
                                    )
                                    if (cfg.mode == MockSourceMode.FULL_SYLLABUS && cfg.exam == JeeExam.MAIN) {
                                        OptionSwitchRow(
                                            title = stringResource(R.string.mock_include_deleted),
                                            subtitle = stringResource(R.string.mock_include_deleted_hint),
                                            checked = cfg.includeOutOfSyllabus,
                                            onCheckedChange = { on -> session.updateConfig { it.copy(includeOutOfSyllabus = on) } },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Text(
                    stringResource(R.string.mock_attribution_note),
                    color = c.inkSubtle,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }

        // Sticky bottom Generate / Progress bar.
        HorizontalDivider(color = c.border)
        val progress = session.buildProgress
        val footerBg = if (compactPane) c.headerCompact else c.header
        Box(
            Modifier
                .fillMaxWidth()
                .background(footerBg)
                .padding(horizontal = if (compactPane) 12.dp else 20.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.fillMaxWidth().widthIn(max = 760.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (progress != null) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        val pyqSuffix = if (progress.collectedCount > 0) " · ${progress.collectedCount} PYQs" else ""
                        Text(
                            "${progress.label} (${progress.completed}/${progress.total})$pyqSuffix",
                            color = c.ink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val frac = if (progress.total <= 0) 0f else (progress.completed.toFloat() / progress.total).coerceIn(0f, 1f)
                        if (progress.completed == 0) {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                                color = c.accent,
                                trackColor = c.track,
                            )
                        } else {
                            LinearProgressIndicator(
                                progress = { frac },
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                                color = c.accent,
                                trackColor = c.track,
                            )
                        }
                        if (progress.stage.isNotEmpty()) {
                            Text(progress.stage, color = c.inkMuted, fontSize = 11.5.sp, maxLines = 1)
                        }
                    }
                    MockButton(stringResource(R.string.cancel), primary = false) {
                        session.cancelBuild()
                    }
                } else if (cfg.mode != MockSourceMode.PAST_PAPER) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        val summary = if (targetChapters.isEmpty()) {
                            stringResource(R.string.mock_select_at_least_one)
                        } else {
                            "$plannedQuestions Q · $plannedMaxMarks marks · $plannedDuration min"
                        }
                        Text(summary, color = c.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(
                            "${cfg.difficulty.shortLabel} · ${cfg.pattern.title}",
                            color = c.inkMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    MockButton(
                        label = stringResource(R.string.mock_generate_cta),
                        primary = true,
                        enabled = canGenerate,
                        horizontalPadding = 20.dp,
                    ) { session.startBuild() }
                } else {
                    Text(
                        stringResource(R.string.mock_pick_paper_footer),
                        color = c.inkMuted,
                        fontSize = 12.5.sp,
                        modifier = Modifier.weight(1f).padding(vertical = 6.dp),
                    )
                }
            }
        }
    }
}

/** Clean two-option exam switcher (JEE Main / JEE Advanced) styled with Nitepad's selection tokens. */
@Composable
private fun ExamSwitcher(
    selected: JeeExam,
    onSelect: (JeeExam) -> Unit,
) {
    val c = mockColors()
    val outer = MaterialTheme.shapes.medium
    val inner = outer.nested(3.dp, LocalDensity.current)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(outer)
            .background(c.track.copy(alpha = if (c.isDark) 0.78f else 0.68f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for (exam in JeeExam.entries) {
            val active = exam == selected
            val isMain = exam == JeeExam.MAIN
            val meta = if (isMain) "75 Q · 300 M · 180 min" else "48 Q · 180 M · 180 min"
            val bg by animateColorAsState(
                targetValue = if (active) c.selBg else Color.Transparent,
                animationSpec = tween(160),
                label = "examBg",
            )
            val titleColor by animateColorAsState(
                targetValue = if (active) c.selFg else c.ink,
                animationSpec = tween(150),
                label = "examFg",
            )
            val metaColor by animateColorAsState(
                targetValue = if (active) c.selFg.copy(alpha = 0.80f) else c.inkMuted,
                animationSpec = tween(150),
                label = "examMeta",
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(IntrinsicSize.Min)
                    .clip(inner)
                    .background(bg)
                    .semantics { this.selected = active }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.RadioButton,
                    ) { onSelect(exam) }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (c.isDark) {
                    Box(
                        Modifier
                            .width(3.dp)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(if (active) c.accent else Color.Transparent),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(
                        text = exam.label,
                        color = titleColor,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = meta,
                        color = metaColor,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (active) {
                    Icon(
                        XnotesIcons.check,
                        contentDescription = null,
                        tint = if (c.isDark) c.accent else c.selFg,
                        modifier = Modifier.size(15.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CustomCountsEditor(
    cfg: MockConfig,
    activeSubjects: Int,
    onChange: ((MockConfig) -> MockConfig) -> Unit,
) {
    val isAdv = cfg.exam == JeeExam.ADVANCED
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            fun applyPreset(s: Int, mu: Int, n: Int, ma: Int) {
                val total = (s + mu + n + ma) * activeSubjects
                onChange {
                    it.copy(
                        customSinglePerSubject = s,
                        customMultiPerSubject = mu,
                        customNumericalPerSubject = n,
                        customMatchPerSubject = ma,
                        customDurationMinutes = MockExamEngine.recommendedDurationMinutes(it.exam, total),
                    )
                }
            }
            fun matchesPreset(s: Int, mu: Int, n: Int, ma: Int): Boolean =
                cfg.customSinglePerSubject == s &&
                    cfg.customNumericalPerSubject == n &&
                    (!isAdv || (cfg.customMultiPerSubject == mu && cfg.customMatchPerSubject == ma))
            val qPreset = if (isAdv) intArrayOf(3, 2, 2, 0) else intArrayOf(8, 0, 2, 0)
            val hPreset = if (isAdv) intArrayOf(2, 2, 3, 1) else intArrayOf(10, 0, 3, 0)
            val fPreset = if (isAdv) intArrayOf(5, 4, 5, 2) else intArrayOf(20, 0, 5, 0)
            MockChip("Quick", matchesPreset(qPreset[0], qPreset[1], qPreset[2], qPreset[3])) {
                applyPreset(qPreset[0], qPreset[1], qPreset[2], qPreset[3])
            }
            MockChip("Half", matchesPreset(hPreset[0], hPreset[1], hPreset[2], hPreset[3])) {
                applyPreset(hPreset[0], hPreset[1], hPreset[2], hPreset[3])
            }
            MockChip("Chapter drill", matchesPreset(fPreset[0], fPreset[1], fPreset[2], fPreset[3])) {
                applyPreset(fPreset[0], fPreset[1], fPreset[2], fPreset[3])
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StepperTile("Single MCQ / subj", cfg.customSinglePerSubject, 0..60, 1) { v ->
                onChange { it.copy(customSinglePerSubject = v) }
            }
            if (isAdv) {
                StepperTile("Multi MCQ / subj", cfg.customMultiPerSubject, 0..40, 1) { v ->
                    onChange { it.copy(customMultiPerSubject = v) }
                }
            }
            StepperTile("Numerical / subj", cfg.customNumericalPerSubject, 0..40, 1) { v ->
                onChange { it.copy(customNumericalPerSubject = v) }
            }
            if (isAdv) {
                StepperTile("Match list / subj", cfg.customMatchPerSubject, 0..30, 1) { v ->
                    onChange { it.copy(customMatchPerSubject = v) }
                }
            }
            StepperTile("Duration (min)", cfg.customDurationMinutes, 10..240, 5) { v ->
                onChange { it.copy(customDurationMinutes = v) }
            }
        }
    }
}

@Composable
private fun StepperTile(label: String, value: Int, range: IntRange, step: Int, onChange: (Int) -> Unit) {
    val c = mockColors()
    val shape = MaterialTheme.shapes.small
    Row(
        Modifier
            .clip(shape)
            .background(c.surfaceSubtle)
            .border(1.dp, c.border, shape)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, color = c.inkMuted, fontSize = 12.sp)
        Box(
            Modifier
                .size(26.dp)
                .clip(MaterialTheme.shapes.extraSmall)
                .background(c.surface)
                .border(1.dp, c.border, MaterialTheme.shapes.extraSmall)
                .clickable(enabled = value > range.first) { onChange((value - step).coerceIn(range)) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(XnotesIcons.minus, null, tint = c.ink.copy(alpha = if (value > range.first) 1f else 0.35f), modifier = Modifier.size(14.dp))
        }
        Text(
            value.toString(),
            color = c.ink,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.widthIn(min = 24.dp),
            textAlign = TextAlign.Center,
        )
        Box(
            Modifier
                .size(26.dp)
                .clip(MaterialTheme.shapes.extraSmall)
                .background(c.surface)
                .border(1.dp, c.border, MaterialTheme.shapes.extraSmall)
                .clickable(enabled = value < range.last) { onChange((value + step).coerceIn(range)) },
            contentAlignment = Alignment.Center,
        ) {
            Icon(XnotesIcons.plus, null, tint = c.ink.copy(alpha = if (value < range.last) 1f else 0.35f), modifier = Modifier.size(14.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChapterPickerSection(session: MockExamSession, twoColumns: Boolean) {
    val c = mockColors()
    val cfg = session.config
    val allForExam = remember(cfg.exam) { MockSyllabus.chaptersFor(cfg.exam) }
    var activeSubject by remember(cfg.exam) {
        mutableStateOf(
            session.focusSubjectHint
                ?: allForExam.firstOrNull { it.key in cfg.selectedChapterKeys }?.subject
                ?: JeeSubject.PHYSICS,
        )
    }
    LaunchedEffect(session.focusSubjectHint) {
        val hint = session.focusSubjectHint ?: return@LaunchedEffect
        activeSubject = hint
        session.clearFocusSubjectHint()
    }
    var query by remember(cfg.exam) { mutableStateOf("") }
    var showDeleted by remember(cfg.exam) { mutableStateOf(false) }
    val forSubject = remember(allForExam, activeSubject) { allForExam.filter { it.subject == activeSubject } }
    val filtered = remember(forSubject, query, showDeleted) {
        val q = query.trim().lowercase(Locale.US)
        forSubject.filter { ch ->
            (showDeleted || ch.status != SyllabusStatus.OUT_OF_SYLLABUS) &&
                (q.isEmpty() || ch.title.lowercase(Locale.US).contains(q) || ch.unit.lowercase(Locale.US).contains(q))
        }
    }
    val grouped = remember(filtered) { filtered.groupBy { it.unit } }
    val totalSelected = cfg.selectedChapterKeys.size

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MockSectionHeader(
            title = stringResource(R.string.mock_chapters_heading),
            trailing = if (totalSelected > 0) {
                {
                    Text(
                        "$totalSelected selected",
                        color = c.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            } else null,
        )
        MockCard(padding = 14.dp) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                MockSegmented(
                    options = JeeSubject.entries.map { s ->
                        val cnt = allForExam.count { it.subject == s && it.key in cfg.selectedChapterKeys }
                        s to if (cnt > 0) "${s.shortLabel} ($cnt)" else s.label
                    },
                    selected = activeSubject,
                    onSelect = { activeSubject = it },
                    fillWidth = true,
                )

                val searchShape = MaterialTheme.shapes.small
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .clip(searchShape)
                        .background(c.surfaceSubtle)
                        .border(1.dp, c.border, searchShape)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(XnotesIcons.search, null, tint = c.inkMuted, modifier = Modifier.size(16.dp))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(stringResource(R.string.mock_search_chapters), color = c.inkSubtle, fontSize = 13.sp)
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = TextStyle(color = c.ink, fontSize = 13.sp),
                            cursorBrush = SolidColor(c.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (query.isNotEmpty()) {
                        Icon(
                            XnotesIcons.close,
                            stringResource(R.string.mock_clear),
                            tint = c.inkMuted,
                            modifier = Modifier.size(16.dp).clickable { query = "" },
                        )
                    }
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    MockChip(stringResource(R.string.mock_select_all), false) {
                        val keys = filtered.filter { it.status != SyllabusStatus.OUT_OF_SYLLABUS }.map { it.key }.toSet()
                        session.updateConfig { it.copy(selectedChapterKeys = it.selectedChapterKeys + keys) }
                    }
                    MockChip(stringResource(R.string.mock_high_weightage), false) {
                        val keys = forSubject.filter { it.status != SyllabusStatus.OUT_OF_SYLLABUS && it.weight2026 >= 4.0 }
                            .ifEmpty { forSubject.sortedByDescending { it.weight2026 }.take(8) }
                            .map { it.key }.toSet()
                        session.updateConfig { it.copy(selectedChapterKeys = it.selectedChapterKeys + keys) }
                    }
                    MockChip("Class 11", false) {
                        val keys = forSubject.filter { it.classLevel == 11 && it.status != SyllabusStatus.OUT_OF_SYLLABUS }.map { it.key }.toSet()
                        session.updateConfig { it.copy(selectedChapterKeys = it.selectedChapterKeys + keys) }
                    }
                    MockChip("Class 12", false) {
                        val keys = forSubject.filter { it.classLevel == 12 && it.status != SyllabusStatus.OUT_OF_SYLLABUS }.map { it.key }.toSet()
                        session.updateConfig { it.copy(selectedChapterKeys = it.selectedChapterKeys + keys) }
                    }
                    MockChip(stringResource(R.string.mock_clear_subject), false) {
                        val keys = forSubject.map { it.key }.toSet()
                        session.updateConfig { it.copy(selectedChapterKeys = it.selectedChapterKeys - keys) }
                    }
                    if (cfg.exam == JeeExam.MAIN && forSubject.any { it.status == SyllabusStatus.OUT_OF_SYLLABUS }) {
                        MockChip(stringResource(R.string.mock_show_deleted), showDeleted) {
                            showDeleted = !showDeleted
                        }
                    }
                }

                val cols = if (twoColumns) 2 else 1
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    for ((unit, list) in grouped) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            val unitKeys = list.filter { it.status != SyllabusStatus.OUT_OF_SYLLABUS }.map { it.key }.toSet()
                            val allUnitChecked = unitKeys.isNotEmpty() && unitKeys.all { it in cfg.selectedChapterKeys }
                            Row(
                                Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    unit,
                                    color = c.inkMuted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f),
                                )
                                if (unitKeys.isNotEmpty()) {
                                    Text(
                                        if (allUnitChecked) "Clear unit" else "Select all (${unitKeys.size})",
                                        color = c.accent,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier
                                            .clip(MaterialTheme.shapes.extraSmall)
                                            .clickable {
                                                session.updateConfig { cur ->
                                                    val next = if (allUnitChecked) cur.selectedChapterKeys - unitKeys
                                                    else cur.selectedChapterKeys + unitKeys
                                                    cur.copy(selectedChapterKeys = next)
                                                }
                                            }
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            for (row in list.chunked(cols)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (ch in row) {
                                        val checked = ch.key in cfg.selectedChapterKeys
                                        val rowShape = MaterialTheme.shapes.small
                                        val checkShape = MaterialTheme.shapes.extraSmall
                                        val cardBg by animateColorAsState(
                                            targetValue = if (checked) c.selBg.copy(alpha = if (c.isDark) 0.55f else 0.14f) else c.surfaceSubtle,
                                            animationSpec = tween(140),
                                            label = "chBg",
                                        )
                                        Row(
                                            Modifier
                                                .weight(1f)
                                                .height(IntrinsicSize.Min)
                                                .clip(rowShape)
                                                .background(cardBg)
                                                .semantics { this.selected = checked }
                                                .clickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null,
                                                    role = Role.Checkbox,
                                                ) {
                                                    session.updateConfig { cur ->
                                                        val next = if (checked) cur.selectedChapterKeys - ch.key else cur.selectedChapterKeys + ch.key
                                                        cur.copy(selectedChapterKeys = next)
                                                    }
                                                }
                                                .padding(start = 7.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(9.dp),
                                        ) {
                                            Box(
                                                Modifier
                                                    .width(3.dp)
                                                    .fillMaxHeight()
                                                    .clip(CircleShape)
                                                    .background(if (checked) c.accent else Color.Transparent),
                                            )
                                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(
                                                    ch.title,
                                                    color = if (ch.status == SyllabusStatus.OUT_OF_SYLLABUS) c.inkSubtle else c.ink,
                                                    fontSize = 13.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                val statusSuffix = when (ch.status) {
                                                    SyllabusStatus.REDUCED -> " · Reduced"
                                                    SyllabusStatus.OUT_OF_SYLLABUS -> " · Deleted"
                                                    SyllabusStatus.ACTIVE -> ""
                                                }
                                                val meta = if (ch.count2026 > 0 || ch.weight2026 > 0.0) {
                                                    "${String.format(Locale.US, "%.1f%%", ch.weight2026)} · ${ch.count2026} Q · Cl. ${ch.classLevel}$statusSuffix"
                                                } else {
                                                    "Class ${ch.classLevel}$statusSuffix"
                                                }
                                                Text(
                                                    meta,
                                                    color = when (ch.status) {
                                                        SyllabusStatus.OUT_OF_SYLLABUS -> c.danger.copy(alpha = 0.8f)
                                                        SyllabusStatus.REDUCED -> c.inkMuted
                                                        SyllabusStatus.ACTIVE -> c.inkSubtle
                                                    },
                                                    fontSize = 11.5.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                            Box(
                                                Modifier
                                                    .size(18.dp)
                                                    .clip(checkShape)
                                                    .background(if (checked) c.accent else c.track),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (checked) Icon(XnotesIcons.check, null, tint = c.onAccent, modifier = Modifier.size(12.dp))
                                            }
                                        }
                                    }
                                    repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    }
                    if (grouped.isEmpty()) {
                        Text(
                            stringResource(R.string.mock_no_chapters_match),
                            color = c.inkMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PastPaperPickerSection(session: MockExamSession) {
    val c = mockColors()
    val exam = session.config.exam
    val allPapers = session.papersFor(exam)
    val years = remember(allPapers) { allPapers.mapNotNull { it.year.takeIf { y -> y > 0 } }.distinct().sortedDescending() }
    var yearFilter by remember(exam) { mutableStateOf<Int?>(null) }
    val visible = remember(allPapers, yearFilter) {
        if (yearFilter == null) allPapers else allPapers.filter { it.year == yearFilter }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        MockSectionHeader(
            title = stringResource(R.string.mock_papers_heading, exam.label),
            trailing = {
                if (session.loadingPapers) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = c.accent)
                } else {
                    Text(
                        stringResource(R.string.mock_refresh_list),
                        color = c.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(MaterialTheme.shapes.extraSmall)
                            .clickable { session.refreshPastPapers(exam, force = true) }
                            .padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
            },
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            MockChip("All (${allPapers.size})", yearFilter == null) { yearFilter = null }
            for (y in years.take(15)) {
                MockChip(y.toString(), yearFilter == y) { yearFilter = y }
            }
        }
        MockCard(padding = 0.dp) {
            if (visible.isEmpty()) {
                Text(
                    stringResource(R.string.mock_no_papers_match),
                    color = c.inkMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
                )
            }
            visible.forEachIndexed { idx, paper ->
                if (idx > 0) HorizontalDivider(color = c.borderSubtle, modifier = Modifier.padding(horizontal = 16.dp))
                val enabled = session.buildProgress == null
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = enabled) { session.startBuild(overridePaper = paper) }
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            paper.title,
                            color = c.ink,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val meta = listOfNotNull(
                            paper.dateLabel.takeIf { it.isNotBlank() },
                            paper.year.takeIf { it > 0 && paper.dateLabel.isBlank() }?.toString(),
                        ).joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Text(meta, color = c.inkSubtle, fontSize = 12.sp)
                        }
                    }
                    MockButton(
                        label = stringResource(R.string.mock_start_paper),
                        primary = false,
                        enabled = enabled,
                        horizontalPadding = 14.dp,
                    ) { session.startBuild(overridePaper = paper) }
                }
            }
        }
    }
}

@Composable
private fun MockHistoryTab(
    history: List<MockAttempt>,
    compactPane: Boolean,
    onOpen: (MockAttempt) -> Unit,
    onRetake: (MockAttempt) -> Unit,
    onDelete: (MockAttempt) -> Unit,
    onDrillSubject: (JeeExam, JeeSubject, Set<String>) -> Unit,
    onDrillTopPriority: (StudyPriorityPlan) -> Unit,
    onStartNew: () -> Unit,
) {
    val c = mockColors()
    val dateFmt = remember { SimpleDateFormat("d MMM yyyy", Locale.getDefault()) }

    if (history.isEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(XnotesIcons.clipboardCheck, null, tint = c.inkSubtle.copy(alpha = 0.55f), modifier = Modifier.size(40.dp))
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.mock_history_empty_title), color = c.ink, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.mock_history_empty_body),
                color = c.inkMuted,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 340.dp),
            )
            Spacer(Modifier.height(16.dp))
            MockButton(stringResource(R.string.mock_create_first), primary = true, onClick = onStartNew)
        }
        return
    }

    var examFilter by remember { mutableStateOf<JeeExam?>(null) }
    val hasBothExams = remember(history) { history.map { it.exam }.distinct().size > 1 }
    val visible = remember(history, examFilter) {
        if (examFilter == null) history else history.filter { it.exam == examFilter }
    }
    val reports = remember(visible) { visible.map { it to MockExamEngine.evaluate(it) } }
    val avgPct = if (reports.isEmpty()) 0.0 else reports.map { it.second.scorePct }.average()
    val bestPct = reports.maxOfOrNull { it.second.scorePct } ?: 0.0
    val totalSolved = reports.sumOf { it.second.attempted }

    val activeExam = examFilter ?: visible.firstOrNull()?.exam ?: JeeExam.MAIN
    val priorityPlan = remember(activeExam, history) {
        MockExamAnalytics.computeLatestPriorityPlan(activeExam, history)
    }
    val latestAnalytics = remember(activeExam, history) {
        val latest = history.filter { it.exam == activeExam }.maxByOrNull { it.submittedAtMs ?: it.createdAtMs }
        latest?.let { MockExamAnalytics.analyze(it, history) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = if (compactPane) 12.dp else 20.dp, vertical = if (compactPane) 12.dp else 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.fillMaxWidth().widthIn(max = 760.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (hasBothExams) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MockChip("${stringResource(R.string.mock_all_subjects)} (${history.size})", examFilter == null) { examFilter = null }
                    for (ex in JeeExam.entries) {
                        val cnt = history.count { it.exam == ex }
                        MockChip("${ex.label} ($cnt)", examFilter == ex) { examFilter = ex }
                    }
                }
            }

            MockMetricStrip(
                listOf(
                    Triple("Tests", visible.size.toString(), null),
                    Triple("Average", String.format(Locale.US, "%.1f%%", avgPct), null),
                    Triple("Best", String.format(Locale.US, "%.1f%%", bestPct), null),
                    Triple("Attempted", totalSolved.toString(), null),
                ),
            )

            if (priorityPlan != null) {
                PriorityPlanBanner(
                    plan = priorityPlan,
                    onDrillTopPriority = { onDrillTopPriority(priorityPlan) },
                    onDrillSubject = { subj, keys -> onDrillSubject(priorityPlan.exam, subj, keys) },
                )
            }

            if (latestAnalytics != null && latestAnalytics.comparison.trend.size >= 2) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MockSectionHeader(stringResource(R.string.mock_history_trend_title, activeExam.label))
                    ScoreTrendChart(points = latestAnalytics.comparison.trend)
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                MockSectionHeader("Completed (${reports.size})")
                MockCard(padding = 0.dp) {
                    reports.forEachIndexed { idx, (att, rep) ->
                        if (idx > 0) HorizontalDivider(color = c.borderSubtle, modifier = Modifier.padding(horizontal = 16.dp))
                        val scoreShape = MaterialTheme.shapes.small
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { onOpen(att) }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(
                                Modifier
                                    .widthIn(min = 66.dp)
                                    .clip(scoreShape)
                                    .background(c.surfaceSubtle)
                                    .border(1.dp, c.borderSubtle, scoreShape)
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    "${rep.totalMarks}/${rep.maxMarks}",
                                    color = c.ink,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                )
                                Text(
                                    String.format(Locale.US, "%.0f%%", rep.scorePct),
                                    color = c.inkMuted,
                                    fontSize = 11.sp,
                                )
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    att.title,
                                    color = c.ink,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val whenStr = dateFmt.format(Date(att.submittedAtMs ?: att.createdAtMs))
                                val accStr = rep.accuracyPct?.let { String.format(Locale.US, " · %.0f%% acc", it) } ?: ""
                                Text(
                                    "${att.difficulty.shortLabel} · ${rep.correct} right, ${rep.wrong} wrong$accStr · $whenStr",
                                    color = c.inkSubtle,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ExplorerIcon(XnotesIcons.rotateRight, stringResource(R.string.mock_retake)) { onRetake(att) }
                            ExplorerIcon(XnotesIcons.trash, stringResource(R.string.mock_delete)) { onDelete(att) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MockInstructionsScreen(
    attempt: MockAttempt,
    securitySnapshot: EnvironmentSnapshot,
    compactPane: Boolean,
    onRecheckSecurity: () -> Unit,
    onBack: () -> Unit,
    onStart: () -> Unit,
) {
    val c = mockColors()
    val reportPreview = remember(attempt.questions) { MockExamEngine.evaluate(attempt) }
    val hasPartial = remember(attempt.questions) { attempt.questions.any { it.marking.hasPartial } }
    val sectionSummary = remember(attempt.questions) {
        val firstSubj = attempt.subjects.firstOrNull() ?: JeeSubject.PHYSICS
        attempt.questions
            .filter { it.subject == firstSubj }
            .groupBy { it.sectionIndex }
            .toSortedMap()
            .values
            .map { list ->
                val f = list.first()
                Triple(f.sectionCode, f.sectionTitle, list.size to f)
            }
    }
    val barBg = if (compactPane) c.headerCompact else c.header

    Column(Modifier.fillMaxSize().background(c.canvas)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(if (compactPane) 48.dp else 54.dp)
                .background(barBg)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ExplorerIcon(XnotesIcons.prev, stringResource(R.string.back), onClick = onBack)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.mock_instructions_title), color = c.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(attempt.title, color = c.inkMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        HorizontalDivider(color = c.border)

        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = if (compactPane) 12.dp else 20.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.fillMaxWidth().widthIn(max = 720.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                MockMetricStrip(
                    listOf(
                        Triple("Questions", attempt.questions.size.toString(), null),
                        Triple("Max marks", reportPreview.maxMarks.toString(), null),
                        Triple("Duration", "${attempt.durationSeconds / 60} min", null),
                        Triple("Difficulty", attempt.difficulty.shortLabel, null),
                    ),
                )

                if (attempt.warnings.isNotEmpty()) {
                    MockCallout(stripeColor = c.warning) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            for (w in attempt.warnings) {
                                Text("• $w", color = c.inkMuted, fontSize = 12.5.sp, lineHeight = 17.sp)
                            }
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MockSectionHeader(stringResource(R.string.mock_marking_scheme_heading))
                    MockCard(padding = 0.dp) {
                        sectionSummary.forEachIndexed { idx, (code, title, pair) ->
                            if (idx > 0) HorizontalDivider(color = c.borderSubtle, modifier = Modifier.padding(horizontal = 16.dp))
                            val (cnt, sample) = pair
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text("$code — $title", color = c.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
                                    val sub = if (sample.maxAttemptInSection < cnt) {
                                        "$cnt Q shown (attempt any ${sample.maxAttemptInSection}) per subject"
                                    } else {
                                        "$cnt Q per subject"
                                    }
                                    Text(sub, color = c.inkMuted, fontSize = 12.sp)
                                }
                                Text(
                                    sample.marking.compactSummary(),
                                    color = c.ink,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                        if (hasPartial) {
                            HorizontalDivider(color = c.borderSubtle)
                            val multiPenalty = attempt.questions.firstOrNull { it.marking.hasPartial }?.marking?.wrongDisplay() ?: "−1"
                            Text(
                                stringResource(R.string.mock_partial_marking_rules, multiPenalty),
                                color = c.inkMuted,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }

                ExamShieldReadinessCard(
                    snapshot = securitySnapshot,
                    onRecheck = onRecheckSecurity,
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MockSectionHeader(stringResource(R.string.mock_palette_legend_heading))
                    MockCard {
                        PaletteLegendRows(counts = null, verbose = true)
                        Spacer(Modifier.height(10.dp))
                        HorizontalDivider(color = c.borderSubtle)
                        Spacer(Modifier.height(10.dp))
                        Text(
                            stringResource(R.string.mock_instructions_footer_note),
                            color = c.inkMuted,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = c.border)
        Box(
            Modifier
                .fillMaxWidth()
                .background(barBg)
                .padding(horizontal = if (compactPane) 12.dp else 20.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.fillMaxWidth().widthIn(max = 720.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
            ) {
                MockButton(stringResource(R.string.back), primary = false, onClick = onBack)
                MockButton(
                    label = stringResource(if (securitySnapshot.hasBlocker) R.string.mock_shield_begin_blocked else R.string.mock_begin_exam),
                    primary = true,
                    enabled = !securitySnapshot.hasBlocker,
                    horizontalPadding = 22.dp,
                    onClick = onStart,
                )
            }
        }
    }
}

@Composable
private fun OptionSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    trailingLabel: String? = null,
    onTrailing: (() -> Unit)? = null,
    onCheckedChange: (Boolean) -> Unit,
) {
    val c = mockColors()
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, color = c.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = c.inkMuted, fontSize = 12.sp, lineHeight = 16.sp)
        }
        if (trailingLabel != null && onTrailing != null) {
            Text(
                trailingLabel,
                color = c.accent,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(MaterialTheme.shapes.extraSmall)
                    .clickable(onClick = onTrailing)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
