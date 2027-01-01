# PromptDroid

A private text expander for Android. Type a short keyword like `,addr` in any app and it becomes your full address. It works with any keyboard, on-screen or connected, and keeps everything on your phone unless you turn on the optional prompt assistant, which sends the prompt you're editing to a server you choose.

## Install

1. On the phone, open the repository's **Releases** page. The newest signed version is marked **Latest**: download its `.apk`. (Each run of the **Build** workflow also keeps a debug APK as the `promptdroid-apk-debug` artifact, for trying a change; it's signed with a throwaway key, so it can't install over a release.)
2. Open the downloaded `promptdroid-<version>.apk`. Allow your browser or file manager to install apps when Android asks.
3. Open **PromptDroid**. The banner at the top takes you to Accessibility settings: choose **PromptDroid** and turn it on.
4. **Android 13 and later:** if that switch is greyed out or says the setting is restricted, go to Settings › Apps › PromptDroid, tap the **⋮** menu, choose **Allow restricted settings**, then go back to step 3. Android does this for every app installed from a file.

Updates install over the old version and keep your prompts, as long as they come from this repository's builds (they are signed with the same key).

The app was first built as Typing Hero. A Typing Hero build installs as a separate app, so to move your snippets: turn off Typing Hero under Accessibility (otherwise both apps expand the same keywords), then in Typing Hero open Settings and tap **Back up**, install PromptDroid, tap **Restore** in its Settings and pick that file, then uninstall Typing Hero.

## Verify your download

From the release after v1.0.0, every APK on the Releases page has a `.sha256` file beside it, and a release's notes repeat the APK's SHA-256 and the signing certificate's. v1.0.0 came out before checksums: its `promptdroid-1.0.0.apk` has SHA-256 `a80a6a9c4530ec221fddbf7ba3532fc4bd36cf144d05f6a96761431d8d26bf0a`. Every signed build is signed with one key, whose certificate has this SHA-256 fingerprint (also in `.github/release-cert-sha256.txt`; CI refuses to publish a signed build with any other):

```
C4:E7:E8:19:1E:74:38:00:EA:EC:B4:76:E7:1A:41:33:10:E0:F4:56:9A:6F:6E:B6:65:97:16:62:87:77:C7:01
```

- **The certificate, on the phone:** after installing, open the app AppVerifier (on F-Droid), pick PromptDroid (`io.github.jcrump97.promptdroid`) and compare its SHA-256 with the line above. A different value means the APK wasn't built here: uninstall it.
- **The certificate, on a computer:** `apksigner verify --print-certs promptdroid-<version>.apk` (Android SDK build-tools). `Signer #1 certificate SHA-256 digest` must be the value above, in lower case without colons.
- **The file, on Windows (PowerShell):** `(Get-FileHash .\promptdroid-<version>.apk -Algorithm SHA256).Hash` must match the first word of `promptdroid-<version>.apk.sha256`, ignoring case. On macOS or Linux: `sha256sum -c promptdroid-<version>.apk.sha256` (`shasum -a 256 -c` on macOS).
- **The file, for v1.0.0** (no `.sha256` file): compare the output of `(Get-FileHash .\promptdroid-1.0.0.apk -Algorithm SHA256).Hash`, or `sha256sum promptdroid-1.0.0.apk` (`shasum -a 256` on macOS), with the APK SHA-256 for v1.0.0 at the top of this section, ignoring case.

The checksum shows the file arrived intact; the certificate shows it was signed with this project's key. Once PromptDroid is installed, Android itself refuses an update signed with any other key.

## Using it

