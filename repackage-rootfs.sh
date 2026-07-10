#!/data/data/com.termux/files/usr/bin/bash
# Build the app's rootfs.tar.gz from the live proot-distro alpine install,
# on-device so symlinks + perms are preserved. Output: /sdcard/Download/rootfs.tar.gz
set -e
# proot-distro 5.4.x layout
ROOT="$PREFIX/var/lib/proot-distro/containers/alpine/rootfs"
[ -d "$ROOT" ] || ROOT="$PREFIX/var/lib/proot-distro/installed-rootfs/alpine"  # older layout
echo "rootfs: $ROOT"
[ -d "$ROOT" ] || { echo "FAIL: alpine rootfs not found"; echo "REPACK-EXIT=1" > /sdcard/Download/repack-done.txt; exit 1; }

# opencode → /usr/local/bin (where the app's ProotRuntime expects it)
install -Dm755 "$ROOT/root/opencode" "$ROOT/usr/local/bin/opencode"

# strip test/session cruft so the bundled rootfs is clean & reproducible
rm -rf "$ROOT/root/.cache" "$ROOT/root/.config" "$ROOT/root/.local" \
       "$ROOT/root/.ash_history" "$ROOT/root/oc.tgz" "$ROOT/root/opencode" \
       "$ROOT/root/package" "$ROOT/project" "$ROOT/write-test.txt" 2>/dev/null || true
rm -f "$ROOT/var/cache/apk/"* 2>/dev/null || true
rm -f "$ROOT/tmp/"* 2>/dev/null || true

# Android-specific config (RootfsInstaller also writes these, belt-and-suspenders)
printf 'nameserver 8.8.8.8\nnameserver 1.1.1.1\n' > "$ROOT/etc/resolv.conf"
printf '[core]\n\tfileMode = false\n\tsymlinks = false\n[safe]\n\tdirectory = *\n' > "$ROOT/etc/gitconfig"

echo "opencode present:"; ls -la "$ROOT/usr/local/bin/opencode"
echo "packing (numeric-owner, preserving symlinks)…"
cd "$ROOT"
tar czf /sdcard/Download/rootfs.tar.gz --numeric-owner .
echo "DONE size:"; ls -la /sdcard/Download/rootfs.tar.gz
echo "REPACK-EXIT=$?" > /sdcard/Download/repack-done.txt
