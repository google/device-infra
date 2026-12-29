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

package com.google.devtools.mobileharness.fe.v6.service.shared.providers;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.Futures.immediateVoidFuture;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Lists;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceLocatorConfigPair;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.DeleteGlobalConfigRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.GetDeviceConfigsRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.GetGlobalConfigRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.GetLabConfigRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.UpdateDeviceConfigsRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.UpdateGlobalConfigRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.UpdateLabConfigRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.UpdateLabConfigsRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.UpdateLabConfigsResponse;
import com.google.devtools.mobileharness.api.deviceconfig.proto.GlobalConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.service.deviceconfig.rpc.stub.DeviceConfigStub;
import com.google.protobuf.FieldMask;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.inject.Inject;

/** Unified implementation of {@link ConfigurationProvider}. */
public class ConfigurationProviderImpl implements ConfigurationProvider {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private final DeviceConfigStub deviceConfigStub;
  private final ListeningExecutorService executor;
  private final ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  private final boolean useClientRpcAuthority;

  @Inject
  ConfigurationProviderImpl(
      DeviceConfigStub deviceConfigStub,
      ListeningExecutorService executor,
      ConfigServiceCapabilityFactory configServiceCapabilityFactory,
      Environment environment) {
    // TODO: Use different stubs for different universes when we support multi-universe
    // in 1P FE.
    this.deviceConfigStub = deviceConfigStub;
    this.executor = executor;
    this.configServiceCapabilityFactory = configServiceCapabilityFactory;
    this.useClientRpcAuthority = environment.isGoogleInternal();
  }

  @Override
  public ListenableFuture<ConfigResult<DeviceConfig>> getDeviceConfig(
      String deviceId, UniverseScope universe) {
    if (!configServiceCapabilityFactory.create(universe).isConfigServiceAvailable()) {
      return immediateFuture(ConfigResult.unavailable());
    }

    GetDeviceConfigsRequest request =
        GetDeviceConfigsRequest.newBuilder()
            .addDeviceLocator(DeviceLocator.newBuilder().setDeviceUuid(deviceId))
            .build();
    return Futures.transform(
        deviceConfigStub.getDeviceConfigsAsync(request, false),
        response -> ConfigResult.available(response.getDeviceConfigList().stream().findFirst()),
        executor);
  }

  @Override
  public ListenableFuture<List<DeviceConfig>> getDeviceConfigs(
      List<String> deviceIds, UniverseScope universe) {
    if (!configServiceCapabilityFactory.create(universe).isConfigServiceAvailable()) {
      return immediateFuture(ImmutableList.of());
    }

    GetDeviceConfigsRequest.Builder requestBuilder = GetDeviceConfigsRequest.newBuilder();
    for (String deviceId : deviceIds) {
      requestBuilder.addDeviceLocator(DeviceLocator.newBuilder().setDeviceUuid(deviceId));
    }

    return Futures.transform(
        deviceConfigStub.getDeviceConfigsAsync(requestBuilder.build(), false),
        response -> response.getDeviceConfigList(),
        executor);
  }

  @Override
  public ListenableFuture<ConfigResult<LabConfig>> getLabConfig(
      String hostName, UniverseScope universe) {
    if (!configServiceCapabilityFactory.create(universe).isConfigServiceAvailable()) {
      return immediateFuture(ConfigResult.unavailable());
    }
    GetLabConfigRequest request = GetLabConfigRequest.newBuilder().setLabHost(hostName).build();
    return Futures.transform(
        deviceConfigStub.getLabConfigAsync(request, false),
        response ->
            ConfigResult.available(
                response.hasLabConfig() ? Optional.of(response.getLabConfig()) : Optional.empty()),
        executor);
  }

  @Override
  public ListenableFuture<ConfigResult<GlobalConfig>> getGlobalConfig(UniverseScope universe) {
    if (!configServiceCapabilityFactory.create(universe).isConfigServiceAvailable()) {
      return immediateFuture(ConfigResult.unavailable());
    }
    return Futures.transform(
        deviceConfigStub.getGlobalConfigAsync(GetGlobalConfigRequest.getDefaultInstance(), false),
        response ->
            ConfigResult.available(
                response.hasGlobalConfig()
                    ? Optional.of(response.getGlobalConfig())
                    : Optional.empty()),
        executor);
  }

