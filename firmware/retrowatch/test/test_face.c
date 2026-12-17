// Host test of face.c: draws the built-in face into a frame buffer and
// compares it with the frames firmware/faces/make_digital.py made from the
// stock firmware's own pictures, then feeds face_load broken files.
//
// Run from firmware/retrowatch: make test

#include <stdio.h>
#include <stdlib.h>

#include "face.h"
#include "face_builtin.h"
#include "lcd.h"

#define WIDTH  160
#define HEIGHT 80
#define FRAMES "../faces/test/"

static u16 screen[HEIGHT][WIDTH];
static int failures;
static int off_screen_draws;

// ---------------------------------------------------------------------------
// The LCD, as a frame buffer.

static void put(int x, int y, u16 colour)
{
	if (x < 0 || y < 0 || x >= WIDTH || y >= HEIGHT) {
		++off_screen_draws;
		return;
	}
	screen[y][x] = colour;
}

void lcd_fill_rect(int x, int y, int width, int height, u16 colour)
{
	for (int row = 0; row < height; ++row) {
		for (int col = 0; col < width; ++col) {
			put(x + col, y + row, colour);
		}
	}
}

void lcd_draw_mask(int x, int y, int width, int height, const u8 *bits, u16 colour, u16 background)
{
	for (int row = 0; row < height; ++row) {
		for (int col = 0; col < width; ++col) {
			int lit = (bits[(row >> 3) * width + col] >> (row & 7)) & 1;
			put(x + col, y + row, lit ? colour : background);
		}
	}
}

void lcd_draw_rgb332(int x, int y, int width, int height, const u8 *pixels, u16 background)
{
	for (int row = 0; row < height; ++row) {
		for (int col = 0; col < width; ++col) {
			u8 p = pixels[row * width + col];
			put(x + col, y + row, p ? (p & 0xE0) << 8 | (p & 0x1C) << 6 | (p & 0x03) << 3 | 0x18E7 : background);
		}
	}
}

// ---------------------------------------------------------------------------

static void check(int ok, const char *what)
{
	if (!ok) {
		printf("FAIL: %s\n", what);
		++failures;
	}
}

static u8 *read_file(const char *path, long *size)
{
	FILE *file = fopen(path, "rb");
	if (!file) {
		printf("FAIL: can't open %s\n", path);
		exit(1);
	}
	fseek(file, 0, SEEK_END);
	*size = ftell(file);
	fseek(file, 0, SEEK_SET);
	u8 *data = malloc(*size + 1);
	if (fread(data, 1, *size, file) != (size_t)*size) {
		printf("FAIL: can't read %s\n", path);
		exit(1);
	}
	data[*size] = 0;
	fclose(file);
	return data;
}

static long number_after(const char *text, const char *key)
{
	char pattern[32];
	snprintf(pattern, sizeof pattern, "\n%s=", key);
	const char *at = strstr(text, pattern);
	if (!at) {
		printf("FAIL: no %s in the test case\n", key);
		exit(1);
	}
	return strtol(at + strlen(pattern), NULL, 10);
}

// Reads a test case written by make_digital.py into values and a colour.
static void read_case(const char *name, face_values_t *values, u32 *colour)
{
	char path[128];
	long size;
	snprintf(path, sizeof path, FRAMES "%s.txt", name);
	char *raw = (char *)read_file(path, &size);
	char text[1024] = "\n";
	strncat(text, raw, sizeof text - 2);
	free(raw);

	*colour = strtoul(strstr(text, "colour=") + 7, NULL, 16);
	memset(values, 0, sizeof *values);
	values->hour = number_after(text, "hour");
	values->minute = number_after(text, "minute");
	values->second = number_after(text, "second");
	values->month = number_after(text, "month");
	values->day = number_after(text, "day");
	values->steps = number_after(text, "steps");
	values->battery = number_after(text, "battery");
	values->bluetooth = number_after(text, "connected");
	values->charging = number_after(text, "charging");
	values->weather = number_after(text, "weather");
	values->celsius = number_after(text, "celsius");
	values->fahrenheit = number_after(text, "fahrenheit");
	values->has_weather = number_after(text, "has_weather");
}

static int compare_with_frame(const char *name)
{
	char path[128];
	long size;
	snprintf(path, sizeof path, FRAMES "%s.rgb565", name);
	u8 *frame = read_file(path, &size);
	if (size != WIDTH * HEIGHT * 2) {
		printf("FAIL: %s is %ld bytes\n", path, size);
		exit(1);
	}
	int wrong = 0;
	for (int y = 0; y < HEIGHT; ++y) {
		for (int x = 0; x < WIDTH; ++x) {
			u16 want = frame[(y * WIDTH + x) * 2] | frame[(y * WIDTH + x) * 2 + 1] << 8;
			if (screen[y][x] != want) {
				if (wrong < 5) {
					printf("  %s: (%d,%d) is %04X, should be %04X\n", name, x, y, screen[y][x], want);
				}
				++wrong;
			}
		}
	}
	free(frame);
	return wrong;
}

