package com.xnotes.ui.mock

import com.xnotes.ui.ExamSideUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.Reader
import java.io.StringReader
import java.net.URI
import java.util.Locale

/**
 * Memory-safe, linear-time `O(n)` streaming HTML scanner and forward-compatible JSON codec for
 * `questions.examside.com` pages.
 *
 * Intentionally avoids `DOT_MATCHES_ALL` / `(.*?)` regexes over whole-page HTML so truncated tags
 * or multi-megabyte Next.js `<script>` chunks can never trigger `StackOverflowError`,
 * catastrophic backtracking, or `OutOfMemoryError` on mobile devices.
 */
object MockExamParser {

    private const val INDEX_CACHE_VERSION = 2
    private const val SCAN_BUFFER_CHARS = 32 * 1024
    private const val MAX_TAG_HEADER_CHARS = 1024
    private const val MAX_HEADING_CHARS = 180
    private const val MAX_LINK_TEXT_CHARS = 900
    private const val MAX_CHALLENGE_SNIFF_CHARS = 16_384
    private const val DEFAULT_MAX_STREAM_CHARS = 3 * 1024 * 1024
    private const val QUESTION_MAX_STREAM_CHARS = 1 * 1024 * 1024

    // Bounded short-string regexes (only ever applied to strings <= 900 chars — never full HTML).
    private val QUESTION_PATH_RE = Regex("""^/past-years/jee/question/([a-z0-9-]+)$""", RegexOption.IGNORE_CASE)
    private val PAPER_SLUG_RE = Regex("""^/past-years/year-wise/jee/(jee-main|jee-advanced)/([a-z0-9-]+)$""", RegexOption.IGNORE_CASE)
    private val MATCH_HINT_RE = Regex("""\bmatch\s+(?:the\s+)?(?:list|column)s?\b""", RegexOption.IGNORE_CASE)
    private val EXAM_LABEL_RE = Regex("""(?:JEE\s+(?:Main|Advanced)|IIT[- ]JEE)\s+(?:19|20)\d{2}[^\n<|]{0,55}""", RegexOption.IGNORE_CASE)
    private val YEAR_RE = Regex("""\b((?:19|20)\d{2})\b""")
    private val DATE_LABEL_RE = Regex("""\b(?:Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)\s+\d{1,2},\s+\d{4}\b""")

