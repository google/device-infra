#include <RecoverBotCore.h>
#include <UnitProtocol.h>
#include <unity.h>

void test_tick_safety_is_inclusive() {
  TEST_ASSERT_FALSE(recoverbot::isTickSafe(249, 250, 450));
  TEST_ASSERT_TRUE(recoverbot::isTickSafe(250, 250, 450));
  TEST_ASSERT_TRUE(recoverbot::isTickSafe(450, 250, 450));
  TEST_ASSERT_FALSE(recoverbot::isTickSafe(451, 250, 450));
}

void test_default_ticks_follow_channel_groups() {
  recoverbot::ServoTicks power = recoverbot::defaultTicksForChannel(0);
  TEST_ASSERT_EQUAL_UINT16(360, power.press);
  TEST_ASSERT_EQUAL_UINT16(300, power.release);

  recoverbot::ServoTicks volumeUp = recoverbot::defaultTicksForChannel(5);
  TEST_ASSERT_EQUAL_UINT16(360, volumeUp.press);
  TEST_ASSERT_EQUAL_UINT16(300, volumeUp.release);

  recoverbot::ServoTicks fallback = recoverbot::defaultTicksForChannel(3);
  TEST_ASSERT_EQUAL_UINT16(360, fallback.press);
  TEST_ASSERT_EQUAL_UINT16(300, fallback.release);
}

void test_calibration_keys_are_stable() {
  char key[16];
  recoverbot::buildCalKey(key, sizeof(key), 0x40, 0);
  TEST_ASSERT_EQUAL_STRING("c_40_00", key);

  recoverbot::buildCalKey(key, sizeof(key), 0x47, 15);
  TEST_ASSERT_EQUAL_STRING("c_47_15", key);
}

void test_calibration_pack_round_trips_safe_ticks() {
  uint32_t packed = recoverbot::packCalibration(360, 300);
  recoverbot::ServoTicks ticks = {};

  TEST_ASSERT_TRUE(recoverbot::unpackCalibration(packed, 250, 450, &ticks));
  TEST_ASSERT_EQUAL_UINT16(360, ticks.press);
  TEST_ASSERT_EQUAL_UINT16(300, ticks.release);
}

void test_calibration_unpack_rejects_empty_and_unsafe_ticks() {
  recoverbot::ServoTicks ticks = {};

  TEST_ASSERT_FALSE(recoverbot::unpackCalibration(0, 250, 450, &ticks));
  TEST_ASSERT_FALSE(recoverbot::unpackCalibration(
      recoverbot::packCalibration(200, 300), 250, 450, &ticks));
  TEST_ASSERT_FALSE(recoverbot::unpackCalibration(
      recoverbot::packCalibration(360, 500), 250, 450, &ticks));
}

void test_screen_log_filters_empty_and_separator_lines() {
  TEST_ASSERT_FALSE(recoverbot::shouldShowLineOnScreen(nullptr));
  TEST_ASSERT_FALSE(recoverbot::shouldShowLineOnScreen(""));
  TEST_ASSERT_FALSE(recoverbot::shouldShowLineOnScreen("==== ----"));
  TEST_ASSERT_TRUE(recoverbot::shouldShowLineOnScreen("OK,READY"));
}

void test_unit_boards_map_to_host_board_addresses() {
  TEST_ASSERT_EQUAL_UINT8(0x40, recoverbot::unitBoardAddr(10));
  TEST_ASSERT_EQUAL_UINT8(0x41, recoverbot::unitBoardAddr(11));
  TEST_ASSERT_EQUAL_UINT8(0x4F, recoverbot::unitBoardAddr(25));
  TEST_ASSERT_EQUAL_UINT8(0, recoverbot::unitBoardAddr(0));
  TEST_ASSERT_EQUAL_UINT8(0, recoverbot::unitBoardAddr(9));
  TEST_ASSERT_EQUAL_UINT8(0, recoverbot::unitBoardAddr(26));
  TEST_ASSERT_EQUAL_UINT8(0, recoverbot::unitBoardAddr(202));
  TEST_ASSERT_EQUAL_UINT8(0, recoverbot::unitBoardAddr(255));
}

