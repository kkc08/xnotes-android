# Merge notes — Notepad (`com.zui.notes`)

This fork ships **one application id, `com.zui.notes`**, with the original app's full
feature set plus everything worth having from the two reference repositories.

## Lineage (important)

| Role | Commit | What it is |
| --- | --- | --- |
| Base of this branch | `dc5c65d` | Older fork point of xnotes, **no** Zenith/Hourly Calendar/PW tab |
| **The original app** | `7b40f29` (`v0.9.16-notepad-lite`, `Notepad Lite (com.zui.notes) v0.9.16` release) | The real app: `com.zui.notes`, v0.9.16 / versionCode 77 |
| Feature source A | `inviswizard/xnotes-modified` @ `7105272` | AI assistant work (web search, image paste, process timeline) |
| Feature source B | `HrM322/Nitepad` @ `8f7cd19` | CI, signing, tests, docs, fastlane metadata |

The first attempt at this merge (release `v2.0.0`) was built on `dc5c65d` instead of on
the original app. It compiled and shipped, but it silently **dropped** the features that
only exist in the `7b40f29` lineage: the Zenith planner, the Hourly Calendar module (and
its default landing page), the PW browser tab and its download hooks, plus the bigger
background download manager and importer. That is what this rebuild fixes.

**This tree is now `7b40f29` + the missing upstream work**, not a re-merge from the old
fork point.

## What came from where

### From the original app (`7b40f29`) — restored in full

- `com/zenith/study/*` — Zenith planner (screen, theme, database, models, policy, reminders, backup)
- `feature-hourly/` Gradle module — Hourly Calendar (Room DB, repository, view model, plan-vs-reality, trends, UI)
- `PwVideoPlayerHook.kt`, `PwWebDownloadHook.kt` — PW tab playback + download interception
- `BackgroundDownloadManager` (1545 lines) and `RepoImportPane` (1353 lines) — parallel downloads, import manager, PW/Web/GitHub tabs
- `NewPipeVideoPlayerPane.kt`, `YouTubeStreamResolver.kt`, `DashManifestParser.kt`, `HlsPlaylistParser.kt`, `InAppFilePicker.kt`, `CameraCaptureActivity.kt`, `ImageCutBoard.kt`
- `BackstageView.{ZENITH, HOURLY_CALENDAR}` and the sidebar entries for both
- `EditorActivity` default landing view = **Hourly Calendar** (`BackstageView.HOURLY_CALENDAR`)
- ExamSIDE (`ExamSidePane`, `ExamSideUrl`) and mock tests (`ui/mock/*`, 12 files)
- Spotify companion pane (`SpotifyPane`, `SpotifySession`, `SpotifyUrl`, `SpotifyMediaBridge`)
- Rhino/NewPipe ProGuard rules needed by release (R8) builds

### From `inviswizard/xnotes-modified` — the new AI updates

Replaced with upstream head (`7105272`), which is v0.9.15 + v0.9.16 AI work:

- `AiChatController` — queue, background persistence, `shouldHandleRequest`, process steps, image retention across regenerate/edit
- `AiAssistantSheet` — Prism-style welcome, step-by-step process timeline, live context viewer, edit/resubmit
- `WebSearchClient` *(new file)* — SearXNG/self-hosted web search for answers
- `ImageClipboard` *(new file)* — copy/paste images into a chat
- `AiCameraOverlay`, `AiCropOverlay`, `NvidiaAiClient`, `NvidiaSseParser` (+ `NvidiaSseParserTest`)
- One call-site fix: `AiAssistantSheet(...)` no longer takes `editor =`.

### From `HrM322/Nitepad` — infrastructure

