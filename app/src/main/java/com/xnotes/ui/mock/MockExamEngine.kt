package com.xnotes.ui.mock

import java.util.Locale
import kotlin.math.ceil
import kotlin.random.Random

/**
 * Pure-Kotlin scoring, section-cap, paper-assembly, and time-formatting engine for JEE Main &
 * JEE Advanced mock tests.
 */
object MockExamEngine {

    private const val NUMERICAL_TOLERANCE = 1e-4

    /**
     * Resolves the active sections per subject for [config], preserving the chosen JEE Main or
     * JEE Advanced marking scheme when the user customizes per-section question counts.
     *
     * Full-syllabus and past-paper modes always follow the official [MockConfig.pattern] sections
     * (e.g. 20 Single Correct MCQ + 5 Numerical per subject = 75 Q for JEE Main 2025–2026) even
     * if [MockConfig.useCustomCounts] was left enabled from an earlier custom-chapter drill.
     */
    fun resolveSections(config: MockConfig): List<SectionTemplate> {
        if (config.mode != MockSourceMode.CUSTOM_CHAPTERS || !config.useCustomCounts) {
            return config.pattern.sectionsPerSubject
        }
        val base = config.pattern
        val isAdv = config.exam == JeeExam.ADVANCED
        val multiMarking = base.sectionsPerSubject
            .firstOrNull { it.kind == QuestionKind.MULTI_MCQ }?.marking
            ?: MarkingScheme.ADV_MULTI_2026
        val matchMarking = base.sectionsPerSubject
            .firstOrNull { it.kind == QuestionKind.MATCH_LIST }?.marking
            ?: MarkingScheme.ADV_MATCH_4

        val built = ArrayList<SectionTemplate>()
        var idx = 1
        fun nextCode(): String = if (isAdv) "Sec ${idx++}" else "Sec ${('A' + (idx++ - 1))}"

        val single = config.customSinglePerSubject.coerceIn(0, 60)
        if (single > 0) {
            built.add(
                SectionTemplate(
                    code = nextCode(),
                    title = "Single Correct MCQ",
                    kind = QuestionKind.SINGLE_MCQ,
                    count = single,
                    marking = if (isAdv) MarkingScheme.ADV_SINGLE else MarkingScheme.MAIN_STANDARD,
                ),
            )
        }
        if (isAdv) {
            val multi = config.customMultiPerSubject.coerceIn(0, 40)
            if (multi > 0) {
                built.add(
                    SectionTemplate(
                        code = nextCode(),
                        title = "One or More Correct",
                        kind = QuestionKind.MULTI_MCQ,
                        count = multi,
                        marking = multiMarking,
                    ),
                )
            }
        }
        val num = config.customNumericalPerSubject.coerceIn(0, 40)
        if (num > 0) {
            built.add(
                SectionTemplate(
                    code = nextCode(),
                    title = "Numerical Value",
                    kind = QuestionKind.NUMERICAL,
                    count = num,
                    marking = if (isAdv) MarkingScheme.ADV_NUMERICAL else MarkingScheme.MAIN_STANDARD,
                ),
            )
        }
        if (isAdv) {
            val match = config.customMatchPerSubject.coerceIn(0, 30)
            if (match > 0) {
                built.add(
                    SectionTemplate(
                        code = nextCode(),
                        title = "Matching List MCQ",
                        kind = QuestionKind.MATCH_LIST,
                        count = match,
                        marking = matchMarking,
                    ),
                )
            }
        }
        return if (built.isEmpty()) base.sectionsPerSubject else built
    }

    /** Recommends an authentic duration proportional to question count (rounded to 5 min). */
    fun recommendedDurationMinutes(exam: JeeExam, totalQuestions: Int): Int {
        if (totalQuestions <= 0) return 30
        val minPerQ = if (exam == JeeExam.MAIN) 2.4 else 3.5
        val raw = ceil(totalQuestions * minPerQ / 5.0).toInt() * 5
        return raw.coerceIn(10, 240)
    }