void test_ticks_convert_to_pulse_widths() {
  // The V1 default press and release ticks.
  TEST_ASSERT_EQUAL_UINT16(1758, recoverbot::tickToPulseUs(360));
  TEST_ASSERT_EQUAL_UINT16(1465, recoverbot::tickToPulseUs(300));
  TEST_ASSERT_EQUAL_UINT16(360, recoverbot::pulseUsToTick(1758));
  TEST_ASSERT_EQUAL_UINT16(300, recoverbot::pulseUsToTick(1465));

  // Out-of-range inputs clamp to the 12-bit PCA9685 domain instead of wrapping.
  TEST_ASSERT_EQUAL_UINT16(19995, recoverbot::tickToPulseUs(4095));
  TEST_ASSERT_EQUAL_UINT16(19995, recoverbot::tickToPulseUs(4096));
  TEST_ASSERT_EQUAL_UINT16(19995, recoverbot::tickToPulseUs(13422));
  TEST_ASSERT_EQUAL_UINT16(19995, recoverbot::tickToPulseUs(13782));
  TEST_ASSERT_EQUAL_UINT16(19995, recoverbot::tickToPulseUs(UINT16_MAX));

  TEST_ASSERT_EQUAL_UINT16(4095, recoverbot::pulseUsToTick(19995));
  TEST_ASSERT_EQUAL_UINT16(4095, recoverbot::pulseUsToTick(19998));
  TEST_ASSERT_EQUAL_UINT16(4095, recoverbot::pulseUsToTick(20000));
  TEST_ASSERT_EQUAL_UINT16(4095, recoverbot::pulseUsToTick(UINT16_MAX));
}

void test_every_tick_survives_the_round_trip() {
  for (uint16_t tick = 0; tick < 4096; ++tick) {
    TEST_ASSERT_EQUAL_UINT16(
        tick, recoverbot::pulseUsToTick(recoverbot::tickToPulseUs(tick)));
  }
}

void test_press_time_is_never_shorter_than_asked() {
  TEST_ASSERT_EQUAL_UINT16(3000, recoverbot::pressTimeUnits(30000));
  TEST_ASSERT_EQUAL_UINT16(30, recoverbot::pressTimeUnits(300));
  TEST_ASSERT_EQUAL_UINT16(31, recoverbot::pressTimeUnits(301));
  TEST_ASSERT_EQUAL_UINT16(1, recoverbot::pressTimeUnits(1));
  // 0 units would tell the board to release: a press is at least 1 unit.
  TEST_ASSERT_EQUAL_UINT16(1, recoverbot::pressTimeUnits(0));
  TEST_ASSERT_EQUAL_UINT16(10000, recoverbot::pressTimeUnits(100000));
  TEST_ASSERT_EQUAL_UINT16(UINT16_MAX, recoverbot::pressTimeUnits(655350));
  TEST_ASSERT_EQUAL_UINT16(UINT16_MAX, recoverbot::pressTimeUnits(655351));
  TEST_ASSERT_EQUAL_UINT16(UINT16_MAX,
                           recoverbot::pressTimeUnits(0xFFFFFFFFUL));
}

void test_unit_calibration_keys_differ_from_pca9685_keys() {
  char key[16];
  recoverbot::buildUnitCalKey(key, sizeof(key), 0x40, 0);
  TEST_ASSERT_EQUAL_STRING("u_40_00", key);

  recoverbot::buildUnitCalKey(key, sizeof(key), 0x4F, 2);
  TEST_ASSERT_EQUAL_STRING("u_4F_02", key);

  // Exact capacity (7 chars + NUL) succeeds; smaller buffers clear to empty.
  char exact[8];
  recoverbot::buildUnitCalKey(exact, sizeof(exact), 0x4F, 2);
  TEST_ASSERT_EQUAL_STRING("u_4F_02", exact);

  char small[7] = "xxxxxx";
  recoverbot::buildUnitCalKey(small, sizeof(small), 0x40, 0);
  TEST_ASSERT_EQUAL_STRING("", small);

  // Null pointer and zero capacity are ignored without touching the buffer.
  recoverbot::buildUnitCalKey(nullptr, 16, 0x40, 0);
  recoverbot::buildUnitCalKey(key, 0, 0x40, 0);
  TEST_ASSERT_EQUAL_STRING("u_4F_02", key);

  // Out-of-range board address or channel clears out to empty.
  recoverbot::buildUnitCalKey(key, sizeof(key), 0x40, 0);
  recoverbot::buildUnitCalKey(key, sizeof(key), 0x3F, 0);
  TEST_ASSERT_EQUAL_STRING("", key);

  recoverbot::buildUnitCalKey(key, sizeof(key), 0x40, 0);
  recoverbot::buildUnitCalKey(key, sizeof(key), 0x50, 0);
  TEST_ASSERT_EQUAL_STRING("", key);

  recoverbot::buildUnitCalKey(key, sizeof(key), 0x40, 0);
  recoverbot::buildUnitCalKey(key, sizeof(key), 0x40, 3);
  TEST_ASSERT_EQUAL_STRING("", key);
}

