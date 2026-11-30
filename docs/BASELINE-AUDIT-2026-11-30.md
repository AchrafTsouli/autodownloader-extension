# Anime Orbit baseline audit

Reviewed 30 November 2026. Scope: the Chromium extension, native Android app, and Witanime's public website. This is a baseline for choosing improvements; application behavior was not changed.

The extension is primarily a personal tracking and file-host download companion. Android is a native browsing, streaming and offline-viewing client with a smaller tracking feature set. Witanime supplies discovery, metadata, release listings, accounts and third-party media sources. Their capabilities overlap, but their libraries and behavior are not unified.

## Evidence and verification limits

- Inventoried 74 files under `src/` and `android/app/src/main/`, plus manifests, build configuration, tests, development tools and existing documentation.
- Inspected implementation across background processing, tracking, parsing, settings, backups, queues, host adapters, native/WebView playback, stream storage, UI, notifications and widget.
- Extension regression suite printed `All Auto Downloader regression tests passed.` All 39 JavaScript files under `src/`, `tests/` and `tools/` passed `node --check`.
- Android verification: `gradlew.bat :app:assembleDebug --offline --console=plain` completed successfully (36 actionable tasks). Warnings: deprecated DataSourceBitmapLoader and HlsDownloader constructors, deprecated bottom-sheet state API, and one native library packaged without symbol stripping. These did not prevent building the APK.
- Website inspected in a live browser. The separate web reader returned HTTP 403 and terminal DNS resolution failed; those failures do not mean the website is unavailable in an ordinary browser.
- Public pages inspected: home, anime catalogue and filters, movies catalogue, seasonal page, schedule, search suggestions and full results, representative anime and movie details, an episode page and its download/report controls, login, registration, password recovery, contact, requests, terms, privacy and DMCA.
- Account-only watchlist, favorites and profile behavior were not exercised. Public links and information pages establish that these exist, but do not establish every authenticated feature.
- No account was created, report/contact/request submitted, real media downloaded, or user library imported/modified. No Android device playback, airplane-mode playback, battery/doze behavior, CAPTCHA flow, IDM completion or real browser-sync transfer was tested.
- Website inventories describe page families and representative content. They are not a crawl of every title, every host, or every possible account state. Source-supported behavior is distinguished below from live verification.

## Extension inventory

### Platform and structure

- Manifest V3 Chromium extension, Anime Orbit version 5.0.0. No package dependencies; Node regression runner.
- Service worker: `background.js` handles download jobs; `tracker-background.js` handles the library and release checks; `orbit-features.js` handles browser integration and related utilities.
- Shared modules cover site address, hosts, progress, release weekdays, schedule parsing, library validation and queue editing.
- Popup contains This Week, Seasons and Downloads; the same popup supports a full dashboard. Separate Settings, Stats and Welcome pages.
- Injected scripts read download sources and prepare website tokens in the episode page's session. Content scripts add the Witanime dock, episode badges and schedule follow buttons; host-specific scripts handle file-host pages.
- Permissions include storage, alarms, notifications, tabs, scripting, downloads/open, activeTab and context menus. Known site/host origins are declared; other HTTPS origins require optional permission.

### Library and progress

- Follow anime from its page, the schedule, search, context menu or import matching. Following currently requires an `/anime/` URL and at least one episode for its baseline.
- Watching, Planning, Completed, On hold, Dropped and Rewatching statuses; favorite, archive, pause checking, tags/custom lists and notes.
- Explicit watched episode sets support gaps; Continue targets the first missing episode. Mark individually, set an exact selection, mark all, clear, undo in detail, or use contiguous last-watched editing.
- Dated watch/unwatch history, editable viewing dates, per-anime duration estimates, anime/episode ratings, episode notes and rewatch snapshots.
- Downloaded state is separate from watched state. Browser-confirmed completion updates the ledger; manual downloaded confirmation is also available.
- Search and filter the personal library by title/tags, status, favorites and archive; sort by title, unwatched episodes, release day, rating or watch change; bulk status editing.
- Seasons groups the user's saved library. It is not the website's public seasonal discovery catalogue.
- Stats provides counts, estimated viewing time, 12-week activity, weekday activity, status distribution, highly rated titles and tags, with chart/table presentation.

