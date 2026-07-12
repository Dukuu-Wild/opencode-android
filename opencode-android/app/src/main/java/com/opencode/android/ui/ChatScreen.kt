package com.opencode.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalUriHandler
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
import com.opencode.android.engine.OpencodeClient
import com.opencode.android.service.AgentService
import kotlinx.coroutines.launch

private data class ChatMsg(val role: String, val text: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(onBack: () -> Unit) {
    val agentState by AgentService.stateFlow.collectAsState()
    val running = agentState as? AgentService.AgentState.Running

    if (running == null) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
            Text("Agent is not running. Start it from the main screen.")
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onBack) { Text("← Back") }
        }
        return
    }

    val client = remember(running.port, running.password) {
        OpencodeClient(running.port, running.password)
    }
    val scope = rememberCoroutineScope()
    val messages = remember { mutableStateListOf<ChatMsg>() }
    val sessions = remember { mutableStateListOf<OpencodeClient.Session>() }
    // TextFieldValue (not String) so the cursor position survives the collapsed↔expanded
    // InputBar branch swap — a plain String resets the cursor to 0 on the first typed char.
    var input by remember { mutableStateOf(TextFieldValue("")) }
    fun setInput(text: String) { input = TextFieldValue(text, TextRange(text.length)) }
    var sessionId by remember { mutableStateOf<String?>(null) }
    var sessionMenuOpen by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Connecting…") }
    var busy by remember { mutableStateOf(false) }
    var panelOpen by remember { mutableStateOf(false) }
    // Guest directory for the current session ("/projects" = the curated root Documents/OpenCode;
    // each new session gets its own subfolder). Passed as ?directory= so the agent's file tools
    // operate in that folder (request 4).
    var currentDir by remember { mutableStateOf("/projects") }
    // In-app .md viewer overlay: (filename, rendered content) or null when closed.
    var viewer by remember { mutableStateOf<Pair<String, String>?>(null) }
    var model by remember(running.model) { mutableStateOf(running.model) }
    var modelOptions by remember { mutableStateOf<List<String>>(emptyList()) }
    var folderOptions by remember { mutableStateOf<List<String>>(emptyList()) }
    // Refresh the subfolder list whenever the panel opens (picks up agent-created folders).
    LaunchedEffect(panelOpen) {
        if (panelOpen) folderOptions = runCatching {
            java.io.File(running.workdir).listFiles()?.filter { it.isDirectory }
                ?.map { it.name }?.sorted() ?: emptyList()
        }.getOrDefault(emptyList())
    }
    val listState = rememberLazyListState()
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()

    // A session's home directory is fixed server-side at creation; opencode calls realPath() on
    // it every turn, so if that folder is missing the turn crashes (ENOENT) no matter what
    // ?directory we pass. Create it on the host so the bind exposes it. Returns a usable guest dir.
    fun ensureDir(dir: String?): String {
        if (dir == null || !dir.startsWith("/projects")) return "/projects"
        val sub = dir.removePrefix("/projects").trimStart('/')
        if (sub.isNotEmpty()) runCatching { java.io.File(running.workdir, sub).mkdirs() }
        return dir
    }

    fun openSession(s: OpencodeClient.Session) {
        sessionId = s.id
        currentDir = ensureDir(s.directory)
        sessionMenuOpen = false
        scope.launch {
            messages.clear()
            // load by session id — the session carries its own directory server-side
            runCatching { client.getMessages(s.id) }.getOrDefault(emptyList()).forEach { m ->
                messages.add(ChatMsg(if (m.role == "user") "you" else "agent", m.text))
            }
        }
    }
    fun newSession() {
        sessionMenuOpen = false
        scope.launch {
            // No title → opencode auto-names the session from the conversation topic (request 7).
            val s = runCatching { client.createSession(null, "/projects") }.getOrNull() ?: return@launch
            sessions.add(0, s); sessionId = s.id; currentDir = "/projects"; messages.clear()
        }
    }
    fun refreshSessions() {
        scope.launch {
            val list = runCatching { client.listSessions() }.getOrNull() ?: return@launch
            sessions.clear(); sessions.addAll(list)
        }
    }
    // Read a referenced .md and show it in the overlay viewer. The agent may reference it as a
    // guest path (/projects/… or /project/…), relative to the session folder, or a bare name —
    // map all of those back to real host storage (request 6).
    fun openMd(ref: String) {
        scope.launch {
            val root = java.io.File(running.workdir)
            val sessionBase = java.io.File(running.workdir + currentDir.removePrefix("/projects"))
            val candidates = when {
                ref.startsWith("/projects") -> listOf(java.io.File(root, ref.removePrefix("/projects").trimStart('/')))
                ref.startsWith("/project") -> listOf(java.io.File(root, ref.removePrefix("/project").trimStart('/')))
                ref.startsWith("/") -> listOf(java.io.File(ref), java.io.File(root, ref.trimStart('/')))
                else -> listOf(java.io.File(sessionBase, ref), java.io.File(root, ref))
            }
            val file = candidates.firstOrNull { it.isFile }
            val content = file?.let { runCatching { it.readText() }.getOrNull() }
                ?: "*Could not open `$ref`.*\n\nLooked in: ${candidates.joinToString("\n") { "- `${it.path}`" }}"
            viewer = (file?.name ?: ref) to content
        }
    }

    LaunchedEffect(client) {
        status = try {
            val list = client.listSessions()
            sessions.clear(); sessions.addAll(list)
            val s = list.firstOrNull() ?: client.createSession(null).also { sessions.add(it) }
            sessionId = s.id
            currentDir = ensureDir(s.directory)
            messages.clear()
            client.getMessages(s.id).forEach { m ->
                messages.add(ChatMsg(if (m.role == "user") "you" else "agent", m.text))
            }
            modelOptions = runCatching { client.listModels(running.providerId).ids }.getOrDefault(emptyList())
            "Ready"
        } catch (t: Throwable) {
            "Connect failed: ${t.message}"
        }
    }
    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
    }

    fun setAgentMsg(i: Int, text: String) { if (i in messages.indices) messages[i] = ChatMsg("agent", text) }

    fun send() {
        val text = input.text.trim()
        val sid = sessionId ?: return
        if (text.isBlank() || busy) return
        setInput("")
        messages.add(ChatMsg("you", text))
        val agentIdx = messages.size
        messages.add(ChatMsg("agent", "…")) // live placeholder; streamed text replaces it
        busy = true
        scope.launch {
            // Async start → poll for progress. No long-held request, so complex/subagent research
            // can't hit a client timeout (request 1), and partial output streams in (request 1/stream).
            val started = runCatching { client.startTurn(sid, text, running.providerId, model, currentDir) }
            if (started.isFailure) {
                setAgentMsg(agentIdx, "⚠️ ${started.exceptionOrNull()?.message}")
                if (input.text.isBlank()) setInput(text) // restore prompt to resend/edit (request 3)
                busy = false
                return@launch
            }
            var lastText = ""
            var stable = 0
            val deadline = System.currentTimeMillis() + 30 * 60 * 1000L
            while (System.currentTimeMillis() < deadline) {
                kotlinx.coroutines.delay(2000)
                val turn = runCatching { client.latestTurn(sid) }.getOrNull() ?: continue
                if (turn.hasAssistant && turn.text.isNotEmpty()) {
                    setAgentMsg(agentIdx, turn.text)
                    stable = if (turn.text == lastText) stable + 1 else 0
                    lastText = turn.text
                }
                if (turn.done || (turn.hasAssistant && stable >= 4)) break
            }
            if (lastText.isBlank()) setAgentMsg(agentIdx, "(no reply — the turn may have failed; tap your message to resend)")
            busy = false
            // The size-keyed autoscroll fired when the placeholder was added, but the streamed
            // text grows the bubble past the fold — snap to the finished reply once.
            runCatching { listState.animateScrollToItem(messages.size - 1) }
            // Request 7 fallback: opencode's own LLM auto-titling never fires on some providers
            // (free Zen), so placeholder-titled sessions get named after their first prompt.
            val title = sessions.firstOrNull { it.id == sid }?.title.orEmpty()
            if (title.isBlank() || title.startsWith("New session") || title == "(untitled)") {
                val derived = text.lineSequence().first().trim()
                    .let { if (it.length > 44) it.take(44).trimEnd() + "…" else it }
                if (derived.isNotBlank()) runCatching { client.renameSession(sid, derived) }
            }
            refreshSessions() // pick up the new/auto-generated topic title (request 7)
        }
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            // Collapses on scroll down, reappears on scroll up (browser-like) — request 2.4.
            TopAppBar(
                title = { Text("Chat — $status", style = MaterialTheme.typography.titleMedium) },
                navigationIcon = { TextButton(onClick = onBack) { Text("←") } },
                actions = {
                    TextButton(onClick = { sessionMenuOpen = true; refreshSessions() }) { Text("Sessions ▾") }
                    DropdownMenu(expanded = sessionMenuOpen, onDismissRequest = { sessionMenuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("＋ New session") },
                            onClick = { newSession() },
                        )
                        sessions.forEach { s ->
                            val current = s.id == sessionId
                            DropdownMenuItem(
                                text = { Text((if (current) "• " else "") + s.title.ifBlank { "(untitled)" }) },
                                onClick = { openSession(s) },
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
                sendEnabled = sessionId != null && !busy && input.text.isNotBlank(),
                onSend = { send() },
                panelOpen = panelOpen,
                onTogglePanel = { panelOpen = !panelOpen },
                model = model,
                modelOptions = modelOptions,
                onModelChange = { model = it },
                folder = currentDir.removePrefix("/projects/").removePrefix("/projects").ifBlank { "(root)" },
                folderOptions = folderOptions,
                // opencode binds a session's working dir at creation; a per-message override is
                // ignored. So picking a folder starts a fresh session bound to that folder.
                onFolderChange = { name ->
                    sessionMenuOpen = false
                    scope.launch {
                        val dir = ensureDir(if (name.isBlank()) "/projects" else "/projects/$name")
                        val s = runCatching { client.createSession(null, dir) }.getOrNull()
                            ?: return@launch
                        sessions.add(0, s); sessionId = s.id; currentDir = dir; messages.clear()
                    }
                },
            )
        },
    ) { padding ->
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
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.width(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Agent is working…", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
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
                    Column(
                        Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(12.dp),
                    ) {
                        AgentContent(content, { openMd(it) })
                    }
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { viewer = null }) { Text("✕ Close") }
                        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                        // Discuss → fresh session pre-loaded to talk about this file (request 6.2)
                        TextButton(onClick = {
                            val n = name; viewer = null; newSession()
                            setInput("Read the file `$n` and let's discuss it: ")
                        }) { Text("Discuss ▸") }
                    }
                }
            }
        }
    }
}