    /**
     * Resolves the exam timer in minutes for [config]. Full-syllabus and past-paper modes always
     * use the official pattern duration (e.g. 180 min for JEE Main & Advanced).
     */
    fun resolveDurationMinutes(config: MockConfig, totalQuestions: Int): Int = when (config.mode) {
        MockSourceMode.FULL_SYLLABUS, MockSourceMode.PAST_PAPER -> config.pattern.durationMinutes
        MockSourceMode.CUSTOM_CHAPTERS -> if (config.useCustomCounts) {
            config.customDurationMinutes.coerceIn(10, 240)
        } else {
            recommendedDurationMinutes(config.exam, totalQuestions.coerceAtLeast(1))
        }
    }

    /** Returns the target chapters implied by [config] (empty only for [MockSourceMode.PAST_PAPER]). */
    fun resolveTargetChapters(config: MockConfig): List<SyllabusChapter> {
        val catalog = MockSyllabus.chaptersFor(config.exam, config.includeOutOfSyllabus)
        return when (config.mode) {
            MockSourceMode.FULL_SYLLABUS -> catalog
            MockSourceMode.CUSTOM_CHAPTERS -> {
                val all = MockSyllabus.chaptersFor(config.exam, includeOutOfSyllabus = true)
                all.filter { it.key in config.selectedChapterKeys }
            }
            MockSourceMode.PAST_PAPER -> emptyList()
        }
    }

    /**
     * Checks whether saving a non-blank answer to `attempt.questions[index]` stays within the
     * section's optional attempt cap (e.g. "attempt any 5 of 10" in JEE Main 2021–2024 Section B).
     */
    fun canSaveAnswerInSection(attempt: MockAttempt, index: Int): Boolean {
        val q = attempt.questions.getOrNull(index) ?: return false
        if (q.isAnswered) return true
        val sectionQs = attempt.questions.filter { it.sectionKey == q.sectionKey }
        if (q.maxAttemptInSection >= sectionQs.size) return true
        val alreadyAnswered = sectionQs.count { it.isAnswered }
        return alreadyAnswered < q.maxAttemptInSection
    }

    /** Grades a single question, honoring official JEE Advanced partial marking and manual overrides. */
    fun scoreQuestion(index: Int, q: MockQuestion): QuestionScore {
        val m = q.marking
        when (q.manualOverride) {
            ManualOverride.CORRECT -> return QuestionScore(index, q, GradeOutcome.CORRECT, m.full, m.full)
            ManualOverride.WRONG -> return QuestionScore(index, q, GradeOutcome.WRONG, m.wrong, m.full)
            ManualOverride.SKIP -> return QuestionScore(index, q, GradeOutcome.UNATTEMPTED, 0, m.full)
            ManualOverride.NONE -> Unit
        }
        if (q.response.isBlank) {
            return QuestionScore(index, q, GradeOutcome.UNATTEMPTED, 0, m.full)
        }
        val key = q.answerKey ?: return QuestionScore(index, q, GradeOutcome.PENDING_KEY, 0, m.full)
        return when (q.kind) {
            QuestionKind.SINGLE_MCQ, QuestionKind.MATCH_LIST -> {
                val expected = (key as? AnswerKey.Options)?.correct?.takeIf { it.isNotEmpty() }
                    ?: return QuestionScore(index, q, GradeOutcome.PENDING_KEY, 0, m.full)
                val chosen = q.response.selectedOptions.map { it.uppercase(Locale.US) }.toSet()
                val ok = chosen == expected
                QuestionScore(index, q, if (ok) GradeOutcome.CORRECT else GradeOutcome.WRONG, if (ok) m.full else m.wrong, m.full)
            }
            QuestionKind.MULTI_MCQ -> {
                val expected = (key as? AnswerKey.Options)?.correct?.takeIf { it.isNotEmpty() }
                    ?: return QuestionScore(index, q, GradeOutcome.PENDING_KEY, 0, m.full)
                val chosen = q.response.selectedOptions.map { it.uppercase(Locale.US) }.toSet()
                if (chosen.any { it !in expected }) {
                    return QuestionScore(index, q, GradeOutcome.WRONG, m.wrong, m.full)
                }
                if (chosen == expected) {
                    return QuestionScore(index, q, GradeOutcome.CORRECT, m.full, m.full)
                }
                if (!m.hasPartial) {
                    return QuestionScore(index, q, GradeOutcome.WRONG, m.wrong, m.full)
                }
                val partial = when {
                    expected.size == 4 && chosen.size == 3 && m.partial3 > 0 -> m.partial3
                    expected.size >= 3 && chosen.size == 2 && m.partial2 > 0 -> m.partial2
                    expected.size >= 2 && chosen.size == 1 && m.partial1 > 0 -> m.partial1
                    else -> null
                }
                if (partial != null) {
                    QuestionScore(index, q, GradeOutcome.PARTIAL, partial, m.full)
                } else {
                    QuestionScore(index, q, GradeOutcome.WRONG, m.wrong, m.full)
                }
            }
            QuestionKind.NUMERICAL -> {
                val range = key as? AnswerKey.Numerical
                    ?: return QuestionScore(index, q, GradeOutcome.PENDING_KEY, 0, m.full)
                val parsed = parseUserNumber(q.response.numericalText)
                    ?: return QuestionScore(index, q, GradeOutcome.WRONG, m.wrong, m.full)
                val lo = minOf(range.min, range.max) - NUMERICAL_TOLERANCE
                val hi = maxOf(range.min, range.max) + NUMERICAL_TOLERANCE
                val ok = parsed in lo..hi
                QuestionScore(index, q, if (ok) GradeOutcome.CORRECT else GradeOutcome.WRONG, if (ok) m.full else m.wrong, m.full)
            }
        }
    }

