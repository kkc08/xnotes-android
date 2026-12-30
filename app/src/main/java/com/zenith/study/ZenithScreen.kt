package com.zenith.study

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.xnotes.ui.Editor
import com.xnotes.ui.rememberInAppFilePickerLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import com.xnotes.ui.rememberInAppSaveFileLauncher
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID

private val zenithPages = listOf("Dashboard", "All Topics", "Emergency", "Revision", "Planner", "Settings")
private val zenithSubjects = listOf("Physics", "Chemistry", "Maths", "Other")

@Composable
internal fun ZenithScreen(
    editor: Editor,
    dao: ZenithStateDao,
    ownerScope: CoroutineScope,
    revisionRequest: Int = 0,
) {
    val scope = ownerScope
    val context = LocalContext.current
    val writeMutex = remember(dao) { Mutex() }
    var data by remember(dao) { mutableStateOf<ZenithData?>(null) }
    var persistedData by remember(dao) { mutableStateOf<ZenithData?>(null) }
    val pendingSaveJob = remember(dao) { arrayOfNulls<Job>(1) }
    var page by rememberSaveable(dao) { mutableStateOf(if ((context as? android.app.Activity)?.intent?.getBooleanExtra("openZenithRevision", false) == true) "Revision" else "Dashboard") }
    var query by rememberSaveable(dao) { mutableStateOf("") }
    var searchIndex by remember(dao) { mutableStateOf<Pair<ZenithData, Map<String, String>>?>(null) }
    var searchResults by remember(dao) { mutableStateOf<Pair<String, List<ZenithTopic>>?>(null) }
    var selectedSubject by rememberSaveable(dao) { mutableStateOf("All") }
    var topicDialog by remember { mutableStateOf<ZenithTopic?>(null) }
    val reminderTopicId = (context as? android.app.Activity)?.intent?.getStringExtra("zenithTopicId")
    var handledReminderRequest by remember(dao) { mutableStateOf(0) }
    var addTopic by remember { mutableStateOf(false) }
    var deleteTopic by remember { mutableStateOf<ZenithTopic?>(null) }
    var pendingImport by remember { mutableStateOf<ZenithData?>(null) }
    var status by remember(dao) { mutableStateOf("") }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) status = "Revision dates are saved, but Android notifications are off. Enable notifications for Zenith in system settings to receive reminders."
    }

    LaunchedEffect(dao) {
        try {
            val saved = withContext(Dispatchers.IO) { dao.get(ZENITH_STATE_KEY) }
            val loaded = withContext(Dispatchers.Default) {
                saved?.let { decodeZenithData(it.json) } ?: defaultZenithData()
            }
            if (saved == null) {
                val starterJson = withContext(Dispatchers.Default) { encodeZenithData(loaded) }
                dao.put(ZenithStateEntity(json = starterJson))
            }
            persistedData = loaded
            data = loaded
            withContext(Dispatchers.IO) { syncZenithRevisionReminders(context, null, loaded) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            val defaults = withContext(Dispatchers.Default) { defaultZenithData() }
            data = defaults
            status = "Could not read stored Zenith progress. A fresh local starter set is shown; existing saved data was left untouched."
        }
    }

    LaunchedEffect(data, reminderTopicId, revisionRequest) {
        val loaded = data ?: return@LaunchedEffect
        val isNewRequest = revisionRequest > handledReminderRequest
        val initialDeepLink = handledReminderRequest == 0 && reminderTopicId != null
        if (isNewRequest || initialDeepLink) {
            handledReminderRequest = maxOf(revisionRequest, handledReminderRequest + 1)
            page = "Revision"
            topicDialog = reminderTopicId?.let { id -> loaded.topics.firstOrNull { it.id == id } }
        }
    }

    fun save(next: ZenithData) {
        val previous = data
        data = next
        status = "Saved on this device. Zenith progress is not uploaded or synced."
        val reviewScheduleChanged = previous != null &&
            (previous.topics !== next.topics || previous.revisionEnabled != next.revisionEnabled)
        val previousReviewDates = if (reviewScheduleChanged) previous!!.topics.associate { it.id to it.nextReviewAt } else emptyMap()
        val newlyScheduled = reviewScheduleChanged && next.topics.any { topic ->
            topic.nextReviewAt != null && previousReviewDates[topic.id] == null
        }
        val revisionReenabled = reviewScheduleChanged && previous?.revisionEnabled == false && next.revisionEnabled && next.topics.any { it.nextReviewAt != null }
        if ((newlyScheduled || revisionReenabled) && android.os.Build.VERSION.SDK_INT >= 33 &&
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        // Slider/text edits can emit many successive snapshots. Keep UI updates immediate, but
        // serialize and persist only the last snapshot after a short idle window.
        pendingSaveJob[0]?.cancel()
        pendingSaveJob[0] = scope.launch {
            try {
                delay(220)
                val snapshot = data ?: next
                val json = withContext(Dispatchers.Default) { encodeZenithData(snapshot) }
                val prior = persistedData
                writeMutex.withLock { dao.put(ZenithStateEntity(json = json)) }
                persistedData = snapshot
                withContext(Dispatchers.IO) { syncZenithRevisionReminders(context, prior, snapshot) }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = "Could not save Zenith progress. Keep the app open and try again." }
            finally {
                if (pendingSaveJob[0] === kotlinx.coroutines.currentCoroutineContext()[Job]) pendingSaveJob[0] = null
            }
        }
    }

    val exportBackup = rememberInAppSaveFileLauncher(editor, "application/json") { uri: Uri? ->
        val snapshot = data
        if (uri != null && snapshot != null) scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri, "wt") ?: error("Could not open the selected backup file.")
                    output.bufferedWriter(Charsets.UTF_8).use { it.write(encodeZenithData(snapshot)) }
                }
                status = "Backup exported. Keep it somewhere safe."
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { status = "Could not export the backup. Choose a writable location and try again." }
        }
    }
    val importBackup = rememberInAppFilePickerLauncher(editor) { uris ->
        val uri = uris.firstOrNull()
        if (uri != null) scope.launch {
            try {
                val imported = withContext(Dispatchers.IO) {
                    val input = context.contentResolver.openInputStream(uri) ?: error("Could not open the selected backup file.")
                    decodeZenithBackup(input)
                }
                pendingImport = imported
                status = "Backup validated. Confirm to replace the study data on this device."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { status = e.message?.take(180) ?: "That backup could not be imported." }
        }
    }

    fun changeTopic(updated: ZenithTopic) {
        val current = data ?: return
        val original = current.topics.firstOrNull { it.id == updated.id } ?: return
        val oldStatus = zenithTopicStatus(original, current.tracks)
        val newStatus = zenithTopicStatus(updated, current.tracks)
        val reviewed = if (oldStatus != "done" && newStatus == "done")
            firstZenithReview(updated, LocalDate.now(), current.intervalsDays, current.revisionEnabled, current.tracks)
        else updated
        save(current.copy(topics = current.topics.map { if (it.id == reviewed.id) reviewed else it }))
    }

    val current = data
    LaunchedEffect(current?.topics, current?.tracks) {
        val source = current ?: return@LaunchedEffect
        val index = withContext(Dispatchers.Default) {
            source.topics.associate { it.id to zenithTopicSearchText(it, source.tracks) }
        }
        searchIndex = source to index
    }
    LaunchedEffect(current?.topics, current?.tracks, query, searchIndex) {
        val source = current ?: return@LaunchedEffect
        val needle = query.trim().lowercase()
        if (needle.isBlank()) {
            searchResults = null
            return@LaunchedEffect
        }
        val index = searchIndex?.takeIf { it.first.topics === source.topics && it.first.tracks === source.tracks }?.second
        if (index == null) {
            searchResults = null
            return@LaunchedEffect
        }
        delay(90)
        val matches = withContext(Dispatchers.Default) {
            source.topics.filter { topic -> index[topic.id]?.contains(needle) == true }
        }
        searchResults = needle to matches
    }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            zenithPages.forEach { label ->
                FilterChip(selected = page == label, onClick = { page = label }, label = { Text(label) },
                    leadingIcon = if (label == "Dashboard") ({ Icon(Icons.Default.School, null, Modifier.size(16.dp)) }) else null)
            }
        }
        OutlinedTextField(
            value = query, onValueChange = { query = it.take(120) }, modifier = Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text("Search topics, subjects, notes and fields") }, leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = { if (query.isNotBlank()) IconButton(onClick = { query = "" }) { Icon(Icons.Default.DeleteOutline, "Clear search") } },
        )
        if (current == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = AppPalette.Accent) }
        } else if (query.isNotBlank()) {
            val needle = query.trim().lowercase()
            val matches = searchResults?.takeIf { it.first == needle }?.second
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Search results · ${matches?.size ?: "…"} topics", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (matches == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else if (matches.isEmpty()) ZenithEmptyState("No matching topics", "Try a chapter, subject, note, or one of your custom progress fields.")
                else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 18.dp)) {
                    items(matches, key = { it.id }) { topic -> ZenithTopicRow(topic, current.tracks, "Search", onClick = { topicDialog = topic }, onReview = { changeTopic(advanceZenithReview(topic, LocalDate.now(), current.intervalsDays)) }) }
                }
            }
        } else {
            when (page) {
                "Dashboard" -> ZenithDashboard(current, onCheckIn = {
                    val today = LocalDate.now().toString()
                    if (today !in current.attendance) {
                        val attendance = (current.attendance + today).filter(::validZenithDate).sortedDescending().take(4000).toSet()
                        save(current.copy(attendance = attendance))
                    }
                }, onClassCountChange = { count ->
                    val today = LocalDate.now().toString()
                    val counts = (current.classesByDate + (today to count.coerceIn(0, 100))).toSortedMap().entries.toList().takeLast(4000).associate { it.key to it.value }
                    val attendance = if (count > (current.classesByDate[today] ?: 0)) (current.attendance + today).filter(::validZenithDate).sortedDescending().take(4000).toSet() else current.attendance
                    save(current.copy(classesByDate = counts, attendance = attendance))
                }, onQuestionCountChange = { count ->
                    val today = LocalDate.now().toString()
                    val counts = (current.questionsByDate + (today to count.coerceIn(0, 100_000))).toSortedMap().entries.toList().takeLast(4000).associate { it.key to it.value }
                    val attendance = if (count > (current.questionsByDate[today] ?: 0)) (current.attendance + today).filter(::validZenithDate).sortedDescending().take(4000).toSet() else current.attendance
                    save(current.copy(questionsByDate = counts, attendance = attendance))
                }, onOpenRevision = { page = "Revision" }, onOpenTopics = { page = "All Topics" })
                "Settings" -> ZenithSettings(
                    current,
                    onChange = ::save,
                    onExport = { exportBackup.launch("zenith-backup-${LocalDate.now()}.json") },
                    onImport = { importBackup.launch(arrayOf("application/json", "text/*", "application/octet-stream")) },
                )
                "Planner" -> ZenithPlanner(
                    data = current,
                    onSavePlan = { plan -> save(current.copy(plans = (current.plans + plan).takeLast(200))) },
                    onDeletePlan = { plan -> save(current.copy(plans = current.plans.filterNot { it.id == plan.id })) },
                )
                else -> {
            val visibleTopics = remember(current.topics, page, current.revisionEnabled, selectedSubject) {
                when (page) {
                    "Emergency" -> current.topics.filter { it.emergency }
                    "Revision" -> if (current.revisionEnabled) current.topics.filter { it.nextReviewAt != null }.sortedBy { it.nextReviewAt } else emptyList()
                    else -> current.topics
                }.filter { selectedSubject == "All" || it.subject == selectedSubject }
            }
            val topicsBySubject = remember(visibleTopics) { visibleTopics.groupBy { it.subject } }
            val topicSubjects = remember(current.topics) { current.topics.mapTo(HashSet()) { it.subject } }
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(when (page) { "All Topics" -> "All topics"; "Emergency" -> "Emergency topics"; else -> "Revision queue" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                Text("${visibleTopics.size} topics · stored locally", style = MaterialTheme.typography.bodySmall, color = AppPalette.TextMuted)
                            }
                            if (page != "Revision") IconButton(enabled = current.topics.size < 500, onClick = { addTopic = true }) { Icon(Icons.Default.Add, "Add topic", tint = AppPalette.Accent) }
                        }
                        if (current.topics.size >= 500 && page != "Revision") Text("Topic limit reached (500). Delete a topic before adding another.", color = AppPalette.Warning, style = MaterialTheme.typography.bodySmall)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            (listOf("All") + zenithSubjects.filter { it in topicSubjects }).forEach { subject ->
                                FilterChip(selected = selectedSubject == subject, onClick = { selectedSubject = subject }, label = { Text(subject) })
                            }
                        }
                        if (visibleTopics.isEmpty()) {
                            ZenithEmptyState(
                                title = when (page) { "Emergency" -> "Nothing marked urgent"; "Revision" -> "Revision queue is clear"; else -> "No topics found" },
                                detail = if (page == "Revision" && !current.revisionEnabled) "Turn on spaced revision in Zenith settings to build your review queue." else if (page == "Revision") "Add a chapter from its topic details, or complete a topic to schedule review." else "Add a topic or change the subject filter.",
                            )
                        } else LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(bottom = 18.dp)) {
                            if (selectedSubject == "All" && query.isBlank() && page == "All Topics") {
                                zenithSubjects.filter { subject -> subject in topicsBySubject }.forEach { subject ->
                                    item(key = "subject-$subject") { Text(subject.uppercase(), Modifier.padding(top = 10.dp, start = 4.dp), color = AppPalette.Accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold) }
                                    items(topicsBySubject[subject].orEmpty(), key = { it.id }) { topic ->
                                        ZenithTopicRow(topic, current.tracks, page, onClick = { topicDialog = topic }, onReview = { changeTopic(advanceZenithReview(topic, LocalDate.now(), current.intervalsDays)) })
                                    }
                                }
                            } else items(visibleTopics, key = { it.id }) { topic ->
                                ZenithTopicRow(topic, current.tracks, page, onClick = { topicDialog = topic }, onReview = { changeTopic(advanceZenithReview(topic, LocalDate.now(), current.intervalsDays)) })
                            }
                        }
                    }
                }
            }
        }
        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.labelSmall, color = AppPalette.TextMuted, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }

    if (addTopic) ZenithAddTopicDialog(
        subjects = (zenithSubjects.filter { it != "Other" } + "Other").distinct(),
        onDismiss = { addTopic = false },
        onAdd = { subject, name ->
            addTopic = false
            data?.let { source ->
                if (source.topics.size >= 500) {
                    status = "Topic limit reached (500). Delete a topic before adding another."
                } else {
                    val progress = source.tracks.associate { it.key to ZenithTrackProgress() }
                    save(source.copy(topics = source.topics + ZenithTopic(id = UUID.randomUUID().toString(), subject = subject, name = name, tracks = progress, emergency = page == "Emergency")))
                }
            }
        },
    )
    topicDialog?.let { topic ->
        val source = data ?: return@let
        ZenithTopicDialog(
            topic = topic,
            tracks = source.tracks,
            intervals = source.intervalsDays,
            revisionEnabled = source.revisionEnabled,
            onDismiss = { topicDialog = null },
            onSave = { updated -> topicDialog = null; changeTopic(updated) },
            onDelete = { deleteTopic = topic; topicDialog = null },
        )
    }
    deleteTopic?.let { topic ->
        AlertDialog(
            onDismissRequest = { deleteTopic = null },
            title = { Text("Delete topic?") },
            text = { Text("Delete ${topic.name} and its local progress? This cannot be undone.") },
            confirmButton = { TextButton(onClick = {
                deleteTopic = null
                data?.let { source -> save(source.copy(topics = source.topics.filterNot { it.id == topic.id })) }
            }) { Text("Delete", color = AppPalette.Danger) } },
            dismissButton = { TextButton(onClick = { deleteTopic = null }) { Text("Cancel") } },
        )
    }
    pendingImport?.let { imported ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Replace local study data?") },
            text = { Text("This backup contains ${imported.topics.size} topics and ${imported.plans.size} plans. Replacing will overwrite the current study data on this device.") },
            confirmButton = { TextButton(onClick = { pendingImport = null; save(imported); status = "Backup imported and saved on this device." }) { Text("Replace data") } },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ZenithDashboard(data: ZenithData, onCheckIn: () -> Unit, onClassCountChange: (Int) -> Unit, onQuestionCountChange: (Int) -> Unit, onOpenRevision: () -> Unit, onOpenTopics: () -> Unit) {
    val today = LocalDate.now()
    val streak = remember(data.attendance, today) { zenithStudyStreak(data.attendance, today) }
    val points = remember(data.topics, data.tracks) { data.topics.sumOf { zenithPoints(it, data.tracks) } }
    val due = remember(data.topics, data.tracks, data.revisionEnabled, today) {
        if (data.revisionEnabled) data.topics.filter { isZenithReviewDue(it, today, data.tracks) } else emptyList()
    }
    val complete = remember(data.topics, data.tracks) { data.topics.count { zenithTopicStatus(it, data.tracks) == "done" } }
    val subjectGroups = remember(data.topics) { data.topics.groupBy { it.subject } }
    val subjectPercents = remember(data.topics, data.tracks) {
        subjectGroups.mapValues { (_, topics) -> topics.map { zenithTopicPercent(it, data.tracks) }.average().toInt() }
    }
    val checkedIn = today.toString() in data.attendance
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("YOUR PREP, IN FOCUS", color = AppPalette.Accent, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        Text("Zenith dashboard", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Text("A private study tracker on this device. No account, server, or network connection is required.", color = AppPalette.TextMuted, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ZenithStatCard("STREAK", "$streak days", Icons.Default.LocalFireDepartment, Modifier.weight(1f))
            ZenithStatCard("ZENITH POINTS", points.toString(), Icons.Default.School, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ZenithStatCard("LEVEL", zenithLevel(points), Icons.Default.CheckCircle, Modifier.weight(1f))
            ZenithStatCard("COMPLETED", "$complete / ${data.topics.size}", Icons.Default.CheckCircle, Modifier.weight(1f))
        }
        Button(onClick = onCheckIn, enabled = !checkedIn, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = AppPalette.Accent, contentColor = AppPalette.OnAccent)) {
            Icon(Icons.Default.LocalFireDepartment, null); Spacer(Modifier.width(8.dp)); Text(if (checkedIn) "Study check-in complete today" else "Mark today as a study day")
        }
        val classesToday = data.classesByDate[today.toString()] ?: 0
        Surface(Modifier.fillMaxWidth(), color = AppPalette.Surface, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, AppPalette.Border)) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("CLASSES TODAY", style = MaterialTheme.typography.labelSmall, color = AppPalette.TextMuted, fontWeight = FontWeight.Bold)
                    Text("$classesToday / ${data.dailyClasses} target", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(onClick = { onClassCountChange((classesToday - 1).coerceAtLeast(0)) }, enabled = classesToday > 0) { Text("−") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { onClassCountChange((classesToday + 1).coerceAtMost(100)) }, enabled = classesToday < 100) { Text("+") }
            }
        }
        val questionsToday = data.questionsByDate[today.toString()] ?: 0
        Surface(Modifier.fillMaxWidth(), color = AppPalette.Surface, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, AppPalette.Border)) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("QUESTIONS TODAY", style = MaterialTheme.typography.labelSmall, color = AppPalette.TextMuted, fontWeight = FontWeight.Bold)
                    Text("$questionsToday solved", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(onClick = { onQuestionCountChange((questionsToday - 1).coerceAtLeast(0)) }, enabled = questionsToday > 0) { Text("−") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { onQuestionCountChange((questionsToday + 1).coerceAtMost(100_000)) }, enabled = questionsToday < 100_000) { Text("+") }
            }
        }
        val chartDates = (6 downTo 0).map { today.minusDays(it.toLong()) }
        ZenithTrendChart("Classes · last 7 days", chartDates.map { it to (data.classesByDate[it.toString()] ?: 0) }, AppPalette.Accent)
        ZenithTrendChart("Questions · last 7 days", chartDates.map { it to (data.questionsByDate[it.toString()] ?: 0) }, AppPalette.Warning)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("REVISION DUE", style = MaterialTheme.typography.labelSmall, color = AppPalette.TextMuted, fontWeight = FontWeight.Bold)
                Text(if (due.isEmpty()) "You are up to date" else "${due.size} topic${if (due.size == 1) "" else "s"} ready to review", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }
            TextButton(onClick = onOpenRevision) { Text("Open queue") }
        }
        subjectGroups.keys.forEach { subject ->
            val group = subjectGroups[subject].orEmpty()
            val percent = subjectPercents[subject] ?: 0
            Surface(Modifier.fillMaxWidth(), color = AppPalette.Surface, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, AppPalette.Border)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(subject, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Text("$percent% · ${group.size} topics", color = AppPalette.TextMuted, style = MaterialTheme.typography.labelSmall)
                    }
                    LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth(), color = AppPalette.Accent, trackColor = AppPalette.SurfaceVariant)
                }
            }
        }
        TextButton(onClick = onOpenTopics, modifier = Modifier.align(Alignment.End)) { Text("Browse topics") }
    }
}

