#pragma once
#include <stddef.h>
#include <stdint.h>

// Small portable SHA-256 and HMAC-SHA256, so the same code runs on the ESP32 and in
// the native unit tests.
namespace gate {

class Sha256 {
 public:
  Sha256();
  void update(const uint8_t* data, size_t len);
  void update(const char* text);
  void finish(uint8_t out[32]);

 private:
  void block(const uint8_t* p);
  uint32_t h_[8];
  uint8_t buf_[64];
  size_t bufLen_;
  uint64_t total_;
};

// HMAC-SHA256 over the concatenation of up to 3 text parts.
void hmacSha256(const uint8_t* key, size_t keyLen, const char* const* parts, size_t partCount,
                uint8_t out[32]);

}  // namespace gate
