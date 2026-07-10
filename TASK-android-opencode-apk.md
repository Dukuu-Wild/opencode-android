# TASK: Standalone Android APK — OpenCode AI Agent with Local File Access

> ⚠️ **Reviewed 2026-07-09.** The original draft assumed OpenCode is a Node.js npm package and planned to embed `libnode.so`. That is **not viable**: OpenCode ships as a **Bun-compiled, glibc-linked single binary** that cannot run on Android's bionic libc directly (confirmed upstream: [opencode#10504](https://github.com/anomalyco/opencode/issues/10504)), and Android blocks `exec()` of binaries from app-writable storage on targetSdk ≥ 29. The document below is corrected accordingly. The recommended runtime is now **proot + minimal glibc rootfs + official `opencode-linux-arm64` binary** (the approach proven by UserLAnd and the opencode-termux projects). See §13 for the full review changelog and open questions.

## 1. Problem

There is no Android app that lets a user:
- Install one APK
- Grant storage permissions
- Point to a folder with research / code / markdown files
- Have an AI agent **read, edit, create, delete** files in that folder
- Do all of the above **on-device** (no remote Linux server, no manual Termux setup)

Existing solutions are either thin remote clients or require manual Termux + proot-distro setup — a non-starter for non-technical users.

## 2. Goal

Build an Android APK that bundles everything needed:
- A user-space Linux compatibility layer (proot) able to run the official OpenCode binary
- OpenCode CLI (pinned release of `opencode-linux-arm64` from GitHub Releases; npm package name is `opencode-ai`)
- A storage permission / SAF bridge
- A step-by-step onboarding wizard ("Next → Next → Finish") — no copy-paste or command-line actions required from the user
- The app runs `opencode serve` in the background, listening on localhost
- A built-in WebView or native chat UI talking to the local server (or delegates to a companion app like oc-remote)

## 3. Architecture

```
┌─────────────────────────────────────────────┐
│              Android APK                    │
│  ┌─────────────────────────────────────┐    │
│  │  Step 1/4: Grant Storage            │    │
│  │  Step 2/4: Pick Project Folder      │    │
│  │  Step 3/4: Configure API Key        │    │
│  │  Step 4/4: Start Agent              │    │
│  └─────────────────────────────────────┘    │
│                     │                       │
│                     ▼                       │
│  ┌─────────────────────────────────────┐    │
│  │  ForegroundService (specialUse)     │    │
│  │  └─ exec: proot (from nativeLibDir) │    │
│  │      └─ guest: glibc rootfs         │    │
│  │          ├─ opencode (linux-arm64)  │    │
│  │          ├─ busybox/coreutils, git  │    │
│  │          └─ bind-mount: project dir │    │
│  └─────────────────────────────────────┘    │
│                     │                       │
│                     ▼                       │
│  ┌─────────────────────────────────────┐    │
│  │  OpenCode Server (localhost:PORT)   │    │
│  │  Workdir = user-selected folder     │    │
│  │  (proot shares the app's network    │    │
│  │   namespace → host can connect)     │    │
│  └─────────────────────────────────────┘    │
│                     │                       │
│                     ▼                       │
│  ┌─────────────────────────────────────┐    │
│  │  UI (WebView / native Compose chat) │    │
│  │  Connects to http://127.0.0.1:PORT  │    │
│  └─────────────────────────────────────┘    │
└─────────────────────────────────────────────┘
```

**Decision summary (made during review, revisit if constraints change):**

| Decision | Choice | Why |
|---|---|---|
| Runtime | proot + glibc rootfs (Approach A, §4.1) | Only proven way to run the official Bun-compiled OpenCode binary on non-rooted Android |
| Storage | MANAGE_EXTERNAL_STORAGE primary, SAF-sync fallback (§4.3) | Play Store is already off the table (see targetSdk note §5.2), so the main reason to prefer SAF is gone |
| Distribution | F-Droid + GitHub Releases APK | Google Play blocks MANAGE_EXTERNAL_STORAGE and effectively blocks the exec model |
| UI | Compose wizard + WebView/native chat over OpenCode HTTP+SSE API | Verify per pinned version whether `opencode serve` ships a usable web UI; oc-remote proves the API-only path |

## 4. Component Breakdown

### 4.1 Runtime for OpenCode

