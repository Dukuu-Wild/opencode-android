#!/data/data/com.termux/files/usr/bin/bash
# Phase 1c: confirm SIGILL root cause (ARMv8.0, no LSE atomics) and test JIT-off fallback.
# Run: bash /sdcard/Download/phase1c-termux-test.sh 2>&1 | tee /sdcard/Download/phase1c-result.txt

echo "=== CPU features (expect NO 'atomics' flag = ARMv8.0) ==="
grep -m1 Features /proc/cpuinfo
grep -E 'CPU part|CPU architecture' /proc/cpuinfo | sort -u

echo
echo "=== serve with JIT disabled (BUN_JSC_useJIT=0) ==="
cat > "$PREFIX/tmp/guest-nojit.sh" <<'GEOF'
cd /root
BUN_JSC_useJIT=0 OPENCODE_SERVER_PASSWORD=p1c ./opencode serve --port 4096 --hostname 127.0.0.1 >/tmp/serve-nojit.log 2>&1 &
SPID=$!
UP=""
i=0
while [ $i -lt 45 ]; do
  sleep 2; i=$((i+1))
  kill -0 $SPID 2>/dev/null || { echo "server process died at t=$((i*2))s"; break; }
  if curl -fsS -u opencode:p1c http://127.0.0.1:4096/doc -o /tmp/doc.json 2>/dev/null; then UP="$((i*2))s"; break; fi
done
if [ -n "$UP" ]; then
  echo "VERDICT serve-nojit: PASS — reachable after $UP, /doc size: $(wc -c < /tmp/doc.json) bytes"
  MPID=$(pgrep -f 'opencode' | head -1)
  [ -n "$MPID" ] && grep -E 'VmRSS|VmHWM' /proc/$MPID/status
else
  echo "VERDICT serve-nojit: FAIL"
fi
echo "--- serve-nojit.log tail ---"
tail -15 /tmp/serve-nojit.log
kill $SPID 2>/dev/null
GEOF
proot-distro login alpine --shared-tmp -- sh /tmp/guest-nojit.sh

echo
echo "=== DONE phase1c ==="
