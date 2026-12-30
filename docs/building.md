# Building, Signing & Verification

## Prerequisites

- **JDK 17** (Temurin / OpenJDK)
- **Android SDK** (`compileSdk 36`, `build-tools 35.0.0`, `platform-tools`)
- **Android NDK `27.0.12077973`** and **CMake `3.22.1`** (for vendored PDFium and Tree-sitter)

## Build commands

Nitepad defines two Gradle flavor dimensions producing six variants:

- **`brand`:** **`nitepad`** (default, `com.nitepad`, label `Nitepad`), **`notepad`** (`com.nitepad.notepad`, label `Notepad`, golden-yellow adaptive notepad default launcher icon — installable side by side with Nitepad), and **`notepadZui`** (`com.zui.notes`, label `Notepad`, reusing `src/notepad/res`, `versionCode = default + 2,000,000,000` to stay above stock Lenovo Notepad — only installable when stock `com.zui.notes` is completely removed first or on a rooted device with signature checks disabled, as Android requires the original signing key for in-place updates).
- **`edition`:** **`spotify`** (default, includes the built-in Spotify Web Player) and **`nospotify`** (strips Spotify UI, `SpotifyPlaybackService`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, and `WAKE_LOCK`). Within each brand, both editions share that brand's `applicationId`.

```bash
# 1. Run JVM unit tests & compile Release Kotlin for all 4 variants
./gradlew :app:testNitepadSpotifyDebugUnitTest \
  :app:compileNitepadSpotifyReleaseKotlin :app:compileNitepadNospotifyReleaseKotlin \
  :app:compileNotepadSpotifyReleaseKotlin :app:compileNotepadNospotifyReleaseKotlin

# 2. Build ready-to-install per-ABI + universal release APKs (Nitepad)
./gradlew :app:assembleNitepadSpotifyRelease :app:assembleNitepadNospotifyRelease -PsplitApks=true -PincludeArtProfile=true -PusePublicSigning=true

# 3. Build ready-to-install per-ABI + universal release APKs (Notepad)
./gradlew :app:assembleNotepadSpotifyRelease :app:assembleNotepadNospotifyRelease -PsplitApks=true -PincludeArtProfile=true -PusePublicSigning=true

# 4. Build single reproducible unsigned universal release APK (matches F-Droid)
./gradlew :app:assembleNitepadNospotifyRelease

# 5. Build all 4 release variants with your private keystore.properties
./gradlew :app:assembleNitepadSpotifyRelease :app:assembleNitepadNospotifyRelease \
  :app:assembleNotepadSpotifyRelease :app:assembleNotepadNospotifyRelease -PsplitApks=true -PincludeArtProfile=true

# 6. Build debug APKs (com.nitepad.debug / com.nitepad.notepad.debug)
./gradlew :app:assembleNitepadSpotifyDebug
./gradlew :app:assembleNitepadNospotifyDebug
./gradlew :app:assembleNotepadSpotifyDebug
./gradlew :app:assembleNotepadNospotifyDebug
```

### Optional Gradle properties

