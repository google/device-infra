#include "calibration_store.h"  // NOLINT

#include <Preferences.h>
#include <RecoverBotCore.h>
#include <UnitProtocol.h>

#include "app_state.h"  // NOLINT
#include "unit_board.h"  // NOLINT

// ---------------------------------------------------------
// Calibration load/save
//   PCA9685 boards and unit boards timed by the controller: in NVS.
//   Unit boards that time presses themselves: on the board, where the press
//   uses it; g_cal is a copy read at boot.
// ---------------------------------------------------------
static void buildKey(char* key, size_t cap, int b, uint8_t ch) {
  if (boardKinds[b] == recoverbot::BoardKind::kPca9685) {
    recoverbot::buildCalKey(key, cap, boardAddresses[b], ch);
  } else {
    recoverbot::buildUnitCalKey(key, cap, boardAddresses[b], ch);
  }
}

void loadOneCal(uint8_t boardAddr, uint8_t ch) {
  int b = getBoardIndex(boardAddr);
  if (b < 0 || ch >= channelsOnBoard(b)) return;

  if (boardKinds[b] == recoverbot::BoardKind::kSelfTimedUnit) {
    // A board that was never calibrated holds the default positions.
    recoverbot::ServoTicks cal = {};
    g_cal[b][ch].has =
        recoverbot::unitReadCal(unitWireBus(), boardBusAddresses[b], ch,
                                &cal) &&
        isTickSafe(cal.press) && isTickSafe(cal.release) &&
        recoverbot::isUnitCalibrated(ch, cal);
    g_cal[b][ch].pressTick = cal.press;
    g_cal[b][ch].releaseTick = cal.release;
    return;
  }

  char key[16];
  buildKey(key, sizeof(key), b, ch);

  // Stored as uint32: (press<<16) | release. 0 => not set.
  uint32_t packed = prefs.getUInt(key, 0);
  recoverbot::ServoTicks ticks = {};
  if (!recoverbot::unpackCalibration(packed, g_rawTickMin, g_rawTickMax,
                                     &ticks)) {
    g_cal[b][ch].has = false;
    return;
  }

  g_cal[b][ch].has = true;
  g_cal[b][ch].pressTick = ticks.press;
  g_cal[b][ch].releaseTick = ticks.release;
}

void loadAllCalForDetectedBoards() {
  for (int b = 0; b < (int)numBoards; ++b) {
    for (int ch = 0; ch < MAX_CHANNELS; ++ch) {
      loadOneCal(boardAddresses[b], static_cast<uint8_t>(ch));
    }
  }
}

bool saveOneCal(uint8_t boardAddr, uint8_t ch, uint16_t pressT, uint16_t relT) {
  int b = getBoardIndex(boardAddr);
  if (b < 0 || ch >= channelsOnBoard(b)) return false;

  if (boardKinds[b] == recoverbot::BoardKind::kSelfTimedUnit) {
    recoverbot::ServoTicks ticks = {pressT, relT};
    if (!recoverbot::unitSaveCal(unitWireBus(), boardBusAddresses[b], ch,
                                 ticks)) {
      return false;
    }
    g_cal[b][ch].has = recoverbot::isUnitCalibrated(ch, ticks);
    g_cal[b][ch].pressTick = pressT;
    g_cal[b][ch].releaseTick = relT;
    return true;
  }

  char key[16];
  buildKey(key, sizeof(key), b, ch);
  uint32_t packed = recoverbot::packCalibration(pressT, relT);
  prefs.putUInt(key, packed);
  g_cal[b][ch].has = true;
  g_cal[b][ch].pressTick = pressT;
  g_cal[b][ch].releaseTick = relT;
  return true;
}

bool deleteOneCal(uint8_t boardAddr, uint8_t ch) {
  int b = getBoardIndex(boardAddr);
  if (b < 0 || ch >= channelsOnBoard(b)) return false;

  if (boardKinds[b] == recoverbot::BoardKind::kSelfTimedUnit) {
    // Back to the positions of a board that was never calibrated.
    recoverbot::ServoTicks defaults = recoverbot::defaultTicksForChannel(ch);
    if (!recoverbot::unitSaveCal(unitWireBus(), boardBusAddresses[b], ch,
                                 defaults)) {
      return false;
    }
  } else {
    char key[16];
    buildKey(key, sizeof(key), b, ch);
    prefs.remove(key);
  }

  g_cal[b][ch].has = false;
  return true;
}

void getPressAndReleaseTicks(uint8_t boardAddr, uint8_t channel,
                             uint16_t& pressT, uint16_t& relT) {
  int b = getBoardIndex(boardAddr);
  if (b >= 0 && channel < MAX_CHANNELS && g_cal[b][channel].has) {
    pressT = g_cal[b][channel].pressTick;
    relT   = g_cal[b][channel].releaseTick;
    return;
  }

  recoverbot::ServoTicks ticks = recoverbot::defaultTicksForChannel(channel);
  pressT = ticks.press;
  relT   = ticks.release;
}
