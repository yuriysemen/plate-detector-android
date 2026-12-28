#include "command.h"

#include <ctype.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

namespace gate {
namespace {

constexpr int kMaxTokens = 4;
constexpr int kMaxLen = 64;

int tokenize(const char* text, char buf[kMaxLen], char* tokens[kMaxTokens]) {
  size_t n = strlen(text);
  if (n >= (size_t)kMaxLen) return -1;
  for (size_t i = 0; i <= n; i++) buf[i] = (char)toupper((unsigned char)text[i]);
  int count = 0;
  char* p = buf;
  while (*p) {
    while (*p && isspace((unsigned char)*p)) *p++ = 0;
    if (!*p) break;
    if (count == kMaxTokens) return -1;
    tokens[count++] = p;
    while (*p && !isspace((unsigned char)*p)) p++;
  }
  return count;
}

bool parseInt(const char* s, int32_t* out) {
  if (!*s || strlen(s) > 6) return false;
  for (const char* p = s; *p; p++)
    if (!isdigit((unsigned char)*p)) return false;
  *out = (int32_t)atol(s);
  return true;
}

Command make(CmdType t, int32_t arg = 0) {
  Command c;
  c.type = t;
  c.arg = arg;
  c.error = CmdError::None;
  return c;
}

Command fail(CmdError e) {
  Command c;
  c.error = e;
  return c;
}

}  // namespace

Command parseCommand(const char* text) {
  char buf[kMaxLen];
  char* t[kMaxTokens];
  int n = tokenize(text, buf, t);
  if (n <= 0) return fail(CmdError::Unknown);

  if (n == 1) {
    if (!strcmp(t[0], "OPEN")) return make(CmdType::Open);
    if (!strcmp(t[0], "CLOSE")) return make(CmdType::Close);
    if (!strcmp(t[0], "PING")) return make(CmdType::Ping);
    if (!strcmp(t[0], "STATE")) return make(CmdType::State);
    if (!strcmp(t[0], "INFO")) return make(CmdType::Info);
    if (!strcmp(t[0], "UNPAIR")) return make(CmdType::Unpair);
    if (!strcmp(t[0], "HELP")) return make(CmdType::Help);
    return fail(CmdError::Unknown);
  }
  if (n == 2 && !strcmp(t[0], "SIREN")) {
    if (!strcmp(t[1], "ON")) return make(CmdType::SirenOn);
    if (!strcmp(t[1], "OFF")) return make(CmdType::SirenOff);
    return fail(CmdError::Unknown);
  }
  if (n == 2 && !strcmp(t[0], "HOLD")) {
    int32_t s;
    if (!parseInt(t[1], &s)) return fail(CmdError::Unknown);
    if (s < kHoldMinS || s > kHoldMaxS) return fail(CmdError::Range);
    return make(CmdType::Hold, s);
  }
  if (n == 3 && !strcmp(t[0], "CONFIG") && !strcmp(t[1], "AUTOCLOSE")) {
    if (!strcmp(t[2], "OFF")) return make(CmdType::ConfigAutoClose, 0);
    int32_t s;
    if (!parseInt(t[2], &s)) return fail(CmdError::Unknown);
    if (s < kAutoCloseMinS || s > kAutoCloseMaxS) return fail(CmdError::Range);
    return make(CmdType::ConfigAutoClose, s);
  }
  if (n == 3 && !strcmp(t[0], "CONFIG") && !strcmp(t[1], "INPUT")) {
    if (!strcmp(t[2], "SINGLE")) return make(CmdType::ConfigInput, 1);
    if (!strcmp(t[2], "SEPARATE")) return make(CmdType::ConfigInput, 0);
    return fail(CmdError::Unknown);
  }
  return fail(CmdError::Unknown);
}

void commandName(const Command& c, char* out, int outLen) {
  switch (c.type) {
    case CmdType::Open: snprintf(out, outLen, "OPEN"); break;
    case CmdType::Close: snprintf(out, outLen, "CLOSE"); break;
    case CmdType::SirenOn: snprintf(out, outLen, "SIREN ON"); break;
    case CmdType::SirenOff: snprintf(out, outLen, "SIREN OFF"); break;
    case CmdType::Hold: snprintf(out, outLen, "HOLD %ld", (long)c.arg); break;
    case CmdType::ConfigAutoClose:
      if (c.arg == 0) snprintf(out, outLen, "CONFIG AUTOCLOSE OFF");
      else snprintf(out, outLen, "CONFIG AUTOCLOSE %ld", (long)c.arg);
      break;
    case CmdType::ConfigInput:
      snprintf(out, outLen, "CONFIG INPUT %s", c.arg ? "SINGLE" : "SEPARATE");
      break;
    case CmdType::Ping: snprintf(out, outLen, "PING"); break;
    case CmdType::State: snprintf(out, outLen, "STATE"); break;
    case CmdType::Info: snprintf(out, outLen, "INFO"); break;
    case CmdType::Unpair: snprintf(out, outLen, "UNPAIR"); break;
    case CmdType::Help: snprintf(out, outLen, "HELP"); break;
    default: snprintf(out, outLen, "?"); break;
  }
}

}  // namespace gate
