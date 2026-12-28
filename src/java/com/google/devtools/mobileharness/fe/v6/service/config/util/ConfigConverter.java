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

import static com.google.common.collect.ImmutableList.toImmutableList;

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.DetectorSpecs;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.DetectorSpecs.ManekiDetectorSpecs;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.OverSshDevice;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.common.PermissionInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfigMode;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceDiscoverySettings;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostConfig;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostPermissions;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostProperty;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ManekiSpec;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.StabilitySettings;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.WifiConfig;
import com.google.protobuf.Int32Value;
import java.util.List;

/** Utility for converting between internal and FE configuration protos. */
public final class ConfigConverter {

  private ConfigConverter() {}

  /** Returns whether {@code basicConfig} stores a non-empty Wi-Fi password. */
  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  public static boolean hasStoredPassword(BasicDeviceConfig basicConfig) {
    return basicConfig.hasDefaultWifi() && !basicConfig.getDefaultWifi().getPsk().isEmpty();
  }

  /** Returns whether {@code labConfig} stores a non-empty default Wi-Fi or SSH password. */
  public static boolean hasStoredPassword(LabConfig labConfig) {
    return hasStoredPassword(labConfig.getDefaultDeviceConfig())
        || labConfig.getOverSshList().stream().anyMatch(d -> !d.getPassword().isEmpty());
  }

  /** Converts internal {@link BasicDeviceConfig} to FE {@link DeviceConfig}. */
  public static DeviceConfig toFeDeviceConfig(BasicDeviceConfig basicConfig) {
    return toFeDeviceConfig(basicConfig, /* includePasswords= */ true);
  }

  /**
   * Converts internal {@link BasicDeviceConfig} to FE {@link DeviceConfig}, omitting the stored
   * Wi-Fi password when {@code includePasswords} is false while keeping {@code has_psk}.
   */
  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  public static DeviceConfig toFeDeviceConfig(
      BasicDeviceConfig basicConfig, boolean includePasswords) {
    DeviceConfig.Builder builder = DeviceConfig.newBuilder();

    // Permissions
    builder.setPermissions(
        PermissionInfo.newBuilder()
            .addAllOwners(basicConfig.getOwnerList())
            .addAllExecutors(basicConfig.getExecutorList())
            .build());

    // Wifi
    if (basicConfig.hasDefaultWifi()) {
      com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig internalWifi =
          basicConfig.getDefaultWifi();
      WifiConfig.Builder wifiBuilder =
          WifiConfig.newBuilder()
              .setSsid(internalWifi.getSsid())
              .setScanSsid(internalWifi.getScanSsid())
              .setType(internalWifi.getSsid().isEmpty() ? "none" : "custom")
              .setHasPsk(!internalWifi.getPsk().isEmpty());
      if (includePasswords) {
        wifiBuilder.setPsk(internalWifi.getPsk());
      }
      builder.setWifi(wifiBuilder.build());
    }

    // Dimensions
    if (basicConfig.hasCompositeDimension()) {
      builder.setDimensions(
          DeviceConfig.Dimensions.newBuilder()
              .addAllSupported(
                  basicConfig.getCompositeDimension().getSupportedDimensionList().stream()
                      .map(d ->
                          com.google.devtools.mobileharness.fe.v6.service.proto.common
                              .DeviceDimension.newBuilder()
                              .setName(d.getName())
                              .setValue(d.getValue())
                              .build())
                      .collect(toImmutableList()))
              .addAllRequired(
                  basicConfig.getCompositeDimension().getRequiredDimensionList().stream()
                      .map(d ->
                          com.google.devtools.mobileharness.fe.v6.service.proto.common
                              .DeviceDimension.newBuilder()
                              .setName(d.getName())
                              .setValue(d.getValue())
                              .build())
                      .collect(toImmutableList()))
              .build());
    }

    // Stability Settings
    StabilitySettings.Builder settingsBuilder = StabilitySettings.newBuilder();
    if (basicConfig.hasMaxConsecutiveTest()) {
      settingsBuilder.setMaxConsecutiveTest(basicConfig.getMaxConsecutiveTest().getValue());
    }
    if (basicConfig.hasMaxConsecutiveFail()) {
      settingsBuilder.setMaxConsecutiveFail(basicConfig.getMaxConsecutiveFail().getValue());
    }
    return builder.setSettings(settingsBuilder.build()).build();
  }

