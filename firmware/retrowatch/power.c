// Sleep between Bluetooth events. See power.h.

#include "power.h"

#include "activity.h"
#include "board.h"
#include "drivers.h"
#include "heart.h"
#include "inputs.h"
#include "maintenance.h"
#include "motor.h"
#include "screens.h"
#include "stack/ble/ble.h"
#include "update_gate.h"

#define AWAKE_AFTER_START_US  (120u * 1000 * 1000)

static int kept_at_start;
static u32 started_at;
static int start_window_over;

void power_init(const restore_report_t *report)
{
	kept_at_start = report->state == RESTORE_KEPT;
	started_at = clock_time();
	bls_pm_setSuspendMask(SUSPEND_DISABLE);
}

static int busy(void)
{
	if (!kept_at_start) {
		return 1;
	}
	// Latched: the tick difference wraps after about 268 s.
	if (!start_window_over && !clock_time_exceed(started_at, AWAKE_AFTER_START_US)) {
		return 1;
	}
	start_window_over = 1;
	// An update being prepared or taken, or a rescue: the gate stays open
	// until the restart.
	enum update_gate_state gate = update_gate_state();
	if (gate == GATE_PREPARING || gate == GATE_OPEN) {
		return 1;
	}
	// The heart-rate sensor's samples are read as they come.
	return maintenance_busy() || screens_awake() || motor_running() || inputs_settling() || heart_running();
}

// The button is the SWS pin too: it keeps its SWS function, so only its wake
// bits are set (gpio_set_wakeup would make it a plain GPIO). It wakes on low.
static void arm_button_wakeup(void)
{
	u8 bit = PIN_BUTTON & 0xFF;
	reg_gpio_irq_wakeup_en(PIN_BUTTON) |= bit;
	reg_gpio_pol(PIN_BUTTON) |= bit;
	reg_gpio_wakeup_and_irq_en |= FLD_GPIO_CORE_WAKEUP_EN;
}

// As the stock firmware does: the touch key wakes on high, and the charger
// pin on whichever change comes next.
static void arm_wakeup_pins(void)
{
	arm_button_wakeup();
	gpio_set_wakeup(PIN_TOUCH, 1, 1);
	gpio_set_wakeup(PIN_CHARGER, gpio_read(PIN_CHARGER) ? 0 : 1, 1);
}

void power_poll(void)
{
	if (busy()) {
		bls_pm_setSuspendMask(SUSPEND_DISABLE);
		return;
	}
	arm_wakeup_pins();
	bls_pm_setWakeupSource(PM_WAKEUP_CORE);
	// Wake for the next accelerometer read, before its FIFO fills.
	bls_pm_setAppWakeupLowPower(activity_next_read(), 1);
	bls_pm_setSuspendMask(SUSPEND_ADV | SUSPEND_CONN);
}

int power_sleeps_when_idle(void)
{
	return kept_at_start;
}
