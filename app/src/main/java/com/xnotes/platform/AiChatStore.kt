package com.xnotes.platform

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class AiMessage(
    val isUser: Boolean,
    val text: String,
    val hasImage: Boolean = false,
    val thinking: String = "",
    val thinkingSeconds: Int = 0,
)

data class AiChatSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val messages: List<AiMessage>,
)

/** Local JSON store for NVIDIA AI chat sessions. */
object AiChatStore {
    private const val FILE_NAME = "notepad_ai_chats.json"
    private const val MAX_SESSIONS = 100

    private val _sessions = MutableStateFlow<List<AiChatSession>>(emptyList())
    val sessions: StateFlow<List<AiChatSession>> = _sessions.asStateFlow()
    private var loaded = false

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        val file = File(context.applicationContext.filesDir, FILE_NAME)
        if (!file.exists()) return
        runCatching {
            val arr = JSONArray(file.readText())
            val list = mutableListOf<AiChatSession>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val msgsArr = o.optJSONArray("messages") ?: JSONArray()
                val msgs = mutableListOf<AiMessage>()
                for (j in 0 until msgsArr.length()) {
                    val m = msgsArr.optJSONObject(j) ?: continue
                    msgs.add(
                    AiMessage(
                        isUser = m.optBoolean("isUser", false),
                        text = m.optString("text", ""),
                        hasImage = m.optBoolean("hasImage", false),
                        thinking = m.optString("thinking", ""),
                        thinkingSeconds = m.optInt("thinkingSeconds", 0),
                    )
                    )
                }
                list.add(
                    AiChatSession(
                        id = o.optString("id", UUID.randomUUID().toString()),
                        title = o.optString("title", "AI Question"),
                        timestampMs = o.optLong("timestampMs", 0L),
                        messages = msgs,
                    )
                )
            }
            _sessions.value = list
        }
    }

    fun saveSession(context: Context, session: AiChatSession) {
        load(context)
        if (session.messages.isEmpty()) return
        val updated = (listOf(session) + _sessions.value.filterNot { it.id == session.id }).take(MAX_SESSIONS)
        _sessions.value = updated
        persist(context, updated)
    }

    fun deleteSession(context: Context, id: String) {
        load(context)
        val updated = _sessions.value.filterNot { it.id == id }
        _sessions.value = updated
        persist(context, updated)
    }

    private fun persist(context: Context, list: List<AiChatSession>) {
        val file = File(context.applicationContext.filesDir, FILE_NAME)
        runCatching {
            val arr = JSONArray()
            for (s in list) {
                val o = JSONObject()
                o.put("id", s.id)
                o.put("title", s.title)
                o.put("timestampMs", s.timestampMs)
                val msgsArr = JSONArray()
                for (m in s.messages) {
                    val mo = JSONObject()
                    mo.put("isUser", m.isUser)
                    mo.put("text", m.text)
                    mo.put("hasImage", m.hasImage)
                    if (m.thinking.isNotEmpty()) mo.put("thinking", m.thinking)
                    if (m.thinkingSeconds > 0) mo.put("thinkingSeconds", m.thinkingSeconds)
                    msgsArr.put(mo)
                }
                o.put("messages", msgsArr)
                arr.put(o)
            }
            file.writeText(arr.toString())
        }
    }
}
