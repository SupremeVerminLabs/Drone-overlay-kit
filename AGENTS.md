# Agents working in this repo

More than one AI agent (different Claude chats, workers and subagents that don't share context) writes here.
Before any write, follow `.agents/PROTOCOL.md`: pull, read the board (`.agents/claims/`, `.agents/queue.md`,
`.agents/msgs/`), claim the files you'll touch with a board commit to `main`, work on your own branch, release when done.

Side `v` = Vermin's own Claude chats and workers (they merge). Side `w` = any other worker (opens PRs; `v` merges).
Hand-off for a new worker: `.agents/HANDOFF-worker.md`.
