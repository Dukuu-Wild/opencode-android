# OpenCode for Android

Single-APK Android app that runs the [OpenCode](https://github.com/sst/opencode) AI coding
agent **entirely on-device**: proot + Alpine rootfs + the official `opencode-linux-arm64-musl`
binary, a Compose onboarding wizard, and a foreground service hosting `opencode serve` on
localhost.

Design documents (in the repo root, one level up):
- `TASK-android-opencode-apk.md` — architecture, decisions, risks
- `INVESTIGATION.md` — feasibility investigation results (all mechanisms validated on a real device 2026-07-09)

## Build prerequisites

Two binary artifacts are NOT in git and must be placed before building:

1. `app/src/main/jniLibs/arm64-v8a/libproot.so` — run `ci/fetch-proot.sh` (Linux/WSL),
   or extract proot from the Termux .deb manually. If the build is dynamic, `libtalloc.so.2`
   must sit next to it (the script handles this).
2. `app/src/main/assets/rootfs.tar.gz` — run `ci/build-rootfs.sh` on a linux-arm64 host,
   **or** pull a validated rootfs from a test device:
   ```
   # on the phone (Termux, after the INVESTIGATION.md Phase 1 flow):
   proot-distro backup --output /sdcard/Download/alpine-oc.tar.gz alpine
   # on the PC:
   adb pull /sdcard/Download/alpine-oc.tar.gz
   # inspect: the tar root must be the filesystem itself (./etc, ./usr, ...).
   # proot-distro backups usually wrap it — repack stripping the prefix if needed.
   ```

Then: `./gradlew assembleDebug` (Android Studio: open `opencode-android/`).

## Device support

| Device | Status |
|---|---|
| Android 10+ / ARMv8.1+ (2018+) | primary target |
| Android 8-9 | supported (legacy storage path) |
| ARMv8.0 CPUs (2016-17, no LSE `atomics`) | auto compatibility mode: `BUN_JSC_useDFGJIT=0 BUN_JSC_useFTLJIT=0` (verified: 23 s cold start, instant warm) |
| 32-bit devices | not supported |

## On-device smoke test — PASSED (SO-02J, 2026-07-09)

Full stack validated end-to-end through the app's own UI: wizard → Start Agent → foreground
service → proot boots bundled Alpine rootfs → `opencode serve` binds 127.0.0.1:4096 → app's
HTTP health check (`GET /doc`, Basic Auth) returns the 478 KB OpenAPI spec → UI shows
**"Active — 127.0.0.1:4096"**. Three bugs found and fixed during the test:

1. **Log-reader thread crashed the app** — uncaught `InterruptedIOException` on the background
   thread draining proot's stdout. Now wrapped in try/catch (a subprocess pipe closing is normal).
2. **Stale proot temp → SIGABRT** — leftovers in `PROOT_TMP_DIR` from a crashed run made the next
   `opencode` abort instantly with no output. `ProotRuntime` now wipes the tmp dir before each start.
3. **Health check hung** — a 120 s read timeout turned the slow first request into one giant
   blocking call. Now 15 s per-probe timeout + retry loop; the first `/doc` on this CPU takes
   ~13 s (baseline-JIT compiling handlers on demand), the retry succeeds cleanly.

## Build notes / gotchas discovered

- **proot** is the static `green-green-avk/build-proot-android` aarch64 build: statically linked
  with libtalloc, needs only bionic `libc.so`/`libdl.so` (public NDK libs). Shipped as
  `libproot.so` + its helper `libproot_loader.so` (pointed to via `PROOT_LOADER`). ⚠️ This 2023
  build is **4 KB-page only** — rebuild with NDK r27+ for 16 KB-page devices (Android 15+ hardware).
- **rootfs asset MUST NOT end in `.gz`** — AAPT auto-decompresses `*.gz` assets and stores the raw
  tar (stripping the extension), which breaks gunzip reads. We ship `rootfs.tgz` + `noCompress "tgz"`.
- **Building requires a VPN** on networks with a transparent proxy: `dl.google.com` (Android Gradle
  Plugin + AndroidX) returns fake 404s otherwise. Maven Central is unaffected.
- Toolchain used: JDK 17, Gradle 8.13, AGP 8.11.1, Kotlin 2.1.0, Compose BOM 2025.02.00.

## Milestones

- [x] Feasibility investigation (Phases 0-1) — all green on SO-02J
- [x] Project scaffold: engine (ProotRuntime/RootfsInstaller/OpencodeClient/CpuFeatures), wizard, AgentService
- [x] Debug APK builds (88 MB) with proot + rootfs bundled
- [x] On-device smoke test PASSED — app reaches "Active", server live on :4096
- [x] Stop→Start restart fixed (kill lingering guest + wait for port free)
- [x] Wizard Step 4 → OpenCode Zen (default, free) + "my own API key" (BYO) option — verified on device
- [x] Settings screen — change provider/key/model on a running install (BYO available here too)
- [x] Chat UI over the HTTP API — connects, lists/creates session ("Ready"); message send wired
- [ ] **Live agent turn** (send message → LLM → file edit) — needs a valid Zen/BYO key to validate
- [ ] SSE streaming of assistant output (currently synchronous POST /session/:id/message)
- [ ] SAF fallback + DocumentsProvider (Option 2/4 from TASK §4.3)
- [ ] Phase 2 gate before release: targetSdk-35 W^X probe on Android 10+ (BrowserStack) + 16 KB proot rebuild
- [ ] Boot auto-restart (opt-in), crash auto-restart with backoff
- [ ] F-Droid metadata + reproducible rootfs build (CI, replacing the phone-export shortcut)

## Current state (2026-07-10) — FULL LOOP PROVEN

The complete product loop works on-device (SO-02J, Android 8, real OpenCode Zen key):
onboarding → storage → folder → provider (Zen/BYO) → foreground service → proot boots Alpine
rootfs → `opencode serve` on 127.0.0.1:4096 → health check → **Active** → chat connects/creates
session → **agent turn runs: LLM (free `big-pickle` model) reasons, calls its file tool, and
writes a real file into the project folder** (`hello.md` confirmed on `/storage/emulated/0/...`).
Stop→Start cycles cleanly.

**Bug found & fixed during this validation:** the wizard/settings were defaulting to a
non-existent model id (`grok-code` placeholder; a hand-typed `DefaultZen` also failed) →
`ProviderModelNotFoundError` HTTP 500. Fixes: (1) `ZEN_FREE_MODEL = "big-pickle"` (verified as
Zen's recommended free default via `/config/providers`); (2) the app now sends the model
**explicitly in each message** (`{providerID, modelID}`) so a stale `opencode.json` default can
never break chat again.

How the valid model list was obtained (reusable technique): read the server password from the
opencode process env (`run-as … cat /proc/<pid>/environ`), `adb forward tcp:14096 tcp:4096`, then
`GET /config/providers` — returns every provider's model ids and `default` (`opencode → big-pickle`).

### Polish batch 5 (2026-07-10, verified on device)
- **Table columns fixed**: content-aware FIXED width per column (every cell in a column shares the
  width, so columns align — no more zig-zag), with text WRAPPING inside cells for long content.
  Whole table still scrolls horizontally when wider than the screen.
- **Clickable .md files → in-app viewer**: `*.md` references in agent replies are now tappable
  both in prose (linkified) and in table cells (colored/clickable). Tapping opens a full-screen
  overlay that reads the file from storage and renders its markdown with the same pipeline
  (`Dialog` + custom `LocalUriHandler` intercepting an `openmd:` scheme). Verified: tapped
  `01-powerdog-12s.md` → overlay showed its rendered content.
- **Auto-retry on startup crash**: this ARMv8.0 device intermittently SIGILLs Bun's JIT at startup
  even in compat mode (`panic: Illegal instruction`). AgentService now auto-retries the start up to
  4 times (a fresh start re-JITs and usually succeeds) before showing "Agent failed". Modern CPUs
  won't hit this.

### Polish batch 1+2 (2026-07-10, verified on device)
- **Chat input/header redesign**: collapsible top bar (hides on scroll down, returns on scroll up,
  like a mobile browser); compact single-line input with no Send button when idle+empty; on focus
  the field grows and a small ↑ Send button appears above-right; a "+" reveals a hideable panel
  with a live model quick-picker (folder/effort/+file//commands are placeholders for next batches).
- **Markdown rendering** of agent replies via `multiplatform-markdown-renderer-m3` (headings,
  bold/italic, lists, code, links, tables). Required bumping Compose BOM to 1.8 (2025.06.01) —
  the lib needs the newer `BasicText` overload; on 1.7 it crashed with NoSuchMethodError.
- **Tables** (request 1.1): GFM tables are pulled out of the markdown and rendered in a custom
  horizontally-scrollable grid with a bold header row and min column widths, so wide cells aren't
  truncated on a phone. (Frozen-header/first-column stickiness deferred; tables are short.)

### Polish batch 3 (2026-07-10, verified on device)
- **Session list** in the chat top bar ("Sessions ▾"): lists all sessions (current marked "•"),
  "＋ New session" creates and switches to an empty chat, tapping a session loads its history to
  continue it. Uses GET /session, POST /session, GET /session/{id}/message.

### Polish batch 4 (2026-07-10, verified on device) — per-session folders
Decision: **curated root**, not whole-storage. proot binds the project root (`Documents/OpenCode`,
or whatever `projectPath` is) → guest `/projects`. Each new session auto-creates a subfolder
`<root>/session-N` and is bound to it via the API's `?directory=/projects/session-N` (opencode
exposes `directory` on ~118 endpoints, so folders are per-request within one server — no restart).
Verified: a file the agent created in session-3 landed in `.../demo/session-3/`, not the shared root.
- `directory` is passed on **createSession** (sets the session's folder) and **sendMessage** (agent
  operates there). **getMessages/listSessions load by id** — passing a mismatched directory to
  getMessages caused a "Connect failed" on old sessions; fixed by not sending it there.
- The panel shows the current session's 📁 folder.
- **Folder is bound at session CREATION, not per-message.** opencode calls `realPath()` on the
  session's home dir every turn and ignores a per-message `?directory` override for file tools.
  Consequences (fixed 2026-07-10):
  - A session created pointing at a non-existent folder crashes every turn with `ENOENT`. Fix:
    `ensureDir()` creates the session's folder on the host whenever a session is loaded/created.
  - The "+" panel **folder picker** now *creates a new session bound to the chosen folder* (root,
    an existing subfolder like `Балансиры`, etc.) rather than trying to redirect the current one.
    Verified: picking `Балансиры` → the agent listed that folder's real files (01-powerdog-12s.md
    1.8K, 03-kit-12s-12a.md 1.8K, 02-daly-12s.md 1.6K), rendered as a table.
  - New sessions default to root (all files visible).
- Follow-ups: rename a session's folder; bind an arbitrary external folder (extra proot `-b` + restart).

### Added 2026-07-10 (verified on device)
- **Chat history** — on opening chat, `GET /session/{id}/message` loads the persisted conversation
  (server keeps it in opencode.db); reopening chat now shows prior messages instead of a blank screen.
- **Live model picker** — Settings model field is an editable dropdown populated from
  `/config/providers` when the agent is running (full Zen catalog + free ids); still accepts a
  typed custom id. Fixes "can't pick models like on PC."

### Storage/footprint note (measured)
~460 MB on disk = 93 MB APK (self-contained, **no download**) + 367 MB extracted rootfs (unavoidable —
proot must run real binaries off a real fs; the 184 MB opencode binary dominates). The APK already
contains everything; the only way to trim is an installer-download variant (~380 MB but needs
network once) — not worth losing the offline property. Memory: ~255 MB idle / ~450 MB per turn.

Remaining polish: SSE streaming of assistant output (currently synchronous POST), markdown rendering
in chat (raw markdown shown for now — deliberately deferred), session-list switcher (only the most
recent session is auto-loaded), BYO default model ids are best-guesses, first `/doc` ~13 s on ARMv8.0.
