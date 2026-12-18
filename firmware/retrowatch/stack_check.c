// How close the main stack has come to the variables. See stack_check.h.

#include "stack_check.h"

#define PATTERN 0x5A
#define KEEP_BELOW_HERE 64  // left alone under the caller's frame

extern u8 _end_bss_[];  // from the linker script

void stack_check_init(void)
{
	u8 here;
	for (u8 *p = _end_bss_; p < &here - KEEP_BELOW_HERE; ++p) {
		*p = PATTERN;
	}
}

u32 stack_check_unused(void)
{
	u8 here;
	u8 *p = _end_bss_;
	while (p < &here && *p == PATTERN) {
		++p;
	}
	return p - _end_bss_;
}