namespace {

struct FakeUnitBoard {
  uint8_t busAddr = 10;
  uint8_t regs[256] = {};
  uint16_t maxPressUnits = 9000;  // 90 s hold limit
  bool rejectSave = false;
  int failNextWrites = 0;
  int failNextReads = 0;
  int writeCalls = 0;
  int readCalls = 0;
};

void setFakeU16(FakeUnitBoard* board, uint8_t reg, uint16_t value) {
  board->regs[reg] = static_cast<uint8_t>(value & 0xFF);
  board->regs[static_cast<uint8_t>(reg + 1)] = static_cast<uint8_t>(value >> 8);
}

uint16_t getFakeU16(const FakeUnitBoard& board, uint8_t reg) {
  return static_cast<uint16_t>(
      board.regs[reg] |
      (static_cast<uint16_t>(board.regs[static_cast<uint8_t>(reg + 1)]) << 8));
}

bool fakeWrite(void* ctx, uint8_t busAddr, uint8_t reg, const uint8_t* data,
               size_t size) {
  auto* board = static_cast<FakeUnitBoard*>(ctx);
  board->writeCalls++;
  if (busAddr != board->busAddr) return false;
  if (board->failNextWrites > 0) {
    board->failNextWrites--;
    return false;
  }
  if (reg == 0xF0 && size == 1 && data[0] == 1 && board->rejectSave) {
    // Simulate a board that accepts the I2C write but discards calibration.
    for (uint8_t ch = 0; ch < recoverbot::kUnitChannels; ++ch) {
      setFakeU16(board, static_cast<uint8_t>(0x32 + 2 * ch), 1758);
      setFakeU16(board, static_cast<uint8_t>(0x38 + 2 * ch), 1465);
    }
    return true;
  }
  for (size_t i = 0; i < size; ++i) {
    board->regs[static_cast<uint8_t>(reg + i)] = data[i];
  }
  // Apply hold limit when writing press-time registers (0x28, 0x2A, 0x2C).
  if (size == 2 && (reg == 0x28 || reg == 0x2A || reg == 0x2C)) {
    uint16_t requested = getFakeU16(*board, reg);
    if (requested > board->maxPressUnits) {
      setFakeU16(board, reg, board->maxPressUnits);
    }
  }
  return true;
}

bool fakeRead(void* ctx, uint8_t busAddr, uint8_t reg, uint8_t* data,
              size_t size) {
  auto* board = static_cast<FakeUnitBoard*>(ctx);
  board->readCalls++;
  if (busAddr != board->busAddr) return false;
  if (board->failNextReads > 0) {
    board->failNextReads--;
    return false;
  }
  for (size_t i = 0; i < size; ++i) {
    data[i] = board->regs[static_cast<uint8_t>(reg + i)];
  }
  return true;
}

recoverbot::UnitBus makeFakeBus(FakeUnitBoard* board) {
  return {fakeWrite, fakeRead, board};
}

}  // namespace

