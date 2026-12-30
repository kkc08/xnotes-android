# ExamSIDE Integration

<p>
  <a href="https://questions.examside.com/">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="assets/examside-banner-dark.png" />
      <img src="assets/examside-banner-light.png" alt="ExamSIDE Questions — Powered by ExamGOAL" width="100%" />
    </picture>
  </a>
</p>

Nitepad embeds [ExamSIDE Questions](https://questions.examside.com/) (powered by ExamGOAL) inside Android's system `WebView` so you can browse previous-year questions (PYQs), switch into side-by-side rough-work solving, and import past-paper PDFs directly as editable notes without leaving the app.

> **Credit & Disclaimer:** Full credit to [ExamSIDE Questions](https://questions.examside.com/) (powered by ExamGOAL) for the previous-year question bank, worked solutions, and downloadable paper PDFs. Nitepad is not affiliated with, endorsed by, or sponsored by ExamSIDE or ExamGOAL. Exam content, mock tests, and PDFs are served directly by their websites over HTTPS, remain the property of their respective owners, and are governed by their own terms and privacy policies.

## Entry Points

- **Backstage sidebar / rail:** Select **ExamSIDE** under the **Study** section (with the `PYQ` badge).
- **Home header & empty folder:** Tap the **ExamSIDE** quick-access button.
- **First-run welcome screen:** Tap **Browse ExamSIDE PYQs**.
- **Document & infinite-canvas toolbars:** Tap the pinned graduation-cap icon on the trailing edge to toggle split-screen mode alongside the active note.

One shared `ExamSideSession` instance holds the live `WebView`, so your current page, scroll position, and history stay intact when switching between full-screen browsing and split-screen solving (or tapping **Solve**).

## Supported Domains & Routing

URL routing and download validation live in [`ExamSideUrl.kt`](../app/src/main/java/com/xnotes/ui/ExamSideUrl.kt) (pure Kotlin, covered by [`ExamSideUrlTest.kt`](../app/src/test/java/com/xnotes/ui/ExamSideUrlTest.kt)):

| Domain pattern | Behaviour |
| --- | --- |
| `examside.com`, `*.examside.com` | Rendered inside the embedded `WebView` (HTTP automatically upgraded to HTTPS). |
| `examgoal.com`, `*.examgoal.com` (`pdf.questions.examgoal.com`, `room.examgoal.com`) | Rendered inside the embedded `WebView` (HTTP upgraded to HTTPS). |
| `examgoal.net`, `*.examgoal.net` (`pdf-cdn.examgoal.net`, `*.cdn.examgoal.net`) | Permitted for inline page assets (icons/diagrams) and PDF download redirects. Not rendered as top-level web pages; WebView cookies are **not** sent to `*.examgoal.net`. |
| Any other `http://` or `https://` top-level link | Opened in Android's default external browser. |
| `file://`, `content://`, `javascript:`, `intent:`, `data:` | Blocked. |

### ExamGOAL Room Sign-In

`room.examgoal.com` loads inside the `WebView` for browsing tests, but OAuth flows (such as **Sign in with Google**) open on external hosts and are blocked by Google in embedded WebViews. Tap **⋮ → Open in browser** whenever you need to sign in with an external account provider.

## Direct PDF Download & Import

ExamSIDE paper PDFs on `pdf.questions.examgoal.com/download/paper/.../{en,en-dark,hi,hi-dark}.pdf` redirect to ExamGOAL's CDN on `pdf-cdn.examgoal.net`. Both **Light** and **Dark** (English and Hindi, where provided) A4 PDFs are supported:

1. Tapping a `.pdf` link (or an `application/pdf` download) shows a **Downloading PDF…** snackbar.
2. Nitepad fetches the file off the main thread, following up to **5 redirects manually** and verifying HTTPS plus the download-host allowlist at every hop.
3. The payload is capped at **64 MB**, checked for the `%PDF` magic header, and saved temporarily under `cacheDir/share/examside-*.pdf` (old files are pruned after 1 hour).
4. Generic filenames such as `en.pdf`, `en-dark.pdf`, `hi-dark.pdf`, or `en-<hash>.pdf` are converted into readable note titles from the URL slug (for example, `JEE Main 2026 Online 8th April Evening Shift (Dark)`) unless the server supplies a descriptive `Content-Disposition` filename.
5. Nitepad returns to **Home** via `tabs.showHome()` (leaving any open note untouched) and opens the standard PDF rename/import dialog. If the download fails validation, Nitepad falls back to opening the URL in your browser.

## Split-Screen, Back Navigation & Night Invert

- **Layout:** Side-by-side on wide screens (`>= 680 dp`), stacked top/bottom on phones, with a draggable divider (`25%–70%` fraction) and **Swap side** / **Expand** / **Close** actions.
- **Back button:** While the compact phone navigation drawer is open, Back closes the drawer first. Otherwise Back pops the `WebView` history when possible, then closes the split pane or returns from ExamSIDE to Home.
- **Night invert & text size:** Toggling the contrast icon injects a CSS inversion filter (`invert(0.92) hue-rotate(180deg)` with `background: #fff` so the canvas inverts to dark) and disables Chromium's algorithmic darkening (`isAlgorithmicDarkeningAllowed` / `FORCE_DARK_ON`) while active so the two never double-invert. Images remain inverted once so black-ink physics and chemistry PNG diagrams stay visible on dark backgrounds. The filter is also re-applied on client-side SPA route transitions. You can adjust text zoom (`70%–150%`) from the `⋮` overflow menu, and both night invert and text zoom are remembered across restarts.
- **Lifecycle:** `WebView.onPause()` and `onResume()` follow the host `LifecycleOwner`.

## On-Device Verification Checklist

Unit tests cover `ExamSideUrl` routing, redirect checks, cookie scoping, and PDF naming:

```sh
./gradlew :app:testDebugUnitTest --tests com.xnotes.ui.ExamSideUrlTest
```

After building an APK on Android Studio or a device, verify the runtime paths below:

- [ ] Open ExamSIDE from the sidebar; confirm `questions.examside.com` loads and shows exams across categories.
- [ ] Open a question containing equations and diagrams; verify KaTeX/MathJax renders cleanly and toggle **Night invert** on/off (confirm dark background and visible PNG diagrams without double-inversion).
- [ ] Tap **Solve** to jump into split-screen; verify the question stays loaded, drag the divider, swap sides, and toggle the toolbar graduation-cap button.
- [ ] On a phone (`< 680 dp`), navigate two pages deep in ExamSIDE, open the drawer, and press **Back** — confirm the drawer closes before `WebView` history pops.
- [ ] Tap a paper PDF (light or dark, e.g. `en-dark.pdf` on `pdf.questions.examgoal.com`); verify the **Downloading PDF…** snackbar, redirect handling, readable default name in the import dialog, and successful annotation after importing.
- [ ] Tap an external link (e.g. a privacy policy link) and confirm it opens in the external browser.

See also [JEE Mock Tests](mock-tests.md) for the timed, ExamSIDE-powered JEE Main & JEE Advanced CBT simulator built on top of `ExamSideUrl`.
