package com.xnotes.ui

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject

/**
 * Offline, security-hardened KaTeX v0.19.1 mathematical typesetting view.
 * Loads official KaTeX JS/CSS/WOFF2 fonts from `file:///android_asset/katex/`
 * with `trust: false`, `throwOnError: false`, and network loading blocked.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun KaTeXMathView(
    latex: String,
    textColor: Color,
    modifier: Modifier = Modifier,
) {
    val hexColor = remember(textColor) {
        String.format("#%06X", 0xFFFFFF and textColor.toArgb())
    }
    val html = remember(latex, hexColor) {
        val safeLatexJson = JSONObject.quote(latex)
        """
        <!DOCTYPE html>
        <html>
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
          <link rel="stylesheet" href="katex.min.css" />
          <script src="katex.min.js"></script>
          <style>
            html, body {
              margin: 0;
              padding: 0;
              background: transparent;
              color: $hexColor;
              overflow-x: auto;
              overflow-y: hidden;
            }
            #math {
              padding: 4px 2px;
              font-size: 16px;
            }
            .katex-display {
              margin: 0.25em 0 !important;
            }
          </style>
        </head>
        <body>
          <div id="math"></div>
          <script>
            try {
              katex.render($safeLatexJson, document.getElementById('math'), {
                displayMode: true,
                throwOnError: false,
                strict: false,
                trust: false,
                maxExpand: 1000,
                maxSize: 10
              });
            } catch (e) {
              document.getElementById('math').textContent = $safeLatexJson;
            }
          </script>
        </body>
        </html>
        """.trimIndent()
    }

    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(AndroidColor.TRANSPARENT)
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = true
                settings.apply {
                    javaScriptEnabled = true
                    blockNetworkLoads = true
                    allowFileAccess = false
                    allowContentAccess = false
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    domStorageEnabled = false
                }
            }
        },
        update = { webView ->
            if (webView.tag != html) {
                webView.tag = html
                webView.loadDataWithBaseURL(
                    "file:///android_asset/katex/",
                    html,
                    "text/html",
                    "UTF-8",
                    null,
                )
            }
        },
        modifier = modifier
            .fillMaxWidth()
            .wrapContentHeight(),
    )
}
