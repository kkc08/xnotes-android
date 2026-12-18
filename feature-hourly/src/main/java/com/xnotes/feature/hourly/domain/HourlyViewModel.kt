package com.xnotes.feature.hourly.domain

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.xnotes.feature.hourly.data.HourRow
import com.xnotes.feature.hourly.data.HourlyRepository
import com.xnotes.feature.hourly.data.HourlyWindow
import com.xnotes.feature.hourly.data.TagEntity
import com.xnotes.feature.hourly.data.TagNode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

private const val NOTE_SAVE_DEBOUNCE_MS = 350L

enum class HourlyTab { DAY, COMPARE, STATS, CALENDAR }
enum class HourlyMode { PLAN, REALITY }

data class DayStripItem(val date: LocalDate, val isToday: Boolean, val isSelected: Boolean, val futureDisabled: Boolean, val logged: Int)
data class HourlyUiState(
    val selectedDate: LocalDate = LocalDate.now(),
    val calendarMonth: LocalDate = LocalDate.now().withDayOfMonth(1),
    val isToday: Boolean = true,
    val rows: List<HourRow> = (0..23).map { HourRow(it) },
    val planRows: List<HourRow> = (0..23).map { HourRow(it) },
    val strip: List<DayStripItem> = emptyList(),
    val pickerOpenForHour: Int? = null,
    val pickerForPlan: Boolean = false,
    val manageTagsOpen: Boolean = false,
    val expandedParents: Set<String> = emptySet(),
    val activeTab: HourlyTab = HourlyTab.DAY,
    val mode: HourlyMode = HourlyMode.REALITY,
    val range: Int = 7,
    val filters: Set<String> = emptySet(),
    val visibleTags: List<TagNode> = emptyList(),
    val allTags: List<TagEntity> = emptyList(),
    val window: HourlyWindow? = null,
    val trends: TrendsUiModel? = null,
    val notice: String? = null,
)

class HourlyViewModel(private val repository: HourlyRepository) : ViewModel() {
    private data class NoteKey(val date: LocalDate, val hour: Int, val planned: Boolean)

    private val selectedDate = MutableStateFlow(LocalDate.now())
    private val activeTab = MutableStateFlow(HourlyTab.DAY)
    private val mode = MutableStateFlow(HourlyMode.REALITY)
    private val range = MutableStateFlow(7)
    private val calendarMonth = MutableStateFlow(LocalDate.now().withDayOfMonth(1))
    private val filters = MutableStateFlow(emptySet<String>())
    private val picker = MutableStateFlow<Pair<Int, Boolean>?>(null)
    private val manage = MutableStateFlow(false)
    private val expanded = MutableStateFlow(emptySet<String>())
    private val notice = MutableStateFlow<String?>(null)
    private val noteDrafts = MutableStateFlow<Map<NoteKey, String>>(emptyMap())
    private val noteSaveJobs = mutableMapOf<NoteKey, Job>()

    @OptIn(ExperimentalCoroutinesApi::class)
    private val dayAndTags = selectedDate.flatMapLatest { date -> repository.observeDaySnapshot(date) }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val window = combine(activeTab, range, calendarMonth, selectedDate) { tab, days, month, date -> Triple(tab, days, month to date) }
        .flatMapLatest { (tab, days, dates) ->
            val month = dates.first
            val date = dates.second
            val bounds = when (tab) {
                HourlyTab.STATS -> LocalDate.now().minusDays((days - 1).toLong()) to LocalDate.now()
                HourlyTab.CALENDAR -> month.withDayOfMonth(1) to month.withDayOfMonth(1).plusMonths(1).minusDays(1)
                HourlyTab.COMPARE -> date to date
                else -> null
            }
            if (bounds == null) flowOf(HourlyWindow(emptyList(), emptyList()))
            else repository.observeWindow(bounds.first, bounds.second)
        }