static void clear(u16 colour)
{
	for (int y = 0; y < HEIGHT; ++y) {
		for (int x = 0; x < WIDTH; ++x) {
			screen[y][x] = colour;
		}
	}
}

// Each test case, drawn whole on a clear screen.
static void test_frames(void)
{
	static const char *const kCases[] = {"default", "orange", "no-weather"};
	for (unsigned i = 0; i < sizeof kCases / sizeof kCases[0]; ++i) {
		face_values_t values;
		u32 colour;
		read_case(kCases[i], &values, &colour);
		check(face_load(face_builtin, face_builtin_size) == FACE_OK, "the built-in face loads");
		check(face_set_colour(1, colour), "colour 1 can be set");
		clear(face_background());
		face_draw(&values, 1);
		char what[64];
		snprintf(what, sizeof what, "%s matches its frame", kCases[i]);
		check(compare_with_frame(kCases[i]) == 0, what);
	}
}

// Drawing only what changed, from another frame, ends up the same as
// drawing everything.
static void test_changes_only(void)
{
	static const char *const kCases[] = {"no-weather", "orange", "default", "no-weather"};
	face_values_t values;
	u32 colour;
	read_case(kCases[0], &values, &colour);
	face_load(face_builtin, face_builtin_size);
	face_set_colour(1, colour);
	clear(face_background());
	face_draw(&values, 1);
	for (unsigned i = 1; i < sizeof kCases / sizeof kCases[0]; ++i) {
		read_case(kCases[i], &values, &colour);
		face_set_colour(1, colour);
		face_draw(&values, 0);
		char what[64];
		snprintf(what, sizeof what, "%s drawn over another frame", kCases[i]);
		check(compare_with_frame(kCases[i]) == 0, what);
	}

	// Same colour, one second later: only the seconds and the colon change.
	read_case("default", &values, &colour);
	face_set_colour(1, colour);
	face_draw(&values, 0);
	static u16 before[HEIGHT][WIDTH];
	memcpy(before, screen, sizeof screen);
	values.second += 1;
	face_draw(&values, 0);
	int changed_outside = 0;
	for (int y = 0; y < HEIGHT; ++y) {
		for (int x = 0; x < WIDTH; ++x) {
			int seconds = x >= 114 && x < 142 && y >= 50 && y < 72;
			int colon = x >= 54 && x < 65 && y >= 42 && y < 72;
			if (!seconds && !colon && screen[y][x] != before[y][x]) {
				++changed_outside;
			}
		}
	}
	check(changed_outside == 0, "a new second redraws only the seconds and the colon");
	check(memcmp(before, screen, sizeof screen) != 0, "a new second shows");
}

static void test_temperatures(void)
{
	face_values_t values = {0};
	values.has_weather = 1;
	face_load(face_builtin, face_builtin_size);
	clear(face_background());
	static const int kCelsius[] = {-128, -99, -40, -10, -1, 0, 9, 10, 37, 99, 127};
	for (unsigned i = 0; i < sizeof kCelsius / sizeof kCelsius[0]; ++i) {
		for (int unit = 0; unit < 2; ++unit) {
			values.celsius = kCelsius[i];
			values.fahrenheit = unit;
			face_draw(&values, 0);
		}
	}
	values.steps = 1234567;
	values.battery = 255;
	values.weather = 255;
	face_draw(&values, 0);
	check(off_screen_draws == 0, "extreme values stay on the screen");
}

// ---------------------------------------------------------------------------
// Broken files.

static u32 crc32(const u8 *data, u32 size)
{
	u32 crc = 0xFFFFFFFF;
	for (u32 i = 0; i < size; ++i) {
		crc ^= (i >= 12 && i < 16) ? 0 : data[i];
		for (int bit = 0; bit < 8; ++bit) {
			crc = (crc >> 1) ^ (0xEDB88320 & -(crc & 1));
		}
	}
	return ~crc;
}

static void seal(u8 *data, u32 size)
{
	u32 crc = crc32(data, size);
	data[12] = crc;
	data[13] = crc >> 8;
	data[14] = crc >> 16;
	data[15] = crc >> 24;
}

static u8 copy[40000];

static int load_changed(int offset, u8 value, int reseal)
{
	memcpy(copy, face_builtin, face_builtin_size);
	copy[offset] = value;
	if (reseal) {
		seal(copy, face_builtin_size);
	}
	return face_load(copy, face_builtin_size);
}

