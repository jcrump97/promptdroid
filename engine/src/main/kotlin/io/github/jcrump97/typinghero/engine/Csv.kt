package io.github.jcrump97.typinghero.engine

/** A snippet read from CSV, before it is merged into a library. */
data class ImportedSnippet(
    val keyword: String,
    val name: String,
    val folder: String,
    val templates: List<String>,
    val mode: SelectionMode,
    val caseSensitive: Boolean,
)

data class CsvImport(val snippets: List<ImportedSnippet>, val skippedRows: Int)

/**
 * CSV import and export (RFC 4180). One row per template; rows sharing a keyword become one snippet
 * with several templates. Header names are matched loosely, so CSVs from other expanders import too.
 */
object CsvCodec {
    val HEADER = listOf("keyword", "name", "folder", "template", "mode", "case_sensitive")

    private val KEYWORD_NAMES = setOf("keyword", "shortcut", "trigger", "abbreviation", "abbr", "key")
    private val TEMPLATE_NAMES = setOf("template", "text", "content", "snippet", "phrase", "expansion", "value")
    private val NAME_NAMES = setOf("name", "description", "label", "title")
    private val FOLDER_NAMES = setOf("folder", "group", "category")

    fun export(library: Library): String {
        val sb = StringBuilder()
        sb.append(HEADER.joinToString(",")).append("\r\n")
        for (s in library.snippets) {
            val folder = library.folderName(s.folderId).orEmpty()
            for (t in s.templates) {
                val row = listOf(s.keyword, s.name, folder, t, s.mode.name.lowercase(), s.caseSensitive.toString())
                sb.append(row.joinToString(",") { quote(it) }).append("\r\n")
            }
        }
        return sb.toString()
    }

    fun import(csv: String): CsvImport {
        val rows = parse(csv.removePrefix("﻿")).filter { r -> r.any { it.isNotBlank() } }
        if (rows.isEmpty()) return CsvImport(emptyList(), 0)

        val header = rows.first().map { it.trim().lowercase().replace(' ', '_') }
        val hasHeader = header.any { it in KEYWORD_NAMES } && header.any { it in TEMPLATE_NAMES }
        val col: (Set<String>) -> Int = { names -> header.indexOfFirst { it in names } }
        val kwCol = if (hasHeader) col(KEYWORD_NAMES) else 0
        val tplCol = if (hasHeader) col(TEMPLATE_NAMES) else 1
        val nameCol = if (hasHeader) col(NAME_NAMES) else 2
        val folderCol = if (hasHeader) col(FOLDER_NAMES) else 3
        val modeCol = if (hasHeader) header.indexOf("mode") else -1
        val caseCol = if (hasHeader) header.indexOf("case_sensitive") else -1

        val grouped = LinkedHashMap<String, ImportedSnippet>()
        var skipped = 0
        for (row in if (hasHeader) rows.drop(1) else rows) {
            val keyword = row.getOrNull(kwCol)?.trim().orEmpty()
            val template = row.getOrNull(tplCol)
            if (keyword.isEmpty() || keyword.any { it.isWhitespace() } || template == null) {
                skipped++
                continue
            }
            val existing = grouped[keyword]
            if (existing != null) {
                grouped[keyword] = existing.copy(templates = existing.templates + template)
            } else {
                grouped[keyword] = ImportedSnippet(
                    keyword = keyword,
                    name = row.getOrNull(nameCol)?.trim().orEmpty(),
                    folder = row.getOrNull(folderCol)?.trim().orEmpty(),
                    templates = listOf(template),
                    mode = row.getOrNull(modeCol)?.let(::modeOf) ?: SelectionMode.FIRST,
                    caseSensitive = row.getOrNull(caseCol)?.trim()?.lowercase() in setOf("true", "yes", "1"),
                )
            }
        }
        return CsvImport(grouped.values.toList(), skipped)
    }

    private fun modeOf(s: String): SelectionMode? = when (s.trim().lowercase().replace('-', '_').replace(' ', '_')) {
        "first" -> SelectionMode.FIRST
        "pick" -> SelectionMode.PICK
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
