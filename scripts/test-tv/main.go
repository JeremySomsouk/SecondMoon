// Command test-tv runs the remote smoke test on a fresh, disposable Android TV emulator.
package main

import (
	"bytes"
	"context"
	"encoding/xml"
	"errors"
	"fmt"
	"io"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

const (
	launcherPkg    = "app.secondmoon.tv"
	cmdTimeout     = 40 * time.Second
	waitTimeout    = 30 * time.Second
	pollInterval   = 150 * time.Millisecond
	uiDumpPath     = "/data/local/tmp/secondmoon.xml"
	devKeyDir      = ".build/dev-key"
	devAPKPath     = "dist/SecondMoon-dev.apk"
	buildToolsSub  = "build-tools/36.0.0"
	platformJarSub = "platforms/android-36/android.jar"
)

var fixtures = []string{
	"app.secondmoon.fixture.one",
	"app.secondmoon.fixture.two",
	"app.secondmoon.fixture.three",
}

func run(name string, args ...string) (string, error) {
	ctx, cancel := context.WithTimeout(context.Background(), cmdTimeout)
	defer cancel()
	cmd := exec.CommandContext(ctx, name, args...)
	out, err := cmd.Output()
	if err != nil {
		var exitErr *exec.ExitError
		if errors.As(err, &exitErr) && len(exitErr.Stderr) > 0 {
			return "", fmt.Errorf("%s %s: %w: %s", name, strings.Join(args, " "), err, strings.TrimSpace(string(exitErr.Stderr)))
		}
		return "", fmt.Errorf("%s %s: %w", name, strings.Join(args, " "), err)
	}
	return strings.TrimSpace(string(out)), nil
}

func adb(args ...string) (string, error) {
	return run("adb", args...)
}

func waitFor(read func() (string, error), expected string) error {
	deadline := time.Now().Add(waitTimeout)
	var actual string
	for {
		val, err := read()
		if err == nil {
			actual = val
			if actual == expected {
				return nil
			}
		}
		if time.Now().After(deadline) {
			if err != nil {
				return fmt.Errorf("expected %q, last error: %w", expected, err)
			}
			return fmt.Errorf("expected %q, got %q", expected, actual)
		}
		time.Sleep(pollInterval)
	}
}

func parseForeground(dumpsys string) string {
	for _, line := range strings.Split(dumpsys, "\n") {
		if strings.Contains(line, "mCurrentFocus=") && strings.Contains(line, "/") {
			beforeSlash := strings.SplitN(line, "/", 2)[0]
			fields := strings.Fields(beforeSlash)
			if len(fields) > 0 {
				return fields[len(fields)-1]
			}
		}
	}
	return ""
}

func foreground() (string, error) {
	out, err := adb("shell", "dumpsys", "window")
	if err != nil {
		return "", err
	}
	return parseForeground(out), nil
}

func parseFocused(xmlData []byte) (string, error) {
	dec := xml.NewDecoder(bytes.NewReader(xmlData))
	for {
		tok, err := dec.Token()
		if errors.Is(err, io.EOF) {
			return "", nil
		}
		if err != nil {
			return "", fmt.Errorf("parse uiautomator xml: %w", err)
		}
		start, ok := tok.(xml.StartElement)
		if !ok {
			continue
		}
		isFocused := false
		contentDesc := ""
		for _, attr := range start.Attr {
			switch attr.Name.Local {
			case "focused":
				isFocused = attr.Value == "true"
			case "content-desc":
				contentDesc = attr.Value
			}
		}
		if isFocused {
			return contentDesc, nil
		}
	}
}

func hierarchy() (string, error) {
	if _, err := adb("shell", "uiautomator", "dump", uiDumpPath); err != nil {
		return "", err
	}
	return adb("shell", "cat", uiDumpPath)
}

func waitForUI(fragment string) error {
	return waitFor(func() (string, error) {
		doc, err := hierarchy()
		if err != nil {
			return "", err
		}
		if strings.Contains(doc, fragment) {
			return fragment, nil
		}
		return "missing", nil
	}, fragment)
}

func focused() (string, error) {
	out, err := hierarchy()
	if err != nil {
		return "", err
	}
	return parseFocused([]byte(out))
}

func fixtureManifest(pkg, label string) string {
	var aliases strings.Builder
	if pkg == fixtures[0] {
		for i := 0; i < 36; i++ {
			fmt.Fprintf(&aliases, `<activity-alias android:name=".Grid%d" android:targetActivity="android.app.Activity" android:exported="true" android:label="001 Grid %02d">
                <intent-filter>
                    <action android:name="android.intent.action.MAIN"/>
                    <category android:name="android.intent.category.LEANBACK_LAUNCHER"/>
                </intent-filter>
            </activity-alias>`, i, i)
		}
	}
	return fmt.Sprintf(`<manifest xmlns:android="http://schemas.android.com/apk/res/android"
        package="%s">
        <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="36"/>
        <application android:hasCode="false" android:label="%s">
            <activity android:name="android.app.Activity" android:exported="true">
                <intent-filter>
                    <action android:name="android.intent.action.MAIN"/>
                    <category android:name="android.intent.category.LEANBACK_LAUNCHER"/>
                </intent-filter>
            </activity>%s
        </application>
    </manifest>`, pkg, label, aliases.String())
}

func buildFixture(tools, platformJar, keyDir, folder, pkg, label string) (string, error) {
	if err := os.MkdirAll(folder, 0o755); err != nil {
		return "", err
	}
	manifest := filepath.Join(folder, "AndroidManifest.xml")
	if err := os.WriteFile(manifest, []byte(fixtureManifest(pkg, label)), 0o644); err != nil {
		return "", err
	}
	apk := filepath.Join(folder, "fixture.apk")
	if _, err := run(filepath.Join(tools, "aapt2"), "link", "-I", platformJar,
		"--manifest", manifest, "-o", apk); err != nil {
		return "", err
	}
	if _, err := run(filepath.Join(tools, "apksigner"), "sign",
		"--ks", filepath.Join(keyDir, "secondmoon.p12"),
		"--ks-pass", "file:"+filepath.Join(keyDir, "password"),
		apk); err != nil {
		return "", err
	}
	return apk, nil
}

func press(keycode string) error {
	_, err := adb("shell", "input", "keyevent", keycode)
	return err
}

// Save only when requested, on the fresh, offline TV image used by this test.
func capture(name string) error {
	dir := os.Getenv("SECOND_MOON_TV_SCREENSHOTS")
	if dir == "" {
		return nil
	}
	if err := os.MkdirAll(dir, 0o755); err != nil {
		return err
	}
	ctx, cancel := context.WithTimeout(context.Background(), cmdTimeout)
	defer cancel()
	data, err := exec.CommandContext(ctx, "adb", "exec-out", "screencap", "-p").Output()
	if err != nil {
		return err
	}
	if !bytes.HasPrefix(data, []byte("\x89PNG")) {
		return errors.New("invalid TV screenshot")
	}
	return os.WriteFile(filepath.Join(dir, name+".png"), data, 0o644)
}

func runSmoke() error {
	sdk := os.Getenv("ANDROID_HOME")
	if sdk == "" {
		return errors.New("ANDROID_HOME is not set")
	}
	tools := filepath.Join(sdk, buildToolsSub)
	platformJar := filepath.Join(sdk, platformJarSub)
	keyDir, err := filepath.Abs(devKeyDir)
	if err != nil {
		return err
	}

	serial, err := adb("get-serialno")
	if err != nil {
		return err
	}
	if !strings.HasPrefix(serial, "emulator-") {
		return errors.New("use a disposable emulator")
	}

	pkgOut, err := adb("shell", "pm", "list", "packages")
	if err != nil {
		return err
	}
	installed := make(map[string]struct{})
	for _, line := range strings.Split(pkgOut, "\n") {
		installed[strings.TrimSpace(line)] = struct{}{}
	}
	for _, name := range append(append([]string{}, fixtures...), launcherPkg) {
		if _, ok := installed["package:"+name]; ok {
			return errors.New("use a fresh emulator without Second Moon or its fixtures")
		}
	}

	homeOut, err := adb("shell", "cmd", "package", "resolve-activity", "--brief",
		"-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME")
	if err != nil {
		return err
	}
	homeLines := strings.Split(homeOut, "\n")
	home := strings.SplitN(strings.TrimSpace(homeLines[len(homeLines)-1]), "/", 2)[0]

	tmpDir, err := os.MkdirTemp("", "secondmoon-fixtures-*")
	if err != nil {
		return err
	}
	defer os.RemoveAll(tmpDir)

	// Build and sign fixture APKs concurrently; install sequentially below to avoid PackageManager contention.
	apkPaths := make([]string, len(fixtures))
	errs := make([]error, len(fixtures))
	var wg sync.WaitGroup
	for i, pkg := range fixtures {
		wg.Add(1)
		go func(idx int, p string) {
			defer wg.Done()
			sub := filepath.Join(tmpDir, fmt.Sprintf("f%d", idx))
			apkPaths[idx], errs[idx] = buildFixture(tools, platformJar, keyDir, sub, p, fmt.Sprintf("000 Test %d", idx))
		}(i, pkg)
	}
	wg.Wait()
	for _, buildErr := range errs {
		if buildErr != nil {
			return buildErr
		}
	}
	for _, apk := range apkPaths {
		if _, err := adb("install", apk); err != nil {
			return err
		}
	}

	if _, err := adb("install", devAPKPath); err != nil {
		return err
	}
	if _, err := adb("shell", "am", "start", "-W", "-n", launcherPkg+"/.MainActivity"); err != nil {
		return err
	}

	// Use Back on the first-run offer so the smoke test never changes the system launcher.
	if err := waitForUI("Welcome to Second Moon"); err != nil {
		return err
	}
	if err := press("BACK"); err != nil {
		return err
	}
	if err := waitFor(focused, "000 Test 0"); err != nil {
		return err
	}
	if err := capture("home"); err != nil {
		return err
	}
	// The disposable English TV image starts with no shortcuts and a seeded dock.
	for _, step := range []struct{ key, marker string }{
		{"DPAD_UP", "Home apps"},
		{"BACK", "000 Test 0"},
		{"DPAD_UP", "Home apps"},
		{"DPAD_CENTER", "OK adds or removes"},
		{"DPAD_CENTER", "000 Test 0, Pin to dock"},
		{"BACK", "Home apps"},
		{"DPAD_DOWN", "000 Test 0"},
		{"DPAD_DOWN", "Set up Sandwalk"},
	} {
		if err := press(step.key); err != nil {
			return err
		}
		if err := waitForUI(step.marker); err != nil {
			return err
		}
		if step.marker == "OK adds or removes" {
			if err := capture("home-apps"); err != nil {
				return err
			}
		}
	}
	if err := press("BACK"); err != nil {
		return err
	}

	for i, pkg := range fixtures {
		if i > 0 {
			if err := press("DPAD_RIGHT"); err != nil {
				return err
			}
		}
		label := fmt.Sprintf("000 Test %d", i)
		if err := waitFor(focused, label); err != nil {
			return err
		}
		if err := press("DPAD_CENTER"); err != nil {
			return err
		}
		if err := waitFor(foreground, pkg); err != nil {
			return err
		}
		if err := press("BACK"); err != nil {
			return err
		}
		if err := waitFor(foreground, launcherPkg); err != nil {
			return err
		}
		if err := waitFor(focused, label); err != nil {
			return err
		}
		fmt.Println("Launch and return passed", pkg)
	}

	// Recent opens on Test 2. Selecting the preceding launch and backing out
	// must leave the original dock selection unchanged.
	for _, key := range []string{"DPAD_UP", "DPAD_LEFT", "DPAD_CENTER"} {
		if err := press(key); err != nil {
			return err
		}
	}
	if err := waitForUI("New installs"); err != nil {
		return err
	}
	if err := waitFor(focused, "000 Test 2"); err != nil {
		return err
	}
	if err := capture("recent"); err != nil {
		return err
	}
	// App actions must work with a plain D-pad, without a long press or Menu key.
	for _, key := range []string{"DPAD_UP", "DPAD_RIGHT", "DPAD_RIGHT", "DPAD_CENTER"} {
		if err := press(key); err != nil {
			return err
		}
	}
	if err := waitForUI("Select an app for options"); err != nil {
		return err
	}
	if err := press("DPAD_CENTER"); err != nil {
		return err
	}
	if err := waitForUI("Unpin from dock"); err != nil {
		return err
	}
	if err := press("BACK"); err != nil {
		return err
	}
	if err := waitFor(focused, "000 Test 2"); err != nil {
		return err
	}
	fmt.Println("D-pad app actions passed")
	for _, step := range []struct{ key, focus string }{
		{"DPAD_RIGHT", "000 Test 1"},
		{"BACK", "000 Test 2"},
		{"DPAD_LEFT", "000 Test 1"},
	} {
		if err := press(step.key); err != nil {
			return err
		}
		if err := waitFor(focused, step.focus); err != nil {
			return err
		}
	}
	fmt.Println("Recent order and return to dock passed")
	// Cross the buffered rows, then come back to the original dock app.
	for _, step := range []struct {
		key   string
		count int
		want  string
	}{
		{"DPAD_LEFT", 2, "All apps"},
		{"DPAD_CENTER", 1, "000 Test 0"},
		{"DPAD_DOWN", 6, "001 Grid 21"},
		{"DPAD_UP", 6, "000 Test 0"},
		{"BACK", 1, "All apps"},
		{"DPAD_RIGHT", 2, "000 Test 1"},
	} {
		for i := 0; i < step.count; i++ {
			if err := press(step.key); err != nil {
				return err
			}
		}
		if err := waitFor(focused, step.want); err != nil {
			return err
		}
	}
	fmt.Println("Offscreen grid navigation passed")
	if _, err := adb("uninstall", fixtures[1]); err != nil {
		return err
	}
	if err := waitFor(focused, "000 Test 2"); err != nil {
		return err
	}
	if err := press("HOME"); err != nil {
		return err
	}
	if err := waitFor(foreground, home); err != nil {
		return err
	}
	fmt.Println("Focused removal and stock Home passed")

	// Replace the signed APK in place. A fresh install would show onboarding
	// and would not know which of the remaining fixtures launched most recently.
	if _, err := adb("install", "-r", devAPKPath); err != nil {
		return err
	}
	if _, err := adb("shell", "am", "start", "-W", "-n", launcherPkg+"/.MainActivity"); err != nil {
		return err
	}
	if err := waitFor(foreground, launcherPkg); err != nil {
		return err
	}
	if err := waitForUI("000 Test 0"); err != nil {
		return err
	}
	for _, key := range []string{"DPAD_UP", "DPAD_LEFT", "DPAD_CENTER"} {
		if err := press(key); err != nil {
			return err
		}
	}
	if err := waitForUI("New installs"); err != nil {
		return err
	}
	if err := waitFor(focused, "000 Test 2"); err != nil {
		return err
	}
	fmt.Println("In-place replacement preserved onboarding and recent apps")
	return checkScenePreviews()
}

func checkScenePreviews() error {
	for _, key := range []string{"BACK", "DPAD_UP", "DPAD_RIGHT", "DPAD_CENTER"} {
		if err := press(key); err != nil {
			return err
		}
	}
	if err := waitForUI("Control Center"); err != nil {
		return err
	}
	// The set of device controls varies between Android TV images.
	for i := 0; i < 20; i++ {
		label, err := focused()
		if err != nil {
			return err
		}
		if strings.HasPrefix(label, "Second Moon settings") {
			break
		}
		if i == 19 {
			return fmt.Errorf("launcher settings not found, last focus %q", label)
		}
		if err := press("DPAD_DOWN"); err != nil {
			return err
		}
	}
	for _, step := range []struct{ key, marker string }{
		{"DPAD_CENTER", "Appearance"},
		{"DPAD_DOWN", "Appearance"},
		{"DPAD_CENTER", "Theme scene: Eclipse"},
		{"DPAD_CENTER", "Blue Hour"},
	} {
		if err := press(step.key); err != nil {
			return err
		}
		if err := waitForUI(step.marker); err != nil {
			return err
		}
	}
	for i, name := range []string{"eclipse", "blue-hour", "solar-storm", "midnight", "dawn"} {
		if i > 0 {
			if err := press("DPAD_DOWN"); err != nil {
				return err
			}
		}
		if err := waitFor(focused, []string{"Eclipse", "Blue Hour", "Solar Storm", "Midnight", "Dawn"}[i]); err != nil {
			return err
		}
		if err := capture("preview-" + name); err != nil {
			return err
		}
	}
	if err := press("DPAD_CENTER"); err != nil {
		return err
	}
	return waitForUI("Theme scene: Dawn")
}

func main() {
	if err := runSmoke(); err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
}
