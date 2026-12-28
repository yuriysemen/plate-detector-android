# esp32-gate-driver — Design

How the firmware specified in [REQ-047](../requirements/REQ-047-draft-esp32-gate-driver.md) is
built. REQ-047 says *what* the gate controller does; this file says *how*: modules, state machines,
data flow, storage, and the matching app side. Target board: ESP32 DevKit V1, 30 pins
(ESP32-D0WD-V3, 4 MB flash).

---

## 1. Principles

1. **Safe by default.** After any reset, all relays are off and no countdown runs. The firmware
   opens the gate only on an authenticated command, never by itself.
2. **The gate operator stays in charge.** OPEN and CLOSE are short pulses into the operator's own
   inputs, like pressing its buttons, so its photocells, limits and motor protection still work.
   There is no "hold" level on any relay.
3. **No blocking.** A single cooperative `loop()` driven by `millis()`, with no `delay()` in normal
   operation. Every module has `tick(nowMs)`. BLE callbacks only queue work; they never switch
   relays themselves.
4. **Logic separate from hardware.** The decision code is plain C++ with no Arduino calls, so it
   runs in unit tests on the Mac (`pio test -e native`). This covers the command parser, signature
   check, auto-close state machine, reed decoding and pulse timing. Thin adapters connect it to
   GPIO, NVS and BLE.
5. **One command path.** BLE and the USB serial console feed the same dispatcher. The only
   difference: serial commands skip the signature check, because anyone with a cable to the board
   already has physical access.

---

## 2. Module map

```
                    ┌──────────────────────────── main.cpp ────────────────────────────┐
                    │  setup(): relays off → load settings → reeds → BLE → watchdog    │
                    │  loop():  serial.tick → ble.tick → dispatcher.drain →            │
                    │           reeds.tick → autoClose.tick → relays.tick →            │
                    │           siren.tick → state.publishIfDue → led.tick → wdt feed  │
                    └───────────────────────────────────────────────────────────────────┘
   inputs                         core (pure C++, unit-tested)                    outputs
 ┌──────────────┐   text    ┌──────────────┐  Command  ┌──────────────┐  pulse  ┌──────────────┐
 │ BleLink      │──────────►│ CommandAuth  │──────────►│ Dispatcher   │────────►│ Relays       │─► GPIO 26/27/25/33
 │ (NimBLE)     │◄──result──│ (HMAC, ctr)  │           │              │         │ (pulse/level)│
 └──────────────┘           └──────────────┘           │              │         └──────────────┘
 ┌──────────────┐   text (no auth)                     │              │  on/off ┌──────────────┐
 │ SerialConsole│─────────────────────────────────────►│              │────────►│ Siren        │
 └──────────────┘                                      │              │         │ (max-on)     │
 ┌──────────────┐  GateState ┌──────────────┐  events  │              │         └──────────────┘
 │ Reeds        │───────────►│ AutoClose    │─────────►│              │
 │ (debounce)   │            │ (state mach.)│ CLOSE    └──────────────┘
 └──────────────┘            └──────────────┘
          │                         │                ┌──────────────┐         ┌──────────────┐
          └────────────► StateReporter ◄─────────────│ Settings     │◄───────►│ NVS (flash)  │
                         (JSON, seq)  ──► BleLink     │ (autoclose…) │         └──────────────┘
                                      ──► Serial      └──────────────┘
                                                      ┌──────────────┐
                                                      │ StatusLed    │─► GPIO 2
                                                      └──────────────┘
```

### Files

