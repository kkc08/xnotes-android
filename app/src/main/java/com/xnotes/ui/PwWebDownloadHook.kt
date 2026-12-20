package com.xnotes.ui

import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/** Bridges page-only Blob/data downloads; ordinary HTTP(S) downloads are handled by WebView. */
private val PW_WEB_DOWNLOAD_HOOK = """
        (function() {
          if (window.__notepadPwDownloadHookInstalled) return;
          const api = window.NotepadPwDownloads;
          if (!api) return;
          window.__notepadPwDownloadHookInstalled = true;

          function looksLikeDownload(url) {
            try {
              const parsed = new URL(url, document.location.href);
              const path = parsed.pathname.toLowerCase();
              return /\.(pdf|epub|djvu|zip|rar|7z|mp4|mkv|mp3|docx?|pptx?|xlsx?)$/i.test(path) ||
                /(?:download|attachment)=/i.test(parsed.search) ||
                path.includes('/download/') || path.includes('/d3/') || path.includes('dl.php') ||
                path.includes('fast_download') || path.includes('slow_download');
            } catch (_) { return false; }
          }

          function enqueueHttp(url, name, mime) {
            return api.enqueueUrl(
              url,
              name || '',
              mime || '',
              document.location.href,
              navigator.userAgent,
              '{}'
            );
          }

          // Keep direct Blob references while the page still owns them. This handles downloads
          // that PW has already materialized without refetching a short-lived blob: URL.
          const blobByObjectUrl = new Map();
          const heldUrls = new Set();
          const pendingRevokes = new Set();
          const mediaSourceUrls = window.__xnotesCreatedMediaSources || new Set();
          window.__xnotesCreatedMediaSources = mediaSourceUrls;
          const nativeCreate = URL.createObjectURL.bind(URL);
          const nativeRevoke = URL.revokeObjectURL.bind(URL);
          URL.createObjectURL = function(value) {
            const url = nativeCreate(value);
            if (value instanceof Blob) {
              blobByObjectUrl.set(url, value);
              while (blobByObjectUrl.size > 48) blobByObjectUrl.delete(blobByObjectUrl.keys().next().value);
            } else if (typeof MediaSource === 'function' && value instanceof MediaSource) {
              mediaSourceUrls.add(url);
            }
            return url;
          };
          URL.revokeObjectURL = function(url) {
            if (heldUrls.has(url)) {
              pendingRevokes.add(url);
              return;
            }
            blobByObjectUrl.delete(url);
            mediaSourceUrls.delete(url);
            nativeRevoke(url);
          };

          function loadBlob(href) {
            if (typeof href === 'string' && href.startsWith('blob:')) {
              heldUrls.add(href);
              const captured = blobByObjectUrl.get(href);
              // If document-start capture missed a URL (for example it was created in another
              // frame, before the hook initialized, or after the capture cache rolled over),
              // try reading the still-live Blob URL from the page before declaring it lost.
              const blobPromise = captured
                ? Promise.resolve(captured)
                : fetch(href).then(function(response) {
                    if (!response.ok) throw new Error('HTTP ' + response.status);
                    return response.blob();
                  });
              return blobPromise.catch(function(error) {
                throw new Error('PW temporary Blob is no longer accessible. It may have expired or been revoked before capture: ' + String(error));
              }).finally(function() {
                heldUrls.delete(href);
                if (pendingRevokes.delete(href)) {
                  blobByObjectUrl.delete(href);
                  nativeRevoke(href);
                }
              });
            }
            if (typeof href === 'string' && href.startsWith('data:')) {
              try {
                if (href.length > 48 * 1024 * 1024) throw new Error('Data URL exceeds the safe in-memory size limit');
                const comma = href.indexOf(',');
                if (comma < 0) throw new Error('Malformed PW data download');
                const metadata = href.slice(5, comma);
                const payload = href.slice(comma + 1);
                const mime = metadata.split(';')[0] || 'application/octet-stream';
                let bytes;
                if (/;base64/i.test(metadata)) {
                  const binary = atob(payload);
                  bytes = new Uint8Array(binary.length);
                  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
                } else {
                  bytes = new TextEncoder().encode(decodeURIComponent(payload));
                }
                return Promise.resolve(new Blob([bytes], {type: mime}));
              } catch (error) {
                return Promise.reject(new Error('PW data download could not be decoded: ' + String(error)));
              }
            }
            return Promise.reject(new Error('This PW download is not a direct HTTP or captured Blob link'));
          }

          function base64(bytes) {
            let binary = '';
            const step = 0x8000;
            for (let i = 0; i < bytes.length; i += step) {
              binary += String.fromCharCode.apply(null, bytes.subarray(i, Math.min(i + step, bytes.length)));
            }
            return btoa(binary);
          }

          function streamBlob(blob, name, existingId) {
            const id = existingId || api.begin(name || 'pw-download.bin', blob.type || 'application/octet-stream');
            if (!id) return Promise.reject(new Error('Could not create an in-app download'));
            const reader = blob.stream().getReader();
            function pump() {
              return reader.read().then(function(part) {
                if (part.done) {
                  if (!api.finish(id)) throw new Error('Could not finish the in-app download');
                  return true;
                }
                if (!api.write(id, base64(part.value))) {
                  api.fail(id, 'Could not write a downloaded chunk');
                  throw new Error('Could not write a downloaded chunk');
                }
                return pump();
              });
            }
            return pump().catch(function(error) {
              api.fail(id, String(error));
              throw error;
            });
          }

          window.__notepadPwDownload = function(href, name, mime) {
            if (typeof href === 'string' && /^https?:/i.test(href)) {
              return enqueueHttp(href, name, mime);
            }
            const id = api.begin(name || 'pw-download.bin', mime || 'application/octet-stream');
            if (!id) return Promise.resolve(false);
            return loadBlob(href).then(function(blob) {
              if (!blob.type && mime) blob = new Blob([blob], {type: mime});
              return streamBlob(blob, name || 'pw-download.bin', id);
            }).catch(function(error) {
              api.fail(id, String(error));
              console.warn('Notepad PW download failed', error);
              return false;
            });
          };

          document.addEventListener('click', function(event) {
            const target = event.target;
            const anchor = target && target.closest ? target.closest('a') : null;
            if (!anchor) return;
            const href = anchor.href || '';
            const blobLike = href.startsWith('blob:') || href.startsWith('data:');
            // Blob/data URLs are page-only resources, so bridge those into the selected folder.
            if (blobLike) {
              event.preventDefault();
              event.stopImmediatePropagation();
              window.__notepadPwDownload(href, anchor.download || '', anchor.type || 'application/octet-stream');
              return;
            }
            // The embedded browser has one WebView and rejects popup windows. Re-home explicit
            // downloads and likely download links into that WebView so its native DownloadListener
            // can inspect the actual response instead of guessing MIME types from the URL.
            if (anchor.target === '_blank' && (anchor.hasAttribute('download') || looksLikeDownload(href))) {
              let resolved;
              try { resolved = new URL(href, document.location.href); } catch (_) { return; }
              if (!/^https?:$/i.test(resolved.protocol)) return;
              event.preventDefault();
              event.stopImmediatePropagation();
              window.location.href = resolved.href;
            }
          }, true);

          // Do not fetch form responses inside the page: cross-origin/POST downloads often fail
          // with a browser "Failed to fetch" error. Let WebView report downloads to its native
          // DownloadListener, which queues them through the same HTTP downloader as Pull from Web
          // (cookies, user agent, referrer, redirect handling, and progress).

          const originalOpen = window.open.bind(window);
          window.open = function(url, target, features) {
            if (typeof url === 'string' && (url.startsWith('blob:') || url.startsWith('data:'))) {
              window.__notepadPwDownload(url, 'pw-download.bin', 'application/octet-stream');
              return null;
            }
            if (typeof url === 'string' && looksLikeDownload(url)) {
              let resolved;
              try { resolved = new URL(url, document.location.href); } catch (_) { resolved = null; }
              if (resolved && /^https?:$/i.test(resolved.protocol)) {
                // Embedded browser uses a single page. Navigate there so WebView's native
                // DownloadListener receives the real response and its actual headers/MIME type.
                window.location.href = resolved.href;
                return null;
              }
            }
            return originalOpen(url, target, features);
          };
        })();
""".trimIndent()

