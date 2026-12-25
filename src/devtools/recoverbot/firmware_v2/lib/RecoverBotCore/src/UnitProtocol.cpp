#include "UnitProtocol.h"  // NOLINT

#include <stddef.h>
#include <stdint.h>

#include "RecoverBotCore.h"  // NOLINT

namespace recoverbot {
namespace {

// Register map of the unit board (little endian, one uint16 per servo).
constexpr uint8_t kRegPulse = 0x10;       // pulse width now, microseconds
constexpr uint8_t kRegPressTime = 0x28;   // time left of a press, 10 ms units
constexpr uint8_t kRegPressPos = 0x32;    // saved press position, microseconds
constexpr uint8_t kRegReleasePos = 0x38;  // saved release position
constexpr uint8_t kRegSave = 0xF0;        // write 1: save to the board's flash
constexpr uint8_t kRegVersion = 0xFE;     // then the board's own address

constexpr uint16_t kMinPulseUs = 500;
constexpr uint16_t kMaxPulseUs = 2500;
constexpr uint32_t kMsPerPressUnit = 10;

bool isUnitPulseUsValid(uint16_t pulseUs) {
  return pulseUs >= kMinPulseUs && pulseUs <= kMaxPulseUs;
}

bool writeOnce(const UnitBus& bus, uint8_t busAddr, uint8_t reg,
               const uint8_t* data, size_t size) {
  return bus.write != nullptr && bus.write(bus.ctx, busAddr, reg, data, size);
}

bool readOnce(const UnitBus& bus, uint8_t busAddr, uint8_t reg, uint8_t* data,
              size_t size) {
  return bus.read != nullptr && bus.read(bus.ctx, busAddr, reg, data, size);
}

bool writeRegs(const UnitBus& bus, uint8_t busAddr, uint8_t reg,
               const uint8_t* data, size_t size) {
  return writeOnce(bus, busAddr, reg, data, size) ||
         writeOnce(bus, busAddr, reg, data, size);
}

bool readRegs(const UnitBus& bus, uint8_t busAddr, uint8_t reg, uint8_t* data,
              size_t size) {
  return readOnce(bus, busAddr, reg, data, size) ||
         readOnce(bus, busAddr, reg, data, size);
}

bool writeU16(const UnitBus& bus, uint8_t busAddr, uint8_t reg,
              uint16_t value) {
  const uint8_t data[2] = {static_cast<uint8_t>(value & 0xFF),
                           static_cast<uint8_t>(value >> 8)};
  return writeRegs(bus, busAddr, reg, data, sizeof(data));
}

bool readU16(const UnitBus& bus, uint8_t busAddr, uint8_t reg,
             uint16_t* value) {
  uint8_t data[2];
  if (!readRegs(bus, busAddr, reg, data, sizeof(data))) return false;
  *value =
      static_cast<uint16_t>(data[0] | (static_cast<uint16_t>(data[1]) << 8));
  return true;
}

uint8_t channelReg(uint8_t base, uint8_t channel) {
  return static_cast<uint8_t>(base + 2 * channel);
}

}  // namespace

bool unitIdentify(const UnitBus& bus, uint8_t busAddr, uint8_t* version) {
  if (!version) return false;
  uint8_t info[2];  // version, own address
  if (!readRegs(bus, busAddr, kRegVersion, info, sizeof(info))) return false;
  if (info[1] != busAddr) return false;
  *version = info[0];
  return true;
}

bool unitTimesPresses(const UnitBus& bus, uint8_t busAddr, bool* selfTimed) {
  if (!selfTimed) return false;
  // A board without the register answers 0xFFFF, which is no position.
  uint16_t pressUs = 0;
  if (!readU16(bus, busAddr, kRegPressPos, &pressUs)) return false;
  *selfTimed = isUnitPulseUsValid(pressUs);
  return true;
}

bool unitSetTick(const UnitBus& bus, uint8_t busAddr, uint8_t channel,
                 uint16_t tick) {
  if (channel >= kUnitChannels) return false;
  return writeU16(bus, busAddr, channelReg(kRegPulse, channel),
                  tickToPulseUs(tick));
}

bool unitPress(const UnitBus& bus, uint8_t busAddr, uint8_t channel,
               uint32_t ms, uint32_t* acceptedMs) {
  if (!acceptedMs || channel >= kUnitChannels) return false;
  const uint8_t reg = channelReg(kRegPressTime, channel);
  uint16_t left = 0;
  if (!writeU16(bus, busAddr, reg, pressTimeUnits(ms))) return false;
  // A press that started reads back as time left.
  if (!readU16(bus, busAddr, reg, &left) || left == 0) return false;

  const uint32_t leftMs = static_cast<uint32_t>(left) * kMsPerPressUnit;
  *acceptedMs = (leftMs + kMsPerPressUnit < ms) ? leftMs : ms;
  return true;
}

bool unitRelease(const UnitBus& bus, uint8_t busAddr, uint8_t channel) {
  if (channel >= kUnitChannels) return false;
  return writeU16(bus, busAddr, channelReg(kRegPressTime, channel), 0);
}

bool unitReadCal(const UnitBus& bus, uint8_t busAddr, uint8_t channel,
                 ServoTicks* ticks) {
  if (!ticks || channel >= kUnitChannels) return false;
  uint16_t pressUs = 0;
  uint16_t releaseUs = 0;
  if (!readU16(bus, busAddr, channelReg(kRegPressPos, channel), &pressUs) ||
      !readU16(bus, busAddr, channelReg(kRegReleasePos, channel), &releaseUs)) {
    return false;
  }
  ticks->press = pulseUsToTick(pressUs);
  ticks->release = pulseUsToTick(releaseUs);
  return true;
}

bool unitSaveCal(const UnitBus& bus, uint8_t busAddr, uint8_t channel,
                 ServoTicks ticks) {
  if (channel >= kUnitChannels || ticks.press > kMaxPwmTick ||
      ticks.release > kMaxPwmTick) {
    return false;
  }
  const uint16_t pressUs = tickToPulseUs(ticks.press);
  const uint16_t releaseUs = tickToPulseUs(ticks.release);
  if (!isUnitPulseUsValid(pressUs) || !isUnitPulseUsValid(releaseUs)) {
    return false;
  }

  const uint8_t save = 1;
  if (!writeU16(bus, busAddr, channelReg(kRegPressPos, channel), pressUs) ||
      !writeU16(bus, busAddr, channelReg(kRegReleasePos, channel), releaseUs) ||
      !writeRegs(bus, busAddr, kRegSave, &save, 1)) {
    return false;
  }

  ServoTicks got = {};
  return unitReadCal(bus, busAddr, channel, &got) && got.press == ticks.press &&
         got.release == ticks.release;
}

bool unitReadState(const UnitBus& bus, uint8_t busAddr, BoardKind kind,
                   UnitState* state) {
  if (!state) return false;
  const bool selfTimed = kind == BoardKind::kSelfTimedUnit;
  for (uint8_t ch = 0; ch < kUnitChannels; ++ch) {
    uint16_t left = 0;
    if (!readU16(bus, busAddr, channelReg(kRegPulse, ch),
                 &state->pulseUs[ch])) {
      return false;
    }
    if (selfTimed &&
        !readU16(bus, busAddr, channelReg(kRegPressTime, ch), &left)) {
      return false;
    }
    state->leftMs[ch] = static_cast<uint32_t>(left) * kMsPerPressUnit;
  }
  return true;
}

}  // namespace recoverbot
