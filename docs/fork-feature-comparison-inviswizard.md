# Fork comparison: `inviswizard/xnotes-modified` vs this repo

Scanned on 2026-12-30. Source: <https://github.com/inviswizard/xnotes-modified>
(default branch `arena/fd948091-xnotes-android`, HEAD `71052727`, pushed 2026-12-20).

## 0. How the two trees line up

`inviswizard/xnotes-modified` is a fork of `shardulvs/xnotes-android` that has been repurposed
into **"Notepad (Lite)"** with package id `com.zui.notes`.

A full tree-by-tree diff shows this repo is **exactly the fork at commit `f73b5a35`
("Optimize Notepad Lite release build…", 2026-12-13)** — the only extra path here is
`zenith-standalone.zip`. In other words:

* Shared already: package rename to `com.zui.notes`, new icon, GitHub PDF importer with PAT +
  `IIT-JEE-Materials` preset + folder browser + quick search, parallel background downloads with
  progress pill, toolbar `+` split-screen picker, R8 / resource shrink / ART baseline profiles,
  `About`/Support removal, APK build workflow, version `0.9.13` (`versionCode 74`).
* The fork then advanced **30 commits to v0.9.17** (`versionCode 78`). Everything below is what
  those 30 commits add and this repo does not have.

Total gap: **14 new source files (≈5,200 lines incl. tests), 21 KaTeX asset files (596 KB),
7 modified source/build files, 2 permissions, 1 rewritten README, 1 rewritten CI job.**

Path-level diff: 27 differences — 0 files that the fork lacks from this repo (besides the zip).

---

## 1. NVIDIA AI assistant ("Ask AI") — the biggest missing feature

New files:

| File | Lines | What it does |
|---|---|---|
| `platform/NvidiaAiClient.kt` | 558 | NVIDIA NIM (OpenAI-compatible) client: streaming chat, vision, GenAI text-to-image, reasoning mode, calculator tool, live model catalog |
| `platform/NvidiaSseParser.kt` | 222 | Real SSE event parsing + `NvidiaApiUsage` (rate-limit/token headers, never fabricated) + `AiRequestPhase` state machine |
| `platform/AiChatController.kt` | 338 | Process-scoped background streaming controller + ChatGPT-style message queue |
| `platform/AiChatStore.kt` | 113 | Local JSON store of up to 100 chat sessions (history survives restarts) |
| `platform/WebSearchClient.kt` | 220 | Grounded web search: Tavily first, automatic SearXNG JSON fallback on quota/402/429 |
| `platform/ImageClipboard.kt` | 43 | Image clipboard bridge (in-memory cache + system URI paste) |
| `ui/AiAssistantSheet.kt` | 1474 | The whole chat sheet: chat / history / settings views |
| `ui/AiRichMessage.kt` | 551 | Markdown (headings, tables, code fences, rules) + LaTeX rendering with `latexToUnicode` fallback |
| `ui/KaTeXMathView.kt` | 113 | Offline KaTeX v0.19.1 in a hardened WebView (`trust:false`, network blocked) |
| `ui/AiCropOverlay.kt` | 193 | Crop the captured screen frame before sending (PixelCopy of the window, letterbox-safe) |
| `ui/AiCameraOverlay.kt` | 104 | In-app camera capture (`TakePicturePreview`) with runtime permission flow |
| `assets/katex/**` | 596 KB | Official KaTeX CSS/JS + 20 WOFF2 fonts |
| `test/…/NvidiaSseParserTest.kt` | 154 | SSE parser unit tests |
| `test/…/AiRichMessageTest.kt` | 87 | Rich-render / LaTeX unicode tests |

Capabilities worth calling out:

* **Models**: `meta/llama-3.3-70b-instruct` (default text), `meta/llama-3.2-90b-vision-instruct`
  (default vision), `black-forest-labs/flux.1-schnell` (default image gen); fallback catalogues of
  18 text / 11 vision models, refreshed **live from `/v1/models` every 30 min**, with a dropdown.
* **Streaming**: SSE, Stop button, throttled rendering (60 ms), explicit "truthful" status phases
  (Sending → Connecting → Thinking → Answering → Completed / Rate limited / Cancelled).
* **Reasoning**: off/low/medium/high reasoning-mode + rate slider for models that support it, and a
  DeepSeek-style collapsible **"Thought for N seconds"** box with strict thinking/answer separation.
