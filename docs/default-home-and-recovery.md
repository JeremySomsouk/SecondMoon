# Default Home and Recovery (v0.6)

Second Moon can run as a standalone TV preview or as your device’s default Home launcher. It uses only Android’s standard Home role and settings screens — it never disables your vendor launcher and never registers an accessibility service to intercept the Home button.

## Selecting Second Moon as Default Home

The first standalone dock launch offers Home setup once. **Not now** or **Back** keeps the current launcher. Launching via a Home intent, resuming, restoring an activity, or starting directly in another app or the library skips the offer. Settings PIN protection still applies.

To make a change later, open **Control Center → Default Home** (or **Second Moon settings → Default Home**).

- **Android 10+ (API 29+) with `RoleManager.ROLE_HOME` available:** Second Moon launches the system Home role chooser when you request it. Accepting sets Second Moon as your Home app. Declining or canceling keeps your existing launcher and leaves Second Moon in standalone preview mode without prompting again automatically.
- **Android 8–9 (API 26–28) or devices without `ROLE_HOME`:** Second Moon opens the system **Home app** or **Default apps** settings screen when resolvable.
- **Restricted firmware without a Home role or Home settings screen:** Second Moon explains the limitation and stays usable as a standalone TV app opened from the stock launcher.

Second Moon keeps its `LEANBACK_LAUNCHER` entry separate from its `HOME` (`MAIN` + `HOME` + `DEFAULT`) intent filter, and uses `singleTask` launch mode. When Android sends a new Home intent to the running launcher, Second Moon closes the grid, Control Center or Sandwalk, cancels unfinished moves and returns to the dock. It does not replay the startup destination.

## Restoring the Original Launcher

You can switch back at any time without a computer:

1. **From Control Center:** Open **Control Center → Default Home** and select your TV’s original Home app.
2. **From Recovery Mode:** Select **Choose original Home app** or **Open Android TV settings**.
3. **From Android TV Settings:** Go to **Settings → Apps → Default apps → Home app** (wording varies by manufacturer) and choose the built-in launcher.
4. **By uninstalling:** Removing Second Moon automatically restores the original launcher.

Even if app discovery fails or your catalog is empty, the **All apps** tile remains focusable and pressing **Up → Right** reaches **Settings → Control Center → Android TV settings**.

## Safe Recovery Mode

Second Moon tracks startup health in `recovery.json` and keeps a last-known-good snapshot of `appearance.json`, `startup.json`, and `layout.json` under `files/lkg/`. It **never** snapshots, reads, or modifies `privacy.json` (your PIN and lock rules).

If Second Moon crashes or is interrupted before finishing startup **3 times within 2 minutes**, the next launch opens the minimal **RecoveryActivity** instead of the main launcher. The recovery screen uses no wallpaper, no desert scene, no catalog queries, no updater, and no animations.

Available actions:

- **Try starting Second Moon** — Clears the recovery flag and restarts the launcher normally.
- **Rollback to last working configuration** — Restores appearance and startup settings from the last-known-good snapshot (or safe static defaults if none exists). Preserves your current `layout.json` when it is valid, recovering from the snapshot only if the current file is damaged. PIN locks and privacy rules are untouched.
- **Reset appearance to defaults** — Switches back to the bundled desert scene with motion disabled. App organization, folders, startup destination, and PIN locks are preserved.
- **Choose original Home app** — Opens Home/default-apps settings (or Android TV settings / manual guidance if unavailable).
- **Open Android TV settings** — Opens system settings directly.

Pressing **Back** inside RecoveryActivity stays on the recovery screen when Second Moon is serving as default Home so you are never stranded.

## Tested Devices

| Device / Emulator | OS | Home Selection | Restore Original | Recovery Mode | Notes |
| --- | --- | --- | --- | --- | --- |
| Android TV 1080p emulator (`tv_1080p`, `android-34/android-tv`) | Android 14 (API 34) | Verified `ROLE_HOME` prompt (decline keeps Preview; accept grants `android.app.role.HOME` to `app.secondmoon.tv`) | Verified via **Control Center → Default Home** (`DefaultAppActivity`) restoring `com.google.android.tvlauncher` | Verified: 3 interrupted starts open `RecoveryActivity`; Back stays on screen; rollback and appearance reset both restart `MainActivity` cleanly | Stock `com.google.android.tvlauncher/.MainActivity` declares `android:priority="2"` on its `HOME` filter, so `PackageManager.resolveActivity` and `KEYCODE_HOME` still target `com.google.android.tvlauncher` while it remains enabled. Second Moon never disables the vendor launcher. Repeated `HOME` intents delivered to Second Moon's Home task keep a single activity instance and preserve dock focus. |