@Composable
private fun InputBar(
    input: TextFieldValue,
    onInput: (TextFieldValue) -> Unit,
    sendEnabled: Boolean,
    onSend: () -> Unit,
    panelOpen: Boolean,
    onTogglePanel: () -> Unit,
    model: String,
    modelOptions: List<String>,
    onModelChange: (String) -> Unit,
    folder: String,
    folderOptions: List<String>,
    onFolderChange: (String) -> Unit,
) {
    // Expand only when there is text to type — an empty field stays 1 line so it doesn't eat the
    // reading area even when focused (request 2). When expanded, + and Send sit above a full-width
    // field; when collapsed, + sits inline before the field and there is no Send button.
    val expanded = input.text.isNotBlank()
    // System keyboards don't auto-capitalize unless the field asks for it (request: sentence caps).
    val keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
    Surface(tonalElevation = 3.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp)) {
            if (panelOpen) {
                FolderChip(folder, folderOptions, onFolderChange)
                ModelChip(model, modelOptions, onModelChange)
                Text(
                    "effort · +file · /commands — coming next",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(start = 4.dp, bottom = 4.dp),
                )
            }
            if (expanded) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onTogglePanel) { Text(if (panelOpen) "×" else "+") }
                    Spacer(Modifier.weight(1f))
                    FilledIconButton(onClick = onSend, enabled = sendEnabled) { Text("↑") }
                }
            }
            // ONE OutlinedTextField call site for both states: swapping between two TextField
            // composables on the first typed char recreates the field, losing focus (keyboard
            // closes) and cursor (typed text lands at position 0 → "elloH").
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                if (!expanded) {
                    TextButton(onClick = onTogglePanel) { Text(if (panelOpen) "×" else "+") }
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = onInput,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Ask anything…") },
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
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
        Text("📁 Folder:", style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.width(6.dp))
        TextButton(onClick = { open = true }) { Text("$folder ▾") }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("(root — all files)") }, onClick = { onChange(""); open = false })
            options.forEach { name ->
                DropdownMenuItem(text = { Text(name) }, onClick = { onChange(name); open = false })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelChip(model: String, options: List<String>, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(4.dp)) {
        Text("Model:", style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.width(6.dp))
        TextButton(onClick = { if (options.isNotEmpty()) open = true }) {
            Text(model.ifBlank { "(default)" } + if (options.isNotEmpty()) " ▾" else "")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { m ->
                DropdownMenuItem(text = { Text(m) }, onClick = { onChange(m); open = false })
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

private val MD_REF = Regex("`?(/?[\\w.\\-/А-Яа-яЁё]+\\.md)`?")
/** Turn bare/backticked *.md filenames into tappable links (custom openmd: scheme). */
private fun linkifyMd(text: String) =
    MD_REF.replace(text) { m -> "[${m.groupValues[1]}](openmd:${m.groupValues[1]})" }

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
                    val isMd = cell.endsWith(".md") && !cell.contains(' ')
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
