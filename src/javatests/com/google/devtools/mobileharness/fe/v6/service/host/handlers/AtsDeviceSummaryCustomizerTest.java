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

import static com.google.common.truth.Truth.assertThat;

import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCondition;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceFeature;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceSummary;
import com.google.protobuf.Timestamp;
import com.google.testing.junit.testparameterinjector.TestParameter;
import com.google.testing.junit.testparameterinjector.TestParameterInjector;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(TestParameterInjector.class)
public final class AtsDeviceSummaryCustomizerTest {

  private final AtsDeviceSummaryCustomizer customizer = new AtsDeviceSummaryCustomizer();

  @Test
  public void customize_readsTheLastSupportedValuesLikeTheLegacyHostPage() {
    DeviceInfo deviceInfo =
        deviceWithDimensions(
            DeviceCompositeDimension.newBuilder()
                .addSupportedDimension(dimension("product_board", "corot"))
                .addSupportedDimension(dimension("build", "UP1A.230905.011"))
                .addSupportedDimension(dimension("build", "up1a.230905.011"))
                .addSupportedDimension(dimension("sdk_version", "34"))
                .addSupportedDimension(dimension("battery_level", "80"))
                .addRequiredDimension(dimension("sdk_version", "35")));
    DeviceSummary.Builder deviceSummary = DeviceSummary.newBuilder().setId("device_id");

    customizer.customize(deviceInfo, deviceSummary);

    assertThat(deviceSummary.getRunTarget()).isEqualTo("corot");
    assertThat(deviceSummary.getBuildAlias()).isEqualTo("up1a.230905.011");
    assertThat(deviceSummary.getSdkVersion()).isEqualTo("34");
    assertThat(deviceSummary.getBatteryLevel()).isEqualTo(80);
  }

  @Test
  public void customize_valuesNotReported_leftUnset() {
    DeviceInfo deviceInfo =
        deviceWithDimensions(
            DeviceCompositeDimension.newBuilder()
                .addSupportedDimension(dimension("battery_level", "unknown")));
    DeviceSummary.Builder deviceSummary = DeviceSummary.newBuilder().setId("device_id");

    customizer.customize(deviceInfo, deviceSummary);

    assertThat(deviceSummary.getRunTarget()).isEmpty();
    assertThat(deviceSummary.getBuildAlias()).isEmpty();
    assertThat(deviceSummary.getSdkVersion()).isEmpty();
    assertThat(deviceSummary.hasBatteryLevel()).isFalse();
    assertThat(deviceSummary.hasLastCheckInTime()).isFalse();
  }

  @Test
  public void customize_invalidBatteryLevel_leftUnset(
      @TestParameter({"-1", "101"}) String batteryLevel) {
    // A device that cannot read its battery reports -1, which the legacy host page shows as "-".
    DeviceInfo deviceInfo =
        deviceWithDimensions(
            DeviceCompositeDimension.newBuilder()
                .addSupportedDimension(dimension("battery_level", batteryLevel)));
    DeviceSummary.Builder deviceSummary = DeviceSummary.newBuilder().setId("device_id");

    customizer.customize(deviceInfo, deviceSummary);

    assertThat(deviceSummary.hasBatteryLevel()).isFalse();
  }

  @Test
  public void customize_batteryLevelBounds_kept(@TestParameter({"0", "100"}) int batteryLevel) {
    DeviceInfo deviceInfo =
        deviceWithDimensions(
            DeviceCompositeDimension.newBuilder()
                .addSupportedDimension(dimension("battery_level", String.valueOf(batteryLevel))));
    DeviceSummary.Builder deviceSummary = DeviceSummary.newBuilder().setId("device_id");

    customizer.customize(deviceInfo, deviceSummary);

    assertThat(deviceSummary.getBatteryLevel()).isEqualTo(batteryLevel);
  }

  @Test
  public void customize_lastCheckInTime_isLastUpdateFromLab() {
    Timestamp lastUpdateFromLab = Timestamp.newBuilder().setSeconds(1_700_000_000L).build();
    DeviceInfo deviceInfo =
        DeviceInfo.newBuilder()
            .setDeviceCondition(
                DeviceCondition.newBuilder().setLastUpdateFromLabTime(lastUpdateFromLab))
            .build();
    DeviceSummary.Builder deviceSummary = DeviceSummary.newBuilder().setId("device_id");

    customizer.customize(deviceInfo, deviceSummary);

    assertThat(deviceSummary.getLastCheckInTime()).isEqualTo(lastUpdateFromLab);
  }

  private static DeviceInfo deviceWithDimensions(DeviceCompositeDimension.Builder dimensions) {
    return DeviceInfo.newBuilder()
        .setDeviceFeature(DeviceFeature.newBuilder().setCompositeDimension(dimensions))
        .build();
  }

  private static DeviceDimension dimension(String name, String value) {
    return DeviceDimension.newBuilder().setName(name).setValue(value).build();
  }
}
