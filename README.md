<p align="center"><img src="docs/logo.png" width="128" alt="ALO Downloader logo"></p>

# ALO Downloader

[![Build](https://github.com/404raishin/ALO-downloader/actions/workflows/build.yml/badge.svg)](https://github.com/404raishin/ALO-downloader/actions/workflows/build.yml)
[![License: GPL v3](https://img.shields.io/badge/License-GPLv3-blue.svg)](LICENSE)

**ALO** is an all-in-one media downloader for Android. Tap **Share** in Instagram, X, YouTube,
Telegram or your browser, pick **ALO**, and the download starts by itself. ALO detects the
link, picks the right engine (yt-dlp, gallery-dl or Telegram), falls back to another engine
if the first one fails, and saves the files to `Download/ALO/<Platform>`.

Its design and feature set take inspiration from the open-source YouTube downloader Seal,
extended to many platforms. All code, the name and the logo are original.

> **Distribution:** ALO is published **only on GitHub Releases and F-Droid**. It is not, and
> will not be, on Google Play. Any other source is unofficial.

---

## Features

### Downloading (Seal-style core)
- Share-sheet, text-selection ("Download with ALO") and clipboard links start downloads automatically
- Optional format sheet before downloading: video/audio, quality presets, exact video and
  audio streams, subtitles, playlist item selection, engine override and scheduled start time
- Audio extraction (MP3, M4A, Opus, FLAC, WAV) with square album-art cover
- Subtitles (manual and auto-generated, language filter, embed or SRT file)
- Embedded thumbnail, metadata and chapters
- Playlists and batch downloads (paste or share several links at once)
- SponsorBlock: mark segments as chapters or remove them
- Custom command templates for yt-dlp or gallery-dl (add to or replace ALO's options)
- History / library with search and filters, archive-based de-duplication
  (yt-dlp `--download-archive`, gallery-dl SQLite archive)
- Speed limit, proxy (HTTP/SOCKS), concurrent downloads, concurrent fragments, aria2c,
  force IPv4, Wi-Fi-only mode
- Notifications with progress and pause / resume / cancel / retry buttons
- Settings for appearance, download, network, storage, accounts, engines and about

### Routing layer
| Link | First engine | Fallback |
|---|---|---|
| YouTube, Vimeo, Twitch, SoundCloud, Bilibili, TikTok videos, Facebook videos, Reddit videos | yt-dlp | gallery-dl |
| Instagram posts, carousels, reels (logged in) | ALO's built-in browser | gallery-dl / yt-dlp |
| Instagram profiles, stories, highlights (logged in); Threads profiles | ALO's built-in browser lists them, you pick | none after a refusal |
| Threads posts | ALO's built-in browser | none |
| Instagram reels / TV (not logged in) | yt-dlp | gallery-dl |
| Instagram stories, profiles, posts (not logged in) | gallery-dl | yt-dlp |
| X status links | yt-dlp (video) | gallery-dl (images) |
| X profiles / media tabs | gallery-dl | yt-dlp |
| Pinterest, Pixiv, DeviantArt, Imgur, Flickr, Tumblr, Weibo, Reddit galleries, TikTok photo posts, direct image links | gallery-dl | yt-dlp |
| `t.me` posts | Telegram | yt-dlp |
| Anything else | yt-dlp | gallery-dl |

- Automatic fallback; the error shown is the most actionable one across engines
- Last layers for general websites nobody supports: gallery-dl's generic extractor (reads the
  page's HTML for pictures and media files), then the **page scan**: ALO opens the page in its
  background browser (with your ALO logins), collects every picture and video it shows or loads
  and lets you tick the ones to download. Page-scan results may be lower quality than the
  originals. It runs automatically in the item picker, or from "Find media in page" on a failed
  task card. Each grab is saved in `<download folder>/<domain>/<page title + date>/`; the picker lets you
  rename that folder, and Settings > Download > "Folders for picked website items" turns it off. The
  normal picker for websites (items listed by yt-dlp or gallery-dl) has the same folder field.
- Profile, board and channel links: 50 items per go (Settings > Download > "Items per profile"), then
  "Continue" on the finished card
- Instagram and Threads downloads run one at a time with random pauses (Settings > Engines: Steady,
  Normal, Fast; faster means a higher chance of being flagged). When Instagram asks for a check or
  refuses the login, ALO stops and holds the rest until you have dealt with it
- Settings > Engines > Download methods: switch yt-dlp, gallery-dl, Instagram in the built-in browser and the page scan on or off;
  a method that is off is skipped (all on by default)
- One unified queue for every engine (Room database + foreground WorkManager worker)
- Per-platform folders: `Download/ALO/Instagram`, `ALO/X`, `ALO/YouTube`, … via MediaStore
  (Android 10+), the public Download folder (Android 7–9), or any folder chosen with the
  Storage Access Framework. Per-platform sub-folders can be switched off.

### Private content
- Built-in WebView login per platform; cookies are captured automatically once the session
  cookie appears
- Cookie import from `cookies.txt` (Netscape format) or JSON (Cookie-Editor, EditThisCookie,
  Playwright/Puppeteer and similar exports), split per platform automatically
- Per-platform storage with refresh and clear, encrypted with EncryptedSharedPreferences
  (AES-256, key in the Android Keystore); cookies are written to a short-lived file only
  while a download runs
- Clear failure reasons (login required, login expired, private, rate limited, geo-blocked,
  not found, unsupported…) with a one-tap **Log in** button
- Instagram login shows a warning to use a secondary account

### Telegram
- Public channel posts: parsed from Telegram's public web preview, no account needed
- Whole channels (`t.me/name`): the newest posts with media (limit in Settings → Download);
  via the web preview without an account, or via TDLib when logged in
- Invite links (`t.me/+…`) for chats your account already belongs to (ALO never joins chats)
- Private channels and groups, documents and large files: TDLib user login with **your own**
  API ID / hash from [my.telegram.org](https://my.telegram.org/apps); the local TDLib
  database is encrypted with a random key stored in the encrypted vault

### Engine updates
- One-tap update of **yt-dlp** (stable or nightly channel): the official zipapp is downloaded
  from yt-dlp's GitHub release, its SHA-256 is verified and the embedded Python imports it ahead
  of the bundled copy (a copy that does not import is dropped)
- One-tap update of **gallery-dl**: the newest wheel is downloaded from PyPI, its SHA-256 is
  verified and the embedded Python loads it ahead of the bundled copy (can be reverted)
- Optional weekly automatic update on Wi-Fi (the first check runs 15 minutes after the
  first launch, because the engines inside an APK are often months old)
- **Self-healing downloads:** when a download fails in a way a newer engine may fix
  (anything but network, storage, geo-block or cancel), ALO updates yt-dlp and gallery-dl
  once and retries the task. At most every 6 hours, only when no other download is running,
  and only with automatic updates switched on

### Extras
- In-app gallery (grid with video thumbnails) and viewer/player (zoomable images, Media3
  for video and audio, share / open with)
- Quick Settings tile and home screen widget: download the link in the clipboard
- Scheduled downloads (pick a start time in the format sheet)
- Material 3 / Material You dynamic color, fallback palettes, dark and pure-black themes
- English and Simplified Chinese UI, switchable in-app

---

## Installing

Download the APK from [Releases](https://github.com/404raishin/ALO-downloader/releases):

| APK | Devices |
|---|---|
| `…-arm64-v8a-release.apk` | 64-bit ARM phones and tablets (almost all from the last ~8 years) |

The app is **64-bit ARM (arm64-v8a) only**: it embeds Python 3.15 through Chaquopy, which has
no 32-bit ARM build, and curl_cffi (browser impersonation) only ships for arm64. Older 32-bit
phones (armeabi-v7a) are no longer supported; they can keep using an older release.

Requires Android 7.0 (API 24) or newer. Every push to the repository also produces debug
APKs as a workflow artifact on the [Actions](https://github.com/404raishin/ALO-downloader/actions) tab.

---

### On Windows

1. Download `ALO-windows-v…-x64.msi` from the [releases](https://github.com/404raishin/ALO-downloader/releases) and open it. It installs for your user only, without administrator rights.
2. The file is not signed, so Windows warns about an unknown publisher: More info → Run anyway.
3. Or unpack the `-portable.zip` and start `ALO.exe`; that copy shows new versions but does not install them.

It needs Windows 10 or 11 (64-bit) and, for logins and Instagram, Edge or Chrome. How it is built: [desktop/README.md](desktop/README.md).

## Building

Requirements: JDK 17, Android SDK with platform 36, and **Python 3.15 on `PATH`** (Chaquopy
17.2 embeds Python 3.15 and uses the matching host Python at build time to `pip install`
packages into the APK).

The build is arm64-v8a only by default. Pick other ABIs with the `alo.abis` Gradle property
(a comma-separated subset of `arm64-v8a,x86_64`), e.g. for the x86_64 emulator:
`./gradlew -Palo.abis=x86_64 assembleDebug`. curl_cffi is only bundled when the ABIs are
exactly `arm64-v8a` and a cp315 arm64 `cffi` wheel is in `app/wheels/`; otherwise the build
skips it with a warning.

```bash
./gradlew :core:test          # fast JVM unit tests (engine args, router, cookies, queue, …)
./gradlew assembleDebug       # APKs in app/build/outputs/apk/debug/
./gradlew connectedDebugAndroidTest   # on a device/emulator: real engines, storage, UI smoke test
python3 tools/check_strings.py  # English / Chinese strings stay in sync
```

### CI
`.github/workflows/build.yml` runs on every push and pull request: string check, unit tests,
arm64 `assembleDebug` and `assembleRelease`, and uploads the debug APK as an artifact. A second
job builds with `-Palo.abis=x86_64`, boots an API 34 x86_64 emulator and runs the instrumented
tests, which download the tiny fixtures in `testdata/` with the real bundled yt-dlp, ffmpeg and gallery-dl. Pushing a tag `v*` additionally
builds `assembleRelease` and creates a GitHub Release with the arm64-v8a APK and `SHA256SUMS.txt`.
You can also publish a release without pushing a tag: **Actions → Build → Run workflow**, enter
a tag such as `v0.1.0-beta.2` in *release_tag* (a `-` in the tag marks it as a pre-release).

Tags are `vX.Y.Z` or `vX.Y.Z-beta.N`; the app's version comes from the tag.

Release signing uses these repository secrets. `bash tools/setup-signing.sh`, run once on your own
computer, creates the key and stores them; back up `~/alo-signing`. Without them a release
build fails: another key could not update the installed app, and uninstalling deletes its logins.

| Secret | Content |
|---|---|
| `ALO_KEYSTORE_BASE64` | `base64 -w0 release.jks` |
| `ALO_KEYSTORE_PASSWORD` | keystore password |
| `ALO_KEY_ALIAS` | key alias |
| `ALO_KEY_PASSWORD` | key password |

Locally you can put the same values into `keystore.properties` (`storeFile`, `storePassword`,
`keyAlias`, `keyPassword`); it is git-ignored.

> **Note on how this project was built.** The cloud sandbox used to write this code could not
> reach Google's Maven repository or download the Android SDK. The pure-Kotlin `:core` module
> (and the Python bridge and TDLib wrapper) were compiled and tested locally; the Android app
> itself is compiled, tested and packaged by GitHub Actions, where all four phases built green.

### Testing with real sites
**Actions → Build → Run workflow** with *live_sites* ticked runs two more checks on an
emulator, as a report (they never fail the build):

- `tools/live-probe.sh` asks desktop yt-dlp about every test link from the runner itself.
- `LiveShareTest` queues the same public links exactly like the share sheet does (default
  options, router, fallback, MediaStore), one test per platform, logs a one-line verdict per
  link under the `ALO-LIVE` tag (`grep '#####'` in the job log) and deletes the files again.

The test links are public videos from official accounts (SpaceX, CNN, the first YouTube
video, and so on). If the desktop probe fails on a link too, the site refused GitHub's data
centre IP (YouTube's "confirm you're not a bot", Instagram 401/429, Reddit 403, TikTok "IP
blocked"); that says nothing about ALO on a phone. If the probe works and ALO fails, it is
an ALO bug.

### Project layout
```
core/   pure Kotlin, no Android: models, EngineRouter, FallbackRunner, ErrorClassifier,
        yt-dlp / gallery-dl argument builders, cookies.txt and JSON cookie parsers, command tokenizer,
        yt-dlp JSON parser, queue planner, Telegram link/embed parsers, version helpers
app/    Android app (MVVM + Hilt + Room + DataStore + Coroutines/Flow + WorkManager)
  data/        Room (tasks, files, templates), DataStore settings, encrypted cookie vault
  download/    DownloadManager (API), DownloadExecutor (queue), worker, notifications, storage
  engine/      yt-dlp and gallery-dl engines, both in Chaquopy's Python; ffmpeg, aria2c and
               QuickJS come from youtubedl-android; EngineRegistry
  telegram/    TDLib session, Telegram engine and repository
  update/      engine updater and weekly worker
  share/       share-sheet / clipboard entry point
  shortcut/    Quick Settings tile and home screen widget
  ui/          Jetpack Compose screens (home, library, viewer, settings, accounts, …)
  src/main/python/alo_gallerydl.py   bridge between Kotlin and gallery-dl
  src/main/python/alo_ytdlp.py       bridge between Kotlin and yt-dlp (runs, progress, cancel, updates)
```

---

## Cookie guide (private content)

Some content is only visible when logged in: private Instagram accounts you follow, X
accounts behind a login wall, age-restricted or members-only YouTube videos, Bilibili HD
streams, and so on. ALO uses *your* session cookies to fetch them.

**Option A – log in inside ALO (easiest)**
1. Settings → **Accounts and cookies** → pick the platform → **Log in**
   (or tap **Log in to …** on a failed download).
2. Log in normally in the built-in browser. When ALO sees the session cookie it shows
   *“Logged in. Tap to save and close”*. Tap **Save** at any time to store the cookies.
3. Retry the download.

**Any other website.** Settings → **Accounts and cookies** → **Other websites** →
**Log in to any website**, type the site's address (e.g. `example.com`) and log in there.
The built-in browser has an address bar. Tap **Save** when you are logged in: ALO keeps the
cookies of the pages you visited on that site (only that site, e.g. `example.com` and
`www.example.com`) and uses them when you download from it. Each saved site is listed under
*Other websites* with **Log in** and **Clear**. Typing the address of a platform in the list
above (e.g. `instagram.com`) opens that platform's own login instead. "Sign in with Google"
still can't work inside the app, so use the site's own email and password.

**Option B – import cookies**
1. On a computer, log in to the site and export its cookies with a browser extension, either
   in **Netscape** format (`cookies.txt`, e.g. *Get cookies.txt LOCALLY*) or as **JSON**
   (e.g. *Cookie-Editor* → Export → JSON). Export only the sites you need.
2. Copy the file to the phone, then Settings → **Accounts and cookies** → **Import cookies**.
   ALO tells the two formats apart by their content.
3. Cookies are sorted to the right platform by domain; unknown domains go to *Other*.

This is the recommended way for **YouTube**: Google often refuses sign-ins inside embedded
browsers.

**Refresh / clear.** *Refresh* re-reads the built-in browser's session (and opens the login
page if it has expired). *Clear and log out* deletes the stored cookies and logs the built-in
browser out of that site.

**Errors.** *Login expired* means cookies were sent but the site rejected them – log in again.
*Rate limited* means the site is throttling you – wait, lower concurrent downloads, or raise
the gallery-dl request delay in Settings → Network.

> ⚠️ **Instagram:** frequent automated downloads can trigger rate limits, checkpoints or even
> a ban on the logged-in account. **Use a secondary account**, never your main one.

Security: cookies are stored encrypted (EncryptedSharedPreferences), are excluded from
Android backups, never leave the device, and are written to a temporary file only while a
download is running.

### Telegram login
Settings → Accounts and cookies → **Telegram account**. Create an application on
[my.telegram.org/apps](https://my.telegram.org/apps), enter its **API ID** and **API hash**,
then your phone number, the login code and (if enabled) your two-step verification password.
Public posts never need this.

### Command templates
Settings → **Command templates**. A template is a list of extra yt-dlp or gallery-dl
arguments, e.g. `-f "bv*[height<=720]+ba" --embed-chapters` or `--range 1-10`. ALO always
adds the URL, the output folder, cookies and the archive itself. Turn on *Replace ALO
options* to use only your arguments for format selection and post-processing.

---

## Status

### Done
- **Phase 1** – Gradle Kotlin DSL + version catalog, Material 3 theme with dynamic color,
  share intent, yt-dlp integration, unified queue (Room + foreground WorkManager),
  notifications with pause/resume/cancel/retry
- **Phase 2** – format/quality sheet, audio-only, subtitles, thumbnail/metadata/chapters,
  playlists and batches, SponsorBlock, command templates, library/history, archive
  de-duplication, speed limit/proxy/concurrency/Wi-Fi only, settings screens, cookie system
  (WebView login, cookies.txt import, encrypted per-platform storage, refresh/clear, clear
  error reasons with login shortcut, Instagram warning), English + Simplified Chinese
- **Phase 3** – gallery-dl via Chaquopy, routing layer with automatic fallback,
  per-platform folders via MediaStore or SAF
- **Phase 4** – Telegram (public posts without login, private chats via TDLib), one-tap
  yt-dlp and gallery-dl updates with weekly auto-update, in-app gallery and player,
  Quick Settings tile, home screen widget, scheduled downloads
- GitHub Actions: debug APK artifact on every push, signed release + GitHub Release on tags
- Unit tests for the core modules (engine argument builders, error classifier, router,
  fallback runner, cookies, download queue planner, Telegram parsers, …)

- Instrumented tests on an emulator in CI: real engines (yt-dlp download and MP3 extraction
  with ffmpeg, gallery-dl, engine fallback), MediaStore publishing, the encrypted vault, a UI
  smoke test, and an end-to-end run from DownloadManager through the queue worker to
  `Download/ALO/Other`
- Pause/resume keeps partial files: yt-dlp and gallery-dl continue their `.part` files, TDLib
  resumes from its cache, public Telegram media resumes with HTTP Range

### Not done yet (TODO)
- Parallel gallery-dl jobs (one embedded interpreter, so gallery-dl tasks run one at a time;
  yt-dlp and Telegram tasks still run in parallel)
- Joining Telegram chats from invite links (deliberately left out; join in Telegram first)
- F-Droid submission (fastlane metadata is included; see known issues)

### Real-site results (CI emulator, December 2026)
Public videos queued the way the share sheet does, after ALO updated its engines itself
(the APK bundles yt-dlp 2025.11.12 and gallery-dl 1.32.17; the Instagram reel failed with
those and worked after the automatic update):

| Platform | Result | Note |
|---|---|---|
| X (`x.com` and `twitter.com` links) | ✅ | 17 MB clip in 14 s; a 1.3 GB 4K broadcast in 206 s |
| Instagram reel | ✅ | 2.3 MB in 7 s (yt-dlp); gallery-dl gets 401 without login |
| Facebook video, reel, `watch/?v=` link | ✅ | 6–8 s each |
| YouTube video and Short | ⛔ CI only | "Confirm you're not a bot": YouTube refuses GitHub's IPs, desktop yt-dlp too |
| Reddit, TikTok | ⛔ CI only | Data-centre IP blocked (403 / "IP address is blocked"), desktop yt-dlp too |
| Vimeo | ⛔ | Vimeo now asks for a login for this video, desktop yt-dlp too |

Where a single Instagram download's 6.3 s go: 1.5 s starting yt-dlp's Python, 4.5 s waiting
for Instagram and its CDN, 0.3 s for ffmpeg's merge and the metadata. ALO's own Kotlin code
(queue, routing, storage) adds well under a second, so there is no CPU hot path to move to
native code; speed is set by the network and the engines.

### Known limitations: Instagram private accounts (tested on a phone, v0.1.0-beta.6)
Tested by the owner on a real phone, signed in through the in-app Instagram login.
- **Login:** works. The login page opens and the cookies are saved.
- **Pictures from private accounts:** download.
- **Videos from private accounts:** do not download at the moment.
- **Stories from private accounts:** do not download at the moment.

The video and Story failures are most likely caused by changes Instagram made on its side.
They are not being fixed for now.

### Known issues
- **Not yet verified on a physical phone with a home or mobile connection.** YouTube,
  Reddit and TikTok could only be tested from GitHub's data centre, which those sites block.
- APKs are large because they embed Python 3.15 (Chaquopy), FFmpeg, aria2c, curl_cffi and
  TDLib. youtubedl-android's own Python archive is still packaged; ALO only takes the shared
  libraries of FFmpeg and aria2c and the CA bundle from it.
- Google sign-in (YouTube) usually refuses embedded browsers; use cookies.txt import.
- Android's WebView does not expose cookie expiry dates, so captured cookies get a 180-day
  lifetime; real expiry is detected when a site rejects them (*Login expired*).
- Android 15+ limits `dataSync` foreground services to about 6 hours per day; very long
  queues may be paused by the system and resume later.
- Instagram and X change their APIs often. ALO now updates the engines by itself when a
  download fails (see *Engine updates*); a manual update is in Settings → Download engines.
- Browser impersonation (`curl_cffi`) is bundled in the arm64 APKs only. When a site blocks
  the download as a non-browser client (a Cloudflare or other anti-bot 403, or yt-dlp finding
  no impersonate target), ALO retries once with `--impersonate chrome`. CI checks this with
  the arm64 APK's packages on Android's libc in a Termux container; it is not yet verified on
  a phone.
- Prebuilt binaries inside youtubedl-android, Chaquopy and TDLib may need extra work to
  satisfy F-Droid's reproducible-build policy.
- On Android 12 and older the in-app language switch relies on AppCompat's stored locale
  and may need an app restart.

---

## Disclaimer

ALO Downloader is a tool. **Only download content you own or have permission to access and
save.** You are responsible for complying with the terms of service of the websites you use
and with the copyright law of your country. The developers do not host any content and are
not affiliated with YouTube, Instagram, X, Telegram, Seal or any other site or project
mentioned here.

## Credits

[yt-dlp](https://github.com/yt-dlp/yt-dlp) ·
[gallery-dl](https://github.com/mikf/gallery-dl) ·
[youtubedl-android](https://github.com/JunkFood02/youtubedl-android) ·
[FFmpeg](https://ffmpeg.org) · [aria2](https://aria2.github.io) ·
[Chaquopy](https://chaquo.com/chaquopy/) · [TDLib](https://core.telegram.org/tdlib) via
[tdl-coroutines](https://github.com/g000sha256/tdl-coroutines) ·
[Coil](https://coil-kt.github.io/coil/) · [Media3](https://developer.android.com/media/media3).
Design inspired by [Seal](https://github.com/JunkFood02/Seal).

## License

ALO Downloader is free software, licensed under the
[GNU General Public License v3.0](LICENSE) (youtubedl-android is GPL as well).
