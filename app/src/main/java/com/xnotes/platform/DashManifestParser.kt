package com.xnotes.platform

import android.util.Xml
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.xml.sax.InputSource
import org.xmlpull.v1.XmlPullParser
import java.net.URI
import java.time.Duration
import kotlin.math.ceil

internal data class DashByteRange(val start: Long, val endInclusive: Long) {
    init { require(start >= 0L && endInclusive >= start) }
    val length: Long get() = endInclusive - start + 1L
}

internal data class DashSegmentRef(val url: String, val range: DashByteRange? = null)

internal data class DashBaseIndex(
    val url: String,
    val indexRange: DashByteRange,
    val initialization: DashSegmentRef?,
)

internal data class DashTrack(
    val representationId: String,
    val bandwidth: Long,
    val mimeType: String,
    val codecs: String?,
    val initialization: DashSegmentRef?,
    val segments: List<DashSegmentRef>,
    val baseIndex: DashBaseIndex? = null,
)

internal data class DashManifest(val video: DashTrack, val audio: DashTrack)

/** Defensive single-period MPD parser. It never attempts to process protected content. */
internal object DashManifestParser {
    private const val MAX_SEGMENTS = 100_000
    private const val MAX_XML_DEPTH = 64
    private val templatePattern = Regex("\\$(RepresentationID|Bandwidth|Number|Time)(%0\\d+d)?\\$")

    private data class Node(
        val name: String,
        val attrs: Map<String, String>,
        val children: MutableList<Node> = mutableListOf(),
        val text: StringBuilder = StringBuilder(),
    ) {
        fun attr(name: String) = attrs[name]
    }

    fun parse(xml: String, manifestUrl: String): DashManifest {
        require(xml.isNotBlank()) { "DASH manifest is empty" }
        val root = parseTree(xml)
        require(root.name.substringAfter(':') == "MPD") { "The response is not an MPD manifest" }
        if (root.descendants().any { it.name.substringAfter(':') == "ContentProtection" }) {
            throw UnsupportedOperationException("Protected stream: this MPD declares ContentProtection")
        }
        val periods = root.children.filter { it.name.substringAfter(':') == "Period" }
        require(periods.size == 1) { "DASH with multiple or missing Periods is not supported" }
        val period = periods.single()
        val mpdBase = firstBase(root, manifestUrl)
        val periodBase = firstBase(period, mpdBase)
        val periodDuration = parseIsoDuration(period.attr("duration"))
            ?: parseIsoDuration(root.attr("mediaPresentationDuration"))
            ?: throw UnsupportedOperationException("DASH Period duration is missing; segment enumeration is not safe")
        val periodTemplate = period.childLocal("SegmentTemplate")
        val periodList = period.childLocal("SegmentList")
        val periodBaseAddress = period.childLocal("SegmentBase")
        val adaptations = period.children.filter { it.name.substringAfter(':') == "AdaptationSet" }

        val candidates = mutableListOf<Pair<String, DashTrack>>()
        for (adaptation in adaptations) {
            val adaptationBase = firstBase(adaptation, periodBase)
            for (representation in adaptation.children.filter { it.name.substringAfter(':') == "Representation" }) {
                val repBase = firstBase(representation, adaptationBase)
                val mime = representation.attr("mimeType") ?: adaptation.attr("mimeType") ?: ""
                val contentType = representation.attr("contentType") ?: adaptation.attr("contentType")
                    ?: mime.substringBefore('/').takeIf { '/' in mime }.orEmpty()
                val kind = when (contentType.lowercase()) {
                    "video" -> "video"
                    "audio" -> "audio"
                    else -> when {
                        mime.startsWith("video/", true) -> "video"
                        mime.startsWith("audio/", true) -> "audio"
                        else -> continue
                    }
                }
                val id = representation.attr("id") ?: "rep-${candidates.size}"
                val bandwidth = representation.attr("bandwidth")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
                val codecs = representation.attr("codecs") ?: adaptation.attr("codecs")
                val normalizedMime = mime.ifBlank { if (kind == "video") "video/mp4" else "audio/mp4" }
                val templateNodes = listOfNotNull(periodTemplate, adaptation.childLocal("SegmentTemplate"), representation.childLocal("SegmentTemplate"))
                val listNodes = listOfNotNull(periodList, adaptation.childLocal("SegmentList"), representation.childLocal("SegmentList"))
                val baseNodes = listOfNotNull(periodBaseAddress, adaptation.childLocal("SegmentBase"), representation.childLocal("SegmentBase"))
                val track = when {
                    templateNodes.isNotEmpty() -> resolveTemplate(templateNodes, repBase, id, bandwidth, periodDuration)
                    listNodes.isNotEmpty() -> resolveList(listNodes, repBase)
                    baseNodes.isNotEmpty() -> resolveBase(baseNodes, repBase)
                    else -> throw UnsupportedOperationException("DASH representation $id has no supported SegmentTemplate, SegmentList, or SegmentBase")
                }.let { it.copy(representationId = id, bandwidth = bandwidth, mimeType = normalizedMime, codecs = codecs) }
                candidates += kind to track
            }
        }
        val video = candidates.filter { it.first == "video" }.maxByOrNull { it.second.bandwidth }?.second
            ?: throw UnsupportedOperationException("The MPD has no downloadable video Representation")
        val audio = candidates.filter { it.first == "audio" }.maxByOrNull { it.second.bandwidth }?.second
            ?: throw UnsupportedOperationException("The MPD has no downloadable audio Representation")
        return DashManifest(video, audio)
    }

