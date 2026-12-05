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

import static com.google.common.collect.ImmutableListMultimap.toImmutableListMultimap;
import static java.util.stream.Collectors.joining;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableSortedMultiset;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.device.util.DeviceHealth;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.UiState;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceHealthBreakdown;
import java.util.List;
import java.util.Locale;

/** Utility class for creating {@link DeviceHealthBreakdown}. */
public final class DeviceHealthBreakdowns {

  /**
   * The health categories of the breakdown, in display order. A category has the title of the
   * device page for the same health, without the detail in parentheses.
   */
  private enum Category {
    IN_SERVICE("In Service", UiState.HEALTHY),
    IN_TRANSITION("In Transition", UiState.TRANSITIONING),
    IN_AUTO_RECOVERY(DeviceHealth.TITLE_IN_AUTO_RECOVERY, UiState.RECOVERING),
    NEEDS_MANUAL_REPAIR(DeviceHealth.TITLE_NEEDS_MANUAL_REPAIR, UiState.ERROR),
    QUARANTINED(DeviceHealth.TITLE_QUARANTINED, UiState.BLOCKED),
    UNKNOWN(DeviceHealth.TITLE_UNKNOWN, UiState.UI_STATE_UNSPECIFIED);

    private final String title;
    private final UiState uiState;

    Category(String title, UiState uiState) {
      this.title = title;
      this.uiState = uiState;
    }

    /** Returns the category of {@code deviceInfo}, as {@link DeviceHealth} classifies it. */
    static Category of(DeviceInfo deviceInfo) {
      return switch (DeviceHealth.of(deviceInfo).state()) {
        case IN_SERVICE_IDLE, IN_SERVICE_BUSY -> IN_SERVICE;
        case IN_TRANSITION -> IN_TRANSITION;
        case AUTO_RECOVERY -> IN_AUTO_RECOVERY;
        case NEEDS_MANUAL_REPAIR -> NEEDS_MANUAL_REPAIR;
        case QUARANTINED -> QUARANTINED;
        case UNKNOWN -> UNKNOWN;
      };
    }
  }

  private DeviceHealthBreakdowns() {}

  /**
   * Creates the {@link DeviceHealthBreakdown} of the devices of a host. It lists the categories
   * that have devices.
   */
  public static DeviceHealthBreakdown create(List<DeviceInfo> deviceInfos) {
    ImmutableListMultimap<Category, DeviceStatus> statusesByCategory =
        deviceInfos.stream()
            .collect(toImmutableListMultimap(Category::of, DeviceInfo::getDeviceStatus));

    int total = deviceInfos.size();
    DeviceHealthBreakdown.Builder builder = DeviceHealthBreakdown.newBuilder().setTotal(total);
    for (Category category : Category.values()) {
      ImmutableList<DeviceStatus> statuses = statusesByCategory.get(category);
      if (statuses.isEmpty()) {
        continue;
      }
      builder.addBuckets(
          DeviceHealthBreakdown.Bucket.newBuilder()
              .setTitle(category.title)
              .setCount(statuses.size())
              .setUiState(category.uiState)
              .setTooltip(createTooltip(category.title, statuses, total)));
    }
    return builder.build();
  }

  /**
   * Creates the tooltip of a category: its share of the {@code total} devices and the number of its
   * devices in each status, such as {@code In Service: 9 of 14 (64%), 6 Idle, 3 Busy}.
   */
  private static String createTooltip(
      String title, ImmutableList<DeviceStatus> statuses, int total) {
    int count = statuses.size();
    // A sorted multiset of the statuses lists them in the order of the DeviceStatus enum.
    String statusCounts =
        ImmutableSortedMultiset.copyOf(statuses).entrySet().stream()
            .map(entry -> entry.getCount() + " " + createStatusName(entry.getElement()))
            .collect(joining(", "));
    return String.format(
        Locale.ROOT,
        "%s: %d of %d (%d%%), %s",
        title,
        count,
        total,
        Math.round(100.0 * count / total),
        statusCounts);
  }

  private static String createStatusName(DeviceStatus status) {
    return switch (status) {
      case INIT -> "Init";
      case IDLE -> "Idle";
      case BUSY -> "Busy";
      case DYING -> "Dying";
      case PREPPING -> "Prepping";
      case DIRTY -> "Dirty";
      case LAMEDUCK -> "Lameduck";
      case MISSING -> "Missing";
      case FAILED -> "Failed";
      case UNRECOGNIZED -> "Unknown";
    };
  }
}