void test_unit_identify_checks_address_and_retries_once() {
  FakeUnitBoard board;
  board.busAddr = 12;
  board.regs[0xFE] = 0xF1;
  board.regs[0xFF] = 12;
  recoverbot::UnitBus bus = makeFakeBus(&board);

  uint8_t version = 0;
  TEST_ASSERT_TRUE(recoverbot::unitIdentify(bus, 12, &version));
  TEST_ASSERT_EQUAL_UINT8(0xF1, version);
  TEST_ASSERT_EQUAL_INT(1, board.readCalls);

  // Recovers from one transient read glitch, fails after two consecutive ones.
  board.failNextReads = 1;
  board.readCalls = 0;
  TEST_ASSERT_TRUE(recoverbot::unitIdentify(bus, 12, &version));
  TEST_ASSERT_EQUAL_INT(2, board.readCalls);

  board.failNextReads = 2;
  board.readCalls = 0;
  TEST_ASSERT_FALSE(recoverbot::unitIdentify(bus, 12, &version));
  TEST_ASSERT_EQUAL_INT(2, board.readCalls);

  // Address reported in 0xFF must match the probed address.
  board.regs[0xFF] = 13;
  TEST_ASSERT_FALSE(recoverbot::unitIdentify(bus, 12, &version));

  // Missing board fails after retry exhaustion.
  board.readCalls = 0;
  TEST_ASSERT_FALSE(recoverbot::unitIdentify(bus, 15, &version));
  TEST_ASSERT_EQUAL_INT(2, board.readCalls);

  // Null version pointer is rejected without touching the bus.
  board.readCalls = 0;
  TEST_ASSERT_FALSE(recoverbot::unitIdentify(bus, 12, nullptr));
  TEST_ASSERT_EQUAL_INT(0, board.readCalls);
}

void test_unit_times_presses_validates_pulse_bounds_and_retries() {
  FakeUnitBoard board;
  recoverbot::UnitBus bus = makeFakeBus(&board);
  bool selfTimed = true;

  // Vendor 0xF0 firmware answers 0xFFFF for unimplemented registers: read
  // succeeds and reports selfTimed == false.
  setFakeU16(&board, 0x32, 0xFFFF);
  TEST_ASSERT_TRUE(recoverbot::unitTimesPresses(bus, 10, &selfTimed));
  TEST_ASSERT_FALSE(selfTimed);

  setFakeU16(&board, 0x32, 0);
  TEST_ASSERT_TRUE(recoverbot::unitTimesPresses(bus, 10, &selfTimed));
  TEST_ASSERT_FALSE(selfTimed);
  setFakeU16(&board, 0x32, 499);
  TEST_ASSERT_TRUE(recoverbot::unitTimesPresses(bus, 10, &selfTimed));
  TEST_ASSERT_FALSE(selfTimed);
  setFakeU16(&board, 0x32, 2501);
  TEST_ASSERT_TRUE(recoverbot::unitTimesPresses(bus, 10, &selfTimed));
  TEST_ASSERT_FALSE(selfTimed);

  // Valid bounds [500, 2500] succeed, including after one transient read error.
  setFakeU16(&board, 0x32, 500);
  TEST_ASSERT_TRUE(recoverbot::unitTimesPresses(bus, 10, &selfTimed));
  TEST_ASSERT_TRUE(selfTimed);
  setFakeU16(&board, 0x32, 2500);
  board.failNextReads = 1;
  selfTimed = false;
  TEST_ASSERT_TRUE(recoverbot::unitTimesPresses(bus, 10, &selfTimed));
  TEST_ASSERT_TRUE(selfTimed);

  // Exhausting retries returns false (bus error, distinct from non-self-timed).
  board.failNextReads = 2;
  TEST_ASSERT_FALSE(recoverbot::unitTimesPresses(bus, 10, &selfTimed));
  TEST_ASSERT_FALSE(recoverbot::unitTimesPresses(bus, 10, nullptr));
}

void test_unit_set_tick_and_release_enforce_channel_bounds() {
  FakeUnitBoard board;
  recoverbot::UnitBus bus = makeFakeBus(&board);

  // Transient write failure recovers on retry; two consecutive failures fail.
  board.failNextWrites = 1;
  TEST_ASSERT_TRUE(recoverbot::unitSetTick(bus, 10, 2, 360));
  TEST_ASSERT_EQUAL_UINT16(1758, getFakeU16(board, 0x14));

  board.failNextWrites = 2;
  TEST_ASSERT_FALSE(recoverbot::unitSetTick(bus, 10, 2, 300));
  TEST_ASSERT_EQUAL_UINT16(1758, getFakeU16(board, 0x14));

  // Out-of-range channels must be rejected without touching the bus.
  board.writeCalls = 0;
  TEST_ASSERT_FALSE(recoverbot::unitSetTick(bus, 10, 3, 360));
  TEST_ASSERT_FALSE(recoverbot::unitSetTick(bus, 10, 95, 360));
  TEST_ASSERT_FALSE(recoverbot::unitSetTick(bus, 10, 255, 360));
  TEST_ASSERT_EQUAL_INT(0, board.writeCalls);

  // Release writes 0 to the channel's press-time register and guards bounds.
  setFakeU16(&board, 0x2A, 500);
  TEST_ASSERT_TRUE(recoverbot::unitRelease(bus, 10, 1));
  TEST_ASSERT_EQUAL_UINT16(0, getFakeU16(board, 0x2A));

  board.writeCalls = 0;
  TEST_ASSERT_FALSE(recoverbot::unitRelease(bus, 10, 3));
  TEST_ASSERT_EQUAL_INT(0, board.writeCalls);
}

