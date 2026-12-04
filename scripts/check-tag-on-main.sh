#!/usr/bin/env bash
# Refuses to build a release from a v* tag whose commit isn't on main. A release is signed and installs
# over the app, so it must be code that was reviewed and merged, not a tag pushed on another branch.
# The Build workflow runs it before the signing key is decoded; other refs pass through.
#
#   GITHUB_REPOSITORY=owner/repo GITHUB_REF=refs/tags/v1.2.0 GITHUB_SHA=<commit> scripts/check-tag-on-main.sh
set -euo pipefail

: "${GITHUB_REPOSITORY:?}" "${GITHUB_REF:?}" "${GITHUB_SHA:?}"
case "$GITHUB_REF" in
  refs/tags/v*) ;;
  *) exit 0 ;;
esac

# compare main...<commit> is "behind" when the commit is an ancestor of main, "identical" when it is main.
status="$(gh api "repos/$GITHUB_REPOSITORY/compare/main...$GITHUB_SHA" --jq .status)"
case "$status" in
  identical|behind)
    echo "${GITHUB_REF#refs/tags/} points at $GITHUB_SHA, which is on main."
    ;;
  *)
    echo "::error::${GITHUB_REF#refs/tags/} points at $GITHUB_SHA, which isn't on main ($status). Tag a commit on main after its pull request is merged; nothing was built or published."
    exit 1
    ;;
esac
