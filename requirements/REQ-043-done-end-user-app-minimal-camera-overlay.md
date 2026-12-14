---
id: REQ-043
title: End-User App — Minimal Camera Overlay, Detecting Indicator, Camera Controls in Settings, No Model or Resolution Picker
status: done
priority: medium
depends_on: REQ-039
---

## Summary

The end-user app's camera screen now shows only the full-screen preview, the detection boxes, a
settings button (top-left), a **pulsing red "detecting" dot** (top-right), and a short **detection
status** between them ("DETECTING..." / "DETECTED"). The old diagnostic status text and the on-screen
camera controls are gone from the camera screen. Exposure compensation and the flashlight are now in
**Settings → Camera**. Zoom has no buttons or slider at all. It's pinch-to-zoom using the camera's
own zoom.

## Motivation

The top status text showed zoom ratio, detection count, inference latency, and the model name and
source. That is developer diagnostics, not something an end user needs. It and the bottom zoom
buttons and EV slider covered part of the preview. The user only needs to know one thing at a
glance: is detection running?

## Design

### Camera screen (`LiveDetectionUi`)

- **Removed:** the centre status text (`<zoom>× | <n> det | <ms> ms` / "Detected: —") and the model
  label under it, the 1×/2×/3× zoom buttons and EV slider at the bottom, and the torch button at
  the top right.
- **Added:** `DetectingIndicator`, a 14dp red dot at the top right. It sits in a 48dp box so it lines
  up with the settings button on the left. It follows real analysis rather than running a fixed
  animation. Each time a frame finishes analysis, the dot jumps to light red `#FF5252` and fades back
  to dark red `#8B0000` over 600 ms. It therefore pulses at the scan-interval rate, and if analysis
  stalls it stays dark red. It appears only after the first frame of the camera session has been
  analysed, and only while detection is enabled: the app is in the foreground and detection is not
  stopping to open Settings. Screen readers announce it as "Detecting".
- **Added (follow-up request):** a status text centred between the menu button and the dot
  (`detectionStatusText()`):
  - `DETECTING...` while the latest analysed frame has no detections.
  - `DETECTED` when it has at least one detection box, whether or not OCR read the plate text.
    (Until 2026-12-14 this was `Detected: N items`; see the update below.)

  The status is shown only while detection is running (permission granted, camera bound, detection
  enabled). It replaces the old diagnostic line with something an end user can read: no zoom,
  latency, or model name. Unit-tested in `DetectionStatusTextTest`.
- **Fixed:** the "Camera permission required" text is moved down below the top bar. Before, the
  settings button overlapped it.
- **Kept:** tap-to-focus (with the focus ring), the box overlay and labels, and the beep.

### Zoom: pinch with camera zoom (no controls, no pan)

This went through several iterations at the user's request:

1. Camera zoom with 1×/2×/3× chips in Settings.
2. A 1×–5× slider in Settings.
3. Screen-level zoom + drag-pan.
4. Camera zoom, pinch only. **This is the final design.**

**Why not screen zoom + pan.** On the device, the user noticed that with 3 plates in the camera's
view, zoomed in so only one was visible, the status still said 3. Screen zoom only magnifies the
displayed preview. The detector still gets the whole 640×480 frame, so it counts plates that aren't
visible, and it gets no extra detail: at 5× the visible area is only about 128×96 analysis pixels.

**Why camera zoom.** CameraX `setZoomRatio` crops the full-resolution sensor *before* the frame is
scaled down to 640×480, so a zoomed-in plate gets proportionally more pixels for the detector. On
phones with a telephoto lens, CameraX switches to it automatically. The analysed frame is exactly
what's on screen, so the count matches the view.

The cost is that the zoom is always centred. There's no pan: you aim by moving the phone, like any
camera app. The test phone, a Samsung SM-A266B (Galaxy A26), has no telephoto lens. Its back
cameras are a 4 mm main and a 1.64 mm ultrawide, and zoom is a 1–8× sensor crop.

