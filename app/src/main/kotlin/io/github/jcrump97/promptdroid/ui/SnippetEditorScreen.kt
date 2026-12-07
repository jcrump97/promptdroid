package io.github.jcrump97.promptdroid.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jcrump97.promptdroid.assistant.AssistantDialog
import io.github.jcrump97.promptdroid.assistant.AssistantStore
import io.github.jcrump97.promptdroid.data.LibraryRepository
import io.github.jcrump97.promptdroid.engine.Actions
import io.github.jcrump97.promptdroid.engine.ContactInfo
import io.github.jcrump97.promptdroid.engine.LibraryOps
import io.github.jcrump97.promptdroid.engine.RenderEnv
import io.github.jcrump97.promptdroid.engine.Renderer
import io.github.jcrump97.promptdroid.engine.SelectionMode
import io.github.jcrump97.promptdroid.engine.Snippet
import io.github.jcrump97.promptdroid.engine.TemplateSelector
import io.github.jcrump97.promptdroid.engine.Transforms
import io.github.jcrump97.promptdroid.engine.assistant.AssistantGate
import io.github.jcrump97.promptdroid.engine.assistant.Readiness
import io.github.jcrump97.promptdroid.engine.assistant.SnippetDraft

/** Variables offered by the Insert variable menu: label to text inserted. */
private val VARIABLES = listOf(
    "Date" to "{date}",
    "Time" to "{time}",
    "Date and time" to "{datetime}",
    "Date in 3 days" to "{date:+3d}",
    "Next Friday" to "{date:next-fri:EEEE, MMM d}",
    "This week (range)" to "{daterange:sow..eow:MMM d}",
    "Clipboard" to "{clipboard}",
    "Cursor position" to "{cursor}",
    "Contact name" to "{contact}",
    "Contact first name" to "{contact:first}",
    "Contact phone" to "{contact:phone}",
    "Math" to "{math:2*3}",
    "Fill-in text" to "{input:Name=}",
    "Fill-in choice" to "{choice:Size=Small;Medium;Large}",
    "Fill-in toggle" to "{toggle:Add PS=P.S. text}",
    "Random pick" to "{random:one;two;three}",
    "Another snippet" to "{snippet:,keyword}",
)

private val MODE_LABELS = listOf(
    SelectionMode.FIRST to "First",
    SelectionMode.PICK to "Ask me",
    SelectionMode.RANDOM to "Random",
    SelectionMode.ROUND_ROBIN to "In turn",
)

private val TemplatesSaver = listSaver<SnapshotStateList<TextFieldValue>, Any>(
    save = { list -> list.flatMap { listOf(it.text, it.selection.start, it.selection.end) } },
    restore = { flat ->
        flat.chunked(3).map { (t, s, e) -> TextFieldValue(t as String, TextRange(s as Int, e as Int)) }
            .toMutableStateList()
    },
)

/** Says which keyword can't be typed because a shorter one expands while it is typed. */
private fun prefixWarning(keyword: String, conflicts: List<String>): String {
    val shorter = conflicts.filter { it.length < keyword.length }
    val longer = conflicts.filter { it.length > keyword.length }
    return buildList {
        if (shorter.isNotEmpty()) add("${shorter.joinToString()} expands before $keyword can be typed.")
        if (longer.isNotEmpty()) add("$keyword expands before ${longer.joinToString()} can be typed.")
    }.joinToString(" ")
}

