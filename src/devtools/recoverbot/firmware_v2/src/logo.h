#ifndef THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_LOGO_H_
#define THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_LOGO_H_

#include <stddef.h>
#include <stdint.h>

// One dirty-rect JPEG frame of the idle screensaver animation.
// `offset` and `length` slice a JPEG patch inside `kLogoAnimData`,
// `x` and `y` are pixel offsets within the kLogoWidth x kLogoHeight rect,
// and `delay_ms` is the duration to display this frame before advancing.
struct LogoAnimFrame {
  uint32_t offset;
  uint16_t length;
  uint8_t x;
  uint8_t y;
  uint16_t delay_ms;
};

constexpr int kLogoWidth = 240;
constexpr int kLogoHeight = 240;
constexpr uint8_t kLogoBgR = 0x10;
constexpr uint8_t kLogoBgG = 0x16;
constexpr uint8_t kLogoBgB = 0x18;
// Frame 0 is the full 240x240 entry frame; the final frame restores the
// resting pixels cleanly, so steady-state looping restarts at frame 1.
constexpr size_t kLogoLoopStartFrame = 1;

extern const uint8_t kLogoAnimData[];
extern const size_t kLogoAnimDataSize;
extern const LogoAnimFrame kLogoAnimFrames[];
extern const size_t kLogoAnimFrameCount;

#endif  // THIRD_PARTY_DEVICEINFRA_SRC_DEVTOOLS_RECOVERBOT_FIRMWARE_V2_LOGO_H_
