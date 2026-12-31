# Second Moon for Android TV

A free, open-source Android TV and Google TV app launcher with an animated desert wallpaper, a glass dock and D-pad navigation. Built in native Kotlin for the biggest screen in the house.

**Development preview · Android TV 8.0+ · GPL-3.0**

[Build from source](#build-from-source) · [Remote controls](#remote-controls) · [Developer guide](#developer-guide) · [Roadmap](plan.md)

![Second Moon running on an Android TV emulator. The Settings banner has an amber focus ring beneath an eclipse over sand dunes.](download/secondmoon.webp)

## Can I download an APK?

Public preview releases are enabled starting at **v0.9.0** via explicit release publishing. Earlier 0.x builds remain for local testing. Second Moon opens from the existing Android TV app list and can optionally be set as Default Home where Android supports it, with a safe recovery screen built in.

## What the preview does

- **Launch TV apps.** Browse a scrolling row of installed TV apps or open the full grid. Second Moon reads Android’s app catalog, using the app banner, icon or name as available.
- **See where you are.** The selected app has a larger tile, amber outline and a text label. Its position is restored when you return from another app during the same session.
- **Keep the landscape visible.** A thin translucent dock samples the colors behind it. The scene layers shifting highlights, dust and wind over a bundled desert panorama. It needs no video stream.
- **Turn motion off.** Select **Settings → Turn off motion**. The choice persists between launches. Animation pauses when you leave the app.
- **Stay independent of a feed.** There are no sponsored rows, autoplay previews, accounts, analytics SDKs or recommendations. The catalog works without a connection.

The preview uses alphabetical order. Pinning favorites, hiding apps, choosing another wallpaper and replacing the default Home app are future milestones. The planned [Sandwalk](plan.md#sandwalk) shortcuts will let you open up to 16 apps using two directional choices from a map. See [the implementation plan](plan.md) for the acceptance tests.

## Remote controls

| Key | Action |
| --- | --- |
| Left / Right | Move along the dock or between top controls |
| Up | Reach **All apps** and **Settings** from the dock |
| Down | Return from the top controls to the selected dock app |
| OK | Open an app, a grid or a settings action |
| Back | Close a panel or leave the preview |

**Missing an app?** Choose **Settings → Refresh apps**. Second Moon lists activities that declare Android TV support. Sideloaded phone apps without a TV entry may be missing even if Android lists them under system settings.

**Need the device settings?** Choose **Settings → Android TV settings**. To remove the preview, use the device’s Apps menu, select Second Moon and choose Uninstall.

## Build from source

Use JDK 21, a Kotlin/JVM compiler, Android SDK Platform 36, Build Tools 36.0.0, Platform Tools, Bash, ZIP and OpenSSL. Go 1.22+ is used for the static site generator and host smoke test. Set `ANDROID_HOME` to the SDK root. Set `KOTLINC` if the Kotlin compiler script is outside your PATH. The build also recognizes Android Studio’s bundled compiler on macOS.

```sh
./scripts/build-android.sh
adb install -r dist/SecondMoon-dev.apk
adb shell am start -W -n app.secondmoon.tv/.MainActivity
```

The build compiles Android resources, compiles Kotlin with warnings as errors, shrinks the result with R8 and verifies APK alignment and signing. It generates an ignored development key under `.build/dev-key/`. Keep that key to install subsequent development builds over the same package.

Use an Android TV emulator or a dedicated test device. A development APK and an official APK use different signing certificates for the same package. Android rejects cross-key upgrades. Uninstalling an existing build deletes its settings.

## Developer guide

The application lives in [Android/src/app/secondmoon/tv](Android/src/app/secondmoon/tv). It uses the Android SDK and Kotlin standard library. The website and host test tools are written in Go.

| Component | Responsibility |
| --- | --- |
| `MainActivity.kt` | Activity lifecycle, dock, grid, settings, focus and launch actions |
| `AppCatalog.kt` | TV activity queries, component identity, localized sorting and bounded artwork cache |
| `DesertScene.kt` | Native Canvas drawing for sand, light and atmospheric effects |
| `Glass.kt` | Tile rendering, focus rings, captions and glass controls |
| `AppUpdater.kt` | Background update checks, cached downloads, verification and Android installer handoff |

To change the theme, start with the bundled panorama and `DesertScene`. Keep app identity and launch targets independent of the selected artwork. To change discovery, work in `AppCatalog` and preserve component identity when labels collide. Keep disk, network and package queries off the input path.

### Automated TV smoke test

The Android TV workflow builds a development APK, checks all localized pages and rebuilds without Internet permission for the emulator. It uses no release credentials and publishes no APK. To repeat the launch tests locally, set `ANDROID_HOME` and `ANDROID_SERIAL` for a fresh, fully booted Android TV emulator with the stock Home screen visible.

```sh
./scripts/build-android.sh
go run ./scripts/test-tv
```

The test installs three disposable TV apps and Second Moon, checks D-pad launch and return focus, removes the selected fixture and verifies stock Home. Discard the emulator after testing. For the offline variant, remove the Internet permission in a temporary source copy before building.

### Verify with a remote

1. Cold-start the app on a TV image. Move through the dock, open the grid, close it and launch a TV app.
2. Return and verify that the same banner is selected. Try rapid direction changes and a short last row.
3. Disable motion, leave the app and reopen it. The background should remain still. Re-enable motion and verify that the sand moves.
4. Disconnect the network. The catalog should still open. Test a failed manual update check and retry.
5. Exercise the [device matrix](plan.md#verification) before marking a milestone complete.

### Startup updates and privacy

Every activity start schedules a background check of the HTTPS release manifest. An unavailable feed leaves the launcher usable. The public feed is intentionally unavailable during 0.x development.

A newer version downloads to private cache. Before opening the installer, Second Moon checks the file size, SHA-256 digest, package name, version and signing certificate against the running app. A completed download changes **Settings** to **Update available**. Choose **Install** and confirm in Android. The first update may require allowing installs from Second Moon. A manual check is available in Settings.

The app uses Internet access for the update service and requests package installation for upgrades. The installed app list stays on the TV. The hosting provider receives ordinary network requests, including the client IP address. No accessibility service, usage access or device administrator privileges are required.

### Local website preview

The download guide and Android TV interface both support English, French, Spanish, German, Italian and Dutch. Each page contains installation steps, remote help, the privacy summary, developer notes and release metadata. Language links, canonical URLs, a sitemap, structured data and a plain-text project summary are generated from the same sources.

```sh
./scripts/build-android.sh
go run ./scripts/site .build/local-site dist/SecondMoon-dev.apk
go run ./scripts/site --serve 127.0.0.1:8080 .build/local-site
```

Open [the local preview](http://127.0.0.1:8080/). Edit the translations in `download/locales/` and regenerate. Production URLs in metadata point to the reserved domain. Keep test builds local.

### Release policy

The release owner can run `./scripts/publish-release.sh --prepare` with the private signing key to stage a signed build locally. Public releases are allowed starting at `v0.9.0` via explicit `./scripts/publish-release.sh --publish`; earlier 0.x versions are rejected. Building and pushing source code cannot deploy a release.

For v1.0.0, complete the [release checklist](plan.md), update all preview copy, verify version codes and back up the signing key securely. Production deployment is a separate explicit action. Never commit signing material or credentials.

## Contributing

Start with an open task in [plan.md](plan.md). Include the TV model or emulator image, Android version, remote sequence, expected result and observed behavior when reporting a problem. Keep screenshots free of account information.

Second Moon takes inspiration from [L2TvLauncher](https://github.com/LeanBitLab/L2TvLauncher) and [altvOS](https://github.com/glukhsergey/altvOS). The Android build and update flow adapt the author’s earlier OpenBunny project. The desert panorama was AI-generated for this project. The motion is rendered on the device.

[GNU General Public License v3.0](LICENSE)
