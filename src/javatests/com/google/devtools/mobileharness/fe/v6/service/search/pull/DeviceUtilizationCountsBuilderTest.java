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

package com.google.devtools.mobileharness.fe.v6.service.search.pull;

import static com.google.common.truth.Truth.assertThat;

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCondition;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceFeature;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.model.proto.Device.TempDimension;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.search.index.DeviceUtilizationCounts;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class DeviceUtilizationCountsBuilderTest {

  private final DeviceUtilizationCountsBuilder builder = new DeviceUtilizationCountsBuilder();

  @Test
  public void build_noDevices_countsNothing() {
    assertThat(builder.build(ImmutableList.of())).isEqualTo(new DeviceUtilizationCounts(0, 0, 0));
  }

  @Test
  public void build_countsBusyAndIdleDevicesInServiceAndAllOthers() {
    ImmutableList<DeviceInfo> devices =
        ImmutableList.of(
            device(DeviceStatus.BUSY, "AndroidRealDevice"),
            device(DeviceStatus.BUSY, "AndroidRealDevice"),
            device(DeviceStatus.IDLE, "AndroidRealDevice"),
            // In transition, missing, and in auto recovery.
            device(DeviceStatus.DIRTY, "AndroidRealDevice"),
            device(DeviceStatus.MISSING, "AndroidRealDevice"),
            device(DeviceStatus.BUSY, "AndroidRealDevice", "DisconnectedDevice"));

    assertThat(builder.build(devices))
        .isEqualTo(new DeviceUtilizationCounts(/* busy= */ 2, /* idle= */ 1, /* others= */ 3));
  }

  @Test
  public void build_quarantinedIdleDevice_isOther() {
    DeviceInfo quarantined =
        device(DeviceStatus.IDLE, "AndroidRealDevice").toBuilder()
            .setDeviceCondition(
                DeviceCondition.newBuilder()
                    .addTempDimension(
                        TempDimension.newBuilder()
                            .setDimension(
                                DeviceDimension.newBuilder()
                                    .setName("quarantined")
                                    .setValue("true"))))
            .build();

    assertThat(builder.build(ImmutableList.of(quarantined)))
        .isEqualTo(new DeviceUtilizationCounts(0, 0, 1));
  }

  private static DeviceInfo device(DeviceStatus status, String... types) {
    return DeviceInfo.newBuilder()
        .setDeviceStatus(status)
        .setDeviceFeature(DeviceFeature.newBuilder().addAllType(ImmutableList.copyOf(types)))
        .build();
  }
}
