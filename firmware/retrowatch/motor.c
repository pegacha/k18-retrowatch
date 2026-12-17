// The vibration motor. See motor.h.

#include "motor.h"

#include "board.h"
#include "drivers.h"

static int buzzes_left;
static int on;
static u32 on_us;
static u32 off_us;
static u32 since;

static void set_motor(int run)
{
	on = run;
	gpio_write(PIN_MOTOR, run);
	gpio_setup_up_down_resistor(PIN_MOTOR, run ? PM_PIN_PULLUP_10K : PM_PIN_PULLDOWN_100K);
	since = clock_time();
}

void motor_init(void)
{
	gpio_set_func(PIN_MOTOR, AS_GPIO);
	gpio_set_input_en(PIN_MOTOR, 0);
	gpio_set_output_en(PIN_MOTOR, 1);
	set_motor(0);
}

void motor_pattern(int count, int on_ms, int off_ms)
{
	buzzes_left = count;
	on_us = on_ms * 1000;
	off_us = off_ms * 1000;
	if (buzzes_left > 0) {
		--buzzes_left;
		set_motor(1);
	}
}

void motor_stop(void)
{
	buzzes_left = 0;
	set_motor(0);
}

void motor_poll(void)
{
	if (on) {
		if (clock_time_exceed(since, on_us)) {
			set_motor(0);
		}
	} else if (buzzes_left > 0 && clock_time_exceed(since, off_us)) {
		--buzzes_left;
		set_motor(1);
	}
}

int motor_running(void)
{
	return on || buzzes_left > 0;
}
