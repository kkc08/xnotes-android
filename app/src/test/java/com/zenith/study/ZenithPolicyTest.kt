package com.zenith.study

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate

class ZenithPolicyTest {
    private val tracks = listOf(
        ZenithTrackDefinition("classes", "Classes", "sessions", 1, "#000000"),
        ZenithTrackDefinition("practice", "Practice", "progress", 2, "#ffffff"),
    )

    @Test fun progressAndStatusRespectEveryTrack() {
        val base = ZenithTopic(subject = "Physics", name = "Motion")
        assertEquals("not-started", zenithTopicStatus(base, tracks))
        val inProgress = base.copy(tracks = mapOf("classes" to ZenithTrackProgress(done = 1, total = 4), "practice" to ZenithTrackProgress(value = 60)))
        assertEquals("in-progress", zenithTopicStatus(inProgress, tracks))
        assertEquals(42, zenithTopicPercent(inProgress, tracks))
        val complete = setZenithTopicStatus(base, "done", tracks)
        assertEquals("done", zenithTopicStatus(complete, tracks))
        assertEquals(100, zenithTopicPercent(complete, tracks))
    }

    @Test fun pointsAndLevelsAreDeterministic() {
        val topic = ZenithTopic(subject = "Maths", name = "Algebra", tracks = mapOf(
            "classes" to ZenithTrackProgress(done = 3, total = 5),
            "practice" to ZenithTrackProgress(value = 60),
        ))
        assertEquals(9, zenithPoints(topic, tracks))
        assertEquals("Dormant", zenithLevel(49))
        assertEquals("Stirring", zenithLevel(50))
        assertEquals("Zenith", zenithLevel(3200))
    }

    @Test fun manualRevisionEnrollmentSchedulesIncompleteChaptersToo() {
        val today = LocalDate.parse("2026-12-01")
        val topic = ZenithTopic(subject = "Physics", name = "Vectors")
        val scheduled = scheduleZenithReview(topic, today, listOf(2, 5, 10), enabled = true)
        assertEquals("2026-12-03", scheduled.nextReviewAt)
        assertEquals(0, scheduled.revisionStage)
        assertFalse(isZenithReviewDue(scheduled, today, tracks))
        assertTrue(isZenithReviewDue(scheduled, LocalDate.parse("2026-12-03"), tracks))
    }

    @Test fun searchMatchesNameSubjectNotesAndCustomFieldLabels() {
        val topic = ZenithTopic(subject = "Physics", name = "Kinematics", notes = "revise graphs", tracks = mapOf("practice" to ZenithTrackProgress(value = 60)))
        assertTrue(zenithTopicMatches(topic, "kin", tracks))
        assertTrue(zenithTopicMatches(topic, "graphs", tracks))
        assertTrue(zenithTopicMatches(topic, "practice", tracks))
        assertFalse(zenithTopicMatches(topic, "organic", tracks))
    }

    @Test fun reviewScheduleAdvancesAndFinishes() {
        val today = LocalDate.parse("2026-12-01")
        val complete = setZenithTopicStatus(ZenithTopic(subject = "Chemistry", name = "Atoms"), "done", tracks)
        val first = firstZenithReview(complete, today, listOf(1, 3, 7), true, tracks)
        assertEquals("2026-12-02", first.nextReviewAt)
        val second = advanceZenithReview(first, LocalDate.parse(first.nextReviewAt!!), listOf(1, 3, 7))
        assertEquals("2026-12-05", second.nextReviewAt)
        val final = advanceZenithReview(advanceZenithReview(second, LocalDate.parse(second.nextReviewAt!!), listOf(1, 3, 7)), LocalDate.parse("2026-12-12"), listOf(1, 3, 7))
        assertNull(final.nextReviewAt)
        assertTrue(isZenithReviewDue(first, LocalDate.parse("2026-12-03"), tracks))
    }

    @Test fun chapterPlanDeadlinesAreChainedAndDurationsValidated() {
        val chapters = listOf(ZenithPlanChapter("topic-a", 7), ZenithPlanChapter("topic-b", 3), ZenithPlanChapter("topic-c", 14))
        assertEquals(listOf(LocalDate.parse("2026-12-08"), LocalDate.parse("2026-12-11"), LocalDate.parse("2026-12-25")), zenithPlanDueDates("2026-12-01", chapters))
        try { zenithPlanDueDates("2026-12-01", listOf(ZenithPlanChapter("topic-a", 0))); throw AssertionError("Accepted zero duration") }
        catch (_: IllegalArgumentException) { }
    }

    @Test fun dateValidationRejectsMalformedOrImpossibleDates() {
        assertTrue(validZenithDate("2026-12-01"))
        assertFalse(validZenithDate("2026-02-30"))
        assertFalse(validZenithDate("today"))
    }

    @Test fun localDataCodecRoundTripsClassCountsAndBoundsBadDates() {
        val initial = defaultZenithData()
        val custom = ZenithTrackDefinition("Mock", "Mock tests", "sessions", 3, "#123456")
        val updated = initial.copy(
            attendance = setOf("2026-12-01", "not-a-date"),
            tracks = initial.tracks + custom,
            classesByDate = mapOf("2026-12-01" to 7, "bad-date" to 9, "2026-12-02" to 500),
            questionsByDate = mapOf("2026-12-01" to 81, "bad-date" to 3),
            plans = listOf(ZenithStudyPlan("plan-a", "Final revision", "2026-12-01", listOf(ZenithPlanChapter("starter-1", 7), ZenithPlanChapter("starter-2", 3)))),
        )
        val restored = decodeZenithData(encodeZenithData(updated))
        assertEquals(76, restored.topics.size)
        assertEquals(setOf("2026-12-01"), restored.attendance)
        assertEquals(mapOf("2026-12-01" to 7, "2026-12-02" to 100), restored.classesByDate)
        assertEquals(mapOf("2026-12-01" to 81), restored.questionsByDate)
        assertEquals("Mock tests", restored.tracks.last().label)
        assertEquals("sessions", restored.tracks.last().mode)
        assertEquals(updated.plans, restored.plans)
    }

    @Test fun backupImportRoundTripsAndRejectsOversizedInput() {
        val original = defaultZenithData().copy(attendance = setOf("2026-12-01"))
        val json = encodeZenithData(original)
        val restored = decodeZenithBackup(json.byteInputStream(Charsets.UTF_8))
        assertEquals(original.topics.size, restored.topics.size)
        assertEquals(original.attendance, restored.attendance)
        val tooLarge = " ".repeat(4 * 1024 * 1024 + 1).byteInputStream(Charsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) { decodeZenithBackup(tooLarge) }
    }

    @Test fun streakAllowsTodayOrYesterdayAndBreaksAtGaps() {
        val today = LocalDate.parse("2026-12-01")
        assertEquals(3, zenithStudyStreak(setOf("2026-11-29", "2026-11-30", "2026-12-01", "bad-date"), today))
        assertEquals(2, zenithStudyStreak(setOf("2026-11-29", "2026-11-30"), today))
        assertEquals(0, zenithStudyStreak(setOf("2026-11-20"), today))
    }
}
