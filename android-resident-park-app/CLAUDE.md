# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

- Detailed architecture: [ARCHITECTURE.md](ARCHITECTURE.md)
- Feature tracking and backlog: [ROADMAP.md](ROADMAP.md)

## Project overview

**ResiPark** (`com.github.yuriysemen.resipark`): a copy of the end-user app turned into a
residents-only building parking gate. The camera reads plates; plates on the **access list**
(permanent, or until a date) open the gate; the gate is driven by an **ESP32 gate controller over
Bluetooth LE** ([REQ-047](../requirements/REQ-047-draft-esp32-gate-driver.md), firmware in
[`../esp32-gate-driver/`](../esp32-gate-driver/README.md)). All gate code is in the `gate/` package;
see ARCHITECTURE.md → "Gate control". There is no dummy/demo gate any more (removed 2026-12-22);
`SimulatedGate` exists only as a unit-test double.

Inherited from the end-user app (and still true): **detection-only Android app** — real-time on-device license plate detection and OCR.
Uses a YOLO TFLite model for bounding-box detection and ML Kit for text recognition. It stores
nothing, uploads nothing, requires no account, and has no `INTERNET` permission, so nothing can make network calls at runtime (see
[REQ-031](../requirements/REQ-031-done-split-detection-and-training-apps.md)). The
account/capture/upload pipeline this app used to have now lives entirely in
[`../android-training-data-collection-app/`](../android-training-data-collection-app/CLAUDE.md), an internal, unpublished counterpart —
its history is what most of this app's `ROADMAP.md` used to describe.

The working directory for the Android project is `android-resident-park-app/` (this folder); Gradle
commands must be run from here.

ResiPark is **not published**. `../requirements/REQ-039-done-end-user-app-scope-and-deployment.md`
describes the end-user app it was copied from; the gate system is specified in REQ-047. Some
sections below (Play Store, R8 checks, launcher icon and store graphics) were inherited from the
end-user app and matter only if ResiPark is ever released.

## Build commands

```bash
# Debug build
./gradlew :app:assembleDebug

# Unsigned release APK
./gradlew :app:assembleRelease

# Unsigned release bundle
./gradlew :app:bundleRelease

# Run unit tests
./gradlew :app:test

# Run instrumented tests (requires connected device/emulator)
./gradlew :app:connectedAndroidTest
```

Release builds run **R8** (`isMinifyEnabled` + `isShrinkResources`) to satisfy Play Console's "DEX code optimization → Obfuscation" check; the mapping file goes into the AAB automatically. Keep rules are in `app/proguard-rules.pro`. ML Kit needed an explicit keep on its `ComponentRegistrar` no-arg constructors: without it, launch crashes in `PlateOCR`. After adding a library or any reflection, launch a **release** build on a device, because debug builds don't run R8.

Signed release builds require env vars: `ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`, `ANDROID_KEY_PASSWORD`.

## Model files

The `preBuild` task downloads a bundled default model from the latest GitHub Release tagged
`model_v<x.y.z>` (semantic version, private repo) — this happens at **build time only**, on the
developer's machine or in CI; the installed app never makes a network call. For local builds,
three options:

1. **Token in `local.properties`** (recommended) — add `MODEL_DOWNLOAD_TOKEN=ghp_<pat>` (needs
   `repo` scope). The token is also resolved from the Gradle property `MODEL_DOWNLOAD_TOKEN` or
   env vars `MODEL_DOWNLOAD_TOKEN` / `GITHUB_TOKEN` (set automatically in GitHub Actions).
2. **Manual placement** — copy `.tflite` + `.txt` sidecar to
   `app/src/main/assets/models/`; the download step is skipped when the file already exists.
3. **No model** — if neither is available the build succeeds with a `[WARN]`; the app shows a
   "No detection model" screen with a Retry button. There is no runtime download path — a missing
   model can only be fixed by rebuilding or manually placing a file and reinstalling.

## Architecture

The app is entirely single-Activity Compose. `MainActivity` renders `LivePlateDetectionScreen`, which owns the top-level navigation state (settings vs. detection).

