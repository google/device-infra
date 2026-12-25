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

import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.fe.v6.service.config.ats.AtsConfigSupport;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchDeviceConfigHelper.DeviceEvaluation;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigUtil;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchDimensionFailure;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateDeviceDimensionConfigsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateDeviceDimensionConfigsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TargetDimensionValues;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Handler for the BatchUpdateDeviceDimensionConfigs RPC. */
@Singleton
public final class BatchUpdateDeviceDimensionConfigsHandler {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final String DEFAULT_UPDATE_ERROR_MESSAGE =
      "Failed to update device configuration.";

  private final BatchDeviceConfigHelper batchDeviceConfigHelper;
  private final AtsConfigSupport atsConfigSupport;
  private final ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  private final BatchDeviceConfigPolicy policy;
  private final Environment environment;
  private final ListeningExecutorService executor;

  @Inject
  BatchUpdateDeviceDimensionConfigsHandler(
      BatchDeviceConfigHelper batchDeviceConfigHelper,
      AtsConfigSupport atsConfigSupport,
      ConfigServiceCapabilityFactory configServiceCapabilityFactory,
      BatchDeviceConfigPolicy policy,
      Environment environment,
      ListeningExecutorService executor) {
    this.batchDeviceConfigHelper = batchDeviceConfigHelper;
    this.atsConfigSupport = atsConfigSupport;
    this.configServiceCapabilityFactory = configServiceCapabilityFactory;
    this.policy = policy;
    this.environment = environment;
    this.executor = executor;
  }

  public ListenableFuture<BatchUpdateDeviceDimensionConfigsResponse>
      batchUpdateDeviceDimensionConfigs(
          BatchUpdateDeviceDimensionConfigsRequest request, Optional<String> username) {
    logger.atInfo().log(
        "BatchUpdateDeviceDimensionConfigsRequest: %d devices, dimension=%s, list=%s",
        request.getDevicesCount(), request.getDimensionName(), request.getDimensionList());

    try {
      configServiceCapabilityFactory.create(UniverseScope.SELF).checkConfigServiceAvailability();
    } catch (UnsupportedOperationException e) {
      return immediateFailedFuture(FeServiceException.failedPrecondition(e.getMessage()));
    }

    String dimensionName = BatchDeviceConfigUtil.cleanDimensionName(request.getDimensionName());
    DimensionList dimensionList = request.getDimensionList();
    ParsedTarget parsedTarget = parseTargetValues(dimensionName, request.getTarget());
    if (parsedTarget.error().isPresent()) {
      return immediateFailedFuture(FeServiceException.invalidArgument(parsedTarget.error().get()));
    }

    Optional<String> invalidReason =
        BatchDeviceConfigUtil.checkDimensionTarget(dimensionName, dimensionList, policy)
            .or(() -> AtsConfigSupport.checkDeviceTargetCount(request.getDevicesList()));
    if (invalidReason.isPresent()) {
      return immediateFailedFuture(FeServiceException.invalidArgument(invalidReason.get()));
    }

    ImmutableList<String> targetValues = parsedTarget.values();
    UnaryOperator<DeviceConfig> configMutator =
        existingConfig -> {
          DeviceCompositeDimension updatedComposite =
              BatchDeviceConfigUtil.replaceDimensionValues(
                  existingConfig.getBasicConfig().getCompositeDimension(),
                  dimensionName,
                  dimensionList,
                  targetValues);
          BasicDeviceConfig updatedBasicConfig =
              existingConfig.getBasicConfig().toBuilder()
                  .setCompositeDimension(updatedComposite)
                  .build();
          return existingConfig.toBuilder().setBasicConfig(updatedBasicConfig).build();
        };

    if (environment.isAts()) {
      return Futures.transform(
          atsConfigSupport.commitDeviceConfigUpdatesWithDetails(
              request.getDevicesList(), configMutator, DEFAULT_UPDATE_ERROR_MESSAGE),
          result ->
              BatchUpdateDeviceDimensionConfigsResponse.newBuilder()
                  .putAllErrors(result.errors())
                  .setUpdatedCount(result.updatedCount())
                  .addAllFailures(result.failures())
                  .build(),
          executor);
    }

    return FluentFuture.from(
            batchDeviceConfigHelper.evaluateDevices(request.getDevicesList(), username))
        .transformAsync(
            evaluations -> apply1pDimensionUpdates(evaluations, configMutator), executor);
  }

  private ListenableFuture<BatchUpdateDeviceDimensionConfigsResponse> apply1pDimensionUpdates(
      List<DeviceEvaluation> evaluations, UnaryOperator<DeviceConfig> configMutator) {
    // Only attach hostName when a deviceId resolves to a single unique host; never guess the
    // first host when evaluations span multiple hosts for the same ID.
    Map<String, Optional<String>> uniqueHostByDeviceId = new LinkedHashMap<>();
    for (DeviceEvaluation evaluation : evaluations) {
      uniqueHostByDeviceId.merge(
          evaluation.deviceId(),
          Optional.of(evaluation.hostName()),
          (existing, next) -> existing.equals(next) ? existing : Optional.empty());
    }
    return FluentFuture.from(
            batchDeviceConfigHelper.commitDeviceConfigUpdates(
                evaluations, configMutator, DEFAULT_UPDATE_ERROR_MESSAGE))
        .transform(
            errors -> {
              ImmutableList.Builder<BatchDimensionFailure> failures = ImmutableList.builder();
              errors.forEach((deviceId, error) -> {
                DeviceTarget.Builder target = DeviceTarget.newBuilder().setDeviceId(deviceId);
                uniqueHostByDeviceId
                    .getOrDefault(deviceId, Optional.empty())
                    .filter(host -> !host.isEmpty())
                    .ifPresent(target::setHostName);
                failures.add(
                    BatchDimensionFailure.newBuilder()
                        .setDevice(target.build())
                        .setError(error)
                        .build());
              });
              int updatedCount =
                  (int)
                      uniqueHostByDeviceId.keySet().stream()
                          .filter(deviceId -> !errors.containsKey(deviceId))
                          .count();
              return BatchUpdateDeviceDimensionConfigsResponse.newBuilder()
                  .putAllErrors(errors)
                  .setUpdatedCount(updatedCount)
                  .addAllFailures(failures.build())
                  .build();
            },
            executor);
  }

  record ParsedTarget(ImmutableList<String> values, Optional<String> error) {
    static ParsedTarget valid(ImmutableList<String> values) {
      return new ParsedTarget(values, Optional.empty());
    }

    static ParsedTarget invalid(String error) {
      return new ParsedTarget(ImmutableList.of(), Optional.of(error));
    }
  }

  static ParsedTarget parseTargetValues(String dimensionName, TargetDimensionValues target) {
    return switch (target.getTargetCase()) {
      case CLEAR_VALUES -> ParsedTarget.valid(ImmutableList.of());
      case VALUE_LIST -> {
        ImmutableList<String> normalized =
            BatchDeviceConfigUtil.normalizeValues(target.getValueList().getValuesList());
        if (normalized.isEmpty()) {
          yield ParsedTarget.invalid(
              "Dimension valueList must contain at least one non-blank value; use clearValues to"
                  + " clear.");
        }
        Optional<String> valueError =
            BatchDeviceConfigUtil.checkDimensionValues(dimensionName, normalized);
        yield valueError.isPresent()
            ? ParsedTarget.invalid(valueError.get())
            : ParsedTarget.valid(normalized);
      }
      case TARGET_NOT_SET ->
          ParsedTarget.invalid("Target dimension values must be set (clearValues or valueList).");
    };
  }
}
