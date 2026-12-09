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
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;
import static java.util.Comparator.comparingInt;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Maps;
import com.google.common.collect.Sets;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigUtil;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetConfigurableDimensionKeysRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetConfigurableDimensionKeysResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetConfigurableDimensionKeysResponse.CandidateDimensionKey;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigurableDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigDimensionKeySuggestionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigDimensionKeySuggestionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigDimensionKeySuggestionsResponse.DimensionKeySuggestion;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Fleet;
import com.google.devtools.mobileharness.fe.v6.service.search.refresh.DimensionCatalogStore;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.DeviceDimensionSummary;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetAllDeviceDimensionsRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.inject.Singleton;

/**
 * Handler for the GetBatchConfigDimensionKeySuggestions and deprecated
 * BatchGetConfigurableDimensionKeys RPCs.
 */
@Singleton
public final class BatchGetConfigurableDimensionKeysHandler {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private final LabInfoProvider labInfoProvider;
  private final ConfigurationProvider configurationProvider;
  private final ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  private final BatchDeviceConfigPolicy policy;
  private final DimensionCatalogStore dimensionCatalogStore;
  private final ListeningExecutorService executor;

  @Inject
  BatchGetConfigurableDimensionKeysHandler(
      LabInfoProvider labInfoProvider,
      ConfigurationProvider configurationProvider,
      ConfigServiceCapabilityFactory configServiceCapabilityFactory,
      BatchDeviceConfigPolicy policy,
      DimensionCatalogStore dimensionCatalogStore,
      ListeningExecutorService executor) {
    this.labInfoProvider = labInfoProvider;
    this.configurationProvider = configurationProvider;
    this.configServiceCapabilityFactory = configServiceCapabilityFactory;
    this.policy = policy;
    this.dimensionCatalogStore = dimensionCatalogStore;
    this.executor = executor;
  }

  public ListenableFuture<GetBatchConfigDimensionKeySuggestionsResponse>
      getBatchConfigDimensionKeySuggestions(GetBatchConfigDimensionKeySuggestionsRequest request) {
    logger.atInfo().log(
        "GetBatchConfigDimensionKeySuggestionsRequest: %d devices, list=%s",
        request.getDevicesCount(), request.getDimensionList());
    return resolveBatchConfigDimensionKeySuggestions(
        request.getDevicesList(), request.getDimensionList());
  }

  public ListenableFuture<BatchGetConfigurableDimensionKeysResponse>
      batchGetConfigurableDimensionKeys(BatchGetConfigurableDimensionKeysRequest request) {
    logger.atInfo().log(
        "BatchGetConfigurableDimensionKeysRequest: %d devices, list=%s",
        request.getDevicesCount(), request.getDimensionList());
    return Futures.transform(
        resolveBatchConfigDimensionKeySuggestions(
            request.getDevicesList(), request.getDimensionList()),
        response ->
            BatchGetConfigurableDimensionKeysResponse.newBuilder()
                .addAllCandidateKeys(
                    response.getSuggestionsList().stream()
                        .map(suggestion ->
                            CandidateDimensionKey.newBuilder()
                                .setDimensionName(suggestion.getDimensionName())
                                .setSelectedDeviceCount(suggestion.getSelectedDeviceCount())
                                .setFleetDeviceCount(suggestion.getFleetDeviceCount())
                                .build())
                        .collect(toImmutableList()))
                .addAllSystemDimensionNames(policy.getSortedSystemDetectedDimensionNames())
                .build(),
        directExecutor());
  }

  private ListenableFuture<GetBatchConfigDimensionKeySuggestionsResponse>
      resolveBatchConfigDimensionKeySuggestions(
          List<DeviceTarget> devices, DimensionList dimensionList) {
    try {
      configServiceCapabilityFactory.create(UniverseScope.SELF).checkConfigServiceAvailability();
    } catch (UnsupportedOperationException e) {
      return immediateFailedFuture(FeServiceException.failedPrecondition(e.getMessage()));
    }

    if (dimensionList != DimensionList.DIMENSION_LIST_SUPPORTED
        && dimensionList != DimensionList.DIMENSION_LIST_REQUIRED) {
      return immediateFailedFuture(
          FeServiceException.invalidArgument(
              "Dimension list must be DIMENSION_LIST_SUPPORTED or DIMENSION_LIST_REQUIRED."));
    }
    Optional<String> invalidReason = BatchDeviceConfigHelper.checkDeviceTargetCount(devices);
    if (invalidReason.isPresent()) {
      return immediateFailedFuture(FeServiceException.invalidArgument(invalidReason.get()));
    }

    ImmutableSet<String> selectedIds =
        ImmutableSet.copyOf(BatchDeviceConfigHelper.extractDistinctValidDeviceUuids(devices));

    if (policy.discoverFleetDimensionsFromDeviceConfigs()) {
      return getKeysFromFleetDeviceConfigs(selectedIds, dimensionList);
    }
    return getKeysFromLabInfo(selectedIds, dimensionList);
  }

