package com.xnotes.ui.mock

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure-Kotlin domain models, official JEE Main & JEE Advanced exam patterns, and CBT state types
 * for Nitepad's ExamSIDE-powered mock test engine.
 *
 * Every enum carries an explicit string [id] literal used for JSON persistence so R8 minification
 * can never break saved attempts or test history.
 */

const val EXAMSIDE_ORIGIN = "https://questions.examside.com"

enum class JeeExam(
    val id: String,
    val slug: String,
    val label: String,
    val shortLabel: String,
) {
    MAIN("jee_main", "jee-main", "JEE Main", "Main"),
    ADVANCED("jee_advanced", "jee-advanced", "JEE Advanced", "Adv");

    val chapterIndexUrl: String get() = "$EXAMSIDE_ORIGIN/past-years/jee/$slug"
    val yearWiseIndexUrl: String get() = "$EXAMSIDE_ORIGIN/past-years/year-wise/jee/$slug"

    companion object {
        fun fromId(id: String?): JeeExam = entries.firstOrNull { it.id == id } ?: MAIN
    }
}

enum class JeeSubject(
    val id: String,
    val slug: String,
    val label: String,
    val shortLabel: String,
) {
    PHYSICS("physics", "physics", "Physics", "Phy"),
    CHEMISTRY("chemistry", "chemistry", "Chemistry", "Chem"),
    MATHEMATICS("mathematics", "mathematics", "Mathematics", "Math");

    companion object {
        fun fromId(id: String?): JeeSubject = entries.firstOrNull { it.id == id } ?: PHYSICS

        fun fromHeading(text: String): JeeSubject? {
            val lower = text.lowercase()
            return when {
                "physics" in lower -> PHYSICS
                "chemistry" in lower -> CHEMISTRY
                "math" in lower -> MATHEMATICS
                else -> null
            }
        }
    }
}

enum class SyllabusStatus(val id: String) {
    ACTIVE("active"),
    REDUCED("reduced"),
    OUT_OF_SYLLABUS("out");

    companion object {
        fun fromId(id: String?): SyllabusStatus = entries.firstOrNull { it.id == id } ?: ACTIVE
    }
}

enum class QuestionKind(
    val id: String,
    val label: String,
    val shortLabel: String,
) {
    SINGLE_MCQ("single_mcq", "Single Correct MCQ", "MCQ"),
    MULTI_MCQ("multi_mcq", "One or More Correct", "Multi"),
    NUMERICAL("numerical", "Numerical Value", "NAT"),
    MATCH_LIST("match_list", "Matching List MCQ", "Match");

    val isObjectiveOptions: Boolean get() = this != NUMERICAL

    companion object {
        fun fromId(id: String?): QuestionKind = entries.firstOrNull { it.id == id } ?: SINGLE_MCQ
    }
}

/**
 * Marking rule for a question or section.
 *
 * [wrong] is stored as a signed non-positive integer (`0`, `-1`, or `-2`).
 * When [partial1], [partial2], or [partial3] are positive, official JEE Advanced partial marking
 * applies to [QuestionKind.MULTI_MCQ]:
 * - all correct options chosen (no wrong): [full]
 * - all 4 correct, only 3 chosen: [partial3]
 * - 3 or more correct, only 2 chosen (both correct): [partial2]
 * - 2 or more correct, only 1 chosen (correct): [partial1]
 * - unattempted: `0`
 * - any incorrect option chosen: [wrong]
 */
data class MarkingScheme(
    val full: Int,
    val wrong: Int,
    val partial3: Int = 0,
    val partial2: Int = 0,
    val partial1: Int = 0,
) {
    val hasPartial: Boolean get() = partial1 > 0 || partial2 > 0 || partial3 > 0

    fun wrongDisplay(): String = if (wrong < 0) "−${abs(wrong)}" else "0"

    fun compactSummary(): String =
        if (hasPartial) "+$full (+$partial3/+$partial2/+$partial1) / ${wrongDisplay()}"
        else "+$full / ${wrongDisplay()}"

    companion object {
        val MAIN_STANDARD = MarkingScheme(full = 4, wrong = -1)
        val ADV_SINGLE = MarkingScheme(full = 3, wrong = -1)
        val ADV_MULTI_2026 = MarkingScheme(full = 4, wrong = -1, partial3 = 3, partial2 = 2, partial1 = 1)
        val ADV_MULTI_2025 = MarkingScheme(full = 4, wrong = -2, partial3 = 3, partial2 = 2, partial1 = 1)
        val ADV_NUMERICAL = MarkingScheme(full = 4, wrong = 0)
        val ADV_NUMERICAL_SHORT = MarkingScheme(full = 2, wrong = 0)
        val ADV_MATCH_4 = MarkingScheme(full = 4, wrong = -1)
        val ADV_MATCH_3 = MarkingScheme(full = 3, wrong = -1)
    }
}

