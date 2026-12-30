package com.xnotes.ui.mock

import com.xnotes.ui.ExamSideUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class MockExamTest {

    @Test
    fun officialPatternsHaveExactQuestionAndMarkTotals() {
        assertEquals(75, ExamPatterns.JEE_MAIN_2026.totalQuestions)
        assertEquals(75, ExamPatterns.JEE_MAIN_2026.totalMaxAttempt)
        assertEquals(300, ExamPatterns.JEE_MAIN_2026.totalMarks)
        assertEquals(180, ExamPatterns.JEE_MAIN_2026.durationMinutes)

        assertEquals(90, ExamPatterns.JEE_MAIN_LEGACY.totalQuestions)
        assertEquals(75, ExamPatterns.JEE_MAIN_LEGACY.totalMaxAttempt)
        assertEquals(300, ExamPatterns.JEE_MAIN_LEGACY.totalMarks)

        assertEquals(48, ExamPatterns.JEE_ADV_2026_P1.totalQuestions)
        assertEquals(180, ExamPatterns.JEE_ADV_2026_P1.totalMarks)

        assertEquals(54, ExamPatterns.JEE_ADV_2026_P2.totalQuestions)
        assertEquals(180, ExamPatterns.JEE_ADV_2026_P2.totalMarks)

        assertEquals(51, ExamPatterns.JEE_ADV_2025_P1.totalQuestions)
        assertEquals(180, ExamPatterns.JEE_ADV_2025_P1.totalMarks)
    }

    @Test
    fun syllabusCatalogHasNoDuplicatesAndOnlyExamSideHttpsUrls() {
        for (exam in JeeExam.entries) {
            val all = MockSyllabus.chaptersFor(exam, includeOutOfSyllabus = true)
            assertTrue(all.size >= 75)
            val keys = all.map { it.key }
            assertEquals("Duplicate chapter key in $exam", keys.size, keys.toSet().size)
            for (subj in JeeSubject.entries) {
                val subjList = MockSyllabus.chaptersFor(exam, subj, includeOutOfSyllabus = false)
                assertTrue("Expected in-syllabus chapters for $exam/$subj", subjList.size >= 20)
            }
            for (ch in all) {
                assertTrue(ch.url.startsWith("https://questions.examside.com/past-years/jee/"))
                assertTrue(ExamSideUrl.isBrowseHost("questions.examside.com"))
                assertTrue(ch.classLevel == 11 || ch.classLevel == 12)
            }
        }
        assertEquals(95, MockSyllabus.JEE_MAIN_CHAPTERS.size)
        assertEquals(79, MockSyllabus.JEE_ADVANCED_CHAPTERS.size)
        assertTrue(MockSyllabus.chaptersFor(JeeExam.MAIN, includeOutOfSyllabus = false).size < 95)
    }

    @Test
    fun jeeMainAndAdvancedPartialMarkingScoresAccurately() {
        fun sample(kind: QuestionKind, marking: MarkingScheme, key: AnswerKey?, resp: UserResponse) =
            MockQuestion(
                number = 1,
                subject = JeeSubject.PHYSICS,
                sectionIndex = 0,
                sectionCode = "Sec 1",
                sectionTitle = kind.label,
                kind = kind,
                maxAttemptInSection = 5,
                marking = marking,
                id = "q1",
                url = "https://questions.examside.com/past-years/jee/question/sample-abcdefghijkl",
                chapterSlug = "rotational-motion",
                chapterTitle = "Rotational Motion",
                examLabel = "JEE Advanced 2026 Paper 1 Online",
                year = 2026,
                answerKey = key,
                response = resp,
            )

        // Single MCQ (+4 / -1)
        val sKey = AnswerKey.Options(setOf("B"))
        assertEquals(4, MockExamEngine.scoreQuestion(0, sample(QuestionKind.SINGLE_MCQ, MarkingScheme.MAIN_STANDARD, sKey, UserResponse(setOf("B")))).marks)
        assertEquals(-1, MockExamEngine.scoreQuestion(0, sample(QuestionKind.SINGLE_MCQ, MarkingScheme.MAIN_STANDARD, sKey, UserResponse(setOf("A")))).marks)
        assertEquals(0, MockExamEngine.scoreQuestion(0, sample(QuestionKind.SINGLE_MCQ, MarkingScheme.MAIN_STANDARD, sKey, UserResponse())).marks)

        // Multi MCQ 2026 (+4 / +3 / +2 / +1 / -1)
        val all4 = AnswerKey.Options(setOf("A", "B", "C", "D"))
        assertEquals(4, MockExamEngine.scoreQuestion(0, sample(QuestionKind.MULTI_MCQ, MarkingScheme.ADV_MULTI_2026, all4, UserResponse(setOf("A", "B", "C", "D")))).marks)
        val p3 = MockExamEngine.scoreQuestion(0, sample(QuestionKind.MULTI_MCQ, MarkingScheme.ADV_MULTI_2026, all4, UserResponse(setOf("A", "B", "C"))))
        assertEquals(GradeOutcome.PARTIAL, p3.outcome)
        assertEquals(3, p3.marks)
        assertEquals(2, MockExamEngine.scoreQuestion(0, sample(QuestionKind.MULTI_MCQ, MarkingScheme.ADV_MULTI_2026, all4, UserResponse(setOf("A", "D")))).marks)
        assertEquals(1, MockExamEngine.scoreQuestion(0, sample(QuestionKind.MULTI_MCQ, MarkingScheme.ADV_MULTI_2026, all4, UserResponse(setOf("C")))).marks)

        val threeCorrect = AnswerKey.Options(setOf("A", "B", "D"))
        assertEquals(2, MockExamEngine.scoreQuestion(0, sample(QuestionKind.MULTI_MCQ, MarkingScheme.ADV_MULTI_2026, threeCorrect, UserResponse(setOf("A", "D")))).marks)
        assertEquals(1, MockExamEngine.scoreQuestion(0, sample(QuestionKind.MULTI_MCQ, MarkingScheme.ADV_MULTI_2026, threeCorrect, UserResponse(setOf("B")))).marks)
        assertEquals(-1, MockExamEngine.scoreQuestion(0, sample(QuestionKind.MULTI_MCQ, MarkingScheme.ADV_MULTI_2026, threeCorrect, UserResponse(setOf("A", "C")))).marks)
        assertEquals(-2, MockExamEngine.scoreQuestion(0, sample(QuestionKind.MULTI_MCQ, MarkingScheme.ADV_MULTI_2025, threeCorrect, UserResponse(setOf("A", "C")))).marks)

        // Numerical exact & range
        val range = AnswerKey.Numerical(0.14, 0.16)
        assertEquals(2, MockExamEngine.scoreQuestion(0, sample(QuestionKind.NUMERICAL, MarkingScheme.ADV_NUMERICAL_SHORT, range, UserResponse(numericalText = "0.15"))).marks)
        assertEquals(2, MockExamEngine.scoreQuestion(0, sample(QuestionKind.NUMERICAL, MarkingScheme.ADV_NUMERICAL_SHORT, range, UserResponse(numericalText = "0.14"))).marks)
        assertEquals(0, MockExamEngine.scoreQuestion(0, sample(QuestionKind.NUMERICAL, MarkingScheme.ADV_NUMERICAL_SHORT, range, UserResponse(numericalText = "0.19"))).marks)

        val exact = AnswerKey.Numerical(12.0, 12.0)
        assertEquals(4, MockExamEngine.scoreQuestion(0, sample(QuestionKind.NUMERICAL, MarkingScheme.MAIN_STANDARD, exact, UserResponse(numericalText = "12"))).marks)
        assertEquals(-1, MockExamEngine.scoreQuestion(0, sample(QuestionKind.NUMERICAL, MarkingScheme.MAIN_STANDARD, exact, UserResponse(numericalText = "12.5"))).marks)
        assertEquals(GradeOutcome.PENDING_KEY, MockExamEngine.scoreQuestion(0, sample(QuestionKind.NUMERICAL, MarkingScheme.MAIN_STANDARD, null, UserResponse(numericalText = "12"))).outcome)

        // Manual override
        val overridden = sample(QuestionKind.SINGLE_MCQ, MarkingScheme.MAIN_STANDARD, null, UserResponse(setOf("A"))).copy(manualOverride = ManualOverride.CORRECT)
        assertEquals(4, MockExamEngine.scoreQuestion(0, overridden).marks)
    }

    @Test
    fun paletteStatesAndOptionalSectionCapWorkAsInRealJee() {
        val base = MockQuestion(
            number = 1,
            subject = JeeSubject.PHYSICS,
            sectionIndex = 1,
            sectionCode = "Sec B",
            sectionTitle = "Numerical",
            kind = QuestionKind.NUMERICAL,
            maxAttemptInSection = 5,
            marking = MarkingScheme.MAIN_STANDARD,
            id = "q",
            url = "https://questions.examside.com/past-years/jee/question/sample-abcdefghijkl",
            chapterSlug = "optics",
            chapterTitle = "Optics",
            examLabel = "",
            year = 2024,
        )
        assertEquals(PaletteState.NOT_VISITED, base.paletteState)
        assertEquals(PaletteState.NOT_ANSWERED, base.copy(visited = true).paletteState)
        assertEquals(PaletteState.ANSWERED, base.copy(visited = true, response = UserResponse(numericalText = "4")).paletteState)
        assertEquals(PaletteState.MARKED, base.copy(visited = true, markedForReview = true).paletteState)
        assertEquals(
            PaletteState.ANSWERED_AND_MARKED,
            base.copy(visited = true, markedForReview = true, response = UserResponse(numericalText = "4")).paletteState,
        )

        val qs = (1..10).map { i ->
            base.copy(
                number = i,
                id = "q$i",
                response = if (i <= 5) UserResponse(numericalText = "$i") else UserResponse(),
                answerKey = AnswerKey.Numerical(i.toDouble(), i.toDouble()),
            )
        }
        val attempt = MockAttempt(
            attemptId = "a1",
            title = "Legacy",
            exam = JeeExam.MAIN,
            patternId = ExamPatterns.JEE_MAIN_LEGACY.id,
            patternTitle = ExamPatterns.JEE_MAIN_LEGACY.title,
            createdAtMs = 1L,
            submittedAtMs = null,
            durationSeconds = 180 * 60,
            remainingSeconds = 100,
            hideMetaDuringTest = true,
            phase = AttemptPhase.RUNNING,
            currentIndex = 5,
            questions = qs,
        )
        assertTrue(MockExamEngine.canSaveAnswerInSection(attempt, 0))
        assertFalse(MockExamEngine.canSaveAnswerInSection(attempt, 5))

        val report = MockExamEngine.evaluate(attempt)
        assertEquals(20, report.maxMarks)
        assertEquals(20, report.totalMarks)
    }

    @Test
    fun chapterHtmlParserGroupsTypesAndRejectsUntrustedHosts() {
        val ch = MockSyllabus.JEE_ADVANCED_CHAPTERS.first { it.slug == "rotational-motion" }
        val html = """
            <html><body>
            <a href="/past-years/jee/question/start-cta-111111111111">Start practice</a>
            <h2>MCQ (Single Correct Answer) 2 questions</h2>
            <a href="/past-years/jee/question/pa-block-slides-jee-advanced-physics-aaaaaaaaaaaa">A block slides JEE Advanced 2025 Paper 1 Online</a>
            <a href="https://questions.examside.com/past-years/jee/question/match-list-i-with-list-ii-bbbbbbbbbbbb">Match List - I with List - II JEE Advanced 2024 Paper 1 Online</a>
            <a href="https://evil.example/past-years/jee/question/bad-cccccccccccc">Evil JEE Advanced 2026</a>
            <h2>MCQ (More than One Correct Answer) 1 question</h2>
            <a href="/past-years/jee/question/let-a-disc-dddddddddddd">Which are true JEE Advanced 2026 Paper 2 Online</a>
            <h2>Numerical 1 question</h2>
            <a href="/past-years/jee/question/find-height-eeeeeeeeeeee">The height is JEE Advanced 2026 Paper 2 Online</a>
            <h2>Subjective 1 question</h2>
            <a href="/past-years/jee/question/prove-that-ffffffffffff">Prove that IIT-JEE 1995</a>
            </body></html>
        """.trimIndent()
        val parsed = MockExamParser.parseChapterPage(html, ch)
        assertEquals(4, parsed.size)
        assertEquals(QuestionKind.SINGLE_MCQ, parsed[0].kind)
        assertEquals(2025, parsed[0].year)
        assertEquals(QuestionKind.MATCH_LIST, parsed[1].kind)
        assertEquals(QuestionKind.MULTI_MCQ, parsed[2].kind)
        assertEquals(QuestionKind.NUMERICAL, parsed[3].kind)
    }

    @Test
    fun answerKeyParserHandlesSingleMultiRangeAndAmbiguousText() {
        assertEquals(
            AnswerKey.Options(setOf("B")),
            MockExamParser.parseAnswerKey(QuestionKind.SINGLE_MCQ, emptyList(), "", "Solving gives x = 2. Hence, the correct option is (B)."),
        )
        assertEquals(
            AnswerKey.Options(setOf("A", "C")),
            MockExamParser.parseAnswerKey(QuestionKind.MULTI_MCQ, emptyList(), "", "Hence, the correct options are (A) and (C)."),
        )
        assertEquals(
            AnswerKey.Options(setOf("B", "C", "D")),
            MockExamParser.parseAnswerKey(QuestionKind.MULTI_MCQ, emptyList(), "", "Hence, the correct options are (B), (C) and (D)."),
        )
        assertEquals(
            AnswerKey.Numerical(0.14, 0.16),
            MockExamParser.parseAnswerKey(QuestionKind.NUMERICAL, emptyList(), "Correct answer is 0.14 to 0.16", ""),
        )
        assertEquals(
            AnswerKey.Numerical(-3.5, -3.5),
            MockExamParser.parseAnswerKey(QuestionKind.NUMERICAL, emptyList(), "Correct answer is -3.5", ""),
        )
        assertNull(
            MockExamParser.parseAnswerKey(QuestionKind.SINGLE_MCQ, emptyList(), "", "A particle moves along B to C."),
        )
        assertEquals(4 to -2, MockExamParser.detectMarkingFromBadge("MCQ (More than One Correct Answer)+4−2"))
        assertEquals(2 to 0, MockExamParser.detectMarkingFromBadge("Numerical+2−0"))
    }

    @Test
    fun assemblerRespectsCountsUnseenPreferenceAndJsonRoundTrip() {
        val ch = MockSyllabus.JEE_MAIN_CHAPTERS.first { it.slug == "electrostatics" }
        val pyqs = (1..30).map { i ->
            IndexedPyq(
                id = "id$i",
                url = "https://questions.examside.com/past-years/jee/question/elec-$i-abcdefghij$i",
                kind = if (i <= 22) QuestionKind.SINGLE_MCQ else QuestionKind.NUMERICAL,
                subject = JeeSubject.PHYSICS,
                chapterSlug = ch.slug,
                chapterTitle = ch.title,
                examLabel = "JEE Main 2025",
                year = if (i <= 26) 2025 else 2018,
            )
        }
        val cfg = MockConfig(
            exam = JeeExam.MAIN,
            pattern = ExamPatterns.JEE_MAIN_2026,
            mode = MockSourceMode.CUSTOM_CHAPTERS,
            selectedChapterKeys = setOf(ch.key),
            yearFilter = YearFilter.FRESH_2024,
            skipSeen = true,
            useCustomCounts = true,
            customSinglePerSubject = 8,
            customNumericalPerSubject = 3,
            customDurationMinutes = 30,
        )
        val seen = setOf("id1", "id2")
        val (questions, warnings) = MockExamEngine.assembleCustomPaper(cfg, listOf(ch), mapOf(ch.key to pyqs), seen, Random(42))
        assertEquals(11, questions.size)
        assertEquals(8, questions.count { it.kind == QuestionKind.SINGLE_MCQ })
        assertEquals(3, questions.count { it.kind == QuestionKind.NUMERICAL })
        assertTrue(questions.none { it.id in seen })
        assertEquals(11, questions.map { it.id }.toSet().size)
        assertTrue(warnings.isEmpty())

        val att = MockAttempt(
            attemptId = "roundtrip",
            title = "Test",
            exam = JeeExam.MAIN,
            patternId = cfg.pattern.id,
            patternTitle = cfg.pattern.title,
            createdAtMs = 1234L,
            submittedAtMs = 5678L,
            durationSeconds = 1800,
            remainingSeconds = 400,
            hideMetaDuringTest = true,
            phase = AttemptPhase.SUBMITTED,
            currentIndex = 2,
            questions = questions.mapIndexed { idx, q ->
                if (idx == 0) q.copy(answerKey = AnswerKey.Options(setOf("A")), response = UserResponse(setOf("A")), visited = true)
                else q
            },
        )
        val decoded = MockExamParser.decodeAttempt(MockExamParser.encodeAttempt(att))
        assertNotNull(decoded)
        assertEquals(att.title, decoded!!.title)
        assertEquals(att.questions.size, decoded.questions.size)
        assertEquals(AnswerKey.Options(setOf("A")), decoded.questions[0].answerKey)
        assertEquals(setOf("A"), decoded.questions[0].response.selectedOptions)
    }

    private fun makeQuestion(
        num: Int,
        subject: JeeSubject,
        correct: Boolean?, // true = right, false = wrong, null = skipped
        spent: Int = 60,
        chapterSlug: String = "units-and-measurements",
        chapterTitle: String = "Units and Measurements",
        marking: MarkingScheme = MarkingScheme(4, -1),
        kind: QuestionKind = QuestionKind.SINGLE_MCQ,
        id: String = "q${subject.id}$num",
    ): MockQuestion {
        val resp = when (correct) {
            true -> UserResponse(setOf("A"))
            false -> UserResponse(setOf("B"))
            null -> UserResponse()
        }
        return MockQuestion(
            number = num,
            subject = subject,
            sectionIndex = 0,
            sectionCode = "A",
            sectionTitle = "Section A",
            kind = kind,
            maxAttemptInSection = 20,
            marking = marking,
            id = id,
            url = "https://questions.examside.com/past-years/jee/question/$id",
            chapterSlug = chapterSlug,
            chapterTitle = chapterTitle,
            examLabel = "JEE Main 2026",
            year = 2026,
            answerKey = AnswerKey.Options(setOf("A")),
            visited = correct != null,
            response = resp,
            spentSeconds = spent,
        )
    }

    private fun makeAttempt(
        id: String,
        title: String,
        exam: JeeExam,
        tsMs: Long,
        phyResults: List<Boolean?>,
        chemResults: List<Boolean?>,
        mathResults: List<Boolean?>,
        durationSec: Int = 3600,
        remainingSec: Int = 600,
        spentWrong: Int = 60,
    ): MockAttempt {
        val qs = ArrayList<MockQuestion>()
        var n = 1
        for (r in phyResults) {
            qs.add(makeQuestion(n++, JeeSubject.PHYSICS, r, if (r == false) spentWrong else 45, "units-and-measurements", "Units and Measurements", id = "${id}p$n"))
        }
        for (r in chemResults) {
            qs.add(makeQuestion(n++, JeeSubject.CHEMISTRY, r, if (r == false) spentWrong else 45, "thermodynamics-c", "Thermodynamics (C)", id = "${id}c$n"))
        }
        for (r in mathResults) {
            qs.add(makeQuestion(n++, JeeSubject.MATHEMATICS, r, if (r == false) spentWrong else 45, "matrices-and-determinants", "Matrices and Determinants", id = "${id}m$n"))
        }
        return MockAttempt(
            attemptId = id,
            title = title,
            exam = exam,
            patternId = ExamPatterns.defaultFor(exam).id,
            patternTitle = ExamPatterns.defaultFor(exam).title,
            createdAtMs = tsMs - 1000,
            submittedAtMs = tsMs,
            durationSeconds = durationSec,
            remainingSeconds = remainingSec,
            hideMetaDuringTest = true,
            phase = AttemptPhase.SUBMITTED,
            currentIndex = 0,
            questions = qs,
        )
    }

    @Test
    fun analyticsBaselineComparisonAndPriorityIncrease() {
        // Mock 1 (t=1000): Phy 4/4 (100%), Chem 3/4 (75%), Math 3/4 (75%) -> strong baseline.
        val m1 = makeAttempt(
            id = "m1", title = "Mock 1", exam = JeeExam.MAIN, tsMs = 1000L,
            phyResults = listOf(true, true, true, true),
            chemResults = listOf(true, true, true, null),
            mathResults = listOf(true, true, true, null),
        )
        val a1 = MockExamAnalytics.analyze(m1, listOf(m1))
        assertEquals(0, a1.comparison.priorCount)
        assertNull(a1.comparison.deltaScorePctVsPrev)
        assertFalse(a1.comparison.isNewBest)
        assertEquals(1, a1.comparison.trend.size)
        assertEquals(100, a1.subjects.sumOf { it.studySharePct })
        assertTrue(a1.subjects.all { it.priorityShift == PriorityShift.NEW })
        assertEquals(0, a1.negativeMarksLost)
        assertEquals(40, a1.grossPositiveMarks)
        assertEquals("Strong", a1.performanceBand) // 40/48 = 83.3%

        // Mock 2 (t=2000): Phy stays 4/4, Chem drops to 1 right / 3 wrong (1/16 = 6.25%), Math drops to 3/4.
        // Also wrong answers take 120s vs 45s correct -> triggers pacing warning.
        val m2 = makeAttempt(
            id = "m2", title = "Mock 2", exam = JeeExam.MAIN, tsMs = 2000L,
            phyResults = listOf(true, true, true, true),
            chemResults = listOf(true, false, false, false),
            mathResults = listOf(true, true, true, true),
            spentWrong = 120,
        )
        // Mock 3 (t=3000): future mock (must be excluded when viewing Mock 2!)
        val m3 = makeAttempt(
            id = "m3", title = "Mock 3", exam = JeeExam.MAIN, tsMs = 3000L,
            phyResults = listOf(true, true, true, true),
            chemResults = listOf(true, true, true, true),
            mathResults = listOf(true, true, true, true),
        )
        // Different exam (JEE Advanced) must be ignored in JEE Main comparison.
        val adv = makeAttempt(
            id = "adv1", title = "Adv 1", exam = JeeExam.ADVANCED, tsMs = 1500L,
            phyResults = listOf(false, false, false, false),
            chemResults = emptyList(),
            mathResults = emptyList(),
        )

        val history = listOf(m3, m2, adv, m1)
        val a2 = MockExamAnalytics.analyze(m2, history)
        assertEquals(1, a2.comparison.priorCount)
        assertEquals("Mock 1", a2.comparison.previousTitle)
        assertEquals(3, a2.negativeMarksLost)
        assertEquals(36, a2.grossPositiveMarks)
        assertEquals(33, a2.report.totalMarks) // 36 - 3
        assertEquals(-7, a2.comparison.deltaMarksVsPrev)
        assertTrue((a2.comparison.deltaScorePctVsPrev ?: 0.0) < -10.0)
        assertEquals(100, a2.subjects.sumOf { it.studySharePct })
        assertEquals(2, a2.comparison.trend.size) // m1 and m2 only, NOT m3 or adv1

        val chem2 = a2.subjects.first { it.subject == JeeSubject.CHEMISTRY }
        assertEquals(PriorityLevel.HIGH, chem2.priority)
        assertEquals(JeeSubject.CHEMISTRY, a2.subjects.first().subject)
        assertEquals(3, chem2.negativeMarksLost)
        assertTrue((chem2.deltaPctVsPrev ?: 0.0) < -50.0)
        assertTrue(chem2.priorityShift == PriorityShift.INCREASED || chem2.previousPriority == PriorityLevel.HIGH)

        // Check pacing insight triggered (120s wrong vs 45s correct >= +30s).
        assertTrue(a2.insights.any { it.title.contains("Time trap", ignoreCase = true) })

        // Verify Mock 1 (Phy 100%, Chem 100%, Math 75%) -> Mock 2 (Chem drops to 0%) strictly raises Chem priority.
        val clean1 = makeAttempt(
            id = "c1", title = "Clean 1", exam = JeeExam.MAIN, tsMs = 100L,
            phyResults = listOf(true, true, true, true),
            chemResults = listOf(true, true, true, true),
            mathResults = listOf(true, true, true, null),
        )
        val clean2 = makeAttempt(
            id = "c2", title = "Clean 2", exam = JeeExam.MAIN, tsMs = 200L,
            phyResults = listOf(true, true, true, true),
            chemResults = listOf(false, false, false, false),
            mathResults = listOf(true, true, true, true),
        )
        val ac2 = MockExamAnalytics.analyze(clean2, listOf(clean2, clean1))
        val chemRaise = ac2.subjects.first { it.subject == JeeSubject.CHEMISTRY }
        assertEquals(PriorityLevel.LOW, chemRaise.previousPriority)
        assertEquals(PriorityLevel.HIGH, chemRaise.priority)
        assertEquals(PriorityShift.INCREASED, chemRaise.priorityShift)
        assertTrue(ac2.raisedPriorities.any { it.subject == JeeSubject.CHEMISTRY })

        // Mock 3 is a new personal best (100%) and eases Chemistry priority back down.
        val a3 = MockExamAnalytics.analyze(m3, history)
        assertTrue(a3.comparison.isNewBest)
        assertEquals(2, a3.comparison.priorCount)
        assertEquals(1, a3.comparison.streakImproving)
        assertEquals(PriorityShift.DECREASED, a3.subjects.first { it.subject == JeeSubject.CHEMISTRY }.priorityShift)

        // Latest priority plan picks Mock 3 for JEE Main and Adv 1 for JEE Advanced.
        val mainPlan = MockExamAnalytics.computeLatestPriorityPlan(JeeExam.MAIN, history)
        assertNotNull(mainPlan)
        assertEquals("Mock 3", mainPlan!!.basedOnTitle)
        assertEquals(3, mainPlan.mockCount)
        assertEquals(100, mainPlan.subjects.sumOf { it.studySharePct })

        val advPlan = MockExamAnalytics.computeLatestPriorityPlan(JeeExam.ADVANCED, history)
        assertNotNull(advPlan)
        assertEquals(1, advPlan!!.mockCount)
        assertEquals(PriorityLevel.HIGH, advPlan.subjects.single().priority)
    }

    @Test
    fun accuracyParityAndSingleSubjectIntermediateMock() {
        // Partial credit on JEE Advanced multi-correct must report identical accuracy in report & subject bucket.
        val partialQ = MockQuestion(
            number = 1,
            subject = JeeSubject.PHYSICS,
            sectionIndex = 0,
            sectionCode = "2",
            sectionTitle = "Multi",
            kind = QuestionKind.MULTI_MCQ,
            maxAttemptInSection = 4,
            marking = MarkingScheme(full = 4, wrong = -1, partial3 = 3, partial2 = 2, partial1 = 1),
            id = "pm1",
            url = "https://questions.examside.com/past-years/jee/question/pm1",
            chapterSlug = "rotational-motion",
            chapterTitle = "Rotational Motion",
            examLabel = "JEE Advanced 2026 Paper 1",
            year = 2026,
            answerKey = AnswerKey.Options(setOf("A", "B", "C")),
            visited = true,
            response = UserResponse(setOf("A")), // +1 partial
            spentSeconds = 90,
        )
        val att = MockAttempt(
            attemptId = "p1", title = "Adv Multi", exam = JeeExam.ADVANCED,
            patternId = ExamPatterns.JEE_ADV_2026_P1.id, patternTitle = "Adv",
            createdAtMs = 1L, submittedAtMs = 2L, durationSeconds = 600, remainingSeconds = 100,
            hideMetaDuringTest = true, phase = AttemptPhase.SUBMITTED, currentIndex = 0,
            questions = listOf(partialQ),
        )
        val rep = MockExamEngine.evaluate(att)
        assertEquals(50.0, rep.accuracyPct!!, 0.01)
        assertEquals(rep.accuracyPct!!, rep.bySubject.single().accuracyPct!!, 0.01)

        // Expanded answer-key phrasing & zero-attempt safety.
        assertEquals(
            AnswerKey.Options(setOf("B")),
            MockExamParser.parseAnswerKey(QuestionKind.SINGLE_MCQ, emptyList(), "", "Hence, (B) is correct."),
        )
        assertEquals(
            AnswerKey.Options(setOf("A", "C")),
            MockExamParser.parseAnswerKey(QuestionKind.MULTI_MCQ, emptyList(), "", "Therefore, (A) and (C) are the correct options."),
        )
        assertEquals(
            AnswerKey.Options(setOf("D")),
            MockExamParser.parseAnswerKey(QuestionKind.SINGLE_MCQ, emptyList(), "", "Option (D) is the correct option."),
        )
        // Running attempt serialized & decoded must remain structurally valid and keep timing.
        val running = att.copy(phase = AttemptPhase.RUNNING, submittedAtMs = null)
        val decodedRunning = MockExamParser.decodeAttempt(MockExamParser.encodeAttempt(running))
        assertNotNull(decodedRunning)
        assertEquals(AttemptPhase.PAUSED, decodedRunning!!.phase)

        // Zero attempts: must not divide by zero.
        val empty = makeAttempt(
            id = "e1", title = "Empty", exam = JeeExam.MAIN, tsMs = 50L,
            phyResults = listOf(null, null), chemResults = emptyList(), mathResults = emptyList(),
        )
        val ae = MockExamAnalytics.analyze(empty, emptyList())
        assertEquals(0, ae.avgSecondsPerAttempt)
        assertNull(ae.report.accuracyPct)
        assertEquals(0.0, ae.attemptRatePct, 0.01)
        assertEquals(100, ae.subjects.sumOf { it.studySharePct })
    }

    @Test
    fun streamingParserHandlesHugeScriptsUnclosedTagsAndChallenge() {
        val ch = MockSyllabus.JEE_MAIN_CHAPTERS.first { it.slug == "electrostatics" }
        val hugeScript = "var x = '" + "a".repeat(250_000) + "'; <h2>Numerical</h2><a href=\"/past-years/jee/question/fake-999999999999\">fake</a>"
        val hugeComment = "<!-- " + "-!".repeat(40_000) + " -->"
        val longStem = "Consider a spherical shell " + "with uniform charge density ".repeat(45)
        val html = """
            <!doctype html><html><head><title>Electrostatics PYQs</title>
            <script id="__NEXT_DATA__">$hugeScript</script>
            <style>body { color: red; /* ${"x".repeat(30_000)} */ }</style>
            </head><body>
            $hugeComment
            <h2>MCQ (Single Correct Answer) 2 questions</h2>
            <a href="/past-years/jee/question/short-q-111111111111">Find flux for q. JEE Main 2026 (Online) 8th April</a>
            <a href="/past-years/jee/question/long-q-222222222222">$longStem <span class="katex">x</span><span class="katex">y</span><span class="katex">z</span><span class="katex">a</span><span class="katex">b</span><span class="katex">c</span><img src="f.png"/> Statement I and Statement II JEE Main 2025 (Online) 22nd Jan</a>
            <script>unterminated script at EOF
        """.trimIndent()
        val res = MockExamParser.parseChapterStream(java.io.StringReader(html), ch)
        assertFalse(res.sawChallenge)
        assertEquals(2, res.items.size)
        assertEquals(2026, res.items[0].year)
        assertEquals(1, res.items[0].difficultyTier)
        assertEquals(2025, res.items[1].year)
        assertEquals(3, res.items[1].difficultyTier)

        // Cloudflare challenge page must be flagged cleanly.
        val cf = "<html><head><title>Just a moment...</title></head><body id=\"cf-browser-verification\">Cloudflare</body></html>"
        val cfRes = MockExamParser.parseChapterStream(java.io.StringReader(cf), ch)
        assertTrue(cfRes.sawChallenge)
        assertTrue(cfRes.items.isEmpty())

        // Compact WebView fallback JSON parser round-trip.
        val json = """
            [
              {"h":"MCQ (Single Correct Answer) 1 question","u":"/past-years/jee/question/js-q-333333333333","t":"Simple formula JEE Main 2026","im":false,"tb":false,"kx":0},
              {"h":"Numerical 1 question","u":"/past-years/jee/question/js-n-444444444444","t":"Find x JEE Main 2025","im":true,"tb":false,"kx":4}
            ]
        """.trimIndent()
        val fromJson = MockExamParser.parseExtractedLinksJson(json, ch)
        assertEquals(2, fromJson.size)
        assertEquals(QuestionKind.SINGLE_MCQ, fromJson[0].kind)
        assertEquals(QuestionKind.NUMERICAL, fromJson[1].kind)
    }

    @Test
    fun difficultyLevelsFilterAndMixAndPersistInCacheV2() {
        val ch = MockSyllabus.JEE_MAIN_CHAPTERS.first { it.slug == "electrostatics" }
        val poolList = (1..30).map { i ->
            val tier = when {
                i <= 10 -> 1
                i <= 20 -> 2
                else -> 3
            }
            IndexedPyq(
                id = "d$i",
                url = "https://questions.examside.com/past-years/jee/question/d-$i-abcdefghij$i",
                kind = QuestionKind.SINGLE_MCQ,
                subject = JeeSubject.PHYSICS,
                chapterSlug = ch.slug,
                chapterTitle = ch.title,
                examLabel = "JEE Main 2025",
                year = 2025,
                difficultyTier = tier,
            )
        }
        val baseCfg = MockConfig(
            exam = JeeExam.MAIN,
            pattern = ExamPatterns.JEE_MAIN_2026,
            mode = MockSourceMode.CUSTOM_CHAPTERS,
            selectedChapterKeys = setOf(ch.key),
            useCustomCounts = true,
            customSinglePerSubject = 10,
            customNumericalPerSubject = 0,
            customDurationMinutes = 25,
        )

        val (easyQs, easyWarn) = MockExamEngine.assembleCustomPaper(baseCfg.copy(difficulty = DifficultyLevel.EASY), listOf(ch), mapOf(ch.key to poolList), emptySet(), Random(1))
        assertEquals(10, easyQs.size)
        assertTrue(easyQs.all { it.difficultyTier == 1 })
        assertTrue(easyWarn.isEmpty())

        val (hardQs, hardWarn) = MockExamEngine.assembleCustomPaper(baseCfg.copy(difficulty = DifficultyLevel.HARD), listOf(ch), mapOf(ch.key to poolList), emptySet(), Random(2))
        assertEquals(10, hardQs.size)
        assertTrue(hardQs.all { it.difficultyTier == 3 })
        assertTrue(hardWarn.isEmpty())

        val (normalQs, normalWarn) = MockExamEngine.assembleCustomPaper(baseCfg.copy(difficulty = DifficultyLevel.NORMAL), listOf(ch), mapOf(ch.key to poolList), emptySet(), Random(3))
        assertEquals(10, normalQs.size)
        assertEquals(3, normalQs.count { it.difficultyTier == 1 })
        assertEquals(5, normalQs.count { it.difficultyTier == 2 })
        assertEquals(2, normalQs.count { it.difficultyTier == 3 })
        assertTrue(normalWarn.isEmpty())

        // Index cache v2 preserves difficultyTier and rejects stale v1 entries.
        val encoded = MockExamParser.encodeIndexCache(1000L, poolList.take(3))
        val decoded = MockExamParser.decodeIndexCache(encoded, 2000L, 60_000L)
        assertNotNull(decoded)
        assertEquals(listOf(1, 1, 1), decoded!!.map { it.difficultyTier })
        assertNull(MockExamParser.decodeIndexCache("""{"v":1,"fetchedAtMs":1000,"items":[]}""", 2000L, 60_000L))

        // Attempt difficulty + byDifficulty analytics round-trip.
        val graded = normalQs.mapIndexed { idx, q ->
            q.copy(
                answerKey = AnswerKey.Options(setOf("A")),
                response = UserResponse(setOf(if (idx % 2 == 0) "A" else "B")),
                visited = true,
            )
        }
        val att = MockAttempt(
            attemptId = "diff-rt", title = MockExamEngine.defaultTitle(baseCfg.copy(difficulty = DifficultyLevel.HARD)),
            exam = JeeExam.MAIN, patternId = ExamPatterns.JEE_MAIN_2026.id, patternTitle = "Main",
            createdAtMs = 1L, submittedAtMs = 2L, durationSeconds = 1500, remainingSeconds = 200,
            hideMetaDuringTest = true, phase = AttemptPhase.SUBMITTED, currentIndex = 0,
            questions = graded, difficulty = DifficultyLevel.HARD,
        )
        assertTrue("Hard" in att.title)
        val decAtt = MockExamParser.decodeAttempt(MockExamParser.encodeAttempt(att))!!
        assertEquals(DifficultyLevel.HARD, decAtt.difficulty)
        val analytics = MockExamAnalytics.analyze(decAtt, emptyList())
        assertEquals(listOf("Easy", "Medium", "Hard"), analytics.byDifficulty.map { it.label })
    }

    @Test
    fun mistakeDrillAndSummaryExportWork() {
        val ch = MockSyllabus.chaptersFor(JeeExam.MAIN).first { it.subject == JeeSubject.PHYSICS }
        fun mkQ(idx: Int, ans: String, picked: String?): MockQuestion = MockQuestion(
            number = idx,
            subject = JeeSubject.PHYSICS,
            sectionIndex = 0,
            sectionCode = "A",
            sectionTitle = "MCQ",
            kind = QuestionKind.SINGLE_MCQ,
            maxAttemptInSection = 5,
            marking = MarkingScheme(full = 4, wrong = -1),
            id = "mq$idx",
            url = "https://questions.examside.com/past-years/jee/question/q$idx",
            chapterSlug = ch.slug,
            chapterTitle = ch.title,
            examLabel = "JEE Main 2025",
            year = 2025,
            answerKey = AnswerKey.Options(setOf(ans)),
            visited = true,
            markedForReview = idx == 2,
            response = if (picked != null) UserResponse(setOf(picked)) else UserResponse(),
            spentSeconds = 60,
            difficultyTier = ((idx - 1) % 3) + 1,
        )
        val qs = listOf(
            mkQ(1, "A", "A"), // correct
            mkQ(2, "B", "C"), // wrong
            mkQ(3, "D", null), // skipped
            mkQ(4, "A", "D"), // wrong
        )
        val source = MockAttempt(
            attemptId = "src-1",
            title = "Main Mock 1",
            exam = JeeExam.MAIN,
            patternId = ExamPatterns.JEE_MAIN_2026.id,
            patternTitle = "Main",
            createdAtMs = 100L,
            submittedAtMs = 200L,
            durationSeconds = 1800,
            remainingSeconds = 100,
            hideMetaDuringTest = true,
            phase = AttemptPhase.SUBMITTED,
            currentIndex = 3,
            questions = qs,
            difficulty = DifficultyLevel.MEDIUM,
        )

        val drill = MockExamEngine.buildMistakeAttempt(source, "drill-1", 500L)
        assertNotNull(drill)
        assertEquals("Mistakes · Main Mock 1", drill!!.title)
        assertEquals(listOf("mq2", "mq4"), drill.questions.map { it.id })
        assertEquals(listOf(1, 2), drill.questions.map { it.number })
        assertEquals(listOf(2, 2), drill.questions.map { it.maxAttemptInSection })
        assertTrue(drill.questions.all { !it.visited && !it.markedForReview && !it.isAnswered && it.spentSeconds == 0 })
        assertEquals(AttemptPhase.INSTRUCTIONS, drill.phase)
        assertTrue(drill.durationSeconds >= 300)

        // Include skipped picks wrong + skipped.
        val withSkipped = MockExamEngine.buildMistakeAttempt(source, "drill-2", 600L, includeSkipped = true)!!
        assertEquals(listOf("mq2", "mq3", "mq4"), withSkipped.questions.map { it.id })

        // No duplicate prefix when drilling a mistake drill, and null when zero wrong.
        val nested = MockExamEngine.buildMistakeAttempt(
            drill.copy(
                phase = AttemptPhase.SUBMITTED,
                questions = drill.questions.map { it.copy(response = UserResponse(setOf("A"))) },
            ),
            "drill-3",
            700L,
        )!!
        assertEquals("Mistakes · Main Mock 1", nested.title)
        val perfect = source.copy(questions = listOf(mkQ(1, "A", "A")))
        assertNull(MockExamEngine.buildMistakeAttempt(perfect, "drill-none", 800L))

        // Summary text contains key metrics, subjects, difficulty, and wrong URLs only.
        val analytics = MockExamAnalytics.analyze(source, emptyList())
        val text = MockExamAnalytics.formatSummaryText(analytics)
        assertTrue("Main Mock 1" in text)
        assertTrue("Medium" in text)
        assertTrue("Physics" in text)
        assertTrue("Difficulty:" in text)
        assertTrue("https://questions.examside.com/past-years/jee/question/q2" in text)
        assertTrue("https://questions.examside.com/past-years/jee/question/q4" in text)
        assertFalse("https://questions.examside.com/past-years/jee/question/q1" in text)
        assertFalse("https://questions.examside.com/past-years/jee/question/q3" in text)
    }

    @Test
    fun assembleFullSyllabusWithLargeBucketsNeverViolatesSortContract() {
        // TimSort switches to merge runs at >= 32 items; previously sorting buckets with
        // rng.nextDouble() inside sortByDescending threw IllegalArgumentException
        // ("Comparison method violates its general contract!") on full-syllabus mocks.
        for (exam in JeeExam.entries) {
            val catalog = MockSyllabus.chaptersFor(exam, includeOutOfSyllabus = false)
            val selected = MockSyllabus.chooseChaptersToFetch(catalog, 10, SamplingMode.WEIGHTED, Random(7))
            val kinds = if (exam == JeeExam.MAIN) {
                listOf(QuestionKind.SINGLE_MCQ, QuestionKind.SINGLE_MCQ, QuestionKind.SINGLE_MCQ, QuestionKind.NUMERICAL)
            } else {
                listOf(QuestionKind.SINGLE_MCQ, QuestionKind.MULTI_MCQ, QuestionKind.NUMERICAL, QuestionKind.MATCH_LIST)
            }
            val pool = selected.associate { ch ->
                ch.key to (1..120).map { i ->
                    IndexedPyq(
                        id = "${ch.subject.shortLabel}_${ch.slug}_$i",
                        url = "https://questions.examside.com/past-years/jee/question/${ch.slug}-$i-abcdefghij",
                        kind = kinds[i % kinds.size],
                        subject = ch.subject,
                        chapterSlug = ch.slug,
                        chapterTitle = ch.title,
                        examLabel = "${exam.label} ${2020 + (i % 7)}",
                        year = 2020 + (i % 7),
                        difficultyTier = (i % 3) + 1,
                    )
                }
            }
            val pattern = ExamPatterns.defaultFor(exam)
            for (seed in 0 until 15) {
                for (sampling in SamplingMode.entries) {
                    val difficulty = DifficultyLevel.entries[(seed + sampling.ordinal) % DifficultyLevel.entries.size]
                    val cfg = MockConfig(
                        exam = exam,
                        pattern = pattern,
                        mode = MockSourceMode.FULL_SYLLABUS,
                        yearFilter = YearFilter.ALL,
                        samplingMode = sampling,
                        difficulty = difficulty,
                    )
                    val (questions, _) = MockExamEngine.assembleCustomPaper(cfg, selected, pool, emptySet(), Random(seed))
                    assertEquals(pattern.totalQuestions, questions.size)
                    assertEquals(questions.size, questions.map { it.id }.toSet().size)
                }
            }
        }
    }

    @Test
    fun fullSyllabusIgnoresStaleCustomCountsAndMatchesJeeMain20Plus5Pattern() {
        val chapters = MockSyllabus.chaptersFor(JeeExam.MAIN, includeOutOfSyllabus = false)
        val chosen = MockSyllabus.chooseChaptersToFetch(chapters, 4, SamplingMode.WEIGHTED, Random(7))
        // 4 single + 2 match per chapter = 16 single + 8 match per subject, so filling 20 MCQs
        // strictly verifies JEE Main Sec A accepts MATCH_LIST PYQs as single-correct MCQs.
        val pool = chosen.associate { ch ->
            ch.key to (1..10).map { i ->
                val kind = when {
                    i <= 4 -> QuestionKind.SINGLE_MCQ
                    i <= 6 -> QuestionKind.MATCH_LIST
                    else -> QuestionKind.NUMERICAL
                }
                IndexedPyq(
                    id = "${ch.slug}_$i",
                    url = "https://questions.examside.com/past-years/jee/question/${ch.slug}-$i",
                    kind = kind,
                    subject = ch.subject,
                    chapterSlug = ch.slug,
                    chapterTitle = ch.title,
                    examLabel = "JEE Main 2025",
                    year = 2025,
                    difficultyTier = (i % 3) + 1,
                )
            }
        }

        // Simulate stale custom-drill config (10 MCQ + 5 Numerical per subject = 45 Q, 110 min).
        val staleFullCfg = MockConfig(
            exam = JeeExam.MAIN,
            pattern = ExamPatterns.JEE_MAIN_2026,
            mode = MockSourceMode.FULL_SYLLABUS,
            useCustomCounts = true,
            customSinglePerSubject = 10,
            customNumericalPerSubject = 5,
            customDurationMinutes = 110,
        )
        val sections = MockExamEngine.resolveSections(staleFullCfg)
        assertEquals(2, sections.size)
        assertEquals(20, sections[0].count)
        assertEquals(QuestionKind.SINGLE_MCQ, sections[0].kind)
        assertEquals(5, sections[1].count)
        assertEquals(QuestionKind.NUMERICAL, sections[1].kind)
        assertEquals(180, MockExamEngine.resolveDurationMinutes(staleFullCfg, 75))

        val (questions, warnings) = MockExamEngine.assembleCustomPaper(staleFullCfg, chosen, pool, emptySet(), Random(7))
        assertEquals(75, questions.size)
        assertTrue(warnings.isEmpty())
        for (subj in JeeSubject.entries) {
            val subjQs = questions.filter { it.subject == subj }
            assertEquals(25, subjQs.size)
            assertEquals(20, subjQs.count { it.kind == QuestionKind.SINGLE_MCQ })
            assertEquals(5, subjQs.count { it.kind == QuestionKind.NUMERICAL })
        }

        // Custom-chapter mode continues to honor custom counts and duration.
        val customCfg = staleFullCfg.copy(mode = MockSourceMode.CUSTOM_CHAPTERS)
        val customSections = MockExamEngine.resolveSections(customCfg)
        assertEquals(10, customSections[0].count)
        assertEquals(5, customSections[1].count)
        assertEquals(110, MockExamEngine.resolveDurationMinutes(customCfg, 45))
    }

    @Test
    fun formatMarksCoversEveryReviewOutcomeAndThemeDefaultsToExamSide() {
        val q = MockQuestion(
            number = 1,
            subject = JeeSubject.PHYSICS,
            sectionIndex = 0,
            sectionCode = "Sec A",
            sectionTitle = "Single Correct MCQ",
            kind = QuestionKind.SINGLE_MCQ,
            maxAttemptInSection = 20,
            marking = MarkingScheme.MAIN_STANDARD,
            id = "q-fmt",
            url = "https://questions.examside.com/past-years/jee/question/sample-abcdefghijkl",
            chapterSlug = "kinematics",
            chapterTitle = "Kinematics",
            examLabel = "JEE Main 2026",
            year = 2026,
        )
        assertEquals("+4", MockExamEngine.formatMarksCompact(QuestionScore(0, q, GradeOutcome.CORRECT, 4, 4)))
        assertEquals("+4 marks gained", MockExamEngine.formatMarksDetail(QuestionScore(0, q, GradeOutcome.CORRECT, 4, 4)))
        assertEquals("+1 mark gained", MockExamEngine.formatMarksDetail(QuestionScore(0, q, GradeOutcome.CORRECT, 1, 1)))
        assertEquals("+2", MockExamEngine.formatMarksCompact(QuestionScore(0, q, GradeOutcome.PARTIAL, 2, 4)))
        assertEquals("+2/4 partial", MockExamEngine.formatMarksDetail(QuestionScore(0, q, GradeOutcome.PARTIAL, 2, 4)))
        assertEquals("−1", MockExamEngine.formatMarksCompact(QuestionScore(0, q, GradeOutcome.WRONG, -1, 4)))
        assertEquals("−1 mark lost", MockExamEngine.formatMarksDetail(QuestionScore(0, q, GradeOutcome.WRONG, -1, 4)))
        assertEquals("−2 marks lost", MockExamEngine.formatMarksDetail(QuestionScore(0, q, GradeOutcome.WRONG, -2, 4)))
        assertEquals("0", MockExamEngine.formatMarksCompact(QuestionScore(0, q, GradeOutcome.WRONG, 0, 4)))
        assertEquals("0 marks (no negative)", MockExamEngine.formatMarksDetail(QuestionScore(0, q, GradeOutcome.WRONG, 0, 4)))
        assertEquals("0", MockExamEngine.formatMarksCompact(QuestionScore(0, q, GradeOutcome.UNATTEMPTED, 0, 4)))
        assertEquals("0 marks (skipped)", MockExamEngine.formatMarksDetail(QuestionScore(0, q, GradeOutcome.UNATTEMPTED, 0, 4)))
        assertEquals("?", MockExamEngine.formatMarksCompact(QuestionScore(0, q, GradeOutcome.PENDING_KEY, 0, 4)))
        assertEquals("Key pending", MockExamEngine.formatMarksDetail(QuestionScore(0, q, GradeOutcome.PENDING_KEY, 0, 4)))

        assertEquals(MockThemeStyle.EXAMSIDE, MockThemeStyle.fromId(null))
        assertEquals(MockThemeStyle.EXAMSIDE, MockThemeStyle.fromId("unknown"))
        assertEquals(MockThemeStyle.EXAMSIDE, MockThemeStyle.fromId("examside"))
        assertEquals(MockThemeStyle.APP, MockThemeStyle.fromId("app"))
    }

    @Test
    fun allEightMockThemesRoundTripAndCycle() {
        val entries = MockThemeStyle.entries
        assertEquals(8, entries.size)
        assertEquals(entries.size, entries.map { it.id }.toSet().size)
        for (style in entries) {
            assertEquals(style, MockThemeStyle.fromId(style.id))
        }
        var cur = entries.first()
        repeat(entries.size) { cur = cur.next() }
        assertEquals(entries.first(), cur)
        assertEquals(MockWebTint.SEPIA, MockThemeStyle.PAPER_SEPIA.webTint)
        assertEquals(MockWebTint.HIGH_CONTRAST, MockThemeStyle.HIGH_CONTRAST.webTint)
        assertEquals(MockWebTint.NONE, MockThemeStyle.EXAMSIDE.webTint)
    }

    @Test
    fun integrityLedgerHashChainTamperAndCadenceDetection() {
        val attemptId = "att-shield-1"
        val ledger = IntegrityLedger(attemptId)
        val t0 = 1_700_000_000_000L
        assertNotNull(ledger.record(IntegrityEventKind.SESSION_STARTED, t0, 0, questionNumber = 1))
        val clean = ledger.snapshot()
        assertEquals(IntegrityStatus.VERIFIED, clean.status)
        assertEquals(100, clean.score)
        assertTrue(IntegrityLedger.verifyChain(attemptId, clean))

        // Cooldown suppresses duplicate copy events inside the window
        assertNotNull(ledger.record(IntegrityEventKind.COPY_ATTEMPT, t0 + 1_000L, 1, "copy", 1, cooldownMs = 2_000L))
        assertNull(ledger.record(IntegrityEventKind.COPY_ATTEMPT, t0 + 1_500L, 1, "copy", 1, cooldownMs = 2_000L))

        // Returning to a question already viewed >= 3s earlier is exempt from fast-dwell flagging
        val revisited = ledger.recordAnswerSaved(t0 + 2_000L, 2, 2, questionShownAtMs = t0 + 1_700L, priorSpentSeconds = 5)
        assertFalse(revisited.flaggedFast)
        assertFalse(revisited.requireHumanCheck)

        // Rapid-fire blind burst triggers human check on the 3rd consecutive fast answer
        val f1 = ledger.recordAnswerSaved(t0 + 3_000L, 3, 3, questionShownAtMs = t0 + 2_600L, priorSpentSeconds = 0)
        val f2 = ledger.recordAnswerSaved(t0 + 3_700L, 3, 4, questionShownAtMs = t0 + 3_300L, priorSpentSeconds = 0)
        val f3 = ledger.recordAnswerSaved(t0 + 4_400L, 4, 5, questionShownAtMs = t0 + 4_000L, priorSpentSeconds = 0)
        assertTrue(!f1.flaggedFast && !f1.requireHumanCheck)
        assertTrue(f2.flaggedFast && !f2.requireHumanCheck)
        assertTrue(f3.flaggedFast && f3.requireHumanCheck)

        // Critical synthetic touch + focus loss moves status out of VERIFIED
        ledger.record(IntegrityEventKind.SYNTHETIC_TOUCH, t0 + 5_000L, 5, questionNumber = 5)
        ledger.record(IntegrityEventKind.APP_SWITCH, t0 + 6_000L, 6, questionNumber = 5)
        val snap = ledger.snapshot()
        assertEquals(1, snap.blockedTouches)
        assertEquals(1, snap.focusLosses)
        assertTrue(snap.score < 80)
        assertTrue(IntegrityLedger.verifyChain(attemptId, snap))

        // Tampering with any event detail invalidates the SHA-256 chain
        val tampered = snap.copy(
            events = snap.events.mapIndexed { i, ev -> if (i == 1) ev.copy(detail = "edited") else ev },
        )
        assertFalse(IntegrityLedger.verifyChain(attemptId, tampered))
        assertFalse(IntegrityLedger.verifyChain("wrong-attempt-id", snap))

        // Uniform robotic intervals trigger robotic cadence detection
        val botLedger = IntegrityLedger("att-bot")
        var triggeredRobotic = false
        for (i in 0..8) {
            val now = t0 + (i * 5_000L)
            val res = botLedger.recordAnswerSaved(now, i * 5, i + 1, questionShownAtMs = now - 4_200L, priorSpentSeconds = 0)
            if (res.flaggedRobotic && res.requireHumanCheck) triggeredRobotic = true
        }
        assertTrue("Expected identical 5000ms intervals to be flagged as robotic", triggeredRobotic)

        // Human challenge always produces 4 unique choices including the exact sum
        val ch = HumanChallenge.generate("seed-1", "Burst detected", nonce = 42L)
        assertEquals(4, ch.choices.size)
        assertEquals(4, ch.choices.toSet().size)
        assertEquals(ch.left + ch.right, ch.correctAnswer)
        assertTrue(ch.correctAnswer in ch.choices)
    }

    @Test
    fun mockAttemptJsonV3RoundTripsIntegrityAndReadsV2WithoutIntegrity() {
        val ledger = IntegrityLedger("att-json-v3")
        ledger.record(IntegrityEventKind.SESSION_STARTED, 1_700_000_000_000L, 0, questionNumber = 1)
        ledger.record(IntegrityEventKind.OBSCURED_TOUCH, 1_700_000_005_000L, 5, "overlay", questionNumber = 1)
        val report = ledger.snapshot()

        val q = MockQuestion(
            number = 1,
            sectionIndex = 0,
            sectionCode = "PHY-A",
            sectionTitle = "Section A",
            subject = JeeSubject.PHYSICS,
            kind = QuestionKind.SINGLE_MCQ,
            maxAttemptInSection = 20,
            marking = MarkingScheme.MAIN_STANDARD,
            id = "q-1",
            url = "https://questions.examside.com/past-years/jee/question/sample-abcdefghijkl",
            chapterSlug = "kinematics",
            chapterTitle = "Kinematics",
            examLabel = "JEE Main 2026",
            year = 2026,
        )
        val attempt = MockAttempt(
            attemptId = "att-json-v3",
            title = "Shield Test",
            exam = JeeExam.MAIN,
            patternId = ExamPatterns.JEE_MAIN_2026.id,
            patternTitle = ExamPatterns.JEE_MAIN_2026.title,
            createdAtMs = 1_700_000_000_000L,
            submittedAtMs = 1_700_000_100_000L,
            durationSeconds = 10800,
            remainingSeconds = 10700,
            hideMetaDuringTest = true,
            phase = AttemptPhase.SUBMITTED,
            currentIndex = 0,
            questions = listOf(q),
            integrity = report,
        )
        val encoded = MockExamParser.encodeAttempt(attempt)
        assertEquals(3, encoded.getInt("v"))
        val decoded = MockExamParser.decodeAttempt(encoded)
        assertNotNull(decoded)
        assertEquals(report.score, decoded!!.integrity.score)
        assertEquals(report.chainHead, decoded.integrity.chainHead)
        assertEquals(report.blockedTouches, decoded.integrity.blockedTouches)
        assertTrue(IntegrityLedger.verifyChain(decoded.attemptId, decoded.integrity))

        // Simulate legacy v2 JSON without integrity object
        encoded.put("v", 2)
        encoded.remove("integrity")
        val legacy = MockExamParser.decodeAttempt(encoded)
        assertNotNull(legacy)
        assertFalse(legacy!!.integrity.isRecorded)
    }

    @Test
    fun parserStopsAtTrailingQuestionBoundariesWithoutFalseCutOnProseInteger() {
        val html = """
            <html><body>
            <div>JEE Main 2025 (Online) 22nd January Evening Shift</div>
            <div>Numerical+4−1</div>
            <p>Find the smallest positive integer such that the numerical value satisfies the equation.</p>
            <h2>Answer</h2><p>Correct answer is 64</p>
            <div>Free chapter test</div>
            <div>JEE Main 2024 (Online) 9th April Evening Shift</div>
            <div>Integer</div>
            <h2>Answer</h2><p>Correct answer is 999</p>
            </body></html>
        """.trimIndent()
        val meta = MockExamParser.extractFirstQuestionFromHtml(html, QuestionKind.NUMERICAL)
        assertEquals(QuestionKind.NUMERICAL, meta.kind)
        val numKey = meta.answerKey as? AnswerKey.Numerical
        assertNotNull("Expected Q1 numerical key 64", numKey)
        assertEquals(64.0, numKey!!.min, 1e-6)
    }

    @Test
    fun parserStopsAtTrailingMatchListAndColumnBoundaries() {
        val html = """
            <html><body>
            <div>JEE Main 2025 (Online) 22nd January Morning Shift</div>
            <div>MCQ (Single Correct Answer)+4−1</div>
            <p>Select the correct statement.</p>
            <h2>Explanation</h2><p>Therefore the correct answer is (B).</p>
            <div>Match List</div>
            <p>Match the Column below. Correct answer is (D).</p>
            <h2>Explanation</h2><p>Correct answer is (D).</p>
            </body></html>
        """.trimIndent()
        val meta = MockExamParser.extractFirstQuestionFromHtml(html, QuestionKind.SINGLE_MCQ)
        assertEquals(QuestionKind.SINGLE_MCQ, meta.kind)
        assertEquals(AnswerKey.Options(setOf("B")), meta.answerKey)

        val matchHtml = """
            <html><body>
            <div>JEE Advanced 2024 Paper 1</div>
            <div>Match the Column+4−1</div>
            <p>Match entries in List I and List II.</p>
            <h2>Answer</h2><p>Correct answer is (A)</p>
            <h2>Explanation</h2><p>Row-by-row matching gives (A).</p>
            <div>Match the Column</div>
            <h2>Answer</h2><p>Correct answer is (C)</p>
            </body></html>
        """.trimIndent()
        val matchMeta = MockExamParser.extractFirstQuestionFromHtml(matchHtml, QuestionKind.MATCH_LIST)
        assertEquals(QuestionKind.MATCH_LIST, matchMeta.kind)
        assertEquals(AnswerKey.Options(setOf("A")), matchMeta.answerKey)
    }

    @Test
    fun examShieldDisplayAndAccessibilityHeuristicsAvoidFalsePositives() {
        assertFalse(MockExamSecurityProbe.isCaptureDisplayName(null))
        assertFalse(MockExamSecurityProbe.isCaptureDisplayName(""))
        assertFalse(MockExamSecurityProbe.isCaptureDisplayName("Built-in Screen"))
        assertFalse(MockExamSecurityProbe.isCaptureDisplayName("ZUI Internal Panel"))
        assertTrue(MockExamSecurityProbe.isCaptureDisplayName("scrcpy"))
        assertTrue(MockExamSecurityProbe.isCaptureDisplayName("Chromecast Living Room"))
        assertTrue(MockExamSecurityProbe.isCaptureDisplayName("ScreenRecord_01"))
        assertTrue(MockExamSecurityProbe.isCaptureDisplayName("HDMI-1"))
        assertTrue(MockExamSecurityProbe.isCaptureDisplayName("my_virtual_display"))

        // Default and inactive displays are never flagged.
        assertFalse(MockExamSecurityProbe.shouldFlagDisplay(isDefault = true, isActiveState = true, isPresentation = true, isPrivate = false, isSecure = false, name = "scrcpy"))
        assertFalse(MockExamSecurityProbe.shouldFlagDisplay(isDefault = false, isActiveState = false, isPresentation = true, isPrivate = false, isSecure = false, name = "scrcpy"))
        // FLAG_PRIVATE is evaluated before !FLAG_SECURE so OEM/GMS internal private displays don't block.
        assertFalse(MockExamSecurityProbe.shouldFlagDisplay(isDefault = false, isActiveState = true, isPresentation = false, isPrivate = true, isSecure = false, name = "ZUI Overlay"))
        assertFalse(MockExamSecurityProbe.shouldFlagDisplay(isDefault = false, isActiveState = true, isPresentation = false, isPrivate = true, isSecure = false, name = null))
        assertTrue(MockExamSecurityProbe.shouldFlagDisplay(isDefault = false, isActiveState = true, isPresentation = false, isPrivate = true, isSecure = true, name = "scrcpy-mirror"))
        // Public displays still flag on presentation or non-secure.
        assertTrue(MockExamSecurityProbe.shouldFlagDisplay(isDefault = false, isActiveState = true, isPresentation = true, isPrivate = false, isSecure = true, name = "External"))
        assertTrue(MockExamSecurityProbe.shouldFlagDisplay(isDefault = false, isActiveState = true, isPresentation = false, isPrivate = false, isSecure = false, name = "External"))
        assertFalse(MockExamSecurityProbe.shouldFlagDisplay(isDefault = false, isActiveState = true, isPresentation = false, isPrivate = false, isSecure = true, name = "Secure Display"))

        // System apps and capability-free services are always allowed.
        assertEquals(
            AccessibilityVerdict.ALLOW,
            MockExamSecurityProbe.classifyAccessibilityService(34, isSystem = true, isDeclaredTool = false, packageName = "com.oem.sys", canGestures = true, canRead = true, canScreenshot = true),
        )
        assertEquals(
            AccessibilityVerdict.ALLOW,
            MockExamSecurityProbe.classifyAccessibilityService(34, isSystem = false, isDeclaredTool = false, packageName = "com.example.idle", canGestures = false, canRead = false, canScreenshot = false),
        )
        // Known assistive packages (e.g. TalkBack) warn instead of blocking even on API < 31.
        assertEquals(
            AccessibilityVerdict.ALLOW,
            MockExamSecurityProbe.classifyAccessibilityService(30, isSystem = false, isDeclaredTool = false, packageName = "com.google.android.marvin.talkback", canGestures = false, canRead = true, canScreenshot = false),
        )
        assertEquals(
            AccessibilityVerdict.WARN,
            MockExamSecurityProbe.classifyAccessibilityService(30, isSystem = false, isDeclaredTool = false, packageName = "com.google.android.marvin.talkback", canGestures = true, canRead = true, canScreenshot = false),
        )
        // Android 12+ (API 31+) honors isAccessibilityTool.
        assertEquals(
            AccessibilityVerdict.BLOCK,
            MockExamSecurityProbe.classifyAccessibilityService(31, isSystem = false, isDeclaredTool = false, packageName = "com.bot.clicker", canGestures = false, canRead = true, canScreenshot = false),
        )
        assertEquals(
            AccessibilityVerdict.ALLOW,
            MockExamSecurityProbe.classifyAccessibilityService(34, isSystem = false, isDeclaredTool = true, packageName = "com.example.reader", canGestures = false, canRead = true, canScreenshot = false),
        )
        assertEquals(
            AccessibilityVerdict.WARN,
            MockExamSecurityProbe.classifyAccessibilityService(34, isSystem = false, isDeclaredTool = true, packageName = "com.example.switch", canGestures = true, canRead = true, canScreenshot = false),
        )
        // Android 8–11 (API < 31) blocks gesture/screenshot capable apps, warns read-only helpers.
        assertEquals(
            AccessibilityVerdict.WARN,
            MockExamSecurityProbe.classifyAccessibilityService(29, isSystem = false, isDeclaredTool = false, packageName = "com.example.autofill", canGestures = false, canRead = true, canScreenshot = false),
        )
        assertEquals(
            AccessibilityVerdict.BLOCK,
            MockExamSecurityProbe.classifyAccessibilityService(29, isSystem = false, isDeclaredTool = false, packageName = "com.bot.clicker", canGestures = true, canRead = false, canScreenshot = false),
        )
        assertEquals(
            AccessibilityVerdict.BLOCK,
            MockExamSecurityProbe.classifyAccessibilityService(30, isSystem = false, isDeclaredTool = false, packageName = "com.bot.snap", canGestures = false, canRead = false, canScreenshot = true),
        )
    }

    @Test
    fun examModeJsMaintainsStrictEs5AndNoBodyFallbackInvariants() {
        assertTrue(EXAM_MODE_JS.isNotBlank())
        assertTrue(
            "EXAM_MODE_JS_PART1 must stay comfortably below the 65,535-byte JVM CONSTANT_Utf8 limit",
            EXAM_MODE_JS_PART1.toByteArray(Charsets.UTF_8).size < 55_000,
        )
        assertTrue(
            "EXAM_MODE_JS_PART2 must stay comfortably below the 65,535-byte JVM CONSTANT_Utf8 limit",
            EXAM_MODE_JS_PART2.toByteArray(Charsets.UTF_8).size < 55_000,
        )
        assertFalse("EXAM_MODE_JS must not fall back to document.body", EXAM_MODE_JS.contains("card || document.body"))
        assertFalse("EXAM_MODE_JS must not contain template backticks", EXAM_MODE_JS.contains('`'))
        assertTrue("EXAM_MODE_JS must install a MutationObserver", EXAM_MODE_JS.contains("MutationObserver"))
        assertTrue("EXAM_MODE_JS must enforce data-np-hide marker", EXAM_MODE_JS.contains("data-np-hide"))
        assertTrue("EXAM_MODE_JS must hide Check Answer and non-option actions during live tests", EXAM_MODE_JS.contains("spoilerActionRe"))
        assertTrue("EXAM_MODE_JS must bind inline options via data-np-opt and report boundOptions", EXAM_MODE_JS.contains("data-np-opt") && EXAM_MODE_JS.contains("boundOptions"))
        assertTrue("EXAM_MODE_JS must expose __npSetSelected and call onOptionToggle", EXAM_MODE_JS.contains("__npSetSelected") && EXAM_MODE_JS.contains("onOptionToggle"))
        assertTrue("EXAM_MODE_JS must use GPU-composited option transitions and containment", EXAM_MODE_JS.contains("contain: layout style paint") && EXAM_MODE_JS.contains("data-np-badge") && EXAM_MODE_JS.contains("prefers-reduced-motion"))
        assertFalse("EXAM_MODE_JS must avoid 520px ripple keyframes and offsetWidth forced reflows", EXAM_MODE_JS.contains("npOptRip") || EXAM_MODE_JS.contains("offsetWidth"))
        assertTrue("EXAM_MODE_JS must expose __npSetReview and __npScrollToSolution", EXAM_MODE_JS.contains("__npSetReview") && EXAM_MODE_JS.contains("__npScrollToSolution"))
        assertTrue("EXAM_MODE_JS must support option elimination via data-np-elim-btn and onOptionEliminate", EXAM_MODE_JS.contains("data-np-elim-btn") && EXAM_MODE_JS.contains("onOptionEliminate"))
        assertTrue("EXAM_MODE_JS must scope header/footer CSS to top-level chrome", EXAM_MODE_JS.contains("body > header, body > footer"))
        assertTrue("EXAM_MODE_JS must include Tier 3 anchorless fallback and multi_unanchored guard", EXAM_MODE_JS.contains("multi_unanchored"))
        assertTrue("EXAM_MODE_JS must check dom_loading strictly", EXAM_MODE_JS.contains("document.readyState === 'loading'"))
        assertTrue("EXAM_MODE_JS must return result payload synchronously", EXAM_MODE_JS.contains("return resultJson;"))
        assertFalse(
            "EXAM_MODE_JS must avoid Kotlin raw-string template interpolation tokens",
            Regex("""\$[A-Za-z_{]""").containsMatchIn(EXAM_MODE_JS),
        )
    }

    @Test
    fun parseAnswerKeyAndScriptExtractionCoverWideFormats() {
        assertEquals(
            AnswerKey.Options(setOf("A")),
            MockExamParser.parseAnswerKey(QuestionKind.SINGLE_MCQ, emptyList(), "Correct Answer: (a)", ""),
        )
        assertEquals(
            AnswerKey.Options(setOf("B")),
            MockExamParser.parseAnswerKey(QuestionKind.SINGLE_MCQ, emptyList(), "Ans (B)", ""),
        )
        assertEquals(
            AnswerKey.Options(setOf("C")),
            MockExamParser.parseAnswerKey(QuestionKind.SINGLE_MCQ, emptyList(), "Option (3)", ""),
        )
        assertEquals(
            AnswerKey.Options(setOf("B")),
            MockExamParser.parseAnswerKey(
                QuestionKind.SINGLE_MCQ,
                emptyList(),
                "Answer: 42 m/s",
                "",
                optionTexts = mapOf("A" to "A 12 m/s", "B" to "B 42 m/s", "C" to "C 0 m/s", "D" to "D 9 m/s"),
            ),
        )
        assertEquals(
            AnswerKey.Numerical(42.0, 42.0),
            MockExamParser.parseAnswerKey(QuestionKind.NUMERICAL, emptyList(), "Answer 42", ""),
        )
        assertEquals(
            AnswerKey.Numerical(2.4, 2.6),
            MockExamParser.parseAnswerKey(QuestionKind.NUMERICAL, emptyList(), "Answer: between 2.4 and 2.6", ""),
        )
        assertEquals(
            AnswerKey.Numerical(5.0, 5.0),
            MockExamParser.parseAnswerKey(QuestionKind.NUMERICAL, emptyList(), "", "Integrate from 0 to 1. Final answer is 5."),
        )
        assertEquals(
            AnswerKey.Numerical(2.4, 2.6),
            MockExamParser.parseManualNumericalKey("2.4 to 2.6"),
        )
        val nonHeadHtml = """
            <html><body>
              <div>JEE Main 2025 22nd Jan</div>
              <div>MCQ (Single Correct Answer) +4−1</div>
              <div>Answer</div><div>(B)</div>
              <div>Solution</div><div>Using conservation of momentum we obtain B.</div>
            </body></html>
        """.trimIndent()
        val nonHeadMeta = MockExamParser.extractFirstQuestionFromHtml(nonHeadHtml, QuestionKind.SINGLE_MCQ)
        assertEquals(AnswerKey.Options(setOf("B")), nonHeadMeta.answerKey)

        val rscHtml = """
            <html><body>
              <div>JEE Main 2025 22nd Jan</div>
              <div>MCQ (Single Correct Answer) +4−1</div>
              <script>self.__next_f.push([1,"{\"slug\":\"q-alpha-1\",\"correct_option\":\"C\"} /past-years/jee/question/q-beta-2 {\"correct_option\":\"D\"}"])</script>
            </body></html>
        """.trimIndent()
        val rscMeta = MockExamParser.extractFirstQuestionFromHtml(rscHtml, QuestionKind.SINGLE_MCQ, questionId = "q-alpha-1")
        assertEquals(AnswerKey.Options(setOf("C")), rscMeta.answerKey)

        val optObjScript = """{"id":"q-gamma-9","options":[{"identifier":"A","is_correct":false},{"identifier":"D","is_correct":true}]}"""
        assertEquals(
            AnswerKey.Options(setOf("D")),
            MockExamParser.extractAnswerFromScript(optObjScript, "q-gamma-9", QuestionKind.SINGLE_MCQ),
        )
    }
}