- `.github/workflows/android-release.yml` (rewritten for a single package)
- `tools/verify-apk.sh`, `tools/test-exam-isolation.mjs`, `tools/README.md`
- `app/signing/dev-public.p12` (public dev key) + `keystore.properties.example`
- `app/src/test/...` — `MockExamTest`, `ExamSideUrlTest`, `SpotifyUrlTest`, `ExternalLinksTest`, `QuickSearchTest`, `IncomingNoteIntentTest`
- `docs/{architecture,building,examside,mock-tests,spotify}.md`, issue templates, `CHANGELOG.md`, `SECURITY.md`, fastlane changelogs

## Deliberately not shipped

- **Study Tube tab** — removed by request. `StudyTubePane.kt` and the `STUDY_TUBE`
  enum/chip are gone; the importer now has `GITHUB, WEB, PW, VIDEO_PLAYER, DOWNLOADS`.
  Everything that pane hosted is unaffected: PW playback/downloads, the in-app video
  player and Downloads all still work.
- **Extra brand flavours** — `nitepad` (`com.nitepad`) and `notepad`
  (`com.nitepad.notepad`) are gone. Only `com.zui.notes` is built, with no
  Spotify/no-Spotify split: Spotify is always on.

## Build

```bash
./gradlew :app:testDebugUnitTest :feature-hourly:testDebugUnitTest
./gradlew :app:assembleRelease -PusePublicSigning=true   # CI: signed with the public dev key
./gradlew :app:assembleRelease                           # F-Droid: unsigned, reproducible
```

Output: `app/build/outputs/apk/release/app-release.apk` — universal, `arm64-v8a` +
`armeabi-v7a`, package `com.zui.notes`, label `Notepad`.

## Build verification

