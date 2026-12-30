# Signing Keys

| File | Track | Application ID | Secret? | SHA-256 Certificate Digest |
| --- | --- | --- | --- | --- |
| `dev-public.p12` | `debug`, and `release` only when `-PusePublicSigning=true` | `com.nitepad.debug`, `com.nitepad` | **No (public)** | `42:97:EB:D2:0E:A9:5D:3A:82:CB:4D:D0:23:1A:3D:4D:C8:BA:74:DE:38:0F:50:3C:26:0C:46:5A:55:1E:2D:4C` |
| Private keystore (outside Git) | `release` (default when `keystore.properties` or CI secrets exist) | `com.nitepad` | **Yes (private)** | Set via `keystore.properties` or GitHub Actions secrets |

## Why `dev-public.p12` is committed

Just like Android's standard `debug.keystore` (`androiddebugkey` / `android`), `dev-public.p12` is an **intentionally public, non-secret** signing key (alias `nitepad-dev`, password `android`, PKCS#12).

Without a consistent keystore, every ephemeral GitHub Actions runner generates a random `~/.android/debug.keystore`, which causes Android to reject updating from one release to the next with *"App not installed as package conflicts with an existing package"*.

### Behavior & trust boundary
- Bare `./gradlew :app:assembleRelease` remains **unsigned** when no `keystore.properties` file exists (matching F-Droid's reproducible build expectations).
- GitHub Actions checks for `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`. When absent, CI explicitly passes `-PusePublicSigning=true` so release APKs (`com.nitepad`) are installable and update cleanly in place using `dev-public.p12`.
- Because `dev-public.p12` is public, anyone can sign an APK with it — **only install APKs downloaded directly from this repository's official [GitHub Releases](https://github.com/HrM322/Nitepad/releases)** and verified against `SHA256SUMS.txt`.
- To switch to a private release keystore, follow [`docs/building.md`](../../docs/building.md#setting-up-private-release-signing-comnitepad).
