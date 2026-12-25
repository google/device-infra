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

import static com.google.common.base.Strings.isNullOrEmpty;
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
import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.Lists;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigUtil;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchDimensionFailure;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigDimensionKey;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfiguredDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimensionApply;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimensionChange;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimensionTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateError;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.inject.Singleton;

/**
 * Shared validation, conversion, and controller-snapshot helpers for ATS {@code ConfigService}
 * handlers.
 *
 * <p>ATS devices always use their own {@link DeviceConfig} (never host shared device config mode,
 * Config Pusher, or 1P Cloud IAM). Read failures fail the RPC with {@code INTERNAL} rather than
 * treating unreadable devices as empty or read-only.
 */
@Singleton
public final class AtsConfigSupport {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /** Maximum number of distinct device targets accepted by one ATS batch request. */
  public static final int MAX_BATCH_DEVICE_IDS = 1000;

  /** Composite identity of a configurable dimension across supported and required lists. */
  public record DimensionKey(String name, DimensionList dimensionList) {}

  /** One device reported on the controller with its stored {@link DeviceConfig}, if any. */
  public record AtsDeviceConfigEntry(
      String deviceId, String hostName, Optional<DeviceConfig> rawDeviceConfig) {

    /** Returns the stored {@link DeviceConfig}, or the default empty config when none is stored. */
    public DeviceConfig deviceConfig() {
      return rawDeviceConfig.orElse(DeviceConfig.getDefaultInstance());
    }
  }

  /** Snapshot of all devices reported on the controller with their stored device configs. */
  public record ControllerDevicesSnapshot(ImmutableList<AtsDeviceConfigEntry> devices) {}

  private final LabInfoProvider labInfoProvider;
  private final ConfigurationProvider configurationProvider;
  private final ListeningExecutorService executor;

  @Inject
  AtsConfigSupport(
      LabInfoProvider labInfoProvider,
      ConfigurationProvider configurationProvider,
      ListeningExecutorService executor) {
    this.labInfoProvider = labInfoProvider;
    this.configurationProvider = configurationProvider;
    this.executor = executor;
  }

  /**
   * Returns normalized {@code devices} (with trimmed {@code host_name}) without duplicates, in
   * first-occurrence order.
   */
  public static ImmutableList<DeviceTarget> distinctTargets(List<DeviceTarget> devices) {
    return devices.stream()
        .map(target ->
            DeviceTarget.newBuilder()
                .setDeviceId(target.getDeviceId())
                .setHostName(target.getHostName().trim())
                .build())
        .distinct()
        .collect(toImmutableList());
  }

  /**
   * Returns an error message when {@code devices} exceeds {@link #MAX_BATCH_DEVICE_IDS} distinct
   * targets.
   */
  public static Optional<String> checkDeviceTargetCount(List<DeviceTarget> devices) {
    int count = distinctTargets(devices).size();
    return count > MAX_BATCH_DEVICE_IDS
        ? Optional.of(
            String.format(
                "A batch request accepts at most %d devices, got %d.", MAX_BATCH_DEVICE_IDS, count))
        : Optional.empty();
  }

  /**
   * Returns an error message when two resolved targets give one {@code device_id} different hosts.
   * A target whose host is still empty matched no reported device; it is skipped here so that the
   * caller reports it as not found.
   */
  private static Optional<String> checkNoDuplicateDeviceIdsAcrossHosts(
      ImmutableList<DeviceTarget> resolvedTargets) {
    Map<String, String> hostByDeviceId = new LinkedHashMap<>();
    for (DeviceTarget target : resolvedTargets) {
      String deviceId = target.getDeviceId();
      String hostName = target.getHostName();
      if (hostName.isEmpty()) {
        continue;
      }
      String existingHost = hostByDeviceId.putIfAbsent(deviceId, hostName);
      if (existingHost != null && !existingHost.equals(hostName)) {
        return Optional.of(
            String.format(
                "Duplicate device ID %s across different hosts (%s, %s) cannot be updated in the"
                    + " same batch.",
                deviceId, existingHost, hostName));
      }
    }
    return Optional.empty();
  }

