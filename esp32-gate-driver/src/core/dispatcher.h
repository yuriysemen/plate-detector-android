#pragma once
#include <stddef.h>
#include <stdint.h>

#include "autoclose.h"
#include "command.h"
#include "pulse.h"
#include "reeds.h"
#include "siren.h"

namespace gate {

// Side effects the dispatcher can't do itself (storage, BLE, printing).
class DispatchHooks {
 public:
  virtual ~DispatchHooks() = default;
  virtual void saveAutoClose(uint16_t seconds) = 0;
  virtual void unpairAll() = 0;
  virtual void publishStateNow() = 0;
  virtual void writeInfo(char* out, size_t outLen) = 0;
};

enum class Source : uint8_t { Ble, Serial };

// Applies commands to the outputs. OPEN and CLOSE are never energised together.
class Dispatcher {
 public:
  Dispatcher(PulseOutput& open, PulseOutput& close, SirenLogic& siren, AutoClose& autoClose,
             DispatchHooks& hooks)
      : open_(open), close_(close), siren_(siren), autoClose_(autoClose), hooks_(hooks) {}

  // Writes "OK <cmd>" / "ERR <reason>" (or the INFO JSON) to out.
  void apply(const Command& cmd, Source src, GateState gate, uint32_t now, char* out, size_t outLen);

  // Called when AutoClose says a CLOSE is due. Returns true if the pulse started.
  bool fireAutoClose(GateState gate, uint32_t now);

 private:
  PulseResult pulseOpen(uint32_t now);
  PulseResult pulseClose(uint32_t now);

  PulseOutput& open_;
  PulseOutput& close_;
  SirenLogic& siren_;
  AutoClose& autoClose_;
  DispatchHooks& hooks_;
};

}  // namespace gate
