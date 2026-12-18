// Raise to wake. See raise.h.

#include "raise.h"

#define SIDEWAYS_SAMPLES (RAISE_SIDEWAYS_MS / RAISE_SAMPLE_MS)
#define TURN_SAMPLES     (RAISE_TURN_MS / RAISE_SAMPLE_MS)
#define HOLD_SAMPLES     (RAISE_HOLD_MS / RAISE_SAMPLE_MS)

static int sideways_run;  // samples in a row facing sideways
static int turn_left;     // samples left to turn in, once it was sideways long enough
static int facing_run;    // samples in a row facing up or down

void raise_reset(void)
{
	sideways_run = 0;
	turn_left = 0;
	facing_run = 0;
}

int raise_add(s16 x, s16 y, s16 z)
{
	int across = z < 0 ? -z : z;

	if (across < RAISE_SIDEWAYS_MG) {
		facing_run = 0;
		if (sideways_run < SIDEWAYS_SAMPLES) {
			++sideways_run;
		}
		if (sideways_run >= SIDEWAYS_SAMPLES) {
			turn_left = TURN_SAMPLES;
		}
		return 0;
	}

	sideways_run = 0;
	if (turn_left == 0) {
		facing_run = 0;
		return 0;
	}
	--turn_left;
	if (across < RAISE_FACING_MG) {
		facing_run = 0;  // still turning
		return 0;
	}
	if (++facing_run < HOLD_SAMPLES) {
		return 0;
	}
	raise_reset();
	return 1;
}
