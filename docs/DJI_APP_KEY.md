# Getting the DJI app key

DJI's SDK only talks to a drone from an app that has a key from DJI. The key is free, and it's tied to this app's package name.
Registering means signing in with a DJI account and accepting DJI's developer terms, so it's yours to do.

## 1. Make the key (about 5 minutes)

1. Open https://developer.dji.com on a computer and click **Log in** (top right). Use your DJI account, or click **Sign up**.
2. If asked, finish the developer profile (name, country, "personal" developer is fine).
3. Click your name (top right) and choose **User Center** (or **Developer Center**), then **Apps** in the left menu.
4. Click **Create App** and fill in:
   - **App Type:** Mobile SDK
   - **App Name:** DroneSurvey
   - **Software Platform:** Android
   - **Package Name:** `com.supremeverminlabs.dronesurvey` (exactly this, it must match)
   - **Category / Description:** anything, e.g. "Personal survey flight app"
5. Click **Create**. DJI emails an activation link: open it.
6. Back on the **Apps** page, click **DroneSurvey** and copy the **App Key** (a long string of letters and numbers).

## 2. Put the key into the build

1. Open https://github.com/SupremeVerminLabs/Drone-overlay-kit/settings/secrets/actions
2. Click **New repository secret**.
3. **Name:** `DJI_API_KEY` and **Secret:** paste the App Key. Click **Add secret**.
4. Open https://github.com/SupremeVerminLabs/Drone-overlay-kit/actions/workflows/build.yml, click **Run workflow**, keep branch
   `main`, and click the green **Run workflow** button.
5. When it finishes (about 10 minutes), download `DroneSurvey-latest.apk` from the
   [latest release](https://github.com/SupremeVerminLabs/Drone-overlay-kit/releases/tag/latest) and install it.
   The release notes say "DJI app key included" when it worked.

## 3. First start

The first time the app starts with a key, the phone needs internet so DJI can check the key. After that it works offline.
Menu › Settings › About shows whether the build has a key and what DJI answered.

Building on your own computer instead: put `dji.apiKey=YOUR_KEY` in a file called `local.properties` in the project folder.

## Optional: one signing key for every build

This repository is public, so no signing key is kept in it. Without one, each build is signed with a throwaway key and Android
refuses to install a newer build over an older one (uninstall first; that also clears the app's saved settings and KML files).
To fix that, add one more repository secret named `SIGNING_KEYSTORE_B64` holding a base64-encoded Android keystore (alias
`androiddebugkey`, passwords `android`, or set `SIGNING_KEY_ALIAS`, `SIGNING_KEYSTORE_PASSWORD` and `SIGNING_KEY_PASSWORD` too).
Ask Claude to make one for you if you want it.

Note that the APKs on this public repository's release carry the DJI app key, as every DJI app's APK does.