### Releases and alerts

- Parses Witanime's seven weekday groups, supporting hidden list and grid variants. Site weekday takes priority; manual fallback is available for an unlisted title. Stores source, capture time, refresh errors and schedule changes.
- Refreshes schedule approximately every six hours; failed refresh retries sooner. A bundled October 2026 mapping is fallback data, not a current live schedule.
- One due anime per minute; normal per-title interval is hourly when day is unknown, 10–15 minutes near release day, and up to six hours otherwise. Running download work takes precedence over polling.
- Preserves previously observed episodes when a response is partial; does not erase existing watched progress just because a later page lists fewer episodes.
- Immediate, delayed digest or muted mode per title; browser-local quiet hours; persistent inbox/read state and unwatched badge.
- Weekly summary eligibility on Sunday from 10:00. Digest notices become eligible 24 hours after discovery, rather than at one fixed daily clock time.
- Calendar export produces estimated all-day weekly events for 13 occurrences. It does not promise exact airing times.
- Optional per-title auto-download of newly discovered episodes, capped at 1–5 per check; no initial backlog download. Limit-skipped releases require manual action.

### Downloads

- All episodes, one episode, range, selected episodes or unwatched episodes; duplicate warnings; saved presets and per-anime preferences.
- Quality choices 4K/FHD/HD/SD; version and language selection. Fallback choices: best available, same/lower, smallest quality tier or strict.
- Browser downloads or IDM/external handoff; organized filenames such as `Anime Orbit/Title/Title - E01 [FHD].mp4`.
- One or two concurrent episode preparation workers; persistent job/waiting list; pause/resume/skip/stop; protected busy queues; edit pending selection while fully paused.
- Individual/archive retries, retry unfinished, one automatic retry after 30 minutes, copyable report, host/quality/outcome/reason history; recent-job history retains 20 jobs and waiting list is capped at 20.
- Download windows defer new starts until allowed hours. File play/show-in-folder and optional, user-confirmed cleanup of watched files.
- Host order can be configured; recent CAPTCHA requirements and host success history affect automatic fallback. Captcha detection asks the user to handle checks.
- Configured automatic adapters: Mediafire, Workupload, Gofile, Mp4upload, Hexload, WTSRV redirect, Kuhaku redirect, Mega, Mega4Upload and Google Drive. Send is explicitly manual and excluded from automatic selection.
- Host scripts normally require a claimed queued tab. An explicit setting permits automatic clicking on host pages the user opens independently.
- Browser download events, IDs and URL/referrer/tab correlation distinguish actual completion, interruption and cancellation. Startup/recovery logic reconciles persisted downloads after worker restart. External-manager handoff remains unverified completion.
- Modern `/sources`, download-source and download-gate support plus legacy extraction. Download-source requests have shared pacing and bounded 429 backoff.

### Browser integration and data

- Draggable/minimizable on-site dock, follow/download controls, next/continue, live queue state and watched/downloaded badges.
- Auto-watched uses visible-page elapsed time: 60% of configured episode duration, minimum two minutes. It cannot read playback progress inside an unrelated host iframe. An idle visible tab can therefore count as watched.
- Shortcuts: Alt+Shift+D download, Alt+Shift+W watched, Alt+Shift+N next. Right-click follow/download; toolbar badge; first-run setup.
- Configurable site origin, optional permission request, URL migration and dynamic content-script registration; compatibility check for main page families and download extraction.
- Dark/light theme, density, spoiler-safe synopsis/notes and search focus shortcut. Interface text remains mostly English; the dock explicitly uses LTR.
- Validated JSON backup, merge/replace, pre-import recovery snapshot and last-unfollow recovery. Restored library records do not retain enabled automatic downloads.
- Manual browser-account sync backup using chunks, generation matching and SHA-256 integrity. Encoded backup limit is 90 KB; merge keeps existing local titles rather than resolving individual fields.
- MAL XML and public AniList username import with title matching, review/alternatives and selected statuses, up to 150 entries. It imports into Orbit; it does not implement ongoing two-way MAL/AniList sync.
- Diagnostics export contains counts/error summary rather than full notes/history.

