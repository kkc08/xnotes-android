package com.xnotes.platform

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuickSearchTest {
    @Test
    fun returnsNullForNullOrBlank() {
        assertNull(normalizeSearchQuery(null))
        assertNull(normalizeSearchQuery(""))
        assertNull(normalizeSearchQuery("   \n\t  "))
    }

    @Test
    fun trimsAndCollapsesWhitespace() {
        assertEquals(
            "Bernoulli equation derivation",
            normalizeSearchQuery("  Bernoulli\n\tequation   derivation  "),
        )
    }

    @Test
    fun capsLengthAtThousandChars() {
        val raw = "a".repeat(1200)
        assertEquals(1000, normalizeSearchQuery(raw)?.length)
    }
}
