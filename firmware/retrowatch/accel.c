// The accelerometer. See accel.h.

#include "accel.h"

#include "drivers.h"
#include "i2c_bus.h"

#define CHIP_ID        0x11   // the SC7A20's answer at WHO_AM_I

enum reg {
	REG_WHO_AM_I    = 0x0F,
	REG_CTRL1       = 0x20,
	REG_CTRL2       = 0x21,
	REG_CTRL3       = 0x22,
	REG_CTRL4       = 0x23,
	REG_CTRL5       = 0x24,
	REG_OUT_X_L     = 0x28,
	REG_FIFO_CTRL   = 0x2E,
	REG_FIFO_SRC    = 0x2F,
	REG_INT1_CFG    = 0x30,
	REG_CLICK_CFG   = 0x38,
};

#define AUTO_INCREMENT     0x80   // set in the register number to read several
#define FIFO_SRC_OVERRUN   0x40
#define FIFO_SRC_EMPTY     0x20
#define FIFO_SRC_COUNT     0x1F
#define CTRL5_REBOOT       0x80

// The stock firmware's set-up for counting steps (2806, at 0x4FFC), in order.
static const u8 kSetup[][2] = {
	{REG_FIFO_CTRL, 0x00},  // FIFO off, to start it clean
	{REG_CLICK_CFG, 0x00},  // no tap detection
	{REG_CTRL1, 0x47},      // 50 Hz, x, y and z on
	{REG_CTRL2, 0x00},      // no high-pass filter
	{REG_CTRL3, 0x00},      // no interrupts
	{REG_CTRL4, 0x98},      // block update, ±4 g, high resolution
	{REG_CTRL5, 0x40},      // FIFO on
	{REG_INT1_CFG, 0x00},
	{REG_FIFO_CTRL, 0x4F},  // FIFO in stream mode
};

static int working;

// ---------------------------------------------------------------------------

int accel_init(void)
{
	working = 0;
	u8 id = 0;
	if (!i2c_read(I2C_ACCEL, REG_WHO_AM_I, &id, 1) || id != CHIP_ID) {
		return 0;
	}
	if (!i2c_write(I2C_ACCEL, REG_CTRL5, CTRL5_REBOOT)) {
		return 0;
	}
	sleep_ms(10);
	for (unsigned i = 0; i < sizeof kSetup / sizeof kSetup[0]; ++i) {
		if (!i2c_write(I2C_ACCEL, kSetup[i][0], kSetup[i][1])) {
			return 0;
		}
	}
	working = 1;
	return 1;
}

static s16 to_milli_g(const u8 *low_high)
{
	// 12 bits, left-aligned; 2 mg a step at ±4 g.
	s16 raw = (s16)(low_high[0] | low_high[1] << 8);
	return (raw >> 4) * 2;
}

int accel_read(accel_sample_t *out, int max)
{
	if (!working) {
		return 0;
	}
	u8 status;
	if (!i2c_read(I2C_ACCEL, REG_FIFO_SRC, &status, 1)) {
		working = 0;
		return 0;
	}
	// The count has 5 bits: a full FIFO reads as 0 but not empty.
	int count = status & FIFO_SRC_COUNT;
	if ((status & FIFO_SRC_OVERRUN) || (count == 0 && !(status & FIFO_SRC_EMPTY))) {
		count = ACCEL_FIFO;
	}
	if (count > max) {
		count = max;
	}
	for (int i = 0; i < count; ++i) {
		u8 data[6];
		if (!i2c_read(I2C_ACCEL, REG_OUT_X_L | AUTO_INCREMENT, data, sizeof data)) {
			working = 0;
			return i;
		}
		out[i].x = to_milli_g(data);
		out[i].y = to_milli_g(data + 2);
		out[i].z = to_milli_g(data + 4);
	}
	return count;
}

int accel_working(void)
{
	return working;
}
