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

package com.google.devtools.mobileharness.fe.v6.service.search.index;

import static com.google.common.truth.Truth.assertThat;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class DeviceUtilizationCountsTest {

  @Test
  public void total_addsUpAllDevices() {
    assertThat(new DeviceUtilizationCounts(7, 4, 1).total()).isEqualTo(12);
  }

  @Test
  public void busyPercent_roundsToWholePercent() {
    // 1 of 9 devices busy is 11.1%, and 7 of 12 is 58.3%.
    assertThat(new DeviceUtilizationCounts(1, 1, 7).busyPercent()).isEqualTo(11);
    assertThat(new DeviceUtilizationCounts(7, 4, 1).busyPercent()).isEqualTo(58);
  }

  @Test
  public void busyPercent_noDevices_isZero() {
    assertThat(new DeviceUtilizationCounts(0, 0, 0).busyPercent()).isEqualTo(0);
  }
}
