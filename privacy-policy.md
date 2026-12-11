# Privacy Policy — Car Plate Detector

**Effective date:** 2026-12-11 (in effect until updated)

This Privacy Policy describes how **Car Plate Detector** handles information when you use the app.

## Summary
- The app uses the **camera** to detect license plates and read their text in real time.
- All processing happens **locally on your device**.
- Since version **0.0.17** the app has **no internet permission**: Android does not let it connect
  to any server, so nothing can leave your device.
- The app does **not** upload, store, collect, share or sell camera frames, plate text or any
  other personal data.

## Information the app processes
### Camera
The app accesses the camera to show a live preview, detect license plates and recognize plate
text on your device. Camera frames and recognized text are processed in memory only. They are not
saved to storage and are not transmitted off the device.

### Sound
The app may play a beep sound when a plate is detected. The app does **not** record audio.

## Google ML Kit
The app recognizes plate text with Google's ML Kit library, which runs entirely on the device. ML
Kit is designed to send Google limited diagnostic and usage data (device and app information, a
per-installation identifier, performance metrics and error codes — never camera images or plate
text). From version **0.0.17** the app does not have the Android internet permission, so ML Kit
cannot send this data: any such data stays on your device and is discarded.

**Earlier versions (0.0.16 and older)** did have the internet permission, and ML Kit in those
versions could send the diagnostic data described above to Google, encrypted in transit, for
diagnostics and usage analytics. Google may process that data in the United States and other
countries, under the Google Privacy Policy (https://policies.google.com/privacy). Details:
https://developers.google.com/ml-kit/android-data-disclosure. Updating the app stops it.

## Data collection and sharing
- No user account is required.
- The app does not use advertising SDKs or the advertising ID.
- The app does not collect location data.
- The app sends no data off the device and does not share data with third parties.

## Data retention
The app keeps no camera content or personal data, and the developer operates no server that
receives data from the app.

## Your rights
The developer does not receive or hold any personal data about you, so there is nothing the
developer can access, correct, export or delete on your behalf. For diagnostic data that older
versions may have sent through ML Kit, requests can be made to Google
(https://policies.google.com/privacy); that processing was based on legitimate interests
(keeping the text-recognition feature working reliably).

Depending on where you live (for example the EU/EEA under the GDPR, the United Kingdom under the
UK GDPR, or Switzerland under the Federal Act on Data Protection), you have rights to access,
correct, erase, restrict or object to the processing of your personal data, and the right to lodge
a complaint with your data protection authority — in the UK the Information Commissioner's Office
(https://ico.org.uk), in Switzerland the Federal Data Protection and Information Commissioner
(https://www.edoeb.admin.ch), or in the EU/EEA your local supervisory authority.

## Children
The app is not directed at children.

## Changes to this policy
If the app changes in a way that affects privacy (for example, adding analytics, cloud processing,
or OCR export), this policy will be updated and a new effective date will be published on the same
page.

## Contact
If you have questions about this Privacy Policy, contact: **yuriy.semen@gmail.com**
