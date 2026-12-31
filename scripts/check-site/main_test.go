package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func TestVerifyValidAndInvalid(t *testing.T) {
	root := t.TempDir()
	apk := []byte("apk-content")
	sum := sha256.Sum256(apk)
	hash := hex.EncodeToString(sum[:])
	meta := releaseMeta{VersionCode: 1, VersionName: "0.1.0", Size: int64(len(apk)), SHA256: hash}
	metaBytes, err := json.Marshal(meta)
	if err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(root, "SecondMoon.apk"), apk, 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(root, "latest.json"), metaBytes, 0o644); err != nil {
		t.Fatal(err)
	}
	if err := os.WriteFile(filepath.Join(root, "_headers"), []byte("/*\n  X-Content-Type-Options: nosniff\n/latest.json\n  X-Robots-Tag: noindex\n"), 0o644); err != nil {
		t.Fatal(err)
	}

	paths := []string{"/", "/fr/", "/es/", "/de/", "/it/", "/nl/"}
	var sitemap strings.Builder
	sitemap.WriteString(`<?xml version="1.0" encoding="utf-8"?><urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">`)
	var urls []string
	for _, p := range paths {
		u := "https://secondmoon.pages.dev" + p
		urls = append(urls, u)
		fmt.Fprintf(&sitemap, "<url><loc>%s</loc></url>", u)
	}
	sitemap.WriteString("</urlset>")
	if err := os.WriteFile(filepath.Join(root, "sitemap.xml"), []byte(sitemap.String()), 0o644); err != nil {
		t.Fatal(err)
	}

	var alternates strings.Builder
	for _, u := range urls {
		fmt.Fprintf(&alternates, `<link rel="alternate" hreflang="x" href="%s">`, u)
	}
	alternates.WriteString(`<link rel="alternate" hreflang="x-default" href="https://secondmoon.pages.dev/">`)

	for i, p := range paths {
		dir := filepath.Join(root, strings.Trim(p, "/"))
		if err := os.MkdirAll(dir, 0o755); err != nil {
			t.Fatal(err)
		}
		page := fmt.Sprintf(`<link rel="canonical" href="%s">%s<a href="/SecondMoon.apk">dl</a>%s %s`,
			urls[i], alternates.String(), hash, meta.VersionName)
		if err := os.WriteFile(filepath.Join(dir, "index.html"), []byte(page), 0o644); err != nil {
			t.Fatal(err)
		}
	}

	msg, err := verify(root)
	if err != nil {
		t.Fatalf("verify failed: %v", err)
	}
	if msg != "Verified 6 languages and APK 0.1.0" {
		t.Fatalf("unexpected message: %q", msg)
	}

	// Corrupt APK and verify failure.
	if err := os.WriteFile(filepath.Join(root, "SecondMoon.apk"), []byte("bad"), 0o644); err != nil {
		t.Fatal(err)
	}
	if _, err := verify(root); err == nil {
		t.Fatal("expected error for mismatched APK")
	}
}
