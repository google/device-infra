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

import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.LabFilter;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.LabFilter.LabMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.LabFilter.LabMatchCondition.LabHostNameMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.StringMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceList;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQuery;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQuery.Mask.DeviceInfoMask;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQuery.Mask.LabInfoMask;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigBlockedGroups;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigConverter;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigPusherHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapability;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigUtil;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigBlockedReason;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigEditAccess;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigPusherScope;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostConfigUiStatus;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostDeviceCountInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostDeviceCountNotShown;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostDeviceCountShown;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.IamPermissionChecker;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigResult;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.protobuf.FieldMask;
import java.util.Optional;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Handler for the GetHostConfig RPC. */
@Singleton
public final class GetHostConfigHandler {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final FieldMask LAB_INFO_MASK =
      FieldMask.newBuilder().addPaths("lab_locator.host_name").build();
  private static final FieldMask DEVICE_INFO_MASK =
      FieldMask.newBuilder()
          .addPaths("device_locator.id")
          .addPaths("device_feature.composite_dimension.supported_dimension")
          .build();
  private static final DeviceInfoMask.DimensionsMask UUID_VOLATILE_MASK =
      DeviceInfoMask.DimensionsMask.newBuilder()
          .addDimensionNames(ConfigUtil.UUID_VOLATILE_DIMENSION)
          .build();
  private static final HostDeviceCountInfo DEVICE_COUNT_NOT_SHOWN =
      HostDeviceCountInfo.newBuilder()
          .setNotShown(HostDeviceCountNotShown.getDefaultInstance())
          .build();

  private final ConfigurationProvider configurationProvider;
  private final LabInfoProvider labInfoProvider;
  private final ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  private final ConfigPusherHelper configPusherHelper;
  private final BatchDeviceConfigPolicy batchDeviceConfigPolicy;
  private final IamPermissionChecker iamPermissionChecker;
  private final Environment environment;
  private final ListeningExecutorService executor;

  @Inject
  GetHostConfigHandler(
      ConfigurationProvider configurationProvider,
      LabInfoProvider labInfoProvider,
      ConfigServiceCapabilityFactory configServiceCapabilityFactory,
      ConfigPusherHelper configPusherHelper,
      BatchDeviceConfigPolicy batchDeviceConfigPolicy,
      IamPermissionChecker iamPermissionChecker,
      Environment environment,
      ListeningExecutorService executor) {
    this.configurationProvider = configurationProvider;
    this.labInfoProvider = labInfoProvider;
    this.configServiceCapabilityFactory = configServiceCapabilityFactory;
    this.configPusherHelper = configPusherHelper;
    this.batchDeviceConfigPolicy = batchDeviceConfigPolicy;
    this.iamPermissionChecker = iamPermissionChecker;
    this.environment = environment;
    this.executor = executor;
  }

  public ListenableFuture<GetHostConfigResponse> getHostConfig(
      GetHostConfigRequest request, UniverseScope universe, Optional<String> username) {
    logger.atInfo().log("Getting host config for %s", request.getHostName());
    ConfigServiceCapability configServiceCapability =
        configServiceCapabilityFactory.create(universe);
    try {
      configServiceCapability.checkConfigServiceAvailability();
    } catch (UnsupportedOperationException e) {
      return immediateFailedFuture(e);
    }

    String hostName = request.getHostName();
    ListenableFuture<ConfigResult<LabConfig>> labConfigFuture =
        configurationProvider.getLabConfig(hostName, universe);
    if (!environment.isGoogleInternal()) {
      return Futures.transform(
          labConfigFuture,
          labConfigResult -> buildExternalResponse(configServiceCapability, labConfigResult),
          executor);
    }

    ListenableFuture<HostDeviceCountInfo> deviceCountFuture =
        loadDeviceCountInfo(hostName, universe);
    return Futures.transformAsync(
        labConfigFuture,
        labConfigResult ->
            buildInternalResponse(
                hostName,
                configServiceCapability,
                labConfigResult,
                deviceCountFuture,
                universe,
                username),
        executor);
  }

