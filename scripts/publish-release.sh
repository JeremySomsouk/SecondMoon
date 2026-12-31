#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
case ${1:-} in
    --prepare) ;;
    --publish)
        go run ./scripts/site --check-release-version
        ;;
    *) echo "Usage: $0 --prepare | --publish" >&2; exit 2 ;;
esac
test -s scripts/release-cert.sha256
./scripts/build-android.sh --release
stage=$(mktemp -d "$PWD/.build/site.XXXXXX")
trap 'rm -rf "$stage"' EXIT
go run ./scripts/site "$stage" dist/SecondMoon.apk
go run ./scripts/check-site "$stage"
if [[ ${1:-} == --prepare ]]; then
    echo "Local preview in dist/public/"
    mkdir -p dist/public
    cp -R "$stage/." dist/public/
    exit 0
fi
"${WRANGLER:-wrangler}" pages deploy "$stage" --project-name secondmoon --branch muadib \
    --commit-dirty=true --commit-message "Second Moon TV release"
