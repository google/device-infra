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

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static com.google.devtools.mobileharness.shared.util.time.TimeUtils.toProtoTimestamp;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.ListeningScheduledExecutorService;
import com.google.common.util.concurrent.SettableFuture;
import com.google.common.util.concurrent.testing.TestingExecutors;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCondition;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceFeature;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceProperties;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceProperty;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.model.proto.Device.HealthCategory;
import com.google.devtools.mobileharness.api.model.proto.Device.TempDimension;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperties;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperty;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabLocator;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceList;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.GroupedDevices;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult.DeviceView;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapability;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.device.provider.RunningTestInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.device.provider.RunningTestInfoProvider.RunningTestInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.DeviceHeaderInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.DeviceOverview;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.DeviceOverviewPageData;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.DeviceType;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.DimensionSourceGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.GetDeviceOverviewRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.HealthAndActivityInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.HealthState;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.HostInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.SubDeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.device.UiState;
import com.google.devtools.mobileharness.fe.v6.service.shared.SubDeviceInfoListFactory;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigResult;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import com.google.protobuf.Timestamp;
import com.google.protobuf.util.Timestamps;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import javax.inject.Inject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@SuppressWarnings("deprecation") // Tests verify the transitional dual-written deprecated state
// field; removed by the follow-up cleanup CL.
@RunWith(JUnit4.class)
public final class GetDeviceOverviewHandlerTest {

  private static final String DEVICE_ID = "test_device_id";
  private static final UniverseScope SELF_UNIVERSE = new UniverseScope.SelfUniverse();
  private static final String UNIVERSE = "test_universe";
  private static final String HOST_NAME = "test_host.google.com";
  private static final Instant NOW = Instant.parse("2025-11-21T10:00:00Z");
  private static final Timestamp NOW_TIMESTAMP = toProtoTimestamp(NOW);

  private static final GetDeviceOverviewRequest DEFAULT_REQUEST =
      GetDeviceOverviewRequest.newBuilder().setId(DEVICE_ID).setUniverse(UNIVERSE).build();

  private static final DeviceDimension DIMENSION_DETECTED_SUPPORTED =
      DeviceDimension.newBuilder().setName("detected_supported").setValue("val1").build();
  private static final DeviceDimension DIMENSION_DETECTED_REQUIRED =
      DeviceDimension.newBuilder().setName("detected_required").setValue("val2").build();
  private static final DeviceDimension DIMENSION_CONFIG_SUPPORTED =
      DeviceDimension.newBuilder().setName("config_supported").setValue("val3").build();
  private static final DeviceDimension DIMENSION_CONFIG_REQUIRED =
      DeviceDimension.newBuilder().setName("config_required").setValue("val4").build();

  private static final DeviceInfo DEFAULT_DEVICE_INFO =
      DeviceInfo.newBuilder()
          .setDeviceLocator(
              DeviceLocator.newBuilder()
                  .setId(DEVICE_ID)
                  .setLabLocator(LabLocator.newBuilder().setHostName(HOST_NAME)))
          .setDeviceStatus(DeviceStatus.IDLE)
          .setDeviceFeature(
              DeviceFeature.newBuilder()
                  .addType("AndroidRealDevice")
                  .setCompositeDimension(
                      DeviceCompositeDimension.newBuilder()
                          .addSupportedDimension(DIMENSION_DETECTED_SUPPORTED)
                          .addSupportedDimension(DIMENSION_CONFIG_SUPPORTED)
                          .addRequiredDimension(DIMENSION_DETECTED_REQUIRED)
                          .addRequiredDimension(DIMENSION_CONFIG_REQUIRED)))
          .setDeviceCondition(DeviceCondition.newBuilder().setLastHealthyTime(NOW_TIMESTAMP))
          .build();

  private static final GetLabInfoResponse DEFAULT_LAB_INFO_RESPONSE =
      GetLabInfoResponse.newBuilder()
          .setLabQueryResult(
              LabQueryResult.newBuilder()
                  .setDeviceView(
                      DeviceView.newBuilder()
                          .setGroupedDevices(
                              GroupedDevices.newBuilder()
                                  .setDeviceList(
                                      DeviceList.newBuilder().addDeviceInfo(DEFAULT_DEVICE_INFO)))))
          .build();

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Bind @Mock private LabInfoProvider labInfoProvider;
  @Bind @Mock private ConfigurationProvider configurationProvider;
  @Mock private ConfigServiceCapability configServiceCapability;
  @Bind @Mock private ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  @Bind @Mock private DeviceHeaderInfoBuilder deviceHeaderInfoBuilder;
  @Bind @Mock private SubDeviceInfoListFactory subDeviceInfoListFactory;
  @Bind @Mock private Environment environment;
  @Bind @Mock private RunningTestInfoProvider runningTestInfoProvider;

  @Bind
  private final ListeningScheduledExecutorService scheduledExecutor =
      TestingExecutors.noOpScheduledExecutor();

  @Bind private ListeningExecutorService executorService = newDirectExecutorService();
  @Bind private InstantSource instantSource = InstantSource.fixed(NOW);

  @Inject private GetDeviceOverviewHandler getDeviceOverviewHandler;

  @Before
  public void setUp() {
    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);

