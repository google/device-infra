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

package com.google.devtools.mobileharness.fe.v6.service.device.handlers;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static com.google.devtools.mobileharness.fe.v6.service.util.FutureAdapters.toListenableFuture;

import com.github.benmanes.caffeine.cache.AsyncCacheLoader;
import com.github.benmanes.caffeine.cache.AsyncLoadingCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.google.auto.value.AutoValue;
import com.google.common.base.Ascii;
import com.google.common.base.Enums;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import com.google.common.primitives.Ints;
import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.device.provider.RunningTestInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.common.PermissionInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.BasicDeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.BasicDeviceInfo.Form;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.CapabilitiesInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.DeviceHeaderInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.DeviceOverview;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.DeviceOverviewPageData;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.DimensionSourceGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.Dimensions;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.GetDeviceOverviewRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.NetworkInfo;
import com.google.devtools.mobileharness.fe.v6.service.shared.DeviceDataLoader;
import com.google.devtools.mobileharness.fe.v6.service.shared.DeviceDataLoader.DeviceData;
import com.google.devtools.mobileharness.fe.v6.service.shared.DeviceDataLoader.ManagementMode;
import com.google.devtools.mobileharness.fe.v6.service.shared.DeviceInfoUtil;
import com.google.devtools.mobileharness.fe.v6.service.shared.SubDeviceInfoListFactory;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.stream.Stream;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Handler for the GetDeviceOverview RPC. */
@Singleton
public final class GetDeviceOverviewHandler {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final String DIMENSION_SOURCE_DETECTED = "Detected by OmniLab";
  private static final String DIMENSION_SOURCE_DEVICE_CONFIG = "From Device Config";
  private static final String DIMENSION_SOURCE_HOST_CONFIG = "From Host Config";
  private static final String DIMENSION_SOURCE_UNKNOWN = "Unknown";
  private static final String SUBDEVICE_DIMENSIONS = "subdevice_dimensions";

  private final DeviceDataLoader deviceDataLoader;
  private final ListeningExecutorService executor;
  private final HealthAndActivityBuilder healthAndActivityBuilder;
  private final RunningTestInfoProvider runningTestInfoProvider;
  private final DeviceHeaderInfoBuilder deviceHeaderInfoBuilder;
  private final SubDeviceInfoListFactory subDeviceInfoListFactory;
  private final AsyncLoadingCache<DeviceCacheKey, CachedOverview> overviewCache;

  private record CachedOverview(
      DeviceOverviewPageData pageData,
      String deviceSerial,
      String hostName,
      boolean isRecovering) {}

  @AutoValue
  abstract static class DeviceCacheKey {
    abstract UniverseScope universe();

    abstract String deviceId();

    abstract String hostName();

    static DeviceCacheKey create(UniverseScope universe, String deviceId, String hostName) {
      return new AutoValue_GetDeviceOverviewHandler_DeviceCacheKey(universe, deviceId, hostName);
    }
  }

  @Inject
  GetDeviceOverviewHandler(
      DeviceDataLoader deviceDataLoader,
      ListeningExecutorService executor,
      HealthAndActivityBuilder healthAndActivityBuilder,
      RunningTestInfoProvider runningTestInfoProvider,
      DeviceHeaderInfoBuilder deviceHeaderInfoBuilder,
      SubDeviceInfoListFactory subDeviceInfoListFactory) {
    this.deviceDataLoader = deviceDataLoader;
    this.deviceHeaderInfoBuilder = deviceHeaderInfoBuilder;
    this.executor = executor;
    this.healthAndActivityBuilder = healthAndActivityBuilder;
    this.runningTestInfoProvider = runningTestInfoProvider;
    this.subDeviceInfoListFactory = subDeviceInfoListFactory;
    this.overviewCache =
        Caffeine.newBuilder()
            .expireAfterWrite(Duration.ofMinutes(1))
            .maximumSize(1000)
            .executor(executor)
            .buildAsync(new DeviceOverviewLoader());
  }

