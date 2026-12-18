// What the watch shows. See screens.h.

#include "screens.h"

#include "activity.h"
#include "battery.h"
#include "bluetooth.h"
#include "commands.h"
#include "drivers.h"
#include "face.h"
#include "face_builtin.h"
#include "heart.h"
#include "inputs.h"
#include "lcd.h"
#include "messages.h"
#include "motor.h"
#include "power.h"
#include "schedule.h"
#include "stack/ble/ble.h"
#include "update_gate.h"
#include "update_progress.h"
#include "version.h"
#include "watchdog_ctl.h"
#include "wall_clock.h"
#include "weather.h"

#define LIT_DEFAULT_MS  10000   // until the app sets the screen-on time
#define LIT_MIN_S       5       // the stock firmware shows less as 5
#define LIT_MAX_S       30
#define CHARGING_SHOWN_US 3000000  // the bolt, after being put on the charger
#define REMINDER_SHOWN_US 6000000  // a reminder, or the phone lost
#define DRAW_EVERY_US   100000

#define BACKGROUND      LCD_BLACK
#define TEXT            LCD_WHITE
#define ACCENT          LCD_YELLOW
#define DIM             LCD_GREY

// Message text: 13 characters a line at scale 2, 3 lines a page.
#define MESSAGE_COLUMNS 13
#define MESSAGE_ROWS    3
#define MESSAGE_TOP     26
#define MESSAGE_LINE    17

// The info screen: 8 lines in the small font.
#define INFO_LINES      8
#define INFO_TOP        3
#define INFO_LINE       9

// Each text on screen is a field: it's only redrawn when its text changes.
// The update screen: a title, what's happening, a bar, how to cancel.
#define UPDATE_STALLED_US      3000000   // no packet for this long: waiting for the phone
#define UPDATE_RESULT_SHOWN_US 10000000  // how long the result stays up, if the SDK doesn't restart
#define UPDATE_RESULT_HOLD_US  2000000   // how long the result shows before the SDK restarts
#define UPDATE_HOLD_STEP_US    500000    // well inside the 3 s watchdog
#define UPDATE_BAR_X           8
#define UPDATE_BAR_Y           46
#define UPDATE_BAR_WIDTH       (LCD_WIDTH - 2 * UPDATE_BAR_X)
#define UPDATE_BAR_HEIGHT      8

// The app's notification type for a phone call (NotificationType.CALL).
#define MESSAGE_TYPE_CALL 1

#define MAX_FIELDS      8   // the info screen's lines, the most any screen uses
#define MAX_FIELD_TEXT  27

enum screen {
	SCREEN_CLOCK = 0,
	SCREEN_HEART,
	SCREEN_MESSAGE,
	SCREEN_MUSIC,
	SCREEN_FIND_PHONE,
	SCREEN_INFO,
	SCREEN_COUNT,
};

static restore_report_t *restore_report;
static enum screen current;
static int lit;
static u32 lit_ms = LIT_DEFAULT_MS;
static u32 lit_since;
static u32 last_draw;
// Alerts stay until dismissed: "find my watch" until the app or an input
// stops it, an alarm until an input or the end of its buzzing.
static int finding;
static int ringing;
static int alarm_wanted = -1;  // the slot of an alarm due, from the main loop
static enum schedule_event reminder_wanted;
static int phone_lost_wanted;
static int phone_ringing;      // "find my phone" started from the watch
static enum music_key music_toggle = MUSIC_PAUSE;  // what a touch sends next
static int wake_wanted;
// Overlays show for a set time, then what was showing comes back: the
// charging bolt, the reminders and "phone lost".
static int overlay_shown;
static const char *overlay_small;  // the two lines of a text overlay
static const char *overlay_large;
static u32 overlay_since;
static u32 overlay_us;
static int find_wanted;
static int find_changed;
static int twelve_hour;
static int message_page;
static int background_changed;
static int display_setup_wanted;
static int updating;
static int update_result_shown;
static u32 update_result_since;
static int update_bar_drawn;
static char shown[MAX_FIELDS][MAX_FIELD_TEXT + 1];