  private GetHostConfigResponse buildExternalResponse(
      ConfigServiceCapability configServiceCapability, ConfigResult<LabConfig> labConfigResult) {
    HostConfigUiStatus baseUiStatus = configServiceCapability.calculateHostUiStatus();
    if (labConfigResult.config().isEmpty()) {
      return GetHostConfigResponse.newBuilder().setUiStatus(baseUiStatus).build();
    }
    LabConfig labConfig = labConfigResult.config().get();
    return GetHostConfigResponse.newBuilder()
        .setHostConfig(
            ConfigConverter.toFeHostConfig(labConfig, ConfigConverter.hasStoredPassword(labConfig)))
        .setUiStatus(configPusherHelper.decorateUiStatus(baseUiStatus, labConfig))
        .build();
  }

  private ListenableFuture<GetHostConfigResponse> buildInternalResponse(
      String hostName,
      ConfigServiceCapability configServiceCapability,
      ConfigResult<LabConfig> labConfigResult,
      ListenableFuture<HostDeviceCountInfo> deviceCountFuture,
      UniverseScope universe,
      Optional<String> username) {
    boolean available = labConfigResult.isAvailable();
    Optional<LabConfig> labConfigOpt = labConfigResult.config();
    boolean hasUsername = username.isPresent() && !username.get().isEmpty();
    ListenableFuture<Boolean> canConfigHostFuture =
        available && hasUsername && !hostName.isEmpty()
            ? checkHostPermission(hostName, labConfigOpt, universe)
            : immediateFuture(false);

    return Futures.whenAllSucceed(canConfigHostFuture, deviceCountFuture)
        .call(
            () -> {
              boolean canConfigHost = Futures.getDone(canConfigHostFuture);
              HostConfigUiStatus baseUiStatus = configServiceCapability.calculateHostUiStatus();
              ConfigPusherScope scope =
                  available
                      ? labConfigOpt
                          .map(configPusherHelper::getConfigPusherScope)
                          .orElse(ConfigPusherScope.CONFIG_PUSHER_SCOPE_NONE)
                      : ConfigPusherScope.CONFIG_PUSHER_SCOPE_UNSPECIFIED;
              String sourceUrl =
                  hasConfigPusherSource(scope) && !hostName.isEmpty()
                      ? nullToEmpty(configPusherHelper.getConfigSourceUrl(hostName))
                      : "";
              GetHostConfigResponse.Builder builder =
                  GetHostConfigResponse.newBuilder()
                      .setUiStatus(
                          labConfigOpt
                              .map(c -> configPusherHelper.decorateUiStatus(baseUiStatus, c))
                              .orElse(baseUiStatus))
                      .setEditAccess(buildEditAccess(available, labConfigOpt, canConfigHost))
                      .setConfigPusherScope(scope)
                      .setConfigSourceUrl(sourceUrl)
                      .setDeviceCountInfo(Futures.getDone(deviceCountFuture))
                      .addAllCuratedDimensions(batchDeviceConfigPolicy.getCuratedDimensions())
                      .addAllBlockedDimensionNames(
                          batchDeviceConfigPolicy.getSortedBlockedDimensionNames())
                      .addAllBlockedPropertyKeys(
                          batchDeviceConfigPolicy.getSortedBlockedHostPropertyKeys())
                      .setUserName(username.orElse(""));
              labConfigOpt.ifPresent(labConfig ->
                  builder.setHostConfig(
                      ConfigConverter.toFeHostConfig(
                          labConfig,
                          canConfigHost && ConfigConverter.hasStoredPassword(labConfig))));
              return builder.build();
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
              "Failed to check config permission for host %s; treating as read-only", hostName);
          return false;
        },
        executor);
  }

  private ListenableFuture<HostDeviceCountInfo> loadDeviceCountInfo(
      String hostName, UniverseScope universe) {
    if (hostName.isEmpty()) {
      return immediateFuture(DEVICE_COUNT_NOT_SHOWN);
    }
    GetLabInfoRequest request =
        GetLabInfoRequest.newBuilder()
            .setLabQuery(
                LabQuery.newBuilder()
                    .setFilter(
                        LabQuery.Filter.newBuilder()
                            .setLabFilter(
                                LabFilter.newBuilder()
                                    .addLabMatchCondition(
                                        LabMatchCondition.newBuilder()
                                            .setLabHostNameMatchCondition(
                                                LabHostNameMatchCondition.newBuilder()
                                                    .setCondition(
                                                        StringMatchCondition.newBuilder()
                                                            .setInclude(
                                                                StringMatchCondition.Include
                                                                    .newBuilder()
                                                                    .addExpected(hostName)))))))
                    .setLabViewRequest(LabQuery.LabViewRequest.getDefaultInstance())
                    .setMask(
                        LabQuery.Mask.newBuilder()
                            .setLabInfoMask(LabInfoMask.newBuilder().setFieldMask(LAB_INFO_MASK))
                            .setDeviceInfoMask(
                                DeviceInfoMask.newBuilder()
                                    .setFieldMask(DEVICE_INFO_MASK)
                                    .setSupportedDimensionsMask(UUID_VOLATILE_MASK))))
            .build();
    return FluentFuture.from(labInfoProvider.getLabInfoAsync(request, universe))
        .transform(GetHostConfigHandler::toDeviceCountInfo, executor)
        .catching(
            Exception.class,
            e -> {
              logger.atWarning().withCause(e).log(
                  "Failed to load device counts for host %s", hostName);
              return DEVICE_COUNT_NOT_SHOWN;
            },
            executor);
  }

  private static HostDeviceCountInfo toDeviceCountInfo(GetLabInfoResponse response) {
    return response.getLabQueryResult().getLabView().getLabDataList().stream()
        .findFirst()
        .map(labData -> {
          DeviceList list = labData.getDeviceList();
          int deviceCount = Math.max(list.getDeviceTotalCount(), list.getDeviceInfoCount());
          int volatileCount =
              (int) list.getDeviceInfoList().stream().filter(ConfigUtil::isUuidVolatile).count();
          return HostDeviceCountInfo.newBuilder()
              .setShown(
                  HostDeviceCountShown.newBuilder()
                      .setDeviceCount(deviceCount)
                      .setVolatileIdDeviceCount(volatileCount))
              .build();
        })
        .orElse(DEVICE_COUNT_NOT_SHOWN);
  }

  private static ConfigEditAccess buildEditAccess(
      boolean available, Optional<LabConfig> labConfigOpt, boolean canConfigHost) {
    if (!available) {
      return ConfigEditAccess.newBuilder()
          .setEditable(false)
          .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_LOAD_FAILED)
          .build();
    }
    if (canConfigHost) {
      return ConfigEditAccess.newBuilder().setEditable(true).build();
    }
    ImmutableList<String> owners =
        labConfigOpt
            .map(c -> ImmutableList.copyOf(c.getDefaultDeviceConfig().getOwnerList()))
            .orElse(ImmutableList.of());
    return ConfigEditAccess.newBuilder()
        .setEditable(false)
        .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_NO_PERMISSION)
        .addAllContacts(ConfigBlockedGroups.normalizeContacts(owners))
        .build();
  }

  private static boolean hasConfigPusherSource(ConfigPusherScope scope) {
    return scope != ConfigPusherScope.CONFIG_PUSHER_SCOPE_UNSPECIFIED
        && scope != ConfigPusherScope.CONFIG_PUSHER_SCOPE_NONE
        && scope != ConfigPusherScope.UNRECOGNIZED;
  }
}
