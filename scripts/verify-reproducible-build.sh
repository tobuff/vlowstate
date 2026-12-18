#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Baut dasselbe Release zweimal aus zwei getrennten, sauberen Kopien des
# Quellbaums (ohne Build-Artefakte/.git) und vergleicht die signierten APKs
# bitgenau. Die Signaturwerte kommen wie bei build-release.sh ausschließlich
# aus der Umgebung.
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"

if [ -n "${JAVA_HOME:-}" ]; then
  export PATH="$JAVA_HOME/bin:$PATH"
fi

: "${VLOWSTATE_KEYSTORE_FILE:?VLOWSTATE_KEYSTORE_FILE fehlt}"
: "${VLOWSTATE_KEYSTORE_PASSWORD:?VLOWSTATE_KEYSTORE_PASSWORD fehlt}"
: "${VLOWSTATE_KEY_ALIAS:?VLOWSTATE_KEY_ALIAS fehlt}"
: "${VLOWSTATE_KEY_PASSWORD:?VLOWSTATE_KEY_PASSWORD fehlt}"

export SOURCE_DATE_EPOCH="${SOURCE_DATE_EPOCH:-$(git log -1 --format=%ct 2>/dev/null || date +%s)}"

WORK="$ROOT/build/reproducible"
rm -rf "$WORK"
mkdir -p "$WORK/a" "$WORK/b"

# Bewusst ohne .git: Der Release-Build enthält keine VCS-Metadaten, daher
# müssen Git-Checkout und Quellarchiv identische APKs ergeben.
for target in a b; do
  (
    cd "$ROOT"
    tar \
      --exclude='./.git' \
      --exclude='./.gradle' \
      --exclude='./.kotlin' \
      --exclude='./build' \
      --exclude='./app/build' \
      --exclude='./local.properties' \
      --exclude='*.apk' \
      --exclude='*.aab' \
      -cf - .
  ) | (cd "$WORK/$target" && tar -xf -)
done

for target in a b; do
  echo "Baue Nachbau $target ..."
  if ! (cd "$WORK/$target" && ./scripts/build-release.sh > "$WORK/$target.log" 2>&1); then
    echo "Nachbau $target fehlgeschlagen:" >&2
    tail -80 "$WORK/$target.log" >&2
    exit 1
  fi
done

APK_A="$WORK/a/app/build/outputs/apk/release/app-release.apk"
APK_B="$WORK/b/app/build/outputs/apk/release/app-release.apk"
test -f "$APK_A"
test -f "$APK_B"

HASH_A="$(sha256sum "$APK_A" | cut -d' ' -f1)"
HASH_B="$(sha256sum "$APK_B" | cut -d' ' -f1)"
echo "Nachbau A (SOURCE_DATE_EPOCH=$SOURCE_DATE_EPOCH): $HASH_A"
echo "Nachbau B (SOURCE_DATE_EPOCH=$SOURCE_DATE_EPOCH): $HASH_B"

if [ "$HASH_A" != "$HASH_B" ]; then
  echo "FEHLER: Die beiden Release-APKs sind nicht bitgenau identisch." >&2
  echo "--- ZIP-Einträge A" >&2
  unzip -lv "$APK_A" > "$WORK/a.entries" || true
  unzip -lv "$APK_B" > "$WORK/b.entries" || true
  diff -u "$WORK/a.entries" "$WORK/b.entries" >&2 || true
  exit 1
fi

echo "Reproduzierbar: beide signierten Release-APKs haben dieselbe SHA-256-Prüfsumme."
