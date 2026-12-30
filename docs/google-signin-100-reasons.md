# Why Google still says "This browser or app may not be secure" in the music pane

Written 2026-12-30 against `v2.1.3` (commit `486cd3d`). **No code, build or release was changed for
this document** — it is an analysis only.

Tags:

- 🎯 = fixable inside this app (next build)
- 👤 = user / device / account side, not the APK
- 🔒 = architectural or Google-policy limit; no app-side fix, only a different route

Ranked "most likely for your case" is at the bottom (§Ranked guess).

---

## A. Embedded-browser signals the pane still leaks (1–20)

1. **`Sec-CH-UA` still names "Android WebView".** `WebSettings.setUserAgentString()` changes only the
   `User-Agent` header; client hints keep the WebView brand list (`"Android WebView";v="…", "Chromium";v="…"`).
   Google reads hints, not just the UA. → 🎯 `WebSettingsCompat.setUserAgentMetadata(settings, …)` under
   `WebViewFeature.USER_AGENT_METADATA` (androidx.webkit is already a dependency, `1.12.1`), brand list
   replaced with the browser the UA claims.
2. **UA/CH brand mismatch.** `v2.1.3` claims `EdgA/128…` in the UA while hints would still say Chromium/WebView.
   A UA and a hint list that disagree is itself the tell. → 🎯 declare `Microsoft Edge` in the metadata to match
   the UA, or drop `EdgA` and declare `Google Chrome` consistently.
3. **`X-Requested-With: com.zui.notes` is sent on every request.** Android WebView adds the embedding app's
   package name by default — an unmistakable "this is an app's WebView" header, and it reaches Google's
   endpoints before any JavaScript runs. → 🎯 `WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())`
   (`WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST`), on the pane **and** the sign-in popup.
4. **The same header on the popup WebView.** Even with the main pane fixed, a `window.open` popup is a new
   WebView with default settings. → 🎯 apply the same two `WebSettingsCompat` calls to `buildPopupWebView`.
5. **`Sec-CH-UA-Mobile` / `Sec-CH-UA-Platform` disagree with the UA.** A desktop UA with Android hints (or
   vice versa) is a 100% reliable embedded/mismatch signature. → 🎯 set `mobile`, `platform` and
   `platformVersion` in the metadata so they describe the same browser the UA does.
6. **High-entropy hints are dropped with a custom UA.** WebView only adds `Sec-CH-UA-Model`,
   `Sec-CH-UA-Arch` etc. when the UA is the default one, so Google's `Accept-CH` request returns nothing
   and the environment looks partial. → 🎯 fill model/architecture/bitness from the WebView's own metadata
   (`WebSettingsCompat.getUserAgentMetadata`) after the UA change.
7. **Network Information hints are always `rtt: 0, downlink: 0`** in WebView (no network-quality estimator).
   Google uses them to choose its "lite" sign-in page and as a low-trust signal. → 🔒 no WebView API touches
   these; only affects which page variant you get.
8. **`navigator.userAgentData` in JavaScript may disagree with the UA** (it is built from the same metadata
   as the hints). → 🎯 fix the metadata (1, 5, 6); only if that fails, a document-start script
   (`WebViewCompat.addDocumentStartJavaScript`, origin rule must be `https://accounts.google.com`, not
   `https://accounts.google.com/*` — a wrong rule throws and is silently swallowed).
9. **UA claims a browser Google may not treat as a browser.** An unrecognised product token reads as
   "unsupported browser". → 🎯 use a token Google's allowlist definitely knows (`EdgA`, `SamsungBrowser`,
   `OPR`, `MiuiBrowser`) and keep the version plausible.
10. **UA version drifts from the real engine.** Claiming Chrome 128 while the device runs WebView 158 is a
    mismatch Google can see in `Sec-CH-UA-Full-Version-List`. → 🎯 derive UA **and** hints from
    `WebViewCompat.getCurrentWebViewPackage().versionName`.
11. **Reduced-UA rules (Android 16/17).** A hand-built UA that keeps `Android 14; Pixel 8 Build/…` looks like
    an old full UA while everything else looks new. → 🎯 prefer `Android 10; K` style for a Chrome-family UA.