Sensor-crop panning with Camera2 `SCALER_CROP_REGION` was considered and not built. It would work
on the test phone, which reports `FREEFORM` cropping, but many phones only support a centred crop.

What it does:

- Pinch changes the camera zoom over the camera's full range.
- A double-tap resets to 1×.
- Tap-to-focus and the box overlay work unchanged. The preview and the analysed frame share the
  same zoom, so no coordinate remapping is needed.
- The zoom ratio is session-only, held in `LivePlateDetectionScreen` as `rememberSaveable`. It's
  re-applied when the camera rebinds after Settings, and each launch starts at 1×.

### Settings → Camera (`SettingsScreen` / `CameraControlsSection`)

This section comes after "Scan interval". When Settings is open the camera is unbound, so
what the camera supports is read from its static `CameraInfo`
(`ProcessCameraProvider.getCameraInfo(DEFAULT_BACK_CAMERA)`, in `CameraCapabilities.kt`). The whole
section is hidden if that information can't be read, or if the camera supports neither exposure
compensation nor a flash.

| Control | Behaviour |
|---|---|
| Exposure | EV slider over the camera's compensation range, labelled `EV ±x.x`. Hidden when compensation isn't supported. |
| Flashlight | Switch, shown only when the camera has a flash unit. The torch is on only while detection runs, so it is off in the background and while Settings is open. The setting itself is kept. |

The values are held in `LivePlateDetectionScreen` as `rememberSaveable` state. They survive rotation
and the trip to Settings and back, but they are not saved to `SharedPreferences`: EV and the
flashlight start at 0 and off on every launch. `LiveDetectionUi` applies them with
`LaunchedEffect(camera, …)` when the camera binds and whenever a value changes, clamping each value
to the camera's range.

Behaviour changes from before:

- EV is no longer reset to 0 when the model changes. It is now set on the same screen as the model,
  so a reset would undo a choice the user had just made.
- Before, the torch switched itself off for good when detection stopped. Now it comes back on when
  detection resumes, if the setting is on.

### No model picker

The model ships inside the APK. A user can't add or swap it, so the Settings model list (radio list,
"Built into app" / "Bundled with the app" labels, `.txt` description) offered no real choice. It has
been removed:

- `SettingsScreen` no longer takes `models` / `selectedModelId` / `onPick`. It takes `onClose`, and a
  single `confidence` / `onConfidenceChange` for the bundled model.
- `LivePlateDetectionScreen` always uses `models.first()`, the first valid model in
  `assets/models/` by file name. The persisted `selected_model_id` key and the `isModelEnabled`
  routing flag are gone. An old `selected_model_id` value left on a device is ignored.
- First launch no longer opens Settings to pick a model. The app goes straight to the camera.
  Settings opens only when the user taps the gear. The "Settings open" flag is plain `remember`,
  not saved state, so an app restored after Android killed it in the background reopens on the
  camera, never on Settings. Defaults that apply without visiting Settings: confidence 0.5,
  scan interval 1 s, plate auto exposure on, flashlight off.
- The confidence threshold is still stored per model id, so a future build with a renamed model
  file starts at the default 0.5.
- `sourceLabel()` was removed because nothing used it any more.

### Analysis resolution fixed at Low

The Settings "Analysis resolution" picker (Default / Low 640×480 / HD 1280×720) has been removed.
Analysis now always runs at **640×480** (`ANALYSIS_SIZE` in `LivePlateDetectionScreen.kt`), through
`ResolutionSelector` with `FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER`. The `AnalysisResolution` enum,
its `ModelPrefs` key and getter/setter, and the `key(spec.id, analysisResolution)` rebind are all
gone. An `analysis_resolution` value left on a device by an older install is ignored. Low was
chosen because it is fastest and uses the least memory.