  public ListenableFuture<DeviceOverviewPageData> getDeviceOverview(
      GetDeviceOverviewRequest request, UniverseScope universe) {
    DeviceCacheKey cacheKey =
        DeviceCacheKey.create(universe, request.getId(), request.getHostName());
    if (request.getForceRefresh()) {
      logger.atInfo().log("Force refreshing cache for %s", cacheKey);
      overviewCache.synchronous().invalidate(cacheKey);
    }
    // Capture caller context before crossing cache/async boundaries so running-test lookups are
    // evaluated per request rather than shared across callers through overviewCache.
    RunningTestInfoProvider requestRunningTestProvider = runningTestInfoProvider.captureContext();
    ListenableFuture<CachedOverview> cachedOverviewFuture =
        toListenableFuture(overviewCache.get(cacheKey));
    return Futures.transformAsync(
        cachedOverviewFuture,
        cachedOverview -> attachRunningTest(cachedOverview, requestRunningTestProvider),
        executor);
  }

  private ListenableFuture<DeviceOverviewPageData> attachRunningTest(
      CachedOverview cachedOverview, RunningTestInfoProvider requestRunningTestProvider) {
    DeviceOverviewPageData pageData = cachedOverview.pageData();
    return Futures.transform(
        healthAndActivityBuilder.populateRunningTestAsync(
            pageData.getOverview().getHealthAndActivity(),
            cachedOverview.deviceSerial(),
            cachedOverview.hostName(),
            cachedOverview.isRecovering(),
            requestRunningTestProvider,
            executor),
        updatedHealthAndActivity ->
            pageData.toBuilder()
                .setOverview(
                    pageData.getOverview().toBuilder()
                        .setHealthAndActivity(updatedHealthAndActivity))
                .build(),
        executor);
  }

  private class DeviceOverviewLoader implements AsyncCacheLoader<DeviceCacheKey, CachedOverview> {
    @Override
    public CompletableFuture<CachedOverview> asyncLoad(DeviceCacheKey key, Executor executor) {
      ListenableFuture<CachedOverview> loadFuture = loadCachedOverview(key);
      return toCompletableFuture(loadFuture);
    }
  }

  private <T> CompletableFuture<T> toCompletableFuture(ListenableFuture<T> listenableFuture) {
    CompletableFuture<T> completableFuture = new CompletableFuture<>();
    Futures.addCallback(
        listenableFuture,
        new FutureCallback<T>() {
          @Override
          public void onSuccess(T result) {
            completableFuture.complete(result);
          }

          @Override
          public void onFailure(Throwable t) {
            completableFuture.completeExceptionally(t);
          }
        },
        executor);
    return completableFuture;
  }

  private ListenableFuture<CachedOverview> loadCachedOverview(DeviceCacheKey key) {
    UniverseScope universe = key.universe();
    String deviceId = key.deviceId();
    logger.atInfo().log("Loading device overview for %s", key);

    return Futures.transform(
        deviceDataLoader.loadDeviceData(deviceId, key.hostName(), universe),
        deviceData -> {
          logger.atInfo().log("Building DeviceOverview for %s", key);
          return buildCachedOverview(deviceId, deviceData, universe);
        },
        executor);
  }

  private CachedOverview buildCachedOverview(
      String deviceId, DeviceData deviceData, UniverseScope universe) {
    DeviceInfo deviceInfo = deviceData.deviceInfo();

    DeviceHeaderInfo headerInfo =
        deviceHeaderInfoBuilder.buildDeviceHeaderInfo(
            deviceInfo,
            Optional.of(deviceData.effectiveDeviceConfig()),
            deviceData.rawLabConfig(),
            universe);

    DeviceOverview overview = buildDeviceOverview(deviceId, deviceData, headerInfo);
    DeviceOverviewPageData pageData =
        DeviceOverviewPageData.newBuilder().setOverview(overview).setHeaderInfo(headerInfo).build();
    String canonicalDeviceId = deviceInfo.getDeviceLocator().getId();
    return new CachedOverview(
        pageData,
        canonicalDeviceId.isEmpty() ? deviceId : canonicalDeviceId,
        deviceInfo.getDeviceLocator().getLabLocator().getHostName(),
        HealthAndActivityBuilder.isAutoRecovering(deviceInfo));
  }

