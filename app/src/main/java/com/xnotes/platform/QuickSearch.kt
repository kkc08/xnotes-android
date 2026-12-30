package com.xnotes.platform

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build

private const val MAX_QUERY_CHARS = 1000
private const val GOOGLE_SEARCH_BASE = "https://www.google.com/search?q="
private const val BROWSER_PROBE_URL = "https://example.com"

/** Process-wide hook toggled by an active protected mock exam to prevent web-search lookups. */
object QuickSearchGuard {
    @Volatile
    var blockedForActiveExam: Boolean = false

    @Volatile
    var onBlocked: (() -> Unit)? = null
}

/** Normalize selected note or canvas text into a single-line query, or null when blank. */
fun normalizeSearchQuery(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val collapsed = raw.trim().replace(Regex("\\s+"), " ")
    return collapsed.take(MAX_QUERY_CHARS).trimEnd().ifEmpty { null }
}

/**
 * Open [rawText] in the user's default browser to search directly.
 *
 * Resolves the default browsable-HTTPS browser package first so Android opens the browser
 * itself instead of intercepting into a non-browser search app. Tries [Intent.ACTION_WEB_SEARCH]
 * on that browser first (so it uses the browser's own configured search engine), then falls back
 * to an HTTPS search URL in the same browser, then to the system default browser/search handler.
 */
fun openQuickWebSearch(context: Context, rawText: String?): Boolean {
    if (QuickSearchGuard.blockedForActiveExam) {
        QuickSearchGuard.onBlocked?.invoke()
        return false
    }
    val query = normalizeSearchQuery(rawText) ?: return false
    val pm = (context.applicationContext ?: context).packageManager
    val browserPkg = resolveDefaultBrowser(pm)
    val searchUri = Uri.parse(GOOGLE_SEARCH_BASE + Uri.encode(query))

    if (browserPkg != null) {
        val webSearch = Intent(Intent.ACTION_WEB_SEARCH)
            .putExtra(SearchManager.QUERY, query)
            .setPackage(browserPkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (resolveDefault(pm, webSearch) != null && runCatching { context.startActivity(webSearch) }.isSuccess) {
            return true
        }
        val viewInBrowser = Intent(Intent.ACTION_VIEW, searchUri)
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .setPackage(browserPkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(viewInBrowser) }.isSuccess) {
            return true
        }
    }

    val viewGeneric = Intent(Intent.ACTION_VIEW, searchUri)
        .addCategory(Intent.CATEGORY_BROWSABLE)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { context.startActivity(viewGeneric) }.isSuccess) return true

    val genericSearch = Intent(Intent.ACTION_WEB_SEARCH)
        .putExtra(SearchManager.QUERY, query)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    return runCatching { context.startActivity(genericSearch) }.isSuccess
}

private fun resolveDefaultBrowser(pm: PackageManager): String? {
    val probe = Intent(Intent.ACTION_VIEW, Uri.parse(BROWSER_PROBE_URL))
        .addCategory(Intent.CATEGORY_BROWSABLE)
    val pkg = resolveDefault(pm, probe)?.activityInfo?.packageName ?: return null
    if (pkg == "android" || pkg == "com.android.intentresolver") return null
    return pkg
}

private fun resolveDefault(pm: PackageManager, intent: Intent): ResolveInfo? =
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
    }.getOrNull()
