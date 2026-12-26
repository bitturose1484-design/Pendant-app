// No board, SDK or test framework required.
#include "bridge.h"
#include "board.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>

namespace {
bridge::Controller device({"c3-usb", true, true, true});
char line[1024];
char answer[bridge::replySize];

const char *makeLine(const char *type, int seq, const char *fields = "{}",
                     const char *id = nullptr) {
    char generated[24];
    snprintf(generated, sizeof(generated), "r%d", seq);
    const int n = snprintf(line, sizeof(line), "{\"v\":\"1.0\",\"deviceId\":\"c3-usb\","
        "\"id\":\"%s\",\"type\":\"%s\",\"ts\":1700000000000,\"seq\":%d,"
        "\"payload\":%s,\"error\":null,\"ack\":\"request\"}",
        id ? id : generated, type, seq, fields);
    assert(n > 0 && static_cast<size_t>(n) < sizeof(line));
    return line;
}

void expect(const char *key, uint64_t now = 200) {
    size_t n = device.request(line, answer, now, 41000);
    assert(n > 0 && n == strlen(answer) && answer[n - 1] == '\n');
    if (!strstr(answer, key)) {
        fprintf(stderr, "Expected %s in %s\n", key, answer);
        assert(false);
    }
}

void reject() {
    assert(!device.request(line, answer, 0, 0));
}

void checkFraming() {
    static bridge::LineReader reader;
    for (size_t i = 0; i < bridge::maxFrame; i++) assert(!reader.push('x', 0));
    assert(strlen(reader.push('\n', 1999)) == bridge::maxFrame);
    for (size_t i = 0; i <= bridge::maxFrame; i++) assert(!reader.push('x', 0));
    assert(!reader.push('\n', 1));
    reader.push('x', 2);
    assert(!reader.push('\n', 2002));
    reader.push(0, 2003);
    reader.push('x', 2004);
    assert(!reader.push('\n', 2005));
    reader.push('y', 2006);
    assert(!strcmp(reader.push('\n', 2007), "y"));
}

void checkEnvelope() {
    makeLine("ping", 0);
    reject();
    makeLine("ping", 2, "{}", "bad.id");
    reject();
    makeLine("ping", 2);
    strcat(line, "{}");
    reject();
    makeLine("ping", 2);
    *strstr(line, "c3-usb") = 'd';
    reject();
    makeLine("ping", 2);
    *strstr(line, "1.0") = '2';
    reject();
    makeLine("vibrate", 2, "{\"durationMs\":01}");
    reject();
    makeLine("vibrate", 2, "{\"durationMs\":1001}");
    reject();
    makeLine("vibrate", 2, "{\"durationMs\":10.5}");
    reject();
    makeLine("controls.set", 2, "{\"led\":true,\"led\":false}");
    reject();
    makeLine("controls.set", 2, "{\"led\":1}");
    reject();
    makeLine("status.get", 2);
    expect("\"simulated\":false");
    assert(strstr(answer, "\"hardware\":[\"button\",\"led\",\"motor\"]"));
    assert(strstr(answer, "\"freeHeap\":41000"));
    expect("DUPLICATE");
    makeLine("ping", 1);
    expect("SEQUENCE");
    makeLine("ping", 3);
    expect("\"type\":\"pong\"");
    makeLine("ping", 4, "{}", "r2");
    expect("DUPLICATE");
    bridge::Controller empty({"c3-usb", false, false, false});
    makeLine("status.get", 4);
    assert(empty.request(line, answer, 0, 50000));
    assert(strstr(answer, "\"hardware\":[]") && strstr(answer, "\"led\":null"));
    makeLine("controls.set", 5, "{\"led\":true}");
    assert(empty.request(line, answer, 0, 50000));
    assert(strstr(answer, "UNSUPPORTED"));
}

void checkControls() {
    makeLine("controls.set", 4, "{\"led\":true}");
    expect("FORBIDDEN");
    device.tick(100, true);
    device.tick(134, true);
    makeLine("controls.set", 5, "{\"led\":true}");
    expect("FORBIDDEN", 134);
    device.tick(135, true);
    makeLine("controls.set", 6, "{\"led\":true,\"muted\":false}");
    expect("FORBIDDEN", 135);
    assert(!device.ledOn());
    makeLine("controls.set", 7, "{\"led\":true}");
    expect("\"led\":true");
    assert(device.ledOn());
    makeLine("vibrate", 8, "{\"durationMs\":100}");
    expect("FORBIDDEN");
    device.tick(300, false);
    device.tick(335, false);
    device.tick(400, true);
    device.tick(435, true);
    device.tick(5435, true);
    makeLine("vibrate", 9, "{\"durationMs\":100}");
    expect("FORBIDDEN", 5435);
    device.tick(5500, false);
    device.tick(5535, false);
    device.tick(UINT32_MAX - 90, true);
    device.tick(UINT32_MAX - 55, true);
    makeLine("vibrate", 10, "{\"durationMs\":100}");
    expect("\"ack\":\"ok\"", UINT32_MAX - 50);
    assert(device.motorOn());
    device.tick(48, true);
    assert(device.motorOn());
    device.tick(49, true);
    assert(!device.motorOn());
    expect("DUPLICATE", UINT64_C(4294967400));
    assert(!device.motorOn());
}
}

int main() {
    checkFraming();
    checkEnvelope();
    checkControls();
    puts("PASS framing, envelope validation/replay, physical controls and rollover");
}
