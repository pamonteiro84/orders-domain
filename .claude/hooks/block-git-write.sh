#!/usr/bin/env bash
set -u

command=$(jq -r '.tool_input.command // empty')
pattern='(^|[;&|(`"'"'"'[:space:]])git([[:space:]]+-[^[:space:]]+([[:space:]]+[^-[:space:]][^[:space:]]*)?)*[[:space:]]+(commit|push)([;&|)`"'"'"'[:space:]]|$)'

if printf '%s' "$command" | grep -Eq "$pattern"; then
  echo "Blocked by the block-git-write hook: Paulo runs git commit and git push himself. Propose the commands instead of running them." >&2
  exit 2
fi

exit 0
