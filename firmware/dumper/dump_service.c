// The dumper's Bluetooth side. See dump_service.h and README.md.

#include "dump_service.h"

#include "drivers.h"
#include "factory_data.h"
#include "maintenance.h"
#include "probe.h"
#include "stack/ble/ble.h"
#include "update_gate.h"

#define PACKET_SIZE         20      // every packet on 0x33F4, as the watch sends them
#define IDLE_REBOOT_S       600     // restored and nobody connects: back to stock

// The dumper's own commands; status, read, CRC, restart and chip IDs are the
// shared maintenance commands (common/maintenance.h).
enum opcode {
	OP_TIME_SYNC   = 0x01,
	OP_DEVICE_INFO = 0x0C,
	OP_PINS        = 0x64,
	OP_PIN_WATCH   = 0x65,
	OP_I2C_SCAN    = 0x66,
	OP_I2C_READ    = 0x67,
	OP_ANALOG_READ = 0x68,
	OP_PIN_CHANGED = 0x6A,  // sent by the watch only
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
	// Telink update, only live when the dumper is stuck (common/update_gate.h)
	{3, ATT_PERMISSIONS_READ, 2, 16, (u8 *)&kPrimaryServiceUuid, (u8 *)kOtaServiceUuid, 0, 0},
	{0, ATT_PERMISSIONS_READ, 2, sizeof kOtaDecl, (u8 *)&kCharacteristicUuid, (u8 *)kOtaDecl, 0, 0},
	{0, ATT_PERMISSIONS_RDWR, 16, sizeof ota_value, (u8 *)kOtaDataUuid, &ota_value, on_ota_write, otaRead},
};

// ---------------------------------------------------------------------------
// State.

static const restore_report_t *restore_report;
static u8 device_info[PACKET_SIZE];
static int connected;
static int watching_pins;

static u32 second_tick;
static u32 idle_seconds;

// ---------------------------------------------------------------------------
// Replies.

static void put32(u8 *out, u32 value)
{
	out[0] = value;
	out[1] = value >> 8;
	out[2] = value >> 16;
	out[3] = value >> 24;
}

static int send_packet(const u8 *packet)
{
	return bls_att_pushNotifyData(H_REPLY, (u8 *)packet, PACKET_SIZE) == BLE_SUCCESS;
}

static void send_reply(const u8 *packet)
{
	send_packet(packet);
}

// ---------------------------------------------------------------------------
// Commands.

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
		maintenance_send_failure(OP_I2C_SCAN, error);
		return;
	}
	packet[1] = count;
	send_reply(packet);
}

static void reply_i2c_read(const u8 *args)
{
	u8 length = args[4];
	if (length == 0 || length > PACKET_SIZE - 4) {
		maintenance_send_failure(OP_I2C_READ, PROBE_ERR_BAD_PIN);
		return;
	}
	u8 packet[PACKET_SIZE] = {OP_I2C_READ, args[2], args[3], length};
	int error = probe_i2c_read(args[0], args[1], args[2], args[3], packet + 4, length);
	if (error != PROBE_OK) {
		maintenance_send_failure(OP_I2C_READ, error);
		return;
	}
	send_reply(packet);
}

static void reply_analog_read(const u8 *args)
{
	u8 start = args[0];
	u8 count = args[1];
	if (count == 0 || count > PACKET_SIZE - 3) {
		maintenance_send_failure(OP_ANALOG_READ, 1);
		return;
	}
	u8 packet[PACKET_SIZE] = {OP_ANALOG_READ, start, count};
	for (int i = 0; i < count; ++i) {
		packet[3 + i] = analog_read((u8)(start + i));
	}
	send_reply(packet);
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
	case OP_PINS:        reply_pins(); break;
	case OP_PIN_WATCH:   set_pin_watch(args[0]); break;
	case OP_I2C_SCAN:    reply_i2c_scan(args); break;
	case OP_I2C_READ:    reply_i2c_read(args); break;
	case OP_ANALOG_READ: reply_analog_read(args); break;
	default:
		if (maintenance_handle(data, length)) {
			break;
		}
		if (data[0] >= OUR_OPCODES_FIRST && data[0] < OP_FAILED_BIT) {
			maintenance_send_failure(data[0], 0);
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

// ---------------------------------------------------------------------------
// Set-up.

static void on_connect(u8 event, u8 *data, int length)
{
	connected = 1;
	bls_l2cap_requestConnParamUpdate(6, 12, 0, 400);  // 7.5-15 ms, for speed
}

static void on_disconnect(u8 event, u8 *data, int length)
{
	connected = 0;
	maintenance_stop();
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
	update_gate_init(report);
	maintenance_init(report, send_packet);

	factory_choose_identity(mac, device_info);
	factory_load_radio_calibration();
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
		maintenance_poll();
		if (watching_pins) {
			report_pin_changes();
		}
	}
	maintenance_poll_reboot();
	count_idle_time();
}
