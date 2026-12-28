// ResiPark gate controller firmware (REQ-047, DESIGN.md).
#include <Arduino.h>
#include <esp_random.h>
#include <esp_system.h>
#include <esp_task_wdt.h>

#include "core/auth.h"
#include "core/autoclose.h"
#include "core/command.h"
#include "core/dispatcher.h"
#include "core/pulse.h"
#include "core/reeds.h"
#include "core/siren.h"
#include "core/state_json.h"
#include "gate_config.h"
#include "hw/ble_link.h"
#include "hw/relays.h"
#include "hw/serial_console.h"
#include "hw/settings_nvs.h"
#include "hw/status_led.h"

#if __has_include("secrets.h")
#include "secrets.h"
#define GATE_SECRETS_SOURCE "secrets.h"
#else
#include "secrets_dev.h"  // committed development PIN + secret
#define GATE_SECRETS_SOURCE "secrets_dev.h (development defaults)"
#endif

using namespace gate;

namespace {

enum Relay { kOpen = 0, kSiren = 1, kClose = 2, kSpare = 3 };
const int kRelayPins[4] = {PIN_RELAY_OPEN, PIN_RELAY_SIREN, PIN_RELAY_CLOSE, PIN_RELAY_SPARE};

RelayPins relays(kRelayPins, 4, RELAY_ACTIVE_LEVEL);
SettingsNvs settings;
StatusLed led(PIN_STATUS_LED);
SerialConsole console;
BleLink ble;

PulseOutput openPulse(OPEN_PULSE_MS, PULSE_MIN_GAP_MS);
PulseOutput closePulse(CLOSE_PULSE_MS, PULSE_MIN_GAP_MS);
SirenLogic siren(SIREN_MAX_MS);
AutoClose autoClose(CLOSE_TIMEOUT_MS, StepRetry{STEP_CLOSE_PULSES, STEP_CLOSE_WAIT_MS, STEP_CLOSE_ROUNDS,
                                               STEP_ROUND_GAP_MS});
ReedDecoder reeds(REED_ACTIVE_LEVEL, REED_DEBOUNCE_MS);
CommandAuth auth;
StatePublisher publisher;

uint32_t stateSeq = 0;
bool forcePublish = false;
uint32_t bootPressedSince = 0;
bool bootPressed = false;
uint32_t lastAdvCheckMs = 0;

void buildInfo(char* out, size_t len) {
  InfoView i;
  i.fw = GATE_FW_VERSION;
  i.board = GATE_BOARD;
  i.nonce = auth.nonce();
  i.pulseMs = OPEN_PULSE_MS;
  i.sirenMaxS = SIREN_MAX_MS / 1000;
  i.reed = REED_MODE_NAME;
  i.autoclose = autoClose.delaySeconds();
  i.singleInput = autoClose.singleInput();
  i.bootCount = settings.bootCount();
  formatInfo(out, len, i);
}

class Hooks : public DispatchHooks {
 public:
  void saveAutoClose(uint16_t s) override {
    settings.setAutoCloseS(s);
    char info[200];
    buildInfo(info, sizeof(info));
    ble.setInfo(info);
  }
  void saveSingleInput(bool on) override {
    settings.setSingleInput(on);
    Serial.printf("Gate input: %s\n", on ? "single (D25 = open/stop/close)" : "separate (D26 = open, D25 = close)");
    char info[200];
    buildInfo(info, sizeof(info));
    ble.setInfo(info);
  }
  void unpairAll() override {
    ble.unpairAll();
    Serial.println("All paired phones forgotten.");
  }
  void publishStateNow() override { forcePublish = true; }
  void writeInfo(char* out, size_t len) override { buildInfo(out, len); }
} hooks;

Dispatcher dispatcher(openPulse, closePulse, siren, autoClose, hooks, STEP_OPEN_GUARD_MS);

// Every connection is a new signing session: a fresh nonce, and the counter starts again. The app
// re-reads `info` and restarts its counter on every connect, so keeping the old session would
// refuse its first commands as replays (seen as "ERR replay" after a Bluetooth off/on).
void newSession() {
  uint8_t nonce[8];
  esp_fill_random(nonce, sizeof(nonce));
  auth.setNonce(nonce);
  char info[200];
  buildInfo(info, sizeof(info));
  ble.setInfo(info);
}

void printHelp() {
  Serial.println(
      "Commands: OPEN | CLOSE | SIREN ON | SIREN OFF | HOLD <s> | CONFIG AUTOCLOSE <5-300>|OFF |\n"
      "          CONFIG INPUT SINGLE|SEPARATE | STATE | INFO | PING | UNPAIR | HELP");
}

void handleLine(const char* text, Source src) {
  char cmdText[64];
  const char* toParse = text;
  if (src == Source::Ble) {
    AuthResult r = auth.verify(text, cmdText, sizeof(cmdText));
    if (r != AuthResult::Ok) {
      const char* why = r == AuthResult::Replay ? "ERR replay" : "ERR auth";
      ble.notifyResult(why);
      Serial.printf("BLE rejected (%s): %s\n", why, text);
      led.flashRejected(millis());
      return;
    }
    toParse = cmdText;
  }
  Command cmd = parseCommand(toParse);
  char out[200];
  dispatcher.apply(cmd, src, reeds.state(), millis(), out, sizeof(out));
  if (src == Source::Ble) {
    ble.notifyResult(out);
    Serial.printf("BLE %s -> %s\n", toParse, out);
  } else {
    Serial.println(out);
    if (cmd.type == CmdType::Help) printHelp();
  }
}

uint32_t stateSignature() {
  uint32_t s = (uint32_t)reeds.state();
  s |= (uint32_t)siren.isOn() << 3;
  for (int i = 0; i < 4; i++) s |= (uint32_t)relays.get(i) << (4 + i);
  s |= (uint32_t)autoClose.state() << 8;
  s |= (uint32_t)autoClose.closeFailed() << 11;
  s |= (uint32_t)autoClose.delaySeconds() << 12;
  s |= (uint32_t)autoClose.singleInput() << 24;
  return s;
}

void publishIfDue(uint32_t now) {
  uint32_t sig = stateSignature();
  bool counting = autoClose.state() == AutoCloseState::Counting;
  if (!forcePublish && !publisher.due(now, sig, counting)) return;
  forcePublish = false;
  publisher.published(now, sig);

  StateView v;
  v.gate = gateStateName(reeds.state());
  v.closed = reeds.closedActive();
  v.open = reeds.openActive();
  v.siren = siren.isOn();
  for (int i = 0; i < 4; i++) v.relays[i] = relays.get(i);
  v.autoclose = autoClose.delaySeconds();
  v.autocloseIn = autoClose.secondsLeft(now);
  v.closeFailed = autoClose.closeFailed();
  v.singleInput = autoClose.singleInput();
  v.uptimeS = now / 1000;
  v.seq = ++stateSeq;

  char json[220];
  formatState(json, sizeof(json), v, false);
  Serial.printf("STATE %s\n", json);
  // A notification carries at most MTU - 3 bytes.
  if (strlen(json) > (size_t)(ble.mtu() - 3)) formatState(json, sizeof(json), v, true);
  ble.notifyState(json);
}

void checkBootButton(uint32_t now) {
  bool down = digitalRead(PIN_BOOT_BUTTON) == LOW;
  if (down && !bootPressed) {
    bootPressed = true;
    bootPressedSince = now;
  } else if (!down) {
    bootPressed = false;
  } else if (bootPressedSince != 0 && now - bootPressedSince >= UNPAIR_HOLD_MS) {
    hooks.unpairAll();
    bootPressedSince = 0;  // once per press
  }
}

const char* resetReason() {
  switch (esp_reset_reason()) {
    case ESP_RST_POWERON: return "power-on";
    case ESP_RST_SW: return "software";
    case ESP_RST_PANIC: return "panic";
    case ESP_RST_TASK_WDT:
    case ESP_RST_INT_WDT:
    case ESP_RST_WDT: return "watchdog";
    case ESP_RST_BROWNOUT: return "brownout";
    default: return "other";
  }
}

}  // namespace

