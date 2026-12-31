# Control Center

Press **Up → Right → OK** from a Home tile. Up selects Home apps, Right selects Settings, and OK opens Control Center. When an update is ready, the same control reads **Update available**.

## Use the remote

| Key | Result |
| --- | --- |
| Up / Down | Move by one available row. The list stops at both ends. |
| OK | Open the highlighted setting or list. Protected actions ask for your settings PIN. |
| Back from a list | Return to the parent row without choosing anything. |
| Back from the panel | Return to the dock or the library that opened it. |
| Home | When Second Moon receives an Android Home intent, return to the dock. |

**Second Moon settings** contains appearance, app management, Sandwalk, backups, privacy, OLED idle and motion controls. **Android TV settings** opens your device’s settings. To change the launcher for the Home button, use [Default Home](default-home-and-recovery.md).

## Choose where Second Moon starts

**Startup destination** opens the dock, All apps, or a chosen TV app on a fresh start. The choice runs once. Returning from another app, waking the screen, refreshing the catalog or pressing Home again leaves you in control. A missing, hidden or locked target falls back to the dock.

## Device shortcuts

The available rows depend on your TV and firmware. A streaming stick may have no inputs to switch. A row without a status can still open a working settings screen.

| Control | What to expect |
| --- | --- |
| Network | Opens a supported network screen. The panel observes changes while open, without requesting location access. |
| Sound and accessories | Opens the system audio or Bluetooth settings exposed by the TV. |
| Inputs | Lists visible pass-through inputs. The launcher checks the input again when selected. |
| Display and screensaver | Opens the corresponding Android settings. Use Appearance for the launcher wallpaper. |
| Sleep timer and Do Not Disturb | Only shown when the TV exposes a matching settings activity. |
| Updates | Check the release feed. Android asks for approval before installation. |

## Checks for maintainers

Run the [automated checks](../README.md#automated-tests-and-tv-smoke-test). On hardware, open a system panel and return, disconnect a focused input, and change network state while navigating. Verify the panel restores the same row or its nearest available neighbor. Check cancellation while a PIN is pending and verify that an interrupted request never launches on return.
