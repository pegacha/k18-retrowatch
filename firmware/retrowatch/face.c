// Checks and draws a RetroWatch face file. See face.h and
// firmware/faces/README.md.

#include "face.h"

#include "lcd.h"

#define MAGIC_0 'R'
#define MAGIC_1 'W'
#define MAGIC_2 'F'
#define MAGIC_3 'C'
#define FORMAT_VERSION 1

#define HEADER_SIZE  16
#define ASSET_SIZE   8
#define ELEMENT_SIZE 12
#define MAX_ASSETS   32
#define MAX_FILE     (32 * 1024)
#define CRC_OFFSET   12

#define FACE_WIDTH   160
#define FACE_HEIGHT  80

enum asset_kind {
	ASSET_MASK = 1,
	ASSET_COLOUR = 2,
};

enum element_type {
	TYPE_STATIC = 1,
	TYPE_NUMBER,
	TYPE_LEVEL,
	TYPE_WEATHER,
	TYPE_INDICATOR,
	TYPE_TEMPERATURE,
};

enum source {
	SOURCE_NONE = 0,
	SOURCE_HOUR,
	SOURCE_MINUTE,
	SOURCE_SECOND,
	SOURCE_MONTH,
	SOURCE_DAY,
	SOURCE_STEPS,
	SOURCE_BATTERY,
	SOURCE_BLUETOOTH,
	SOURCE_CHARGING,
	SOURCE_COUNT,
};

#define FLAG_BLINK 0x01

#define WEATHER_ICONS 6
#define MAX_STEPS     99999
#define NOT_DRAWN     0xFFFFFFFF

// An element, as the file has it.
typedef struct {
	u8 type;
	u8 source;
	u8 x;
	u8 y;
	u8 asset;
	u8 colour;
	u8 count;
	u8 advance;
	u8 flags;
	u8 asset2;
	u8 asset3;
} element_t;

typedef struct {
	u8 kind;
	u8 glyphs;
	u8 width;
	u8 height;
	u32 offset;
} asset_t;

static const u8 *face;
static int asset_count;
static int element_count;
static int colour_count;
static u16 colours[FACE_MAX_COLOURS];
static u32 drawn[FACE_MAX_ELEMENTS];  // what each element shows now, as a key

// ---------------------------------------------------------------------------
// Reading the file.

static u32 get32(const u8 *in)
{
	return in[0] | (in[1] << 8) | ((u32)in[2] << 16) | ((u32)in[3] << 24);
}

static u32 crc32_update(u32 crc, u8 byte)
{
	crc ^= byte;
	for (int bit = 0; bit < 8; ++bit) {
		crc = (crc >> 1) ^ (0xEDB88320 & -(crc & 1));
	}
	return crc;
}

// The CRC-32 of the file with its own CRC field read as zero.
static u32 file_crc(const u8 *data, u32 size)
{
	u32 crc = 0xFFFFFFFF;
	for (u32 i = 0; i < size; ++i) {
		int in_field = i >= CRC_OFFSET && i < CRC_OFFSET + 4;
		crc = crc32_update(crc, in_field ? 0 : data[i]);
	}
	return ~crc;
}

static u16 rgb565(u32 rgb)
{
	return ((rgb >> 8) & 0xF800) | ((rgb >> 5) & 0x07E0) | ((rgb >> 3) & 0x001F);
}

static const u8 *palette_of(const u8 *data)
{
	return data + HEADER_SIZE;
}

static const u8 *assets_of(const u8 *data, int colours_in_file)
{
	return palette_of(data) + 3 * colours_in_file;
}

static void read_asset(const u8 *data, int colours_in_file, int index, asset_t *out)
{
	const u8 *in = assets_of(data, colours_in_file) + index * ASSET_SIZE;
	out->kind = in[0];
	out->glyphs = in[1];
	out->width = in[2];
	out->height = in[3];
	out->offset = get32(in + 4);
}

static void read_element(const u8 *data, int colours_in_file, int assets, int index, element_t *out)
{
	const u8 *in = assets_of(data, colours_in_file) + assets * ASSET_SIZE + index * ELEMENT_SIZE;
	out->type = in[0];
	out->source = in[1];
	out->x = in[2];
	out->y = in[3];
	out->asset = in[4];
	out->colour = in[5];
	out->count = in[6];
	out->advance = in[7];
	out->flags = in[8];
	out->asset2 = in[9];
	out->asset3 = in[10];
}

