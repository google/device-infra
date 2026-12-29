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

package com.google.devtools.mobileharness.fe.v6.service.config.handlers;

import static com.google.common.base.Strings.nullToEmpty;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;

import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigUtil;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigBlockedGroups;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigConverter;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigPusherHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapability;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigUtil;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigBlockedReason;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigEditAccess;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigPusherScope;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfigOrigin;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfigUiStatus;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostWifiSummary;
import com.google.devtools.mobileharness.fe.v6.service.shared.DeviceDataLoader;
import com.google.devtools.mobileharness.fe.v6.service.shared.DeviceDataLoader.DeviceData;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.IamPermissionChecker;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import java.util.Optional;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Handler for the GetDeviceConfig RPC. */
@Singleton
public final class GetDeviceConfigHandler {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private final DeviceDataLoader deviceDataLoader;
  private final ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  private final ConfigPusherHelper configPusherHelper;
  private final BatchDeviceConfigPolicy batchDeviceConfigPolicy;
  private final IamPermissionChecker iamPermissionChecker;
  private final Environment environment;
  private final ListeningExecutorService executor;

  private record HostWifiCandidate(WifiConfig wifi, boolean overridesDevice) {}

  @Inject
  GetDeviceConfigHandler(
      DeviceDataLoader deviceDataLoader,
      ConfigServiceCapabilityFactory configServiceCapabilityFactory,
      ConfigPusherHelper configPusherHelper,
      BatchDeviceConfigPolicy batchDeviceConfigPolicy,
      IamPermissionChecker iamPermissionChecker,
      Environment environment,
      ListeningExecutorService executor) {
    this.deviceDataLoader = deviceDataLoader;
    this.configServiceCapabilityFactory = configServiceCapabilityFactory;
    this.configPusherHelper = configPusherHelper;
    this.batchDeviceConfigPolicy = batchDeviceConfigPolicy;
    this.iamPermissionChecker = iamPermissionChecker;
    this.environment = environment;
    this.executor = executor;
  }

  /**
   * Retrieves the configuration for a specific device.
   *
   * @param request The request containing the device ID and host name.
   * @param universe The scope of the universe.
   * @param username The authenticated caller username, when available.
   * @return A future of GetDeviceConfigResponse containing the configuration.
   */
  public ListenableFuture<GetDeviceConfigResponse> getDeviceConfig(
      GetDeviceConfigRequest request, UniverseScope universe, Optional<String> username) {
    logger.atInfo().log("Getting device config for %s", request.getId());
    ConfigServiceCapability configServiceCapability =
        configServiceCapabilityFactory.create(universe);
    try {
      configServiceCapability.checkConfigServiceAvailability();
    } catch (UnsupportedOperationException e) {
      return immediateFailedFuture(e);
    }

    ListenableFuture<DeviceData> deviceDataFuture =
        deviceDataLoader.loadDeviceData(request.getId(), request.getHostName(), universe);

    return Futures.transformAsync(
        deviceDataFuture,
        deviceData -> {
          if (!environment.isGoogleInternal()) {
            BasicDeviceConfig basicConfig = deviceData.effectiveDeviceConfig().getBasicConfig();
            return immediateFuture(
                buildBaseResponse(
                        configServiceCapability,
                        deviceData,
                        basicConfig,
                        ConfigConverter.hasStoredPassword(basicConfig))
                    .build());
          }
          return buildInternalResponse(
              request.getId(), configServiceCapability, deviceData, universe, username);
        },
        executor);
  }