| File | Module | Pure? | Responsibility |
|---|---|---|---|
| `src/main.cpp` | — | no | Boot order, the loop, wiring modules together |
| `src/gate_config.h` | — | — | Pins, active levels, timings, BLE UUIDs |
| `src/secrets.h` | — | — | Passkey and shared secret; git-ignored, made by `tools/gen_secret.py` (`secrets.example.h` committed) |
| `src/core/command.{h,cpp}` | `Command` / parser | yes | Text → `Command{type, arg}`; `OPEN`, `CLOSE`, `SIREN ON/OFF`, `HOLD n`, `CONFIG AUTOCLOSE n/OFF`, `CONFIG INPUT SINGLE/SEPARATE`, `PING`, `STATE`, `UNPAIR` (serial only) |
| `src/core/sha256.{h,cpp}` | `Sha256`, `hmacSha256` | yes | Small portable SHA-256/HMAC, so the same code runs on the board and in the tests |
| `src/core/auth.{h,cpp}` | `CommandAuth` | yes | Splits `<counter> <command> <hmac>`, checks HMAC-SHA256 (truncated) and counter > last; the nonce |
| `src/core/dispatcher.{h,cpp}` | `Dispatcher` | yes | Applies a command to the modules through interfaces; returns `OK …` / `ERR …` |
| `src/core/pulse.{h,cpp}` | `PulseOutput` | yes | One relay channel's logic: idle / pulsing until t, min gap, enabled flag |
| `src/core/reeds.{h,cpp}` | `ReedDecoder` | yes | Debounce (50 ms stable), active-level mapping, → `closed/open/between/fault` |
| `src/core/autoclose.{h,cpp}` | `AutoClose` | yes | The §4 state machine below |
| `src/core/siren.{h,cpp}` | `SirenLogic` | yes | On/off with `SIREN_MAX_MS` cut-off |
| `src/core/state_json.{h,cpp}` | `StateReporter` | yes | Builds the `state` JSON; decides when to publish (change, 5 s, 1 s while counting down) |
| `src/hw/relays.h` | `RelayPins` | no | Writes relay pins; writes the *off* level **before** `pinMode(OUTPUT)` |
| `src/hw/settings_nvs.h` | `SettingsNvs` | no | `Preferences` (NVS) load/save |
| `src/hw/ble_link.{h,cpp}` | `BleLink` | no | NimBLE server, service and characteristics, security, advertising, a small RX queue |
| `src/hw/serial_console.h` | `SerialConsole` | no | Line reader at 115200 baud |
| `src/hw/status_led.h` | `StatusLed` | no | Blink patterns |
| `test/test_core/` | — | — | Unity tests for everything in `src/core/`, run natively (30 tests) |

Reed pins are read directly in `main.cpp` (`INPUT_PULLUP` + `digitalRead`), so there's no separate
reed adapter.

`core/` code talks to hardware only through small interfaces (`IRelayPins`, `IClock`, `ISettings`),
which tests replace with fakes.

---

## 3. Main loop and timing

- `loop()` runs each module's `tick(now)` in the fixed order shown in §2, then feeds the watchdog.
  A pass takes well under 1 ms; there is no `delay()`, so a pulse ends within ~1 ms of its time.
- **Order matters:**
  - commands are applied before the reeds are read;
  - the reeds come before auto-close, so it sees the fresh state;
  - auto-close and the dispatcher come before the relays, so a pulse requested in this pass starts
    in this pass.
- **BLE callbacks** run on the NimBLE task, not in `loop()`. They copy the written bytes into a
  fixed-size queue (FreeRTOS queue, 4 entries × 96 bytes) and return. `Dispatcher` drains the queue
  in `loop()`, so all relay changes happen on one thread.
- **Watchdog:** task WDT, 5 s, fed at the end of each pass. If the loop hangs, the board resets, and
  boot turns all relays off.
- **Times:** `millis()` as `uint32_t`, compared with `(int32_t)(now - deadline) >= 0`, so the 49-day
  wrap-around is harmless.

---

## 4. State machines

### 4.1 Relay pulse (`PulseOutput`, one per OPEN and CLOSE)

```
          request && enabled && now - lastStart >= MIN_GAP
   IDLE ─────────────────────────────────────────────────────► PULSING (until = now + PULSE_MS)
    ▲                                                              │
    └──────────────────────── now >= until ───────────────────────┘
   (request during PULSING or within MIN_GAP → ERR busy, no change)
```

