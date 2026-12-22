#pragma once
#include <Arduino.h>

// Writes relay pins. The "off" level is written before the pin becomes an output, so no
// relay clicks at boot (DESIGN.md §9, invariant S1).
class RelayPins {
 public:
  RelayPins(const int* pins, int count, bool activeLevel) : pins_(pins), count_(count), active_(activeLevel) {}

  void begin() {
    for (int i = 0; i < count_; i++) {
      digitalWrite(pins_[i], active_ ? LOW : HIGH);
      pinMode(pins_[i], OUTPUT);
      digitalWrite(pins_[i], active_ ? LOW : HIGH);
      state_[i] = false;
    }
  }

  void set(int index, bool on) {
    if (index < 0 || index >= count_ || state_[index] == on) return;
    state_[index] = on;
    digitalWrite(pins_[index], (on == active_) ? HIGH : LOW);
  }

  bool get(int index) const { return index >= 0 && index < count_ && state_[index]; }

 private:
  const int* pins_;
  int count_;
  bool active_;
  bool state_[8] = {false};
};