    fun parseUserNumber(raw: String): Double? {
        val cleaned = raw.trim().replace(',', '.').replace('−', '-')
        if (cleaned.isEmpty()) return null
        val v = cleaned.toDoubleOrNull() ?: return null
        return if (v.isFinite()) v else null
    }

    /** Produces the full scorecard and subject/section/chapter breakdown for [attempt]. */
    fun evaluate(attempt: MockAttempt): AttemptReport {
        val scores = attempt.questions.mapIndexed { i, q -> scoreQuestion(i, q) }

        val sectionGroups = scores.groupBy { it.question.sectionKey }
        val sectionStats = sectionGroups.entries.map { (secKey, list) ->
            val first = list.first().question
            val cap = first.maxAttemptInSection.coerceIn(0, list.size)
            val maxM = list.take(cap).sumOf { it.maxMarks }
            bucket(secKey, "${first.subject.shortLabel} · ${first.sectionCode}", list, cap, maxM)
        }

        val subjectStats = JeeSubject.entries.mapNotNull { subj ->
            val list = scores.filter { it.question.subject == subj }
            if (list.isEmpty()) null
            else {
                val secForSubj = sectionStats.filter { it.key.startsWith("${subj.id}:") }
                bucket(
                    key = subj.id,
                    label = subj.label,
                    list = list,
                    maxAttempt = secForSubj.sumOf { it.maxAttempt },
                    maxMarks = secForSubj.sumOf { it.maxMarks },
                )
            }
        }

        val chapterStats = scores
            .groupBy { "${it.question.subject.id}/${it.question.chapterSlug.ifEmpty { "general" }}" }
            .entries
            .map { (k, list) ->
                val first = list.first().question
                val label = first.chapterTitle.ifBlank { first.subject.label }
                bucket(k, label, list, list.size, list.sumOf { it.maxMarks })
            }
            .sortedWith(
                compareBy<BucketStats> { it.marks.toDouble() / it.maxMarks.coerceAtLeast(1) }
                    .thenByDescending { it.wrong }
                    .thenBy { it.label },
            )

        val totalMaxMarks = sectionStats.sumOf { it.maxMarks }
        val totalMaxAttempt = sectionStats.sumOf { it.maxAttempt }
        return AttemptReport(
            totalMarks = scores.sumOf { it.marks },
            maxMarks = totalMaxMarks,
            totalQuestions = scores.size,
            totalMaxAttempt = totalMaxAttempt,
            attempted = scores.count { it.outcome != GradeOutcome.UNATTEMPTED },
            correct = scores.count { it.outcome == GradeOutcome.CORRECT },
            partial = scores.count { it.outcome == GradeOutcome.PARTIAL },
            wrong = scores.count { it.outcome == GradeOutcome.WRONG },
            unattempted = scores.count { it.outcome == GradeOutcome.UNATTEMPTED },
            pendingKey = scores.count { it.outcome == GradeOutcome.PENDING_KEY },
            totalSpentSeconds = attempt.questions.sumOf { it.spentSeconds }.coerceAtLeast(
                (attempt.durationSeconds - attempt.remainingSeconds).coerceAtLeast(0),
            ),
            byQuestion = scores,
            bySubject = subjectStats,
            bySection = sectionStats,
            byChapter = chapterStats,
        )
    }

