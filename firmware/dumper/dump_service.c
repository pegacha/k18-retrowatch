// The dumper's Bluetooth side. See dump_service.h and README.md.

#include "dump_service.h"

#include "drivers.h"
#include "probe.h"
#include "stack/ble/ble.h"

#define PROTOCOL_VERSION    1
#define PACKET_SIZE         20      // every packet on 0x33F4, as the watch sends them
#define FLASH_SIZE          0x80000
#define READ_BLOCK          16      // flash bytes per read packet
#define MAX_READ_BLOCKS     0x100   // 4 KB per read command
#define MAX_CRC_LENGTH      0x1000
#define OTA_TIMEOUT_US      (200u * 1000 * 1000)
#define TX_FIFO_LIMIT       10      // leave room in the SDK's 16-entry queue
#define IDLE_REBOOT_S       600     // restored and nobody connects: back to stock
#define REBOOT_DELAY_US     300000  // lets the reply go out first

// The stock firmware's flash layout for 512 KB parts (SDK flash.h). Read
// through the SPI interface so the bank this dumper runs from doesn't matter.
#define MAC_ADDRESS         0x76000
#define CAP_CALIBRATION     0x77000
#define TP_CALIBRATION      0x77040

enum opcode {
	OP_TIME_SYNC   = 0x01,
	OP_DEVICE_INFO = 0x0C,
	OP_STATUS      = 0x60,
	OP_READ        = 0x61,
	OP_CRC         = 0x62,
	OP_REBOOT      = 0x63,
	OP_PINS        = 0x64,
	OP_PIN_WATCH   = 0x65,
	OP_I2C_SCAN    = 0x66,
	OP_I2C_READ    = 0x67,
	OP_ANALOG_READ = 0x68,
	OP_CHIP_IDS    = 0x69,
	OP_PIN_CHANGED = 0x6A,  // sent by the watch only
	OP_FAILED_BIT  = 0x80,  // opcode | 0x80: the command failed (the watch's own rule)
};

enum attribute_handle {
	H_START = 0,
	H_GAP_SERVICE, H_DEVICE_NAME_DECL, H_DEVICE_NAME,
	H_GATT_SERVICE, H_SERVICE_CHANGED_DECL, H_SERVICE_CHANGED, H_SERVICE_CHANGED_CCC,
	H_VENDOR_SERVICE, H_COMMAND_DECL, H_COMMAND, H_REPLY_DECL, H_REPLY, H_REPLY_CCC,
	H_OTA_SERVICE, H_OTA_DECL, H_OTA_DATA,
	H_END,
};

// ---------------------------------------------------------------------------
// Identity, filled in by our app before it sends this image (firmware/dumper/
// pack.py explains how): the watch's own address, and its stock device-info
// reply with the version lowered. Then the vendor app would see an older
// KW18 and offer its update. Volatile, so the build can't fold the blank
// defaults into the code.