private val pwHookDocumentStartWebViews = java.util.WeakHashMap<WebView, Boolean>()

/** Register before the initial URL is loaded so Blob URLs are captured before page scripts create them. */
internal fun installPwWebDownloadHook(webView: WebView) {
    if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
        val firstRegistration = synchronized(pwHookDocumentStartWebViews) {
            if (pwHookDocumentStartWebViews.containsKey(webView)) false
            else {
                pwHookDocumentStartWebViews[webView] = true
                true
            }
        }
        if (firstRegistration) {
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(webView, PW_WEB_DOWNLOAD_HOOK, setOf("*"))
            }.onFailure {
                synchronized(pwHookDocumentStartWebViews) { pwHookDocumentStartWebViews.remove(webView) }
            }
        }
    }
    // Also install immediately in the current document (onPageStarted/onPageFinished calls).
    webView.evaluateJavascript(PW_WEB_DOWNLOAD_HOOK, null)
}

/** Dispatch a WebView-reported Blob/data download into the same in-app download manager. */
internal fun startPwBlobDownload(webView: WebView, url: String, fileName: String, mimeType: String) {
    installPwWebDownloadHook(webView)
    val js = """
        (function retryPwDownload(attempt) {
          if (typeof window.__notepadPwDownload === 'function') {
            window.__notepadPwDownload(
              ${org.json.JSONObject.quote(url)},
              ${org.json.JSONObject.quote(fileName)},
              ${org.json.JSONObject.quote(mimeType)}
            );
          } else if (attempt > 0) {
            setTimeout(function() { retryPwDownload(attempt - 1); }, 100);
          } else if (window.NotepadPwDownloads) {
            window.NotepadPwDownloads.recordFailure(
              ${org.json.JSONObject.quote(fileName)},
              'PW download handler did not initialize'
            );
          }
        })(20);
    """.trimIndent()
    webView.evaluateJavascript(js, null)
}