OPEN and CLOSE are never energised together: a CLOSE request while OPEN is pulsing returns
`ERR busy`, and vice versa.

### 4.2 Reed decoding (`ReedDecoder`)

Each input has a debouncer. A new raw level is accepted after 50 ms stable. The pair maps to
`GateState`:

| closed | open | state |
|---|---|---|
| 1 | 0 | `CLOSED` |
| 0 | 1 | `OPEN` |
| 0 | 0 | `BETWEEN` |
| 1 | 1 | `FAULT` |

`REED_ACTIVE_LEVEL` (LOW for NO switches with a pull-up, HIGH for NC) decides what "1" means. A
state change is an event for `AutoClose` and `StateReporter`.

### 4.3 Auto-close (`AutoClose`)

Always on in use (default 20 s; the app keeps it at its setting, 5–300 s). Only
`CONFIG AUTOCLOSE OFF` from the USB serial console disables it, for the bench. A gate that closes
by itself has relay 3 left unwired.

```
                 mode off (CONFIG AUTOCLOSE OFF)  → any state ─► DISABLED
   DISABLED ── mode on ──► IDLE

   IDLE ──── gate becomes OPEN, and the app opened it ──────► COUNTING (deadline = now + N s)
            ("armed": an OPEN since the gate was last CLOSED; remote/panel openings aren't)

   COUNTING
     ├─ OPEN command, or HOLD h  ──► deadline = max(deadline, now + max(N or h))   (stay COUNTING)
     ├─ gate leaves OPEN (remote closed it, reversed) ──► IDLE   (countdown cancelled)
     └─ now >= deadline ──► request CLOSE pulse ──► CLOSING (timeout = now + CLOSE_TIMEOUT_MS)

   CLOSING
     ├─ gate becomes CLOSED ──► IDLE
     ├─ gate becomes OPEN again (photocell reversed it) ──► COUNTING (fresh N s)
     └─ now >= timeout ──► FAILED   (close_failed = 1 in state; no retry)

   FAILED
     ├─ gate becomes CLOSED ──► IDLE (close_failed cleared)
     └─ gate becomes OPEN   ──► COUNTING (one more attempt after N s)
```

- If the CLOSE pulse is refused (`busy`), it retries on the next pass, still in COUNTING.
- The `OPEN` restart uses N, and `HOLD h` uses h; both only ever **extend** the deadline.
- `autoclose_in` in `state` = whole seconds to the deadline in COUNTING, otherwise −1.
- Only openings by the app are closed: OPEN arms, CLOSED disarms. OPEN while the gate is already
  open (and IDLE) starts COUNTING straight away.
- At boot nothing is armed, so a gate found open is left alone (who opened it is unknown).

### 4.4 Siren (`SirenLogic`)

`OFF ⇄ ON` by command; `ON` for `SIREN_MAX_MS` (60 s) → `OFF` by itself. `SIREN ON` while on
restarts the 60 s.

### 4.5 Status LED

| Pattern | Meaning |
|---|---|
| slow blink, 1 s | advertising, no phone |
| steady on | phone connected and bonded |
| fast blink, 100 ms | `FAULT` or `close_failed` |
| 3 quick flashes | a command was rejected (bad signature/counter) |

### 4.6 Single-button gate input (`CONFIG INPUT SINGLE`)

For operators with one step-by-step input (PP / START), such as the AN-Motors ASG600: each pulse is
the next step, **open → stop → close → stop**. Relay 3 (D25) goes to that input; relay 1 is
disabled. Relay 3 stays enabled even with auto-close off, because opening needs it. Both reed
switches are required. A pulse that could stop the gate is never sent:

| Request | Gate | What happens |
|---|---|---|
| `OPEN` | `closed` | Pulse on D25; for `STEP_OPEN_GUARD_MS` (10 s) after it, a gate still seen closed counts as starting, so another `OPEN` sends nothing (`OK OPEN (opening, no pulse)`) |
| `OPEN` | `open` | No pulse; the close countdown restarts (`OK OPEN (already open, no pulse)`) |
| `OPEN` | `between` | No pulse (moving or stopped part-way); the opening counts as the app's |
| `OPEN` / `CLOSE` | `fault` | `ERR gate fault` |
| `CLOSE` | `open` | Pulse; starts the closing rounds below |
| `CLOSE` | `between` | `OK CLOSE (closing, no pulse)` while closing, else `ERR gate moving` |
| `CLOSE` | `closed` | `OK CLOSE (already closed, no pulse)` |

Counting works as in §4.3 (from fully open, only openings by the app). **Closing** then runs in
rounds, and only the closed reed ends it: `open` and `between` are ignored while closing, because
the gate is often there between pulses.

```
   COUNTING ── deadline ──► CLOSING: round 1, pulse 1
   CLOSING
     ├─ gate becomes CLOSED ──► IDLE (close_failed cleared)
     ├─ STEP_CLOSE_WAIT_MS (30 s) since the last pulse, not closed:
     │     pulses < STEP_CLOSE_PULSES (3) ──► one more pulse
     │     else, round < STEP_CLOSE_ROUNDS (5) ──► pause STEP_ROUND_GAP_MS (60 s) ──► next round, pulse 1
     │     else ──► FAILED (close_failed = 1, no more pulses)
     └─ OPEN command while the gate is fully open (a car) ──► COUNTING (fresh N s)
   FAILED ── gate becomes CLOSED ──► IDLE
```

- A close pulse is never sent while the gate reads `closed`, because it would open it again. If the
  remote closed the gate in the same pass, the pulse is dropped and auto-close goes back to IDLE.
- Every close pulse is logged on serial: `Auto-close pulse on D25: round r/5, pulse p/3`.
- All the timings are in `gate_config.h`.

---

## 5. Commands and authentication

### 5.1 Flow

```
BLE write ──► BleLink RX queue ──► CommandAuth.verify ──► parse ──► Dispatcher.apply ──► result
                                       │ fail                                    │
                                       └──► "ERR auth" ─────────────────────────►├──► BLE `result` notify
Serial line ───────────────────────────────────────────► parse ──► Dispatcher ──►└──► Serial print
```

### 5.2 Signed command format

```
<counter> <command> <mac16>
e.g.  "1042 OPEN 3f9a0c51d2e87b44"
mac16 = first 16 hex chars of HMAC-SHA256(secret, nonce || " " || counter || " " || command)
```

- **Secret:** 32 random bytes, generated once per board by `tools/gen_secret.py` into `secrets.h`,
  and typed or pasted into the app once. HMAC uses the portable `core/sha256` code, the same on
  the board and in the tests; the app uses `javax.crypto.Mac`. One shared reference vector is
  checked on both sides.
- **Nonce:** 8 random bytes from `esp_random()` at every boot, readable in `info`. A command
  recorded before a reboot can't be replayed after it.
- **Counter:** must be greater than the last accepted one. The counter state lives only in RAM and
  is reset with the nonce at boot and on every new connection, so there is no flash wear. The app
  takes its counter from the clock (tenths of a second since 2026-01-01, +1 if faster): Android
  can keep the link up while the app restarts, so the controller keeps its session, and a
  restarted app counting from 1 would be refused as replays.
- `CONFIG …` commands are signed like every other command.

### 5.3 Results

`OK OPEN`, `OK CLOSE`, `OK SIREN ON`, `OK HOLD 10`, `OK CONFIG AUTOCLOSE 20`, `OK PING`,
`ERR auth`, `ERR replay`, `ERR busy`, `ERR disabled` (CLOSE with auto-close off, relay 4), `ERR bad command`,
`ERR range` (e.g. `CONFIG AUTOCLOSE 3`); with a single input (§4.6) also `ERR gate moving`,
`ERR gate fault`, and OK answers with a reason when no pulse was sent, e.g.
`OK OPEN (already open, no pulse)`.

---