**Update 2026-12-11 — 16:9.** On a tall phone the 4:3 picture left large black bars, so `Preview`
and `ImageAnalysis` now both use a 16:9 `AspectRatioStrategy` and analysis runs at **640×360**
(on the SM-A266B: 1920×1080 preview + 640×360 analysis). Both streams share one sensor crop, so
the analysed frame still equals the picture on screen. The picture is fit-centred below the top
bar's visible content, with equal gaps above and below it, and `MainActivity` hides the system
navigation bar (swipe up to show it briefly).

**Update 2026-12-14 — full-screen picture.** The preview now fills the whole screen edge to edge
(`PreviewView.ScaleType.FILL_CENTER`, under the status bar), and the menu button, status text and
red dot are drawn over the picture on a soft dark gradient. `TOP_BAR_VISIBLE_BOTTOM` is gone. The
overlay, `plateMeteringTarget()` and `isInsideDisplayedFrame()` switched to the fill-centre mapping
(`max` scale). Trade-off: on a 20:9 phone about 10% of each side of the 16:9 frame is cropped off
screen; the detector still analyses the full frame, so a plate there beeps without a visible box.
Verified on the SM-A266B (debug build).

**Update 2026-12-14 — status without a count.** The status now reads `DETECTING...` / `DETECTED`.
The `Detected: N items` count was dropped at the user's request: a number on screen invites the
question "what is that?" when it doesn't obviously match the boxes.

### Crash fix found during on-device testing

When the camera screen closed (opening Settings, leaving the app), a frame result already queued
to the main thread could still be delivered. It then called `startTone` on the beep's
`ToneGenerator`, which had already been released, causing `RuntimeException: Method called after
release()`. This bug predates REQ-043.

The fix: `CameraPreviewWithAnalysis` now has an `alive` flag, cleared in `onDispose`. It drops late
`onResult` / `onProcessingChanged` / `onCameraReady` callbacks, and skips camera binding if the
provider becomes ready only after disposal. The beep call is also wrapped in `runCatching`.

### Bug fix: detection count far too high (duplicate output rows)

The new status text exposed a bug that had always been there. With 3–4 plates in view it showed
"Detected: 27 items", and in one screenshot "Detected: 49 items" with only 3 boxes. A temporary log
of the raw model output showed the cause. The model's fixed `[1, 300, 6]` output pads unused rows
with **exact copies of the top detection**: row 0 and rows 258–299 held the same box. Every copy
passed the score threshold, and they're drawn on top of each other, so only one box was visible. The
old screen showed the count only in small grey text, so this had gone unnoticed.

The fix is `suppressDuplicates()` in `PlateDetector.kt`, run on every frame. It drops exact repeats
and same-class boxes whose IoU with a higher-scoring box is ≥ 0.7, and returns the highest score
first. It's unit-tested in `SuppressDuplicatesTest` (5 tests). After the fix, the device showed
"Detected: 5 items" with exactly 5 boxes on screen. This also clears the ROADMAP backlog item
"NMS / deduplication".

## Out of scope

- Saving the zoom, EV, or flashlight settings between app launches.
- Panning while zoomed. It would need a sensor-crop window that can move, which isn't reliably
  supported across phones.
- Showing detection count or latency anywhere else in the app.

## Status

Built, and unit tests pass (`:app:testDebugUnitTest :app:assembleDebug`, including
`DetectionStatusTextTest` and `SuppressDuplicatesTest`). Partly tried on a Samsung SM-A266B on 2026-12-10, on earlier builds of this
change:

- The camera screen showed only the settings button and the dot, with no crashes.
- Settings showed the Camera section, when it still had zoom chips.

Since then the camera screen has shipped in v0.0.16–v0.0.20 and was used on the SM-A266B: pinch
zoom, the status text, no model picker, and the Settings round trip. The 2026-12-14 full-screen
picture and the `DETECTED` status (without a count) were checked on the SM-A266B on a debug build
and ship in v0.0.21. Not yet checked by hand: double-tap reset and the flashlight.
