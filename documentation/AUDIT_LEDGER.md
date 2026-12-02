# Audit Ledger

One row per commit: what changed, the tests that cover it, and the documents updated.

| Commit | Change | Tests | Docs |
| --- | --- | --- | --- |
| `(feat) Typing Hero v1` | Engine (matching, templates, variables, transforms, CSV, backup), accessibility service, suggestion overlay, Quick Access activity and tile, editor, settings, signed-APK CI, repo rules | `engine/src/test`, `scripts/check-commit-messages.test.mjs` | README, AGENTS.md, CLAUDE.md, ARCHITECTURE.md |
| `(fix) Compile errors found by the first CI build` | Escape in the variable guide, nullable views in the suggestion overlay, folder label in Quick Access; checkout and setup-java actions moved to v5 | CI app build (the code did not compile before) | None |