data class SectionTemplate(
    val code: String,
    val title: String,
    val kind: QuestionKind,
    val count: Int,
    val maxAttempt: Int = count,
    val marking: MarkingScheme,
) {
    val isOptional: Boolean get() = maxAttempt < count
    val maxMarks: Int get() = maxAttempt * marking.full
}

data class ExamPattern(
    val id: String,
    val exam: JeeExam,
    val title: String,
    val subtitle: String,
    val durationMinutes: Int,
    val sectionsPerSubject: List<SectionTemplate>,
    val note: String = "",
) {
    val questionsPerSubject: Int get() = sectionsPerSubject.sumOf { it.count }
    val maxAttemptPerSubject: Int get() = sectionsPerSubject.sumOf { it.maxAttempt }
    val marksPerSubject: Int get() = sectionsPerSubject.sumOf { it.maxMarks }
    val totalQuestions: Int get() = questionsPerSubject * 3
    val totalMaxAttempt: Int get() = maxAttemptPerSubject * 3
    val totalMarks: Int get() = marksPerSubject * 3
    val hasOptionalSection: Boolean get() = sectionsPerSubject.any { it.isOptional }
}

object ExamPatterns {
    val JEE_MAIN_2026 = ExamPattern(
        id = "jee_main_2026",
        exam = JeeExam.MAIN,
        title = "JEE Main (2025–2026)",
        subtitle = "75 Q · 300 Marks · 3 hrs",
        durationMinutes = 180,
        sectionsPerSubject = listOf(
            SectionTemplate("Sec A", "Single Correct MCQ", QuestionKind.SINGLE_MCQ, count = 20, marking = MarkingScheme.MAIN_STANDARD),
            SectionTemplate("Sec B", "Numerical Value", QuestionKind.NUMERICAL, count = 5, marking = MarkingScheme.MAIN_STANDARD),
        ),
        note = "All 25 questions per subject are mandatory (20 MCQ + 5 Numerical). +4 correct, −1 wrong.",
    )

    val JEE_MAIN_LEGACY = ExamPattern(
        id = "jee_main_legacy",
        exam = JeeExam.MAIN,
        title = "JEE Main (2021–2024)",
        subtitle = "90 Q (attempt 75) · 300 Marks",
        durationMinutes = 180,
        sectionsPerSubject = listOf(
            SectionTemplate("Sec A", "Single Correct MCQ", QuestionKind.SINGLE_MCQ, count = 20, marking = MarkingScheme.MAIN_STANDARD),
            SectionTemplate("Sec B", "Numerical (Any 5 of 10)", QuestionKind.NUMERICAL, count = 10, maxAttempt = 5, marking = MarkingScheme.MAIN_STANDARD),
        ),
        note = "Classic NTA pattern with optional choice: attempt any 5 of 10 numericals per subject.",
    )

    val JEE_ADV_2026_P1 = ExamPattern(
        id = "jee_adv_2026_p1",
        exam = JeeExam.ADVANCED,
        title = "JEE Adv 2026 · Paper 1",
        subtitle = "48 Q · 180 Marks · 3 hrs",
        durationMinutes = 180,
        sectionsPerSubject = listOf(
            SectionTemplate("Sec 1", "Single Correct MCQ", QuestionKind.SINGLE_MCQ, count = 4, marking = MarkingScheme.ADV_SINGLE),
            SectionTemplate("Sec 2", "One or More Correct", QuestionKind.MULTI_MCQ, count = 4, marking = MarkingScheme.ADV_MULTI_2026),
            SectionTemplate("Sec 3", "Numerical / Integer", QuestionKind.NUMERICAL, count = 4, marking = MarkingScheme.ADV_NUMERICAL),
            SectionTemplate("Sec 4", "Matching List MCQ", QuestionKind.MATCH_LIST, count = 4, marking = MarkingScheme.ADV_MATCH_4),
        ),
        note = "IIT Roorkee 2026 Paper 1 style with +4/+3/+2/+1 partial marking and −1 penalty in Section 2.",
    )

