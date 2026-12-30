package com.xnotes.platform

import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.VideoStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

internal data class ResolvedYouTubeVideo(
    val title: String,
    val streamUrl: String,
    val mimeType: String,
    val fileName: String,
    val resolution: String,
)

/** Resolves a YouTube watch URL to the best progressive A/V stream for the in-app download queue. */
internal object YouTubeStreamResolver {
    @Volatile private var initialized = false

    @Synchronized
    private fun ensureInitialized() {
        if (!initialized) {
            NewPipe.init(YouTubeHttpDownloader)
            initialized = true
        }
    }

    fun resolve(videoUrl: String): ResolvedYouTubeVideo {
        ensureInitialized()
        val info = StreamInfo.getInfo(NewPipe.getService("YouTube"), videoUrl)
        val progressive = info.videoStreams
            .asSequence()
            .filter { it.isUrl() && !it.isVideoOnly() }
            .maxWithOrNull(
                compareBy<VideoStream> { resolutionHeight(it.getResolution()) }
                    .thenBy { it.getBitrate() },
            )
            ?: throw IOException(
                "YouTube did not provide a progressive video-with-audio stream. " +
                    "This upload may only expose separate adaptive tracks, which this downloader does not merge.",
            )
        val streamUrl = progressive.content
            .takeIf { it.startsWith("https://") || it.startsWith("http://") }
            ?: throw IOException("The extracted YouTube stream URL was empty or unsupported")
        val format = progressive.format
        val suffix = format?.getSuffix()?.takeIf { it.matches(Regex("[A-Za-z0-9]{2,5}")) } ?: "mp4"
        val mime = format?.getMimeType()?.takeIf { it.contains('/') } ?: "video/mp4"
        val title = info.name?.takeIf { it.isNotBlank() } ?: "YouTube video"
        val safeStem = title
            .replace(Regex("[\\u0000-\\u001f\\\\/:*?\"<>|]"), "_")
            .trim()
            .trim('.', ' ')
            .take(120)
            .ifBlank { "YouTube video" }
        return ResolvedYouTubeVideo(
            title = title,
            streamUrl = streamUrl,
            mimeType = mime,
            fileName = "$safeStem.$suffix",
            resolution = progressive.getResolution().ifBlank { "unknown resolution" },
        )
    }

    private fun resolutionHeight(resolution: String): Int =
        Regex("(\\d{2,4})p").find(resolution)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    /** Minimal HTTP implementation required by NewPipe Extractor; response bodies are bounded. */
    private object YouTubeHttpDownloader : Downloader() {
        override fun execute(request: Request): Response {
            val connection = (URL(request.url()).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                requestMethod = request.httpMethod()
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0 Mobile Safari/537.36")
                request.headers().forEach { (name, values) ->
                    values.forEachIndexed { index, value ->
                        if (index == 0) setRequestProperty(name, value) else addRequestProperty(name, value)
                    }
                }
                request.dataToSend()?.let { body ->
                    doOutput = true
                    outputStream.use { it.write(body) }
                }
            }
            try {
                val status = connection.responseCode
                val bodyStream = if (status >= 400) connection.errorStream else connection.inputStream
                val body = bodyStream?.use { input ->
                    val output = ByteArrayOutputStream()
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (output.size() + count > MAX_EXTRACTOR_BODY_BYTES) {
                            throw IOException("YouTube extractor response exceeded the 12 MiB safety limit")
                        }
                        output.write(buffer, 0, count)
                    }
                    String(output.toByteArray(), StandardCharsets.UTF_8)
                }.orEmpty()
                val headers = connection.headerFields.entries
                    .filter { it.key != null && it.value != null }
                    .associate { it.key to it.value }
                return Response(status, connection.responseMessage, headers, body, connection.url.toString())
            } finally {
                connection.disconnect()
            }
        }
    }

    private const val MAX_EXTRACTOR_BODY_BYTES = 12 * 1024 * 1024
}
