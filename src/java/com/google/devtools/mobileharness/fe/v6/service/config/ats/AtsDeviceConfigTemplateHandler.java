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
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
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
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsDeviceConfigTemplate;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsTemplateApplyDeviceEntry;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsTemplateDeviceDimensionChange;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsTemplateDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsTemplateDimensionChange;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfigChangeStatus;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewDeviceConfigTemplateApplyRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewDeviceConfigTemplateApplyResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigResult;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.inject.Singleton;

/**
 * Handler for controller-wide ATS device config template RPCs ({@code GetDeviceConfigTemplate},
 * {@code UpdateDeviceConfigTemplate}, {@code PreviewDeviceConfigTemplateApply}, and {@code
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
              ConfigResult<GlobalConfig> globalResult = Futures.getDone(globalFuture);
              ControllerDevicesSnapshot snapshot = Futures.getDone(snapshotFuture);
              ImmutableList<AtsTemplateDimension> rawDimensions =
                  extractDimensionsFromGlobalResult(globalResult);
              ImmutableList<AtsTemplateDimension> decorated =
                  AtsConfigSupport.decorateWithDifferingCounts(rawDimensions, snapshot);
              int differingDeviceCount =
                  AtsConfigSupport.countDistinctDifferingDevices(rawDimensions, snapshot);
              return GetDeviceConfigTemplateResponse.newBuilder()
                  .setDeviceConfigTemplate(
                      AtsDeviceConfigTemplate.newBuilder().addAllDimensions(decorated))
                  .addAllCuratedDimensions(policy.getCuratedDimensions())
                  .addAllCandidateKeys(
                      AtsConfigSupport.countCandidateKeys(
                          snapshot.configByDeviceId().values(), policy))
                  .addAllSystemDimensionNames(
                      AtsConfigSupport.getBlockedSystemDimensionNames(policy))
                  .setDeviceCount(snapshot.devices().size())
                  .setDifferingDeviceCount(differingDeviceCount)
                  .build();
            },
            executor);
  }

  public ListenableFuture<UpdateDeviceConfigTemplateResponse> updateDeviceConfigTemplate(
      UpdateDeviceConfigTemplateRequest request) {
    logger.atInfo().log(
        "UpdateDeviceConfigTemplateRequest: %d dimensions",
        request.getDeviceConfigTemplate().getDimensionsCount());
    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }

    ImmutableList<AtsTemplateDimension> newDimensions;
    try {
      newDimensions =
          AtsConfigSupport.normalizeAndValidateTemplateDimensions(
              request.getDeviceConfigTemplate().getDimensionsList(), policy);
    } catch (FeServiceException e) {
      return immediateFailedFuture(e);
    }

    return FluentFuture.from(configurationProvider.getGlobalConfig(UniverseScope.SELF))
        .transformAsync(
            existingResult -> {
              GlobalConfig existingGlobal =
                  existingResult.config().orElse(GlobalConfig.getDefaultInstance());
              ImmutableList<AtsTemplateDimension> previousDimensions =
                  AtsConfigSupport.extractTemplateDimensions(
                      existingGlobal.getDeviceConfigTemplate());
              ImmutableList<AtsTemplateDimensionChange> changes =
                  computeTemplateChanges(previousDimensions, newDimensions);

              ListenableFuture<Void> persistFuture =
                  persistTemplateUpdate(existingGlobal, newDimensions);
              return Futures.whenAllSucceed(persistFuture)
                  .callAsync(
                      () ->
                          Futures.transform(
                              support.loadControllerDevicesSnapshot(),
                              snapshot -> {
                                ImmutableList<AtsTemplateDimension> decorated =
                                    AtsConfigSupport.decorateWithDifferingCounts(
                                        newDimensions, snapshot);
                                return UpdateDeviceConfigTemplateResponse.newBuilder()
                                    .setDeviceConfigTemplate(
                                        AtsDeviceConfigTemplate.newBuilder()
                                            .addAllDimensions(decorated))
                                    .addAllChanges(changes)
                                    .setChangeDifferingDeviceCount(
                                        AtsConfigSupport.countDistinctChangeDifferingDevices(
                                            changes, snapshot))
                                    .setDifferingDeviceCount(
                                        AtsConfigSupport.countDistinctDifferingDevices(
                                            newDimensions, snapshot))
                                    .build();
                              },
                              executor),
                      executor);
            },
            executor);
  }

  public ListenableFuture<PreviewDeviceConfigTemplateApplyResponse>
      previewDeviceConfigTemplateApply(PreviewDeviceConfigTemplateApplyRequest request) {
    logger.atInfo().log(
        "PreviewDeviceConfigTemplateApplyRequest: %d changes, differingOnly=%s",
        request.getChangesCount(), request.getDifferingOnly());
    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }

    ImmutableList<AtsTemplateDimensionChange> normalizedChanges;
    try {
      normalizedChanges =
          AtsConfigSupport.normalizeAndValidateTemplateChanges(request.getChangesList(), policy);
    } catch (FeServiceException e) {
      return immediateFailedFuture(e);
    }

    ListenableFuture<ConfigResult<GlobalConfig>> globalFuture =
        configurationProvider.getGlobalConfig(UniverseScope.SELF);
    ListenableFuture<ControllerDevicesSnapshot> snapshotFuture =
        support.loadControllerDevicesSnapshot();

    return Futures.whenAllSucceed(globalFuture, snapshotFuture)
        .callAsync(
            () -> {
              ConfigResult<GlobalConfig> globalResult = Futures.getDone(globalFuture);
              ControllerDevicesSnapshot snapshot = Futures.getDone(snapshotFuture);
              ImmutableList<AtsTemplateDimension> decoratedTemplate =
                  AtsConfigSupport.decorateWithDifferingCounts(
                      extractDimensionsFromGlobalResult(globalResult), snapshot);

              return Futures.transform(
                  support.evaluateAllDevices(snapshot.devices()),
                  evaluations ->
                      buildPreviewResponse(
                          decoratedTemplate,
                          normalizedChanges,
                          evaluations,
                          request.getDifferingOnly()),
                  executor);
            },
            executor);
  }

  public ListenableFuture<ApplyDeviceConfigTemplateResponse> applyDeviceConfigTemplate(
      ApplyDeviceConfigTemplateRequest request) {
    logger.atInfo().log(
        "ApplyDeviceConfigTemplateRequest: %d devices, %d changes",
        request.getDevicesCount(), request.getChangesCount());
    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }

    ImmutableList<AtsTemplateDimensionChange> normalizedChanges;
    try {
      normalizedChanges =
          AtsConfigSupport.normalizeAndValidateTemplateChanges(request.getChangesList(), policy);
    } catch (FeServiceException e) {
      return immediateFailedFuture(e);
    }

    Optional<String> deviceCountError =
        BatchDeviceConfigHelper.checkDeviceTargetCount(request.getDevicesList());
    if (deviceCountError.isPresent()) {
      return immediateFailedFuture(FeServiceException.invalidArgument(deviceCountError.get()));
    }

    return FluentFuture.from(
            batchDeviceConfigHelper.evaluateDevices(request.getDevicesList(), Optional.empty()))
        .transformAsync(
            evaluations ->
                Futures.transformAsync(
                    batchDeviceConfigHelper.commitDeviceConfigUpdates(
                        evaluations,
                        existingConfig -> {
                          DeviceCompositeDimension updatedComposite =
                              existingConfig.getBasicConfig().getCompositeDimension();
                          for (AtsTemplateDimensionChange change : normalizedChanges) {
                            updatedComposite =
                                BatchDeviceConfigUtil.replaceDimensionValues(
                                    updatedComposite,
                                    change.getName(),
                                    change.getDimensionList(),
                                    change.getValuesList());
                          }
                          return existingConfig.toBuilder()
                              .setBasicConfig(
                                  existingConfig.getBasicConfig().toBuilder()
                                      .setCompositeDimension(updatedComposite))
                              .build();
                        },
                        "Failed to apply template changes to device."),
                    errors -> {
                      ImmutableList<String> updatedDeviceIds =
                          evaluations.stream()
                              .filter(DeviceEvaluation::writable)
                              .map(DeviceEvaluation::deviceId)
                              .filter(id -> !errors.containsKey(id))
                              .distinct()
                              .collect(toImmutableList());
                      ListenableFuture<ConfigResult<GlobalConfig>> globalFuture =
                          configurationProvider.getGlobalConfig(UniverseScope.SELF);
                      ListenableFuture<ControllerDevicesSnapshot> snapshotFuture =
                          support.loadControllerDevicesSnapshot();
                      return Futures.whenAllSucceed(globalFuture, snapshotFuture)
                          .call(
                              () -> {
                                ImmutableList<AtsTemplateDimension> savedDims =
                                    extractDimensionsFromGlobalResult(
                                        Futures.getDone(globalFuture));
                                ControllerDevicesSnapshot snapshot =
                                    Futures.getDone(snapshotFuture);
                                ImmutableList<AtsTemplateDimension> decorated =
                                    AtsConfigSupport.decorateWithDifferingCounts(
                                        savedDims, snapshot);
                                return ApplyDeviceConfigTemplateResponse.newBuilder()
                                    .addAllUpdatedDeviceIds(updatedDeviceIds)
                                    .putAllErrors(errors)
                                    .setDeviceConfigTemplate(
                                        AtsDeviceConfigTemplate.newBuilder()
                                            .addAllDimensions(decorated))
                                    .setDifferingDeviceCount(
                                        AtsConfigSupport.countDistinctDifferingDevices(
                                            savedDims, snapshot))
                                    .build();
                              },
                              executor);
                    },
                    executor),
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
      GlobalConfig existingGlobal, ImmutableList<AtsTemplateDimension> newDimensions) {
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
          AtsConfigSupport.toCompositeDimensionFromTemplate(
              existingTemplate.getCompositeDimension(), newDimensions));
    }

    GlobalConfig updatedGlobal =
        existingGlobal.toBuilder().setDeviceConfigTemplate(updatedTemplate).build();
    return configurationProvider.updateGlobalConfig(updatedGlobal, UniverseScope.SELF);
  }

  private static ImmutableList<AtsTemplateDimension> extractDimensionsFromGlobalResult(
      ConfigResult<GlobalConfig> globalResult) {
    return globalResult
        .config()
        .map(global -> AtsConfigSupport.extractTemplateDimensions(global.getDeviceConfigTemplate()))
        .orElse(ImmutableList.of());
  }

  private static ImmutableList<AtsTemplateDimensionChange> computeTemplateChanges(
      List<AtsTemplateDimension> previousDimensions, List<AtsTemplateDimension> newDimensions) {
    ImmutableMap<DimensionKey, ImmutableList<String>> prevByKey =
        previousDimensions.stream()
            .collect(
                toImmutableMap(
                    dim -> new DimensionKey(dim.getName(), dim.getDimensionList()),
                    dim -> ImmutableList.copyOf(dim.getValuesList()),
                    (first, second) -> second));
    ImmutableMap<DimensionKey, ImmutableList<String>> nextByKey =
        newDimensions.stream()
            .collect(
                toImmutableMap(
                    dim -> new DimensionKey(dim.getName(), dim.getDimensionList()),
                    dim -> ImmutableList.copyOf(dim.getValuesList()),
                    (first, second) -> second));

    Stream<AtsTemplateDimensionChange> addedOrModified =
        nextByKey.entrySet().stream()
            .filter(entry -> {
              ImmutableList<String> prevValues =
                  prevByKey.getOrDefault(entry.getKey(), ImmutableList.of());
              return !BatchDeviceConfigUtil.canonicalizeValues(prevValues)
                  .equals(BatchDeviceConfigUtil.canonicalizeValues(entry.getValue()));
            })
            .map(entry ->
                AtsTemplateDimensionChange.newBuilder()
                    .setName(entry.getKey().name())
                    .setDimensionList(entry.getKey().dimensionList())
                    .addAllPreviousValues(
                        prevByKey.getOrDefault(entry.getKey(), ImmutableList.of()))
                    .addAllValues(entry.getValue())
                    .build());

    Stream<AtsTemplateDimensionChange> removed =
        prevByKey.entrySet().stream()
            .filter(entry -> !nextByKey.containsKey(entry.getKey()))
            .map(entry ->
                AtsTemplateDimensionChange.newBuilder()
                    .setName(entry.getKey().name())
                    .setDimensionList(entry.getKey().dimensionList())
                    .addAllPreviousValues(entry.getValue())
                    .build());

    return Stream.concat(addedOrModified, removed).collect(toImmutableList());
  }

  private static PreviewDeviceConfigTemplateApplyResponse buildPreviewResponse(
      ImmutableList<AtsTemplateDimension> decoratedTemplate,
      ImmutableList<AtsTemplateDimensionChange> normalizedChanges,
      List<DeviceEvaluation> evaluations,
      boolean differingOnly) {
    ImmutableList.Builder<AtsTemplateApplyDeviceEntry> entries = ImmutableList.builder();
    int willUpdateCount = 0;
    int preselectedCount = 0;
    int alreadyMatchesCount = 0;
    int readOnlyCount = 0;

    for (DeviceEvaluation evaluation : evaluations) {
      BasicDeviceConfig basicConfig = evaluation.effectiveDeviceConfig().getBasicConfig();
      ImmutableList.Builder<AtsTemplateDeviceDimensionChange> deviceDiffsBuilder =
          ImmutableList.builder();
      boolean allDiffsMatchPrevious = true;

      for (AtsTemplateDimensionChange change : normalizedChanges) {
        ImmutableList<String> currentValues =
            BatchDeviceConfigUtil.getDimensionValues(
                basicConfig, change.getName(), change.getDimensionList());
        ImmutableList<String> currentCanon =
            BatchDeviceConfigUtil.canonicalizeValues(currentValues);
        ImmutableList<String> targetCanon =
            BatchDeviceConfigUtil.canonicalizeValues(change.getValuesList());
        if (!currentCanon.equals(targetCanon)) {
          deviceDiffsBuilder.add(
              AtsTemplateDeviceDimensionChange.newBuilder()
                  .setName(change.getName())
                  .setDimensionList(change.getDimensionList())
                  .addAllCurrentValues(currentValues)
                  .addAllTemplateValues(change.getValuesList())
                  .build());
          ImmutableList<String> previousCanon =
              BatchDeviceConfigUtil.canonicalizeValues(change.getPreviousValuesList());
          if (!currentCanon.equals(previousCanon)) {
            allDiffsMatchPrevious = false;
          }
        }
      }

      ImmutableList<AtsTemplateDeviceDimensionChange> deviceDiffs = deviceDiffsBuilder.build();
      DeviceConfigChangeStatus status;
      boolean preselected = false;
      if (!evaluation.writable()) {
        status = DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY;
        readOnlyCount++;
      } else if (deviceDiffs.isEmpty()) {
        status = DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES;
        alreadyMatchesCount++;
      } else {
        status = DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE;
        willUpdateCount++;
        if (!differingOnly && allDiffsMatchPrevious) {
          preselected = true;
          preselectedCount++;
        }
      }

      if (differingOnly
          && status == DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES) {
        continue;
      }

      entries.add(
          AtsTemplateApplyDeviceEntry.newBuilder()
              .setDeviceId(evaluation.deviceId())
              .setHostName(evaluation.hostName())
              .setStatus(status)
              .setPreselected(preselected)
              .setReadOnlyReason(evaluation.readOnlyReason())
              .addAllChanges(deviceDiffs)
              .build());
    }

    return PreviewDeviceConfigTemplateApplyResponse.newBuilder()
        .setDeviceConfigTemplate(
            AtsDeviceConfigTemplate.newBuilder().addAllDimensions(decoratedTemplate))
        .addAllAppliedChanges(normalizedChanges)
        .addAllDevices(entries.build())
        .setWillUpdateCount(willUpdateCount)
        .setPreselectedCount(preselectedCount)
        .setAlreadyMatchesCount(alreadyMatchesCount)
        .setReadOnlyCount(readOnlyCount)
        .build();
  }
}
