package com.xnotes.platform

import org.json.JSONObject

/**
 * Real-time API usage and rate-limit snapshot populated strictly from actual
 * NVIDIA HTTP response headers and response usage objects. Never fabricates quotas.
 */
data class NvidiaApiUsage(
    val provider: String = "NVIDIA AI",
    val model: String = "",
    val connectionStatus: String = "Idle",
    val lastRequestStatus: String = "None",
    val requestLimit: String? = null,
    val requestsRemaining: String? = null,
    val tokenLimit: String? = null,
    val tokensRemaining: String? = null,
    val lastPromptTokens: Int? = null,
    val lastCompletionTokens: Int? = null,
    val lastTotalTokens: Int? = null,
    val resetTime: String? = null,
    val retryAfterSeconds: String? = null,
    val isRateLimited: Boolean = false,
)

/** Explicit lifecycle states for a chat request. */
enum class AiRequestPhase(val label: String) {
    IDLE("Idle"),
    SENDING("Sending..."),
    CONNECTING("Connecting..."),
    THINKING("Thinking..."),
    GENERATING("Answering..."),
    COMPLETED("Completed"),
    ERROR("Error"),
    RATE_LIMITED("Rate limited"),
    CANCELLED("Cancelled"),
}

sealed class SseEvent {
    data class ThinkingDelta(val text: String) : SseEvent()
    data class AnswerDelta(val text: String) : SseEvent()
    data class UsageUpdate(val promptTokens: Int?, val completionTokens: Int?, val totalTokens: Int?) : SseEvent()
    data object Done : SseEvent()
}

/**
 * Pure, deterministic SSE + `<think>` stream parser for NVIDIA NIM OpenAI-compatible responses.
 * Strictly separates internal reasoning (`thinkingContent`) from user-facing `answerContent`.
 */
class NvidiaSseParser {
    private var inThinkTag = false
    private val tagBuffer = StringBuilder()

    /**
     * Parses a single SSE line (e.g. `data: {...}` or `data: [DONE]`).
     * Returns 0..N structured events. Malformed JSON lines are safely ignored.
     */
    fun parseLine(line: String): List<SseEvent> {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("data:")) return emptyList()
        val data = trimmed.removePrefix("data:").trim()
        if (data.isEmpty()) return emptyList()
        if (data == "[DONE]") return listOf(SseEvent.Done)

        val root = runCatching { JSONObject(data) }.getOrNull() ?: return emptyList()
        val out = ArrayList<SseEvent>(2)

        // Optional token usage block
        val usage = root.optJSONObject("usage")
        if (usage != null) {
            val pt = if (!usage.isNull("prompt_tokens")) usage.optInt("prompt_tokens") else null
            val ct = if (!usage.isNull("completion_tokens")) usage.optInt("completion_tokens") else null
            val tt = if (!usage.isNull("total_tokens")) usage.optInt("total_tokens") else null
            if (pt != null || ct != null || tt != null) {
                out.add(SseEvent.UsageUpdate(pt, ct, tt))
            }
        }

        val delta = root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: return out

        // 1. Dedicated reasoning field (e.g. DeepSeek-R1 / Nemotron / QwQ)
        val rPart = if (!delta.isNull("reasoning_content")) delta.optString("reasoning_content", "") else ""
        if (rPart.isNotEmpty() && rPart != "null") {
            out.add(SseEvent.ThinkingDelta(rPart))
        }

        // 2. Final answer content field (also strips/routes inline <think>...</think> if present)
        val cPart = if (!delta.isNull("content")) delta.optString("content", "") else ""
        if (cPart.isNotEmpty() && cPart != "null") {
            routeContentChunk(cPart, out)
        }

