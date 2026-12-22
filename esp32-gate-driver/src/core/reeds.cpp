#include "reeds.h"

namespace gate {

const char* gateStateName(GateState s) {
  switch (s) {
    case GateState::Closed: return "closed";
    case GateState::Open: return "open";
    case GateState::Between: return "between";
    default: return "fault";
  }
}

bool ReedDecoder::Debouncer::update(uint32_t now, bool active, uint32_t debounceMs) {
  if (!seen || active != candidate) {
    seen = true;
    candidate = active;
    since = now;
    return false;
  }
  if ((init && active == stable) || (uint32_t)(now - since) < debounceMs) return false;
  bool changed = !init || stable != active;
  init = true;
  stable = active;
  return changed;
}

GateState ReedDecoder::decode(bool closed, bool open) {
  if (closed && open) return GateState::Fault;
  if (closed) return GateState::Closed;
  if (open) return GateState::Open;
  return GateState::Between;
}

bool ReedDecoder::update(uint32_t now, bool rawClosedPin, bool rawOpenPin) {
  bool c = closed_.update(now, rawClosedPin == activeLevel_, debounceMs_);
  bool o = open_.update(now, rawOpenPin == activeLevel_, debounceMs_);
  (void)c;
  (void)o;
  if (!initialised()) return false;
  GateState next = decode(closed_.stable, open_.stable);
  if (reported_ && next == state_) return false;
  reported_ = true;  // the first debounced state always counts as a change
  state_ = next;
  return true;
}

}  // namespace gate
