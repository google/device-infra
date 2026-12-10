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

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableListMultimap.toImmutableListMultimap;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static java.util.Comparator.comparingInt;
import static java.util.stream.Collectors.groupingBy;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.GlobalConfig;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.fe.v6.service.config.ats.AtsConfigSupport.ControllerDevicesSnapshot;
import com.google.devtools.mobileharness.fe.v6.service.config.ats.AtsConfigSupport.DimensionKey;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchDeviceConfigHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchDeviceConfigHelper.DeviceEvaluation;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigUtil;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ApplyDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ApplyDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfiguredDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfigTemplate;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateDriftRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateDriftResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ReadOnlyDevice;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimensionApply;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimensionApplyResult;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimensionChange;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDriftGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateError;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigResult;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.inject.Singleton;

/**
 * Handler for controller-wide ATS device config template RPCs ({@code GetDeviceConfigTemplate},
 * {@code UpdateDeviceConfigTemplate}, {@code GetDeviceConfigTemplateDrift}, and {@code
 * ApplyDeviceConfigTemplate}).
 */
@Singleton
public final class AtsDeviceConfigTemplateHandler {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private final ConfigurationProvider configurationProvider;
  private final ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  private final BatchDeviceConfigPolicy policy;
  private final BatchDeviceConfigHelper batchDeviceConfigHelper;
  private final AtsConfigSupport support;
  private final ListeningExecutorService executor;

  @Inject
  AtsDeviceConfigTemplateHandler(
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

  public ListenableFuture<GetDeviceConfigTemplateResponse> getDeviceConfigTemplate(
      GetDeviceConfigTemplateRequest request) {
    logger.atInfo().log("GetDeviceConfigTemplateRequest");
    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }

    ListenableFuture<ConfigResult<GlobalConfig>> globalFuture =
        configurationProvider.getGlobalConfig(UniverseScope.SELF);
    ListenableFuture<ControllerDevicesSnapshot> snapshotFuture =
        support.loadControllerDevicesSnapshot();

    return Futures.whenAllSucceed(globalFuture, snapshotFuture)
        .call(
            () -> {
              ImmutableList<TemplateDimension> savedDimensions =
                  extractDimensionsFromGlobalResult(Futures.getDone(globalFuture));
              ControllerDevicesSnapshot snapshot = Futures.getDone(snapshotFuture);
              return GetDeviceConfigTemplateResponse.newBuilder()
                  .setDeviceConfigTemplate(decoratedTemplate(savedDimensions, snapshot))
                  .addAllCuratedDimensions(policy.getCuratedDimensions())
                  .addAllCandidateKeys(
                      AtsConfigSupport.countCandidateKeys(
                          snapshot.configByDeviceId().values(), policy))
                  .addAllBlockedDimensionNames(policy.getSortedBlockedDimensionNames())
                  .setDeviceCount(snapshot.devices().size())
                  .setDifferingDeviceCount(
                      AtsConfigSupport.countDistinctDifferingDevices(savedDimensions, snapshot))
                  .build();
            },
            executor);
  }

  public ListenableFuture<UpdateDeviceConfigTemplateResponse> updateDeviceConfigTemplate(
      UpdateDeviceConfigTemplateRequest request) {
    logger.atInfo().log(
        "UpdateDeviceConfigTemplateRequest: %d dimensions", request.getDimensionsCount());
    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }

    ImmutableList<ConfiguredDimension> newDimensions;
    try {
      newDimensions =
          AtsConfigSupport.normalizeAndValidateDimensions(request.getDimensionsList(), policy);
    } catch (FeServiceException e) {
      return immediateFailedFuture(e);
    }
    ImmutableList<TemplateDimension> newTemplate =
        newDimensions.stream()
            .map(AtsConfigSupport::toTemplateDimension)
            .collect(toImmutableList());

