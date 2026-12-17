// Counts steps from accelerometer samples (accel.h), 50 a second.
//
// Each step is a swing of the acceleration's size above and below its
// running average. A swing counts only as part of a walk: steps 0.25-2 s
// apart, and at least PEDOMETER_RUN of them in a row before any count (then
// they all count at once). That keeps taps, arm waves and the odd bump out.
#pragma once

#include "tl_common.h"

#define PEDOMETER_RUN 8

void pedometer_reset(void);

// Feeds one sample in milli-g. Returns the steps it confirmed: usually 0
// or 1, PEDOMETER_RUN when a walk is first recognised.
int pedometer_add(int x, int y, int z);
