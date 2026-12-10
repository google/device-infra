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
 * deployment.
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

  /** Group 2: Standalone ATS exclusive host keys. */
  public static final ImmutableList<HostKeyDescriptor> ATS_HOST_KEYS = ImmutableList.of(WIFI_SSID);

  private AtsHostKeys() {}
}
