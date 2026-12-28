#pragma once
#include <stdint.h>

#include "reeds.h"

namespace gate {

enum class AutoCloseState : uint8_t { Disabled, Idle, Counting, Closing, Failed };

// How closing is retried on a single-button ("step-by-step") gate input (DESIGN.md §4.6): a round
// is up to `pulses` pulses, `waitMs` apart, until the closed reed is seen; failed rounds are
// repeated after `roundGapMs`, up to `rounds` rounds; then close_failed.
struct StepRetry {
  uint8_t pulses = 3;
  uint32_t waitMs = 30000;
  uint8_t rounds = 5;
  uint32_t roundGapMs = 60000;
};

const char* autoCloseStateName(AutoCloseState s);

// "App closes the gate" mode (REQ-047 §4a, DESIGN.md §4.3). The countdown runs here,
// on the ESP32, so the gate still closes if the phone is gone. Only a gate the app opened (an
// OPEN command) is closed; one opened with its own remote or control panel is left alone.
class AutoClose {
 public:
  explicit AutoClose(uint32_t closeTimeoutMs, StepRetry step = StepRetry())
      : closeTimeoutMs_(closeTimeoutMs), step_(step) {}

  // Single-button gate input: one pulse is "next step" (open / stop / close / stop), so closing is
  // retried by rounds (StepRetry) and only the closed reed ends it; nothing else re-arms it.
  void setSingleInput(bool on) { single_ = on; }
  bool singleInput() const { return single_; }

  // seconds == 0 turns the mode off. `gate` is the current gate state.
  void setDelay(uint16_t seconds, GateState gate, uint32_t now);
  uint16_t delaySeconds() const { return delayS_; }
  bool enabled() const { return delayS_ > 0; }

  void onGate(GateState gate, uint32_t now);
  // An OPEN command: this opening is the app's, so it will be closed. Restarts a running countdown.
  void onOpenCommand(GateState gate, uint32_t now);
  void hold(uint16_t seconds, uint32_t now);  // makes the countdown at least this long

  // True when a CLOSE pulse is due; call onCloseIssued() once it really started.
  bool tick(uint32_t now);
  void onCloseIssued(GateState gate, uint32_t now);

  AutoCloseState state() const { return state_; }
  bool closeFailed() const { return closeFailed_; }
  // Whole seconds left in the countdown (rounded up), or -1 when not counting.
  int32_t secondsLeft(uint32_t now) const;
  // Single input, while closing: the current round (1..) and pulses sent in it.
  uint8_t closeRound() const { return round_; }
  uint8_t closePulses() const { return pulsesSent_; }

 private:
  void startCounting(uint32_t now);
  void extendTo(uint32_t deadline);

  bool tickSingle(uint32_t now);

  uint32_t closeTimeoutMs_;
  StepRetry step_;
  bool single_ = false;
  // Single input, Closing: round_ (1..), pulses sent in it, next action time, in the gap between rounds.
  uint8_t round_ = 0;
  uint8_t pulsesSent_ = 0;
  uint32_t nextAt_ = 0;
  bool inGap_ = false;
  uint16_t delayS_ = 0;
  AutoCloseState state_ = AutoCloseState::Disabled;
  bool closeFailed_ = false;
  uint32_t deadline_ = 0;
  uint32_t closeTimeout_ = 0;
  // The app opened the gate (OPEN since it was last closed): only then is it closed by us.
  bool armed_ = false;
};

}  // namespace gate