    val state: StateFlow<HourlyUiState> = combine(dayAndTags, activeTab, range, filters, window) { base, tab, days, selectedFilters, selectedWindow ->
        val day = base.day
        val today = LocalDate.now()
        val strip = (-3..3).map { day.date.plusDays(it.toLong()) }.map { date ->
            DayStripItem(date, date == today, date == day.date, false, base.stripCounts[date] ?: 0)
        }
        val rangeModel = if (tab == HourlyTab.STATS) TrendsCalculator.compute(selectedWindow.actual, base.tags, days, selectedFilters, today) else null
        HourlyUiState(
            selectedDate = day.date,
            calendarMonth = calendarMonth.value,
            isToday = day.date == today,
            rows = day.rows,
            planRows = base.plan.rows,
            strip = strip,
            activeTab = tab,
            range = days,
            filters = selectedFilters,
            visibleTags = base.tree,
            allTags = base.tags,
            window = selectedWindow,
            trends = rangeModel,
        )
    }.flowOn(Dispatchers.Default)
        .combine(mode) { ui, selectedMode -> ui.copy(mode = selectedMode) }
        .combine(picker) { ui, value -> ui.copy(pickerOpenForHour = value?.first, pickerForPlan = value?.second ?: false) }
        .combine(noteDrafts) { ui, drafts ->
            ui.copy(
                rows = ui.rows.map { row -> row.copy(note = drafts[NoteKey(ui.selectedDate, row.hour, false)] ?: row.note) },
                planRows = ui.planRows.map { row -> row.copy(note = drafts[NoteKey(ui.selectedDate, row.hour, true)] ?: row.note) },
            )
        }
        .combine(manage) { ui, manageOpen -> ui.copy(manageTagsOpen = manageOpen) }
        .combine(expanded) { ui, expandedSet -> ui.copy(expandedParents = expandedSet) }
        .combine(notice) { ui, message -> ui.copy(notice = message) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HourlyUiState())

    init { viewModelScope.launch { repository.seedDefaults() } }

    fun selectDate(date: LocalDate, openDay: Boolean = false) {
        selectedDate.value = date
        if (date > LocalDate.now()) mode.value = HourlyMode.PLAN
        else if (openDay) mode.value = HourlyMode.REALITY
        if (openDay) activeTab.value = HourlyTab.DAY
        picker.value = null
    }
    fun prevDay() = selectDate(selectedDate.value.minusDays(1))
    fun nextDay() = selectDate(selectedDate.value.plusDays(1))
    fun goToday() {
        val today = LocalDate.now()
        selectDate(today)
        if (activeTab.value == HourlyTab.CALENDAR) calendarMonth.value = today.withDayOfMonth(1)
    }
    fun prevMonth() { calendarMonth.value = calendarMonth.value.minusMonths(1).withDayOfMonth(1) }
    fun nextMonth() { calendarMonth.value = calendarMonth.value.plusMonths(1).withDayOfMonth(1) }
    fun setTab(tab: HourlyTab) { activeTab.value = tab; picker.value = null }
    fun setMode(value: HourlyMode) { mode.value = value; picker.value = null }
    fun setRange(days: Int) { if (days in setOf(7, 14, 30)) range.value = days }
    fun toggleFilter(id: String) { filters.value = if (id in filters.value) filters.value - id else filters.value + id }
    fun clearFilters() { filters.value = emptySet() }
    fun openPicker(hour: Int) { if (hour in 0..23) picker.value = hour to (mode.value == HourlyMode.PLAN) }
    fun closePicker() { picker.value = null }
    fun openManageTags() { picker.value = null; manage.value = true }
    fun closeManageTags() { manage.value = false }
    fun toggleExpanded(id: String) { expanded.value = if (id in expanded.value) expanded.value - id else expanded.value + id }

    fun saveNote(hour: Int, text: String) {
        if (hour !in 0..23) return
        val planned = mode.value == HourlyMode.PLAN
        val key = NoteKey(selectedDate.value, hour, planned)
        noteDrafts.value = noteDrafts.value + (key to text)
        noteSaveJobs.remove(key)?.cancel()
        scheduleNoteSave(key, text, NOTE_SAVE_DEBOUNCE_MS)
    }

