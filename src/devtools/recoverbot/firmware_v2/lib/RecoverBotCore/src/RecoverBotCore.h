#ifndef THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_LIB_RECOVERBOTCORE_RECOVERBOTCORE_H_
#define THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_LIB_RECOVERBOTCORE_RECOVERBOTCORE_H_

#include <stddef.h>
#include <stdint.h>

namespace recoverbot {

constexpr uint16_t kMaxPwmTick = 4095;
constexpr int kPca9685Channels = 16;

// What a detected board is. A V1 rack has PCA9685 boards. A V2 rack has unit
// boards: newer ones keep their own positions and end a press by themselves,
// older ones leave both to the controller, like a PCA9685 board.
enum class BoardKind : uint8_t { kPca9685, kUnit, kSelfTimedUnit };

// Lifecycle phase of a single servo channel.
enum class ServoPhase : uint8_t { kIdle, kPressing, kReleasePending };

struct ServoTicks {
  uint16_t press;
  uint16_t release;
};

bool isTickSafe(uint16_t tick, uint16_t minTick, uint16_t maxTick);
ServoTicks defaultTicksForChannel(uint8_t channel);
void buildCalKey(char* out, size_t cap, uint8_t boardAddr, uint8_t channel);
uint32_t packCalibration(uint16_t pressTick, uint16_t releaseTick);
bool unpackCalibration(uint32_t packed, uint16_t minTick, uint16_t maxTick,
                       ServoTicks* out);
bool shouldShowLineOnScreen(const char* line);

// ---- V2 unit boards --------------------------------------------------------
// A V2 rack has unit boards with 3 servos each instead of PCA9685 boards. They
// sit at cable addresses 10..25. The host keeps addressing boards the way it
// addresses PCA9685 boards: the unit at cable address 10 is board 0x40, the
// one at 25 is board 0x4F.
constexpr uint8_t kUnitFirstBusAddr = 10;
constexpr uint8_t kUnitLastBusAddr = 25;
constexpr uint8_t kUnitFirstBoardAddr = 0x40;
constexpr uint8_t kUnitChannels = 3;

// Maps a V2 unit cable address in [kUnitFirstBusAddr, kUnitLastBusAddr]
// (10..25) to its host board address (0x40..0x4F). Returns 0 if busAddr is
// out of range (0 is never a valid RecoverBot board address).
uint8_t unitBoardAddr(uint8_t busAddr);

// Converts between PCA9685 ticks (0..4095 per 20 ms) and unit-board pulse
// widths in microseconds. Out-of-range inputs are clamped to the 12-bit
// domain (max tick 4095 / 19995 us) so they never wrap. Every valid tick in
// 0..4095 survives tick -> microseconds -> tick.
uint16_t tickToPulseUs(uint16_t tick);
uint16_t pulseUsToTick(uint16_t pulseUs);

// A press time in the unit board's 10 ms units: never shorter than asked, at
// least one unit (0 would mean "release now"), and no more than fits.
uint16_t pressTimeUnits(uint32_t ms);

// Formats the NVS key ("u_<HEX>_<CH>") for a unit board whose calibration the
// controller keeps, distinct from buildCalKey so a controller moved between a
// V1 and a V2 rack does not mix the two. Clears out to "" (when out != nullptr
// and cap > 0) if boardAddr is outside 0x40..0x4F, channel >= kUnitChannels,
// or cap is too small to fit the full key.
void buildUnitCalKey(char* out, size_t cap, uint8_t boardAddr, uint8_t channel);

// Returns the valid channel count for a board kind (16 for PCA9685, 3 for V2
// unit boards).
int channelsForBoardKind(BoardKind kind);

// Returns true when an auto-release failure must be retried by the controller
// (only controller-timed V2 unit boards rely solely on the controller to end a
// press).
bool shouldRetryUnitRelease(BoardKind kind, bool releaseSucceeded);

// Returns true when a self-timed unit's saved positions differ from the
// channel defaults (indicating the channel has been calibrated).
bool isUnitCalibrated(uint8_t channel, ServoTicks ticks);

// Playback cursor for the idle screensaver animation.
struct LogoAnimState {
  size_t frameIdx;
  uint32_t lastFrameMs;
};

// Advances state->frameIdx when currentDelayMs has elapsed since
// state->lastFrameMs (wraparound-safe for uint32_t millis()). Returns true and
// updates *state when a new frame should be drawn. After the last frame, wraps
// to loopStartFrame (clamped to 0 if out of range) so steady-state looping can
// skip a one-time full entry frame.
bool advanceLogoAnimFrame(LogoAnimState* state, uint32_t nowMs,
                          uint16_t currentDelayMs, size_t frameCount,
                          size_t loopStartFrame);

}  // namespace recoverbot

#endif  // THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_LIB_RECOVERBOTCORE_RECOVERBOTCORE_H_