private fun List<TextFieldValue>.toMutableStateList() = mutableStateListOf<TextFieldValue>().also { it.addAll(this) }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnippetEditorScreen(snippetId: String?, onClose: () -> Unit, prefillTemplate: String? = null) {
    val lib by LibraryRepository.library.collectAsStateWithLifecycle()
    val original = remember(snippetId) { LibraryRepository.library.value.snippets.firstOrNull { it.id == snippetId } }
    // A `,ns` action opens the editor for a new snippet with the field's text already in it.
    val base = original ?: Snippet(id = "", keyword = "", templates = listOf(prefillTemplate ?: ""))

    var keyword by rememberSaveable { mutableStateOf(base.keyword) }
    var name by rememberSaveable { mutableStateOf(base.name) }
    var folderId by rememberSaveable { mutableStateOf(base.folderId) }
    var mode by rememberSaveable { mutableStateOf(base.mode) }
    var caseSensitive by rememberSaveable { mutableStateOf(base.caseSensitive) }
    var wordBoundary by rememberSaveable { mutableStateOf(base.wordBoundary) }
    var enabled by rememberSaveable { mutableStateOf(base.enabled) }
    var transforms by rememberSaveable { mutableStateOf(base.transforms.joinToString(",")) }
    val templates = rememberSaveable(saver = TemplatesSaver) {
        base.templates.ifEmpty { listOf("") }.map { TextFieldValue(it) }.toMutableStateList()
    }
    var focused by rememberSaveable { mutableIntStateOf(0) }
    var showHelp by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val assistantSettings by AssistantStore.settings.collectAsStateWithLifecycle()
    var asking by remember { mutableStateOf(false) }

    val transformList = transforms.split(',').filter { it.isNotBlank() }
    val conflicts = remember(lib, keyword, caseSensitive, wordBoundary, enabled) {
        val edited = base.copy(keyword = keyword.trim(), caseSensitive = caseSensitive, wordBoundary = wordBoundary, enabled = enabled)
        LibraryOps.keywordClashes(lib, edited, excludeId = base.id.ifEmpty { null })
    }
    // The same check the list's "clashes with built-in ,ns" marker uses, with the settings as edited.
    val clashesWithAction = remember(keyword, caseSensitive, wordBoundary, enabled) {
        LibraryOps.clashesWithAction(
            base.copy(keyword = keyword.trim(), caseSensitive = caseSensitive, wordBoundary = wordBoundary, enabled = enabled),
        )
    }
    fun draft(): Snippet = base.copy(
        id = base.id.ifEmpty { LibraryOps.newId() },
        keyword = keyword.trim(),
        name = name.trim(),
        folderId = folderId,
        templates = templates.map { it.text }.let { t -> t.filter { it.isNotEmpty() }.ifEmpty { listOf(t.first()) } },
        mode = mode,
        caseSensitive = caseSensitive,
        wordBoundary = wordBoundary,
        enabled = enabled,
        transforms = transformList,
        updatedAt = System.currentTimeMillis(),
    )
    val dirty = original == null && (keyword.isNotBlank() || templates.any { it.text.isNotEmpty() }) ||
        original != null && draft().copy(id = original.id, updatedAt = original.updatedAt) != original

    fun save() {
        val s = draft()
        error = when {
            s.keyword.isEmpty() -> "Enter a keyword."
            s.keyword.any { it.isWhitespace() } -> "A keyword can't contain spaces."
            Actions.isReservedKeyword(s.keyword) -> "${s.keyword} is a built-in action, so a snippet can't use it."
            lib.snippets.any { it.id != s.id && it.keyword.equals(s.keyword, ignoreCase = !(it.caseSensitive && s.caseSensitive)) } ->
                "Another snippet already uses ${s.keyword}."
            else -> null
        }
        if (error != null) return
        LibraryRepository.update { LibraryOps.applyEdit(it, s) }
        onClose()
    }

    if (showHelp) {
        BackHandler { showHelp = false }
        HelpScreen(onBack = { showHelp = false })
        return
    }
    BackHandler { if (dirty) confirmDiscard = true else onClose() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (original == null) "New snippet" else "Edit snippet") },
                navigationIcon = {
                    IconButton(onClick = { if (dirty) confirmDiscard = true else onClose() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(onClick = { showHelp = true }) { Icon(Icons.Default.Info, contentDescription = "Variable guide") }
                    if (original != null) IconButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Default.Delete, contentDescription = "Delete")
                    }
                    TextButton(onClick = ::save) { Text("Save") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = keyword,
                onValueChange = { keyword = it.filterNot { c -> c == '\n' } },
                label = { Text("Keyword") },
                supportingText = {
                    Text(
                        error
                            // An old or restored snippet can hold one; say so before Save does.
                            ?: "Typing this runs the built-in ,ns action, so it never expands. Pick another keyword."
                                .takeIf { Actions.isReservedKeyword(keyword.trim()) }
                            ?: "This expands while ,ns is typed, so the built-in ,ns action can't run."
                                .takeIf { clashesWithAction }
                            ?: conflicts.takeIf { it.isNotEmpty() }?.let { prefixWarning(keyword.trim(), it) }
                            ?: "What you type to expand, like ,addr",
                    )
                },
                isError = error != null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Name (optional)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            FolderPicker(folderId = folderId, onChange = { folderId = it })

            templates.forEachIndexed { i, value ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (templates.size == 1) "Text" else "Version ${i + 1}",
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.weight(1f),
                            )
                            if (templates.size > 1) IconButton(onClick = {
                                templates.removeAt(i)
                                focused = focused.coerceAtMost(templates.lastIndex)
                            }) { Icon(Icons.Default.Close, contentDescription = "Remove version ${i + 1}") }
                        }
                        OutlinedTextField(
                            value = value,
                            onValueChange = { templates[i] = it },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                            minLines = 3,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp)
                                .onFocusChanged { if (it.isFocused) focused = i },
                        )
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InsertVariableButton { text ->
                    val i = focused.coerceIn(0, templates.lastIndex)
                    val v = templates[i]
                    val sel = v.selection
                    val newText = v.text.replaceRange(sel.min, sel.max, text)
                    templates[i] = TextFieldValue(newText, TextRange(sel.min + text.length))
                }
                OutlinedButton(onClick = {
                    mode = TemplateSelector.modeAfterEdit(mode, templates.size, templates.size + 1)
                    templates.add(TextFieldValue(""))
                    focused = templates.lastIndex
                }) {
                    Icon(Icons.Default.Add, contentDescription = null)
                    Text("Add version")
                }
            }

            if (AssistantGate.readiness(assistantSettings) == Readiness.READY) {
                OutlinedButton(onClick = { asking = true }) { Text("Ask the assistant") }
            }

            if (templates.size > 1) {
                Text("With several versions, use", style = MaterialTheme.typography.labelLarge)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MODE_LABELS.forEach { (m, label) ->
                        FilterChip(selected = mode == m, onClick = { mode = m }, label = { Text(label) })
                    }
                }
            }

            Preview(templates.getOrNull(focused)?.text ?: templates.first().text, lib)

            HorizontalDivider()
            Text("Change the expanded text", style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Transforms.NAMES.forEach { t ->
                    FilterChip(
                        selected = t in transformList,
                        onClick = {
                            transforms = (if (t in transformList) transformList - t else transformList + t).joinToString(",")
                        },
                        label = { Text(t) },
                    )
                }
            }
            SwitchRow("Turned on", enabled) { enabled = it }
            SwitchRow("Match case exactly", caseSensitive) { caseSensitive = it }
            SwitchRow("Only after a space or at the start", wordBoundary) { wordBoundary = it }
        }
    }

    if (confirmDelete && original != null) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Delete ${original.keyword}?") },
        text = { Text("This can't be undone unless you have a backup.") },
        confirmButton = {
            TextButton(onClick = {
                LibraryRepository.update { LibraryOps.delete(it, original.id) }
                onClose()
            }) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
    )
    // The assistant sees only what is in these fields, and Approve only fills them; Save stays the user's.
    if (asking) AssistantDialog(
        current = SnippetDraft(keyword.trim(), name.trim(), templates.map { it.text }),
        onApprove = { proposal ->
            keyword = proposal.keyword
            name = proposal.name
            mode = TemplateSelector.modeAfterEdit(mode, templates.size, proposal.templates.size)
            templates.clear()
            templates.addAll(proposal.templates.map { TextFieldValue(it) })
            focused = 0
            error = null
            asking = false
        },
        onDismiss = { asking = false },
    )
    if (confirmDiscard) AlertDialog(
        onDismissRequest = { confirmDiscard = false },
        title = { Text("Discard changes?") },
        confirmButton = { TextButton(onClick = onClose) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") } },
    )
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun Preview(template: String, lib: io.github.jcrump97.promptdroid.engine.Library) {
    val env = RenderEnv(
        clipboard = "(clipboard)",
        contact = ContactInfo("Ada Lovelace", "+1 555 0100"),
        lookup = { lib.findByKeyword(it) },
    )
    val result = Renderer.renderTemplate(template, env)
    val shown = result.cursor?.let { result.text.substring(0, it) + "▌" + result.text.substring(it) } ?: result.text
    Column {
        Text("Preview", style = MaterialTheme.typography.labelLarge)
        Text(
            shown.ifEmpty { "(empty)" },
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

@Composable
private fun InsertVariableButton(onInsert: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }) {
            Text("Insert variable")
            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            VARIABLES.forEach { (label, text) ->
                DropdownMenuItem(
                    text = { Text("$label  $text", fontFamily = FontFamily.Monospace) },
                    onClick = { open = false; onInsert(text) },
                )
            }
        }
    }
}

@Composable
private fun FolderPicker(folderId: String?, onChange: (String?) -> Unit) {
    val lib by LibraryRepository.library.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    Box {
        OutlinedButton(onClick = { open = true }) {
            Text("Folder: ${lib.folderName(folderId) ?: "None"}")
            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("None") }, onClick = { open = false; onChange(null) })
            lib.folders.sortedBy { it.name.lowercase() }.forEach { f ->
                DropdownMenuItem(text = { Text(f.name) }, onClick = { open = false; onChange(f.id) })
            }
            DropdownMenuItem(text = { Text("New folder…") }, onClick = { open = false; newName = ""; naming = true })
        }
    }
    if (naming) AlertDialog(
        onDismissRequest = { naming = false },
        title = { Text("New folder") },
        text = {
            OutlinedTextField(value = newName, onValueChange = { newName = it }, singleLine = true, label = { Text("Name") })
        },
        confirmButton = {
            TextButton(enabled = newName.isNotBlank(), onClick = {
                var id: String? = null
                LibraryRepository.update { l -> LibraryOps.addFolder(l, newName).also { id = it.second.id }.first }
                onChange(id)
                naming = false
            }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } },
    )
}
