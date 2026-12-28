#ifndef THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_APP_STATE_H_
#define THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_APP_STATE_H_

#include <stddef.h>
#include <RecoverBotCore.h>
#include <stdint.h>

class Adafruit_PWMServoDriver;
class Preferences;

constexpr uint32_t FORCE_MAX_PRESS_MS = 100000UL;
constexpr int MAX_CHANNELS = recoverbot::kPca9685Channels;
constexpr int MAX_BOARDS = 16;  // a V1 rack has up to 8 boards, a V2 rack 16

struct ServoState {
  recoverbot::ServoPhase phase = recoverbot::ServoPhase::kIdle;
  uint32_t releaseTime = 0;

  bool isActive() const { return phase != recoverbot::ServoPhase::kIdle; }
};

struct CalEntry {
  bool has = false;
  uint16_t pressTick = 0;
  uint16_t releaseTick = 0;
};

extern uint32_t g_rawUnlockWindowMs;
extern uint16_t g_rawTickMin;
extern uint16_t g_rawTickMax;
extern bool g_rawEnabled;
extern uint32_t g_rawExpire;

extern uint8_t boardAddresses[MAX_BOARDS];     // as the host names a board
extern uint8_t boardBusAddresses[MAX_BOARDS];  // where it answers on the cable
extern recoverbot::BoardKind boardKinds[MAX_BOARDS];
extern uint8_t numBoards;
extern Adafruit_PWMServoDriver* pwmBoards[MAX_BOARDS];
extern ServoState servoStates[MAX_BOARDS][MAX_CHANNELS];
extern uint16_t lastTicks[MAX_BOARDS][MAX_CHANNELS];
extern CalEntry g_cal[MAX_BOARDS][MAX_CHANNELS];
extern Preferences prefs;

void logMsg(const char* format, ...);
void markEvent();

int getBoardIndex(uint8_t boardAddr);
int channelsOnBoard(int boardIndex);
// The index of the board that has this servo, or -1 after logging why not.
int findServo(uint8_t boardAddr, uint8_t channel);
bool isTickSafe(uint16_t tick);

void saveGlobalConfig();
void resetGlobalConfig();

#endif  // THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_APP_STATE_H_
