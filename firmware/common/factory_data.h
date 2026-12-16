// What the watch's own flash and the app tell an image of ours about the
// watch: its Bluetooth address, its device-info reply, and the radio
// calibration the factory stored.
#pragma once

#include "tl_common.h"

#define DEVICE_INFO_SIZE 20

// The address and device-info reply to use. From the identity block when the
// app filled it in (common/pack.py explains it), else the address the stock
// firmware keeps in flash and a reply saying "KW18, version 1". The image may
// then put its own version into bytes 1-2 of device_info.
void factory_choose_identity(u8 mac[6], u8 device_info[DEVICE_INFO_SIZE]);

// Applies the crystal and radio calibration from flash. Call before
// rf_drv_init().
void factory_load_radio_calibration(void);
