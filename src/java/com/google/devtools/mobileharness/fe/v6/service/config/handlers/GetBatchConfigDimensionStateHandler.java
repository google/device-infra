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
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static com.google.common.primitives.Booleans.falseFirst;
import static com.google.common.primitives.Booleans.trueFirst;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;
import static java.util.Comparator.comparing;
import static java.util.Comparator.comparingInt;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Lists;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchDeviceConfigHelper.DeviceEvaluation;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigUtil;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchDimensionSharedValues;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchDimensionValueGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchDimensionValueGroups;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionValueSuggestion;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigDimensionStateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigDimensionStateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDimensionValueSuggestionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDimensionValueSuggestionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ReadOnlyDevice;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Handler for the GetBatchConfigDimensionState RPC. */
@Singleton
public final class GetBatchConfigDimensionStateHandler {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /**
   * Non-empty groups first (template match first, then larger groups first, then values order), and
   * the group without the dimension last.
   */
  private static final Comparator<BatchDimensionValueGroup> VALUE_GROUP_ORDER =
      comparing((BatchDimensionValueGroup group) -> group.getValuesList().isEmpty(), falseFirst())
          .thenComparing(BatchDimensionValueGroup::getMatchesTemplate, trueFirst())
          .thenComparing(comparingInt(BatchDimensionValueGroup::getDevicesCount).reversed())
          .thenComparing(group -> String.join(",", group.getValuesList()));

  /** Value-sets used on more other devices first, then in the order of their values. */
  private static final Comparator<DimensionValueSuggestion> SUGGESTION_ORDER =
      comparingInt(DimensionValueSuggestion::getUsedOnOtherDevicesCount)
          .reversed()
          .thenComparing(suggestion -> String.join(",", suggestion.getValuesList()));

  private record ValueCount(ImmutableList<String> values, int count) {}

  private final BatchDeviceConfigHelper batchDeviceConfigHelper;
  private final ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  private final BatchDeviceConfigPolicy policy;
  private final ConfigurationProvider configurationProvider;
  private final LabInfoProvider labInfoProvider;
  private final GetDimensionValueSuggestionsHandler getDimensionValueSuggestionsHandler;
  private final Environment environment;
  private final ListeningExecutorService executor;

  @Inject
  GetBatchConfigDimensionStateHandler(
      BatchDeviceConfigHelper batchDeviceConfigHelper,
      ConfigServiceCapabilityFactory configServiceCapabilityFactory,
      BatchDeviceConfigPolicy policy,
      ConfigurationProvider configurationProvider,
      LabInfoProvider labInfoProvider,
      GetDimensionValueSuggestionsHandler getDimensionValueSuggestionsHandler,
      Environment environment,
      ListeningExecutorService executor) {
    this.batchDeviceConfigHelper = batchDeviceConfigHelper;
    this.configServiceCapabilityFactory = configServiceCapabilityFactory;
    this.policy = policy;
    this.configurationProvider = configurationProvider;
    this.labInfoProvider = labInfoProvider;
    this.getDimensionValueSuggestionsHandler = getDimensionValueSuggestionsHandler;
    this.environment = environment;
    this.executor = executor;
  }

  public ListenableFuture<GetBatchConfigDimensionStateResponse> getBatchConfigDimensionState(
      GetBatchConfigDimensionStateRequest request, Optional<String> username) {
    logger.atInfo().log(
        "GetBatchConfigDimensionStateRequest: %d devices, dimension=%s, list=%s",
        request.getDevicesCount(), request.getDimensionName(), request.getDimensionList());

    try {
      configServiceCapabilityFactory.create(UniverseScope.SELF).checkConfigServiceAvailability();
    } catch (UnsupportedOperationException e) {
      return immediateFailedFuture(FeServiceException.failedPrecondition(e.getMessage()));
    }

    String dimensionName = BatchDeviceConfigUtil.cleanDimensionName(request.getDimensionName());
    DimensionList dimensionList = request.getDimensionList();
    Optional<String> invalidReason =
        BatchDeviceConfigUtil.checkDimensionTarget(dimensionName, dimensionList, policy)
            .or(() -> BatchDeviceConfigHelper.checkDeviceTargetCount(request.getDevicesList()));
    if (invalidReason.isPresent()) {
      return immediateFailedFuture(FeServiceException.invalidArgument(invalidReason.get()));
    }

    ListenableFuture<ImmutableList<DeviceEvaluation>> selectedEvaluationsFuture =
        batchDeviceConfigHelper.evaluateDevices(request.getDevicesList(), username);
    ListenableFuture<ImmutableList<String>> templateValuesFuture =
        environment.isAts()
            ? loadTemplateValues(dimensionName, dimensionList)
            : immediateFuture(ImmutableList.of());
    ListenableFuture<ImmutableMap<ImmutableList<String>, ValueCount>> otherCountsFuture =
        loadOtherDeviceCounts(selectedEvaluationsFuture, dimensionName, dimensionList);

    return Futures.whenAllSucceed(
            selectedEvaluationsFuture, templateValuesFuture, otherCountsFuture)
        .call(
            () ->
                buildResponse(
                    Futures.getDone(selectedEvaluationsFuture),
                    Futures.getDone(templateValuesFuture),
                    Futures.getDone(otherCountsFuture),
                    dimensionName,
                    dimensionList),
            executor);
  }