- **Prompts** have a keyword, optional name and folder, and one or more versions of text. With several versions, PromptDroid uses the first, asks you, picks at random, or takes turns. A prompt that gets its second version (from **Add version** or the assistant) while set to use the first switches to asking you, so every version can be picked; any other choice is kept.
- **Expanding** happens as you type the keyword's last character, with the on-screen keyboard or a connected one. Deleting back to a keyword never expands it. A keyword that starts another one (`,a` and `,addr`), or sits inside it, expands first, so the editor warns you when one of yours would cut another off.
- **Case follows you:** typing `,ADDR` gives the text in capitals, `,Addr` capitalizes the first letter. Turn on *Match case exactly* to switch this off.
- **Suggestions** appear above the field as you type the start of a keyword, or below it when there's no room above. Tap one to insert it. They go away when the page scrolls or focus moves. In Settings you can keep them always above or always below the field and set how far from it they sit, from 0 to 200 dp (4 dp unless you change it); they never go off the top or bottom of the screen.
- **Quick Access** searches all prompts and inserts one at the cursor. Open it from the accessibility shortcut button, or add the **PromptDroid** tile to Quick Settings. If the service is off or no text field has focus, it copies the prompt instead, the same way it would insert it: it follows the prompt's version mode and asks for any fill-ins, contact or clipboard first.
- **Actions** are built-in keywords that run a task instead of expanding. Type `,ns` after some text in any field, with a space before it (or a new line, or nothing at the start of the field) and a space after it, and PromptDroid removes `,ns` and that space and opens the editor with that text as a new prompt's template, trimmed; give the prompt a keyword of its own and save. A field holding more than 100,000 characters is left as it is, `,ns` included, with a message saying why, and so is any field while PromptDroid's editor may still be open: open PromptDroid and save or close the prompt there first. Without a space on each side it never runs, so text such as `Sydney,NSW` or `milk,ns` is typed as it is. Action keywords work in any case (`,NS` and `,Ns` too): *Match case exactly* is a prompt's own setting, so it doesn't apply to them. Action keywords are reserved: a prompt can't take one (the editor refuses it), though a keyword that only ends in one, such as `x,ns`, is fine; one saved before `,ns` existed, or restored from a backup, never expands, and one that expands while `,ns` is typed, so the action can't run (a keyword like its start, `,n` or `,`, or `n`, since the comma before it ends a word, or one kept from an older version that holds a space or line break before `,n` or `,ns`; its own case and whole-word settings count); both are marked "clashes with built-in ,ns" in the list and the editor says why until they get another keyword, and `,ns` in a field holding nothing else shows a message asking for some text first and changes nothing.
- **Import and export** CSV (`keyword,name,folder,template,mode,case_sensitive,enabled,word_boundary,transforms`; one row per version) and **back up / restore** everything as JSON, from Settings. Only keyword and template are required, so other apps' CSVs import too; a keyword with several rows and no mode the app reads asks which version to use. A Typing Hero CSV export keeps its folders, the order of each snippet's versions (Position) and whether it asks which version to use (MANUAL). Its default date and time and its form fields become PromptDroid's `{date}`, `{time}` and `{input:...}`; `{clipboard}` and `{cursor}` work as they are, and any other braces in the text are typed as written. PromptDroid has no auto-send yet, so `{send}` is removed and the import says how many snippets had it. A Typing Hero date or time with a custom pattern isn't converted yet: it's typed as written, and the import says how many snippets have one. Prompts that share a keyword come back from a CSV as one prompt, so use a backup to move a whole library. A row whose keyword is a built-in action's (`,ns`) is skipped, like one the app can't read. A keyword can't contain a space, tab, line break or other whitespace, wherever a prompt comes from: the editor refuses one, and a backup restore or CSV import holding one names those keywords and offers to replace each run of whitespace with a hyphen (`my sig` becomes `my-sig`), or cancel and change nothing. A keyword that then matches another one, or blocks `,ns`, is restored or imported anyway and marked in the list for a new keyword; an imported one never replaces the prompt it matches, and is skipped if you already have it with the same text, so importing a file twice adds nothing new. A prompt that already has such a keyword (restored before this rule) stays in your library, and the editor asks for a new keyword before saving it again. A file where most rows can't be read is refused. If the app's own prompt file is ever damaged, the prompt list offers to restore what can still be read and to save a copy of the file.

### Folder AI settings

Restore, and recovering a library file that couldn't be read, list every folder setting and prompt that would be opened further to the AI, and ask before they replace anything. A CSV import never sets folder permissions, and asks the same way if it would add or move a prompt where the AI gets more.

Tap a folder in Settings to set what the planned AI chat may do with its prompts: Visibility (Hidden or Visible), Read, Create, Change and Delete. The chat isn't available yet, and these settings don't change the editor's prompt assistant. A new folder starts Hidden, and so does every folder after an update or a restore of an older backup. The Examples folder of a fresh install starts Visible with titles only. Prompts in no folder are always Hidden.

