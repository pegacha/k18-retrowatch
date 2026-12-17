// SWS flash tool for Telink TLSR8232 chips, running on an M5StickS3.
//
// The StickS3 talks to the watch's SWS (single wire slave) debug pin and
// reads its flash, and on request erases and programs it. PC scripts
// (../swsdump.py reads, ../swsflash.py writes) send commands over USB.
// It only writes the few chip registers needed to halt the CPU and drive
// the flash's SPI bus. The flash commands it sends are read, read ID, read
// status, write enable, 4 KB sector erase and page program: never a
// status-register write (the protection bits) or a whole-chip erase.
//
// Wiring:
//   GND        -> watch GND
//   G1         -> SWS (TLSR8232 pin 1). A 330 Ohm to 1 kOhm resistor in
//                 series is safer but not required.
//   G10        -> RESETB (TLSR8232 pin 26 on the 32-pin chip), optional
// Nothing else: the watch runs on its own battery.
//
// The wire protocol follows what pvvx, rbaron and David Given worked out
// (pvvx/TlsrTools, rbaron/m6-reveng, davidgiven/telinkdebugger):
// - The master sends 9-bit words, most significant bit first. Bit 8 marks a
//   command word (0x5A starts a transfer, 0xFF ends it); data words have it
//   clear.
// - A 1 bit is a long low pulse followed by a short high one; a 0 bit is a
//   short low pulse followed by a long high one (1:4). Each word ends with a
//   short low pulse.
// - To read a byte, the master holds the line low for a moment and lets go.
//   The slave then sends 8 bits the same way, followed by an end pulse.
// - A transfer is: 0x5A, address high, address low, 0x00 (write) or 0x80
//   (read), the data bytes (or read slots), then 0xFF.
//
// Commands (one per line, every reply ends with a line starting OK or ERR):
//   connect            reset the watch, halt its CPU, find a working speed
//   id                 read the chip ID (0x5316 for the TLSR8232)
//   flashid            read the flash's JEDEC ID
//   flashstatus        read the flash's status register (bits 2-4 protect blocks)
//   read ADDR LEN      read LEN (1-256) flash bytes from hex address ADDR
//   erase ADDR         erase the 4 KB flash sector at hex address ADDR
//   write ADDR HEX     program 1-256 bytes (as hex) at ADDR, inside one
//                      256-byte page; the page must have been erased
//   unit NS            set the length of a short pulse, in nanoseconds
//   speed N            set the chip's reply speed register (2-126)
//   probe              watch the SWS line, then show the raw reply to an ID read
//   run                let the watch's CPU run again
//   reset              restart the watch
//   version            print the firmware version
//
// The screen shows what it's doing. At start-up it also prints a line
// starting "# swsdump-sticks3" with the reason for the last restart, so the PC
// can tell when it crashed.

#include <Arduino.h>
#include "driver/gpio.h"
#include "esp_cpu.h"
#include "esp_system.h"
#include "soc/gpio_reg.h"

// Tell M5Unified which board this is (26 = StickS3), so it doesn't probe pins
// to find out: G1 is wired to the watch. Needs M5Unified 0.3.1 or newer.
#define BOARD_ID 26
#include <M5Unified.h>

