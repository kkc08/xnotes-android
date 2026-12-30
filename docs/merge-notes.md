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
