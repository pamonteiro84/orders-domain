#!/usr/bin/env bash
set -u

project="${CLAUDE_PROJECT_DIR:-$(pwd)}"
cd "$project" || exit 0

log=".claude/session-log.md"
section="## Automático (SessionEnd)"

git diff --quiet HEAD && exit 0

if [ ! -f "$log" ]; then
  printf '# Session log\n\n%s\n' "$section" > "$log"
elif ! grep -qxF "$section" "$log"; then
  printf '\n%s\n' "$section" >> "$log"
fi

{
  printf '\n- %s — %s\n' "$(date '+%Y-%m-%d %H:%M')" "$(git diff --shortstat HEAD | sed 's/^ *//')"
  git diff --stat HEAD | sed 's/^/    /'
} >> "$log"

exit 0
