// The I2C bus on PB6/PB7: the accelerometer (0x18) and the heart-rate
// sensor (0x38).
//
// The I2C master shares its hardware with the SPI master the screen uses.
// Like the stock firmware, every transfer sets the pins and the master up,
// and gives them back after; the SPI setting is put back too. Every wait
// has a time limit, so a chip that stops answering can't hang the watch.
#pragma once

#include "tl_common.h"

// Devices by their write address, as the SDK and the stock firmware name
// them: the 7-bit address shifted left.
#define I2C_ACCEL 0x30   // 0x18
#define I2C_HEART 0x70   // 0x38

// Each returns 1 if the device acknowledged everything.
int i2c_write(u8 device, u8 reg, u8 value);

// Reads `length` bytes from `reg` on. The accelerometer reads on from the
// registers after `reg` only with 0x80 set in `reg`.
int i2c_read(u8 device, u8 reg, u8 *out, int length);
