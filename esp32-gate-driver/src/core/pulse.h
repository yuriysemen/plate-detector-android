#pragma once
#include <stdint.h>

namespace gate {

enum class PulseResult : uint8_t { Started, Busy, Disabled };

// One relay channel driven as a short pulse, like pressing a button.
class PulseOutput {
 public:
  PulseOutput(uint32_t pulseMs, uint32_t minGapMs) : pulseMs_(pulseMs), minGapMs_(minGapMs) {}

  void setEnabled(bool on) { enabled_ = on; if (!on) active_ = false; }
  bool enabled() const { return enabled_; }

  PulseResult request(uint32_t now);
  void tick(uint32_t now);
  bool active() const { return active_; }

 private:
  uint32_t pulseMs_;
  uint32_t minGapMs_;
  bool enabled_ = true;
  bool active_ = false;
  bool started_ = false;
  uint32_t startMs_ = 0;
  uint32_t untilMs_ = 0;
};

}  // namespace gate
