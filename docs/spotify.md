# Spotify Web Player

<p>
  <a href="https://open.spotify.com/">
    <img src="assets/spotify-banner.png" alt="Spotify" width="100%" />
  </a>
</p>

*Included in the **With Spotify** (`spotify`) edition only. In the **Without Spotify** (`nospotify`) edition, all Spotify UI entries, `SpotifyPlaybackService`, and the `FOREGROUND_SERVICE_MEDIA_PLAYBACK` / `WAKE_LOCK` permissions are stripped.*

Nitepad embeds the official Spotify Web Player (`https://open.spotify.com/section/0JQ5DAUnp4wcj0bCb3wh3S`, **Made For You**) inside a dedicated pane so you can queue study playlists, sign in to your own account, and keep audio playing while switching to ExamSIDE, switching apps, or locking the screen.

> **Credit & Disclaimer:** Full credit to [Spotify](https://open.spotify.com/) (Spotify AB) for the Spotify Web Player, streaming platform, and official Spotify logo. Nitepad is not affiliated with, endorsed by, or sponsored by Spotify AB. Spotify accounts, playlists, and streams are governed by Spotify's own terms and privacy policy, and all Spotify trademarks remain the property of Spotify AB.

## Where it lives

- **Home sidebar & rail** — **Spotify** opens the full-pane web player.
- **Home welcome strip & compact header** — quick shortcut pill / Spotify icon.
- **Editor & infinite-canvas toolbar** — pinned trailing **Spotify** toggle docks Spotify beside the open note (dragging the divider resizes the split; `⇄` swaps sides; `⤢` expands). A small green indicator dot marks the icon whenever a session is running in the background.
- **Listen beside a note** — **Note** button in the full-pane header jumps straight into a split view with your most recent or new note.
- **Lazy startup** — the `WebView` and playback service are only created the first time you open Spotify. Tapping **×** hides the pane without interrupting music; **⋮ → Stop & close** (or **Stop** on the notification) tears both down.
- **Split-screen viewport & keyboard fit** — When **Desktop site** is active and the docked pane is narrower than `860 dp`, Nitepad dynamically scales `open.spotify.com`'s `<meta name="viewport">` (clamped at `0.38×` with horizontal-scroll fallback and pinch-zoom preserved, debounced while dragging the divider) so playback controls and track lists stay reachable instead of clipping off-screen. Login/OAuth pages and **Mobile site** mode are left untouched at `1:1`. Split slots are clipped to bounds, padded above the soft keyboard (`imePadding`), and show a compact **Log in** pill when the pane is at least `380 dp` wide.

## Signing in & account management

- Tap the **Log in** pill in the full-pane header (or **⋮ → Log in** in compact view) to open `accounts.spotify.com` with a return redirect back to **Made For You**. A slim helper banner on sign-in pages reminds you about email/password and 6-digit email code options if Google blocks WebView sign-in.
- **Third-party cookies (scoped)** — `CookieManager.setAcceptThirdPartyCookies(webView, true)` is enabled **only** on the Spotify `WebView` and its sign-in popup (it remains off on ExamSIDE) so Spotify's login flow and anti-bot challenges can complete, and cookies are flushed to disk on navigation, pause, and stop.
- **Popup support** — `onCreateWindow` opens an in-app modal overlay scoped to Spotify and federated identity hosts (`appleid.apple.com`, `facebook.com`, `accounts.google.com`). Switching away briefly to copy an email code or 2FA OTP keeps the popup open; pressing **Back** dismisses it.
- **User-Agent** — **Desktop site** (default) uses a Linux Chrome UA preserving the device WebView's real Chromium version so `open.spotify.com` serves the full player instead of prompting to install the native app. **Mobile site** strips only `; wv` and `Version/4.0` from the device UA.
- **Session status & scoped sign-out** — Nitepad inspects all Spotify cookie jars (`open.spotify.com`, `accounts.spotify.com`, `spotify.com`) for a non-empty `sp_dc` cookie. When signed in, **⋮** offers **Account** (`www.spotify.com/account/overview/`) and **Sign out**. **Sign out** expires only cookies belonging to Spotify's origins and deletes `WebStorage` for `open.spotify.com` and `accounts.spotify.com`, leaving ExamSIDE cookies untouched.

### Known WebView sign-in caveats

- **Google sign-in** — Google frequently rejects OAuth inside embedded Android `WebView`s (`disallowed_useragent` / *"This browser or app may not be secure"*). If Google blocks sign-in on your device, use **email/password**, **Continue with email (6-digit code)**, **Apple**, or **Facebook** instead.
- **reCAPTCHA Enterprise** — Depending on Android System WebView version and account risk signals, `accounts.spotify.com` reCAPTCHA Enterprise can occasionally log `requestStorageAccess` denials in embedded WebViews. Updating **Android System WebView** from the Play Store or retrying with a 6-digit email code avoids most blocks.
- **Protected media (Widevine DRM)** — Playback requires a device with Android Widevine support.
- **WebView resilience** — `SpotifySession.kt` handles `onRenderProcessGone` and missing/updating Android System WebView gracefully, displaying a **Retry** / **Open in browser** overlay instead of crashing.

## Background playback

Background playback is **on by default** and can be toggled at any time via **⋮ → Background playback: On / Off**.

1. **In-app keep-alive (`SpotifyKeepAliveHost`)** — When you hide the Spotify pane or switch the companion pane to ExamSIDE, the live `WebView` is parked offscreen at its last measured size instead of destroyed.
2. **Across apps & screen off (`SpotifyPlaybackService`)** — A foreground service declared with `android:foregroundServiceType="mediaPlayback"` (`NOTIFICATION_ID = 43`, channel `spotify_playback`) starts automatically once Spotify starts playing / reports a track title or when Nitepad moves to the background outside an auth page (avoiding an idle notification before you press play). It posts a `Notification.MediaStyle` notification linked to the active `MediaSession.Token` with **Previous**, **Play / Pause**, **Next**, and **Stop** actions. On Android 13+, Nitepad asks once for `POST_NOTIFICATIONS` so the controls appear in the shade.
3. **Earbuds, headsets & wearables (`MediaSession`)** — Because Android `WebView` does not publish a system `MediaSession` automatically, `SpotifySession` manages a native `android.media.session.MediaSession` (`NitepadSpotify`, bound to `STREAM_MUSIC` without fighting WebView's internal audio focus) fed by a read-only, origin-checked JS observer (`NitepadMedia`, strictly on `https://open.spotify.com`). This routes Bluetooth earbud / wired headset media keys and smartwatch / fitness-band controls (**Play**, **Pause**, **Play/Pause**, **Next**, **Previous**, **Stop**) with track title, artist, album, and progress (works both in the foreground and in the background, even if background playback is turned off — deactivating on background stop so a paused WebView does not intercept other apps). A `BroadcastReceiver` for `ACTION_AUDIO_BECOMING_NOISY` automatically pauses playback when earbuds disconnect.
4. **Window-visibility keep-alive (`SpotifyWebView`)** — Overrides `onWindowVisibilityChanged` to report `View.VISIBLE` while `keepAliveInBackground` is true, preventing Chromium from freezing JS timers and pausing audio when backgrounded or locked. `webView.onPause()` is only called in `ON_STOP` when background playback is turned off.
5. **Conditional CPU wake lock** — `SpotifyPlaybackService` holds a non-refcounted `PARTIAL_WAKE_LOCK` (`nitepad:spotify-playback`, 4-hour timeout refreshed on track updates and actions) **only** while the service is running **and** the Activity is in the background. It is released immediately on resume or stop.

> **Battery optimization note:** Some OEM ROMs (Samsung One UI, Xiaomi HyperOS/MIUI, OnePlus OxygenOS, Realme UI) aggressively kill background WebView audio. If playback stops after a few minutes with the screen off, set **App info → Nitepad → Battery → Unrestricted**.

## URL & permission boundaries

| Origin / request | Main `WebView` | Auth popup `WebView` | `RESOURCE_PROTECTED_MEDIA_ID` |
| --- | --- | --- | --- |
| `https://spotify.com`, `https://*.spotify.com` | Allow | Allow | **Granted** (all other permissions denied) |
| `https://spotify.link` | Allow | Allow | Denied |
| Federated auth hosts (`appleid.apple.com`, `facebook.com`, `www.facebook.com`, `m.facebook.com`, `accounts.google.com`, `accounts.youtube.com`, `myaccount.google.com`) | Allow | Allow | Denied |
| `http://` on any allowed host above | Upgrade to `https://` | Upgrade to `https://` | Denied |
| Other `https://` / `http://` main-frame URLs | Open in external browser | Open in external browser & close popup | Denied |
| Non-HTTP(S) schemes (`spotify:`, `intent:`, `javascript:`, `file:`) | Block | Block & close popup | Denied |

## On-device verification checklist

Automated CI runs JVM unit tests (`SpotifyUrlTest`) and builds signed/unsigned APKs, but cannot verify live Widevine playback, interactive Spotify login, or OEM sleep behavior. On a physical Android device:

1. Open **Spotify** from Home and confirm **Made For You** loads in desktop layout.
2. Tap **Log in**, sign in with email/password or 6-digit email code (plus test switching away for the code), and confirm the **Log in** pill disappears and **Account** / **Sign out** appear in **⋮**.
3. Start playback, dock beside a note (**Note**), then switch the companion pane to **ExamSIDE** — verify music keeps playing and the toolbar Spotify icon stays highlighted.
4. Press the Android Home button and turn off the screen for 5+ minutes — verify playback continues, the notification shows the track title, and **Play / Pause**, **Next**, and **Stop** work from the shade.
5. Toggle **⋮ → Background playback: Off**, press Home, and confirm playback pauses.
6. Tap **⋮ → Sign out**, confirm Spotify returns to signed-out state, and verify your ExamSIDE session remains intact.
