package com.xnotes.platform

import android.content.Context
import android.graphics.Bitmap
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
import java.util.UUID

data class QueuedPrompt(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val image: Bitmap? = null,
)

data class AiChatUiState(
    val sessionId: String = UUID.randomUUID().toString(),
    val title: String = "New Chat",
    val messages: List<AiMessage> = emptyList(),
    val messageImages: Map<Int, Bitmap> = emptyMap(),
    val thinkingContent: String = "",
    val answerContent: String = "",
    val phase: AiRequestPhase = AiRequestPhase.IDLE,
    val isResponding: Boolean = false,
    val statusText: String = "",
    val processSteps: List<String> = emptyList(),
    val lastSearchProvider: String? = null,
    val errorText: String? = null,
    val queue: List<QueuedPrompt> = emptyList(),
    val generatedImages: List<Pair<String, Bitmap>> = emptyList(),
)

/**
 * Process-scoped background AI controller so NVIDIA AI keeps streaming & answering
 * even when the user closes the AI sheet to continue writing in their notes,
 * with a ChatGPT-style message queue for follow-ups sent while streaming.
 */
object AiChatController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var activeJob: Job? = null
    @Volatile
    private var lastHandledRequestId: String? = null

    private val _state = MutableStateFlow(AiChatUiState())
    val state: StateFlow<AiChatUiState> = _state.asStateFlow()

    fun shouldHandleRequest(requestId: String?): Boolean {
        if (requestId.isNullOrBlank() || requestId == lastHandledRequestId) return false
        lastHandledRequestId = requestId
        return true
    }

    fun init(context: Context) {
        AiChatStore.load(context.applicationContext)
    }

    fun newChat() {
        activeJob?.cancel()
        activeJob = null
        _state.value = AiChatUiState()
    }

    fun loadSession(session: AiChatSession) {
        activeJob?.cancel()
        activeJob = null
        _state.value = AiChatUiState(
            sessionId = session.id,
            title = session.title,
            messages = session.messages,
        )
    }

    fun startFreshWithPrompt(context: Context, text: String, image: Bitmap? = null, title: String? = null) {
        init(context)
        activeJob?.cancel()
        activeJob = null
        val sid = UUID.randomUUID().toString()
        val resolvedTitle = title ?: if (image != null) "Cropped Question" else text.take(60)
        val initial = listOf(AiMessage(isUser = true, text = text, hasImage = image != null))
        val imgs = if (image != null) mapOf(0 to image) else emptyMap()
        _state.value = AiChatUiState(
            sessionId = sid,
            title = resolvedTitle,
            messages = initial,
            messageImages = imgs,
        )
        persistCurrent(context.applicationContext)
        runStream(context.applicationContext, initial, image)
    }

    /**
     * Sends a prompt immediately if idle, or queues it if NVIDIA AI is currently streaming.
     */
    fun sendOrQueue(context: Context, text: String, image: Bitmap? = null) {
        init(context)
        val clean = text.trim().ifBlank { if (image != null) "Solve or explain this image step-by-step." else "" }
        if (clean.isEmpty()) return

        val cur = _state.value
        if (cur.isResponding) {
            _state.update { it.copy(queue = it.queue + QueuedPrompt(text = clean, image = image)) }
            return
        }

        val isFirst = cur.messages.isEmpty()
        val sid = if (isFirst) UUID.randomUUID().toString() else cur.sessionId
        val title = if (isFirst) clean.take(60) else cur.title
        val newIdx = cur.messages.size
        val next = cur.messages + AiMessage(isUser = true, text = clean, hasImage = image != null)
        val nextImgs = if (image != null) cur.messageImages + (newIdx to image) else cur.messageImages
        _state.update { it.copy(sessionId = sid, title = title, messages = next, messageImages = nextImgs, errorText = null) }
        persistCurrent(context.applicationContext)
        runStream(context.applicationContext, next, image)
    }

    fun removeFromQueue(id: String) {
        _state.update { st -> st.copy(queue = st.queue.filterNot { it.id == id }) }
    }

    fun regenerateLast(context: Context) {
        init(context)
        val cur = _state.value
        if (cur.isResponding || cur.messages.isEmpty()) return
        val trimmed = if (!cur.messages.last().isUser) cur.messages.dropLast(1) else cur.messages
        if (trimmed.isEmpty()) return
        val preservedImage = cur.messageImages[trimmed.lastIndex]
        _state.update { it.copy(messages = trimmed, errorText = null) }
        runStream(context.applicationContext, trimmed, image = preservedImage)
    }

    fun editAndResubmit(context: Context, userMessageIndex: Int, newText: String) {
        init(context)
        val clean = newText.trim()
        if (clean.isEmpty()) return
        activeJob?.cancel()
        activeJob = null
        val cur = _state.value
        if (userMessageIndex !in cur.messages.indices || !cur.messages[userMessageIndex].isUser) return
        val preservedImage = cur.messageImages[userMessageIndex]
        val keptImgs = cur.messageImages.filterKeys { it <= userMessageIndex }
        val kept = cur.messages.take(userMessageIndex) + cur.messages[userMessageIndex].copy(
            text = clean,
            hasImage = preservedImage != null || cur.messages[userMessageIndex].hasImage,
        )
        _state.update {
            it.copy(
                messages = kept,
                messageImages = keptImgs,
                errorText = null,
                thinkingContent = "",
                answerContent = "",
            )
        }
        persistCurrent(context.applicationContext)
        runStream(context.applicationContext, kept, image = preservedImage)
    }

    fun stopGenerating() {
        activeJob?.cancel()
    }

    fun generateImage(context: Context, prompt: String) {
        init(context)
        val clean = prompt.trim()
        if (clean.isEmpty() || _state.value.isResponding) return
        val ctx = context.applicationContext
        activeJob?.cancel()
        _state.update { it.copy(isResponding = true, errorText = null, statusText = "Generating image...") }
        activeJob = scope.launch {
            try {
                val bmp = NvidiaAiClient.generateImage(ctx, clean) { st ->
                    _state.update { it.copy(statusText = st) }
                }
                _state.update { cur ->
                    val next = cur.messages +
                        AiMessage(isUser = true, text = "Generate image: $clean") +
                        AiMessage(isUser = false, text = "Generated image for: **$clean**")
                    cur.copy(
                        messages = next,
                        generatedImages = cur.generatedImages + (clean to bmp),
                    )
                }
                persistCurrent(ctx)
            } catch (_: CancellationException) {
                // Stopped by user
            } catch (e: Exception) {
                _state.update { it.copy(errorText = e.message ?: "Image generation failed.") }
            } finally {
                _state.update { it.copy(isResponding = false, statusText = "") }
                activeJob = null
                drainQueue(ctx)
            }
        }
    }

    private fun runStream(ctx: Context, history: List<AiMessage>, image: Bitmap?) {
        activeJob?.cancel()
        fun pushStep(step: String) {
            _state.update { cur ->
                val steps = if (cur.processSteps.lastOrNull() == step) cur.processSteps else cur.processSteps + step
                cur.copy(statusText = step, processSteps = steps.takeLast(6))
            }
        }
        _state.update {
            it.copy(
                isResponding = true,
                phase = AiRequestPhase.SENDING,
                thinkingContent = "",
                answerContent = "",
                statusText = AiRequestPhase.SENDING.label,
                processSteps = listOf(AiRequestPhase.SENDING.label),
                errorText = null,
            )
        }
        activeJob = scope.launch {
            var lastUiEmitMs = 0L
            try {
                // Optional grounded Web Search (Tavily first -> SearXNG fallback)
                var searchContext: String? = null
                val latestUserQuery = history.lastOrNull { it.isUser }?.text.orEmpty()
                if (WebSearchClient.isEnabled(ctx) && latestUserQuery.isNotBlank()) {
                    val searchRes = WebSearchClient.search(ctx, latestUserQuery) { st ->
                        pushStep(st)
                    }
                    if (searchRes.hits.isNotEmpty()) {
                        searchContext = WebSearchClient.formatForPrompt(searchRes)
                        _state.update { it.copy(lastSearchProvider = searchRes.provider) }
                    } else if (!searchRes.note.isNullOrBlank()) {
                        pushStep(searchRes.note)
                    }
                }

                val res = NvidiaAiClient.streamChat(
                    context = ctx,
                    history = history,
                    image = image,
                    extraSystemContext = searchContext,
                    onPhase = { ph ->
                        _state.update { cur ->
                            val steps = if (cur.processSteps.lastOrNull() == ph.label) cur.processSteps else cur.processSteps + ph.label
                            cur.copy(phase = ph, statusText = ph.label, processSteps = steps.takeLast(6))
                        }
                    },
                    onThinkingDelta = { t ->
                        val now = System.currentTimeMillis()
                        if (now - lastUiEmitMs >= 60L) {
                            lastUiEmitMs = now
                            _state.update { it.copy(thinkingContent = t) }
                        }
                    },
                    onAnswerDelta = { a ->
                        val now = System.currentTimeMillis()
                        if (now - lastUiEmitMs >= 60L) {
                            lastUiEmitMs = now
                            _state.update { it.copy(answerContent = a) }
                        }
                    },
                )
                _state.update {
                    it.copy(
                        messages = history + AiMessage(
                            isUser = false,
                            text = res.answer,
                            thinking = res.thinking,
                            thinkingSeconds = res.thinkingSeconds,
                        ),
                        thinkingContent = "",
                        answerContent = "",
                        phase = AiRequestPhase.COMPLETED,
                    )
                }
                persistCurrent(ctx)
            } catch (_: CancellationException) {
                val partialAns = _state.value.answerContent.trim()
                val partialThink = _state.value.thinkingContent.trim()
                _state.update { cur ->
                    val updated = if (partialAns.isNotEmpty()) {
                        history + AiMessage(isUser = false, text = "$partialAns\n\n*(Cancelled)*", thinking = partialThink)
                    } else {
                        cur.messages
                    }
                    cur.copy(
                        messages = updated,
                        thinkingContent = "",
                        answerContent = "",
                        phase = AiRequestPhase.CANCELLED,
                    )
                }
                persistCurrent(ctx)
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        thinkingContent = "",
                        answerContent = "",
                        phase = if (it.phase == AiRequestPhase.RATE_LIMITED) AiRequestPhase.RATE_LIMITED else AiRequestPhase.ERROR,
                        errorText = e.message ?: "Request failed.",
                    )
                }
            } finally {
                _state.update { it.copy(isResponding = false, statusText = "") }
                activeJob = null
                drainQueue(ctx)
            }
        }
    }

    private fun drainQueue(ctx: Context) {
        val cur = _state.value
        if (cur.isResponding || cur.queue.isEmpty()) return
        val nextItem = cur.queue.first()
        val remaining = cur.queue.drop(1)
        val nextMsgs = cur.messages + AiMessage(isUser = true, text = nextItem.text, hasImage = nextItem.image != null)
        _state.update { it.copy(queue = remaining, messages = nextMsgs, errorText = null) }
        persistCurrent(ctx)
        runStream(ctx, nextMsgs, nextItem.image)
    }

    private fun persistCurrent(ctx: Context) {
        val cur = _state.value
        if (cur.messages.isEmpty()) return
        AiChatStore.saveSession(
            ctx,
            AiChatSession(
                id = cur.sessionId,
                title = cur.title.take(80),
                timestampMs = System.currentTimeMillis(),
                messages = cur.messages,
            ),
        )
    }
}