  private static final String CLIENT = "mobileharness-fe";
  static final int MAX_UPDATE_BATCH_SIZE = 100;

  @Override
  public ListenableFuture<Void> updateDeviceConfig(
      String deviceId, DeviceConfig deviceConfig, UniverseScope universe) {
    if (!configServiceCapabilityFactory.create(universe).isConfigServiceAvailable()) {
      return immediateVoidFuture();
    }
    UpdateDeviceConfigsRequest request =
        UpdateDeviceConfigsRequest.newBuilder()
            .addDeviceLocatorConfig(
                DeviceLocatorConfigPair.newBuilder()
                    .setDeviceLocator(DeviceLocator.newBuilder().setDeviceUuid(deviceId))
                    .setDeviceConfig(deviceConfig))
            .setClient(CLIENT)
            .build();
    return Futures.transform(
        deviceConfigStub.updateDeviceConfigsAsync(request, useClientRpcAuthority),
        response -> {
          // The server only adds a map entry when the update for that device FAILED, so the
          // presence of the key (not the message content) is the failure signal. Checking
          // containsKey() also correctly treats an empty error message as a failure.
          if (response.getErrorMessageMap().containsKey(deviceId)) {
            String errorMessage = response.getErrorMessageMap().get(deviceId);
            logger.atWarning().log(
                "Device config service returned error for %s: %s", deviceId, errorMessage);
            // TODO: Throw a typed exception (e.g. DeviceConfigUpdateException carrying
            // deviceId + errorMessage) instead of a generic IllegalStateException, so callers can
            // catch this specific failure and surface the server-provided error detail rather than
            // a generic message. Apply the same pattern to updateLabConfig(), which has the same
            // latent error_message handling gap.
            throw new IllegalStateException(
                String.format("Failed to update config of device %s: %s", deviceId, errorMessage));
          }
          return null;
        },
        executor);
  }

  @Override
  public ListenableFuture<Map<String, String>> updateDeviceConfigs(
      Map<String, DeviceConfig> deviceConfigs, UniverseScope universe) {
    if (deviceConfigs.isEmpty()
        || !configServiceCapabilityFactory.create(universe).isConfigServiceAvailable()) {
      return immediateFuture(ImmutableMap.of());
    }
    List<List<Map.Entry<String, DeviceConfig>>> chunks =
        Lists.partition(ImmutableList.copyOf(deviceConfigs.entrySet()), MAX_UPDATE_BATCH_SIZE);
    ListenableFuture<ImmutableMap<String, String>> result = immediateFuture(ImmutableMap.of());
    for (List<Map.Entry<String, DeviceConfig>> chunk : chunks) {
      result =
          Futures.transformAsync(
              result,
              accumulatedErrors ->
                  Futures.transform(
                      updateDeviceConfigsChunk(chunk),
                      chunkErrors ->
                          ImmutableMap.<String, String>builder()
                              .putAll(accumulatedErrors)
                              .putAll(chunkErrors)
                              .buildKeepingLast(),
                      directExecutor()),
              executor);
    }
    return Futures.transform(result, map -> map, directExecutor());
  }

  private ListenableFuture<Map<String, String>> updateDeviceConfigsChunk(
      List<Map.Entry<String, DeviceConfig>> chunk) {
    UpdateDeviceConfigsRequest.Builder requestBuilder =
        UpdateDeviceConfigsRequest.newBuilder().setClient(CLIENT);
    for (Map.Entry<String, DeviceConfig> entry : chunk) {
      requestBuilder.addDeviceLocatorConfig(
          DeviceLocatorConfigPair.newBuilder()
              .setDeviceLocator(DeviceLocator.newBuilder().setDeviceUuid(entry.getKey()))
              .setDeviceConfig(entry.getValue()));
    }
    return FluentFuture.from(
            deviceConfigStub.updateDeviceConfigsAsync(
                requestBuilder.build(), useClientRpcAuthority))
        .transform(response -> response.getErrorMessageMap(), executor)
        .catching(
            Throwable.class,
            t -> {
              logger.atWarning().withCause(t).log(
                  "Failed to update device config chunk of %d devices", chunk.size());
              String message =
                  t.getMessage() != null && !t.getMessage().isEmpty()
                      ? t.getMessage()
                      : "Failed to update device configuration.";
              return chunk.stream()
                  .collect(
                      toImmutableMap(
                          Map.Entry::getKey, entry -> message, (first, second) -> first));
            },
            executor);
  }

