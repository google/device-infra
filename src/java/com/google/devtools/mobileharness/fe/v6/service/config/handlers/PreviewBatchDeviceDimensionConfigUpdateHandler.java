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

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static java.util.Comparator.comparingInt;
import static java.util.stream.Collectors.groupingBy;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchDeviceConfigHelper.DeviceEvaluation;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchUpdateDeviceDimensionConfigsHandler.ParsedTarget;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigUtil;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchDimensionChangeGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewBatchDeviceDimensionConfigUpdateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewBatchDeviceDimensionConfigUpdateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ReadOnlyDevice;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Handler for the PreviewBatchDeviceDimensionConfigUpdate RPC. */
@Singleton
public final class PreviewBatchDeviceDimensionConfigUpdateHandler {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private final BatchDeviceConfigHelper batchDeviceConfigHelper;
  private final ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  private final BatchDeviceConfigPolicy policy;
  private final ListeningExecutorService executor;

  @Inject
  PreviewBatchDeviceDimensionConfigUpdateHandler(
      BatchDeviceConfigHelper batchDeviceConfigHelper,
      ConfigServiceCapabilityFactory configServiceCapabilityFactory,
      BatchDeviceConfigPolicy policy,
      ListeningExecutorService executor) {
    this.batchDeviceConfigHelper = batchDeviceConfigHelper;
    this.configServiceCapabilityFactory = configServiceCapabilityFactory;
    this.policy = policy;
    this.executor = executor;
  }

  public ListenableFuture<PreviewBatchDeviceDimensionConfigUpdateResponse>
      previewBatchDeviceDimensionConfigUpdate(
          PreviewBatchDeviceDimensionConfigUpdateRequest request, Optional<String> username) {
    logger.atInfo().log(
        "PreviewBatchDeviceDimensionConfigUpdateRequest: %d devices, dimension=%s, list=%s",
        request.getDevicesCount(), request.getDimensionName(), request.getDimensionList());

    try {
      configServiceCapabilityFactory.create(UniverseScope.SELF).checkConfigServiceAvailability();
    } catch (UnsupportedOperationException e) {
      return immediateFailedFuture(FeServiceException.failedPrecondition(e.getMessage()));
    }

    String dimensionName = BatchDeviceConfigUtil.cleanDimensionName(request.getDimensionName());
    DimensionList dimensionList = request.getDimensionList();
    ParsedTarget parsedTarget =
        BatchUpdateDeviceDimensionConfigsHandler.parseTargetValues(
            dimensionName, request.getTarget());
    if (parsedTarget.error().isPresent()) {
      return immediateFailedFuture(FeServiceException.invalidArgument(parsedTarget.error().get()));
    }
    Optional<String> invalidReason =
        BatchDeviceConfigUtil.checkDimensionTarget(dimensionName, dimensionList, policy)
            .or(() -> BatchDeviceConfigHelper.checkDeviceTargetCount(request.getDevicesList()));
    if (invalidReason.isPresent()) {
      return immediateFailedFuture(FeServiceException.invalidArgument(invalidReason.get()));
    }

    ImmutableList<String> targetValues = parsedTarget.values();
    ImmutableList<String> targetCanon = BatchDeviceConfigUtil.canonicalizeValues(targetValues);

    return Futures.transform(
        batchDeviceConfigHelper.evaluateDevices(request.getDevicesList(), username),
        evaluations ->
            buildResponse(evaluations, dimensionName, dimensionList, targetValues, targetCanon),
        executor);
  }

  private static PreviewBatchDeviceDimensionConfigUpdateResponse buildResponse(
      List<DeviceEvaluation> evaluations,
      String dimensionName,
      DimensionList dimensionList,
      ImmutableList<String> targetValues,
      ImmutableList<String> targetCanon) {
    ImmutableList<DeviceEvaluation> writable =
        evaluations.stream().filter(DeviceEvaluation::writable).collect(toImmutableList());
    ImmutableList<DeviceEvaluation> changing =
        writable.stream()
            .filter(evaluation ->
                !canonicalValues(evaluation, dimensionName, dimensionList).equals(targetCanon))
            .collect(toImmutableList());

    Map<ImmutableList<String>, ImmutableList<DeviceEvaluation>> changingByCurrentValues =
        changing.stream()
            .collect(
                groupingBy(
                    evaluation -> canonicalValues(evaluation, dimensionName, dimensionList),
                    LinkedHashMap::new,
                    toImmutableList()));

    ImmutableList<BatchDimensionChangeGroup> groups =
        changingByCurrentValues.values().stream()
            .map(group -> toChangeGroup(group, dimensionName, dimensionList, targetValues))
            .sorted(comparingInt(BatchDimensionChangeGroup::getDevicesCount).reversed())
            .collect(toImmutableList());

    ImmutableList<ReadOnlyDevice> readOnlyDevices =
        evaluations.stream()
            .filter(evaluation -> !evaluation.writable())
            .map(evaluation ->
                ReadOnlyDevice.newBuilder()
                    .setDeviceId(evaluation.deviceId())
                    .setHostName(evaluation.hostName())
                    .setReadOnlyReason(evaluation.readOnlyReason())
                    .build())
            .collect(toImmutableList());

    return PreviewBatchDeviceDimensionConfigUpdateResponse.newBuilder()
        .addAllGroups(groups)
        .setAlreadyMatchesCount(writable.size() - changing.size())
        .addAllReadOnlyDevices(readOnlyDevices)
        .build();
  }

  private static BatchDimensionChangeGroup toChangeGroup(
      List<DeviceEvaluation> group,
      String dimensionName,
      DimensionList dimensionList,
      ImmutableList<String> targetValues) {
    ImmutableList<String> currentValues =
        BatchDeviceConfigUtil.normalizeValues(
            BatchDeviceConfigUtil.getDimensionValues(
                group.get(0).effectiveDeviceConfig().getBasicConfig(),
                dimensionName,
                dimensionList));
    ImmutableSet<String> targetSet = ImmutableSet.copyOf(targetValues);
    ImmutableSet<String> currentSet = ImmutableSet.copyOf(currentValues);
    return BatchDimensionChangeGroup.newBuilder()
        .addAllKeptValues(
            currentValues.stream().filter(targetSet::contains).collect(toImmutableList()))
        .addAllRemovedValues(
            currentValues.stream().filter(v -> !targetSet.contains(v)).collect(toImmutableList()))
        .addAllAddedValues(
            targetValues.stream().filter(v -> !currentSet.contains(v)).collect(toImmutableList()))
        .setHostCount(
            (int)
                group.stream()
                    .map(DeviceEvaluation::hostName)
                    .filter(host -> !host.isEmpty())
                    .distinct()
                    .count())
        .addAllDevices(
            group.stream()
                .map(evaluation ->
                    DeviceTarget.newBuilder()
                        .setDeviceId(evaluation.deviceId())
                        .setHostName(evaluation.hostName())
                        .build())
                .collect(toImmutableList()))
        .build();
  }

  private static ImmutableList<String> canonicalValues(
      DeviceEvaluation evaluation, String dimensionName, DimensionList dimensionList) {
    return BatchDeviceConfigUtil.canonicalizeValues(
        BatchDeviceConfigUtil.getDimensionValues(
            evaluation.effectiveDeviceConfig().getBasicConfig(), dimensionName, dimensionList));
  }
}