        return out
    }

    /** Flushes any buffered partial tag characters at stream end. */
    fun flush(): List<SseEvent> {
        if (tagBuffer.isEmpty()) return emptyList()
        val rem = tagBuffer.toString()
        tagBuffer.setLength(0)
        return listOf(if (inThinkTag) SseEvent.ThinkingDelta(rem) else SseEvent.AnswerDelta(rem))
    }

    private fun routeContentChunk(chunk: String, out: MutableList<SseEvent>) {
        tagBuffer.append(chunk)
        val thinkOut = StringBuilder()
        val answerOut = StringBuilder()

        while (tagBuffer.isNotEmpty()) {
            val s = tagBuffer.toString()
            if (!inThinkTag) {
                val openIdx = s.indexOf("<think>")
                if (openIdx >= 0) {
                    if (openIdx > 0) answerOut.append(s.substring(0, openIdx))
                    tagBuffer.delete(0, openIdx + 7)
                    inThinkTag = true
                } else {
                    // Keep potential partial "<think>" suffix buffered across chunk boundaries
                    val keep = partialTagSuffixLength(s, "<think>")
                    val emitLen = s.length - keep
                    if (emitLen > 0) {
                        answerOut.append(s.substring(0, emitLen))
                        tagBuffer.delete(0, emitLen)
                    }
                    break
                }
            } else {
                val closeIdx = s.indexOf("</think>")
                if (closeIdx >= 0) {
                    if (closeIdx > 0) thinkOut.append(s.substring(0, closeIdx))
                    tagBuffer.delete(0, closeIdx + 8)
                    inThinkTag = false
                } else {
                    val keep = partialTagSuffixLength(s, "</think>")
                    val emitLen = s.length - keep
                    if (emitLen > 0) {
                        thinkOut.append(s.substring(0, emitLen))
                        tagBuffer.delete(0, emitLen)
                    }
                    break
                }
            }
        }

        if (thinkOut.isNotEmpty()) out.add(SseEvent.ThinkingDelta(thinkOut.toString()))
        if (answerOut.isNotEmpty()) out.add(SseEvent.AnswerDelta(answerOut.toString()))
    }

    private fun partialTagSuffixLength(text: String, tag: String): Int {
        val maxCheck = minOf(text.length, tag.length - 1)
        for (len in maxCheck downTo 1) {
            if (text.endsWith(tag.substring(0, len))) return len
        }
        return 0
    }

    companion object {
        /**
         * Case-insensitively extracts real rate-limit headers from an HTTP response,
         * preserving previous known values when a subsequent response omits them.
         */
        fun updateUsageFromHeaders(
            previous: NvidiaApiUsage,
            headers: Map<String, List<String>>,
            model: String,
            httpCode: Int,
        ): NvidiaApiUsage {
            val lower = HashMap<String, String>(headers.size)
            for ((k, v) in headers) {
                if (k != null && v.isNotEmpty()) {
                    lower[k.lowercase()] = v.first().trim()
                }
            }
            fun firstOf(vararg keys: String): String? =
                keys.firstNotNullOfOrNull { lower[it]?.takeIf { s -> s.isNotBlank() } }

            val reqLimit = firstOf("x-ratelimit-limit-requests", "ratelimit-limit", "x-ratelimit-limit") ?: previous.requestLimit
            val reqRem = firstOf("x-ratelimit-remaining-requests", "ratelimit-remaining", "x-ratelimit-remaining") ?: previous.requestsRemaining
            val tokLimit = firstOf("x-ratelimit-limit-tokens") ?: previous.tokenLimit
            val tokRem = firstOf("x-ratelimit-remaining-tokens") ?: previous.tokensRemaining
            val reset = firstOf("x-ratelimit-reset-requests", "ratelimit-reset", "x-ratelimit-reset") ?: previous.resetTime
            val retryAfter = firstOf("retry-after")

            val rateLimited = httpCode == 429
            val connStatus = when {
                httpCode in 200..299 -> "Connected"
                httpCode == 401 || httpCode == 403 -> "Auth error"
                httpCode == 429 -> "Rate limited"
                else -> "Error ($httpCode)"
            }
            return previous.copy(
                model = model,
                connectionStatus = connStatus,
                lastRequestStatus = "HTTP $httpCode",
                requestLimit = reqLimit,
                requestsRemaining = reqRem,
                tokenLimit = tokLimit,
                tokensRemaining = tokRem,
                resetTime = reset,
                retryAfterSeconds = if (rateLimited) retryAfter else null,
                isRateLimited = rateLimited,
            )
        }

        /** Maps HTTP status codes to clear, user-friendly error messages without leaking secrets. */
        fun mapHttpError(code: Int, model: String, retryAfter: String?, bodyMessage: String?): String {
            return when (code) {
                400 -> bodyMessage?.ifBlank { null } ?: "Invalid request (HTTP 400). Check your prompt or model."
                401 -> "Authentication failed (HTTP 401). Check your NVIDIA nvapi-... key in Settings."
                403 -> "Access denied (HTTP 403). Your NVIDIA account may not have access to '$model'."
                404 -> "Model '$model' not found (HTTP 404). Pick another model from the dropdown."
                408 -> "Request timed out (HTTP 408). Please try again."
                429 -> {
                    val retryHint = if (!retryAfter.isNullOrBlank()) " Retry after ${retryAfter}s." else " Wait a moment and retry."
                    "NVIDIA API rate limit reached (HTTP 429).$retryHint"
                }
                500, 502, 503, 504 -> "Temporary NVIDIA server error (HTTP $code). Please retry in a moment."
                else -> bodyMessage?.ifBlank { null } ?: "NVIDIA API error (HTTP $code)."
            }
        }
    }
}
