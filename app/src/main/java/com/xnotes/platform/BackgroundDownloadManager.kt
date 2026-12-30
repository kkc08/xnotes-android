package com.xnotes.platform

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.util.Base64
import android.webkit.URLUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.CipherInputStream
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONArray
import org.json.JSONObject

enum class DownloadStatus { QUEUED, DOWNLOADING, DONE, FAILED }

data class DownloadItem(
    val id: String,
    val fileName: String,
    val url: String,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val bytesDownloaded: Long = 0L,
    val totalBytes: Long = -1L,
    val file: File? = null,
    /** Content URI of the copy saved into the user's SAF-granted folder, when one was requested. */
    val savedUri: String? = null,
    /** SAF staging document in the selected folder, deleted or renamed when a job completes. */
    val temporaryUri: String? = null,
    val error: String? = null,
    val diagnostics: String? = null,
    val imported: Boolean = false,
) {
    val progress: Float?
        get() = if (totalBytes > 0L) (bytesDownloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else null
}

/**
 * Parallel background download manager backed by [DownloadService] so downloads keep running
 * even when the user leaves the app.
 */
object BackgroundDownloadManager {
    private const val MAX_PARALLEL = 4
    private const val PREFS_NAME = "background_download_history"
    private const val PREFS_ITEMS = "items"
    private const val MAX_BLOB_DOWNLOAD_BYTES = 2L * 1024L * 1024L * 1024L
    private const val MAX_DOWNLOAD_BYTES = 2L * 1024L * 1024L * 1024L
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 120_000
    private const val MAX_DOWNLOAD_ATTEMPTS = 3
    private const val MAX_HLS_MANIFEST_BYTES = 4 * 1024 * 1024
    private const val MAX_HLS_KEY_BYTES = 64
    private const val MAX_HLS_VARIANTS = 64
    private const val MAX_HLS_SEGMENTS = 100_000
    private const val MAX_HLS_RETRY_DELAY_MS = 30_000L
    private const val MAX_DASH_SEGMENTS = 100_000
    private const val MAX_DASH_SIDX_BYTES = 4 * 1024 * 1024
    private const val MAX_DASH_TRACK_BYTES = 2L * 1024L * 1024L * 1024L

    private class DownloadHttpException(
        val statusCode: Int,
        val retryAfterMillis: Long?,
        val finalUrl: String,
        val contentType: String?,
        message: String,
    ) : IOException(message)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(MAX_PARALLEL)
    private val jobs = ConcurrentHashMap<String, Job>()
    private data class DiagnosticContext(
        val stage: String,
        val httpStatus: Int? = null,
        val contentType: String? = null,
        val finalUrl: String? = null,
        val targetUri: String? = null,
    )
    private data class FetchedText(
        val text: String,
        val finalUrl: String,
        val httpStatus: Int,
        val contentType: String?,
    )
    private val diagnosticContexts = ConcurrentHashMap<String, DiagnosticContext>()

    private data class BlobSession(
        val app: Context,
        val temporaryUri: Uri,
        val fileName: String,
        val output: java.io.OutputStream,
        val mimeType: String?,
        val destinationTreeUri: String,
        var bytes: Long = 0L,
        var lastUpdateMs: Long = 0L,
    )
    private val blobSessions = ConcurrentHashMap<String, BlobSession>()
    private val treeLocks = ConcurrentHashMap<String, Any>()
    private val initLock = Any()
    @Volatile private var appContext: Context? = null
    private var loadedFromDisk = false

    private val _items = MutableStateFlow<List<DownloadItem>>(emptyList())
    val items: StateFlow<List<DownloadItem>> = _items.asStateFlow()

    fun downloadsDir(context: Context): File =
        File(context.applicationContext.filesDir, "notepad_downloads").apply { mkdirs() }

    /** Load saved download history before the Downloads tab is shown or a new job is queued. */
    fun initialize(context: Context) {
        val app = context.applicationContext
        synchronized(initLock) {
            appContext = app
            if (loadedFromDisk) return
            val stored = runCatching {
                val json = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(PREFS_ITEMS, "[]") ?: "[]"
                JSONArray(json)
            }.getOrNull()
            val restored = buildList {
                if (stored != null) for (i in 0 until stored.length()) {
                    val obj = stored.optJSONObject(i) ?: continue
                    val status = runCatching { DownloadStatus.valueOf(obj.optString("status")) }
                        .getOrDefault(DownloadStatus.FAILED)
                    val interrupted = status == DownloadStatus.QUEUED || status == DownloadStatus.DOWNLOADING
                    val path = obj.optString("file").takeIf { it.isNotBlank() && it != "null" }
                    val localFile = path?.let(::File)?.takeIf { it.isFile && it.exists() }
                    val uri = obj.optString("savedUri").takeIf { it.isNotBlank() && it != "null" }
                    val temporaryUri = obj.optString("temporaryUri").takeIf { it.isNotBlank() && it != "null" }
                    if (interrupted && temporaryUri != null) {
                        runCatching { DocumentsContract.deleteDocument(app.contentResolver, Uri.parse(temporaryUri)) }
                    }
                    val recoveredFinishedFile = interrupted && (localFile != null || uri != null)
                    add(
                        DownloadItem(
                            id = obj.optString("id"),
                            fileName = obj.optString("fileName", "download"),
                            url = obj.optString("url"),
                            status = when {
                                recoveredFinishedFile -> DownloadStatus.DONE
                                interrupted -> DownloadStatus.FAILED
                                else -> status
                            },
                            bytesDownloaded = maxOf(obj.optLong("bytesDownloaded"), if (recoveredFinishedFile) localFile?.length() ?: 0L else 0L),
                            totalBytes = if (recoveredFinishedFile) localFile?.length() ?: obj.optLong("totalBytes", -1L) else obj.optLong("totalBytes", -1L),
                            file = localFile,
                            savedUri = uri,
                            temporaryUri = null,
                            error = when {
                                recoveredFinishedFile -> null
                                interrupted -> "Interrupted when the app was closed"
                                else -> obj.optString("error").takeIf { it.isNotBlank() && it != "null" }
                            },
                            diagnostics = obj.optString("diagnostics").takeIf { it.isNotBlank() && it != "null" },
                            imported = obj.optBoolean("imported"),
                        ),
                    )
                }
            }
            _items.value = restored
            downloadsDir(app).listFiles()?.filter { it.name.endsWith(".part") }?.forEach { it.delete() }
            loadedFromDisk = true
            persistItems()
        }
    }

    /** Reconcile the log with completed PDF files left by older versions or interrupted app sessions. */
    fun reconcileLocalFiles(context: Context) {
        val app = context.applicationContext
        initialize(app)
        val dir = downloadsDir(app)
        val knownPaths = _items.value.mapNotNull { it.file?.absolutePath }.toSet()
        val recovered = dir.listFiles()
            ?.asSequence()
            ?.filter { it.isFile && it.length() > 0L && !it.name.endsWith(".part", ignoreCase = true) }
            ?.filter(::isPdfFile)
            ?.filter { it.absolutePath !in knownPaths }
            ?.map { file ->
                DownloadItem(
                    id = "recovered-${file.absolutePath.hashCode()}-${file.lastModified()}",
                    fileName = file.name,
                    url = "recovered-local-file",
                    status = DownloadStatus.DONE,
                    bytesDownloaded = file.length(),
                    totalBytes = file.length(),
                    file = file,
                )
            }
            ?.toList()
            .orEmpty()
        if (recovered.isNotEmpty()) {
            _items.update { current -> recovered + current }
            persistItems()
        }
    }

    private fun isPdfFile(file: File): Boolean {
        if (file.extension.equals("pdf", ignoreCase = true)) return true
        return runCatching {
            val header = ByteArray(5)
            file.inputStream().use { it.read(header) == header.size && String(header, Charsets.US_ASCII) == "%PDF-" }
        }.getOrDefault(false)
    }

    private fun persistItems() {
        val app = appContext ?: return
        val array = JSONArray()
        _items.value.forEach { item ->
            array.put(JSONObject().apply {
                put("id", item.id)
                put("fileName", item.fileName)
                put("url", item.url)
                put("status", item.status.name)
                put("bytesDownloaded", item.bytesDownloaded)
                put("totalBytes", item.totalBytes)
                put("file", item.file?.absolutePath ?: JSONObject.NULL)
                put("savedUri", item.savedUri ?: JSONObject.NULL)
                put("temporaryUri", item.temporaryUri ?: JSONObject.NULL)
                put("error", item.error ?: JSONObject.NULL)
                put("diagnostics", item.diagnostics ?: JSONObject.NULL)
                put("imported", item.imported)
            })
        }
        app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(PREFS_ITEMS, array.toString())
            .apply()
    }

    fun enqueueUrl(
        context: Context,
        url: String,
        suggestedFileName: String? = null,
        headers: Map<String, String> = emptyMap(),
        cookies: String? = null,
        userAgent: String? = null,
        mimeType: String? = null,
        destinationTreeUri: String? = null,
    ): String {
        val app = context.applicationContext
        initialize(app)
        val id = UUID.randomUUID().toString()
        val initialName = sanitizeFileName(
            suggestedFileName?.takeIf { it.isNotBlank() }
                ?: URLUtil.guessFileName(url, null, mimeType)
        )
        if (destinationTreeUri.isNullOrBlank()) {
            _items.update { listOf(DownloadItem(id, initialName, url, DownloadStatus.FAILED, error = "Choose a download folder from the Home tab first.", diagnostics = "Stage: SAVE\nHTTP status: not requested\nContent-Type: not available\nFinal URL: ${redactUrl(url)}\nBytes received: 0\nTarget URI: not selected\nException: MissingDestinationFolder")) + it }
            persistItems()
            return id
        }
        val item = DownloadItem(
            id = id,
            fileName = initialName,
            url = url,
            status = DownloadStatus.QUEUED,
        )
        _items.update { listOf(item) + it }
        persistItems()
        syncService(app)

        val job = scope.launch {
            try {
                semaphore.withPermit {
                    performDownload(app, id, url, initialName, headers, cookies, userAgent, mimeType, destinationTreeUri)
                }
                diagnosticContexts.remove(id)
            } catch (_: CancellationException) {
                // Removed by user
            } catch (e: Exception) {
                updateItem(id) { current ->
                    val http = e as? DownloadHttpException
                    val context = diagnosticContexts[id]
                    val stage = when {
                        e is UnsupportedOperationException || context?.stage == "FORMAT" -> "FORMAT"
                        http != null -> "TRANSFER"
                        current.temporaryUri != null -> "SAVE"
                        e.message.orEmpty().contains("PDF", ignoreCase = true) -> "VALIDATE"
                        else -> context?.stage ?: "TRANSFER"
                    }
                    val category = when {
                        stage == "SAVE" || stage == "OPEN" -> "Storage error"
                        stage == "FORMAT" || stage == "VALIDATE" -> "Unsupported or invalid format"
                        http != null || e is SocketException || e is SocketTimeoutException -> "Network error"
                        else -> "Download error"
                    }
                    current.copy(
                        status = DownloadStatus.FAILED,
                        error = "$category: ${e.message ?: "Download failed"}",
                        diagnostics = buildString {
                            appendLine("Stage: $stage")
                            appendLine("HTTP status: ${http?.statusCode ?: context?.httpStatus ?: "not available"}")
                            appendLine("Content-Type: ${http?.contentType ?: context?.contentType ?: "not available"}")
                            appendLine("Requested URL: ${redactUrl(current.url)}")
                            appendLine("Final URL: ${http?.finalUrl?.let(::redactUrl) ?: context?.finalUrl?.let(::redactUrl) ?: "not available"}")
                            appendLine("Bytes received: ${current.bytesDownloaded}")
                            appendLine("Target URI: ${current.temporaryUri ?: context?.targetUri ?: destinationTreeUri ?: "not available"}")
                            appendLine("Exception: ${e.javaClass.name}: ${e.message ?: "Download failed"}")
                            var cause: Throwable? = e.cause
                            var causeDepth = 0
                            while (causeDepth < 8) {
                                val currentCause = cause ?: break
                                appendLine("Caused by: ${currentCause.javaClass.name}: ${currentCause.message ?: "no message"}")
                                cause = currentCause.cause
                                causeDepth++
                            }
                            e.stackTrace.take(12).forEach { frame -> appendLine(" at $frame") }
                        },
                        temporaryUri = null,
                    )
                }
                diagnosticContexts.remove(id)
            } finally {
                diagnosticContexts.remove(id)
                jobs.remove(id)
                syncService(app)
            }
        }
        jobs[id] = job
        return id
    }

    private fun formatPageBridgeDiagnostics(raw: String?, destinationTreeUri: String?, bytesWritten: Long = 0L): String {
        val details = raw?.take(8_192)?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (details == null) return buildString {
            appendLine("Stage: PAGE BLOB CAPTURE")
            appendLine("HTTP status: not applicable (page-owned Blob/data URL)")
            appendLine("Content-Type: unavailable")
            appendLine("Bytes received by app: $bytesWritten")
            appendLine("Target URI: ${destinationTreeUri ?: "not available"}")
            append("Browser diagnostics: not supplied by the page bridge")
        }
        fun value(key: String): String = details.optString(key).takeIf { it.isNotBlank() && it != "null" }?.replace('\n', ' ')?.take(700) ?: "not available"
        return buildString {
            appendLine("Stage: ${value("stage")}")
            appendLine("HTTP status: ${value("httpStatus")} (page-owned Blob fetch; no normal file response when unavailable)")
            appendLine("Content-Type: ${value("blobType")}")
            appendLine("Bytes received by app: $bytesWritten")
            appendLine("Page URL (query redacted): ${value("pageUrl")}")
            appendLine("Page origin: ${value("pageOrigin")}")
            appendLine("Page title: ${value("pageTitle")}")
            appendLine("Source kind: ${value("sourceKind")}")
            appendLine("Source scheme: ${value("sourceScheme")}")
            appendLine("Captured Blob object available: ${value("capturedBlob")}")
            appendLine("Blob MIME type: ${value("blobType")}")
            appendLine("Blob size: ${value("blobSize")}")
            appendLine("URL revoke deferred: ${value("revokePending")}; already revoked by page: ${value("urlRevoked")}")
            appendLine("Document state: ${value("readyState")}; visibility: ${value("visibilityState")}")
            appendLine("Top frame: ${value("topFrame")}; service-worker controlled: ${value("serviceWorkerControlled")}")
            appendLine("Blob cache entries: ${value("cacheEntries")}; time to failure: ${value("durationMs")} ms")
            appendLine("User-Agent: ${value("userAgent")}")
            appendLine("Fetch status: ${value("fetchStatus")}; fetch response type: ${value("fetchResponseType")}")
            appendLine("Failure name/message: ${value("failureName")}: ${value("failureMessage")}")
            append("Target URI: ${destinationTreeUri ?: "not available"}")
        }
    }

    fun recordFailure(context: Context, fileName: String, reason: String, pageDiagnosticsJson: String? = null, destinationTreeUri: String? = null): String {
        val app = context.applicationContext
        initialize(app)
        val id = UUID.randomUUID().toString()
        _items.update {
            listOf(
                DownloadItem(
                    id = id,
                    fileName = sanitizeFileName(fileName),
                    url = "blob:pw-unavailable",
                    status = DownloadStatus.FAILED,
                    error = reason,
                    diagnostics = formatPageBridgeDiagnostics(pageDiagnosticsJson, destinationTreeUri),
                ),
            ) + it
        }
        persistItems()
        return id
    }

    /** Start a streamed WebView blob download without passing it through another app or holding it all in memory. */
    fun beginBlobDownload(
        context: Context,
        suggestedFileName: String,
        mimeType: String?,
        destinationTreeUri: String? = null,
    ): String {
        val app = context.applicationContext
        initialize(app)
        val id = UUID.randomUUID().toString()
        val name = sanitizeFileName(suggestedFileName.ifBlank { "download_${System.currentTimeMillis()}" })
        if (destinationTreeUri.isNullOrBlank()) {
            _items.update { listOf(DownloadItem(id, name, "blob:pw-live", DownloadStatus.FAILED, error = "Choose a download folder from the Home tab first.")) + it }
            persistItems()
            return ""
        }
        return runCatching {
            val temporary = createTemporaryDocument(app, destinationTreeUri, id, name, mimeType)
            val output = app.contentResolver.openOutputStream(temporary, "w")
                ?: throw IOException("The selected folder refused the download")
            blobSessions[id] = BlobSession(app, temporary, name, output, mimeType, destinationTreeUri)
            _items.update {
                listOf(DownloadItem(id, name, "blob:pw-live", DownloadStatus.DOWNLOADING, temporaryUri = temporary.toString())) + it
            }
            persistItems()
            syncService(app)
            id
        }.getOrElse { error ->
            _items.update { listOf(DownloadItem(id, name, "blob:pw-live", DownloadStatus.FAILED, error = error.message ?: "Could not create file in selected folder")) + it }
            persistItems()
            syncService(app)
            ""
        }
    }

    /** Append one Base64-encoded chunk from the PW page's Blob stream. */
    fun writeBlobDownloadChunk(id: String, base64Chunk: String): Boolean {
        val session = blobSessions[id] ?: return false
        return runCatching {
            val bytes = Base64.decode(base64Chunk, Base64.DEFAULT)
            synchronized(session) {
                if (session.bytes + bytes.size > MAX_BLOB_DOWNLOAD_BYTES) {
                    throw IOException("Web download exceeds the 2 GB in-app limit")
                }
                session.output.write(bytes)
                session.bytes += bytes.size
                val now = System.currentTimeMillis()
                if (now - session.lastUpdateMs >= 250L) {
                    session.lastUpdateMs = now
                    updateItem(id) { it.copy(bytesDownloaded = session.bytes) }
                    syncService(session.app)
                }
            }
            true
        }.getOrElse {
            failBlobDownload(id, it.message ?: "Could not save the web download")
            false
        }
    }

    fun finishBlobDownload(id: String): Boolean {
        val session = blobSessions.remove(id) ?: return false
        return runCatching {
            synchronized(session) { session.output.use { it.flush() } }
            val saved = finalizeTemporaryDocument(
                session.app, session.destinationTreeUri, session.temporaryUri, session.fileName, session.mimeType,
            )
            updateItem(id) {
                it.copy(
                    fileName = saved.second,
                    status = DownloadStatus.DONE,
                    bytesDownloaded = session.bytes,
                    totalBytes = session.bytes,
                    savedUri = saved.first.toString(),
                    temporaryUri = null,
                )
            }
            syncService(session.app)
            true
        }.getOrElse { error ->
            runCatching { DocumentsContract.deleteDocument(session.app.contentResolver, session.temporaryUri) }
            val reason = error.message ?: "Could not finish the web download"
            updateItem(id) { it.copy(status = DownloadStatus.FAILED, error = reason, savedUri = null, temporaryUri = null, file = null) }
            syncService(session.app)
            false
        }
    }

    fun failBlobDownload(id: String, reason: String, pageDiagnosticsJson: String? = null) {
        val session = blobSessions.remove(id)
        if (session != null) {
            runCatching { synchronized(session) { session.output.close() } }
            runCatching { DocumentsContract.deleteDocument(session.app.contentResolver, session.temporaryUri) }
            updateItem(id) {
                it.copy(
                    status = DownloadStatus.FAILED,
                    error = reason,
                    diagnostics = formatPageBridgeDiagnostics(pageDiagnosticsJson, session.destinationTreeUri, session.bytes),
                    temporaryUri = null,
                )
            }
            syncService(session.app)
        }
    }

    private fun performDownload(
        app: Context,
        id: String,
        url: String,
        initialName: String,
        headers: Map<String, String>,
        cookies: String?,
        userAgent: String?,
        mimeType: String?,
        destinationTreeUri: String?,
    ) {
        val treeUri = destinationTreeUri?.takeIf { it.isNotBlank() }
            ?: throw IOException("Choose a download folder from the Home tab first.")
        noteDiagnostic(id, DiagnosticContext("SAVE", finalUrl = url, targetUri = treeUri))
        verifyDestinationPermission(app, treeUri)
        if (isDashUrl(url, mimeType)) {
            performDashWithRetries(app, id, url, initialName, headers, cookies, userAgent, treeUri)
            return
        }
        if (isHlsUrl(url, mimeType)) {
            performHlsWithRetries(app, id, url, initialName, headers, cookies, userAgent, treeUri)
            return
        }

        var attempt = 0
        while (true) {
            attempt++
            updateItem(id) {
                it.copy(status = DownloadStatus.DOWNLOADING, bytesDownloaded = 0L, totalBytes = -1L, temporaryUri = null, error = null)
            }
            syncService(app)
            try {
                val conn = openDownloadConnection(url, headers, cookies, userAgent)
                try {
                    saveDownloadResponse(app, id, conn, initialName, mimeType, treeUri)
                } finally {
                    conn.disconnect()
                }
                return
            } catch (error: Exception) {
                if (attempt >= MAX_DOWNLOAD_ATTEMPTS || !isRetryableDownloadError(error)) throw error
                val waitMs = retryDelay(error, attempt)
                updateItem(id) { it.copy(error = "Connection interrupted; retrying (${attempt + 1}/$MAX_DOWNLOAD_ATTEMPTS)…") }
                syncService(app)
                sleepForRetry(waitMs)
            }
        }
    }

    private fun performDashWithRetries(
        app: Context,
        id: String,
        url: String,
        initialName: String,
        headers: Map<String, String>,
        cookies: String?,
        userAgent: String?,
        treeUri: String,
    ) {
        var attempt = 0
        while (true) {
            attempt++
            val workDir = File(app.cacheDir, "dash-$id").apply { deleteRecursively(); mkdirs() }
            try {
                updateItem(id) { it.copy(status = DownloadStatus.DOWNLOADING, bytesDownloaded = 0L, totalBytes = -1L, temporaryUri = null, error = null) }
                syncService(app)
                noteDiagnostic(id, DiagnosticContext("CONNECT", finalUrl = url, targetUri = treeUri))
                val response = fetchBoundedText(id, url, headers, cookies, userAgent, MAX_HLS_MANIFEST_BYTES, "DASH manifest")
                if (response.contentType?.substringBefore(';')?.trim()?.equals("text/html", true) == true) {
                    noteDiagnostic(id, DiagnosticContext("VALIDATE", response.httpStatus, response.contentType, response.finalUrl, treeUri))
                    throw IOException("DASH manifest URL returned an HTML page instead of an MPD")
                }
                noteDiagnostic(id, DiagnosticContext("FORMAT", response.httpStatus, response.contentType, response.finalUrl, treeUri))
                val manifest = try {
                    DashManifestParser.parse(response.text, response.finalUrl)
                } catch (error: UnsupportedOperationException) {
                    throw error
                } catch (error: Exception) {
                    throw IOException("Invalid DASH manifest: ${error.message ?: error.javaClass.simpleName}", error)
                }
                val videoTrack = expandDashBaseIndex(manifest.video, headers, cookies, userAgent)
                val audioTrack = expandDashBaseIndex(manifest.audio, headers, cookies, userAgent)
                val videoFile = File(workDir, "video.track")
                val audioFile = File(workDir, "audio.track")
                downloadDashTrack(app, id, videoTrack, videoFile, headers, cookies, userAgent)
                downloadDashTrack(app, id, audioTrack, audioFile, headers, cookies, userAgent)
                val muxed = File(workDir, "download.mp4")
                muxDashTracks(videoFile, audioFile, muxed)
                if (!muxed.isFile || muxed.length() <= 0L) throw IOException("DASH muxer produced an empty MP4")
                saveDashOutput(app, id, muxed, initialName, treeUri)
                workDir.deleteRecursively()
                return
            } catch (error: Exception) {
                workDir.deleteRecursively()
                if (attempt >= MAX_DOWNLOAD_ATTEMPTS || !isRetryableDownloadError(error)) throw error
                val waitMs = retryDelay(error, attempt)
                updateItem(id) { it.copy(error = "DASH transfer interrupted; restarting safely (${attempt + 1}/$MAX_DOWNLOAD_ATTEMPTS)…") }
                syncService(app)
                sleepForRetry(waitMs)
            }
        }
    }

    private fun expandDashBaseIndex(
        track: DashTrack,
        headers: Map<String, String>,
        cookies: String?,
        userAgent: String?,
    ): DashTrack {
        val base = track.baseIndex ?: return track
        val bytes = fetchDashRange(base.url, base.indexRange, headers, cookies, userAgent, MAX_DASH_SIDX_BYTES)
        val indexed = parseSidx(base.url, base.indexRange, bytes)
        if (indexed.isEmpty() || indexed.size > MAX_DASH_SEGMENTS) throw IOException("DASH sidx index contains no supported media references")
        return track.copy(segments = indexed)
    }

    private fun fetchDashRange(
        url: String,
        range: DashByteRange,
        headers: Map<String, String>,
        cookies: String?,
        userAgent: String?,
        maxBytes: Int,
    ): ByteArray {
        if (range.length > maxBytes) throw IOException("DASH index range exceeds the safe size limit")
        val conn = openDownloadConnection(url, headers + ("Range" to "bytes=${range.start}-${range.endInclusive}"), cookies, userAgent)
        try {
            if (conn.responseCode != HttpURLConnection.HTTP_PARTIAL) {
                throw IOException("DASH index request expected HTTP 206 for bytes ${range.start}-${range.endInclusive}; received ${conn.responseCode}")
            }
            val output = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if (output.size() + read > maxBytes) throw IOException("DASH index response exceeds the safe size limit")
                    output.write(buffer, 0, read)
                }
            }
            if (output.size().toLong() != range.length) throw IOException("DASH index response length did not match the requested byte range")
            return output.toByteArray()
        } finally {
            conn.disconnect()
        }
    }

    private fun parseSidx(url: String, requestedRange: DashByteRange, bytes: ByteArray): List<DashSegmentRef> {
        val type = byteArrayOf('s'.code.toByte(), 'i'.code.toByte(), 'd'.code.toByte(), 'x'.code.toByte())
        val typeOffset = (0..bytes.size - type.size).firstOrNull { offset ->
            type.indices.all { bytes[offset + it] == type[it] }
        } ?: throw IOException("DASH SegmentBase index does not contain an sidx box")
        val boxStart = typeOffset - 4
        if (boxStart < 0 || typeOffset + 4 > bytes.size) throw IOException("DASH sidx box header is truncated")
        val box = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.BIG_ENDIAN)
        var boxSize = box.getInt(boxStart).toLong() and 0xffffffffL
        val boxHeaderSize: Int
        if (boxSize == 1L) {
            if (boxStart + 16 > bytes.size) throw IOException("DASH extended sidx header is truncated")
            boxSize = box.getLong(boxStart + 8)
            boxHeaderSize = 16
        } else boxHeaderSize = 8
        if (boxSize < boxHeaderSize + 24 || boxSize > bytes.size - boxStart) throw IOException("DASH sidx box has an invalid size")
        var cursor = boxStart + boxHeaderSize
        val version = bytes[cursor].toInt() and 0xff
        cursor += 4 // version and flags
        cursor += 4 // reference_ID
        val timescale = box.getInt(cursor).toLong() and 0xffffffffL
        if (timescale == 0L) throw IOException("DASH sidx timescale is invalid")
        cursor += 4
        val firstOffset = when (version) {
            0 -> { val value = box.getInt(cursor).toLong() and 0xffffffffL; cursor += 4; value }
            1 -> { val value = box.getLong(cursor); cursor += 8; value }
            else -> throw IOException("DASH sidx version $version is unsupported")
        }
        cursor += 2 // reserved
        val referenceCount = box.getShort(cursor).toInt() and 0xffff
        cursor += 2
        if (referenceCount <= 0 || referenceCount > MAX_DASH_SEGMENTS || cursor + referenceCount * 12L > boxStart + boxSize) {
            throw IOException("DASH sidx reference table is invalid or too large")
        }
        var mediaOffset = requestedRange.start + boxStart + boxSize + firstOffset
        val segments = ArrayList<DashSegmentRef>(referenceCount)
        repeat(referenceCount) {
            val ref = box.getInt(cursor)
            val referenceType = (ref ushr 31) != 0
            val size = (ref and 0x7fffffff).toLong()
            if (referenceType) throw UnsupportedOperationException("Hierarchical DASH sidx references are not supported")
            if (size <= 0L || mediaOffset > Long.MAX_VALUE - size) throw IOException("DASH sidx contains an invalid media range")
            segments += DashSegmentRef(url, DashByteRange(mediaOffset, mediaOffset + size - 1L))
            mediaOffset += size
            cursor += 12
        }
        return segments
    }

    private fun downloadDashTrack(
        app: Context,
        id: String,
        track: DashTrack,
        target: File,
        headers: Map<String, String>,
        cookies: String?,
        userAgent: String?,
    ) {
        val parts = listOfNotNull(track.initialization) + track.segments
        if (parts.isEmpty()) throw IOException("DASH ${track.mimeType} track has no initialization or media segments")
        var totalBytes = 0L
        var lastProgressUpdateMs = 0L
        target.outputStream().buffered().use { output ->
            for (part in parts) {
                val requestHeaders = part.range?.let { headers + ("Range" to "bytes=${it.start}-${it.endInclusive}") } ?: headers
                val conn = openDownloadConnection(part.url, requestHeaders, cookies, userAgent)
                try {
                    noteDiagnostic(id, DiagnosticContext("TRANSFER", conn.responseCode, conn.contentType, conn.url.toString(), diagnosticContexts[id]?.targetUri))
                    if (part.range != null) {
                        val correctPartial = conn.responseCode == HttpURLConnection.HTTP_PARTIAL
                        val wholeAtZero = part.range.start == 0L && conn.responseCode == HttpURLConnection.HTTP_OK && conn.contentLengthLong == part.range.length
                        if (!correctPartial && !wholeAtZero) throw IOException("DASH segment server ignored or misapplied a byte-range request")
                        if (correctPartial) {
                            val contentRange = conn.getHeaderField("Content-Range")?.substringAfter("bytes ", "")?.substringBefore('/')?.split('-', limit = 2)
                            if (contentRange?.getOrNull(0)?.toLongOrNull() != part.range.start || contentRange.getOrNull(1)?.toLongOrNull() != part.range.endInclusive) {
                                throw IOException("DASH segment Content-Range did not match the requested range")
                            }
                        }
                    }
                    if (conn.contentType?.substringBefore(';')?.trim()?.equals("text/html", true) == true) {
                        throw IOException("DASH server returned HTML instead of media data")
                    }
                    val bytesBeforePart = totalBytes
                    val expectedPartBytes = part.range?.length ?: conn.contentLengthLong
                    conn.inputStream.use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            totalBytes += read
                            if (totalBytes > MAX_DASH_TRACK_BYTES) throw IOException("DASH track exceeded the 2 GiB safety limit")
                            output.write(buffer, 0, read)
                            val now = System.currentTimeMillis()
                            if (now - lastProgressUpdateMs >= 250L) {
                                lastProgressUpdateMs = now
                                updateItem(id) { it.copy(bytesDownloaded = it.bytesDownloaded + read, totalBytes = -1L) }
                            }
                        }
                    }
                    if (expectedPartBytes > 0L && totalBytes - bytesBeforePart != expectedPartBytes) {
                        throw IOException("DASH segment was truncated (${totalBytes - bytesBeforePart} of $expectedPartBytes bytes received)")
                    }
                } finally {
                    conn.disconnect()
                }
                syncService(app)
            }
            output.flush()
        }
        if (target.length() == 0L) throw IOException("DASH ${track.mimeType} track returned no media bytes")
    }

    private fun muxDashTracks(videoFile: File, audioFile: File, outputFile: File) {
        val video = MediaExtractor()
        val audio = MediaExtractor()
        var muxer: MediaMuxer? = null
        var started = false
        try {
            video.setDataSource(videoFile.absolutePath)
            audio.setDataSource(audioFile.absolutePath)
            val videoIndex = (0 until video.trackCount).firstOrNull { video.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                ?: throw UnsupportedOperationException("DASH video segments could not be parsed as a supported media track")
            val audioIndex = (0 until audio.trackCount).firstOrNull { audio.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw UnsupportedOperationException("DASH audio segments could not be parsed as a supported media track")
            video.selectTrack(videoIndex)
            audio.selectTrack(audioIndex)
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outputVideoIndex = muxer.addTrack(video.getTrackFormat(videoIndex))
            val outputAudioIndex = muxer.addTrack(audio.getTrackFormat(audioIndex))
            muxer.start()
            started = true
            val videoInfo = android.media.MediaCodec.BufferInfo()
            val audioInfo = android.media.MediaCodec.BufferInfo()
            var videoDone = false
            var audioDone = false
            while (!videoDone || !audioDone) {
                val videoTime = if (videoDone) Long.MAX_VALUE else video.sampleTime
                val audioTime = if (audioDone) Long.MAX_VALUE else audio.sampleTime
                if (videoTime == -1L) videoDone = true
                if (audioTime == -1L) audioDone = true
                if (videoDone && audioDone) break
                val useVideo = !videoDone && (audioDone || videoTime <= audioTime)
                val extractor = if (useVideo) video else audio
                val info = if (useVideo) videoInfo else audioInfo
                val outTrack = if (useVideo) outputVideoIndex else outputAudioIndex
                val sampleSize = if (Build.VERSION.SDK_INT >= 28) extractor.sampleSize else {
                    runCatching { extractor.getTrackFormat(if (useVideo) videoIndex else audioIndex).getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).toLong() }
                        .getOrDefault(2L * 1024L * 1024L)
                }
                if (sampleSize < 0L) {
                    if (useVideo) videoDone = true else audioDone = true
                    continue
                }
                if (sampleSize > Int.MAX_VALUE) throw IOException("DASH sample is too large to mux safely")
                val buffer = java.nio.ByteBuffer.allocateDirect(sampleSize.toInt().coerceAtLeast(1))
                val read = extractor.readSampleData(buffer, 0)
                if (read < 0) {
                    if (useVideo) videoDone = true else audioDone = true
                    continue
                }
                info.set(0, read, extractor.sampleTime.coerceAtLeast(0L), extractor.sampleFlags)
                buffer.position(0)
                buffer.limit(read)
                muxer.writeSampleData(outTrack, buffer, info)
                extractor.advance()
            }
            muxer.stop()
            started = false
        } catch (error: IllegalArgumentException) {
            throw UnsupportedOperationException("DASH audio/video codecs or container are not compatible with Android MP4 muxing: ${error.message}", error)
        } catch (error: RuntimeException) {
            throw UnsupportedOperationException("Android could not mux this DASH codec/container combination: ${error.message ?: error.javaClass.simpleName}", error)
        } finally {
            if (started) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { video.release() }
            runCatching { audio.release() }
        }
    }

    private fun saveDashOutput(app: Context, id: String, source: File, initialName: String, treeUri: String) {
        val name = sanitizeFileName(initialName.substringBeforeLast('.', initialName) + ".mp4")
        var staging: Uri? = null
        try {
            noteDiagnostic(id, DiagnosticContext("SAVE", finalUrl = null, contentType = "video/mp4", targetUri = treeUri))
            staging = createTemporaryDocument(app, treeUri, id, name, "video/mp4")
            noteDiagnostic(id, DiagnosticContext("SAVE", contentType = "video/mp4", targetUri = staging.toString()))
            updateItem(id) { it.copy(fileName = name, totalBytes = source.length(), temporaryUri = staging.toString()) }
            val out = app.contentResolver.openOutputStream(staging, "w")
                ?: throw IOException("The selected folder could not open the DASH output for writing")
            var copied = 0L
            var lastProgressUpdateMs = 0L
            source.inputStream().buffered().use { input -> out.use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    copied += count
                    val now = System.currentTimeMillis()
                    if (now - lastProgressUpdateMs >= 250L) {
                        lastProgressUpdateMs = now
                        updateItem(id) { it.copy(bytesDownloaded = copied, totalBytes = source.length()) }
                    }
                }
                output.flush()
            } }
            if (copied != source.length()) throw IOException("DASH MP4 save was incomplete ($copied/${source.length()} bytes)")
            val saved = finalizeTemporaryDocument(app, treeUri, staging, name, "video/mp4")
            staging = null
            updateItem(id) { it.copy(fileName = saved.second, status = DownloadStatus.DONE, bytesDownloaded = copied, totalBytes = copied, savedUri = saved.first.toString(), temporaryUri = null, error = null, diagnostics = null) }
            syncService(app)
        } catch (error: Exception) {
            staging?.let { runCatching { DocumentsContract.deleteDocument(app.contentResolver, it) } }
            throw error
        }
    }

    private fun noteDiagnostic(id: String, context: DiagnosticContext) {
        diagnosticContexts[id] = context
    }

    private fun redactUrl(value: String): String = runCatching {
        Uri.parse(value).buildUpon().clearQuery().fragment(null).build().toString()
    }.getOrDefault(value.substringBefore('?').substringBefore('#'))

    private fun isHlsUrl(url: String, mimeType: String?): Boolean {
        val path = runCatching { Uri.parse(url).path.orEmpty() }.getOrDefault("")
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return path.endsWith(".m3u8", ignoreCase = true) || mime.contains("mpegurl") || mime == "application/x-mpegurl"
    }

    private fun verifyDestinationPermission(app: Context, treeUriRaw: String) {
        val tree = Uri.parse(treeUriRaw)
        if (tree.authority == "${app.packageName}.documents") return
        val granted = app.contentResolver.persistedUriPermissions.any { permission ->
            permission.uri == tree && permission.isWritePermission
        }
        if (!granted) throw IOException("The selected folder's saved write permission is missing or expired. Download cannot save to that folder.")
    }

    private fun isDashUrl(url: String, mimeType: String?): Boolean {
        val path = runCatching { Uri.parse(url).path.orEmpty() }.getOrDefault("")
        val mime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        return path.endsWith(".mpd", ignoreCase = true) || mime == "application/dash+xml"
    }

    private fun isRetryableDownloadError(error: Throwable): Boolean = when (error) {
        is DownloadHttpException -> error.statusCode in setOf(408, 425, 429) || error.statusCode in 500..599
        is SocketTimeoutException, is SocketException -> true
        is IOException -> error.message.orEmpty().let { message ->
            !message.startsWith("HTTP 4") &&
                !message.contains("unsupported", ignoreCase = true) &&
                !message.contains("separate audio track", ignoreCase = true) &&
                !message.contains("instead of", ignoreCase = true) &&
                !message.contains("PDF", ignoreCase = true) &&
                !message.contains("signature", ignoreCase = true) &&
                !message.contains("permission", ignoreCase = true) &&
                !message.contains("could not", ignoreCase = true)
        }
        else -> false
    }

    private fun retryDelay(error: Throwable, attempt: Int): Long {
        val retryAfter = (error as? DownloadHttpException)?.retryAfterMillis
        return retryAfter ?: (700L shl (attempt - 1).coerceIn(0, 5)).coerceAtMost(MAX_HLS_RETRY_DELAY_MS)
    }

    private fun sleepForRetry(millis: Long) {
        try {
            Thread.sleep(millis.coerceIn(250L, MAX_HLS_RETRY_DELAY_MS))
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Download cancelled while waiting to retry", interrupted)
        }
    }

    private fun parseRetryAfterMillis(value: String?): Long? {
        val raw = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        raw.toLongOrNull()?.let { seconds -> return (seconds.coerceAtLeast(0L) * 1_000L).coerceAtMost(MAX_HLS_RETRY_DELAY_MS) }
        return runCatching {
            val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply { timeZone = TimeZone.getTimeZone("GMT") }
            val retryAt = format.parse(raw)?.time ?: return null
            (retryAt - System.currentTimeMillis()).coerceAtLeast(0L).coerceAtMost(MAX_HLS_RETRY_DELAY_MS)
        }.getOrNull()
    }

    private fun performHlsWithRetries(
        app: Context,
        id: String,
        url: String,
        initialName: String,
        headers: Map<String, String>,
        cookies: String?,
        userAgent: String?,
        treeUri: String,
    ) {
        var attempt = 0
        while (true) {
            attempt++
            updateItem(id) {
                it.copy(status = DownloadStatus.DOWNLOADING, bytesDownloaded = 0L, totalBytes = -1L, temporaryUri = null, error = null)
            }
            syncService(app)
            try {
                performHlsAttempt(app, id, url, initialName, headers, cookies, userAgent, treeUri)
                return
            } catch (error: Exception) {
                if (attempt >= MAX_DOWNLOAD_ATTEMPTS || !isRetryableDownloadError(error)) throw error
                val waitMs = retryDelay(error, attempt)
                updateItem(id) { it.copy(error = "Stream interrupted; restarting safely (${attempt + 1}/$MAX_DOWNLOAD_ATTEMPTS)…") }
                syncService(app)
                sleepForRetry(waitMs)
            }
        }
    }

    private fun performHlsAttempt(
        app: Context,
        id: String,
        sourceUrl: String,
        initialName: String,
        headers: Map<String, String>,
        cookies: String?,
        userAgent: String?,
        treeUri: String,
    ) {
        val effectiveHeaders = headers + mapOf("Accept" to "application/vnd.apple.mpegurl, application/x-mpegURL, */*;q=0.8")
        noteDiagnostic(id, DiagnosticContext("CONNECT", finalUrl = sourceUrl, targetUri = treeUri))
        val rootPlaylist = fetchBoundedText(id, sourceUrl, effectiveHeaders, cookies, userAgent, MAX_HLS_MANIFEST_BYTES, "HLS manifest")
        var manifestText = rootPlaylist.text
        var manifestUrl = rootPlaylist.finalUrl
        val master = HlsPlaylistParser.parseMaster(manifestText, manifestUrl)
        if (master != null) {
            if (master.variants.size > MAX_HLS_VARIANTS) throw IOException("HLS master has too many quality variants")
            val muxedVariants = master.variants.filterNot { HlsPlaylistParser.hasSeparateAudio(it, master) }
            val chosen = HlsPlaylistParser.chooseVariant(master.copy(variants = muxedVariants))
                ?: HlsPlaylistParser.chooseVariant(master)
                ?: throw IOException("No supported HLS quality variant was found")
            if (HlsPlaylistParser.hasSeparateAudio(chosen, master)) {
                throw IOException("This HLS video uses a separate audio track; a safe combined download is not available for this stream")
            }
            noteDiagnostic(id, DiagnosticContext("CONNECT", finalUrl = chosen.url, targetUri = treeUri))
            val variant = fetchBoundedText(id, chosen.url, headers, cookies, userAgent, MAX_HLS_MANIFEST_BYTES, "HLS variant playlist")
            manifestText = variant.text
            manifestUrl = variant.finalUrl
        }
        val playlist = try {
            HlsPlaylistParser.parseMedia(manifestText, manifestUrl)
        } catch (unsupported: UnsupportedOperationException) {
            throw IOException(unsupported.message ?: "This HLS encryption mode is not supported", unsupported)
        } ?: throw IOException("The HLS playlist is empty or unsupported")
        if (playlist.segments.size > MAX_HLS_SEGMENTS) throw IOException("HLS playlist contains too many segments")

        val baseName = initialName.substringBeforeLast('.', initialName).ifBlank { "video" }
        val outputName = sanitizeFileName(
            baseName + (if (playlist.isLiveSnapshot) "-live-snapshot" else "") + ".${playlist.outputExtension}",
        )
        val outputMime = if (playlist.outputExtension == "mp4") "video/mp4" else "video/mp2t"
        val staging = createTemporaryDocument(app, treeUri, id, outputName, outputMime)
        var byteCount = 0L
        var lastProgressUpdateMs = 0L
        val keys = HashMap<String, ByteArray>()
        try {
            updateItem(id) { it.copy(fileName = outputName, totalBytes = -1L, temporaryUri = staging.toString()) }
            val output = app.contentResolver.openOutputStream(staging, "w")
                ?: throw IOException("The selected folder refused $outputName")
            val parts = listOfNotNull(playlist.initSegment) + playlist.segments
            output.use { out ->
                for (part in parts) {
                    val partHeaders = if (part.byteRange != null) {
                        effectiveHeaders + ("Range" to "bytes=${part.byteRange.offset}-${part.byteRange.offset + part.byteRange.length - 1}")
                    } else headers
                    val conn = openDownloadConnection(part.url, partHeaders, cookies, userAgent)
                    try {
                        val expectedRange = part.byteRange
                        if (expectedRange != null) {
                            val contentRange = conn.getHeaderField("Content-Range")
                                ?.substringAfter("bytes ", "")
                                ?.substringBefore('/')
                                ?.split('-', limit = 2)
                            val matchingPartial = conn.responseCode == HttpURLConnection.HTTP_PARTIAL &&
                                contentRange?.getOrNull(0)?.toLongOrNull() == expectedRange.offset &&
                                contentRange?.getOrNull(1)?.toLongOrNull() == expectedRange.offset + expectedRange.length - 1
                            val completeFromStart = expectedRange.offset == 0L && conn.contentLengthLong == expectedRange.length
                            if (!matchingPartial && !completeFromStart) {
                                throw IOException("Server ignored or misapplied the requested HLS byte range")
                            }
                        }
                        if (conn.contentType?.substringBefore(';')?.trim()?.equals("text/html", true) == true) {
                            throw IOException("The HLS server returned an HTML page instead of a media segment")
                        }
                        val input = conn.inputStream
                        val segmentInput = part.encryptionKey?.let { keyInfo ->
                            val key = keys.getOrPut(keyInfo.url) {
                                fetchHlsKey(keyInfo.url, headers, cookies, userAgent)
                            }
                            CipherInputStream(input, aes128Cipher(key, keyInfo, part.sequenceNumber))
                        } ?: input
                        segmentInput.use { stream ->
                            val buffer = ByteArray(32 * 1024)
                            while (true) {
                                val read = stream.read(buffer)
                                if (read < 0) break
                                out.write(buffer, 0, read)
                                byteCount += read
                                val now = System.currentTimeMillis()
                                if (now - lastProgressUpdateMs >= 250L) {
                                    lastProgressUpdateMs = now
                                    updateItem(id) { it.copy(bytesDownloaded = byteCount, totalBytes = -1L) }
                                    syncService(app)
                                }
                            }
                        }
                    } finally {
                        conn.disconnect()
                    }
                    updateItem(id) { it.copy(bytesDownloaded = byteCount, totalBytes = -1L) }
                    syncService(app)
                }
                out.flush()
            }
            if (byteCount == 0L) throw IOException("The HLS playlist returned no media bytes")
            val saved = finalizeTemporaryDocument(app, treeUri, staging, outputName, outputMime)
            updateItem(id) {
                it.copy(
                    fileName = saved.second,
                    status = DownloadStatus.DONE,
                    bytesDownloaded = byteCount,
                    totalBytes = byteCount,
                    savedUri = saved.first.toString(),
                    temporaryUri = null,
                    error = null,
                )
            }
            syncService(app)
        } catch (error: Exception) {
            runCatching { DocumentsContract.deleteDocument(app.contentResolver, staging) }
            throw error
        }
    }

    private fun fetchBoundedText(
        id: String,
        url: String,
        headers: Map<String, String>,
        cookies: String?,
        userAgent: String?,
        maxBytes: Int,
        description: String,
    ): FetchedText {
        val conn = openDownloadConnection(url, headers, cookies, userAgent)
        val status = conn.responseCode
        val contentType = conn.contentType
        val finalUrl = conn.url.toString()
        val targetUri = diagnosticContexts[id]?.targetUri
        noteDiagnostic(id, DiagnosticContext("TRANSFER", status, contentType, finalUrl, targetUri))
        var receivedBytes = 0L
        try {
            if (contentType?.substringBefore(';')?.trim()?.equals("text/html", true) == true) {
                noteDiagnostic(id, DiagnosticContext("VALIDATE", status, contentType, finalUrl, targetUri))
                throw IOException("$description response was HTML rather than a media manifest")
            }
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buffer = ByteArray(8192)
                var lastUpdate = 0L
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    receivedBytes += count
                    if (out.size() + count > maxBytes) throw IOException("$description exceeded the safe ${maxBytes / (1024 * 1024)} MiB size limit")
                    out.write(buffer, 0, count)
                    val now = System.currentTimeMillis()
                    if (now - lastUpdate >= 250L) {
                        lastUpdate = now
                        updateItem(id) { it.copy(bytesDownloaded = receivedBytes, totalBytes = -1L) }
                    }
                }
            }
            val byteCount = out.size().toLong()
            updateItem(id) { it.copy(bytesDownloaded = byteCount, totalBytes = -1L) }
            return FetchedText(out.toString(Charsets.UTF_8.name()), finalUrl, status, contentType)
        } finally {
            updateItem(id) { it.copy(bytesDownloaded = receivedBytes, totalBytes = -1L) }
            conn.disconnect()
        }
    }

    private fun fetchHlsKey(url: String, headers: Map<String, String>, cookies: String?, userAgent: String?): ByteArray {
        val conn = openDownloadConnection(url, headers, cookies, userAgent)
        try {
            val out = ByteArrayOutputStream()
            conn.inputStream.use { input ->
                val buffer = ByteArray(64)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > MAX_HLS_KEY_BYTES) throw IOException("HLS AES-128 key has an invalid size")
                    out.write(buffer, 0, count)
                }
            }
            return out.toByteArray().takeIf { it.size == 16 }
                ?: throw IOException("HLS AES-128 key must be exactly 16 bytes")
        } finally {
            conn.disconnect()
        }
    }

    private fun aes128Cipher(key: ByteArray, info: HlsEncryptionKey, sequence: Long): Cipher {
        val ivText = info.ivHex ?: HlsPlaylistParser.sequenceIv(sequence)
        val normalized = ivText.removePrefix("0x").removePrefix("0X").padStart(32, '0')
        if (normalized.length != 32 || normalized.any { it.digitToIntOrNull(16) == null }) {
            throw IOException("HLS AES-128 IV is malformed")
        }
        val iv = ByteArray(16) { index -> normalized.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
        return Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        }
    }

    private fun openDownloadConnection(
        url: String,
        headers: Map<String, String>,
        cookies: String?,
        userAgent: String?,
    ): HttpURLConnection {
        val original = URL(url)
        var currentUrl = url
        var redirects = 0
        while (true) {
            val current = URL(currentUrl)
            val sameOrigin = current.protocol.equals(original.protocol, true) &&
                current.host.equals(original.host, true) && current.port == original.port
            val connection = (current.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", userAgent ?: "Mozilla/5.0 (Android) Notepad")
                val webCookies = runCatching { android.webkit.CookieManager.getInstance().getCookie(currentUrl) }.getOrNull()
                val requestCookies = webCookies?.takeIf { it.isNotBlank() } ?: cookies?.takeIf { sameOrigin }
                if (!requestCookies.isNullOrBlank()) setRequestProperty("Cookie", requestCookies)
                headers.forEach { (key, value) ->
                    val sensitive = key.equals("Authorization", true) || key.equals("Origin", true) ||
                        key.equals("Cookie", true) || key.startsWith("X-", true)
                    if (!sensitive || sameOrigin) setRequestProperty(key, value)
                }
            }
            val code = connection.responseCode
            if (code in 300..399) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()
                if (location.isNullOrBlank() || redirects >= 12) throw IOException("Too many redirects (HTTP $code)")
                currentUrl = URL(current, location).toString()
                redirects++
                continue
            }
            if (code !in 200..299) {
                val message = runCatching {
                    connection.errorStream?.bufferedReader()?.use { reader ->
                        val chars = CharArray(256)
                        val count = reader.read(chars)
                        if (count > 0) String(chars, 0, count) else null
                    }
                }.getOrNull()
                val retryAfter = parseRetryAfterMillis(connection.getHeaderField("Retry-After"))
                val failedContentType = connection.contentType
                connection.disconnect()
                throw DownloadHttpException(
                    statusCode = code,
                    retryAfterMillis = retryAfter,
                    finalUrl = currentUrl,
                    contentType = failedContentType,
                    message = "HTTP $code${message?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ""}",
                )
            }
            return connection
        }
    }

    private fun saveDownloadResponse(
        app: Context,
        id: String,
        conn: HttpURLConnection,
        initialName: String,
        mimeType: String?,
        treeUri: String,
    ) {
        var temporaryUri: Uri? = null
        try {
            val contentType = conn.contentType
            noteDiagnostic(id, DiagnosticContext("TRANSFER", conn.responseCode, contentType, conn.url.toString()))
            val disposition = conn.getHeaderField("Content-Disposition")
            val responseName = URLUtil.guessFileName(conn.url.toString(), disposition, contentType ?: mimeType)
            val responseExtension = URLUtil.guessFileName(conn.url.toString(), null, contentType ?: mimeType)
                .substringAfterLast('.', "")
                .takeIf { it.isNotBlank() && it.length <= 12 }
            val initialExtension = initialName.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val initialBase = initialName.substringBeforeLast('.', initialName)
            val name = sanitizeFileName(
                when {
                    !disposition.isNullOrBlank() -> responseName
                    initialExtension.isBlank() && responseExtension != null -> "$initialBase.$responseExtension"
                    else -> initialName
                },
            )
            val total = conn.contentLengthLong
            val extension = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            val isPdf = extension == "pdf" || contentType?.substringBefore(';')?.trim()?.equals("application/pdf", true) == true || mimeType?.substringBefore(';')?.trim()?.equals("application/pdf", true) == true
            if (contentType?.substringBefore(';')?.trim()?.equals("text/html", true) == true && extension !in setOf("html", "htm")) {
                noteDiagnostic(id, DiagnosticContext("VALIDATE", conn.responseCode, contentType, conn.url.toString()))
                throw IOException("The server returned a web page instead of the requested download")
            }
            noteDiagnostic(id, DiagnosticContext("SAVE", conn.responseCode, contentType, conn.url.toString(), treeUri))
            val staging = createTemporaryDocument(app, treeUri, id, name, contentType ?: mimeType)
            temporaryUri = staging
            noteDiagnostic(id, DiagnosticContext("SAVE", conn.responseCode, contentType, conn.url.toString(), staging.toString()))
            updateItem(id) { it.copy(fileName = name, totalBytes = total, temporaryUri = staging.toString()) }

            var downloaded = 0L
            var lastNotify = 0L
            conn.inputStream.use { input ->
                val prefix = ByteArray(5)
                var prefixSize = 0
                while (prefixSize < prefix.size) {
                    val count = input.read(prefix, prefixSize, prefix.size - prefixSize)
                    if (count < 0) break
                    prefixSize += count
                }
                if (isPdf && (prefixSize < 5 || String(prefix, Charsets.US_ASCII) != "%PDF-")) {
                    noteDiagnostic(id, DiagnosticContext("VALIDATE", conn.responseCode, contentType, conn.url.toString(), staging.toString()))
                    throw IOException("The response was not a PDF file (missing %PDF- signature); the server may have returned an HTML or access-error page")
                }
                val output = app.contentResolver.openOutputStream(staging, "w")
                    ?: throw IOException("The selected folder refused $name")
                output.use { out ->
                    if (prefixSize > 0) { out.write(prefix, 0, prefixSize); downloaded += prefixSize }
                    val buffer = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        if (downloaded + read > MAX_DOWNLOAD_BYTES) throw IOException("Download exceeds the 2 GB safety limit")
                        out.write(buffer, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastNotify >= 250L) {
                            lastNotify = now
                            updateItem(id) { it.copy(bytesDownloaded = downloaded, totalBytes = total) }
                            syncService(app)
                        }
                    }
                    out.flush()
                }
            }
            if (downloaded == 0L) throw IOException("The server returned an empty file")
            if (total > 0L && downloaded != total) throw IOException("The download was incomplete ($downloaded of $total bytes received)")

            val saved = finalizeTemporaryDocument(app, treeUri, staging, name, contentType ?: mimeType)
            temporaryUri = null
            updateItem(id) { it.copy(fileName = saved.second, bytesDownloaded = downloaded, totalBytes = downloaded, savedUri = saved.first.toString(), temporaryUri = null) }
            if (isPdf) {
                noteDiagnostic(id, DiagnosticContext("OPEN", conn.responseCode, contentType, conn.url.toString(), saved.first.toString()))
                val savedInput = app.contentResolver.openInputStream(saved.first)
                    ?: throw IOException("Saved PDF exists but ContentResolver.openInputStream returned null")
                val signature = savedInput.use { input -> ByteArray(5).also { buffer ->
                    var count = 0
                    while (count < buffer.size) {
                        val read = input.read(buffer, count, buffer.size - count)
                        if (read < 0) break
                        count += read
                    }
                    if (count != buffer.size) throw IOException("Saved PDF could not be read back completely")
                } }
                if (String(signature, Charsets.US_ASCII) != "%PDF-") throw IOException("Saved file failed PDF signature validation")
            }
            updateItem(id) {
                it.copy(
                    fileName = saved.second,
                    status = DownloadStatus.DONE,
                    bytesDownloaded = downloaded,
                    totalBytes = downloaded,
                    file = null,
                    savedUri = saved.first.toString(),
                    temporaryUri = null,
                    error = null,
                    diagnostics = null,
                )
            }
        } catch (error: Exception) {
            temporaryUri?.let { runCatching { DocumentsContract.deleteDocument(app.contentResolver, it) } }
            throw error
        }
    }

    private fun createTemporaryDocument(
        app: Context,
        treeUriRaw: String,
        id: String,
        suggestedName: String,
        mimeType: String?,
    ): Uri {
        val tree = Uri.parse(treeUriRaw)
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
        val temporaryName = "xnotes-download-$id.part"
        val mime = mimeType?.substringBefore(';')?.takeIf { '/' in it } ?: "application/octet-stream"
        return DocumentsContract.createDocument(app.contentResolver, parent, mime, temporaryName)
            ?: throw IOException("The selected folder could not create $suggestedName")
    }

    /** Rename the in-folder staging document, falling back to an in-folder stream copy for providers
     * that do not implement rename. Download bytes never land in app-private storage. */
    private fun finalizeTemporaryDocument(
        app: Context,
        treeUriRaw: String,
        temporary: Uri,
        requestedName: String,
        mimeType: String?,
    ): Pair<Uri, String> {
        val lock = treeLocks.computeIfAbsent(treeUriRaw) { Any() }
        return synchronized(lock) {
            val tree = Uri.parse(treeUriRaw)
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
            val names = existingNames(app, tree, rootId)
            val finalName = uniqueName(requestedName, names)
            val renamed = runCatching {
                DocumentsContract.renameDocument(app.contentResolver, temporary, finalName)
            }.getOrNull()
            if (renamed != null) return@synchronized renamed to finalName

            val mime = mimeType?.substringBefore(';')?.takeIf { '/' in it } ?: "application/octet-stream"
            val destination = DocumentsContract.createDocument(app.contentResolver, parent, mime, finalName)
                ?: throw IOException("The selected folder could not finalize $finalName")
            try {
                val input = app.contentResolver.openInputStream(temporary)
                    ?: throw IOException("Could not read staged download")
                val output = app.contentResolver.openOutputStream(destination, "w")
                    ?: throw IOException("Could not write $finalName")
                input.use { src -> output.use { dst -> src.copyTo(dst); dst.flush() } }
                DocumentsContract.deleteDocument(app.contentResolver, temporary)
                return@synchronized destination to finalName
            } catch (error: Exception) {
                runCatching { DocumentsContract.deleteDocument(app.contentResolver, destination) }
                throw error
            }
        }
    }

    private fun existingNames(app: Context, tree: Uri, rootId: String): Set<String> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, rootId)
        return app.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { cursor ->
            val index = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            buildSet { while (index >= 0 && cursor.moveToNext()) add(cursor.getString(index).orEmpty().lowercase()) }
        }.orEmpty()
    }

    private fun uniqueName(name: String, existingLowercase: Set<String>): String {
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        if (name.lowercase() !in existingLowercase) return name
        var index = 2
        var candidate: String
        do {
            candidate = "${stem}_$index$ext"
            index++
        } while (candidate.lowercase() in existingLowercase)
        return candidate
    }

    fun renameFile(id: String, newNameRaw: String): Boolean {
        val current = _items.value.firstOrNull { it.id == id } ?: return false
        val file = current.file?.takeIf { it.exists() }
        if (file == null && current.savedUri.isNullOrBlank()) return false
        val clean = sanitizeFileName(newNameRaw.trim())
        if (clean.isEmpty()) return false
        val extension = file?.extension?.takeIf { it.isNotEmpty() }
            ?: current.fileName.substringAfterLast('.', "").takeIf { it.isNotEmpty() }
        val finalName = if (!clean.contains('.') && extension != null) "$clean.$extension" else clean
        val target = file?.let { File(it.parentFile, finalName) }
        if (target?.absolutePath == file?.absolutePath && finalName == current.fileName) return true
        if (target?.exists() == true) return false

        val app = appContext
        val renamedUri = current.savedUri?.let { saved ->
            val context = app ?: return false
            runCatching {
                DocumentsContract.renameDocument(context.contentResolver, Uri.parse(saved), finalName)?.toString()
            }.getOrNull() ?: return false
        }
        if (file != null && target != null && !file.renameTo(target)) {
            if (renamedUri != null && app != null) {
                runCatching { DocumentsContract.renameDocument(app.contentResolver, Uri.parse(renamedUri), current.fileName) }
            }
            return false
        }
        updateItem(id) { it.copy(fileName = finalName, file = target ?: it.file, savedUri = renamedUri ?: it.savedUri) }
        return true
    }

    fun markImported(id: String) {
        updateItem(id) { item ->
            val hasCompletedFile = item.file?.isFile == true || !item.savedUri.isNullOrBlank()
            item.copy(
                imported = true,
                status = if (hasCompletedFile) DownloadStatus.DONE else item.status,
                error = if (hasCompletedFile) null else item.error,
            )
        }
    }

    fun deleteItem(context: Context, id: String) {
        jobs.remove(id)?.cancel()
        blobSessions.remove(id)?.let { session ->
            runCatching { synchronized(session) { session.output.close() } }
            runCatching { DocumentsContract.deleteDocument(session.app.contentResolver, session.temporaryUri) }
        }
        val item = _items.value.firstOrNull { it.id == id }
        item?.file?.delete()
        item?.savedUri?.let { uri ->
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(uri)) }
        }
        item?.temporaryUri?.let { uri ->
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(uri)) }
        }
        _items.update { list -> list.filterNot { it.id == id } }
        persistItems()
        syncService(context.applicationContext)
    }

    fun clearCompleted(context: Context) {
        val keep = _items.value.filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
        (_items.value - keep.toSet()).forEach { item ->
            item.file?.delete()
            item.savedUri?.let { uri ->
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, Uri.parse(uri)) }
            }
        }
        _items.value = keep
        persistItems()
        syncService(context.applicationContext)
    }

    private fun updateItem(id: String, transform: (DownloadItem) -> DownloadItem) {
        _items.update { list -> list.map { if (it.id == id) transform(it) else it } }
        persistItems()
    }

    private fun syncService(app: Context) {
        val list = _items.value
        val active = list.filter { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.DOWNLOADING }
        if (active.isEmpty()) {
            DownloadService.stop(app)
        } else {
            val knownTotal = active.filter { it.totalBytes > 0L }
            val pct = if (knownTotal.isNotEmpty()) {
                val sumDone = knownTotal.sumOf { it.bytesDownloaded }
                val sumTotal = knownTotal.sumOf { it.totalBytes }.coerceAtLeast(1L)
                ((sumDone * 100L) / sumTotal).toInt().coerceIn(0, 100)
            } else {
                -1
            }
            val title = active.firstOrNull { it.status == DownloadStatus.DOWNLOADING }?.fileName ?: "Downloading files…"
            DownloadService.update(app, active.size, pct, title)
        }
    }

    private fun sanitizeFileName(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().trim('.')
        return cleaned.ifEmpty { "download_${System.currentTimeMillis()}.pdf" }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var candidate = File(dir, name)
        if (!candidate.exists()) return candidate
        val dot = name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 2
        while (candidate.exists()) {
            candidate = File(dir, "${stem}_$n$ext")
            n++
        }
        return candidate
    }
}
