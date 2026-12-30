package com.xnotes.core.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkFinderTest {

    private fun links(text: String): List<Pair<String, String>> =
        LinkFinder.find(text).map { text.substring(it.start, it.end) to it.uri }

    @Test
    fun findsSchemesHostsAndEmails() {
        assertEquals(
            listOf(
                "https://example.com/path?q=1" to "https://example.com/path?q=1",
                "www.xnotes.app" to "https://www.xnotes.app",
                "me@example.org" to "mailto:me@example.org",
            ),
            links("see https://example.com/path?q=1 plus www.xnotes.app and mail me@example.org today"),
        )
    }

    @Test
    fun sentencePunctuationStaysOutside() {
        assertEquals(listOf("https://a.io/x" to "https://a.io/x"), links("Go to https://a.io/x."))
        assertEquals(listOf("www.a.org" to "https://www.a.org"), links("(see www.a.org)."))
        assertEquals(listOf("http://b.co/?a=1" to "http://b.co/?a=1"), links("\"http://b.co/?a=1\","))
        assertEquals(listOf("ig.me" to "https://ig.me"), links("(open ig.me)."))
    }

    @Test
    fun bracketsTheLinkOpenedStayInside() {
        assertEquals(
            listOf("https://en.wikipedia.org/wiki/Set_(mathematics)" to "https://en.wikipedia.org/wiki/Set_(mathematics)"),
            links("https://en.wikipedia.org/wiki/Set_(mathematics)"),
        )
    }

    @Test
    fun findsBareAppAndShortDomains() {
        assertEquals(
            listOf(
                "ig.me" to "https://ig.me",
                "ig.me/m/nasa" to "https://ig.me/m/nasa",
                "instagr.am/p/Ab1" to "https://instagr.am/p/Ab1",
                "wa.me/919876543210" to "https://wa.me/919876543210",
                "t.me/channel" to "https://t.me/channel",
                "youtu.be/dQw4w9WgXcQ?t=42" to "https://youtu.be/dQw4w9WgXcQ?t=42",
                "open.spotify.com/track/1" to "https://open.spotify.com/track/1",
                "maps.app.goo.gl/xyz" to "https://maps.app.goo.gl/xyz",
                "notion.so/page" to "https://notion.so/page",
                "amzn.in/d/abc" to "https://amzn.in/d/abc",
                "x.com/user" to "https://x.com/user",
                "discord.gg/inv" to "https://discord.gg/inv",
            ),
            links(
                "ig.me ig.me/m/nasa instagr.am/p/Ab1 wa.me/919876543210 t.me/channel " +
                    "youtu.be/dQw4w9WgXcQ?t=42 open.spotify.com/track/1 maps.app.goo.gl/xyz " +
                    "notion.so/page amzn.in/d/abc x.com/user discord.gg/inv",
            ),
        )
    }

    @Test
    fun handlesAutoCapitalizedHostsAndPreservesPathCase() {
        assertEquals(listOf("Ig.me" to "https://ig.me"), links("Ig.me"))
        assertEquals(listOf("IG.ME/M/User" to "https://ig.me/M/User"), links("IG.ME/M/User"))
        assertEquals(listOf("YouTube.com/watch?v=AbC" to "https://youtube.com/watch?v=AbC"), links("YouTube.com/watch?v=AbC"))
        assertTrue(links("Hello.In Done.Me End.It").isEmpty())
    }

    @Test
    fun distinguishesAtSignInUrlPathsFromEmails() {
        assertEquals(
            listOf(
                "youtube.com/@mkbhd" to "https://youtube.com/@mkbhd",
                "www.instagram.com/@nasa" to "https://www.instagram.com/@nasa",
                "user@ig.me" to "mailto:user@ig.me",
                "www.foo@bar.com" to "mailto:www.foo@bar.com",
            ),
            links("youtube.com/@mkbhd www.instagram.com/@nasa user@ig.me www.foo@bar.com"),
        )
    }

    @Test
    fun wordCollisionTldsNeedKnownHostSubdomainOrPath() {
        assertTrue(links("done.in read.it help.me will.be go.to for.us say.no by.my just.do").isEmpty())
        assertEquals(
            listOf(
                "allen.in/jee" to "https://allen.in/jee",
                "nta.ac.in" to "https://nta.ac.in",
                "amazon.in" to "https://amazon.in",
            ),
            links("allen.in/jee nta.ac.in amazon.in"),
        )
    }

    @Test
    fun schemesAloneFilesNumbersAndInvalidTokensAreNotLinks() {
        assertTrue(
            links(
                "https:// notes.txt docs/a.md report.pdf lib.so run.sh v1.9.0 3.14 " +
                    "example.notatld example.com:99999 foo/www.bar.com foo_bar.com ig.me_foo",
            ).isEmpty(),
        )
    }

    @Test
    fun parsesBareUrlsAndFindsLinksInSpans() {
        assertEquals("https://ig.me", LinkFinder.parseBareUrl("ig.me"))
        assertEquals("https://ig.me/m/u", LinkFinder.parseBareUrl(" Ig.me/m/u "))
        assertEquals("https://www.a.org", LinkFinder.parseBareUrl("www.a.org"))
        assertNull(LinkFinder.parseBareUrl("docs/a.md"))
        assertNull(LinkFinder.parseBareUrl("#setup"))
        assertNull(LinkFinder.parseBareUrl("ig.me extra"))

        val text = "open ig.me now"
        assertNull(LinkFinder.findInSpan(text, 2, 2))
        assertEquals("https://ig.me", LinkFinder.findInSpan(text, 5, 5))
        assertEquals("https://ig.me", LinkFinder.findInSpan(text, 7, 7))
        assertEquals("https://ig.me", LinkFinder.findInSpan(text, 10, 10))
        assertNull(LinkFinder.findInSpan(text, 11, 11))
        assertEquals("https://ig.me", LinkFinder.findInSpan(text, 0, 7))
        assertNull(LinkFinder.findInSpan(text, 0, 4))
    }
}