* **Vision**: crop the note/PDF on screen (`PixelCopy`, with a `decorView.draw()` fallback when
  screenshots are disabled), or take a photo in-app; capability-aware UI warns when the selected
  model has no vision.
* **Image generation** through `ai.api.nvidia.com/v1/genai/{model}` (4 models, steps adapted per model).
* **Web search grounding** with a "Search: ON/OFF" chip and provider indicator.
* **Voice input** via `RecognizerIntent`; **paste image** into the prompt; copy generated images.
* **Chat UX**: saved history browser, new chat, regenerate, edit & resubmit, context-token gauge,
  per-request/token quota panel, retry-after countdown, Prism-inspired welcome screen with model
  presets ("Fast / Nemotron / DeepSeek R1 / Vision") and a step-by-step process timeline.
* **Keeps working in the background** when the sheet is closed, and queues follow-up messages while
  a reply is streaming.
* **API key + preferences** stored in `SharedPreferences` (`notepad_nvidia_ai`,
  `notepad_web_search`) — no preference-screen entry; setup lives inside the sheet's Settings view.

How it is wired into the app (the 7 modified files):

* `EditorActivity.kt`: `aiSheetOpen` / `aiRequest` / `aiCropFrame` state, `captureFrameForAi()`,
  `AiCropOverlay` + `AiAssistantSheet` hosting, two new `PaneActions` callbacks.
* `ui/Editor.kt`: `onAskAiText` hook, `askAiPdfText()`, `askAiMarkupText()`, `flowAskAi()`.
* `ui/Toolbar.kt` and `ui/InfiniteToolbar.kt`: two new **trailing toolbar icons** ("Ask AI (Crop)",
  "AI Chats") on both the note and canvas toolbars.
* `ui/CanvasMenus.kt`: **"Ask AI"** action in the text-selection bar, the PDF-text-selection bar and
  the PDF markup popup (bar width grew 4 → 5 icons).
* `ui/icons/XnotesIcons.kt`: new `aiSparkle` icon.
* `AndroidManifest.xml`: `CAMERA` permission + `android.hardware.camera` (not required).

---

## 2. Study Tube — native YouTube study client (secret menu)

New file `ui/StudyTubePane.kt` (1,029 lines) plus a new **"Study Tube" tab** in the 3-tap secret
menu (`RepoImportTab.STUDY_TUBE`).

* **Native InnerTube search** for YouTube — no WebView, no API key (`searchYouTubeNative`).
* Stream URL extraction (`extractStreamUrl`) and thumbnail loading.
* **Native player** on `MediaPlayer` + `SurfaceView`: double-tap **−10 s / +10 s**, **swipe left =
  brightness**, **swipe right = volume**, speed **0.5×–2.0×**, **Fit / Fill / Zoom** resize, loop,
  **screen lock**, auto-hiding controls with seek HUD, and **true immersive landscape fullscreen**
  (sensor-landscape + hidden system bars, restored on exit).
* **AI "Study Gate"**, now always on (the on/off toggle was removed in v0.9.14): every tapped video
  title+channel is sent to the NVIDIA model and must be answered `YES` to stay educational,
  otherwise playback is blocked as a "distraction".
* Search empty-state with quick topic chips (JEE Physics / Organic Chemistry / Calculus).
* Note: the earlier v0.9.13–v0.9.14 version was WebView-based and added **live subtitle translation
  + TTS dubbing**; v0.9.17 replaced it with the native player, so those two sub-features are *not*
  present in the fork's current head either.

---

## 3. Build, release and CI changes

* `app/build.gradle.kts`: `versionCode 74 → 78`, `versionName 0.9.13 → 0.9.17`, and a new
  `-PallAbis=true` property that adds `x86_64` to the ABI filters (`arm64-v8a`, `armeabi-v7a`,
  `x86_64`).
* `.github/workflows/build-apk.yml`:
  * Gradle output is teed to a log and failures are re-emitted as `::error::` CI annotations.
  * Builds **two** APKs — `Notepad-Lite-com.zui.notes.apk` and a universal
    `Notepad-All-Versions-com.zui.notes.apk` (`-PallAbis=true`).
  * Publishes **two separate GitHub Releases** (`v0.9.17-notepad-lite`,
    `v0.9.17-notepad-all-versions`) with feature notes covering Study Tube, the offline video
    player, NVIDIA AI and KaTeX.
