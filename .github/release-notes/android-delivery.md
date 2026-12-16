# Android delivery build — v0.0.22

This release contains signed-by-GitHub build artifacts for distributing the Android app.

## What's new since v0.0.21

### New app icon
- A new launcher icon: a Ukraine outline, a gate barrier and a number plate inside green detection corners, on a dark navy background. It replaces the default Android template icon.
- It is an adaptive icon, so it fits round, squircle and rounded-square launchers. On Android 13 and later it also supports themed (one-colour) icons.

### New app name on the phone
- The name under the icon is now **Car Plate Detector**, matching the Google Play listing (it was "Plates Detector").

## What's included
- **Android App Bundle (.aab)** for uploading to Google Play Console. The R8 mapping file is included in the bundle, so Play Console can deobfuscate crash reports.
- **Android APK (.apk)** for direct installation on devices.

## How to use
1. **Google Play upload**: Use the `.aab` file from the release assets when creating a new release in the Play Console.
2. **Direct install**: Download the `.apk` asset and sideload it on a device (enable "Install unknown apps" when prompted).

## Notes
- These artifacts are generated from the tagged commit that created this release.
- No change to detection, reading or camera behaviour since v0.0.21.
- The new icon and name have not yet been checked on a device; launcher previews were checked on a computer.
- New Play Store graphics (512 icon, feature graphic, 2 screenshots) are in `android-end-user-app/play_assets/`. They are uploaded separately in Play Console and do not need this release.
