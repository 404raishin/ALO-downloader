# ALO Downloader: session handoff

## Repo and status
- Repo: `404raishin/ALO-downloader` (public), branch `ccr-896a2864-w4t7nk`; all work is committed and pushed.
- Latest test release: **v0.1.0-beta.2** (pre-release, signed with the debug key):
  https://github.com/404raishin/ALO-downloader/releases/tag/v0.1.0-beta.2
- Package `com.alo.downloader` (debug builds: `.debug`), `versionCode` 2, `versionName` 0.1.0.
- Licence GPLv3. Distributed only via GitHub Releases and F-Droid, never Google Play.

## Stack
- Kotlin, Jetpack Compose, Material 3 with dynamic color; MVVM, Hilt, Room, DataStore, Coroutines/Flow, WorkManager.
- AGP 8.13.0, Gradle 8.14.3, Kotlin 2.2.21, KSP 2.2.21-2.0.4, Hilt 2.57.2, Compose BOM 2025.06.00.
- compile/target SDK 36, minSdk 24.
- Engines:
  - yt-dlp via `io.github.junkfood02.youtubedl-android` 0.18.1 (library + ffmpeg + aria2c).
  - gallery-dl 1.32.22 via Chaquopy 17.1.0 on Python 3.11.
  - TDLib via `dev.g000sha256:tdl-coroutines-android` 10.0.0.
- ABIs: arm64-v8a, armeabi-v7a, x86_64, with ABI splits plus a universal APK. The arm64 APK is about 91 MB.

## Modules
### `core/` (pure Kotlin, 73 unit tests)
- Models: `Platform`, `DownloadOptions` and its JSON codec, `FailureReason`.
- `EngineRouter`, `FallbackRunner`, `ErrorClassifier`.
- `YtDlpArgs`, `GalleryDlArgs`, `CommandLine` (template tokenizer).
- `NetscapeCookies`, `MediaInfoParser` (yt-dlp JSON), `QueuePlanner`.
- Telegram link and embed parsers, `Versions` and the PyPI parser.

### `app/`
- `data/`: Room (tasks, files, templates), DataStore settings, `CookieVault` (EncryptedSharedPreferences).
- `download/`: `DownloadManager`, `DownloadExecutor` (queue loop), `DownloadQueueWorker` (foreground, dataSync), notifier, `OutputStorage` (MediaStore `Download/ALO/<Platform>` or SAF).
- `engine/`: `ytdlp/` and `gallerydl/`. The Kotlin↔gallery-dl bridge is `app/src/main/python/alo_gallerydl.py`.
- `telegram/`: `TdlibSession`, `TelegramEngine`, `TelegramRepository`.
- `update/`: `EngineUpdater` and the weekly worker.
- `share/`: `ShareActivity`, which handles share, PROCESS_TEXT and the clipboard action.
- `shortcut/`: Quick Settings tile and home-screen widget.
- `ui/`: home, library (list and grid), viewer (Media3), configure sheet, settings, accounts and web login, templates, Telegram login, engines, diagnostics.

### Strings
- English and Simplified Chinese.
- `tools/add_strings.py` adds keys to both languages.
- `tools/check_strings.py` checks they stay in sync and runs in CI.

## CI (`.github/workflows/build.yml`)
- `build`: string check, unit tests, `assembleDebug`, debug APK uploaded as an artifact.
- `instrumented`: 12 tests on an API 34 x86_64 emulator, using fixtures in `testdata/` fetched from the commit under test. Covers the engines, MediaStore, the cookie vault, a UI smoke test, and the full pipeline end to end.
- `release-smoke`: installs the minified release APK on an emulator, shares two links to it via `tools/release-smoke.sh`, checks both files arrive, and prints logcat.
- Publishing a release: **Actions → Build → Run workflow** with a `release_tag`; a `-` in the tag marks it as a pre-release. Pushing tags from the cloud session is blocked.
- Signing secrets: `ALO_KEYSTORE_BASE64`, `ALO_KEYSTORE_PASSWORD`, `ALO_KEY_ALIAS`, `ALO_KEY_PASSWORD`.

## Bugs found by the emulator tests (fixed)
- Chaquopy's `PYTHONPATH` broke yt-dlp's child Python. Fixed by unsetting the `PYTHON*` variables after Chaquopy starts.
- The weekly update job replaced yt-dlp while a download was running. Fixed with a one-day initial delay; updates are refused or postponed while downloads run.
- The bundled yt-dlp reported no version. Fixed by running `yt-dlp --version` and caching the result.

