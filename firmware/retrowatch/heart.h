// The heart-rate sensor: an optical (PPG) sensor at I2C 0x38, on the
// accelerometer's bus. The part is unknown: no markings, no name in the
// stock firmware, and register 0x0F reads 0x73. It's driven as the stock
// firmware 2806 drives it (see the "Stock Firmware" and Hardware notes):
//   probe  0x17E18: a set-up whose first registers must read back, ID 0x73;
//   start  0x17BC6: the measuring set-up, then 00 = 13;
//   stop   0x17CD4: 00 = 00, 01 = 00, 3A = 00, 7F = 01;
//   read   0x17520: a sample count at 3D, then 3 bytes a sample from 20.
// The stock firmware also calibrates the LED and the gain (0x17738); that
// isn't copied. Instead the start uses what showed a pulse on the wrist
// (2026-12-18): its calibration's sample period 01D8 (about 12.35 samples a
// second), the FIFO on, and the LED at full drive.
//
// A measurement runs the sensor for HEART_MEASURE_MS and gives its samples
// to heart_rate.h; heart_poll() does the reading, from the main loop.
#pragma once

#include "tl_common.h"

#define HEART_SAMPLE_SIZE 3  // as register 20 gives them: high, low, a tag
#define HEART_MEASURE_MS  30000

// Probes the sensor and leaves it stopped. Returns 1 if it answered.
int heart_init(void);

int heart_present(void);

void heart_start(void);
void heart_stop(void);
int heart_running(void);

// Reads up to `max` waiting samples, HEART_SAMPLE_SIZE bytes each, into
// `out`. Returns how many, 0 if none or not running.
int heart_read(u8 *out, int max);

void heart_measure_start(void);
int heart_measuring(void);
int heart_measure_seconds_left(void);

// The last measurement's heart rate, 0 if it found none, none ran, or one
// is running.
int heart_last_bpm(void);

// Call on every main-loop pass.
void heart_poll(void);

// Direct register access, for tests: 1 if the sensor acknowledged.
int heart_write_register(u8 reg, u8 value);
int heart_read_registers(u8 reg, u8 *out, int length);
