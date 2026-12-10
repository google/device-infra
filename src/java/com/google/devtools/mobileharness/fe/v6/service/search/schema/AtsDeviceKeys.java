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

package com.google.devtools.mobileharness.fe.v6.service.search.schema;

import com.google.common.collect.ImmutableList;

/**
 * Standalone ATS (OSS) exclusive device key descriptors (Group 2).
 *
 * <p>Kept separate from {@link DeviceKeys} so that catalog holds only the universal common keys and
 * the shared helper methods; this catalog holds the keys that exist only in the standalone ATS
 * deployment.
 */
public final class AtsDeviceKeys {

  // The columns of the ATS legacy device list that no common key covers, read from the same
  // dimensions as there (olcs_lab_info_stub.py in multitest_transport). As built-in keys they keep
  // their legacy names and are indexed with the core snapshot, so device search offers them as soon
  // as a device reports them.

  /** The legacy Product column: the {@code product_board} dimension. */
  public static final DeviceKeyDescriptor PRODUCT =
      DeviceKeys.dimensionKey("product_board", KeyDisplay.of("Product"), "product board");

  /** The legacy Variant column: the {@code device} dimension. */
  public static final DeviceKeyDescriptor VARIANT =
      DeviceKeys.dimensionKey("device", KeyDisplay.of("Variant"), "product variant");

  /** The legacy Product Name column, hidden there by default: the {@code type} dimension. */
  public static final DeviceKeyDescriptor PRODUCT_NAME =
      DeviceKeys.dimensionKey("type", KeyDisplay.of("Product Name"));

  /** The legacy Build Id column: the {@code build} dimension. */
  public static final DeviceKeyDescriptor BUILD =
      DeviceKeys.dimensionKey("build", KeyDisplay.of("Build"), "build id");

  /** The legacy SIM State column: the {@code sim_state} dimension. */
  public static final DeviceKeyDescriptor SIM_STATE =
      DeviceKeys.dimensionKey("sim_state", KeyDisplay.of("SIM State"), "sim");

  /** Group 2: Standalone ATS exclusive device keys. */
  public static final ImmutableList<DeviceKeyDescriptor> ATS_DEVICE_KEYS =
      ImmutableList.of(PRODUCT, VARIANT, PRODUCT_NAME, BUILD, SIM_STATE);

  private AtsDeviceKeys() {}
}