@Composable
private fun ZenithTrendChart(title: String, values: List<Pair<LocalDate, Int>>, color: Color) {
    val maximum = values.maxOfOrNull { it.second }?.coerceAtLeast(1) ?: 1
    val total = values.sumOf { it.second }
    Surface(Modifier.fillMaxWidth(), color = AppPalette.Surface, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, AppPalette.Border)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("$total total", color = AppPalette.TextMuted, style = MaterialTheme.typography.labelSmall)
            }
            val guideColor = AppPalette.Border
            Canvas(Modifier.fillMaxWidth().height(112.dp)) {
                val bottom = size.height - 2.dp.toPx()
                for (line in 0..3) {
                    val y = bottom - (bottom * line / 3f)
                    drawLine(guideColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                }
                val slotWidth = size.width / values.size.coerceAtLeast(1)
                val barWidth = slotWidth * .46f
                values.forEachIndexed { index, entry ->
                    val barHeight = (entry.second.toFloat() / maximum) * (bottom - 4.dp.toPx())
                    val x = index * slotWidth + (slotWidth - barWidth) / 2f
                    drawRoundRect(color, Offset(x, bottom - barHeight.coerceAtLeast(2.dp.toPx())), Size(barWidth, barHeight.coerceAtLeast(2.dp.toPx())), CornerRadius(barWidth / 2f, barWidth / 2f))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                values.forEach { (date, _) -> Text(date.format(DateTimeFormatter.ofPattern("M/d")), style = MaterialTheme.typography.labelSmall, color = AppPalette.TextMuted) }
            }
            Text("Peak: $maximum", style = MaterialTheme.typography.labelSmall, color = AppPalette.TextMuted)
        }
    }
}