  /**
   * Extracts the ordered dimensions operators configure from {@code basicConfig}: keys they may set
   * in each list, with non-blank values. Other entries, such as {@code subdevice_dimensions} or
   * keys that OmniLab detects automatically, are left out, and {@link
   * #replaceConfigurableDimensions} keeps them on every save.
   */
  public static ImmutableList<ConfiguredDimension> extractConfiguredDimensions(
      BasicDeviceConfig basicConfig, BatchDeviceConfigPolicy policy) {
    DeviceCompositeDimension composite = basicConfig.getCompositeDimension();
    return Stream.concat(
            groupDimensions(
                    composite.getSupportedDimensionList(),
                    DimensionList.DIMENSION_LIST_SUPPORTED,
                    policy)
                .entrySet()
                .stream()
                .map(entry ->
                    configuredDimension(
                        entry.getKey(), DimensionList.DIMENSION_LIST_SUPPORTED, entry.getValue())),
            groupDimensions(
                    composite.getRequiredDimensionList(),
                    DimensionList.DIMENSION_LIST_REQUIRED,
                    policy)
                .entrySet()
                .stream()
                .map(entry ->
                    configuredDimension(
                        entry.getKey(), DimensionList.DIMENSION_LIST_REQUIRED, entry.getValue())))
        .collect(toImmutableList());
  }

  /**
   * Extracts the ordered template dimensions operators configure from a {@link BasicDeviceConfig}.
   */
  public static ImmutableList<TemplateDimension> extractTemplateDimensions(
      BasicDeviceConfig basicConfig, BatchDeviceConfigPolicy policy) {
    return extractConfiguredDimensions(basicConfig, policy).stream()
        .map(AtsConfigSupport::toTemplateDimension)
        .collect(toImmutableList());
  }

  /** Converts a configured dimension to a template dimension without a differing count. */
  public static TemplateDimension toTemplateDimension(ConfiguredDimension dimension) {
    return TemplateDimension.newBuilder()
        .setName(dimension.getName())
        .setDimensionList(dimension.getDimensionList())
        .addAllValues(dimension.getValuesList())
        .build();
  }

  /**
   * Counts the configurable dimension keys configured on the devices of {@code snapshot}, ranked by
   * {@code device_count} descending, then name, then dimension list.
   */
  public static ImmutableList<ConfigDimensionKey> countCandidateKeys(
      ControllerDevicesSnapshot snapshot, BatchDeviceConfigPolicy policy) {
    Map<DimensionKey, Long> counts =
        snapshot.devices().stream()
            .flatMap(entry ->
                extractConfiguredDimensions(entry.deviceConfig().getBasicConfig(), policy).stream())
            .map(dimension -> new DimensionKey(dimension.getName(), dimension.getDimensionList()))
            .collect(groupingBy(identity(), counting()));

    Comparator<ConfigDimensionKey> comparator =
        comparingInt(ConfigDimensionKey::getDeviceCount)
            .reversed()
            .thenComparing(ConfigDimensionKey::getDimensionName)
            .thenComparingInt(ConfigDimensionKey::getDimensionListValue);

    return counts.entrySet().stream()
        .map(entry ->
            ConfigDimensionKey.newBuilder()
                .setDimensionName(entry.getKey().name())
                .setDimensionList(entry.getKey().dimensionList())
                .setDeviceCount(saturatedCount(entry.getValue()))
                .build())
        .sorted(comparator)
        .collect(toImmutableList());
  }

  /**
   * Validates and normalizes the full desired dimension list of a template or single-device update.
   */
  public static ImmutableList<ConfiguredDimension> normalizeAndValidateDimensions(
      List<ConfiguredDimension> rawDimensions, BatchDeviceConfigPolicy policy) {
    Set<DimensionKey> seen = new HashSet<>();
    ImmutableList.Builder<ConfiguredDimension> out = ImmutableList.builder();
    for (ConfiguredDimension dim : rawDimensions) {
      String name = BatchDeviceConfigUtil.cleanDimensionName(dim.getName());
      DimensionList list = dim.getDimensionList();
      validateKeyAndUniqueness(name, list, seen, policy);
      out.add(configuredDimension(name, list, validateNonEmptyValues(name, dim.getValuesList())));
    }
    return out.build();
  }