void setup() {
  relays.begin();  // 1. all relays off, before anything else
  Serial.begin(115200);
  delay(50);
  Serial.printf("\nResiPark gate controller %s (%s), reset: %s\n", GATE_FW_VERSION, GATE_BOARD, resetReason());
  Serial.printf("Pins: OPEN=%d SIREN=%d CLOSE=%d SPARE=%d  reeds closed=%d open=%d (%s)  LED=%d\n",
                PIN_RELAY_OPEN, PIN_RELAY_SIREN, PIN_RELAY_CLOSE, PIN_RELAY_SPARE, PIN_REED_CLOSED,
                PIN_REED_OPEN, REED_MODE_NAME, PIN_STATUS_LED);

  settings.begin();
  led.begin();
  pinMode(PIN_BOOT_BUTTON, INPUT_PULLUP);
  pinMode(PIN_REED_CLOSED, INPUT_PULLUP);
  pinMode(PIN_REED_OPEN, INPUT_PULLUP);
  uint32_t t0 = millis();
  while (!reeds.initialised() || millis() - t0 < REED_DEBOUNCE_MS + 10) {
    reeds.update(millis(), digitalRead(PIN_REED_CLOSED), digitalRead(PIN_REED_OPEN));
    delay(2);
  }

  uint8_t secret[32];
  if (hexToBytes(GATE_SECRET_HEX, secret, sizeof(secret)) != 32) {
    Serial.println("WARNING: GATE_SECRET_HEX is not 64 hex chars; Bluetooth commands will be refused.");
  } else {
    auth.setSecret(secret, 32);
  }
  autoClose.setDelay(settings.autoCloseS(), reeds.state(), millis());
  dispatcher.setSingleInput(settings.singleInput());  // also enables relays 1 and 3 to match
  Serial.printf("Gate: %s  auto-close: %s  input: %s  boots: %lu\n", gateStateName(reeds.state()),
                autoClose.enabled() ? String(autoClose.delaySeconds()).c_str() : "off",
                settings.singleInput() ? "single (D25)" : "separate", (unsigned long)settings.bootCount());

  Serial.printf("Secrets: %s\n", GATE_SECRETS_SOURCE);
  ble.setConnectHandler(newSession);
  ble.begin(GATE_PASSKEY);
  newSession();
  Serial.println("Bluetooth advertising as " GATE_DEVICE_NAME ". Type HELP for commands.");

  esp_task_wdt_init(WATCHDOG_S, true);
  esp_task_wdt_add(nullptr);
}

