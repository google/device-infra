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
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsCandidateDimensionKey;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsDeviceDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsTemplateDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsTemplateDimensionChange;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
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
 * Shared validation, conversion, and controller-snapshot helpers for {@code AtsConfigService}
 * handlers.
 */
@Singleton
public final class AtsConfigSupport {

  static final String SUBDEVICE_DIMENSIONS_KEY = "subdevice_dimensions";

  /** Composite identity of a configurable dimension across supported and required lists. */
  public record DimensionKey(String name, DimensionList dimensionList) {}

  /** Snapshot of all devices on the controller and their stored {@link DeviceConfig}s. */
  public record ControllerDevicesSnapshot(
      ImmutableList<DeviceTarget> devices, ImmutableMap<String, DeviceConfig> configByDeviceId) {}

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
   * Returns sorted dimension names that operators cannot configure manually (system-detected
   * dimensions plus {@code subdevice_dimensions}).
   */
  public static ImmutableList<String> getBlockedSystemDimensionNames(
      BatchDeviceConfigPolicy policy) {
    return Stream.concat(
            policy.getSystemDetectedDimensionNames().stream(), Stream.of(SUBDEVICE_DIMENSIONS_KEY))
        .sorted()
        .distinct()
        .collect(toImmutableList());
  }

  /** Extracts ordered template dimensions from a {@link BasicDeviceConfig}. */
  public static ImmutableList<AtsTemplateDimension> extractTemplateDimensions(
      BasicDeviceConfig basicConfig) {
    DeviceCompositeDimension composite = basicConfig.getCompositeDimension();
    return Stream.concat(
            groupDimensions(composite.getSupportedDimensionList()).entrySet().stream()
                .map(entry ->
                    AtsTemplateDimension.newBuilder()
                        .setName(entry.getKey())
                        .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                        .addAllValues(entry.getValue())
                        .build()),
            groupDimensions(composite.getRequiredDimensionList()).entrySet().stream()
                .map(entry ->
                    AtsTemplateDimension.newBuilder()
                        .setName(entry.getKey())
                        .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                        .addAllValues(entry.getValue())
                        .build()))
        .collect(toImmutableList());
  }

  /**
   * Extracts ordered configured dimensions for a single device, excluding {@code
   * subdevice_dimensions}.
   */
  public static ImmutableList<AtsDeviceDimension> extractDeviceDimensions(
      BasicDeviceConfig basicConfig) {
    DeviceCompositeDimension composite = basicConfig.getCompositeDimension();
    return Stream.concat(
            groupDimensions(composite.getSupportedDimensionList()).entrySet().stream()
                .map(entry ->
                    AtsDeviceDimension.newBuilder()
                        .setName(entry.getKey())
                        .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                        .addAllValues(entry.getValue())
                        .build()),
            groupDimensions(composite.getRequiredDimensionList()).entrySet().stream()
                .map(entry ->
                    AtsDeviceDimension.newBuilder()
                        .setName(entry.getKey())
                        .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                        .addAllValues(entry.getValue())
                        .build()))
        .collect(toImmutableList());
  }

  /**
   * Counts existing configurable dimension keys across {@code configs}, ranked by {@code
   * device_count} descending, then name, then dimension list.
   */
  public static ImmutableList<AtsCandidateDimensionKey> countCandidateKeys(
      Collection<DeviceConfig> configs, BatchDeviceConfigPolicy policy) {
    Map<DimensionKey, Long> counts =
        configs.stream()
            .flatMap(config -> extractValidDimensionKeys(config.getBasicConfig(), policy))
            .collect(groupingBy(identity(), counting()));

    Comparator<AtsCandidateDimensionKey> comparator =
        comparingInt(AtsCandidateDimensionKey::getDeviceCount)
            .reversed()
            .thenComparing(AtsCandidateDimensionKey::getDimensionName)
            .thenComparingInt(AtsCandidateDimensionKey::getDimensionListValue);

    return counts.entrySet().stream()
        .map(entry ->
            AtsCandidateDimensionKey.newBuilder()
                .setDimensionName(entry.getKey().name())
                .setDimensionList(entry.getKey().dimensionList())
                .setDeviceCount((int) Math.min(entry.getValue(), Integer.MAX_VALUE))
                .build())
        .sorted(comparator)
        .collect(toImmutableList());
  }

  /** Validates and normalizes template dimensions from an update request. */
  public static ImmutableList<AtsTemplateDimension> normalizeAndValidateTemplateDimensions(
      List<AtsTemplateDimension> rawDimensions, BatchDeviceConfigPolicy policy) {
    Set<DimensionKey> seen = new HashSet<>();
    ImmutableList.Builder<AtsTemplateDimension> out = ImmutableList.builder();
    for (AtsTemplateDimension dim : rawDimensions) {
      String name = BatchDeviceConfigUtil.cleanDimensionName(dim.getName());
      DimensionList list = dim.getDimensionList();
      validateKeyAndUniqueness(name, list, seen, policy);
      ImmutableList<String> values = validateNonEmptyValues(name, dim.getValuesList());
      out.add(
          AtsTemplateDimension.newBuilder()
              .setName(name)
              .setDimensionList(list)
              .addAllValues(values)
              .build());
    }
    return out.build();
  }

