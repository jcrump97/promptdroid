package io.github.jcrump97.promptdroid.service

import android.accessibilityservice.AccessibilityButtonController
import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import io.github.jcrump97.promptdroid.data.LibraryRepository
import io.github.jcrump97.promptdroid.engine.Actions
import io.github.jcrump97.promptdroid.engine.ActionKind
import io.github.jcrump97.promptdroid.engine.ActionMatch
import io.github.jcrump97.promptdroid.engine.CaseStyle
import io.github.jcrump97.promptdroid.engine.ExpansionPlan
import io.github.jcrump97.promptdroid.engine.InsertRange
import io.github.jcrump97.promptdroid.engine.KeywordIndex
import io.github.jcrump97.promptdroid.engine.LibraryOps
import io.github.jcrump97.promptdroid.engine.NewSnippetPlan
import io.github.jcrump97.promptdroid.engine.NewSnippetRefusal
import io.github.jcrump97.promptdroid.engine.RenderEnv
import io.github.jcrump97.promptdroid.engine.RenderResult
import io.github.jcrump97.promptdroid.engine.Renderer
import io.github.jcrump97.promptdroid.engine.ServiceRules
import io.github.jcrump97.promptdroid.engine.Snippet
import io.github.jcrump97.promptdroid.ui.ExpandActivity
import io.github.jcrump97.promptdroid.ui.MainActivity
import io.github.jcrump97.promptdroid.ui.QuickAccessActivity
import io.github.jcrump97.promptdroid.ui.SnippetCopy

/**
 * Watches text fields in other apps and replaces a typed keyword with its snippet.
 *
 * Silent snippets are inserted straight away. A snippet that needs the user (a template pick,
 * fill-in fields, a contact) or the clipboard (which Android only lets a focused app read) goes
 * through [ExpandActivity], which calls [complete] when done.
 */
