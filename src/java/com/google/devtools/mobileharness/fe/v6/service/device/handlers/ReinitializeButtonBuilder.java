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

/*
 * Copyright 2026 Google LLC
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

package com.google.devtools.mobileharness.fe.v6.service.device.handlers;

import static com.google.common.collect.ImmutableList.toImmutableList;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.primitives.Ints;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.common.ActionButtonState;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.ReinitializeActionInfo;
import com.google.devtools.mobileharness.fe.v6.service.util.FeatureManagerFactory;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Utility class to build {@link ReinitializeActionInfo} for the ATS reinitialize action. */
@Singleton
class ReinitializeButtonBuilder {

  private static final String DEVICE_TYPE_ANDROID_REAL = "AndroidRealDevice";
  private static final String DEVICE_TYPE_FAILED = "FailedDevice";
  private static final String DIMENSION_OMNI_MODE_USAGE = "omni_mode_usage";
  private static final String DIMENSION_SDK_VERSION = "sdk_version";
  private static final int FACTORY_RESET_MIN_SDK_VERSION = 29;
  private static final ImmutableSet<String> FACTORY_RESET_OMNI_MODE_USAGES =
      ImmutableSet.of("dda", "public_testing", "internal_testing");

  private static final String TOOLTIP_ENABLED = "Reinitialize the device with its latest config";
  private static final String TOOLTIP_MISSING = "The device isn't connected to its lab server.";
  private static final String TOOLTIP_FAILED_DEVICE =
      "The device failed to initialize. The lab server retries it on its own.";
  private static final String TOOLTIP_DRAINING =
      "The lab server is draining and can't reinitialize devices now.";

  private final FeatureManagerFactory featureManagerFactory;

  @Inject
  ReinitializeButtonBuilder(FeatureManagerFactory featureManagerFactory) {
    this.featureManagerFactory = featureManagerFactory;
  }

  /**
   * Builds {@link ReinitializeActionInfo} for ATS deployments connected to the config service, or
   * {@link Optional#empty()} when the feature is not enabled (including all Google internal
   * builds).
   */
  public Optional<ReinitializeActionInfo> build(DeviceInfo deviceInfo, UniverseScope universe) {
    if (!featureManagerFactory.create(universe).isDeviceReinitializeFeatureEnabled()) {
      return Optional.empty();
    }

    ActionButtonState.Builder state =
        ActionButtonState.newBuilder().setVisible(true).setIsReady(true);

    List<String> deviceTypes = deviceInfo.getDeviceFeature().getTypeList();
    DeviceStatus status = deviceInfo.getDeviceStatus();

    if (status == DeviceStatus.MISSING) {
      state.setEnabled(false).setTooltip(TOOLTIP_MISSING);
    } else if (deviceTypes.contains(DEVICE_TYPE_FAILED)) {
      state.setEnabled(false).setTooltip(TOOLTIP_FAILED_DEVICE);
    } else if (status == DeviceStatus.LAMEDUCK) {
      state.setEnabled(false).setTooltip(TOOLTIP_DRAINING);
    } else {
      state.setEnabled(true).setTooltip(TOOLTIP_ENABLED);
    }

    return Optional.of(
        ReinitializeActionInfo.newBuilder()
            .setState(state)
            .setFactoryResetOnInitialize(willFactoryResetOnInitialize(deviceInfo, deviceTypes))
            .build());
  }

  private static boolean willFactoryResetOnInitialize(
      DeviceInfo deviceInfo, List<String> deviceTypes) {
    if (!deviceTypes.contains(DEVICE_TYPE_ANDROID_REAL)) {
      return false;
    }
    boolean hasResettingOmniModeUsage =
        deviceInfo.getDeviceFeature().getCompositeDimension().getSupportedDimensionList().stream()
            .anyMatch(dim ->
                dim.getName().equals(DIMENSION_OMNI_MODE_USAGE)
                    && FACTORY_RESET_OMNI_MODE_USAGES.contains(dim.getValue()));
    if (!hasResettingOmniModeUsage) {
      return false;
    }
    return isSdkVersionAtLeastMinOrMissing(deviceInfo);
  }

  private static boolean isSdkVersionAtLeastMinOrMissing(DeviceInfo deviceInfo) {
    ImmutableList<String> sdkValues =
        Stream.concat(
                deviceInfo
                    .getDeviceFeature()
                    .getCompositeDimension()
                    .getSupportedDimensionList()
                    .stream(),
                deviceInfo
                    .getDeviceFeature()
                    .getCompositeDimension()
                    .getRequiredDimensionList()
                    .stream())
            .filter(dim -> dim.getName().equals(DIMENSION_SDK_VERSION))
            .map(DeviceDimension::getValue)
            .filter(value -> !value.isBlank())
            .collect(toImmutableList());
    if (sdkValues.isEmpty()) {
      return true;
    }
    boolean sawNumeric = false;
    for (String value : sdkValues) {
      Integer parsed = Ints.tryParse(value.trim());
      if (parsed != null) {
        sawNumeric = true;
        if (parsed >= FACTORY_RESET_MIN_SDK_VERSION) {
          return true;
        }
      }
    }
    return !sawNumeric;
  }
}
