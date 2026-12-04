package io.github.jcrump97.promptdroid.engine

/**
 * One template variable: how to write it, what it does, and examples.
 *
 * @property name what goes after the `{`, lower case.
 * @property syntax the forms it accepts.
 * @property examples templates using it, each with what it produces.
 */
data class VariableSpec(
    val name: String,
    val syntax: List<String>,
    val description: String,
    val examples: List<Pair<String, String>>,
)

/**
 * The registry of template variables. [Renderer] expands only the names listed here, so adding a variable
 * means registering it, and registering it documents it: [VariableDocs] builds the guide that the snippet
 * assistant sends to the model and `documentation/VARIABLES.md` from this list.
 */
object Variables {
    val ALL: List<VariableSpec> = listOf(
        VariableSpec(
            "date",
            listOf("{date}", "{date:PATTERN}", "{date:SHIFTS}", "{date:SHIFTS:PATTERN}"),
            "Today's date, \"MMM d, yyyy\" unless a pattern is given. SHIFTS move it, separated by spaces or " +
                "commas: +3d, -2w, +1M, -1y (days, weeks, months, years; capital M is months), +2h, -30m, +10s " +
                "(hours, minutes, seconds), next-fri, last-mon, sow and eow (start and end of this week), som and " +
                "eom (month), soy and eoy (year). PATTERN uses java.time letters: yyyy, MM, MMM, d, EEEE, h, mm, a.",
            listOf(
                "{date}" to "Dec 4, 2026",
                "{date:+3d}" to "Dec 7, 2026",
                "{date:yyyy-MM-dd}" to "2026-12-04",
                "{date:next-fri:EEEE, MMM d}" to "Friday, Dec 11",
            ),
        ),
        VariableSpec(
            "time",
            listOf("{time}", "{time:PATTERN}", "{time:SHIFTS}", "{time:SHIFTS:PATTERN}"),
            "The current time, \"h:mm a\" unless a pattern is given. Takes the same SHIFTS as {date}.",
            listOf("{time}" to "3:05 PM", "{time:HH:mm}" to "15:05", "{time:+30m}" to "3:35 PM"),
        ),
        VariableSpec(
            "datetime",
            listOf("{datetime}", "{datetime:PATTERN}", "{datetime:SHIFTS}", "{datetime:SHIFTS:PATTERN}"),
            "Date and time together, \"MMM d, yyyy h:mm a\" unless a pattern is given.",
            listOf("{datetime}" to "Dec 4, 2026 3:05 PM"),
        ),
        VariableSpec(
            "daterange",
            listOf("{daterange:START..END}", "{daterange:START..END:PATTERN}"),
            "Two dates joined by an en dash. START and END are SHIFTS as in {date}; PATTERN formats both.",
            listOf("{daterange:sow..eow:MMM d}" to "Nov 29 – Dec 5"),
        ),
        VariableSpec(
            "clipboard",
            listOf("{clipboard}"),
            "What is on the clipboard when the snippet expands.",
            listOf("Link: {clipboard}" to "Link: (the copied text)"),
        ),
        VariableSpec(
            "cursor",
            listOf("{cursor}"),
            "Where the cursor goes after expanding. Use it at most once.",
            listOf("Hi {cursor}, thanks!" to "Hi |, thanks! (cursor at |)"),
        ),
        VariableSpec(
            "contact",
            listOf("{contact}", "{contact:first}", "{contact:last}", "{contact:phone}"),
            "Asks the user to pick a contact and inserts the name, first name, last name or phone number.",
            listOf("Hi {contact:first}" to "Hi Ada"),
        ),
        VariableSpec(
            "math",
            listOf("{math:EXPRESSION}", "{math:EXPRESSION:DECIMALS}"),
            "Calculates + - * / % ^ and parentheses, rounded to DECIMALS if given. Other variables can go " +
                "inside. Shows #ERR if it can't be calculated.",
            listOf("{math:19.99*3:2}" to "59.97", "{math:{input:Qty=1}*4}" to "(4 times the typed quantity)"),
        ),
        VariableSpec(
            "input",
            listOf("{input:LABEL}", "{input:LABEL=DEFAULT}"),
            "Asks the user to type a value in a form before expanding. The same LABEL used twice asks once.",
            listOf("Dear {input:Name=Sir or Madam}," to "Dear (typed name),"),
        ),
        VariableSpec(
            "choice",
            listOf("{choice:LABEL=OPTION1;OPTION2;OPTION3}"),
            "Asks the user to pick one option in a form. The first option is the default.",
            listOf("Size: {choice:Size=Small;Medium;Large}" to "Size: Medium (if picked)"),
        ),
        VariableSpec(
            "toggle",
            listOf("{toggle:LABEL=TEXT}"),
            "A form switch: inserts TEXT when the user turns it on, nothing when off.",
            listOf("Thanks!{toggle:Add PS= P.S. See you soon.}" to "Thanks! P.S. See you soon. (when on)"),
        ),
        VariableSpec(
            "random",
            listOf("{random:OPTION1;OPTION2;OPTION3}"),
            "One of the options at random each time.",
            listOf("{random:Hi;Hello;Hey} there" to "Hello there (or Hi, Hey)"),
        ),
        VariableSpec(
            "snippet",
            listOf("{snippet:KEYWORD}"),
            "Inserts another snippet's first text version, found by its exact keyword.",
            listOf("{snippet:,sig}" to "(the ,sig snippet)"),
        ),
    )

    private val byName: Map<String, VariableSpec> = ALL.associateBy { it.name }

    fun find(name: String): VariableSpec? = byName[name.lowercase()]

    fun isKnown(name: String): Boolean = name.lowercase() in byName
}

/** Builds the variable guide, for the snippet assistant's model and for `documentation/VARIABLES.md`. */
object VariableDocs {
    /** Rules that apply to every variable. */
    private val SYNTAX_RULES = listOf(
        "Variables are written in braces: {name} or {name:argument}.",
        "Add |transform after a variable to change its text: {clipboard|upper}. Transforms can be chained.",
        "Variables can go inside another variable's argument: {math:{input:Qty=1}*4}.",
        "Write {{ and }} for a literal brace. Inside a variable, a backslash escapes the next character (\\; \\= \\|).",
        "A name that is not listed here is not a variable and is typed as written.",
    )

    /** The guide as Markdown. */
    fun markdown(): String = buildString {
        appendLine("## Syntax")
        appendLine()
        SYNTAX_RULES.forEach { appendLine("- $it") }
        appendLine()
        appendLine("## Variables")
        for (v in Variables.ALL) {
            appendLine()
            appendLine("### ${v.name}")
            appendLine()
            appendLine("Forms: ${v.syntax.joinToString(", ") { "`$it`" }}")
            appendLine()
            appendLine(v.description)
            appendLine()
            v.examples.forEach { (template, output) -> appendLine("- `$template` gives $output") }
        }
        appendLine()
        appendLine("## Transforms")
        appendLine()
        appendLine(Transforms.NAMES.joinToString(", ") { "`$it`" })
    }

    /** The checked-in `documentation/VARIABLES.md`: [markdown] under a title saying it is generated. */
    fun document(): String =
        "# Template Variables\n\n" +
            "Generated from `engine/.../engine/Variables.kt` by `VariableDocsTest`; do not edit by hand. " +
            "Run `./gradlew :engine:test -Dpromptdroid.writeDocs=true` to update it.\n\n" +
            markdown()
}
