package com.xnotes.feature.hourly.domain

import com.xnotes.feature.hourly.data.HourTagCrossRef
import com.xnotes.feature.hourly.data.TagEntity
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

data class HourlyTrendDay(val date: LocalDate, val matchingHours: Int, val counts: Map<String, Int>)
data class HourlyTrendHour(val tags: List<String>, val note: String)
data class HourlyKpis(val avgTaggedHours: Double, val avgStudyHours: Double, val avgSleepHours: Double, val topTagId: String?)
data class TrendsUiModel(
    val kpis: HourlyKpis,
    val perDayCounts: List<HourlyTrendDay>,
    val tagDayMatrix: Map<String, List<Int>>,
    val hourDayMatrix: List<List<HourlyTrendHour>>,
    val tagTotals: Map<String, Int>,
    val tagPercentages: Map<String, Int>,
)

/** Pure calculator for the reference rules: tag hours overlap, while tracked-hour KPIs count distinct hours. */
object TrendsCalculator {
    fun compute(
        entries: List<HourTagCrossRef>,
        tags: List<TagEntity>,
        range: Int,
        filters: Set<String>,
        today: LocalDate = LocalDate.now(),
    ): TrendsUiModel {
        require(range in setOf(7, 14, 30))
        val days = (range - 1 downTo 0).map { today.minusDays(it.toLong()) }
        val tagMap = tags.associateBy(TagEntity::id)
        val tagOrder = tags.mapIndexed { index, tag -> tag.id to index }.toMap()
        val byDateHour = entries.groupBy { it.dayDate to it.hour }.mapValues { (_, rows) ->
            val ids = rows.map(HourTagCrossRef::tagId).toMutableSet()
            rows.mapNotNull { row -> tagMap[row.tagId]?.parentId }.forEach(ids::add)
            HourlyTrendHour(ids.toList(), "")
        }
        val perDay = days.map { date ->
            val hours = (0..23).map { hour -> byDateHour[date.toString() to hour] ?: HourlyTrendHour(emptyList(), "") }
            val matching = hours.filter { hour -> hour.tags.isNotEmpty() && (filters.isEmpty() || hour.tags.any(filters::contains)) }
            val counts = matching.flatMap(HourlyTrendHour::tags).groupingBy { it }.eachCount()
            HourlyTrendDay(date, matching.size, counts)
        }
        val totals = mutableMapOf<String, Int>()
        perDay.forEach { day -> day.counts.forEach { (id, count) -> totals[id] = (totals[id] ?: 0) + count } }
        val total = totals.values.sum()
        val kpis = HourlyKpis(
            avgTaggedHours = perDay.map(HourlyTrendDay::matchingHours).average(),
            avgStudyHours = perDay.map { it.counts["study"] ?: 0 }.average(),
            avgSleepHours = perDay.map { it.counts["sleep"] ?: 0 }.average(),
            topTagId = totals.maxByOrNull { it.value }?.key,
        )
        val matrix = tags.associate { tag -> tag.id to perDay.map { it.counts[tag.id] ?: 0 } }
        val hourMatrix = days.map { date ->
            (0..23).map { hour ->
                val cell = byDateHour[date.toString() to hour] ?: HourlyTrendHour(emptyList(), "")
                // Preserve stable tag ordering for striped heatmap cells.
                cell.copy(tags = cell.tags.sortedBy { id -> tagOrder[id] ?: Int.MAX_VALUE })
            }
        }
        return TrendsUiModel(kpis, perDay, matrix, hourMatrix, totals,
            totals.mapValues { (_, count) -> if (total == 0) 0 else (100 * count / total) })
    }
}