  /** Validates and normalizes single-device dimensions from an update request. */
  public static ImmutableList<AtsDeviceDimension> normalizeAndValidateDeviceDimensions(
      List<AtsDeviceDimension> rawDimensions, BatchDeviceConfigPolicy policy) {
    Set<DimensionKey> seen = new HashSet<>();
    ImmutableList.Builder<AtsDeviceDimension> out = ImmutableList.builder();
    for (AtsDeviceDimension dim : rawDimensions) {
      String name = BatchDeviceConfigUtil.cleanDimensionName(dim.getName());
      DimensionList list = dim.getDimensionList();
      validateKeyAndUniqueness(name, list, seen, policy);
      ImmutableList<String> values = validateNonEmptyValues(name, dim.getValuesList());
      out.add(
          AtsDeviceDimension.newBuilder()
              .setName(name)
              .setDimensionList(list)
              .addAllValues(values)
              .build());
    }
    return out.build();
  }

  /** Validates and normalizes key-level changes for preview or apply requests. */
  public static ImmutableList<AtsTemplateDimensionChange> normalizeAndValidateTemplateChanges(
      List<AtsTemplateDimensionChange> rawChanges, BatchDeviceConfigPolicy policy) {
    if (rawChanges.isEmpty()) {
      throw FeServiceException.invalidArgument("At least one template change must be specified.");
    }
    Set<DimensionKey> seen = new HashSet<>();
    ImmutableList.Builder<AtsTemplateDimensionChange> out = ImmutableList.builder();
    for (AtsTemplateDimensionChange change : rawChanges) {
      String name = BatchDeviceConfigUtil.cleanDimensionName(change.getName());
      DimensionList list = change.getDimensionList();
      validateKeyAndUniqueness(name, list, seen, policy);
      ImmutableList<String> normalizedValues =
          BatchDeviceConfigUtil.normalizeValues(change.getValuesList());
      if (change.getValuesCount() > 0 && normalizedValues.isEmpty()) {
        throw FeServiceException.invalidArgument(
            String.format(
                "Values for dimension \"%s\" must not be blank; pass an empty list to remove it.",
                name));
      }
      Optional<String> valueError =
          BatchDeviceConfigUtil.checkDimensionValues(name, normalizedValues);
      if (valueError.isPresent()) {
        throw FeServiceException.invalidArgument(valueError.get());
      }
      ImmutableList<String> previousValues =
          BatchDeviceConfigUtil.normalizeValues(change.getPreviousValuesList());
      out.add(
          AtsTemplateDimensionChange.newBuilder()
              .setName(name)
              .setDimensionList(list)
              .addAllPreviousValues(previousValues)
              .addAllValues(normalizedValues)
              .build());
    }
    return out.build();
  }

  /**
   * Builds a {@link DeviceCompositeDimension} from validated template dimensions while preserving
   * any existing {@code subdevice_dimensions} entries.
   */
  public static DeviceCompositeDimension toCompositeDimensionFromTemplate(
      DeviceCompositeDimension existing, List<AtsTemplateDimension> dimensions) {
    ImmutableList<AtsDeviceDimension> asDeviceDims =
        dimensions.stream()
            .map(d ->
                AtsDeviceDimension.newBuilder()
                    .setName(d.getName())
                    .setDimensionList(d.getDimensionList())
                    .addAllValues(d.getValuesList())
                    .build())
            .collect(toImmutableList());
    return buildCompositeDimensionPreservingSubdevices(existing, asDeviceDims);
  }

