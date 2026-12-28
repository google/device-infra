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
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.OverSshDevice;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigPusherHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapability;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfigMode;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostConfigUiStatus;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.IamPermissionChecker;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigResult;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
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
public final class GetHostConfigHandlerTest {

  private static final UniverseScope SELF_UNIVERSE = new UniverseScope.SelfUniverse();
  private static final GetHostConfigRequest HOST_REQUEST =
      GetHostConfigRequest.newBuilder().setHostName("host").build();

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Bind @Mock private ConfigurationProvider configurationProvider;
  @Mock private ConfigServiceCapability configServiceCapability;
  @Bind @Mock private ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  @Bind @Mock private ConfigPusherHelper configPusherHelper;
  @Bind @Mock private IamPermissionChecker iamPermissionChecker;
  @Bind @Mock private Environment environment;
  @Bind private ListeningExecutorService executorService = newDirectExecutorService();

  @Inject private GetHostConfigHandler getHostConfigHandler;

  @Before
  public void setUp() {
    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
    when(configPusherHelper.decorateUiStatus(any(), any()))
        .thenAnswer(invocation -> invocation.getArgument(0));
    when(configServiceCapabilityFactory.create(any(UniverseScope.class)))
        .thenReturn(configServiceCapability);
    when(configServiceCapability.calculateHostUiStatus())
        .thenReturn(HostConfigUiStatus.getDefaultInstance());
    when(environment.isGoogleInternal()).thenReturn(true);
  }

