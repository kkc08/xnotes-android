package com.xnotes.ui.mock

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.ui.SheetButton
import com.xnotes.ui.SheetDialog
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
internal fun mockThemeLabel(style: MockThemeStyle): String = when (style) {
    MockThemeStyle.EXAMSIDE -> stringResource(R.string.mock_theme_examside)
    MockThemeStyle.APP -> stringResource(R.string.mock_theme_app)
    MockThemeStyle.NTA_CBT -> stringResource(R.string.mock_theme_nta_cbt)
    MockThemeStyle.PAPER_SEPIA -> stringResource(R.string.mock_theme_paper_sepia)
    MockThemeStyle.MIDNIGHT_INK -> stringResource(R.string.mock_theme_midnight_ink)
    MockThemeStyle.EMERALD -> stringResource(R.string.mock_theme_emerald)
    MockThemeStyle.AMBER_SLATE -> stringResource(R.string.mock_theme_amber_slate)
    MockThemeStyle.HIGH_CONTRAST -> stringResource(R.string.mock_theme_high_contrast)
}

@Composable
internal fun mockThemeSubtitle(style: MockThemeStyle): String = when (style) {
    MockThemeStyle.EXAMSIDE -> stringResource(R.string.mock_theme_examside_desc)
    MockThemeStyle.APP -> stringResource(R.string.mock_theme_app_desc)
    MockThemeStyle.NTA_CBT -> stringResource(R.string.mock_theme_nta_cbt_desc)
    MockThemeStyle.PAPER_SEPIA -> stringResource(R.string.mock_theme_paper_sepia_desc)
    MockThemeStyle.MIDNIGHT_INK -> stringResource(R.string.mock_theme_midnight_ink_desc)
    MockThemeStyle.EMERALD -> stringResource(R.string.mock_theme_emerald_desc)
    MockThemeStyle.AMBER_SLATE -> stringResource(R.string.mock_theme_amber_slate_desc)
    MockThemeStyle.HIGH_CONTRAST -> stringResource(R.string.mock_theme_high_contrast_desc)
}

@Composable
internal fun integrityStatusColor(status: IntegrityStatus, c: MockPalette = mockColors()): Color = when (status) {
    IntegrityStatus.VERIFIED -> c.positive
    IntegrityStatus.CAUTION -> c.warning
    IntegrityStatus.FLAGGED -> c.danger
}

private fun formatElapsed(sec: Int): String {
    val s = sec.coerceAtLeast(0)
    val h = s / 3600
    val m = (s % 3600) / 60
    val r = s % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, r)
    else String.format(Locale.US, "%02d:%02d", m, r)
}

