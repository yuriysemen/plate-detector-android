# Android delivery build — v0.0.16

This release contains signed-by-GitHub build artifacts for distributing the Android app.

## What's new since v0.0.14

> v0.0.16 replaces v0.0.15, which Google Play rejected. It contains the same changes, plus the minimum Android version below.

### Minimum Android version
- The app now needs **Android 7.0 (API 24)** or newer. Before, it ran on Android 6.0 (API 23). Google Play's automatic protection requires API 24 or higher.

### Simpler camera screen
- The camera screen now shows only the camera picture. The diagnostic status line (zoom, detection count, latency, model name) is gone.
- A red "detecting" dot in the top-right corner flashes on every analysed frame. If analysis stops, the dot stays dark.
- A status line in the centre shows **"DETECTING..."** or **"Detected: N items"**.
- Pinch to zoom uses the camera's own zoom, so distant plates keep real detail. Double-tap goes back to 1×.
- The camera now uses a 16:9 picture that fills tall screens. It sits centred below the top bar, and the system navigation bar is hidden (swipe to show it briefly).

### Plate-aware auto exposure
- When plates are detected, the camera sets its exposure on the largest plate so the number stays readable. This helps with reflective plates at night and backlit plates.
- Exposure is updated at most every 1.5 s while plates are in view. It goes back to normal 2 s after they leave, and pauses for 3 s after you tap to focus.
- Turn it on or off with **Settings → Camera → Auto exposure for plates** (on by default). The EV slider still applies as an offset.

### Settings cleanup
- New **Camera** section with exposure (EV) and the flashlight. These controls used to be on the camera screen.
- The flashlight is on only while detection is running.
- The model picker and the analysis-resolution picker are removed. The app always uses the bundled model and opens straight on the camera.
- Settings opens only when you tap it. After the system closes the app in the background, it reopens on the camera.

### Fixes
- **One plate counted dozens of times.** The model's padded output made one detection repeat many times. Duplicates are now removed.
- **Crash when leaving the camera screen** ("Method called after release()"). A late frame result could reach the beep sound player after it had been released.
- **OCR use-after-close.** Text recognition is skipped once the camera screen has closed.
- **Taps on the black bars** around the picture no longer draw a focus ring, meter a point outside the picture, or pause plate auto exposure.

## What's included
- **Android App Bundle (.aab)** for uploading to Google Play Console.
- **Android APK (.apk)** for direct installation on devices.

## How to use
1. **Google Play upload**: Use the `.aab` file from the release assets when creating a new release in the Play Console.
2. **Direct install**: Download the `.apk` asset and sideload it on a device (enable "Install unknown apps" when prompted).

## Notes
- These artifacts are generated from the tagged commit that created this release.
- Plate auto exposure has been checked on a Samsung SM-A266B, but not yet on real plates at night.
