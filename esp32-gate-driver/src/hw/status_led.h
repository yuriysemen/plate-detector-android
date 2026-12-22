#pragma once
#include <Arduino.h>

// On-board LED patterns (DESIGN.md §4.5).
class StatusLed {
 public:
  enum class Mode { Advertising, Connected, Fault };

  explicit StatusLed(int pin) : pin_(pin) {}
  void begin() { pinMode(pin_, OUTPUT); digitalWrite(pin_, LOW); }
  void setMode(Mode m) { mode_ = m; }
  void flashRejected(uint32_t now) { flashUntil_ = now + 600; }

  void tick(uint32_t now) {
    bool on;
    if ((int32_t)(flashUntil_ - now) > 0) {
      on = ((flashUntil_ - now) / 100) % 2 == 0;  // 3 quick flashes
    } else if (mode_ == Mode::Fault) {
      on = (now / 100) % 2 == 0;
    } else if (mode_ == Mode::Connected) {
      on = true;
    } else {
      on = (now / 1000) % 2 == 0;
    }
    if (on != lit_) {
      lit_ = on;
      digitalWrite(pin_, on ? HIGH : LOW);
    }
  }

 private:
  int pin_;
  Mode mode_ = Mode::Advertising;
  uint32_t flashUntil_ = 0;
  bool lit_ = false;
};
