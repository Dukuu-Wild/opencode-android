package com.opencode.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownTypography
import com.opencode.android.engine.ModelHealth
import com.opencode.android.engine.OpencodeClient
import com.opencode.android.onboarding.OnboardingState
import com.opencode.android.service.AgentService
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private data class ChatMsg(val role: String, val text: String)

// Compose has no public API to read a SelectionContainer's selected text, but the text toolbar
// is a supported seam: showMenu fires whenever a selection exists (carrying its copy action),
// hide fires when it's cleared. Wrapping the platform toolbar lets the UI know "something is
// selected" and quote it on demand, while the native COPY/SELECT ALL menu keeps working.
private class SelectionReportingToolbar(
    private val platform: TextToolbar,
    private val onSelectionCopy: ((() -> Unit)?) -> Unit,
) : TextToolbar {
    override val status: TextToolbarStatus get() = platform.status
    override fun hide() {
        onSelectionCopy(null)
        platform.hide()
    }
    override fun showMenu(
        rect: androidx.compose.ui.geometry.Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?,
    ) {
        onSelectionCopy(onCopyRequested)
        platform.showMenu(rect, onCopyRequested, onPasteRequested, onCutRequested, onSelectAllRequested)
    }
}

// Session list cache: lets the Sessions menu (and session pick) work during the ~30-40 s agent
// boot, before the server can be asked. Refreshed on every successful listSessions.
private fun saveSessionCache(prefs: android.content.SharedPreferences, list: List<OpencodeClient.Session>) {
    val arr = JSONArray()
    list.forEach { s ->
        arr.put(JSONObject().put("id", s.id).put("title", s.title).put("directory", s.directory ?: ""))
    }
    prefs.edit().putString("sessions", arr.toString()).apply()
}

// Minimal extension→MIME map so image/PDF attachments are typed correctly for the model;
// everything else is treated as text (the common case for a coding agent).
private fun guessMime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "gif" -> "image/gif"
    "webp" -> "image/webp"
    "pdf" -> "application/pdf"
    else -> "text/plain"
}

