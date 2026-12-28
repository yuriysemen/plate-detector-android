---
id: REQ-047
title: ESP32 Gate Driver — Bluetooth LE Gate Controller for ResiPark (Firmware + App Link)
status: draft
priority: high
depends_on: ResiPark gate logic (android-resident-park-app, gate/ package)
---

## Summary

> **Implementation status (2026-12-22):** firmware 0.1.0 in `esp32-gate-driver/` (31 unit tests,
> flashed and checked over USB serial on an ESP32 DevKit V1); app side in
> `android-resident-park-app/…/gate/ble/` and `GateControllerDialog.kt` (built, unit-tested).
> Verified on the bench the same day: SM-A266B paired with the board (PIN, LE Secure Connections,
> bonded, 16-byte key); signed `CONFIG AUTOCLOSE`, `OPEN` and `SIREN` commands accepted (repeats
> inside 1 s refused as `busy`), also right after reinstalling the app; reed inputs (jumper wire
> to GND) shown in the app; reconnect after Bluetooth off/on in 3–4 s. Not verified yet: relays
> and real reed switches wired to the board, and the gate installation, so this stays `draft`.

ResiPark (`android-resident-park-app/`) decides who may enter: it reads plates, checks the access
list and drives the gate through the `GateDevice` interface. This requirement adds the real
hardware: an **ESP32 board with a relay module** mounted next to the gate operator's controller,
talking to the phone over **Bluetooth LE**. (The in-app dummy gate used before this REQ was
removed on 2026-12-22.)

The firmware lives in a new top-level folder, **`esp32-gate-driver/`**. On the app side, a new
`BleGateDevice` implements the existing `GateDevice` interface, so `GateController`, the access
list, the recent-plates card and the panel stay unchanged.

Decisions already made with the user (December 2026), which this REQ must keep:

- **Auto-close is always on** (§4a; decided 2026-12-22, replacing an earlier on/off "Gate closing"
  setting): the ESP32 pulses relay channel 3, wired to the operator's **CLOSE** input, **N s**
  after the gate reaches fully open (default **20 s**, set on the phone), but **only for openings
  by the app**. A gate that closes by itself simply has relay 3 left unwired. The countdown runs on
  the ESP32, so it still happens if Bluetooth drops.
- There is no stop command; the operator stops its own motor at the ends.
- The gate keeps its **own controls** (remote, control panel). An opening the app didn't command
  is normal, not an alarm; the app records it as "opened by remote or control panel".
- Gate state comes from **two reed switches** ("fully closed", "fully open").
- **Two boxes**: the phone sits where its camera sees the plates, and the ESP32 + relays sit next to
  the gate controller. They are linked only by Bluetooth LE; no USB or cable between them.
- **Three 1-channel relays** in the box (decided 2026-12-23, low cost): relay 1 = OPEN, relay 2 =
  siren, relay 3 = CLOSE (left unwired if the gate closes by itself). Relay 4 (GPIO 33, lighting)
  is not fitted; the firmware keeps that pin off until a later REQ.

---

## 1. Hardware

| Part | Chosen | Notes |
|---|---|---|
| Controller | ESP32-WROOM-32 DevKit, 30-pin, CP2102, USB Type-C | Bluetooth 4.2 + BLE. On-board 3.3 V regulator (see §2). |
| Relays | 3 × 1-channel 5 V relay modules with optocoupler and High/Low jumper (4th bought as a spare) | Contacts 10 A / 250 VAC, 30 VDC. Coil 5 V. |
| Power | XL4015 step-down, 24 V → **5.0 V** | Feeds the ESP32 (VIN) and the relay modules (VCC). |
| Siren power (optional) | Second XL4015, 24 V → **12 V**, switched by relay channel 2 | Only for a 12 V siren. A 24 V siren is switched straight from 24 V. |
| Sensors | 2 reed switches, the user's own | NO or NC: configurable (§5). |
| Box | Plain plastic IP55/IP65 junction box, 4 cable glands, ESP32 screw-terminal board (no perfboard, no Wagos), 5 V/GND daisy-chained across the relays, one signal wire per relay, 2 A fuse + reverse-polarity diode on the 24 V input, 10 kΩ pull-up + 1 kΩ series resistor per reed input | Next to the gate controller. Build steps and parts list: `esp32-gate-driver/README.md` → Box build. |

The phone box (camera, phone, its own 5 V charger) is separate and outside this REQ, apart from
the app changes in §8.

---

## 2. Power: 5 V in, 3.3 V inside

