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
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigPusherHelper;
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
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostConfigSection;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostWifiGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewBatchHostWifiConfigUpdateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewBatchHostWifiConfigUpdateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ReadOnlyHost;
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
  private static final String REASON_HOST_INFO_LOAD_FAILED = "Failed to load host information";
  private static final String REASON_HOST_CONFIG_LOAD_FAILED = "Failed to load host configuration";
  private static final String REASON_CONFIG_PUSHER = "Managed by Config Pusher";

  /** Networks used on more other hosts first, then by SSID, PSK, and SSID scanning. */
  private static final Comparator<CandidateHostWifi> CANDIDATE_ORDER =
      comparingInt(CandidateHostWifi::getUsedOnOtherHostsCount)
          .reversed()
          .thenComparing(candidate -> candidate.getWifi().getSsid())
          .thenComparing(candidate -> candidate.getWifi().getPsk())
          .thenComparing(candidate -> candidate.getWifi().getScanSsid(), falseFirst());

  private final LabInfoProvider labInfoProvider;
  private final ConfigurationProvider configurationProvider;
  private final ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  private final ConfigPusherHelper configPusherHelper;
  private final ListeningExecutorService executor;

  @Inject
  AtsHostWifiHandler(
      LabInfoProvider labInfoProvider,
      ConfigurationProvider configurationProvider,
      ConfigServiceCapabilityFactory configServiceCapabilityFactory,
      ConfigPusherHelper configPusherHelper,
      ListeningExecutorService executor) {
    this.labInfoProvider = labInfoProvider;
    this.configurationProvider = configurationProvider;
    this.configServiceCapabilityFactory = configServiceCapabilityFactory;
    this.configPusherHelper = configPusherHelper;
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
          HostEvaluation evaluation = hosts.evaluate(hostName, configPusherHelper);
          if (evaluation.readOnlyReason().equals(REASON_HOST_NOT_FOUND)) {
            throw FeServiceException.notFound(String.format("Host not found: %s", hostName));
          }
          return GetHostWifiConfigResponse.newBuilder()
              .setHostName(hostName)
              .setCurrentWifi(
                  evaluation.writable()
                      ? evaluation.currentWifi()
                      : withoutPassword(evaluation.currentWifi()))
              .setEditable(evaluation.writable())
              .setReadOnlyReason(evaluation.readOnlyReason())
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

    return Futures.transform(
        loadControllerHosts(),
        hosts -> {
          ImmutableList<HostEvaluation> evaluations =
              hostNames.stream()
                  .map(host -> hosts.evaluate(host, configPusherHelper))
                  .collect(toImmutableList());
          return BatchGetHostWifiConfigsResponse.newBuilder()
              .addAllGroups(
                  groupByCurrentWifi(
                      evaluations.stream()
                          .filter(HostEvaluation::writable)
                          .collect(toImmutableList())))
              .addAllReadOnlyHosts(readOnlyHosts(evaluations))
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

    return Futures.transform(
        evaluateHosts(hostNames),
        evaluations -> {
          ImmutableList<HostEvaluation> writable =
              evaluations.stream().filter(HostEvaluation::writable).collect(toImmutableList());
          ImmutableList<HostEvaluation> changing =
              writable.stream()
                  .filter(evaluation -> !evaluation.currentWifi().equals(target))
                  .collect(toImmutableList());
          return PreviewBatchHostWifiConfigUpdateResponse.newBuilder()
              .addAllGroups(groupByCurrentWifi(changing))
              .setAlreadyMatchesCount(writable.size() - changing.size())
              .addAllReadOnlyHosts(readOnlyHosts(evaluations))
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

    return FluentFuture.from(evaluateHosts(ImmutableList.of(hostName)))
        .transformAsync(
            evaluations -> {
              HostEvaluation evaluation = evaluations.get(0);
              if (!evaluation.writable()) {
                return immediateFailedFuture(toFeServiceException(evaluation));
              }
              return Futures.whenAllSucceed(
                      configurationProvider.updateLabConfig(
                          hostName, withWifi(evaluation, target), UniverseScope.SELF))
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

    return FluentFuture.from(evaluateHosts(hostNames))
        .transformAsync(evaluations -> applyHostWifi(evaluations, target), executor);
  }

  private record HostEvaluation(
      String hostName,
      DeviceWifi currentWifi,
      Optional<LabConfig> rawLabConfig,
      boolean writable,
      String readOnlyReason,
      UpdateError.Code errorCode) {

    static HostEvaluation writable(String hostName, Optional<LabConfig> rawLabConfig) {
      return new HostEvaluation(
          hostName,
          extractHostWifi(rawLabConfig),
          rawLabConfig,
          true,
          "",
          UpdateError.Code.CODE_UNSPECIFIED);
    }

    static HostEvaluation readOnly(
        String hostName, DeviceWifi currentWifi, String reason, UpdateError.Code errorCode) {
      return new HostEvaluation(hostName, currentWifi, Optional.empty(), false, reason, errorCode);
    }
  }

  /**
   * Hosts on the controller with their loaded lab configs, or no hosts when the host list could not
   * be loaded.
   */
  private record ControllerHosts(
      Optional<ImmutableSet<String>> knownHosts,
      ImmutableMap<String, ConfigResult<LabConfig>> configByHost) {

    HostEvaluation evaluate(String hostName, ConfigPusherHelper configPusherHelper) {
      if (hostName.isEmpty()) {
        return HostEvaluation.readOnly(
            hostName,
            DeviceWifi.getDefaultInstance(),
            REASON_INVALID_HOST_NAME,
            UpdateError.Code.VALIDATION_ERROR);
      }
      if (knownHosts.isEmpty()) {
        return HostEvaluation.readOnly(
            hostName,
            DeviceWifi.getDefaultInstance(),
            REASON_HOST_INFO_LOAD_FAILED,
            UpdateError.Code.UNKNOWN);
      }
      if (!knownHosts.get().contains(hostName)) {
        return HostEvaluation.readOnly(
            hostName,
            DeviceWifi.getDefaultInstance(),
            REASON_HOST_NOT_FOUND,
            UpdateError.Code.VALIDATION_ERROR);
      }
      ConfigResult<LabConfig> result = configByHost.get(hostName);
      if (result == null || !result.isAvailable()) {
        return HostEvaluation.readOnly(
            hostName,
            DeviceWifi.getDefaultInstance(),
            REASON_HOST_CONFIG_LOAD_FAILED,
            UpdateError.Code.UNKNOWN);
      }
      Optional<LabConfig> labConfig = result.config();
      if (labConfig.isPresent()
          && configPusherHelper.isSectionRestricted(
              HostConfigSection.DEVICE_CONFIG, labConfig.get())) {
        return HostEvaluation.readOnly(
            hostName,
            extractHostWifi(labConfig),
            REASON_CONFIG_PUSHER,
            UpdateError.Code.VALIDATION_ERROR);
      }
      return HostEvaluation.writable(hostName, labConfig);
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
              if (knownHosts.isEmpty()) {
                return immediateFuture(new ControllerHosts(Optional.empty(), ImmutableMap.of()));
              }
              ImmutableList<String> hosts = knownHosts.get().asList();
              return Futures.transform(
                  inWaves(hosts, this::loadSafeLabConfig),
                  configs -> new ControllerHosts(knownHosts, zip(hosts, configs)),
                  executor);
            },
            executor);
  }

  /** Evaluates {@code hostNames}, loading lab configs for those hosts only. */
  private ListenableFuture<ImmutableList<HostEvaluation>> evaluateHosts(
      ImmutableList<String> hostNames) {
    return FluentFuture.from(loadKnownHosts())
        .transformAsync(
            knownHosts -> {
              ImmutableList<String> hostsToFetch =
                  knownHosts
                      .map(known ->
                          hostNames.stream().filter(known::contains).collect(toImmutableList()))
                      .orElse(ImmutableList.of());
              return Futures.transform(
                  inWaves(hostsToFetch, this::loadSafeLabConfig),
                  configs -> {
                    ControllerHosts hosts =
                        new ControllerHosts(knownHosts, zip(hostsToFetch, configs));
                    return hostNames.stream()
                        .map(host -> hosts.evaluate(host, configPusherHelper))
                        .collect(toImmutableList());
                  },
                  executor);
            },
            executor);
  }

  private ListenableFuture<Optional<ImmutableSet<String>>> loadKnownHosts() {
    return FluentFuture.from(
            labInfoProvider.getLabInfoAsync(
                GetLabInfoRequest.getDefaultInstance(), UniverseScope.SELF))
        .transform(response -> Optional.of(extractControllerHostNames(response)), executor)
        .catching(
            Throwable.class,
            t -> {
              logger.atWarning().withCause(t).log("Failed to load host list from LabInfoService");
              return Optional.empty();
            },
            executor);
  }

  private ListenableFuture<BatchUpdateHostWifiConfigsResponse> applyHostWifi(
      ImmutableList<HostEvaluation> evaluations, DeviceWifi target) {
    ImmutableMap<String, UpdateError> readOnlyErrors =
        evaluations.stream()
            .filter(evaluation -> !evaluation.writable())
            .collect(
                toImmutableMap(
                    HostEvaluation::hostName,
                    evaluation ->
                        UpdateError.newBuilder()
                            .setCode(evaluation.errorCode())
                            .setMessage(evaluation.readOnlyReason())
                            .build()));
    ImmutableList<HostEvaluation> writable =
        evaluations.stream().filter(HostEvaluation::writable).collect(toImmutableList());

    return Futures.transform(
        inWaves(writable, evaluation -> writeHostWifi(evaluation, target)),
        writeErrors -> {
          Map<String, UpdateError> errors = new LinkedHashMap<>(readOnlyErrors);
          IntStream.range(0, writable.size())
              .forEach(i ->
                  writeErrors
                      .get(i)
                      .ifPresent(error -> errors.put(writable.get(i).hostName(), error)));
          return BatchUpdateHostWifiConfigsResponse.newBuilder()
              .addAllUpdatedHostNames(
                  writable.stream()
                      .map(HostEvaluation::hostName)
                      .filter(host -> !errors.containsKey(host))
                      .collect(toImmutableList()))
              .putAllErrors(errors)
              .build();
        },
        executor);
  }

  /** Writes {@code target} to one host; the future holds the error, or empty on success. */
  private ListenableFuture<Optional<UpdateError>> writeHostWifi(
      HostEvaluation evaluation, DeviceWifi target) {
    String hostName = evaluation.hostName();
    return FluentFuture.from(
            Futures.whenAllSucceed(
                    configurationProvider.updateLabConfig(
                        hostName, withWifi(evaluation, target), UniverseScope.SELF))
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
  private static LabConfig withWifi(HostEvaluation evaluation, DeviceWifi target) {
    LabConfig.Builder builder =
        evaluation
            .rawLabConfig()
            .map(LabConfig::toBuilder)
            .orElseGet(LabConfig::newBuilder)
            .setHostName(evaluation.hostName());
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

  /** Groups hosts by their current Wi-Fi, largest group first. */
  private static ImmutableList<HostWifiGroup> groupByCurrentWifi(List<HostEvaluation> evaluations) {
    Map<DeviceWifi, ImmutableList<String>> hostsByWifi =
        evaluations.stream()
            .collect(
                groupingBy(
                    HostEvaluation::currentWifi,
                    LinkedHashMap::new,
                    mapping(HostEvaluation::hostName, toImmutableList())));
    return hostsByWifi.entrySet().stream()
        .map(entry ->
            HostWifiGroup.newBuilder()
                .setCurrentWifi(entry.getKey())
                .addAllHostNames(entry.getValue())
                .build())
        .sorted(comparingInt(HostWifiGroup::getHostNamesCount).reversed())
        .collect(toImmutableList());
  }

  private static ImmutableList<ReadOnlyHost> readOnlyHosts(List<HostEvaluation> evaluations) {
    return evaluations.stream()
        .filter(evaluation -> !evaluation.writable())
        .map(evaluation ->
            ReadOnlyHost.newBuilder()
                .setHostName(evaluation.hostName())
                .setCurrentWifi(withoutPassword(evaluation.currentWifi()))
                .setReadOnlyReason(evaluation.readOnlyReason())
                .build())
        .collect(toImmutableList());
  }

  /**
   * Returns {@code wifi} without its password. Only a dialog that can update a host reuses the
   * password, so it is never returned for a host whose Wi-Fi cannot be updated.
   */
  private static DeviceWifi withoutPassword(DeviceWifi wifi) {
    return wifi.toBuilder().clearPsk().build();
  }

  private static FeServiceException toFeServiceException(HostEvaluation evaluation) {
    String reason = evaluation.readOnlyReason();
    if (reason.equals(REASON_HOST_NOT_FOUND)) {
      return FeServiceException.notFound(
          String.format("Host not found: %s", evaluation.hostName()));
    }
    if (evaluation.errorCode() == UpdateError.Code.VALIDATION_ERROR) {
      return FeServiceException.failedPrecondition(reason);
    }
    return FeServiceException.internal(reason);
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
