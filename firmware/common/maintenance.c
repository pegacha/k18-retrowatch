// The maintenance commands. See maintenance.h.

#include "maintenance.h"

#include "drivers.h"
#include "stack/ble/ble.h"
#include "update_gate.h"

#define PACKET_SIZE      20
#define FLASH_SIZE       0x80000
#define READ_BLOCK       16      // flash bytes per read packet
#define MAX_READ_BLOCKS  0x100   // 4 KB per read command
#define MAX_CRC_LENGTH   0x1000
#define TX_FIFO_LIMIT    10      // leave room in the SDK's 16-entry queue
#define REBOOT_DELAY_US  300000  // lets the reply go out first

static const restore_report_t *restore_report;
static maintenance_send_fn send_packet;

static u32 stream_next;
static u32 stream_end;

static int reboot_pending;
static u32 reboot_requested_at;

// ---------------------------------------------------------------------------
// Packing.

static void put24(u8 *out, u32 value)
{
	out[0] = value;
	out[1] = value >> 8;
	out[2] = value >> 16;
}

static void put32(u8 *out, u32 value)
{
	put24(out, value);
	out[3] = value >> 24;
}

static u32 get24(const u8 *in)
{
	return in[0] | (in[1] << 8) | ((u32)in[2] << 16);
}

void maintenance_send_failure(u8 opcode, u8 code)
{
	u8 packet[PACKET_SIZE] = {opcode | OP_FAILED_BIT, code};
	send_packet(packet);
}

// ---------------------------------------------------------------------------
// Commands.

static void reply_status(void)
{
	u8 packet[PACKET_SIZE] = {OP_STATUS};
	packet[1] = restore_report->state;
	packet[2] = restore_report->error;
	packet[3] = restore_report->resumed;
	packet[4] = restore_report->banks_known;
	put24(packet + 5, restore_report->own_bank);
	put24(packet + 8, restore_report->stock_bank);
	put24(packet + 11, restore_report->stock_size);
	put32(packet + 14, restore_report->backup_crc);
	packet[18] = update_gate_allowed();
	packet[19] = MAINTENANCE_PROTOCOL_VERSION;
	send_packet(packet);
}

static void start_read(const u8 *args)
{
	u32 address = get24(args);
	u32 blocks = args[3] | (args[4] << 8);
	if (blocks == 0 || blocks > MAX_READ_BLOCKS || address + blocks * READ_BLOCK > FLASH_SIZE) {
		maintenance_send_failure(OP_READ, 1);
		return;
	}
	stream_next = address;
	stream_end = address + blocks * READ_BLOCK;
}

static void reply_crc(const u8 *args)
{
	u32 address = get24(args);
	u32 length = get24(args + 3);
	if (length == 0 || length > MAX_CRC_LENGTH || address + length > FLASH_SIZE) {
		maintenance_send_failure(OP_CRC, 1);
		return;
	}
	u8 packet[PACKET_SIZE] = {OP_CRC};
	put24(packet + 1, address);
	put24(packet + 4, length);
	put32(packet + 7, restore_flash_crc(address, length));
	send_packet(packet);
}

static void reply_chip_ids(void)
{
	u8 packet[PACKET_SIZE] = {OP_CHIP_IDS};
	u8 uid[16];
	put24(packet + 1, flash_read_mid());
	packet[4] = REG_ADDR8(0x7e);
	packet[5] = REG_ADDR8(0x7f);
	flash_read_uid(FLASH_READ_UID_CMD_GD_PUYA_ZB_TH, uid);
	memcpy(packet + 6, uid, PACKET_SIZE - 6);
	send_packet(packet);
}

static void request_reboot(void)
{
	u8 packet[PACKET_SIZE] = {OP_REBOOT};
	send_packet(packet);
	reboot_pending = 1;
	reboot_requested_at = clock_time();
}

// ---------------------------------------------------------------------------

void maintenance_init(const restore_report_t *report, maintenance_send_fn send)
{
	restore_report = report;
	send_packet = send;
}

int maintenance_handle(const u8 *data, int length)
{
	u8 args[PACKET_SIZE] = {0};
	memcpy(args, data + 1, length - 1 < PACKET_SIZE ? length - 1 : PACKET_SIZE - 1);

	switch (data[0]) {
	case OP_STATUS:   reply_status(); return 1;
	case OP_READ:     start_read(args); return 1;
	case OP_CRC:      reply_crc(args); return 1;
	case OP_REBOOT:   request_reboot(); return 1;
	case OP_CHIP_IDS: reply_chip_ids(); return 1;
	default:          return 0;
	}
}

void maintenance_poll(void)
{
	while (stream_next < stream_end && blc_ll_getTxFifoNumber() < TX_FIFO_LIMIT) {
		u8 packet[PACKET_SIZE] = {OP_READ};
		put24(packet + 1, stream_next);
		restore_read_flash(stream_next, READ_BLOCK, packet + 4);
		if (!send_packet(packet)) {
			break;
		}
		stream_next += READ_BLOCK;
	}
}

void maintenance_poll_reboot(void)
{
	if (reboot_pending && clock_time_exceed(reboot_requested_at, REBOOT_DELAY_US)) {
		start_reboot();
	}
}

void maintenance_stop(void)
{
	stream_next = stream_end = 0;
}
