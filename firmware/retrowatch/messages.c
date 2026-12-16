// Phone notifications. See messages.h.

#include "messages.h"

#define HEADER_SEQUENCE      1
#define FIRST_TEXT_SEQUENCE  4
#define TEXT_OFFSET          3

// Latin-1 letters U+00C0 to U+00FF without their accents.
static const char kLatin1Plain[] =
	"AAAAAAACEEEEIIII"
	"DNOOOOOxOUUUUYPs"
	"aaaaaaaceeeeiiii"
	"dnooooo/ouuuuypy";

static message_t latest;
static message_t incoming;
static u8 incoming_id;
static int receiving;
static int has_latest;
static int is_new;

// UTF-8 decoding state, kept between packets: a character may be split.
static u32 code_point;
static int continuation_left;

static void append(char c)
{
	if (incoming.length < MESSAGE_MAX_TEXT) {
		incoming.text[incoming.length++] = c;
		incoming.text[incoming.length] = 0;
	}
}

static void append_code_point(u32 code)
{
	if (code >= 0x20 && code < 0x7F) {
		append((char)code);
	} else if (code == '\n' || code == '\t') {
		append(' ');
	} else if (code >= 0xC0 && code <= 0xFF) {
		append(kLatin1Plain[code - 0xC0]);
	} else if (code >= 0x80) {
		append('?');
	}
}

static void decode_byte(u8 byte)
{
	if (byte < 0x80) {
		continuation_left = 0;
		append_code_point(byte);
	} else if ((byte & 0xC0) == 0x80) {
		if (continuation_left > 0) {
			code_point = (code_point << 6) | (byte & 0x3F);
			if (--continuation_left == 0) {
				append_code_point(code_point);
			}
		}
	} else if ((byte & 0xE0) == 0xC0) {
		code_point = byte & 0x1F;
		continuation_left = 1;
	} else if ((byte & 0xF0) == 0xE0) {
		code_point = byte & 0x0F;
		continuation_left = 2;
	} else {
		code_point = byte & 0x07;
		continuation_left = 3;
	}
}

void messages_receive(const u8 *packet, int length)
{
	if (length < TEXT_OFFSET) {
		return;
	}
	u8 id = packet[1];
	u8 sequence = packet[2];

	if (sequence == HEADER_SEQUENCE) {
		incoming.type = length > 4 ? packet[4] : 0;
		incoming.length = 0;
		incoming.text[0] = 0;
		incoming_id = id;
		code_point = 0;
		continuation_left = 0;
		receiving = 1;
		return;
	}
	if (!receiving || id != incoming_id || sequence < FIRST_TEXT_SEQUENCE) {
		return;
	}
	// The text ends at the packet's end or at the first zero byte.
	for (int i = TEXT_OFFSET; i < length && packet[i] != 0; ++i) {
		decode_byte(packet[i]);
	}
	if (sequence == id) {
		latest = incoming;
		receiving = 0;
		has_latest = 1;
		is_new = 1;
	}
}

int messages_take_new(void)
{
	int was_new = is_new;
	is_new = 0;
	return was_new;
}

const message_t *messages_latest(void)
{
	return has_latest ? &latest : NULL;
}

const char *messages_type_name(u8 type)
{
	switch (type) {
	case 1:  return "CALL";
	case 2:  return "SMS";
	case 3:  return "WECHAT";
	case 5:  return "MESSENGER";
	case 7:  return "TWITTER";
	case 8:  return "WHATSAPP";
	case 11: return "REMINDER";
	case 12: return "INSTAGRAM";
	case 14: return "SNAPCHAT";
	case 15: return "GMAIL";
	case 16: return "YOUTUBE";
	case 17: return "FACEBOOK";
	case 18: return "LINKEDIN";
	case 19: return "LINE";
	case 23: return "KAKAOTALK";
	case 25: return "TELEGRAM";
	default: return "MESSAGE";
	}
}