static void update_find(void);

// ---------------------------------------------------------------------------
// Small text helpers: no printf in this firmware.

static char *add_text(char *out, const char *text)
{
	while (*text) {
		*out++ = *text++;
	}
	*out = 0;
	return out;
}

static char *add_two_digits(char *out, u32 value)
{
	*out++ = '0' + value / 10 % 10;
	*out++ = '0' + value % 10;
	*out = 0;
	return out;
}

static char *add_number(char *out, u32 value)
{
	char digits[10];
	int count = 0;
	do {
		digits[count++] = '0' + value % 10;
		value /= 10;
	} while (value);
	while (count) {
		*out++ = digits[--count];
	}
	*out = 0;
	return out;
}

// ---------------------------------------------------------------------------
// Drawing.

// Draws text in field `slot` if it differs from what's there. A shorter text
// is padded with spaces so the old one is fully covered.
static void draw_field(int slot, int x, int y, const char *text, u16 colour, int scale)
{
	char padded[MAX_FIELD_TEXT + 1];
	int length = 0;
	while (text[length] && length < MAX_FIELD_TEXT) {
		padded[length] = text[length];
		++length;
	}
	int old_length = 0;
	while (shown[slot][old_length]) {
		++old_length;
	}
	while (length < old_length) {
		padded[length++] = ' ';
	}
	padded[length] = 0;

	if (memcmp(padded, shown[slot], length + 1) != 0) {
		lcd_draw_text(x, y, padded, colour, BACKGROUND, scale);
		memcpy(shown[slot], padded, length + 1);
	}
}

static void clear_screen(void)
{
	lcd_clear(current == SCREEN_CLOCK ? face_background() : BACKGROUND);
	memset(shown, 0, sizeof shown);
}

static int centred(int characters, int scale)
{
	return (LCD_WIDTH - characters * LCD_CHAR_WIDTH * scale) / 2;
}

// The clock screen is the face: everything on it comes from here.
static void face_values(face_values_t *values)
{
	wall_time_t now;
	wall_clock_split(wall_clock_seconds(), &now);
	int hour = now.hour;
	if (twelve_hour) {
		hour = hour % 12 == 0 ? 12 : hour % 12;
	}
	values->hour = hour;
	values->minute = now.minute;
	values->second = now.second;
	values->month = now.month;
	values->day = now.day;
	values->steps = activity_steps_today();
	values->battery = battery_percent();
	values->bluetooth = bluetooth_connected();
	values->charging = inputs_charging();
	values->has_weather = weather_known();
	values->weather = weather_code();
	values->celsius = weather_celsius();
	values->fahrenheit = weather_fahrenheit();
}

static void draw_clock(int everything)
{
	face_values_t values;
	face_values(&values);
	face_draw(&values, everything);
}

// Copies the next line of `text` from `start` into `line` (up to `columns`
// characters, broken at a space where it can be) and returns where the line
// after it starts.
static int next_line(const char *text, int start, char *line, int columns)
{
	while (text[start] == ' ') {
		++start;
	}
	int length = 0;
	while (text[start + length] && length < columns) {
		++length;
	}
	if (text[start + length] && text[start + length] != ' ') {
		int space = length;
		while (space > 0 && text[start + space] != ' ') {
			--space;
		}
		if (space > 0) {
			length = space;
		}
	}
	memcpy(line, text + start, length);
	line[length] = 0;
	return start + length;
}

static int count_pages(const char *text)
{
	char line[MESSAGE_COLUMNS + 1];
	int lines = 0;
	int start = 0;
	for (;;) {
		start = next_line(text, start, line, MESSAGE_COLUMNS);
		if (!line[0]) {
			break;
		}
		++lines;
	}
	return lines == 0 ? 1 : (lines + MESSAGE_ROWS - 1) / MESSAGE_ROWS;
}

