# Security Policy

## Reporting a vulnerability

If you discover a security issue in Nitepad (for example, in URL routing, WebView permission grants, cookie isolation, or PDF download handling), please **do not** open a public issue with exploit details.

Instead, use GitHub's **Security → Report a vulnerability** tab (if enabled on the repository) or contact the maintainer (`@HrM322`) directly with:
- A concise description of the issue and affected version/ABI
- Minimal steps to reproduce
- Any suggested fix or mitigation

## Signing keys & trust boundary

- **`app/signing/dev-public.p12`** is an **intentionally public, non-secret** signing key (analogous to Android's standard `debug.keystore`, SHA-256 `42:97:EB:D2:0E:A9:5D:3A:82:CB:4D:D0:23:1A:3D:4D:C8:BA:74:DE:38:0F:50:3C:26:0C:46:5A:55:1E:2D:4C`). Its presence in Git is expected and is **not** a leaked credential.
- Until private repository signing secrets (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`) are configured, GitHub Actions passes `-PusePublicSigning=true` to sign official `com.nitepad` releases with `dev-public.p12` (APK Signature Scheme v2 + v3) so every CI release installs and upgrades cleanly without changing the app name or failing on ephemeral runner keys.
- **Important trust caveat:** Because `dev-public.p12` is public, anyone with this repository can sign an APK matching its certificate. **Only install APKs downloaded directly from this repository's official [GitHub Releases](https://github.com/HrM322/Nitepad/releases)** and verify against `SHA256SUMS.txt`.
- Running bare `./gradlew :app:assembleRelease` without `-PusePublicSigning=true` or `keystore.properties` **never** uses `dev-public.p12`; it produces an unsigned APK (used by F-Droid).
- To harden production distribution against third-party re-signing, configure the four private `KEYSTORE_*` secrets as described in [`docs/building.md`](docs/building.md) (note that changing keys later requires a one-time uninstall/reinstall on existing devices).
