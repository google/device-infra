/*
 * Copyright 2022 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.wireless.qa.mobileharness.shared.android;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Ascii;
import com.google.devtools.deviceinfra.platform.android.lightning.internal.sdk.adb.Adb;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessExceptions;
import com.google.wireless.qa.mobileharness.shared.api.device.Device;
import com.google.wireless.qa.mobileharness.shared.constant.Dimension.Name;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;
import javax.annotation.Nullable;

/** Utility methods for controlling the Android runtime charging. */
public class RuntimeChargingUtil {

  /** Device model of an Android device. */
  public enum SupportedDeviceModel {
    NEXUS_5X("nexus 5x", 1),
    NEXUS_6P("nexus 6p", 1),
    PIXEL("pixel", 1, 0),
    PIXEL_XL("pixel xl", 1, 0),
    PIXEL_2("pixel 2", 5),
    PIXEL_2_XL("pixel 2 xl", 5),
    PIXEL_3("pixel 3", 5, 1),
    PIXEL_3_XL("pixel 3 xl", 5, 1),
    // Daydream/Tango devices.
    TANGO_ASUSSIVA("asus_a002", 1);
    private final String model;
    private final int chargerControlMethodsIndex;
    private final int setFullChargeLevelMethodIndex;

    SupportedDeviceModel(
        String model, int chargerControlMethodsIndex, int setFullChargeLevelMethodIndex) {
      this.model = model;
      this.chargerControlMethodsIndex = chargerControlMethodsIndex;
      this.setFullChargeLevelMethodIndex = setFullChargeLevelMethodIndex;
    }

    SupportedDeviceModel(String model, int chargerControlMethodsIndex) {
      this(model, chargerControlMethodsIndex, /* setFullChargeLevelMethodIndex= */ -1);
    }
  }

  @VisibleForTesting
  static final String[][] ADB_SHELL_BATTERY_CHARGER_CONTROL_METHODS = {
    new String[] {
      "echo -n 0xc0 > /d/bq24192/INPUT_SRC_CONT", "echo -n 0x4a > /d/bq24192/INPUT_SRC_CONT"
    },
    new String[] {
      "echo -n 0 > /sys/class/power_supply/battery/charging_enabled",
      "echo -n 1 > /sys/class/power_supply/battery/charging_enabled"
    },
    new String[] {
      "mount -t debugfs debugfs /sys/kernel/debug; \\"
          + "echo -n 0x08 > /d/pm8921_chg/CHG_CNTRL_3; \\"
          + "echo -n 0 > /sys/class/power_supply/battery/charger_control",
      "echo -n 0x88 > /d/pm8921_chg/CHG_CNTRL_3; \\"
          + "echo -n 1 > /sys/class/power_supply/battery/charger_control"
    },
    new String[] {
      "echo -n 0 > /sys/class/power_supply/battery/charger_control",
      "echo -n 1 > /sys/class/power_supply/battery/charger_control"
    },
    new String[] {
      "echo -n 0x40 > /d/bq24296/00_BQ00_INPUT_SRC_CONT",
      "echo -n 0x42 > /d/bq24296/00_BQ00_INPUT_SRC_CONT"
    },
    new String[] {
      "echo -n 1 > /sys/class/power_supply/battery/input_suspend",
      "echo -n 0 > /sys/class/power_supply/battery/input_suspend"
    },
  };

  static final String[] ADB_SHELL_BATERRY_FULL_LEVEL_METHODS = {
    "echo -n %d > /sys/class/power_supply/battery/full_level",
    "setprop persist.vendor.charge.stop.level %d"
  };