  /**
   * Builds the {@link DeviceOverview} from the device ID, device data, and header info.
   *
   * @param deviceId the ID of the device
   * @param deviceData the loaded device data containing device info and configuration
   * @param headerInfo the device header info containing host and other overview details
   * @return the built DeviceOverview containing basic info, permissions, capabilities, etc.
   */
  private DeviceOverview buildDeviceOverview(
      String deviceId, DeviceData deviceData, DeviceHeaderInfo headerInfo) {
    DeviceInfo deviceInfo = deviceData.deviceInfo();

    DeviceOverview.Builder builder = DeviceOverview.newBuilder().setId(deviceId);

    // HostInfo
    builder.setHost(headerInfo.getHost());

    // BasicDeviceInfo and SubDevices
    ImmutableMap<String, String> dimensions = DeviceInfoUtil.getDimensions(deviceInfo);
    builder.setBasicInfo(buildBasicDeviceInfo(deviceId, dimensions, deviceData.rawLabConfig()));

    // Permissions
    builder.setPermissions(
        PermissionInfo.newBuilder()
            .addAllOwners(deviceInfo.getDeviceFeature().getOwnerList())
            .addAllExecutors(deviceInfo.getDeviceFeature().getExecutorList()));

    // Capabilities
    builder.setCapabilities(
        CapabilitiesInfo.newBuilder()
            .addAllSupportedDrivers(
                ImmutableList.sortedCopyOf(deviceInfo.getDeviceFeature().getDriverList()))
            .addAllSupportedDecorators(
                ImmutableList.sortedCopyOf(deviceInfo.getDeviceFeature().getDecoratorList())));

    // Properties
    builder.putAllProperties(
        deviceInfo.getDeviceFeature().getProperties().getPropertyList().stream()
            .sorted(Comparator.comparing(p -> p.getName()))
            .collect(toImmutableMap(p -> p.getName(), p -> p.getValue())));

    // Dimensions
    builder.setDimensions(buildDimensions(deviceData));

    // HealthAndActivityInfo (current_task is attached per request outside overviewCache)
    builder.setHealthAndActivity(
        healthAndActivityBuilder.buildHealthAndActivityInfoWithoutRunningTest(deviceInfo));

    // subDevices for testbeds
    if (deviceInfo.getDeviceFeature().getTypeList().contains("TestbedDevice")) {
      builder.addAllSubDevices(subDeviceInfoListFactory.create(dimensions));
    }

    boolean isAndroid =
        deviceInfo.getDeviceFeature().getTypeList().stream()
            .anyMatch(type -> Ascii.toLowerCase(type).contains("android"));

    return builder.setIsAndroid(isAndroid).build();
  }

  /**
   * Builds the {@link BasicDeviceInfo} from the device ID, dimensions, and lab config.
   *
   * @param deviceId the ID of the device, used to generate the metrics URL
   * @param allDimensions a map of all device dimensions, used to extract basic info like model, os,
   *     etc.
   * @param labConfigOpt optional lab configuration, used to check if the lab is a fusion lab
   * @return the built BasicDeviceInfo containing hardware, software, and network information
   */
  private BasicDeviceInfo buildBasicDeviceInfo(
      String deviceId,
      ImmutableMap<String, String> allDimensions,
      Optional<LabConfig> labConfigOpt) {
    BasicDeviceInfo.Builder basicInfo =
        BasicDeviceInfo.newBuilder().setModel(allDimensions.getOrDefault("model", ""));

    String formStr = allDimensions.getOrDefault("device_form", "FORM_UNSPECIFIED");
    Form form =
        Enums.getIfPresent(Form.class, formStr.toUpperCase(Locale.ROOT)).or(Form.FORM_UNSPECIFIED);
    basicInfo
        .setForm(form)
        .setOs(allDimensions.getOrDefault("os", ""))
        .setHardware(allDimensions.getOrDefault("hardware", ""))
        .setBuild(allDimensions.getOrDefault("build", ""))
        .setVersion(DeviceInfoUtil.getVersion(allDimensions));

    try {
      basicInfo.setBatteryLevel(
          Integer.parseInt(allDimensions.getOrDefault("battery_level", "-1")));
    } catch (NumberFormatException e) {
      basicInfo.setBatteryLevel(-1); // Default if not a number
    }

    NetworkInfo.Builder network = NetworkInfo.newBuilder();
    Optional.ofNullable(allDimensions.get("wifi_rssi"))
        .map(Ints::tryParse)
        .ifPresent(network::setWifiRssi);
    Optional.ofNullable(allDimensions.get("internet"))
        .flatMap(DeviceInfoUtil::parseBooleanDimension)
        .ifPresent(network::setHasInternet);

    // Reference from V5: java/com/google/devtools/mobileharness/fe/v5/ui/table/basic_info_table.soy

    return basicInfo.setNetwork(network).build();
  }

