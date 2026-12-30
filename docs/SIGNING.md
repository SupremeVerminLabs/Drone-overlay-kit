# Signing key: why an update can say "conflict", and how it's kept stable

Android installs an update over the app only when both are signed with the same key. If the key changes, the installer
says the package "conflicts with an existing package" and won't install it.

## What happened on Dec 30

No signing key was kept in a secret. Builds reused one debug key kept in GitHub's Actions cache. The cache is limited in
size, and on Dec 29 to 30 the many Gradle caches from main's builds filled it, so GitHub cleared the old entries, the key
with them. The next main build (759) made a new key. Every build before 759 (756, 757 and the test builds of that time)
has the old key, and every build from 759 on has the new one. The old key can't be got back.

So a phone with a build before 759 needs **one uninstall** of DroneSurvey, then install the latest build. After that,
updates install over each other again.

What an uninstall removes from the phone (the app's own storage): settings, imported KML files and missions, survey
records, clips and their exports kept in the app, flight logs, inspection notes and flight test answers, saved offline map
areas and offline heights, and downloaded updates. Photos and videos on the drone's SD card, and anything you saved or
shared out of the app (Save a copy, Share), stay. Save or share what you want to keep first.

## What stops it happening again

- **The key in a secret (needs the owner once).** The workflow "Save the signing key as a secret (one time)" copies the
  key main's builds use now into the repo secret `SIGNING_KEYSTORE_B64` without anyone seeing it. Builds use the secret
  first, so the cache no longer matters. Steps:
  1. On GitHub: your picture › Settings › Developer settings › Personal access tokens › Fine-grained tokens › Generate new
     token. Repository access: Only select repositories › Drone-overlay-kit. Permissions › Repository permissions ›
     Secrets: Read and write. Generate, and copy the token.
  2. In the Drone-overlay-kit repo: Settings › Secrets and variables › Actions › New repository secret. Name
     `SECRETS_TOKEN`, paste the token, Add secret.
  3. Actions › "Save the signing key as a secret (one time)" › Run workflow. It says "Saved" when done.
  4. Delete the `SECRETS_TOKEN` secret and the token (step 1's page). They aren't needed again.
- **Publishing checks the key.** Main's publish step compares the new build's signing certificate with the last published
  build's and refuses to publish one that wouldn't install over it.
- **Test builds need the same key.** The test-build workflows stop with an error instead of making an APK with another key.
- **Fewer big caches.** Only main's build job writes Gradle caches now (the emulator jobs only read them).
- **The app checks before installing.** The in-app updater compares the download's signing certificate with the installed
  app's and, if they differ, says so in plain words instead of handing Android an install that will fail.

## Saving the key as a secret, and the pinned certificate

- Main's build job copies the key it signs with into `SIGNING_KEYSTORE_B64` once, while that secret is empty and the
  `SECRETS_TOKEN` secret is set. After the first main build that logs "Saved the signing key", delete `SECRETS_TOKEN`
  and its GitHub token.
- `.github/signing-cert.sha256` holds the SHA-256 of the signing certificate every published build must carry (it's
  public: anyone can read it from the APK). Publish refuses a build signed with anything else. A deliberate key change
  means changing this file in the same pull request, and one uninstall of the app on the phone.
- Dec 30: the key that signed builds 759 to 831 (certificate 8d35f282…) was lost from the cache before it was saved. The key
  saved as `SIGNING_KEYSTORE_B64` signs with 8e4115b3…, now the pinned one. Phones with a 759 to 831 build need one uninstall.