static void draw_message(void)
{
	const message_t *message = messages_latest();
	if (!message) {
		draw_field(0, 4, 4, "MESSAGES", ACCENT, 2);
		draw_field(2, 4, MESSAGE_TOP, "NONE YET", TEXT, 2);
		return;
	}

	int pages = count_pages(message->text);
	if (message_page >= pages) {
		message_page = 0;
	}
	char page_text[MAX_FIELD_TEXT + 1];
	char *end = add_number(page_text, message_page + 1);
	end = add_text(end, "/");
	add_number(end, pages);

	draw_field(0, 4, 4, messages_type_name(message->type), ACCENT, 2);
	draw_field(1, LCD_WIDTH - 5 * LCD_CHAR_WIDTH - 4, 8, page_text, DIM, 1);

	int start = 0;
	char line[MESSAGE_COLUMNS + 1];
	for (int i = 0; i < message_page * MESSAGE_ROWS; ++i) {
		start = next_line(message->text, start, line, MESSAGE_COLUMNS);
	}
	for (int row = 0; row < MESSAGE_ROWS; ++row) {
		start = next_line(message->text, start, line, MESSAGE_COLUMNS);
		draw_field(2 + row, 4, MESSAGE_TOP + row * MESSAGE_LINE, line, TEXT, 2);
	}
}

static void draw_info_line(int row, const char *text)
{
	draw_field(row, 4, INFO_TOP + row * INFO_LINE, text, row == 0 ? ACCENT : TEXT, 1);
}

// Built and drawn a line at a time: one line's buffer on the stack, not all
// eight (the stack is short; see stack_check.h).
static void draw_info(void)
{
	char line[MAX_FIELD_TEXT + 1];
	char *end;

	end = add_text(line, "RETROWATCH VERSION ");
	add_number(end, FIRMWARE_VERSION);
	draw_info_line(0, line);

	if (restore_report->state == RESTORE_DONE) {
		add_text(line, "ON TRIAL: RESTART ENDS");
	} else if (restore_report->state == RESTORE_KEPT) {
		add_text(line, "KEPT");
	} else {
		end = add_text(line, "RESTORE FAILED, ERROR ");
		add_number(end, restore_report->error);
	}
	draw_info_line(1, line);

	if (update_gate_state() == GATE_PREPARING) {
		end = add_text(line, "ERASING ");
		add_number(end, update_gate_sectors_done() * 100 / update_gate_sector_count());
	} else if (update_gate_allowed()) {
		add_text(line, "UPDATES ON");
	} else {
		add_text(line, power_sleeps_when_idle() ? "SLEEP ON" : "SLEEP OFF");
	}
	draw_info_line(2, line);

	end = add_text(line, bluetooth_connected() ? "LINK ON" : "LINK OFF");
	add_text(end, inputs_charging() ? "  CHARGER ON" : "  CHARGER OFF");
	draw_info_line(3, line);

	end = add_text(line, inputs_button_down() ? "BUTTON DOWN" : "BUTTON UP");
	add_text(end, inputs_touched() ? "  TOUCH YES" : "  TOUCH NO");
	draw_info_line(4, line);

	end = add_text(line, "BATTERY ");
	end = add_number(end, battery_percent());
	end = add_text(end, "% ");
	end = add_number(end, battery_millivolts());
	add_text(end, " MV");
	draw_info_line(5, line);

	end = add_text(line, "STEPS ");
	end = add_number(end, activity_steps_today());
	add_text(end, activity_sensor_working() ? "  SENSOR OK" : "  NO SENSOR");
	draw_info_line(6, line);

	u32 up = wall_clock_uptime();
	end = add_text(line, "UP ");
	end = add_number(end, up / 3600);
	end = add_text(end, ":");
	end = add_two_digits(end, up / 60 % 60);
	end = add_text(end, ":");
	end = add_two_digits(end, up % 60);
	add_text(end, restore_can_go_back(restore_report) ? "  HOLD: GO BACK" : "  HOLD: RESTART");
	draw_info_line(7, line);
}