## Variables

Put these in a prompt's text. The in-app **Variable guide** (ⓘ) has the same list.

| Type | What it does |
| --- | --- |
| `{date}` `{time}` `{datetime}` | Today and now. Add a pattern: `{date:yyyy-MM-dd}`, `{time:HH:mm}` |
| `{date:+3d}` `{date:-2w:MMM d}` | Shift by `s m h d w M y`; combine: `{date:+1M som}` |
| `som eom sow eow soy eoy today` | Start or end of month, week, year |
| `{date:next-fri}` `{date:last-mon}` | Next or last weekday |
| `{daterange:today..+6d:MMM d}` | Two dates with a dash between |
| `{clipboard}` | What you last copied |
| `{cursor}` | Where the cursor ends up |
| `{contact}` `{contact:first}` `{contact:last}` `{contact:phone}` | Pick a contact when expanding |
| `{math:2*(3+4)}` `{math:10/3:2}` | Math, optionally rounded |
| `{input:Name=Sam}` | Fill-in text box with a default |
| `{choice:Size=S;M;L}` | Pick one option |
| `{toggle:PS=P.S. call me}` | Switch that adds text when on |
| `{random:a;b;c}` | One option at random |
| `{snippet:,sig}` | Another prompt's text |
| `{clipboard\|trim\|upper}` | Transforms: `upper lower title sentence capitalize trim camel snake kebab nospace reverse urlencode` |
| `{{` `}}` | A literal brace. Inside a variable, `\;` `\:` `\|` `\}` keep those characters as text |

Fill-ins with the same label share one answer, and fill-ins work inside math: `{math:{input:Bill=50}*0.2:2}`.

## Prompt assistant

An optional assistant drafts new prompts and edits existing ones with a language model on a server you choose: one on your own network, like LM Studio, or any OpenAI-compatible service over HTTPS. It is off by default. Turning it on in **Settings > Prompt assistant** shows what it sends first: only the prompt you're editing, your instruction, the system prompt and PromptDroid's variable guide. It never sends your other prompts, your clipboard or anything typed in other apps, and it never acts in other apps. Its answer is shown as changes; **Approve** copies it into the editor and nothing is saved until you tap **Save**. The API key, if you use one, is encrypted on the phone and left out of backups. Details: `documentation/ASSISTANT.md`.

To use LM Studio on a computer on the same Wi-Fi:

1. In LM Studio, load a model, open **Developer**, start the server and turn on **Serve on Local Network**. Note the address it shows, like `http://192.168.1.50:1234`.
2. On the phone, open **Settings > Prompt assistant**, turn it on and read the page that opens, then tap **Agree and turn on**.
3. Enter the address as the **Base URL** (`/v1` is added if you leave it off), tap **Fetch models**, pick the model and tap **Save**.
4. In a prompt, tap **Ask the assistant**, say what you want, and review the changes.

Plain `http://` works only for addresses on your own network, and the app warns that it is unencrypted. Anything else needs `https://`.

## Not in this version

Auto-send after expanding, keyboard actions after expanding (like pressing Enter), and cloud sync are planned for a later version.

## Privacy

PromptDroid's only network use is the prompt assistant, which is off until you turn it on and agree to what it sends (see above). CI fails any build that asks for a permission other than the assistant's `INTERNET` and androidx's permission that keeps the app's own receivers private. The accessibility service reads the text field you are typing in to find keywords and never reads password fields. Nothing is stored except your prompts, settings and how often each prompt is used.

A few apps refuse text typed in by an accessibility service. There PromptDroid pastes the expansion instead, then clears the clipboard so the prompt doesn't stay there. On Android 9 and lower it puts back what you had copied. On Android 10 and later it usually can't read your clipboard, so what you had copied before is lost.

To report a security problem, see [SECURITY.md](SECURITY.md); please don't open a public issue for one.

## Signing