  /** Validates and normalizes the target dimensions of a template drift query. */
  public static ImmutableList<DimensionKey> normalizeAndValidateDriftTargets(
      List<TemplateDimensionTarget> rawTargets, BatchDeviceConfigPolicy policy) {
    if (rawTargets.isEmpty()) {
      throw FeServiceException.invalidArgument("At least one dimension must be requested.");
    }
    Set<DimensionKey> seen = new HashSet<>();
    ImmutableList.Builder<DimensionKey> out = ImmutableList.builder();
    for (TemplateDimensionTarget target : rawTargets) {
      String name = BatchDeviceConfigUtil.cleanDimensionName(target.getName());
      DimensionList list = target.getDimensionList();
      validateKeyAndUniqueness(name, list, seen, policy);
      out.add(new DimensionKey(name, list));
    }
    return out.build();
  }

  /**
   * Validates and normalizes the per-dimension entries of an apply request. An entry with no values
   * removes the dimension from its devices.
   */
  public static ImmutableList<TemplateDimensionApply> normalizeAndValidateApplies(
      List<TemplateDimensionApply> rawApplies, BatchDeviceConfigPolicy policy) {
    if (rawApplies.isEmpty()) {
      throw FeServiceException.invalidArgument("At least one dimension must be applied.");
    }
    Set<DimensionKey> seen = new HashSet<>();
    ImmutableList.Builder<TemplateDimensionApply> out = ImmutableList.builder();
    for (TemplateDimensionApply apply : rawApplies) {
      String name = BatchDeviceConfigUtil.cleanDimensionName(apply.getName());
      DimensionList list = apply.getDimensionList();
      validateKeyAndUniqueness(name, list, seen, policy);
      ImmutableList<String> values = BatchDeviceConfigUtil.normalizeValues(apply.getValuesList());
      if (apply.getValuesCount() > 0 && values.isEmpty()) {
        throw FeServiceException.invalidArgument(
            String.format(
                "Values for dimension \"%s\" must not be blank; pass an empty list to remove it.",
                name));
      }
      Optional<String> valueError = BatchDeviceConfigUtil.checkDimensionValues(name, values);
      if (valueError.isPresent()) {
        throw FeServiceException.invalidArgument(valueError.get());
      }
      ImmutableList<DeviceTarget> devices = distinctTargets(apply.getDevicesList());
      if (devices.isEmpty()) {
        throw FeServiceException.invalidArgument(
            String.format("Select at least one device for dimension \"%s\".", name));
      }
      out.add(
          TemplateDimensionApply.newBuilder()
              .setName(name)
              .setDimensionList(list)
              .addAllValues(values)
              .addAllDevices(devices)
              .build());
    }
    return out.build();
  }

  /**
   * Returns {@code existing} with the entries operators configure replaced by {@code dimensions}.
   * Every other entry, such as {@code subdevice_dimensions} or a key that OmniLab detects
   * automatically, stays as it is, since callers neither see nor send it.
   */
  public static DeviceCompositeDimension replaceConfigurableDimensions(
      DeviceCompositeDimension existing,
      List<ConfiguredDimension> dimensions,
      BatchDeviceConfigPolicy policy) {
    return DeviceCompositeDimension.newBuilder()
        .addAllSupportedDimension(
            replaceConfigurableEntries(
                existing.getSupportedDimensionList(),
                DimensionList.DIMENSION_LIST_SUPPORTED,
                dimensions,
                policy))
        .addAllRequiredDimension(
            replaceConfigurableEntries(
                existing.getRequiredDimensionList(),
                DimensionList.DIMENSION_LIST_REQUIRED,
                dimensions,
                policy))
        .build();
  }

  /** Populates per-dimension {@code differing_device_count} on each template dimension. */
  public static ImmutableList<TemplateDimension> decorateWithDifferingCounts(
      List<TemplateDimension> templateDimensions, ControllerDevicesSnapshot snapshot) {
    return templateDimensions.stream()
        .map(dim ->
            dim.toBuilder()
                .setDifferingDeviceCount(
                    countDifferingDevices(
                        snapshot,
                        new CanonicalTarget(
                            dim.getName(),
                            dim.getDimensionList(),
                            BatchDeviceConfigUtil.canonicalizeValues(dim.getValuesList()))))
                .build())
        .collect(toImmutableList());
  }

  /**
   * Populates per-change {@code differing_device_count} against the saved values of each change.
   */
  public static ImmutableList<TemplateDimensionChange> decorateChangesWithDifferingCounts(
      List<TemplateDimensionChange> changes, ControllerDevicesSnapshot snapshot) {
    return changes.stream()
        .map(change ->
            change.toBuilder()
                .setDifferingDeviceCount(countDifferingDevices(snapshot, toCanonicalTarget(change)))
                .build())
        .collect(toImmutableList());
  }

