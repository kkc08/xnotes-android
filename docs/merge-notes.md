# Merge notes — how the two upstream feature sets were imported

This tree is the result of merging two forks of `shardulvs/xnotes-android` (v0.9.13 era) into this
repo, on top of the GitHub PDF importer that already lived here.

| Source | Commit merged | Result |
|---|---|---|
| `inviswizard/xnotes-modified` | `71052727` (v0.9.17) | AI feature set imported; **Study Tube excluded** |
| `HrM322/Nitepad` | `8f7cd19e` (v1.9.1) | Study/Spotify/integration feature set imported |
| common ancestor | `inviswizard/xnotes-modified@5bea21ab` (upstream xnotes) | used as the three-way merge base |

## Method

1. Every file that only Nitepad has (88 paths: ExamSIDE, `ui/mock/*`, Spotify, `IncomingNote*`,
   `ExternalLinks`, `QuickSearch`, `QuickNoteTileService`, `AppShortcuts`, Spotify service,
   resources, tests, docs, release tooling) was copied in.
2. Every file Nitepad changed that this repo had not (41 paths) was taken from Nitepad
   (`LinkFinder`, `FlowLinks`, `InputRules`, `MarkdownParser`, `TextEditorOverlay`, `TextFormatBar`,
   `TextStyleBar`, `FlowTextController`, `InfiniteEditor`, `CanvasMenus`, `PreferencesPane`,
   `Preferences`, `AboutPane`→replaced, glass shaders, `libs.versions.toml`, ProGuard rules, …).
3. The 10 files both sides had touched were merged three-way and every conflict was resolved by
   hand (see below).
4. The AI feature set was then re-applied on top as a patch, with three hunks (one in
   `EditorActivity`, two in `CanvasMenus`) hand-fitted because Nitepad had edited the same regions.

## Conflicts and how they were resolved

| File | Resolution |
|---|---|
| `app/build.gradle.kts` | Nitepad's variant matrix (`brand` × `edition`), split APKs, ART-profile and signing switches; version bumped to `2.0.0` / `versionCode 89`; release signing now prefers a private keystore, else the public dev key when `-PusePublicSigning=true` |
| `AndroidManifest.xml` | Union: camera features + `CAMERA` (AI), `ACCESS_NETWORK_STATE`, `WAKE_LOCK`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, `HIDE_OVERLAY_WINDOWS`, note/share/open-`text/plain` intents, quick-note tile service, Spotify service — **and** our `DownloadService` |
| `EditorActivity.kt` | Union: Nitepad's companion panes/sessions, lock-screen notes, incoming-note handling, refresh-rate request **plus** the AI sheet/crop state and `PaneActions.onAskAiCrop`/`onOpenAiHistory` |
| `Backstage.kt` | `BackstageView` is now `HOME, EXAMSIDE, MOCK_TESTS, SPOTIFY, PREFERENCES, ABOUT, TRASH, REPO_IMPORT`; `BackstageMain`/`HomePane`/`ExplorerSection` take the study shortcuts **and** `onOpenRepoImport`; the Nitepad brand header keeps the triple-tap secret entry to the PDF importer |
| `Toolbar.kt`, `InfiniteToolbar.kt` | Trailing cluster = AI crop, AI chats, split picker, then ExamSIDE / Spotify toggles and close-pane |
| `AboutPane.kt` | Nitepad's rebuilt About (credits for upstream xnotes, ExamSIDE, Spotify) — shows `R.string.app_name`, which stays **Notepad** here |
| `strings.xml`, `values-b+zh+Hans/strings.xml` | Union with this repo's branding: Nitepad's branding renames were rejected, all of Nitepad's new feature strings kept, plus `about_github` |

## Deliberately not imported

- **Study Tube** (`ui/StudyTubePane.kt`, the `STUDY_TUBE` importer tab, the Study Gate and the
  native YouTube player) — excluded as requested. Nothing references it.