    private fun resolveTemplate(
        nodes: List<Node>, base: String, id: String, bandwidth: Long, periodDurationSeconds: Double,
    ): DashTrack {
        val attrs = nodes.flatMap { it.attrs.entries }.associate { it.toPair() }
        val media = attrs["media"] ?: throw UnsupportedOperationException("DASH SegmentTemplate has no media template")
        val timescale = attrs["timescale"]?.toLongOrNull()?.takeIf { it > 0 } ?: 1L
        val startNumber = attrs["startNumber"]?.toLongOrNull() ?: 1L
        val initialization = attrs["initialization"]?.let { substitute(it, id, bandwidth, startNumber, 0L) }
            ?.let { DashSegmentRef(resolve(base, it)) }
        val timelineNode = nodes.asReversed().firstNotNullOfOrNull { it.childLocal("SegmentTimeline") }
        val entries = mutableListOf<Pair<Long?, Pair<Long, Int>>>()
        if (timelineNode != null) {
            var previousTime: Long? = null
            timelineNode.childrenLocal("S").forEach { s ->
                val d = s.attr("d")?.toLongOrNull()?.takeIf { it > 0L }
                    ?: throw UnsupportedOperationException("DASH SegmentTimeline contains an invalid duration")
                val t = s.attr("t")?.toLongOrNull() ?: previousTime
                val repeat = s.attr("r")?.toIntOrNull() ?: 0
                entries += (t to (d to repeat))
                previousTime = t?.let { it + d * (repeat + 1L) }
            }
        }
        val pairs = mutableListOf<Pair<Long, Long>>()
        if (entries.isNotEmpty()) {
            var number = startNumber
            var cursor = 0L
            entries.forEachIndexed { index, (rawTime, durationRepeat) ->
                val (duration, repeatValue) = durationRepeat
                val time = rawTime ?: cursor
                val nextTime = entries.getOrNull(index + 1)?.first
                val repeat = when {
                    repeatValue >= 0 -> repeatValue
                    nextTime != null -> (((nextTime - time) / duration) - 1L).coerceIn(0L, MAX_SEGMENTS.toLong()).toInt()
                    else -> (ceil((periodDurationSeconds * timescale - time).coerceAtLeast(0.0) / duration).toInt() - 1).coerceAtLeast(0)
                }
                if (pairs.size + repeat + 1 > MAX_SEGMENTS) throw UnsupportedOperationException("DASH manifest contains too many segments")
                for (offset in 0..repeat) {
                    val segmentTime = time + duration * offset
                    pairs += number++ to segmentTime
                }
                cursor = time + duration * (repeat + 1L)
            }
        } else {
            val duration = attrs["duration"]?.toLongOrNull()?.takeIf { it > 0L }
                ?: throw UnsupportedOperationException("DASH SegmentTemplate needs SegmentTimeline or a positive duration")
            val count = ceil(periodDurationSeconds * timescale / duration).toInt().coerceIn(1, MAX_SEGMENTS + 1)
            if (count > MAX_SEGMENTS) throw UnsupportedOperationException("DASH manifest contains too many segments")
            repeat(count) { index -> pairs += (startNumber + index) to (index.toLong() * duration) }
        }
        val segments = pairs.map { (number, time) ->
            DashSegmentRef(resolve(base, substitute(media, id, bandwidth, number, time)))
        }
        if (segments.isEmpty()) throw UnsupportedOperationException("DASH SegmentTemplate produced no segments")
        return DashTrack(id, bandwidth, "", null, initialization, segments)
    }

