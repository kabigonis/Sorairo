# Sorairo — Development Log

James is online and working on this project on weekends (Sat and Sun).

**Repository:** `kabigonis/Sorairo`  
**Installed application ID:** `com.kabigonis.sorairo` (renamed on 30 November 2026; previously `com.example.ipadlauncher`)  
**Code namespace:** `com.kabigonis.sorairo`  
**Platform:** Android, tablet-first; tested by the developer on a Lenovo TB351FU / Android 16  
**Project direction:** Omarchy/Hyprland-inspired Android launcher with workspaces, tiling-style windows, terminal-like launch, status bar, system panels, wallpapers, and media controls.

> Scope and accuracy: this log combines the repository's GitHub PR/commit history, the prior development notes in `docs/devlog/`, and the project work explicitly discussed in ChatGPT. CI success is recorded separately from physical tablet testing. Where the available record does not establish a device-test result, it is marked as not recorded rather than assumed.

## 12 December 2026 — Live wallpapers (task from Manas)

Status: **in review, untested** (not compiled when written; CI and tablet checks pending).

- Video wallpaper: `setDisplay` replaced by `setSurface` (`setDisplay` asks to keep the screen on, which wallpaper surfaces reject; the old code swallowed that error). Muted, centre-crop, pauses when hidden / screen off / battery saver.
- GIF wallpaper: `AnimatedImageDrawable` on API 28+, `Movie` fallback on 26-27, centre-crop.
- Import checks moved to `LiveMedia.kt` / `LiveImport.kt`; a refused file shows a reason.
- New `live` tab; animated items left the `library` tab.
- Size limits (video 300 MB, GIF 100 MB) are provisional. Big-file timing on the tablet: **not started**.
- Separate patch 0002: mute the in-app video preview so it doesn't take audio focus.
- Open: MainActivity.kt still shows a second, generic "couldn't add wallpaper" message (needs Manas's OK to edit).

## 30 November 2026 — Side workspaces, monitor, app ID, and ADB guide

### PR #97 — Side-bar workspaces and wallpaper parallax
- Squash-merged into `main` as `4e3bbf58648fec47273bac470089b71b783fbb18`.
- The `side-workspaces` branch is no longer present in the current branch search.
- Commits:
  - `d0ea1ea`: side-bar workspaces slide vertically; drawer opens with a sideways swipe; adds `ScrollGuard.kt`.
  - `7ab4a8e`: wallpaper parallax drifts away from the bar on the left dock.
  - `e0341f2`: incorrect direction change (drifts left on every dock), sent by mistake.
  - `670b2fc`: reverts `e0341f2`.
  - `ac1fccf`: parallax strength setting — low ±18dp, medium ±45dp (default), high ±80dp; uniform scale without stretching.
  - `0a6ad36`: on side bars, next workspace moves wallpaper toward the bar (left dock → left, right dock → right); top/bottom behavior remains next → left.
- PR Build APK run #437 passed for the final PR head. Main Build APK run #438 was mentioned, but its final result is not verified in the available record.
- Tablet test recorded by the user: with `ac1fccf`, workspace sequence 1→5→1 on both side docks showed even, symmetric drift. The later requested toward-the-bar direction in `0a6ad36` was not tablet-tested.

### PR #98 — Headphone tap area
- Merged from `headphone-tap-area`; the side-bar headphone note gets a full-width 52×44dp tap area.
- Only `BarLayout.kt` changed.
- Main-branch build result and physical tablet validation are not recorded.

### PR #99 — Fetch monitor uptime
- Merged from `fetch-uptime`.
- Removes CPU temperature from Fetch because the tablet's thermal zones were unreadable and showed `cpu n/a`; temperature is battery-only.
- Uptime now refreshes live every minute and uses a format such as `1d 0h 40m`; fixes the freeze when the panel was drawn.
- Only `MonitorPanel.kt` changed.
- User tablet screenshot showed `Up 1d 1h 7m`. Exact comparison with Android Settings → About tablet → Status was not recorded.

### PR #100 — Rename application ID
- Squash-merged as `845055ee36ea2bfa0adc564d9a7bf00abfd7ad4c`.
- Changes the installed application ID from `com.example.ipadlauncher` to `com.kabigonis.sorairo`; the old `ipadlauncher` ID was a leftover from before the Sorairo rebrand.
- Important correction: before this PR, `com.kabigonis.sorairo` was the code namespace, not the installed application ID.
- Only `app/build.gradle.kts` changed.
- Android treats the renamed ID as a different app: reinstall, choose it as the Home app, redo the optional ADB grant, and uninstall the old app if desired.
- PR Build APK run #443 passed. A separate main-branch Build APK result after this merge is not verified here.

### PR #101 — ADB setup guide
- Squash-merged as `a31dbc4a2a7a477e20b5d6d35c8a26e48a13f5bb`.
- Adds `AdbSetupGuide.kt`: compact `~/adb-setup` popup with Termux and Wireless debugging steps, individual command-copy controls, dim port/pairing-code placeholders (the user types those values after pasting), inline “copied” feedback instead of a toast, and a green status line when the optional grant is detected.
- Battery and network panel hints open the guide; it also opens from Settings → Permissions and the `battery adb` terminal command.
- PR Build APK run #446 passed. A separate main-branch Build APK result after this merge is not verified here.
- User tested the popup on the old app while the grant was already present. Full first-time setup from scratch on the renamed app has not been tested.

**Build verification boundary:** PR runs #443 and #446 passed. The final main-branch Build APK run after the PR #101 merge has not been verified in the available Actions records; do not label it green until checked.

## Next update (planned): Fish tank — not started

A virtual fish tank in its own Sorairo window, participating in the existing tiling/window system like the other windows.

- Fish care: feeding, clean water, and per-fish hunger, health, and mood.
- Persist fish, stats, tank cleanliness, and decorations; restore them after closing/restarting Sorairo.
- Time continues to pass while the tank is closed. On reopen, calculate elapsed time from the last saved timestamp; do not keep a background service running.
- Use the current Omarchy theme colors.
- Animate the tank only while its window is visible.

**Decisions to ask the user before implementation:**
1. Are fish added through a shop/currency system, or are they freely available?
2. Can fish die, or can they only become sick?
3. Should the tank send notifications, or stay quiet?
4. Which actions belong in the first version (for example feeding, cleaning, and decorating)?

## Start here: for the next chat / AI session

1. Ask the user to upload a **fresh ZIP of the current `main` branch** before making code changes. They can use GitHub → Code → Download ZIP, or run `git archive -o sorairo-main.zip HEAD` from the repository on `main` in Termux.
2. Read the complete `docs/DEV_LOG.md` from that ZIP first, especially the newest dated entry, **Next update (planned)**, the PR ledger, and **Known project constraints and outstanding validation**. Treat the fresh ZIP and its log as the source of truth; do not rely on an older ZIP or memory.
3. Check current open branches and PRs before preparing a patch. Base every patch on the current `main`, not on an old branch snapshot.
4. Provide patches for the user to apply in Termux with `git apply`. Do not claim that the Android project was compiled or run locally by the assistant. GitHub Actions **Build APK** is the first automated build gate.
5. After CI passes, the user installs and tests the debug APK on the Lenovo TB351FU / Android 16 tablet. Keep CI results separate from physical-device results.
6. The next planned feature is the **fish tank** below. Ask the user the listed design questions before writing implementation code; do not silently decide those gameplay rules.

## 29 November 2026 — PR #89 log and documentation

### Dockable bar — completed
1. Merge PR #89 into `main` using a merge commit (not squash).
2. Preserve source branch `bar-dock`.
3. Confirm merge commit `e426eaa6fba1b3d232bfdee5256a7c3cc41a2f08`.
4. Confirm the main Build APK run for that exact SHA succeeded: run #387.
5. Create this all-time log and establish the daily-entry convention.

**PR #89:** Dockable bar: long-press empty bar, drag to top/bottom/left/right.  
**Included:** dockable bar; world-clock and calendar popups; larger tray tap zone; fading dock guide; keyboard-aware popup placement; steadier resize and keyboard/jitter fixes.  
**Required commits verified present:** `b450bf63` (keyboard-aware popups/resize/re-docking), `fd636e82` (wider tray tap zone/animated guide/popup fit), `b7589983` (fade guide/ignore keyboard-height noise).  
**CI:** PR check passed; main Build APK run #387 completed successfully.  
**Artifact:** `Sorairo-apk-387` (see Actions run #387).  
**Tablet test:** post-merge physical tablet test not recorded in the available conversation.

## 28 November 2026 — Top bar, dock, and popup refinements

### Dockable bar and popups
1. Implement long-press on empty bar space to enter docking/move mode.
2. Support docking to top, bottom, left, or right.
3. Keep popups within screen bounds for side/bottom bar layouts.
4. Pin/place world clock appropriately on side bars and keep popups above the keyboard.
5. Improve calendar readability: brighter dates, larger numerals, week divider.
6. Increase bar size and smooth popup resizing.
7. Make popups keyboard-aware and animate bar re-docking.
8. Widen tray tap target and animate the dock guide.
9. Change dock guide to fade rather than slide and ignore keyboard-height noise.

**PR #89:** nine commits; PR CI passed before merge. Main merge build was later verified on 29 November.  
**Related PRs:** #84 (bar appearance modes), #85 (superseded edge-to-edge pager attempt, closed without merge), #86 (draggable top-bar modules, guide lines, tray placement, full-width pager), #87 (long song-title fitting), #88 (freeform-window experiment, closed without merge).  
**PR #86** was squash-merged; **PR #87** was merged; **PR #89** was merge-committed.  
**Known validation boundary:** CI verifies tests/build, not touch ergonomics or tablet layout. Physical test results for the final dock behavior are not recorded here.

## 27 November 2026

No repository commits or PR events are present in the retrieved history for this date. No implementation or device test is asserted.

## 26 November 2026

No repository commits or PR events are present in the retrieved history for this date. No implementation or device test is asserted.

## 25 November 2026 — Action tray, screen recording, sudo, world clock

1. Rework the action tray and its controls.
2. Add real Android screen recording using the platform's user-consent flow.
3. Add the Sorairo sudo confirmation layer; this is not root and does not grant Android permissions.
4. Fix tray expansion and long-press handling.
5. Keep the locked sudo indicator visible.
6. Continue world-clock popup work and tray integration.

**PR #80:** Rework action tray, add real screen recording and sudo layer — merged.  
**PR #81:** World clock — open at the time of the retrieved PR inventory.  
**PR #82:** World-clock popup attempt — closed without merge.  
**PR #83:** World clock popup, action tray and sudo fixes — later merged on 28 November.  
**CI:** main Build APK run #45633416017 for the PR #80 merge commit succeeded.  
**Device validation:** screen-capture consent, recording lifecycle, sudo-lock persistence, and OEM behavior should be verified on device; no complete final checklist is recorded here.

## 24 November 2026 — Action tray experiments

1. Explore touch-target and glyph sizing for the action tray.
2. Prototype native screen-recorder integration.
3. Compare/replace the initial recorder approach with the fuller implementation that landed in PR #80.

**PR #78:** enlarge action-tray glyphs and touch targets — remained open in the retrieved inventory.  
**PR #79:** native screen recorder attempt — closed without merge; the later PR #80 contains the merged implementation.  
**Chat notes:** the user reported that the locked “sudoless/passwordless” indicator became nearly invisible when the tray collapsed. The requested behavior was to keep the indicator visible even while locked, rather than hiding it among the other tray icons. PR #80's commit history includes “fix: keep locked sudo indicator visible.”  
**Testing:** final locked-indicator visibility still needs direct tablet confirmation unless separately recorded by the user.

## 23 November 2026 — Battery, calendar, status tray, popup routing

1. Add calendar popup and date calculations; connect it to the clock.
2. Add battery panel and smooth battery readout/animation.
3. Add top-anchored popup placement and status icons.
4. Add display, audio, and network panels; refine DNS controls/dialog.
5. Fix top-bar panel switching and segmented text-size slider stops.
6. Rebuild the Omarchy-style status/action tray for Android.
7. Route outside taps to the active popup and coordinate calendar/panel ownership.
8. Preserve Android permission boundaries and remove/disable UI pieces that were not ready.

**Merged PRs:** #72 (calendar popup), #73 (battery panel/top-anchored calendar/remove Quick Settings), #75 (panel switching/slider), #77 (status tray redesign).  
**Related closed attempt:** #76 (touch-first tray prototype, closed without merge).  
**Merge commits:** #72 `25541cdb`; #73 `1d566f90`; #75 `48b2417a`; #77 `9164e472`.  
**CI:** main Build APK runs #45249023701 and #45249107959 passed for the relevant main commits.  
**Known test note from prior DEV_LOG:** popup single-tap dismissal, Stay Awake behavior, panel switching and layout/interaction details needed Lenovo TB351FU testing. The earlier note specifically said single-tap dismissal had not yet been consistently confirmed.  
**Dynamic Island:** its runtime UI was disabled/removed from the launcher UI for this build while source files remained; the normal clock display was restored.

## 22 November 2026 — Calendar and battery surfaces; code organization

1. Split the oversized `MainActivity.kt` into focused Kotlin files without intended behavior changes.
2. Add and test calendar date/grid calculations.
3. Connect the calendar popup to the normal clock.
4. Add battery panel, readout smoothing, and popup animation.
5. Replace the old Quick Settings surface with focused top-bar panels.
6. Add top-anchored popup positioning, status icons, Wi-Fi/audio/display panels, and DNS dialog refinements.
7. Resolve calendar merge conflicts and remove leftover conflict markers.

**Merged PRs:** #71 (MainActivity refactor), #72 (calendar), #73 (battery panel).  
**Commits:** #71 merge `82490466`; #72 merge `25541cdb`; #73 merge `1d566f90`.  
**CI:** relevant main Build APK run #45249023701 succeeded after the merge sequence.  
**Testing:** calendar calculations had unit/test coverage noted in commit history; tablet visual and interaction testing was still required.

## 21 November 2026 — Dynamic Island media integration and development log

1. Connect the active Android media session to the Dynamic Island.
2. Keep media activity state connected to the previously built Island core and view.
3. Record the Nov 19–22 work in the repository development log.

**PR #70:** Connect Dynamic Island to active media sessions — merged as `c9720417`.  
**PR #69:** development-log documentation — merged as `cf3e0301`.  
**Testing:** the earlier Dynamic Island core/view work had passed CI and a user-reported tablet smoke test (see 19–20 November notes). The user previously clarified that the MEDIA demo should remain collapsed until tapped; that behavior was intentional, not a bug. Real media-session behavior should be tested with actual playback providers.

## 20 November 2026 — Dynamic Island view fixes

1. Build the Dynamic Island visual view and launcher controls.
2. Fit the collapsed pill to localized clock text.
3. Preserve core files and correct settings-row placement.
4. Improve accessibility semantics.
5. Ensure selecting a new demo replaces stale demo activities.
6. Fix pill opacity and clipping; keep the progress bar inside the animated pill.

**PR #68:** Add Dynamic Island view and controls — merged on 22 November as `b9bd53b5`.  
**Commits:** `f7b7a98f`, `73658978`, `3dae8e26`, `3b602576`, `8d7ea90a`, `dd93007f`.  
**CI and tablet testing (recorded in the prior DEV_LOG):** PR Build APK run #249 succeeded; user confirmed opaque expanded island, contained progress bar, and HUD/TIMER/ALARM/POWER demos. MEDIA demo behavior was confirmed intentional. Main Build APK run #250 succeeded after merge, and the user reported the final tablet smoke test passed.  
**Remaining/unimplemented at that point:** full real-world integrations for HUD, timer/alarm, power/connectivity, optional notification peek, and further settings/theme polish.

## 19 November 2026 — Dynamic Island Step 1: core state machine

1. Create pure Kotlin Dynamic Island state machine.
2. Add unit tests.
3. Model activity priorities and COLLAPSED/PEEK/EXPANDED states.
4. Add submit/remove/replace behavior, 2500 ms PEEK timeout, `tick()`, `tap()`, `collapse()`, snapshots, `nextWakeAt`, and an eight-activity cap.
5. Add unit tests to the Build APK workflow before APK assembly.

**PR #67:** Add Dynamic Island core state machine and tests — merged as `3203463a`.  
**CI and device test:** PR Build APK run #243 passed; unit tests and APK build passed; prior log records a tablet smoke test passed. No visible UI was expected from this core-only step.

## 18 November 2026

A Dynamic Island prototype/test PR (#66) was opened and closed without merge. The core implementation proceeded through PR #67.

## 10–17 November 2026

No PRs or commits in the retrieved repository history for these dates. No implementation or testing is asserted in this log.

## 9 November 2026 — Android wallpaper synchronization

**PR #65:** Fix theme wallpaper sync with Android — merged as `d632b739`.  
Work addressed synchronization between Sorairo theme wallpaper selection and Android's system wallpaper. CI run for the merge was successful. Physical wallpaper behavior depends on Android/device implementation and should be checked on device.

## 8 November 2026 — Wallhaven and wallpaper performance

1. Speed up theme wallpaper loading.
2. Improve Wallhaven theme search and thumbnail caching.
3. Keep previews on demand and handle pagination/connectivity/URL validation.

**Merged PRs:** #61 (theme wallpaper loading) and #62 (Wallhaven search/cache).  
**Closed attempt:** #63 (local wallpaper-to-theme matching, closed without merge).  
**CI:** main Build APK runs #41457237768 and #41460879075 succeeded.

## 5 November 2026 — Workspace gesture experiments

**PRs #59 and #60:** three-finger workspace swipe experiments; both closed without merge. No merged implementation is asserted from these PRs.

## 2 November 2026 — Wallpaper library, theme wallpapers, and system wallpaper

1. Rework wallpapers into a managed library page.
2. Normalize imported wallpaper orientation and preserve selections during migration.
3. Add light-theme wallpaper scrims.
4. Add on-demand theme wallpaper browsing/downloads with safe size caps and source URL validation.
5. Add pagination and connectivity handling.
6. Deduplicate the wallpaper library by SHA-256.
7. Restructure wallpaper page and add Wallhaven online tab.
8. Apply Sorairo wallpapers to Android system.
9. Add aspect-ratio-safe wallpaper parallax setting.

**Merged PRs:** #48, #49, #50, #51, #52, #53, #54, #56, #57.  
**Closed without merge:** #58 (wallpaper loading/relevance experiment).  
**Open at last inventory:** #55 (pure WidgetSpec v1 parser and tests).  
**CI:** main Build APK runs #41457237768 and #41460879075 later passed for the relevant main commits.  
**Known limitation:** wallpaper downloads require network; system wallpaper behavior and image compatibility require device verification.

## 1 November 2026 — Themes, permissions, Fastfetch, community themes

1. Add a permissions center to Sorairo config.
2. Bundle Omarchy-inspired themes.
3. Improve Fastfetch layout and Omarchy logo.
4. Add community theme browser and installer.
5. Improve light/dark theme readability and wallpaper treatment.

**Merged PRs:** #42, #43, #44, #45.  
**Open PRs at last inventory:** #46 (wide community-theme browser layout) and #47 (theme text contrast).  
**CI:** successful main builds are recorded later in the Actions history.  
**Device testing:** community theme install, theme contrast, and layout need visual validation on the tablet.

## 31 October 2026 — Tiling, workspace, app drawer, settings

1. Add home-screen window customization settings.
2. Implement animated Hyprland-style workspace tiling.
3. Add tiled-window swapping and focus navigation.
4. Add persistent tiled-window order and move helpers.
5. Add terminal commands for swap/focus and move-mode gestures.
6. Fix tile startup layout, terminal IME animation, and player startup.
7. Fix bottom-window title/player layout and workspace IME gating/drawer colors.
8. Add player long-press settings access and recently-installed app markers.
9. Add stable debug signing and hidden-app backup.
10. Add permissions center and settings refinements in the following day's merge sequence.

**Merged PRs:** #26, #30, #31, #32, #33, #34, #37, #38, #40.  
**Closed without merge:** #27, #28, #29, #35, #36, #39 (experiments, duplicates, or superseded fixes).  
**Open:** #41 (Sorairo-styled Wi-Fi panel).  
**CI:** merge builds were used throughout; the exact tablet test outcomes are not all recorded in the available history.

## 30 October 2026 — App drawer and home-screen customization experiments

1. Add drawer pins manager prototype.
2. Explore pinned-window app picker and inline drawer actions.
3. Test Olauncher-style drawer action fade and app search.
4. Restyle dialogs toward Android system aesthetic.
5. Start home-screen window customization.

**Merged PRs:** #23 (drawer fade test), #25 (Olauncher app search); #26 was opened this day and merged on 31 October.  
**Closed without merge:** #20, #21, #22, #24.  
**Testing:** several PRs were explicitly labeled trials/tests; the merged outcomes are reflected in later main history. Do not treat closed experiments as shipped features.

## 29 October 2026 — Project bootstrap, branding, player, monitor, and early UI

1. Start the Android launcher project and establish the initial Android app build.
2. Rename/rebrand the launcher to Omarchy Launcher, then Sorairo; add the Sorairo icon and README screenshots.
3. Build the compact player, transport controls, metadata, progress bar, fullscreen player shell, and queue.
4. Add a live network/system monitor window and refine focus behavior.
5. Add Poweramp shuffle/repeat controls.
6. Fix queue scrolling so it does not open the app drawer.
7. Smooth monitor graph sampling, keep it live in the background, and smooth bursty values.
8. Restore the original monitor graph and remove the unwanted speed row; smooth network graph and restore speed line.
9. Add release branding, adaptive launcher icon, developer notes, and consistent APK artifacts.
10. Experiment with wallpaper parallax, bottom-window settings, network speed row, and terminal keyboard layout.

**Merged PRs:** #1–#12 (all merged).  
**Closed without merge:** #13–#19 (keyboard layout and workspace-resize/player-layout trials, duplicates, or superseded attempts).  
**CI:** Build APK workflow was used for early PRs. Exact run details for every early PR are not preserved in this log.  
**Initial commit history begins:** 27 October 2026; see the PR/commit ledger and Git history.

## 28 October 2026 — Initial launcher and player/monitor foundation

1. Add compact player layout and playback controls.
2. Add live network monitor window.
3. Add configurable bottom home window and focus highlighting.
4. Add terminal focus behavior and keep keyboard closed when focusing terminal.
5. Add animated window focus borders.
6. Add default launcher prompt to pinned panel.
7. Improve app-search matching and ranking.

These are present in the repository's early commit history (28 October); no PR numbers were attached to every individual commit. CI/device-test status for each early commit is not fully preserved.

## 27 October 2026 — Repository bootstrap and Sorairo rebrand

1. Initial Android launcher upload.
2. Enable AndroidX and rename the app to Omarchy Launcher.
3. Add default launcher settings shortcut.
4. Polish README and automate GitHub releases.
5. Add screenshots and refresh README links.
6. Rebrand launcher to Sorairo and add/fix its icon.
7. Improve app-search ranking and fuzzy matching.
8. Move Android namespace and `MainActivity` into the Sorairo package; remove obsolete source path.
9. Remove personal age/school details from README.

**First commit:** `fdefdd96` — Initial launcher upload.  
**Testing:** the repository's later README describes the project as a work in progress tested on a Lenovo tablet running Android 16. No detailed per-commit device test record is available for bootstrap day.

---

## Pull-request ledger (PRs #1–#101)

Status below reflects the GitHub PR inventory retrieved on 30 November 2026. PRs #90–#101 are included from the latest retrieved inventory and merge records. “Closed — not merged” means the PR was closed without being merged; it does not mean every commit on its branch was discarded, because later PRs may have reimplemented or superseded the work.

| PR | Title / topic | Outcome |
|---:|---|---|
| #1 | Add Poweramp shuffle and repeat controls | Merged |
| #2 | Stop queue scroll from opening drawer | Merged |
| #3 | Smooth monitor graph sampling | Merged |
| #4 | Keep monitor graph live in background | Merged |
| #5 | Smooth bursty monitor graph values | Merged |
| #6 | Restore original monitor graph/remove speed row | Merged |
| #7 | Smooth network graph/restore speed line | Merged |
| #8 | README, release branding, launcher icon | Merged |
| #9 | Roadmap, developer notes, APK artifacts | Merged |
| #10 | Wallpaper parallax trial | Merged |
| #11 | Remove duplicate bottom-window setting | Merged |
| #12 | Remove network speeds from Waybar | Merged |
| #13 | Terminal keyboard-layout trial | Closed — not merged |
| #14 | Smooth keyboard workspace resize | Closed — not merged |
| #15 | Duplicate keyboard-resize trial | Closed — not merged |
| #16 | Duplicate keyboard-resize trial | Closed — not merged |
| #17 | Superseded player layout trial | Closed — not merged |
| #18 | Superseded keyboard/player layout trial | Closed — not merged |
| #19 | Keyboard layout jump trial | Closed — not merged |
| #20 | Drawer pins manager | Closed — not merged |
| #21 | Pinned-window app picker/drawer actions trial | Closed — not merged |
| #22 | Inline drawer actions/protect pinned apps trial | Closed — not merged |
| #23 | Olauncher drawer action fade test | Merged |
| #24 | Android-system-style custom dialogs | Closed — not merged |
| #25 | Olauncher app search | Merged |
| #26 | Home-screen window customization settings | Merged |
| #27 | Hyprland-style window-management test | Closed — not merged |
| #28 | Animated workspace resize with IME insets | Closed — not merged |
| #29 | Duplicate animated workspace resize | Closed — not merged |
| #30 | Bottom-window title/player layout fix | Merged |
| #31 | Workspace IME gating/drawer colors | Merged |
| #32 | Animated Hyprland-style workspace tiling | Merged |
| #33 | Tiled-window swapping/focus navigation | Merged |
| #34 | Startup window/keyboard animation fixes | Merged |
| #35 | Dwindle window-ratio fix | Closed — not merged |
| #36 | Move-mode taps/player queue refresh | Closed — not merged |
| #37 | Player long-press settings access | Merged |
| #38 | Recently-installed app markers | Merged |
| #39 | Configured Dwindle split ratio | Closed — not merged |
| #40 | Stable debug signing/hidden-app backup | Merged |
| #41 | Sorairo-styled Wi-Fi panel | Open |
| #42 | Permissions center | Merged |
| #43 | Bundled Omarchy themes | Merged |
| #44 | Fastfetch layout/Omarchy logo | Merged |
| #45 | Community theme browser/installer | Merged |
| #46 | Wide community themes browser layout | Open |
| #47 | Theme text contrast | Open |
| #48 | Light-theme wallpaper scrims | Merged |
| #49 | Managed wallpaper library page | Merged |
| #50 | On-demand theme wallpapers | Merged |
| #51 | Automated theme wallpapers | Merged |
| #52 | Wallpaper library SHA-256 deduplication | Merged |
| #53 | Wallpaper page layout | Merged |
| #54 | Wallhaven online wallpaper tab | Merged |
| #55 | Pure WidgetSpec v1 parser/tests | Open |
| #56 | Apply Sorairo wallpapers to Android system | Merged |
| #57 | Aspect-ratio-safe wallpaper parallax setting | Merged |
| #58 | Wallpaper loading/relevance experiment | Closed — not merged |
| #59 | Three-finger workspace swipe experiment | Closed — not merged |
| #60 | Three-finger workspace swipe experiment | Closed — not merged |
| #61 | Faster theme wallpaper loading | Merged |
| #62 | Wallhaven search/thumbnail caching | Merged |
| #63 | Local wallpaper/theme matching experiment | Closed — not merged |
| #64 | GIF/video live wallpapers experiment | Closed — not merged |
| #65 | Theme wallpaper sync with Android | Merged |
| #66 | Dynamic Island test | Closed — not merged |
| #67 | Dynamic Island core state machine/tests | Merged |
| #68 | Dynamic Island view/controls | Merged |
| #69 | Development log for Nov 19–22 | Merged |
| #70 | Dynamic Island active media sessions | Merged |
| #71 | Split MainActivity into focused files | Merged |
| #72 | Omarchy-style calendar popup | Merged |
| #73 | Battery panel/top-anchored calendar/remove Quick Settings | Merged |
| #74 | Top-bar panel switching/auto-close/slider snapping | Open |
| #75 | Top-bar panel switching/segmented slider fix | Merged |
| #76 | Touch-first Omarchy action tray | Closed — not merged |
| #77 | Rebuild Omarchy status tray for Android | Merged |
| #78 | Enlarge action-tray glyphs/touch targets | Open |
| #79 | Native screen recorder attempt | Closed — not merged |
| #80 | Rework action tray, real screen recording, sudo layer | Merged |
| #81 | World clock | Open |
| #82 | World-clock popup attempt | Closed — not merged |
| #83 | World clock popup/action tray/sudo fixes | Merged |
| #84 | Top-bar transparency modes/readable glyphs | Merged |
| #85 | Edge-to-edge workspace pager | Closed — not merged; superseded by #86 |
| #86 | Draggable top-bar modules/guide lines/tray placement/full-width pager | Merged (squash) |
| #87 | Long song titles shrink to fit | Merged |
| #88 | Freeform-window mode experiment | Closed — not merged; paused for later investigation |
| #89 | Dockable bar, four-edge docking, popup and keyboard refinements | Merged (merge commit) |
| #90 | Tray tap zone, fade dock guide, tray opens inward | Merged |
| #91 | Monitor: battery row and theme-switch bottom padding | Merged |
| #92 | Fetch logos: Android and Arch art | Merged |
| #93 | Active-workspace layout cycling, remove master, Fetch logo fade | Merged |
| #94 | Remove window layout row from settings | Merged |
| #95 | Window-swap snapshot dissolve; battery saver and DNS without sudo | Merged |
| #96 | Music module tap area and side-bar play/pause behavior | Merged |
| #97 | Side-bar workspaces and wallpaper parallax | Merged (squash) |
| #98 | Side-bar headphone note full-width tap area | Merged |
| #99 | Fetch monitor: remove CPU temperature, live uptime | Merged |
| #100 | Rename installed application ID to com.kabigonis.sorairo | Merged (squash) |
| #101 | ADB setup guide popup | Merged (squash) |

## Known project constraints and outstanding validation

- Sorairo is an Android launcher, not a rooted Linux desktop. Android permission and API limits must be respected; the sudo confirmation layer is not root access.
- Screen recording must use Android's MediaProjection consent flow.
- Several system controls require optional permissions or platform support; behavior can differ by OEM.
- Tablet CI builds do not replace physical testing on the Lenovo TB351FU / Android 16.
- PRs #41, #46, #47, #55, #74, #78, and #81 were open in the latest retrieved inventory; re-check their current state before working on them. PRs #90–#101 are merged.
- The freeform-window experiment in #88 was deliberately paused; it was not merged.
- The historical notes mention earlier bottom-window/player refinements and popup-dismissal issues. The current status of every historical issue is not established by the retrieved evidence; re-test before treating any as currently present.
- PR Build APK runs #443 (PR #100) and #446 (PR #101) completed successfully. The final main-branch Build APK run after the PR #101 merge is not verified in the available records. Run #387 is an older successful main build and must not be described as the latest.

- Follow-up tablet checks after the 30 November changes:
  - Test toward-the-bar parallax on both left and right docks.
  - Test the full-width headphone tap area on a side bar.
  - Compare live uptime with Settings → About tablet → Status.
  - Confirm the renamed app installs alongside the old app ID and can be selected as Home.
  - Run the full ADB setup from scratch with the guide on the renamed app.

## Daily logging convention (from 29 November 2026)

For each development day:
1. Add a dated section at the top of this file (newest first).
2. Record every feature/fix/refactor/documentation change and its numbered implementation steps.
3. Include branch, PR number, commit SHA(s), merge method, and relevant workflow run when known.
4. Separate automated CI results from user-reported tablet tests.
5. List unresolved bugs, platform limitations, and follow-up tests explicitly; write “not tested” or “not recorded” when appropriate.
6. Commit each day's log update to `main` with a descriptive `docs:` commit message.
