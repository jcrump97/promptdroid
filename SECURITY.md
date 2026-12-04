# Security Policy

## Reporting a problem

Please report a security problem privately, not in a public issue: open the repository's **Security** tab and choose **Report a vulnerability**. Say what goes wrong, on which Android version and PromptDroid version (Settings shows it), and how to make it happen. You'll get an answer in that report.

If the Security tab has no **Report a vulnerability** button, open an issue titled "Security contact" that says only that you have a security problem to report, with no details. The maintainer will open a private security advisory and add you to it, and you can give the details there.

Problems worth reporting include anything that lets another app or a website read your snippets or what you type, expansion inside a password field, the clipboard not being cleared after a paste, a backup or export file other apps can read, and an APK on the Releases page that isn't signed with the certificate in the README.

## Supported versions

Only the newest release (the one marked **Latest**) gets fixes. The `main-latest` pre-release is the newest build of `main` and isn't a tested release.

## Checking what you install

Every release APK is signed with one key. The README's **Verify your download** section gives its certificate fingerprint and the steps to check both the certificate and the file's SHA-256 checksum. CI refuses to publish a signed build with any other certificate.

## What PromptDroid does with your data

Everything stays on the phone unless you turn on the snippet assistant, its only network use, which is off until you turn it on and agree to what it sends; then it sends the snippet you're editing, your instruction, the system prompt (which you can edit) and PromptDroid's variable guide to the server you chose (README, Snippet assistant). CI fails any build that asks for a permission other than the assistant's `INTERNET` and androidx's permission that keeps the app's own receivers private. The accessibility service reads the text field you're typing in to find keywords and never reads password fields (README, Privacy).