  private ListenableFuture<ImmutableList<String>> loadTemplateValues(
      String dimensionName, DimensionList dimensionList) {
    return FluentFuture.from(configurationProvider.getGlobalConfig(UniverseScope.SELF))
        .transform(
            result ->
                result
                    .config()
                    .map(global ->
                        BatchDeviceConfigUtil.normalizeValues(
                            BatchDeviceConfigUtil.getDimensionValues(
                                global.getDeviceConfigTemplate(), dimensionName, dimensionList)))
                    .orElse(ImmutableList.of()),
            executor)
        .catching(
            Throwable.class,
            t -> {
              logger.atWarning().withCause(t).log(
                  "Failed to load device config template for dimension %s", dimensionName);
              return ImmutableList.of();
            },
            executor);
  }

  private ListenableFuture<ImmutableMap<ImmutableList<String>, ValueCount>> loadOtherDeviceCounts(
      ListenableFuture<ImmutableList<DeviceEvaluation>> selectedEvaluationsFuture,
      String dimensionName,
      DimensionList dimensionList) {
    if (policy.discoverFleetDimensionsFromDeviceConfigs()) {
      ListenableFuture<ImmutableList<DeviceTarget>> controllerDevicesFuture =
          loadControllerDevices();
      return Futures.whenAllSucceed(selectedEvaluationsFuture, controllerDevicesFuture)
          .callAsync(
              () ->
                  loadOtherDeviceCountsFromConfigs(
                      Futures.getDone(selectedEvaluationsFuture),
                      Futures.getDone(controllerDevicesFuture),
                      dimensionName,
                      dimensionList),
              executor);
    }

    ListenableFuture<GetDimensionValueSuggestionsResponse> labInfoSuggestionsFuture =
        FluentFuture.from(
                getDimensionValueSuggestionsHandler.getDimensionValueSuggestions(
                    GetDimensionValueSuggestionsRequest.newBuilder()
                        .setDimensionName(dimensionName)
                        .setDimensionList(dimensionList)
                        .build()))
            .catching(
                Throwable.class,
                t -> {
                  logger.atWarning().withCause(t).log(
                      "Failed to load cached value suggestions for dimension %s", dimensionName);
                  return GetDimensionValueSuggestionsResponse.getDefaultInstance();
                },
                executor);
    return Futures.whenAllSucceed(selectedEvaluationsFuture, labInfoSuggestionsFuture)
        .call(
            () ->
                computeOtherDeviceCountsFromLabInfo(
                    Futures.getDone(selectedEvaluationsFuture),
                    Futures.getDone(labInfoSuggestionsFuture),
                    dimensionName,
                    dimensionList),
            executor);
  }

  private ListenableFuture<ImmutableList<DeviceTarget>> loadControllerDevices() {
    return FluentFuture.from(
            labInfoProvider.getLabInfoAsync(
                GetLabInfoRequest.getDefaultInstance(), UniverseScope.SELF))
        .transform(GetBatchConfigDimensionStateHandler::extractControllerDevices, executor)
        .catching(
            Throwable.class,
            t -> {
              logger.atWarning().withCause(t).log(
                  "Failed to list controller devices for dimension value suggestions");
              return ImmutableList.of();
            },
            executor);
  }

  private ListenableFuture<ImmutableMap<ImmutableList<String>, ValueCount>>
      loadOtherDeviceCountsFromConfigs(
          ImmutableList<DeviceEvaluation> selectedEvaluations,
          ImmutableList<DeviceTarget> controllerDevices,
          String dimensionName,
          DimensionList dimensionList) {
    ImmutableSet<DeviceTarget> selectedResolved =
        selectedEvaluations.stream()
            .map(GetBatchConfigDimensionStateHandler::toDeviceTarget)
            .collect(toImmutableSet());
    ImmutableList<DeviceTarget> otherDevices =
        controllerDevices.stream()
            .filter(target -> !selectedResolved.contains(target))
            .collect(toImmutableList());
    if (otherDevices.isEmpty()) {
      return immediateFuture(ImmutableMap.of());
    }
    return FluentFuture.from(evaluateAllDevices(otherDevices))
        .transform(
            evaluations -> aggregateEffectiveValueCounts(evaluations, dimensionName, dimensionList),
            executor)
        .catching(
            Throwable.class,
            t -> {
              logger.atWarning().withCause(t).log(
                  "Failed to evaluate non-selected controller devices for dimension %s",
                  dimensionName);
              return ImmutableMap.of();
            },
            executor);
  }

