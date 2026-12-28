#ifndef THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_CALIBRATION_STORE_H_
#define THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_CALIBRATION_STORE_H_

#include <stdint.h>

void loadOneCal(uint8_t boardAddr, uint8_t channel);
void loadAllCalForDetectedBoards();
// Both return false if the board that keeps its own calibration did not take
// it (unit boards only).
bool saveOneCal(uint8_t boardAddr, uint8_t channel, uint16_t pressTick,
                uint16_t releaseTick);
bool deleteOneCal(uint8_t boardAddr, uint8_t channel);
void getPressAndReleaseTicks(uint8_t boardAddr, uint8_t channel,
                             uint16_t& pressTick, uint16_t& releaseTick);

#endif  // THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_CALIBRATION_STORE_H_
