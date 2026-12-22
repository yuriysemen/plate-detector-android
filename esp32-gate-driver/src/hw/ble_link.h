#pragma once
#include <Arduino.h>

// Bluetooth LE GATT server (NimBLE): one service with state / command / result / info
// characteristics, LE Secure Connections with a passkey and bonding (DESIGN.md §6).
// Writes are queued and handed to loop(); callbacks never touch relays.
class BleLink {
 public:
  void begin(uint32_t passkey);
  // Called (on the Bluetooth task) when a phone connects, before it can read `info`.
  void setConnectHandler(void (*handler)());
  // Next queued command line, if any.
  bool pop(char* out, size_t outLen);
  void notifyState(const char* json);
  void notifyResult(const char* text);
  void setInfo(const char* json);
  bool connected() const;
  bool encrypted() const;
  uint16_t mtu() const;
  void unpairAll();
  // Restarts advertising if no phone is connected and the board isn't advertising (self-heal).
  // Returns true if it had to.
  bool ensureAdvertising();
};
