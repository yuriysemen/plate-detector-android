# ResiPark — Residents-Only Parking Gate (Android)

An Android phone at the entrance of a building's parking reads number plates and opens the gate for
residents. The gate is driven by an **ESP32 gate controller** over **Bluetooth LE**
([`../esp32-gate-driver/`](../esp32-gate-driver/README.md),
[REQ-047](../requirements/REQ-047-draft-esp32-gate-driver.md)).

Package `com.github.yuriysemen.resipark`, version 0.0.1. **Not published**; installed as a debug build.
It started as a copy of the [end-user app](../android-end-user-app/README.md) (same detector, OCR
and plate-format resolver) and adds gate control on top.

## What it does

- **Reads plates** with the on-device detector and OCR, and colours each box: yellow = not read,
  green = allowed, red = not allowed.
- **Access list:** plates that open the gate, permanently or **until a date** (workers, renters).
  Add, edit, remove; "Remove expired".
- **Opens the gate** for an allowed plate. A plate that isn't allowed is shown with a banner (open
  it by hand, or add it to the list). A one-character misread of a car just let in is ignored, and a
  rejection needs two equal reads.
- **"Every car allowed"** switch (top of the Access list), e.g. for a camera at the exit: every car opens the gate,
  read or not. Shown on the panel while it's on.
- **Recent plates card** (right, under the gate panel): the last 3 plates and what was done; the same plate isn't
  repeated within 2 minutes.
- **Gate panel** (top, under the menu bar, so the plate at the bottom of the picture stays clear):
  gate state from two reed switches (closed / opening / open / closing / stopped),
  Open button, siren, alerts (held open, gate controller offline, gate did not close, not opened)
  and an event log.
- **Auto-close:** the gate controller closes the gate N s after it's fully open (default 20 s),
  only for openings by the app; openings with the gate's own remote or control panel are left alone.
  A plate still in view keeps it open.
- **One menu, top left (☰):** Access list, Gate controller, Monitoring, Settings.
- **Gate controller dialog** (☰ → Gate controller…): find and pair the board (PIN), shared secret,
  close delay, one-button gate input, link status and the board's last answer, and a "Siren
  (alarm)" on/off switch for gates without a siren: off hides the siren button here and on
  monitors (REQ-049).

## What it deliberately does not do

- No network: there's no `INTERNET` permission. The access list and log stay on the phone.
- It never closes the gate on its own judgement beyond the auto-close delay, and never bypasses the
  gate operator's photocells: OPEN and CLOSE are pulses into the operator's own inputs.
- No calling: the app never places a call. If someone needs to reach a guard or support, the phone
  number goes on a notice board or the gate box. No alert SMS yet.

## How it works

Single-Activity Jetpack Compose app. Per frame: CameraX `ImageAnalysis` → bitmap conversion and
rotation → `PlateDetector` (TFLite; letterbox preprocessing, decodes the `[1, N, 6]` YOLO output,
maps boxes back to image space) → optional `PlateOCR` (ML Kit) on each cropped plate → `PlateNumberResolver` (plate formats) →
overlay → plates go to `GateViewModel` → `GateController` (access decisions) → `BleGateDevice` →
`BleGateClient` (Android GATT) → the ESP32.
Detection pauses when the app leaves the foreground. Candidate model files are validated before
they are offered, so an unrelated `.tflite` can never be mistaken for a detector.

Full detail in [`ARCHITECTURE.md`](ARCHITECTURE.md).

## Tech

Kotlin · Jetpack Compose · CameraX · TensorFlow Lite · ML Kit Text Recognition · Bluetooth LE
(Android GATT) · Gradle

## Quick start

```bash
./gradlew :app:assembleDebug          # debug APK
./gradlew :app:assembleRelease        # unsigned release APK (signed if ANDROID_KEYSTORE_* env set)
./gradlew :app:bundleRelease          # unsigned release bundle
./gradlew :app:test                   # unit tests
./gradlew :app:connectedAndroidTest   # instrumented tests (needs a device/emulator)
```

Run these from this folder. A model is required to run detection — see below. To try the gate
link, flash an ESP32 with [`../esp32-gate-driver/`](../esp32-gate-driver/README.md): without your own
`secrets.h` it uses the development PIN 191776 and a secret the app has built in.

## Getting a model

The model is **build-time only**; there is no runtime download path. The Gradle build downloads a
default model from the latest GitHub Release tagged `model_v<x.y.z>` — currently
[`model_v1.0.0`](https://github.com/yuriysemen/plate-detector-android/releases/tag/model_v1.0.0).
Since this repo is public, that release is fetched with **no token needed** for a default build
(`git clone` + `./gradlew :app:assembleRelease` bundles a model out of the box). Options, in order
of precedence:

**1. GitHub token (optional).** Only needed for a private fork, or to raise the unauthenticated
GitHub API rate limit. Add to `local.properties` (gitignored):

```
MODEL_DOWNLOAD_TOKEN=ghp_<your_personal_access_token>
```

The token needs read access to the repository's releases. The build picks the latest `model_v*`
release by semantic version. It is also read from the Gradle property or the environment variables
`MODEL_DOWNLOAD_TOKEN` / `GITHUB_TOKEN` (set automatically in GitHub Actions, where it's used to
avoid the lower unauthenticated rate limit).

The repository the release is fetched from defaults to `yuriysemen/plate-detector-android`. Override
it with `MODEL_REPO=<owner>/<repo>` in `local.properties` (or as a Gradle property) if you fork or
rename the repo. In GitHub Actions it follows `GITHUB_REPOSITORY` automatically.

**2. Manual placement.** Copy a compatible `.tflite` and its `.txt` sidecar into
`app/src/main/assets/models/`. The download step is skipped when the file already exists.

**3. No model.** If neither is available the build succeeds with a warning. The app installs and
shows a "No detection model" screen with a Retry button. This can only be fixed by rebuilding or
placing a file and reinstalling. The release workflow (`android-release.yml`) treats this as fatal:
it unzips the built APK/AAB and fails the job if `assets/models/plate_numbers.tflite` is missing,
so a model-less build can never reach a tagged GitHub Release.

To publish a new model version, create a GitHub Release tagged `model_v<x.y.z>` (higher semver than
the current one) with `plate_numbers.tflite` and `plate_numbers.txt` attached — the next build picks
it up automatically.

Models come from the [`training/`](../training/ultralytics/README.md) pipeline.

## Release builds

Not set up for ResiPark yet: the release workflow
([`android-release.yml`](../.github/workflows/android-release.yml)) builds only the end-user app.
`./gradlew :app:assembleRelease` gives an unsigned APK; signing works the same way as in the
end-user app (`ANDROID_KEYSTORE_PATH`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS`,
`ANDROID_KEY_PASSWORD`).

## Privacy

Camera frames are processed in memory and discarded. Nothing is uploaded and the app has no
internet permission. Plates on the access list, recent plates and the event log are kept only on
the phone. Bluetooth is used only to talk to the paired gate controller.

## More detail

- [`ARCHITECTURE.md`](ARCHITECTURE.md) — architecture reference.
- [`CLAUDE.md`](CLAUDE.md) — key files and build/config notes for anyone (human or AI) changing this app.
- [`ROADMAP.md`](ROADMAP.md) — feature backlog and history.
- [`../requirements/`](../requirements/README.md) — the specs each feature was built against.
