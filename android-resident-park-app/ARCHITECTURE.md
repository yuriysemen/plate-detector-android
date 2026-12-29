# Architecture

> This app was split down to detection-only per
> [REQ-031](../requirements/REQ-031-done-split-detection-and-training-apps.md). Everything it used
> to do around accounts, capture, upload, and model auto-update — including the "Background upload
> jobs (WorkManager)", "Training data collection", and "Auth-state consistency" sections this
> document used to have — now lives in
> [`../android-training-data-collection-app/ARCHITECTURE.md`](../android-training-data-collection-app/ARCHITECTURE.md) instead. What
> follows describes this app's code as it is today.

## Overview

Single-Activity, fully Jetpack Compose app. No navigation library — navigation is manual state in `LivePlateDetectionScreen`. Camera/detection state lives in composable `remember`/`rememberSaveable` blocks; the gate has one `GateViewModel` (see "Gate control").

## Screen flow

```
MainActivity
  └── LivePlateDetectionScreen          (top-level coordinator)
        ├── NoModelsScreen              (no .tflite bundled; Retry only — no accounts to sign into)
        ├── SettingsScreen              (confidence/scan-interval + Camera section; no model picker, no resolution picker)
        └── LiveDetectionUi             (camera + detection + overlay)
              ├── CameraPreviewWithAnalysis   (CameraX binding)
              ├── MainMenuButton        (top left ☰, gate/MainMenu.kt; REQ-050)
              │     ├── AccessListScreen      ("Every car allowed" switch on top + plates allowed, permanent or until a date)
              │     ├── GateControllerDialog  (pick/pair the ESP32, shared secret, gate input, siren on/off, close delay)
              │     ├── MonitoringScreen      (Gate Monitor phones, REQ-048)
              │     └── Settings…             (→ SettingsScreen)
              ├── GatePanel             (top, under the top bar: gate state, Open, siren (if on), alerts, log)
              └── RecentPlatesBox       (right, under the gate panel: last 3 plates and what was done)
```

`LivePlateDetectionScreen` owns the routing state (`showSettings`, `stopDetectionRequested`). The app
opens straight on the camera, including on first launch. There's no model choice
([REQ-043](../requirements/REQ-043-done-end-user-app-minimal-camera-overlay.md)). The model ships in
the APK and can't be swapped at runtime, so the app always uses the first valid bundled model,
taking the first by file name if a build ever contains several. Settings opens only from the
top-left menu (☰ → Settings…). Closing it with the top-left back arrow (or system Back) returns to the camera. `showSettings` and `stopDetectionRequested` are
plain `remember`, not saved state: if Android kills the process while Settings is open, the
restored app reopens on the camera, never on Settings by itself. Defaults that apply without ever
visiting Settings: confidence 0.5, scan interval 1 s, plate auto exposure on, flashlight off.

## Detection pipeline (per frame)

```
CameraX ImageAnalysis (background thread, ~8 fps throttle)
  │
  ├─ YUV_420_888 → NV21 → JPEG → Bitmap   (toBitmapSafe)
  ├─ rotate by imageInfo.rotationDegrees
  │
  ├─ PlateDetector.detectAll()
  │     ├─ letterbox to model input size (black padding, scale preserved)
  │     ├─ Bitmap → ByteBuffer (RGB float32 or UINT8)
  │     ├─ TFLite Interpreter.runForMultipleInputsOutputs()
  │     ├─ decode output [1, N, 6] → List<Detection>
  │     │     (unproject letterbox coords back to original-image pixels)
  │     └─ suppressDuplicates(): drop exact repeats + same-class IoU ≥ 0.7
  │           (the exported model pads unused rows with copies of its top detection)
  │
  ├─ PlateOCR.recognizePlate()  (if detections not empty and the screen is still alive)
  │     ├─ crop+pad bitmap to detection bounds
  │     ├─ skip crops under 32 px on either side (ML Kit's minimum input size)
  │     ├─ ML Kit TextRecognizer → raw text (+ cleaned alphanumeric text, for the debug log)
  │     └─ PlateNumberResolver.resolve(raw) → PlateNumber? (REQ-045)
  │           (matches UA/EU formats from PlatePatterns, with slot-aware look-alike repair;
  │            only a resolved number reaches Detection.ocrText and the label)
  │           (a `closed` flag makes reads after PlateOCR.close() return null quietly —
  │            close() runs on the main thread while the last frame may still be in OCR)
  │
  └─ results posted to main thread → recompose overlay Canvas + beep
```