@Composable
private fun ZenithStatCard(title: String, value: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier) {
    Surface(modifier, color = AppPalette.Surface, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, AppPalette.Border)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(icon, null, Modifier.size(16.dp), tint = AppPalette.Accent)
                Text(title, color = AppPalette.TextMuted, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun ZenithTopicRow(topic: ZenithTopic, tracks: List<ZenithTrackDefinition>, page: String, onClick: () -> Unit, onReview: () -> Unit) {
    val percent = remember(topic, tracks) { zenithTopicPercent(topic, tracks) }
    val status = remember(topic, tracks) { zenithTopicStatus(topic, tracks) }
    val today = LocalDate.now()
    val reviewDue = remember(topic, tracks, today) { isZenithReviewDue(topic, today, tracks) }
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        color = AppPalette.Surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, if (topic.emergency) AppPalette.Warning.copy(alpha = .55f) else AppPalette.Border),
    ) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(topic.name, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${topic.subject} · ${status.replace('-', ' ')}", color = AppPalette.TextMuted, style = MaterialTheme.typography.labelSmall)
                }
                if (topic.emergency) Icon(Icons.Default.LocalFireDepartment, "Emergency topic", tint = AppPalette.Warning)
                if (page == "Revision" && topic.nextReviewAt != null) {
                    TextButton(onClick = onReview, enabled = reviewDue) { Icon(Icons.Default.Refresh, null); Text(if (reviewDue) "Review" else topic.nextReviewAt) }
                } else Icon(Icons.Default.Edit, "Edit topic", tint = AppPalette.TextMuted, modifier = Modifier.size(18.dp))
            }
            LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth(), color = AppPalette.Accent, trackColor = AppPalette.SurfaceVariant)
            if (page == "Revision") Text("${topic.revisionStage + 1} / review cycle · ${topic.lastReviewedAt?.let { "Last reviewed $it" } ?: "Not reviewed yet"}", style = MaterialTheme.typography.labelSmall, color = AppPalette.TextMuted)
        }
    }
}

