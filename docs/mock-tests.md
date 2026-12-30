# JEE Mock Tests

Nitepad includes a built-in computer-based test (CBT) mock-exam section for **JEE Main** and **JEE Advanced**, modeled on the official NTA and IIT-JEE exam screens and powered by live previous-year questions (PYQs) from [ExamSIDE Questions](https://questions.examside.com/).

> **Credit & Disclaimer:** Full credit to [ExamSIDE Questions](https://questions.examside.com/) (powered by ExamGOAL) for maintaining the previous-year questions, answer keys, worked solutions, and paper PDFs. Nitepad does **not** bundle or redistribute ExamSIDE's question bank, answer keys, solutions, or diagrams. Only the public chapter directory (chapter names, unit groupings, syllabus tags, 2026 weightages, and URL paths) is included in the app. Every question and explanation loads live on your device from `https://questions.examside.com` (using the same host allowlist and cookie rules as [`ExamSideUrl.kt`](../app/src/main/java/com/xnotes/ui/ExamSideUrl.kt)). Nitepad is not affiliated with, endorsed by, or sponsored by NTA, the IITs, ExamSIDE, or ExamGOAL.

## Entry Points

- **Backstage sidebar / rail:** Select **Mock Tests** under **Study** (with the `JEE` badge).
- **Home header & empty folder:** Tap the clipboard-check **Mock Tests** shortcut beside **ExamSIDE**.
- **First-run welcome screen:** Tap **Take JEE Mock Test**.

## Supported Patterns

| Pattern | Questions | Max Marks | Duration | Sections per Subject |
| --- | --- | --- | --- | --- |
| **JEE Main (2025–2026)** | 75 | 300 | 180 min | Sec A: 20 Single MCQ (`+4 / −1`) · Sec B: 5 mandatory Numerical (`+4 / −1`) |
| **JEE Main (2021–2024)** | 90 (attempt 75) | 300 | 180 min | Sec A: 20 Single MCQ (`+4 / −1`) · Sec B: 10 Numerical, attempt any 5 (`+4 / −1`, enforced in UI) |
| **JEE Adv 2026 · Paper 1** | 48 | 180 | 180 min | Sec 1: 4 Single (`+3 / −1`) · Sec 2: 4 Multi (`+4 / +3 / +2 / +1 / −1`) · Sec 3: 4 NAT (`+4 / 0`) · Sec 4: 4 Match List (`+4 / −1`) |
| **JEE Adv 2026 · Paper 2** | 54 | 180 | 180 min | Sec 1: 4 Single (`+3 / −1`) · Sec 2: 5 Multi (`+4 / +3 / +2 / +1 / −1`) · Sec 3: 5 NAT (`+4 / 0`) · Sec 4: 4 Short NAT (`+2 / 0`) |
| **JEE Adv 2025 · Paper 1** | 51 | 180 | 180 min | Sec 1: 4 Single (`+3 / −1`) · Sec 2: 3 Multi (`+4 / +3 / +2 / +1 / −2`) · Sec 3: 6 NAT (`+4 / 0`) · Sec 4: 4 Match List (`+3 / −1`) |

## Modes & Customization

- **Full Syllabus:** Covers all 95 JEE Main chapters (excluding deleted-syllabus chapters unless toggled on) and 79 JEE Advanced chapters. Streams a compact interleaved subset per subject (up to 10 primary chapters/subject plus up to 6 reserve chapters/subject when a slot is still short, via gzip HTTP with early-stop once enough PYQs are collected; capped lower if ExamSIDE requires a browser check) using a linear-time `O(n)` zero-regex HTML scanner and caches compact JSON indexes locally for 24 hours in `cacheDir/mock_index/`. If Cloudflare requests a quick browser check, tap **Open ExamSIDE** once to verify and share cookies automatically.
- **Difficulty Levels:** Choose **Normal (JEE)** (balanced real-exam mix: ~30% Easy / 50% Medium / 20% Hard for JEE Main; ~20% / 45% / 35% for JEE Advanced), **Easy**, **Medium**, or **Hard**. Any explicit difficulty tag exposed by ExamSIDE is honored first; otherwise Nitepad deterministically estimates a tier from question type, format cues (`Statement I/II`, `Assertion/Reason`, `Match List`, `how many`), stem length, image/table presence, and KaTeX density, relaxing cleanly to adjacent tiers with a notice if a narrow chapter filter is short.
- **Custom Chapters:** Pick any combination of Physics, Chemistry, and Mathematics chapters grouped by unit (2-column ExamSIDE-style cards with search, 2026 question counts & weightage tags, `Reduced` / `Deleted` markers, and quick-select chips: **Select all**, **High weightage**, **Class 11**, **Class 12**). Toggle **Customize question counts & time** to set exact per-subject counts and timer duration while preserving JEE Main or JEE Advanced marking rules.
- **Past Papers:** Launch actual JEE Main shift papers and JEE Advanced Paper 1/2 exams directly from ExamSIDE's year-wise directory (with live list refresh).
- **PYQ Filtering:** Filter by year (`2024–2026`, `2022–2026`, `2019–2026`, or `All years`), prioritize unseen PYQs (tracked locally in `filesDir/mock_tests/seen.json` with a one-tap reset), and optionally hide chapter/year metadata during the test.

## Exam Experience & Split-Screen Rough Sheet

- **General Instructions screen** before the clock starts, detailing the exact marking scheme (including partial marking) and the 5-state palette legend.
- **Strict 1-question spoiler-free reader:** Renders strictly **1** live ExamSIDE question per slot (across both nested-card and flat-sibling layouts) with native KaTeX math, tables, and diagrams while hiding site chrome, promotional banners, subsequent questions (Q2–Q4), related links, answer badges, and explanations until submission, re-enforced across hydration by a `MutationObserver` and never falling back to revealing `document.body`. Supports dark-mode color inversion and 8 persisted Mock Test themes (**ExamSIDE**, **App**, **NTA CBT**, **Paper Sepia**, **Midnight Ink**, **Emerald**, **Amber Slate**, **High Contrast**) via the live swatch picker.
- **Exam Shield (anti-automation & integrity):** Pre-exam environment readiness check plus active-exam protections (`FLAG_SECURE`, Android 12+ overlay hiding, obscured/synthetic touch filtering, assistant screen-reading suppression, copy/selection/shortcut locking, disabled Quick Search during running exams, cadence checks with an optional 2-step human verification overlay, and a tamper-evident SHA-256 hash-chained integrity report shown in **Analysis** and shared summaries). *Note:* Client-side defenses stop automated AI/UI-agent bots and screen-capture tools on standard devices, but no offline open-source app can block a second physical camera or a rooted/modified OS.
- **Native response controls:** Single-option pills `(A)–(D)`, multi-option checkboxes for JEE Advanced, and an on-screen virtual numeric keypad (`0–9`, `.`, `−`, backspace, clear) for integers and decimals (including range answer keys such as `0.14 to 0.16`).
- **Authentic 5-state Question Palette:** Pinned sidebar on wide tablets (`≥ 820 dp`) and slide-over drawer on phones or split-screen: *Not Visited*, *Not Answered*, *Answered*, *Marked for Review*, and *Answered & Marked for Review* (purple circle with green dot — evaluated on submit).
- **Split-screen Rough Sheet:** Tap **Rough** during any test to dock the mock test beside an editable Nitepad note or canvas (`CompanionPane.MOCK_TEST`) using the same shared `WebView` without reloading. Switching away from the test or backgrounding the app automatically pauses the timer and persists progress to `filesDir/mock_tests/active.json`.
- **Post-Mock Analytics, Answer Key & Adaptive Subject Priorities:** Three-tab post-submission review (**Analysis**, **Answer Key**, **Solutions**):
  - **Analysis:** Performance band, **Difficulty-wise Accuracy** (`Easy` / `Medium` / `Hard`), positive earned vs negative-marking loss, accuracy & attempt rate, time-per-question pacing (with right vs wrong time-trap alerts), actionable insights, chronological **Comparison vs Previous Mocks** (deltas vs last mock & prior average, personal best, visual score-trend bar chart, and recent-mocks table per exam), and **Subject-wise Analysis & Study Priorities** (100% revision-time split, **↑ Priority increased** alerts whenever a subject slips vs the previous mock, weak chapters, and 1-tap subject drills — also surfaced in the Builder and History tabs).
  - **Answer Key:** Scannable, filterable sheet (`All`, subject, outcome) showing `Q#`, Subject, Yours, Official Key, Marks, and Time, with batch loading for missing keys (including skipped questions). Tap any row to jump directly to its full solution.
  - **Solutions:** Filterable live ExamSIDE explanation viewer with Previous/Next navigation, night-invert toggle, manual **Mark right / Mark wrong** override for any unparsed key or dropped question, **Retake**, and local history (up to 40 completed attempts in `filesDir/mock_tests/history.json`).
