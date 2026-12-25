#ifndef THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_LIB_RECOVERBOTCORE_UNITPROTOCOL_H_
#define THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_LIB_RECOVERBOTCORE_UNITPROTOCOL_H_

// Pure, bus-agnostic I2C register protocol for RecoverBot P10 V2.0 unit boards.
// Positions are passed in PCA9685 ticks (converted to microseconds on the
// wire). Output pointers (version, selfTimed, acceptedMs, ticks, state) must be
// non-null; every function returns false on null pointers, channel >=
// kUnitChannels, or bus failure after one retry.

#include <stddef.h>
#include <stdint.h>

#include "RecoverBotCore.h"  // NOLINT

namespace recoverbot {

// Single-attempt I2C register transport for V2 unit boards.
struct UnitBus {
  bool (*write)(void* ctx, uint8_t busAddr, uint8_t reg, const uint8_t* data,
                size_t size);
  bool (*read)(void* ctx, uint8_t busAddr, uint8_t reg, uint8_t* data,
               size_t size);
  void* ctx;
};

// Snapshot of what a V2 unit board reports across all of its channels.
struct UnitState {
  uint16_t pulseUs[kUnitChannels];
  uint32_t leftMs[kUnitChannels];
};

// Probes busAddr read-only and returns true if a unit board answers and reports
// that same address as its own, writing its firmware version to *version.
bool unitIdentify(const UnitBus& bus, uint8_t busAddr, uint8_t* version);

// Probes busAddr read-only to check whether the unit keeps its own press and
// release positions and ends presses itself (firmware newer than 0xF0). Returns
// false on I2C bus failure; on success writes the result to *selfTimed.
bool unitTimesPresses(const UnitBus& bus, uint8_t busAddr, bool* selfTimed);

// Moves a servo channel to tick and leaves it there (caller times release).
bool unitSetTick(const UnitBus& bus, uint8_t busAddr, uint8_t channel,
                 uint16_t tick);

// For self-timed units: starts a timed press for ms using the unit's saved
// press/release positions. Sets *acceptedMs to ms, or less if cut by the unit's
// hold limit. Returns false if the board rejects the press (readback == 0).
bool unitPress(const UnitBus& bus, uint8_t busAddr, uint8_t channel,
               uint32_t ms, uint32_t* acceptedMs);

// For self-timed units: commands an immediate return to the saved release
// position.
bool unitRelease(const UnitBus& bus, uint8_t busAddr, uint8_t channel);

// For self-timed units: reads the press and release positions saved on the
// board into *ticks.
bool unitReadCal(const UnitBus& bus, uint8_t busAddr, uint8_t channel,
                 ServoTicks* ticks);

// For self-timed units: validates that ticks are within valid servo bounds,
// writes them to the board's flash, and verifies that reading them back matches
// ticks.
bool unitSaveCal(const UnitBus& bus, uint8_t busAddr, uint8_t channel,
                 ServoTicks ticks);

// Reads the current pulse width (us) for every channel and, when kind is
// BoardKind::kSelfTimedUnit, the remaining press time (ms).
bool unitReadState(const UnitBus& bus, uint8_t busAddr, BoardKind kind,
                   UnitState* state);

}  // namespace recoverbot

#endif  // THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_LIB_RECOVERBOTCORE_UNITPROTOCOL_H_
