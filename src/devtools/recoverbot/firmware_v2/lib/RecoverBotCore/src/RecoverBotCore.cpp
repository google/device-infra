#include "RecoverBotCore.h"

#include <stdio.h>

namespace recoverbot {
namespace {

constexpr uint32_t kPwmPeriodUs = 20000;
constexpr uint32_t kPwmTicksPerPeriod = 4096;
constexpr uint32_t kMsPerPressUnit = 10;
constexpr uint8_t kUnitLastBoardAddr =
    kUnitFirstBoardAddr + (kUnitLastBusAddr - kUnitFirstBusAddr);

void buildPrefixedCalKey(char prefix, char* out, size_t cap, uint8_t boardAddr,
                         uint8_t channel) {
  if (!out || cap == 0) return;
  int written = snprintf(out, cap, "%c_%02X_%02u", prefix, boardAddr, channel);
  if (written < 0 || static_cast<size_t>(written) >= cap) {
    out[0] = '\0';
  }
}

}  // namespace

bool isTickSafe(uint16_t tick, uint16_t minTick, uint16_t maxTick) {
  return tick >= minTick && tick <= maxTick;
}

ServoTicks defaultTicksForChannel(uint8_t channel) {
  return {360, 300};
}

void buildCalKey(char* out, size_t cap, uint8_t boardAddr, uint8_t channel) {
  buildPrefixedCalKey('c', out, cap, boardAddr, channel);
}

uint32_t packCalibration(uint16_t pressTick, uint16_t releaseTick) {
  return (static_cast<uint32_t>(pressTick) << 16) |
         static_cast<uint32_t>(releaseTick);
}

bool unpackCalibration(uint32_t packed, uint16_t minTick, uint16_t maxTick,
                       ServoTicks* out) {
  if (packed == 0 || !out) return false;

  ServoTicks ticks = {
      static_cast<uint16_t>(packed >> 16),
      static_cast<uint16_t>(packed & 0xFFFF),
  };

  if (!isTickSafe(ticks.press, minTick, maxTick) ||
      !isTickSafe(ticks.release, minTick, maxTick)) {
    return false;
  }

  *out = ticks;
  return true;
}

bool shouldShowLineOnScreen(const char* line) {
  if (!line || line[0] == '\0') return false;

  bool onlySeparators = true;
  for (const char* p = line; *p; ++p) {
    if (*p != '=' && *p != '-' && *p != ' ') {
      onlySeparators = false;
      break;
    }
  }
  return !onlySeparators;
}

uint8_t unitBoardAddr(uint8_t busAddr) {
  if (busAddr < kUnitFirstBusAddr || busAddr > kUnitLastBusAddr) return 0;
  return static_cast<uint8_t>(kUnitFirstBoardAddr +
                              (busAddr - kUnitFirstBusAddr));
}

uint16_t tickToPulseUs(uint16_t tick) {
  if (tick > kMaxPwmTick) tick = kMaxPwmTick;
  return static_cast<uint16_t>(
      (static_cast<uint32_t>(tick) * kPwmPeriodUs + kPwmTicksPerPeriod / 2) /
      kPwmTicksPerPeriod);
}

uint16_t pulseUsToTick(uint16_t pulseUs) {
  if (pulseUs >= kPwmPeriodUs) return kMaxPwmTick;
  uint32_t tick =
      (static_cast<uint32_t>(pulseUs) * kPwmTicksPerPeriod + kPwmPeriodUs / 2) /
      kPwmPeriodUs;
  if (tick > kMaxPwmTick) return kMaxPwmTick;
  return static_cast<uint16_t>(tick);
}

uint16_t pressTimeUnits(uint32_t ms) {
  uint32_t units = ms / kMsPerPressUnit + (ms % kMsPerPressUnit != 0 ? 1 : 0);
  if (units < 1) units = 1;
  if (units > UINT16_MAX) units = UINT16_MAX;
  return static_cast<uint16_t>(units);
}

void buildUnitCalKey(char* out, size_t cap, uint8_t boardAddr,
                     uint8_t channel) {
  if (!out || cap == 0) return;
  if (boardAddr < kUnitFirstBoardAddr || boardAddr > kUnitLastBoardAddr ||
      channel >= kUnitChannels) {
    out[0] = '\0';
    return;
  }
  buildPrefixedCalKey('u', out, cap, boardAddr, channel);
}

int channelsForBoardKind(BoardKind kind) {
  return kind == BoardKind::kPca9685 ? kPca9685Channels : kUnitChannels;
}

bool shouldRetryUnitRelease(BoardKind kind, bool releaseSucceeded) {
  return !releaseSucceeded && kind == BoardKind::kUnit;
}

bool isUnitCalibrated(uint8_t channel, ServoTicks ticks) {
  ServoTicks defaults = defaultTicksForChannel(channel);
  return ticks.press != defaults.press || ticks.release != defaults.release;
}

bool advanceLogoAnimFrame(LogoAnimState* state, uint32_t nowMs,
                          uint16_t currentDelayMs, size_t frameCount,
                          size_t loopStartFrame) {
  if (!state || frameCount <= 1) return false;
  if ((nowMs - state->lastFrameMs) < currentDelayMs) return false;

  state->lastFrameMs = nowMs;
  if (state->frameIdx < frameCount - 1) {
    state->frameIdx++;
  } else {
    state->frameIdx = (loopStartFrame < frameCount) ? loopStartFrame : 0;
  }
  return true;
}

}  // namespace recoverbot