  /** Counts distinct controller devices differing on at least one dimension in {@code changes}. */
  public static int countDistinctChangeDifferingDevices(
      List<TemplateDimensionChange> changes, ControllerDevicesSnapshot snapshot) {
    return countDevicesDifferingOnAny(
        snapshot,
        changes.stream().map(AtsConfigSupport::toCanonicalTarget).collect(toImmutableList()));
  }

  /** Returns the configured values of {@code entry} for one dimension. */
  public static ImmutableList<String> configuredValues(
      AtsDeviceConfigEntry entry, String name, DimensionList dimensionList) {
    return BatchDeviceConfigUtil.getDimensionValues(
        entry.deviceConfig().getBasicConfig(), name, dimensionList);
  }

  /** Returns whether {@code entry} differs from {@code canonicalValues} for one dimension. */
  public static boolean differsFrom(
      AtsDeviceConfigEntry entry,
      String name,
      DimensionList dimensionList,
      ImmutableList<String> canonicalValues) {
    return !BatchDeviceConfigUtil.canonicalizeValues(configuredValues(entry, name, dimensionList))
        .equals(canonicalValues);
  }

  /** Finds a device in {@code snapshot} by {@code deviceId} and optional {@code requestedHost}. */
  public static Optional<AtsDeviceConfigEntry> findDevice(
      ControllerDevicesSnapshot snapshot, String deviceId, String requestedHost) {
    return snapshot.devices().stream()
        .filter(entry ->
            entry.deviceId().equals(deviceId)
                && (requestedHost.isEmpty() || entry.hostName().equals(requestedHost)))
        .findFirst();
  }

  /**
   * Loads all devices currently reported on the controller together with their stored {@link
   * DeviceConfig}s. Fails with {@code INTERNAL} if either {@code LabInfoService} or {@code
   * DeviceConfigService} fails.
   */
  public ListenableFuture<ControllerDevicesSnapshot> loadControllerDevicesSnapshot() {
    return FluentFuture.from(loadControllerDevices())
        .transformAsync(
            devices -> {
              ImmutableList<String> validIds =
                  devices.stream()
                      .map(DeviceTarget::getDeviceId)
                      .filter(BatchDeviceConfigUtil::isValidDeviceUuid)
                      .distinct()
                      .collect(toImmutableList());
              return Futures.transform(
                  loadDeviceConfigMap(validIds),
                  configsById ->
                      new ControllerDevicesSnapshot(
                          devices.stream()
                              .map(target ->
                                  new AtsDeviceConfigEntry(
                                      target.getDeviceId(),
                                      target.getHostName(),
                                      Optional.ofNullable(configsById.get(target.getDeviceId()))))
                              .collect(toImmutableList())),
                  directExecutor());
            },
            executor);
  }

  /** Loads all devices currently reported on the controller from {@code LabInfoService}. */
  public ListenableFuture<ImmutableList<DeviceTarget>> loadControllerDevices() {
    return FluentFuture.from(
            labInfoProvider.getLabInfoAsync(
                GetLabInfoRequest.getDefaultInstance(), UniverseScope.SELF))
        .transform(AtsConfigSupport::extractControllerDevices, executor)
        .catchingAsync(
            Throwable.class,
            t -> {
              logger.atWarning().withCause(t).log(
                  "Failed to load controller devices from LabInfoService");
              return immediateFailedFuture(
                  t instanceof FeServiceException
                      ? t
                      : FeServiceException.internal("Failed to load device information."));
            },
            directExecutor());
  }

