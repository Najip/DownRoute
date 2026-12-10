#!/usr/bin/env bash
# Prints the base version (X.Y.Z) the next build belongs to: one patch above the newest full
# release tag (vX.Y.Z), or downroute.versionName from gradle.properties when that is higher
# (set it there once to start a new minor or major line).
# Needs the tags (actions/checkout with fetch-depth: 0).
set -euo pipefail
cd "$(dirname "$0")/../.."

released="$(git tag -l 'v[0-9]*' | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' | sed 's/^v//' | sort -V | tail -n 1 || true)"
wanted="$(grep -E '^downroute\.versionName=' gradle.properties | cut -d= -f2 | tr -d '\r')"
wanted="${wanted:-0.0.1}"

if [[ -n "$released" ]]; then
  IFS='.' read -r major minor patch <<< "$released"
  next="${major}.${minor}.$((patch + 1))"
else
  next="$wanted"
fi
printf '%s\n%s\n' "$wanted" "$next" | sort -V | tail -n 1
