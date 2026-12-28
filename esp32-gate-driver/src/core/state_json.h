#pragma once
#include <stddef.h>
#include <stdint.h>

namespace gate {

struct StateView {
  const char* gate = "between";
  bool closed = false;
  bool open = false;
  bool siren = false;
  bool relays[4] = {false, false, false, false};
  uint16_t autoclose = 0;
  int32_t autocloseIn = -1;
  bool closeFailed = false;
  bool singleInput = false;  // "input":"single" / "separate"
  uint32_t uptimeS = 0;
  uint32_t seq = 0;
};

// Writes the `state` JSON. With compact = true, drops relays and uptime (small MTU).
// Returns the length, or -1 if it didn't fit.
int formatState(char* out, size_t outLen, const StateView& s, bool compact);

struct InfoView {
  const char* fw = "";
  const char* board = "";
  const char* nonce = "";
  uint32_t pulseMs = 0;
  uint32_t sirenMaxS = 0;
  const char* reed = "NO";
  uint16_t autoclose = 0;
  bool singleInput = false;
  uint32_t bootCount = 0;
};

int formatInfo(char* out, size_t outLen, const InfoView& i);

// Decides when `state` is sent: on change, every 1 s while counting down, else every 5 s.
class StatePublisher {
 public:
  bool due(uint32_t now, uint32_t signature, bool counting) const;
  void published(uint32_t now, uint32_t signature);

 private:
  bool any_ = false;
  uint32_t lastMs_ = 0;
  uint32_t lastSig_ = 0;
};

}  // namespace gate
