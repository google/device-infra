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
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;
import static java.util.Comparator.comparingInt;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.Lists;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchDeviceConfigHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.BatchDeviceConfigHelper.DeviceEvaluation;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigUtil;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigDimensionKey;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfiguredDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimensionApply;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimensionChange;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimensionTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateError;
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
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.inject.Singleton;

/**
 * Shared validation, conversion, and controller-snapshot helpers for ATS {@code ConfigService}
 * handlers.
 */
@Singleton
public final class AtsConfigSupport {

  /** Composite identity of a configurable dimension across supported and required lists. */
  public record DimensionKey(String name, DimensionList dimensionList) {}

  /**
   * Snapshot of all devices reported on the controller. Each evaluation carries the configuration
   * in effect for its device: the device's own config, or its host's default device config when the
   * host manages device configs.
   */
  public record ControllerDevicesSnapshot(ImmutableList<DeviceEvaluation> evaluations) {}

  private final LabInfoProvider labInfoProvider;
  private final BatchDeviceConfigHelper batchDeviceConfigHelper;
  private final ListeningExecutorService executor;

  @Inject
  AtsConfigSupport(
      LabInfoProvider labInfoProvider,
      BatchDeviceConfigHelper batchDeviceConfigHelper,
      ListeningExecutorService executor) {
    this.labInfoProvider = labInfoProvider;
    this.batchDeviceConfigHelper = batchDeviceConfigHelper;
    this.executor = executor;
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
   * Counts the configurable dimension keys in effect on the devices of {@code snapshot}, ranked by
   * {@code device_count} descending, then name, then dimension list.
   */
  public static ImmutableList<ConfigDimensionKey> countCandidateKeys(
      ControllerDevicesSnapshot snapshot, BatchDeviceConfigPolicy policy) {
    Map<DimensionKey, Long> counts =
        snapshot.evaluations().stream()
            .flatMap(evaluation ->
                extractConfiguredDimensions(
                    evaluation.effectiveDeviceConfig().getBasicConfig(), policy)
                    .stream())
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
      ImmutableList<DeviceTarget> devices =
          BatchDeviceConfigHelper.distinctTargets(apply.getDevicesList());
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

  /** Loads all devices currently reported on the controller and evaluates their configuration. */
  public ListenableFuture<ControllerDevicesSnapshot> loadControllerDevicesSnapshot() {
    return FluentFuture.from(loadControllerDevices())
        .transformAsync(this::evaluateAllDevices, executor)
        .transform(ControllerDevicesSnapshot::new, directExecutor());
  }

  /**
   * Returns whether the configuration of the device behind {@code evaluation} could not be read or
   * the device disappeared before evaluation.
   */
  public static boolean hasUnknownConfig(DeviceEvaluation evaluation) {
    return !evaluation.writable()
        && (evaluation.errorCode() == UpdateError.Code.UNKNOWN
            || evaluation.readOnlyReason().equals(BatchDeviceConfigHelper.REASON_DEVICE_NOT_FOUND));
  }

  /** Returns the values in effect on the device behind {@code evaluation} for one dimension. */
  public static ImmutableList<String> effectiveValues(
      DeviceEvaluation evaluation, String name, DimensionList dimensionList) {
    return BatchDeviceConfigUtil.getDimensionValues(
        evaluation.effectiveDeviceConfig().getBasicConfig(), name, dimensionList);
  }

  /**
   * Returns whether the device behind {@code evaluation} differs from {@code canonicalValues} for
   * one dimension. A device whose configuration could not be read differs, since its values are
   * unknown.
   */
  public static boolean differsFrom(
      DeviceEvaluation evaluation,
      String name,
      DimensionList dimensionList,
      ImmutableList<String> canonicalValues) {
    return hasUnknownConfig(evaluation)
        || !BatchDeviceConfigUtil.canonicalizeValues(
                effectiveValues(evaluation, name, dimensionList))
            .equals(canonicalValues);
  }

  private ListenableFuture<ImmutableList<DeviceTarget>> loadControllerDevices() {
    return Futures.transform(
        labInfoProvider.getLabInfoAsync(GetLabInfoRequest.getDefaultInstance(), UniverseScope.SELF),
        AtsConfigSupport::extractControllerDevices,
        executor);
  }

  /**
   * Evaluates arbitrary-sized controller device lists in bounded chunks of {@link
   * BatchDeviceConfigHelper#MAX_BATCH_DEVICE_IDS}.
   */
  private ListenableFuture<ImmutableList<DeviceEvaluation>> evaluateAllDevices(
      List<DeviceTarget> devices) {
    ImmutableList<DeviceTarget> distinct = BatchDeviceConfigHelper.distinctTargets(devices);
    if (distinct.isEmpty()) {
      return immediateFuture(ImmutableList.of());
    }
    ListenableFuture<ImmutableList<DeviceEvaluation>> result = immediateFuture(ImmutableList.of());
    for (List<DeviceTarget> chunk :
        Lists.partition(distinct, BatchDeviceConfigHelper.MAX_BATCH_DEVICE_IDS)) {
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
        snapshot.evaluations().stream()
            .filter(evaluation ->
                targets.stream()
                    .anyMatch(target ->
                        differsFrom(
                            evaluation,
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