12. **The `Version/4.0` token survives in some paths.** Our regex strips it, but any second WebView created
    elsewhere (popup, keep-alive, PO-token style helper) can reintroduce it. → 🎯 audit every `WebView(...)`
    construction for UA assignment.
13. **The keep-alive/offscreen host re-parents the WebView mid-flow.** A detach/attach during a POST can drop
    the response and looks like a hang or a rejection. → 🎯 skip reparenting while on an auth host.
14. **Renderer priority policy + background keep-alive.** `setRendererPriorityPolicy(IMPORTANT, !backgroundPlayback)`
    keeps the renderer alive but not visible; Google's page can stall. → 🎯 force foreground priority during auth.
15. **`loadWithOverviewMode`/zoom state.** A zoomed-out page makes Google's "Next" button land outside the tap
    target, which users report as "nothing happens". → 🎯 keep device-width viewport on auth pages (already
    true now that the desktop path is gone).
16. **`mixedContentMode = NEVER_ALLOW`** blocks any `http` subresource on a redirect chain that momentarily
    downgrades. → 🎯 `MIXED_CONTENT_COMPATIBILITY_MODE` for auth hosts only.
17. **`javaScriptCanOpenWindowsAutomatically = true` without a user gesture** can make Google's popup handler
    treat the window as script-opened and refuse. → 🎯 keep it true (needed for Google's popup flow) but do not
    auto-load auth URLs into a popup without a gesture.
18. **Popup blocked entirely when `setSupportMultipleWindows(false)`** on the popup: nested OAuth windows fail.
    → 🎯 leave as is, but verify Google's flow never needs a second nested window.
19. **`X-Requested-With` reappears after `loadUrl`/reload** on some WebView versions. → 🎯 re-apply the allow-list
    on every `onPageStarted`.
20. **`android:hardwareAccelerated` off in some OEM builds.** Not a sign-in tell, but it is the classic cause of
    a black/unpainted WebView half. → 👤 check in the device's developer options / OEM settings.

---

## B. Our navigation policy can break the flow mid-sign-in (21–36)

21. **A Google host outside the allowlist gets externalised.** The pane allows `*.google.com`, `*.gstatic.com`,
    `*.googleapis.com`, `*.googleusercontent.com`, `*.google.co.in`, `*.youtube.com`, `youtu.be`. Google also
    redirects through `*.google.<tld>` (`google.de`, `google.co.uk`), `accounts.google.co.in`,
    `*.ggpht.com`, `*.ytimg.com`, `*.gvt1.com`, `play.google.com`, `*.googleadservices.com`, an IdP domain if
    Workspace SSO is in play. Any one of them leaves the pane, the cookie never lands, and the user is back on
    a signed-out page. **This is the most likely silent failure after the UA/hints issues.** → 🎯 during an auth
    flow (`isAuthPage` true or a flow cookie present), keep *all* HTTP(S) main-frame navigation in-pane except
    an explicit deny list.
22. **Workspace SSO redirects to a third-party IdP** (Okta, Azure AD, JumpCloud). Externalised → dead end.
    → 🎯 same fix as 21 (in-pane during the flow), or a "keep this host in the pane" prompt.
23. **`UpgradeHttps` re-issues the request**, which can lose the `Set-Cookie` on the 302 that triggered it.
    → 🎯 only upgrade user-initiated top-level http loads, never redirect targets.
24. **`classifyNavigation` blocks `intent://`** links that Google's page uses to hand off to the Google app.
    → 🎯 acceptable (the offer is optional), but confirm Google's page does not treat a refused intent as a
    dead end.
25. **Blocked `javascript:`/`data:` URLs that the flow uses internally for postMessage fallbacks.**
    → 🎯 subframe/JS-initiated navigations are already allowed; only main-frame is blocked — keep it that way.
26. **`continue=` parameter we invent.** `accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com%2F`
    is a non-standard entry point; Google may prefer the flow to start from YouTube Music itself.
    → 🎯 open `https://music.youtube.com/`, let the site start sign-in, and only fall back to ServiceLogin.
27. **Sign-in started from the popup without a `window.opener` chain** → Google refuses to return the session.
    → 🎯 make sure `onCreateWindow` popups keep the opener and are not reused for a second flow.
28. **Popup close kills the callback.** If we close the popup before it reaches the final redirect, the
    `Set-Cookie` response is discarded. → 🎯 allow the popup to commit the final navigation, then reload the pane.
29. **Cookies not flushed at the right moment.** `CookieManager.flush()` only on pause/page-finished can lose a
    cookie across a fast redirect chain. → 🎯 flush on page start, page finish and every auth transition.
30. **Third-party cookie acceptance set only on the main WebView.** → 🎯 set on popup too (already true in
    `v2.1.3`, verify it stays).
31. **`databaseEnabled`/`domStorageEnabled` off in the popup** breaks Google's storage-dependent flow.
    → 🎯 enabled in `v2.1.3`; keep.
32. **`setSupportZoom(true)` + `builtInZoomControls`** can cause a double-tap zoom that swallows the first tap on
    "Next". → 🎯 `displayZoomControls=false` and `setBuiltInZoomControls(false)` on auth hosts.
33. **Our `onReceivedError` hides the real cause** behind a generic "needs internet" overlay, so a blocked host
    looks like a network failure. → 🎯 log the URL and show it.
34. **`onRenderProcessGone` destroys the WebView** and lands on "renderer closed" — mid-auth this is fatal and
    indistinguishable from a rejection. → 🎯 preserve cookies, reload the auth URL once automatically.
35. **The pane's own "signed out" refresh (`refreshAuthState`) runs every 2 s** and can flip UI to signed-out
    while the flow is still in progress. → 🎯 pause it while `isAuthPage`.
36. **`signOut()` clears `.google.com`/`.youtube.com` cookies** — if the user tapped it once, the new flow starts
    from a half-cleared state (e.g. `__Host-` cookies that cannot be deleted by name/domain). → 🎯 clear by
    visiting Google's own sign-out URL, or use `CookieManager.removeAllCookies` scoped to a dedicated
    `WebView` data directory (see 68).

---

## C. Google's server-side layer (37–52)

37. **BotGuard.** The email step is a `batchexecute` POST carrying a multi-KB `identity-signin-identifier`
    token produced by Google's BotGuard JS; if the measured environment looks embedded the server answers
    `rrk=46` and redirects to `/v3/signin/rejected` — the exact page you are seeing. 🔒 The token is
    cryptographically signed; it cannot be forged, only made to look more like a real browser. (Evidence: public
    BotGuard analysis, 2026.)
38. **A "Chrome-shaped" UA selects Google's strict path.** Multiple 2026 measurements: a UA byte-identical to
    stock Chrome is rejected 12/12 while a UA with **any** extra product token is rejected 0/12. 🎯 our `EdgA`
    token follows that finding — but only helps if 1/2/3 are also fixed, because hints still leak "Android WebView".
39. **`disallow_useragent` policy.** Google's OAuth policy forbids embedded user agents outright; the block can be
    applied per-endpoint regardless of fingerprint. 🔒
40. **Advanced Protection Program accounts** refuse anything but mainstream browsers, and often hardware keys.
    👤
41. **Workspace / Education admin policy** ("use a managed browser only") blocks embedded browsers. 👤
42. **Family Link (child) accounts** block sign-in from embedded browsers. 👤
43. **Passkey-only or security-key-only 2FA** — WebView's WebAuthn support is limited, so the challenge step
    fails and you land on a generic refusal. 👤
44. **Account flagged for unusual activity** — the same "not secure" copy is reused for risk challenges. 👤
45. **Too many attempts from one IP/device in a short window** → throttled to the rejection page. 👤 wait and retry.
46. **Wrong password / wrong recovery path attempts** can escalate to the same page. 👤
47. **Region/locale mismatch** between the account, the exit IP and the device locale. 👤
48. **reCAPTCHA/Arkose challenge hosts blocked or unsupported** in the pane → challenge never resolves. 🎯 allow
    `*.recaptcha.net`, `*.arkoselabs.com`, `*.funcaptcha.com`, `*.hcaptcha.com`, `challenges.cloudflare.com`
    in-pane during the flow.
49. **Google's "lite" vs modern sign-in page** is chosen server-side from hints; the lite page accepts more
    embedded clients. 🔒 (this is why the Electron harnesses pass when they stop pretending to be Chrome).
50. **OAuth client restrictions** (`client_id` allowlists, `redirect_uri` checks) — not applicable to plain
    YouTube sign-in, but applicable if any flow goes through a client id. 🔒
51. **A/B tests on Google's side**: the identical build can pass today and fail tomorrow. 🔒
52. **Account-level "use a supported browser" flag** set after earlier embedded attempts. 👤

---

## D. Device and environment (53–72)

53. **Outdated Android System WebView.** Google keys off the engine version; a 2026 report shows WebView 143
    refused while 158 was current. 👤 update WebView + Chrome from the Play Store.
54. **No Play Services / de-Googled ROM** — WebView cannot self-update; sign-in generally refuses. 👤
55. **Chrome disabled, force-stopped or uninstalled** (some OEMs) → WebView may be an old bundled build. 👤
56. **VPN / proxy / datacenter exit IP** raises Google's risk score. 👤 try mobile data, no VPN.
57. **Ad-blocking or DNS-filtering VPN** breaking `accounts.google.com` subresources (`/js/bg/`, `gstatic`,
    `googleusercontent`). 👤 allowlist them or disable the filter.
58. **Private DNS / custom hosts file** overriding Google hosts. 👤
59. **Device clock skew** — cookies and BotGuard timestamps fail validation. 👤 set automatic time.
60. **Captive portal / hotel Wi-Fi** injecting a login page. 👤
61. **Corporate MDM / device policy** blocking WebView sign-in. 👤
62. **Rooted device / unlocked bootloader / custom ROM** — risk signals. 👤
63. **Battery saver or OEM "app freeze"** killing the renderer mid-flow. 👤
64. **Data Saver / "lite mode"** proxying requests. 👤
65. **Low storage** — cookie DB write fails silently. 👤
66. **Low memory** — renderer killed; our pane then shows "renderer closed". 👤
67. **Split-screen / tiny pane width** — Google's page renders but the fields are off-screen or taps land wrong.
    🎯 make the auth page open full-pane (hide the keyboard, no split) even in split view.
68. **Shared WebView data directory.** All WebViews in the app share one cookie jar; a stale/partial Google
    session from earlier attempts can poison a new flow. 🎯 `WebView` on API 33+ supports per-instance
    `WebViewCompat.setWebViewRenderProcessClient`/profile APIs only partially — the practical fix is a clean
    `CookieManager` sweep of Google hosts before starting a fresh attempt.
69. **Emulator or x86 image** — Chromium/WebView-vs-device mismatches. 👤
70. **OEM WebView variants** (Samsung Internet-only devices, Xiaomi, Huawei without GMS). 👤
71. **Accessibility services / screen readers** intercepting touches. 👤
72. **Hardware keyboard / IME** not committing the email field. 👤

---

## E. YouTube Music and session side (73–86)

73. **You are looking at the desktop web home.** YouTube Music's *desktop* home has a documented blank/black
    content bug (mid-2026 reports: search bar + player work, everything else blank). 🎯 `v2.1.3` now serves the
    mobile layout, which avoids that page entirely.
74. **Half-black pane from the old viewport rewrite.** `v2.1.2` injected `width=1000` plus a CSS override into
    the page after load — a rendered sliver and an unpainted black region. 🎯 removed in `v2.1.3`; if you still
    see black, it is the Google-side page (73) or hardware acceleration (20).
75. **Signed-in state is detected by cookies** (`SAPISID`, `__Secure-3PSID`, `SID`); if Google sets only
    `__Secure-1PSID` on some flow the pane still shows "signed out". 🎯 broaden the cookie check.
76. **`music.youtube.com` may need a `www.youtube.com` visit first** for its YouTube cookies. 🎯 load
    `https://www.youtube.com/` once after a successful Google sign-in.
77. **Third-party cookie blocking on the device** ("Block third-party cookies" in Chrome settings) does not
    affect WebView, but OEM browsers' global switches sometimes do. 👤
78. **Region where YouTube Music is unavailable** — sign-in "succeeds" but the player stays empty. 👤
79. **Premium-only content** looks like a broken player. 👤
80. **Popup overlay covering the pane** makes taps on the page go nowhere (looks frozen). 🎯 auto-close the
    popup when it reaches a non-auth host.
81. **The pane's "Sign in" pill navigates in the same WebView** and replaces the page you were on; pressing Back
    can abort the flow. 🎯 open sign-in in a dedicated flow with history preserved.
82. **Our "Open in browser" menu item opens the page but not the session** — the sign-in done in Chrome never
    reaches the pane. 🔒 cookie jars are separate; do not present it as a workaround.
83. **User taps "Sign in" twice** → two flows, old nonce invalidated. 🎯 disable the pill while a flow is active.
84. **Playback service starts mid-flow** and re-parents/refreshes the WebView. 🎯 suspend it on auth pages (we do:
    `!isOnAuthPage` — verify it stays true for `consent.*`).
85. **The media-session observer injects JS on the player page**; if it runs on an auth page it could interfere.
    🎯 gated by `isWebPlayerUrl` (true only for `music.youtube.com`) — keep.
86. **Notification title sync polls `document.title`** and may rewrite state while signing in. 🎯 harmless, but
    gate on `!isAuthPage`.

---

## F. Architecture and policy limits (87–100)

87. **Google blocks embedded browsers by policy**, so any in-app Google login is a grey area that can break
    without notice. 🔒
88. **Cookies cannot be transferred from Chrome/Custom Tabs to the WebView.** There is no Android API to read
    another app's cookie jar. 🔒 (so "sign in via Chrome" cannot fix the pane)
89. **`WebSettingsCompat.setUserAgentMetadata` needs WebView 116+** — older engines keep the "Android WebView"
    brand no matter what. 👤 update WebView.
90. **`setRequestedWithHeaderOriginAllowList` needs WebView 112+** — same. 👤
91. **UA spoofing may violate Google's terms** and can put the account at risk. 👤 weigh it.
92. **TLS/HTTP fingerprint differs from the Chrome app** (BoringSSL build, ALPN/QUIC behaviour, HTTP/2 settings).
    🔒
93. **`navigator.connection` exists with zeroed values**, unlike Chrome's real estimates. 🔒 (see 7)
94. **Fonts, GPU strings and screen metrics differ** from Chrome on the same device. 🔒
95. **Timezone/locale vs exit IP inconsistency.** 👤
96. **WebView has no `chrome.runtime`, no extension APIs, no `window.chrome.loadTimes`** — several "is this
    Chrome" probes fail. 🔒
97. **WebAuthn/passkey availability** in WebView is partial, so modern challenges fail. 🔒
98. **Google can require a "supported browser" check at the account level** after repeated embedded attempts. 👤
99. **Same APK, different result per network/IP/time** — server-side experiments. 🔒
100. **Nothing in this list is guaranteed by Google**; every mitigation rides on undocumented behaviour and can
     regress with any Google front-end deploy. 🔒

---

## Ranked guess for *your* device

Given `v2.1.3` (Edge UA, mobile layout) still fails:

1. **#1 + #3 — the pane still says "Android WebView" in client hints and sends `X-Requested-With: com.zui.notes`.**
   Both are one API call each, both are visible to Google *before* JavaScript, and both are exactly what the
   successful 2026 harnesses fixed first.
2. **#2/#5/#6 — UA says Edge/Android while hints say WebView/Chrome.** Mismatch is worse than either identity alone.
3. **#21 — a Google host left the allowlist mid-flow.** Symptom looks identical: you end up on a signed-out or
   "not secure" page with no explanation.
4. **#53 — WebView version.** If the device's Android System WebView is not Play-Store-updated, Google's check
   fails regardless of UA.
5. **#37/#87 — BotGuard / policy.** If 1–4 are all fixed and it still refuses, it is server-side and no APK
   change will pass; the honest options are then (a) an account-scoped workaround like signing in on
   `www.youtube.com` first, or (b) accepting the limit.

Items 1, 3, 5, 21, 48, 67, 68 are the ones I would change in the next build, in that order — none of them
removes a feature.
