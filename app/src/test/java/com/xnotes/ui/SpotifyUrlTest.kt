package com.xnotes.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyUrlTest {

    @Test
    fun browseAndAuthHostsMatchExpectedBoundaries() {
        assertTrue(SpotifyUrl.isBrowseHost("open.spotify.com"))
        assertTrue(SpotifyUrl.isBrowseHost("accounts.spotify.com"))
        assertTrue(SpotifyUrl.isBrowseHost("challenge.spotify.com"))
        assertTrue(SpotifyUrl.isBrowseHost("spotify.com"))
        assertTrue(SpotifyUrl.isBrowseHost("OPEN.SPOTIFY.COM."))
        assertTrue(SpotifyUrl.isBrowseHost("spotify.link"))

        assertFalse(SpotifyUrl.isBrowseHost("notspotify.com"))
        assertFalse(SpotifyUrl.isBrowseHost("spotify.com.evil.example"))
        assertFalse(SpotifyUrl.isBrowseHost("sub.spotify.link"))
        assertFalse(SpotifyUrl.isBrowseHost("accounts.google.com"))
        assertFalse(SpotifyUrl.isBrowseHost("play.google.com"))
        assertFalse(SpotifyUrl.isBrowseHost(""))
        assertFalse(SpotifyUrl.isBrowseHost(null))

        assertTrue(SpotifyUrl.isAuthHost("appleid.apple.com"))
        assertTrue(SpotifyUrl.isAuthHost("www.facebook.com"))
        assertTrue(SpotifyUrl.isAuthHost("m.facebook.com"))
        assertTrue(SpotifyUrl.isAuthHost("accounts.google.com"))
        assertFalse(SpotifyUrl.isAuthHost("evil.google.com"))
        assertFalse(SpotifyUrl.isAuthHost("appleid.apple.com.evil.example"))
        assertFalse(SpotifyUrl.isAuthHost("open.spotify.com"))

        assertTrue(SpotifyUrl.isInAppHost("open.spotify.com"))
        assertTrue(SpotifyUrl.isInAppHost("appleid.apple.com"))
        assertFalse(SpotifyUrl.isInAppHost("example.com"))

        assertTrue(SpotifyUrl.isAuthPage(SpotifyUrl.LOGIN_URL))
        assertTrue(SpotifyUrl.isAuthPage("https://appleid.apple.com/auth/authorize"))
        assertFalse(SpotifyUrl.isAuthPage(SpotifyUrl.HOME_URL))
        assertFalse(SpotifyUrl.isAuthPage(null))
    }

    @Test
    fun protectedMediaOriginRequiresHttpsSpotifyDomainOnly() {
        assertTrue(SpotifyUrl.isProtectedMediaOrigin("https://open.spotify.com"))
        assertTrue(SpotifyUrl.isProtectedMediaOrigin("https://open.spotify.com/"))
        assertTrue(SpotifyUrl.isProtectedMediaOrigin("https://play.spotify.com"))
        assertTrue(SpotifyUrl.isProtectedMediaOrigin("https://spotify.com"))

        assertFalse(SpotifyUrl.isProtectedMediaOrigin("http://open.spotify.com"))
        assertFalse(SpotifyUrl.isProtectedMediaOrigin("https://spotify.link"))
        assertFalse(SpotifyUrl.isProtectedMediaOrigin("https://accounts.google.com"))
        assertFalse(SpotifyUrl.isProtectedMediaOrigin("https://appleid.apple.com"))
        assertFalse(SpotifyUrl.isProtectedMediaOrigin("https://spotify.com.evil.example"))
        assertFalse(SpotifyUrl.isProtectedMediaOrigin("https://example.com"))
        assertFalse(SpotifyUrl.isProtectedMediaOrigin("file:///android_asset/index.html"))
        assertFalse(SpotifyUrl.isProtectedMediaOrigin(""))
        assertFalse(SpotifyUrl.isProtectedMediaOrigin(null))
    }

    @Test
    fun navigationAndPopupRouteSpotifyAuthAndExternalLinksSafely() {
        assertEquals(
            SpotifyNavigation.Allow,
            SpotifyUrl.classifyNavigation("https://open.spotify.com/section/0JQ5DAUnp4wcj0bCb3wh3S", true),
        )
        assertEquals(
            SpotifyNavigation.Allow,
            SpotifyUrl.classifyNavigation("https://accounts.spotify.com/en/login", true),
        )
        assertEquals(
            SpotifyNavigation.Allow,
            SpotifyUrl.classifyPopupNavigation("https://appleid.apple.com/auth/authorize?client_id=test"),
        )
        assertEquals(
            SpotifyNavigation.Allow,
            SpotifyUrl.classifyPopupNavigation("https://m.facebook.com/login.php"),
        )
        assertEquals(
            SpotifyNavigation.Allow,
            SpotifyUrl.classifyPopupNavigation("https://accounts.google.com/o/oauth2/v2/auth"),
        )
        assertEquals(
            SpotifyNavigation.UpgradeHttps("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M"),
            SpotifyUrl.classifyNavigation("http://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M", true),
        )
        assertEquals(
            SpotifyNavigation.UpgradeHttps("https://accounts.spotify.com/en/login"),
            SpotifyUrl.classifyPopupNavigation("http://accounts.spotify.com/en/login"),
        )
        assertEquals(
            SpotifyNavigation.OpenExternal("https://play.google.com/store/apps/details?id=com.spotify.music"),
            SpotifyUrl.classifyNavigation("https://play.google.com/store/apps/details?id=com.spotify.music", true),
        )
        assertEquals(
            SpotifyNavigation.OpenExternal("https://example.com/phish"),
            SpotifyUrl.classifyPopupNavigation("https://example.com/phish"),
        )
        assertEquals(
            SpotifyNavigation.Allow,
            SpotifyUrl.classifyNavigation("https://www.google.com/recaptcha/api2/anchor", isForMainFrame = false),
        )
        assertEquals(SpotifyNavigation.Block, SpotifyUrl.classifyNavigation("spotify:section:0JQ5DAUnp4wcj0bCb3wh3S", true))
        assertEquals(SpotifyNavigation.Block, SpotifyUrl.classifyNavigation("intent://open.spotify.com/#Intent;end", true))
        assertEquals(SpotifyNavigation.Block, SpotifyUrl.classifyPopupNavigation("javascript:alert(1)"))
        assertEquals(SpotifyNavigation.Block, SpotifyUrl.classifyNavigation("file:///etc/hosts", true))
        assertEquals(SpotifyNavigation.Block, SpotifyUrl.classifyNavigation("https://", true))
    }

    @Test
    fun userAgentsStripEmbeddedWebViewMarkersAndReuseChromeVersion() {
        val androidWv = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP2A.240805.005; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/128.0.6613.88 Mobile Safari/537.36"
        val desktop = SpotifyUrl.desktopUserAgent(androidWv)
        assertEquals(
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.6613.88 Safari/537.36",
            desktop,
        )
        assertFalse(desktop.contains("Mobile"))
        assertFalse(desktop.contains("; wv"))
        assertFalse(desktop.contains("Android"))

        val mobile = SpotifyUrl.mobileUserAgent(androidWv)!!
        assertEquals(
            "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP2A.240805.005) " +
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.6613.88 Mobile Safari/537.36",
            mobile,
        )
        assertFalse(mobile.contains("wv"))
        assertFalse(mobile.contains("Version/4.0"))
        assertTrue(mobile.contains("Chrome/128.0.6613.88"))
        assertNull(SpotifyUrl.mobileUserAgent(null))

        val fallback = SpotifyUrl.desktopUserAgent(null)
        assertTrue(fallback.contains("X11; Linux x86_64"))
        assertTrue(fallback.contains("Chrome/"))
    }

    @Test
    fun sessionCookiesCookieNamesAndNotificationText() {
        // Must scan past a non-empty accounts jar that lacks sp_dc into the open.spotify.com jar.
        assertTrue(
            SpotifyUrl.hasSessionCookie(
                "sp_tdid=abc; __cf_bm=xyz",
                "sp_t=123; sp_dc=AQD_token_value; sp_key=456",
            ),
        )
        assertFalse(SpotifyUrl.hasSessionCookie("sp_tdid=abc; sp_dc=", null, "sp_t=123"))
        assertFalse(SpotifyUrl.hasSessionCookie("other_sp_dc=secret"))

        assertEquals(
            listOf("sp_t", "sp_dc", "sp_key"),
            SpotifyUrl.extractCookieNames("sp_t=1; sp_dc=abc=def; sp_key=2; sp_dc=dup"),
        )
        assertEquals(emptyList<String>(), SpotifyUrl.extractCookieNames(null))

        assertTrue(SpotifyUrl.shouldFlushCookies("https://accounts.spotify.com/en/status"))
        assertTrue(SpotifyUrl.shouldFlushCookies("https://appleid.apple.com/auth/authorize"))
        assertFalse(SpotifyUrl.shouldFlushCookies("https://spotify.link/abc"))
        assertFalse(SpotifyUrl.shouldFlushCookies("https://example.com/"))

        assertFalse(SpotifyUrl.hasTrackTitle("Spotify – Made For You"))
        assertFalse(SpotifyUrl.hasTrackTitle("Spotify - Search"))
        assertFalse(SpotifyUrl.hasTrackTitle("Log in - Spotify"))
        assertFalse(SpotifyUrl.hasTrackTitle("Account overview - Spotify"))
        assertFalse(SpotifyUrl.hasTrackTitle("https://open.spotify.com/"))
        assertTrue(SpotifyUrl.hasTrackTitle("Lofi Beats • Study Mix"))
        assertEquals(
            "Spotify" to "Playing in background",
            SpotifyUrl.notificationText("Spotify – Web Player: Music for everyone", "Spotify", "Playing in background", "Nitepad · Spotify"),
        )
        assertEquals(
            "Spotify" to "Playing in background",
            SpotifyUrl.notificationText("Spotify – Made For You", "Spotify", "Playing in background", "Nitepad · Spotify"),
        )
        assertEquals(
            "Lofi Beats • Study Mix" to "Nitepad · Spotify",
            SpotifyUrl.notificationText("Lofi Beats • Study Mix", "Spotify", "Playing in background", "Nitepad · Spotify"),
        )
    }

    @Test
    fun splitViewportSpecScalesOnlyDesktopWebPlayerInNarrowPanes() {
        assertTrue(SpotifyUrl.isWebPlayerUrl("https://open.spotify.com/"))
        assertTrue(SpotifyUrl.isWebPlayerUrl("https://open.spotify.com/playlist/123"))
        assertFalse(SpotifyUrl.isWebPlayerUrl("http://open.spotify.com/"))
        assertFalse(SpotifyUrl.isWebPlayerUrl("https://accounts.spotify.com/en/login"))
        assertFalse(SpotifyUrl.isWebPlayerUrl("https://accounts.google.com/"))
        assertFalse(SpotifyUrl.isWebPlayerUrl(null))

        val narrow = SpotifyUrl.splitViewportSpec("https://open.spotify.com/playlist/1", desktopMode = true, paneWidthDp = 430)!!
        assertEquals(SpotifyUrl.DESKTOP_FIT_WIDTH_DP, narrow.widthPx)
        assertEquals(0.5f, narrow.initialScale, 0.001f)
        assertTrue(narrow.metaContent.contains("width=860"))
        assertTrue(narrow.metaContent.contains("initial-scale=0.5000"))

        val ultraNarrow = SpotifyUrl.splitViewportSpec("https://open.spotify.com/", desktopMode = true, paneWidthDp = 180)!!
        assertEquals(SpotifyUrl.DESKTOP_FIT_MIN_SCALE, ultraNarrow.initialScale, 0.0001f)

        assertNull(SpotifyUrl.splitViewportSpec("https://open.spotify.com/", desktopMode = true, paneWidthDp = 860))
        assertNull(SpotifyUrl.splitViewportSpec("https://open.spotify.com/", desktopMode = true, paneWidthDp = 1100))
        assertNull(SpotifyUrl.splitViewportSpec("https://open.spotify.com/", desktopMode = false, paneWidthDp = 420))
        assertNull(SpotifyUrl.splitViewportSpec("https://open.spotify.com/", desktopMode = true, paneWidthDp = 0))
        assertNull(SpotifyUrl.splitViewportSpec("https://accounts.spotify.com/en/login", desktopMode = true, paneWidthDp = 420))
    }

    @Test
    fun parseTrackMetadataPrefersStructuredFieldsAndSplitsTitle() {
        val structured = SpotifyUrl.parseTrackMetadata(
            rawTitle = "Ignored • Artist",
            metaTitle = "  Nightcall\n",
            metaArtist = "Kavinsky",
            metaAlbum = "OutRun",
            fallbackTitle = "Spotify",
            fallbackArtist = "Nitepad · Spotify",
        )
        assertEquals(SpotifyUrl.TrackMetadata("Nightcall", "Kavinsky", "OutRun", true), structured)

        val fromTitle = SpotifyUrl.parseTrackMetadata(
            rawTitle = "Lofi Beats • Study Mix, Chillhop",
            metaTitle = "",
            metaArtist = null,
            metaAlbum = null,
            fallbackTitle = "Spotify",
            fallbackArtist = "Nitepad · Spotify",
        )
        assertEquals(SpotifyUrl.TrackMetadata("Lofi Beats", "Study Mix, Chillhop", "", true), fromTitle)

        val fromMiddleDot = SpotifyUrl.parseTrackMetadata(
            rawTitle = "Rain · Ambient",
            metaTitle = null,
            metaArtist = null,
            metaAlbum = null,
            fallbackTitle = "Spotify",
            fallbackArtist = "Nitepad · Spotify",
        )
        assertEquals(SpotifyUrl.TrackMetadata("Rain", "Ambient", "", true), fromMiddleDot)

        val generic = SpotifyUrl.parseTrackMetadata(
            rawTitle = "Spotify – Made For You",
            metaTitle = null,
            metaArtist = null,
            metaAlbum = null,
            fallbackTitle = "Spotify",
            fallbackArtist = "Nitepad · Spotify",
        )
        assertEquals(SpotifyUrl.TrackMetadata("Spotify", "Nitepad · Spotify", "", false), generic)
    }

    @Test
    fun mediaSessionAndNotificationUpdateDeduplication() {
        val meta = SpotifyUrl.TrackMetadata("Song A", "Artist A", "Album A", true)
        val playing = SpotifyUrl.MediaSnapshot(
            playing = true,
            metadata = meta,
            positionMs = 10_000L,
            durationMs = 180_000L,
        )
        assertTrue(SpotifyUrl.shouldUpdateNotification(null, playing))
        assertTrue(SpotifyUrl.shouldPushMediaSessionUpdate(null, 0L, playing, 1_000L))

        // Normal 1x progression (1s elapsed, +1.2s position) does not spam notification or MediaSession.
        val ticked = playing.copy(positionMs = 11_200L)
        assertFalse(SpotifyUrl.shouldUpdateNotification(playing, ticked))
        assertFalse(SpotifyUrl.shouldPushMediaSessionUpdate(playing, 1_000L, ticked, 2_000L))

        // Large seek (> 2.5s drift) updates MediaSession without re-posting the notification.
        val seeked = playing.copy(positionMs = 45_000L)
        assertFalse(SpotifyUrl.shouldUpdateNotification(playing, seeked))
        assertTrue(SpotifyUrl.shouldPushMediaSessionUpdate(playing, 1_000L, seeked, 2_000L))

        // Pause/play flip updates both.
        val paused = playing.copy(playing = false)
        assertTrue(SpotifyUrl.shouldUpdateNotification(playing, paused))
        assertTrue(SpotifyUrl.shouldPushMediaSessionUpdate(playing, 1_000L, paused, 2_000L))

        // Album-only change updates MediaSession without re-posting the notification.
        val albumChange = playing.copy(metadata = meta.copy(album = "Deluxe"))
        assertFalse(SpotifyUrl.shouldUpdateNotification(playing, albumChange))
        assertTrue(SpotifyUrl.shouldPushMediaSessionUpdate(playing, 1_000L, albumChange, 1_000L))
    }
}
