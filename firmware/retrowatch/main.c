// RetroWatch: our own firmware for the KW18. A new image first makes the
// firmware it replaced bootable again (common/restore.c), so it runs on
// trial: any restart goes back. Once the app has it kept, it boots for good
// and takes its own updates into the other bank (common/update_gate.c).
// Then it runs the watch: the display and its face, the clock, the button
// and touch key, the motor, the battery, the step counter, sleep between
// Bluetooth events, and the stock command channel the app talks to. README.md has the details.

#include "tl_common.h"

#include "activity.h"
#include "battery.h"
#include "bluetooth.h"
#include "commands.h"
#include "drivers.h"
#include "factory_data.h"
#include "inputs.h"
#include "motor.h"
#include "power.h"
#include "restore.h"
#include "screens.h"
#include "stack/ble/ble.h"
#include "update_gate.h"
#include "version.h"
#include "wall_clock.h"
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

	// First, before any pin or radio set-up: unless this image was kept, put
	// the previous firmware back in charge of booting.
	watchdog_start(WATCHDOG_TIMEOUT_MS);
	restore_stock_firmware(&restore_report);
	watchdog_feed();

	u8 mac[6];
	u8 device_info[DEVICE_INFO_SIZE];
	factory_choose_identity(mac, device_info);
	device_info[1] = FIRMWARE_VERSION & 0xFF;
	device_info[2] = FIRMWARE_VERSION >> 8;

	update_gate_init(&restore_report);
	wall_clock_init();
	inputs_init();
	motor_init();
	screens_init(&restore_report);
	watchdog_feed();

	commands_init(&restore_report, device_info);
	bluetooth_init(mac, commands_handle, commands_link_changed);
	power_init(&restore_report);
	battery_init();
	activity_init();
	watchdog_feed();
	irq_enable();

	while (1) {
		watchdog_feed();
		blt_sdk_main_loop();
		wall_clock_poll();
		battery_poll();
		activity_poll();
		motor_poll();
		commands_poll();
		update_gate_poll();
		screens_poll();
		power_poll();
	}
	return 0;
}
