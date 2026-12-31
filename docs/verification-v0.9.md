# v0.9 Verification Matrix & Performance Benchmarks

This report records automated JVM checks, APK footprint, and Android 14 TV emulator benchmarks executed against the integrated `origin/muadib` baseline at commit `d9a8d70` (which includes v0.7 Sandwalk, v0.8a/v0.8b backup/restore, 6-language localization and accessibility, and v0.9a OLED idle scene and resilience tests).

All 0.x builds remain **private development builds**. No release tags, GitHub Releases, public APKs, or website deployments were published.

---

## 1. Environment & Build Details

| Property | Value |
| --- | --- |
| Base commit | `d9a8d70` (`origin/muadib`) |
| Package ID / version | `app.secondmoon.tv` · `0.1.0` (`versionCode=1`) |
| SDK targets | `minSdk=26` (Android 8.0), `targetSdk=36` |
| Build toolchain | JDK `25.0.2+10-69` (`javac --release 11`), `kotlinc-jvm 2.2.20` (`-jvm-target 1.8 -Werror`), R8 `--release --min-api 26`, `build-tools;36.0.0`, `platforms;android-36` |
| APK path (untracked) | `dist/SecondMoon-dev.apk` |
| APK size | **`688,779` bytes** (`672.6 KiB` / `0.66 MiB`; `688.8 kB` / `0.69 MB` decimal) |
| APK SHA-256 | `6e1abe8f0d044d2d5844b121d8e26995eccecd6ab75042dba30c93b61d71ef96` |
| Signing | APK Signature Scheme v2 + v3 verified (3072-bit RSA local dev key, `CN=Second Moon Local`) |
| Emulator AVD | `SecondMoon_v09b_Test` (`tv_1080p`, disposable — deleted after run) |
| OS / API / ABI | Android 14 · API 34 · `arm64-v8a` |
| Build fingerprint | `google/sdk_google_atv64_arm64/emu64a:14/UTT1.240131.001.F1/11825476:user/dev-keys` |
| Display | `1920x1080`, `320 dpi` |
| Memory | `MemTotal: 2,025,912 kB` (~2 GB) |
| Renderer | Headless `-gpu swiftshader_indirect` (ANGLE / SwiftShader Vulkan 1.3.0) |
| Installed TV catalog | **4 external apps** (`com.android.tv.settings`, `com.android.vending`, `com.google.android.apps.education.cast2class`, `com.google.android.youtube.tv`; Second Moon itself excluded) |

### APK Payload Breakdown

| Entry | Uncompressed Size (bytes) |
| --- | ---: |
| `classes.dex` | 355,752 |
| `resources.arsc` (6 locales: en, fr, es, de, it, nl) | 163,864 |
| `res/drawable-nodpi-v4/desert.webp` | 150,916 |
| `res/drawable-nodpi-v4/banner.png` | 5,892 |
| `AndroidManifest.xml` | 4,724 |
| `META-INF/SECONDMO.RSA` | 1,526 |
| `res/drawable/icon.xml` | 1,012 |
| `META-INF/SECONDMO.SF` | 714 |
| `META-INF/MANIFEST.MF` | 587 |
| **Total entries (9 files)** | **684,987** |

---

## 2. Cold-Start Latency (10 Measured Runs)

Each run executed:
1. `adb -s emulator-5584 shell am force-stop app.secondmoon.tv` + `sleep 1`
2. `adb -s emulator-5584 shell am start -W -n app.secondmoon.tv/.MainActivity`
3. Dwell `5.5 s` so `RecoveryLogic.HEALTHY_UPTIME_MS` (`4,000 ms`) clears the pending-start marker cleanly, verifying `mCurrentFocus` remained on `app.secondmoon.tv/.MainActivity` on every run.

| Run | Status | LaunchState | `TotalTime` (ms) | `WaitTime` (ms) | Verified Focus Window |
| ---: | --- | --- | ---: | ---: | --- |
| 1 | ok | `COLD` | 194 | 203 | `app.secondmoon.tv/.MainActivity` |
| 2 | ok | `COLD` | 299 | 318 | `app.secondmoon.tv/.MainActivity` |
| 3 | ok | `COLD` | 202 | 209 | `app.secondmoon.tv/.MainActivity` |
| 4 | ok | `COLD` | 207 | 216 | `app.secondmoon.tv/.MainActivity` |
| 5 | ok | `COLD` | 248 | 257 | `app.secondmoon.tv/.MainActivity` |
| 6 | ok | `COLD` | 296 | 314 | `app.secondmoon.tv/.MainActivity` |
| 7 | ok | `COLD` | 193 | 223 | `app.secondmoon.tv/.MainActivity` |
| 8 | ok | `COLD` | 212 | 220 | `app.secondmoon.tv/.MainActivity` |
| 9 | ok | `COLD` | 226 | 229 | `app.secondmoon.tv/.MainActivity` |
| 10 | ok | `COLD` | 219 | 229 | `app.secondmoon.tv/.MainActivity` |