CI signs release APKs with a key kept in the repository's Actions secrets (`TH_KEYSTORE_BASE64`, `TH_KEYSTORE_PASSWORD`, `TH_KEY_ALIAS`, `TH_KEY_PASSWORD`). To create them once, run on a computer with a JDK, `openssl` and the GitHub CLI signed in (macOS, Linux, or Git Bash or WSL on Windows):

```
BACKUP_DIR=~/promptdroid-key scripts/create-signing-key.sh
```

On Windows, from PowerShell in the repository folder (Git for Windows provides `bash.exe` and `openssl`; the JDK and the GitHub CLI must be on `PATH`):

```
$env:BACKUP_DIR = "$HOME\promptdroid-key"; & "$env:ProgramFiles\Git\bin\bash.exe" scripts/create-signing-key.sh
```

`BACKUP_DIR` must be a new folder outside the repository; the script makes it and saves the key (`promptdroid-release.jks`) and its alias and passwords (`promptdroid-signing.txt`) there, readable only by you, before it sets any secret. GitHub never shows a secret again, so that backup is the only copy you can get back: move both files into your password manager, then delete the folder. Without the key, a new build can't install over the app.

To publish a release, push a version tag from `main`, for example `git tag v1.0.0 && git push origin v1.0.0`. The Build workflow builds the APK signed with that key, names it `promptdroid-1.0.0.apk` (Android shows `1.0.0` as the version) and attaches it to a GitHub Release for the tag. A tag that isn't a version like `v1.0.0`, a tag on a commit that isn't on `main`, or a tag pushed before the secrets exist, fails the run with the reason and publishes nothing. After adding the secrets, open that failed run in the Actions tab and choose **Re-run all jobs**; pushing the same tag again starts nothing.

To offer a release candidate first, push a tag like `v1.2.1-rc.1` from `main` (then `-rc.2` and so on, and `v1.2.1` for the release itself). It's built and signed the same way and published as a GitHub **pre-release**, never as Latest. In Obtainium, an app with **Include prereleases** on gets release candidates as well as releases; with it off (the default), it skips them and waits for the release. A candidate is signed with the release key, so it installs over the last release, and the release installs over the candidate. Going back from a candidate to the last release (or turning **Include prereleases** off before the release ships) means backing up your prompts in Settings and uninstalling first, because each build has a higher build number and Android refuses an older one.

Only `v*` tag builds are signed with that key, in a job of their own that starts after the tests pass and runs none itself, with a fresh checkout and no build cache. Pushes and pull requests to `main` build only a debug APK, as does a run started by hand on a branch; a push to any other branch starts nothing until its pull request. A run started by hand on a `v*` tag is a tag build, so it's signed the same way, and published only if that tag has no release yet: the workflow only creates a release, so on a tag that has one the publish step fails and the release stays as it was. So neither code nobody has reviewed yet nor the tests that run on every push ever run beside the release key.

Every push to `main` or a `v*` tag, and every pull request to `main`, runs the tests and produces a **debug** APK (`…-debug.apk`) as the `promptdroid-apk-debug` artifact, for trying the app. Each debug build is signed with a different throwaway key, so uninstall the old app before installing another debug build or a signed one (back up your prompts first in Settings). Each signed release installs over any older signed one; going back to an older release means backing up and uninstalling first, because Android refuses a lower build number. Pushes to `main` used to update a signed `main-latest` pre-release; nothing updates it any more (issue #86), and since it was signed with the same key, the next release installs over it.

## Building

`./gradlew :engine:test` runs the engine tests; `./gradlew :app:assembleDebug` builds a debug APK with the Android SDK installed. Release builds are signed in CI from repository secrets. See `CLAUDE.md` and `AGENTS.md` for the project rules.

## License

Copyright (C) 2026 Jonathan Crump Jr.

PromptDroid is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version (SPDX `GPL-3.0-or-later`). It comes with no warranty. The full terms are in [LICENSE](LICENSE). Anyone who distributes PromptDroid, changed or not, must make its source code available to the people they distribute it to, under the GPL, version 3 or later (GPLv3 section 6).

The libraries the app is built on (AndroidX, Jetpack Compose, Kotlin and kotlinx) are under the Apache License 2.0, which can be combined with GPL-3.0. The script tests also use `yaml` (ISC licence), which isn't part of the app.
