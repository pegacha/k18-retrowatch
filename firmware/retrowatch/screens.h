// What the watch shows, and what the button and touch key do.
//
// Screens, in the order a button press steps through them:
//   clock    the time, date and seconds, and a status line;
//   message  the latest phone notification; touch turns the page;
//   info     version, restore state, display panel, link and inputs.
//
// Any input lights the screen for 10 s. Holding the button 3 s tries the
// next display init table (lcd.h); holding it 10 s restarts the watch,
// which brings the stock firmware back.
#pragma once

#include "restore.h"

void screens_init(restore_report_t *report);

// Call on every main-loop pass.
void screens_poll(void);

// The app's "find my watch" (opcode 0x04): a full-screen sign until any input.
void screens_find_watch(int on);

// The app's hour format (opcode 0x15).
void screens_set_twelve_hour(int on);