## Android inventory

### Platform and architecture

- Native Kotlin/Jetpack Compose app, version 1.0.0/code 1, package `com.animeorbit.app`. Android minimum API 29; compile/target API 37 configuration. This checkout contains no iOS app.
- Home, Browse, Schedule, Library and Downloads bottom tabs with swipe navigation; Anime, Search, Settings, online Player and OfflinePlayer overlays.
- OkHttp/Jsoup read public HTML and sitemaps. A serialized hidden WebView handles session-dependent source requests, CSRF and source gates, with one reload/retry for HTTP 404/419.
- Media3/ExoPlayer provides native playback, effects, HLS caching and media export. DownloadManager handles resolved host files; WorkManager handles release checks and stream downloads. Coil handles images; Glance provides a home-screen widget.
- Local JSON library file and state flows; atomic-style temp-file writes on a background writer. Public catalogue cached to a text file. No cloud service or common extension/phone database is present.
- Internet/network/notification and foreground-data-sync permissions; battery-exemption request; picture-in-picture support. Launcher and widget intents exist; website URL deep-link handling is absent from the manifest.
- Release build is shrunk/optimized but signed with the debug key for personal sideloading. It is not configured as a production signing/distribution setup.

### Discovery and details

- Native home hero, website home rows, current/previous seasonal rows, Continue watching, New for you and pull-to-refresh.
- Browse anime/movies, debounced text query, infinite pagination, multi-genre sheet, status/type/year/season/source/country/version filters and sort choices. State survives switching tabs within the process.
- Global anime/movie search and offline catalogue suggestions from anime/movie sitemaps. Suggestions operate on Latin alphanumeric slug words, not a rich alias/Arabic title index.
- Seven-day schedule, today first, swipeable day tabs and followed indicators. Schedule is cached in memory without an exposed refresh control.
- Anime/movie details: title/alternate title, poster/banner, synopsis, genres/info, episode count/list, trailer link, follow/status editing, rating/note/alert toggle, related titles and recommendations.
- Episode grid supports 100-episode ranges, newest/oldest, watched/progress/download badges and long-press play/watch-through/download actions. Genre chips currently have empty click handlers.
- Library filters by six statuses/All, sorts by unwatched count then title, and shows progress or stopping position. No equivalent of extension tags, favorites, archive, bulk edits, statistics page or episode notes/ratings/watch-event history was found.

### Playback

- Native stream resolution allowlist contains only `hgcloud`. Other streaming providers can use their embedded WebView player; provider names in server-order settings do not establish native support.
- Preferred dub/sub, preferred quality and server order; manual server switching and fallback after native errors. Settings UI offers FHD/HD/SD; code recognizes 4K too.
- Native playback saves position/duration and resumes below 95%; marks watched at 85% position and when playback ends. It also marks earlier episodes watched automatically.
- Auto-next with five-second cancelable countdown; next-stream preparation after halfway; landscape preference, PiP, double-tap seeking and brightness/volume gestures.
- Skip button options Off/30/85/90 seconds; learns an intro start per anime. No evidence of actual intro/outro detection metadata.
- Original, sharpen, strong sharpening and 1440p scaling/sharpening modes. These are GPU effects, not reconstruction of missing source detail.
- WebView playback has server/next/manual-watched controls, but no bridge for actual per-second progress, native effects or ended callbacks. Native and WebView modes therefore have different tracking/auto-next capabilities.
- No dedicated Cast integration, external subtitle import or separately implemented offline-next queue was found. Standard player controls may expose capabilities supplied by Media3; those were not device-tested.

### Downloads and alerts