static u32 glyph_size(const asset_t *asset)
{
	if (asset->kind == ASSET_MASK) {
		return asset->width * ((asset->height + 7) / 8);
	}
	return asset->width * asset->height;
}

// The widest a temperature gets: a minus sign and two digits, or the two
// minus signs shown without weather data; then the unit.
static void temperature_extent(const asset_t *digits, const asset_t *minus, const asset_t *unit,
                               int *width, int *height)
{
	int number = minus->width + 2 * digits->width;
	if (2 * minus->width > number) {
		number = 2 * minus->width;
	}
	*width = number + unit->width;
	*height = digits->height;
	if (minus->height > *height) *height = minus->height;
	if (unit->height > *height) *height = unit->height;
}

static int digit_advance(const element_t *element, const asset_t *digits)
{
	return element->advance ? element->advance : digits->width;
}

// ---------------------------------------------------------------------------
// Checking a file.

static int check_assets(const u8 *data, u32 size, int colours_in_file, int assets, int elements)
{
	u32 tables_end = HEADER_SIZE + 3 * colours_in_file + ASSET_SIZE * assets + ELEMENT_SIZE * elements;
	for (int i = 0; i < assets; ++i) {
		asset_t asset;
		read_asset(data, colours_in_file, i, &asset);
		if (asset.kind != ASSET_MASK && asset.kind != ASSET_COLOUR) {
			return FACE_BAD_ASSET;
		}
		if (asset.glyphs == 0 || asset.width == 0 || asset.height == 0) {
			return FACE_BAD_ASSET;
		}
		// Every number here is small enough that the sum can't wrap.
		if (asset.offset < tables_end || asset.offset > size
		    || glyph_size(&asset) * asset.glyphs > size - asset.offset) {
			return FACE_BAD_ASSET;
		}
	}
	return FACE_OK;
}

static int fits(int x, int y, int width, int height)
{
	return x + width <= FACE_WIDTH && y + height <= FACE_HEIGHT;
}

static int check_element(const u8 *data, int colours_in_file, int assets, const element_t *e)
{
	if (e->asset >= assets || e->colour >= colours_in_file) {
		return FACE_BAD_ELEMENT;
	}
	asset_t first;
	read_asset(data, colours_in_file, e->asset, &first);
	int glyph_needed;
	int width = first.width;
	int height = first.height;

	switch (e->type) {
	case TYPE_STATIC:
		glyph_needed = e->count + 1;
		break;
	case TYPE_NUMBER:
		if (e->source == SOURCE_NONE || e->source > SOURCE_BATTERY
		    || e->count == 0 || e->count > 5) {
			return FACE_BAD_ELEMENT;
		}
		glyph_needed = 10;
		width = (e->count - 1) * digit_advance(e, &first) + first.width;
		break;
	case TYPE_LEVEL:
		if (e->source == SOURCE_NONE || e->source >= SOURCE_COUNT || e->count == 0) {
			return FACE_BAD_ELEMENT;
		}
		glyph_needed = e->count;
		break;
	case TYPE_WEATHER:
		glyph_needed = WEATHER_ICONS;
		break;
	case TYPE_INDICATOR:
		if (e->source == SOURCE_NONE || e->source >= SOURCE_COUNT) {
			return FACE_BAD_ELEMENT;
		}
		glyph_needed = 1;
		break;
	case TYPE_TEMPERATURE: {
		if (e->asset2 >= assets || e->asset3 >= assets) {
			return FACE_BAD_ELEMENT;
		}
		asset_t minus, unit;
		read_asset(data, colours_in_file, e->asset2, &minus);
		read_asset(data, colours_in_file, e->asset3, &unit);
		if (minus.kind != ASSET_MASK || unit.kind != ASSET_MASK || unit.glyphs < 2) {
			return FACE_BAD_ELEMENT;
		}
		temperature_extent(&first, &minus, &unit, &width, &height);
		glyph_needed = 10;
		break;
	}
	default:
		return FACE_BAD_ELEMENT;
	}

	if (first.glyphs < glyph_needed) {
		return FACE_BAD_ELEMENT;
	}
	if (e->type != TYPE_WEATHER && e->type != TYPE_STATIC && first.kind != ASSET_MASK) {
		return FACE_BAD_ELEMENT;
	}
	return fits(e->x, e->y, width, height) ? FACE_OK : FACE_OFF_SCREEN;
}

