#pragma once
#include <Preferences.h>

#include "../gate_config.h"

// The few values kept in flash (DESIGN.md §8). Written only when they change.
class SettingsNvs {
 public:
  void begin() {
    prefs_.begin("gate", false);
    autoCloseS_ = prefs_.getUShort("autoclose_s", DEFAULT_AUTOCLOSE_S);
    singleInput_ = prefs_.getBool("single_input", false);
    bootCount_ = prefs_.getUInt("boot_count", 0) + 1;
    prefs_.putUInt("boot_count", bootCount_);
  }
  uint16_t autoCloseS() const { return autoCloseS_; }
  void setAutoCloseS(uint16_t s) {
    if (s == autoCloseS_) return;
    autoCloseS_ = s;
    prefs_.putUShort("autoclose_s", s);
  }
  // Gate input mode: true = one step-by-step input on relay 3 (D25), false = separate OPEN/CLOSE.
  bool singleInput() const { return singleInput_; }
  void setSingleInput(bool on) {
    if (on == singleInput_) return;
    singleInput_ = on;
    prefs_.putBool("single_input", on);
  }
  uint32_t bootCount() const { return bootCount_; }

 private:
  Preferences prefs_;
  uint16_t autoCloseS_ = 0;
  bool singleInput_ = false;
  uint32_t bootCount_ = 0;
};
