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
import static java.util.stream.Collectors.joining;

import com.google.common.collect.EnumMultiset;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Multiset;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.device.util.DeviceHealth;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.UiState;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceHealthBreakdown;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** Utility class for creating {@link DeviceHealthBreakdown}. */
public final class DeviceHealthBreakdowns {

  /** Health buckets in display order with their label and UI state. */
  private enum HealthBucket {
    IN_SERVICE("In Service", UiState.HEALTHY),
    IN_TRANSITION("In Transition", UiState.TRANSITIONING),
    IN_AUTO_RECOVERY(DeviceHealth.TITLE_IN_AUTO_RECOVERY, UiState.RECOVERING),
    NEEDS_MANUAL_REPAIR(DeviceHealth.TITLE_NEEDS_MANUAL_REPAIR, UiState.ERROR),
    QUARANTINED(DeviceHealth.TITLE_QUARANTINED, UiState.BLOCKED),
    UNKNOWN(DeviceHealth.TITLE_UNKNOWN, UiState.UI_STATE_UNSPECIFIED);

    final String title;
    final UiState uiState;

    HealthBucket(String title, UiState uiState) {
      this.title = title;
      this.uiState = uiState;
    }
  }

  private DeviceHealthBreakdowns() {}

  /**
   * Creates the {@link DeviceHealthBreakdown} of a host's devices, listing only categories that
   * have devices in display order.
   */
  public static DeviceHealthBreakdown create(List<DeviceInfo> deviceInfos) {
    int total = deviceInfos.size();
    if (total == 0) {
      return DeviceHealthBreakdown.getDefaultInstance();
    }

    Map<HealthBucket, EnumMultiset<DeviceStatus>> countsByBucket =
        new EnumMap<>(HealthBucket.class);
    for (DeviceInfo deviceInfo : deviceInfos) {
      HealthBucket bucket = healthBucketOf(DeviceHealth.of(deviceInfo).state());
      countsByBucket
          .computeIfAbsent(bucket, k -> EnumMultiset.create(DeviceStatus.class))
          .add(deviceInfo.getDeviceStatus());
    }

    DeviceHealthBreakdown.Builder builder = DeviceHealthBreakdown.newBuilder().setTotal(total);
    for (Map.Entry<HealthBucket, EnumMultiset<DeviceStatus>> entry : countsByBucket.entrySet()) {
      builder.addBuckets(buildBucket(entry.getKey(), entry.getValue(), total));
    }
    return builder.build();
  }

  /**
   * Returns how many of the devices in {@code breakdown} are not In Service: in transition, in auto
   * recovery, needing manual repair, quarantined, or of unknown health.
   */
  public static int countNotInService(DeviceHealthBreakdown breakdown) {
    int inService =
        breakdown.getBucketsList().stream()
            .filter(bucket -> bucket.getTitle().equals(HealthBucket.IN_SERVICE.title))
            .mapToInt(DeviceHealthBreakdown.Bucket::getCount)
            .sum();
    return breakdown.getTotal() - inService;
  }

  /** Returns how many of the devices in {@code breakdown} need manual repair. */
  public static int countNeedingManualRepair(DeviceHealthBreakdown breakdown) {
    return breakdown.getBucketsList().stream()
        .filter(bucket -> bucket.getTitle().equals(HealthBucket.NEEDS_MANUAL_REPAIR.title))
        .mapToInt(DeviceHealthBreakdown.Bucket::getCount)
        .sum();
  }

  /** One category count and display label in a one-line breakdown summary. */
  public record SummaryPart(int count, String label) {}

  /**
   * Returns the ordered category counts and labels for a one-line breakdown summary, with In
   * Service split into idle and busy devices as the device page titles them. Categories that are
   * not In Service come first, in display order, so a narrow cell still shows them. Empty for a
   * host without devices.
   */
  public static ImmutableList<SummaryPart> summarizeParts(DeviceHealthBreakdown breakdown) {
    if (breakdown.getTotal() == 0) {
      return ImmutableList.of();
    }
    return Stream.concat(
            breakdown.getBucketsList().stream()
                .filter(bucket -> !isInService(bucket))
                .map(bucket -> new SummaryPart(bucket.getCount(), bucket.getTitle())),
            breakdown.getBucketsList().stream()
                .filter(DeviceHealthBreakdowns::isInService)
                .flatMap(DeviceHealthBreakdowns::inServiceParts))
        .collect(toImmutableList());
  }

  /**
   * Describes {@code breakdown} in one line: the count and title of each category, with In Service
   * split into idle and busy devices as the device page titles them. The categories that are not In
   * Service come first, in display order, so a narrow cell still shows them, for example {@code 4
   * Needs Manual Repair, 1 Quarantined, 2 In Service (Idle), 1 In Service (Busy)}. {@code No
   * devices} for a host without devices.
   */
  public static String summarize(DeviceHealthBreakdown breakdown) {
    ImmutableList<SummaryPart> parts = summarizeParts(breakdown);
    if (parts.isEmpty()) {
      return "No devices";
    }
    return parts.stream().map(part -> part.count() + " " + part.label()).collect(joining(", "));
  }

  private static boolean isInService(DeviceHealthBreakdown.Bucket bucket) {
    return bucket.getTitle().equals(HealthBucket.IN_SERVICE.title);
  }

  private static Stream<SummaryPart> inServiceParts(DeviceHealthBreakdown.Bucket bucket) {
    // A device In Service is busy exactly when its status is BUSY, as DeviceHealth decides.
    int busy =
        bucket.getStatusBreakdownList().stream()
            .filter(status -> status.getStatus().equals(DeviceStatus.BUSY.name()))
            .mapToInt(DeviceHealthBreakdown.StatusBreakdown::getCount)
            .sum();
    int idle = bucket.getCount() - busy;
    Stream.Builder<SummaryPart> parts = Stream.builder();
    if (idle > 0) {
      parts.add(new SummaryPart(idle, DeviceHealth.TITLE_IN_SERVICE_IDLE));
    }
    if (busy > 0) {
      parts.add(new SummaryPart(busy, DeviceHealth.TITLE_IN_SERVICE_BUSY));
    }
    return parts.build();
  }

  private static HealthBucket healthBucketOf(DeviceHealth.State state) {
    return switch (state) {
      case IN_SERVICE_IDLE, IN_SERVICE_BUSY -> HealthBucket.IN_SERVICE;
      case IN_TRANSITION -> HealthBucket.IN_TRANSITION;
      case AUTO_RECOVERY -> HealthBucket.IN_AUTO_RECOVERY;
      case NEEDS_MANUAL_REPAIR -> HealthBucket.NEEDS_MANUAL_REPAIR;
      case QUARANTINED -> HealthBucket.QUARANTINED;
      case UNKNOWN -> HealthBucket.UNKNOWN;
    };
  }

  private static DeviceHealthBreakdown.Bucket buildBucket(
      HealthBucket bucket, Multiset<DeviceStatus> statusCounts, int total) {
    int count = statusCounts.size();
    DeviceHealthBreakdown.Bucket.Builder builder =
        DeviceHealthBreakdown.Bucket.newBuilder().setTitle(bucket.title).setUiState(bucket.uiState);
    for (Multiset.Entry<DeviceStatus> entry : statusCounts.entrySet()) {
      builder.addStatusBreakdown(
          DeviceHealthBreakdown.StatusBreakdown.newBuilder()
              .setStatus(entry.getElement().name())
              .setCount(entry.getCount()));
    }
    return builder.setCount(count).setPercent(100.0f * count / total).build();
  }
}