  /** Converts FE {@link DeviceConfig} to internal {@link BasicDeviceConfig}. */
  public static BasicDeviceConfig toBasicDeviceConfig(DeviceConfig feConfig) {
    BasicDeviceConfig.Builder builder = BasicDeviceConfig.newBuilder();

    // Permissions
    if (feConfig.hasPermissions()) {
      builder
          .addAllOwner(feConfig.getPermissions().getOwnersList())
          .addAllExecutor(feConfig.getPermissions().getExecutorsList());
    }

    // Wifi
    if (feConfig.hasWifi()) {
      builder.setDefaultWifi(
          com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig.newBuilder()
              .setSsid(feConfig.getWifi().getSsid())
              .setPsk(feConfig.getWifi().getPsk())
              .setScanSsid(feConfig.getWifi().getScanSsid())
              .build());
    }

    // Dimensions
    if (feConfig.hasDimensions()) {
      DeviceCompositeDimension dimension =
          DeviceCompositeDimension.newBuilder()
              .addAllSupportedDimension(
                  feConfig.getDimensions().getSupportedList().stream()
                      .map(d ->
                          DeviceDimension.newBuilder()
                              .setName(d.getName())
                              .setValue(d.getValue())
                              .build())
                      .collect(toImmutableList()))
              .addAllRequiredDimension(
                  feConfig.getDimensions().getRequiredList().stream()
                      .map(d ->
                          DeviceDimension.newBuilder()
                              .setName(d.getName())
                              .setValue(d.getValue())
                              .build())
                      .collect(toImmutableList()))
              .build();
      builder.setCompositeDimension(dimension);
    }

    // Stability Settings
    if (feConfig.hasSettings()) {
      StabilitySettings settings = feConfig.getSettings();
      if (settings.hasMaxConsecutiveTest()) {
        builder.setMaxConsecutiveTest(Int32Value.of(settings.getMaxConsecutiveTest()));
      }
      if (settings.hasMaxConsecutiveFail()) {
        builder.setMaxConsecutiveFail(Int32Value.of(settings.getMaxConsecutiveFail()));
      }
    }

    return builder.build();
  }

  /** Converts internal {@link LabConfig} to FE {@link HostConfig}. */
  public static HostConfig toFeHostConfig(LabConfig labConfig) {
    return toFeHostConfig(labConfig, /* includePasswords= */ true);
  }

  /**
   * Converts internal {@link LabConfig} to FE {@link HostConfig}, omitting stored Wi-Fi and SSH
   * passwords when {@code includePasswords} is false while keeping {@code has_psk} and {@code
   * has_password}.
   */
  public static HostConfig toFeHostConfig(LabConfig labConfig, boolean includePasswords) {
    HostConfig.Builder builder = HostConfig.newBuilder();

    // Permissions
    builder.setPermissions(
        HostPermissions.newBuilder()
            .addAllHostAdmins(labConfig.getDefaultDeviceConfig().getOwnerList())
            .build());

    // Device Config Mode
    DeviceConfigMode mode =
        labConfig.getHostProperties().getHostPropertyList().stream()
                .anyMatch(
                    p -> p.getKey().equals("device_config_mode") && p.getValue().equals("host"))
            ? DeviceConfigMode.SHARED
            : DeviceConfigMode.PER_DEVICE;
    builder.setDeviceConfigMode(mode);

    // Device Config
    if (labConfig.hasDefaultDeviceConfig()) {
      builder.setDeviceConfig(
          toFeDeviceConfig(labConfig.getDefaultDeviceConfig(), includePasswords));
    }

    // Host Properties
    builder.addAllHostProperties(
        labConfig.getHostProperties().getHostPropertyList().stream()
            .filter(p -> !p.getKey().equals("device_config_mode"))
            .map(p -> HostProperty.newBuilder().setKey(p.getKey()).setValue(p.getValue()).build())
            .collect(toImmutableList()));

    // Device Discovery
    DeviceDiscoverySettings.Builder discoveryBuilder =
        DeviceDiscoverySettings.newBuilder()
            .addAllMonitoredDeviceUuids(labConfig.getMonitoredDeviceUuidList())
            .addAllTestbedUuids(labConfig.getTestbedUuidList())
            .addAllMiscDeviceUuids(labConfig.getMiscDeviceUuidList())
            .addAllOverTcpIps(labConfig.getOverTcpIpList())
            .addAllOverSshDevices(
                labConfig.getOverSshList().stream()
                    .map(d -> toFeOverSshDevice(d, includePasswords))
                    .collect(toImmutableList()));
    if (labConfig.hasDetectorSpecs()) {
      discoveryBuilder.addAllManekiSpecs(toFeManekiSpecs(labConfig.getDetectorSpecs()));
    }
    return builder.setDeviceDiscovery(discoveryBuilder.build()).build();
  }