The ESP32 **chip** runs on 3.3 V, but the **DevKit board** has its own 3.3 V regulator (usually an
AMS1117-3.3). The board is therefore fed **5 V**, and makes its 3.3 V itself:

```
24 V (gate AUX) ─► fuse ─► XL4015 set to 5.0 V ─┬─► DevKit VIN (labelled VIN or 5V) ─► on-board regulator ─► 3.3 V chip
                                                 └─► relay modules VCC (5 V coils)
GND ─────────────────────────────────────────────┴─► DevKit GND, relay GND  (one common ground)
```

Rules the build must follow:

1. **5 V goes to `VIN`/`5V`, never to `3V3`.** 5 V on the 3V3 pin destroys the chip.
2. **USB or XL4015, never both at once.** On the bench the board is powered by the MacBook's USB
   alone. At the gate it's the XL4015 alone; disconnect the XL4015's 5 V before plugging in a laptop,
   or the XL4015 back-feeds the laptop's USB port.
3. **GPIO pins are 3.3 V only and are not 5 V tolerant.** Nothing at 5 V, 12 V or 24 V may ever touch
   a GPIO. In particular, the gate's own terminals connect only to **relay contacts**, never to the
   ESP32.
4. **Relay modules:** `VCC` = 5 V, `GND` = common ground, `IN` = an ESP32 GPIO (3.3 V signal). The
   optocoupler input switches reliably from 3.3 V on most modules **in Low-trigger mode** (jumper
   on L/Low). If a module does not click from 3.3 V, the fallback is removing the `JD-VCC` jumper or
   using a 3.3 V-trigger module; this must be checked on the bench (§9) before installation.
5. **Reed switches** connect between a GPIO and **GND**. In the box each input also has an external
   10 kΩ pull-up to 3.3 V and a 1 kΩ series resistor for long outdoor cables; the internal pull-up
   stays on too, and the firmware debounces for 50 ms. They need no power of their own and never see 5 V or 24 V.
6. Set the XL4015 to **5.0 V with a multimeter, before connecting anything**: units ship at random
   output voltages.

Budget: ESP32 with BLE ≈ 250 mA peak, each energised relay ≈ 70 mA → < 600 mA from 5 V, about
0.15 A from 24 V. The siren (≈ 20 W) is extra, about 1 A from 24 V; the gate controller's AUX output
rating must be checked before connecting it.

---

## 3. Pin map (default, in `gate_config.h`)

Pins are chosen to avoid the ESP32's boot-strapping pins (0, 2, 5, 12, 15), flash pins (6–11) and
input-only pins without pull-ups (34–39), and to stay quiet during boot so no relay clicks on
power-up.

| Function | GPIO | Direction | Notes |
|---|---|---|---|
| Relay 1: OPEN | 26 | out | Pulsed only (§4) |
| Relay 2: SIREN | 27 | out | On/off with a hard time limit |
| Relay 3: CLOSE | 25 | out | Pulsed only, by the auto-close countdown (§4a); unwired if not needed |
| Relay 4: reserved | 33 | out | Disabled, held off |
| Reed "closed" | 18 | in, pull-up | Switch to GND |
| Reed "open" | 19 | in, pull-up | Switch to GND |
| Spare input (future call button) | 23 | in, pull-up | Not used yet |
| Status LED | 2 | out | On-board LED: blink = advertising, steady = phone connected |

The 30-pin board exposes all of these.

---

## 4. Relay behaviour

- **Off at boot.** Low-trigger modules are active-LOW, so each relay pin is written to its *off*
  level **before** `pinMode(OUTPUT)`. After any reset, all relays are off.
- **OPEN is a pulse, never a level:** relay 1 closes for `OPEN_PULSE_MS` (default 500 ms, allowed
  200–2000) and releases, like a button press. A new OPEN within `OPEN_MIN_GAP_MS` (default 1000 ms)
  of the previous one is ignored. There is no command that holds it closed.
- **SIREN:** on and off by command, with a hard limit `SIREN_MAX_MS` (default 60 s), after which the
  firmware turns it off by itself even if the phone is gone.
- **CLOSE (relay 3)** is a pulse like OPEN (`CLOSE_PULSE_MS`, default 500 ms), sent only by the
  auto-close countdown or a `CLOSE` command, and only while auto-close is on (always, from the app;
  `CONFIG AUTOCLOSE OFF` from the USB serial console turns it off for the bench).
