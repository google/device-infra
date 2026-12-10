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

import com.google.common.base.Ascii;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Iterables;
import com.google.common.primitives.Ints;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Cell;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Column;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.DeviceRef;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.HostRef;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Indicator;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.LinkCell;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.NavTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Row;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.StatusCell;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.TextCell;
import com.google.devtools.mobileharness.fe.v6.service.search.index.DeviceRecord;
import com.google.devtools.mobileharness.fe.v6.service.search.index.FleetIndexBuilder;
import com.google.devtools.mobileharness.fe.v6.service.search.index.FleetSnapshot;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.DeviceKeys;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.HostKeys;
import java.util.List;
import java.util.stream.Stream;
import javax.inject.Inject;

/** Turns indexed device records into result-table {@link Column}s and typed {@link Cell}s. */
public final class FleetCellMapper {

  /** Device status name to semantic indicator. */
  private static final ImmutableMap<String, Indicator> STATUS_INDICATORS =
      ImmutableMap.<String, Indicator>builder()
          .put("IDLE", Indicator.INDICATOR_OK)
          .put("BUSY", Indicator.INDICATOR_ACTIVE)
          .put("RUNNING", Indicator.INDICATOR_ACTIVE)
          .put("MISSING", Indicator.INDICATOR_ERROR)
          .put("FAILED", Indicator.INDICATOR_ERROR)
          .put("ERROR", Indicator.INDICATOR_ERROR)
          .buildOrThrow();

  /** How the values of a key are displayed, e.g. a battery level of "100" as "100%". */
  private enum ValueFormat {
    /** A whole percentage from 0 to 100 gets "%"; other values, like a "-1", show as they are. */
    PERCENT {
      @Override
      String format(String value) {
        Integer percent = Ints.tryParse(value);
        return percent != null && percent >= 0 && percent <= 100 ? value + "%" : value;
      }
    };

    abstract String format(String value);
  }

  /** The display formats of the keys whose values do not show as they are. */
  private static final ImmutableMap<String, ValueFormat> VALUE_FORMATS =
      ImmutableMap.of(DeviceKeys.BATTERY_LEVEL.id(), ValueFormat.PERCENT);

  /**
   * The keys whose repeated values show once, like the build, which Android devices report as is
   * and lowercased.
   */
  private static final ImmutableSet<String> DEDUPED_KEY_IDS =
      ImmutableSet.of(DeviceKeys.PREFIX_DIMENSION + "build");

  @Inject
  FleetCellMapper() {}

  /** Builds one result row for a device: its UUID as id, plus one cell per requested column key. */
  public Row row(DeviceRecord device, List<String> columnKeys, FleetSnapshot snapshot) {
    Row.Builder row = Row.newBuilder().setId(device.deviceId());
    for (String keyId : columnKeys) {
      row.addCells(cell(keyId, device, snapshot));
    }
    return row.build();
  }

  /** Builds a typed cell for a device and column key. */
  public Cell cell(String keyId, DeviceRecord device, FleetSnapshot snapshot) {
    if (keyId.equals(DeviceKeys.UUID.id())) {
      return Cell.newBuilder().setLink(deviceLink(device)).build();
    }
    if (keyId.equals(HostKeys.HOST_NAME.id())) {
      return Cell.newBuilder().setLink(hostLink(device)).build();
    }
    if (keyId.equals(DeviceKeys.STATUS.id())) {
      String status = firstValue(device.values(DeviceKeys.STATUS.id()));
      return Cell.newBuilder().setStatus(statusCell(status)).build();
    }
    return Cell.newBuilder()
        .setText(textCell(withUnit(keyId, displayValues(device, keyId, snapshot))))
        .build();
  }

  /**
   * Formats each display value with the key's {@link ValueFormat}, if it has one, e.g. appends "%"
   * to a battery level. The values of other keys show as they are.
   */
  static ImmutableList<String> withUnit(String keyId, List<String> displayValues) {
    ValueFormat format = VALUE_FORMATS.get(keyId);
    if (format == null) {
      return ImmutableList.copyOf(displayValues);
    }
    return displayValues.stream().map(format::format).collect(toImmutableList());
  }

  private static LinkCell deviceLink(DeviceRecord device) {
    String hostName = firstValue(device.values(HostKeys.HOST_NAME.id()));
    String hostIp = firstValue(device.values(HostKeys.HOST_IP.id()));
    String universe = firstValue(device.values(FleetIndexBuilder.HOST_FIELD_ATS_CONTROLLER_ID));
    DeviceRef.Builder deviceRef =
        DeviceRef.newBuilder().setId(device.deviceId()).setHostName(hostName).setHostIp(hostIp);
    if (!universe.isEmpty()) {
      deviceRef.setUniverse(universe);
    }
    return LinkCell.newBuilder()
        .setText(device.deviceId())
        .setTarget(NavTarget.newBuilder().setDevice(deviceRef))
        .build();
  }

  private static LinkCell hostLink(DeviceRecord device) {
    String hostName = firstValue(device.values(HostKeys.HOST_NAME.id()));
    String hostIp = firstValue(device.values(HostKeys.HOST_IP.id()));
    String universe = firstValue(device.values(FleetIndexBuilder.HOST_FIELD_ATS_CONTROLLER_ID));
    HostRef.Builder hostRef = HostRef.newBuilder().setHostName(hostName).setHostIp(hostIp);
    if (!universe.isEmpty()) {
      hostRef.setUniverse(universe);
    }
    return LinkCell.newBuilder()
        .setText(hostName)
        .setTarget(NavTarget.newBuilder().setHost(hostRef))
        .build();
  }

  private static StatusCell statusCell(String status) {
    Indicator indicator =
        STATUS_INDICATORS.getOrDefault(Ascii.toUpperCase(status), Indicator.INDICATOR_NEUTRAL);
    return StatusCell.newBuilder().setText(status).setIndicator(indicator).build();
  }

  private static TextCell textCell(ImmutableList<String> values) {
    return TextCell.newBuilder().setValue(String.join(", ", values)).build();
  }

  /**
   * The device's display-cased values for a key, in the same key-namespace scheme the index builder
   * uses. A single-valued key yields a one-element list (or an empty list when the value is
   * absent); a multi-valued key yields all its values, once each for {@link #DEDUPED_KEY_IDS}.
   */
  private static ImmutableList<String> displayValues(
      DeviceRecord device, String keyId, FleetSnapshot snapshot) {
    ImmutableList<String> values = device.values(keyId);
    if (values.isEmpty()) {
      return ImmutableList.of();
    }
    ImmutableMap<String, String> displays = snapshot.index().valueDisplays(keyId);
    if (displays.isEmpty()) {
      return values;
    }
    Stream<String> shown =
        values.stream().map(val -> displays.getOrDefault(Ascii.toLowerCase(val), val));
    if (DEDUPED_KEY_IDS.contains(keyId)) {
      shown = shown.distinct();
    }
    return shown.collect(toImmutableList());
  }

  private static String firstValue(ImmutableList<String> list) {
    return Iterables.getFirst(list, "");
  }
}
