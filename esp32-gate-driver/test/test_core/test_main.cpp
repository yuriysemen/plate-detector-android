// Unit tests for src/core, run on the host: pio test -e native
#include <string.h>
#include <stdio.h>
#include <unity.h>

#include "core/auth.h"
#include "core/autoclose.h"
#include "core/command.h"
#include "core/dispatcher.h"
#include "core/pulse.h"
#include "core/reeds.h"
#include "core/sha256.h"
#include "core/siren.h"
#include "core/state_json.h"

using namespace gate;

void setUp() {}
void tearDown() {}

static void hex(const uint8_t* b, size_t n, char* out) {
  for (size_t i = 0; i < n; i++) snprintf(out + 2 * i, 3, "%02x", b[i]);
}

// ---------- SHA-256 / HMAC ----------

static void test_sha256_abc() {
  Sha256 s;
  s.update("abc");
  uint8_t d[32];
  s.finish(d);
  char h[65];
  hex(d, 32, h);
  TEST_ASSERT_EQUAL_STRING("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", h);
}

static void test_sha256_long() {
  Sha256 s;
  s.update("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq");
  uint8_t d[32];
  s.finish(d);
  char h[65];
  hex(d, 32, h);
  TEST_ASSERT_EQUAL_STRING("248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1", h);
}

static void test_hmac_rfc4231_case2() {
  const char* parts[] = {"what do ya want ", "for nothing?"};
  uint8_t d[32];
  hmacSha256((const uint8_t*)"Jefe", 4, parts, 2, d);
  char h[65];
  hex(d, 32, h);
  TEST_ASSERT_EQUAL_STRING("5bdcc146bf60754e6a042426089575c75a003f089d2739839dec58b964ec3843", h);
}

// ---------- Command parser ----------

static void test_parse_commands() {
  TEST_ASSERT(parseCommand("OPEN").type == CmdType::Open);
  TEST_ASSERT(parseCommand("  open ").type == CmdType::Open);
  TEST_ASSERT(parseCommand("SIREN ON").type == CmdType::SirenOn);
  TEST_ASSERT(parseCommand("siren off").type == CmdType::SirenOff);
  Command h = parseCommand("HOLD 10");
  TEST_ASSERT(h.type == CmdType::Hold);
  TEST_ASSERT_EQUAL(10, h.arg);
  Command c = parseCommand("CONFIG AUTOCLOSE 20");
  TEST_ASSERT(c.type == CmdType::ConfigAutoClose);
  TEST_ASSERT_EQUAL(20, c.arg);
  Command off = parseCommand("config autoclose off");
  TEST_ASSERT(off.type == CmdType::ConfigAutoClose);
  TEST_ASSERT_EQUAL(0, off.arg);
}

static void test_parse_config_input() {
  Command s = parseCommand("config input single");
  TEST_ASSERT(s.type == CmdType::ConfigInput);
  TEST_ASSERT_EQUAL(1, s.arg);
  Command p = parseCommand("CONFIG INPUT SEPARATE");
  TEST_ASSERT(p.type == CmdType::ConfigInput);
  TEST_ASSERT_EQUAL(0, p.arg);
  char name[32];
  commandName(s, name, sizeof(name));
  TEST_ASSERT_EQUAL_STRING("CONFIG INPUT SINGLE", name);
}

static void test_parse_errors() {
  TEST_ASSERT(parseCommand("").error == CmdError::Unknown);
  TEST_ASSERT(parseCommand("OPEN NOW").error == CmdError::Unknown);
  TEST_ASSERT(parseCommand("HOLD").error == CmdError::Unknown);
  TEST_ASSERT(parseCommand("HOLD x").error == CmdError::Unknown);
  TEST_ASSERT(parseCommand("HOLD 0").error == CmdError::Range);
  TEST_ASSERT(parseCommand("HOLD 301").error == CmdError::Range);
  TEST_ASSERT(parseCommand("CONFIG AUTOCLOSE 3").error == CmdError::Range);
  TEST_ASSERT(parseCommand("CONFIG AUTOCLOSE 301").error == CmdError::Range);
  TEST_ASSERT(parseCommand("CONFIG AUTOCLOSE -5").error == CmdError::Unknown);
  TEST_ASSERT(parseCommand("SIREN LOUD").error == CmdError::Unknown);
  TEST_ASSERT(parseCommand("CONFIG INPUT DOUBLE").error == CmdError::Unknown);
}

// ---------- Auth ----------