static void draw_find(void)
{
	lcd_fill_rect(0, 0, LCD_WIDTH, LCD_HEIGHT, LCD_RED);
	lcd_draw_text(centred(4, 4), (LCD_HEIGHT - 4 * LCD_CHAR_HEIGHT) / 2, "HERE", LCD_WHITE, LCD_RED, 4);
}

// Heart rate: arriving here starts a measurement (heart.h), lit until it's
// done; then its result, or NO READING.
static void draw_heart(void)
{
	char text[MAX_FIELD_TEXT + 1];
	draw_field(0, 4, 4, "HEART RATE", ACCENT, 2);
	if (heart_measuring()) {
		char *end = add_text(text, "MEASURING ");
		add_number(end, heart_measure_seconds_left());
		draw_field(1, 4, 30, text, TEXT, 2);
		draw_field(2, 4, 54, "KEEP STILL", DIM, 2);
		return;
	}
	int bpm = heart_last_bpm();
	if (bpm == 0) {
		draw_field(1, 4, 30, heart_present() ? "NO READING" : "NO SENSOR", TEXT, 2);
		draw_field(2, 4, 54, "", DIM, 2);
		return;
	}
	char *end = add_number(text, bpm);
	add_text(end, " BPM");
	draw_field(1, 4, 30, text, TEXT, 3);
	draw_field(2, 4, 60, "", DIM, 2);
}

// The phone's music: a touch plays or pauses, a 3 s hold skips a track.
static void draw_music(void)
{
	draw_field(0, 4, 4, "MUSIC", ACCENT, 2);
	if (!bluetooth_connected()) {
		draw_field(1, 4, 30, "NOT CONNECTED", TEXT, 2);
		draw_field(2, 4, 54, "", TEXT, 2);
		return;
	}
	draw_field(1, 4, 30, music_toggle == MUSIC_PAUSE ? "TOUCH: PAUSE" : "TOUCH: PLAY", TEXT, 2);
	draw_field(2, 4, 54, "HOLD: NEXT", DIM, 2);
}

// Rings the phone until a second touch, or leaving the screen.
static void draw_find_phone(void)
{
	draw_field(0, 4, 4, "FIND PHONE", ACCENT, 2);
	if (!bluetooth_connected()) {
		draw_field(1, 4, 30, "NOT CONNECTED", TEXT, 2);
		draw_field(2, 4, 54, "", TEXT, 2);
		return;
	}
	draw_field(1, 4, 30, phone_ringing ? "RINGING" : "TOUCH: RING", TEXT, 2);
	draw_field(2, 4, 54, phone_ringing ? "TOUCH: STOP" : "", DIM, 2);
}

// Draws what changed on the current screen; everything after a clear.
static void draw_current(int everything)
{
	switch (current) {
	case SCREEN_HEART:      draw_heart(); break;
	case SCREEN_MESSAGE:    draw_message(); break;
	case SCREEN_MUSIC:      draw_music(); break;
	case SCREEN_FIND_PHONE: draw_find_phone(); break;
	case SCREEN_INFO:       draw_info(); break;
	default:             draw_clock(everything); break;
	}
}

// ---------------------------------------------------------------------------
// Update mode: from the moment the app asks for an update (or, in a rescue,
// its first packet arrives) the update screen is all the watch shows.
// Presses, notifications and "find my watch" wait; only the 10 s hold acts,
// and during an update that is a plain restart: the half-written bank isn't
// valid, so the watch starts the image it was running.

// The SDK's update results (OTA_SUCCESS and on, in ble_ll_ota.h).
static const char *update_failure(int result)
{
	switch (result) {
	case 1:  return "FAILED: PACKET LOST";
	case 2:  return "FAILED: BAD DATA";
	case 3:  return "FAILED: FLASH WRITE";
	case 4:  return "FAILED: INCOMPLETE";
	case 5:  return "FAILED: TIMED OUT";
	case 6:  return "FAILED: IMAGE CHECK";
	default: return "FAILED";
	}
}

static int update_started(void)
{
	return update_gate_state() == GATE_PREPARING || update_progress_receiving();
}

