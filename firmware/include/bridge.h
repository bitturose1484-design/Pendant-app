#pragma once

#include <stddef.h>
#include <stdint.h>

namespace bridge {
constexpr size_t maxFrame = 4096;
constexpr size_t replySize = 640;

// A dropped frame must be discarded through LF. Never execute a valid suffix.
class LineReader {
    char data_[maxFrame + 1];
    size_t size_ = 0;
    uint32_t started_ = 0;
    bool dropping_ = false;
public:
    const char *push(int byte, uint32_t now);
};

struct Profile {
    const char *deviceId;
    bool button;
    bool led;
    bool motor;
};

class Controller {
    Profile profile_;
    uint32_t lastSeq_ = 0;
    char recentIds_[16][65] = {};
    size_t nextId_ = 0;
    bool led_ = false;
    bool active_ = false;
    uint32_t motorStart_ = 0;
    uint32_t duration_ = 0;
    bool pressed_ = false;
    bool raw_ = false;
    bool authorized_ = false;
    uint32_t changed_ = 0;
    uint32_t pressTime_ = 0;
    bool seen(const char *id) const;
public:
    explicit Controller(Profile profile) : profile_(profile) {}
    bool ledOn() const { return led_; }
    bool motorOn() const { return active_; }
    void tick(uint32_t nowMs, bool buttonDown);
    // Zero means no safe reply could be formed. Call tick before dispatch.
    size_t request(const char *line, char (&reply)[replySize], uint64_t uptimeMs,
                   uint32_t freeHeap);
};
}
