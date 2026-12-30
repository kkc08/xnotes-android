package com.xnotes.ui

import java.util.Locale

/** Parsed inbound note-taking, text-sharing, or file-opening intent. */
sealed class IncomingNoteAction {
    /** System or assistant request to open a fresh note (`ACTION_CREATE_NOTE`). */
    data class CreateNote(
        val useStylusMode: Boolean = false,
        val initialTitle: String? = null,
        val initialText: String? = null,
        val launchCamera: Boolean = false,
    ) : IncomingNoteAction()

    /** Shared image (photo, screenshot, or Easy Jot capture) placed onto a fresh pen-ready note. */
    data class ImportImage(
        val uri: String,
        val caption: String? = null,
    ) : IncomingNoteAction()

    /**
     * Plain text shared via `ACTION_SEND` (`EXTRA_TEXT` or `EXTRA_STREAM`) or opened via
     * `ACTION_VIEW` (`text/plain`). Exactly one of [text] or [streamUri] is non-null.
     */
    data class ImportText(
        val defaultTitle: String,
        val text: String?,
        val streamUri: String?,
        val fromFile: Boolean,
    ) : IncomingNoteAction()

    /** Existing PDF or Markdown file routed through Nitepad's file-import dialog. */
    data class ImportFile(val uri: String) : IncomingNoteAction()
}

/**
 * Pure-Kotlin parsing and text-normalization helpers for inbound Android note intents.
 * Kept free of `android.*` types so every branch can be verified directly in JVM unit tests.
 */
object IncomingNoteIntent {
    const val ACTION_CREATE_NOTE = "android.intent.action.CREATE_NOTE"
    const val ACTION_GMS_CREATE_NOTE = "com.google.android.gms.actions.CREATE_NOTE"
    const val ACTION_CAMERA_NOTE = "com.xnotes.action.CAMERA_NOTE"
    const val ACTION_SEND = "android.intent.action.SEND"
    const val ACTION_VIEW = "android.intent.action.VIEW"

    const val EXTRA_USE_STYLUS_MODE = "android.intent.extra.USE_STYLUS_MODE"
    const val EXTRA_GMS_NAME = "com.google.android.gms.actions.extra.NAME"

    const val MIME_TEXT_PLAIN = "text/plain"
    val MARKDOWN_TYPES = setOf("text/markdown", "text/x-markdown")
    val MARKDOWN_EXTENSIONS = setOf("md", "markdown")
    val IMPORT_FILE_TYPES = MARKDOWN_TYPES + "application/pdf"
    val SUPPORTED_FILE_SCHEMES = setOf("content", "file")

    private const val MAX_TITLE_LENGTH = 48
    private val INVALID_FILENAME_CHARS = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+")
    private val WHITESPACE_RUN = Regex("\\s+")