  /**
   * Loads stored {@link DeviceConfig}s for {@code validDeviceIds} in bounded chunks. Fails with
   * {@code INTERNAL} if {@code DeviceConfigService} fails.
   */
  public ListenableFuture<ImmutableMap<String, DeviceConfig>> loadDeviceConfigMap(
      List<String> validDeviceIds) {
    ImmutableList<String> distinctIds =
        validDeviceIds.stream().distinct().collect(toImmutableList());
    if (distinctIds.isEmpty()) {
      return immediateFuture(ImmutableMap.of());
    }
    ListenableFuture<ImmutableMap<String, DeviceConfig>> result =
        immediateFuture(ImmutableMap.of());
    for (List<String> chunk : Lists.partition(distinctIds, MAX_BATCH_DEVICE_IDS)) {
      result =
          Futures.transformAsync(
              result,
              accumulated ->
                  FluentFuture.from(
                          configurationProvider.getDeviceConfigs(chunk, UniverseScope.SELF))
                      .transform(
                          configs -> {
                            Map<String, DeviceConfig> merged = new LinkedHashMap<>(accumulated);
                            configs.stream()
                                .filter(config -> !config.getUuid().isEmpty())
                                .forEach(config -> merged.putIfAbsent(config.getUuid(), config));
                            return ImmutableMap.copyOf(merged);
                          },
                          directExecutor())
                      .catchingAsync(
                          Throwable.class,
                          t -> {
                            logger.atWarning().withCause(t).log(
                                "Failed to load device configs for %d devices", chunk.size());
                            return immediateFailedFuture(
                                t instanceof FeServiceException
                                    ? t
                                    : FeServiceException.internal(
                                        "Failed to load device configuration."));
                          },
                          directExecutor()),
              directExecutor());
    }
    return result;
  }

  /** Result of committing a batch of ATS device configuration updates. */
  public record BatchUpdateResult(
      int updatedCount,
      ImmutableList<BatchDimensionFailure> failures,
      ImmutableMap<String, UpdateError> errors) {}

  /**
   * Resolves {@code targets} against the controller's live devices and stored configs, commits
   * mutated configs for every valid found target, and returns per-device errors.
   *
   * <p>Does not apply the {@code BatchUpdateDeviceDimensionConfigs}-specific duplicate {@code
   * device_id} rejection so {@code ApplyDeviceConfigTemplate} keeps its existing contract.
   */
  public ListenableFuture<ImmutableMap<String, UpdateError>> commitDeviceConfigUpdates(
      List<DeviceTarget> targets,
      UnaryOperator<DeviceConfig> configMutator,
      String defaultErrorMessage) {
    ImmutableList<DeviceTarget> distinct = distinctTargets(targets);
    if (distinct.isEmpty()) {
      return immediateFuture(ImmutableMap.of());
    }
    ImmutableList<String> validIds =
        distinct.stream()
            .map(DeviceTarget::getDeviceId)
            .filter(BatchDeviceConfigUtil::isValidDeviceUuid)
            .distinct()
            .collect(toImmutableList());

    ListenableFuture<ImmutableList<DeviceTarget>> controllerDevicesFuture = loadControllerDevices();
    ListenableFuture<ImmutableMap<String, DeviceConfig>> deviceConfigsFuture =
        loadDeviceConfigMap(validIds);

    return Futures.whenAllSucceed(controllerDevicesFuture, deviceConfigsFuture)
        .callAsync(
            () ->
                Futures.transform(
                    writeDeviceConfigUpdates(
                        distinct,
                        Futures.getDone(controllerDevicesFuture),
                        Futures.getDone(deviceConfigsFuture),
                        configMutator,
                        defaultErrorMessage),
                    BatchUpdateResult::errors,
                    directExecutor()),
            executor);
  }

  /**
   * Resolves {@code targets} against the controller's live devices and stored configs. Empty-host
   * aliases are resolved first (rejecting ambiguous multi-host matches with {@code
   * INVALID_ARGUMENT}), then duplicate {@code device_id}s across different hosts are rejected with
   * {@code INVALID_ARGUMENT} before writing.
   *
   * <p>Note: {@code DeviceConfigService} indexes {@code DeviceConfig} globally by {@code
   * device_uuid}, so even a single host-qualified target writes the shared config for that UUID.
   */
  public ListenableFuture<BatchUpdateResult> commitDeviceConfigUpdatesWithDetails(
      List<DeviceTarget> targets,
      UnaryOperator<DeviceConfig> configMutator,
      String defaultErrorMessage) {
    ImmutableList<DeviceTarget> distinct = distinctTargets(targets);
    if (distinct.isEmpty()) {
      return immediateFuture(new BatchUpdateResult(0, ImmutableList.of(), ImmutableMap.of()));
    }
    ImmutableList<String> validIds =
        distinct.stream()
            .map(DeviceTarget::getDeviceId)
            .filter(BatchDeviceConfigUtil::isValidDeviceUuid)
            .distinct()
            .collect(toImmutableList());

    ListenableFuture<ImmutableList<DeviceTarget>> controllerDevicesFuture = loadControllerDevices();
    ListenableFuture<ImmutableMap<String, DeviceConfig>> deviceConfigsFuture =
        loadDeviceConfigMap(validIds);

    return Futures.whenAllSucceed(controllerDevicesFuture, deviceConfigsFuture)
        .callAsync(
            () -> {
              ImmutableList<DeviceTarget> controllerDevices =
                  Futures.getDone(controllerDevicesFuture);
              ImmutableList<DeviceTarget> resolved =
                  resolveAndValidateTargets(distinct, controllerDevices);
              return writeDeviceConfigUpdates(
                  resolved,
                  controllerDevices,
                  Futures.getDone(deviceConfigsFuture),
                  configMutator,
                  defaultErrorMessage);
            },
            executor);
  }

