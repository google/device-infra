#ifndef THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_SERVO_CONTROLLER_H_
#define THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_SERVO_CONTROLLER_H_

#include <stdint.h>

// Returns false if the board did not answer (unit boards only).
bool applyTicks(int boardIndex, uint8_t channel, uint16_t ticks);
void releaseServo(uint8_t boardAddr, uint8_t channel);
void pressServo(uint8_t boardAddr, uint8_t channel, uint32_t duration);
void checkAndReleaseServos();
void setRawTicks(uint8_t boardAddr, uint8_t channel, uint16_t ticks);

#endif  // THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_SERVO_CONTROLLER_H_
