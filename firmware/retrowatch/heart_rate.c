// Heart rate by autocorrelation. See heart_rate.h.

#include "heart_rate.h"

#define SETTLE_SAMPLES (HEART_RATE_SETTLE_MS * HEART_RATE_NOMINAL_PER_100S / 100000)
#define LOW_PASS_SHIFT 2     // about 0.3 s: the slow part, taken away
#define VALUE_SHIFT    2     // the filtered pulse, scaled down so the sums fit
#define VALUE_LIMIT    2000  // ... and clipped: 2000 * 2000 * 400 fits in 32 bits

// Delays in samples a beat may take: at about 12.35 samples a second, 4 is
// 185 bpm and 18 is 41. One more each side for the interpolation.
#define MIN_LAG 4
#define MAX_LAG 18

static u32 count;               // samples so far
static u32 used;                // samples in the sums
static s32 slow;                // the low-pass, in 1/256
static s32 before[2];           // the last two high-passed samples
static s16 recent[MAX_LAG + 2]; // the last filtered values, newest at `newest`
static int newest;
static s32 sums[MAX_LAG + 2];   // x[n] * x[n - lag], indexed by lag
static s32 energy;              // x[n] * x[n]

void heart_rate_start(void)
{
	count = 0;
	used = 0;
	slow = 0;
	before[0] = before[1] = 0;
	memset(recent, 0, sizeof recent);
	newest = 0;
	memset(sums, 0, sizeof sums);
	energy = 0;
}

static s32 filter(s16 raw)
{
	s32 light = -(s32)raw;
	if (count == 0) {
		slow = light * 256;
	}
	slow += (light * 256 - slow) >> LOW_PASS_SHIFT;
	s32 pulse = light - (slow >> 8);
	s32 value = (before[0] + before[1] + pulse) >> VALUE_SHIFT;  // three samples' sum
	before[0] = before[1];
	before[1] = pulse;
	if (value > VALUE_LIMIT) {
		value = VALUE_LIMIT;
	}
	if (value < -VALUE_LIMIT) {
		value = -VALUE_LIMIT;
	}
	return value;
}

void heart_rate_add(s16 raw)
{
	s32 x = filter(raw);
	++count;
	if (count <= SETTLE_SAMPLES || used >= HEART_RATE_MAX_SAMPLES) {
		return;
	}
	newest = (newest + 1) % (MAX_LAG + 2);
	recent[newest] = (s16)x;
	++used;
	energy += x * x;
	for (int lag = MIN_LAG - 1; lag <= MAX_LAG + 1 && (u32)lag < used; ++lag) {
		sums[lag] += x * recent[(newest + MAX_LAG + 2 - lag) % (MAX_LAG + 2)];
	}
}

static int best_lag(void)
{
	s32 best = 0;
	for (int lag = MIN_LAG; lag <= MAX_LAG; ++lag) {
		if (sums[lag] > best) {
			best = sums[lag];
		}
	}
	// The shortest delay that's a peak and nearly as good as the best: a
	// pulse also matches itself two beats on.
	for (int lag = MIN_LAG; lag <= MAX_LAG; ++lag) {
		if (best > 0 && sums[lag] >= best - best / 5 && sums[lag] >= sums[lag - 1] && sums[lag] >= sums[lag + 1]) {
			return lag;
		}
	}
	return 0;
}

int heart_rate_match(void)
{
	int lag = best_lag();
	if (lag == 0 || energy <= 0) {
		return 0;
	}
	return (int)(sums[lag] / (energy / 100 + 1));
}

int heart_rate_bpm(u32 elapsed_ms)
{
	int lag = best_lag();
	if (used < HEART_RATE_MIN_SAMPLES || lag == 0 || heart_rate_match() < HEART_RATE_MIN_MATCH || elapsed_ms == 0) {
		return 0;
	}
	// The peak between samples: a parabola through the three sums, scaled
	// down so the arithmetic fits. `lag100` is the delay in 1/100 samples.
	s32 a = sums[lag - 1] >> 8;
	s32 b = sums[lag] >> 8;
	s32 c = sums[lag + 1] >> 8;
	s32 curve = a - 2 * b + c;
	s32 lag100 = lag * 100;
	if (curve < 0) {
		lag100 += (a - c) * 50 / curve;
	}
	// The measured rate, in samples per 100 s.
	u32 per_100s = count * 100000 / elapsed_ms;
	int bpm = (int)((u32)60 * per_100s / (u32)lag100);
	if (bpm < HEART_RATE_MIN_BPM || bpm > HEART_RATE_MAX_BPM) {
		return 0;
	}
	return bpm;
}
