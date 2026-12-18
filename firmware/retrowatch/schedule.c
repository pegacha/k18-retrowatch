// What the app schedules on the watch. See schedule.h.

#include "schedule.h"

#define MINUTES_PER_DAY (24 * 60)

typedef struct {
	u8 on;
	u16 start;  // minutes since midnight
	u16 end;    // the first minute after the window; equal to start: all day
} window_t;

typedef struct {
	u8 on;
	u8 once;  // rings once, then switches off
	u8 days;  // bit 0 Sunday to bit 6 Saturday
	u8 hour;
	u8 minute;
	char label[SCHEDULE_LABEL_LENGTH + 1];
} alarm_t;

// Reminders at set times of the day.
typedef struct {
	u8 on;
	u8 count;
	u16 minutes[SCHEDULE_WATER_TIMES];  // minutes since midnight
} daily_t;

static alarm_t alarms[SCHEDULE_ALARMS];
static daily_t water;
static daily_t breathing;
static window_t move_window;
static u8 move_days;
static window_t quiet_window;
static window_t raise_window;

// The move reminder's count: minutes in its window since the last check
// (-1 outside it), and today's steps at that check.
static int move_minutes;
static u32 move_steps_then;

void schedule_init(void)
{
	memset(alarms, 0, sizeof alarms);
	memset(&water, 0, sizeof water);
	memset(&breathing, 0, sizeof breathing);
	memset(&move_window, 0, sizeof move_window);
	memset(&quiet_window, 0, sizeof quiet_window);
	memset(&raise_window, 0, sizeof raise_window);
	move_days = 0;
	move_minutes = -1;
	move_steps_then = 0;
}

static int valid_time(int hour, int minute)
{
	return hour <= 23 && minute <= 59;
}

// A window as the app sends it: on/off, then start hour and minute, end hour
// and minute. Returns 0 and leaves the window alone if a time is out of range.
static int read_window(window_t *out, int on, const u8 *times)
{
	if (!valid_time(times[0], times[1]) || !valid_time(times[2], times[3])) {
		return 0;
	}
	out->on = on != 0;
	out->start = times[0] * 60 + times[1];
	out->end = times[2] * 60 + times[3];
	return 1;
}

static int minute_of_day(const wall_time_t *now)
{
	return now->hour * 60 + now->minute;
}

static int inside(const window_t *window, const wall_time_t *now)
{
	if (!window->on) {
		return 0;
	}
	int t = minute_of_day(now);
	if (window->start == window->end) {
		return 1;
	}
	if (window->start < window->end) {
		return t >= window->start && t < window->end;
	}
	return t >= window->start || t < window->end;  // over midnight
}

// ---------------------------------------------------------------------------
// The packets.

// 0D slot type hour minute, then a flag per day (Sunday first), then "once".
// Type 0 is off, 1 a plain alarm, 2 one with a label (sent next, in 1C).
void schedule_set_alarm(const u8 *data, int length)
{
	if (length < 13 || data[1] >= SCHEDULE_ALARMS || !valid_time(data[3], data[4])) {
		return;
	}
	alarm_t *alarm = &alarms[data[1]];
	alarm->on = data[2] != 0;
	alarm->hour = data[3];
	alarm->minute = data[4];
	alarm->days = 0;
	for (int day = 0; day < 7; ++day) {
		if (data[5 + day]) {
			alarm->days |= 1 << day;
		}
	}
	alarm->once = data[12] != 0 || alarm->days == 0;
	if (data[2] != 2) {
		alarm->label[0] = 0;
	}
}

// 1C slot, then the label in UTF-16 big-endian after a byte-order mark. Only
// ASCII is kept (the watch's font has nothing else); other characters show
// as '?'.
void schedule_set_alarm_label(const u8 *data, int length)
{
	if (length < 2 || data[1] >= SCHEDULE_ALARMS) {
		return;
	}
	char *out = alarms[data[1]].label;
	int i = 2;
	if (length >= 4 && data[2] == 0xFE && data[3] == 0xFF) {
		i = 4;
	}
	int kept = 0;
	for (; i + 1 < length && kept < SCHEDULE_LABEL_LENGTH; i += 2) {
		u16 c = (data[i] << 8) | data[i + 1];
		if (c == 0) {
			break;
		}
		out[kept++] = c >= 0x20 && c <= 0x7E ? (char)c : '?';
	}
	out[kept] = 0;
}

