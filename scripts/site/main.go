// Command site generates the localized static site, checks release versions,
// and optionally serves a generated directory for local preview.
package main

import (
	"bytes"
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"encoding/xml"
	"errors"
	"fmt"
	"html"
	"io"
	"log"
	"math"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
)

const (
	baseURL      = "https://secondmoon.pages.dev"
	repoURL      = "https://github.com/JeremySomsouk/SecondMoon"
	androidNS    = "http://schemas.android.com/apk/res/android"
	sourceDir    = "download"
	manifestPath = "Android/AndroidManifest.xml"
	maxAPKSize   = 25 * 1024 * 1024
)

type langInfo struct {
	code string
	name string
	path string
}

var langs = []langInfo{
	{code: "en", name: "English", path: "/"},
	{code: "fr", name: "Français", path: "/fr/"},
	{code: "es", name: "Español", path: "/es/"},
	{code: "de", name: "Deutsch", path: "/de/"},
	{code: "it", name: "Italiano", path: "/it/"},
	{code: "nl", name: "Nederlands", path: "/nl/"},
}

type sectionSpec struct {
	index  int
	anchor string
	count  int
}

var sections = []sectionSpec{
	{index: 7, anchor: "install", count: 2},
	{index: 10, anchor: "remote", count: 2},
	{index: 13, anchor: "motion", count: 1},
	{index: 15, anchor: "updates", count: 2},
	{index: 18, anchor: "dev", count: 2},
}

var (
	versionNameRe    = regexp.MustCompile(`^[0-9]+\.[0-9]+\.[0-9]+$`)
	releaseVersionRe = regexp.MustCompile(`^(0\.(9|[1-9][0-9]+)\.[0-9]+|[1-9][0-9]*\.[0-9]+\.[0-9]+)$`)
)

type releaseMeta struct {
	VersionCode int    `json:"versionCode"`
	VersionName string `json:"versionName"`
	Size        int64  `json:"size"`
	SHA256      string `json:"sha256"`
}

func main() {
	args := os.Args[1:]
	if len(args) == 1 && args[0] == "--check-release-version" {
		if err := checkReleaseVersionFile(manifestPath); err != nil {
			fmt.Fprintln(os.Stderr, err)
			os.Exit(1)
		}
		return
	}
	if len(args) == 3 && args[0] == "--serve" {
		addr, dir := args[1], args[2]
		fmt.Printf("Serving %s at http://%s/\n", dir, addr)
		if err := http.ListenAndServe(addr, http.FileServer(http.Dir(dir))); err != nil {
			log.Fatal(err)
		}
		return
	}
	if len(args) == 2 {
		if err := build(args[0], args[1], manifestPath, sourceDir); err != nil {
			fmt.Fprintln(os.Stderr, err)
			os.Exit(1)
		}
		return
	}
	fmt.Fprintln(os.Stderr, "Usage: site <dest> <apk> | --check-release-version | --serve <addr> <dir>")
	os.Exit(2)
}

func parseManifest(data []byte) (versionCode int, versionName string, err error) {
	dec := xml.NewDecoder(bytes.NewReader(data))
	for {
		tok, err := dec.Token()
		if err != nil {
			return 0, "", fmt.Errorf("read manifest: %w", err)
		}
		start, ok := tok.(xml.StartElement)
		if !ok {
			continue
		}
		var codeStr string
		for _, attr := range start.Attr {
			if attr.Name.Space != androidNS {
				continue
			}
			switch attr.Name.Local {
			case "versionName":
				versionName = attr.Value
			case "versionCode":
				codeStr = attr.Value
			}
		}
		if versionName == "" || codeStr == "" {
			return 0, "", errors.New("manifest missing android:versionName or android:versionCode")
		}
		versionCode, err = strconv.Atoi(codeStr)
		if err != nil {
			return 0, "", fmt.Errorf("invalid android:versionCode %q: %w", codeStr, err)
		}
		return versionCode, versionName, nil
	}
}

