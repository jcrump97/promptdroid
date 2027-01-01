package io.github.jcrump97.promptdroid.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jcrump97.promptdroid.data.LibraryRepository
import io.github.jcrump97.promptdroid.engine.DeleteAccess
import io.github.jcrump97.promptdroid.engine.Folder
import io.github.jcrump97.promptdroid.engine.LibraryOps
import io.github.jcrump97.promptdroid.engine.ReadAccess
import io.github.jcrump97.promptdroid.engine.Visibility
import io.github.jcrump97.promptdroid.engine.WriteAccess
import io.github.jcrump97.promptdroid.engine.accessEditable

/**
 * One folder's AI settings (`documentation/ASSISTANT.md`, Permissions). Everything is stacked in one
 * scrolling column, so it fits a narrow phone with large text.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FolderSettingsScreen(folderId: String, onBack: () -> Unit) {
    val lib by LibraryRepository.library.collectAsStateWithLifecycle()
    val folder = lib.folders.firstOrNull { it.id == folderId }
    if (folder == null) {
        // A restore replaced the library while this screen was saved.
        LaunchedEffect(Unit) { onBack() }
        return
    }
    fun set(change: (Folder) -> Folder) = LibraryRepository.update { LibraryOps.changeFolder(it, folderId, change) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("AI settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Text(folder.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(16.dp, 8.dp))
            Note(
                "The AI chat isn't available yet. These choices take effect when it arrives. " +
                    "They don't change the editor's prompt assistant.",
            )

            Setting(
                "Visibility",
                "Visible lets the AI see each prompt's keyword, name and size, not its text.",
                listOf(Visibility.HIDDEN to "Hidden", Visibility.VISIBLE to "Visible"),
                folder.visibility,
                enabled = true,
            ) { v -> set { it.copy(visibility = v) } }

            val editable = folder.accessEditable
            if (!editable) {
                HorizontalDivider()
                Note("While the folder is Hidden the AI can do nothing with it. Make it Visible to change the settings below.")
            }
            Setting(
                "Read",
                "Whether the AI needs your yes to read a prompt's text.",
                listOf(ReadAccess.ASK to "Ask each time", ReadAccess.ALWAYS to "Always"),
                folder.readAccess,
                editable,
            ) { v -> set { it.copy(readAccess = v) } }
            Setting(
                "Create",
                "With Allowed, a new prompt is saved switched off until you turn it on.",
                WRITE_CHOICES,
                folder.createAccess,
                editable,
            ) { v -> set { it.copy(createAccess = v) } }
            Setting(
                "Change",
                "With Allowed, a change to a keyword, or one adding the clipboard, a contact or another prompt, still asks.",
                WRITE_CHOICES,
                folder.changeAccess,
                editable,
            ) { v -> set { it.copy(changeAccess = v) } }
            Setting(
                "Delete",
                "There is no way to allow deleting without asking.",
                listOf(DeleteAccess.NOT_ALLOWED to "Not allowed", DeleteAccess.ASK to "Ask each time"),
                folder.deleteAccess,
                editable,
            ) { v -> set { it.copy(deleteAccess = v) } }
        }
    }
}

private val WRITE_CHOICES = listOf(
    WriteAccess.NOT_ALLOWED to "Not allowed",
    WriteAccess.ASK to "Ask each time",
    WriteAccess.ALLOWED to "Allowed",
)

@Composable
private fun Note(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
)

/** One setting: its name, what it means and a radio row for each value. A disabled one still shows its value. */
@Composable
private fun <T> Setting(
    title: String,
    description: String,
    choices: List<Pair<T, String>>,
    selected: T,
    enabled: Boolean,
    onSelect: (T) -> Unit,
) {
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f)
    HorizontalDivider()
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = color,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).semantics { heading() },
    )
    Text(
        description,
        style = MaterialTheme.typography.bodySmall,
        color = color,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
    )
    Column(Modifier.selectableGroup().padding(bottom = 8.dp)) {
        choices.forEach { (value, label) ->
            Row(
                Modifier.fillMaxWidth()
                    .selectable(selected = value == selected, enabled = enabled, role = Role.RadioButton) {
                        if (value != selected) onSelect(value)
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = value == selected, onClick = null, enabled = enabled)
                Text(label, color = color, modifier = Modifier.weight(1f).padding(start = 12.dp))
            }
        }
    }
}