  private static DeviceDiscoverySettings.OverSshDevice toFeOverSshDevice(
      OverSshDevice d, boolean includePasswords) {
    DeviceDiscoverySettings.OverSshDevice.Builder sshBuilder =
        DeviceDiscoverySettings.OverSshDevice.newBuilder()
            .setIpAddress(d.getIpAddress())
            .setUsername(d.getUsername())
            .setSshDeviceType(d.getSshDeviceType())
            .setHasPassword(!d.getPassword().isEmpty());
    if (includePasswords) {
      sshBuilder.setPassword(d.getPassword());
    }
    if (d.hasPort()) {
      sshBuilder.setPort(d.getPort());
    }
    return sshBuilder.build();
  }

  private static ImmutableList<ManekiSpec> toFeManekiSpecs(DetectorSpecs detectorSpecs) {
    ImmutableList.Builder<ManekiSpec> feSpecs = ImmutableList.builder();
    if (detectorSpecs.hasManekiDetectorSpecs()) {
      ManekiDetectorSpecs maneki = detectorSpecs.getManekiDetectorSpecs();
      maneki
          .getManekiAndroidDeviceDiscoverySpecList()
          .forEach(s ->
              feSpecs.add(
                  ManekiSpec.newBuilder()
                      .setType("android")
                      .setMacAddress(s.getMacAddress())
                      .build()));
      maneki
          .getManekiRokuDeviceDiscoverySpecList()
          .forEach(s ->
              feSpecs.add(
                  ManekiSpec.newBuilder()
                      .setType("roku")
                      .setMacAddress(s.getMacAddress())
                      .build()));
      maneki
          .getManekiRdkDeviceDiscoverySpecList()
          .forEach(s ->
              feSpecs.add(
                  ManekiSpec.newBuilder().setType("rdk").setMacAddress(s.getMacAddress()).build()));
      maneki
          .getManekiRaspberryPiDeviceDiscoverySpecList()
          .forEach(s ->
              feSpecs.add(
                  ManekiSpec.newBuilder()
                      .setType("raspberry_pi")
                      .setMacAddress(s.getMacAddress())
                      .build()));
      maneki
          .getManekiPs4DeviceDiscoverySpecList()
          .forEach(s ->
              feSpecs.add(
                  ManekiSpec.newBuilder()
                      .setType("ps4")
                      .setMacAddress(s.getWinMacAddress())
                      .build()));
      maneki
          .getManekiPs5DeviceDiscoverySpecList()
          .forEach(s ->
              feSpecs.add(
                  ManekiSpec.newBuilder()
                      .setType("ps5")
                      .setMacAddress(s.getWinMacAddress())
                      .build()));
      maneki
          .getManekiGenericDeviceDiscoverySpecList()
          .forEach(s ->
              feSpecs.add(
                  ManekiSpec.newBuilder()
                      .setType("generic")
                      .setMacAddress(s.getMacAddress())
                      .build()));
      maneki
          .getManekiXboxDeviceDiscoverySpecList()
          .forEach(s ->
              feSpecs.add(
                  ManekiSpec.newBuilder()
                      .setType("xbox")
                      .setMacAddress(s.getMacAddress())
                      .build()));
    }
    return feSpecs.build();
  }

