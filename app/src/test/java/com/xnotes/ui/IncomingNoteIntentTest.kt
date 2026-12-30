package com.xnotes.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingNoteIntentTest {

    @Test
    fun normalizeMimeStripsParametersAndCase() {
        assertEquals("text/plain", IncomingNoteIntent.normalizeMime("text/plain; charset=utf-8"))
        assertEquals("text/plain", IncomingNoteIntent.normalizeMime("  TEXT/PLAIN ; charset=UTF-16 "))
        assertEquals("application/pdf", IncomingNoteIntent.normalizeMime("application/pdf"))
        assertNull(IncomingNoteIntent.normalizeMime(null))
        assertNull(IncomingNoteIntent.normalizeMime("   "))
        assertNull(IncomingNoteIntent.normalizeMime(";charset=utf-8"))
    }

    @Test
    fun normalizePlainTextPreservesContentAndNormalizesLineEndings() {
        val raw = "\uFEFF# Heading\r\n*not italic* _keep_ `code`\r\n\r\n  indented line\rtrailing "
        assertEquals(
            "# Heading\n*not italic* _keep_ `code`\n\n  indented line\ntrailing ",
            IncomingNoteIntent.normalizePlainText(raw),
        )
    }

    @Test
    fun deriveTitlePrefersSubjectThenFileStemThenFirstLineThenFallback() {
        assertEquals(
            "Meeting notes 2026",
            IncomingNoteIntent.deriveTitle("  Meeting: notes/2026? ", "draft.txt", "Body", "Shared note"),
        )
        assertEquals(
            "shopping list",
            IncomingNoteIntent.deriveTitle(null, "folder/shopping list.txt", "milk", "Note"),
        )
        assertEquals(
            "Buy groceries tomorrow",
            IncomingNoteIntent.deriveTitle(null, null, "\n  \n  Buy groceries tomorrow\nEggs", "Shared note"),
        )
        assertEquals(
            "Shared note",
            IncomingNoteIntent.deriveTitle("///", "...", "   \n  ", "Shared note"),
        )
    }

    @Test
    fun sanitizeTitleTruncatesLongTitlesCleanly() {
        val long = "This is a deliberately very long shared first line that should not become a huge filename"
        val result = IncomingNoteIntent.sanitizeTitle(long)!!
        assertTrue(result.length <= 48)
        assertFalse(result.endsWith(" "))
    }

    @Test
    fun classifyCreateNoteHonorsStylusFlagAndOptionalPayload() {
        assertTrue(IncomingNoteIntent.isCreateNoteAction(IncomingNoteIntent.ACTION_CREATE_NOTE))
        assertTrue(IncomingNoteIntent.isCreateNoteAction(IncomingNoteIntent.ACTION_GMS_CREATE_NOTE))
        assertFalse(IncomingNoteIntent.isCreateNoteAction(IncomingNoteIntent.ACTION_SEND))

        val stylus = IncomingNoteIntent.classify(
            action = IncomingNoteIntent.ACTION_CREATE_NOTE,
            mimeType = null,
            useStylusMode = true,
        )
        assertEquals(IncomingNoteAction.CreateNote(useStylusMode = true), stylus)

        val keyboard = IncomingNoteIntent.classify(
            action = IncomingNoteIntent.ACTION_CREATE_NOTE,
            mimeType = null,
            useStylusMode = false,
        )
        assertEquals(IncomingNoteAction.CreateNote(useStylusMode = false), keyboard)

        val gms = IncomingNoteIntent.classify(
            action = IncomingNoteIntent.ACTION_GMS_CREATE_NOTE,
            mimeType = "text/plain",
            subject = "Quick thought",
            extraText = "Call dentist\r\n",
        )
        assertEquals(
            IncomingNoteAction.CreateNote(
                useStylusMode = false,
                initialTitle = "Quick thought",
                initialText = "Call dentist\n",
            ),
            gms,
        )
    }

    @Test
    fun classifySendPlainTextInlineAndStream() {
        val inline = IncomingNoteIntent.classify(
            action = IncomingNoteIntent.ACTION_SEND,
            mimeType = "text/plain; charset=utf-8",
            subject = "Quote",
            extraText = "Stay curious.\r\nKeep notes.",
        )
        assertEquals(
            IncomingNoteAction.ImportText(
                defaultTitle = "Quote",
                text = "Stay curious.\nKeep notes.",
                streamUri = null,
                fromFile = false,
            ),
            inline,
        )

        val stream = IncomingNoteIntent.classify(
            action = IncomingNoteIntent.ACTION_SEND,
            mimeType = "text/plain",
            streamUri = "content://com.android.providers.downloads/document/42",
            streamScheme = "content",
            streamDisplayName = "lecture.txt",
            extraText = "ignored caption when stream present",
        )
        assertEquals(
            IncomingNoteAction.ImportText(
                defaultTitle = "lecture",
                text = null,
                streamUri = "content://com.android.providers.downloads/document/42",
                fromFile = true,
            ),
            stream,
        )

        assertNull(
            IncomingNoteIntent.classify(
                action = IncomingNoteIntent.ACTION_SEND,
                mimeType = "text/plain",
                extraText = "",
            ),
        )
    }

    @Test
    fun classifyViewPlainTextAllowsContentAndFileRejectsHttp() {
        val content = IncomingNoteIntent.classify(
            action = IncomingNoteIntent.ACTION_VIEW,
            mimeType = "text/plain",
            dataUri = "content://org.example/file/readme.txt",
            dataScheme = "content",
            dataDisplayName = "readme.txt",
        )
        assertEquals(
            IncomingNoteAction.ImportText(
                defaultTitle = "readme",
                text = null,
                streamUri = "content://org.example/file/readme.txt",
                fromFile = true,
            ),
            content,
        )

        val resolved = IncomingNoteIntent.classify(
            action = IncomingNoteIntent.ACTION_VIEW,
            mimeType = null,
            resolvedDataMime = "text/plain; charset=utf-8",
            dataUri = "file:///storage/emulated/0/Download/todo.txt",
            dataScheme = "file",
            dataDisplayName = "todo.txt",
        )
        assertEquals(
            IncomingNoteAction.ImportText(
                defaultTitle = "todo",
                text = null,
                streamUri = "file:///storage/emulated/0/Download/todo.txt",
                fromFile = true,
            ),
            resolved,
        )

        assertNull(
            IncomingNoteIntent.classify(
                action = IncomingNoteIntent.ACTION_VIEW,
                mimeType = "text/plain",
                dataUri = "https://example.com/robots.txt",
                dataScheme = "https",
            ),
        )
    }

    @Test
    fun classifyKeepsExistingPdfAndMarkdownFlowIntact() {
        val pdf = IncomingNoteIntent.classify(
            action = IncomingNoteIntent.ACTION_VIEW,
            mimeType = "application/pdf",
            dataUri = "content://org.example/book.pdf",
            dataScheme = "content",
        )
        assertEquals(IncomingNoteAction.ImportFile("content://org.example/book.pdf"), pdf)

        val md = IncomingNoteIntent.classify(
            action = IncomingNoteIntent.ACTION_SEND,
            mimeType = "text/markdown; charset=utf-8",
            streamUri = "content://org.example/notes.md",
            streamScheme = "content",
        )
        assertEquals(IncomingNoteAction.ImportFile("content://org.example/notes.md"), md)

        assertNull(IncomingNoteIntent.classify(action = "android.intent.action.MAIN", mimeType = null))
    }

    @Test
    fun classifyCameraShortcutAndSharedImages() {
        val cam = IncomingNoteIntent.classify(
            action = IncomingNoteIntent.ACTION_CAMERA_NOTE,
            mimeType = null,
        )
        assertEquals(IncomingNoteAction.CreateNote(useStylusMode = true, launchCamera = true), cam)
        assertFalse(IncomingNoteIntent.isCreateNoteAction(IncomingNoteIntent.ACTION_CAMERA_NOTE))

        val shot = IncomingNoteIntent.classify(
            action = IncomingNoteIntent.ACTION_SEND,
            mimeType = "image/png",
            streamUri = "content://com.lenovo.pen/easyjot/1.png",
            streamScheme = "content",
            extraText = "Physics diagram\r\n",
        )
        assertEquals(
            IncomingNoteAction.ImportImage("content://com.lenovo.pen/easyjot/1.png", "Physics diagram\n"),
            shot,
        )

        val resolved = IncomingNoteIntent.classify(
            action = IncomingNoteIntent.ACTION_SEND,
            mimeType = null,
            resolvedStreamMime = "image/jpeg",
            streamUri = "content://media/external/images/media/9",
            streamScheme = "content",
        )
        assertEquals(
            IncomingNoteAction.ImportImage("content://media/external/images/media/9", null),
            resolved,
        )

        assertNull(
            IncomingNoteIntent.classify(
                action = IncomingNoteIntent.ACTION_SEND,
                mimeType = "image/png",
                streamUri = "https://example.com/a.png",
                streamScheme = "https",
            ),
        )
    }
}
