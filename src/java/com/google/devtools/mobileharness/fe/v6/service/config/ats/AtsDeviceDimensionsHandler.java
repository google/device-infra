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

package com.google.devtools.mobileharness.fe.v6.service.config.ats;

import static com.google.common.util.concurrent.Futures.immediateFailedFuture;

import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchDeviceConfigHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchDeviceConfigHelper.DeviceEvaluation;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigUtil;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsDeviceDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceDimensionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceDimensionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceDimensionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceDimensionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateError;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import java.util.Optional;
import javax.inject.Inject;
import javax.inject.Singleton;

/**
 * Handler for single-device ATS dimension configuration RPCs ({@code GetDeviceDimensions} and
 * {@code UpdateDeviceDimensions}).
 */
@Singleton
public final class AtsDeviceDimensionsHandler {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private final ConfigurationProvider configurationProvider;
  private final ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  private final BatchDeviceConfigPolicy policy;
  private final BatchDeviceConfigHelper batchDeviceConfigHelper;
  private final AtsConfigSupport support;
  private final ListeningExecutorService executor;

  @Inject
  AtsDeviceDimensionsHandler(
      ConfigurationProvider configurationProvider,
      ConfigServiceCapabilityFactory configServiceCapabilityFactory,
      BatchDeviceConfigPolicy policy,
      BatchDeviceConfigHelper batchDeviceConfigHelper,
      AtsConfigSupport support,
      ListeningExecutorService executor) {
    this.configurationProvider = configurationProvider;
    this.configServiceCapabilityFactory = configServiceCapabilityFactory;
    this.policy = policy;
    this.batchDeviceConfigHelper = batchDeviceConfigHelper;
    this.support = support;
    this.executor = executor;
  }

  public ListenableFuture<GetDeviceDimensionsResponse> getDeviceDimensions(
      GetDeviceDimensionsRequest request) {
    String deviceId = request.getDeviceId().trim();
    String requestedHost = request.getHostName().trim();
    logger.atInfo().log("GetDeviceDimensionsRequest: device=%s, host=%s", deviceId, requestedHost);

    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }
    if (deviceId.isEmpty()) {
      return immediateFailedFuture(
          FeServiceException.invalidArgument("device_id must not be empty."));
    }

    return Futures.transform(
        support.loadControllerDevicesSnapshot(),
        snapshot -> {
          DeviceTarget matched =
              snapshot.devices().stream()
                  .filter(target ->
                      target.getDeviceId().equals(deviceId)
                          && (requestedHost.isEmpty()
                              || target.getHostName().equals(requestedHost)))
                  .findFirst()
                  .orElseThrow(() ->
                      FeServiceException.notFound(
                          requestedHost.isEmpty()
                              ? String.format("Device not found: %s", deviceId)
                              : String.format(
                                  "Device not found: %s on host %s", deviceId, requestedHost)));

          DeviceConfig deviceConfig =
              snapshot.configByDeviceId().getOrDefault(deviceId, DeviceConfig.getDefaultInstance());
          return GetDeviceDimensionsResponse.newBuilder()
              .setDeviceId(matched.getDeviceId())
              .setHostName(matched.getHostName())
              .addAllDimensions(
                  AtsConfigSupport.extractDeviceDimensions(deviceConfig.getBasicConfig()))
              .addAllCuratedDimensions(policy.getCuratedDimensions())
              .addAllCandidateKeys(
                  AtsConfigSupport.countCandidateKeys(snapshot.configByDeviceId().values(), policy))
              .addAllSystemDimensionNames(AtsConfigSupport.getBlockedSystemDimensionNames(policy))
              .setDeviceCount(snapshot.devices().size())
              .build();
        },
        executor);
  }

  public ListenableFuture<UpdateDeviceDimensionsResponse> updateDeviceDimensions(
      UpdateDeviceDimensionsRequest request) {
    String deviceId = request.getDeviceId().trim();
    String requestedHost = request.getHostName().trim();
    logger.atInfo().log(
        "UpdateDeviceDimensionsRequest: device=%s, host=%s, %d dimensions",
        deviceId, requestedHost, request.getDimensionsCount());

    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }
    if (deviceId.isEmpty()) {
      return immediateFailedFuture(
          FeServiceException.invalidArgument("device_id must not be empty."));
    }
    if (!BatchDeviceConfigUtil.isValidDeviceUuid(deviceId)) {
      return immediateFailedFuture(
          FeServiceException.invalidArgument("Invalid device ID: " + deviceId));
    }

    ImmutableList<AtsDeviceDimension> validatedDimensions;
    try {
      validatedDimensions =
          AtsConfigSupport.normalizeAndValidateDeviceDimensions(
              request.getDimensionsList(), policy);
    } catch (FeServiceException e) {
      return immediateFailedFuture(e);
    }

    DeviceTarget target =
        DeviceTarget.newBuilder().setDeviceId(deviceId).setHostName(requestedHost).build();

    return FluentFuture.from(
            batchDeviceConfigHelper.evaluateDevices(ImmutableList.of(target), Optional.empty()))
        .transformAsync(
            evaluations -> {
              if (evaluations.isEmpty()) {
                return immediateFailedFuture(
                    FeServiceException.notFound(String.format("Device not found: %s", deviceId)));
              }
              DeviceEvaluation evaluation = evaluations.get(0);
              if (!evaluation.writable()) {
                return immediateFailedFuture(toFeServiceException(evaluation));
              }

              DeviceConfig existingConfig =
                  evaluation
                      .rawIndividualConfig()
                      .orElseGet(() -> DeviceConfig.newBuilder().setUuid(deviceId).build());
              DeviceCompositeDimension updatedComposite =
                  AtsConfigSupport.buildCompositeDimensionPreservingSubdevices(
                      existingConfig.getBasicConfig().getCompositeDimension(), validatedDimensions);
              DeviceConfig updatedConfig =
                  existingConfig.toBuilder()
                      .setUuid(deviceId)
                      .setBasicConfig(
                          existingConfig.getBasicConfig().toBuilder()
                              .setCompositeDimension(updatedComposite))
                      .build();

              return Futures.whenAllSucceed(
                      configurationProvider.updateDeviceConfig(
                          deviceId, updatedConfig, UniverseScope.SELF))
                  .call(
                      () ->
                          UpdateDeviceDimensionsResponse.newBuilder()
                              .addAllDimensions(validatedDimensions)
                              .build(),
                      executor);
            },
            executor);
  }

  private Optional<FeServiceException> checkAvailability() {
    try {
      configServiceCapabilityFactory.create(UniverseScope.SELF).checkConfigServiceAvailability();
      return Optional.empty();
    } catch (UnsupportedOperationException e) {
      return Optional.of(FeServiceException.failedPrecondition(e.getMessage()));
    }
  }

  private static FeServiceException toFeServiceException(DeviceEvaluation evaluation) {
    String reason = evaluation.readOnlyReason();
    if (reason.equals(BatchDeviceConfigHelper.REASON_DEVICE_NOT_FOUND)) {
      return FeServiceException.notFound(reason);
    }
    if (evaluation.errorCode() == UpdateError.Code.PERMISSION_DENIED) {
      return FeServiceException.permissionDenied(reason);
    }
    if (evaluation.errorCode() == UpdateError.Code.VALIDATION_ERROR) {
      return FeServiceException.failedPrecondition(reason);
    }
    return FeServiceException.internal(reason);
  }
}
