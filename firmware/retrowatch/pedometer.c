// Step counting. See pedometer.h.

#include "pedometer.h"

#define RATE_HZ        50
#define MIN_GAP        (RATE_HZ / 4)   // 0.25 s: faster than running
#define MAX_GAP        (RATE_HZ * 2)   // 2 s: slower than walking
#define RISE_MG        80              // above the average by this much...
#define FALL_MG        40              // ...then below it by this much is a swing

// Fixed point: values are kept times 16 so the averages don't lose the
// small changes.
#define SCALE          16
#define SMOOTH_SHIFT   2               // the signal: an average of about 4 samples
#define AVERAGE_SHIFT  6               // its running average: about 64 samples

static int started;
static int risen;
static int counting;
static int pending;
static u32 sample;
static u32 last_step;
static int have_last;
static s32 smooth;
static s32 average;

static u32 square_root(u32 value)
{
	u32 root = 0;
	u32 bit = 1u << 30;
	while (bit > value) {
		bit >>= 2;
	}
	while (bit) {
		if (value >= root + bit) {
			value -= root + bit;
			root = (root >> 1) + bit;
		} else {
			root >>= 1;
		}
		bit >>= 2;
	}
	return root;
}

void pedometer_reset(void)
{
	started = 0;
	risen = 0;
	counting = 0;
	pending = 0;
	sample = 0;
	have_last = 0;
}

// A full swing ended at this sample: is it a step of a walk?
static int swing(void)
{
	u32 gap = sample - last_step;
	if (have_last && gap < MIN_GAP) {
		return 0;  // too soon: part of the same step
	}
	if (!have_last || gap > MAX_GAP) {
		// The first step of what may become a walk.
		have_last = 1;
		last_step = sample;
		counting = 0;
		pending = 1;
		return 0;
	}
	last_step = sample;
	if (counting) {
		return 1;
	}
	if (++pending < PEDOMETER_RUN) {
		return 0;
	}
	counting = 1;
	int confirmed = pending;
	pending = 0;
	return confirmed;
}

int pedometer_add(int x, int y, int z)
{
	s32 size = square_root((u32)(x * x + y * y + z * z)) * SCALE;
	++sample;
	if (!started) {
		started = 1;
		smooth = size;
		average = size;
		return 0;
	}
	smooth += (size - smooth) >> SMOOTH_SHIFT;
	average += (smooth - average) >> AVERAGE_SHIFT;
	s32 above = smooth - average;

	if (!risen) {
		if (above > RISE_MG * SCALE) {
			risen = 1;
		}
		return 0;
	}
	if (above < -FALL_MG * SCALE) {
		risen = 0;
		return swing();
	}
	return 0;
}
