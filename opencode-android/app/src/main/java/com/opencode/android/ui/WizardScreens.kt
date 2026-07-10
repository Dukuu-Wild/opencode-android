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
import androidx.compose.material3.RadioButton
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.material3.Button
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import android.os.Environment
import java.io.File

@Composable
private fun WizardPage(
    title: String,
    onBack: (() -> Unit)? = null,
    nextLabel: String = "Next →",
    nextEnabled: Boolean = true,
    onNext: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(24.dp))
            content()
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = if (onBack != null) Arrangement.SpaceBetween else Arrangement.End,
        ) {
            if (onBack != null) OutlinedButton(onClick = onBack) { Text("← Back") }
            Button(onClick = onNext, enabled = nextEnabled) { Text(nextLabel) }
        }
    }
}

@Composable
fun WelcomeScreen(onNext: () -> Unit) {
    WizardPage(title = "🤖 OpenCode for Android", onNext = onNext) {
        Text("Your AI coding agent. Works with local files, runs entirely on this device.")
        Spacer(Modifier.height(8.dp))
        Text(
            "Setup takes four short steps: storage access, project folder, AI provider key, start.",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
fun StorageScreen(
    granted: Boolean,
    onRequest: () -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
) {
    WizardPage(
        title = "Step 2 of 4: Storage",
        onBack = onBack,
        onNext = onNext,
        nextEnabled = granted,
    ) {
        Text("The agent needs access to your documents to read and write project files.")
        Spacer(Modifier.height(16.dp))
        if (granted) {
            Text("✅ Storage access granted")
        } else {
            Button(onClick = onRequest) { Text("Grant storage access") }
        }
    }
}

@Composable
fun FolderScreen(
    initialPath: String?,
    onBack: () -> Unit,
    onNext: (String) -> Unit,
) {
    val defaultPath = remember {
        initialPath
            ?: File(Environment.getExternalStorageDirectory(), "Documents/OpenCode").absolutePath
    }
    var path by remember { mutableStateOf(defaultPath) }
    var error by remember { mutableStateOf<String?>(null) }

    WizardPage(
        title = "Step 3 of 4: Project Folder",
        onBack = onBack,
        onNext = {
            val dir = File(path)
            if (dir.exists() || dir.mkdirs()) {
                if (!File(dir, "README.md").exists() && dir.listFiles().isNullOrEmpty()) {
                    File(dir, "README.md").writeText("# New Project\n\nCreated by OpenCode for Android.\n")
                }
                onNext(dir.absolutePath)
            } else {
                error = "Cannot create folder — check the path and storage permission."
            }
        },
    ) {
        Text("The agent will work inside this folder (created if missing):")
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = path,
            onValueChange = { path = it; error = null },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Folder path") },
            isError = error != null,
            supportingText = { error?.let { Text(it) } },
        )
    }
}

/** Provider registry shared by the wizard and Settings. Zen id is "opencode". */
object Providers {
    const val ZEN_ID = "opencode"
    // OpenCode Zen's recommended free default (verified on-device against /config/providers:
    // default.opencode == "big-pickle"). Editable in Settings.
    const val ZEN_FREE_MODEL = "big-pickle"
    const val ZEN_CONSOLE_URL = "https://opencode.ai/auth"

    /** BYO providers → a sensible default model id (editable by the user). */
    val byo = listOf(
        Bring("anthropic", "Anthropic", "claude-sonnet-4-5"),
        Bring("openai", "OpenAI", "gpt-5.5"),
        Bring("google", "Google Gemini", "gemini-2.5-flash"),
        Bring("openrouter", "OpenRouter", "anthropic/claude-sonnet-4.5"),
    )
    data class Bring(val id: String, val label: String, val defaultModel: String)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ApiKeyScreen(
    initialProvider: String,
    onBack: () -> Unit,
    onFinish: (provider: String, apiKey: String, model: String) -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    var useZen by remember { mutableStateOf(initialProvider == Providers.ZEN_ID || initialProvider.isBlank()) }
    var apiKey by remember { mutableStateOf("") }
    // BYO state
    var byo by remember { mutableStateOf(Providers.byo.first()) }
    var expanded by remember { mutableStateOf(false) }
    var model by remember { mutableStateOf(Providers.byo.first().defaultModel) }

    WizardPage(
        title = "Step 4 of 4: AI Provider",
        onBack = onBack,
        nextLabel = "Start",
        nextEnabled = apiKey.isNotBlank(),
        onNext = {
            if (useZen) onFinish(Providers.ZEN_ID, apiKey.trim(), Providers.ZEN_FREE_MODEL)
            else onFinish(byo.id, apiKey.trim(), model.trim())
        },
    ) {
        // Choice: Zen (default, zero-setup) vs bring-your-own key
        RadioRow("Use OpenCode Zen (free models)", useZen) { useZen = true }
        RadioRow("Use my own API key", !useZen) { useZen = false }
        Spacer(Modifier.height(12.dp))

        if (useZen) {
            Text(
                "Free hosted models, no credit card. Get a key (opens browser), then paste it below.",
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { uriHandler.openUri(Providers.ZEN_CONSOLE_URL) }) {
                Text("Get a free Zen key ↗")
            }
        } else {
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                OutlinedTextField(
                    value = byo.label,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Provider") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                    modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                )
                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    Providers.byo.forEach { p ->
                        DropdownMenuItem(
                            text = { Text(p.label) },
                            onClick = { byo = p; model = p.defaultModel; expanded = false },
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = model,
                onValueChange = { model = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Model") },
                singleLine = true,
            )
        }

        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(if (useZen) "OpenCode Zen API key" else "API key") },
            singleLine = true,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "The key is stored only inside the agent's private storage (auth.json, chmod 600).",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onSelect),
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