  /**
   * Builds a {@link DeviceCompositeDimension} from validated device dimensions while preserving any
   * existing {@code subdevice_dimensions} entries in both supported and required lists.
   */
  public static DeviceCompositeDimension buildCompositeDimensionPreservingSubdevices(
      DeviceCompositeDimension existing, List<AtsDeviceDimension> dimensions) {
    ImmutableList<DeviceDimension> supported =
        Stream.concat(
                existing.getSupportedDimensionList().stream()
                    .filter(d -> d.getName().equals(SUBDEVICE_DIMENSIONS_KEY)),
                dimensions.stream()
                    .filter(
                        d -> !BatchDeviceConfigUtil.isRequiredDimensionList(d.getDimensionList()))
                    .flatMap(AtsConfigSupport::expandDeviceDimension))
            .collect(toImmutableList());

    ImmutableList<DeviceDimension> required =
        Stream.concat(
                existing.getRequiredDimensionList().stream()
                    .filter(d -> d.getName().equals(SUBDEVICE_DIMENSIONS_KEY)),
                dimensions.stream()
                    .filter(
                        d -> BatchDeviceConfigUtil.isRequiredDimensionList(d.getDimensionList()))
                    .flatMap(AtsConfigSupport::expandDeviceDimension))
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

  /** Populates per-key {@code differing_device_count} on each template dimension. */
  public static ImmutableList<AtsTemplateDimension> decorateWithDifferingCounts(
      List<AtsTemplateDimension> templateDimensions, ControllerDevicesSnapshot snapshot) {
    return templateDimensions.stream()
        .map(dim -> {
          ImmutableList<String> targetCanon =
              BatchDeviceConfigUtil.canonicalizeValues(dim.getValuesList());
          long diffCount =
              snapshot.devices().stream()
                  .filter(target ->
                      deviceDiffersFromCanonicalTarget(
                          snapshot.configByDeviceId().get(target.getDeviceId()),
                          dim.getName(),
                          dim.getDimensionList(),
                          targetCanon))
                  .count();
          return dim.toBuilder()
              .setDifferingDeviceCount((int) Math.min(diffCount, Integer.MAX_VALUE))
              .build();
        })
        .collect(toImmutableList());
  }

  /** Counts distinct controller devices differing on at least one dimension in {@code template}. */
  public static int countDistinctDifferingDevices(
      List<AtsTemplateDimension> templateDimensions, ControllerDevicesSnapshot snapshot) {
    if (templateDimensions.isEmpty() || snapshot.devices().isEmpty()) {
      return 0;
    }
    ImmutableList<CanonicalTarget> canonicalTargets =
        templateDimensions.stream()
            .map(dim ->
                new CanonicalTarget(
                    dim.getName(),
                    dim.getDimensionList(),
                    BatchDeviceConfigUtil.canonicalizeValues(dim.getValuesList())))
            .collect(toImmutableList());
    long count =
        snapshot.devices().stream()
            .filter(target -> {
              DeviceConfig cfg = snapshot.configByDeviceId().get(target.getDeviceId());
              return canonicalTargets.stream()
                  .anyMatch(ct ->
                      deviceDiffersFromCanonicalTarget(
                          cfg, ct.name(), ct.dimensionList(), ct.canonicalValues()));
            })
            .count();
    return (int) Math.min(count, Integer.MAX_VALUE);
  }

  /** Counts distinct controller devices differing on at least one key in {@code changes}. */
  public static int countDistinctChangeDifferingDevices(
      List<AtsTemplateDimensionChange> changes, ControllerDevicesSnapshot snapshot) {
    if (changes.isEmpty() || snapshot.devices().isEmpty()) {
      return 0;
    }
    ImmutableList<CanonicalTarget> canonicalTargets =
        changes.stream()
            .map(change ->
                new CanonicalTarget(
                    change.getName(),
                    change.getDimensionList(),
                    BatchDeviceConfigUtil.canonicalizeValues(change.getValuesList())))
            .collect(toImmutableList());
    long count =
        snapshot.devices().stream()
            .filter(target -> {
              DeviceConfig cfg = snapshot.configByDeviceId().get(target.getDeviceId());
              return canonicalTargets.stream()
                  .anyMatch(ct ->
                      deviceDiffersFromCanonicalTarget(
                          cfg, ct.name(), ct.dimensionList(), ct.canonicalValues()));
            })
            .count();
    return (int) Math.min(count, Integer.MAX_VALUE);
  }

  /**
   * Loads all devices currently reported on the controller and their stored {@link DeviceConfig}s.
   */
  public ListenableFuture<ControllerDevicesSnapshot> loadControllerDevicesSnapshot() {
    return Futures.transformAsync(
        labInfoProvider.getLabInfoAsync(GetLabInfoRequest.getDefaultInstance(), UniverseScope.SELF),
        labInfoResponse -> {
          ImmutableList<DeviceTarget> devices = extractControllerDevices(labInfoResponse);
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

  private static boolean deviceDiffersFromCanonicalTarget(
      DeviceConfig deviceConfig,
      String name,
      DimensionList dimensionList,
      ImmutableList<String> targetCanon) {
    BasicDeviceConfig basicConfig =
        deviceConfig == null
            ? BasicDeviceConfig.getDefaultInstance()
            : deviceConfig.getBasicConfig();
    ImmutableList<String> currentCanon =
        BatchDeviceConfigUtil.canonicalizeValues(
            BatchDeviceConfigUtil.getDimensionValues(basicConfig, name, dimensionList));
    return !currentCanon.equals(targetCanon);
  }

  private static Map<String, ImmutableList<String>> groupDimensions(
      List<DeviceDimension> dimensions) {
    LinkedHashMultimap<String, String> grouped = LinkedHashMultimap.create();
    for (DeviceDimension dim : dimensions) {
      String name = dim.getName().trim();
      String value = dim.getValue().trim();
      if (name.isEmpty() || value.isEmpty() || name.equals(SUBDEVICE_DIMENSIONS_KEY)) {
        continue;
      }
      grouped.put(name, value);
    }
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

  private static Stream<DeviceDimension> expandDeviceDimension(AtsDeviceDimension dim) {
    return dim.getValuesList().stream()
        .map(v -> DeviceDimension.newBuilder().setName(dim.getName()).setValue(v).build());
  }
}
