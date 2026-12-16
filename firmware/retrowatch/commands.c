// The phone's commands. See commands.h.

#include "commands.h"

#include "bluetooth.h"
#include "drivers.h"
#include "maintenance.h"
#include "messages.h"
#include "screens.h"
#include "wall_clock.h"

#define PACKET_SIZE BLUETOOTH_PACKET_SIZE

// The stock opcodes this firmware acts on. Every other stock command is
// accepted and ignored, as the dumper does.
enum opcode {
	OP_TIME_SYNC        = 0x01,
	OP_CURRENT_ACTIVITY = 0x03,
	OP_FIND_WATCH       = 0x04,
	OP_DEVICE_INFO      = 0x0C,
	OP_DATA_DAYS        = 0x0F,
	OP_NOTIFICATION     = 0x12,
	OP_HOUR_FORMAT      = 0x15,
	OP_DAY_HISTORY      = 0x24,
};

static u8 device_info[PACKET_SIZE];
static int connected;

static int send_packet(const u8 *packet)
{
	return bluetooth_send(packet);
}

static void put32(u8 *out, u32 value)
{
	out[0] = value;
	out[1] = value >> 8;
	out[2] = value >> 16;
	out[3] = value >> 24;
}

static u32 get32(const u8 *in)
{
	return in[0] | (in[1] << 8) | ((u32)in[2] << 16) | ((u32)in[3] << 24);
}

// `01 t0 t1 t2 t3 sum`: local seconds since 1970, little-endian, and the
// low byte of their sum. The watch echoes the packet, and the vendor app
// sends again until it sees the echo.
static void set_time(const u8 *data, int length)
{
	if (length < 6 || ((data[1] + data[2] + data[3] + data[4]) & 0xFF) != data[5]) {
		return;
	}
	wall_clock_set(get32(data + 1));
	u8 echo[PACKET_SIZE] = {0};
	memcpy(echo, data, length < PACKET_SIZE ? length : PACKET_SIZE);
	send_packet(echo);
}

// Today's totals: the time, then steps, distance, calories and sleep, all
// zero until there's a step counter.
static void reply_current_activity(void)
{
	u8 packet[PACKET_SIZE] = {OP_CURRENT_ACTIVITY};
	put32(packet + 1, wall_clock_seconds());
	send_packet(packet);
}

// A mask of the days that hold history: none yet.
static void reply_data_days(void)
{
	u8 packet[PACKET_SIZE] = {OP_DATA_DAYS};
	send_packet(packet);
}

// "No data for that day", as the stock firmware says it.
static void reply_day_history(void)
{
	u8 packet[PACKET_SIZE] = {OP_DAY_HISTORY | OP_FAILED_BIT};
	send_packet(packet);
}

void commands_init(restore_report_t *report, const u8 info[DEVICE_INFO_SIZE])
{
	memcpy(device_info, info, PACKET_SIZE);
	maintenance_init(report, send_packet, 1);
}

void commands_handle(const u8 *data, int length)
{
	switch (data[0]) {
	case OP_TIME_SYNC:        set_time(data, length); break;
	case OP_CURRENT_ACTIVITY: reply_current_activity(); break;
	case OP_FIND_WATCH:       screens_find_watch(length > 1 && data[1] == 1); break;
	case OP_DEVICE_INFO:      send_packet(device_info); break;
	case OP_DATA_DAYS:        reply_data_days(); break;
	case OP_NOTIFICATION:     messages_receive(data, length); break;
	case OP_HOUR_FORMAT:      screens_set_twelve_hour(length > 1 && data[1] == 1); break;
	case OP_DAY_HISTORY:      reply_day_history(); break;
	default:
		if (maintenance_handle(data, length)) {
			break;
		}
		if (data[0] >= OUR_OPCODES_FIRST && data[0] < OP_FAILED_BIT) {
			maintenance_send_failure(data[0], 0);
		}
		break;  // other stock commands: quietly ignored
	}
}

void commands_link_changed(int now_connected)
{
	connected = now_connected;
	if (!connected) {
		maintenance_stop();
	}
}

void commands_poll(void)
{
	if (connected) {
		maintenance_poll();
	}
	maintenance_poll_reboot();
}
