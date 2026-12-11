# Android delivery build — v0.0.19

This release contains signed-by-GitHub build artifacts for distributing the Android app.

## What's new since v0.0.18

### Settings
- The manual exposure slider is now disabled while **Auto exposure for plates** is on, and the camera ignores the manual value. Your manual value comes back when you turn auto exposure off.
- Settings now has a back arrow next to the title, so you can return to the camera without the system Back gesture.

## What's included
- **Android App Bundle (.aab)** for uploading to Google Play Console.
- **Android APK (.apk)** for direct installation on devices.

## How to use
1. **Google Play upload**: Use the `.aab` file from the release assets when creating a new release in the Play Console.
2. **Direct install**: Download the `.apk` asset and sideload it on a device (enable "Install unknown apps" when prompted).

## Notes
- These artifacts are generated from the tagged commit that created this release.
- Plate auto exposure has been checked on a Samsung SM-A266B, but not yet on real plates at night.
- Plate number formatting has been checked on a Samsung SM-A266B using plate images on a screen.
- The Settings changes in this release were built and installed on a Samsung SM-A266B; the disabled slider and back arrow were not checked there by tapping through.
