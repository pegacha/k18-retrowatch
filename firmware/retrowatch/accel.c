// The accelerometer. See accel.h.
//
// The I2C master shares its hardware with the SPI master the screen uses.
// Like the stock firmware, every transfer sets the pins and the master up,
// and gives them back after; the SPI setting is put back too. Every wait
// has a time limit, so a chip that stops answering can't hang the watch.

#include "accel.h"

#include "board.h"
#include "drivers.h"

#define I2C_ADDRESS    0x30   // 0x18, shifted: the SDK wants the write address
#define I2C_DIVIDER    12     // 16 MHz / (4 * 12) = 333 kHz, as the stock firmware
#define I2C_TIMEOUT_US 2000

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
// The bus.

static int wait_done(void)
{
	u32 start = clock_time();
	while (reg_i2c_status & FLD_I2C_CMD_BUSY) {
		if (clock_time_exceed(start, I2C_TIMEOUT_US)) {
			return 0;
		}
	}
	return 1;
}

static u8 take_bus(void)
{
	u8 spi_setting = reg_spi_sp;
	i2c_set_pin(I2C_GPIO_GROUP_M_B6B7);
	i2c_master_init(I2C_ADDRESS, I2C_DIVIDER);
	return spi_setting;
}

// The pins go back to inputs (their pull-ups keep the bus high) and the
// SPI master gets its setting back.
static void give_bus(u8 spi_setting)
{
	gpio_set_func(PIN_ACCEL_SCL, AS_GPIO);
	gpio_set_func(PIN_ACCEL_SDA, AS_GPIO);
	gpio_set_output_en(PIN_ACCEL_SCL, 0);
	gpio_set_output_en(PIN_ACCEL_SDA, 0);
	reg_spi_sp = spi_setting;
}

static int stop(int ok)
{
	reg_i2c_ctrl = FLD_I2C_CMD_STOP;
	return wait_done() && ok;
}

// Start, the chip's write address, the register number.
static int start_at(u8 reg)
{
	reg_i2c_id &= ~FLD_I2C_WRITE_READ_BIT;
	reg_i2c_adr = reg;
	reg_i2c_ctrl = FLD_I2C_CMD_ID | FLD_I2C_CMD_ADDR | FLD_I2C_CMD_START;
	return wait_done();
}

static int write_register(u8 reg, u8 value)
{
	u8 spi_setting = take_bus();
	int ok = start_at(reg);
	if (ok) {
		reg_i2c_di = value;
		reg_i2c_ctrl = FLD_I2C_CMD_DI;
		ok = wait_done();
	}
	ok = stop(ok);
	give_bus(spi_setting);
	return ok;
}

// Reads `length` bytes from `reg` on; with AUTO_INCREMENT in `reg`, from
// the registers after it.
static int read_registers(u8 reg, u8 *out, int length)
{
	u8 spi_setting = take_bus();
	int ok = start_at(reg);
	if (ok) {
		reg_i2c_id |= FLD_I2C_WRITE_READ_BIT;
		reg_i2c_ctrl = FLD_I2C_CMD_ID | FLD_I2C_CMD_START;
		ok = wait_done();
	}
	for (int i = 0; ok && i < length; ++i) {
		// The last byte goes without the master's acknowledge, as the SDK does it.
		int last = i == length - 1;
		reg_i2c_ctrl = FLD_I2C_CMD_DI | FLD_I2C_CMD_READ_ID | (last ? FLD_I2C_CMD_ACK : 0);
		ok = wait_done();
		out[i] = reg_i2c_di;
	}
	ok = stop(ok);
	give_bus(spi_setting);
	return ok;
}

// ---------------------------------------------------------------------------

int accel_init(void)
{
	working = 0;
	u8 id = 0;
	if (!read_registers(REG_WHO_AM_I, &id, 1) || id != CHIP_ID) {
		return 0;
	}
	if (!write_register(REG_CTRL5, CTRL5_REBOOT)) {
		return 0;
	}
	sleep_ms(10);
	for (unsigned i = 0; i < sizeof kSetup / sizeof kSetup[0]; ++i) {
		if (!write_register(kSetup[i][0], kSetup[i][1])) {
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
	if (!read_registers(REG_FIFO_SRC, &status, 1)) {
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
		if (!read_registers(REG_OUT_X_L | AUTO_INCREMENT, data, sizeof data)) {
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
