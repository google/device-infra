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

package com.google.devtools.mobileharness.fe.v6.service.shared.auth;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import java.util.Optional;

/** Checks the caller's Cloud IAM access to MobileHarness device and host resources. */
public interface IamPermissionChecker {

  /** Checks mobileharness.device.config permission (owner only) for a device. */
  ListenableFuture<Boolean> canConfigDevice(String deviceId, UniverseScope universe);

  /**
   * Checks mobileharness.device.config permission (owner only) for a device whose effective
   * configuration the caller has already loaded.
   *
   * <p>Implementations that fall back to the device owners when Cloud IAM denies access read them
   * from {@code effectiveDeviceConfig} instead of loading the device again.
   */
  default ListenableFuture<Boolean> canConfigDevice(
      String deviceId, DeviceConfig effectiveDeviceConfig, UniverseScope universe) {
    return canConfigDevice(deviceId, universe);
  }

  /** Checks mobileharness.labdefaultdevice.config permission (owner only) for a host. */
  ListenableFuture<Boolean> canConfigHost(String hostName, UniverseScope universe);

  /**
   * Checks mobileharness.labdefaultdevice.config permission (owner only) for a host whose
   * configuration the caller has already loaded.
   *
   * <p>Callers must pass {@code labConfig} only when the configuration read succeeded ({@link
   * Optional#empty()} means the host has no stored configuration, not that the read failed).
   * Implementations that fall back to host admins when Cloud IAM denies access read them from
   * {@code labConfig} instead of loading the host configuration again.
   */
  default ListenableFuture<Boolean> canConfigHost(
      String hostName, Optional<LabConfig> labConfig, UniverseScope universe) {
    return canConfigHost(hostName, universe);
  }

  /** Checks mobileharness.labdefaultdevice.exec permission (owner + executor) for a host. */
  ListenableFuture<Boolean> canExecHost(String hostName, UniverseScope universe);
}
