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

## Notes for contributors

- Paths in `manifest.json`, `chrome.scripting` calls and `chrome.runtime.getURL(...)` are relative to the extension root (for example `src/popup/popup.html`).
- `importScripts(...)` in `src/background/background.js` is relative to that file.
- Never hardcode the WitAnime address. Use `siteOrigin()`, `isSiteUrl()` and the related helpers in `src/shared/site-config.js`.
