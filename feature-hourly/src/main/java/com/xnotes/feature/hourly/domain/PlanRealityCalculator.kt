package com.xnotes.feature.hourly.domain

import com.xnotes.feature.hourly.data.HourTagCrossRef
import com.xnotes.feature.hourly.data.PlanHourTagCrossRef
import java.time.LocalDate
import kotlin.math.roundToInt

data class DayScore(val score: Int?, val plannedSlots: Int, val deliveredSlots: Int, val extraHours: Int)

object PlanRealityCalculator {
    fun compute(date: LocalDate, actual: List<HourTagCrossRef>, planned: List<PlanHourTagCrossRef>): DayScore {
        val key = date.toString()
        val actualByHour = actual.asSequence().filter { it.dayDate == key }.groupBy { it.hour }
        val plannedByHour = planned.asSequence().filter { it.dayDate == key }.groupBy { it.hour }
        var plannedSlots = 0
        var deliveredSlots = 0
        var extraHours = 0
        (0..23).forEach { hour ->
            val actualTags = actualByHour[hour].orEmpty().map(HourTagCrossRef::tagId).toSet()
            val plannedTags = plannedByHour[hour].orEmpty().map(PlanHourTagCrossRef::tagId).toSet()
            plannedSlots += plannedTags.size
            deliveredSlots += plannedTags.count(actualTags::contains)
            if (plannedTags.isEmpty() && actualTags.isNotEmpty()) extraHours++
        }
        val score = if (plannedSlots == 0) null else (deliveredSlots * 100f / plannedSlots).roundToInt()
        return DayScore(score, plannedSlots, deliveredSlots, extraHours)
    }
}
