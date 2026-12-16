// Puts the stock firmware back in charge of booting. See restore.h.
//
// The steps, each checked before the next one starts:
//   1. Find which bank this dumper runs from, two independent ways.
//   2. Find the stock image: the one whose boot flag the update zeroed.
//   3. Copy the stock image's first 4 KB sector into a backup area inside
//      this dumper's own image, read it back, then save a header with its
//      CRC. Nothing of the stock image has been touched yet.
//   4. Erase the stock first sector and write the backup back, leaving the
//      boot flag byte blank. Read it all back.
//   5. Write the boot flag (one byte, the only write that makes the stock
//      image bootable again).
//   6. Zero this dumper's own boot flag, so the ROM never starts it again.
//
// Power can fail at any point. Until step 5 the dumper's own flag is still
// valid and the stock one isn't, so the ROM starts the dumper again, which
// finds the saved backup (step 3's header) and carries on from there.
// Flash bits only go from 1 to 0 without an erase, so a half-finished write
// never turns a blank flag byte into a valid one.

#include "restore.h"

#include "drivers.h"
#include "image_signature.h"
#include "watchdog_ctl.h"

#define FLASH_SIZE        0x80000
#define SECTOR_SIZE       0x1000
#define CHUNK_SIZE        256      // one flash page
#define BANK_STEP         0x10000  // updates land on a 64 KB boundary
#define FLAG_OFFSET       8        // "KNLT" at +8; the 'K' (0x4B) is the boot flag
#define SIZE_OFFSET       0x18     // image size, written by the linker
#define VALID_FLAG        0x4B
#define BACKUP_MAGIC      0x4B42574B  // "KWBK"
#define WRITE_ATTEMPTS    3
#define STATUS_READ_CMD   0x05
#define STATUS_PROTECT    0x1C     // BP0..BP2 in the low status byte

// The CPU sees its own image at address 0, so the address of a constant is
// its offset inside the image. The host tests (test/) replace this.
#ifndef IMAGE_OFFSET
#define IMAGE_OFFSET(pointer) ((u32)(pointer))
#endif

// Rest of the "KNLT" marker after the flag byte. The update zeroes all four
// bytes, so they're put back from here.
static const u8 kMarkerTail[3] = {'N', 'L', 'T'};

// Found again through the SPI interface to learn which bank the ROM booted.
// Each image has its own (image_signature.h, next to its main.c): "KW18-",
// its name, then random bytes, so no other image contains it.
static const u8 kSignature[16] = IMAGE_SIGNATURE;

// Two sectors inside this image, left blank (0xFF) by the build: the first
// holds the copy of the stock first sector, the second its header. They sit
// on sector boundaries, so erasing them can't touch this dumper's code.
#define BACKUP_AREA_SIZE  (2 * SECTOR_SIZE)
const u8 backup_area[BACKUP_AREA_SIZE]
	__attribute__((aligned(SECTOR_SIZE), used, section(".rodata.backup_area"))) = {
	[0 ... BACKUP_AREA_SIZE - 1] = 0xFF,
};

typedef struct {
	u32 magic;
	u32 stock_bank;
	u32 crc;          // CRC-32 of the 4 KB copy
	u32 magic_check;  // ~magic: a half-written header fails this
} backup_header_t;

enum header_state { HEADER_BLANK, HEADER_VALID, HEADER_BROKEN };

static u8 chunk[CHUNK_SIZE];
static u8 readback[CHUNK_SIZE];

// The only sectors erase_sector() will touch, filled in as the steps unlock them.
static u32 erasable[3];
static int erasable_count;

// ---------------------------------------------------------------------------
// Small helpers.

void restore_read_flash(u32 address, u32 length, u8 *buffer)
{
	flash_read_data(address, length, buffer);
}

static int bytes_equal(const u8 *a, const u8 *b, u32 length)
{
	for (u32 i = 0; i < length; ++i) {
		if (a[i] != b[i]) {
			return 0;
		}
	}
	return 1;
}

static u32 crc32_update(u32 crc, const u8 *data, u32 length)
{
	for (u32 i = 0; i < length; ++i) {
		crc ^= data[i];
		for (int bit = 0; bit < 8; ++bit) {
			crc = (crc >> 1) ^ (0xEDB88320 & (0 - (crc & 1)));
		}
	}
	return crc;
}

u32 restore_flash_crc(u32 address, u32 length)
{
	u32 crc = 0xFFFFFFFF;
	for (u32 offset = 0; offset < length; offset += CHUNK_SIZE) {
		u32 part = length - offset < CHUNK_SIZE ? length - offset : CHUNK_SIZE;
		restore_read_flash(address + offset, part, chunk);
		crc = crc32_update(crc, chunk, part);
	}
	return ~crc;
}

