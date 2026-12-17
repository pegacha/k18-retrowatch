// Host test for putting RetroWatch on the KW18 over SWS (tools/swsdump,
// swsflash.py): runs the real restore.c, built with RetroWatch's signature,
// against the very flash that script writes, made from the watch's own dump.
//
// The model of the flash, the boot ROM and the SDK's update is the one in
// test_update_path.c. The images are the real ones: the stock firmware from
// the dump, and the packed RetroWatch image with its real layout (backup
// area 0xF000-0x11FFF, so its backup header lands on a 64 KB boundary). The
// rest of the flash is the KW18's: the stock graphics and data that made
// RetroWatch 13's start-up search find three "previous images".
//
// From the written flash, every phase has to hold through every single and
// double power cut: RetroWatch on trial (a restart brings stock back), kept,
// taking an update into bank 0, that update kept (the search from bank 0
// over the KW18's data), going back, and the stock firmware sent back in.
//
// Build and run: make test-kw18 in firmware/common, with KW18_DUMP set to the
// original dump. The dump is private, so this test isn't part of make test.

#include <setjmp.h>
#include <stdio.h>
#include <stdlib.h>

#include "tl_common.h"

static u32 host_image_offset(const void *pointer);
#define IMAGE_OFFSET(pointer) host_image_offset(pointer)
#include "../restore.c"

#define FLASH_BYTES     0x80000
#define BANK_A          0
#define BANK_B          0x20000
#define BANK_ROOM       0x1C000
#define MAX_BOOTS       8

enum image_id { STOCK, RW, RW_NEXT, IMAGE_COUNT, NO_IMAGE = -1 };
static const char *const kNames[IMAGE_COUNT] = {"stock", "RetroWatch", "the next RetroWatch"};

u32 reg_tmr_ctrl;
u8 reg_tmr_sta;

static u8 flash[FLASH_BYTES];
static u8 written[FLASH_BYTES];    // as swsflash.py leaves it
static u8 images[IMAGE_COUNT][BANK_ROOM];
static u32 image_size[IMAGE_COUNT];

static u32 booted_bank;
static long operations;
static long cut_at;
static jmp_buf power_lost;
static unsigned random_state = 2026;
static const char *scenario;
static long runs;

static unsigned next_random(void)
{
	random_state = random_state * 1103515245 + 12345;
	return random_state >> 8;
}

static void fail(const char *why)
{
	printf("FAIL [%s, cut at %ld]: %s\n", scenario, cut_at, why);
	exit(1);
}

// Where kSignature and backup_area sit in each of our images: found in
// them, since they move from version to version. `running` is the image
// restore.c runs as.
static u32 signature_at[IMAGE_COUNT];
static u32 backup_at[IMAGE_COUNT];
static enum image_id running;

static u32 host_image_offset(const void *pointer)
{
	if (pointer == kSignature) {
		return signature_at[running];
	}
	if (pointer == backup_area) {
		return backup_at[running];
	}
	fail("restore.c asked for an unknown image offset");
	return 0;
}

u8 host_register(u32 address)
{
	return address == 0x63e && booted_bank != 0 ? 0x20 : 0;
}

void flash_mspi_read_ram(unsigned char cmd, unsigned long addr, unsigned char addr_en,
                         unsigned char dummy_cnt, unsigned char *data, unsigned long data_len)
{
	*data = 0;  // no write protection
}

void flash_read_data(unsigned long addr, unsigned long len, unsigned char *buf)
{
	if (addr + len > FLASH_BYTES) {
		fail("read past the end of flash");
	}
	memcpy(buf, flash + addr, len);
}

static void load(const char *path, u8 *buffer, u32 size, u32 *actual)
{
	FILE *file = fopen(path, "rb");
	if (file == NULL) {
		printf("can't open %s\n", path);
		exit(1);
	}
	*actual = fread(buffer, 1, size, file);
	fclose(file);
}

// ---------------------------------------------------------------------------
// The boot ROM and the checks.

static int in_a_bank(u32 address)
{
	return (address >= BANK_A && address < BANK_A + BANK_ROOM)
		|| (address >= BANK_B && address < BANK_B + BANK_ROOM);
}

