package com.xnotes.ui

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/** Routing outcome for a URL encountered inside the embedded ExamSIDE WebView. */
internal sealed class ExamSideNavigation {
    data object Allow : ExamSideNavigation()
    data class UpgradeHttps(val url: String) : ExamSideNavigation()
    data class DownloadPdf(val url: String) : ExamSideNavigation()
    data class OpenExternal(val url: String) : ExamSideNavigation()
    data object Block : ExamSideNavigation()
}

/**
 * Pure-Kotlin URL routing, redirect-host validation, and PDF naming rules for ExamSIDE.
 * Kept free of `android.*` types so it can be exercised directly by JVM unit tests.
 */
internal object ExamSideUrl {
    const val HOME_URL = "https://questions.examside.com/"
    const val MAX_REDIRECTS = 5
    private const val MAX_STEM_LENGTH = 96

    private val GENERIC_STEM = Regex(
        "^(en|hi|english|hindi|paper|chapter|document|file|download)(-(dark|light|en|hi|[0-9a-f]{6,}))*$",
        RegexOption.IGNORE_CASE,
    )
    private val TRAILING_HASH = Regex("-[0-9a-f]{8,}$", RegexOption.IGNORE_CASE)
    private val ORDINAL = Regex("^\\d+(st|nd|rd|th)$", RegexOption.IGNORE_CASE)
    private val SKIP_SEGMENTS = setOf("download", "downloads", "paper", "papers", "chapter", "chapters", "pyq-pdf", "past-years", "year-wise", "pdf")
    private val UNSAFE_CHARS = Regex("[\\\\/:*?\"<>|\\r\\n\\t]+")
    private val MULTI_SPACE = Regex("\\s+")
    private val CD_FILENAME_STAR = Regex("filename\\*\\s*=\\s*(?:UTF-8''|utf-8''|\"UTF-8''|\"utf-8'')([^;\"\\r\\n]+)", RegexOption.IGNORE_CASE)
    private val CD_FILENAME = Regex("filename\\s*=\\s*(?:\"([^\"]+)\"|([^;\\r\\n]+))", RegexOption.IGNORE_CASE)

    private val ACRONYMS = setOf(
        "jee", "neet", "gate", "cse", "ece", "ee", "me", "ce", "pi", "da",
        "upsc", "nda", "ssc", "cgl", "chsl", "gd", "cbse", "rrb", "ntpc",
        "ctet", "ibps", "mht", "cet", "bitsat", "comedk", "wb", "wbjee",
        "kcet", "viteee", "ap", "eapcet", "ts", "eamcet", "iat", "iiser",
        "nest", "niser", "kvpy", "sa", "sb", "sx", "met", "aiims", "jipmer",
        "aieee", "ug", "pg", "pyq", "pdf", "iit", "nit", "iiit",
    )

    fun normalizeHost(host: String?): String =
        host?.trim()?.lowercase(Locale.ROOT)?.trimEnd('.').orEmpty()

    /** Hosts permitted to render as top-level pages inside the embedded WebView. */
    fun isBrowseHost(host: String?): Boolean {
        val h = normalizeHost(host)
        return h == "examside.com" || h.endsWith(".examside.com") ||
            h == "examgoal.com" || h.endsWith(".examgoal.com")
    }

    /**
     * Hosts permitted for direct PDF downloads and HTTP redirects. Includes `*.examgoal.net`
     * because `pdf.questions.examgoal.com/download/...` redirects to `pdf-cdn.examgoal.net`.
     */
    fun isDownloadHost(host: String?): Boolean {
        val h = normalizeHost(host)
        return isBrowseHost(h) || h == "examgoal.net" || h.endsWith(".examgoal.net")
    }

    /** Only send first-party WebView cookies to browse hosts, never to the public CDN. */
    fun shouldSendCookiesTo(host: String?): Boolean = isBrowseHost(host)

