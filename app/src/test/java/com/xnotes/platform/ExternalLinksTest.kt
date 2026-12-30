package com.xnotes.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalLinksTest {

    @Test
    fun normalizesAllowedSchemesAndRejectsUnsafeOnes() {
        assertEquals("https://ig.me/", normalizeExternalUrl("https://ig.me"))
        assertEquals("https://ig.me/", normalizeExternalUrl("  HTTPS://ig.me/  "))
        assertEquals("https://ig.me/?a=1", normalizeExternalUrl("https://ig.me?a=1"))
        assertEquals("https://ig.me/m/User", normalizeExternalUrl("https://ig.me/m/User"))
        assertEquals("http://example.com/", normalizeExternalUrl("http://example.com"))
        assertEquals("mailto:hi@example.com", normalizeExternalUrl("MAILTO:hi@example.com"))

        assertNull(normalizeExternalUrl(null))
        assertNull(normalizeExternalUrl(""))
        assertNull(normalizeExternalUrl("https://"))
        assertNull(normalizeExternalUrl("https://ig.me/with space"))
        assertNull(normalizeExternalUrl("mailto:notanemail"))
        assertNull(normalizeExternalUrl("javascript:alert(1)"))
        assertNull(normalizeExternalUrl("file:///etc/passwd"))
        assertNull(normalizeExternalUrl("intent://ig.me/#Intent;end"))
    }

    @Test
    fun formatsCompactLinkLabels() {
        assertEquals("ig.me", formatLinkLabel("https://ig.me/"))
        assertEquals("instagram.com/nasa", formatLinkLabel("https://www.instagram.com/nasa/"))
        assertEquals("hi@example.com", formatLinkLabel("mailto:hi@example.com"))
        val long = formatLinkLabel("https://example.com/a/very/long/path/that/exceeds/limit")
        assertTrue(long.endsWith("…"))
        assertTrue(long.length <= 38)
    }

    @Test
    fun detectsMailtoUrls() {
        assertTrue(isMailtoUrl("mailto:a@b.co"))
        assertTrue(isMailtoUrl("MAILTO:a@b.co"))
        assertFalse(isMailtoUrl("https://ig.me"))
        assertFalse(isMailtoUrl(null))
    }
}
