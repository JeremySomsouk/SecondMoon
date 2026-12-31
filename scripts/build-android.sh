#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

case ${1:-} in
    --release) output=dist/SecondMoon.apk; keydir="$PWD/.android-signing" ;;
    "") output=dist/SecondMoon-dev.apk; keydir="$PWD/.build/dev-key" ;;
    *) echo "Usage: $0 [--release]" >&2; exit 2 ;;
esac
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/homebrew/share/android-commandlinetools}}
if [[ ! -d "$sdk" && -d /opt/homebrew/share/android-commandlinetools ]]; then
    sdk=/opt/homebrew/share/android-commandlinetools
fi
tools="$sdk/build-tools/36.0.0"
platform="$sdk/platforms/android-36/android.jar"
compiler=${KOTLINC:-$(command -v kotlinc || true)}
compiler=${compiler:-/Applications/Android Studio.app/Contents/plugins/Kotlin/kotlinc/bin/kotlinc}
if [[ ! -f "$platform" || ! -x "$tools/d8" || ! -x "$tools/aapt2" ||
      ! -x "$tools/zipalign" || ! -x "$tools/apksigner" ]]; then
    echo 'Set ANDROID_HOME to an SDK with platforms;android-36 and build-tools;36.0.0.' >&2
    exit 1
fi
if [[ ! -f "$compiler" ]]; then
    echo 'Install Kotlin/JVM or set KOTLINC to the Kotlin/JVM compiler.' >&2
    exit 1
fi

mkdir -p .build "$(dirname "$output")"
stage=$(mktemp -d "$PWD/.build/android.XXXXXX")
trap 'rm -rf "$stage"' EXIT
mkdir "$stage/dex"
"$tools/aapt2" compile --dir Android/res -o "$stage/resources.zip"
"$tools/aapt2" link -I "$platform" --manifest Android/AndroidManifest.xml \
    --java "$stage/gen" -o "$stage/app.apk" "$stage/resources.zip"
javac --release 11 -d "$stage/classes" "$stage"/gen/app/secondmoon/tv/R.java
bash "$compiler" -jvm-target 1.8 -Werror -classpath "$platform:$stage/classes" -include-runtime \
    -d "$stage/app.jar" Android/src/app/secondmoon/tv/*.kt
jar uf "$stage/app.jar" -C "$stage/classes" .
java -cp "$tools/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 26 \
    --lib "$platform" --pg-conf scripts/shrink.pro --output "$stage/dex" "$stage/app.jar"
(cd "$stage/dex" && zip -q -0 "$stage/app.apk" classes*.dex)
"$tools/zipalign" -P 16 -f 4 "$stage/app.apk" "$stage/aligned.apk"

(
    umask 077
    mkdir -p "$keydir"
    if [[ ! -f "$keydir/secondmoon.p12" ]]; then
        if [[ ${1:-} == --release && -f scripts/release-cert.sha256 ]]; then
            echo "Restore the Second Moon signing key before building a release." >&2
            exit 1
        fi
        if [[ ! -f "$keydir/password" ]]; then openssl rand -hex 32 > "$keydir/password"; fi
        keytool -genkeypair -noprompt -keystore "$keydir/secondmoon.p12" -storetype PKCS12 \
            -storepass:file "$keydir/password" -alias secondmoon -keyalg RSA -keysize 3072 \
            -validity 10000 -dname 'CN=Second Moon Local'
    fi
)
"$tools/apksigner" sign --ks "$keydir/secondmoon.p12" --ks-pass "file:$keydir/password" \
    --out "$stage/SecondMoon.apk" "$stage/aligned.apk"
"$tools/apksigner" verify --verbose "$stage/SecondMoon.apk"
"$tools/zipalign" -P 16 -c 4 "$stage/SecondMoon.apk"
cert=$("$tools/apksigner" verify --print-certs "$stage/SecondMoon.apk" |
    awk '/certificate SHA-256 digest:/ {print $NF}')
if [[ ${1:-} == --release && -f scripts/release-cert.sha256 && "$cert" != "$(<scripts/release-cert.sha256)" ]]; then
    echo "Unexpected release signing certificate." >&2
    exit 1
fi
mv "$stage/SecondMoon.apk" "$output"
echo "$output"
