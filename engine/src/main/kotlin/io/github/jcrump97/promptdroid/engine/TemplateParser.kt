package io.github.jcrump97.promptdroid.engine

/** A parsed piece of a template. */
sealed interface Node

data class TextNode(val text: String) : Node

/**
 * A `{name}`, `{name:arg}` or `{name:arg|transform|transform}` variable.
 *
 * @property arg the raw argument, still holding any nested `{...}` variables and backslash escapes.
 * @property raw the variable exactly as written, used when the name is unknown.
 */
data class VarNode(
    val name: String,
    val arg: String?,
    val transforms: List<String>,
    val raw: String,
) : Node

/**
 * Template syntax:
 * - `{name}`, `{name:argument}`, and `|transform` suffixes: `{clipboard|upper}`.
 * - Variables nest inside arguments: `{math:{input:Qty}*4}`.
 * - `{{` and `}}` are a literal brace. Inside a variable, a backslash escapes the next character.
 * - Anything that does not look like a variable stays as typed.
 */
object TemplateParser {
    private val NAME = Regex("[A-Za-z][A-Za-z0-9_.]*")

    fun parse(src: String): List<Node> {
        val out = ArrayList<Node>()
        val text = StringBuilder()
        fun flush() {
            if (text.isNotEmpty()) {
                out += TextNode(text.toString())
                text.clear()
            }
        }
        var i = 0
        while (i < src.length) {
            val c = src[i]
            when {
                c == '{' && i + 1 < src.length && src[i + 1] == '{' -> {
                    text.append('{'); i += 2
                }
                c == '}' && i + 1 < src.length && src[i + 1] == '}' -> {
                    text.append('}'); i += 2
                }
                c == '{' -> {
                    val end = findClose(src, i)
                    if (end < 0) {
                        text.append(c); i++
                    } else {
                        val raw = src.substring(i, end + 1)
                        val node = parseVar(src.substring(i + 1, end), raw)
                        if (node == null) {
                            text.append(raw)
                        } else {
                            flush(); out += node
                        }
                        i = end + 1
                    }
                }
                else -> {
                    text.append(c); i++
                }
            }
        }
        flush()
        return out
    }

    /** Index of the `}` that closes the `{` at [open], honoring nesting and backslash escapes; -1 if none. */
    fun findClose(src: String, open: Int): Int {
        var depth = 0
        var j = open
        while (j < src.length) {
            when (src[j]) {
                '\\' -> j++
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return j
                }
            }
            j++
        }
        return -1
    }

    private fun parseVar(inner: String, raw: String): VarNode? {
        var n = 0
        while (n < inner.length && inner[n] != ':' && inner[n] != '|') n++
        val name = inner.substring(0, n).trim()
        if (!NAME.matches(name)) return null
        if (n == inner.length) return VarNode(name.lowercase(), null, emptyList(), raw)
        val rest = inner.substring(n)
        val parts = splitTop(rest, '|')
        val first = parts.first()
        val arg = if (first.startsWith(":")) first.substring(1) else null
        val transforms = parts.drop(1).map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        return VarNode(name.lowercase(), arg, transforms, raw)
    }

    /**
     * Splits [s] on [sep] where the separator is not inside nested braces and not escaped.
     * Pieces keep their escapes; call [unescape] on a piece that is used as literal text.
     */
    fun splitTop(s: String, sep: Char): List<String> {
        val parts = ArrayList<String>()
        val cur = StringBuilder()
        var depth = 0
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' && i + 1 < s.length -> {
                    cur.append(c).append(s[i + 1]); i += 2; continue
                }
                c == '{' -> depth++
                c == '}' -> depth--
                c == sep && depth == 0 -> {
                    parts += cur.toString(); cur.clear(); i++; continue
                }
            }
            cur.append(c)
            i++
        }
        parts += cur.toString()
        return parts
    }

    /** Index of the first top-level unescaped [sep] in [s], or -1. */
    fun indexOfTop(s: String, sep: Char): Int {
        var depth = 0
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' -> i++
                c == '{' -> depth++
                c == '}' -> depth--
                c == sep && depth == 0 -> return i
            }
            i++
        }
        return -1
    }

    /** Removes backslash escapes: `\x` becomes `x`. */
    fun unescape(s: String): String {
        if ('\\' !in s) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                sb.append(s[i + 1]); i += 2
            } else {
                sb.append(c); i++
            }
        }
        return sb.toString()
    }
}
