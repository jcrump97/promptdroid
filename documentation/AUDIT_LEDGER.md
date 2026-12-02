# Audit Ledger

One row per commit: what changed, the tests that cover it, and the documents updated.

| Commit | Change | Tests | Docs |
| --- | --- | --- | --- |
| `(feat) Typing Hero v1` | Engine (matching, templates, variables, transforms, CSV, backup), accessibility service, suggestion overlay, Quick Access activity and tile, editor, settings, signed-APK CI, repo rules | `engine/src/test`, `scripts/check-commit-messages.test.mjs` | README, AGENTS.md, CLAUDE.md, ARCHITECTURE.md |
| `(fix) Compile errors found by the first CI build` | Escape in the variable guide, nullable views in the suggestion overlay, folder label in Quick Access; checkout and setup-java actions moved to v5 | CI app build (the code did not compile before) | None |
| `(fix) Address the fresh review of PR 1` | Expand only on typed input (`KeywordIndex.matchTyped`) in the focused field with the keyboard showing; the fill-in dialog and Quick Access close when they leave the screen; Quick Access inserts into the field focused after it closes, else copies; corrupt-library and save-failure logs no longer quote the file; clipboard example removed from the starter snippets | `MatcherTest` (5 new) | README, ARCHITECTURE.md |
| `(fix) Expand only in the window being typed in` | A keyword typed into a field whose window lacks input focus (split screen, overlay) no longer expands; README says expansion needs the on-screen keyboard (#16) | None (accessibility window state has no JVM test seam); CI app build | README, ARCHITECTURE.md |
| `(fix) Out-of-range dates and deep nesting no longer crash rendering` | A date shift too large to represent leaves the variable as typed; `{math:}` refuses nesting past 200 levels with `#ERR`; variables nested in arguments stop at the same depth as includes (8), as `requirementsOf` already did | `RendererTest` (3 new) | None |
