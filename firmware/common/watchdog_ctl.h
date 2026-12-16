// The hardware watchdog, used directly: the SDK's wd_* helpers compile to
// nothing unless the sample config enables them. A watchdog reset restarts
// the chip through the boot ROM, which then picks the bank to boot again.
#pragma once

#include "drivers.h"

static inline void watchdog_start(u32 timeout_ms)
{
	u32 ticks = (timeout_ms * CLOCK_SYS_CLOCK_1MS) >> WATCHDOG_TIMEOUT_COEFF;
	reg_tmr_ctrl = (reg_tmr_ctrl & ~FLD_TMR_WD_CAPT) | MASK_VAL(FLD_TMR_WD_CAPT, ticks);
	reg_tmr_ctrl |= FLD_TMR_WD_EN;
}

static inline void watchdog_feed(void)
{
	reg_tmr_sta = FLD_TMR_STA_WD;
}
