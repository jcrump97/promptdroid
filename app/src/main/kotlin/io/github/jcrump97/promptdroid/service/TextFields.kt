package io.github.jcrump97.promptdroid.service

import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** Small helpers for reading text fields through accessibility. */
object TextFields {
    /** The field's real text, or "" when it only shows its hint. */
    fun textOf(node: AccessibilityNodeInfo): CharSequence {
        val text = node.text ?: return ""
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && node.isShowingHintText) return ""
        return text
    }

    /** A field Typing Hero may act on: editable and not a password. */
    fun isTypingTarget(node: AccessibilityNodeInfo?): Boolean =
        node != null && node.isEditable && !node.isPassword

    /**
     * Where the cursor is after the change that raised [event]. The event's own range is the most
     * reliable; some apps update the selection only after the event is sent.
     */
    fun cursorAfter(event: AccessibilityEvent, node: AccessibilityNodeInfo, text: CharSequence): Int {
        val fromEvent = if (event.fromIndex >= 0 && event.addedCount > 0) event.fromIndex + event.addedCount else -1
        val fromNode = node.textSelectionEnd
        val cursor = when {
            fromEvent in 0..text.length -> fromEvent
            fromNode in 0..text.length -> fromNode
            else -> text.length
        }
        return cursor.coerceIn(0, text.length)
    }

    fun selectionEnd(node: AccessibilityNodeInfo, text: CharSequence): Int {
        val sel = node.textSelectionEnd
        return if (sel in 0..text.length) sel else text.length
    }
}
