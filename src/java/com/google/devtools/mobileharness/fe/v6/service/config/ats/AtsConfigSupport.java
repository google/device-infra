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
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;
import static java.util.Comparator.comparingInt;
import static java.util.function.Function.identity;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.LinkedHashMultimap;
import com.google.common.collect.Lists;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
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
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.wireless.qa.mobileharness.shared.api.spec.TestbedDeviceSpec;
import java.util.Collection;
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

  /** Snapshot of all devices on the controller and their stored {@link DeviceConfig}s. */
  public record ControllerDevicesSnapshot(
      ImmutableList<DeviceTarget> devices, ImmutableMap<String, DeviceConfig> configByDeviceId) {

    /** Returns the stored values of {@code deviceId} for one dimension (empty when not set). */
    public ImmutableList<String> storedValues(
        String deviceId, String name, DimensionList dimensionList) {
      DeviceConfig config = configByDeviceId.get(deviceId);
      return config == null
          ? ImmutableList.of()
          : BatchDeviceConfigUtil.getDimensionValues(config.getBasicConfig(), name, dimensionList);
    }
  }

  private final LabInfoProvider labInfoProvider;
  private final ConfigurationProvider configurationProvider;
  private final BatchDeviceConfigHelper batchDeviceConfigHelper;
  private final ListeningExecutorService executor;

  @Inject
  AtsConfigSupport(
      LabInfoProvider labInfoProvider,
      ConfigurationProvider configurationProvider,
      BatchDeviceConfigHelper batchDeviceConfigHelper,
      ListeningExecutorService executor) {
    this.labInfoProvider = labInfoProvider;
    this.configurationProvider = configurationProvider;
    this.batchDeviceConfigHelper = batchDeviceConfigHelper;
    this.executor = executor;
  }

  /**
   * Extracts ordered configured dimensions from a {@link BasicDeviceConfig}, excluding {@code
   * subdevice_dimensions}.
   */
  public static ImmutableList<ConfiguredDimension> extractConfiguredDimensions(
      BasicDeviceConfig basicConfig) {
    DeviceCompositeDimension composite = basicConfig.getCompositeDimension();
    return Stream.concat(
            groupDimensions(composite.getSupportedDimensionList()).entrySet().stream()
                .map(entry ->
                    configuredDimension(
                        entry.getKey(), DimensionList.DIMENSION_LIST_SUPPORTED, entry.getValue())),
            groupDimensions(composite.getRequiredDimensionList()).entrySet().stream()
                .map(entry ->
                    configuredDimension(
                        entry.getKey(), DimensionList.DIMENSION_LIST_REQUIRED, entry.getValue())))
        .collect(toImmutableList());
  }

  /** Extracts ordered template dimensions from a {@link BasicDeviceConfig}. */
  public static ImmutableList<TemplateDimension> extractTemplateDimensions(
      BasicDeviceConfig basicConfig) {
    return extractConfiguredDimensions(basicConfig).stream()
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
   * Counts existing configurable dimension keys across {@code configs}, ranked by {@code
   * device_count} descending, then name, then dimension list.
   */
  public static ImmutableList<ConfigDimensionKey> countCandidateKeys(
      Collection<DeviceConfig> configs, BatchDeviceConfigPolicy policy) {
    Map<DimensionKey, Long> counts =
        configs.stream()
            .flatMap(config -> extractValidDimensionKeys(config.getBasicConfig(), policy))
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
   * Builds a {@link DeviceCompositeDimension} from validated dimensions while preserving any
   * existing {@code subdevice_dimensions} entries in both supported and required lists.
   */
  public static DeviceCompositeDimension buildCompositeDimensionPreservingSubdevices(
      DeviceCompositeDimension existing, List<ConfiguredDimension> dimensions) {
    ImmutableList<DeviceDimension> supported =
        Stream.concat(
                existing.getSupportedDimensionList().stream()
                    .filter(d -> d.getName().equals(TestbedDeviceSpec.SUBDEVICE_DIMENSIONS_KEY)),
                dimensions.stream()
                    .filter(
                        d -> !BatchDeviceConfigUtil.isRequiredDimensionList(d.getDimensionList()))
                    .flatMap(AtsConfigSupport::expandDimension))
            .collect(toImmutableList());

    ImmutableList<DeviceDimension> required =
        Stream.concat(
                existing.getRequiredDimensionList().stream()
                    .filter(d -> d.getName().equals(TestbedDeviceSpec.SUBDEVICE_DIMENSIONS_KEY)),
                dimensions.stream()
                    .filter(
                        d -> BatchDeviceConfigUtil.isRequiredDimensionList(d.getDimensionList()))
                    .flatMap(AtsConfigSupport::expandDimension))
            .collect(toImmutableList());

    return DeviceCompositeDimension.newBuilder()
        .addAllSupportedDimension(supported)
        .addAllRequiredDimension(required)
        .build();
  }

  /**
   * Returns true if {@code basicConfig} contains non-dimension fields (owners, executors, default
   * Wi-Fi, or stability thresholds) that must be preserved when clearing template dimensions.
   */
  // Checks deprecated default_wifi so clearing template dimensions preserves legacy fields.
  @SuppressWarnings("deprecation")
  public static boolean hasNonDimensionBasicConfigFields(BasicDeviceConfig basicConfig) {
    return basicConfig.getOwnerCount() > 0
        || basicConfig.getExecutorCount() > 0
        || (basicConfig.hasDefaultWifi() && !basicConfig.getDefaultWifi().getSsid().isEmpty())
        || basicConfig.hasMaxConsecutiveTest()
        || basicConfig.hasMaxConsecutiveFail();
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

  /** Counts distinct controller devices differing on at least one dimension in {@code template}. */
  public static int countDistinctDifferingDevices(
      List<TemplateDimension> templateDimensions, ControllerDevicesSnapshot snapshot) {
    return countDevicesDifferingOnAny(
        snapshot,
        templateDimensions.stream()
            .map(dim ->
                new CanonicalTarget(
                    dim.getName(),
                    dim.getDimensionList(),
                    BatchDeviceConfigUtil.canonicalizeValues(dim.getValuesList())))
            .collect(toImmutableList()));
  }

  /** Counts distinct controller devices differing on at least one dimension in {@code changes}. */
  public static int countDistinctChangeDifferingDevices(
      List<TemplateDimensionChange> changes, ControllerDevicesSnapshot snapshot) {
    return countDevicesDifferingOnAny(
        snapshot,
        changes.stream().map(AtsConfigSupport::toCanonicalTarget).collect(toImmutableList()));
  }

  /** Loads all devices currently reported on the controller. */
  public ListenableFuture<ImmutableList<DeviceTarget>> loadControllerDevices() {
    return Futures.transform(
        labInfoProvider.getLabInfoAsync(GetLabInfoRequest.getDefaultInstance(), UniverseScope.SELF),
        AtsConfigSupport::extractControllerDevices,
        executor);
  }

  /**
   * Loads all devices currently reported on the controller and their stored {@link DeviceConfig}s.
   */
  public ListenableFuture<ControllerDevicesSnapshot> loadControllerDevicesSnapshot() {
    return Futures.transformAsync(
        loadControllerDevices(),
        devices -> {
          ImmutableList<String> validDeviceUuids =
              BatchDeviceConfigHelper.extractDistinctValidDeviceUuids(devices);
          if (validDeviceUuids.isEmpty()) {
            return immediateFuture(new ControllerDevicesSnapshot(devices, ImmutableMap.of()));
          }
          return Futures.transform(
              configurationProvider.getDeviceConfigs(validDeviceUuids, UniverseScope.SELF),
              configs -> {
                ImmutableMap<String, DeviceConfig> byId =
                    configs.stream()
                        .filter(cfg -> !cfg.getUuid().isEmpty())
                        .collect(
                            toImmutableMap(
                                DeviceConfig::getUuid, cfg -> cfg, (first, second) -> second));
                return new ControllerDevicesSnapshot(devices, byId);
              },
              executor);
        },
        executor);
  }

  /**
   * Evaluates arbitrary-sized controller device lists in bounded chunks of {@link
   * BatchDeviceConfigHelper#MAX_BATCH_DEVICE_IDS}.
   */
  public ListenableFuture<ImmutableList<DeviceEvaluation>> evaluateAllDevices(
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
    return new CanonicalTarget(
        change.getName(),
        change.getDimensionList(),
        BatchDeviceConfigUtil.canonicalizeValues(change.getValuesList()));
  }

  private static int countDifferingDevices(
      ControllerDevicesSnapshot snapshot, CanonicalTarget target) {
    return countDevicesDifferingOnAny(snapshot, ImmutableList.of(target));
  }

  private static int countDevicesDifferingOnAny(
      ControllerDevicesSnapshot snapshot, List<CanonicalTarget> targets) {
    if (targets.isEmpty()) {
      return 0;
    }
    return saturatedCount(
        snapshot.devices().stream()
            .filter(device ->
                targets.stream()
                    .anyMatch(target ->
                        !BatchDeviceConfigUtil.canonicalizeValues(
                                snapshot.storedValues(
                                    device.getDeviceId(), target.name(), target.dimensionList()))
                            .equals(target.canonicalValues())))
            .count());
  }

  private static int saturatedCount(long count) {
    return (int) Math.min(count, Integer.MAX_VALUE);
  }

  private static ImmutableList<DeviceTarget> extractControllerDevices(GetLabInfoResponse response) {
    if (!response.getLabQueryResult().hasLabView()) {
      return ImmutableList.of();
    }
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

  private static Map<String, ImmutableList<String>> groupDimensions(
      List<DeviceDimension> dimensions) {
    LinkedHashMultimap<String, String> grouped = LinkedHashMultimap.create();
    dimensions.stream()
        .filter(dim -> {
          String name = dim.getName().trim();
          return !name.isEmpty()
              && !dim.getValue().trim().isEmpty()
              && !name.equals(TestbedDeviceSpec.SUBDEVICE_DIMENSIONS_KEY);
        })
        .forEach(dim -> grouped.put(dim.getName().trim(), dim.getValue().trim()));
    Map<String, ImmutableList<String>> out = new LinkedHashMap<>();
    grouped.asMap().forEach((key, values) -> out.put(key, ImmutableList.copyOf(values)));
    return out;
  }

  private static Stream<DimensionKey> extractValidDimensionKeys(
      BasicDeviceConfig basicConfig, BatchDeviceConfigPolicy policy) {
    DeviceCompositeDimension composite = basicConfig.getCompositeDimension();
    Stream<DimensionKey> supported =
        composite.getSupportedDimensionList().stream()
            .filter(d -> !d.getValue().trim().isEmpty())
            .map(DeviceDimension::getName)
            .filter(name -> BatchDeviceConfigUtil.isValidConfigurableDimensionKey(name, policy))
            .distinct()
            .map(name -> new DimensionKey(name, DimensionList.DIMENSION_LIST_SUPPORTED));
    Stream<DimensionKey> required =
        composite.getRequiredDimensionList().stream()
            .filter(d -> !d.getValue().trim().isEmpty())
            .map(DeviceDimension::getName)
            .filter(name -> BatchDeviceConfigUtil.isValidConfigurableDimensionKey(name, policy))
            .distinct()
            .map(name -> new DimensionKey(name, DimensionList.DIMENSION_LIST_REQUIRED));
    return Stream.concat(supported, required);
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
