// Whether this image may take a firmware update. See update_gate.h.

#include "update_gate.h"

#include "drivers.h"
#include "stack/ble/ble.h"

#define FLASH_SIZE      0x80000
#define MAX_IMAGE_SIZE  0x40000
#define VALID_FLAG      0x4B
#define FLAG_OFFSET     8

// The SDK's timer runs from the start packet to the end packet and defaults
// to 30 s, too short for a stock-sized image. The limit is 268 s, where the
// 16 MHz tick count wraps.
#define OTA_TIMEOUT_US  (200u * 1000 * 1000)

static int allowed;

static int stock_image_bootable(const restore_report_t *report)
{
	if (!report->banks_known) {
		return 0;
	}
	u8 flag;
	restore_read_flash(report->stock_bank + FLAG_OFFSET, 1, &flag);
	return flag == VALID_FLAG;
}

// Points the SDK's update code at the stock bank, with room only up to this
// image, so an update replaces the stock image and then retires this one.
static void aim_updates_at_stock_bank(const restore_report_t *report)
{
	extern u32 ota_program_offset;
	u32 target = report->stock_bank;
	u32 room = target < report->own_bank ? report->own_bank - target : FLASH_SIZE - target;
	if (room > MAX_IMAGE_SIZE) {
		room = MAX_IMAGE_SIZE;
	}
	// The update marks the old bank invalid: bank 0 unless the target is
	// bank 0, then the "boot address", which must therefore be ours.
	bls_ota_setFirmwareSizeAndOffset(room / 1024, target == 0 ? report->own_bank : target);
	ota_program_offset = target;
}

void update_gate_init(const restore_report_t *report)
{
	allowed = report->state == RESTORE_FAILED && !stock_image_bootable(report);
	if (allowed && report->banks_known) {
		aim_updates_at_stock_bank(report);
	}
	// Unknown banks: the SDK's own choice (the other bank) stands.
	if (allowed) {
		bls_ota_setTimeout(OTA_TIMEOUT_US);
	}
}

int update_gate_allowed(void)
{
	return allowed;
}

// The SDK's update code writes to the bank it was told and then marks it
// valid. Only let it while the gate is open: otherwise an update would
// overwrite the stock firmware the restore just made bootable again.
int on_ota_write(void *p)
{
	return allowed ? otaWrite(p) : 0;
}