- Per-episode or download-unwatched queue, stream-first or host-file preference, quality fallback, host order and duplicate prevention.
- Stream resolver prefers supported native sources. Streams are stored privately and played offline inside Orbit; gallery export transmuxes to MP4 through Media3 Transformer and MediaStore.
- HLS variants, initialization segments, encryption keys and segments are cached; segment parallelism configurable up to 32 in UI, clamped 1–48 in worker, with segment/job retries and progress notifications.
- Stream downloads use a persistent WorkManager chain. The earlier queue of episodes waiting for source resolution lives only in a StateFlow and does not survive process death.
- Host files go through a visible/expandable WebView with generic download-button automation, then DownloadManager writes into `Movies/Anime Orbit/<title>/`. Send requires user interaction. This is less specialized than the extension's provider adapters.
- Downloads view separates active/completed/failed, offers offline play, deletion confirmation, stream retry and gallery export. File-host resolution failures are removed from the transient queue without being recorded as failed DownloadRecords.
- Release check scheduled every 15 minutes with connected-network constraint. Uses newest-episode sitemap plus per-title HTML backstop every 12 hours; first nonempty baseline does not alert. Completed/Dropped and movies are excluded.
- Per-title alert toggle and global notifications. Global optional auto-download applies to Watching/Rewatching; unmetered-network gate for the setting labelled Wi-Fi only. Pending automatic items are stored in the library and handed off headlessly or when the app opens.
- Widget shows up to three partially watched entries and three followed releases from the last 24 hours, opening the relevant title.

### Backups and settings

- Native JSON export/import, plus partial one-way import of extension backups. Extension import merges new follows and unions watched sets; existing follows remain.
- Native import replaces the whole local LibraryData immediately after parsing. No preview, replacement confirmation or recovery snapshot is implemented.
- Extension import transfers anime title/poster/status/rating/note/known/watched/notification mute mapping. It does not transfer extension tags, favorites, archive, event dates, episode notes/ratings, rewatch snapshots, presets or download ledger.
- No Android-to-extension import format, automatic cross-device sync, browser-sync integration or continuous MAL/AniList sync is implemented.
- Settings cover playback, server/host order, appearance, download method/connections/automation, notification controls, battery exemption, backup and About. Site origin is hardcoded; no site-address compatibility/migration interface.

## Witanime public website inventory

Counts are the website's displayed totals during this inspection, not independently deduplicated catalogue counts.

