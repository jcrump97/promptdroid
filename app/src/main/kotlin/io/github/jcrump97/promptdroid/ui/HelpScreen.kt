package io.github.jcrump97.promptdroid.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.jcrump97.promptdroid.engine.Actions

/** One help entry: what to type, and what it does. */
private data class Entry(val code: String, val what: String)

private val SECTIONS: List<Pair<String, List<Entry>>> = listOf(
    "Dates and times" to listOf(
        Entry("{date}  {time}  {datetime}", "Today, now, or both"),
        Entry("{date:yyyy-MM-dd}", "Any date pattern after a colon"),
        Entry("{date:+3d}  {date:-2w}", "Shift by s, m, h, d, w, M (months) or y"),
        Entry("{date:+1M som:MMM d}", "Shifts and anchors in order: som/eom, sow/eow, soy/eoy, today"),
        Entry("{date:next-fri}  {date:last-mon}", "The next or last weekday"),
        Entry("{daterange:today..+6d:MMM d}", "Two dates joined by a dash"),
    ),
    "Things from your phone" to listOf(
        Entry("{clipboard}", "What you last copied"),
        Entry("{cursor}", "Where the cursor lands after expanding"),
        Entry("{contact}  {contact:first}  {contact:last}  {contact:phone}", "Asks you to pick a contact"),
    ),
    "Fill-in forms" to listOf(
        Entry("{input:Name=Sam}", "A text box, with Sam filled in"),
        Entry("{choice:Size=S;M;L}", "Pick one option"),
        Entry("{toggle:PS=P.S. call me}", "A switch that adds the text when on"),
        Entry("{input:Name}", "Using the same label again reuses the answer"),
    ),
    "Math and more" to listOf(
        Entry("{math:2*(3+4)}", "Plus + - * / % ^ and brackets"),
        Entry("{math:{input:Bill}*0.2:2}", "Round to 2 decimals; fill-ins work inside"),
        Entry("{random:a;b;c}", "One at random"),
        Entry("{snippet:,sig}", "Another snippet's text"),
    ),
    "Changing text" to listOf(
        Entry("{clipboard|trim|upper}", "Add |transform after any variable"),
        Entry("upper lower title sentence capitalize trim", ""),
        Entry("camel snake kebab nospace reverse urlencode", ""),
    ),
    "Special characters" to listOf(
        Entry("{{  }}", "A literal { or }"),
        Entry("\\;  \\:  \\|  \\}", "Inside a variable, a backslash keeps ; : | } as text"),
    ),
    "Keywords" to listOf(
        Entry(",addr  ADDR  Addr", "Typing a keyword in caps or Title case expands in the same case"),
        Entry("Several versions", "Use the first, ask each time, pick at random, or take turns"),
    ),
    // Built from the engine's list, so a new action shows here with the label it was given.
    "Actions" to Actions.all.map { Entry(it.keyword, it.name) },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Variable guide") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        SelectionContainer {
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp)) {
                SECTIONS.forEach { (title, entries) ->
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp),
                    )
                    entries.forEach { e ->
                        Text(e.code, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                        if (e.what.isNotEmpty()) Text(
                            e.what,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                }
            }
        }
    }
}