  // Modern Pixel devices expose google_charger charge_stop_level on sysfs (Tensor and Qualcomm
  // paths) and persist the limit in persist.vendor.charge.stop.level across reboots. Lower a
  // conflicting charge_start_level (>= target) to 0 first because google_charger rejects
  // stop <= start with -EINVAL, and guard the sysfs write because rewriting the active threshold
  // also returns -EINVAL.
  @VisibleForTesting
  static final String ADB_SHELL_PIXEL_FULL_LEVEL_ROOTED =
      "for d in /sys/devices/platform/google,charger /sys/devices/platform/soc/soc:google,charger;"
          + " do p=\"$d/charge_stop_level\";"
          + " if [ -e \"$p\" ]; then"
          + " s=\"$d/charge_start_level\";"
          + " if [ -e \"$s\" ]; then"
          + " cur_start=$(cat \"$s\") || exit $?;"
          + " if [ \"$cur_start\" -ge %1$d ]; then"
          + " echo 0 > \"$s\" || exit $?;"
          + " [ \"$(getprop persist.vendor.charge.start.level)\" = \"0\" ]"
          + " || setprop persist.vendor.charge.start.level 0 || exit $?;"
          + " fi;"
          + " fi;"
          + " (grep -qx %1$d \"$p\" || echo %1$d > \"$p\")"
          + " && ([ \"$(getprop persist.vendor.charge.stop.level)\" = \"%1$d\" ]"
          + " || setprop persist.vendor.charge.stop.level %1$d);"
          + " exit $?;"
          + " fi;"
          + " done;"
          + " echo 'charge_stop_level sysfs node not found' >&2; exit 1";

  @VisibleForTesting
  static final String ADB_SHELL_PIXEL_LIMIT_TO_80_UNROOTED =
      "settings put secure charge_optimization_mode 1"
          + " && settings put secure adaptive_charging_enabled 0";

  private static final int UNROOTED_PIXEL_CHARGE_LIMIT_PERCENT = 80;
  private static final int MIN_SDK_FOR_CHARGE_OPTIMIZATION_MODE = 35;

  private final Adb adb;

  public RuntimeChargingUtil() {
    this(new Adb());
  }

  @VisibleForTesting
  RuntimeChargingUtil(Adb adb) {
    this.adb = adb;
  }