void loop() {
  uint32_t now = millis();
  char line[100];

  if (console.poll(line, sizeof(line))) handleLine(line, Source::Serial);
  while (ble.pop(line, sizeof(line))) handleLine(line, Source::Ble);

  if (reeds.update(now, digitalRead(PIN_REED_CLOSED), digitalRead(PIN_REED_OPEN))) {
    autoClose.onGate(reeds.state(), now);
  }
  if (autoClose.tick(now) && dispatcher.fireAutoClose(reeds.state(), now)) {
    if (autoClose.singleInput()) {
      Serial.printf("Auto-close pulse on D25: round %u/%u, pulse %u/%u\n", autoClose.closeRound(),
                    STEP_CLOSE_ROUNDS, autoClose.closePulses(), STEP_CLOSE_PULSES);
    } else {
      Serial.println("Auto-close pulse on D25");
    }
  }

  openPulse.tick(now);
  closePulse.tick(now);
  siren.tick(now);
  relays.set(kOpen, openPulse.active());
  relays.set(kClose, closePulse.active());
  relays.set(kSiren, siren.isOn());
  relays.set(kSpare, false);

  publishIfDue(now);

  bool fault = reeds.state() == GateState::Fault || autoClose.closeFailed();
  led.setMode(fault ? StatusLed::Mode::Fault
                    : (ble.connected() && ble.encrypted() ? StatusLed::Mode::Connected : StatusLed::Mode::Advertising));
  led.tick(now);
  checkBootButton(now);

  // Never go silent: if nobody is connected and advertising stopped for any reason, restart it.
  if (now - lastAdvCheckMs >= 5000) {
    lastAdvCheckMs = now;
    if (ble.ensureAdvertising()) Serial.println("BLE advertising was off: restarted");
  }

  esp_task_wdt_reset();
  delay(1);  // let the idle task run
}
