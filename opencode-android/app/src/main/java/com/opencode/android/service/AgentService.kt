package com.opencode.android.service

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.opencode.android.App
import com.opencode.android.MainActivity
import com.opencode.android.R
import com.opencode.android.engine.OpencodeClient
import com.opencode.android.engine.ProotRuntime
import com.opencode.android.onboarding.OnboardingState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.security.SecureRandom

/**
 * Foreground service (type specialUse — dataSync would be limited to ~6h/day on
 * Android 15) hosting the proot/opencode child process.
 */
class AgentService : LifecycleService() {

    private lateinit var runtime: ProotRuntime

    override fun onCreate() {
        super.onCreate()
        runtime = ProotRuntime(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_STOP -> {
                stopAgent()
                return START_NOT_STICKY
            }
            else -> {
                val workdir = intent?.getStringExtra(EXTRA_WORKDIR) ?: run {
                    stopSelf(); return START_NOT_STICKY
                }
                startAgent(workdir, intent.getBooleanExtra(EXTRA_DEEP, false))
            }
        }
        return START_STICKY
    }

    private fun startAgent(workdir: String, deep: Boolean = false) {
        val notification = buildNotification(workdir)
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }

        if (runtime.isRunning) return
        val onboarding = OnboardingState(this)
        val providerId = onboarding.providerId
        val model = onboarding.model
        val port = ProotRuntime.DEFAULT_PORT
        state.value = AgentState.Starting

        // Old ARMv8.0 CPUs intermittently crash Bun's JIT with SIGILL at startup even in compat
        // mode; a fresh start usually succeeds, so auto-retry a few times before giving up.
        if (deep) {
            // Deep trace: run once under proot -v 4 (very slow), wait for the crash, then decode
            // the failed-syscall trace. Never awaits readiness — on the target it crashes.
            lifecycleScope.launch {
                val password = generatePassword()
                val t0 = System.currentTimeMillis()
                val process = runtime.startServer(workdir, port, password, verbose = true)
                val deadline = t0 + DEEP_TRACE_TIMEOUT_MS
                while (process.isAlive && System.currentTimeMillis() < deadline) {
                    kotlinx.coroutines.delay(1000)
                }
                // Say whether the trace ends in a real exit or a still-running process, otherwise
                // a timed-out trace tail reads like a crash site.
                val outcome = processOutcome(process, t0)
                // Ensure proot is dead so the shell's grep|tail pipe hits EOF and flushes the
                // trace file, then give it a moment before parsing.
                runtime.stop()
                kotlinx.coroutines.delay(800)
                val diag = buildList {
                    addAll(runtime.deviceDiagnostics())
                    add(outcome)
                    add("── opencode log ──")
                    val guest = runtime.guestOpencodeLogTail(30)
                    if (guest.isEmpty()) add("(no guest log file written)") else addAll(guest)
                    add("── last syscalls before crash (deep trace) ──")
                    val tail = runtime.traceTail(120)
                    if (tail.isEmpty()) add("(trace empty — timed out or no output)") else addAll(tail)
                }
                state.value = AgentState.Failed(diag)
            }
            return
        }

        lifecycleScope.launch {
            var up = false
            var attempt = 0
            var password = ""
            var outcome = ""
            val maxAttempts = MAX_START_ATTEMPTS
            while (!up && attempt < maxAttempts) {
                attempt++
                if (runtime.isRunning) runtime.stop()
                password = generatePassword()
                val t0 = System.currentTimeMillis()
                val process = runtime.startServer(workdir, port, password)
                val client = OpencodeClient(port, password)
                up = client.awaitReady { process.isAlive }
                outcome = processOutcome(process, t0)
                if (!up && attempt < maxAttempts) {
                    android.util.Log.w("AgentService", "start attempt $attempt failed (likely Bun SIGILL); retrying")
                    runtime.stop()
                    kotlinx.coroutines.delay(1500)
                }
            }
            state.value = if (up) {
                AgentState.Running(port, password, workdir, providerId, model)
            } else {
                // Assemble a self-contained diagnostic bundle BEFORE stop() tears things down:
                // device facts + the guest's own opencode log + our streamed stdout tail. In deep
                // mode, lead with the filtered failed-syscall lines — the likely culprit.
                val diag = buildList {
                    addAll(runtime.deviceDiagnostics())
                    add("guest cwd: ${ProotRuntime.GUEST_CWD} (attempts: $attempt)")
                    add(outcome)
                    add("── opencode log ──")
                    val guest = runtime.guestOpencodeLogTail(60)
                    if (guest.isEmpty()) add("(no guest log file written)") else addAll(guest)
                    add("── serve stdout tail ──")
                    addAll(runtime.recentLog().takeLast(40))
                }
                runtime.stop()
                AgentState.Failed(diag)
            }
        }
    }

    /** "proot exit: code N after Ns" or "proot still running after Ns" for the diagnostics bundle. */
    private fun processOutcome(process: Process, startedAt: Long): String {
        val secs = (System.currentTimeMillis() - startedAt) / 1000
        return if (process.isAlive) "proot still running after ${secs}s (not a crash — timed out)"
        else "proot exit: code ${runCatching { process.exitValue() }.getOrDefault(-1)} after ${secs}s"
    }

    private fun stopAgent() {
        runtime.stop()
        state.value = AgentState.Stopped
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        runtime.stop()
        if (state.value !is AgentState.Failed) state.value = AgentState.Stopped
        super.onDestroy()
    }

    private fun buildNotification(workdir: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, AgentService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val s = com.opencode.android.ui.stringsFor(OnboardingState(this).language)
        return NotificationCompat.Builder(this, App.AGENT_CHANNEL_ID)
            .setContentTitle(s.notifTitle)
            .setContentText(s.notifRunningIn(workdir.substringAfterLast('/')))
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, s.notifStop, stopIntent)
            .build()
    }

    private fun generatePassword(): String {
        val bytes = ByteArray(18)
        SecureRandom().nextBytes(bytes)
        return android.util.Base64.encodeToString(
            bytes, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING,
        )
    }

    sealed interface AgentState {
        data object Stopped : AgentState
        data object Starting : AgentState
        data class Running(
            val port: Int,
            val password: String,
            val workdir: String,
            val providerId: String,
            val model: String,
        ) : AgentState
        data class Failed(val logTail: List<String>) : AgentState
    }

    companion object {
        const val EXTRA_WORKDIR = "workdir"
        const val EXTRA_DEEP = "deep"
        const val ACTION_STOP = "com.opencode.android.STOP"
        private const val NOTIF_ID = 1
        private const val MAX_START_ATTEMPTS = 4 // ARMv8.0 Bun SIGILL is intermittent; retry
        private const val DEEP_TRACE_TIMEOUT_MS = 150_000L // proot -v 4 is ~10-50× slower

        /** Observed by the UI; single-process app so a static flow is sufficient. */
        val state: MutableStateFlow<AgentState> = MutableStateFlow(AgentState.Stopped)
        val stateFlow: StateFlow<AgentState> get() = state

        /** @param deep run proot with syscall tracing for the diagnostics screen (slow, one attempt). */
        fun start(context: Context, workdir: String, deep: Boolean = false) {
            val intent = Intent(context, AgentService::class.java)
                .putExtra(EXTRA_WORKDIR, workdir)
                .putExtra(EXTRA_DEEP, deep)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, AgentService::class.java).setAction(ACTION_STOP),
            )
        }
    }
}
