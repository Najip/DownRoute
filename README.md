# DownRoute

An LSPosed module that sends browser downloads straight to your download manager (1DM, ADM and others), the way IDM takes over downloads on Windows. No share sheet, no copy and paste.

Made for browsers that have no "use an external download manager" setting, Brave first of all.

## Status

This is an early version. The code builds, its unit tests pass, and the hook points were checked against the real Brave 1.101 (Chromium 159) APK. It has **not** had wide testing on devices yet, so expect rough edges and please report them.

## What it does

- Catches a download inside the browser and opens your download manager with the link, the file name and the referring page.
- Passes your login along, like IDM's browser add-on: the cookies the browser holds for the link and the browser's User-Agent, so downloads that need a login work in the download manager.
- Decides by rules, like IDM: a list of file types, a minimum size, sites to leave alone, private tabs on or off.
- Never loses a download: the download manager is started first, and only when it accepted the link is the browser's own copy cancelled. If anything fails, the browser just keeps downloading.
- Optional "Send or keep?" question in the browser for each download.
- A Quick Settings tile to pause routing for a moment.
- **Save to /sdcard/Download** (optional): skips the download manager's own folders. By default the type folder is kept (Download/1DM/Compressed becomes Download/Compressed); **Folders → Download only** puts everything in Download itself. ADM saves there directly. For 1DM, tick 1DM in DownRoute's LSPosed scope: 1DM's own download window then shows the real folder (Download/Compressed), and you can still change it there. 1DM's settings are never changed, and downloads you start in 1DM yourself keep 1DM's folders. Without 1DM in scope, DownRoute moves the finished file with root instead.
- **Root tools**: shows whether DownRoute has root, restarts the scoped apps on request, and restarts them by itself after DownRoute is updated (except 1DM, so its running downloads aren't cut).
- **In-app updates** from GitHub (Canary, Pre-release or Release), checked and installed with root.
- Settings apply at once; the browser does not need a restart.

## Supported browsers

| Kind | Examples | How |
| --- | --- | --- |
| Chromium-based | Brave, Chrome, Cromite, Kiwi, Thorium, Vivaldi | Chromium's own download callbacks |
| WebView-based | DuckDuckGo, Via, FOSS Browser, in-app browsers | WebView's download listener |
| Anything using Android's downloader | many small browsers and apps | `DownloadManager.enqueue` |

Tick any app in LSPosed; the module picks the fitting method by itself. Firefox already has this feature built in and is not covered.

## Supported download managers

Dedicated hand-off (file name and headers): **1DM+**, **1DM**, **1DM Lite**, **ADM**, **ADM Pro**.
Generic hand-off (link only): Free Download Manager, Download Navi, or any app you pick or name in the settings.

"Automatic" uses the first of these that is installed.

## Install

1. Download the APK from [Releases](https://github.com/Najip/DownRoute/releases):
   - `api102` for current LSPosed (libxposed API 101 or newer; the number is the newest API the build targets),
   - `legacy` for older LSPosed (classic Xposed API 93 or newer).

   Both are the same app; install only one. If unsure, try `api102` first: when the app says "Module is not active" although it is enabled, use `legacy`.
2. Enable DownRoute in LSPosed and tick your browsers (and 1DM, if you use Save to Download with it).
3. Open DownRoute and tap **Restart scoped apps** (needs root), or force-stop each ticked browser yourself.
4. Choose the download manager and tap **Send a test download**.

## Logged-in downloads

IDM's browser add-on sends the browser's cookies with every download it takes over. DownRoute does the same from inside the browser:

- **Chromium browsers:** Chromium has no Java API for cookies, so DownRoute reads its cookie database from inside the browser process. It first asks the browser to write cookies it still holds in memory, so a login made seconds earlier is included. The browser's exact User-Agent is sent too, because some sites tie a login to it.
- **WebView browsers and the system downloader:** the cookies and headers the app itself would have used.

To check that your download manager accepts them, tap **Send a test download** in the app. It downloads `DownRoute-header-check.json`, a short list of the headers the download manager sent. If it contains `downroute_check=ok`, logged-in downloads will work.

## Limits

- **Private tabs.** Their cookies exist only in memory, so a download from a private tab goes without the login.
- **"Desktop site" tabs.** The User-Agent sent is the phone one. If a site rejects that, set the desktop string under *User-Agent*.
- **1DM and Save to Download without 1DM in scope.** The move needs root and looks in 1DM's default folder (Download/1DM). A file is moved once 1DM has closed it and it hasn't changed for half a minute; pausing a download in 1DM for longer than that can get the unfinished part moved. 1DM's own list keeps pointing at the old place.
- **In-app updates and signing.** Android only installs an update signed with the same key as the installed app. CI builds are signed with a temporary key until the repository has its signing secrets.
- **One-time links.** A Chromium download is taken over just after it starts, so the server has already seen one request. A link that works exactly once will fail in the download manager.
- **Form results.** A download that is the reply to a submitted form (POST) is recognised and left in the browser.
- **blob:, data: and other non-http links** stay in the browser.

## How it works

Chromium release builds are obfuscated, but its C++ download code reports to Java through a few methods it finds by name, so those names cannot change: `DownloadInfo.createDownloadInfo`, `DownloadItem.createDownloadItem`, `DownloadManagerService.onDownloadItemCreated/Updated`. DownRoute reads the download from the arguments of these calls and cancels the browser's copy with the same intent that the Cancel button of Chromium's download notification sends. That is why one build works across Chromium versions and forks.

See the comments in [`ChromiumEngine.java`](app/src/main/java/io/github/najip/downroute/hook/ChromiumEngine.java) for details.

## Build

```sh
./gradlew :app:assembleModernRelease :app:assembleLegacyRelease
```

Needs JDK 17 or newer and the Android SDK (platform 37). APKs land in `app/build/outputs/apk/`.

## License

GPL-3.0. See [LICENSE](LICENSE).
