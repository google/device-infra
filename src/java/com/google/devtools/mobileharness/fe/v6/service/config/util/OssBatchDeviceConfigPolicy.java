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

package com.google.devtools.mobileharness.fe.v6.service.config.util;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Sets;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigurableDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.wireless.qa.mobileharness.shared.api.spec.TestbedDeviceSpec;
import javax.inject.Inject;
import javax.inject.Singleton;

/** OSS and ATS deployment policy for batch device dimension configuration. */
@Singleton
public final class OssBatchDeviceConfigPolicy implements BatchDeviceConfigPolicy {

  private static final ImmutableList<ConfigurableDimension> CURATED_DIMENSIONS =
      ImmutableList.of(
          ConfigurableDimension.newBuilder()
              .setDimensionName("recovery")
              .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
              .setDescription("Recovery action between tests, such as wipe or test_harness")
              .build(),
          ConfigurableDimension.newBuilder()
              .setDimensionName("skip_suw_app")
              .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
              .setDescription("Setup wizard packages disabled on the device during preparation")
              .build(),
          ConfigurableDimension.newBuilder()
              .setDimensionName("pool")
              .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
              .setDescription("Restricts the device to jobs that request this pool")
              .build(),
          ConfigurableDimension.newBuilder()
              .setDimensionName("persist_test_harness")
              .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
              .setDescription(
                  "Only accepts jobs that keep persistent test harness mode off (value must be"
                      + " false)")
              .build());

  private static final ImmutableList<String> SORTED_SYSTEM_DETECTED_DIMENSION_NAMES =
      ImmutableList.sortedCopyOf(BatchDeviceConfigUtil.COMMON_SYSTEM_DETECTED_DIMENSION_NAMES);

  private static final ImmutableList<String> SORTED_BLOCKED_DIMENSION_NAMES =
      ImmutableList.sortedCopyOf(
          Sets.union(
              BatchDeviceConfigUtil.COMMON_SYSTEM_DETECTED_DIMENSION_NAMES,
              ImmutableSet.of(TestbedDeviceSpec.SUBDEVICE_DIMENSIONS_KEY)));

  @Inject
  @VisibleForTesting
  public OssBatchDeviceConfigPolicy() {}

  @Override
  public ImmutableList<ConfigurableDimension> getCuratedDimensions() {
    return CURATED_DIMENSIONS;
  }

  @Override
  public boolean allowCustomDimensions() {
    return true;
  }

  @Override
  public boolean discoverFleetDimensionsFromDeviceConfigs() {
    return true;
  }

  @Override
  public ImmutableSet<String> getSystemDetectedDimensionNames() {
    return BatchDeviceConfigUtil.COMMON_SYSTEM_DETECTED_DIMENSION_NAMES;
  }

  @Override
  public ImmutableList<String> getSortedSystemDetectedDimensionNames() {
    return SORTED_SYSTEM_DETECTED_DIMENSION_NAMES;
  }

  @Override
  public ImmutableList<String> getSortedBlockedDimensionNames() {
    return SORTED_BLOCKED_DIMENSION_NAMES;
  }
}
