#pragma once
// Board wiring and fixed behaviour (REQ-047, DESIGN.md). Secrets are in secrets.h.
#include <stdint.h>

#define GATE_FW_VERSION "0.2.0"
#define GATE_BOARD "devkit-v1"
#define GATE_DEVICE_NAME "ResiPark-Gate"

// ---- Pins (ESP32 DevKit V1, 30 pins; see README "Board pinout") ----
constexpr int PIN_RELAY_OPEN = 26;   // relay 1
constexpr int PIN_RELAY_SIREN = 27;  // relay 2
constexpr int PIN_RELAY_CLOSE = 25;  // relay 3: CLOSE, or the only input in single-input mode
constexpr int PIN_RELAY_SPARE = 33;  // relay 4, reserved, always off
constexpr int PIN_REED_CLOSED = 18;
constexpr int PIN_REED_OPEN = 19;
constexpr int PIN_STATUS_LED = 2;    // on-board blue LED
constexpr int PIN_BOOT_BUTTON = 0;   // hold 10 s to forget all paired phones

// Relay modules with the jumper on High trigger (or high-trigger-only modules) switch on with a HIGH input.
// Set to false for low-trigger modules (jumper on Low).
constexpr bool RELAY_ACTIVE_LEVEL = true;  // true = HIGH, false = LOW
// NO reed switches between the pin and GND (internal pull-up): LOW = magnet present.
// For NC switches set this to true.
constexpr bool REED_ACTIVE_LEVEL = false;
#define REED_MODE_NAME "NO"

// ---- Timing ----
constexpr uint32_t OPEN_PULSE_MS = 500;
constexpr uint32_t CLOSE_PULSE_MS = 500;
constexpr uint32_t PULSE_MIN_GAP_MS = 1000;
constexpr uint32_t SIREN_MAX_MS = 60000;
constexpr uint32_t REED_DEBOUNCE_MS = 50;
// Gate travel time + 10 s: after a CLOSE pulse, "closed" must be seen within this.
constexpr uint32_t CLOSE_TIMEOUT_MS = 30000;
// Single-input mode (CONFIG INPUT SINGLE, DESIGN.md §4.6): one step-by-step gate input on relay 3.
// After an opening pulse, a gate still seen closed this long counts as starting: no second pulse.
constexpr uint32_t STEP_OPEN_GUARD_MS = 10000;
// Closing: a round is up to STEP_CLOSE_PULSES pulses, STEP_CLOSE_WAIT_MS apart, until the closed
// reed is seen; a failed round is repeated after STEP_ROUND_GAP_MS, up to STEP_CLOSE_ROUNDS rounds.
constexpr uint8_t STEP_CLOSE_PULSES = 3;
constexpr uint32_t STEP_CLOSE_WAIT_MS = 30000;
constexpr uint8_t STEP_CLOSE_ROUNDS = 5;
constexpr uint32_t STEP_ROUND_GAP_MS = 60000;
// Auto-close is on by default: the gate is closed this long after it's fully open. The app sets
// its own value; "CONFIG AUTOCLOSE OFF" over USB serial can still turn it off for the bench.
constexpr uint16_t DEFAULT_AUTOCLOSE_S = 20;
constexpr uint32_t UNPAIR_HOLD_MS = 10000;
constexpr uint32_t WATCHDOG_S = 5;

// ---- Bluetooth LE (shared with the ResiPark app: BleGateProtocol.kt) ----
#define GATE_SERVICE_UUID "0bc582c9-39d8-4056-a520-28880865caff"
#define GATE_STATE_UUID "4e62b17d-7a67-4612-8705-f132ed9c7397"
#define GATE_COMMAND_UUID "680967db-c21a-436d-b554-00ce198c9cf7"
#define GATE_RESULT_UUID "3121bfee-92f5-45dc-ac6a-dd7676abcd4a"
#define GATE_INFO_UUID "2a69d4d6-b9ac-447e-97c5-9d209e8732a5"
