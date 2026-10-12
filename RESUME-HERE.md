# RESUME HERE — OpenCode Android APK

Handoff so work continues non-destructively. Full detail: `opencode-android/README.md`,
`TASK-android-opencode-apk.md`, `INVESTIGATION.md`. Test-env specifics are in Claude memory
(`opencode-apk-test-environment.md`).

## Status (2026-07-10): WORKING end-to-end on a real phone
A single-APK on-device OpenCode AI agent. Validated on Sony SO-02J (Android 8, ARMv8.0, 2016).
The full loop works: onboarding wizard → foreground service → **proot + Alpine rootfs + official
`opencode` (musl arm64) binary** → `opencode serve` on 127.0.0.1:4096 → native chat over HTTP →
agent reads/edits real files on device storage. Live LLM turns confirmed via free OpenCode Zen
model `big-pickle`.

### Done & verified
- Runtime (proot green-green-avk static + Alpine rootfs w/ opencode 1.19.0 (was 1.17.17 until v0.5.0), git, libstdc++/libgcc).
- Wizard (storage → folder → provider: Zen default + BYO key), Settings (change provider/model live).
- Foreground service (`specialUse`), clean Stop→Start (kills lingering guest, waits for port free).
- Chat: history load, session list/new/switch, markdown rendering, **content-aware wrapping tables
  w/ horizontal scroll**, live model quick-pick, collapsible header, redesigned input.
