package io.github.jcrump97.promptdroid.engine

/** What a built-in action does when its keyword is typed in a text field. */
enum class ActionKind {
    /** Open the snippet editor with the field's text as the new snippet's template (`,ns`). */
    NEW_SNIPPET,
}

/**
 * A built-in task the expander runs instead of expanding a snippet. Actions have fixed keywords in
 * this version; a snippet can never take an action's keyword (the editor refuses it), so an action
 * match is always checked before the snippet index.
 */
data class Action(
    val kind: ActionKind,
    val keyword: String,
    /** What the action does, shown beside its keyword in Help. */
    val name: String,
)

/**
 * An action keyword found just before the cursor, with the space typed after it.
 *
 * @property start index in the text where the typed keyword begins.
 * @property end the cursor position that was matched: just after the space typed after the keyword,
 *   so `start until end` covers the keyword and that space, which leave the field together.
 */
data class ActionMatch(
    val action: Action,
    val start: Int,
    val end: Int,
)

/** The built-in actions, and the matcher that finds their keywords in typed text. */
object Actions {
    val all: List<Action> = listOf(
        Action(
            ActionKind.NEW_SNIPPET,
            ",ns",
            "Typed after some text with a space before and after it, opens the editor to save that text as a new snippet",
        ),
    )

    /** Every action keyword, lower-cased (action matching ignores case). */
    val keywords: Set<String> get() = all.mapTo(mutableSetOf()) { it.keyword.lowercase() }

    /**
     * True when [keyword] is an action's, whatever its case: no snippet may take it. A keyword that
     * only ends with one, such as `x,ns`, is free: an action needs a space before its keyword, so
     * typing `x,ns` never runs it.
     */
    fun isReservedKeyword(keyword: String): Boolean = keyword.lowercase() in keywords

    /**
     * Every way [action]'s keyword can be typed and still run it, one for each upper- and lower-case
     * choice of its letters (`,ns`, `,nS`, `,Ns`, `,NS`), since action matching ignores case.
     */
    fun caseForms(action: Action): List<String> =
        action.keyword.fold(listOf("")) { forms, c ->
            val cases = listOf(c.lowercaseChar(), c.uppercaseChar()).distinct()
            forms.flatMap { form -> cases.map { form + it } }
        }

    /**
     * Returns the longest action keyword with whitespace on both sides whose following whitespace
     * ends exactly at [cursor], or null: an action runs when the space after its keyword is typed.
     * The start of the field counts as whitespace before it, so `,ns ` alone matches, but text such
     * as `Sydney,NSW` or `milk,ns ` never does. Case is ignored. The match's [ActionMatch.end] is
     * [cursor], so the space typed after the keyword leaves the field with it.
     */
    fun match(text: CharSequence, cursor: Int = text.length): ActionMatch? {
        if (cursor < 2 || cursor > text.length || !text[cursor - 1].isWhitespace()) return null
        val kwEnd = cursor - 1
        return keywordEndingAt(text, kwEnd)?.let { ActionMatch(it, kwEnd - it.keyword.length, cursor) }
    }

    /**
     * The longest action whose keyword ends exactly at [end] with whitespace or the field's start
     * before it, ignoring case: one that runs as soon as a space is typed. [KeywordIndex] lets no
     * snippet expand there, so a snippet keyed `ns` or `s` can't take the action's place.
     */
    fun keywordEndingAt(text: CharSequence, end: Int): Action? {
        if (end <= 0 || end > text.length) return null
        var best: Action? = null
        for (action in all) {
            val kw = action.keyword
            if (kw.length > end) continue
            val start = end - kw.length
            if (!text.regionMatches(start, kw, 0, kw.length, ignoreCase = true)) continue
            if (start > 0 && !text[start - 1].isWhitespace()) continue
            if (best == null || kw.length > best.keyword.length) best = action
        }
        return best
    }

    /**
     * The most text `,ns` takes from a field. Longer text is refused before the keyword is removed,
     * so the field is left as it was and nothing is half done.
     */
    const val MAX_DRAFT_CHARS = 100_000

    /**
     * What the `,ns` action does with a field: a [NewSnippetPlan] whose template is the field's text
     * without the keyword and the space typed after it, trimmed (so the space before the keyword
     * stays out of the snippet), whose field text is what is written back (everything but the
     * keyword and that typed space, untouched), and whose caret is where the keyword began. A
     * [NewSnippetRefusal] when nothing but the keyword is there
     * (a new snippet needs text), the field holds more than [MAX_DRAFT_CHARS], or [editorOpen] says
     * PromptDroid's editor is already open (it would come forward and drop the new draft).
     */
    fun planNewSnippet(text: CharSequence, match: ActionMatch, editorOpen: Boolean = false): NewSnippetResult {
        if (editorOpen) return NewSnippetRefusal.EDITOR_OPEN
        if (text.length - (match.end - match.start) > MAX_DRAFT_CHARS) return NewSnippetRefusal.TOO_LONG
        val fieldText = (text.subSequence(0, match.start).toString() + text.subSequence(match.end, text.length))
        val template = fieldText.trim()
        if (template.isEmpty()) return NewSnippetRefusal.NO_TEXT
        return NewSnippetPlan(template, fieldText, match.start.coerceAtMost(fieldText.length))
    }
}

/** What the `,ns` action decided for a field. */
sealed interface NewSnippetResult

/** The result of the `,ns` action: what the editor opens with, and what happens to the field. */
data class NewSnippetPlan(
    val template: String,
    val fieldText: String,
    val caret: Int,
) : NewSnippetResult

/** Why `,ns` did nothing to a field. */
enum class NewSnippetRefusal : NewSnippetResult {
    /** The field held nothing but the keyword. */
    NO_TEXT,

    /** The field held more than [Actions.MAX_DRAFT_CHARS]. */
    TOO_LONG,

    /** PromptDroid's editor is already open, so a new draft would be dropped. */
    EDITOR_OPEN,
}
