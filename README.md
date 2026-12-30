# Notepad — handwriting notes, PDFs, AI, ExamSIDE, mock tests, Spotify

An open-source, local-first handwriting notes and study app for Android (8.0+, API 26–36), built on
[`xnotes-android`](https://github.com/shardulvs/xnotes-android) with two feature sets merged in:

| Upstream | What it contributed |
|---|---|
| [`inviswizard/xnotes-modified`](https://github.com/inviswizard/xnotes-modified) | NVIDIA AI assistant (chat, vision crop, image generation, web-search grounding, offline KaTeX), camera/crop, chat history — **Study Tube was deliberately left out** |
| [`HrM322/Nitepad`](https://github.com/HrM322/Nitepad) | ExamSIDE browser, JEE Main/Advanced mock tests + Exam Shield, Spotify Web Player pane, Android 14 Notes role & quick notes, Quick Search, bare/short app-link detection, multi-variant build & release tooling |

> **Merge note:** the two upstreams both rewrote parts of `EditorActivity`, `Backstage`, `Toolbar`,
> `InfiniteToolbar`, `strings.xml` and `build.gradle.kts`. Both sides were combined with a real
> three-way merge against the common xnotes base, so every feature below is present, but this tree
> has **not been compiled yet** in the environment where it was merged (no JDK/Android SDK there).
> Run `./gradlew :app:testNitepadSpotifyDebugUnitTest` and a release build before shipping.

---

## Features

### Ink, notes and PDFs (from xnotes)

- Vector ink with pressure and tilt, pens/highlighters, neon glow, disappearing ink, tape, shape
  snapping, sharp at any zoom, unbuffered stylus input.
- `.xnote` notebooks and `.xcanvas` infinite canvases (OpenGL ES 3.0), book layouts, 20+ templates.
- PDF import, margins for side notes, insert space, text markups, colour filters, vector PDF export.
- Markdown, typed tables, LaTeX, Tree-sitter code highlighting, audio recording synced to ink.
- Themes: any accent, 8 styles each, dual tone, Material You, dark/OLED, Liquid Glass, icons.

### NVIDIA AI assistant (from xnotes-modified, Study Tube excluded)

- Chat sheet with **streaming** replies, Stop, truthful status phases and a ChatGPT-style message
  queue that keeps answering in the background when the sheet is closed.
- **Live model catalogue** from NVIDIA NIM (`/v1/models`, refreshed every 30 min) plus fallbacks:
  18 text, 11 vision and 4 image-generation models; DeepSeek-style collapsible thinking box with a
  reasoning-mode + rate control for models that support it.
- **Vision**: crop the screen (`PixelCopy`, with a draw fallback when screenshots are blocked) or
  take a photo in-app, then ask.
- **Text-to-image** through NVIDIA GenAI (FLUX / SD 3.5 / Qwen-Image).
- **Grounded web search**: Tavily first, automatic SearXNG-JSON fallback.
- **Offline KaTeX v0.19.1** typesetting with a `latexToUnicode` fallback, markdown tables and code
  fences; voice input, image paste/copy, saved chat history (100 sessions), quota/token panel.
- Entry points: "Ask AI (Crop)" and "AI Chats" on both toolbars, and "Ask AI" on text selections,
  PDF text selections and PDF markups.

### ExamSIDE + JEE mock tests (from Nitepad)

- Embedded <https://questions.examside.com> with host allowlist, night invert, 70–150 % text zoom,
  split-screen "Solve with note" and paper-PDF download straight into the library.
- **JEE Main / JEE Advanced CBT mock tests**: 5 official patterns, full-syllabus (95 / 79 chapters),
  chapter pickers with weightages, difficulty levels, past papers, PYQ year filters and seen-tracking,
  spoiler-free one-question reader, 8 exam themes, NTA 5-state palette, numeric keypad, option
  elimination, docked rough sheet, pause/resume.
- **Exam Shield**: `FLAG_SECURE`, overlay hiding, synthetic-touch filtering, assistant suppression,
  copy/shortcut locking, Quick Search blocked during a live exam, human-verification step and a
  SHA-256 hash-chained integrity report.
- Post-exam Analysis / Answer Key / Solutions, trend vs previous mocks, subject priorities,
  retry-wrong, shareable plain-text report, 40-attempt history.

### Spotify Web Player (optional edition)

Full-pane or docked `open.spotify.com` player with login (scoped cookies + popups), desktop/mobile
UA switch, keep-alive parking, background playback foreground service with MediaStyle notification,
a native `MediaSession` for earbuds/headsets/wearables, conditional wake lock and scoped sign-out.
The **Without Spotify** edition strips the UI, the service and its permissions.

### Android integration (from Nitepad)

- Android 14+ **Notes role** (`ACTION_CREATE_NOTE`), keyguard-guarded **lock-screen quick notes**.
- **Quick Settings tile**, **three dynamic launcher shortcuts** (note / camera / text).
- Share an **image** → pen-ready note; share plain text or open a `.txt` → new note **or append to an
  existing note**; "Default notes app" row in Preferences; high-refresh-rate (90/120/144 Hz) request.
- **Quick Search** on any selection (browser's own engine, blocked mid-exam) and one-tap
  **"Open in <App>"** chips for bare domains and short links (`ig.me`, `wa.me`, `youtu.be`, …).

### GitHub PDF importer (kept from this repo)

Triple-tap the app name in the sidebar (or the Home header) to open the importer: browse any GitHub
repo (PAT supported) with the `IIT-JEE-Materials` preset and quick search, "Pull from Web" locked to
Anna's Archive, and up to 4 parallel background downloads with a progress pill, rename and import.

---

## Download / variants

Six variants: brand × edition.

| Variant | Package ID | Spotify |
| --- | --- | :---: |
| Nitepad | `com.nitepad` | yes / no |
| Notepad | `com.nitepad.notepad` | yes / no |
| Notepad ZUI | `com.zui.notes` (versionCode + 2,000,000,000) | yes / no |

## Building

JDK 17, Android SDK (`compileSdk 36`, `build-tools 35.0.0`), NDK `27.0.12077973`, CMake `3.22.1`.

```bash
./gradlew :app:testNitepadSpotifyDebugUnitTest \
  :app:compileNitepadSpotifyReleaseKotlin :app:compileNitepadNospotifyReleaseKotlin \
  :app:compileNotepadSpotifyReleaseKotlin :app:compileNotepadNospotifyReleaseKotlin \
  :app:compileNotepadZuiSpotifyReleaseKotlin :app:compileNotepadZuiNospotifyReleaseKotlin

# per-ABI + universal, ART profile, public dev signing
./gradlew :app:assembleNitepadSpotifyRelease :app:assembleNitepadNospotifyRelease \
  -PsplitApks=true -PincludeArtProfile=true -PusePublicSigning=true
```

See [docs/building.md](docs/building.md) for signing, split APKs and `tools/verify-apk.sh`.
CI: `.github/workflows/android-release.yml` (tests, manifest assertions, advisory lint, 6-variant
build matrix, checksums, GitHub Release on `v*` tags).

## Credits & licence

- [xnotes-android](https://github.com/shardulvs/xnotes-android) by Shardul Vikram Singh — the app,
  its ink engine and PDF stack (MIT).
- [inviswizard/xnotes-modified](https://github.com/inviswizard/xnotes-modified) — NVIDIA AI feature
  set (its Study Tube browser/player is intentionally not included).
- [HrM322/Nitepad](https://github.com/HrM322/Nitepad) — ExamSIDE, mock tests, Spotify pane, Android
  integration, build tooling.
- ExamSIDE Questions / ExamGOAL (question bank, keys, papers), Spotify AB (Web Player), NVIDIA
  (NIM models), KaTeX (MIT).

MIT licensed — see [LICENSE](LICENSE). Feature docs under `docs/` keep the wording of the upstream
they came from; `docs/fork-feature-comparison-inviswizard.md` and `docs/repo-comparison-nitepad.md`
record exactly what was imported.
