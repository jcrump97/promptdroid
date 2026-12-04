package io.github.jcrump97.promptdroid.assistant

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jcrump97.promptdroid.engine.assistant.ApiKeyRule
import io.github.jcrump97.promptdroid.engine.assistant.AssistantException
import io.github.jcrump97.promptdroid.engine.assistant.AssistantGate
import io.github.jcrump97.promptdroid.engine.assistant.AssistantPrompt
import io.github.jcrump97.promptdroid.engine.assistant.AssistantSettings
import io.github.jcrump97.promptdroid.engine.assistant.EndpointCheck
import io.github.jcrump97.promptdroid.engine.assistant.EndpointPolicy
import io.github.jcrump97.promptdroid.engine.assistant.Readiness
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One line for Settings: whether the assistant is on, and what it still needs. */
fun assistantSummary(settings: AssistantSettings): String = when (AssistantGate.readiness(settings)) {
    Readiness.OFF, Readiness.NEEDS_CONSENT -> "Off. Drafts and edits snippets with a model on a server you choose."
    Readiness.NEEDS_ENDPOINT -> "On. Enter the server address."
    Readiness.NEEDS_MODEL -> "On. Pick a model."
    Readiness.READY -> "On: ${settings.model}"
}

/**
 * The assistant's settings: the on switch (behind the disclosure), the server address, the API key, the model
 * picked from the server's list, and the system prompt with its restorable default. Edits apply on Save.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantSettingsScreen(onBack: () -> Unit) {
    val settings by AssistantStore.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var showConsent by rememberSaveable { mutableStateOf(false) }

    if (showConsent) {
        BackHandler { showConsent = false }
        AssistantConsentScreen(
            onAgree = {
                AssistantStore.update { it.agreed() }
                showConsent = false
            },
            onDecline = { showConsent = false },
        )
        return
    }

    val consented = AssistantGate.consented(settings)
    var url by rememberSaveable(settings.baseUrl) { mutableStateOf(settings.baseUrl) }
    var model by rememberSaveable(settings.model) { mutableStateOf(settings.model) }
    var prompt by rememberSaveable(settings.systemPrompt) { mutableStateOf(settings.effectivePrompt) }
    // The key is never put in saved state, so it can't outlive this screen.
    var typedKey by remember { mutableStateOf("") }
    var removeKey by remember { mutableStateOf(false) }
    var hasKey by remember { mutableStateOf(AssistantStore.hasApiKey()) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var fetching by remember { mutableStateOf(false) }
    var fetchError by remember { mutableStateOf<String?>(null) }
    var pickModel by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }

    val check = EndpointPolicy.check(url)
    val keyProblem = typedKey.takeIf { it.isNotBlank() }?.let(ApiKeyRule::problem)
    val keyKept = hasKey && !removeKey && AssistantGate.keyFollows(settings.baseUrl, url)
    val dirty = url != settings.baseUrl || model != settings.model || prompt != settings.effectivePrompt ||
        typedKey.isNotEmpty() || removeKey

    fun say(message: String) = scope.launch { snackbar.showSnackbar(message) }

    fun fetchModels() {
        val typedUrl = url
        val key = typedKey
        val useSaved = keyKept
        val current = settings
        if (keyProblem != null) {
            fetchError = keyProblem
            return
        }
        fetching = true
        fetchError = null
        scope.launch {
            try {
                val list = withContext(Dispatchers.IO) {
                    val apiKey = key.trim().ifEmpty { null } ?: if (useSaved) AssistantStore.apiKey() else null
                    AssistantGate.setupClient(current, typedUrl, apiKey).listModels()
                }
                models = list
                if (list.isEmpty()) {
                    fetchError = "The server lists no models. Load one on the server, or type its id below."
                } else {
                    pickModel = true
                }
            } catch (e: AssistantException) {
                fetchError = e.message
            } catch (e: IllegalArgumentException) {
                fetchError = e.message
            } catch (e: IllegalStateException) {
                fetchError = "Turn the assistant on first."
            } finally {
                fetching = false
            }
        }
    }

    fun save() {
        val ok = check as? EndpointCheck.Ok
        if (ok == null) {
            say((check as EndpointCheck.Invalid).reason)
            return
        }
        if (keyProblem != null) {
            say(keyProblem)
            return
        }
        val base = ok.endpoint.baseUrl
        val newKey = typedKey
        val dropKey = removeKey || !AssistantGate.keyFollows(settings.baseUrl, base)
        val newPrompt = prompt.takeIf { it.isNotBlank() && it.trim() != AssistantPrompt.DEFAULT_SYSTEM_PROMPT }
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    when {
                        newKey.isNotBlank() -> AssistantStore.setApiKey(newKey)
                        dropKey -> AssistantStore.clearApiKey()
                    }
                }
            } catch (e: Exception) {
                say("Couldn't save the API key: ${e.javaClass.simpleName}. Nothing was changed.")
                return@launch
            }
            AssistantStore.update { it.copy(baseUrl = base, model = model.trim(), systemPrompt = newPrompt) }
            url = base
            model = model.trim()
            prompt = newPrompt ?: AssistantPrompt.DEFAULT_SYSTEM_PROMPT
            typedKey = ""
            removeKey = false
            hasKey = AssistantStore.hasApiKey()
            say("Saved")
        }
    }

    fun leave() {
        if (consented && dirty) confirmDiscard = true else onBack()
    }
    BackHandler { leave() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Snippet assistant") },
                navigationIcon = {
                    IconButton(onClick = ::leave) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = { if (consented) TextButton(onClick = ::save) { Text("Save") } },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().clickable { if (consented) AssistantStore.update { it.turnedOff() } else showConsent = true },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Use the snippet assistant", Modifier.weight(1f))
                Switch(
                    checked = consented,
                    onCheckedChange = { on -> if (on) showConsent = true else AssistantStore.update { it.turnedOff() } },
                )
            }
            Text(assistantSummary(settings), style = MaterialTheme.typography.bodySmall)
            if (consented) {

                HorizontalDivider()
                Text("Server", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it.trim() },
                    label = { Text("Base URL") },
                    placeholder = { Text("http://192.168.1.50:1234/v1") },
                    supportingText = {
                        Text(
                            when (check) {
                                is EndpointCheck.Invalid -> if (url.isEmpty()) "An OpenAI-compatible address. LM Studio shows it under Developer." else check.reason
                                is EndpointCheck.Ok -> check.warning ?: "Uses ${check.endpoint.baseUrl}"
                            },
                        )
                    },
                    isError = url.isNotEmpty() && check is EndpointCheck.Invalid,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = typedKey,
                    onValueChange = { typedKey = it },
                    label = { Text("API key (optional)") },
                    supportingText = {
                        Text(
                            when {
                                keyProblem != null -> keyProblem
                            typedKey.isNotEmpty() -> "Saved encrypted on this phone when you tap Save."
                                keyKept -> "A key is saved for this address."
                                hasKey && !removeKey -> "Changing the address removes the saved key. Type it again to keep using one."
                                else -> "Local servers like LM Studio usually need none."
                            },
                        )
                    },
                    isError = keyProblem != null,
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (hasKey && !removeKey) TextButton(onClick = { removeKey = true; typedKey = "" }) { Text("Remove the saved key") }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(enabled = !fetching && check is EndpointCheck.Ok, onClick = ::fetchModels) { Text("Fetch models") }
                    if (fetching) CircularProgressIndicator(Modifier.size(24.dp))
                }
                fetchError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                Box {
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it.trim() },
                        label = { Text("Model") },
                        supportingText = { Text("Fetch models to pick one, or type its id.") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                        trailingIcon = {
                            if (models.isNotEmpty()) IconButton(onClick = { pickModel = true }) {
                                Icon(Icons.Default.ArrowDropDown, contentDescription = "Pick a model")
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    DropdownMenu(expanded = pickModel && models.isNotEmpty(), onDismissRequest = { pickModel = false }) {
                        models.forEach { id ->
                            DropdownMenuItem(text = { Text(id) }, onClick = { model = id; pickModel = false })
                        }
                    }
                }

                HorizontalDivider()
                Text("System prompt", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                OutlinedTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    supportingText = { Text("The reply format and the variable guide are always added after it.") },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    minLines = 6,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    enabled = prompt != AssistantPrompt.DEFAULT_SYSTEM_PROMPT,
                    onClick = { prompt = AssistantPrompt.DEFAULT_SYSTEM_PROMPT },
                ) { Text("Restore the default prompt") }
            }
        }
    }

    if (confirmDiscard) AlertDialog(
        onDismissRequest = { confirmDiscard = false },
        title = { Text("Discard changes?") },
        confirmButton = { TextButton(onClick = onBack) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("Keep editing") } },
    )
}
