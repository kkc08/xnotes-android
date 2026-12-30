package com.xnotes.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NvidiaSseParserTest {

    @Test
    fun progressiveAnswerStreaming_preservesOrderAndNoDuplicates() {
        val parser = NvidiaSseParser()
        val lines = listOf(
            """data: {"choices":[{"delta":{"content":"Hello "}}]}""",
            "",
            """data: {"choices":[{"delta":{"content":"world!"}}]}""",
            "data: [DONE]",
        )
        val answer = StringBuilder()
        var done = false
        for (l in lines) {
            for (ev in parser.parseLine(l)) {
                when (ev) {
                    is SseEvent.AnswerDelta -> answer.append(ev.text)
                    is SseEvent.Done -> done = true
                    else -> {}
                }
            }
        }
        assertTrue(done)
        assertEquals("Hello world!", answer.toString())
    }

    @Test
    fun strictSeparation_reasoningNeverLeaksIntoAnswer() {
        val parser = NvidiaSseParser()
        val lines = listOf(
            """data: {"choices":[{"delta":{"reasoning_content":"Internal step 1. "}}]}""",
            """data: {"choices":[{"delta":{"reasoning_content":"Internal step 2."}}]}""",
            """data: {"choices":[{"delta":{"content":"Final answer is 42."}}]}""",
            "data: [DONE]",
        )
        val thinking = StringBuilder()
        val answer = StringBuilder()
        for (l in lines) {
            for (ev in parser.parseLine(l)) {
                when (ev) {
                    is SseEvent.ThinkingDelta -> thinking.append(ev.text)
                    is SseEvent.AnswerDelta -> answer.append(ev.text)
                    else -> {}
                }
            }
        }
        assertEquals("Internal step 1. Internal step 2.", thinking.toString())
        assertEquals("Final answer is 42.", answer.toString())
        assertFalse(answer.toString().contains("Internal step"))
    }

    @Test
    fun inlineThinkTagsSplitAcrossChunks_areSeparatedCleanly() {
        val parser = NvidiaSseParser()
        val chunks = listOf("<thi", "nk>secret plan</th", "ink>Visible answer")
        val thinking = StringBuilder()
        val answer = StringBuilder()
        for (c in chunks) {
            val line = """data: {"choices":[{"delta":{"content":"$c"}}]}"""
            for (ev in parser.parseLine(line)) {
                when (ev) {
                    is SseEvent.ThinkingDelta -> thinking.append(ev.text)
                    is SseEvent.AnswerDelta -> answer.append(ev.text)
                    else -> {}
                }
            }
        }
        for (ev in parser.flush()) {
            when (ev) {
                is SseEvent.ThinkingDelta -> thinking.append(ev.text)
                is SseEvent.AnswerDelta -> answer.append(ev.text)
                else -> {}
            }
        }
        assertEquals("secret plan", thinking.toString())
        assertEquals("Visible answer", answer.toString())
    }

    @Test
    fun malformedJsonAndNullContent_doNotCrashOrEmitNull() {
        val parser = NvidiaSseParser()
        assertTrue(parser.parseLine("data: {broken json").isEmpty())
        assertTrue(parser.parseLine("""data: {"choices":[{"delta":{"content":null}}]}""").isEmpty())
        assertEquals(listOf(SseEvent.Done), parser.parseLine("data: [DONE]"))
    }

    @Test
    fun rateLimitHeaders_caseInsensitiveAndPreservesPreviousWhenMissing() {
        val first = NvidiaSseParser.updateUsageFromHeaders(
            previous = NvidiaApiUsage(),
            headers = mapOf(
                "X-RateLimit-Limit" to listOf("40"),
                "x-ratelimit-remaining" to listOf("37"),
                "RateLimit-Reset" to listOf("60s"),
            ),
            model = "meta/llama-3.3-70b-instruct",
            httpCode = 200,
        )
        assertEquals("40", first.requestLimit)
        assertEquals("37", first.requestsRemaining)
        assertEquals("60s", first.resetTime)
        assertEquals("Connected", first.connectionStatus)
        assertFalse(first.isRateLimited)

        // Subsequent response with no rate-limit headers preserves last known values
        val second = NvidiaSseParser.updateUsageFromHeaders(
            previous = first,
            headers = emptyMap(),
            model = "meta/llama-3.3-70b-instruct",
            httpCode = 200,
        )
        assertEquals("40", second.requestLimit)
        assertEquals("37", second.requestsRemaining)

        // HTTP 429 with Retry-After
        val limited = NvidiaSseParser.updateUsageFromHeaders(
            previous = second,
            headers = mapOf("Retry-After" to listOf("15")),
            model = "meta/llama-3.3-70b-instruct",
            httpCode = 429,
        )
        assertTrue(limited.isRateLimited)
        assertEquals("15", limited.retryAfterSeconds)
        assertEquals("Rate limited", limited.connectionStatus)

        // Fresh usage with no headers never fabricates numbers
        val empty = NvidiaSseParser.updateUsageFromHeaders(
            previous = NvidiaApiUsage(),
            headers = emptyMap(),
            model = "meta/llama-3.3-70b-instruct",
            httpCode = 200,
        )
        assertNull(empty.requestLimit)
        assertNull(empty.requestsRemaining)
    }

    @Test
    fun httpErrorMapping_coversAllStandardCodes() {
        assertTrue(NvidiaSseParser.mapHttpError(401, "m", null, null).contains("401"))
        assertTrue(NvidiaSseParser.mapHttpError(403, "m", null, null).contains("403"))
        assertTrue(NvidiaSseParser.mapHttpError(404, "m", null, null).contains("404"))
        assertTrue(NvidiaSseParser.mapHttpError(408, "m", null, null).contains("408"))
        assertTrue(NvidiaSseParser.mapHttpError(429, "m", "12", null).contains("12s"))
        assertTrue(NvidiaSseParser.mapHttpError(503, "m", null, null).contains("503"))
    }
}