@Composable
private fun ZenithSettings(
    data: ZenithData,
    onChange: (ZenithData) -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
) {
    var showAddField by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("SETTINGS", color = AppPalette.Accent, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
        Text("Zenith preferences", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Surface(Modifier.fillMaxWidth(), color = AppPalette.Surface, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, AppPalette.Border)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Appearance", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("Zenith follows the current Notepad appearance and accent settings.", color = AppPalette.TextMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
        Surface(Modifier.fillMaxWidth(), color = AppPalette.Surface, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, AppPalette.Border)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("Spaced revision", fontWeight = FontWeight.SemiBold); Text("Schedule any chapter for spaced review and local reminders.", color = AppPalette.TextMuted, style = MaterialTheme.typography.bodySmall) }
                    Switch(checked = data.revisionEnabled, onCheckedChange = { enabled ->
                        val topics = if (!enabled) data.topics else data.topics.map { topic ->
                            if (zenithTopicStatus(topic, data.tracks) == "done" && topic.nextReviewAt == null)
                                firstZenithReview(topic, LocalDate.now(), data.intervalsDays, true, data.tracks)
                            else topic
                        }
                        onChange(data.copy(revisionEnabled = enabled, topics = topics))
                    })
                }
                Text("Review intervals (days)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1, 3, 7, 15, 30).forEach { interval ->
                        FilterChip(selected = interval in data.intervalsDays, onClick = {
                            val updated = if (interval in data.intervalsDays) data.intervalsDays - interval else data.intervalsDays + interval
                            if (updated.isNotEmpty()) onChange(data.copy(intervalsDays = updated.sorted()))
                        }, label = { Text("${interval}d") })
                    }
                }
                Text("The app advances each completed topic through the selected intervals after each review.", style = MaterialTheme.typography.bodySmall, color = AppPalette.TextMuted)
            }
        }
        Surface(Modifier.fillMaxWidth(), color = AppPalette.Surface, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, AppPalette.Border)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Daily classes target", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = { onChange(data.copy(dailyClasses = (data.dailyClasses - 1).coerceAtLeast(1))) }) { Text("−") }
                    Text(data.dailyClasses.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    OutlinedButton(onClick = { onChange(data.copy(dailyClasses = (data.dailyClasses + 1).coerceAtMost(20))) }) { Text("+") }
                }
                Text("Study streak and Zenith points are calculated from your local check-ins and topic progress.", style = MaterialTheme.typography.bodySmall, color = AppPalette.TextMuted)
            }
        }
        Surface(Modifier.fillMaxWidth(), color = AppPalette.Surface, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, AppPalette.Border)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Topic progress fields", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("Fields appear on every topic as a slider or a session counter. Removing one clears its values from all topics.", color = AppPalette.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { showAddField = true }, enabled = data.tracks.size < 20) { Icon(Icons.Default.Add, "Add progress field", tint = AppPalette.Accent) }
                }
                data.tracks.forEach { field ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Surface(Modifier.size(10.dp), color = runCatching { Color(android.graphics.Color.parseColor(field.color)) }.getOrDefault(AppPalette.Accent), shape = RoundedCornerShape(50)) { }
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(field.label, fontWeight = FontWeight.Medium)
                            Text(if (field.mode == "sessions") "Session counter · completed / total" else "Progress slider · 0–100%", color = AppPalette.TextMuted, style = MaterialTheme.typography.labelSmall)
                        }
                        IconButton(onClick = {
                            val remaining = data.tracks.filterNot { it.key == field.key }
                            if (remaining.isNotEmpty()) {
                                val topics = data.topics.map { topic -> topic.copy(tracks = topic.tracks - field.key) }
                                onChange(data.copy(tracks = remaining, topics = topics))
                            }
                        }, enabled = data.tracks.size > 1) { Icon(Icons.Default.DeleteOutline, "Remove ${field.label}", tint = AppPalette.Danger) }
                    }
                }
                if (data.tracks.size >= 20) Text("Field limit reached (20).", color = AppPalette.Warning, style = MaterialTheme.typography.bodySmall)
            }
        }
        Surface(Modifier.fillMaxWidth(), color = AppPalette.Surface, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, AppPalette.Border)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Local storage", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("Your study history stays in this app's private database. It is not uploaded or synced.", color = AppPalette.TextMuted, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onExport, modifier = Modifier.weight(1f)) { Text("Export backup") }
                    OutlinedButton(onClick = onImport, modifier = Modifier.weight(1f)) { Text("Import backup") }
                }
                Text("Import validates the file and asks before replacing current progress.", color = AppPalette.TextMuted, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    if (showAddField) ZenithAddProgressFieldDialog(
        existing = data.tracks,
        onDismiss = { showAddField = false },
        onAdd = { label, mode ->
            showAddField = false
            if (data.tracks.size < 20 && data.tracks.none { it.label.equals(label, true) }) {
                val base = label.trim().replace(Regex("[^A-Za-z0-9_-]+"), "_").trim('_').take(30).ifBlank { "field" }
                var key = base
                var suffix = 2
                while (data.tracks.any { it.key.equals(key, true) }) key = "${base.take(34)}_${suffix++}"
                val colors = listOf("#7BA5F0", "#6ECB94", "#E0B558", "#E387B0", "#A98FE8", "#52B8C2")
                val field = ZenithTrackDefinition(key, label.trim(), mode, 1, colors[data.tracks.size % colors.size])
                val topics = data.topics.map { topic -> topic.copy(tracks = topic.tracks + (key to ZenithTrackProgress())) }
                onChange(data.copy(tracks = data.tracks + field, topics = topics))
            }
        },
    )
}

