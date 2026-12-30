package com.xnotes.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Covers the navigation policy of the built-in music pane (YouTube Music, `music.youtube.com`):
 * which hosts stay inside the pane, which sign-in hosts are trusted, which origins get the
 * protected-media grant, and how playback metadata becomes a media notification.
 */
class SpotifyUrlTest {

    @Test
    fun browseAndAuthHostsMatchExpectedBoundaries() {
        assertTrue(SpotifyUrl.isBrowseHost("music.youtube.com"))
        assertTrue(SpotifyUrl.isBrowseHost("MUSIC.YOUTUBE.COM."))
        assertTrue(SpotifyUrl.isBrowseHost("www.youtube.com"))
        assertTrue(SpotifyUrl.isBrowseHost("m.youtube.com"))
        assertTrue(SpotifyUrl.isBrowseHost("youtube.com"))
        assertTrue(SpotifyUrl.isBrowseHost("youtu.be"))

        assertFalse(SpotifyUrl.isBrowseHost("notyoutube.com"))
        assertFalse(SpotifyUrl.isBrowseHost("music.youtube.com.evil.example"))
        assertFalse(SpotifyUrl.isBrowseHost("open.spotify.com"))
        assertFalse(SpotifyUrl.isBrowseHost("accounts.google.com"))
        assertFalse(SpotifyUrl.isBrowseHost("play.google.com"))
        assertFalse(SpotifyUrl.isBrowseHost(""))
        assertFalse(SpotifyUrl.isBrowseHost(null))

        assertTrue(SpotifyUrl.isAuthHost("accounts.google.com"))
        assertTrue(SpotifyUrl.isAuthHost("accounts.youtube.com"))
        assertTrue(SpotifyUrl.isAuthHost("consent.youtube.com"))
        assertTrue(SpotifyUrl.isAuthHost("consent.google.com"))
        assertTrue(SpotifyUrl.isAuthHost("myaccount.google.com"))
        assertTrue(SpotifyUrl.isAuthHost("ssl.gstatic.com"))
        assertTrue(SpotifyUrl.isAuthHost("accounts.google.co.in"))
        assertFalse(SpotifyUrl.isAuthHost("google.com.evil.example"))
        assertFalse(SpotifyUrl.isAuthHost("notgoogle.com"))
        assertFalse(SpotifyUrl.isAuthHost("evil.example"))
        assertFalse(SpotifyUrl.isAuthHost(""))

        assertTrue(SpotifyUrl.isInAppHost("music.youtube.com"))
        assertTrue(SpotifyUrl.isInAppHost("accounts.google.com"))
        assertFalse(SpotifyUrl.isInAppHost("example.com"))

        assertTrue(SpotifyUrl.isAuthPage(SpotifyUrl.LOGIN_URL))
        assertTrue(SpotifyUrl.isAuthPage("https://accounts.google.com/o/oauth2/v2/auth?client_id=x"))
        assertTrue(SpotifyUrl.isAuthPage("https://consent.youtube.com/m?continue=x"))
        assertFalse(SpotifyUrl.isAuthPage(SpotifyUrl.HOME_URL))
        assertFalse(SpotifyUrl.isAuthPage("https://music.youtube.com/watch?v=abc"))
        assertFalse(SpotifyUrl.isAuthPage(null))
    }

    @Test
    fun protectedMediaOriginAllowsOnlyHttpsYoutubeAndGoogleDomains() {
        assertTrue(SpotifyUrl.isProtectedMediaOrigin("https://music.youtube.com"))
        assertTrue(SpotifyUrl.isProtectedMediaOrigin("https://music.youtube.com/"))
        assertTrue(SpotifyUrl.isProtectedMediaOrigin("https://www.youtube.com"))
        assertTrue(SpotifyUrl.isProtectedMediaOrigin("https://rr1---sn-abc.googlevideo.com"))
        assertTrue(SpotifyUrl.isProtectedMediaOrigin("https://accounts.google.com"))

        assertFalse(SpotifyUrl.isProtectedMediaOrigin("http://music.youtube.com"))
        assertFalse(SpotifyUrl.isProtectedMediaOrigin("https://youtu.be"))
        assertFalse(SpotifyUrl.isProtectedMediaOrigin("https://open.spotify.com"))
        assertFalse(SpotifyUrl.isProtectedMediaOrigin("https://youtube.com.evil.example"))
        assertFalse(SpotifyUrl.isProtectedMediaOrigin("https://example.com"))
        assertFalse(SpotifyUrl.isProtectedMediaOrigin("file:///android_asset/index.html"))
        assertFalse(SpotifyUrl.isProtectedMediaOrigin(""))
        assertFalse(SpotifyUrl.isProtectedMediaOrigin(null))
    }