- **Reserved channel 4:** always off; commands for it are rejected with `ERR disabled`.
- The firmware **never opens the gate on its own**. The only thing it does by itself is the
  auto-close countdown (§4a). Otherwise, link loss changes nothing at the gate.

### 4a. Auto-close

Always on (decided 2026-12-22): there is no "gate closes by itself" choice any more. A gate that
closes by itself doesn't need relay 3: leave it unwired, and the CLOSE pulse does nothing. Set the
close delay close to the gate's own timer then: if the gate isn't closed within
`CLOSE_TIMEOUT_MS` (30 s) of the pulse, the app shows "Gate did not close".

- **Setting on the phone:** *Close the gate after N s* in the Gate controller dialog, N from 5 to
  300 s, **default 20 s**. The app writes it to the ESP32 (`CONFIG AUTOCLOSE <seconds>`) whenever
  the board reports a different value; the ESP32 keeps it in flash (default 20 s on a new board),
  so it survives a power cut. `CONFIG AUTOCLOSE OFF` still exists for the USB serial console.
- **Where the countdown runs:** on the **ESP32**, not the phone, so the gate still closes if the
  phone reboots or Bluetooth drops.
- **When it starts:** when the "open" reed switch becomes active (gate fully open) **after the app
  opened it** (an `OPEN` since the gate was last closed). A gate opened with its own remote or
  control panel is left alone: closing it is up to those controls (decided 2026-12-22). If the app
  sends `OPEN` while the gate is already open, that opening becomes the app's and is counted.
  After a reboot with the gate open, nothing is counted (who opened it is unknown).
- **When it fires:** after N s, one CLOSE pulse. If the "closed" reed isn't active within
  `CLOSE_TIMEOUT_MS` (default: gate travel time + 10 s, set in `gate_config.h`), the ESP32 reports
  `close_failed` in `state` and doesn't retry by itself; the app raises an alert.
- **Restart and hold:**
  - another `OPEN` while open restarts the countdown (a second car arriving);
  - `HOLD <seconds>` from the app restarts it with at least that much time left. The app sends this
    while the camera still sees a plate in view, so the gate doesn't close on a car that's still
    driving through (§8).
- **Cancel:** the gate leaving the open position (someone closed it with the remote, or it reversed)
  cancels the countdown. It starts again if the gate comes back to fully open.
- **Safety:** the CLOSE pulse goes to the operator's own **CLOSE** input, so the operator's
  photocells and obstacle detection stay in charge. The installer must confirm the operator's
  photocells are connected and working before wiring relay 3. The app never bypasses them, and
  there is no "hold closed" command.

---

## 5. Sensors and gate state

- `REED_ACTIVE_LEVEL` in `gate_config.h` selects NO or NC switches (whether "magnet present" reads LOW or
  HIGH), so either kind works.
- Software debounce: a level counts after it's stable for 50 ms.
- State reported to the phone:

| Closed reed | Open reed | `gate` |
|---|---|---|
| active | inactive | `closed` |
| inactive | active | `open` |
| inactive | inactive | `between` (moving, or stopped part-way) |
| active | active | `fault` (wiring or sensor problem) |

- The firmware does not try to work out the direction of travel; the app does that (§8), because it
  knows whether it sent OPEN.

---

## 6. Bluetooth LE interface

One custom GATT service. UUIDs are fixed in `gate_config.h` and shared with the app
(`BleGateProtocol.kt`); the app scans by **service UUID**, not by name.

| Characteristic | Properties | Content |
|---|---|---|
| `state` | read, notify | UTF-8 JSON, e.g. `{"gate":"open","closed":0,"open":1,"siren":0,"relays":[0,0,0,0],"autoclose":20,"autoclose_in":14,"close_failed":0,"uptime":1234,"seq":57}`. `autoclose` = configured seconds or 0 when off; `autoclose_in` = seconds left, or -1 when no countdown runs. Sent on every change and every 5 s (every 1 s while a countdown runs). |
| `command` | write (with response, encrypted) | One command per write (§7). |
| `result` | notify | `OK <cmd>` or `ERR <reason>` for the last command. |
| `info` | read | Firmware version, board name, pulse/siren settings, reed mode, nonce for command signing (§7). |

Advertising: device name `ResiPark-Gate`, the service UUID, connectable, at most 1 connection.
The ESP32 restarts advertising as soon as the phone disconnects.

---

## 7. Commands and security

Commands (plain text, before signing):

