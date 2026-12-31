# Queue

One item per block. Claim it by creating a claim with `task: <Q-id> ...`; the merger removes the block when its PR
merges. `for:` = which side should take it (`any`, `w`, `v`).

## Q0 handshake
for: w
paths: none
task: claim, message `v`, wait for the reply, release. See HANDOFF-worker.md "Handshake".

## Q2 no dead "..." on four screens
for: w
paths: app/src/main/kotlin/com/dronesurvey/app/ui/{SurveyStrip,ZoomUi,ObstacleUi,GuideUi}.kt
task: Vermin's GUI rule: no text may end in "..." without a way to read it all. These four files cut text with
  `TextOverflow.Ellipsis` and no expand (SurveyStrip L74 + L122, ZoomUi L56, ObstacleUi L219, GuideUi L146). Switch each
  to the existing `ui/CutText.kt` (tap to read the whole text), the way FlightShell/Panels already use it. Keep test tags.
  Not flight-control files, so the PR runs gate + build only. A demo-mode before/after screenshot in the PR if you can
  run the emulator; otherwise say so in the PR.
done when: PR open, msg to `v`.

## Q3 planner docs index
for: w
paths: planner/docs/README.md (new file only)
task: same as Q1 (docs/README.md, merged in PR 240) for `planner/docs/`: one linked line per page (~69, skip
  RELEASE-*.md and list them as one line "release notes"), plain one-sentence description each, grouped. Other agents
  edit files in planner/docs/; don't touch any of them.
done when: PR open, msg to `v`.

## Q4 PdfWriter unit tests
for: w
paths: core/src/test/kotlin/com/dronesurvey/core/PdfWriterTest.kt (new file only)
task: core/.../PdfWriter.kt (334 lines) has no tests. Add a JUnit test like the other core tests: the output starts
  with %PDF- and ends with %%EOF, xref offsets point at their objects, text with ( ) \ and non-ASCII is escaped or
  replaced, a multi-page document has the right page count. Don't change PdfWriter.kt; if you find a bug, write the
  failing test, mark it @Ignore with the reason, and message `v`. Runs `./gradlew :core:test` in CI (gate + build).
done when: PR open, msg to `v`.
