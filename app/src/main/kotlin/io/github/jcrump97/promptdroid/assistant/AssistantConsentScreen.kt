package io.github.jcrump97.promptdroid.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * The disclosure shown before the assistant turns on (documentation/ASSISTANT.md §1). Only [onAgree] turns it on;
 * Back, the close button and No thanks all leave it off. Change [AssistantSettings.CONSENT_VERSION] with this text.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantConsentScreen(onAgree: () -> Unit, onDecline: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Turn on the snippet assistant?") },
                navigationIcon = {
                    IconButton(onClick = onDecline) { Icon(Icons.Default.Close, contentDescription = "No thanks") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "The assistant drafts and edits snippets with a language model on a server you choose, such as " +
                    "LM Studio on your computer. To do that it sends text to that server. Read what it sends first.",
            )
            Part(
                "What is sent",
                "The system prompt, with PromptDroid's reply format and variable guide.",
                "The snippet you're editing: its keyword, name and text.",
                "The instruction you type.",
                "Your API key, if you enter one, with every request to that server.",
            )
            Part(
                "What is never sent",
                "Your other snippets, folders and settings.",
                "Your clipboard and contacts.",
                "Anything you type in other apps. The assistant never reads or changes text in other apps.",
            )
            Part(
                "Where it goes",
                "Only to the address you enter. A server on your own network keeps it on your network.",
                "A server on the internet must use HTTPS. Its operator receives what you send and handles it under " +
                    "its own terms.",
            )
            Part(
                "When",
                "Only when you tap Send in a snippet's assistant, or Fetch models in its settings. Nothing is sent " +
                    "in the background.",
            )
            Part(
                "Nothing is saved until you approve",
                "The model's answer is shown as changes. Approve copies it into the editor, and it's saved only " +
                    "when you tap Save.",
            )
            Text(
                "You can turn it off at any time in Settings. Turning it off withdraws this agreement, so you'll see " +
                    "this page again before it turns back on.",
                style = MaterialTheme.typography.bodySmall,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                OutlinedButton(onClick = onDecline) { Text("No thanks") }
                Button(onClick = onAgree) { Text("Agree and turn on") }
            }
        }
    }
}

@Composable
private fun Part(title: String, vararg points: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        points.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
    }
}
