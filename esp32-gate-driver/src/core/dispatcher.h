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
  virtual void saveSingleInput(bool on) = 0;
  virtual void unpairAll() = 0;
  virtual void publishStateNow() = 0;
  virtual void writeInfo(char* out, size_t outLen) = 0;
};

enum class Source : uint8_t { Ble, Serial };

// Applies commands to the outputs. OPEN and CLOSE are never energised together.
//
// Two gate input modes (DESIGN.md §4.6):
// - separate (default): OPEN pulses relay 1 (D26), CLOSE pulses relay 3 (D25);
// - single: the gate has one step-by-step input (open / stop / close / stop) on relay 3 (D25), and
//   relay 1 is never used. A pulse is sent only when it can't stop the gate: OPEN only while the
//   closed reed is active, the close only while the gate isn't closed. Relay 3 is then enabled even
//   with auto-close off, because opening needs it.
class Dispatcher {
 public:
  Dispatcher(PulseOutput& open, PulseOutput& close, SirenLogic& siren, AutoClose& autoClose,
             DispatchHooks& hooks, uint32_t stepOpenGuardMs = 10000)
      : open_(open), close_(close), siren_(siren), autoClose_(autoClose), hooks_(hooks),
        stepOpenGuardMs_(stepOpenGuardMs) {}

  // Switches the gate input mode and enables the relays to match (no saving; see ConfigInput).
  void setSingleInput(bool on);
  bool singleInput() const { return single_; }

  // Writes "OK <cmd>" / "ERR <reason>" (or the INFO JSON) to out.
  void apply(const Command& cmd, Source src, GateState gate, uint32_t now, char* out, size_t outLen);

  // Called when AutoClose says a CLOSE is due. Returns true if the pulse started.
  bool fireAutoClose(GateState gate, uint32_t now);

 private:
  PulseResult pulseOpen(uint32_t now);
  PulseResult pulseClose(uint32_t now);
  void applyOpenSingle(GateState gate, uint32_t now, char* out, size_t outLen);
  void applyCloseSingle(GateState gate, uint32_t now, char* out, size_t outLen);

  PulseOutput& open_;
  PulseOutput& close_;
  SirenLogic& siren_;
  AutoClose& autoClose_;
  DispatchHooks& hooks_;
  uint32_t stepOpenGuardMs_;
  bool single_ = false;
  // Single input: when the last opening pulse started. For stepOpenGuardMs_ after it, a gate still
  // seen closed is taken as starting to move, so another OPEN doesn't pulse (it would stop it).
  bool stepOpened_ = false;
  uint32_t stepOpenMs_ = 0;
};

}  // namespace gate
