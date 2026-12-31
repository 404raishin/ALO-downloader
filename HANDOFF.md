# ALO Downloader: handoff

Current state only; history is in `CHANGELOG.md`, features and setup in `README.md`.

## Status
- Public repo, default branch `ccr-896a2864-w4t7nk`. Private-use prototype. The owner merges PRs himself.
- ALO updates itself from the GitHub releases (`AppUpdater`). v0.1.0-beta.22 is the first release signed with the owner's fixed key; later ones install over it and keep the logins.
- Windows version: same screens and queue, see `desktop/README.md` (folders, bundle, release). First test build: `windows-v0.1.0-beta.1`. Its releases must never look like the phone's (`windows-v…`, prerelease).
- Code used by both is in `shared/src/main/kotlin` and `core/`; after a change there, both `build.yml` and `desktop.yml` must pass.
- Rules: English files, one short changelog entry per change (what, why, files), short comments (only the why), saved logins must survive updates. A new database version needs a migration, or the update empties the library.

## How a download runs
`ShareActivity`/Home → `MediaPickerFlow` → `DownloadManager` → `DownloadQueueWorker` → `DownloadExecutor` → `EngineRegistry`/`EngineRouter` → `FallbackRunner` → engine → `OutputStorage`.
- Engines: yt-dlp and gallery-dl (Python 3.15 through Chaquopy), Telegram (web preview or TDLib), page scan, Instagram browser.
- Hidden browser: WebView in the `:browser` process (Android 9+), gets the saved cookies before each use.

## Instagram and Threads rules (keep these)
- Hidden browser first; for Instagram, yt-dlp and gallery-dl only when it finds no media. Threads has no other engine.
- Everything that asks the site takes a turn in `InstagramPace` (one at a time, `PaceSpeed` pauses). Files come from the file servers without a turn and without the login.
- Never set a gallery-dl delay below its own for Instagram.
- `EngineRouter.stopsAccount`: on a check, a refused login or a rate limit, no other engine, no engine update, hold the queue (`heldWith`).
- Never solve or bypass their checks; the user finishes them.
- Page scripts: `InstagramPageWork` (one post), `assets/page/profile-list.js` (lists), tested with Node.

## Verify
- `./gradlew :core:test`, `node --test tools/tests/*.mjs`, `python3 tools/check_strings.py`; everything else in GitHub Actions (emulator API 34).
- The emulator job sometimes fails because Google Play services dies, not ALO.
- Release: Actions → Build → `release_tag` (`vX.Y.Z` or `vX.Y.Z-beta.N`). Needs the `ALO_KEY*` secrets; a release without them, or that does not update over an older version (`tools/update-test.py`), fails.

- Windows: `desktop.yml` (GitHub's Windows computer); `:desktop:host:test` also runs on Linux.

## Open
- Windows, never tested: real logins (Google, Instagram), YouTube/TikTok/Reddit downloads (they refuse GitHub's addresses), sound on real speakers, Windows 10/11 itself (tests run on Windows Server 2025), OneDrive and network folders. Hidden pages tell sites that a program drives them (`navigator.webdriver`); ALO does not hide it.
- Never tested here: real logins, real Instagram pages (made-up pages only; Threads works live without a login), stories (Instagram may mark them as seen).
- Google blocks sign-in inside apps: YouTube needs a cookie import.
- gallery-dl counts "Items per profile" per sub list, so Pinterest boards and Reddit can exceed it.