**Why `suppressDuplicates()` exists.** The bundled model has NMS baked in (`export_tflite.py`,
`nms=True`), but its fixed 300-row output pads unused rows by repeating the top detection instead of
zeroing them. In a device log, one plate's box appeared in row 0 and again in rows 258–299. Every
copy passed the score threshold, so the count read "Detected: 49 items" with only 3 boxes visible:
the copies are drawn on top of each other. The fix lives in the app, so models already exported
this way work too. It's unit-tested in `SuppressDuplicatesTest`.

Nothing here writes to disk or leaves the device — the pipeline exists purely to render the
overlay and (optionally) beep.

## Model management

Only one origin is ever produced: `DEFAULT` — an asset bundled at build time (downloaded by Gradle
from the latest `model_v*` GitHub Release, or placed manually in `assets/models/`). There is no
runtime download and nothing is ever deletable. `ModelOrigin` still declares `DOWNLOADED` / `CUSTOM`
/ `LEGACY_EXTERNAL` values for type-shape parity with `android-training-data-collection-app`, but they're never
produced here.

`ModelSpec` carries a `ModelSource` sealed class (`Asset`, `FilePath`, `ContentUri`); only `Asset`
is ever used in this app. `PlateDetector.isValidModel()` validates a candidate's tensor shape
before it's offered as selectable — see `CLAUDE.md` for why.

`ModelPrefs` (SharedPreferences) persists the per-model confidence threshold (keyed by model id),
the show-labels flag, the scan interval in ms, and the plate-auto-exposure toggle. There's no selected-model key and no
analysis-resolution key any more. `selected_model_id` / `analysis_resolution` values left by an
older install are simply ignored.

A `.txt` sidecar file with the same base name as a `.tflite` is still read into
`ModelSpec.description`, but it isn't shown anywhere any more. It was only displayed in the model
picker, which has been removed (REQ-043).

## Camera

`CameraPreviewWithAnalysis` binds CameraX `Preview` + `ImageAnalysis` to the lifecycle inside a `DisposableEffect`. It exposes the `Camera` object and `MeteringPointFactory` via `onCameraReady` so `LiveDetectionUi` can attach gesture controls without coupling camera setup to UI logic.

The overlay `Canvas` (sibling of the camera view in a `Box`) handles:
- Bounding box + label rendering. Each box is coloured by `plateBoxColor()`: **green**
  (`PLATE_MATCHED_COLOR`) when the detection's OCR number resolved against a plate pattern
  (REQ-045; `ocrText` is set only then), **red** (`PLATE_UNMATCHED_COLOR`) when nothing was read or
  it matched no format. Evaluated per frame, so a hard-to-read plate can flip between the two.
  (Boxes used to be coloured by class id.) Mapping is fill-center coordinate mapping, `scale = max(viewW/frameW,
  viewH/frameH)`, matches `PreviewView.ScaleType.FILL_CENTER`).
  The preview and this `Canvas` share a full-screen `Box` (edge to edge, under the status bar), so
  the picture fills the whole screen, centre-cropped: on a 20:9 phone about 10% of the 16:9 frame's
  width is cut off on each side. The top bar (menu, status text, red dot) is drawn over the
  picture, on a soft black-to-transparent gradient so the white content stays readable. The
  detector still sees the whole frame, so a plate in a cropped-off strip is counted and beeps but
  its box falls off screen.
- `MainActivity` hides the system navigation bar (`WindowInsetsControllerCompat`,
  `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`; re-hidden in `onWindowFocusChanged`). On the camera
  screen the status bar is hidden too (`MainActivity.setCameraScreen()`, driven by `showSettings`);
  Settings shows it, and full-screen dialogs (access list, monitoring) show it as their own windows.
