package io.github.jcrump97.promptdroid.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.jcrump97.promptdroid.assistant.AssistantSettingsScreen
import io.github.jcrump97.promptdroid.assistant.AssistantStore
import io.github.jcrump97.promptdroid.engine.Draft
import io.github.jcrump97.promptdroid.engine.DraftRules
import io.github.jcrump97.promptdroid.service.PendingDrafts
import io.github.jcrump97.promptdroid.ui.theme.PromptDroidTheme

/**
 * The app: snippet list, editor, settings, the snippet assistant's settings and the variable guide.
 * Launched as singleTask (see the manifest) so a `,ns` typed in another app reaches the one running
 * instance through [onNewIntent] instead of stacking copies.
 */
class MainActivity : ComponentActivity() {

    private val draft = mutableStateOf<Draft?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AssistantStore.init(applicationContext)
        receiveDraft(intent, restored = savedInstanceState != null)
        setContent { PromptDroidTheme { App(draft.value) { draft.value = null } } }
    }

    override fun onDestroy() {
        // Destroyed in the background, the editor comes back from saved state, so it stays open for
        // `,ns`; only a finishing activity (the task closed) closes it.
        PendingDrafts.editorOpen = DraftRules.editorOpenAfterDestroy(PendingDrafts.editorOpen, isFinishing)
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receiveDraft(intent, restored = false)
    }

    private fun receiveDraft(intent: Intent?, restored: Boolean) {
        if (!DraftRules.mayTake(restoredFromSavedState = restored)) return
        // Only an id travels in the intent: the text is taken from the in-process store, so another
        // app starting this exported activity can't hand the editor a template of its own.
        PendingDrafts.take(intent?.getStringExtra(EXTRA_DRAFT_ID))?.let { draft.value = Draft(it) }
        intent?.removeExtra(EXTRA_DRAFT_ID)
    }

    companion object {
        /** Set by the expander service's `,ns` action: the id of a draft waiting in [PendingDrafts]. */
        const val EXTRA_DRAFT_ID = "io.github.jcrump97.promptdroid.DRAFT_ID"
    }
}

/** Which screen is showing. A string so it survives rotation via rememberSaveable. */
private const val LIST = "list"
private const val SETTINGS = "settings"
private const val HELP = "help"
private const val ASSISTANT = "assistant"
private const val EDIT = "edit:"
private const val FOLDER = "folder:"

@Composable
private fun App(draft: Draft?, onDraftConsumed: () -> Unit) {
    var screen by rememberSaveable { mutableStateOf(LIST) }
    BackHandler(enabled = screen != LIST) { screen = if (screen == ASSISTANT || screen.startsWith(FOLDER)) SETTINGS else LIST }
    val toList = { screen = LIST }

    // Not saveable: the editor keeps the text in its own saved state from its first composition, so
    // saving it here too would put a draft of up to 100,000 characters in the saved state twice.
    var prefill by remember { mutableStateOf<String?>(null) }
    // The service refuses `,ns` while the screen is the editor, so it never strips the keyword for a
    // draft the editor would drop. Set from the screen, which is saved, so an editor restored after
    // Android destroyed the activity in the background counts as open again too.
    SideEffect { PendingDrafts.editorOpen = screen.startsWith(EDIT) }

    // A `,ns` action opens a new snippet around the incoming template. One that still arrives while
    // the editor has the screen (the service checked just before the editor opened) is dropped, since
    // the editor holds the user's unsaved work. Either way the draft is used up, so a dropped one
    // doesn't linger as the current draft.
    LaunchedEffect(draft) {
        if (draft == null) return@LaunchedEffect
        onDraftConsumed()
        if (!screen.startsWith(EDIT)) {
            prefill = draft.template
            screen = EDIT
        }
    }

    when {
        screen == LIST -> SnippetListScreen(
            onOpen = { screen = EDIT + it },
            onNew = { screen = EDIT },
            onSettings = { screen = SETTINGS },
            onHelp = { screen = HELP },
        )
        screen.startsWith(EDIT) -> SnippetEditorScreen(
            snippetId = screen.removePrefix(EDIT).ifEmpty { null },
            prefillTemplate = prefill,
            onClose = {
                prefill = null
                toList()
            },
        )
        screen == SETTINGS -> SettingsScreen(
            onBack = toList,
            onAssistant = { screen = ASSISTANT },
            onFolder = { screen = FOLDER + it },
        )
        screen.startsWith(FOLDER) -> FolderSettingsScreen(
            folderId = screen.removePrefix(FOLDER),
            onBack = { screen = SETTINGS },
        )
        screen == ASSISTANT -> AssistantSettingsScreen(onBack = { screen = SETTINGS })
        else -> HelpScreen(onBack = toList)
    }
}
