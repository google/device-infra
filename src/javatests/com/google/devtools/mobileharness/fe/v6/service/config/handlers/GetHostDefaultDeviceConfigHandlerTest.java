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
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.OverSshDevice;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapability;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostDefaultDeviceConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostDefaultDeviceConfigResponse;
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
public final class GetHostDefaultDeviceConfigHandlerTest {

  private static final UniverseScope SELF_UNIVERSE = new UniverseScope.SelfUniverse();
  private static final GetHostDefaultDeviceConfigRequest HOST_REQUEST =
      GetHostDefaultDeviceConfigRequest.newBuilder().setHostName("host").build();

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Bind @Mock private ConfigurationProvider configurationProvider;
  @Mock private ConfigServiceCapability configServiceCapability;
  @Bind @Mock private ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  @Bind @Mock private IamPermissionChecker iamPermissionChecker;
  @Bind @Mock private Environment environment;
  @Bind private ListeningExecutorService executorService = newDirectExecutorService();

  @Inject private GetHostDefaultDeviceConfigHandler getHostDefaultDeviceConfigHandler;

  @Before
  public void setUp() {
    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
    when(configServiceCapabilityFactory.create(any(UniverseScope.class)))
        .thenReturn(configServiceCapability);
    when(environment.isGoogleInternal()).thenReturn(true);
  }

  @Test
  public void getHostDefaultDeviceConfig_empty() throws Exception {
    when(configurationProvider.getLabConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));

