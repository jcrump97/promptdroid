package io.github.jcrump97.typinghero.ui

import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.ContactsContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.jcrump97.typinghero.data.LibraryRepository
import io.github.jcrump97.typinghero.engine.ContactInfo
import io.github.jcrump97.typinghero.engine.FormField
import io.github.jcrump97.typinghero.engine.RenderEnv
import io.github.jcrump97.typinghero.engine.LibraryOps
import io.github.jcrump97.typinghero.engine.RenderResult
import io.github.jcrump97.typinghero.engine.Renderer
import io.github.jcrump97.typinghero.engine.Snippet
import io.github.jcrump97.typinghero.service.ExpanderService
import io.github.jcrump97.typinghero.service.PendingExpansion
import io.github.jcrump97.typinghero.service.PendingExpansions
import io.github.jcrump97.typinghero.ui.theme.TypingHeroTheme

/**
 * The small dialog that finishes an expansion needing the user: pick a template, fill in fields,
 * choose a contact. For a template with `{clipboard}` it also reads the clipboard, once, which Android
 * only allows a focused app to do.
 */
class ExpandActivity : ComponentActivity() {

    private var pendingId: String? = null
    private var completed = false

    /** True while the contact picker is open, so leaving for it does not cancel the expansion. */
    private var pickingContact = false

    /** When the contact picker was opened, to drop an expansion the user walked away from. */
    private var pickerOpenedAt = 0L
    private val clipboard = mutableStateOf<String?>(null)
    private val hasFocus = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra(EXTRA_ID)
        val pending = id?.let { PendingExpansions.get(it) }
        val snippet = pending?.let { p -> LibraryRepository.library.value.snippets.firstOrNull { it.id == p.snippetId } }
        if (pending == null || snippet == null) {
            id?.let { PendingExpansions.take(it) }
            finish()
            return
        }
        pendingId = id
        setContent {
            TypingHeroTheme {
                Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.Center) {
                    // Keyed by the expansion, so state saved for rotation never carries over to a newer
                    // expansion that replaced this one (onNewIntent recreates the activity).
                    key(pending.id) {
                        ExpandScreen(
                            pending = pending,
                            snippet = snippet,
                            clipboard = clipboard.value,
                            focused = hasFocus.value,
                            onNeedClipboard = ::readClipboard,
                            onPickContact = ::onPickContact,
                            onDone = { result, index -> finishWith(result, index) },
                        )
                    }
                }
            }
        }
    }

    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        if (focused) hasFocus.value = true
    }

    /**
     * Reads the clipboard for a template that uses it. Only called once the dialog has focus and the
     * template is known, and only the first time, so the system's "pasted from your clipboard" notice
     * appears only for snippets that really use the clipboard.
     */
    private fun readClipboard() {
        if (clipboard.value != null || !hasFocus.value) return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.value = cm.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
    }

    private fun finishWith(result: RenderResult?, index: Int) {
        if (completed) return
        completed = true
        val id = pendingId ?: return finish()
        if (PendingExpansions.get(id)?.target == null) {
            copyResult(id, result, index)
            return finish()
        }
        val service = ExpanderService.instance
        if (service != null) service.complete(id, result, index) else PendingExpansions.take(id)
        finish()
    }

    /**
     * Quick Access with no field to type in: copy the result here, while this dialog still has focus
     * (Android lets only the focused app write the clipboard).
     */
    private fun copyResult(id: String, result: RenderResult?, index: Int) {
        val pending = PendingExpansions.take(id) ?: return
        if (result == null) return
        SnippetCopy.copyText(this, result.text)
        LibraryRepository.update {
            LibraryOps.recordUse(it, pending.snippetId, pending.roundRobin?.takeIf { pending.templateIndex == index })
        }
        val keyword = LibraryRepository.library.value.snippets.firstOrNull { it.id == pending.snippetId }?.keyword
        Toast.makeText(this, "Copied ${keyword.orEmpty()}".trim(), Toast.LENGTH_SHORT).show()
    }

    /** Called with true just before the contact picker opens, and false if it couldn't open. */
    private fun onPickContact(opening: Boolean) {
        pickingContact = opening
        pickerOpenedAt = SystemClock.elapsedRealtime()
        if (!opening) Toast.makeText(this, "No app here can pick a contact", Toast.LENGTH_SHORT).show()
    }

    override fun onResume() {
        super.onResume()
        // Back from the picker after the user left it for a long time (home, another app, screen off):
        // the field they were typing in is long gone, so drop the expansion rather than insert it now.
        val abandoned = pickingContact && SystemClock.elapsedRealtime() - pickerOpenedAt > PICKER_TIMEOUT_MS
        pickingContact = false
        if (abandoned) finishWith(null, -1)
    }

    override fun onStop() {
        super.onStop()
        // Leaving without inserting (back, home, another app) cancels the expansion and closes the
        // dialog, so it can never come back later and write into whatever field has focus then.
        if (!isChangingConfigurations && !pickingContact) finishWith(null, -1)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // A newer expansion replaces this one.
        if (!completed) pendingId?.let { PendingExpansions.take(it) }
        completed = true
        setIntent(intent)
        recreate()
    }

    override fun onDestroy() {
        if (!completed && isFinishing) pendingId?.let { PendingExpansions.take(it) }
        super.onDestroy()
    }

    companion object {
        const val EXTRA_ID = "pending_id"
        private const val PICKER_TIMEOUT_MS = 5 * 60 * 1000L
    }
}

