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

import com.google.common.collect.EnumMultiset;
import com.google.common.collect.Multiset;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.device.util.DeviceHealth;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.UiState;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceHealthBreakdown;
import java.util.List;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Builder for {@link DeviceHealthBreakdown}. */
@Singleton
public final class DeviceHealthBreakdownBuilder {

  private static final String TITLE_IN_SERVICE = "In Service";
  private static final String TITLE_IN_TRANSITION = "In Transition";

  @Inject
  DeviceHealthBreakdownBuilder() {}

  /**
   * Builds the {@link DeviceHealthBreakdown} of a host's devices, listing only categories that have
   * devices in display order.
   */
  public DeviceHealthBreakdown build(List<DeviceInfo> deviceInfos) {
    int total = deviceInfos.size();
    if (total == 0) {
      return DeviceHealthBreakdown.getDefaultInstance();
    }

    EnumMultiset<DeviceStatus> inService = EnumMultiset.create(DeviceStatus.class);
    EnumMultiset<DeviceStatus> inTransition = EnumMultiset.create(DeviceStatus.class);
    EnumMultiset<DeviceStatus> inAutoRecovery = EnumMultiset.create(DeviceStatus.class);
    EnumMultiset<DeviceStatus> needsManualRepair = EnumMultiset.create(DeviceStatus.class);
    EnumMultiset<DeviceStatus> quarantined = EnumMultiset.create(DeviceStatus.class);
    EnumMultiset<DeviceStatus> unknown = EnumMultiset.create(DeviceStatus.class);

    for (DeviceInfo deviceInfo : deviceInfos) {
      EnumMultiset<DeviceStatus> target =
          switch (DeviceHealth.of(deviceInfo).state()) {
            case IN_SERVICE_IDLE, IN_SERVICE_BUSY -> inService;
            case IN_TRANSITION -> inTransition;
            case AUTO_RECOVERY -> inAutoRecovery;
            case NEEDS_MANUAL_REPAIR -> needsManualRepair;
            case QUARANTINED -> quarantined;
            case UNKNOWN -> unknown;
          };
      target.add(deviceInfo.getDeviceStatus());
    }

    DeviceHealthBreakdown.Builder builder = DeviceHealthBreakdown.newBuilder().setTotal(total);
    addBucketIfNonEmpty(builder, TITLE_IN_SERVICE, UiState.HEALTHY, inService, total);
    addBucketIfNonEmpty(builder, TITLE_IN_TRANSITION, UiState.TRANSITIONING, inTransition, total);
    addBucketIfNonEmpty(
        builder, DeviceHealth.TITLE_IN_AUTO_RECOVERY, UiState.RECOVERING, inAutoRecovery, total);
    addBucketIfNonEmpty(
        builder, DeviceHealth.TITLE_NEEDS_MANUAL_REPAIR, UiState.ERROR, needsManualRepair, total);
    addBucketIfNonEmpty(
        builder, DeviceHealth.TITLE_QUARANTINED, UiState.BLOCKED, quarantined, total);
    addBucketIfNonEmpty(
        builder, DeviceHealth.TITLE_UNKNOWN, UiState.UI_STATE_UNSPECIFIED, unknown, total);
    return builder.build();
  }

  private static void addBucketIfNonEmpty(
      DeviceHealthBreakdown.Builder builder,
      String title,
      UiState uiState,
      EnumMultiset<DeviceStatus> statusCounts,
      int total) {
    int count = statusCounts.size();
    if (count == 0) {
      return;
    }
    DeviceHealthBreakdown.Bucket.Builder bucket =
        DeviceHealthBreakdown.Bucket.newBuilder()
            .setTitle(title)
            .setCount(count)
            .setUiState(uiState)
            .setPercent(100.0f * count / total);
    for (Multiset.Entry<DeviceStatus> entry : statusCounts.entrySet()) {
      bucket.addStatusBreakdown(
          DeviceHealthBreakdown.StatusBreakdown.newBuilder()
              .setStatus(entry.getElement().name())
              .setCount(entry.getCount()));
    }
    builder.addBuckets(bucket);
  }
}
