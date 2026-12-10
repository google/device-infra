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
 * Standalone ATS (OSS) exclusive host key descriptors (Group 2).
 *
 * <p>Kept separate from {@link HostKeys} so that catalog holds only the universal common keys and
 * the shared helper methods; this catalog holds the keys that exist only in the standalone ATS
 * deployment: the host WiFi SSID, and the columns of the ATS legacy host list that no common key
 * covers (multitest_transport/api/host_api.py), with the summary page's device utilization in place
 * of its device counts.
 */
public final class AtsHostKeys {

  /** Fed by ConfigService ({@code LabConfig.wifi_config.ssid}), so it contributes no mask. */
  public static final HostKeyDescriptor WIFI_SSID =
      HostKeyDescriptor.builder()
          .setId(HostKeys.PREFIX_HOST_CONFIG + "wifi_ssid")
          .setDisplay(KeyDisplay.of("Configured Wi-Fi SSID"))
          .setAliases(
              "wifi",
              "wi-fi",
              "ssid",
              "wifi ssid",
              "wi-fi ssid",
              "configured wifi",
              "configured wi-fi",
              "configured wifi ssid",
              "network")
          .build();

  /** The host's group, from its {@code host_group} property. */
  public static final HostKeyDescriptor HOST_GROUP =
      HostKeyDescriptor.builder()
          .setId(HostKeys.PREFIX_HOST_PROPERTY + "host_group")
          .setLabInfoSource(LabInfoSource.hostProperty("host_group"))
          .setDisplay(KeyDisplay.of("Host Group"))
          .setIsHostProperty(true)
          .build();

  /** The host's lab, from its {@code lab_location} property. */
  public static final HostKeyDescriptor LAB =
      HostKeyDescriptor.builder()
          .setId(HostKeys.PREFIX_HOST_PROPERTY + "lab_location")
          .setLabInfoSource(LabInfoSource.hostProperty("lab_location"))
          .setDisplay(KeyDisplay.of("Lab"))
          .setAliases("lab location")
          .setIsHostProperty(true)
          .build();

  /**
   * The distinct products ({@code product_board} dimension) of the host's devices, which the legacy
   * list calls run targets. Synthesized from the device list, so it contributes no mask. Host
   * search only.
   */
  public static final HostKeyDescriptor RUN_TARGETS =
      HostKeyDescriptor.builder()
          .setId(HostKeys.PREFIX_HOST_FIELD + "run_targets")
          .setDisplay(
              KeyDisplay.plural("Run Targets")
                  .withDescription("The products (product_board) of the host's devices."))
          .build();

  /**
   * The host's pools, which the legacy list takes from its host group ({@code host_group}
   * property). Synthesized from the host properties, so it contributes no mask. Host search only.
   */
  public static final HostKeyDescriptor POOLS =
      HostKeyDescriptor.builder()
          .setId(HostKeys.PREFIX_HOST_FIELD + "pools")
          .setDisplay(
              KeyDisplay.plural("Pools").withDescription("The host's host group (host_group)."))
          .build();

  /**
   * The host's device utilization as the summary page shows it: its busy, idle and other devices in
   * one bar. Its value, by which it sorts and compares, is the busy percentage of the host's
   * devices. Synthesized from the device list. Host search only.
   */
  public static final HostKeyDescriptor DEVICE_UTILIZATION =
      HostKeyDescriptor.builder()
          .setId(HostKeys.PREFIX_HOST_FIELD + "device_utilization")
          .setDisplay(
              KeyDisplay.of("Device Utilization")
                  .withDescription(
                      "The host's devices that are used by customers (In Service (BUSY)),"
                          + " available (In Service (IDLE)) or out of service (Others). Sorted and"
                          + " compared by the busy percentage."))
          .setAliases("utilization")
          .setIsIntComparable(true)
          .build();

  /** Group 2: Standalone ATS exclusive host keys. */
  public static final ImmutableList<HostKeyDescriptor> ATS_HOST_KEYS =
      ImmutableList.of(WIFI_SSID, HOST_GROUP, RUN_TARGETS, POOLS, LAB, DEVICE_UTILIZATION);

  private AtsHostKeys() {}
}
