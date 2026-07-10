#!/usr/bin/env bash
# Obtains a static proot binary for Android arm64 and places it as libproot.so.
# Source: Termux's proot package (freshest; 5.1.107.x line) — extracted from the .deb.
# Alternative prebuilt: https://github.com/green-green-avk/build-proot-android
# Output: ../app/src/main/jniLibs/arm64-v8a/libproot.so
set -euo pipefail

OUT_DIR="$(dirname "$0")/../app/src/main/jniLibs/arm64-v8a"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

# Pin the version observed working in the Phase 1 investigation (2026-07)
PROOT_DEB="${PROOT_DEB:-proot_5.1.107.83_aarch64.deb}"
URL="https://packages.termux.dev/apt/termux-main/pool/main/p/proot/${PROOT_DEB}"

echo "== fetch $URL =="
curl -fsSL -o "$WORK/proot.deb" "$URL"

echo "== extract =="
cd "$WORK"
ar x proot.deb
tar -xf data.tar.*
# Termux layout: ./data/data/com.termux/files/usr/bin/proot (+ libtalloc dependency!)
PROOT_BIN="$(find . -type f -name proot | head -1)"
[ -n "$PROOT_BIN" ] || { echo "proot binary not found in deb"; exit 1; }

# NOTE: Termux's proot links against libtalloc from the Termux prefix. For the APK
# we need either a STATIC build (green-green-avk) or to also ship libtalloc.so and
# set LD_LIBRARY_PATH. Check linkage:
if command -v readelf >/dev/null; then
  echo "== dynamic dependencies =="
  readelf -d "$PROOT_BIN" | grep NEEDED || echo "(static — perfect)"
fi

mkdir -p "$OUT_DIR"
install -m 755 "$PROOT_BIN" "$OUT_DIR/libproot.so"
# ship libtalloc alongside if present (loaded via LD_LIBRARY_PATH=nativeLibraryDir)
LIBTALLOC="$(find . -type f -name 'libtalloc.so*' | head -1 || true)"
[ -n "$LIBTALLOC" ] && install -m 755 "$LIBTALLOC" "$OUT_DIR/libtalloc.so.2"
ls -lh "$OUT_DIR"