// What's happening, and how far it got (-1 for no bar).
static const char *update_status(char *text, int *percent)
{
	*percent = -1;
	int result = update_progress_result_code();
	if (result != UPDATE_RESULT_NONE && !update_progress_receiving()) {
		*percent = result == 0 ? 100 : -1;
		return result == 0 ? "DONE, RESTARTING" : update_failure(result);
	}
	if (update_gate_state() == GATE_PREPARING) {
		*percent = update_gate_sectors_done() * 100 / update_gate_sector_count();
		char *end = add_text(text, "PREPARING ");
		end = add_number(end, *percent);
		add_text(end, "%");
		return text;
	}
	if (!update_progress_receiving() || clock_time_exceed(update_progress_last_change(), UPDATE_STALLED_US)) {
		*percent = update_progress_percent();
		return "WAITING FOR THE PHONE";
	}
	*percent = update_progress_percent();
	if (*percent < 0) {
		return "RECEIVING";
	}
	char *end = add_text(text, "RECEIVING ");
	end = add_number(end, *percent);
	add_text(end, "%");
	return text;
}

static void draw_update_bar(int percent)
{
	if (percent == update_bar_drawn) {
		return;
	}
	update_bar_drawn = percent;
	int done = percent < 0 ? 0 : UPDATE_BAR_WIDTH * percent / 100;
	lcd_fill_rect(UPDATE_BAR_X, UPDATE_BAR_Y, done, UPDATE_BAR_HEIGHT, ACCENT);
	lcd_fill_rect(UPDATE_BAR_X + done, UPDATE_BAR_Y, UPDATE_BAR_WIDTH - done, UPDATE_BAR_HEIGHT, DIM);
}

static void draw_update(void)
{
	char text[MAX_FIELD_TEXT + 1] = "";
	int percent;
	const char *status = update_status(text, &percent);
	int finished = update_progress_result_code() != UPDATE_RESULT_NONE && !update_progress_receiving();
	draw_field(0, centred(8, 2), 6, "UPDATING", ACCENT, 2);
	draw_field(1, UPDATE_BAR_X, 30, status, TEXT, 1);
	draw_update_bar(percent);
	draw_field(2, UPDATE_BAR_X, 66, finished ? "" : "HOLD 10 S TO CANCEL", DIM, 1);
}

static void enter_update_mode(void)
{
	updating = 1;
	update_result_shown = 0;
	update_bar_drawn = -2;
	finding = 0;
	ringing = 0;
	overlay_shown = 0;
	motor_stop();
	lcd_clear(BACKGROUND);
	memset(shown, 0, sizeof shown);
	lit = 1;
	lcd_backlight(1);
	draw_update();
}

// The SDK's result callback, through update_progress: the SDK restarts the
// watch as soon as this returns, so the result is drawn now and held for a
// moment, as the SDK's own samples do.
static void show_update_result(int result)
{
	if (!updating) {
		enter_update_mode();
	} else {
		draw_update();
	}
	for (u32 held = 0; held < UPDATE_RESULT_HOLD_US; held += UPDATE_HOLD_STEP_US) {
		watchdog_feed();
		sleep_us(UPDATE_HOLD_STEP_US);
	}
	watchdog_feed();
}

static void show(enum screen screen);

// Called on every main-loop pass. Returns 1 while the update screen is up.
static int poll_update_mode(void)
{
	if (!updating) {
		if (!update_started()) {
			return 0;
		}
		enter_update_mode();
		return 1;
	}
	int finished = update_progress_result_code() != UPDATE_RESULT_NONE && !update_progress_receiving();
	if (finished && !update_result_shown) {
		update_result_shown = 1;
		update_result_since = clock_time();
	}
	if (update_result_shown && !finished) {
		update_result_shown = 0;  // the app started again
	}
	if (update_result_shown && clock_time_exceed(update_result_since, UPDATE_RESULT_SHOWN_US)) {
		updating = 0;
		show(SCREEN_CLOCK);
		return 0;
	}
	if (clock_time_exceed(last_draw, DRAW_EVERY_US)) {
		last_draw = clock_time();
		draw_update();
	}
	return 1;
}

