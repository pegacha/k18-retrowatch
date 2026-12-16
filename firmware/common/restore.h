// Puts the stock firmware back in charge of booting.
//
// When the stock firmware accepts an update, it marks the new image valid and
// zeroes the boot flag of its own image. Run once at start-up, before
// Bluetooth, restore_stock_firmware() makes the stock image valid again and
// then marks this dumper invalid, so every later reboot starts the stock
// firmware. See firmware/dumper/README.md for the full reasoning.
#pragma once

#include "tl_common.h"

enum restore_state {
	RESTORE_RUNNING = 1,
	RESTORE_DONE = 2,     // stock image valid, dumper marked invalid
	RESTORE_FAILED = 3,   // see restore_report_t.error; the dumper keeps running
};

enum restore_error {
	RESTORE_OK = 0,
	RESTORE_ERR_OWN_BANK_NOT_FOUND,     // can't tell which bank this dumper runs from
	RESTORE_ERR_BANK_REGISTER_MISMATCH, // the boot register disagrees with the search
	RESTORE_ERR_BACKUP_AREA_MISPLACED,  // the backup area isn't where the build put it
	RESTORE_ERR_FLASH_PROTECTED,        // the flash status register blocks writes
	RESTORE_ERR_STOCK_NOT_FOUND,        // no image with a zeroed boot flag
	RESTORE_ERR_STOCK_AMBIGUOUS,        // more than one candidate image
	RESTORE_ERR_STOCK_HEADER_UNEXPECTED, // the stock image's header looks wrong
	RESTORE_ERR_BACKUP_NOT_ERASED,      // the backup area couldn't be cleared
	RESTORE_ERR_BACKUP_COPY_MISMATCH,   // the backup copy didn't read back the same
	RESTORE_ERR_BACKUP_HEADER_INVALID,  // a saved backup points somewhere impossible
	RESTORE_ERR_STOCK_ERASE_FAILED,     // the stock sector didn't erase
	RESTORE_ERR_STOCK_PROGRAM_FAILED,   // the stock sector didn't read back right
	RESTORE_ERR_STOCK_FLAG_FAILED,      // the stock boot flag didn't stick
	RESTORE_ERR_OWN_FLAG_FAILED,        // the dumper's own boot flag didn't clear
};

// What happened, for the status command. Sent as-is over Bluetooth, so the
// layout is fixed: little-endian, 24 bytes.
typedef struct {
	u8  state;       // enum restore_state
	u8  error;       // enum restore_error
	u8  resumed;     // 1 if an earlier, interrupted run's backup was reused
	u8  banks_known; // 1 once own_bank and stock_bank are both certain
	u32 own_bank;    // flash address this dumper was booted from
	u32 stock_bank;  // flash address of the stock image
	u32 stock_size;  // the stock image's size field, from its header
	u32 backup_crc;  // CRC-32 of the saved copy of the stock first sector
	u32 backup_addr; // flash address of that copy
} restore_report_t;

void restore_stock_firmware(restore_report_t *report);

// CRC-32 as zlib computes it, over flash read through the SPI interface.
u32 restore_flash_crc(u32 address, u32 length);

// Reads flash through the SPI interface (physical addresses, not the remapped
// view the CPU runs from). Used by the dump service too.
void restore_read_flash(u32 address, u32 length, u8 *buffer);
