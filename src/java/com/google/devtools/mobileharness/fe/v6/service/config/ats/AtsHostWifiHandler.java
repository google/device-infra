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
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static com.google.common.primitives.Booleans.falseFirst;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;
import static java.util.Comparator.comparing;
import static java.util.Comparator.comparingInt;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Lists;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetHostWifiConfigsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetHostWifiConfigsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateHostWifiConfigsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateHostWifiConfigsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.CandidateHostWifi;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceWifi;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostWifiConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostWifiConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostWifiChangeGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostWifiGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewBatchHostWifiConfigUpdateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewBatchHostWifiConfigUpdateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TargetDeviceWifi;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateError;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateHostWifiConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateHostWifiConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigResult;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.inject.Singleton;

/**
 * Handler for host-level ATS Wi-Fi RPCs ({@code GetHostWifiConfig}, {@code
 * BatchGetHostWifiConfigs}, {@code PreviewBatchHostWifiConfigUpdate}, {@code UpdateHostWifiConfig},
 * and {@code BatchUpdateHostWifiConfigs}) backed by {@code LabConfig.wifi_config}.
 */
@Singleton
public final class AtsHostWifiHandler {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /** Maximum number of distinct host names accepted by one batch host Wi-Fi request. */
  public static final int MAX_BATCH_HOST_NAMES = 1000;

  private static final int MAX_CONCURRENT_CALLS = 16;

  private static final String REASON_INVALID_HOST_NAME = "Invalid host name";
  private static final String REASON_HOST_NOT_FOUND = "Host not found";
  private static final String REASON_HOST_CONFIG_LOAD_FAILED = "Failed to load host configuration";

  /** Canonical ordering of Wi-Fi networks by SSID, PSK, and SSID scanning. */
  private static final Comparator<DeviceWifi> DEVICE_WIFI_ORDER =
      comparing(DeviceWifi::getSsid)
          .thenComparing(DeviceWifi::getPsk)
          .thenComparing(DeviceWifi::getScanSsid, falseFirst());

  /**
   * Configured Wi-Fi groups first (largest group first, then by network), and the group without
   * Wi-Fi (empty SSID) last.
   */
  private static final Comparator<HostWifiGroup> WIFI_GROUP_ORDER =
      comparing((HostWifiGroup group) -> group.getCurrentWifi().getSsid().isEmpty(), falseFirst())
          .thenComparing(comparingInt(HostWifiGroup::getHostNamesCount).reversed())
          .thenComparing(HostWifiGroup::getCurrentWifi, DEVICE_WIFI_ORDER);

  /** Networks used on more other hosts first, then by SSID, PSK, and SSID scanning. */
  private static final Comparator<CandidateHostWifi> CANDIDATE_ORDER =
      comparingInt(CandidateHostWifi::getUsedOnOtherHostsCount)
          .reversed()
          .thenComparing(CandidateHostWifi::getWifi, DEVICE_WIFI_ORDER);

  private final LabInfoProvider labInfoProvider;
  private final ConfigurationProvider configurationProvider;
  private final ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  private final ListeningExecutorService executor;

  @Inject
  AtsHostWifiHandler(
      LabInfoProvider labInfoProvider,
      ConfigurationProvider configurationProvider,
      ConfigServiceCapabilityFactory configServiceCapabilityFactory,
      ListeningExecutorService executor) {
    this.labInfoProvider = labInfoProvider;
    this.configurationProvider = configurationProvider;
    this.configServiceCapabilityFactory = configServiceCapabilityFactory;
    this.executor = executor;
  }

  public ListenableFuture<GetHostWifiConfigResponse> getHostWifiConfig(
      GetHostWifiConfigRequest request) {
    String hostName = request.getHostName().trim();
    logger.atInfo().log("GetHostWifiConfigRequest: host=%s", hostName);
    Optional<FeServiceException> invalid = checkAvailabilityAndHostName(hostName);
    if (invalid.isPresent()) {
      return immediateFailedFuture(invalid.get());
    }

    return Futures.transform(
        loadControllerHosts(),
        hosts -> {
          LoadedHost loaded = hosts.requireLoaded(hostName);
          return GetHostWifiConfigResponse.newBuilder()
              .setHostName(hostName)
              .setCurrentWifi(loaded.currentWifi())
              .addAllCandidateWifis(hosts.candidateWifis(ImmutableSet.of(hostName)))
              .build();
        },
        executor);
  }

