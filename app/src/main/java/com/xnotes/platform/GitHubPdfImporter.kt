package com.xnotes.platform

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.coroutineContext

/** Listing of PDFs discovered in a GitHub repository. */
data class RepoPdfListing(
    val owner: String,
    val repo: String,
    val branch: String,
    val paths: List<String>,
)

/** Result of pulling PDFs from a GitHub repository. */
data class RepoPdfResult(
    val files: List<File>,
    val skipped: List<String>,
)

/** Downloads all PDF files from a GitHub repository (public or private with a PAN/PAT). */
object GitHubPdfImporter {

    private const val API_BASE = "https://api.github.com"
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 60_000

    data class RepoSpec(val owner: String, val repo: String, val branch: String? = null)

    /**
     * Parses inputs like:
     * - "owner/repo"
     * - "owner/repo@branch"
     * - "https://github.com/owner/repo"
     * - "https://github.com/owner/repo/tree/branch"
     * - "https://github.com/owner/repo.git"
     */
    fun parseRepo(raw: String): RepoSpec? {
        var s = raw.trim()
        if (s.isEmpty()) return null
        s = s.removePrefix("https://").removePrefix("http://")
        s = s.removePrefix("www.")
        if (s.startsWith("github.com/")) s = s.removePrefix("github.com/")
        s = s.trim('/')
        if (s.isEmpty()) return null

        var branch: String? = null
        val atIdx = s.indexOf('@')
        if (atIdx > 0) {
            branch = s.substring(atIdx + 1).trim().takeIf { it.isNotEmpty() }
            s = s.substring(0, atIdx)
        }

        val parts = s.split('/').filter { it.isNotEmpty() }
        if (parts.size < 2) return null
        val owner = parts[0]
        val repo = parts[1].removeSuffix(".git")
        if (owner.isEmpty() || repo.isEmpty()) return null
        if (branch == null && parts.size >= 4 && parts[2] == "tree") {
            branch = parts.drop(3).joinToString("/")
        }
        return RepoSpec(owner, repo, branch)
    }

    /** Lists all PDF paths in the repository so the user can select specific files to download. */
    suspend fun listPdfs(
        repoInput: String,
        token: String,
    ): RepoPdfListing = withContext(Dispatchers.IO) {
        val spec = parseRepo(repoInput)
            ?: throw IOException("Invalid repository. Use owner/repo or a GitHub URL.")
        val cleanToken = token.trim()
        coroutineContext.ensureActive()
        val branch = spec.branch ?: fetchDefaultBranch(spec.owner, spec.repo, cleanToken)
        coroutineContext.ensureActive()
        val paths = fetchPdfPaths(spec.owner, spec.repo, branch, cleanToken)
        if (paths.isEmpty()) {
            throw IOException("No PDF files found in ${spec.owner}/${spec.repo} ($branch).")
        }
        RepoPdfListing(spec.owner, spec.repo, branch, paths)
    }

    /** Enqueues the selected PDFs into [BackgroundDownloadManager] for parallel background download. */
    fun enqueueSelected(
        context: Context,
        listing: RepoPdfListing,
        selectedPaths: List<String>,
        token: String,
        destinationTreeUri: String?,
    ): Int {
        val cleanToken = token.trim()
        val headers = buildMap {
            put("Accept", "application/vnd.github.raw+json")
            put("X-GitHub-Api-Version", "2022-11-28")
            if (cleanToken.isNotEmpty()) put("Authorization", "Bearer $cleanToken")
        }
        val encodedBranch = URLEncoder.encode(listing.branch, "UTF-8")
        var count = 0
        for (path in selectedPaths) {
            val encodedPath = path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
            val url = "$API_BASE/repos/${listing.owner}/${listing.repo}/contents/$encodedPath?ref=$encodedBranch"
            val name = path.substringAfterLast('/')
            BackgroundDownloadManager.enqueueUrl(
                context = context,
                url = url,
                suggestedFileName = name,
                headers = headers,
                userAgent = "Notepad-Android",
                mimeType = "application/pdf",
                destinationTreeUri = destinationTreeUri,
            )
            count++
        }
        return count
    }

    suspend fun pullPdfs(
        context: Context,
        repoInput: String,
        token: String,
        onProgress: (completed: Int, total: Int, status: String) -> Unit,
    ): RepoPdfResult = withContext(Dispatchers.IO) {
        val spec = parseRepo(repoInput)
            ?: throw IOException("Invalid repository. Use owner/repo or a GitHub URL.")
        val cleanToken = token.trim()

        onProgress(0, 0, "Connecting to ${spec.owner}/${spec.repo}…")
        coroutineContext.ensureActive()

        val branch = spec.branch ?: fetchDefaultBranch(spec.owner, spec.repo, cleanToken)
        onProgress(0, 0, "Scanning branch '$branch' for PDFs…")
        coroutineContext.ensureActive()

        val pdfPaths = fetchPdfPaths(spec.owner, spec.repo, branch, cleanToken)
        if (pdfPaths.isEmpty()) {
            throw IOException("No PDF files found in ${spec.owner}/${spec.repo} ($branch).")
        }

        val outDir = File(context.cacheDir, "repo_import").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }

