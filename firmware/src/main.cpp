#include <Arduino.h>
#include <algorithm>
#include <esp_timer.h>
#include "board.h"
#include "bridge.h"

#if !CONFIG_IDF_TARGET_ESP32C3
#error "Build for ESP32-C3 only"
#endif

#ifdef PENDANT_BLE_DISCOVERY
#include <NimBLEDevice.h>
namespace {
class DiscoveryCallbacks : public NimBLEServerCallbacks {
    void onDisconnect(NimBLEServer *, NimBLEConnInfo &, int) override {
        NimBLEDevice::startAdvertising();
    }
} discovery;

// Public discovery only. Firmware deliberately exposes no device identifiers,
// state, control writes or user data until authenticated onboarding is ready.
void startDiscovery() {
    constexpr auto serviceId = "54ab0001-dc5b-4acb-81b9-5733af241aa5";
    constexpr auto versionId = "54ab0002-dc5b-4acb-81b9-5733af241aa5";
    if (!NimBLEDevice::init("Pendant")) return;
    auto *server = NimBLEDevice::createServer();
    if (!server) return;
    server->setCallbacks(&discovery, false);
    auto *service = server->createService(serviceId);
    if (!service) return;
    auto *version = service->createCharacteristic(versionId, NIMBLE_PROPERTY::READ);
    if (!version) return;
    version->setValue("1.0");
    service->start();
    auto *advertising = NimBLEDevice::getAdvertising();
    advertising->addServiceUUID(serviceId);
    advertising->setName("Pendant");
    advertising->start();
}
}
#endif

namespace {
bridge::Controller controller({"c3-usb", board::button >= 0, board::led >= 0, board::motor >= 0});
bridge::LineReader input;
char output[bridge::replySize];
size_t remaining = 0;
size_t sent = 0;
uint32_t queuedAt = 0;
bool releasedAfterBoot = false;

void updateHardware(uint32_t now) {
    const bool down = board::button >= 0 && digitalRead(board::button) == LOW;
    if (!down) releasedAfterBoot = true;
    const bool motor = controller.motorOn();
    controller.tick(now, down && releasedAfterBoot);
    if (board::motor >= 0 && motor != controller.motorOn())
        digitalWrite(board::motor, controller.motorOn());
}

void receive(uint64_t now) {
    // Bound per-tick work and process at most one complete request per pass.
    for (int budget = 128; budget > 0 && Serial.available() > 0; --budget) {
        const int byte = Serial.read();
        if (byte < 0) break;
        auto *line = input.push(byte, static_cast<uint32_t>(now));
        if (!line) continue;
        const bool led = controller.ledOn(), motor = controller.motorOn();
        remaining = controller.request(line, output, now, ESP.getFreeHeap());
        sent = 0;
        queuedAt = static_cast<uint32_t>(now);
        if (board::led >= 0 && led != controller.ledOn())
            digitalWrite(board::led, controller.ledOn() != board::ledActiveLow);
        if (board::motor >= 0 && motor != controller.motorOn())
            digitalWrite(board::motor, controller.motorOn());
        return;
    }
}

void transmit(uint32_t now) {
    if (now - queuedAt >= 1000) {
        remaining = 0;
        return;
    }
    const int space = Serial.availableForWrite();
    if (space <= 0) return;
    const size_t n = Serial.write(output + sent, std::min(remaining, static_cast<size_t>(space)));
    sent += n;
    remaining -= n;
}
}

void setup() {
    if (board::button >= 0) pinMode(board::button, INPUT_PULLUP);
    if (board::led >= 0) {
        pinMode(board::led, OUTPUT);
        digitalWrite(board::led, board::ledActiveLow);
    }
    if (board::motor >= 0) {
        pinMode(board::motor, OUTPUT);
        digitalWrite(board::motor, LOW);
    }
    Serial.setRxBufferSize(bridge::maxFrame + 64);
    Serial.setTxBufferSize(1024);
    Serial.begin(115200);
    Serial.setTxTimeoutMs(0);
#ifdef PENDANT_BLE_DISCOVERY
    startDiscovery();
#endif
    enableLoopWDT();
}

void loop() {
    const auto now = static_cast<uint64_t>(esp_timer_get_time()) / 1000;
    updateHardware(static_cast<uint32_t>(now));
    if (!remaining) receive(now);
    if (remaining) transmit(static_cast<uint32_t>(now));
    vTaskDelay(1);
}