void test_unit_press_clamps_hold_limit_and_rejects_invalid_inputs() {
  FakeUnitBoard board;
  recoverbot::UnitBus bus = makeFakeBus(&board);
  uint32_t accepted = 0;

  // Normal press under hold limit reports requested duration.
  TEST_ASSERT_TRUE(recoverbot::unitPress(bus, 10, 0, 30000, &accepted));
  TEST_ASSERT_EQUAL_UINT32(30000, accepted);

  // Press exceeding the unit's 90 s hold limit reports the cut duration.
  TEST_ASSERT_TRUE(recoverbot::unitPress(bus, 10, 1, 100000, &accepted));
  TEST_ASSERT_EQUAL_UINT32(90000, accepted);

  // ms == 0 writes 1 unit (10 ms) and preserves accepted == 0.
  TEST_ASSERT_TRUE(recoverbot::unitPress(bus, 10, 2, 0, &accepted));
  TEST_ASSERT_EQUAL_UINT16(1, getFakeU16(board, 0x2C));
  TEST_ASSERT_EQUAL_UINT32(0, accepted);

  // If the unit reads back 0 (press did not start), fail.
  board.maxPressUnits = 0;
  TEST_ASSERT_FALSE(recoverbot::unitPress(bus, 10, 0, 1000, &accepted));

  // Null pointer and out-of-range channel fail without touching the bus.
  board.maxPressUnits = 9000;
  board.writeCalls = 0;
  TEST_ASSERT_FALSE(recoverbot::unitPress(bus, 10, 0, 1000, nullptr));
  TEST_ASSERT_FALSE(recoverbot::unitPress(bus, 10, 3, 1000, &accepted));
  TEST_ASSERT_EQUAL_INT(0, board.writeCalls);
}

void test_unit_calibration_read_save_and_mismatch() {
  FakeUnitBoard board;
  recoverbot::UnitBus bus = makeFakeBus(&board);

  TEST_ASSERT_TRUE(recoverbot::unitSaveCal(bus, 10, 1, {375, 300}));
  TEST_ASSERT_EQUAL_UINT8(1, board.regs[0xF0]);

  recoverbot::ServoTicks got = {};
  TEST_ASSERT_TRUE(recoverbot::unitReadCal(bus, 10, 1, &got));
  TEST_ASSERT_EQUAL_UINT16(375, got.press);
  TEST_ASSERT_EQUAL_UINT16(300, got.release);

  // If readback does not match written ticks, unitSaveCal fails.
  board.rejectSave = true;
  TEST_ASSERT_FALSE(recoverbot::unitSaveCal(bus, 10, 1, {395, 290}));

  // Out-of-range channel (e.g. 3 aliasing 0x38 or 95 aliasing 0xF0) and ticks
  // outside valid servo pulse bounds (e.g. > kMaxPwmTick or < 500 / > 2500 us)
  // fail without touching the bus or flash.
  board.rejectSave = false;
  board.writeCalls = 0;
  board.readCalls = 0;
  TEST_ASSERT_FALSE(recoverbot::unitSaveCal(bus, 10, 3, {375, 300}));
  TEST_ASSERT_FALSE(recoverbot::unitSaveCal(bus, 10, 95, {375, 300}));
  TEST_ASSERT_FALSE(recoverbot::unitSaveCal(bus, 10, 0, {4096, 300}));
  TEST_ASSERT_FALSE(recoverbot::unitSaveCal(bus, 10, 0, {360, 4096}));
  TEST_ASSERT_FALSE(recoverbot::unitSaveCal(bus, 10, 0, {50, 300}));
  TEST_ASSERT_FALSE(recoverbot::unitSaveCal(bus, 10, 0, {600, 300}));
  TEST_ASSERT_FALSE(recoverbot::unitReadCal(bus, 10, 3, &got));
  TEST_ASSERT_FALSE(recoverbot::unitReadCal(bus, 10, 0, nullptr));
  TEST_ASSERT_EQUAL_INT(0, board.writeCalls);
  TEST_ASSERT_EQUAL_INT(0, board.readCalls);
}

