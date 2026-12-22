#pragma once
#include <stddef.h>
#include <stdint.h>

namespace gate {

enum class AuthResult : uint8_t { Ok, Malformed, BadMac, Replay };

// Checks signed BLE commands of the form "<counter> <command> <mac16>", where
// mac16 = first 16 lowercase hex chars of HMAC-SHA256(secret, nonce + " " + counter + " " + command).
// The counter must grow; it starts again from 0 with every new nonce (every boot).
class CommandAuth {
 public:
  static constexpr size_t kMaxSecret = 64;
  static constexpr size_t kNonceHexLen = 16;

  void setSecret(const uint8_t* secret, size_t len);
  // 8 random bytes → hex nonce; resets the counter.
  void setNonce(const uint8_t bytes[8]);
  const char* nonce() const { return nonce_; }

  // On Ok, copies the inner command text (without counter and mac) to cmdOut.
  AuthResult verify(const char* line, char* cmdOut, size_t cmdOutLen);

  // Builds the mac16 for a message (used by tests and tools).
  void mac16(const char* counter, const char* command, char out[17]) const;

 private:
  uint8_t secret_[kMaxSecret] = {0};
  size_t secretLen_ = 0;
  char nonce_[kNonceHexLen + 1] = "0000000000000000";
  uint32_t lastCounter_ = 0;
};

// Hex text → bytes; returns the byte count, or 0 on bad input.
size_t hexToBytes(const char* hex, uint8_t* out, size_t outMax);

}  // namespace gate
