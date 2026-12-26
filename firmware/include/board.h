#pragma once

// These are GPIO numbers. Do not assign a pin before checking the actual board.
#ifndef PENDANT_BUTTON_PIN
#define PENDANT_BUTTON_PIN -1
#endif
#ifndef PENDANT_LED_PIN
#define PENDANT_LED_PIN -1
#endif
#ifndef PENDANT_MOTOR_PIN
#define PENDANT_MOTOR_PIN -1
#endif
#ifndef PENDANT_LED_ACTIVE_LOW
#define PENDANT_LED_ACTIVE_LOW 0
#endif

namespace board {
constexpr int button = PENDANT_BUTTON_PIN;
constexpr int led = PENDANT_LED_PIN;
constexpr int motor = PENDANT_MOTOR_PIN;
constexpr bool ledActiveLow = PENDANT_LED_ACTIVE_LOW;

// Conservative subset. Reserve straps, flash, USB and UART0.
constexpr bool allowed(int pin) {
    return pin == -1 || pin == 0 || pin == 1 || (pin >= 3 && pin <= 7) || pin == 10;
}
static_assert(allowed(button) && allowed(led) && allowed(motor), "Reserved or invalid GPIO");
static_assert(button < 0 || (button != led && button != motor), "Button pin conflict");
static_assert(led < 0 || led != motor, "LED/motor pin conflict");
static_assert(button >= 0 || (motor < 0 && led < 0), "Controls require a physical button");
}
