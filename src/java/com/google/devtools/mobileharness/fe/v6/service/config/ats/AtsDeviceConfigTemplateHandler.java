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
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;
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
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimensionDrift;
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
                  .addAllCandidateKeys(AtsConfigSupport.countCandidateKeys(snapshot, policy))
                  .addAllBlockedDimensionNames(policy.getSortedBlockedDimensionNames())
                  .setDeviceCount(snapshot.evaluations().size())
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

    // Saving the template changes no device config, so the devices are read before the write: their
    // counts still hold after it, and a failed read leaves the template untouched.
    ListenableFuture<ConfigResult<GlobalConfig>> globalFuture =
        configurationProvider.getGlobalConfig(UniverseScope.SELF);
    ListenableFuture<ControllerDevicesSnapshot> snapshotFuture =
        support.loadControllerDevicesSnapshot();

    return Futures.whenAllSucceed(globalFuture, snapshotFuture)
        .callAsync(
            () -> {
              ConfigResult<GlobalConfig> existingResult = Futures.getDone(globalFuture);
              if (!existingResult.isAvailable()) {
                return immediateFailedFuture(
                    FeServiceException.failedPrecondition("Global config is unavailable."));
              }
              GlobalConfig existingGlobal =
                  existingResult.config().orElse(GlobalConfig.getDefaultInstance());
              ControllerDevicesSnapshot snapshot = Futures.getDone(snapshotFuture);
              ImmutableList<TemplateDimensionChange> changes =
                  computeTemplateChanges(
                      AtsConfigSupport.extractTemplateDimensions(
                          existingGlobal.getDeviceConfigTemplate(), policy),
                      newTemplate);
              UpdateDeviceConfigTemplateResponse response =
                  UpdateDeviceConfigTemplateResponse.newBuilder()
                      .setDeviceConfigTemplate(decoratedTemplate(newTemplate, snapshot))
                      .addAllChanges(
                          AtsConfigSupport.decorateChangesWithDifferingCounts(changes, snapshot))
                      .setChangeDifferingDeviceCount(
                          AtsConfigSupport.countDistinctChangeDifferingDevices(changes, snapshot))
                      .build();
              return Futures.whenAllSucceed(persistTemplateUpdate(existingGlobal, newDimensions))
                  .call(() -> response, directExecutor());
            },
            executor);
  }

  public ListenableFuture<GetDeviceConfigTemplateDriftResponse> getDeviceConfigTemplateDrift(
      GetDeviceConfigTemplateDriftRequest request) {
    logger.atInfo().log(
        "GetDeviceConfigTemplateDriftRequest: %d dimensions", request.getDimensionsCount());
    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }
    ImmutableList<DimensionKey> targets;
    try {
      targets =
          AtsConfigSupport.normalizeAndValidateDriftTargets(request.getDimensionsList(), policy);
    } catch (FeServiceException e) {
      return immediateFailedFuture(e);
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
              ImmutableList<DeviceEvaluation> evaluations =
                  Futures.getDone(snapshotFuture).evaluations();
              return GetDeviceConfigTemplateDriftResponse.newBuilder()
                  .addAllDrifts(
                      targets.stream()
                          .map(target ->
                              buildDimensionDrift(
                                  target.name(),
                                  target.dimensionList(),
                                  templateValues(
                                      savedDimensions, target.name(), target.dimensionList()),
                                  evaluations))
                          .collect(toImmutableList()))
                  .build();
            },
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
        .transform(errors -> buildApplyResponse(applies, errors), executor);
  }

  private static ApplyDeviceConfigTemplateResponse buildApplyResponse(
      ImmutableList<TemplateDimensionApply> applies, ImmutableMap<String, UpdateError> errors) {
    return ApplyDeviceConfigTemplateResponse.newBuilder()
        .addAllResults(
            applies.stream().map(apply -> toApplyResult(apply, errors)).collect(toImmutableList()))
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

  private ListenableFuture<Void> persistTemplateUpdate(
      GlobalConfig existingGlobal, ImmutableList<ConfiguredDimension> newDimensions) {
    BasicDeviceConfig existingTemplate = existingGlobal.getDeviceConfigTemplate();
    DeviceCompositeDimension updatedComposite =
        AtsConfigSupport.replaceConfigurableDimensions(
            existingTemplate.getCompositeDimension(), newDimensions, policy);
    BasicDeviceConfig.Builder updatedTemplate = existingTemplate.toBuilder();
    if (updatedComposite.getSupportedDimensionCount() > 0
        || updatedComposite.getRequiredDimensionCount() > 0) {
      updatedTemplate.setCompositeDimension(updatedComposite);
    } else {
      updatedTemplate.clearCompositeDimension();
    }
    // GlobalConfig holds only the template, so an empty template removes it.
    if (updatedTemplate.build().equals(BasicDeviceConfig.getDefaultInstance())) {
      return configurationProvider.deleteGlobalConfig(UniverseScope.SELF);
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

  private ImmutableList<TemplateDimension> extractDimensionsFromGlobalResult(
      ConfigResult<GlobalConfig> globalResult) {
    return globalResult
        .config()
        .map(global ->
            AtsConfigSupport.extractTemplateDimensions(global.getDeviceConfigTemplate(), policy))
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

  private static TemplateDimensionDrift buildDimensionDrift(
      String name,
      DimensionList dimensionList,
      ImmutableList<String> templateValues,
      List<DeviceEvaluation> evaluations) {
    ImmutableList<String> templateCanon = BatchDeviceConfigUtil.canonicalizeValues(templateValues);
    ImmutableList<DeviceEvaluation> differing =
        evaluations.stream()
            .filter(evaluation ->
                AtsConfigSupport.differsFrom(evaluation, name, dimensionList, templateCanon))
            .collect(toImmutableList());

    Map<ImmutableList<String>, ImmutableList<DeviceEvaluation>> updatableByCurrentValues =
        differing.stream()
            .filter(DeviceEvaluation::writable)
            .collect(
                groupingBy(
                    evaluation ->
                        BatchDeviceConfigUtil.canonicalizeValues(
                            AtsConfigSupport.effectiveValues(evaluation, name, dimensionList)),
                    LinkedHashMap::new,
                    toImmutableList()));
    ImmutableList<TemplateDriftGroup> groups =
        updatableByCurrentValues.values().stream()
            .map(group -> toDriftGroup(group, name, dimensionList, templateValues))
            .sorted(comparingInt(TemplateDriftGroup::getDevicesCount).reversed())
            .collect(toImmutableList());

    long updatableCount = evaluations.stream().filter(DeviceEvaluation::writable).count();
    long updatableDifferingCount = differing.stream().filter(DeviceEvaluation::writable).count();

    return TemplateDimensionDrift.newBuilder()
        .setName(name)
        .setDimensionList(dimensionList)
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

  private static TemplateDriftGroup toDriftGroup(
      List<DeviceEvaluation> group,
      String name,
      DimensionList dimensionList,
      ImmutableList<String> templateValues) {
    ImmutableList<String> currentValues =
        BatchDeviceConfigUtil.normalizeValues(
            AtsConfigSupport.effectiveValues(group.get(0), name, dimensionList));
    ImmutableSet<String> templateSet = ImmutableSet.copyOf(templateValues);
    ImmutableSet<String> currentSet = ImmutableSet.copyOf(currentValues);
    return TemplateDriftGroup.newBuilder()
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
                toTemplateDimensionChange(
                    entry.getKey(),
                    prevByKey.getOrDefault(entry.getKey(), ImmutableList.of()),
                    entry.getValue()));

    Stream<TemplateDimensionChange> removed =
        prevByKey.entrySet().stream()
            .filter(entry -> !nextByKey.containsKey(entry.getKey()))
            .map(entry ->
                toTemplateDimensionChange(entry.getKey(), entry.getValue(), ImmutableList.of()));

    return Stream.concat(addedOrModified, removed).collect(toImmutableList());
  }

  private static TemplateDimensionChange toTemplateDimensionChange(
      DimensionKey key, List<String> previousValues, List<String> nextValues) {
    ImmutableList<String> normalizedPrev = BatchDeviceConfigUtil.normalizeValues(previousValues);
    ImmutableList<String> normalizedNext = BatchDeviceConfigUtil.normalizeValues(nextValues);
    ImmutableSet<String> prevSet = ImmutableSet.copyOf(normalizedPrev);
    ImmutableSet<String> nextSet = ImmutableSet.copyOf(normalizedNext);
    return TemplateDimensionChange.newBuilder()
        .setName(key.name())
        .setDimensionList(key.dimensionList())
        .addAllKeptValues(
            normalizedPrev.stream().filter(nextSet::contains).collect(toImmutableList()))
        .addAllRemovedValues(
            normalizedPrev.stream().filter(v -> !nextSet.contains(v)).collect(toImmutableList()))
        .addAllAddedValues(
            normalizedNext.stream().filter(v -> !prevSet.contains(v)).collect(toImmutableList()))
        .build();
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