  /**
   * Sets the system level discharge/charge status of the supported devices.
   *
   * <p>See {@link RuntimeChargingUtil.SupportedDeviceModel} for supported device models.
   *
   * @param device device
   * @param charge set to true for runtime charging the device
   */
  public void charge(Device device, boolean charge)
      throws MobileHarnessException, InterruptedException {
    // An exception will be thrown if the device is not supported.
    SupportedDeviceModel model = getRuntimeChargingModel(device);
    if (model == null) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_RUNTIME_CHARGING_ERROR,
          "Runtime charge is not supported for given device.");
    }
    String unused =
        adb.runShellWithRetry(
            device.getDeviceId(),
            ADB_SHELL_BATTERY_CHARGER_CONTROL_METHODS[model.chargerControlMethodsIndex][
                charge ? 1 : 0]);
  }

  /**
   * Sets full charge level for the device.
   *
   * <p>Supports legacy models in {@link SupportedDeviceModel} with a configured full-charge-level
   * command, plus modern Google Pixel phones, foldables, and tablets (arbitrary 1-100 when rooted,
   * or best-effort 80% via {@code charge_optimization_mode} on unrooted Android 15+ / SDK 35+
   * devices, which is applied asynchronously when supported by the build and may be a no-op on
   * early Android 15 builds or builds lacking the charging-policy observer).
   *
   * @param device device
   * @param level full charge level, 1-100
   * @throws MobileHarnessException if device doesn't support setting full charge level
   */
  public void setFullChargeLevel(Device device, int level)
      throws MobileHarnessException, InterruptedException {
    MobileHarnessExceptions.check(
        level > 0 && level <= 100,
        AndroidErrorId.ANDROID_RUNTIME_CHARGING_ERROR,
        () -> "Incorrect battery level");

    String modelName = getRequiredModel(device);
    SupportedDeviceModel legacyModel = findSupportedDeviceModel(modelName);
    if (legacyModel != null) {
      if (legacyModel.setFullChargeLevelMethodIndex < 0) {
        throw new MobileHarnessException(
            AndroidErrorId.ANDROID_RUNTIME_CHARGING_ERROR,
            "Setting full charge level is not supported for given device.");
      }
      String unused =
          adb.runShellWithRetry(
              device.getDeviceId(),
              String.format(
                  Locale.ROOT,
                  ADB_SHELL_BATERRY_FULL_LEVEL_METHODS[legacyModel.setFullChargeLevelMethodIndex],
                  level));
      return;
    }

    if (isModernPixelDevice(device, modelName)) {
      String command = getModernPixelFullChargeLevelCommand(device, level);
      String unused = adb.runShellWithRetry(device.getDeviceId(), command);
      return;
    }

    throw new MobileHarnessException(
        AndroidErrorId.ANDROID_RUNTIME_CHARGING_ERROR,
        "Setting full charge level is not supported for given device.");
  }

  private static String getRequiredModel(Device device) throws MobileHarnessException {
    List<String> deviceModels = device.getDimension(Name.MODEL);
    if (deviceModels == null || deviceModels.isEmpty() || deviceModels.get(0) == null) {
      throw new MobileHarnessException(
          AndroidErrorId.ANDROID_RUNTIME_CHARGING_ERROR,
          "Cannot get the model name of the given device.");
    }
    return deviceModels.get(0);
  }

  private static @Nullable SupportedDeviceModel findSupportedDeviceModel(String model) {
    for (SupportedDeviceModel supportedDeviceModel : SupportedDeviceModel.values()) {
      if (Ascii.equalsIgnoreCase(supportedDeviceModel.model, model)) {
        return supportedDeviceModel;
      }
    }
    return null;
  }

  private @Nullable SupportedDeviceModel getSupportedDeviceModel(Device device)
      throws MobileHarnessException {
    return findSupportedDeviceModel(getRequiredModel(device));
  }

  private static boolean isModernPixelDevice(Device device, String model) {
    if (!hasDimensionIgnoreCase(device, Name.BRAND, "google")) {
      return false;
    }
    String lowerModel = Ascii.toLowerCase(model);
    return lowerModel.startsWith("pixel ")
        && !lowerModel.equals("pixel c")
        && !lowerModel.startsWith("pixel watch");
  }

  private static String getModernPixelFullChargeLevelCommand(Device device, int level)
      throws MobileHarnessException {
    if (hasDimensionIgnoreCase(device, Name.ROOTED, "true")) {
      return String.format(Locale.ROOT, ADB_SHELL_PIXEL_FULL_LEVEL_ROOTED, level);
    }
    OptionalInt sdkVersion = getSdkVersion(device);
    if (level == UNROOTED_PIXEL_CHARGE_LIMIT_PERCENT
        && sdkVersion.isPresent()
        && sdkVersion.getAsInt() >= MIN_SDK_FOR_CHARGE_OPTIMIZATION_MODE) {
      return ADB_SHELL_PIXEL_LIMIT_TO_80_UNROOTED;
    }
    throw new MobileHarnessException(
        AndroidErrorId.ANDROID_RUNTIME_CHARGING_ERROR,
        String.format(
            Locale.ROOT,
            "Setting full charge level to %d is not supported for unrooted Pixel device (sdk=%s);"
                + " only level %d is supported on SDK %d+.",
            level,
            sdkVersion.isPresent() ? sdkVersion.getAsInt() : "unknown",
            UNROOTED_PIXEL_CHARGE_LIMIT_PERCENT,
            MIN_SDK_FOR_CHARGE_OPTIMIZATION_MODE));
  }

  private static boolean hasDimensionIgnoreCase(Device device, Name name, String expected) {
    List<String> values = device.getDimension(name);
    if (values == null || values.isEmpty()) {
      return false;
    }
    for (String value : values) {
      if (value != null && Ascii.equalsIgnoreCase(value, expected)) {
        return true;
      }
    }
    return false;
  }

  private static OptionalInt getSdkVersion(Device device) {
    List<String> sdkVersions = device.getDimension(Name.SDK_VERSION);
    if (sdkVersions == null || sdkVersions.isEmpty() || sdkVersions.get(0) == null) {
      return OptionalInt.empty();
    }
    try {
      return OptionalInt.of(Integer.parseInt(sdkVersions.get(0).trim()));
    } catch (NumberFormatException e) {
      return OptionalInt.empty();
    }
  }

  /**
   * Returns the legacy {@link SupportedDeviceModel} supporting full charge level control, or {@code
   * null} otherwise. Modern Pixel devices handled by {@link #setFullChargeLevel} are not listed in
   * {@link SupportedDeviceModel}.
   */
  public @Nullable SupportedDeviceModel getFullChargingLevelModel(Device device)
      throws MobileHarnessException {
    SupportedDeviceModel model = getSupportedDeviceModel(device);
    if (model == null || model.setFullChargeLevelMethodIndex < 0) {
      return null;
    }
    return model;
  }

  public @Nullable SupportedDeviceModel getRuntimeChargingModel(Device device)
      throws MobileHarnessException {
    return getSupportedDeviceModel(device);
  }
}
