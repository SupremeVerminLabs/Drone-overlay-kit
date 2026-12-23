# Real-drone tests

Nothing in this app has touched a real drone yet. The maths is unit-tested and the APK builds, but everything that talks to DJI
needs these checks. Do them in order, in an open field, with the DJI Fly app installed as a backup.

## On the bench (propellers OFF)

1. **Key and connection:** plug the RC-N1 into the phone, turn on the drone, open the app. The top bar should name the drone
   (DJI Mini 2 or Mavic Air 2) and show battery, GPS and signal.
2. **Live video:** the camera picture fills the screen, not stretched; tap the small map to swap.
3. **Camera:** switch Photo/Video mode, take a photo, start and stop a video. Check the files on the drone's card.
4. **Gimbal:** ▲ ▼ Level Down move the camera; the number under "Gimbal" follows. Also tilt with the remote's wheel and see if
   the number follows (if it doesn't, the drone isn't reporting the angle and the footprint/AR will lag behind the wheel).
5. **DJI simulator:** Menu › DJI simulator. Take off and land in the simulator; the motors must stay off. Restart the drone after.

## First flight (low, slow, close)

6. **Take off** with the app's hold button; it should hover at about 1.2 m. **Land** with the app.
7. Fly 20-30 m out at 15 m height: check height, distance, speed and heading against DJI Fly's numbers.
8. **Return home** from 50 m out; then **Stop return home** halfway on a second try.
9. Landing protection: land on grass and see if "Confirm landing" appears and works.

## Map, footprint, AR

10. **Footprint:** with the gimbal straight down at 30 m, the yellow box should be centred under the drone; tilt to -45° and
    the box should be about 30 m ahead. Compare with what the video shows.
11. **AR pins:** import a KML with a pin on something visible (a corner of a building, a car). Fly toward it: the pin should sit
    on it, within a few degrees. Note how far off it is, and whether it improves a minute after takeoff (compass settling).
12. **Lidar layers:** switch on a hillshade and the 10 ft contours near home.
13. **Weak signal / low battery warnings** show up as you'd expect (don't push these on purpose).
