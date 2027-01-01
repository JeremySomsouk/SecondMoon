package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestParseManifest(t *testing.T) {
	data := []byte(`<manifest xmlns:android="http://schemas.android.com/apk/res/android"
		package="app.secondmoon.tv" android:versionCode="42" android:versionName="1.2.3" />`)
	code, name, err := parseManifest(data)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if code != 42 || name != "1.2.3" {
		t.Fatalf("got (%d, %q), want (42, %q)", code, name, "1.2.3")
	}
}

func TestCheckReleaseVersion(t *testing.T) {
	for _, tc := range []struct {
		name string
		code string
	}{
		{name: "0.1.0", code: "1"},
		{name: "0.8.9", code: "8"},
	} {
		dev := []byte(`<manifest xmlns:android="http://schemas.android.com/apk/res/android"
			android:versionCode="` + tc.code + `" android:versionName="` + tc.name + `" />`)
		if err := checkReleaseVersion(dev); err == nil {
			t.Fatalf("expected error for %s", tc.name)
		} else if !strings.Contains(err.Error(), "Private milestone. Public releases start at v0.9.0.") {
			t.Fatalf("unexpected error message for %s: %v", tc.name, err)
		}
	}

	for _, tc := range []struct {
		name string
		code string
	}{
		{name: "0.9.0", code: "9"},
		{name: "0.9.1", code: "10"},
		{name: "0.10.0", code: "10"},
		{name: "0.10.1", code: "11"},
		{name: "1.0.0", code: "11"},
	} {
		rel := []byte(`<manifest xmlns:android="http://schemas.android.com/apk/res/android"
			android:versionCode="` + tc.code + `" android:versionName="` + tc.name + `" />`)
		if err := checkReleaseVersion(rel); err != nil {
			t.Fatalf("unexpected error for %s: %v", tc.name, err)
		}
	}
}

func TestBuildSite(t *testing.T) {
	tmp := t.TempDir()
	apk := filepath.Join(tmp, "dummy.apk")
	payload := []byte("fake-apk-bytes")
	if err := os.WriteFile(apk, payload, 0o644); err != nil {
		t.Fatal(err)
	}
	dest := filepath.Join(tmp, "out")
	root := filepath.Join("..", "..")
	if err := build(dest, apk, filepath.Join(root, manifestPath), filepath.Join(root, sourceDir)); err != nil {
		t.Fatalf("build failed: %v", err)
	}

	raw, err := os.ReadFile(filepath.Join(dest, "latest.json"))
	if err != nil {
		t.Fatal(err)
	}
	var meta releaseMeta
	if err := json.Unmarshal(raw, &meta); err != nil {
		t.Fatal(err)
	}
	sum := sha256.Sum256(payload)
	wantHash := hex.EncodeToString(sum[:])
	if meta.SHA256 != wantHash || meta.Size != int64(len(payload)) {
		t.Fatalf("latest.json mismatch: %+v", meta)
	}
	for _, l := range langs {
		p := filepath.Join(dest, strings.Trim(l.path, "/"), "index.html")
		data, err := os.ReadFile(p)
		if err != nil {
			t.Fatalf("missing page for %s: %v", l.code, err)
		}
		html := string(data)
		if !strings.Contains(html, "README.md#remote-controls") {
			t.Fatalf("page %s missing remote guide", l.code)
		}
		if !strings.Contains(html, wantHash) || !strings.Contains(html, meta.VersionName) {
			t.Fatalf("page %s missing metadata", l.code)
		}
	}
}
