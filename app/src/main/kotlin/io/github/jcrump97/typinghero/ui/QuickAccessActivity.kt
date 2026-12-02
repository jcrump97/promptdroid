package io.github.jcrump97.typinghero.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jcrump97.typinghero.data.LibraryRepository
import io.github.jcrump97.typinghero.engine.RenderEnv
import io.github.jcrump97.typinghero.engine.Renderer
import io.github.jcrump97.typinghero.engine.Snippet
import io.github.jcrump97.typinghero.engine.SnippetSearch
import io.github.jcrump97.typinghero.service.ExpanderService
import io.github.jcrump97.typinghero.ui.theme.TypingHeroTheme

/**
 * Search every snippet and insert one where the cursor was, without remembering its keyword.
 * Opened from the accessibility button or the Quick Settings tile. When the expander is off it
 * copies the snippet instead.
 */
class QuickAccessActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TypingHeroTheme {
                Box(Modifier.fillMaxSize().imePadding(), contentAlignment = Alignment.TopCenter) {
                    QuickAccess(onPick = ::pick)
                }
            }
        }
    }

    private fun pick(snippet: Snippet) {
        val service = ExpanderService.instance
        if (service != null && service.insertAtCursor(snippet.id)) {
            finish()
            return
        }
        // No field to insert into: copy it.
        val lib = LibraryRepository.library.value
        val text = Renderer.renderSnippet(snippet, 0, RenderEnv(lookup = { lib.findByKeyword(it) })).text
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Typing Hero", text))
        Toast.makeText(this, "Copied ${snippet.keyword}", Toast.LENGTH_SHORT).show()
        finish()
    }
}

@Composable
private fun QuickAccess(onPick: (Snippet) -> Unit) {
    val lib by LibraryRepository.library.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val results = remember(lib, query) { SnippetSearch.filter(lib.snippets.filter { it.enabled }, query) }

    Surface(
        modifier = Modifier.fillMaxWidth().padding(16.dp),
        shape = MaterialTheme.shapes.extraLarge,
        tonalElevation = 6.dp,
    ) {
        Column(Modifier.padding(12.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                placeholder = { Text("Search snippets") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(results, key = { it.id }) { s ->
                    val folder = lib.folderName(s.folderId)
                    ListItem(
                        headlineContent = { Text(s.keyword) },
                        supportingContent = {
                            Text(
                                s.name.ifBlank { s.templates.firstOrNull().orEmpty() },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        overlineContent = if (folder != null) {
                            { Text(folder) }
                        } else {
                            null
                        },
                        modifier = Modifier.clickable { onPick(s) },
                    )
                }
                if (results.isEmpty()) item {
                    Text("No snippets match", modifier = Modifier.padding(16.dp))
                }
            }
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}
