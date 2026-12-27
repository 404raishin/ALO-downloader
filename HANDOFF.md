# ALO Downloader: handoff

Current state only; history is in `CHANGELOG.md`, features and setup in `README.md`.

## Status
- Public repo, default branch `ccr-896a2864-w4t7nk`. Private-use prototype. The owner merges PRs himself.
- Branch `claude/full-review`: full review of the app, test build v0.1.0-beta.18.
- Rules: English files, one short changelog entry per change (what, why, files), short comments (only the why), saved logins must survive updates.

## How a download runs
`ShareActivity`/Home → `MediaPickerFlow` → `DownloadManager` → `DownloadQueueWorker` → `DownloadExecutor` → `EngineRegistry`/`EngineRouter` → `FallbackRunner` → engine → `OutputStorage`.
- Engines: yt-dlp and gallery-dl (Python 3.15 through Chaquopy), Telegram (web preview or TDLib), page scan, Instagram browser.
- Hidden browser: WebView in the `:browser` process (Android 9+), gets the saved cookies before each use.

## Instagram rules (keep these)
- Posts and reels: hidden browser first when logged in; yt-dlp and gallery-dl only when it finds no media.
- One task at a time, paced by `SitePace`. Never set a gallery-dl delay below its own for Instagram.
- `EngineRouter.stopsAccount`: on a check, a refused login or a rate limit, no other engine, no engine update, hold the queue.
- Never solve or bypass Instagram's checks; the user finishes them.

## Verify
- `./gradlew :core:test`, `python3 tools/check_strings.py`; everything else in GitHub Actions (emulator API 34).
- The emulator job sometimes fails because Google Play services dies, not ALO.
- Release: Actions → Build → `release_tag` (`vX.Y.Z` or `vX.Y.Z-beta.N`).

## Open
- Owner: run `bash tools/setup-signing.sh` once. Until then every beta needs an uninstall, which deletes logins.
- Never tested here: real logins and real Instagram, X, YouTube or Telegram downloads on a phone.
- Google blocks sign-in inside apps: YouTube needs a cookie import.
- Profile links download everything; a limit is not decided. The proxy does not cover login pages or the hidden browser.
