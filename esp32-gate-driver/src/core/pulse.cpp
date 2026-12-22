#include "pulse.h"

#include "time_util.h"

namespace gate {

PulseResult PulseOutput::request(uint32_t now) {
  if (!enabled_) return PulseResult::Disabled;
  if (active_) return PulseResult::Busy;
  if (started_ && (uint32_t)(now - startMs_) < minGapMs_) return PulseResult::Busy;
  active_ = true;
  started_ = true;
  startMs_ = now;
  untilMs_ = now + pulseMs_;
  return PulseResult::Started;
}

void PulseOutput::tick(uint32_t now) {
  if (active_ && reached(now, untilMs_)) active_ = false;
}

}  // namespace gate