static CommandAuth makeAuth() {
  CommandAuth a;
  uint8_t key[32];
  TEST_ASSERT_EQUAL(32, hexToBytes("00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff", key, 32));
  a.setSecret(key, 32);
  const uint8_t nonce[8] = {1, 2, 3, 4, 5, 6, 7, 8};
  a.setNonce(nonce);
  return a;
}

static void test_auth_reference_vector() {
  // Same value as Python: hmac.new(key, b"0102030405060708 1 OPEN", sha256).hexdigest()[:16]
  CommandAuth a = makeAuth();
  TEST_ASSERT_EQUAL_STRING("0102030405060708", a.nonce());
  char cmd[64];
  TEST_ASSERT(a.verify("1 OPEN 51f86f4d23173b48", cmd, sizeof(cmd)) == AuthResult::Ok);
  TEST_ASSERT_EQUAL_STRING("OPEN", cmd);
}

static void test_auth_rejects_replay_and_bad_mac() {
  CommandAuth a = makeAuth();
  char cmd[64], line[96], mac[17];
  a.mac16("5", "SIREN ON", mac);
  snprintf(line, sizeof(line), "5 SIREN ON %s", mac);
  TEST_ASSERT(a.verify(line, cmd, sizeof(cmd)) == AuthResult::Ok);
  TEST_ASSERT_EQUAL_STRING("SIREN ON", cmd);
  TEST_ASSERT(a.verify(line, cmd, sizeof(cmd)) == AuthResult::Replay);   // same counter
  TEST_ASSERT(a.verify("1 OPEN 51f86f4d23173b48", cmd, sizeof(cmd)) == AuthResult::Replay);  // lower
  TEST_ASSERT(a.verify("6 OPEN 51f86f4d23173b48", cmd, sizeof(cmd)) == AuthResult::BadMac);  // wrong mac
  TEST_ASSERT(a.verify("OPEN", cmd, sizeof(cmd)) == AuthResult::Malformed);
  TEST_ASSERT(a.verify("x OPEN 51f86f4d23173b48", cmd, sizeof(cmd)) == AuthResult::Malformed);
  TEST_ASSERT(a.verify("7 OPEN 51f86f4d23173b4", cmd, sizeof(cmd)) == AuthResult::Malformed);
}

static void test_auth_new_nonce_invalidates_old_commands() {
  CommandAuth a = makeAuth();
  const uint8_t other[8] = {9, 9, 9, 9, 9, 9, 9, 9};
  a.setNonce(other);
  char cmd[64];
  TEST_ASSERT(a.verify("1 OPEN 51f86f4d23173b48", cmd, sizeof(cmd)) == AuthResult::BadMac);
}

static void test_auth_without_secret_rejects() {
  CommandAuth a;
  char cmd[64];
  TEST_ASSERT(a.verify("1 OPEN 51f86f4d23173b48", cmd, sizeof(cmd)) != AuthResult::Ok);
}

// ---------- Pulse ----------

static void test_pulse_length_and_gap() {
  PulseOutput p(500, 1000);
  TEST_ASSERT(p.request(100) == PulseResult::Started);
  TEST_ASSERT(p.active());
  p.tick(599);
  TEST_ASSERT(p.active());
  p.tick(600);
  TEST_ASSERT_FALSE(p.active());
  TEST_ASSERT(p.request(900) == PulseResult::Busy);     // within 1 s of the last start
  TEST_ASSERT(p.request(1100) == PulseResult::Started);
  TEST_ASSERT(p.request(1200) == PulseResult::Busy);    // still pulsing
}

static void test_pulse_disabled() {
  PulseOutput p(500, 1000);
  p.setEnabled(false);
  TEST_ASSERT(p.request(0) == PulseResult::Disabled);
  TEST_ASSERT_FALSE(p.active());
}

static void test_pulse_wraparound() {
  PulseOutput p(500, 1000);
  uint32_t t = 0xFFFFFF00u;
  TEST_ASSERT(p.request(t) == PulseResult::Started);
  p.tick(t + 499);
  TEST_ASSERT(p.active());
  p.tick(t + 500);  // wrapped past 0
  TEST_ASSERT_FALSE(p.active());
}

// ---------- Reeds ----------

static const bool LOW_ = false, HIGH_ = true;