## Open issue
- **Reported on the user's real phone (beta.1):** "yt-dlp / gallery-dl can't load", and a pasted link doesn't work.
- **What is known:** the release APK works on the emulator for direct links.
- **Added in beta 2:**
  - Recognition of links without `https://`.
  - Engine start errors shown on the Engines screen.
  - Settings → About → Diagnostics: a copyable report with device, Android version, ABIs, page size, engine versions or errors, and recent failures.
- **Next step:** ask the user to install beta 2 and paste the Diagnostics report, plus the link or site they used. Then fix based on what it shows.
- **Beta 2 on the phone:** engines load, but a YouTube Shorts download sat at "Downloading" with an indeterminate bar.
  - Cause (likely, not reproduced: YouTube is unreachable from the sandbox): the bundled yt-dlp 2025.11.12 solves YouTube's JS challenges with the bundled QuickJS, and youtubedl-android adds `--no-cache-dir` unless a cache dir is passed via `addOption`. So every run parsed the full player in QuickJS, which takes minutes on a phone.
  - Fix: `--cache-dir` set to `cacheDir/yt-dlp` (download and info fetch), so the preprocessed player is reused.
  - The queue card now shows the stage (reading page / solving JS challenge / downloading / merging / finishing) and yt-dlp's last output line, through the in-memory `LiveStatus`.
  - The percentage is now also parsed from `ETA Unknown` lines, which the library ignores.

## Remaining TODO / known issues
- gallery-dl runs only one job at a time (single interpreter).
- Joining Telegram chats from invite links is not supported, by design.
- F-Droid submission is not done yet; the fastlane metadata and icon exist.
- Not yet tested on a real phone against real sites.
- APKs are large.
- Google blocks sign-in inside the in-app browser, so YouTube login needs a `cookies.txt` import.
- Android 15 limits dataSync foreground services to about 6 hours a day.

## Logo
- The user's glossy blue "A" logo, cleaned of edge specks, on a navy `#0A1634` adaptive icon.
- Also in `docs/logo.png`, `drawable-nodpi/alo_logo.png` and the fastlane icon.

## Speed / Instagram round (after beta 3)
- YouTube: tries the JS-free `android_vr,android_sdkless` clients first (`YtDlpArgs.fastYoutubeArgs`); falls back to defaults unless the failure is login / bot check / rate limit.
- aria2c: our `--external-downloader-args` used to drop the library's `--ca-certificate` (yt-dlp keeps only the last one) → errorCode=1 on every HTTPS host. Fixed; one retry without aria2c on aria2c errors.
- gallery-dl: `-o sleep-429=0` so a 429 fails at once instead of 4 × 60 s of sleeping.
- Instagram "redirect to login page" → LOGIN_REQUIRED; rate-limit errors on web-login platforms also offer the login button.
- `live_sites` workflow input: `LiveSiteTest` downloads real YouTube/Instagram links on the emulator and logs timings (tag `ALO-LIVE`). GitHub runner IPs get YouTube's bot check and Instagram 429s, so it only shows the extraction path and timings, not end-to-end success.

## Live-site round and self-healing engines (December 2026, branch `claude/finish-alo`)
- `LiveShareTest` queues public videos from X, Instagram, Facebook, YouTube, TikTok, Vimeo and
  Reddit through `DownloadManager` like the share sheet, logs `#####` verdicts and deletes the
  files. `tools/live-probe.sh` runs desktop yt-dlp on the same links from the runner first, so a
  site's IP block can be told apart from an ALO bug.
- Finding: the bundled yt-dlp 2025.11.12 failed on the Instagram reel that current yt-dlp gets.
  Fix: `SelfUpdatePolicy` + `EngineUpdater.updateForRetry()`: a failed download (not network,
  storage, geo, cookie expired or cancel) updates both engines once, at most every 6 h, only when
  it is the only running task and auto-update is on, then retries. The weekly worker now starts
  15 min after first launch. After this, X, Instagram and Facebook (video, reel, watch link) all
  download on the emulator.
- Blocked from CI only: YouTube bot check, Reddit 403, TikTok IP block. Vimeo needs login.
- Links with `| ^ { } \ space` are percent-encoded instead of dropped.
- Speed: no CPU hot path in ALO's code (see README); a Rust rewrite was considered and not done.