private fun loadSessionCache(prefs: android.content.SharedPreferences): List<OpencodeClient.Session> =
    runCatching {
        val arr = JSONArray(prefs.getString("sessions", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            OpencodeClient.Session(
                o.getString("id"), o.optString("title"),
                o.optString("directory").ifBlank { null },
            )
        }
    }.getOrDefault(emptyList())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(onBack: () -> Unit) {
    val agentState by AgentService.stateFlow.collectAsState()
    val running = agentState as? AgentService.AgentState.Running
    val context = LocalContext.current
    val s = LocalStrings.current
    val onboarding = remember { OnboardingState(context) }

    // Warm-open: the chat is fully usable while the agent boots — sessions come from a local
    // cache and a sent prompt is queued until the server is up. Only an unconfigured install
    // has nothing to show.
    if (onboarding.projectPath == null) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text(s.completeWizardFirst)
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onBack) { Text(s.back) }
        }
        return
    }
    // Entered chat with the agent stopped (after Stop, or Android killed the service) — kick it.
    LaunchedEffect(agentState is AgentService.AgentState.Stopped) {
        if (agentState is AgentService.AgentState.Stopped) {
            AgentService.start(context, onboarding.projectPath!!)
        }
    }
    val workdir = running?.workdir ?: onboarding.projectPath!!
    val client = remember(running?.port, running?.password) {
        running?.let { OpencodeClient(it.port, it.password) }
    }
    val scope = rememberCoroutineScope()
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val view = androidx.compose.ui.platform.LocalView.current
    // Collapsing the IME on Android 8: the text field re-opens the keyboard as long as it holds
    // focus, and clearFocus() doesn't release it here. Moving focus to a tiny non-text focusable
    // ends the input session; the platform InputMethodManager hide then sticks.
    val focusSink = remember { androidx.compose.ui.focus.FocusRequester() }
    fun hideKeyboard() {
        runCatching { focusSink.requestFocus() }
        (context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
            as? android.view.inputmethod.InputMethodManager)
            ?.hideSoftInputFromWindow(view.windowToken, 0)
    }
    val messages = remember { mutableStateListOf<ChatMsg>() }
    val sessionCache = remember {
        context.getSharedPreferences("sessions_cache", android.content.Context.MODE_PRIVATE)
    }
    // Seed from the cache so the Sessions menu works before the server is reachable.
    val sessions = remember {
        mutableStateListOf<OpencodeClient.Session>().apply { addAll(loadSessionCache(sessionCache)) }
    }
    // TextFieldValue (not String) so the cursor position survives the collapsed↔expanded
    // InputBar branch swap — a plain String resets the cursor to 0 on the first typed char.
    // rememberSaveable so a typed-but-unsent prompt survives a rotation (config change recreates
    // the activity); TextFieldValue has a built-in Saver.
    var input by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue("")) }
    fun setInput(text: String) { input = TextFieldValue(text, TextRange(text.length)) }
    // Live-selection state for quoting: non-null while text is selected in a reply / the viewer.
    // The stored lambda is that selection's copy action (see SelectionReportingToolbar).
    var chatSelCopy by remember { mutableStateOf<(() -> Unit)?>(null) }
    var viewerSelCopy by remember { mutableStateOf<(() -> Unit)?>(null) }
    val platformToolbar = LocalTextToolbar.current
    val chatToolbar = remember(platformToolbar) { SelectionReportingToolbar(platformToolbar) { chatSelCopy = it } }
    val viewerToolbar = remember(platformToolbar) { SelectionReportingToolbar(platformToolbar) { viewerSelCopy = it } }
    // Quote the current selection into the input as `> …` lines (no manual Copy step): run the
    // selection's copy action, then lift the text it produced from the clipboard.
    fun quoteFromSelection(copySelection: (() -> Unit)?) {
        copySelection?.invoke() ?: return
        val q = clipboard.getText()?.text?.trim()
        if (q.isNullOrBlank()) return
        val quoted = q.lines().joinToString("\n") { "> $it" }
        val cur = input.text
        // Blank line before the new quote: consecutive quotes must stay separate markdown
        // blockquotes instead of merging into one.
        setInput((if (cur.isBlank()) "" else cur.trimEnd('\n') + "\n\n") + quoted + "\n")
    }
    var sessionId by remember { mutableStateOf<String?>(null) }
    var sessionMenuOpen by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf(s.statusConnecting) }
    var busy by remember { mutableStateOf(false) }
    // Running turn's poll coroutine (so Stop can cancel it) + "no progress for a while" flag (#1/#8).
    var turnJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var stuck by remember { mutableStateOf(false) }
    // Server-side auto-retry of a failing model call ("Retry #N — reason"), shown in the busy row.
    var retryNote by remember { mutableStateOf<String?>(null) }
    // Files the agent touched/referenced this session — surfaced as a "Files (N)" chip (#4).
    val touchedFiles = remember { mutableStateListOf<String>() }
    // Warm-open queue: a prompt sent (and/or "new session" tapped) while the agent is still
    // booting is held here and replayed by the connect effect once the server answers.
    var pending by remember { mutableStateOf<String?>(null) }
    var pendingNew by remember { mutableStateOf(false) }
    var panelOpen by remember { mutableStateOf(false) }
    // Guest directory for the current session ("/projects" = the curated root Documents/OpenCode;
    // each new session gets its own subfolder). Passed as ?directory= so the agent's file tools
    // operate in that folder (request 4).
    var currentDir by remember { mutableStateOf("/projects") }
    // In-app .md viewer overlay: (filename, rendered content) or null when closed.
    var viewer by remember { mutableStateOf<Pair<String, String>?>(null) }
    var model by remember(running?.model) { mutableStateOf(running?.model ?: onboarding.model) }
    var modelOptions by remember { mutableStateOf<List<OpencodeClient.ModelInfo>>(emptyList()) }
    var folderOptions by remember { mutableStateOf<List<String>>(emptyList()) }
    // "+" panel state: reasoning/effort variant (null = model default), files attached to the
    // next message, the slash-command list, and the file-picker dialog toggle.
    var variant by remember { mutableStateOf<String?>(null) }
    val attachments = remember { mutableStateListOf<OpencodeClient.Attachment>() }
    var commands by remember { mutableStateOf<List<OpencodeClient.Command>>(emptyList()) }
    var showFilePicker by remember { mutableStateOf(false) }
    // Variants available for the currently selected model (drives the effort chip visibility).
    val modelVariants = modelOptions.firstOrNull { it.id == model }?.variants ?: emptyList()
    // Refresh the subfolder list whenever the panel opens (picks up agent-created folders).
    LaunchedEffect(panelOpen) {
        if (panelOpen) folderOptions = runCatching {
            java.io.File(workdir).listFiles()?.filter { it.isDirectory }
                ?.map { it.name }?.sorted() ?: emptyList()
        }.getOrDefault(emptyList())
    }
    val listState = rememberLazyListState()
    // Question to pin to the top once its turn finishes (see the LaunchedEffect further down).
    var pinQuestionIdx by remember { mutableStateOf(-1) }
    // "Agent still working — keep in background / stop?" when leaving mid-turn.
    var confirmLeave by remember { mutableStateOf(false) }
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()

    // A session's home directory is fixed server-side at creation; opencode calls realPath() on
    // it every turn, so if that folder is missing the turn crashes (ENOENT) no matter what
    // ?directory we pass. Create it on the host so the bind exposes it. Returns a usable guest dir.
    fun ensureDir(dir: String?): String {
        if (dir == null || !dir.startsWith("/projects")) return "/projects"
        val sub = dir.removePrefix("/projects").trimStart('/')
        if (sub.isNotEmpty()) runCatching { java.io.File(workdir, sub).mkdirs() }
        return dir
    }

    // Collect file references (.md/.txt) from a reply so the "Files (N)" chip can list them (#4).
    // The server's own reason instead of a generic placeholder (Stop → "Stopped").
    fun errorText(e: OpencodeClient.TurnError): String =
        if (e.aborted) s.turnStopped else s.turnError(e.message)

    // Declared up here: openSession's parameter shadows the strings object `s`.
    fun noReplyMsg() = ChatMsg("agent", s.noReplyHint)

    fun historyText(m: OpencodeClient.Msg): String =
        if (m.text.isEmpty() && m.error != null) errorText(m.error) else m.text

    fun trackFiles(text: String) {
        MD_REF.findAll(text).forEach { m ->
            val p = m.groupValues[1].ifEmpty { m.groupValues[2] }
            if (p.isNotBlank() && touchedFiles.none { it == p }) touchedFiles.add(p)
        }
    }

    fun setAgentMsg(i: Int, text: String) {
        if (i in messages.indices) messages[i] = ChatMsg("agent", text)
        trackFiles(text)
    }

    /**
     * Polls a running turn until it finishes, streaming text into messages[agentIdx], then shows
     * the server's error (or the no-reply hint) if nothing arrived. Returns the final text.
     */
    suspend fun pollTurn(cl: OpencodeClient, sid: String, agentIdx: Int, questionIdx: Int): String {
        var lastText = ""
        var lastError: OpencodeClient.TurnError? = null
        var stable = 0
        var pinned = false
        var lastChange = System.currentTimeMillis()
        val deadline = System.currentTimeMillis() + 30 * 60 * 1000L
        while (System.currentTimeMillis() < deadline) {
            kotlinx.coroutines.delay(2000)
            val turn = runCatching { cl.latestTurn(sid) }.getOrNull() ?: continue
            lastError = turn.error
            retryNote = runCatching { cl.retryStatus(sid, currentDir) }.getOrNull()
                ?.let { s.turnRetrying(it.attempt, it.message) }
            if (turn.hasAssistant && turn.text.isNotEmpty()) {
                setAgentMsg(agentIdx, turn.text)
                // Pin the question to the top ONCE the answer exists, so the reply reads
                // top-down (can't scroll there before there's content below it — request).
                if (!pinned) { pinned = true; runCatching { listState.animateScrollToItem(questionIdx) } }
                if (turn.text != lastText) { lastChange = System.currentTimeMillis(); stuck = false }
                stable = if (turn.text == lastText) stable + 1 else 0
                lastText = turn.text
            }
            // No new output for ~2 min and not finished → flag "stuck" so the user can Stop (#8).
            if (!turn.done && System.currentTimeMillis() - lastChange > 120_000) stuck = true
            if (turn.done || (turn.hasAssistant && stable >= 4)) break
        }
        stuck = false
        retryNote = null
        if (lastText.isBlank()) setAgentMsg(agentIdx, lastError?.let(::errorText) ?: s.noReplyHint)
        pinQuestionIdx = questionIdx // effect pins it once busy clears + layout settles
        busy = false
        turnJob = null
        return lastText
    }

    // Turns run server-side, so one started before the user left the chat is still going when
    // they come back — pick it up again (busy row, live text, Stop) instead of a stale history.
    fun resumeIfRunning(cl: OpencodeClient, sid: String) {
        if (busy) return
        turnJob = scope.launch {
            val inFlight = runCatching { cl.isBusy(sid, currentDir) }.getOrDefault(false)
            if (sessionId != sid || busy) return@launch
            if (!inFlight) {
                // Same gap at the very end: the last question has no reply and nothing is running.
                if (messages.lastOrNull()?.role == "you") messages.add(noReplyMsg())
                return@launch
            }
            // History ends with the in-flight question, plus its partial reply if any text arrived.
            val agentIdx = messages.lastIndex.takeIf { it >= 0 && messages[it].role == "agent" }
                ?: messages.size.also { messages.add(ChatMsg("agent", "…")) }
            busy = true
            stuck = false
            // The history auto-scroll skips while busy — bring the live turn + busy row into view.
            kotlinx.coroutines.delay(100)
            runCatching { listState.animateScrollToItem(messages.size) }
            pollTurn(cl, sid, agentIdx, (agentIdx - 1).coerceAtLeast(0))
        }
    }

    fun openSession(s: OpencodeClient.Session) {
        sessionId = s.id
        currentDir = ensureDir(s.directory)
        sessionMenuOpen = false
        pendingNew = false
        messages.clear(); touchedFiles.clear()
        val cl = client ?: return // picked from cache while booting — history loads on connect
        scope.launch {
            // load by session id — the session carries its own directory server-side
            runCatching { cl.getMessages(s.id) }.getOrDefault(emptyList()).forEach { m ->
                // A question followed by another question lost its reply (e.g. stopped mid-retry,
                // which leaves no assistant message) — say so instead of a silent gap.
                if (m.role == "user" && messages.lastOrNull()?.role == "you") messages.add(noReplyMsg())
                messages.add(ChatMsg(if (m.role == "user") "you" else "agent", historyText(m)))
                if (m.role != "user") trackFiles(m.text)
            }
            resumeIfRunning(cl, s.id)
        }
    }
    fun newSession() {
        sessionMenuOpen = false
        val cl = client ?: run {
            // Booting: remember the choice; the connect effect creates the session server-side.
            pendingNew = true; sessionId = null; currentDir = "/projects"; messages.clear(); touchedFiles.clear(); return
        }
        scope.launch {
            // No title → opencode auto-names the session from the conversation topic (request 7).
            val s = runCatching { cl.createSession(null, "/projects") }.getOrNull() ?: return@launch
            sessions.add(0, s); sessionId = s.id; currentDir = "/projects"; messages.clear(); touchedFiles.clear()
        }
    }
    fun refreshSessions() {
        val cl = client ?: return
        scope.launch {
            val list = runCatching { cl.listSessions() }.getOrNull() ?: return@launch
            sessions.clear(); sessions.addAll(list)
            saveSessionCache(sessionCache, list)
        }
    }
    // Providers rotate their catalogs (Zen's free list changes over time), so re-query on every
    // picker open; if the selected model was removed, fall back to the server default so the
    // user is never stuck sending to a dead model id.
    fun refreshModels() {
        val cl = client ?: return
        scope.launch {
            val pm = runCatching { cl.listModels(running?.providerId.orEmpty()) }.getOrNull()
                ?: return@launch
            modelOptions = pm.models
            // Background probe of which free models answer right now (once per app run).
            ModelHealth.checkOnce(cl, running?.providerId.orEmpty(), pm.models)
            if (pm.models.isNotEmpty() && pm.models.none { it.id == model }) {
                val fallback = pm.default ?: pm.models.first().id
                status = s.modelGone(model, fallback)
                model = fallback
            }
            // Selected model may lack the previously-chosen variant — drop it if so.
            val vs = pm.models.firstOrNull { it.id == model }?.variants ?: emptyList()
            if (variant != null && variant !in vs) variant = null
        }
    }
    fun refreshCommands() {
        val cl = client ?: return
        scope.launch { commands = runCatching { cl.listCommands() }.getOrDefault(emptyList()) }
    }
    // Map a picked host file to a guest attachment: the project root is bound at /projects, so a
    // file under workdir becomes /projects/<relative>; files outside the root can't be reached by
    // the guest and are rejected.
    fun attachHostFile(f: java.io.File): Boolean {
        val rel = f.absolutePath.removePrefix(java.io.File(workdir).absolutePath).trimStart('/')
        if (rel.isBlank() || rel == f.absolutePath) return false
        if (attachments.any { it.filename == rel }) return true
        attachments.add(OpencodeClient.Attachment("/projects/$rel", rel, guessMime(f.name)))
        return true
    }
    // Read a referenced .md and show it in the overlay viewer. The agent may reference it as a
    // guest path (/projects/… or /project/…), relative to the session folder, or a bare name —
    // map all of those back to real host storage (request 6).
    fun openMd(encodedRef: String) {
        val ref = decodeMdPath(encodedRef) // linkifyMd %-encodes spaces; raw paths decode unchanged
        scope.launch {
            val root = java.io.File(workdir)
            val sessionBase = java.io.File(workdir + currentDir.removePrefix("/projects"))
            val candidates = when {
                ref.startsWith("/projects") -> listOf(java.io.File(root, ref.removePrefix("/projects").trimStart('/')))
                ref.startsWith("/project") -> listOf(java.io.File(root, ref.removePrefix("/project").trimStart('/')))
                ref.startsWith("/") -> listOf(java.io.File(ref), java.io.File(root, ref.trimStart('/')))
                else -> listOf(java.io.File(sessionBase, ref), java.io.File(root, ref))
            }
            val file = candidates.firstOrNull { it.isFile }
            val content = file?.let { runCatching { it.readText() }.getOrNull() }
                ?: s.couldNotOpen(ref, candidates.joinToString("\n") { "- `${it.path}`" })
            viewer = (file?.name ?: ref) to content
        }
    }

    // Boot-state status line (Running's "Ready" comes from the connect effect below send()).
    LaunchedEffect(agentState) {
        when (agentState) {
            is AgentService.AgentState.Starting, is AgentService.AgentState.Stopped ->
                status = s.statusStarting
            is AgentService.AgentState.Failed -> {
                status = s.statusFailedShort
                pending?.let { setInput(it); pending = null } // give the queued prompt back
            }
            else -> {}
        }
    }
    // Auto-scroll to the newest message when content is added OUTSIDE an active turn (session
    // load, warm-open queued bubble). During a turn we deliberately don't jump to the bottom —
    // the question is pinned to the top so the answer reads top-down.
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty() && !busy) listState.animateScrollToItem(messages.size - 1)
    }
    // When a turn finishes, pin its question to the top so the whole answer reads top-down. Done
    // in an effect (not the network coroutine) so it runs after the final layout settles —
    // scrolling mid-layout from the coroutine didn't land reliably.
    LaunchedEffect(busy, pinQuestionIdx) {
        if (!busy && pinQuestionIdx >= 0) {
            kotlinx.coroutines.delay(50)
            runCatching { listState.animateScrollToItem(pinQuestionIdx) }
            pinQuestionIdx = -1
        }
    }

    // Stop the running turn: cancel the poll loop and tell the server to abort the agent (#1).
    fun abortTurn() {
        val sid = sessionId
        val cl = client
        turnJob?.cancel()
        turnJob = null
        busy = false
        stuck = false
        retryNote = null
        // If nothing streamed in yet, the live placeholder "…" would linger — label it instead.
        // Partial text that did arrive is kept as-is.
        val i = messages.indexOfLast { it.role == "agent" }
        if (i >= 0 && messages[i].text == "…") messages[i] = ChatMsg("agent", s.turnStopped)
        // Detached scope: "Stop" in the leave dialog navigates away at once, which cancels `scope`.
        val dir = currentDir
        if (sid != null && cl != null) {
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                runCatching { cl.abortTurn(sid, dir) }
            }
        }
    }

    // Delete a session and its history; switch away if it was the open one (#2).
    fun deleteSession(sess: OpencodeClient.Session) {
        val cl = client ?: return
        scope.launch {
            runCatching { cl.deleteSession(sess.id) }
            sessions.remove(sess)
            saveSessionCache(sessionCache, sessions.toList())
            if (sessionId == sess.id) {
                val next = sessions.firstOrNull()
                if (next != null) openSession(next) else newSession()
            }
        }
    }

    fun sendText(raw: String) {
        val text = raw.trim()
        if (text.isBlank() || busy) return
        val cl = client
        if (cl == null) {
            // Agent still booting: show the bubble now, replay from the connect effect when up.
            messages.add(ChatMsg("you", text))
            pending = text
            status = s.statusQueued
            return
        }
        val sid = sessionId ?: return
        val providerId = running?.providerId.orEmpty()
        // Snapshot per-message extras, then clear so they don't leak into the next turn.
        val sentFiles = attachments.toList()
        val sentVariant = variant
        attachments.clear()
        val shown = if (sentFiles.isEmpty()) text
        else text + "\n\n" + sentFiles.joinToString("\n") { "📎 ${it.filename}" }
        val questionIdx = messages.size
        messages.add(ChatMsg("you", shown))
        val agentIdx = messages.size
        messages.add(ChatMsg("agent", "…")) // live placeholder; streamed text replaces it
        busy = true
        stuck = false
        sentFiles.forEach { f -> if (touchedFiles.none { it == f.guestPath }) touchedFiles.add(f.guestPath) }
        turnJob = scope.launch {
            // Async start → poll for progress. No long-held request, so complex/subagent research
            // can't hit a client timeout (request 1), and partial output streams in (request 1/stream).
            val started = runCatching {
                cl.startTurn(sid, text, providerId, model, currentDir, sentVariant, sentFiles)
            }
            if (started.isFailure) {
                setAgentMsg(agentIdx, "⚠️ ${started.exceptionOrNull()?.message}")
                if (input.text.isBlank()) setInput(text) // restore prompt to resend/edit (request 3)
                busy = false; turnJob = null
                return@launch
            }
            pollTurn(cl, sid, agentIdx, questionIdx)
            // Request 7 fallback: opencode's own LLM auto-titling never fires on some providers
            // (free Zen), so placeholder-titled sessions get named after their first prompt.
            val title = sessions.firstOrNull { it.id == sid }?.title.orEmpty()
            if (title.isBlank() || title.startsWith("New session") || title == "(untitled)") {
                val derived = text.lineSequence().first().trim()
                    .let { if (it.length > 44) it.take(44).trimEnd() + "…" else it }
                if (derived.isNotBlank()) runCatching { cl.renameSession(sid, derived) }
            }
            refreshSessions() // pick up the new/auto-generated topic title (request 7)
        }
    }
    fun send() {
        if (busy || input.text.isBlank()) return
        val text = input.text
        setInput("")
        hideKeyboard() // collapse the keyboard so the reply is fully visible (request)
        sendText(text)
    }

    // Connect once the server is up: sync sessions, honor choices made while booting
    // (picked/new session), reload history, then replay the queued prompt.
    LaunchedEffect(client) {
        val cl = client ?: return@LaunchedEffect
        status = try {
            val list = cl.listSessions()
            sessions.clear(); sessions.addAll(list)
            saveSessionCache(sessionCache, list)
            val sess = when {
                pendingNew -> cl.createSession(null, "/projects").also { sessions.add(0, it) }
                else -> sessionId?.let { id -> list.firstOrNull { it.id == id } }
                    ?: list.firstOrNull()
                    ?: cl.createSession(null, "/projects").also { sessions.add(it) }
            }
            pendingNew = false
            sessionId = sess.id
            currentDir = ensureDir(sess.directory)
            messages.clear(); touchedFiles.clear()
            cl.getMessages(sess.id).forEach { m ->
                // A question followed by another question lost its reply (e.g. stopped mid-retry,
                // which leaves no assistant message) — say so instead of a silent gap.
                if (m.role == "user" && messages.lastOrNull()?.role == "you") messages.add(noReplyMsg())
                messages.add(ChatMsg(if (m.role == "user") "you" else "agent", historyText(m)))
                if (m.role != "user") trackFiles(m.text)
            }
            refreshModels() // capability-annotated catalog + removed-model fallback
            refreshCommands() // slash-command list for the + panel
            if (pending == null) resumeIfRunning(cl, sess.id)
            pending?.let { queued -> pending = null; sendText(queued) }
            s.statusReady
        } catch (t: Throwable) {
            s.connectFailed(t.message)
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            // Collapses on scroll down, reappears on scroll up (browser-like) — request 2.4.
            TopAppBar(
                title = { Text("${s.chatPrefix} — $status", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = { TextButton(onClick = { if (busy) confirmLeave = true else onBack() }) { Text("←") } },
                actions = {
                    TextButton(onClick = { sessionMenuOpen = true; refreshSessions() }) { Text(s.sessionsMenu) }
                    DropdownMenu(expanded = sessionMenuOpen, onDismissRequest = { sessionMenuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(s.newSession) },
                            onClick = { newSession() },
                        )
                        sessions.forEach { sess ->
                            val current = sess.id == sessionId
                            DropdownMenuItem(
                                text = { Text((if (current) "• " else "") + sess.title.ifBlank { s.untitled }) },
                                onClick = { openSession(sess) },
                                trailingIcon = { // delete this session (#2)
                                    TextButton(onClick = { deleteSession(sess) }) { Text(s.deleteSession) }
                                },
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = {
            InputBar(
                input = input,
                onInput = { input = it },
                // Sending is allowed while the agent boots — the prompt queues (one at a time).
                sendEnabled = !busy && pending == null && input.text.isNotBlank(),
                onSend = { send() },
                panelOpen = panelOpen,
                onTogglePanel = { panelOpen = !panelOpen },
                model = model,
                modelOptions = modelOptions,
                onModelChange = { model = it },
                onModelMenuOpen = { refreshModels() },
                folder = currentDir.removePrefix("/projects/").removePrefix("/projects").ifBlank { "(root)" },
                folderOptions = folderOptions,
                // opencode binds a session's working dir at creation; a per-message override is
                // ignored. So picking a folder starts a fresh session bound to that folder.
                onFolderChange = { name ->
                    sessionMenuOpen = false
                    client?.let { cl ->
                        scope.launch {
                            val dir = ensureDir(if (name.isBlank()) "/projects" else "/projects/$name")
                            val s = runCatching { cl.createSession(null, dir) }.getOrNull()
                                ?: return@launch
                            sessions.add(0, s); sessionId = s.id; currentDir = dir; messages.clear(); touchedFiles.clear()
                        }
                    }
                },
                variant = variant,
                variantOptions = modelVariants,
                onVariantChange = { variant = it },
                attachments = attachments,
                onAttachClick = { showFilePicker = true },
                onRemoveAttachment = { attachments.remove(it) },
                commands = commands,
                onRunCommand = { cmd ->
                    panelOpen = false
                    val cl = client
                    val sid = sessionId
                    if (cl != null && sid != null && !busy) {
                        val questionIdx = messages.size
                        messages.add(ChatMsg("you", "/${cmd.name}"))
                        val agentIdx = messages.size
                        messages.add(ChatMsg("agent", "…"))
                        busy = true
                        scope.launch {
                            runCatching { cl.runCommand(sid, cmd.name, "", currentDir) }
                                .onFailure { setAgentMsg(agentIdx, "⚠️ ${it.message}") }
                            var last = ""; var stable = 0; var err: OpencodeClient.TurnError? = null
                            val deadline = System.currentTimeMillis() + 30 * 60 * 1000L
                            while (System.currentTimeMillis() < deadline) {
                                kotlinx.coroutines.delay(2000)
                                val turn = runCatching { cl.latestTurn(sid) }.getOrNull() ?: continue
                                err = turn.error
                                if (turn.hasAssistant && turn.text.isNotEmpty()) {
                                    setAgentMsg(agentIdx, turn.text)
                                    stable = if (turn.text == last) stable + 1 else 0
                                    last = turn.text
                                }
                                if (turn.done || (turn.hasAssistant && stable >= 4)) break
                            }
                            if (last.isEmpty()) err?.let { setAgentMsg(agentIdx, errorText(it)) }
                            pinQuestionIdx = questionIdx
                            busy = false
                            refreshSessions()
                        }
                    }
                },
                touchedFiles = touchedFiles,
                onOpenFile = { openMd(it) },
                // Quote button appears only while text is selected in a reply; it quotes that
                // selection directly — no manual Copy step.
                selectionActive = chatSelCopy != null,
                onQuote = { quoteFromSelection(chatSelCopy) },
            )
        },
    ) { padding ->
        // Off-screen focus target: send() moves focus here to end the text field's input session
        // so the soft keyboard collapses.
        androidx.compose.foundation.layout.Box(
            Modifier.size(1.dp).focusRequester(focusSink).focusable(),
        )
        // Scoped to the message list only — the input field keeps the stock toolbar, so selecting
        // your own draft doesn't offer to quote it back into itself.
        CompositionLocalProvider(LocalTextToolbar provides chatToolbar) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = padding,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(messages) { m ->
                MessageBubble(m, onOpenMd = { openMd(it) }, onUserTap = { setInput(it) })
            }
            if (busy) item {
                Row(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(Modifier.width(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        retryNote ?: if (stuck) s.stuckWarning else s.agentWorking,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (stuck || retryNote != null) MaterialTheme.colorScheme.error else Color.Unspecified,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { abortTurn() }) { Text(s.stopTurn) } // Stop the agent (#1)
                }
            }
        }
        }
    }

    // Leaving mid-turn: the turn runs server-side and survives, so offer keep-or-stop explicitly.
    BackHandler(enabled = busy) { confirmLeave = true }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(s.leaveBusyTitle) },
            text = { Text(s.leaveBusyText) },
            confirmButton = {
                TextButton(onClick = { confirmLeave = false; onBack() }) { Text(s.leaveKeepRunning) }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { confirmLeave = false; abortTurn(); onBack() }) { Text(s.stopTurn) }
                    TextButton(onClick = { confirmLeave = false }) { Text(s.cancel) }
                }
            },
        )
    }

    // Attach-file picker (project root only — the guest can only read files under the bind).
    if (showFilePicker) {
        FolderBrowserDialog(
            start = workdir,
            startLimit = workdir,
            onDismiss = { showFilePicker = false },
            onPickFile = { f -> attachHostFile(f); showFilePicker = false },
        )
    }

    // In-app .md file viewer (overlay) — renders the referenced file with the same pipeline.
    // Controls sit at the BOTTOM (easier thumb reach on a phone, request 6.2).
    viewer?.let { (name, content) ->
        Dialog(
            onDismissRequest = { viewer = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(Modifier.fillMaxSize().padding(10.dp), shape = MaterialTheme.shapes.large, tonalElevation = 4.dp) {
                Column {
                    // The dialog can vanish without the toolbar's hide() ever firing — don't let
                    // a stale selection keep the quote affordance alive after close.
                    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { viewerSelCopy = null } }
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
                    ) {
                        CompositionLocalProvider(LocalTextToolbar provides viewerToolbar) {
                            if (name.endsWith(".txt", ignoreCase = true)) {
                                // Plain text must stay verbatim — the markdown pipeline would merge
                                // adjacent lines and turn leading dashes into bullets.
                                androidx.compose.foundation.text.selection.SelectionContainer {
                                    Text(content, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                                }
                            } else {
                                AgentContent(content, { openMd(it) })
                            }
                        }
                    }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { viewer = null }) { Text(s.closeViewer) }
                        // While text is selected in the file, the filename gives way to Quote —
                        // the quoted lines land in the chat input behind the overlay.
                        if (viewerSelCopy != null) {
                            TextButton(
                                onClick = { quoteFromSelection(viewerSelCopy) },
                                modifier = Modifier.weight(1f),
                            ) { Text(s.quoteButton) }
                        } else {
                            Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        }
                        // Discuss → fresh session pre-loaded to talk about this file (request 6.2)
                        TextButton(onClick = {
                            val n = name; viewer = null; newSession()
                            setInput(s.discussPrompt(n))
                        }) { Text(s.discuss) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class) // FlowRow
@Composable
private fun InputBar(
    input: TextFieldValue,
    onInput: (TextFieldValue) -> Unit,
    sendEnabled: Boolean,
    onSend: () -> Unit,
    panelOpen: Boolean,
    onTogglePanel: () -> Unit,
    model: String,
    modelOptions: List<OpencodeClient.ModelInfo>,
    onModelChange: (String) -> Unit,
    onModelMenuOpen: () -> Unit,
    folder: String,
    folderOptions: List<String>,
    onFolderChange: (String) -> Unit,
    variant: String?,
    variantOptions: List<String>,
    onVariantChange: (String?) -> Unit,
    attachments: List<OpencodeClient.Attachment>,
    onAttachClick: () -> Unit,
    onRemoveAttachment: (OpencodeClient.Attachment) -> Unit,
    commands: List<OpencodeClient.Command>,
    onRunCommand: (OpencodeClient.Command) -> Unit,
    touchedFiles: List<String>,
    onOpenFile: (String) -> Unit,
    selectionActive: Boolean,
    onQuote: () -> Unit,
) {
    val s = LocalStrings.current
    // Expand only when there is text to type — an empty field stays 1 line so it doesn't eat the
    // reading area even when focused (request 2). When expanded, + and Send sit above a full-width
    // field; when collapsed, + sits inline before the field and there is no Send button.
    val expanded = input.text.isNotBlank()
    // System keyboards don't auto-capitalize unless the field asks for it (request: sentence caps).
    val keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
            if (panelOpen) {
                // Small screens: with the keyboard up, a one-chip-per-row panel pushed the text
                // field completely off-screen. Chips now wrap into as many columns as fit, and
                // the whole panel is height-capped + scrollable as a safety net.
                FlowRow(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .verticalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    // Narrow chips first so they pair up on one row; the wide model chip gets
                    // its own row. (Folder+Effort | Model | Attach+Commands on a 360dp screen.)
                    FolderChip(folder, folderOptions, onFolderChange)
                    // Effort/reasoning variant — only for models that expose variants.
                    if (variantOptions.isNotEmpty()) {
                        VariantChip(variant, variantOptions, onVariantChange)
                    }
                    ModelChip(model, modelOptions, onModelChange, onModelMenuOpen)
                    // Attach a file (from the project folder) — inserted as a file part on send.
                    TextButton(onClick = onAttachClick) { Text(s.attachFile) }
                    // Slash commands from the server.
                    if (commands.isNotEmpty()) CommandChip(commands, onRunCommand)
                }
            }
            // Attachment chips (also visible when the panel is collapsed, so the user sees what
            // will be sent).
            if (attachments.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    attachments.forEach { a ->
                        TextButton(onClick = { onRemoveAttachment(a) }) { Text("📎 ${a.filename}  ✕") }
                    }
                }
            }
            if (expanded) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onTogglePanel) { Text(if (panelOpen) "×" else "+") }
                    // Quote the selected reply text — shown only while a selection exists,
                    // between + and Files per spec.
                    if (selectionActive) {
                        TextButton(onClick = onQuote) { Text(s.quoteButton) }
                    }
                    Spacer(Modifier.weight(1f))
                    // "Files (N)" — files the agent touched this session (#4), between + and Send.
                    if (touchedFiles.isNotEmpty()) {
                        FilesChip(touchedFiles, onOpenFile)
                        Spacer(Modifier.width(4.dp))
                    }
                    FilledIconButton(onClick = onSend, enabled = sendEnabled) { Text("↑") }
                }
            }
            // ONE OutlinedTextField call site for both states: swapping between two TextField
            // composables on the first typed char recreates the field, losing focus (keyboard
            // closes) and cursor (typed text lands at position 0 → "elloH").
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                if (!expanded) {
                    // With a selection active and nothing typed yet, + becomes > (quote) — the
                    // panel is reachable again the moment the selection clears.
                    if (selectionActive && !panelOpen) {
                        TextButton(onClick = onQuote) { Text(">") }
                    } else {
                        TextButton(onClick = onTogglePanel) { Text(if (panelOpen) "×" else "+") }
                    }
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = onInput,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text(s.askAnything) },
                    keyboardOptions = keyboardOptions,
                    minLines = if (expanded) 3 else 1,
                    maxLines = if (expanded) 8 else 1,
                )
            }
        }
    }
}

