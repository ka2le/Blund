# Bedtime implementation plan

## Agreed requirements

- Personal APK for a Galaxy S26, developed in Kotlin and tested directly from Android Studio.
- Local phone MP3 folders; no server, account, or streaming requirement.
- One user-selected folder per book/show, each producing a flat, continuous playlist through generic scanning and ordering rules.
- Folder origin appears as optional tags/labels. There is no custom browsing hierarchy per series.
- Manually adjust order by dragging or up/down controls, save or cancel the draft, and reset to suggested order. Preserve custom order across rescans; append newly discovered files.
- Open each show's list at its saved/current episode.
- Remember playback position separately for each show; automatic next file.
- Restart current file and start the whole show over are separate operations.
- Sleep by minutes, files, first of those limits, or last of those limits, with a short fade.
- Sleep settings saved per show, a global default, and restore-to-default.
- Season/CD crossing controlled through sleep settings.
- Phone speaker with finer quiet volume changes using the physical buttons while locked.
- Dark, minimal UI focused on playback and sleep.

## Implementation choices to verify with the user

- Minutes measure listening time; pauses/buffering suspend the countdown.
- Only naturally completed files count; manual skips do not.
- The season/CD option is an additional stop limit that overrides a longer combined timer.
- Recognized seasons define boundaries, with the first folder level as a fallback. Three-file grouping folders within the same season are not season boundaries. Boundaries follow the final, manually adjustable playback order.
- Default timer: 30 minutes. Fade: eight seconds.
- Folder/file natural ordering supplies the suggested list. Generic chapter and season/episode patterns add display labels. Compact numbers require matching folder evidence; ambiguous names remain unchanged.

## Work stages

1. **Requirements and build setup — completed.** Questionnaire answered, screenshots received, local JDK/SDK/Gradle installed. The user clarified that the result must be a generic, flat, manually reorderable playlist. Swedish audiobook filenames remain truncated in the supplied screenshot.
2. **Library — implemented and compiled; device verification pending.** One folder per book/show, persistent grants, recursive scanning, natural ordering, generic filename recognition, optional tags, drag/arrow order editing, reset, sharing names, refresh/removal.
3. **Player — implemented and compiled; device verification pending.** Media3 service/session, local queue, per-show progress, seek/restart/next/start-over, background audio and lock-screen metadata.
4. **Sleep — implemented; domain tests passed.** Per-show/default persistence, first/last rules, boundary guard, listening-time clock, fade prediction.
5. **Quiet volume — adjustable percentage implemented and playback path verified on emulator.** Settings has a 1–20% output slider, default 5%, multiplying decoded audio at every hardware volume level. No reported device curve is required. Actual playback samples verify off/1%/5%/20%, live toggling, seek, track change, and restart. Phone listening remains pending.
6. **APK built; device validation pending.** `dist\BedtimePlayer.apk` generated and signature verified. Android compilation, unit tests and lint pass. Connect the S26, install, inspect UI, and run the matrix below.

## Device acceptance checks

- Add the real audiobook and show folders. Confirm file count, flat display, natural ordering, chapter/episode recognition, and original folder tags.
- Hide/show folder tags while listening: queue order must not change. Reopen the show: saved file must be visible and scrolled into view.
- Drag an item above and below the visible viewport, test arrow moves, Cancel, Save, and Reset to suggested order.
- Reorder while playing: retain the exact current file, position, and timer. Restart the app and verify persistence. Refresh/reselect the root and confirm custom order survives; new items should appear at the end.
- Switch between two shows and restart the app: each must restore its own file/position.
- Add/remove files in My Files and refresh: preserve progress for surviving files and handle missing files clearly.
- Restart current file versus Start over: verify scope and retained sleep settings.
- One-file timer starting midway through a file: fade at its end, no audible next episode, next episode ready at zero.
- First-of and last-of timers: test both orders of event completion; time limit can end midway through a later file.
- Season/CD limit: stop at a season boundary, not at an intermediate three-file group boundary. Also verify boundaries after manual reordering across seasons.
- Pause for a minute with a running timer: it must retain the remaining listening time.
- Per-show overrides and restore-to-default: change defaults and confirm inherited/custom behavior.
- Lock the screen, leave playback running for at least 30 minutes, and exercise the timer with battery saver on/off.
- Compare Quiet off with 1%, 5%, and 20% output on the phone at several hardware levels. Confirm the whole range is quieter, the chosen percentage persists, mute works, physical buttons still work while locked, and other apps keep normal volume.
- Test lock-screen play/pause/next, interruption by another audio app or call, and unplug/disconnect behavior.
- Force-stop and reopen; revoke folder access; move a file: show a useful error and recover after reselecting the folder.
- Inspect large fonts, gesture navigation, portrait/landscape, long titles, and an empty library on the S26.

## Current evidence

- Android Gradle `testDebugUnitTest`, `lintDebug`, and `assembleDebug` completed successfully. All 31 tests passed with no failures, errors, or skips. Lint has no errors; non-blocking dependency-update and Kotlin-style suggestions remain.
- Development APK generated at `dist\BedtimePlayer.apk`; APK Signature Scheme v2 verification passed. Persistent signing key stored at `.signing\debug.keystore`.
- Official Gradle wrapper checksum verified.
- Android Studio is installed. Local JDK 21 and Android SDK are now installed under `.tools`, with `local.properties` and `.gradle/config.properties` configured. `build.ps1` rebuilds and checks; `install.ps1` installs on an authorized device.
- No authorized Android device was connected when checked. Phone testing remains outstanding.
