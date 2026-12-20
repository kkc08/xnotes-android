package com.xnotes.platform

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * NVIDIA NIM OpenAI-compatible client (https://build.nvidia.com):
 * - Streaming chat completions (SSE) with cancellation & truthful status callbacks
 * - Vision (base64 JPEG) with capability detection
 * - Text-to-Image generation via https://ai.api.nvidia.com/v1/genai/{model}
 * - Configurable Reasoning mode (off / low / high) for supported models
 * - Live auto-refreshing model catalog from /v1/models
 */
object NvidiaAiClient {
    private const val PREFS = "notepad_nvidia_ai"
    private const val KEY_API_CIPHER = "api_key_ciphertext"
    private const val KEY_API_IV = "api_key_iv"
    private const val KEY_API_LEGACY = "api_key"
    private const val KEY_API_LOCKED = "api_key_locked_after_success"
    private const val API_KEY_ALIAS = "com.xnotes.nvidia.api-key"
    private const val KEY_MODEL = "model"
    private const val KEY_VISION_MODEL = "vision_model"
    private const val KEY_IMAGE_GEN_MODEL = "image_gen_model"
    private const val KEY_REASONING_MODE = "reasoning_mode"
    private const val KEY_CACHED_TEXT_MODELS = "cached_text_models"
    private const val KEY_CACHED_VISION_MODELS = "cached_vision_models"
    private const val KEY_MODELS_UPDATED_AT = "models_updated_at"

    private const val CHAT_ENDPOINT = "https://integrate.api.nvidia.com/v1/chat/completions"
    private const val MODELS_ENDPOINT = "https://integrate.api.nvidia.com/v1/models"
    private const val GENAI_BASE = "https://ai.api.nvidia.com/v1/genai"
    private const val CACHE_TTL_MS = 30L * 60L * 1000L // 30 minutes live auto-refresh

    const val DEFAULT_TEXT_MODEL = "meta/llama-3.3-70b-instruct"
    const val DEFAULT_VISION_MODEL = "meta/llama-3.2-90b-vision-instruct"
    const val DEFAULT_IMAGE_GEN_MODEL = "black-forest-labs/flux.1-schnell"

    val IMAGE_GEN_MODELS: List<String> = listOf(
        "black-forest-labs/flux.1-schnell",
        "black-forest-labs/flux.1-dev",
        "stabilityai/stable-diffusion-3.5-large",
        "qwen/qwen-image",
    )

    val FALLBACK_TEXT_MODELS: List<String> = listOf(
        "meta/llama-4-maverick-17b-128e-instruct",
        "meta/llama-4-scout-17b-16e-instruct",
        "nvidia/nemotron-3.5-super-vl-120b-a12b",
        "nvidia/nemotron-3-ultra-550b-a55b",
        "nvidia/nemotron-3-super-120b-a12b",
        "nvidia/nemotron-3-nano-30b-a3b",
        "deepseek-ai/deepseek-r1",
        "deepseek-ai/deepseek-v3.2",
        "qwen/qwen3-235b-a22b",
        "qwen/qwen3-vl-32b",
        "meta/llama-3.3-70b-instruct",
        "meta/llama-3.2-90b-vision-instruct",
        "google/gemma-3-27b-it",
        "microsoft/phi-4-multimodal-instruct",
        "moonshotai/kimi-k2.5",
        "openai/gpt-oss-120b",
        "qwen/qwen2.5-vl-72b-instruct",
        "mistralai/mistral-large-2-instruct",
    )

    val FALLBACK_VISION_MODELS: List<String> = listOf(
        "meta/llama-4-maverick-17b-128e-instruct",
        "meta/llama-4-scout-17b-16e-instruct",
        "nvidia/nemotron-3.5-super-vl-120b-a12b",
        "meta/llama-3.2-90b-vision-instruct",
        "meta/llama-3.2-11b-vision-instruct",
        "qwen/qwen3-vl-32b",
        "qwen/qwen2.5-vl-72b-instruct",
        "google/gemma-3-27b-it",
        "microsoft/phi-4-multimodal-instruct",
        "moonshotai/kimi-k2.5",
        "mistralai/pixtral-12b-2409",
    )

    private const val SYSTEM_PROMPT =
        "You are a concise, accurate multimodal study and notepad assistant. " +
            "Respond in the user's language. Solve math, physics, chemistry, and coding questions " +
            "step-by-step with clear final answers. Format math with LaTeX (\$...\$ inline or \$\$...\$\$ display), " +
            "use Markdown tables for structured comparisons, and fenced code blocks for code. " +
            "Be honest about uncertainty and never fabricate tool runs."

    /** API keys are encrypted with a non-exportable Android Keystore key before reaching preferences. */
    fun getApiKey(context: Context): String {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ciphertext = prefs.getString(KEY_API_CIPHER, null)
        if (ciphertext.isNullOrBlank()) {
            // A lock without encrypted key material cannot lock a working credential; clear it
            // before attempting legacy migration or allowing a replacement key to be entered.
            if (prefs.getBoolean(KEY_API_LOCKED, false)) prefs.edit().remove(KEY_API_LOCKED).apply()
            // Migrate a key from earlier NVIDIA-enabled builds without keeping a plaintext copy.
            val legacy = prefs.getString(KEY_API_LEGACY, null).orEmpty().trim()
            if (legacy.isNotEmpty()) {
                if (setApiKey(app, legacy)) return legacy
                prefs.edit().remove(KEY_API_LEGACY).apply()
            }
            return ""
        }
        return runCatching {
            val iv = Base64.decode(requireNotNull(prefs.getString(KEY_API_IV, null)), Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, apiKeySecret(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)), StandardCharsets.UTF_8).trim()
        }.getOrElse {
            // A restored preferences file can outlive its device-bound Keystore key; ask the user
            // to enter the key again rather than ever sending an unreadable or stale value.
            prefs.edit().remove(KEY_API_CIPHER).remove(KEY_API_IV).remove(KEY_API_LOCKED).apply()
            ""
        }
    }

    fun isApiKeyLocked(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_API_LOCKED, false) && getApiKey(context).isNotEmpty()
    }

    fun setApiKey(context: Context, key: String): Boolean {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val clean = key.trim()
        if (prefs.getBoolean(KEY_API_LOCKED, false)) {
            // Once NVIDIA has accepted this key, it cannot be edited, replaced, or cleared in-app.
            return clean == getApiKey(app) && clean.isNotEmpty()
        }
        if (clean.isEmpty()) {
            prefs.edit().remove(KEY_API_CIPHER).remove(KEY_API_IV).remove(KEY_API_LEGACY).apply()
            return true
        }
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, apiKeySecret())
            val ciphertext = Base64.encodeToString(cipher.doFinal(clean.toByteArray(StandardCharsets.UTF_8)), Base64.NO_WRAP)
            val iv = Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
            prefs.edit().putString(KEY_API_CIPHER, ciphertext).putString(KEY_API_IV, iv).remove(KEY_API_LEGACY).apply()
            true
        }.getOrElse {
            prefs.edit().remove(KEY_API_CIPHER).remove(KEY_API_IV).remove(KEY_API_LEGACY).apply()
            false
        }
    }

    private fun markApiKeyWorking(context: Context, key: String) {
        if (key.isBlank() || getApiKey(context) != key) return
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_API_LOCKED, true)
            .apply()
    }

    private fun apiKeySecret(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(API_KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                API_KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build(),
        )
        return generator.generateKey()
    }

    fun getModel(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODEL, DEFAULT_TEXT_MODEL)
            .orEmpty().ifBlank { DEFAULT_TEXT_MODEL }

    fun setModel(context: Context, model: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODEL, model.trim().ifBlank { DEFAULT_TEXT_MODEL }).apply()
    }

    fun getVisionModel(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_VISION_MODEL, DEFAULT_VISION_MODEL)
            .orEmpty().ifBlank { DEFAULT_VISION_MODEL }

    fun setVisionModel(context: Context, model: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_VISION_MODEL, model.trim().ifBlank { DEFAULT_VISION_MODEL }).apply()
    }

    fun getImageGenModel(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_IMAGE_GEN_MODEL, DEFAULT_IMAGE_GEN_MODEL)
            .orEmpty().ifBlank { DEFAULT_IMAGE_GEN_MODEL }

    fun setImageGenModel(context: Context, model: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_IMAGE_GEN_MODEL, model.trim().ifBlank { DEFAULT_IMAGE_GEN_MODEL }).apply()
    }

    /** "off", "low", or "high" */
    fun getReasoningMode(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_REASONING_MODE, "off")
            .orEmpty().ifBlank { "off" }

    fun setReasoningMode(context: Context, mode: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_REASONING_MODE, mode).apply()
    }

    fun getCachedTextModels(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CACHED_TEXT_MODELS, "").orEmpty()
        val list = raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        return if (list.isNotEmpty()) list else FALLBACK_TEXT_MODELS
    }

    fun getCachedVisionModels(context: Context): List<String> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CACHED_VISION_MODELS, "").orEmpty()
        val list = raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        return if (list.isNotEmpty()) list else FALLBACK_VISION_MODELS
    }

    fun isModelCacheStale(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val updatedAt = prefs.getLong(KEY_MODELS_UPDATED_AT, 0L)
        val hasCache = !prefs.getString(KEY_CACHED_TEXT_MODELS, "").isNullOrBlank()
        return !hasCache || (System.currentTimeMillis() - updatedAt) > CACHE_TTL_MS
    }

    fun isVisionModel(id: String): Boolean {
        val s = id.lowercase()
        return s.contains("vision") ||
            s.contains("-vl") ||
            s.contains("vl-") ||
            s.contains("vlm") ||
            s.contains("multimodal") ||
            s.contains("omni") ||
            s.contains("llama-4") ||
            s.contains("gemma-3") ||
            s.contains("gemma-4") ||
            s.contains("pixtral") ||
            s.contains("kimi-k2.5") ||
            s.contains("mistral-small-3.1")
    }

    fun supportsReasoning(id: String): Boolean {
        val s = id.lowercase()
        return s.contains("deepseek-r1") ||
            s.contains("deepseek-v3") ||
            s.contains("deepseek-v4") ||
            s.contains("nemotron-3") ||
            s.contains("nemotron-ultra") ||
            s.contains("nemotron-super") ||
            s.contains("qwen3") ||
            s.contains("qwq") ||
            s.contains("reasoning") ||
            s.contains("gpt-oss") ||
            s.contains("kimi")
    }

    suspend fun refreshModels(context: Context): Pair<List<String>, List<String>> = withContext(Dispatchers.IO) {
        val apiKey = getApiKey(context)
        val conn = (URL(MODELS_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Accept", "application/json")
            if (apiKey.isNotEmpty()) setRequestProperty("Authorization", "Bearer $apiKey")
        }
        try {
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IOException("Could not fetch models (HTTP $code)")
            val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
            markApiKeyWorking(context, apiKey)
            val allIds = ArrayList<String>(data.length())
            for (i in 0 until data.length()) {
                val id = data.optJSONObject(i)?.optString("id")?.trim().orEmpty()
                if (id.isNotEmpty()) allIds.add(id)
            }

            val filtered = allIds.distinct().filter { isActiveChatModel(it) }
                .sortedWith(compareBy<String>({ modelPriority(it) }, { it.lowercase() }))
            val vision = filtered.filter { isVisionModel(it) }
            val textModels = if (filtered.isNotEmpty()) filtered else FALLBACK_TEXT_MODELS
            val visionModels = if (vision.isNotEmpty()) vision else FALLBACK_VISION_MODELS

            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_CACHED_TEXT_MODELS, textModels.joinToString("\n"))
                .putString(KEY_CACHED_VISION_MODELS, visionModels.joinToString("\n"))
                .putLong(KEY_MODELS_UPDATED_AT, System.currentTimeMillis())
                .apply()

            if (getModel(context) !in textModels && textModels.isNotEmpty()) setModel(context, textModels.first())
            if (getVisionModel(context) !in visionModels && visionModels.isNotEmpty()) setVisionModel(context, visionModels.first())

            textModels to visionModels
        } finally {
            conn.disconnect()
        }
    }

    private fun isActiveChatModel(id: String): Boolean {
        val s = id.lowercase()
        val nonChat = listOf(
            "embed", "rerank", "guard", "reward", "shield", "safety",
            "whisper", "parakeet", "canary", "tts", "asr", "audio", "speech", "riva",
            "flux", "sdxl", "stable-diffusion", "sd3", "cosmos", "trellis", "edify", "imagen",
            "parse", "ocr", "bge-", "e5-", "nvclip", "clip", "deplot", "paligemma", "kosmos",
            "fuyu", "neva", "vila", "gliner", "retriever", "qa-mistral", "starcode",
        )
        if (nonChat.any { s.contains(it) }) return false
        val eol = listOf(
            "llama2", "llama-2", "llama3-8b", "llama3-70b", "llama-3-8b", "llama-3-70b",
            "llama-3.1-8b", "llama-3.1-70b", "codellama",
            "mistral-7b", "mixtral-8x7b", "mixtral-8x22b",
            "gemma-2b", "gemma-7b", "gemma-2-", "codegemma",
            "phi-2", "phi-3-mini", "phi-3-small", "phi-3-medium",
            "qwen2-", "qwen1", "yi-", "solar-", "arctic", "dbrx", "jamba-1.5-mini",
            "nemotron-4-", "nemotron-mini", "granite-3.0", "granite-20b", "granite-8b",
        )
        return eol.none { s.contains(it) }
    }

    private fun modelPriority(id: String): Int {
        val s = id.lowercase()
        return when {
            s.contains("llama-4-maverick") -> 0
            s.contains("llama-4-scout") -> 1
            s.contains("nemotron-3.5-super-vl") -> 2
            s.contains("nemotron-3-ultra") -> 3
            s.contains("nemotron-3-super") -> 4
            s.contains("deepseek-r1") -> 5
            s.contains("deepseek-v3") || s.contains("deepseek-v4") -> 6
            s.contains("qwen3") -> 7
            s.contains("kimi") -> 8
            s.contains("gpt-oss") -> 9
            s.contains("gemma-4") || s.contains("gemma-3-27b") -> 10
            s.contains("llama-3.3-70b") -> 11
            s.contains("llama-3.2-90b-vision") -> 12
            s.contains("phi-4-multimodal") -> 13
            s.contains("qwen2.5-vl") -> 14
            else -> 20
        }
    }

    private val _usage = MutableStateFlow(NvidiaApiUsage())
    val usage: StateFlow<NvidiaApiUsage> = _usage.asStateFlow()

    /** Result of a streamed chat turn with strictly separated thinking and answer buffers. */
    data class StreamResult(
        val answer: String,
        val thinking: String,
        val thinkingSeconds: Int,
    )

    /**
     * Streams a chat completion (SSE) with strict separation of internal reasoning (`thinking`)
     * and user-facing `answer`, real HTTP response-header inspection, and cancellation support.
     */
    suspend fun streamChat(
        context: Context,
        history: List<AiMessage>,
        image: Bitmap? = null,
        onPhase: (AiRequestPhase) -> Unit = {},
        onThinkingDelta: (String) -> Unit = {},
        onAnswerDelta: (String) -> Unit = {},
    ): StreamResult = withContext(Dispatchers.IO) {
        val apiKey = getApiKey(context)
        if (apiKey.isEmpty()) {
            throw IOException("Missing NVIDIA API key. Tap Settings (sliders icon) and paste your free nvapi-... key from build.nvidia.com.")
        }

        onPhase(AiRequestPhase.SENDING)
        val currentModel = getModel(context)
        val model = if (image != null) {
            if (isVisionModel(currentModel)) currentModel else getVisionModel(context)
        } else {
            currentModel
        }

        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
            history.forEachIndexed { idx, m ->
                val isLastUser = m.isUser && idx == history.lastIndex
                if (isLastUser && image != null) {
                    val b64 = bitmapToBase64Jpeg(image)
                    val contentArr = JSONArray()
                        .put(JSONObject().put("type", "text").put("text", m.text.ifBlank { "Solve or explain what is shown in this image." }))
                        .put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$b64")))
                    put(JSONObject().put("role", "user").put("content", contentArr))
                } else {
                    // Only ever send actual user/assistant final responses (never thinking or UI status)
                    put(JSONObject().put("role", if (m.isUser) "user" else "assistant").put("content", m.text))
                }
            }
        }

        val payload = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("temperature", 0.3)
            .put("max_tokens", 2048)
            .put("stream", true)
            .put("stream_options", JSONObject().put("include_usage", true))

        val reasoning = getReasoningMode(context)
        if (supportsReasoning(model) && reasoning != "off") {
            payload.put("chat_template_kwargs", JSONObject().put("enable_thinking", true))
        }

        onPhase(AiRequestPhase.CONNECTING)
        val conn = (URL(CHAT_ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 90_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "text/event-stream")
        }

        val startedMs = System.currentTimeMillis()
        var firstAnswerMs = 0L

        try {
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode

            // Capture actual NVIDIA API rate-limit headers (never fabricated)
            val headersMap = conn.headerFields.filterKeys { it != null }.mapKeys { it.key!! }
            _usage.update { prev -> NvidiaSseParser.updateUsageFromHeaders(prev, headersMap, model, code) }

            if (code !in 200..299) {
                if (code == 429) onPhase(AiRequestPhase.RATE_LIMITED) else onPhase(AiRequestPhase.ERROR)
                val errBody = conn.errorStream?.bufferedReader()?.use { it.readText() }.orEmpty()
                val bodyMsg = runCatching {
                    val o = JSONObject(errBody)
                    o.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() && it != "null" }
                        ?: o.optString("detail").takeIf { it.isNotBlank() && it != "null" }
                        ?: o.optString("title").takeIf { it.isNotBlank() && it != "null" }
                }.getOrNull()
                val retryAfter = _usage.value.retryAfterSeconds
                throw IOException(NvidiaSseParser.mapHttpError(code, model, retryAfter, bodyMsg))
            }
            markApiKeyWorking(context, apiKey)

            onPhase(AiRequestPhase.THINKING)
            val parser = NvidiaSseParser()
            val thinkingBuf = StringBuilder()
            val answerBuf = StringBuilder()

            fun handleEvents(events: List<SseEvent>): Boolean {
                for (ev in events) {
                    when (ev) {
                        is SseEvent.ThinkingDelta -> {
                            thinkingBuf.append(ev.text)
                            onThinkingDelta(thinkingBuf.toString())
                        }
                        is SseEvent.AnswerDelta -> {
                            if (firstAnswerMs == 0L) {
                                firstAnswerMs = System.currentTimeMillis()
                                onPhase(AiRequestPhase.GENERATING)
                            }
                            answerBuf.append(ev.text)
                            onAnswerDelta(answerBuf.toString())
                        }
                        is SseEvent.UsageUpdate -> {
                            _usage.update { prev ->
                                prev.copy(
                                    lastPromptTokens = ev.promptTokens ?: prev.lastPromptTokens,
                                    lastCompletionTokens = ev.completionTokens ?: prev.lastCompletionTokens,
                                    lastTotalTokens = ev.totalTokens ?: prev.lastTotalTokens,
                                )
                            }
                        }
                        is SseEvent.Done -> return true
                    }
                }
                return false
            }

            BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    currentCoroutineContext().ensureActive()
                    if (handleEvents(parser.parseLine(line.orEmpty()))) break
                }
            }
            handleEvents(parser.flush())

            val finalAnswer = answerBuf.toString().trim()
            val finalThinking = thinkingBuf.toString().trim()
            val thinkEndMs = if (firstAnswerMs > 0L) firstAnswerMs else System.currentTimeMillis()
            val thinkSec = (((thinkEndMs - startedMs) + 500L) / 1000L).toInt().coerceAtLeast(1)

            // STRICT SEPARATION: never dump internal reasoning into finalAnswer!
            if (finalAnswer.isEmpty() || finalAnswer == "null") {
                throw IOException("Model '$model' returned no final answer text. Try another model or retry.")
            }
            onPhase(AiRequestPhase.COMPLETED)
            StreamResult(answer = finalAnswer, thinking = finalThinking, thinkingSeconds = thinkSec)
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Generates an image using NVIDIA's GenAI endpoint:
     * https://ai.api.nvidia.com/v1/genai/{publisher}/{model}
     */
    suspend fun generateImage(
        context: Context,
        prompt: String,
        onStatus: (String) -> Unit = {},
    ): Bitmap = withContext(Dispatchers.IO) {
        val apiKey = getApiKey(context)
        if (apiKey.isEmpty()) {
            throw IOException("Missing NVIDIA API key. Paste your nvapi-... key in Settings.")
        }
        val model = getImageGenModel(context)
        onStatus("Generating image with $model...")

        val payload = JSONObject()
            .put("prompt", prompt)
            .put("width", 1024)
            .put("height", 1024)
            .put("steps", if (model.contains("schnell")) 4 else 28)

        val conn = (URL("$GENAI_BASE/$model").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000
            readTimeout = 90_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
        }

        try {
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IOException("Image generation failed (HTTP $code). Try another image model in Settings.")
            }
            markApiKeyWorking(context, apiKey)
            val root = JSONObject(body)
            val b64 = root.optJSONArray("artifacts")?.optJSONObject(0)?.optString("base64")
                ?: root.optString("image")
            if (b64.isNullOrBlank()) throw IOException("No image returned by NVIDIA GenAI.")
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: throw IOException("Could not decode generated image.")
        } finally {
            conn.disconnect()
        }
    }

    private fun bitmapToBase64Jpeg(bmp: Bitmap): String {
        val maxDim = 1280
        val scaled = if (bmp.width > maxDim || bmp.height > maxDim) {
            val scale = maxDim.toFloat() / maxOf(bmp.width, bmp.height).toFloat()
            Bitmap.createScaledBitmap(
                bmp,
                (bmp.width * scale).toInt().coerceAtLeast(1),
                (bmp.height * scale).toInt().coerceAtLeast(1),
                true,
            )
        } else {
            bmp
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }
}
