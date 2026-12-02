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

package com.google.devtools.mobileharness.fe.v6.service.search.pull;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Lists;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.ListeningScheduledExecutorService;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Fleet;
import com.google.devtools.mobileharness.fe.v6.service.search.index.CoreFleetRawData;
import com.google.devtools.mobileharness.fe.v6.service.search.index.HostEnrichment;
import com.google.devtools.mobileharness.fe.v6.service.search.refresh.FleetRefreshExecutor;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.AtsDeviceKeyRegistry;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.AtsHostKeyRegistry;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.AtsHostKeys;
import com.google.devtools.mobileharness.fe.v6.service.search.schema.DeviceKeyDescriptor;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import javax.inject.Inject;

/**
 * The standalone ATS fleet data source: the local ATS controller's own fleet, enriched with host
 * WiFi SSIDs from {@code LabConfig.wifi_config} in the config service.
 *
 * <p>This is the {@link Fleet#FLEET_SELF} source in the OSS build. It pulls the core fleet from
 * {@code LabInfoService} using masks derived from {@link AtsDeviceKeyRegistry} and {@link
 * AtsHostKeyRegistry}, then asks the config service for the {@code LabConfig} of every host it saw
 * in bounded concurrent waves. When the config service is unavailable, times out, or a host lookup
 * fails, affected hosts are left without WiFi enrichment and the fleet is served from lab data
 * alone.
 *
 * <p>The config lookup depends on the host names from the lab data, so the two reads chain rather
 * than run in parallel; the chain is composed asynchronously ({@link #pull()} never blocks).
 */
public final class AtsFleetDataSource implements FleetDataSource {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /** Maximum concurrent {@code GetLabConfig} RPCs issued per wave during a fleet refresh. */
  private static final int MAX_CONCURRENT_LAB_CONFIG_READS = 16;

  /**
   * Per-RPC timeout on {@code GetLabConfig}. {@code DeviceConfigGrpcStub} sets no gRPC deadline, so
   * a hung host times out here and falls back via per-host {@code catching} instead of stalling the
   * wave.
   */
  @VisibleForTesting static final Duration PER_HOST_CONFIG_TIMEOUT = Duration.ofSeconds(5);

  /**
   * Overall ceiling on host Wi-Fi enrichment across all waves, well below {@code
   * CoreFleetDataRefresher.PULL_TIMEOUT} (2 minutes) so slow config service responses degrade to
   * lab data alone instead of aborting the refresh or blocking server startup.
   */
  @VisibleForTesting static final Duration OVERALL_WIFI_ENRICHMENT_TIMEOUT = Duration.ofSeconds(30);

  private final LabInfoFleetPuller labInfoFleetPuller;
  private final AtsDeviceKeyRegistry deviceKeyRegistry;
  private final AtsHostKeyRegistry hostKeyRegistry;
  private final ConfigurationProvider configurationProvider;
  private final ListeningExecutorService refreshExecutor;
  private final ListeningScheduledExecutorService scheduledExecutor;

  @Inject
  AtsFleetDataSource(
      LabInfoFleetPuller labInfoFleetPuller,
      AtsDeviceKeyRegistry deviceKeyRegistry,
      AtsHostKeyRegistry hostKeyRegistry,
      ConfigurationProvider configurationProvider,
      @FleetRefreshExecutor ListeningExecutorService refreshExecutor,
      ListeningScheduledExecutorService scheduledExecutor) {
    this.labInfoFleetPuller = labInfoFleetPuller;
    this.deviceKeyRegistry = deviceKeyRegistry;
    this.hostKeyRegistry = hostKeyRegistry;
    this.configurationProvider = configurationProvider;
    this.refreshExecutor = refreshExecutor;
    this.scheduledExecutor = scheduledExecutor;
  }

  @Override
  public Fleet fleet() {
    return Fleet.FLEET_SELF;
  }

  @Override
  public ListenableFuture<CoreFleetRawData> pull() {
    return Futures.transformAsync(
        labInfoFleetPuller.pull(
            deviceKeyRegistry.deriveDeviceInfoMask(), hostKeyRegistry.deriveLabInfoMask()),
        labData ->
            Futures.transform(
                pullHostWifiEnrichments(hostNames(labData)),
                hostEnrichments ->
                    CoreFleetRawData.builder()
                        .setLabData(labData)
                        .setHostEnrichments(hostEnrichments)
                        .build(),
                refreshExecutor),
        refreshExecutor);
  }

  @Override
  public ListenableFuture<DimensionOverlayRaw> pullDimension(DeviceKeyDescriptor dimensionKey) {
    return labInfoFleetPuller.pullDimension(dimensionKey);
  }

