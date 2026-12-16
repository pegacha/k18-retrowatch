// Host stand-in for the SDK's drivers.h: the flash driver and the registers
// restore.c and watchdog_ctl.h touch, backed by test_restore.c.
#pragma once

#include "tl_common.h"

void flash_read_data(unsigned long addr, unsigned long len, unsigned char *buf);
void flash_page_program(unsigned long addr, unsigned long len, unsigned char *buf);
void flash_erase_sector(unsigned long addr);
u8 host_register(u32 address);

static inline u8 irq_disable(void) { return 1; }
static inline void irq_restore(u8 previous) { (void)previous; }

#define REG_ADDR8(address)       host_register(address)
#define CLOCK_SYS_CLOCK_1MS      16000
#define WATCHDOG_TIMEOUT_COEFF   18
#define FLD_TMR_WD_CAPT          0x7FFE00
#define FLD_TMR_WD_EN            0x800000
#define FLD_TMR_STA_WD           0x08
#define MASK_VAL(mask, value)    (((value) << 9) & (mask))

extern u32 reg_tmr_ctrl;
extern u8 reg_tmr_sta;
