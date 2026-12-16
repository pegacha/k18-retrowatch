// The commands the phone sends, answered the way the stock firmware answers
// them where this firmware can (the BLE Protocol note has the full list),
// plus the maintenance commands every image of ours has
// (common/maintenance.h).
#pragma once

#include "factory_data.h"
#include "restore.h"

void commands_init(restore_report_t *report, const u8 device_info[DEVICE_INFO_SIZE]);

// Handles one command packet from the phone.
void commands_handle(const u8 *data, int length);

// Called when the phone connects or goes.
void commands_link_changed(int connected);

// Call on every main-loop pass.
void commands_poll(void);