- **Per-session folders**: proot binds project root→`/projects`; folder picker starts a session
  bound to a chosen subfolder (opencode fixes dir at session creation; `?directory` per-message is
  ignored; `ensureDir()` creates a session's folder to avoid ENOENT crashes).
- **Clickable `.md`** in replies → in-app viewer overlay.
- **Auto-retry (4x) on startup** — ARMv8.0 intermittently SIGILLs Bun's JIT at startup.

### Build & test (Windows)
- JDK `~/.jdks/jdk-17.0.19+10`; Gradle 8.13 at `~/.gradle/wrapper/dists/gradle-8.13-bin/.../bin/gradle.bat`;
  AGP 8.11.1, Kotlin 2.1.0, Compose BOM 2025.06.01 (1.8). SDK `C:\AndroidSDK`. ADB `C:\AndroidSDK\platform-tools\adb.exe`.
- **VPN required on PC to build** (proxy fake-404s `dl.google.com`; Maven Central OK).
- Build: `JAVA_HOME=... gradle.bat assembleDebug`. Install: `adb install -r app/build/outputs/apk/debug/app-debug.apk`.
- Runtime binaries are git-ignored, kept in `opencode-apk/local-assets/`: `rootfs.tgz` (→ app/src/main/assets/),
  `libproot.so`+`libproot_loader.so` (→ app/src/main/jniLibs/arm64-v8a/). Rebuild rootfs via `ci/build-rootfs.sh`.
- Drive UI over ADB: screenshot each step (blind taps drift); chat text field accepts `input text`,
  wizard/dialog fields don't. Read server: `run-as cat /proc/$(pidof opencode)/environ` for OPENCODE_SERVER_PASSWORD,
  `adb forward tcp:14096 tcp:4096`, then GET /config/providers or /doc (Basic auth opencode:<pw>).

### Remaining (none blocking)
- SSE streaming of assistant output (chat is synchronous POST now).
- Table frozen first column; rename session folder / bind arbitrary external folder (extra proot -b + restart).
- API surface #5: abort-turn, permission prompts, agents/slash/@files, cost/token display.
- Pre-release gate: targetSdk-35 W^X probe on Android 10+ (BrowserStack); 16 KB-page proot rebuild.

### Key gotchas (don't rediscover)
- opencode is a Bun-compiled glibc/musl ELF, NOT node; can't run on bionic → needs proot + rootfs.
- W^X: only `libproot.so` execs from nativeLibraryDir; everything else runs via proot's loader.
- AAPT auto-decompresses `.gz` assets → ship rootfs as `.tgz`.
- Valid Zen free models come from /config/providers (`default.opencode = big-pickle`); `grok-code`/`DefaultZen` are invalid.

## Published 2026-07-10
- Repo (public, MIT): https://github.com/Dukuu-Wild/opencode-android  (branch `main`)
- Git identity is LOCAL to this repo: Dukuu-Wild <dukuu-wild@yandex.ru>, remote uses SSH alias
  `github-personal` (key id_ed25519_dukuu). **Push needs VPN OFF** (VPN resets GitHub SSH 22/443).
- Beta release: tag `v0.1.0-beta` (pre-release), debug-signed APK (92 MB) attached via web UI.
  Shareable copy at `local-assets/dist/opencode-android-v0.1.0-beta.apk` (git-ignored).
- NEXT: gather friend feedback → bugfix/enhance iteration → set up release signing keystore →
  F-Droid (add fdroid metadata + reproducible rootfs build).

## Iteration 2 — usage-feedback fixes (2026-07-12) — DEVICE-TESTED ✓ (see 2.1 below)
APK: local-assets/dist/opencode-android-v0.2.1-beta.apk (~92 MB) — installed on the Sony.
Done (all compile-clean):
- #1 Complex-research "timeout" fixed: chat now uses async start (POST prompt_async) + 2s polling of
  GET /session/:id/message (OpencodeClient.startTurn/latestTurn). No long-held request → no client
  timeout; partial reply streams into a live bubble; completes on time.completed / finish / stability.
- #2 Input: expands only when it has text (empty stays 1 line even when focused); when expanded, +
  (panel) is top-left and Send (↑) top-right ABOVE a full-width field; collapsed = + | field, no Send.
- #3 Resend: on failure the prompt is restored to the input; tapping your own message copies it back
  to the input to edit/resend.
- #4 Code blocks / ASCII use Monospace (markdownTypography code/inlineCode).
- #5 Agent auto-starts on app open (MainScreen) so the ~30s Bun boot warms before Open Chat. (The 30s
  is Bun serve startup per launch — can't be cached; keeping the service alive avoids re-paying it.)
- #6 Chat-referenced files open: openMd() maps guest /projects and /project paths back to host storage
  (+ regex captures leading slash). Was showing /projects/file.md and failing.
- #6.2 .md viewer controls moved to the BOTTOM; added "Discuss ▸" → new session pre-loaded to talk
  about the file.
- #7 Sessions auto-named by topic: createSession passes NO title (opencode auto-titles from the convo);
  session list refreshes after each turn and when the Sessions menu opens.
DEFERRED to next iteration:
- #6.1 Register app as system .md opener (intent-filter) — needs a standalone viewer that works without
  the agent running; larger change.
- #2.1 scroll-jump — likely reduced (input no longer stays expanded), but confirm on device.

## Iteration 2.1 — input bugfixes + on-device verification (2026-07-12)
APK: local-assets/dist/opencode-android-v0.2.1-beta.apk. Verified over ADB on the Sony (screenshots each step).
Fixed:
- Cursor jump ("elloH") + keyboard closing after 1st char: the collapsed↔expanded InputBar used TWO
  OutlinedTextField call sites, so the first typed char recreated the field (cursor→0, focus lost).
  Now ONE call site (minLines/maxLines vary by state) + input state is TextFieldValue, not String.
- Sentence auto-capitalization: KeyboardOptions(capitalization = Sentences) on the chat input.
  Verified: shift auto-arms on empty field / after ".", releases after first letter.
- Session auto-titles (#7 follow-up): opencode's own LLM auto-titling NEVER fires on free Zen models —
  sessions stayed "New session - <timestamp>". Client fallback: after a turn, if title is still a
  placeholder, PATCH /session/:id with the first line of the prompt (≤44 chars). Verified:
  "Plan a weekend trip to Japan" appears in Sessions menu.
- Post-stream scroll: reply grew below the fold (autoscroll only fired on message COUNT change);
  now snaps to the finished reply when the turn completes.
Verified on device: agent auto-start (#5, both warm+cold ~40s), async send→poll→reply (#1),
input expand/collapse UX (#2), typed text integrity, session list/switch/new.
NOT yet verified (needs longer manual use): long-research turn (>1 min), file open (#6), Discuss (#6.2).

## Iteration 5 — remote diagnostics + fake-kernel hack (2026-07-12) — Sony-regression-tested ✓
Aimed at the Android-15 startup crash (friend can install a build but can't visit soon).
- proot now passes `-k 4.4.0` (FAKE_KERNEL_RELEASE): reports a pre-io_uring (kernel 5.1) release to
  the guest so Bun/musl paths that version-gate io_uring take the old-kernel fallback. `-k` only
  changes uname(2) — no runtime cost, no real syscall change, safe to keep forever; kept BELOW every
  target's real kernel so nothing attempts an unsupported feature. May or may not fix the crash
  (only helps if the failure is version-gated, not a hard EPERM on the syscall) — the logs will tell.
- `opencode serve` now runs with `--print-logs --log-level DEBUG`. Verified on the Sony: opencode's
  structured log lines now stream into our logcat/buffer (weren't before).
- Failure screen is now a self-contained diagnostic bundle (ProotRuntime.deviceDiagnostics +
  guestOpencodeLogTail + serve-stdout tail): Android/SDK, device, ABIs, real kernel, faked kernel,
  page_size, /proc/version, then the guest opencode.log tail (real stack trace) and stdout tail.
  Selectable + a "Copy diagnostics" button → friend screenshots or pastes one block.
- Guest log path confirmed present: files/rootfs/root/.local/share/opencode/log/opencode.log.
- Sony regression: still boots to Active with -k + debug flags. Failure-screen UI not visually
  triggered on-device (Sony boots fine) but all data sources verified and it compiles.
NEXT: send this build to the friend; his Retry → Copy diagnostics gives the real error + device facts.

## Iteration 10 — Zen version gate fix, real errors, model health, background turns (2026-10-12) — v0.5.0 (versionCode 5), Sony-tested ✓
Trigger: from ~2026-10-11 Zen answered EVERY free model with `OpenCode 1.18.0 or newer is required to use the free tier`
(seen only in `adb logcat -s ProotRuntime`; the chat showed the generic no-reply placeholder).
- opencode 1.17.17 → **1.19.0** (still Bun 1.3.14 — no automatic Xiaomi/A15 fix). rootfs.tgz repacked with only
  `./usr/local/bin/opencode` swapped (other 1268 entries byte-identical); copy at `local-assets/rootfs-oc1.19.0.tar.gz`
  (old one = `local-assets/rootfs.tar.gz`). `ci/build-rootfs.sh` default OC_VERSION=1.19.0.
- RootfsInstaller bundledVersion "2": an older marker ⇒ **in-place upgrade** (extract over the tree, skip existing
  `root/` entries, write-then-rename files) — auth.json / config / opencode.db survive. Verified: no /root file lost, ~20 s.
- Chat shows the server's reason (`info.error.data.message`) live and in history; `GET /session/status` type `retry` ⇒
  busy row "Повтор #N — reason". A question with no reply in history (e.g. stopped mid-retry leaves NO assistant msg) gets the no-reply hint.
- `engine/ModelHealth.kt`: once per process, probes every FREE model with a tiny prompt in a throwaway session
  (title prefix `model check: `, hidden from the session list, deleted after); first retry status = fail fast. ~65 s for 11 models.
  Picker shows ✅/❌ + reason and a re-check item.
- Leaving chat mid-turn (system Back or ←): dialog keep-in-background / Stop / Cancel. Re-entering chat resumes an in-flight
  turn via `/session/status` (busy row, live text, Stop). Stop's abort call runs on a detached scope (navigation cancels the UI scope).
- 2026-10-12 free-model status: OK big-pickle, space-bunny-free, mimo-v2.6-flash-free, longcat-2.5-preview-free; FAIL ling-3.1,
  nemotron-3.5/3-ultra, step-5 (Endpoint is unavailable), ling-3.0 (Model is unavailable), exo-free (deprecated), muse-spark (not in your country).
- Known: title generation uses paid `gpt-5.4-nano` → "Insufficient account funds" (harmless; our rename fallback names sessions).
  Reopening chat resets the picked model to the config default.
APK: `local-assets/dist/opencode-android-v0.5.0-beta.apk` + `...-RELEASE-NOTES.md`; installed on the Sony.

## Iteration 9 — internal guest cwd experiment for the Xiaomi/Android 15-16 crash (2026-09-14) — NOT device-tested
Root-cause reframing (details in Claude memory `pending-android15-startup-debug.md`): the failure line
`error: An unknown error occurred (Unexpected)` is Bun's own root-error printer (crash_handler.zig
`handleRootError`, `error.Unexpected` = a syscall errno Zig std did not enumerate), NOT opencode's JS —
it fires in Bun's pre-JS startup, which is why no opencode log line ever appears. Known Bun 1.3.x class:
Zig-std `statx`/`getcwd` without fallback (Bun #18913/#18036/#18746; fixed in Bun 1.4, but opencode
1.18.31 still ships Bun 1.3.14). Network/DNS and JIT theories are dead.
Experiment shipped as v0.4.1 (versionCode 3), APK `local-assets/dist/opencode-android-v0.4.1-beta-cwd.apk`:
- proot `-w` now points at an EMPTY app-private dir inside the rootfs (`/var/lib/opencode-cwd`,
  `ProotRuntime.GUEST_CWD`, created before launch) instead of the FUSE-backed `/projects`. The bind
  `-b <root>:/projects` is unchanged, so folder selection / per-session subfolders work exactly as before;
  the only thing that moved is the process cwd Bun probes at startup (getcwd, .env, bunfig.toml).
- Because the cwd no longer IS the project root, OpencodeClient now passes `?directory=/projects`
  explicitly on `/session`, `/config/providers`, `/command`, and ChatScreen's fallback createSession.
- Diagnostics bundle gained `proot exit: code N after Ns` / `proot still running after Ns` (both normal
  and deep-trace paths) + `guest cwd: … (attempts: N)` — a timed-out deep trace no longer reads like a crash.
Caveat: on the first friend's phone (07-13 on-wire) an INTERNAL project folder still failed, just later
(after config load) — so this build may only move the failure. If it still fails: tap "Повтор с
трассировкой" on THIS build; the last syscalls before `write(2, "…error…")` name the culprit.
Sony regression NOT run (no device attached at build time) — run it before handing this build around widely.

## Iteration 8 — selection-driven quoting + compact panel (2026-08-07) — ACCEPTED, tagged v0.4.0-beta
Quoting redesigned around the LIVE selection (user-accepted on device; versionName 0.4.0, code 2):
- Mechanism: Compose exposes no API to read a SelectionContainer's selection, so
  SelectionReportingToolbar wraps the platform TextToolbar — showMenu = "selection exists"
  (captures that selection's copy action), hide = cleared. Native COPY/SELECT ALL untouched.
  Quote = invoke captured copy action + read clipboard. Two instances: chat list + viewer
  (scoped via CompositionLocalProvider so the input field's own toolbar is stock).
- UX: input EMPTY + selection → collapsed '+' becomes '>' (tap = quote, '+' returns when
  selection clears). Input HAS text + selection → '❝ Цитата' appears between + and Файлы (tap =
  append). Viewer selection → bottom-bar filename swaps to '❝ Цитата' (quote lands in chat input
  behind the overlay; viewer stays open for multi-quoting). Old clipboard-quote removed from the
  + panel. Multi-line selections quote per-line; stacked quotes separated by a blank line
  (separate markdown blockquotes). Verified on-device: tapping the quote buttons does NOT drop
  the selection on Android 8.
- '+' panel no longer buries the text field under the keyboard on small screens: chips wrap via
  FlowRow (narrow ones share a row), chip padding horizontal-only, panel height-capped 180dp +
  verticalScroll fallback. Order: Папка, Усилие, Модель, Прикрепить, /команды.
- Known nits (fine per user): Папка+Усилие don't pair on 360dp RU because "(по умолчанию)" is
  wide; input draft still carries across session switch.

## Iteration 7.1 — full on-device verification + 3 fixes (2026-08-07) — DEVICE-TESTED ✓
All 8 Iteration-7 items verified on the Sony over ADB (screenshots each step):
- Stop mid-turn ✓ (server log confirms `error=Aborted` on the session); delete session ✓ incl.
  deleting the CURRENT session mid-turn (clean switch-away); .txt link → viewer ✓; Files chip ✓
  (populates from history, clears on session switch, tap→open); select→Copy→Quote ✓ incl. stacking
  (blank line between quotes); model-only save ✓ (opencode.json updated+merged, agent restarts,
  status "Модель сохранена — перезапуск агента…"); stuck warning ✓ — forced deterministically:
  send turn → `adb shell svc wifi disable` (LLM stream freezes, localhost poll alive) → red
  warning at ~2 min. Also reproduced organically when Zen's deepseek endpoint dropped the socket.
Bugs found during the pass, FIXED and re-verified on device:
- MD_REF matched a bare backticked `.txt`/`.md` (empty prefix) → phantom link + phantom entry in
  Files chip. Group 1 now `+?` (needs ≥1 char before the extension dot).
- .txt files rendered through the markdown pipeline in the viewer (dashes→bullets, lines merged).
  Viewer now renders *.txt verbatim: SelectionContainer + monospace Text.
- Aborted turn left the live "…" placeholder bubble. abortTurn now replaces a still-"…" bubble
  with new string turnStopped ("⏹ Stopped." / "⏹ Остановлено."); partial text is kept as-is.
Notes: input draft carries across session switch (left as-is, debatable); model dropdown says
"start the agent to load the list" during the restart the save itself triggers (cosmetic);
free-Zen upstream can drop mid-turn ("socket connection was closed unexpectedly") — opencode
retries; stuck warning covers the user meanwhile. Test artifact: test-notes.txt left in
OpenCodeProjects root (referenced by a kept session). Test sessions deleted.
NEXT: user brings more feedback → UI refactor iteration.

## Iteration 7 — usage-feedback batch 2 (2026-07-13) — compiles + installed, NOT yet UI-verified
Built + installed on the Sony (launches healthy, not blank). Each new control compile-clean but
needs interactive on-device verification (scripted ADB nav was flaky; ran low on context):
- #1 STOP/abort (top ask): busy row has a "■ Stop" button → cancels poll job + POST /session/:id/abort
  (OpencodeClient.abortTurn). turnJob tracked so Stop cancels the loop.
- #8 stuck warning: if no new output for ~2 min and not done, the working row shows red stuckWarning
  text + Stop (no auto-action, per user).
- #2 delete session: trailing 🗑 on each Sessions-menu item → OpencodeClient.deleteSession
  (DELETE /session/:id); switches away if the open one is deleted.
- #3 .txt: MD_REF regex + table isMd now match .md AND .txt; openMd reads any text file.
- #7 Settings model-only save: new "Save as default model" button (no key needed) →
  RootfsInstaller.writeModel (writes only opencode.json model) + restart. Key field/"Save credentials"
  stays separate for key changes.
- #4 "Files (N)" chip in the expanded input row between + and Send: lists files the agent
  touched/referenced this session (trackFiles scans replies via MD_REF; attachments added too),
  tap → openMd. touchedFiles cleared on session switch. Inline links kept.
- #5/#6 select+quote: agent replies + viewer wrapped in SelectionContainer (native long-press Copy);
  "❝ Quote" button in the + panel inserts the clipboard as a `> quotation` into the input (repeat to
  stack multiple quotes). Uses LocalClipboardManager.
NEW strings added to Strings.kt (EN+RU): stopTurn, deleteSession, filesChip(n), quoteButton,
stuckWarning, saveModel, saveModelHint, modelSaved.
DEFERRED (told user): none from this batch; still pending from before: #6.1 system .md/.txt opener
(intent-filter), SSE true-streaming (poll works), F-Droid signing.
TEST TOMORROW: Stop mid-turn; long research >2min (stuck warn); delete session; open .txt; change
default model in Settings w/o key; Files(N) chip populates + opens; select→Copy→Quote stacks.
APK: opencode-android/app/build/outputs/apk/debug/app-debug.apk (installed on Sony).

## Iteration 6 — deep-trace diagnostic for the Android-15 crash (2026-07-13)
On-wire session narrowed the A15 crash: `opencode --version` runs fine under proot+`-k`; `serve`
loads config then dies during bootstrap — only in the app's untrusted_app sandbox (by-hand runas_app
doesn't repro), regardless of internal-vs-/storage folder (storage bind ruled out), no SIGSYS. Real
exception is masked by opencode's "(Unexpected)". Built a remote-usable trap:
- Failed screen: 2nd button "Retry with deep trace" runs opencode under `proot -v 4` wrapped in
  /system/bin/sh, greps only failed-syscall (negative-result) lines to cacheDir, decodes them to
  "<syscall> → <ERRNO> ×count" (ENOENT sorted last = benign). Shows summary + guest log; copyable.
- proot verbose format decoded on-device: -v4 sysexit result `= 0xffff…<-errno>` (256-lastByte).
- Sony regression: normal boot still Active (deep path is opt-in only). Deep FAILURE-UI not
  exercised on-device (Sony boots), but the sh|grep|tail pipeline + parse validated by-hand (618
  benign failure lines for --version).
- APK: local-assets/dist/opencode-android-v0.3.0-beta-deeptrace.apk. Friend flow: open → red screen →
  "Повтор с трассировкой" → wait ~1-2 min → "Скопировать диагностику" → send. Abnormal errno on a
  socket/io_uring/prctl syscall = culprit. F-Droid signing would NOT fix (same untrusted_app sandbox).

## PENDING: Android 15 "Agent failed to start" (friend's phone)
opencode prints `error: An unknown error occurred (Unexpected)` once per retry and exits — proot/Bun
DID run, opencode crashes early in its own startup. Debug via ADB when the phone visits:
`adb logcat -d -s ProotRuntime` and
`adb shell run-as com.opencode.android sh -c "tail -n 100 files/rootfs/root/.local/share/opencode/log/*.log"`.
Also record model/Android build, `uname -r`, `getconf PAGE_SIZE`. Prime suspect: Bun tries io_uring on
kernel 6.x but Android SELinux denies it to apps (Sony's 4.4 kernel never triggers that path) —
candidate fix: proot `-k 4.14.0`. Fallback: build with `opencode serve --print-logs --log-level DEBUG`.

## Iteration 3 — folder access, warm-open chat, model catalog UX (2026-07-12) — DEVICE-TESTED ✓
All three features verified on the Sony over ADB (screenshots at each step):
- Warm-open: sent "What is 2+2?" ~10 s into a cold boot → status "Starting agent — your message is
  queued" → fired automatically on connect → reply "4". History loads into the same view.
- Folder change: Settings → Change folder… → browsed up to Documents → agent auto-restarted with
  the new bind (main screen shows new root, Active) → browsed back into OpenCode and restored.
- Model picker: caps lines render — "big-pickle 🆓 free · 200k ctx", paid models show
  "💲10/50 per MTok · 1M ctx" etc. (cost badge added after seeing the full Zen catalog lists
  paid claude-* models a free key can't use — cost is the practical availability signal).
NOTE for release notes: the Zen catalog is auth-aware server-side but does NOT hide paid models
from free keys — the 🆓/💲 badge is the user's guide; removed-model fallback keeps them unstuck.

## Iteration 4 — RU localization + answer language + "+" panel trio (2026-07-12) — DEVICE-TESTED ✓
Verified on the Sony over ADB: RU UI switches live + persists; agent answers RU to an EN question
in a fresh session ("List three benefits of walking" → Russian; water-cycle → Russian); /commands
lists+runs; effort chip correctly hidden for big-pickle (no variants); model caps lines render.
Also added + verified this pass:
- Rotation no longer erases a typed prompt (rememberSaveable + TextFieldValue.Saver).
- Keyboard collapses on send (Android 8 ignored clearFocus/keyboardController — fixed by moving
  focus to a 1.dp off-screen focusable + InputMethodManager.hideSoftInputFromWindow).
- After a turn, the question pins to the top so the answer reads top-down (effect-driven scroll
  keyed on busy→false, runs after final layout; scrolling from the network coroutine was unreliable).
- Language radios update instantly (local Compose `lang` state, not the non-observable prefs read);
  whole radio row is tappable. Brief visual lag only during the agent restart — acceptable per user.
- RU-answer instruction is now UNCONDITIONAL when UI=ru ("always answer in Russian regardless of the
  message/file language, unless asked otherwise"). NOTE: a pre-existing English-heavy session can
  still continue in English (conversation context overrides the system instruction) — fresh sessions
  answer RU reliably, which is the normal case for a RU user.
(release with the Android-15 fix as v0.3.0)
- **Localization (EN + ru-RU only)**: `ui/Strings.kt` — a `Strings` interface with `EnStrings`/`RuStrings`
  objects behind `LocalStrings` (staticCompositionLocalOf). NOT Android resources — instant switch,
  no activity recreation, fits "only two languages ever". MainActivity wraps NavHost in a
  CompositionLocalProvider keyed on a `language` state; Settings switcher flips it live. Default =
  device locale on first run (OnboardingState.language, "en"/"ru"). All wizard/main/settings/chat/
  folder-browser strings + the foreground-notification are translated. Model capability badges
  (ctx/MTok) stay untranslated on purpose (shared tech shorthand).
- **Agent answers in RU**: RootfsInstaller.setLanguageInstruction(ru) writes
  /root/.config/opencode/language.md and adds it to config `instructions` (read at agent startup).
  The instruction: "reply in the user's message language; UI is Russian so default to Russian."
  Applied on language switch (agent auto-restarts) and re-synced on every app open. Also handles
  RU questions under an EN UI because it says "follow the user's message language". Config writes
  now MERGE (updateConfig read-modify-write) so model/instructions don't clobber each other.
- **"+" panel trio** (all API contracts verified from opencode v1.17.17 source, not guessed):
  - Attach file: FolderBrowserDialog gained a file-pick mode (capped at project root); picking a
    file adds a file part `{type:"file", url:"file:///projects/<rel>", filename, mime}` to the
    prompt (canonical shape from SessionPrompt.resolvePromptParts). Chips above input, removable.
  - Effort/reasoning: top-level `variant` on prompt_async (a key from the model's `variants` map;
    "default"=no-op). Chip shows ONLY when the selected model exposes variants (big-pickle has none).
  - /commands: GET /command → {name, description}[]; run via POST /session/:id/command
    {command, arguments}. Listed in the panel, tap to run in the current session.
  - OpencodeClient: ModelInfo.variants added; startTurn takes variant + attachments; added
    listCommands()/runCommand().
Verify on device: RU UI end-to-end + persists; agent answers RU to RU question; language.md written;
attach a file → agent reads it; a model with variants shows the effort chip; /commands runs (e.g. /init).
- **Change project folder**: Settings → "Change folder…" opens a real folder browser
  (`FolderBrowserDialog.kt`, capped at shared-storage root); picking a folder persists it and
  auto-restarts the agent with the new proot bind (stop → await Stopped → start). This is how a
  user points the agent at e.g. their Books folder for reorganizing — anything outside the bound
  root is invisible to the guest, "just typing the path" can never work.
- **Warm-open chat** (hide the ~30-40s boot under typing time): Open Chat is available while the
  agent is Starting (and MainScreen shows it during boot). Sessions menu works from a local cache
  (`sessions_cache` prefs, refreshed on every listSessions); picking/creating a session while
  booting is honored on connect; a prompt sent during boot is queued (`pending`) and fired by the
  connect effect; on startup failure the queued prompt is restored to the input. ChatScreen now
  works with a nullable client; it also kicks the service if entered while Stopped.
- **Model catalog UX**: `listModels` now returns per-model capabilities parsed from
  /config/providers (context size, input/output modalities incl. image/voice, tool-call,
  reasoning) — shown as a caps line under each id in both the chat quick-pick and Settings.
  The chat picker re-queries the live catalog on every open (Zen rotates its free list), and if
  the selected model vanished the app falls back to the server default and says so in the status
  bar (no more dead-model deadlock). Catalog is auth-aware server-side (reflects current token).
Next release = v0.3.0 together with Android-15 fix. Verify on device: warm-open queue path
(open chat during boot, send, watch it fire), folder change → agent rebinds, model caps lines.
