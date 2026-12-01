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
import com.google.devtools.mobileharness.fe.v6.service.config.ats.AtsConfigSupport.ControllerDevicesSnapshot;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchDeviceConfigHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchDeviceConfigHelper.DeviceEvaluation;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigUtil;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfiguredDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceDimensionConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceDimensionConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceDimensionConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceDimensionConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateError;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import java.util.List;
import java.util.Optional;
import javax.inject.Inject;
import javax.inject.Singleton;

/**
 * Handler for single-device ATS dimension configuration RPCs ({@code GetDeviceDimensionConfig} and
 * {@code UpdateDeviceDimensionConfig}).
 */
@Singleton
public final class AtsDeviceDimensionConfigHandler {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private final ConfigurationProvider configurationProvider;
  private final ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  private final BatchDeviceConfigPolicy policy;
  private final BatchDeviceConfigHelper batchDeviceConfigHelper;
  private final AtsConfigSupport support;
  private final ListeningExecutorService executor;

  @Inject
  AtsDeviceDimensionConfigHandler(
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

  public ListenableFuture<GetDeviceDimensionConfigResponse> getDeviceDimensionConfig(
      GetDeviceDimensionConfigRequest request) {
    String deviceId = request.getDeviceId().trim();
    String requestedHost = request.getHostName().trim();
    logger.atInfo().log(
        "GetDeviceDimensionConfigRequest: device=%s, host=%s", deviceId, requestedHost);

    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }
    if (deviceId.isEmpty()) {
      return immediateFailedFuture(
          FeServiceException.invalidArgument("device_id must not be empty."));
    }

    return FluentFuture.from(support.loadControllerDevicesSnapshot())
        .transformAsync(
            snapshot -> {
              DeviceTarget device = findDevice(snapshot, deviceId, requestedHost);
              return Futures.transform(
                  batchDeviceConfigHelper.evaluateDevices(
                      ImmutableList.of(device), Optional.empty()),
                  evaluations -> buildGetResponse(device, snapshot, evaluations),
                  executor);
            },
            executor);
  }

  public ListenableFuture<UpdateDeviceDimensionConfigResponse> updateDeviceDimensionConfig(
      UpdateDeviceDimensionConfigRequest request) {
    String deviceId = request.getDeviceId().trim();
    String requestedHost = request.getHostName().trim();
    logger.atInfo().log(
        "UpdateDeviceDimensionConfigRequest: device=%s, host=%s, %d dimensions",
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

    ImmutableList<ConfiguredDimension> validatedDimensions;
    try {
      validatedDimensions =
          AtsConfigSupport.normalizeAndValidateDimensions(request.getDimensionsList(), policy);
    } catch (FeServiceException e) {
      return immediateFailedFuture(e);
    }

    DeviceTarget target =
        DeviceTarget.newBuilder().setDeviceId(deviceId).setHostName(requestedHost).build();

    return FluentFuture.from(
            batchDeviceConfigHelper.evaluateDevices(ImmutableList.of(target), Optional.empty()))
        .transformAsync(
            evaluations -> {
              DeviceEvaluation evaluation = singleEvaluation(evaluations, deviceId);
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
                          UpdateDeviceDimensionConfigResponse.newBuilder()
                              .addAllDimensions(validatedDimensions)
                              .build(),
                      executor);
            },
            executor);
  }

  private GetDeviceDimensionConfigResponse buildGetResponse(
      DeviceTarget device, ControllerDevicesSnapshot snapshot, List<DeviceEvaluation> evaluations) {
    DeviceEvaluation evaluation = singleEvaluation(evaluations, device.getDeviceId());
    return GetDeviceDimensionConfigResponse.newBuilder()
        .setDeviceId(device.getDeviceId())
        .setHostName(device.getHostName())
        .addAllDimensions(
            AtsConfigSupport.extractConfiguredDimensions(
                evaluation.effectiveDeviceConfig().getBasicConfig()))
        .addAllCuratedDimensions(policy.getCuratedDimensions())
        .addAllCandidateKeys(
            AtsConfigSupport.countCandidateKeys(snapshot.configByDeviceId().values(), policy))
        .addAllBlockedDimensionNames(policy.getSortedBlockedDimensionNames())
        .setEditable(evaluation.writable())
        .setReadOnlyReason(evaluation.readOnlyReason())
        .build();
  }

  private Optional<FeServiceException> checkAvailability() {
    try {
      configServiceCapabilityFactory.create(UniverseScope.SELF).checkConfigServiceAvailability();
      return Optional.empty();
    } catch (UnsupportedOperationException e) {
      return Optional.of(FeServiceException.failedPrecondition(e.getMessage()));
    }
  }

  private static DeviceTarget findDevice(
      ControllerDevicesSnapshot snapshot, String deviceId, String requestedHost) {
    return snapshot.devices().stream()
        .filter(target ->
            target.getDeviceId().equals(deviceId)
                && (requestedHost.isEmpty() || target.getHostName().equals(requestedHost)))
        .findFirst()
        .orElseThrow(() ->
            FeServiceException.notFound(
                requestedHost.isEmpty()
                    ? String.format("Device not found: %s", deviceId)
                    : String.format("Device not found: %s on host %s", deviceId, requestedHost)));
  }

  private static DeviceEvaluation singleEvaluation(
      List<DeviceEvaluation> evaluations, String deviceId) {
    if (evaluations.isEmpty()) {
      throw FeServiceException.notFound(String.format("Device not found: %s", deviceId));
    }
    return evaluations.get(0);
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