@Composable
private fun ExpandScreen(
    pending: PendingExpansion,
    snippet: Snippet,
    clipboard: String?,
    focused: Boolean,
    onNeedClipboard: () -> Unit,
    onPickContact: (Boolean) -> Unit,
    onDone: (RenderResult?, Int) -> Unit,
) {
    val lib = LibraryRepository.library.value
    val lookup: (String) -> Snippet? = { lib.findByKeyword(it) }
    // Saved, like the fill-ins and the contact below, so rotating the phone keeps what the user chose.
    var templateIndex by rememberSaveable { mutableStateOf(pending.templateIndex) }

    Surface(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        shape = MaterialTheme.shapes.extraLarge,
        tonalElevation = 6.dp,
    ) {
        Column(Modifier.padding(20.dp)) {
            Text(snippet.name.ifBlank { snippet.keyword }, style = MaterialTheme.typography.titleLarge)
            Spacer8()
            val index = templateIndex
            if (index == null) {
                TemplatePicker(snippet) { templateIndex = it }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { onDone(null, -1) }) { Text("Cancel") }
                }
            } else {
                FormStep(pending, snippet, index, clipboard, focused, lookup, onNeedClipboard, onPickContact, onDone)
            }
        }
    }
}

@Composable
private fun Spacer8() = Spacer(Modifier.height(8.dp))

