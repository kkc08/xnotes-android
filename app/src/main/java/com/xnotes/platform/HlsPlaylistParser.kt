package com.xnotes.platform

import java.net.URI
import java.net.URL

internal data class HlsByteRange(val offset: Long, val length: Long)
internal data class HlsEncryptionKey(val url: String, val ivHex: String?, val method: String)
internal data class HlsSegmentSpec(
    val url: String,
    val sequenceNumber: Long,
    val byteRange: HlsByteRange? = null,
    val encryptionKey: HlsEncryptionKey? = null,
)
internal data class HlsVariant(
    val url: String,
    val bandwidth: Long,
    val codecs: String?,
    val audioGroup: String?,
)
internal data class HlsMaster(
    val variants: List<HlsVariant>,
    val separateAudioGroups: Set<String>,
)
internal data class HlsMediaPlaylist(
    val initSegment: HlsSegmentSpec?,
    val segments: List<HlsSegmentSpec>,
    val isLiveSnapshot: Boolean,
    val outputExtension: String,
)

/** Small, defensive HLS parser for ordinary AES-128 VOD and finite live-window snapshots. */
internal object HlsPlaylistParser {
    private val attributeRegex = Regex("""([A-Za-z0-9-]+)=(?:"([^"]*)"|([^,]*))""")