    private fun bucket(
        key: String,
        label: String,
        list: List<QuestionScore>,
        maxAttempt: Int,
        maxMarks: Int,
    ) = BucketStats(
        key = key,
        label = label,
        total = list.size,
        maxAttempt = maxAttempt,
        attempted = list.count { it.outcome != GradeOutcome.UNATTEMPTED },
        correct = list.count { it.outcome == GradeOutcome.CORRECT },
        partial = list.count { it.outcome == GradeOutcome.PARTIAL },
        wrong = list.count { it.outcome == GradeOutcome.WRONG },
        unattempted = list.count { it.outcome == GradeOutcome.UNATTEMPTED },
        pendingKey = list.count { it.outcome == GradeOutcome.PENDING_KEY },
        marks = list.sumOf { it.marks },
        maxMarks = maxMarks,
        spentSeconds = list.sumOf { it.question.spentSeconds },
    )

    /**
     * Assembles a deduplicated mock test matching [config]'s sections and marking scheme from the
     * fetched chapter PYQ [pool] (keyed by [SyllabusChapter.key]).
     *
     * Prioritizes:
     * 1. Exact question kind (`MATCH_LIST` falls back to `SINGLE_MCQ` if scarce).
     * 2. Unseen PYQs when [MockConfig.skipSeen] is enabled (relaxes gracefully if exhausted).
     * 3. Selected [MockConfig.yearFilter] (relaxes to older years with a warning if scarce).
     * 4. Balanced round-robin or 2026-weightage distribution across selected chapters, plus a gentle
     *    recency boost so strong 2023–2026 PYQs surface prominently.
     */
    fun assembleCustomPaper(
        config: MockConfig,
        chapters: List<SyllabusChapter>,
        pool: Map<String, List<IndexedPyq>>,
        seenIds: Set<String>,
        rng: Random = Random.Default,
    ): Pair<List<MockQuestion>, List<String>> {
        val sections = resolveSections(config)
        val chaptersByKey = chapters.associateBy { it.key }
        val activeSubjects = JeeSubject.entries.filter { subj -> chapters.any { it.subject == subj } }
        val usedIds = HashSet<String>()
        val result = ArrayList<MockQuestion>()
        val warnings = ArrayList<String>()
        var relaxedYears = false
        var relaxedDifficulty = false
        var reusedSeen = false
        var qNum = 1

        for (subject in activeSubjects) {
            val subjChapters = chapters.filter { it.subject == subject }
            val subjPool = subjChapters.flatMap { ch ->
                pool[ch.key].orEmpty().map { it to ch }
            }
            if (subjPool.isEmpty()) {
                warnings.add("No PYQs loaded for ${subject.label}.")
                continue
            }

            sections.forEachIndexed { secIdx, sec ->
                val wanted = sec.count
                if (wanted <= 0) return@forEachIndexed

                val picked = ArrayList<Pair<IndexedPyq, SyllabusChapter>>(wanted)

                fun compatibleKinds(strict: Boolean): Set<QuestionKind> = when {
                    sec.kind == QuestionKind.MATCH_LIST && !strict -> setOf(QuestionKind.MATCH_LIST, QuestionKind.SINGLE_MCQ)
                    // JEE Main lists "Match List I with List II" items inside Section A as standard
                    // 4-option single-correct MCQs rather than a separate Match List section.
                    sec.kind == QuestionKind.SINGLE_MCQ && config.exam == JeeExam.MAIN -> setOf(QuestionKind.SINGLE_MCQ, QuestionKind.MATCH_LIST)
                    else -> setOf(sec.kind)
                }

                // Target tier sequence for each difficulty mode:
                // - NORMAL distributes quotas across Easy (1), Medium (2), Hard (3) like real JEE.
                // - EASY / MEDIUM / HARD try exact tier first, then relax to adjacent tiers if scarce.
                val quotaPlan: List<Pair<Set<Int>, Int>> = when (config.difficulty) {
                    DifficultyLevel.NORMAL -> {
                        val easyFrac = if (config.exam == JeeExam.ADVANCED) 0.20 else 0.30
                        val hardFrac = if (config.exam == JeeExam.ADVANCED) 0.35 else 0.20
                        val qEasy = kotlin.math.round(wanted * easyFrac).toInt().coerceIn(0, wanted)
                        val qHard = kotlin.math.round(wanted * hardFrac).toInt().coerceIn(0, wanted - qEasy)
                        val qMed = (wanted - qEasy - qHard).coerceAtLeast(0)
                        listOf(setOf(1) to qEasy, setOf(2) to qMed, setOf(3) to qHard)
                    }
                    DifficultyLevel.EASY -> listOf(setOf(1) to wanted)
                    DifficultyLevel.MEDIUM -> listOf(setOf(2) to wanted)
                    DifficultyLevel.HARD -> listOf(setOf(3) to wanted)
                }

                // 4-tier progressive relaxation: (strictKind, enforceYear, skipSeen)
                val baseTiers = listOf(
                    Triple(true, true, config.skipSeen),
                    Triple(true, false, config.skipSeen),
                    Triple(false, true, config.skipSeen),
                    Triple(false, false, false),
                )

                fun pickFromPool(allowedDiffs: Set<Int>, targetExtra: Int, markRelaxedDiff: Boolean) {
                    var rem = minOf(targetExtra, wanted - picked.size)
                    if (rem <= 0) return
                    for ((strictKind, enforceYear, skipSeen) in baseTiers) {
                        if (rem <= 0) break
                        val kinds = compatibleKinds(strictKind)
                        val eligible = subjPool.filter { (pyq, _) ->
                            pyq.id !in usedIds &&
                                pyq.kind in kinds &&
                                pyq.difficultyTier in allowedDiffs &&
                                (!enforceYear || config.yearFilter.minYear == 0 || pyq.year >= config.yearFilter.minYear) &&
                                (!skipSeen || pyq.id !in seenIds)
                        }
                        if (eligible.isEmpty()) continue
                        val batch = selectDistributed(eligible, rem, config.samplingMode, rng)
                        if (!enforceYear && config.yearFilter.minYear > 0 && batch.any { it.first.year < config.yearFilter.minYear }) {
                            relaxedYears = true
                        }
                        if (!skipSeen && config.skipSeen && batch.any { it.first.id in seenIds }) {
                            reusedSeen = true
                        }
                        if (markRelaxedDiff && batch.isNotEmpty()) {
                            relaxedDifficulty = true
                        }
                        for (entry in batch) {
                            usedIds.add(entry.first.id)
                            picked.add(entry)
                            rem--
                        }
                    }
                }

                // Pass 1: honor target difficulty quota(s) strictly.
                for ((tiers, quota) in quotaPlan) {
                    pickFromPool(tiers, quota, markRelaxedDiff = false)
                }
                // Pass 2: if short, relax cleanly to adjacent then remaining tiers.
                if (picked.size < wanted) {
                    val fallbacks = when (config.difficulty) {
                        DifficultyLevel.EASY -> listOf(setOf(2), setOf(3))
                        DifficultyLevel.MEDIUM -> listOf(setOf(1, 3))
                        DifficultyLevel.HARD -> listOf(setOf(2), setOf(1))
                        DifficultyLevel.NORMAL -> listOf(setOf(2, 1, 3))
                    }
                    for (fb in fallbacks) {
                        pickFromPool(fb, wanted - picked.size, markRelaxedDiff = config.difficulty != DifficultyLevel.NORMAL)
                    }
                }

                if (picked.size < wanted) {
                    warnings.add("${subject.shortLabel} ${sec.code}: found ${picked.size}/$wanted ${sec.kind.shortLabel} PYQs.")
                }

                // Shuffle inside each section so shifts/chapters/tiers don't appear in contiguous runs.
                picked.shuffle(rng)
                val effectiveCap = sec.maxAttempt.coerceAtMost(picked.size)
                for ((pyq, ch) in picked) {
                    val resolvedChapter = chaptersByKey[ch.key] ?: ch
                    result.add(
                        MockQuestion(
                            number = qNum++,
                            subject = subject,
                            sectionIndex = secIdx,
                            sectionCode = sec.code,
                            sectionTitle = sec.title,
                            kind = sec.kind,
                            maxAttemptInSection = effectiveCap,
                            marking = sec.marking,
                            id = pyq.id,
                            url = pyq.url,
                            chapterSlug = resolvedChapter.slug,
                            chapterTitle = resolvedChapter.title,
                            examLabel = pyq.examLabel,
                            year = pyq.year,
                            difficultyTier = pyq.difficultyTier,
                        ),
                    )
                }
            }
        }

        if (relaxedDifficulty && config.difficulty != DifficultyLevel.NORMAL) {
            warnings.add("Included a few adjacent-level PYQs because not enough ${config.difficulty.shortLabel} questions matched.")
        }
        if (relaxedYears) {
            warnings.add("Included a few PYQs older than ${config.yearFilter.label} to fill requested counts.")
        }
        if (reusedSeen) {
            warnings.add("Reused some previously attempted PYQs because unseen questions ran out.")
        }
        return result to warnings
    }

