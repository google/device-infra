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

package com.google.devtools.mobileharness.fe.v6.service.shared;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceLocator;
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
import com.google.devtools.mobileharness.fe.v6.service.shared.DeviceDataLoader.DeviceData;
import com.google.devtools.mobileharness.fe.v6.service.shared.DeviceDataLoader.ManagementMode;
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
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import javax.inject.Inject;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class DeviceDataLoaderTest {

  private static final String DEVICE_ID = "test_device_id";
  private static final UniverseScope UNIVERSE = new UniverseScope.SelfUniverse();
  private static final UniverseScope UNSUPPORTED_UNIVERSE =
      new UniverseScope.RoutedUniverse("not_supported");
  private static final String HOST_NAME = "test_host";

  private static final DeviceInfo DEFAULT_DEVICE_INFO =
      DeviceInfo.newBuilder()
          .setDeviceLocator(
              DeviceLocator.newBuilder()
                  .setId(DEVICE_ID)
                  .setLabLocator(LabLocator.newBuilder().setHostName(HOST_NAME)))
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
  @Bind @Mock private Environment environment;
  @Bind private ListeningExecutorService executor = newDirectExecutorService();

  @Inject private DeviceDataLoader deviceDataLoader;

  @Before
  public void setUp() {
    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);

    when(configServiceCapabilityFactory.create(any(UniverseScope.class)))
        .thenReturn(configServiceCapability);
    when(labInfoProvider.getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class)))
        .thenReturn(immediateFuture(DEFAULT_LAB_INFO_RESPONSE));

    // Default stubs for working service (UNIVERSE)
    when(configurationProvider.getDeviceConfig(anyString(), eq(UNIVERSE)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));
    when(configurationProvider.getLabConfig(anyString(), eq(UNIVERSE)))
        .thenReturn(
            immediateFuture(ConfigResult.available(Optional.of(LabConfig.getDefaultInstance()))));

    // Default stubs for unsupported service (UNSUPPORTED_UNIVERSE)
    when(configurationProvider.getDeviceConfig(anyString(), eq(UNSUPPORTED_UNIVERSE)))
        .thenReturn(immediateFuture(ConfigResult.unavailable()));
    when(configurationProvider.getLabConfig(anyString(), eq(UNSUPPORTED_UNIVERSE)))
        .thenReturn(immediateFuture(ConfigResult.unavailable()));

    when(environment.isGoogleInternal()).thenReturn(true);
    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(true);
  }

  @Test
  public void loadDeviceData_perDevice_success() throws Exception {
    DeviceConfig individualConfig = DeviceConfig.newBuilder().setUuid(DEVICE_ID).build();
    when(configurationProvider.getDeviceConfig(DEVICE_ID, UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(individualConfig))));

    DeviceData deviceData = deviceDataLoader.loadDeviceData(DEVICE_ID, UNIVERSE).get();

    assertThat(deviceData.managementMode()).isEqualTo(ManagementMode.PER_DEVICE);
    assertThat(deviceData.effectiveDeviceConfig()).isEqualTo(individualConfig);
    assertThat(deviceData.isConfigSupported()).isTrue();
    assertThat(deviceData.configLoadFailed()).isFalse();
  }

  @Test
  public void loadDeviceData_withHostName_addsLabHostNameFilter() throws Exception {
    assertThat(deviceDataLoader.loadDeviceData(DEVICE_ID, HOST_NAME, UNIVERSE).get()).isNotNull();

    ArgumentCaptor<GetLabInfoRequest> captor = ArgumentCaptor.forClass(GetLabInfoRequest.class);
    verify(labInfoProvider).getLabInfoAsync(captor.capture(), eq(UNIVERSE));
    assertThat(
            captor
                .getValue()
                .getLabQuery()
                .getFilter()
                .getLabFilter()
                .getLabMatchCondition(0)
                .getLabHostNameMatchCondition()
                .getCondition()
                .getInclude()
                .getExpectedList())
        .containsExactly(HOST_NAME);
  }

  @Test
  public void loadDeviceData_noHostName_omitsLabFilter() throws Exception {
    assertThat(deviceDataLoader.loadDeviceData(DEVICE_ID, UNIVERSE).get()).isNotNull();

    ArgumentCaptor<GetLabInfoRequest> captor = ArgumentCaptor.forClass(GetLabInfoRequest.class);
    verify(labInfoProvider).getLabInfoAsync(captor.capture(), eq(UNIVERSE));
    assertThat(captor.getValue().getLabQuery().getFilter().hasLabFilter()).isFalse();
  }

  @Test
  public void loadDeviceData_notSupported_labConfigUnavailable() throws Exception {
    when(configurationProvider.getLabConfig(HOST_NAME, UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.unavailable()));

    DeviceData deviceData = deviceDataLoader.loadDeviceData(DEVICE_ID, UNIVERSE).get();

    assertThat(deviceData.managementMode()).isEqualTo(ManagementMode.NOT_SUPPORTED);
    assertThat(deviceData.isConfigSupported()).isFalse();
    assertThat(deviceData.configLoadFailed()).isTrue();
  }

  @Test
  public void loadDeviceData_labConfigMissingButServiceAvailable_resolvesToPerDevice()
      throws Exception {
    when(configurationProvider.getLabConfig(HOST_NAME, UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));

    DeviceData deviceData = deviceDataLoader.loadDeviceData(DEVICE_ID, UNIVERSE).get();

    assertThat(deviceData.managementMode()).isEqualTo(ManagementMode.PER_DEVICE);
    assertThat(deviceData.isConfigSupported()).isTrue();
    assertThat(deviceData.configLoadFailed()).isFalse();
  }

  @Test
  public void loadDeviceData_hostManaged_success() throws Exception {
    LabConfig labConfig =
        LabConfig.newBuilder()
            .setHostProperties(
                HostProperties.newBuilder()
                    .addHostProperty(
                        HostProperty.newBuilder().setKey("device_config_mode").setValue("host")))
            .setDefaultDeviceConfig(BasicDeviceConfig.newBuilder().addOwner("host_owner"))
            .build();
    when(configurationProvider.getLabConfig(HOST_NAME, UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfig))));

    DeviceData deviceData = deviceDataLoader.loadDeviceData(DEVICE_ID, UNIVERSE).get();

    assertThat(deviceData.managementMode()).isEqualTo(ManagementMode.HOST_MANAGED);
    assertThat(deviceData.effectiveDeviceConfig().getBasicConfig().getOwner(0))
        .isEqualTo("host_owner");
    assertThat(deviceData.isHostManaged()).isTrue();
    assertThat(deviceData.configLoadFailed()).isFalse();
  }

  @Test
  public void loadDeviceData_hostManaged_ignoresDeviceConfigFetchFailure() throws Exception {
    LabConfig labConfig =
        LabConfig.newBuilder()
            .setHostProperties(
                HostProperties.newBuilder()
                    .addHostProperty(
                        HostProperty.newBuilder().setKey("device_config_mode").setValue("host")))
            .setDefaultDeviceConfig(BasicDeviceConfig.newBuilder().addOwner("host_owner"))
            .build();
    when(configurationProvider.getLabConfig(HOST_NAME, UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfig))));
    when(configurationProvider.getDeviceConfig(DEVICE_ID, UNIVERSE))
        .thenReturn(immediateFailedFuture(new RuntimeException("Config service error")));

    DeviceData deviceData = deviceDataLoader.loadDeviceData(DEVICE_ID, UNIVERSE).get();

    assertThat(deviceData.managementMode()).isEqualTo(ManagementMode.HOST_MANAGED);
    assertThat(deviceData.configLoadFailed()).isFalse();
    assertThat(deviceData.effectiveDeviceConfig().getBasicConfig().getOwnerList())
        .containsExactly("host_owner");
  }

  @Test
  public void loadDeviceData_deviceConfigFetchFailure_returnsDefault() throws Exception {
    when(configurationProvider.getDeviceConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(immediateFailedFuture(new RuntimeException("Config service error")));

    DeviceData deviceData = deviceDataLoader.loadDeviceData(DEVICE_ID, UNIVERSE).get();

    assertThat(deviceData.managementMode()).isEqualTo(ManagementMode.PER_DEVICE);
    assertThat(deviceData.effectiveDeviceConfig()).isEqualTo(DeviceConfig.getDefaultInstance());
    assertThat(deviceData.configLoadFailed()).isTrue();
  }

  @Test
  public void loadDeviceData_labConfigFetchFailure_returnsNotSupported() throws Exception {
    when(configurationProvider.getLabConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(immediateFailedFuture(new RuntimeException("Config service error")));

    DeviceData deviceData = deviceDataLoader.loadDeviceData(DEVICE_ID, UNIVERSE).get();

    assertThat(deviceData.managementMode()).isEqualTo(ManagementMode.NOT_SUPPORTED);
    assertThat(deviceData.isConfigSupported()).isFalse();
    assertThat(deviceData.configLoadFailed()).isTrue();
  }

  @Test
  public void loadDeviceData_deviceInfoNotFound_throwsException() throws Exception {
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
                                            .setDeviceList(DeviceList.getDefaultInstance()))))
                    .build()));

    ListenableFuture<DeviceData> future = deviceDataLoader.loadDeviceData(DEVICE_ID, UNIVERSE);

    ExecutionException exception =
        Assert.assertThrows(ExecutionException.class, () -> future.get());
    assertThat(exception).hasCauseThat().isInstanceOf(RuntimeException.class);
    assertThat(exception).hasCauseThat().hasMessageThat().contains("Device not found");
  }
}