    val JEE_ADV_2026_P2 = ExamPattern(
        id = "jee_adv_2026_p2",
        exam = JeeExam.ADVANCED,
        title = "JEE Adv 2026 · Paper 2",
        subtitle = "54 Q · 180 Marks · 3 hrs",
        durationMinutes = 180,
        sectionsPerSubject = listOf(
            SectionTemplate("Sec 1", "Single Correct MCQ", QuestionKind.SINGLE_MCQ, count = 4, marking = MarkingScheme.ADV_SINGLE),
            SectionTemplate("Sec 2", "One or More Correct", QuestionKind.MULTI_MCQ, count = 5, marking = MarkingScheme.ADV_MULTI_2026),
            SectionTemplate("Sec 3", "Numerical Value", QuestionKind.NUMERICAL, count = 5, marking = MarkingScheme.ADV_NUMERICAL),
            SectionTemplate("Sec 4", "Short Numerical", QuestionKind.NUMERICAL, count = 4, marking = MarkingScheme.ADV_NUMERICAL_SHORT),
        ),
        note = "IIT Roorkee 2026 Paper 2 style: 18 Q/subject including 4 no-negative +2 numericals.",
    )

    val JEE_ADV_2025_P1 = ExamPattern(
        id = "jee_adv_2025_p1",
        exam = JeeExam.ADVANCED,
        title = "JEE Adv 2025 · Paper 1",
        subtitle = "51 Q · 180 Marks · 3 hrs",
        durationMinutes = 180,
        sectionsPerSubject = listOf(
            SectionTemplate("Sec 1", "Single Correct MCQ", QuestionKind.SINGLE_MCQ, count = 4, marking = MarkingScheme.ADV_SINGLE),
            SectionTemplate("Sec 2", "One or More Correct", QuestionKind.MULTI_MCQ, count = 3, marking = MarkingScheme.ADV_MULTI_2025),
            SectionTemplate("Sec 3", "Numerical Value", QuestionKind.NUMERICAL, count = 6, marking = MarkingScheme.ADV_NUMERICAL),
            SectionTemplate("Sec 4", "Matching List MCQ", QuestionKind.MATCH_LIST, count = 4, marking = MarkingScheme.ADV_MATCH_3),
        ),
        note = "IIT Kanpur 2025 Paper 1 style with strict −2 negative marking in Section 2.",
    )

    val ALL: List<ExamPattern> = listOf(
        JEE_MAIN_2026,
        JEE_MAIN_LEGACY,
        JEE_ADV_2026_P1,
        JEE_ADV_2026_P2,
        JEE_ADV_2025_P1,
    )

    fun forExam(exam: JeeExam): List<ExamPattern> = ALL.filter { it.exam == exam }

    fun defaultFor(exam: JeeExam): ExamPattern =
        if (exam == JeeExam.MAIN) JEE_MAIN_2026 else JEE_ADV_2026_P1

    fun byId(id: String?): ExamPattern? = ALL.firstOrNull { it.id == id }
}

data class SyllabusChapter(
    val exam: JeeExam,
    val subject: JeeSubject,
    val unit: String,
    val title: String,
    val slug: String,
    val weight2026: Double,
    val count2026: Int,
    val classLevel: Int,
    val status: SyllabusStatus = SyllabusStatus.ACTIVE,
) {
    val key: String get() = "${exam.id}/${subject.id}/$slug"
    val url: String get() = "$EXAMSIDE_ORIGIN/past-years/jee/${exam.slug}/${subject.slug}/$slug"
}

enum class YearFilter(val id: String, val label: String, val minYear: Int) {
    FRESH_2024("2024_plus", "2024–2026", 2024),
    LATEST_2022("2022_plus", "2022–2026", 2022),
    NTA_2019("2019_plus", "2019–2026", 2019),
    ALL("all", "All years", 0);

    companion object {
        fun fromId(id: String?): YearFilter = entries.firstOrNull { it.id == id } ?: LATEST_2022
    }
}

enum class MockSourceMode(val id: String) {
    FULL_SYLLABUS("full"),
    CUSTOM_CHAPTERS("custom"),
    PAST_PAPER("paper"),
}

enum class SamplingMode(val id: String) {
    WEIGHTED("weighted"),
    BALANCED("balanced"),
}

/**
 * Target difficulty level chosen when generating a mock test.
 * `NORMAL` mirrors a realistic JEE distribution (~30% Easy / 50% Medium / 20% Hard for Main;
 * ~20% Easy / 45% Medium / 35% Hard for Advanced).
 */
