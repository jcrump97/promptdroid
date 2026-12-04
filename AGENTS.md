# AGENTS.md — Engineering Contract for PromptDroid

> **Purpose**: The rules for any AI coding agent (or person) working on **PromptDroid**, a private Android text expander that replaces typed keywords with snippets in any app.

## 1. Guiding Principles
1. **On-device by default**: Snippets, settings and usage counts live in app-private storage (`library.json`). No analytics and no cloud sync. The one network use is the opt-in snippet assistant (`documentation/ASSISTANT.md`): off by default, on only after its disclosure and consent, and it sends only the snippet being edited, the user's instruction, the system prompt and the variable guide to the endpoint the user enters. Network code lives only in the two `assistant` packages (decided by the `package` line), only the editor, Settings and `MainActivity` may refer to them, and assistant code never acts through accessibility or saves snippets itself (`scripts/check-assistant-boundary.mjs`). `INTERNET` is the only permission; add no other network use or permission.
2. **Keyboard-agnostic**: Expansion runs in an Accessibility Service (`ExpanderService`), so it works with any keyboard. Never read or act on password fields (`TextFields.isTypingTarget`).
3. **Logic lives in `:engine`**: Matching, template parsing, variables, transforms, CSV and backup are pure Kotlin in `engine/` with unit tests. `app/` only wires Android to the engine. If logic can be tested without Android, it belongs in the engine.
4. **Ask the platform, not a permission**: Prefer flows that need no runtime permission (the contact picker instead of `READ_CONTACTS`, an accessibility overlay instead of `SYSTEM_ALERT_WINDOW`). Clipboard reads happen in `ExpandActivity` because Android 10+ blocks background reads.
5. **No new dependencies without the maintainer's approval.** Everything is in `gradle/libs.versions.toml`.
6. **Original design**: PromptDroid is inspired by the features of an existing text expander. Do not copy that app's name, art, icons, copy or layouts.

## 2. Commits & CI
- **Commit prefix**: Every commit message starts with a type tag: `(feat)`, `(fix)`, `(doc)`, `(chore)`, `(test)`, `(refactor)`, `(security)` or `(perf)`. The pull request title too, since it becomes the squash commit.
- **No AI attribution**: No `Co-Authored-By:` trailers for AI tools and no "Generated with …" footers in commits or PR descriptions. CI refuses them (`scripts/check-commit-messages.mjs`).
- **Tests in every commit**: Each commit adds or updates a test (`engine/src/test/`, or `scripts/*.test.mjs` for tooling) and keeps `./gradlew :engine:test` green.
- **Ledger**: Each commit adds a row to `documentation/AUDIT_LEDGER.md` and updates any document it makes stale.
- **Secrets**: The signing keystore and its passwords exist only as GitHub Actions secrets. Never commit a keystore, a password, or a decoded copy of one. `.gitignore` blocks `*.jks` and `*.keystore`.

## 3. Review & Findings
- **Fresh-session review**: Every pull request is reviewed before merge by a person or a session that did not write it (`/review-pr <number>` in a new Claude Code session). The author never counts as the reviewer.
- **Reviews are recorded in the PR description**: Every pull request description has a `## Reviews` section with one numbered item per review round: the commits it covered, what it found, and for each finding the commit that fixed it and its test (or the issue it became). Reviewers and authors update it as rounds happen; it is complete before the maintainer is asked to merge. Findings are not posted as PR comments. A security problem someone could exploit is the one exception: it stays out of the public description and goes to the maintainer privately, and the item says only that one was reported. The Commit Message Check refuses a description without it.
- **Merge needs the maintainer's yes.** Agents never merge on their own.
- **File every finding**: Anything found and not fixed in the same PR becomes a GitHub issue before the session ends, in the format of `.github/ISSUE_TEMPLATE/finding.md` (`**Status:**`, `**Where:**` permalink, what goes wrong, `**Fix direction:**`), labelled `bug`, `enhancement` or `documentation`. List the numbers in the final message. Chat is not a record.
- **Caller audit**: If a change adds a side effect to an existing function (it stores, records, sends or clears something), list every caller and confirm each one wants it. `LibraryRepository.update` is reached from the screens and from the service.
- **Fixes start with a failing test**: A `(fix)` commit adds a test that fails without the fix. A behaviour promised in the README has a test that would fail if it broke, where it can be tested off-device.

## 4. Repository Map
- `engine/` — Pure Kotlin/JVM: `Model` (Library, Snippet, Folder, Settings), `Matcher` (keyword index, suggestions, search), `TemplateParser`, `Variables` (the variable registry and its generated guide), `Renderer` (variables and fill-in fields), `DateSpec`, `MathEval`, `Transforms`, `Selection` (which template), `Csv`, `Backup`, `LibraryOps`.
- `app/.../assistant/` — the snippet assistant's Android side: `AssistantStore` (settings and the Keystore-encrypted key, outside `library.json`), the disclosure and settings screens, and the editor's `AssistantDialog`. It may not use accessibility, the clipboard, `LibraryRepository` or logging.
- `engine/.../assistant/` — the snippet assistant's pure logic: `EndpointPolicy` (which addresses may be used, and how), `OpenAiClient` (an OpenAI-compatible client on `HttpURLConnection`), `AssistantSettings` and `AssistantGate` (off by default; the only way to get a client, and only after consent), `AssistantRequest` (everything a request can carry), `ProposalParser`, `ProposalDiff` and `ProposalReview` (a proposal is only shown until the user approves it).
- `app/` — Android: `service/ExpanderService` (watch, match, replace), `service/SuggestionOverlay`, `service/QuickAccessTileService`, `ui/ExpandActivity` (template pick, forms, contact, clipboard), `ui/QuickAccessActivity`, `ui/MainActivity` and its screens, `data/LibraryRepository` (the one in-memory library, saved to `library.json`).
- `documentation/` — `ARCHITECTURE.md`, `AUDIT_LEDGER.md`, `ASSISTANT.md` (snippet assistant spec and threat model) and `VARIABLES.md` (the variable guide, generated from `Variables`; update with `./gradlew :engine:test -Dpromptdroid.writeDocs=true`).
- `.github/workflows/build.yml` — Tests, then a signed release APK (debug until the signing secrets exist); a `v1.2.0` tag publishes a GitHub Release and each push to `main` updates the `main-latest` pre-release in place (`scripts/release-plan.mjs` decides which; `scripts/publish-main-prerelease.sh` publishes it); `check-messages.yml` — commit and PR message rules, and the PR description's Reviews section.
- `AGENTS.md` holds the rules; `CLAUDE.md` loads it with `@AGENTS.md` and adds Claude Code specifics, so no rule is written twice.