  private ListenableFuture<ImmutableList<DeviceEvaluation>> evaluateAllDevices(
      List<DeviceTarget> devices) {
    ListenableFuture<ImmutableList<DeviceEvaluation>> result = immediateFuture(ImmutableList.of());
    for (List<DeviceTarget> chunk :
        Lists.partition(devices, BatchDeviceConfigHelper.MAX_BATCH_DEVICE_IDS)) {
      result =
          Futures.transformAsync(
              result,
              accumulated ->
                  Futures.transform(
                      batchDeviceConfigHelper.evaluateDevices(chunk, Optional.empty()),
                      chunkEvals ->
                          ImmutableList.<DeviceEvaluation>builder()
                              .addAll(accumulated)
                              .addAll(chunkEvals)
                              .build(),
                      directExecutor()),
              directExecutor());
    }
    return result;
  }

  private static ImmutableList<DeviceTarget> extractControllerDevices(GetLabInfoResponse response) {
    return response.getLabQueryResult().getLabView().getLabDataList().stream()
        .flatMap(labData -> {
          String labHost = labData.getLabInfo().getLabLocator().getHostName().trim();
          return labData.getDeviceList().getDeviceInfoList().stream()
              .filter(DeviceInfo::hasDeviceLocator)
              .map(info -> {
                String deviceId = info.getDeviceLocator().getId();
                String deviceHost = info.getDeviceLocator().getLabLocator().getHostName().trim();
                return DeviceTarget.newBuilder()
                    .setDeviceId(deviceId)
                    .setHostName(deviceHost.isEmpty() ? labHost : deviceHost)
                    .build();
              });
        })
        .filter(target -> !target.getDeviceId().isEmpty())
        .distinct()
        .collect(toImmutableList());
  }

  private static ImmutableMap<ImmutableList<String>, ValueCount> aggregateEffectiveValueCounts(
      List<DeviceEvaluation> evaluations, String dimensionName, DimensionList dimensionList) {
    return evaluations.stream()
        .map(evaluation -> normalizedValues(evaluation, dimensionName, dimensionList))
        .filter(values -> !values.isEmpty())
        .collect(
            groupingBy(
                BatchDeviceConfigUtil::canonicalizeValues, LinkedHashMap::new, toImmutableList()))
        .entrySet()
        .stream()
        .collect(
            toImmutableMap(
                Map.Entry::getKey,
                entry -> new ValueCount(entry.getValue().get(0), entry.getValue().size())));
  }

  private static ImmutableMap<ImmutableList<String>, ValueCount>
      computeOtherDeviceCountsFromLabInfo(
          List<DeviceEvaluation> selectedEvaluations,
          GetDimensionValueSuggestionsResponse suggestionsResponse,
          String dimensionName,
          DimensionList dimensionList) {
    Map<ImmutableList<String>, Long> selectedCountsByCanon =
        selectedEvaluations.stream()
            .map(evaluation -> normalizedValues(evaluation, dimensionName, dimensionList))
            .filter(values -> !values.isEmpty())
            .map(BatchDeviceConfigUtil::canonicalizeValues)
            .collect(groupingBy(identity(), counting()));
    return suggestionsResponse.getCandidateValuesList().stream()
        .map(candidate -> {
          ImmutableList<String> normalized =
              BatchDeviceConfigUtil.normalizeValues(candidate.getValuesList());
          ImmutableList<String> canon = BatchDeviceConfigUtil.canonicalizeValues(normalized);
          int selectedCount = Math.toIntExact(selectedCountsByCanon.getOrDefault(canon, 0L));
          return Map.entry(
              canon, new ValueCount(normalized, candidate.getDeviceCount() - selectedCount));
        })
        .filter(entry -> !entry.getKey().isEmpty() && entry.getValue().count() > 0)
        .collect(toImmutableMap(Map.Entry::getKey, Map.Entry::getValue, (first, second) -> first));
  }