* `README.md`: rewritten from upstream xnotes docs into a Notepad-Lite page (custom-feature
  walkthrough, performance notes, release/download links, build steps).
* `ui/RepoImportPane.kt`: allowed browse host and locked URL moved
  **`annas-archive.gl` → `annas-archive.is`** (and the "Blocked" banner text with it).

---

## 4. Things that exist in this repo but not in the fork

* `zenith-standalone.zip` (41 files, ~165 KB) — source of a separate "Zenith" study-planner app
  (Kotlin/Compose, `com.zenith.study`). Not part of the Gradle build; it is just a bundled archive.

Everything else is shared: resources, `libs.versions.toml`, ProGuard rules, fastlane/fdroid
metadata, C++/pdfium tooling, templates, fonts, docs screenshots.

---

## 5. Commit-by-commit (fork, after our snapshot `f73b5a35`)

| Commit | Adds |
|---|---|
| `56fad1e3` | Notepad-Lite README rewrite |
| `ae207339` | JEE/NEET/KEAM/NCERT "study database" folder (removed again in `8370c6fd`, not in tree) |
| `6d3af4fd` → `c4db2f3d` | First (Google) AI assistant, added then reverted — superseded |
| `82cae440` | NVIDIA AI assistant: text + vision crop, multi-turn chat, saved history, in-sheet key setup |
| `98e66ad0` | Live-updating model dropdown, "Ask AI" on all text selections |
| `a915d563` | CI: Gradle errors as `::error::` annotations |
| `758eda92` | Palette/store wiring fixes |
| `1e62a796` | In-app camera, crop, image, voice, rich math/tables, capability-aware UI, live model refresh |
| `59f6fc79` | Vision null-response fix, crop letterboxing, screenshot-disabled fallback, `\boxed`/`cases` math |
| `c8a21070` | SSE streaming, Stop button, truthful status, reasoning control, GenAI image generation |
| `f5936678` | Background streaming controller, message queue, ChatGPT-style UI |
| `32bdd8b5` | Strict thinking/answer split, DeepSeek-style thinking box, rate-limit header monitor, Edit & Resubmit, SSE tests |
| `6b39e337` | Offline KaTeX v0.19.1 + streaming buffering + tests |
| `619bb79d` | Table splitting on `\|x\|`, streaming throttle (60 ms), dead-code cleanup |
| `38c2a4f3` | Anna's Archive → `annas-archive.is` |
| `57bbe11c` | Study Tube in the 3-tap menu (Study Gate + subtitle translation/dubbing, WebView) |
| `41a04e96` | Native NewPipe-style offline video player + separate all-versions release |
| `9447ffb4` | `x86_64` added for the all-ABIs release |
| `fd1c8b1d`…`2dc8a150` | Study Gate made always-on (toggle removed) |
| `5e7018d3` | v0.9.15: reasoning fixes, Tavily→SearXNG search, process/context viewer, camera, copy/paste image, chat persistence; local video player removed |
| `a827218e` | `VIDEO_PLAYER` tab removed from the importer |
| `a0a23896` | v0.9.16: Prism-inspired welcome layout, step-by-step process timeline |
| `29cef8c4` | v0.9.17: Study Tube rebuilt as a native NewPipe-style client (zero WebView) |
| `71052727` | Immersive landscape fullscreen fix in the native player |

---

## 6. Risks if this is ever ported here

* **Privacy posture changes.** Upstream xnotes promises "no account, no ads, no tracking, no
  internet access". The fork sends note text, screenshots and video titles to NVIDIA endpoints,
  Tavily/SearXNG, YouTube/InnerTube — that needs to be stated in `PRIVACY.md` and the README.
* **Secrets in plain `SharedPreferences`** (NVIDIA key, Tavily key) — no encryption, no
  `EncryptedSharedPreferences`, and the key is typed into a Compose text field.
* **Hardcoded English UI strings** in the AI/StudyTube files (no `strings.xml` entries, so no
  translations) — inconsistent with the rest of the app, which is fully localised.
* **New `CAMERA` permission** and an always-on network dependency for the AI paths; the Study Gate
  silently *approves everything* when no API key is set.
* **Licensing**: KaTeX is MIT (fine, keep the licence file), but YouTube stream extraction and
  Anna's Archive browsing sit in grey areas and could affect Play Store / F-Droid listing.
