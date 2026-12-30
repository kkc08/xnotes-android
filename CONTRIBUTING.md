# Contributing

Thanks for taking a look at **Nitepad** (based on [xnotes](https://github.com/shardulvs/xnotes-android)). The codebase is small enough to read before changing it, and clean changes matter more than fast ones. See [docs/architecture.md](docs/architecture.md) for the repository layout, [docs/examside.md](docs/examside.md) for the ExamSIDE verification checklist, and [docs/spotify.md](docs/spotify.md) for Spotify login/background-playback checks.

## Before you open a PR

Open an issue first for anything larger than a bug fix or typo, so we can agree on the shape before you spend time on it. For small fixes, a PR directly against `main` is fine.

Keep each PR focused on one change. Do not mix formatting sweeps or unrelated refactors into a feature or fix.

## Building

Open the repository in Android Studio (JDK 17, Android SDK 36, and NDK for the native PDFium and Tree-sitter libraries), or run:

```sh
./gradlew :app:testNitepadSpotifyDebugUnitTest \
  :app:compileNitepadSpotifyReleaseKotlin :app:compileNitepadNospotifyReleaseKotlin \
  :app:compileNotepadSpotifyReleaseKotlin :app:compileNotepadNospotifyReleaseKotlin
./gradlew :app:assembleNitepadSpotifyRelease :app:assembleNitepadNospotifyRelease \
  :app:assembleNotepadSpotifyRelease :app:assembleNotepadNospotifyRelease -PusePublicSigning=true
```

See [docs/building.md](docs/building.md) for ABI split builds, ART baseline profiles, signing setup, and `tools/verify-apk.sh`. `app/src/main/cpp` contains the C++ sources for the bundled Tree-sitter and PDFium bridges. Note that `applicationId` is `com.nitepad` for the `nitepad` brand and `com.nitepad.notepad` for the `notepad` brand (`.debug` for debug builds) while the Kotlin namespace remains `com.xnotes` to preserve JNI symbols and `.xnote`/`.xcanvas` compatibility.

## Style and commits

Match the surrounding code. Keep changes direct and minimal, follow `LocalPalette` and `MaterialTheme.shapes` in Compose UI, and preserve compatibility with existing `.xnote` and `.xcanvas` files.

Write commit messages in the imperative mood with a plain subject line (no type prefix like `feat:` or trailing period), and wrap the body at 72 characters explaining why the change was made.

## License

By contributing, you agree that your contributions will be licensed under the repository's MIT License.
