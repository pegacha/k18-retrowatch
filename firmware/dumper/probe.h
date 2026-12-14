// Read-mostly probes for working out the board: pin states, buttons, I2C
// devices, chip and flash IDs. Nothing here drives a pin high: I2C lines are
// pulled low or released (open drain), and the SWS pin (PC7) is never touched.
#pragma once

#include "tl_common.h"

#define PROBE_PIN_COUNT 24  // PA0..PA7, PB0..PB7, PC0..PC7 as pin ids 0..23

enum probe_error {
	PROBE_OK = 0,
	PROBE_ERR_BAD_PIN,   // out of range, the SWS pin, or SDA == SCL
	PROBE_ERR_BUS_LOW,   // a line stays low with the pull-ups on: not an idle I2C bus
	PROBE_ERR_NO_ACK,    // the device didn't answer
};

// Per port A, B, C: input level, input enable, output enable (inverted, as
// the register holds it), output latch, GPIO-function bits. 15 bytes.
void probe_gpio_snapshot(u8 *out);

// Turns input on for every pin except SWS and remembers the levels.
void probe_watch_start(void);
// Fills levels[3] and returns 1 when any pin changed since the last call.
int probe_watch_changed(u8 *levels);

// Lists the 7-bit addresses that acknowledge, at most max_found of them.
int probe_i2c_scan(int sda, int scl, u8 *found, int max_found, int *count);

// Writes the register number, then reads length bytes back.
int probe_i2c_read(int sda, int scl, u8 address, u8 reg, u8 *data, int length);
