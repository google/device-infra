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

package com.google.devtools.mobileharness.fe.v6.service.host.util;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCondition;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceFeature;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.model.proto.Device.HealthCategory;
import com.google.devtools.mobileharness.api.model.proto.Device.TempDimension;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.UiState;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceHealthBreakdown;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceHealthBreakdown.Bucket;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceHealthBreakdown.StatusBreakdown;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class DeviceHealthBreakdownsTest {

  @Test
  public void create_noDevices_returnsDefaultInstance() {
    assertThat(DeviceHealthBreakdowns.create(ImmutableList.of())).isEqualToDefaultInstance();
  }

  @Test
  public void create_devicesInSeveralCategories_countsEachDeviceInItsCategory() {
    ImmutableList<DeviceInfo> devices =
        ImmutableList.of(
            device("idle", DeviceStatus.IDLE),
            device("busy", DeviceStatus.BUSY),
            device("dirty", DeviceStatus.DIRTY),
            device("init", DeviceStatus.INIT),
            recoveringDevice("recovering"),
            device("failed", DeviceStatus.FAILED),
            device("missing", DeviceStatus.MISSING));

    assertThat(DeviceHealthBreakdowns.create(devices))
        .isEqualTo(
            DeviceHealthBreakdown.newBuilder()
                .setTotal(7)
                .addBuckets(
                    bucket(
                        "In Service",
                        2,
                        UiState.HEALTHY,
                        200.0f / 7,
                        statusBreakdown("IDLE", 1),
                        statusBreakdown("BUSY", 1)))
                .addBuckets(
                    bucket(
                        "In Transition",
                        2,
                        UiState.TRANSITIONING,
                        200.0f / 7,
                        statusBreakdown("INIT", 1),
                        statusBreakdown("DIRTY", 1)))
                .addBuckets(
                    bucket(
                        "In Auto Recovery",
                        1,
                        UiState.RECOVERING,
                        100.0f / 7,
                        statusBreakdown("BUSY", 1)))
                .addBuckets(
                    bucket(
                        "Needs Manual Repair",
                        2,
                        UiState.ERROR,
                        200.0f / 7,
                        statusBreakdown("MISSING", 1),
                        statusBreakdown("FAILED", 1)))
                .build());
  }

  @Test
  public void create_devicesInReverseOrder_listsCategoriesInDisplayOrder() {
    ImmutableList<DeviceInfo> devices =
        ImmutableList.of(
            unknownDevice("unknown"),
            quarantinedDevice("quarantined"),
            device("missing", DeviceStatus.MISSING),
            recoveringDevice("recovering"),
            device("dirty", DeviceStatus.DIRTY),
            device("idle", DeviceStatus.IDLE));

    assertThat(titles(DeviceHealthBreakdowns.create(devices)))
        .containsExactly(
            "In Service",
            "In Transition",
            "In Auto Recovery",
            "Needs Manual Repair",
            "Quarantined",
            "Unknown")
        .inOrder();
  }

  @Test
  public void create_categoriesWithoutDevices_listsOnlyCategoriesWithDevices() {
    assertThat(
            DeviceHealthBreakdowns.create(
                ImmutableList.of(
                    device("idle", DeviceStatus.IDLE),
                    quarantinedDevice("quarantined"),
                    unknownDevice("unknown"))))
        .isEqualTo(
            DeviceHealthBreakdown.newBuilder()
                .setTotal(3)
                .addBuckets(
                    bucket(
                        "In Service", 1, UiState.HEALTHY, 100.0f / 3, statusBreakdown("IDLE", 1)))
                .addBuckets(
                    bucket(
                        "Quarantined", 1, UiState.BLOCKED, 100.0f / 3, statusBreakdown("IDLE", 1)))
                .addBuckets(
                    bucket(
                        "Unknown",
                        1,
                        UiState.UI_STATE_UNSPECIFIED,
                        100.0f / 3,
                        statusBreakdown("UNRECOGNIZED", 1)))
                .build());
  }

  @Test
  public void create_severalStatusesInCategory_listsStatusesInProtoOrder() {
    ImmutableList<DeviceInfo> devices =
        ImmutableList.of(
            device("lameduck", DeviceStatus.LAMEDUCK),
            device("dirty", DeviceStatus.DIRTY),
            device("prepping", DeviceStatus.PREPPING),
            device("dying", DeviceStatus.DYING),
            device("init", DeviceStatus.INIT),
            device("busy-1", DeviceStatus.BUSY),
            device("idle", DeviceStatus.IDLE),
            device("busy-2", DeviceStatus.BUSY));

    DeviceHealthBreakdown breakdown = DeviceHealthBreakdowns.create(devices);

    assertThat(breakdown.getBuckets(0).getStatusBreakdownList())
        .containsExactly(statusBreakdown("IDLE", 1), statusBreakdown("BUSY", 2))
        .inOrder();
    assertThat(breakdown.getBuckets(1).getStatusBreakdownList())
        .containsExactly(
            statusBreakdown("INIT", 1),
            statusBreakdown("DYING", 1),
            statusBreakdown("PREPPING", 1),
            statusBreakdown("DIRTY", 1),
            statusBreakdown("LAMEDUCK", 1))
        .inOrder();
  }

  @Test
  public void countNotInService_countsDevicesOutsideInService() {
    DeviceHealthBreakdown breakdown =
        DeviceHealthBreakdowns.create(
            ImmutableList.of(
                device("idle", DeviceStatus.IDLE),
                device("busy", DeviceStatus.BUSY),
                device("dirty", DeviceStatus.DIRTY),
                recoveringDevice("recovering"),
                device("missing", DeviceStatus.MISSING),
                quarantinedDevice("quarantined"),
                unknownDevice("unknown")));

    assertThat(DeviceHealthBreakdowns.countNotInService(breakdown)).isEqualTo(5);
  }

  @Test
  public void countNotInService_allInService_isZero() {
    DeviceHealthBreakdown breakdown =
        DeviceHealthBreakdowns.create(
            ImmutableList.of(device("idle", DeviceStatus.IDLE), device("busy", DeviceStatus.BUSY)));

    assertThat(DeviceHealthBreakdowns.countNotInService(breakdown)).isEqualTo(0);
  }

  @Test
  public void countNotInService_noDevices_isZero() {
    assertThat(
            DeviceHealthBreakdowns.countNotInService(
                DeviceHealthBreakdowns.create(ImmutableList.of())))
        .isEqualTo(0);
  }

  @Test
  public void countNeedingManualRepair_countsOnlyThatCategory() {
    DeviceHealthBreakdown breakdown =
        DeviceHealthBreakdowns.create(
            ImmutableList.of(
                device("idle", DeviceStatus.IDLE),
                device("dirty", DeviceStatus.DIRTY),
                device("missing", DeviceStatus.MISSING),
                device("failed", DeviceStatus.FAILED),
                quarantinedDevice("quarantined")));

    assertThat(DeviceHealthBreakdowns.countNeedingManualRepair(breakdown)).isEqualTo(2);
    assertThat(
            DeviceHealthBreakdowns.countNeedingManualRepair(
                DeviceHealthBreakdowns.create(ImmutableList.of(device("idle", DeviceStatus.IDLE)))))
        .isEqualTo(0);
  }

  @Test
  public void summarize_listsCategoriesNotInServiceFirstAndSplitsInServiceByIdleAndBusy() {
    DeviceHealthBreakdown breakdown =
        DeviceHealthBreakdowns.create(
            ImmutableList.of(
                device("idle-1", DeviceStatus.IDLE),
                device("idle-2", DeviceStatus.IDLE),
                device("busy", DeviceStatus.BUSY),
                device("dirty", DeviceStatus.DIRTY),
                recoveringDevice("recovering"),
                device("missing", DeviceStatus.MISSING),
                device("failed", DeviceStatus.FAILED),
                quarantinedDevice("quarantined")));

    assertThat(DeviceHealthBreakdowns.summarize(breakdown))
        .isEqualTo(
            "1 In Transition, 1 In Auto Recovery, 2 Needs Manual Repair, 1 Quarantined,"
                + " 2 In Service (Idle), 1 In Service (Busy)");
  }

  @Test
  public void summarize_allIdle_listsOnlyIdleDevices() {
    assertThat(
            DeviceHealthBreakdowns.summarize(
                DeviceHealthBreakdowns.create(
                    ImmutableList.of(
                        device("idle-1", DeviceStatus.IDLE), device("idle-2", DeviceStatus.IDLE)))))
        .isEqualTo("2 In Service (Idle)");
  }

  @Test
  public void summarizeParts_listsCategoriesNotInServiceFirstAndSplitsInServiceByIdleAndBusy() {
    DeviceHealthBreakdown breakdown =
        DeviceHealthBreakdowns.create(
            ImmutableList.of(
                device("idle-1", DeviceStatus.IDLE),
                device("idle-2", DeviceStatus.IDLE),
                device("busy", DeviceStatus.BUSY),
                device("missing", DeviceStatus.MISSING),
                quarantinedDevice("quarantined")));

    assertThat(DeviceHealthBreakdowns.summarizeParts(breakdown))
        .containsExactly(
            new DeviceHealthBreakdowns.SummaryPart(1, "Needs Manual Repair"),
            new DeviceHealthBreakdowns.SummaryPart(1, "Quarantined"),
            new DeviceHealthBreakdowns.SummaryPart(2, "In Service (Idle)"),
            new DeviceHealthBreakdowns.SummaryPart(1, "In Service (Busy)"))
        .inOrder();
  }

  @Test
  public void summarizeParts_noDevices_isEmpty() {
    assertThat(
            DeviceHealthBreakdowns.summarizeParts(
                DeviceHealthBreakdowns.create(ImmutableList.of())))
        .isEmpty();
  }

  @Test
  public void summarize_noDevices_saysSo() {
    assertThat(DeviceHealthBreakdowns.summarize(DeviceHealthBreakdowns.create(ImmutableList.of())))
        .isEqualTo("No devices");
  }

  private static DeviceInfo device(String id, DeviceStatus status) {
    return DeviceInfo.newBuilder()
        .setDeviceLocator(DeviceLocator.newBuilder().setId(id))
        .setDeviceStatus(status)
        .setDeviceFeature(DeviceFeature.newBuilder().addType("AndroidRealDevice"))
        .build();
  }

  /** Returns a device that runs a recovery task. */
  private static DeviceInfo recoveringDevice(String id) {
    return device(id, DeviceStatus.BUSY).toBuilder()
        .setHealthCategory(HealthCategory.HEALTH_CATEGORY_IN_AUTO_RECOVERY)
        .build();
  }

  /** Returns an idle device that is quarantined. */
  private static DeviceInfo quarantinedDevice(String id) {
    return device(id, DeviceStatus.IDLE).toBuilder()
        .setDeviceCondition(
            DeviceCondition.newBuilder()
                .addTempDimension(
                    TempDimension.newBuilder()
                        .setDimension(
                            DeviceDimension.newBuilder().setName("quarantined").setValue("true"))))
        .build();
  }

  /** Returns a device whose status this binary does not know. */
  private static DeviceInfo unknownDevice(String id) {
    return device(id, DeviceStatus.IDLE).toBuilder().setDeviceStatusValue(99).build();
  }

  private static StatusBreakdown statusBreakdown(String status, int count) {
    return StatusBreakdown.newBuilder().setStatus(status).setCount(count).build();
  }

  private static Bucket bucket(
      String title,
      int count,
      UiState uiState,
      float percent,
      StatusBreakdown... statusBreakdowns) {
    Bucket.Builder builder =
        Bucket.newBuilder().setTitle(title).setCount(count).setUiState(uiState).setPercent(percent);
    for (StatusBreakdown item : statusBreakdowns) {
      builder.addStatusBreakdown(item);
    }
    return builder.build();
  }

  private static ImmutableList<String> titles(DeviceHealthBreakdown breakdown) {
    return breakdown.getBucketsList().stream().map(Bucket::getTitle).collect(toImmutableList());
  }
}