  public static DetectorSpecs toInternalDetectorSpecs(List<ManekiSpec> feSpecs) {
    return toInternalDetectorSpecs(DetectorSpecs.getDefaultInstance(), feSpecs);
  }

  /**
   * Converts FE {@link ManekiSpec} entries into {@link DetectorSpecs}, starting from {@code
   * existing} so detector fields not represented by {@link ManekiSpec} are preserved.
   */
  public static DetectorSpecs toInternalDetectorSpecs(
      DetectorSpecs existing, List<ManekiSpec> feSpecs) {
    ManekiDetectorSpecs.Builder manekiBuilder =
        existing.getManekiDetectorSpecs().toBuilder()
            .clearManekiAndroidDeviceDiscoverySpec()
            .clearManekiRokuDeviceDiscoverySpec()
            .clearManekiRdkDeviceDiscoverySpec()
            .clearManekiRaspberryPiDeviceDiscoverySpec()
            .clearManekiPs4DeviceDiscoverySpec()
            .clearManekiPs5DeviceDiscoverySpec()
            .clearManekiGenericDeviceDiscoverySpec()
            .clearManekiXboxDeviceDiscoverySpec();
    for (ManekiSpec spec : feSpecs) {
      switch (spec.getType()) {
        case "android" ->
            manekiBuilder.addManekiAndroidDeviceDiscoverySpec(
                DetectorSpecs.ManekiDetectorSpecs.ManekiAndroidDeviceDiscoverySpec.newBuilder()
                    .setMacAddress(spec.getMacAddress())
                    .build());
        case "roku" ->
            manekiBuilder.addManekiRokuDeviceDiscoverySpec(
                DetectorSpecs.ManekiDetectorSpecs.ManekiRokuDeviceDiscoverySpec.newBuilder()
                    .setMacAddress(spec.getMacAddress())
                    .build());
        case "rdk" ->
            manekiBuilder.addManekiRdkDeviceDiscoverySpec(
                DetectorSpecs.ManekiDetectorSpecs.ManekiRdkDeviceDiscoverySpec.newBuilder()
                    .setMacAddress(spec.getMacAddress())
                    .build());
        case "raspberry_pi" ->
            manekiBuilder.addManekiRaspberryPiDeviceDiscoverySpec(
                DetectorSpecs.ManekiDetectorSpecs.ManekiRaspberryPiDeviceDiscoverySpec.newBuilder()
                    .setMacAddress(spec.getMacAddress())
                    .build());
        case "ps4" ->
            manekiBuilder.addManekiPs4DeviceDiscoverySpec(
                DetectorSpecs.ManekiDetectorSpecs.ManekiPs4DeviceDiscoverySpec.newBuilder()
                    .setWinMacAddress(spec.getMacAddress())
                    .build());
        case "ps5" ->
            manekiBuilder.addManekiPs5DeviceDiscoverySpec(
                DetectorSpecs.ManekiDetectorSpecs.ManekiPs5DeviceDiscoverySpec.newBuilder()
                    .setWinMacAddress(spec.getMacAddress())
                    .build());
        case "generic" ->
            manekiBuilder.addManekiGenericDeviceDiscoverySpec(
                DetectorSpecs.ManekiDetectorSpecs.ManekiGenericDeviceDiscoverySpec.newBuilder()
                    .setMacAddress(spec.getMacAddress())
                    .build());
        case "xbox" ->
            manekiBuilder.addManekiXboxDeviceDiscoverySpec(
                DetectorSpecs.ManekiDetectorSpecs.ManekiXboxDeviceDiscoverySpec.newBuilder()
                    .setMacAddress(spec.getMacAddress())
                    .build());
        default -> {
          // Ignore unknown types
        }
      }
    }
    DetectorSpecs.Builder detectorBuilder = existing.toBuilder();
    ManekiDetectorSpecs manekiSpecs = manekiBuilder.build();
    if (manekiSpecs.equals(ManekiDetectorSpecs.getDefaultInstance())) {
      detectorBuilder.clearManekiDetectorSpecs();
    } else {
      detectorBuilder.setManekiDetectorSpecs(manekiSpecs);
    }
    return detectorBuilder.build();
  }
}
