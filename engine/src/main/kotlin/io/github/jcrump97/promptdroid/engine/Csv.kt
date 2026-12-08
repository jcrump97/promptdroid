package io.github.jcrump97.promptdroid.engine

/** A snippet read from CSV, before it is merged into a library. */
data class ImportedSnippet(
    val keyword: String,
    val name: String,
    val folder: String,
    val templates: List<String>,
    val mode: SelectionMode,
    val caseSensitive: Boolean,
    /** Null when the file has no such column; the merge then keeps the existing value or the default. */
    val enabled: Boolean? = null,
    val wordBoundary: Boolean? = null,
    val transforms: List<String>? = null,
    /**
     * True when [keyword] had its whitespace [Keywords.hyphenated] on import ([CsvImport.withHyphens]): such a
     * snippet is always added, flagged as a duplicate if the keyword is taken, rather than replacing one.
     */
    val hyphenated: Boolean = false,
)

/**
 * The result of reading a CSV. [refused] is true when most rows could not be read, which usually means
 * the file is not a snippet CSV at all (a backup picked by mistake); [snippets] is then empty.
 * [sendRemoved] counts the snippets whose Typing Hero `{send}` was taken out, since PromptDroid has no
 * auto-send. [unconverted] counts the snippets that still hold a Typing Hero variable PromptDroid can't
 * convert yet (a custom date pattern, for example), which is typed as written. [spaced] holds the snippets whose
 * keyword has whitespace (issue #93), left out of [snippets] until the user accepts hyphens ([withHyphens]); the
 * import is cancelled if they don't.
 */
data class CsvImport(
    val snippets: List<ImportedSnippet>,
    val skippedRows: Int,
    val refused: Boolean = false,
    val sendRemoved: Int = 0,
    val unconverted: Int = 0,
    val spaced: List<ImportedSnippet> = emptyList(),
) {
    /** [spaced] moved into [snippets], each keyword [Keywords.hyphenated] and marked [ImportedSnippet.hyphenated]. */
    fun withHyphens(): CsvImport = copy(
        snippets = snippets + spaced.map { it.copy(keyword = Keywords.hyphenated(it.keyword), hyphenated = true) },
        spaced = emptyList(),
    )
}

/**
 * CSV import and export (RFC 4180). One row per template; rows sharing a keyword become one snippet
 * with several templates. Header names are matched loosely, so CSVs from other expanders import too.
 */
object CsvCodec {
    val HEADER = listOf(
        "keyword", "name", "folder", "template", "mode", "case_sensitive", "enabled", "word_boundary", "transforms",
    )

    private val KEYWORD_NAMES = setOf("keyword", "shortcut", "trigger", "abbreviation", "abbr", "key")
    private val TEMPLATE_NAMES = setOf("template", "text", "content", "snippet", "phrase", "expansion", "value")
    private val NAME_NAMES = setOf("name", "description", "label", "title")
    private val FOLDER_NAMES = setOf("folder", "folder_path", "group", "category")
    private val MODE_NAMES = setOf("mode", "multiple_templates_selection_strategy")

    /** Columns only a Typing Hero export has; their presence turns on [TypingHeroSyntax]. */
    private val TYPING_HERO_COLUMNS = setOf("multiple_templates_selection_strategy", "replace_after_typing_space")

    fun export(library: Library): String {
        val sb = StringBuilder()
        sb.append(HEADER.joinToString(",")).append("\r\n")
        for (s in library.snippets) {
            val folder = library.folderName(s.folderId).orEmpty()
            for (t in s.templates) {
                val row = listOf(
                    s.keyword, s.name, folder, t, s.mode.name.lowercase(), s.caseSensitive.toString(),
                    s.enabled.toString(), s.wordBoundary.toString(), s.transforms.joinToString(" "),
                )
                sb.append(row.joinToString(",") { quote(it) }).append("\r\n")
            }
        }
        return sb.toString()
    }

    /**
     * Keywords shared by more than one snippet. Import groups rows by keyword, so these snippets come back
     * from an exported CSV as one snippet with all their versions.
     */
    fun mergedOnImport(library: Library): Set<String> = LibraryOps.duplicateKeywords(library)

