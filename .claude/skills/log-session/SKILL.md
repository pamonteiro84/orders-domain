---
name: log-session
description: "Records the current session in .claude/session-log.md: date, plan task, files changed, agent mistakes or corrections by the user, and what is left to do. Use at the end of a task that changed files, when the user asks to log the session (for example 'regista a sessão'), or requests /log-session."
---

# Log session

Keep `.claude/session-log.md` as a short history of what each session did and what went wrong, newest
first, so the next session and the user can pick up from it.

## How

1. Read `.claude/session-log.md`. If it does not exist, create it with the heading `# Session log`
   and, at the end, the section `## Automático (SessionEnd)`.
2. Find the task: the task worked on in this session, as named in `plan.md` (for example
   `T10.3 Teste com Redis parado`). If the work was outside the plan, say so in a few words.
3. Find the files: run `git status --short` and `git diff --stat HEAD`, and keep only the files this
   session changed.
4. Insert the entry right below `# Session log`, above every other entry, in this format, at most
   8 lines in total:

   ```
   ## YYYY-MM-DD — <task>
   - Feito: <what was done, in one or two sentences>
   - Ficheiros: <paths>
   - Erros do agente / correções do Paulo: <what went wrong and who caught it, or "nenhum">
   - Por fazer: <what is left, or "nada">
   ```

5. Write "nenhum" when nothing went wrong. Never invent a mistake to fill the line, and never leave
   out one that happened: a wrong claim, a step done without being asked, a test reported as passing
   without being run.

## Limits

- Edit only `.claude/session-log.md`. Never touch the `## Automático (SessionEnd)` section: the
  `SessionEnd` hook writes it.
- Never run `git add`, `git commit` or `git push`. The user runs them.

## Reply

Reply in European Portuguese, in one line: the entry's title and that it was added.
