// The I2C bus on PB6/PB7. See i2c_bus.h.

#include "i2c_bus.h"

#include "board.h"
#include "drivers.h"

#define I2C_DIVIDER    12     // 16 MHz / (4 * 12) = 333 kHz, as the stock firmware
#define I2C_TIMEOUT_US 2000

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

static u8 take_bus(u8 device)
{
	u8 spi_setting = reg_spi_sp;
	i2c_set_pin(I2C_GPIO_GROUP_M_B6B7);
	i2c_master_init(device, I2C_DIVIDER);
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

int i2c_write(u8 device, u8 reg, u8 value)
{
	u8 spi_setting = take_bus(device);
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

int i2c_read(u8 device, u8 reg, u8 *out, int length)
{
	u8 spi_setting = take_bus(device);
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
