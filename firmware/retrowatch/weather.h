// What the phone says about the weather (stock opcode 0x1D) and the
// temperature unit (stock opcode 0x02, the user's settings). Kept in RAM.
#pragma once

#include "tl_common.h"

// `1D 00 01 temp icon …` is the "now" packet: the one the face shows. The
// city and forecast packets are accepted and not kept.
void weather_receive(const u8 *data, int length);

// `02 …`: byte 16 is 1 for °F.
void weather_receive_user_info(const u8 *data, int length);

int weather_known(void);
int weather_code(void);
int weather_celsius(void);
int weather_fahrenheit(void);
