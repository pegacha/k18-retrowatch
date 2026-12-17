// Host test of update_progress.c: an update's packets as the app sends them,
// for a real image (the catalog's RetroWatch, from the Makefile), give the
// progress the update screen shows; commands, repeats, a missing start
// command and the result too.

#include <stdio.h>
#include <stdlib.h>

#include "update_progress.h"

static int failures;

static void check(int ok, const char *what)
{
	printf("%s %s\n", ok ? "ok  " : "FAIL", what);
	if (!ok) {
		++failures;
	}
}

static u8 image[0x40000];
static long image_size;

// One write: the index, 16 bytes of the image, and a 2-byte CRC (unused here).
static void send(u32 index, u32 now)
{
	u8 value[20] = {index & 0xFF, index >> 8};
	if (index < 0xFF00) {
		memcpy(value + 2, image + index * 16, 16);
	}
	update_progress_packet(value, sizeof value, now);
}

static int handled = -100;

static void note_result(int code)
{
	handled = code;
}

int main(int argc, char **argv)
{
	FILE *file = argc == 2 ? fopen(argv[1], "rb") : NULL;
	if (!file) {
		printf("FAIL: usage: %s IMAGE (a packed RetroWatch image)\n", argv[0]);
		return 1;
	}
	image_size = fread(image, 1, sizeof image, file);
	fclose(file);
	u32 header_size = image[0x18] | image[0x19] << 8 | image[0x1A] << 16 | (u32)image[0x1B] << 24;
	u32 packets = (image_size + 15) / 16;

	check(!update_progress_receiving() && update_progress_result_code() == UPDATE_RESULT_NONE,
	      "nothing before an update");

	send(0xFF00, 1);
	check(!update_progress_receiving(), "the version request alone doesn't start it");
	send(0xFF01, 2);
	check(update_progress_receiving() && update_progress_percent() == -1, "the start command starts it, size unknown");
	send(0, 3);
	check(update_progress_percent() == -1, "packet 0: size still unknown");
	send(1, 4);
	check(update_progress_percent() == (int)(2 * 16 * 100 / header_size), "packet 1 gives the size from the header");

	int last = 0, steady = 1;
	for (u32 i = 2; i < packets; ++i) {
		send(i, 5 + i);
		int percent = update_progress_percent();
		steady &= percent >= last && percent <= 100;
		last = percent;
		if (i == packets / 2) {
			check(percent >= 49 && percent <= 51, "half the packets: about 50%");
			send(i - 10, 5 + i);  // a resend of an earlier packet
			check(update_progress_percent() == percent, "a resend doesn't move it back");
		}
	}
	check(steady, "it only goes up, and never past 100");
	check(last == 100, "every packet: 100%");
	check(update_progress_last_change() == 5 + packets - 1, "the time of the last packet is kept");

	send(0xFF02, 100000);
	check(update_progress_receiving(), "the end command waits for the result");
	update_progress_result(0, 100001);
	check(!update_progress_receiving() && update_progress_result_code() == 0, "success ends it");

	send(0xFF01, 200000);
	check(update_progress_receiving() && update_progress_result_code() == UPDATE_RESULT_NONE &&
	      update_progress_percent() == -1, "a new start clears the last result and size");
	update_progress_result(5, 200001);
	check(!update_progress_receiving() && update_progress_result_code() == 5, "a failure ends it, with its code");

	update_progress_result(UPDATE_RESULT_NONE, 300000);
	send(7, 300001);
	check(update_progress_receiving(), "an image packet without a start command starts it too");

	u8 bad_size[20] = {1, 0};
	memset(bad_size + 2, 0xFF, 16);
	send(0xFF01, 400000);
	update_progress_packet(bad_size, sizeof bad_size, 400001);
	check(update_progress_percent() == -1, "an impossible size is ignored");
	update_progress_packet(bad_size, 1, 400002);
	check(update_progress_last_change() == 400001, "a write too short for an index is ignored");

	update_progress_on_result(note_result);
	update_progress_result(3, 500000);
	check(handled == 3 && update_progress_result_code() == 3, "the result handler gets the result, already noted");

	if (failures) {
		printf("test_update_progress: %d FAILED\n", failures);
		return 1;
	}
	printf("test_update_progress: all passed\n");
	return 0;
}
