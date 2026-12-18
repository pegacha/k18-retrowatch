// What the watch shows, and what the button and touch key do.
//
// Screens, in the order a button press steps through them:
//   clock    the face (face.h): time, date, steps, weather, link, battery;
//   message  the latest phone notification; touch turns the page;
//   info     version, restore state, update gate, link, inputs, battery
//            and the step sensor.
//
// Any input lights the screen for 10 s; being put on the charger first shows
// a lightning bolt over the whole screen for 3 s. Holding the button 10 s goes back
// to the previous firmware, or restarts the watch.
#pragma once

#include "restore.h"
#include "tl_common.h"

void screens_init(restore_report_t *report);

// Call on every main-loop pass.
void screens_poll(void);

// 1 while the screen is lit or "find my watch" shows.
int screens_awake(void);

// An alarm rings: its screen and buzzing until an input stops it or the
// buzzing ends (schedule.h).
void screens_alarm(int slot);

// The move reminder: a buzz and its screen for 6 s, only if the screen is off.
void screens_move_reminder(void);

// Raise to wake: lights the screen, as a press would.
void screens_wake(void);

// Runs the display's whole set-up again, then redraws: a test for a blank
// screen (command 71 01).
void screens_set_up_display_again(void);

// The app's "find my watch" (opcode 0x04): a full-screen sign and the
// motor's "find" pattern, until any input.
void screens_find_watch(int on);

// The app's hour format (opcode 0x15).
void screens_set_twelve_hour(int on);

// The face's colours (our opcode 0x70): 1 if the face has colour `index`.
int screens_face_has_colour(int index);
void screens_set_face_colour(int index, u32 rgb);