### Summary Statistics (`n = 10`)

| Metric | Min | **Median** | Mean | Max |
| --- | ---: | ---: | ---: | ---: |
| `TotalTime` (ms) | 193 | **215.5** | 229.6 | 299 |
| `WaitTime` (ms) | 203 | **226.0** | 241.8 | 318 |

- Crashes / ANRs (`logcat -d -s AndroidRuntime:E ActivityManager:E`): **0**.

> **Bonus v0.6 Safe Recovery verification:** An initial trial run using only a `1 s` dwell between force-stops (`< 4,000 ms`) triggered `RecoveryActivity` after 3 consecutive interrupted starts exactly as designed (`"Second Moon stopped unexpectedly several times during startup. Last reason: Repeated interrupted startups."`). Pressing OK on **Try starting Second Moon** exited recovery cleanly back into `MainActivity`.

---

## 3. 30-Second D-pad Navigation Soak

With Sandwalk enabled and Motion enabled, a continuous scripted D-pad loop exercised dock traversal (`Left`/`Right`), `All apps` grid open/arrows/`Back`, `Sandwalk` compass open/path/`Back`/`Back`, and `Control Center` open/arrows/`Back` while verifying Second Moon stayed in the foreground after every cycle.

- Elapsed duration: **`33.83 s`** across **8 full cycles** (`exited=False`)
- Start & end focus: `app.secondmoon.tv/.MainActivity`
- Crashes / ANRs: **0**

| Snapshot | Total PSS (KB) | Total RSS (KB) | Java Heap (KB) | Native Heap (KB) | Graphics (KB) | Views | ViewRootImpl | Activities |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Baseline (dock idle) | 27,552 | 154,240 | 2,704 | 16,112 | 0 | 74 | 1 | 1 |
| Immediate post-soak (+2.5 s) | 30,723 | 154,324 | 3,236 | 19,672 | 0 | 143 | 2 | 1 |
| Post-GC / settled (+10 s) | 28,545 | 152,436 | 2,076 | 18,640 | 0 | 114 | 1 | 1 |
| **Settled delta vs baseline** | **+993** | **-1,804** | **-628** | **+2,528** | **0** | **+40** | **0** | **0** |

The `+40` Views after the first full visit reflect lazily populated `ControlCenterPanel`, `LibraryOverlay`, and `SandwalkOverlay` view trees retained intentionally for snappy re-opening. The transient extra `ViewRootImpl` (`2`) observed immediately after dismissing an `AlertDialog` was collected automatically, returning to `1`.

---

## 4. Open / Close Panel Soak (10 Cycles Each)

### Combined 4-Surface Soak (`Control Center` → `All apps` → `Settings` → `Sandwalk`, 10 Cycles Each)

| Snapshot | Total PSS (KB) | Total RSS (KB) | Java Heap (KB) | Native Heap (KB) | Graphics (KB) | Views | ViewRootImpl | Activities |
| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Before panels | 28,210 | 154,212 | 2,700 | 16,100 | 0 | 74 | 1 | 1 |
| After Control Center ×10 | 27,771 | 150,148 | 2,560 | 17,688 | 0 | 96 | 1 | 1 |
| After All apps ×10 (pre-GC)* | 31,035 | 154,568 | 3,976 | 19,328 | 0 | 386 | 11 | 1 |
| After Settings ×10 (pre-GC)* | 38,489 | 162,176 | 5,760 | 24,756 | 0 | 220 | 5 | 1 |
| After Sandwalk ×10 (immediate) | 31,798 | 155,552 | 3,568 | 20,412 | 0 | 96 | 1 | 1 |
| After 2.5 s settle | 29,430 | 153,184 | 2,384 | 19,236 | 0 | 96 | 1 | 1 |
| After `kill -10` + 2 s | 28,886 | 152,640 | 2,316 | 18,760 | 0 | 96 | 1 | 1 |
| **Delta (settled vs before)** | **+1,220** | **-1,028** | **-316** | **+3,136** | **0** | **+22** | **0** | **0** |
| **Delta (post-GC vs before)** | **+676** | **-1,572** | **-384** | **+2,660** | **0** | **+22** | **0** | **0** |

- Crashes / ANRs: **0**.

\* Dismissed `AlertDialog` `ViewRootImpl` instances await ART GC before finalization; WindowManager consistently reported only **1** live window (`MainActivity`), and subsequent GC swept all transient roots back down to `ViewRootImpl: 1` and `Views: 96`.