## 6. Bluetooth LE (`BleLink`, NimBLE-Arduino)

- **Device name** `ResiPark-Gate`. Advertising carries the service UUID; the app filters by it.
- **Security:** LE Secure Connections, bonding, MITM, IO capability *display only*, static passkey
  from `secrets.h`. The `command` characteristic has `WRITE_ENC | WRITE_AUTHEN`: the stack refuses
  writes from an unpaired or unencrypted link before the firmware even sees them. Up to 3 bonds
  are kept, and the oldest is dropped when a fourth phone pairs.
- **Connections:** 1. On disconnect, advertising restarts immediately (`advertiseOnDisconnect(true)`:
  off by default in NimBLE 2.x). Connection interval 30–50 ms.
  Supervision timeout 4 s, so a phone that walks away is detected quickly.
- **MTU:** asks for 185, so a `state` notification (~170 bytes) fits in one packet. If the phone
  gives less, the JSON drops `relays` and `uptime` to fit.

| Characteristic | Properties | Content |
|---|---|---|
| `state` | READ, NOTIFY | JSON (§7) |
| `command` | WRITE (encrypted, authenticated) | signed command |
| `result` | NOTIFY | `OK …` / `ERR …` |
| `info` | READ | `{"fw":"0.1.0","board":"devkit-v1","nonce":"…","pulse_ms":500,"siren_max_s":60,"reed":"NO","autoclose":20}` |

- **Clearing bonds:** BOOT (GPIO 0) held 10 s, checked in `loop()`, or the serial `UNPAIR`. It
  clears NimBLE's bond store and restarts advertising.

---

## 7. State reporting

```json
{"gate":"open","closed":0,"open":1,"siren":0,"relays":[0,0,0,0],
 "autoclose":20,"autoclose_in":14,"close_failed":0,"input":"separate","uptime":1234,"seq":57}
```

- `input`: `"single"` or `"separate"` (§4.6); also in `info`. Missing before firmware 0.2.0.
- `seq` goes up by 1 per notification, so the app can spot missed ones.
- **Published:** on any change of gate, siren, relays, auto-close state or `close_failed`; every
  1 s while COUNTING; otherwise every 5 s. The 5-second notification doubles as the heartbeat the
  app uses to detect "offline".
- The same line is printed to serial (`STATE {...}`), so the bench log shows exactly what the phone
  sees.

---

## 8. Settings (NVS)

| Key | Type | Default | Set by |
|---|---|---|---|
| `autoclose_s` | u16 | 20 (`DEFAULT_AUTOCLOSE_S`; 0 = off) | `CONFIG AUTOCLOSE` |
| `single_input` | bool | false | `CONFIG INPUT SINGLE` / `SEPARATE` |
| `boot_count` | u32 | 0 | incremented at boot (diagnostics, in `info`) |

Fixed things stay in `gate_config.h` and `secrets.h` and change only by re-flashing: pins, reed level, pulse lengths,
the 60 s siren limit, the close timeout, the passkey and the secret. NVS is written only when a
value actually changes.

---

## 9. Boot sequence

1. Write the *off* level to all four relay pins, then set them as outputs. No click.
2. Serial at 115200. Print the version, pin map, reed mode and reset reason.
3. Load settings from NVS.
4. Reeds: `INPUT_PULLUP`; read and debounce for 60 ms to get a real starting state.
5. Auto-close: load the delay; nothing is armed, so a gate found OPEN is left alone.
6. BLE: init NimBLE, security, service, generate the nonce, start advertising (restarted on every
   disconnect, and by a 5 s self-check if it ever stops). A new nonce on every connection.
7. Start the watchdog. Enter `loop()`.

---

## 10. Safety invariants (tested)

