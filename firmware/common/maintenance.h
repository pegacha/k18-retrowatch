// The maintenance commands every image of ours answers on the watch's
// command channel: the restore status, flash reads and CRCs, a restart and
// the chip IDs. The app's firmware screen uses them with any of our images.
// RetroWatch adds keep, go back and its own update path. The packet layouts
// are in firmware/dumper/README.md, "Bluetooth", and
// firmware/retrowatch/README.md, "Updates".
#pragma once

#include "restore.h"

#define MAINTENANCE_PROTOCOL_VERSION 2

enum maintenance_opcode {
	OP_STATUS      = 0x60,
	OP_READ        = 0x61,
	OP_CRC         = 0x62,
	OP_REBOOT      = 0x63,
	OP_PIN_REPORT  = 0x64,  // each port's set-up and levels (the dumper answers it itself)
	OP_CHIP_IDS    = 0x69,
	OP_KEEP        = 0x6B,  // RetroWatch: make this image the one that boots
	OP_GO_BACK     = 0x6C,  // RetroWatch: make the previous image boot, then restart
	OP_UPDATE      = 0x6D,  // RetroWatch: prepare the other bank for an update
	OP_FAILED_BIT  = 0x80,  // opcode | 0x80: the command failed (the watch's own rule)
};

// Opcodes from here up to OP_FAILED_BIT belong to our images: one an image
// doesn't know gets a failure reply, so the app isn't left waiting.
#define OUR_OPCODES_FIRST 0x60

// Status byte 18: what this image can do right now.
#define STATUS_UPDATES_OPEN   0x01  // the Telink update characteristic takes writes
#define STATUS_CAN_GO_BACK    0x02  // a copy of the previous image is there to go back to
#define STATUS_CAN_KEEP       0x04  // this image answers OP_KEEP, OP_GO_BACK and OP_UPDATE

// Sends one 20-byte packet on the reply channel; returns 1 if it was queued.
typedef int (*maintenance_send_fn)(const u8 *packet);

// can_keep: 1 for an image with its own update path (RetroWatch), 0 for one
// that only ever runs on trial (the dumper).
void maintenance_init(restore_report_t *report, maintenance_send_fn send, int can_keep);

// Keep, go back and the update preparation write flash. With a check set,
// they're refused with RESTORE_ERR_BATTERY_LOW while it returns 0.
void maintenance_set_write_check(int (*writes_allowed)(void));

// Returns 1 if data[0] was a maintenance command (and has been answered).
int maintenance_handle(const u8 *data, int length);

// Replies "failed" to opcode, with a reason code.
void maintenance_send_failure(u8 opcode, u8 code);

// Call on every main-loop pass while connected: streams a pending read.
void maintenance_poll(void);

// Call on every main-loop pass: restarts once a requested restart is due.
void maintenance_poll_reboot(void);

// Asks for a restart, after the replies queued so far have gone out.
void maintenance_request_reboot(void);

// Call when the phone disconnects: drops a pending read.
void maintenance_stop(void);

// 1 while flash is streaming out or a restart is pending.
int maintenance_busy(void);
