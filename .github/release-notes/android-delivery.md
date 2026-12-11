# Android delivery build — v0.0.20

This release contains signed-by-GitHub build artifacts for distributing the Android app.

## What's new since v0.0.19

### Smaller, optimized app code
- Release builds are now shrunk, optimized and obfuscated with R8. This addresses Google Play Console's "DEX code optimization" warning (Obfuscation 0%). Unused code and resources are removed.
- No visible changes to the app itself.

## What's included
- **Android App Bundle (.aab)** for uploading to Google Play Console. The R8 mapping file is included in the bundle, so Play Console can deobfuscate crash reports.
- **Android APK (.apk)** for direct installation on devices.

## How to use
1. **Google Play upload**: Use the `.aab` file from the release assets when creating a new release in the Play Console.
2. **Direct install**: Download the `.apk` asset and sideload it on a device (enable "Install unknown apps" when prompted).

## Notes
- These artifacts are generated from the tagged commit that created this release.
- The R8 build was checked on a Samsung SM-A266B: camera, detection, Settings and reading a real plate all work.
- Plate auto exposure has been checked on a Samsung SM-A266B, but not yet on real plates at night.