static u32 sector_crc(u32 address)
{
	return restore_flash_crc(address, SECTOR_SIZE);
}

static int is_erased(u32 address, u32 length)
{
	for (u32 offset = 0; offset < length; offset += CHUNK_SIZE) {
		restore_read_flash(address + offset, CHUNK_SIZE, readback);
		for (u32 i = 0; i < CHUNK_SIZE; ++i) {
			if (readback[i] != 0xFF) {
				return 0;
			}
		}
	}
	return 1;
}

static u32 read_word(u32 address)
{
	u8 bytes[4];
	restore_read_flash(address, 4, bytes);
	return bytes[0] | (bytes[1] << 8) | (bytes[2] << 16) | ((u32)bytes[3] << 24);
}

// ---------------------------------------------------------------------------
// Checked writes. Programming the same data again only clears bits that are
// already clear, so retrying a program is harmless.

static int program_and_verify(u32 address, u32 length, const u8 *data)
{
	for (int attempt = 0; attempt < WRITE_ATTEMPTS; ++attempt) {
		flash_page_program(address, length, (u8 *)data);
		restore_read_flash(address, length, readback);
		if (bytes_equal(readback, data, length)) {
			return 1;
		}
	}
	return 0;
}

static void allow_erase(u32 address)
{
	if (erasable_count < (int)(sizeof erasable / sizeof erasable[0])) {
		erasable[erasable_count++] = address;
	}
}

static int erase_sector(u32 address)
{
	int allowed = 0;
	for (int i = 0; i < erasable_count; ++i) {
		if (erasable[i] == address) {
			allowed = 1;
		}
	}
	if (!allowed || address % SECTOR_SIZE != 0) {
		return 0;
	}
	for (int attempt = 0; attempt < WRITE_ATTEMPTS; ++attempt) {
		watchdog_feed();
		flash_erase_sector(address);
		if (is_erased(address, SECTOR_SIZE)) {
			return 1;
		}
	}
	return 0;
}

// ---------------------------------------------------------------------------
// Step 1: which bank are we in?

static int find_own_bank(u32 *own_bank)
{
	u32 offset = IMAGE_OFFSET(kSignature);
	u8 found[sizeof kSignature];
	int matches = 0;

	for (u32 bank = 0; bank + offset + sizeof kSignature <= FLASH_SIZE; bank += BANK_STEP) {
		restore_read_flash(bank + offset, sizeof found, found);
		if (bytes_equal(found, kSignature, sizeof kSignature)) {
			*own_bank = bank;
			++matches;
		}
	}
	return matches == 1;
}

// The boot register reads 0 when the ROM started bank 0 (the SDK's
// cpu_wakeup_init() relies on this to pick where updates go).
static int boot_register_agrees(u32 own_bank)
{
	int booted_from_zero = (REG_ADDR8(0x63e) == 0);
	return booted_from_zero == (own_bank == 0);
}

// The backup area must be whole sectors inside this image.
static int backup_area_in_place(u32 own_bank)
{
	u32 offset = IMAGE_OFFSET(backup_area);
	u32 image_size = read_word(own_bank + SIZE_OFFSET);
	return offset % SECTOR_SIZE == 0
		&& offset >= SECTOR_SIZE
		&& offset + BACKUP_AREA_SIZE <= image_size
		&& own_bank + image_size <= FLASH_SIZE;
}

// In the SDK's flash.c but not its header: sends a command and reads the answer.
void flash_mspi_read_ram(unsigned char cmd, unsigned long addr, unsigned char addr_en,
                         unsigned char dummy_cnt, unsigned char *data, unsigned long data_len);

static int flash_is_protected(void)
{
	u8 status = 0;
	flash_mspi_read_ram(STATUS_READ_CMD, 0, 0, 0, &status, 1);
	return (status & STATUS_PROTECT) != 0;
}

// ---------------------------------------------------------------------------
// Step 2: find the stock image.

