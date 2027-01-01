<div align="center">

# Second Moon

**A free, open-source Android TV and Google TV launcher.**

Your apps follow the curve of a desert horizon. No accounts, ads, autoplay, or sponsored rows.

[![Version](https://img.shields.io/badge/release-v0.10.1-ffcb89?style=for-the-badge&labelColor=1c1410&logo=androidtv&logoColor=ffcb89)](https://secondmoon.pages.dev/)
[![Download](https://img.shields.io/badge/download-APK-e8a769?style=for-the-badge&labelColor=1c1410&logo=android&logoColor=e8a769)](https://secondmoon.pages.dev/SecondMoon.apk)
[![License](https://img.shields.io/badge/license-GPL--3.0-c88a55?style=for-the-badge&labelColor=1c1410)](LICENSE)

![Android TV](https://img.shields.io/badge/Android_TV-8.0+-3ddc84?style=flat-square&logo=androidtv&logoColor=white&labelColor=1c1410)
![Google TV](https://img.shields.io/badge/Google_TV-supported-ffcb89?style=flat-square&logo=googletv&logoColor=white&labelColor=1c1410)
![Kotlin](https://img.shields.io/badge/UI-Kotlin_native-a97bff?style=flat-square&logo=kotlin&logoColor=white&labelColor=1c1410)
![Locales](https://img.shields.io/badge/languages-6_locales-e8a769?style=flat-square&labelColor=1c1410)
![Ads](https://img.shields.io/badge/ads_%26_telemetry-none-6e5a4d?style=flat-square&labelColor=1c1410)

[**⬇ Download APK**](https://secondmoon.pages.dev/SecondMoon.apk) &nbsp;·&nbsp; [**Website**](https://secondmoon.pages.dev/) &nbsp;·&nbsp; [**Screenshots**](#screenshots) &nbsp;·&nbsp; [**Remote controls**](#remote-controls) &nbsp;·&nbsp; [**Build from source**](#build-from-source) &nbsp;·&nbsp; [**Device verification**](docs/verification-v0.9.md)

<sub>Website: [English](https://secondmoon.pages.dev/) · [Français](https://secondmoon.pages.dev/fr/) · [Español](https://secondmoon.pages.dev/es/) · [Deutsch](https://secondmoon.pages.dev/de/) · [Italiano](https://secondmoon.pages.dev/it/) · [Nederlands](https://secondmoon.pages.dev/nl/)</sub>

<br />

<img src="docs/screenshots/home-tv.webp" alt="Second Moon Home screen with the live Eclipse landscape and Orbit dock" width="100%" />

</div>

## Screenshots

<table>
  <tr>
    <td width="50%"><img src="docs/screenshots/home-apps-tv.webp" alt="Home apps picker" /><br /><sub><b>Home apps</b> — pick and reorder up to ten favorites with a live preview</sub></td>
    <td width="50%"><img src="docs/screenshots/recent-tv.webp" alt="Recent apps and library filters" /><br /><sub><b>Recent & library</b> — quick filters, folders, search, and D-pad sorting</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/screenshots/preview-blue-hour.webp" alt="Blue Hour scene preview" /><br /><sub><b>Blue Hour</b> — live crescent ridge preview before applying</sub></td>
    <td width="50%"><img src="docs/screenshots/preview-solar-storm.webp" alt="Solar Storm scene preview" /><br /><sub><b>Solar Storm</b> — warm banded sun over desert dunes</sub></td>
  </tr>
  <tr>
    <td width="50%"><img src="docs/screenshots/preview-midnight.webp" alt="Midnight scene preview" /><br /><sub><b>Midnight</b> — ringed moon under deep indigo skies</sub></td>
    <td width="50%"><img src="docs/screenshots/preview-dawn.webp" alt="Dawn scene preview" /><br /><sub><b>Dawn</b> — soft horizon glow and drifting dunes</sub></td>
  </tr>
</table>

## Set up your Home screen

The first time you open the dock from your TV’s app list, you can choose **Set as default Home** or **Not now**. Android asks you to confirm on supported TVs. You can return to **Settings → Default Home** later.

**Choose your apps.** Press **Up → OK** on the dock to open **Home apps**, also available in **All apps**. The first row starts with up to five apps in alphabetical order. Press OK to remove or add an app. The numbers show the order on Home. To start over, choose **Clear** and pick up to ten apps in order. Press **Right → Save** to apply or **Back** to cancel. All apps stays available even if you clear the row.

**Make a Sandwalk shortcut.** Press **Down** from the dock and choose an app. Press two arrows, for example **↑** then **→**, and choose **Save and enable**. Practice lets you try those two keys without opening the app. To launch it from Home, press **↓**, release it, then press **↑ →**. The first Down opens the map. Press OK on the map to edit shortcuts, or use **Settings → Second Moon settings → Sandwalk shortcuts**.

## Remote controls

Start with an app selected on Home. The top strip shows **Search**, **Recent**, **Home apps** and **Settings**. The clock and date use your TV’s locale.

| To do this | Press |
| --- | --- |
| Browse the Orbit dock | **Left / Right**. With five or more tiles including All apps, the selected app stays centered. Hold to stop at the end, then tap once to wrap. Smaller collections stay in order. |
| Open an app | **OK**. Back from the app returns to your selection. |
| Edit favorites | **Up → OK**. If the dock fills up when pinning, you can add a space up to ten or replace a named favorite. |
| Reopen a recent app | **Up → Left → OK**. The newest app is selected first. |
| Search installed apps | **Up → Left → Left → OK**. Use the TV keyboard, then Search or Down to focus results. A Search key works when the TV passes it to Second Moon. |
| Open Control Center | **Up → Right → OK**. See [device controls](docs/control-center.md). |
| Return from the top strip | **Down** or **Back** returns to the selected app. |
| Set up or use Sandwalk | **Down** from the dock. A favorite with a shortcut shows its two arrows below the title when labels are on. |
| Open app options | Hold **OK** or press **Menu** on a tile. With a basic remote, open **All apps**, go up to **App actions…**, press OK, select an app and press OK again. |
| Browse a long library | Use the arrows, or **Channel +/−** or **Page Up/Down** to jump by a screen. Up from the top row reaches the filters. |
| Cancel or return | **Back** cancels a move or action selection, closes search or returns from a category. From the main dock it exits preview or stays on Home when set as the default. |

**Recent** shows apps launched successfully through Second Moon, newest first. **New installs** orders visible apps by installation time. Clear the local history in **Settings → Second Moon settings → Manage apps → Clear launch history**. Hidden apps stay out of these lists, and locked apps still require a PIN. Select **Sort** to choose an order for All apps or a folder. Moving an app sets manual order.

**Missing an app?** Try **Settings → Second Moon settings → Refresh apps**. To include phone apps without a TV entry, enable sideloaded apps in **Manage apps**. Some need a pointer. The **All apps** tile always remains available.

## Personalize and recover

- **Appearance** controls scenes, local wallpapers, rotation, day and night themes, dimming, glass opacity, the focus ring and labels. Use Up/Down in the preview list for themes and saved photos. OK applies the highlighted option, Back cancels. New images are previewed before import. Choose **Wallpaper rotation → Random on every opening** to shuffle the five scenes or your selected local image collection without immediate repeats. Turning rotation off restores your saved scene or day/night schedule. Turn off motion for instant focus changes and a still background.
- **Privacy** protects individual apps, layout changes and settings with a PIN. Local backup and restore includes a preview of missing apps or images and excludes PIN credentials.
- **OLED idle** fades the interface and restores focus on wake. Android still controls sleep and Ambient Mode.
- **Default Home** and [recovery](docs/default-home-and-recovery.md) let you return to your original launcher. Switch back before uninstalling Second Moon.

The TV interface and website support English, French, Spanish, German, Italian and Dutch.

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
| `MainActivity.kt`, `DockController.kt`, `OrbitDock.kt` | Activity lifecycle, focus coordination, dock rendering, and shared launch boundary |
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

To change the five animated landscapes, start with `DesertScene.kt`. Keep app identity and launch targets independent of the selected artwork. To change discovery, work in `AppCatalog.kt` and preserve component identity when labels collide. Keep disk, network, and package queries off the input path.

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

The test installs three disposable TV apps and Second Moon, dismisses the welcome prompt, cancels a Home edit, opens Sandwalk setup, checks D-pad launch, Recent ordering and return focus, removes the selected fixture, and verifies stock Home. Set `SECOND_MOON_TV_SCREENSHOTS` to an output directory to capture the dock, picker and Recent. Discard the emulator after testing. For the offline variant, remove the Internet permission in a temporary source copy before building.

### Verify with a remote

1. Cold-start the app on a TV image. Move through the dock, open the grid, close it, and launch a TV app.
2. Return and verify that the same banner is selected. Try rapid direction changes and a short last row.
3. Disable motion, leave the app, and reopen it. The background should remain still. Re-enable motion and verify that the sand moves.
4. Test **Sandwalk** routes, **Control Center** device shortcuts, **PIN locks**, **Backup/Restore**, and **OLED idle** wake behavior.
5. Disconnect the network. The catalog should still open. Test a failed manual update check and retry.
6. Repeat the remote checks on an older TV, a low-memory stick and a Google TV device. Review [the verification record](docs/verification-v0.9.md) before marking a release ready.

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

For `v1.0.0`, complete physical hardware verification, test a release-key upgrade from `v0.9.0`, update preview copy across all six locales, verify version codes, and back up the signing key securely. Production deployment is a separate explicit action. Never commit signing material or credentials.

## Contributing

Include the TV model or emulator image, Android version, remote sequence, expected result, and observed behavior when reporting a problem. Keep screenshots free of account information.

Second Moon takes inspiration from [L2TvLauncher](https://github.com/LeanBitLab/L2TvLauncher) and [altvOS](https://github.com/glukhsergey/altvOS). The Android build and update flow adapt the author’s earlier OpenBunny project. The five landscapes and their motion are rendered on the device.

[GNU General Public License v3.0](LICENSE)