| Command | Effect |
|---|---|
| `OPEN` | Pulse relay 1 (§4); restarts a running auto-close countdown |
| `CLOSE` | Pulse relay 3, only while auto-close is on (§4a); otherwise `ERR disabled` |
| `HOLD <seconds>` | Make the running auto-close countdown at least this long (§4a) |
| `CONFIG AUTOCLOSE <seconds>` / `CONFIG AUTOCLOSE OFF` | Set the close delay (OFF: bench only); stored in flash |
| `SIREN ON` / `SIREN OFF` | Relay 2 |
| `PING` | No effect at the gate (a link check from the serial console; the app relies on the 5 s `state` heartbeat instead) |
| `STATE` | Force an immediate `state` notification |

Anyone near the gate can run a BLE scanner app, so commands must be protected:

1. **Pairing with a passkey (LE Secure Connections, bonding).** The 6-digit passkey is set in
   `secrets.h` at flash time. The `command` characteristic requires an **encrypted, bonded** link;
   unbonded writes are rejected. At most 3 bonded phones are kept.
2. **Signed commands.** Each write is `<counter> <command> <hmac>`, where `hmac` is
   HMAC-SHA256(shared secret, nonce + counter + command), truncated to 16 hex characters. The shared
   secret is set in `secrets.h` and entered once in the app. The ESP32 rejects a wrong HMAC, or a
   counter not greater than the last accepted one (replay protection). The `info` nonce changes on
   every boot and every new connection. The app's counter follows the clock, so a restarted app
   never reuses a number.
3. **Clearing bonds:** holding the BOOT button for 10 s, or the serial command `UNPAIR`, deletes all
   bonds, for when a phone is replaced.

---

## 8. App side (ResiPark)

- **`BleGateDevice : GateDevice`** in `gate/`:
  - `send(OPEN)` → signed `OPEN` write.
  - `closedSwitch` / `openSwitch` ← the reeds from `state`.
  - `motion`: derived from transitions. Leaving `closed` = OPENING; leaving `open` = CLOSING; reaching
    an end = IDLE. Stopped part-way for more than the gate's travel time = IDLE.
  - `position`: 0 for closed, 1 for open, 0.5 for between (for the panel picture only).
