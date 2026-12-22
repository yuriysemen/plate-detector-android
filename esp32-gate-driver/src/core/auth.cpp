#include "auth.h"

#include <ctype.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#include "sha256.h"

namespace gate {
namespace {

int hexVal(char c) {
  if (c >= '0' && c <= '9') return c - '0';
  if (c >= 'a' && c <= 'f') return c - 'a' + 10;
  if (c >= 'A' && c <= 'F') return c - 'A' + 10;
  return -1;
}

bool constantTimeEq(const char* a, const char* b, size_t n) {
  uint8_t diff = 0;
  for (size_t i = 0; i < n; i++) diff |= (uint8_t)(tolower((unsigned char)a[i]) ^ b[i]);
  return diff == 0;
}

}  // namespace

size_t hexToBytes(const char* hex, uint8_t* out, size_t outMax) {
  size_t n = strlen(hex);
  if (n == 0 || n % 2 != 0 || n / 2 > outMax) return 0;
  for (size_t i = 0; i < n / 2; i++) {
    int hi = hexVal(hex[2 * i]), lo = hexVal(hex[2 * i + 1]);
    if (hi < 0 || lo < 0) return 0;
    out[i] = (uint8_t)(hi << 4 | lo);
  }
  return n / 2;
}

void CommandAuth::setSecret(const uint8_t* secret, size_t len) {
  if (len > kMaxSecret) len = kMaxSecret;
  memcpy(secret_, secret, len);
  secretLen_ = len;
}

void CommandAuth::setNonce(const uint8_t bytes[8]) {
  for (int i = 0; i < 8; i++) snprintf(nonce_ + 2 * i, 3, "%02x", bytes[i]);
  lastCounter_ = 0;
}

void CommandAuth::mac16(const char* counter, const char* command, char out[17]) const {
  const char* parts[] = {nonce_, " ", counter, " ", command};
  uint8_t mac[32];
  hmacSha256(secret_, secretLen_, parts, 5, mac);
  for (int i = 0; i < 8; i++) snprintf(out + 2 * i, 3, "%02x", mac[i]);
}

AuthResult CommandAuth::verify(const char* line, char* cmdOut, size_t cmdOutLen) {
  if (secretLen_ == 0) return AuthResult::BadMac;
  // Trim.
  while (*line == ' ') line++;
  size_t len = strlen(line);
  while (len > 0 && (line[len - 1] == ' ' || line[len - 1] == '\r' || line[len - 1] == '\n')) len--;
  if (len < 20 || len > 96) return AuthResult::Malformed;

  const char* firstSpace = (const char*)memchr(line, ' ', len);
  const char* lastSpace = nullptr;
  for (size_t i = len; i > 0; i--) {
    if (line[i - 1] == ' ') {
      lastSpace = line + i - 1;
      break;
    }
  }
  if (!firstSpace || !lastSpace || lastSpace <= firstSpace) return AuthResult::Malformed;

  // Counter: 1..10 digits.
  size_t counterLen = (size_t)(firstSpace - line);
  if (counterLen == 0 || counterLen > 10) return AuthResult::Malformed;
  char counter[11];
  memcpy(counter, line, counterLen);
  counter[counterLen] = 0;
  for (size_t i = 0; i < counterLen; i++)
    if (!isdigit((unsigned char)counter[i])) return AuthResult::Malformed;
  unsigned long long cval = strtoull(counter, nullptr, 10);
  if (cval > 0xFFFFFFFFull) return AuthResult::Malformed;

  // Mac: exactly 16 hex chars.
  const char* mac = lastSpace + 1;
  size_t macLen = (size_t)(line + len - mac);
  if (macLen != 16) return AuthResult::Malformed;
  for (size_t i = 0; i < 16; i++)
    if (hexVal(mac[i]) < 0) return AuthResult::Malformed;

  // Command between them.
  const char* cmd = firstSpace + 1;
  size_t cmdLen = (size_t)(lastSpace - cmd);
  if (cmdLen == 0 || cmdLen >= cmdOutLen || cmdLen >= 64) return AuthResult::Malformed;
  char command[64];
  memcpy(command, cmd, cmdLen);
  command[cmdLen] = 0;

  char expected[17];
  mac16(counter, command, expected);
  if (!constantTimeEq(mac, expected, 16)) return AuthResult::BadMac;
  if ((uint32_t)cval <= lastCounter_) return AuthResult::Replay;

  lastCounter_ = (uint32_t)cval;
  memcpy(cmdOut, command, cmdLen + 1);
  return AuthResult::Ok;
}

}  // namespace gate