    /** Builds a [MockQuestion] list for an actual year-wise past paper from ExamSIDE. */
    fun assemblePastPaper(
        paper: PastPaperRef,
        items: List<IndexedPyq>,
    ): List<MockQuestion> {
        val pattern = when {
            paper.exam == JeeExam.MAIN && paper.year in 2021..2024 -> ExamPatterns.JEE_MAIN_LEGACY
            paper.exam == JeeExam.MAIN -> ExamPatterns.JEE_MAIN_2026
            paper.slug.contains("paper-2", ignoreCase = true) -> ExamPatterns.JEE_ADV_2026_P2
            paper.year == 2025 -> ExamPatterns.JEE_ADV_2025_P1
            else -> ExamPatterns.JEE_ADV_2026_P1
        }
        val out = ArrayList<MockQuestion>(items.size)
        var qNum = 1
        for (subject in JeeSubject.entries) {
            val subjItems = items.filter { it.subject == subject }
            if (subjItems.isEmpty()) continue
            var cursor = 0
            pattern.sectionsPerSubject.forEachIndexed { secIdx, sec ->
                if (cursor >= subjItems.size) return@forEachIndexed
                val take = minOf(sec.count, subjItems.size - cursor)
                val cap = sec.maxAttempt.coerceAtMost(take)
                for (k in 0 until take) {
                    val pyq = subjItems[cursor++]
                    out.add(
                        MockQuestion(
                            number = qNum++,
                            subject = subject,
                            sectionIndex = secIdx,
                            sectionCode = sec.code,
                            sectionTitle = sec.title,
                            kind = sec.kind,
                            maxAttemptInSection = cap,
                            marking = sec.marking,
                            id = pyq.id,
                            url = pyq.url,
                            chapterSlug = pyq.chapterSlug,
                            chapterTitle = pyq.chapterTitle.ifBlank { paper.title },
                            examLabel = pyq.examLabel.ifBlank { paper.title },
                            year = pyq.year.takeIf { it > 0 } ?: paper.year,
                            difficultyTier = pyq.difficultyTier,
                        ),
                    )
                }
            }
            // Any leftover questions (e.g. slightly different older JEE Advanced layout) land in the last section;
            // their exact kind and marking refine automatically once each question loads.
            while (cursor < subjItems.size) {
                val pyq = subjItems[cursor++]
                val last = pattern.sectionsPerSubject.last()
                val secIdx = pattern.sectionsPerSubject.lastIndex
                out.add(
                    MockQuestion(
                        number = qNum++,
                        subject = subject,
                        sectionIndex = secIdx,
                        sectionCode = last.code,
                        sectionTitle = last.title,
                        kind = last.kind,
                        maxAttemptInSection = subjItems.size,
                        marking = last.marking,
                        id = pyq.id,
                        url = pyq.url,
                        chapterSlug = pyq.chapterSlug,
                        chapterTitle = pyq.chapterTitle.ifBlank { paper.title },
                        examLabel = pyq.examLabel.ifBlank { paper.title },
                        year = pyq.year.takeIf { it > 0 } ?: paper.year,
                        difficultyTier = pyq.difficultyTier,
                    ),
                )
            }
        }
        return out
    }

