package io.github.jcrump97.promptdroid.engine

/**
 * The one rule for a snippet's keyword (issue #93): a keyword is not empty and has no whitespace (a space, new
 * line, tab, no-break space or any other), since a typed keyword ends at whitespace and one that holds it can
 * expand inside another, such as `,ns`. The editor refuses one; backup restore and CSV import offer it with each
 * whitespace run [hyphenated] and cancel if that is declined. The library file loaded at startup, and recovery of
 * it when damaged, keep one someone already has.
 */
object Keywords {
    /** Why [keyword] can't be a snippet's keyword, in words for the user, or null when it can. */
    fun problem(keyword: String): String? = when {
        keyword.isEmpty() -> "Enter a keyword."
        keyword.any { it.isWhitespace() } -> "A keyword can't contain spaces."
        else -> null
    }

    fun isValid(keyword: String): Boolean = problem(keyword) == null

    /**
     * [keyword] with each run of whitespace replaced by one hyphen (`my  sig` becomes `my-sig`), what restore and
     * CSV import offer for a keyword that holds whitespace (PR 107 review round 1, Jonathan's decision). Whitespace
     * at either end becomes a hyphen too, so no part of a keyword is silently lost.
     */
    fun hyphenated(keyword: String): String {
        val out = StringBuilder(keyword.length)
        var inRun = false
        for (c in keyword) {
            if (!c.isWhitespace()) out.append(c) else if (!inRun) out.append('-')
            inRun = c.isWhitespace()
        }
        return out.toString()
    }

    /** [library] with every keyword that holds whitespace [hyphenated], each snippet otherwise unchanged. */
    fun withHyphens(library: Library): Library = library.copy(
        snippets = library.snippets.map { if (it.keyword.any(Char::isWhitespace)) it.copy(keyword = hyphenated(it.keyword)) else it },
    )

    /** [keyword] with its whitespace shown: ␣ for a space, ⇥ for a tab, ↵ for a line break, `<U+00A0>` for any other. */
    fun visible(keyword: String): String = buildString {
        for (c in keyword) {
            when {
                c == ' ' -> append('␣')
                c == '\t' -> append('⇥')
                c == '\n' || c == '\r' -> append('↵')
                c.isWhitespace() -> append("<U+%04X>".format(c.code))
                else -> append(c)
            }
        }
    }

    /** The first [max] of [keywords], each [visible] with what it becomes, and how many more there are. */
    fun offer(keywords: List<String>, max: Int = 3): String {
        val shown = keywords.take(max).joinToString(", ") { "\"${visible(it)}\" becomes \"${hyphenated(it)}\"" }
        return if (keywords.size > max) "$shown and ${keywords.size - max} more" else shown
    }
}
