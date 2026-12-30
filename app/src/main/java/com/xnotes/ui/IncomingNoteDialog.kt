package com.xnotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xnotes.R
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor

/** A ready-to-save plain-text payload from `ACTION_SEND` (`text/plain`) or `ACTION_VIEW` (`.txt`). */
data class PendingTextImport(
    val defaultTitle: String,
    val text: String,
    val fromFile: Boolean,
)

/** A candidate `.xnote` notebook that can receive appended plain text. */
data class AppendNoteTarget(
    val uri: String?,
    val title: String,
    val subtitle: String?,
    val isOpen: Boolean,
    val pane: Editor? = null,
)

/**
 * Dialog shown when another app shares plain text or opens a `.txt` file in Nitepad.
 * Lets the user either create a new `.xnote` notebook or append verbatim to an existing one.
 */
@Composable
fun IncomingTextImportDialog(
    pending: PendingTextImport,
    targets: List<AppendNoteTarget>,
    loadingTargets: Boolean,
    saving: Boolean,
    allowAppendExisting: Boolean,
    onDismiss: () -> Unit,
    onCreateNew: (String) -> Unit,
    onAppendTo: (AppendNoteTarget) -> Unit,
) {
    val palette = LocalPalette.current
    var noteTitle by remember(pending) { mutableStateOf(pending.defaultTitle) }
    var pickingExisting by remember(pending) { mutableStateOf(false) }

    val lineCount = remember(pending.text) { pending.text.count { it == '\n' } + 1 }
    val charCount = pending.text.length
    val preview = remember(pending.text) {
        pending.text.lineSequence().take(6).joinToString("\n").take(360)
    }
    val heading = if (pickingExisting) {
        stringResource(R.string.import_text_pick_note)
    } else if (pending.fromFile) {
        stringResource(R.string.import_text_file_title)
    } else {
        stringResource(R.string.import_text_shared_title)
    }
    val subtitle = stringResource(
        R.string.import_text_stats,
        pluralStringResource(R.plurals.import_text_lines, lineCount, lineCount),
        pluralStringResource(R.plurals.import_text_chars, charCount, charCount),
    )

    SheetDialog(
        title = heading,
        text = subtitle,
        width = 400.dp,
        onDismiss = { if (!saving) onDismiss() },
        foot = {
            if (pickingExisting) {
                DialogButtons {
                    DialogButton(stringResource(R.string.back), enabled = !saving) { pickingExisting = false }
                    DialogButton(stringResource(R.string.cancel), enabled = !saving, onClick = onDismiss)
                }
            } else {
                if (allowAppendExisting) {
                    SheetButton(
                        label = stringResource(R.string.import_text_add_existing),
                        modifier = Modifier.fillMaxWidth(),
                        kind = ButtonKind.PLAIN,
                        enabled = !saving,
                        onClick = { pickingExisting = true },
                    )
                }
                ConfirmButtons(
                    confirm = if (saving) stringResource(R.string.import_text_saving) else stringResource(R.string.import_text_save_new),
                    onCancel = onDismiss,
                    enabled = !saving && noteTitle.trim().isNotEmpty(),
                    onConfirm = { onCreateNew(noteTitle.trim()) },
                )
            }
        },
    ) {
        if (!pickingExisting) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.medium)
                    .background(panelColors().card)
                    .border(1.dp, palette.border.toComposeColor().copy(alpha = 0.6f), MaterialTheme.shapes.medium)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = preview.ifBlank { stringResource(R.string.import_text_whitespace_only) },
                    color = palette.textDim.toComposeColor(),
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            DialogField(
                value = noteTitle,
                onValueChange = { noteTitle = it },
                label = stringResource(R.string.import_text_name_label),
                placeholder = stringResource(R.string.untitled),
                autoFocus = false,
                onDone = {
                    val trimmed = noteTitle.trim()
                    if (!saving && trimmed.isNotEmpty()) onCreateNew(trimmed)
                },
                onEscape = { if (!saving) onDismiss() },
            )
        } else if (loadingTargets) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = palette.accent.toComposeColor())
                Text(stringResource(R.string.import_text_loading_notes), color = palette.textDim.toComposeColor(), fontSize = 14.sp)
            }
        } else if (targets.isEmpty()) {
            Text(
                stringResource(R.string.import_text_no_notes),
                color = palette.textDim.toComposeColor(),
                fontSize = 14.sp,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 14.dp),
            )
        } else {
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                targets.forEach { target ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .background(panelColors().card)
                            .clickable(enabled = !saving, role = Role.Button) { onAppendTo(target) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            XnotesIcons.note,
                            contentDescription = null,
                            tint = if (target.isOpen) palette.accent.toComposeColor() else palette.textDim.toComposeColor(),
                            modifier = Modifier.size(18.dp),
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                target.title,
                                color = palette.text.toComposeColor(),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val sub = target.subtitle
                            if (!sub.isNullOrBlank()) {
                                Text(
                                    sub,
                                    color = palette.textDim.toComposeColor(),
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (target.isOpen) {
                            Spacer(Modifier.size(2.dp))
                            Text(
                                stringResource(R.string.import_text_open_badge),
                                color = palette.accent.toComposeColor(),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}
