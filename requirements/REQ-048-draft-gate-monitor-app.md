---
id: REQ-048
title: Gate Monitor — Live View, Live Audio and Talk-Back from ResiPark to a Second Phone
status: draft
priority: high
depends_on: REQ-047 (ResiPark gate control), android-resident-park-app
---

## Summary

> **Implementation status (2026-12-23):** built and unit-tested in both apps:
> `android-resident-park-app/…/monitor/` (server, allow list, Monitoring screen, CLOSE / siren
> off in `GateController`) and the new `android-gate-monitor-app/` (ResiPark Monitor). Checked on
> two emulators (connect, frames + boxes, status, Listen on/off with the gate microphone released
> when nobody listens, hold-to-talk with the 10 s after-talk listening, Open refused while the
> controller is offline, "Monitored" / "Speaking" on the gate), then with **ResiPark on the
> SM-A266B (Android 17)** and the monitor on an emulator over the home Wi-Fi: pairing code,
> connection, frames, status, gate microphone streaming, talk-back player on the phone. Not
> checked yet: hearing the audio both ways on two real phones, Open / Close / Siren off with the
> ESP32 connected, 30 min listening with the monitor's screen off. So this stays `draft`.
>
> Differences from the text below, decided while implementing:
> - **Encryption (§2d)** is not TLS: both sides prove the per-monitor secret in a handshake
>   (HMAC-SHA256 over fresh nonces) and every record is AES-256-GCM with per-direction keys and a
>   counter nonce. That's also what signs the gate commands (§6a): no separate signature, and a
>   recorded record can't be replayed. The QR code carries the gate address, ids and the secret.
> - **Echo (§5):** the gate keeps the unprocessed `MIC` source the whole time (no switch, so no
>   gap in the gate audio); instead the monitor mutes its own playback while its talk button is
>   held, and records the talker with `VOICE_COMMUNICATION` + echo canceller.
> - **Video rate (§3)** is the detection rate: ResiPark's default scan interval is 1000 ms, so
>   the monitor gets about **1 fps**; lowering the scan interval in Settings raises it (cap 10 fps).
> - **Android 17** needs the runtime permission `ACCESS_LOCAL_NETWORK` for any LAN traffic,
>   incoming included (without it NSD fails and connections time out). Both apps declare it;
>   ResiPark asks for it with the microphone when Monitoring is switched on (and shows "Allow" if
>   it's missing), the monitor asks at start.

Today nobody can see what happens at the gate unless they stand next to the ResiPark phone. This
requirement adds a **second app, the Gate Monitor** (new folder `android-gate-monitor-app/`). It
runs on another phone, for example the building manager's or a guard's, and shows what the gate
phone sees and hears:

- **Video**: the frames ResiPark already gives the detector (640×360), not the camera's full
  preview stream. These frames already exist in memory, so sending them costs the gate phone
  little.
- **Audio from the gate**: the gate phone's microphone, continuous and **at full quality**, not
  cut down like the video.
- **Talk-back**: the person at the monitor can **speak**, and the gate phone plays it on its
  loudspeaker.
- **Open / close the gate**: the person at the monitor can open the gate (e.g. for a visitor who isn't on
  the access list) and close it early.
- It works **over the building's network** (Wi-Fi or wired LAN), only from **allowed IP addresses**,
  **and only while a monitor is connected**. ResiPark never connects out to the internet. With no monitor
  connected, ResiPark doesn't encode, record or send anything.

This replaces the call button removed on 2026-12-22. Nobody phones the gate. Whoever needs to know
watches it, and can speak through it.

Decisions this REQ keeps (from the user, 2026-12-23):

- The video is the **detection frames**, to keep the load on the gate phone low.
- The audio is **continuous** and **not reduced**: no gaps, no cut-down quality (confirmed
  2026-12-23).
- The monitor can **listen at any time**, with a **Listen on/off** button (§4a).
- The monitor can **talk** to the gate, **hold-to-talk** (confirmed 2026-12-23).
- The monitor can **turn the siren off** (§6a), not on.
- The monitor can **open the gate** (§6a).
- The monitor can **close the gate early**, without waiting for auto-close (§6a).
- **Local network**, no watching from anywhere (no relay, no server, §2b); the gate phone may be on
  Wi-Fi (medium signal at the gate) or a **wired LAN**.
- **No internet access** for the gate side (decided 2026-12-23): ResiPark never connects out.
  Monitoring is **off by default**; turning it on requires a list of **allowed IP addresses**
  (patterns like `192.168.*.*` and single addresses like `192.168.1.10`, `203.0.113.54`), §2c.
- ResiPark (and the monitor app) are **not published on Google Play**.
- Data flows over the network **only while a monitor is connected**.
- A **notice at the gate** that it is monitored is needed, but is done later (not part of this
  REQ's implementation).
- Communication otherwise: a phone number on a notice board or the gate box. **No calling** from
  either app.

---

## 1. Parts

| Part | Where | What changes |
|---|---|---|
| **ResiPark** (`android-resident-park-app/`) | Gate phone | New `monitor/` package: a small server that streams frames, audio and gate status, and plays talk-back audio. New permissions (§7). |
| **Gate Monitor** (`android-gate-monitor-app/`, new) | Any other Android phone | Connects to one gate, shows video + status, plays gate audio (listening on/off), push-to-talk, opens / closes the gate, turns the siren off. |

The Gate Monitor is a separate app. It isn't a mode of ResiPark, so the gate phone's app stays
small and a guard's phone doesn't need the camera, detector, BLE or access-list code.

---

## 2. Network and connection

### 2a. Local network

- The gate phone runs the server. The monitor connects to it directly.
- Both phones are on the **same local network**: the building's Wi-Fi, or the gate phone on a
  **wired LAN** through a USB-C Ethernet adapter with power pass-through (the phone keeps
  charging). Wired is preferred if the Wi-Fi at the gate turns out weak (measured "medium").
- **Allowed addresses only** (§2c): the gate side accepts connections only from the IP addresses
  on its allow list, and never opens a connection itself.
- **Discovery**: ResiPark announces itself with Android NSD (mDNS, `_resipark._tcp`). The monitor
  lists the gates it finds. Entering a local IP address and port by hand also works.
- **One connection** per monitor, carrying video, audio, status and talk-back (e.g. a WebSocket
  with typed binary messages, or plain TCP framing). Exact protocol: chosen in implementation and
  written down in ARCHITECTURE.md of both apps.
- **Several monitors** may connect (limit: **2** at a time). Each extra one costs the gate phone
  upload bandwidth only; frames and audio are encoded once.

### 2b. Not from anywhere

Watching from outside the building (mobile data, VPN, relay server) is **not wanted** (decided
2026-12-23): no relay, no server, no outgoing connections. The only way in is a direct
connection from an address the user put on the allow list (§2c).

### 2c. Monitoring setting and IP allow list (decided 2026-12-23)

Android has no separate local-network permission: any socket, also a LAN-only one, needs
`android.permission.INTERNET`, and Bluetooth is too slow for audio plus video. **ResiPark will not
be published on Google Play** (installed as an APK), so it simply gets the permission and the
limits are enforced in the app:

- **Off by default.** A setting in ResiPark (☰ → Monitoring…, REQ-050) turns the monitoring feature on.
  While it's off, no server socket is open, NSD doesn't announce anything, and the microphone is
  never used: the app behaves exactly as today.
- **Turning it on requires an allow list** of the IP addresses monitors may connect from. The
  switch can't be turned on while the list is empty. Entries, IPv4:
  - a **pattern** with `*` for whole octets, e.g. `192.168.*.*`, `10.0.5.*`;
  - a **single address**, e.g. `192.168.1.10`, `203.0.113.54`.
  Several entries; add / edit / remove. Invalid input (`192.168.1`, `300.1.1.1`, `19*.1.1.1`)
  is refused with a message. Optional later: CIDR (`192.168.0.0/16`).
- **Enforced per connection**: a connection from an address not on the list is closed at once,
  before any TLS handshake or data, and logged ("Refused monitor from 203.0.113.7"). The list is
  checked again when it changes: monitors whose address is no longer allowed are disconnected.
- **No outgoing connections** from ResiPark's code at all; it only listens. ML Kit's
  datatransport telemetry (the reason `INTERNET` was removed from the manifest) is disabled so
  nothing goes to Google once the permission is back.
- An address on the list is only the first gate: a monitor must still be **paired** (§2d). The
  allow list limits *where* monitors may connect from; pairing decides *which* phones.
- The user decides what goes on the list. A public address such as `203.0.113.54` is allowed if
  the user adds it; the app doesn't second-guess it. (Whether the router forwards traffic from
  outside is outside the app.)
- Monitor app: not on Google Play either; installed as an APK.

### 2d. Pairing and security

The stream shows a public driveway, carries a live microphone and **can open the gate**, so it must
not be open to anyone on the Wi-Fi.

- **Pairing**: ResiPark shows a **pairing code / QR code** (☰ → Monitoring…, REQ-050). The monitor scans it
  once. It holds the gate's address, port, a key fingerprint and a shared secret.
- **Encryption**: the connection is encrypted, also on the local network, (TLS with the gate phone's self-signed certificate,
  pinned to the fingerprint from the QR code). No plain-text media on the network.
- **Each monitor has its own key**, created at pairing, and a name (e.g. "Guard phone"), so one
  lost phone can be removed without re-pairing the others.
- **Revoking**: ResiPark lists paired monitors and can remove one. "Remove all" deletes every key,
  so every monitor must pair again. A removed monitor is disconnected at once.
- Pairing needs a person **at the gate phone** (the QR code is only on its screen), so nobody can
  pair from the network alone.
- Monitoring is **off by default** (§2c). The server runs only when it's switched on in ResiPark.

---

## 3. Video

- **Source**: the bitmap already rotated for the detector in ResiPark's analysis path
  (640×360, 16:9), i.e. exactly what detection sees.
- **Rate**: as fast as frames are analysed (the scan interval, at most about 8 fps), capped at
  **10 fps**. No extra camera stream or camera session.
- **Encoding**: off the analysis thread, as **JPEG** per frame (quality about 70, roughly
  20–40 KB a frame, about 0.3 MB/s at 8 fps, fine on Wi-Fi). Hardware H.264 (MediaCodec) is a
  later option if Wi-Fi bandwidth at the gate turns out short.
- **Latest frame wins**: if a monitor's connection is slow, old frames are dropped, never queued.
  Encoding or sending must **never slow down detection**. The analyser hands over the frame and
  returns at once.
- **Overlay data**, sent as small metadata next to each frame and drawn by the monitor:
  plate boxes, the read plate number and the decision colour (yellow / green / red, same as
  ResiPark).
- When detection is paused (ResiPark in the background, §6), the monitor shows "No video: the gate
  app is not in front" instead of a frozen picture.

## 4. Audio from the gate

- **Continuous**: the microphone streams the whole time a monitor is connected **and listening**
  (§4a). Not tied to detections, not dropped when the video slows down.
- **Not reduced**: it sends **uncompressed PCM, 16-bit, mono, 48 kHz** (~770 kbit/s, fine on
  Wi-Fi), so nothing is lost to compression. (minSdk is 24 and the Opus encoder needs Android 10,
  so no compression; the LAN has the bandwidth.)
- **No gaps**: the monitor uses a jitter buffer (start about 150 ms). It may stretch the buffer on
  a poor link but must not drop audio to catch up with the video. Audio and video don't need to
  be in sync to the frame. Gate audio may lag the picture slightly.
- **Source**: `MediaRecorder.AudioSource.MIC`, so the gate's sound is unprocessed. During talk-back
  the gate switches to the echo-cancelled voice path (§5).
- **Target latency** (same Wi-Fi): under 0.5 s from gate to monitor.

### 4a. Listening at any time, with an on/off button

- **Listen on/off** button on the monitor, visible while this monitor may listen (§6a). It **starts off** (decided
  2026-12-23): listening is off every time the monitor app starts or connects to a gate, until the
  user turns it on. So the gate's microphone stays unused until someone actually wants to listen.
- **On**: the gate audio plays continuously, **also with the monitor's screen off or the monitor
  app in the background**: the monitor runs a foreground service (media playback type) with an
  ongoing notification "Listening to <gate>", which has its own **Stop listening** action. Video
  is only received while the live view is on screen; the audio doesn't depend on it.
- **Off**: the monitor tells the gate to stop sending audio to it (nothing is sent, not just
  muted). If no connected monitor is listening, ResiPark releases the microphone. Talk-back still
  works while listening is off, and turns listening on for itself (§5).
- The connection (status, alerts, Open / Close / Siren off) stays up in the background while
  listening is on. With listening off and the app in the background, the monitor may drop the
  connection and reconnect when opened.
- If the link drops while listening, the monitor keeps the service, shows "Reconnecting…" in the
  notification, and resumes the audio by itself.

## 5. Talk-back

- **Push-to-talk** button on the monitor (hold to talk; confirmed 2026-12-23, no open two-way
  talk), to avoid echo and to make it clear when someone is speaking.
- The gate phone plays it on the **loudspeaker** at a volume set in ResiPark (default: maximum).
  It uses the media/voice stream so the phone's ringer and silent mode don't mute it.
- **Talking turns listening on** (decided 2026-12-23), so the person at the monitor hears the
  answer:
  - **Listening was off**: pressing the talk button turns gate audio on for this monitor. After the
    button is released it stays on for **10 s**, then turns off again by itself. Pressing talk
    again within the 10 s restarts the 10 s from the next release. While this temporary listening
    is on, the Listen button shows it (e.g. "Listening · 7 s") and tapping it makes listening
    permanently on (no auto-off).
  - **Listening was already on**: talking changes nothing about listening, and releasing the
    button does **no turn-off step**: listening simply stays on.
  - The user turning listening off by hand during the 10 s ends it at once.
- While someone talks, the gate phone keeps sending its microphone, using
  `VOICE_COMMUNICATION` with Android's echo canceller where present, so the monitor hears the
  answer without its own voice coming back loud.
- **One talker at a time**: if two monitors are connected, the second one's button shows "busy"
  while the first talks.
- The gate shows "Speaking: monitor" on screen and plays a short tone before the voice, so people
  at the gate know a person is listening and speaking.
- Same audio format as §4.

## 6. Gate status on the monitor

Cheap to send and useful when watching, so it's included:

- Gate state (closed / opening / open / closing), auto-close countdown, controller online or
  offline.
- The recent-plates list (last 3, with decisions), and the alerts ResiPark raises (held open, did
  not close, controller offline, not opened). Shown on screen. Monitor notifications when the app
  is in the background are out of scope.
- Connection quality: frames per second received, audio buffer level, "reconnecting…".

ResiPark keeps working exactly the same whether or not a monitor is connected.

### 6a. Opening and closing the gate from the monitor

- An **Open gate** button on the live view. It asks for confirmation ("Open the gate?" Open /
  Cancel), so a pocket tap can't open it.
- The monitor sends a **signed command** over the encrypted connection: the monitor's own key
  (§2d), with a counter so a recorded command can't be replayed. ResiPark refuses a command from an
  unknown or removed monitor, a repeated counter, or one older than a few seconds.
- ResiPark runs it through **`GateController`, like the panel's own Open button**. It is an
  opening by the app, so:
  - **auto-close applies** (REQ-047 §4a), and a car in view still holds the gate open;
  - it's recorded in the recent plates / event log as **"Opened by monitor: <monitor name>"**,
    with the plate in view, if any;
  - an opening while the gate controller is offline raises "Not opened", and the monitor shows it.
- The monitor shows the result from the gate state it receives (opening → open), not just "sent".
- **Close now** button (also with confirmation): sends `CLOSE` through `GateController` without
  waiting for auto-close. ResiPark cancels the countdown, logs "Closed by monitor: <name>", and
  the gate operator's own photocells still stop it on an obstacle (REQ-047). It's refused with a
  message on the monitor when the board has no CLOSE wired (`ERR disabled`). The "car in view"
  HOLD does **not** override a deliberate close from the monitor.
- **Per-monitor switch** in ResiPark's Monitoring screen: "May control the gate" (open, close,
  siren off; default **on** for a newly paired monitor; can be turned off for a watch-only phone).
  A monitor without it doesn't show those buttons.
