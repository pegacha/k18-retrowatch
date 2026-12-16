// The watch's identity and calibration. See factory_data.h.

#include "factory_data.h"

#include "drivers.h"
#include "restore.h"
#include "stack/ble/ble.h"

// The stock firmware's flash layout for 512 KB parts (SDK flash.h). Read
// through the SPI interface so the bank an image runs from doesn't matter.
#define MAC_ADDRESS      0x76000
#define CAP_CALIBRATION  0x77000
#define TP_CALIBRATION   0x77040

#define OP_DEVICE_INFO   0x0C

// ---------------------------------------------------------------------------
// Identity, filled in by our app before it sends an image (common/pack.py
// explains how): the watch's own address, and its stock device-info reply
// with the version lowered. Then the vendor app would see an older KW18 and
// offer its update. Volatile, so the build can't fold the blank defaults into
// the code.

typedef struct {
	u8 marker[8];        // "KW18IDNT": how the app finds this block
	u8 filled;           // 0x01 once filled in, 0xFF as built
	u8 mac[6];           // as the SDK wants it: mac[0] is the address's last byte
	u8 device_info[DEVICE_INFO_SIZE];  // the whole reply to opcode 0x0C
} identity_t;

static const volatile identity_t identity __attribute__((used)) = {
	{'K', 'W', '1', '8', 'I', 'D', 'N', 'T'},
	0xFF,
	{0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF},
	{0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF,
	 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF},
};

// Used when nothing better is known. A made-up address, top bits set as a
// random static address needs.
static const u8 kFallbackMac[6] = {0x01, 0x00, 0xD0, 0x18, 0x00, 0xC0};

static int bytes_all(const u8 *data, int length, u8 value)
{
	for (int i = 0; i < length; ++i) {
		if (data[i] != value) {
			return 0;
		}
	}
	return 1;
}

void factory_choose_identity(u8 mac[6], u8 device_info[DEVICE_INFO_SIZE])
{
	u8 stored_mac[6];
	restore_read_flash(MAC_ADDRESS, sizeof stored_mac, stored_mac);

	if (identity.filled == 0x01) {
		for (int i = 0; i < 6; ++i) {
			mac[i] = identity.mac[i];
		}
		for (int i = 0; i < DEVICE_INFO_SIZE; ++i) {
			device_info[i] = identity.device_info[i];
		}
		return;
	}

	// Not filled in: the address the stock firmware keeps in flash, if any,
	// and a device-info reply saying "KW18, version 1".
	if (!bytes_all(stored_mac, 6, 0xFF) && !bytes_all(stored_mac, 6, 0x00)) {
		memcpy(mac, stored_mac, 6);
	} else {
		memcpy(mac, kFallbackMac, 6);
	}
	memset(device_info, 0, DEVICE_INFO_SIZE);
	device_info[0] = OP_DEVICE_INFO;
	device_info[1] = 1;   // firmware version 1, older than any release
	for (int i = 0; i < 6; ++i) {
		device_info[3 + i] = mac[5 - i];
	}
	device_info[10] = 24; // band type 24, as the KW18 reports
	device_info[11] = 1;  // BLE type 1
	device_info[12] = 1;  // screen size 1
}

// The SDK reads these through the CPU's view of flash, which is shifted when
// running from the second bank. Read the physical addresses instead.
void factory_load_radio_calibration(void)
{
	u8 cap;
	u8 tp[4];
	restore_read_flash(CAP_CALIBRATION, 1, &cap);
	restore_read_flash(TP_CALIBRATION, sizeof tp, tp);
	if (cap != 0xFF) {
		analog_write(0x81, (analog_read(0x81) & 0xE0) | (cap & 0x1F));
	}
	if (tp[0] != 0xFF && tp[1] != 0xFF) {
		rf_update_tp_value(tp[0], tp[1]);
	}
	if (tp[2] != 0xFF && tp[3] != 0xFF) {
		rf_load_2m_tp_value(tp[2], tp[3]);
	}
}
