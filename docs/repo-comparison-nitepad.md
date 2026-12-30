# Repo comparison: `HrM322/Nitepad` vs this repo

Scanned on 2026-12-30. Source: <https://github.com/HrM322/Nitepad> (`main`, HEAD `8f7cd19e`,
v1.9.1 / `versionCode 88`, pushed 2026-12-23).

## 0. How the two trees line up

Nitepad is **not** a GitHub fork: it is a re-upload ("Add Android source: …" commits) of
`shardulvs/xnotes-android` that has grown into a distinct app — Kotlin package still `com.xnotes`,
default package id `com.nitepad`, plus `com.nitepad.notepad` and `com.zui.notes` flavours.

Tree comparison of `main` against this repo:

| | Count |
|---|---|
| Files identical (byte-identical blobs) | 2,715 |
| Files present in both but modified | 52 |
| Files only in Nitepad | 88 |
| Files only in this repo | 32 |

So Nitepad is the same v0.9.13-era xnotes base we have, **plus ~22,560 new Kotlin lines** and a
completely reworked build/release setup.

Note the divergence is two-way: Nitepad does **not** have our GitHub PDF importer path
(`GitHubPdfImporter`, `BackgroundDownloadManager`, `DownloadService`, `DownloadStatusPill`,
`RepoImportPane`, `SplitNotePickerDialog`), the 3-tap secret menu, our CI workflow, our F-Droid
recipe, or `zenith-standalone.zip`. Everything below is what Nitepad adds that we lack.

---

## 1. ExamSIDE browser — PYQ question bank inside the app

`ui/ExamSidePane.kt` (1,037 lines) + `ui/ExamSideUrl.kt` (201) + `ExamSideUrlTest`.

* Embedded `WebView` for <https://questions.examside.com> (ExamGOAL), reachable from the Backstage
  sidebar "Study" section, Home header shortcut and the first-run welcome screen.
* One shared `ExamSideSession` (single live WebView) so page, scroll, history and cookies survive
  the jump between full-screen browsing and split-screen solving.
* **Host allowlist / routing**: `examside.com`, `examgoal.com` render in-app (HTTP upgraded to
  HTTPS); `examgoal.net` allowed only for inline assets and PDF redirects (cookies withheld);
  everything else opens in the external browser; `file:`, `content:`, `javascript:`, `intent:`,
  `data:` blocked.
* **Night invert** CSS filter (`invert(0.92) hue-rotate(180deg)`) with Chromium algorithmic
  darkening disabled to avoid double inversion, re-applied after SPA route changes; **text zoom
  70 %–150 %** with both settings persisted.
* **Solve split-screen**: dock the browser beside a note (side-by-side ≥ 680 dp, stacked on phones,
  draggable divider 25 %–70 %, swap / expand / close), with Back-button precedence (drawer →
  WebView history → close pane → Home).
* **PDF papers → notes**: intercepts `.pdf` taps on `pdf.questions.examgoal.com`, follows up to 5
  redirects manually with HTTPS + host re-validation at each hop, 64 MB cap, `%PDF` magic check,
  temp cache pruning, human-readable title derived from URL slug (`JEE Main 2026 Online 8th April
  Evening Shift (Dark)`), then lands on Home and opens the standard PDF rename/import dialog; falls
  back to the browser if validation fails.

## 2. JEE Main / JEE Advanced mock tests (the largest addition)

`ui/mock/` — 11 files, **12,000+ lines** (`MockExamSession` alone is 5,176):

| File | Lines |
|---|---|
| `MockExamSession.kt` | 5,176 |
| `MockExamRunner.kt` | 2,267 |
| `MockExamPane.kt` | 1,783 |
| `MockExamParser.kt` | 1,614 |
| `MockExamAnalysisUi.kt` | 1,349 |
| `MockExamTheme.kt` | 1,072 |
| `MockExamSecurityUi.kt` | 916 |
| `MockExamSecurity.kt` | 899 |
| `MockExamAnalytics.kt` | 811 |
| `MockExamEngine.kt` | 749 |
| `MockExamModels.kt` | 582 |
| `MockSyllabus.kt` | 351 |

