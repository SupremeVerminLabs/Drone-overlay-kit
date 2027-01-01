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

## Match code

The Same Wi-Fi link view of Send to phone shows a six-digit **match code** under its countdown ("Match code 482 913"),
and the phone's "Received from planner · Checked" page shows the same digits for the file it downloaded. Codes that carry
the mission themselves (DSQ2) don't show one: the phone rebuilds that JSON, so its bytes and hash differ from the file. The code is the first 32 bits of the
file's SHA-256 read as a number, last six digits (planner `core/transfer.ts` `matchCode`, app `MissionTransfer.matchCode`,
tested with the same values on both sides). Nothing new is sent: both sides already know the hash. Matching digits mean the
phone has this window's exact file; different digits mean another mission or another version (for example a second planner
on the same Wi-Fi). It's a check by eye, not a secret. A one-use link was not added: the link stays a 10-minute share.

## If it doesn't connect

Phone and PC must be on the same network (guest Wi-Fi often blocks devices from seeing each other). The PC's hotspot works.
Otherwise use File › Save and copy the file over USB or cloud storage, then Open mission.

## Without Wi-Fi: the mission in the QR code itself (format DSQ2; DSQ1 still read)

Astra pack 08 asks for three methods, chosen automatically with the reason shown: one code when the mission fits, an
animated series of codes for bigger missions, and the same-Wi-Fi link above. The first two need no network at all.

DSQ2 (planner 0.11.9 on):

- **Body.** The mission JSON, minified, either as it is (kind 0) or **packed** (kind 1): every list of three or more objects
  with the same keys in the same order becomes `{"~t": [keys], "c": [columns]}`, and a column of numbers becomes
  `{"~d": [decimals, first, step, step, ...]}` in whole numbers (decimals 0 to 7; only when each value comes back exactly as
  `whole / 10^decimals`). The planner packs only if unpacking gives back the same JSON, and keeps whichever kind
  compresses smaller. A file that isn't JSON goes as it is (kind 0).
- **Stream.** `kind (1 byte) | body size (varint) | name length (varint) | name (URL-safe, 1 to 64) | SHA-256 of the body
  (32 bytes) | body compressed with raw DEFLATE (RFC 1951)`. Varints are base-128, low bits first.
- **Codes.** The stream is cut into slices as even as possible (all the same length but a shorter last one). Each QR code
  holds `DSQ2` + base45 (RFC 9285) of `part (varint, from 1) | total (varint) | first 4 bytes of the SHA-256 | slice` + `.`.
  Every character is in the QR alphanumeric set, so the code is drawn in alphanumeric mode (11 bits for two characters).
  The closing `.` keeps a scanner that trims spaces from cutting base45's space off the end.
- **Sizes** (planner 0.12.8 on). Every code is at most QR version 8 at error correction M (49 x 49 modules, 221
  characters, 138 bytes of stream after the head), so a phone camera reads it off an ordinary laptop or phone screen. One
  code only when the whole stream fits one such code; otherwise a series, with the same timing, Pause, Slower and
  120-part limit as before. Planner 0.11.9 to 0.12.7 drew one code up to version 25 and series codes up to version 23
  (117 x 117 and 109 x 109 modules): on the 380-pixel window those were too fine to scan without a very large screen.
  The phone reads codes of any version, so it needs no update for this.
- **How many codes** (planner-made mapping grids, synthetic place, planner/test/qrSeries.test.ts): 100 x 100 m 7,
  250 x 200 m 8, 500 x 400 m 11 small codes (DSQ1 needed 3, 6 and 17 big ones).
- **Phone.** Collects parts for one 4-byte id in any order (the name shows once part 1 is in), joins the slices, reads the
  head, inflates (refusing more than 5 MB out or more than the size promised), checks the size and SHA-256, unpacks a packed
  body and writes it out as ordinary mission JSON (refusing anything that would come to more than 5 MB), then opens it in
  the same review. The text the phone keeps is that JSON, not the planner's file byte for byte (same values; a whole
  number written 3.0 reads 3). An app from before PR 192 (build 831 and older) doesn't know DSQ2: it counts each code as one that didn't read cleanly ("Skipped N codes..."), so update the app. A body kind newer than this app knows says it's from a newer planner.

DSQ1 (planner 0.11.8 and older), still read by the phone:

- The mission bytes are compressed with raw DEFLATE (RFC 1951) and written in base64url without padding: the **blob**.
- Each QR code holds one text: `DSQ1:<part>/<total>:<sha256 of the original .dsmission, 64 hex>:<size in bytes>:<name>:<chunk>`.
  `part` counts from 1. `name` is the URL-safe file name (letters, digits, `-`, `_`, 1 to 64). `chunk` is the part-th slice
  of the blob (all slices the same length but the last). `total` is 1 for a single code.
- Planner: one code when the whole text fits in a QR of version 25 at error correction M (about 1,000 bytes); otherwise a
  series of slices of 700 characters each, shown one after another (default 4 codes a second, with Pause and Slower), looping
  until the window closes. A series over 120 parts isn't offered: the window picks the Wi-Fi link and says why. The pilot
  can still switch method. Every method shows the same mission name, spots and size.
- Phone: keeps scanning, collects parts for one `sha256` in any order, shows "parts n of N" and which are missing, ignores
  repeats, and starts over if a code for a different mission appears (asking first if it had collected more than one part).
  When all parts are in, it joins the slices, decodes, inflates (refusing more than 5 MB out), checks the size and SHA-256,
  and opens the file in the same review. A code it can't read is skipped, never guessed.
