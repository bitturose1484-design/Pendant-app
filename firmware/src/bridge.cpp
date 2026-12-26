#include "bridge.h"
#include <stdio.h>
#include <string.h>

namespace bridge {
const char *LineReader::push(int byte, uint32_t now) {
    if (size_ && now - started_ >= 2000) dropping_ = true;
    if (byte == '\n') {
        const bool complete = !dropping_ && size_;
        data_[size_] = '\0';
        size_ = 0;
        dropping_ = false;
        return complete ? data_ : nullptr;
    }
    if (!size_) started_ = now;
    if (byte <= 0 || byte > 127 || size_ == maxFrame) dropping_ = true;
    if (!dropping_) data_[size_++] = static_cast<char>(byte);
    return nullptr;
}

namespace {
// This firmware accepts a deliberately narrow JSON profile. Every key/value is
// ASCII, strings have no escapes, integers are unsigned, nesting is fixed at 2.
// Keep the parser nonrecursive and bounded, including duplicate key checks.
class Reader {
    const char *p_;
    void spaces() {
        while (*p_ == ' ' || *p_ == '\r' || *p_ == '\t') ++p_;
    }
public:
    explicit Reader(const char *s) : p_(s) {}
    bool take(char c) {
        spaces();
        if (*p_ != c) return false;
        ++p_;
        return true;
    }
    bool literal(const char *s) {
        spaces();
        const size_t n = strlen(s);
        if (strncmp(p_, s, n)) return false;
        p_ += n;
        return true;
    }
    template<size_t N>
    bool token(char (&out)[N], bool dot = false) {
        if (!take('"')) return false;
        size_t i = 0;
        while (*p_ != '"') {
            const char c = *p_;
            const bool valid = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') ||
                (c >= '0' && c <= '9') || c == '_' || c == '-' || (dot && c == '.');
            if (!valid || i + 1 >= N) return false;
            out[i++] = *p_++;
        }
        out[i] = '\0';
        ++p_;
        return i > 0;
    }
    bool number(uint64_t &value, uint64_t limit) {
        spaces();
        if (*p_ < '0' || *p_ > '9') return false;
        value = 0;
        if (*p_ == '0') {
            ++p_;
            return true;
        }
        while (*p_ >= '0' && *p_ <= '9') {
            const uint64_t digit = *p_++ - '0';
            if (value > (limit - digit) / 10) return false;
            value = value * 10 + digit;
        }
        return true;
    }
    bool boolean(bool &value) {
        if (literal("true")) { value = true; return true; }
        if (literal("false")) { value = false; return true; }
        return false;
    }
    template<size_t N>
    int key(const char *const (&names)[N], unsigned &seen) {
        char name[16];
        if (!token(name) || !take(':')) return -1;
        for (size_t i = 0; i < N; ++i) {
            if (strcmp(name, names[i])) continue;
            if (seen & (1u << i)) return -1;
            seen |= 1u << i;
            return static_cast<int>(i);
        }
        return -1;
    }
};

enum Field { LED = 1, DURATION = 2, MUTED = 4, VOLUME = 8 };
struct Request {
    char id[65], type[32];
    uint64_t seq, duration;
    bool led, muted;
    unsigned fields = 0;

    bool payload(Reader &r) {
        static const char *const keys[] = {"led", "durationMs", "muted", "volume"};
        if (!r.take('{')) return false;
        if (r.take('}')) return true;
        do {
            uint64_t volume;
            switch (r.key(keys, fields)) {
                case 0: if (!r.boolean(led)) return false; break;
                case 1: if (!r.number(duration, 1000) || duration < 10) return false; break;
                case 2: if (!r.boolean(muted)) return false; break;
                case 3: if (!r.number(volume, 100)) return false; break;
                default: return false;
            }
        } while (r.take(','));
        return r.take('}');
    }

