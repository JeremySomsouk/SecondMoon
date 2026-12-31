// Command check-site verifies a staged APK and all localized pages without contacting production.
package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"encoding/xml"
	"errors"
	"fmt"
	"io"
	"os"
	"path/filepath"
	"strings"
)

type releaseMeta struct {
	VersionCode int    `json:"versionCode"`
	VersionName string `json:"versionName"`
	Size        int64  `json:"size"`
	SHA256      string `json:"sha256"`
}

func main() {
	if len(os.Args) != 2 {
		fmt.Fprintln(os.Stderr, "Usage: check-site <root>")
		os.Exit(2)
	}
	msg, err := verify(os.Args[1])
	if err != nil {
		fmt.Fprintln(os.Stderr, err)
		os.Exit(1)
	}
	fmt.Println(msg)
}

func parseSitemapURLs(data []byte) ([]string, error) {
	dec := xml.NewDecoder(bytes.NewReader(data))
	var urls []string
	for {
		tok, err := dec.Token()
		if errors.Is(err, io.EOF) {
			break
		}
		if err != nil {
			return nil, fmt.Errorf("parse sitemap.xml: %w", err)
		}
		start, ok := tok.(xml.StartElement)
		if !ok || start.Name.Local != "loc" {
			continue
		}
		var loc string
		if err := dec.DecodeElement(&loc, &start); err != nil {
			return nil, fmt.Errorf("decode loc element: %w", err)
		}
		urls = append(urls, loc)
	}
	return urls, nil
}

func verify(root string) (string, error) {
	releaseBytes, err := os.ReadFile(filepath.Join(root, "latest.json"))
	if err != nil {
		return "", err
	}
	var release releaseMeta
	if err := json.Unmarshal(releaseBytes, &release); err != nil {
		return "", fmt.Errorf("parse latest.json: %w", err)
	}
	apk, err := os.ReadFile(filepath.Join(root, "SecondMoon.apk"))
	if err != nil {
		return "", err
	}
	if int64(len(apk)) != release.Size {
		return "", fmt.Errorf("APK size mismatch: got %d, want %d", len(apk), release.Size)
	}
	sum := sha256.Sum256(apk)
	if got := hex.EncodeToString(sum[:]); got != release.SHA256 {
		return "", fmt.Errorf("APK sha256 mismatch: got %s, want %s", got, release.SHA256)
	}

	sitemapBytes, err := os.ReadFile(filepath.Join(root, "sitemap.xml"))
	if err != nil {
		return "", err
	}
	urls, err := parseSitemapURLs(sitemapBytes)
	if err != nil {
		return "", err
	}
	seen := make(map[string]struct{}, len(urls))
	for _, u := range urls {
		seen[u] = struct{}{}
	}
	if len(seen) != 6 {
		return "", fmt.Errorf("expected 6 unique sitemap URLs, got %d", len(seen))
	}

	for _, u := range urls {
		parts := strings.SplitN(u, ".dev/", 2)
		if len(parts) != 2 {
			return "", fmt.Errorf("unexpected URL without .dev/: %q", u)
		}
		pagePath := filepath.Join(root, filepath.FromSlash(parts[1]), "index.html")
		rawHTML, err := os.ReadFile(pagePath)
		if err != nil {
			return "", err
		}
		html := string(rawHTML)
		canonical := fmt.Sprintf(`rel="canonical" href="%s"`, u)
		if !strings.Contains(html, canonical) {
			return "", fmt.Errorf("%s missing canonical link %s", pagePath, u)
		}
		if got := strings.Count(html, `rel="alternate" hreflang=`); got != 7 {
			return "", fmt.Errorf("%s has %d hreflang alternates, want 7", pagePath, got)
		}
		for _, other := range urls {
			if !strings.Contains(html, fmt.Sprintf(`href="%s"`, other)) {
				return "", fmt.Errorf("%s missing alternate link %s", pagePath, other)
			}
		}
		if !strings.Contains(html, `href="/SecondMoon.apk"`) {
			return "", fmt.Errorf("%s missing APK download link", pagePath)
		}
		if !strings.Contains(html, release.SHA256) {
			return "", fmt.Errorf("%s missing APK sha256", pagePath)
		}
		if !strings.Contains(html, release.VersionName) {
			return "", fmt.Errorf("%s missing versionName %s", pagePath, release.VersionName)
		}
		if strings.Contains(strings.ToLower(html), "noindex") {
			return "", fmt.Errorf("%s unexpectedly contains noindex", pagePath)
		}
	}

	headersBytes, err := os.ReadFile(filepath.Join(root, "_headers"))
	if err != nil {
		return "", err
	}
	headerPrefix := strings.SplitN(string(headersBytes), "/latest.json", 2)[0]
	if strings.Contains(strings.ToLower(headerPrefix), "noindex") {
		return "", errors.New("_headers unexpectedly contains noindex before /latest.json")
	}
	return fmt.Sprintf("Verified %d languages and APK %s", len(urls), release.VersionName), nil
}
