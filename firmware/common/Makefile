# Host tests for the code every KW18 image shares (plain gcc and Python, no
# SDK needed). The images themselves are built in firmware/dumper and
# firmware/retrowatch, whose Makefiles take the sources from here.

BUILD_DIR = _build

test:
	@mkdir -p $(BUILD_DIR)
	gcc -std=gnu99 -O2 -Wall -Wno-unused-parameter -I test/shim -o $(BUILD_DIR)/test_restore test/test_restore.c
	$(BUILD_DIR)/test_restore
	gcc -std=gnu99 -O2 -Wall -Wno-unused-parameter -I test/shim -o $(BUILD_DIR)/test_update_path test/test_update_path.c
	$(BUILD_DIR)/test_update_path

clean:
	rm -rf $(BUILD_DIR)

.PHONY: test clean