| Page family | Observed features |
| --- | --- |
| [Home](https://witanime.site/) | Arabic navigation, search/login, six-slide featured carousel including anime and films; popular episodes, newest episodes with older/newer controls, latest films, all-time popular anime, all-time popular films, seasonal highlights; cards show ratings/type/episode/year where available. |
| [Anime catalogue](https://witanime.site/browse) | 2,063 displayed results; 18 cards on page one, 115 pages; expandable filters, sorting and top-rated sidebar. Genre, status, type, year, season, **studio**, version, country and source. Studio choices include MADHOUSE, MAPPA, Kyoto Animation and many more. |
| [Movies](https://witanime.site/movies) | 375 displayed films, 18/page, 21 pages; genre/year/version/country filters, sorting, poster/year/rating cards and top-rated film sidebar. |
| [Seasonal](https://witanime.site/seasonal) | Fall 2026 anime and a separate most-viewed Summer 2026 section during this visit. A historic season/year selection interface was not established. |
| [Schedule](https://witanime.site/schedule) | All seven weekday groups, today indicator, grid/list view controls; title/poster/type/year/rating and latest episode labels. No exact airtime was established. |
| Search | Header suggestions start at two characters; poster/title/alternate-title matches and a full-results action. [Full search](https://witanime.site/search?q=frieren) shows result count, cards and recommendations. |
| [Anime details example](https://witanime.site/anime/sousou-no-frieren) | Title/alternate title, poster, score, type/status, synopsis, genres, studio, country, source, episode count, year/season, duration/age rating; watch/trailer/list/favorite actions; episode order, range, grid/list, pagination, related seasons and recommendations. |
| [Movie details example](https://witanime.site/movie/koe-no-katachi) | Film metadata/synopsis/score, watch/trailer/list/favorite; a suggested-films section and a separate recommendations section. |
| [Episode example](https://witanime.site/watch/sousou-no-frieren/1) | Parent title, previous/next, click-to-play, quality/provider selection, lights-off, upload date, problem-report modal, episode list, expandable download-quality sections, anime information and recommendations. |
| [Movie viewing example](https://witanime.site/watch/movie/koe-no-katachi) | `/watch/movie/<slug>` page, click-to-play, quality/provider controls, lights-off/report, downloads, film metadata and recommendations. The example offered FHD and mega/yourupload/hgcloud/dropbox streaming choices. Video playback was not started. |
| Accounts | [Login](https://witanime.site/login): email/password, remember me, password visibility and recovery. [Register](https://witanime.site/register): name/email/password/confirmation and terms/privacy checkbox. [Recovery](https://witanime.site/forgot-password): email reset request. List/favorite actions lead to login when signed out. |
| Support | [Contact](https://witanime.site/contact): name/email/message. [Anime request](https://witanime.site/request): title/optional notes. Episode reporting offers streaming failure, download failure, audio, subtitles, wrong episode and other, plus optional details. |
| Information | [Terms](https://witanime.site/terms), [privacy](https://witanime.site/privacy), [DMCA](https://witanime.site/dmca), footer links and third-party-hosting notice. Privacy describes account watchlist/favorites/preferences and profile editing; authenticated screens remain unverified. |
| Third parties | Embedded advertising and third-party video/file providers; ad overlays sometimes consume the first click. Website metadata/source availability does not establish that every provider currently works. |

On the sample episode, streaming offered yonaplay, videa and hgcloud, with FHD/HD choices. Download sections offered FHD/HD/SD; FHD listed Workupload, Linkbox and Mediafire, while SD listed Workupload, Mediafire, Linkbox and Mp4upload. Source availability varies by episode; this is not a complete provider inventory.

The Frieren grid visibly shows episodes 1–24 on its first range, but the DOM contains links for all 28 episodes in hidden variants. Visible pagination alone is not evidence that either parser loses episodes. The page's JSON-LD synopsis is truncated with an ellipsis although the displayed synopsis is longer; Android currently chooses that JSON-LD description.

## Feature comparison

“Through site” means the extension relies on the website instead of providing its own native screen. Android entries describe source implementation, not device-certified behavior.

| Capability | Website | Extension | Android |
| --- | --- | --- | --- |
| Home discovery and public seasonal rows | Yes | Through site | Native parsed rows; movie hero omitted |
| Anime/movie catalogue and filters | Yes | Search only in Orbit UI | Native, missing studio |
| Account watchlist/favorites | Yes, requires account | Separate local library | Separate local library |
| Movies | Details/watch/download | Download support; library follow rejects movie URLs | Native follow/play/download |
| Upcoming title planning | Catalogue | Follow requires existing episodes | Can follow empty-episode detail |
| Related franchise titles/trailers | Yes | Through site | Parsed/native links; incomplete movie suggestions |
| Six tracking statuses | Account details unverified | Yes | Yes |
| Explicit watched episode sets | Account details unverified | Yes, first-gap continuation | Yes, continuation favors episodes after furthest watched |
| Playback resume position | Host/account behavior unverified | No actual host-position tracking | Native player yes; WebView no |
| Tags/favorites/archive/episode notes/ratings/history | Account details unverified | Yes | Mostly absent; anime rating/note present |
| Statistics | Unverified | Yes | No dedicated screen |
| Notifications | Unverified | Quiet hours, inbox, modes, weekly summary | Basic release alerts |
| Download queue/recovery | Per-source buttons | Persistent and richer controls | Persistent stream work, transient resolver queue |
| Offline playback | Provider-dependent | Open downloaded files | Native private cache and host files |
| Site address change | N/A | Configurable/migrates | Hardcoded |
| Backups | Unverified | Validated, recoverable | Replace native backup; partial extension import |
| Device synchronization | Account-specific | Manual browser sync only | No shared sync |
| Arabic/RTL | Arabic UI | Predominantly English/LTR dock | Mixed English/Arabic, RTL manifest flag |
| Native PiP/gestures/effects/widget | Provider/browser-dependent | No custom player | Implemented |

## Confirmed gaps and implementation concerns

These are source findings unless explicitly described as live observations. They are not claims that each issue has been reproduced on the phone.

| Priority | Finding and user impact | Evidence |
| --- | --- | --- |
| High | Android automatically marks the current and earlier episodes watched at 85% playback position. Seeking can satisfy this; watching out of order changes unrelated progress. There is no corresponding preference/confirmation. | `data/Library.kt`: `saveProgress`, `withWatchedThrough`; `ui/PlayerScreen.kt` |
| High | Android Continue/Next behavior differs from the extension. With watched `{1,4}` and known `{1,2,3,4,5}`, Android prioritizes 5 while extension prioritizes 2. Home/library can overlook earlier gaps. | `ui/AnimeScreen.kt`, `ui/HomeScreen.kt`, `ui/BrowseScreens.kt`; extension `tracker-progress.js` |
| High | Android considers any DownloadRecord “downloaded” when drawing episode badges, excluding unwatched-download candidates and blocking duplicate queue entries. Failed/incomplete/missing-file records can falsely count as completed. | `ui/AnimeScreen.kt:109`; `download/DownloadQueue.kt:37` |
| High | Android source-resolution queue is memory-only; process death can discard waiting episodes. Resolver failures vanish after `finish(job)` instead of becoming persistent retryable failures. | `download/DownloadQueue.kt`, `download/DownloadSheet.kt:88–93` |
| High | Previously pending auto-downloads can still be handed to the queue on app opening after automation is disabled, because `handToQueue` does not check `autoDownload`. | `download/AutoDownloads.kt:49–55`; `MainActivity.kt` |
| High | Wi-Fi-only automation checks unmetered connectivity at handoff, but the actual stream work only requires CONNECTED. A later network change can permit cellular transfer. Existing setting does not impose an unmetered constraint on that work. | `download/AutoDownloads.kt:26–31`; `download/StreamDownloads.kt:96–100` |
| High | Native backup import replaces data without preview/recovery and restores old DownloadManager IDs, private-cache references and automation settings. Metadata import is not transfer of actual downloaded video/cache. Corrupt library reads silently fall back to an empty library. | `data/Backup.kt`, `ui/SettingsScreen.kt:69–77`, `data/Library.kt:221–237` |
| Medium | Native media resolution depends on one provider. Embedded fallback lacks native progress/ended tracking and error visibility; a fallback WebView being mounted does not prove that its media plays. | `site/SessionEngine.kt:173`; `ui/PlayerScreen.kt` |
| Medium | Stream capture recognizes MP4, but saved-stream media items/downloader assume HLS. A captured direct MP4 needs a separate persistence path. | `site/SessionEngine.kt:24,174`; `download/StreamDownloads.kt:86–89,145+` |
| Medium | Live site exposes Linkbox download sources; extension has no adapter and Android's navigation allowlist does not include it, although Android source selection may choose unknown labels. | Live episode; `src/shared/host-config.js`; Android `DownloadSheet.kt:56,230` |
| Medium | Extension movie downloads exist, but followed library/backup validation only accepts anime URLs. Planning an upcoming anime fails when no baseline episodes exist. | `tracker-background.js:117,168`; `orbit-library.js:134` |
| Medium | Android omits movie hero slides, studio browsing, the separate movie “suggested” section, and a public-score field in AnimeDetails. JSON-LD synopsis can be truncated. | Live pages; `site/WitAnimePages.kt:31,103,236,244`; `BrowseFilters.kt` |
| Medium | Android download source selection does not apply preferDub or a language selection. Quality fallback can go upward (e.g. HD then FHD), despite text describing “lower if unavailable.” Headless auto-download always resolves streams, regardless of the selected host-file method. | `download/DownloadSheet.kt:185–202,230`; `AutoDownloads.kt:57–69` |
| Medium | Android origin, filter values and maximum year 2026 are hardcoded. Address moves or new filter options require an app update. Catalogue's in-memory nonempty shortcut prevents weekly refresh until a new process; suggestions lose Arabic/alias semantics. | `site/Site.kt`, `BrowseFilters.kt`, `Catalogue.kt` |
| Medium | Extension visible-tab timer can mark an unplayed video watched. Release checks pause while download work is active, so long download sessions can delay alerts. | `witanime-page.js:57,604+`; `tracker-background.js:297+` |
| Medium | Extension-to-Android import is partial and one-way. There is no shared schema/conflict policy or shared backend. Android movie/episode identity also uses slug-only followed keys and `slug/0` movie keys, which needs collision handling if the site reuses slugs. | `data/Backup.kt`, `data/Library.kt`, extension backup validator |
| Lower | Android Completed status marks known numbered episodes watched, but movies have no numbered knownEpisodes, so setting a movie Completed does not itself add watched key 0. Rewatching status does not reset progress or preserve a cycle snapshot as the extension does. | `data/Library.kt:203–215`; `ui/AnimeScreen.kt` |
| Lower | Android home's “See all” applies Most Viewed to any movie row, including latest movies. Genre chips do nothing. Mixed-language strings, raw host errors and stale memory caches need UX review. | `ui/HomeScreen.kt`, `AnimeScreen.kt`, `BrowseScreens.kt` |

## Maintenance and verification gaps

- README omits the Android app entirely; roadmap is labelled 4.4 and verification document 4.4.1 while extension manifest is 5.0.0. Old claims are historical evidence, not new test results.
- Android source tree contains only `src/main`; JUnit is declared but no unit/instrumentation test source directories are present. Existing Node suite tests extension behavior with browser stubs, not Kotlin code or real host services.
- No CI workflow was found in the tracked project inventory. `tools/preview-ui.cjs` contains machine-specific Brave/Playwright paths and an old fixture version. Historical screenshot/UI claims were not rerun as part of this audit.
- Parsing is coupled to website markup, Arabic heading fragments, classes and token/session rules. Good candidates for fixture coverage are home, anime/movie/search/browse/schedule, empty/challenge responses and partial source lists.
- Android build uses local SDK/Gradle setup; reproducible setup instructions, release signing, migrations and backup compatibility need documentation. A successful debug build does not establish device/runtime correctness.
- High-value device checks: process death with pending/resolving/active downloads; failed host retry; disable-auto with pending work; Wi-Fi-to-cellular transition; backup restore onto a different phone; native-provider failure and WebView fallback; 85% seeking/out-of-order watching; missing downloaded files; offline HLS audio/video completeness; gallery export/storage exhaustion; notification permission/doze; rotation/PiP and long episode lists.

## Suggested improvement order

1. Define common episode identity, explicit watched semantics, first-missing continuation and truthful download-completion state across both clients.
2. Make Android queues/failures persistent; honor disable-auto and unmetered constraints throughout execution; improve backup validation, preview, recovery and corrupt-file reporting.
3. Add meaningful Android tests around these behaviors before adding new automation. Keep extension's existing lifecycle regressions.
4. Add provider capability reporting/fallback tests, distinguish MP4/HLS persistence, and handle or visibly exclude unsupported sources such as Linkbox.
5. Close website coverage gaps: studio filters, movie discovery/recommendations, metadata/full synopsis, upcoming/movie following, fresh filter data and configurable Android site origin.
6. Choose shared backup/sync semantics, then bring selected extension library features to Android: history, tags/favorites, archive, episode notes/ratings, statistics and notification inbox/quiet hours.
7. Finish Arabic/English localization, RTL/accessibility/device QA and current installation/build/support documentation.

The priority order above is an engineering assessment, not an authorization to implement changes. Account-only site features and real-provider reliability remain separate verification work.