static void test_reeds_debounce_and_states() {
  ReedDecoder r(LOW_, 50);  // NO switches to GND: LOW = magnet present
  TEST_ASSERT_FALSE(r.update(0, LOW_, HIGH_));
  TEST_ASSERT_FALSE(r.update(49, LOW_, HIGH_));
  TEST_ASSERT(r.update(50, LOW_, HIGH_));  // first stable state is reported
  TEST_ASSERT(r.state() == GateState::Closed);
  // A 20 ms bounce is ignored.
  TEST_ASSERT_FALSE(r.update(100, HIGH_, HIGH_));
  TEST_ASSERT_FALSE(r.update(120, LOW_, HIGH_));
  TEST_ASSERT_FALSE(r.update(200, LOW_, HIGH_));
  TEST_ASSERT(r.state() == GateState::Closed);
  // Leaves closed → between.
  TEST_ASSERT_FALSE(r.update(300, HIGH_, HIGH_));
  TEST_ASSERT(r.update(350, HIGH_, HIGH_));
  TEST_ASSERT(r.state() == GateState::Between);
  // Reaches open.
  r.update(400, HIGH_, LOW_);
  TEST_ASSERT(r.update(450, HIGH_, LOW_));
  TEST_ASSERT(r.state() == GateState::Open);
  // Both active = fault.
  r.update(500, LOW_, LOW_);
  TEST_ASSERT(r.update(550, LOW_, LOW_));
  TEST_ASSERT(r.state() == GateState::Fault);
}

static void test_reeds_nc_mode() {
  ReedDecoder r(HIGH_, 50);  // NC switches: HIGH = magnet present
  r.update(0, LOW_, HIGH_);
  TEST_ASSERT(r.update(60, LOW_, HIGH_));
  TEST_ASSERT(r.state() == GateState::Open);
}

// ---------- Siren ----------

static void test_siren_cutoff() {
  SirenLogic s(60000);
  s.on(1000);
  s.tick(60999);
  TEST_ASSERT(s.isOn());
  s.tick(61000);
  TEST_ASSERT_FALSE(s.isOn());
  s.on(70000);
  s.off();
  TEST_ASSERT_FALSE(s.isOn());
}

// ---------- AutoClose ----------

static void test_autoclose_disabled_by_default() {
  AutoClose a(30000);
  a.onGate(GateState::Open, 0);
  TEST_ASSERT(a.state() == AutoCloseState::Disabled);
  TEST_ASSERT_FALSE(a.tick(1000000));
  TEST_ASSERT_EQUAL(-1, a.secondsLeft(0));
}

static void test_autoclose_counts_and_fires() {
  AutoClose a(30000);
  a.setDelay(20, GateState::Closed, 0);
  TEST_ASSERT(a.state() == AutoCloseState::Idle);
  a.onOpenCommand(GateState::Closed, 500);  // the app opens it
  a.onGate(GateState::Between, 1000);
  TEST_ASSERT(a.state() == AutoCloseState::Idle);
  a.onGate(GateState::Open, 10000);
  TEST_ASSERT(a.state() == AutoCloseState::Counting);
  TEST_ASSERT_EQUAL(20, a.secondsLeft(10000));
  TEST_ASSERT_EQUAL(14, a.secondsLeft(16000));
  TEST_ASSERT_FALSE(a.tick(29999));
  TEST_ASSERT(a.tick(30000));
  a.onCloseIssued(GateState::Open, 30000);
  TEST_ASSERT(a.state() == AutoCloseState::Closing);
  a.onGate(GateState::Between, 31000);
  TEST_ASSERT(a.state() == AutoCloseState::Closing);
  a.onGate(GateState::Closed, 45000);
  TEST_ASSERT(a.state() == AutoCloseState::Idle);
  TEST_ASSERT_FALSE(a.closeFailed());
}

static void test_autoclose_open_and_hold_only_extend() {
  AutoClose a(30000);
  a.setDelay(20, GateState::Open, 0);
  TEST_ASSERT(a.state() == AutoCloseState::Idle);  // open, but not by the app: left alone
  a.onOpenCommand(GateState::Open, 0);  // the app opens it (again): ours now
  TEST_ASSERT(a.state() == AutoCloseState::Counting);
  a.onOpenCommand(GateState::Open, 15000);  // → 35 s
  TEST_ASSERT_EQUAL(20, a.secondsLeft(15000));
  a.hold(5, 16000);  // shorter than what's left: no change
  TEST_ASSERT_EQUAL(19, a.secondsLeft(16000));
  a.hold(60, 16000);  // → 76 s
  TEST_ASSERT_EQUAL(60, a.secondsLeft(16000));
  TEST_ASSERT_FALSE(a.tick(75999));
  TEST_ASSERT(a.tick(76000));
}

