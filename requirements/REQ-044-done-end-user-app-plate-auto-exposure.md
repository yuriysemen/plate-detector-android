---
id: REQ-044
title: End-User App — Plate-Aware Auto Exposure
status: done
priority: medium
depends_on: REQ-043
---

## Summary

When plates are detected, the end-user app asks the camera to set its exposure on the largest
plate. The aim is to keep the plate number readable for OCR, instead of exposing for the scene as a
whole. A switch in Settings → Camera turns this on and off. It's on by default.

## Motivation

The camera's auto exposure averages the whole frame. Plates are retroreflective, which causes two
problems:

- **At night**, under headlights or the flashlight, a plate comes out as a white blob. The detector
  may still find it, but OCR reads nothing.
- **In daylight**, a plate on a car in shadow against a bright sky comes out too dark.

The manual EV slider (REQ-043) can fix this, but only one scene at a time and only by hand.

## Design

Two options were considered. The user chose **(1)**.

1. **Meter on the plate.** Hand the plate's position to the camera's own exposure (AE) as a
   metering region. This uses the camera's proven exposure logic and needs no tuning.
2. **Auto-EV control loop.** Measure how bright the OCR crop of the plate is, then step the EV up
   or down with damping. This was deferred: it's slower at about 2 analysed frames/s, it needs
   tuning, and it risks flicker. Revisit it only if night plates still clip with (1).

Behaviour (`LivePlateDetectionScreen.kt`):

- On each analysed frame with detections, `plateMeteringTarget()` picks the **largest** detection
  by area. It converts the centre of that detection to preview-view coordinates, using the same
  fit-center mapping as the box overlay.
- `meterExposureOn()` sends a `FocusMeteringAction` with **`FLAG_AE` only**. There's no AF, so the
  image doesn't refocus every 1.5 s. The action uses `setAutoCancelDuration(2 s)`. It is skipped if
  `isFocusMeteringSupported()` is false.
- Re-metering happens at most every **1.5 s** (`PLATE_METER_INTERVAL_MS`) while plates stay in view.
  About 2 s after the last plate is gone, the auto-cancel returns the camera to whole-scene metering.
- After a manual tap-to-focus, plate metering pauses for **3 s** (`MANUAL_TAP_GRACE_MS`), so it
  doesn't override the user's tap.
- While the feature is on, the manual **EV slider is disabled** (label "Exposure: Auto") and EV 0
  is applied, so the camera alone decides exposure. The manual EV value is kept and applied again
  when the feature is turned off. (Changed 2026-12-11; originally the slider stayed active as a
  fine adjustment on top of the metering.)
- The setting is **"Auto exposure for plates"** in Settings → Camera. It's persisted in `ModelPrefs`
  as `plate_auto_exposure` (default `true`) and shown on every device. On a camera without AE
  regions, turning it on simply does nothing.

## Verification

- Unit tests: `PlateMeteringTargetTest` (4 tests) covers choosing the largest plate, the fit-center
  and letterbox mapping, and the empty or unknown-size cases.
- On a Samsung SM-A266B on 2026-12-10, while plates were in view, logcat showed
  `startFocusAndMetering: updating 3A regions only` about every 1.6–1.8 s, each completing with
  `Result3A(status=0)`. There were no crashes.
- **Not yet verified:** the effect on real reflective plates at night, or on backlit plates in
  daylight. The on-device test used plate photos on a monitor.
- The disabled-slider change (2026-12-11, v0.0.19) was verified by hand on the SM-A266B: with the
  feature on, the slider is greyed out and reads "Exposure: Auto"; turning it off re-enables it.

## Out of scope

- Option (2), the brightness-driven auto-EV loop.
- Metering on several plates at once. Only the largest plate is used.