@Composable
private fun TemplatePicker(snippet: Snippet, onPick: (Int) -> Unit) {
    Text("Choose a version", style = MaterialTheme.typography.labelLarge)
    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
        snippet.templates.forEachIndexed { i, t ->
            Card(
                Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable { onPick(i) },
            ) {
                Text(
                    t.ifBlank { "(empty)" },
                    modifier = Modifier.padding(12.dp),
                    maxLines = 4,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun FormStep(
    pending: PendingExpansion,
    snippet: Snippet,
    index: Int,
    clipboard: String?,
    focused: Boolean,
    lookup: (String) -> Snippet?,
    onNeedClipboard: () -> Unit,
    onPickContact: (Boolean) -> Unit,
    onDone: (RenderResult?, Int) -> Unit,
) {
    val req = remember(index) { Renderer.requirements(snippet, index, lookup) }
    LaunchedEffect(req.needsClipboard, focused) {
        if (req.needsClipboard && focused) onNeedClipboard()
    }
    val clipboardReady = !req.needsClipboard || clipboard != null
    val values = rememberSaveable(index, saver = FormValuesSaver) {
        mutableStateMapOf<String, String>().apply {
            req.fields.forEach { f ->
                put(f.label, when (f) {
                    is FormField.Text -> f.default
                    is FormField.Choice -> f.options.firstOrNull().orEmpty()
                    is FormField.Toggle -> "false"
                })
            }
        }
    }
    var contact by rememberSaveable(stateSaver = ContactSaver) { mutableStateOf<ContactInfo?>(null) }

    fun render(): RenderResult = Renderer.renderSnippet(
        snippet, index,
        RenderEnv(clipboard = clipboard, contact = contact, form = values.toMap(), lookup = lookup),
        pending.caseStyle,
    )

    // Nothing to ask (a picked version with no fill-ins, or one that only needs the clipboard):
    // insert as soon as the clipboard is read, if it is needed at all.
    if (req.isSilent) {
        LaunchedEffect(focused, clipboardReady) {
            if (focused && clipboardReady) onDone(render(), index)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.padding(end = 12.dp))
            Text(if (req.needsClipboard) "Reading clipboard…" else "Inserting…")
        }
        return
    }

    val resolver = LocalContext.current.contentResolver
    val pickContact = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        res.data?.data?.let { uri -> contact = readContact(uri, resolver) ?: contact }
    }

    Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
        req.fields.forEach { field ->
            when (field) {
                is FormField.Text -> OutlinedTextField(
                    value = values[field.label].orEmpty(),
                    onValueChange = { values[field.label] = it },
                    label = { Text(field.label) },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                )
                is FormField.Choice -> {
                    Text(field.label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        field.options.forEach { opt ->
                            FilterChip(
                                selected = values[field.label] == opt,
                                onClick = { values[field.label] = opt },
                                label = { Text(opt) },
                            )
                        }
                    }
                }
                is FormField.Toggle -> Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(field.label, Modifier.weight(1f))
                    Switch(
                        checked = values[field.label] == "true",
                        onCheckedChange = { values[field.label] = it.toString() },
                    )
                }
            }
        }
        if (req.needsContact) {
            OutlinedButton(
                onClick = {
                    onPickContact(true)
                    try {
                        pickContact.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI))
                    } catch (_: ActivityNotFoundException) {
                        onPickContact(false)
                    }
                },
                modifier = Modifier.padding(vertical = 8.dp),
            ) { Text(contact?.let { "Contact: ${it.name}" } ?: "Choose contact") }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text("Preview", style = MaterialTheme.typography.labelLarge)
        Text(render().text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 4.dp))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = { onDone(null, index) }) { Text("Cancel") }
        TextButton(
            onClick = { onDone(render(), index) },
            enabled = clipboardReady && (!req.needsContact || contact != null),
        ) { Text(if (pending.target == null) "Copy" else "Insert", fontWeight = FontWeight.Bold) }
    }
}

private val FormValuesSaver: Saver<SnapshotStateMap<String, String>, Any> = listSaver(
    save = { map -> map.flatMap { (k, v) -> listOf(k, v) } },
    restore = { flat -> mutableStateMapOf<String, String>().apply { flat.chunked(2).forEach { (k, v) -> put(k, v) } } },
)

private val ContactSaver: Saver<ContactInfo?, Any> = listSaver(
    save = { c -> if (c == null) emptyList() else listOf(c.name, c.phone) },
    restore = { l -> if (l.size == 2) ContactInfo(name = l[0], phone = l[1]) else null },
)

/** Reads the name and number of a picked phone row. The pick grants read access to that row only. */
private fun readContact(uri: Uri, cr: ContentResolver): ContactInfo? {
    val cols = arrayOf(
        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
        ContactsContract.CommonDataKinds.Phone.NUMBER,
    )
    return try {
        cr.query(uri, cols, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return null
            ContactInfo(name = c.getString(0).orEmpty(), phone = c.getString(1).orEmpty())
        }
    } catch (_: SecurityException) {
        null
    }
}
