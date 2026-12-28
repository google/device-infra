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

import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;

import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigConverter;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostDefaultDeviceConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostDefaultDeviceConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.IamPermissionChecker;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import java.util.Optional;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Handler for the GetHostDefaultDeviceConfig RPC. */
@Singleton
public final class GetHostDefaultDeviceConfigHandler {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private final ConfigurationProvider configurationProvider;
  private final ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  private final IamPermissionChecker iamPermissionChecker;
  private final Environment environment;
  private final ListeningExecutorService executor;

  @Inject
  GetHostDefaultDeviceConfigHandler(
      ConfigurationProvider configurationProvider,
      ConfigServiceCapabilityFactory configServiceCapabilityFactory,
      IamPermissionChecker iamPermissionChecker,
      Environment environment,
      ListeningExecutorService executor) {
    this.configurationProvider = configurationProvider;
    this.configServiceCapabilityFactory = configServiceCapabilityFactory;
    this.iamPermissionChecker = iamPermissionChecker;
    this.environment = environment;
    this.executor = executor;
  }

  public ListenableFuture<GetHostDefaultDeviceConfigResponse> getHostDefaultDeviceConfig(
      GetHostDefaultDeviceConfigRequest request,
      UniverseScope universe,
      Optional<String> username) {
    logger.atInfo().log("Getting host default device config for %s", request.getHostName());
    try {
      configServiceCapabilityFactory.create(universe).checkConfigServiceAvailability();
    } catch (UnsupportedOperationException e) {
      return immediateFailedFuture(e);
    }

    return Futures.transformAsync(
        configurationProvider.getLabConfig(request.getHostName(), universe),
        labConfigResult -> {
          if (!labConfigResult.isAvailable() || labConfigResult.config().isEmpty()) {
            return immediateFuture(GetHostDefaultDeviceConfigResponse.getDefaultInstance());
          }
          LabConfig labConfig = labConfigResult.config().get();
          if (!labConfig.hasDefaultDeviceConfig()) {
            return immediateFuture(
                GetHostDefaultDeviceConfigResponse.newBuilder()
                    .setDeviceConfig(DeviceConfig.getDefaultInstance())
                    .build());
          }
          return Futures.transform(
              shouldIncludePasswords(request.getHostName(), labConfig, universe, username),
              includePasswords ->
                  GetHostDefaultDeviceConfigResponse.newBuilder()
                      .setDeviceConfig(
                          ConfigConverter.toFeDeviceConfig(
                              labConfig.getDefaultDeviceConfig(), includePasswords))
                      .build(),
              executor);
        },
        executor);
  }

  private ListenableFuture<Boolean> shouldIncludePasswords(
      String hostName, LabConfig labConfig, UniverseScope universe, Optional<String> username) {
    if (!ConfigConverter.hasStoredPassword(labConfig.getDefaultDeviceConfig())) {
      return immediateFuture(false);
    }
    if (!environment.isGoogleInternal()) {
      return immediateFuture(true);
    }
    if (username.isEmpty() || hostName.isEmpty()) {
      return immediateFuture(false);
    }
    return Futures.catching(
        iamPermissionChecker.canConfigHost(hostName, universe),
        Exception.class,
        e -> {
          logger.atWarning().withCause(e).log(
              "Failed to check config permission for host %s; omitting stored passwords", hostName);
          return false;
        },
        executor);
  }
}
