# Android delivery build — v0.0.17

This release contains signed-by-GitHub build artifacts for distributing the Android app.

## What's new since v0.0.16

### No internet access
- The app no longer has the internet permission. It never needed the internet: detection and text recognition both run on the device.
- Google ML Kit, used for text recognition, used to send Google diagnostic data (device and app information, performance metrics). It can no longer send anything. Nothing leaves the device.

### Devices without a back camera
- Google Play no longer offers the app to devices without a back camera. On those devices it could not work and crashed on launch.

### Fixes
- **Text recognition on small or distant plates.** Plates whose cropped image was under 32 pixels made text recognition fail with an error. They are now skipped quietly.

## What's included
- **Android App Bundle (.aab)** for uploading to Google Play Console.
- **Android APK (.apk)** for direct installation on devices.

## How to use
1. **Google Play upload**: Use the `.aab` file from the release assets when creating a new release in the Play Console.
2. **Direct install**: Download the `.apk` asset and sideload it on a device (enable "Install unknown apps" when prompted).

## Notes
- These artifacts are generated from the tagged commit that created this release.
- Plate auto exposure has been checked on a Samsung SM-A266B, but not yet on real plates at night.