static int rom_bank(u32 *bank)
{
	if (flash[BANK_A + 8] == 0x4B) {
		*bank = BANK_A;
		return 1;
	}
	if (flash[BANK_B + 8] == 0x4B) {
		*bank = BANK_B;
		return 1;
	}
	return 0;
}

// Which image a bank holds, complete; the marker and (for ours) the backup
// area don't count, the restore writes those.
static int complete_image(u32 bank)
{
	for (int id = 0; id < IMAGE_COUNT; ++id) {
		const u8 *want = images[id];
		const u8 *have = flash + bank;
		int same = 1;
		for (u32 i = 0; i < image_size[id] && same; ++i) {
			if (i >= 8 && i < 12) {
				continue;
			}
			if (id != STOCK && i >= backup_at[id] && i < backup_at[id] + 0x3000) {
				continue;
			}
			same = want[i] == have[i];
		}
		if (same) {
			return id;
		}
	}
	return NO_IMAGE;
}

static void check_bootable(void)
{
	u32 bank;
	if (!rom_bank(&bank)) {
		fail("nothing would boot");
	}
	if (memcmp(flash + bank + 8, "KNLT", 4) != 0 || complete_image(bank) == NO_IMAGE) {
		fail("the ROM would start an incomplete image");
	}
}

static void check_outside_banks(void)
{
	for (u32 address = 0; address < FLASH_BYTES; ++address) {
		if (!in_a_bank(address) && flash[address] != written[address]) {
			printf("byte %#x changed\n", address);
			fail("flash changed outside the two banks");
		}
	}
}

// ---------------------------------------------------------------------------
// Simulated flash writes, with power cuts.

static void lose_power(void)
{
	check_bootable();
	longjmp(power_lost, 1);
}

void flash_page_program(unsigned long addr, unsigned long len, unsigned char *buf)
{
	if ((addr & 0xFF) + len > 0x100) {
		fail("a program crossed a page boundary");
	}
	++operations;
	unsigned long done = len;
	if (operations == cut_at) {
		done = next_random() % (len + 1);
	}
	for (unsigned long i = 0; i < done; ++i) {
		flash[addr + i] &= buf[i];
	}
	if (operations == cut_at) {
		if (done < len) {
			flash[addr + done] &= buf[done] | (u8)next_random();
		}
		lose_power();
	}
	check_bootable();
}

void flash_erase_sector(unsigned long addr)
{
	u32 sector = addr & ~0xFFFul;
	++operations;
	if (operations == cut_at) {
		for (u32 i = 0; i < 0x1000; ++i) {
			if (next_random() & 1) {
				flash[sector + i] = 0xFF;
			}
		}
		lose_power();
	}
	memset(flash + sector, 0xFF, 0x1000);
	check_bootable();
}

// ---------------------------------------------------------------------------
// What a booted image of ours does.

enum action { NOTHING, KEEP, GO_BACK, UPDATE };

static restore_report_t report;

// The SDK's update, as otaWrite() and ota_set_flag() do it: every page, the
// first page's flag byte left blank, then the new image's flag, then the old
// bank's marker zeroed (bank 0, or the boot address when the update went to
// bank 0).
static void sdk_update(u32 target, enum image_id id)
{
	for (u32 offset = 0; offset < image_size[id]; offset += 0x100) {
		u8 page[0x100];
		u32 length = image_size[id] - offset < 0x100 ? image_size[id] - offset : 0x100;
		memcpy(page, images[id] + offset, length);
		if (offset == 0) {
			page[8] = 0xFF;
		}
		flash_page_program(target + offset, length, page);
	}
	u8 flag = 0x4B;
	flash_page_program(target + 8, 1, &flag);
	u8 zeros[4] = {0, 0, 0, 0};
	flash_page_program((target != 0 ? 0 : booted_bank) + 8, 4, zeros);
}

// The update gate's steps: release the other bank, erase it, then the SDK.
static void update(enum image_id id)
{
	if (restore_release_previous(&report) != RESTORE_OK) {
		fail("release refused");
	}
	u32 target = report.stock_bank;
	for (u32 address = target; address < target + BANK_ROOM; address += 0x1000) {
		if (!restore_erase_released(address)) {
			fail("erase refused");
		}
	}
	sdk_update(target, id);
}

