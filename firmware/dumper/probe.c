// Board probes. See probe.h.

#include "probe.h"

#include "drivers.h"

#define SWS_PIN_ID       23        // PC7
#define I2C_HALF_PERIOD  5         // µs: about 100 kHz
#define I2C_STRETCH_US   1000      // longest a device may hold SCL low

static u8 watched_levels[3];

static GPIO_PinTypeDef pin_from_id(int id)
{
	return (GPIO_PinTypeDef)(((id / 8) << 8) | BIT(id % 8));
}

static int pin_id_allowed(int id)
{
	return id >= 0 && id < PROBE_PIN_COUNT && id != SWS_PIN_ID;
}

// ---------------------------------------------------------------------------
// Pin states.

void probe_gpio_snapshot(u8 *out)
{
	for (int port = 0; port < 3; ++port) {
		u32 base = 0x580 + port * 8;
		out[port * 5 + 0] = REG_ADDR8(base + 0);  // input level
		out[port * 5 + 1] = REG_ADDR8(base + 1);  // input enable
		out[port * 5 + 2] = REG_ADDR8(base + 2);  // output enable, 1 = off
		out[port * 5 + 3] = REG_ADDR8(base + 3);  // output latch
		out[port * 5 + 4] = REG_ADDR8(base + 6);  // 1 = plain GPIO
	}
}

static void read_levels(u8 *levels)
{
	levels[0] = reg_gpio_pa_in;
	levels[1] = reg_gpio_pb_in;
	levels[2] = reg_gpio_pc_in;
}

void probe_watch_start(void)
{
	for (int id = 0; id < PROBE_PIN_COUNT; ++id) {
		if (pin_id_allowed(id)) {
			gpio_set_input_en(pin_from_id(id), 1);
		}
	}
	read_levels(watched_levels);
}

int probe_watch_changed(u8 *levels)
{
	read_levels(levels);
	int changed = levels[0] != watched_levels[0] || levels[1] != watched_levels[1]
		|| levels[2] != watched_levels[2];
	memcpy(watched_levels, levels, 3);
	return changed;
}

// ---------------------------------------------------------------------------
// Bit-banged I2C, open drain only: the output latch stays 0, and a line is
// "high" by switching its output off and letting the pull-up raise it.

typedef struct {
	GPIO_PinTypeDef sda;
	GPIO_PinTypeDef scl;
} i2c_pins_t;

static void line_low(GPIO_PinTypeDef pin)
{
	gpio_set_output_en(pin, 1);
}

static void line_release(GPIO_PinTypeDef pin)
{
	gpio_set_output_en(pin, 0);
}

static int wait_scl_high(const i2c_pins_t *bus)
{
	u32 start = clock_time();
	while (!gpio_read(bus->scl)) {
		if (clock_time_exceed(start, I2C_STRETCH_US)) {
			return 0;
		}
	}
	return 1;
}

static void bus_open(const i2c_pins_t *bus)
{
	GPIO_PinTypeDef pins[2] = {bus->sda, bus->scl};
	for (int i = 0; i < 2; ++i) {
		gpio_set_output_en(pins[i], 0);
		gpio_write(pins[i], 0);
		gpio_set_input_en(pins[i], 1);
		gpio_setup_up_down_resistor(pins[i], GPIO_PULL_UP_10K);
		gpio_set_func(pins[i], AS_GPIO);
	}
	sleep_us(50);
}

static void bus_close(const i2c_pins_t *bus)
{
	line_release(bus->sda);
	line_release(bus->scl);
	gpio_setup_up_down_resistor(bus->sda, GPIO_PULL_UP_DOWN_FLOAT);
	gpio_setup_up_down_resistor(bus->scl, GPIO_PULL_UP_DOWN_FLOAT);
}

static void bus_start(const i2c_pins_t *bus)
{
	line_release(bus->sda);
	line_release(bus->scl);
	wait_scl_high(bus);
	sleep_us(I2C_HALF_PERIOD);
	line_low(bus->sda);
	sleep_us(I2C_HALF_PERIOD);
	line_low(bus->scl);
}

static void bus_stop(const i2c_pins_t *bus)
{
	line_low(bus->sda);
	sleep_us(I2C_HALF_PERIOD);
	line_release(bus->scl);
	wait_scl_high(bus);
	sleep_us(I2C_HALF_PERIOD);
	line_release(bus->sda);
	sleep_us(I2C_HALF_PERIOD);
}

static int clock_bit(const i2c_pins_t *bus, int bit)
{
	if (bit) {
		line_release(bus->sda);
	} else {
		line_low(bus->sda);
	}
	sleep_us(I2C_HALF_PERIOD);
	line_release(bus->scl);
	wait_scl_high(bus);
	int read = gpio_read(bus->sda) ? 1 : 0;
	sleep_us(I2C_HALF_PERIOD);
	line_low(bus->scl);
	return read;
}

// Returns 1 when the device acknowledged.
static int send_byte(const i2c_pins_t *bus, u8 value)
{
	for (int bit = 7; bit >= 0; --bit) {
		clock_bit(bus, (value >> bit) & 1);
	}
	return clock_bit(bus, 1) == 0;
}

static u8 receive_byte(const i2c_pins_t *bus, int acknowledge)
{
	u8 value = 0;
	for (int bit = 0; bit < 8; ++bit) {
		value = (value << 1) | clock_bit(bus, 1);
	}
	clock_bit(bus, acknowledge ? 0 : 1);
	return value;
}

static int open_checked(int sda, int scl, i2c_pins_t *bus)
{
	if (!pin_id_allowed(sda) || !pin_id_allowed(scl) || sda == scl) {
		return PROBE_ERR_BAD_PIN;
	}
	bus->sda = pin_from_id(sda);
	bus->scl = pin_from_id(scl);
	bus_open(bus);
	if (!gpio_read(bus->sda) || !gpio_read(bus->scl)) {
		bus_close(bus);
		return PROBE_ERR_BUS_LOW;
	}
	return PROBE_OK;
}

int probe_i2c_scan(int sda, int scl, u8 *found, int max_found, int *count)
{
	i2c_pins_t bus;
	*count = 0;
	int error = open_checked(sda, scl, &bus);
	if (error != PROBE_OK) {
		return error;
	}
	for (u8 address = 0x08; address <= 0x77; ++address) {
		bus_start(&bus);
		int acked = send_byte(&bus, address << 1);
		bus_stop(&bus);
		if (acked && *count < max_found) {
			found[(*count)++] = address;
		}
	}
	bus_close(&bus);
	return PROBE_OK;
}

int probe_i2c_read(int sda, int scl, u8 address, u8 reg, u8 *data, int length)
{
	i2c_pins_t bus;
	int error = open_checked(sda, scl, &bus);
	if (error != PROBE_OK) {
		return error;
	}

	bus_start(&bus);
	int acked = send_byte(&bus, address << 1) && send_byte(&bus, reg);
	if (acked) {
		bus_start(&bus);  // repeated start
		acked = send_byte(&bus, (address << 1) | 1);
	}
	if (acked) {
		for (int i = 0; i < length; ++i) {
			data[i] = receive_byte(&bus, i + 1 < length);
		}
	}
	bus_stop(&bus);
	bus_close(&bus);
	return acked ? PROBE_OK : PROBE_ERR_NO_ACK;
}
