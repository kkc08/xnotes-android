package com.zenith.study

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

internal const val ZENITH_STATE_KEY = "zenith-local-v1"

@Entity(tableName = "zenith_state")
data class ZenithStateEntity(
    @PrimaryKey val key: String = ZENITH_STATE_KEY,
    val json: String,
    val updatedAt: Long = System.currentTimeMillis(),
)

@Dao
interface ZenithStateDao {
    @Query("SELECT * FROM zenith_state WHERE `key`=:key") suspend fun get(key: String): ZenithStateEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun put(value: ZenithStateEntity)
}

internal data class ZenithTrackDefinition(
    val key: String,
    val label: String,
    val mode: String,
    val points: Int,
    val color: String,
)

internal data class ZenithTrackProgress(
    val value: Int = 0,
    val done: Int = 0,
    val total: Int = 0,
)

internal data class ZenithTopic(
    val id: String = UUID.randomUUID().toString(),
    val subject: String,
    val name: String,
    val tracks: Map<String, ZenithTrackProgress> = emptyMap(),
    val emergency: Boolean = false,
    val notes: String = "",
    val revisionStage: Int = 0,
    val lastReviewedAt: String? = null,
    val nextReviewAt: String? = null,
)

internal data class ZenithPlanChapter(
    val topicId: String,
    val durationDays: Int,
)

internal data class ZenithStudyPlan(
    val id: String,
    val name: String,
    val startDate: String,
    val chapters: List<ZenithPlanChapter>,
)

internal data class ZenithData(
    val topics: List<ZenithTopic>,
    val attendance: Set<String>,
    val tracks: List<ZenithTrackDefinition>,
    val plans: List<ZenithStudyPlan> = emptyList(),
    val intervalsDays: List<Int> = listOf(1, 3, 7, 15, 30),
    val dailyClasses: Int = 5,
    val revisionEnabled: Boolean = true,
    val classesByDate: Map<String, Int> = emptyMap(),
    val questionsByDate: Map<String, Int> = emptyMap(),
)

private const val STARTER_TOPICS_JSON = """{"Physics":["Units and Measurements","Kinematics","Laws of Motion","Work, Energy and Power","System of Particles and Rotational Motion","Gravitation","Mechanical Properties of Solids","Mechanical Properties of Fluids","Thermal Properties of Matter","Thermodynamics","Kinetic Theory of Gases","Oscillations","Waves","Electrostatics","Current Electricity","Moving Charges and Magnetism","Magnetism and Matter","Electromagnetic Induction","Alternating Current","Electromagnetic Waves","Ray Optics and Optical Instruments","Wave Optics","Dual Nature of Radiation and Matter","Atoms","Nuclei","Semiconductor Electronics"],"Chemistry":["Some Basic Concepts of Chemistry","Structure of Atom","Classification of Elements and Periodicity","Chemical Bonding and Molecular Structure","States of Matter","Chemical Thermodynamics","Equilibrium","Redox Reactions","Hydrogen","The s-Block Elements","The p-Block Elements (Groups 13 & 14)","Organic Chemistry — Basic Principles","Hydrocarbons","Solid State","Solutions","Electrochemistry","Chemical Kinetics","Surface Chemistry","General Principles of Isolation of Elements","The p-Block Elements (Groups 15-18)","The d and f Block Elements","Coordination Compounds","Haloalkanes and Haloarenes","Alcohols, Phenols and Ethers","Aldehydes, Ketones and Carboxylic Acids","Amines","Biomolecules","Polymers","Chemistry in Everyday Life"],"Maths":["Sets, Relations and Functions","Complex Numbers and Quadratic Equations","Sequences and Series","Permutations and Combinations","Binomial Theorem","Matrices and Determinants","Straight Lines","Circles","Conic Sections","Limits, Continuity and Differentiability","Differentiation","Application of Derivatives","Integrals","Application of Integrals","Differential Equations","Vector Algebra","Three Dimensional Geometry","Probability","Statistics","Trigonometric Functions","Inverse Trigonometric Functions"]}"""