static void test_autoclose_cancelled_when_gate_leaves_open() {
  AutoClose a(30000);
  a.setDelay(20, GateState::Closed, 0);
  a.onOpenCommand(GateState::Closed, 0);
  a.onGate(GateState::Open, 0);
  a.onGate(GateState::Between, 5000);  // someone closed it with the remote
  TEST_ASSERT(a.state() == AutoCloseState::Idle);
  TEST_ASSERT_FALSE(a.tick(100000));
  a.onGate(GateState::Open, 100000);  // opened again → fresh countdown
  TEST_ASSERT_EQUAL(20, a.secondsLeft(100000));
}

static void test_autoclose_reversed_by_photocell_retries() {
  AutoClose a(30000);
  a.setDelay(20, GateState::Open, 0);
  a.onOpenCommand(GateState::Open, 0);
  TEST_ASSERT(a.tick(20000));
  a.onCloseIssued(GateState::Open, 20000);
  a.onGate(GateState::Between, 21000);
  a.onGate(GateState::Open, 25000);  // reversed
  TEST_ASSERT(a.state() == AutoCloseState::Counting);
  TEST_ASSERT_EQUAL(20, a.secondsLeft(25000));
}

static void test_autoclose_close_failed() {
  AutoClose a(30000);
  a.setDelay(20, GateState::Open, 0);
  a.onOpenCommand(GateState::Open, 0);
  TEST_ASSERT(a.tick(20000));
  a.onCloseIssued(GateState::Open, 20000);
  a.onGate(GateState::Between, 21000);  // stuck half-way
  TEST_ASSERT_FALSE(a.tick(49999));
  TEST_ASSERT(a.state() == AutoCloseState::Closing);
  TEST_ASSERT_FALSE(a.tick(50000));
  TEST_ASSERT(a.state() == AutoCloseState::Failed);
  TEST_ASSERT(a.closeFailed());
  TEST_ASSERT_FALSE(a.tick(60000));  // no retry by itself
  a.onGate(GateState::Closed, 70000);
  TEST_ASSERT(a.state() == AutoCloseState::Idle);
  TEST_ASSERT_FALSE(a.closeFailed());
}

static void test_autoclose_ignores_remote_openings() {
  AutoClose a(30000);
  a.setDelay(20, GateState::Closed, 0);
  a.onGate(GateState::Between, 1000);  // remote / control panel opens it
  a.onGate(GateState::Open, 9000);
  TEST_ASSERT(a.state() == AutoCloseState::Idle);
  TEST_ASSERT_FALSE(a.tick(100000));  // never closed by us
  a.onGate(GateState::Closed, 120000);  // closed by its own controls
  // The app's next opening is closed again.
  a.onOpenCommand(GateState::Closed, 130000);
  a.onGate(GateState::Open, 138000);
  TEST_ASSERT(a.state() == AutoCloseState::Counting);
  // ...but after it closes, a remote opening is not.
  TEST_ASSERT(a.tick(158000));
  a.onCloseIssued(GateState::Open, 158000);
  a.onGate(GateState::Closed, 170000);
  a.onGate(GateState::Open, 200000);
  TEST_ASSERT(a.state() == AutoCloseState::Idle);
}

static void test_autoclose_turn_off() {
  AutoClose a(30000);
  a.setDelay(20, GateState::Open, 0);
  a.setDelay(0, GateState::Open, 1000);
  TEST_ASSERT(a.state() == AutoCloseState::Disabled);
  TEST_ASSERT_FALSE(a.tick(100000));
}

// ---------- State JSON ----------

static void test_state_json() {
  StateView v;
  v.gate = "open";
  v.open = true;
  v.autoclose = 20;
  v.autocloseIn = 14;
  v.uptimeS = 1234;
  v.seq = 57;
  char buf[200];
  TEST_ASSERT(formatState(buf, sizeof(buf), v, false) > 0);
  TEST_ASSERT_EQUAL_STRING(
      "{\"gate\":\"open\",\"closed\":0,\"open\":1,\"siren\":0,\"relays\":[0,0,0,0],\"autoclose\":20,"
      "\"autoclose_in\":14,\"close_failed\":0,\"input\":\"separate\",\"uptime\":1234,\"seq\":57}",
      buf);
  v.singleInput = true;
  TEST_ASSERT(formatState(buf, sizeof(buf), v, true) > 0);
  TEST_ASSERT_NOT_NULL(strstr(buf, "\"input\":\"single\""));
  TEST_ASSERT(formatState(buf, sizeof(buf), v, true) > 0);
  TEST_ASSERT_NULL(strstr(buf, "relays"));
  TEST_ASSERT_EQUAL(-1, formatState(buf, 20, v, false));
}

