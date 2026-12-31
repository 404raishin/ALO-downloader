# Changelog

What changed in each version, why, and which files. Newest first. Written so that a
person or an AI picking up the code can see what was changed without reading every diff.

## Unreleased

### ALO for Windows

- Why: the owner wants ALO on the computer, with the phone's look and functions, and to choose the save folder in Explorer.
- What: a Windows app with the same Material 3 screens, queue, engines, Instagram rules and updates. The save folder is on the home screen and opens Windows' own folder window. Logins happen in an Edge or Chrome window with a profile only ALO has; ALO is not connected to that window and saves the login once it is closed. Videos, songs and pictures open inside ALO. Mouse, keyboard, drag and drop, right-click menus, tray icon.
- Not there: home screen widget and quick tile; a scheduled download starts only while ALO runs; messages have no buttons.
- Files: `desktop/`, `desktop/README.md`, `tools/desktop-bundle.py`, `tools/test-installer.py`, `.github/workflows/desktop.yml`, `desktop-release.yml`. The screens and the queue moved unchanged from `app/` to `shared/src/main/kotlin`; Android's parts behind them (`NetworkState`, `QueueRunner`, `UiPlatform`, `AppStrings`, ...) stay in `app/`.
- Tests: on GitHub's Windows computer every screen is opened, pressed and photographed; downloads, queue, restart, logins and updates run against made-up websites; the installer installs, updates and uninstalls.

### Changes on the phone from the same work

- The Home tab always leads to Home. After opening pages below Settings it could bring those back instead.
- The format sheet no longer looks up Threads links first: that was a request outside `InstagramPace`, and no engine lists formats for them.
- The update check reads 100 releases instead of 20, so Windows releases cannot hide the phone's.


### ALO updates itself

- Why: the owner is tired of reinstalling, which also deleted the saved logins.
- What: ALO looks for a newer release once a day and when it is opened, shows a card on the home screen and a notification, downloads it (goes on after a broken connection), checks the SHA-256 and the signing key, and opens Android's installer. Settings > About has "Check for a new version" and a switch. Needs the permission `REQUEST_INSTALL_PACKAGES`; every install is still confirmed by the user.
- Files: `core/update/AppRelease.kt`, `update/AppUpdater.kt`, `update/AppUpdateWorkers.kt`, `ui/common/AppUpdateCard.kt`, `DownloadNotifier`, `AboutScreen`, `HomeScreen`, `MainActivity`.
- Tests: `AppReleasesTest`, `AppUpdaterTest`, and `tools/update-test.py`, which updates a signed build over an older one on an emulator before each release and checks that a login and a download survive.

### Releases need the fixed signing key

- Why: the owner created the key. A release signed with a one-off key could not update the installed app and would cost the saved logins.
- What: a release build stops when the key is missing, and also when the key is not the owner's (its SHA-256 is in the workflow) or the tag is not newer than the published ones.
  Pushes no longer cancel a release build of the same branch.
- Files: `.github/workflows/build.yml`, `tools/check_release.py`, `HANDOFF.md`, `README.md`.

### Share links of Threads, Facebook and Instagram

- Why: `threads.com/share/CODE` failed with "could not list this page" on the owner's phone. Threads' share button makes these links; ALO only knew `/@user/post/CODE` and never opened the page.
- What: the hidden browser opens the link and reads the post it leads to. If it leads to a profile, the error names the profile's address. Facebook share links, and Instagram ones while logged out, are followed to the post first (without the login), because yt-dlp and gallery-dl do not know them. "No media" reports now say on which page the browser ended.
- Files: `core/link/ShareLinks.kt`, `net/ShareLinkResolver.kt`, `InstagramLinks`, `InstagramPage`, `InstagramPageWork`, `InstagramBrowser`, `DownloadExecutor`. The live check takes any link (`live_links`).

### Second round: what the full review left open, Threads, profiles, speed

**Instagram and Threads.**
- Threads posts and profiles, which no engine supports. A profile, story or highlight link opens a picker that lists the photos and videos in parts; tick some, only photos, only videos, or load everything. Each post is its own download, so a stop half way keeps what is saved. Files: `engine/instagram/`, `assets/page/profile-list.js`, `picker/`, `core/instagram/InstagramList.kt`.
- Listing and downloads share one queue. When the site refuses, ALO stops, also holds the waiting posts of the same account and does not offer to list on.
- A video whose address the page lacks is no longer saved as its cover picture.

**Speed.**
- Settings > Engines > "Instagram and Threads speed": Steady, Normal (default), Fast. Faster means a higher chance of being flagged. Median pauses, calculated over 500 simulated runs (`SitePaceTest`):

| Posts at once | Steady (as beta.18) | Normal | Fast |
|---|---|---|---|
| 5 | 55 s | 20 s | 11 s |
| 12 | 2 min 34 s | 1 min 24 s | 40 s |
| 50 | 17 min 28 s | 10 min 30 s | 4 min 18 s |

- Photos picked from a list need no pause: they come from the file servers, four at a time and without the login. Ready-made videos no longer start yt-dlp first. Measured on the CI emulator with tiny files (`InstagramSpeedTest`): one video 191 to 17 ms, ten photos 131 to 65 ms, opening a post 0.55 s.

**Other profiles.** "Items per profile" (default 50, 0 = all) and "Continue with the next N" on the finished card. Files: `ProfileLinks`, `YtDlpArgs`, `GalleryDlArgs`.

**Logins.** Expired logins are recognised on more sites; posts that waited or failed for want of a login continue after it, Telegram included; scheduled tasks keep their time; hints on the YouTube and Instagram login pages. Files: `ErrorClassifier`, `CookieRepository`, `DownloadManager`, `Daos`.

**Network.** The proxy also covers engine updates, Telegram, the login page, the hidden browser and picker pictures. Web views go direct when the proxy itself has a login; Telegram goes direct with SOCKS4. The speed limit also covers page files and Telegram's web preview, not TDLib. Known platforms are HTTPS only. Files: `net/`, `ProxyAddress`, `WebViewProxy`, `Throttle`.

**Telegram.** Send the code again, change the number, `?single` links, "Skip already downloaded". A file counts as downloaded only once it is saved. Files: `telegram/`.

**Chinese.** Lines and errors from the engines are translated on screen (`EngineText`); logs and copied reports stay English.

**Checked on real sites without a login (`v0.1.0-beta.20`):** a Threads album (5.2 s) and video (6.6 s) download, a Threads profile lists its newest posts and then asks for a login. beta.19 could not read single Threads posts: the page holds them outside the lists ALO looked in.

**Not tested:** Instagram's own pages, stories and real logins (Instagram refuses the test machines).

### Full review: Instagram, logins, queue, storage and buttons

A front-to-back inspection of the app (method: the pstack skills). 86 problems found; the ones fixed first are below.

**Instagram looked like a bot.**
- Why: ALO passed `--sleep-request 1` to gallery-dl, which cut its own 6 to 12 second pause between Instagram requests down to 1 second. yt-dlp and gallery-dl also sent the saved login from what looks like a different computer than the login browser, and after a refusal ALO tried a second engine, updated the engines and tried again.
- What: posts and reels are opened in the hidden browser that holds the login; pictures and videos then come from Instagram's file servers without the login. One Instagram task runs at a time with a random pause of 8 to 20 seconds and a rest of 1 to 2.5 minutes after every 12. When Instagram asks for a check, refuses the login or limits requests, ALO stops, holds the other waiting Instagram tasks and says what to do. It never fills in Instagram's checks. Stories and profiles still use gallery-dl, now at its own pace. Switch: Settings > Engines > "Instagram in the built-in browser".
- Files: new `core/instagram/`, `core/queue/SitePace.kt`, `app/.../engine/instagram/`; `EngineRouter`, `FallbackRunner`, `GalleryDlArgs`, `EngineRegistry`, `BackgroundBrowserService`, `DownloadExecutor`.

