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

package com.google.devtools.mobileharness.fe.v6.service.search.query;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.stream.Collectors.joining;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Ascii;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Iterables;
import com.google.devtools.mobileharness.fe.v6.service.host.util.DeviceHealthBreakdowns;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Cell;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Column;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.HostRef;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Indicator;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.LinkCell;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.NavTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.StatusCell;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.TextCell;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.TextSegment;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.UtilizationCell;
import com.google.devtools.mobileharness.fe.v6.service.search.index.DeviceUtilizationCounts;
import com.google.devtools.mobileharness.fe.v6.service.search.index.FleetIndexBuilder;
import com.google.devtools.mobileharness.fe.v6.service.search.index.FleetSnapshot;
import com.google.devtools.mobileharness.fe.v6.service.search.index.HostRecord;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.AtsHostKeys;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.HostKeys;
import javax.inject.Inject;

/**
 * Turns indexed host records into result-table {@link Column}s and typed {@link Cell}s.
 *
 * <p>Mirrors {@link FleetCellMapper} for host-entity search, rendering:
 *
 * <ul>
 *   <li>{@code host_field::host_name} as a {@link LinkCell} to the host page;
 *   <li>{@code host_field::connectivity} as a {@link StatusCell} with semantic color indicator;
 *   <li>the standalone ATS device utilization as a {@link UtilizationCell} of the host's busy, idle
 *       and other device counts, which the frontend renders like the summary page's;
 *   <li>the device breakdown as a {@link TextCell} that counts the host's devices in each health
 *       category, those that are not In Service first;
 *   <li>all remaining host fields and host properties as comma-joined {@link TextCell}s.
 * </ul>
 */
public final class HostCellMapper {

  /** Host connectivity status name to semantic indicator. */
  private static final ImmutableMap<String, Indicator> CONNECTIVITY_INDICATORS =
      ImmutableMap.<String, Indicator>builder()
          .put("RUNNING", Indicator.INDICATOR_OK)
          .put("CONNECTED", Indicator.INDICATOR_OK)
          .put("MISSING", Indicator.INDICATOR_ERROR)
          .put("DISCONNECTED", Indicator.INDICATOR_ERROR)
          .put("UNKNOWN", Indicator.INDICATOR_NEUTRAL)
          .buildOrThrow();

  @Inject
  HostCellMapper() {}

  /** Builds a typed cell for a host and column key. */
  public Cell cell(String keyId, HostRecord host, FleetSnapshot snapshot) {
    if (keyId.equals(HostKeys.HOST_NAME.id())) {
      return Cell.newBuilder().setLink(hostLink(host)).build();
    }
    if (keyId.equals(HostKeys.CONNECTIVITY.id())) {
      String connectivity = firstValue(host.values(HostKeys.CONNECTIVITY.id()));
      return Cell.newBuilder().setStatus(statusCell(connectivity)).build();
    }
    if (keyId.equals(AtsHostKeys.DEVICE_UTILIZATION.id())) {
      return Cell.newBuilder().setUtilization(utilizationCell(host)).build();
    }
    if (keyId.equals(HostKeys.DEVICE_BREAKDOWN.id())) {
      return Cell.newBuilder()
          .setText(
              deviceBreakdownCell(
                  DeviceHealthBreakdowns.summarizeParts(host.deviceHealthBreakdown())))
          .build();
    }
    return Cell.newBuilder().setText(textCell(displayValues(host, keyId, snapshot))).build();
  }

  /** The host's busy, idle and other device counts, for its device utilization bar. */
  @VisibleForTesting
  static UtilizationCell utilizationCell(HostRecord host) {
    if (host.deviceUtilization().isEmpty()) {
      return UtilizationCell.getDefaultInstance();
    }
    DeviceUtilizationCounts counts = host.deviceUtilization().get();
    return UtilizationCell.newBuilder()
        .setBusy(counts.busy())
        .setIdle(counts.idle())
        .setOthers(counts.others())
        .build();
  }

  private static LinkCell hostLink(HostRecord host) {
    String hostName = host.hostName();
    String hostIp = firstValue(host.values(HostKeys.HOST_IP.id()));
    String universe = firstValue(host.values(FleetIndexBuilder.HOST_FIELD_ATS_CONTROLLER_ID));
    HostRef.Builder hostRef = HostRef.newBuilder().setHostName(hostName).setHostIp(hostIp);
    if (!universe.isEmpty()) {
      hostRef.setUniverse(universe);
    }
    return LinkCell.newBuilder()
        .setText(hostName)
        .setTarget(NavTarget.newBuilder().setHost(hostRef))
        .build();
  }

  private static StatusCell statusCell(String connectivity) {
    Indicator indicator =
        CONNECTIVITY_INDICATORS.getOrDefault(
            Ascii.toUpperCase(connectivity), Indicator.INDICATOR_NEUTRAL);
    return StatusCell.newBuilder().setText(connectivity).setIndicator(indicator).build();
  }

  private static TextCell textCell(ImmutableList<String> values) {
    return TextCell.newBuilder().setValue(String.join(", ", values)).build();
  }

  /**
   * Builds a {@link TextCell} for a host's device breakdown, emphasizing every category count in
   * {@code segments} while keeping the space after each count in the plain label segment so bold
   * digits do not widen the gap. A host with no devices gets plain {@code "No devices"} with no
   * segments.
   */
  private static TextCell deviceBreakdownCell(
      ImmutableList<DeviceHealthBreakdowns.SummaryPart> parts) {
    if (parts.isEmpty()) {
      return TextCell.newBuilder().setValue("No devices").build();
    }
    String value =
        parts.stream().map(part -> part.count() + " " + part.label()).collect(joining(", "));
    TextCell.Builder builder = TextCell.newBuilder().setValue(value);
    for (int i = 0; i < parts.size(); i++) {
      DeviceHealthBreakdowns.SummaryPart part = parts.get(i);
      builder.addSegments(
          TextSegment.newBuilder()
              .setText(String.valueOf(part.count()))
              .setEmphasized(true)
              .build());
      String labelSuffix = (i + 1 < parts.size()) ? " " + part.label() + ", " : " " + part.label();
      builder.addSegments(TextSegment.newBuilder().setText(labelSuffix).build());
    }
    return builder.build();
  }

  /**
   * The host's display-cased values for a key, in the same key-namespace scheme the host index
   * builder uses.
   */
  private static ImmutableList<String> displayValues(
      HostRecord host, String keyId, FleetSnapshot snapshot) {
    ImmutableList<String> values = host.values(keyId);
    if (values.isEmpty()) {
      return ImmutableList.of();
    }
    ImmutableMap<String, String> displays = snapshot.hostIndex().valueDisplays(keyId);
    if (displays.isEmpty()) {
      return values;
    }
    return values.stream()
        .map(val -> displays.getOrDefault(Ascii.toLowerCase(val), val))
        .collect(toImmutableList());
  }

  private static String firstValue(ImmutableList<String> list) {
    return Iterables.getFirst(list, "");
  }
}
