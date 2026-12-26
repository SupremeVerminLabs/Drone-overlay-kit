# Sending a mission from the Windows planner to the phone (QR code)

Any mission the planner can save (paths, area grids, orbits, patrols, facades, panoramas and every later shape) goes to the
phone the same way: as the exact `.dsmission` bytes the planner would write to disk ([MISSION_FORMAT.md](MISSION_FORMAT.md)).
Saving a file and opening it with **Open mission** keeps working as before; this is a faster second way.

## What the pilot does

1. Planner: **File › Send to phone**. The same review as Save runs first; a blocked save blocks the send too.
2. A window shows a QR code, the mission's name, size and a countdown. Windows may ask once whether the planner may use
   private networks: allow it.
3. Phone (same Wi-Fi, or the PC's hotspot): DroneSurvey › Missions › **Scan from planner**, point at the QR code.
4. The phone downloads the file, checks it, and opens it in the usual mission review. Nothing flies by itself.

## How it works

- The planner starts a small HTTP server in its main process on a random free port, listening on the PC's private IPv4
  addresses only. It serves exactly one path, `GET /m/<token>/<file-name>.dsmission`, where `<token>` is 128 random bits
  (32 lowercase hex characters) and `<file-name>` is the mission's name made safe for a URL: letters, digits, `-` and `_`
  only, 1 to 64 characters (anything else becomes `-`; an empty name becomes `mission`). Every other path, method or
  token gets 404. The server stops when the window closes, after 10 minutes, or when the planner quits. Several phones
  may download during that time.
- The QR code holds one URL: `http://<private-ipv4>:<port>/m/<token>/<file-name>.dsmission#v=1&sha256=<64 hex>&size=<bytes>`.
  The part after `#` is never sent to the server; it tells the phone what to expect. With more than one network address the
  window lets the pilot pick which one the code uses.
- The phone accepts only `http` to a private IPv4 literal (10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16) with a port, a path
  of that shape, `v=1` and a 64-hex `sha256`. It refuses anything else without connecting. It fetches with a minimal HTTP/1.0
  GET over a plain socket (10 s connect and read timeouts, 5 MB cap), so the app's own ban on cleartext web traffic stays as
  it is. The body's SHA-256 must equal the one in the code, and its size the `size` given, or the file is thrown away. Then
  it goes through the same reader and review as a file opened from storage.
- Why this is safe enough: the mission never leaves the local network, the token can't be guessed, the hash means a changed
  file is refused, and a mission can't switch off any lock in the drone app anyway.

## If it doesn't connect

Phone and PC must be on the same network (guest Wi-Fi often blocks devices from seeing each other). The PC's hotspot works.
Otherwise use File › Save and copy the file over USB or cloud storage, then Open mission.
