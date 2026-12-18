package com.xnotes.feature.hourly.domain

import com.xnotes.feature.hourly.data.HourlyTagPolicy
import com.xnotes.feature.hourly.data.TagEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import com.xnotes.feature.hourly.data.HourTagCrossRef
import com.xnotes.feature.hourly.data.PlanHourTagCrossRef

class HourlyPolicyTest {
    private val tags = listOf(
        TagEntity("eat", "Eat", "#f59e0b", true),
        TagEntity("study", "Study", "#34d399", true),
        TagEntity("study_physics", "Physics", "#059669", parentId = "study"),
        TagEntity("study_chemistry", "Chemistry", "#6ee7b7", parentId = "study"),
        TagEntity("sleep", "Sleep", "#6366f1", true),
    )

    @Test fun selectingSubtagAddsParent() {
        assertEquals(setOf("study", "study_physics"), HourlyTagPolicy.toggle(tags, emptySet(), "study_physics"))
    }

    @Test fun deselectingParentClearsAllItsSubtags() {
        assertEquals(emptySet<String>(), HourlyTagPolicy.toggle(tags, setOf("study", "study_physics", "study_chemistry"), "study"))
    }

    @Test fun deselectingSubtagLeavesParentSelected() {
        assertEquals(setOf("study"), HourlyTagPolicy.toggle(tags, setOf("study", "study_physics"), "study_physics"))
    }

    @Test fun matchingRuleCountsAnHourOnceWhenAnyTagMatchesAndEmptyFiltersIncludeTaggedHoursOnly() {
        val today = LocalDate.of(2026, 12, 13)
        val date = today.toString()
        val entries = listOf(
            HourTagCrossRef(date, 8, "study"),
            HourTagCrossRef(date, 8, "study_physics"),
            HourTagCrossRef(date, 9, "eat"),
        )
        val all = TrendsCalculator.compute(entries, tags, 7, emptySet(), today)
        assertEquals(2, all.perDayCounts.last().matchingHours)
        assertEquals(1, all.perDayCounts.last().counts["study"])
        val filtered = TrendsCalculator.compute(entries, tags, 7, setOf("study_physics"), today)
        assertEquals(1, filtered.perDayCounts.last().matchingHours)
        assertTrue(filtered.perDayCounts.last().counts.containsKey("study"))
    }

    @Test fun planRealityScoreCountsTagSlotsAndUnplannedHours() {
        val date = LocalDate.of(2026, 12, 13)
        val key = date.toString()
        val planned = listOf(
            PlanHourTagCrossRef(key, 8, "study"),
            PlanHourTagCrossRef(key, 8, "study_physics"),
            PlanHourTagCrossRef(key, 9, "eat"),
        )
        val actual = listOf(
            HourTagCrossRef(key, 8, "study"),
            HourTagCrossRef(key, 8, "study_physics"),
            HourTagCrossRef(key, 10, "leisure"),
        )
        val score = PlanRealityCalculator.compute(date, actual, planned)
        assertEquals(67, score.score)
        assertEquals(3, score.plannedSlots)
        assertEquals(2, score.deliveredSlots)
        assertEquals(1, score.extraHours)
        assertNull(PlanRealityCalculator.compute(date, emptyList(), emptyList()).score)
    }
}
