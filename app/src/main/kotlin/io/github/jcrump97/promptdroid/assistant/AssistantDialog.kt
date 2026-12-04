package io.github.jcrump97.promptdroid.assistant

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jcrump97.promptdroid.engine.assistant.AssistantException
import io.github.jcrump97.promptdroid.engine.assistant.AssistantGate
import io.github.jcrump97.promptdroid.engine.assistant.AssistantPrompt
import io.github.jcrump97.promptdroid.engine.assistant.DiffLine
import io.github.jcrump97.promptdroid.engine.assistant.EndpointCheck
import io.github.jcrump97.promptdroid.engine.assistant.EndpointPolicy
import io.github.jcrump97.promptdroid.engine.assistant.FieldDiff
import io.github.jcrump97.promptdroid.engine.assistant.ProposalReview
import io.github.jcrump97.promptdroid.engine.assistant.SnippetAssistant
import io.github.jcrump97.promptdroid.engine.assistant.SnippetDraft
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

private sealed interface Step {
    data object Asking : Step
    data object Working : Step
    data class Review(val review: ProposalReview) : Step
    data class Failed(val message: String) : Step
}

/**
 * Asks the assistant about the snippet in the editor and shows its answer as changes (documentation/ASSISTANT.md §3).
 * Approve hands the proposal to [onApprove], which only fills the editor's fields; saving stays the editor's Save.
 * It sends [current] and the instruction, and nothing else from the app.
 */
@Composable
fun AssistantDialog(current: SnippetDraft, onApprove: (SnippetDraft) -> Unit, onDismiss: () -> Unit) {
    val settings by AssistantStore.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var instruction by rememberSaveable { mutableStateOf("") }
    var step by remember { mutableStateOf<Step>(Step.Asking) }
    val running = remember { AtomicReference<SnippetAssistant?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val endpoint = (EndpointPolicy.check(settings.baseUrl) as? EndpointCheck.Ok)?.endpoint

    fun stop() {
        running.getAndSet(null)?.cancel()
        job?.cancel()
        job = null
    }
    DisposableEffect(Unit) { onDispose { stop() } }

    fun send() {
        val ask = instruction
        val draft = current
        // Made and held before anything slow starts, so Cancel always reaches the request that is running.
        val assistant = try {
            AssistantGate.assistant(settings) { AssistantStore.apiKey() }
        } catch (e: IllegalStateException) {
            step = Step.Failed("The assistant is off or not set up. Check Settings, Snippet assistant.")
            return
        }
        running.getAndSet(assistant)?.cancel()
        step = Step.Working
        job = scope.launch {
            try {
                val review = withContext(Dispatchers.IO) {
                    ensureActive()
                    assistant.propose(draft, ask)
                }
                step = Step.Review(review)
            } catch (e: CancellationException) {
                throw e
            } catch (e: AssistantException) {
                // A cancelled request leaves the dialog as Cancel set it.
                if (e.kind != AssistantException.Kind.CANCELLED) step = Step.Failed(e.message ?: "The request failed.")
            } catch (e: IllegalArgumentException) {
                step = Step.Failed(e.message ?: "Check the instruction.")
            } finally {
                running.compareAndSet(assistant, null)
            }
        }
    }

    fun close() {
        stop()
        onDismiss()
    }

    val shown = step
    AlertDialog(
        onDismissRequest = ::close,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text("Snippet assistant") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (shown) {
                    Step.Asking -> {
                        OutlinedTextField(
                            value = instruction,
                            onValueChange = { instruction = it.take(AssistantPrompt.MAX_INSTRUCTION) },
                            label = { Text(if (current.isBlank) "Describe the snippet you want" else "Say what to change") },
                            supportingText = { Text("${instruction.length}/${AssistantPrompt.MAX_INSTRUCTION}") },
                            minLines = 3,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "Sends this snippet's keyword, name and text and your instruction to " +
                                (endpoint?.baseUrl ?: "the server in Settings") + ", using ${settings.model}.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (endpoint?.cleartext == true) {
                            Text(EndpointPolicy.CLEARTEXT_WARNING, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Step.Working -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator(Modifier.size(24.dp))
                        Text("Waiting for ${settings.model}. A local model can take a minute.")
                    }
                    is Step.Review -> {
                        val review = shown.review
                        if (review.note.isNotBlank()) Text(review.note)
                        if (review.changesAnything) {
                            Changes(review.diff.filter { it.changed })
                            Text(
                                "Approve copies this into the editor. Nothing is saved until you tap Save.",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else {
                            Text("The assistant suggests no changes.")
                        }
                    }
                    is Step.Failed -> Text(shown.message, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            when (shown) {
                Step.Asking -> TextButton(enabled = instruction.isNotBlank() && endpoint != null, onClick = ::send) { Text("Send") }
                Step.Working -> TextButton(onClick = { stop(); step = Step.Asking }) { Text("Cancel") }
                is Step.Review -> TextButton(
                    enabled = shown.review.changesAnything,
                    onClick = { onApprove(shown.review.result(approved = true)) },
                ) { Text("Approve") }
                is Step.Failed -> TextButton(onClick = { step = Step.Asking }) { Text("Try again") }
            }
        },
        dismissButton = {
            when (shown) {
                Step.Working -> {}
                is Step.Review -> TextButton(onClick = { step = Step.Asking }) { Text("Decline") }
                else -> TextButton(onClick = ::close) { Text("Close") }
            }
        },
    )
}

/** Each changed field, line by line: removed lines struck through, added lines marked +. */
@Composable
private fun Changes(fields: List<FieldDiff>) {
    fields.forEach { field ->
        Text(field.label, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
        field.lines.forEach { line ->
            val text = line.text.ifEmpty { " " }
            when (line.kind) {
                DiffLine.Kind.SAME -> DiffText("  $text", MaterialTheme.colorScheme.onSurfaceVariant, null)
                DiffLine.Kind.REMOVED -> DiffText("− $text", MaterialTheme.colorScheme.error, TextDecoration.LineThrough)
                DiffLine.Kind.ADDED -> DiffText("+ $text", MaterialTheme.colorScheme.primary, null)
            }
        }
    }
}

@Composable
private fun DiffText(text: String, color: Color, decoration: TextDecoration?) = Text(
    text,
    color = color,
    textDecoration = decoration,
    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
)
