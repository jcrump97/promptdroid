<!-- Title: start with the type tag, like the commits: (feat), (fix), (doc), (chore), (test), (refactor), (security), (perf). -->

## What this changes

<!-- Before: ... After: ... Link the issue (Fixes #N). -->

## Checklist (AGENTS.md §2 and §3)

- [ ] `./gradlew :engine:test` passes, and every commit adds or updates a test.
- [ ] `documentation/AUDIT_LEDGER.md` has a row for each commit, and the README and `documentation/` match the code.
- [ ] **Caller audit:** no existing function gained a side effect, or every caller is listed below and wants it.
- [ ] A `(fix)` commit has a test that fails without the fix.
- [ ] No new permission, network access or dependency without the maintainer's approval; password fields are never read.
- [ ] No keystore, password or other secret in the diff.
- [ ] Reviewed by a person or a fresh session that did not write it (`/review-pr <number>`).
- [ ] No AI attribution in the commits or in this description.

## Found and not fixed here

<!-- Issue numbers for anything found and left for later, or "None". -->
