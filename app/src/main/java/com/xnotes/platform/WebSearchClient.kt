package com.xnotes.platform

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class WebSearchHit(
    val title: String,
    val url: String,
    val snippet: String,
)

data class WebSearchResponse(
    val provider: String,
    val hits: List<WebSearchHit>,
    val note: String? = null,
)

/**
 * Grounded web search client for NVIDIA AI:
 * 1. Tries Tavily API first (if user entered a Tavily API key).
 * 2. If Tavily is not configured OR its quota is exhausted (HTTP 402/429/432/error),
 *    falls back to user's SearXNG URL template:
 *    `https://<site>.com/search?q=YOUR_QUERY&format=json`
 *    (with generous timeout since public SearXNG instances can take time to load).
 */
object WebSearchClient {
    private const val PREFS = "notepad_web_search"
    private const val KEY_ENABLED = "search_enabled"
    private const val KEY_TAVILY_KEY = "tavily_api_key"
    private const val KEY_SEARXNG_TEMPLATE = "searxng_url_template"
    private const val TAVILY_ENDPOINT = "https://api.tavily.com/search"

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun getTavilyKey(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_TAVILY_KEY, "").orEmpty().trim()

    fun setTavilyKey(context: Context, key: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_TAVILY_KEY, key.trim()).apply()
    }

    fun getSearxngTemplate(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_SEARXNG_TEMPLATE, "").orEmpty().trim()

    fun setSearxngTemplate(context: Context, template: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_SEARXNG_TEMPLATE, template.trim()).apply()
    }

    fun isConfigured(context: Context): Boolean =
        getTavilyKey(context).isNotEmpty() || getSearxngTemplate(context).isNotEmpty()

    suspend fun search(
        context: Context,
        query: String,
        maxResults: Int = 5,
        onStatus: (String) -> Unit = {},
    ): WebSearchResponse = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim().take(300)
        if (cleanQuery.isEmpty()) return@withContext WebSearchResponse("None", emptyList())

        val tavilyKey = getTavilyKey(context)
        val searxTemplate = getSearxngTemplate(context)
        var tavilyFailureNote: String? = null

        // 1. Try Tavily first
        if (tavilyKey.isNotEmpty()) {
            onStatus("Searching web via Tavily...")
            try {
                val hits = searchTavily(tavilyKey, cleanQuery, maxResults)
                if (hits.isNotEmpty()) {
                    onStatus("Found ${hits.size} sources via Tavily")
                    return@withContext WebSearchResponse("Tavily", hits)
                }
                tavilyFailureNote = "Tavily returned no results"
            } catch (e: Exception) {
                tavilyFailureNote = e.message ?: "Tavily unavailable"
                if (searxTemplate.isNotEmpty()) {
                    onStatus("Tavily unavailable (${tavilyFailureNote.take(40)}), switching to SearXNG...")
                }
            }
        }

        // 2. Fall back to SearXNG only if Tavily was not set or failed/exhausted
        if (searxTemplate.isNotEmpty()) {
            onStatus("Searching via SearXNG (may take a moment to load)...")
            try {
                val hits = searchSearxng(searxTemplate, cleanQuery, maxResults)
                if (hits.isNotEmpty()) {
                    onStatus("Found ${hits.size} sources via SearXNG")
                    return@withContext WebSearchResponse(
                        provider = "SearXNG",
                        hits = hits,
                        note = tavilyFailureNote,
                    )
                }
                return@withContext WebSearchResponse("SearXNG", emptyList(), "SearXNG returned no results")
            } catch (e: Exception) {
                return@withContext WebSearchResponse(
                    provider = "SearXNG",
                    hits = emptyList(),
                    note = "SearXNG error: ${e.message?.take(80)}",
                )
            }
        }

        WebSearchResponse(
            provider = "None",
            hits = emptyList(),
            note = tavilyFailureNote ?: "Add a Tavily API key or SearXNG URL in Settings to enable Web Search.",
        )
    }

    private fun searchTavily(apiKey: String, query: String, maxResults: Int): List<WebSearchHit> {
        val payload = JSONObject()
            .put("api_key", apiKey)
            .put("query", query)
            .put("search_depth", "basic")
            .put("max_results", maxResults)
            .put("include_answer", false)

        val conn = (URL(TAVILY_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 15_000
            readTimeout = 20_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }
        try {
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code == 402 || code == 429 || code == 432) {
                throw IOException("Tavily quota used up (HTTP $code)")
            }
            if (code !in 200..299) {
                throw IOException("Tavily HTTP $code")
            }
            val arr = JSONObject(body).optJSONArray("results") ?: JSONArray()
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("title").trim()
                    val url = o.optString("url").trim()
                    val content = o.optString("content").trim()
                    if (title.isNotEmpty() || content.isNotEmpty()) {
                        add(WebSearchHit(title = title.ifEmpty { url }, url = url, snippet = content.take(400)))
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun searchSearxng(template: String, query: String, maxResults: Int): List<WebSearchHit> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val resolvedUrl = when {
            template.contains("YOUR_QUERY") -> template.replace("YOUR_QUERY", encoded)
            template.contains("{query}") -> template.replace("{query}", encoded)
            template.contains("%s") -> template.replace("%s", encoded)
            template.contains("q=") -> template + encoded
            else -> {
                val sep = if (template.contains("?")) "&" else "?"
                "${template}${sep}q=$encoded&format=json"
            }
        }
        val conn = (URL(resolvedUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20_000
            readTimeout = 30_000 // SearXNG instances can take time to load
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "NotepadLite/0.9.14")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IOException("SearXNG HTTP $code")
            val arr = JSONObject(body).optJSONArray("results") ?: JSONArray()
            return buildList {
                for (i in 0 until minOf(arr.length(), maxResults)) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("title").trim()
                    val url = o.optString("url").trim()
                    val content = o.optString("content").trim()
                    if (title.isNotEmpty() || content.isNotEmpty()) {
                        add(WebSearchHit(title = title.ifEmpty { url }, url = url, snippet = content.take(400)))
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    fun formatForPrompt(res: WebSearchResponse): String {
        if (res.hits.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("Web Search Results (via ${res.provider}):\n")
        res.hits.forEachIndexed { idx, hit ->
            sb.append("[${idx + 1}] ${hit.title}\nURL: ${hit.url}\n${hit.snippet}\n\n")
        }
        sb.append("Use these verified search results to ground your answer and cite sources as [1], [2], etc. when relevant.")
        return sb.toString()
    }
}