@Composable
private fun ZenithAddProgressFieldDialog(existing: List<ZenithTrackDefinition>, onDismiss: () -> Unit, onAdd: (String, String) -> Unit) {
    var label by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf("progress") }
    val duplicate = existing.any { it.label.equals(label.trim(), true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add topic field") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(label, { label = it.take(48) }, Modifier.fillMaxWidth(), label = { Text("Field name") }, singleLine = true)
                Text("Entry type", style = MaterialTheme.typography.labelMedium, color = AppPalette.TextMuted)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = mode == "progress", onClick = { mode = "progress" }, label = { Text("Slider") })
                    FilterChip(selected = mode == "sessions", onClick = { mode = "sessions" }, label = { Text("Session counter") })
                }
                Text(if (mode == "progress") "Adds a 0–100% slider to every topic." else "Adds completed and total number fields to every topic.", color = AppPalette.TextMuted, style = MaterialTheme.typography.bodySmall)
                if (duplicate) Text("A field with this name already exists.", color = AppPalette.Danger, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = label.isNotBlank() && !duplicate && existing.size < 20, onClick = { onAdd(label.trim(), mode) }) { Text("Add field") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ZenithAddTopicDialog(subjects: List<String>, onDismiss: () -> Unit, onAdd: (String, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var subject by remember { mutableStateOf(subjects.firstOrNull() ?: "Other") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add a topic") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { if (it.length <= 120) name = it }, Modifier.fillMaxWidth(), label = { Text("Topic name") }, singleLine = true)
                Text("Subject", style = MaterialTheme.typography.labelMedium, color = AppPalette.TextMuted)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    subjects.forEach { option -> FilterChip(selected = subject == option, onClick = { subject = option }, label = { Text(option) }) }
                }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onAdd(subject, name.trim()) }) { Text("Add topic") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ZenithTopicDialog(
    topic: ZenithTopic,
    tracks: List<ZenithTrackDefinition>,
    intervals: List<Int>,
    revisionEnabled: Boolean,
    onDismiss: () -> Unit,
    onSave: (ZenithTopic) -> Unit,
    onDelete: () -> Unit,
) {
    var draft by remember(topic.id) { mutableStateOf(topic) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(topic.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${topic.subject} · ${zenithTopicPercent(draft, tracks)}%", color = AppPalette.TextMuted, style = MaterialTheme.typography.labelMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Emergency priority", Modifier.weight(1f))
                    Switch(checked = draft.emergency, onCheckedChange = { draft = draft.copy(emergency = it) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Revision reminders", fontWeight = FontWeight.SemiBold)
                        Text(draft.nextReviewAt?.let { "Next reminder: $it" } ?: "Not in revision queue", color = AppPalette.TextMuted, style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(enabled = revisionEnabled, onClick = {
                        draft = if (draft.nextReviewAt == null) scheduleZenithReview(draft, LocalDate.now(), intervals, revisionEnabled)
                        else draft.copy(revisionStage = 0, lastReviewedAt = null, nextReviewAt = null)
                    }) { Text(if (draft.nextReviewAt == null) "Add chapter" else "Remove") }
                }
                tracks.forEach { track ->
                    val progress = draft.tracks[track.key] ?: ZenithTrackProgress()
                    Text(track.label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    if (track.mode == "sessions") {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${track.label} complete: ${progress.done} / ${progress.total}", Modifier.weight(1f), color = AppPalette.TextMuted)
                            OutlinedButton(onClick = { draft = draft.copy(tracks = draft.tracks + (track.key to progress.copy(done = (progress.done - 1).coerceAtLeast(0)))) }) { Text("−") }
                            OutlinedButton(onClick = {
                                val total = if (progress.total == 0) 1 else progress.total
                                draft = draft.copy(tracks = draft.tracks + (track.key to progress.copy(done = (progress.done + 1).coerceAtMost(total), total = total)))
                            }) { Text("+") }
                        }
                        OutlinedTextField(
                            value = if (progress.total == 0) "" else progress.total.toString(),
                            onValueChange = { value ->
                                val total = value.filter(Char::isDigit).take(4).toIntOrNull()?.coerceAtLeast(progress.done) ?: 0
                                draft = draft.copy(tracks = draft.tracks + (track.key to progress.copy(total = total, done = progress.done.coerceAtMost(total))))
                            },
                            label = { Text("Total ${track.label} (optional)") }, singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Slider(
                                value = progress.value.toFloat(),
                                onValueChange = { value -> draft = draft.copy(tracks = draft.tracks + (track.key to progress.copy(value = value.toInt()))) },
                                valueRange = 0f..100f, steps = 4, modifier = Modifier.weight(1f),
                            )
                            Text("${progress.value}%", modifier = Modifier.width(42.dp), color = AppPalette.TextMuted, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                OutlinedTextField(draft.notes, { if (it.length <= 4000) draft = draft.copy(notes = it) }, Modifier.fillMaxWidth(), label = { Text("Notes / weak spots / page references") }, minLines = 2, maxLines = 5)
                if (draft.nextReviewAt != null && revisionEnabled) {
                    val next = draft.nextReviewAt?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    Text(if (next == null) "No upcoming review scheduled" else "Next review: ${next.format(DateTimeFormatter.ISO_LOCAL_DATE)}", color = AppPalette.TextMuted, style = MaterialTheme.typography.bodySmall)
                    Text("Review intervals: ${intervals.joinToString(" → ")} days", color = AppPalette.TextMuted, style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(draft) }) { Text("Save") } },
        dismissButton = {
            Row {
                TextButton(onClick = onDelete) { Icon(Icons.Default.DeleteOutline, null, tint = AppPalette.Danger); Text("Delete", color = AppPalette.Danger) }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

@Composable
internal fun ZenithEmptyState(title: String, detail: String) {
    Surface(Modifier.fillMaxWidth(), color = AppPalette.Surface, shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, AppPalette.Border)) {
        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(detail, color = AppPalette.TextMuted, style = MaterialTheme.typography.bodySmall)
        }
    }
}