  private static GetBatchConfigDimensionStateResponse buildResponse(
      List<DeviceEvaluation> selectedEvaluations,
      ImmutableList<String> templateValues,
      ImmutableMap<ImmutableList<String>, ValueCount> otherCountsByCanon,
      String dimensionName,
      DimensionList dimensionList) {
    ImmutableList<DeviceEvaluation> writable =
        selectedEvaluations.stream().filter(DeviceEvaluation::writable).collect(toImmutableList());
    ImmutableList<ReadOnlyDevice> readOnlyDevices =
        selectedEvaluations.stream()
            .filter(evaluation -> !evaluation.writable())
            .map(evaluation ->
                ReadOnlyDevice.newBuilder()
                    .setDeviceId(evaluation.deviceId())
                    .setHostName(evaluation.hostName())
                    .setReadOnlyReason(evaluation.readOnlyReason())
                    .build())
            .collect(toImmutableList());

    ImmutableList<String> templateCanon = BatchDeviceConfigUtil.canonicalizeValues(templateValues);
    Map<ImmutableList<String>, ImmutableList<DeviceEvaluation>> writableByCanon =
        writable.stream()
            .collect(
                groupingBy(
                    evaluation ->
                        BatchDeviceConfigUtil.canonicalizeValues(
                            normalizedValues(evaluation, dimensionName, dimensionList)),
                    LinkedHashMap::new,
                    toImmutableList()));

    GetBatchConfigDimensionStateResponse.Builder response =
        GetBatchConfigDimensionStateResponse.newBuilder()
            .setCanRemove(writableByCanon.keySet().stream().anyMatch(canon -> !canon.isEmpty()))
            .addAllReadOnlyDevices(readOnlyDevices);

    if (writableByCanon.size() == 1) {
      Map.Entry<ImmutableList<String>, ImmutableList<DeviceEvaluation>> single =
          writableByCanon.entrySet().iterator().next();
      ImmutableList<String> values =
          normalizedValues(single.getValue().get(0), dimensionName, dimensionList);
      response.setSharedValues(
          BatchDimensionSharedValues.newBuilder()
              .addAllValues(values)
              .setMatchesTemplate(!templateCanon.isEmpty() && single.getKey().equals(templateCanon))
              .setDeviceCount(single.getValue().size())
              .build());
    } else if (writableByCanon.size() > 1) {
      ImmutableList<BatchDimensionValueGroup> groups =
          writableByCanon.entrySet().stream()
              .map(entry ->
                  toValueGroup(
                      entry.getKey(),
                      entry.getValue(),
                      templateCanon,
                      dimensionName,
                      dimensionList))
              .sorted(VALUE_GROUP_ORDER)
              .collect(toImmutableList());
      response.setValueGroups(BatchDimensionValueGroups.newBuilder().addAllGroups(groups).build());
    }

    if (!templateCanon.isEmpty() && !writableByCanon.containsKey(templateCanon)) {
      ValueCount templateOtherCount = otherCountsByCanon.get(templateCanon);
      response.setTemplateSuggestion(
          DimensionValueSuggestion.newBuilder()
              .addAllValues(templateValues)
              .setUsedOnOtherDevicesCount(
                  templateOtherCount == null ? 0 : templateOtherCount.count())
              .build());
    }

    ImmutableList<DimensionValueSuggestion> otherSuggestions =
        otherCountsByCanon.entrySet().stream()
            .filter(entry ->
                !writableByCanon.containsKey(entry.getKey())
                    && !entry.getKey().equals(templateCanon))
            .map(entry ->
                DimensionValueSuggestion.newBuilder()
                    .addAllValues(entry.getValue().values())
                    .setUsedOnOtherDevicesCount(entry.getValue().count())
                    .build())
            .sorted(SUGGESTION_ORDER)
            .collect(toImmutableList());

    return response.addAllOtherValueSuggestions(otherSuggestions).build();
  }

  private static BatchDimensionValueGroup toValueGroup(
      ImmutableList<String> canon,
      List<DeviceEvaluation> group,
      ImmutableList<String> templateCanon,
      String dimensionName,
      DimensionList dimensionList) {
    ImmutableList<String> values = normalizedValues(group.get(0), dimensionName, dimensionList);
    return BatchDimensionValueGroup.newBuilder()
        .addAllValues(values)
        .setMatchesTemplate(!templateCanon.isEmpty() && canon.equals(templateCanon))
        .setHostCount(
            (int)
                group.stream()
                    .map(DeviceEvaluation::hostName)
                    .filter(host -> !host.isEmpty())
                    .distinct()
                    .count())
        .addAllDevices(
            group.stream()
                .map(GetBatchConfigDimensionStateHandler::toDeviceTarget)
                .collect(toImmutableList()))
        .build();
  }

  private static ImmutableList<String> normalizedValues(
      DeviceEvaluation evaluation, String dimensionName, DimensionList dimensionList) {
    return BatchDeviceConfigUtil.normalizeValues(
        BatchDeviceConfigUtil.getDimensionValues(
            evaluation.effectiveDeviceConfig().getBasicConfig(), dimensionName, dimensionList));
  }

  private static DeviceTarget toDeviceTarget(DeviceEvaluation evaluation) {
    return DeviceTarget.newBuilder()
        .setDeviceId(evaluation.deviceId())
        .setHostName(evaluation.hostName())
        .build();
  }
}
