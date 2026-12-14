// KW18 dumper: a small firmware sent to the watch through its stock update
// path. It first makes the stock firmware bootable again (restore.c), then
// offers the flash and the board probes over Bluetooth (dump_service.c).
// Why each step is safe is in README.md.

#include "tl_common.h"

#include "drivers.h"
#include "dump_service.h"
#include "restore.h"
#include "stack/ble/ble.h"
#include "watchdog_ctl.h"

// A watchdog reset during the restore starts it over from its saved state;
// afterwards it hands the watch back to whichever image is valid.
#define WATCHDOG_TIMEOUT_MS 3000

MYFIFO_INIT(blt_rxfifo, 64, 8);
MYFIFO_INIT(blt_txfifo, 40, 16);

static restore_report_t restore_report;

_attribute_ram_code_ void irq_handler(void)
{
	irq_blt_sdk_handler();
}

int main(void)
{
	blc_pm_select_internal_32k_crystal();
	cpu_wakeup_init();
	clock_init(SYS_CLK_16M_Crystal);

	// First, before any pin or radio set-up: put the stock firmware back in
	// charge of booting.
	watchdog_start(WATCHDOG_TIMEOUT_MS);
	restore_stock_firmware(&restore_report);
	watchdog_feed();

	dump_service_init(&restore_report);
	irq_enable();

	while (1) {
		watchdog_feed();
		blt_sdk_main_loop();
		dump_service_poll();
	}
	return 0;
}
