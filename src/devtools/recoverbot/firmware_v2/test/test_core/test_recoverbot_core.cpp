#include <unity.h>

#include <RecoverBotCore.h>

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
  return UNITY_END();
}
