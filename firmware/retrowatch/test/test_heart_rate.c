// Host test of the heart rate (heart_rate.c) on made-up pulses shaped like
// the KW18's: a sharp beat about 1 % of a level near -13,400 (more light
// reads lower), a slow drift as the sensor settles, and noise, at the
// sensor's 12.35 samples a second.

#include <math.h>
#include <stdio.h>
#include <stdlib.h>

#include "heart_rate.h"

#define RATE 12.35  // the sensor's samples a second, as measured on the watch
#define PI 3.14159265358979

static int failures;

static void check(int ok, const char *what)
{
	printf("%s %s\n", ok ? "ok  " : "FAIL", what);
	if (!ok) {
		++failures;
	}
}

static unsigned noise_state = 12345;

// Roughly even noise in [-amplitude, amplitude].
static double noise(double amplitude)
{
	noise_state = noise_state * 1103515245u + 12345u;
	return ((int)((noise_state >> 16) % 2001) - 1000) / 1000.0 * amplitude;
}

// Feeds `seconds` of a pulse at `bpm` (0: no pulse) and returns the rate.
static int run(double bpm, double seconds, double pulse_size, double noise_size)
{
	heart_rate_start();
	int samples = (int)(seconds * RATE);
	for (int i = 0; i < samples; ++i) {
		double t = i / RATE;
		double light = 13400 + 400 * exp(-t / 2.0);  // settling
		if (bpm > 0) {
			double phase = fmod(t * bpm / 60.0, 1.0);
			light += pulse_size * pow(0.5 + 0.5 * cos(2 * PI * phase), 6);
		}
		light += noise(noise_size);
		heart_rate_add((s16)-lround(light));
	}
	return heart_rate_bpm((u32)(samples * 1000 / RATE));
}

static void check_rate(double bpm)
{
	char what[80];
	int found = run(bpm, 30, 150, 30);
	snprintf(what, sizeof what, "%.0f bpm over 30 s reads %d (within 3; match %d %%)", bpm, found, heart_rate_match());
	check(abs(found - (int)lround(bpm)) <= 3, what);
}

int main(void)
{
	check_rate(50);
	check_rate(72);
	check_rate(81);
	check_rate(100);
	check_rate(140);

	for (int i = 0; i < 4; ++i) {
		check(run(0, 30, 0, 150) == 0, "noise alone: no reading");
	}
	check(run(72, 4, 150, 30) == 0, "the sensor's first 3 s and one more: no reading");

	run(72, 30, 150, 30);
	heart_rate_start();
	check(heart_rate_match() == 0 && heart_rate_bpm(30000) == 0, "starting again forgets the samples");

	char what[80];
	int found = run(72, 30, 150, 30);
	snprintf(what, sizeof what, "the measured time sets the rate: the same samples as 15 %% slower read %d",
	         heart_rate_bpm((u32)(30 * 1000 * 1.15)));
	check(abs(heart_rate_bpm((u32)(30 * 1000 * 1.15)) - (int)lround(found / 1.15)) <= 1, what);

	if (failures) {
		printf("test_heart_rate: %d failed\n", failures);
		return 1;
	}
	printf("test_heart_rate: all passed\n");
	return 0;
}
