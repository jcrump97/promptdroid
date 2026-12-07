# Going Public

The repository became public on December 3, 2026. This is what was checked and changed so that the code is safe to show and the APKs are safe to install, and what is left: repository settings that only the maintainer should change.

States were read through the GitHub API on December 4, 2026. "Couldn't read" means the API refused that setting to the session that wrote this, so it needs a look in Settings.

## 1. Nothing secret in the history

- [x] **Git history:** every commit on every branch, tag and pull request (71 commits) holds no keystore, key file, signing backup, token, password or encoded key. The only binary file ever committed is the Gradle wrapper jar, which CI validates against Gradle's published checksums (`setup-gradle`).
- [x] **Actions logs:** all 80 runs' logs. The signing secrets show only as `***`. (The key alias is a secret and equals the repository name, so the logs also mask `promptdroid` in paths; that is cosmetic.)
- [x] **Artifacts and releases:** artifacts hold only the APK and its `.sha256` (`dist/*.apk`, `dist/*.apk.sha256`). Releases hold the signed APK of each `v*` tag and its checksum; the `main-latest` pre-release is no longer updated (issue #86).
- [x] **From now on:** `scripts/check-secrets.mjs` scans the tracked files on every build and every commit of every pull request (section 3).

No secret needs rotating.

## 2. Workflows, audited

- [x] No `pull_request_target` or `workflow_run` trigger, so a fork's pull request never runs with this repository's secrets or a write token.
- [x] Least-privilege tokens: both workflows default to `contents: read` (the message check adds `pull-requests: read`); only the `release` job gets `contents: write`.
- [x] No script injection: PR titles, descriptions, branch names and job outputs reach shell scripts only through `env:`, never inside `run:`.
- [x] **Fixed here:** actions were referenced by moveable tags (`@v4`, `@v5`). They are pinned to full commit SHAs.
- [x] **Fixed here:** `actions/checkout` left the job token in `.git/config`, readable by Gradle and every later step. Every checkout sets `persist-credentials: false`.
- [x] **Fixed here:** pull requests from branches of this repository were built and signed with the release key, and the signed APK was kept as a public artifact. Only `v*` tags are signed now, in a tag-only job that runs no tests (issue #86); everything else, `main` included, is a debug build. This gate is in the committed workflow, so it doesn't stop someone with write access who pushes an edited workflow on a branch or tag: repository secrets reach that too. Settings 4 to 6 close that together: the environment keeps the key to `v*` tags, and the rulesets let only the accounts on their bypass list (you) update `main` or push `v*` tags. Requiring a pull request and checks isn't enough on its own, since that doesn't decide who can merge; setting 6's Restrict updates does. Each setting alone leaves a way in (without the `main` ruleset, a collaborator can push an edited workflow straight to `main`). An account on the bypass list still gets past the rulesets, so keep that account's sign-in and tokens tight; required reviewers on the `release` environment would add a check even for it, at the cost of approving every signed build.
- [x] **Fixed here:** these rules were checked by reading the workflows as text, and four review rounds of PR 98 got past that with other YAML spellings. `scripts/workflow-policy.test.mjs` now parses each workflow with `yaml` (a pinned, test-only package) and fails CI unless: every workflow has a read-only top-level `permissions:`, and only the `release` job holds `contents: write`; every action is `actions/checkout`, `actions/setup-java`, `gradle/actions/setup-gradle`, `actions/upload-artifact` or `actions/download-artifact`, pinned to a commit SHA, and every checkout sets `persist-credentials: false`; only the `signed` job reads a signing secret; Gradle runs only in build.yml and `gh` only in the `release` job; and the file is one clean YAML document, with no anchors, aliases or tags (AGENTS.md §2, **Workflow rules**).
- [x] **Fixed here:** any `v*` tag produced a signed release, whatever branch its commit was on. A release tag must point at a commit on `main` (`scripts/check-tag-on-main.sh`). Like the signing gate, a tag on a commit that edits the workflow can skip it; the tag ruleset (setting 5) decides who can push `v*` tags at all.

## 3. What protects people who install the app (in CI)

- [x] **Certificate pin:** `scripts/verify-apk.mjs` fails a signed build with more than one signer or a certificate other than `.github/release-cert-sha256.txt` (`CN=PromptDroid`, the v1.0.0 certificate).
- [x] **No debug flags:** a signed build that is debuggable fails.
- [x] **Privacy promise:** any build that asks for a permission other than `INTERNET` fails. `INTERNET` is for the opt-in snippet assistant alone (merged after this checklist was first written; `scripts/check-assistant-boundary.mjs` keeps network code inside it). The only other permission allowed is the one androidx.core declares for the app's own receivers.
- [x] **Checksums:** every APK is published with `<apk>.sha256`, and release notes give the APK and certificate SHA-256. The release job checks the file before uploading, which catches a damaged download between jobs; it isn't tamper protection, since the checksum comes in the same artifact. The certificate pin is the tamper check.
- [x] **Verify your download:** the README gives the fingerprint and the AppVerifier, `apksigner`, PowerShell and `sha256sum` steps; a test keeps that fingerprint equal to the pinned one.
- [x] **No main pre-release:** since issue #86, a push to `main` publishes nothing. The Releases page still offers three kinds of untested build, all as pre-releases and never as Latest: the frozen `main-latest` until it is deleted (setting 15); release candidates (`v1.2.1-rc.1` tags), which are signed and built from `main` but not yet a tested release; and pull request previews (`Preview PR <N>`, issue #102), a separate `.preview` app signed with the preview key, never the release key, built from a labelled pull request's branch in this repository.
- [x] **Secrets scan:** every build and every pull request commit (section 1).
- [x] **SECURITY.md:** how to report a problem privately and which version is supported.

## 4. Settings for the maintainer

None of these were changed; each is a choice for the maintainer. In order of what matters most: 1 to 6 before the next release.

| # | Setting | State | Where, and what to set |
| --- | --- | --- | --- |
| 1 | Secret scanning | Off | Settings › Code security › Secret Protection: turn on (free for public repositories) |
| 2 | Push protection | Off | Same page: turn on, so GitHub refuses a push that holds a known token |
| 3 | Private vulnerability reporting | Off | Settings › Code security › Private vulnerability reporting: turn on. `SECURITY.md` sends reporters there; until it's on, they can only ask for a private advisory in a details-free issue |
| 4 | Signing secrets in an environment | Repository secrets | Create an environment `release` whose deployment tags are `v*`, and move the four `TH_` secrets into it. Then the key can't reach any other ref even if a workflow is edited on a branch. It matters most because the signing gate in `build.yml` only binds the committed workflow. Needs a follow-up workflow change (`environment: release` on the signed job, which runs only for `v*` tags), offered separately; do it with settings 5 and 6 |
| 5 | Protect release tags | No tag ruleset | New tag ruleset for `v*`: restrict creation, updates and deletion to you (bypass list). It doesn't cover the old `main-latest` tag, which doesn't match `v*`: anyone with write access can still move or delete it. Nothing moves it any more (issue #86); setting 15 deletes it |
| 6 | Protect `main` | No branch protection or ruleset | Settings › Rules › Rulesets › New branch ruleset for `main`: require a pull request, require the status checks `build` and `check-messages`, turn on Restrict updates (only the bypass list can update `main`, so nobody else can merge a change to the workflows), block force pushes and deletion. Leave yourself on the bypass list, since there is no second reviewer who could approve |
| 7 | Approval for fork pull request workflows | Couldn't read | Settings › Actions › General: "Require approval for all external contributors" |
| 8 | Default workflow permissions | Couldn't read | Same page: "Read repository contents and packages permissions", and untick "Allow GitHub Actions to create and approve pull requests". Both workflows already ask for what they need |
| 9 | Allowed actions | Couldn't read | Same page: allow only actions by GitHub and `gradle/actions`, and tick "Require actions to be pinned to a full-length commit SHA" |
| 10 | Dependabot alerts | Couldn't read | Settings › Code security: turn on the dependency graph and Dependabot alerts |
| 11 | Dependabot security updates | Off | Optional. Its pull requests fail the commit message and Reviews checks unless they are rewritten, so alerts alone may suit better |
| 12 | Code scanning | Not set up | Optional: Settings › Code security › Code scanning › CodeQL, default setup (supports Kotlin) |
| 13 | Who can push and release | Couldn't read | Settings › Collaborators: only you should have write access, since write access can push tags and run workflows with the secrets |
| 14 | v1.0.0 checksum | The release predates checksums | Optional: the README gives v1.0.0's SHA-256 inline. Adding `promptdroid-1.0.0.apk.sha256` to that release as well would let `sha256sum -c` work for it; its certificate already matches the pin |
| 15 | Delete the `main-latest` release and tag | Frozen since issue #86: nothing updates them | Optional, and one-way: deleting them can't be undone, so it waits for its pre-flight and your yes. Until then, anyone in Obtainium with **Include prereleases** on still sees `main-latest` as a pre-release, until the next tag gives them a newer one. Releases › the release on tag `main-latest` › Delete, then delete the `main-latest` tag (Tags › `main-latest` › Delete) |

Already fine: the wiki is off, Discussions are off, and forking is allowed (forks get no secrets).

## 5. Proposed, needing the maintainer's approval

Each adds an action or a dependency, so none is in the workflows yet (AGENTS.md §1).

- **Build provenance** (`actions/attest-build-provenance`): signs a statement that an APK was built by this workflow from a given commit; anyone can check it with `gh attestation verify promptdroid-1.0.0.apk --repo jcrump97/promptdroid`. Needs `id-token: write` and `attestations: write` on the build job, so as the workflows stand it would fail `scripts/workflow-policy.test.mjs` twice: the action isn't on its list, and only the `release` job may write. Adding it means changing that test first (AGENTS.md §2, **Workflow rules**).
- **Dependency review** (`actions/dependency-review-action`): fails a pull request that adds a dependency with a known vulnerability. Needs the dependency graph (setting 10). It isn't on the action list, so it too would fail `scripts/workflow-policy.test.mjs` until that list is changed.
- **Gradle dependency verification** (`gradle/verification-metadata.xml`, no new tool): Gradle refuses any dependency or plugin whose checksum changed. It matters because Gradle and its plugins run while the signing key is decoded.
- **Dependabot version updates** (`.github/dependabot.yml`, no new tool): keeps the pinned action SHAs and the Gradle dependencies current; its pull requests need a `(chore)` commit prefix and a Reviews section before they can merge.