static int check_file(const u8 *data, u32 size)
{
	if (size < HEADER_SIZE || data[0] != MAGIC_0 || data[1] != MAGIC_1
	    || data[2] != MAGIC_2 || data[3] != MAGIC_3 || data[4] != FORMAT_VERSION) {
		return FACE_BAD_HEADER;
	}
	int assets = data[5];
	int elements = data[6];
	int colours_in_file = data[7];
	if (assets < 1 || assets > MAX_ASSETS || elements < 1 || elements > FACE_MAX_ELEMENTS
	    || colours_in_file < 2 || colours_in_file > FACE_MAX_COLOURS
	    || get32(data + 8) != size || size > MAX_FILE
	    || (u32)(HEADER_SIZE + 3 * colours_in_file + ASSET_SIZE * assets + ELEMENT_SIZE * elements) > size) {
		return FACE_BAD_HEADER;
	}
	if (file_crc(data, size) != get32(data + CRC_OFFSET)) {
		return FACE_BAD_CRC;
	}

	int result = check_assets(data, size, colours_in_file, assets, elements);
	for (int i = 0; result == FACE_OK && i < elements; ++i) {
		element_t element;
		read_element(data, colours_in_file, assets, i, &element);
		result = check_element(data, colours_in_file, assets, &element);
	}
	return result;
}

int face_load(const u8 *data, u32 size)
{
	int result = check_file(data, size);
	if (result != FACE_OK) {
		return result;
	}
	face = data;
	asset_count = data[5];
	element_count = data[6];
	colour_count = data[7];
	const u8 *palette = palette_of(data);
	for (int i = 0; i < colour_count; ++i) {
		colours[i] = rgb565(palette[3 * i] << 16 | palette[3 * i + 1] << 8 | palette[3 * i + 2]);
	}
	memset(drawn, 0xFF, sizeof drawn);
	return FACE_OK;
}

int face_set_colour(int index, u32 rgb)
{
	if (!face || index < 0 || index >= colour_count) {
		return 0;
	}
	colours[index] = rgb565(rgb);
	memset(drawn, 0xFF, sizeof drawn);
	return 1;
}

int face_colour_count(void)
{
	return face ? colour_count : 0;
}

u16 face_background(void)
{
	return face ? colours[0] : LCD_BLACK;
}

// ---------------------------------------------------------------------------
// Drawing.

static void draw_glyph(const asset_t *asset, int glyph, int x, int y, u16 colour)
{
	const u8 *data = face + asset->offset + glyph * glyph_size(asset);
	if (asset->kind == ASSET_MASK) {
		lcd_draw_mask(x, y, asset->width, asset->height, data, colour, colours[0]);
	} else {
		lcd_draw_rgb332(x, y, asset->width, asset->height, data, colours[0]);
	}
}

// The phone's weather code to one of the six icons, as the stock firmware
// maps it: sun, fog, rain, snow, cloud, partly cloudy.
static int weather_icon(int code)
{
	if (code == 1) return 0;
	if (code == 12) return 1;
	if (code >= 3 && code <= 6) return 2;
	if (code >= 7 && code <= 9) return 3;
	if (code == 2) return 4;
	return 5;
}

static u32 source_value(int source, const face_values_t *v)
{
	switch (source) {
	case SOURCE_HOUR:      return v->hour;
	case SOURCE_MINUTE:    return v->minute;
	case SOURCE_SECOND:    return v->second;
	case SOURCE_MONTH:     return v->month;
	case SOURCE_DAY:       return v->day;
	case SOURCE_STEPS:     return v->steps > MAX_STEPS ? MAX_STEPS : v->steps;
	case SOURCE_BATTERY:   return v->battery > 100 ? 100 : v->battery;
	case SOURCE_BLUETOOTH: return v->bluetooth != 0;
	case SOURCE_CHARGING:  return v->charging != 0;
	default:               return 0;
	}
}

// The temperature in the unit shown, rounded to the nearest degree.
static int shown_temperature(const face_values_t *v)
{
	if (!v->fahrenheit) {
		return v->celsius;
	}
	int fifths = v->celsius * 9 + 160;  // degrees F times 5
	return fifths >= 0 ? (fifths + 2) / 5 : -((-fifths + 2) / 5);
}