**Errors that named the wrong cause.**
- Python's own `ssl` deprecation warning was read as a network error; an Instagram login that was sent to the home page now says "login expired". New reason `ACCOUNT_CHECK`. The copied report says whether a login was sent. Files: `ErrorClassifier`, `DownloadError`, `Labels`.

**Logins.**
- Saving from a logged-out browser no longer overwrites a saved login; a refused Instagram login shows as expired; logging out also removes `Secure` and host-only cookies and YouTube's Google login; the login page survives rotation and a reclaimed page renderer; held tasks continue after a new login or import. Files: `CookieRepository`, `CookieVault`, `ui/accounts/`.

**Queue and files.**
- One unexpected error no longer ends every download; links left when the network goes away start again by themselves; pausing while files are being saved no longer loses them; files in a folder the user chose can really be deleted; partial files are cleaned up; Wi-Fi-only takes effect at once. Files: `DownloadExecutor`, `DownloadManager`, `DownloadQueueWorker`, `OutputStorage`, `Daos`.

**Engines.**
- yt-dlp: thumbnails with webm and wav, container choice, AV1 sorting, a retry without subtitles when only those fail. gallery-dl: a waiting task can be canceled. An app update no longer keeps running older downloaded engines. Files: `YtDlpArgs`, `YtDlpEngine`, `GalleryDlEngine`, `EngineUpdater`, `alo_versions.py`, `alo_gallerydl.py`, `alo_ytdlp.py`.

**Telegram.**
- Posts the web preview cannot show go through the logged-in account; a closed session recovers; logout works offline. Files: `telegram/`.

**Screens.**
- Swipe and zoom in the photo viewer, playback pauses in the background, two shares close together both count, playlist picks go to the engine that listed them, "Resume all", file opening errors are shown. Files: `ui/`, `share/`, `picker/`.

**Updates that keep the app's data.**
- Why: all 17 betas were signed with a different one-off key, so each one needed an uninstall, which deletes the saved logins.
- What: `tools/setup-signing.sh` creates one key and stores it in the repository secrets (run once by the owner). The version comes from the release tag. Release notes warn while no key is set. Files: `tools/setup-signing.sh`, `app/build.gradle.kts`, `build.yml`.

**Tests.** 22 new core tests; new `InstagramInstrumentedTest` (made-up pages, Instagram itself is not contacted). Not tested: any real login or download on a phone.

### Downloads: "Save in folder" also in the normal picker for websites

- What: the normal "Choose what to download" picker for a general website (when yt-dlp or gallery-dl lists several items, for example 161 pictures) now has the same "Save in folder" field as the page-scan picker: filled with `<domain>/<page title + date>`, editable (sub folders with `/`), cleared = no folder. The picked files are saved there, below the download folder and without the "Other" platform folder. It follows the same setting, renamed to Settings > Download > "Folders for picked website items" (on by default; off hides the field). Telegram, Instagram, X and other known platforms, single videos, "Download all" and links that skip the picker are saved as before.
- Why: Ryan looked for "Save in folder" on a page where gallery-dl found 161 pictures; that picker had no folder field, only the page-scan picker did. He asked to add it there too.
- How: the picker suggests the folder for general-website listings as well (`MediaPickerFlow.picking`), and `PickerRules.applySelection` keeps a chosen folder for engine listings in `DownloadOptions.pageFolder` (null or empty = none). After a yt-dlp or gallery-dl download succeeds, `DownloadExecutor` moves the files straight into that folder inside the task folder before saving (the engine's own sub folders, such as yt-dlp's playlist-title folder, are dropped, since the chosen folder already names the page), and turns the per-platform folder off for it. Page-scan batches work as before.
- Files: `core/src/main/kotlin/com/alo/downloader/core/picker/PickerRules.kt`, `core/src/main/kotlin/com/alo/downloader/core/model/DownloadOptions.kt` (doc), `core/src/test/kotlin/com/alo/downloader/core/picker/PageMediaTest.kt`, `app/src/main/java/com/alo/downloader/picker/{MediaPickerFlow,MediaLister}.kt`, `app/src/main/java/com/alo/downloader/download/DownloadExecutor.kt`, `app/src/main/res/values{,-zh-rCN}/strings.xml`, `app/src/androidTest/java/com/alo/downloader/MediaPickerInstrumentedTest.kt` (the picked video lands in `ALO/alo-test/Picked`), `README.md`.

### Downloads: page-scan grabs saved in their own folders (automatic or your own name, can be switched off)