    private val BADGE_MARKING_RE = Regex("""\+\s*(\d+)\s*[-−–]\s*(\d+)""")
    private val FIRST_BADGE_RE = Regex(
        """(MCQ\s*\((?:Single|More than One|Multiple|One or More)[^)]*\)|\bSingle\s+Correct(?:\s+MCQ|\s+Answer)?\b|\bMultiple\s+Correct(?:\s+MCQ)?\b|\bOne\s+or\s+More\s+Correct\b|\bNumerical(?:\s+(?:Value|Type))?\b|\bInteger(?:\s+(?:Value|Type))?\b|\bMatch(?:ing)?\s+(?:the\s+)?(?:List|Column|Matrix)(?:\s+MCQ)?\b|\bMatrix\s+Match\b|\bParagraph(?:\s+(?:Based|Type))?\b|\bAssertion[\s\-&]+Reason(?:ing)?\b)\s*(\+\s*\d+\s*[-−–]\s*\d+)?""",
        RegexOption.IGNORE_CASE,
    )
    private val NUM_RANGE_RE = Regex(
        """(?:from\s+|range\s*[:=]?\s*)?([+\-]?\d+(?:\.\d+)?)\s*(?:to|–|—|\s-\s)\s*([+\-]?\d+(?:\.\d+)?)""",
        RegexOption.IGNORE_CASE,
    )
    private val NUM_BETWEEN_RE = Regex(
        """\bbetween\s+([+\-]?\d+(?:\.\d+)?)\s+and\s+([+\-]?\d+(?:\.\d+)?)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val NUM_ANSWER_RE = Regex(
        """(?:(?:correct|final|exact|official)?\s*answer|ans\.?|key)\s*(?:is|=|:|-|−|\s)\s*\(?\s*([+\-]?\d+(?:\.\d+)?)\s*\)?(?!\s*(?:to|–|—))""",
        RegexOption.IGNORE_CASE,
    )
    private val NUM_BARE_RE = Regex("""^\s*\(?\s*([+\-]?\d+(?:\.\d+)?)\s*\)?\s*\.?\s*$""")
    private val LEADING_ANS_HEAD_RE = Regex(
        """^\s*(?:correct|official|final)?\s*(?:answer|ans\.?|key)\s*(?:is|are)?\s*(?::|=|-|−)?\s*""",
        RegexOption.IGNORE_CASE,
    )

    private val OPT_CLAUSE_CAPTURE_RE = Regex(
        """(?:correct\s+(?:options?|answers?|choices?)\s*(?:is\s*\(?are\)?|are|is|:|=|-|\s)|(?:official\s+answer|answer|ans\.?|key)\s*(?:is|:|=|-)|(?:hence|therefore|thus),?\s*(?:the\s+)?(?:correct\s+)?options?\s*(?:is|are|:|=)?)\s*([^\n.;!?]{1,42})""",
        RegexOption.IGNORE_CASE,
    )
    private val OPT_COLONLESS_RE = Regex(
        """\b(?:correct\s+(?:answer|option)|answer|ans\.?)\s*\(\s*([A-Da-d1-4])\s*\)""",
        RegexOption.IGNORE_CASE,
    )
    private val OPT_PAREN_RE = Regex("""\(([A-Da-d])\)""")
    private val OPT_SINGLE_TRAILING_RE = Regex(
        """\b(?:option|choice)\s*\(?([A-Da-d1-4])\)?\s*(?:is\s*(?:the\s*)?correct(?:\s*option)?|only)?\s*\.?\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val OPT_IS_CORRECT_RE = Regex(
        """(?:hence|therefore|thus|so)?,?\s*(?:(?:options?\s*\(?([A-Da-d1-4])\)?|\(([A-Da-d])\))(?:\s*(?:,|and|&)\s*\(?([A-Da-d1-4])\)?)*)\s*(?:is|are)\s*(?:the\s*)?correct""",
        RegexOption.IGNORE_CASE,
    )
    private val OPT_TOKEN_LIST_RE = Regex("""^(?:\s*(?:options?|choices?|only|and|,|&|/|\(|\)|\b[A-Da-d]\b)\s*)+$""", RegexOption.IGNORE_CASE)
    private val OPT_DIGIT_LIST_RE = Regex("""^\s*(?:options?|choices?)?\s*\(?\s*([1-4])\s*\)?(?:\s*(?:,|and|&)\s*\(?\s*([1-4])\s*\)?)*\s*$""", RegexOption.IGNORE_CASE)
    private val OPT_LETTER_RE = Regex("""\b([A-Da-d])\b""")
    private val OPT_DIGIT_RE = Regex("""\b([1-4])\b""")
    private val OPT_FILLER_RE = Regex("""\b(options?|choices?|only|and)\b""", RegexOption.IGNORE_CASE)
    private val INLINE_ANS_LINE_RE = Regex("""^\s*(?:correct\s+answer|official\s+answer|answer|ans\.?)\s*(?::|=|−|-|\s|$)""", RegexOption.IGNORE_CASE)
    private val INLINE_EXP_LINE_RE = Regex("""^\s*(?:explanation|detailed\s+solution|solution|hint)\s*(?::|=|-|$)""", RegexOption.IGNORE_CASE)
    private val NEXT_Q_URL_RE = Regex("""/past-years/[a-z0-9-]+/question/[a-zA-Z0-9_-]{4,}""")
    private val NEXT_ANS_FIELD_RE = Regex(
        """(?i)\\?"(?:correct_options?|correctOptions?|correct_answers?|correctAnswers?|correct_ans|answer_key|answerKey|official_answer|officialAnswer)\\?"\s*:\s*(\[[^\]\r\n]{1,80}\]|\\?"[^"\\\r\n]{1,80}\\?"|[+\-]?\d+(?:\.\d+)?)""",
    )
    private val NEXT_OPT_IDENT_FIRST_RE = Regex(
        """(?i)\\?"(?:identifier|label|option|code|id)\\?"\s*:\s*\\?"([A-Da-d1-4])\\?"[^{}]{0,220}?\\?"(?:is_correct|isCorrect|correct)\\?"\s*:\s*true\b""",
    )
    private val NEXT_OPT_FLAG_FIRST_RE = Regex(
        """(?i)\\?"(?:is_correct|isCorrect|correct)\\?"\s*:\s*true[^{}]{0,220}?\\?"(?:identifier|label|option|code|id)\\?"\s*:\s*\\?"([A-Da-d1-4])\\?"""",
    )

    data class StreamParseResult<T>(
        val items: List<T>,
        val sawChallenge: Boolean,
        val charsRead: Int,
    )

    data class ExtractedQuestionMeta(
        val kind: QuestionKind?,
        val marking: Pair<Int, Int>?,
        val answerKey: AnswerKey?,
        val sawChallenge: Boolean = false,
    )

    private data class ScannedAnchor(
        val href: String,
        val text: String,
        val hasImage: Boolean,
        val hasTable: Boolean,
        val katexCount: Int,
    )

    /**
     * Flat finite-state HTML token streamer emitting `<title>`, `<h2>`/`<h3>`, and `<a href=...>`
     * blocks matching [wantHref] while skipping `<script>`, `<style>`, `<noscript>`, `<svg>`, and
     * `<!-- comments -->` without allocating the full document.
     */
    private fun scanHtmlStream(
        reader: Reader,
        maxChars: Int,
        wantHref: (String) -> Boolean,
        onTitle: (String) -> Unit = {},
        onHeading: (tag: String, text: String) -> Unit = { _, _ -> },
        onAnchor: (ScannedAnchor) -> Unit = {},
        onBodyTextChunk: ((String) -> Unit)? = null,
        onScriptChunk: ((String) -> Unit)? = null,
        shouldStop: (() -> Boolean)? = null,
    ): Pair<Boolean, Int> {
        val buf = CharArray(SCAN_BUFFER_CHARS)
        var totalRead = 0
        var sawChallenge = false
        val sniff = StringBuilder(4096)
        val scriptBuf = if (onScriptChunk != null) StringBuilder(4096) else null
        var scriptCharsDelivered = 0
        val maxScriptChars = 320_000

        // States: 0 = TEXT, 1 = TAG, 2 = COMMENT, 3 = RAW_SKIP (script/style/noscript/svg)
        var state = 0
        var tagQuote = '\u0000'
        val tagBuf = StringBuilder(256)
        var rawEndTag = ""
        val rawTail = StringBuilder(16)
        var commentDash = 0

        var inTitle = false
        val titleBuf = StringBuilder(128)
        var activeHeadingTag: String? = null
        val headingBuf = StringBuilder(128)

        var inAnchor = false
        var anchorHref = ""
        var anchorHasImage = false
        var anchorHasTable = false
        var anchorKatex = 0
        val anchorBuf = StringBuilder(512)
        val anchorTail = StringBuilder(220)
        val bodyBuf = if (onBodyTextChunk != null) StringBuilder(1024) else null

        fun appendCollapsed(sb: StringBuilder, ch: Char, limit: Int) {
            if (sb.length >= limit) return
            if (ch.isWhitespace()) {
                if (sb.isNotEmpty() && sb[sb.length - 1] != ' ') sb.append(' ')
            } else {
                sb.append(ch)
            }
        }

        fun appendAnchorChar(ch: Char) {
            if (anchorBuf.length < MAX_LINK_TEXT_CHARS) {
                appendCollapsed(anchorBuf, ch, MAX_LINK_TEXT_CHARS)
            } else {
                // Keep a compact rolling tail so trailing "JEE Main 2026 ..." badges are never lost.
                val c = if (ch.isWhitespace()) ' ' else ch
                if (c == ' ' && anchorTail.isNotEmpty() && anchorTail[anchorTail.length - 1] == ' ') return
                anchorTail.append(c)
                if (anchorTail.length > 200) anchorTail.delete(0, anchorTail.length - 180)
            }
        }

        fun flushAnchor() {
            if (!inAnchor) return
            val combined = if (anchorTail.isEmpty()) {
                anchorBuf.toString()
            } else {
                "${anchorBuf} ${anchorTail}"
            }
            val text = decodeEntities(combined).trim()
            onAnchor(ScannedAnchor(anchorHref, text, anchorHasImage, anchorHasTable, anchorKatex))
            inAnchor = false
            anchorHref = ""
            anchorHasImage = false
            anchorHasTable = false
            anchorKatex = 0
            anchorBuf.setLength(0)
            anchorTail.setLength(0)
        }

        fun processTag(rawTag: String) {
            val len = rawTag.length
            var p = 0
            while (p < len && rawTag[p].isWhitespace()) p++
            if (p >= len) return
            val c0 = rawTag[p]
            if (c0 == '!' || c0 == '?') return

            val closing = c0 == '/'
            if (closing) {
                p++
                while (p < len && rawTag[p].isWhitespace()) p++
            }
            val nameStart = p
            while (p < len) {
                val ch = rawTag[p]
                if (ch.isWhitespace() || ch == '/' || ch == '>') break
                p++
            }
            if (p == nameStart) return
            val name = rawTag.substring(nameStart, p).lowercase(Locale.US)
            val attrs = if (p < len) rawTag.substring(p) else ""

            if (closing) {
                when (name) {
                    "title" -> if (inTitle) {
                        val t = decodeEntities(titleBuf.toString()).trim()
                        val tl = t.lowercase(Locale.US)
                        if ("just a moment" in tl || "attention required" in tl || "checking your browser" in tl) {
                            sawChallenge = true
                        }
                        onTitle(t)
                        inTitle = false
                        titleBuf.setLength(0)
                    }
                    "h2", "h3", "h4" -> if (activeHeadingTag == name) {
                        val t = decodeEntities(headingBuf.toString()).trim()
                        onHeading(name, t)
                        activeHeadingTag = null
                        headingBuf.setLength(0)
                    }
                    "a" -> flushAnchor()
                }
                if (bodyBuf != null && (name == "p" || name == "div" || name == "br" || name == "li" || name == "h2" || name == "h3" || name == "h4")) {
                    appendCollapsed(bodyBuf, ' ', 4096)
                }
                return
            }

            // Self-closing or void check
            val selfClosing = rawTag.trimEnd().endsWith("/")

            if (!selfClosing && (name == "script" || name == "style" || name == "noscript" || name == "svg")) {
                state = 3
                rawEndTag = "</$name"
                rawTail.setLength(0)
                return
            }

            if (inAnchor) {
                if (name == "img") anchorHasImage = true
                else if (name == "table") anchorHasTable = true
                else if (name == "span" && attrs.contains("katex", ignoreCase = true) && anchorKatex < 50) {
                    anchorKatex++
                }
                if (name == "br" || name == "p" || name == "div" || name == "span" || name == "td") {
                    appendAnchorChar(' ')
                }
            }
            if (bodyBuf != null && (name == "br" || name == "p" || name == "div" || name == "li" || name == "span")) {
                appendCollapsed(bodyBuf, ' ', 4096)
            }

            if (selfClosing) return

            when (name) {
                "title" -> {
                    inTitle = true
                    titleBuf.setLength(0)
                }
                "h2", "h3", "h4" -> {
                    // Flush any stray unclosed anchor before entering a new heading.
                    flushAnchor()
                    activeHeadingTag = name
                    headingBuf.setLength(0)
                }
                "a" -> {
                    val href = extractAttr(attrs, "href")
                    if (href != null && wantHref(href)) {
                        flushAnchor()
                        inAnchor = true
                        anchorHref = href
                        anchorHasImage = false
                        anchorHasTable = false
                        anchorKatex = 0
                        anchorBuf.setLength(0)
                    }
                }
            }
        }

        outer@ while (totalRead < maxChars) {
            if (shouldStop?.invoke() == true) break
            val want = minOf(buf.size, maxChars - totalRead)
            val n = reader.read(buf, 0, want)
            if (n <= 0) break
            totalRead += n

            if (!sawChallenge && sniff.length < MAX_CHALLENGE_SNIFF_CHARS) {
                val take = minOf(n, MAX_CHALLENGE_SNIFF_CHARS - sniff.length)
                sniff.append(buf, 0, take)
                val lower = sniff.toString().lowercase(Locale.US)
                if ("cf-browser-verification" in lower || "cdn-cgi/challenge-platform" in lower ||
                    ("just a moment" in lower && "cloudflare" in lower)
                ) {
                    sawChallenge = true
                }
            }

            var i = 0
            while (i < n) {
                val ch = buf[i++]
                when (state) {
                    0 -> { // TEXT
                        if (ch == '<') {
                            state = 1
                            tagQuote = '\u0000'
                            tagBuf.setLength(0)
                        } else {
                            if (inTitle) appendCollapsed(titleBuf, ch, MAX_HEADING_CHARS)
                            if (activeHeadingTag != null) appendCollapsed(headingBuf, ch, MAX_HEADING_CHARS)
                            if (inAnchor) appendAnchorChar(ch)
                            if (bodyBuf != null && activeHeadingTag == null && !inTitle) {
                                appendCollapsed(bodyBuf, ch, 4096)
                                if (bodyBuf.length >= 2048) {
                                    onBodyTextChunk?.invoke(decodeEntities(bodyBuf.toString()))
                                    bodyBuf.setLength(0)
                                    if (shouldStop?.invoke() == true) break@outer
                                }
                            }
                        }
                    }
                    1 -> { // TAG
                        if (tagQuote == '\u0000' && tagBuf.length == 2 && tagBuf[0] == '!' && tagBuf[1] == '-' && ch == '-') {
                            state = 2
                            commentDash = 0
                            tagBuf.setLength(0)
                        } else if (tagQuote != '\u0000') {
                            if (ch == tagQuote) tagQuote = '\u0000'
                            if (tagBuf.length < MAX_TAG_HEADER_CHARS) tagBuf.append(ch)
                        } else {
                            when (ch) {
                                '"', '\'' -> {
                                    tagQuote = ch
                                    if (tagBuf.length < MAX_TAG_HEADER_CHARS) tagBuf.append(ch)
                                }
                                '>' -> {
                                    state = 0
                                    if (bodyBuf != null && bodyBuf.isNotEmpty()) {
                                        onBodyTextChunk?.invoke(decodeEntities(bodyBuf.toString()))
                                        bodyBuf.setLength(0)
                                    }
                                    processTag(tagBuf.toString())
                                    tagBuf.setLength(0)
                                    if (shouldStop?.invoke() == true) break@outer
                                }
                                else -> {
                                    if (tagBuf.length < MAX_TAG_HEADER_CHARS) tagBuf.append(ch)
                                }
                            }
                        }
                    }
                    2 -> { // COMMENT
                        if (ch == '-') {
                            if (commentDash < 2) commentDash++
                        } else if (ch == '>' && commentDash >= 2) {
                            state = 0
                            commentDash = 0
                        } else {
                            commentDash = 0
                        }
                    }
                    3 -> { // RAW_SKIP
                        val lc = ch.lowercaseChar()
                        val sb = scriptBuf
                        val captureScript = sb != null && rawEndTag == "</script"
                        if (captureScript && scriptCharsDelivered < maxScriptChars) {
                            sb.append(ch)
                            if (sb.length >= 24_576) {
                                // Keep a small overlap so keys spanning chunk boundaries still match.
                                val keep = 512
                                val payload = sb.toString()
                                scriptCharsDelivered += payload.length
                                sb.delete(0, sb.length - keep)
                                onScriptChunk?.invoke(payload)
                                if (shouldStop?.invoke() == true) break@outer
                            }
                        }
                        rawTail.append(lc)
                        if (rawTail.length > rawEndTag.length + 1) {
                            rawTail.delete(0, rawTail.length - (rawEndTag.length + 1))
                        }
                        if (rawTail.length == rawEndTag.length + 1) {
                            var matches = true
                            for (k in rawEndTag.indices) {
                                if (rawTail[k] != rawEndTag[k]) {
                                    matches = false
                                    break
                                }
                            }
                            if (matches) {
                                val after = rawTail[rawEndTag.length]
                                if (after == '>' || after.isWhitespace() || after == '/') {
                                    if (sb != null && rawEndTag == "</script" && sb.isNotEmpty()) {
                                        if (scriptCharsDelivered < maxScriptChars) {
                                            val trimLen = (sb.length - rawTail.length).coerceAtLeast(0)
                                            if (trimLen > 0) {
                                                val payload = sb.substring(0, trimLen)
                                                scriptCharsDelivered += payload.length
                                                onScriptChunk?.invoke(payload)
                                            }
                                        }
                                        sb.setLength(0)
                                        if (shouldStop?.invoke() == true) break@outer
                                    }
                                    if (after == '>') {
                                        state = 0
                                        rawTail.setLength(0)
                                    } else {
                                        // Consume remaining chars of closing tag up to '>'
                                        state = 1
                                        tagQuote = '\u0000'
                                        tagBuf.setLength(0)
                                        rawTail.setLength(0)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (bodyBuf != null && bodyBuf.isNotEmpty() && shouldStop?.invoke() != true) {
            onBodyTextChunk?.invoke(decodeEntities(bodyBuf.toString()))
        }
        flushAnchor()
        return sawChallenge to totalRead
    }

    /** Extracts a single attribute value (e.g. `href`) from a tag attribute substring without regexes. */
    private fun extractAttr(attrs: String, name: String): String? {
        val len = attrs.length
        var i = 0
        while (i < len) {
            while (i < len && (attrs[i].isWhitespace() || attrs[i] == '/')) i++
            val start = i
            while (i < len && !attrs[i].isWhitespace() && attrs[i] != '=' && attrs[i] != '/' && attrs[i] != '>') i++
            val key = attrs.substring(start, i)
            while (i < len && attrs[i].isWhitespace()) i++
            var value = ""
            if (i < len && attrs[i] == '=') {
                i++
                while (i < len && attrs[i].isWhitespace()) i++
                if (i < len && (attrs[i] == '"' || attrs[i] == '\'')) {
                    val q = attrs[i++]
                    val vs = i
                    while (i < len && attrs[i] != q) i++
                    value = attrs.substring(vs, i)
                    if (i < len) i++
                } else {
                    val vs = i
                    while (i < len && !attrs[i].isWhitespace() && attrs[i] != '>') i++
                    value = attrs.substring(vs, i)
                }
            }
            if (key.equals(name, ignoreCase = true) && value.isNotEmpty()) return value
        }
        return null
    }

    /**
     * Streams an ExamSIDE chapter page into objective PYQ references grouped by their `<h2>`
     * question-type heading. Skips `Subjective`, `Fill in the Blanks`, `True or False`, the top
     * `Start practice` CTA, duplicates, and any link outside `questions.examside.com`.
     */
    fun parseChapterStream(
        reader: Reader,
        chapter: SyllabusChapter,
        maxChars: Int = DEFAULT_MAX_STREAM_CHARS,
    ): StreamParseResult<IndexedPyq> {
        val out = ArrayList<IndexedPyq>(64)
        val seenUrls = HashSet<String>()
        var currentKind: QuestionKind? = null

        val (challenge, read) = scanHtmlStream(
            reader = reader,
            maxChars = maxChars,
            wantHref = { h -> h.contains("/past-years/jee/question/", ignoreCase = true) },
            onHeading = { tag, text ->
                if (tag == "h2") currentKind = headingToQuestionKind(text)
            },
            onAnchor = { a ->
                val kind = currentKind ?: return@scanHtmlStream
                val normalized = normalizeExamSideUrl(a.href) ?: return@scanHtmlStream
                val path = runCatching { URI(normalized).path }.getOrNull()?.trimEnd('/') ?: return@scanHtmlStream
                val qMatch = QUESTION_PATH_RE.matchEntire(path) ?: return@scanHtmlStream
                if (!seenUrls.add(normalized)) return@scanHtmlStream

                val inner = a.text
                val resolvedKind = if (kind == QuestionKind.SINGLE_MCQ && MATCH_HINT_RE.containsMatchIn(inner)) {
                    QuestionKind.MATCH_LIST
                } else {
                    kind
                }
                val label = EXAM_LABEL_RE.find(inner)?.value?.trim()?.trimEnd('.', ',', ';') ?: ""
                val year = YEAR_RE.find(label)?.groupValues?.get(1)?.toIntOrNull()
                    ?: YEAR_RE.find(qMatch.groupValues[1])?.groupValues?.get(1)?.toIntOrNull()
                    ?: 0
                val diff = estimateDifficultyTier(
                    exam = chapter.exam,
                    subject = chapter.subject,
                    kind = resolvedKind,
                    text = inner,
                    year = year,
                    hasImage = a.hasImage,
                    hasTable = a.hasTable,
                    katexCount = a.katexCount,
                )

                out.add(
                    IndexedPyq(
                        id = extractQuestionId(qMatch.groupValues[1]),
                        url = normalized,
                        kind = resolvedKind,
                        subject = chapter.subject,
                        chapterSlug = chapter.slug,
                        chapterTitle = chapter.title,
                        examLabel = label,
                        year = year,
                        difficultyTier = diff,
                    ),
                )
            },
        )
        return StreamParseResult(out, challenge && out.isEmpty(), read)
    }

    fun parseChapterPage(html: String, chapter: SyllabusChapter): List<IndexedPyq> =
        StringReader(html).use { parseChapterStream(it, chapter, html.length.coerceAtMost(DEFAULT_MAX_STREAM_CHARS)).items }

    /** Streams an ExamSIDE year-wise index page (`/past-years/year-wise/jee/{exam}`). */
    fun parseYearWiseIndexStream(
        reader: Reader,
        exam: JeeExam,
        maxChars: Int = DEFAULT_MAX_STREAM_CHARS,
    ): StreamParseResult<PastPaperRef> {
        val out = ArrayList<PastPaperRef>(32)
        val seenSlugs = HashSet<String>()
        val needle = "/past-years/year-wise/jee/${exam.slug}/"

        val (challenge, read) = scanHtmlStream(
            reader = reader,
            maxChars = maxChars,
            wantHref = { h -> h.contains(needle, ignoreCase = true) },
            onAnchor = { a ->
                val normalized = normalizeExamSideUrl(a.href) ?: return@scanHtmlStream
                val path = runCatching { URI(normalized).path }.getOrNull()?.trimEnd('/') ?: return@scanHtmlStream
                val pm = PAPER_SLUG_RE.matchEntire(path) ?: return@scanHtmlStream
                if (!pm.groupValues[1].equals(exam.slug, ignoreCase = true)) return@scanHtmlStream
                val slug = pm.groupValues[2].lowercase(Locale.US)
                if (!seenSlugs.add(slug)) return@scanHtmlStream

                val inner = a.text
                val title = if (inner.length >= 12 && !inner.equals("practice questions", ignoreCase = true)) {
                    inner
                } else {
                    humanizeSlug(slug)
                }
                val year = YEAR_RE.find(slug)?.groupValues?.get(1)?.toIntOrNull()
                    ?: YEAR_RE.find(title)?.groupValues?.get(1)?.toIntOrNull()
                    ?: 0
                val date = DATE_LABEL_RE.find(inner)?.value ?: ""
                out.add(PastPaperRef(exam = exam, title = title, slug = slug, year = year, dateLabel = date))
            },
        )
        return StreamParseResult(out.sortedByDescending { it.year }, challenge && out.isEmpty(), read)
    }

    fun parseYearWiseIndex(html: String, exam: JeeExam): List<PastPaperRef> =
        StringReader(html).use { parseYearWiseIndexStream(it, exam, html.length.coerceAtMost(DEFAULT_MAX_STREAM_CHARS)).items }

    /** Streams a single ExamSIDE year-wise paper page into ordered per-subject [IndexedPyq] entries. */
    fun parseYearWisePaperStream(
        reader: Reader,
        paper: PastPaperRef,
        maxChars: Int = DEFAULT_MAX_STREAM_CHARS,
    ): StreamParseResult<IndexedPyq> {
        val prefix = "/past-years/year-wise/jee/${paper.exam.slug}/${paper.slug}/"
        val out = ArrayList<IndexedPyq>(90)
        val seenUrls = HashSet<String>()
        var currentSubject: JeeSubject? = null

        val (challenge, read) = scanHtmlStream(
            reader = reader,
            maxChars = maxChars,
            wantHref = { h -> h.contains(prefix, ignoreCase = true) || h.contains("/past-years/jee/question/", ignoreCase = true) },
            onHeading = { tag, text ->
                if (tag == "h2") currentSubject = JeeSubject.fromHeading(text)
            },
            onAnchor = { a ->
                val subject = currentSubject ?: return@scanHtmlStream
                val normalized = normalizeExamSideUrl(a.href) ?: return@scanHtmlStream
                val path = runCatching { URI(normalized).path }.getOrNull()?.trimEnd('/') ?: return@scanHtmlStream
                val isPaperQ = path.startsWith(prefix, ignoreCase = true) && path.length > prefix.length
                val isGenericQ = QUESTION_PATH_RE.matches(path)
                if (!isPaperQ && !isGenericQ) return@scanHtmlStream
                if (!seenUrls.add(normalized)) return@scanHtmlStream

                val inner = a.text
                val tail = path.substringAfterLast('/')
                val kind = if (MATCH_HINT_RE.containsMatchIn(inner)) QuestionKind.MATCH_LIST else QuestionKind.SINGLE_MCQ
                val diff = estimateDifficultyTier(paper.exam, subject, kind, inner, paper.year, a.hasImage, a.hasTable, a.katexCount)
                out.add(
                    IndexedPyq(
                        id = "${paper.slug}:$tail",
                        url = normalized,
                        kind = kind,
                        subject = subject,
                        chapterSlug = paper.slug,
                        chapterTitle = paper.title,
                        examLabel = paper.title,
                        year = paper.year,
                        difficultyTier = diff,
                    ),
                )
            },
        )
        return StreamParseResult(out, challenge && out.isEmpty(), read)
    }

    fun parseYearWisePaper(html: String, paper: PastPaperRef): List<IndexedPyq> =
        StringReader(html).use { parseYearWisePaperStream(it, paper, html.length.coerceAtMost(DEFAULT_MAX_STREAM_CHARS)).items }

    // --- Compact JSON parsers for the lightweight WebView fallback (no outerHTML IPC) ---

    fun parseExtractedLinksJson(json: String, chapter: SyllabusChapter): List<IndexedPyq> = runCatching {
        val arr = JSONArray(json)
        val out = ArrayList<IndexedPyq>(arr.length())
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val kind = headingToQuestionKind(o.optString("h")) ?: continue
            val normalized = normalizeExamSideUrl(o.optString("u")) ?: continue
            val path = runCatching { URI(normalized).path }.getOrNull()?.trimEnd('/') ?: continue
            val qMatch = QUESTION_PATH_RE.matchEntire(path) ?: continue
            if (!seen.add(normalized)) continue
            val inner = o.optString("t").take(MAX_LINK_TEXT_CHARS)
            val resolvedKind = if (kind == QuestionKind.SINGLE_MCQ && MATCH_HINT_RE.containsMatchIn(inner)) {
                QuestionKind.MATCH_LIST
            } else {
                kind
            }
            val label = EXAM_LABEL_RE.find(inner)?.value?.trim()?.trimEnd('.', ',', ';') ?: ""
            val year = YEAR_RE.find(label)?.groupValues?.get(1)?.toIntOrNull()
                ?: YEAR_RE.find(qMatch.groupValues[1])?.groupValues?.get(1)?.toIntOrNull()
                ?: 0
            val diff = estimateDifficultyTier(
                exam = chapter.exam,
                subject = chapter.subject,
                kind = resolvedKind,
                text = inner,
                year = year,
                hasImage = o.optBoolean("im", false),
                hasTable = o.optBoolean("tb", false),
                katexCount = o.optInt("kx", 0),
            )
            out.add(
                IndexedPyq(
                    id = extractQuestionId(qMatch.groupValues[1]),
                    url = normalized,
                    kind = resolvedKind,
                    subject = chapter.subject,
                    chapterSlug = chapter.slug,
                    chapterTitle = chapter.title,
                    examLabel = label,
                    year = year,
                    difficultyTier = diff,
                ),
            )
        }
        out
    }.getOrDefault(emptyList())

    fun parseExtractedPaperLinksJson(json: String, paper: PastPaperRef): List<IndexedPyq> = runCatching {
        val arr = JSONArray(json)
        val prefix = "/past-years/year-wise/jee/${paper.exam.slug}/${paper.slug}/"
        val out = ArrayList<IndexedPyq>(arr.length())
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val subject = JeeSubject.fromHeading(o.optString("h")) ?: continue
            val normalized = normalizeExamSideUrl(o.optString("u")) ?: continue
            val path = runCatching { URI(normalized).path }.getOrNull()?.trimEnd('/') ?: continue
            val isPaperQ = path.startsWith(prefix, ignoreCase = true) && path.length > prefix.length
            val isGenericQ = QUESTION_PATH_RE.matches(path)
            if (!isPaperQ && !isGenericQ) continue
            if (!seen.add(normalized)) continue
            val inner = o.optString("t").take(MAX_LINK_TEXT_CHARS)
            val tail = path.substringAfterLast('/')
            val kind = if (MATCH_HINT_RE.containsMatchIn(inner)) QuestionKind.MATCH_LIST else QuestionKind.SINGLE_MCQ
            val diff = estimateDifficultyTier(paper.exam, subject, kind, inner, paper.year, o.optBoolean("im", false), o.optBoolean("tb", false), o.optInt("kx", 0))
            out.add(
                IndexedPyq(
                    id = "${paper.slug}:$tail",
                    url = normalized,
                    kind = kind,
                    subject = subject,
                    chapterSlug = paper.slug,
                    chapterTitle = paper.title,
                    examLabel = paper.title,
                    year = paper.year,
                    difficultyTier = diff,
                ),
            )
        }
        out
    }.getOrDefault(emptyList())

    fun parseExtractedYearIndexJson(json: String, exam: JeeExam): List<PastPaperRef> = runCatching {
        val arr = JSONArray(json)
        val out = ArrayList<PastPaperRef>(arr.length())
        val seen = HashSet<String>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val normalized = normalizeExamSideUrl(o.optString("u")) ?: continue
            val path = runCatching { URI(normalized).path }.getOrNull()?.trimEnd('/') ?: continue
            val pm = PAPER_SLUG_RE.matchEntire(path) ?: continue
            if (!pm.groupValues[1].equals(exam.slug, ignoreCase = true)) continue
            val slug = pm.groupValues[2].lowercase(Locale.US)
            if (!seen.add(slug)) continue
            val inner = o.optString("t").take(200)
            val title = if (inner.length >= 12 && !inner.equals("practice questions", ignoreCase = true)) inner else humanizeSlug(slug)
            val year = YEAR_RE.find(slug)?.groupValues?.get(1)?.toIntOrNull()
                ?: YEAR_RE.find(title)?.groupValues?.get(1)?.toIntOrNull()
                ?: 0
            val date = DATE_LABEL_RE.find(inner)?.value ?: ""
            out.add(PastPaperRef(exam = exam, title = title, slug = slug, year = year, dateLabel = date))
        }
        out.sortedByDescending { it.year }
    }.getOrDefault(emptyList())

    /**
     * Estimates a question's difficulty tier (`1 = Easy`, `2 = Medium`, `3 = Hard`) from visible
     * PYQ card metadata (honoring any explicit difficulty tag first, otherwise combining question
     * kind, structural cues like Assertion/Statement/Match/count, length, image/table presence,
     * and KaTeX math density).
     */
    fun estimateDifficultyTier(
        exam: JeeExam,
        subject: JeeSubject,
        kind: QuestionKind,
        text: String,
        year: Int,
        hasImage: Boolean = false,
        hasTable: Boolean = false,
        katexCount: Int = 0,
    ): Int {
        val lower = text.lowercase(Locale.US)
        // Honor explicit difficulty badges if ExamSIDE exposes them on any page.
        if (lower.startsWith("easy ") || " | easy" in lower || "· easy" in lower) return 1
        if (lower.startsWith("hard ") || " | hard" in lower || "· hard" in lower || "· tough" in lower) return 3
        if (lower.startsWith("medium ") || " | medium" in lower || "· medium" in lower || "· moderate" in lower) return 2

        var score = 14
        score += when (kind) {
            QuestionKind.MULTI_MCQ -> 22
            QuestionKind.MATCH_LIST -> 16
            QuestionKind.NUMERICAL -> 8
            QuestionKind.SINGLE_MCQ -> 0
        }
        if ("statement i" in lower && "statement ii" in lower) score += 11
        else if ("assertion" in lower && "reason" in lower) score += 8
        if ("how many" in lower || "number of correct" in lower || "total number of" in lower || "which of the following is incorrect" in lower) {
            score += 9
        }
        if ("consider the following" in lower || "choose the correct answer from the options" in lower) score += 4
        if (hasImage || "shown in the figure" in lower || "circuit" in lower || "graph" in lower) score += 7
        if (hasTable) score += 8

        val cleanLen = (text.length - 42).coerceAtLeast(0)
        score += when {
            cleanLen <= 95 -> -10
            cleanLen <= 185 -> 2
            cleanLen <= 310 -> 13
            else -> 22
        }
        score += when {
            katexCount >= 12 -> 12
            katexCount >= 6 -> 6
            katexCount >= 3 -> 1
            else -> 0
        }
        if (exam == JeeExam.MAIN && subject == JeeSubject.MATHEMATICS && year in 2022..2024) score += 4
        if (exam == JeeExam.ADVANCED && kind != QuestionKind.SINGLE_MCQ) score += 4

        val easyCut = if (exam == JeeExam.ADVANCED) 24 else 20
        val hardCut = if (exam == JeeExam.ADVANCED) 46 else 42
        return when {
            score < easyCut -> 1
            score > hardCut -> 3
            else -> 2
        }
    }

    /** Detects [QuestionKind] from an ExamSIDE chapter heading or question-card badge text. */
    fun detectKindFromBadge(text: String): QuestionKind? {
        val lower = text.lowercase(Locale.US)
        return when {
            "more than one" in lower || "multiple correct" in lower -> QuestionKind.MULTI_MCQ
            "single correct" in lower -> QuestionKind.SINGLE_MCQ
            "numerical" in lower || "integer" in lower -> QuestionKind.NUMERICAL
            "match" in lower && ("list" in lower || "column" in lower) -> QuestionKind.MATCH_LIST
            else -> null
        }
    }

    /** Parses `(+full, wrong)` marking from a badge like `+4−1`, `+4−2`, `+3−1`, or `+2−0`. */
    fun detectMarkingFromBadge(text: String): Pair<Int, Int>? {
        val m = BADGE_MARKING_RE.find(text) ?: return null
        val full = m.groupValues[1].toIntOrNull() ?: return null
        val pen = m.groupValues[2].toIntOrNull() ?: return null
        if (full !in 1..12 || pen !in 0..6) return null
        return full to -pen
    }

    /**
     * Extracts a verified [AnswerKey] from the signals reported for question #1 on an ExamSIDE page.
     * Returns `null` rather than guessing whenever the signal is ambiguous so the user can confirm
     * it against ExamSIDE's explanation on the review screen.
     */
    fun parseAnswerKey(
        kind: QuestionKind,
        domOptions: List<String>,
        answerText: String,
        explanationText: String,
        optionTexts: Map<String, String> = emptyMap(),
    ): AnswerKey? {
        val cleanAnswer = answerText.trim()
        val strippedAnswer = LEADING_ANS_HEAD_RE.replaceFirst(cleanAnswer, "").trim()
        val cleanExp = explanationText.trim()
        val expTail = if (cleanExp.length > 1200) cleanExp.takeLast(1200) else cleanExp
        val expHead = if (cleanExp.length > 700) cleanExp.take(700) else cleanExp

        if (kind == QuestionKind.NUMERICAL) {
            parseNumericalFromText(cleanAnswer, allowBare = true)?.let { return it }
            if (strippedAnswer != cleanAnswer) {
                parseNumericalFromText(strippedAnswer, allowBare = true)?.let { return it }
            }
            parseNumericalFromText(expTail, allowBare = false)?.let { return it }
            if (expHead != expTail) {
                parseNumericalFromText(expHead, allowBare = false)?.let { return it }
            }
            return null
        }

        val domSet = domOptions
            .map { it.trim().uppercase(Locale.US) }
            .filter { it == "A" || it == "B" || it == "C" || it == "D" }
            .toSet()
        if (isValidOptionSet(kind, domSet)) {
            return AnswerKey.Options(domSet)
        }

        parseOptionsFromText(cleanAnswer, allowBare = true)
            ?.takeIf { isValidOptionSet(kind, it) }
            ?.let { return AnswerKey.Options(it) }

        if (strippedAnswer != cleanAnswer) {
            parseOptionsFromText(strippedAnswer, allowBare = true)
                ?.takeIf { isValidOptionSet(kind, it) }
                ?.let { return AnswerKey.Options(it) }
        }

        matchOptionByText(strippedAnswer.ifEmpty { cleanAnswer }, optionTexts)
            ?.takeIf { isValidOptionSet(kind, it) }
            ?.let { return AnswerKey.Options(it) }

        parseOptionsFromText(expTail, allowBare = false)
            ?.takeIf { isValidOptionSet(kind, it) }
            ?.let { return AnswerKey.Options(it) }

        if (expHead != expTail) {
            parseOptionsFromText(expHead, allowBare = false)
                ?.takeIf { isValidOptionSet(kind, it) }
                ?.let { return AnswerKey.Options(it) }
        }

        return null
    }

    /** Parses a user-entered numerical answer key such as `42`, `-3.5`, or `2.4 to 2.6`. */
    fun parseManualNumericalKey(raw: String): AnswerKey.Numerical? =
        parseNumericalFromText(raw.trim(), allowBare = true)

    private fun matchOptionByText(answerValue: String, optionTexts: Map<String, String>): Set<String>? {
        if (answerValue.isEmpty() || optionTexts.size < 2) return null
        fun norm(s: String): String = s
            .replace('−', '-')
            .replace(Regex("""^\s*\(?[A-Da-d]\)?\s*[.):]?\s*"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .trimEnd('.', ',', ';')
            .lowercase(Locale.US)
        val needle = norm(answerValue)
        if (needle.length < 2) return null
        var matched: String? = null
        for ((letter, rawText) in optionTexts) {
            val k = letter.trim().uppercase(Locale.US)
            if (k != "A" && k != "B" && k != "C" && k != "D") continue
            if (norm(rawText) == needle) {
                if (matched != null) return null // ambiguous
                matched = k
            }
        }
        return matched?.let { setOf(it) }
    }

    /**
     * Bounded extractor for Next.js SSR script payloads (`__NEXT_DATA__` / `self.__next_f`).
     * Strictly anchors to [questionId] when present so keys from neighbouring questions on the
     * same page are never attributed to question #1.
     */
    fun extractAnswerFromScript(scriptText: String, questionId: String, kind: QuestionKind): AnswerKey? {
        if (scriptText.isEmpty()) return null
        val qid = questionId.substringAfterLast(':').trim()
        val window: String = if (qid.length >= 4) {
            val idx = scriptText.indexOf(qid)
            if (idx >= 0) {
                val start = (idx - 1000).coerceAtLeast(0)
                val endCap = (idx + 14_000).coerceAtMost(scriptText.length)
                val slice = scriptText.substring(start, endCap)
                // Stop before a different question's URL appears after our questionId.
                val afterQid = (idx - start + qid.length).coerceAtLeast(0)
                var cut = slice.length
                for (m in NEXT_Q_URL_RE.findAll(slice, afterQid)) {
                    if (!m.value.endsWith("/$qid")) {
                        cut = m.range.first
                        break
                    }
                }
                slice.substring(0, cut)
            } else {
                // Only inspect an unanchored chunk if it carries a single explicit answer payload.
                if (NEXT_Q_URL_RE.findAll(scriptText).take(2).count() >= 2) return null
                scriptText
            }
        } else {
            if (NEXT_Q_URL_RE.findAll(scriptText).take(2).count() >= 2) return null
            scriptText
        }

        // 1. Explicit answer / correct_option / answer_key JSON properties.
        for (m in NEXT_ANS_FIELD_RE.findAll(window)) {
            val rawVal = m.groupValues[1]
                .replace("\\\"", "\"")
                .trim()
            if (rawVal.isEmpty() || rawVal == "null" || rawVal == "\"\"" || rawVal == "[]") continue
            val unquoted = if (rawVal.startsWith("[") && rawVal.endsWith("]")) {
                rawVal.substring(1, rawVal.length - 1).replace("\"", "")
            } else {
                rawVal.trim('"')
            }.trim()
            if (unquoted.isEmpty()) continue
            val parsed = parseAnswerKey(kind, emptyList(), unquoted, "")
            if (parsed != null) return parsed
        }

        // 2. Option objects containing {"identifier":"B","is_correct":true} (or flipped order).
        if (kind != QuestionKind.NUMERICAL) {
            val found = linkedSetOf<String>()
            for (re in arrayOf(NEXT_OPT_IDENT_FIRST_RE, NEXT_OPT_FLAG_FIRST_RE)) {
                for (m in re.findAll(window)) {
                    digitOrLetterToOption(m.groupValues[1])?.let { found.add(it) }
                }
            }
            if (isValidOptionSet(kind, found)) return AnswerKey.Options(found)
        }
        return null
    }

    /**
     * Streaming SSR extractor used during post-submit key refresh when a question's key wasn't
     * already captured by the live WebView. Scans strictly the first question block in linear time
     * and also inspects bounded Next.js SSR script payloads when the answer is not in plain HTML.
     */
    fun extractFirstQuestionFromStream(
        reader: Reader,
        hintKind: QuestionKind,
        maxChars: Int = QUESTION_MAX_STREAM_CHARS,
        questionId: String = "",
    ): ExtractedQuestionMeta {
        var badgeText = ""
        // 0 = before answer/explanation, 1 = inside Answer, 2 = inside Explanation, 3 = done
        var section = 0
        var sawAnswer = false
        var sawExplanation = false
        val answerBuf = StringBuilder(256)
        val expBuf = StringBuilder(1024)
        val expTailBuf = StringBuilder(1024)
        val probeBuf = StringBuilder(512)
        val fallbackBuf = StringBuilder(1024)
        var fallbackClosed = false
        var scriptKey: AnswerKey? = null

        fun appendExp(text: String, len: Int) {
            if (len <= 0) return
            if (expBuf.length < 4000) {
                expBuf.append(' ').append(text, 0, minOf(len, 4000 - expBuf.length))
            }
            expTailBuf.append(' ').append(text, 0, len)
            if (expTailBuf.length > 1800) {
                expTailBuf.delete(0, expTailBuf.length - 1400)
            }
        }

        val (challenge, _) = scanHtmlStream(
            reader = reader,
            maxChars = maxChars,
            wantHref = { false },
            onHeading = { tag, text ->
                val ht = text.trim().lowercase(Locale.US)
                when {
                    (ht == "answer" || ht == "correct answer" || ht == "official answer") && !sawAnswer -> {
                        section = 1
                        sawAnswer = true
                    }
                    (ht == "explanation" || ht == "solution" || ht == "detailed solution") && !sawExplanation -> {
                        section = 2
                        sawExplanation = true
                    }
                    section == 1 && (tag == "h2" || tag == "h3" || tag == "h4") -> {
                        section = 0
                    }
                    section == 2 && (tag == "h2" || tag == "h3") -> {
                        section = 3
                    }
                }
            },
            onBodyTextChunk = { chunk ->
                val trimmed = chunk.trim()
                if (badgeText.isEmpty() && probeBuf.length < 4000) {
                    probeBuf.append(' ').append(chunk)
                    val m = FIRST_BADGE_RE.find(probeBuf)
                    if (m != null) badgeText = m.value
                } else if (badgeText.isNotEmpty() && (section == 1 || section == 2)) {
                    val stopAt = findTrailingQuestionStop(chunk)
                    if (stopAt != null) {
                        if (section == 1 && stopAt > 0 && answerBuf.length < 600) {
                            answerBuf.append(' ').append(chunk, 0, minOf(stopAt, 600 - answerBuf.length))
                        } else if (section == 2) {
                            appendExp(chunk, stopAt)
                        }
                        section = 3
                        return@scanHtmlStream
                    }
                }
                if (section < 3 && trimmed.isNotEmpty() && trimmed.length <= 160) {
                    val low = trimmed.lowercase(Locale.US)
                    if (!sawAnswer && (low == "answer" || low == "correct answer" || low == "official answer" || INLINE_ANS_LINE_RE.containsMatchIn(trimmed))) {
                        sawAnswer = true
                        section = 1
                    } else if (!sawExplanation && (low == "explanation" || low == "solution" || low == "detailed solution" || INLINE_EXP_LINE_RE.containsMatchIn(trimmed))) {
                        sawExplanation = true
                        section = 2
                    }
                }
                if (!fallbackClosed && fallbackBuf.length < 4800) {
                    val stopAt = if (badgeText.isNotEmpty() && fallbackBuf.length > 40) findTrailingQuestionStop(chunk) else null
                    if (stopAt != null) {
                        fallbackBuf.append(' ').append(chunk, 0, minOf(stopAt, 4800 - fallbackBuf.length))
                        fallbackClosed = true
                    } else {
                        fallbackBuf.append(' ').append(chunk, 0, minOf(chunk.length, 4800 - fallbackBuf.length))
                    }
                }
                when (section) {
                    1 -> if (answerBuf.length < 600) {
                        answerBuf.append(' ').append(chunk, 0, minOf(chunk.length, 600 - answerBuf.length))
                    }
                    2 -> if (expBuf.length < 6400) {
                        appendExp(chunk, chunk.length)
                    } else {
                        section = 3
                    }
                }
            },
            onScriptChunk = { script ->
                if (scriptKey == null && (script.contains("correct", ignoreCase = true) || script.contains("answer", ignoreCase = true))) {
                    val eff = detectKindFromBadge(badgeText) ?: hintKind
                    scriptKey = extractAnswerFromScript(script, questionId, eff)
                }
            },
            shouldStop = {
                val hasBodyKey = section == 3 && (answerBuf.isNotEmpty() || expBuf.length >= 400)
                hasBodyKey && (scriptKey != null || sawAnswer)
            },
        )

        val detectedKind = detectKindFromBadge(badgeText)
        val effectiveKind = detectedKind ?: hintKind
        val markingPair = detectMarkingFromBadge(badgeText)
        val fullExp = if (expBuf.length >= 4000) "${expBuf}\n${expTailBuf}" else expBuf.toString()
        val key = parseAnswerKey(effectiveKind, emptyList(), answerBuf.toString(), fullExp)
            ?: parseAnswerKey(effectiveKind, emptyList(), "", fallbackBuf.toString())
            ?: scriptKey
        return ExtractedQuestionMeta(detectedKind, markingPair, key, challenge && key == null)
    }

    private fun findTrailingQuestionStop(chunk: String): Int? {
        var best: Int? = null
        fun consider(idx: Int) {
            if (idx >= 0 && (best == null || idx < best!!)) best = idx
        }
        val m = FIRST_BADGE_RE.find(chunk)
        if (m != null) {
            val matched = m.value.trim().lowercase(Locale.US)
            val isBareWord = matched == "integer" || matched == "numerical"
            val before = chunk.substring(0, m.range.first).trimEnd().lowercase(Locale.US)
            val insideProse = isBareWord && (
                before.endsWith("an") || before.endsWith("a") || before.endsWith("the") ||
                    before.endsWith("positive") || before.endsWith("negative") ||
                    before.endsWith("non-negative") || before.endsWith("greatest") ||
                    before.endsWith("smallest") || before.endsWith("any") ||
                    before.endsWith("nearest") || before.endsWith("of") || before.endsWith("its")
                )
            if (!insideProse) consider(m.range.first)
        }
        EXAM_LABEL_RE.find(chunk)?.let { consider(it.range.first) }
        for (marker in TRAILING_STOP_MARKERS) {
            consider(chunk.indexOf(marker, ignoreCase = true))
        }
        return best
    }

    private val TRAILING_STOP_MARKERS = arrayOf(
        "Free chapter test",
        "Test yourself on",
        "Transform Your JEE",
        "questions per paper",
        "JEE Main subjects",
        "JEE Advanced subjects",
        "Recommended",
        "Similar questions",
    )

    fun extractFirstQuestionFromHtml(
        html: String,
        hintKind: QuestionKind,
        questionId: String = "",
    ): ExtractedQuestionMeta =
        StringReader(html).use {
            extractFirstQuestionFromStream(it, hintKind, html.length.coerceAtMost(QUESTION_MAX_STREAM_CHARS), questionId)
        }

    private fun isValidOptionSet(kind: QuestionKind, set: Set<String>): Boolean = when (kind) {
        QuestionKind.SINGLE_MCQ, QuestionKind.MATCH_LIST -> set.size == 1
        QuestionKind.MULTI_MCQ -> set.size in 1..4
        QuestionKind.NUMERICAL -> false
    }

    private fun digitOrLetterToOption(token: String): String? = when (token.trim().uppercase(Locale.US)) {
        "A", "1" -> "A"
        "B", "2" -> "B"
        "C", "3" -> "C"
        "D", "4" -> "D"
        else -> null
    }

    private fun parseNumericalFromText(text: String, allowBare: Boolean): AnswerKey.Numerical? {
        if (text.isEmpty()) return null
        val normalized = text.replace('−', '-').replace('–', '-')
        NUM_BETWEEN_RE.findAll(normalized).lastOrNull()?.let { m ->
            val a = m.groupValues[1].toDoubleOrNull()
            val b = m.groupValues[2].toDoubleOrNull()
            if (a != null && b != null && a.isFinite() && b.isFinite()) {
                return AnswerKey.Numerical(minOf(a, b), maxOf(a, b))
            }
        }
        val rangeMatch = if (allowBare) {
            NUM_RANGE_RE.findAll(normalized).lastOrNull()
        } else {
            // In explanation prose, ignore math phrases like "integrate from 0 to 1".
            Regex(
                """(?:(?:correct|final|exact|official)?\s*answer|ans\.?|key|range)\s*(?:is|=|:|-|\s)\s*\(?\s*([+\-]?\d+(?:\.\d+)?)\s*(?:to|—|\s-\s)\s*([+\-]?\d+(?:\.\d+)?)\s*\)?""",
                RegexOption.IGNORE_CASE,
            ).findAll(normalized).lastOrNull()
        }
        rangeMatch?.let { m ->
            val a = m.groupValues[1].toDoubleOrNull()
            val b = m.groupValues[2].toDoubleOrNull()
            if (a != null && b != null && a.isFinite() && b.isFinite()) {
                return AnswerKey.Numerical(minOf(a, b), maxOf(a, b))
            }
        }
        NUM_ANSWER_RE.findAll(normalized).lastOrNull()?.let { m ->
            val v = m.groupValues[1].toDoubleOrNull()
            if (v != null && v.isFinite()) return AnswerKey.Numerical(v, v)
        }
        if (allowBare) {
            NUM_BARE_RE.matchEntire(normalized)?.let { m ->
                val v = m.groupValues[1].toDoubleOrNull()
                if (v != null && v.isFinite()) return AnswerKey.Numerical(v, v)
            }
        }
        return null
    }

    private fun parseOptionsFromText(text: String, allowBare: Boolean): Set<String>? {
        if (text.isEmpty()) return null
        val clauses = OPT_CLAUSE_CAPTURE_RE.findAll(text).toList()
        for (m in clauses.asReversed()) {
            val tail = m.groupValues[1].trim()
            val explicitOption = m.value.contains("option", ignoreCase = true) ||
                m.value.contains("choice", ignoreCase = true) ||
                tail.startsWith("(")
            val extracted = extractLettersFromClause(tail, allowDigits = explicitOption)
            if (extracted.isNotEmpty()) return extracted
        }
        OPT_COLONLESS_RE.findAll(text).lastOrNull()?.let { m ->
            digitOrLetterToOption(m.groupValues[1])?.let { return setOf(it) }
        }
        OPT_IS_CORRECT_RE.findAll(text).lastOrNull()?.let { m ->
            val parens = OPT_PAREN_RE.findAll(m.value).map { it.groupValues[1].uppercase(Locale.US) }.toSet()
            if (parens.isNotEmpty()) return parens
            val digits = OPT_DIGIT_RE.findAll(m.value).mapNotNull { digitOrLetterToOption(it.groupValues[1]) }.toSet()
            if (digits.isNotEmpty()) return digits
            val letters = OPT_LETTER_RE.findAll(OPT_FILLER_RE.replace(m.value, ""))
                .map { it.groupValues[1].uppercase(Locale.US) }
                .filter { it == "A" || it == "B" || it == "C" || it == "D" }
                .toSet()
            if (letters.isNotEmpty()) return letters
        }
        OPT_SINGLE_TRAILING_RE.find(text)?.let { m ->
            digitOrLetterToOption(m.groupValues[1])?.let { return setOf(it) }
        }
        if (allowBare) {
            val extracted = extractLettersFromClause(text, allowDigits = true)
            if (extracted.isNotEmpty()) return extracted
        }
        return null
    }

    private fun extractLettersFromClause(clause: String, allowDigits: Boolean = false): Set<String> {
        val trimmed = clause.trim().trimEnd('.', ',', ';', ':')
        if (trimmed.isEmpty()) return emptySet()
        val parens = OPT_PAREN_RE.findAll(trimmed).map { it.groupValues[1].uppercase(Locale.US) }.toSet()
        if (parens.isNotEmpty()) return parens
        val stripped = OPT_FILLER_RE.replace(trimmed, "")
        if (OPT_TOKEN_LIST_RE.matches(stripped)) {
            return OPT_LETTER_RE.findAll(stripped).map { it.groupValues[1].uppercase(Locale.US) }.toSet()
        }
        if (allowDigits && OPT_DIGIT_LIST_RE.matches(trimmed)) {
            return OPT_DIGIT_RE.findAll(trimmed).mapNotNull { digitOrLetterToOption(it.groupValues[1]) }.toSet()
        }
        return emptySet()
    }

    private fun headingToQuestionKind(heading: String): QuestionKind? {
        val lower = heading.lowercase(Locale.US)
        return when {
            "subjective" in lower || "fill in the blank" in lower || "true or false" in lower -> null
            "more than one" in lower || "multiple correct" in lower -> QuestionKind.MULTI_MCQ
            "single correct" in lower -> QuestionKind.SINGLE_MCQ
            "numerical" in lower || "integer" in lower -> QuestionKind.NUMERICAL
            else -> null
        }
    }

    fun normalizeExamSideUrl(rawHref: String): String? {
        val decoded = decodeEntities(rawHref.trim())
        if (decoded.isEmpty() || decoded.startsWith("#") || decoded.startsWith("javascript:", true)) return null
        val candidate = when {
            decoded.startsWith("https://", true) -> decoded
            decoded.startsWith("http://", true) -> "https://" + decoded.substring(7)
            decoded.startsWith("/") -> "$EXAMSIDE_ORIGIN$decoded"
            else -> return null
        }
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.US)?.trimEnd('.') ?: return null
        if (!ExamSideUrl.isBrowseHost(host)) return null
        if (!host.endsWith("examside.com")) return null
        val path = uri.rawPath?.trimEnd('/').orEmpty()
        if (path.isEmpty()) return null
        return "https://$host$path"
    }

    internal fun extractQuestionId(slug: String): String {
        val clean = slug.trim().trimEnd('/')
        val tail = clean.substringAfterLast('-')
        return if (tail.length >= 10 && tail.all { it.isLetterOrDigit() }) tail else clean.takeLast(64)
    }

    internal fun humanizeSlug(slug: String): String = slug
        .split('-')
        .filter { it.isNotEmpty() }
        .joinToString(" ") { part ->
            when (part.lowercase(Locale.US)) {
                "jee" -> "JEE"
                "iit" -> "IIT"
                else -> part.replaceFirstChar { it.uppercase(Locale.US) }
            }
        }

    /** Linear-time tag stripper (no regex backtracking). */
    internal fun plainText(htmlFragment: String): String {
        val sb = StringBuilder(htmlFragment.length.coerceAtMost(4096))
        var inTag = false
        for (ch in htmlFragment) {
            if (ch == '<') {
                inTag = true
                if (sb.isNotEmpty() && sb[sb.length - 1] != ' ') sb.append(' ')
            } else if (ch == '>') {
                inTag = false
            } else if (!inTag) {
                if (ch.isWhitespace()) {
                    if (sb.isNotEmpty() && sb[sb.length - 1] != ' ') sb.append(' ')
                } else {
                    sb.append(ch)
                }
            }
        }
        return decodeEntities(sb.toString()).trim()
    }

    private fun decodeEntities(s: String): String {
        if ('&' !in s) return s
        return s
            .replace("&amp;", "&")
            .replace("&nbsp;", " ")
            .replace("&#160;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&minus;", "−")
            .replace("&#8722;", "−")
            .replace("&ndash;", "–")
            .replace("&mdash;", "—")
    }

    // --- JSON serialization (R8-safe explicit string keys & enum ids) ---

    fun encodeAttempt(a: MockAttempt): JSONObject = JSONObject().apply {
        put("v", 3)
        put("attemptId", a.attemptId)
        put("title", a.title)
        put("exam", a.exam.id)
        put("patternId", a.patternId)
        put("patternTitle", a.patternTitle)
        put("difficulty", a.difficulty.id)
        put("createdAtMs", a.createdAtMs)
        if (a.submittedAtMs != null) put("submittedAtMs", a.submittedAtMs)
        put("durationSeconds", a.durationSeconds)
        put("remainingSeconds", a.remainingSeconds)
        put("hideMetaDuringTest", a.hideMetaDuringTest)
        put("phase", a.phase.id)
        put("currentIndex", a.currentIndex)
        put("warnings", JSONArray(a.warnings))
        if (a.integrity.isRecorded) put("integrity", a.integrity.encode())
        put("questions", JSONArray().apply { a.questions.forEach { put(encodeQuestion(it)) } })
    }

    fun decodeAttempt(obj: JSONObject): MockAttempt? = runCatching {
        val qArr = obj.optJSONArray("questions") ?: return@runCatching null
        val questions = ArrayList<MockQuestion>(qArr.length())
        for (i in 0 until qArr.length()) {
            val q = decodeQuestion(qArr.optJSONObject(i) ?: continue) ?: continue
            questions.add(q)
        }
        val warnArr = obj.optJSONArray("warnings")
        val warnings = ArrayList<String>()
        if (warnArr != null) {
            for (i in 0 until warnArr.length()) warnings.add(warnArr.optString(i))
        }
        val exam = JeeExam.fromId(obj.optString("exam"))
        val patternId = obj.optString("patternId", ExamPatterns.defaultFor(exam).id)
        val rawPhase = AttemptPhase.fromId(obj.optString("phase"))
        val safePhase = if (rawPhase == AttemptPhase.RUNNING) AttemptPhase.PAUSED else rawPhase
        MockAttempt(
            attemptId = obj.optString("attemptId").ifBlank { "att-${obj.optLong("createdAtMs")}" },
            title = obj.optString("title", "${exam.label} Mock"),
            exam = exam,
            patternId = patternId,
            patternTitle = obj.optString("patternTitle", ExamPatterns.byId(patternId)?.title ?: exam.label),
            createdAtMs = obj.optLong("createdAtMs", 0L),
            submittedAtMs = if (obj.has("submittedAtMs") && !obj.isNull("submittedAtMs")) obj.optLong("submittedAtMs") else null,
            durationSeconds = obj.optInt("durationSeconds", 180 * 60).coerceAtLeast(60),
            remainingSeconds = obj.optInt("remainingSeconds", 0).coerceAtLeast(0),
            hideMetaDuringTest = obj.optBoolean("hideMetaDuringTest", true),
            phase = safePhase,
            currentIndex = obj.optInt("currentIndex", 0).coerceIn(0, (questions.size - 1).coerceAtLeast(0)),
            questions = questions,
            warnings = warnings.filter { it.isNotBlank() },
            difficulty = DifficultyLevel.fromId(obj.optString("difficulty")),
            integrity = IntegrityReport.decode(obj.optJSONObject("integrity")),
        )
    }.getOrNull()

    private fun encodeQuestion(q: MockQuestion): JSONObject = JSONObject().apply {
        put("number", q.number)
        put("subject", q.subject.id)
        put("sectionIndex", q.sectionIndex)
        put("sectionCode", q.sectionCode)
        put("sectionTitle", q.sectionTitle)
        put("kind", q.kind.id)
        put("maxAttemptInSection", q.maxAttemptInSection)
        put("mFull", q.marking.full)
        put("mWrong", q.marking.wrong)
        put("mP3", q.marking.partial3)
        put("mP2", q.marking.partial2)
        put("mP1", q.marking.partial1)
        put("id", q.id)
        put("url", q.url)
        put("chapterSlug", q.chapterSlug)
        put("chapterTitle", q.chapterTitle)
        put("examLabel", q.examLabel)
        put("year", q.year)
        put("d", q.difficultyTier)
        put("visited", q.visited)
        put("marked", q.markedForReview)
        put("spentSeconds", q.spentSeconds)
        put("override", q.manualOverride.id)
        put("keyAuto", q.keyAutoDetected)
        put("respOpts", JSONArray(q.response.selectedOptions.sorted()))
        put("respNum", q.response.numericalText)
        when (val k = q.answerKey) {
            is AnswerKey.Options -> {
                put("keyType", "opt")
                put("keyOpts", JSONArray(k.correct.sorted()))
            }
            is AnswerKey.Numerical -> {
                put("keyType", "num")
                put("keyMin", k.min)
                put("keyMax", k.max)
            }
            null -> Unit
        }
    }

    private fun decodeQuestion(o: JSONObject): MockQuestion? {
        val url = normalizeExamSideUrl(o.optString("url")) ?: return null
        val opts = LinkedHashSet<String>()
        o.optJSONArray("respOpts")?.let { arr ->
            for (i in 0 until arr.length()) {
                val s = arr.optString(i).trim().uppercase(Locale.US)
                if (s == "A" || s == "B" || s == "C" || s == "D") opts.add(s)
            }
        }
        val key: AnswerKey? = when (o.optString("keyType")) {
            "opt" -> {
                val ks = LinkedHashSet<String>()
                o.optJSONArray("keyOpts")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i).trim().uppercase(Locale.US)
                        if (s == "A" || s == "B" || s == "C" || s == "D") ks.add(s)
                    }
                }
                if (ks.isEmpty()) null else AnswerKey.Options(ks)
            }
            "num" -> {
                val lo = o.optDouble("keyMin", Double.NaN)
                val hi = o.optDouble("keyMax", Double.NaN)
                if (lo.isFinite() && hi.isFinite()) AnswerKey.Numerical(lo, hi) else null
            }
            else -> null
        }
        return MockQuestion(
            number = o.optInt("number", 1),
            subject = JeeSubject.fromId(o.optString("subject")),
            sectionIndex = o.optInt("sectionIndex", 0),
            sectionCode = o.optString("sectionCode", "Sec A"),
            sectionTitle = o.optString("sectionTitle", "Single Correct MCQ"),
            kind = QuestionKind.fromId(o.optString("kind")),
            maxAttemptInSection = o.optInt("maxAttemptInSection", 1).coerceAtLeast(1),
            marking = MarkingScheme(
                full = o.optInt("mFull", 4),
                wrong = o.optInt("mWrong", -1),
                partial3 = o.optInt("mP3", 0),
                partial2 = o.optInt("mP2", 0),
                partial1 = o.optInt("mP1", 0),
            ),
            id = o.optString("id"),
            url = url,
            chapterSlug = o.optString("chapterSlug"),
            chapterTitle = o.optString("chapterTitle"),
            examLabel = o.optString("examLabel"),
            year = o.optInt("year", 0),
            answerKey = key,
            visited = o.optBoolean("visited", false),
            markedForReview = o.optBoolean("marked", false),
            response = UserResponse(opts, o.optString("respNum")),
            spentSeconds = o.optInt("spentSeconds", 0).coerceAtLeast(0),
            manualOverride = ManualOverride.fromId(o.optString("override")),
            keyAutoDetected = o.optBoolean("keyAuto", false),
            difficultyTier = o.optInt("d", 2).coerceIn(1, 3),
        )
    }

    fun encodeHistory(list: List<MockAttempt>): String =
        JSONArray().apply { list.forEach { put(encodeAttempt(it)) } }.toString()

    fun decodeHistory(raw: String): List<MockAttempt> = runCatching {
        val arr = JSONArray(raw)
        ArrayList<MockAttempt>(arr.length()).apply {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                decodeAttempt(obj)?.let(::add)
            }
        }
    }.getOrDefault(emptyList())

    fun encodeIndexCache(fetchedAtMs: Long, items: List<IndexedPyq>): String = JSONObject().apply {
        put("v", INDEX_CACHE_VERSION)
        put("fetchedAtMs", fetchedAtMs)
        put("items", JSONArray().apply {
            items.forEach { q ->
                put(
                    JSONObject().apply {
                        put("id", q.id)
                        put("url", q.url)
                        put("kind", q.kind.id)
                        put("subject", q.subject.id)
                        put("chapterSlug", q.chapterSlug)
                        put("chapterTitle", q.chapterTitle)
                        put("examLabel", q.examLabel)
                        put("year", q.year)
                        put("d", q.difficultyTier)
                    },
                )
            }
        })
    }.toString()

    fun decodeIndexCache(raw: String, nowMs: Long, maxAgeMs: Long): List<IndexedPyq>? = runCatching {
        val obj = JSONObject(raw)
        if (obj.optInt("v", 1) < INDEX_CACHE_VERSION) return@runCatching null
        val ts = obj.optLong("fetchedAtMs", 0L)
        if (ts <= 0L || nowMs - ts > maxAgeMs) return@runCatching null
        val arr = obj.optJSONArray("items") ?: return@runCatching null
        val out = ArrayList<IndexedPyq>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = normalizeExamSideUrl(o.optString("url")) ?: continue
            out.add(
                IndexedPyq(
                    id = o.optString("id"),
                    url = url,
                    kind = QuestionKind.fromId(o.optString("kind")),
                    subject = JeeSubject.fromId(o.optString("subject")),
                    chapterSlug = o.optString("chapterSlug"),
                    chapterTitle = o.optString("chapterTitle"),
                    examLabel = o.optString("examLabel"),
                    year = o.optInt("year", 0),
                    difficultyTier = o.optInt("d", 2).coerceIn(1, 3),
                ),
            )
        }
        out
    }.getOrNull()

    fun encodePapersCache(fetchedAtMs: Long, papers: List<PastPaperRef>): String = JSONObject().apply {
        put("v", 1)
        put("fetchedAtMs", fetchedAtMs)
        put("items", JSONArray().apply {
            papers.forEach { p ->
                put(
                    JSONObject().apply {
                        put("exam", p.exam.id)
                        put("title", p.title)
                        put("slug", p.slug)
                        put("year", p.year)
                        put("date", p.dateLabel)
                    },
                )
            }
        })
    }.toString()

    fun decodePapersCache(raw: String, nowMs: Long, maxAgeMs: Long): List<PastPaperRef>? = runCatching {
        val obj = JSONObject(raw)
        val ts = obj.optLong("fetchedAtMs", 0L)
        if (ts <= 0L || nowMs - ts > maxAgeMs) return@runCatching null
        val arr = obj.optJSONArray("items") ?: return@runCatching null
        val out = ArrayList<PastPaperRef>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val slug = o.optString("slug").trim()
            if (slug.isEmpty()) continue
            out.add(
                PastPaperRef(
                    exam = JeeExam.fromId(o.optString("exam")),
                    title = o.optString("title").ifBlank { humanizeSlug(slug) },
                    slug = slug,
                    year = o.optInt("year", 0),
                    dateLabel = o.optString("date"),
                ),
            )
        }
        out
    }.getOrNull()
}