    /** Strips optional MIME parameters (such as `; charset=utf-8`) and normalizes case. */
    fun normalizeMime(raw: String?): String? =
        raw?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }

    /** True for `android.intent.action.CREATE_NOTE` or `com.google.android.gms.actions.CREATE_NOTE`. */
    fun isCreateNoteAction(action: String?): Boolean =
        action == ACTION_CREATE_NOTE || action == ACTION_GMS_CREATE_NOTE

    /**
     * Normalizes a UTF-8 BOM and CRLF/CR line endings to LF while preserving every other
     * character, indentation, punctuation, blank line, and Unicode code point verbatim.
     */
    fun normalizePlainText(raw: String): String =
        raw.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')

    /**
     * Removes filesystem-unsafe characters from a proposed note title and trims whitespace.
     * Returns null when nothing usable remains.
     */
    fun sanitizeTitle(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw
            .replace(INVALID_FILENAME_CHARS, " ")
            .replace(WHITESPACE_RUN, " ")
            .trim()
            .trim('.')
            .trim()
        if (cleaned.isEmpty()) return null
        if (cleaned.length <= MAX_TITLE_LENGTH) return cleaned
        val cut = cleaned.substring(0, MAX_TITLE_LENGTH)
        val lastSpace = cut.lastIndexOf(' ')
        return (if (lastSpace >= MAX_TITLE_LENGTH / 2) cut.substring(0, lastSpace) else cut).trimEnd()
    }

    /** Chooses a safe initial title from an explicit subject/name, a source file name, or the first non-blank line. */
    fun deriveTitle(
        subject: String?,
        displayName: String?,
        text: String?,
        fallback: String = "Note",
    ): String {
        sanitizeTitle(subject)?.let { return it }
        if (!displayName.isNullOrBlank()) {
            val base = displayName.substringAfterLast('/').substringAfterLast('\\')
            val dot = base.lastIndexOf('.')
            val stem = if (dot > 0) base.substring(0, dot) else base
            sanitizeTitle(stem)?.let { return it }
        }
        if (!text.isNullOrBlank()) {
            val firstLine = normalizePlainText(text)
                .lineSequence()
                .map { it.trim() }
                .firstOrNull { it.isNotEmpty() }
            sanitizeTitle(firstLine)?.let { return it }
        }
        return sanitizeTitle(fallback) ?: "Note"
    }

    /**
     * Classifies an inbound Android intent given its extracted fields.
     *
     * @param resolvedDataMime MIME type from `ContentResolver.getType(dataUri)` when `intent.type` is null.
     * @param resolvedStreamMime MIME type from `ContentResolver.getType(streamUri)` when `intent.type` is null.
     */
    fun classify(
        action: String?,
        mimeType: String?,
        dataUri: String? = null,
        dataScheme: String? = null,
        resolvedDataMime: String? = null,
        dataDisplayName: String? = null,
        streamUri: String? = null,
        streamScheme: String? = null,
        resolvedStreamMime: String? = null,
        streamDisplayName: String? = null,
        subject: String? = null,
        extraText: String? = null,
        useStylusMode: Boolean = false,
        defaultSharedTitle: String = "Shared note",
        defaultNoteTitle: String = "Note",
    ): IncomingNoteAction? {
        val mime = normalizeMime(mimeType)
        return when (action) {
            ACTION_CREATE_NOTE, ACTION_GMS_CREATE_NOTE -> {
                val normalizedText = extraText?.let(::normalizePlainText)?.takeIf { it.isNotBlank() }
                IncomingNoteAction.CreateNote(
                    useStylusMode = useStylusMode,
                    initialTitle = sanitizeTitle(subject),
                    initialText = normalizedText,
                )
            }
            ACTION_CAMERA_NOTE -> IncomingNoteAction.CreateNote(
                useStylusMode = true,
                launchCamera = true,
            )
            ACTION_VIEW -> {
                val uri = dataUri?.takeIf { it.isNotBlank() } ?: return null
                val scheme = dataScheme?.lowercase(Locale.ROOT)
                val effectiveMime = mime ?: normalizeMime(resolvedDataMime)
                when {
                    effectiveMime in IMPORT_FILE_TYPES -> IncomingNoteAction.ImportFile(uri)
                    effectiveMime == MIME_TEXT_PLAIN && (scheme == null || scheme in SUPPORTED_FILE_SCHEMES) -> {
                        IncomingNoteAction.ImportText(
                            defaultTitle = deriveTitle(subject, dataDisplayName, null, defaultNoteTitle),
                            text = null,
                            streamUri = uri,
                            fromFile = true,
                        )
                    }
                    else -> null
                }
            }
            ACTION_SEND -> {
                val stream = streamUri?.takeIf { it.isNotBlank() }
                val effectiveStreamMime = mime ?: normalizeMime(resolvedStreamMime)
                val sScheme = streamScheme?.lowercase(Locale.ROOT)
                if (stream != null && effectiveStreamMime in IMPORT_FILE_TYPES) {
                    return IncomingNoteAction.ImportFile(stream)
                }
                if (stream != null && effectiveStreamMime?.startsWith("image/") == true &&
                    (sScheme == null || sScheme in SUPPORTED_FILE_SCHEMES)
                ) {
                    return IncomingNoteAction.ImportImage(
                        uri = stream,
                        caption = extraText?.let(::normalizePlainText)?.takeIf { it.isNotBlank() },
                    )
                }
                if (mime == MIME_TEXT_PLAIN || (mime == null && effectiveStreamMime == MIME_TEXT_PLAIN)) {
                    if (stream != null && (sScheme == null || sScheme in SUPPORTED_FILE_SCHEMES)) {
                        return IncomingNoteAction.ImportText(
                            defaultTitle = deriveTitle(subject, streamDisplayName, null, defaultSharedTitle),
                            text = null,
                            streamUri = stream,
                            fromFile = true,
                        )
                    }
                    val normalized = extraText?.let(::normalizePlainText)
                    if (!normalized.isNullOrEmpty()) {
                        return IncomingNoteAction.ImportText(
                            defaultTitle = deriveTitle(subject, null, normalized, defaultSharedTitle),
                            text = normalized,
                            streamUri = null,
                            fromFile = false,
                        )
                    }
                }
                null
            }
            else -> null
        }
    }
}