static void test_state_publisher() {
  StatePublisher p;
  TEST_ASSERT(p.due(0, 1, false));
  p.published(0, 1);
  TEST_ASSERT_FALSE(p.due(4999, 1, false));
  TEST_ASSERT(p.due(5000, 1, false));
  TEST_ASSERT(p.due(100, 2, false));  // changed
  TEST_ASSERT(p.due(1000, 1, true));  // counting: every second
}

// ---------- Dispatcher ----------

struct FakeHooks : DispatchHooks {
  int saved = -1, unpairs = 0, publishes = 0, savedSingle = -1;
  void saveAutoClose(uint16_t s) override { saved = s; }
  void saveSingleInput(bool on) override { savedSingle = on; }
  void unpairAll() override { unpairs++; }
  void publishStateNow() override { publishes++; }
  void writeInfo(char* out, size_t n) override { snprintf(out, n, "{\"fw\":\"t\"}"); }
};

struct Rig {
  PulseOutput open{500, 1000};
  PulseOutput close{500, 1000};
  SirenLogic siren{60000};
  AutoClose ac{30000};
  FakeHooks hooks;
  Dispatcher d{open, close, siren, ac, hooks};
  char out[96];
  const char* run(const char* text, Source src = Source::Ble, GateState g = GateState::Closed, uint32_t now = 0) {
    d.apply(parseCommand(text), src, g, now, out, sizeof(out));
    return out;
  }
  Rig() { close.setEnabled(false); }
};

static void test_dispatch_open_and_busy() {
  Rig r;
  TEST_ASSERT_EQUAL_STRING("OK OPEN", r.run("OPEN"));
  TEST_ASSERT(r.open.active());
  TEST_ASSERT_EQUAL_STRING("ERR busy", r.run("OPEN", Source::Ble, GateState::Closed, 200));
}

static void test_dispatch_close_needs_mode() {
  Rig r;
  TEST_ASSERT_EQUAL_STRING("ERR disabled", r.run("CLOSE", Source::Ble, GateState::Open));
  TEST_ASSERT_FALSE(r.close.active());
  TEST_ASSERT_EQUAL_STRING("OK CONFIG AUTOCLOSE 20", r.run("CONFIG AUTOCLOSE 20", Source::Ble, GateState::Open));
  TEST_ASSERT_EQUAL(20, r.hooks.saved);
  TEST_ASSERT(r.ac.state() == AutoCloseState::Idle);  // open, but not by an OPEN command
  TEST_ASSERT_EQUAL_STRING("OK OPEN", r.run("OPEN", Source::Ble, GateState::Open, 0));
  TEST_ASSERT(r.ac.state() == AutoCloseState::Counting);
  r.open.tick(600);
  TEST_ASSERT_EQUAL_STRING("OK CLOSE", r.run("CLOSE", Source::Ble, GateState::Open, 2000));
  TEST_ASSERT(r.close.active());
  TEST_ASSERT(r.ac.state() == AutoCloseState::Closing);
}

static void test_dispatch_never_open_and_close_together() {
  Rig r;
  r.run("CONFIG AUTOCLOSE 20", Source::Ble, GateState::Open);
  TEST_ASSERT_EQUAL_STRING("OK OPEN", r.run("OPEN", Source::Ble, GateState::Open, 0));
  TEST_ASSERT_EQUAL_STRING("ERR busy", r.run("CLOSE", Source::Ble, GateState::Open, 100));
  TEST_ASSERT_FALSE(r.d.fireAutoClose(GateState::Open, 100));
  r.open.tick(600);
  TEST_ASSERT(r.d.fireAutoClose(GateState::Open, 600));
  TEST_ASSERT_EQUAL_STRING("ERR busy", r.run("OPEN", Source::Ble, GateState::Open, 700));
  TEST_ASSERT_FALSE(r.open.active() && r.close.active());
}

