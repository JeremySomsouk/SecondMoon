#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
case ${1:-} in
    --prepare) ;;
    --publish)
        python3 - <<'PYTHON'
import re
from xml.etree import ElementTree

root = ElementTree.parse("Android/AndroidManifest.xml").getroot()
version = root.attrib["{http://schemas.android.com/apk/res/android}versionName"]
if not re.fullmatch(r"[1-9][0-9]*[.][0-9]+[.][0-9]+", version):
    raise SystemExit("Private milestone. First public release is v1.0.0. Use --prepare locally.")
PYTHON
        ;;
    *) echo "Usage: $0 --prepare | --publish" >&2; exit 2 ;;
esac
test -s scripts/release-cert.sha256
./scripts/build-android.sh --release
stage=$(mktemp -d "$PWD/.build/site.XXXXXX")
trap 'rm -rf "$stage"' EXIT
python3 scripts/site.py "$stage" dist/SecondMoon.apk
python3 scripts/check-site.py "$stage"
if [[ ${1:-} == --prepare ]]; then
    echo "Local preview in dist/public/"
    mkdir -p dist/public
    cp -R "$stage/." dist/public/
    exit 0
fi
"${WRANGLER:-wrangler}" pages deploy "$stage" --project-name secondmoon --branch muadib \
    --commit-dirty=true --commit-message "Second Moon TV release"
