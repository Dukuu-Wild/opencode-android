package com.opencode.android.ui

import androidx.compose.foundation.clickable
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
fun SettingsScreen(
    onboarding: OnboardingState,
    onBack: () -> Unit,
    onLanguageChange: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val s = LocalStrings.current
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
    var modelMsg by remember { mutableStateOf<String?>(null) }
    var showFolderBrowser by remember { mutableStateOf(false) }
    var folderMsg by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    // Restart so the guest picks up config changes (bind folder / language instruction are
    // read at opencode startup). Waits for a real Stopped, else the new start no-ops.
    fun restartAgent() {
        val path = onboarding.projectPath ?: return
        scope.launch {
            AgentService.stop(context)
            withTimeoutOrNull(10_000) {
                AgentService.stateFlow.first {
                    it is AgentService.AgentState.Stopped || it is AgentService.AgentState.Failed
                }
            }
            AgentService.start(context, path)
        }
    }
    // Observable copy so the radios reflect the choice immediately (onboarding.language is a
    // plain prefs read, which wouldn't trigger recomposition on its own).
    var lang by remember { mutableStateOf(onboarding.language) }
    fun switchLanguage(next: String) {
        if (lang == next) return
        lang = next
        onboarding.language = next
        RootfsInstaller(context).setLanguageInstruction(next == "ru")
        onLanguageChange(next) // swaps LocalStrings app-wide immediately
        restartAgent() // applies the answer-language instruction
    }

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
                folderMsg = s.restartingIn(path)
                // The bind is fixed at proot launch, so a folder change needs a full stop → start.
                restartAgent()
                folderMsg = s.restartedNote(path)
            },
        )
    }

    Column(
        Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text(s.back) }
            Text(s.settingsTitle, style = MaterialTheme.typography.headlineSmall)
        }
        Spacer(Modifier.height(16.dp))

        Text(s.languageTitle, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        RadioRowS("English", lang == "en") { switchLanguage("en") }
        RadioRowS("Русский", lang == "ru") { switchLanguage("ru") }
        Text(s.languageNote, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(20.dp))

        Text(s.projectFolder, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(4.dp))
        Text(onboarding.projectPath ?: s.notSet, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(4.dp))
        Button(onClick = { showFolderBrowser = true }, modifier = Modifier.fillMaxWidth()) {
            Text(s.changeFolder)
        }
        folderMsg?.let {
            Spacer(Modifier.height(4.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(20.dp))

        Text(s.aiProvider, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))

        RadioRowS(s.useZenLabel, useZen) { useZen = true; model = Providers.ZEN_FREE_MODEL }
        RadioRowS(s.useOwnLabel, !useZen) { useZen = false; model = byo.defaultModel }
        Spacer(Modifier.height(12.dp))

        if (!useZen) {
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                OutlinedTextField(
                    value = byo.label, onValueChange = {}, readOnly = true,
                    label = { Text(s.providerLabel) },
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
                label = { Text(s.modelLabel) },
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
            Text(s.modelListHint, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(8.dp))
        // Save just the default model — no API key needed (it's shared across all Zen models),
        // then restart so the agent picks up the new default (request 7).
        Button(
            enabled = model.isNotBlank(),
            onClick = {
                onboarding.providerId = providerId
                onboarding.model = model.trim()
                RootfsInstaller(context).writeModel(providerId, model.trim())
                modelMsg = s.modelSaved
                restartAgent()
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(s.saveModel) }
        Text(s.saveModelHint, style = MaterialTheme.typography.bodySmall)
        modelMsg?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(16.dp))
        Text(s.aiProvider + " — " + s.apiKeyLabel, style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(
            value = apiKey, onValueChange = { apiKey = it; saved = false },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(if (useZen) s.zenKeyLabel else s.apiKeyLabel) },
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
        ) { Text(s.saveCredentials) }

        if (saved) {
            Spacer(Modifier.height(12.dp))
            Text(
                s.savedRestartNote,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            if (AgentService.stateFlow.value is AgentService.AgentState.Running) {
                Spacer(Modifier.height(8.dp))
                Button(onClick = { AgentService.stop(context) }, modifier = Modifier.fillMaxWidth()) {
                    Text(s.stopAgentNow)
                }
            }
        }
    }
}

@Composable
private fun RadioRowS(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onSelect).padding(vertical = 2.dp)) {
        RadioButton(selected = selected, onClick = onSelect)
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