    @Test
    fun navigationAndPopupKeepMusicAndGoogleSignInInsideThePane() {
        assertEquals(
            SpotifyNavigation.Allow,
            SpotifyUrl.classifyNavigation("https://music.youtube.com/", true),
        )
        assertEquals(
            SpotifyNavigation.Allow,
            SpotifyUrl.classifyNavigation("https://music.youtube.com/watch?v=abc&list=LM", true),
        )
        assertEquals(
            SpotifyNavigation.Allow,
            SpotifyUrl.classifyNavigation("https://accounts.google.com/ServiceLogin?continue=x", true),
        )
        assertEquals(
            SpotifyNavigation.Allow,
            SpotifyUrl.classifyPopupNavigation("https://accounts.google.com/o/oauth2/v2/auth"),
        )
        assertEquals(
            SpotifyNavigation.Allow,
            SpotifyUrl.classifyPopupNavigation("https://consent.youtube.com/m?continue=x"),
        )
        // YouTube Music deep links are ordinary YouTube pages, so they stay in the pane.
        assertEquals(
            SpotifyNavigation.Allow,
            SpotifyUrl.classifyNavigation("https://www.youtube.com/watch?v=abc", true),
        )
        assertEquals(
            SpotifyNavigation.UpgradeHttps("https://music.youtube.com/watch?v=abc"),
            SpotifyUrl.classifyNavigation("http://music.youtube.com/watch?v=abc", true),
        )
        assertEquals(
            SpotifyNavigation.UpgradeHttps("https://accounts.google.com/ServiceLogin"),
            SpotifyUrl.classifyPopupNavigation("http://accounts.google.com/ServiceLogin"),
        )
        assertEquals(
            SpotifyNavigation.OpenExternal("https://example.com/phish"),
            SpotifyUrl.classifyPopupNavigation("https://example.com/phish"),
        )
        assertEquals(
            SpotifyNavigation.Allow,
            SpotifyUrl.classifyNavigation("https://www.google.com/recaptcha/api2/anchor", isForMainFrame = false),
        )
        // The pane has no address bar and must never act as a general browser: scripts cannot open
        // app schemes, local files, or data URLs.
        assertEquals(SpotifyNavigation.Block, SpotifyUrl.classifyNavigation("youtubemusic://track/1", true))
        assertEquals(SpotifyNavigation.Block, SpotifyUrl.classifyNavigation("intent://open/#Intent;end", true))
        assertEquals(SpotifyNavigation.Block, SpotifyUrl.classifyPopupNavigation("javascript:alert(1)"))
        assertEquals(SpotifyNavigation.Block, SpotifyUrl.classifyNavigation("data:text/html,<h1>x", true))
        assertEquals(SpotifyNavigation.Block, SpotifyUrl.classifyNavigation("file:///etc/hosts", true))
        assertEquals(SpotifyNavigation.Block, SpotifyUrl.classifyNavigation("https://", true))
    }

    @Test
    fun authFlowNavigationKeepsEveryGoogleHopInsideThePane() {
        // While a sign-in is running, hosts we cannot enumerate (country domains, consent, captcha,
        // Workspace SSO) must stay in-page: leaving the pane drops the cookies Google just set.
        assertEquals(SpotifyNavigation.Allow, SpotifyUrl.classifyAuthNavigation("https://accounts.google.com/v3/signin/identifier"))
        assertEquals(SpotifyNavigation.Allow, SpotifyUrl.classifyAuthNavigation("https://consent.youtube.com/m?continue=x"))
        assertEquals(SpotifyNavigation.Allow, SpotifyUrl.classifyAuthNavigation("https://accounts.google.co.in/ServiceLogin"))
        assertEquals(SpotifyNavigation.Allow, SpotifyUrl.classifyAuthNavigation("https://acme.okta.com/app/google/sso/saml"))
        assertEquals(SpotifyNavigation.Allow, SpotifyUrl.classifyAuthNavigation("https://challenges.cloudflare.com/turnstile"))
        assertEquals(SpotifyNavigation.Allow, SpotifyUrl.classifyAuthNavigation("http://accounts.google.com/ServiceLogin"))

        // The scheme block still applies, so the pane never becomes a launcher.
        assertEquals(SpotifyNavigation.Block, SpotifyUrl.classifyAuthNavigation("intent://open/#Intent;end"))
        assertEquals(SpotifyNavigation.Block, SpotifyUrl.classifyAuthNavigation("javascript:alert(1)"))
        assertEquals(SpotifyNavigation.Block, SpotifyUrl.classifyAuthNavigation("file:///etc/hosts"))
        assertEquals(SpotifyNavigation.Block, SpotifyUrl.classifyAuthNavigation("https://"))
    }

