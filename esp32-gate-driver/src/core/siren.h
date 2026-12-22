#pragma once
#include <stdint.h>

namespace gate {

// Siren relay: on/off by command, switches itself off after maxOnMs.
class SirenLogic {
 public:
  explicit SirenLogic(uint32_t maxOnMs) : maxOnMs_(maxOnMs) {}
  void on(uint32_t now) { on_ = true; untilMs_ = now + maxOnMs_; }
  void off() { on_ = false; }
  void tick(uint32_t now);
  bool isOn() const { return on_; }

 private:
  uint32_t maxOnMs_;
  bool on_ = false;
  uint32_t untilMs_ = 0;
};

}  // namespace gate
