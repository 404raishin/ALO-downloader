# Changelog

What changed in each version, why, and which files. Newest first. Written so that a
person or an AI picking up the code can see what was changed without reading every diff.

## v0.1.0-beta.6 (branch `claude/fix-ig-login`)

### Instagram login page came up blank on a phone
- **Problem:** in v0.1.0-beta.5 the in-app Instagram login page (the one that saves
  cookies for gallery-dl) showed a blank page on a real phone, with no message.
- **What we found:** on the CI emulator the same page loads with its login form, with
  both the rewritten and the stock WebView user agent, so the blank page could not be
  reproduced there. On some runs Instagram answered HTTP 429 (too many requests) to the
  data-centre IP, and the WebView then showed an error page with no explanation in the
  app. The old code also silently dropped every non-http link: a page that redirects to
  `intent://…` (Meta sites do this to open their app) simply stopped where it was.
- **Changes:**
  - The login screen now shows a card when the page fails or stays empty: rate limited
    (429), refused (401/403), server error (5xx), other HTTP error, network error, or a
    page with no visible text and no input field 6 seconds after it finished loading.
    The card has **Reload** and **Try another way** (switches to the WebView's own user
    agent and opens the site's home page, which shows the login form when signed out).
    After that, it points to **Import cookies.txt** under Accounts as the last resort.
  - `intent://` links that carry a `S.browser_fallback_url` now load that web page, the
    way Chrome does, instead of leaving the page where it was.
  - `javaScriptCanOpenWindowsAutomatically` is on, and page console errors, HTTP errors
    and network errors are logged under the `WebLogin` tag.
- **Files:**
  - `core/src/main/kotlin/com/alo/downloader/core/login/LoginPageRules.kt` (new): status
    code to problem kind, blank-page rule, `intent://` fallback parsing.
  - `core/src/test/kotlin/com/alo/downloader/core/login/LoginPageRulesTest.kt` (new).
  - `app/src/main/java/com/alo/downloader/ui/accounts/LoginWebView.kt` (new): the login
    WebView's settings, shared by the screen and the tests.
  - `app/src/main/java/com/alo/downloader/ui/accounts/WebLoginScreen.kt`: problem card,
    blank check, error handlers, intent fallback, console logging.
  - `app/src/main/res/values/strings.xml`, `values-zh-rCN/strings.xml`: 8 new strings
    (`login_problem_*`, `login_try_other_way`).
  - `app/src/androidTest/java/com/alo/downloader/LiveWebLoginTest.kt` (new): opens the
    real Instagram, X and Facebook login pages and logs title, visible text, inputs,
    errors.
  - `app/src/androidTest/java/com/alo/downloader/LiveLoginScreenTest.kt` (new): opens the
    real login screen, logs whether a problem card showed and whether the page area has
    anything drawn, and saves screenshots to `Download/ALO-shots`.
  - `.github/workflows/build.yml`: new `live_tests` input to pick the live test classes;
    the live job also keeps `WebLogin` log lines and the screenshots as artifacts.
- **Still open:** not yet confirmed on Ryan's phone. If the card says "too many
  requests", Instagram is limiting that network; if the page is blank with no card, the
  WebView drew nothing even though the page loaded.

## v0.1.0-beta.5 (PR #1, released 2026-12-16)

### Engines update themselves when a download fails
- **Problem:** the APK ships yt-dlp 2025.11.12. Instagram reels failed with it, while the
  current yt-dlp worked. The engine update check only ran a day after install.
- **Changes:** when a download fails in a way a newer engine may fix (not network,
  storage, cancel, geo block or expired cookies) and yt-dlp or gallery-dl was used, ALO
  updates both engines (at most once every 6 hours) and retries once. The first
  background engine check now runs 15 minutes after first launch instead of a day.
- **Files:** `core/.../update/SelfUpdatePolicy.kt` (new) and its test;
  `app/.../download/DownloadExecutor.kt`; `app/.../update/EngineUpdater.kt`
  (`updateForRetry`, busy allowance); `app/.../update/EngineUpdateWorker.kt`;
  `app/.../data/settings/SettingsRepository.kt` (`lastEngineSelfUpdate`);
  `app/.../di/AppEntryPoint.kt`.

### Share links with odd characters
- **Changes:** `LinkExtractor.normalize()` percent-encodes `| ^ { } \` and spaces, so
  share texts containing them are still recognised as links.
- **Files:** `core/.../link/LinkExtractor.kt`, `core/.../link/LinkExtractorTest.kt` (new
  cases for real Instagram, X, Facebook, TikTok and Bilibili share texts).

### Real-site tests
- **Changes:** `LiveShareTest` queues real public videos exactly like the share sheet
  (YouTube, X, Instagram, Facebook, TikTok, Vimeo, Reddit), logs one verdict line per
  site and deletes the files. `tools/live-probe.sh` checks the same links with desktop
  yt-dlp. The CI live job runs both.
- **Results (CI emulator):** X, Instagram reels and Facebook download end to end.
  YouTube, Reddit and TikTok block GitHub's data-centre IPs (desktop yt-dlp too); Vimeo
  needs a login.
- **Files:** `app/src/androidTest/.../LiveShareTest.kt` (new), `tools/live-probe.sh`
  (new), `.github/workflows/build.yml`, `README.md`, `HANDOFF.md`.
