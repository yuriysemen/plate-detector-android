# Roadmap

> This app was split down to detection-only per
> [REQ-031](../requirements/REQ-031-done-split-detection-and-training-apps.md). Everything below
> about accounts, capture, cloud upload, and model auto-update (previously "Training data
> collection", "Model distribution and auto-update", "Generic-app cleanup + auth robustness", and
> "Cloud dataset upload") now lives in
> [`../android-training-data-collection-app/ROADMAP.md`](../android-training-data-collection-app/ROADMAP.md) instead — that's where the
> code for it lives now too. What follows covers only what's still in this app.
>
> REQ-007 (Play Store compliance) and REQ-030 (release readiness) — both scoped around the
> account/data-collection features this app no longer has — are resolved by this split rather
> than deferred: nothing is collected here, so there's nothing to declare.

## Done

### Gate control (ResiPark; requirements: REQ-047)
- [x] **Access list** — add/edit/remove plates, optional end date (temporary workers, renters), "Remove expired"; plate box colours yellow (not read) / green (allowed) / red (not allowed)
- [x] **Recent plates card** — on the right under the gate panel, last 3 plates with the decision; the same plate isn't repeated within 2 minutes
- [x] **Gate logic** — open on an allowed plate; misread suppression (one-character variants of a car just let in); 2 equal reads before a rejection; "came in behind" and "let in by remote / control panel" recorded; held-open, controller-offline, did-not-close and not-opened alerts; siren
- [x] **ESP32 gate controller over Bluetooth LE** — `gate/ble/`: pairing with PIN, HMAC-signed commands, state from two reed switches, reconnect (also right after Bluetooth off/on, measured 3–4 s); Gate controller dialog with scan + RSSI, shared secret (built-in development secret by default), close delay. Verified on the SM-A266B with an ESP32 DevKit V1 (2026-12-22)
- [x] **Auto-close** — always on: the controller closes the gate N s after fully open, only for openings by the app; HOLD while a plate is still in view
- [x] **"Every car allowed"** — switch at the top of the Access list (e.g. an exit camera): every plate opens the gate, and an unread plate too after 2 frames; "Every car allowed" shown on the panel, persisted
- [x] **No calling** (2026-12-22, made permanent 2026-12-23) — the dialer button and "Call number…" are gone for good; if people need to reach someone, a phone number goes on a notice board or the gate box
- [x] **Commands work right after a reinstall** — the signing counter follows the clock, so a restarted app never repeats a number the controller already saw (Android can keep the link, and so the controller's session, across an app restart)
- [x] **Car in view keeps the gate open for the close delay** — the HOLD uses the user's setting, not a fixed 10 s
- [x] **Dummy gate removed** — the app drives only the real controller (`SimulatedGate` remains for tests)
- [x] **Alarm on/off** (REQ-049, 2026-12-28) — "Siren (alarm)" switch in Gate controller…: off hides the siren button, never sends `SIREN ON`, stops a sounding siren; alerts still shown; monitors hide "Siren off"; Monitoring… says "(open, close)". Default on. Checked on the SM-A266B except relay 2 itself
- [x] **One main menu, top left** (REQ-050, 2026-12-28) — ☰ → Access list / Gate controller / Monitoring / Settings; the gate panel's ⋮ is gone; "Every car allowed" moved into the Access list
- [x] **Gate panel at the top** (2026-12-29) — the gate panel sits under the top bar and the recent plates card under it, so the lower part of the picture, where a car's plate usually is, stays clear
- [x] **Listen and Talk back per monitor** (2026-12-29) — two switches per paired monitor in Monitoring…, both on by default: off hides Listen / Hold to talk on that monitor and the gate refuses it; switching off mid-use stops it at once
- [x] **Approved tick on the app icon** (2026-12-29) — green tick badge on the plate, from `play_assets/source/icon4.py`
- [x] **One-button gate input** (2026-12-26) — "One button input (open / stop / close)" switch in Gate controller… for gates with a single step-by-step input (AN-Motors ASG600), synced to the controller (fw 0.2.0)

### Camera
- [x] Live camera preview (CameraX, back camera)
- [x] Processing guard: pauses when app goes to background
- [x] Pinch-to-zoom with camera zoom (`detectTransformGestures` → `setZoomRatio`; REQ-043) — the only zoom control (no buttons/slider); double-tap resets to 1×; zoom survives the Settings round-trip. Camera zoom (not screen magnification) so distant plates get real detail at the 640×480 analysis size and the count matches the screen. A screen zoom + drag-pan variant was tried and dropped for that reason
- [x] Tap-to-focus (`detectTapGestures` → `FocusMeteringAction`) with animated focus ring; `isInsideDisplayedFrame()` guards taps off the picture (unit-tested)
- [x] Torch toggle — Flashlight switch in Settings → Camera; lit only while detection runs (off in background / in Settings); hidden when no flash unit
- [x] **Plate-aware auto exposure** (REQ-044) — on detection, AE-only `FocusMeteringAction` on the largest plate (re-metered ≤ every 1.5 s, auto-cancels 2 s after plates leave, paused 3 s after a manual tap); "Auto exposure for plates" switch in Settings → Camera, on by default, persisted
- [x] Exposure compensation — EV slider in Settings → Camera; reads `ExposureState` range; shows computed EV value; hidden when unsupported; disabled ("Exposure: Auto", EV 0 applied) while plate auto exposure is on (v0.0.19, verified on the SM-A266B)
- [x] Fixed analysis resolution — always 640×360 via `ResolutionSelector` (REQ-043; 640×480 until 2026-12-11); the earlier Default/Low/HD picker was removed from Settings
- [x] **16:9 preview + analysis** — both use the same 16:9 aspect strategy, so the picture fills most of a tall screen (4:3 left big black bars) and the analysed frame still equals what's shown
- [x] **Full-screen picture** (2026-12-14) — the preview fills the whole screen edge to edge (`FILL_CENTER`, under the status bar, centre-cropped); the menu, status text and red dot are drawn over it on a dark gradient. Replaces "picture centred below the top bar". Verified on the SM-A266B
- [x] **Navigation bar hidden** — immersive mode in `MainActivity`; swipe up from the bottom edge shows it briefly
- [x] **Status bar hidden on the camera screen** (2026-12-29) — swipe down from the top edge shows it briefly; Settings and full-screen dialogs show it. Checked on the SM-A266B
- [x] Scan interval control — RadioButton list in Settings; options: 5 s / 2 s / 1 s / ½ s / No delay (default 1 s); throttle applied per-frame via `rememberUpdatedState`; takes effect immediately without camera rebind

### Detection
- [x] TFLite YOLO inference on each camera frame (~8 fps)
- [x] Letterbox preprocessing (aspect-ratio-preserving resize with black padding)
- [x] Bounding box overlay (fill-center coordinate mapping)
- [x] **Box colour by plate pattern** (2026-12-14) — green when the OCR number resolved against a UA/EU plate format (REQ-045), red otherwise (`plateBoxColor()`, unit-tested); replaces per-class colours
- [x] Confidence threshold slider (per model, persisted in prefs)
- [x] Beep on detection
- [x] **Duplicate suppression** (REQ-043) — the exported model pads its fixed `[1, 300, 6]` output by repeating the top detection instead of zeroing unused rows (on device: 1 plate → 43 identical rows → "Detected: 49 items" with 3 boxes visible). `suppressDuplicates()` in `PlateDetector.kt` drops exact repeats and same-class boxes with IoU ≥ 0.7 to a higher-scoring one (unit-tested)

### OCR
- [x] ML Kit text recognizer on cropped plate region
- [x] OCR result shown in bounding box label
- [x] OCR always enabled — runs automatically on every detection
- [x] **Plate number pattern resolution** (REQ-045, v0.0.18): `plates/PlateNumberResolver` matches OCR text against UA and EU formats in use since 2010 (`plates/PlatePatterns`). It repairs look-alike characters by slot (`8 → B` in a letter slot, `B → 8` in a digit slot), only where the result is legal for that format. It uses the OCR's spacing and the country band as evidence. The label shows the formatted number (`AA 2345 BC`), or nothing when unresolved. Unit-tested, and verified on the SM-A266B
- [x] **Skip crops under 32 px** — small/distant plates gave ML Kit crops below its 32 px minimum (`InputImage width and height should be at least 32!`, dozens per minute in logcat); `PlateOCR` now skips them (`isLargeEnoughForOcr`, unit-tested)

### Model management
- [x] Bundled default models (downloaded at build time from GitHub Releases via `model_v*` tag; graceful fallback when no release found)
- [x] Single bundled model, no picker (REQ-043): the model ships in the APK and can't be changed, so the Settings model list (and the "open Settings on first launch to pick a model" step) was removed; the app opens straight on the camera
- [x] Model-discovery validation — `PlateDetector.isValidModel()` filters candidate models by their actual tensor shape before they're selectable, and asset discovery is scoped to `assets/models/` only (an earlier whole-assets-root fallback could surface an unrelated `.tflite` bundled by a dependency like ML Kit and crash on construction instead of showing "No detection model found")

### UI
- [x] Settings screen (confidence slider, scan interval slider, Camera section: exposure / flashlight); back arrow next to the title (v0.0.19, verified on the SM-A266B)
- [x] **Crash fix — beep after release** — a frame result still queued when the camera screen closed (opening Settings / leaving the app) reached the released `ToneGenerator` → `RuntimeException: Method called after release()`. Late analysis callbacks are now dropped after dispose (`alive` flag) and the beep is `runCatching`-guarded
- [x] **Minimal camera overlay** (REQ-043) — removed the top status text (zoom × detections × latency, model name/source); added a red "detecting" dot top-right, level with the settings button, that flashes light red → fades to dark red on every actually analysed frame (stays dark if analysis stalls); removed the bottom zoom buttons (zoom is pinch-only now), moved the EV slider and the top torch button into Settings
- [x] **Top-bar detection status** (REQ-043) — centred between the menu button and the dot: `DETECTING...` while nothing is found, `DETECTED` when the latest analysed frame has detections (no count since 2026-12-14; was `Detected: N items`)
- [x] "No models" error screen — Retry only; no accounts to sign into (REQ-031)
- [x] **Settings only on user tap** — routing flags are plain `remember`, so an app restored after process death reopens on the camera, not on Settings (older v0.0.x builds also opened Settings on first run for the now-removed model picker)
- [x] **OCR use-after-close fix** — a frame still in OCR when the camera screen closed hit the closed ML Kit recognizer ("This detector is already closed!"); `PlateOCR` now has a `closed` flag and the analyzer skips OCR once the screen has left

### Play Store readiness (requirements: REQ-031)
- [x] **Detection-only split** — accounts, capture, cloud upload, and model auto-update removed
      entirely (moved to `android-training-data-collection-app/`); no `INTERNET`/`ACCESS_NETWORK_STATE`/
      `POST_NOTIFICATIONS` permissions; `privacy-policy.md` reverted to (and now factually
      matches) the original "no data collected" baseline.
- [x] **16 KB page size compliance** — Play Console rejected versionCode 13 because
      `libtensorflowlite_jni.so` (from the now-unmaintained `org.tensorflow:tensorflow-lite:2.17.0`,
      last published Jan 2025) shipped a 4 KB-only `x86_64` slice. Switched to
      `com.google.ai.edge.litert:litert:1.4.2` (Google's actively-maintained TFLite successor,
      same `org.tensorflow.lite.Interpreter`/`DataType` API, so `PlateDetector.kt` needed no
      changes) — verified 16 KB-aligned (`p_align=16384`) on both `arm64-v8a` and `x86_64` for
      every bundled `.so`. Pinned to `1.4.2` rather than the newer `2.x` line: `litert` and
      `litert-api` 2.x both ship an AndroidManifest with `package="com.google.ai.edge.litert"`,
      which AGP rejects as a duplicate-namespace conflict.
- [x] **No internet permission** (v0.0.17) — ML Kit's `datatransport` dependency merged `INTERNET`
      back in and sent Google diagnostic telemetry, so v0.0.16's Data Safety form had to declare
      it. The manifest now removes `INTERNET` (`tools:node="remove"`); ML Kit's upload attempts fail
      harmlessly (verified on the SM-A266B, OCR unaffected). Data Safety: "No data collected".
- [x] **Back camera required** — `uses-feature android.hardware.camera` was `required="false"`,
      letting Play offer the app to devices without a back camera, where `bindToLifecycle` would
      crash on launch. Now `required="true"`.
- [x] **New icon, app name and store graphics** (2026-12-16) — adaptive launcher icon (navy
      background, Ukraine outline, gate barrier, UA plate in green detection corners) with a
      monochrome layer for Android 13+ themed icons, replacing the template robot; launcher label
      renamed "Plates Detector" → "Car Plate Detector" to match the Play listing. `play_assets/`
      replaced with a set in the demo-deck style: 512 icon, feature graphic, 2 screenshots (detection, zoom)
      (1920×1080), all regenerated from `play_assets/source/`. Not yet verified on a device.
      Still needed: 2 more screenshots (ideally real on-device captures) to reach the 4 Play wants for promotion eligibility.
- [x] **Tablet screenshots and listing text** (2026-12-17) — 7-inch (1920×1080) and 10-inch
      (2560×1440) detection and zoom screenshots, generated by `play_assets/source/tablet.py` with the
      app's UI sized in dp for each tablet's density; Play listing text rewritten (how it works,
      supported plate formats, privacy) with release notes. Also `screenshots/detection_1920x1080.png`:
      the staged scene with no detection box, with the collection app's photo and burst buttons.

---

## Backlog

### Camera — easy
- [ ] **Front/back camera toggle** — change `CameraSelector`, rebind. ~1h

### Camera — medium
- [ ] **Faster YUV→Bitmap** — replace current YUV→NV21→JPEG→Bitmap (lossy) with direct YUV→RGB pixel copy. ~half day

### Camera — hard / device-specific
- [ ] **Physical lens switching** (ultrawide/telephoto) — enumerate physical cameras via `Camera2CameraInfo`, custom `CameraSelector` per lens. Multi-day, Samsung-specific.
- [ ] **Night/HDR mode** — CameraX Extensions (`camera-extensions` dep). Device-dependent.

### Detection
- [ ] **Plate-specific model** — current model is generic YOLO; training a license-plate-only model would improve accuracy significantly

### OCR
- [ ] **OCR confidence filtering** — discard low-confidence reads (ML Kit doesn't expose per-char confidence; heuristic: minimum text length, alphanumeric ratio)
- [ ] **Multi-frame plate voting** — combine resolved readings of the same plate over several frames. A single frame missing one character can still fit another country's format (for example `H9503 KC` read as BG); see REQ-045
- [ ] **REQ-045 follow-ups** — answer its open questions (EU coverage, UA special/1995 plates, country-priority setting), and verify the UA/BG/RO/PL code lists and Slovakia's 2023 format against official sources
- [ ] **OCR history / log** — show a scrollable list of recently detected plate texts with timestamps

### Events / integrations
- [ ] **Detection event format** — emit structured events (timestamp, plate text, bounding box) for downstream consumers. Format TBD.
- [ ] **Notification on detection** — system notification when a plate is detected (background use case)

### Settings
- [ ] **Per-model class filter** — let user pin detection to a specific class ID (e.g. class 0 = plates only)

### Auto-parking settings (requirements: REQ-017)
- [ ] **Auto-parking settings auto-configuration** — detect device capability on first enable; apply High-quality / Balanced / Efficient preset based on camera resolution and CPU cores; one-time informational banner; "Reset to recommended defaults" button in Settings (REQ-017)

### Gate control (requirements: REQ-047)
- [ ] **Bench test with relays and reed switches** wired to the board, then **installation** at the gate (REQ-047 §9, esp32-gate-driver/README.md)
- [ ] **Real secret for the installed gate** — flash with a generated `secrets.h` and enter it in the app (the built-in development secret is public in the repo)
- [ ] **Alert SMS** (needs `SEND_SMS`)
- [ ] **Gate Monitor** — second app on another phone: live detection frames, continuous gate audio, listening on/off, push-to-talk, open / close the gate, siren off, local network only while a monitor is connected (REQ-048, draft)
- [ ] **Keep the gate link alive in the background** (foreground service) — today the link exists only while the app is open
- [ ] **REQ-047 open questions** — gate operator model and terminals, reed NO/NC and gap, siren 12 V or 24 V, relay 3.3 V triggering, Bluetooth range at the install spots

### Parking access control (requirements: REQ-009 – REQ-010)
- [ ] **Vehicle type classifier** — MobileNetV2 TFLite model; classifies full frame as civilian / police / ambulance / fire_truck / military; runs in parallel with plate detector
- [ ] **Access decision UI** — AUTO-ALLOW (green) / CHECK PLATE (blue) / HOLD (orange) banner; majority-vote stability filter; configurable uncertain-type behavior and military auto-allow toggle in Settings
- [ ] **Access decision log** — local CSV, 90-day retention, exportable via share sheet; excluded from Auto Backup
- [ ] **Civilian plate database** — lookup collected plate against an allowed list (local SQLite or remote API); design TBD. (ResiPark's local access list covers the residents' case; see "Gate control".)
