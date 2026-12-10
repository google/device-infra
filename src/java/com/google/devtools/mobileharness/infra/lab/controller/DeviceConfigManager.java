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

package com.google.devtools.mobileharness.infra.lab.controller;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.joining;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceLocatorConfigPair;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.controller.device.DeviceIdManager;
import com.google.devtools.mobileharness.infra.controller.device.LocalDeviceManager;
import com.google.devtools.mobileharness.infra.controller.device.config.ApiConfig;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.wireless.qa.mobileharness.shared.api.device.Device;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The lab/device config manager which loads configs from config server and change local configs.
 */
public abstract class DeviceConfigManager implements Runnable {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final Duration CHECK_DEVICE_CONFIG_SHORT_INTERVAL = Duration.ofSeconds(2);
  private static final Duration CHECK_DEVICE_CONFIG_LONG_INTERVAL = Duration.ofSeconds(30);
  private static final Duration SHORT_INTERVAL_EFFECTIVE_DURATION = Duration.ofSeconds(30);

  private final ApiConfig apiConfig;
  private final String hostName;
  private final LocalDeviceManager localDeviceManager;
  private final DeviceIdManager deviceIdManager;
  private final Sleeper sleeper;
  private final Clock clock;

  public DeviceConfigManager(
      LocalDeviceManager localDeviceManager,
      DeviceIdManager deviceIdManager,
      ApiConfig apiConfig,
      String hostName) {
    this.localDeviceManager = localDeviceManager;
    this.deviceIdManager = deviceIdManager;
    this.apiConfig = apiConfig;
    this.hostName = hostName;
    this.sleeper = Sleeper.defaultSleeper();
    this.clock = Clock.systemUTC();
  }

  @Override
  public void run() {
    Instant shortIntervalEndTime = clock.instant().plus(SHORT_INTERVAL_EFFECTIVE_DURATION);
    while (!Thread.interrupted()) {
      // Only refresh configs when ApiConfigV5 is enabled.
      if (apiConfig != null) {
        try {
          refreshLabConfig();
        } catch (MobileHarnessException e) {
          logger.atSevere().withCause(e).log("Failed to refresh lab config.");
        } catch (Throwable e) {
          logger.atSevere().withCause(e).log("FATAL ERROR");
        }

        try {
          refreshDeviceConfigs();
        } catch (MobileHarnessException e) {
          logger.atSevere().withCause(e).log("Failed to refresh device configs.");
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        } catch (Throwable e) {
          logger.atSevere().withCause(e).log("FATAL ERROR");
        }
      }

      try {
        sleeper.sleep(
            clock.instant().isAfter(shortIntervalEndTime)
                ? CHECK_DEVICE_CONFIG_LONG_INTERVAL
                : CHECK_DEVICE_CONFIG_SHORT_INTERVAL);
      } catch (InterruptedException e) {
        logger.atSevere().log("Interrupted: %s", e.getMessage());
        Thread.currentThread().interrupt();
      }
    }
  }

  @VisibleForTesting
  void refreshDeviceConfigs() throws MobileHarnessException, InterruptedException {
    logger.atFine().log("Start to load device configs from config service.");
    ImmutableSet<String> activeDeviceUuids = collectActiveDeviceUuids();
    ImmutableMap<String, String> deviceUuidToControlId =
        buildDeviceUuidToControlIdMap(activeDeviceUuids);
    if (deviceUuidToControlId.isEmpty()) {
      return;
    }

    try {
      ImmutableMap<String, DeviceConfig> remoteConfigsByUuid =
          loadRemoteDeviceConfigs(deviceUuidToControlId.keySet());

      // Map from control ID to device config to apply locally.
      Map<String, DeviceConfig> configsToApplyLocally = new HashMap<>();
      // Map from UUID to control ID for active devices without a remote config.
      Map<String, String> missingActiveDevices = new LinkedHashMap<>();
      for (Map.Entry<String, String> device : deviceUuidToControlId.entrySet()) {
        String deviceUuid = device.getKey();
        String deviceControlId = device.getValue();
        DeviceConfig remoteDeviceConfig = remoteConfigsByUuid.get(deviceUuid);
        if (remoteDeviceConfig != null) {
          configsToApplyLocally.put(deviceControlId, remoteDeviceConfig);
        } else if (activeDeviceUuids.contains(deviceUuid)) {
          missingActiveDevices.put(deviceUuid, deviceControlId);
        }
      }

      ImmutableMap<String, DeviceConfig> templateConfigs =
          buildTemplateDeviceConfigs(missingActiveDevices);
      if (!templateConfigs.isEmpty()) {
        templateConfigs.values().forEach(config -> missingActiveDevices.remove(config.getUuid()));
        if (storeTemplateDeviceConfigs(templateConfigs)) {
          configsToApplyLocally.putAll(templateConfigs);
        }
      }

      applyLocalDeviceConfigs(configsToApplyLocally);
      storeMissingDeviceConfigs(missingActiveDevices);
    } finally {
      for (String deviceControlId : deviceUuidToControlId.values()) {
        apiConfig.setDeviceConfigSynced(deviceControlId);
      }
    }
  }