    fun import(csv: String): CsvImport {
        val rows = parse(csv.removePrefix("﻿")).filter { r -> r.any { it.isNotBlank() } }
        if (rows.isEmpty()) return CsvImport(emptyList(), 0)

        val header = rows.first().map { it.trim().lowercase().replace(' ', '_') }
        val hasHeader = header.any { it in KEYWORD_NAMES } && header.any { it in TEMPLATE_NAMES }
        val typingHero = hasHeader && header.any { it in TYPING_HERO_COLUMNS }
        val col: (Set<String>) -> Int = { names -> header.indexOfFirst { it in names } }
        val kwCol = if (hasHeader) col(KEYWORD_NAMES) else 0
        val tplCol = if (hasHeader) col(TEMPLATE_NAMES) else 1
        val nameCol = if (hasHeader) col(NAME_NAMES) else 2
        val folderCol = if (hasHeader) col(FOLDER_NAMES) else 3
        val modeCol = if (hasHeader) col(MODE_NAMES) else -1
        val positionCol = if (hasHeader) header.indexOf("position") else -1
        val caseCol = if (hasHeader) header.indexOf("case_sensitive") else -1
        val enabledCol = if (hasHeader) header.indexOf("enabled") else -1
        val boundaryCol = if (hasHeader) header.indexOf("word_boundary") else -1
        val transformsCol = if (hasHeader) header.indexOf("transforms") else -1

        val grouped = LinkedHashMap<String, ImportedSnippet>()
        // Each version's Position, where the file has one, so versions can be put back in that order.
        val positions = HashMap<String, MutableList<Int?>>()
        // Keywords whose first row names a mode this app reads; the others get one once their versions are counted.
        val modeGiven = HashSet<String>()
        var skipped = 0
        for (row in if (hasHeader) rows.drop(1) else rows) {
            val keyword = row.getOrNull(kwCol)?.trim().orEmpty()
            val template = row.getOrNull(tplCol)
            // A reserved action keyword can't be a snippet either (the editor refuses it too).
            // A keyword with whitespace is read, and held back in [CsvImport.spaced] below.
            if (keyword.isEmpty() || template == null || Actions.isReservedKeyword(keyword)) {
                skipped++
                continue
            }
            positions.getOrPut(keyword) { ArrayList() } += row.getOrNull(positionCol)?.trim()?.toIntOrNull()
            val existing = grouped[keyword]
            if (existing != null) {
                grouped[keyword] = existing.copy(templates = existing.templates + template)
            } else {
                if (row.getOrNull(modeCol)?.let(::modeOf) != null) modeGiven += keyword
                grouped[keyword] = ImportedSnippet(
                    keyword = keyword,
                    name = row.getOrNull(nameCol)?.trim().orEmpty(),
                    folder = row.getOrNull(folderCol)?.trim().orEmpty(),
                    templates = listOf(template),
                    mode = row.getOrNull(modeCol)?.let(::modeOf) ?: SelectionMode.FIRST,
                    caseSensitive = row.getOrNull(caseCol)?.let(::boolOf) ?: false,
                    enabled = row.getOrNull(enabledCol)?.let(::boolOf),
                    wordBoundary = row.getOrNull(boundaryCol)?.let(::boolOf),
                    transforms = row.getOrNull(transformsCol)?.split(' ', ',', '|')?.filter { it.isNotBlank() },
                )
            }
        }
        // In a file with no keyword and template header, rows whose keyword holds whitespace count against it, as
        // when they were skipped: a JSON backup picked by mistake reads as rows like `"version": 1`, and must still be
        // refused, not offered hyphens. With that header it is a snippet CSV, so they wait for the offer.
        val spacedRows = if (hasHeader) 0 else grouped.keys.filter { !Keywords.isValid(it) }.sumOf { positions[it].orEmpty().size }
        val read = (if (hasHeader) rows.size - 1 else rows.size) - skipped - spacedRows
        if (skipped + spacedRows > read) return CsvImport(emptyList(), skipped + spacedRows, refused = true)
        var sendRemoved = 0
        var unconverted = 0
        val snippets = grouped.values.map { s ->
            // With no mode in the file, several versions ask which to use, as in the editor.
            if (s.keyword in modeGiven) s else s.copy(mode = TemplateSelector.modeAfterEdit(s.mode, 1, s.templates.size))
        }.map { s ->
            val order = positions[s.keyword].orEmpty()
            if (order.all { it == null }) {
                s
            } else {
                // Versions with a Position first, in that order; any without one keep file order after them.
                val sorted = s.templates.indices.sortedWith(compareBy(nullsLast()) { order.getOrNull(it) })
                s.copy(templates = sorted.map { s.templates[it] })
            }
        }.map { s ->
            if (!typingHero) return@map s
            val translated = s.templates.map(TypingHeroSyntax::translate)
            if (translated.any { it.sendRemoved }) sendRemoved++
            if (translated.any { it.unconverted }) unconverted++
            s.copy(templates = translated.map { it.template })
        }
        val (valid, spaced) = snippets.partition { Keywords.isValid(it.keyword) }
        return CsvImport(valid, skipped, sendRemoved = sendRemoved, unconverted = unconverted, spaced = spaced)
    }

