package io.github.jcrump97.promptdroid.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jcrump97.promptdroid.BuildConfig
import io.github.jcrump97.promptdroid.assistant.AssistantStore
import io.github.jcrump97.promptdroid.assistant.assistantSummary
import io.github.jcrump97.promptdroid.data.LibraryRepository
import io.github.jcrump97.promptdroid.engine.BackupCodec
import io.github.jcrump97.promptdroid.engine.CsvCodec
import io.github.jcrump97.promptdroid.engine.CsvImport
import io.github.jcrump97.promptdroid.engine.ExposureDiff
import io.github.jcrump97.promptdroid.engine.Folder
import io.github.jcrump97.promptdroid.engine.Keywords
import io.github.jcrump97.promptdroid.engine.Library
import io.github.jcrump97.promptdroid.engine.LibraryOps
import io.github.jcrump97.promptdroid.engine.OverlayPlacement
import io.github.jcrump97.promptdroid.engine.SuggestionPosition
import io.github.jcrump97.promptdroid.engine.Visibility
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onAssistant: () -> Unit, onFolder: (String) -> Unit) {
    val context = LocalContext.current
    val lib by LibraryRepository.library.collectAsStateWithLifecycle()
    val enabled = rememberServiceEnabled()
    val assistant by AssistantStore.settings.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var renaming by remember { mutableStateOf<Folder?>(null) }
    var deleting by remember { mutableStateOf<Folder?>(null) }
    var restoring by remember { mutableStateOf<Library?>(null) }
    // Keywords in the backup being restored that hold whitespace, restored with hyphens if the user agrees (issue #93).
    var restoringSpaced by remember { mutableStateOf<List<String>>(emptyList()) }
    // A CSV whose keywords hold whitespace waits here until the user accepts hyphens or cancels (issue #93).
    var importOffer by remember { mutableStateOf<CsvImport?>(null) }
    // A CSV that would open more to the AI waits here, with what it would open, until accepted or cancelled.
    var widening by remember { mutableStateOf<Pair<CsvImport, String>?>(null) }

    fun say(msg: String) = scope.launch { snackbar.showSnackbar(msg) }

    val exportCsv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.io({ say(it) }) {
            val lib = LibraryRepository.library.value
            write(context, uri, CsvCodec.export(lib))
            val merged = CsvCodec.mergedOnImport(lib)
            if (merged.isEmpty()) {
                "Exported ${lib.snippets.size} prompts"
            } else {
                "Exported ${lib.snippets.size} prompts. ${merged.joinToString()} is used by more than one prompt, " +
                    "so importing this file joins them into one. Use Back up to keep them apart."
            }
        }
    }
    fun importParsed(parsed: CsvImport): String {
        var added = 0
        var updated = 0
        LibraryRepository.update { l ->
            LibraryOps.mergeImport(l, parsed.snippets).also { added = it.added; updated = it.updated }.library
        }
        return buildString {
            append("Added $added, updated $updated")
            if (parsed.skippedRows > 0) append(", skipped ${parsed.skippedRows} rows")
            if (parsed.sendRemoved > 0) {
                append(". Removed auto-send from ${parsed.sendRemoved} ")
                append(if (parsed.sendRemoved == 1) "snippet" else "snippets")
                append(", which PromptDroid doesn't do yet")
            }
            if (parsed.unconverted > 0) {
                append(". ${parsed.unconverted} ")
                append(if (parsed.unconverted == 1) "snippet has" else "snippets have")
                append(" Typing Hero variables PromptDroid can't convert yet, so they're typed as written")
            }
        }
    }
    fun importOrAsk(parsed: CsvImport) = scope.launch {
        try {
            val summary = withContext(Dispatchers.IO) {
                ExposureDiff.ofImport(LibraryRepository.library.value, parsed.snippets)
            }
            if (summary.isEmpty()) say(withContext(Dispatchers.IO) { importParsed(parsed) }) else widening = parsed to summary
        } catch (e: Exception) {
            say("Failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }
    val importCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val parsed = try {
                withContext(Dispatchers.IO) { CsvCodec.import(read(context, uri)) }
            } catch (e: Exception) {
                say("Failed: ${e.message ?: e.javaClass.simpleName}")
                return@launch
            }
            when {
                parsed.refused -> say("That file doesn't look like a snippet CSV, so nothing was imported.")
                parsed.spaced.isNotEmpty() -> importOffer = parsed
                else -> importOrAsk(parsed)
            }
        }
    }
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.io({ say(it) }) {
            write(context, uri, BackupCodec.encode(LibraryRepository.library.value))
            "Backup saved"
        }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val text = withContext(Dispatchers.IO) { read(context, uri) }
                restoringSpaced = emptyList()
                restoring = BackupCodec.decode(text, strictKeywords = true)
            } catch (e: BackupCodec.SpacedKeywordsException) {
                restoringSpaced = e.keywords
                restoring = e.library
            } catch (e: Exception) {
                say("Can't restore: ${e.message ?: "unreadable file"}")
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Section("Expansion")
            ListItem(
                headlineContent = { Text("Accessibility service") },
                supportingContent = { Text(if (enabled) "On" else "Off. Tap to turn on.") },
                modifier = Modifier.clickable { ServiceStatus.openAccessibilitySettings(context) },
            )
            ListItem(
                headlineContent = { Text("Allow restricted settings") },
                supportingContent = {
                    Text("Android 13+ only: if the switch above is greyed out, open App info, tap ⋮, choose Allow restricted settings.")
                },
                modifier = Modifier.clickable { ServiceStatus.openAppInfo(context) },
            )
            Toggle("Expand keywords", lib.settings.expansionEnabled) { v ->
                LibraryRepository.update { it.copy(settings = it.settings.copy(expansionEnabled = v)) }
            }
            Toggle("Show suggestions while typing", lib.settings.suggestionsEnabled) { v ->
                LibraryRepository.update { it.copy(settings = it.settings.copy(suggestionsEnabled = v)) }
            }
            if (lib.settings.suggestionsEnabled) {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Text("Suggest after ${lib.settings.suggestionMinChars} characters", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = lib.settings.suggestionMinChars.toFloat(),
                        onValueChange = { v ->
                            val n = v.toInt()
                            if (n != lib.settings.suggestionMinChars) {
                                LibraryRepository.update { it.copy(settings = it.settings.copy(suggestionMinChars = n)) }
                            }
                        },
                        valueRange = 1f..5f,
                        steps = 3,
                    )
                }
                Text(
                    "Show suggestions",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                )
                Column(Modifier.selectableGroup()) {
                    SUGGESTION_POSITIONS.forEach { (position, label) ->
                        Choice(label, lib.settings.suggestionPosition == position) {
                            if (position != lib.settings.suggestionPosition) {
                                LibraryRepository.update { it.copy(settings = it.settings.copy(suggestionPosition = position)) }
                            }
                        }
                    }
                }
                val gap = OverlayPlacement.clampGapDp(lib.settings.suggestionGapDp)
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Text("Distance from the field: $gap dp", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = gap.toFloat(),
                        onValueChange = { v ->
                            val n = OverlayPlacement.clampGapDp(Math.round(v / GAP_STEP_DP) * GAP_STEP_DP)
                            if (n != lib.settings.suggestionGapDp) {
                                LibraryRepository.update { it.copy(settings = it.settings.copy(suggestionGapDp = n)) }
                            }
                        },
                        valueRange = OverlayPlacement.MIN_GAP_DP.toFloat()..OverlayPlacement.MAX_GAP_DP.toFloat(),
                        steps = (OverlayPlacement.MAX_GAP_DP - OverlayPlacement.MIN_GAP_DP) / GAP_STEP_DP - 1,
                    )
                }
            }

            HorizontalDivider()
            Section("Folders")
            if (lib.folders.isEmpty()) Text(
                "No folders. Add one from a prompt's Folder menu.",
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            lib.folders.sortedBy { it.name.lowercase() }.forEach { f ->
                ListItem(
                    headlineContent = { Text(f.name) },
                    supportingContent = {
                        val ai = if (f.visibility == Visibility.VISIBLE) "Visible" else "Hidden"
                        Text("${lib.snippets.count { it.folderId == f.id }} prompts · AI: $ai")
                    },
                    modifier = Modifier.clickable(onClickLabel = "AI settings") { onFolder(f.id) },
                    trailingContent = {
                        Row {
                            IconButton(onClick = { renaming = f }) { Icon(Icons.Default.Edit, contentDescription = "Rename ${f.name}") }
                            IconButton(onClick = { deleting = f }) { Icon(Icons.Default.Delete, contentDescription = "Delete ${f.name}") }
                        }
                    },
                )
            }

            HorizontalDivider()
            Section("Import and export")
            ListItem(
                headlineContent = { Text("Export CSV") },
                supportingContent = { Text("For spreadsheets and other apps. Back up keeps everything else.") },
                modifier = Modifier.clickable { exportCsv.launch("promptdroid-${LocalDate.now()}.csv") },
            )
            ListItem(
                headlineContent = { Text("Import CSV") },
                supportingContent = { Text("Adds new keywords and updates ones you already have") },
                modifier = Modifier.clickable { importCsv.launch(arrayOf("text/*", "application/csv", "application/vnd.ms-excel")) },
            )
            ListItem(
                headlineContent = { Text("Back up") },
                supportingContent = { Text("Everything, including settings, as one file") },
                modifier = Modifier.clickable { backup.launch("promptdroid-backup-${LocalDate.now()}.json") },
            )
            ListItem(
                headlineContent = { Text("Restore") },
                supportingContent = { Text("Replaces everything with a backup file") },
                modifier = Modifier.clickable { restore.launch(arrayOf("application/json", "text/*", "application/octet-stream")) },
            )

            HorizontalDivider()
            Section("Prompt assistant")
            ListItem(
                headlineContent = { Text("Prompt assistant") },
                supportingContent = { Text(assistantSummary(assistant)) },
                modifier = Modifier.clickable(onClick = onAssistant),
            )

            HorizontalDivider()
            Text(
                "PromptDroid ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}). Your prompts stay on this phone " +
                    "unless you send one to the prompt assistant.",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(16.dp),
            )
        }
    }

    renaming?.let { f ->
        var name by remember(f.id) { mutableStateOf(f.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename folder") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank(), onClick = {
                    LibraryRepository.update { LibraryOps.renameFolder(it, f.id, name) }
                    renaming = null
                }) { Text("Rename") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } },
        )
    }
    deleting?.let { f ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete folder ${f.name}?") },
            text = { Text("Its prompts are kept and move to No folder.") },
            confirmButton = {
                TextButton(onClick = {
                    LibraryRepository.update { LibraryOps.deleteFolder(it, f.id) }
                    deleting = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
    restoring?.let { backupLib ->
        val widened = ExposureDiff.between(lib, backupLib).describe(backupLib)
        AlertDialog(
            onDismissRequest = { restoring = null },
            title = { Text("Restore backup?") },
            text = {
                // Scrolls, so a long list of widened settings can be read in full before deciding.
                Text(
                    "This replaces your ${lib.snippets.size} prompts with the ${backupLib.snippets.size} in the backup." +
                        (if (widened.isEmpty()) "" else "\n\n" + widened) +
                        (if (restoringSpaced.isEmpty()) "" else "\n\n" + hyphenOffer(restoringSpaced)),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    // Only offered keywords change: the backup was read strictly, so any with whitespace are in restoringSpaced.
                    LibraryRepository.replace(if (restoringSpaced.isEmpty()) backupLib else Keywords.withHyphens(backupLib))
                    restoring = null
                    say("Restored ${backupLib.snippets.size} prompts")
                }) { Text(if (restoringSpaced.isEmpty()) "Replace" else "Use hyphens and replace") }
            },
            dismissButton = { TextButton(onClick = { restoring = null }) { Text("Cancel") } },
        )
    }
    importOffer?.let { parsed ->
        AlertDialog(
            onDismissRequest = { importOffer = null },
            title = { Text("Import CSV?") },
            text = { Text(hyphenOffer(parsed.spaced.map { it.keyword })) },
            confirmButton = {
                TextButton(onClick = {
                    importOffer = null
                    importOrAsk(parsed.withHyphens())
                }) { Text("Use hyphens and import") }
            },
            dismissButton = { TextButton(onClick = { importOffer = null }) { Text("Cancel") } },
        )
    }
    widening?.let { (parsed, summary) ->
        AlertDialog(
            onDismissRequest = { widening = null },
            title = { Text("Import CSV?") },
            text = { Text(summary, modifier = Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = {
                    widening = null
                    scope.io({ say(it) }) { importParsed(parsed) }
                }) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { widening = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Section(title: String) = Text(
    title,
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
)

/** The slider moves the suggestion row this many dp at a time. */
private const val GAP_STEP_DP = 4

private val SUGGESTION_POSITIONS = listOf(
    SuggestionPosition.AUTO to "Above the field, or below when there's no room",
    SuggestionPosition.ABOVE to "Always above the field",
    SuggestionPosition.BELOW to "Always below the field",
)

@Composable
private fun Choice(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** What restore and CSV import say when [keywords] hold whitespace; declining cancels (issue #93, PR 107). */
private fun hyphenOffer(keywords: List<String>): String =
    "${keywords.size} ${if (keywords.size == 1) "keyword has" else "keywords have"} a space, tab or line break, " +
        "which a keyword can't have, so each run of them becomes a hyphen: ${Keywords.offer(keywords)}. " +
        "A keyword that then matches another, or blocks ,ns, is marked in the list. Cancel to change nothing."

/** Runs [work] off the main thread and reports its message, or the error, through [say]. */
private fun CoroutineScope.io(say: (String) -> Unit, work: suspend () -> String) = launch {
    val msg = try {
        withContext(Dispatchers.IO) { work() }
    } catch (e: Exception) {
        "Failed: ${e.message ?: e.javaClass.simpleName}"
    }
    say(msg)
}

private fun read(context: Context, uri: Uri): String =
    context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        ?: error("Can't open the file")

private fun write(context: Context, uri: Uri, text: String) {
    context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
        ?: error("Can't write the file")
}
