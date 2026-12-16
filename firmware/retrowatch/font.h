// A 5 x 7 dot font for printable ASCII (0x20 to 0x7E).
#pragma once

#include "tl_common.h"

#define FONT_WIDTH  5
#define FONT_HEIGHT 7

// The character's five columns, top dot in bit 0. Characters outside
// printable ASCII get '?'.
const u8 *font_glyph(char c);
