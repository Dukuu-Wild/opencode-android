package com.opencode.android.engine

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Which catalog models actually answer right now. Zen has no per-model health endpoint and its
 * catalog keeps listing models that are deprecated, geo-blocked or whose upstream is down, so the
 * only reliable signal is a tiny real prompt. Free models only — probing paid ones costs money.
 *
 * Results live for the app process (re-entering the chat doesn't re-probe); [check] re-runs.
 */
object ModelHealth {

    sealed interface Status {
        data object Checking : Status
        data object Ok : Status
        data class Failed(val reason: String) : Status
    }

    private val _state = MutableStateFlow<Map<String, Status>>(emptyMap())
    val state: StateFlow<Map<String, Status>> = _state

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var last: Triple<OpencodeClient, String, List<OpencodeClient.ModelInfo>>? = null

    /** Probes once per process; later calls are no-ops until [check] is called explicitly. */
    fun checkOnce(client: OpencodeClient, providerId: String, models: List<OpencodeClient.ModelInfo>) {
        if (job != null) return
        check(client, providerId, models)
    }

    /** Re-runs the last check (the picker's "check again" item). */
    fun recheck() {
        last?.let { (c, p, m) -> check(c, p, m) }
    }

    fun check(client: OpencodeClient, providerId: String, models: List<OpencodeClient.ModelInfo>) {
        last = Triple(client, providerId, models)
        val free = models.filter { it.costInput == 0.0 && it.costOutput == 0.0 }.map { it.id }
        if (free.isEmpty()) return
        job?.cancel()
        _state.value = free.associateWith { Status.Checking }
        job = scope.launch {
            // Sequential: an old phone runs one Bun agent loop at a time comfortably.
            for (id in free) {
                val st = try {
                    probe(client, providerId, id)
                } catch (e: CancellationException) {
                    throw e // superseded by a newer check — don't write stale results
                } catch (e: Exception) {
                    Status.Failed(e.message ?: e.javaClass.simpleName)
                }
                Log.i(TAG, "$id -> $st")
                _state.value = _state.value + (id to st)
            }
        }
    }

    private suspend fun probe(client: OpencodeClient, providerId: String, model: String): Status {
        // An explicit title also stops opencode from spending a title-generation call on it.
        val session = client.createSession(OpencodeClient.PROBE_TITLE_PREFIX + model, client.PROJECTS_DIR)
        try {
            client.startTurn(session.id, "Reply with exactly: OK", providerId, model, session.directory)
            val deadline = System.currentTimeMillis() + PROBE_TIMEOUT_MS
            while (System.currentTimeMillis() < deadline) {
                delay(1_500)
                val turn = runCatching { client.latestTurn(session.id) }.getOrNull() ?: continue
                if (turn.text.isNotEmpty()) return Status.Ok
                turn.error?.let { return Status.Failed(it.message) }
                if (turn.done) return Status.Ok // finished cleanly (e.g. reasoning-only reply)
                // First server retry already carries the provider's reason — don't sit through
                // the whole backoff (~80 s) just to learn the same thing.
                client.retryStatus(session.id, session.directory)?.let { return Status.Failed(it.message) }
            }
            return Status.Failed("timeout")
        } finally {
            // Cleanup must run even when a re-check cancelled this probe.
            withContext(NonCancellable) {
                runCatching { client.abortTurn(session.id, session.directory) }
                runCatching { client.deleteSession(session.id) }
            }
        }
    }

    private const val PROBE_TIMEOUT_MS = 90_000L
    private const val TAG = "ModelHealth"
}