  @Override
  public ListenableFuture<Void> updateLabConfig(
      String hostName, LabConfig labConfig, UniverseScope universe) {
    if (!configServiceCapabilityFactory.create(universe).isConfigServiceAvailable()) {
      return immediateVoidFuture();
    }
    UpdateLabConfigRequest request =
        UpdateLabConfigRequest.newBuilder().setLabConfig(labConfig).setClient(CLIENT).build();
    return Futures.transform(
        deviceConfigStub.updateLabConfigAsync(request, useClientRpcAuthority),
        response -> null,
        executor);
  }

  @Override
  public ListenableFuture<Map<String, String>> updateLabConfigs(
      Map<String, LabConfig> labConfigs, FieldMask updateMask, UniverseScope universe) {
    if (labConfigs.isEmpty()
        || !configServiceCapabilityFactory.create(universe).isConfigServiceAvailable()) {
      return immediateFuture(ImmutableMap.of());
    }
    List<List<Map.Entry<String, LabConfig>>> chunks =
        Lists.partition(ImmutableList.copyOf(labConfigs.entrySet()), MAX_UPDATE_BATCH_SIZE);
    ListenableFuture<ImmutableMap<String, String>> result = immediateFuture(ImmutableMap.of());
    for (List<Map.Entry<String, LabConfig>> chunk : chunks) {
      result =
          Futures.transformAsync(
              result,
              accumulatedErrors ->
                  Futures.transform(
                      updateLabConfigsChunk(chunk, updateMask),
                      chunkErrors ->
                          ImmutableMap.<String, String>builder()
                              .putAll(accumulatedErrors)
                              .putAll(chunkErrors)
                              .buildKeepingLast(),
                      directExecutor()),
              executor);
    }
    return Futures.transform(result, map -> map, directExecutor());
  }

  private ListenableFuture<Map<String, String>> updateLabConfigsChunk(
      List<Map.Entry<String, LabConfig>> chunk, FieldMask updateMask) {
    UpdateLabConfigsRequest.Builder requestBuilder =
        UpdateLabConfigsRequest.newBuilder().setClient(CLIENT);
    if (updateMask.getPathsCount() > 0) {
      requestBuilder.setUpdateMask(updateMask);
    }
    for (Map.Entry<String, LabConfig> entry : chunk) {
      requestBuilder.addLabConfig(entry.getValue().toBuilder().setHostName(entry.getKey()));
    }
    return FluentFuture.from(
            deviceConfigStub.updateLabConfigsAsync(requestBuilder.build(), useClientRpcAuthority))
        .transform(UpdateLabConfigsResponse::getErrorMessageMap, executor)
        .catching(
            Exception.class,
            e -> {
              logger.atWarning().withCause(e).log(
                  "Failed to update lab config chunk of %d hosts", chunk.size());
              String message =
                  e.getMessage() != null && !e.getMessage().isEmpty()
                      ? e.getMessage()
                      : "Failed to update lab configuration.";
              ImmutableMap.Builder<String, String> errors =
                  ImmutableMap.builderWithExpectedSize(chunk.size());
              for (Map.Entry<String, LabConfig> entry : chunk) {
                errors.put(entry.getKey(), message);
              }
              return errors.buildKeepingLast();
            },
            executor);
  }

  @Override
  public ListenableFuture<Void> updateGlobalConfig(
      GlobalConfig globalConfig, UniverseScope universe) {
    if (!configServiceCapabilityFactory.create(universe).isConfigServiceAvailable()) {
      return immediateVoidFuture();
    }
    UpdateGlobalConfigRequest request =
        UpdateGlobalConfigRequest.newBuilder()
            .setGlobalConfig(globalConfig)
            .setClient(CLIENT)
            .build();
    return Futures.transform(
        deviceConfigStub.updateGlobalConfigAsync(request, useClientRpcAuthority),
        response -> null,
        executor);
  }

  @Override
  public ListenableFuture<Void> deleteGlobalConfig(UniverseScope universe) {
    if (!configServiceCapabilityFactory.create(universe).isConfigServiceAvailable()) {
      return immediateVoidFuture();
    }
    return Futures.transform(
        deviceConfigStub.deleteGlobalConfigAsync(
            DeleteGlobalConfigRequest.getDefaultInstance(), useClientRpcAuthority),
        response -> null,
        executor);
  }
}