### Isolated Verification (`All apps` ×10 & `Settings` ×10 with Focus Assertions)

| Test | Before PSS / Views / Roots | After PSS / Views / Roots | Delta |
| --- | --- | --- | --- |
| `All apps` grid ×10 (header & focus verified) | `27,548 KB` / `74` / `1` | `28,693 KB` / `92` / `1` | `+1,145 KB` / `+18` / `0` |
| `Settings` dialog ×10 (pre-GC, 2 s settle) | `25,805 KB` / `92` / `1` | `31,884 KB` / `238` / `5` | `+6,079 KB` / `+146` / `+4` (transient until GC) |

---

## 5. Continuous Rendering Check (`dumpsys gfxinfo`)

| State | Window | `Total frames rendered` | `Janky frames` | Notes |
| --- | --- | ---: | ---: | --- |
| Static screen (motion OFF) | 5 s | **0** | 0 (0.00%) | Zero continuous rendering confirmed |
| Backgrounded (`KEYCODE_HOME`) | 5 s | **0** | 0 (0.00%) | Zero background rendering confirmed |
| Asleep (`KEYCODE_SLEEP`) | 5 s | **0** | 0 (0.00%) | Woke cleanly via `KEYCODE_WAKEUP` to `MainActivity` |
| OLED idle (2-min timeout, live 128 s wait) | 5 s | **1** | 0 (0.00%) | Single frame at boundary; `KEYCODE_DPAD_CENTER` consumed wake without launching the focused app |

> Note: `Active (Motion ON) frames in 3s` in the headless SwiftShader run before the 128 s idle wait also read `0` (so continuous-motion vs. idle delta should be double-checked visually and via `gfxinfo` on physical TV hardware with hardware vsync). Full OLED state-machine render-gating logic is covered by 202 assertions in `IdleTest.kt`.

---

## 6. Process-Death & Resilience Sanity Check

- Backgrounded via `KEYCODE_HOME`, killed PID `7357` via `adb shell am kill app.secondmoon.tv`, confirmed process terminated (`pidof` empty).
- Relaunched via `am start -W -n app.secondmoon.tv/.MainActivity`:
  - `LaunchState: COLD`
  - `TotalTime: 221 ms`, `WaitTime: 224 ms`
  - New PID `8414`, focus restored cleanly to `app.secondmoon.tv/.MainActivity`
  - Crashes / ANRs: **0**

---

## 7. Automated Host Verification Breakdown

- `shellcheck scripts/*.sh`: **pass** (0 issues)
- `go test ./...`: **pass** (`scripts/check-site` 0.206s, `scripts/site` 0.165s, `scripts/test-tv` 0.152s)
- `./scripts/test-android.sh`: **pass — 815 assertions total**

| Test Suite | Assertions |
| --- | ---: |
| `LayoutAndCatalogTestKt` | 48 |
| `PrivacyTestKt` | 52 |
| `AppearanceTestKt` | 31 |
| `SandwalkTestKt` | 257 |
| `ControlCenterTestKt` | 23 |
| `RecoveryTestKt` | 58 |
| `BackupTestKt` | 144 |
| `IdleTestKt` | 202 |
| **Total** | **815** |

---

## 8. Pending Physical Hardware Sign-Off Before v1.0.0

The following items **cannot** be signed off purely on a headless Android 14 TV emulator and remain required before tagging `v1.0.0`:

- [ ] **Physical Bluetooth remote sleep and reconnection** — test disconnecting/sleeping and reconnecting a real BT remote during an active dock/grid move, during a PIN prompt, and during an incomplete Sandwalk route (verify zero focus loss, zero unintended launches, and clean route cancellation).
- [ ] **4K output verification** — confirm scene sharpness, glass legibility, safe-area margins, dock focus scaling, and memory overhead on a real 4K TV panel (not just 1080p emulator).
- [ ] **Real low-memory Android TV / streaming stick hardware** — measure cold start, rapid D-pad repeats, continuous-motion vs. idle `gfxinfo` deltas, and memory pressure on constrained real hardware (e.g., 1–1.5 GB RAM TV stick).
- [ ] **Minimum API 26 device / emulator matrix verification** — run cold install, empty catalog, missing artwork, Home fallback (non-`RoleManager`), process recreation, and Back behavior on Android TV 8.0 (API 26).
- [ ] **Release-key upgrade test from v0.9 to v1.0 candidate** — sign both builds with the production release key and verify in-place upgrade preserves dock pins, folders, privacy locks, appearance, and Sandwalk routes without data loss.
- [ ] **Week-long daily-use soak** — use Second Moon as the daily default Home launcher for a full week, checking for wake/reconnect hiccups, stray focus loss, unexpected restarts, or sustained memory growth.