| Property | Default | Effect |
| --- | :---: | --- |
| `-PsplitApks=true` | `false` | Emits `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `universal` APKs sharing the same `versionCode`. |
| `-PincludeArtProfile=true` | `false` | Enables AGP's ART baseline profile merge (`assets/dexopt/baseline.prof`) for faster AOT Compose startup and scrolling. Kept off by default so bare `assembleRelease` stays deterministic for F-Droid. |
| `-PusePublicSigning=true` | `false` | Signs `release` with the consistent public fallback keystore (`app/signing/dev-public.p12`) when no private `keystore.properties` is provided. |

> **Why all ABI splits share one `versionCode`:** On GitHub Releases, keeping the same `versionCode` across `arm64-v8a`, `armeabi-v7a`, `x86_64`, and `universal` lets users switch freely between a single-ABI APK and the universal APK without triggering `INSTALL_FAILED_VERSION_DOWNGRADE`.

## Build types & signing

Nitepad defines two Gradle build types:

| Build type | Application ID | Launcher name | Optimized (R8) | Keystore |
| --- | --- | --- | :---: | --- |
| `release` | `com.nitepad` | **Nitepad** | Yes | Private (`keystore.properties` / GitHub Secrets); public `app/signing/dev-public.p12` only with `-PusePublicSigning=true`; otherwise unsigned |
| `debug` | `com.nitepad.debug` | Nitepad | No | Public `app/signing/dev-public.p12` (when present) |

All signing configs explicitly enable **APK Signature Scheme v2 + v3** (v1/v4 disabled; `minSdk 26` / Android 8.0+ always supports v2+, and `targetSdk >= 30` strictly requires it).

### Setting up private release signing (`com.nitepad`)

1. Generate a private PKCS#12/JKS keystore once (store it safely **outside** Git):
   ```bash
   keytool -genkeypair -v -keystore nitepad-release.jks \
     -storetype PKCS12 -keyalg RSA -keysize 2048 -validity 10000 \
     -alias nitepad
   ```
2. **Local builds:** copy `keystore.properties.example` to `keystore.properties` (gitignored) and fill in the four values.
3. **GitHub Actions releases:** base64-encode the keystore (`base64 -w0 nitepad-release.jks`) and add four repository secrets under **Settings → Secrets and variables → Actions**:
   - `KEYSTORE_BASE64`
   - `KEYSTORE_PASSWORD`
   - `KEY_ALIAS`
   - `KEY_PASSWORD`

   Once set, CI automatically signs `com.nitepad` with your private key instead of passing `-PusePublicSigning=true`. *(Note: switching from the public fallback key to a new private key requires a one-time uninstall/reinstall on existing devices.)*

## Verifying an APK

CI runs `tools/verify-apk.sh` on every generated APK before uploading. You can run it locally too:

```bash
tools/verify-apk.sh app/build/outputs/apk/spotify/release/app-spotify-arm64-v8a-release.apk \
  --package com.nitepad \
  --label Nitepad \
  --version-code 80 \
  --abis arm64-v8a \
  --signed \
  --expect-profile \
  --expect-spotify \
  --expected-sha256 4297ebd20ea95d3a82cb4dd0231a3d4dc8ba74de380f503c260c465a551e2d4c
```

Pass `--forbid-spotify` instead of `--expect-spotify` when verifying `nospotify` APKs to confirm `SpotifyPlaybackService`, `FOREGROUND_SERVICE_MEDIA_PLAYBACK`, and `WAKE_LOCK` are absent.

It checks:
- ZIP integrity (`testzip`), absence of duplicate entries, and presence of `AndroidManifest.xml`, `resources.arsc`, `classes.dex`, and (with `--expect-profile`) `assets/dexopt/baseline.prof`
- `resources.arsc` stored uncompressed (required for `targetSdk >= 30`)
- `zipalign -c -p 4` alignment
- `aapt2` badging & manifest XML tree (`package`, `application-label`, `versionCode`, `minSdk = 26`, `targetSdk = 36`, not `debuggable`, not `testOnly`, `MAIN`/`LAUNCHER` activity or alias, `FileProvider`/`AppStorageDocumentsProvider` authorities, `android:exported` on every component with an `intent-filter`, and matching `native-code` ABIs)
- 16 KB ELF `PT_LOAD` segment alignment (`p_align >= 16384`) on all 64-bit `.so` files
- `apksigner verify --verbose --print-certs` confirming v2 + v3, single signer, and matching certificate SHA-256

## Troubleshooting APK installation

- **"App not installed as package appears to be invalid":**
  1. Download **`nitepad-<version>-arm64-v8a.apk`** (or `universal.apk`) directly from the latest [GitHub Release](https://github.com/HrM322/Nitepad/releases/latest).
  2. Verify the download completed cleanly by comparing against **`SHA256SUMS.txt`** (`sha256sum -c SHA256SUMS.txt`).
  3. Confirm your device matches the APK ABI (`arm64-v8a` for most modern phones/tablets; `universal` if unsure) and runs **Android 8.0 or newer**.
  4. If installing from a PC, run `adb install -r nitepad-*.apk` to print the exact `INSTALL_FAILED_*` / `INSTALL_PARSE_FAILED_*` code.
- **"Package conflicts with an existing package" (upgrading from `v0.9.13` / `v0.9.15`):**
  - `v0.9.13` shipped under an ephemeral per-run debug key (`com.nitepad.debug`) and `v0.9.15` used `com.nitepad.dev` (`Nitepad Dev`). Starting in `v1.0.0`, Nitepad is unified as **`com.nitepad`** (**Nitepad**). Back up your notes, install `v1.0.0`, copy your files across, and uninstall the older preview once. Every future release updates cleanly in place.
