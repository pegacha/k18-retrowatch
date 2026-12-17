// How far a firmware update has got. See update_progress.h.

#include "update_progress.h"

#define INDEX_FIRST_COMMAND  0xFF00
#define INDEX_START          0xFF01
#define PACKET_DATA          16
#define SIZE_PACKET          1     // holds the header's size field
#define SIZE_OFFSET_IN_DATA  8     // 0x18 - 0x10
#define LARGEST_IMAGE        0x40000

static int receiving;
static u32 packets;  // image packets up to the highest index seen
static u32 image_size;
static u32 last_change;
static int result = UPDATE_RESULT_NONE;
static void (*result_handler)(int result);

static void start(void)
{
	receiving = 1;
	packets = 0;
	image_size = 0;
	result = UPDATE_RESULT_NONE;
}

void update_progress_packet(const u8 *value, int length, u32 now)
{
	if (length < 2) {
		return;
	}
	u32 index = value[0] | value[1] << 8;
	if (index == INDEX_START) {
		start();
	}
	if (index >= INDEX_FIRST_COMMAND) {
		last_change = now;
		return;
	}
	if (!receiving) {
		start();  // a sender that skips the start command
	}
	if (index == SIZE_PACKET && length >= 2 + PACKET_DATA) {
		const u8 *size = value + 2 + SIZE_OFFSET_IN_DATA;
		u32 found = size[0] | size[1] << 8 | (u32)size[2] << 16 | (u32)size[3] << 24;
		image_size = found <= LARGEST_IMAGE ? found : 0;
	}
	if (index + 1 > packets) {
		packets = index + 1;
	}
	last_change = now;
}

void update_progress_result(int code, u32 now)
{
	receiving = 0;
	result = code;
	last_change = now;
	if (result_handler) {
		result_handler(code);
	}
}

void update_progress_on_result(void (*handler)(int result))
{
	result_handler = handler;
}

int update_progress_receiving(void)
{
	return receiving;
}

int update_progress_percent(void)
{
	if (image_size == 0) {
		return -1;
	}
	u32 received = packets * PACKET_DATA;
	return received >= image_size ? 100 : (int)(received * 100 / image_size);
}

u32 update_progress_last_change(void)
{
	return last_change;
}

int update_progress_result_code(void)
{
	return result;
}