  @Override
  public ListenableFuture<ImmutableMap<String, DimensionOverlayRaw>> pullDimensions(
      Set<DeviceKeyDescriptor> dimensionKeys) {
    return labInfoFleetPuller.pullDimensions(dimensionKeys);
  }

  @Override
  public ListenableFuture<ImmutableMap<String, Integer>> pullDimensionCounts() {
    return labInfoFleetPuller.pullDimensionCounts(UniverseScope.SELF);
  }

  /** Enumerates the distinct non-empty host names in the lab query result, in lab order. */
  private static ImmutableList<String> hostNames(LabQueryResult labData) {
    if (!labData.hasLabView()) {
      return ImmutableList.of();
    }
    return labData.getLabView().getLabDataList().stream()
        .map(lab -> lab.getLabInfo().getLabLocator().getHostName())
        .filter(hostName -> !hostName.isEmpty())
        .distinct()
        .collect(toImmutableList());
  }

  private ListenableFuture<ImmutableMap<String, HostEnrichment>> pullHostWifiEnrichments(
      ImmutableList<String> hostNames) {
    AtomicReference<ImmutableMap<String, HostEnrichment>> completedWaves =
        new AtomicReference<>(ImmutableMap.of());
    List<List<String>> waves = Lists.partition(hostNames, MAX_CONCURRENT_LAB_CONFIG_READS);
    ListenableFuture<ImmutableMap<String, HostEnrichment>> accumulated =
        immediateFuture(ImmutableMap.of());
    for (List<String> wave : waves) {
      accumulated =
          Futures.transformAsync(
              accumulated,
              existing ->
                  Futures.transform(
                      pullHostWifiWave(wave),
                      waveEntries -> {
                        ImmutableMap<String, HostEnrichment> merged =
                            mergeEnrichments(existing, waveEntries);
                        completedWaves.set(merged);
                        return merged;
                      },
                      refreshExecutor),
              refreshExecutor);
    }
    return FluentFuture.from(
            Futures.withTimeout(accumulated, OVERALL_WIFI_ENRICHMENT_TIMEOUT, scheduledExecutor))
        .catching(
            Throwable.class,
            t -> {
              ImmutableMap<String, HostEnrichment> partial = completedWaves.get();
              logger.atWarning().withCause(t).log(
                  "Failed to load LabConfig Wi-Fi across %d ATS hosts within %s; keeping %d"
                      + " completed host enrichment(s).",
                  hostNames.size(), OVERALL_WIFI_ENRICHMENT_TIMEOUT, partial.size());
              return partial;
            },
            refreshExecutor);
  }

  private ListenableFuture<List<Optional<HostWifiEntry>>> pullHostWifiWave(List<String> wave) {
    ImmutableList<ListenableFuture<Optional<HostWifiEntry>>> futures =
        wave.stream().map(this::pullHostWifi).collect(toImmutableList());
    return Futures.allAsList(futures);
  }

  private ListenableFuture<Optional<HostWifiEntry>> pullHostWifi(String hostName) {
    return FluentFuture.from(
            Futures.withTimeout(
                Futures.submitAsync(
                    () -> configurationProvider.getLabConfig(hostName, UniverseScope.SELF),
                    directExecutor()),
                PER_HOST_CONFIG_TIMEOUT,
                scheduledExecutor))
        .transform(
            result ->
                result.isAvailable()
                    ? result
                        .config()
                        .map(labConfig -> labConfig.getWifiConfig().getSsid())
                        .filter(ssid -> !ssid.isEmpty())
                        .map(ssid -> new HostWifiEntry(hostName, ssid))
                    : Optional.<HostWifiEntry>empty(),
            refreshExecutor)
        .catching(
            Throwable.class,
            t -> {
              logger.atWarning().withCause(t).log(
                  "Failed to load LabConfig Wi-Fi for ATS host %s; omitting Wi-Fi enrichment.",
                  hostName);
              return Optional.empty();
            },
            refreshExecutor);
  }

  private static ImmutableMap<String, HostEnrichment> mergeEnrichments(
      ImmutableMap<String, HostEnrichment> existing, List<Optional<HostWifiEntry>> waveEntries) {
    ImmutableMap.Builder<String, HostEnrichment> merged =
        ImmutableMap.<String, HostEnrichment>builder().putAll(existing);
    waveEntries.stream()
        .flatMap(Optional::stream)
        .forEach(entry ->
            merged.put(
                entry.hostName(),
                HostEnrichment.builder()
                    .setHostFields(
                        ImmutableMap.of(AtsHostKeys.WIFI_SSID.id(), ImmutableList.of(entry.ssid())))
                    .build()));
    return merged.buildKeepingLast();
  }

  private record HostWifiEntry(String hostName, String ssid) {}
}
