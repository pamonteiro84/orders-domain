---
name: update-claude-md
description: "Keeps CLAUDE.md in line with the repository, short and factual. Use after a change to what CLAUDE.md describes (services and ports, what each uses Redis or Kafka for, topics and events, open endpoints, package layout, make targets, CI, conventions, critical rules or hooks), when the user asks to update CLAUDE.md, or requests /update-claude-md."
---

# Update CLAUDE.md

`CLAUDE.md` is read at the start of every session. It holds only facts about the repository that an
agent needs before touching the code. How to work with Paulo lives in `CLAUDE.local.md`, not here.

## When

- A change affects a fact the file states: a service, port, use of Redis, topic, event type, open
  endpoint, module or package, `make` target, CI job, convention, critical rule or hook.
- Not for tasks, progress or decisions: those go to `plan.md` and `decisoes.md`.

## How

1. Read `CLAUDE.md` in full, and the diff or code of the change.
2. Find every line the change makes stale. A new event type, for example, touches the topic list; a
   new open endpoint touches the service lines.
3. Edit only those lines, keeping the sections and their order: architecture → commands →
   conventions → critical rules → where things are → at the end of a task.
4. Check every claim against the code: ports in `application.yaml`, topics in the relays and
   listeners, targets in the `Makefile`, rules in `.claude/settings.json` and `.claude/hooks/`.

## Style

- English, one fact per line, no explanations of why: the why goes in `decisoes.md`.
- Concrete names: classes, paths, ports, topics, commands.
- Keep the file about the same length: replace stale text rather than adding next to it. If a line
  only repeats what the code makes obvious, drop it.

## Limits

- Edit only `CLAUDE.md`.
- Never run `git add`, `git commit` or `git push`. The user reviews and commits.

## Reply

Reply in the user's language, compactly: what changed, one line each, and how to review it
(`git diff CLAUDE.md`).
