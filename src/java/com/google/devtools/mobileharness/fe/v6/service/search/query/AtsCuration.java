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

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Fleet;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.FleetTryCategory;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.AtsDeviceKeyRegistry;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.AtsDeviceKeys;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.AtsHostKeyRegistry;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.AtsHostKeys;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.DeviceKeyDescriptor;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.DeviceKeyRegistry;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.DeviceKeys;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.HostKeyDescriptor;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.HostKeyRegistry;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.HostKeys;
import javax.inject.Inject;

/**
 * The ats {@link ScenarioCuration}: the OSS build's curation for a single local ATS controller.
 *
 * <p>This is the {@link Fleet#FLEET_SELF} curation in the OSS build. It promotes and defaults the
 * host WiFi SSID key ({@code host_config::wifi_ssid}) that ats enriches hosts with from {@code
 * LabConfig.wifi_config}, and omits the partner-ats-only controller axis. Its default device
 * columns are those of the ats legacy device list with Health and Type right before Status, and its
 * default host columns start with those of the ats legacy host list. Its {@link #keyPriority}
 * delegates to the shared {@link FleetKeyPriority}, so the ats versus internal distinction stays
 * here in the build-specific impl rather than in a fleet switch.
 */
public final class AtsCuration implements ScenarioCuration {

  private final AtsDeviceKeyRegistry deviceKeyRegistry;
  private final AtsHostKeyRegistry hostKeyRegistry;

  @Inject
  AtsCuration(AtsDeviceKeyRegistry deviceKeyRegistry, AtsHostKeyRegistry hostKeyRegistry) {
    this.deviceKeyRegistry = deviceKeyRegistry;
    this.hostKeyRegistry = hostKeyRegistry;
  }

  public AtsCuration() {
    this(new AtsDeviceKeyRegistry(), new AtsHostKeyRegistry());
  }

  @Override
  public DeviceKeyRegistry deviceKeyRegistry() {
    return deviceKeyRegistry;
  }

  @Override
  public HostKeyRegistry hostKeyRegistry() {
    return hostKeyRegistry;
  }

  @Override
  public ImmutableList<DeviceKeyDescriptor> deviceFilterByRow() {
    return ImmutableList.of(
        DeviceKeys.UUID,
        DeviceKeys.HOST_NAME,
        DeviceKeys.STATUS,
        DeviceKeys.MODEL,
        DeviceKeys.SDK_VERSION);
  }

  @Override
  public ImmutableList<DeviceKeyDescriptor> deviceGroupByRow() {
    return ImmutableList.of(DeviceKeys.HOST_NAME, AtsDeviceKeys.PRODUCT);
  }

  @Override
  public ImmutableList<DeviceKeyDescriptor> deviceGroupByCandidates() {
    return ImmutableList.of(
        DeviceKeys.STATUS,
        DeviceKeys.MODEL,
        AtsDeviceKeys.PRODUCT,
        DeviceKeys.TYPE,
        DeviceKeys.HOST_NAME);
  }

  @Override
  public ImmutableList<DeviceKeyDescriptor> deviceDefaultColumns() {
    // The ATS legacy device list's columns in its order, with Health and Type right before Status,
    // then the other device search defaults.
    return ImmutableList.of(
        DeviceKeys.UUID,
        DeviceKeys.HOST_NAME,
        DeviceKeys.HEALTH,
        DeviceKeys.TYPE,
        DeviceKeys.STATUS,
        AtsDeviceKeys.PRODUCT,
        AtsDeviceKeys.VARIANT,
        AtsDeviceKeys.BUILD,
        AtsDeviceKeys.SIM_STATE,
        DeviceKeys.BATTERY_LEVEL,
        DeviceKeys.MODEL,
        DeviceKeys.OS);
  }

  @Override
  public ImmutableList<DeviceKeyDescriptor> deviceRecommendedColumns() {
    return ImmutableList.of(
        DeviceKeys.HOST_NAME,
        DeviceKeys.STATUS,
        DeviceKeys.TYPE,
        DeviceKeys.MODEL,
        DeviceKeys.SDK_VERSION,
        DeviceKeys.DEVICE_CLASS_NAME,
        DeviceKeys.MANUFACTURER);
  }

  // ---- Host-entity curation ----
  //
  // Ported from the prototype's ats-one HOST_* lists (suggest_engine.py), plus the host group of
  // the ATS legacy host list, which is also promoted into the host "Group by:" row. ATS configures
  // Wi-Fi at the host level, so WiFi SSID is promoted across host filter, group-by, and columns.

  @Override
  public ImmutableList<HostKeyDescriptor> hostFilterByRow() {
    return ImmutableList.of(
        HostKeys.HOST_NAME,
        AtsHostKeys.HOST_GROUP,
        HostKeys.CONNECTIVITY,
        HostKeys.DEVICE_COUNT,
        AtsHostKeys.WIFI_SSID);
  }

  @Override
  public ImmutableList<HostKeyDescriptor> hostGroupByRow() {
    return ImmutableList.of(AtsHostKeys.HOST_GROUP, AtsHostKeys.WIFI_SSID);
  }

  @Override
  public ImmutableList<HostKeyDescriptor> hostGroupByCandidates() {
    return ImmutableList.of(
        AtsHostKeys.HOST_GROUP,
        HostKeys.HOST_NAME,
        HostKeys.CONNECTIVITY,
        HostKeys.DEVICE_COUNT,
        AtsHostKeys.WIFI_SSID);
  }

  @Override
  public ImmutableList<HostKeyDescriptor> hostDefaultColumns() {
    // The ATS legacy host list's columns in its order, with the summary page's device utilization
    // in place of its device counts, then the other host search defaults. Its test harness and
    // update state (constants) and its test harness version have no column.
    return ImmutableList.of(
        HostKeys.HOST_NAME,
        AtsHostKeys.HOST_GROUP,
        HostKeys.CONNECTIVITY,
        AtsHostKeys.RUN_TARGETS,
        AtsHostKeys.POOLS,
        AtsHostKeys.LAB,
        HostKeys.DEVICE_COUNT,
        AtsHostKeys.DEVICE_UTILIZATION,
        HostKeys.HOST_OS,
        AtsHostKeys.WIFI_SSID);
  }

  @Override
  public ImmutableList<HostKeyDescriptor> hostRecommendedColumns() {
    return ImmutableList.of(
        HostKeys.HOST_NAME,
        HostKeys.CONNECTIVITY,
        HostKeys.DEVICE_COUNT,
        HostKeys.HOST_OS,
        AtsHostKeys.WIFI_SSID,
        HostKeys.LAB_SERVER_VERSION,
        HostKeys.HOST_IP);
  }

  @Override
  public KeyPriority keyPriority() {
    return FleetKeyPriority.INSTANCE;
  }

  @Override
  public boolean landingEnabled() {
    // A single local ATS controller is small enough to browse directly, so no landing page.
    return false;
  }

  @Override
  public ImmutableList<FleetTryCategory> hostTryCategories() {
    return ImmutableList.of(
        ScenarioCuration.tryCategory("a value", "error", "fusion"),
        ScenarioCuration.tryCategory("a key", "lab location"),
        ScenarioCuration.tryCategory("a condition", "lab location is mtv"));
  }

  @Override
  public ImmutableList<FleetTryCategory> deviceTryCategories() {
    return ImmutableList.of(
        ScenarioCuration.tryCategory("a value", "Pixel", "IDLE"),
        ScenarioCuration.tryCategory("a key", "Status", "Model"),
        ScenarioCuration.tryCategory("a condition", "Status is IDLE", "Model is Pixel 8"));
  }
}
