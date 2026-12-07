package io.github.jcrump97.promptdroid.engine

/** The rules for handing a `,ns` draft from the expander service to the app's editor. */
object DraftRules {
    /**
     * Whether an intent reaching `MainActivity` may hand over a draft. A recreate inside an old task
     * (restored from saved state) carries the task's root intent again, and that intent's draft was
     * already used when it first arrived, so only a new launch or `onNewIntent` may take one.
     */
    fun mayTake(restoredFromSavedState: Boolean): Boolean = !restoredFromSavedState

    /**
     * Whether the editor still counts as open once `MainActivity` is destroyed. Android can destroy it
     * in the background while the expander service keeps the process alive; the editor then comes
     * back from saved state, so `,ns` must still be refused. Only a finishing activity closes it.
     */
    fun editorOpenAfterDestroy(wasOpen: Boolean, finishing: Boolean): Boolean = wasOpen && !finishing
}

/**
 * Holds a `,ns` draft inside the app's process until the editor takes it, so the text never travels
 * in an intent: another app can start the exported `MainActivity`, but it can't put a draft here, and
 * an id is all the intent carries. Only the newest draft is kept, and each is taken once.
 */
open class DraftStore {
    private var entry: Pair<String, String>? = null

    /** True while the app's screen is the snippet editor, even destroyed in the background; `,ns` is refused then. */
    @Volatile
    var editorOpen: Boolean = false

    /** Keeps [template] under a new random id, replacing any draft not yet taken, and returns the id. */
    @Synchronized
    fun put(template: String): String {
        val id = java.util.UUID.randomUUID().toString()
        entry = id to template
        return id
    }

    /** The draft kept under [id], removed as it is returned; null for any other id or a second take. */
    @Synchronized
    fun take(id: String?): String? {
        val e = entry ?: return null
        if (id == null || e.first != id) return null
        entry = null
        return e.second
    }
}

/**
 * A snippet template handed over by the `,ns` action. Not a data class: each arrival is its own
 * instance and equals only itself, so the same text typed again after a draft was dropped still
 * counts as a new arrival and opens the editor.
 */
class Draft(val template: String)
