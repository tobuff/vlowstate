#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Baut und prüft ein signiertes Release-APK. Die Signaturwerte kommen
# ausschließlich aus der Umgebung (z. B. aus einer Datei außerhalb des
# Repositories: `source ../vlowstate-release/release.env`).
set -euo pipefail

cd "$(dirname "$0")/.."

if [ -n "${JAVA_HOME:-}" ]; then
  export PATH="$JAVA_HOME/bin:$PATH"
fi

: "${VLOWSTATE_KEYSTORE_FILE:?VLOWSTATE_KEYSTORE_FILE fehlt}"
: "${VLOWSTATE_KEYSTORE_PASSWORD:?VLOWSTATE_KEYSTORE_PASSWORD fehlt}"
: "${VLOWSTATE_KEY_ALIAS:?VLOWSTATE_KEY_ALIAS fehlt}"
: "${VLOWSTATE_KEY_PASSWORD:?VLOWSTATE_KEY_PASSWORD fehlt}"

export SOURCE_DATE_EPOCH="${SOURCE_DATE_EPOCH:-$(git log -1 --format=%ct 2>/dev/null || date +%s)}"

./gradlew --no-daemon :app:assembleRelease

APK="app/build/outputs/apk/release/app-release.apk"
test -f "$APK"

# Build-Tools 34.0.0 verwenden: laut F-Droid-Doku erzeugt apksigner aus
# Build-Tools 35 APKs, deren Signatur sich mit apksigcopier nicht zuverlässig
# auf F-Droid-Nachbauten übertragen lässt.
BUILD_TOOLS="${ANDROID_BUILD_TOOLS:-${ANDROID_HOME:?ANDROID_HOME fehlt}/build-tools/34.0.0}"
APKSIGNER="$BUILD_TOOLS/apksigner"
ZIPALIGN="$BUILD_TOOLS/zipalign"
test -x "$APKSIGNER"

"$APKSIGNER" verify --verbose --print-certs "$APK"
if [ -x "$ZIPALIGN" ]; then
  "$ZIPALIGN" -c -v 4 "$APK" > /dev/null
fi

sha256sum "$APK"
