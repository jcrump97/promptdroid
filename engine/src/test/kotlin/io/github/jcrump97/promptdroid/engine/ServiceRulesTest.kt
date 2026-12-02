package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceRulesTest {
    @Test fun aLongStayInTheContactPickerDropsTheExpansion() {
        val opened = 1_000L
        assertFalse(ServiceRules.pickerAbandoned(picking = true, openedAt = opened, now = opened + ServiceRules.PICKER_TIMEOUT_MS))
        assertTrue(ServiceRules.pickerAbandoned(picking = true, openedAt = opened, now = opened + ServiceRules.PICKER_TIMEOUT_MS + 1))
        assertFalse(ServiceRules.pickerAbandoned(picking = false, openedAt = opened, now = opened + 10 * ServiceRules.PICKER_TIMEOUT_MS))
    }

    @Test fun typingNeedsTheFocusedFieldOfTheFocusedWindowAndAKeyboard() {
        fun typing(
            fieldFocused: Boolean = true,
            windowFocused: Boolean? = true,
            fieldWindowId: Int = 7,
            focusedWindowId: Int? = 7,
            keyboardShowing: Boolean = true,
            hardKeyboard: Boolean = false,
        ) = ServiceRules.isTyping(fieldFocused, { windowFocused }, fieldWindowId, { focusedWindowId }, { keyboardShowing }, hardKeyboard)
        assertTrue(typing())
        assertFalse(typing(fieldFocused = false))
        assertFalse(typing(windowFocused = false))
        // The field's window can't be read: fall back to the id of the window with input focus.
        assertTrue(typing(windowFocused = null))
        assertFalse(typing(windowFocused = null, focusedWindowId = 3))
        assertFalse(typing(windowFocused = null, focusedWindowId = null))
        assertFalse(typing(keyboardShowing = false))
        assertTrue(typing(keyboardShowing = false, hardKeyboard = true))
    }

    @Test fun windowsAreOnlyLookedUpWhenNeeded() {
        var lookups = 0
        fun <T> counted(value: T): () -> T = { lookups++; value }
        // An unfocused field: nothing else is asked.
        assertFalse(ServiceRules.isTyping(false, counted(true), 7, counted(7), counted(true), false))
        assertEquals(0, lookups)
        // The field's window is known: the window list isn't needed for it.
        assertTrue(ServiceRules.isTyping(true, counted(true), 7, counted(7), counted(true), false))
        assertEquals(2, lookups)
        // A hardware keyboard: the keyboard window isn't looked for.
        lookups = 0
        assertTrue(ServiceRules.isTyping(true, counted(true), 7, counted(7), counted(false), true))
        assertEquals(1, lookups)
        // Another window's scroll never asks its app about the view.
        lookups = 0
        assertFalse(ServiceRules.scrollHidesSuggestions(true, 4, 9, counted(false)))
        assertFalse(ServiceRules.scrollHidesSuggestions(false, 4, 4, counted(false)))
        assertEquals(0, lookups)
    }

    @Test fun onlyAScrollInTheFieldsWindowHidesSuggestions() {
        assertTrue(ServiceRules.scrollHidesSuggestions(showing = true, anchorWindowId = 4, eventWindowId = 4, sourceEditable = { false }))
        assertTrue(ServiceRules.scrollHidesSuggestions(showing = true, anchorWindowId = 4, eventWindowId = 4, sourceEditable = { null }))
        assertFalse(ServiceRules.scrollHidesSuggestions(showing = true, anchorWindowId = 4, eventWindowId = 4, sourceEditable = { true }))
        assertFalse(ServiceRules.scrollHidesSuggestions(showing = true, anchorWindowId = 4, eventWindowId = 9, sourceEditable = { false }))
        assertFalse(ServiceRules.scrollHidesSuggestions(showing = false, anchorWindowId = 4, eventWindowId = 4, sourceEditable = { false }))
    }

    @Test fun afterAPasteTheClipboardIsPutBackOrCleared() {
        assertEquals(ServiceRules.AfterPaste.PUT_BACK, ServiceRules.afterPaste(hadPrevious = true, sdk = 34))
        assertEquals(ServiceRules.AfterPaste.CLEAR, ServiceRules.afterPaste(hadPrevious = false, sdk = 28))
        // Android 8 can't clear the clipboard.
        assertEquals(ServiceRules.AfterPaste.LEAVE, ServiceRules.afterPaste(hadPrevious = false, sdk = 27))
    }
}