static void test_broken_files(void)
{
	u32 size = face_builtin_size;
	int colours = face_builtin[7];
	int assets = face_builtin[5];
	int first_asset = 16 + 3 * colours;
	int first_element = first_asset + 8 * assets;

	memcpy(copy, face_builtin, size);
	check(face_load(copy, size) == FACE_OK, "an exact copy loads");
	check(face_load(copy, size - 1) == FACE_BAD_HEADER, "a short file is refused");
	check(face_load(copy, 10) == FACE_BAD_HEADER, "a file shorter than the header is refused");
	check(load_changed(0, 'X', 1) == FACE_BAD_HEADER, "a wrong magic is refused");
	check(load_changed(4, 2, 1) == FACE_BAD_HEADER, "another format version is refused");
	check(load_changed(7, 9, 1) == FACE_BAD_HEADER, "too many colours are refused");
	check(load_changed(6, 0, 1) == FACE_BAD_HEADER, "no elements are refused");
	check(load_changed(size - 1, face_builtin[size - 1] ^ 1, 0) == FACE_BAD_CRC, "a changed byte fails the CRC");
	check(load_changed(first_asset, 3, 1) == FACE_BAD_ASSET, "an unknown asset kind is refused");
	check(load_changed(first_asset + 1, 200, 1) == FACE_BAD_ASSET, "an asset past the end is refused");
	check(load_changed(first_asset + 7, 0x80, 1) == FACE_BAD_ASSET, "an asset offset far away is refused");
	check(load_changed(first_asset + 4, 0, 1) == FACE_BAD_ASSET, "an asset on top of the tables is refused");
	check(load_changed(first_element, 9, 1) == FACE_BAD_ELEMENT, "an unknown element type is refused");
	check(load_changed(first_element + 4, assets, 1) == FACE_BAD_ELEMENT, "a missing asset is refused");
	check(load_changed(first_element + 5, colours, 1) == FACE_BAD_ELEMENT, "a missing colour is refused");
	check(load_changed(first_element + 2, 150, 1) == FACE_OFF_SCREEN, "an element off the right edge is refused");
	check(load_changed(first_element + 3, 78, 1) == FACE_OFF_SCREEN, "an element off the bottom is refused");

	// A broken file leaves the face that was there.
	face_load(face_builtin, size);
	load_changed(0, 'X', 1);
	face_values_t values = {0};
	clear(face_background());
	face_draw(&values, 1);
	int lit = 0;
	for (int y = 0; y < HEIGHT; ++y) {
		for (int x = 0; x < WIDTH; ++x) {
			lit += screen[y][x] != 0;
		}
	}
	check(lit > 0, "the face before a broken file still draws");

	// Every single-byte change of the header and tables is refused, and
	// every change that's sealed again is either refused or stays on screen.
	int tables_end = first_element + 12 * face_builtin[6];
	for (int offset = 0; offset < tables_end; ++offset) {
		if (offset >= 12 && offset < 16) {
			continue;
		}
		for (int value = 0; value < 256; value += 7) {
			if (value == face_builtin[offset]) {
				continue;
			}
			if (load_changed(offset, value, 0) == FACE_OK) {
				printf("FAIL: change at %d to %d not refused\n", offset, value);
				++failures;
			}
			if (load_changed(offset, value, 1) == FACE_OK) {
				off_screen_draws = 0;
				face_values_t any = {0};
				any.has_weather = 1;
				any.celsius = -99;
				face_draw(&any, 1);
				if (off_screen_draws) {
					printf("FAIL: change at %d to %d draws off the screen\n", offset, value);
					++failures;
				}
			}
		}
	}
	face_load(face_builtin, size);
}

// On a coloured background the weather icon has no black square round it:
// its pixels of 0 take the background.
static void test_coloured_background(void)
{
	face_values_t values;
	u32 colour;
	read_case("default", &values, &colour);
	face_load(face_builtin, face_builtin_size);
	face_set_colour(0, 0x203060);
	clear(face_background());
	face_draw(&values, 1);
	int black = 0;
	for (int y = 0; y < HEIGHT; ++y) {
		for (int x = 0; x < WIDTH; ++x) {
			black += screen[y][x] == 0;
		}
	}
	check(values.has_weather && black == 0, "a coloured background leaves no black pixels, weather icon included");
	face_load(face_builtin, face_builtin_size);
}

int main(void)
{
	test_frames();
	test_changes_only();
	test_coloured_background();
	test_temperatures();
	test_broken_files();
	if (failures) {
		printf("test_face: %d failure(s)\n", failures);
		return 1;
	}
	printf("test_face: all passed\n");
	return 0;
}
