// Whether this image may take a firmware update, and where it goes.
//
// An image of ours starts by making the stock firmware bootable again
// (restore.h). From then on an update would land on the stock firmware's
// bank, so it's refused. Only when the restore failed and the stock image
// can't boot does the gate open, aimed at the stock bank, so the watch can
// be given a working firmware again. See firmware/dumper/README.md,
// "Updates while stuck".
#pragma once

#include "restore.h"

// Decides once, at start-up, after restore_stock_firmware().
void update_gate_init(const restore_report_t *report);

int update_gate_allowed(void);

// The write callback of the Telink update characteristic.
int on_ota_write(void *p);