@Composable
private fun FolderChip(folder: String, options: List<String>, onChange: (String) -> Unit) {
    val s = LocalStrings.current
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
        Text(s.folderChipLabel, style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.width(6.dp))
        TextButton(onClick = { open = true }) { Text("$folder ▾") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(s.rootAllFiles) }, onClick = { onChange(""); open = false })
            options.forEach { name ->
                DropdownMenuItem(text = { Text(name) }, onClick = { onChange(name); open = false })
            }
        }
    }
}

/** "Files (N)" chip → dropdown of files the agent touched this session; tap to open one (#4). */
@Composable
private fun FilesChip(files: List<String>, onOpen: (String) -> Unit) {
    val s = LocalStrings.current
    var open by remember { mutableStateOf(false) }
    androidx.compose.foundation.layout.Box {
        TextButton(onClick = { open = true }) { Text(s.filesChip(files.size)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            files.forEach { f ->
                DropdownMenuItem(
                    text = { Text(f.substringAfterLast('/')) },
                    onClick = { open = false; onOpen(f) },
                )
            }
        }
    }
}

/** Reasoning/effort variant picker, shown only for models that expose variants. */
@Composable
private fun VariantChip(variant: String?, options: List<String>, onChange: (String?) -> Unit) {
    val s = LocalStrings.current
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
        Text(s.effortChipLabel, style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.width(6.dp))
        TextButton(onClick = { open = true }) { Text((variant ?: s.defaultModel) + " ▾") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(s.defaultModel) }, onClick = { onChange(null); open = false })
            options.forEach { v ->
                DropdownMenuItem(text = { Text(v) }, onClick = { onChange(v); open = false })
            }
        }
    }
}