namespace {

constexpr char kVersion[] = "swsdump-sticks3 5";

constexpr gpio_num_t kSwsPin = GPIO_NUM_1;  // Hat header
constexpr gpio_num_t kResetPin = GPIO_NUM_10;  // Grove, white wire
constexpr uint32_t kSwsMask = 1UL << kSwsPin;

// Chip registers, as seen through SWS.
constexpr uint16_t kRegSpiData = 0x000C;     // flash SPI data
constexpr uint16_t kRegSpiControl = 0x000D;  // bit 0: chip select (1 = idle)
constexpr uint16_t kRegSoftReset = 0x006F;   // bit 5 resets the whole chip
constexpr uint16_t kRegChipId = 0x007E;      // 2 bytes, little-endian
constexpr uint16_t kRegSwsSpeed = 0x00B2;    // slave clocks per bit
constexpr uint16_t kRegSwsMode = 0x00B3;     // 0x80 during flash reads, as the LT715 tool does
constexpr uint16_t kRegCpuState = 0x0602;    // 0x05 halts the CPU, 0x88 runs it
constexpr uint16_t kRegTimerControl = 0x0620;  // 4 bytes; 0 stops the watchdog

constexpr uint16_t kExpectedChipId = 0x5316;  // TLSR8232

constexpr uint8_t kFlashRead = 0x03;
constexpr uint8_t kFlashReadId = 0x9F;
constexpr uint8_t kFlashReadStatus = 0x05;  // bit 0: busy
constexpr uint8_t kFlashWriteEnable = 0x06;
constexpr uint8_t kFlashSectorErase = 0x20;  // 4 KB
constexpr uint8_t kFlashPageProgram = 0x02;  // up to 256 bytes, inside one page

constexpr uint32_t kSectorSize = 0x1000;
constexpr uint32_t kPageSize = 0x100;
constexpr uint32_t kEraseTimeoutMs = 1000;   // datasheets give 300 ms at most
constexpr uint32_t kProgramTimeoutMs = 50;   // and 5 ms

constexpr uint16_t kCommandWord = 0x100;
constexpr uint8_t kStartTransfer = 0x5A;
constexpr uint8_t kEndTransfer = 0xFF;
constexpr uint8_t kWriteFlag = 0x00;
constexpr uint8_t kReadFlag = 0x80;

constexpr size_t kMaxReadLength = 256;
constexpr size_t kMaxLineLength = 600;  // a write: address and 256 bytes as hex
constexpr uint32_t kConnectTimeoutMs = 30000;
constexpr uint32_t kProgressIntervalMs = 2000;
constexpr uint32_t kFlashSize = 0x80000;  // TLSR8232F512, for the progress bar

// Pulse timing, in CPU cycles. Set up in setup() from the CPU clock.
uint32_t cyclesPerMicrosecond = 240;
uint32_t shortPulse = 96;       // 400 ns, as telinkdebugger uses
uint32_t firstReplyTimeout = 96000;  // 400 us: longest wait for a reply to start
uint32_t replyTimeout = 48000;       // 200 us: longest wait between reply edges

portMUX_TYPE wireLock = portMUX_INITIALIZER_UNLOCKED;

// ---------------------------------------------------------------------------
// Screen.

enum class Tone { kNormal, kGood, kBad };

void showStatus(const char* title, const String& detail, Tone tone = Tone::kNormal) {
  uint16_t titleColor = TFT_WHITE;
  if (tone == Tone::kGood) {
    titleColor = TFT_GREEN;
  } else if (tone == Tone::kBad) {
    titleColor = TFT_RED;
  }
  M5.Display.fillScreen(TFT_BLACK);
  M5.Display.setTextSize(3);
  M5.Display.setTextColor(titleColor, TFT_BLACK);
  M5.Display.setCursor(0, 6);
  M5.Display.println(title);
  M5.Display.setTextSize(2);
  M5.Display.setTextColor(TFT_LIGHTGREY, TFT_BLACK);
  M5.Display.setCursor(0, 44);
  M5.Display.print(detail);
}

const char* restartReason() {
  switch (esp_reset_reason()) {
    case ESP_RST_POWERON: return "power on";
    case ESP_RST_SW: return "software";
    case ESP_RST_PANIC: return "crash";
    case ESP_RST_INT_WDT: return "interrupt watchdog";
    case ESP_RST_TASK_WDT: return "task watchdog";
    case ESP_RST_WDT: return "watchdog";
    case ESP_RST_BROWNOUT: return "brownout";
    case ESP_RST_USB: return "USB";
    default: return "other";
  }
}

// ---------------------------------------------------------------------------
// Pin control. Register writes keep the timing tight; these run with
// interrupts off, so they live in IRAM.

IRAM_ATTR inline uint32_t now() {
  return esp_cpu_get_cycle_count();
}

IRAM_ATTR inline void waitUntil(uint32_t time) {
  while (static_cast<int32_t>(now() - time) < 0) {
  }
}

IRAM_ATTR inline void driveLow() {
  REG_WRITE(GPIO_OUT_W1TC_REG, kSwsMask);
  REG_WRITE(GPIO_ENABLE_W1TS_REG, kSwsMask);
}

IRAM_ATTR inline void driveHigh() {
  REG_WRITE(GPIO_OUT_W1TS_REG, kSwsMask);
  REG_WRITE(GPIO_ENABLE_W1TS_REG, kSwsMask);
}

IRAM_ATTR inline void release() {
  REG_WRITE(GPIO_ENABLE_W1TC_REG, kSwsMask);
}

IRAM_ATTR inline bool lineIsHigh() {
  return REG_READ(GPIO_IN_REG) & kSwsMask;
}

// Waits for the line to reach `high`. Returns false after `timeout` cycles.
IRAM_ATTR bool waitForLevel(bool high, uint32_t timeout) {
  uint32_t start = now();
  while (lineIsHigh() != high) {
    if (now() - start > timeout) {
      return false;
    }
  }
  return true;
}

// ---------------------------------------------------------------------------
// Bits and words.

IRAM_ATTR void sendWord(uint16_t word) {
  uint32_t time = now();
  driveHigh();
  time += shortPulse;
  waitUntil(time);

  for (int bit = 8; bit >= 0; --bit) {
    bool one = word & (1 << bit);
    driveLow();
    time += one ? 4 * shortPulse : shortPulse;
    waitUntil(time);
    driveHigh();
    time += one ? shortPulse : 4 * shortPulse;
    waitUntil(time);
  }

  // End of word: one short low pulse.
  driveLow();
  time += shortPulse;
  waitUntil(time);
  driveHigh();
  time += 4 * shortPulse;
  waitUntil(time);
  release();
}

// Asks the slave for one byte. Returns the byte, or -1 if the reply was
// missing or unreadable.
IRAM_ATTR int receiveByte() {
  // Hold the line low to ask for the byte, then let it go.
  uint32_t time = now();
  driveLow();
  time += 5 * shortPulse;
  waitUntil(time);
  driveHigh();
  time += cyclesPerMicrosecond / 4;  // a quick push up, then the pull-up holds it
  waitUntil(time);
  release();

  // The line can still read low for a moment after it's let go: wait for it
  // to rise, so that isn't taken for the start of a bit.
  if (!waitForLevel(true, replyTimeout)) {
    return -1;
  }

  // Record the slave's pulses: 8 data bits, then usually an end pulse.
  constexpr int kMaxPulses = 9;
  uint32_t fallTimes[kMaxPulses];
  uint32_t riseTimes[kMaxPulses];
  int pulses = 0;
  while (pulses < kMaxPulses) {
    if (!waitForLevel(false, pulses == 0 ? firstReplyTimeout : replyTimeout)) {
      break;
    }
    fallTimes[pulses] = now();
    if (!waitForLevel(true, replyTimeout)) {
      return -1;  // stuck low
    }
    riseTimes[pulses] = now();
    ++pulses;
  }
  if (pulses < 8) {
    return -1;
  }

  // A bit is a 1 when its low part is longer than half a bit period.
  uint32_t period = (fallTimes[pulses - 1] - fallTimes[0]) / (pulses - 1);
  int value = 0;
  for (int bit = 0; bit < 8; ++bit) {
    uint32_t lowTime = riseTimes[bit] - fallTimes[bit];
    value = (value << 1) | (lowTime > period / 2 ? 1 : 0);
  }
  return value;
}

// ---------------------------------------------------------------------------
// Register access. The transfers run with interrupts off, so they live in
// IRAM too: a flash cache miss mid-transfer would stretch the pulses.

// The only registers this firmware may write. Everything else on the chip,
// RAM and flash included, stays untouched.
bool mayWrite(uint16_t address, size_t length) {
  for (size_t i = 0; i < length; ++i) {
    uint16_t reg = address + i;
    bool allowed = reg == kRegSpiData || reg == kRegSpiControl || reg == kRegSoftReset ||
                   reg == kRegSwsSpeed || reg == kRegSwsMode || reg == kRegCpuState ||
                   (reg >= kRegTimerControl && reg < kRegTimerControl + 4);
    if (!allowed) {
      return false;
    }
  }
  return true;
}

IRAM_ATTR void writeRegisters(uint16_t address, const uint8_t* data, size_t length) {
  if (!mayWrite(address, length)) {
    Serial.printf("# refused write to %04X\n", address);
    return;
  }
  portENTER_CRITICAL(&wireLock);
  sendWord(kCommandWord | kStartTransfer);
  sendWord(address >> 8);
  sendWord(address & 0xFF);
  sendWord(kWriteFlag);
  for (size_t i = 0; i < length; ++i) {
    sendWord(data[i]);
  }
  sendWord(kCommandWord | kEndTransfer);
  portEXIT_CRITICAL(&wireLock);
}

void writeRegister(uint16_t address, uint8_t value) {
  writeRegisters(address, &value, 1);
}

IRAM_ATTR bool readRegisters(uint16_t address, uint8_t* data, size_t length) {
  bool ok = true;
  portENTER_CRITICAL(&wireLock);
  sendWord(kCommandWord | kStartTransfer);
  sendWord(address >> 8);
  sendWord(address & 0xFF);
  sendWord(kReadFlag);
  for (size_t i = 0; i < length && ok; ++i) {
    int value = receiveByte();
    if (value < 0) {
      ok = false;
    } else {
      data[i] = value;
    }
  }
  sendWord(kCommandWord | kEndTransfer);
  portEXIT_CRITICAL(&wireLock);
  return ok;
}

bool readChipId(uint16_t* id) {
  uint8_t bytes[2];
  if (!readRegisters(kRegChipId, bytes, 2)) {
    return false;
  }
  *id = bytes[0] | (bytes[1] << 8);
  return true;
}

void haltCpu() {
  writeRegister(kRegCpuState, 0x05);
}

void stopWatchdog() {
  const uint8_t zeros[4] = {0, 0, 0, 0};
  writeRegisters(kRegTimerControl, zeros, 4);
}

// ---------------------------------------------------------------------------
// Flash access, through the chip's own SPI controller.

// Selecting deselects first: if the last deselect was lost to a glitch on
// the wire, the new command mustn't run on as part of the one before.
void selectFlash(bool selected) {
  writeRegister(kRegSpiControl, 0x01);
  if (selected) {
    writeRegister(kRegSpiControl, 0x00);
  }
}

// Sends `command` (and an address, if `withAddress`), then clocks in
// `length` bytes.
bool runFlashCommand(uint8_t command, bool withAddress, uint32_t address, uint8_t* data,
                     size_t length) {
  if (command != kFlashRead && command != kFlashReadId && command != kFlashReadStatus) {
    return false;
  }
  selectFlash(true);
  writeRegister(kRegSpiData, command);
  if (withAddress) {
    writeRegister(kRegSpiData, (address >> 16) & 0xFF);
    writeRegister(kRegSpiData, (address >> 8) & 0xFF);
    writeRegister(kRegSpiData, address & 0xFF);
  }
  writeRegister(kRegSwsMode, 0x80);

  bool ok = true;
  for (size_t i = 0; i < length && ok; ++i) {
    writeRegister(kRegSpiData, 0xFF);  // clocks one byte in from the flash
    ok = readRegisters(kRegSpiData, &data[i], 1);
  }

  writeRegister(kRegSwsMode, 0x00);
  selectFlash(false);
  return ok;
}

// Waits until the flash has finished an erase or a program.
bool waitWhileFlashBusy(uint32_t timeoutMs) {
  uint32_t start = millis();
  while (millis() - start < timeoutMs) {
    uint8_t status = 0;
    if (runFlashCommand(kFlashReadStatus, false, 0, &status, 1) && (status & 0x01) == 0) {
      return true;
    }
  }
  return false;
}

void sendFlashCommandByte(uint8_t command) {
  selectFlash(true);
  writeRegister(kRegSpiData, command);
  selectFlash(false);
}

// Erases a sector or programs a page: write enable, the command with its
// address and data, then a wait until the flash is done. Only these two
// write commands exist here.
bool runFlashWrite(uint8_t command, uint32_t address, const uint8_t* data, size_t length,
                   uint32_t timeoutMs) {
  if (command != kFlashSectorErase && command != kFlashPageProgram) {
    return false;
  }
  sendFlashCommandByte(kFlashWriteEnable);
  selectFlash(true);
  writeRegister(kRegSpiData, command);
  writeRegister(kRegSpiData, (address >> 16) & 0xFF);
  writeRegister(kRegSpiData, (address >> 8) & 0xFF);
  writeRegister(kRegSpiData, address & 0xFF);
  for (size_t i = 0; i < length; ++i) {
    writeRegister(kRegSpiData, data[i]);
  }
  selectFlash(false);  // the flash starts the erase or program here
  return waitWhileFlashBusy(timeoutMs);
}

// ---------------------------------------------------------------------------
// Connecting.

void pulseReset() {
  gpio_set_level(kResetPin, 0);
  delay(20);
  gpio_set_level(kResetPin, 1);
}

const char* lineLevel() {
  return lineIsHigh() ? "high" : "low";
}

void reportConnectProgress(uint32_t seconds, uint32_t attempts) {
  Serial.printf("# %lu s, %lu tries, SWS line %s\n", seconds, attempts, lineLevel());
  showStatus("Connecting", String(seconds) + " s, " + attempts + " tries\nSWS line " + lineLevel() +
                               "\n\nPress the watch's\nbutton");
}

// Keeps halting the CPU until the chip ID reads back. Works right after a
// reset, and also without the reset wire: SWS is off while the chip sleeps,
// but the watch wakes often (button presses, Bluetooth), and one halt that
// lands while it's awake keeps it awake.
bool haltUntilIdReads(uint16_t* id, uint32_t timeoutMs) {
  uint32_t start = millis();
  uint32_t lastReport = start;
  uint32_t attempts = 0;
  while (millis() - start < timeoutMs) {
    haltCpu();
    ++attempts;
    if (readChipId(id) && *id == kExpectedChipId) {
      return true;
    }
    if (millis() - lastReport >= kProgressIntervalMs) {
      lastReport = millis();
      reportConnectProgress((lastReport - start) / 1000, attempts);
    }
    if (attempts % 100 == 0) {
      delay(1);  // let the system's own tasks run
    }
  }
  return false;
}

// Tries the chip's default reply speed first, then every speed setting.
bool findWorkingSpeed(uint16_t* id) {
  if (readChipId(id) && *id == kExpectedChipId) {
    return true;
  }
  Serial.println("# trying other reply speeds");
  showStatus("Connecting", "Trying other\nreply speeds");
  for (uint8_t speed = 2; speed <= 0x7E; ++speed) {
    writeRegister(kRegSwsSpeed, speed);
    if (readChipId(id) && *id == kExpectedChipId) {
      Serial.printf("# reply speed %u\n", speed);
      return true;
    }
  }
  return false;
}

void connectToChip() {
  Serial.printf("# SWS line is %s before connecting\n", lineLevel());
  showStatus("Connecting", String("SWS line ") + lineLevel());
  pulseReset();
  uint16_t id = 0;
  if (!haltUntilIdReads(&id, kConnectTimeoutMs) && !findWorkingSpeed(&id)) {
    Serial.printf("ERR no reply from the chip (last ID read: %04X)\n", id);
    showStatus("No reply", "Check GND and the\nSWS wire (chip\npin 1)", Tone::kBad);
    return;
  }
  stopWatchdog();
  Serial.printf("OK connected, chip ID %04X\n", id);
  showStatus("Connected", String("Chip ID ") + String(id, HEX), Tone::kGood);
}

// ---------------------------------------------------------------------------
// Probing: raw views of the SWS line, for when connecting fails.

float toMicroseconds(uint32_t cycles) {
  return static_cast<float>(cycles) / cyclesPerMicrosecond;
}

// Watches the line without driving it. Shows whether the watch holds it low,
// drives it like an ordinary pin, or leaves it to the pull-ups.
void listenToLine(uint32_t milliseconds) {
  release();
  const uint32_t duration = milliseconds * 1000 * cyclesPerMicrosecond;
  const uint32_t start = now();
  uint32_t lastChange = start;
  uint32_t lastPause = millis();
  bool level = lineIsHigh();
  uint32_t highTime = 0;
  uint32_t changes = 0;
  uint32_t shortest = UINT32_MAX;
  uint32_t longestLow = 0;

  while (now() - start < duration) {
    if (lineIsHigh() != level) {
      uint32_t time = now();
      uint32_t length = time - lastChange;
      if (level) {
        highTime += length;
      } else {
        longestLow = max(longestLow, length);
      }
      shortest = min(shortest, length);
      level = !level;
      lastChange = time;
      ++changes;
    }
    if (millis() - lastPause >= 100) {
      delay(1);  // let the system's own tasks run
      lastPause = millis();
    }
  }
  uint32_t last = now() - lastChange;
  if (level) {
    highTime += last;
  } else {
    longestLow = max(longestLow, last);
  }

  Serial.printf("# listened %lu ms: line high %lu%% of the time, %lu changes", milliseconds,
                static_cast<unsigned long>(100.0f * highTime / (now() - start)), changes);
  if (changes > 0) {
    Serial.printf(", shortest pulse %.1f us", toMicroseconds(shortest));
  }
  Serial.printf(", longest low %.1f ms, ends %s\n", toMicroseconds(longestLow) / 1000,
                level ? "high" : "low");
}

// Sends an ID read and records every edge for 200 us after asking for the
// first byte. Returns the number of edges; times are in CPU cycles.
IRAM_ATTR __attribute__((noinline)) int captureIdReply(uint32_t* edges, int maxEdges, bool* startedHigh) {
  int count = 0;
  portENTER_CRITICAL(&wireLock);
  sendWord(kCommandWord | kStartTransfer);
  sendWord(kRegChipId >> 8);
  sendWord(kRegChipId & 0xFF);
  sendWord(kReadFlag);

  uint32_t time = now();
  driveLow();
  time += 5 * shortPulse;
  waitUntil(time);
  driveHigh();
  time += cyclesPerMicrosecond / 20;
  waitUntil(time);
  release();

  const uint32_t start = now();
  const uint32_t window = 200 * cyclesPerMicrosecond;
  bool level = lineIsHigh();
  *startedHigh = level;
  while (now() - start < window && count < maxEdges) {
    if (lineIsHigh() != level) {
      edges[count++] = now() - start;
      level = !level;
    }
  }
  sendWord(kCommandWord | kEndTransfer);
  portEXIT_CRITICAL(&wireLock);
  return count;
}

void probeLine() {
  showStatus("Probing", "Listening to\nthe SWS line");
  listenToLine(3000);

  showStatus("Probing", "Sending ID reads");
  constexpr int kMaxEdges = 40;
  uint32_t edges[kMaxEdges];
  uint32_t best[kMaxEdges];
  int bestCount = 0;
  bool bestStartedHigh = true;
  uint32_t attemptsWithReply = 0;
  uint32_t attempts = 0;
  const uint32_t startMs = millis();
  while (millis() - startMs < 3000) {
    haltCpu();
    bool startedHigh = true;
    int count = captureIdReply(edges, kMaxEdges, &startedHigh);
    ++attempts;
    if (count > 0) {
      ++attemptsWithReply;
    }
    if (count > bestCount) {
      bestCount = count;
      bestStartedHigh = startedHigh;
      memcpy(best, edges, count * sizeof(edges[0]));
    }
    if (attempts % 100 == 0) {
      delay(1);
    }
  }

  Serial.printf("# ID reads: %lu sent, %lu got edges back\n", attempts, attemptsWithReply);
  if (bestCount > 0) {
    Serial.printf("# busiest reply, line started %s, edges at (us):", bestStartedHigh ? "high" : "low");
    for (int i = 0; i < bestCount; ++i) {
      Serial.printf(" %.1f", toMicroseconds(best[i]));
    }
    Serial.println();
  }
  Serial.println("OK");
  showStatus("Probe done", String(attemptsWithReply) + " of " + attempts + "\nreads got edges");
}

// ---------------------------------------------------------------------------
// Commands.

void printHex(const uint8_t* data, size_t length) {
  for (size_t i = 0; i < length; ++i) {
    Serial.printf("%02X", data[i]);
  }
}

void readFlashCommand(const char* arguments) {
  unsigned long address = 0;
  unsigned long length = 0;
  if (sscanf(arguments, "%lx %lu", &address, &length) != 2 || length == 0 ||
      length > kMaxReadLength) {
    Serial.printf("ERR usage: read ADDR LEN, with LEN 1-%u\n", static_cast<unsigned>(kMaxReadLength));
    return;
  }
  uint8_t data[kMaxReadLength];
  if (!runFlashCommand(kFlashRead, true, address, data, length)) {
    Serial.println("ERR read failed");
    return;
  }
  Serial.printf("OK %06lX ", address);
  printHex(data, length);
  Serial.println();

  uint32_t end = address + length;
  if (end % 0x4000 == 0) {
    char detail[48];
    snprintf(detail, sizeof(detail), "%06lX\n%lu%% of 512 KB", static_cast<unsigned long>(end),
             static_cast<unsigned long>(end * 100 / kFlashSize));
    showStatus("Dumping", detail);
  }
}

void eraseCommand(const char* arguments) {
  unsigned long address = 0;
  if (sscanf(arguments, "%lx", &address) != 1 || address % kSectorSize != 0 ||
      address >= kFlashSize) {
    Serial.println("ERR usage: erase ADDR, with ADDR a 4 KB sector inside the flash");
    return;
  }
  char detail[32];
  snprintf(detail, sizeof(detail), "Erasing\n%06lX", address);
  showStatus("Writing", detail);
  if (!runFlashWrite(kFlashSectorErase, address, nullptr, 0, kEraseTimeoutMs)) {
    Serial.println("ERR the erase didn't finish");
    return;
  }
  Serial.printf("OK %06lX\n", address);
}

void writeCommand(const char* arguments) {
  unsigned long address = 0;
  int consumed = 0;
  if (sscanf(arguments, "%lx %n", &address, &consumed) != 1) {
    Serial.println("ERR usage: write ADDR HEX");
    return;
  }
  const char* hex = arguments + consumed;
  size_t length = strlen(hex) / 2;
  if (length == 0 || length > kPageSize || strlen(hex) % 2 != 0 ||
      (address % kPageSize) + length > kPageSize || address + length > kFlashSize) {
    Serial.println("ERR write 1-256 bytes inside one 256-byte page");
    return;
  }
  uint8_t data[kPageSize];
  for (size_t i = 0; i < length; ++i) {
    unsigned int value = 0;
    if (sscanf(hex + 2 * i, "%2x", &value) != 1) {
      Serial.println("ERR bad hex");
      return;
    }
    data[i] = value;
  }
  if (!runFlashWrite(kFlashPageProgram, address, data, length, kProgramTimeoutMs)) {
    Serial.println("ERR the program didn't finish");
    return;
  }
  Serial.printf("OK %06lX\n", address);
}

void readFlashStatusCommand() {
  uint8_t status = 0;
  if (runFlashCommand(kFlashReadStatus, false, 0, &status, 1)) {
    Serial.printf("OK %02X\n", status);
  } else {
    Serial.println("ERR no reply");
  }
}

void readIdCommand() {
  uint16_t id;
  if (readChipId(&id)) {
    Serial.printf("OK %04X\n", id);
  } else {
    Serial.println("ERR no reply");
  }
}

void readFlashIdCommand() {
  uint8_t jedec[3];
  if (runFlashCommand(kFlashReadId, false, 0, jedec, 3)) {
    Serial.print("OK ");
    printHex(jedec, 3);
    Serial.println();
  } else {
    Serial.println("ERR no reply");
  }
}

void setUnitCommand(const char* arguments) {
  unsigned long nanoseconds = 0;
  if (sscanf(arguments, "%lu", &nanoseconds) != 1 || nanoseconds < 100 || nanoseconds > 5000) {
    Serial.println("ERR usage: unit NS, with NS 100-5000");
    return;
  }
  shortPulse = cyclesPerMicrosecond * nanoseconds / 1000;
  Serial.printf("OK unit %lu ns\n", nanoseconds);
}

void setSpeedCommand(const char* arguments) {
  unsigned long speed = 0;
  if (sscanf(arguments, "%lu", &speed) != 1 || speed < 2 || speed > 0x7E) {
    Serial.println("ERR usage: speed N, with N 2-126");
    return;
  }
  writeRegister(kRegSwsSpeed, speed);
  Serial.printf("OK speed %lu\n", speed);
}

void handleLine(const String& line) {
  String command = line;
  String arguments = "";
  int space = line.indexOf(' ');
  if (space >= 0) {
    command = line.substring(0, space);
    arguments = line.substring(space + 1);
  }

  if (command == "version") {
    Serial.printf("OK %s\n", kVersion);
  } else if (command == "connect") {
    connectToChip();
  } else if (command == "id") {
    readIdCommand();
  } else if (command == "flashid") {
    readFlashIdCommand();
  } else if (command == "flashstatus") {
    readFlashStatusCommand();
  } else if (command == "read") {
    readFlashCommand(arguments.c_str());
  } else if (command == "erase") {
    eraseCommand(arguments.c_str());
  } else if (command == "write") {
    writeCommand(arguments.c_str());
  } else if (command == "unit") {
    setUnitCommand(arguments.c_str());
  } else if (command == "speed") {
    setSpeedCommand(arguments.c_str());
  } else if (command == "probe") {
    probeLine();
  } else if (command == "run") {
    writeRegister(kRegCpuState, 0x88);
    Serial.println("OK");
  } else if (command == "reset") {
    writeRegister(kRegSoftReset, 0x20);
    pulseReset();
    Serial.println("OK");
    showStatus("Done", "Watch restarted", Tone::kGood);
  } else {
    Serial.println("ERR unknown command");
  }
}

}  // namespace