    private fun resolveList(nodes: List<Node>, base: String): DashTrack {
        val attrs = nodes.flatMap { it.attrs.entries }.associate { it.toPair() }
        val sourceNode = nodes.asReversed().firstNotNullOfOrNull { it.childLocal("Initialization") }
        val init = sourceNode?.let { node ->
            val url = node.attr("sourceURL")?.let { resolve(base, it) } ?: base
            DashSegmentRef(url, parseRange(node.attr("range")))
        }
        val urls = nodes.asReversed().firstNotNullOfOrNull { node -> node.childrenLocal("SegmentURL").takeIf { it.isNotEmpty() } }
            ?: throw UnsupportedOperationException("DASH SegmentList has no SegmentURL entries")
        if (urls.isEmpty() || urls.size > MAX_SEGMENTS) throw UnsupportedOperationException("DASH SegmentList is empty or too large")
        val segments = urls.map { node ->
            val media = node.attr("media") ?: throw UnsupportedOperationException("DASH SegmentURL has no media URL")
            DashSegmentRef(resolve(base, media), parseRange(node.attr("mediaRange")))
        }
        return DashTrack("", 0, "", null, init, segments)
    }

    private fun resolveBase(nodes: List<Node>, base: String): DashTrack {
        val attrs = nodes.flatMap { it.attrs.entries }.associate { it.toPair() }
        val indexRange = parseRange(attrs["indexRange"])
        val initNode = nodes.asReversed().firstNotNullOfOrNull { it.childLocal("Initialization") }
        val init = initNode?.let { node ->
            val url = node.attr("sourceURL")?.let { resolve(base, it) } ?: base
            DashSegmentRef(url, parseRange(node.attr("range")))
        }
        val baseIndex = indexRange?.let { DashBaseIndex(base, it, init ?: if (it.start > 0) DashSegmentRef(base, DashByteRange(0, it.start - 1)) else null) }
        val segments = if (baseIndex == null) listOf(DashSegmentRef(base)) else emptyList()
        return DashTrack("", 0, "", null, init, segments, baseIndex)
    }

    private fun parseTree(xml: String): Node {
        // Android's XmlPullParser is the supported platform parser. DocumentBuilderFactory on some
        // WebView/Android builds advertises an invalid "Unknown 0.0" provider and cannot parse any MPD.
        val vmName = System.getProperty("java.vm.name").orEmpty()
        val runtimeName = System.getProperty("java.runtime.name").orEmpty()
        return if (vmName.contains("Dalvik", true) || runtimeName.contains("Android", true)) {
            parseAndroidXml(xml)
        } else {
            parseJvmXml(xml)
        }
    }

