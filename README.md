# Anime Orbit

A Chromium extension (Chrome, Edge, Brave) for WitAnime. It follows seasonal anime, sends new-episode alerts, tracks what you watch, and downloads episodes from WitAnime's file hosts.

The native Android app lives in `android/`. Its player, offline downloads, library and reliability changes are described in [Android 1.1](docs/ANDROID-1.1.md), including build commands and device checks. Use the optimized release APK for everyday viewing.

## Install (unpacked)

1. Open `chrome://extensions` (or `edge://extensions`, `brave://extensions`).
2. Turn on **Developer mode**.
3. Click **Load unpacked** and choose this folder (the one with `manifest.json`).

After pulling changes, click the reload icon on the extension's card, then refresh any open WitAnime tabs.

## Project structure

```
manifest.json            Extension manifest (MV3)
assets/icons/            Toolbar icons and the Orbit logo
src/
  background/            Service worker
    background.js          Download queue: episode extraction, hosts, waiting list, file names
    tracker-background.js  Library: follow, new-episode checks, progress, search, import
    orbit-features.js      Browser features: context menu, shortcuts, badge, retry,
                           weekly summary, site address, compatibility check, cleanup
  shared/                Code used by several parts (no side effects beyond definitions)
    site-config.js         WitAnime address (change it in Settings if the site moves)
    host-config.js         Supported file hosts and their timeouts
    orbit-library.js       Settings/preferences validation, backups, import parsing
    tracker-progress.js    Watched-episode progress helpers
    tracker-schedule.js    Release weekday helper
    witanime-schedule.js   WitAnime schedule parser
    queue-tools.js         Queue editing helpers
  injected/              Scripts injected into WitAnime episode tabs (page context)
    anime-content.js       Reads the episode's download sources
    site-request.js        Shared request pacing for WitAnime
  content/
    witanime/            Content scripts on WitAnime pages
      witanime-page.js     The on-page Anime Orbit panel and episode badges
      schedule-content.js  Syncs the weekly schedule
      schedule-follow.js   Follow chips on the schedule page
    hosts/               Content scripts on file hosts (one per host)
      captcha-watch.js     Notices "I'm not a robot" checks and asks you to solve them
      *-content.js         Host-specific download automation
  popup/                 Toolbar popup (This Week, Seasons, Downloads)
  pages/                 Full-page views: welcome.html, settings.html, stats.html
tests/run-tests.js       Regression tests (Node, no dependencies)
tools/                   Developer helpers (UI preview screenshots, icon rendering)
docs/                    Roadmap, verification notes, upgrade checklist
```

## Tests

```
npm test
```

The tests load the extension's scripts in Node sandboxes with stubbed browser APIs. They find files by name anywhere under `src/`.

Android unit tests (playback rules, backups, site address, and the WitAnime parsers):

```
.\android\gradlew.bat -p android :app:testDebugUnitTest
```

The parser tests read pages saved from the site in `android/app/src/test/resources/witanime/` (scripts and styles stripped). When screens come up empty after a site change, save fresh copies of those pages and rerun the tests to see which parser broke. In the app, Settings › Site checks the live site the same way and lets you change its address.

The extension's bundled schedule fallback is ignored after 120 days. To refresh it, save the site's `/schedule` page, update `snapshotGroups` in `src/shared/witanime-schedule.js`, and run `node tests/run-tests.js <saved page>` to confirm they match.

## Android release signing

The phone installs an update only if it is signed with the same key as the installed app. Release builds read that key from `android/keystore.properties` (not committed), which points to `C:/Users/<you>/.android/anime-orbit-release.keystore`. Keep a copy of that keystore somewhere safe: without it, the next update needs an export, uninstall and import. Debug builds install separately as "Orbit Debug" (`com.animeorbit.app.debug`), so testing never touches the real library.

To build updates on another computer:

1. Get the project (copy the folder or clone it). It also needs Android Studio or the Android SDK, and a JDK.
2. Copy `anime-orbit-release.keystore` to that computer by USB stick or a private cloud drive, for example into `C:/Users/<name>/.android/`.
3. Create `android/keystore.properties`:

   ```
   storeFile=C:/Users/<name>/.android/anime-orbit-release.keystore
   storePassword=<the keystore password>
   keyAlias=anime-orbit
   keyPassword=<the keystore password>
   ```

If the build prints "keystore.properties not found", step 3 is missing and the phone will refuse that update.

## Publishing Android updates

Installed apps check this repository's GitHub Releases when they open (at most every 6 hours) and in Settings › Updates. They offer any release tagged `android-v<version>` whose version is newer than theirs, with the APK attached, then download it and open Android's installer. The first time, Android asks to allow Anime Orbit to install apps. The library and downloads are kept.

1. Raise `versionCode` and `versionName` in `android/app/build.gradle.kts`.
2. Sign in to GitHub once on this computer: `gh auth login`.
3. Run `.\tools\release-android.ps1 -Notes "What changed"` (add `-Draft` to check the release on GitHub first, then publish it there).

The script runs the unit tests, builds the signed release, keeps a copy in `output/release/`, and creates the release. An APK signed with another key is refused by phones, so updates must be built where `keystore.properties` points to the release key.

## Moving the library between the extension and the phone

- Extension → phone: export a backup in the extension's Settings, then Import it in the app (Settings › Backup).
- Phone → extension: in the app, Settings › Backup › Export for extension, then restore that file in the extension's Settings without "Replace".
- Both directions add new titles and combine watched episodes for titles followed on both sides; the receiving side keeps its other details and settings. Movies stay on the phone (the extension follows anime only). The two sides must use the same site address.

## Notes for contributors

- Paths in `manifest.json`, `chrome.scripting` calls and `chrome.runtime.getURL(...)` are relative to the extension root (for example `src/popup/popup.html`).
- `importScripts(...)` in `src/background/background.js` is relative to that file.
- Never hardcode the WitAnime address. Use `siteOrigin()`, `isSiteUrl()` and the related helpers in `src/shared/site-config.js`.
- The WitAnime content scripts in `manifest.json` cover only the default address. For any other address, `src/background/orbit-features.js` registers the same scripts at runtime (`siteScriptsFor`). If you add or rename a WitAnime content script, update both places.
