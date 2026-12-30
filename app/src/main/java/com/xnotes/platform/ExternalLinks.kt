package com.xnotes.platform

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.core.graphics.drawable.toBitmap

import java.util.Locale

private const val LINK_BROWSER_PROBE = "https://example.com/"
private const val MAX_LINK_LABEL_CHARS = 38

/** Resolved non-browser app handler (when one is installed) for an external link. */
data class ExternalLinkTarget(
    val url: String,
    val appLabel: String?,
    val packageName: String?,
    val isMail: Boolean,
    val icon: Bitmap? = null,
)

/** True when [raw] uses the `mailto:` scheme. */
fun isMailtoUrl(raw: String?): Boolean =
    raw != null && raw.trim().startsWith("mailto:", ignoreCase = true)

/**
 * Validates and normalizes an external URL to the allowed schemes (`http`, `https`, `mailto`).
 * Ensures bare `http(s)://host` URLs carry a trailing `/` before any query/fragment so Android
 * App Link intent filters using `pathPrefix="/"` match consistently.
 */
fun normalizeExternalUrl(raw: String?): String? {
    val u = raw?.trim() ?: return null
    if (u.isEmpty() || u.any { it.isWhitespace() || it.isISOControl() }) return null
    return when {
        u.startsWith("http://", ignoreCase = true) || u.startsWith("https://", ignoreCase = true) -> {
            val schemeEnd = u.indexOf("://") + 3
            val rest = u.substring(schemeEnd)
            val delim = rest.indexOfAny(charArrayOf('/', '?', '#'))
            val authority = if (delim < 0) rest else rest.substring(0, delim)
            if (authority.isEmpty()) return null
            val scheme = u.substring(0, schemeEnd - 3).lowercase(Locale.ROOT)
            val tail = when {
                delim < 0 -> "/"
                rest[delim] == '/' -> rest.substring(delim)
                else -> "/" + rest.substring(delim)
            }
            "$scheme://$authority$tail"
        }
        u.startsWith("mailto:", ignoreCase = true) -> {
            val addr = u.substring("mailto:".length)
            if (addr.isEmpty() || '@' !in addr) null else "mailto:$addr"
        }
        else -> null
    }
}

/** Short human-readable preview of [raw] (e.g. `ig.me` or `instagram.com/nasa`). */
fun formatLinkLabel(raw: String): String {
    val u = raw.trim()
    val stripped = when {
        u.startsWith("https://", ignoreCase = true) -> u.substring("https://".length)
        u.startsWith("http://", ignoreCase = true) -> u.substring("http://".length)
        u.startsWith("mailto:", ignoreCase = true) -> u.substring("mailto:".length)
        else -> u
    }.let {
        if (it.startsWith("www.", ignoreCase = true) && '@' !in it.substringBefore('/')) it.substring(4) else it
    }.trimEnd('/')
    return if (stripped.length <= MAX_LINK_LABEL_CHARS) {
        stripped
    } else {
        stripped.take(MAX_LINK_LABEL_CHARS - 1).trimEnd() + "…"
    }
}

/**
 * Resolves the supporting non-browser app for [rawUrl] (for example Instagram for `ig.me`),
 * or null app metadata when it will open in the user's default browser. Safe to call off the
 * main thread; never throws.
 */
fun resolveExternalLinkTarget(context: Context, rawUrl: String?, iconSizePx: Int = 0): ExternalLinkTarget? {
    val url = normalizeExternalUrl(rawUrl) ?: return null
    val appCtx = context.applicationContext ?: context
    val pm = appCtx.packageManager
    val selfPkg = appCtx.packageName
    val isMail = isMailtoUrl(url)
    val uri = Uri.parse(url)
    val info = if (isMail) {
        val mailIntent = Intent(Intent.ACTION_VIEW, uri)
        resolveDefaultActivity(pm, mailIntent)?.takeIf { isValidExternalPackage(it, selfPkg) }
    } else {
        resolveSupportingApp(pm, uri, selfPkg)
    }
    val pkg = info?.activityInfo?.packageName
    val label = info?.let { runCatching { it.loadLabel(pm)?.toString()?.trim()?.ifEmpty { null } }.getOrNull() }
    val icon = if (info != null && iconSizePx > 0) {
        runCatching { info.loadIcon(pm).toBitmap(iconSizePx, iconSizePx) }.getOrNull()
    } else {
        null
    }
    return ExternalLinkTarget(url = url, appLabel = label, packageName = pkg, isMail = isMail, icon = icon)
}

