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

# The KW18 install over SWS (tools/swsdump/swsflash.py), on the watch's own
# flash. Needs the private original dump:
#   make test-kw18 KW18_DUMP=/path/to/kw18-flash-20261216-1934.bin
# The RetroWatch image the catalog offers, which is the one swsflash.py writes.
KW18_IMAGE = ../../$(shell awk '$$1 == "retrowatch" { print $$5 }' ../images/catalog.txt)

test-kw18:
	@test -n "$(KW18_DUMP)" || (echo "Set KW18_DUMP to the watch's original dump"; exit 1)
	@mkdir -p $(BUILD_DIR)
	cd ../../tools/swsdump && python3 swsflash.py --plan "$(KW18_DUMP)" \
		$(CURDIR)/$(BUILD_DIR)/kw18-target.bin --image $(CURDIR)/$(KW18_IMAGE) \
		--catalog $(CURDIR)/../images/catalog.txt
	gcc -std=gnu99 -O2 -Wall -Wno-unused-parameter -I ../retrowatch -I test/shim \
		-o $(BUILD_DIR)/test_kw18_install test/test_kw18_install.c
	$(BUILD_DIR)/test_kw18_install $(BUILD_DIR)/kw18-target.bin $(KW18_IMAGE) "$(KW18_DUMP)"

clean:
	rm -rf $(BUILD_DIR)

.PHONY: test test-kw18 clean
