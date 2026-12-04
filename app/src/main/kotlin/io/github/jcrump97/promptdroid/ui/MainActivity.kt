package io.github.jcrump97.promptdroid.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import io.github.jcrump97.promptdroid.assistant.AssistantSettingsScreen
import io.github.jcrump97.promptdroid.assistant.AssistantStore
import io.github.jcrump97.promptdroid.ui.theme.PromptDroidTheme

/** The app: snippet list, editor, settings, the snippet assistant's settings and the variable guide. */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AssistantStore.init(applicationContext)
        setContent { PromptDroidTheme { App() } }
    }
}

/** Which screen is showing. A string so it survives rotation via rememberSaveable. */
private const val LIST = "list"
private const val SETTINGS = "settings"
private const val HELP = "help"
private const val ASSISTANT = "assistant"
private const val EDIT = "edit:"

@Composable
private fun App() {
    var screen by rememberSaveable { mutableStateOf(LIST) }
    BackHandler(enabled = screen != LIST) { screen = if (screen == ASSISTANT) SETTINGS else LIST }
    val toList = { screen = LIST }

    when {
        screen == LIST -> SnippetListScreen(
            onOpen = { screen = EDIT + it },
            onNew = { screen = EDIT },
            onSettings = { screen = SETTINGS },
            onHelp = { screen = HELP },
        )
        screen.startsWith(EDIT) -> SnippetEditorScreen(
            snippetId = screen.removePrefix(EDIT).ifEmpty { null },
            onClose = toList,
        )
        screen == SETTINGS -> SettingsScreen(onBack = toList, onAssistant = { screen = ASSISTANT })
        screen == ASSISTANT -> AssistantSettingsScreen(onBack = { screen = SETTINGS })
        else -> HelpScreen(onBack = toList)
    }
}