func checkReleaseVersion(data []byte) error {
	_, versionName, err := parseManifest(data)
	if err != nil {
		return err
	}
	if !releaseVersionRe.MatchString(versionName) {
		return errors.New("Private milestone. Public releases start at v0.9.0. Use --prepare locally.")
	}
	return nil
}

func checkReleaseVersionFile(path string) error {
	data, err := os.ReadFile(path)
	if err != nil {
		return err
	}
	return checkReleaseVersion(data)
}

func splitLines(s string) []string {
	s = strings.ReplaceAll(s, "\r\n", "\n")
	s = strings.ReplaceAll(s, "\r", "\n")
	s = strings.TrimSuffix(s, "\n")
	if s == "" {
		return nil
	}
	return strings.Split(s, "\n")
}

func marshalJSONNoEscape(v any) (string, error) {
	var buf bytes.Buffer
	enc := json.NewEncoder(&buf)
	enc.SetEscapeHTML(false)
	if err := enc.Encode(v); err != nil {
		return "", err
	}
	return strings.TrimSuffix(buf.String(), "\n"), nil
}

func renderPage(l langInfo, release releaseMeta, srcDir string) (string, error) {
	raw, err := os.ReadFile(filepath.Join(srcDir, "locales", l.code+".txt"))
	if err != nil {
		return "", err
	}
	lines := splitLines(string(raw))
	if len(lines) != 23 {
		return "", fmt.Errorf("missing content in %s: expected 23 lines, got %d", l.code, len(lines))
	}
	t := make([]string, len(lines))
	for i, line := range lines {
		if line == "" {
			return "", fmt.Errorf("missing content in %s: line %d is empty", l.code, i+1)
		}
		t[i] = html.EscapeString(line)
	}

	canonical := baseURL + l.path
	altLines := make([]string, 0, len(langs)+1)
	for _, other := range langs {
		altLines = append(altLines, fmt.Sprintf(`<link rel="alternate" hreflang="%s" href="%s%s">`, other.code, baseURL, other.path))
	}
	altLines = append(altLines, fmt.Sprintf(`<link rel="alternate" hreflang="x-default" href="%s/">`, baseURL))
	alternates := strings.Join(altLines, "\n")

	langLinks := make([]string, 0, len(langs))
	for _, other := range langs {
		current := "false"
		if other.code == l.code {
			current = "true"
		}
		langLinks = append(langLinks, fmt.Sprintf(`<a lang="%s" hreflang="%s" href="%s" aria-current="%s">%s</a>`,
			other.code, other.code, other.path, current, other.name))
	}
	languages := strings.Join(langLinks, " ")

	var secBuf strings.Builder
	for _, s := range sections {
		var pBuf strings.Builder
		for _, line := range t[s.index+1 : s.index+s.count+1] {
			pBuf.WriteString("<p>")
			pBuf.WriteString(line)
			pBuf.WriteString("</p>")
		}
		if s.anchor == "dev" {
			fmt.Fprintf(&pBuf, `<pre>./scripts/build-android.sh</pre><a href="%s">%s ↗</a> · <a href="%s/blob/HEAD/README.md#remote-controls">%s ↗</a>`,
				repoURL, t[21], repoURL, t[22])
		}
		fmt.Fprintf(&secBuf, `<section id="%s"><h2>%s</h2><div>%s</div></section>`, s.anchor, t[s.index], pBuf.String())
	}

	info := map[string]any{
		"@context":            "https://schema.org",
		"@type":               "SoftwareApplication",
		"name":                "Second Moon",
		"description":         lines[1],
		"url":                 canonical,
		"operatingSystem":     "Android TV 8.0+",
		"applicationCategory": "UtilitiesApplication",
		"softwareVersion":     release.VersionName,
		"downloadUrl":         baseURL + "/SecondMoon.apk",
		"screenshot":          baseURL + "/secondmoon.jpg",
		"isAccessibleForFree": true,
		"license":             "https://www.gnu.org/licenses/gpl-3.0.html",
	}
	infoJSON, err := marshalJSONNoEscape(info)
	if err != nil {
		return "", err
	}

	kib := int64(math.Round(float64(release.Size) / 1024))
	return fmt.Sprintf(`<!doctype html>
<html lang="%s"><head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Second Moon — %s</title><meta name="description" content="%s">
<link rel="canonical" href="%s">
%s
<meta property="og:title" content="Second Moon — %s"><meta property="og:type" content="website">
<meta property="og:description" content="%s"><meta property="og:url" content="%s">
<meta property="og:image" content="%s/secondmoon.jpg"><meta property="og:image:alt" content="%s">
<meta name="twitter:card" content="summary_large_image"><meta name="theme-color" content="#150f0c">
<link rel="stylesheet" href="/styles.css"><script type="application/ld+json">%s</script>
</head><body>
<header><a class="brand" href="%s">SECOND MOON</a>
<nav><a href="#install">%s</a><a href="#dev">%s</a><a href="%s">GitHub ↗</a></nav></header>
<main><article><div><small>%s &nbsp; / &nbsp; v%s</small>
<h1>%s</h1><p>%s</p>
<a class="download" href="/SecondMoon.apk" download>↓ &nbsp;%s</a>
<aside>Android TV 8+ &nbsp; · &nbsp; %d KiB</aside></div>
<a href="/secondmoon.jpg"><img width="1920" height="1080" src="/secondmoon.webp" alt="%s"></a>
</article><nav class="langs">%s</nav>
<div class="gallery" aria-label="Screenshots">
<a href="/home-apps.webp"><img width="1920" height="1080" loading="lazy" src="/home-apps.webp" alt="Home apps picker"></a>
<a href="/recent.webp"><img width="1920" height="1080" loading="lazy" src="/recent.webp" alt="Recent apps and library filters"></a>
<a href="/preview-blue-hour.webp"><img width="1920" height="1080" loading="lazy" src="/preview-blue-hour.webp" alt="Blue Hour scene preview"></a>
<a href="/preview-solar-storm.webp"><img width="1920" height="1080" loading="lazy" src="/preview-solar-storm.webp" alt="Solar Storm scene preview"></a>
<a href="/preview-midnight.webp"><img width="1920" height="1080" loading="lazy" src="/preview-midnight.webp" alt="Midnight scene preview"></a>
<a href="/preview-dawn.webp"><img width="1920" height="1080" loading="lazy" src="/preview-dawn.webp" alt="Dawn scene preview"></a>
</div>
%s
<section><h2>SHA-256</h2><div><code>%s</code>
<p><a href="/latest.json">latest.json</a> · <a href="/llms.txt">llms.txt</a></p></div></section>
</main><footer>Second Moon &nbsp; / &nbsp; GPL-3.0 &nbsp; / &nbsp; Kotlin</footer></body></html>
`,
		l.code, t[0], t[1], canonical, alternates,
		t[0], t[1], canonical, baseURL, t[6],
		infoJSON, l.path, t[3], t[4], repoURL,
		t[5], release.VersionName, t[0], t[1], t[2], kib,
		t[6], languages, secBuf.String(), release.SHA256,
	), nil
}

