#!/data/data/com.termux/files/usr/bin/bash
# Phase 1 smoke test: opencode (linux-arm64-musl) under proot/Alpine on Android.
# Run inside Termux:  bash /sdcard/Download/phase1-termux-test.sh 2>&1 | tee /sdcard/Download/phase1-result.txt
# Safe: only touches Termux private storage + /sdcard/Download/oc-test-project.

OC_VERSION="1.17.17"
OC_URL="https://registry.npmjs.org/opencode-linux-arm64-musl/-/opencode-linux-arm64-musl-${OC_VERSION}.tgz"
PORT=4096
PASS="phase1-$(head -c4 /dev/urandom | od -An -tx1 | tr -d ' \n')"
PROJ_HOST="/sdcard/Download/oc-test-project"
RESULTS=""

note() { echo; echo "=== $1 ==="; }
verdict() { RESULTS="${RESULTS}$1: $2"$'\n'; echo "VERDICT $1: $2"; }

note "STEP 0: environment"
uname -a
echo "PAGE_SIZE=$(getconf PAGE_SIZE)"
getprop ro.build.version.release 2>/dev/null && getprop ro.product.model 2>/dev/null
echo "Termux storage: $(ls -d /sdcard/Download 2>/dev/null || echo 'NOT ACCESSIBLE - run termux-setup-storage first!')"

note "STEP 1: install proot-distro + curl (Termux side)"
yes | pkg update >/dev/null 2>&1
pkg install -y proot-distro curl procps >/dev/null 2>&1 || pkg install -y proot-distro curl procps
proot-distro install alpine 2>&1 | tail -2 || echo "(alpine possibly already installed — ok)"

note "STEP 2: guest setup — packages, DNS, download opencode ${OC_VERSION}"
T0=$(date +%s)
proot-distro login alpine -- sh -c '
  set -x
  cat /etc/resolv.conf
  apk add --no-cache curl git bash coreutils ca-certificates >/dev/null || apk add curl git bash coreutils ca-certificates
  cd /root
  if [ ! -x ./opencode ]; then
    curl -fsSL -o oc.tgz "'"$OC_URL"'" || exit 41
    tar xzf oc.tgz && mv package/bin/opencode . && chmod +x opencode && rm -rf package oc.tgz
  fi
  ls -la opencode
'
RC=$?
[ $RC -eq 0 ] && verdict "guest-setup" "PASS ($(( $(date +%s) - T0 ))s)" || verdict "guest-setup" "FAIL rc=$RC"

note "STEP 3: opencode --version under proot   <-- THE critical Bun-runtime test"
T0=$(date +%s)
OUT=$(proot-distro login alpine -- sh -c 'cd /root && ./opencode --version' 2>&1)
RC=$?
echo "$OUT"
if [ $RC -eq 0 ]; then
  verdict "bun-under-proot" "PASS — version '$OUT' in $(( $(date +%s) - T0 ))s"
else
  verdict "bun-under-proot" "FAIL rc=$RC — likely seccomp/syscall issue; see output above. STOP: pivot to Approach B."
fi

note "STEP 4: bind-mount /sdcard project folder"
mkdir -p "$PROJ_HOST"
echo "# Test Project" > "$PROJ_HOST/README.md"
proot-distro login alpine --bind "$PROJ_HOST:/project" -- sh -c \
  'ls -la /project && echo "written-from-guest" > /project/write-test.txt && cat /project/write-test.txt'
if [ -f "$PROJ_HOST/write-test.txt" ]; then
  verdict "sdcard-bind-mount" "PASS — guest writes visible on /sdcard"
else
  verdict "sdcard-bind-mount" "FAIL — write from guest not visible on host"
fi

note "STEP 5: opencode serve + reachability from Termux host side"
proot-distro login alpine --bind "$PROJ_HOST:/project" -- sh -c \
  "cd /project && OPENCODE_SERVER_PASSWORD=$PASS /root/opencode serve --port $PORT --hostname 127.0.0.1" &
SERVE_PID=$!
T0=$(date +%s)
UP=""
for i in $(seq 1 30); do
  sleep 2
  if curl -fsS -u "opencode:$PASS" "http://127.0.0.1:$PORT/doc" -o /tmp/doc.json 2>/dev/null; then UP=1; break; fi
done
if [ -n "$UP" ]; then
  verdict "serve-shared-netns" "PASS — /doc reachable from Termux in $(( $(date +%s) - T0 ))s, spec size $(wc -c < /tmp/doc.json) bytes"
  head -c 200 /tmp/doc.json; echo
else
  verdict "serve-shared-netns" "FAIL — server not reachable after 60s"
fi

note "STEP 6: memory footprint"
ps aux 2>/dev/null | head -1
ps aux 2>/dev/null | grep -E 'opencode|proot' | grep -v grep
RSS_KB=$(ps aux 2>/dev/null | grep '[o]pencode serve' | awk '{s+=$6} END {print s}')
[ -n "$RSS_KB" ] && verdict "rss" "opencode serve RSS ~$(( RSS_KB / 1024 )) MB" || verdict "rss" "could not measure"

note "STEP 7: (optional) real agent turn — runs only if ANTHROPIC_API_KEY is exported"
if [ -n "$ANTHROPIC_API_KEY" ]; then
  T0=$(date +%s)
  proot-distro login alpine --bind "$PROJ_HOST:/project" -- sh -c \
    "cd /project && ANTHROPIC_API_KEY=$ANTHROPIC_API_KEY /root/opencode run 'Read README.md and write a one-line summary of it into summary.md'" 2>&1 | tail -5
  if [ -f "$PROJ_HOST/summary.md" ]; then
    verdict "agent-turn+env-key" "PASS in $(( $(date +%s) - T0 ))s — summary.md created; ANTHROPIC_API_KEY honored"
    cat "$PROJ_HOST/summary.md"
  else
    verdict "agent-turn+env-key" "FAIL — no summary.md (env key not picked up? check output; try auth.json)"
  fi
else
  verdict "agent-turn+env-key" "SKIPPED (export ANTHROPIC_API_KEY before running to enable)"
fi

note "STEP 8: 2-minute stability watch (phantom-process-killer smoke check)"
ALIVE=1
for i in 1 2 3 4; do
  sleep 30
  if ! curl -fsS -u "opencode:$PASS" "http://127.0.0.1:$PORT/doc" -o /dev/null 2>/dev/null; then ALIVE=""; break; fi
  echo "  t+$(( i * 30 ))s: alive"
done
[ -n "$ALIVE" ] && verdict "stability-2min" "PASS" || verdict "stability-2min" "FAIL — server died (check dmesg/logcat for sig9/phantom killer)"

kill $SERVE_PID 2>/dev/null; pkill -f 'opencode serve' 2>/dev/null

note "SUMMARY"
printf '%s' "$RESULTS"
echo "Full log: /sdcard/Download/phase1-result.txt — pull with: adb pull /sdcard/Download/phase1-result.txt"