    return FluentFuture.from(configurationProvider.getGlobalConfig(UniverseScope.SELF))
        .transformAsync(
            existingResult -> {
              if (!existingResult.isAvailable()) {
                return immediateFailedFuture(
                    FeServiceException.failedPrecondition("Global config is unavailable."));
              }
              GlobalConfig existingGlobal =
                  existingResult.config().orElse(GlobalConfig.getDefaultInstance());
              ImmutableList<TemplateDimensionChange> changes =
                  computeTemplateChanges(
                      AtsConfigSupport.extractTemplateDimensions(
                          existingGlobal.getDeviceConfigTemplate()),
                      newTemplate);
              return Futures.whenAllSucceed(persistTemplateUpdate(existingGlobal, newDimensions))
                  .callAsync(
                      () ->
                          Futures.transform(
                              support.loadControllerDevicesSnapshot(),
                              snapshot ->
                                  UpdateDeviceConfigTemplateResponse.newBuilder()
                                      .setDeviceConfigTemplate(
                                          decoratedTemplate(newTemplate, snapshot))
                                      .addAllChanges(
                                          AtsConfigSupport.decorateChangesWithDifferingCounts(
                                              changes, snapshot))
                                      .setChangeDifferingDeviceCount(
                                          AtsConfigSupport.countDistinctChangeDifferingDevices(
                                              changes, snapshot))
                                      .setDifferingDeviceCount(
                                          AtsConfigSupport.countDistinctDifferingDevices(
                                              newTemplate, snapshot))
                                      .build(),
                              executor),
                      executor);
            },
            executor);
  }

  public ListenableFuture<GetDeviceConfigTemplateDriftResponse> getDeviceConfigTemplateDrift(
      GetDeviceConfigTemplateDriftRequest request) {
    String name = BatchDeviceConfigUtil.cleanDimensionName(request.getDimensionName());
    DimensionList dimensionList = request.getDimensionList();
    logger.atInfo().log("GetDeviceConfigTemplateDriftRequest: %s in %s", name, dimensionList);
    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }
    Optional<String> targetError =
        BatchDeviceConfigUtil.checkDimensionTarget(name, dimensionList, policy);
    if (targetError.isPresent()) {
      return immediateFailedFuture(FeServiceException.invalidArgument(targetError.get()));
    }

    ListenableFuture<ConfigResult<GlobalConfig>> globalFuture =
        configurationProvider.getGlobalConfig(UniverseScope.SELF);
    ListenableFuture<ImmutableList<DeviceEvaluation>> evaluationsFuture =
        Futures.transformAsync(
            support.loadControllerDevices(), support::evaluateAllDevices, executor);

    return Futures.whenAllSucceed(globalFuture, evaluationsFuture)
        .call(
            () ->
                buildDriftResponse(
                    name,
                    dimensionList,
                    templateValues(
                        extractDimensionsFromGlobalResult(Futures.getDone(globalFuture)),
                        name,
                        dimensionList),
                    Futures.getDone(evaluationsFuture)),
            executor);
  }

  public ListenableFuture<ApplyDeviceConfigTemplateResponse> applyDeviceConfigTemplate(
      ApplyDeviceConfigTemplateRequest request) {
    logger.atInfo().log(
        "ApplyDeviceConfigTemplateRequest: %d dimensions", request.getAppliesCount());
    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }

    ImmutableList<TemplateDimensionApply> applies;
    try {
      applies = AtsConfigSupport.normalizeAndValidateApplies(request.getAppliesList(), policy);
    } catch (FeServiceException e) {
      return immediateFailedFuture(e);
    }
    ImmutableList<DeviceTarget> devices =
        BatchDeviceConfigHelper.distinctTargets(
            applies.stream()
                .flatMap(apply -> apply.getDevicesList().stream())
                .collect(toImmutableList()));
    Optional<String> deviceCountError = BatchDeviceConfigHelper.checkDeviceTargetCount(devices);
    if (deviceCountError.isPresent()) {
      return immediateFailedFuture(FeServiceException.invalidArgument(deviceCountError.get()));
    }
    // A device selected for several dimensions gets all of their values in one write.
    ImmutableListMultimap<String, TemplateDimensionApply> appliesByDeviceId =
        applies.stream()
            .flatMap(apply ->
                apply.getDevicesList().stream()
                    .map(DeviceTarget::getDeviceId)
                    .distinct()
                    .map(deviceId -> Map.entry(deviceId, apply)))
            .collect(toImmutableListMultimap(Map.Entry::getKey, Map.Entry::getValue));

    return FluentFuture.from(batchDeviceConfigHelper.evaluateDevices(devices, Optional.empty()))
        .transformAsync(
            evaluations ->
                batchDeviceConfigHelper.commitDeviceConfigUpdates(
                    evaluations,
                    existingConfig ->
                        withAppliedValues(
                            existingConfig, appliesByDeviceId.get(existingConfig.getUuid())),
                    "Failed to apply template values to device."),
            executor)
        .transformAsync(errors -> buildApplyResponse(applies, errors), executor);
  }

  private ListenableFuture<ApplyDeviceConfigTemplateResponse> buildApplyResponse(
      ImmutableList<TemplateDimensionApply> applies, ImmutableMap<String, UpdateError> errors) {
    ImmutableList<TemplateDimensionApplyResult> results =
        applies.stream().map(apply -> toApplyResult(apply, errors)).collect(toImmutableList());
    ListenableFuture<ConfigResult<GlobalConfig>> globalFuture =
        configurationProvider.getGlobalConfig(UniverseScope.SELF);
    ListenableFuture<ControllerDevicesSnapshot> snapshotFuture =
        support.loadControllerDevicesSnapshot();
    return Futures.whenAllSucceed(globalFuture, snapshotFuture)
        .call(
            () -> {
              ImmutableList<TemplateDimension> savedDimensions =
                  extractDimensionsFromGlobalResult(Futures.getDone(globalFuture));
              ControllerDevicesSnapshot snapshot = Futures.getDone(snapshotFuture);
              return ApplyDeviceConfigTemplateResponse.newBuilder()
                  .addAllResults(results)
                  .setDeviceConfigTemplate(decoratedTemplate(savedDimensions, snapshot))
                  .setDifferingDeviceCount(
                      AtsConfigSupport.countDistinctDifferingDevices(savedDimensions, snapshot))
                  .build();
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

  private ListenableFuture<Void> persistTemplateUpdate(
      GlobalConfig existingGlobal, ImmutableList<ConfiguredDimension> newDimensions) {
    BasicDeviceConfig existingTemplate = existingGlobal.getDeviceConfigTemplate();
    if (newDimensions.isEmpty()
        && !AtsConfigSupport.hasNonDimensionBasicConfigFields(existingTemplate)) {
      return configurationProvider.deleteGlobalConfig(UniverseScope.SELF);
    }

    BasicDeviceConfig.Builder updatedTemplate = existingTemplate.toBuilder();
    if (newDimensions.isEmpty()) {
      updatedTemplate.clearCompositeDimension();
    } else {
      updatedTemplate.setCompositeDimension(
          AtsConfigSupport.buildCompositeDimensionPreservingSubdevices(
              existingTemplate.getCompositeDimension(), newDimensions));
    }

    GlobalConfig updatedGlobal =
        existingGlobal.toBuilder().setDeviceConfigTemplate(updatedTemplate).build();
    return configurationProvider.updateGlobalConfig(updatedGlobal, UniverseScope.SELF);
  }

  private static DeviceConfigTemplate decoratedTemplate(
      List<TemplateDimension> dimensions, ControllerDevicesSnapshot snapshot) {
    return DeviceConfigTemplate.newBuilder()
        .addAllDimensions(AtsConfigSupport.decorateWithDifferingCounts(dimensions, snapshot))
        .build();
  }

  private static ImmutableList<TemplateDimension> extractDimensionsFromGlobalResult(
      ConfigResult<GlobalConfig> globalResult) {
    return globalResult
        .config()
        .map(global -> AtsConfigSupport.extractTemplateDimensions(global.getDeviceConfigTemplate()))
        .orElse(ImmutableList.of());
  }

  /** Returns the template values of one dimension, or none when the template does not set it. */
  private static ImmutableList<String> templateValues(
      List<TemplateDimension> templateDimensions, String name, DimensionList dimensionList) {
    return templateDimensions.stream()
        .filter(dim -> dim.getName().equals(name) && dim.getDimensionList() == dimensionList)
        .findFirst()
        .map(dim -> ImmutableList.copyOf(dim.getValuesList()))
        .orElse(ImmutableList.of());
  }

  private static GetDeviceConfigTemplateDriftResponse buildDriftResponse(
      String name,
      DimensionList dimensionList,
      ImmutableList<String> templateValues,
      List<DeviceEvaluation> evaluations) {
    ImmutableList<String> templateCanon = BatchDeviceConfigUtil.canonicalizeValues(templateValues);
    ImmutableList<DeviceEvaluation> differing =
        evaluations.stream()
            .filter(evaluation ->
                (!evaluation.writable() && evaluation.errorCode() == UpdateError.Code.UNKNOWN)
                    || !BatchDeviceConfigUtil.canonicalizeValues(
                            effectiveValues(evaluation, name, dimensionList))
                        .equals(templateCanon))
            .collect(toImmutableList());

    Map<ImmutableList<String>, ImmutableList<DeviceEvaluation>> updatableByCurrentValues =
        differing.stream()
            .filter(DeviceEvaluation::writable)
            .collect(
                groupingBy(
                    evaluation ->
                        BatchDeviceConfigUtil.canonicalizeValues(
                            effectiveValues(evaluation, name, dimensionList)),
                    LinkedHashMap::new,
                    toImmutableList()));
    ImmutableList<TemplateDriftGroup> groups =
        updatableByCurrentValues.values().stream()
            .map(group -> toDriftGroup(group, name, dimensionList, templateValues))
            .sorted(comparingInt(TemplateDriftGroup::getDevicesCount).reversed())
            .collect(toImmutableList());

    long updatableCount = evaluations.stream().filter(DeviceEvaluation::writable).count();
    long updatableDifferingCount = differing.stream().filter(DeviceEvaluation::writable).count();

    return GetDeviceConfigTemplateDriftResponse.newBuilder()
        .addAllTemplateValues(templateValues)
        .addAllGroups(groups)
        .setAlreadyMatchesCount((int) (updatableCount - updatableDifferingCount))
        .addAllReadOnlyDevices(
            differing.stream()
                .filter(evaluation -> !evaluation.writable())
                .map(evaluation ->
                    ReadOnlyDevice.newBuilder()
                        .setDeviceId(evaluation.deviceId())
                        .setHostName(evaluation.hostName())
                        .setReadOnlyReason(evaluation.readOnlyReason())
                        .build())
                .collect(toImmutableList()))
        .build();
  }

  private static ImmutableList<String> effectiveValues(
      DeviceEvaluation evaluation, String name, DimensionList dimensionList) {
    return BatchDeviceConfigUtil.getDimensionValues(
        evaluation.effectiveDeviceConfig().getBasicConfig(), name, dimensionList);
  }

  private static TemplateDriftGroup toDriftGroup(
      List<DeviceEvaluation> group,
      String name,
      DimensionList dimensionList,
      ImmutableList<String> templateValues) {
    ImmutableList<String> currentValues =
        BatchDeviceConfigUtil.normalizeValues(effectiveValues(group.get(0), name, dimensionList));
    ImmutableSet<String> templateSet = ImmutableSet.copyOf(templateValues);
    ImmutableSet<String> currentSet = ImmutableSet.copyOf(currentValues);
    return TemplateDriftGroup.newBuilder()
        .addAllCurrentValues(currentValues)
        .addAllKeptValues(
            currentValues.stream().filter(templateSet::contains).collect(toImmutableList()))
        .addAllRemovedValues(
            currentValues.stream().filter(v -> !templateSet.contains(v)).collect(toImmutableList()))
        .addAllAddedValues(
            templateValues.stream().filter(v -> !currentSet.contains(v)).collect(toImmutableList()))
        .setHostCount((int) group.stream().map(DeviceEvaluation::hostName).distinct().count())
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

  private static DeviceConfig withAppliedValues(
      DeviceConfig existingConfig, List<TemplateDimensionApply> applies) {
    DeviceCompositeDimension composite = existingConfig.getBasicConfig().getCompositeDimension();
    for (TemplateDimensionApply apply : applies) {
      composite =
          BatchDeviceConfigUtil.replaceDimensionValues(
              composite, apply.getName(), apply.getDimensionList(), apply.getValuesList());
    }
    return existingConfig.toBuilder()
        .setBasicConfig(
            existingConfig.getBasicConfig().toBuilder().setCompositeDimension(composite))
        .build();
  }

  private static TemplateDimensionApplyResult toApplyResult(
      TemplateDimensionApply apply, ImmutableMap<String, UpdateError> errors) {
    ImmutableList<String> deviceIds =
        apply.getDevicesList().stream()
            .map(DeviceTarget::getDeviceId)
            .distinct()
            .collect(toImmutableList());
    return TemplateDimensionApplyResult.newBuilder()
        .setName(apply.getName())
        .setDimensionList(apply.getDimensionList())
        .addAllUpdatedDeviceIds(
            deviceIds.stream().filter(id -> !errors.containsKey(id)).collect(toImmutableList()))
        .putAllErrors(
            deviceIds.stream()
                .filter(errors::containsKey)
                .collect(toImmutableMap(id -> id, errors::get)))
        .build();
  }

  private static ImmutableList<TemplateDimensionChange> computeTemplateChanges(
      List<TemplateDimension> previousDimensions, List<TemplateDimension> newDimensions) {
    ImmutableMap<DimensionKey, ImmutableList<String>> prevByKey = valuesByKey(previousDimensions);
    ImmutableMap<DimensionKey, ImmutableList<String>> nextByKey = valuesByKey(newDimensions);

    Stream<TemplateDimensionChange> addedOrModified =
        nextByKey.entrySet().stream()
            .filter(entry -> {
              ImmutableList<String> prevValues =
                  prevByKey.getOrDefault(entry.getKey(), ImmutableList.of());
              return !BatchDeviceConfigUtil.canonicalizeValues(prevValues)
                  .equals(BatchDeviceConfigUtil.canonicalizeValues(entry.getValue()));
            })
            .map(entry ->
                TemplateDimensionChange.newBuilder()
                    .setName(entry.getKey().name())
                    .setDimensionList(entry.getKey().dimensionList())
                    .addAllPreviousValues(
                        prevByKey.getOrDefault(entry.getKey(), ImmutableList.of()))
                    .addAllValues(entry.getValue())
                    .build());

    Stream<TemplateDimensionChange> removed =
        prevByKey.entrySet().stream()
            .filter(entry -> !nextByKey.containsKey(entry.getKey()))
            .map(entry ->
                TemplateDimensionChange.newBuilder()
                    .setName(entry.getKey().name())
                    .setDimensionList(entry.getKey().dimensionList())
                    .addAllPreviousValues(entry.getValue())
                    .build());

    return Stream.concat(addedOrModified, removed).collect(toImmutableList());
  }

  private static ImmutableMap<DimensionKey, ImmutableList<String>> valuesByKey(
      List<TemplateDimension> dimensions) {
    return dimensions.stream()
        .collect(
            toImmutableMap(
                dim -> new DimensionKey(dim.getName(), dim.getDimensionList()),
                dim -> ImmutableList.copyOf(dim.getValuesList()),
                (first, second) -> second));
  }
}
