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

package com.google.devtools.mobileharness.fe.v6.service.config.util;

import com.google.common.collect.ImmutableSet;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import java.util.Collection;
import java.util.Optional;

/** Utility for configuration checks. */
public final class ConfigUtil {

  public static final String DEVICE_DEFAULT_OWNER = "mobileharness-device-default-owner";
  public static final String DEVICE_DEFAULT_EXECUTOR = "mobileharness-device-default-executor";

  private ConfigUtil() {}

  /**
   * Builds the initial {@link DeviceConfig} for a device with no stored configuration.
   *
   * <p>In non-ATS environments, copies the host's {@code default_device_config} and adds {@link
   * #DEVICE_DEFAULT_OWNER} and {@link #DEVICE_DEFAULT_EXECUTOR} when both the owner and executor
   * lists are empty, matching {@code ApiConfigV5} for labs backed by {@code DeviceConfigService}.
   * In ATS, returns an empty configuration carrying only {@code deviceId}.
   */
  public static DeviceConfig buildInitialDeviceConfig(
      String deviceId, Optional<LabConfig> labConfig, boolean isAts) {
    DeviceConfig.Builder builder = DeviceConfig.newBuilder().setUuid(deviceId);
    if (isAts) {
      return builder.build();
    }
    BasicDeviceConfig.Builder basicConfig =
        labConfig
            .map(LabConfig::getDefaultDeviceConfig)
            .orElse(BasicDeviceConfig.getDefaultInstance())
            .toBuilder();
    if (basicConfig.getOwnerCount() == 0 && basicConfig.getExecutorCount() == 0) {
      basicConfig.addOwner(DEVICE_DEFAULT_OWNER).addExecutor(DEVICE_DEFAULT_EXECUTOR);
    }
    return builder.setBasicConfig(basicConfig).build();
  }

  /** Checks whether the owner list is empty or only contains the default owner. */
  public static boolean isOwnerEmptyOrDefault(Collection<String> owners) {
    ImmutableSet<String> uniqueOwners = ImmutableSet.copyOf(owners);
    return uniqueOwners.isEmpty()
        || (uniqueOwners.size() == 1 && uniqueOwners.contains(DEVICE_DEFAULT_OWNER));
  }

  /**
   * Checks whether the exception or any of its causes or suppressed exceptions indicates an invalid
   * user error (e.g. Cloud IAM policy failure for an unknown user ID).
   */
  public static boolean isInvalidUserError(Throwable t) {
    Throwable current = t;
    while (current != null) {
      String msg = current.getMessage();
      if (msg != null) {
        if (msg.contains("IAM_SET_DEVICE_POLICY_ERROR")
            || msg.contains("IAM_SET_LAB_DEFAULT_DEVICE_POLICY_ERROR")) {
          return true;
        }
      }
      for (Throwable suppressed : current.getSuppressed()) {
        if (isInvalidUserError(suppressed)) {
          return true;
        }
      }
      current = current.getCause();
    }
    return false;
  }
}
