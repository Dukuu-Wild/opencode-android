package com.opencode.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.os.Environment
import java.io.File

/**
 * Minimal on-device folder picker (the wizard's free-text path field is unusable for browsing).
 * Navigation is capped at shared storage root — the agent's bind must stay on user-visible
 * storage. Controls sit at the bottom (thumb reach, same as the .md viewer).
 */
@Composable
fun FolderBrowserDialog(
    start: String?,
    onDismiss: () -> Unit,
    // Folder mode: shows "Use this folder" for the current directory. File mode: also lists
    // files; tapping one calls onPickFile. Exactly one of onPick/onPickFile is used.
    onPick: ((String) -> Unit)? = null,
    onPickFile: ((File) -> Unit)? = null,
    startLimit: String? = null,
) {
    val s = LocalStrings.current
    // File mode is capped at the project root (start); folder mode at shared storage.
    val rootLimit = remember {
        startLimit ?: if (onPickFile != null && start != null) start
        else Environment.getExternalStorageDirectory().absolutePath
    }
    var dir by remember {
        mutableStateOf(start?.let { File(it) }?.takeIf { it.isDirectory } ?: File(rootLimit))
    }
    val subdirs = remember(dir) {
        dir.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()
    }
    val files = remember(dir, onPickFile) {
        if (onPickFile == null) emptyList()
        else dir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize().padding(10.dp), shape = MaterialTheme.shapes.large, tonalElevation = 4.dp) {
            Column(Modifier.padding(12.dp)) {
                Text(if (onPickFile != null) s.chooseFile else s.chooseProjectFolder,
                    style = MaterialTheme.typography.titleMedium)
                Text(dir.absolutePath, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                LazyColumn(Modifier.weight(1f)) {
                    if (dir.absolutePath != rootLimit) {
                        item {
                            Text(
                                "⬆ ..",
                                Modifier.fillMaxWidth()
                                    .clickable { dir = dir.parentFile ?: dir }
                                    .padding(12.dp),
                            )
                        }
                    }
                    items(subdirs) { d ->
                        Text(
                            "📁 ${d.name}",
                            Modifier.fillMaxWidth().clickable { dir = d }.padding(12.dp),
                        )
                    }
                    items(files) { f ->
                        Text(
                            "📄 ${f.name}",
                            Modifier.fillMaxWidth().clickable { onPickFile?.invoke(f) }.padding(12.dp),
                        )
                    }
                    if (subdirs.isEmpty() && files.isEmpty()) {
                        item {
                            Text(
                                s.noSubfolders,
                                Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                HorizontalDivider()
                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = onDismiss) { Text(s.cancel) }
                    if (onPick != null) {
                        Button(onClick = { onPick(dir.absolutePath) }) { Text(s.useThisFolder) }
                    }
                }
            }
        }
    }
}