/** Slash-command launcher. Tapping a command runs it immediately in the current session. */
@Composable
private fun CommandChip(commands: List<OpencodeClient.Command>, onRun: (OpencodeClient.Command) -> Unit) {
    val s = LocalStrings.current
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
        TextButton(onClick = { open = true }) { Text(s.commandsLabel) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            commands.forEach { c ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text("/${c.name}")
                            if (c.description.isNotBlank()) {
                                Text(c.description, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    },
                    onClick = { open = false; onRun(c) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelChip(
    model: String,
    options: List<OpencodeClient.ModelInfo>,
    onChange: (String) -> Unit,
    onOpen: () -> Unit,
) {
    val s = LocalStrings.current
    var open by remember { mutableStateOf(false) }
    val health by ModelHealth.state.collectAsState()
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
        Text(s.modelChipLabel, style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.width(6.dp))
        TextButton(onClick = {
            onOpen() // re-query the live catalog — providers rotate their model lists
            if (options.isNotEmpty()) open = true
        }) {
            Text(model.ifBlank { s.defaultModel } + if (options.isNotEmpty()) " ▾" else "")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (health.isNotEmpty()) {
                DropdownMenuItem(
                    text = { Text(s.modelsRecheck) },
                    onClick = { ModelHealth.recheck() }, // menu stays open to watch results arrive
                )
            }
            options.forEach { m ->
                val h = health[m.id]
                DropdownMenuItem(
                    text = {
                        Column {
                            val mark = when (h) {
                                ModelHealth.Status.Ok -> "✅ "
                                is ModelHealth.Status.Failed -> "❌ "
                                ModelHealth.Status.Checking -> "⏳ "
                                null -> ""
                            }
                            Text(mark + m.id)
                            val caps = m.capsLine()
                            if (caps.isNotBlank()) {
                                Text(caps, style = MaterialTheme.typography.labelSmall)
                            }
                            if (h is ModelHealth.Status.Failed) {
                                Text(
                                    h.reason,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    },
                    onClick = { onChange(m.id); open = false },
                )
            }
        }
    }
}

/**
 * Renders agent markdown, but pulls out GFM tables and renders them in a horizontally
 * scrollable grid (bold header, min column width) so wide cells aren't truncated on mobile
 * (request 1.1). Non-table spans go through the normal Markdown renderer (request 1).
 */
/** Mobile-sized markdown headings — the library's default h1/h2 are huge on a phone. */
@Composable
private fun compactMarkdownTypography() = markdownTypography(
    h1 = MaterialTheme.typography.titleLarge,
    h2 = MaterialTheme.typography.titleMedium,
    h3 = MaterialTheme.typography.titleSmall,
    h4 = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
    h5 = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
    h6 = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
    // Monospace so code blocks / ASCII diagrams align (request 4)
    code = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
    inlineCode = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
)

// Group 1: a backticked path — may contain spaces (`/projects/hello world.md`). Group 2: a bare
// path — no spaces (space boundaries are ambiguous outside backticks, so we don't guess).
// Both alternatives require ≥1 char before the extension dot — a bare backticked `.txt`/`.md`
// (the model talking about the extension itself) must not become a link or a tracked file.
private val MD_REF = Regex("`([^`\\n]+?\\.(?:md|txt))`|(/?[\\w.\\-/А-Яа-яЁё]+\\.(?:md|txt))")

// A space in a markdown link destination `](…)` ends the URL, so the path must be encoded there
// and decoded back in openMd. Encode % first / decode % last to avoid clobbering real %/( ) chars.
private fun encodeMdPath(p: String) =
    p.replace("%", "%25").replace(" ", "%20").replace("(", "%28").replace(")", "%29")
fun decodeMdPath(p: String) =
    p.replace("%29", ")").replace("%28", "(").replace("%20", " ").replace("%25", "%")

/** Turn bare/backticked *.md filenames into tappable links (custom openmd: scheme). */
private fun linkifyMd(text: String) =
    MD_REF.replace(text) { m ->
        val path = m.groupValues[1].ifEmpty { m.groupValues[2] }
        "[$path](openmd:${encodeMdPath(path)})"
    }

@Composable
private fun AgentContent(text: String, onOpenMd: (String) -> Unit, modifier: Modifier = Modifier) {
    val platform = LocalUriHandler.current
    // Intercept openmd: links → open the file in-app; delegate everything else to the platform.
    val handler = remember(onOpenMd) {
        object : UriHandler {
            override fun openUri(uri: String) {
                if (uri.startsWith("openmd:")) onOpenMd(uri.removePrefix("openmd:"))
                else runCatching { platform.openUri(uri) }
            }
        }
    }
    // Selectable so the user can long-press → Copy any part, then paste it as a quote (#5/#6).
    androidx.compose.foundation.text.selection.SelectionContainer {
        Column(modifier) {
            for (seg in splitTables(text)) {
                if (seg.isTable) {
                    ScrollableTable(seg.rows, onOpenMd)
                } else if (seg.text.isNotBlank()) {
                    CompositionLocalProvider(LocalUriHandler provides handler) {
                        Markdown(content = linkifyMd(seg.text), typography = compactMarkdownTypography())
                    }
                }
            }
        }
    }
}

private class Seg(val isTable: Boolean, val text: String = "", val rows: List<List<String>> = emptyList())

private val SEP = Regex("""^\s*\|?[\s:|-]*-[\s:|-]*\|?\s*$""")
private fun isRow(l: String) = l.contains('|')
private fun cells(l: String) =
    l.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

/** Split text into markdown spans and table blocks (a header row, a |---| separator, body rows). */
private fun splitTables(text: String): List<Seg> {
    val lines = text.lines()
    val out = ArrayList<Seg>()
    val buf = StringBuilder()
    var i = 0
    fun flush() { if (buf.isNotEmpty()) { out.add(Seg(false, buf.toString())); buf.clear() } }
    while (i < lines.size) {
        val here = lines[i]
        val next = lines.getOrNull(i + 1)
        if (isRow(here) && next != null && SEP.matches(next)) {
            flush()
            val rows = ArrayList<List<String>>()
            rows.add(cells(here)) // header
            i += 2 // skip header + separator
            while (i < lines.size && isRow(lines[i]) && !SEP.matches(lines[i])) {
                rows.add(cells(lines[i])); i++
            }
            out.add(Seg(true, rows = rows))
        } else {
            buf.append(here).append('\n'); i++
        }
    }
    flush()
    return out
}

@Composable
private fun ScrollableTable(rows: List<List<String>>, onOpenMd: (String) -> Unit) {
    if (rows.isEmpty()) return
    val cols = rows.maxOf { it.size }
    // Content-aware FIXED width per column so every cell in a column aligns (no zig-zag), sized
    // to the longest cell but capped; longer text wraps within the column.
    val colWidths = remember(rows) {
        (0 until cols).map { c ->
            val maxLen = rows.maxOf { it.getOrElse(c) { "" }.replace("**", "").length }
            (maxLen.coerceIn(6, 22) * 9).dp // ~9dp/char; min ~54dp so short headers don't wrap
        }
    }
    val totalWidth = colWidths.fold(0.dp) { a, b -> a + b } + (cols * 16).dp
    Column(
        Modifier
            .padding(vertical = 4.dp)
            .horizontalScroll(rememberScrollState()),
    ) {
        rows.forEachIndexed { r, row ->
            Row(verticalAlignment = Alignment.Top) {
                for (c in 0 until cols) {
                    val cell = row.getOrElse(c) { "" }.replace("**", "").replace("`", "").trim()
                    // Cell text is passed straight to openMd (not via markdown), so spaces are fine.
                    val isMd = cell.endsWith(".md") || cell.endsWith(".txt")
                    Text(
                        text = cell,
                        modifier = Modifier
                            .width(colWidths[c])
                            .then(if (isMd) Modifier.clickable { onOpenMd(cell) } else Modifier)
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (r == 0) FontWeight.Bold else FontWeight.Normal,
                        color = if (isMd) MaterialTheme.colorScheme.primary else Color.Unspecified,
                        softWrap = true, // wrap long content inside the fixed column width
                    )
                }
            }
            if (r == 0) HorizontalDivider(Modifier.width(totalWidth))
        }
    }
}

@Composable
private fun MessageBubble(m: ChatMsg, onOpenMd: (String) -> Unit, onUserTap: (String) -> Unit) {
    val mine = m.role == "you"
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            color = if (mine) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
            shape = MaterialTheme.shapes.medium,
            // agent replies can be wide (tables/code) — give them room; user text hugs content.
            // Tapping your own message copies it back to the input to resend/edit (request 3).
            modifier = if (mine) Modifier.clickable { onUserTap(m.text) } else Modifier.fillMaxWidth(0.96f),
        ) {
            if (mine) {
                Text(m.text, modifier = Modifier.padding(10.dp), textAlign = TextAlign.End)
            } else {
                AgentContent(m.text, onOpenMd, Modifier.padding(10.dp))
            }
        }
    }
}
