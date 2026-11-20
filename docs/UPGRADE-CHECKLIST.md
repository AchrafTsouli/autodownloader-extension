# Anime Orbit upgrade checklist

Progress for the upgrade program: small tasks first, then medium, then large.
Each finished task says how to try it. After a tier, reload the extension in
`chrome://extensions` (or `edge://extensions`, `brave://extensions`) and refresh
any WitAnime tabs.

Legend: `[x]` done · `[ ]` to do

> **Note:** the project was later reorganised into folders (see `README.md`). File names below are unchanged, but they now live under `src/`, e.g. `background.js` → `src/background/background.js`.

## S: small tasks
- [x] **S1** First-run setup
- [x] **S2** Right-click menu on WitAnime links
- [x] **S3** Keyboard shortcuts
- [x] **S4** Next episode / Continue buttons in the dock
- [x] **S5** Live download progress in the dock
- [x] **S6** "Also mark episodes 1–N−1 watched?"
- [x] **S7** Draggable dock
- [x] **S8** Unwatched count on the toolbar icon
- [x] **S9** Open file / Show in folder
- [x] **S10** Automatic retry after 30 minutes
- [x] **S11** Follow from the schedule page
- [x] **S12** Weekly summary notification

## M: medium tasks
- [x] **M1** Site address setting + compatibility check
- [x] **M2** Watched / downloaded badges on WitAnime's episode grid
- [x] **M3** Smarter new-episode checks
- [x] **M4** Settings page
- [x] **M5** Download window (e.g. only at night)
- [x] **M6** Host scoreboard
- [x] **M7** Download settings per anime
- [x] **M8** Optional cleanup of watched files
- [x] **M9** Search WitAnime from the popup
- [x] **M10** Season stats page

## L: large tasks
- [x] **L1** Two downloads at once
- [x] **L2** Import from MyAnimeList / AniList

---

