# esp32-gate-driver

Firmware for the **ResiPark gate controller**: an ESP32 board with a relay module, mounted next to
the gate operator's controller. ResiPark (`../android-resident-park-app/`) talks to it over
Bluetooth LE to open the gate, and reads the gate's state from two reed switches.

Specification: [REQ-047](../requirements/REQ-047-draft-esp32-gate-driver.md). Firmware design:
[DESIGN.md](DESIGN.md). **Status:** firmware 0.1.0 is written and unit-tested, and has been flashed
and tested over USB serial on an ESP32 DevKit V1. The Bluetooth link to the phone (pairing, signed
commands, reed inputs, reconnect) was tested with ResiPark on 2026-12-22. Relays, real reed switches
and the gate installation haven't been tested yet.

## What it does

- **Relay 1 = OPEN**: a 0.5 s pulse, like pressing the gate's button. The gate's remote and
  control panel keep working.
- **Relay 3 = CLOSE (auto-close, always on):** closes the gate N s (default 20, set on the phone)
  after it's fully open, **only if the app opened it**; a remote or control-panel opening is left
  alone. The countdown runs on the ESP32. If the gate closes by itself, leave relay 3 unwired.
- **Relay 2 = siren**, with a 60 s automatic cut-off. Relay 4 is reserved.
- **Two reed switches**: gate fully closed / fully open.
- **Bluetooth LE**, paired with a passkey and signed commands, so only your phone can open the gate.

## Power: 5 V in, the board makes 3.3 V

The ESP32 chip runs on 3.3 V, but the DevKit board has its own 3.3 V regulator. Feed the **board**
5 V:

| Where | Power source |
|---|---|
| Bench | The MacBook's USB cable only |
| At the gate | 24 V → fuse → XL4015 set to **5.0 V** → board **VIN/5V** pin and relay modules **VCC** |

- 5 V goes to **VIN/5V**, never to **3V3**.
- Never USB and the XL4015 at the same time.
- GPIO pins are **3.3 V only**: the gate's terminals touch only relay contacts, never the ESP32.
- Reed switches go between a GPIO and GND (internal pull-up); they need no power.

## Board pinout (ESP32 DevKit V1, 30 pins)

This is the 30-pin DOIT DevKit V1 clone: 2 rows of 15 pins. The 38-contact ESP32-WROOM-32 module
on it (from its datasheet) and Espressif's 38-pin DevKitC are different layouts. The 8 contacts
this board doesn't bring out are GPIO 6–11 (wired to the flash), GPIO 0 (the BOOT button) and one
GND.

Viewed **chip side up, USB socket at the bottom, antenna at the top**:

```
            ┌───────────────┐
            │   antenna     │
            │  ESP32 module │
            │               │
      EN  ● │               │ ● D23   call button (future)
      VP  ● │               │ ● D22
      VN  ● │               │ ● TX0
     D34  ● │               │ ● RX0
     D35  ● │               │ ● D21
     D32  ● │               │ ● D19   reed "open"
     D33  ● │  relay 4      │ ● D18   reed "closed"
     D25  ● │  relay 3 CLOSE│ ● D5
     D26  ● │  relay 1 OPEN │ ● TX2
     D27  ● │  relay 2 siren│ ● RX2
     D14  ● │               │ ● D4
     D12  ● │               │ ● D2    on-board blue LED
     D13  ● │               │ ● D15
     GND  ● │               │ ● GND
 ► VIN    ● │   [EN] [BOOT] │ ● 3V3   ◄ never 5 V here
            └────[ USB ]────┘
```

- **VIN:** left row, bottom pin, beside the USB socket. 5 V from the XL4015 goes here.
- **3V3:** right row, bottom pin. It is the regulator's 3.3 V **output**: never feed 5 V into it.
- On many clones the labels are printed on the **back**. Flipped over, left and right swap.
- **Check with a multimeter** while USB is plugged in. VIN to GND should read about 4.5–5 V (a diode
  sits between USB and VIN, so a little under 5 V is normal). 3V3 to GND should read about 3.3 V.
