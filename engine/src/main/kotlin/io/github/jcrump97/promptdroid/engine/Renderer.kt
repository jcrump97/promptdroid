package io.github.jcrump97.promptdroid.engine

import java.time.ZonedDateTime
import java.util.Locale
import kotlin.random.Random

data class ContactInfo(val name: String, val phone: String = "")

/** Everything a render can read. Built fresh for each expansion. */
data class RenderEnv(
    val now: ZonedDateTime = ZonedDateTime.now(),
    val locale: Locale = Locale.getDefault(),
    val clipboard: String? = null,
    val contact: ContactInfo? = null,
    /** Fill-in values keyed by field label. Toggles hold "true" or "false". */
    val form: Map<String, String> = emptyMap(),
    val random: Random = Random.Default,
    /** Finds a snippet for `{snippet:keyword}` includes. */
    val lookup: (String) -> Snippet? = { null },
)

/**
 * @property text the expansion to insert.
 * @property cursor where the cursor goes inside [text], or null for the end.
 */
data class RenderResult(val text: String, val cursor: Int?)

/** Fill-in fields a template asks for, in the order they first appear. */
sealed interface FormField {
    val label: String

    data class Text(override val label: String, val default: String) : FormField
    data class Choice(override val label: String, val options: List<String>) : FormField
    data class Toggle(override val label: String, val text: String) : FormField
}

/** What must be gathered before a template can be rendered. */
data class Requirements(
    val fields: List<FormField>,
    val needsClipboard: Boolean,
    val needsContact: Boolean,
) {
    /** True when the expansion can happen without showing anything to the user. */
    val isSilent: Boolean get() = fields.isEmpty() && !needsContact
}

/**
 * Renders templates. Variables:
 * - `{date}` `{time}` `{datetime}` with an optional [DateSpec] argument; `{daterange:START..END:pattern}`
 * - `{clipboard}`, `{cursor}`, `{contact}` or `{contact:first|last|phone}`
 * - `{math:expression}` or `{math:expression:decimals}`
 * - `{input:Label=default}`, `{choice:Label=a;b;c}`, `{toggle:Label=text when on}`
 * - `{random:a;b;c}`, `{snippet:keyword}` to reuse another snippet's first template
 * Any variable takes `|transform` suffixes (see [Transforms]).
 * Only names in the [Variables] registry are expanded; register a new variable there so it is documented.
 */
object Renderer {
    /** Marks the cursor during rendering; removed from the final text. */
    const val CURSOR_MARK = ''
    /** How deep includes and variables nested in arguments go; [requirementsOf] uses the same limit. */
    private const val MAX_DEPTH = 8

    const val DEFAULT_DATE = "MMM d, yyyy"
    const val DEFAULT_TIME = "h:mm a"
    const val DEFAULT_DATETIME = "MMM d, yyyy h:mm a"

    /**
     * Renders [snippet]'s template at [templateIndex], applies the snippet's transforms and the typed
     * [caseStyle], and places the cursor.
     */
    fun renderSnippet(
        snippet: Snippet,
        templateIndex: Int,
        env: RenderEnv,
        caseStyle: CaseStyle = CaseStyle.AS_IS,
    ): RenderResult {
        val template = snippet.templates.getOrElse(templateIndex) { snippet.templates.firstOrNull().orEmpty() }
        var out = render(template, env, setOf(snippet.keyword), 0)
        out = Transforms.applyAll(snippet.transforms, out, env.locale)
        out = when (caseStyle) {
            CaseStyle.AS_IS -> out
            CaseStyle.UPPER -> out.uppercase(env.locale)
            CaseStyle.CAPITALIZED -> Transforms.apply("capitalize", out, env.locale)
        }
        return extractCursor(out)
    }

    /** Renders a bare template (for previews and tests). */
    fun renderTemplate(template: String, env: RenderEnv): RenderResult =
        extractCursor(render(template, env, emptySet(), 0))

    fun extractCursor(s: String): RenderResult {
        val at = s.indexOf(CURSOR_MARK)
        if (at < 0) return RenderResult(s, null)
        return RenderResult(s.replace(CURSOR_MARK.toString(), ""), at)
    }

    private fun render(template: String, env: RenderEnv, including: Set<String>, depth: Int): String {
        val sb = StringBuilder()
        for (node in TemplateParser.parse(template)) {
            when (node) {
                is TextNode -> sb.append(node.text)
                is VarNode -> {
                    val value = evaluate(node, env, including, depth)
                    sb.append(if (value == null) node.raw else Transforms.applyAll(node.transforms, value, env.locale))
                }
            }
        }
        return sb.toString()
    }

    /** Renders an argument that may hold nested variables, then removes escapes. */
    private fun arg(raw: String?, env: RenderEnv, including: Set<String>, depth: Int): String =
        if (raw == null) "" else TemplateParser.unescape(render(raw, env, including, depth + 1))