- Pinch-to-zoom via `detectTransformGestures` → `camera.cameraControl.setZoomRatio()`; double-tap (`detectTapGestures(onDoubleTap)`) resets to 1×
- Tap-to-focus via `detectTapGestures` → `FocusMeteringAction` + animated focus ring. `isInsideDisplayedFrame()`
  (same fill-centre mapping) guards against taps off the picture; with the full-screen picture every
  tap inside the view counts. Outside a tap,
  focus is CameraX's default continuous AF (the app never sets an AF mode).

**Zoom is the camera's own zoom** (REQ-043). It's centred and there's no pan: you aim by moving
the phone, like any camera app. The range is the camera's (`zoomState.min/maxZoomRatio`, 1–8× on the
test Samsung). Because the zoom crops the full-resolution sensor *before* the frame is scaled down to
the 640×480 analysis size, zooming gives the detector real extra detail on distant plates. On phones
with a telephoto lens, CameraX switches to that lens automatically. The analysed frame is exactly
what's on screen, so the detection count matches what the user sees.

A screen-level zoom + pan (magnifying the displayed preview with `graphicsLayer`) was tried and
dropped. The preview looked sharp, but the detector still got the whole 640×480 frame, so zooming
added no detail, and the count included plates that weren't visible. Sensor-crop panning (Camera2
`SCALER_CROP_REGION`) was considered and not built, because many devices only support a centred
crop. The zoom ratio is hoisted to `LivePlateDetectionScreen` (`rememberSaveable`, session-only) and
re-applied with `LaunchedEffect(camera, zoomRatio)` when the camera rebinds after Settings.

The camera screen is deliberately bare ([REQ-043](../requirements/REQ-043-done-end-user-app-minimal-camera-overlay.md)):
nothing but the preview, the box overlay, and a top bar with three items:
- **Settings button** (hamburger, top-left) — opens `SettingsScreen`
- **Detection status** (centre, between the two) — `detectionStatusText(lastDetections.size)`:
  `DETECTING...` while scanning with nothing found in the latest analysed frame, and `DETECTED`
  when that frame has detections. There's no count (it was `Detected: N items` until 2026-12-14):
  a number that doesn't obviously match the boxes on screen only raises "what is that?". Shown only while detection runs (permission
  granted, camera bound, detection enabled), in white `titleMedium` SemiBold.
- **Detecting indicator** (top-right, same row and 48dp footprint as the settings button) — a 14dp
  red dot (`DetectingIndicator`) driven by real analysis, not a free-running animation: every
  completed frame analysis (`onResult`) bumps `analysisTick`, which snaps the dot to light red
  (`#FF5252`) and fades it back to dark red (`#8B0000`) over 600 ms. So it pulses at the scan-interval
  rate, and if analysis stalls it stays dark. Shown only once at least one frame has been analysed in
  this camera session and while detection is enabled (foreground, not stopping for Settings).

The "Camera permission required" screen is offset below the top bar so the settings button doesn't
overlap its text.

Apart from that status, there's no stats text (zoom / latency) and no model label over the preview, and
no on-screen zoom buttons, EV slider, or torch button. Zoom is done by pinching the preview (camera zoom), and
the other two controls are in Settings.

