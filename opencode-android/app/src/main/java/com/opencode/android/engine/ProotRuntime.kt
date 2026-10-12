package com.opencode.android.engine

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.TimeUnit
import android.os.Process as AndroidProcess

/**
 * Runs the official opencode-linux-arm64-musl binary inside the bundled Alpine rootfs
 * via proot. proot is the ONLY thing this app ever exec()s, and it lives in
 * nativeLibraryDir as libproot.so, which keeps SELinux W^X rules satisfied (TASK §4.7).
 */
class ProotRuntime(private val context: Context) {

    @Volatile private var process: Process? = null
    @Volatile private var logThread: Thread? = null
    @Volatile private var maxLogLines = LOG_LINES
    @Volatile private var traceFile: File? = null
    private val logBuffer = ArrayDeque<String>(LOG_LINES)

    private fun shellQuote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    val isRunning: Boolean get() = process?.isAlive == true

    /**
     * @param hostWorkdir absolute host path of the project folder (real POSIX path:
     *   /storage/emulated/0/... with all-files access, or a filesDir copy for the SAF path)
     * @param serverPassword per-session Basic Auth password for `opencode serve`
     * @param verbose when true, run proot with syscall tracing (-v) and keep a large log ring so
     *   the failing host syscall before a crash is captured. Diagnostic only — noisy and slow, so
     *   it's the "Deep trace" retry path, never normal startup.
     */
    fun startServer(hostWorkdir: String, port: Int, serverPassword: String, verbose: Boolean = false): Process {
        check(!isRunning) { "opencode already running" }
        maxLogLines = if (verbose) VERBOSE_LOG_LINES else LOG_LINES
        synchronized(logBuffer) { logBuffer.clear() }

        val nativeDir = context.applicationInfo.nativeLibraryDir
        val proot = File(nativeDir, "libproot.so")
        val prootLoader = File(nativeDir, "libproot_loader.so")
        check(proot.exists()) { "libproot.so missing from nativeLibraryDir" }
        check(prootLoader.exists()) { "libproot_loader.so missing from nativeLibraryDir" }
        val rootfs = File(context.filesDir, "rootfs")

        // Defensive: a previous session's guest process may still hold the port (proot's
        // SIGTERM does not always cascade to the opencode child). Kill leftovers and wait
        // for the port to free, else the new opencode aborts with a bind ServeError.
        killLingeringGuest()
        if (!awaitPortFree(port, 8_000)) {
            Log.w(TAG, "port $port still busy after cleanup; starting anyway")
        }
        // Clear stale proot temp state — leftovers from a crashed run caused opencode to
        // abort (SIGABRT) on the next start (observed on-device 2026-07-09).
        val tmpDir = File(context.cacheDir, "proot-tmp").apply { deleteRecursively(); mkdirs() }
        // The guest's working directory lives INSIDE the rootfs (app-private storage), never on
        // /storage. Bun's pre-JS startup (getcwd, .env/bunfig probing) runs against the cwd, and on
        // Android 11+ the project root is FUSE-backed; an odd errno there surfaces as Bun's fatal
        // "An unknown error occurred (Unexpected)" before opencode's JS ever runs (v0.4.1 experiment).
        // Sessions always pass ?directory=/projects/..., so serve never needs the FUSE dir as cwd.
        File(rootfs, GUEST_CWD.trimStart('/')).mkdirs()

        val prootArgs = listOf(
            proot.absolutePath,
            "-r", rootfs.absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            // Report a pre-io_uring kernel release to the guest. io_uring arrived in kernel 5.1
            // and is blocked for apps by Android's SELinux policy on new (6.x) devices; Bun/musl
            // that version-gate it then take the safe fallback that already works on old kernels.
            // -k only changes uname(2) output — no runtime cost, no real syscall change — so it is
            // safe to keep permanently. Kept BELOW every target's real kernel (Sony ≈4.x) so we
            // never make software attempt a feature the real kernel lacks.
            "-k", FAKE_KERNEL_RELEASE,
        ) + (
            // -v 4 prints each syscall's RESULT (sysexit), so a failed one shows as
            // "= 0xffff…<-errno>". Only in the "Deep trace" retry (very noisy/slow).
            if (verbose) listOf("-v", "4") else emptyList()
        ) + listOf(
            // Bind the curated ROOT folder → /projects. Session subfolders live under it and
            // are reachable live (no restart), selected per-session via the API's ?directory=.
            "-b", "$hostWorkdir:/projects",
            "-w", GUEST_CWD,
            "--kill-on-exit",
            "/usr/local/bin/opencode", "serve",
            "--port", port.toString(),
            "--hostname", "127.0.0.1",
            // Stream opencode's own logs to stdout at DEBUG so the real error (not just its
            // top-level "Unexpected" message) lands in our log buffer / diagnostics screen.
            "--print-logs", "--log-level", "DEBUG",
        )

        // Deep trace produces enormous output, so instead of streaming it through the app we wrap
        // proot in a shell that greps ONLY the failed-syscall (negative-result) lines on-device
        // into a small file, then decode it after the crash (see parseTraceFailures).
        val cmd: List<String> = if (verbose) {
            val tf = File(context.cacheDir, "deep-trace.txt").apply { delete() }
            traceFile = tf
            val prootCmd = prootArgs.joinToString(" ") { shellQuote(it) }
            // Keep the last MEANINGFUL syscalls before the crash: sysexit lines minus the
            // busy-loop noise (clock/futex/sched/signals). Shows what opencode was actually doing
            // when it threw — the failed-syscall approach was a dead end (all failures were benign,
            // per the Sony baseline). tail keeps only the crash tail so the file stays small.
            val noise = "clock_gettime|sched_yield|futex|madvise|rt_sig|nanosleep|getpid|gettid"
            val shell = "$prootCmd 2>&1 | /system/bin/grep -a 'sysexit end:' " +
                "| /system/bin/grep -avE '$noise' | /system/bin/tail -n 300 > ${shellQuote(tf.absolutePath)}"
            listOf("/system/bin/sh", "-c", shell)
        } else {
            traceFile = null
            prootArgs
        }

        val pb = ProcessBuilder(cmd).apply {
            redirectErrorStream(true)
            environment().apply {
                // green-green-avk proot: static + libtalloc baked in; needs only bionic
                // libc/libdl (public NDK libs, always resolvable). loader is a separate helper.
                put("PROOT_LOADER", prootLoader.absolutePath)
                put("PROOT_TMP_DIR", tmpDir.absolutePath)
                put("PROOT_NO_SECCOMP", "1")
                put("HOME", "/root")
                put("PATH", "/usr/local/bin:/usr/local/sbin:/usr/bin:/usr/sbin:/bin:/sbin")
                put("TERM", "xterm-256color")
                put("OPENCODE_SERVER_PASSWORD", serverPassword)
                putAll(CpuFeatures.bunCompatEnv()) // ARMv8.0: disable DFG/FTL JIT tiers
            }
        }

        return pb.start().also { p ->
            process = p
            logThread = Thread {
                // A subprocess pipe can close, error, or be interrupted at shutdown — all normal.
                // This runs on a background thread, so ANY uncaught throwable here would crash the
                // whole app (that was the InterruptedIOException seen on the first on-device run).
                try {
                    val mirror = maxLogLines == LOG_LINES // avoid flooding logcat in verbose mode
                    p.inputStream.bufferedReader().forEachLine { line ->
                        if (mirror) Log.i(TAG, line)
                        synchronized(logBuffer) {
                            if (logBuffer.size >= maxLogLines) logBuffer.removeFirst()
                            logBuffer.addLast(line)
                        }
                    }
                } catch (t: Throwable) {
                    Log.i(TAG, "log reader stopped: ${t.javaClass.simpleName}: ${t.message}")
                }
            }.apply { isDaemon = true; name = "opencode-log" }.also { it.start() }
        }
    }

