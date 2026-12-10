# DownRoute

An LSPosed module that sends browser downloads straight to your download manager (1DM, ADM and others), the way IDM takes over downloads on Windows. No share sheet, no copy and paste.

Made for browsers that have no "use an external download manager" setting, Brave first of all.

## Status

This is an early version. The code builds, its unit tests pass, and the hook points were checked against the real Brave 1.101 (Chromium 159) APK. It has **not** had wide testing on devices yet, so expect rough edges and please report them.

## What it does

- Catches a download inside the browser and opens your download manager with the link, the file name and the referring page.
- Decides by rules, like IDM: a list of file types, a minimum size, sites to leave alone, private tabs on or off.
- Never loses a download: the download manager is started first, and only when it accepted the link is the browser's own copy cancelled. If anything fails, the browser just keeps downloading.
- Optional "Send or keep?" question in the browser for each download.
- A Quick Settings tile to pause routing for a moment.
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
2. Enable DownRoute in LSPosed and tick your browsers.
3. Force-stop each ticked browser once.
4. Open DownRoute, choose the download manager, and tap **Send a test download**.

## Limits

- **Logged-in downloads in Chromium browsers.** Chromium does not expose its cookies to this kind of hook, so the download manager gets the link and the referring page only. Files that need your login session (private cloud files, some forums) will fail there. Add those sites to *Excluded sites*, or use *Ask each time*. WebView browsers do pass cookies.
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