    GetHostDefaultDeviceConfigRequest request =
        GetHostDefaultDeviceConfigRequest.newBuilder().setHostName("host").build();
    assertThat(
            getHostDefaultDeviceConfigHandler
                .getHostDefaultDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
                .get())
        .isEqualTo(GetHostDefaultDeviceConfigResponse.getDefaultInstance());
  }

  @Test
  public void getHostDefaultDeviceConfig_unsupportedUniverse_throwsException() throws Exception {
    doThrow(new UnsupportedOperationException("Unsupported"))
        .when(configServiceCapability)
        .checkConfigServiceAvailability();

    GetHostDefaultDeviceConfigRequest request =
        GetHostDefaultDeviceConfigRequest.newBuilder()
            .setHostName("host")
            .setUniverse("unsupported")
            .build();

    assertThrows(
        ExecutionException.class,
        () ->
            getHostDefaultDeviceConfigHandler
                .getHostDefaultDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
                .get());
  }

  @Test
  public void getHostDefaultDeviceConfig_success() throws Exception {
    LabConfig labConfig =
        LabConfig.newBuilder()
            .setHostName("host")
            .setDefaultDeviceConfig(BasicDeviceConfig.newBuilder().addOwner("owner").build())
            .build();
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfig))));

    GetHostDefaultDeviceConfigRequest request =
        GetHostDefaultDeviceConfigRequest.newBuilder()
            .setHostName("host")
            .setUniverse("universe")
            .build();

    GetHostDefaultDeviceConfigResponse response =
        getHostDefaultDeviceConfigHandler
            .getHostDefaultDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getDeviceConfig().getPermissions().getOwnersList())
        .containsExactly("owner");
  }

  @Test
  public void getHostDefaultDeviceConfig_success_noDefault() throws Exception {
    LabConfig labConfig = LabConfig.newBuilder().setHostName("host").build();
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfig))));

    GetHostDefaultDeviceConfigRequest request =
        GetHostDefaultDeviceConfigRequest.newBuilder()
            .setHostName("host")
            .setUniverse("universe")
            .build();

    GetHostDefaultDeviceConfigResponse response =
        getHostDefaultDeviceConfigHandler
            .getHostDefaultDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getDeviceConfig()).isEqualTo(DeviceConfig.getDefaultInstance());
  }

  @Test
  public void getHostDefaultDeviceConfig_editor_includesPsk() throws Exception {
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(ConfigResult.available(Optional.of(labConfigWithDefaultWifi()))));
    when(iamPermissionChecker.canConfigHost("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(true));

    GetHostDefaultDeviceConfigResponse response =
        getHostDefaultDeviceConfigHandler
            .getHostDefaultDeviceConfig(HOST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEqualTo("host-psk");
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
  }

  @Test
  public void getHostDefaultDeviceConfig_nonEditor_omitsPskAndKeepsHasPsk() throws Exception {
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(ConfigResult.available(Optional.of(labConfigWithDefaultWifi()))));
    when(iamPermissionChecker.canConfigHost("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(false));

    GetHostDefaultDeviceConfigResponse response =
        getHostDefaultDeviceConfigHandler
            .getHostDefaultDeviceConfig(HOST_REQUEST, SELF_UNIVERSE, Optional.of("bob"))
            .get();

    assertThat(response.getDeviceConfig().getWifi().getSsid()).isEqualTo("host-wifi");
    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
  }

  @Test
  public void getHostDefaultDeviceConfig_emptyUsername_omitsPskWithoutCheckingPermission()
      throws Exception {
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(ConfigResult.available(Optional.of(labConfigWithDefaultWifi()))));

    GetHostDefaultDeviceConfigResponse response =
        getHostDefaultDeviceConfigHandler
            .getHostDefaultDeviceConfig(HOST_REQUEST, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
    verifyNoInteractions(iamPermissionChecker);
  }

  @Test
  public void getHostDefaultDeviceConfig_emptyHostName_omitsPskWithoutCheckingPermission()
      throws Exception {
    when(configurationProvider.getLabConfig("", SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(ConfigResult.available(Optional.of(labConfigWithDefaultWifi()))));

    GetHostDefaultDeviceConfigResponse response =
        getHostDefaultDeviceConfigHandler
            .getHostDefaultDeviceConfig(
                GetHostDefaultDeviceConfigRequest.getDefaultInstance(),
                SELF_UNIVERSE,
                Optional.of("alice"))
            .get();

    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
    verifyNoInteractions(iamPermissionChecker);
  }

  @Test
  public void getHostDefaultDeviceConfig_permissionCheckFails_omitsPsk() throws Exception {
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(ConfigResult.available(Optional.of(labConfigWithDefaultWifi()))));
    when(iamPermissionChecker.canConfigHost("host", SELF_UNIVERSE))
        .thenReturn(immediateFailedFuture(new RuntimeException("rpc failed")));

    GetHostDefaultDeviceConfigResponse response =
        getHostDefaultDeviceConfigHandler
            .getHostDefaultDeviceConfig(HOST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
  }

  @Test
  public void getHostDefaultDeviceConfig_sshOnlyPassword_skipsPermissionCheck() throws Exception {
    LabConfig labConfig =
        LabConfig.newBuilder()
            .setHostName("host")
            .setDefaultDeviceConfig(BasicDeviceConfig.newBuilder().addOwner("owner"))
            .addOverSsh(OverSshDevice.newBuilder().setIpAddress("1.2.3.4").setPassword("ssh-pass"))
            .build();
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfig))));

    GetHostDefaultDeviceConfigResponse response =
        getHostDefaultDeviceConfigHandler
            .getHostDefaultDeviceConfig(HOST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getDeviceConfig().getPermissions().getOwnersList())
        .containsExactly("owner");
    verifyNoInteractions(iamPermissionChecker);
  }

  @Test
  public void getHostDefaultDeviceConfig_nonInternal_includesPskWithoutCheckingPermission()
      throws Exception {
    when(environment.isGoogleInternal()).thenReturn(false);
    when(configurationProvider.getLabConfig("host", SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(ConfigResult.available(Optional.of(labConfigWithDefaultWifi()))));

    GetHostDefaultDeviceConfigResponse response =
        getHostDefaultDeviceConfigHandler
            .getHostDefaultDeviceConfig(HOST_REQUEST, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEqualTo("host-psk");
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
    verifyNoInteractions(iamPermissionChecker);
  }

  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  private static LabConfig labConfigWithDefaultWifi() {
    return LabConfig.newBuilder()
        .setHostName("host")
        .setDefaultDeviceConfig(
            BasicDeviceConfig.newBuilder()
                .setDefaultWifi(WifiConfig.newBuilder().setSsid("host-wifi").setPsk("host-psk")))
        .build();
  }
}
