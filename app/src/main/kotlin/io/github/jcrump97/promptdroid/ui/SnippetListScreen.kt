package io.github.jcrump97.promptdroid.ui

import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jcrump97.promptdroid.data.LibraryRepository
import io.github.jcrump97.promptdroid.engine.ExposureDiff
import io.github.jcrump97.promptdroid.engine.LibraryOps
import io.github.jcrump97.promptdroid.engine.SnippetSearch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val ALL = "__all"
private const val NONE = "__none"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SnippetListScreen(
    onOpen: (String) -> Unit,
    onNew: () -> Unit,
    onSettings: () -> Unit,
    onHelp: () -> Unit,
) {
    val lib by LibraryRepository.library.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf(ALL) }
    val enabled = rememberServiceEnabled()
    val duplicates = remember(lib) { LibraryOps.duplicateKeywords(lib) }
    val shadowed = remember(lib) { LibraryOps.shadowedByActions(lib) }
    val unreadable by LibraryRepository.unreadable.collectAsStateWithLifecycle()

    val shown = remember(lib, query, folder) {
        val inFolder = when (folder) {
            ALL -> lib.snippets
            NONE -> lib.snippets.filter { it.folderId == null }
            else -> lib.snippets.filter { it.folderId == folder }
        }
        SnippetSearch.filter(inFolder, query)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("PromptDroid") },
                actions = {
                    IconButton(onClick = onHelp) { Icon(Icons.Default.Info, contentDescription = "Variable guide") }
                    IconButton(onClick = onSettings) { Icon(Icons.Default.Settings, contentDescription = "Settings") }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onNew,
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("New prompt") },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(bottom = 96.dp),
        ) {
            unreadable?.let { aside -> item { UnreadableBanner(partlyRestored = LibraryRepository.isPartlyRestored(aside)) } }
            if (!enabled) item { ServiceBanner() }
            if (!lib.settings.expansionEnabled) item {
                Text(
                    "Expansion is paused in Settings.",
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    placeholder = { Text("Search keywords and text") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            if (lib.folders.isNotEmpty()) item {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(selected = folder == ALL, onClick = { folder = ALL }, label = { Text("All ${lib.snippets.size}") })
                    lib.folders.sortedBy { it.name.lowercase() }.forEach { f ->
                        val count = lib.snippets.count { it.folderId == f.id }
                        FilterChip(selected = folder == f.id, onClick = { folder = f.id }, label = { Text("${f.name} $count") })
                    }
                    FilterChip(selected = folder == NONE, onClick = { folder = NONE }, label = { Text("No folder") })
                }
            }
            if (shown.isEmpty()) item {
                Text(
                    if (lib.snippets.isEmpty()) "No prompts yet. Tap New prompt to add one." else "Nothing matches.",
                    modifier = Modifier.padding(24.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
            items(shown, key = { it.id }) { s ->
                ListItem(
                    headlineContent = {
                        Text(
                            s.keyword,
                            fontWeight = FontWeight.SemiBold,
                            color = if (s.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        )
                    },
                    overlineContent = {
                        val parts = listOfNotNull(
                            s.name.takeIf { it.isNotBlank() },
                            lib.folderName(s.folderId),
                            "${s.templates.size} versions".takeIf { s.templates.size > 1 },
                            "off".takeIf { !s.enabled },
                            "duplicate keyword".takeIf { s.keyword in duplicates },
                            "clashes with built-in ,ns".takeIf { s.id in shadowed },
                        )
                        if (parts.isNotEmpty()) Text(parts.joinToString(" · "))
                    },
                    supportingContent = {
                        Text(s.templates.firstOrNull().orEmpty(), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    },
                    modifier = Modifier.clickable { onOpen(s.id) },
                )
                HorizontalDivider()
            }
        }
    }
}

/** Shown after the library file couldn't be read and the starter snippets were loaded instead. */
@Composable
private fun UnreadableBanner(partlyRestored: Boolean) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var message by remember { mutableStateOf<String?>(null) }
    // A file that would open more to the AI waits here until the user accepts or cancels.
    var offer by remember { mutableStateOf<LibraryRepository.Recovery.Ready?>(null) }
    val lib by LibraryRepository.library.collectAsStateWithLifecycle()
    val saveCopy = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            message = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openOutputStream(uri)?.use { LibraryRepository.copyUnreadableTo(it) }
                        ?: throw java.io.IOException("No file")
                    "Copy saved. Settings > Restore can read it once it's repaired, or in a newer version."
                } catch (e: Exception) {
                    "Couldn't save the copy."
                }
            }
        }
    }
    Card(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row {
                Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                Text("Your prompts couldn't be read", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                message ?: if (partlyRestored) {
                    "Some prompts in your old file couldn't be read and were left out when it was restored. " +
                        "Save a copy of the file to keep them, or dismiss this."
                } else ("The saved file was damaged or from a newer version, so the example prompts were loaded. " +
                    "The file is kept. Restoring brings back every prompt that can still be read and replaces " +
                    "what's in the list now. Save a copy to keep the file outside the app."),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!partlyRestored) {
                    TextButton(onClick = {
                        scope.launch {
                            when (val read = withContext(Dispatchers.IO) { LibraryRepository.readUnreadable() }) {
                                is LibraryRepository.Recovery.Refused -> message = read.message
                                is LibraryRepository.Recovery.Ready ->
                                    if (ExposureDiff.between(LibraryRepository.library.value, read.library).isEmpty) {
                                        message = LibraryRepository.restore(read)
                                    } else {
                                        offer = read
                                    }
                            }
                        }
                    }) { Text("Restore") }
                }
                TextButton(onClick = { saveCopy.launch("promptdroid-unreadable.json") }) { Text("Save a copy") }
                TextButton(onClick = { LibraryRepository.dismissUnreadable() }) { Text("Dismiss") }
            }
        }
    }

    offer?.let { ready ->
        AlertDialog(
            onDismissRequest = { offer = null },
            title = { Text("Restore your file?") },
            text = {
                Text(
                    ExposureDiff.between(lib, ready.library).describe(ready.library),
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    message = LibraryRepository.restore(ready)
                    offer = null
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { offer = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun ServiceBanner() {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row {
                Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.padding(end = 8.dp))
                Text("PromptDroid is off", style = MaterialTheme.typography.titleMedium)
            }
            Text(
                "Turn on PromptDroid under Accessibility so it can expand keywords in other apps. " +
                    "If the switch is greyed out, open App info, tap the ⋮ menu and choose Allow restricted settings first.",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(vertical = 8.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { ServiceStatus.openAccessibilitySettings(context) }) { Text("Accessibility") }
                TextButton(onClick = { ServiceStatus.openAppInfo(context) }) { Text("App info") }
            }
        }
    }
}

/** Rechecks the service each time the screen comes back, since it is switched on in Settings. */
@Composable
fun rememberServiceEnabled(): Boolean {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var enabled by remember { mutableStateOf(ServiceStatus.isEnabled(context)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) enabled = ServiceStatus.isEnabled(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return enabled
}