  public ListenableFuture<BatchGetHostWifiConfigsResponse> batchGetHostWifiConfigs(
      BatchGetHostWifiConfigsRequest request) {
    logger.atInfo().log("BatchGetHostWifiConfigsRequest for %d hosts", request.getHostNamesCount());
    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }
    ImmutableList<String> hostNames = normalizeDistinctHostNames(request.getHostNamesList());
    Optional<FeServiceException> countError = checkHostCount(hostNames);
    if (countError.isPresent()) {
      return immediateFailedFuture(countError.get());
    }
    if (hostNames.isEmpty()) {
      return immediateFuture(BatchGetHostWifiConfigsResponse.getDefaultInstance());
    }
    if (hostNames.stream().anyMatch(String::isEmpty)) {
      return immediateFailedFuture(
          FeServiceException.invalidArgument("host_names must not contain blank entries."));
    }

    return Futures.transform(
        loadControllerHosts(),
        hosts -> {
          ImmutableList<LoadedHost> selected =
              hostNames.stream().map(hosts::requireLoaded).collect(toImmutableList());
          return BatchGetHostWifiConfigsResponse.newBuilder()
              .addAllGroups(groupByCurrentWifi(selected))
              .addAllCandidateWifis(hosts.candidateWifis(ImmutableSet.copyOf(hostNames)))
              .build();
        },
        executor);
  }

  public ListenableFuture<PreviewBatchHostWifiConfigUpdateResponse>
      previewBatchHostWifiConfigUpdate(PreviewBatchHostWifiConfigUpdateRequest request) {
    logger.atInfo().log(
        "PreviewBatchHostWifiConfigUpdateRequest for %d hosts", request.getHostNamesCount());
    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }
    DeviceWifi target;
    try {
      target = parseRequiredTarget(request.getTarget());
    } catch (FeServiceException e) {
      return immediateFailedFuture(e);
    }
    ImmutableList<String> hostNames = normalizeDistinctHostNames(request.getHostNamesList());
    Optional<FeServiceException> countError = checkHostCount(hostNames);
    if (countError.isPresent()) {
      return immediateFailedFuture(countError.get());
    }
    if (hostNames.isEmpty()) {
      return immediateFuture(PreviewBatchHostWifiConfigUpdateResponse.getDefaultInstance());
    }
    if (hostNames.stream().anyMatch(String::isEmpty)) {
      return immediateFailedFuture(
          FeServiceException.invalidArgument("host_names must not contain blank entries."));
    }

    return Futures.transform(
        loadSelectedHostsForRead(hostNames),
        selected -> {
          ImmutableList<LoadedHost> changing =
              selected.stream()
                  .filter(host -> !host.currentWifi().equals(target))
                  .collect(toImmutableList());
          return PreviewBatchHostWifiConfigUpdateResponse.newBuilder()
              .addAllGroups(groupByWifiChange(changing, target))
              .setAlreadyMatchesCount(selected.size() - changing.size())
              .build();
        },
        executor);
  }

  public ListenableFuture<UpdateHostWifiConfigResponse> updateHostWifiConfig(
      UpdateHostWifiConfigRequest request) {
    String hostName = request.getHostName().trim();
    logger.atInfo().log("UpdateHostWifiConfigRequest: host=%s", hostName);
    Optional<FeServiceException> invalid = checkAvailabilityAndHostName(hostName);
    if (invalid.isPresent()) {
      return immediateFailedFuture(invalid.get());
    }
    DeviceWifi target;
    try {
      target = parseRequiredTarget(request.getTarget());
    } catch (FeServiceException e) {
      return immediateFailedFuture(e);
    }

    return FluentFuture.from(loadSelectedHostsForRead(ImmutableList.of(hostName)))
        .transformAsync(
            selected -> {
              LoadedHost loaded = selected.get(0);
              return Futures.whenAllSucceed(
                      configurationProvider.updateLabConfig(
                          hostName, withWifi(loaded, target), UniverseScope.SELF))
                  .call(
                      () ->
                          UpdateHostWifiConfigResponse.newBuilder().setCurrentWifi(target).build(),
                      executor);
            },
            executor);
  }

  public ListenableFuture<BatchUpdateHostWifiConfigsResponse> batchUpdateHostWifiConfigs(
      BatchUpdateHostWifiConfigsRequest request) {
    logger.atInfo().log(
        "BatchUpdateHostWifiConfigsRequest for %d hosts", request.getHostNamesCount());
    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }
    DeviceWifi target;
    try {
      target = parseRequiredTarget(request.getTarget());
    } catch (FeServiceException e) {
      return immediateFailedFuture(e);
    }
    ImmutableList<String> hostNames = normalizeDistinctHostNames(request.getHostNamesList());
    Optional<FeServiceException> countError = checkHostCount(hostNames);
    if (countError.isPresent()) {
      return immediateFailedFuture(countError.get());
    }
    if (hostNames.isEmpty()) {
      return immediateFuture(BatchUpdateHostWifiConfigsResponse.getDefaultInstance());
    }

    return FluentFuture.from(loadKnownHosts())
        .transformAsync(knownHosts -> applyHostWifi(hostNames, knownHosts, target), executor);
  }

  private record LoadedHost(
      String hostName, DeviceWifi currentWifi, Optional<LabConfig> rawLabConfig) {}

  private record WifiChange(
      ImmutableList<String> keptValues,
      ImmutableList<String> removedValues,
      ImmutableList<String> addedValues) {}

  /** Hosts on the controller with their loaded lab configs. */
  private record ControllerHosts(
      ImmutableSet<String> knownHosts, ImmutableMap<String, ConfigResult<LabConfig>> configByHost) {

    LoadedHost requireLoaded(String hostName) {
      if (!knownHosts.contains(hostName)) {
        throw FeServiceException.notFound(String.format("Host not found: %s", hostName));
      }
      ConfigResult<LabConfig> result = configByHost.get(hostName);
      if (result == null || !result.isAvailable()) {
        throw FeServiceException.internal(REASON_HOST_CONFIG_LOAD_FAILED);
      }
      return new LoadedHost(hostName, extractHostWifi(result.config()), result.config());
    }

    /** Networks configured on loaded hosts outside {@code excludedHosts}. */
    ImmutableList<CandidateHostWifi> candidateWifis(ImmutableSet<String> excludedHosts) {
      Map<DeviceWifi, Long> counts =
          configByHost.entrySet().stream()
              .filter(entry -> !excludedHosts.contains(entry.getKey()))
              .map(Map.Entry::getValue)
              .filter(ConfigResult::isAvailable)
              .map(result -> extractHostWifi(result.config()))
              .filter(wifi -> !wifi.getSsid().isEmpty())
              .collect(groupingBy(identity(), counting()));
      return counts.entrySet().stream()
          .map(entry ->
              CandidateHostWifi.newBuilder()
                  .setWifi(entry.getKey())
                  .setUsedOnOtherHostsCount((int) Math.min(entry.getValue(), Integer.MAX_VALUE))
                  .build())
          .sorted(CANDIDATE_ORDER)
          .collect(toImmutableList());
    }
  }

  private Optional<FeServiceException> checkAvailability() {
    try {
      configServiceCapabilityFactory.create(UniverseScope.SELF).checkConfigServiceAvailability();
      return Optional.empty();
    } catch (UnsupportedOperationException e) {
      return Optional.of(FeServiceException.failedPrecondition(e.getMessage()));
    }
  }

  private Optional<FeServiceException> checkAvailabilityAndHostName(String hostName) {
    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return unavailable;
    }
    return hostName.isEmpty()
        ? Optional.of(FeServiceException.invalidArgument("host_name must not be empty."))
        : Optional.empty();
  }

  /** Loads every host on the controller with its lab config, in one scan. */
  private ListenableFuture<ControllerHosts> loadControllerHosts() {
    return FluentFuture.from(loadKnownHosts())
        .transformAsync(
            knownHosts -> {
              ImmutableList<String> hosts = knownHosts.asList();
              return Futures.transform(
                  inWaves(hosts, this::loadSafeLabConfig),
                  configs -> new ControllerHosts(knownHosts, zip(hosts, configs)),
                  executor);
            },
            executor);
  }

  /**
   * Loads {@code hostNames} for read/preview/single-host update, failing with {@code NOT_FOUND} if
   * any host is absent from the controller or {@code INTERNAL} if any host's config fails to load.
   */
  private ListenableFuture<ImmutableList<LoadedHost>> loadSelectedHostsForRead(
      ImmutableList<String> hostNames) {
    return FluentFuture.from(loadKnownHosts())
        .transformAsync(
            knownHosts -> {
              for (String hostName : hostNames) {
                if (!knownHosts.contains(hostName)) {
                  return immediateFailedFuture(
                      FeServiceException.notFound(String.format("Host not found: %s", hostName)));
                }
              }
              return Futures.transform(
                  inWaves(hostNames, this::loadSafeLabConfig),
                  configs -> {
                    ControllerHosts hosts =
                        new ControllerHosts(knownHosts, zip(hostNames, configs));
                    return hostNames.stream().map(hosts::requireLoaded).collect(toImmutableList());
                  },
                  executor);
            },
            executor);
  }

  private ListenableFuture<ImmutableSet<String>> loadKnownHosts() {
    return FluentFuture.from(
            labInfoProvider.getLabInfoAsync(
                GetLabInfoRequest.getDefaultInstance(), UniverseScope.SELF))
        .transform(AtsHostWifiHandler::extractControllerHostNames, executor)
        .catchingAsync(
            Throwable.class,
            t -> {
              logger.atWarning().withCause(t).log("Failed to load host list from LabInfoService");
              return immediateFailedFuture(
                  t instanceof FeServiceException
                      ? t
                      : FeServiceException.internal("Failed to load host information."));
            },
            directExecutor());
  }

  private ListenableFuture<BatchUpdateHostWifiConfigsResponse> applyHostWifi(
      ImmutableList<String> hostNames, ImmutableSet<String> knownHosts, DeviceWifi target) {
    Map<String, UpdateError> preErrors = new LinkedHashMap<>();
    ImmutableList.Builder<String> knownSelectedBuilder = ImmutableList.builder();
    for (String hostName : hostNames) {
      if (hostName.isEmpty()) {
        preErrors.put(
            hostName,
            UpdateError.newBuilder()
                .setCode(UpdateError.Code.VALIDATION_ERROR)
                .setMessage(REASON_INVALID_HOST_NAME)
                .build());
      } else if (!knownHosts.contains(hostName)) {
        preErrors.put(
            hostName,
            UpdateError.newBuilder()
                .setCode(UpdateError.Code.VALIDATION_ERROR)
                .setMessage(REASON_HOST_NOT_FOUND)
                .build());
      } else {
        knownSelectedBuilder.add(hostName);
      }
    }
    ImmutableList<String> knownSelected = knownSelectedBuilder.build();
    if (knownSelected.isEmpty()) {
      return immediateFuture(
          BatchUpdateHostWifiConfigsResponse.newBuilder().putAllErrors(preErrors).build());
    }

    return FluentFuture.from(inWaves(knownSelected, this::loadSafeLabConfig))
        .transformAsync(
            configs -> {
              Map<String, UpdateError> errors = new LinkedHashMap<>(preErrors);
              ImmutableList.Builder<LoadedHost> toWriteBuilder = ImmutableList.builder();
              for (int i = 0; i < knownSelected.size(); i++) {
                String hostName = knownSelected.get(i);
                ConfigResult<LabConfig> result = configs.get(i);
                if (!result.isAvailable()) {
                  errors.put(
                      hostName,
                      UpdateError.newBuilder()
                          .setCode(UpdateError.Code.UNKNOWN)
                          .setMessage(REASON_HOST_CONFIG_LOAD_FAILED)
                          .build());
                } else {
                  toWriteBuilder.add(
                      new LoadedHost(hostName, extractHostWifi(result.config()), result.config()));
                }
              }
              ImmutableList<LoadedHost> toWrite = toWriteBuilder.build();
              return Futures.transform(
                  inWaves(toWrite, host -> writeHostWifi(host, target)),
                  writeErrors -> {
                    IntStream.range(0, toWrite.size())
                        .forEach(i ->
                            writeErrors
                                .get(i)
                                .ifPresent(error -> errors.put(toWrite.get(i).hostName(), error)));
                    return BatchUpdateHostWifiConfigsResponse.newBuilder()
                        .addAllUpdatedHostNames(
                            toWrite.stream()
                                .map(LoadedHost::hostName)
                                .filter(host -> !errors.containsKey(host))
                                .collect(toImmutableList()))
                        .putAllErrors(errors)
                        .build();
                  },
                  executor);
            },
            executor);
  }

  /** Writes {@code target} to one host; the future holds the error, or empty on success. */
  private ListenableFuture<Optional<UpdateError>> writeHostWifi(
      LoadedHost host, DeviceWifi target) {
    String hostName = host.hostName();
    return FluentFuture.from(
            Futures.whenAllSucceed(
                    configurationProvider.updateLabConfig(
                        hostName, withWifi(host, target), UniverseScope.SELF))
                .call(Optional::<UpdateError>empty, executor))
        .catching(
            Throwable.class,
            t -> {
              logger.atWarning().withCause(t).log(
                  "Failed to update host Wi-Fi config for %s", hostName);
              String message =
                  t.getMessage() != null && !t.getMessage().isEmpty()
                      ? t.getMessage()
                      : "Failed to update host Wi-Fi configuration.";
              return Optional.of(
                  UpdateError.newBuilder()
                      .setCode(UpdateError.Code.UNKNOWN)
                      .setMessage(message)
                      .build());
            },
            executor);
  }

  private ListenableFuture<ConfigResult<LabConfig>> loadSafeLabConfig(String hostName) {
    return Futures.catching(
        configurationProvider.getLabConfig(hostName, UniverseScope.SELF),
        Throwable.class,
        t -> {
          logger.atWarning().withCause(t).log("Failed to fetch LabConfig for %s", hostName);
          return ConfigResult.unavailable();
        },
        executor);
  }

  /** Returns the host's lab config with {@code target} as its Wi-Fi (cleared when empty). */
  private static LabConfig withWifi(LoadedHost host, DeviceWifi target) {
    LabConfig.Builder builder =
        host.rawLabConfig()
            .map(LabConfig::toBuilder)
            .orElseGet(LabConfig::newBuilder)
            .setHostName(host.hostName());
    if (target.getSsid().isEmpty()) {
      builder.clearWifiConfig();
    } else {
      builder.setWifiConfig(
          WifiConfig.newBuilder()
              .setSsid(target.getSsid())
              .setPsk(target.getPsk())
              .setScanSsid(target.getScanSsid()));
    }
    return builder.build();
  }

  /**
   * Groups hosts by their current Wi-Fi, with configured networks first (largest group first) and
   * the group without Wi-Fi last.
   */
  private static ImmutableList<HostWifiGroup> groupByCurrentWifi(List<LoadedHost> hosts) {
    Map<DeviceWifi, ImmutableList<String>> hostsByWifi =
        hosts.stream()
            .collect(
                groupingBy(
                    LoadedHost::currentWifi,
                    LinkedHashMap::new,
                    mapping(LoadedHost::hostName, toImmutableList())));
    return hostsByWifi.entrySet().stream()
        .map(entry ->
            HostWifiGroup.newBuilder()
                .setCurrentWifi(entry.getKey())
                .addAllHostNames(entry.getValue())
                .build())
        .sorted(WIFI_GROUP_ORDER)
        .collect(toImmutableList());
  }

  /** Groups changing hosts by their visible Wi-Fi change chips, largest group first. */
  private static ImmutableList<HostWifiChangeGroup> groupByWifiChange(
      List<LoadedHost> changingHosts, DeviceWifi target) {
    Map<WifiChange, ImmutableList<String>> hostsByChange =
        changingHosts.stream()
            .collect(
                groupingBy(
                    host -> computeWifiChange(host.currentWifi(), target),
                    LinkedHashMap::new,
                    mapping(LoadedHost::hostName, toImmutableList())));
    return hostsByChange.entrySet().stream()
        .map(entry ->
            HostWifiChangeGroup.newBuilder()
                .addAllKeptValues(entry.getKey().keptValues())
                .addAllRemovedValues(entry.getKey().removedValues())
                .addAllAddedValues(entry.getKey().addedValues())
                .addAllHostNames(entry.getValue())
                .build())
        .sorted(comparingInt(HostWifiChangeGroup::getHostNamesCount).reversed())
        .collect(toImmutableList());
  }

  /**
   * Computes kept, removed, and added display chips describing how {@code current} changes to
   * {@code target}. Passwords are never included; password changes appear as {@code "Password"} or
   * {@code "New password"}.
   */
  private static WifiChange computeWifiChange(DeviceWifi current, DeviceWifi target) {
    String fromSsid = current.getSsid();
    String toSsid = target.getSsid();
    if (!fromSsid.equals(toSsid)) {
      ImmutableList<String> removed =
          fromSsid.isEmpty() ? ImmutableList.of() : ImmutableList.of(fromSsid);
      ImmutableList.Builder<String> added = ImmutableList.builder();
      if (!toSsid.isEmpty()) {
        added.add(toSsid);
      }
      if (fromSsid.isEmpty() && target.getScanSsid()) {
        added.add("Hidden");
      }
      return new WifiChange(ImmutableList.of(), removed, added.build());
    }
    ImmutableList.Builder<String> removed = ImmutableList.builder();
    ImmutableList.Builder<String> added = ImmutableList.builder();
    if (!current.getPsk().equals(target.getPsk())) {
      if (target.getPsk().isEmpty()) {
        removed.add("Password");
      } else {
        added.add(current.getPsk().isEmpty() ? "Password" : "New password");
      }
    }
    if (current.getScanSsid() != target.getScanSsid()) {
      if (target.getScanSsid()) {
        added.add("Hidden");
      } else {
        removed.add("Hidden");
      }
    }
    ImmutableList<String> kept =
        fromSsid.isEmpty() ? ImmutableList.of() : ImmutableList.of(fromSsid);
    return new WifiChange(kept, removed.build(), added.build());
  }

  private static Optional<FeServiceException> checkHostCount(List<String> hostNames) {
    return hostNames.size() > MAX_BATCH_HOST_NAMES
        ? Optional.of(
            FeServiceException.invalidArgument(
                String.format(
                    "A batch request accepts at most %d hosts, got %d.",
                    MAX_BATCH_HOST_NAMES, hostNames.size())))
        : Optional.empty();
  }

  /**
   * Returns the Wi-Fi to apply (an empty SSID clears it), or throws for an unset or blank target.
   */
  private static DeviceWifi parseRequiredTarget(TargetDeviceWifi target) {
    return switch (target.getTargetCase()) {
      case CLEAR_WIFI -> DeviceWifi.getDefaultInstance();
      case WIFI -> {
        String ssid = target.getWifi().getSsid().trim();
        if (ssid.isEmpty()) {
          throw FeServiceException.invalidArgument(
              "Target Wi-Fi ssid must not be blank; use clearWifi to clear.");
        }
        yield DeviceWifi.newBuilder()
            .setSsid(ssid)
            .setPsk(target.getWifi().getPsk())
            .setScanSsid(target.getWifi().getScanSsid())
            .build();
      }
      case TARGET_NOT_SET ->
          throw FeServiceException.invalidArgument(
              "Target Wi-Fi must be set (clearWifi, or wifi with a non-blank ssid).");
    };
  }

  private static ImmutableList<String> normalizeDistinctHostNames(List<String> hostNames) {
    return hostNames.stream().map(String::trim).distinct().collect(toImmutableList());
  }

  private static ImmutableSet<String> extractControllerHostNames(GetLabInfoResponse response) {
    return response.getLabQueryResult().getLabView().getLabDataList().stream()
        .flatMap(labData -> {
          String labHost = labData.getLabInfo().getLabLocator().getHostName().trim();
          Stream<String> fromDevices =
              labData.getDeviceList().getDeviceInfoList().stream()
                  .map(info -> info.getDeviceLocator().getLabLocator().getHostName().trim());
          return Stream.concat(Stream.of(labHost), fromDevices);
        })
        .filter(host -> !host.isEmpty())
        .collect(toImmutableSet());
  }

  /** Returns the host's configured Wi-Fi, or the default instance when its SSID is not set. */
  private static DeviceWifi extractHostWifi(Optional<LabConfig> labConfig) {
    WifiConfig wifi =
        labConfig.map(LabConfig::getWifiConfig).orElse(WifiConfig.getDefaultInstance());
    if (wifi.getSsid().isEmpty()) {
      return DeviceWifi.getDefaultInstance();
    }
    return DeviceWifi.newBuilder()
        .setSsid(wifi.getSsid())
        .setPsk(wifi.getPsk())
        .setScanSsid(wifi.getScanSsid())
        .build();
  }

  private static ImmutableMap<String, ConfigResult<LabConfig>> zip(
      List<String> hosts, List<ConfigResult<LabConfig>> configs) {
    return IntStream.range(0, hosts.size())
        .boxed()
        .collect(toImmutableMap(hosts::get, configs::get));
  }

  private static <T, R> ListenableFuture<ImmutableList<R>> inWaves(
      List<T> items, Function<T, ListenableFuture<R>> call) {
    ListenableFuture<ImmutableList<R>> results = immediateFuture(ImmutableList.of());
    for (List<T> wave : Lists.partition(items, MAX_CONCURRENT_CALLS)) {
      results =
          Futures.transformAsync(
              results,
              done ->
                  Futures.transform(
                      Futures.allAsList(wave.stream().map(call).collect(toImmutableList())),
                      waveResults ->
                          ImmutableList.<R>builder().addAll(done).addAll(waveResults).build(),
                      directExecutor()),
              directExecutor());
    }
    return results;
  }
}
