// This image's signature, which common/restore.c looks for in flash to learn
// which bank the boot ROM started. The last bytes are random.
#pragma once

#define IMAGE_SIGNATURE { \
	'K', 'W', '1', '8', '-', 'd', 'u', 'm', 'p', 'e', 'r', '-', \
	0x5e, 0xa3, 0x71, 0x0c, \
}