  private ListenableFuture<GetBatchConfigDimensionKeySuggestionsResponse>
      getKeysFromFleetDeviceConfigs(ImmutableSet<String> selectedIds, DimensionList dimensionList) {
    ListenableFuture<GetLabInfoResponse> labInfoFuture =
        labInfoProvider.getLabInfoAsync(GetLabInfoRequest.getDefaultInstance(), UniverseScope.SELF);
    return Futures.transformAsync(
        labInfoFuture,
        labInfoResponse -> {
          ImmutableList<String> allDeviceIds =
              Stream.concat(
                      BatchDeviceConfigUtil.extractFleetDeviceIds(labInfoResponse).stream(),
                      selectedIds.stream())
                  .distinct()
                  .collect(toImmutableList());
          if (allDeviceIds.isEmpty()) {
            return immediateFuture(
                buildResponse(ImmutableMap.of(), ImmutableMap.of(), dimensionList));
          }
          return Futures.transform(
              configurationProvider.getDeviceConfigs(allDeviceIds, UniverseScope.SELF),
              configs -> {
                ImmutableMap<String, Integer> fleetCounts =
                    countDimensionKeysInConfigs(configs, dimensionList);
                ImmutableList<DeviceConfig> selectedConfigs =
                    configs.stream()
                        .filter(cfg -> selectedIds.contains(cfg.getUuid()))
                        .collect(toImmutableList());
                ImmutableMap<String, Integer> selectedCounts =
                    countDimensionKeysInConfigs(selectedConfigs, dimensionList);
                return buildResponse(selectedCounts, fleetCounts, dimensionList);
              },
              executor);
        },
        executor);
  }

  private ListenableFuture<GetBatchConfigDimensionKeySuggestionsResponse> getKeysFromLabInfo(
      ImmutableSet<String> selectedIds, DimensionList dimensionList) {
    ListenableFuture<List<DeviceConfig>> selectedConfigsFuture =
        selectedIds.isEmpty()
            ? immediateFuture(ImmutableList.of())
            : configurationProvider.getDeviceConfigs(selectedIds.asList(), UniverseScope.SELF);

    ListenableFuture<ImmutableMap<String, Integer>> fleetCountsFuture =
        fetchDimensionFleetCounts(dimensionList);

    return Futures.whenAllSucceed(selectedConfigsFuture, fleetCountsFuture)
        .call(
            () -> {
              ImmutableMap<String, Integer> selectedCounts =
                  countDimensionKeysInConfigs(
                      Futures.getDone(selectedConfigsFuture), dimensionList);
              ImmutableMap<String, Integer> fleetCounts = Futures.getDone(fleetCountsFuture);
              return buildResponse(selectedCounts, fleetCounts, dimensionList);
            },
            executor);
  }

  /**
   * Returns the fleet device count of every key that is configurable in {@code dimensionList}. The
   * counts come from {@code LabInfoService.GetAllDeviceDimensions} (see {@link
   * #fetchAllDimensionFleetCounts}), so fleet key discovery runs in O(distinct keys) rather than
   * scanning every device via {@code GetLabInfo}. Because {@code GetAllDeviceDimensions} aggregates
   * dimension names across both {@code supported_dimension} and {@code required_dimension},
   * non-curated custom keys report combined fleet counts while curated keys belonging only to the
   * opposite list are excluded.
   */
  private ListenableFuture<ImmutableMap<String, Integer>> fetchDimensionFleetCounts(
      DimensionList dimensionList) {
    DimensionList oppositeList =
        BatchDeviceConfigUtil.isRequiredDimensionList(dimensionList)
            ? DimensionList.DIMENSION_LIST_SUPPORTED
            : DimensionList.DIMENSION_LIST_REQUIRED;
    Set<String> excludedCuratedKeys =
        Sets.difference(
            policy.getDefaultConfigurableKeys(oppositeList),
            policy.getDefaultConfigurableKeys(dimensionList));
    return Futures.transform(
        fetchAllDimensionFleetCounts(),
        allCounts ->
            ImmutableMap.copyOf(
                Maps.filterEntries(
                    allCounts,
                    entry ->
                        entry.getValue() > 0
                            && BatchDeviceConfigUtil.isValidConfigurableDimensionKey(
                                entry.getKey(), policy)
                            && !excludedCuratedKeys.contains(entry.getKey()))),
        executor);
  }

