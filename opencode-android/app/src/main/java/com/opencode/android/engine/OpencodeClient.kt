package com.opencode.android.engine

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Client for the local `opencode serve` REST API (OpenAPI spec at /doc).
 * Auth: HTTP Basic, user "opencode", password from OPENCODE_SERVER_PASSWORD.
 */
class OpencodeClient(
    private val port: Int,
    private val password: String,
) {
    private val base = "http://127.0.0.1:$port"
    private val auth = Credentials.basic("opencode", password)
    private val json = "application/json".toMediaType()

    // Short timeout for health/list probes.
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    // Long timeout for an agent turn (LLM latency + slow CPU can take minutes).
    private val turnHttp = http.newBuilder()
        .readTimeout(5, TimeUnit.MINUTES)
        .callTimeout(6, TimeUnit.MINUTES)
        .build()

    data class Session(val id: String, val title: String, val directory: String? = null)
    /** [error] is set for an assistant turn the server ended with an error (see [TurnError]). */
    data class Msg(val role: String, val text: String, val error: TurnError? = null)

    /**
     * Why the server ended a turn: info.error of the assistant message, e.g.
     * {"name":"APIError","data":{"message":"Upstream request failed: Endpoint is unavailable."}}.
     * [aborted] = the user pressed Stop (MessageAbortedError), not a model failure.
     */
    data class TurnError(val message: String, val aborted: Boolean)

    /** The server is auto-retrying a failing model call (GET /session/status type "retry"). */
    data class Retry(val attempt: Int, val message: String)

    /** One model's capabilities, as reported by the server's models.dev-backed catalog. */
    data class ModelInfo(
        val id: String,
        val name: String,
        val contextTokens: Long,
        val inputModalities: List<String>,
        val outputModalities: List<String>,
        val toolCall: Boolean,
        val reasoning: Boolean,
        val costInput: Double,
        val costOutput: Double,
        // Selectable reasoning/effort presets keyed by name in the catalog; "default" is the
        // no-op. Empty for models without variants (the effort switch is then hidden).
        val variants: List<String>,
    ) {
        /** Compact capability line for pickers, e.g. "🆓 free · 128k ctx · 🖼 image-in · 🛠 tools". */
        fun capsLine(): String {
            val parts = mutableListOf<String>()
            // A free key can only use free models — surface cost first so users don't pick a
            // model their token can't pay for.
            parts += if (costInput == 0.0 && costOutput == 0.0) "🆓 free"
            else "💲${fmtCost(costInput)}/${fmtCost(costOutput)} per MTok"
            if (contextTokens >= 1_000_000) parts += "${contextTokens / 1_000_000}M ctx"
            else if (contextTokens > 0) parts += "${contextTokens / 1000}k ctx"
            if ("image" in inputModalities) parts += "🖼 image-in"
            if ("audio" in inputModalities) parts += "🎤 voice-in"
            if ("video" in inputModalities) parts += "🎞 video-in"
            if ("pdf" in inputModalities) parts += "📄 pdf"
            if ("image" in outputModalities) parts += "🎨 image-out"
            if ("audio" in outputModalities) parts += "🔊 voice-out"
            if (toolCall) parts += "🛠 tools"
            if (reasoning) parts += "💭 reasoning"
            return parts.joinToString(" · ")
        }

        private fun fmtCost(v: Double): String =
            if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()
    }

    /** Model catalog for one provider, plus that provider's recommended default id. */
    data class ProviderModels(val models: List<ModelInfo>, val default: String?) {
        val ids: List<String> get() = models.map { it.id }
    }

    /** Polls until the server answers /doc or the timeout elapses. Returns true when up. */
    suspend fun awaitReady(timeoutMs: Long = 120_000, isProcessAlive: () -> Boolean): Boolean =
        withContext(Dispatchers.IO) {
            val deadline = System.currentTimeMillis() + timeoutMs
            var attempt = 0
            while (System.currentTimeMillis() < deadline) {
                if (!isProcessAlive()) {
                    Log.w(TAG, "awaitReady: process died, aborting")
                    return@withContext false
                }
                attempt++
                val t0 = System.currentTimeMillis()
                val ok = try {
                    val body = get("/doc")
                    Log.i(TAG, "probe #$attempt OK in ${System.currentTimeMillis() - t0}ms, body=${body.length}B")
                    body.isNotEmpty()
                } catch (t: Throwable) {
                    Log.w(TAG, "probe #$attempt failed in ${System.currentTimeMillis() - t0}ms: ${t.javaClass.simpleName}: ${t.message}")
                    false
                }
                if (ok) return@withContext true
                delay(2_000)
            }
            Log.w(TAG, "awaitReady: timed out after $attempt probes")
            false
        }

    suspend fun listSessions(): List<Session> = withContext(Dispatchers.IO) {
        // The server's cwd is an empty internal dir (ProotRuntime.GUEST_CWD), so name the project
        // root explicitly instead of relying on the cwd default.
        val arr = JSONArray(get("/session" + dirQuery(PROJECTS_DIR)))
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val title = o.optString("title", "(untitled)")
                if (title.startsWith(PROBE_TITLE_PREFIX)) continue // ModelHealth's throwaway sessions
                add(Session(o.getString("id"), title, o.optString("directory").ifBlank { null }))
            }
        }
    }

    /** Existing messages for a session (persisted server-side in opencode.db), oldest first. */
    suspend fun getMessages(sessionId: String, directory: String? = null): List<Msg> = withContext(Dispatchers.IO) {
        val arr = JSONArray(get("/session/$sessionId/message" + dirQuery(directory)))
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val info = o.optJSONObject("info") ?: continue
                val role = info.optString("role")
                val parts = o.optJSONArray("parts") ?: JSONArray()
                val text = buildString {
                    for (j in 0 until parts.length()) {
                        val p = parts.getJSONObject(j)
                        if (p.optString("type") == "text") append(p.optString("text"))
                    }
                }.trim()
                // Failed turns have no text — keep them so reopening a session still shows why.
                val error = turnError(info)
                if (text.isNotEmpty() || error != null) add(Msg(role, text, error))
            }
        }
    }

    /**
     * Live model catalog from GET /config/providers for the given provider id. The server
     * builds this against the configured auth, so it reflects what the current token can use
     * (Zen rotates its free list — callers should re-query when showing a picker).
     */
    suspend fun listModels(providerId: String): ProviderModels = withContext(Dispatchers.IO) {
        val root = JSONObject(get("/config/providers" + dirQuery(PROJECTS_DIR)))
        val provs = root.optJSONArray("providers") ?: JSONArray()
        val list = mutableListOf<ModelInfo>()
        for (i in 0 until provs.length()) {
            val p = provs.getJSONObject(i)
            if (p.optString("id") != providerId) continue
            val models = p.optJSONObject("models") ?: break
            for (key in models.keys()) {
                val m = models.optJSONObject(key) ?: continue
                // Fields live under "capabilities"; modalities are boolean maps
                // ({"image":true,...}), and the key is "toolcall" — verified against the live
                // /config/providers response of opencode 1.17.17.
                val caps = m.optJSONObject("capabilities")
                fun modality(direction: String): List<String> {
                    val o = caps?.optJSONObject(direction) ?: return emptyList()
                    return o.keys().asSequence().filter { o.optBoolean(it) }.toList()
                }
                list.add(ModelInfo(
                    id = key,
                    name = m.optString("name", key),
                    contextTokens = m.optJSONObject("limit")?.optLong("context", 0L) ?: 0L,
                    inputModalities = modality("input"),
                    outputModalities = modality("output"),
                    toolCall = caps?.optBoolean("toolcall") == true,
                    reasoning = caps?.optBoolean("reasoning") == true,
                    costInput = m.optJSONObject("cost")?.optDouble("input", 0.0) ?: 0.0,
                    costOutput = m.optJSONObject("cost")?.optDouble("output", 0.0) ?: 0.0,
                    variants = m.optJSONObject("variants")?.keys()?.asSequence()?.toList().orEmpty(),
                ))
            }
            break
        }
        val default = root.optJSONObject("default")?.optString(providerId)?.ifBlank { null }
        // Free models first (the practical choice for Zen free keys), then alphabetical.
        val sorted = list.sortedWith(
            compareBy({ it.costInput != 0.0 || it.costOutput != 0.0 }, { it.id }),
        )
        ProviderModels(sorted, default)
    }

    suspend fun createSession(title: String?, directory: String? = null): Session = withContext(Dispatchers.IO) {
        val body = JSONObject().apply { if (!title.isNullOrBlank()) put("title", title) }
        val o = JSONObject(post("/session" + dirQuery(directory), body.toString(), http))
        Session(o.getString("id"), o.optString("title", title ?: "(untitled)"),
            o.optString("directory").ifBlank { directory })
    }

    /**
     * Sets a session's title. Fallback for setups where opencode's own LLM auto-titling never
     * runs (e.g. free Zen models don't serve the internal title-generation call), so sessions
     * would otherwise stay "New session - <timestamp>" forever.
     */
    suspend fun renameSession(sessionId: String, title: String): Unit = withContext(Dispatchers.IO) {
        val body = JSONObject().put("title", title).toString()
        val req = Request.Builder()
            .url("$base/session/$sessionId")
            .header("Authorization", auth)
            .patch(body.toRequestBody(json))
            .build()
        http.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "PATCH /session/$sessionId -> HTTP ${resp.code}" }
        }
    }

    /** Guest path of the bound project root (proot -b hostWorkdir:/projects). */
    val PROJECTS_DIR = "/projects"

    private fun dirQuery(directory: String?): String =
        if (directory.isNullOrBlank()) "" else "?directory=" + java.net.URLEncoder.encode(directory, "UTF-8")

    /**
     * Sends a text prompt and waits for the full assistant turn, returning the concatenated
     * text of the reply. Uses the long-timeout client (LLM turns can take minutes on old CPUs).
     */
    /**
     * @param providerId/model sent explicitly so a stale/incorrect opencode.json default
     *   can't break chat (a wrong config default is what produced ProviderModelNotFound).
     */
    suspend fun sendMessage(
        sessionId: String,
        text: String,
        providerId: String,
        model: String,
        directory: String? = null,
    ): String = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            if (providerId.isNotBlank() && model.isNotBlank()) {
                put("model", JSONObject().apply {
                    put("providerID", providerId); put("modelID", model)
                })
            }
            put("parts", JSONArray().put(JSONObject().apply {
                put("type", "text"); put("text", text)
            }))
        }
        val resp = JSONObject(post("/session/$sessionId/message" + dirQuery(directory), body.toString(), turnHttp))
        val parts = resp.optJSONArray("parts") ?: JSONArray()
        buildString {
            for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (p.optString("type") == "text") append(p.optString("text"))
            }
        }.ifBlank { "(no text in reply)" }
    }

    /** A running/finished assistant turn: latest text so far, whether it has completed. */
    data class Turn(
        val text: String,
        val done: Boolean,
        val hasAssistant: Boolean,
        val error: TurnError? = null,
    )

    /** A file attached to a prompt. guestPath is the in-guest path, e.g. /projects/sub/a.md. */
    data class Attachment(val guestPath: String, val filename: String, val mime: String)

    /** A user/built-in slash command from GET /command. */
    data class Command(val name: String, val description: String)

    /**
     * Start a turn asynchronously (POST prompt_async returns 204 immediately). The turn runs
     * server-side regardless of the client connection, so there is no long-held request to time
     * out on complex/subagent research (request 1). Poll [latestTurn] for progress + completion.
     *
     * @param variant optional reasoning/effort preset (a key from the model's variants map;
     *   null or "default" means the model default).
     * @param attachments files sent as file parts alongside the text; opencode resolves the
     *   file:// url inside the guest (the project root is bound there).
     */
    suspend fun startTurn(
        sessionId: String,
        text: String,
        providerId: String,
        model: String,
        directory: String? = null,
        variant: String? = null,
        attachments: List<Attachment> = emptyList(),
    ): Unit = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            if (providerId.isNotBlank() && model.isNotBlank()) {
                put("model", JSONObject().apply { put("providerID", providerId); put("modelID", model) })
            }
            if (!variant.isNullOrBlank() && variant != "default") put("variant", variant)
            val parts = JSONArray().put(JSONObject().apply { put("type", "text"); put("text", text) })
            attachments.forEach { a ->
                parts.put(JSONObject().apply {
                    put("type", "file")
                    put("mime", a.mime)
                    put("filename", a.filename)
                    put("url", "file://" + a.guestPath)
                })
            }
            put("parts", parts)
        }
        post("/session/$sessionId/prompt_async" + dirQuery(directory), body.toString(), http)
    }

    /** All available slash commands (built-in + user), from GET /command. */
    suspend fun listCommands(): List<Command> = withContext(Dispatchers.IO) {
        val arr = JSONArray(get("/command" + dirQuery(PROJECTS_DIR)))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Command(o.getString("name"), o.optString("description"))
        }.sortedBy { it.name }
    }

    /** Run a slash command in a session (POST /session/:id/command). Async like a prompt. */
    suspend fun runCommand(
        sessionId: String, command: String, arguments: String = "", directory: String? = null,
    ): Unit = withContext(Dispatchers.IO) {
        val body = JSONObject().put("command", command).put("arguments", arguments).toString()
        post("/session/$sessionId/command" + dirQuery(directory), body, http)
    }

    /** Abort the running turn in a session (POST /session/:id/abort). Stops the agent (request 1). */
    suspend fun abortTurn(sessionId: String, directory: String? = null): Unit = withContext(Dispatchers.IO) {
        runCatching { post("/session/$sessionId/abort" + dirQuery(directory), "{}", http) }
    }

    /** Delete a session and its history (DELETE /session/:id) (request 2). */
    suspend fun deleteSession(sessionId: String): Unit = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url("$base/session/$sessionId")
            .header("Authorization", auth)
            .delete()
            .build()
        http.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "DELETE /session/$sessionId -> HTTP ${resp.code}" }
        }
    }

    /** Latest assistant message for the session: concatenated text, and whether it's finished. */
    suspend fun latestTurn(sessionId: String): Turn = withContext(Dispatchers.IO) {
        val arr = JSONArray(get("/session/$sessionId/message"))
        if (arr.length() == 0) return@withContext Turn("", false, false)
        val o = arr.getJSONObject(arr.length() - 1)
        val info = o.optJSONObject("info")
        if (info?.optString("role") != "assistant") return@withContext Turn("", false, false)
        val done = info.optJSONObject("time")?.has("completed") == true ||
            info.optString("finish").isNotBlank() || info.has("error")
        val parts = o.optJSONArray("parts") ?: JSONArray()
        val text = buildString {
            for (j in 0 until parts.length()) {
                val p = parts.getJSONObject(j)
                if (p.optString("type") == "text") append(p.optString("text"))
            }
        }.trim()
        Turn(text, done, true, turnError(info))
    }

    /** True while the session has a turn in flight (busy or retrying) — e.g. after the user left the chat. */
    suspend fun isBusy(sessionId: String, directory: String? = null): Boolean = withContext(Dispatchers.IO) {
        val type = JSONObject(get("/session/status" + dirQuery(directory))).optJSONObject(sessionId)?.optString("type")
        type == "busy" || type == "retry"
    }

    /** Non-null while the server is backing off and retrying this session's model call. */
    suspend fun retryStatus(sessionId: String, directory: String? = null): Retry? = withContext(Dispatchers.IO) {
        val st = JSONObject(get("/session/status" + dirQuery(directory))).optJSONObject(sessionId)
        if (st?.optString("type") != "retry") return@withContext null
        Retry(st.optInt("attempt", 1), st.optString("message").ifBlank { "?" })
    }

    private fun turnError(info: JSONObject): TurnError? {
        val e = info.optJSONObject("error") ?: return null
        val name = e.optString("name")
        val message = e.optJSONObject("data")?.optString("message")?.ifBlank { null } ?: name.ifBlank { "unknown error" }
        return TurnError(message, aborted = name == "MessageAbortedError")
    }

    private fun get(path: String): String {
        val req = Request.Builder().url(base + path).header("Authorization", auth).build()
        http.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "GET $path -> HTTP ${resp.code}" }
            return resp.body?.string().orEmpty()
        }
    }

    private fun post(path: String, jsonBody: String, client: OkHttpClient): String {
        val req = Request.Builder()
            .url(base + path)
            .header("Authorization", auth)
            .post(jsonBody.toRequestBody(json))
            .build()
        client.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "POST $path -> HTTP ${resp.code}: ${resp.body?.string()?.take(200)}" }
            return resp.body?.string().orEmpty()
        }
    }

    companion object {
        private const val TAG = "OpencodeClient"
        const val PROBE_TITLE_PREFIX = "model check: "
    }
}