    fun parseMaster(text: String, baseUrl: String): HlsMaster? {
        val lines = validLines(text) ?: return null
        val variants = mutableListOf<HlsVariant>()
        val audioGroups = mutableSetOf<String>()
        var pendingAttributes: Map<String, String>? = null
        for (line in lines) {
            when {
                line.startsWith("#EXT-X-MEDIA:", ignoreCase = true) -> {
                    val attrs = parseAttributes(line.substringAfter(':'))
                    if (attrs["TYPE"].equals("AUDIO", true)) attrs["GROUP-ID"]?.let(audioGroups::add)
                }
                line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true) -> {
                    pendingAttributes = parseAttributes(line.substringAfter(':'))
                }
                line.isNotBlank() && !line.startsWith("#") && pendingAttributes != null -> {
                    val attrs = pendingAttributes!!
                    val resolved = resolveHttpUrl(baseUrl, line) ?: return null
                    variants += HlsVariant(
                        url = resolved,
                        bandwidth = (attrs["AVERAGE-BANDWIDTH"] ?: attrs["BANDWIDTH"])?.toLongOrNull() ?: 0L,
                        codecs = attrs["CODECS"],
                        audioGroup = attrs["AUDIO"],
                    )
                    pendingAttributes = null
                }
            }
        }
        return variants.takeIf { it.isNotEmpty() }?.let { HlsMaster(it, audioGroups) }
    }

    fun parseMedia(text: String, baseUrl: String): HlsMediaPlaylist? {
        val lines = validLines(text) ?: return null
        var mediaSequence = 0L
        var sequence = 0L
        var hasEndList = false
        var pendingSegment = false
        var pendingRangeRaw: String? = null
        var activeKey: HlsEncryptionKey? = null
        var initSegment: HlsSegmentSpec? = null
        var previousRangeEnd = 0L
        var previousRangeUrl: String? = null
        var outputExtension = "ts"
        val segments = mutableListOf<HlsSegmentSpec>()

        for (line in lines) {
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:", true) -> {
                    mediaSequence = line.substringAfter(':').trim().toLongOrNull() ?: return null
                    sequence = mediaSequence
                }
                line.startsWith("#EXT-X-ENDLIST", true) -> hasEndList = true
                line.startsWith("#EXTINF:", true) -> pendingSegment = true
                line.startsWith("#EXT-X-BYTERANGE:", true) -> {
                    pendingRangeRaw = line.substringAfter(':').trim()
                }
                line.startsWith("#EXT-X-KEY:", true) -> {
                    val attrs = parseAttributes(line.substringAfter(':'))
                    val method = attrs["METHOD"] ?: return null
                    if (method.equals("NONE", true)) {
                        activeKey = null
                    } else {
                        if (!method.equals("AES-128", true) ||
                            (attrs["KEYFORMAT"] != null && !attrs["KEYFORMAT"].equals("identity", true))
                        ) throw UnsupportedOperationException("HLS encryption $method is not supported")
                        val keyUri = attrs["URI"]?.let { resolveHttpUrl(baseUrl, it) }
                            ?: throw UnsupportedOperationException("HLS AES-128 key URL is missing")
                        activeKey = HlsEncryptionKey(keyUri, attrs["IV"]?.removePrefix("0x")?.removePrefix("0X"), method)
                    }
                }
                line.startsWith("#EXT-X-MAP:", true) -> {
                    val attrs = parseAttributes(line.substringAfter(':'))
                    val uri = attrs["URI"]?.let { resolveHttpUrl(baseUrl, it) } ?: return null
                    val range = attrs["BYTERANGE"]?.let { parseRange(it, 0L) }
                    if (attrs["BYTERANGE"] != null && range == null) return null
                    initSegment = HlsSegmentSpec(uri, sequence, range, activeKey)
                    outputExtension = "mp4"
                }
                line.startsWith("#EXT-X-SESSION-KEY:", true) -> {
                    val attrs = parseAttributes(line.substringAfter(':'))
                    val method = attrs["METHOD"] ?: "NONE"
                    if (!method.equals("NONE", true)) {
                        throw UnsupportedOperationException("HLS session-key encryption is not supported")
                    }
                }
                line.isNotBlank() && !line.startsWith("#") && pendingSegment -> {
                    val uri = resolveHttpUrl(baseUrl, line) ?: return null
                    val rangeText = pendingRangeRaw
                    pendingRangeRaw = null
                    val range = rangeText?.let { parseRange(it, if (previousRangeUrl == uri) previousRangeEnd else 0L) }
                    if (rangeText != null && range == null) return null
                    if (range != null) {
                        previousRangeEnd = range.offset + range.length
                        previousRangeUrl = uri
                    } else {
                        previousRangeEnd = 0L
                        previousRangeUrl = null
                    }
                    if (initSegment == null && uri.substringBefore('?').endsWith(".m4s", true)) outputExtension = "mp4"
                    segments += HlsSegmentSpec(uri, sequence++, range, activeKey?.let { key ->
                        if (key.ivHex == null) key.copy(ivHex = sequenceIv(sequence - 1)) else key
                    })
                    pendingSegment = false
                }
            }
        }
        if (segments.isEmpty()) return null
        return HlsMediaPlaylist(
            initSegment = initSegment,
            segments = segments,
            isLiveSnapshot = !hasEndList,
            outputExtension = outputExtension,
        )
    }

    fun chooseVariant(master: HlsMaster): HlsVariant? = master.variants
        .filter { it.url.startsWith("https://") || it.url.startsWith("http://") }
        .maxWithOrNull(compareBy<HlsVariant> { it.bandwidth }.thenBy { it.url })

    fun hasSeparateAudio(variant: HlsVariant, master: HlsMaster): Boolean =
        variant.audioGroup != null && variant.audioGroup in master.separateAudioGroups

    fun sequenceIv(sequence: Long): String {
        val bytes = ByteArray(16)
        var value = sequence
        for (index in bytes.lastIndex downTo 0) {
            bytes[index] = (value and 0xff).toByte()
            value = value ushr 8
        }
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun parseRange(value: String, implicitOffset: Long): HlsByteRange? {
        val parts = value.trim().split('@', limit = 2)
        val length = parts[0].toLongOrNull()?.takeIf { it > 0L } ?: return null
        val offset = if (parts.size == 2) parts[1].toLongOrNull() ?: return null else implicitOffset
        if (offset < 0L || offset > Long.MAX_VALUE - length) return null
        return HlsByteRange(offset, length)
    }

    private fun parseAttributes(value: String): Map<String, String> = buildMap {
        attributeRegex.findAll(value).forEach { match ->
            put(match.groupValues[1].uppercase(), match.groupValues[2].ifEmpty { match.groupValues[3] }.trim())
        }
    }

    private fun validLines(text: String): List<String>? {
        if (text.isBlank() || text.length > MAX_PLAYLIST_CHARS) return null
        val lines = text.removePrefix("\uFEFF").lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        return lines.takeIf { it.firstOrNull() == "#EXTM3U" }
    }

    private fun resolveHttpUrl(base: String, relative: String): String? = runCatching {
        val resolved = URI(base).resolve(relative.trim().trim('"')).toURL()
        resolved.toURI().normalize().toString().takeIf { resolved.protocol == "http" || resolved.protocol == "https" }
    }.getOrNull()

    private const val MAX_PLAYLIST_CHARS = 4 * 1024 * 1024
}