    /** Returns null for an unknown variable, which is then left as typed. */
    private fun evaluate(v: VarNode, env: RenderEnv, including: Set<String>, depth: Int): String? {
        if (!Variables.isKnown(v.name)) return null
        if (depth > MAX_DEPTH) return ""
        return when (v.name) {
            "date", "time", "datetime" -> {
                val spec = DateSpec.parse(v.arg?.let { arg(it, env, including, depth) })
                val pattern = spec.pattern ?: when (v.name) {
                    "date" -> DEFAULT_DATE
                    "time" -> DEFAULT_TIME
                    else -> DEFAULT_DATETIME
                }
                val time = spec.resolve(env.now, env.locale) ?: return v.raw
                DateSpec.format(time, pattern, env.locale) ?: v.raw
            }
            "daterange" -> dateRange(arg(v.arg, env, including, depth), env) ?: v.raw
            "clipboard" -> env.clipboard.orEmpty()
            "cursor" -> CURSOR_MARK.toString()
            "contact" -> {
                val c = env.contact ?: return ""
                when (v.arg?.trim()?.lowercase()) {
                    "first" -> c.name.trim().substringBefore(' ')
                    "last" -> c.name.trim().let { if (' ' in it) it.substringAfterLast(' ') else "" }
                    "phone" -> c.phone
                    else -> c.name
                }
            }
            "math" -> math(arg(v.arg, env, including, depth))
            "input" -> {
                val (label, default) = labelAndRest(v.arg)
                env.form[label] ?: arg(default, env, including, depth)
            }
            "choice" -> {
                val (label, rest) = labelAndRest(v.arg)
                env.form[label] ?: options(rest).firstOrNull()?.let { arg(it, env, including, depth) }.orEmpty()
            }
            "toggle" -> {
                val (label, rest) = labelAndRest(v.arg)
                if (env.form[label] == "true") arg(rest, env, including, depth) else ""
            }
            "random" -> {
                val opts = options(v.arg)
                if (opts.isEmpty()) "" else arg(opts[env.random.nextInt(opts.size)], env, including, depth)
            }
            "snippet" -> {
                val keyword = TemplateParser.unescape(v.arg.orEmpty()).trim()
                if (keyword in including) return ""
                val target = env.lookup(keyword) ?: return v.raw
                val inner = render(target.templates.firstOrNull().orEmpty(), env, including + keyword, depth + 1)
                Transforms.applyAll(target.transforms, inner, env.locale)
            }
            else -> null
        }
    }

    private fun math(expr: String): String {
        // An optional ":decimals" suffix sets the rounding.
        val colon = expr.lastIndexOf(':')
        val decimals = if (colon >= 0) expr.substring(colon + 1).trim().toIntOrNull() else null
        val body = if (decimals != null) expr.substring(0, colon) else expr
        return try {
            MathEval.format(MathEval.evaluate(body), decimals)
        } catch (e: MathEval.MathException) {
            "#ERR"
        }
    }

    private fun dateRange(spec: String, env: RenderEnv): String? {
        val dots = spec.indexOf("..")
        if (dots < 0) return null
        val from = DateSpec.parse(spec.substring(0, dots))
        val to = DateSpec.parse(spec.substring(dots + 2))
        if (from.pattern != null) return null
        val pattern = to.pattern ?: DEFAULT_DATE
        val a = DateSpec.format(from.resolve(env.now, env.locale) ?: return null, pattern, env.locale) ?: return null
        val b = DateSpec.format(to.resolve(env.now, env.locale) ?: return null, pattern, env.locale) ?: return null
        return "$a – $b"
    }

    /** Splits "Label=rest" at the first top-level '='. The label is unescaped and trimmed. */
    internal fun labelAndRest(raw: String?): Pair<String, String?> {
        if (raw == null) return "" to null
        val eq = TemplateParser.indexOfTop(raw, '=')
        return if (eq < 0) {
            TemplateParser.unescape(raw).trim() to null
        } else {
            TemplateParser.unescape(raw.substring(0, eq)).trim() to raw.substring(eq + 1)
        }
    }

    internal fun options(raw: String?): List<String> =
        if (raw.isNullOrEmpty()) emptyList() else TemplateParser.splitTop(raw, ';')

    /**
     * Lists what [snippet]'s template at [templateIndex] needs, following `{snippet:...}` includes.
     */
    fun requirements(snippet: Snippet, templateIndex: Int, lookup: (String) -> Snippet?): Requirements {
        val template = snippet.templates.getOrElse(templateIndex) { snippet.templates.firstOrNull().orEmpty() }
        return requirementsOf(template, setOf(snippet.keyword), lookup)
    }

    fun requirementsOf(template: String, including: Set<String> = emptySet(), lookup: (String) -> Snippet?): Requirements {
        val fields = LinkedHashMap<String, FormField>()
        var clipboard = false
        var contact = false

        fun walk(t: String, inc: Set<String>, depth: Int) {
            if (depth > MAX_DEPTH) return
            for (node in TemplateParser.parse(t)) {
                if (node !is VarNode) continue
                when (node.name) {
                    "clipboard" -> clipboard = true
                    "contact" -> contact = true
                    "input" -> {
                        val (label, default) = labelAndRest(node.arg)
                        fields.getOrPut(label) { FormField.Text(label, TemplateParser.unescape(default.orEmpty())) }
                    }
                    "choice" -> {
                        val (label, rest) = labelAndRest(node.arg)
                        fields.getOrPut(label) { FormField.Choice(label, options(rest).map(TemplateParser::unescape)) }
                    }
                    "toggle" -> {
                        val (label, rest) = labelAndRest(node.arg)
                        fields.getOrPut(label) { FormField.Toggle(label, TemplateParser.unescape(rest.orEmpty())) }
                    }
                    "snippet" -> {
                        val keyword = TemplateParser.unescape(node.arg.orEmpty()).trim()
                        if (keyword !in inc) {
                            lookup(keyword)?.let { walk(it.templates.firstOrNull().orEmpty(), inc + keyword, depth + 1) }
                        }
                    }
                }
                // Variables nested in arguments (math, toggle text, choice options, random) count too.
                node.arg?.let { if ('{' in it) walk(it, inc, depth + 1) }
            }
        }
        walk(template, including, 0)
        return Requirements(fields.values.toList(), clipboard, contact)
    }
}
