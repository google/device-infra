#ifndef THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_UNIT_BOARD_H_
#define THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_UNIT_BOARD_H_

#include <UnitProtocol.h>

// Arduino Wire transport for RecoverBot P10 V2.0 unit boards on Core3 Port A.
//
// Core3 bus split:
//   - Wire  (I2C_NUM_0, GPIO 2/1, Port A): V2 daisy-chained unit boards.
//   - Wire1 (I2C_NUM_1, GPIO 12/11, M5-Bus / internal I2C, started by
//     M5.begin()): V1 stacked Servo2 PCA9685 modules.

// Starts the Port A bus (Wire). Call once before using unitWireBus().
void unitBusBegin();

// Returns the Wire-backed UnitBus for recoverbot::unit* protocol calls.
const recoverbot::UnitBus& unitWireBus();

#endif  // THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_UNIT_BOARD_H_