  private ListenableFuture<GetDeviceConfigResponse> buildInternalResponse(
      String deviceId,
      ConfigServiceCapability configServiceCapability,
      DeviceData deviceData,
      UniverseScope universe,
      Optional<String> username) {
    String hostName = deviceData.deviceInfo().getDeviceLocator().getLabLocator().getHostName();
    Optional<LabConfig> rawLabConfig = deviceData.rawLabConfig();
    boolean hasHostDefaultConfig =
        rawLabConfig.map(LabConfig::hasDefaultDeviceConfig).orElse(false);
    DeviceConfigOrigin origin = resolveOrigin(deviceData, hasHostDefaultConfig);
    BasicDeviceConfig displayBasicConfig =
        origin == DeviceConfigOrigin.DEVICE_CONFIG_ORIGIN_FOLLOWS_HOST_DEFAULT
            ? rawLabConfig.get().getDefaultDeviceConfig()
            : deviceData.effectiveDeviceConfig().getBasicConfig();
    Optional<HostWifiCandidate> hostWifi = resolveHostWifi(rawLabConfig);

    boolean displayUsesHostPermission =
        origin == DeviceConfigOrigin.DEVICE_CONFIG_ORIGIN_HOST_SHARED
            || origin == DeviceConfigOrigin.DEVICE_CONFIG_ORIGIN_FOLLOWS_HOST_DEFAULT;
    boolean displayHasPassword = ConfigConverter.hasStoredPassword(displayBasicConfig);
    boolean hostWifiHasPassword = hostWifi.map(w -> !w.wifi().getPsk().isEmpty()).orElse(false);
    boolean hasUsername = username.isPresent() && !username.get().isEmpty();
    boolean validDeviceId = BatchDeviceConfigUtil.isValidDeviceUuid(deviceId);

    boolean needDevicePermission =
        deviceData.isConfigSupported()
            && !deviceData.isHostManaged()
            && validDeviceId
            && hasUsername;
    boolean needHostPermission =
        deviceData.isConfigSupported()
            && hasUsername
            && !hostName.isEmpty()
            && ((displayUsesHostPermission && displayHasPassword) || hostWifiHasPassword);

    ListenableFuture<Boolean> canConfigDeviceFuture =
        needDevicePermission
            ? checkDevicePermission(deviceId, deviceData, universe)
            : immediateFuture(false);
    ListenableFuture<Boolean> canConfigHostFuture =
        needHostPermission
            ? checkHostPermission(hostName, rawLabConfig, universe)
            : immediateFuture(false);

    return Futures.whenAllSucceed(canConfigDeviceFuture, canConfigHostFuture)
        .call(
            () -> {
              boolean canConfigDevice = Futures.getDone(canConfigDeviceFuture);
              boolean canConfigHost = Futures.getDone(canConfigHostFuture);
              boolean includePasswords =
                  displayHasPassword
                      && (displayUsesHostPermission ? canConfigHost : canConfigDevice);
              ConfigPusherScope scope =
                  deviceData.isConfigSupported()
                      ? rawLabConfig
                          .map(configPusherHelper::getConfigPusherScope)
                          .orElse(ConfigPusherScope.CONFIG_PUSHER_SCOPE_NONE)
                      : ConfigPusherScope.CONFIG_PUSHER_SCOPE_UNSPECIFIED;
              String sourceUrl =
                  hasConfigPusherSource(scope) && !hostName.isEmpty()
                      ? nullToEmpty(configPusherHelper.getConfigSourceUrl(hostName))
                      : "";
              GetDeviceConfigResponse.Builder builder =
                  buildBaseResponse(
                          configServiceCapability, deviceData, displayBasicConfig, includePasswords)
                      .setEditAccess(
                          buildEditAccess(deviceData, hostName, validDeviceId, canConfigDevice))
                      .setOrigin(origin)
                      .setHostConfigPusherScope(scope)
                      .setHostConfigSourceUrl(sourceUrl)
                      .setGeneratedSourcePath(
                          deviceData
                              .rawIndividualConfig()
                              .map(configPusherHelper::getGeneratedSourcePath)
                              .orElse(""))
                      .addAllCuratedDimensions(batchDeviceConfigPolicy.getCuratedDimensions())
                      .addAllBlockedDimensionNames(
                          batchDeviceConfigPolicy.getSortedBlockedDimensionNames())
                      .setHasHostDefaultConfig(hasHostDefaultConfig)
                      .setUserName(username.orElse(""))
                      .setHasVolatileId(ConfigUtil.isUuidVolatile(deviceData.deviceInfo()));
              hostWifi.ifPresent(candidate ->
                  builder.setHostDefaultWifi(toHostWifiSummary(candidate, canConfigHost)));
              return builder.build();
            },
            executor);
  }

  private ListenableFuture<Boolean> checkDevicePermission(
      String deviceId, DeviceData deviceData, UniverseScope universe) {
    return Futures.catching(
        iamPermissionChecker.canConfigDevice(
            deviceId, deviceData.effectiveDeviceConfig(), universe),
        Exception.class,
        e -> {
          logger.atWarning().withCause(e).log(
              "Failed to check config permission for device %s; treating as read-only", deviceId);
          return false;
        },
        executor);
  }

  private ListenableFuture<Boolean> checkHostPermission(
      String hostName, Optional<LabConfig> labConfig, UniverseScope universe) {
    return Futures.catching(
        iamPermissionChecker.canConfigHost(hostName, labConfig, universe),
        Exception.class,
        e -> {
          logger.atWarning().withCause(e).log(
              "Failed to check config permission for host %s; omitting stored passwords", hostName);
          return false;
        },
        executor);
  }

