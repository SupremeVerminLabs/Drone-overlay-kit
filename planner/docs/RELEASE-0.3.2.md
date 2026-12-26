# DroneSurvey Planner 0.3.2

## Updates built in

- The planner now checks for a newer version a few seconds after it opens. When one is out, the version label at the top
  right turns yellow and reads "Update to 0.3.x". Click it any time to check by hand.
- The update window shows what's new in that version. Nothing is downloaded until you click **Download**.
- After the download, the planner checks the file against the release's SHA-256 checksum. A file that doesn't match is
  deleted and never started.
- **Install now** saves your current plan, closes the planner and starts the installer. Your plan opens again afterwards.
- The check reads only this project's own planner releases on GitHub, and downloads only from them.

## Not verified

Updating from 0.3.2 to a later version is the first real test of the install step. If it fails, download the installer from
the release page as before.
