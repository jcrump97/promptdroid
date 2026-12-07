package io.github.jcrump97.promptdroid.engine

/**
 * The one rule for a snippet's keyword (issue #93), used by every way a snippet enters the library: the editor,
 * CSV import, backup restore and damaged-file recovery. A keyword is not empty and has no whitespace (a space,
 * new line, tab, no-break space or any other), since a typed keyword ends at whitespace and one that holds it can
 * expand inside another, such as `,ns`.
 */
object Keywords {
    /** Why [keyword] can't be a snippet's keyword, in words for the user, or null when it can. */
    fun problem(keyword: String): String? = when {
        keyword.isEmpty() -> "Enter a keyword."
        keyword.any { it.isWhitespace() } -> "A keyword can't contain spaces."
        else -> null
    }

    fun isValid(keyword: String): Boolean = problem(keyword) == null
}
