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

import static com.google.common.truth.Truth.assertThat;

import com.google.common.collect.ImmutableMap;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.UtilizationCell;
import com.google.devtools.mobileharness.fe.v6.service.search.index.DeviceUtilizationCounts;
import com.google.devtools.mobileharness.fe.v6.service.search.index.HostRecord;
import java.util.Optional;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class HostCellMapperTest {

  @Test
  public void utilizationCell_carriesTheBusyIdleAndOtherDeviceCounts() {
    HostRecord host =
        HostRecord.create(
            "lab",
            ImmutableMap.of(),
            /* deviceCount= */ 12,
            Optional.of(
                new DeviceUtilizationCounts(/* busy= */ 7, /* idle= */ 4, /* others= */ 1)));

    assertThat(HostCellMapper.utilizationCell(host))
        .isEqualTo(UtilizationCell.newBuilder().setBusy(7).setIdle(4).setOthers(1).build());
  }

  @Test
  public void utilizationCell_hostWithoutDeviceCounts_hasNoDevices() {
    HostRecord host = HostRecord.create("lab", ImmutableMap.of(), /* deviceCount= */ 0);

    assertThat(HostCellMapper.utilizationCell(host))
        .isEqualTo(UtilizationCell.getDefaultInstance());
  }
}
