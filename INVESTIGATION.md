# Pre-Development Investigation — OpenCode Android APK

Companion to [TASK-android-opencode-apk.md](TASK-android-opencode-apk.md). Goal: retire the §11 risks **before** writing app code. Phases are ordered so the riskiest questions get answered by the cheapest experiments.

## Safety Ground Rules (main phone!)

Everything below stays at the **unprivileged app level**. Explicitly allowed:
- Enabling Developer options + USB debugging (reversible toggle; disable afterwards)
- Installing Termux and (Phase 2) one debug APK — both uninstall cleanly, all data in app-private storage
- `adb shell getprop / pm / am / logcat`, `adb install`, `adb push` to /sdcard

Explicitly **forbidden** (never needed for this project):
- ❌ `fastboot`, bootloader/OEM unlocking, rooting, flashing anything
- ❌ `adb root`, writing to system partitions, changing global device settings
- ❌ Disabling security features (Play Protect prompts are expected for sideloaded APKs — "install anyway" is fine, that's the normal sideload flow)

Worst realistic outcome of this plan: ~1.5 GB of storage used temporarily and a battery dent — both undone by uninstalling Termux.

---

## Phase 0 — PC-only checks ✅ DONE 2026-07-09

| # | Question (risk from TASK §11/§13) | Result |
|---|---|---|
| 0.1 | Does a **musl arm64** OpenCode build exist? | ✅ **YES** — `opencode-linux-arm64-musl` (npm + GitHub asset), tested version **v1.17.17**, 67 MB tgz. → **Alpine minirootfs path confirmed** (~3 MB base) |
| 0.2 | ELF properties of the binary | ✅ ELF64 AArch64, **non-PIE (ET_EXEC)** — confirms it can never run as a plain Android process; interpreter = `/lib/ld-musl-aarch64.so.1` (exactly what Alpine provides); dynamic, not static |
| 0.3 | **16 KB page-size** compatibility | ✅ **SAFE** — all PT_LOAD segments aligned 0x10000 (64 KB). Risk retired for this pin; re-check per version bump (script: `scratchpad/elfinfo.py`, keep a copy in `ci/`) |
| 0.4 | proot binary availability | ✅ Termux packages: `proot_5.1.107.83_aarch64.deb` (fresh, 2026-07). For embedding in our own APK: `green-green-avk/build-proot-android` (static, prefix-independent, built for exactly this use case; older but proot is slow-moving). Final build: compile our own in CI |
| 0.5 | Does `opencode serve` ship a web UI? | ❌ **API-only** (OpenAPI 3.1 spec at `/doc`, REST + event stream). → **Native/own chat UI is required from day one**; WebView-to-opencode-UI option is dead. oc-remote/opencode-mobile remain the API references |
| 0.6 | Localhost server security | ✅ Better than hoped: **HTTP Basic Auth built in** via `OPENCODE_SERVER_PASSWORD` (user defaults to `opencode`); binds 127.0.0.1:4096 by default. App generates a per-session password |
| 0.7 | API key configuration | Credentials live in `~/.local/share/opencode/auth.json` (written by `/connect`); provider env vars supported but `ANTHROPIC_API_KEY` pickup not explicitly documented → **verify in Phase 1** (test env var first; fall back to writing auth.json) |

**Downloaded artifacts** (scratchpad): `oc-musl.tgz` (v1.17.17), extracted `package/bin/opencode`, `elfinfo.py`.

**Note:** direct downloads from `github.com/.../releases/download/...` fail on this PC's network (transparent proxy, TLS reset / 504). npm registry (`registry.npmjs.org`) works — use it as the artifact source in scripts, or download release assets on the phone/CI.

---

## Phase 1 — Termux smoke test (needs phone, ~30–45 min, safe)

**Proves/kills:** Risk 3 (Bun runtime vs Android kernel seccomp under proot — the only remaining *fatal-class* risk), plus DNS, RAM footprint, startup time, network namespace sharing, storage bind-mount, env-var key pickup.

**Does NOT prove:** the SELinux/targetSdk-35 exec question — Termux targets SDK 28. That's Phase 2.

### User steps (manual, one-time)
1. Install **Termux from GitHub releases** (https://github.com/termux/termux-app/releases, `termux-app_*arm64-v8a.apk` or universal) — *not* the Play Store build (different targetSdk/exec behavior would contaminate the test).
2. Enable **Developer options** (Settings → About → tap Build number ×7) → enable **USB debugging**.
3. Connect USB, choose "File transfer" if asked, accept the ADB RSA fingerprint prompt (check "always allow from this computer").
4. Open Termux once, run `termux-setup-storage`, grant the permission (lets the test read the script from /sdcard and test a real /sdcard bind-mount).

### Agent-driven steps (from this PC)
```
adb devices                                    # confirm device visible
adb shell getprop ro.build.version.release     # Android version
adb shell getprop ro.product.model
adb shell getconf PAGE_SIZE                    # 4096 or 16384
adb push phase1-termux-test.sh /sdcard/Download/
```
Then the **single line the user pastes into Termux**:
```
bash /sdcard/Download/phase1-termux-test.sh 2>&1 | tee /sdcard/Download/phase1-result.txt
```
Result comes back via `adb pull /sdcard/Download/phase1-result.txt`.

### Pass criteria
- [ ] `opencode --version` prints v1.17.17 inside Alpine-under-proot
- [ ] `opencode serve` starts; `curl http://127.0.0.1:4096/doc` succeeds **from Termux host side** (outside proot) with Basic Auth → shared network namespace confirmed
- [ ] RSS of the opencode process recorded (expect 200–500 MB)
- [ ] Cold start time to first successful `/doc` response recorded
- [ ] Bind-mounted `/sdcard/Download/oc-test-project` visible and writable from inside the guest
- [ ] (optional, needs API key) one real agent turn: create `summary.md` in the bind-mounted folder; also answers whether `ANTHROPIC_API_KEY` env is honored
- [ ] No `signal 9` kills during a 10-minute idle serve (first phantom-process-killer datapoint)

### Fail modes and meaning
- Crash with `Operation not permitted` / seccomp / `io_uring` errors at startup → Risk 3 is real → pivot to Approach B (glibc-loader) investigation before any app code.
- DNS failures → confirm resolv.conf workaround (script handles it; note for RootfsInstaller).
- OOM kill on serve → RAM floor higher than expected; document minimum device RAM.

---

## Phase 2 — targetSdk-35 probe APK (needs phone, ~1 day of work, safe)

**Proves/kills:** Risk 1 — the §8 step-0 gate: can our own app (targetSdk 35) exec `libproot.so` from `nativeLibraryDir` and run the rootfs via proot's loader under current SELinux?

Minimal probe app (no UI polish — one button, one log view):
1. `jniLibs/arm64-v8a/libproot.so` ← static proot from green-green-avk/build-proot-android (final product compiles its own in CI); `useLegacyPackaging = true`.
2. Assets: Alpine minirootfs + opencode binary (reuse the Phase 1 rootfs tarball to keep APK small — or extract on first run from a pushed file to avoid a 70 MB debug APK).
3. On button press: extract rootfs → exec proot → run `opencode --version`, then `opencode serve` → HTTP GET `/doc` from the app's own OkHttp client → print everything to the log view.
4. Run it twice: app in foreground, then backgrounded 15 min with a `specialUse` FGS (early phantom-killer + Doze datapoint).

Pass = green light for full development. Fail (SELinux denial in logcat: `avc: denied { execute_no_trans }` etc.) = drop to `targetSdk 28` (Termux model, fine for F-Droid) and re-test — everything else in the TASK survives.

Install/uninstall via `adb install -r probe.apk` / `adb uninstall` — no device risk; it's an ordinary debug app.

---

## Phase 3 — measurements & decisions (piggybacks on Phase 1/2 artifacts)

- [ ] Battery: % drop over 1 h idle serve + over one heavy agent session
- [ ] Thermals during a long turn
- [ ] proot overhead feel: `git status`, `grep -r` on a realistic project inside vs outside guest
- [ ] auth.json exact schema for v1.17.17 (capture the file after a `/connect` on-device, or from source)
- [ ] Chat UI decision: enumerate the v1.17.17 API surface from `/doc` (OpenAPI spec) → estimate native Compose chat vs bundled-HTML WebView effort
- [ ] Rootfs size after `apk add git bash coreutils ca-certificates` + opencode → real APK size estimate

**Exit criteria for "move to development":** Phase 1 pass + Phase 2 pass + APK size estimate < 100 MB. Then update TASK §13 open questions with answers and start with the wizard + ProotRuntime.

---

## Result Log

| Date | Phase | Device | Result |
|---|---|---|---|
| 2026-07-09 | 0 | — (PC) | ✅ All checks pass; musl build exists; 16 KB-safe; serve=API-only; Basic Auth available |
| 2026-07-09 | 1 | SO-02J (Xperia X Compact, Android 8.0, kernel 3.10, SD650/ARMv8.0, 2.9 GB RAM) | ✅ Architecture validated end-to-end; ⚠️ ARMv8.0 CPU quirk in `serve` (details below) |
| 2026-07-09 | 1c | SO-02J | ❌ Rung 1 (`BUN_JSC_useJIT=0`, full JIT off) impractical: all 8 cores pegged >10 min without ever answering — interpreter-only too slow for the ~180 MB JS bundle |
| 2026-07-09 | 1d | SO-02J | ✅ **Rung 2 VERIFIED**: `BUN_JSC_useDFGJIT=0 BUN_JSC_useFTLJIT=0` (Baseline JIT on) → serve up, /doc (478 KB) in 23 s cold, warm requests instant, RSS ~390 MB. **ARMv8.0 compatibility mode = this.** |
| | 2 | needs Android 10+ device (SO-02J can't test W^X — restriction doesn't exist pre-10). **DEFERRED by decision 2026-07-09** — pre-release milestone via BrowserStack App Automate; worst case is a one-line `targetSdk 35→28` change, no code impact | |

### Phase 1 findings (2026-07-09, SO-02J)

**PASS — every architectural mechanism:**
- proot + Alpine guest install and run (guest-setup 23 s incl. 67 MB download over VPN)
- `opencode --version` → `1.17.17`, rc=0, 4 s — **Bun runs on kernel 3.10** (docs say 5.1+; fallbacks exist). Kernel-age risk retired.
- `/sdcard` bind-mount: guest writes visible to host ✅
- Guest DNS + HTTPS (npm registry download from inside guest) ✅
- Binary needs `libstdc++ libgcc` in the guest → **add to rootfs build script** (done in TASK §5.4 package list? verify: `apk add libstdc++ libgcc`)

**FAIL — one CPU-level issue:**
- `opencode serve` → SIGILL ("Illegal instruction") after ~6 s / RSS peak 0.26 GB. Root cause: Snapdragon 650 is ARMv8.0 —
  `/proc/cpuinfo` Features = `fp asimd evtstrm aes pmull sha1 sha2 crc32` (no `atomics`/LSE); Bun v1.3.14 JIT emits LSE.
  Not an Android/kernel/proot problem. Mitigation ladder: TASK §4.8. RESOLVED same day: rung 1 (full JIT off) is too slow to
  be usable; rung 2 (`BUN_JSC_useDFGJIT=0 BUN_JSC_useFTLJIT=0`) works — 23 s cold start, instant warm requests, ~390 MB RSS.
  App behavior: detect missing `atomics` in `/proc/cpuinfo` Features → add these two env vars in ProotRuntime. Done.

**Environment notes:**
- Termux mirrors unreachable on office network — VPN required for `pkg`/apt. CI/user-facing flows must not depend on Termux mirrors (our APK doesn't — everything is bundled).
- Termux's own curl 8.21 SIGABRTs on this device (Termux userland issue, irrelevant to our APK; guest curl works fine).
- proot warnings `sanitizing /dev/stdin|stdout|stderr: Operation not permitted` are cosmetic on Android 8.

**Test scripts:** `phase1-termux-test.sh` (full), `phase1b-termux-test.sh` (deps fix + retry), `phase1c-termux-test.sh` (cpuinfo + JIT-off serve). Driven from PC over ADB via `input text` injection — no typing on phone needed.

### Phase 2 device requirement (clarified)

The W^X/SELinux exec restriction **does not exist on Android 8/9** — SO-02J passes exec-from-filesDir trivially and proves nothing for modern devices. Phase 2 therefore needs a physical **Android 10+ (ideally 14+)** arm64 device. Zero-risk option: **BrowserStack App Automate** (already configured on this PC) — upload the probe APK to a real modern device in the cloud; main phone stays untouched. Alternative: any spare/family Android 12+ phone via the same safe ADB flow used today.
