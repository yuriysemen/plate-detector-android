# Android delivery build — v0.0.18

This release contains signed-by-GitHub build artifacts for distributing the Android app.

## What's new since v0.0.17

### Plate numbers, properly formatted
- The label above a plate now shows the number formatted the way it's printed, for example `AA 2345 BC`, instead of raw run-together text.
- The app knows Ukrainian plate formats, including square two-row plates, and the current formats of 16 EU countries: Poland, Slovakia, Hungary, Romania, Bulgaria, Germany, Czechia, Lithuania, Latvia, Estonia, France, Italy, Spain, Portugal, Belgium and the Netherlands.
- Commonly confused characters are corrected based on where they sit in the format. A digit where a letter belongs becomes a letter (`8` → `B`), and a letter where a digit belongs becomes a digit (`B` → `8`). A correction is only made if the result is a letter that country actually uses on its plates.
- Stray characters picked up from the plate frame or the blue country band are ignored.
- Text that doesn't match any known plate format is no longer shown.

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