    private fun selectDistributed(
        eligible: List<Pair<IndexedPyq, SyllabusChapter>>,
        count: Int,
        samplingMode: SamplingMode,
        rng: Random,
    ): List<Pair<IndexedPyq, SyllabusChapter>> {
        if (eligible.size <= count) return eligible.toList()
        val byChapter = LinkedHashMap<String, MutableList<Pair<IndexedPyq, SyllabusChapter>>>()
        for (entry in eligible) {
            byChapter.getOrPut(entry.second.key) { ArrayList() }.add(entry)
        }
        // Precompute each question's recency-weighted random key once so sorting obeys a strict
        // weak ordering (calling rng inside sortByDescending violates TimSort's contract when a
        // chapter bucket reaches >= 32 elements and throws IllegalArgumentException).
        for (bucket in byChapter.values) {
            if (bucket.size <= 1) continue
            val keyed = bucket.map { entry ->
                val year = entry.first.year
                val recency = when {
                    year >= 2025 -> 1.8
                    year >= 2023 -> 1.4
                    year >= 2020 -> 1.0
                    year >= 2015 -> 0.65
                    else -> 0.35
                }
                val score = recency * (0.4 + rng.nextDouble())
                entry to if (score.isFinite()) score else 0.0
            }.sortedByDescending { it.second }
            bucket.clear()
            for ((entry, _) in keyed) bucket.add(entry)
        }

        val picked = ArrayList<Pair<IndexedPyq, SyllabusChapter>>(count)
        if (samplingMode == SamplingMode.BALANCED) {
            val keys = byChapter.keys.toMutableList()
            keys.shuffle(rng)
            while (picked.size < count && keys.isNotEmpty()) {
                val it = keys.iterator()
                while (it.hasNext() && picked.size < count) {
                    val k = it.next()
                    val bucket = byChapter[k]
                    if (bucket.isNullOrEmpty()) {
                        it.remove()
                        continue
                    }
                    picked.add(bucket.removeAt(0))
                    if (bucket.isEmpty()) it.remove()
                }
            }
        } else {
            val chapterCounts = HashMap<String, Int>()
            while (picked.size < count) {
                val activeKeys = byChapter.entries.filter { it.value.isNotEmpty() }
                if (activeKeys.isEmpty()) break
                val weights = activeKeys.map { (k, bucket) ->
                    val base = (bucket.first().second.weight2026 + 1.5).coerceAtLeast(1.0)
                    val already = chapterCounts[k] ?: 0
                    // Gentle diminishing return avoids dumping 8 questions from one chapter.
                    base / (1.0 + already * 0.85)
                }
                val sum = weights.sum()
                val chosenIdx = if (!sum.isFinite() || sum <= 0.0) {
                    rng.nextInt(activeKeys.size)
                } else {
                    var r = rng.nextDouble() * sum
                    var idx = activeKeys.lastIndex
                    for (i in weights.indices) {
                        r -= weights[i]
                        if (r <= 0.0) {
                            idx = i
                            break
                        }
                    }
                    idx
                }
                val (k, bucket) = activeKeys[chosenIdx]
                picked.add(bucket.removeAt(0))
                chapterCounts[k] = (chapterCounts[k] ?: 0) + 1
            }
        }
        return picked
    }

