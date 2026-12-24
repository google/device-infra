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
import static java.util.Objects.requireNonNull;
import static java.util.concurrent.TimeUnit.MINUTES;
import static java.util.concurrent.TimeUnit.NANOSECONDS;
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
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessExceptions;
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
 *
 * <p>The abstract methods that load and store configs, and {@link #onDeviceConfigUpdatedToLocal()},
 * are called with the refresh lock held, either from the polling loop in {@link #run()} or from the
 * thread that calls {@link #refreshNow()}, and never concurrently.
 */
public abstract class DeviceConfigManager implements Runnable {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final Duration CHECK_DEVICE_CONFIG_SHORT_INTERVAL = Duration.ofSeconds(2);
  private static final Duration CHECK_DEVICE_CONFIG_LONG_INTERVAL = Duration.ofSeconds(30);
  private static final Duration SHORT_INTERVAL_EFFECTIVE_DURATION = Duration.ofSeconds(30);

  /**
   * How long {@link #refreshNow()} waits for an ongoing refresh (e.g., a polling cycle) to finish.
   * Long enough for a normal refresh, which makes a few config storage calls and runs the {@link
   * ApiConfig} listeners, and bounded so that a stuck refresh doesn't block the caller forever.
   */
  private static final Duration REFRESH_LOCK_TIMEOUT = Duration.ofMinutes(2);

  /**
   * Never null in production, where the lab server and the local mode pass {@link
   * ApiConfig#getInstance()}. {@link #run()} skips the refresh and {@link #refreshNow()} fails if
   * it is null.
   */
  private final ApiConfig apiConfig;

  private final String hostName;
  private final LocalDeviceManager localDeviceManager;
  private final DeviceIdManager deviceIdManager;
  private final Sleeper sleeper;
  private final Clock clock;
  private final Duration refreshLockTimeout;

  /**
   * Serializes config refreshes, i.e., the polling loop in {@link #run()} and any concurrent {@link
   * #refreshNow()} calls.
   */
  private final ReentrantLock refreshLock = new ReentrantLock();

  // Guarded by refreshLock in run() and refreshNow().
  private boolean labConfigRefreshed;

  public DeviceConfigManager(
      LocalDeviceManager localDeviceManager,
      DeviceIdManager deviceIdManager,
      ApiConfig apiConfig,
      String hostName) {
    this(localDeviceManager, deviceIdManager, apiConfig, hostName, REFRESH_LOCK_TIMEOUT);
  }

  @VisibleForTesting
  DeviceConfigManager(
      LocalDeviceManager localDeviceManager,
      DeviceIdManager deviceIdManager,
      ApiConfig apiConfig,
      String hostName,
      Duration refreshLockTimeout) {
    this.localDeviceManager = localDeviceManager;
    this.deviceIdManager = deviceIdManager;
    this.apiConfig = apiConfig;
    this.hostName = hostName;
    this.sleeper = Sleeper.defaultSleeper();
    this.clock = Clock.systemUTC();
    this.refreshLockTimeout = refreshLockTimeout;
  }

  @Override
  public void run() {
    Instant shortIntervalEndTime = clock.instant().plus(SHORT_INTERVAL_EFFECTIVE_DURATION);
    while (!Thread.interrupted()) {
      // Skips the refresh if there is no ApiConfig, which doesn't happen in production.
      if (apiConfig != null) {
        try {
          refreshLock.lockInterruptibly();
        } catch (InterruptedException e) {
          logger.atInfo().log(
              "Config polling loop interrupted while waiting for the config refresh lock,"
                  + " stopping");
          Thread.currentThread().interrupt();
          break;
        }
        try {
          refreshConfigsOnce();
          if (Thread.currentThread().isInterrupted()) {
            break;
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
   * fails, the device configs are not refreshed. As in the polling loop, the devices are marked
   * synced even if refreshing the device configs fails.
   *
   * <p>It shares a lock with the polling loop, so the two never refresh at the same time. Note that
   * {@link ApiConfig} notifies its listeners synchronously when the lab config or device configs
   * change, so the lock is also held while those listeners run, e.g., while {@code
   * MasterSyncerForDevice} signs up the devices to the master. It waits at most 2 minutes for the
   * lock. This bounds only the wait for an ongoing refresh, not the refresh that this call runs
   * after getting the lock.
   *
   * @throws MobileHarnessException if there is no {@link ApiConfig}, if an ongoing refresh doesn't
   *     finish in time, or if loading, applying or storing the configs fails. A per-device failure
   *     that the config storage reports in a successful call (e.g., in the {@code error_message} of
   *     {@code UpdateDeviceConfigsResponse}, which {@code ConfigServiceBasedDeviceConfigManager}
   *     ignores) isn't detected yet, so storing the local configs of devices without a remote
   *     config can fail without an exception.
   * @throws InterruptedException if interrupted while waiting for the lock or refreshing, including
   *     when an {@link ApiConfig} listener catches the interrupt and only restores the interrupt
   *     flag, and when a config storage call fails because it was interrupted
   */
  public void refreshNow() throws MobileHarnessException, InterruptedException {
    MobileHarnessExceptions.check(
        apiConfig != null,
        InfraErrorId.LAB_DEVICE_CONFIG_MANAGER_REFRESH_NO_API_CONFIG,
        () -> "ApiConfig is not available, so configs cannot be refreshed");
    if (!refreshLock.tryLock(refreshLockTimeout.toNanos(), NANOSECONDS)) {
      throw new MobileHarnessException(
          InfraErrorId.LAB_DEVICE_CONFIG_MANAGER_REFRESH_LOCK_TIMEOUT,
          String.format(
              "Timed out after %s waiting for the ongoing config refresh to finish",
              refreshLockTimeout));
    }
    try {
      refreshLabConfig();
      labConfigRefreshed = true;
      throwIfInterrupted();
      refreshDeviceConfigs();
    } catch (MobileHarnessException e) {
      throwIfInterrupted(e);
      throw e;
    } finally {
      refreshLock.unlock();
    }
  }

  /**
   * Throws {@link InterruptedException} if the current thread has been interrupted.
   *
   * <p>{@link ApiConfig} listeners run synchronously during a refresh, and some of them (e.g.,
   * {@code MasterSyncerForDevice}) catch {@link InterruptedException} and only restore the
   * interrupt flag. Checking the flag right after them keeps such an interrupt an {@link
   * InterruptedException}, instead of going on with the rest of the refresh (e.g., config storage
   * calls), which would fail with a {@link MobileHarnessException} or ignore the interrupt.
   */
  private static void throwIfInterrupted() throws InterruptedException {
    if (Thread.interrupted()) {
      throw new InterruptedException("Interrupted while refreshing configs");
    }
  }

  /**
   * Converts a {@link MobileHarnessException} into an {@link InterruptedException} if the current
   * thread was interrupted (e.g., a blocking gRPC call cancelled due to interruption restores the
   * interrupt flag and fails with a {@link MobileHarnessException}).
   */
  private static void throwIfInterrupted(MobileHarnessException cause) throws InterruptedException {
    if (Thread.interrupted()) {
      InterruptedException interrupted =
          new InterruptedException("Interrupted while refreshing configs");
      interrupted.initCause(cause);
      throw interrupted;
    }
  }

  @VisibleForTesting
  void refreshConfigsOnce() {
    try {
      refreshLabConfig();
      labConfigRefreshed = true;
    } catch (MobileHarnessException e) {
      logger.atSevere().withCause(e).log("Failed to refresh lab config.");
    } catch (Throwable e) {
      logger.atSevere().withCause(e).log("FATAL ERROR");
    }

    // An ApiConfig listener may have swallowed an interrupt during the lab config refresh
    // (see throwIfInterrupted()). Stop instead of refreshing the device configs with the
    // interrupt flag set, which would make the config storage calls fail.
    if (Thread.currentThread().isInterrupted()) {
      logger.atInfo().log(
          "Config polling loop interrupted while refreshing the lab config, stopping");
      return;
    }

    try {
      refreshDeviceConfigs(/* allowTemplateCopy= */ labConfigRefreshed);
    } catch (MobileHarnessException e) {
      logger.atSevere().withCause(e).log("Failed to refresh device configs.");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    } catch (Throwable e) {
      logger.atSevere().withCause(e).log("FATAL ERROR");
    }
  }

  @VisibleForTesting
  void refreshDeviceConfigs() throws MobileHarnessException, InterruptedException {
    refreshDeviceConfigs(/* allowTemplateCopy= */ true);
  }

  private void refreshDeviceConfigs(boolean allowTemplateCopy)
      throws MobileHarnessException, InterruptedException {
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

      boolean templateLoadFailed = false;
      ImmutableMap<String, DeviceConfig> templateConfigs = ImmutableMap.of();
      if (allowTemplateCopy) {
        try {
          templateConfigs = buildTemplateDeviceConfigs(missingActiveDevices);
        } catch (MobileHarnessException e) {
          throwIfInterrupted(e);
          logger.atWarning().atMostEvery(10, MINUTES).withCause(e).log(
              "Failed to load the device config template; new devices keep the lab default config"
                  + " until a later refresh loads it.");
          templateLoadFailed = true;
        }
      }
      if (!templateConfigs.isEmpty()) {
        templateConfigs.values().forEach(config -> missingActiveDevices.remove(config.getUuid()));
        // TODO: b/513071031 - Support a create-only write option in UpdateDeviceConfigs so the
        // template does not overwrite a config saved concurrently in Lab Console between
        // GetDeviceConfigs and UpdateDeviceConfigs, or an existing row dropped as absent after a
        // per-row JDBC read/parse error in JdbcStorageClient.getDeviceConfig().
        configsToApplyLocally.putAll(storeTemplateDeviceConfigs(templateConfigs));
      }

      applyLocalDeviceConfigs(configsToApplyLocally);
      // Base-class invariant: skip storing fallback configs before lab config refreshes once or
      // when template loading fails, so subclasses with active storeDeviceConfigs() do not persist
      // lab defaults that block later template retries.
      if (allowTemplateCopy && !templateLoadFailed) {
        storeMissingDeviceConfigs(missingActiveDevices);
      }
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

  /**
   * Loads the device config template ({@code GlobalConfig.device_config_template}) that a device
   * without a config in the config storage gets a copy of. Returns empty when the storage has no
   * template (an empty template counts as none). The default implementation returns empty.
   */
  protected Optional<BasicDeviceConfig> loadDeviceConfigTemplate() throws MobileHarnessException {
    return Optional.empty();
  }

  /**
   * Stores the configs that new devices copied from the device config template and returns a map
   * from device UUID to error message for any devices whose configs failed to store. The default
   * implementation calls {@link #storeDeviceConfigs} and returns an empty map.
   */
  protected ImmutableMap<String, String> storeDeviceConfigsFromTemplate(
      List<DeviceLocatorConfigPair> deviceConfigs) throws MobileHarnessException {
    storeDeviceConfigs(deviceConfigs);
    return ImmutableMap.of();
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
      Map<String, String> missingActiveDevices) throws MobileHarnessException {
    ImmutableMap<String, String> eligibleDevices =
        missingActiveDevices.entrySet().stream()
            .filter(entry -> apiConfig.isEligibleForDeviceConfigTemplate(entry.getValue()))
            .collect(toImmutableMap(Map.Entry::getKey, Map.Entry::getValue));
    if (eligibleDevices.isEmpty()) {
      return ImmutableMap.of();
    }
    Optional<BasicDeviceConfig> deviceConfigTemplate = loadDeviceConfigTemplate();
    if (deviceConfigTemplate.isEmpty()) {
      return ImmutableMap.of();
    }

    // Map from control ID to the config of a new device copied from the device config template.
    Map<String, DeviceConfig> deviceConfigsFromTemplate = new LinkedHashMap<>();
    for (Map.Entry<String, String> device : eligibleDevices.entrySet()) {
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
   * Stores the configs that new devices copied from the device config template and returns the ones
   * that were stored successfully. Failed stores are logged and retried in the next refresh.
   */
  private ImmutableMap<String, DeviceConfig> storeTemplateDeviceConfigs(
      ImmutableMap<String, DeviceConfig> deviceConfigsFromTemplate) throws InterruptedException {
    ImmutableMap<String, String> failedDeviceErrorsByUuid;
    try {
      failedDeviceErrorsByUuid =
          storeDeviceConfigsFromTemplate(
              deviceConfigsFromTemplate.values().stream()
                  .map(DeviceConfigManager::toDeviceLocatorConfigPair)
                  .collect(toImmutableList()));
    } catch (MobileHarnessException e) {
      throwIfInterrupted(e);
      logger.atWarning().atMostEvery(10, MINUTES).withCause(e).log(
          "Failed to store the configs of new devices %s copied from the device config template;"
              + " will retry in the next refresh.",
          deviceConfigsFromTemplate.keySet());
      return ImmutableMap.of();
    }

    ImmutableMap<String, DeviceConfig> storedConfigs =
        deviceConfigsFromTemplate.entrySet().stream()
            .filter(entry -> !failedDeviceErrorsByUuid.containsKey(entry.getValue().getUuid()))
            .collect(toImmutableMap(Map.Entry::getKey, Map.Entry::getValue));
    ImmutableMap<String, String> failedDeviceErrors =
        deviceConfigsFromTemplate.entrySet().stream()
            .filter(entry -> failedDeviceErrorsByUuid.containsKey(entry.getValue().getUuid()))
            .collect(
                toImmutableMap(
                    Map.Entry::getKey,
                    entry ->
                        requireNonNull(failedDeviceErrorsByUuid.get(entry.getValue().getUuid()))));
    if (!failedDeviceErrors.isEmpty()) {
      logger.atWarning().atMostEvery(10, MINUTES).log(
          "Failed to store the configs of new devices copied from the device config template;"
              + " will retry in the next refresh: %s",
          failedDeviceErrors);
    }
    if (!storedConfigs.isEmpty()) {
      logger.atInfo().log(
          "Stored the configs of new devices %s copied from the device config template.",
          storedConfigs.keySet());
    }
    return storedConfigs;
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
    // The ApiConfig listeners that setDeviceConfigs() runs may swallow an interrupt.
    throwIfInterrupted();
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