| # | Invariant | Where enforced | Test |
|---|---|---|---|
| S1 | All relays off after reset | boot step 1 | bench: power-cycle with a relay LED |
| S2 | OPEN and CLOSE never energised together | `Dispatcher` + `PulseOutput` | unit |
| S3 | No relay stays on longer than its pulse or limit | `PulseOutput`, `SirenLogic` | unit |
| S4 | No OPEN without an authenticated command (or USB serial) | `CommandAuth`, BLE security | unit + bench with nRF Connect |
| S5 | A replayed command is rejected | counter + nonce | unit |
| S6 | CLOSE only while auto-close is on, and the countdown only for openings by the app | `Dispatcher`, `AutoClose` | unit |
| S7 | Losing the phone changes nothing at the gate, except a running countdown finishing | no link-loss handlers act on relays | unit + bench |
| S8 | A hung loop resets the board, and S1 applies | watchdog | bench (debug command `HANG`, debug builds only) |

---

## 11. Build and test

```
esp32-gate-driver/
  platformio.ini            envs: esp32dev (firmware), native (unit tests)
  src/gate_config.h         pins, timings, BLE UUIDs
  src/secrets.example.h     template; real secrets.h is made by tools/gen_secret.py
  src/main.cpp
  src/core/…                pure logic
  src/hw/…                  adapters
  test/test_command/…       Unity tests, one folder per core module
  tools/gen_secret.py       prints a new secrets.h (random PIN + 32-byte secret)
```

- `pio run -e esp32dev -t upload --upload-port /dev/cu.usbserial-0001` builds and flashes.
- `pio device monitor -b 115200` opens the serial console.
- `pio test -e native` runs the core tests on the Mac, no board needed.
- Library: `h2zero/NimBLE-Arduino` 2.x, pinned in `platformio.ini`. JSON is built by hand with
  `snprintf`, so there's no JSON library.
- Measured for 0.1.0: flash 615 KB of the 1.25 MB app partition (47%), static RAM 36 KB of 320 KB.

---

## 12. App side (ResiPark), for completeness

```
GateController ──uses──► GateDevice (interface, exists)
                              └── BleGateDevice    (the only device; the demo DummyGate was removed,
                                                    a SimulatedGate remains as a test double)
                                      ├── BleGateClient   Android BluetoothGatt wrapper:
                                      │                   scan by service UUID, connect, bond,
                                      │                   MTU, subscribe state/result, write queue
                                      ├── CommandSigner   counter + HMAC (javax.crypto.Mac), nonce from info
                                      └── StateParser     JSON → closed/open switches, autoclose_in, close_failed
```

- **`BleGateDevice`** maps `state` to the existing `GateDevice` fields (`closedSwitch`,
  `openSwitch`, `motion`, `position`). `send(OPEN)` calls the signer, then the client.
- **Connection health:** the controller sends `state` at least every 5 s, so the app needs no `PING`.
  No `state` for 15 s → offline; offline for 10 s more → "Gate controller offline" alert. Reconnect
  with back-off: 1, 2, 5, 10 s, then every 10 s.
- **☰ → Gate controller…:**
  - scan list with RSSI, passkey entry by the system pairing dialog, secret entry by typing
    (empty = the built-in development secret);
  - "Close the gate after N s" (5–300, default 20); no on/off choice.
- **Countdown and hold:** the panel shows "Closes in N s" from `autoclose_in`. While a plate is in
  view during a countdown, the app sends `HOLD <close delay>` (e.g. `HOLD 20`), at most every 3 s.
- The app's own logic (`GateController`, access list, plate decisions) sees only a `GateDevice`.
  It raises "Not opened" for an Open while offline, logs the board's `ERR …` refusals, and has an
  "Every car allowed" switch (exit camera).

---

## 13. Build order

1. **Core + tests** (no board needed): parser, auth, pulse, reeds, auto-close, siren, state JSON.
2. **Serial-only firmware:** relays, reeds, LED, serial console. Bench-test with the LED and a magnet.
3. **BLE:** service, security, signed commands. Test with nRF Connect, then with the app.
4. **App:** `BleGateDevice`, pairing screen, settings, offline alert.
5. **Installation:** wire to the gate operator after the REQ-047 §9 bench checklist passes.
