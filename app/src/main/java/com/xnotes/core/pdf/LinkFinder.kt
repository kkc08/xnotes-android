package com.xnotes.core.pdf

import java.util.Locale

/** A link found in text: characters [start, end) and the address it opens. */
data class TextLink(val start: Int, val end: Int, val uri: String)

/**
 * Finds what a reader would take for a link in plain text: `http://` and `https://` addresses,
 * email addresses, `www.` hosts, and bare domains (including short/app-link domains such as
 * `ig.me`, `wa.me`, `t.me`, `youtu.be`, and `music.youtube.com`). Punctuation that ends a sentence
 * is left out of the link, and so is a closing bracket the link did not open, so "(see ig.me)."
 * links just the host.
 */
object LinkFinder {

    private const val BARE_HOST_EXPR =
        "(?:[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?\\.)+[A-Za-z]{2,24}"
    private const val BARE_URL_EXPR =
        "$BARE_HOST_EXPR(?::[0-9]{1,5})?(?:/[^\\s<>\"]*)?(?:\\?[^\\s<>\"]*)?(?:#[^\\s<>\"]*)?"

    private val PATTERN = Regex(
        "(?:https?://[^\\s<>\"]+)" +
            "|(?:[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,})" +
            "|(?:www\\.[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+[^\\s<>\"]*)" +
            "|(?:$BARE_URL_EXPR)",
        RegexOption.IGNORE_CASE,
    )

    private val BARE_EXACT = Regex("^$BARE_URL_EXPR$")

    private const val TRAILING = ".,;:!?'\"*_~>"

    /**
     * Well-known app, short-link, and service hosts accepted bare (even when their TLD collides
     * with a common two-letter word or file extension such as `.me`, `.be`, `.in`, `.so`, `.am`).
     */
    private val KNOWN_BARE_HOSTS = setOf(
        "ig.me", "instagr.am", "wa.me", "t.me", "fb.me", "m.me", "signal.me", "line.me", "lin.ee",
        "vk.me", "abnb.me", "etsy.me", "bento.me", "paypal.me", "paytm.me", "razorpay.me",
        "revolut.me", "upi.me", "youtu.be", "y2u.be", "spoti.fi", "redd.it", "pin.it", "boxd.it",
        "flip.it", "lnkd.in", "amzn.in", "amazon.in", "allen.in", "amzn.to", "zoma.to", "matrix.to",
        "ubr.to", "ebay.to", "zoom.us", "notion.so", "tally.so", "aka.ms", "dub.sh", "skl.sh",
        "shorturl.at", "phon.pe", "prnt.sc", "flic.kr", "steam.pm", "obsidian.md", "tiny.cc",
        "archive.is", "archive.ph", "telegra.ph", "s.team", "docs.rs", "last.fm", "gph.is",
        "is.gd", "dis.gd", "v.gd", "rb.gy", "surl.li", "lu.ma", "db.tt", "linktr.ee", "bit.do",
        "bit.ly", "ow.ly", "cutt.ly", "rebrand.ly", "t.ly", "dai.ly", "goo.gl", "forms.gle",
        "g.page", "g.co", "t.co", "a.co", "hf.co", "rblx.co", "apple.co", "gum.co", "x.com",
        "x.ai", "discord.gg", "twitch.tv", "b23.tv", "w.wiki", "rzp.io", "git.io", "be.net",
        "ts.net", "share.google", "search.app", "canva.link", "wa.link", "bio.link", "cal.link",
        "strava.app.link", "swiggy.onelink.me", "maps.app.goo.gl", "gpay.app.goo.gl",
        "music.youtube.com", "dl.flipkart.com", "chat.whatsapp.com", "music.youtube.com",
        "music.apple.com", "apps.apple.com", "podcasts.apple.com", "meet.google.com",
        "docs.google.com", "drive.google.com", "play.google.com", "mail.google.com",
        "teams.microsoft.com", "teams.live.com", "t.snapchat.com", "vm.tiktok.com",
        "vt.tiktok.com", "on.soundcloud.com", "join.slack.com", "invite.duolingo.com",
        "store.steampowered.com", "s.reddit.com", "share.reddit.com", "v.redd.it",
    )

    /** Common unambiguous TLDs recognized in bare domains (excludes code/document extensions). */
    private val BARE_TLDS = setOf(
        "com", "org", "net", "edu", "gov", "mil", "int",
        "io", "co", "me", "app", "dev", "ai", "gg", "tv", "in", "uk", "us", "ca", "de", "fr",
        "jp", "au", "be", "ly", "gl", "gle", "fi", "it", "to", "ee", "gd", "gy", "li", "fm",
        "im", "vc", "ws", "yt", "ch", "nl", "es", "br", "kr", "sg", "my", "nz", "ie", "se",
        "no", "dk", "cz", "pt", "mx", "ar", "cl", "za", "ae", "sa", "il", "tr", "ua", "hk",
        "tw", "vn", "th", "pk", "bd", "lk", "np", "ru", "ac", "do",
        "xyz", "info", "biz", "link", "page", "site", "online", "store", "tech", "cloud",
        "news", "blog", "live", "music", "pro", "google", "youtube", "social", "design",
        "games", "studio", "world", "today", "email", "wiki", "run", "lol", "fun", "bio",
        "art", "bot", "box", "day", "new", "now", "one", "pub", "web", "wtf",
    )

