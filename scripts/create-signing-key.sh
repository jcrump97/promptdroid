#!/usr/bin/env bash
# One-time setup: makes the release signing key and stores it as this repository's GitHub Actions
# secrets, so CI can build signed APKs that install over each other.
#
# Needs: keytool (any JDK 17+), openssl, and the GitHub CLI signed in (`gh auth login`).
# Usage: BACKUP_DIR=~/promptdroid-key scripts/create-signing-key.sh [owner/repo]
#        (default repo: jcrump97/promptdroid)
#        KEY_KIND=preview BACKUP_DIR=~/promptdroid-preview-key scripts/create-signing-key.sh  (the preview key)
#
# BACKUP_DIR must be a new folder outside the repository; the script makes it. It writes the key
# (promptdroid-release.jks) and its alias and passwords (promptdroid-signing.txt) there, readable
# only by you, before it sets any secret. GitHub never shows a secret again, so this backup is the
# only way to recover the key: move both files into your password manager, then delete the folder.
# No password is printed and nothing is written to the repository.
set -euo pipefail

repo="${1:-jcrump97/promptdroid}"
# KEY_KIND=preview makes the separate preview key for pull request previews instead (issue #102), stored in PV_
# secrets, which only the Build workflow's preview job reads. It is never the release key: a preview installs as
# its own app, and its certificate is pinned in .github/preview-cert-sha256.txt.
case "${KEY_KIND:-release}" in
  release)
    kind=release prefix=TH alias_name=promptdroid dname="CN=PromptDroid, O=Personal"
    key_name=promptdroid-release.jks notes_name=promptdroid-signing.txt
    ;;
  preview)
    kind=preview prefix=PV alias_name=promptdroid-preview dname="CN=PromptDroid Preview, O=Personal"
    key_name=promptdroid-preview.jks notes_name=promptdroid-preview-signing.txt
    ;;
  *)
    echo "KEY_KIND must be release (the default) or preview, not ${KEY_KIND}." >&2
    exit 1
    ;;
esac
repo_root="$(cd "$(dirname "$0")/.." && pwd -P)"

for cmd in keytool openssl gh base64; do
  command -v "$cmd" >/dev/null || { echo "Missing $cmd" >&2; exit 1; }
done

if [ -z "${BACKUP_DIR:-}" ]; then
  echo "Set BACKUP_DIR to a folder outside the repository for the key backup, for example:" >&2
  echo "  BACKUP_DIR=~/promptdroid-key $0 $repo" >&2
  exit 1
fi

# Git Bash on Windows (for example run from PowerShell) gets a drive path like C:/Users/you/key or
# C:\Users\you\key. It is absolute, so turn it into Git Bash's own form (/c/Users/you/key).
case "$BACKUP_DIR" in
  [A-Za-z]:[/\\]* | [A-Za-z]:)
    command -v cygpath >/dev/null || {
      echo "BACKUP_DIR looks like a Windows path, but cygpath isn't here to read it. Use a path like /c/Users/you/promptdroid-key." >&2
      exit 1
    }
    BACKUP_DIR="$(cygpath -u "$BACKUP_DIR")"
    ;;
esac
case "$BACKUP_DIR" in /*) backup="$BACKUP_DIR" ;; *) backup="$PWD/$BACKUP_DIR" ;; esac
backup="${backup%/}"
# A . or .. after a folder that doesn't exist yet can't be resolved here, so neither is allowed.
case "/$backup/" in
  */./* | */../*)
    echo "BACKUP_DIR can't contain . or .. folders; give the full path, like ~/promptdroid-key." >&2
    exit 1
    ;;
esac

lower() { printf '%s' "$1" | tr '[:upper:]' '[:lower:]'; }
# True when $1 is the repository or inside it. Letter case is ignored, since macOS and Windows ignore it.
in_repo() {
  case "$(lower "$1")/" in "$(lower "$repo_root")/"*) return 0 ;; esac
  return 1
}
# Resolve the deepest folder that already exists, so a symlink can't point back into the repository.
existing="$backup"
while [ ! -d "$existing" ]; do existing="$(dirname "$existing")"; done
if in_repo "$(cd "$existing" && pwd -P)${backup#"$existing"}"; then
  echo "BACKUP_DIR must be outside the repository, so the key is never committed." >&2
  exit 1
fi

key_file="$backup/$key_name"
notes_file="$backup/$notes_name"
if [ -e "$backup" ] || [ -L "$backup" ]; then
  echo "$backup already exists. Give BACKUP_DIR a new folder name; the script makes the folder, so deleting it afterwards removes only the backup." >&2
  exit 1
fi

# A failed listing must not read as "no key yet", or the script would replace the key.
if ! existing_secrets="$(gh secret list --repo "$repo")"; then
  echo "Couldn't list the secrets of $repo, so the script can't tell whether a signing key exists. Check \`gh auth status\` and that you can admin $repo, then try again." >&2
  exit 1
fi
if printf '%s\n' "$existing_secrets" | grep -q "^${prefix}_KEYSTORE_BASE64"; then
  echo "${prefix}_KEYSTORE_BASE64 already exists in $repo. Replacing it would stop updates installing over the current $kind app." >&2
  echo "Delete the secret first if you really mean to start with a new key." >&2
  exit 1
fi

umask 077
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
pass="$(openssl rand -base64 32 | tr -d '/+=' | cut -c1-32)"

# The password goes through the environment, since other accounts on the computer can read a
# program's command line while it runs.
PD_SIGNING_PASS="$pass" keytool -genkeypair -v -keystore "$work/release.jks" -storetype PKCS12 \
  -alias "$alias_name" -keyalg RSA -keysize 4096 -validity 10000 \
  -storepass:env PD_SIGNING_PASS -keypass:env PD_SIGNING_PASS \
  -dname "$dname" >/dev/null 2>&1

# The backup comes first: if it can't be written, no secret is set and nothing is lost.
mkdir -p "$(dirname "$backup")"
mkdir -m 700 "$backup"
if in_repo "$(cd "$backup" && pwd -P)"; then
  rmdir "$backup"
  echo "BACKUP_DIR must be outside the repository, so the key is never committed." >&2
  exit 1
fi
cp "$work/release.jks" "$key_file"
cat > "$notes_file" <<NOTES
PromptDroid $kind signing key for $repo, made $(date -u +%Y-%m-%d).
Key file: $key_name (PKCS12)
Key alias: $alias_name
Keystore password: $pass
Key password: $pass
To restore the GitHub secrets, set ${prefix}_KEYSTORE_BASE64 to the key file in base64 and the others from these lines.
NOTES
chmod 600 "$key_file" "$notes_file"

base64 < "$work/release.jks" | tr -d '\n' | gh secret set "${prefix}_KEYSTORE_BASE64" --repo "$repo"
printf '%s' "$pass" | gh secret set "${prefix}_KEYSTORE_PASSWORD" --repo "$repo"
printf '%s' "$pass" | gh secret set "${prefix}_KEY_PASSWORD" --repo "$repo"
printf '%s' "$alias_name" | gh secret set "${prefix}_KEY_ALIAS" --repo "$repo"

if [ "$kind" = preview ]; then
  echo "Preview signing key stored in $repo. Pin its certificate in .github/preview-cert-sha256.txt (README, Preview builds) before labelling a pull request preview."
else
  echo "Signing key stored in $repo. Re-run the Build workflow to get a signed APK."
fi
echo "Backup written to $backup (the key file and its passwords)."
echo "Move both files into your password manager, then delete that folder."
