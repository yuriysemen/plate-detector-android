#include "ble_link.h"

#include <NimBLEDevice.h>
#include <freertos/FreeRTOS.h>
#include <freertos/queue.h>

#include "../gate_config.h"

namespace {

constexpr size_t kLineLen = 100;
struct Line {
  char text[kLineLen];
};

QueueHandle_t gQueue = nullptr;
NimBLEServer* gServer = nullptr;
NimBLECharacteristic* gState = nullptr;
NimBLECharacteristic* gResult = nullptr;
NimBLECharacteristic* gInfo = nullptr;
volatile bool gConnected = false;
volatile bool gEncrypted = false;
volatile uint16_t gMtu = 23;
uint32_t gPasskey = 0;
void (*gConnectHandler)() = nullptr;

class ServerCallbacks : public NimBLEServerCallbacks {
  void onConnect(NimBLEServer* server, NimBLEConnInfo& info) override {
    Serial.printf("BLE connected: %s\n", info.getAddress().toString().c_str());
    gConnected = true;
    gEncrypted = info.isEncrypted();
    if (gConnectHandler) gConnectHandler();
    // 30–50 ms interval, 4 s supervision timeout.
    server->updateConnParams(info.getConnHandle(), 24, 40, 0, 400);
  }
  void onDisconnect(NimBLEServer*, NimBLEConnInfo&, int reason) override {
    Serial.printf("BLE disconnected, reason 0x%x\n", reason);
    gConnected = false;
    gEncrypted = false;
    gMtu = 23;
    // Advertising restarts by itself: advertiseOnDisconnect(true) in begin(). It's off by
    // default in NimBLE 2.x, and without it the board was unreachable after any disconnect.
  }
  void onMTUChange(uint16_t mtu, NimBLEConnInfo&) override { gMtu = mtu; }
  uint32_t onPassKeyDisplay() override {
    Serial.println("BLE pairing: the phone should ask for the PIN");
    return gPasskey;
  }
  void onAuthenticationComplete(NimBLEConnInfo& info) override {
    Serial.printf("BLE pairing done: encrypted=%d authenticated=%d bonded=%d keysize=%d\n",
                  info.isEncrypted(), info.isAuthenticated(), info.isBonded(), info.getSecKeySize());
    gEncrypted = info.isEncrypted() && info.isAuthenticated();
    if (!info.isEncrypted()) NimBLEDevice::getServer()->disconnect(info.getConnHandle());
  }
};

class CommandCallbacks : public NimBLECharacteristicCallbacks {
  void onWrite(NimBLECharacteristic* c, NimBLEConnInfo&) override {
    std::string v = c->getValue();
    Line line;
    size_t n = v.size() < kLineLen - 1 ? v.size() : kLineLen - 1;
    memcpy(line.text, v.data(), n);
    line.text[n] = 0;
    xQueueSend(gQueue, &line, 0);  // dropped if the queue is full
  }
};

ServerCallbacks gServerCallbacks;
CommandCallbacks gCommandCallbacks;

}  // namespace

void BleLink::begin(uint32_t passkey) {
  gQueue = xQueueCreate(4, sizeof(Line));
  gPasskey = passkey;
  NimBLEDevice::init(GATE_DEVICE_NAME);
  NimBLEDevice::setPower(ESP_PWR_LVL_P9);
  NimBLEDevice::setMTU(185);
  NimBLEDevice::setSecurityAuth(true, true, true);  // bonding, MITM, secure connections
  NimBLEDevice::setSecurityPasskey(passkey);
  NimBLEDevice::setSecurityIOCap(BLE_HS_IO_DISPLAY_ONLY);

  gServer = NimBLEDevice::createServer();
  gServer->setCallbacks(&gServerCallbacks);
  gServer->advertiseOnDisconnect(true);

  NimBLEService* svc = gServer->createService(GATE_SERVICE_UUID);
  gState = svc->createCharacteristic(GATE_STATE_UUID, NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::NOTIFY |
                                                          NIMBLE_PROPERTY::READ_ENC);
  NimBLECharacteristic* cmd = svc->createCharacteristic(
      GATE_COMMAND_UUID, NIMBLE_PROPERTY::WRITE | NIMBLE_PROPERTY::WRITE_ENC | NIMBLE_PROPERTY::WRITE_AUTHEN);
  cmd->setCallbacks(&gCommandCallbacks);
  gResult = svc->createCharacteristic(GATE_RESULT_UUID, NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::NOTIFY |
                                                            NIMBLE_PROPERTY::READ_ENC);
  gInfo = svc->createCharacteristic(GATE_INFO_UUID, NIMBLE_PROPERTY::READ | NIMBLE_PROPERTY::READ_ENC);
  gServer->start();

  NimBLEAdvertising* adv = NimBLEDevice::getAdvertising();
  adv->addServiceUUID(GATE_SERVICE_UUID);
  adv->setName(GATE_DEVICE_NAME);
  adv->enableScanResponse(true);
  adv->start();
}

void BleLink::setConnectHandler(void (*handler)()) { gConnectHandler = handler; }

bool BleLink::pop(char* out, size_t outLen) {
  Line line;
  if (!gQueue || xQueueReceive(gQueue, &line, 0) != pdTRUE) return false;
  strncpy(out, line.text, outLen - 1);
  out[outLen - 1] = 0;
  return true;
}

void BleLink::notifyState(const char* json) {
  if (!gState) return;
  gState->setValue((const uint8_t*)json, strlen(json));
  if (gConnected) gState->notify();
}

void BleLink::notifyResult(const char* text) {
  if (!gResult) return;
  gResult->setValue((const uint8_t*)text, strlen(text));
  if (gConnected) gResult->notify();
}

void BleLink::setInfo(const char* json) {
  if (gInfo) gInfo->setValue((const uint8_t*)json, strlen(json));
}

bool BleLink::connected() const { return gConnected; }
bool BleLink::encrypted() const { return gEncrypted; }
uint16_t BleLink::mtu() const { return gMtu; }

bool BleLink::ensureAdvertising() {
  if (gConnected || !gServer) return false;
  NimBLEAdvertising* adv = NimBLEDevice::getAdvertising();
  if (adv->isAdvertising()) return false;
  adv->start();
  return true;
}

void BleLink::unpairAll() {
  if (gServer && gConnected) {
    for (uint16_t h : gServer->getPeerDevices()) gServer->disconnect(h);
  }
  NimBLEDevice::deleteAllBonds();
}
