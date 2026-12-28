#include "dispatcher.h"

#include <stdio.h>

namespace gate {

PulseResult Dispatcher::pulseOpen(uint32_t now) {
  if (close_.active()) return PulseResult::Busy;
  return open_.request(now);
}

PulseResult Dispatcher::pulseClose(uint32_t now) {
  if (open_.active()) return PulseResult::Busy;
  return close_.request(now);
}

void Dispatcher::setSingleInput(bool on) {
  single_ = on;
  stepOpened_ = false;
  autoClose_.setSingleInput(on);
  open_.setEnabled(!on);
  close_.setEnabled(on || autoClose_.enabled());
}

bool Dispatcher::fireAutoClose(GateState gate, uint32_t now) {
  if (single_) {
    // A step pulse on a closed gate would open it again, and on a faulty reed pair we can't tell.
    if (gate == GateState::Closed) {
      autoClose_.onGate(gate, now);
      return false;
    }
    if (gate == GateState::Fault) return false;
  }
  if (pulseClose(now) != PulseResult::Started) return false;
  autoClose_.onCloseIssued(gate, now);
  return true;
}

void Dispatcher::applyOpenSingle(GateState gate, uint32_t now, char* out, size_t outLen) {
  switch (gate) {
    case GateState::Closed: {
      if (stepOpened_ && (uint32_t)(now - stepOpenMs_) < stepOpenGuardMs_) {
        snprintf(out, outLen, "OK OPEN (opening, no pulse)");
        return;
      }
      PulseResult r = close_.request(now);  // relay 3 is the gate's only input
      if (r == PulseResult::Started) {
        stepOpened_ = true;
        stepOpenMs_ = now;
        autoClose_.onOpenCommand(gate, now);
        snprintf(out, outLen, "OK OPEN");
      } else {
        snprintf(out, outLen, r == PulseResult::Busy ? "ERR busy" : "ERR disabled");
      }
      return;
    }
    case GateState::Open:
      autoClose_.onOpenCommand(gate, now);  // restarts the close countdown
      snprintf(out, outLen, "OK OPEN (already open, no pulse)");
      return;
    case GateState::Between:
      autoClose_.onOpenCommand(gate, now);  // counted as ours once it's fully open
      snprintf(out, outLen, "OK OPEN (moving or stopped, no pulse)");
      return;
    default:
      snprintf(out, outLen, "ERR gate fault");
      return;
  }
}

void Dispatcher::applyCloseSingle(GateState gate, uint32_t now, char* out, size_t outLen) {
  switch (gate) {
    case GateState::Closed:
      snprintf(out, outLen, "OK CLOSE (already closed, no pulse)");
      return;
    case GateState::Open: {
      PulseResult r = close_.request(now);
      if (r == PulseResult::Started) {
        autoClose_.onCloseIssued(gate, now);
        snprintf(out, outLen, "OK CLOSE");
      } else {
        snprintf(out, outLen, r == PulseResult::Busy ? "ERR busy" : "ERR disabled");
      }
      return;
    }
    case GateState::Between:
      if (autoClose_.state() == AutoCloseState::Closing) {
        snprintf(out, outLen, "OK CLOSE (closing, no pulse)");
      } else {
        snprintf(out, outLen, "ERR gate moving");  // a pulse could stop it, or send it the wrong way
      }
      return;
    default:
      snprintf(out, outLen, "ERR gate fault");
      return;
  }
}

void Dispatcher::apply(const Command& cmd, Source src, GateState gate, uint32_t now, char* out,
                       size_t outLen) {
  if (cmd.error == CmdError::Range) {
    snprintf(out, outLen, "ERR range");
    return;
  }
  if (cmd.error != CmdError::None) {
    snprintf(out, outLen, "ERR bad command");
    return;
  }
  char name[32];
  commandName(cmd, name, sizeof(name));

  auto pulseReply = [&](PulseResult r) {
    if (r == PulseResult::Started) snprintf(out, outLen, "OK %s", name);
    else if (r == PulseResult::Busy) snprintf(out, outLen, "ERR busy");
    else snprintf(out, outLen, "ERR disabled");
  };

  switch (cmd.type) {
    case CmdType::Open: {
      if (single_) {
        applyOpenSingle(gate, now, out, outLen);
        return;
      }
      PulseResult r = pulseOpen(now);
      if (r == PulseResult::Started) autoClose_.onOpenCommand(gate, now);
      pulseReply(r);
      return;
    }
    case CmdType::Close: {
      if (!autoClose_.enabled()) {
        snprintf(out, outLen, "ERR disabled");
        return;
      }
      if (single_) {
        applyCloseSingle(gate, now, out, outLen);
        return;
      }
      PulseResult r = pulseClose(now);
      if (r == PulseResult::Started) autoClose_.onCloseIssued(gate, now);
      pulseReply(r);
      return;
    }
    case CmdType::SirenOn:
      siren_.on(now);
      break;
    case CmdType::SirenOff:
      siren_.off();
      break;
    case CmdType::Hold:
      autoClose_.hold((uint16_t)cmd.arg, now);
      break;
    case CmdType::ConfigAutoClose:
      autoClose_.setDelay((uint16_t)cmd.arg, gate, now);
      close_.setEnabled(single_ || cmd.arg > 0);
      hooks_.saveAutoClose((uint16_t)cmd.arg);
      break;
    case CmdType::ConfigInput:
      setSingleInput(cmd.arg != 0);
      hooks_.saveSingleInput(cmd.arg != 0);
      break;
    case CmdType::Ping:
      break;
    case CmdType::State:
      hooks_.publishStateNow();
      break;
    case CmdType::Info:
      hooks_.writeInfo(out, outLen);
      return;
    case CmdType::Unpair:
    case CmdType::Help:
      if (src != Source::Serial) {
        snprintf(out, outLen, "ERR serial only");
        return;
      }
      if (cmd.type == CmdType::Unpair) hooks_.unpairAll();
      break;
    default:
      snprintf(out, outLen, "ERR bad command");
      return;
  }
  snprintf(out, outLen, "OK %s", name);
}

}  // namespace gate