    private fun parseAndroidXml(xml: String): Node {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
            setInput(StringReader(xml))
        }
        val stack = ArrayDeque<Node>()
        var root: Node? = null
        var depth = 0
        try {
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                when (parser.eventType) {
                    XmlPullParser.START_TAG -> {
                        if (++depth > MAX_XML_DEPTH) throw IllegalArgumentException("MPD XML is nested too deeply")
                        val attrs = buildMap {
                            for (index in 0 until parser.attributeCount) {
                                put(parser.getAttributeName(index).substringAfter(':'), parser.getAttributeValue(index))
                            }
                        }
                        val node = Node(parser.name, attrs)
                        stack.lastOrNull()?.children?.add(node) ?: run { root = node }
                        stack.addLast(node)
                    }
                    XmlPullParser.TEXT, XmlPullParser.CDSECT -> stack.lastOrNull()?.text?.append(parser.text)
                    XmlPullParser.END_TAG -> {
                        if (stack.isNotEmpty()) stack.removeLast()
                        depth--
                    }
                }
                parser.next()
            }
        } catch (error: Exception) {
            throw IllegalArgumentException("Could not parse DASH MPD XML with Android XmlPullParser: ${error.message ?: error.javaClass.simpleName}", error)
        }
        return root ?: throw IllegalArgumentException("MPD XML has no root element")
    }

    /** Host-JVM parser keeps local unit tests independent of Android framework stubs. */
    private fun parseJvmXml(xml: String): Node {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            isXIncludeAware = false
            isExpandEntityReferences = false
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        }
        val document = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        fun convert(element: org.w3c.dom.Element, depth: Int): Node {
            if (depth > MAX_XML_DEPTH) throw IllegalArgumentException("MPD XML is nested too deeply")
            val attrs = buildMap {
                val source = element.attributes
                for (index in 0 until source.length) {
                    val attr = source.item(index)
                    put(attr.nodeName.substringAfter(':'), attr.nodeValue)
                }
            }
            val node = Node(element.tagName, attrs)
            val children = element.childNodes
            for (index in 0 until children.length) {
                when (val child = children.item(index)) {
                    is org.w3c.dom.Element -> node.children += convert(child, depth + 1)
                    is org.w3c.dom.Text, is org.w3c.dom.CDATASection -> node.text.append(child.nodeValue)
                }
            }
            return node
        }
        return convert(document.documentElement, 1)
    }

    private fun firstBase(node: Node, parent: String): String {
        val value = node.childrenLocal("BaseURL").firstOrNull()?.text?.toString()?.trim().orEmpty()
        return if (value.isBlank()) parent else resolve(parent, value)
    }

    private fun substitute(template: String, id: String, bandwidth: Long, number: Long, time: Long): String =
        template.replace("\$\$", "\u0000").let { protected ->
            templatePattern.replace(protected) { match ->
                val raw = when (match.groupValues[1]) {
                    "RepresentationID" -> id
                    "Bandwidth" -> bandwidth.toString()
                    "Number" -> number.toString()
                    else -> time.toString()
                }
                val fmt = match.groupValues[2]
                if (fmt.isNotEmpty() && match.groupValues[1] != "RepresentationID") {
                    val width = fmt.drop(2).dropLast(1).toIntOrNull()?.coerceIn(1, 20) ?: 1
                    raw.padStart(width, '0')
                } else raw
            }.replace('\u0000', '$')
        }

    private fun parseRange(raw: String?): DashByteRange? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split('-', limit = 2)
        if (parts.size != 2) throw UnsupportedOperationException("DASH byte range is malformed")
        val start = parts[0].toLongOrNull() ?: throw UnsupportedOperationException("DASH byte range is malformed")
        val end = parts[1].toLongOrNull() ?: throw UnsupportedOperationException("DASH byte range is malformed")
        return DashByteRange(start, end)
    }

    private fun parseIsoDuration(value: String?): Double? = runCatching {
        value?.let { Duration.parse(it).toMillis() / 1000.0 }
    }.getOrNull()?.takeIf { it > 0.0 }

    private fun resolve(base: String, reference: String): String = URI(base).resolve(reference).normalize().toString()

    private fun Node.childLocal(name: String) = children.firstOrNull { it.name.substringAfter(':') == name }
    private fun Node.childrenLocal(name: String) = children.filter { it.name.substringAfter(':') == name }
    private fun Node.descendants(): Sequence<Node> = sequence { for (child in children) { yield(child); yieldAll(child.descendants()) } }
}