    /**
     * Two-letter TLDs that also spell everyday English words: require either a known host,
     * a subdomain (3+ labels), or an explicit path/query so typos like "done.in" or "read.it"
     * stay plain prose.
     */
    private val WORD_COLLISION_TLDS = setOf(
        "in", "it", "me", "be", "to", "us", "no", "my", "do",
    )

    fun find(text: String): List<TextLink> {
        val out = mutableListOf<TextLink>()
        for (m in PATTERN.findAll(text)) {
            val start = m.range.first
            // Mid-word matches are not links: paths, identifiers, or the tail of another token.
            if (start > 0 && (text[start - 1].isLetterOrDigit() || text[start - 1] in "@.-_/\\")) continue
            val rawEnd = m.range.last + 1
            val end = trimmedEnd(text, start, rawEnd)
            if (end <= start) continue
            val body = text.substring(start, end)
            val uri = when {
                body.startsWith("http://", ignoreCase = true) || body.startsWith("https://", ignoreCase = true) -> {
                    body.takeIf { it.substringAfter("://", "").isNotEmpty() } ?: continue
                }
                '@' in body && body.indexOfAny(charArrayOf('/', '?', '#', ':')) < 0 -> "mailto:$body"
                body.startsWith("www.", ignoreCase = true) -> normalizeHostUrl(body) ?: continue
                else -> {
                    if (rawEnd < text.length && (text[rawEnd] in "@_-" || text[rawEnd].isLetterOrDigit())) continue
                    bareDomainUri(body) ?: continue
                }
            }
            out += TextLink(start, end, uri)
        }
        return out
    }

    /**
     * Parses a standalone bare domain/URL (such as `ig.me` or `example.com/a`) into an `https://`
     * URI, or returns null when [dest] is not a complete recognized bare URL.
     */
    fun parseBareUrl(dest: String): String? {
        val d = dest.trim()
        if (d.isEmpty() || !BARE_EXACT.matches(d)) return null
        return if (d.startsWith("www.", ignoreCase = true)) normalizeHostUrl(d) else bareDomainUri(d)
    }

    /**
     * The URI of the link touching [start] when collapsed, or overlapping `[start, end)` when a
     * selection is active, inside plain [text].
     */
    fun findInSpan(text: String, start: Int, end: Int): String? {
        val links = find(text)
        if (links.isEmpty()) return null
        val a = minOf(start, end).coerceIn(0, text.length)
        val b = maxOf(start, end).coerceIn(0, text.length)
        return if (a == b) {
            links.firstOrNull { a in it.start..it.end }?.uri
        } else {
            links.firstOrNull { it.start < b && a < it.end }?.uri
        }
    }

    private fun bareDomainUri(body: String): String? {
        val splitAt = body.indexOfAny(charArrayOf(':', '/', '?', '#'))
        val host = if (splitAt < 0) body else body.substring(0, splitAt)
        val rest = if (splitAt < 0) "" else body.substring(splitAt)
        if (rest.startsWith(":")) {
            val portEnd = rest.indexOfAny(charArrayOf('/', '?', '#'), startIndex = 1).let {
                if (it < 0) rest.length else it
            }
            val port = rest.substring(1, portEnd).toIntOrNull() ?: return null
            if (port !in 1..65535) return null
        }
        val dot = host.lastIndexOf('.')
        if (dot <= 0 || dot >= host.lastIndex) return null
        val rawTld = host.substring(dot + 1)
        // Reject missing-space sentence breaks like "Hello.In" while allowing "Ig.me" and "IG.ME".
        val allLowerTld = rawTld.all { it in 'a'..'z' }
        val allUpperHost = host.all { it !in 'a'..'z' }
        if (!allLowerTld && !allUpperHost) return null

        val lowerHost = host.lowercase(Locale.ROOT)
        val lowerTld = rawTld.lowercase(Locale.ROOT)
        val isKnown = lowerHost in KNOWN_BARE_HOSTS || KNOWN_BARE_HOSTS.any { lowerHost.endsWith(".$it") }
        if (!isKnown) {
            if (lowerTld !in BARE_TLDS) return null
            if (lowerTld in WORD_COLLISION_TLDS) {
                val hasSubdomain = host.count { it == '.' } >= 2
                val hasPathOrQuery = rest.startsWith("/") || rest.startsWith("?")
                if (!hasSubdomain && !hasPathOrQuery) return null
            }
        }
        return "https://$lowerHost$rest"
    }

    private fun normalizeHostUrl(body: String): String? {
        val splitAt = body.indexOfAny(charArrayOf(':', '/', '?', '#'))
        val host = (if (splitAt < 0) body else body.substring(0, splitAt)).lowercase(Locale.ROOT)
        val rest = if (splitAt < 0) "" else body.substring(splitAt)
        return if (host.isEmpty()) null else "https://$host$rest"
    }

    /** The end of a match once trailing punctuation and unopened closing brackets are dropped. */
    private fun trimmedEnd(text: String, start: Int, end: Int): Int {
        var e = end
        while (e > start) {
            val c = text[e - 1]
            val open = when (c) {
                ')' -> '('
                ']' -> '['
                '}' -> '{'
                else -> null
            }
            if (open != null) {
                val body = text.substring(start, e)
                if (body.count { it == open } < body.count { it == c }) {
                    e--
                    continue
                }
                break
            }
            if (c in TRAILING) {
                e--
                continue
            }
            break
        }
        return e
    }
}
