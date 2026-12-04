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
import static com.google.common.primitives.Booleans.falseFirst;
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
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsCandidateHostWifi;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsHostWifiEntry;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetHostWifiRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetHostWifiResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateHostWifiRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateHostWifiResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfigChangeStatus;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceWifi;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostWifiSuggestionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostWifiSuggestionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostConfigSection;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TargetDeviceWifi;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateError;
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
 * Handler for host-level ATS default Wi-Fi RPCs ({@code GetHostWifiSuggestions}, {@code
 * BatchGetHostWifi}, and {@code BatchUpdateHostWifi}) backed by {@code LabConfig.wifi_config}.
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

  public ListenableFuture<GetHostWifiSuggestionsResponse> getHostWifiSuggestions(
      GetHostWifiSuggestionsRequest request) {
    String excludeHost = request.getExcludeHostName().trim();
    logger.atInfo().log("GetHostWifiSuggestionsRequest: excludeHost=%s", excludeHost);

    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }

    return Futures.transformAsync(
        labInfoProvider.getLabInfoAsync(GetLabInfoRequest.getDefaultInstance(), UniverseScope.SELF),
        labInfoResponse -> {
          ImmutableList<String> hostNames =
              extractControllerHostNames(labInfoResponse).stream()
                  .filter(host -> excludeHost.isEmpty() || !host.equals(excludeHost))
                  .collect(toImmutableList());
          if (hostNames.isEmpty()) {
            return immediateFuture(GetHostWifiSuggestionsResponse.getDefaultInstance());
          }
          return Futures.transform(
              inWaves(hostNames, this::loadSafeLabConfig),
              AtsHostWifiHandler::aggregateHostWifis,
              executor);
        },
        executor);
  }

  public ListenableFuture<BatchGetHostWifiResponse> batchGetHostWifi(
      BatchGetHostWifiRequest request) {
    logger.atInfo().log("BatchGetHostWifiRequest for %d hosts", request.getHostNamesCount());

    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }

    ParsedTargetWifi parsedTarget = parseOptionalTargetWifi(request.getTarget());
    if (parsedTarget.invalidReason().isPresent()) {
      return immediateFailedFuture(
          FeServiceException.invalidArgument(parsedTarget.invalidReason().get()));
    }

    ImmutableList<String> distinctHosts = normalizeDistinctHostNames(request.getHostNamesList());
    if (distinctHosts.size() > MAX_BATCH_HOST_NAMES) {
      return immediateFailedFuture(
          FeServiceException.invalidArgument(
              String.format(
                  "A batch request accepts at most %d hosts, got %d.",
                  MAX_BATCH_HOST_NAMES, distinctHosts.size())));
    }
    if (distinctHosts.isEmpty()) {
      return immediateFuture(BatchGetHostWifiResponse.getDefaultInstance());
    }

    return Futures.transform(
        evaluateHosts(distinctHosts),
        evaluations ->
            BatchGetHostWifiResponse.newBuilder()
                .addAllEntries(
                    evaluations.stream()
                        .map(eval -> buildEntry(eval, parsedTarget))
                        .collect(toImmutableList()))
                .build(),
        executor);
  }

  public ListenableFuture<BatchUpdateHostWifiResponse> batchUpdateHostWifi(
      BatchUpdateHostWifiRequest request) {
    logger.atInfo().log("BatchUpdateHostWifiRequest for %d hosts", request.getHostNamesCount());

    Optional<FeServiceException> unavailable = checkAvailability();
    if (unavailable.isPresent()) {
      return immediateFailedFuture(unavailable.get());
    }

    ParsedTargetWifi parsedTarget = parseOptionalTargetWifi(request.getTarget());
    if (parsedTarget.invalidReason().isPresent() || parsedTarget.mode() == TargetMode.UNSET) {
      return immediateFailedFuture(
          FeServiceException.invalidArgument(
              parsedTarget
                  .invalidReason()
                  .orElse("Target Wi-Fi must be set (clearWifi, or wifi with a non-blank ssid).")));
    }

    ImmutableList<String> distinctHosts = normalizeDistinctHostNames(request.getHostNamesList());
    if (distinctHosts.size() > MAX_BATCH_HOST_NAMES) {
      return immediateFailedFuture(
          FeServiceException.invalidArgument(
              String.format(
                  "A batch request accepts at most %d hosts, got %d.",
                  MAX_BATCH_HOST_NAMES, distinctHosts.size())));
    }
    if (distinctHosts.isEmpty()) {
      return immediateFuture(BatchUpdateHostWifiResponse.getDefaultInstance());
    }

    return FluentFuture.from(evaluateHosts(distinctHosts))
        .transformAsync(evaluations -> applyHostWifiUpdates(evaluations, parsedTarget), executor);
  }

  private enum TargetMode {
    UNSET,
    CLEAR,
    WIFI
  }

  private record ParsedTargetWifi(
      TargetMode mode, DeviceWifi wifi, Optional<String> invalidReason) {}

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

  private record HostWriteResult(String hostName, Optional<UpdateError> error) {}

  private Optional<FeServiceException> checkAvailability() {
    try {
      configServiceCapabilityFactory.create(UniverseScope.SELF).checkConfigServiceAvailability();
      return Optional.empty();
    } catch (UnsupportedOperationException e) {
      return Optional.of(FeServiceException.failedPrecondition(e.getMessage()));
    }
  }

  private ListenableFuture<ImmutableList<HostEvaluation>> evaluateHosts(
      ImmutableList<String> hostNames) {
    ListenableFuture<Optional<ImmutableSet<String>>> knownHostsFuture =
        FluentFuture.from(
                labInfoProvider.getLabInfoAsync(
                    GetLabInfoRequest.getDefaultInstance(), UniverseScope.SELF))
            .transform(
                response -> Optional.of(ImmutableSet.copyOf(extractControllerHostNames(response))),
                executor)
            .catching(
                Throwable.class,
                t -> {
                  logger.atWarning().withCause(t).log(
                      "Failed to load host list from LabInfoService");
                  return Optional.empty();
                },
                executor);

    return Futures.transformAsync(
        knownHostsFuture,
        knownHostsOpt -> {
          if (knownHostsOpt.isEmpty()) {
            return immediateFuture(
                hostNames.stream()
                    .map(host ->
                        HostEvaluation.readOnly(
                            host,
                            DeviceWifi.getDefaultInstance(),
                            REASON_HOST_INFO_LOAD_FAILED,
                            UpdateError.Code.UNKNOWN))
                    .collect(toImmutableList()));
          }
          ImmutableSet<String> knownHosts = knownHostsOpt.get();
          ImmutableList<String> hostsToFetch =
              hostNames.stream()
                  .filter(host -> !host.isEmpty() && knownHosts.contains(host))
                  .collect(toImmutableList());

          return Futures.transform(
              inWaves(hostsToFetch, this::loadSafeLabConfig),
              fetchedConfigs -> {
                ImmutableMap<String, ConfigResult<LabConfig>> configByHost =
                    IntStream.range(0, hostsToFetch.size())
                        .boxed()
                        .collect(toImmutableMap(hostsToFetch::get, fetchedConfigs::get));
                return hostNames.stream()
                    .map(host -> resolveHostEvaluation(host, knownHosts, configByHost))
                    .collect(toImmutableList());
              },
              executor);
        },
        executor);
  }

  private HostEvaluation resolveHostEvaluation(
      String hostName,
      ImmutableSet<String> knownHosts,
      ImmutableMap<String, ConfigResult<LabConfig>> configByHost) {
    if (hostName.isEmpty()) {
      return HostEvaluation.readOnly(
          hostName,
          DeviceWifi.getDefaultInstance(),
          REASON_INVALID_HOST_NAME,
          UpdateError.Code.VALIDATION_ERROR);
    }
    if (!knownHosts.contains(hostName)) {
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

  private ListenableFuture<BatchUpdateHostWifiResponse> applyHostWifiUpdates(
      ImmutableList<HostEvaluation> evaluations, ParsedTargetWifi parsedTarget) {
    Map<String, UpdateError> errors = new LinkedHashMap<>();
    ImmutableList<HostEvaluation> writableHosts =
        evaluations.stream()
            .filter(eval -> {
              if (!eval.writable()) {
                errors.put(
                    eval.hostName(),
                    UpdateError.newBuilder()
                        .setCode(eval.errorCode())
                        .setMessage(eval.readOnlyReason())
                        .build());
                return false;
              }
              return true;
            })
            .collect(toImmutableList());

    if (writableHosts.isEmpty()) {
      return immediateFuture(BatchUpdateHostWifiResponse.newBuilder().putAllErrors(errors).build());
    }

    return Futures.transform(
        inWaves(writableHosts, eval -> writeHostWifi(eval, parsedTarget)),
        writeResults -> {
          for (HostWriteResult result : writeResults) {
            result.error().ifPresent(err -> errors.put(result.hostName(), err));
          }
          return BatchUpdateHostWifiResponse.newBuilder().putAllErrors(errors).build();
        },
        executor);
  }

  private ListenableFuture<HostWriteResult> writeHostWifi(
      HostEvaluation evaluation, ParsedTargetWifi parsedTarget) {
    String hostName = evaluation.hostName();
    LabConfig.Builder builder =
        evaluation
            .rawLabConfig()
            .map(LabConfig::toBuilder)
            .orElseGet(LabConfig::newBuilder)
            .setHostName(hostName);
    if (parsedTarget.mode() == TargetMode.WIFI) {
      DeviceWifi wifi = parsedTarget.wifi();
      builder.setWifiConfig(
          WifiConfig.newBuilder()
              .setSsid(wifi.getSsid())
              .setPsk(wifi.getPsk())
              .setScanSsid(wifi.getScanSsid()));
    } else {
      builder.clearWifiConfig();
    }

    return FluentFuture.from(
            Futures.whenAllSucceed(
                    configurationProvider.updateLabConfig(
                        hostName, builder.build(), UniverseScope.SELF))
                .call(() -> new HostWriteResult(hostName, Optional.empty()), executor))
        .catching(
            Throwable.class,
            t -> {
              logger.atWarning().withCause(t).log(
                  "Failed to update host Wi-Fi config for %s", hostName);
              String message =
                  t.getMessage() != null && !t.getMessage().isEmpty()
                      ? t.getMessage()
                      : "Failed to update host Wi-Fi configuration.";
              return new HostWriteResult(
                  hostName,
                  Optional.of(
                      UpdateError.newBuilder()
                          .setCode(UpdateError.Code.UNKNOWN)
                          .setMessage(message)
                          .build()));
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

  private static ImmutableList<String> normalizeDistinctHostNames(List<String> hostNames) {
    return hostNames.stream().map(String::trim).distinct().collect(toImmutableList());
  }

  private static ImmutableList<String> extractControllerHostNames(GetLabInfoResponse response) {
    if (!response.getLabQueryResult().hasLabView()) {
      return ImmutableList.of();
    }
    return response.getLabQueryResult().getLabView().getLabDataList().stream()
        .flatMap(labData -> {
          String labHost = labData.getLabInfo().getLabLocator().getHostName().trim();
          Stream<String> fromDevices =
              labData.getDeviceList().getDeviceInfoList().stream()
                  .map(info -> info.getDeviceLocator().getLabLocator().getHostName().trim());
          return Stream.concat(Stream.of(labHost), fromDevices);
        })
        .filter(host -> !host.isEmpty())
        .distinct()
        .collect(toImmutableList());
  }

  private static DeviceWifi extractHostWifi(Optional<LabConfig> labConfigOpt) {
    if (labConfigOpt.isEmpty() || !labConfigOpt.get().hasWifiConfig()) {
      return DeviceWifi.getDefaultInstance();
    }
    WifiConfig wifi = labConfigOpt.get().getWifiConfig();
    if (wifi.getSsid().isEmpty()) {
      return DeviceWifi.getDefaultInstance();
    }
    return DeviceWifi.newBuilder()
        .setSsid(wifi.getSsid())
        .setPsk(wifi.getPsk())
        .setScanSsid(wifi.getScanSsid())
        .build();
  }

  private static GetHostWifiSuggestionsResponse aggregateHostWifis(
      List<ConfigResult<LabConfig>> results) {
    Map<DeviceWifi, Long> counts =
        results.stream()
            .filter(ConfigResult::isAvailable)
            .map(result -> extractHostWifi(result.config()))
            .filter(wifi -> !wifi.getSsid().isEmpty())
            .collect(groupingBy(identity(), counting()));

    Comparator<AtsCandidateHostWifi> comparator =
        comparingInt(AtsCandidateHostWifi::getHostCount)
            .reversed()
            .thenComparing(c -> c.getWifi().getSsid())
            .thenComparing(c -> c.getWifi().getPsk())
            .thenComparing(c -> c.getWifi().getScanSsid(), falseFirst());

    ImmutableList<AtsCandidateHostWifi> candidateWifis =
        counts.entrySet().stream()
            .map(entry ->
                AtsCandidateHostWifi.newBuilder()
                    .setWifi(entry.getKey())
                    .setHostCount((int) Math.min(entry.getValue(), Integer.MAX_VALUE))
                    .build())
            .sorted(comparator)
            .collect(toImmutableList());

    return GetHostWifiSuggestionsResponse.newBuilder().addAllCandidateWifis(candidateWifis).build();
  }

  private static AtsHostWifiEntry buildEntry(
      HostEvaluation evaluation, ParsedTargetWifi parsedTarget) {
    DeviceWifi currentWifi = evaluation.currentWifi();
    DeviceConfigChangeStatus status;
    if (!evaluation.writable()) {
      status = DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY;
    } else if (parsedTarget.mode() == TargetMode.UNSET) {
      status = DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE;
    } else if (parsedTarget.mode() == TargetMode.CLEAR) {
      status =
          currentWifi.getSsid().isEmpty()
              ? DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES
              : DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE;
    } else {
      status =
          currentWifi.equals(parsedTarget.wifi())
              ? DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES
              : DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE;
    }

    return AtsHostWifiEntry.newBuilder()
        .setHostName(evaluation.hostName())
        .setCurrentWifi(currentWifi)
        .setStatus(status)
        .setReadOnlyReason(evaluation.readOnlyReason())
        .build();
  }

  private static ParsedTargetWifi parseOptionalTargetWifi(TargetDeviceWifi target) {
    return switch (target.getTargetCase()) {
      case CLEAR_WIFI ->
          new ParsedTargetWifi(TargetMode.CLEAR, DeviceWifi.getDefaultInstance(), Optional.empty());
      case WIFI -> {
        String ssid = target.getWifi().getSsid().trim();
        if (ssid.isEmpty()) {
          yield new ParsedTargetWifi(
              TargetMode.UNSET,
              DeviceWifi.getDefaultInstance(),
              Optional.of("Target Wi-Fi ssid must not be blank; use clearWifi to clear."));
        }
        yield new ParsedTargetWifi(
            TargetMode.WIFI,
            DeviceWifi.newBuilder()
                .setSsid(ssid)
                .setPsk(target.getWifi().getPsk())
                .setScanSsid(target.getWifi().getScanSsid())
                .build(),
            Optional.empty());
      }
      case TARGET_NOT_SET ->
          new ParsedTargetWifi(TargetMode.UNSET, DeviceWifi.getDefaultInstance(), Optional.empty());
    };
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