// A key for what the element shows: it's redrawn only when the key changes.
static u32 element_key(const element_t *e, const face_values_t *v)
{
	switch (e->type) {
	case TYPE_STATIC:
		return (e->flags & FLAG_BLINK) ? v->second % 2 == 0 : 1;
	case TYPE_NUMBER:
		return source_value(e->source, v);
	case TYPE_LEVEL: {
		u32 glyph = source_value(e->source, v) * e->count / 100;
		return glyph >= e->count ? (u32)e->count - 1 : glyph;
	}
	case TYPE_WEATHER:
		return weather_icon(v->weather);
	case TYPE_INDICATOR:
		return source_value(e->source, v);
	case TYPE_TEMPERATURE:
		if (!v->has_weather) {
			return 0x10000 | v->fahrenheit;
		}
		return (u32)(shown_temperature(v) & 0xFFFF) << 1 | v->fahrenheit;
	default:
		return 0;
	}
}

static void draw_number(const element_t *e, const asset_t *digits, u32 value, u16 colour)
{
	int advance = digit_advance(e, digits);
	for (int place = e->count - 1, x = e->x; place >= 0; --place, x += advance) {
		u32 power = 1;
		for (int i = 0; i < place; ++i) {
			power *= 10;
		}
		draw_glyph(digits, value / power % 10, x, e->y, colour);
	}
}

// A minus sign if below zero, one or two digits, then the unit; two minus
// signs for the number without weather data. The rest of the widest text's
// space is cleared.
static void draw_temperature(const element_t *e, const asset_t *digits, const face_values_t *v, u16 colour)
{
	asset_t minus, unit;
	read_asset(face, colour_count, e->asset2, &minus);
	read_asset(face, colour_count, e->asset3, &unit);

	int x = e->x;
	if (!v->has_weather) {
		draw_glyph(&minus, 0, x, e->y, colour);
		x += minus.width;
		draw_glyph(&minus, 0, x, e->y, colour);
		x += minus.width;
	} else {
		int value = shown_temperature(v);
		if (value < 0) {
			draw_glyph(&minus, 0, x, e->y, colour);
			x += minus.width;
			value = -value;
		}
		value %= 100;
		if (value >= 10) {
			draw_glyph(digits, value / 10, x, e->y, colour);
			x += digits->width;
		}
		draw_glyph(digits, value % 10, x, e->y, colour);
		x += digits->width;
	}
	draw_glyph(&unit, v->fahrenheit ? 1 : 0, x, e->y, colour);
	x += unit.width;

	int widest, height;
	temperature_extent(digits, &minus, &unit, &widest, &height);
	lcd_fill_rect(x, e->y, e->x + widest - x, height, colours[0]);
}

static void draw_element(const element_t *e, u32 key, const face_values_t *v)
{
	asset_t asset;
	read_asset(face, colour_count, e->asset, &asset);
	u16 colour = colours[e->colour];

	switch (e->type) {
	case TYPE_STATIC:
		if (key) {
			draw_glyph(&asset, e->count, e->x, e->y, colour);
		} else {
			lcd_fill_rect(e->x, e->y, asset.width, asset.height, colours[0]);
		}
		break;
	case TYPE_NUMBER:
		draw_number(e, &asset, key, colour);
		break;
	case TYPE_LEVEL:
	case TYPE_WEATHER:
		draw_glyph(&asset, key, e->x, e->y, colour);
		break;
	case TYPE_INDICATOR:
		if (key) {
			draw_glyph(&asset, 0, e->x, e->y, colour);
		} else {
			lcd_fill_rect(e->x, e->y, asset.width, asset.height, colours[0]);
		}
		break;
	case TYPE_TEMPERATURE:
		draw_temperature(e, &asset, v, colour);
		break;
	}
}

void face_draw(const face_values_t *values, int everything)
{
	if (!face) {
		return;
	}
	for (int i = 0; i < element_count; ++i) {
		element_t element;
		read_element(face, colour_count, asset_count, i, &element);
		u32 key = element_key(&element, values);
		if (everything || key != drawn[i]) {
			draw_element(&element, key, values);
			drawn[i] = key;
		}
	}
}