static int boot(enum action action, enum image_id update_with)
{
	u32 bank;
	if (!rom_bank(&bank)) {
		fail("nothing boots");
	}
	int id = complete_image(bank);
	if (id == STOCK) {
		return STOCK;
	}
	booted_bank = bank;
	running = id;
	erasable_count = 0;  // a fresh boot: the statics start over
	bank_released = 0;
	restore_stock_firmware(&report);
	++runs;
	if (report.state == RESTORE_FAILED) {
		printf("error %d\n", report.error);
		fail("the restore gave up on the KW18's flash");
	}
	switch (action) {
	case KEEP:
		if (restore_keep(&report) != RESTORE_OK) {
			fail("keep refused");
		}
		break;
	case GO_BACK:
		if (restore_go_back(&report) != RESTORE_OK) {
			fail("go back refused");
		}
		break;
	case UPDATE:
		update(update_with);
		break;
	case NOTHING:
		break;
	}
	return id;
}

// Restarts until the stock firmware or a kept image of ours starts without
// writing anything. cut is an operation count into the first restart.
static int settle(long cut)
{
	for (int attempt = 0; attempt < MAX_BOOTS; ++attempt) {
		cut_at = attempt == 0 && cut ? operations + cut : 0;
		if (setjmp(power_lost) != 0) {
			continue;
		}
		long before = operations;
		int id = boot(NOTHING, NO_IMAGE);
		if (id == STOCK || (report.state == RESTORE_KEPT && operations == before)) {
			cut_at = 0;
			return id;
		}
		if (report.state == RESTORE_KEPT) {
			fail("a kept image wrote to flash at start-up");
		}
	}
	fail("the watch never settled");
	return NO_IMAGE;
}

// ---------------------------------------------------------------------------
// Phases.

typedef struct {
	const char *name;
	enum action action;
	enum image_id update_with;
	int expected;
	int allowed[2];
} phase_t;

static void run_phase(const phase_t *phase, const u8 *start)
{
	scenario = phase->name;

	memcpy(flash, start, FLASH_BYTES);
	long first = operations;
	cut_at = 0;
	if (setjmp(power_lost) != 0) {
		fail("power lost without a cut");
	}
	boot(phase->action, phase->update_with);
	long total = operations - first;
	if (settle(0) != phase->expected) {
		fail("didn't settle where expected");
	}
	check_outside_banks();

	long recovery = 0;
	for (long cut = 1; cut <= total; ++cut) {
		for (long second = 0; second <= recovery + 1; ++second) {
			memcpy(flash, start, FLASH_BYTES);
			cut_at = operations + cut;
			if (setjmp(power_lost) == 0) {
				boot(phase->action, phase->update_with);
				fail("the cut never came");
			}
			long before = operations;
			int settled = settle(second);
			if (second == 0 && operations - before > recovery) {
				recovery = operations - before;
			}
			if (settled != phase->allowed[0] && settled != phase->allowed[1]) {
				printf("settled on %s\n", settled >= 0 ? kNames[settled] : "nothing");
				fail("settled on an image this phase doesn't allow");
			}
			check_outside_banks();
		}
	}
	printf("ok   %-48s %4ld flash operations, every single and double power cut\n",
	       phase->name, total);
}

static void advance(const phase_t *phase, u8 *state)
{
	memcpy(flash, state, FLASH_BYTES);
	cut_at = 0;
	scenario = phase->name;
	if (setjmp(power_lost) != 0) {
		fail("power lost without a cut");
	}
	boot(phase->action, phase->update_with);
	memcpy(state, flash, FLASH_BYTES);
}