  /**
   * Updates local config with remote if remote config exists. Otherwise, update remote with local.
   *
   * <p>If the remote config contains testbed UUIDs, this function will retrieve the device configs
   * for these UUIDs and use {@link #storeLabConfig} to update the testbed content from the device
   * configs.
   *
   * @throws MobileHarnessException if RPC call to device config service fails or file operations
   *     failed while updating remote testbed directory
   */
  @VisibleForTesting
  void refreshLabConfig() throws MobileHarnessException {
    Optional<LabConfig> remoteLabConfig = loadLabConfig(hostName);
    LabConfig localLabConfig = apiConfig.getLabConfigToStore();
    // If lab config exists in device config server, update local ApiConfig with it;
    // If not, use local ApiConfig to update to device config server
    if (remoteLabConfig.isEmpty()) {
      storeLabConfig(localLabConfig);
      return;
    }
    logger.atFine().log("Update local lab config to %s.", remoteLabConfig);
    apiConfig.setLabConfig(remoteLabConfig.get());

    addHostGroupToLabDimensions(remoteLabConfig.get());
  }

  /** Loads the lab config from the config storage, like config service, local file, etc. */
  protected abstract Optional<LabConfig> loadLabConfig(String hostName)
      throws MobileHarnessException;

  /** Stores the lab config to the config storage, like config service, local file, etc. */
  protected abstract void storeLabConfig(LabConfig labConfig) throws MobileHarnessException;

  /** Loads the device configs from the config storage, like config service, local file, etc. */
  protected abstract List<DeviceConfig> loadDeviceConfigs(List<DeviceLocator> deviceLocators)
      throws MobileHarnessException;

  /** Stores the device configs to the config storage, like config service, local file, etc. */
  protected abstract void storeDeviceConfigs(List<DeviceLocatorConfigPair> deviceConfigs)
      throws MobileHarnessException;

  /** Do extra work after device config is updated to local. */
  protected abstract void onDeviceConfigUpdatedToLocal()
      throws MobileHarnessException, InterruptedException;

  /**
   * Loads the device config template ({@code GlobalConfig.device_config_template}) that a device
   * without a config in the config storage gets a copy of. Returns empty when the storage has no
   * template (an empty template counts as none) or if loading it fails. The default implementation
   * returns empty.
   */
  protected Optional<BasicDeviceConfig> loadDeviceConfigTemplate() {
    return Optional.empty();
  }

  /**
   * Stores the configs that new devices copied from the device config template. The default
   * implementation calls {@link #storeDeviceConfigs}.
   */
  protected void storeDeviceConfigsFromTemplate(List<DeviceLocatorConfigPair> deviceConfigs)
      throws MobileHarnessException {
    storeDeviceConfigs(deviceConfigs);
  }

  private ImmutableSet<String> collectActiveDeviceUuids() throws InterruptedException {
    ImmutableSet<String> activeDeviceUuids =
        localDeviceManager.getAllDeviceStatus(/* realtimeDispatch= */ false).keySet().stream()
            .map(Device::getDeviceUuid)
            .collect(toImmutableSet());
    logger.atFine().log("There are %s devices in device id map", activeDeviceUuids.size());
    return activeDeviceUuids;
  }

  private ImmutableMap<String, String> buildDeviceUuidToControlIdMap(
      ImmutableSet<String> activeDeviceUuids) {
    // Map from UUID to Control ID for all local devices with UUID.
    Map<String, String> deviceUuidToControlId = new LinkedHashMap<>();
    deviceIdManager.getUuidToDeviceIdMap().entrySet().stream()
        .filter(entry -> activeDeviceUuids.contains(entry.getKey()))
        .forEach(entry -> deviceUuidToControlId.put(entry.getKey(), entry.getValue().controlId()));
    apiConfig.getTestbedUuidList().stream()
        .filter(uuid -> !deviceUuidToControlId.containsKey(uuid))
        .forEach(uuid -> deviceUuidToControlId.put(uuid, uuid));
    logger.atFine().log(
        "Try to load %d devices config after filtering", deviceUuidToControlId.size());
    return ImmutableMap.copyOf(deviceUuidToControlId);
  }

