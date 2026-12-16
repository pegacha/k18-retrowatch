// The KW18's pins, as the stock firmware 2806 drives them (display) and the
// dumper's pin probes found them (inputs). See the Hardware note.
#pragma once

#include "drivers.h"

// Display: a 128 x 160 TFT on the chip's SPI master.
#define PIN_LCD_CS         GPIO_PA1   // low during a transfer
#define PIN_LCD_DC         GPIO_PC6   // low = command, high = data
#define PIN_LCD_BACKLIGHT  GPIO_PA2   // high = on
#define PIN_LCD_MOSI       GPIO_PC3
#define PIN_LCD_CLOCK      GPIO_PC5

// Inputs.
#define PIN_BUTTON         GPIO_PC7   // low while pressed. Also the SWS debug pin, so it's only read, never set up
#define PIN_TOUCH          GPIO_PC2   // high while touched
#define PIN_CHARGER        GPIO_PB2   // low while on the charger