static void test_dispatch_autoclose_off_disables_close_relay() {
  Rig r;
  r.run("CONFIG AUTOCLOSE 20", Source::Ble, GateState::Open);
  r.run("CONFIG AUTOCLOSE OFF", Source::Ble, GateState::Open);
  TEST_ASSERT_EQUAL(0, r.hooks.saved);
  TEST_ASSERT_FALSE(r.close.enabled());
  TEST_ASSERT(r.ac.state() == AutoCloseState::Disabled);
}

static void test_dispatch_misc() {
  Rig r;
  TEST_ASSERT_EQUAL_STRING("OK SIREN ON", r.run("SIREN ON"));
  TEST_ASSERT(r.siren.isOn());
  TEST_ASSERT_EQUAL_STRING("OK SIREN OFF", r.run("SIREN OFF"));
  TEST_ASSERT_FALSE(r.siren.isOn());
  TEST_ASSERT_EQUAL_STRING("OK PING", r.run("PING"));
  TEST_ASSERT_EQUAL_STRING("OK STATE", r.run("STATE"));
  TEST_ASSERT_EQUAL(1, r.hooks.publishes);
  TEST_ASSERT_EQUAL_STRING("OK HOLD 10", r.run("HOLD 10"));
  TEST_ASSERT_EQUAL_STRING("ERR range", r.run("HOLD 0"));
  TEST_ASSERT_EQUAL_STRING("ERR bad command", r.run("JUMP"));
  TEST_ASSERT_EQUAL_STRING("{\"fw\":\"t\"}", r.run("INFO"));
}

static void test_dispatch_unpair_serial_only() {
  Rig r;
  TEST_ASSERT_EQUAL_STRING("ERR serial only", r.run("UNPAIR", Source::Ble));
  TEST_ASSERT_EQUAL(0, r.hooks.unpairs);
  TEST_ASSERT_EQUAL_STRING("OK UNPAIR", r.run("UNPAIR", Source::Serial));
  TEST_ASSERT_EQUAL(1, r.hooks.unpairs);
}

// ---------- Single-button gate input (DESIGN.md §4.6) ----------

static StepRetry testStep() {
  StepRetry s;
  s.pulses = 3;
  s.waitMs = 30000;
  s.rounds = 2;
  s.roundGapMs = 60000;
  return s;
}

static void test_single_close_retries_by_rounds_then_fails() {
  AutoClose a(30000, testStep());
  a.setSingleInput(true);
  a.setDelay(20, GateState::Open, 0);
  a.onOpenCommand(GateState::Open, 0);
  TEST_ASSERT(a.tick(20000));
  a.onCloseIssued(GateState::Open, 20000);  // round 1, pulse 1
  TEST_ASSERT(a.state() == AutoCloseState::Closing);
  TEST_ASSERT_EQUAL(1, a.closeRound());
  TEST_ASSERT_EQUAL(1, a.closePulses());
  a.onGate(GateState::Between, 21000);  // moving: no effect while closing
  a.onGate(GateState::Open, 25000);     // reversed: still the same round, no fresh countdown
  TEST_ASSERT(a.state() == AutoCloseState::Closing);
  TEST_ASSERT_FALSE(a.tick(49999));
  TEST_ASSERT(a.tick(50000));  // 30 s later, not closed: pulse 2
  TEST_ASSERT(a.tick(50001));  // still due until it's really issued (relay busy)
  a.onCloseIssued(GateState::Open, 50001);
  TEST_ASSERT_EQUAL(2, a.closePulses());
  TEST_ASSERT(a.tick(80001));
  a.onCloseIssued(GateState::Open, 80001);  // pulse 3
  TEST_ASSERT_EQUAL(3, a.closePulses());
  TEST_ASSERT_FALSE(a.tick(110001));  // round 1 failed: 60 s pause
  TEST_ASSERT(a.state() == AutoCloseState::Closing);
  TEST_ASSERT_FALSE(a.tick(170000));
  TEST_ASSERT(a.tick(170001));  // round 2, pulse 1
  a.onCloseIssued(GateState::Open, 170001);
  TEST_ASSERT_EQUAL(2, a.closeRound());
  TEST_ASSERT_EQUAL(1, a.closePulses());
  TEST_ASSERT(a.tick(200001));
  a.onCloseIssued(GateState::Open, 200001);
  TEST_ASSERT(a.tick(230001));
  a.onCloseIssued(GateState::Open, 230001);
  TEST_ASSERT_FALSE(a.tick(260001));  // last round failed
  TEST_ASSERT(a.state() == AutoCloseState::Failed);
  TEST_ASSERT(a.closeFailed());
  TEST_ASSERT_FALSE(a.tick(1000000));  // no more pulses
  a.onGate(GateState::Closed, 1000000);
  TEST_ASSERT(a.state() == AutoCloseState::Idle);
  TEST_ASSERT_FALSE(a.closeFailed());
}