  private Dimensions buildDimensions(DeviceData deviceData) {
    DeviceInfo deviceInfo = deviceData.deviceInfo();
    DeviceConfig config = deviceData.effectiveDeviceConfig();

    ImmutableMap.Builder<String, DimensionSourceGroup> supportedMap = ImmutableMap.builder();
    ImmutableMap.Builder<String, DimensionSourceGroup> requiredMap = ImmutableMap.builder();

    List<com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension> configSupported =
        ImmutableList.of();
    List<com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension> configRequired =
        ImmutableList.of();
    String configSourceKey =
        switch (deviceData.managementMode()) {
          case HOST_MANAGED -> DIMENSION_SOURCE_HOST_CONFIG;
          case PER_DEVICE ->
              deviceData.rawIndividualConfig().isPresent() ? DIMENSION_SOURCE_DEVICE_CONFIG : "";
          case NOT_SUPPORTED -> "";
        };

    if (config.hasBasicConfig()) {
      configSupported =
          config.getBasicConfig().getCompositeDimension().getSupportedDimensionList().stream()
              .filter(d -> !d.getName().equals(SUBDEVICE_DIMENSIONS))
              .collect(toImmutableList());
      configRequired = config.getBasicConfig().getCompositeDimension().getRequiredDimensionList();
    }

    if (!configSourceKey.isEmpty()) {
      supportedMap.put(
          configSourceKey,
          DimensionSourceGroup.newBuilder()
              .addAllDimensions(convertToFeDimensions(configSupported))
              .build());
      requiredMap.put(
          configSourceKey,
          DimensionSourceGroup.newBuilder()
              .addAllDimensions(convertToFeDimensions(configRequired))
              .build());
    }

    ImmutableSet<com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension>
        configDims =
            Stream.concat(configSupported.stream(), configRequired.stream())
                .collect(toImmutableSet());

    List<com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension> allSupported =
        deviceInfo.getDeviceFeature().getCompositeDimension().getSupportedDimensionList().stream()
            .filter(d -> !d.getName().equals(SUBDEVICE_DIMENSIONS))
            .collect(toImmutableList());
    List<com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension> allRequired =
        deviceInfo.getDeviceFeature().getCompositeDimension().getRequiredDimensionList();

    ImmutableList<DeviceDimension> detectedSupported =
        convertToFeDimensions(
            allSupported.stream().filter(d -> !configDims.contains(d)).collect(toImmutableList()));
    ImmutableList<DeviceDimension> detectedRequired =
        convertToFeDimensions(
            allRequired.stream().filter(d -> !configDims.contains(d)).collect(toImmutableList()));

    String detectedSourceKey =
        deviceData.managementMode() == ManagementMode.NOT_SUPPORTED
            ? DIMENSION_SOURCE_UNKNOWN
            : DIMENSION_SOURCE_DETECTED;

    if (!detectedSupported.isEmpty()) {
      supportedMap.put(
          detectedSourceKey,
          DimensionSourceGroup.newBuilder().addAllDimensions(detectedSupported).build());
    }
    if (!detectedRequired.isEmpty()) {
      requiredMap.put(
          detectedSourceKey,
          DimensionSourceGroup.newBuilder().addAllDimensions(detectedRequired).build());
    }

    return Dimensions.newBuilder()
        .putAllSupported(supportedMap.buildKeepingLast())
        .putAllRequired(requiredMap.buildKeepingLast())
        .build();
  }

  private ImmutableList<DeviceDimension> convertToFeDimensions(
      List<com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension> dimensions) {
    return dimensions.stream()
        .map(this::convertToFeDimension)
        .sorted(
            Comparator.comparing(DeviceDimension::getName).thenComparing(DeviceDimension::getValue))
        .collect(toImmutableList());
  }

  private DeviceDimension convertToFeDimension(
      com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension dimension) {
    return DeviceDimension.newBuilder()
        .setName(dimension.getName())
        .setValue(dimension.getValue())
        .build();
  }
}
