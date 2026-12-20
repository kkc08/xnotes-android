// Adapted from brillaintpala/xnotes-modified (MIT License).
package com.xnotes.ui

import android.annotation.SuppressLint
import android.net.Uri
import android.speech.tts.TextToSpeech
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.activity.compose.BackHandler
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.xnotes.platform.AiMessage
import com.xnotes.platform.NvidiaAiClient
import com.xnotes.ui.icons.XnotesIcons
import com.xnotes.ui.theme.LocalPalette
import com.xnotes.ui.theme.toComposeColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

private val STUDY_TUBE_LANGUAGES = listOf(
    "Off" to "",
    "Malayalam" to "ml",
    "Hindi" to "hi",
    "Tamil" to "ta",
    "English" to "en",
    "Spanish" to "es",
    "French" to "fr",
    "Telugu" to "te",
)

private val ALLOWED_YT_HOSTS = listOf(
    "m.youtube.com",
    "www.youtube.com",
    "youtube.com",
    "youtu.be",
    "accounts.google.com",
    "consent.youtube.com",
)

private fun isAllowedStudyTubeHost(host: String?): Boolean {
    val h = host?.lowercase() ?: return false
    return ALLOWED_YT_HOSTS.any { h == it || h.endsWith(".$it") }
}

/**
 * Port of `study/gate.js` from YouTube-ReVanced-Extended:
 * intercepts video/shorts clicks before playback so Study Gate can approve educational videos
 * and block distractions, and reads live `.ytp-caption-segment` captions for translation/dubbing.
 */
private fun buildStudyGateJs(approvedId: String): String {
    val approvedJson = JSONObject.quote(approvedId)
    return """
        (() => {
          if (!['m.youtube.com','www.youtube.com'].includes(location.hostname)) return null;
          if (!window.studyGate) {
            const gate = window.studyGate = { approved: '', pending: null, enabled: true };
            function identify(url) {
              if (url.pathname === '/watch') return url.searchParams.get('v');
              if (/^\/(shorts|live)\//.test(url.pathname)) return url.pathname.split('/')[2];
              return null;
            }
            document.addEventListener('click', event => {
              if (!gate.enabled) return;
              const a = event.target.closest('a[href]');
              if (!a) return;
              let id = null;
              try { id = identify(new URL(a.href)); } catch (_) {}
              if (!id || id === gate.approved) return;
              event.preventDefault();
              event.stopImmediatePropagation();
              const card = a.closest('ytm-video-with-context-renderer,ytm-compact-video-renderer,ytm-video-renderer,yt-lockup-view-model,ytm-shorts-lockup-view-model');
              const title = card?.querySelector('h3,h4,.yt-lockup-metadata-view-model__title')?.textContent || a.getAttribute('aria-label') || a.textContent || '';
              gate.pending = [id, title.trim().slice(0, 300)];
            }, true);
            document.addEventListener('play', event => {
              if (!gate.enabled) return;
              if (event.target instanceof HTMLMediaElement) {
                let curId = null;
                try { curId = identify(new URL(location.href)); } catch (_) {}
                if (!gate.approved || curId !== gate.approved) event.target.pause();
              }
            }, true);
          }
          const gate = window.studyGate;
          gate.enabled = true;
          gate.approved = $approvedJson;
          const v = document.querySelector('video');
          let curId = null;
          try { curId = location.pathname === '/watch' ? new URL(location.href).searchParams.get('v') : null; } catch (_) {}
          const allowed = !gate.enabled || (gate.approved && curId === gate.approved);
          if (v && !allowed) v.pause();
          const pending = gate.pending;
          gate.pending = null;
          const captions = (allowed && v && !v.paused)
            ? Array.from(document.querySelectorAll('.ytp-caption-segment'), n => n.textContent).join(' ').slice(0, 500)
            : '';
          return JSON.stringify([pending, captions]);
        })()
    """.trimIndent()
}

