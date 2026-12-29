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
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static java.util.Comparator.comparingInt;
import static java.util.stream.Collectors.groupingBy;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.fe.v6.service.config.ats.AtsConfigSupport;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchDeviceConfigHelper.DeviceEvaluation;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchUpdateDeviceDimensionConfigsHandler.ParsedTarget;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigUtil;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchDimensionChangeGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigBlockedGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewBatchDeviceDimensionConfigUpdateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewBatchDeviceDimensionConfigUpdateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ReadOnlyDevice;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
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

  private record DeviceValues(String deviceId, String hostName, ImmutableList<String> values) {}

  private final BatchDeviceConfigHelper batchDeviceConfigHelper;
  private final AtsConfigSupport atsConfigSupport;
  private final ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  private final BatchDeviceConfigPolicy policy;
  private final Environment environment;
  private final ListeningExecutorService executor;

  @Inject
  PreviewBatchDeviceDimensionConfigUpdateHandler(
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
            .or(() -> AtsConfigSupport.checkDeviceTargetCount(request.getDevicesList()));
    if (invalidReason.isPresent()) {
      return immediateFailedFuture(FeServiceException.invalidArgument(invalidReason.get()));
    }

    ImmutableList<String> targetValues = parsedTarget.values();
    ImmutableList<String> targetCanon = BatchDeviceConfigUtil.canonicalizeValues(targetValues);

    if (environment.isAts()) {
      return previewAtsUpdate(
          request.getDevicesList(), dimensionName, dimensionList, targetValues, targetCanon);
    }

    return Futures.transform(
        batchDeviceConfigHelper.evaluateDevices(request.getDevicesList(), username),
        evaluations ->
            build1pResponse(evaluations, dimensionName, dimensionList, targetValues, targetCanon),
        executor);
  }

  private ListenableFuture<PreviewBatchDeviceDimensionConfigUpdateResponse> previewAtsUpdate(
      List<DeviceTarget> rawDevices,
      String dimensionName,
      DimensionList dimensionList,
      ImmutableList<String> targetValues,
      ImmutableList<String> targetCanon) {
    ImmutableList<DeviceTarget> targets = AtsConfigSupport.distinctTargets(rawDevices);
    if (targets.isEmpty()) {
      return immediateFuture(PreviewBatchDeviceDimensionConfigUpdateResponse.getDefaultInstance());
    }
    Optional<DeviceTarget> invalidTarget =
        targets.stream()
            .filter(target -> !BatchDeviceConfigUtil.isValidDeviceUuid(target.getDeviceId()))
            .findFirst();
    if (invalidTarget.isPresent()) {
      return immediateFailedFuture(
          FeServiceException.invalidArgument(
              String.format("Invalid device ID: %s", invalidTarget.get().getDeviceId())));
    }

    ImmutableList<String> deviceIds =
        targets.stream().map(DeviceTarget::getDeviceId).distinct().collect(toImmutableList());
    ListenableFuture<ImmutableList<DeviceTarget>> controllerDevicesFuture =
        atsConfigSupport.loadControllerDevices();
    ListenableFuture<ImmutableMap<String, DeviceConfig>> deviceConfigsFuture =
        atsConfigSupport.loadDeviceConfigMap(deviceIds);

    return Futures.whenAllSucceed(controllerDevicesFuture, deviceConfigsFuture)
        .call(
            () ->
                buildAtsResponse(
                    targets,
                    Futures.getDone(controllerDevicesFuture),
                    Futures.getDone(deviceConfigsFuture),
                    dimensionName,
                    dimensionList,
                    targetValues,
                    targetCanon),
            executor);
  }

  private static PreviewBatchDeviceDimensionConfigUpdateResponse buildAtsResponse(
      ImmutableList<DeviceTarget> targets,
      ImmutableList<DeviceTarget> controllerDevices,
      ImmutableMap<String, DeviceConfig> deviceConfigs,
      String dimensionName,
      DimensionList dimensionList,
      ImmutableList<String> targetValues,
      ImmutableList<String> targetCanon) {
    ImmutableList<DeviceTarget> resolvedTargets =
        AtsConfigSupport.resolveAndValidateTargets(targets, controllerDevices).stream()
            .map(target ->
                controllerDevices.stream()
                    .filter(known ->
                        known.getDeviceId().equals(target.getDeviceId())
                            && known.getHostName().equals(target.getHostName()))
                    .findFirst()
                    .orElseThrow(() ->
                        FeServiceException.notFound(
                            String.format("Device not found: %s", target.getDeviceId()))))
            .distinct()
            .collect(toImmutableList());
    ImmutableList<DeviceValues> selectedDevices =
        resolvedTargets.stream()
            .map(resolved -> {
              DeviceConfig config =
                  deviceConfigs.getOrDefault(
                      resolved.getDeviceId(), DeviceConfig.getDefaultInstance());
              return new DeviceValues(
                  resolved.getDeviceId(),
                  resolved.getHostName(),
                  BatchDeviceConfigUtil.normalizeValues(
                      BatchDeviceConfigUtil.getDimensionValues(
                          config.getBasicConfig(), dimensionName, dimensionList)));
            })
            .collect(toImmutableList());

    return buildResponse(
        selectedDevices, ImmutableList.of(), ImmutableList.of(), targetValues, targetCanon);
  }

  private PreviewBatchDeviceDimensionConfigUpdateResponse build1pResponse(
      List<DeviceEvaluation> evaluations,
      String dimensionName,
      DimensionList dimensionList,
      ImmutableList<String> targetValues,
      ImmutableList<String> targetCanon) {
    ImmutableList<DeviceEvaluation> distinctEvaluations =
        evaluations.stream().distinct().collect(toImmutableList());
    ImmutableList<DeviceValues> writable =
        distinctEvaluations.stream()
            .filter(DeviceEvaluation::writable)
            .map(evaluation ->
                new DeviceValues(
                    evaluation.deviceId(),
                    evaluation.hostName(),
                    BatchDeviceConfigUtil.normalizeValues(
                        BatchDeviceConfigUtil.getDimensionValues(
                            evaluation.effectiveDeviceConfig().getBasicConfig(),
                            dimensionName,
                            dimensionList))))
            .collect(toImmutableList());
    ImmutableList<ReadOnlyDevice> readOnlyDevices =
        distinctEvaluations.stream()
            .filter(evaluation -> !evaluation.writable())
            .map(evaluation ->
                ReadOnlyDevice.newBuilder()
                    .setDeviceId(evaluation.deviceId())
                    .setHostName(evaluation.hostName())
                    .setReadOnlyReason(evaluation.readOnlyReason())
                    .build())
            .collect(toImmutableList());
    ImmutableList<ConfigBlockedGroup> blockedGroups =
        batchDeviceConfigHelper.buildBlockedGroups(distinctEvaluations);

    return buildResponse(writable, readOnlyDevices, blockedGroups, targetValues, targetCanon);
  }

  private static PreviewBatchDeviceDimensionConfigUpdateResponse buildResponse(
      ImmutableList<DeviceValues> updatableDevices,
      ImmutableList<ReadOnlyDevice> readOnlyDevices,
      ImmutableList<ConfigBlockedGroup> blockedGroups,
      ImmutableList<String> targetValues,
      ImmutableList<String> targetCanon) {
    ImmutableList<DeviceValues> changing =
        updatableDevices.stream()
            .filter(device ->
                !BatchDeviceConfigUtil.canonicalizeValues(device.values()).equals(targetCanon))
            .collect(toImmutableList());

    Map<ImmutableList<String>, ImmutableList<DeviceValues>> changingByCurrentValues =
        changing.stream()
            .collect(
                groupingBy(
                    device -> BatchDeviceConfigUtil.canonicalizeValues(device.values()),
                    LinkedHashMap::new,
                    toImmutableList()));

    ImmutableList<BatchDimensionChangeGroup> groups =
        changingByCurrentValues.values().stream()
            .map(group -> toChangeGroup(group, targetValues))
            .sorted(comparingInt(BatchDimensionChangeGroup::getDevicesCount).reversed())
            .collect(toImmutableList());

    return PreviewBatchDeviceDimensionConfigUpdateResponse.newBuilder()
        .addAllGroups(groups)
        .setAlreadyMatchesCount(updatableDevices.size() - changing.size())
        .addAllReadOnlyDevices(readOnlyDevices)
        .addAllBlockedGroups(blockedGroups)
        .build();
  }

  private static BatchDimensionChangeGroup toChangeGroup(
      List<DeviceValues> group, ImmutableList<String> targetValues) {
    ImmutableList<String> currentValues = group.get(0).values();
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
                    .map(DeviceValues::hostName)
                    .filter(host -> !host.isEmpty())
                    .distinct()
                    .count())
        .addAllDevices(
            group.stream()
                .map(device ->
                    DeviceTarget.newBuilder()
                        .setDeviceId(device.deviceId())
                        .setHostName(device.hostName())
                        .build())
                .collect(toImmutableList()))
        .build();
  }
}
