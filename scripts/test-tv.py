"""Remote smoke test. Run only on a fresh, disposable Android TV emulator."""
import os
from pathlib import Path
import subprocess
import tempfile
import time
from xml.etree import ElementTree as ET

sdk = Path(os.environ["ANDROID_HOME"])
tools = sdk / "build-tools/36.0.0"
key = Path(".build/dev-key").resolve()
launcher = "app.secondmoon.tv"
fixtures = ["app.secondmoon.fixture." + suffix for suffix in ("one", "two", "three")]


def run(*args):
    return subprocess.check_output(args, text=True, timeout=40).strip()


def adb(*args):
    return run("adb", *args)


def wait_for(read, expected):
    end = time.monotonic() + 30
    while time.monotonic() < end:
        actual = read()
        if actual == expected:
            return
        time.sleep(0.35)
    raise RuntimeError(f"Expected {expected}, got {actual}")


def foreground():
    for line in adb("shell", "dumpsys", "window").splitlines():
        if "mCurrentFocus=" in line and "/" in line:
            return line.split("/")[0].split()[-1]
    return None


def focused():
    path = "/data/local/tmp/secondmoon.xml"
    adb("shell", "uiautomator", "dump", path)
    root = ET.fromstring(adb("shell", "cat", path))
    node = root.find(".//*[@focused='true']")
    return node.get("content-desc") if node is not None else None


def install_fixture(folder, package, label):
    manifest = folder / "AndroidManifest.xml"
    manifest.write_text(f"""<manifest xmlns:android="http://schemas.android.com/apk/res/android"
        package="{package}">
        <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="36"/>
        <application android:hasCode="false" android:label="{label}">
            <activity android:name="android.app.Activity" android:exported="true">
                <intent-filter>
                    <action android:name="android.intent.action.MAIN"/>
                    <category android:name="android.intent.category.LEANBACK_LAUNCHER"/>
                </intent-filter>
            </activity>
        </application>
    </manifest>""")
    apk = folder / "fixture.apk"
    run(tools / "aapt2", "link", "-I", sdk / "platforms/android-36/android.jar",
        "--manifest", manifest, "-o", apk)
    run(tools / "apksigner", "sign", "--ks", key / "secondmoon.p12",
        "--ks-pass", f"file:{key}/password", apk)
    adb("install", apk)


def press(keycode):
    adb("shell", "input", "keyevent", keycode)


def main():
    if not adb("get-serialno").startswith("emulator-"):
        raise SystemExit("Use a disposable emulator")
    installed = adb("shell", "pm", "list", "packages").splitlines()
    if any(f"package:{name}" in installed for name in fixtures + [launcher]):
        raise SystemExit("Use a fresh emulator without Second Moon or its fixtures")
    home = adb("shell", "cmd", "package", "resolve-activity", "--brief",
               "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME")
    home = home.splitlines()[-1].split("/")[0]
    with tempfile.TemporaryDirectory() as tmp:
        for i, package in enumerate(fixtures):
            install_fixture(Path(tmp), package, f"000 Test {i}")
    adb("install", "dist/SecondMoon-dev.apk")
    adb("shell", "am", "start", "-W", "-n", launcher + "/.MainActivity")
    for i, package in enumerate(fixtures):
        if i:
            press("DPAD_RIGHT")
        wait_for(focused, f"000 Test {i}")
        press("DPAD_CENTER")
        wait_for(foreground, package)
        press("BACK")
        wait_for(foreground, launcher)
        wait_for(focused, f"000 Test {i}")
        print("Launch and return passed", package, flush=True)
    press("DPAD_LEFT")
    wait_for(focused, "000 Test 1")
    adb("uninstall", fixtures[1])
    wait_for(focused, "000 Test 2")
    press("HOME")
    wait_for(foreground, home)
    print("Focused removal and stock Home passed")


if __name__ == "__main__":
    main()
