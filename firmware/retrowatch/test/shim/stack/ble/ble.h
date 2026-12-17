// Host stand-in for the SDK's Bluetooth power management calls power.c uses.
#pragma once

#include "tl_common.h"

#define SUSPEND_DISABLE 0
#define SUSPEND_ADV     0x01
#define SUSPEND_CONN    0x02
#define PM_WAKEUP_CORE  0x20

void bls_pm_setSuspendMask(u8 mask);
void bls_pm_setWakeupSource(u16 source);
void bls_pm_setAppWakeupLowPower(u32 wakeup_tick, u8 enable);