func copyFile(src, dst string) error {
	in, err := os.Open(src)
	if err != nil {
		return err
	}
	defer in.Close()
	out, err := os.Create(dst)
	if err != nil {
		return err
	}
	if _, err := io.Copy(out, in); err != nil {
		out.Close()
		return err
	}
	return out.Close()
}

func build(dest, apkPath, manifestFile, srcDir string) error {
	manifestData, err := os.ReadFile(manifestFile)
	if err != nil {
		return err
	}
	versionCode, versionName, err := parseManifest(manifestData)
	if err != nil {
		return err
	}
	if !versionNameRe.MatchString(versionName) {
		return fmt.Errorf("invalid version name: %q", versionName)
	}

	apkData, err := os.ReadFile(apkPath)
	if err != nil {
		return err
	}
	size := int64(len(apkData))
	if size <= 0 || size >= maxAPKSize {
		return errors.New("APK is outside the release size budget")
	}
	sum := sha256.Sum256(apkData)
	release := releaseMeta{
		VersionCode: versionCode,
		VersionName: versionName,
		Size:        size,
		SHA256:      hex.EncodeToString(sum[:]),
	}

	if err := os.MkdirAll(dest, 0o755); err != nil {
		return err
	}
	if err := copyFile(apkPath, filepath.Join(dest, "SecondMoon.apk")); err != nil {
		return err
	}
	for _, name := range []string{
		"_headers",
		"styles.css",
		"secondmoon.webp",
		"secondmoon.jpg",
		"home-apps.webp",
		"recent.webp",
		"preview-blue-hour.webp",
		"preview-solar-storm.webp",
		"preview-midnight.webp",
		"preview-dawn.webp",
	} {
		if err := copyFile(filepath.Join(srcDir, name), filepath.Join(dest, name)); err != nil {
			return err
		}
	}

	releaseJSON, err := marshalJSONNoEscape(release)
	if err != nil {
		return err
	}
	if err := os.WriteFile(filepath.Join(dest, "latest.json"), []byte(releaseJSON+"\n"), 0o644); err != nil {
		return err
	}

	var sitemap strings.Builder
	sitemap.WriteString(`<?xml version='1.0' encoding='utf-8'?>`)
	sitemap.WriteString("\n")
	sitemap.WriteString(`<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">`)

	var llmsLinks strings.Builder
	for i, l := range langs {
		dir := dest
		if trimmed := strings.Trim(l.path, "/"); trimmed != "" {
			dir = filepath.Join(dest, trimmed)
		}
		if err := os.MkdirAll(dir, 0o755); err != nil {
			return err
		}
		htmlDoc, err := renderPage(l, release, srcDir)
		if err != nil {
			return err
		}
		if err := os.WriteFile(filepath.Join(dir, "index.html"), []byte(htmlDoc), 0o644); err != nil {
			return err
		}
		fmt.Fprintf(&sitemap, "<url><loc>%s%s</loc></url>", baseURL, l.path)
		if i > 0 {
			llmsLinks.WriteByte('\n')
		}
		fmt.Fprintf(&llmsLinks, "- [%s](%s%s)", l.name, baseURL, l.path)
	}
	sitemap.WriteString("</urlset>")

	if err := os.WriteFile(filepath.Join(dest, "sitemap.xml"), []byte(sitemap.String()), 0o644); err != nil {
		return err
	}
	robots := fmt.Sprintf("User-agent: *\nAllow: /\nSitemap: %s/sitemap.xml\n", baseURL)
	if err := os.WriteFile(filepath.Join(dest, "robots.txt"), []byte(robots), 0o644); err != nil {
		return err
	}
	if err := os.WriteFile(filepath.Join(dest, "404.html"), []byte(`<a href="/">Second Moon</a>`), 0o644); err != nil {
		return err
	}
	llms := fmt.Sprintf(`# Second Moon

> Free native Kotlin app launcher for Android TV 8+ and Google TV. Version %s is a public preview.
> Includes the Orbit dock, desert wallpaper, favorites, folders, local app search, Recent, PIN locks, Control Center,
> optional Default Home with safe recovery, Sandwalk 2-step D-pad shortcuts, local backup and restore,
> OLED idle mode, a 6-language TV interface (EN, FR, ES, DE, IT, NL) and verified startup updates.

## Guides
%s

## Developers
- [Source and build guide](%s)
- [Remote controls](%s/blob/HEAD/README.md#remote-controls)
- [Release metadata](%s/latest.json)
- [Signed APK](%s/SecondMoon.apk)
`, versionName, llmsLinks.String(), repoURL, repoURL, baseURL, baseURL)
	return os.WriteFile(filepath.Join(dest, "llms.txt"), []byte(llms), 0o644)
}