    bool parse(const char *line, const char *deviceId) {
        static const char *const keys[] = {
            "v", "deviceId", "id", "type", "ts", "seq", "payload", "error", "ack"
        };
        Reader r(line);
        unsigned seen = 0;
        if (!r.take('{')) return false;
        do {
            char device[65];
            uint64_t ts;
            switch (r.key(keys, seen)) {
                case 0: if (!r.literal("\"1.0\"")) return false; break;
                case 1: if (!r.token(device) || strcmp(device, deviceId)) return false; break;
                case 2: if (!r.token(id)) return false; break;
                case 3: if (!r.token(type, true)) return false; break;
                case 4: if (!r.number(ts, 9007199254740991ULL)) return false; break;
                case 5: if (!r.number(seq, 2147483647) || !seq) return false; break;
                case 6: if (!payload(r)) return false; break;
                case 7: if (!r.literal("null")) return false; break;
                case 8: if (!r.literal("\"request\"")) return false; break;
                default: return false;
            }
        } while (r.take(','));
        return seen == 0x1ff && r.take('}') && r.take('\0');
    }
};
}

void Controller::tick(uint32_t now, bool buttonDown) {
    if (active_ && now - motorStart_ >= duration_) active_ = false;
    if (authorized_ && now - pressTime_ >= 5000) authorized_ = false;
    if (!profile_.button) return;
    if (raw_ != buttonDown) {
        changed_ = now;
        raw_ = buttonDown;
    }
    if (pressed_ != raw_ && now - changed_ >= 35) {
        pressed_ = raw_;
        if (pressed_) {
            authorized_ = true;
            pressTime_ = now;
        }
    }
}

bool Controller::seen(const char *id) const {
    for (const auto &recent : recentIds_) if (!strcmp(id, recent)) return true;
    return false;
}

size_t Controller::request(const char *line, char (&reply)[replySize],
                           uint64_t uptimeMs, uint32_t freeHeap) {
    Request req;
    if (!req.parse(line, profile_.deviceId)) return 0;
    const char *error = nullptr;
    const bool ping = !strcmp(req.type, "ping");
    if (seen(req.id)) error = "DUPLICATE";
    else if (req.seq <= lastSeq_) error = "SEQUENCE";
    else {
        lastSeq_ = static_cast<uint32_t>(req.seq);
        strcpy(recentIds_[nextId_], req.id); // id and destination both bounded at 65
        nextId_ = (nextId_ + 1) % 16;
        if (ping || !strcmp(req.type, "status.get")) {
            if (req.fields) error = "INVALID_PAYLOAD";
        } else if (!strcmp(req.type, "controls.set")) {
            if (req.fields & MUTED && !req.muted) error = "FORBIDDEN";
            else if (req.fields != LED || !profile_.led) error = "UNSUPPORTED";
            else if (!authorized_) error = "FORBIDDEN";
            else {
                led_ = req.led;
                authorized_ = false;
            }
        } else if (!strcmp(req.type, "vibrate")) {
            if (req.fields != DURATION) error = "INVALID_PAYLOAD";
            else if (!profile_.motor) error = "UNSUPPORTED";
            else if (!authorized_) error = "FORBIDDEN";
            else if (active_) error = "BUSY";
            else {
                authorized_ = false;
                motorStart_ = static_cast<uint32_t>(uptimeMs);
                duration_ = static_cast<uint32_t>(req.duration);
                active_ = true;
            }
        } else error = "UNSUPPORTED";
    }

    char payload[300] = "{}";
    if (!error && !ping) {
        const int n = snprintf(payload, sizeof(payload),
            "{\"simulated\":false,\"firmware\":\"c3-0.1.0\",\"hardware\":[%s%s%s],"
            "\"freeHeap\":%lu,\"uptimeMs\":%llu,\"led\":%s}",
            profile_.button ? "\"button\"" : "", profile_.led ? ",\"led\"" : "",
            profile_.motor ? ",\"motor\"" : "", static_cast<unsigned long>(freeHeap),
            static_cast<unsigned long long>(uptimeMs),
            profile_.led ? (led_ ? "true" : "false") : "null");
        if (n < 0 || static_cast<size_t>(n) >= sizeof(payload)) return 0;
    }
    const int n = snprintf(reply, sizeof(reply),
        "{\"v\":\"1.0\",\"deviceId\":\"%s\",\"id\":\"%s\",\"type\":\"%s\","
        "\"ts\":0,\"seq\":%lu,\"payload\":%s,\"error\":%s%s%s,\"ack\":\"%s\"}\n",
        profile_.deviceId, req.id, error ? "error" : (ping ? "pong" : "status"),
        static_cast<unsigned long>(req.seq), payload, error ? "\"" : "",
        error ? error : "null", error ? "\"" : "", error ? "error" : "ok");
    return n > 0 && static_cast<size_t>(n) < sizeof(reply) ? static_cast<size_t>(n) : 0;
}
}
