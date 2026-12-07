package io.github.jcrump97.promptdroid.engine

/** How the typed keyword's letter case should carry over to the expansion. */
enum class CaseStyle {
    AS_IS,

    /** The keyword was typed in capitals (",THX"): upper-case the expansion. */
    UPPER,

    /** The keyword's first letter was typed as a capital (",Thx"): capitalize the expansion. */
    CAPITALIZED,
}

/**
 * A keyword found just before the cursor.
 *
 * @property start index in the text where the typed keyword begins.
 * @property end index just after it (the cursor position that was matched).
 * @property typed the keyword exactly as the user typed it.
 */
data class Match(
    val snippet: Snippet,
    val start: Int,
    val end: Int,
    val typed: String,
    val caseStyle: CaseStyle,
)

/** A snippet offered while the user is part-way through typing its keyword. */
data class Suggestion(
    val snippet: Snippet,
    /** Index where the typed prefix begins; an expansion replaces text from here to the cursor. */
    val start: Int,
)

/**
 * Finds keywords and suggestions in typed text. Build one per library version; it is immutable.
 */
class KeywordIndex(snippets: List<Snippet>) {
    // A snippet keyed like an action (`,ns`) is left out: the action waits for the space after its
    // keyword, so the snippet would expand first and the action could never run.
    private val active: List<Snippet> = snippets.filter {
        it.enabled && it.keyword.isNotEmpty() && it.keyword.lowercase() !in Actions.keywords
    }

    /** Snippets grouped by the lower-cased last character of their keyword. */
    private val byLastChar: Map<Char, List<Snippet>> =
        active.groupBy { it.keyword.last().lowercaseChar() }

    val isEmpty: Boolean get() = active.isEmpty()

    /**
     * Returns the longest keyword that ends exactly at [cursor] in [text], or null.
     */
    fun match(text: CharSequence, cursor: Int = text.length): Match? {
        if (cursor <= 0 || cursor > text.length) return null
        // An action keyword just typed (`,ns` with a space or the field's start before it) waits for
        // the space that runs it; a snippet ending inside it (`ns`, `s`) would expand first.
        if (Actions.keywordEndingAt(text, cursor) != null) return null
        val candidates = byLastChar[text[cursor - 1].lowercaseChar()] ?: return null
        var best: Snippet? = null
        for (snippet in candidates) {
            val kw = snippet.keyword
            if (kw.length > cursor) continue
            val start = cursor - kw.length
            if (!text.regionMatches(start, kw, 0, kw.length, ignoreCase = !snippet.caseSensitive)) continue
            if (snippet.wordBoundary && !isBoundary(text, start, kw)) continue
            if (best == null || kw.length > best.keyword.length) best = snippet
        }
        val snippet = best ?: return null
        val start = cursor - snippet.keyword.length
        val typed = text.subSequence(start, cursor).toString()
        val style = if (snippet.caseSensitive) CaseStyle.AS_IS else caseStyleOf(typed, snippet.keyword)
        return Match(snippet, start, cursor, typed, style)
    }

    /**
     * The keyword the user just finished typing, from a text change that inserted [addedCount]
     * characters at [fromIndex]. Only a change that adds text, no more than [MAX_ADDED] characters,
     * can expand, and the keyword must end where the added text ends. Deleting, undoing or an app
     * restoring a long draft never expands.
     */
    fun matchTyped(text: CharSequence, fromIndex: Int, addedCount: Int): Match? {
        if (addedCount <= 0 || addedCount > MAX_ADDED || fromIndex < 0) return null
        val end = fromIndex + addedCount
        if (end > text.length) return null
        return match(text, end)
    }

    /**
     * Snippets whose keyword starts with what the user is typing right before [cursor], most used first.
     * A keyword that is already complete is not suggested: it expands on its own.
     */
    fun suggest(text: CharSequence, cursor: Int = text.length, minChars: Int = 2, limit: Int = 5): List<Suggestion> {
        if (cursor <= 0 || cursor > text.length || minChars < 1) return emptyList()
        var tokenStart = cursor
        while (tokenStart > 0 && !text[tokenStart - 1].isWhitespace()) tokenStart--
        val token = text.subSequence(tokenStart, cursor).toString()
        if (token.length < minChars) return emptyList()

        val found = ArrayList<Suggestion>()
        for (snippet in active) {
            val kw = snippet.keyword
            // Longest tail of the token that is a proper prefix of the keyword.
            var len = minOf(token.length, kw.length - 1)
            while (len >= minChars) {
                val start = cursor - len
                if (text.regionMatches(start, kw, 0, len, ignoreCase = true) &&
                    (!snippet.wordBoundary || isBoundary(text, start, kw))
                ) {
                    found += Suggestion(snippet, start)
                    break
                }
                len--
            }
        }
        return found
            .sortedWith(compareByDescending<Suggestion> { it.snippet.useCount }.thenBy { it.snippet.keyword.lowercase() })
            .take(limit)
    }

    private fun isBoundary(text: CharSequence, start: Int, keyword: String): Boolean {
        if (!keyword.first().isLetterOrDigit()) return true
        return start == 0 || !text[start - 1].isLetterOrDigit()
    }

    companion object {
        /** The most text one change may add and still expand: enough for a pasted or committed keyword. */
        const val MAX_ADDED = 64

        fun caseStyleOf(typed: String, keyword: String): CaseStyle {
            if (typed == keyword) return CaseStyle.AS_IS
            val typedLetters = typed.filter { it.isLetter() }
            if (typedLetters.isEmpty()) return CaseStyle.AS_IS
            if (typedLetters.length > 1 && typedLetters.all { it.isUpperCase() }) return CaseStyle.UPPER
            val firstTyped = typed.firstOrNull { it.isLetter() }
            val firstKeyword = keyword.firstOrNull { it.isLetter() }
            if (firstTyped != null && firstKeyword != null && firstTyped.isUpperCase() && !firstKeyword.isUpperCase()) {
                return CaseStyle.CAPITALIZED
            }
            return CaseStyle.AS_IS
        }
    }
}

/** Quick Access search over keyword, name and template text. */
object SnippetSearch {
    fun filter(snippets: List<Snippet>, query: String): List<Snippet> {
        val q = query.trim()
        if (q.isEmpty()) return snippets.sortedWith(defaultOrder)
        return snippets
            .mapNotNull { s -> rank(s, q)?.let { s to it } }
            .sortedWith(compareBy<Pair<Snippet, Int>> { it.second }.thenComparator { a, b -> defaultOrder.compare(a.first, b.first) })
            .map { it.first }
    }

    private val defaultOrder = compareByDescending<Snippet> { it.useCount }.thenBy { it.keyword.lowercase() }

    private fun rank(s: Snippet, q: String): Int? = when {
        s.keyword.startsWith(q, ignoreCase = true) -> 0
        s.keyword.contains(q, ignoreCase = true) -> 1
        s.name.contains(q, ignoreCase = true) -> 2
        s.templates.any { it.contains(q, ignoreCase = true) } -> 3
        else -> null
    }
}