**Core flow:**
1. `LivePlateDetectionScreen` — discovers the bundled model, manages prefs, routes between `SettingsScreen` and `LiveDetectionUi`. There's no model picker: the app always uses the first valid bundled model, and opens straight on the camera, first launch included (REQ-043). Settings opens only on the user's tap: `showSettings` is plain `remember`, so a process-death restore lands on the camera.
2. `LiveDetectionUi` — sets up CameraX, runs `PlateDetector` on each frame via `ImageAnalysis` (throttled to ~8 fps), optionally chains `PlateOCR` on each detected bounding box. The screen is minimal (REQ-043): preview + box overlay, the main menu top-left (☰: Access list, Gate controller, Monitoring, Settings; REQ-050), and a red "detecting" dot top-right that flashes once per actually analysed frame (stays dark if analysis stalls), with a centre status between them: `DETECTING...` / `DETECTED` (from the latest analysed frame; no count). Boxes are green when the plate number matched a known format (`plateBoxColor()`), red otherwise. There's no zoom/latency/model text. Direct gestures: pinch-to-zoom using the **camera's** zoom (`setZoomRatio`; centred, no pan; double-tap resets to 1×). The sensor crop happens before the 640×360 downscale, so zoom gives the detector real detail. Also tap-to-focus (`isInsideDisplayedFrame()` guards taps off the picture); otherwise focus is CameraX's default continuous AF. EV compensation and torch are set in `SettingsScreen`'s Camera section (state hoisted to `LivePlateDetectionScreen`, session-only) and applied by `LiveDetectionUi` on camera bind/change; the torch is lit only while detection runs. **Plate-aware auto exposure** (REQ-044, on by default, persisted as `plate_auto_exposure`): on frames with detections, an AE-only `FocusMeteringAction` is sent on the largest plate (`plateMeteringTarget()` / `meterExposureOn()`). It's re-sent at most every 1.5 s, auto-cancels 2 s after the plates leave, and pauses for 3 s after a manual tap-to-focus. While it's on, the EV slider is disabled and EV 0 is applied; the manual EV returns when it's off. Settings has a top-left back arrow (same as system Back). Preview and analysis are both **16:9** (`SIXTEEN_NINE` aspect strategy; on the SM-A266B: 1920×1080 preview, 640×360 analysis), so both streams share one sensor crop. Analysis resolution is fixed at 640×360 (`ANALYSIS_SIZE`) — not a setting. The picture fills the whole screen (`FILL_CENTER`, edge to edge, under the status bar, centre-cropped — about 10% of each side is off screen on a 20:9 phone), and the top bar is drawn over it on a dark gradient. Overlay boxes, plate metering and tap checks all use the matching fill-centre mapping (`max` scale); a plate in a cropped-off strip still beeps but its box is off screen. `MainActivity` hides the system navigation bar (immersive, swipe up to show it briefly; re-hidden on window focus). On the camera screen it hides the status bar too (`setCameraScreen()`, called from `LivePlateDetectionScreen`); Settings shows it again, and full-screen dialogs show it as their own windows.
   `CameraCapabilities.kt` — `rememberBackCameraCapabilities()` reads the back camera's EV/flash support from static `CameraInfo` (`ProcessCameraProvider.getCameraInfo`) so Settings can show those controls while the camera is unbound.
