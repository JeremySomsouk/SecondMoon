# Second Moon for Android TV

A free, open-source Android TV and Google TV app launcher with an animated desert wallpaper, a glass dock and D-pad navigation. Built in native Kotlin for the biggest screen in the house.

**v0.9.0 public preview · Android TV 8.0+ · GPL-3.0**

[Build from source](#build-from-source) · [Remote controls](#remote-controls) · [Developer guide](#developer-guide) · [Roadmap](plan.md) · [v0.9 verification](docs/verification-v0.9.md)

![Second Moon running on an Android TV emulator. The Settings banner has an amber focus ring beneath an eclipse over sand dunes.](download/secondmoon.webp)

## Can I download an APK?

Public preview releases are enabled starting at **v0.9.0** via explicit release publishing (`./scripts/publish-release.sh --publish`). Earlier 0.x builds remain for local testing. Second Moon opens from the existing Android TV app list and can optionally be set as Default Home where Android supports it, with a built-in safe recovery screen.

## What v0.9.0 includes

- **App library & glass dock (v0.1–v0.2).** Browse pinned favorites in a translucent dock or open the full **All apps** grid. Organize apps into folders, search locally, filter by recently installed or Games, optionally discover sideloaded non-TV apps, sort manually or by name/recent/most-used, customize names and artwork, hide or restore apps, and adjust dock capacity and grid density.
- **Privacy locks (v0.3).** Protect individual apps, layout edits, or sensitive launcher settings with a local PIN. Visibility and lock checks run at a shared launch boundary across the dock, grid, folders, search, recents, and Sandwalk. PIN hashes stay on the device and are excluded from logs and backups.
- **Animated desert, glass & themes (v0.4).** Native Android Canvas drawing layers shifting highlights, dust, haze, and wind over a bundled desert panorama with no video stream. Customize local wallpapers, rotation, day/night variants, dimming, glass opacity, accent color, focus intensity, optional label hiding, and reduced/motion-free mode (**Settings → Turn off motion**).
- **Control Center & device shortcuts (v0.5).** Open a compact right-side panel from the top controls for launcher settings, system settings, update status, startup destination, and auto-detected device shortcuts (Wi-Fi, Ethernet, Bluetooth accessories, audio output, display settings, HDMI inputs, sleep timer, screensaver, and Do Not Disturb). Unsupported actions stay hidden. See [docs/control-center.md](docs/control-center.md).
- **Default Home & safe recovery (v0.6).** Optionally set Second Moon as Default Home via Android’s Home role (API 29+) or Home settings fallback while keeping the standalone TV app entry. After repeated interrupted startups, a minimal recovery screen lets you open system settings, restore the original launcher, reset appearance, or roll back to the last working configuration. See [docs/default-home-and-recovery.md](docs/default-home-and-recovery.md).
- **Sandwalk shortcuts (v0.7).** Press **Down** from the dock (when enabled) to open a 2-step directional shortcut map for up to 16 apps, independent of dock order. Includes Practice mode, reduced-motion support, and shared PIN enforcement.
- **Backups, 6 languages & accessibility (v0.8).** Export and restore versioned local JSON backups with a pre-apply preview for missing apps or images while preserving existing locks. The Android UI and site support English, French, Spanish, German, Italian, and Dutch, with RTL support, screen-reader labels, and full D-pad-only operation without touch, Menu keys, or long presses.
- **OLED idle mode & resilience (v0.9).** Optional idle scene that fades the clock, dock, and focus indicators while respecting Android Ambient Mode and sleep settings. Rendering pauses when obscured or asleep, and waking restores the previous focus without launching the selected app. Verified with 815 JVM test assertions and Android 14 TV emulator benchmarks in [docs/verification-v0.9.md](docs/verification-v0.9.md); physical TV sign-off remains before `v1.0.0`.
- **Stay independent of a feed.** There are no sponsored rows, autoplay previews, accounts, analytics SDKs, or recommendations. The catalog works offline.

## Set up your Home screen

The first time you open the dock from your TV’s app list, you can choose **Set as default Home** or **Not now**. Android asks you to confirm on supported TVs. You can return to **Settings → Default Home** later.

**Choose your apps.** Press **Up → OK** on the dock to open **Home apps**, also available in **All apps**. The first row starts with up to five apps in alphabetical order. Press OK to remove or add an app. The numbers show the order on Home. To start over, choose **Clear** and pick up to ten apps in order. Press **Right → Save** to apply or **Back** to cancel. All apps stays available even if you clear the row.

**Make a Sandwalk shortcut.** Press **Down** from the dock and choose an app. Press two arrows, for example **↑** then **→**, and choose **Save and enable**. Practice lets you try those two keys without opening the app. To launch it from Home, press **↓**, release it, then press **↑ →**. The first Down opens the map. Press OK on the map to edit shortcuts, or use **Settings → Second Moon settings → Sandwalk shortcuts**.

## Remote controls

| Key | Action |
| --- | --- |
| Left / Right | Move along the dock, grid, folders, or top controls |
| Up | Reach **Home apps** from the dock, then move right for **Settings**. From the top grid row, return to filters |
| Down | Set up or open **Sandwalk** from the dock, or return from top controls to the selected dock tile |
| OK | Launch an app, expand **All apps**, open a folder, or activate a control |
| Hold OK | Open app actions (pin, move, folder, rename, artwork, hide, lock, Sandwalk, app info, uninstall). Also available via **Settings → Manage apps** for remotes without reliable long press |
| Back | Cancel an edit, close the current panel or Sandwalk map, collapse the grid, or exit preview (stays on Home when serving as Default Home) |

**Missing an app?** Choose **Settings → Refresh apps**. By default, Second Moon lists activities that declare Android TV support; you can enable optional sideloaded app discovery in Settings for phone apps without a TV entry.

**Need device settings or want to uninstall?** Open **Control Center** or **Settings → Android TV settings**. If Second Moon is set as Default Home, restore the original launcher first (see [docs/default-home-and-recovery.md](docs/default-home-and-recovery.md)), then use the device’s Apps menu to uninstall Second Moon.

## Build from source

Use JDK 21+, a Kotlin/JVM compiler (2.2+), Android SDK Platform 36, Build Tools 36.0.0, Platform Tools, Bash, ZIP, and OpenSSL. Go 1.22+ is used for the static site generator and host smoke test. Set `ANDROID_HOME` to the SDK root. Set `KOTLINC` if the Kotlin compiler script is outside your PATH. The build also recognizes Android Studio’s bundled compiler on macOS.

```sh
./scripts/build-android.sh
./scripts/test-android.sh
adb install -r dist/SecondMoon-dev.apk
adb shell am start -W -n app.secondmoon.tv/.MainActivity
```

The build compiles Android resources, compiles Kotlin with warnings as errors, shrinks the result with R8, and verifies APK alignment and signing. It generates an ignored development key under `.build/dev-key/`. Keep that key to install subsequent development builds over the same package.

Use an Android TV emulator or a dedicated test device. A development APK and an official APK use different signing certificates for the same package. Android rejects cross-key upgrades. Uninstalling an existing build deletes its settings.

## Developer guide

The application lives in [Android/src/app/secondmoon/tv](Android/src/app/secondmoon/tv) with host JVM tests in [Android/test](Android/test). It uses the Android SDK and Kotlin standard library with no external UI framework. The website and host test tools are written in Go.

| Component | Responsibility |
| --- | --- |
| `MainActivity.kt`, `DockController.kt` | Activity lifecycle, focus coordination, dock rendering, and shared launch boundary |
| `AppCatalog.kt`, `CatalogModel.kt`, `BitmapDecoder.kt` | TV and sideloaded activity queries, component identity, localized sorting, and bounded artwork cache |
| `LayoutState.kt`, `LibraryOverlay.kt`, `AppActions.kt` | Ordered pins, folders, search, sorting, hiding, overrides, and atomic persistence (`AtomicFileStore.kt`) |
| `PrivacyModel.kt`, `PinDialog.kt`, `PinHasher.kt` | App, layout, and settings PIN locks with salted hashing and retry limits |
| `DesertScene.kt`, `Glass.kt`, `Appearance*.kt` | Native Canvas desert scene, glass tiles, focus rings, wallpapers, day/night themes, and motion settings |
| `ControlCenterPanel.kt`, `ControlCenterModel.kt`, `DeviceCapabilities.kt` | Right-side Control Center, capability probing, system panel shortcuts, and startup destination |
| `HomeRoleHelper.kt`, `RecoveryActivity.kt`, `RecoveryModel.kt` | Default Home role/fallback integration and minimal crash-loop recovery screen |
| `SandwalkModel.kt`, `SandwalkOverlay.kt` | Pure-Kotlin 16-route directional shortcut map, Practice mode, and overlay rendering |
| `BackupModel.kt`, `BackupCodec.kt`, `BackupManager.kt` | Versioned JSON export, pre-import validation/preview, and atomic restore |
| `IdleModel.kt`, `IdleController.kt` | OLED idle fade state machine, render pausing, and safe wake without launching |
| `AppUpdater.kt` | Background update checks, cached downloads, signature/digest verification, and Android installer handoff |

To change the theme, start with the bundled panorama and `DesertScene.kt`. Keep app identity and launch targets independent of the selected artwork. To change discovery, work in `AppCatalog.kt` and preserve component identity when labels collide. Keep disk, network, and package queries off the input path.

### Automated tests and TV smoke test

Run the host verification suite locally:

```sh
./scripts/test-android.sh
go test ./...
shellcheck scripts/*.sh
```

The Android TV workflow builds a development APK, checks all localized pages, and rebuilds without Internet permission for the emulator. It uses no release credentials and publishes no APK. To repeat the emulator launch tests locally, set `ANDROID_HOME` and `ANDROID_SERIAL` for a fresh, fully booted Android TV emulator with the stock Home screen visible:

```sh
./scripts/build-android.sh
go run ./scripts/test-tv
```

The test installs three disposable TV apps and Second Moon, dismisses the welcome prompt, cancels a Home edit, opens Sandwalk setup, checks D-pad launch and return focus, removes the selected fixture, and verifies stock Home. Discard the emulator after testing. For the offline variant, remove the Internet permission in a temporary source copy before building.

### Verify with a remote

1. Cold-start the app on a TV image. Move through the dock, open the grid, close it, and launch a TV app.
2. Return and verify that the same banner is selected. Try rapid direction changes and a short last row.
3. Disable motion, leave the app, and reopen it. The background should remain still. Re-enable motion and verify that the sand moves.
4. Test **Sandwalk** routes, **Control Center** device shortcuts, **PIN locks**, **Backup/Restore**, and **OLED idle** wake behavior.
5. Disconnect the network. The catalog should still open. Test a failed manual update check and retry.
6. Exercise the [device matrix](plan.md#verification) and review [docs/verification-v0.9.md](docs/verification-v0.9.md) before marking a release ready.

### Startup updates and privacy

Every activity start schedules a background check of the HTTPS release manifest. An unavailable feed leaves the launcher usable.

A newer version downloads to private cache. Before opening the installer, Second Moon checks the file size, SHA-256 digest, package name, version, and signing certificate against the running app. A completed download changes **Settings** to **Update available**. Choose **Install** and confirm in Android. The first update may require allowing installs from Second Moon. A manual check is available in Settings.

The app uses Internet access for the update service and requests package installation for upgrades. The installed app list, backups, and PIN hashes stay on the TV. The hosting provider receives ordinary network requests, including the client IP address. No accessibility service, usage access, or device administrator privileges are required.

### Local website preview

The download guide and Android TV interface both support English, French, Spanish, German, Italian, and Dutch. Each page contains installation steps, remote help, the privacy summary, developer notes, and release metadata. Language links, canonical URLs, a sitemap, structured data, and a plain-text project summary are generated from the same sources.

```sh
./scripts/build-android.sh
go run ./scripts/site .build/local-site dist/SecondMoon-dev.apk
go run ./scripts/site --serve 127.0.0.1:8080 .build/local-site
```

Open [the local preview](http://127.0.0.1:8080/). Edit the translations in `download/locales/` and regenerate. Production URLs in metadata point to the reserved domain. Keep test builds local.

### Release policy

The release owner can run `./scripts/publish-release.sh --prepare` with the private signing key to stage a signed build locally. Public releases are allowed starting at `v0.9.0` via explicit `./scripts/publish-release.sh --publish`; earlier 0.x versions are rejected. Building and pushing source code cannot deploy a release.

For `v1.0.0`, complete the physical hardware verification and [release checklist](plan.md), test a release-key upgrade from `v0.9.0`, update preview copy across all six locales, verify version codes, and back up the signing key securely. Production deployment is a separate explicit action. Never commit signing material or credentials.

## Contributing

Start with an open task in [plan.md](plan.md). Include the TV model or emulator image, Android version, remote sequence, expected result, and observed behavior when reporting a problem. Keep screenshots free of account information.

Second Moon takes inspiration from [L2TvLauncher](https://github.com/LeanBitLab/L2TvLauncher) and [altvOS](https://github.com/glukhsergey/altvOS). The Android build and update flow adapt the author’s earlier OpenBunny project. The desert panorama was AI-generated for this project. The motion is rendered on the device.

[GNU General Public License v3.0](LICENSE)
