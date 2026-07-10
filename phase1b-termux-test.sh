#!/data/data/com.termux/files/usr/bin/bash
# Phase 1b: fix guest deps (libstdc++/libgcc) and retry the critical opencode tests.
# Run: bash /sdcard/Download/phase1b-termux-test.sh 2>&1 | tee /sdcard/Download/phase1b-result.txt

note() { echo; echo "=== $1 ==="; }

note "STEP A: add libstdc++ + libgcc to Alpine guest (the missing deps)"
proot-distro login alpine -- sh -c 'apk add --no-cache libstdc++ libgcc && echo APK-OK'

note "STEP B: opencode --version — the real Bun-on-kernel-3.10 test"
T0=$(date +%s)
proot-distro login alpine -- sh -c 'cd /root && ./opencode --version'
RC=$?
echo "VERDICT bun-under-proot: rc=$RC in $(( $(date +%s) - T0 ))s  [rc=0 means PASS]"

note "STEP C: opencode serve + in-guest reachability + memory"
cat > "$PREFIX/tmp/guest-serve.sh" <<'GEOF'
cd /root
OPENCODE_SERVER_PASSWORD=p1btest ./opencode serve --port 4096 --hostname 127.0.0.1 >/tmp/serve.log 2>&1 &
SPID=$!
UP=""
i=0
while [ $i -lt 40 ]; do
  sleep 2; i=$((i+1))
  if curl -fsS -u opencode:p1btest http://127.0.0.1:4096/doc -o /tmp/doc.json 2>/dev/null; then UP="$((i*2))s"; break; fi
done
if [ -n "$UP" ]; then
  echo "VERDICT serve: PASS — reachable after $UP, /doc size: $(wc -c < /tmp/doc.json) bytes"
  MPID=$(pgrep -f 'opencode' | head -1)
  [ -n "$MPID" ] && grep -E 'VmRSS|VmHWM' /proc/$MPID/status
else
  echo "VERDICT serve: FAIL — not reachable after 80s"
fi
echo "--- serve.log tail ---"
tail -20 /tmp/serve.log
kill $SPID 2>/dev/null
GEOF
proot-distro login alpine --shared-tmp -- sh /tmp/guest-serve.sh

note "DONE phase1b"