static void test_single_close_ends_when_closed() {
  AutoClose a(30000, testStep());
  a.setSingleInput(true);
  a.setDelay(20, GateState::Open, 0);
  a.onOpenCommand(GateState::Open, 0);
  TEST_ASSERT(a.tick(20000));
  a.onCloseIssued(GateState::Open, 20000);
  a.onGate(GateState::Between, 21000);
  a.onGate(GateState::Closed, 38000);
  TEST_ASSERT(a.state() == AutoCloseState::Idle);
  TEST_ASSERT_FALSE(a.tick(100000));
}

struct SingleRig : Rig {
  SingleRig() { d.setSingleInput(true); }
};

static void test_single_open_pulses_d25_only_when_closed() {
  SingleRig r;
  TEST_ASSERT_FALSE(r.open.enabled());  // relay 1 never used
  TEST_ASSERT(r.close.enabled());       // relay 3 opens, even with auto-close off
  TEST_ASSERT_EQUAL_STRING("OK OPEN", r.run("OPEN", Source::Ble, GateState::Closed, 0));
  TEST_ASSERT(r.close.active());
  TEST_ASSERT_FALSE(r.open.active());
  r.close.tick(600);
  // Still seen closed 2 s later (motor starting): no second pulse, it would stop the gate.
  TEST_ASSERT_EQUAL_STRING("OK OPEN (opening, no pulse)", r.run("OPEN", Source::Ble, GateState::Closed, 2000));
  TEST_ASSERT_FALSE(r.close.active());
  TEST_ASSERT_EQUAL_STRING("OK OPEN (moving or stopped, no pulse)",
                           r.run("OPEN", Source::Ble, GateState::Between, 4000));
  TEST_ASSERT_EQUAL_STRING("OK OPEN (already open, no pulse)", r.run("OPEN", Source::Ble, GateState::Open, 20000));
  TEST_ASSERT_FALSE(r.close.active());
  TEST_ASSERT_EQUAL_STRING("ERR gate fault", r.run("OPEN", Source::Ble, GateState::Fault, 21000));
  // Closed and the guard is over (the gate never moved): pulse again.
  TEST_ASSERT_EQUAL_STRING("OK OPEN", r.run("OPEN", Source::Ble, GateState::Closed, 30000));
  TEST_ASSERT(r.close.active());
}

static void test_single_autoclose_full_cycle() {
  SingleRig r;
  r.run("CONFIG AUTOCLOSE 20", Source::Ble, GateState::Closed, 0);
  TEST_ASSERT_EQUAL_STRING("OK OPEN", r.run("OPEN", Source::Ble, GateState::Closed, 0));
  r.close.tick(600);
  r.ac.onGate(GateState::Between, 1000);
  r.ac.onGate(GateState::Open, 15000);
  TEST_ASSERT(r.ac.state() == AutoCloseState::Counting);
  // A plate read while open: no pulse, the countdown restarts.
  r.run("OPEN", Source::Ble, GateState::Open, 25000);
  TEST_ASSERT_EQUAL(20, r.ac.secondsLeft(25000));
  TEST_ASSERT(r.ac.tick(45000));
  TEST_ASSERT(r.d.fireAutoClose(GateState::Open, 45000));  // the close pulse, on D25
  TEST_ASSERT(r.close.active());
  r.close.tick(45600);
  // While it closes, a plate read sends nothing (the gate is between the ends).
  TEST_ASSERT_EQUAL_STRING("OK OPEN (moving or stopped, no pulse)",
                           r.run("OPEN", Source::Ble, GateState::Between, 50000));
  TEST_ASSERT_FALSE(r.close.active());
  TEST_ASSERT_EQUAL_STRING("OK CLOSE (closing, no pulse)", r.run("CLOSE", Source::Ble, GateState::Between, 51000));
  r.ac.onGate(GateState::Closed, 60000);
  TEST_ASSERT(r.ac.state() == AutoCloseState::Idle);
  // Closed again: the next car opens it.
  TEST_ASSERT_EQUAL_STRING("OK OPEN", r.run("OPEN", Source::Ble, GateState::Closed, 61000));
}