  private ImmutableMap<String, DeviceConfig> loadRemoteDeviceConfigs(Set<String> deviceUuids)
      throws MobileHarnessException {
    ImmutableList<DeviceLocator> deviceLocators =
        deviceUuids.stream()
            .map(
                uuid -> DeviceLocator.newBuilder().setDeviceUuid(uuid).setLabHost(hostName).build())
            .collect(toImmutableList());
    List<DeviceConfig> deviceConfigs = loadDeviceConfigs(deviceLocators);
    // Map from UUID to device config. If one device with UUID doesn't have config in device
    // config server, it will not be in this map.
    return deviceConfigs.stream().collect(toImmutableMap(DeviceConfig::getUuid, identity()));
  }

  private ImmutableMap<String, DeviceConfig> buildTemplateDeviceConfigs(
      Map<String, String> missingActiveDevices) {
    if (missingActiveDevices.isEmpty()) {
      return ImmutableMap.of();
    }
    Optional<BasicDeviceConfig> deviceConfigTemplate = loadDeviceConfigTemplate();
    if (deviceConfigTemplate.isEmpty()) {
      return ImmutableMap.of();
    }

    // Map from control ID to the config of a new device copied from the device config template.
    Map<String, DeviceConfig> deviceConfigsFromTemplate = new LinkedHashMap<>();
    for (Map.Entry<String, String> device : missingActiveDevices.entrySet()) {
      String deviceUuid = device.getKey();
      String deviceControlId = device.getValue();
      apiConfig
          .getNewDeviceConfigFromTemplate(deviceControlId, deviceConfigTemplate.get())
          .ifPresent(config ->
              deviceConfigsFromTemplate.put(
                  deviceControlId, config.toBuilder().setUuid(deviceUuid).build()));
    }
    return ImmutableMap.copyOf(deviceConfigsFromTemplate);
  }

  /**
   * Stores the configs that new devices copied from the device config template. A failed store is
   * logged and retried in the next refresh.
   */
  private boolean storeTemplateDeviceConfigs(
      ImmutableMap<String, DeviceConfig> deviceConfigsFromTemplate) {
    try {
      storeDeviceConfigsFromTemplate(
          deviceConfigsFromTemplate.values().stream()
              .map(DeviceConfigManager::toDeviceLocatorConfigPair)
              .collect(toImmutableList()));
    } catch (MobileHarnessException e) {
      logger.atWarning().withCause(e).log(
          "Failed to store the configs of new devices %s copied from the device config template;"
              + " will retry in the next refresh.",
          deviceConfigsFromTemplate.keySet());
      return false;
    }
    logger.atInfo().log(
        "Stored the configs of new devices %s copied from the device config template.",
        deviceConfigsFromTemplate.keySet());
    return true;
  }

  private void applyLocalDeviceConfigs(Map<String, DeviceConfig> configsToApplyLocally)
      throws MobileHarnessException, InterruptedException {
    if (configsToApplyLocally.isEmpty()) {
      return;
    }
    logger.atInfo().log(
        "Update local device configs: %s.",
        configsToApplyLocally.entrySet().stream()
            .map(entry -> String.format("%s: %s", entry.getKey(), entry.getValue()))
            .collect(joining(", ")));
    apiConfig.setDeviceConfigs(configsToApplyLocally);
    onDeviceConfigUpdatedToLocal();
  }

  private void storeMissingDeviceConfigs(Map<String, String> missingActiveDevices)
      throws MobileHarnessException {
    if (missingActiveDevices.isEmpty()) {
      return;
    }
    ImmutableList.Builder<DeviceLocatorConfigPair> configsToStoreBuilder = ImmutableList.builder();
    for (Map.Entry<String, String> device : missingActiveDevices.entrySet()) {
      String deviceUuid = device.getKey();
      String deviceControlId = device.getValue();
      Optional<DeviceConfig> localDeviceConfig = apiConfig.getDeviceConfigToStore(deviceControlId);
      if (localDeviceConfig.isPresent()) {
        configsToStoreBuilder.add(
            toDeviceLocatorConfigPair(
                localDeviceConfig.get().toBuilder().setUuid(deviceUuid).build()));
      }
    }
    ImmutableList<DeviceLocatorConfigPair> configsToStore = configsToStoreBuilder.build();
    if (!configsToStore.isEmpty()) {
      storeDeviceConfigs(configsToStore);
    }
  }

  private static DeviceLocatorConfigPair toDeviceLocatorConfigPair(DeviceConfig deviceConfig) {
    return DeviceLocatorConfigPair.newBuilder()
        .setDeviceLocator(DeviceLocator.newBuilder().setDeviceUuid(deviceConfig.getUuid()))
        .setDeviceConfig(deviceConfig)
        .build();
  }

  private void addHostGroupToLabDimensions(LabConfig labConfig) {
    logger.atFine().log("Update host_group to lab dimensions.");
    labConfig.getHostProperties().getHostPropertyList().stream()
        .filter(property -> property.getKey().equals("host_group"))
        .forEach(property ->
            LabDimensionManager.getInstance()
                .getSupportedLocalDimensions()
                .add(property.getKey(), property.getValue()));
  }
}