    /** Last output lines, for the diagnostics screen and startup-failure reporting. */
    fun recentLog(): List<String> = synchronized(logBuffer) { logBuffer.toList() }

    /**
     * The last meaningful syscalls before the crash, cleaned for readability: strips proot's
     * "proot info: vpid N: sysexit end: " prefix and the trailing "[regs]", and annotates a
     * negative result with its errno. Diffing this tail against a known-good (Sony) run pinpoints
     * the operation opencode died on.
     */
    fun traceTail(maxLines: Int = 120): List<String> {
        val f = traceFile ?: return emptyList()
        if (!f.exists()) return emptyList()
        val prefix = Regex("^.*sysexit end: ")
        val regs = Regex(" \\[0x[0-9a-f]+,.*$")
        val resultRe = Regex("= (0xf{6,}[0-9a-f]+)$")
        return runCatching {
            f.readLines().takeLast(maxLines).map { raw ->
                val line = raw.replaceFirst(prefix, "").replaceFirst(regs, "").trim()
                val errno = resultRe.find(line)?.groupValues?.get(1)?.let { hexToErrno(it) }
                if (errno != null) "$line  [$errno]" else line
            }
        }.getOrDefault(emptyList())
    }

    /** proot renders a failed syscall's result as 2's-complement -errno (e.g. 0x…fe = -2). */
    private fun hexToErrno(hex: String): String? {
        val lastByte = runCatching { hex.takeLast(2).toInt(16) }.getOrNull() ?: return null
        val errno = 256 - lastByte
        if (errno !in 1..133) return null
        return ERRNO[errno] ?: "E$errno"
    }

