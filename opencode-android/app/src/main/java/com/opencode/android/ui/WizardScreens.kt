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
    nextLabel: String? = null,
    nextEnabled: Boolean = true,
    onNext: () -> Unit,
    content: @Composable () -> Unit,
) {
    val s = LocalStrings.current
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
            if (onBack != null) OutlinedButton(onClick = onBack) { Text(s.back) }
            Button(onClick = onNext, enabled = nextEnabled) { Text(nextLabel ?: s.next) }
        }
    }
}

@Composable
fun WelcomeScreen(onNext: () -> Unit) {
    val s = LocalStrings.current
    WizardPage(title = s.welcomeTitle, onNext = onNext) {
        Text(s.welcomeBody1)
        Spacer(Modifier.height(8.dp))
        Text(s.welcomeBody2, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun StorageScreen(
    granted: Boolean,
    onRequest: () -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
) {
    val s = LocalStrings.current
    WizardPage(
        title = s.storageTitle,
        onBack = onBack,
        onNext = onNext,
        nextEnabled = granted,
    ) {
        Text(s.storageBody)
        Spacer(Modifier.height(16.dp))
        if (granted) {
            Text(s.storageGranted)
        } else {
            Button(onClick = onRequest) { Text(s.storageGrant) }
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

    val s = LocalStrings.current
    WizardPage(
        title = s.folderTitle,
        onBack = onBack,
        onNext = {
            val dir = File(path)
            if (dir.exists() || dir.mkdirs()) {
                if (!File(dir, "README.md").exists() && dir.listFiles().isNullOrEmpty()) {
                    File(dir, "README.md").writeText("# New Project\n\nCreated by OpenCode for Android.\n")
                }
                onNext(dir.absolutePath)
            } else {
                error = s.folderCreateError
            }
        },
    ) {
        Text(s.folderBody)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = path,
            onValueChange = { path = it; error = null },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(s.folderPathLabel) },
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

    val s = LocalStrings.current
    WizardPage(
        title = s.apiTitle,
        onBack = onBack,
        nextLabel = s.start,
        nextEnabled = apiKey.isNotBlank(),
        onNext = {
            if (useZen) onFinish(Providers.ZEN_ID, apiKey.trim(), Providers.ZEN_FREE_MODEL)
            else onFinish(byo.id, apiKey.trim(), model.trim())
        },
    ) {
        // Choice: Zen (default, zero-setup) vs bring-your-own key
        RadioRow(s.useZenLabel, useZen) { useZen = true }
        RadioRow(s.useOwnLabel, !useZen) { useZen = false }
        Spacer(Modifier.height(12.dp))

        if (useZen) {
            Text(s.zenBody, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { uriHandler.openUri(Providers.ZEN_CONSOLE_URL) }) {
                Text(s.zenGetKey)
            }
        } else {
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                OutlinedTextField(
                    value = byo.label,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(s.providerLabel) },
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
                label = { Text(s.modelLabel) },
                singleLine = true,
            )
        }

        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = apiKey,
            onValueChange = { apiKey = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(if (useZen) s.zenKeyLabel else s.apiKeyLabel) },
            singleLine = true,
        )
        Spacer(Modifier.height(8.dp))
        Text(s.keyStorageNote, style = MaterialTheme.typography.bodySmall)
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
