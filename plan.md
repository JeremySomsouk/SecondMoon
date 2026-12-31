# Second Moon

A native Android TV launcher with a glass dock over an animated desert. [Sandwalk](#sandwalk) is the planned shortcut map for frequently used apps.

## Release policy

**v1.0.0 is the first public release.** Every 0.x milestone is for local development and private testing. Build installable APKs for validation, keep them out of Git and do not publish release tags, GitHub Releases, APKs, update manifests or the download site. This includes public Cloudflare preview URLs. The source branch can be shared with contributors.

Use `./scripts/publish-release.sh --prepare` for a local site preview with the release key. Contributors without the key can build a development APK and follow the README to preview the pages. The Cloudflare Pages project `secondmoon` is reserved. The public update feed stays empty until launch. Keep startup checks asynchronous and silent when the endpoint is unavailable.

At v1.0.0, complete the checklist below, review all six translations, replace preview wording with tested capabilities, verify the signing certificate and publish the site, signed APK and manifest together. Use an explicit release action. A build or branch push must never deploy.

## Start here

Work from `feat/first-tv-preview` until the preview lands on the default branch, `muadib`. The repository root is the directory containing this file, `Android/` and `scripts/`. Check the current tree before taking a task. Each agent should use a separate branch or worktree. Keep shared activity wiring in one change at a time.

**Current state · v0.1.0 preview** — Native Kotlin and Android Views, Android TV 8+ (API 26), target API 36. A signed APK has run on the Android 14 TV emulator. The scrolling dock shows TV apps alphabetically, five at a time. All apps opens a grid. Settings controls motion, app refresh and updates. Second Moon opens from the existing launcher. Sandwalk, Home replacement and pinning are planned. The app ID is `app.secondmoon.tv`. This is a separate install from the original private prototype.

**Build and test** — Run `./scripts/build-android.sh` for a locally signed `dist/SecondMoon-dev.apk`. Use a separate emulator for dev builds because their signing key differs from the public key. Install with `adb install -r dist/SecondMoon-dev.apk` and start with `adb shell am start -n app.secondmoon.tv/.MainActivity`. Do not replace or commit signing material.

### Independent work for agents

| Area | Work to take | Acceptance test |
| --- | --- | --- |
| App catalog | Extend `AppCatalog.kt` with tested sorting, component identity, partial failures and package-specific cache invalidation. | Two equal labels resolve independently. Updating one app keeps unrelated artwork and focus. |
| Layout state | Add a pure Kotlin model for ordered pins, hidden apps and saved choices. Keep Android storage separate. | Reorder, cancel, restore and interrupted package upgrades pass local tests. |
| Remote navigation | Extract dock and grid from `MainActivity.kt` once the layout model is agreed. Cover short rows, Back and returning from another app. | Every action can be completed using only a D-pad. No lost focus for 0, 1, 5 or 40 apps. |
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

The example shows Media focused. Use actual app labels and banners. Keep the dock within the TV safe area and reserve space for focus enlargement. Start with one permanent All apps control and up to five pins. Test that density from the couch before making it configurable.

| Remote action | Expected result |
| --- | --- |
| Open Second Moon | On cold start, focus the first pin or open the grid if there are no pins. On resume, restore the last valid selection. |
| Left / Right in dock | Move one tile, stopping at either end. |
| Up from dock or top grid row | Focus Settings. Down returns to the tile you came from. |
| Down from the dock | From v0.5, open Sandwalk when enabled. Down from Settings or inside the grid keeps its usual navigation behavior. |
| OK on All apps | Expand the grid and restore its last selection. Keep Settings reachable above it. |
| OK on an app | Launch once. Returning restores focus to that tile in the same row or grid position. |
| Hold OK | Open app actions. Also offer Manage apps in Settings for remotes without reliable long press. |
| Back | Cancel the current edit, close the panel or collapse the grid, one level per press. At the dock, exit preview or stay on Home when serving as Home. |

If there are no pins, keep All apps usable. If the catalog is empty, offer Refresh and Settings. If the selected app disappears, choose its nearest surviving neighbor, then All apps. Never move focus just because artwork finished loading.

## Sandwalk

**Planned for v0.5, before the first public release.** From anywhere in the dock, press **Down** to turn the desert into a shortcut map. Two more D-pad presses open one of up to 16 apps. The same route always leads to the same app, even after the dock is reordered. The normal dock and grid remain fully usable without Sandwalk.

For example, assign **Right → Up** to Music. Press **Down** from the dock. Four paths appear around a small moon. Press **Right** to reveal the four destinations on that path. Press **Up** to open Music immediately. A faint trail follows the two choices. An experienced user can press the sequence without waiting for any animation.

| Current state | Input | Result |
| --- | --- | --- |
| Dock | Down, when enabled | Remember the focused tile and scroll position. Show four labeled paths with the assigned app names or icons. |
| Map | One direction | Reveal that path’s four labeled slots around the moon, including empty slots. |
| Path | One direction | Resolve the assigned component against the current catalog. Launch once if visible and available. Otherwise stay on the path and explain how to assign or repair it. |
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

- [ ] Add CI for the SDK build and emulator tests. Add an icon, TV banner, [TV launcher entry](https://developer.android.com/training/tv/get-started/create) and declare the touchscreen feature with `required="false"`. Launch from the stock TV interface. Leave the Home role untouched.
- [x] Query `ACTION_MAIN` with `CATEGORY_LEANBACK_LAUNCHER` through `PackageManager`. Declare matching [package visibility](https://developer.android.com/training/package-visibility/declaring) queries. Exclude Second Moon and unusable activities, deduplicate identical components and sort by localized label with a stable tie break.
- [x] Show the app grid with a visible focus outline. Offer Refresh and system settings if no apps are available. Fall back from banner to icon and label. Launch the selected component, handle a missing or blocked activity with a short message and refresh the list.
- [x] Preserve selection across app switches. Refresh on package changes while visible and reconcile on resume. Ignore obsolete query results and stale image requests.

**Pass when** a fresh install can open three different apps offline, return to each selected tile and recover from removing a focused app. Verify that the stock Home button still works.

### v0.2 · Make the dock useful

- [ ] Extend the current dock and Settings panel. Let users pin, unpin, reorder, hide and restore apps with the remote. Show a replacement choice when all five slots are full.
- [ ] Persist each completed edit atomically. Back cancels a reorder. Hiding an app removes its pin. Restoring it returns it to the grid. A failed catalog query must never erase saved preferences.
- [ ] Add tests for duplicate labels, duplicate pins, a full dock, empty lists, an interrupted package upgrade and a missing selection. Test that a long press cannot also launch the app.

**Pass when** a user can build a dock, change their mind mid-edit, reboot, reopen Second Moon and launch their first favorite with one OK press. Hiding every app must still leave a route to restore them.

### v0.3 · Give Second Moon its identity

- [ ] Keep the animated desert scene and system clock. Add a local image picker where supported and dimming. Recover from lost file access with the bundled background.
- [ ] Evaluate the current 7% enlargement over 125 ms with an immediate high-contrast outline and a short underline. Keep movement interruptible during held keys. Respect system animation settings and offer a motion-free mode.
- [ ] Keep focus inside open panels, restore the opener on Back and expose meaningful app names and actions to accessibility services. Review long names, right-to-left navigation, font scaling and screen edges.

**Pass when** the selected app is obvious from across the room on light and dark wallpapers, with motion disabled and with artwork missing. Check a short final grid row and fast direction reversals on a physical remote.

### v0.4 · Become a reversible Home replacement

- [ ] Add a separate [Home intent filter](https://developer.android.com/reference/android/content/Intent#CATEGORY_HOME) with `MAIN`, `HOME` and `DEFAULT`. Retain the TV app entry for preview. Handle repeated Home intents without stacking activities or resetting the selection.
- [ ] On API 29 and newer, offer the system [Home role](https://developer.android.com/reference/android/app/role/RoleManager#ROLE_HOME) request only when available and user-initiated. On older versions or when the role is unavailable, try a resolvable Home settings screen. If neither works, retain standalone use and explain the limitation.
- [ ] Document how to select and restore the original launcher on tested devices. Keep system settings accessible even if app discovery fails. Never disable the vendor launcher or intercept Home with an accessibility service.

**Pass when** a supported device can set Second Moon as Home, reboot, wake, recover after process death and switch back without a computer. On restricted firmware, canceling or declining the switch must leave a working preview.

### v0.5 · Sandwalk shortcuts

- [ ] Implement the [map and navigation rules](#sandwalk) after v0.2 layout persistence and v0.3 focus and motion controls are stable. Keep the feature optional.
- [ ] Test all 16 direction pairs, held keys, repeated directions, invalid slots, canceled edits, hiding and uninstalling a target, activity recreation and rapid input during launch. Verify exactly one launch per completed valid route and zero in Practice.
- [ ] On a physical remote, assign Music to Right → Up. Reboot, reorder the dock and use Down → Right → Up. Repeat with motion off, then cancel from each level and check focus restoration. Confirm Down from Settings still returns to the dock.
- [ ] Update the README and localized guides with the tested controls and a real capture once the feature ships.

**Pass when** a first-time user can find and edit a route using the visible map, and a returning user can open any assigned app in three presses from the dock without waiting for the trail.

### v1.0 · Daily use and release

- [ ] Sign the v0.5 test build and v1.0 candidate with the same release key. Test an upgrade with a populated dock and saved Sandwalk routes. Verify preferences survive, bad wallpaper data falls back safely and a denied settings action returns focus.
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

## After v1, in order

1. **More library controls.** Add optional discovery of non-TV apps, custom banners and categories. Label apps that may need touch input. Add versioned layout export and restore with a preview of unavailable apps.
2. **Continue Watching.** First test whether a regular third-party launcher can read useful Watch Next entries and open their destinations on each target device. Only ship a shelf where that succeeds. Hide it on denial or empty results, and keep app launch independent of media loading.
3. **Device shortcuts.** Try input switching and network or audio settings one capability at a time. Show only working actions. Evaluate weather and notifications separately because each changes the permissions or privacy assumptions.