// ---------------------------------------------------------------------------
// Inputs.

static void light_up(void)
{
	if (!lit) {
		draw_current(0);  // catch up before it shows
	}
	lit = 1;
	lit_since = clock_time();
	lcd_backlight(1);
}

static void show(enum screen screen)
{
	overlay_shown = 0;
	current = screen;
	clear_screen();
	draw_current(1);
	light_up();
}

// The way out that needs no phone: back to the firmware that was there
// before (a restart does that on trial; a kept image puts it back first).
// Without a copy of it, a plain restart.
static __attribute__((noinline)) void go_back_or_restart(void)
{
	int going_back = restore_can_go_back(restore_report) && battery_allows_flash_writes();
	clear_screen();
	lcd_draw_text(centred(10, 2), (LCD_HEIGHT - 2 * LCD_CHAR_HEIGHT) / 2, going_back ? "GOING BACK" : "RESTARTING",
	              ACCENT, BACKGROUND, 2);
	lcd_backlight(1);
	if (going_back) {
		restore_go_back(restore_report);  // if it fails, this image starts again
	}
	start_reboot();
}

static void light_whole_screen(void)
{
	lit = 1;
	lit_since = clock_time();
	lcd_backlight(1);
}

static void show_overlay(void (*draw)(void), u32 duration_us)
{
	overlay_shown = 1;
	overlay_since = clock_time();
	overlay_us = duration_us;
	lcd_clear(BACKGROUND);
	memset(shown, 0, sizeof shown);
	draw();
	light_whole_screen();
}

// Put on the charger: a lightning bolt over the whole screen.
static void draw_charging(void)
{
	static const lcd_point_t kBolt[] = {
		{88, 3}, {108, 3}, {90, 35}, {104, 35}, {62, 78}, {74, 44}, {58, 44},
	};
	lcd_fill_polygon(kBolt, sizeof kBolt / sizeof kBolt[0], ACCENT);
}

static void draw_text_overlay(void)
{
	lcd_draw_text(centred(strlen(overlay_small), 2), 8, overlay_small, TEXT, BACKGROUND, 2);
	lcd_draw_text(centred(strlen(overlay_large), 4), 34, overlay_large, ACCENT, BACKGROUND, 4);
}

// A small line over a large one, at most 13 and 6 characters.
static void show_text_overlay(const char *small, const char *large)
{
	overlay_small = small;
	overlay_large = large;
	show_overlay(draw_text_overlay, REMINDER_SHOWN_US);
}

// The time it rang, large, and its label (or ALARM) under it.
static void draw_alarm(int slot)
{
	wall_time_t now;
	wall_clock_split(wall_clock_seconds(), &now);
	char time[6];
	char *end = add_two_digits(time, now.hour);
	*end++ = ':';
	add_two_digits(end, now.minute);
	lcd_draw_text(centred(5, 4), 6, time, ACCENT, BACKGROUND, 4);
	const char *label = schedule_alarm_label(slot);
	int length = strlen(label);
	if (length == 0) {
		label = "ALARM";
		length = 5;
	}
	lcd_draw_text(centred(length, 2), 52, label, TEXT, BACKGROUND, 2);
}

static void start_alarm(int slot)
{
	finding = 0;
	overlay_shown = 0;
	ringing = 1;
	motor_pattern(MOTOR_ALARM);
	lcd_clear(BACKGROUND);
	memset(shown, 0, sizeof shown);
	draw_alarm(slot);
	light_whole_screen();
}

static int quiet_now(void)
{
	if (!wall_clock_is_set()) {
		return 0;
	}
	wall_time_t now;
	wall_clock_split(wall_clock_seconds(), &now);
	return schedule_quiet(&now);
}

