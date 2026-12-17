---
id: REQ-046
title: Collection App — End-User App Look (Full-Screen Camera, Minimal Overlay), Fixed HD Frames, Plate Patterns, Duplicate Boxes
status: done
priority: medium
depends_on: REQ-040, REQ-042, REQ-043, REQ-045
---

## Summary

The collection app's camera screen now looks like the end-user app's (REQ-043): the picture fills
the whole screen, the system navigation bar is hidden, and a top bar on a dark gradient shows only
the settings button, a `DETECTING...` / `DETECTED` status and a red dot that flashes once per
analysed frame. The collection-only features stay: the manual capture and burst buttons sit before
the dot, the burst counter shows under the status, and the storage banners show under the top bar.

Along with the look, the collection app took over three behaviours from the end-user app:

- a fixed analysis frame size (no Settings picker);
- plate-number resolution with green/red boxes (REQ-045);
- removal of the model's duplicate boxes.

It also got a fix for a camera bug found while testing this on a device.

## Design

### Camera screen (`LiveDetectionUi`)

- **Full screen.** `PreviewView.ScaleType.FILL_CENTER`, edge to edge under the status bar. The box
  overlay uses the matching fill-centre mapping (`max` scale). `MainActivity` hides the navigation
  bar (immersive, swipe up to show it briefly; re-hidden on window focus).
- **Removed from the camera screen:** the `<zoom>× | <n> det | <ms> ms` text and the model label,
  the 1×/2×/3× zoom buttons, the EV slider and the torch button.
- **Top bar:** menu (left) · status (centre; burst progress under it) · capture + burst buttons
  (only when `captureActive`) · red detecting dot (right, `analysisTick`-driven, dark if analysis
  stalls).
- **Zoom:** pinch only (camera `setZoomRatio`); double-tap resets to 1×. Zoom, EV and torch state
  are hoisted to `LivePlateDetectionScreen` (session-only), so they survive the Settings round-trip.
- **Torch** is lit only while detection runs.

### Settings

- Back arrow top-left (same as system Back: applies the model selection).
- New **Camera** section: exposure slider and Flashlight switch. Capabilities come from
  `CameraCapabilities.kt` (copied from the end-user app), which reads the back camera's static info
  so the controls work while the camera is unbound.
- **Auto exposure for plates** (REQ-044 port), on by default and persisted as
  `plate_auto_exposure`. On frames with detections an AE-only `FocusMeteringAction` is sent on the
  largest plate (`plateMeteringTarget()` / `meterExposureOn()`), at most every 1.5 s, auto-cancelled
  2 s after the plates leave, and paused for 3 s after a manual tap-to-focus. Unlike the end-user
  app, which greys the slider out, the exposure label and slider are **hidden** while auto is on
  (EV 0 is applied) and appear when it's turned off; the saved manual EV then applies again.
- **Analysis resolution picker removed.** Frames are always 1280×720 (`ANALYSIS_RESOLUTION =
  AnalysisResolution.HD`). It's 16:9, so the full-screen picture is cropped like the end-user app's,
  and it's one of REQ-042's permitted dataset sizes. The end-user app's 640×360 is not, so it
  wasn't used. The `AnalysisResolution` enum and the REQ-042 frame-size checks are unchanged. The
  stored `analysis_resolution` preference is no longer read.

### Plate numbers and boxes (REQ-045 port)

- `plates/` (`PlateNumberResolver`, `PlatePatterns`, `PlatePattern`) and the end-user `PlateOCR`
  are copied in. The copied `PlateOCR` also skips crops under 32 px and has a `closed` flag.
- Only a number resolved against a known UA/EU format is shown on the box (`AA 2345 BC`). Boxes are
  green for a resolved number and red otherwise (`plateBoxColor()`), replacing per-class colours.
- OCR text was never saved with training frames, so this changes the display only.

### Duplicate boxes

- `PlateDetector.detectAll()` now ends with `suppressDuplicates()` (exact repeats and same-class
  IoU ≥ 0.7), as in the end-user app. The bundled model pads its 300-row output with copies of its
  top detection, so before this each saved label file could list one plate dozens of times. From
  now on each plate is one label line. Data already uploaded keeps its duplicates.

### Camera unbind fix

- `CameraPreviewWithAnalysis` used to call `ProcessCameraProvider.unbindAll()` on dispose. The
  provider is process-wide, so when two `MainActivity` instances overlapped (seen after an install:
  Samsung's "app updated" relaunch plus a normal launch), the closing one unbound the new one's
  camera. The picture went black and analysis stopped. It now unbinds only its own `Preview` and
  `ImageAnalysis`. An `alive` flag also drops analysis results that arrive after dispose.
- `android-end-user-app/` still has the old `unbindAll()` on dispose. It is probably the cause of its
  one unreproduced first-launch black screen, but it is not changed here.

## Acceptance criteria

- [x] Camera picture fills the screen; nav bar hidden; boxes line up (SM-A266B).
- [x] Top bar shows menu, `DETECTING...`, flashing red dot; no zoom/EV/torch controls on screen.
- [x] Settings has a back arrow and a Camera section (exposure, flashlight); no resolution picker.
- [x] Auto exposure for plates is on by default; the exposure slider is hidden while it's on and
  shown when it's off (SM-A266B). Plate metering itself not yet checked on device in this app.
- [x] Analysis runs at 1280×720 (`ImageReader-1280x720` in the device log).
- [x] Two overlapping activity instances: the surviving one keeps its camera and analysis (device log).
- [x] Plate resolver, box colour, OCR size, status text, duplicate-removal and metering-target unit
  tests pass.
- [ ] A real plate seen on device: green box with formatted number, `DETECTED`, one box per plate.
