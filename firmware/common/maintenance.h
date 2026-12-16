// The maintenance commands every image of ours answers on the watch's
// command channel: the restore status, flash reads and CRCs, a restart and
// the chip IDs. The app's firmware screen uses them with any of our images.
// The packet layouts are in firmware/dumper/README.md, "Bluetooth".
#pragma once

#include "restore.h"

#define MAINTENANCE_PROTOCOL_VERSION 1

enum maintenance_opcode {
	OP_STATUS      = 0x60,
	OP_READ        = 0x61,
	OP_CRC         = 0x62,
	OP_REBOOT      = 0x63,
	OP_CHIP_IDS    = 0x69,
	OP_FAILED_BIT  = 0x80,  // opcode | 0x80: the command failed (the watch's own rule)
};

// Opcodes from here up to OP_FAILED_BIT belong to our images: one an image
// doesn't know gets a failure reply, so the app isn't left waiting.
#define OUR_OPCODES_FIRST 0x60

// Sends one 20-byte packet on the reply channel; returns 1 if it was queued.
typedef int (*maintenance_send_fn)(const u8 *packet);

void maintenance_init(const restore_report_t *report, maintenance_send_fn send);

// Returns 1 if data[0] was a maintenance command (and has been answered).
int maintenance_handle(const u8 *data, int length);

// Replies "failed" to opcode, with a reason code.
void maintenance_send_failure(u8 opcode, u8 code);

// Call on every main-loop pass while connected: streams a pending read.
void maintenance_poll(void);

// Call on every main-loop pass: restarts once a requested restart is due.
void maintenance_poll_reboot(void);

// Call when the phone disconnects: drops a pending read.
void maintenance_stop(void);
