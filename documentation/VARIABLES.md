# Template Variables

Generated from `engine/.../engine/Variables.kt` by `VariableDocsTest`; do not edit by hand. Run `./gradlew :engine:test -Dpromptdroid.writeDocs=true` to update it.

## Syntax

- Variables are written in braces: {name} or {name:argument}.
- Add |transform after a variable to change its text: {clipboard|upper}. Transforms can be chained.
- Variables can go inside another variable's argument: {math:{input:Qty=1}*4}.
- Write {{ and }} for a literal brace. Inside a variable, a backslash escapes the next character (\; \= \|).
- A name that is not listed here is not a variable and is typed as written.

## Variables

### date

Forms: `{date}`, `{date:PATTERN}`, `{date:SHIFTS}`, `{date:SHIFTS:PATTERN}`

Today's date, "MMM d, yyyy" unless a pattern is given. SHIFTS move it, separated by spaces or commas: +3d, -2w, +1M, -1y (days, weeks, months, years; capital M is months), +2h, -30m, +10s (hours, minutes, seconds), next-fri, last-mon, sow and eow (start and end of this week), som and eom (month), soy and eoy (year). PATTERN uses java.time letters: yyyy, MM, MMM, d, EEEE, h, mm, a.

- `{date}` gives Dec 4, 2026
- `{date:+3d}` gives Dec 7, 2026
- `{date:yyyy-MM-dd}` gives 2026-12-04
- `{date:next-fri:EEEE, MMM d}` gives Friday, Dec 11

### time

Forms: `{time}`, `{time:PATTERN}`, `{time:SHIFTS}`, `{time:SHIFTS:PATTERN}`

The current time, "h:mm a" unless a pattern is given. Takes the same SHIFTS as {date}.

- `{time}` gives 3:05 PM
- `{time:HH:mm}` gives 15:05
- `{time:+30m}` gives 3:35 PM

### datetime

Forms: `{datetime}`, `{datetime:PATTERN}`, `{datetime:SHIFTS}`, `{datetime:SHIFTS:PATTERN}`

Date and time together, "MMM d, yyyy h:mm a" unless a pattern is given.

- `{datetime}` gives Dec 4, 2026 3:05 PM

### daterange

Forms: `{daterange:START..END}`, `{daterange:START..END:PATTERN}`

Two dates joined by an en dash. START and END are SHIFTS as in {date}; PATTERN formats both.

- `{daterange:sow..eow:MMM d}` gives Nov 29 – Dec 5

### clipboard

Forms: `{clipboard}`

What is on the clipboard when the snippet expands.

- `Link: {clipboard}` gives Link: (the copied text)

### cursor

Forms: `{cursor}`

Where the cursor goes after expanding. Use it at most once.

- `Hi {cursor}, thanks!` gives Hi |, thanks! (cursor at |)

### contact

Forms: `{contact}`, `{contact:first}`, `{contact:last}`, `{contact:phone}`

Asks the user to pick a contact and inserts the name, first name, last name or phone number.

- `Hi {contact:first}` gives Hi Ada

### math

Forms: `{math:EXPRESSION}`, `{math:EXPRESSION:DECIMALS}`

Calculates + - * / % ^ and parentheses, rounded to DECIMALS if given. Other variables can go inside. Shows #ERR if it can't be calculated.

- `{math:19.99*3:2}` gives 59.97
- `{math:{input:Qty=1}*4}` gives (4 times the typed quantity)

### input

Forms: `{input:LABEL}`, `{input:LABEL=DEFAULT}`

Asks the user to type a value in a form before expanding. The same LABEL used twice asks once.

- `Dear {input:Name=Sir or Madam},` gives Dear (typed name),

### choice

Forms: `{choice:LABEL=OPTION1;OPTION2;OPTION3}`

Asks the user to pick one option in a form. The first option is the default.

- `Size: {choice:Size=Small;Medium;Large}` gives Size: Medium (if picked)

### toggle

Forms: `{toggle:LABEL=TEXT}`

A form switch: inserts TEXT when the user turns it on, nothing when off.

- `Thanks!{toggle:Add PS= P.S. See you soon.}` gives Thanks! P.S. See you soon. (when on)

### random

Forms: `{random:OPTION1;OPTION2;OPTION3}`

One of the options at random each time.

- `{random:Hi;Hello;Hey} there` gives Hello there (or Hi, Hey)

### snippet

Forms: `{snippet:KEYWORD}`

Inserts another snippet's first text version, found by its exact keyword.

- `{snippet:,sig}` gives (the ,sig snippet)

## Transforms

`upper`, `lower`, `title`, `sentence`, `capitalize`, `trim`, `camel`, `snake`, `kebab`, `nospace`, `reverse`, `urlencode`
