package com.xnotes.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExamSideUrlTest {

    @Test
    fun browseHostsAllowExamSideAndExamGoalOnly() {
        assertTrue(ExamSideUrl.isBrowseHost("questions.examside.com"))
        assertTrue(ExamSideUrl.isBrowseHost("www.examside.com"))
        assertTrue(ExamSideUrl.isBrowseHost("examside.com"))
        assertTrue(ExamSideUrl.isBrowseHost("pdf.questions.examgoal.com"))
        assertTrue(ExamSideUrl.isBrowseHost("room.examgoal.com"))
        assertTrue(ExamSideUrl.isBrowseHost("QUESTIONS.EXAMSIDE.COM."))

        assertFalse(ExamSideUrl.isBrowseHost("pdf-cdn.examgoal.net"))
        assertFalse(ExamSideUrl.isBrowseHost("notexamside.com"))
        assertFalse(ExamSideUrl.isBrowseHost("examside.com.evil.example"))
        assertFalse(ExamSideUrl.isBrowseHost("accounts.google.com"))
        assertFalse(ExamSideUrl.isBrowseHost(""))
        assertFalse(ExamSideUrl.isBrowseHost(null))
    }

    @Test
    fun downloadHostsIncludeExamGoalCdnWithoutSendingCookies() {
        assertTrue(ExamSideUrl.isDownloadHost("pdf.questions.examgoal.com"))
        assertTrue(ExamSideUrl.isDownloadHost("pdf-cdn.examgoal.net"))
        assertTrue(ExamSideUrl.shouldSendCookiesTo("pdf.questions.examgoal.com"))
        assertFalse(ExamSideUrl.shouldSendCookiesTo("pdf-cdn.examgoal.net"))
        assertFalse(ExamSideUrl.isDownloadHost("evil.example"))
    }

    @Test
    fun navigationRoutesLiveExamSideUrlsSafely() {
        assertEquals(
            ExamSideNavigation.Allow,
            ExamSideUrl.classifyNavigation("https://questions.examside.com/past-years/jee/jee-main", true),
        )
        assertEquals(
            ExamSideNavigation.Allow,
            ExamSideUrl.classifyNavigation("https://pdf.questions.examgoal.com/past-years/year-wise/jee/jee-main", true),
        )
        assertEquals(
            ExamSideNavigation.UpgradeHttps("https://questions.examside.com/"),
            ExamSideUrl.classifyNavigation("http://questions.examside.com/", true),
        )
        val paperPdf = "https://pdf.questions.examgoal.com/download/paper/jee/jee-main/jee-main-2026-online-8th-april-evening-shift/en-dark.pdf"
        assertEquals(
            ExamSideNavigation.DownloadPdf(paperPdf),
            ExamSideUrl.classifyNavigation(paperPdf, true),
        )
        val cdnPdf = "https://pdf-cdn.examgoal.net/pyq-pdf/paper/jee/jee-main/jee-main-2026-online-8th-april-evening-shift/en-776ae2c5db9d.pdf"
        assertEquals(
            ExamSideNavigation.DownloadPdf(cdnPdf),
            ExamSideUrl.classifyNavigation(cdnPdf, true),
        )
        assertEquals(
            ExamSideNavigation.OpenExternal("https://example.com/privacy"),
            ExamSideUrl.classifyNavigation("https://example.com/privacy", true),
        )
        assertEquals(
            ExamSideNavigation.Allow,
            ExamSideUrl.classifyNavigation("https://example.com/embed", isForMainFrame = false),
        )
        assertEquals(ExamSideNavigation.Block, ExamSideUrl.classifyNavigation("javascript:alert(1)", true))
        assertEquals(ExamSideNavigation.Block, ExamSideUrl.classifyNavigation("file:///etc/hosts", true))
        assertEquals(ExamSideNavigation.Block, ExamSideUrl.classifyNavigation("intent://scan/#Intent;end", true))
    }

    @Test
    fun derivePdfStemProducesReadableNamesForLiveExamGoalLinks() {
        val original = "https://pdf.questions.examgoal.com/download/paper/jee/jee-main/jee-main-2026-online-8th-april-evening-shift/en-dark.pdf"
        val redirected = "https://pdf-cdn.examgoal.net/pyq-pdf/paper/jee/jee-main/jee-main-2026-online-8th-april-evening-shift/en-dark-776ae2c5db9d.pdf"
        assertEquals(
            "JEE Main 2026 Online 8th April Evening Shift (Dark)",
            ExamSideUrl.derivePdfStem(original, redirected, null),
        )
        assertEquals(
            "JEE Main 2026 Online 8th April Evening Shift (Hindi, Dark)",
            ExamSideUrl.derivePdfStem(
                "https://pdf.questions.examgoal.com/download/paper/jee/jee-main/jee-main-2026-online-8th-april-evening-shift/hi-dark.pdf",
            ),
        )
        assertEquals(
            "Units And Measurements",
            ExamSideUrl.derivePdfStem(
                "https://pdf.questions.examgoal.com/download/chapter/jee/jee-main/physics/units-and-measurements/en.pdf",
                contentDisposition = "attachment; filename=\"en.pdf\"",
            ),
        )
        assertEquals(
            "GATE CSE 2026 Paper",
            ExamSideUrl.derivePdfStem(
                "https://pdf.questions.examgoal.com/download/12345.pdf",
                contentDisposition = "attachment; filename*=UTF-8''GATE%20CSE%202026%20Paper.pdf",
            ),
        )
        assertEquals(
            "ExamSIDE",
            ExamSideUrl.derivePdfStem("https://pdf.questions.examgoal.com/download/en.pdf"),
        )
    }

    @Test
    fun contentDispositionAndRedirectChecksHandleEdgeCases() {
        assertEquals(
            "NEET 2026 + Key.pdf",
            ExamSideUrl.extractContentDispositionFilename("attachment; filename=\"NEET 2026 + Key.pdf\""),
        )
        assertEquals(
            "paper.pdf",
            ExamSideUrl.extractContentDispositionFilename("attachment; filename=\"../../paper.pdf\""),
        )
        assertNull(ExamSideUrl.extractContentDispositionFilename("inline"))

        assertTrue(ExamSideUrl.isSafeRedirectTarget("https", "pdf-cdn.examgoal.net"))
        assertFalse(ExamSideUrl.isSafeRedirectTarget("http", "pdf-cdn.examgoal.net"))
        assertFalse(ExamSideUrl.isSafeRedirectTarget("https", "untrusted.example"))
        assertTrue(ExamSideUrl.looksLikePdf("https://pdf.questions.examgoal.com/file", "application/pdf; charset=binary"))
        assertEquals("questions.examside.com/past-years/jee/jee-main", ExamSideUrl.displayLocation("https://questions.examside.com/past-years/jee/jee-main/"))
    }
}