void setup() {
  auto config = M5.config();
  config.serial_baudrate = 115200;
  config.output_power = false;          // keep the 5 V on the Grove and Hat pins off
  config.external_display_value = 0;    // don't probe the Grove pins for displays
  config.internal_imu = false;
  config.internal_rtc = false;
  config.internal_mic = false;
  config.internal_spk = false;
  M5.begin(config);
  M5.Display.setRotation(1);
  M5.Display.setBrightness(128);

  cyclesPerMicrosecond = getCpuFrequencyMhz();
  shortPulse = cyclesPerMicrosecond * 400 / 1000;
  firstReplyTimeout = cyclesPerMicrosecond * 400;
  replyTimeout = cyclesPerMicrosecond * 200;

  // Set both outputs high before they are enabled, so neither pin pulls
  // its line low while the StickS3 starts.
  gpio_set_level(kSwsPin, 1);
  gpio_set_level(kResetPin, 1);

  // SWS: input with pull-up; output is switched on only while sending.
  gpio_config_t sws = {};
  sws.pin_bit_mask = kSwsMask;
  sws.mode = GPIO_MODE_INPUT_OUTPUT;
  sws.pull_up_en = GPIO_PULLUP_ENABLE;
  gpio_config(&sws);
  // Weakest drive: if the watch's firmware drives the pin too, little
  // current flows even without a series resistor.
  gpio_set_drive_capability(kSwsPin, GPIO_DRIVE_CAP_0);
  release();

  // RESETB: open drain, so it only ever pulls low.
  gpio_config_t reset = {};
  reset.pin_bit_mask = 1ULL << kResetPin;
  reset.mode = GPIO_MODE_INPUT_OUTPUT_OD;
  reset.pull_up_en = GPIO_PULLUP_ENABLE;
  gpio_config(&reset);

  Serial.printf("# %s ready, last restart: %s\n", kVersion, restartReason());
  showStatus("Ready", String("Waiting for the PC\nSWS on G1\n\nLast restart:\n") + restartReason());
}

void loop() {
  static String line;
  while (Serial.available()) {
    char c = Serial.read();
    if (c == '\n' || c == '\r') {
      if (line.length() > 0) {
        handleLine(line);
        line = "";
      }
    } else if (line.length() < kMaxLineLength) {
      line += c;
    }
  }
}
