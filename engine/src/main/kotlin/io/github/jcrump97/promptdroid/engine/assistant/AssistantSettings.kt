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

    /** The assistant, ready to draft; fails unless [readiness] is [Readiness.READY]. */
    fun assistant(settings: AssistantSettings, apiKey: String?): SnippetAssistant {
        val ready = readiness(settings)
        check(ready == Readiness.READY) { "The assistant isn't ready: $ready" }
        val endpoint = (EndpointPolicy.check(settings.baseUrl) as EndpointCheck.Ok).endpoint
        return SnippetAssistant(OpenAiClient(endpoint, apiKey), settings)
    }
}
