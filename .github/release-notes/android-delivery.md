# Android delivery build — v0.0.21

This release contains signed-by-GitHub build artifacts for distributing the Android app.

## What's new since v0.0.20

### Full-screen camera picture
- The camera picture now fills the whole screen, edge to edge. The settings button, status and red detecting dot are drawn over the picture on a soft dark gradient.
- On tall phones a thin strip at each side of the camera frame is off screen. Detection still looks at the whole frame.

### Simpler status and box colours
- The status at the top reads **DETECTING...** or **DETECTED**, without a count.
- A box is **green** when the plate number matched a known Ukrainian or EU plate format, and **red** otherwise.

## What's included
- **Android App Bundle (.aab)** for uploading to Google Play Console. The R8 mapping file is included in the bundle, so Play Console can deobfuscate crash reports.
- **Android APK (.apk)** for direct installation on devices.

## How to use
1. **Google Play upload**: Use the `.aab` file from the release assets when creating a new release in the Play Console.
2. **Direct install**: Download the `.apk` asset and sideload it on a device (enable "Install unknown apps" when prompted).

## Notes
- These artifacts are generated from the tagged commit that created this release.
- The full-screen picture and the new status/box colours were checked on a Samsung SM-A266B on a debug build; this release (R8) build has not yet been run on a device.
- Plate auto exposure has been checked on a Samsung SM-A266B, but not yet on real plates at night.
- The Play Store listing text in `android-end-user-app/play_assets/listing details.txt` has been updated (OCR is no longer "planned"; the Audio permission line was removed, since the app only asks for the camera).