  /**
   * Resolves empty-host aliases against {@code controllerDevices}, deduplicates identical resolved
   * targets, and throws {@code INVALID_ARGUMENT} if an empty-host target matches multiple hosts or
   * if two resolved targets share a {@code device_id} with different {@code host_name} values.
   */
  public static ImmutableList<DeviceTarget> resolveAndValidateTargets(
      List<DeviceTarget> rawTargets, List<DeviceTarget> controllerDevices) {
    ImmutableList<DeviceTarget> distinct = distinctTargets(rawTargets);
    Map<String, Set<String>> hostsById = new LinkedHashMap<>();
    for (DeviceTarget known : controllerDevices) {
      hostsById
          .computeIfAbsent(known.getDeviceId(), ignored -> new TreeSet<>())
          .add(known.getHostName());
    }
    ImmutableList<DeviceTarget> resolved =
        distinct.stream()
            .map(target -> resolveTarget(target, hostsById))
            .distinct()
            .collect(toImmutableList());
    Optional<String> conflict = checkNoDuplicateDeviceIdsAcrossHosts(resolved);
    if (conflict.isPresent()) {
      throw FeServiceException.invalidArgument(conflict.get());
    }
    return resolved;
  }

  private static DeviceTarget resolveTarget(
      DeviceTarget target, Map<String, Set<String>> hostsById) {
    if (!target.getHostName().isEmpty()) {
      return target;
    }
    Set<String> matches = hostsById.getOrDefault(target.getDeviceId(), ImmutableSet.of());
    if (matches.size() > 1) {
      throw FeServiceException.invalidArgument(
          String.format(
              "Ambiguous device ID %s matches multiple hosts (%s); specify host_name.",
              target.getDeviceId(), String.join(", ", matches)));
    }
    if (matches.size() == 1) {
      return target.toBuilder().setHostName(matches.iterator().next()).build();
    }
    return target;
  }

