package com.zenith.study

import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal fun zenithTopicSearchText(topic: ZenithTopic, definitions: List<ZenithTrackDefinition>): String = buildString {
    append(topic.name).append(' ').append(topic.subject).append(' ').append(topic.notes)
    definitions.forEach { field ->
        append(' ').append(field.label)
        topic.tracks[field.key]?.let { append(' ').append(it.value).append(' ').append(it.done).append(' ').append(it.total) }
    }
    if (topic.emergency) append(" emergency urgent")
}

internal fun zenithTopicMatches(topic: ZenithTopic, query: String, definitions: List<ZenithTrackDefinition>): Boolean {
    val needle = query.trim().lowercase()
    if (needle.isBlank()) return true
    return zenithTopicSearchText(topic, definitions).contains(needle, ignoreCase = true)
}

internal fun zenithTrackPercent(track: ZenithTrackProgress, mode: String): Int = if (mode == "sessions") {
    if (track.total <= 0) 0 else ((track.done.coerceIn(0, track.total) * 100.0) / track.total).toInt().coerceIn(0, 100)
} else track.value.coerceIn(0, 100)

internal fun zenithTopicPercent(topic: ZenithTopic, definitions: List<ZenithTrackDefinition>): Int {
    if (definitions.isEmpty()) return 0
    return definitions.map { definition -> zenithTrackPercent(topic.tracks[definition.key] ?: ZenithTrackProgress(), definition.mode) }.average().toInt()
}

internal fun zenithTopicStatus(topic: ZenithTopic, definitions: List<ZenithTrackDefinition>): String {
    if (definitions.isEmpty()) return "not-started"
    val values = definitions.map { zenithTrackPercent(topic.tracks[it.key] ?: ZenithTrackProgress(), it.mode) }
    return when {
        values.all { it >= 100 } -> "done"
        values.all { it == 0 } -> "not-started"
        else -> "in-progress"
    }
}

internal fun setZenithTopicStatus(topic: ZenithTopic, status: String, definitions: List<ZenithTrackDefinition>): ZenithTopic {
    require(status in setOf("done", "in-progress", "not-started"))
    val updated = topic.copy(tracks = topic.tracks.toMutableMap().apply {
        definitions.forEach { definition ->
            val old = get(definition.key) ?: ZenithTrackProgress()
            put(definition.key, when (status) {
                "done" -> if (definition.mode == "sessions") {
                    val total = maxOf(1, old.total, old.done)
                    old.copy(done = total, total = total)
                } else old.copy(value = 100)
                "not-started" -> if (definition.mode == "sessions") old.copy(done = 0) else old.copy(value = 0)
                else -> if (definition.mode == "sessions") {
                    if (old.total > 0 && (old.done == 0 || old.done >= old.total)) old.copy(done = maxOf(1, old.total / 2)) else old
                } else if (old.value == 0) old.copy(value = 60) else old
            })
        }
    })
    return updated
}

internal fun zenithPoints(topic: ZenithTopic, definitions: List<ZenithTrackDefinition>): Int = definitions.sumOf { definition ->
    val progress = topic.tracks[definition.key] ?: ZenithTrackProgress()
    if (definition.mode == "sessions") progress.done.coerceAtLeast(0) * definition.points.coerceAtLeast(0)
    else (progress.value.coerceIn(0, 100) / 20) * definition.points.coerceAtLeast(0)
}

internal fun zenithLevel(points: Int): String = when {
    points >= 3200 -> "Zenith"
    points >= 2000 -> "Ascendant"
    points >= 1200 -> "Formidable"
    points >= 700 -> "Relentless"
    points >= 350 -> "Focused"
    points >= 150 -> "Awakening"
    points >= 50 -> "Stirring"
    else -> "Dormant"
}

internal fun firstZenithReview(topic: ZenithTopic, today: LocalDate, intervalsDays: List<Int>, enabled: Boolean, definitions: List<ZenithTrackDefinition>): ZenithTopic {
    if (!enabled || intervalsDays.isEmpty() || zenithTopicStatus(topic, definitions) != "done") return topic
    return topic.copy(revisionStage = 0, lastReviewedAt = today.toString(), nextReviewAt = today.plusDays(intervalsDays.first().coerceIn(1, 365).toLong()).toString())
}

internal fun scheduleZenithReview(topic: ZenithTopic, today: LocalDate, intervalsDays: List<Int>, enabled: Boolean): ZenithTopic {
    if (!enabled || intervalsDays.isEmpty()) return topic
    val interval = intervalsDays.first().coerceIn(1, 365)
    return topic.copy(revisionStage = 0, lastReviewedAt = today.toString(), nextReviewAt = today.plusDays(interval.toLong()).toString())
}

internal fun advanceZenithReview(topic: ZenithTopic, today: LocalDate, intervalsDays: List<Int>): ZenithTopic {
    if (intervalsDays.isEmpty()) return topic
    val stage = topic.revisionStage + 1
    return if (stage >= intervalsDays.size) topic.copy(revisionStage = intervalsDays.size, lastReviewedAt = today.toString(), nextReviewAt = null)
    else topic.copy(revisionStage = stage, lastReviewedAt = today.toString(), nextReviewAt = today.plusDays(intervalsDays[stage].coerceIn(1, 365).toLong()).toString())
}

internal fun isZenithReviewDue(topic: ZenithTopic, today: LocalDate, definitions: List<ZenithTrackDefinition>): Boolean =
    definitions.isNotEmpty() && topic.nextReviewAt?.let { validZenithDate(it) && LocalDate.parse(it) <= today } == true

internal fun zenithStudyStreak(attendance: Set<String>, today: LocalDate): Int {
    // Attendance is validated when it enters the model; ISO date membership avoids reparsing up to
    // 4,000 dates every time the dashboard is recomposed.
    var cursor = when {
        today.toString() in attendance -> today
        today.minusDays(1).toString() in attendance -> today.minusDays(1)
        else -> return 0
    }
    var count = 0
    while (cursor.toString() in attendance) {
        count++
        cursor = cursor.minusDays(1)
    }
    return count
}

internal fun zenithDaysAway(date: String, today: LocalDate): Long? =
    if (!validZenithDate(date)) null else ChronoUnit.DAYS.between(today, LocalDate.parse(date))

/** Returns the cumulative deadline for each chapter in its planned sequence. */
internal fun zenithPlanDueDates(startDate: String, chapters: List<ZenithPlanChapter>): List<LocalDate> {
    require(validZenithDate(startDate)) { "Enter a valid plan start date." }
    require(chapters.isNotEmpty() && chapters.size <= 100) { "A plan needs between one and one hundred chapters." }
    var date = LocalDate.parse(startDate)
    return chapters.map { chapter ->
        require(chapter.topicId.isNotBlank() && chapter.durationDays in 1..365) { "Chapter durations must be from 1 to 365 days." }
        date = date.plusDays(chapter.durationDays.toLong())
        date
    }
}