    fun looksLikePdf(url: String, mimeType: String? = null): Boolean {
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)
        if (mime == "application/pdf") return true
        return url.substringBefore('?').substringBefore('#').endsWith(".pdf", ignoreCase = true)
    }

    fun classifyNavigation(url: String, isForMainFrame: Boolean): ExamSideNavigation {
        val uri = runCatching { URI(url) }.getOrNull() ?: return ExamSideNavigation.Block
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return ExamSideNavigation.Block
        if (scheme != "https" && scheme != "http") return ExamSideNavigation.Block
        val host = normalizeHost(uri.host)
        if (host.isEmpty()) return ExamSideNavigation.Block
        val httpsUrl = if (scheme == "http") "https://" + url.substring(7) else url

        if (isDownloadHost(host) && looksLikePdf(url, null)) {
            return ExamSideNavigation.DownloadPdf(httpsUrl)
        }
        if (isBrowseHost(host)) {
            return if (scheme == "http") ExamSideNavigation.UpgradeHttps(httpsUrl) else ExamSideNavigation.Allow
        }
        return if (isForMainFrame) ExamSideNavigation.OpenExternal(url) else ExamSideNavigation.Allow
    }

    fun isSafeRedirectTarget(scheme: String?, host: String?): Boolean =
        scheme?.equals("https", ignoreCase = true) == true && isDownloadHost(host)

    fun displayLocation(url: String): String {
        val uri = runCatching { URI(url) }.getOrNull() ?: return url
        val host = normalizeHost(uri.host).removePrefix("www.")
        if (host.isEmpty()) return url
        val path = uri.path?.trimEnd('/').orEmpty()
        return if (path.isEmpty()) host else "$host$path"
    }

    fun extractContentDispositionFilename(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val star = CD_FILENAME_STAR.find(header)?.groupValues?.getOrNull(1)?.trim()
        val raw = star ?: CD_FILENAME.find(header)?.let { m ->
            m.groupValues[1].ifBlank { m.groupValues[2] }.trim()
        } ?: return null
        val decoded = decodeSegment(raw)
        val leaf = decoded.substringAfterLast('/').substringAfterLast('\\').trim()
        return leaf.ifEmpty { null }
    }

    fun isGenericPdfStem(stem: String): Boolean {
        val trimmed = stem.trim()
        return trimmed.isEmpty() || GENERIC_STEM.matches(trimmed)
    }

    /**
     * Derives a clean, human-readable note name for a downloaded ExamSIDE / ExamGOAL PDF.
     * Prefers a non-generic `Content-Disposition` filename; otherwise turns URLs like
     * `.../jee-main-2026-online-8th-april-evening-shift/en-dark.pdf` into
     * `"JEE Main 2026 Online 8th April Evening Shift (Dark)"` instead of `"en-dark"`.
     */
    fun derivePdfStem(
        originalUrl: String,
        finalUrl: String? = null,
        contentDisposition: String? = null,
    ): String {
        val fromHeader = extractContentDispositionFilename(contentDisposition)
            ?.let(::stripPdfExtension)
            ?.let(::sanitizeStem)
        if (!fromHeader.isNullOrBlank() && !isGenericPdfStem(fromHeader)) {
            return fromHeader.take(MAX_STEM_LENGTH).trim()
        }

        val candidates = listOfNotNull(originalUrl, finalUrl)
        var qualifierTokens = emptyList<String>()
        for (candidate in candidates) {
            val segments = pathSegments(candidate)
            if (segments.isEmpty()) continue
            val lastStem = stripPdfExtension(decodeSegment(segments.last()))
            if (qualifierTokens.isEmpty() && isGenericPdfStem(lastStem)) {
                qualifierTokens = qualifiersFrom(lastStem)
            }
            if (!isGenericPdfStem(lastStem)) {
                val cleaned = lastStem.replace(TRAILING_HASH, "")
                val formatted = sanitizeStem(formatSlug(cleaned))
                if (formatted.isNotBlank()) return formatted.take(MAX_STEM_LENGTH).trim()
            }
            for (idx in segments.lastIndex - 1 downTo 0) {
                val seg = decodeSegment(segments[idx]).trim()
                val lower = seg.lowercase(Locale.ROOT)
                if (seg.isEmpty() || lower in SKIP_SEGMENTS || isGenericPdfStem(seg)) continue
                val base = sanitizeStem(formatSlug(seg))
                if (base.isNotBlank()) {
                    val suffix = if (qualifierTokens.isEmpty()) "" else " (${qualifierTokens.joinToString(", ")})"
                    val budget = (MAX_STEM_LENGTH - suffix.length).coerceAtLeast(16)
                    return (base.take(budget).trim() + suffix).trim()
                }
            }
        }
        return "ExamSIDE"
    }

    private fun pathSegments(url: String): List<String> {
        val rawPath = runCatching { URI(url).rawPath }.getOrNull()
            ?: url.substringBefore('?').substringBefore('#').substringAfter("://", "").substringAfter('/', "")
        return rawPath.split('/').filter { it.isNotEmpty() }
    }

    private fun stripPdfExtension(name: String): String =
        if (name.endsWith(".pdf", ignoreCase = true)) name.dropLast(4) else name

    private fun decodeSegment(value: String): String =
        runCatching { URLDecoder.decode(value.replace("+", "%2B"), "UTF-8") }.getOrDefault(value)

    private fun qualifiersFrom(genericStem: String): List<String> {
        val parts = genericStem.lowercase(Locale.ROOT).split('-')
        val out = mutableListOf<String>()
        if (parts.firstOrNull() == "hi" || parts.firstOrNull() == "hindi") out += "Hindi"
        if ("dark" in parts) out += "Dark"
        return out
    }

    private fun formatSlug(slug: String): String = slug
        .split('-', '_', ' ')
        .filter { it.isNotEmpty() }
        .joinToString(" ") { token ->
            val lower = token.lowercase(Locale.ROOT)
            when {
                lower in ACRONYMS -> lower.uppercase(Locale.ROOT)
                ORDINAL.matches(lower) -> lower
                else -> lower.replaceFirstChar { it.titlecase(Locale.ROOT) }
            }
        }

    private fun sanitizeStem(raw: String): String = raw
        .replace(UNSAFE_CHARS, " ")
        .replace(MULTI_SPACE, " ")
        .trim()
}
