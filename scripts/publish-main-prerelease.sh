#!/usr/bin/env bash
# Publishes this run's APK as the main-latest pre-release. The Build workflow runs it after each
# push to main.
#
#   GITHUB_REPOSITORY=owner/repo GITHUB_SHA=<commit> VERSION=main.80 NOTES=... \
#     scripts/publish-main-prerelease.sh dist/promptdroid-main.80.apk
#
# The release is updated in place (tag moved, APK uploaded, old APKs removed after), never deleted,
# so a cancelled or failed run can't leave the phone with nothing to download. The edit also
# publishes a draft that a first run cancelled mid-upload may have left. A run whose commit is no
# longer the head of main (an older run finishing late, or re-run) publishes nothing.
set -euo pipefail

: "${GITHUB_REPOSITORY:?}" "${GITHUB_SHA:?}" "${VERSION:?}" "${NOTES:?}"
[ "$#" -gt 0 ] || { echo "Give the APK files to publish." >&2; exit 1; }
repo="$GITHUB_REPOSITORY"
tag="main-latest"
title="PromptDroid main ($VERSION)"

head="$(gh api "repos/$repo/commits/main" --jq .sha)"
if [ "$head" != "$GITHUB_SHA" ]; then
  echo "main has moved on to $head since this run's commit $GITHUB_SHA, so this older build isn't published."
  exit 0
fi

# Point the tag at this commit first, making it if it's missing. GitHub ignores --target for a tag
# that already exists, so a tag left by a release deleted on the web would pin a new one to it.
if ! gh api -X PATCH "repos/$repo/git/refs/tags/$tag" -f sha="$GITHUB_SHA" -F force=true >/dev/null 2>&1; then
  gh api -X POST "repos/$repo/git/refs" -f ref="refs/tags/$tag" -f sha="$GITHUB_SHA" >/dev/null
fi

if ! gh release view "$tag" --repo "$repo" >/dev/null 2>&1; then
  gh release create "$tag" "$@" --repo "$repo" --target "$GITHUB_SHA" --prerelease --latest=false \
    --title "$title" --notes "$NOTES"
  exit 0
fi

old_assets="$(gh release view "$tag" --repo "$repo" --json assets --jq '.assets[].name')"
gh release upload "$tag" "$@" --repo "$repo" --clobber

new_names=" "
for f in "$@"; do new_names+="$(basename "$f") "; done
while IFS= read -r name; do
  [ -n "$name" ] || continue
  case "$new_names" in *" $name "*) continue ;; esac
  gh release delete-asset "$tag" "$name" --repo "$repo" --yes
done <<< "$old_assets"

gh release edit "$tag" --repo "$repo" --draft=false --prerelease --latest=false --title "$title" --notes "$NOTES"
