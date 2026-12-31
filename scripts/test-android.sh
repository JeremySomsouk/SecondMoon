#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

compiler=${KOTLINC:-$(command -v kotlinc || true)}
compiler=${compiler:-/Applications/Android Studio.app/Contents/plugins/Kotlin/kotlinc/bin/kotlinc}
if [[ ! -f "$compiler" ]]; then
    echo 'Install Kotlin/JVM or set KOTLINC to the Kotlin/JVM compiler.' >&2
    exit 1
fi

mkdir -p .build
stage=$(mktemp -d "$PWD/.build/test.XXXXXX")
trap 'rm -rf "$stage"' EXIT

bash "$compiler" -jvm-target 1.8 -Werror -include-runtime \
    -d "$stage/tests.jar" \
    Android/src/app/secondmoon/tv/MiniJson.kt \
    Android/src/app/secondmoon/tv/AtomicFileStore.kt \
    Android/src/app/secondmoon/tv/CatalogModel.kt \
    Android/src/app/secondmoon/tv/LayoutState.kt \
    Android/src/app/secondmoon/tv/LayoutCodec.kt \
    Android/src/app/secondmoon/tv/PinHasher.kt \
    Android/src/app/secondmoon/tv/PrivacyModel.kt \
    Android/src/app/secondmoon/tv/PrivacyCodec.kt \
    Android/src/app/secondmoon/tv/AppearanceModel.kt \
    Android/src/app/secondmoon/tv/AppearanceCodec.kt \
    Android/src/app/secondmoon/tv/SandwalkModel.kt \
    Android/src/app/secondmoon/tv/SandwalkCodec.kt \
    Android/src/app/secondmoon/tv/ControlCenterModel.kt \
    Android/src/app/secondmoon/tv/RecoveryModel.kt \
    Android/src/app/secondmoon/tv/RecoveryCodec.kt \
    Android/src/app/secondmoon/tv/BackupModel.kt \
    Android/src/app/secondmoon/tv/BackupCodec.kt \
    Android/src/app/secondmoon/tv/IdleModel.kt \
    Android/test/app/secondmoon/tv/*.kt

java -cp "$stage/tests.jar" app.secondmoon.tv.LayoutAndCatalogTestKt
java -cp "$stage/tests.jar" app.secondmoon.tv.PrivacyTestKt
java -cp "$stage/tests.jar" app.secondmoon.tv.AppearanceTestKt
java -cp "$stage/tests.jar" app.secondmoon.tv.SandwalkTestKt
java -cp "$stage/tests.jar" app.secondmoon.tv.ControlCenterTestKt
java -cp "$stage/tests.jar" app.secondmoon.tv.RecoveryTestKt
java -cp "$stage/tests.jar" app.secondmoon.tv.BackupTestKt
java -cp "$stage/tests.jar" app.secondmoon.tv.IdleTestKt
java -cp "$stage/tests.jar" app.secondmoon.tv.HardeningTestKt
