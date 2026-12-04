# The Wall for Android

Holds the apps you choose behind a **stare**: open a held app, a browser or a walled
site, and the phone asks you to hold your gaze on the front camera for a few seconds
first. Then it opens for a timed window.

It's the Android companion to [The Wall for Windows](https://github.com/versenlabs/wall-desktop). It works on its
own once set up, and syncs sites and settings with the PC whenever it's plugged in.

## Privacy

- **No internet permission.** The app can't send anything anywhere.
- The face tracking (MediaPipe) runs on the phone. No image is stored or sent.
- Its only link to the outside is adb, over USB, to the Wall on your own PC.

## Setup

Some of what the app needs can't be granted from the phone itself:
`WRITE_SECURE_SETTINGS`, the device admin, and the accessibility service. The Wall for
Windows grants them once over USB, from its PHONE card:

1. Turn on USB debugging on the phone.
2. Plug it into the PC running The Wall. In the PHONE card, press INSTALL THE PHONE APP…,
   then PAIR THE PHONE….
3. On the phone, choose what to hold and tap START HOLDING.

The desktop app is the tested route. By hand, the key grant is:

```
adb shell pm grant app.versenlab.thewall.phone android.permission.WRITE_SECURE_SETTINGS
```

then allow the camera, the overlay, the device admin and the accessibility service in
Settings. `grantApp` in wall-desktop's `phone.js` has the full list.

## What "holding" means

- An accessibility service sees which app is in front and reads a browser's address bar,
  so a held app or a walled site goes to the stare first.
- While holding, the app guards the Settings pages that would switch it off, and a device
  admin stops it from being uninstalled. To uninstall: tap STOP HOLDING in the app, then
  turn off its device admin and uninstall it in Settings. Under hard lock, STOP HOLDING
  takes the settings door first (a written request, 24 hours, a stare).

## Build

The stare screen and MediaPipe files come from the desktop repo, included as the
`wall-desktop` submodule and pinned to a desktop release:

```
git clone --recurse-submodules https://github.com/versenlabs/wall-phone.git
cd wall-phone
./gradlew assembleRelease
```

To build against another desktop checkout, pass `-PwallDesktop=<path>`. A release build without a
`keystore.properties` comes out unsigned. Releases are reproducible: building a tag gives
the same APK as the one on the Releases page, apart from its signature.

Tests: `./gradlew test` (the policy logic runs on the plain JVM).

Needs JDK 17 and the Android SDK (compileSdk 35). There are no runtime libraries: only
the Android framework.

## Known limits

- Safe Mode stops the service until the next normal boot.
- In-app browsers (WebViews) aren't browsers to this; hold the app itself.
- Per-site checks only work in browsers whose address bar it knows.

## License

GPL-3.0-or-later. See `LICENSE`. The MediaPipe files copied in at build time are
Apache-2.0; see `THIRD-PARTY.md` in [wall-desktop](https://github.com/versenlabs/wall-desktop).
