#include "siren.h"

#include "time_util.h"

namespace gate {

void SirenLogic::tick(uint32_t now) {
  if (on_ && reached(now, untilMs_)) on_ = false;
}

}  // namespace gate
