// Host test of raise to wake (raise.c), on made-up sample runs at 50 a
// second: the arm hanging, then turned to look, either face; lying on a
// table; turning too slowly; a glance too short; a swing through.

#include <stdio.h>
#include <stdlib.h>

#include "raise.h"

static int failures;

static void check(int ok, const char *what)
{
	printf("%s %s\n", ok ? "ok  " : "FAIL", what);
	if (!ok) {
		++failures;
	}
}

// Feeds `ms` of samples with z going linearly from z0 to z1. Returns how
// many raises it saw.
static int run(int ms, int z0, int z1)
{
	int samples = ms / RAISE_SAMPLE_MS;
	int raises = 0;
	for (int i = 0; i < samples; ++i) {
		int z = z0 + (z1 - z0) * i / (samples > 1 ? samples - 1 : 1);
		raises += raise_add(980, 0, (s16)z);
	}
	return raises;
}

int main(void)
{
	raise_reset();
	run(1000, 0, 100);
	check(run(400, 100, 950) + run(300, 950, 950) == 1, "arm down, then turned face up and held: one raise");
	check(run(2000, 950, 950) == 0, "held there: no second raise");

	raise_reset();
	run(1000, 50, 50);
	check(run(400, 50, -950) + run(300, -950, -950) == 1, "the other face counts too");

	raise_reset();
	check(run(5000, 1000, 1000) == 0, "lying on a table: never");

	raise_reset();
	run(200, 0, 0);
	check(run(100, 0, 950) + run(300, 950, 950) == 0, "sideways too briefly first: no");

	raise_reset();
	run(1000, 0, 0);
	check(run(1600, 600, 600) + run(300, 950, 950) == 0, "stuck half-turned longer than the turn allows: no");

	raise_reset();
	run(1000, 0, 0);
	check(run(300, 0, 950) + run(60, 950, 950) + run(400, 300, 300) == 0, "a glance shorter than the hold: no");

	raise_reset();
	run(1000, 0, 0);
	int swings = 0;
	for (int i = 0; i < 10; ++i) {
		swings += run(300, 0, 900) + run(60, 900, 900) + run(300, 900, 0);
	}
	check(swings == 0, "swinging through facing without holding: no");

	if (failures) {
		printf("test_raise: %d failed\n", failures);
		return 1;
	}
	printf("test_raise: all passed\n");
	return 0;
}
