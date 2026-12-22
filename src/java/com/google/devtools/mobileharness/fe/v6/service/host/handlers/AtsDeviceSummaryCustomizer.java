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

package com.google.devtools.mobileharness.fe.v6.service.host.handlers;

import com.google.common.collect.Streams;
import com.google.common.primitives.Ints;
import com.google.devtools.mobileharness.api.model.proto.Device;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceSummary;
import com.google.wireless.qa.mobileharness.shared.constant.Dimension;
import java.util.List;
import java.util.Optional;
import javax.inject.Inject;

/**
 * The standalone ATS {@link DeviceSummaryCustomizer}: adds the device columns of the ATS legacy
 * host page that no common field covers (run target, build alias, SDK version, battery level and
 * last check-in time). It reads the dimensions the way that page reads them (olcs_lab_info_stub.py
 * in multitest_transport). For the last check-in time, that page shows the time of its query for
 * every device; this shows when the lab last reported the device instead.
 */
public final class AtsDeviceSummaryCustomizer implements DeviceSummaryCustomizer {

  @Inject
  AtsDeviceSummaryCustomizer() {}

  @Override
  public void customize(DeviceInfo deviceInfo, DeviceSummary.Builder deviceSummary) {
    lastSupportedDimensionValue(deviceInfo, Dimension.Name.PRODUCT_BOARD)
        .ifPresent(deviceSummary::setRunTarget);
    lastSupportedDimensionValue(deviceInfo, Dimension.Name.BUILD)
        .ifPresent(deviceSummary::setBuildAlias);
    lastSupportedDimensionValue(deviceInfo, Dimension.Name.SDK_VERSION)
        .ifPresent(deviceSummary::setSdkVersion);
    lastSupportedDimensionValue(deviceInfo, Dimension.Name.BATTERY_LEVEL)
        .map(Ints::tryParse)
        // A device that cannot read its battery reports -1.
        .filter(level -> level >= 0 && level <= 100)
        .ifPresent(deviceSummary::setBatteryLevel);
    if (deviceInfo.getDeviceCondition().hasLastUpdateFromLabTime()) {
      deviceSummary.setLastCheckInTime(deviceInfo.getDeviceCondition().getLastUpdateFromLabTime());
    }
  }

  /**
   * The last value of the device's supported dimension {@code name}, the one the ATS legacy host
   * page shows. For example, a device reports its build in its original case and then lowercased,
   * and the page shows the lowercased build.
   */
  private static Optional<String> lastSupportedDimensionValue(
      DeviceInfo deviceInfo, Dimension.Name name) {
    String dimensionName = name.lowerCaseName();
    List<Device.DeviceDimension> dimensions =
        deviceInfo.getDeviceFeature().getCompositeDimension().getSupportedDimensionList();
    return Streams.findLast(
            dimensions.stream().filter(dimension -> dimension.getName().equals(dimensionName)))
        .map(Device.DeviceDimension::getValue);
  }
}
