package io.github.jcrump97.promptdroid.engine

/** The rules for handing a `,ns` draft from the expander service to the app's editor. */
object DraftRules {
    /**
     * Whether an intent reaching `MainActivity` may hand over a draft. A recreate inside an old task
     * (restored from saved state) carries the task's root intent again, and that intent's draft was
     * already used when it first arrived, so only a new launch or `onNewIntent` may take one.
     */
    fun mayTake(restoredFromSavedState: Boolean): Boolean = !restoredFromSavedState
}