- The labels printed on your board are the final word: some clones differ from this drawing.

## Default wiring

| Function | ESP32 GPIO | Goes to |
|---|---|---|
| Relay 1: OPEN | 26 | relay IN1. Relay contacts COM/NO → gate OPEN/PP terminals, in parallel with its button |
| Relay 2: siren | 27 | relay IN2. Contacts switch the siren's + supply |
| Relay 3: CLOSE | 25 | relay IN3. Contacts → gate CLOSE terminals; only wired if the gate doesn't close by itself |
| Relay 4: reserved | 33 | relay IN4 (kept off) |
| Reed "closed" | 18 | reed → GND |
| Reed "open" | 19 | reed → GND |
| Status LED | 2 | on-board LED |
| 5 V / GND | VIN, GND | XL4015 output; relay VCC/GND (common ground) |

Relay modules: jumper on **Low** trigger.

## Datasheets and references

| Part | Document |
|---|---|
| ESP32-WROOM-32 module | [Espressif datasheet (PDF)](https://www.espressif.com/sites/default/files/documentation/esp32-wroom-32_datasheet_en.pdf); [all technical documents](https://www.espressif.com/en/support/documents/technical-documents/esp32-wroom) |
| ESP32-WROOM-32U (external antenna, if range is short) | [Espressif datasheet (PDF)](https://www.espressif.com/sites/default/files/documentation/esp32-wroom-32d_esp32-wroom-32u_datasheet_en.pdf) |
| CH340 USB-serial chip (CH340 boards) | [WCH CH340 datasheet (PDF, mirror)](https://cdn.sparkfun.com/datasheets/Dev/Arduino/Other/CH340DS1.PDF); macOS driver, only if no port appears: [WCH ch34xser_macos](https://github.com/WCHSoftGroup/ch34xser_macos) |
| CP2102 USB-serial chip | [Silicon Labs datasheet (PDF)](https://silabs.com/Support%20Documents/TechnicalDocs/CP2102-9.pdf) |
| Board power options (USB / 5V pin / 3V3 pin, only one at a time) | [Espressif ESP32-DevKitC user guide → Power Supply Options](https://docs.espressif.com/projects/esp-dev-kits/en/latest/esp32/esp32-devkitc/user_guide.html), [schematic (PDF)](https://dl.espressif.com/dl/schematics/esp32_devkitc_v4_sch.pdf) |
| 30-pin DevKit board pinout | [Last Minute Engineers](https://lastminuteengineers.com/esp32-pinout-reference/), [Mischianti (high-res)](https://mischianti.org/doit-esp32-devkit-v1-high-resolution-pinout-and-specs/) |

The 30-pin DevKit is a clone board with no official datasheet. Check the pin labels printed on
your board against the pinout before wiring.

## Build and flash

You need [PlatformIO Core](https://docs.platformio.org/en/latest/core/installation/index.html). One way
is to install it in its own Python environment:

```bash
python3 -m venv ~/.venvs/platformio && ~/.venvs/platformio/bin/pip install platformio
alias pio=~/.venvs/platformio/bin/pio
```

From this folder:

```bash
python3 tools/gen_secret.py > src/secrets.h   # once per board: PIN + shared secret (git-ignored)
pio test -e native                            # unit tests for src/core, on the Mac, no board needed
pio run -t upload --upload-port /dev/cu.usbserial-0001
pio device monitor -b 115200                  # serial console; type HELP
```

`src/secrets.h` holds the 6-digit **PIN** the phone asks for when pairing, and the **shared secret**
that you paste into ResiPark → ⋮ → Gate controller… → Shared secret. Keep a copy: re-flashing with a
new `secrets.h` means pairing the phone again and entering the new secret.

Without `src/secrets.h` the build uses `src/secrets_dev.h`: development PIN **191776** and a
development secret that ResiPark also has built in (leave the app's secret field empty). Both are
public in the repo, so **use your own `secrets.h` for an installed gate.** The boot log says which
one is in use (`Secrets: secrets.h` / `Secrets: secrets_dev.h`).

## Serial console

Plug the board into the Mac (USB is the only power source on the bench), open the monitor, and type:

| Command | Effect |
|---|---|
| `OPEN` | Relay 1 clicks for 0.5 s. Another `OPEN` within 1 s → `ERR busy` |
| `CLOSE` | Relay 3 pulse, only when auto-close is on (otherwise `ERR disabled`) |
| `SIREN ON` / `SIREN OFF` | Relay 2; turns itself off after 60 s |
| `CONFIG AUTOCLOSE 20` / `CONFIG AUTOCLOSE OFF` | Close delay 20 s / auto-close off (bench only; the app turns it back on); kept in flash, default 20 |
| `HOLD 30` | Make a running auto-close countdown at least 30 s |
| `STATE` / `INFO` | Print the state JSON / firmware info |
| `UNPAIR` | Forget all paired phones (also: hold BOOT for 10 s) |

Every state change prints a `STATE {...}` line: exactly what the phone receives.

## Bench test (before touching the gate)

1. Flash, open the monitor: the boot lines show the version, pin map and `reset: power-on`.
2. `OPEN`: relay 1's LED lights for half a second. Power-cycle: no relay clicks while booting.
3. Reed switches: wire one to GPIO 18 and GND, one to GPIO 19 and GND. Bring a magnet to each:
   `STATE` shows `closed`, `open`, `between` (no magnet) or `fault` (both).
4. Auto-close: `CONFIG AUTOCLOSE 20`, `OPEN`, then magnet on the "open" reed. After 20 s relay 3
   clicks once. Keep the magnet away from the "closed" reed for 30 s more: `close_failed` becomes 1.
   Magnet on the "open" reed without `OPEN` first (a remote opening): relay 3 stays quiet.
5. Phone: in ResiPark → ⋮ → Gate controller… → Find controllers nearby → tap ResiPark-Gate. Enter
   the PIN in the system pairing dialog, and the shared secret if you made your own `secrets.h`.
   The status turns to "Gate controller connected"; Open makes relay 1 click.
6. Range: put the board where it will be mounted and the phone where the camera will be. The scan
   list shows the signal: −80 dBm or stronger is fine. Weaker: use an ESP32-WROOM-32**U** with an
   external antenna.

## Installation at the gate

Only after the bench test passes. Wiring 230 V lighting or the gate's mains side is for an
electrician.

1. **Read the gate operator's manual first.** Find:
   - the OPEN (or PP / START / step-by-step) push-button terminals;
   - the 24 V accessory output and how much current it allows;
   - for auto-close by the app: a separate CLOSE input. If the operator only has one PP input,
     leave relay 3 unwired: the same pulse would open and close.
2. **Power off the gate operator** while wiring.
3. **24 V in:** gate 24 V AUX → 1–2 A fuse → XL4015 (set to **5.0 V** with a multimeter before
   connecting) → board **VIN** and relay **VCC**; common **GND**.
4. **Relay 1** COM/NO → the operator's OPEN terminals, in parallel with its own button. Nothing else
   from the gate touches the ESP32.
5. **Reed switches:** "closed" at the closed end, "open" at the open end, magnets on the moving
   leaf, within the switch's working gap at both ends. Wires to GPIO 18 / 19 and GND.
6. **Siren (optional):** relay 2 switches the siren's + supply (24 V straight, or 12 V from a second
   XL4015).
7. **Relay 3 (skip if the gate closes by itself):** COM/NO → the operator's CLOSE terminals. Check
   that the operator's **photocells are connected and stop/reverse a closing gate** before wiring it.
   Set the close delay in ResiPark → ⋮ → Gate controller….
8. Power on. In the app: Open → the gate opens; it closes after the delay (or by itself); the
   panel follows the reeds. Open with the gate's own remote → "Gate opened by remote or control
   panel" in the log, and no auto-close from the board.
9. Close the box: cable glands, the box away from direct rain, the antenna side not against metal.