> ⚠️ **Review correction.** OpenCode is **not a Node.js application**. It is TypeScript compiled with `bun build --compile` into a single ELF executable that embeds the Bun runtime. It is linked against **glibc** (musl variants also published), is non-PIE, and references the Linux dynamic loader path — it cannot be executed on Android/bionic directly, and it cannot be launched "as a script" under an embedded Node (`libnode.so`) at all. The original Approaches A/B (nodejs-mobile / static Node binary) are therefore dead ends for OpenCode specifically. nodejs-mobile is additionally stuck at Node 18 (repo: https://github.com/nodejs-mobile/nodejs-mobile — the previously referenced `nicedoc/node-mobile` URL was wrong).

**Approach A: proot + minimal glibc rootfs (RECOMMENDED)**
- Bundle a static `proot` binary (from termux/proot builds) in `jniLibs/arm64-v8a/` as `libproot.so` and exec it from `applicationInfo.nativeLibraryDir` (see §4.7 for why this location is mandatory).
- Bundle a minimal Linux rootfs in APK assets, extracted to `filesDir/rootfs/` on first launch:
  - If a **musl arm64** OpenCode build is published for the pinned version (check the `opencode-ai` optional-dependency packages for a `libc: musl` variant): **Alpine minirootfs** (~3 MB) + `apk`-preinstalled `git`, `bash`, `coreutils`.
  - Otherwise: **Debian bookworm slim arm64** rootfs (~30 MB compressed) or a hand-trimmed glibc rootfs (glibc + libstdc++ + openssl + git + busybox, ~15 MB).
- Run the **official `opencode-linux-arm64` binary** inside the guest, unmodified.
- proot needs no root: it uses `ptrace` to intercept syscalls and rewrites paths. Crucially, proot's built-in **loader mmaps guest ELF binaries itself instead of calling `execve()`**, which is what makes running rootfs binaries legal under the SELinux W^X restrictions (§4.7) — only `proot` itself needs to be a "real" executable.
- Performance: ptrace interception costs ~20–50% on syscall-heavy operations. An AI agent workload is dominated by network round-trips to the LLM API, so this is acceptable; file operations on a phone-sized project are unnoticeable.
- Prior art: UserLAnd (Play Store app, same mechanism), termux/proot-distro, both opencode-termux projects.

**Approach B: bionic glibc-compat loader (no proot)**
- What `Hope2333/opencode-termux` does: a thin bionic ELF wrapper (`bun-termux-loader`) that mmaps a glibc `ld.so` and jumps to its entry point with the embedded OpenCode binary, plus Termux's `glibc` + `openssl-glibc` compat packages.
- Pro: no ptrace overhead, no rootfs.
- Con: fragile (depends on Bun internals like `/proc/self/exe` self-inspection), requires re-validating every OpenCode/Bun upgrade, still needs a separate solution for `git` and shell tools. Keep as a **post-MVP optimization**, not the foundation.

**Approach C: different agent on plain Node.js (fallback / plan C)**
- If OpenCode-on-Android proves too fragile, an agent that is *pure JS on Node* (e.g. Claude Code CLI, `@anthropic-ai/claude-code`, Node ≥ 18) could run under nodejs-mobile (Node 18) in-process. This changes the product (different agent, different API/UI), and the agent's shell tooling still needs §4.4. Documented for completeness; not the plan.

**Approach D: Termux bootstrap detection — rejected** (violates "single APK" requirement, unchanged from original draft).

### 4.2 OpenCode Distribution

> ⚠️ **Review correction.** `npm install -g opencode` is wrong twice: the package name is **`opencode-ai`**, and installing it at runtime on-device is both impossible (no npm on the device outside the guest) and unnecessary. There is also no need to "pre-resolve npm dependencies" or rebuild native addons like esbuild — the shipped artifact is one self-contained binary.

- At **build time** (CI), download the pinned release asset `opencode-linux-arm64` (or the musl variant) from GitHub Releases, verify its checksum, and pack it into APK assets (compressed).
- On first launch, extract into the rootfs at `rootfs/usr/local/bin/opencode` (inside `filesDir` — this is fine because proot's loader runs it, see §4.7).
- Pin the exact OpenCode version; record it in the app's About screen. CI job re-validates new upstream releases on an emulator before bumping the pin.
- Binary size reality check: Bun-compiled binaries are **~100 MB uncompressed** (Bun runtime embedded). See §11 for APK-size handling.

### 4.3 Storage Access Bridge

**Critical challenge:** OpenCode operates on POSIX paths (`cd`, `ls`, `find`, `cat`, `echo >`). Android's Scoped Storage (API 30+) **does not expose real POSIX paths** through SAF. Solutions:

**Option 1: SAF document-tree URI → bind mount (requires root — rejected)**

**Option 2: SAF → copy project into app's private storage on open, sync back**
- User picks a folder via SAF picker (`ACTION_OPEN_DOCUMENT_TREE`)
- App recursively copies files to `filesDir/project/`; proot bind-mounts it into the guest (`-b .../project:/project`)
- Sync back to the SAF URI **on every agent-turn completion** (the OpenCode API/SSE stream signals when a turn ends), not only on session close — otherwise a killed process loses all edits
- Pro: works on all Android 10+ devices, Play-compatible
- Con: large projects take time to copy; sync conflicts possible

**Option 3: MANAGE_EXTERNAL_STORAGE permission (PRIMARY for F-Droid/sideload)**
- User grants "All files access" in Settings (app fires `ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION`)
- Agent gets real POSIX paths: proot bind-mounts `/storage/emulated/0/<picked folder>` directly into the guest — **no copy, no sync at all**
- Con: rejected from Google Play without special approval — but Play is already excluded by the exec/targetSdk constraints (§5.2), so this cost is already paid
- ⚠️ **FUSE caveats** (`/storage/emulated/0` is FUSE-emulated): no symlinks, no `chmod`/exec bits, case-insensitive on most devices. For git repos this means setting `core.fileMode=false` and `core.symlinks=false` (write these into the guest's `/etc/gitconfig` at rootfs extraction) and warning the user if a repo relies on symlinks.

**Option 4 (NEW): inverted — project lives in app storage, exposed outward via a custom `DocumentsProvider`**
- Keep the project permanently in `filesDir/projects/<name>/` (fast, real POSIX, no FUSE caveats, git fully works)
- Implement a `DocumentsProvider` so the user's file managers / editors / MS Office etc. can open the same files through the system picker
- Pro: zero sync logic, best git fidelity, Play-compatible
- Con: files are "inside the app" mentally; deleted on app uninstall (mitigate with an export/backup action); other apps can only reach them through SAF

**Recommendation:** Option 3 primary (matches F-Droid distribution), Option 4 as the default for *new* projects created in-app, Option 2 only if a Play build is ever attempted.

### 4.4 Shell Environment

OpenCode's agent tools need `sh`, `git`, `grep`, `sed`, `find`, `cat`, etc.

> ⚠️ **Review simplification.** With the proot rootfs (Approach A), all of this comes from the guest distro's package set prepared **at build time** — no hand-rolled static cross-compilation of busybox/git, no symlink farm in `filesDir`, no PATH bridging code in Kotlin. The original §4.4 strategy (bundle static busybox + static git in app `bin/`) would additionally have been **blocked by the W^X exec restriction** (§4.7) on targetSdk ≥ 29.

- Rootfs is prepared in CI: `apk add busybox git bash` (Alpine) or `debootstrap --variant=minbase ... git busybox` (Debian), then trimmed (drop docs, locales, apt/apk caches) and packed as `assets/rootfs.tar.zst`.
- `python3` — omit for MVP (adds ~50 MB); the rootfs makes adding it later a one-line CI change.
- Licensing note: busybox, git, proot are GPL — the app must offer corresponding source (trivially satisfied by an open-source repo + NOTICE screen, but it's a hard requirement for F-Droid anyway).

### 4.5 UI / Onboarding Wizard

Implement as **Jetpack Compose** screens:

**Screen 1: Welcome**
```
┌──────────────────────────────┐
│  🤖 OpenCode for Android     │
│                              │
│  Your AI coding agent.       │
│  Works with local files.     │
│                              │
│        [ Next → ]            │
└──────────────────────────────┘
```

**Screen 2: Grant Storage Access**
```
┌──────────────────────────────┐
│  Step 2 of 4: Storage        │
│                              │
│  App needs access to your    │
│  documents to read & write   │
│  files.                      │
│                              │
│  [All-files access] (primary)│
│  or [SAF Folder Picker]      │
│                              │
│        [ ← Back  Next → ]    │
└──────────────────────────────┘
```

**Screen 3: Pick Project Folder**
```
┌──────────────────────────────┐
│  Step 3 of 4: Pick Folder    │
│                              │
│  Current: (none)             │
│                              │
│  [📁 Browse...]              │
│  [ + New project in app ]    │   ← Option 4 path
│                              │
│        [ ← Back  Next → ]    │
└──────────────────────────────┘
```

**Screen 4: AI Provider (DECISION 2026-07-09: OpenCode Zen primary + BYO key option)**

Rationale: Zen gives a zero-setup first run (free-tier models, no billing needed) — closest to
the PC "install → use" feel. But BYO (bring-your-own key: Anthropic/OpenAI/etc.) stays available
both here (secondary choice) AND later in Settings, so power users aren't locked into Zen's catalog.

```
┌──────────────────────────────┐
│  Step 4 of 4: AI Provider    │
│                              │
│  ● Use OpenCode Zen (free)   │  ← default; [Sign in] or paste Zen key
│  ○ Use my own API key        │  ← reveals provider dropdown + key field
│                              │
│        [ ← Back  Start ]     │
└──────────────────────────────┘
```

- The wizard configures OpenCode **by writing files, not by driving the CLI**: place the key into the guest's `~/.local/share/opencode/auth.json` (or export `ANTHROPIC_API_KEY`/provider env var into the proot environment) and model/provider into `opencode.json` in the workdir. Verify the exact file formats against the pinned OpenCode version.
- Store the key on the Android side with Keystore-backed encryption. Note: `androidx.security:security-crypto` (`EncryptedSharedPreferences`) is deprecated — use the Keystore APIs directly or the successor library.

**Main Screen (after wizard):**
```
┌──────────────────────────────┐
│  🔵 Active  (port 4096)      │
│  📁 /Documents/Research      │
│                              │
│  ┌────────────────────────┐  │
│  │ ▶ session-20260709    │  │
│  │ ▶ session-20260708    │  │
│  │ [ + New Session ]      │  │
│  └────────────────────────┘  │
│                              │
│  [ Open Chat ]  [ Settings ] │
└──────────────────────────────┘
```

**Chat Screen:** WebView pointing to `http://127.0.0.1:PORT` if the pinned OpenCode version serves a usable web UI; otherwise a native Compose chat speaking the HTTP+SSE API directly (oc-remote and opencode-mobile are working references for the API surface — this is the safer default).

### 4.6 Background Service

- Android `ForegroundService` with `android:foregroundServiceType="specialUse"` (+ `FOREGROUND_SERVICE_SPECIAL_USE` permission and the `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` explanation string).
  - ⚠️ **Not `dataSync`** as originally drafted: Android 15 caps `dataSync` services at ~6 h per day, which kills a long-running local server. `specialUse` is the correct type for "local server the user explicitly started" and is what this app is.
- The service **execs proot as a child process** (`ProcessBuilder`), it does not host a runtime in-process. Benefits over the original in-process JNI design: a crashed agent can't take the app down, restart is a simple re-exec (nodejs-mobile notoriously cannot restart Node within the same process), and stdout/stderr become a plain log stream.
- Notification: "OpenCode Agent — Running in /Documents/Research", with Stop action.
- Graceful shutdown: SIGTERM to the proot process group, wait, SIGKILL fallback; then (Option 2 only) final SAF sync-back.
- Auto-restart after boot: `RECEIVE_BOOT_COMPLETED` + starting an FGS from a boot receiver is allowed for `specialUse`, but default this to **off** — silently burning battery/API budget after reboot will surprise users. Make it an opt-in setting.

### 4.7 Android exec (W^X) Restrictions — NEW, load-bearing

Apps targeting **API 29+** are denied `execve()` on files in app-writable storage (`filesDir`, `cacheDir`) by SELinux. This shapes the whole design:

- Anything the app itself execs must live in **`applicationInfo.nativeLibraryDir`** → ship it in `jniLibs/arm64-v8a/` named `lib<name>.so` and set `useLegacyPackaging = true` (`extractNativeLibs`) so it exists as a real file on disk. For this app that is exactly **one file: `libproot.so`**.
- Everything *inside* the rootfs (opencode, git, busybox — all extracted to `filesDir` at runtime) is started by **proot's own ELF loader via mmap, not `execve()`**, so it is unaffected. This is the trick that lets UserLAnd ship on modern targetSdk.
- Alternative escape hatch — `targetSdk 28` like Termux — is not needed if the proot-loader route works, and keeping a modern targetSdk avoids F-Droid warnings and install friction on new Android versions. Verify early on a physical Android 14+ device that the proot loader path really avoids the restriction; this is the **first thing to prototype** (§8 step 0).
- Note this restriction exists only on **Android 10+**. Android 8/9 devices exec freely from app storage — they are the *easy* case at runtime, but for the same reason they are **useless as test devices** for this question.

### 4.8 Device Support Matrix & CPU Compatibility Mode (from Phase 1 findings, 2026-07-09)

Validated on a worst-case real device (Sony SO-02J / Xperia X Compact: Android 8.0, kernel 3.10, Snapdragon 650):
proot, Alpine guest, `/sdcard` bind-mount, guest DNS/network, and the 180 MB OpenCode binary all **work**. The only failure was a
SIGILL in Bun's JIT on the ARMv8.0 CPU (no LSE atomics — `atomics` flag absent in `/proc/cpuinfo` Features).

| Device class | OS | CPU | Support |
|---|---|---|---|
| 2018+ mainstream | Android 10+ | ARMv8.2+ (has `atomics`) | Full speed (primary target) |
| Android 8/9 devices | 8.0–9 | any | Supported; legacy storage path (simpler); no W^X concerns |
| 2016–2017 SoCs (Cortex-A53/A72 only) | any | ARMv8.0 (no `atomics`) | **Compatibility mode** — see ladder below |
| 32-bit-only devices | any | armeabi-v7a | Not supported (no arm64) |

Compatibility-mode ladder for ARMv8.0 (app detects `atomics` absence in `/proc/cpuinfo` at first run) — tested on-device 2026-07-09:
1. ~~`BUN_JSC_useJIT=0` (full JIT off)~~ — **tested, IMPRACTICAL**: interpreter-only pegs all cores for 10+ min without serving a request.
2. `BUN_JSC_useDFGJIT=0 BUN_JSC_useFTLJIT=0` (Baseline JIT on, optimizing tiers off) — **✅ VERIFIED WORKING**: serve up with /doc in 23 s cold,
   warm requests instant, ~390 MB RSS. **This is the compatibility mode.** Implementation: ProotRuntime adds these env vars when
   `/proc/cpuinfo` Features lacks `atomics`. Re-verify per OpenCode/Bun version bump (crash was in optimizing-tier codegen; could move).
3. (fallback if a future pin breaks rung 2) Pin an older OpenCode release for a separate "legacy" rootfs variant.
4. (last resort) Legacy engine: same APK/rootfs/UI, but a Node-based agent (Alpine's node runs fine on ARMv8.0) instead of the Bun binary.
5. Upstream: file the Bun crash report (bun.report link from the panic output) — ARMv8.0 codegen fixes have shipped before.

## 5. Build Configuration

### 5.1 Project Structure

```
opencode-android/
├── app/
│   ├── src/main/
│   │   ├── java/com/opencode/android/
│   │   │   ├── MainActivity.kt
│   │   │   ├── ui/
│   │   │   │   ├── WelcomeScreen.kt
│   │   │   │   ├── StorageScreen.kt
│   │   │   │   ├── FolderScreen.kt
│   │   │   │   ├── ApiKeyScreen.kt
│   │   │   │   ├── MainScreen.kt
│   │   │   │   └── ChatScreen.kt
│   │   │   ├── service/
│   │   │   │   └── AgentService.kt
│   │   │   ├── engine/
│   │   │   │   ├── ProotRuntime.kt    (exec proot, manage lifecycle, logs)
│   │   │   │   ├── RootfsInstaller.kt (extract assets, write resolv.conf, gitconfig, auth.json)
│   │   │   │   └── OpencodeClient.kt  (HTTP+SSE client for the local server)
│   │   │   ├── storage/
│   │   │   │   ├── StoragePermission.kt
│   │   │   │   ├── SafSync.kt          (Option 2: SAF copy-in / per-turn copy-out)
│   │   │   │   └── ProjectsProvider.kt (Option 4: DocumentsProvider)
│   │   │   └── onboarding/
│   │   │       └── OnboardingState.kt
│   │   ├── AndroidManifest.xml
│   │   ├── jniLibs/arm64-v8a/libproot.so
│   │   ├── assets/
│   │   │   ├── rootfs.tar.zst          (built by CI, includes opencode + git + busybox)
│   │   │   └── rootfs.version
│   │   └── res/
│   ├── build.gradle.kts
│   └── proguard-rules.pro
├── ci/
│   ├── build-rootfs.sh        (debootstrap/apk + inject pinned opencode binary + trim + tar.zst)
│   └── build-proot.sh         (or fetch termux/proot release, rename to libproot.so)
├── build.gradle.kts
├── settings.gradle.kts
└── README.md
```

### 5.2 Gradle Dependencies

```kotlin
// build.gradle.kts (app)
android {
    namespace = "com.opencode.android"
    compileSdk = 35
    defaultConfig {
        minSdk = 26   // Android 8.0 IS a support target (validated on a real SO-02J, 2026-07-09).
                      // Pre-29 devices are the EASY case: no W^X exec restriction, and legacy
                      // WRITE_EXTERNAL_STORAGE gives direct POSIX paths (no SAF/MANAGE needed).
        targetSdk = 35
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    packaging {
        jniLibs { useLegacyPackaging = true }  // proot must exist as a real file in nativeLibraryDir (§4.7)
    }
}

dependencies {
    implementation("androidx.compose.ui:ui:1.7.x")
    implementation("androidx.compose.material3:material3:1.3.x")
    implementation("androidx.lifecycle:lifecycle-service:2.8.x")
    implementation("androidx.documentfile:documentfile:1.0.1")
    // API key storage: Android Keystore directly; androidx security-crypto is deprecated
    implementation("com.squareup.okhttp3:okhttp:4.x") // HTTP + SSE to localhost
}
```

### 5.3 Native Binaries Integration

Only **one** native executable ships in `jniLibs/arm64-v8a/`: `libproot.so` (static, from termux/proot). busybox/git/opencode live inside the rootfs asset instead (§4.4, §4.7).

### 5.4 Rootfs Bundle (replaces "OpenCode Bundle")

Built in CI, not on the developer machine, so it's reproducible:

```bash
# ci/build-rootfs.sh (runs on a linux-arm64 runner or under qemu-user-static)
VER=opencode-vX.Y.Z
curl -LO https://github.com/sst/opencode/releases/download/$VER/opencode-linux-arm64.zip
sha256sum -c opencode-linux-arm64.zip.sha256

# Alpine path (if musl build available) — ~3MB base:
#   apk --root rootfs add busybox git bash ca-certificates libstdc++ libgcc
#   (libstdc++/libgcc are REQUIRED by the Bun-compiled opencode binary — verified on-device 2026-07-09)
# Debian path (glibc build) — minbase:
#   debootstrap --arch=arm64 --variant=minbase bookworm rootfs
#   chroot rootfs apt-get install -y --no-install-recommends git ca-certificates

install -m755 opencode rootfs/usr/local/bin/opencode
printf 'nameserver 8.8.8.8\nnameserver 1.1.1.1\n' > rootfs/etc/resolv.conf   # Android has no resolv.conf
printf '[core]\n\tfileMode = false\n\tsymlinks = false\n' > rootfs/etc/gitconfig  # FUSE storage caveats
# trim: locales, docs, caches
tar --zstd -cf ../app/src/main/assets/rootfs.tar.zst -C rootfs .
```

On first launch, `RootfsInstaller` extracts to `filesDir/rootfs/` (with a version marker for upgrade-in-place).

## 6. Critical Implementation Details

### 6.1 ProotRuntime (replaces NodeRuntime JNI)

> ⚠️ **Review replacement.** The original JNI bridge to `node::Start()` is removed with the runtime change. No C code is needed at all — proot is a child process.

```kotlin
// ProotRuntime.kt
class ProotRuntime(private val context: Context) {
    private var process: Process? = null

    fun startOpencode(hostWorkdir: String, port: Int, extraEnv: Map<String, String>): Process {
        val proot = File(context.applicationInfo.nativeLibraryDir, "libproot.so")
        val rootfs = File(context.filesDir, "rootfs")
        val cmd = listOf(
            proot.absolutePath,
            "-r", rootfs.absolutePath,
            "-b", "/dev", "-b", "/proc", "-b", "/sys",
            "-b", "$hostWorkdir:/project",          // real path (Option 3) or filesDir copy (Option 2/4)
            "-w", "/project",
            "--kill-on-exit",
            "/usr/local/bin/opencode", "serve",
            "--port", port.toString(), "--hostname", "127.0.0.1"
        )
        return ProcessBuilder(cmd).apply {
            environment()["PROOT_TMP_DIR"] = context.cacheDir.absolutePath  // required on Android
            environment()["PROOT_NO_SECCOMP"] = "1"                        // needed on some kernels
            environment()["HOME"] = "/root"
            environment().putAll(extraEnv)                                 // e.g. ANTHROPIC_API_KEY
            redirectErrorStream(true)
        }.start().also { process = it }
        // Consume it.inputStream on a thread → ring-buffer log visible in Settings ▸ Diagnostics
    }

    fun stop() { process?.destroy() /* SIGTERM; escalate to destroyForcibly() after timeout */ }
}
```

Notes:
- proot shares the app's network namespace, so `127.0.0.1:PORT` inside the guest **is** reachable from the app's WebView/HTTP client directly.
- Health check: poll `GET /` (or the API's status endpoint) until 200 before opening the chat screen; fail with the captured log after a timeout.

### 6.2 First-launch installer

Replaces the original "Shell PATH Setup" (no PATH bridging is needed — the guest rootfs owns its own PATH):

- Extract `rootfs.tar.zst` → `filesDir/rootfs/` (stream-extract, show progress in the wizard; ~10–30 s).
- Write `/etc/resolv.conf`, `/etc/gitconfig` (done at build time, but re-verify/repair on upgrade).
- Write agent auth/config from wizard input: `rootfs/root/.local/share/opencode/auth.json` + `opencode.json` (formats verified against the pinned version).
- Free-space check before extraction (§7).

### 6.3 Storage Sync (Option 2 — SAF fallback)

```kotlin
// SafSync.kt
class SafSync(private val context: Context) {
    private val projectDir = File(context.filesDir, "project")

    suspend fun loadFromSaf(uri: Uri) {
        projectDir.deleteRecursively()
        projectDir.mkdirs()
        copyContentUriToDir(uri, projectDir)
    }

    /** Called after every completed agent turn (SSE 'session.idle'/equivalent), not only on close. */
    suspend fun saveToSaf(uri: Uri) {
        copyDirToContentUri(projectDir, uri)   // compare mtime+size, copy only changed files
    }
}
```

### 6.4 Background Service

```kotlin
// AgentService.kt
class AgentService : Service() {
    private lateinit var proot: ProotRuntime

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("OpenCode Agent")
            .setContentText("Running in ${intent?.getStringExtra("workdir")}")
            .setOngoing(true)
            .addAction(stopAction())
            .build()
        startForeground(1, notification)   // type: specialUse (manifest)
        proot.startOpencode(workdir, port, secretEnv())
        return START_STICKY
    }
}
```

## 7. Error / Edge Cases

| Scenario | Handling |
|---|---|
| Storage permission denied | Show rationale dialog; if still denied, fall back to SAF folder picker (Option 2) |
| Folder contains no project | Offer to create a demo project |
| proot/opencode fails to start | Show captured stdout/stderr log; offer "repair" = re-extract rootfs |
| OpenCode crashes | Service re-execs proot with exponential backoff (1s → 5s → 30s → give up + notification) |
| Phone sleeps / kills service | Foreground Service (`specialUse`) + partial wake lock only while a turn is streaming |
| No DNS inside guest | Rootfs ships a static `/etc/resolv.conf` (Android has none); Settings exposes an override |
| Project sync conflicts (Option 2) | On sync-back, compare mtimes; keep newer, rename older as `.bak` |
| Git repo on FUSE storage (Option 3) | `core.fileMode=false`, `core.symlinks=false` preset; warn if repo contains symlinks |
| Low storage space | Check `filesDir` free space before extracting (need ~2× rootfs uncompressed, ~400 MB); warn below threshold |
| OEM kills the service anyway | Detect on next open, offer one-tap restart; link dontkillmyapp.com guidance per vendor |
| No internet for API | Show error; agent can't function without API key + connectivity |

## 8. Verification

0. **Prototype gate (do this before any UI work):** on a physical Android 14/15 device with targetSdk 35, exec `libproot.so` from `nativeLibraryDir`, boot the rootfs, run `opencode --version` and `opencode serve`, curl it from the host side. If this fails, fall back to targetSdk 28 (Termux model) or Approach B — everything else in this document survives that switch.
1. **Install APK** on a clean Android 10+ arm64 device (physical; emulators are x86_64 — an arm64 system image under QEMU works but is slow) with 3 GB RAM
2. **Grant** storage permission when prompted
3. **Pick** a folder with existing .md files (or create demo project)
4. **Enter** a valid Anthropic/OpenAI API key
5. **Verify** agent loads and lists files
6. **Ask** agent to "Read the README.md and summarize it in a new file summary.md"
7. **Verify** the file appears in the folder on the device (in the SAF-visible location, not just inside the app)
8. **Reboot** phone — with auto-restart enabled, agent resumes; disabled (default), app offers one-tap resume
9. **Test** with an empty folder — agent should handle gracefully
10. **Test** with a git repository — `git status` works in agent shell; commit created by agent is valid
11. **Kill test:** force-stop mid-turn, reopen — no corrupted project state; (Option 2) last completed turn is synced
12. **16 KB page-size device** (Pixel with Android 15+, 16 KB kernel): full smoke test — prebuilt glibc/proot/Bun binaries are the risk surface (§11)

## 9. Build & Distribute

```bash
# Build
./ci/build-proot.sh && ./ci/build-rootfs.sh
./gradlew assembleRelease
apksigner sign --ks my-release-key.jks app/build/outputs/apk/release/app-release.apk

# Distribute
# Option A: F-Droid (recommended — allows MANAGE_EXTERNAL_STORAGE; GPL compliance satisfied by the open repo)
# Option B: Direct APK download from GitHub Releases
# [NOT viable] Option C: Google Play — MANAGE_EXTERNAL_STORAGE restricted, and the exec model invites rejection
```

## 10. Future Enhancements (Post-MVP)

- Approach B (glibc-loader, no proot) as a performance mode
- Bundled Python in the rootfs (one CI line) for scripts/Jupyter support
- Built-in SSH server for remote access from desktop
- Multiple project profiles
- Offline model support (via llama.cpp / MLC) — note OpenCode needs an OpenAI-compatible local endpoint
- File change watcher (polling-based; inotify on FUSE storage is unreliable)
- In-app OpenCode version updater (download new pinned binary into rootfs after CI validation)

## 11. Key Risks

| Risk | Mitigation |
|---|---|
| APK size: opencode binary ~100 MB + rootfs → APK ~60–90 MB compressed | Accept for sideload/F-Droid. ~~OBB expansion files~~ (deprecated, removed from plan). Optional: tiny installer APK that downloads rootfs+binary with checksum on first run |
| proot loader path blocked by future SELinux tightening | Prototype gate (§8 step 0) per Android release; fallback = targetSdk 28 (Termux model) |
| **16 KB page sizes** (required for new devices on Android 15+) break prebuilt binaries | Test on a 16 KB device early; Bun/glibc arm64 builds are generally 16 KB-safe by 2026 but the pin must be validated per release |
| Bun binary format / self-exec behavior changes break the runtime | Pin version; CI re-validates every upstream release on emulator before bumping |
| Google Play unavailable | Accepted trade-off; F-Droid + GitHub Releases (already the plan) |
| Android OEMs kill foreground services aggressively | `specialUse` FGS + persistent notification + per-vendor guidance; detect-and-offer-restart on reopen |
| GPL components (proot, busybox, git) | App itself open-source; NOTICE screen + source links — also an F-Droid inclusion requirement |
| API key leakage via localhost server | Bind to 127.0.0.1 only; if OpenCode supports an auth token for `serve`, generate one per session and require it in the app's client |

## 12. Reference Projects

- **opencode** — https://github.com/sst/opencode (upstream; releases carry `opencode-linux-arm64`; npm: `opencode-ai`)
- **opencode on Android natively — upstream issue** — https://github.com/sst/opencode/issues/10504 (why the binary can't run on bionic directly)
- **Hope2333/opencode-termux** — https://github.com/Hope2333/opencode-termux (glibc-loader approach, Approach B reference)
- **guysoft/opencode-termux** — https://github.com/guysoft/opencode-termux (cross-compiled Bun experiment)
- **termux/proot** — https://github.com/termux/proot (the proot build to ship; loader mechanism)
- **termux/proot-distro** — https://github.com/termux/proot-distro (rootfs management patterns)
- **UserLAnd** — https://github.com/CypherpunkArmory/UserLAnd (proot-based Linux app on Play Store — packaging/W^X prior art)
- **nodejs-mobile** — https://github.com/nodejs-mobile/nodejs-mobile (Node 18; only relevant for fallback Approach C; original `nicedoc/node-mobile` URL was wrong)
- **oc-remote** — https://github.com/crim50n/oc-remote (thin client, reference for HTTP+SSE API)
- **opencode-mobile** — https://github.com/dzianisv/opencode-mobile (React Native thin client, API surface reference)
- **Termux** — https://github.com/termux/termux-app (Android POSIX environment, targetSdk-28 model)
- **SAF documentation** — https://developer.android.com/guide/topics/providers/document-provider

## 13. Review Changelog (2026-07-09)

Changes made during architecture review, with reasons — so future readers know what moved and why:

1. **Runtime replaced (fatal flaw):** `libnode.so` + `npm install -g opencode` → **proot + glibc rootfs + official binary**. OpenCode is a Bun-compiled glibc ELF, not a Node app; it cannot run under Node at all and cannot run on bionic directly (upstream issue #10504). Old Approaches A/B kept only as a footnote; nodejs-mobile demoted to fallback Approach C (and it's Node 18, not 20).
2. **W^X exec restriction added (fatal flaw #2, was missing):** targetSdk ≥ 29 apps can't exec from `filesDir` — the original busybox/git-in-`bin/` and npm-install-at-runtime plans would fail even with a working runtime. Solution: only `libproot.so` execs from `nativeLibraryDir`; everything else runs via proot's mmap loader. New §4.7, prototype gate §8-0.
3. **Package name fixed:** npm package is `opencode-ai`, not `opencode`.
4. **Shell environment simplified:** static busybox/git cross-compilation dropped; guest distro packages provide the tools, prepared in CI (§4.4, §5.4).
5. **Storage:** added Option 4 (DocumentsProvider, inverted sync); made Option 3 primary since Play is excluded anyway; added FUSE/git caveats (`core.fileMode`, symlinks); Option 2 sync moved from on-close to per-turn.
6. **Foreground service type:** `dataSync` → `specialUse` (Android 15 limits `dataSync` to ~6 h/day). Boot auto-restart made opt-in.
7. **Process model:** in-process JNI → child process (crash isolation; restartability; no C code).
8. **Risks updated:** OBB expansion files removed (deprecated); added 16 KB page-size risk, GPL compliance, localhost auth-token hardening; APK size re-estimated around the ~100 MB Bun binary.
9. **Misc:** minSdk 26 → 29 (test-matrix reduction, audience reality); `security-crypto` flagged deprecated; wizard configures OpenCode by writing `auth.json`/`opencode.json` instead of driving the CLI; verification gained kill-test, 16 KB-device test, and the step-0 prototype gate.

**Open questions to resolve during implementation:**
- Does the pinned OpenCode version publish a **musl arm64** binary? (Determines Alpine vs Debian rootfs → ~30 MB APK difference.)
- Does `opencode serve` in the pinned version ship a usable web UI, or is the native-chat-over-API path required from day one?
- Exact `auth.json` / `opencode.json` schemas for the pinned version (verify, don't trust docs).
- Does proot's loader path pass SELinux on Android 15/16 with targetSdk 35 (§8 step 0)? If not: targetSdk 28 fallback.
