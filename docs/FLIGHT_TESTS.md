# Testing DroneSurvey

Nothing in this app has touched a real drone yet. The maths and the demo drone are unit-tested, the APK builds, and an
emulator check opens the app in demo mode and holds Return home on the demo drone. Everything that talks to DJI needs the
checks below. Do them in order, in an open field, with the DJI Fly app installed as a backup.

## Install

1. On the phone, sign in to GitHub in the browser (the repo is private).
2. Open the repo, tap **Releases** (on a phone it's below the file list), open the newest **DroneSurvey build N**, open
   **Assets** and tap **DroneSurvey-latest.apk**.
3. Uninstall any older DroneSurvey first (each build has its own signing key until the optional signing secret is set),
   then open the downloaded file and allow the install.
4. Menu › About should say "DJI app key: included in this build".

## Practice in demo mode (no drone needed)

Menu › Demo mode. The pretend drone circles home at 60 m and answers the buttons; nothing is sent anywhere.

- **Land:** hold to confirm. It descends, stops about 0.6 m up and shows **Confirm landing**; hold that and it touches down.
- **Take off:** hold to confirm. It climbs to 1.2 m, hovers a few seconds, then climbs back to its circle.
- **Return home:** it flies straight back to the green H and lands. Try **Stop return home** on the way: it hovers, then
  carries on circling.
- **Camera:** Photo mode flashes the screen; Video mode's REC button counts up.
- **Map:** tap the small map to make it big, drag it, then tap **Re-center on drone**. The arrow by "To home" in the
  bottom strip points the way home relative to the drone's nose.
- **AR pins:** Menu › KML / KMZ files › add one with pins near you; they show on the pretend camera view and the map.

## On the bench (propellers OFF)

1. **Key and connection:** plug the RC-N1 into the phone, turn on the drone, open the app. The top bar should name the drone
   (DJI Mini 2 or Mavic Air 2) and show battery, signal and GPS.
2. **Live video:** the camera picture fills the screen, not stretched; tap the small map to swap.
3. **Camera:** switch Photo/Video mode, take a photo (the screen flashes), start and stop a video. Check the files on the card.
4. **Gimbal:** ▲ ▼ Level Down move the camera; the number under "Gimbal" follows. Also tilt with the remote's wheel and see if
   the number follows (if it doesn't, the drone isn't reporting the angle and the footprint/AR will lag behind the wheel).
5. **DJI simulator:** Menu › DJI simulator. Take off and land in the simulator; the motors must stay off. Restart the drone after.
6. **Back button:** with the simulator flying, press back once: a message asks for a second press instead of closing the app.

## First flight (low, slow, close)

7. **Take off** with the app's hold button; it should hover at about 1.2 m. **Land** with the app.
8. Fly 20-30 m out at 15 m height: check height, distance, speed and heading against DJI Fly's numbers, and that the arrow
   by "To home" points back at you.
9. **Return home** from 50 m out; then **Stop return home** halfway on a second try.
10. Landing protection: land on grass and see if "Confirm landing" appears and works.

## Switching between DJI Fly and DroneSurvey

Only one app can use the remote at a time. DroneSurvey lets go of it whenever it leaves the screen (Menu › "Free the
remote for DJI Fly when I switch away", on by default) and takes it back when you return. Nothing is sent to the drone
during a switch: it keeps flying on the sticks, and the remote's pause and return-home buttons work the whole time.

To switch: tap **DJI Fly ⇄** in DroneSurvey's top bar. To come back: Recents (or swipe up from the bottom edge and
sideways) and pick DroneSurvey. Double-tapping Recents jumps between the last two apps.

Try it on the bench first (propellers off, drone on, simulator off), then in a hover at 10-15 m, close, with clear space:

11. **To DJI Fly:** tap DJI Fly ⇄. DJI Fly should connect and show video within a few seconds. Note how long it takes,
    and whether DJI Fly asks which app should use the remote (if it does, pick DJI Fly, and don't tick "always").
12. **Back to DroneSurvey:** the banner says "Reconnecting to the remote…" and the flight buttons read "Reconnecting…".
    Within a few seconds the drone's name, video and numbers come back. Note how long it takes.
13. **If it stays on Reconnecting** (after 10 s the banner suggests it): swipe DJI Fly away in Recents (the drone keeps
    flying on the sticks) and wait; if that doesn't do it, unplug and replug the remote's cable. Note which one worked:
    that tells me whether DJI Fly keeps hold of the remote in the background.
14. **Back and forth a few times** in a hover, moving the drone a little with the sticks in each app. The drone should
    never twitch, change mode or start returning home because of a switch.

## Map, footprint, AR

15. **Footprint:** with the gimbal straight down at 30 m, the yellow box should be centred under the drone; tilt to -45° and
    the box should be about 30 m ahead. Compare with what the video shows.
16. **AR pins:** import a KML with a pin on something visible (a corner of a building, a car). Fly toward it: the pin should sit
    on it, within a few degrees. Note how far off it is, and whether it improves a minute after takeoff (compass settling).
17. **Lidar layers:** switch on a hillshade and the 10 ft contours near home.
18. **Weak signal / low battery warnings** show up as you'd expect (don't push these on purpose).

If anything fails, note the step number, what the screen showed, and the build number from Menu › About.
