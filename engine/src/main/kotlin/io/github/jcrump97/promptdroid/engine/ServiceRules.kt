package io.github.jcrump97.promptdroid.engine

/** The service's and dialog's yes/no decisions, kept free of Android so they can be tested. */
object ServiceRules {
    /** Coming back to the dialog later than this after the contact picker opened drops the expansion. */
    const val PICKER_TIMEOUT_MS = 5 * 60 * 1000L

    /** Back from the contact picker after the user left it a long time: the field they typed in is gone. */
    fun pickerAbandoned(picking: Boolean, openedAt: Long, now: Long): Boolean =
        picking && now - openedAt > PICKER_TIMEOUT_MS

    /**
     * Whether a text change is the user typing: the focused field, in the window that has input focus
     * ([windowFocused], or when the field's window can't be read, its id against [focusedWindowId]), with
     * a hardware keyboard connected or an on-screen keyboard showing. The lookups are functions because
     * each one asks the system; they are called only when the answer still depends on them, in that order.
     */
    fun isTyping(
        fieldFocused: Boolean,
        windowFocused: () -> Boolean?,
        fieldWindowId: Int,
        focusedWindowId: () -> Int?,
        keyboardShowing: () -> Boolean,
        hardKeyboard: Boolean,
    ): Boolean {
        if (!fieldFocused) return false
        val inFocusedWindow = windowFocused() ?: (focusedWindowId()?.let { it == fieldWindowId } ?: false)
        return inFocusedWindow && (hardKeyboard || keyboardShowing())
    }

    /**
     * Whether a scroll event moves the field the suggestion row is placed by: a page or list scrolling in
     * the field's own window. A field scrolling its own text, or another window scrolling, doesn't.
     * [sourceEditable] asks the scrolling app, so it is called only for a scroll in the field's window.
     */
    fun scrollHidesSuggestions(showing: Boolean, anchorWindowId: Int, eventWindowId: Int, sourceEditable: () -> Boolean?): Boolean =
        showing && eventWindowId == anchorWindowId && sourceEditable() != true

    enum class AfterPaste { PUT_BACK, CLEAR, LEAVE }

    /** What the paste fallback does with the clipboard: put back what was there, else clear it (Android 9+). */
    fun afterPaste(hadPrevious: Boolean, sdk: Int): AfterPaste = when {
        hadPrevious -> AfterPaste.PUT_BACK
        sdk >= 28 -> AfterPaste.CLEAR
        else -> AfterPaste.LEAVE
    }
}