    @Test
    fun userAgentPresentsATrustedChromiumBrowserWithoutWebViewMarkers() {
        val androidWv = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP2A.240805.005; wv) " +
            "AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/128.0.6613.88 Mobile Safari/537.36"
        val ua = SpotifyUrl.browserUserAgent(androidWv)
        assertEquals(
            "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP2A.240805.005) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/128.0.6613.88 Mobile Safari/537.36 EdgA/128.0.2903.87",
            ua,
        )
        // Google refuses every UA carrying the WebView markers, and also refuses a cleaned "Chrome"
        // impersonation; the pane therefore presents a browser Google trusts on the same engine.
        assertFalse(ua.contains("; wv"))
        assertFalse(ua.contains("Version/4.0"))
        assertFalse(ua.contains("Android WebView"))
        assertTrue(ua.contains("EdgA/128.0.2903.87"))
        assertTrue(ua.contains("Chrome/128.0.6613.88"))

        val fallback = SpotifyUrl.browserUserAgent(null)
        assertTrue(fallback.contains("Chrome/"))
        assertTrue(fallback.contains("EdgA/"))
        assertFalse(fallback.contains("; wv"))

        // The stripped mobile UA is still available on its own (used as the base of the above).
        val mobile = SpotifyUrl.mobileUserAgent(androidWv)!!
        assertFalse(mobile.contains("wv"))
        assertFalse(mobile.contains("Version/4.0"))
        assertNull(SpotifyUrl.mobileUserAgent(null))
    }

    @Test
    fun googleSessionCookiesCookieNamesAndNotificationText() {
        // The www.youtube.com jar may be populated before music.youtube.com is opened.
        assertTrue(
            SpotifyUrl.hasSessionCookie(
                "PREF=tz=Asia.Kolkata; VISITOR_INFO1_LIVE=abc",
                "SAPISID=SAPISID_token; __Secure-3PSID=sid; SID=sid1",
            ),
        )
        assertFalse(SpotifyUrl.hasSessionCookie("PREF=tz=Asia.Kolkata; SAPISID=", null, "VISITOR_INFO1_LIVE=abc"))
        assertFalse(SpotifyUrl.hasSessionCookie("XSAPISID=secret"))
        assertTrue(SpotifyUrl.hasSessionCookie("SIDCC=abc"))
        assertTrue(SpotifyUrl.hasSessionCookie("LOGIN_INFO=abc; VISITOR_INFO1_LIVE=xyz"))
        assertFalse(SpotifyUrl.hasSessionCookie("", null))

        assertEquals(
            listOf("SAPISID", "__Secure-3PSID", "SID"),
            SpotifyUrl.extractCookieNames("SAPISID=a; __Secure-3PSID=b=c; SID=d; SAPISID=dup"),
        )
        assertEquals(emptyList<String>(), SpotifyUrl.extractCookieNames(null))

        assertTrue(SpotifyUrl.shouldFlushCookies("https://music.youtube.com/"))
        assertTrue(SpotifyUrl.shouldFlushCookies("https://accounts.google.com/ServiceLogin"))
        assertFalse(SpotifyUrl.shouldFlushCookies("https://example.com/"))

        assertFalse(SpotifyUrl.hasTrackTitle("YouTube Music"))
        assertFalse(SpotifyUrl.hasTrackTitle("YouTube Music - Listen to music"))
        assertFalse(SpotifyUrl.hasTrackTitle("Sign in - Google Accounts"))
        assertFalse(SpotifyUrl.hasTrackTitle("https://music.youtube.com/"))
        assertTrue(SpotifyUrl.hasTrackTitle("Nightcall - Kavinsky - YouTube Music"))
        assertTrue(SpotifyUrl.hasTrackTitle("Lofi Beats • Study Mix"))
        assertEquals(
            "YouTube Music" to "Playing in background",
            SpotifyUrl.notificationText("YouTube Music", "YouTube Music", "Playing in background", "Nitepad · YouTube Music"),
        )
        assertEquals(
            "Nightcall - Kavinsky - YouTube Music" to "Nitepad · YouTube Music",
            SpotifyUrl.notificationText(
                "Nightcall - Kavinsky - YouTube Music",
                "YouTube Music",
                "Playing in background",
                "Nitepad · YouTube Music",
            ),
        )
    }

    @Test
    fun cookieExportParsingAcceptsHeaderLinesAndRejectsNoise() {
        val pairs = SpotifyUrl.parseCookieExport(
            "Cookie: SID=abc==; HSID=def; __Secure-3PSID=ghi\nLOGIN_INFO=jkl",
        )
        assertEquals(
            listOf(
                "SID" to "abc==",
                "HSID" to "def",
                "__Secure-3PSID" to "ghi",
                "LOGIN_INFO" to "jkl",
            ),
            pairs,
        )
        assertEquals(emptyList<Pair<String, String>>(), SpotifyUrl.parseCookieExport(null))
        assertEquals(emptyList<Pair<String, String>>(), SpotifyUrl.parseCookieExport("   "))
        assertEquals(
            emptyList<Pair<String, String>>(),
            SpotifyUrl.parseCookieExport("no-equals; =empty; bad name=1"),
        )
    }

    @Test
    fun webPlayerUrlMatchesOnlyTheMusicSite() {
        assertTrue(SpotifyUrl.isWebPlayerUrl("https://music.youtube.com/"))
        assertTrue(SpotifyUrl.isWebPlayerUrl("https://music.youtube.com/watch?v=abc"))
        assertFalse(SpotifyUrl.isWebPlayerUrl("http://music.youtube.com/"))
        assertFalse(SpotifyUrl.isWebPlayerUrl("https://www.youtube.com/watch?v=abc"))
        assertFalse(SpotifyUrl.isWebPlayerUrl("https://accounts.google.com/ServiceLogin"))
        assertFalse(SpotifyUrl.isWebPlayerUrl(null))
    }

    @Test
    fun parseTrackMetadataPrefersStructuredFieldsAndSplitsTitle() {
        val structured = SpotifyUrl.parseTrackMetadata(
            rawTitle = "Ignored • Artist",
            metaTitle = "  Nightcall\n",
            metaArtist = "Kavinsky",
            metaAlbum = "OutRun",
            fallbackTitle = "YouTube Music",
            fallbackArtist = "Nitepad · YouTube Music",
        )
        assertEquals(SpotifyUrl.TrackMetadata("Nightcall", "Kavinsky", "OutRun", true), structured)

        val fromTitle = SpotifyUrl.parseTrackMetadata(
            rawTitle = "Lofi Beats • Study Mix, Chillhop",
            metaTitle = "",
            metaArtist = null,
            metaAlbum = null,
            fallbackTitle = "YouTube Music",
            fallbackArtist = "Nitepad · YouTube Music",
        )
        assertEquals(SpotifyUrl.TrackMetadata("Lofi Beats", "Study Mix, Chillhop", "", true), fromTitle)

        val fromMiddleDot = SpotifyUrl.parseTrackMetadata(
            rawTitle = "Rain · Ambient",
            metaTitle = null,
            metaArtist = null,
            metaAlbum = null,
            fallbackTitle = "YouTube Music",
            fallbackArtist = "Nitepad · YouTube Music",
        )
        assertEquals(SpotifyUrl.TrackMetadata("Rain", "Ambient", "", true), fromMiddleDot)

        val generic = SpotifyUrl.parseTrackMetadata(
            rawTitle = "YouTube Music",
            metaTitle = null,
            metaArtist = null,
            metaAlbum = null,
            fallbackTitle = "YouTube Music",
            fallbackArtist = "Nitepad · YouTube Music",
        )
        assertEquals(SpotifyUrl.TrackMetadata("YouTube Music", "Nitepad · YouTube Music", "", false), generic)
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
