#!/usr/bin/env bash
set -u

file=$(jq -r '.tool_input.file_path // empty')
project="${CLAUDE_PROJECT_DIR:-$(pwd)}"

case "$file" in
  */db/migration/V*.sql)
    if git -C "$project" ls-files --error-unmatch "$file" >/dev/null 2>&1; then
      echo "Blocked by the protect-migrations hook: $file is already committed. Create a new migration with the next version number instead." >&2
      exit 2
    fi
    ;;
esac

exit 0
