"""Generate an allowlisted, static Pages deployment from a verified release."""
import hashlib
import json
import re
import shutil
import sys
import xml.etree.ElementTree as ET
from html import escape
from pathlib import Path

BASE = "https://dwnstage.pages.dev"
REPO = "https://github.com/JeremySomsouk/downstage"
REF = "master"
LANGS = dict(en="English", fr="Français", es="Español", de="Deutsch", it="Italiano", nl="Nederlands")
PATHS = {lang: f"/{lang}/" if lang != "en" else "/" for lang in LANGS}
SOURCE = Path("download")


def page(lang, release):
    lines = (SOURCE / "locales" / f"{lang}.txt").read_text(encoding="utf-8").splitlines()
    if len(lines) != 23 or not all(lines):
        raise ValueError(f"Missing content in {lang}")
    t = list(map(escape, lines))
    version = release["versionName"]
    canonical = BASE + PATHS[lang]
    alternates = "\n".join(
        f'<link rel="alternate" hreflang="{code}" href="{BASE}{path}">'
        for code, path in {**PATHS, "x-default": "/"}.items()
    )
    languages = " ".join(
        f'<a lang="{code}" hreflang="{code}" href="{PATHS[code]}" '
        f'aria-current="{"page" if code == lang else "false"}">{text}</a>'
        for code, text in LANGS.items()
    )
    sections = []
    for i, anchor, count in [(7, "install", 2), (10, "remote", 2), (13, "motion", 1),
                             (15, "updates", 2), (18, "dev", 2)]:
        paragraphs = "".join(f"<p>{line}</p>" for line in t[i + 1:i + count + 1])
        if anchor == "dev":
            paragraphs += (f'<pre>./scripts/build-android.sh</pre><a href="{REPO}/tree/{REF}">{t[21]} ↗</a>'
                           f' · <a href="{REPO}/blob/{REF}/plan.md">{t[22]} ↗</a>')
        sections.append(f'<section id="{anchor}"><h2>{t[i]}</h2><div>{paragraphs}</div></section>')
    info = {
        "@context": "https://schema.org", "@type": "SoftwareApplication",
        "name": "Downstage", "description": lines[1], "url": canonical,
        "operatingSystem": "Android TV 8.0+", "applicationCategory": "UtilitiesApplication",
        "softwareVersion": version, "downloadUrl": f"{BASE}/Downstage.apk",
        "screenshot": f"{BASE}/downstage.jpg", "isAccessibleForFree": True,
        "license": "https://www.gnu.org/licenses/gpl-3.0.html",
    }
    return f"""<!doctype html>
<html lang="{lang}"><head>
<meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Downstage — {t[0]}</title><meta name="description" content="{t[1]}">
<link rel="canonical" href="{canonical}">
{alternates}
<meta property="og:title" content="Downstage — {t[0]}"><meta property="og:type" content="website">
<meta property="og:description" content="{t[1]}"><meta property="og:url" content="{canonical}">
<meta property="og:image" content="{BASE}/downstage.jpg"><meta property="og:image:alt" content="{t[6]}">
<meta name="twitter:card" content="summary_large_image"><meta name="theme-color" content="#150f0c">
<link rel="stylesheet" href="/styles.css"><script type="application/ld+json">{json.dumps(info)}</script>
</head><body>
<header><a class="brand" href="{PATHS[lang]}">DOWNSTAGE</a>
<nav><a href="#install">{t[3]}</a><a href="#dev">{t[4]}</a><a href="{REPO}/tree/{REF}">GitHub ↗</a></nav></header>
<main><article><div><small>{t[5]} &nbsp; / &nbsp; v{version}</small>
<h1>{t[0]}</h1><p>{t[1]}</p>
<a class="download" href="/Downstage.apk" download>↓ &nbsp;{t[2]}</a>
<aside>Android TV 8+ &nbsp; · &nbsp; {round(release['size']/1024)} KiB</aside></div>
<a href="/downstage.jpg"><img width="1920" height="1080" src="/downstage.webp" alt="{t[6]}"></a>
</article><nav class="langs">{languages}</nav>
{''.join(sections)}
<section><h2>SHA-256</h2><div><code>{release['sha256']}</code>
<p><a href="/latest.json">latest.json</a> · <a href="/llms.txt">llms.txt</a></p></div></section>
</main><footer>Downstage &nbsp; / &nbsp; GPL-3.0 &nbsp; / &nbsp; Kotlin</footer></body></html>
"""


def build(dest, apk):
    manifest = ET.parse("Android/AndroidManifest.xml").getroot()
    ns = "{http://schemas.android.com/apk/res/android}"
    version = manifest.attrib[ns + "versionName"]
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise ValueError("Invalid version name")
    release = dict(versionCode=int(manifest.attrib[ns + "versionCode"]), versionName=version,
                   size=apk.stat().st_size, sha256=hashlib.sha256(apk.read_bytes()).hexdigest())
    if not 0 < release["size"] < 25 * 1024 * 1024:
        raise ValueError("APK is outside the release size budget")
    dest.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(apk, dest / "Downstage.apk")
    for name in ("_headers", "styles.css", "downstage.webp", "downstage.jpg"):
        shutil.copyfile(SOURCE / name, dest / name)
    (dest / "latest.json").write_text(json.dumps(release) + "\n")
    sitemap = ET.Element("urlset", xmlns="http://www.sitemaps.org/schemas/sitemap/0.9")
    for lang, path in PATHS.items():
        folder = dest / path.strip("/")
        folder.mkdir(exist_ok=True)
        (folder / "index.html").write_text(page(lang, release), encoding="utf-8")
        ET.SubElement(ET.SubElement(sitemap, "url"), "loc").text = BASE + path
    ET.ElementTree(sitemap).write(dest / "sitemap.xml", encoding="utf-8", xml_declaration=True)
    (dest / "robots.txt").write_text(f"User-agent: *\nAllow: /\nSitemap: {BASE}/sitemap.xml\n")
    (dest / "404.html").write_text('<a href="/">Downstage</a>')
    links = "\n".join(f"- [{LANGS[k]}]({BASE}{v})" for k, v in PATHS.items())
    (dest / "llms.txt").write_text(f"""# Downstage

> Free native Kotlin app launcher for Android TV 8+ and Google TV. Version {version} is a preview.
> Opens alongside the existing launcher. Default Home replacement and pinning are planned.
> Includes a glass dock, animated desert wallpaper, remote navigation and verified startup updates.

## Guides
{links}

## Developers
- [Source and build guide]({REPO}/tree/{REF})
- [Roadmap]({REPO}/blob/{REF}/plan.md)
- [Release metadata]({BASE}/latest.json)
- [Signed APK]({BASE}/Downstage.apk)
""", encoding="utf-8")


if __name__ == "__main__":
    build(Path(sys.argv[1]), Path(sys.argv[2]))