  private ListenableFuture<BatchUpdateResult> writeDeviceConfigUpdates(
      ImmutableList<DeviceTarget> targets,
      ImmutableList<DeviceTarget> controllerDevices,
      ImmutableMap<String, DeviceConfig> deviceConfigs,
      UnaryOperator<DeviceConfig> configMutator,
      String defaultErrorMessage) {
    Map<String, BatchDimensionFailure> failuresByDeviceId = new LinkedHashMap<>();
    Map<String, DeviceConfig> configsToUpdate = new LinkedHashMap<>();
    Map<String, DeviceTarget> targetByDeviceId = new LinkedHashMap<>();

    for (DeviceTarget target : targets) {
      String deviceId = target.getDeviceId();
      Optional<UpdateError> validationError = validateTargetForWrite(target, controllerDevices);
      if (validationError.isPresent()) {
        failuresByDeviceId.put(
            deviceId,
            BatchDimensionFailure.newBuilder()
                .setDevice(target)
                .setError(validationError.get())
                .build());
        configsToUpdate.remove(deviceId);
        targetByDeviceId.remove(deviceId);
        continue;
      }
      if (failuresByDeviceId.containsKey(deviceId)) {
        continue;
      }
      DeviceConfig existingConfig =
          Optional.ofNullable(deviceConfigs.get(deviceId))
              .orElseGet(() -> DeviceConfig.newBuilder().setUuid(deviceId).build());
      DeviceConfig mutated = configMutator.apply(existingConfig);
      configsToUpdate.put(deviceId, mutated.toBuilder().setUuid(deviceId).build());
      targetByDeviceId.put(deviceId, target);
    }

    if (configsToUpdate.isEmpty()) {
      return immediateFuture(toBatchUpdateResult(0, failuresByDeviceId));
    }

    return FluentFuture.from(
            configurationProvider.updateDeviceConfigs(
                ImmutableMap.copyOf(configsToUpdate), UniverseScope.SELF))
        .transform(
            backendErrors -> {
              int failedWriteCount = 0;
              for (Map.Entry<String, String> entry : backendErrors.entrySet()) {
                String deviceId = entry.getKey();
                UpdateError error =
                    UpdateError.newBuilder()
                        .setCode(UpdateError.Code.UNKNOWN)
                        .setMessage(
                            isNullOrEmpty(entry.getValue())
                                ? defaultErrorMessage
                                : entry.getValue())
                        .build();
                recordFailure(failuresByDeviceId, targetByDeviceId, deviceId, error);
                if (configsToUpdate.containsKey(deviceId)) {
                  failedWriteCount++;
                }
              }
              return toBatchUpdateResult(
                  configsToUpdate.size() - failedWriteCount, failuresByDeviceId);
            },
            executor)
        .catching(
            Throwable.class,
            t -> {
              logger.atWarning().withCause(t).log(
                  "ATS batch updateDeviceConfigs backend call failed");
              String fallbackMsg =
                  t.getMessage() != null && !t.getMessage().isEmpty()
                      ? t.getMessage()
                      : defaultErrorMessage;
              UpdateError error =
                  UpdateError.newBuilder()
                      .setCode(UpdateError.Code.UNKNOWN)
                      .setMessage(fallbackMsg)
                      .build();
              configsToUpdate
                  .keySet()
                  .forEach(deviceId ->
                      recordFailure(failuresByDeviceId, targetByDeviceId, deviceId, error));
              return toBatchUpdateResult(0, failuresByDeviceId);
            },
            executor);
  }

  private static Optional<UpdateError> validateTargetForWrite(
      DeviceTarget target, ImmutableList<DeviceTarget> controllerDevices) {
    String deviceId = target.getDeviceId();
    if (!BatchDeviceConfigUtil.isValidDeviceUuid(deviceId)) {
      return Optional.of(
          UpdateError.newBuilder()
              .setCode(UpdateError.Code.VALIDATION_ERROR)
              .setMessage("Invalid device ID")
              .build());
    }
    boolean found =
        controllerDevices.stream()
            .anyMatch(known ->
                known.getDeviceId().equals(deviceId)
                    && (target.getHostName().isEmpty()
                        || known.getHostName().equals(target.getHostName())));
    if (!found) {
      return Optional.of(
          UpdateError.newBuilder()
              .setCode(UpdateError.Code.VALIDATION_ERROR)
              .setMessage("Device not found")
              .build());
    }
    return Optional.empty();
  }

  private static void recordFailure(
      Map<String, BatchDimensionFailure> failuresByDeviceId,
      Map<String, DeviceTarget> targetByDeviceId,
      String deviceId,
      UpdateError error) {
    DeviceTarget target =
        targetByDeviceId.getOrDefault(
            deviceId, DeviceTarget.newBuilder().setDeviceId(deviceId).build());
    failuresByDeviceId.put(
        deviceId, BatchDimensionFailure.newBuilder().setDevice(target).setError(error).build());
  }

  private static BatchUpdateResult toBatchUpdateResult(
      int updatedCount, Map<String, BatchDimensionFailure> failuresByDeviceId) {
    ImmutableMap<String, UpdateError> errors =
        failuresByDeviceId.entrySet().stream()
            .collect(toImmutableMap(Map.Entry::getKey, e -> e.getValue().getError()));
    return new BatchUpdateResult(
        updatedCount, ImmutableList.copyOf(failuresByDeviceId.values()), errors);
  }

  private record CanonicalTarget(
      String name, DimensionList dimensionList, ImmutableList<String> canonicalValues) {}

  private static CanonicalTarget toCanonicalTarget(TemplateDimensionChange change) {
    ImmutableList<String> savedValues =
        Stream.concat(change.getKeptValuesList().stream(), change.getAddedValuesList().stream())
            .collect(toImmutableList());
    return new CanonicalTarget(
        change.getName(),
        change.getDimensionList(),
        BatchDeviceConfigUtil.canonicalizeValues(savedValues));
  }

