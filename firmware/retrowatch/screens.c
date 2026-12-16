// What the watch shows. See screens.h.

#include "screens.h"

#include "bluetooth.h"
#include "drivers.h"
#include "inputs.h"
#include "lcd.h"
#include "messages.h"
#include "stack/ble/ble.h"
#include "update_gate.h"
#include "version.h"
#include "wall_clock.h"

#define LIT_MS          10000
#define DRAW_EVERY_US   100000

#define BACKGROUND      LCD_BLACK
#define TEXT            LCD_WHITE
#define ACCENT          LCD_YELLOW
#define DIM             LCD_GREY

// Message text: 13 characters a line at scale 2, 6 lines a page.
#define MESSAGE_COLUMNS 13
#define MESSAGE_ROWS    6

// Each text on screen is a field: it's only redrawn when its text changes.
#define MAX_FIELDS      12
#define MAX_FIELD_TEXT  27

enum screen {
	SCREEN_CLOCK = 0,
	SCREEN_MESSAGE,
	SCREEN_INFO,
	SCREEN_COUNT,
};

static const char *const kWeekdays[7] = {"SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT"};
static const char *const kMonths[12] = {
	"JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC",
};

static restore_report_t *restore_report;
static enum screen current;
static int panel;
static int lit;
static u32 lit_since;
static u32 last_draw;
static int finding;
static int find_wanted;
static int find_changed;
static int twelve_hour;
static int message_page;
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
	lcd_clear(BACKGROUND);
	memset(shown, 0, sizeof shown);
}

static int centred(int characters, int scale)
{
	return (LCD_WIDTH - characters * LCD_CHAR_WIDTH * scale) / 2;
}

static void draw_clock(void)
{
	char date[MAX_FIELD_TEXT + 1];
	char time[MAX_FIELD_TEXT + 1];
	char seconds[MAX_FIELD_TEXT + 1];
	char status[MAX_FIELD_TEXT + 1];

	if (wall_clock_is_set()) {
		wall_time_t now;
		wall_clock_split(wall_clock_seconds(), &now);
		int hour = now.hour;
		if (twelve_hour) {
			hour = hour % 12 == 0 ? 12 : hour % 12;
		}
		char *end = add_text(date, kWeekdays[now.weekday]);
		end = add_text(end, " ");
		end = add_two_digits(end, now.day);
		end = add_text(end, " ");
		add_text(end, kMonths[now.month - 1]);

		end = add_two_digits(time, hour);
		end = add_text(end, ":");
		add_two_digits(end, now.minute);

		end = add_two_digits(seconds, now.second);
		add_text(end, twelve_hour ? (now.hour < 12 ? " AM" : " PM") : "   ");
	} else {
		add_text(date, "SET BY APP");
		add_text(time, "--:--");
		add_text(seconds, "--   ");
	}

	char *end = add_text(status, bluetooth_connected() ? "LINK " : "     ");
	end = add_text(end, restore_report->state == RESTORE_DONE ? "TRIAL "
		: restore_report->state == RESTORE_KEPT ? "KEPT  " : "STUCK ");
	add_text(end, inputs_charging() ? "CHARGING" : "        ");

	draw_field(0, centred(10, 2), 10, date, ACCENT, 2);
	draw_field(1, centred(5, 4), 40, time, TEXT, 4);
	draw_field(2, centred(5, 2), 80, seconds, TEXT, 2);
	draw_field(3, centred(19, 1), 112, status, DIM, 1);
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
		draw_field(2, 4, 26, "NONE YET", TEXT, 2);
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
		draw_field(2 + row, 4, 26 + row * 17, line, TEXT, 2);
	}
}

