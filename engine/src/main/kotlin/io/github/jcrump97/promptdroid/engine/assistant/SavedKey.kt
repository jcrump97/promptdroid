package io.github.jcrump97.promptdroid.engine.assistant

import java.security.InvalidKeyException
import java.security.UnrecoverableKeyException
import javax.crypto.BadPaddingException

/** How the app treats a saved API key it can't read (documentation/ASSISTANT.md §6). */
object SavedKey {
    /**
     * True when the saved key can never be read again, so it should be dropped and asked for: the Keystore key is
     * gone or invalidated, or the stored data doesn't decrypt or decode. Anything else (a busy or failing
     * Keystore) may pass, so the saved key is kept.
     */
    fun isLost(e: Throwable): Boolean =
        e is BadPaddingException || // includes AEADBadTagException: wrong key or changed data
            e is InvalidKeyException || // includes Android's KeyPermanentlyInvalidatedException
            e is UnrecoverableKeyException ||
            e is IllegalArgumentException // the stored text isn't Base64

    const val UNREADABLE = "Couldn't read the saved API key just now, so nothing was sent. Try again."

    /**
     * What reading the saved key ends in when it throws [e]: null when the key is lost (drop it and go on as if
     * none were saved), otherwise an error to stop the request with, so it never goes out without the key and
     * comes back as a misleading "key refused". The message never repeats [e].
     */
    fun readFailure(e: Throwable): AssistantException? =
        if (isLost(e)) null else AssistantException(AssistantException.Kind.BAD_KEY, UNREADABLE)
}
