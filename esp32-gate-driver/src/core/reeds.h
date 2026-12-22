#pragma once
#include <stdint.h>

namespace gate {

enum class GateState : uint8_t { Closed, Open, Between, Fault };

const char* gateStateName(GateState s);

// Debounces both reed switches and maps them to a gate state.
class ReedDecoder {
 public:
  // activeLevel: the raw pin level that means "magnet at the switch"
  // (false = LOW, for NO switches to GND with a pull-up).
  ReedDecoder(bool activeLevel, uint32_t debounceMs) : activeLevel_(activeLevel), debounceMs_(debounceMs) {}

  // Feeds raw pin levels. Returns true when the debounced gate state changed.
  bool update(uint32_t now, bool rawClosedPin, bool rawOpenPin);

  GateState state() const { return state_; }
  bool closedActive() const { return closed_.stable; }
  bool openActive() const { return open_.stable; }
  bool initialised() const { return closed_.init && open_.init; }

 private:
  struct Debouncer {
    bool seen = false;
    bool init = false;
    bool stable = false;
    bool candidate = false;
    uint32_t since = 0;
    bool update(uint32_t now, bool active, uint32_t debounceMs);  // true on stable change
  };
  static GateState decode(bool closed, bool open);

  bool activeLevel_;
  uint32_t debounceMs_;
  Debouncer closed_;
  Debouncer open_;
  GateState state_ = GateState::Between;
  bool reported_ = false;
};

}  // namespace gate
