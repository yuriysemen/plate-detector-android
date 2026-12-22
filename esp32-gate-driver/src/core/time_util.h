#pragma once
#include <stdint.h>

namespace gate {

// True once `now` has reached `deadline`; safe across the 49-day millis() wrap.
inline bool reached(uint32_t now, uint32_t deadline) {
  return static_cast<int32_t>(now - deadline) >= 0;
}

}  // namespace gate