enum class DifficultyLevel(
    val id: String,
    val label: String,
    val shortLabel: String,
    val badge: String,
    val description: String,
) {
    NORMAL(
        id = "normal",
        label = "Normal (JEE)",
        shortLabel = "Normal",
        badge = "Like JEE",
        description = "Balanced real-exam mix of Easy, Medium & Hard PYQs",
    ),
    EASY(
        id = "easy",
        label = "Easy",
        shortLabel = "Easy",
        badge = "Foundation",
        description = "Direct formula & single-concept questions for speed",
    ),
    MEDIUM(
        id = "medium",
        label = "Medium",
        shortLabel = "Medium",
        badge = "Moderate",
        description = "Standard conceptual & two-step JEE questions",
    ),
    HARD(
        id = "hard",
        label = "Hard",
        shortLabel = "Hard",
        badge = "Challenge",
        description = "Lengthy, multi-concept, statement & tough PYQs",
    );

    companion object {
        fun fromId(id: String?): DifficultyLevel = entries.firstOrNull { it.id == id } ?: NORMAL
    }
}

internal fun difficultyTierLabel(tier: Int): String = when (tier) {
    1 -> "Easy"
    3 -> "Hard"
    else -> "Medium"
}

/** Authentic 5-state NTA JEE Main & IIT JEE Advanced CBT question palette states. */
enum class PaletteState {
    NOT_VISITED,
    NOT_ANSWERED,
    ANSWERED,
    MARKED,
    ANSWERED_AND_MARKED,
}

enum class GradeOutcome {
    CORRECT,
    PARTIAL,
    WRONG,
    UNATTEMPTED,
    PENDING_KEY,
}

enum class ManualOverride(val id: String) {
    NONE("none"),
    CORRECT("correct"),
    WRONG("wrong"),
    SKIP("skip");

    companion object {
        fun fromId(id: String?): ManualOverride = entries.firstOrNull { it.id == id } ?: NONE
    }
}

sealed class AnswerKey {
    data class Options(val correct: Set<String>) : AnswerKey() {
        override fun display(): String = correct.sorted().joinToString(", ")
    }

    data class Numerical(val min: Double, val max: Double) : AnswerKey() {
        override fun display(): String =
            if (abs(max - min) < 1e-9) formatNumber(min)
            else "${formatNumber(min)} to ${formatNumber(max)}"
    }

    abstract fun display(): String
}

internal fun formatNumber(value: Double): String {
    val rounded = value.roundToInt().toDouble()
    if (abs(value - rounded) < 1e-9 && abs(value) < 1e9) return rounded.toInt().toString()
    val s = "%.4f".format(java.util.Locale.US, value)
    return s.trimEnd('0').trimEnd('.')
}

data class UserResponse(
    val selectedOptions: Set<String> = emptySet(),
    val numericalText: String = "",
) {
    val isBlank: Boolean get() = selectedOptions.isEmpty() && numericalText.trim().isEmpty()

    fun display(kind: QuestionKind): String = when (kind) {
        QuestionKind.NUMERICAL -> numericalText.trim().ifEmpty { "—" }
        else -> selectedOptions.sorted().joinToString(", ").ifEmpty { "—" }
    }
}

data class PastPaperRef(
    val exam: JeeExam,
    val title: String,
    val slug: String,
    val year: Int,
    val dateLabel: String = "",
) {
    val url: String get() = "$EXAMSIDE_ORIGIN/past-years/year-wise/jee/${exam.slug}/$slug"
}

data class IndexedPyq(
    val id: String,
    val url: String,
    val kind: QuestionKind,
    val subject: JeeSubject,
    val chapterSlug: String,
    val chapterTitle: String,
    val examLabel: String,
    val year: Int,
    /** Estimated difficulty tier: 1 = Easy, 2 = Medium, 3 = Hard. */
    val difficultyTier: Int = 2,
)

data class MockQuestion(
    val number: Int,
    val subject: JeeSubject,
    val sectionIndex: Int,
    val sectionCode: String,
    val sectionTitle: String,
    val kind: QuestionKind,
    val maxAttemptInSection: Int,
    val marking: MarkingScheme,
    val id: String,
    val url: String,
    val chapterSlug: String,
    val chapterTitle: String,
    val examLabel: String,
    val year: Int,
    val answerKey: AnswerKey? = null,
    val visited: Boolean = false,
    val markedForReview: Boolean = false,
    val response: UserResponse = UserResponse(),
    val spentSeconds: Int = 0,
    val manualOverride: ManualOverride = ManualOverride.NONE,
    val keyAutoDetected: Boolean = false,
    /** Estimated difficulty tier: 1 = Easy, 2 = Medium, 3 = Hard. */
    val difficultyTier: Int = 2,
) {
    val isAnswered: Boolean get() = !response.isBlank

    val sectionKey: String get() = "${subject.id}:$sectionIndex"

    val paletteState: PaletteState
        get() = when {
            !visited && !isAnswered && !markedForReview -> PaletteState.NOT_VISITED
            isAnswered && markedForReview -> PaletteState.ANSWERED_AND_MARKED
            isAnswered -> PaletteState.ANSWERED
            markedForReview -> PaletteState.MARKED
            else -> PaletteState.NOT_ANSWERED
        }
}