- What: files picked from a page scan (the browser fallback for unsupported websites) are now saved in `<download folder>/<domain>/<page title + date>/`, for example `Download/ALO/example.com/Summer photos 2026-12-19 1245/`. Everything from one site stays together and each grab gets its own folder. A long page title is cut to 60 characters, reserved characters become spaces, and a missing or unusable title leaves the date alone. These batches skip the per-platform "Other" folder. Other downloads (yt-dlp, gallery-dl, Instagram, single videos) are saved as before. The download folder is still chosen in Settings > Download > Storage location (any folder, through Android's folder picker, kept across restarts).
- Choosing the folder: the picker for page-scan finds now has a "Save in folder" field, filled with the automatic name. Leave it as it is for the automatic name, type your own (sub folders with `/`, at most 4 levels, reserved characters removed), or clear it to save without a folder. New setting: Settings > Download > "Folders for page-scan grabs" (on by default); when off, page-scan files are saved like other downloads (in the download folder, under "Other" if per-platform folders are on) and the field is hidden.
- Why: Ryan wants to choose where downloads go, and a page scan of many pictures would be messy dumped in one folder. He also asked for a switch to turn the folders off, and to be able to name the folder himself instead of only automatically. On a call he agreed to this layout: outer folder = domain, inner folder per grab = page title + date.
- How: the picker stores the page's title and the chosen folder with the picked items (`DownloadOptions.pageTitle`, `pageFolder`: the typed or automatic path, empty for none, null for "work it out when downloading"). `PageMedia.cleanFolder` makes typed names safe; `PageMedia.folderFor` picks the folder at download time. `PageMediaEngine` moves the finished files into `<domain>/<title date>` inside the task folder, and `OutputStorage.publish` already keeps sub folders below the download folder. `DownloadExecutor` turns the per-platform folder off for tasks run by the page scan. `PageMedia.batchFolder` (core) builds the names.
- Files: `core/src/main/kotlin/com/alo/downloader/core/picker/{PageMedia,PickerRules}.kt`, `core/src/main/kotlin/com/alo/downloader/core/model/{DownloadOptions,DownloadOptionsCodec}.kt`, `core/src/test/kotlin/com/alo/downloader/core/picker/PageMediaTest.kt`, `app/src/main/java/com/alo/downloader/engine/page/PageMediaEngine.kt`, `app/src/main/java/com/alo/downloader/download/DownloadExecutor.kt`, `app/src/main/java/com/alo/downloader/picker/{MediaLister,MediaPickerFlow}.kt`, `app/src/main/java/com/alo/downloader/ui/picker/MediaPickerSheet.kt`, `app/src/main/java/com/alo/downloader/ui/settings/DownloadSettingsScreen.kt`, `app/src/main/java/com/alo/downloader/data/settings/SettingsRepository.kt`, `app/src/main/res/values{,-zh-rCN}/strings.xml`, `app/src/androidTest/java/com/alo/downloader/PageScanInstrumentedTest.kt`, `README.md`.

### Downloads: last-resort page scan for unsupported websites, and on/off switches for each download method

- What:
  - gallery-dl's generic extractor is a new layer: when gallery-dl says a general website is unsupported, it reads the page again with `generic:<url>`, which takes the pictures and media files the page's HTML references. When downloading a whole page this way, files under 20 KB are skipped (icons, buttons); picked items are always downloaded.
  - Page scan, the last layer: when yt-dlp and gallery-dl (generic included) both find nothing on a general website, ALO opens the page in its background browser with the user's ALO logins, scrolls it, starts its videos muted, and collects every picture and video it shows or loads (`img`/`srcset`/lazy `data-src`, `picture`, `video`/`audio`/`source` and posters, `og:image`/`og:video`/`twitter:image`, links that point straight at media files, and HLS/DASH lists and video files the page requests). The picker shows them with thumbnails (videos first, small pictures unticked) and a note that they may be lower quality than the original; only the ticked files download.
  - It runs on its own inside the item picker (the dialog then says "Looking through the page in ALO's browser…"), the picker has a "Look in browser" button when an engine's listing misses something, and failed website tasks whose engines found nothing get a "Find media in page" button (the new task replaces the failed one).
  - Picked page files download with the page as Referer, the browser's user agent and its cookies: videos and HLS/DASH lists through yt-dlp (falling back to a plain fetch for plain video files), pictures by a plain fetch. They skip the download archive, since the user chose them.
  - Settings > Engines > Download methods: switches for yt-dlp, gallery-dl and the page scan (all on by default). A method that is off is skipped in the chain. If every method a link could use is off, the task fails with "Download methods turned off" and says which ones, and the Engines screen warns when all three are off.
- Why: Ryan asked how to get as much as possible from sites the engines do not support, for example a page with many pictures; on a call he agreed to this order (yt-dlp, then gallery-dl, then gallery-dl generic, then the browser as the very last layer). He also asked for a switch per method so he can skip one when it gets in the way.
- How: `PageMediaScanner` is a small interface (the only entry point to the browser for this feature). Its implementation, `BrowserPageMediaScanner`, runs the scan (`PageScanWork`) in the separate background browser process from PR #23 through a new `OP_SCAN` operation (Android 9+; inside the app on older versions), with the user's login cookies copied in by `BackgroundBrowserClient`. Progress messages carry what was found so far, so if that process dies (for example when Google Play services crashes) ALO keeps the partial finds and is not closed. Picked files are downloaded in the main process with its own login cookies. Pure rules live in core: `PageMedia` (when to offer the scan, script result parsing, turning finds into a listing, picked items as `PageMediaRef`), `GalleryDlGeneric`, `EngineSwitches`. Picked items are stored in the task's options (`DownloadOptions.pageMedia`, `itemsEngine = browser`) because a page cannot be numbered the same way twice. A new engine type `browser` (`PageMediaEngine`) downloads them; the router never chooses it on its own. New failure reason `METHODS_OFF`.
- Limits: the page scan waits up to about 25 s per page. It only sees what the page loads in a phone-sized browser; pictures in CSS backgrounds and players inside other sites' frames are only caught through their network requests. Thumbnails of sites that block hot-linking may not show in the picker. The page scan still uses yt-dlp to download picked videos, even when yt-dlp is switched off as a method.
- Files: new `core/src/main/kotlin/com/alo/downloader/core/picker/PageMedia.kt`, `core/src/main/kotlin/com/alo/downloader/core/router/EngineSwitches.kt`, `app/src/main/java/com/alo/downloader/engine/page/{PageMediaScanner,PageScanWork,PageMediaEngine}.kt`, `app/src/main/java/com/alo/downloader/engine/browser/{BackgroundBrowserProtocol,BackgroundBrowserService}.kt` (`OP_SCAN`), `app/src/androidTest/java/com/alo/downloader/PageScanInstrumentedTest.kt`, `testdata/alo-test-scan-page.html`, `core/src/test/kotlin/com/alo/downloader/core/picker/PageMediaTest.kt`, `core/src/test/kotlin/com/alo/downloader/core/router/EngineSwitchesTest.kt`; changed `core/.../model/{EngineType,DownloadOptions,DownloadOptionsCodec,DownloadError}.kt`, `core/.../picker/PickerRules.kt`, `core/.../engine/GalleryDlArgs.kt` (`GalleryDlGeneric`, `extraArgs`), `core/src/test/.../engine/GalleryDlArgsTest.kt`, `app/.../engine/gallerydl/GalleryDlEngine.kt`, `app/.../engine/EngineRegistry.kt`, `app/.../picker/{MediaLister,MediaPickerFlow}.kt`, `app/.../ui/picker/MediaPickerSheet.kt`, `app/.../ui/common/{TaskCard,Labels}.kt`, `app/.../ui/home/{HomeScreen,HomeViewModel}.kt`, `app/.../ui/settings/EnginesScreen.kt`, `app/.../data/settings/SettingsRepository.kt`, `app/.../download/{DownloadExecutor,DownloadManager}.kt`, `app/.../di/AppEntryPoint.kt`, `app/src/main/res/values{,-zh-rCN}/strings.xml`, `README.md`.
- Tests: core unit tests for the listing rules, the stored options, the generic-extractor rule and the switches. `EngineInstrumentedTest.galleryDlReportsUnsupportedUrl` now expects "no media" with the generic attempt in the log (example.com has no pictures), since gallery-dl no longer stops at "unsupported". CI logcat keeps the new log tags. The instrumented test checks that gallery-dl finds nothing on a page whose media are added by script, the background browser finds both, and the picked picture and video download; and that gallery-dl falls back to its generic extractor on a plain page URL.

### Fix: a crash in the hidden browser (or in Google Play services) no longer closes ALO

- What: the hidden browser that plays general-website pages to find higher qualities ("Play to find higher qualities") now runs in its own Android process, `:browser`, on Android 9 and newer. If that process dies, only the hidden browser stops: the download goes on with the qualities yt-dlp found on the page, as when the browser finds nothing. ALO's logins still work there: before every use, ALO copies the user's login cookies into the browser's process automatically (no step for the user). Logins added, refreshed or removed in ALO count from the next use. On Android 7 and 8 the browser still runs inside the app, as before.
- Why: on the CI emulator, Google Play services sometimes died after the hidden browser ran. WebView borrows Play services' font service, so Android killed every process using it, and that was the whole app (PR #21's runs). Ryan wanted ALO to survive this and to keep his logins (Twitter, Instagram and others) usable by the hidden browser.
- How: `BackgroundBrowserService` (manifest: `android:process=":browser"`, not exported) answers `Messenger` requests from `BackgroundBrowserClient`, which binds for each job, sends the request and unbinds; a process death, a failed start, an error or no answer within the job's time plus 20 s becomes `BackgroundBrowserException`, which `PlayCaptureStep` already treats as "no quality list". The browser also sends each quality list to the app the moment it sees one, so if its process dies after finding a list (on the CI emulator Google Play services died about 2 s after the list was found, twice), ALO still uses what was found. Each request carries the cookies as cookies.txt text: every cookie saved in ALO's encrypted store (Accounts logins, "log in to any website", imports) plus what the app's own login browser holds right now for the page's site (these win on the same name). The browser process clears its cookie store (unless another page is still open there) and sets each cookie with its domain, path, expiry, Secure and HttpOnly (`CookieHandoff`). That process uses its own WebView data folder (`WebView.setDataDirectorySuffix`, set first thing in `AloApp.onCreate`) and starts nothing else of ALO: no downloads, engines, Telegram or notifications (`AloApp`'s injected services are now `dagger.Lazy`). The WebView code itself moved unchanged from `ManifestSniffer` into `PageSniffer`; `ManifestSniffer.sniff` keeps its signature and decides where it runs. Other features that need a hidden WebView can add an operation to `BackgroundBrowserProtocol` and call `BackgroundBrowserClient.call`.
- Limits: cookies the browser receives while playing a page stay in its own process and are not copied back to the app's login browser (before, both shared one cookie store). Cookies keep the site's SameSite default (Lax), since saved cookies do not record SameSite; a player iframe from another site gets its cookies when ALO opens that frame as the page, as it already does after 9 s. Starting the browser process adds a short delay the first time it is used after it was closed.
- Files: `app/src/main/java/com/alo/downloader/engine/browser/{BackgroundBrowserService,BackgroundBrowserClient,BackgroundBrowserProtocol,BackgroundBrowserException,BrowserCookies,BrowserProcess}.kt` (new), `app/src/main/java/com/alo/downloader/engine/ytdlp/PageSniffer.kt` (was `ManifestSniffer.kt`), `app/src/main/java/com/alo/downloader/engine/ytdlp/ManifestSniffer.kt` (now the caller), `app/src/main/java/com/alo/downloader/AloApp.kt`, `app/src/main/AndroidManifest.xml`, `app/src/main/java/com/alo/downloader/di/AppEntryPoint.kt`, `core/src/main/kotlin/com/alo/downloader/core/cookie/CookieHandoff.kt` (new), `core/src/test/kotlin/com/alo/downloader/core/cookie/CookieHandoffTest.kt` (new), `app/src/androidTest/java/com/alo/downloader/BackgroundBrowserInstrumentedTest.kt` (new), `.github/workflows/build.yml` (logcat keeps the `BackgroundBrowser` tag).
- Tests: unit tests for turning saved cookies into `Set-Cookie` values. Instrumented: the browser runs in a different process, a cookie set in the app's login browser is present in the background browser, a removed one is gone at the next use, and when the browser process is killed the call reports it, the app keeps running and the next call starts a new browser process. The existing hidden-browser test (`PlayCaptureInstrumentedTest`) now runs through the separate process.

### Fix: first download of a video saved as "name (1).mp4"

- What: before saving to Download/ALO, ALO now deletes its own unfinished copies of the same file name (rows that MediaStore still marks as pending). The task card now shows the name the file was really saved under.
- Why: Ryan saw " (1)" on videos he had never saved before. ALO's own code adds no number on Android 10+; MediaStore does when the name is already taken in the folder, and it also counts invisible pending rows. A save that was interrupted while copying (app closed or killed, phone restarted, e.g. during the earlier hidden-browser crashes) leaves such a row behind, so every later download of that video got " (1)". Files the user can see or has put in the trash are left alone, so a real duplicate still gets a new name. If the earlier copy is in the phone's trash, Android keeps reserving the name until the trash is emptied.
- How: `OutputStorage.removeStaleLeftovers` queries the target folder including pending rows (`QUERY_ARG_MATCH_PENDING`, or `setIncludePending` on Android 10) and deletes rows owned by ALO's package with the same name, except rows this process is writing right now (an in-flight set; the check and insert run under one lock). The saved name is read back from MediaStore after the copy.
- Files: `app/src/main/java/com/alo/downloader/download/OutputStorage.kt`, `app/src/androidTest/java/com/alo/downloader/OutputStorageTest.kt` (new: a pending leftover no longer renames the next save; a visible duplicate still gets a new name).

### Fix: different videos from the same website skipped as "already downloaded"

- What: on general websites each page now gets its own key in the download archive, so a second video from the same site is no longer skipped with "Already downloaded (skipped by archive)". "Download again" (task menu, and a new button next to "Already downloaded" on the task card) now really downloads again: it turns the archive check off for that task.
- Why: Ryan found that after one download from a site, other videos from it showed "already downloaded". yt-dlp stores "<extractor> <id>", and for general websites the id is the file name in the URL. The quality lists found by "Play to find higher qualities" are usually all called `master.m3u8` or `index.m3u8`, so every video of a site got the key "generic master"; sites whose links look like `view.php?id=…` had the same problem before. "Download again" re-queued the task with the archive still on, so it was skipped again.
- How: for general-website tasks with the archive on, yt-dlp gets `--parse-metadata` that renames the generic extractor to `Generic-alo<12 hex chars of the page URL's SHA-1>` before the archive check, giving keys like `generic-alo3f2a9c0d1e2b master`. The video id and file names do not change, and named extractors are left alone (the pattern only matches "Generic"). Old "generic …" lines in the archive no longer match, so those videos can be downloaded again once. Checked with yt-dlp 2026.12.12: two links with the same file name are both downloaded, the same link twice is skipped.
- Files: `core/src/main/kotlin/com/alo/downloader/core/engine/GenericArchiveKey.kt` (new), `core/src/test/kotlin/com/alo/downloader/core/engine/GenericArchiveKeyTest.kt` (new), `app/src/main/java/com/alo/downloader/engine/ytdlp/YtDlpEngine.kt`, `app/src/main/java/com/alo/downloader/download/DownloadManager.kt` (`retry`), `app/src/main/java/com/alo/downloader/data/db/Daos.kt` (`setOptions`), `app/src/main/java/com/alo/downloader/ui/common/TaskCard.kt`, `app/src/androidTest/java/com/alo/downloader/EngineInstrumentedTest.kt` (`ytDlpArchiveKeepsSameNamedLinksApart`).

### Fix: "Play to find higher qualities" crashed the app on the test emulator

- What: the hidden browser now pauses the page's media, swaps in a blank page and destroys itself 1.5 s later instead of at once, ignores late script answers once it has finished, and handles its page renderer dying (it stops and the download goes on as before, instead of Android closing the whole app), and links straight to a media file (`.mp4`, `.webm`, `.m3u8`, images and the like) skip the hidden browser, since there is no player page to play. The CI logcat dump now also keeps app crashes (`AndroidRuntime`, native `DEBUG`/`libc` tombstones, `ActivityManager` process deaths, WebView errors) and the hidden browser's own log lines.
- Why: after PR #18 the emulator test that downloads a direct `.mp4` link crashed the app about 10 s in. The likely cause is the WebView renderer failing while it played the bare video file; an unhandled renderer exit takes the app down with it. With that fixed, the next run passed the hidden-browser test but the app crashed a few seconds later in the next test, so the WebView is now torn down gently too.
- Files: `app/src/main/java/com/alo/downloader/engine/ytdlp/ManifestSniffer.kt` (`onRenderProcessGone`), `core/src/main/kotlin/com/alo/downloader/core/engine/PlayCapture.kt` (`isDirectMedia`, used by `eligible`), `app/src/main/java/com/alo/downloader/engine/ytdlp/PlayCaptureStep.kt`, `core/src/test/kotlin/com/alo/downloader/core/engine/PlayCaptureTest.kt`, `.github/workflows/build.yml`.

### Downloads: play general websites to find higher qualities

- What: before a general website downloads, ALO now plays its video in a hidden browser (muted, never shown) and records the HLS (`.m3u8`) or DASH (`.mpd`) quality lists the player requests. yt-dlp reads each list (up to 3), and when one offers a higher resolution than the page itself, ALO downloads that list instead (best video plus best audio, merged by ffmpeg as before), named after the page. If that download fails, the page itself is downloaded as before. A line like "[ALO] Qualities found. Page: 480p. After playing in the browser: 360p, 720p, 2160p. Downloading the best from the browser: 2160p." shows on the task card, is put at the top of the error log (so Copy includes it), and the last 10 are listed in Settings > Diagnostics under "Recent quality checks". The line holds no web addresses. New setting: Download > "Play to find higher qualities" (on by default).
- Why: Ryan found sites that offer 4K but ALO downloaded 480p. ALO's format choice was already the best (`bv*+ba/b`) with ffmpeg bundled; the cause is that some site players only load their quality list after the video is clicked or has played a while, so yt-dlp reading the page sees one low-resolution file.
- Limits: only general websites (not YouTube, Instagram, X or other named platforms), only video downloads with no format or items picked by hand. Pages that already list 2160p skip the browser. The browser waits at most 25 seconds and the page check adds one yt-dlp query, so general-website downloads start a little later; turn the setting off to skip it. Qualities that need a signed-in account still need the site's cookies. The hidden browser is not attached to a window, and a player that refuses to start there will not be caught; the summary line then says "no quality list found".
- How: `ManifestSniffer` opens the page in a WebView with the login browser's settings, plays every video and presses common play buttons every 1.5 s, opens the biggest player iframe after 9 s if nothing was seen, stays on the page's own site, and stops 4 s after the first list. `PlayCaptureStep` runs it beside a yt-dlp info query of the page, probes the captured lists with the page as Referer and its origin as Origin, and picks the best. `PlayCapture` (core) holds the pure rules. `YtDlpEngine.download` runs the step for eligible jobs; the extra arguments are threaded through the existing fallbacks and the browser impersonation retry.
- Files: `core/src/main/kotlin/com/alo/downloader/core/engine/PlayCapture.kt` (new), `core/src/test/kotlin/com/alo/downloader/core/engine/PlayCaptureTest.kt` (new), `app/src/main/java/com/alo/downloader/engine/ytdlp/ManifestSniffer.kt` (new), `app/src/main/java/com/alo/downloader/engine/ytdlp/PlayCaptureStep.kt` (new, also `QualityNotes`), `app/src/main/java/com/alo/downloader/engine/ytdlp/YtDlpEngine.kt`, `app/src/main/java/com/alo/downloader/engine/ytdlp/MediaInfoFetcher.kt` (extra arguments and cookie page), `app/src/main/java/com/alo/downloader/data/settings/SettingsRepository.kt`, `app/src/main/java/com/alo/downloader/ui/settings/DownloadSettingsScreen.kt`, `app/src/main/java/com/alo/downloader/ui/settings/DiagnosticsScreen.kt`, `app/src/main/java/com/alo/downloader/di/AppEntryPoint.kt`, `app/src/main/res/values/strings.xml`, `app/src/main/res/values-zh-rCN/strings.xml`, `app/src/androidTest/java/com/alo/downloader/PlayCaptureInstrumentedTest.kt` (new), `testdata/alo-test-play-page.html` and `testdata/alo-test-hls/` (new fixtures: a page that asks for a 360p + 2160p HLS list only when its video plays).
- Tests: unit tests for the rules (manifest detection, ordering, heights, when to switch, the summary line, Referer/Origin and title arguments). The instrumented test plays the fixture page in the hidden browser, checks the master list was caught, and has yt-dlp read 360p and 2160p from it. The `--parse-metadata` title escaping was checked against yt-dlp 2026.12.12.

### Downloads: choose which items to download on websites and Telegram

- What: links to general websites and Telegram are now listed before they download. When a link holds more than one item, a picker shows each item with its picture, type (video, GIF, image, audio, file) and size, resolution or length where known, and only the ticked items are downloaded. A "Looking for media" dialog offers Download all and Cancel while the link is read. Tiny images, SVG/ICO and files under 20 KB start unticked. Instagram, X, YouTube, Facebook, TikTok, Reddit, Pixiv, Bilibili and other known platforms, and single-item links, still download everything directly. New setting: Download > "Choose items on websites and Telegram" (on by default). It works from the share sheet, the clipboard tile, the home screen's input box and the clipboard card.
- How: the engines are asked in the same order a download uses (yt-dlp `--dump-single-json --flat-playlist`, gallery-dl `-j`, Telegram web preview or TDLib). The picked numbers become `--playlist-items` / `--range` / Telegram's own filter, and the task runs only on the engine that listed them (`DownloadOptions.itemsEngine`). If listing fails, times out (60 s), gallery-dl is busy or the link leads on to child links, ALO downloads as before. The gallery-dl lister uses the per-thread output routing from the in-process yt-dlp change, so it can run beside yt-dlp downloads.
- Why: Ryan wants to pick which files to download from websites and Telegram posts that hold many items, while Instagram and X keep downloading everything.
- Files: `core/src/main/kotlin/com/alo/downloader/core/picker/{MediaItem,PickerRules,MediaListings}.kt` (new), `core/src/main/kotlin/com/alo/downloader/core/model/{DownloadOptions,DownloadOptionsCodec}.kt`, `core/src/main/kotlin/com/alo/downloader/core/engine/GalleryDlArgs.kt`, `core/src/main/kotlin/com/alo/downloader/core/media/MediaInfo.kt`, `core/src/main/kotlin/com/alo/downloader/core/telegram/TelegramEmbedParser.kt`, `app/src/main/java/com/alo/downloader/picker/{MediaLister,MediaPickerFlow}.kt` (new), `app/src/main/java/com/alo/downloader/ui/picker/MediaPickerSheet.kt` (new), `app/src/main/java/com/alo/downloader/engine/gallerydl/GalleryDlLister.kt` (new), `app/src/main/python/alo_gallerydl_list.py` (new), `app/src/main/java/com/alo/downloader/telegram/TelegramEngine.kt`, `app/src/main/java/com/alo/downloader/download/{DownloadExecutor,DownloadManager}.kt`, `app/src/main/java/com/alo/downloader/ui/home/{HomeViewModel,HomeScreen}.kt`, `app/src/main/java/com/alo/downloader/share/ShareActivity.kt`, `app/src/main/java/com/alo/downloader/data/settings/SettingsRepository.kt`, `app/src/main/java/com/alo/downloader/ui/settings/DownloadSettingsScreen.kt`, `app/src/main/java/com/alo/downloader/di/AppEntryPoint.kt`, `app/src/main/res/values/strings.xml`, `app/src/main/res/values-zh-rCN/strings.xml`; tests `core/src/test/kotlin/com/alo/downloader/core/picker/{PickerRulesTest,MediaListingsTest}.kt`, `core/src/test/kotlin/com/alo/downloader/core/model/DownloadOptionsCodecTest.kt`, `app/src/androidTest/java/com/alo/downloader/MediaPickerInstrumentedTest.kt`, `testdata/alo-test-page.html`.

### Downloads: sites that only answer real browsers now work (browser impersonation)

- What: yt-dlp now runs inside ALO's own Python (Chaquopy 17.2, Python 3.15) instead of youtubedl-android's separate Python 3.12 process, and the APK bundles curl_cffi 0.17.1 with ALO's own cffi 2.1.1 wheel. When a download fails because the site blocks non-browser clients (yt-dlp's "no impersonate target is available" warning, or a Cloudflare / anti-bot 403), ALO retries once as Chrome (`--impersonate chrome`, plus `--extractor-args generic:impersonate` when yt-dlp suggests it). The media-info step retries the same way. youtubedl-android is kept only as the source of ffmpeg, aria2c and QuickJS. In-app yt-dlp updates now download the official zipapp; Settings > Engines has "Restore bundled yt-dlp" to undo a bad update. Diagnostics show the curl_cffi version. The "site blocked" hint now says ALO already retried as a browser.
- Why: Ryan's links on some sites (for example a public video page) failed with HTTP 403 because the site checks whether the client looks like a browser, and ALO's yt-dlp had no impersonation backend. curl_cffi is only published for Android on 64-bit ARM with Python 3.13 or newer, so yt-dlp had to move onto ALO's own newer Python.
- Limits: release APKs are now arm64-v8a only (nearly every phone from the last several years). 32-bit ARM (armeabi-v7a) is no longer built. x86_64 builds (emulator) work but have no impersonation. A site that blocks even real browsers, or needs a login, can still fail.
- Tests: core unit tests for the impersonation options and zipapp release parsing; instrumented tests for the in-process yt-dlp (parallel runs, cancel, updates, QuickJS, media info); `tools/check_apk_python.py` checks the arm64 APK's Python packages are AArch64 and complete; a new `arm64 Python packages on Android libc (Termux)` CI job runs the APK's curl_cffi on Android's libc and checks that a fake Cloudflare challenge blocks a plain download but not one with ALO's retry options, and that an HTTPS download as Chrome works. No arm64 emulator runs in CI, so the first full test on a phone is Ryan's.
- Files: `app/src/main/python/alo_ytdlp.py` (new), `app/src/main/python/alo_streams.py` (new), `app/src/main/python/alo_gallerydl.py`, `app/src/main/java/com/alo/downloader/engine/python/EmbeddedPython.kt` (new), `app/src/main/java/com/alo/downloader/engine/ytdlp/{YtDlpRuntime,YtDlpEngine,MediaInfoFetcher,NativeTools}.kt`, `app/src/main/java/com/alo/downloader/engine/gallerydl/GalleryDlRuntime.kt`, `app/src/main/java/com/alo/downloader/update/EngineUpdater.kt`, `app/src/main/java/com/alo/downloader/ui/settings/{DiagnosticsScreen,EnginesScreen}.kt`, `core/src/main/kotlin/com/alo/downloader/core/engine/{Impersonation,YtDlpArgs,YtDlpOutput}.kt`, `core/src/main/kotlin/com/alo/downloader/core/update/GitHubRelease.kt`, `app/build.gradle.kts`, `gradle/libs.versions.toml`, `app/proguard-rules.pro`, `app/wheels/` (cffi wheels and README), `.github/android-wheels/build-libffi.sh`, `.github/workflows/build-cffi-android.yml`, `.github/workflows/build.yml`, `tools/check_apk_python.py`, `tools/arm64/{run-bionic-check.sh,launcher.c,bionic_check.py}`, `app/src/main/res/values/strings.xml`, `app/src/main/res/values-zh-rCN/strings.xml`, `README.md`, `HANDOFF.md`, `.gitignore`.