| Field | Value |
| --- | --- |
| Run | [`52711704966`](https://github.com/kkc08/xnotes-android/actions/runs/52711704966) — `completed / success` |
| Workflow | `.github/workflows/android-release.yml` (single app, single job) |
| Unit tests | `:app:testDebugUnitTest` + `:feature-hourly:testDebugUnitTest` — green |
| Release build | `:app:assembleRelease -PusePublicSigning=true` — green (R8 + native CMake) |
| Artifact | `Notepad-2.1.0-com.zui.notes.apk` — 33 781 294 B (32.2 MB) |

`tools/verify-apk.sh` output for the shipped APK:

```
VERIFIED Notepad-2.1.0-com.zui.notes.apk | 32.2 MB (33781294 B) | pkg=com.zui.notes |
v=2.1.0 (90) | label=Notepad | sdk=26..36 | abis=arm64-v8a,armeabi-v7a |
signed(v2+v3 sha256=4297ebd20ea9...) | elf=OK(3 64-bit .so >=16KB) | prof=yes | zipalign=ok
```

The certificate fingerprint is the same public dev key as the earlier
`com.zui.notes` builds, so this APK installs **over** them without uninstalling.

### Superseded

`v2.0.0` (24 APKs, three package ids, missing the Zenith/Hourly/PW/download work) has
been withdrawn. `v2.1.0` is the only supported build.

## v2.1.1 — every feature from both repositories

`v2.1.0` still had three panels that could not be opened: `ExamSidePane`, `MockExamPane`
and `SpotifyPane` existed as code but nothing constructed their sessions and
`BackstageView` had no entry for them. They are now wired, and the remaining Nitepad
work is merged in.

| Feature | Source | Status in v2.1.1 |
| --- | --- | --- |
| Zenith planner | original app | present, sidebar + rail entry |
| Hourly Calendar (default landing screen) | original app | present, `EditorActivity.kt` default view |
| PW tab + `PwWebDownloadHook`/`PwVideoPlayerHook` | original app | present in the importer (`GITHUB, WEB, PW, VIDEO_PLAYER, DOWNLOADS`) |
| Background downloads / import manager | original app | present (`BackgroundDownloadManager`, 1545 lines) |
| NewPipe video player, DASH/HLS parsers | original app | present |
| AI: web search, image clipboard, process timeline, edit & resubmit, background persistence | xnotes-modified head | present |
| ExamSIDE | Nitepad | **newly wired** — sidebar/rail entry, `ExamSidePane` |
| Mock tests | Nitepad | **newly wired** — sidebar/rail entry, exam pauses when you leave it |
| Spotify pane | Nitepad | **newly wired** — sidebar/rail entry, playback survives view changes |
| Set as default notes app (Android 14 role) | Nitepad | present in Preferences |
| Link detection while typing, Open link, Quick Search on selection | Nitepad | present on the flow, PDF and canvas selection bars |
| Glass shadow fix | Nitepad | present |
| Study Tube tab | — | intentionally absent |

Build: run [`52718363167`](https://github.com/kkc08/xnotes-android/actions/runs/52718363167) —
tests, release build and APK verification all green; `Notepad-2.1.1-com.zui.notes.apk`
(34 137 066 B, package `com.zui.notes`, label Notepad, 2.1.1/91, signed v2+v3 with the
same public dev key).

## v2.1.2 — the music pane is YouTube Music

The Nitepad music pane was Spotify's web player. Spotify's own sign-in can no longer be
completed inside a WebView (it hands off to a browser/app), so the pane is now
**music.youtube.com**, signed in with a Google account through a pane that presents itself
as an ordinary Chrome browser.

| Area | v2.1.1 | v2.1.2 |
| --- | --- | --- |
| Player | `open.spotify.com` web player | `music.youtube.com` |
| Login | `accounts.spotify.com` (never completes in a WebView) | `accounts.google.com/ServiceLogin?continue=…music.youtube.com` |
| Auth hosts kept in-pane | Apple, Facebook, Google | Google only: `accounts/google|youtube`, `consent.*`, `myaccount`, `*.gstatic.com`, `*.googleapis.com`, `*.google.co.in` |
| Session detected by | `sp_dc` cookie | `SAPISID` / `__Secure-3PSID` / `SID` on `.google.com` + `music.youtube.com` |
| Protected media (EME) grant | `*.spotify.com` | `*.youtube.com`, `*.googlevideo.com`, `*.google.com` |
| Desktop UA | strips `; wv`, `Version/4.0` | same, plus it is what makes Google accept the sign-in |
| Player DOM hooks | Spotify `data-testid` selectors | `ytmusic-player-bar` title/byline/time-info, `#play-pause-button`, prev/next |
| Strings, icon, notification | Spotify copy/logo | YouTube Music copy, new ring+play icon, `ic_notification_youtube_music` |

**Navigation stays locked.** The pane still has no address bar and no search field: the
only inputs are the page's own links plus the pane's back / forward / reload / home menu.
`SpotifyUrl.classifyNavigation` blocks every non-HTTP(S) scheme (`intent:`, `youtube://`,
`javascript:`, `data:`, `file:`) and sends any non-YouTube/Google main-frame link to the
system browser instead of navigating the pane, so it cannot be used as a general browser.
The music search box that YouTube Music itself renders is part of the site and only finds
music.

Sign-in support in the embedded browser: desktop Chrome UA without the WebView markers,
`setAcceptThirdPartyCookies(true)` on the pane and its popup, `setSupportMultipleWindows`
+ `onCreateWindow` for Google's popup flow, `databaseEnabled`, autoplay allowed, and
`PermissionRequest` granting `RESOURCE_PROTECTED_MEDIA_ID` to YouTube/Google origins only.

The Kotlin unit tests in `app/src/test/java/com/xnotes/ui/SpotifyUrlTest.kt` were rewritten
for the new host set, cookie names, titles and viewport maths.

Build: run [`52729661054`](https://github.com/kkc08/xnotes-android/actions/runs/52729661054) —
unit tests (app + `feature-hourly`), release build and APK verification all green;
`Notepad-2.1.2-com.zui.notes.apk` (34 139 174 B, package `com.zui.notes`, label Notepad,
2.1.2/92, signed v2+v3 with the same public dev key, `zipalign=ok`).

**Navigation lock, as inspected in the shipped source:** `SpotifyPane.kt` and
`SpotifySession.kt` contain no `TextField`, `BasicTextField`, address bar or URL input at
all (`grep` returns nothing). The pane's only controls are back, forward, reload, home and
the overflow menu (home, web player root, account, background playback, desktop/mobile
site, open in browser, copy link, sign out, stop & close). Every in-page navigation is
routed through `SpotifyUrl.classifyNavigation`, which blocks non-HTTP(S) schemes and hands
non-YouTube/Google main-frame URLs to the system browser instead of the pane.

## v2.1.3 — Google sign-in accepted, no forced desktop layout

Two reports, one cause each.

**"This browser or app may not be secure."** `v2.1.2` presented a cleaned *desktop Chrome* UA.
Google refuses two things in that area: a UA carrying the WebView markers (`; wv`,
`Version/4.0`), and a UA that claims to be plain Chrome but fails Google's strict Chrome
fingerprint check — which an embedded engine always does, and which lands the request on
`accounts.google.com/v3/signin/rejected`. The pane now presents a browser Google already
trusts on the same engine: **Microsoft Edge for Android** (`… Chrome/<device version> Mobile
Safari/537.36 EdgA/<major>.0.2903.87`), the documented workaround for Google sign-in inside
an Android WebView. It keeps the device WebView's real Chromium version, so no UA ever claims
an engine the device cannot run.

**"Half of the YouTube Music home screen is a black screen."** The fake desktop UA made
YouTube Music serve its *desktop* web home — the one with a known blank/black content area —
and the pane then rewrote that page's viewport meta to `width=1000` scaled down to the pane
width. On a phone-width pane the result is a rendered sliver plus a large unrendered area.
Fixed by removing the desktop path entirely:

| Removed | Why |
| --- | --- |
| Desktop Chrome UA | Google rejects it; YouTube Music then serves the broken desktop home |
| `toggleDesktopMode` + the menu's Desktop/Mobile site entry | Only existed to switch that UA |
| `updateViewportWidth` / `applySplitViewport` / `splitViewportSpec` / `SpotifyViewportSpec` / `DESKTOP_FIT_*` | Rewrote the site's viewport meta and CSS after load — the black, unrendered half |
| `loadWithOverviewMode = true` | Zoomed the whole page out instead of rendering it at pane width |

The pane now renders YouTube Music's normal mobile layout at device width. The sign-in popup
keeps the same UA and gains `databaseEnabled` + autoplay, matching the main pane.

Unchanged: no address bar, no search field, `classifyNavigation` still blocks non-HTTP(S)
schemes and externalises non-YouTube/Google main-frame links.

Build: run [`52734037583`](https://github.com/kkc08/xnotes-android/actions/runs/52734037583) —
unit tests, release build and APK verification green; `Notepad-2.1.3-com.zui.notes.apk`
(34 136 630 B, package `com.zui.notes`, 2.1.3/93, signed v2+v3 with the same public dev key,
`zipalign=ok`).

## v2.1.4 — the pane stops contradicting itself

`v2.1.3` spoofed the `User-Agent` header only. `WebSettings.setUserAgentString` does **not** touch
User-Agent Client Hints, so every request still carried `Sec-CH-UA: "Android WebView";…` next to a
UA claiming a normal browser — the exact contradiction Google's account flow refuses. Android
WebView also appends `X-Requested-With: com.zui.notes` (the embedding app's package) to every
request, which no browser does.

What this build changes, mapped to `docs/google-signin-100-reasons.md`:

| # | Item | Fix |
| --- | --- | --- |
| 1, 2, 5, 6, 8 | hints name "Android WebView"; UA/hint mismatch | `MusicBrowserIdentity` sets `WebSettingsCompat.setUserAgentMetadata` (brands `Microsoft Edge` / `Chromium` / GREASE, full version, platform, model, mobile) so UA, hints and `navigator.userAgentData` agree |
| 3, 4, 19 | `X-Requested-With: <package>` | `setRequestedWithHeaderOriginAllowList(settings, emptySet())` on the pane and its popup, re-asserted on every page start |
| 21, 22, 48 | a Google/IdP/captcha host leaving the pane mid-flow | new `SpotifyUrl.classifyAuthNavigation`: while a sign-in runs, every HTTP(S) hop stays in-page; the flow ends and the locked-down policy returns the moment the player loads |
| 23 | `UpgradeHttps` re-issued redirects and dropped `Set-Cookie` | only upgrade user-gesture-initiated loads (`request.hasGesture()`), never redirect targets |
| 26, 27, 28 | popup loses the callback | a popup that lands on a YouTube Music page hands its navigation to the pane instead of being closed |
| 29, 30, 31 | cookie flush / popup storage | flush at every auth transition; popup keeps third-party cookies, DOM storage, database, autoplay |
| 32 | zoom controls swallowed the first tap | `builtInZoomControls = false` |
| 33 | a blocked host looked like "no internet" | the error overlay now shows the failing URL |
| 34 | renderer restart during sign-in showed a crash | auto-recover without an error overlay while a flow is active |
| 35 | 2 s auth poll flipped the pane to "signed out" mid-flow | the poll is skipped on Google's own pages |
| 68 | half-cleared jar from an earlier attempt | a fresh sign-in starts from a clean Google/YouTube cookie set |
| 75, 76 | narrow cookie detection / YouTube property not attached | detection covers `SIDCC`, `LSID`, `__Secure-*PSIDTS`, `LOGIN_INFO`; signing in lands back on the player so YouTube mints `LOGIN_INFO` |
| — | silent failure | `/signin/rejected` now raises a plain-language banner with the remedy instead of a page that looks broken |

Not code-fixable, by their nature: the 👤 items (WebView version, VPN/IP, account policy, Advanced
Protection, passkey-only 2FA) and the 🔒 items (BotGuard, Google's embedded-browser policy, no cookie
transfer from Chrome/Custom Tabs).

Build: run [`52739391241`](https://github.com/kkc08/xnotes-android/actions/runs/52739391241) —
unit tests, release build and APK verification green; `Notepad-2.1.4-com.zui.notes.apk`
(34 139 082 B, package `com.zui.notes`, 2.1.4/94, signed v2+v3 with the same public dev key,
`zipalign=ok`). One compile fix was needed en route: `UserAgentMetadata.BrandVersion.Builder`
exposes `setMajorVersion`, not `setVersion`.

## v2.1.5 — sign in from the system browser, bridge the session in

`v2.1.4` fixed every signal the app controls and Google still refuses, which is consistent with
the BotGuard/policy layer (`docs/google-signin-100-reasons.md`, items 37, 87). Signing in *in a real
browser* always works — so that is now the primary path.

What Android will not do: share cookies between apps. Chrome's Google session lives in
`com.android.chrome`'s cookie store, and no API lets this app read or reuse it, so the login cannot
carry over by itself (that is item 88, and it is why "sign in via Chrome" was never a fix). The only
bridge is to copy the cookie values over, which this build now supports:

| Piece | Where |
| --- | --- |
| Sign-in pill opens Google's sign-in in the real browser | `SpotifyPane.signInWithBrowser` |
| Returning-user card explaining the cookie wall + offering the bridge | `session.pendingExternalLogin`, `SpotifyPane` |
| Paste box (`⋮ → Import browser session…`) | `SpotifyImportOverlay` |
| Planting the cookies into this app's own jar | `SpotifySession.importSessionCookies` |
| Parser for header/line/`document.cookie` input | `SpotifyUrl.parseCookieExport` (+ unit test) |

Details that matter: `__Host-` cookies are planted without a `Domain` attribute (the prefix forbids
one), everything else goes to both the exact host and the parent domain for `music.youtube.com`,
`www.youtube.com`, `youtube.com`, `accounts.google.com` and `google.com`; the jar is flushed and the
player reloaded immediately. Values go straight into `CookieManager` and are never logged, stored or
uploaded. In-app sign-in stays as `⋮ → Sign in inside the app`.

Limitation worth stating: `SID`, `HSID`, `SAPISID` and the `__Secure-*` cookies are HttpOnly, so
`document.cookie` on a phone will not show them — the export has to come from a desktop browser's
DevTools or a cookie-export extension.

Build: run [`52743885829`](https://github.com/kkc08/xnotes-android/actions/runs/52743885829) —
tests, release build and verification green; `Notepad-2.1.5-com.zui.notes.apk` (34 146 730 B,
2.1.5/95, signed v2+v3 with the same public dev key, `zipalign=ok`).

## v2.1.6 — music tab removed, Study Tube restored with music videos

Two changes, both of them "restore the honest shape of the app".

**1. The music tab is gone.** Every piece of the Spotify / YouTube Music pane was deleted rather
than hidden: `SpotifyPane`, `SpotifySession`, `SpotifyUrl`, `MusicBrowserIdentity`,
`SpotifyPlaybackService`, the two notification icons, the `BackstageView.SPOTIFY` destination and
both nav entries, the activity-scoped session in `EditorActivity`, the manifest service and the
`FOREGROUND_SERVICE_MEDIA_PLAYBACK` comment that existed only for it, the `SpotifyMediaBridge`
proguard keep, the `XnotesIcons.spotify` / `youtubeMusic` glyphs, the 40 `spotify_*` strings and
`SpotifyUrlTest`. `grep -ri spotify app/src` now only finds unrelated URLs in `LinkFinderTest`.

**2. Study Tube is back, ported from the current `inviswizard/xnotes-modified` (`7105272`).**
`ui/StudyTubePane.kt` (1 029 lines) is that file verbatim except for the music work below; the tab
is wired into **our** `RepoImportPane` (not a wholesale overwrite), so the tab row is now
`GitHub · Pull from Web · Study Tube · PW · Downloads` and the existing PW/VIDEO_PLAYER tabs are
untouched. Two names had to be renamed because they collide at package scope with
`NewPipeVideoPlayerPane.kt`: `PLAYBACK_SPEEDS` → `STUDY_PLAYBACK_SPEEDS`, `formatDuration` →
`studyFormatDuration`.

**3. Music videos on Study Tube.** The blocker was never the player — it was the Study Gate prompt
("is this educational? … reply YES or NO"), which correctly says NO to a song. Changes:

| Piece | Behaviour |
| --- | --- |
| `musicAllowed` (`rememberSaveable`, default **on**) | Gate prompt becomes "…educational material **OR a music video / song / instrumental**?" |
| `Music: On` chip in the gate bar | Tap to switch to study-only; the prompt reverts to the strict version and the label dims to `Music: Off` |
| Empty-state chips | Adds `Lofi study mix`, `Instrumental`, `Hindi songs` while music is on |
| Placeholder | "Search lectures or music (Physics, JEE, lofi, songs…)" while music is on |

The gate is *not* disabled: with a key configured every tap is still classified, and off-task content
is still blocked with `Blocked distraction · …`. Without an API key the reference implementation
auto-approves, which is also how Study Tube behaves here (unchanged from XM).

**4. Search hardening (music searches are wider than lecture searches).** Results are de-duplicated
by `videoId` before entering the `LazyColumn` (a duplicate key would crash the list), and condensed
`compactVideoRenderer` rows — the shape YouTube returns for many music shelves — are parsed with
their `simpleText` fields instead of being dropped.

Stream extraction is unchanged from XM: `ANDROID_VR 1.60.19` → `IOS 20.03.02` → `ANDROID 20.03.35`,
highest progressive MP4, else `hlsManifestUrl` (Android `MediaPlayer` plays HLS, so the fallback is
real). Player is still `MediaPlayer` + `SurfaceView`: FIT/FILL/ZOOM, 0.5×–2× speed, double-tap
seek ±10 s, brightness/volume drags, lock, loop, and the true immersive landscape fullscreen dialog.
