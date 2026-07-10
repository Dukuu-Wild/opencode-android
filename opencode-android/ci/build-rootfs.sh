#!/usr/bin/env bash
# Builds the Alpine rootfs asset with the pinned opencode binary baked in.
# Run on a linux-arm64 host (or x86_64 with qemu-user-static + binfmt).
# Output: ../app/src/main/assets/rootfs.tar.gz
#
# Local-dev alternative (validated 2026-07-09): export a working rootfs from a
# device where the Termux/proot-distro smoke test passed:
#   proot-distro backup --output /sdcard/Download/alpine-oc.tar.gz alpine
#   adb pull /sdcard/Download/alpine-oc.tar.gz  → strip the proot-distro prefix if present.
set -euo pipefail

OC_VERSION="${OC_VERSION:-1.17.17}"
ALPINE_VERSION="${ALPINE_VERSION:-3.21}"
OUT="$(dirname "$0")/../app/src/main/assets/rootfs.tar.gz"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

echo "== fetch alpine minirootfs =="
MINIROOTFS="alpine-minirootfs-${ALPINE_VERSION}.0-aarch64.tar.gz"
curl -fsSL -o "$WORK/alpine.tar.gz" \
  "https://dl-cdn.alpinelinux.org/alpine/v${ALPINE_VERSION}/releases/aarch64/${MINIROOTFS}"
mkdir -p "$WORK/rootfs"
tar -xzf "$WORK/alpine.tar.gz" -C "$WORK/rootfs"

echo "== install packages (requires chroot-capable environment or proot on the build host) =="
# libstdc++ + libgcc are REQUIRED by the Bun-compiled opencode binary (verified on-device)
cp /etc/resolv.conf "$WORK/rootfs/etc/resolv.conf"
chroot "$WORK/rootfs" /bin/sh -c \
  'apk update && apk add --no-cache bash git curl ca-certificates coreutils libstdc++ libgcc'

echo "== fetch pinned opencode (musl arm64) from npm registry =="
# npm registry is used instead of GitHub releases deliberately: some networks
# (incl. the original dev machine's) block GitHub release downloads.
curl -fsSL -o "$WORK/oc.tgz" \
  "https://registry.npmjs.org/opencode-linux-arm64-musl/-/opencode-linux-arm64-musl-${OC_VERSION}.tgz"
tar -xzf "$WORK/oc.tgz" -C "$WORK"
install -m 755 "$WORK/package/bin/opencode" "$WORK/rootfs/usr/local/bin/opencode"

echo "== static Android configs =="
printf 'nameserver 8.8.8.8\nnameserver 1.1.1.1\n' > "$WORK/rootfs/etc/resolv.conf"
printf '[core]\n\tfileMode = false\n\tsymlinks = false\n[safe]\n\tdirectory = *\n' \
  > "$WORK/rootfs/etc/gitconfig"

echo "== trim =="
rm -rf "$WORK/rootfs/var/cache/apk"/* "$WORK/rootfs/usr/share/man" "$WORK/rootfs/usr/share/doc"

echo "== pack =="
mkdir -p "$(dirname "$OUT")"
tar -czf "$OUT" -C "$WORK/rootfs" .
ls -lh "$OUT"
echo "done: opencode $OC_VERSION on alpine $ALPINE_VERSION"
