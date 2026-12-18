// Raise to wake: spots the wrist being turned to look at the watch, from
// the accelerometer samples the step counter already reads (50 a second).
//
// The screen has to have faced sideways for a moment (the arm hanging or
// swinging), then turn to face up or down within RAISE_TURN_MS and stay
// there for RAISE_HOLD_MS. Lying flat on a table never counts: nothing
// turns. Either face counts while it isn't known which way up the chip is
// mounted (reply 72 shows the latest sample).
//
// No hardware here: test/test_raise.c drives it.
#pragma once

#include "tl_common.h"

#define RAISE_SAMPLE_MS    20    // 50 samples a second
#define RAISE_SIDEWAYS_MG  500   // |z| under this: the screen faces sideways
#define RAISE_FACING_MG    750   // |z| over this: it faces up or down
#define RAISE_SIDEWAYS_MS  500   // sideways for this long first
#define RAISE_TURN_MS      1500  // then facing within this
#define RAISE_HOLD_MS      200   // and held for this

void raise_reset(void);

// Feeds one sample, in milli-g. Returns 1 when it completes a raise.
int raise_add(s16 x, s16 y, s16 z);