  @Test
  public void getHostConfig_empty() throws Exception {
    when(configurationProvider.getLabConfig(any(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));

    GetHostConfigRequest request = GetHostConfigRequest.newBuilder().setHostName("host").build();
    GetHostConfigResponse expectedResponse =
        GetHostConfigResponse.newBuilder()
            .setUiStatus(HostConfigUiStatus.getDefaultInstance())
            .build();
    assertThat(getHostConfigHandler.getHostConfig(request, SELF_UNIVERSE, Optional.empty()).get())
        .isEqualTo(expectedResponse);
  }

  @Test
  public void getHostConfig_unavailable() throws Exception {
    when(configurationProvider.getLabConfig(any(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.unavailable()));

    GetHostConfigRequest request = GetHostConfigRequest.newBuilder().setHostName("host").build();
    GetHostConfigResponse expectedResponse =
        GetHostConfigResponse.newBuilder()
            .setUiStatus(HostConfigUiStatus.getDefaultInstance())
            .build();
    assertThat(getHostConfigHandler.getHostConfig(request, SELF_UNIVERSE, Optional.empty()).get())
        .isEqualTo(expectedResponse);
  }

  @Test
  public void getHostConfig_unsupportedUniverse_throwsException() throws Exception {
    doThrow(new UnsupportedOperationException("Unsupported"))
        .when(configServiceCapability)
        .checkConfigServiceAvailability();

    GetHostConfigRequest request =
        GetHostConfigRequest.newBuilder().setHostName("host").setUniverse("unsupported").build();

    ListenableFuture<GetHostConfigResponse> listenableFuture =
        getHostConfigHandler.getHostConfig(request, SELF_UNIVERSE, Optional.empty());
    assertThrows(ExecutionException.class, () -> listenableFuture.get());
  }

  @Test
  public void getHostConfig_success() throws Exception {
    LabConfig labConfig = LabConfig.newBuilder().setHostName("host").build();
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfig))));

    GetHostConfigRequest request =
        GetHostConfigRequest.newBuilder().setHostName("host").setUniverse("universe").build();

    GetHostConfigResponse response =
        getHostConfigHandler.getHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getHostConfig().getDeviceConfigMode())
        .isEqualTo(DeviceConfigMode.PER_DEVICE);
    assertThat(response.getUiStatus()).isEqualTo(HostConfigUiStatus.getDefaultInstance());
  }

  @Test
  public void getHostConfig_editor_includesWifiAndSshPasswords() throws Exception {
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfigWithPasswords()))));
    when(iamPermissionChecker.canConfigHost("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(true));

    GetHostConfigResponse response =
        getHostConfigHandler.getHostConfig(HOST_REQUEST, SELF_UNIVERSE, Optional.of("alice")).get();

    assertThat(response.getHostConfig().getDeviceConfig().getWifi().getPsk()).isEqualTo("host-psk");
    assertThat(response.getHostConfig().getDeviceConfig().getWifi().getHasPsk()).isTrue();
    assertThat(response.getHostConfig().getDeviceDiscovery().getOverSshDevices(0).getPassword())
        .isEqualTo("ssh-pass");
    assertThat(response.getHostConfig().getDeviceDiscovery().getOverSshDevices(0).getHasPassword())
        .isTrue();
  }

  @Test
  public void getHostConfig_nonEditor_omitsWifiAndSshPasswordsAndKeepsFlags() throws Exception {
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfigWithPasswords()))));
    when(iamPermissionChecker.canConfigHost("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(false));

    GetHostConfigResponse response =
        getHostConfigHandler.getHostConfig(HOST_REQUEST, SELF_UNIVERSE, Optional.of("bob")).get();

    assertThat(response.getHostConfig().getDeviceConfig().getWifi().getSsid())
        .isEqualTo("host-wifi");
    assertThat(response.getHostConfig().getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(response.getHostConfig().getDeviceConfig().getWifi().getHasPsk()).isTrue();
    assertThat(response.getHostConfig().getDeviceDiscovery().getOverSshDevices(0).getPassword())
        .isEmpty();
    assertThat(response.getHostConfig().getDeviceDiscovery().getOverSshDevices(0).getHasPassword())
        .isTrue();
  }

  @Test
  public void getHostConfig_sshOnlyPassword_omitsForNonEditor() throws Exception {
    LabConfig labConfig =
        LabConfig.newBuilder()
            .setHostName("host")
            .addOverSsh(OverSshDevice.newBuilder().setIpAddress("1.2.3.4").setPassword("ssh-pass"))
            .build();
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfig))));
    when(iamPermissionChecker.canConfigHost("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(false));

    GetHostConfigResponse response =
        getHostConfigHandler.getHostConfig(HOST_REQUEST, SELF_UNIVERSE, Optional.of("bob")).get();

    assertThat(response.getHostConfig().getDeviceDiscovery().getOverSshDevices(0).getPassword())
        .isEmpty();
    assertThat(response.getHostConfig().getDeviceDiscovery().getOverSshDevices(0).getHasPassword())
        .isTrue();
  }

  @Test
  public void getHostConfig_emptyUsername_omitsPasswordsWithoutCheckingPermission()
      throws Exception {
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfigWithPasswords()))));

    GetHostConfigResponse response =
        getHostConfigHandler.getHostConfig(HOST_REQUEST, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getHostConfig().getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(response.getHostConfig().getDeviceDiscovery().getOverSshDevices(0).getPassword())
        .isEmpty();
    verifyNoInteractions(iamPermissionChecker);
  }

  @Test
  public void getHostConfig_emptyHostName_omitsPasswordsWithoutCheckingPermission()
      throws Exception {
    when(configurationProvider.getLabConfig("", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfigWithPasswords()))));

    GetHostConfigResponse response =
        getHostConfigHandler
            .getHostConfig(
                GetHostConfigRequest.getDefaultInstance(), SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getHostConfig().getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(response.getHostConfig().getDeviceDiscovery().getOverSshDevices(0).getPassword())
        .isEmpty();
    verifyNoInteractions(iamPermissionChecker);
  }

  @Test
  public void getHostConfig_permissionCheckFails_omitsPasswords() throws Exception {
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfigWithPasswords()))));
    when(iamPermissionChecker.canConfigHost("host", SELF_UNIVERSE))
        .thenReturn(immediateFailedFuture(new RuntimeException("rpc failed")));

    GetHostConfigResponse response =
        getHostConfigHandler.getHostConfig(HOST_REQUEST, SELF_UNIVERSE, Optional.of("alice")).get();

    assertThat(response.getHostConfig().getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(response.getHostConfig().getDeviceConfig().getWifi().getHasPsk()).isTrue();
    assertThat(response.getHostConfig().getDeviceDiscovery().getOverSshDevices(0).getPassword())
        .isEmpty();
    assertThat(response.getHostConfig().getDeviceDiscovery().getOverSshDevices(0).getHasPassword())
        .isTrue();
  }

  @Test
  public void getHostConfig_noStoredPassword_skipsPermissionCheck() throws Exception {
    LabConfig labConfig =
        LabConfig.newBuilder()
            .setHostName("host")
            .addOverSsh(OverSshDevice.newBuilder().setIpAddress("1.2.3.4").setUsername("user"))
            .build();
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfig))));

    GetHostConfigResponse response =
        getHostConfigHandler.getHostConfig(HOST_REQUEST, SELF_UNIVERSE, Optional.of("alice")).get();

    assertThat(response.getHostConfig().getDeviceDiscovery().getOverSshDevices(0).getHasPassword())
        .isFalse();
    verifyNoInteractions(iamPermissionChecker);
  }

  @Test
  public void getHostConfig_nonInternal_includesPasswordsWithoutCheckingPermission()
      throws Exception {
    when(environment.isGoogleInternal()).thenReturn(false);
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfigWithPasswords()))));

    GetHostConfigResponse response =
        getHostConfigHandler.getHostConfig(HOST_REQUEST, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getHostConfig().getDeviceConfig().getWifi().getPsk()).isEqualTo("host-psk");
    assertThat(response.getHostConfig().getDeviceDiscovery().getOverSshDevices(0).getPassword())
        .isEqualTo("ssh-pass");
    verifyNoInteractions(iamPermissionChecker);
  }

  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  private static LabConfig labConfigWithPasswords() {
    return LabConfig.newBuilder()
        .setHostName("host")
        .setDefaultDeviceConfig(
            BasicDeviceConfig.newBuilder()
                .setDefaultWifi(WifiConfig.newBuilder().setSsid("host-wifi").setPsk("host-psk")))
        .addOverSsh(OverSshDevice.newBuilder().setIpAddress("1.2.3.4").setPassword("ssh-pass"))
        .build();
  }
}