* **5 official patterns** with correct marking schemes: JEE Main 2025-26 (75 Q / 300 marks /
  180 min), JEE Main 2021-24 (90 Q, attempt 75), JEE Adv 2026 P1 (48 Q) and P2 (54 Q), JEE Adv 2025
  P1 (51 Q) — including multi-correct partial marking, NAT, match-the-list and short-NAT sections.
* **Modes**: full syllabus (95 JEE Main / 79 JEE Advanced chapters), custom chapter picker grouped
  by unit with 2026 weightage tags, `Reduced`/`Deleted` markers and quick-select chips
  (all / high weightage / Class 11 / Class 12), past-paper launcher, custom question counts & timer,
  difficulty levels (Normal/Easy/Medium/Hard), PYQ year ranges, "skip already-seen" tracking
  (`filesDir/mock_tests/seen.json`), hide chapter/year metadata.
* Live question scraping from ExamSIDE: gzip streaming, `O(n)` zero-regex HTML scanner, 24 h local
  index cache, Cloudflare browser-check handling with "Verify" cookie sharing, Next.js SSR and
  `__NEXT_DATA__` payload parsing, answer-key extraction (multiple real-world key formats) with an
  offscreen WebView fallback.
* **Exam experience**: instructions screen, spoiler-free single-question reader with native KaTeX
  and `MutationObserver` re-scrubbing, **8 themes** (ExamSIDE, App, NTA CBT, Paper Sepia, Midnight
  Ink, Emerald, Amber Slate, High Contrast), authentic 5-state NTA question palette, single/multi
  option pills, virtual numeric keypad (incl. range answers), per-question timer pill, hideable main
  timer, option elimination, text-size controls, palette filters, docked **rough sheet** (note or
  canvas) in split screen, auto pause + `active.json` resume.
* **Exam Shield** integrity features: `FLAG_SECURE`, overlay hiding (`HIDE_OVERLAY_WINDOWS`),
  obscured/synthetic touch filtering, assistant screen-reading suppression
  (`onProvideAssistData`/`onProvideAssistContent`), copy/selection/shortcut locking, Quick Search
  disabled during a running exam, cadence checks with an optional 2-step human verification, and a
  tamper-evident SHA-256 hash-chained integrity report.
* **Post-exam**: three-tab review (Analysis / Answer Key / Solutions) — performance band,
  difficulty-wise accuracy, pacing, comparison vs previous mocks with trend bars, subject-wise
  priorities that raise alerts when a subject slips, per-chapter breakdown, one-tap drills,
  retry-wrong, share report as plain text (can be saved straight into a note), 40-attempt local
  history.

## 3. Spotify Web Player pane (optional edition)

`ui/SpotifyPane.kt` 726, `SpotifySession.kt` 1,518, `SpotifyUrl.kt` 398,
`platform/SpotifyPlaybackService.kt` 282, plus 5 notification/transport drawables.

* Embeds `open.spotify.com` (Made For You) full-pane or docked beside a note; the WebView is parked
  offscreen (`SpotifyKeepAliveHost`) instead of destroyed when hidden, so playback survives.
* Login flow with in-app popup WebView for federated identity hosts, third-party cookies enabled
  **only** for Spotify origins, desktop/mobile user-agent switch, scoped sign-out (expires only
  Spotify cookies and deletes its WebStorage), `sp_dc` session detection.
* **Background playback**: foreground service (`mediaPlayback`, notification id 43) with
  `Notification.MediaStyle` + Previous/Play-Pause/Next/Stop, a native `android.media.session.MediaSession`
  so Bluetooth earbuds / headsets / wearables control the WebView, `ACTION_AUDIO_BECOMING_NOISY`
  auto-pause, a conditional 4-hour `PARTIAL_WAKE_LOCK` held only while backgrounded, and a
  `POST_NOTIFICATIONS` prompt.