void test_unit_read_state_handles_self_timed_and_controller_timed() {
  FakeUnitBoard board;
  setFakeU16(&board, 0x10, 1500);
  setFakeU16(&board, 0x12, 1758);
  setFakeU16(&board, 0x14, 1465);
  setFakeU16(&board, 0x28, 0);
  setFakeU16(&board, 0x2A, 250);
  setFakeU16(&board, 0x2C, 900);
  recoverbot::UnitBus bus = makeFakeBus(&board);

  recoverbot::UnitState state = {};
  TEST_ASSERT_TRUE(recoverbot::unitReadState(
      bus, 10, recoverbot::BoardKind::kSelfTimedUnit, &state));
  TEST_ASSERT_EQUAL_UINT16(1500, state.pulseUs[0]);
  TEST_ASSERT_EQUAL_UINT16(1758, state.pulseUs[1]);
  TEST_ASSERT_EQUAL_UINT16(1465, state.pulseUs[2]);
  TEST_ASSERT_EQUAL_UINT32(0, state.leftMs[0]);
  TEST_ASSERT_EQUAL_UINT32(2500, state.leftMs[1]);
  TEST_ASSERT_EQUAL_UINT32(9000, state.leftMs[2]);

  // Controller-timed units leave leftMs zero without reading 0x28..0x2C.
  board.readCalls = 0;
  TEST_ASSERT_TRUE(
      recoverbot::unitReadState(bus, 10, recoverbot::BoardKind::kUnit, &state));
  TEST_ASSERT_EQUAL_INT(3, board.readCalls);
  TEST_ASSERT_EQUAL_UINT32(0, state.leftMs[0]);
  TEST_ASSERT_EQUAL_UINT32(0, state.leftMs[1]);
  TEST_ASSERT_EQUAL_UINT32(0, state.leftMs[2]);

  // Exhausting retries returns false.
  board.failNextReads = 2;
  TEST_ASSERT_FALSE(recoverbot::unitReadState(
      bus, 10, recoverbot::BoardKind::kSelfTimedUnit, &state));
  TEST_ASSERT_FALSE(recoverbot::unitReadState(
      bus, 10, recoverbot::BoardKind::kSelfTimedUnit, nullptr));
}

void test_board_kind_helpers() {
  TEST_ASSERT_EQUAL_INT(16,
                        recoverbot::channelsForBoardKind(
                            recoverbot::BoardKind::kPca9685));
  TEST_ASSERT_EQUAL_INT(3,
                        recoverbot::channelsForBoardKind(
                            recoverbot::BoardKind::kUnit));
  TEST_ASSERT_EQUAL_INT(3,
                        recoverbot::channelsForBoardKind(
                            recoverbot::BoardKind::kSelfTimedUnit));

  TEST_ASSERT_FALSE(recoverbot::isUnitCalibrated(0, {360, 300}));
  TEST_ASSERT_TRUE(recoverbot::isUnitCalibrated(0, {375, 300}));
  TEST_ASSERT_TRUE(recoverbot::isUnitCalibrated(0, {360, 290}));

  TEST_ASSERT_TRUE(
      recoverbot::shouldRetryUnitRelease(recoverbot::BoardKind::kUnit, false));
  TEST_ASSERT_FALSE(
      recoverbot::shouldRetryUnitRelease(recoverbot::BoardKind::kUnit, true));
  TEST_ASSERT_FALSE(recoverbot::shouldRetryUnitRelease(
      recoverbot::BoardKind::kSelfTimedUnit, false));
  TEST_ASSERT_FALSE(recoverbot::shouldRetryUnitRelease(
      recoverbot::BoardKind::kPca9685, false));
}