## yt-dlp inside Chaquopy, Python 3.15 and browser impersonation (December 2026, branch `claude/py315-engine`)
### What changed and why
- yt-dlp now runs in the app's own Chaquopy Python 3.15 (`app/src/main/python/alo_ytdlp.py`,
  per-thread output routing in `alo_streams.py`) instead of youtubedl-android's Python 3.12
  child process. youtubedl-android stays only as the source of ffmpeg, aria2c and QuickJS
  (`engine/ytdlp/NativeTools.kt` unpacks their shared libraries and CA bundle).
- `YtDlpRuntime`: runs, progress hook, cancel (async KeyboardInterrupt plus killing child
  processes), cookies and proxy via the usual options, `--cache-dir`, `--ffmpeg-location`,
  `--js-runtimes quickjs:<libqjs.so>`. A cancel is only sent to Python when the coroutine was
  cancelled before the run returned.
- In-app yt-dlp updates download the official zipapp (`core/update/GitHubRelease.kt`,
  `update/EngineUpdater.kt`); Python imports the newest zipapp and falls back to the bundled copy.
- Browser impersonation: arm64 builds bundle curl_cffi 0.17.1 with our own cffi 2.1.1 wheel
  (`app/wheels/`). `core/engine/Impersonation.kt` parses `--list-impersonate-targets` and,
  for failures the classifier calls SITE_BLOCKED (no impersonate target, Cloudflare/anti-bot
  403), gives the retry options `--impersonate chrome` (plus `--extractor-args
  generic:impersonate` when yt-dlp suggests it). `YtDlpEngine` and `MediaInfoFetcher` retry once
  when `YtDlpRuntime.canImpersonate()`; x86_64 builds have no curl_cffi and never retry.
- Diagnostics report and engine versions show the curl_cffi version.
- Settings > Engines has "Restore bundled yt-dlp": it deletes downloaded zipapps and reloads
  the yt-dlp inside the APK (`EngineUpdater.resetYtDlp`, now run off the main thread).
- The "site blocked" hint now says ALO already retried as a browser (English and Chinese).
### Tests and CI
- Core: `ImpersonationTest`, `GitHubReleaseTest`, `YtDlpOutputTest` additions.
- Instrumented: the engine tests run the in-process yt-dlp (parallel runs, cancel, zipapp
  updates, QuickJS self check, media info). `ytDlpListsImpersonateTargetsWhenCurlCffiIsBundled`
  runs only when `BuildConfig.CURL_CFFI_BUNDLED` (arm64) and is skipped on the x86_64 emulator;
  `ytDlpHasNoImpersonationWithoutCurlCffi` covers the x86_64 side.
- `tools/check_apk_python.py` runs in the build job on the arm64 APKs: it proves yt-dlp,
  curl_cffi, `curl_cffi.libs` and `_cffi_backend` are bundled, are AArch64 ELF files and need
  only libraries the APK or Android provides. No arm64 emulator runs in CI, so curl_cffi is
  never imported for real there.
- The instrumented job prints the engines' logcat lines after the tests.
- `arm64-python` job (GitHub arm64 runner): `tools/arm64/run-bionic-check.sh` runs the arm64
  debug APK's Python packages with Chaquopy's Python 3.15 for arm64-v8a inside a Termux
  container (Android's libc, no emulator). Through `alo_ytdlp.py` it checks that curl_cffi
  imports, yt-dlp lists Chrome targets, a fake Cloudflare challenge blocks a plain download
  but not one with ALO's retry options, and an HTTPS download as Chrome works.
### Files
`app/src/main/python/alo_ytdlp.py`, `alo_streams.py`, `alo_gallerydl.py`;
`app/src/main/java/com/alo/downloader/engine/python/EmbeddedPython.kt`;
`engine/ytdlp/{YtDlpRuntime,YtDlpEngine,MediaInfoFetcher,NativeTools}.kt`;
`update/EngineUpdater.kt`; `ui/settings/{DiagnosticsScreen,EnginesScreen}.kt`;
`core/.../engine/{Impersonation,YtDlpArgs,YtDlpOutput}.kt`; `core/.../update/GitHubRelease.kt`;
`app/build.gradle.kts`; `.github/workflows/build.yml`; `tools/check_apk_python.py`;
`tools/arm64/{run-bionic-check.sh,launcher.c,bionic_check.py}`; README; strings.
