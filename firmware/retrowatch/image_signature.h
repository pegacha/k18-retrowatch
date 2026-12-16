// This image's signature, which common/restore.c looks for in flash to learn
// which bank the boot ROM started. The last bytes are random.
#pragma once

#define IMAGE_SIGNATURE { \
	'K', 'W', '1', '8', '-', 'r', 'e', 't', 'r', 'o', '-', \
	0xe5, 0x3a, 0xe2, 0x1b, 0x64, \
}
