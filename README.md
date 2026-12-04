# PromptDroid

A private text expander for Android. Type a short keyword like `,addr` in any app and it becomes your full address. It works with any keyboard, on-screen or connected, and keeps everything on your phone.

## Install

1. On the phone, open the repository's **Releases** page. The newest signed version is marked **Latest**; **PromptDroid main** is a pre-release with the newest build of `main`, updated on every merge. Download the `.apk` from either. (Each run of the **Build** workflow also keeps its APK as the `promptdroid-apk` artifact.)
2. Open the downloaded `promptdroid-<version>.apk`. Allow your browser or file manager to install apps when Android asks.
3. Open **PromptDroid**. The banner at the top takes you to Accessibility settings: choose **PromptDroid** and turn it on.
4. **Android 13 and later:** if that switch is greyed out or says the setting is restricted, go to Settings › Apps › PromptDroid, tap the **⋮** menu, choose **Allow restricted settings**, then go back to step 3. Android does this for every app installed from a file.

Updates install over the old version and keep your snippets, as long as they come from this repository's builds (they are signed with the same key).

The app was first built as Typing Hero. A Typing Hero build installs as a separate app, so to move your snippets: turn off Typing Hero under Accessibility (otherwise both apps expand the same keywords), then in Typing Hero open Settings and tap **Back up**, install PromptDroid, tap **Restore** in its Settings and pick that file, then uninstall Typing Hero.

## Using it

- **Snippets** have a keyword, optional name and folder, and one or more versions of text. With several versions, PromptDroid uses the first, asks you, picks at random, or takes turns.
- **Expanding** happens as you type the keyword's last character, with the on-screen keyboard or a connected one. Deleting back to a keyword never expands it. A keyword that starts another one (`,a` and `,addr`), or sits inside it, expands first, so the editor warns you when one of yours would cut another off.
- **Case follows you:** typing `,ADDR` gives the text in capitals, `,Addr` capitalizes the first letter. Turn on *Match case exactly* to switch this off.
- **Suggestions** appear above the field as you type the start of a keyword. Tap one to insert it. They go away when the page scrolls or focus moves.
- **Quick Access** searches all snippets and inserts one at the cursor. Open it from the accessibility shortcut button, or add the **PromptDroid** tile to Quick Settings. If the service is off or no text field has focus, it copies the snippet instead, the same way it would insert it: it follows the snippet's version mode and asks for any fill-ins, contact or clipboard first.
- **Import and export** CSV (`keyword,name,folder,template,mode,case_sensitive,enabled,word_boundary,transforms`; one row per version) and **back up / restore** everything as JSON, from Settings. Only keyword and template are required, so other apps' CSVs import too. A Typing Hero CSV export keeps its folders, the order of each snippet's versions (Position) and whether it asks which version to use (MANUAL). Its default date and time and its form fields become PromptDroid's `{date}`, `{time}` and `{input:...}`; `{clipboard}` and `{cursor}` work as they are, and any other braces in the text are typed as written. PromptDroid has no auto-send yet, so `{send}` is removed and the import says how many snippets had it. A Typing Hero date or time with a custom pattern isn't converted yet: it's typed as written, and the import says how many snippets have one. Snippets that share a keyword come back from a CSV as one snippet, so use a backup to move a whole library. A file where most rows can't be read is refused. If the app's own snippet file is ever damaged, the snippet list offers to restore what can still be read and to save a copy of the file.

## Variables

Put these in a snippet's text. The in-app **Variable guide** (ⓘ) has the same list.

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
| `{snippet:,sig}` | Another snippet's text |
| `{clipboard\|trim\|upper}` | Transforms: `upper lower title sentence capitalize trim camel snake kebab nospace reverse urlencode` |
| `{{` `}}` | A literal brace. Inside a variable, `\;` `\:` `\|` `\}` keep those characters as text |