  private static DeviceConfigOrigin resolveOrigin(
      DeviceData deviceData, boolean hasHostDefaultConfig) {
    if (!deviceData.isConfigSupported()) {
      return DeviceConfigOrigin.DEVICE_CONFIG_ORIGIN_UNSPECIFIED;
    }
    if (deviceData.isHostManaged()) {
      return DeviceConfigOrigin.DEVICE_CONFIG_ORIGIN_HOST_SHARED;
    }
    if (deviceData.rawIndividualConfig().isPresent()) {
      return DeviceConfigOrigin.DEVICE_CONFIG_ORIGIN_STORED;
    }
    return hasHostDefaultConfig
        ? DeviceConfigOrigin.DEVICE_CONFIG_ORIGIN_FOLLOWS_HOST_DEFAULT
        : DeviceConfigOrigin.DEVICE_CONFIG_ORIGIN_NOT_STORED;
  }

  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  private static Optional<HostWifiCandidate> resolveHostWifi(Optional<LabConfig> rawLabConfig) {
    if (rawLabConfig.isEmpty()) {
      return Optional.empty();
    }
    LabConfig labConfig = rawLabConfig.get();
    if (!labConfig.getWifiConfig().getSsid().isEmpty()) {
      return Optional.of(
          new HostWifiCandidate(labConfig.getWifiConfig(), /* overridesDevice= */ true));
    }
    BasicDeviceConfig defaultConfig = labConfig.getDefaultDeviceConfig();
    if (defaultConfig.hasDefaultWifi() && !defaultConfig.getDefaultWifi().getSsid().isEmpty()) {
      return Optional.of(
          new HostWifiCandidate(defaultConfig.getDefaultWifi(), /* overridesDevice= */ false));
    }
    return Optional.empty();
  }

  private static HostWifiSummary toHostWifiSummary(
      HostWifiCandidate candidate, boolean includePassword) {
    WifiConfig wifi = candidate.wifi();
    boolean hasPsk = !wifi.getPsk().isEmpty();
    HostWifiSummary.Builder builder =
        HostWifiSummary.newBuilder()
            .setSsid(wifi.getSsid())
            .setScanSsid(wifi.getScanSsid())
            .setHasPsk(hasPsk)
            .setOverridesDevice(candidate.overridesDevice());
    if (includePassword && hasPsk) {
      builder.setPsk(wifi.getPsk());
    }
    return builder.build();
  }

  private static ConfigEditAccess buildEditAccess(
      DeviceData deviceData, String hostName, boolean validDeviceId, boolean canConfigDevice) {
    if (!deviceData.isConfigSupported()) {
      return ConfigEditAccess.newBuilder()
          .setEditable(false)
          .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_LOAD_FAILED)
          .build();
    }
    if (deviceData.isHostManaged()) {
      return ConfigEditAccess.newBuilder()
          .setEditable(false)
          .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG)
          .setManagingHostName(hostName)
          .build();
    }
    if (!validDeviceId) {
      return ConfigEditAccess.newBuilder()
          .setEditable(false)
          .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_UNSUPPORTED_DEVICE_ID)
          .build();
    }
    if (canConfigDevice) {
      return ConfigEditAccess.newBuilder().setEditable(true).build();
    }
    return ConfigEditAccess.newBuilder()
        .setEditable(false)
        .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_NO_PERMISSION)
        .addAllContacts(
            ConfigBlockedGroups.normalizeContacts(
                deviceData.effectiveDeviceConfig().getBasicConfig().getOwnerList()))
        .build();
  }

  private static boolean hasConfigPusherSource(ConfigPusherScope scope) {
    return scope != ConfigPusherScope.CONFIG_PUSHER_SCOPE_UNSPECIFIED
        && scope != ConfigPusherScope.CONFIG_PUSHER_SCOPE_NONE
        && scope != ConfigPusherScope.UNRECOGNIZED;
  }

  private static GetDeviceConfigResponse.Builder buildBaseResponse(
      ConfigServiceCapability configServiceCapability,
      DeviceData deviceData,
      BasicDeviceConfig basicConfig,
      boolean includePasswords) {
    DeviceConfig feDeviceConfig = ConfigConverter.toFeDeviceConfig(basicConfig, includePasswords);
    DeviceConfigUiStatus uiStatus = configServiceCapability.calculateDeviceUiStatus();

    return GetDeviceConfigResponse.newBuilder()
        .setDeviceConfig(feDeviceConfig)
        .setIsHostManaged(deviceData.isHostManaged())
        .setHostName(deviceData.deviceInfo().getDeviceLocator().getLabLocator().getHostName())
        .setUiStatus(uiStatus);
  }
}