    fun flushPendingNotes() {
        noteDrafts.value.toMap().forEach { (key, text) -> scheduleNoteSave(key, text, 0) }
    }

    private fun scheduleNoteSave(key: NoteKey, text: String, delayMillis: Long) {
        noteSaveJobs.remove(key)?.cancel()
        lateinit var job: Job
        job = viewModelScope.launch {
            try {
                if (delayMillis > 0) delay(delayMillis)
                if (key.planned) repository.savePlanNote(key.date, key.hour, text)
                else repository.saveNote(key.date, key.hour, text)
                if (noteDrafts.value[key] == text) noteDrafts.value = noteDrafts.value - key
                notice.value = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                notice.value = failure.message ?: "Could not save this hour’s note"
            } finally {
                if (noteSaveJobs[key] === job) noteSaveJobs.remove(key)
            }
        }
        noteSaveJobs[key] = job
    }

    fun toggleTag(hour: Int, id: String) = launchMutation {
        if (mode.value == HourlyMode.PLAN) repository.togglePlanTag(selectedDate.value, hour, id)
        else repository.toggleTag(selectedDate.value, hour, id)
    }
    fun clearHour(hour: Int) = launchMutation {
        if (mode.value == HourlyMode.PLAN) repository.clearPlanHour(selectedDate.value, hour)
        else repository.clearHour(selectedDate.value, hour)
    }

    fun useTypicalDay() = launchMutation {
        val available = state.value.allTags.mapTo(mutableSetOf(), TagEntity::id)
        val subjects = listOf("study_physics", "study_chemistry", "study_maths")
        fun row(hour: Int, title: String = "", vararg ids: String) = HourRow(hour, title, ids.filter { it in available })
        val planned = (0..23).map { h ->
            when (h) {
                in 0..6, 23 -> row(h, "", "sleep")
                7 -> row(h, "Breakfast", "eat")
                in 8..11 -> row(h, "Focus block", "study", subjects[(h + selectedDate.value.dayOfYear) % subjects.size])
                12, 20, 22 -> row(h, "Leisure", "leisure")
                13, 21 -> row(h, if (h == 13) "Lunch" else "Dinner", "eat")
                in 14..16 -> row(h, "Study", "study", subjects[(h + selectedDate.value.dayOfYear) % subjects.size])
                17 -> row(h, "Gym", "exer")
                18, 19 -> row(h, "Study", "study", subjects[(h + selectedDate.value.dayOfYear) % subjects.size])
                else -> row(h)
            }
        }
        repository.replacePlan(selectedDate.value, planned)
    }

    fun copyYesterdayPlan() = launchMutation {
        repository.replacePlan(selectedDate.value, repository.getPlan(selectedDate.value.minusDays(1)))
    }

    fun fillRealityFromPlan() = launchMutation { repository.fillActualFromPlan(selectedDate.value) }

    private fun launchMutation(block: suspend () -> Unit) = viewModelScope.launch {
        runCatching { block() }.onFailure { notice.value = it.message ?: "Could not update this hour" }.onSuccess { notice.value = null }
    }
    private fun launchResult(block: suspend () -> Result<*>) = viewModelScope.launch {
        block().onFailure { notice.value = it.message ?: "Could not update tags" }.onSuccess { notice.value = null }
    }
    fun addTag(name: String, color: String) = launchResult { repository.addTag(name, color) }
    fun addSubtag(parentId: String, name: String) = launchResult { repository.addSubtag(parentId, name) }
    fun deleteTag(id: String) = launchResult { repository.deleteTag(id) }
    fun deleteSubtag(parentId: String, id: String) = launchResult { repository.deleteSubtag(parentId, id) }

    class Factory(private val repository: HourlyRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(HourlyViewModel::class.java))
            return HourlyViewModel(repository) as T
        }
    }
}