    /**
     * Tail of opencode's own log file inside the guest — this holds the real stack trace behind
     * the top-level "Unexpected" message, which --print-logs may not fully surface on a crash.
     */
    fun guestOpencodeLogTail(maxLines: Int = 60): List<String> = runCatching {
        val logDir = File(context.filesDir, "rootfs/root/.local/share/opencode/log")
        val newest = logDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".log") }
            ?.maxByOrNull { it.lastModified() } ?: return emptyList()
        newest.readLines().takeLast(maxLines)
    }.getOrDefault(emptyList())

    /**
     * Device/runtime facts that shape whether the guest boots (Android/kernel/ABI/page size).
     * Surfaced on the failure screen so a user's screenshot is enough to diagnose remotely.
     */
    fun deviceDiagnostics(): List<String> = buildList {
        add("app: ${context.packageName}")
        add("android: ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})")
        add("device: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
        add("abis: ${android.os.Build.SUPPORTED_ABIS.joinToString(",")}")
        add("kernel(real): ${System.getProperty("os.version") ?: "?"}")
        add("kernel(faked→guest): $FAKE_KERNEL_RELEASE")
        add("page_size: ${runCatching { android.system.Os.sysconf(android.system.OsConstants._SC_PAGESIZE) }.getOrDefault(-1L)}")
        add("proc/version: ${runCatching { File("/proc/version").readText().trim().take(200) }.getOrDefault("?")}")
    }

    fun stop(gracefulMs: Long = 5_000) {
        val p = process
        if (p != null) {
            p.destroy() // SIGTERM to proot; --kill-on-exit *should* tear down the guest tree
            if (!p.waitFor(gracefulMs, TimeUnit.MILLISECONDS)) p.destroyForcibly()
        }
        // proot's SIGTERM does not reliably kill the opencode child — kill any leftovers
        // ourselves so the port frees and a restart can bind (fixes Stop→Start failure).
        killLingeringGuest()
        logThread?.interrupt()
        logThread = null
        process = null
    }

    /** SIGKILL any of our own processes that are part of a proot/opencode guest tree. */
    private fun killLingeringGuest() {
        val markers = listOf("libproot.so", "/rootfs/", "opencode")
        val myUid = AndroidProcess.myUid()
        val self = AndroidProcess.myPid()
        File("/proc").listFiles { f -> f.isDirectory && f.name.all(Char::isDigit) }?.forEach { dir ->
            val pid = dir.name.toIntOrNull() ?: return@forEach
            if (pid == self) return@forEach
            val cmdline = runCatching {
                File(dir, "cmdline").readBytes().toString(Charsets.UTF_8).replace(' ', ' ')
            }.getOrNull() ?: return@forEach
            if (markers.none { it in cmdline }) return@forEach
            // only touch our own uid (killProcess silently no-ops on others anyway)
            val uid = runCatching {
                File(dir, "status").readLines().firstOrNull { it.startsWith("Uid:") }
                    ?.trim()?.split(Regex("\\s+"))?.getOrNull(1)?.toIntOrNull()
            }.getOrNull()
            if (uid == myUid) {
                Log.i(TAG, "killing lingering guest pid=$pid (${cmdline.take(60)})")
                AndroidProcess.killProcess(pid)
            }
        }
    }

    /**
     * True once nothing is LISTENing on [port] locally (parses /proc/net/tcp{,6}).
     * Only state 0A (LISTEN) counts — a lingering TIME_WAIT socket is not a real conflict.
     */
    private fun awaitPortFree(port: Int, timeoutMs: Long): Boolean {
        val hex = ":%04X".format(port) // local port is 4 hex digits after the colon
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val listening = sequenceOf("/proc/net/tcp", "/proc/net/tcp6").any { path ->
                runCatching {
                    File(path).readLines().drop(1).any { line ->
                        val cols = line.trim().split(Regex("\\s+"))
                        cols.getOrNull(1)?.endsWith(hex) == true && cols.getOrNull(3) == "0A"
                    }
                }.getOrDefault(false)
            }
            if (!listening) return true
            Thread.sleep(250)
        }
        return false
    }

    companion object {
        private const val TAG = "ProotRuntime"
        private const val LOG_LINES = 400
        private const val VERBOSE_LOG_LINES = 20000 // deep-trace ring: keep the syscalls before a crash
        const val DEFAULT_PORT = 4096
        /** Empty app-private dir used as the guest process cwd (see startServer). */
        const val GUEST_CWD = "/var/lib/opencode-cwd"
        // Pre-io_uring (kernel 5.1) release reported to the guest via proot -k. Below every
        // target's real kernel so no software attempts a feature the real kernel lacks.
        private const val FAKE_KERNEL_RELEASE = "4.4.0"

        // Common Linux errno numbers → names, for decoding proot's negative syscall results.
        private val ERRNO = mapOf(
            1 to "EPERM", 2 to "ENOENT", 9 to "EBADF", 11 to "EAGAIN", 12 to "ENOMEM",
            13 to "EACCES", 14 to "EFAULT", 16 to "EBUSY", 19 to "ENODEV", 22 to "EINVAL",
            25 to "ENOTTY", 38 to "ENOSYS", 88 to "ENOTSOCK", 93 to "EPROTONOSUPPORT",
            94 to "ESOCKTNOSUPPORT", 95 to "EOPNOTSUPP", 97 to "EAFNOSUPPORT", 110 to "ETIMEDOUT",
            111 to "ECONNREFUSED",
        )
    }
}
