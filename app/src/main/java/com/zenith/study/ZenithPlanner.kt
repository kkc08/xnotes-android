package com.zenith.study

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

@Composable
internal fun ZenithPlanner(
    data: ZenithData,
    onSavePlan: (ZenithStudyPlan) -> Unit,
    onDeletePlan: (ZenithStudyPlan) -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
    val topicsById = remember(data.topics) { data.topics.associateBy { it.id } }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Chapter planner", style = androidx.compose.material3.MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Chain chapters in order, set a duration for each, and track its deadline.", color = AppPalette.TextMuted, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            }
            Button(onClick = { creating = true }, enabled = data.topics.isNotEmpty() && data.plans.size < 200, colors = ButtonDefaults.buttonColors(containerColor = AppPalette.Accent, contentColor = AppPalette.OnAccent)) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(" New plan")
            }
        }
        if (data.plans.isEmpty()) {
            ZenithEmptyState("No chapter plans yet", "Create a plan, choose chapters, and assign a number of days to each. Deadlines are chained from the plan start date.")
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 18.dp)) {
                items(data.plans, key = { it.id }) { plan ->
                    val chapterDetails = remember(plan, topicsById, data.tracks) {
                        val dueDates = runCatching { zenithPlanDueDates(plan.startDate, plan.chapters) }.getOrNull().orEmpty()
                        plan.chapters.mapIndexed { index, chapter ->
                            val topic = topicsById[chapter.topicId]
                            Triple(topic, dueDates.getOrNull(index)?.format(DateTimeFormatter.ISO_LOCAL_DATE) ?: "Date unavailable",
                                topic?.let { zenithTopicPercent(it, data.tracks) } ?: 0)
                        }
                    }
                    Surface(color = AppPalette.Surface, shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp), border = BorderStroke(1.dp, AppPalette.Border), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(plan.name, style = androidx.compose.material3.MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text("Starts ${plan.startDate} · ${plan.chapters.size} chapters", color = AppPalette.TextMuted, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
                                }
                                IconButton(onClick = { onDeletePlan(plan) }) { Icon(Icons.Default.DeleteOutline, "Delete plan", tint = AppPalette.Danger) }
                            }
                            chapterDetails.forEachIndexed { index, (topic, deadline, completion) ->
                                val chapter = plan.chapters[index]
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                    Text("${index + 1}.", Modifier.padding(end = 8.dp), color = AppPalette.Accent, fontWeight = FontWeight.Bold)
                                    Column(Modifier.weight(1f)) {
                                        Text(topic?.name ?: "Removed chapter", fontWeight = FontWeight.Medium)
                                        Text("${topic?.subject ?: "Chapter"} · ${chapter.durationDays} days · deadline $deadline", color = AppPalette.TextMuted, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                                    }
                                    Text("$completion%", color = AppPalette.Accent, style = androidx.compose.material3.MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (creating) ZenithCreatePlanDialog(
        topics = data.topics,
        onDismiss = { creating = false },
        onCreate = { plan -> creating = false; onSavePlan(plan) },
    )
}

@Composable
private fun ZenithCreatePlanDialog(
    topics: List<ZenithTopic>,
    onDismiss: () -> Unit,
    onCreate: (ZenithStudyPlan) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var startDate by remember { mutableStateOf(LocalDate.now().toString()) }
    var selectedTopicId by remember { mutableStateOf(topics.firstOrNull()?.id.orEmpty()) }
    var durationInput by remember { mutableStateOf("7") }
    var menuExpanded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    val sequence = remember { mutableStateListOf<ZenithPlanChapter>() }
    val topicsById = remember(topics) { topics.associateBy { it.id } }
    val selectedTopic = topicsById[selectedTopicId]
    val parsedStart = runCatching { LocalDate.parse(startDate) }.getOrNull()
    val dueDates = if (parsedStart != null) runCatching { zenithPlanDueDates(startDate, sequence) }.getOrNull().orEmpty() else emptyList()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Build a chapter sequence") },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth(), label = { Text("Plan name") }, singleLine = true)
                OutlinedTextField(
                    startDate, { startDate = it.take(10) }, Modifier.fillMaxWidth(),
                    label = { Text("Start date (YYYY-MM-DD)") }, singleLine = true,
                    supportingText = { Text(if (parsedStart == null) "Enter a real date in YYYY-MM-DD format." else "Each chapter's deadline follows the previous chapter.") },
                )
                Box {
                    OutlinedButton(onClick = { menuExpanded = true }, modifier = Modifier.fillMaxWidth(), enabled = topics.isNotEmpty()) {
                        Text(selectedTopic?.let { "${it.subject} · ${it.name}" } ?: "Select a chapter", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                        topics.forEach { topic ->
                            DropdownMenuItem(text = { Text("${topic.subject} · ${topic.name}", maxLines = 1, overflow = TextOverflow.Ellipsis) }, onClick = { selectedTopicId = topic.id; menuExpanded = false })
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        durationInput, { durationInput = it.filter(Char::isDigit).take(3) }, Modifier.weight(1f),
                        label = { Text("Duration in days") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    TextButton(enabled = selectedTopic != null && durationInput.toIntOrNull()?.let { it in 1..365 } == true && parsedStart != null && sequence.size < 100, onClick = {
                        val duration = durationInput.toIntOrNull() ?: return@TextButton
                        val trial = sequence.toList() + ZenithPlanChapter(selectedTopicId, duration)
                        if (runCatching { zenithPlanDueDates(startDate, trial) }.isSuccess) {
                            sequence.add(ZenithPlanChapter(selectedTopicId, duration))
                            error = ""
                        } else error = "The sequence would exceed the supported date range."
                    }) { Icon(Icons.Default.Add, null); Text(" Add") }
                }
                Text("Sequence · each deadline is the cumulative duration from the start date.", color = AppPalette.TextMuted, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                if (sequence.isEmpty()) Text("Add at least one chapter to build the chain.", color = AppPalette.TextMuted, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
                sequence.forEachIndexed { index, chapter ->
                    val topic = topicsById[chapter.topicId]
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${index + 1}. ${topic?.name ?: "Chapter"}", maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("${chapter.durationDays} days · deadline ${dueDates.getOrNull(index)?.toString() ?: "—"}", color = AppPalette.TextMuted, style = androidx.compose.material3.MaterialTheme.typography.labelSmall)
                        }
                        IconButton(onClick = { sequence.removeAt(index) }) { Icon(Icons.Default.DeleteOutline, "Remove chapter", tint = AppPalette.Danger) }
                    }
                }
                if (error.isNotBlank()) Text(error, color = AppPalette.Danger, style = androidx.compose.material3.MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank() && parsedStart != null && sequence.isNotEmpty(), onClick = {
            val safeDates = runCatching { zenithPlanDueDates(startDate, sequence.toList()) }.getOrNull()
            if (safeDates == null) error = "Check the start date and chapter durations."
            else onCreate(ZenithStudyPlan(UUID.randomUUID().toString(), name.trim(), startDate, sequence.toList()))
        }) { Text("Save plan") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
