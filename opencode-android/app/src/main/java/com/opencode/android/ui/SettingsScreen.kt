package com.opencode.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.opencode.android.engine.OpencodeClient
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.opencode.android.engine.RootfsInstaller
import com.opencode.android.onboarding.OnboardingState
import com.opencode.android.service.AgentService

/**
 * Change AI provider / key / model on a running install. Writes the guest config and
 * (since opencode reads it at startup) tells the user to restart the agent to apply.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onboarding: OnboardingState, onBack: () -> Unit) {
    val context = LocalContext.current
    var useZen by remember { mutableStateOf(onboarding.providerId == Providers.ZEN_ID) }
    var byo by remember {
        mutableStateOf(Providers.byo.firstOrNull { it.id == onboarding.providerId } ?: Providers.byo.first())
    }
    var expanded by remember { mutableStateOf(false) }
    var model by remember {
        mutableStateOf(onboarding.model.ifBlank { if (useZen) Providers.ZEN_FREE_MODEL else byo.defaultModel })
    }
    var apiKey by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf(false) }
    var showFolderBrowser by remember { mutableStateOf(false) }
    var folderMsg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // Live model catalog from the running server (empty if agent stopped).
    val running = AgentService.stateFlow.collectAsState().value as? AgentService.AgentState.Running
    var modelOptions by remember { mutableStateOf<List<OpencodeClient.ModelInfo>>(emptyList()) }
    var modelMenu by remember { mutableStateOf(false) }
    val providerId = if (useZen) Providers.ZEN_ID else byo.id
    LaunchedEffect(running, providerId) {
        modelOptions = if (running != null) {
            runCatching {
                OpencodeClient(running.port, running.password).listModels(providerId).models
            }.getOrDefault(emptyList())
        } else emptyList()
    }

    if (showFolderBrowser) {
        FolderBrowserDialog(
            start = onboarding.projectPath,
            onDismiss = { showFolderBrowser = false },
            onPick = { path ->
                showFolderBrowser = false
                onboarding.projectPath = path
                folderMsg = "Restarting agent in $path…"
                // The bind is fixed at proot launch, so a folder change needs a full
                // stop → start. Wait for the service to actually reach Stopped, else the
                // new start sees the old runtime still alive and keeps the old bind.
                scope.launch {
                    AgentService.stop(context)
                    withTimeoutOrNull(10_000) {
                        AgentService.stateFlow.first {
                            it is AgentService.AgentState.Stopped || it is AgentService.AgentState.Failed
                        }
                    }
                    AgentService.start(context, path)
                    folderMsg = "Agent restarting in $path (existing sessions keep pointing " +
                        "at the old folder's files)"
                }
            },
        )
    }

    Column(
        Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Back") }
            Text("Settings", style = MaterialTheme.typography.headlineSmall)
        }
        Spacer(Modifier.height(16.dp))

        Text("Project folder", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(onboarding.projectPath ?: "(not set)", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(4.dp))
        Button(onClick = { showFolderBrowser = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Change folder…")
        }
        folderMsg?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(20.dp))

        Text("AI provider", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))

        RadioRowS("OpenCode Zen (free models)", useZen) { useZen = true; model = Providers.ZEN_FREE_MODEL }
        RadioRowS("My own API key", !useZen) { useZen = false; model = byo.defaultModel }
        Spacer(Modifier.height(12.dp))

        if (!useZen) {
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                OutlinedTextField(
                    value = byo.label, onValueChange = {}, readOnly = true,
                    label = { Text("Provider") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                    modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                )
                ExposedDropdownMenu(expanded, { expanded = false }) {
                    Providers.byo.forEach { p ->
                        DropdownMenuItem(text = { Text(p.label) },
                            onClick = { byo = p; model = p.defaultModel; expanded = false })
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        // Editable model field; when the agent is running, its dropdown lists real models.
        ExposedDropdownMenuBox(expanded = modelMenu, onExpandedChange = { modelMenu = it }) {
            OutlinedTextField(
                value = model, onValueChange = { model = it }, singleLine = true,
                label = { Text("Model") },
                trailingIcon = {
                    if (modelOptions.isNotEmpty())
                        ExposedDropdownMenuDefaults.TrailingIcon(modelMenu)
                },
                modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryEditable).fillMaxWidth(),
            )
            if (modelOptions.isNotEmpty()) {
                ExposedDropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false }) {
                    modelOptions.forEach { m ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(m.id)
                                    val caps = m.capsLine()
                                    if (caps.isNotBlank()) {
                                        Text(caps, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            },
                            onClick = { model = m.id; modelMenu = false },
                        )
                    }
                }
            }
        }
        if (modelOptions.isEmpty()) {
            Text(
                "Start the agent to load the live model list; or type a model id.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = apiKey, onValueChange = { apiKey = it; saved = false },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(if (useZen) "OpenCode Zen API key" else "API key") },
            singleLine = true,
        )
        Spacer(Modifier.height(16.dp))
        Button(
            enabled = apiKey.isNotBlank(),
            onClick = {
                onboarding.providerId = providerId
                onboarding.model = model.trim()
                RootfsInstaller(context).writeAuth(providerId, apiKey.trim(), model.trim())
                saved = true
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Save credentials") }

        if (saved) {
            Spacer(Modifier.height(12.dp))
            Text(
                "Saved. Restart the agent (Stop → Start) to apply the new provider.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            if (AgentService.stateFlow.value is AgentService.AgentState.Running) {
                Spacer(Modifier.height(8.dp))
                Button(onClick = { AgentService.stop(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Stop agent now")
                }
            }
        }
    }
}

@Composable
private fun RadioRowS(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        RadioButton(selected = selected, onClick = onSelect)
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