static void test_single_never_close_pulse_on_closed_gate() {
  SingleRig r;
  r.run("CONFIG AUTOCLOSE 20", Source::Ble, GateState::Open, 0);
  r.run("OPEN", Source::Ble, GateState::Open, 0);
  TEST_ASSERT(r.ac.tick(20000));
  // Closed by the remote in the very same pass: a pulse now would open it again.
  TEST_ASSERT_FALSE(r.d.fireAutoClose(GateState::Closed, 20000));
  TEST_ASSERT_FALSE(r.close.active());
  TEST_ASSERT(r.ac.state() == AutoCloseState::Idle);
  TEST_ASSERT_EQUAL_STRING("OK CLOSE (already closed, no pulse)", r.run("CLOSE", Source::Ble, GateState::Closed, 21000));
  TEST_ASSERT_EQUAL_STRING("ERR gate moving", r.run("CLOSE", Source::Ble, GateState::Between, 22000));
  TEST_ASSERT_FALSE(r.close.active());
}

static void test_single_config_input_switches_and_saves() {
  Rig r;
  TEST_ASSERT_EQUAL_STRING("OK CONFIG INPUT SINGLE", r.run("CONFIG INPUT SINGLE"));
  TEST_ASSERT_EQUAL(1, r.hooks.savedSingle);
  TEST_ASSERT(r.d.singleInput());
  TEST_ASSERT(r.ac.singleInput());
  TEST_ASSERT(r.close.enabled());
  r.run("CONFIG AUTOCLOSE OFF");
  TEST_ASSERT(r.close.enabled());  // still needed to open
  TEST_ASSERT_EQUAL_STRING("OK CONFIG INPUT SEPARATE", r.run("CONFIG INPUT SEPARATE"));
  TEST_ASSERT_EQUAL(0, r.hooks.savedSingle);
  TEST_ASSERT(r.open.enabled());
  TEST_ASSERT_FALSE(r.close.enabled());  // auto-close is off
  TEST_ASSERT_EQUAL_STRING("OK OPEN", r.run("OPEN", Source::Ble, GateState::Closed, 0));
  TEST_ASSERT(r.open.active());  // relay 1 again
}

int main(int, char**) {
  UNITY_BEGIN();
  RUN_TEST(test_sha256_abc);
  RUN_TEST(test_sha256_long);
  RUN_TEST(test_hmac_rfc4231_case2);
  RUN_TEST(test_parse_commands);
  RUN_TEST(test_parse_errors);
  RUN_TEST(test_parse_config_input);
  RUN_TEST(test_auth_reference_vector);
  RUN_TEST(test_auth_rejects_replay_and_bad_mac);
  RUN_TEST(test_auth_new_nonce_invalidates_old_commands);
  RUN_TEST(test_auth_without_secret_rejects);
  RUN_TEST(test_pulse_length_and_gap);
  RUN_TEST(test_pulse_disabled);
  RUN_TEST(test_pulse_wraparound);
  RUN_TEST(test_reeds_debounce_and_states);
  RUN_TEST(test_reeds_nc_mode);
  RUN_TEST(test_siren_cutoff);
  RUN_TEST(test_autoclose_disabled_by_default);
  RUN_TEST(test_autoclose_counts_and_fires);
  RUN_TEST(test_autoclose_open_and_hold_only_extend);
  RUN_TEST(test_autoclose_cancelled_when_gate_leaves_open);
  RUN_TEST(test_autoclose_reversed_by_photocell_retries);
  RUN_TEST(test_autoclose_close_failed);
  RUN_TEST(test_autoclose_ignores_remote_openings);
  RUN_TEST(test_autoclose_turn_off);
  RUN_TEST(test_state_json);
  RUN_TEST(test_state_publisher);
  RUN_TEST(test_dispatch_open_and_busy);
  RUN_TEST(test_dispatch_close_needs_mode);
  RUN_TEST(test_dispatch_never_open_and_close_together);
  RUN_TEST(test_dispatch_autoclose_off_disables_close_relay);
  RUN_TEST(test_dispatch_misc);
  RUN_TEST(test_dispatch_unpair_serial_only);
  RUN_TEST(test_single_close_retries_by_rounds_then_fails);
  RUN_TEST(test_single_close_ends_when_closed);
  RUN_TEST(test_single_open_pulses_d25_only_when_closed);
  RUN_TEST(test_single_autoclose_full_cycle);
  RUN_TEST(test_single_never_close_pulse_on_closed_gate);
  RUN_TEST(test_single_config_input_switches_and_saves);
  return UNITY_END();
}
