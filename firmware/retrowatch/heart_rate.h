// Heart rate from the optical sensor's raw samples (heart.h), by
// autocorrelation: the pulse is filtered out of the slow light level, then
// compared with itself at each delay a heartbeat could take; the best match
// is the beat's period.
//
// The KW18's pulse is weak and noisy (2026-12-18, a resting wrist): single
// peaks don't tell beats from noise, but the whole window's rhythm does.
// Noise alone matches itself at no delay better than HEART_RATE_MIN_MATCH;
// the pulse did at 0.5 to 0.7. Below it there's no reading.
// No hardware here: test/test_heart_rate.c drives it.
#pragma once

#include "tl_common.h"

// Samples a second as the sensor gives them with period 0x01D8 (about
// 12.35), in hundredths: only to skip its start. The rate itself comes from
// the time the caller measured.
#define HEART_RATE_NOMINAL_PER_100S 1235

#define HEART_RATE_SETTLE_MS  3000  // the sensor's start, skipped
#define HEART_RATE_MIN_BPM    40
#define HEART_RATE_MAX_BPM    150
#define HEART_RATE_MIN_MATCH  30    // percent: how well the pulse must repeat
#define HEART_RATE_MIN_SAMPLES 100  // about 8 s after the start: fewer give no reading
#define HEART_RATE_MAX_SAMPLES 400  // about 30 s; later samples aren't used

void heart_rate_start(void);

// One raw sample, as register 20 gives it (signed; more light reads lower).
void heart_rate_add(s16 raw);

// Beats per minute from the samples so far, which took `elapsed_ms` from
// the first, or 0 if there are too few, the pulse doesn't repeat well
// enough or the rate is out of range.
int heart_rate_bpm(u32 elapsed_ms);

// How well the pulse repeats at its best delay, in percent.
int heart_rate_match(void);
