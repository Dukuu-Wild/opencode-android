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
    data class Msg(val role: String, val text: String)
    /** Model catalog for one provider, plus that provider's recommended default id. */
    data class ProviderModels(val ids: List<String>, val default: String?)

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
        val arr = JSONArray(get("/session"))
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(Session(o.getString("id"), o.optString("title", "(untitled)"),
                    o.optString("directory").ifBlank { null }))
            }
        }
    }

    /** Existing messages for a session (persisted server-side in opencode.db), oldest first. */
    suspend fun getMessages(sessionId: String, directory: String? = null): List<Msg> = withContext(Dispatchers.IO) {
        val arr = JSONArray(get("/session/$sessionId/message" + dirQuery(directory)))
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val role = o.optJSONObject("info")?.optString("role") ?: continue
                val parts = o.optJSONArray("parts") ?: JSONArray()
                val text = buildString {
                    for (j in 0 until parts.length()) {
                        val p = parts.getJSONObject(j)
                        if (p.optString("type") == "text") append(p.optString("text"))
                    }
                }.trim()
                if (text.isNotEmpty()) add(Msg(role, text))
            }
        }
    }

    /** Live model catalog from GET /config/providers for the given provider id. */
    suspend fun listModels(providerId: String): ProviderModels = withContext(Dispatchers.IO) {
        val root = JSONObject(get("/config/providers"))
        val provs = root.optJSONArray("providers") ?: JSONArray()
        var ids = emptyList<String>()
        for (i in 0 until provs.length()) {
            val p = provs.getJSONObject(i)
            if (p.optString("id") == providerId) {
                val models = p.optJSONObject("models")
                ids = models?.keys()?.asSequence()?.toList()?.sorted() ?: emptyList()
                break
            }
        }
        val default = root.optJSONObject("default")?.optString(providerId)?.ifBlank { null }
        ProviderModels(ids, default)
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
    data class Turn(val text: String, val done: Boolean, val hasAssistant: Boolean)

    /**
     * Start a turn asynchronously (POST prompt_async returns 204 immediately). The turn runs
     * server-side regardless of the client connection, so there is no long-held request to time
     * out on complex/subagent research (request 1). Poll [latestTurn] for progress + completion.
     */
    suspend fun startTurn(
        sessionId: String, text: String, providerId: String, model: String, directory: String? = null,
    ): Unit = withContext(Dispatchers.IO) {
        val body = JSONObject().apply {
            if (providerId.isNotBlank() && model.isNotBlank()) {
                put("model", JSONObject().apply { put("providerID", providerId); put("modelID", model) })
            }
            put("parts", JSONArray().put(JSONObject().apply { put("type", "text"); put("text", text) }))
        }
        post("/session/$sessionId/prompt_async" + dirQuery(directory), body.toString(), http)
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
        Turn(text, done, true)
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
    }
}
