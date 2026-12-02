#!/usr/bin/env bash
# One-time setup: makes the release signing key and stores it as this repository's GitHub Actions
# secrets, so CI can build signed APKs that install over each other.
#
# Needs: keytool (any JDK 17+), openssl, and the GitHub CLI signed in (`gh auth login`).
# Usage: scripts/create-signing-key.sh [owner/repo]     (default: jcrump97/typing-hero)
#
# Nothing is printed or written to the repository. The key lives only in the secrets afterwards;
# pass KEEP_COPY=/path/to/promptdroid.jks to also keep a copy somewhere safe.
set -euo pipefail

repo="${1:-jcrump97/typing-hero}"
alias_name="promptdroid"

for cmd in keytool openssl gh base64; do
  command -v "$cmd" >/dev/null || { echo "Missing $cmd" >&2; exit 1; }
done

if gh secret list --repo "$repo" | grep -q '^TH_KEYSTORE_BASE64'; then
  echo "TH_KEYSTORE_BASE64 already exists in $repo. Replacing it would stop updates installing over the current app." >&2
  echo "Delete the secret first if you really mean to start with a new key." >&2
  exit 1
fi

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
pass="$(openssl rand -base64 32 | tr -d '/+=' | cut -c1-32)"

keytool -genkeypair -v -keystore "$work/release.jks" -storetype PKCS12 \
  -alias "$alias_name" -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass "$pass" -keypass "$pass" \
  -dname "CN=PromptDroid, O=Personal" >/dev/null 2>&1

base64 < "$work/release.jks" | tr -d '\n' | gh secret set TH_KEYSTORE_BASE64 --repo "$repo"
printf '%s' "$pass" | gh secret set TH_KEYSTORE_PASSWORD --repo "$repo"
printf '%s' "$pass" | gh secret set TH_KEY_PASSWORD --repo "$repo"
printf '%s' "$alias_name" | gh secret set TH_KEY_ALIAS --repo "$repo"

if [ -n "${KEEP_COPY:-}" ]; then
  cp "$work/release.jks" "$KEEP_COPY"
  echo "Kept a copy of the key at $KEEP_COPY (its password is in the TH_KEYSTORE_PASSWORD secret only)."
fi

echo "Signing key stored in $repo. Re-run the Build workflow to get a signed APK."