  private static int countDifferingDevices(
      ControllerDevicesSnapshot snapshot, CanonicalTarget target) {
    return countDevicesDifferingOnAny(snapshot, ImmutableList.of(target));
  }

  private static int countDevicesDifferingOnAny(
      ControllerDevicesSnapshot snapshot, List<CanonicalTarget> targets) {
    return saturatedCount(
        snapshot.devices().stream()
            .filter(entry ->
                targets.stream()
                    .anyMatch(target ->
                        differsFrom(
                            entry,
                            target.name(),
                            target.dimensionList(),
                            target.canonicalValues())))
            .count());
  }

  private static int saturatedCount(long count) {
    return (int) Math.min(count, Integer.MAX_VALUE);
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

  private static ConfiguredDimension configuredDimension(
      String name, DimensionList dimensionList, List<String> values) {
    return ConfiguredDimension.newBuilder()
        .setName(name)
        .setDimensionList(dimensionList)
        .addAllValues(values)
        .build();
  }

  /** Groups the values of the entries operators configure in one dimension list by key. */
  private static Map<String, ImmutableList<String>> groupDimensions(
      List<DeviceDimension> dimensions,
      DimensionList dimensionList,
      BatchDeviceConfigPolicy policy) {
    LinkedHashMultimap<String, String> grouped = LinkedHashMultimap.create();
    dimensions.stream()
        .filter(dim ->
            !dim.getValue().trim().isEmpty()
                && isConfigurableKey(dim.getName(), dimensionList, policy))
        .forEach(dim -> grouped.put(dim.getName().trim(), dim.getValue().trim()));
    Map<String, ImmutableList<String>> out = new LinkedHashMap<>();
    grouped.asMap().forEach((key, values) -> out.put(key, ImmutableList.copyOf(values)));
    return out;
  }

  /**
   * Returns the {@code existing} entries of one dimension list whose keys operators cannot
   * configure, followed by the entries of {@code dimensions} in that list.
   */
  private static ImmutableList<DeviceDimension> replaceConfigurableEntries(
      List<DeviceDimension> existing,
      DimensionList dimensionList,
      List<ConfiguredDimension> dimensions,
      BatchDeviceConfigPolicy policy) {
    return Stream.concat(
            existing.stream()
                .filter(dim -> !isConfigurableKey(dim.getName(), dimensionList, policy)),
            dimensions.stream()
                .filter(dim -> dim.getDimensionList() == dimensionList)
                .flatMap(AtsConfigSupport::expandDimension))
        .collect(toImmutableList());
  }

  /**
   * Returns whether operators may configure the key {@code name} in {@code dimensionList}, which is
   * exactly when a save request may contain it.
   */
  private static boolean isConfigurableKey(
      String name, DimensionList dimensionList, BatchDeviceConfigPolicy policy) {
    return BatchDeviceConfigUtil.checkDimensionTarget(name.trim(), dimensionList, policy).isEmpty();
  }

  private static void validateKeyAndUniqueness(
      String name, DimensionList list, Set<DimensionKey> seen, BatchDeviceConfigPolicy policy) {
    Optional<String> targetError = BatchDeviceConfigUtil.checkDimensionTarget(name, list, policy);
    if (targetError.isPresent()) {
      throw FeServiceException.invalidArgument(targetError.get());
    }
    if (!seen.add(new DimensionKey(name, list))) {
      throw FeServiceException.invalidArgument(
          String.format("Duplicate dimension entry for \"%s\" in %s.", name, list));
    }
  }

  private static ImmutableList<String> validateNonEmptyValues(String name, List<String> rawValues) {
    ImmutableList<String> normalized = BatchDeviceConfigUtil.normalizeValues(rawValues);
    if (normalized.isEmpty()) {
      throw FeServiceException.invalidArgument(
          String.format("Dimension \"%s\" must contain at least one non-blank value.", name));
    }
    Optional<String> valueError = BatchDeviceConfigUtil.checkDimensionValues(name, normalized);
    if (valueError.isPresent()) {
      throw FeServiceException.invalidArgument(valueError.get());
    }
    return normalized;
  }

  private static Stream<DeviceDimension> expandDimension(ConfiguredDimension dim) {
    return dim.getValuesList().stream()
        .map(v -> DeviceDimension.newBuilder().setName(dim.getName()).setValue(v).build());
  }
}
