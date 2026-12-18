// What the app schedules on the watch, as the stock commands set it: the
// five alarms (0D, labels in 1C), the move reminder (08), do not disturb
// (21) and the raise-to-wake window (1B). Kept in RAM only: the app sends
// all of it again after every connection.
//
// No hardware here: the main loop passes the time and today's steps in, so
// the host tests (test/test_schedule.c) can drive it.
#pragma once

#include "tl_common.h"
#include "wall_clock.h"

#define SCHEDULE_ALARMS       5
#define SCHEDULE_LABEL_LENGTH 12   // ASCII characters kept of an alarm's label

// Move reminder: within its window, on its days, a buzz when fewer than
// MOVE_MIN_STEPS were taken in the last MOVE_INTERVAL_MIN minutes.
#define MOVE_INTERVAL_MIN 60
#define MOVE_MIN_STEPS    50

enum schedule_event {
	SCHEDULE_NOTHING = 0,
	SCHEDULE_ALARM,
	SCHEDULE_MOVE,
};

void schedule_init(void);

// The stock packets, opcode first, as the app sends them.
void schedule_set_alarm(const u8 *data, int length);        // 0D
void schedule_set_alarm_label(const u8 *data, int length);  // 1C
void schedule_set_move(const u8 *data, int length);         // 08
void schedule_set_quiet(const u8 *data, int length);        // 21
void schedule_set_raise(const u8 *data, int length);        // 1B

// Call once at the start of every minute. Returns what's due now; for an
// alarm, *slot says which. An alarm set to ring once is switched off.
enum schedule_event schedule_minute(const wall_time_t *now, u32 steps_today, int *slot);

// The alarm's label, "" if it has none.
const char *schedule_alarm_label(int slot);

// Inside the do-not-disturb window: notifications neither buzz nor light the screen.
int schedule_quiet(const wall_time_t *now);

// Raise to wake is on, and now is inside its window.
int schedule_raise_allowed(const wall_time_t *now);