// The move reminder, as the stock firmware shows it, only while the screen
// is off; the others whenever nothing more important is showing.
static void show_reminder(enum schedule_event what)
{
	if (finding || ringing || (what == SCHEDULE_MOVE && lit)) {
		return;
	}
	motor_pattern(MOTOR_MOVE);
	switch (what) {
	case SCHEDULE_MOVE:  show_text_overlay("TIME TO", "MOVE!"); break;
	case SCHEDULE_WATER: show_text_overlay("TIME TO", "DRINK"); break;
	default:             show_text_overlay("TAKE A", "BREATH"); break;
	}
}

static void stop_phone_ringing(void)
{
	if (phone_ringing) {
		commands_find_phone(0);
		phone_ringing = 0;
	}
}

static int on_a_call(void)
{
	const message_t *message = messages_latest();
	return current == SCREEN_MESSAGE && message && message->type == MESSAGE_TYPE_CALL;
}

// A touch or a 3 s hold on the screens that act on the phone. Returns 1 if
// it did something.
static int handle_phone_keys(enum input_event event)
{
	if (event == INPUT_TOUCH && current == SCREEN_FIND_PHONE) {
		if (phone_ringing) {
			stop_phone_ringing();
		} else {
			phone_ringing = commands_find_phone(1);
		}
		return 1;
	}
	if (event == INPUT_TOUCH && current == SCREEN_MUSIC) {
		if (commands_music_key(music_toggle)) {
			music_toggle = music_toggle == MUSIC_PAUSE ? MUSIC_PLAY : MUSIC_PAUSE;
		}
		return 1;
	}
	if (event == INPUT_HOLD && current == SCREEN_MUSIC) {
		commands_music_key(MUSIC_NEXT);
		return 1;
	}
	if (event == INPUT_HOLD && on_a_call()) {
		commands_reject_call();
		motor_stop();
		return 1;
	}
	return 0;
}

static void handle_input(enum input_event event)
{
	if (event == INPUT_RESTART_HOLD) {
		go_back_or_restart();
		return;
	}
	if (finding || ringing) {
		finding = 0;
		ringing = 0;
		motor_stop();
		show(current);
		return;
	}
	if (event == INPUT_CHARGER && inputs_charging()) {
		show_overlay(draw_charging, CHARGING_SHOWN_US);
		return;
	}
	if (overlay_shown) {
		show(current);
		return;
	}
	if (!lit) {
		light_up();
		return;
	}
	if (handle_phone_keys(event)) {
		light_up();
		draw_current(0);
	} else if (event == INPUT_PRESS) {
		message_page = 0;
		stop_phone_ringing();
		if (current + 1 == SCREEN_HEART) {
			heart_measure_start();
		}
		show((current + 1) % SCREEN_COUNT);
	} else if (event == INPUT_TOUCH && current == SCREEN_MESSAGE) {
		++message_page;
		show(current);
	} else {
		light_up();
	}
}

// ---------------------------------------------------------------------------

void screens_init(restore_report_t *report)
{
	restore_report = report;
	update_progress_on_result(show_update_result);
	face_load(face_builtin, face_builtin_size);
	lcd_init(LCD_PANEL_TYPE9);  // the KW18's panel; see lcd.h
	show(SCREEN_CLOCK);
}