### Errors: expand the full error and copy it

- What: a failed task's red error panel now has "Show full error" and "Copy". Show full error (or tapping the short message) expands the whole output of every engine that was tried, each under a `=== engine: REASON ===` header, in a scrollable, selectable monospace box. Copy puts a report on the clipboard: ALO version, the link, the failure reason, the attempts and the full log. The log keeps the last 16,000 characters. Storage failures keep their stack trace. The database moves to version 2 with a migration that adds the `errorLog` column, so existing downloads are kept.
- Why: Ryan wants to copy the whole error and paste it to Claude instead of retyping a cut-off message from a screenshot.
- Files: new `core/src/main/kotlin/com/alo/downloader/core/model/ErrorLog.kt` with `core/src/test/kotlin/com/alo/downloader/core/model/ErrorLogTest.kt`; `core/src/main/kotlin/com/alo/downloader/core/model/DownloadError.kt` (`log` field), `core/src/main/kotlin/com/alo/downloader/core/engine/ErrorClassifier.kt`, `core/src/main/kotlin/com/alo/downloader/core/engine/FallbackRunner.kt` (combines the engines' logs), `app/src/main/java/com/alo/downloader/data/db/Entities.kt` (`errorLog`), `app/src/main/java/com/alo/downloader/data/db/AloDatabase.kt` (version 2, `MIGRATION_1_2`), `app/src/main/java/com/alo/downloader/data/db/Daos.kt`, `app/src/main/java/com/alo/downloader/di/AppModule.kt`, `app/src/main/java/com/alo/downloader/download/DownloadExecutor.kt`, `app/src/main/java/com/alo/downloader/ui/common/TaskCard.kt` (`ErrorPanel`), `app/src/main/res/values/strings.xml`, `app/src/main/res/values-zh-rCN/strings.xml`.

### Errors: sites that block non-browser downloads are no longer called "private"

- What: when yt-dlp warns "The extractor is attempting impersonation, but no impersonate target is available" and the download then fails (usually HTTP 403), or when the error names a Cloudflare anti-bot challenge, ALO now shows a new reason, "Site blocked the download", with a hint that this site only answers real browsers and that logging in won't help. Before, the 403 was labelled "Private or restricted content" with a "log in" hint. Warning lines are also no longer picked as the error message or used for classifying, so the card shows the real `ERROR:` line. Engine self-updates are not triggered for this reason, since an update can't fix it.
- Why: Ryan's beta.11 screenshot showed a public video page failing this way with a misleading "log in" hint. The real cause is that the site checks whether the client looks like a browser (yt-dlp calls this impersonation), and ALO's yt-dlp has no impersonation backend.
- Files: `core/src/main/kotlin/com/alo/downloader/core/model/DownloadError.kt` (new `FailureReason.SITE_BLOCKED`), `core/src/main/kotlin/com/alo/downloader/core/engine/ErrorClassifier.kt`, `core/src/main/kotlin/com/alo/downloader/core/update/SelfUpdatePolicy.kt`, `core/src/test/kotlin/com/alo/downloader/core/engine/ErrorClassifierTest.kt` (4 new tests), `app/src/main/java/com/alo/downloader/ui/common/Labels.kt`, `app/src/main/res/values/strings.xml`, `app/src/main/res/values-zh-rCN/strings.xml`.
- Not done yet: real impersonation. yt-dlp needs the `curl_cffi` package for it, which is only published for Android on 64-bit ARM with Python 3.13 or newer, while ALO's yt-dlp runs on the Python bundled by youtubedl-android. Supporting it means running yt-dlp under ALO's own Python (Chaquopy) on 3.13 for arm64 phones.

## v0.1.0-beta.11 (released 2026-12-18)

### Cookies: log in to any website

- What: Settings → Accounts and cookies has a new "Other websites" section. "Log in to any website" asks for a website address and opens it in the built-in browser, now with an address bar. Save keeps the cookies of the pages visited on that site only (same registrable site, e.g. `example.com`, `www.example.com`, `m.example.com`; `example.com.my` and `bbc.co.uk` style addresses are handled). The cookies are stored in the slot of the platform their domain belongs to, or *Other* for unknown sites, so downloads from that site use them automatically. Each saved site is listed with Log in and Clear. Typing a platform that already has a login (e.g. `instagram.com`, `t.me`) opens that platform's own login. The fixed platform entries stay as shortcuts. The Google sign-in guard now also works for any website.
- Why: Ryan wants to log in to any site himself instead of only the fixed list (Twitch, Pixiv, Bilibili, Reddit, Instagram, YouTube…).
- Files: new `core/src/main/kotlin/com/alo/downloader/core/login/SiteAddress.kt` (address cleanup and site grouping) with `core/src/test/kotlin/com/alo/downloader/core/login/SiteAddressTest.kt`; `app/src/main/java/com/alo/downloader/data/cookie/CookieRepository.kt` (`sites`, `captureSite`, `clearSite`), `app/src/main/java/com/alo/downloader/ui/accounts/AccountsViewModel.kt`, `app/src/main/java/com/alo/downloader/ui/accounts/AccountsScreen.kt` (Other websites section, address dialog), `app/src/main/java/com/alo/downloader/ui/accounts/WebLoginScreen.kt` (site mode with address bar), `app/src/main/java/com/alo/downloader/ui/navigation/AloNavHost.kt` (`site-login` route), `app/src/main/res/values/strings.xml`, `app/src/main/res/values-zh-rCN/strings.xml`, `README.md`.

### Cookies: JSON import

- What: "Import cookies" (Settings → Accounts and cookies) now also reads JSON cookie exports, not only `cookies.txt`. Supported: Cookie-Editor and EditThisCookie arrays, Chrome DevTools / Puppeteer / Playwright / Selenium cookie lists (`expires` or `expiry`, -1 for session cookies, milliseconds too), lists wrapped as `{"cookies": [...]}` (Playwright storage state, J2TEAM Cookies) and Cookie Quick Manager (Firefox). The format is picked from the file's content. JSON cookies are split per platform by domain and stored exactly like imported `cookies.txt` cookies. The button and its hint now say "Import cookies" and mention both formats.
- Why: Ryan's browser extension exports cookies as JSON, and ALO only accepted Netscape `cookies.txt`.
- Files: new `core/src/main/kotlin/com/alo/downloader/core/cookie/JsonCookies.kt` (`JsonCookies` reader and `CookieFiles` format detection) with `core/src/test/kotlin/com/alo/downloader/core/cookie/JsonCookiesTest.kt`; `app/src/main/java/com/alo/downloader/data/cookie/CookieRepository.kt` (`importCookiesTxt` renamed to `importCookies`), `app/src/main/java/com/alo/downloader/ui/accounts/AccountsViewModel.kt`, `app/src/main/java/com/alo/downloader/ui/accounts/AccountsScreen.kt` (file picker also offers JSON files), `app/src/main/res/values/strings.xml`, `app/src/main/res/values-zh-rCN/strings.xml`, `README.md`.

### Telegram: faster downloads

- What: Telegram downloads go faster and show their speed and time left.
  - Public posts: files of 4 MB or more now download in 4 parts at once (HTTP ranges), then are joined. Paused parts resume where they stopped. If the server refuses ranges, ALO falls back to one connection.
  - Logged-in downloads (TDLib: private chats, channels, big public videos): files are requested at TDLib's highest priority (32) instead of its lowest (1), up to 3 files of an album or channel batch download at once, and the finished file is moved out of TDLib's cache instead of copied (copied only when the two folders are on different storage), then dropped from the cache so it is not stored twice.
  - TDLib starts in the background when the app opens and Telegram is set up, so the first download does not wait for it to start.
  - The download list now shows speed and time left for Telegram, like the other engines.
- Why: Ryan reported that Telegram videos download slowly from both public and private channels.
- Limit: downloads through a Telegram account (private chats, and public videos too big for the web preview) also depend on Telegram's own speed limit for accounts without Telegram Premium. ALO cannot change that.
- Files: `app/src/main/java/com/alo/downloader/telegram/TelegramEngine.kt`, `app/src/main/java/com/alo/downloader/telegram/TdlibSession.kt`, `app/src/main/java/com/alo/downloader/telegram/TelegramRepository.kt`, `app/src/main/java/com/alo/downloader/AloApp.kt`, new `core/src/main/kotlin/com/alo/downloader/core/util/TransferMeter.kt` with `core/src/test/kotlin/com/alo/downloader/core/util/TransferMeterTest.kt`, and `app/src/androidTest/java/com/alo/downloader/LiveShareTest.kt` (the live Telegram check now picks a video post when there is one).

## v0.1.0-beta.10 (released 2026-12-18)

### X login: "Sign in with Google" now explains itself instead of a blank screen
- **Problem:** in the built-in X login, tapping "Sign in with Google" left a blank screen with
  no explanation.
- **Root cause:** Google does not allow its sign-in inside an app's built-in browser (WebView).
  It answers with a "disallowed_useragent" error or an empty page, whatever the app does; this
  is Google's policy, not an app bug, so "Sign in with Google" cannot work in ALO's login
  screen. The same applies to TikTok, Pinterest and other sites that offer Google sign-in.
- **Fix:** when a site's login page (any platform except YouTube, which logs in through
  Google's own page) sends the built-in browser to accounts.google.com, the app stops, goes
  back to the site's own login form and shows a note: log in with username or email and
  password instead; if the account only ever used Google, set a password first with the
  site's "Forgot password?" and the Gmail address; or import cookies.txt from a computer
  browser.
- **Files:** `core/src/main/kotlin/com/alo/downloader/core/login/LoginPageRules.kt` (new
  `GOOGLE_SIGN_IN` problem and `isGoogleSignInFromOtherSite()`),
  `core/src/test/kotlin/com/alo/downloader/core/login/LoginPageRulesTest.kt`,
  `app/src/main/java/com/alo/downloader/ui/accounts/WebLoginScreen.kt`,
  `app/src/main/res/values/strings.xml`, `app/src/main/res/values-zh-rCN/strings.xml`
  (new `login_problem_google`), `CHANGELOG.md`.

## v0.1.0-beta.9 (released 2026-12-18)

### Telegram: entering the API keys again no longer leaves the screen stuck on "closing"
- **Problem:** after saving new API keys over old ones (for example to fix a typo), the
  Telegram screen could show the old session's "closing" state instead of the phone-number
  step. The CI emulator caught it: `TelegramSetupTest` got `Unsupported(AuthorizationStateClosing)`
  where it expected the phone-number step.
- **Root cause:** `TelegramRepository` copied each session's login state into the screen's
  state with a coroutine that was never stopped. When the old session was closed for the new
  keys, its last states ("closing", "closed") could arrive after the new session's state and
  overwrite it.
- **Fix:** that coroutine is cancelled before the old session is closed, and saving keys
  sets the state to "starting" until the new session reports in.
- **Files:** `app/src/main/java/com/alo/downloader/telegram/TelegramRepository.kt`,
  `CHANGELOG.md`.

## v0.1.0-beta.8 (released 2026-12-17)

### Telegram: the app no longer crashes right after the API keys are saved
- **Problem:** after entering the API ID and API hash in the Telegram screen, the app closed
  itself. Any Telegram download that needed the Telegram session (private posts, channels,
  invite links, or public posts whose web preview has no media) started the same session
  and could close the app too.
- **Root cause:** when TDLib starts it reports "waiting for parameters" twice: once as the
  answer to `getAuthorizationState()` and once as an update. The app sent
  `setTdlibParameters` for both. TDLib rejects the second one ("Unexpected
  setTdlibParameters"), the app turned that into an exception inside a background coroutine
  with no exception handler, and on Android that kills the whole app. Reproduced on the CI
  emulator with the new `TelegramSetupTest` before the fix.
- **Fix:** the parameters are sent once per session and the repeat is ignored. If TDLib
  refuses the parameters (for example a wrong API ID), the Telegram screen now shows
  "Telegram could not start: ..." instead of the app closing. Both Telegram coroutine
  scopes now have an exception handler, so an error in a background step is shown on the
  screen instead of crashing the app.
- **Files:** `app/src/main/java/com/alo/downloader/telegram/TdlibSession.kt` (send parameters
  once, new `TelegramAuth.Failed` state, exception handler),
  `app/src/main/java/com/alo/downloader/telegram/TelegramRepository.kt` (exception handler),
  `app/src/main/java/com/alo/downloader/ui/telegram/TelegramLoginScreen.kt` (shows the
  failure), `app/src/main/res/values/strings.xml` and
  `app/src/main/res/values-zh-rCN/strings.xml` (new `telegram_failed` text),
  `app/src/main/java/com/alo/downloader/di/AppEntryPoint.kt` (exposes the repository to
  tests), `app/src/androidTest/java/com/alo/downloader/TelegramSetupTest.kt` (new: saving
  API keys reaches the phone-number step, twice, without crashing),
  `app/src/androidTest/java/com/alo/downloader/LiveShareTest.kt` (new live test: downloads
  the newest public post with a photo or video from Telegram's own channel), `CHANGELOG.md`.

### Download list: real thumbnails instead of a blank box
- **Problem:** finished downloads in the list showed only the platform badge on a grey box.
- **Root cause:** the task card only used the thumbnail address the site gave while the link
  was being checked (`DownloadTaskEntity.thumbnailUrl`). That address is only saved when a
  single link is checked in the configure sheet, so quick downloads, shared links and
  multi-link batches had none. Where it was saved it often expires or needs the site's
  cookies. The downloaded file itself, already on the phone, was never used.
- **Fix:** the card now shows, in this order: the first downloaded photo; a frame from the
  first downloaded video (10% in, since the first frame is often black, decoded by Coil's
  `VideoFrameDecoder`, which the app already registers); the site's thumbnail address; the
  platform badge. Nothing new is stored, so older downloads get thumbnails too.
- **Files:** `app/src/main/java/com/alo/downloader/ui/common/TaskCard.kt` (new
  `thumbnailSource()` and `taskThumbnail()`; `Thumbnail()` now takes any image model),
  `app/src/androidTest/java/com/alo/downloader/DownloadPipelineTest.kt` (the end-to-end
  download test now also loads the card's thumbnail from the downloaded video),
  `CHANGELOG.md`.

### X posts that only signed-in users can see: say "log in to X" instead of "Network error"
- **Problem:** the owner shared five x.com post links from his phone. All five failed with
  `[twitter][error] 'Unavailable'` from gallery-dl after yt-dlp had also failed, and the
  cards said "Network error" or "No downloadable media found". The posts open normally in
  his browser, so they were not deleted.
- **Root cause:** gallery-dl only raises `'Unavailable'` on its anonymous path (the one it
  uses when no X `auth_token` cookie is passed). X answers an anonymous request for a post
  it only shows to signed-in users (for example sensitive media) with an empty result, and
  gallery-dl turns that empty result into `'Unavailable'`. ALO's error classifier had no
  rule for that text, so it ranked as "unknown" and the yt-dlp error from the first attempt
  ("No video could be found", or a JSON download failure) was shown instead. On the test
  server (no proxy, no login), public X videos from SpaceX and Brooklyn Nets downloaded
  fine in the app with the bundled engines, so the engines themselves still work with X.
- **Fix:**
  - `ErrorClassifier` now maps `[twitter][error] 'Unavailable'`, `'NsfwLoggedOut'`,
    `'NsfwViewerHasNoStatedAge'`, `'Protected'` and `Tweet unavailable ('Nsfw…' / 'Protected')`
    to `LOGIN_REQUIRED`, which outranks the other engine's error, so the card offers the
    X login. With X cookies already passed it becomes `COOKIE_EXPIRED` (log in again).
    Other sites' "unavailable" wording keeps its old meaning.
  - The bundled gallery-dl goes from 1.32.17 to 1.32.22, which has X's current GraphQL
    query IDs and X's new user data layout (both changed since 1.32.17).
  - `tools/live-probe.sh` now checks ten public X posts at the same time with desktop
    yt-dlp, gallery-dl 1.32.17 and the newest gallery-dl, to show whether X rate-limits
    many requests at once.
- **Files:** `core/src/main/kotlin/com/alo/downloader/core/engine/ErrorClassifier.kt`,
  `core/src/test/kotlin/com/alo/downloader/core/engine/ErrorClassifierTest.kt`,
  `app/build.gradle.kts`, `HANDOFF.md`, `tools/live-probe.sh`, `CHANGELOG.md`.

## v0.1.0-beta.7 (released 2026-12-17)

### Launcher icon: smaller logo with more empty space around it
- **What:** the logo artwork itself is unchanged. It is scaled down to 78% of its old size
  inside the launcher icon, so it now takes about 47% of the 108dp adaptive-icon canvas
  (about 50dp) instead of about 60% (about 64dp). It is centred on the canvas. The legacy
  icons for Android 7.x (API 24-25) were rebuilt from the new foreground with the same
  navy background and the same shape as before.
- **Why:** the owner found the icon too full on his phone's home screen, with the logo
  nearly touching the edge of the icon shape. More margin makes it look cleaner and keeps
  it inside the area launchers never crop.
- **Files:** `app/src/main/res/mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/` -
  `ic_launcher_foreground.png`, `ic_launcher_monochrome.png`, `ic_launcher.png`,
  `ic_launcher_round.png`; `CHANGELOG.md`. The adaptive-icon XML files, the background
  colour and `drawable-nodpi/alo_logo.png` (the About screen logo) are unchanged.

### README: known limitations for Instagram private accounts
- **What:** a new *Known limitations: Instagram private accounts* section under
  *Status*, before *Known issues*.
- **Why:** the owner tested v0.1.0-beta.6 on a phone. Instagram login works and pictures
  from private accounts download. Videos and Stories from private accounts do not
  download, most likely because Instagram changed its system. This is recorded so it is
  not mistaken for a new bug. No code was changed and no fix is planned for now.
- **Files:** `README.md`, `CHANGELOG.md`.

## v0.1.0-beta.6 (PR #2, released 2026-12-17)

### Instagram login page came up blank on a phone
- **Problem:** in v0.1.0-beta.5 the in-app Instagram login page (the one that saves
  cookies for gallery-dl) showed a blank page on a real phone, with no message.
- **Root cause:** Compose's `AndroidView` gives a view `WRAP_CONTENT` layout params when
  it has none. A WebView with a wrap-content height lays pages out on a zero-height
  viewport, so CSS `vh`, `dvh` and `100%` heights all resolve to 0. Instagram's current
  login page ("wbloks") sizes its root with `dvh`, so the whole form sat inside a 0px box
  with `overflow: hidden`: the DOM had the form, but nothing was drawn and taps hit
  nothing. X's login page does not depend on viewport height, which is why it worked.
  Found on the CI emulator: the live login screen test measured `100vh = 0` and an
  ancestor chain of 0px boxes around Instagram's input field.
- **Fix:** the login WebView now gets `MATCH_PARENT` layout params in its factory. After
  the fix the same test measures `100vh` = the WebView height (661 CSS px) and X's page
  draws normally in the screenshot.
- **Other changes in this version:**
  - The login screen shows a card when the page fails or stays empty: rate limited
    (429), refused (401/403), server error (5xx), other HTTP error, network error, or a
    page with no visible text and no input field 6 seconds after it finished loading.
    The card has **Reload** and **Try another way** (switches to the WebView's own user
    agent and opens the site's home page). After that, it points to **Import
    cookies.txt** under Accounts as the last resort.
  - The card is kept when WebView shows its built-in "Webpage not available" page after
    an HTTP error (that page used to clear it, so a 429 showed no explanation).
  - WebView's `X-Requested-With` header (which tells sites the page is inside an app) is
    turned off where the WebView supports it (androidx.webkit 1.12.1,
    `REQUESTED_WITH_HEADER_ALLOW_LIST`). Meta's sites read this header.
  - `intent://` links that carry a `S.browser_fallback_url` now load that web page, the
    way Chrome does, instead of leaving the page where it was.
  - `javaScriptCanOpenWindowsAutomatically` is on, and page console errors, HTTP errors
    and network errors are logged under the `WebLogin` tag.
- **Files:**
  - `app/src/main/java/com/alo/downloader/ui/accounts/WebLoginScreen.kt`: `MATCH_PARENT`
    layout params (the fix), problem card, blank check, error handlers, intent
    fallback, console logging.
  - `app/src/main/java/com/alo/downloader/ui/accounts/LoginWebView.kt` (new): the login
    WebView's settings (JS, DOM storage, cookies, user agent, `X-Requested-With` off),
    shared by the screen and the tests.
  - `core/src/main/kotlin/com/alo/downloader/core/login/LoginPageRules.kt` (new): status
    code to problem kind, blank-page rule, `intent://` fallback parsing.
  - `core/src/test/kotlin/com/alo/downloader/core/login/LoginPageRulesTest.kt` (new).
  - `app/src/main/res/values/strings.xml`, `values-zh-rCN/strings.xml`: 8 new strings
    (`login_problem_*`, `login_try_other_way`).
  - `gradle/libs.versions.toml`, `app/build.gradle.kts`: `androidx.webkit` 1.12.1.
  - `app/src/androidTest/java/com/alo/downloader/LiveWebLoginTest.kt` (new): opens the
    real Instagram, X and Facebook login pages in a bare WebView and logs title, text,
    inputs and errors.
  - `app/src/androidTest/java/com/alo/downloader/LiveLoginScreenTest.kt` (new): opens the
    real login screen, logs whether a problem card showed, measures viewport units and
    what sits under the first input field, and logs an ASCII picture of the screen and
    of the WebView; screenshots go to `Download/ALO-shots`.
  - `.github/workflows/build.yml`: new `live_tests` input (pick live test classes) and
    `live_api` input (emulator API level, default 34); the live job keeps `WebLogin` log
    lines and the screenshots as artifacts.
- **Note:** Instagram sometimes answers 429 (too many requests) to GitHub's data-centre
  IPs, so a CI run may show the rate-limit card instead of the form.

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
