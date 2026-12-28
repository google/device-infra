#include "servo_controller.h"  // NOLINT

#include <Adafruit_PWMServoDriver.h>
#include <Arduino.h>
#include <RecoverBotCore.h>
#include <UnitProtocol.h>

#include "app_state.h"  // NOLINT
#include "calibration_store.h"  // NOLINT
#include "unit_board.h"  // NOLINT

// ---------------------------------------------------------
// Core servo actions
// ---------------------------------------------------------
bool applyTicks(int boardIndex, uint8_t channel, uint16_t ticks) {
  // Servo activity counts as an event (prevents idle logo during active usage)
  markEvent();

  if (boardKinds[boardIndex] == recoverbot::BoardKind::kPca9685) {
    pwmBoards[boardIndex]->setPWM(channel, 0, ticks);
  } else if (!recoverbot::unitSetTick(unitWireBus(),
                                      boardBusAddresses[boardIndex], channel,
                                      ticks)) {
    return false;
  }
  lastTicks[boardIndex][channel] = ticks;
  return true;
}

// Sends a servo to its release position immediately (used by explicit release).
static bool goToRelease(int boardIndex, uint8_t channel, uint16_t releaseTick) {
  if (boardKinds[boardIndex] != recoverbot::BoardKind::kSelfTimedUnit) {
    return applyTicks(boardIndex, channel, releaseTick);
  }
  markEvent();
  if (!recoverbot::unitRelease(unitWireBus(), boardBusAddresses[boardIndex],
                               channel)) {
    return false;
  }
  lastTicks[boardIndex][channel] = releaseTick;
  return true;
}

void releaseServo(uint8_t boardAddr, uint8_t channel) {
  int index = findServo(boardAddr, channel);
  if (index < 0) return;

  uint16_t pressT, relT;
  getPressAndReleaseTicks(boardAddr, channel, pressT, relT);

  if (!goToRelease(index, channel, relT)) {
    logMsg("ERR: board not responding");
    return;
  }
  servoStates[index][channel].phase = recoverbot::ServoPhase::kIdle;

  logMsg("OK,RELEASE,0x%02X,ch=%u", boardAddr, channel);
}

void pressServo(uint8_t boardAddr, uint8_t channel, uint32_t duration) {
  int index = findServo(boardAddr, channel);
  if (index < 0) return;

  // Safety cap
  if (duration > FORCE_MAX_PRESS_MS) duration = FORCE_MAX_PRESS_MS;

  uint16_t pressT, relT;
  getPressAndReleaseTicks(boardAddr, channel, pressT, relT);

  if (boardKinds[index] == recoverbot::BoardKind::kSelfTimedUnit) {
    // The board presses and lets go by its own clock, even if this controller
    // stops. Its own hold limit may cut the time; the reply says so.
    markEvent();
    if (!recoverbot::unitPress(unitWireBus(), boardBusAddresses[index], channel,
                               duration, &duration)) {
      logMsg("ERR: board not responding");
      return;
    }
    lastTicks[index][channel] = pressT;
  } else if (!applyTicks(index, channel, pressT)) {
    logMsg("ERR: board not responding");
    return;
  }
  servoStates[index][channel].phase = recoverbot::ServoPhase::kPressing;
  servoStates[index][channel].releaseTime = millis() + duration;

  logMsg("OK,PRESS,0x%02X,ch=%u,ms=%lu,tick=%u", boardAddr, channel,
         duration, pressT);
}

void checkAndReleaseServos() {
  uint32_t now = millis();
  for (int b = 0; b < (int)numBoards; ++b) {
    for (int c = 0; c < MAX_CHANNELS; ++c) {
      if (servoStates[b][c].isActive() &&
          static_cast<int32_t>(now - servoStates[b][c].releaseTime) >= 0) {
        uint16_t pressT, relT;
        getPressAndReleaseTicks(boardAddresses[b], static_cast<uint8_t>(c),
                                pressT, relT);
        if (boardKinds[b] == recoverbot::BoardKind::kSelfTimedUnit) {
          // The unit board ends the press on its own timer (rounded up to
          // 10 ms units); do not interrupt it early over I2C.
          lastTicks[b][c] = relT;
        } else {
          bool released = applyTicks(b, static_cast<uint8_t>(c), relT);
          if (recoverbot::shouldRetryUnitRelease(boardKinds[b], released)) {
            // Only the controller can end this press: keep trying.
            if (servoStates[b][c].phase !=
                recoverbot::ServoPhase::kReleasePending) {
              logMsg("ERR: board not responding, release pending 0x%02X,ch=%d",
                     boardAddresses[b], c);
            }
            servoStates[b][c].phase = recoverbot::ServoPhase::kReleasePending;
            servoStates[b][c].releaseTime = now + 100;
            continue;
          }
        }
        servoStates[b][c].phase = recoverbot::ServoPhase::kIdle;
        logMsg("AUTO_RELEASE,0x%02X,ch=%d", boardAddresses[b], c);
      }
    }
  }
}

void setRawTicks(uint8_t boardAddr, uint8_t channel, uint16_t ticks) {
  int index = findServo(boardAddr, channel);
  if (index < 0) return;

  // Auto-lock RAW if expired
  if (!g_rawEnabled || (g_rawExpire && millis() > g_rawExpire)) {
    g_rawEnabled = false;
    logMsg("ERR: raw disabled");
    return;
  }

  if (!isTickSafe(ticks)) {
    logMsg("ERR: raw tick out of range [%u,%u]", g_rawTickMin, g_rawTickMax);
    return;
  }

  if (!applyTicks(index, channel, ticks)) {
    logMsg("ERR: board not responding");
    return;
  }
  servoStates[index][channel].phase = recoverbot::ServoPhase::kIdle;

  logMsg("OK,RAW_TICK,0x%02X,ch=%u,tick=%u", boardAddr, channel, ticks);
}
