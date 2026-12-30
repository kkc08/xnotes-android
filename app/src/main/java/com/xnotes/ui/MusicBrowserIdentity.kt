package com.xnotes.ui

import android.os.Build
import android.webkit.WebView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/**
 * Gives the music pane one *consistent* browser identity.
 *
 * Sites that fingerprint the client do not only read the `User-Agent` header:
 *
 *  - `WebSettings.setUserAgentString` leaves the User-Agent **Client Hints** untouched, so the
 *    request keeps `Sec-CH-UA: "Android WebView";…` next to a UA that claims a normal browser.
 *    That contradiction is exactly what Google's account flow refuses.
 *  - Android WebView also sends `X-Requested-With: <app package>` on every request unless the
 *    allow list is emptied, which names the embedding app outright.
 *
 * Both are fixed here, and the hint brand list is made to match the UA this pane sends
 * ([SpotifyUrl.BROWSER_BRAND]), so the header, the hints and `navigator.userAgentData` agree.
 * Everything is guarded by `WebViewFeature` support checks, so older WebViews simply keep the
 * platform behaviour instead of crashing.
 */
internal object MusicBrowserIdentity {

    /** Sets the pane UA and aligns the client-hint brand list with it. */
    fun apply(view: WebView, defaultUserAgent: String?) {
        val version = SpotifyUrl.chromeVersion(defaultUserAgent)
        view.settings.userAgentString = SpotifyUrl.browserUserAgent(defaultUserAgent)
        applyRequestedWithPolicy(view)
        applyMetadata(view, version)
    }

    /** Re-asserts the header policy; cheap enough to repeat on every page start. */
    fun applyRequestedWithPolicy(view: WebView) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) return
        runCatching {
            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(view.settings, emptySet())
        }
    }

    private fun applyMetadata(view: WebView, version: String) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return
        runCatching {
            val major = version.substringBefore('.')
            val metadata = UserAgentMetadata.Builder()
                .setBrandVersionList(
                    listOf(
                        brand(SpotifyUrl.BROWSER_BRAND, major),
                        brand("Chromium", major),
                        // GREASE entry, the way real Chromium browsers pad the list.
                        brand("Not=A?Brand", "99"),
                    ),
                )
                .setFullVersion(version)
                .setPlatform("Android")
                .setPlatformVersion(Build.VERSION.RELEASE.orEmpty())
                .setModel(Build.MODEL.orEmpty())
                .setMobile(true)
                .build()
            WebSettingsCompat.setUserAgentMetadata(view.settings, metadata)
        }
    }

    private fun brand(name: String, majorVersion: String): UserAgentMetadata.BrandVersion =
        UserAgentMetadata.BrandVersion.Builder()
            .setBrand(name)
            .setMajorVersion(majorVersion)
            .build()
}
