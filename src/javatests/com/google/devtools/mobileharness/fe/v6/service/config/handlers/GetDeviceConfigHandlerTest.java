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

package com.google.devtools.mobileharness.fe.v6.service.config.handlers;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig;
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
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfigUiStatus;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.IamPermissionChecker;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigResult;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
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

@RunWith(JUnit4.class)
public final class GetDeviceConfigHandlerTest {
  private static final UniverseScope SELF_UNIVERSE = new UniverseScope.SelfUniverse();
  private static final GetDeviceConfigRequest TEST_REQUEST =
      GetDeviceConfigRequest.newBuilder().setId("test").build();

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  @Bind @Mock private LabInfoProvider labInfoProvider;
  @Bind @Mock private ConfigurationProvider configurationProvider;
  @Mock private ConfigServiceCapability configServiceCapability;
  @Bind @Mock private ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  @Bind @Mock private IamPermissionChecker iamPermissionChecker;
  @Bind @Mock private Environment environment;
  @Bind private ListeningExecutorService executorService = newDirectExecutorService();
  @Inject private GetDeviceConfigHandler getDeviceConfigHandler;

  @Before
  public void setUp() {
    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
    when(configServiceCapabilityFactory.create(any(UniverseScope.class)))
        .thenReturn(configServiceCapability);
    when(configServiceCapability.calculateDeviceUiStatus())
        .thenReturn(DeviceConfigUiStatus.getDefaultInstance());
    when(environment.isGoogleInternal()).thenReturn(true);
    when(labInfoProvider.getLabInfoAsync(any(), any(UniverseScope.class)))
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
                                                    .addDeviceInfo(
                                                        DeviceInfo.getDefaultInstance())))))
                    .build()));
    when(configurationProvider.getLabConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));
    when(configurationProvider.getDeviceConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));
  }

  @Test
  public void getDeviceConfig_success() throws Exception {
    GetDeviceConfigRequest request = GetDeviceConfigRequest.newBuilder().setId("test").build();
    GetDeviceConfigResponse response =
        getDeviceConfigHandler.getDeviceConfig(request, SELF_UNIVERSE, Optional.empty()).get();
    assertThat(response.getIsHostManaged()).isFalse();
  }

  @Test
  public void getDeviceConfig_unsupportedUniverse_throwsException() throws Exception {
    doThrow(new UnsupportedOperationException("Unsupported"))
        .when(configServiceCapability)
        .checkConfigServiceAvailability();
    GetDeviceConfigRequest request =
        GetDeviceConfigRequest.newBuilder().setId("test").setUniverse("unsupported").build();
    assertThrows(
        ExecutionException.class,
        () ->
            getDeviceConfigHandler.getDeviceConfig(request, SELF_UNIVERSE, Optional.empty()).get());
  }

  @Test
  public void getDeviceConfig_editor_includesPsk() throws Exception {
    DeviceConfig stored = deviceConfigWithWifi("lab-wifi", "lab-psk");
    stubStoredDeviceConfig(stored);
    when(iamPermissionChecker.canConfigDevice("test", stored, SELF_UNIVERSE))
        .thenReturn(immediateFuture(true));

    GetDeviceConfigResponse response =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getDeviceConfig().getWifi().getSsid()).isEqualTo("lab-wifi");
    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEqualTo("lab-psk");
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
  }

  @Test
  public void getDeviceConfig_nonEditor_omitsPskAndKeepsHasPsk() throws Exception {
    DeviceConfig stored = deviceConfigWithWifi("lab-wifi", "lab-psk");
    stubStoredDeviceConfig(stored);
    when(iamPermissionChecker.canConfigDevice("test", stored, SELF_UNIVERSE))
        .thenReturn(immediateFuture(false));

    GetDeviceConfigResponse response =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("bob"))
            .get();

    assertThat(response.getDeviceConfig().getWifi().getSsid()).isEqualTo("lab-wifi");
    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
  }

  @Test
  public void getDeviceConfig_emptyUsername_omitsPskWithoutCheckingPermission() throws Exception {
    stubStoredDeviceConfig(deviceConfigWithWifi("lab-wifi", "lab-psk"));

    GetDeviceConfigResponse response =
        getDeviceConfigHandler.getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
    verifyNoInteractions(iamPermissionChecker);
  }

  @Test
  public void getDeviceConfig_permissionCheckFails_omitsPsk() throws Exception {
    DeviceConfig stored = deviceConfigWithWifi("lab-wifi", "lab-psk");
    stubStoredDeviceConfig(stored);
    when(iamPermissionChecker.canConfigDevice("test", stored, SELF_UNIVERSE))
        .thenReturn(immediateFailedFuture(new RuntimeException("rpc failed")));

    GetDeviceConfigResponse response =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
  }

  @Test
  public void getDeviceConfig_noStoredPassword_skipsPermissionCheck() throws Exception {
    stubStoredDeviceConfig(deviceConfigWithWifi("open-wifi", ""));

    GetDeviceConfigResponse response =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getDeviceConfig().getWifi().getSsid()).isEqualTo("open-wifi");
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isFalse();
    verifyNoInteractions(iamPermissionChecker);
  }

  @Test
  public void getDeviceConfig_nonInternal_includesPskWithoutCheckingPermission() throws Exception {
    when(environment.isGoogleInternal()).thenReturn(false);
    stubStoredDeviceConfig(deviceConfigWithWifi("lab-wifi", "lab-psk"));

    GetDeviceConfigResponse response =
        getDeviceConfigHandler.getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEqualTo("lab-psk");
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
    verifyNoInteractions(iamPermissionChecker);
  }

  @Test
  public void getDeviceConfig_hostManagedEditor_checksHostPermissionAndIncludesPsk()
      throws Exception {
    stubHostManagedWifi("host1");
    when(iamPermissionChecker.canConfigHost("host1", SELF_UNIVERSE))
        .thenReturn(immediateFuture(true));

    GetDeviceConfigResponse response =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getIsHostManaged()).isTrue();
    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEqualTo("host-psk");
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
  }

  @Test
  public void getDeviceConfig_hostManagedNonEditor_omitsPsk() throws Exception {
    stubHostManagedWifi("host1");
    when(iamPermissionChecker.canConfigHost("host1", SELF_UNIVERSE))
        .thenReturn(immediateFuture(false));

    GetDeviceConfigResponse response =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("bob"))
            .get();

    assertThat(response.getIsHostManaged()).isTrue();
    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
  }

  @Test
  public void getDeviceConfig_hostManagedEmptyHostName_omitsPskWithoutCheckingPermission()
      throws Exception {
    stubHostManagedWifi("");

    GetDeviceConfigResponse response =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getIsHostManaged()).isTrue();
    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
    verifyNoInteractions(iamPermissionChecker);
  }

  private void stubStoredDeviceConfig(DeviceConfig stored) {
    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(true);
    when(configurationProvider.getDeviceConfig("test", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(stored))));
  }

  private static DeviceConfig deviceConfigWithWifi(String ssid, String psk) {
    return DeviceConfig.newBuilder()
        .setUuid("test")
        .setBasicConfig(basicConfigWithWifi(ssid, psk))
        .build();
  }

  private void stubHostManagedWifi(String hostName) {
    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(true);
    DeviceInfo deviceInfo =
        DeviceInfo.newBuilder()
            .setDeviceLocator(
                DeviceLocator.newBuilder()
                    .setId("test")
                    .setLabLocator(LabLocator.newBuilder().setHostName(hostName)))
            .build();
    when(labInfoProvider.getLabInfoAsync(any(), any(UniverseScope.class)))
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
    LabConfig labConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setHostProperties(
                HostProperties.newBuilder()
                    .addHostProperty(
                        HostProperty.newBuilder().setKey("device_config_mode").setValue("host")))
            .setDefaultDeviceConfig(basicConfigWithWifi("host-wifi", "host-psk"))
            .build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfig))));
  }

  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  private static BasicDeviceConfig basicConfigWithWifi(String ssid, String psk) {
    return BasicDeviceConfig.newBuilder()
        .setDefaultWifi(WifiConfig.newBuilder().setSsid(ssid).setPsk(psk))
        .build();
  }
}