Fill-ins with the same label share one answer, and fill-ins work inside math: `{math:{input:Bill=50}*0.2:2}`.

## Snippet assistant

An optional assistant drafts new snippets and edits existing ones with a language model on a server you choose: one on your own network, like LM Studio, or any OpenAI-compatible service over HTTPS. It is off by default. Turning it on in **Settings > Snippet assistant** shows what it sends first: only the snippet you're editing, your instruction, the system prompt and PromptDroid's variable guide. It never sends your other snippets, your clipboard or anything typed in other apps, and it never acts in other apps. Its answer is shown as changes; **Approve** copies it into the editor and nothing is saved until you tap **Save**. The API key, if you use one, is encrypted on the phone and left out of backups. Details: `documentation/ASSISTANT.md`.

To use LM Studio on a computer on the same Wi-Fi:

1. In LM Studio, load a model, open **Developer**, start the server and turn on **Serve on Local Network**. Note the address it shows, like `http://192.168.1.50:1234`.
2. On the phone, open **Settings > Snippet assistant**, turn it on and read the page that opens, then tap **Agree and turn on**.
3. Enter the address as the **Base URL** (`/v1` is added if you leave it off), tap **Fetch models**, pick the model and tap **Save**.
4. In a snippet, tap **Ask the assistant**, say what you want, and review the changes.

Plain `http://` works only for addresses on your own network, and the app warns that it is unencrypted. Anything else needs `https://`.

## Not in this version

Auto-send after expanding, keyboard actions after expanding (like pressing Enter), and cloud sync are planned for a later version.

## Privacy

PromptDroid's only network use is the snippet assistant, which is off until you turn it on and agree to what it sends (see below). The accessibility service reads the text field you are typing in to find keywords and never reads password fields. Nothing is stored except your snippets, settings and how often each snippet is used.

A few apps refuse text typed in by an accessibility service. There PromptDroid pastes the expansion instead, then clears the clipboard so the snippet doesn't stay there. On Android 9 and lower it puts back what you had copied. On Android 10 and later it usually can't read your clipboard, so what you had copied before is lost.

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

To publish a release, push a version tag from `main`, for example `git tag v1.0.0 && git push origin v1.0.0`. The Build workflow builds the APK signed with that key, names it `promptdroid-1.0.0.apk` (Android shows `1.0.0` as the version) and attaches it to a GitHub Release for the tag. A tag that isn't a version like `v1.0.0`, or a tag pushed before the secrets exist, fails the run with the reason and publishes nothing. After adding the secrets, open that failed run in the Actions tab and choose **Re-run all jobs**; pushing the same tag again starts nothing.

Until the secrets exist, the Build workflow still runs the tests and produces a **debug** APK (`…-debug.apk`) for trying the app, and the main pre-release carries it. Each debug build is signed with a different throwaway key, so uninstall the old app before installing another debug build or a signed one (back up your snippets first in Settings). Once the secrets exist, main builds are signed too. Each build installs over any older signed build, tagged or main; going back to an older one (for example from the newest main build to the Latest release) means backing up and uninstalling first, because Android refuses a lower build number.

## Building

`./gradlew :engine:test` runs the engine tests; `./gradlew :app:assembleDebug` builds a debug APK with the Android SDK installed. Release builds are signed in CI from repository secrets. See `CLAUDE.md` and `AGENTS.md` for the project rules.

## License

Copyright (C) 2026 Jonathan Crump Jr.

PromptDroid is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by the Free Software Foundation, either version 3 of the License, or (at your option) any later version (SPDX `GPL-3.0-or-later`). It comes with no warranty. The full terms are in [LICENSE](LICENSE). Anyone who distributes PromptDroid, changed or not, must make its source code available to the people they distribute it to, under the GPL, version 3 or later (GPLv3 section 6).

The libraries the app is built on (AndroidX, Jetpack Compose, Kotlin and kotlinx) are under the Apache License 2.0, which can be combined with GPL-3.0.
