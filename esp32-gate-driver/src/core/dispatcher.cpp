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

bool Dispatcher::fireAutoClose(GateState gate, uint32_t now) {
  if (pulseClose(now) != PulseResult::Started) return false;
  autoClose_.onCloseIssued(gate, now);
  return true;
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
      close_.setEnabled(cmd.arg > 0);
      hooks_.saveAutoClose((uint16_t)cmd.arg);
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
