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

package com.google.devtools.mobileharness.api.devicemanager.dispatcher;

import static com.google.common.collect.ImmutableMap.toImmutableMap;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.deviceinfra.platform.android.sdk.fastboot.Enums.FastbootDeviceState;
import com.google.devtools.deviceinfra.platform.android.sdk.fastboot.Fastboot;
import com.google.devtools.mobileharness.api.devicemanager.detector.model.DetectionResult;
import com.google.devtools.mobileharness.api.devicemanager.detector.model.DetectionResult.DetectionType;
import com.google.devtools.mobileharness.api.devicemanager.detector.model.DetectionResults;
import com.google.devtools.mobileharness.api.devicemanager.dispatcher.model.DispatchResult.DispatchType;
import com.google.devtools.mobileharness.api.devicemanager.dispatcher.model.DispatchResults;
import com.google.devtools.mobileharness.api.devicemanager.dispatcher.util.DeviceIdGenerator;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.lab.DeviceId;
import com.google.devtools.mobileharness.platform.android.sdktool.adb.DeviceState;
import com.google.devtools.mobileharness.shared.util.error.MoreThrowables;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import com.google.wireless.qa.mobileharness.shared.android.Aapt;
import com.google.wireless.qa.mobileharness.shared.util.DeviceUtil;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Dispatcher for Android real devices. */
public class AndroidRealDeviceDispatcher extends CacheableDispatcher {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  // Mirror AndroidRealDeviceConstants device type names without introducing a circular dep on
  // shared/api.
  private static final String ANDROID_ONLINE_DEVICE = "AndroidOnlineDevice";
  private static final String ANDROID_FASTBOOT_DEVICE = "AndroidFastbootDevice";
  private static final String ANDROID_RECOVERY_DEVICE = "AndroidRecoveryDevice";

  private final DeviceIdGenerator deviceIdGenerator;

  public AndroidRealDeviceDispatcher() {
    this(new DeviceIdGenerator());
  }

  @VisibleForTesting
  AndroidRealDeviceDispatcher(DeviceIdGenerator deviceIdGenerator) {
    this.deviceIdGenerator = deviceIdGenerator;
  }

  @Override
  public Optional<String> precondition() {
    logger.atInfo().log("Checking environment for %s", getClass().getSimpleName());

    // Checks fastboot.
    List<String> errors = new ArrayList<>();
    if (Flags.enableFastbootInAndroidRealDevice.getNonNull()) {
      try {
        new Fastboot().checkFastboot();
      } catch (MobileHarnessException e) {
        errors.add(MoreThrowables.shortDebugString(e));
      }
    }

    // Checks AAPT.
    try {
      new Aapt().checkAapt();
    } catch (MobileHarnessException e) {
      errors.add(MoreThrowables.shortDebugString(e));
    }

    return errors.isEmpty() ? Optional.empty() : Optional.of(errors.toString());
  }

  @Override
  public Map<String, DispatchType> dispatchLiveDevices(
      DetectionResults detectionResults, DispatchResults dispatchResults) {
    ImmutableList.Builder<DetectionResult> results = ImmutableList.builder();
    results.addAll(detectionResults.getByTypeAndDetail(DetectionType.ADB, DeviceState.DEVICE));
    if (!DeviceUtil.inSharedLab()) {
      results.addAll(detectionResults.getByTypeAndDetail(DetectionType.ADB, DeviceState.RECOVERY));
    }
    results.addAll(
        detectionResults.getByTypeAndDetail(DetectionType.FASTBOOT, FastbootDeviceState.FASTBOOT));

    // Handle duplicate device IDs when collecting dispatch results(b/438644277).
    return results.build().stream()
        .collect(
            toImmutableMap(
                DetectionResult::deviceControlId,
                v -> DispatchType.LIVE,
                (oldValue, newValue) -> newValue));
  }

  @Override
  public DeviceId generateDeviceId(String deviceControlId) {
    return deviceIdGenerator.getAndroidDeviceId(deviceControlId);
  }

  @Override
  public boolean isDeviceModeChanged(
      String deviceControlId, Set<String> currentDeviceTypes, DetectionResults detectionResults) {
    if (!Flags.shouldManageDevices.getNonNull()
        || !Flags.enableDeviceStateChangeRecover.getNonNull()) {
      return false;
    }

    boolean hasOnlineDetection =
        hasDetection(detectionResults, deviceControlId, DetectionType.ADB, DeviceState.DEVICE);
    boolean hasRecoveryDetection =
        hasDetection(detectionResults, deviceControlId, DetectionType.ADB, DeviceState.RECOVERY);
    boolean hasFastbootDetection =
        Flags.enableFastbootInAndroidRealDevice.getNonNull()
            && hasDetection(
                detectionResults,
                deviceControlId,
                DetectionType.FASTBOOT,
                FastbootDeviceState.FASTBOOT);

    // Online, fastboot, and recovery modes all dispatch to AndroidRealDevice. Restart the runner
    // as soon as an active detection confirms a different mode rather than waiting for the
    // periodic 5-minute checkDevice() cycle (and never treat transient empty detections as
    // changed).
    if (currentDeviceTypes.contains(ANDROID_ONLINE_DEVICE)) {
      return !hasOnlineDetection && (hasFastbootDetection || hasRecoveryDetection);
    }
    if (currentDeviceTypes.contains(ANDROID_FASTBOOT_DEVICE)) {
      return !hasFastbootDetection && (hasOnlineDetection || hasRecoveryDetection);
    }
    if (currentDeviceTypes.contains(ANDROID_RECOVERY_DEVICE)) {
      return !hasRecoveryDetection && (hasOnlineDetection || hasFastbootDetection);
    }
    return false;
  }

  private static boolean hasDetection(
      DetectionResults detectionResults,
      String deviceControlId,
      DetectionType detectionType,
      Object detail) {
    return detectionResults.getByDeviceControlId(deviceControlId).stream()
        .anyMatch(result ->
            result.detectionType().equals(detectionType)
                && result.detectionDetail().equals(Optional.of(detail)));
  }
}
