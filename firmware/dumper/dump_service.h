// The dumper's Bluetooth side: the watch's own command channel (service
// 0x56FF) with the dump and probe commands added, plus the Telink update
// service for when the dumper is stuck. Commands are listed in README.md.
#pragma once

#include "restore.h"

void dump_service_init(const restore_report_t *report);

// Call on every main-loop pass: streams pending data and handles timeouts.
void dump_service_poll(void);
