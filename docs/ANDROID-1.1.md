# Android 1.1 player and reliability update

The app keeps the requested watched-through behavior: completing episode 11 also marks earlier known episodes watched. The completion threshold is selectable in Settings. Explicit per-episode watched/unwatched actions remain available.

## Player controls

- Native source errors and buffering lasting 25 seconds trigger bounded fallback. The position is saved before switching. Exhausted sources get one automatic manifest refresh; Retry starts a new cycle.
- Sources shows provider, quality, version/language and native/embedded capability. Auto/4K/FHD/HD/SD preferences and a quality ceiling are available. Native playback displays the selected resolution, bitrate when exposed and buffered seconds.
- Episodes opens a lazy, scrollable sheet at the current episode with watched, local-download and progress indicators.
- Next can follow episode sequence or unwatched episodes; auto-next countdown supports 0/3/5/10 seconds with Cancel and Play now.
- Screen lock blocks gestures and native controls; Unlock or Back releases it.
- Playback settings include speed, hold-for-2x, double-tap seek duration, picture fit, picture enhancement, available audio/subtitle tracks, external SRT/VTT/ASS, subtitle size/background and timing offset.
- Intro skipping is manual (default 90 seconds, adjustable/off). In the last 90 seconds of episodes longer than three minutes, an optional ending-skip control appears. No content detection, automatic intro/outro skipping or assumption that an episode contains an opening/ending is used.
- Completed, accessible local downloads are preferred before requesting streaming sources. Explicit offline playback has no network upstream, and auto-next stays within saved episodes.
- Embedded players retain provider controls, episode/source selection, manual watched-through and a Try another source action. Cross-origin embedded playback does not expose native position tracking, track selection, touch lock or the native buffering watchdog; choose a native-capable source for those controls. Burned-in subtitles cannot be restyled or delayed.
- Casting/external-player integration is excluded as requested.

## App reliability and library

- Source-resolution queue and failures are persisted with the library; failures offer Retry/Cancel after reopening the app. Android's existing stream work and file downloads continue independently after handoff.
- Download badges and local playback selection check completion/accessibility instead of counting any download record as downloaded. Startup reconciliation identifies missing downloads.
- Disabling automatic downloads removes pending automatic entries and cancels tagged automatic work. Automatic stream jobs carry an unmetered constraint through execution; resolved automatic host files restrict DownloadManager to Wi-Fi. The UI names the preference “unmetered” to match the background-network gate.
- Stream saving handles MP4 separately from HLS and stores associated separate audio/subtitle playlists for new HLS downloads. Failures are retained without canceling subsequent episodes; independent durable work is serialized during actual transfer.
- Native backup import previews the result, saves a recovery copy, disables restored automation and keeps this device's download records instead of restoring another phone's IDs/cache references. Oversized/unrecognized/invalid backups are rejected. Damaged local JSON is preserved separately and last-good data is attempted.
- Library search includes titles/tags; favorites, tags, sort choices and a recent viewing history are available. History uses retained playback records (up to 300), not invented historical watch events.
- English/Arabic preference sets Compose layout direction and translates player controls, main navigation and common library/settings labels. Provider pages, content titles, user notes and some existing explanatory/status text retain their original language.

## Performance design

- One ExoPlayer instance per media item. Changing speed, caption options, fit or picture enhancement does not rebuild the player.
- Native PlayerView owns video/seekbar updates. Compose gets coarse controller/status changes; library progress saves are every 10 seconds during playback, plus stop/disposal/completion/error. Near-identical saves are ignored.
- A bounded 15–45 second buffer and 48 MiB target replace the previous two-minute-ahead buffer. These are buffering targets, not a measured total process-memory ceiling.
- Shared OkHttp connections are retained. HLS downloads use a bounded worker pool rather than launching a coroutine for every segment. Workers beyond two yield their remaining work when native playback becomes active, protecting playback bandwidth.
- MP4 download progress writes are throttled. Canceled hidden-frame resolution performs non-cancelable cleanup, preventing an abandoned resolver frame from continuing playback.
- Release builds retain R8 code optimization and resource shrinking. Actual frame pacing, battery use, network handover and provider playback still require a real-device run; no numerical performance improvement is claimed without that measurement.

## Verification

Run from the repository root:

```powershell
.\android\gradlew.bat -p android :app:testDebugUnitTest :app:assembleRelease --offline --console=plain
```

Regression coverage includes watched-through semantics, completion thresholds, next modes, quality ceiling/order, persisted queue records, disabling automatic pending work, duplicate/retry rules, safe native backup restore, invalid backups and extension-import progress merging.

Device acceptance checks: source failure while midway through an episode; subtitles with positive/negative delay; seeking/hold/lock; PiP/rotation/background; auto-next in both modes; optional ending skip on episodes with and without an outro; app termination with queued/failed downloads; unmetered-to-metered handover; offline HLS with separate audio; missing local files; backup preview/cancel/recovery; Arabic layout at small and large text sizes.

Install the generated release APK from `android/app/build/outputs/apk/release/app-release.apk` to evaluate the optimized build. It uses the project's existing personal debug-key release signing configuration, version 1.1.0/code 2.