    /** Formats seconds as `HH:MM:SS` (when >= 1h) or `MM:SS`. */
    fun formatClock(totalSeconds: Int): String {
        val s = totalSeconds.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%02d:%02d:%02d", h, m, sec)
        else String.format(Locale.US, "%02d:%02d", m, sec)
    }

    fun formatDurationShort(totalSeconds: Int): String {
        val s = totalSeconds.coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return when {
            h > 0 -> "${h}h ${m}m"
            m > 0 -> "${m}m ${sec}s"
            else -> "${sec}s"
        }
    }

    /** Compact signed marks label shown on question tiles and the Answer Key (`+4`, `−1`, `0`, `?`). */
    fun formatMarksCompact(score: QuestionScore): String = when {
        score.outcome == GradeOutcome.PENDING_KEY -> "?"
        score.marks > 0 -> "+${score.marks}"
        score.marks < 0 -> "−${-score.marks}"
        else -> "0"
    }

    /** Explicit marks-awarded label shown in post-mock solution review for every question outcome. */
    fun formatMarksDetail(score: QuestionScore): String = when (score.outcome) {
        GradeOutcome.CORRECT -> {
            val unit = if (score.marks == 1) "mark" else "marks"
            "+${score.marks} $unit gained"
        }
        GradeOutcome.PARTIAL -> "+${score.marks}/${score.maxMarks} partial"
        GradeOutcome.WRONG -> {
            if (score.marks < 0) {
                val lost = -score.marks
                val unit = if (lost == 1) "mark" else "marks"
                "−$lost $unit lost"
            } else {
                "0 marks (no negative)"
            }
        }
        GradeOutcome.UNATTEMPTED -> "0 marks (skipped)"
        GradeOutcome.PENDING_KEY -> "Key pending"
    }