## Done log
<!-- Each finished task adds a line here: what changed, how to try it, files touched. -->
- **S1 First-run setup.** On a fresh install, a 3-step welcome page opens: quality, browser or IDM (with tidy file names), automatic watched tracking. **Try:** ⚙ Settings → *Run first-time setup again*. Files: `welcome.html`, `welcome.js`, `pages.css` (shared style for full pages), `orbit-features.js` (new), `background.js`, `library-ui.js`.
- **S2 Right-click menu.** Right-click an episode/movie link → *Download with Anime Orbit*; an anime link → *Follow with Anime Orbit*. The same items appear when right-clicking the page itself. A notification confirms (or says "added to the waiting list"). New shared helpers: `followFromUrl` (follow by URL alone) and `quickDownload`. **Try:** on WitAnime's homepage, right-click any anime card. New permission: `contextMenus`. Files: `orbit-features.js`, `tracker-background.js`, `background.js`, `manifest.json`.
- **S3 Keyboard shortcuts.** On a WitAnime episode tab: **Alt+Shift+D** downloads it, **Alt+Shift+W** marks it watched (followed anime), **Alt+Shift+N** opens the next episode (on an anime page: your next unwatched one). Not Alt+D, which browsers use for the address bar. **Try:** open an episode and press Alt+Shift+D. Change keys: ⚙ Settings → *Change shortcuts*, or `chrome://extensions/shortcuts`. Files: `manifest.json` (`commands`), `orbit-features.js`, `tracker-background.js` (`setEpisodeWatched`, `markEpisodeByUrl`), `library-ui.js`.
- **S4 Next / Continue.** The dock shows **Next episode ▶** on episode pages (when the next one exists) and **▶ Continue: episode N** on anime pages you follow (your first unwatched). **Try:** open any episode of a followed anime. Files: `witanime-page.js`.
- **S5 Live download progress in the dock.** While a queue runs, the dock shows the anime, `done / total`, a bar, and what the current episode is doing (e.g. "waiting for the host", "needs you: solve the check") plus how many requests are waiting. It updates live. **Try:** start a download, then open any WitAnime page. Files: `witanime-page.js`.
- **S6 "Also mark earlier episodes?"** When the episode you're on is watched (by hand, shortcut, or automatically) and earlier ones aren't, the dock asks *Also mark episodes 1–N−1 as watched?* — *Yes* / *No thanks* (remembered for that page). Files: `witanime-page.js`, `tracker-background.js` (page state now includes known episodes).
- **S7 Draggable dock.** Drag the dock by its header (or the round button when minimized). The position is remembered; double-click the header to reset it to the corner. Files: `witanime-page.js`.
- **S8 Unwatched count on the toolbar icon.** When no download is running, the Anime Orbit icon shows your unwatched-episode total (purple badge; hover shows the full text). Download progress and failures still take priority. Turn it off: ⚙ Settings → *Show the unwatched count…*. Files: `orbit-features.js`, `background.js`, `orbit-library.js`, `library-ui.js`.
- **S9 Play file / Show in folder.** Finished browser downloads get **▶ Play** and **📁 Folder** buttons: in the Downloads tab's episode rows, in *Download history and failures*, and in anime details for a selected downloaded episode. If the file was moved or deleted, it says so. (IDM downloads can't be tracked.) New permission: `downloads.open`. Files: `popup.js`, `popup.html`, `download-library.js`, `library-ui.js`, `manifest.json`.
- **S10 Automatic retry.** When a queue stops because of failures, it retries the unfinished episodes once, 30 minutes later (only if nothing else is downloading). The popup shows "Failed episodes retry automatically at HH:MM", and a notification says when it starts. A retry never schedules another retry. Turn it off: ⚙ Settings → *Retry failed downloads once*. Files: `orbit-features.js`, `background.js` (`retryUnfinished`), `popup.js`.
- **S11 Follow from the schedule page.** Every card on `witanime.site/schedule` gets a **＋ Follow** chip (bottom of the poster in day view, top corner in the week grid); anime you follow show **✓ Following**. One click follows without leaving the page. **Try:** open WitAnime's schedule. Files: `schedule-follow.js` (new), `orbit-features.js` (`FOLLOW_URL`), `tracker-background.js`, `manifest.json`.
- **S12 Weekly summary.** Every Sunday from 10:00 (outside quiet hours) a notification sums up your week: new episodes, how many you watched, and how many anime you're behind on. Clicking it opens the full dashboard. Turn it off: ⚙ Settings → *Weekly summary notification*. Files: `orbit-features.js`, `orbit-library.js` (`weeklySummaryDue`, `weeklySummaryText`), `tests/run-tests.js`.

