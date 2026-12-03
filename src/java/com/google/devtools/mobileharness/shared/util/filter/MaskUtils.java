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

package com.google.devtools.mobileharness.shared.util.filter;

import static com.google.common.collect.ImmutableList.toImmutableList;

import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceList;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult.LabView;
import com.google.protobuf.FieldMask;
import java.util.Optional;

/**
 * Post-build trimming of lab query data, plus the field-mask path predicate that {@link
 * CompiledLabInfoMask} and {@link CompiledDeviceInfoMask} compile against.
 *
 * <p>{@link #trimLabView} applies compiled masks to a {@link LabView} that was built in full; it is
 * how a data source without push-down still honours the masks it is given.
 */
public final class MaskUtils {

  private MaskUtils() {}

  /**
   * Whether {@code path} is touched by {@code fieldMask}: the path is listed, an ancestor of it is
   * listed (so it is fully covered), or a descendant of it is listed (so it is partially needed).
   * An empty field mask touches nothing.
   */
  public static boolean isFieldRequested(FieldMask fieldMask, String path) {
    for (String candidate : fieldMask.getPathsList()) {
      if (candidate.equals(path)
          || path.startsWith(candidate + ".")
          || candidate.startsWith(path + ".")) {
        return true;
      }
    }
    return false;
  }

  /**
   * Applies compiled masks to a fully built {@link LabView}. Lab and device counts are kept as they
   * are; a {@code LabInfo} or {@code DeviceInfo} the masks drop entirely is removed.
   */
  public static LabView trimLabView(
      LabView labView, CompiledLabInfoMask labInfoMask, CompiledDeviceInfoMask deviceInfoMask) {
    if (labInfoMask == CompiledLabInfoMask.retainAll()
        && deviceInfoMask == CompiledDeviceInfoMask.retainAll()) {
      return labView;
    }
    return labView.toBuilder()
        .clearLabData()
        .addAllLabData(
            labView.getLabDataList().stream()
                .map(labData -> trimLabData(labData, labInfoMask, deviceInfoMask))
                .collect(toImmutableList()))
        .build();
  }

  private static LabData trimLabData(
      LabData labData, CompiledLabInfoMask labInfoMask, CompiledDeviceInfoMask deviceInfoMask) {
    LabData.Builder trimmed = labData.toBuilder().clearLabInfo();
    if (labData.hasLabInfo()) {
      labInfoMask.project(labData.getLabInfo()).ifPresent(trimmed::setLabInfo);
    }
    if (labData.hasDeviceList() && deviceInfoMask != CompiledDeviceInfoMask.retainAll()) {
      DeviceList.Builder deviceList = trimmed.getDeviceListBuilder();
      if (!deviceInfoMask.keepsDeviceInfo()) {
        deviceList.clearDeviceInfo();
      } else {
        deviceList
            .clearDeviceInfo()
            .addAllDeviceInfo(
                labData.getDeviceList().getDeviceInfoList().stream()
                    .map(deviceInfoMask::project)
                    .flatMap(Optional::stream)
                    .collect(toImmutableList()));
      }
    }
    return trimmed.build();
  }
}