class ExpanderService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var overlay: SuggestionOverlay

    /** The text we last wrote, so the change event it raises is not matched again. */
    private var suppressText: String? = null

    private var buttonCallback: AccessibilityButtonController.AccessibilityButtonCallback? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        overlay = SuggestionOverlay(this)
        val callback = object : AccessibilityButtonController.AccessibilityButtonCallback() {
            override fun onClicked(controller: AccessibilityButtonController) = openQuickAccess()
        }
        accessibilityButtonController.registerAccessibilityButtonCallback(callback)
        buttonCallback = callback
    }

    override fun onDestroy() {
        buttonCallback?.let { accessibilityButtonController.unregisterAccessibilityButtonCallback(it) }
        if (::overlay.isInitialized) overlay.hide()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {
        if (::overlay.isInitialized) overlay.hide()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.packageName?.toString() == packageName) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> onTextChanged(event)
            // The suggestion row is placed once, from the field's position, so anything that moves the
            // field (focus, a new screen, scrolling) takes it away rather than leave it floating.
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> overlay.hide()
            // Only a page or list scrolling in the field's own window moves the field. A text field
            // scrolls its own text as it grows, and other windows (the keyboard's suggestion strip, the
            // other side of a split screen) scroll without moving it.
            AccessibilityEvent.TYPE_VIEW_SCROLLED ->
                if (ServiceRules.scrollHidesSuggestions(overlay.isShowing, overlay.anchorWindowId, event.windowId) {
                        event.source?.isEditable
                    }
                ) {
                    overlay.hide()
                }
        }
    }

    private fun onTextChanged(event: AccessibilityEvent) {
        val lib = LibraryRepository.library.value
        if (!lib.settings.expansionEnabled) {
            overlay.hide()
            return
        }
        val node = event.source ?: return
        // Only the field the user is typing in, with the keyboard up: an app setting text in a
        // field on its own, in the background, in another split-screen or overlay window, or
        // without a keyboard, never triggers an expansion.
        if (!TextFields.isTypingTarget(node) || !isTyping(node)) {
            overlay.hide()
            return
        }
        val text = TextFields.textOf(node)
        if (suppressText != null && text.toString() == suppressText) {
            suppressText = null
            return
        }
        suppressText = null

        // A typed action keyword runs the action, on the space typed after it, instead of expanding.
        // Until that space comes, the keyword index lets no snippet expand where the action keyword
        // ends (so `ns` or `s` can't fire inside `,ns`), and no snippet may be keyed `,ns` itself.
        if (event.addedCount in 1..KeywordIndex.MAX_ADDED && event.fromIndex >= 0) {
            val action = Actions.match(text, event.fromIndex + event.addedCount)
            if (action != null) {
                overlay.hide()
                runAction(action, node, text)
                return
            }
        }

        val index = LibraryRepository.index()
        if (index.isEmpty) return
        val pkg = event.packageName?.toString()

        val match = index.matchTyped(text, event.fromIndex, event.addedCount)
        if (match != null) {
            overlay.hide()
            start(Target(node, match.start, match.end, match.typed, pkg), match.snippet, match.caseStyle)
            return
        }

        if (!lib.settings.suggestionsEnabled || event.addedCount <= 0) {
            overlay.hide()
            return
        }
        val cursor = TextFields.cursorAfter(event, node, text)
        val suggestions = index.suggest(text, cursor, lib.settings.suggestionMinChars)
        if (suggestions.isEmpty()) {
            overlay.hide()
        } else {
            overlay.show(node, suggestions, lib.settings.suggestionPosition, lib.settings.suggestionGapDp) { s ->
                overlay.hide()
                val typed = text.subSequence(s.start, cursor).toString()
                start(Target(node, s.start, cursor, typed, pkg), s.snippet, CaseStyle.AS_IS)
            }
        }
    }

    /**
     * Whether [node] is where the user is typing (see [ServiceRules.isTyping]). The window with input
     * focus, not the active window: with TalkBack on, that follows the finger onto the keyboard. A
     * hardware keyboard counts too, since Android usually hides the on-screen one then. The window list
     * is read at most once, and only when the field's own window doesn't settle it.
     */
    private fun isTyping(node: AccessibilityNodeInfo): Boolean =
        try {
            val windowList by lazy(LazyThreadSafetyMode.NONE) {
                try {
                    windows
                } catch (_: RuntimeException) {
                    emptyList()
                }
            }
            ServiceRules.isTyping(
                fieldFocused = node.isFocused,
                windowFocused = { node.window?.isFocused },
                fieldWindowId = node.windowId,
                focusedWindowId = { windowList.firstOrNull { it.isFocused }?.id },
                keyboardShowing = { windowList.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD } },
                hardKeyboard = resources.configuration.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO,
            )
        } catch (_: RuntimeException) {
            false
        }

    /** Runs the action whose keyword was just typed into [node]. */
    private fun runAction(action: ActionMatch, node: AccessibilityNodeInfo, text: CharSequence) {
        when (action.action.kind) {
            ActionKind.NEW_SNIPPET -> {
                val plan = when (val result = Actions.planNewSnippet(text, action, PendingDrafts.editorOpen)) {
                    is NewSnippetPlan -> result
                    NewSnippetRefusal.NO_TEXT -> {
                        toast("Type some text, then ,ns with a space before and after it, to save it as a snippet")
                        return
                    }
                    NewSnippetRefusal.TOO_LONG -> {
                        toast("That's too much text for one snippet, so ,ns was left in the field")
                        return
                    }
                    NewSnippetRefusal.EDITOR_OPEN -> {
                        toast("Open PromptDroid and save or close the snippet there first; ,ns was left in the field")
                        return
                    }
                }
                // Remove the keyword first; only then open the editor with the field's text.
                if (!stripKeyword(node, plan)) {
                    toast("That field won't let PromptDroid remove ,ns")
                    return
                }
                // The text stays in this process; the intent carries only the id that finds it.
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .putExtra(MainActivity.EXTRA_DRAFT_ID, PendingDrafts.put(plan.template))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
    }

    /**
     * Writes the field's text back without the keyword. No paste fallback: pasting only ever
     * replaces the selection, so it can't delete a keyword the user isn't selecting. Returns false
     * when the field refuses the write.
     */
    private fun stripKeyword(node: AccessibilityNodeInfo, plan: NewSnippetPlan): Boolean {
        suppressText = plan.fieldText
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, plan.fieldText)
        }
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            suppressText = null
            return false
        }
        select(node, plan.caret, plan.caret)
        return true
    }

    /** Begins an expansion of [snippet] into [target]. */
    fun start(target: Target, snippet: Snippet, caseStyle: CaseStyle) {
        val lib = LibraryRepository.library.value
        val plan = ExpansionPlan.of(snippet) { lib.findByKeyword(it) }
        if (plan is ExpansionPlan.Now) {
            val result = Renderer.renderSnippet(snippet, plan.index, RenderEnv(lookup = { lib.findByKeyword(it) }), caseStyle)
            if (insert(target, result)) recordUse(snippet.id, plan.updated)
            return
        }
        val ask = plan as ExpansionPlan.Ask
        val id = PendingExpansions.put { id ->
            PendingExpansion(id, target, snippet.id, ask.index, caseStyle, ask.updated)
        }
        val intent = Intent(this, ExpandActivity::class.java)
            .putExtra(ExpandActivity.EXTRA_ID, id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        startActivity(intent)
    }

    /**
     * Called by [ExpandActivity] when the user finishes or cancels. Waits for the target app to get
     * its window back before writing to its field.
     */
    fun complete(id: String, result: RenderResult?, templateIndex: Int) {
        val pending = PendingExpansions.take(id) ?: return
        if (result == null) return
        val target = pending.target ?: return
        handler.postDelayed({
            if (insert(target, result)) {
                recordUse(pending.snippetId, pending.roundRobin?.takeIf { pending.templateIndex == templateIndex })
            }
        }, RETURN_DELAY_MS)
    }

    /**
     * Quick Access picked [snippet]: once Quick Access has closed, insert it at the cursor of the
     * field that then has focus. With no field (or only PromptDroid's own), copy it instead.
     */
    fun insertFromQuickAccess(snippet: Snippet) {
        handler.postDelayed({
            val field = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            val pkg = field?.packageName?.toString()
            when {
                field == null || pkg == packageName || !field.isEditable -> copy(snippet)
                field.isPassword -> toast("PromptDroid doesn't type into password fields")
                else -> {
                    val at = TextFields.selectionEnd(field, TextFields.textOf(field))
                    start(Target(field, at, at, "", pkg), snippet, CaseStyle.AS_IS)
                }
            }
        }, RETURN_DELAY_MS)
    }

    private fun copy(snippet: Snippet) {
        SnippetCopy.copy(this, snippet)
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun openQuickAccess() {
        overlay.hide()
        startActivity(
            Intent(this, QuickAccessActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    private fun recordUse(snippetId: String, roundRobin: Snippet?) {
        LibraryRepository.update { LibraryOps.recordUse(it, snippetId, roundRobin) }
    }

    /** Writes [result] over the target range. Returns false when the field is gone. */
    private fun insert(target: Target, result: RenderResult): Boolean {
        val node = target.node?.takeIf { it.refresh() }
            ?: rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                ?.takeIf { it.packageName?.toString() == target.packageName }
            ?: return false
        if (!TextFields.isTypingTarget(node) || node.packageName?.toString() == packageName) return false

        val text = TextFields.textOf(node).toString()
        val range = InsertRange.locate(text, target.start, target.end, target.typed, TextFields.selectionEnd(node, text))
        if (range == null) {
            // The keyword is no longer where it was typed: never write somewhere the user didn't type.
            SnippetCopy.copyText(this, result.text)
            toast("Copied the expansion, since the keyword moved")
            return false
        }
        val (from, to) = range
        val newText = text.substring(0, from) + result.text + text.substring(to)
        val caret = from + (result.cursor ?: result.text.length)

        suppressText = newText
        val setArgs = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, newText)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, setArgs)) {
            select(node, caret, caret)
            return true
        }

        // Fallback for fields that refuse SET_TEXT: select the keyword and paste over it.
        suppressText = null
        select(node, from, to)
        val pasted = pasteThroughClipboard(node, result.text)
        if (pasted && result.cursor != null) select(node, caret, caret)
        return pasted
    }

    /**
     * Pastes [text] into [node] by way of the clipboard, then puts back what the user had copied. Android
     * 10+ usually won't let the service read the clipboard from the background; then the expansion is
     * cleared off it instead, so it doesn't linger there or turn up in the next `{clipboard}`.
     */
    private fun pasteThroughClipboard(node: AccessibilityNodeInfo, text: String): Boolean {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val previous = try {
            clipboard.primaryClip
        } catch (_: SecurityException) {
            null
        }
        val clip = ClipData.newPlainText("PromptDroid", text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Keeps the system's clipboard preview from showing the snippet.
            clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        }
        clipboard.setPrimaryClip(clip)
        val pasted = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        handler.postDelayed({
            try {
                when (ServiceRules.afterPaste(previous != null, Build.VERSION.SDK_INT)) {
                    ServiceRules.AfterPaste.PUT_BACK -> previous?.let(clipboard::setPrimaryClip)
                    ServiceRules.AfterPaste.CLEAR -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) clipboard.clearPrimaryClip()
                    ServiceRules.AfterPaste.LEAVE -> Unit
                }
            } catch (_: RuntimeException) {
            }
        }, CLIPBOARD_RESTORE_DELAY_MS)
        return pasted
    }

    private fun select(node: AccessibilityNodeInfo, start: Int, end: Int) {
        val args = Bundle().apply {
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, start)
            putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, end)
        }
        node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args)
    }

    companion object {
        private const val RETURN_DELAY_MS = 350L

        /** Long enough for the target app to finish reading the clipboard for the paste. */
        private const val CLIPBOARD_RESTORE_DELAY_MS = 500L

        /** The running service, or null when it is turned off. */
        @Volatile
        var instance: ExpanderService? = null
            private set

        fun isRunning(): Boolean = instance != null

    }
}
