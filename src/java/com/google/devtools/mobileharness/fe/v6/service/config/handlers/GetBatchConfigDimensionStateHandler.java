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
import static java.util.Comparator.comparing;
import static java.util.Comparator.comparingInt;
import static java.util.stream.Collectors.groupingBy;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.fe.v6.service.config.ats.AtsConfigSupport;
import com.google.devtools.mobileharness.fe.v6.service.config.ats.AtsConfigSupport.AtsDeviceConfigEntry;
import com.google.devtools.mobileharness.fe.v6.service.config.ats.AtsConfigSupport.ControllerDevicesSnapshot;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchDeviceConfigHelper.DeviceEvaluation;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigUtil;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchDimensionValueGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigBlockedGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionValueSuggestion;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigDimensionStateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigDimensionStateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDimensionValueSuggestionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDimensionValueSuggestionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ReadOnlyDevice;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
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

  private record DeviceValues(String deviceId, String hostName, ImmutableList<String> values) {}

  private final BatchDeviceConfigHelper batchDeviceConfigHelper;
  private final AtsConfigSupport atsConfigSupport;
  private final ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  private final BatchDeviceConfigPolicy policy;
  private final ConfigurationProvider configurationProvider;
  private final GetDimensionValueSuggestionsHandler getDimensionValueSuggestionsHandler;
  private final Environment environment;
  private final ListeningExecutorService executor;

  @Inject
  GetBatchConfigDimensionStateHandler(
      BatchDeviceConfigHelper batchDeviceConfigHelper,
      AtsConfigSupport atsConfigSupport,
      ConfigServiceCapabilityFactory configServiceCapabilityFactory,
      BatchDeviceConfigPolicy policy,
      ConfigurationProvider configurationProvider,
      GetDimensionValueSuggestionsHandler getDimensionValueSuggestionsHandler,
      Environment environment,
      ListeningExecutorService executor) {
    this.batchDeviceConfigHelper = batchDeviceConfigHelper;
    this.atsConfigSupport = atsConfigSupport;
    this.configServiceCapabilityFactory = configServiceCapabilityFactory;
    this.policy = policy;
    this.configurationProvider = configurationProvider;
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
            .or(() -> AtsConfigSupport.checkDeviceTargetCount(request.getDevicesList()));
    if (invalidReason.isPresent()) {
      return immediateFailedFuture(FeServiceException.invalidArgument(invalidReason.get()));
    }

    if (environment.isAts()) {
      return getAtsState(request.getDevicesList(), dimensionName, dimensionList);
    }
    return get1pState(request.getDevicesList(), username, dimensionName, dimensionList);
  }

  private ListenableFuture<GetBatchConfigDimensionStateResponse> getAtsState(
      List<DeviceTarget> rawDevices, String dimensionName, DimensionList dimensionList) {
    ImmutableList<DeviceTarget> targets = AtsConfigSupport.distinctTargets(rawDevices);
    Optional<DeviceTarget> invalidTarget =
        targets.stream()
            .filter(target -> !BatchDeviceConfigUtil.isValidDeviceUuid(target.getDeviceId()))
            .findFirst();
    if (invalidTarget.isPresent()) {
      return immediateFailedFuture(
          FeServiceException.invalidArgument(
              String.format("Invalid device ID: %s", invalidTarget.get().getDeviceId())));
    }

    ListenableFuture<ControllerDevicesSnapshot> snapshotFuture =
        atsConfigSupport.loadControllerDevicesSnapshot();
    ListenableFuture<ImmutableList<String>> templateValuesFuture =
        loadTemplateValues(dimensionName, dimensionList);

    return Futures.whenAllSucceed(snapshotFuture, templateValuesFuture)
        .call(
            () ->
                buildAtsResponse(
                    targets,
                    Futures.getDone(snapshotFuture),
                    Futures.getDone(templateValuesFuture),
                    dimensionName,
                    dimensionList),
            executor);
  }

  private ListenableFuture<GetBatchConfigDimensionStateResponse> get1pState(
      List<DeviceTarget> rawDevices,
      Optional<String> username,
      String dimensionName,
      DimensionList dimensionList) {
    ListenableFuture<ImmutableList<DeviceEvaluation>> selectedEvaluationsFuture =
        batchDeviceConfigHelper.evaluateDevices(rawDevices, username);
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
                build1pResponse(
                    Futures.getDone(selectedEvaluationsFuture),
                    Futures.getDone(labInfoSuggestionsFuture),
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

  private static GetBatchConfigDimensionStateResponse buildAtsResponse(
      ImmutableList<DeviceTarget> targets,
      ControllerDevicesSnapshot snapshot,
      ImmutableList<String> templateValues,
      String dimensionName,
      DimensionList dimensionList) {
    ImmutableList<DeviceTarget> snapshotTargets =
        snapshot.devices().stream()
            .map(GetBatchConfigDimensionStateHandler::toDeviceTarget)
            .collect(toImmutableList());
    ImmutableList<AtsDeviceConfigEntry> selectedEntries =
        AtsConfigSupport.resolveAndValidateTargets(targets, snapshotTargets).stream()
            .map(target ->
                AtsConfigSupport.findDevice(snapshot, target.getDeviceId(), target.getHostName())
                    .orElseThrow(() ->
                        FeServiceException.notFound(
                            String.format("Device not found: %s", target.getDeviceId()))))
            .distinct()
            .collect(toImmutableList());

    ImmutableSet<DeviceTarget> selectedTargets =
        selectedEntries.stream()
            .map(GetBatchConfigDimensionStateHandler::toDeviceTarget)
            .collect(toImmutableSet());

    ImmutableMap<ImmutableList<String>, ValueCount> otherCountsByCanon =
        snapshot.devices().stream()
            .filter(entry -> !selectedTargets.contains(toDeviceTarget(entry)))
            .map(entry ->
                BatchDeviceConfigUtil.normalizeValues(
                    AtsConfigSupport.configuredValues(entry, dimensionName, dimensionList)))
            .filter(values -> !values.isEmpty())
            .collect(
                groupingBy(
                    BatchDeviceConfigUtil::canonicalizeValues,
                    LinkedHashMap::new,
                    toImmutableList()))
            .entrySet()
            .stream()
            .collect(
                toImmutableMap(
                    Map.Entry::getKey,
                    entry -> new ValueCount(entry.getValue().get(0), entry.getValue().size())));

    ImmutableList<DeviceValues> selectedDevices =
        selectedEntries.stream()
            .map(entry ->
                new DeviceValues(
                    entry.deviceId(),
                    entry.hostName(),
                    BatchDeviceConfigUtil.normalizeValues(
                        AtsConfigSupport.configuredValues(entry, dimensionName, dimensionList))))
            .collect(toImmutableList());

    return buildResponse(
        selectedDevices,
        ImmutableList.of(),
        ImmutableList.of(),
        templateValues,
        otherCountsByCanon);
  }

  private GetBatchConfigDimensionStateResponse build1pResponse(
      List<DeviceEvaluation> selectedEvaluations,
      GetDimensionValueSuggestionsResponse labInfoSuggestions,
      String dimensionName,
      DimensionList dimensionList) {
    ImmutableList<DeviceEvaluation> distinctEvaluations =
        selectedEvaluations.stream().distinct().collect(toImmutableList());
    ImmutableList<DeviceValues> writable =
        distinctEvaluations.stream()
            .filter(DeviceEvaluation::writable)
            .map(evaluation ->
                new DeviceValues(
                    evaluation.deviceId(),
                    evaluation.hostName(),
                    normalizedValues(evaluation, dimensionName, dimensionList)))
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

    ImmutableMap<ImmutableList<String>, ValueCount> otherCountsByCanon =
        extractFleetCountsFromLabInfo(labInfoSuggestions);

    return buildResponse(
        writable, readOnlyDevices, blockedGroups, ImmutableList.of(), otherCountsByCanon);
  }

  /**
   * Maps cached LabInfo-reported fleet counts without subtracting configured {@code DeviceConfig}
   * counts from the selection, because LabInfo counts are reported dimensions cached for up to 5
   * minutes and can differ from configured values. Values already in {@code groups} are excluded in
   * {@link #buildResponse}.
   */
  private static ImmutableMap<ImmutableList<String>, ValueCount> extractFleetCountsFromLabInfo(
      GetDimensionValueSuggestionsResponse suggestionsResponse) {
    return suggestionsResponse.getCandidateValuesList().stream()
        .map(candidate -> {
          ImmutableList<String> normalized =
              BatchDeviceConfigUtil.normalizeValues(candidate.getValuesList());
          return Map.entry(
              BatchDeviceConfigUtil.canonicalizeValues(normalized),
              new ValueCount(normalized, candidate.getDeviceCount()));
        })
        .filter(entry -> !entry.getKey().isEmpty())
        .collect(toImmutableMap(Map.Entry::getKey, Map.Entry::getValue, (first, second) -> first));
  }

  private static GetBatchConfigDimensionStateResponse buildResponse(
      ImmutableList<DeviceValues> updatableDevices,
      ImmutableList<ReadOnlyDevice> readOnlyDevices,
      ImmutableList<ConfigBlockedGroup> blockedGroups,
      ImmutableList<String> templateValues,
      ImmutableMap<ImmutableList<String>, ValueCount> otherCountsByCanon) {
    ImmutableList<String> templateCanon = BatchDeviceConfigUtil.canonicalizeValues(templateValues);
    Map<ImmutableList<String>, ImmutableList<DeviceValues>> groupsByCanon =
        updatableDevices.stream()
            .collect(
                groupingBy(
                    device -> BatchDeviceConfigUtil.canonicalizeValues(device.values()),
                    LinkedHashMap::new,
                    toImmutableList()));

    ImmutableList<BatchDimensionValueGroup> groups =
        groupsByCanon.entrySet().stream()
            .map(entry -> toValueGroup(entry.getKey(), entry.getValue(), templateCanon))
            .sorted(VALUE_GROUP_ORDER)
            .collect(toImmutableList());

    GetBatchConfigDimensionStateResponse.Builder response =
        GetBatchConfigDimensionStateResponse.newBuilder()
            .addAllGroups(groups)
            .addAllReadOnlyDevices(readOnlyDevices)
            .addAllBlockedGroups(blockedGroups);

    if (!templateCanon.isEmpty() && !groupsByCanon.containsKey(templateCanon)) {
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
                !groupsByCanon.containsKey(entry.getKey()) && !entry.getKey().equals(templateCanon))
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
      ImmutableList<String> canon, List<DeviceValues> group, ImmutableList<String> templateCanon) {
    return BatchDimensionValueGroup.newBuilder()
        .addAllValues(group.get(0).values())
        .setMatchesTemplate(!templateCanon.isEmpty() && canon.equals(templateCanon))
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

  private static ImmutableList<String> normalizedValues(
      DeviceEvaluation evaluation, String dimensionName, DimensionList dimensionList) {
    return BatchDeviceConfigUtil.normalizeValues(
        BatchDeviceConfigUtil.getDimensionValues(
            evaluation.effectiveDeviceConfig().getBasicConfig(), dimensionName, dimensionList));
  }

  private static DeviceTarget toDeviceTarget(AtsDeviceConfigEntry entry) {
    return DeviceTarget.newBuilder()
        .setDeviceId(entry.deviceId())
        .setHostName(entry.hostName())
        .build();
  }
}