  /**
   * Returns the device count of every dimension name in the self fleet.
   *
   * <p>{@code GetAllDeviceDimensions} scans the whole fleet on the master and often takes several
   * seconds, so this serves the copy that {@code DimensionCatalogRefresher} keeps in {@link
   * DimensionCatalogStore} (refreshed in the background every hour for fleet search). It calls the
   * master only while that catalog is still empty, for example right after the server starts.
   */
  private ListenableFuture<ImmutableMap<String, Integer>> fetchAllDimensionFleetCounts() {
    ImmutableMap<String, Integer> catalogCounts =
        dimensionCatalogStore.getDimensionCounts(Fleet.FLEET_SELF);
    if (!catalogCounts.isEmpty()) {
      return immediateFuture(catalogCounts);
    }
    return Futures.transform(
        labInfoProvider.getAllDeviceDimensionsAsync(
            GetAllDeviceDimensionsRequest.getDefaultInstance(), UniverseScope.SELF),
        response ->
            response.getDimensionsList().stream()
                .collect(
                    toImmutableMap(
                        DeviceDimensionSummary::getName,
                        dim -> (int) Math.min(dim.getDeviceCount(), Integer.MAX_VALUE),
                        Math::max)),
        executor);
  }

  private ImmutableMap<String, Integer> countDimensionKeysInConfigs(
      List<DeviceConfig> configs, DimensionList dimensionList) {
    boolean isRequired = BatchDeviceConfigUtil.isRequiredDimensionList(dimensionList);
    Map<String, Long> counts =
        configs.stream()
            .flatMap(config -> {
              DeviceCompositeDimension composite = config.getBasicConfig().getCompositeDimension();
              List<DeviceDimension> entries =
                  isRequired
                      ? composite.getRequiredDimensionList()
                      : composite.getSupportedDimensionList();
              return extractValidKeys(entries);
            })
            .collect(groupingBy(identity(), counting()));
    return counts.entrySet().stream()
        .collect(
            toImmutableMap(
                Map.Entry::getKey, e -> (int) Math.min(e.getValue(), Integer.MAX_VALUE)));
  }

  private Stream<String> extractValidKeys(List<DeviceDimension> dimensions) {
    return dimensions.stream()
        .filter(d -> !d.getValue().isEmpty())
        .map(DeviceDimension::getName)
        .filter(name -> BatchDeviceConfigUtil.isValidConfigurableDimensionKey(name, policy))
        .distinct();
  }

  private GetBatchConfigDimensionKeySuggestionsResponse buildResponse(
      ImmutableMap<String, Integer> selectedCounts,
      ImmutableMap<String, Integer> fleetCounts,
      DimensionList dimensionList) {
    ImmutableSet<String> defaultKeys = policy.getDefaultConfigurableKeys(dimensionList);
    ImmutableMap<String, String> descriptionsByKey =
        policy.getCuratedDimensions().stream()
            .filter(d -> d.getDimensionList() == dimensionList)
            .collect(
                toImmutableMap(
                    ConfigurableDimension::getDimensionName,
                    ConfigurableDimension::getDescription));
    Set<String> allKeys =
        policy.allowCustomDimensions()
            ? Sets.union(Sets.union(fleetCounts.keySet(), selectedCounts.keySet()), defaultKeys)
            : defaultKeys;

    Comparator<DimensionKeySuggestion> comparator =
        comparingInt(DimensionKeySuggestion::getSelectedDeviceCount)
            .reversed()
            .thenComparing(comparingInt(DimensionKeySuggestion::getFleetDeviceCount).reversed())
            .thenComparing(DimensionKeySuggestion::getDimensionName);

    ImmutableList<DimensionKeySuggestion> suggestions =
        allKeys.stream()
            .map(key -> {
              int selectedCount = selectedCounts.getOrDefault(key, 0);
              int fleetCount = Math.max(fleetCounts.getOrDefault(key, 0), selectedCount);
              return DimensionKeySuggestion.newBuilder()
                  .setDimensionName(key)
                  .setSelectedDeviceCount(selectedCount)
                  .setFleetDeviceCount(fleetCount)
                  .setDescription(descriptionsByKey.getOrDefault(key, ""))
                  .build();
            })
            .sorted(comparator)
            .collect(toImmutableList());

    return GetBatchConfigDimensionKeySuggestionsResponse.newBuilder()
        .addAllSuggestions(suggestions)
        .addAllBlockedDimensionNames(policy.getSortedBlockedDimensionNames())
        .build();
  }
}