/**
 * Opens [rawUrl] in the supporting installed app (via Android App Links / non-browser handler),
 * falling back to the user's default browser or mail client. Respects [QuickSearchGuard] during
 * an active protected mock exam and never throws.
 */
fun openExternalLink(context: Context, rawUrl: String?, preferPackage: String? = null): Boolean {
    if (QuickSearchGuard.blockedForActiveExam) {
        QuickSearchGuard.onBlocked?.invoke()
        return false
    }
    val url = normalizeExternalUrl(rawUrl) ?: return false
    val uri = Uri.parse(url)
    val isMail = isMailtoUrl(url)

    fun baseIntent(): Intent = Intent(Intent.ACTION_VIEW, uri).apply {
        if (!isMail) addCategory(Intent.CATEGORY_BROWSABLE)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    if (!isMail) {
        // Prefer Android's verified / non-browser App Link handler first.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val nonBrowser = baseIntent().addFlags(Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER)
            if (runCatching { context.startActivity(nonBrowser) }.isSuccess) return true
        }
        // When a single installed non-browser app declares support for this link (for example
        // an unverified short-link domain on Android 12+), open it directly in that app.
        val appCtx = context.applicationContext ?: context
        val targetPkg = preferPackage?.takeIf { it.isNotBlank() && it != appCtx.packageName }
            ?: resolveSupportingApp(appCtx.packageManager, uri, appCtx.packageName)?.activityInfo?.packageName
        if (targetPkg != null) {
            val targeted = baseIntent().setPackage(targetPkg)
            if (runCatching { context.startActivity(targeted) }.isSuccess) return true
        }
    }

    return runCatching { context.startActivity(baseIntent()) }.isSuccess
}

private fun resolveSupportingApp(pm: PackageManager, uri: Uri, selfPkg: String): ResolveInfo? {
    val viewIntent = Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE)
    val browsers = installedBrowserPackages(pm)
    val defaultInfo = resolveDefaultActivity(pm, viewIntent)
    if (defaultInfo != null && isValidExternalPackage(defaultInfo, selfPkg) && defaultInfo.activityInfo.packageName !in browsers) {
        return defaultInfo
    }
    val candidates = queryActivities(pm, viewIntent, PackageManager.MATCH_DEFAULT_ONLY)
        .filter { isValidExternalPackage(it, selfPkg) && it.activityInfo.packageName !in browsers && it.activityInfo.exported }
        .distinctBy { it.activityInfo.packageName }
    return candidates.singleOrNull()
}

private fun installedBrowserPackages(pm: PackageManager): Set<String> {
    val probe = Intent(Intent.ACTION_VIEW, Uri.parse(LINK_BROWSER_PROBE))
        .addCategory(Intent.CATEGORY_BROWSABLE)
    return queryActivities(pm, probe, PackageManager.MATCH_ALL)
        .mapNotNull { it.activityInfo?.packageName }
        .filterNot { it == "android" || it == "com.android.intentresolver" }
        .toSet()
}

private fun isValidExternalPackage(info: ResolveInfo, selfPkg: String): Boolean {
    val pkg = info.activityInfo?.packageName ?: return false
    return pkg != selfPkg && pkg != "android" && pkg != "com.android.intentresolver"
}

private fun resolveDefaultActivity(pm: PackageManager, intent: Intent): ResolveInfo? =
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }
    }.getOrNull()

private fun queryActivities(pm: PackageManager, intent: Intent, flags: Int): List<ResolveInfo> =
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, flags)
        }
    }.getOrDefault(emptyList())