// Finds an image's signature and backup area (its first three blank,
// sector-aligned sectors).
static void find_layout(enum image_id id)
{
	signature_at[id] = backup_at[id] = 0;
	for (u32 at = 0; at + sizeof kSignature <= image_size[id]; ++at) {
		if (memcmp(images[id] + at, kSignature, sizeof kSignature) == 0) {
			signature_at[id] = at;
			break;
		}
	}
	for (u32 at = SECTOR_SIZE; at + 3 * SECTOR_SIZE <= image_size[id] && !backup_at[id]; at += SECTOR_SIZE) {
		u32 blank = 0;
		while (blank < 3 * SECTOR_SIZE && images[id][at + blank] == 0xFF) {
			++blank;
		}
		if (blank == 3 * SECTOR_SIZE) {
			backup_at[id] = at;
		}
	}
	if (signature_at[id] == 0 || backup_at[id] == 0) {
		fail("an image has no RetroWatch signature or backup area");
	}
	printf("%s: signature at %05X, backup area at %05X\n", kNames[id], signature_at[id], backup_at[id]);
}

int main(int argc, char **argv)
{
	if (argc != 4 && argc != 5) {
		printf("usage: %s TARGET_FLASH RETROWATCH_IMAGE ORIGINAL_DUMP [NEXT_IMAGE]\n", argv[0]);
		return 1;
	}
	u32 size;
	load(argv[1], written, FLASH_BYTES, &size);
	if (size != FLASH_BYTES) {
		fail("the target flash isn't 512 KB");
	}
	load(argv[2], images[RW], BANK_ROOM, &image_size[RW]);
	find_layout(RW);
	static u8 original[FLASH_BYTES];
	load(argv[3], original, FLASH_BYTES, &size);
	image_size[STOCK] = original[0x18] | original[0x19] << 8 | original[0x1A] << 16;
	memcpy(images[STOCK], original, image_size[STOCK]);
	memcpy(images[STOCK] + 8, "KNLT", 4);

	// The next RetroWatch: the image given, or this one's layout with
	// different code.
	if (argc == 5) {
		load(argv[4], images[RW_NEXT], BANK_ROOM, &image_size[RW_NEXT]);
		find_layout(RW_NEXT);
	} else {
		image_size[RW_NEXT] = image_size[RW];
		memcpy(images[RW_NEXT], images[RW], image_size[RW]);
		for (u32 i = 0x100; i < backup_at[RW]; ++i) {
			images[RW_NEXT][i] ^= 0x5A;
		}
		signature_at[RW_NEXT] = signature_at[RW];
		backup_at[RW_NEXT] = backup_at[RW];
	}

	scenario = "the written flash";
	memcpy(flash, written, FLASH_BYTES);
	check_bootable();
	u32 bank;
	if (!rom_bank(&bank) || bank != BANK_B || complete_image(BANK_B) != RW) {
		fail("the written flash doesn't start RetroWatch from the second bank");
	}

	static u8 kept[FLASH_BYTES], sent[FLASH_BYTES], kept_next[FLASH_BYTES];
	const phase_t trial = {"RetroWatch on trial: a restart goes back to stock",
		NOTHING, NO_IMAGE, STOCK, {STOCK, STOCK}};
	const phase_t keep = {"keep RetroWatch (second bank)", KEEP, NO_IMAGE, RW, {STOCK, RW}};
	const phase_t send = {"RetroWatch takes the next one into bank 0", UPDATE, RW_NEXT,
		RW, {RW, RW}};
	const phase_t keep_next = {"keep the next one (bank 0, searches the flash)", KEEP, NO_IMAGE,
		RW_NEXT, {RW, RW_NEXT}};
	const phase_t back = {"the next one goes back", GO_BACK, NO_IMAGE, RW, {RW, RW_NEXT}};
	const phase_t stock_back = {"the next one takes stock into the second bank", UPDATE, STOCK,
		STOCK, {RW_NEXT, STOCK}};

	run_phase(&trial, written);
	run_phase(&keep, written);

	memcpy(kept, written, FLASH_BYTES);
	advance(&keep, kept);
	run_phase(&send, kept);

	memcpy(sent, kept, FLASH_BYTES);
	advance(&send, sent);
	run_phase(&keep_next, sent);

	memcpy(kept_next, sent, FLASH_BYTES);
	advance(&keep_next, kept_next);
	run_phase(&back, kept_next);
	run_phase(&stock_back, kept_next);

	printf("all passed: %ld image start-ups on the KW18's flash\n", runs);
	return 0;
}
