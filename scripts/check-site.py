"""Check the staged APK and all localized pages without contacting production."""
import hashlib
import json
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

root = Path(sys.argv[1])
release = json.loads((root / "latest.json").read_text())
apk = (root / "SecondMoon.apk").read_bytes()
assert len(apk) == release["size"]
assert hashlib.sha256(apk).hexdigest() == release["sha256"]
urls = [e.text for e in ET.parse(root / "sitemap.xml").iterfind(".//{*}loc")]
assert len(set(urls)) == 6
for url in urls:
    relative = url.split(".dev/", 1)[1]
    html = (root / relative / "index.html").read_text()
    assert f'rel="canonical" href="{url}"' in html
    assert html.count('rel="alternate" hreflang=') == 7
    assert all(f'href="{other}"' in html for other in urls)
    assert 'href="/SecondMoon.apk"' in html
    assert release["sha256"] in html
    assert release["versionName"] in html
    assert "noindex" not in html.lower()
assert "noindex" not in (root / "_headers").read_text().split("/latest.json")[0]
print(f"Verified {len(urls)} languages and APK {release['versionName']}")
