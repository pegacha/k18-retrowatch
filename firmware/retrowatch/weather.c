// The weather from the phone. See weather.h.

#include "weather.h"

#define PART_NOW           1
#define USER_INFO_UNIT     16
#define SIGN_BIT           0x80

static int known;
static int code;
static int celsius;
static int fahrenheit;

void weather_receive(const u8 *data, int length)
{
	if (length < 5 || data[1] != 0 || data[2] != PART_NOW) {
		return;
	}
	// Sign and magnitude: -5 °C is 0x85.
	int magnitude = data[3] & ~SIGN_BIT;
	celsius = (data[3] & SIGN_BIT) ? -magnitude : magnitude;
	code = data[4];
	known = 1;
}

void weather_receive_user_info(const u8 *data, int length)
{
	if (length > USER_INFO_UNIT) {
		fahrenheit = data[USER_INFO_UNIT] == 1;
	}
}

int weather_known(void)
{
	return known;
}

int weather_code(void)
{
	return code;
}

int weather_celsius(void)
{
	return celsius;
}

int weather_fahrenheit(void)
{
	return fahrenheit;
}
