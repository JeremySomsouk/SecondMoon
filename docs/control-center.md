# Second Moon v0.5 · Control Center

**Goal** — From a focused app, reach the TV’s most common controls, change one thing and return to the same tile. Keep the dock visible behind a compact right-side panel. This milestone stays private under the [release policy](../plan.md#release-policy).

## First working increment

Use the existing Settings entry as the single entry point. Press **Up → OK** from the dock. Focus the first available shortcut. One more OK opens its system screen. Back from that screen returns to the same shortcut. Back again restores the originating tile and scroll position. Ship this path locally with Network and the existing launcher actions before adding input switching or startup preferences.

Example on a TV with three inputs, at the standard text size

```text
                         Control Center    8:42 PM
                         ─────────────────────────
                       ▸ Network         Ethernet
                         Sound              TV
                         Accessories
                         Inputs             HDMI 2
                         Display
                         Sleep timer
                         ─────────────────────────
                         Second Moon settings
                         Android TV settings
```

Show values only when observed. This example does not imply the TV provides an active-input or audio-route signal. On a streaming stick, omit unsupported rows without leaving gaps. On a device with no optional controls, keep launcher settings and a working route to system settings where available.

## Remote and visual behavior

| Surface | Action | Result |
| --- | --- | --- |
| Dock or top of grid | Up | Focus the entry using the existing navigation path. Preserve the source surface and component. |
| Entry | Down / OK | Down returns to the source. OK opens the panel once. Preserve Sandwalk’s future Down binding in the dock. |
| Panel | Up / Down | Move by one available row, scroll as needed and stop at either end. Keep focus inside. |
| Row | OK | Invoke one authorized action. A held key cannot open two screens or accept a PIN prompt. |
| Input list or child panel | Back | Return to the exact parent row. Do not commit an unfinished choice. |
| PIN prompt | Back or failed verification | Cancel or retry under the existing lockout policy. Execute no action. |
| External settings | Return | Recheck capability and restore the row or its nearest surviving neighbor. Never reopen the external screen on resume. |
| Panel | Back | Dismiss and restore the opener’s source. Fall back to the nearest visible app, then All apps. |
| Any surface | Home, background during authorization or process death | Clear pending authorization and launch requests. Never replay a key, PIN or destructive action. |

- Reuse the v0.4 glass, contrast and focus styles. Constrain the panel to roughly one third of the safe width at 1080p. Let larger text widen or scroll the content. Use a solid fallback on low-end hardware.
- Show a short title, optional value and visible focus cue per row. Announce both title and value. Keep long translations readable. Respect RTL navigation, reduced motion and system animation settings. No live blur, wallpaper reload or network request on open.
- Open with cached rows and refresh in place. Do not move focus when network state changes. When the current action disappears, move focus deliberately and announce the change. Route taps and remote input through the same actions.
- Preserve the existing update indicator in the header. Open the panel with Updates reachable even while checking. Never auto-install or auto-open the installer simply because the panel is shown.

## Device support

Distinguish whether a control can be opened from whether its current value can be read. An unknown value leaves the row usable without a subtitle. An unsupported action disappears. A denied or failed launch leaves the panel usable and offers a short explanation. Do not infer success from dispatching an intent.

| Action | First implementation | Fallback or limit |
| --- | --- | --- |
| Network | Try system Wi-Fi or network settings. If using network state, declare ACCESS_NETWORK_STATE and observe the default network only while needed. | Distinguish no connection, unvalidated connectivity and unknown. Never request location to show an SSID. |
| Sound and output | Open sound settings. Offer a specific output selector only when exposed. | Label a general settings shortcut “Sound”. Never guess the active device from a list of connected devices. |
| Bluetooth accessories | Open Bluetooth settings if available. | Skip device scanning, pairing permissions and battery polling. |
| Display and screensaver | Resolve display and dream settings separately. | Keep scene customization under Second Moon settings. Allow normal system sleep and Ambient Mode. |
| TV inputs | List visible pass-through inputs, use their system labels and stable IDs, and check a handler for each TV URI. Revalidate on selection. | Hide on sticks with no exposed inputs. Handle removal mid-selection. No vendor-specific commands, guessed ports or automatic switching on reconnect. |
| Sleep timer and Do Not Disturb | Link to a verified system screen where exposed. | Omit otherwise. Do not simulate power-off with a black overlay or request privileged access. |
| Launcher settings | Keep Manage apps, Privacy & locks, motion, appearance, refresh and updates reachable. | Preserve v0.3 authorization checks and v0.4 choices. Keep recovery accessible when the app catalog fails. |
| Android TV settings | Keep the general Android settings action as a fallback. | Handle missing activities and security exceptions without crashing or granting access to locked controls. |

Use [Android settings intents](https://developer.android.com/reference/android/provider/Settings), [network callbacks](https://developer.android.com/develop/connectivity/network-ops/reading-network-state) and [TV input URIs](https://developer.android.com/reference/android/media/tv/TvContract#buildChannelUriForPassthroughInput(java.lang.String)). Keep package visibility queries narrow. Verify actual behavior on hardware before documenting support.

## Implementation boundaries

1. **UI and focus.** Keep MainActivity wiring small. Let a panel controller own open, child, authorizing and external-screen states. Track a stable row ID, source component and scroll anchor. Store no Activity or View in saved state.
2. **Capabilities.** Use a small list of stable action IDs with localized labels, optional observed values and availability. Keep Android resolution and dispatch in one file. Refresh on opening and returning, and subscribe to relevant events only while visible. Ignore late results after dismissal. Avoid a new service or plugin framework.
3. **Privacy.** Apply the existing MANAGE_SETTINGS check to protected shortcuts, including direct routes to device settings and input changes. Preserve stronger checks for changing locks or managing hidden apps. After PIN success recheck the selected target, foreground state and current policy. Never cache an unlocked session across Home or sleep.
4. **Startup choice.** Default to the dock. Offer All apps or a visible TV app as an explicit user choice. Use the existing AppLauncher boundary. Run once per deliberate cold entry, never on refresh, Back, wake, rotation, installer return or a repeated Home intent. Suppress automatic launch during recovery, after cancellation or when the target is missing, hidden or locked. Fall back to the dock. Defer boot integration to v0.6. Persist the component ID and preference only.
5. **Compatibility.** Keep panel preferences ready for v0.8 backups. Reserve no visible placeholders for Sandwalk or Horizons. Their later controls must not change the meaning of existing directional keys.

## Delivery order and verification

| Change | Scope | Pass condition |
| --- | --- | --- |
| 0.5a | Panel shell, existing actions and focus return | Network round trip works from dock and grid. All prior settings remain reachable. No change to app launch or layout state. |
| 0.5b | System actions and observed status | Test supported, missing, denied, offline and stale results. A status refresh never steals focus. |
| 0.5c | Inputs and device-specific controls | A stick shows no invented ports. On a TV, select a real input, return and unplug it while focused. Document unsupported devices. |
| 0.5d | Startup choice and privacy regression tests | A valid target launches once. Locked, removed or hidden targets safely fall back. Repeated Home and Back never create loops. |
| 0.5e | Integration and documentation | Run the checks below. Record the device, firmware, result and any unverified capability in the PR. Update the roadmap only for completed checks. |

**Parallel work** — One owner wires the panel and entry in MainActivity after v0.4 lands. A second contributor can prepare capability resolution and fixtures independently. Agree on action IDs first. The startup owner should reuse the existing launch and privacy model. Do not duplicate the dock, theme settings or PIN dialog.

**Automated checks** — Cover focus fallback, repeated OK, cancellation, stale callbacks, target removal during PIN entry, temporary denial, recreation and exactly-once startup in JVM tests. Extend the emulator smoke test with a panel round trip that does not depend on vendor-specific screens.

```sh
shellcheck scripts/*.sh
./scripts/test-android.sh
./scripts/build-android.sh
# Use a fresh disposable TV emulator for the following command.
python3 scripts/test-tv.py
```

**Device checks** — Use an API 26 TV image, a recent Google TV device, a low-memory stick and an integrated TV with physical inputs where available. Exercise a sleeping Bluetooth remote, large text, screen reader focus, reduced motion, RTL and a bright wallpaper. Repeat open/close 20 times and verify there are no duplicate panels, lingering callbacks or sustained memory growth. Compare first focus and return latency with the same device before the change. Mark missing hardware coverage as unverified.
