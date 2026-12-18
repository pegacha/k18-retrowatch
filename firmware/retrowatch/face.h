// The clock screen: a RetroWatch face file (.rwf), checked once and then
// drawn from the values the watch has. The format is in
// firmware/faces/README.md.
#pragma once

#include "tl_common.h"

// The format allows 64 (firmware/faces/README.md); the watch keeps room for
// 32, its RAM being short (the built-in face has 16). More is refused.
#define FACE_MAX_ELEMENTS 32
#define FACE_MAX_COLOURS  8

enum face_error {
	FACE_OK = 0,
	FACE_BAD_HEADER,    // magic, version, counts or size
	FACE_BAD_CRC,
	FACE_BAD_ASSET,     // an asset outside the file, or of an unknown kind
	FACE_BAD_ELEMENT,   // an unknown type or source, or a missing asset, colour or glyph
	FACE_OFF_SCREEN,    // an element that doesn't fit on the screen
};

// What a face can show. The hour is already in the app's 12/24-hour format.
typedef struct {
	u8 hour;
	u8 minute;
	u8 second;
	u8 month;
	u8 day;
	u32 steps;
	u8 battery;      // %
	u8 bluetooth;    // connected
	u8 charging;
	u8 has_weather;  // 0 until the phone has sent the weather
	u8 weather;      // the phone's weather code
	s8 celsius;
	u8 fahrenheit;   // show the temperature in °F
} face_values_t;

// Checks the face file and, if it's good, makes it the one drawn. The data
// must stay where it is. Returns a face_error; on an error the face drawn
// before stays.
int face_load(const u8 *data, u32 size);

// Replaces palette colour `index` (0 = background, 1 = the main colour) with
// an RGB888 value, until the next face_load. Returns 0 if the face has no
// such colour.
int face_set_colour(int index, u32 rgb);

// Draws the face: everything if `everything`, else only what changed since
// the last call. The screen must be the background colour before the first
// full draw.
void face_draw(const face_values_t *values, int everything);

// How many colours the face has; 0 before a face is loaded.
int face_colour_count(void);

// The background colour, as RGB565, for clearing the screen.
u16 face_background(void);
