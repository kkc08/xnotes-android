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
          const revokedBlobUrls = new Set();
          const mediaSourceUrls = window.__xnotesCreatedMediaSources || new Set();
          let lastBlobResponse = null;
          let lastResolvedBlob = null;

          function bridgeDiagnostics(stage, href, error, blob, response) {
            let safePageUrl = '';
            try { safePageUrl = (document.location.origin + document.location.pathname).slice(0, 1000); } catch (_) {}
            return JSON.stringify({
              stage: stage,
              pageUrl: safePageUrl,
              pageOrigin: document.location.origin || '',
              pageTitle: (document.title || '').slice(0, 300),
              sourceKind: typeof href === 'string' && href.startsWith('blob:') ? 'blob' : (typeof href === 'string' && href.startsWith('data:') ? 'data' : 'unknown'),
              sourceScheme: typeof href === 'string' ? href.split(':', 1)[0] : typeof href,
              capturedBlob: typeof href === 'string' && blobByObjectUrl.has(href),
              blobType: blob && blob.type ? blob.type : '',
              blobSize: blob && Number.isFinite(blob.size) ? blob.size : 'unknown',
              revokePending: typeof href === 'string' && pendingRevokes.has(href),
              urlRevoked: typeof href === 'string' && revokedBlobUrls.has(href),
              readyState: document.readyState,
              visibilityState: document.visibilityState,
              topFrame: window.top === window,
              serviceWorkerControlled: !!(navigator.serviceWorker && navigator.serviceWorker.controller),
              cacheEntries: blobByObjectUrl.size,
              durationMs: Math.round(performance.now() - (window.__xnotesDownloadStartedAt || performance.now())),
              userAgent: (navigator.userAgent || '').slice(0, 500),
              httpStatus: response && response.status != null ? response.status : 'not applicable',
              fetchStatus: response && response.status != null ? response.status : 'no response (fetch rejected)',
              fetchResponseType: response && response.type ? response.type : '',
              failureName: error && error.name ? error.name : 'Error',
              failureMessage: String(error || 'unknown failure').slice(0, 1200)
            });
          }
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
            // Keep the bounded Blob reference cache after revocation: WebView can report the
            // anchor download asynchronously, after the page has already revoked its object URL.
            if (blobByObjectUrl.has(url)) {
              revokedBlobUrls.add(url);
              while (revokedBlobUrls.size > 48) revokedBlobUrls.delete(revokedBlobUrls.values().next().value);
            }
            mediaSourceUrls.delete(url);
            nativeRevoke(url);
          };

          function loadBlob(href) {
            if (typeof href === 'string' && href.startsWith('blob:')) {
              heldUrls.add(href);
              const captured = blobByObjectUrl.get(href);
              lastBlobResponse = null;
              // If document-start capture missed a URL (for example it was created in another
              // frame, before the hook initialized, or after the capture cache rolled over),
              // try reading the still-live Blob URL from the page before declaring it lost.
              const blobPromise = captured
                ? Promise.resolve(captured)
                : fetch(href).then(function(response) {
                    lastBlobResponse = response;
                    if (!response.ok) throw new Error('HTTP ' + response.status);
                    return response.blob();
                  });
              return blobPromise.catch(function(error) {
                throw new Error('PW temporary Blob is no longer accessible. It may have expired or been revoked before capture: ' + String(error));
              }).finally(function() {
                heldUrls.delete(href);
                if (pendingRevokes.delete(href)) {
                  if (blobByObjectUrl.has(href)) revokedBlobUrls.add(href);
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
                  throw new Error('Could not write a downloaded chunk');
                }
                return pump();
              });
            }
            return pump();
          }

          window.__notepadPwDownload = function(href, name, mime) {
            if (typeof href === 'string' && /^https?:/i.test(href)) {
              return enqueueHttp(href, name, mime);
            }
            window.__xnotesDownloadStartedAt = performance.now();
            lastBlobResponse = null;
            lastResolvedBlob = null;
            const id = api.begin(name || 'pw-download.bin', mime || 'application/octet-stream');
            if (!id) return Promise.resolve(false);
            return loadBlob(href).then(function(blob) {
              lastResolvedBlob = blob;
              if (!blob.type && mime) blob = new Blob([blob], {type: mime});
              return streamBlob(blob, name || 'pw-download.bin', id);
            }).catch(function(error) {
              api.fail(id, String(error), bridgeDiagnostics('BLOB_READ_OR_STREAM', href, error, lastResolvedBlob, lastBlobResponse));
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
              'PW download handler did not initialize',
              JSON.stringify({stage:'HOOK_INIT', pageUrl:document.location.origin + document.location.pathname, pageOrigin:document.location.origin, pageTitle:document.title, readyState:document.readyState, visibilityState:document.visibilityState, topFrame:window.top === window, userAgent:navigator.userAgent})
            );
          }
        })(20);
    """.trimIndent()
    webView.evaluateJavascript(js, null)
}
