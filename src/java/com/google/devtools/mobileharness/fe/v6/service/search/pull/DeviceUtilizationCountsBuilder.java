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

import com.google.common.collect.EnumMultiset;
import com.google.common.collect.Multiset;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.device.util.DeviceHealth;
import com.google.devtools.mobileharness.fe.v6.service.search.index.DeviceUtilizationCounts;
import java.util.List;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Builder for the {@link DeviceUtilizationCounts} of a host's devices. */
@Singleton
final class DeviceUtilizationCountsBuilder {

  /** The parts of the summary page's device utilization bar. */
  private enum Part {
    BUSY,
    IDLE,
    OTHERS,
  }

  @Inject
  DeviceUtilizationCountsBuilder() {}

  /** Counts {@code deviceInfos} by their {@link DeviceHealth}, as the summary page does. */
  DeviceUtilizationCounts build(List<DeviceInfo> deviceInfos) {
    Multiset<Part> counts = EnumMultiset.create(Part.class);
    for (DeviceInfo deviceInfo : deviceInfos) {
      counts.add(partOf(DeviceHealth.of(deviceInfo).state()));
    }
    return new DeviceUtilizationCounts(
        counts.count(Part.BUSY), counts.count(Part.IDLE), counts.count(Part.OTHERS));
  }

  private static Part partOf(DeviceHealth.State state) {
    return switch (state) {
      case IN_SERVICE_BUSY -> Part.BUSY;
      case IN_SERVICE_IDLE -> Part.IDLE;
      default -> Part.OTHERS;
    };
  }
}
