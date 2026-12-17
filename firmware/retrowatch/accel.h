// The KW18's accelerometer: a Silan SC7A20 (LIS3DH-like) at I2C address
// 0x18, on PB6/PB7. Set up as the stock firmware 2806 sets it up for step
// counting: 50 samples a second, ±4 g, into its 32-sample FIFO.
#pragma once

#include "tl_common.h"

#define ACCEL_RATE_HZ 50
#define ACCEL_FIFO    32

typedef struct {
	s16 x;  // milli-g
	s16 y;
	s16 z;
} accel_sample_t;

// Checks the chip's ID and sets it up. Returns 1 if it answered as an
// SC7A20; else the accelerometer is left alone and accel_read reads nothing.
int accel_init(void);

// Reads up to `max` samples waiting in the FIFO, oldest first. Returns how
// many; 0 if none, or if the chip stopped answering (then it stays off).
int accel_read(accel_sample_t *out, int max);

int accel_working(void);