void test_logo_anim_frame_stepping_and_wraparound() {
  recoverbot::LogoAnimState state = {0, 1000};

  // Null state or <=1 frame never advances.
  TEST_ASSERT_FALSE(recoverbot::advanceLogoAnimFrame(nullptr, 2000, 125, 4, 1));
  TEST_ASSERT_FALSE(recoverbot::advanceLogoAnimFrame(&state, 2000, 125, 0, 1));
  TEST_ASSERT_FALSE(recoverbot::advanceLogoAnimFrame(&state, 2000, 125, 1, 1));
  TEST_ASSERT_EQUAL_UINT32(0, state.frameIdx);
  TEST_ASSERT_EQUAL_UINT32(1000, state.lastFrameMs);

  // Respects current frame delay before advancing from entry frame 0 to 1.
  TEST_ASSERT_FALSE(recoverbot::advanceLogoAnimFrame(&state, 1124, 125, 4, 1));
  TEST_ASSERT_EQUAL_UINT32(0, state.frameIdx);
  TEST_ASSERT_TRUE(recoverbot::advanceLogoAnimFrame(&state, 1125, 125, 4, 1));
  TEST_ASSERT_EQUAL_UINT32(1, state.frameIdx);
  TEST_ASSERT_EQUAL_UINT32(1125, state.lastFrameMs);

  // Advances sequentially up to frameCount - 1, then wraps to loopStartFrame.
  TEST_ASSERT_TRUE(recoverbot::advanceLogoAnimFrame(&state, 1250, 125, 4, 1));
  TEST_ASSERT_EQUAL_UINT32(2, state.frameIdx);
  TEST_ASSERT_TRUE(recoverbot::advanceLogoAnimFrame(&state, 1375, 125, 4, 1));
  TEST_ASSERT_EQUAL_UINT32(3, state.frameIdx);

  // Final resting frame waits its full 2000 ms delay and wraps back to 1.
  TEST_ASSERT_FALSE(recoverbot::advanceLogoAnimFrame(&state, 3374, 2000, 4, 1));
  TEST_ASSERT_TRUE(recoverbot::advanceLogoAnimFrame(&state, 3375, 2000, 4, 1));
  TEST_ASSERT_EQUAL_UINT32(1, state.frameIdx);
  TEST_ASSERT_EQUAL_UINT32(3375, state.lastFrameMs);

  // Unsigned millis() wraparound across UINT32_MAX.
  state = {1, 0xFFFFFFA0UL};
  TEST_ASSERT_FALSE(
      recoverbot::advanceLogoAnimFrame(&state, 0x0000001CUL, 125, 4, 1));
  TEST_ASSERT_EQUAL_UINT32(1, state.frameIdx);
  TEST_ASSERT_TRUE(
      recoverbot::advanceLogoAnimFrame(&state, 0x0000001DUL, 125, 4, 1));
  TEST_ASSERT_EQUAL_UINT32(2, state.frameIdx);
  TEST_ASSERT_EQUAL_UINT32(0x0000001DUL, state.lastFrameMs);

  // Out-of-range loopStartFrame safely falls back to 0.
  state = {3, 500};
  TEST_ASSERT_TRUE(recoverbot::advanceLogoAnimFrame(&state, 700, 125, 4, 4));
  TEST_ASSERT_EQUAL_UINT32(0, state.frameIdx);
}

int main(int argc, char** argv) {
  UNITY_BEGIN();
  RUN_TEST(test_tick_safety_is_inclusive);
  RUN_TEST(test_default_ticks_follow_channel_groups);
  RUN_TEST(test_calibration_keys_are_stable);
  RUN_TEST(test_calibration_pack_round_trips_safe_ticks);
  RUN_TEST(test_calibration_unpack_rejects_empty_and_unsafe_ticks);
  RUN_TEST(test_screen_log_filters_empty_and_separator_lines);
  RUN_TEST(test_unit_boards_map_to_host_board_addresses);
  RUN_TEST(test_ticks_convert_to_pulse_widths);
  RUN_TEST(test_every_tick_survives_the_round_trip);
  RUN_TEST(test_press_time_is_never_shorter_than_asked);
  RUN_TEST(test_unit_calibration_keys_differ_from_pca9685_keys);
  RUN_TEST(test_unit_identify_checks_address_and_retries_once);
  RUN_TEST(test_unit_times_presses_validates_pulse_bounds_and_retries);
  RUN_TEST(test_unit_set_tick_and_release_enforce_channel_bounds);
  RUN_TEST(test_unit_press_clamps_hold_limit_and_rejects_invalid_inputs);
  RUN_TEST(test_unit_calibration_read_save_and_mismatch);
  RUN_TEST(test_unit_read_state_handles_self_timed_and_controller_timed);
  RUN_TEST(test_board_kind_helpers);
  RUN_TEST(test_logo_anim_frame_stepping_and_wraparound);
  return UNITY_END();
}