3. `CameraPreviewWithAnalysis` — binds CameraX `Preview` + `ImageAnalysis` to the lifecycle. Frame → YUV→NV21→JPEG→Bitmap conversion, rotation, then detection on a single-thread executor. Results are posted to the main thread; an `alive` flag cleared on dispose drops late ones (they used to crash on the released beep `ToneGenerator`).
4. `PlateDetector` — wraps TFLite `Interpreter`. Accepts `ModelSource` (asset or file path), performs letterbox preprocessing, runs inference, decodes `[1, N, 6]` output (`[x1,y1,x2,y2,score,class]`), unprojects coordinates back to original-image space, and runs `suppressDuplicates()`. The exported model pads unused output rows with copies of its top detection, so without that step one plate was counted dozens of times. It drops exact repeats and same-class boxes with IoU ≥ 0.7. `PlateDetector.isValidModel()` (companion function) does the same shape checks against a candidate file *before* it's offered as selectable — `LivePlateDetectionScreen.availableModels()` filters `listAssetModels()` through it, so a build with no real model bundled can't accidentally surface an unrelated `.tflite` (e.g. one of ML Kit's own internal OCR models) as a "model" and crash on construction; it shows "No detection model found" instead. Asset discovery is scoped to `assets/models/` only — no fallback scan of the whole assets root.
5. `PlateOCR` — wraps ML Kit `TextRecognizer`. Receives a cropped plate bitmap, returns `OCRResult` with cleaned alphanumeric text. A `closed` flag makes reads after `close()` return null quietly (the last frame can still be in OCR when the screen tears down). Crops under 32 px on either side (`MIN_OCR_SIZE_PX`, ML Kit's minimum) are skipped before calling ML Kit.
6. `plates/PlateNumberResolver` (REQ-045) — pure-Kotlin resolver called by `PlateOCR`: matches the raw OCR text against UA/EU plate formats in use since 2010 (`plates/PlatePatterns`, layouts like `"LL DDDD LL"`), repairs look-alike characters per slot only where the format's alphabet allows it (`8→B` in letter slots, `B→8` in digit slots), uses OCR spacing and the country band as evidence, and returns a formatted `PlateNumber` (`AA 2345 BC`). Only a resolved number is shown in the label. New countries go in `PlatePatterns` as data; see ARCHITECTURE.md → "Plate number resolution".

**Key data types:**
- `ModelSpec` / `ModelSource` (`Asset` / `FilePath` — `FilePath` is unused today since there's no runtime download, kept for type-shape parity with `android-training-data-collection-app`) / `CoordFormat` / `Detection` / `ModelOrigin` (only `DEFAULT` is ever produced here; `DOWNLOADED`/`CUSTOM`/`LEGACY_EXTERNAL` are vestigial and harmless).

**Backup:** `android:allowBackup="false"` — no cloud Auto Backup, no `adb backup`. There's no separate `data_extraction_rules.xml` — nothing this app writes (a small `SharedPreferences` file holding the confidence threshold, scan interval, plate-auto-exposure toggle, and label-visibility toggle) is sensitive enough to need explicit device-transfer exclusion.

**Processing guard:** detection is disabled when the app is not in the foreground (`ON_STOP`).

**No network, no accounts:** the manifest declares `CAMERA` and removes the `INTERNET` permission that ML Kit's `datatransport` dependency merges in (`tools:node="remove"`) — that dependency would otherwise send Google diagnostic telemetry. Its upload attempts now fail with a logged `SecurityException: Permission denied (missing INTERNET permission?)` from `TransportRuntime.Executor`, which is expected and harmless (verified on the SM-A266B; OCR unaffected because the text-recognition model is bundled). Keep `ACCESS_NETWORK_STATE` (merged in, no data access): `datatransport` schedules its upload job with a network constraint, which needs it. Play Data Safety: "No data collected". There is nothing to sign in to and nothing to upload.

**Launcher icon and store graphics:** the adaptive icon (`mipmap-anydpi-v26/ic_launcher.xml` → `drawable/ic_launcher_{foreground,background,monochrome}.xml`), the legacy `mipmap-*/ic_launcher.png` files and `play_assets/icon_512.png` all come from `play_assets/source/icon4.py`. It writes the vector XMLs and the SVGs into its working folder; the PNGs are rendered from those SVGs with headless Chrome. Edit that script and regenerate every copy, rather than hand-editing one. The monochrome layer is tinted as one colour by the system, so the plate in it must stay an outline: a filled plate hides the digits. Screenshots and the feature graphic are rendered with headless Chrome from the HTML in `play_assets/source/`.

**Camera required:** `uses-feature android.hardware.camera` is `required="true"` — the app only uses the back camera and has no fallback when there isn't one, so Play must not offer it to such devices.

## Commit preparation

Before committing, when asked to "commit this" or "make it ready for a commit", update the relevant docs to reflect what was done:

| File | Update when |
|---|---|
| `ROADMAP.md` | Move completed items from Backlog → Done; remove the item from Backlog |
| `ARCHITECTURE.md` | Any new component, data flow change, or notable UI behaviour added |
| `CLAUDE.md` | Changes to the build process, architecture overview, or project-level guidance |

Do **not** update docs automatically during feature work — only when explicitly asked to prepare for a commit.

## Model training (outside Android)

See `training/ultralytics/` for the Python training pipeline (YOLOv11 → TFLite export). The dataset layout expected is YOLO format; see `datasets/dataset_YOLO/data.yaml`.

Export command to produce a compatible TFLite file:
```bash
python export_tflite.py --weights runs/detect/<name>/weights/best.pt --imgsz 640
```
This wraps `yolo export ... format=tflite`, picks the float16 variant, and saves `best.tflite` next
to the checkpoint. Copy it into the Android assets.