// 08, four bytes the vendor app always sends (8 7 0 0), the window's times,
// on/off, then the days as bits, Sunday in bit 0.
void schedule_set_move(const u8 *data, int length)
{
	if (length < 11 || !read_window(&move_window, data[9], data + 5)) {
		return;
	}
	move_days = data[10] & 0x7F;
}

// 21 on/off, then the window's times.
void schedule_set_quiet(const u8 *data, int length)
{
	if (length >= 6) {
		read_window(&quiet_window, data[1], data + 2);
	}
}

// 1B on/off, then the window's times.
void schedule_set_raise(const u8 *data, int length)
{
	if (length >= 6) {
		read_window(&raise_window, data[1], data + 2);
	}
}

// After the kind byte and on/off, up to `max` times as (hour + 128, minute);
// the first pair without the 128 ends the list.
static void read_daily(daily_t *out, const u8 *data, int length, int max)
{
	out->on = data[2] != 0;
	out->count = 0;
	for (int i = 3; i + 1 < length && out->count < max; i += 2) {
		int hour = data[i] - 128;
		if (data[i] < 128 || !valid_time(hour, data[i + 1])) {
			break;
		}
		out->minutes[out->count++] = hour * 60 + data[i + 1];
	}
}

// 27 00 on, then the times. 27 01 asks for drinking records instead: none here.
void schedule_set_water(const u8 *data, int length)
{
	if (length >= 3 && data[1] == 0) {
		read_daily(&water, data, length, SCHEDULE_WATER_TIMES);
	}
}

// 31 01 on, then the times. 31 00 asks for breathing records instead.
void schedule_set_breathing(const u8 *data, int length)
{
	if (length >= 3 && data[1] == 1) {
		read_daily(&breathing, data, length, SCHEDULE_BREATH_TIMES);
	}
}

// ---------------------------------------------------------------------------

static int daily_due(const daily_t *daily, const wall_time_t *now)
{
	if (!daily->on) {
		return 0;
	}
	int t = minute_of_day(now);
	for (int i = 0; i < daily->count; ++i) {
		if (daily->minutes[i] == t) {
			return 1;
		}
	}
	return 0;
}

static int alarm_due(alarm_t *alarm, const wall_time_t *now)
{
	if (!alarm->on || alarm->hour != now->hour || alarm->minute != now->minute) {
		return 0;
	}
	if (alarm->once) {
		alarm->on = 0;
		return 1;
	}
	return (alarm->days >> now->weekday) & 1;
}

static int move_due(const wall_time_t *now, u32 steps_today)
{
	int counting = inside(&move_window, now) && ((move_days >> now->weekday) & 1);
	if (!counting) {
		move_minutes = -1;
		return 0;
	}
	if (move_minutes < 0) {
		move_minutes = 0;
		move_steps_then = steps_today;
		return 0;
	}
	if (++move_minutes < MOVE_INTERVAL_MIN) {
		return 0;
	}
	// Today's count starts again at midnight.
	u32 taken = steps_today >= move_steps_then ? steps_today - move_steps_then : steps_today;
	move_minutes = 0;
	move_steps_then = steps_today;
	return taken < MOVE_MIN_STEPS;
}

enum schedule_event schedule_minute(const wall_time_t *now, u32 steps_today, int *slot)
{
	int ringing = -1;
	for (int i = 0; i < SCHEDULE_ALARMS; ++i) {
		if (alarm_due(&alarms[i], now) && ringing < 0) {
			ringing = i;
		}
	}
	// Counted every minute, so an alarm in the same minute doesn't upset it.
	int move = move_due(now, steps_today);
	if (ringing >= 0) {
		*slot = ringing;
		return SCHEDULE_ALARM;
	}
	if (schedule_quiet(now)) {
		return SCHEDULE_NOTHING;
	}
	if (move) {
		return SCHEDULE_MOVE;
	}
	if (daily_due(&water, now)) {
		return SCHEDULE_WATER;
	}
	if (daily_due(&breathing, now)) {
		return SCHEDULE_BREATHE;
	}
	return SCHEDULE_NOTHING;
}

const char *schedule_alarm_label(int slot)
{
	return slot >= 0 && slot < SCHEDULE_ALARMS ? alarms[slot].label : "";
}

int schedule_quiet(const wall_time_t *now)
{
	return inside(&quiet_window, now);
}

int schedule_raise_allowed(const wall_time_t *now)
{
	return inside(&raise_window, now);
}
