// The vibration motor on PA5, driven as the stock firmware 2806 drives it:
// high (with the 10 kΩ pull-up) runs it, low (with the 100 kΩ pull-down)
// stops it. A pattern is `count` buzzes of `on_ms` with `off_ms` between.
#pragma once

#include "tl_common.h"

// The stock firmware's patterns, from its 40 ms vibration tick.
#define MOTOR_TAP          1, 120, 880     // a message
#define MOTOR_CALL         6, 200, 2200    // a phone call
#define MOTOR_FIND         10, 320, 1680   // "find my watch", about 20 s
#define MOTOR_ALARM        10, 320, 1680   // an alarm (stock screen 34): as "find my watch"
#define MOTOR_MOVE         3, 320, 1280    // the move reminder (stock screen 39)

void motor_init(void);

// Starts a pattern, replacing the one running.
void motor_pattern(int count, int on_ms, int off_ms);

void motor_stop(void);

// Call on every main-loop pass.
void motor_poll(void);

// 1 while a pattern is playing.
int motor_running(void);
