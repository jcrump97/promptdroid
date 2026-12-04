package io.github.jcrump97.promptdroid.engine.assistant

import kotlinx.serialization.Serializable

/**
 * The assistant's settings. Kept apart from the snippet library, so backups and CSV exports never carry them;
 * the API key is stored separately again, encrypted (documentation/ASSISTANT.md §6).
 *
 * @property consentVersion the disclosure the user agreed to; anything but [CONSENT_VERSION] means ask again.
 * @property systemPrompt the user's own prompt, or null for [AssistantPrompt.DEFAULT_SYSTEM_PROMPT].
 */
@Serializable
data class AssistantSettings(
    val enabled: Boolean = false,
    val consentVersion: Int = 0,
    val baseUrl: String = "",
    val model: String = "",
    val systemPrompt: String? = null,
) {
    val effectivePrompt: String get() = systemPrompt?.takeIf { it.isNotBlank() } ?: AssistantPrompt.DEFAULT_SYSTEM_PROMPT

    /** The user agreed to the current disclosure: the assistant turns on. */
    fun agreed(): AssistantSettings = copy(enabled = true, consentVersion = CONSENT_VERSION)

    /** Turning it off withdraws consent, so turning it on again shows the disclosure again. */
    fun turnedOff(): AssistantSettings = copy(enabled = false, consentVersion = 0)

    companion object {
        /** Raise this whenever what is sent, or to whom, changes, so every user is asked again. */
        const val CONSENT_VERSION = 1
    }
}

enum class Readiness { OFF, NEEDS_CONSENT, NEEDS_ENDPOINT, NEEDS_MODEL, READY }

/**
 * The only way to get a client. Nothing reaches the network unless the user turned the assistant on and agreed
 * to the current disclosure; drafting also needs a usable address and a model.
 */
object AssistantGate {
    fun readiness(settings: AssistantSettings): Readiness = when {
        !settings.enabled -> Readiness.OFF
        settings.consentVersion != AssistantSettings.CONSENT_VERSION -> Readiness.NEEDS_CONSENT
        EndpointPolicy.check(settings.baseUrl) !is EndpointCheck.Ok -> Readiness.NEEDS_ENDPOINT
        settings.model.isBlank() -> Readiness.NEEDS_MODEL
        else -> Readiness.READY
    }

    fun consented(settings: AssistantSettings): Boolean =
        settings.enabled && settings.consentVersion == AssistantSettings.CONSENT_VERSION

    /** A client for fetching the model list while setting up, at the address being typed. */
    fun setupClient(settings: AssistantSettings, typedUrl: String, apiKey: String?): OpenAiClient {
        check(consented(settings)) { "The assistant is off or not agreed to" }
        val ok = EndpointPolicy.check(typedUrl) as? EndpointCheck.Ok
            ?: throw IllegalArgumentException((EndpointPolicy.check(typedUrl) as EndpointCheck.Invalid).reason)
        return OpenAiClient(ok.endpoint, apiKey)
    }

    /**
     * A saved API key is sent only to the address it was saved with. Any other address, including one being
     * typed in Settings, needs the key typed again, so a key can't be sent to a server it wasn't meant for.
     */
    fun keyFollows(savedUrl: String, typedUrl: String): Boolean {
        val saved = EndpointPolicy.check(savedUrl) as? EndpointCheck.Ok ?: return false
        val typed = EndpointPolicy.check(typedUrl) as? EndpointCheck.Ok ?: return false
        return saved.endpoint == typed.endpoint
    }

    /** The assistant, ready to draft; fails unless [readiness] is [Readiness.READY]. */
    fun assistant(settings: AssistantSettings, apiKey: String?): SnippetAssistant = assistant(settings) { apiKey }

    /**
     * As above, but [apiKey] is read only when a request is sent, off the caller's thread. Making it is quick, so
     * a caller can hold it (and [SnippetAssistant.cancel] it) before anything slow starts; once cancelled it
     * neither reads the key nor sends anything.
     */
    fun assistant(settings: AssistantSettings, apiKey: () -> String?): SnippetAssistant {
        val ready = readiness(settings)
        check(ready == Readiness.READY) { "The assistant isn't ready: $ready" }
        val endpoint = (EndpointPolicy.check(settings.baseUrl) as EndpointCheck.Ok).endpoint
        return SnippetAssistant(OpenAiClient(endpoint, apiKey), settings)
    }
}

/** What Save in the assistant's settings does with the fields as typed. */
object SettingsSave {
    const val KEY_NEEDS_ADDRESS = "Enter the server address too: an API key is saved for one address and sent only there."

    sealed interface Outcome {
        /** Store [settings]; drop the saved API key when [dropKey], unless a new one was typed. */
        data class Saved(val settings: AssistantSettings, val dropKey: Boolean) : Outcome

        data class Refused(val reason: String) : Outcome
    }

    /**
     * An empty address saves as empty, so the model and the system prompt can be saved before there is a server.
     * Any other address must pass [EndpointPolicy] and is stored normalised. A prompt equal to the default is
     * stored as no prompt, so a later default reaches the user. The saved key stays only with its own address,
     * and a newly typed key needs an address to belong to.
     */
    fun apply(
        current: AssistantSettings,
        typedUrl: String,
        model: String,
        prompt: String,
        removeKey: Boolean,
        typedKey: String = "",
    ): Outcome {
        val url = typedUrl.trim()
        val base = if (url.isEmpty()) {
            if (typedKey.isNotBlank()) return Outcome.Refused(KEY_NEEDS_ADDRESS)
            ""
        } else {
            when (val check = EndpointPolicy.check(url)) {
                is EndpointCheck.Ok -> check.endpoint.baseUrl
                is EndpointCheck.Invalid -> return Outcome.Refused(check.reason)
            }
        }
        val newPrompt = prompt.takeIf { it.isNotBlank() && it.trim() != AssistantPrompt.DEFAULT_SYSTEM_PROMPT }
        val dropKey = removeKey || !AssistantGate.keyFollows(current.baseUrl, base)
        return Outcome.Saved(current.copy(baseUrl = base, model = model.trim(), systemPrompt = newPrompt), dropKey)
    }
}
