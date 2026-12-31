# ALO for Windows

The phone's app in a Windows window. Same screens, queue, engines and rules; only what Android does is replaced.

| Folder | What |
|---|---|
| `core/` | Pure Kotlin rules, used by both |
| `shared/src/main/kotlin` | Screens, view models, queue, database entities. A plain folder compiled by both `:app` and `:desktop`, not a module |
| `app/` | What only the phone has |
| `desktop/` | The Windows classes with the same names as the phone's Android ones, the window, Dagger |
| `desktop/host/` | Browser, Python processes, ffmpeg player, Windows calls. No Compose, so it builds and tests anywhere |

- **Texts:** the phone's `strings.xml`; `desktop/src/main/res/values*/strings.xml` replaces the ones that say "tap" or "phone". `GenerateAloSources` in `build.gradle.kts` makes `R` from them.
- **Engines:** `tools/desktop-bundle.py` (run on Windows, every file pinned by SHA-256) fills `bundle/windows-x64`: Python, yt-dlp, gallery-dl, ffmpeg, aria2c, QuickJS. `ALO_BUNDLE` points to another bundle, `ALO_PYTHON` to another Python. Python, yt-dlp and gallery-dl versions also stand in `app/build.gradle.kts`: change both. FFmpeg's download address disappears in late 2028.
- **Browser:** the installed Edge, else Chrome, always with ALO's own profiles, never the user's. A login to a known site is a plain window ALO is not connected to and reads after it closes. Hidden pages are headless, driven over private pipes (not a port, which every program could use).
- **Data:** `%LOCALAPPDATA%\ALO` (library, settings, `logins.bin` sealed by Windows for this user, `logs/alo.log`). An uninstall keeps it.
- **Database:** `AloDatabase` exists twice, here and in `app/`. Raise both versions together and give both the migration.

## Build and test

Google's Maven is needed. `./gradlew :desktop:run` starts it, `:desktop:installer` makes the MSI (Windows only), `:desktop:portableZip` the zip. `.github/workflows/desktop.yml` tests everything on Windows, including installing, updating and uninstalling. The Screens job prints a picture of every screen into its log; `tools/shots.py` takes them out.

## Release

Tag `windows-vX.Y.Z` or `windows-vX.Y.Z-beta.N`, always a prerelease, so it is never GitHub's "latest" and the phone never takes it for an update. Actions → Desktop release → tag. Before that workflow is on the default branch: push `desktop/release-tag.txt` with the tag as its only line to the branch `claude/desktop-release`. `tools/check_windows_release.py` refuses a tag that would push the phone's newest release out of the 20 that older phone versions read.
