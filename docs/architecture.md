# Architecture

Nitepad is a single-module Android app (`:app`, `applicationId = "com.nitepad"`, Kotlin package `com.xnotes`) combining a Jetpack Compose UI with an OpenGL ES 3.0 ink renderer and native C/C++ libraries for PDF rendering and syntax highlighting.

## Repository layout

| Path | Purpose |
| --- | --- |
| `app/src/main/java/com/xnotes/` | Kotlin source (UI, document model, rendering, storage, platform services) |
| `app/src/nospotify/` | Manifest overlay that removes Spotify service and permissions in the `nospotify` flavor |
| `app/src/main/cpp/` | Vendored PDFium and Tree-sitter sources + JNI bindings (`libxnotespdf`, `libxnotests`) |
| `app/src/main/res/` | Android resources, themes, notification icons, and localized strings (`Nitepad`) |
| `app/src/main/assets/` | Bundled fonts (Inter, JetBrains Mono, Fira, etc.), templates, 10 bundled covers, and third-party licenses |
| `app/src/test/java/com/xnotes/` | JVM JUnit 4 unit tests (`ExamSideUrlTest`, `SpotifyUrlTest`, `MockExamTest`, `IncomingNoteIntentTest`, `SettingsTest`) |
| `app/signing/` | Public fallback keystore (`dev-public.p12`) and signing key docs |
| `docs/` | Guides (`building.md`, `examside.md`, `mock-tests.md`, `spotify.md`, `architecture.md`), logos, and real screenshots |
| `fastlane/` | Play Store / F-Droid Fastlane metadata, changelogs, and store graphics |
| `fdroid/` | F-Droid build recipe (`com.nitepad.yml`) |
| `tools/` | `verify-apk.sh` APK verifier and PDFium sync scripts/patches |
| `.github/` | CI/release workflow (`android-release.yml`), `dependabot.yml`, and issue/PR templates |

## Key packages (`com.xnotes`)

- **`EditorActivity.kt`** — Single-task host activity that handles inbound Android note intents (`ACTION_CREATE_NOTE` with `KeyguardManager`-guarded lock-screen quick notes, `ACTION_SEND`/`ACTION_VIEW` for `text/plain`, and PDF/Markdown imports via `IncomingNoteIntent.kt` / `IncomingNoteDialog.kt`), requests the display's highest matching refresh rate, initializes `FontCatalog`/`TemplateLibrary`/`AudioPlayback`/`AudioRecording` on `Dispatchers.IO`, skips drawing `Backstage` while occluded, and manages split-screen `CompanionPane` (`EXAMSIDE` / `SPOTIFY`) docking via `CompanionSplitLayout` (custom `Layout` measure pass with zero-recomposition drag, bounds clipping, and companion `imePadding`), `BackHandler` precedence, and shared `ExamSideSession` / `SpotifySession` ownership.
- **`ui/`** — Jetpack Compose screens, floating `Toolbar` / `InfiniteToolbar`, `Backstage`, popups, `XnotesIcons`, Liquid Glass (`ui/glass/` with position-delta gating and cached `Path`/`RuntimeShader`), and embedded companion panes:
  - `ExamSidePane.kt` / `ExamSideUrl.kt` — ExamSIDE `WebView`, host allowlist, auto-pause on `release`, `drawBehind` progress bar, and PDF import handoff (see [`examside.md`](examside.md)).
  - `SpotifySession.kt` / `SpotifyPane.kt` / `SpotifyUrl.kt` — Spotify Web Player `WebView` (`SpotifyWebView` visibility keep-alive), `onRenderProcessGone` / missing-WebView hardening, `SpotifyKeepAliveHost` offscreen parking (`clipToBounds`), off-thread `CookieManager` reads/flushes, `RENDERER_PRIORITY_IMPORTANT` renderer policy, deduplicated notification updates, scoped `window.open` auth popup, `sp_dc` session inspection, and URL/DRM routing (see [`spotify.md`](spotify.md)).
- **`platform/`** — Android system integrations and foreground services:
  - `RecordingService.kt` — Voice recording (`microphone`, notification ID `41`).
  - `PdfExportService.kt` — Background PDF export (`dataSync`, notification ID `42`).
  - `SpotifyPlaybackService.kt` — Background Spotify playback (`mediaPlayback`, notification ID `43`) with media actions (`Play / Pause`, `Next`, `Stop`) and a conditional `PARTIAL_WAKE_LOCK` held only while backgrounded.
- **`core/` / `settings/`** — Local `.xnote` / `.xcanvas` document persistence, preferences, and theme palettes.

## Build & native layer

- **Gradle / AGP / Kotlin** — Gradle 8.13, AGP 8.12.3, Kotlin 2.2.21, Compose BOM `2026.05.01`, `androidx.profileinstaller:1.4.1`, `minSdk = 26`, `targetSdk = 36`, `compileSdk = 36`, JVM target 17.
- **NDK / CMake** — NDK `27.0.12077973`, CMake `3.22.1`, ABIs `arm64-v8a`, `armeabi-v7a`, `x86_64`, 16 KB ELF page-size alignment.
- **Upstream compatibility** — Kotlin `namespace` (`com.xnotes`), JNI symbols (`Java_com_xnotes_*`), and `.xnote` / `.xcanvas` format keys are intentionally kept unchanged from upstream `xnotes-android` so existing notebooks remain readable.
- **CI & releases** — `.github/workflows/android-release.yml` runs `:app:testNitepadSpotifyDebugUnitTest`, compiles release Kotlin, resources, and merged manifests for all six `brand` × `edition` variants (`nitepad`, `notepad`, `notepadZui` × `spotify`, `nospotify`), and runs advisory `:app:lintNitepadSpotifyDebug` on pushes and pull requests. On `v*` tags and manual `workflow_dispatch` runs (never automatically on branch pushes or PRs), it builds all six release variants in parallel (`-PsplitApks=true -PincludeArtProfile=true`, signed with private `KEYSTORE_*` secrets or `-PusePublicSigning=true`), verifies all 24 APKs with `tools/verify-apk.sh`, writes `SHA256SUMS.txt`, and publishes to GitHub Releases when tagged. See [`building.md`](building.md).
