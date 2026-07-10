#!/data/data/com.termux/files/usr/bin/bash
# Phase 1d: rung 2 — Baseline JIT on, optimizing tiers (DFG/FTL) off.
# Run: bash /sdcard/Download/phase1d-termux-test.sh 2>&1 | tee /sdcard/Download/phase1d-result.txt

echo "=== cleanup: kill any leftover opencode/serve processes ==="
pkill -f 'opencode' 2>/dev/null
sleep 2
pkill -9 -f 'opencode' 2>/dev/null
ps -e 2>/dev/null | grep -c opencode

echo
echo "=== serve with BUN_JSC_useDFGJIT=0 BUN_JSC_useFTLJIT=0 (baseline JIT only) ==="
cat > "$PREFIX/tmp/guest-tier2.sh" <<'GEOF'
cd /root
BUN_JSC_useDFGJIT=0 BUN_JSC_useFTLJIT=0 OPENCODE_SERVER_PASSWORD=p1d \
  ./opencode serve --port 4096 --hostname 127.0.0.1 >/tmp/serve-tier2.log 2>&1 &
SPID=$!
T0=$(date +%s)
UP=""
i=0
while [ $i -lt 24 ]; do          # 24 x (10s sleep + <=15s curl) => up to ~5 min budget
  sleep 10; i=$((i+1))
  if ! kill -0 $SPID 2>/dev/null; then
    echo "SERVER PROCESS DIED at t=$(( $(date +%s) - T0 ))s"
    break
  fi
  if curl -fsS --max-time 15 -u opencode:p1d http://127.0.0.1:4096/doc -o /tmp/doc.json 2>/dev/null; then
    UP=$(( $(date +%s) - T0 )); break
  fi
  echo "  t=$(( $(date +%s) - T0 ))s: not ready yet"
done
if [ -n "$UP" ]; then
  echo "VERDICT serve-tier2: PASS — /doc OK after ${UP}s, size $(wc -c < /tmp/doc.json) bytes"
  MPID=$(pgrep -f 'opencode' | head -1)
  [ -n "$MPID" ] && grep -E 'VmRSS|VmHWM' /proc/$MPID/status
  T1=$(date +%s)
  curl -fsS --max-time 30 -u opencode:p1d http://127.0.0.1:4096/doc -o /dev/null 2>/dev/null \
    && echo "second /doc request: $(( $(date +%s) - T1 ))s (warm)"
else
  echo "VERDICT serve-tier2: FAIL"
fi
echo "--- serve-tier2.log tail ---"
tail -25 /tmp/serve-tier2.log
kill $SPID 2>/dev/null; sleep 1; kill -9 $SPID 2>/dev/null
GEOF
proot-distro login alpine --shared-tmp -- sh /tmp/guest-tier2.sh

echo
echo "=== DONE phase1d ==="
