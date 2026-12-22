#pragma once
#include <stdint.h>

namespace gate {

enum class CmdType : uint8_t {
  Open,
  Close,
  SirenOn,
  SirenOff,
  Hold,             // arg = seconds
  ConfigAutoClose,  // arg = seconds, 0 = off
  Ping,
  State,
  Info,
  Unpair,           // serial only
  Help,             // serial only
  Invalid,
};

enum class CmdError : uint8_t { None, Unknown, Range };

struct Command {
  CmdType type = CmdType::Invalid;
  int32_t arg = 0;
  CmdError error = CmdError::Unknown;
};

constexpr int32_t kHoldMinS = 1;
constexpr int32_t kHoldMaxS = 300;
constexpr int32_t kAutoCloseMinS = 5;
constexpr int32_t kAutoCloseMaxS = 300;

// Parses one command (case-insensitive, extra spaces ignored), e.g. "OPEN", "HOLD 10",
// "CONFIG AUTOCLOSE 20", "CONFIG AUTOCLOSE OFF".
Command parseCommand(const char* text);

// Canonical text for results, e.g. "OPEN", "HOLD 10".
void commandName(const Command& c, char* out, int outLen);

}  // namespace gate
