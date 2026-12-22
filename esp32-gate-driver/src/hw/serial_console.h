#pragma once
#include <Arduino.h>

// Reads command lines from USB serial (115200 baud). No signing: USB means physical access.
class SerialConsole {
 public:
  // Returns true when a full line is ready in out.
  bool poll(char* out, size_t outLen) {
    while (Serial.available() > 0) {
      int c = Serial.read();
      if (c == '\r' || c == '\n') {
        if (len_ == 0) continue;
        buf_[len_] = 0;
        size_t n = len_ < outLen - 1 ? len_ : outLen - 1;
        memcpy(out, buf_, n);
        out[n] = 0;
        len_ = 0;
        overflow_ = false;
        return true;
      }
      if (len_ < sizeof(buf_) - 1) buf_[len_++] = (char)c;
      else overflow_ = true;
    }
    return false;
  }

 private:
  char buf_[96];
  size_t len_ = 0;
  bool overflow_ = false;
};