// An image whose boot flag an update zeroed: "\0\0\0\0" at +8 (this SDK),
// or "\0NLT" (an SDK that zeroes only the flag byte), with a sane size.
static int looks_like_zeroed_image(u32 bank, u32 own_bank, u32 *size)
{
	u8 marker[4];
	restore_read_flash(bank + FLAG_OFFSET, sizeof marker, marker);
	int all_zero = marker[0] == 0 && marker[1] == 0 && marker[2] == 0 && marker[3] == 0;
	int flag_zero = marker[0] == 0 && bytes_equal(marker + 1, kMarkerTail, 3);
	if (!all_zero && !flag_zero) {
		return 0;
	}

	*size = read_word(bank + SIZE_OFFSET);
	u32 end = bank + *size;
	if (*size < SECTOR_SIZE || end > FLASH_SIZE) {
		return 0;
	}
	if (bank < own_bank && end > own_bank) {
		return 0;  // would run into this dumper
	}
	return 1;
}

static int find_stock_bank(u32 own_bank, restore_report_t *report)
{
	// An update into another bank zeroes bank 0's flag, so that's the only
	// candidate unless this dumper itself sits in bank 0.
	if (own_bank != 0) {
		if (!looks_like_zeroed_image(0, own_bank, &report->stock_size)) {
			return RESTORE_ERR_STOCK_NOT_FOUND;
		}
		report->stock_bank = 0;
		return RESTORE_OK;
	}

	int matches = 0;
	for (u32 bank = BANK_STEP; bank < FLASH_SIZE; bank += BANK_STEP) {
		u32 size;
		if (looks_like_zeroed_image(bank, own_bank, &size)) {
			report->stock_bank = bank;
			report->stock_size = size;
			++matches;
		}
	}
	if (matches == 0) {
		return RESTORE_ERR_STOCK_NOT_FOUND;
	}
	return matches == 1 ? RESTORE_OK : RESTORE_ERR_STOCK_AMBIGUOUS;
}

// ---------------------------------------------------------------------------
// Step 3: save a copy of the stock first sector.

static enum header_state read_backup_header(u32 header_address, u32 backup_address,
                                            u32 own_bank, backup_header_t *header)
{
	if (is_erased(header_address, sizeof *header)) {
		return HEADER_BLANK;
	}
	restore_read_flash(header_address, sizeof *header, (u8 *)header);
	int sane = header->magic == BACKUP_MAGIC
		&& header->magic_check == ~(u32)BACKUP_MAGIC
		&& header->stock_bank % BANK_STEP == 0
		&& header->stock_bank < FLASH_SIZE
		&& header->stock_bank != own_bank
		&& sector_crc(backup_address) == header->crc;
	return sane ? HEADER_VALID : HEADER_BROKEN;
}

static __attribute__((noinline)) int save_backup(u32 stock_bank, u32 backup_address, u32 header_address, u32 *crc_out)
{
	if (!is_erased(backup_address, SECTOR_SIZE) || !is_erased(header_address, SECTOR_SIZE)) {
		// Left over from an attempt that never saved its header.
		if (!erase_sector(backup_address) || !erase_sector(header_address)) {
			return RESTORE_ERR_BACKUP_NOT_ERASED;
		}
	}

	for (u32 offset = 0; offset < SECTOR_SIZE; offset += CHUNK_SIZE) {
		watchdog_feed();
		restore_read_flash(stock_bank + offset, CHUNK_SIZE, chunk);
		if (!program_and_verify(backup_address + offset, CHUNK_SIZE, chunk)) {
			return RESTORE_ERR_BACKUP_COPY_MISMATCH;
		}
	}

	// Read both again: the copy must match the original byte for byte.
	u32 crc = sector_crc(stock_bank);
	if (sector_crc(backup_address) != crc) {
		return RESTORE_ERR_BACKUP_COPY_MISMATCH;
	}

	backup_header_t header = {BACKUP_MAGIC, stock_bank, crc, ~(u32)BACKUP_MAGIC};
	if (!program_and_verify(header_address, sizeof header, (const u8 *)&header)) {
		return RESTORE_ERR_BACKUP_COPY_MISMATCH;
	}
	*crc_out = crc;
	return RESTORE_OK;
}

// ---------------------------------------------------------------------------
// Steps 4 and 5: write the stock first sector back.

// One page of what the stock sector should hold: the backup, with the
// "KNLT" marker put back and the flag byte set to flag_value.
static void build_target_chunk(u32 backup_address, u32 offset, u8 flag_value)
{
	restore_read_flash(backup_address + offset, CHUNK_SIZE, chunk);
	if (offset == 0) {
		chunk[FLAG_OFFSET] = flag_value;
		chunk[FLAG_OFFSET + 1] = kMarkerTail[0];
		chunk[FLAG_OFFSET + 2] = kMarkerTail[1];
		chunk[FLAG_OFFSET + 3] = kMarkerTail[2];
	}
}

