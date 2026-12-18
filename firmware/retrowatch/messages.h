// Phone notifications (opcode 0x12), put back together from their packets.
//
// The app sends a header, `12 id 01 00 type`, then the UTF-8 text in
// packets `12 id seq text...`, seq counting from 4; the last one has
// seq == id. See WatchCommands.notification() in the app.
#pragma once

#include "tl_common.h"

#define MESSAGE_MAX_TEXT 147  // as the stock firmware: longer ones are cut

typedef struct {
	u8 type;                          // the app's NotificationType code
	u8 length;
	char text[MESSAGE_MAX_TEXT + 1];  // printable ASCII, accents dropped
} message_t;

void messages_receive(const u8 *packet, int length);

// Returns 1 once for each message that has come in complete.
int messages_take_new(void);

// The latest complete message, or NULL before the first.
const message_t *messages_latest(void);

// A short name for a message type, e.g. "SMS".
const char *messages_type_name(u8 type);