void screens_poll(void)
{
	enum input_event event = inputs_poll();
	if (poll_update_mode()) {
		if (event == INPUT_RESTART_HOLD) {
			go_back_or_restart();
		}
		return;
	}
	if (event != INPUT_NONE) {
		handle_input(event);
	}

	if (display_setup_wanted) {
		display_setup_wanted = 0;
		lcd_init(LCD_PANEL_TYPE9);
		show(current);
	}
	if (find_changed) {
		update_find();
	}
	if (background_changed) {
		background_changed = 0;
		if (current == SCREEN_CLOCK && !finding && !ringing && !overlay_shown) {
			clear_screen();
			draw_current(1);
		}
	}
	if (wake_wanted) {
		wake_wanted = 0;
		if (!lit) {
			light_up();
		}
	}
	if (alarm_wanted >= 0) {
		start_alarm(alarm_wanted);
		alarm_wanted = -1;
	}
	if (reminder_wanted != SCHEDULE_NOTHING) {
		show_reminder(reminder_wanted);
		reminder_wanted = SCHEDULE_NOTHING;
	}
	if (phone_lost_wanted) {
		phone_lost_wanted = 0;
		if (!finding && !ringing && !quiet_now()) {
			motor_pattern(MOTOR_MOVE);
			show_text_overlay("PHONE", "LOST");
		}
	}
	// A message while an alarm rings, or inside the do-not-disturb window,
	// waits on the message screen without a buzz or a light.
	if (messages_take_new() && !ringing && !quiet_now()) {
		finding = 0;
		message_page = 0;
		const message_t *message = messages_latest();
		if (message && message->type == MESSAGE_TYPE_CALL) {
			motor_pattern(MOTOR_CALL);
		} else {
			motor_pattern(MOTOR_TAP);
		}
		show(SCREEN_MESSAGE);
	}

	if (overlay_shown && clock_time_exceed(overlay_since, overlay_us)) {
		overlay_shown = 0;
		clear_screen();
		draw_current(1);
	}
	// An alarm nobody stopped: dark once its buzzing ends, with what was
	// showing drawn behind it again.
	if (ringing && !motor_running()) {
		ringing = 0;
		lit = 0;
		lcd_backlight(0);
		clear_screen();
		draw_current(1);
	}
	// The heart rate screen stays lit while it measures.
	if (current == SCREEN_HEART && heart_measuring()) {
		lit_since = clock_time();
	}
	if (lit && !finding && !ringing && clock_time_exceed(lit_since, lit_ms * 1000)) {
		lit = 0;
		lcd_backlight(0);
	}
	if (lit && !finding && !ringing && !overlay_shown && clock_time_exceed(last_draw, DRAW_EVERY_US)) {
		last_draw = clock_time();
		draw_current(0);
	}
}

// Called from the command handler: drawing waits for the main loop.
void screens_find_watch(int on)
{
	find_wanted = on;
	find_changed = 1;
}

static void update_find(void)
{
	find_changed = 0;
	if (find_wanted) {
		overlay_shown = 0;
		ringing = 0;
		finding = 1;
		motor_pattern(MOTOR_FIND);
		clear_screen();
		draw_find();
		lit = 1;
		lit_since = clock_time();
		lcd_backlight(1);
	} else if (finding) {
		finding = 0;
		motor_stop();
		show(current);
	}
}

void screens_set_twelve_hour(int on)
{
	twelve_hour = on;
}

// Called from the command handler: the set-up takes about 300 ms, so it
// waits for the main loop.
void screens_set_up_display_again(void)
{
	display_setup_wanted = 1;
}

// Called from the main loop's minute check: shown on the main loop's next
// pass, unless an update is under way.
void screens_alarm(int slot)
{
	alarm_wanted = slot;
}

void screens_reminder(enum schedule_event what)
{
	reminder_wanted = what;
}

void screens_phone_lost(void)
{
	phone_lost_wanted = 1;
}

void screens_set_lit_seconds(int seconds)
{
	if (seconds < LIT_MIN_S) {
		seconds = LIT_MIN_S;
	}
	if (seconds > LIT_MAX_S) {
		seconds = LIT_MAX_S;
	}
	lit_ms = seconds * 1000;
}

void screens_wake(void)
{
	wake_wanted = 1;
}

int screens_awake(void)
{
	return lit || finding || ringing || find_wanted || alarm_wanted >= 0 || wake_wanted
	       || reminder_wanted != SCHEDULE_NOTHING || phone_lost_wanted || updating;
}

int screens_face_has_colour(int index)
{
	return index >= 0 && index < face_colour_count();
}

// Called from the command handler: the face redraws on the main loop's
// next pass, all of it if the background changed.
void screens_set_face_colour(int index, u32 rgb)
{
	face_set_colour(index, rgb);
	if (index == 0) {
		background_changed = 1;
	}
}
