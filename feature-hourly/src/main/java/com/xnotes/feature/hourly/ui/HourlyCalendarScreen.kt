package com.xnotes.feature.hourly.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.platform.LocalContext
import com.xnotes.feature.hourly.data.HourlyDatabase
import com.xnotes.feature.hourly.data.HourlyRepository
import com.xnotes.feature.hourly.data.HourRow
import com.xnotes.feature.hourly.data.HourTagCrossRef
import com.xnotes.feature.hourly.data.PlanHourTagCrossRef
import com.xnotes.feature.hourly.data.TagEntity
import com.xnotes.feature.hourly.data.TagNode
import com.xnotes.feature.hourly.domain.HourlyMode
import com.xnotes.feature.hourly.domain.HourlyTab
import com.xnotes.feature.hourly.domain.PlanRealityCalculator
import com.xnotes.feature.hourly.domain.HourlyUiState
import com.xnotes.feature.hourly.domain.HourlyViewModel
import com.xnotes.feature.hourly.domain.TrendsUiModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val paletteColors = listOf("#f59e0b", "#ef4444", "#ec4899", "#a855f7", "#6366f1", "#3b82f6", "#0ea5e9", "#22d3ee", "#14b8a6", "#10b981", "#84cc16", "#eab308")

/** Standalone Hourly Calendar destination. It reads MaterialTheme so Xnotes appearance changes apply immediately. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HourlyCalendarScreen() {
    val context = LocalContext.current
    val repository = remember(context) {
        val database = HourlyDatabase.get(context)
        HourlyRepository(database.tagDao(), database.dayDao())
    }
    val factory = remember(repository) { HourlyViewModel.Factory(repository) }
    val vm: HourlyViewModel = viewModel(factory = factory)
    val state by vm.state.collectAsStateWithLifecycle()
    DisposableEffect(vm) { onDispose { vm.flushPendingNotes() } }
    val colors = MaterialTheme.colorScheme
    val tabs = listOf(HourlyTab.DAY to "Day", HourlyTab.COMPARE to "Plan vs reality", HourlyTab.STATS to "Stats", HourlyTab.CALENDAR to "Calendar")

    Column(Modifier.fillMaxSize().background(colors.background).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text("ZENITH", style = MaterialTheme.typography.labelSmall, color = colors.primary, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                Text("Planner & Reality", style = MaterialTheme.typography.headlineSmall, color = colors.onBackground)
            }
            if (state.activeTab == HourlyTab.DAY) {
                OutlinedButton(onClick = vm::openManageTags, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 7.dp)) {
                    Icon(Icons.Default.Settings, null, Modifier.size(17.dp)); Spacer(Modifier.width(6.dp)); Text("Tags")
                }
            }
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            tabs.forEach { (tab, label) ->
                FilterChip(selected = state.activeTab == tab, onClick = { vm.setTab(tab) }, label = { Text(label, maxLines = 1) })
            }
        }
        when (state.activeTab) {
            HourlyTab.DAY -> HourlyDayView(state, vm)
            HourlyTab.COMPARE -> PlanRealityView(state, vm)
            HourlyTab.STATS -> HourlyTrendsView(state, vm)
            HourlyTab.CALENDAR -> MonthCalendarView(state, vm)
        }
        state.notice?.let { Text(it, color = colors.error, style = MaterialTheme.typography.labelSmall) }
    }

    state.pickerOpenForHour?.let { hour ->
        val rows = if (state.pickerForPlan) state.planRows else state.rows
        HourlyTagPicker(
            hour = hour,
            tags = state.visibleTags,
            selected = rows.getOrNull(hour)?.tagIds.orEmpty().toSet(),
            expanded = state.expandedParents,
            onToggle = vm::toggleTag,
            onToggleExpanded = vm::toggleExpanded,
            onClear = { vm.clearHour(hour); vm.closePicker() },
            onDismiss = vm::closePicker,
        )
    }
    if (state.manageTagsOpen) HourlyManageTagsDialog(state, vm)
}

@Composable
private fun HourlyDayView(state: HourlyUiState, vm: HourlyViewModel) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilledTonalIconButton(onClick = vm::prevDay) { Icon(Icons.Default.ArrowBack, "Previous day") }
            FilledTonalIconButton(onClick = vm::nextDay, enabled = !state.isToday) { Icon(Icons.Default.ArrowForward, "Next day") }
            Text(state.selectedDate.format(DateTimeFormatter.ofPattern("EEEE, MMM d, yyyy", Locale.getDefault())), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = vm::goToday) { Text("Today") }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(bottom = 4.dp)) {
            items(state.strip, key = { it.date.toString() }) { item ->
                DayChip(item.date, item.logged, item.isSelected, item.isToday, item.futureDisabled) { vm.selectDate(item.date) }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SingleChoiceSegmentedButtonRow {
                SegmentedButton(selected = state.mode == HourlyMode.PLAN, onClick = { vm.setMode(HourlyMode.PLAN) }, shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)) { Text("Plan") }
                SegmentedButton(selected = state.mode == HourlyMode.REALITY, onClick = { vm.setMode(HourlyMode.REALITY) }, shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)) { Text("Reality") }
            }
            if (state.mode == HourlyMode.PLAN) {
                TextButton(onClick = vm::useTypicalDay) { Text("Typical day") }
                TextButton(onClick = vm::copyYesterdayPlan) { Text("Copy yesterday") }
            } else {
                TextButton(onClick = vm::fillRealityFromPlan) { Text("Log plan as done") }
            }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            if (maxWidth >= 860.dp) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
                    HourRows(state, vm, Modifier.weight(1f).fillMaxHeight())
                    DaySummaryCard(state, Modifier.width(285.dp))
                }
            } else {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HourRows(state, vm, Modifier.weight(1f).fillMaxWidth())
                    DaySummaryCard(state, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

@Composable
private fun DayChip(date: LocalDate, logged: Int, selected: Boolean, today: Boolean, disabled: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, enabled = !disabled, modifier = Modifier.width(56.dp), shape = RoundedCornerShape(13.dp),
        color = if (selected) colors.primaryContainer else colors.surface,
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.outlineVariant)) {
        Column(Modifier.padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(date.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.getDefault()).uppercase(), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            Text(date.dayOfMonth.toString(), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = if (today) colors.primary else colors.onSurface)
            Box(Modifier.width(34.dp).height(3.dp).clip(CircleShape).background(colors.surfaceVariant)) {
                Box(Modifier.fillMaxWidth((logged / 24f).coerceIn(0f, 1f)).fillMaxHeight().background(colors.primary))
            }
        }
    }
}

@Composable
private fun HourRows(state: HourlyUiState, vm: HourlyViewModel, modifier: Modifier = Modifier) {
    val rows = if (state.mode == HourlyMode.PLAN) state.planRows else state.rows
    LazyColumn(modifier, verticalArrangement = Arrangement.spacedBy(1.dp), contentPadding = PaddingValues(bottom = 8.dp)) {
        items(rows, key = { it.hour }) { row ->
            HourRowItem(row, state.allTags, isNow = state.mode == HourlyMode.REALITY && state.isToday && row.hour == java.time.LocalTime.now().hour,
                onOpenPicker = { vm.openPicker(row.hour) }, onNote = { vm.saveNote(row.hour, it) })
        }
    }
}

@Composable
private fun DaySummaryCard(state: HourlyUiState, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val rows = if (state.mode == HourlyMode.PLAN) state.planRows else state.rows
    val perTag = rows.flatMap(HourRow::tagIds).groupingBy { it }.eachCount()
    val logged = rows.count { it.tagIds.isNotEmpty() }
    CalendarCard(modifier, title = if (state.mode == HourlyMode.PLAN) "Planned hours" else "Actual vs plan") {
        SummaryMetric("Hours logged", "$logged / 24")
        SummaryMetric("Study total", "${perTag["study"] ?: 0}h", tagColor(state.allTags.firstOrNull { it.id == "study" }?.colorHex))
        SummaryMetric("Sleep total", "${perTag["sleep"] ?: 0}h", tagColor(state.allTags.firstOrNull { it.id == "sleep" }?.colorHex))
        HorizontalDivider(color = colors.outlineVariant)
        val max = maxOf(1, perTag.values.maxOrNull() ?: 0)
        val ordered = state.allTags.filter { (perTag[it.id] ?: 0) > 0 }
        if (ordered.isEmpty()) Text("No tags yet — tap + tag on an hour to get started.", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        ordered.forEach { tag ->
            val amount = perTag[tag.id] ?: 0
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(tag.name, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                Text("${amount}h", style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
            }
            LinearProgressIndicator(progress = { amount / max.toFloat() }, modifier = Modifier.fillMaxWidth().height(5.dp), color = tagColor(tag.colorHex), trackColor = colors.surfaceVariant)
        }
    }
}

@Composable
private fun SummaryMetric(label: String, value: String, color: Color? = null) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        Text(value, color = color ?: scheme.onSurface, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun HourlyTrendsView(state: HourlyUiState, vm: HourlyViewModel) {
    val colors = MaterialTheme.colorScheme
    val trends = state.trends ?: return
    val flat = state.allTags
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(7, 14, 30).forEach { days -> FilterChip(selected = state.range == days, onClick = { vm.setRange(days) }, label = { Text("$days days") }) }
            }
            Spacer(Modifier.weight(1f))
            Text("Tap tags to filter", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
        }
        PlannerStatsSummary(state)
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            val base = flat.filter { it.parentId == null }
            base.forEach { parent ->
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (listOf(parent) + flat.filter { it.parentId == parent.id }).forEach { tag ->
                        FilterChip(selected = tag.id in state.filters, onClick = { vm.toggleFilter(tag.id) },
                            label = { Text(tag.name) }, leadingIcon = { Box(Modifier.size(8.dp).clip(CircleShape).background(tagColor(tag.colorHex))) })
                    }
                }
            }
            if (state.filters.isNotEmpty()) TextButton(onClick = vm::clearFilters, modifier = Modifier.align(Alignment.End)) { Text("✕ Clear filters", color = colors.error) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KpiCard("Avg tagged hours / day", "%.1f h".format(Locale.US, trends.kpis.avgTaggedHours), Modifier.weight(1f))
            KpiCard("Avg study / day", "%.1f h".format(Locale.US, trends.kpis.avgStudyHours), Modifier.weight(1f), tagColor(flat.firstOrNull { it.id == "study" }?.colorHex))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            KpiCard("Avg sleep / day", "%.1f h".format(Locale.US, trends.kpis.avgSleepHours), Modifier.weight(1f), tagColor(flat.firstOrNull { it.id == "sleep" }?.colorHex))
            KpiCard("Top tag", flat.firstOrNull { it.id == trends.kpis.topTagId }?.name ?: "—", Modifier.weight(1f))
        }
        CalendarCard(title = if (state.filters.isEmpty()) "Tagged hours per day" else "Matching hours per day") {
            TrendBarChart(trends)
        }
        CalendarCard(title = "Tag trend · hours per day") { TagDayHeatmap(state, trends) }
        CalendarCard(title = "Hour × day · stripes = multiple tags") { HourDayHeatmap(state, trends) }
        CalendarCard(title = "Tag totals · overlapping tags count separately") { TagTotals(state, trends) }
    }
}

@Composable
private fun PlanRealityView(state: HourlyUiState, vm: HourlyViewModel) {
    val colors = MaterialTheme.colorScheme
    val window = state.window
    val score = PlanRealityCalculator.compute(state.selectedDate, window?.actual.orEmpty(), window?.planned.orEmpty())
    val actualByHour = window?.actual.orEmpty().filter { it.dayDate == state.selectedDate.toString() }.groupBy { it.hour }
    val plannedByHour = window?.planned.orEmpty().filter { it.dayDate == state.selectedDate.toString() }.groupBy { it.hour }
    val plannedRows = state.planRows.associateBy(HourRow::hour)
    val actualRows = state.rows.associateBy(HourRow::hour)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilledTonalIconButton(onClick = vm::prevDay) { Icon(Icons.Default.ArrowBack, "Previous day") }
            FilledTonalIconButton(onClick = vm::nextDay) { Icon(Icons.Default.ArrowForward, "Next day") }
            Text(state.selectedDate.format(DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.getDefault())), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            TextButton(onClick = vm::goToday) { Text("Today") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiCard("Score", score.score?.let { "$it%" } ?: "—", Modifier.weight(1f), score.score?.let(::scoreColor))
            KpiCard("Delivered", "${score.deliveredSlots}", Modifier.weight(1f))
            KpiCard("Missed", "${score.plannedSlots - score.deliveredSlots}", Modifier.weight(1f))
            KpiCard("Unplanned", "${score.extraHours} h", Modifier.weight(1f))
        }
        CalendarCard(title = "Hour by hour · Plan / Reality") {
            (0..23).forEach { hour ->
                val p = plannedByHour[hour].orEmpty().map(PlanHourTagCrossRef::tagId).toSet()
                val a = actualByHour[hour].orEmpty().map(HourTagCrossRef::tagId).toSet()
                val match = p.isNotEmpty() && p.all(a::contains)
                val status = when {
                    hour > java.time.LocalTime.now().hour && state.selectedDate == LocalDate.now() -> "Future"
                    p.isEmpty() && a.isNotEmpty() -> "Extra"
                    p.isEmpty() -> "—"
                    match -> "On plan"
                    p.any(a::contains) -> "Partial"
                    else -> "Missed"
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("%02d".format(hour), Modifier.width(28.dp), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("PLAN", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        CompareTagRow(state.allTags, plannedRows[hour]?.tagIds.orEmpty())
                        Text("${plannedRows[hour]?.note.orEmpty().ifBlank { "No plan" }}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("REALITY", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                        CompareTagRow(state.allTags, actualRows[hour]?.tagIds.orEmpty())
                        Text("${actualRows[hour]?.note.orEmpty().ifBlank { "Not logged" }}", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    Text(status, style = MaterialTheme.typography.labelSmall, color = if (match) colors.primary else colors.onSurfaceVariant, modifier = Modifier.widthIn(max = 54.dp))
                }
                if (hour != 23) HorizontalDivider(color = colors.outlineVariant.copy(alpha = .5f))
            }
        }
    }
}

@Composable
private fun CompareTagRow(tags: List<TagEntity>, ids: List<String>) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val byId = tags.associateBy(TagEntity::id)
        ids.forEach { id -> byId[id]?.let { tag ->
            val color = tagColor(tag.colorHex)
            Surface(color = color.copy(alpha = .15f), shape = RoundedCornerShape(8.dp), border = BorderStroke(1.dp, color.copy(alpha = .35f))) {
                Text(tag.name, Modifier.padding(horizontal = 7.dp, vertical = 3.dp), color = color, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        } }
        if (ids.isEmpty()) Text("—", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    }
}

private fun scoreColor(score: Int): Color = when {
    score >= 85 -> Color(0xFF34D399)
    score >= 65 -> Color(0xFFA3E635)
    score >= 40 -> Color(0xFFFBBF24)
    else -> Color(0xFFF87171)
}

@Composable
private fun PlannerStatsSummary(state: HourlyUiState) {
    val window = state.window ?: return
    val actualByHour = window.actual.groupBy { it.dayDate to it.hour }
    val plannedByHour = window.planned.groupBy { it.dayDate to it.hour }
    val plannedSlots = window.planned.size
    val delivered = window.planned.count { planned ->
        actualByHour[planned.dayDate to planned.hour].orEmpty().any { it.tagId == planned.tagId }
    }
    val studyHours = actualByHour.filterValues { rows -> rows.any { it.tagId == "study" } }.size
    val bestDay = actualByHour.filterValues { rows -> rows.any { it.tagId == "study" } }
        .keys.groupingBy { it.first }.eachCount().maxOfOrNull { it.value } ?: 0
    CalendarCard(title = "Study overview · last ${state.range} days") {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            KpiCard("Study", "$studyHours h", Modifier.weight(1f), MaterialTheme.colorScheme.primary)
            KpiCard("Plan kept", if (plannedSlots == 0) "—" else "${delivered * 100 / plannedSlots}%", Modifier.weight(1f))
            KpiCard("Best day", "$bestDay h", Modifier.weight(1f))
        }
        val subjects = listOf("study_physics" to "Physics", "study_chemistry" to "Chemistry", "study_maths" to "Maths")
        subjects.forEach { (id, label) ->
            val actual = window.actual.filter { it.tagId == id }.map { it.dayDate to it.hour }.distinct().size
            val planned = window.planned.filter { it.tagId == id }.map { it.dayDate to it.hour }.distinct().size
            val max = maxOf(1, actual, planned)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(label, Modifier.width(82.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Box(Modifier.weight(1f).height(7.dp).clip(RoundedCornerShape(5.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                    Box(Modifier.fillMaxWidth((actual.toFloat() / max).coerceIn(0f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                }
                Text("${actual} / ${planned} h", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("Actual / planned hours · tagged study days are counted once", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun MonthCalendarView(state: HourlyUiState, vm: HourlyViewModel) {
    val colors = MaterialTheme.colorScheme
    val window = state.window
    val month = state.calendarMonth.withDayOfMonth(1)
    val days = month.lengthOfMonth()
    val offset = month.dayOfWeek.value % 7
    val scores = remember(month, window) {
        (1..days).associate { date ->
            val day = month.withDayOfMonth(date)
            day to PlanRealityCalculator.compute(day, window?.actual.orEmpty(), window?.planned.orEmpty())
        }
    }
    val scored = remember(scores) { scores.values.mapNotNull { it.score } }
    val bestDay = remember(scores) {
        scores.entries.filter { it.value.score != null }.maxByOrNull { it.value.score!! }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalIconButton(onClick = vm::prevMonth) { Icon(Icons.Default.ArrowBack, "Previous month") }
            FilledTonalIconButton(onClick = vm::nextMonth) { Icon(Icons.Default.ArrowForward, "Next month") }
            Text(month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            TextButton(onClick = vm::goToday) { Text("Today") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat").forEach { day ->
                Text(day, Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        }
        val cells = buildList<LocalDate?> {
            repeat(offset) { add(null) }
            (1..days).forEach { add(month.withDayOfMonth(it)) }
            while (size % 7 != 0) add(null)
        }
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                week.forEach { date ->
                    if (date == null) Spacer(Modifier.weight(1f).height(76.dp))
                    else {
                        val score = scores.getValue(date)
                        val selected = date == state.selectedDate
                        Surface(
                            onClick = { vm.selectDate(date, openDay = true) },
                            modifier = Modifier.weight(1f).height(76.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) colors.primaryContainer else colors.surface,
                            border = BorderStroke(1.dp, if (selected) colors.primary else colors.outlineVariant),
                        ) {
                            Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(date.dayOfMonth.toString(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                score.score?.let { value ->
                                    Text("$value%", Modifier.clip(RoundedCornerShape(7.dp)).background(scoreColor(value)).padding(horizontal = 6.dp, vertical = 1.dp), color = Color(0xFF04121A), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                } ?: if (score.plannedSlots > 0) Text("${score.plannedSlots} slots", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant) else Spacer(Modifier.height(12.dp))
                                Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(3.dp)).background(colors.surfaceVariant)) {
                                    val total = score.plannedSlots.coerceAtLeast(1)
                                    Box(Modifier.fillMaxWidth((score.deliveredSlots.toFloat() / total).coerceIn(0f, 1f)).fillMaxHeight().background(colors.primary))
                                }
                            }
                        }
                    }
                }
            }
        }
        CalendarCard(title = "This month") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                KpiCard("Average score", if (scored.isEmpty()) "—" else "${scored.average().toInt()}%", Modifier.weight(1f))
                KpiCard("Days scored", "${scored.size}", Modifier.weight(1f))
                KpiCard("Best day", bestDay?.let { "${it.key.dayOfMonth} · ${it.value.score}%" } ?: "—", Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun KpiCard(title: String, value: String, modifier: Modifier = Modifier, valueColor: Color? = null) {
    val scheme = MaterialTheme.colorScheme
    Surface(modifier, color = scheme.surface, shape = MaterialTheme.shapes.medium, border = BorderStroke(1.dp, scheme.outlineVariant)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = valueColor ?: scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun CalendarCard(modifier: Modifier = Modifier, title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shape = MaterialTheme.shapes.medium, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title.uppercase(), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Composable
private fun TrendBarChart(trends: TrendsUiModel) {
    val accent = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val max = maxOf(8, trends.perDayCounts.maxOfOrNull { it.matchingHours } ?: 0)
    Row(Modifier.fillMaxWidth().height(160.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.Bottom) {
        trends.perDayCounts.forEach { day ->
            Column(Modifier.width(28.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Bottom) {
                Text(day.matchingHours.toString(), style = MaterialTheme.typography.labelSmall, color = muted)
                Box(Modifier.width(22.dp).height((120f * day.matchingHours / max).coerceAtLeast(if (day.matchingHours > 0) 3f else 0f).dp).clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(accent))
                Text(day.date.dayOfMonth.toString(), style = MaterialTheme.typography.labelSmall, color = if (day.date == LocalDate.now()) accent else muted)
            }
        }
    }
}

@Composable
private fun TagDayHeatmap(state: HourlyUiState, trends: TrendsUiModel) {
    val tags = state.allTags
    val days = trends.perDayCounts
    val max = maxOf(1, trends.perDayCounts.maxOfOrNull { it.counts.values.maxOrNull() ?: 0 } ?: 0)
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Spacer(Modifier.width(108.dp))
                days.forEach { day -> Text(day.date.dayOfMonth.toString(), Modifier.width(17.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            tags.forEach { tag ->
                val values = trends.tagDayMatrix[tag.id].orEmpty()
                if (values.any { it > 0 } || state.filters.isEmpty() && tag.parentId == null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(tag.name, Modifier.width(105.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        values.forEach { count ->
                            val fraction = if (count == 0) 0f else .2f + .8f * count / max
                            Box(Modifier.size(17.dp, 18.dp).clip(RoundedCornerShape(3.dp)).background(if (count == 0) MaterialTheme.colorScheme.surfaceVariant else tagColor(tag.colorHex).copy(alpha = fraction)))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HourDayHeatmap(state: HourlyUiState, trends: TrendsUiModel) {
    val tags = state.allTags.associateBy(TagEntity::id)
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            (0..23).forEach { hour ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("%02d".format(hour), Modifier.width(34.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    trends.hourDayMatrix.forEachIndexed { dayIndex, hours ->
                        val cell = hours[hour]
                        val colors = cell.tags.mapNotNull { tags[it]?.let { entity -> tagColor(entity.colorHex) } }
                        val matches = state.filters.isEmpty() || cell.tags.any(state.filters::contains)
                        StripedCell(colors, dim = state.filters.isNotEmpty() && !matches)
                    }
                }
            }
            Row(Modifier.padding(start = 36.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                trends.perDayCounts.forEach { day -> Text(day.date.dayOfMonth.toString(), Modifier.width(14.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
private fun StripedCell(colors: List<Color>, dim: Boolean) {
    val empty = MaterialTheme.colorScheme.surfaceVariant
    Canvas(Modifier.size(14.dp, 14.dp).clip(RoundedCornerShape(3.dp))) {
        if (colors.isEmpty()) drawRect(empty.copy(alpha = if (dim) .2f else 1f))
        else {
            val stripeWidth = size.width / colors.size
            colors.forEachIndexed { i, color -> drawRect(color.copy(alpha = if (dim) .15f else 1f), topLeft = androidx.compose.ui.geometry.Offset(i * stripeWidth, 0f), size = androidx.compose.ui.geometry.Size(stripeWidth + 0.5f, size.height)) }
        }
    }
}

@Composable
private fun TagTotals(state: HourlyUiState, trends: TrendsUiModel) {
    val total = trends.tagTotals.values.sum()
    val max = maxOf(1, trends.tagTotals.values.maxOrNull() ?: 0)
    val tags = state.allTags.filter { (trends.tagTotals[it.id] ?: 0) > 0 }.sortedWith(compareByDescending<TagEntity> { trends.tagTotals[it.id] }.thenBy(TagEntity::sortOrder))
    if (tags.isEmpty()) Text("No tagged hours in this range.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
    tags.forEach { tag ->
        val amount = trends.tagTotals[tag.id] ?: 0
        val dim = state.filters.isNotEmpty() && tag.id !in state.filters && tag.parentId !in state.filters
        Column(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(tag.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (dim) .35f else 1f))
                Text("${amount}h  ·  ${trends.tagPercentages[tag.id] ?: 0}%", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LinearProgressIndicator(progress = { amount / max.toFloat() }, modifier = Modifier.fillMaxWidth().height(7.dp), color = tagColor(tag.colorHex).copy(alpha = if (dim) .28f else 1f), trackColor = MaterialTheme.colorScheme.surfaceVariant)
        }
    }
}

internal fun tagColor(hex: String?): Color = runCatching { Color(android.graphics.Color.parseColor(hex ?: "#5eead4")) }.getOrDefault(Color(0xFF5EEAD4))
