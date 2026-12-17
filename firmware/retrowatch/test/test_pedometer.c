// Host test of pedometer.c with made-up motion: walking and running count
// about right; standing, taps, a short shuffle and slow arm movements don't
// count.
//
// Run from firmware/retrowatch: make test

#include <math.h>
#include <stdio.h>
#include <stdlib.h>

#include "pedometer.h"

#define RATE 50
#define PI 3.14159265358979

static int failures;

static double noise(double size)
{
	return size * ((double)rand() / RAND_MAX * 2 - 1);
}

// The size of the acceleration swings at `hertz` around 1 g, with noise, on
// a wrist tilted so the swing shows on every axis.
static int count(double seconds, double hertz, double swing_mg, double noise_mg)
{
	pedometer_reset();
	int steps = 0;
	for (int i = 0; i < seconds * RATE; ++i) {
		double t = (double)i / RATE;
		double size = 1000 + swing_mg * sin(2 * PI * hertz * t);
		steps += pedometer_add((int)(size * 0.3 + noise(noise_mg)), (int)(size * 0.5 + noise(noise_mg)),
		                       (int)(size * 0.81 + noise(noise_mg)));
	}
	return steps;
}

static void expect_about(const char *what, int got, int want)
{
	int ok = got >= want - want / 20 - 1 && got <= want + want / 20 + 1;
	printf("%-28s %4d steps (want about %d)%s\n", what, got, want, ok ? "" : "  FAIL");
	failures += !ok;
}

static void expect_none(const char *what, int got)
{
	printf("%-28s %4d steps (want 0)%s\n", what, got, got ? "  FAIL" : "");
	failures += got != 0;
}

int main(void)
{
	srand(1);
	expect_about("walking, 60 s at 1.8/s", count(60, 1.8, 300, 30), 108);
	expect_about("slow walk, 60 s at 1.2/s", count(60, 1.2, 200, 20), 72);
	expect_about("running, 30 s at 2.8/s", count(30, 2.8, 700, 60), 84);
	expect_none("standing still", count(60, 1.8, 0, 25));
	expect_none("slow arm moves, 0.3/s", count(60, 0.3, 400, 20));
	expect_none("five steps", count(5 / 1.8, 1.8, 300, 20));

	// Sharp taps every 3 s.
	pedometer_reset();
	int steps = 0;
	for (int i = 0; i < 60 * RATE; ++i) {
		int tap = i % (3 * RATE) < 3 ? 1500 : 0;
		steps += pedometer_add(0, 0, 1000 + tap + (int)noise(20));
	}
	expect_none("taps every 3 s", steps);

	if (failures) {
		printf("test_pedometer: %d failure(s)\n", failures);
		return 1;
	}
	printf("test_pedometer: all passed\n");
	return 0;
}