- Nitepad's `study-database` folder (added then removed upstream, not in their tree).
- This repo's `fdroid/com.xnotes.yml` and `.github/workflows/build-apk.yml`, which no longer match
  the flavour-based build; `fdroid/com.nitepad.yml` and `.github/workflows/android-release.yml`
  replace them.

## Checks done here (no compiler available)

- No merge markers, `.rej` or `.orig` files remain.
- Brace/paren balance verified (string/comment aware) for every hand-edited Kotlin file.
- Every `R.string` / `R.color` / `R.drawable` / `@drawable` / `@style` reference in the tree
  resolves to a defined resource; every `XnotesIcons.*` reference resolves to an icon.
- No duplicate top-level declarations in the edited files; every fully-qualified `com.xnotes.*`
  class reference resolves.
- Symbol spot-checks for the merge seams (`CompanionPane`, `CompanionSplitState`,
  `ExamSideSession`, `SpotifySession`, `MockExamSession`, `IncomingNoteAction`, `AiRequest`, …).

## What must still be verified on a real machine

1. `./gradlew :app:testNitepadSpotifyDebugUnitTest` and a release assemble for all six variants
   (this sandbox has no JDK/Android SDK/NDK and cannot download them).
2. Android Lint and the `tools/test-exam-isolation.mjs` DOM tests in CI.
3. Runtime smoke test of the merge seams: 3-tap PDF importer still opens from the sidebar and Home
   header; AI crop/history buttons; ExamSIDE + mock tests; Spotify pane; split-screen picker;
   lock-screen quick note; Quick Search.
4. Package identity: the default variants are now `com.nitepad` / `com.nitepad.notepad`; the old
   `com.zui.notes` id is the `notepadZui` flavour (with the `+2,000,000,000` versionCode offset).
   Change `applicationId`/flavours in `app/build.gradle.kts` if you want a different default.

## Build verification (GitHub Actions, run 52693312321)

The merged tree was built by `.github/workflows/android-release.yml` on this branch:

| Job | Result |
|---|---|
| Unit tests & Kotlin (JVM tests + release Kotlin/resources/manifests for all 6 variants) | ✅ success |
| ExamSIDE isolation & ES5 script checks (`tools/test-exam-isolation.mjs`) | ✅ success |
| Merged manifests across all 6 variants | ✅ success |
| Android Lint (advisory) | ✅ success |
| Build & verify release APKs — all six `brand` × `edition` jobs | ✅ success |
| Package & publish release (24 APKs + `SHA256SUMS.txt`) | ✅ success |

Release: <https://github.com/kkc08/xnotes-android/releases/tag/v2.0.0>

Every APK passed `tools/verify-apk.sh`: package id, launcher label, `versionName/versionCode`,
`minSdk..targetSdk`, ABI set, v2+v3 signature, 16 KB ELF page alignment, ART baseline profile and
zipalign — and the `nospotify` builds are asserted to contain no Spotify service while the `spotify`
builds are asserted to contain it.

### Study Tube / YouTube tab check

`grep -rni "studytube\|study_tube\|study tube" app/src` returns nothing (the only `youtube` hits are
link-detection hosts in `LinkFinder`/`SpotifyUrl` and their tests). The 3-tap importer still has
exactly three tabs (`GITHUB`, `WEB`, `DOWNLOADS`), and the study section of the sidebar holds
**ExamSIDE** and **Mock Tests** only.

### Bugs found and fixed during this pass

1. `tools/verify-apk.sh` asserts the launcher label, and the workflow expected `Nitepad` for the
   `com.nitepad` brand while this build brands the app **Notepad** — the release would have failed
   verification. All three brands now expect `Notepad`, and release titles say "Notepad".
2. `AboutPane` still pointed its repo/issue/licence links at `HrM322/Nitepad`; now this repository.
3. CI previously ran a second, flavour-less `build-apk.yml` that can no longer assemble
   (`assembleRelease`); removed in favour of the variant-aware workflow.
