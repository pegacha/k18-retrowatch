// How close the main stack has come to the end of the variables below it.
//
// The stack grows down from the top of RAM (0x80C000) towards the last
// variable (_end_bss_ in the linker script); nothing stops it running over
// them. At start-up the free space is filled with a pattern; what's still
// untouched later is the margin that was never used. Reported by 72.
#pragma once

#include "tl_common.h"

// Call first thing in main(), before anything deep runs.
void stack_check_init(void);

// Bytes above the variables never touched since start-up.
u32 stack_check_unused(void);
