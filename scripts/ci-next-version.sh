#!/usr/bin/env bash
# Next release version from the git tags (vX.Y.Z), for the release workflow.
# Usage: scripts/ci-next-version.sh [patch|minor|major]
# Prints GITHUB_OUTPUT lines: name=X.Y.Z, code=<versionCode>, tag=vX.Y.Z, previous=<last tag or empty>
# versionCode = major*1000000 + minor*1000 + patch: always grows, and stays above the 0.x releases' codes (1..3).
set -euo pipefail

bump="${1:-patch}"
last="$(git tag -l 'v[0-9]*.[0-9]*.[0-9]*' --sort=-v:refname | head -n1)"
base="${last:-v0.0.0}"
base="${base#v}"
base="${base%%[-+]*}" # drop a pre-release / build suffix
IFS=. read -r major minor patch <<<"$base"

case "$bump" in
  major) major=$((major + 1)); minor=0; patch=0 ;;
  minor) minor=$((minor + 1)); patch=0 ;;
  patch) patch=$((patch + 1)) ;;
  *) echo "unknown bump: $bump (patch, minor or major)" >&2; exit 2 ;;
esac

if (( minor > 999 || patch > 999 )); then
  echo "minor and patch must stay below 1000 for the versionCode scheme" >&2
  exit 3
fi

name="$major.$minor.$patch"
if git rev-parse -q --verify "refs/tags/v$name" >/dev/null; then
  echo "tag v$name already exists" >&2
  exit 4
fi

echo "name=$name"
echo "code=$((major * 1000000 + minor * 1000 + patch))"
echo "tag=v$name"
echo "previous=$last"
