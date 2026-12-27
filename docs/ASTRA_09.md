# Astra 09 (offline QR transfer code): what we used

Astra's code drop answered the same ask (planner → phone by QR) after our own version was already built and green:
`docs/MISSION_TRANSFER.md` (Wi-Fi link + DSQ1 single code / animated series), planner `qr.ts`, `qrSeries.ts`, `sendPhone.ts`,
`electron/transfer.ts`; app `MissionTransfer.kt`, `MissionQr.kt`, `QrScanFeatures.kt`, `QrScanSheet.kt`. Both versions use
the name "DSQ1" for different, incompatible wire formats, so only one can ship. We kept ours.

Reviewed: all 21 files, against main `38ce649`. The dependencies are the ones its notes name (npm `qrcode` 1.5.4 and
`@types/qrcode`; CameraX 1.4.2; ML Kit `barcode-scanning` 17.3.0, bundled model). A scanned file in Astra's code also goes
through the normal mission reader and review.

Why ours stays:
- It also has the same-Wi-Fi link, which carries any size of mission in one scan; Astra's has codes only (2 MB cap).
- No new npm packages (our QR encoder is our own, tested against an independent encoder and decoder), and no Google ML Kit
  in the APK, so no manifest change to remove ML Kit's diagnostics upload backend app-wide.
- It is already wired into the mission library ("Received from planner · checked"), resume and parts, and has emulator tests.

Taken from Astra's code:
- **Stricter ground-only gate for the scanner** (FlyScreen `notGrounded`): no scanning with motors on, while landing or
  going home, with a landing to confirm, or when a connected drone's state reports have gone stale, as well as in the air.

Kept as ideas for a later format version (DSQ2), not built:
- Packing the data in QR alphanumeric mode (Astra's base-45 style) holds about a quarter more per code than our base64url
  in byte mode, so a series needs fewer codes.
- A CRC on each part and refusing two different parts with the same number (we rely on the QR code's own error check and the
  whole-file SHA-256, and ignore repeats).