internal fun defaultZenithData(): ZenithData {
    val definitions = listOf(
        ZenithTrackDefinition("Classes", "Classes", "sessions", 1, "#7BA5F0"),
        ZenithTrackDefinition("OneShot", "OneShot", "progress", 2, "#6ECB94"),
        ZenithTrackDefinition("WB", "WB", "progress", 4, "#E0B558"),
        ZenithTrackDefinition("Keam", "KEAM", "progress", 6, "#E387B0"),
        ZenithTrackDefinition("JEE", "JEE", "progress", 6, "#A98FE8"),
    )
    val subjects = JSONObject(STARTER_TOPICS_JSON)
    val topics = mutableListOf<ZenithTopic>()
    var index = 0
    for (subject in listOf("Physics", "Chemistry", "Maths")) {
        val names = subjects.optJSONArray(subject) ?: JSONArray()
        for (i in 0 until names.length()) {
            val trackProgress = definitions.associate { it.key to ZenithTrackProgress() }
            topics += ZenithTopic(id = "starter-${++index}", subject = subject, name = names.getString(i), tracks = trackProgress)
        }
    }
    return ZenithData(topics = topics, attendance = emptySet(), tracks = definitions)
}

internal fun encodeZenithData(value: ZenithData): String {
    val tracks = JSONArray().apply { value.tracks.forEach { put(JSONObject().put("key", it.key).put("label", it.label).put("mode", it.mode).put("points", it.points).put("color", it.color)) } }
    val topics = JSONArray().apply {
        value.topics.forEach { topic ->
            val progress = JSONObject().apply { topic.tracks.forEach { (key, item) -> put(key, JSONObject().put("value", item.value).put("done", item.done).put("total", item.total)) } }
            put(JSONObject().put("id", topic.id).put("subject", topic.subject).put("name", topic.name).put("tracks", progress)
                .put("emergency", topic.emergency).put("notes", topic.notes).put("revisionStage", topic.revisionStage)
                .put("lastReviewedAt", topic.lastReviewedAt).put("nextReviewAt", topic.nextReviewAt))
        }
    }
    fun dailyCounts(source: Map<String, Int>) = JSONObject().apply {
        source.filterKeys(::validZenithDate).toSortedMap().entries.toList().takeLast(4000)
            .forEach { (date, count) -> put(date, count.coerceIn(0, 100_000)) }
    }
    val classesByDate = dailyCounts(value.classesByDate)
    val questionsByDate = dailyCounts(value.questionsByDate)
    val plans = JSONArray().apply {
        value.plans.take(200).forEach { plan ->
            put(JSONObject().put("id", plan.id).put("name", plan.name).put("startDate", plan.startDate)
                .put("chapters", JSONArray().apply {
                    plan.chapters.take(100).forEach { chapter ->
                        put(JSONObject().put("topicId", chapter.topicId).put("durationDays", chapter.durationDays))
                    }
                }))
        }
    }
    return JSONObject().put("version", 1).put("topics", topics).put("attendance", JSONArray(value.attendance.filter(::validZenithDate).sortedDescending().take(4000)))
        .put("classesByDate", classesByDate).put("questionsByDate", questionsByDate).put("plans", plans).put("tracks", tracks).put("intervalsDays", JSONArray(value.intervalsDays))
        .put("dailyClasses", value.dailyClasses).put("revisionEnabled", value.revisionEnabled).toString()
}