static void draw_info(void)
{
	char lines[8][MAX_FIELD_TEXT + 1];
	char *end;

	end = add_text(lines[0], "RETROWATCH VERSION ");
	add_number(end, FIRMWARE_VERSION);

	if (restore_report->state == RESTORE_DONE) {
		add_text(lines[1], "ON TRIAL: RESTART ENDS");
	} else if (restore_report->state == RESTORE_KEPT) {
		add_text(lines[1], "KEPT");
	} else {
		end = add_text(lines[1], "RESTORE FAILED, ERROR ");
		add_number(end, restore_report->error);
	}

	end = add_text(lines[2], "PANEL ");
	end = add_number(end, panel + 1);
	end = add_text(end, " OF ");
	end = add_number(end, LCD_PANEL_COUNT);
	if (update_gate_state() == GATE_PREPARING) {
		end = add_text(end, "  ERASING ");
		add_number(end, update_gate_sectors_done() * 100 / update_gate_sector_count());
	} else {
		add_text(end, update_gate_allowed() ? "  UPDATES ON" : "");
	}

	add_text(lines[3], bluetooth_connected() ? "LINK: CONNECTED" : "LINK: WAITING");

	end = add_text(lines[4], inputs_button_down() ? "BUTTON DOWN" : "BUTTON UP");
	add_text(end, inputs_touched() ? "  TOUCH YES" : "  TOUCH NO");

	add_text(lines[5], inputs_charging() ? "CHARGER: ON" : "CHARGER: OFF");

	u32 up = wall_clock_uptime();
	end = add_text(lines[6], "UP ");
	end = add_number(end, up / 3600);
	end = add_text(end, ":");
	end = add_two_digits(end, up / 60 % 60);
	end = add_text(end, ":");
	add_two_digits(end, up % 60);

	add_text(lines[7], restore_can_go_back(restore_report) ? "HOLD 10 S: GO BACK" : "HOLD 10 S: RESTART");

	for (int i = 0; i < 8; ++i) {
		draw_field(i, 4, 4 + i * 15, lines[i], i == 0 ? ACCENT : TEXT, 1);
	}
}

static void draw_find(void)
{
	lcd_fill_rect(0, 0, LCD_WIDTH, LCD_HEIGHT, LCD_RED);
	lcd_draw_text(centred(4, 4), 48, "HERE", LCD_WHITE, LCD_RED, 4);
}

static void draw_current(void)
{
	switch (current) {
	case SCREEN_MESSAGE: draw_message(); break;
	case SCREEN_INFO:    draw_info(); break;
	default:             draw_clock(); break;
	}
}

// ---------------------------------------------------------------------------
// Inputs.

static void light_up(void)
{
	if (!lit) {
		draw_current();  // catch up before it shows
	}
	lit = 1;
	lit_since = clock_time();
	lcd_backlight(1);
}

static void show(enum screen screen)
{
	current = screen;
	clear_screen();
	draw_current();
	light_up();
}

// The way out that needs no phone: back to the firmware that was there
// before (a restart does that on trial; a kept image puts it back first).
// Without a copy of it, a plain restart.
static __attribute__((noinline)) void go_back_or_restart(void)
{
	int going_back = restore_can_go_back(restore_report);
	clear_screen();
	lcd_draw_text(centred(10, 2), 56, going_back ? "GOING BACK" : "RESTARTING",
	              ACCENT, BACKGROUND, 2);
	lcd_backlight(1);
	if (going_back) {
		restore_go_back(restore_report);  // if it fails, this image starts again
	}
	start_reboot();
}

static void handle_input(enum input_event event)
{
	if (event == INPUT_RESTART_HOLD) {
		go_back_or_restart();
		return;
	}
	if (event == INPUT_HOLD) {
		// Works with the screen dark too: a wrong init table may be why.
		panel = (panel + 1) % LCD_PANEL_COUNT;
		lcd_init(panel);
		finding = 0;
		show(current);
		return;
	}
	if (finding) {
		finding = 0;
		show(current);
		return;
	}
	if (!lit) {
		light_up();
		return;
	}
	if (event == INPUT_PRESS) {
		message_page = 0;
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
	lcd_init(panel);
	show(SCREEN_CLOCK);
}

void screens_poll(void)
{
	enum input_event event = inputs_poll();
	if (event != INPUT_NONE) {
		handle_input(event);
	}

	if (find_changed) {
		update_find();
	}
	if (messages_take_new()) {
		finding = 0;
		message_page = 0;
		show(SCREEN_MESSAGE);
	}

	if (lit && !finding && clock_time_exceed(lit_since, LIT_MS * 1000)) {
		lit = 0;
		lcd_backlight(0);
	}
	if (lit && !finding && clock_time_exceed(last_draw, DRAW_EVERY_US)) {
		last_draw = clock_time();
		draw_current();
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
		finding = 1;
		clear_screen();
		draw_find();
		lit = 1;
		lit_since = clock_time();
		lcd_backlight(1);
	} else if (finding) {
		finding = 0;
		show(current);
	}
}

void screens_set_twelve_hour(int on)
{
	twelve_hour = on;
}
