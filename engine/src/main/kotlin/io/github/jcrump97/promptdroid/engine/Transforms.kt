package io.github.jcrump97.promptdroid.engine

import java.net.URLEncoder
import java.util.Locale

/** Text transforms, usable as `{var|name}` or on a whole snippet. Unknown names leave text unchanged. */
object Transforms {
    val NAMES: List<String> = listOf(
        "upper", "lower", "title", "sentence", "capitalize", "trim",
        "camel", "snake", "kebab", "nospace", "reverse", "urlencode",
    )

    fun apply(name: String, text: String, locale: Locale = Locale.getDefault()): String = when (name.lowercase()) {
        "upper" -> text.uppercase(locale)
        "lower" -> text.lowercase(locale)
        "title" -> titleCase(text, locale)
        "sentence" -> capitalizeFirst(text.lowercase(locale), locale)
        "capitalize" -> capitalizeFirst(text, locale)
        "trim" -> text.trim()
        "camel" -> words(text).mapIndexed { i, w ->
            val lower = w.lowercase(locale)
            if (i == 0) lower else capitalizeFirst(lower, locale)
        }.joinToString("")
        "snake" -> words(text).joinToString("_") { it.lowercase(locale) }
        "kebab" -> words(text).joinToString("-") { it.lowercase(locale) }
        "nospace" -> text.filterNot { it.isWhitespace() }
        "reverse" -> text.reversed()
        "urlencode" -> URLEncoder.encode(text, Charsets.UTF_8.name()).replace("+", "%20")
        else -> text
    }

    fun applyAll(names: List<String>, text: String, locale: Locale = Locale.getDefault()): String =
        names.fold(text) { acc, n -> apply(n, acc, locale) }

    private fun capitalizeFirst(s: String, locale: Locale): String {
        val i = s.indexOfFirst { it.isLetter() }
        if (i < 0) return s
        return s.substring(0, i) + s.substring(i, i + 1).uppercase(locale) + s.substring(i + 1)
    }

    private fun titleCase(s: String, locale: Locale): String {
        val sb = StringBuilder(s.length)
        var atWordStart = true
        for (c in s) {
            if (c.isLetterOrDigit() || c == '\'') {
                sb.append(if (atWordStart) c.toString().uppercase(locale) else c.toString().lowercase(locale))
                atWordStart = false
            } else {
                sb.append(c)
                atWordStart = true
            }
        }
        return sb.toString()
    }

    /** Splits on non-alphanumerics and on lower-to-upper camel boundaries. */
    private fun words(s: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        for ((i, c) in s.withIndex()) {
            if (!c.isLetterOrDigit()) {
                if (cur.isNotEmpty()) { out += cur.toString(); cur.clear() }
                continue
            }
            if (c.isUpperCase() && cur.isNotEmpty() && i > 0 && s[i - 1].isLowerCase()) {
                out += cur.toString(); cur.clear()
            }
            cur.append(c)
        }
        if (cur.isNotEmpty()) out += cur.toString()
        return out
    }
}
