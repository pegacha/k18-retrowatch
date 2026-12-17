// The battery level, measured as the stock firmware 2806 measures it: the
// voltage on PB1 through the ADC, smoothed, then the stock table to percent.
#pragma once

#include "tl_common.h"

// Takes the first reading. Call after the Bluetooth stack is set up: its
// start-up uses the ADC for a random seed.
void battery_init(void);

// Call often: reads again every BATTERY_EVERY_MS.
void battery_poll(void);

int battery_percent(void);

// The smoothed voltage at the pin, in mV.
int battery_millivolts(void);

// Pure arithmetic, for tests: the stock table from mV at the pin to percent.
int battery_percent_from_mv(int millivolts);
