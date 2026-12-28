#include "state_json.h"

#include <stdio.h>

namespace gate {

int formatState(char* out, size_t outLen, const StateView& s, bool compact) {
  int n;
  if (compact) {
    n = snprintf(out, outLen,
                 "{\"gate\":\"%s\",\"closed\":%d,\"open\":%d,\"siren\":%d,\"autoclose\":%u,"
                 "\"autoclose_in\":%ld,\"close_failed\":%d,\"input\":\"%s\",\"seq\":%lu}",
                 s.gate, s.closed, s.open, s.siren, (unsigned)s.autoclose, (long)s.autocloseIn,
                 s.closeFailed, s.singleInput ? "single" : "separate", (unsigned long)s.seq);
  } else {
    n = snprintf(out, outLen,
                 "{\"gate\":\"%s\",\"closed\":%d,\"open\":%d,\"siren\":%d,\"relays\":[%d,%d,%d,%d],"
                 "\"autoclose\":%u,\"autoclose_in\":%ld,\"close_failed\":%d,\"input\":\"%s\",\"uptime\":%lu,"
                 "\"seq\":%lu}",
                 s.gate, s.closed, s.open, s.siren, s.relays[0], s.relays[1], s.relays[2], s.relays[3],
                 (unsigned)s.autoclose, (long)s.autocloseIn, s.closeFailed, s.singleInput ? "single" : "separate",
                 (unsigned long)s.uptimeS, (unsigned long)s.seq);
  }
  if (n < 0 || (size_t)n >= outLen) return -1;
  return n;
}

int formatInfo(char* out, size_t outLen, const InfoView& i) {
  int n = snprintf(out, outLen,
                   "{\"fw\":\"%s\",\"board\":\"%s\",\"nonce\":\"%s\",\"pulse_ms\":%lu,"
                   "\"siren_max_s\":%lu,\"reed\":\"%s\",\"autoclose\":%u,\"input\":\"%s\",\"boots\":%lu}",
                   i.fw, i.board, i.nonce, (unsigned long)i.pulseMs, (unsigned long)i.sirenMaxS, i.reed,
                   (unsigned)i.autoclose, i.singleInput ? "single" : "separate", (unsigned long)i.bootCount);
  if (n < 0 || (size_t)n >= outLen) return -1;
  return n;
}

bool StatePublisher::due(uint32_t now, uint32_t signature, bool counting) const {
  if (!any_ || signature != lastSig_) return true;
  uint32_t interval = counting ? 1000u : 5000u;
  return (uint32_t)(now - lastMs_) >= interval;
}

void StatePublisher::published(uint32_t now, uint32_t signature) {
  any_ = true;
  lastMs_ = now;
  lastSig_ = signature;
}

}  // namespace gate