- **Per-monitor "Listen" and "Talk back" switches** (added 2026-12-29), next to it, both default
  **on**. The status tells each monitor `"mayListen"` / `"mayTalk"`; a monitor hides Listen or Hold
  to talk when its switch is off, and treats a missing field (older gate) as allowed. ResiPark
  refuses a listen or talk from a monitor that may not ("Talking back is off for this monitor"),
  and switching one off while in use stops that monitor's listening or talk at once. With Listen
  off, talking doesn't turn listening on (§5).
- **Siren off** button, shown while the siren is on (from the gate status), and never while the
  gate's Alarm setting is off (status field `"alarm": false`, REQ-049). It sends a command
  through ResiPark, which sends the signed `SIREN OFF` to the board (REQ-047 §7) and acknowledges
  the alert that started it, so the same alert doesn't sound the siren again straight away. A new,
  different alert may. Logged as "Siren turned off by monitor: <name>". No confirmation needed.
  Covered by the same per-monitor switch.
- The monitor can **open**, **close** and **turn the siren off**. It can't turn the siren on or
  change the access list.

## 7. ResiPark changes

- **Permissions**: `INTERNET` (the manifest's `tools:node="remove"` goes), `RECORD_AUDIO`
  (runtime, asked when monitoring is switched on), `ACCESS_WIFI_STATE` /
  `CHANGE_WIFI_MULTICAST_STATE` for NSD.
  - Nothing goes to the internet or to Google. The server only answers paired monitors from
    allowed addresses (§2c), and only while monitoring is on.
  - README, CLAUDE.md and the privacy text change from "no network" to exactly that. ResiPark is
    not published on Google Play (no data-safety form).
- **Close command**: `GateCommand` gets **`CLOSE`** (today only `OPEN`); `BleGateDevice` sends the
  firmware's existing signed `CLOSE` (REQ-047 §7, pulses relay 3). Used only by the monitor (§6a).
- **Monitoring screen** (☰ → Monitoring…, REQ-050): on/off switch (off by default), **allowed IP
  addresses** (§2c), pairing QR, paired monitors (remove),
  talk-back volume, the gate phone's address.
- **Indicator** on the camera screen while a monitor is connected (e.g. an eye icon + "Monitored"),
  and the microphone indicator Android shows anyway.
- **Load**: no encoding and no microphone use while no monitor is connected. While one is, CPU
  and battery use are measured on the SM-A266B, and detection rate must not drop by more than
  10%.
- **Lifecycle**: streaming follows detection. ResiPark only runs in the foreground today (REQ-047
  backlog: foreground service). When it goes to the background, the server tells monitors "paused"
  and keeps the connection.

## 8. Gate Monitor app

- Package `com.github.yuriysemen.resipark.monitor` (name to confirm), minSdk 24, Compose, same
  look as ResiPark.
- **Screens**: gate list (found by NSD + paired) → pair (scan QR) → live view: video with overlay,
  gate status bar, recent plates, alerts, **Listen on/off** (§4a), push-to-talk button. All the
  buttons and the status sit at the top of the live view (2026-12-29), so the lower part of the
  picture, where the plate usually is, stays clear.
- Keeps the screen on while the live view is open; listening goes on with the screen off (§4a). Reconnects by itself (retry every 2 s, then backing off to
  10 s) and says so on screen.
- Permissions: `INTERNET`, `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_MEDIA_PLAYBACK`,
  `POST_NOTIFICATIONS` (Android 13+, for the listening notification), `RECORD_AUDIO` (asked on first push-to-talk), `CAMERA` (only for
  scanning the QR code), NSD/multicast.
- **Open gate** and **Close now** buttons with confirmation, and **Siren off** while the siren is
  on (§6a), shown only if this monitor may control the gate.
- No recording on the monitor.

## 9. Testing

- Unit tests: the listening state after talk (off → on while held → off 10 s after release;
  re-press inside 10 s; already on stays on; manual off during the 10 s), IP allow-list parsing and matching (`192.168.*.*`, single addresses, invalid entries
  refused, empty list keeps monitoring off), message framing, pairing/secret check, the latest-frame-wins queue, the jitter buffer
  (no samples dropped on a delayed burst), open command signing (refuses unknown key, replayed
  counter, stale command, monitor without "May control the gate"), siren-off command.
- On the bench, two phones on the same Wi-Fi: SM-A266B as the gate, any second phone as the
  monitor. Check: listening on/off (mic released when no monitor listens), talk with listening off
  (audio on while talking + 10 s after release, then off) and with listening on (stays on), listening with the
  monitor's screen off for 30 min, siren off from the monitor, monitoring off by default (no open port), discovery, pairing, refusal of an
  address not on the allow list and of an unpaired client, open from the monitor
  (confirmation, gate opens, auto-close runs, "Opened by monitor" in the log, refused after the
  monitor is removed), video fps and delay, audio
  continuous for 30 min with no gaps, talk-back heard at the gate, echo acceptable, reconnect
  after Wi-Fi off/on and after ResiPark goes to background and back, detection rate with and
  without a monitor.

---

## Out of scope

- Calling, dialling or SMS from either app (removed for good 2026-12-23; a phone number goes on a
  notice board or the gate box).
- Recording or storing video or audio, on either phone.
- Turning the siren on, or editing the access list, from the monitor.
- Access from outside the local network (mobile data, VPN, relay).
- The notice at the gate that it is monitored (needed, done later).
- iOS / web monitor.
- Alert notifications on the monitor while it's in the background (only the listening
  notification exists, §4a).

## Open questions

1. ~~Should the monitor be able to open the gate / close it early?~~ **Yes, both** (decided
   2026-12-23), see §6a. **Siren: off only** (decided 2026-12-23).
2. ~~Where do people watch from?~~ **Local network only** (decided 2026-12-23).
3. ~~What does "audio not truncated" mean?~~ **Continuous** audio (confirmed 2026-12-23).
4. ~~Internet access / the `INTERNET` permission?~~ **Decided 2026-12-23**: ResiPark isn't
   published on Play, gets the permission, and monitoring is off by default; turning it on needs
   an allow list of IPs / `*` patterns (§2c).
5. ~~Is a notice at the gate needed?~~ **Yes, later** (decided 2026-12-23); wording and placement
   then.
6. ~~Push-to-talk only?~~ **Hold-to-talk is enough** (decided 2026-12-23). Listening at any time
   with an on/off button added (§4a).
7. ~~Wi-Fi at the gate?~~ **Medium**; a wired LAN is possible (decided 2026-12-23). Still to check:
   video + 48 kHz audio over that Wi-Fi on the bench before choosing wired.