    // Default mock behaviors
    when(labInfoProvider.getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class)))
        .thenReturn(immediateFuture(DEFAULT_LAB_INFO_RESPONSE));
    when(runningTestInfoProvider.captureContext()).thenReturn(runningTestInfoProvider);
    when(runningTestInfoProvider.getRunningTest(anyString(), anyString()))
        .thenReturn(immediateFuture(Optional.empty()));
    when(configurationProvider.getDeviceConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));
    // By default, assume Config Service is available but returns nothing
    when(configurationProvider.getLabConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(
            immediateFuture(ConfigResult.available(Optional.of(LabConfig.getDefaultInstance()))));
    when(deviceHeaderInfoBuilder.buildDeviceHeaderInfo(
            any(), any(), any(), any(UniverseScope.class)))
        .thenReturn(
            DeviceHeaderInfo.newBuilder()
                .setId(DEVICE_ID)
                .setHost(HostInfo.newBuilder().setName(HOST_NAME))
                .build());
    when(environment.isGoogleInternal()).thenReturn(true);
    when(configServiceCapabilityFactory.create(any(UniverseScope.class)))
        .thenReturn(configServiceCapability);
    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(true);
  }

  private void mockDeviceInfo(DeviceInfo deviceInfo) {
    when(labInfoProvider.getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class)))
        .thenReturn(
            immediateFuture(
                GetLabInfoResponse.newBuilder()
                    .setLabQueryResult(
                        LabQueryResult.newBuilder()
                            .setDeviceView(
                                DeviceView.newBuilder()
                                    .setGroupedDevices(
                                        GroupedDevices.newBuilder()
                                            .setDeviceList(
                                                DeviceList.newBuilder()
                                                    .addDeviceInfo(deviceInfo)))))
                    .build()));
  }

  @Test
  public void getDeviceOverview_success() throws Exception {
    ListenableFuture<DeviceOverviewPageData> responseFuture =
        getDeviceOverviewHandler.getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE);

    DeviceOverviewPageData response = responseFuture.get();
    assertThat(response.getOverview().getId()).isEqualTo(DEVICE_ID);
    assertThat(response.getOverview().getHost().getName()).isEqualTo(HOST_NAME);
    assertThat(response.getOverview().hasHealthAndActivity()).isTrue();
    assertThat(response.getHeaderInfo())
        .isEqualTo(
            DeviceHeaderInfo.newBuilder()
                .setId(DEVICE_ID)
                .setHost(HostInfo.newBuilder().setName(HOST_NAME))
                .build());

    verify(labInfoProvider).getLabInfoAsync(any(GetLabInfoRequest.class), eq(SELF_UNIVERSE));
    verify(configurationProvider).getDeviceConfig(eq(DEVICE_ID), eq(SELF_UNIVERSE));
    verify(configurationProvider).getLabConfig(eq(HOST_NAME), eq(SELF_UNIVERSE));
  }

  @Test
  public void getDeviceOverview_cacheHit() throws Exception {
    getDeviceOverviewHandler.getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE).get(); // First call
    getDeviceOverviewHandler.getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE).get(); // Second call

    verify(labInfoProvider).getLabInfoAsync(any(GetLabInfoRequest.class), eq(SELF_UNIVERSE));
    verify(configurationProvider).getDeviceConfig(eq(DEVICE_ID), eq(SELF_UNIVERSE));
    verify(configurationProvider).getLabConfig(eq(HOST_NAME), eq(SELF_UNIVERSE));
  }

  @Test
  public void getDeviceOverview_forceRefresh() throws Exception {
    getDeviceOverviewHandler.getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE).get(); // First call
    getDeviceOverviewHandler
        .getDeviceOverview(DEFAULT_REQUEST.toBuilder().setForceRefresh(true).build(), SELF_UNIVERSE)
        .get(); // Second call with force refresh

    verify(labInfoProvider, times(2))
        .getLabInfoAsync(any(GetLabInfoRequest.class), eq(SELF_UNIVERSE));
    verify(configurationProvider, times(2)).getDeviceConfig(eq(DEVICE_ID), eq(SELF_UNIVERSE));
    verify(configurationProvider, times(2)).getLabConfig(eq(HOST_NAME), eq(SELF_UNIVERSE));
  }

  @Test
  public void getDeviceOverview_differentHostName_notCached() throws Exception {
    getDeviceOverviewHandler
        .getDeviceOverview(DEFAULT_REQUEST.toBuilder().setHostName("host_a").build(), SELF_UNIVERSE)
        .get();
    getDeviceOverviewHandler
        .getDeviceOverview(DEFAULT_REQUEST.toBuilder().setHostName("host_b").build(), SELF_UNIVERSE)
        .get();

    // The same device id on different hosts must not share a cache entry.
    verify(labInfoProvider, times(2))
        .getLabInfoAsync(any(GetLabInfoRequest.class), eq(SELF_UNIVERSE));
  }

  @Test
  public void getDeviceOverview_labInfoProviderFails() throws Exception {
    when(labInfoProvider.getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class)))
        .thenReturn(immediateFailedFuture(new StatusRuntimeException(Status.DEADLINE_EXCEEDED)));

    ListenableFuture<DeviceOverviewPageData> responseFuture =
        getDeviceOverviewHandler.getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE);

    ExecutionException e = assertThrows(ExecutionException.class, responseFuture::get);
    assertThat(e).hasCauseThat().isInstanceOf(StatusRuntimeException.class);
  }

  @Test
  public void getDeviceOverview_deviceConfigFails_gracefulFallback() throws Exception {
    when(configurationProvider.getDeviceConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(immediateFailedFuture(new RuntimeException("Config error")));

    ListenableFuture<DeviceOverviewPageData> responseFuture =
        getDeviceOverviewHandler.getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE);

    // Should NOT throw exception, but return metadata with no config dimensions
    DeviceOverviewPageData response = responseFuture.get();
    assertThat(response.getOverview().getId()).isEqualTo(DEVICE_ID);
    assertThat(response.getOverview().getDimensions().getSupportedMap())
        .doesNotContainKey("From Device Config");
  }

  @Test
  public void getDeviceOverview_dimensions_onlyDetected() throws Exception {
    ListenableFuture<DeviceOverviewPageData> responseFuture =
        getDeviceOverviewHandler.getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE);
    DeviceOverview response = responseFuture.get().getOverview();

    ImmutableMap<String, DimensionSourceGroup> expectedSupported =
        ImmutableMap.of(
            "Detected by OmniLab",
            DimensionSourceGroup.newBuilder()
                .addDimensions(
                    com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension
                        .newBuilder()
                        .setName("config_supported")
                        .setValue("val3"))
                .addDimensions(
                    com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension
                        .newBuilder()
                        .setName("detected_supported")
                        .setValue("val1"))
                .build());
    ImmutableMap<String, DimensionSourceGroup> expectedRequired =
        ImmutableMap.of(
            "Detected by OmniLab",
            DimensionSourceGroup.newBuilder()
                .addDimensions(
                    com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension
                        .newBuilder()
                        .setName("config_required")
                        .setValue("val4"))
                .addDimensions(
                    com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension
                        .newBuilder()
                        .setName("detected_required")
                        .setValue("val2"))
                .build());

    assertThat(response.getDimensions().getSupportedMap())
        .containsExactlyEntriesIn(expectedSupported);
    assertThat(response.getDimensions().getRequiredMap())
        .containsExactlyEntriesIn(expectedRequired);
  }

  @Test
  public void getDeviceOverview_dimensions_withDeviceConfig() throws Exception {
    DeviceConfig deviceConfig =
        DeviceConfig.newBuilder()
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(DIMENSION_CONFIG_SUPPORTED)
                            .addRequiredDimension(DIMENSION_CONFIG_REQUIRED)))
            .build();
    when(configurationProvider.getDeviceConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(deviceConfig))));

    ListenableFuture<DeviceOverviewPageData> responseFuture =
        getDeviceOverviewHandler.getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE);
    DeviceOverview response = responseFuture.get().getOverview();

    ImmutableMap<String, DimensionSourceGroup> expectedSupported =
        ImmutableMap.of(
            "From Device Config",
            DimensionSourceGroup.newBuilder()
                .addDimensions(
                    com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension
                        .newBuilder()
                        .setName("config_supported")
                        .setValue("val3"))
                .build(),
            "Detected by OmniLab",
            DimensionSourceGroup.newBuilder()
                .addDimensions(
                    com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension
                        .newBuilder()
                        .setName("detected_supported")
                        .setValue("val1"))
                .build());
    ImmutableMap<String, DimensionSourceGroup> expectedRequired =
        ImmutableMap.of(
            "From Device Config",
            DimensionSourceGroup.newBuilder()
                .addDimensions(
                    com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension
                        .newBuilder()
                        .setName("config_required")
                        .setValue("val4"))
                .build(),
            "Detected by OmniLab",
            DimensionSourceGroup.newBuilder()
                .addDimensions(
                    com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension
                        .newBuilder()
                        .setName("detected_required")
                        .setValue("val2"))
                .build());

    assertThat(response.getDimensions().getSupportedMap())
        .containsExactlyEntriesIn(expectedSupported);
    assertThat(response.getDimensions().getRequiredMap())
        .containsExactlyEntriesIn(expectedRequired);
  }

  @Test
  public void getDeviceOverview_dimensions_filtersSubdeviceDimensions() throws Exception {
    DeviceDimension subdeviceDim =
        DeviceDimension.newBuilder().setName("subdevice_dimensions").setValue("val").build();
    DeviceInfo deviceInfoWithSubdevice =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceFeature(
                DEFAULT_DEVICE_INFO.getDeviceFeature().toBuilder()
                    .setCompositeDimension(
                        DEFAULT_DEVICE_INFO.getDeviceFeature().getCompositeDimension().toBuilder()
                            .addSupportedDimension(subdeviceDim)))
            .build();
    mockDeviceInfo(deviceInfoWithSubdevice);

    ListenableFuture<DeviceOverviewPageData> responseFuture =
        getDeviceOverviewHandler.getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE);
    DeviceOverview response = responseFuture.get().getOverview();

    DimensionSourceGroup detectedGroup =
        response.getDimensions().getSupportedMap().get("Detected by OmniLab");
    assertThat(detectedGroup.getDimensionsList())
        .doesNotContain(
            com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension
                .newBuilder()
                .setName("subdevice_dimensions")
                .setValue("val")
                .build());
  }

  @Test
  public void getDeviceOverview_dimensions_filtersSubdeviceDimensionsFromConfig() throws Exception {
    DeviceDimension subdeviceDim =
        DeviceDimension.newBuilder().setName("subdevice_dimensions").setValue("val").build();
    DeviceConfig deviceConfig =
        DeviceConfig.newBuilder()
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder().addSupportedDimension(subdeviceDim)))
            .build();
    when(configurationProvider.getDeviceConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(deviceConfig))));

    ListenableFuture<DeviceOverviewPageData> responseFuture =
        getDeviceOverviewHandler.getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE);
    DeviceOverview response = responseFuture.get().getOverview();

    DimensionSourceGroup configGroup =
        response.getDimensions().getSupportedMap().get("From Device Config");
    assertThat(configGroup.getDimensionsList()).isEmpty();
  }

  @Test
  public void getDeviceOverview_dimensions_withHostConfig() throws Exception {
    LabConfig labConfig =
        LabConfig.newBuilder()
            .setHostProperties(
                HostProperties.newBuilder()
                    .addHostProperty(
                        HostProperty.newBuilder().setKey("device_config_mode").setValue("host")))
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(DIMENSION_CONFIG_SUPPORTED)
                            .addRequiredDimension(DIMENSION_CONFIG_REQUIRED)))
            .build();
    when(configurationProvider.getLabConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfig))));
    // DeviceConfig should be ignored even if present
    when(configurationProvider.getDeviceConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(
            immediateFuture(
                ConfigResult.available(Optional.of(DeviceConfig.getDefaultInstance()))));

    ListenableFuture<DeviceOverviewPageData> responseFuture =
        getDeviceOverviewHandler.getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE);
    DeviceOverview response = responseFuture.get().getOverview();

    ImmutableMap<String, DimensionSourceGroup> expectedSupported =
        ImmutableMap.of(
            "From Host Config",
            DimensionSourceGroup.newBuilder()
                .addDimensions(
                    com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension
                        .newBuilder()
                        .setName("config_supported")
                        .setValue("val3"))
                .build(),
            "Detected by OmniLab",
            DimensionSourceGroup.newBuilder()
                .addDimensions(
                    com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension
                        .newBuilder()
                        .setName("detected_supported")
                        .setValue("val1"))
                .build());
    ImmutableMap<String, DimensionSourceGroup> expectedRequired =
        ImmutableMap.of(
            "From Host Config",
            DimensionSourceGroup.newBuilder()
                .addDimensions(
                    com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension
                        .newBuilder()
                        .setName("config_required")
                        .setValue("val4"))
                .build(),
            "Detected by OmniLab",
            DimensionSourceGroup.newBuilder()
                .addDimensions(
                    com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension
                        .newBuilder()
                        .setName("detected_required")
                        .setValue("val2"))
                .build());

    assertThat(response.getDimensions().getSupportedMap())
        .containsExactlyEntriesIn(expectedSupported);
    assertThat(response.getDimensions().getRequiredMap())
        .containsExactlyEntriesIn(expectedRequired);
  }

  @Test
  public void getDeviceOverview_unsupportedUniverse_gracefulFallback() throws Exception {
    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(false);
    when(configurationProvider.getLabConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.unavailable()));
    when(configurationProvider.getDeviceConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.unavailable()));

    DeviceOverviewPageData response =
        getDeviceOverviewHandler.getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE).get();

    assertThat(response.getOverview().getId()).isEqualTo(DEVICE_ID);
    // When universe is not supported, it should behave like situation 2 (no config dimensions,
    // Unknown source)
    assertThat(response.getOverview().getDimensions().getSupportedMap())
        .containsExactly(
            "Unknown",
            DimensionSourceGroup.newBuilder()
                .addDimensions(
                    com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension
                        .newBuilder()
                        .setName("config_supported")
                        .setValue("val3"))
                .addDimensions(
                    com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension
                        .newBuilder()
                        .setName("detected_supported")
                        .setValue("val1"))
                .build());
  }

  // Tests for HealthAndActivityInfo (standard device health categories).

  private HealthAndActivityInfo getHealthAndActivity() throws Exception {
    return getDeviceOverviewHandler
        .getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE)
        .get()
        .getOverview()
        .getHealthAndActivity();
  }

  @Test
  public void healthAndActivity_inService_idle() throws Exception {
    mockDeviceInfo(DEFAULT_DEVICE_INFO.toBuilder().setDeviceStatus(DeviceStatus.IDLE).build());
    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(info.getTitle()).isEqualTo("In Service (Idle)");
    assertThat(info.getSubtitle()).isEqualTo("The device is healthy and ready for new tasks.");
    assertThat(info.getUiState()).isEqualTo(UiState.HEALTHY);
    // Transitional dual-write for older frontends; removed by the cleanup CL.
    assertThat(info.getState()).isEqualTo(HealthState.IN_SERVICE_IDLE);
    assertThat(info.getDeviceStatus().getStatus()).isEqualTo("IDLE");
    assertThat(info.getDeviceStatus().getIsCritical()).isFalse();
    assertThat(info.getDeviceTypesList())
        .containsExactly(
            DeviceType.newBuilder().setType("AndroidRealDevice").setIsAbnormal(false).build());
    assertThat(info.getLastInServiceTime()).isEqualTo(NOW_TIMESTAMP);
  }

  @Test
  public void healthAndActivity_missingLastInServiceTime() throws Exception {
    mockDeviceInfo(
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceCondition(
                DEFAULT_DEVICE_INFO.getDeviceCondition().toBuilder().clearLastHealthyTime())
            .build());

    assertThat(getHealthAndActivity().hasLastInServiceTime()).isFalse();
  }

  @Test
  public void healthAndActivity_deviceStatusModifyTime_populatedWhenPresent() throws Exception {
    Timestamp statusModifyTime = toProtoTimestamp(Instant.parse("2025-11-21T09:30:00Z"));
    mockDeviceInfo(
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceCondition(
                DEFAULT_DEVICE_INFO.getDeviceCondition().toBuilder()
                    .setStatusModifyTime(statusModifyTime))
            .build());

    HealthAndActivityInfo info = getHealthAndActivity();
    assertThat(info.getDeviceStatus().hasModifyTime()).isTrue();
    assertThat(info.getDeviceStatus().getModifyTime()).isEqualTo(statusModifyTime);
  }

  @Test
  public void healthAndActivity_deviceStatusModifyTime_omittedWhenUnsetOrEpoch() throws Exception {
    assertThat(getHealthAndActivity().getDeviceStatus().hasModifyTime()).isFalse();

    mockDeviceInfo(
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceCondition(
                DEFAULT_DEVICE_INFO.getDeviceCondition().toBuilder()
                    .setStatusModifyTime(Timestamps.EPOCH))
            .build());
    assertThat(
            getDeviceOverviewHandler
                .getDeviceOverview(
                    DEFAULT_REQUEST.toBuilder().setForceRefresh(true).build(), SELF_UNIVERSE)
                .get()
                .getOverview()
                .getHealthAndActivity()
                .getDeviceStatus()
                .hasModifyTime())
        .isFalse();
  }

  @Test
  public void healthAndActivity_inService_busy() throws Exception {
    mockDeviceInfo(DEFAULT_DEVICE_INFO.toBuilder().setDeviceStatus(DeviceStatus.BUSY).build());
    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(info.getTitle()).isEqualTo("In Service (Busy)");
    assertThat(info.getSubtitle()).isEqualTo("The device is healthy and currently running a task.");
    assertThat(info.getUiState()).isEqualTo(UiState.BUSY);
    assertThat(info.getState()).isEqualTo(HealthState.IN_SERVICE_BUSY);
    assertThat(info.getCurrentTask().getType()).isEqualTo("Test");
  }

  @Test
  public void getDeviceOverview_busyDeviceCacheHit_looksUpRunningTestPerRequest() throws Exception {
    mockDeviceInfo(DEFAULT_DEVICE_INFO.toBuilder().setDeviceStatus(DeviceStatus.BUSY).build());
    when(runningTestInfoProvider.getRunningTest(DEVICE_ID, HOST_NAME))
        .thenReturn(
            immediateFuture(Optional.of(new RunningTestInfo("test-1", "job-1"))),
            immediateFuture(Optional.empty()));

    HealthAndActivityInfo firstCall = getHealthAndActivity();
    HealthAndActivityInfo secondCall = getHealthAndActivity();

    // Device metadata is cached, while running-test info is resolved separately for each caller.
    verify(labInfoProvider).getLabInfoAsync(any(GetLabInfoRequest.class), eq(SELF_UNIVERSE));
    verify(runningTestInfoProvider, times(2)).getRunningTest(DEVICE_ID, HOST_NAME);
    assertThat(firstCall.getCurrentTask().getType()).isEqualTo("Test");
    assertThat(firstCall.getCurrentTask().getTaskId()).isEqualTo("test-1");
    assertThat(firstCall.getCurrentTask().getJobId()).isEqualTo("job-1");
    assertThat(secondCall.getCurrentTask().getType()).isEqualTo("Test");
    assertThat(secondCall.getCurrentTask().getTaskId()).isEmpty();
    assertThat(secondCall.getCurrentTask().getJobId()).isEmpty();
  }

  @Test
  public void getDeviceOverview_busyDevice_usesCapturedRunningTestContext() throws Exception {
    DeviceInfo busyDevice =
        DEFAULT_DEVICE_INFO.toBuilder().setDeviceStatus(DeviceStatus.BUSY).build();
    SettableFuture<GetLabInfoResponse> labInfoFuture = SettableFuture.create();
    when(labInfoProvider.getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class)))
        .thenReturn(labInfoFuture);
    RunningTestInfoProvider capturedProvider = mock(RunningTestInfoProvider.class);
    when(runningTestInfoProvider.captureContext()).thenReturn(capturedProvider);
    when(capturedProvider.getRunningTest(DEVICE_ID, HOST_NAME))
        .thenReturn(immediateFuture(Optional.of(new RunningTestInfo("test-2", "job-2"))));

    ListenableFuture<DeviceOverviewPageData> responseFuture =
        getDeviceOverviewHandler.getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE);
    // Context must be captured on the calling thread before the async load finishes.
    verify(runningTestInfoProvider).captureContext();
    verify(capturedProvider, never()).getRunningTest(anyString(), anyString());

    labInfoFuture.set(
        GetLabInfoResponse.newBuilder()
            .setLabQueryResult(
                LabQueryResult.newBuilder()
                    .setDeviceView(
                        DeviceView.newBuilder()
                            .setGroupedDevices(
                                GroupedDevices.newBuilder()
                                    .setDeviceList(
                                        DeviceList.newBuilder().addDeviceInfo(busyDevice)))))
            .build());
    HealthAndActivityInfo info = responseFuture.get().getOverview().getHealthAndActivity();

    verify(capturedProvider).getRunningTest(DEVICE_ID, HOST_NAME);
    verify(runningTestInfoProvider, never()).getRunningTest(anyString(), anyString());
    assertThat(info.getCurrentTask().getTaskId()).isEqualTo("test-2");
    assertThat(info.getCurrentTask().getJobId()).isEqualTo("job-2");
  }

  @Test
  public void getDeviceOverview_busyDevice_runningTestLookupFails_omitsTaskIds() throws Exception {
    mockDeviceInfo(DEFAULT_DEVICE_INFO.toBuilder().setDeviceStatus(DeviceStatus.BUSY).build());
    when(runningTestInfoProvider.getRunningTest(DEVICE_ID, HOST_NAME))
        .thenReturn(immediateFailedFuture(new RuntimeException("lookup failed")));

    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(info.getCurrentTask().getType()).isEqualTo("Test");
    assertThat(info.getCurrentTask().getTaskId()).isEmpty();
    assertThat(info.getCurrentTask().getJobId()).isEmpty();
  }

  @Test
  public void getDeviceOverview_busyDevice_usesCanonicalDeviceIdForRunningTestLookup()
      throws Exception {
    mockDeviceInfo(DEFAULT_DEVICE_INFO.toBuilder().setDeviceStatus(DeviceStatus.BUSY).build());
    when(runningTestInfoProvider.getRunningTest(DEVICE_ID, HOST_NAME))
        .thenReturn(immediateFuture(Optional.of(new RunningTestInfo("test-case", "job-case"))));
    GetDeviceOverviewRequest upperCaseRequest =
        DEFAULT_REQUEST.toBuilder().setId("TEST_DEVICE_ID").build();

    HealthAndActivityInfo info =
        getDeviceOverviewHandler
            .getDeviceOverview(upperCaseRequest, SELF_UNIVERSE)
            .get()
            .getOverview()
            .getHealthAndActivity();

    verify(runningTestInfoProvider).getRunningTest(DEVICE_ID, HOST_NAME);
    verify(runningTestInfoProvider, never()).getRunningTest(eq("TEST_DEVICE_ID"), anyString());
    assertThat(info.getCurrentTask().getTaskId()).isEqualTo("test-case");
    assertThat(info.getCurrentTask().getJobId()).isEqualTo("job-case");
  }

  @Test
  public void getDeviceOverview_busyDeviceRequestWithoutHost_looksUpRunningTestOnItsLabHost()
      throws Exception {
    mockDeviceInfo(DEFAULT_DEVICE_INFO.toBuilder().setDeviceStatus(DeviceStatus.BUSY).build());
    when(runningTestInfoProvider.getRunningTest(DEVICE_ID, HOST_NAME))
        .thenReturn(immediateFuture(Optional.of(new RunningTestInfo("test-host", "job-host"))));

    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(DEFAULT_REQUEST.getHostName()).isEmpty();
    verify(runningTestInfoProvider).getRunningTest(DEVICE_ID, HOST_NAME);
    assertThat(info.getCurrentTask().getTaskId()).isEqualTo("test-host");
    assertThat(info.getCurrentTask().getJobId()).isEqualTo("job-host");
  }

  @Test
  public void getDeviceOverview_busyDeviceConcurrentCacheJoin_resolvesRunningTestPerCaller()
      throws Exception {
    DeviceInfo busyDevice =
        DEFAULT_DEVICE_INFO.toBuilder().setDeviceStatus(DeviceStatus.BUSY).build();
    SettableFuture<GetLabInfoResponse> labInfoFuture = SettableFuture.create();
    when(labInfoProvider.getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class)))
        .thenReturn(labInfoFuture);
    RunningTestInfoProvider callerAProvider = mock(RunningTestInfoProvider.class);
    RunningTestInfoProvider callerBProvider = mock(RunningTestInfoProvider.class);
    when(runningTestInfoProvider.captureContext()).thenReturn(callerAProvider, callerBProvider);
    when(callerAProvider.getRunningTest(DEVICE_ID, HOST_NAME))
        .thenReturn(immediateFuture(Optional.of(new RunningTestInfo("test-a", "job-a"))));
    when(callerBProvider.getRunningTest(DEVICE_ID, HOST_NAME))
        .thenReturn(immediateFuture(Optional.empty()));

    ListenableFuture<DeviceOverviewPageData> callerAFuture =
        getDeviceOverviewHandler.getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE);
    ListenableFuture<DeviceOverviewPageData> callerBFuture =
        getDeviceOverviewHandler.getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE);

    labInfoFuture.set(
        GetLabInfoResponse.newBuilder()
            .setLabQueryResult(
                LabQueryResult.newBuilder()
                    .setDeviceView(
                        DeviceView.newBuilder()
                            .setGroupedDevices(
                                GroupedDevices.newBuilder()
                                    .setDeviceList(
                                        DeviceList.newBuilder().addDeviceInfo(busyDevice)))))
            .build());
    HealthAndActivityInfo callerAInfo = callerAFuture.get().getOverview().getHealthAndActivity();
    HealthAndActivityInfo callerBInfo = callerBFuture.get().getOverview().getHealthAndActivity();

    verify(labInfoProvider).getLabInfoAsync(any(GetLabInfoRequest.class), eq(SELF_UNIVERSE));
    verify(callerAProvider).getRunningTest(DEVICE_ID, HOST_NAME);
    verify(callerBProvider).getRunningTest(DEVICE_ID, HOST_NAME);
    assertThat(callerAInfo.getCurrentTask().getType()).isEqualTo("Test");
    assertThat(callerAInfo.getCurrentTask().getTaskId()).isEqualTo("test-a");
    assertThat(callerAInfo.getCurrentTask().getJobId()).isEqualTo("job-a");
    assertThat(callerBInfo.getCurrentTask().getType()).isEqualTo("Test");
    assertThat(callerBInfo.getCurrentTask().getTaskId()).isEmpty();
    assertThat(callerBInfo.getCurrentTask().getJobId()).isEmpty();
  }

  @Test
  public void healthAndActivity_inTransition_lameduck() throws Exception {
    mockDeviceInfo(DEFAULT_DEVICE_INFO.toBuilder().setDeviceStatus(DeviceStatus.LAMEDUCK).build());
    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(info.getTitle()).isEqualTo("In Transition (Lameduck)");
    assertThat(info.getUiState()).isEqualTo(UiState.TRANSITIONING);
    assertThat(info.getState()).isEqualTo(HealthState.OUT_OF_SERVICE_TEMP_MAINT);
    assertThat(info.getDeviceStatus().getStatus()).isEqualTo("LAMEDUCK");
    assertThat(info.getDeviceStatus().getIsCritical()).isFalse();
    assertThat(info.getSubtitle()).contains("draining");
  }

  @Test
  public void healthAndActivity_inTransition_init() throws Exception {
    mockDeviceInfo(DEFAULT_DEVICE_INFO.toBuilder().setDeviceStatus(DeviceStatus.INIT).build());
    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(info.getTitle()).isEqualTo("In Transition (Initializing)");
    assertThat(info.getUiState()).isEqualTo(UiState.TRANSITIONING);
    assertThat(info.getState()).isEqualTo(HealthState.OUT_OF_SERVICE_TEMP_MAINT);
    assertThat(info.getDeviceStatus().getIsCritical()).isFalse();
    assertThat(info.getDiagnostics().getDiagnosis()).contains("INIT");
  }

  @Test
  public void healthAndActivity_quarantinedIdle() throws Exception {
    DeviceInfo quarantinedDevice =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceCondition(
                DEFAULT_DEVICE_INFO.getDeviceCondition().toBuilder()
                    .addTempDimension(
                        TempDimension.newBuilder()
                            .setDimension(
                                DeviceDimension.newBuilder()
                                    .setName("quarantined")
                                    .setValue("true"))))
            .build();
    mockDeviceInfo(quarantinedDevice);
    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(info.getTitle()).isEqualTo("Quarantined");
    assertThat(info.getUiState()).isEqualTo(UiState.BLOCKED);
    assertThat(info.getState()).isEqualTo(HealthState.IDLE_BUT_QUARANTINED);
    assertThat(info.getDeviceStatus().getIsCritical()).isTrue();
    assertThat(info.getDiagnostics().getDiagnosis())
        .contains("Device has been manually quarantined");
  }

  @Test
  public void healthAndActivity_inAutoRecovery_busyWithAbnormalType() throws Exception {
    // BUSY + abnormal type = In Auto Recovery (upstream standard: any BUSY device with unhealthy
    // device types is treated as in automated recovery, without inspecting the running job).
    DeviceInfo recoveringDevice =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceStatus(DeviceStatus.BUSY)
            .setDeviceFeature(
                DEFAULT_DEVICE_INFO.getDeviceFeature().toBuilder()
                    .clearType()
                    .addType("AndroidRealDevice")
                    .addType("DisconnectedDevice"))
            .build();
    mockDeviceInfo(recoveringDevice);
    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(info.getTitle()).isEqualTo("In Auto Recovery");
    assertThat(info.getUiState()).isEqualTo(UiState.RECOVERING);
    assertThat(info.getState()).isEqualTo(HealthState.OUT_OF_SERVICE_RECOVERING);
    assertThat(info.getDeviceStatus().getIsCritical()).isFalse();
    assertThat(info.getDeviceTypesList())
        .containsExactly(
            DeviceType.newBuilder().setType("AndroidRealDevice").setIsAbnormal(false).build(),
            DeviceType.newBuilder().setType("DisconnectedDevice").setIsAbnormal(true).build());
    assertThat(info.getCurrentTask().getType()).isEqualTo("Recovery Task");
  }

  @Test
  public void healthAndActivity_needsManualRepair_missing() throws Exception {
    DeviceInfo missingDevice =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceStatus(DeviceStatus.MISSING)
            .setDeviceFeature(
                DEFAULT_DEVICE_INFO.getDeviceFeature().toBuilder()
                    .clearType()
                    .addType("AndroidRealDevice")
                    .addType("DisconnectedDevice"))
            .build();
    mockDeviceInfo(missingDevice);
    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(info.getTitle()).isEqualTo("Needs Manual Repair");
    assertThat(info.getUiState()).isEqualTo(UiState.ERROR);
    assertThat(info.getState()).isEqualTo(HealthState.OUT_OF_SERVICE_NEEDS_FIXING);
    assertThat(info.getDeviceStatus().getIsCritical()).isTrue();
    assertThat(info.getDiagnostics().getDiagnosis()).contains("MISSING");
    assertThat(info.getDiagnostics().getDiagnosis()).contains("DisconnectedDevice");
    assertThat(info.getDiagnostics().getExplanation()).contains("stopped sending heartbeats");
    assertThat(info.getDiagnostics().getSuggestedAction()).contains("Check device power");
  }

  @Test
  public void healthAndActivity_needsManualRepair_noTypes() throws Exception {
    DeviceInfo noTypeDevice =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceStatus(DeviceStatus.FAILED)
            .setDeviceFeature(DEFAULT_DEVICE_INFO.getDeviceFeature().toBuilder().clearType())
            .build();
    mockDeviceInfo(noTypeDevice);
    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(info.getTitle()).isEqualTo("Needs Manual Repair");
    assertThat(info.getUiState()).isEqualTo(UiState.ERROR);
    assertThat(info.getState()).isEqualTo(HealthState.OUT_OF_SERVICE_NEEDS_FIXING);
    assertThat(info.getDeviceStatus().getIsCritical()).isTrue();
    assertThat(info.getDiagnostics().getDiagnosis()).contains("no type detected");
    assertThat(info.getDiagnostics().getDiagnosis()).contains("FAILED");
  }

  @Test
  public void healthAndActivity_needsManualRepair_idleNoTypes() throws Exception {
    // A device with no detected type cannot be allocated, so even when IDLE it needs manual repair
    // (not In Service).
    DeviceInfo idleNoTypeDevice =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(DEFAULT_DEVICE_INFO.getDeviceFeature().toBuilder().clearType())
            .build();
    mockDeviceInfo(idleNoTypeDevice);
    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(info.getTitle()).isEqualTo("Needs Manual Repair");
    assertThat(info.getUiState()).isEqualTo(UiState.ERROR);
    assertThat(info.getState()).isEqualTo(HealthState.OUT_OF_SERVICE_NEEDS_FIXING);
    assertThat(info.getDeviceStatus().getIsCritical()).isTrue();
    assertThat(info.getDiagnostics().getDiagnosis()).contains("no type detected");
    assertThat(info.getDiagnostics().getDiagnosis()).contains("IDLE");
  }

  @Test
  public void healthAndActivity_nonAndroid_iosIdle_inService() throws Exception {
    // Categorization is device-agnostic: a healthy non-Android device is In Service, not Unknown.
    DeviceInfo iosDevice =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceStatus(DeviceStatus.IDLE)
            .setDeviceFeature(
                DEFAULT_DEVICE_INFO.getDeviceFeature().toBuilder()
                    .clearType()
                    .addType("IosRealDevice"))
            .build();
    mockDeviceInfo(iosDevice);
    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(info.getTitle()).isEqualTo("In Service (Idle)");
    assertThat(info.getUiState()).isEqualTo(UiState.HEALTHY);
  }

  @Test
  public void healthAndActivity_withUpstreamHealthCategory_inService() throws Exception {
    // Upstream 1P Master GetLabInfo sets health_category directly on DeviceInfo.
    DeviceInfo device =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceStatus(DeviceStatus.IDLE)
            .setHealthCategory(HealthCategory.HEALTH_CATEGORY_IN_SERVICE)
            .build();
    mockDeviceInfo(device);
    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(info.getTitle()).isEqualTo("In Service (Idle)");
    assertThat(info.getUiState()).isEqualTo(UiState.HEALTHY);
    assertThat(info.getState()).isEqualTo(HealthState.IN_SERVICE_IDLE);
  }

  @Test
  public void healthAndActivity_withUpstreamHealthCategory_inAutoRecovery() throws Exception {
    DeviceInfo device =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceStatus(DeviceStatus.BUSY)
            .setHealthCategory(HealthCategory.HEALTH_CATEGORY_IN_AUTO_RECOVERY)
            .build();
    mockDeviceInfo(device);
    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(info.getTitle()).isEqualTo("In Auto Recovery");
    assertThat(info.getUiState()).isEqualTo(UiState.RECOVERING);
    assertThat(info.getState()).isEqualTo(HealthState.OUT_OF_SERVICE_RECOVERING);
    assertThat(info.getCurrentTask().getType()).isEqualTo("Recovery Task");
  }

  @Test
  public void healthAndActivity_withUpstreamHealthCategory_inTransition() throws Exception {
    DeviceInfo device =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceStatus(DeviceStatus.LAMEDUCK)
            .setHealthCategory(HealthCategory.HEALTH_CATEGORY_IN_TRANSITION)
            .build();
    mockDeviceInfo(device);
    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(info.getTitle()).isEqualTo("In Transition (Lameduck)");
    assertThat(info.getUiState()).isEqualTo(UiState.TRANSITIONING);
  }

  @Test
  public void healthAndActivity_withUpstreamHealthCategory_needManualRepair() throws Exception {
    DeviceInfo device =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceStatus(DeviceStatus.FAILED)
            .setHealthCategory(HealthCategory.HEALTH_CATEGORY_NEED_MANUAL_REPAIR)
            .build();
    mockDeviceInfo(device);
    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(info.getTitle()).isEqualTo("Needs Manual Repair");
    assertThat(info.getUiState()).isEqualTo(UiState.ERROR);
  }

  @Test
  public void healthAndActivity_hasDeviceError() throws Exception {
    DeviceInfo device =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceCondition(
                DEFAULT_DEVICE_INFO.getDeviceCondition().toBuilder().setHasDeviceError(true))
            .build();
    mockDeviceInfo(device);
    HealthAndActivityInfo info = getHealthAndActivity();

    assertThat(info.getHasDeviceError()).isTrue();
  }

  @Test
  public void getDeviceOverview_androidSpecificLogic() throws Exception {
    DeviceInfo androidDevice =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceFeature(
                DEFAULT_DEVICE_INFO.getDeviceFeature().toBuilder()
                    .clearType()
                    .addType("AndroidRealDevice")
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName("os")
                                    .setValue("Android")
                                    .build())
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName("release_version")
                                    .setValue("12")
                                    .build())
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName("sdk_version")
                                    .setValue("31")
                                    .build())))
            .build();
    mockDeviceInfo(androidDevice);

    DeviceOverview response =
        getDeviceOverviewHandler
            .getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE)
            .get()
            .getOverview();

    assertThat(response.getBasicInfo().getVersion()).isEqualTo("12");
    assertThat(response.getIsAndroid()).isTrue();

    DeviceInfo otherDevice =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceFeature(
                DEFAULT_DEVICE_INFO.getDeviceFeature().toBuilder()
                    .clearType()
                    .addType("LinuxRealDevice")
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName("os")
                                    .setValue("Linux")
                                    .build())
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName("software_version")
                                    .setValue("ubuntu_20.04")
                                    .build())))
            .build();
    mockDeviceInfo(otherDevice);
    GetDeviceOverviewRequest forceRefreshRequest =
        DEFAULT_REQUEST.toBuilder().setForceRefresh(true).build();

    response =
        getDeviceOverviewHandler
            .getDeviceOverview(forceRefreshRequest, SELF_UNIVERSE)
            .get()
            .getOverview();
    assertThat(response.getBasicInfo().getVersion()).isEqualTo("ubuntu_20.04");
    assertThat(response.getIsAndroid()).isFalse();
  }

  @Test
  public void getDeviceOverview_isAndroidDetectionLogic() throws Exception {
    // Case 1: Type is lowercase "android" -> true
    DeviceInfo androidDevice =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceFeature(
                DEFAULT_DEVICE_INFO.getDeviceFeature().toBuilder().clearType().addType("android"))
            .build();
    mockDeviceInfo(androidDevice);
    DeviceOverview response =
        getDeviceOverviewHandler
            .getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE)
            .get()
            .getOverview();
    assertThat(response.getIsAndroid()).isTrue();

    // Case 2: Type is "FailedAndroidRealDevice" -> true
    DeviceInfo failedAndroidDevice =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceFeature(
                DEFAULT_DEVICE_INFO.getDeviceFeature().toBuilder()
                    .clearType()
                    .addType("FailedAndroidRealDevice"))
            .build();
    mockDeviceInfo(failedAndroidDevice);
    GetDeviceOverviewRequest forceRefreshRequest =
        DEFAULT_REQUEST.toBuilder().setForceRefresh(true).build();
    response =
        getDeviceOverviewHandler
            .getDeviceOverview(forceRefreshRequest, SELF_UNIVERSE)
            .get()
            .getOverview();
    assertThat(response.getIsAndroid()).isTrue();

    // Case 3: Type list is empty -> false
    DeviceInfo noTypeDevice =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceFeature(DEFAULT_DEVICE_INFO.getDeviceFeature().toBuilder().clearType())
            .build();
    mockDeviceInfo(noTypeDevice);
    response =
        getDeviceOverviewHandler
            .getDeviceOverview(forceRefreshRequest, SELF_UNIVERSE)
            .get()
            .getOverview();
    assertThat(response.getIsAndroid()).isFalse();
  }

  @Test
  public void getDeviceOverview_malformedNumericFields_gracefulFallback() throws Exception {
    DeviceInfo malformedDevice =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceFeature(
                DEFAULT_DEVICE_INFO.getDeviceFeature().toBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName("battery_level")
                                    .setValue("not_a_number")
                                    .build())
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName("wifi_rssi")
                                    .setValue("bad_rssi")
                                    .build())
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName("internet")
                                    .setValue("unknown")
                                    .build())))
            .build();
    mockDeviceInfo(malformedDevice);

    DeviceOverview response =
        getDeviceOverviewHandler
            .getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE)
            .get()
            .getOverview();

    assertThat(response.getBasicInfo().getBatteryLevel()).isEqualTo(-1);
    assertThat(response.getBasicInfo().getNetwork().hasWifiRssi()).isFalse();
    assertThat(response.getBasicInfo().getNetwork().hasHasInternet()).isFalse();
  }

  @Test
  public void getDeviceOverview_networkDimensions_populatedWhenPresent() throws Exception {
    DeviceInfo deviceWithNetwork =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceFeature(
                DEFAULT_DEVICE_INFO.getDeviceFeature().toBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName("wifi_rssi")
                                    .setValue("-55")
                                    .build())
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName("internet")
                                    .setValue("false")
                                    .build())))
            .build();
    mockDeviceInfo(deviceWithNetwork);

    DeviceOverview response =
        getDeviceOverviewHandler
            .getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE)
            .get()
            .getOverview();

    assertThat(response.getBasicInfo().getNetwork().hasWifiRssi()).isTrue();
    assertThat(response.getBasicInfo().getNetwork().getWifiRssi()).isEqualTo(-55);
    assertThat(response.getBasicInfo().getNetwork().hasHasInternet()).isTrue();
    assertThat(response.getBasicInfo().getNetwork().getHasInternet()).isFalse();
  }

  @Test
  public void getDeviceOverview_zeroBatteryAndWifiRssi_setsExplicitPresence() throws Exception {
    DeviceInfo deviceWithZeroValues =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceFeature(
                DEFAULT_DEVICE_INFO.getDeviceFeature().toBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName("battery_level")
                                    .setValue("0")
                                    .build())
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName("wifi_rssi")
                                    .setValue("0")
                                    .build())))
            .build();
    mockDeviceInfo(deviceWithZeroValues);

    DeviceOverview response =
        getDeviceOverviewHandler
            .getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE)
            .get()
            .getOverview();

    assertThat(response.getBasicInfo().hasBatteryLevel()).isTrue();
    assertThat(response.getBasicInfo().getBatteryLevel()).isEqualTo(0);
    assertThat(response.getBasicInfo().getNetwork().hasWifiRssi()).isTrue();
    assertThat(response.getBasicInfo().getNetwork().getWifiRssi()).isEqualTo(0);
    assertThat(response.getBasicInfo().getNetwork().hasHasInternet()).isFalse();
  }

  @Test
  public void getDeviceOverview_testbedSubDevices() throws Exception {
    DeviceInfo testbedDeviceInfo =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceFeature(
                DEFAULT_DEVICE_INFO.getDeviceFeature().toBuilder().addType("TestbedDevice"))
            .build();
    mockDeviceInfo(testbedDeviceInfo);

    SubDeviceInfo subDevice = SubDeviceInfo.newBuilder().setId("sub_id").build();
    when(subDeviceInfoListFactory.create(any())).thenReturn(ImmutableList.of(subDevice));

    DeviceOverview response =
        getDeviceOverviewHandler
            .getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE)
            .get()
            .getOverview();

    assertThat(response.getSubDevicesList()).containsExactly(subDevice);
    verify(subDeviceInfoListFactory).create(any());
  }

  @Test
  public void getDeviceOverview_capabilitiesAndProperties_sorted() throws Exception {
    DeviceInfo deviceInfo =
        DEFAULT_DEVICE_INFO.toBuilder()
            .setDeviceFeature(
                DEFAULT_DEVICE_INFO.getDeviceFeature().toBuilder()
                    .addDriver("DriverB")
                    .addDriver("DriverA")
                    .addDecorator("DecoratorB")
                    .addDecorator("DecoratorA")
                    .setProperties(
                        DeviceProperties.newBuilder()
                            .addProperty(
                                DeviceProperty.newBuilder().setName("PropB").setValue("ValB"))
                            .addProperty(
                                DeviceProperty.newBuilder().setName("PropA").setValue("ValA"))))
            .build();
    mockDeviceInfo(deviceInfo);

    DeviceOverview response =
        getDeviceOverviewHandler
            .getDeviceOverview(DEFAULT_REQUEST, SELF_UNIVERSE)
            .get()
            .getOverview();

    assertThat(response.getCapabilities().getSupportedDriversList())
        .containsExactly("DriverA", "DriverB")
        .inOrder();
    assertThat(response.getCapabilities().getSupportedDecoratorsList())
        .containsExactly("DecoratorA", "DecoratorB")
        .inOrder();
    assertThat(response.getPropertiesMap())
        .containsExactly("PropA", "ValA", "PropB", "ValB")
        .inOrder();
  }
}