    private fun boolOf(s: String): Boolean? = when (s.trim().lowercase()) {
        "true", "yes", "1" -> true
        "false", "no", "0" -> false
        else -> null
    }

    private fun modeOf(s: String): SelectionMode? = when (s.trim().lowercase().replace('-', '_').replace(' ', '_')) {
        // NONE and MANUAL are Typing Hero's names for one version and for asking which version.
        "first", "none" -> SelectionMode.FIRST
        "pick", "manual" -> SelectionMode.PICK
        "random" -> SelectionMode.RANDOM
        "round_robin", "next", "in_turn" -> SelectionMode.ROUND_ROBIN
        else -> null
    }

    fun quote(field: String): String =
        if (field.any { it == ',' || it == '"' || it == '\n' || it == '\r' } || field != field.trim()) {
            "\"" + field.replace("\"", "\"\"") + "\""
        } else {
            field
        }

    /** Parses RFC 4180 CSV: quoted fields may hold commas, quotes ("") and line breaks. */
    fun parse(csv: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < csv.length) {
            val c = csv[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < csv.length && csv[i + 1] == '"') {
                        field.append('"'); i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> { row += field.toString(); field.clear() }
                    '\r' -> {}
                    '\n' -> {
                        row += field.toString(); field.clear()
                        rows += row; row = ArrayList()
                    }
                    else -> field.append(c)
                }
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row += field.toString()
            rows += row
        }
        return rows
    }
}

/**
 * Rewrites the Typing Hero variables seen in its exports into PromptDroid's, so they expand after import
 * instead of being typed as written:
 * - `{datetime:date:default}` to `{date}`, `{datetime:time:default}` to `{time}`
 * - `{form:Label}` to `{input:Label}`, escaping `=`, `|` and `\` so the label stays one label
 * - `{send}` (auto-send) is removed, since PromptDroid has none
 * `{clipboard}` and `{cursor}` are the same in both and are kept. Every other brace is plain text in
 * Typing Hero, so it is doubled (`{{`, `}}`) to stay plain text in PromptDroid. A `{datetime:...}` left in
 * that text (such as `{datetime:date:d MMMM}`) is a Typing Hero variable not converted yet, so the
 * result is marked [Result.unconverted] and the import can say so instead of failing silently.
 */
object TypingHeroSyntax {
    data class Result(val template: String, val sendRemoved: Boolean, val unconverted: Boolean = false)

    private val TOKEN =
        Regex("""\{(datetime:date:default|datetime:time:default|clipboard|cursor|send|form:([^{}]*))\}""")

    /**
     * A Typing Hero `{datetime:...}` that [TOKEN] doesn't convert, such as a custom date pattern. Only
     * Typing Hero's own variable name counts, so text like `{note: x}`, `{price:.2f}` or CSS doesn't.
     */
    private val OTHER_VARIABLE = Regex("""\{datetime:[^{}]*\}""")

    fun translate(template: String): Result {
        var sendRemoved = false
        var unconverted = false
        val out = StringBuilder()
        fun text(part: String) {
            if (OTHER_VARIABLE.containsMatchIn(part)) unconverted = true
            out.append(literal(part))
        }
        var at = 0
        for (m in TOKEN.findAll(template)) {
            text(template.substring(at, m.range.first))
            val token = m.groupValues[1]
            out.append(
                when {
                    token == "datetime:date:default" -> "{date}"
                    token == "datetime:time:default" -> "{time}"
                    token == "clipboard" || token == "cursor" -> "{$token}"
                    token == "send" -> { sendRemoved = true; "" }
                    else -> "{input:" + m.groupValues[2].replace(Regex("""[\\=|]""")) { "\\" + it.value } + "}"
                },
            )
            at = m.range.last + 1
        }
        text(template.substring(at))
        return Result(out.toString(), sendRemoved, unconverted)
    }

    /** Text outside Typing Hero's variables, with its braces doubled so PromptDroid types them as written. */
    private fun literal(text: String): String = text.replace("{", "{{").replace("}", "}}")
}