/**
 * Integrated Study Tube tab inside Notepad's 3-tap secret menu.
 * Ported from `brillaintpala/YouTube-ReVanced-Extended` (`study/Study.java` + `study/gate.js`):
 * - Focused YouTube study player locked to YouTube domains
 * - AI Study Gate using the user's saved NVIDIA API key (blocks distractions, approves lectures)
 * - Live caption translation + optional TextToSpeech voice dubbing
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun StudyTubeTab(visible: Boolean = true) {
    val context = LocalContext.current
    val palette = LocalPalette.current
    val scope = rememberCoroutineScope()

    val textColor = palette.text.toComposeColor()
    val dimColor = palette.textDim.toComposeColor()
    val accentColor = palette.accent.toComposeColor()
    val cardBg = palette.surface.toComposeColor()
    val borderColor = palette.border.toComposeColor()

    var query by remember { mutableStateOf("") }
    var approvedVideoId by remember { mutableStateOf("") }
    var statusMsg by remember { mutableStateOf("Study Gate active · Tap any lecture to check") }
    var subtitleText by remember { mutableStateOf("") }
    var lastCaption by remember { mutableStateOf("") }
    var lastRequestedCaption by remember { mutableStateOf("") }
    var checkingVideo by remember { mutableStateOf(false) }

    var langIndex by remember { mutableStateOf(0) } // 0 = Off
    var langMenuOpen by remember { mutableStateOf(false) }
    var dubEnabled by remember { mutableStateOf(false) }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var webHost by remember { mutableStateOf<FrameLayout?>(null) }
    var fullscreenView by remember { mutableStateOf<View?>(null) }
    var fullscreenCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    val isFullscreen = fullscreenView != null
    fun exitFullscreen() {
        val view = fullscreenView ?: return
        (view.parent as? ViewGroup)?.removeView(view)
        webHost?.removeView(view)
        webViewRef?.visibility = View.VISIBLE
        fullscreenView = null
        val callback = fullscreenCallback
        fullscreenCallback = null
        callback?.onCustomViewHidden()
    }
    BackHandler(enabled = visible && isFullscreen) { exitFullscreen() }

    // Android TextToSpeech for optional subtitle dubbing
    var tts by remember { mutableStateOf<TextToSpeech?>(null) }
    DisposableEffect(Unit) {
        val engine = TextToSpeech(context.applicationContext) { /* ready */ }
        tts = engine
        onDispose {
            runCatching {
                engine.stop()
                engine.shutdown()
            }
            webViewRef?.let { webView ->
                runCatching {
                    webView.stopLoading()
                    webView.loadUrl("about:blank")
                    webView.clearHistory()
                    (webView.parent as? android.view.ViewGroup)?.removeView(webView)
                    webView.destroy()
                }
            }
            webViewRef = null
            tts = null
        }
    }

    fun evaluateStudyVideo(videoId: String, title: String) {
        if (checkingVideo) return
        val apiKey = NvidiaAiClient.getApiKey(context)
        if (apiKey.isEmpty()) {
            // No API key configured yet — allow playback with a gentle note
            approvedVideoId = videoId
            statusMsg = "No NVIDIA key set (Study Gate bypassed) · Playing video"
            webViewRef?.loadUrl("https://m.youtube.com/watch?v=${Uri.encode(videoId)}")
            return
        }
        checkingVideo = true
        statusMsg = "Checking if study-related: ${title.take(45)}..."
        scope.launch {
            try {
                val prompt = "Is this YouTube video educational / study-related (lecture, math, physics, chemistry, coding, exam prep, tutorial, documentary)? " +
                    "Reply ONLY with YES or NO.\nTitle: $title"
                val res = NvidiaAiClient.streamChat(
                    context = context,
                    history = listOf(AiMessage(isUser = true, text = prompt)),
                )
                val approved = res.answer.trim().uppercase().startsWith("YES")
                if (approved) {
                    approvedVideoId = videoId
                    statusMsg = "Approved study video · ${title.take(55)}"
                    webViewRef?.loadUrl("https://m.youtube.com/watch?v=${Uri.encode(videoId)}")
                } else {
                    statusMsg = "Blocked distraction · ${title.take(55)}"
                }
            } catch (e: Exception) {
                // On network/rate-limit error, don't trap the user
                approvedVideoId = videoId
                statusMsg = "Gate check skipped (${e.message?.take(40)}) · Playing"
                webViewRef?.loadUrl("https://m.youtube.com/watch?v=${Uri.encode(videoId)}")
            } finally {
                checkingVideo = false
            }
        }
    }

    fun translateCaption(caption: String, targetLangName: String, targetCode: String) {
        if (NvidiaAiClient.getApiKey(context).isEmpty() || caption == lastRequestedCaption) return
        lastRequestedCaption = caption
        scope.launch {
            runCatching {
                val prompt = "Translate this YouTube lecture caption cleanly into $targetLangName. Reply with ONLY the translation:\n$caption"
                val res = NvidiaAiClient.streamChat(
                    context = context,
                    history = listOf(AiMessage(isUser = true, text = prompt)),
                )
                val translated = res.answer.trim()
                if (translated.isNotEmpty()) {
                    subtitleText = translated
                    if (dubEnabled && targetCode.isNotEmpty()) {
                        tts?.language = Locale(targetCode)
                        tts?.speak(translated, TextToSpeech.QUEUE_FLUSH, null, "studytube_dub")
                    }
                }
            }
        }
    }

    // Periodic 900ms Study Gate + live caption poll (mirrors Study.java)
    LaunchedEffect(visible, approvedVideoId, langIndex, dubEnabled) {
        if (!visible) return@LaunchedEffect
        while (isActive) {
            delay(900L)
            val wv = webViewRef ?: continue
            val js = buildStudyGateJs(approvedVideoId)
            wv.evaluateJavascript(js) { raw ->
                if (raw.isNullOrBlank() || raw == "null") return@evaluateJavascript
                runCatching {
                    val unquoted = JSONObject("{\"v\":$raw}").optString("v", "")
                    if (unquoted.isBlank()) return@runCatching
                    val arr = JSONArray(unquoted)
                    val pending = arr.optJSONArray(0)
                    if (pending != null && pending.length() >= 2) {
                        val vid = pending.optString(0).trim()
                        val title = pending.optString(1).trim()
                        if (vid.isNotEmpty()) evaluateStudyVideo(vid, title)
                    }
                    val cap = arr.optString(1, "").trim()
                    val (langName, langCode) = STUDY_TUBE_LANGUAGES[langIndex]
                    if (langCode.isNotEmpty() && cap.isNotEmpty() && cap != lastCaption) {
                        lastCaption = cap
                        translateCaption(cap, langName, langCode)
                    }
                }
            }
        }
    }

    Column(
        Modifier.fillMaxSize()
            .then(if (isFullscreen) Modifier else Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
            .graphicsLayer {
                alpha = if (visible) 1f else 0f
                translationX = if (visible) 0f else size.width * 2f
            },
    ) {
        if (visible && !isFullscreen) {
        // Search & controls bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            IconButton(onClick = { webViewRef?.goBack() }, modifier = Modifier.size(34.dp)) {
                Icon(XnotesIcons.prev, contentDescription = "Back", tint = textColor, modifier = Modifier.size(18.dp))
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search study lectures...", fontSize = 12.5.sp) },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = textColor,
                    unfocusedTextColor = textColor,
                    focusedBorderColor = accentColor,
                    unfocusedBorderColor = borderColor,
                ),
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = {
                    val q = query.trim()
                    if (q.isNotEmpty()) {
                        webViewRef?.loadUrl("https://m.youtube.com/results?search_query=${Uri.encode(q)}")
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = accentColor),
                shape = RoundedCornerShape(10.dp),
            ) {
                Text("Search", color = Color.White, fontSize = 12.sp)
            }
        }

        Spacer(Modifier.height(6.dp))

        // Study Gate + Subtitle Language + Dub controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Study Gate always-active badge (cannot be turned off)
            Text(
                text = "Gate: Active",
                color = accentColor,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(accentColor.copy(alpha = 0.14f))
                    .border(1.dp, accentColor, RoundedCornerShape(8.dp))
                    .padding(horizontal = 9.dp, vertical = 5.dp),
            )

            // Subtitle Translation Language Dropdown
            Box {
                Text(
                    text = "Sub: ${STUDY_TUBE_LANGUAGES[langIndex].first}",
                    color = textColor,
                    fontSize = 11.5.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(cardBg)
                        .border(1.dp, borderColor, RoundedCornerShape(8.dp))
                        .clickable { langMenuOpen = true }
                        .padding(horizontal = 9.dp, vertical = 5.dp),
                )
                DropdownMenu(expanded = langMenuOpen, onDismissRequest = { langMenuOpen = false }) {
                    STUDY_TUBE_LANGUAGES.forEachIndexed { idx, (name, _) ->
                        DropdownMenuItem(
                            text = { Text(name, fontSize = 12.5.sp) },
                            onClick = {
                                langIndex = idx
                                langMenuOpen = false
                                if (idx == 0) {
                                    subtitleText = ""
                                    tts?.stop()
                                }
                            },
                        )
                    }
                }
            }

            // Dubbing toggle pill
            Text(
                text = if (dubEnabled) "Dub: ON" else "Dub: OFF",
                color = if (dubEnabled) accentColor else dimColor,
                fontSize = 11.5.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (dubEnabled) accentColor.copy(alpha = 0.14f) else cardBg)
                    .border(1.dp, if (dubEnabled) accentColor else borderColor, RoundedCornerShape(8.dp))
                    .clickable {
                        dubEnabled = !dubEnabled
                        if (!dubEnabled) tts?.stop()
                    }
                    .padding(horizontal = 9.dp, vertical = 5.dp),
            )

            Spacer(Modifier.width(4.dp))
            Text(
                text = statusMsg,
                color = dimColor,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        if (subtitleText.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitleText,
                color = textColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(cardBg)
                    .border(1.dp, accentColor.copy(alpha = 0.4f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }

        Spacer(Modifier.height(6.dp))
        }

        // Embedded YouTube Study WebView
        AndroidView(
            factory = { ctx ->
                FrameLayout(ctx).apply {
                    webHost = this
                    val host = this
                    val webView = WebView(ctx).apply {
                        val page = this
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            mediaPlaybackRequiresUserGesture = false
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                                val custom = view ?: return
                                if (fullscreenView != null) {
                                    callback?.onCustomViewHidden()
                                    return
                                }
                                (custom.parent as? ViewGroup)?.removeView(custom)
                                page.visibility = View.GONE
                                host.addView(custom, FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                ))
                                fullscreenView = custom
                                fullscreenCallback = callback
                            }

                            override fun onHideCustomView() {
                                val custom = fullscreenView ?: return
                                (custom.parent as? ViewGroup)?.removeView(custom)
                                page.visibility = View.VISIBLE
                                fullscreenView = null
                                fullscreenCallback = null
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val hostName = request?.url?.host
                                if (!isAllowedStudyTubeHost(hostName)) {
                                    statusMsg = "Blocked external site: ${hostName ?: "unknown"}"
                                    return true
                                }
                                return false
                            }
                        }
                        loadUrl("https://m.youtube.com/results?search_query=JEE+physics+chemistry+maths+lecture")
                        webViewRef = this
                    }
                    addView(webView, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ))
                }
            },
            modifier = if (isFullscreen) Modifier.fillMaxSize() else Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, borderColor, RoundedCornerShape(12.dp)),
        )
    }
}