enum class AttemptPhase(val id: String) {
    INSTRUCTIONS("instructions"),
    RUNNING("running"),
    PAUSED("paused"),
    SUBMITTED("submitted");

    companion object {
        fun fromId(id: String?): AttemptPhase = entries.firstOrNull { it.id == id } ?: INSTRUCTIONS
    }
}

data class MockConfig(
    val exam: JeeExam = JeeExam.MAIN,
    val pattern: ExamPattern = ExamPatterns.JEE_MAIN_2026,
    val mode: MockSourceMode = MockSourceMode.FULL_SYLLABUS,
    val selectedChapterKeys: Set<String> = emptySet(),
    val includeOutOfSyllabus: Boolean = false,
    val yearFilter: YearFilter = YearFilter.LATEST_2022,
    val samplingMode: SamplingMode = SamplingMode.WEIGHTED,
    val difficulty: DifficultyLevel = DifficultyLevel.NORMAL,
    val skipSeen: Boolean = true,
    val hideMetaDuringTest: Boolean = true,
    val useCustomCounts: Boolean = false,
    val customSinglePerSubject: Int = 20,
    val customMultiPerSubject: Int = 4,
    val customNumericalPerSubject: Int = 5,
    val customMatchPerSubject: Int = 0,
    val customDurationMinutes: Int = 180,
    val selectedPaper: PastPaperRef? = null,
    val customTitle: String = "",
)

data class MockAttempt(
    val attemptId: String,
    val title: String,
    val exam: JeeExam,
    val patternId: String,
    val patternTitle: String,
    val createdAtMs: Long,
    val submittedAtMs: Long?,
    val durationSeconds: Int,
    val remainingSeconds: Int,
    val hideMetaDuringTest: Boolean,
    val phase: AttemptPhase,
    val currentIndex: Int,
    val questions: List<MockQuestion>,
    val warnings: List<String> = emptyList(),
    val difficulty: DifficultyLevel = DifficultyLevel.NORMAL,
    val integrity: IntegrityReport = IntegrityReport.EMPTY,
) {
    val subjects: List<JeeSubject>
        get() = JeeSubject.entries.filter { subj -> questions.any { it.subject == subj } }

    fun countByState(): Map<PaletteState, Int> {
        val map = LinkedHashMap<PaletteState, Int>(5)
        for (s in PaletteState.entries) map[s] = 0
        for (q in questions) {
            val st = q.paletteState
            map[st] = (map[st] ?: 0) + 1
        }
        return map
    }

    fun answeredCountInSection(sectionKey: String): Int =
        questions.count { it.sectionKey == sectionKey && it.isAnswered }
}

data class QuestionScore(
    val index: Int,
    val question: MockQuestion,
    val outcome: GradeOutcome,
    val marks: Int,
    val maxMarks: Int,
)

data class BucketStats(
    val key: String,
    val label: String,
    val total: Int,
    val maxAttempt: Int,
    val attempted: Int,
    val correct: Int,
    val partial: Int,
    val wrong: Int,
    val unattempted: Int,
    val pendingKey: Int,
    val marks: Int,
    val maxMarks: Int,
    val spentSeconds: Int,
) {
    val gradedAttempted: Int get() = correct + partial + wrong
    val accuracyPct: Double?
        get() = if (gradedAttempted == 0) null else (correct + partial * 0.5) * 100.0 / gradedAttempted
}

data class AttemptReport(
    val totalMarks: Int,
    val maxMarks: Int,
    val totalQuestions: Int,
    val totalMaxAttempt: Int,
    val attempted: Int,
    val correct: Int,
    val partial: Int,
    val wrong: Int,
    val unattempted: Int,
    val pendingKey: Int,
    val totalSpentSeconds: Int,
    val byQuestion: List<QuestionScore>,
    val bySubject: List<BucketStats>,
    val bySection: List<BucketStats>,
    val byChapter: List<BucketStats>,
) {
    val scorePct: Double
        get() = if (maxMarks <= 0) 0.0 else totalMarks * 100.0 / maxMarks

    val gradedAttempted: Int get() = correct + partial + wrong

    val accuracyPct: Double?
        get() = if (gradedAttempted == 0) null else (correct + partial * 0.5) * 100.0 / gradedAttempted
}

data class BuildProgress(
    val completed: Int,
    val total: Int,
    val label: String,
    val stage: String = "",
    val collectedCount: Int = 0,
)