* Robustness: `onRenderProcessGone`, missing/updating System WebView overlays, viewport rescaling
  for narrow split panes, `imePadding`, DRM (`RESOURCE_PROTECTED_MEDIA_ID`) granted only to Spotify
  origins.
* Stripped entirely in the `nospotify` edition via a manifest overlay.

## 4. Android system integration

Manifest, `platform/AppShortcuts.kt`, `platform/QuickNoteTileService.kt`, `ui/IncomingNoteIntent.kt`,
`ui/IncomingNoteDialog.kt` (223 + 211 lines), `EditorActivity`:

* **Android 14+ Notes role**: `ACTION_CREATE_NOTE` intent filter (+ GMS `CREATE_NOTE`) with
  `showWhenLocked`/`turnScreenOn`, a keyguard-guarded **lock-screen quick note** that keeps existing
  notes hidden behind the lock screen and drops `showWhenLocked` for normal launches.
* **Quick Settings tile** ("Quick Note") that opens a pen-ready note, even over the lock screen.
* **3 dynamic launcher shortcuts**: new note, camera note, text note.
* **Share/Open handlers**: image share → new pen-ready note; plain-text share and `.txt` open →
  dialog to save as a new note (with name field) *or* append into an existing note (note picker);
  PDF/markdown import kept.
* `Preferences → Default notes app` row (checks `RoleManager.isRoleHeld` / opens the system default-apps
  screen, `MANAGE_DEFAULT_APPS_SETTINGS` query).
* **High refresh rate**: `enableHighRefreshRate()` picks the fastest matching display mode
  (90/120/144 Hz) on start.
* Clipboard images: selection/capture copy to the system clipboard as an image.

## 5. Quick Search & link handling

* `platform/QuickSearch.kt`: **Quick Search** on selected note / canvas / PDF text — resolves the
  default browser, tries `ACTION_WEB_SEARCH` on it first, then an HTTPS search URL, then the system
  handler; blocked (with a toast) while a protected mock exam is running (`QuickSearchGuard`).
  Wired into the text selection bar, text-box/label menu, `TextFormatBar` and PDF selection menu.
* `platform/ExternalLinks.kt` + `AppIcons.kt` + `core/pdf/LinkFinder.kt` (71 → 202 lines) +
  `FlowLinks.kt` (84 → 165): **bare-domain and short-link detection** with a long curated allowlist
  (`ig.me`, `wa.me`, `t.me`, `youtu.be`, `open.spotify.com`, `amzn.in`, `maps.app.goo.gl`, `t.co`,
  …) and TLD heuristics that avoid false positives on filenames, versions and sentence breaks;
  Markdown bare links; auto-linking on Enter and when a typing session ends; a floating
  **"Open in <App> · host"** chip anchored to the caret with the installed app's icon/label resolved
  off the main thread; `REQUIRE_NON_BROWSER` dispatch; `mailto:` support.

## 6. Themes, UI and performance deltas

* 4 new Material colour presets — **Nitepad** (mint/indigo, now the default), **Midnight**, **Amber**,
  **Rosewood** — with `Bubblegum` kept as a preset, plus reworked `values-night/colors.xml`.
* Liquid-Glass rendering tweaks: shadow path reuse and position/size-delta gating via
  `positionInWindow()` (fewer shader re-renders).
* Nitepad branding: logo/icon set, `NitepadBrand` header, About pane rewritten with upstream
  xnotes credit + ExamSIDE/Spotify attributions, `nickname`-style strings, edition-aware taglines.
* Smaller: tab APIs gained `onShown` callbacks, PDF text menu rework (`openPdfTextMenu` margins),
  `Editor.refreshTree()`, palette/dialog polish, renamed default theme constants.

## 7. Build, packaging, CI and docs (a full rewrite of what we have)

