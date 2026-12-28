#include "unit_board.h"  // NOLINT

#include <UnitProtocol.h>
#include <Wire.h>
#include <stddef.h>
#include <stdint.h>

namespace {

bool wireWriteOnce(void* /*ctx*/, uint8_t busAddr, uint8_t reg,
                   const uint8_t* data, size_t size) {
  Wire.beginTransmission(busAddr);
  Wire.write(reg);
  Wire.write(data, size);
  return Wire.endTransmission() == 0;
}

bool wireReadOnce(void* /*ctx*/, uint8_t busAddr, uint8_t reg, uint8_t* data,
                  size_t size) {
  Wire.beginTransmission(busAddr);
  Wire.write(reg);
  if (Wire.endTransmission(false) != 0) return false;
  if (Wire.requestFrom(static_cast<int>(busAddr), static_cast<int>(size)) !=
      size) {
    return false;
  }
  for (size_t i = 0; i < size; ++i) data[i] = Wire.read();
  return true;
}

constexpr recoverbot::UnitBus kWireBus = {wireWriteOnce, wireReadOnce, nullptr};

}  // namespace

void unitBusBegin() {
  // Core3 Port A: SDA=2, SCL=1. 100 kHz, as for the PCA9685 boards.
  Wire.begin(2, 1, 100000);
}

const recoverbot::UnitBus& unitWireBus() { return kWireBus; }