internal fun decodeZenithData(json: String): ZenithData {
    require(json.length <= 4 * 1024 * 1024) { "Zenith data is too large to load safely." }
    val root = JSONObject(json)
    require(root.optInt("version") == 1) { "Unsupported Zenith data version." }
    val defaults = defaultZenithData()
    val trackArray = root.optJSONArray("tracks") ?: JSONArray()
    val definitions = (0 until minOf(trackArray.length(), 20)).mapNotNull { i ->
        val obj = trackArray.optJSONObject(i) ?: return@mapNotNull null
        val key = obj.optString("key").takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,40}")) } ?: return@mapNotNull null
        val mode = obj.optString("mode").takeIf { it == "sessions" || it == "progress" } ?: "progress"
        ZenithTrackDefinition(key, obj.optString("label").take(48).ifBlank { key }, mode, obj.optInt("points").coerceIn(0, 100), obj.optString("color").takeIf { it.matches(Regex("#[0-9A-Fa-f]{6}")) } ?: "#8AD1A6")
    }.distinctBy { it.key }.ifEmpty { defaults.tracks }
    val topicArray = root.optJSONArray("topics") ?: throw IllegalArgumentException("Zenith topic list is missing.")
    require(topicArray.length() <= 500) { "Too many Zenith topics." }
    val topics = (0 until topicArray.length()).mapNotNull { i ->
        val obj = topicArray.optJSONObject(i) ?: return@mapNotNull null
        val id = obj.optString("id").takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) } ?: return@mapNotNull null
        val subject = obj.optString("subject").trim().take(48).ifBlank { "Other" }
        val name = obj.optString("name").trim().take(120).ifBlank { return@mapNotNull null }
        val rawProgress = obj.optJSONObject("tracks") ?: JSONObject()
        val progress = definitions.associate { definition ->
            val part = rawProgress.optJSONObject(definition.key) ?: JSONObject()
            val value = part.optInt("value").coerceIn(0, 100).let { (it / 20) * 20 }
            val total = part.optInt("total").coerceIn(0, 10000)
            val done = part.optInt("done").coerceIn(0, total)
            definition.key to ZenithTrackProgress(value, done, total)
        }
        val last = obj.optString("lastReviewedAt").takeIf { it != "null" && validZenithDate(it) }
        val next = obj.optString("nextReviewAt").takeIf { it != "null" && validZenithDate(it) }
        ZenithTopic(id, subject, name, progress, obj.optBoolean("emergency"), obj.optString("notes").take(4000), obj.optInt("revisionStage").coerceIn(0, 30), last, next)
    }.distinctBy { it.id }
    val attendanceArray = root.optJSONArray("attendance") ?: JSONArray()
    val attendance = (0 until minOf(attendanceArray.length(), 10000)).mapNotNull { attendanceArray.optString(it).takeIf(::validZenithDate) }.distinct().sortedDescending().take(4000).toSet()
    fun decodeCounts(key: String): Map<String, Int> {
        val raw = root.optJSONObject(key) ?: JSONObject()
        val keys = raw.keys()
        val parsed = mutableMapOf<String, Int>()
        while (keys.hasNext()) {
            val date = keys.next()
            if (validZenithDate(date)) parsed[date] = raw.optInt(date).coerceIn(0, 100_000)
        }
        return parsed.toSortedMap().entries.toList().takeLast(4000).associate { it.toPair() }
    }
    val classCounts = decodeCounts("classesByDate").mapValues { (_, count) -> count.coerceAtMost(100) }
    val questionCounts = decodeCounts("questionsByDate")
    val intervals = root.optJSONArray("intervalsDays")?.let { a -> (0 until minOf(a.length(), 12)).map { a.optInt(it).coerceIn(1, 365) }.distinct().sorted() }.orEmpty().ifEmpty { listOf(1, 3, 7, 15, 30) }
    val planArray = root.optJSONArray("plans") ?: JSONArray()
    val plans = (0 until minOf(planArray.length(), 200)).mapNotNull planLoop@ { i ->
        val obj = planArray.optJSONObject(i) ?: return@planLoop null
        val id = obj.optString("id").takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) } ?: return@planLoop null
        val name = obj.optString("name").trim().take(80).ifBlank { return@planLoop null }
        val startDate = obj.optString("startDate").takeIf(::validZenithDate) ?: return@planLoop null
        val rawChapters = obj.optJSONArray("chapters") ?: return@planLoop null
        if (rawChapters.length() !in 1..100) return@planLoop null
        val chapters = (0 until rawChapters.length()).mapNotNull chapterLoop@ { chapterIndex ->
            val chapter = rawChapters.optJSONObject(chapterIndex) ?: return@chapterLoop null
            val topicId = chapter.optString("topicId").takeIf { it.matches(Regex("[A-Za-z0-9_-]{1,64}")) } ?: return@chapterLoop null
            val duration = chapter.optInt("durationDays")
            if (duration !in 1..365) return@chapterLoop null
            ZenithPlanChapter(topicId, duration)
        }
        val totalDays = chapters.sumOf { it.durationDays }.toLong()
        if (chapters.size != rawChapters.length() || runCatching { LocalDate.parse(startDate).plusDays(totalDays) }.isFailure) return@planLoop null
        ZenithStudyPlan(id, name, startDate, chapters)
    }.distinctBy { it.id }
    return ZenithData(topics, attendance, definitions, plans, intervals, root.optInt("dailyClasses", 5).coerceIn(1, 20), root.optBoolean("revisionEnabled", true), classCounts, questionCounts)
}

internal fun validZenithDate(value: String): Boolean = try {
    Regex("^[0-9]{4}-[0-9]{2}-[0-9]{2}$").matches(value) && LocalDate.parse(value).toString() == value
} catch (_: Exception) { false }