    /**
     * Builds a fresh follow-up drill containing only the wrong (and optionally skipped/partial)
     * questions from a submitted [source] attempt, preserving each question's detected answer key
     * and marking scheme while resetting responses, flags, and section caps.
     */
    fun buildMistakeAttempt(
        source: MockAttempt,
        attemptId: String,
        nowMs: Long,
        includeSkipped: Boolean = false,
    ): MockAttempt? {
        val report = evaluate(source)
        val picked = report.byQuestion.mapNotNull { qs ->
            val keep = qs.outcome == GradeOutcome.WRONG ||
                (includeSkipped && (qs.outcome == GradeOutcome.UNATTEMPTED || qs.outcome == GradeOutcome.PARTIAL))
            if (keep) qs.question else null
        }
        if (picked.isEmpty()) return null

        val countsBySection = HashMap<String, Int>()
        for (q in picked) {
            countsBySection[q.sectionKey] = (countsBySection[q.sectionKey] ?: 0) + 1
        }
        val resetQs = picked.mapIndexed { idx, q ->
            q.copy(
                number = idx + 1,
                maxAttemptInSection = countsBySection[q.sectionKey] ?: 1,
                visited = false,
                markedForReview = false,
                response = UserResponse(),
                spentSeconds = 0,
                manualOverride = ManualOverride.NONE,
            )
        }
        val secPerQ = if (source.exam == JeeExam.MAIN) 144 else 200
        val duration = (resetQs.size * secPerQ).coerceIn(300, 10_800)
        val baseTitle = source.title.removePrefix("Mistakes · ").ifBlank { source.exam.label }
        return MockAttempt(
            attemptId = attemptId,
            title = "Mistakes · $baseTitle",
            exam = source.exam,
            patternId = source.patternId,
            patternTitle = source.patternTitle,
            createdAtMs = nowMs,
            submittedAtMs = null,
            durationSeconds = duration,
            remainingSeconds = duration,
            hideMetaDuringTest = source.hideMetaDuringTest,
            phase = AttemptPhase.INSTRUCTIONS,
            currentIndex = 0,
            questions = resetQs,
            difficulty = source.difficulty,
        )
    }

    fun defaultTitle(config: MockConfig): String {
        val custom = config.customTitle.trim()
        if (custom.isNotEmpty()) return custom
        val diffTag = if (config.difficulty == DifficultyLevel.NORMAL) "" else " · ${config.difficulty.shortLabel}"
        return when (config.mode) {
            MockSourceMode.PAST_PAPER -> config.selectedPaper?.title ?: "${config.exam.label} Past Paper"
            MockSourceMode.FULL_SYLLABUS -> "${config.pattern.title}$diffTag · Full Mock"
            MockSourceMode.CUSTOM_CHAPTERS -> {
                val chosen = resolveTargetChapters(config)
                when {
                    chosen.isEmpty() -> "${config.exam.label}$diffTag · Custom Mock"
                    chosen.size == 1 -> "${config.exam.shortLabel}$diffTag · ${chosen.first().title}"
                    else -> {
                        val subjs = JeeSubject.entries.filter { s -> chosen.any { it.subject == s } }
                            .joinToString("/") { it.shortLabel }
                        "${config.exam.shortLabel}$diffTag · $subjs (${chosen.size} ch)"
                    }
                }
            }
        }
    }
}
