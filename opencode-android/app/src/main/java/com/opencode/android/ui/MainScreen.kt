package com.opencode.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.opencode.android.PendingSecrets
import com.opencode.android.engine.RootfsInstaller
import com.opencode.android.onboarding.OnboardingState
import com.opencode.android.service.AgentService

@Composable
fun MainScreen(
    onboarding: OnboardingState,
    onOpenChat: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val s = LocalStrings.current
    val agentState by AgentService.stateFlow.collectAsState()
    var installProgress by remember { mutableStateOf<Int?>(null) }
    var installed by remember { mutableStateOf(false) }

    // First-launch rootfs extraction, then write pending auth
    LaunchedEffect(Unit) {
        val installer = RootfsInstaller(context)
        if (!installer.isInstalled) {
            installProgress = 0
            installer.installIfNeeded { count -> installProgress = count }
            installProgress = null
        }
        PendingSecrets.apiKey?.let { key ->
            installer.writeAuth(onboarding.providerId, key, onboarding.model)
            PendingSecrets.apiKey = null
        }
        // Keep the guest's answer-language instruction in sync with the saved UI language
        // (covers first run after install/update, before Settings was ever opened).
        installer.setLanguageInstruction(onboarding.language == "ru")
        installed = true
        // Auto-start so the ~30 s Bun boot happens while the user reads the main screen, not when
        // they tap Open Chat (request 5). Only if configured and not already running.
        val proj = onboarding.projectPath
        if (proj != null && AgentService.stateFlow.value is AgentService.AgentState.Stopped) {
            AgentService.start(context, proj)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
    ) {
        Text("OpenCode", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(4.dp))
        Text("📁 ${onboarding.projectPath ?: s.noFolderSelected}",
            style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = onOpenSettings, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Text(s.providerSettings)
        }
        Spacer(Modifier.height(20.dp))

        installProgress?.let { count ->
            CircularProgressIndicator()
            Spacer(Modifier.height(8.dp))
            Text(s.installing(count))
            return@Column
        }

        when (val st = agentState) {
            is AgentService.AgentState.Stopped -> {
                Text(s.agentStopped)
                Spacer(Modifier.height(16.dp))
                Button(
                    enabled = installed && onboarding.projectPath != null,
                    onClick = { AgentService.start(context, onboarding.projectPath!!) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(s.startAgent) }
            }
            is AgentService.AgentState.Starting -> {
                CircularProgressIndicator()
                Spacer(Modifier.height(8.dp))
                Text(s.agentStarting)
                Spacer(Modifier.height(16.dp))
                // Warm-open: chat is usable during boot — pick a session, type, even send;
                // the prompt is queued and fires as soon as the server is up.
                Button(onClick = onOpenChat, modifier = Modifier.fillMaxWidth()) { Text(s.openChat) }
                Spacer(Modifier.height(4.dp))
                Text(s.warmOpenHint, style = MaterialTheme.typography.bodySmall)
            }
            is AgentService.AgentState.Running -> {
                Text(s.agentActive("127.0.0.1:${st.port}"))
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = onOpenChat,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(s.openChat) }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { AgentService.stop(context) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(s.stopAgent) }
            }
            is AgentService.AgentState.Failed -> {
                Text(s.agentFailed, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { AgentService.start(context, onboarding.projectPath!!) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(s.retry) }
                Spacer(Modifier.height(8.dp))
                // Diagnostic retry: runs proot with syscall tracing so the failure bundle names the
                // failing syscall. Slower; for sending diagnostics when normal retry keeps failing.
                OutlinedButton(
                    onClick = { AgentService.start(context, onboarding.projectPath!!, deep = true) },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(s.retryDeep) }
                Spacer(Modifier.height(8.dp))
                val clipboard = LocalClipboardManager.current
                var copied by remember { mutableStateOf(false) }
                OutlinedButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(st.logTail.joinToString("\n")))
                        copied = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (copied) s.copiedToClipboard else s.copyDiagnostics) }
                Spacer(Modifier.height(16.dp))
                Text(s.lastLogLines, style = MaterialTheme.typography.labelMedium)
                // Selectable so the whole block can be long-pressed and copied by hand too.
                SelectionContainer {
                    Column {
                        st.logTail.forEach { line ->
                            Text(line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
            }
        }
    }
}
