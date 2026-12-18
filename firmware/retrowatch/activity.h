// Today's steps: the accelerometer (accel.h) read a few times a second into
// the step counter (pedometer.h). The count starts again at midnight once
// the app has set the clock. Kept in RAM: a restart starts it at 0.
#pragma once

#include "tl_common.h"

void activity_init(void);

// Call on every main-loop pass.
void activity_poll(void);

u32 activity_steps_today(void);

// 1 once after the wrist was raised to look (raise.h), whatever the settings.
int activity_take_raise(void);

// The latest accelerometer sample, x, y and z in milli-g.
void activity_latest_sample(s16 out[3]);

// The system tick at which the next accelerometer read is due.
u32 activity_next_read(void);

// 1 if the accelerometer answered and is counting.
int activity_sensor_working(void);