        val downloaded = mutableListOf<File>()
        val skipped = mutableListOf<String>()
        val usedNames = mutableSetOf<String>()

        pdfPaths.forEachIndexed { index, path ->
            coroutineContext.ensureActive()
            val fileName = uniqueFileName(path, usedNames)
            onProgress(index, pdfPaths.size, "Downloading ${index + 1}/${pdfPaths.size}: $fileName")
            val target = File(outDir, fileName)
            try {
                downloadRawFile(spec.owner, spec.repo, branch, path, cleanToken, target)
                downloaded.add(target)
            } catch (e: Exception) {
                target.delete()
                skipped.add("$path (${e.message ?: "download failed"})")
            }
        }

        onProgress(pdfPaths.size, pdfPaths.size, "Downloaded ${downloaded.size} of ${pdfPaths.size} PDF(s).")
        if (downloaded.isEmpty()) {
            throw IOException("Failed to download any PDFs from ${spec.owner}/${spec.repo}.")
        }
        RepoPdfResult(downloaded, skipped)
    }

    private fun fetchDefaultBranch(owner: String, repo: String, token: String): String {
        val body = httpGetString("$API_BASE/repos/$owner/$repo", token)
        val json = JSONObject(body)
        return json.optString("default_branch", "main").ifEmpty { "main" }
    }

    private fun fetchPdfPaths(owner: String, repo: String, branch: String, token: String): List<String> {
        val encodedBranch = URLEncoder.encode(branch, "UTF-8")
        val body = httpGetString("$API_BASE/repos/$owner/$repo/git/trees/$encodedBranch?recursive=1", token)
        val json = JSONObject(body)
        val tree = json.optJSONArray("tree") ?: return emptyList()
        val result = mutableListOf<String>()
        for (i in 0 until tree.length()) {
            val item = tree.optJSONObject(i) ?: continue
            if (item.optString("type") == "blob") {
                val path = item.optString("path")
                if (path.endsWith(".pdf", ignoreCase = true)) {
                    result.add(path)
                }
            }
        }
        return result
    }

    private fun downloadRawFile(
        owner: String,
        repo: String,
        branch: String,
        path: String,
        token: String,
        target: File,
    ) {
        val encodedPath = path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        val encodedBranch = URLEncoder.encode(branch, "UTF-8")
        val url = "$API_BASE/repos/$owner/$repo/contents/$encodedPath?ref=$encodedBranch"
        val conn = openConnection(url, token, accept = "application/vnd.github.raw+json")
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code")
            }
            conn.inputStream.use { input ->
                target.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun httpGetString(url: String, token: String): String {
        val conn = openConnection(url, token, accept = "application/vnd.github+json")
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val apiMsg = runCatching { JSONObject(text).optString("message") }.getOrNull().orEmpty()
                val hint = when (code) {
                    401 -> "Authentication failed. Check your PAN / Personal Access Token."
                    403 -> "Access denied or rate limit reached. Provide a valid PAN / token."
                    404 -> "Repository or branch not found (if private, provide a PAN / token)."
                    else -> apiMsg.ifEmpty { "GitHub API error (HTTP $code)" }
                }
                throw IOException(hint)
            }
            return text
        } finally {
            conn.disconnect()
        }
    }

    private fun openConnection(url: String, token: String, accept: String): HttpURLConnection {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            instanceFollowRedirects = true
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", "xnotes-android")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            if (token.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer $token")
            }
        }
        return conn
    }

    private fun uniqueFileName(path: String, used: MutableSet<String>): String {
        val base = path.substringAfterLast('/').replace(Regex("[\\\\/:*?\"<>|]"), "_")
        if (used.add(base.lowercase())) return base
        val stem = base.removeSuffix(".pdf").removeSuffix(".PDF")
        val parent = path.substringBeforeLast('/', "").replace('/', '_').replace(Regex("[\\\\:*?\"<>|]"), "_")
        var candidate = if (parent.isNotEmpty()) "${parent}_${stem}.pdf" else "${stem}_1.pdf"
        var n = 2
        while (!used.add(candidate.lowercase())) {
            candidate = "${stem}_$n.pdf"
            n++
        }
        return candidate
    }
}
