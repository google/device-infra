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

import static com.google.common.base.Preconditions.checkState;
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
import java.util.concurrent.locks.ReentrantLock;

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

  /**
   * Serializes config refreshes, i.e., the polling loop in {@link #run()} and any concurrent {@link
   * #refreshNow()} calls.
   */
  private final ReentrantLock refreshLock = new ReentrantLock();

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
          refreshLock.lockInterruptibly();
        } catch (InterruptedException e) {
          logger.atSevere().log("Interrupted: %s", e.getMessage());
          Thread.currentThread().interrupt();
          break;
        }
        try {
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
        } finally {
          refreshLock.unlock();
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

  /**
   * Refreshes the lab config and the device configs from the config storage now, instead of waiting
   * for the next polling cycle of {@link #run()}.
   *
   * <p>Unlike the polling loop, failures are thrown to the caller. If refreshing the lab config
   * fails, the device configs are not refreshed.
   *
   * <p>It shares a lock with the polling loop, so the two never refresh at the same time. Note that
   * {@link ApiConfig} notifies its listeners synchronously when the lab config or device configs
   * change, so the lock is also held while those listeners run, e.g., while {@code
   * MasterSyncerForDevice} signs up the devices to the master.
   *
   * @throws IllegalStateException if there is no {@link ApiConfig}
   * @throws MobileHarnessException if loading, applying or storing the configs fails
   * @throws InterruptedException if interrupted while waiting for the lock or refreshing
   */
  public void refreshNow() throws MobileHarnessException, InterruptedException {
    checkState(apiConfig != null, "ApiConfig is not available, so configs cannot be refreshed");
    refreshLock.lockInterruptibly();
    try {
      refreshLabConfig();
      refreshDeviceConfigs();
    } finally {
      refreshLock.unlock();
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

      // Map from control ID to remote device config to apply locally.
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
   * @throws MobileHarnessException if loading, applying or storing the lab config fails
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
