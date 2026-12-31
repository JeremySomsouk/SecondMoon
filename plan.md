# Second Moon

A native Android TV launcher with a glass dock over an animated desert. [Sandwalk](#sandwalk) is the planned shortcut map for frequently used apps. [Horizons](#horizons) will let users switch between themed spaces after v1.0.

## Release policy

**Public preview releases are enabled starting at v0.9.0; v1.0.0 is the first stable public release.** Earlier 0.x milestones are for local development and private testing. Keep build outputs out of Git and never auto-deploy from a branch push. Use an explicit `./scripts/publish-release.sh --publish` action to deploy `v0.9.x` or `v1.0.0+` to Cloudflare Pages (`secondmoon`).

Use `./scripts/publish-release.sh --prepare` for a local site preview with the release key. Contributors without the key can build a development APK and follow the README to preview the pages. The Cloudflare Pages project `secondmoon` is reserved. The public update feed stays empty until launch. Keep startup checks asynchronous and silent when the endpoint is unavailable.

At v1.0.0, complete the checklist below, review all six translations, replace preview wording with tested capabilities, verify the signing certificate and publish the site, signed APK and manifest together. Use an explicit release action. A build or branch push must never deploy.

## Start here

Start each task from the latest `origin/muadib`. The repository root is the directory containing this file, `Android/` and `scripts/`. Check the current tree before taking a task. Each agent should use a separate branch or worktree. Keep shared activity wiring in one change at a time.

**Current state · v0.1.0 preview** — Native Kotlin and Android Views, Android TV 8+ (API 26), target API 36. A signed APK has run on the Android 14 TV emulator. The scrolling dock shows TV apps alphabetically, five at a time. All apps opens a grid. Settings controls motion, app refresh and updates. Second Moon opens from the existing launcher. Sandwalk, Home replacement and pinning are planned. The app ID is `app.secondmoon.tv`. This is a separate install from the original private prototype.

**Build and test** — Run `./scripts/build-android.sh` for a locally signed `dist/SecondMoon-dev.apk`. Use a separate emulator for dev builds because their signing key differs from the public key. Install with `adb install -r dist/SecondMoon-dev.apk` and start with `adb shell am start -n app.secondmoon.tv/.MainActivity`. Do not replace or commit signing material.

### Where to start

**Next up is v0.6 (Default Home and recovery).** v0.2 app library management, v0.3 privacy locks, v0.4 scenes/glass/themes, and v0.5 Control Center are implemented with JVM tests and Android TV emulator verification. The table below describes planned scope.

| Milestone | Outcome |
| --- | --- |
| v0.1 | Native preview and remaining CI work |
| v0.2 | App management, favorites, folders, search and sorting |
| v0.3 | App PINs, layout protection and settings lock |
| v0.4 | Glass controls, motion, themes and appearance |
| v0.5 | Control Center and device shortcuts |
| v0.6 | Default Home integration and recovery |
| v0.7 | [Sandwalk](#sandwalk) shortcuts |
| v0.8 | Backup, restore, localization and accessibility |
| v0.9 | Performance, idle behavior and physical TV validation |
| v1.0 | First public release |
| v1.1 | [Horizons](#horizons) |
| v1.2+ | Optional media integrations and advanced features |

### Independent work for agents

| Area | Work to take | Acceptance test |
| --- | --- | --- |
| App catalog | Extend `AppCatalog.kt` with tested sorting, component identity, partial failures and package-specific cache invalidation. | Two equal labels resolve independently. Updating one app keeps unrelated artwork and focus. |
| Layout state | Add a pure Kotlin model for ordered pins, hidden apps and saved choices. Keep Android storage separate. | Reorder, cancel, restore and interrupted package upgrades pass local tests. |
| Remote navigation | Extract dock and grid from `MainActivity.kt` once the layout model is agreed. Cover short rows, Back and returning from another app. | Every action can be completed using only a D-pad. No lost focus for 0, 1, 5 or 40 apps. |
| Privacy | Route every app launch through the same visibility and PIN checks. Protect edits separately. | No shortcut can skip a lock. Canceling a prompt never launches an app. |
| Device integration | Probe settings and inputs individually. Test Home selection and a minimal recovery screen. | Unsupported actions stay hidden. The original launcher remains reachable. |
| Backup and accessibility | Work from the versioned layout model. Test remote-only restore, translated menus and focus announcements. | A failed import leaves the existing layout intact. |
| Horizons | After v1.0, migrate one layout into Home and add opt-in spaces. | Switching spaces preserves focus, privacy rules and the original layout. |
| Sandwalk | Build the [Sandwalk](#sandwalk) state transitions and persisted map against the v0.2 layout model. Coordinate dock key handling with the navigation owner and drawing with the scene owner. | All 16 routes work with motion disabled. Held buttons, stale apps and cancellation never cause an unintended launch. |
| Scene and glass | Improve `DesertScene.kt` and `Glass.kt`. Keep the original desert eclipse, drifting sand and translucent dock. | Motion stops offscreen and in reduced motion mode. Check focus against white, dark and missing banners on low-end hardware. |
| Updates | Test `AppUpdater.kt` with two signed versions, a different key, unavailable network, damaged APK and denied installation. | Only a verified, newer build can reach Android’s installer. Launch stays usable offline. |
| Distribution and docs | Keep the multilingual site, release manifest and README synchronized. Coordinate version bumps with the release owner. | Every localized URL, APK digest, version and public link matches the shipped build. |

The initial implementation follows the existing OpenBunny APK workflow. The Android SDK, Kotlin compiler and R8 build a single small APK. Keep the scene, UI, catalog and updater independently testable. Introduce a new build system only if a concrete requirement warrants it.

## Design direction

Take the small footprint, local app launching and practical controls of [L2TvLauncher](https://github.com/LeanBitLab/L2TvLauncher) and the wallpaper, favorites dock and app grid of [altvOS](https://github.com/glukhsergey/altvOS) as design references. Build Second Moon independently with its own code, artwork and interaction details.

## Target home experience for v0.2 and later

Keep the eclipse and the dune ridges visible above a low row of landscape banners. The focused banner lifts slightly above a thin line of light. Its label appears just above the row. A compact clock and settings button share the top corner. No feed, autoplay, ads or onboarding carousel.

```text
                                                    8:42 PM   Settings

                          local wallpaper


                         Living Room Media
       [ All apps ]  [ Music ]  [ Media ]  [ Movies ]  [ Games ]
                                ━━━━━━━━━
```

The example shows Media focused. Use actual app labels and banners. Keep the dock within the TV safe area and reserve space for focus enlargement. Keep All apps permanent. Default to five pins and allow changes to capacity and grid density.

| Remote action | Expected result |
| --- | --- |
| Open Second Moon | On cold start, focus the first pin or open the grid if there are no pins. On resume, restore the last valid selection. |
| Left / Right in dock | Move one tile, stopping at either end. |
| Up from dock or top grid row | Focus Settings, then the Control Center entry from v0.5. Down returns to the tile you came from. |
| Down from the dock | From v0.7, open Sandwalk when enabled. Down from Settings or inside the grid keeps its usual navigation behavior. |
| OK on All apps | Expand the grid and restore its last selection. Keep Settings reachable above it. |
| OK on an app | Launch once. Returning restores focus to that tile in the same row or grid position. |
| Hold OK | Open app actions. Also offer Manage apps in Settings for remotes without reliable long press. |
| Back | Cancel the current edit, close the panel or collapse the grid, one level per press. At the dock, exit preview or stay on Home when serving as Home. |

If there are no pins, keep All apps usable. If the catalog is empty, offer Refresh and Settings. If the selected app disappears, choose its nearest surviving neighbor, then All apps. Never move focus just because artwork finished loading.

## Sandwalk

**Planned for v0.7, before the first public release.** From anywhere in the dock, press **Down** to turn the desert into a shortcut map. Two more D-pad presses open one of up to 16 apps. The same route always leads to the same app, even after the dock is reordered. The normal dock and grid remain fully usable without Sandwalk.

For example, assign **Right → Up** to Music. Press **Down** from the dock. Four paths appear around a small moon. Press **Right** to reveal the four destinations on that path. Press **Up** to open Music, with a PIN prompt if locked. A faint trail follows the two choices. An experienced user can press the sequence without waiting for any animation.

| Current state | Input | Result |
| --- | --- | --- |
| Dock | Down, when enabled | Remember the focused tile and scroll position. Show four labeled paths with the assigned app names or icons. |
| Map | One direction | Reveal that path’s four labeled slots around the moon, including empty slots. |
| Path | One direction | Resolve the assigned component against the current catalog. If visible and available, apply the shared app lock and launch once after authorization. Otherwise stay on the path and explain how to assign or repair it. |
| Path / map | Back | Return to the map / close the map and restore dock focus. |
| Map or path | OK | Open shortcut management. Back cancels editing without changing assignments. |
| Launch, Home, loss of foreground or process restart | Any incomplete input | Discard the partial route. Return to the dock with no queued launch. |

### Assignment and interaction rules

- In Settings → Sandwalk, offer Enable, Edit shortcuts and Practice. With no assignments, the first visit offers setup. Practice shows the destination without launching it. Never assign apps from usage history.
- Store each ordered pair of directions against an explicit Android component. Save locally and atomically. Confirm replacements. Keep assignments independent of pins and sorting. Hiding an app disables its shortcut and conceals its name. Preserve the mapping through transient package updates. Show an unavailable destination as empty while retaining the saved route until the app returns or the user edits it.
- Accept one choice per distinct key press. Ignore auto-repeat and require release before another press of the same direction. Repeated directions such as **Down → Down** are valid. Ignore extra events during launch. Never intercept keys outside the active launcher. No timeout or timed gesture is required.
- Render the trails as a lightweight overlay. Keep labels and arrows readable on custom wallpapers. With reduced motion, show the full static path immediately. Announce the current path, destination and empty slots to accessibility services. Keep physical directions stable in right-to-left layouts.
- Keep the route model in pure Kotlin. Reuse the catalog, launch action, motion preference and layout storage. Rendering reads the current state and never triggers a launch.

## Implementation choices

- **Native Kotlin, Android Views, one app module.** Start with a single activity, a bounded dock and a native grid. Consider recycling views if profiling shows large catalogs need it. Use the platform focus system inside each area and explicit transitions between areas. Keep animation work confined to the scene and stop redraws when motion is disabled or the launcher is in the background.
- **Proposed baseline** is Android TV 8.0 (API 26) and newer, including Google TV. Verify the oldest intended device before fixing the minimum. Document the SDK, Kotlin and JDK versions used for release builds.
- **Separate installed apps from user choices.** Query Android for the current catalog. Store ordered pins, hidden components and appearance choices locally. Identify launch targets by component, never by label or grid position. Keep the current surface, selected component and scroll anchor in saved UI state.
- **Keep the launch path local.** No account, telemetry or privileged service. Check https://secondmoon.pages.dev/latest.json on every startup in the background. Automatically download newer builds from /SecondMoon.apk and verify size, SHA-256, package, version and signing certificate. Android handles installation confirmation. Load labels first, decode artwork off the UI thread at display size and bound the memory cache. Use a dark translucent backing for legibility on bright pictures. Keep live blur out of the first release.

## Development milestones

Treat each checkbox as a small change that can be reviewed independently. Finish each milestone with a local installable APK and its remote test. Keep all 0.x builds private.

### v0.1 · Open an installed app

- [x] Add CI for the SDK build and emulator tests.
- [x] Add an icon, TV banner, [TV launcher entry](https://developer.android.com/training/tv/get-started/create) and declare the touchscreen feature with `required="false"`. Launch from the stock TV interface. Leave the Home role untouched.
- [x] Query `ACTION_MAIN` with `CATEGORY_LEANBACK_LAUNCHER` through `PackageManager`. Declare matching [package visibility](https://developer.android.com/training/package-visibility/declaring) queries. Exclude Second Moon and unusable activities, deduplicate identical components and sort by localized label with a stable tie break.
- [x] Show the app grid with a visible focus outline. Offer Refresh and system settings if no apps are available. Fall back from banner to icon and label. Launch the selected component, handle a missing or blocked activity with a short message and refresh the list.
- [x] Preserve selection across app switches. Refresh on package changes while visible and reconcile on resume. Ignore obsolete query results and stale image requests.

**Pass when** a fresh install can open three different apps offline, return to each selected tile and recover from removing a focused app. Verify that the stock Home button still works.

### v0.2 · Manage the entire app library

- [x] Keep one local catalog. Offer optional discovery of sideloaded apps without a TV entry, prefer TV activities, avoid duplicate tiles and flag possible touch requirements. Support local search, a recently installed filter and an optional Games category.
- [x] Offer the same actions through Hold OK and Settings → Manage apps. Support pinning, unpinning, moving, folders, local names and artwork overrides, hiding, restoring, Android App info and the system uninstall flow. Show only applicable actions. Add Lock in v0.3 and Assign Sandwalk in v0.7.
- [x] Reorder the dock, All apps grid and individual folders independently. Offer manual, alphabetical, recently launched and most-used sorting. Count only successful launches through Second Moon, keep history local and allow clearing it. Preserve manual order when switching modes.
- [x] Let users change grid density and dock capacity. Confirm a replacement when the dock is full. Reducing capacity must preserve access to displaced apps. Keep new apps discoverable without moving existing manual placements.
- [x] Save completed edits atomically. Back cancels a move. Hiding removes pins and excludes the app from search, folders, recents and shortcuts. Restore to All apps. Never discard saved choices on a failed scan or transient package upgrade.

**Pass when** a remote-only user can customize each surface, cancel a move, reboot and launch a favorite with one OK press. Test duplicate labels, a full dock, canceled uninstall, missing apps and restoring from an entirely hidden grid. A long press must never launch the app.

### v0.3 · Protect apps, layout and settings

- [x] Offer independent controls for requiring a PIN to open selected apps, preventing layout edits and restricting sensitive launcher settings. Explain that these controls cover Second Moon only. Other Android entry points may open apps directly.
- [x] Check visibility, availability and locks at a shared launch boundary for every surface, including search, folders, recents, Sandwalk and future Horizons. Recheck the target after authorization. Back or loss of foreground clears a pending request.
- [x] Protect changes to locks, shortcut assignments, hidden apps and imports. Store no plaintext PIN. Limit repeated attempts, document recovery and exclude credentials from logs and backups.

**Pass when** a locked app cannot launch from any launcher surface without authorization. Canceling or entering the wrong PIN preserves focus. A layout lock prevents edits while ordinary navigation still works.

### v0.4 · Refine glass, animation and themes

- [x] Keep the animated desert scene and system clock. Add a local image picker where supported and dimming. Recover from lost file access with the bundled background.
- [x] Add wallpaper rotation, day and night variants, glass opacity, accent color and focus intensity. Let users hide labels or nonessential controls while retaining an accessible name and a clear focus indicator.
- [x] Evaluate the current 7% enlargement over 125 ms with an immediate high-contrast outline and a short underline. Keep movement interruptible during held keys. Respect system animation settings and offer a motion-free mode.
- [x] Keep focus inside open panels, restore the opener on Back and expose meaningful app names and actions to accessibility services. Review long names, right-to-left navigation, font scaling and screen edges.

**Pass when** the selected app is obvious from across the room on light and dark wallpapers, with motion disabled and with artwork missing. Check a short final grid row and fast direction reversals on a physical remote.

### v0.5 · Control Center and device shortcuts

Follow the [v0.5 implementation plan](docs/control-center.md) for the remote flow, device support, privacy rules, delivery order and acceptance tests.

- [x] Open a compact right-side panel from the top controls. Keep launcher settings, system settings and update status reachable. Return focus to the opener on Back.
- [x] Detect Wi-Fi, Ethernet, Bluetooth accessories, audio output, display settings, HDMI inputs, sleep timer, screensaver and Do Not Disturb support separately. Use available system panels. Hide unsupported actions and handle denied requests without losing focus.
- [x] Offer a startup destination where supported. Default to the dock. Fall back safely if the chosen app is unavailable and honor locks without creating an automatic relaunch loop.

**Pass when** a stick with no HDMI inputs and a TV with selectable inputs both expose working controls. Test denied access, offline status and returning from device settings.

### v0.6 · Default Home and recovery

Follow the [v0.6 Default Home and recovery guide](docs/default-home-and-recovery.md) for Home selection, restoring the original launcher, and safe recovery mode.

- [x] Add a separate [Home intent filter](https://developer.android.com/reference/android/content/Intent#CATEGORY_HOME) with `MAIN`, `HOME` and `DEFAULT`. Retain the TV app entry for preview. Handle repeated Home intents without stacking activities or resetting the selection.
- [x] On API 29 and newer, offer the system [Home role](https://developer.android.com/reference/android/app/role/RoleManager#ROLE_HOME) request only when available and user-initiated. On older versions or when the role is unavailable, try a resolvable Home settings screen. If neither works, retain standalone use and explain the limitation.
- [x] Document how to select and restore the original launcher on tested devices. Keep system settings accessible even if app discovery fails. Never disable the vendor launcher or intercept Home with an accessibility service.
- [x] After repeated failed starts, offer a minimal recovery screen independent of the wallpaper, catalog and animations. Provide system settings, original Home selection, appearance reset and rollback to the last working configuration. Preserve app organization and access rules.

**Pass when** a supported device can set Second Moon as Home, reboot, wake, recover after process death and switch back without a computer. On restricted firmware, canceling or declining the switch must leave a working preview.

### v0.7 · Sandwalk shortcuts

- [x] Implement the [map and navigation rules](#sandwalk) after v0.2 layout persistence, v0.3 locks and v0.4 motion controls are stable. Keep the feature optional.
- [x] Test all 16 direction pairs, held keys, repeated directions, invalid slots, canceled edits, hiding and uninstalling a target, activity recreation and rapid input during launch. Verify exactly one launch per completed valid route and zero in Practice.
- [ ] On a physical remote, assign Music to Right → Up. Reboot, reorder the dock and use Down → Right → Up. Repeat with motion off, then cancel from each level and check focus restoration. Confirm Down from Settings still returns to the dock.
- [ ] Update the README and localized guides with the tested controls and a real capture once the feature ships.

**Pass when** a first-time user can find and edit a route using the visible map, and a returning user can open any unlocked assigned app in three presses from the dock without waiting for the trail. Verify a locked route prompts once and Back cancels without launching.

### v0.8 · Backups, languages and accessibility

- [x] Export a versioned local backup of the layout, folders, names, appearance and Sandwalk assignments. Validate imports before applying them. Preview missing apps, inaccessible images and replacements. Confirm changes and preserve existing locks.
- [x] Move Android interface text into resources. Cover English, French, Spanish, German, Italian and Dutch to match the site. Test fallback strings, long names, font scaling and right-to-left layouts.
- [x] Verify screen reader labels, focus order, contrast, reduced motion and operation without touch, a Menu key or long presses. Provide a visible route to every essential action.

**Pass when** a backup restores on a TV with a different catalog, malformed or unsupported files cause no changes and the full setup can be completed using only a D-pad.

### v0.9 · Performance, OLED protection and hardware tests

- [ ] Run the [verification matrix](#verification) on real hardware and emulators. Record tested models, firmware, limitations and measurements. Test Bluetooth remote sleep and reconnection during a move, PIN prompt and incomplete Sandwalk route. *(Android 14 TV emulator benchmarks and matrix recorded in [docs/verification-v0.9.md](docs/verification-v0.9.md); physical TV, 4K, API 26, and Bluetooth remote tests pending before v1.0.0.)*
- [x] Offer an optional idle scene that fades the clock, dock and focus indicators. Respect Android Ambient Mode and sleep settings. Pause rendering when obscured or asleep. Wake to the previous focus without activating the selected app. *(Implemented in v0.9a and verified with 202 JVM assertions plus Android 14 TV emulator sleep/static/idle checks in [docs/verification-v0.9.md](docs/verification-v0.9.md); physical OLED/Ambient Mode check pending before v1.0.0.)*
- [x] Exercise low memory, process death, extended idle, offline startup, corrupt settings and a failed update. Check that recovery remains usable and a second launch does not repeat a pending action. *(Covered by JVM resilience suite in `IdleTest.kt` and live `am kill` / `RecoveryActivity` checks on Android 14 TV emulator in [docs/verification-v0.9.md](docs/verification-v0.9.md); real low-memory hardware soak pending before v1.0.0.)*

**Pass when** the physical TV and low-memory device respond reliably after wake, reconnect and restart. Resolve focus loss, unintended launches, sustained memory growth and unexplained performance regressions before release.

### v1.0 · Daily use and release

- [ ] Sign the v0.9 test build and v1.0 candidate with the same release key. Test an upgrade with a populated dock, folders, locks and saved Sandwalk routes. Verify preferences survive, bad wallpaper data falls back safely and a denied settings action returns focus.
- [ ] Complete the device and performance checks below. Use Second Moon as the daily launcher for a week. Fix focus loss, unintended launches, startup failures and recovery problems before tagging.
- [ ] Verify the production links, update feed and localized documentation against the final feature list. Publish the first public website and a signed APK with checksum, release notes, screenshots, install and rollback instructions, and a tested-device table. Keep the signing key outside Git and retain a secure backup for upgrades.

**Pass when** a second person can install, customize, use and remove Second Moon using the documented steps.

## Verification

Run the build and shell checks locally. Use a disposable TV emulator for installation and remote tests.

```sh
shellcheck scripts/*.sh
./scripts/build-android.sh
adb install -r dist/SecondMoon-dev.apk
adb shell am start -W -n app.secondmoon.tv/.MainActivity
```

| Environment | What to verify |
| --- | --- |
| Minimum API TV emulator | Cold install, empty catalog, missing artwork, process recreation and Back behavior |
| Recent Google TV image or device | Package visibility, installs and removals, role selection or refusal, settings fallback |
| Low-memory physical TV or stick | Real remote repeats, sleep and wake, rapid scrolling, 1080p and 4K output where supported |

At v0.1, record device, OS, catalog size, APK size, cold start to first usable focus, return latency and idle memory. Repeat on the same hardware with release builds at each milestone. Use [Macrobenchmark](https://developer.android.com/topic/performance/benchmarking/macrobenchmark-overview) or a system trace for startup and scrolling. Measure at least ten cold starts and a fixed 30-second D-pad run. Investigate a median startup or memory regression above 10% before shipping. Confirm the static screen does no continuous rendering and repeated grid visits do not grow memory without bound.

## Horizons

### v1.1 · Switch between themed spaces

Horizons is optional. A Horizon combines a wallpaper, dock, app arrangement and shortcuts. Switching spaces should feel like looking across the same landscape. Keep the existing single home screen for anyone who leaves Horizons off.

| Example space | Scene | Apps |
| --- | --- | --- |
| Home | Golden eclipse | Everyday favorites |
| Cinema | Twilight dunes | Streaming and media players |
| Arcade | Violet desert night | Games and emulators |
| Music | Moonlit mountains | Music and audio |
| Family | Soft sunrise | Shared family apps |

- [ ] Migrate the existing layout into Home without changing its pins, folders, wallpaper or Sandwalk routes. Offer the other spaces as editable presets. Support creating, renaming, reordering and removing spaces. Keep Home available as a fallback.
- [ ] Add a switcher to Control Center. Left and Right preview a space inside the switcher, OK commits and Back cancels. Preserve dock navigation and Down for Sandwalk. Remember each space’s last valid focus and scroll position.
- [ ] Default to shared Sandwalk routes with explicit per-space overrides. Identify the active space on the map. Cancel unfinished routes on a switch. Enforce hidden apps, app PINs and layout and settings locks globally. Family uses the same access rules as Home.
- [ ] Animate the transition through scene depth and lighting. Keep it interruptible, load only needed artwork and switch instantly with reduced motion. Fall back to the bundled scene if a file disappears.
- [ ] Extend export and restore to include spaces. Accept v1.0 backups as Home. Disabling Horizons returns to Home without deleting saved spaces.

**Pass when** upgrading preserves the original Home, switching between Cinema and Arcade restores each layout, Back cancels a preview and a locked app stays protected in every space. Test rapid switches, reboot, a missing wallpaper and reduced motion on low-memory hardware.

## Later releases

### v1.2+ · Optional integrations

1. **Continue Watching.** Verify that a third-party launcher can read useful Watch Next entries and open their destinations. Hide empty or denied shelves and apply app locks to every launch.
2. **Media libraries.** Evaluate Plex, Jellyfin, Stremio and cross-service search separately. Keep credentials and network failures isolated from local app launching.
3. **Advanced features.** Consider separate user profiles, a phone remote, widgets, weather, notifications, icon packs, custom fonts and home automation only where the benefit justifies the permissions and ongoing cost. Keep each integration optional.
