# CLAUDE.md — Fast-Context Guide

The engineering rules for every AI coding tool are in `AGENTS.md`, loaded here so they are written once:

@AGENTS.md

What follows is specific to Claude Code.

## Quick Commands
- **Engine tests**: `./gradlew :engine:test`
- **Debug APK**: `./gradlew :app:assembleDebug` (needs the Android SDK; output in `app/build/outputs/apk/debug/`)
- **Signing key (once)**: `BACKUP_DIR=<new folder outside the repo> scripts/create-signing-key.sh` makes that folder, saves the key and its passwords to it first, then stores the key in repo secrets, and refuses to replace an existing key or backup. It never prints a password.
- **Preview key (once, issue #102)**: `KEY_KIND=preview BACKUP_DIR=<new folder outside the repo> scripts/create-signing-key.sh` does the same for the separate preview key, in `PV_` secrets, and refuses to replace an existing one. It is never the release key.
- **Signed release APK**: built by CI (`.github/workflows/build.yml`) from repository secrets. Locally, set `TH_KEYSTORE_PATH`, `TH_KEYSTORE_PASSWORD`, `TH_KEY_ALIAS`, `TH_KEY_PASSWORD` and run `./gradlew :app:assembleRelease`.
- **Secrets scan**: `node scripts/check-secrets.mjs` (tracked files) or `node scripts/check-secrets.mjs origin/main..HEAD` (each commit)
- **Message check**: `node scripts/check-commit-messages.mjs origin/main..HEAD`; its tests: `npm ci --ignore-scripts && node --test scripts/*.test.mjs` (`npm ci` installs `yaml`, the pinned package the workflow policy test parses with; install scripts stay off)
- **Review a pull request (in a session that did not write it)**: `/review-pr <number>`
- **Work through open issues**: `/resolve-issues` (or `/resolve-issues 81 82`) checks each issue against `main`, closes the ones already fixed, and builds the rest in grouped pull requests (AGENTS.md §3, **Issue work**)

## Pre-Commit Checklist
1. **Skeptical audit**: Is the logic in `:engine` with a test? Could an existing engine function do it?
2. **Caller audit**: Any new side effect in an existing function? List its callers (AGENTS.md §3).
3. **Security**: No password fields touched, no new permission, no network outside `assistant` packages (`node scripts/check-assistant-boundary.mjs`), no secret in the repo.
4. **Docs**: A row in `documentation/AUDIT_LEDGER.md`; README and `ARCHITECTURE.md` still true.
5. **Message**: `(type) Description`, with no AI attribution trailer or footer.