- **The dummy gate is removed** (2026-12-22, at the user's request): the app only drives the real gate
  controller. Until one is set up, the panel says "Gate controller not set up".
- **Gate controller screen** (☰ → Gate controller…, REQ-050), with pairing:
  scan by service UUID, enter the passkey (system dialog) and the shared secret (empty = the
  built-in development secret, same as the firmware's `secrets_dev.h`), show the signal strength
  (RSSI) to help pick the mounting place, the close delay, and the board's last answer in plain
  words.
- **Connection monitoring:** no `state` for 15 s → offline; after 10 s more, a "Gate controller
  offline" alert on the panel (and the alert SMS, once that exists). Automatic reconnect. An Open
  (button or plate) while offline raises "Not opened" instead of failing silently; the board's
  refusals (`ERR …`) go to the event log.
- **Siren:** the panel's alarm button and alert logic drive `SIREN ON/OFF`, only while the
  **Alarm** setting is on (REQ-049). With it off ResiPark never sends `SIREN ON` and hides the
  siren button; relay 2 may stay unwired.
- **Close delay** (Gate controller dialog): 5–300 s, default 20. Changing it sends
  `CONFIG AUTOCLOSE n`; the app compares with the value the ESP32 reports in `state` and re-sends
  on a mismatch, so phone and board can't disagree silently.
- **Countdown on the panel:** "Closes in 14 s" from `autoclose_in`, under the gate status.
- **Hold while a car is in view:** while the camera sees a plate during a countdown, the app sends
  `HOLD <close delay>` at most every 3 s (the countdown restarts from the setting, never longer), so the gate doesn't close while a car is still in front of it.
- **Close failed:** `close_failed` → an alert "Gate did not close", siren according to the alert
  settings (never while the Alarm setting is off, REQ-049).

- **Permissions:** `BLUETOOTH_SCAN` (with `neverForLocation`) and `BLUETOOTH_CONNECT` on
  Android 12+; `BLUETOOTH`, `BLUETOOTH_ADMIN`, `ACCESS_FINE_LOCATION` for scanning on older Android.
  **Still no `INTERNET` permission.**
- `GateController`, the access list, plate decisions and the recent-plates card work as before.
  Added since: an **"Every car allowed"** switch (top of the Access list since REQ-050) (e.g. an exit camera) that opens for every
  plate, read or not; and no Call button (removed 2026-12-22).
- **Bluetooth switched off/on:** the link drops at once ("Bluetooth is off") and reconnects about
  0.5 s after Bluetooth is back (measured: back in 3–4 s).

---

## 9. Bench testing (before touching the gate)

Done on the table with the MacBook's USB as the only power source:

1. Flash; the serial monitor (115200 baud) shows the version, pin map and reed mode.
2. **Serial test commands** (same set as BLE, without signing, USB only): `OPEN`, `SIREN ON`,
   `SIREN OFF`, `STATE`, `UNPAIR`. Relay 1 clicks once for ~0.5 s per `OPEN`; a second `OPEN` within
   1 s is ignored.
3. Power-cycle: no relay clicks during boot.
4. Reeds: a magnet at each switch makes `state` show `closed` / `open` / `between` / `fault` as in §5.
5. Siren relay turns itself off after `SIREN_MAX_MS`.
5a. Auto-close: `CONFIG AUTOCLOSE 20`, send `OPEN`, then put the magnet on the "open" reed: after
   20 s relay 3 clicks once. `OPEN` or `HOLD 30` during the countdown restarts it. Removing the
   magnet cancels it. The magnet on the "open" reed **without** an `OPEN` first (a remote opening):
   relay 3 never clicks. Power-cycle: the setting is kept. Leaving the magnet off the "closed" reed
   after the pulse reports `close_failed`.
6. The phone pairs with the passkey, sees state changes within 1 s, and opens with the app's Open
   button. An unpaired phone (nRF Connect) cannot trigger anything; a replayed command is rejected.
7. Disconnect the phone (Bluetooth off): the app shows "offline" within 15 s, the ESP32 keeps
   advertising, and reconnects by itself when Bluetooth comes back.
8. Range: with the ESP32 at the planned spot by the gate controller and the phone at the planned
   camera spot, RSSI is −80 dBm or stronger. If not, use an ESP32-WROOM-32**U** with an external
   antenna.

Only after this: connect relay 1 in parallel with the gate's OPEN/PP push-button terminals, mount
the reeds, and test with the real gate.

---

## 10. `esp32-gate-driver/` folder

```
esp32-gate-driver/
  README.md          wiring, power, how to build and flash, bench test checklist
  platformio.ini     PlatformIO project (Arduino framework, board esp32dev), NimBLE-Arduino library
  src/main.cpp       setup/loop: relays, reeds, BLE service, serial commands, watchdog
  src/gate_config.h  pins, active levels, pulse/siren limits, UUIDs
  src/secrets.h      passkey and shared secret (git-ignored; made by tools/gen_secret.py)
  src/secrets_dev.h  development passkey and secret (committed; used when secrets.h is missing)
  src/core/          pure C++ logic, unit-tested on the Mac (pio test -e native)
  src/hw/            relays, reeds, NVS settings, LED, serial console, BLE (NimBLE)
  DESIGN.md          architecture, state machines, protocol, security
```

- Built with **PlatformIO** (`pio run`, `pio run -t upload`, `pio device monitor`), so it builds from
  the command line and in VS Code. Arduino IDE users can open `src/main.cpp` as a sketch.
- **NimBLE-Arduino** for BLE (smaller and lighter than the default Bluedroid stack).
- A hardware watchdog restarts the board if the loop hangs; after a restart all relays are off.
- `secrets.h` (passkey, secret) is never committed.

---

## Out of scope

- Stop command, photocell handling, jam detection (decided against, see the Summary). The gate
  operator's own photocells stay in charge, also when the app closes the gate.
- Over-the-air firmware updates, Wi-Fi, cloud. USB flashing only for now.
- A call button / call to support (GPIO 23 reserved; the app's Call button was removed 2026-12-22)
  and alert SMS; separate REQs.
- Lighting on relay channels 3–4.

## Open questions

1. Gate operator make and model: terminal names (OPEN / PP / START), its 24 V AUX output and its
   current limit.
2. The user's reed switches: NO or NC, and their working gap.
3. Siren: 12 V (needs the second XL4015) or 24 V.
4. Does the chosen relay module switch from a 3.3 V GPIO in Low-trigger mode (§2, rule 4)?
5. Bluetooth range between the two planned box positions (§9, step 8).
6. Does the gate operator have a separate **CLOSE** input (needed for auto-close by the app)? Some
   only have a single step-by-step (PP) input, where the same pulse opens and closes; that needs a
   different design.
7. ~~Should a gate opened by the remote or control panel also be closed by the app?~~ **No**
   (decided 2026-12-22): only openings by the app are closed.