static int stock_sector_matches(u32 stock_bank, u32 backup_address, u8 flag_value)
{
	for (u32 offset = 0; offset < SECTOR_SIZE; offset += CHUNK_SIZE) {
		build_target_chunk(backup_address, offset, flag_value);
		restore_read_flash(stock_bank + offset, CHUNK_SIZE, readback);
		if (!bytes_equal(readback, chunk, CHUNK_SIZE)) {
			return 0;
		}
	}
	return 1;
}

static __attribute__((noinline)) int rewrite_stock_sector(u32 stock_bank, u32 backup_address)
{
	if (stock_sector_matches(stock_bank, backup_address, VALID_FLAG)) {
		return RESTORE_OK;  // finished on an earlier run
	}

	if (!stock_sector_matches(stock_bank, backup_address, 0xFF)) {
		if (!is_erased(stock_bank, SECTOR_SIZE) && !erase_sector(stock_bank)) {
			return RESTORE_ERR_STOCK_ERASE_FAILED;
		}
		for (u32 offset = 0; offset < SECTOR_SIZE; offset += CHUNK_SIZE) {
			watchdog_feed();
			build_target_chunk(backup_address, offset, 0xFF);
			if (!program_and_verify(stock_bank + offset, CHUNK_SIZE, chunk)) {
				return RESTORE_ERR_STOCK_PROGRAM_FAILED;
			}
		}
		if (!stock_sector_matches(stock_bank, backup_address, 0xFF)) {
			return RESTORE_ERR_STOCK_PROGRAM_FAILED;
		}
	}

	// Everything but the flag is in place: this single byte makes it bootable.
	const u8 flag = VALID_FLAG;
	if (!program_and_verify(stock_bank + FLAG_OFFSET, 1, &flag)
	    || !stock_sector_matches(stock_bank, backup_address, VALID_FLAG)) {
		return RESTORE_ERR_STOCK_FLAG_FAILED;
	}
	return RESTORE_OK;
}

// ---------------------------------------------------------------------------
// Step 6 and the whole sequence.

static __attribute__((noinline)) int clear_own_flag(u32 own_bank)
{
	const u8 cleared = 0x00;
	return program_and_verify(own_bank + FLAG_OFFSET, 1, &cleared)
		? RESTORE_OK : RESTORE_ERR_OWN_FLAG_FAILED;
}

static int run_steps(restore_report_t *report)
{
	if (!find_own_bank(&report->own_bank)) {
		return RESTORE_ERR_OWN_BANK_NOT_FOUND;
	}
	if (!boot_register_agrees(report->own_bank)) {
		return RESTORE_ERR_BANK_REGISTER_MISMATCH;
	}
	if (!backup_area_in_place(report->own_bank)) {
		return RESTORE_ERR_BACKUP_AREA_MISPLACED;
	}
	if (flash_is_protected()) {
		return RESTORE_ERR_FLASH_PROTECTED;
	}

	u32 backup_address = report->own_bank + IMAGE_OFFSET(backup_area);
	u32 header_address = backup_address + SECTOR_SIZE;
	report->backup_addr = backup_address;
	allow_erase(backup_address);
	allow_erase(header_address);

	backup_header_t header;
	enum header_state state = read_backup_header(header_address, backup_address,
	                                             report->own_bank, &header);
	if (state == HEADER_VALID) {
		report->resumed = 1;
		report->stock_bank = header.stock_bank;
		report->stock_size = read_word(header.stock_bank + SIZE_OFFSET);
		report->backup_crc = header.crc;
		report->banks_known = 1;
	} else {
		// No usable backup yet, so the stock image hasn't been touched:
		// it must still carry its zeroed flag.
		int error = find_stock_bank(report->own_bank, report);
		if (error != RESTORE_OK) {
			return state == HEADER_BROKEN ? RESTORE_ERR_BACKUP_HEADER_INVALID : error;
		}
		report->banks_known = 1;
		error = save_backup(report->stock_bank, backup_address, header_address,
		                    &report->backup_crc);
		if (error != RESTORE_OK) {
			return error;
		}
	}

	allow_erase(report->stock_bank);
	int error = rewrite_stock_sector(report->stock_bank, backup_address);
	if (error != RESTORE_OK) {
		return error;
	}
	return clear_own_flag(report->own_bank);
}

void restore_stock_firmware(restore_report_t *report)
{
	memset(report, 0, sizeof *report);
	report->state = RESTORE_RUNNING;
	report->error = run_steps(report);
	report->state = report->error == RESTORE_OK ? RESTORE_DONE : RESTORE_FAILED;
}
