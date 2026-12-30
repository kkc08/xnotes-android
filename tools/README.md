# Repository Tools

| File | Purpose |
| --- | --- |
| `verify-apk.sh` | Verifies APK ZIP integrity, uncompressed `resources.arsc`, `zipalign`, `aapt2` manifest rules, 16 KB ELF alignment, and `apksigner` v1/v2/v3 signatures. Called automatically by `.github/workflows/android-release.yml`. |
| `pdfium-sync.sh` | Upstream helper to refresh the vendored PDFium snapshot under `app/src/main/cpp/pdfium/` and regenerate `pdfium.cmake`. |
| `pdfium_vendor.py` | Python helper invoked by `pdfium-sync.sh` to translate PDFium's GN build graph into CMake targets. |
| `pdfium-patches/` | Minimal patches applied on top of vendored PDFium (`image-cache-full-decode.patch`, `image-transform-float-matrix.patch`). |
