// How far a firmware update has got, for the watch's update screen. Fed by
// the update gate (update_gate.c) with each write to the Telink update
// characteristic, after the SDK has handled it, and with the SDK's result.
// It only reads the packets.
//
// A write is a 2-byte little-endian index, then 16 bytes of the image (and a
// CRC). Index 0xFF01 starts an update, 0xFF02 ends it; image packet n holds
// bytes 16n to 16n + 15, so the image's size, at offset 0x18 of its header,
// is in packet 1.
#pragma once

#include "tl_common.h"

#define UPDATE_RESULT_NONE (-1)

void update_progress_packet(const u8 *value, int length, u32 now);
void update_progress_result(int result, u32 now);

// Called with each result, after it's noted. The SDK restarts the watch as
// soon as its result callback returns, so this is the one chance to show it.
void update_progress_on_result(void (*handler)(int result));

// 1 from an update's start (or its first image packet) until its result.
int update_progress_receiving(void);

// How much of the image has arrived, 0-100; -1 until its size is known.
int update_progress_percent(void);

// The system tick of the last packet, or of the result.
u32 update_progress_last_change(void);

// The SDK's result of the last update (0 is success), or UPDATE_RESULT_NONE.
int update_progress_result_code(void);
