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
import java.util.Collections;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class DeviceHealthBreakdownsTest {

  @Test
  public void create_noDevices_returnsNoCategories() {
    assertThat(DeviceHealthBreakdowns.create(ImmutableList.of()))
        .isEqualTo(DeviceHealthBreakdown.newBuilder().setTotal(0).build());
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
                        "In Service: 2 of 7 (29%), 1 Idle, 1 Busy"))
                .addBuckets(
                    bucket(
                        "In Transition",
                        2,
                        UiState.TRANSITIONING,
                        "In Transition: 2 of 7 (29%), 1 Init, 1 Dirty"))
                .addBuckets(
                    bucket(
                        "In Auto Recovery",
                        1,
                        UiState.RECOVERING,
                        "In Auto Recovery: 1 of 7 (14%), 1 Busy"))
                .addBuckets(
                    bucket(
                        "Needs Manual Repair",
                        2,
                        UiState.ERROR,
                        "Needs Manual Repair: 2 of 7 (29%), 1 Missing, 1 Failed"))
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
                    bucket("In Service", 1, UiState.HEALTHY, "In Service: 1 of 3 (33%), 1 Idle"))
                .addBuckets(
                    bucket("Quarantined", 1, UiState.BLOCKED, "Quarantined: 1 of 3 (33%), 1 Idle"))
                .addBuckets(
                    bucket(
                        "Unknown",
                        1,
                        UiState.UI_STATE_UNSPECIFIED,
                        "Unknown: 1 of 3 (33%), 1 Unknown"))
                .build());
  }

  @Test
  public void create_severalStatusesInCategory_tooltipListsStatusesInProtoOrder() {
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

    assertThat(tooltips(DeviceHealthBreakdowns.create(devices)))
        .containsExactly(
            "In Service: 3 of 8 (38%), 1 Idle, 2 Busy",
            "In Transition: 5 of 8 (63%), 1 Init, 1 Dying, 1 Prepping, 1 Dirty, 1 Lameduck")
        .inOrder();
  }

  @Test
  public void create_fractionalPercent_tooltipRoundsHalfUp() {
    ImmutableList<DeviceInfo> devices =
        ImmutableList.<DeviceInfo>builder()
            .add(device("missing", DeviceStatus.MISSING))
            .addAll(Collections.nCopies(7, device("idle", DeviceStatus.IDLE)))
            .build();

    assertThat(tooltips(DeviceHealthBreakdowns.create(devices)))
        .containsExactly(
            "In Service: 7 of 8 (88%), 7 Idle", "Needs Manual Repair: 1 of 8 (13%), 1 Missing")
        .inOrder();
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

  private static Bucket bucket(String title, int count, UiState uiState, String tooltip) {
    return Bucket.newBuilder()
        .setTitle(title)
        .setCount(count)
        .setUiState(uiState)
        .setTooltip(tooltip)
        .build();
  }

  private static ImmutableList<String> titles(DeviceHealthBreakdown breakdown) {
    return breakdown.getBucketsList().stream().map(Bucket::getTitle).collect(toImmutableList());
  }

  private static ImmutableList<String> tooltips(DeviceHealthBreakdown breakdown) {
    return breakdown.getBucketsList().stream().map(Bucket::getTooltip).collect(toImmutableList());
  }
}