* **6 build variants**: brand (`nitepad` `com.nitepad`, `notepad` `com.nitepad.notepad`,
  `notepadZui` `com.zui.notes`) × edition (`spotify`, `nospotify`) with `BuildConfig.ENABLE_SPOTIFY`,
  a `src/nospotify/AndroidManifest.xml` overlay that strips the Spotify service/permissions, and
  `src/notepad/res` launcher resources.
* **Gradle properties**: `-PsplitApks=true` (per-ABI + universal APKs sharing one versionCode),
  `-PincludeArtProfile=true` (ART baseline profile opt-in, default off for F-Droid reproducibility),
  `-PusePublicSigning=true` (public `app/signing/dev-public.p12`, v2+v3 only), private
  `keystore.properties`, and a `+2,000,000,000` versionCode offset for the `zui` brand.
* New deps: `androidx.profileinstaller:1.4.1`, `org.json` 20240303 → 20260814; ProGuard rules for
  the two JS bridges + `Log.v/d` stripping; `buildConfig = true`; lint made advisory.
* **CI** (`.github/workflows/android-release.yml`): 4 jobs — unit tests + release-Kotlin compile for
  all 6 variants + merged-manifest assertions, a Node DOM test suite for the ExamSIDE isolation
  scripts (`tools/test-exam-isolation.mjs`), an advisory Android Lint job, then a 6-way build matrix
  that assembles split APKs, verifies all 24 APKs with `tools/verify-apk.sh`, writes
  `SHA256SUMS.txt` and publishes a GitHub Release on `v*` tags.
* Repo hygiene we don't have: `CHANGELOG.md` (13 releases), `SECURITY.md`, `.editorconfig`,
  `.github` issue/PR templates, `dependabot.yml`, `keystore.properties.example`, `docs/`
  (`architecture.md`, `building.md`, `examside.md`, `mock-tests.md`, `spotify.md`, banners),
  fastlane changelogs 75–88 (translated strings bumped too), `fdroid/com.nitepad.yml`.

---

## 8. What our repo has that Nitepad does not

* The whole **GitHub PDF importer / download stack**: `GitHubPdfImporter`, `BackgroundDownloadManager`,
  `DownloadService` (`dataSync` foreground service), `DownloadStatusPill`, `RepoImportPane`
  (GitHub + Pull from Web + Downloads tabs, `IIT-JEE-Materials` preset, PAT support, quick search),
  and the 3-tap secret entry point.
* `SplitNotePickerDialog` (the toolbar `+` split-screen note picker).
* Our Android APK build/release workflow, `fdroid/com.xnotes.yml`, `FUNDING.yml`, launcher mipmaps,
  store screenshots, `.ico`, and `zenith-standalone.zip`.

---

## 9. Things to weigh before merging any of it

* **Legal/ToS**: ExamSIDE scraping (questions, answer keys, paper PDFs), the Spotify Web Player in a
  WebView, and `FLAG_SECURE`/overlay blocking all carry third-party terms and store-review risk.
  Both docs pages include explicit credit/disclaimer text — keep it if you port the code.
* **Privacy claims**: Nitepad's README says "no accounts, ads, or analytics", yet the app carries
  `INTERNET`, `ACCESS_NETWORK_STATE`, a Spotify account session (cookies), and mock-test history —
  the privacy policy needs to match the shipped features.
* **New permissions/services**: `WAKE_LOCK`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`,
  `ACCESS_NETWORK_STATE`, `HIDE_OVERLAY_WINDOWS`, a second foreground service, and a media session.
* **Maintenance weight**: `MockExamSession.kt` alone is 5,176 lines tightly coupled to ExamSIDE's
  HTML; the 6-variant flavour matrix multiplies CI time and packaging complexity. Porting the chat
  surface (Backstage/Editor/Toolbar hooks) is the cheap part; the mock-test engine is the expensive
  part.
* **Divergence debt**: Nitepad dropped our GitHub importer, so a merge is not a fast-forward —
  `Backstage.kt`, `EditorActivity.kt`, `Editor.kt`, `CanvasMenus.kt`, `Toolbar.kt` and `strings.xml`
  all conflict in the same regions.