**S tier checked:** unit tests pass, and a smoke test ran the dock and schedule chips against real WitAnime pages in a simulated browser (18/18 checks, after fixing chips missing on 61 of 136 schedule cards).
- **M1 Site address + compatibility check.** WitAnime's address now lives in one place (`site-config.js`) instead of ~25 hardcoded spots. New **Settings page** (`settings.html`, also the extension's *Options*): enter a new address if WitAnime moves — the browser asks for permission once, the on-site panel/schedule chips are registered for the new address, and your library + download history are moved over. **Check compatibility** runs homepage → anime page → episode page → live download links → schedule and shows ✓/✗ with the reason (live run from here: 4/4 network checks passed; the download-link step runs in your browser). **Try:** ⚙ in the popup (or right-click the toolbar icon → Options) → *Check compatibility*. New permissions: optional access to another https site (only asked when you change the address). Files: `site-config.js` (new), `settings.html`/`settings.js` (new), `orbit-features.js`, and the address checks in `background.js`, `tracker-background.js`, `orbit-library.js`, `tracker-popup.js`, `anime-detail.js`, `anime-content.js`, `popup.js`, `witanime-page.js`, `witanime-schedule.js`, `welcome.js`, `manifest.json`.
- **M2 Badges on the episode grid.** On WitAnime's anime and episode pages, every episode tile shows a green **✓** if you watched it and a purple **⬇** if you downloaded it (from your download history too, so it works for anime you don't follow). Works in all of WitAnime's episode views and stays on when the site re-renders the list; updates live when a download finishes. **Try:** open an anime you've watched/downloaded episodes of. Files: `witanime-page.js`, `background.js` (`EPISODE_DOWNLOADS`). Smoke test: 22/22.
- **M3 Smarter new-episode checks.** Instead of checking every followed anime once an hour, each anime is checked **every 10 min** within ±2 h of the hour its episodes usually appear (learned from its last 8 releases), **every 15 min** on the rest of its release day and the day after, and **every 6 h** on other days (waking up in time for release day). Unknown release day: hourly, as before. Result: faster alerts, fewer requests to WitAnime. **Try:** nothing to do; release-day alerts simply arrive sooner. Files: `tracker-background.js` (`nextCheckDelay`), `background.js`, `popup.html`, `tests/run-tests.js` (7 new checks).
- **M4 Settings page.** One full-page **Settings** (⚙ in the popup header, or the extension's *Options*) with four cards that save as you change them: **Downloads** (default quality, browser/IDM, preferred host, fallback, host order with ↑/↓, tidy file names, auto-retry), **Tracking & notifications** (auto-watched, toolbar count, weekly summary, quiet hours, theme, density, spoiler-safe, shortcuts, setup), **WitAnime address** (M1), and **Your library data** (backup/restore, recovery, undo unfollow, browser sync, calendar and diagnostics export). The popup's old *Library settings* dialog is gone; its button now opens this page, and the season/year picker moved into the Seasons tab. **Try:** click ⚙ in the popup. Files: `settings.html`, `settings.js`, `pages.css`, `library-ui.js`, `tracker-popup.js`, `popup.html`, `tracker-background.js`, `tests/run-tests.js`. Smoke test: 7/7.
- **M5 Download window.** ⚙ Settings → Downloads → *Only start downloads during these hours* (e.g. 1 → 7). Downloads requested outside the window (on-page buttons, right-click, shortcuts, “Download next”, automatic downloads of new episodes) go to the waiting list and start by themselves when the window opens; the dock/notifications say "will download at 01:00". The popup's waiting list shows when it starts and has **Start now** to skip the wait; the popup's own Start button is never delayed. Files: `orbit-library.js` (`inDownloadWindow`, `nextWindowStart`), `background.js`, `tracker-background.js` (auto-downloads now use the same path), `orbit-features.js`, `settings.html`/`settings.js`, `popup.js`/`popup.html`, `witanime-page.js`, `tracker-popup.js`, tests (+6).
- **M6 Host scoreboard.** Every download attempt is recorded per host (success/failure and time until the download started; stops, skips and expired pages don't count against a host). In automatic mode your host order is kept, but a host that fails at least half the time (after 3+ tries) is tried after the reliable ones, and captcha hosts stay last. ⚙ Settings → Downloads → **Host scoreboard** shows tries, success %, average start time and status (good / tried later / captcha), with *Reset scoreboard*. Files: `background.js` (`recordHostResult`, `unreliableHosts`), `settings.html`/`settings.js`, `pages.css`, tests (+3).
- **M7 Download settings per anime.** In an anime's details (click its title in the popup) → *Download settings for this anime*: quality, sub/dub, language and host, each defaulting to "Use my default". They apply to every download of that anime (on-page buttons, right-click, shortcuts, “Download next”, automatic downloads), pre-fill the popup's download form on its pages, and are kept in backups. **Try:** set an anime to HD, then press *⬇ Download* on one of its episodes. Files: `orbit-library.js` (`validateAnimeDownloadPrefs`), `background.js` (`savedDownloadOptions(slug)`), `tracker-background.js`, `library-ui.js`, `popup.js`, tests (+3).
- **M8 Optional cleanup.** Off by default — turn on in ⚙ Settings → Downloads → *Cleanup*. Then, when episodes with a downloaded file become watched (by hand, shortcut or automatically), one notification asks *Delete file* / *Keep* (one notification even if you mark many at once). Anime details also get **Delete watched files…**, which lists every file first and asks before deleting. Nothing is ever deleted without your click. Files: `orbit-features.js`, `orbit-library.js`, `settings.html`/`settings.js`, `library-ui.js`.
- **M9 Search WitAnime from the popup.** The popup's search box (*Search your library or WitAnime*) still filters your own anime, and now also shows an **On WitAnime** list below them: poster, title, Anime/Movie, **＋ Follow** (one click, no need to open the site) or **✓ Following**, and **Open ↗**. It uses the site's quick search with your session and falls back to WitAnime's full search page (tested on the live page: 24 results with titles and posters). Files: `tracker-background.js` (`searchSite`, `parseSearchPage`), `orbit-features.js` (`SITE_SEARCH`), `library-ui.js`, `popup.html`, `orbit.css`.
- **M10 Season stats page.** **📊 Your stats** (popup → library tools) opens a page with: time watched, episodes this week, anime followed/completed, unwatched episodes and average rating; a bar chart of episodes watched per week (last 12 weeks) and by day of the week, with hover/keyboard tooltips and a *Show as table* view; your list by watch status; highest-rated anime and top tags. Filter by season at the top. Re-marking the same episode counts once. Chart colour validated for contrast on both themes. Files: `stats.html`, `stats.js` (new), `library-ui.js`. Smoke test: 8/8.

**M tier checked:** all unit tests pass (`node tests/run-tests.js`); simulated-browser smoke tests: dock 22/22, Settings 7/7, Stats 8/8; live checks against WitAnime: compatibility check (4/4 network steps), anime-page parser, search-page parser (24 results).
- **L1 Two downloads at once.** ⚙ Settings → Downloads → *Episodes at once*: **1** (default, most reliable) or **2**. With 2, two episodes go through the slow start phase together (reading the episode page, host countdowns, Mega preparing the file) — files were already downloading in the background while the next episode started. Details that keep it safe: WitAnime still gets at most one request every 4 s (shared pacing), the second worker starts 3 s later, a failure stops new episodes from starting, **Skip** skips only the oldest running episode (Stop still stops everything), and each finished download is matched to the right episode by the exact page it came from (if two episodes on the same host can't be told apart, the longest-waiting one gets it). The popup and dock show both running episodes. Files: `background.js` (worker pool, per-episode cancellation, download matching), `orbit-library.js`, `popup.js`, `witanime-page.js`, `settings.html`/`settings.js`, tests (+2 groups: pool limits/failure stop, same-host matching).
- **L2 Import from MyAnimeList / AniList.** ⚙ Settings → *Import from MyAnimeList or AniList*. Choose your MAL export file (Profile → Export → Anime list, unzipped `.xml`), or type a public AniList username (the browser asks once for permission to contact AniList; only the username is sent). Pick which statuses to bring over (Watching, Rewatching, On hold and Plan to watch by default). Each anime is searched on WitAnime one at a time (tries the English title too when the first search is unclear), then a review table shows the best match with alternatives and a label: *exact*, *likely*, *check*, *not found*, *already following*. Confident matches are pre-ticked; nothing happens until you press **Import N anime**, which follows each one and sets watched episodes, status and score. Read-only for MAL/AniList; up to 150 anime per import. Files: `orbit-library.js` (`parseMalExport`, `parseAniListResponse`, `rankImportMatches`, `titleMatchScore`), `settings.html`/`settings.js`, `tracker-background.js` (`import_progress`), `orbit-features.js`, `pages.css`, tests (+10 checks). Smoke test: 7/7.

---

## Final check (version 5.0.0)

- `node tests/run-tests.js`: all pass.
- Simulated-browser smoke tests against real WitAnime pages: on-page dock 22/22, Settings 7/7, Stats 8/8, Import 7/7.
- Full service worker loads with every imported file and creates its alarms.
- Live checks against witanime.site: compatibility check (homepage, anime page, episode page, schedule), anime-page parser, search-page parser.
- **Not tested here:** a real Chromium window (none installed in this environment). Please reload the extension and try the "Try:" steps above, especially downloads with *Episodes at once: 2*, the context menu and keyboard shortcuts.

**After reloading:** the extension now asks for `contextMenus` and `downloads.open` (permission prompts are normal for an unpacked extension). Access to another site is only requested if you change the WitAnime address or connect AniList.