`SettingsScreen` contains, in order: the confidence threshold slider (for the bundled model), the
scan interval slider, and a **Camera** section. There's no model
list. That's the whole screen; there's no
account/upload section.
- **Camera section** (`CameraControlsSection`) — capabilities come from
  `rememberBackCameraCapabilities()` (`CameraCapabilities.kt`), which reads the back camera's static
  `CameraInfo` via `ProcessCameraProvider.getCameraInfo(DEFAULT_BACK_CAMERA)` — works while Settings is
  open and the camera is unbound. The section is omitted if no back camera info is available. Values
  are hoisted to `LivePlateDetectionScreen` as `rememberSaveable` state (session-only, not in
  `ModelPrefs`) and applied by `LiveDetectionUi` through `LaunchedEffect(camera, …)` whenever the
  camera binds or a value changes:
  - **Exposure** — EV slider; range and step from `exposureState`; displays `index × step`; applied
    with `setExposureCompensationIndex()`; hidden when compensation is unsupported. No longer reset on
    model change (it's chosen on the same screen as the model).
  - **Flashlight** — `Switch`; shown only when `hasFlashUnit()`. The torch is lit as
    `torchEnabled && detectionEnabled`, so it's off in the background and while Settings is open,
    but the user's choice is kept and the torch relights when detection resumes.
  - **Auto exposure for plates** (REQ-044) — a `Switch`, on by default and persisted as
    `plate_auto_exposure`. It's shown first in the section. While it's on, the EV slider is disabled (label
    "Exposure: Auto") and EV 0 is applied (`LaunchedEffect(camera, exposureIndex, plateAutoExposure)`);
    the manual EV is kept and re-applied when it's turned off.
- **Plate-aware auto exposure** ([REQ-044](../requirements/REQ-044-done-end-user-app-plate-auto-exposure.md)) —
  this runs in `onResult`. When a frame has detections, `plateMeteringTarget()` takes the centre of
  the **largest** detection and maps it through the fill-center transform into preview-view
  coordinates. The view size comes from the overlay's `onSizeChanged`. `meterExposureOn()` then
  sends `FocusMeteringAction(point, FLAG_AE)` with a 2 s auto-cancel. It's AE only: refocusing
  every 1.5 s would make the image hunt. The action is skipped if `isFocusMeteringSupported()` is
  false.
  - It's rate-limited to one request per 1.5 s while plates stay in view
    (`PLATE_METER_INTERVAL_MS`). About 2 s after the last plate is gone, the auto-cancel returns the
    camera to whole-scene metering.
  - It pauses for 3 s after a manual tap-to-focus (`MANUAL_TAP_GRACE_MS`, `lastManualTapAt`), so
    it doesn't override the user's tap.
  - EV compensation still applies on top of the metering.
  - Verified on device: CameraX logs `updating 3A regions only` with `Result3A(status=0)` about
    every 1.7 s. The target mapping is unit-tested in `PlateMeteringTargetTest`.
- **Analysis resolution** — fixed at 640×360, 16:9 (`ANALYSIS_SIZE`; was 640×480 4:3 until
  2026-12-11). It's applied through `ImageAnalysis.Builder` with a `ResolutionSelector` +
  `ResolutionStrategy` (`FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER`) and the same 16:9
  `AspectRatioStrategy` (`SIXTEEN_NINE`) as the `Preview`, so both streams share one sensor crop.
  The preview is shown full-screen and centre-cropped, so the analysed frame is slightly wider than
  what's visible on a tall phone. The model input is still letterboxed to its own size. It isn't user-configurable: the `AnalysisResolution`
  enum and the Settings picker were removed (REQ-043).
- **Scan interval** — time between frames analysed (5 s / 2 s / 1 s / ½ s / No delay, default 1 s) persisted in `ModelPrefs` as `scan_interval_ms`; applied per-frame via `rememberUpdatedState`; RadioButton list in `SettingsScreen`; no camera rebind needed

**Late-callback guard.** `CameraPreviewWithAnalysis` posts results from the analysis thread to the
main thread. A result can still be queued when the composable is disposed (Settings opened, app
closed). An `AtomicBoolean alive`, cleared in `onDispose`, makes the composable drop those late
`onResult`, `onProcessingChanged` and `onCameraReady` callbacks. It also skips camera binding if the
provider becomes ready only after disposal. The beep's `ToneGenerator.startTone` is additionally
wrapped in `runCatching`. Before this guard, a late result could reach the already-released
`ToneGenerator` and crash with `RuntimeException: Method called after release()`. This was seen on
a device on 2026-12-10.

Processing is suppressed when the app is not in the foreground (`ON_STOP` lifecycle event) and `keepScreenOn` is tied to the same flag.

## Plate number resolution (REQ-045)

`plates/` is pure Kotlin with no Android dependencies, so it's covered by `PlateNumberResolverTest`.

- **Catalogue** (`PlatePatterns.ALL`): UA (standard, two-row) and FR, IT, ES, PT, CZ, SK, HU, RO, BG,
  LT, LV, EE, BE, NL, PL, DE. It holds formats issued, or still on the road, since 2010.
  `COUNTRY_ORDER` puts UA first.
- **Normalise:** uppercase, map Cyrillic look-alikes to Latin, and split into tokens. Each token
  keeps the separator before it, so OCR spacing is kept as "breaks". A band code (`UA`, `PL`, …)
  gives a country hint. Up to 3 lines are tried in every order, for two-row plates.
- **Match:** for each pattern and window, each slot keeps a character that already fits, or
  repairs a look-alike (`8 → B` in a letter slot, `B → 8` in a digit slot, and `L → I`), but only
  if the result is in that pattern's alphabet. Up to `min(2, slots / 4)` repairs are allowed. Short
  formats without a region whitelist get none unless the OCR spacing confirms the layout.
- **Guards against false positives:**
  - only whole OCR tokens are skipped, plus one stray glued character at either end;
  - an OCR break where the pattern has none rejects it (or costs extra when it has a whitelist);
  - `strictRegion` (RO, BG) rejects an unknown region code;
  - `requireLayout` (DE, PL, SK) needs exactly the pattern's breaks.
- **Rank:** a weighted score made up of repairs, skipped characters, the region whitelist, the
  country hint, layout and separator agreement, country order and pattern priority. Lowest wins.
- **Output:** `PlateOCR` stores the `PlateNumber` on `OCRResult.plate`. The analyzer copies only
  `plate.formatted` into `Detection.ocrText`, so unresolved text never reaches the label. Debug
  builds log each resolution as `Plate: '…' <country> <patternId> repairs=… skipped=… region=…`.

## Gate control

```
camera frame → resolved plates → GateViewModel.onPlatesRecognized
                                      │  (also HOLD <close delay> while a plate is in view during a countdown)
                                      ▼
                               GateController  (pure Kotlin, explicit clock, unit-tested)
                                 access list → open / reject / "came in behind" / "let in by remote"
                                 alerts: held open, alarm, controller offline, did not close, not opened
                                      │ GateDevice interface
                                      ▼
                               BleGateDevice  (pure Kotlin: reeds → status/motion, signed commands)
                                      │ GateLink (one signed line per write)
                                      ▼
                               BleGateClient  (Android GATT: connect, bond, queue, reconnect)
                                      │ Bluetooth LE
                                      ▼
                               ESP32 gate controller (../esp32-gate-driver)
```

- **`GateController`** owns decisions: an allowed plate opens; a refused one needs 2 equal reads
  within 5 s; a one-character variant of a car let in within 2 min is treated as a misread; a car
  seen while the gate is already open is recorded as "came in behind" (or "let in by remote" if
  the gate was opened by its own controls). An opening the app didn't command is logged as
  "Gate opened by remote or control panel". An Open while the controller is offline raises
  "Not opened" (never silent). It watches `device.online` and `device.closeFailed` for alerts.
- **`BleGateDevice`** turns `state` notifications (two reed switches) into status and motion
  (leaving the closed end = opening, leaving the open end = closing, between the ends longer than
  a travel = stopped), signs commands (`CommandSigner`: HMAC-SHA256 with the boot/connection nonce
  from `info`; the counter follows the clock in tenths of a second since 2026-01-01, so an app
  restart never reuses a number while the controller keeps its session), refreshes the siren every 30 s while on, sends
  `CONFIG AUTOCLOSE n` when the controller reports a different delay, and collects `ERR …`
  refusals for the event log. Offline = no `state` for 15 s.
- **`BleGateClient`** does the Android side: connect by saved address, MTU 185, bond (system PIN
  dialog), read `info`, notifications on `state`/`result`, a one-at-a-time GATT op queue with a
  timeout, reconnect (1/2/5/10 s, alternating with a 30 s capped background connect once paired),
  and immediate drop/reconnect on Bluetooth off/on. `BleGateScanner` finds controllers by service
  UUID for the dialog (with RSSI).
- **Auto-close** is always on (no "closes by itself" mode): the controller closes the gate N s
  (default 20, 5–300) after it's fully open, but **only openings by the app** (an OPEN command);
  remote/control-panel openings are left alone. The countdown runs on the ESP32.
- **"Every car allowed"** (`GateController.everyCarAllowed`): any read plate is treated as on the
  list, and `onUnreadPlate` opens a closed/closing gate after 2 frames with an unread plate (at
  most every 5 s). All boxes are green; the panel shows "Every car allowed".
- **Alarm on/off** (REQ-049, `GateController.setAlarmEnabled`): off refuses `setSiren(true)` (logged
  "Siren not sounded … alarm is off"), stops a sounding siren when switched off, hides the panel's
  siren button, and sends `"alarm": false` in the monitor status so monitors hide "Siren off".
  Alerts are unaffected.
- **Settings** (`gate_prefs`): `access_list` (JSON), `every_car_allowed`, `alarm_enabled` (default true), `gate_single_input`, `gate_address`, `gate_secret`
  (empty = the built-in development secret `BleGateProtocol.DEV_SECRET_HEX`, same as the
  firmware's `secrets_dev.h`), `gate_auto_close_s`.
- **Box colours:** yellow = plate not read, green = on the access list, red = not allowed.

## Key types

| Type | File | Purpose |
|---|---|---|
| `Detection` | `PlateDetector.kt` | Bounding box in original-image pixels + score + classId + OCR result |
| `ModelSpec` | `ModelSpec.kt` | Per-model metadata (id, title, source, conf, origin) |
| `ModelSource` | `ModelTypes.kt` | Sealed: `Asset(path)`, `FilePath(file)`, `ContentUri(uri)` — only `Asset` is produced here |
| `CoordFormat` | `ModelTypes.kt` | `XYXY_SCORE_CLASS` or `YXYX_SCORE_CLASS` — how model output columns map |
| `OCRResult` | `PlateOCR.kt` | Cleaned plate text + confidence estimate + resolved `plate` |
| `PlateNumber` | `plates/PlateNumberResolver.kt` | Resolved plate: `formatted` (`AA 2345 BC`), `normalized`, `country`, `patternId`, repairs, skipped characters, region check, confidence |
| `PlatePattern` | `plates/PlatePattern.kt` | One plate format as a layout (`"LL DDDD LL"`: L = letter, D = digit, `[set]`, separators) + allowed letters, optional region whitelist, validity years, matching flags |
| `CameraCapabilities` | `CameraCapabilities.kt` | Back camera EV range/step and flash presence — drives the Settings camera section (hidden if it has neither) |
| `GateController` / `GateSnapshot` / `RecentPlate` | `gate/GateController.kt` | Gate decisions, alerts, event log, recent plates |
| `GateDevice` | `gate/GateDevice.kt` | The physical gate as the controller sees it (reeds, motion, OPEN, siren, hold, close delay) |
| `AccessEntry` / `AccessDates` | `gate/AccessEntry.kt` | Access list entry (plate, note, optional end date) and date helpers |
| `BleGateDevice` / `BleGateClient` / `CommandSigner` / `GateStateMessage` | `gate/ble/` | Bluetooth gate controller link (see "Gate control") |
| `ModelPrefs` | `LivePlateDetectionScreen.kt` | SharedPreferences wrapper; keys: per-model conf, show-labels, `scan_interval_ms` (default 1000), `plate_auto_exposure` (default true) |

## Permissions and network

Bluetooth for the gate controller: `BLUETOOTH_SCAN` (`neverForLocation`) and `BLUETOOTH_CONNECT`
on Android 12+, requested from the Gate controller dialog; `BLUETOOTH` / `BLUETOOTH_ADMIN` /
`ACCESS_FINE_LOCATION` with `maxSdkVersion="30"` for older Android. `bluetooth_le` is
`required="false"`.

The manifest declares `CAMERA` and requires the back camera (`uses-feature android.hardware.camera`
with `required="true"`). It removes the `INTERNET` permission that ML Kit's `datatransport`
dependency merges in (`tools:node="remove"`), so the app cannot open network connections. ML Kit still
queues its diagnostic events locally and tries to upload them; each attempt fails with a logged
`SecurityException` in `TransportRuntime.Executor`, which is expected and harmless. OCR works
offline because the text-recognition model is bundled in the APK. `ACCESS_NETWORK_STATE` (merged
in, no data access) is kept because `datatransport` schedules its upload job with a network
constraint, which requires it.