/** Compact header pill showing live Exam Shield state & integrity score during a running attempt. */
@Composable
internal fun IntegrityStatusPill(
    report: IntegrityReport,
    blocked: Boolean,
    compact: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val c = mockColors()
    val status = if (blocked) IntegrityStatus.FLAGGED else report.status
    val tint = integrityStatusColor(status, c)
    val icon = when {
        blocked || status == IntegrityStatus.FLAGGED -> XnotesIcons.shieldAlert
        status == IntegrityStatus.VERIFIED -> XnotesIcons.shieldCheck
        else -> XnotesIcons.shield
    }
    val shape = MaterialTheme.shapes.extraSmall
    Row(
        modifier = modifier
            .clip(shape)
            .background(tint.copy(alpha = if (c.isDark) 0.16f else 0.11f))
            .then(
                if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier
            )
            .padding(horizontal = if (compact) 6.dp else 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(13.dp))
        Text(
            text = if (compact) "${report.score}" else "${stringResource(R.string.mock_shield_short)} ${report.score}",
            color = tint,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** Pre-exam environment readiness check displayed on the instructions screen before Begin Exam. */
@Composable
internal fun ExamShieldReadinessCard(
    snapshot: EnvironmentSnapshot,
    onRecheck: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = mockColors()
    val context = LocalContext.current
    val statusTint = when {
        snapshot.hasBlocker -> c.danger
        snapshot.warnings.isNotEmpty() -> c.warning
        else -> c.positive
    }
    val statusIcon = when {
        snapshot.hasBlocker -> XnotesIcons.shieldAlert
        snapshot.warnings.isNotEmpty() -> XnotesIcons.shield
        else -> XnotesIcons.shieldCheck
    }
    val statusTitle = when {
        snapshot.hasBlocker -> stringResource(R.string.mock_shield_ready_blocked)
        snapshot.warnings.isNotEmpty() -> stringResource(R.string.mock_shield_ready_warn)
        else -> stringResource(R.string.mock_shield_ready_ok)
    }

    MockCard(
        modifier = modifier,
        padding = 14.dp,
        borderColor = statusTint.copy(alpha = if (c.isDark) 0.42f else 0.35f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(statusTint.copy(alpha = if (c.isDark) 0.16f else 0.11f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(statusIcon, contentDescription = null, tint = statusTint, modifier = Modifier.size(18.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.mock_shield_title),
                    color = c.ink,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = statusTitle,
                    color = statusTint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            MockButton(
                label = stringResource(R.string.mock_shield_recheck),
                primary = false,
                compact = true,
                horizontalPadding = 10.dp,
                onClick = onRecheck,
            )
        }

        Spacer(Modifier.height(10.dp))
        Text(
            text = stringResource(R.string.mock_shield_summary_protections),
            color = c.inkMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )

        if (snapshot.findings.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (finding in snapshot.findings) {
                    FindingRow(
                        finding = finding,
                        onOpenSettings = if (finding.action != FindingAction.NONE) {
                            { MockExamSecurityProbe.openFindingSettings(context, finding.action) }
                        } else {
                            null
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun FindingRow(
    finding: EnvironmentFinding,
    onOpenSettings: (() -> Unit)?,
) {
    val c = mockColors()
    val tint = if (finding.blocking) c.danger else c.warning
    val shape = MaterialTheme.shapes.small
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(tint.copy(alpha = if (c.isDark) 0.11f else 0.07f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(28.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(tint),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = finding.title,
                    color = c.ink,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                MockTag(
                    label = stringResource(if (finding.blocking) R.string.mock_shield_blocking else R.string.mock_shield_warning),
                    color = tint,
                )
            }
            Text(
                text = finding.detail,
                color = c.inkMuted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp,
            )
        }
        if (onOpenSettings != null) {
            MockButton(
                label = stringResource(R.string.mock_shield_open_settings),
                primary = false,
                compact = true,
                horizontalPadding = 10.dp,
                onClick = onOpenSettings,
            )
        }
    }
}

/** Opaque blocker scrim displayed over the question sheet whenever a blocking threat is active. */
@Composable
internal fun ExamShieldBlockerOverlay(
    snapshot: EnvironmentSnapshot,
    onRecheck: () -> Unit,
    onSubmitExam: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = mockColors()
    val context = LocalContext.current
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(c.canvas.copy(alpha = 0.97f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        MockCard(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .verticalScroll(rememberScrollState()),
            padding = 20.dp,
            borderColor = c.danger.copy(alpha = 0.55f),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(c.danger.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(XnotesIcons.shieldAlert, contentDescription = null, tint = c.danger, modifier = Modifier.size(24.dp))
                }
                Text(
                    text = stringResource(R.string.mock_shield_paused_title),
                    color = c.ink,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.mock_shield_paused_body),
                    color = c.inkMuted,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(14.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (finding in snapshot.blockers) {
                    FindingRow(
                        finding = finding,
                        onOpenSettings = if (finding.action != FindingAction.NONE) {
                            { MockExamSecurityProbe.openFindingSettings(context, finding.action) }
                        } else {
                            null
                        },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MockButton(
                    label = stringResource(R.string.mock_submit),
                    primary = false,
                    tint = c.danger,
                    modifier = Modifier.weight(1f),
                    onClick = onSubmitExam,
                )
                MockButton(
                    label = stringResource(R.string.mock_shield_recheck_resume),
                    primary = true,
                    modifier = Modifier.weight(1.4f),
                    onClick = onRecheck,
                )
            }
        }
    }
}

/**
 * Two-step human verification overlay (press-and-hold bar + quick 4-choice mental arithmetic).
 * Shown only when Exam Shield observes anomalous automation signals.
 */
@Composable
internal fun HumanCheckOverlay(
    challenge: HumanChallenge,
    onPassed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = mockColors()
    var holding by remember(challenge.id) { mutableStateOf(false) }
    var holdProgress by remember(challenge.id) { mutableFloatStateOf(0f) }
    var holdCompleted by remember(challenge.id) { mutableStateOf(false) }
    var wrongCount by remember(challenge.id) { mutableIntStateOf(0) }
    var selectedWrong by remember(challenge.id) { mutableStateOf<Int?>(null) }

    LaunchedEffect(holding, challenge.id) {
        if (holding && !holdCompleted) {
            val stepMs = 30L
            val total = challenge.holdMillis.coerceAtLeast(600L)
            var elapsed = (holdProgress * total).toLong()
            while (holding && elapsed < total) {
                delay(stepMs)
                elapsed += stepMs
                holdProgress = (elapsed.toFloat() / total.toFloat()).coerceIn(0f, 1f)
            }
            if (holding && elapsed >= total) {
                holdCompleted = true
                holding = false
            }
        } else if (!holdCompleted) {
            holdProgress = 0f
        }
    }

    val animatedProgress by animateFloatAsState(
        targetValue = if (holdCompleted) 1f else holdProgress,
        animationSpec = tween(50),
        label = "holdFill",
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(c.canvas.copy(alpha = 0.96f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        MockCard(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
            padding = 20.dp,
            borderColor = c.warning.copy(alpha = 0.5f),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(CircleShape)
                        .background(c.warning.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(XnotesIcons.shield, contentDescription = null, tint = c.warning, modifier = Modifier.size(22.dp))
                }
                Text(
                    text = stringResource(R.string.mock_human_check_title),
                    color = c.ink,
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = challenge.reason,
                    color = c.inkMuted,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    textAlign = TextAlign.Center,
                )
            }

            Spacer(Modifier.height(16.dp))

            // Step 1: Press & hold
            val barShape = MaterialTheme.shapes.small
            val barTint = if (holdCompleted) c.positive else c.accent
            Text(
                text = stringResource(R.string.mock_human_check_step1),
                color = c.inkSubtle,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(barShape)
                    .background(c.surfaceSubtle)
                    .pointerInput(challenge.id, holdCompleted) {
                        if (holdCompleted) return@pointerInput
                        detectTapGestures(
                            onPress = {
                                holding = true
                                tryAwaitRelease()
                                holding = false
                            },
                        )
                    },
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(animatedProgress)
                        .background(barTint.copy(alpha = if (holdCompleted) 0.24f else 0.30f)),
                )
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    if (holdCompleted) {
                        Icon(XnotesIcons.check, contentDescription = null, tint = c.positive, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(
                        text = stringResource(
                            if (holdCompleted) R.string.mock_human_check_held
                            else if (holding) R.string.mock_human_check_holding
                            else R.string.mock_human_check_hold,
                        ),
                        color = if (holdCompleted) c.positive else c.ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // Step 2: Arithmetic confirmation
            Text(
                text = stringResource(R.string.mock_human_check_step2, challenge.expression),
                color = if (holdCompleted) c.ink else c.inkSubtle,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (opt in challenge.choices) {
                    val isWrong = selectedWrong == opt
                    val bg by animateColorAsState(
                        targetValue = when {
                            !holdCompleted -> c.surfaceSubtle.copy(alpha = 0.6f)
                            isWrong -> c.danger.copy(alpha = 0.18f)
                            else -> c.selBg
                        },
                        animationSpec = tween(120),
                        label = "choiceBg",
                    )
                    val fg = when {
                        !holdCompleted -> c.inkSubtle
                        isWrong -> c.danger
                        else -> c.selFg
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(42.dp)
                            .clip(barShape)
                            .background(bg)
                            .clickable(enabled = holdCompleted, role = Role.Button) {
                                if (opt == challenge.correctAnswer) {
                                    onPassed()
                                } else {
                                    selectedWrong = opt
                                    wrongCount++
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = opt.toString(),
                            color = fg,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
            if (wrongCount > 0) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.mock_human_check_retry),
                    color = c.danger,
                    fontSize = 11.5.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Post-exam Exam Shield integrity summary & expandable tamper-evident event timeline. */
@Composable
internal fun IntegrityReportCard(
    attemptId: String,
    report: IntegrityReport,
    modifier: Modifier = Modifier,
) {
    if (!report.isRecorded) return
    val c = mockColors()
    val tint = integrityStatusColor(report.status, c)
    val chainValid = remember(attemptId, report.chainHead, report.events.size) {
        IntegrityLedger.verifyChain(attemptId, report)
    }
    var expanded by remember(attemptId) { mutableStateOf(false) }

    MockCard(
        modifier = modifier,
        padding = 16.dp,
        borderColor = tint.copy(alpha = if (c.isDark) 0.36f else 0.30f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = when (report.status) {
                    IntegrityStatus.VERIFIED -> XnotesIcons.shieldCheck
                    IntegrityStatus.CAUTION -> XnotesIcons.shield
                    IntegrityStatus.FLAGGED -> XnotesIcons.shieldAlert
                },
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.mock_integrity_card_title),
                    color = c.ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = stringResource(
                        R.string.mock_integrity_receipt_line,
                        report.shortReceipt.ifEmpty { "—" },
                        stringResource(if (chainValid) R.string.mock_integrity_chain_ok else R.string.mock_integrity_chain_broken),
                    ),
                    color = c.inkMuted,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            MockTag(label = "${report.status.label} · ${report.score}/100", color = tint)
        }

        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IntegrityStatPill(stringResource(R.string.mock_integrity_leaves), report.focusLosses.toString(), Modifier.weight(1f))
            IntegrityStatPill(stringResource(R.string.mock_integrity_blocked_inputs), report.blockedTouches.toString(), Modifier.weight(1f))
            IntegrityStatPill(stringResource(R.string.mock_integrity_checks), report.humanChecksPassed.toString(), Modifier.weight(1f))
            IntegrityStatPill(stringResource(R.string.mock_integrity_events), report.totalEventCount.toString(), Modifier.weight(1f))
        }

        if (report.events.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.extraSmall)
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(
                        if (expanded) R.string.mock_integrity_hide_log else R.string.mock_integrity_show_log,
                        report.events.size,
                    ),
                    color = c.accent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                Icon(
                    imageVector = if (expanded) XnotesIcons.chevronUp else XnotesIcons.chevronDown,
                    contentDescription = null,
                    tint = c.accent,
                    modifier = Modifier.size(16.dp),
                )
            }
            if (expanded) {
                HorizontalDivider(color = c.borderSubtle, modifier = Modifier.padding(vertical = 6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (ev in report.events) {
                        val evTint = when (ev.kind.severity) {
                            IntegritySeverity.INFO -> c.inkSubtle
                            IntegritySeverity.WARN -> c.warning
                            IntegritySeverity.CRITICAL -> c.danger
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Text(
                                text = formatElapsed(ev.elapsedSec),
                                color = c.inkSubtle,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.widthIn(min = 42.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (ev.questionNumber > 0) "Q${ev.questionNumber} · ${ev.kind.label}" else ev.kind.label,
                                    color = evTint,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                if (ev.detail.isNotBlank()) {
                                    Text(
                                        text = ev.detail,
                                        color = c.inkMuted,
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun IntegrityStatPill(label: String, value: String, modifier: Modifier = Modifier) {
    val c = mockColors()
    Column(
        modifier = modifier
            .clip(MaterialTheme.shapes.small)
            .background(c.surfaceSubtle)
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, color = c.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(label, color = c.inkMuted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Ring-free 2-column live swatch picker for all 8 Mock Test themes. */
@Composable
internal fun MockThemePickerDialog(
    selected: MockThemeStyle,
    onSelect: (MockThemeStyle) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = mockColors()
    val appPal = LocalPalette.current
    val appSwatch = remember(appPal) {
        MockThemeSwatch(
            canvas = appPal.desk.toComposeColor(),
            surface = appPal.menuBg.toComposeColor(),
            accent = appPal.accent.toComposeColor(),
            ink = appPal.text.toComposeColor(),
            secondary = if (appPal.isDark) Color(0xFF6DD58C) else Color(0xFF1B7A43),
        )
    }
    val rows = remember { MockThemeStyle.entries.chunked(2) }

    SheetDialog(
        title = stringResource(R.string.mock_theme_picker_title),
        text = stringResource(R.string.mock_theme_picker_subtitle),
        width = 400.dp,
        onDismiss = onDismiss,
        foot = {
            SheetButton(
                label = stringResource(R.string.done),
                modifier = Modifier.fillMaxWidth(),
                onClick = onDismiss,
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 420.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (pair in rows) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (style in pair) {
                        val swatch = if (style == MockThemeStyle.APP) {
                            appSwatch
                        } else {
                            mockThemeSwatch(style, isDark = appPal.isDark, appFallback = c)
                        }
                        ThemeSwatchTile(
                            style = style,
                            swatch = swatch,
                            isSelected = style == selected,
                            modifier = Modifier.weight(1f),
                            onClick = { onSelect(style) },
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ThemeSwatchTile(
    style: MockThemeStyle,
    swatch: MockThemeSwatch,
    isSelected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val c = mockColors()
    val shape = MaterialTheme.shapes.small
    val containerBg by animateColorAsState(
        targetValue = if (isSelected) swatch.accent.copy(alpha = if (c.isDark) 0.22f else 0.14f) else c.surfaceSubtle,
        animationSpec = tween(140),
        label = "themeTileBg",
    )
    Column(
        modifier = modifier
            .clip(shape)
            .background(containerBg)
            .semantics { selected = isSelected }
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        // Mini mock-exam header & question preview swatch (no bright white rings).
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .clip(MaterialTheme.shapes.extraSmall)
                .background(swatch.canvas)
                .padding(5.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .width(34.dp)
                            .height(6.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(swatch.accent),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(swatch.secondary))
                        Box(Modifier.size(6.dp).clip(CircleShape).background(swatch.ink.copy(alpha = 0.28f)))
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(16.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(swatch.surface)
                        .padding(horizontal = 5.dp, vertical = 4.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Box(Modifier.fillMaxWidth(0.75f).height(2.5.dp).background(swatch.ink.copy(alpha = 0.65f)))
                        Box(Modifier.fillMaxWidth(0.45f).height(2.dp).background(swatch.ink.copy(alpha = 0.30f)))
                    }
                }
            }
            if (isSelected) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(swatch.accent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        XnotesIcons.check,
                        contentDescription = null,
                        tint = if (swatch.accent.luminance() > 0.45f) Color(0xFF0E1410) else Color.White,
                        modifier = Modifier.size(11.dp),
                    )
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = mockThemeLabel(style),
                color = if (isSelected) swatch.accent else c.ink,
                fontSize = 12.5.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = mockThemeSubtitle(style),
                color = c.inkMuted,
                fontSize = 10.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
