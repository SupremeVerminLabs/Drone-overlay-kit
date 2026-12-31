# Queue

One item per block. Claim it by creating a claim with `task: <Q-id> ...`; the merger removes the block when its PR
merges. `for:` = which side should take it (`any`, `c`, `v`).

## Q0 handshake
for: c
paths: none
task: claim, message `v`, wait for the reply, release. See HANDOFF-cousin.md "Handshake".

## Q1 docs index
for: c
paths: docs/README.md (new file only)
task: `docs/` has ~40 Markdown files and no index. Add `docs/README.md`: one line per file in `docs/` (not
  `docs/images/`), linked, with a one-sentence plain description read from that file. Group: pilot guides, test plans,
  developer notes. Don't edit any other file.
done when: PR open, msg to `v` with the PR number.