typedef struct {
	u8 marker[8];        // "KW18IDNT": how the app finds this block
	u8 filled;           // 0x01 once filled in, 0xFF as built
	u8 mac[6];           // as the SDK wants it: mac[0] is the address's last byte
	u8 device_info[PACKET_SIZE];  // the whole reply to opcode 0x0C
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

// ---------------------------------------------------------------------------
// Attribute table.

static const u16 kPrimaryServiceUuid = GATT_UUID_PRIMARY_SERVICE;
static const u16 kCharacteristicUuid = GATT_UUID_CHARACTER;
static const u16 kClientConfigUuid = GATT_UUID_CLIENT_CHAR_CFG;
static const u16 kGapServiceUuid = SERVICE_UUID_GENERIC_ACCESS;
static const u16 kDeviceNameUuid = GATT_UUID_DEVICE_NAME;
static const u16 kGattServiceUuid = SERVICE_UUID_GENERIC_ATTRIBUTE;
static const u16 kServiceChangedUuid = GATT_UUID_SERVICE_CHANGE;
static const u16 kVendorServiceUuid = 0x56FF;
static const u16 kCommandUuid = 0x33F3;
static const u16 kReplyUuid = 0x33F4;
static const u8 kOtaServiceUuid[16] = TELINK_OTA_UUID_SERVICE;
static const u8 kOtaDataUuid[16] = TELINK_SPP_DATA_OTA;

static const u8 kDeviceName[] = {'K', 'W', '1', '8'};

static const u8 kDeviceNameDecl[5] = {
	CHAR_PROP_READ,
	U16_LO(H_DEVICE_NAME), U16_HI(H_DEVICE_NAME),
	U16_LO(GATT_UUID_DEVICE_NAME), U16_HI(GATT_UUID_DEVICE_NAME),
};
static const u8 kServiceChangedDecl[5] = {
	CHAR_PROP_INDICATE,
	U16_LO(H_SERVICE_CHANGED), U16_HI(H_SERVICE_CHANGED),
	U16_LO(GATT_UUID_SERVICE_CHANGE), U16_HI(GATT_UUID_SERVICE_CHANGE),
};
static const u8 kCommandDecl[5] = {
	CHAR_PROP_WRITE_WITHOUT_RSP | CHAR_PROP_WRITE,
	U16_LO(H_COMMAND), U16_HI(H_COMMAND),
	U16_LO(0x33F3), U16_HI(0x33F3),
};
static const u8 kReplyDecl[5] = {
	CHAR_PROP_READ | CHAR_PROP_NOTIFY,
	U16_LO(H_REPLY), U16_HI(H_REPLY),
	U16_LO(0x33F4), U16_HI(0x33F4),
};
static const u8 kOtaDecl[19] = {
	CHAR_PROP_READ | CHAR_PROP_WRITE_WITHOUT_RSP,
	U16_LO(H_OTA_DATA), U16_HI(H_OTA_DATA),
	0x12, 0x2B, 0x0d, 0x0c, 0x0b, 0x0a, 0x09, 0x08,
	0x07, 0x06, 0x05, 0x04, 0x03, 0x02, 0x01, 0x00,
};

static u16 service_changed[2];
static u8 service_changed_ccc[2];
static u8 command_value[PACKET_SIZE];
static u8 reply_value[PACKET_SIZE];
static u8 reply_ccc[2];
static u8 ota_value;

static int on_command_write(void *p);
static int on_ota_write(void *p);

static const attribute_t kAttributes[] = {
	{H_END - 1, 0, 0, 0, 0, 0, 0, 0},
	// Generic access
	{3, ATT_PERMISSIONS_READ, 2, 2, (u8 *)&kPrimaryServiceUuid, (u8 *)&kGapServiceUuid, 0, 0},
	{0, ATT_PERMISSIONS_READ, 2, sizeof kDeviceNameDecl, (u8 *)&kCharacteristicUuid, (u8 *)kDeviceNameDecl, 0, 0},
	{0, ATT_PERMISSIONS_READ, 2, sizeof kDeviceName, (u8 *)&kDeviceNameUuid, (u8 *)kDeviceName, 0, 0},
	// Generic attribute: tells phones the table differs from the stock one
	{4, ATT_PERMISSIONS_READ, 2, 2, (u8 *)&kPrimaryServiceUuid, (u8 *)&kGattServiceUuid, 0, 0},
	{0, ATT_PERMISSIONS_READ, 2, sizeof kServiceChangedDecl, (u8 *)&kCharacteristicUuid, (u8 *)kServiceChangedDecl, 0, 0},
	{0, ATT_PERMISSIONS_READ, 2, sizeof service_changed, (u8 *)&kServiceChangedUuid, (u8 *)service_changed, 0, 0},
	{0, ATT_PERMISSIONS_RDWR, 2, sizeof service_changed_ccc, (u8 *)&kClientConfigUuid, service_changed_ccc, 0, 0},
	// The watch's command channel
	{6, ATT_PERMISSIONS_READ, 2, 2, (u8 *)&kPrimaryServiceUuid, (u8 *)&kVendorServiceUuid, 0, 0},
	{0, ATT_PERMISSIONS_READ, 2, sizeof kCommandDecl, (u8 *)&kCharacteristicUuid, (u8 *)kCommandDecl, 0, 0},
	{0, ATT_PERMISSIONS_RDWR, 2, sizeof command_value, (u8 *)&kCommandUuid, command_value, on_command_write, 0},
	{0, ATT_PERMISSIONS_READ, 2, sizeof kReplyDecl, (u8 *)&kCharacteristicUuid, (u8 *)kReplyDecl, 0, 0},
	{0, ATT_PERMISSIONS_READ, 2, sizeof reply_value, (u8 *)&kReplyUuid, reply_value, 0, 0},
	{0, ATT_PERMISSIONS_RDWR, 2, sizeof reply_ccc, (u8 *)&kClientConfigUuid, reply_ccc, 0, 0},
	// Telink update, only live when the dumper is stuck (see on_ota_write)
	{3, ATT_PERMISSIONS_READ, 2, 16, (u8 *)&kPrimaryServiceUuid, (u8 *)kOtaServiceUuid, 0, 0},
	{0, ATT_PERMISSIONS_READ, 2, sizeof kOtaDecl, (u8 *)&kCharacteristicUuid, (u8 *)kOtaDecl, 0, 0},
	{0, ATT_PERMISSIONS_RDWR, 16, sizeof ota_value, (u8 *)kOtaDataUuid, &ota_value, on_ota_write, otaRead},
};

// ---------------------------------------------------------------------------
// State.

static const restore_report_t *restore_report;
static u8 device_info[PACKET_SIZE];
static int update_allowed;
static int connected;
static int watching_pins;

static u32 stream_next;
static u32 stream_end;

static int reboot_pending;
static u32 reboot_requested_at;
static u32 second_tick;
static u32 idle_seconds;

// ---------------------------------------------------------------------------
// Replies.

static void put24(u8 *out, u32 value)
{
	out[0] = value;
	out[1] = value >> 8;
	out[2] = value >> 16;
}

static void put32(u8 *out, u32 value)
{
	put24(out, value);
	out[3] = value >> 24;
}

static u32 get24(const u8 *in)
{
	return in[0] | (in[1] << 8) | ((u32)in[2] << 16);
}

static void send_reply(const u8 *packet)
{
	bls_att_pushNotifyData(H_REPLY, (u8 *)packet, PACKET_SIZE);
}

static void send_failure(u8 opcode, u8 code)
{
	u8 packet[PACKET_SIZE] = {opcode | OP_FAILED_BIT, code};
	send_reply(packet);
}

// ---------------------------------------------------------------------------
// Commands.

static void reply_status(void)
{
	u8 packet[PACKET_SIZE] = {OP_STATUS};
	packet[1] = restore_report->state;
	packet[2] = restore_report->error;
	packet[3] = restore_report->resumed;
	packet[4] = restore_report->banks_known;
	put24(packet + 5, restore_report->own_bank);
	put24(packet + 8, restore_report->stock_bank);
	put24(packet + 11, restore_report->stock_size);
	put32(packet + 14, restore_report->backup_crc);
	packet[18] = update_allowed;
	packet[19] = PROTOCOL_VERSION;
	send_reply(packet);
}

static void start_read(const u8 *args)
{
	u32 address = get24(args);
	u32 blocks = args[3] | (args[4] << 8);
	if (blocks == 0 || blocks > MAX_READ_BLOCKS || address + blocks * READ_BLOCK > FLASH_SIZE) {
		send_failure(OP_READ, 1);
		return;
	}
	stream_next = address;
	stream_end = address + blocks * READ_BLOCK;
}

static void reply_crc(const u8 *args)
{
	u32 address = get24(args);
	u32 length = get24(args + 3);
	if (length == 0 || length > MAX_CRC_LENGTH || address + length > FLASH_SIZE) {
		send_failure(OP_CRC, 1);
		return;
	}
	u8 packet[PACKET_SIZE] = {OP_CRC};
	put24(packet + 1, address);
	put24(packet + 4, length);
	put32(packet + 7, restore_flash_crc(address, length));
	send_reply(packet);
}

static void reply_pins(void)
{
	u8 packet[PACKET_SIZE] = {OP_PINS};
	probe_gpio_snapshot(packet + 1);
	send_reply(packet);
}

static void set_pin_watch(u8 on)
{
	watching_pins = on ? 1 : 0;
	if (watching_pins) {
		probe_watch_start();
	}
	u8 packet[PACKET_SIZE] = {OP_PIN_WATCH, watching_pins};
	send_reply(packet);
}

static void reply_i2c_scan(const u8 *args)
{
	u8 packet[PACKET_SIZE] = {OP_I2C_SCAN};
	int count = 0;
	int error = probe_i2c_scan(args[0], args[1], packet + 2, PACKET_SIZE - 2, &count);
	if (error != PROBE_OK) {
		send_failure(OP_I2C_SCAN, error);
		return;
	}
	packet[1] = count;
	send_reply(packet);
}

static void reply_i2c_read(const u8 *args)
{
	u8 length = args[4];
	if (length == 0 || length > PACKET_SIZE - 4) {
		send_failure(OP_I2C_READ, PROBE_ERR_BAD_PIN);
		return;
	}
	u8 packet[PACKET_SIZE] = {OP_I2C_READ, args[2], args[3], length};
	int error = probe_i2c_read(args[0], args[1], args[2], args[3], packet + 4, length);
	if (error != PROBE_OK) {
		send_failure(OP_I2C_READ, error);
		return;
	}
	send_reply(packet);
}

static void reply_analog_read(const u8 *args)
{
	u8 start = args[0];
	u8 count = args[1];
	if (count == 0 || count > PACKET_SIZE - 3) {
		send_failure(OP_ANALOG_READ, 1);
		return;
	}
	u8 packet[PACKET_SIZE] = {OP_ANALOG_READ, start, count};
	for (int i = 0; i < count; ++i) {
		packet[3 + i] = analog_read((u8)(start + i));
	}
	send_reply(packet);
}

static void reply_chip_ids(void)
{
	u8 packet[PACKET_SIZE] = {OP_CHIP_IDS};
	u8 uid[16];
	put24(packet + 1, flash_read_mid());
	packet[4] = REG_ADDR8(0x7e);
	packet[5] = REG_ADDR8(0x7f);
	flash_read_uid(FLASH_READ_UID_CMD_GD_PUYA_ZB_TH, uid);
	memcpy(packet + 6, uid, PACKET_SIZE - 6);
	send_reply(packet);
}

static void request_reboot(void)
{
	u8 packet[PACKET_SIZE] = {OP_REBOOT};
	send_reply(packet);
	reboot_pending = 1;
	reboot_requested_at = clock_time();
}

static void handle_command(const u8 *data, int length)
{
	u8 args[PACKET_SIZE] = {0};
	memcpy(args, data + 1, length - 1 < PACKET_SIZE ? length - 1 : PACKET_SIZE - 1);

	switch (data[0]) {
	case OP_TIME_SYNC: {
		u8 echo[PACKET_SIZE] = {0};
		memcpy(echo, data, length < PACKET_SIZE ? length : PACKET_SIZE);
		send_reply(echo);  // the vendor app re-sends until it sees its time back
		break;
	}
	case OP_DEVICE_INFO: send_reply(device_info); break;
	case OP_STATUS:      reply_status(); break;
	case OP_READ:        start_read(args); break;
	case OP_CRC:         reply_crc(args); break;
	case OP_REBOOT:      request_reboot(); break;
	case OP_PINS:        reply_pins(); break;
	case OP_PIN_WATCH:   set_pin_watch(args[0]); break;
	case OP_I2C_SCAN:    reply_i2c_scan(args); break;
	case OP_I2C_READ:    reply_i2c_read(args); break;
	case OP_ANALOG_READ: reply_analog_read(args); break;
	case OP_CHIP_IDS:    reply_chip_ids(); break;
	default:
		if (data[0] >= OP_STATUS && data[0] < OP_FAILED_BIT) {
			send_failure(data[0], 0);
		}
		break;  // other stock commands: quietly ignored
	}
}

static int on_command_write(void *p)
{
	rf_packet_att_write_t *packet = (rf_packet_att_write_t *)p;
	int length = packet->l2capLen - 3;
	if (length > 0) {
		handle_command(&packet->value, length);
	}
	return 0;
}

// The SDK's update code writes to the bank it was told and then marks it
// valid. Only allowed while the stock image can't boot: otherwise an update
// would overwrite the stock firmware this dumper just restored.
static int on_ota_write(void *p)
{
	return update_allowed ? otaWrite(p) : 0;
}

// ---------------------------------------------------------------------------
// Set-up.

static int stock_image_bootable(const restore_report_t *report)
{
	if (!report->banks_known) {
		return 0;
	}
	u8 flag;
	restore_read_flash(report->stock_bank + 8, 1, &flag);
	return flag == 0x4B;
}

// Points the SDK's update code at the stock bank, with room only up to this
// dumper, so an update replaces the stock image and then retires the dumper.
static void aim_updates_at_stock_bank(const restore_report_t *report)
{
	extern u32 ota_program_offset;
	u32 target = report->stock_bank;
	u32 room = target < report->own_bank ? report->own_bank - target : FLASH_SIZE - target;
	if (room > 0x40000) {
		room = 0x40000;
	}
	// The update marks the old bank invalid: bank 0 unless the target is
	// bank 0, then the "boot address", which must therefore be ours.
	bls_ota_setFirmwareSizeAndOffset(room / 1024, target == 0 ? report->own_bank : target);
	ota_program_offset = target;
}

static int bytes_all(const u8 *data, int length, u8 value)
{
	for (int i = 0; i < length; ++i) {
		if (data[i] != value) {
			return 0;
		}
	}
	return 1;
}

static void choose_identity(u8 *mac)
{
	u8 stored_mac[6];
	restore_read_flash(MAC_ADDRESS, sizeof stored_mac, stored_mac);

	if (identity.filled == 0x01) {
		for (int i = 0; i < 6; ++i) {
			mac[i] = identity.mac[i];
		}
		for (int i = 0; i < PACKET_SIZE; ++i) {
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
	memset(device_info, 0, sizeof device_info);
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
static void load_radio_calibration(void)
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

static void on_connect(u8 event, u8 *data, int length)
{
	connected = 1;
	bls_l2cap_requestConnParamUpdate(6, 12, 0, 400);  // 7.5-15 ms, for speed
}

static void on_disconnect(u8 event, u8 *data, int length)
{
	connected = 0;
	stream_next = stream_end = 0;
	watching_pins = 0;
}

void dump_service_init(const restore_report_t *report)
{
	static const u8 kAdvertising[] = {
		0x02, 0x01, 0x05,                  // flags: LE only, limited discoverable
		0x05, 0x09, 'K', 'W', '1', '8',    // complete name
		0x03, 0x03, 0xFF, 0x56,            // service 0x56FF
	};
	u8 mac[6];

	restore_report = report;
	update_allowed = report->state == RESTORE_FAILED && !stock_image_bootable(report);
	if (update_allowed && report->banks_known) {
		aim_updates_at_stock_bank(report);
	}
	if (update_allowed) {
		// The SDK's timer runs from the start packet to the end packet and
		// defaults to 30 s, too short for a stock-sized image. The limit is
		// 268 s, where the 16 MHz tick count wraps.
		bls_ota_setTimeout(OTA_TIMEOUT_US);
	}
	// Unknown banks: the SDK's own choice (the other bank) stands.

	choose_identity(mac);
	load_radio_calibration();
	rf_drv_init(RF_MODE_BLE_1M);

	blc_ll_initBasicMCU(mac);
	blc_ll_initAdvertising_module(mac);
	blc_ll_initSlaveRole_module();
	blc_ll_initPowerManagement_module();
	bls_att_setAttributeTable((u8 *)kAttributes);
	blc_l2cap_register_handler(blc_l2cap_packet_receive);
	bls_smp_enableParing(SMP_PARING_DISABLE_TRRIGER);

	bls_ll_setAdvData((u8 *)kAdvertising, sizeof kAdvertising);
	bls_ll_setScanRspData((u8 *)kAdvertising + 3, 6);
	bls_ll_setAdvParam(ADV_INTERVAL_30MS, ADV_INTERVAL_35MS, ADV_TYPE_CONNECTABLE_UNDIRECTED,
	                   OWN_ADDRESS_PUBLIC, 0, NULL, BLT_ENABLE_ADV_ALL, ADV_FP_NONE);
	bls_ll_setAdvEnable(1);
	rf_set_power_level_index(RF_POWER_7P9dBm);

	bls_app_registerEventCallback(BLT_EV_FLAG_CONNECT, &on_connect);
	bls_app_registerEventCallback(BLT_EV_FLAG_TERMINATE, &on_disconnect);
	bls_pm_setSuspendMask(SUSPEND_DISABLE);
	second_tick = clock_time();
}

// ---------------------------------------------------------------------------
// Main-loop work.

static void stream_flash(void)
{
	while (stream_next < stream_end && blc_ll_getTxFifoNumber() < TX_FIFO_LIMIT) {
		u8 packet[PACKET_SIZE] = {OP_READ};
		put24(packet + 1, stream_next);
		restore_read_flash(stream_next, READ_BLOCK, packet + 4);
		if (bls_att_pushNotifyData(H_REPLY, packet, PACKET_SIZE) != BLE_SUCCESS) {
			break;
		}
		stream_next += READ_BLOCK;
	}
}

static void report_pin_changes(void)
{
	u8 levels[3];
	if (probe_watch_changed(levels)) {
		u8 packet[PACKET_SIZE] = {OP_PIN_CHANGED, levels[0], levels[1], levels[2]};
		put32(packet + 4, clock_time() / CLOCK_SYS_CLOCK_1MS);
		send_reply(packet);
	}
}

static void count_idle_time(void)
{
	if (!clock_time_exceed(second_tick, 1000000)) {
		return;
	}
	second_tick = clock_time();
	idle_seconds = connected ? 0 : idle_seconds + 1;

	// Restored, and nobody came to collect the dump: go back to the stock
	// firmware rather than sit here. When stuck, stay reachable instead.
	if (restore_report->state == RESTORE_DONE && idle_seconds >= IDLE_REBOOT_S) {
		start_reboot();
	}
}

void dump_service_poll(void)
{
	if (connected) {
		stream_flash();
		if (watching_pins) {
			report_pin_changes();
		}
	}
	if (reboot_pending && clock_time_exceed(reboot_requested_at, REBOOT_DELAY_US)) {
		start_reboot();
	}
	count_idle_time();
}
