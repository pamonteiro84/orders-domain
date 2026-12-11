#!/usr/bin/env bash
set -u

project="${CLAUDE_PROJECT_DIR:-$(pwd)}"
cd "$project" || exit 0

log=".claude/session-log.md"

echo "## Branch"
git branch --show-current

echo
echo "## git status --short"
status=$(git status --short)
if [ -n "$status" ]; then echo "$status"; else echo "(no changes)"; fi

echo
echo "## Latest session-log entries"
if [ -f "$log" ]; then
  awk '
    /^## Automático/ { exit }
    /^## / { count++; if (count > 2) exit }
    count > 0 { print }
  ' "$log"
else
  echo "(no session-log)"
fi

if [ -f decisoes.md ]; then
  echo
  echo "## End of decisoes.md"
  tail -n 5 decisoes.md
fi

echo
echo "## Next task in plan.md"
if [ -f plan.md ]; then
  grep -m1 '^- \[ \]' plan.md || echo "(no open tasks)"
else
  echo "(no plan.md)"
fi

exit 0
