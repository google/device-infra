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
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceFeature;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperties;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperty;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabLocator;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceList;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.GroupedDevices;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult.DeviceView;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigPusherHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapability;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.config.util.FakeBatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigBlockedReason;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigEditAccess;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigPusherScope;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfigOrigin;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfigUiStatus;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostWifiSummary;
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
  @Bind @Mock private ConfigPusherHelper configPusherHelper;

  @Bind
  private final BatchDeviceConfigPolicy batchDeviceConfigPolicy = new FakeBatchDeviceConfigPolicy();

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
    when(configPusherHelper.getConfigPusherScope(any()))
        .thenReturn(ConfigPusherScope.CONFIG_PUSHER_SCOPE_NONE);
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
  public void getDeviceConfig_noStoredPassword_checksDevicePermissionForEditAccess()
      throws Exception {
    DeviceConfig stored = deviceConfigWithWifi("open-wifi", "");
    stubStoredDeviceConfig(stored);
    when(iamPermissionChecker.canConfigDevice("test", stored, SELF_UNIVERSE))
        .thenReturn(immediateFuture(true));

    GetDeviceConfigResponse response =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getDeviceConfig().getWifi().getSsid()).isEqualTo("open-wifi");
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isFalse();
    assertThat(response.getEditAccess().getEditable()).isTrue();
    verify(iamPermissionChecker, never()).canConfigHost(anyString(), any(), any());
  }

  @Test
  public void getDeviceConfig_nonInternal_includesPskWithoutCheckingPermission() throws Exception {
    when(environment.isGoogleInternal()).thenReturn(false);
    stubStoredDeviceConfig(deviceConfigWithWifi("lab-wifi", "lab-psk"));

    GetDeviceConfigResponse response =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEqualTo("lab-psk");
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
    assertThat(response.hasEditAccess()).isFalse();
    assertThat(response.getOrigin()).isEqualTo(DeviceConfigOrigin.DEVICE_CONFIG_ORIGIN_UNSPECIFIED);
    assertThat(response.getCuratedDimensionsList()).isEmpty();
    assertThat(response.getUserName()).isEmpty();
    verifyNoInteractions(iamPermissionChecker);
  }

  @Test
  public void getDeviceConfig_hostManagedEditor_checksHostPermissionAndIncludesPsk()
      throws Exception {
    LabConfig labConfig = hostManagedWifiLabConfig("host1");
    stubHostManagedWifi(labConfig);
    when(iamPermissionChecker.canConfigHost("host1", Optional.of(labConfig), SELF_UNIVERSE))
        .thenReturn(immediateFuture(true));

    GetDeviceConfigResponse response =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getIsHostManaged()).isTrue();
    assertThat(response.getOrigin()).isEqualTo(DeviceConfigOrigin.DEVICE_CONFIG_ORIGIN_HOST_SHARED);
    assertThat(response.getEditAccess())
        .isEqualTo(
            ConfigEditAccess.newBuilder()
                .setEditable(false)
                .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_HOST_SHARED_CONFIG)
                .setManagingHostName("host1")
                .build());
    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEqualTo("host-psk");
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
    assertThat(response.getHostDefaultWifi().getPsk()).isEqualTo("host-psk");
  }

  @Test
  public void getDeviceConfig_hostManagedNonEditor_omitsPsk() throws Exception {
    LabConfig labConfig = hostManagedWifiLabConfig("host1");
    stubHostManagedWifi(labConfig);
    when(iamPermissionChecker.canConfigHost("host1", Optional.of(labConfig), SELF_UNIVERSE))
        .thenReturn(immediateFuture(false));

    GetDeviceConfigResponse response =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("bob"))
            .get();

    assertThat(response.getIsHostManaged()).isTrue();
    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
    assertThat(response.getHostDefaultWifi().getPsk()).isEmpty();
    assertThat(response.getHostDefaultWifi().getHasPsk()).isTrue();
  }

  @Test
  public void getDeviceConfig_hostManagedEmptyHostName_omitsPskWithoutCheckingPermission()
      throws Exception {
    stubHostManagedWifi(hostManagedWifiLabConfig(""));

    GetDeviceConfigResponse response =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getIsHostManaged()).isTrue();
    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(response.getDeviceConfig().getWifi().getHasPsk()).isTrue();
    verifyNoInteractions(iamPermissionChecker);
  }

  @Test
  public void getDeviceConfig_followsHostDefault_gatesPskOnHostPermissionAndSetsVolatileFlag()
      throws Exception {
    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(true);
    stubDeviceInfo("host1", /* uuidVolatile= */ true);
    LabConfig labConfig =
        LabConfig.newBuilder()
            .setHostName("host1")
            .setDefaultDeviceConfig(
                basicConfigWithWifi("host-wifi", "host-psk").toBuilder().addOwner("team-a"))
            .build();
    when(configurationProvider.getLabConfig("host1", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfig))));
    when(iamPermissionChecker.canConfigDevice(
            "test", DeviceConfig.getDefaultInstance(), SELF_UNIVERSE))
        .thenReturn(immediateFuture(true));
    when(iamPermissionChecker.canConfigHost("host1", Optional.of(labConfig), SELF_UNIVERSE))
        .thenReturn(immediateFuture(false));

    GetDeviceConfigResponse nonAdmin =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(nonAdmin.getOrigin())
        .isEqualTo(DeviceConfigOrigin.DEVICE_CONFIG_ORIGIN_FOLLOWS_HOST_DEFAULT);
    assertThat(nonAdmin.getHasHostDefaultConfig()).isTrue();
    assertThat(nonAdmin.getHasVolatileId()).isTrue();
    assertThat(nonAdmin.getEditAccess().getEditable()).isTrue();
    assertThat(nonAdmin.getDeviceConfig().getPermissions().getOwnersList())
        .containsExactly("team-a");
    assertThat(nonAdmin.getDeviceConfig().getWifi().getSsid()).isEqualTo("host-wifi");
    assertThat(nonAdmin.getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(nonAdmin.getDeviceConfig().getWifi().getHasPsk()).isTrue();
    assertThat(nonAdmin.getHostDefaultWifi())
        .isEqualTo(
            HostWifiSummary.newBuilder()
                .setSsid("host-wifi")
                .setHasPsk(true)
                .setOverridesDevice(false)
                .build());
    assertThat(nonAdmin.getUserName()).isEqualTo("alice");

    when(iamPermissionChecker.canConfigHost("host1", Optional.of(labConfig), SELF_UNIVERSE))
        .thenReturn(immediateFuture(true));
    GetDeviceConfigResponse admin =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();
    assertThat(admin.getDeviceConfig().getWifi().getPsk()).isEqualTo("host-psk");
    assertThat(admin.getHostDefaultWifi().getPsk()).isEqualTo("host-psk");
  }

  @Test
  public void getDeviceConfig_storedWithOverridingHostWifiAndMetadata_populates1pFields()
      throws Exception {
    stubDeviceInfo("host1", /* uuidVolatile= */ false);
    DeviceConfig stored =
        DeviceConfig.newBuilder()
            .setUuid("test")
            .setBasicConfig(
                basicConfigWithWifi("dev-wifi", "dev-psk").toBuilder()
                    .addOwner("zoe")
                    .addOwner("mobileharness-device-default-owner")
                    .addOwner("bob"))
            .build();
    stubStoredDeviceConfig(stored);
    LabConfig labConfig =
        LabConfig.newBuilder()
            .setHostName("host1")
            .setWifiConfig(
                WifiConfig.newBuilder().setSsid("override-wifi").setPsk("ov-psk").setScanSsid(true))
            .setDefaultDeviceConfig(basicConfigWithWifi("default-wifi", "def-psk"))
            .build();
    when(configurationProvider.getLabConfig("host1", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfig))));
    when(configPusherHelper.getConfigPusherScope(labConfig))
        .thenReturn(ConfigPusherScope.CONFIG_PUSHER_SCOPE_DEFAULT);
    when(configPusherHelper.getConfigSourceUrl("host1")).thenReturn("https://example.com/host1");
    when(configPusherHelper.getGeneratedSourcePath(stored)).thenReturn("//example/pool.gcl");
    when(iamPermissionChecker.canConfigDevice("test", stored, SELF_UNIVERSE))
        .thenReturn(immediateFuture(false));
    when(iamPermissionChecker.canConfigHost("host1", Optional.of(labConfig), SELF_UNIVERSE))
        .thenReturn(immediateFuture(true));

    GetDeviceConfigResponse response =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getOrigin()).isEqualTo(DeviceConfigOrigin.DEVICE_CONFIG_ORIGIN_STORED);
    assertThat(response.getEditAccess())
        .isEqualTo(
            ConfigEditAccess.newBuilder()
                .setEditable(false)
                .setReason(ConfigBlockedReason.CONFIG_BLOCKED_REASON_NO_PERMISSION)
                .addContacts("bob")
                .addContacts("zoe")
                .build());
    assertThat(response.getDeviceConfig().getWifi().getPsk()).isEmpty();
    assertThat(response.getHostDefaultWifi())
        .isEqualTo(
            HostWifiSummary.newBuilder()
                .setSsid("override-wifi")
                .setScanSsid(true)
                .setHasPsk(true)
                .setPsk("ov-psk")
                .setOverridesDevice(true)
                .build());
    assertThat(response.getHostConfigPusherScope())
        .isEqualTo(ConfigPusherScope.CONFIG_PUSHER_SCOPE_DEFAULT);
    assertThat(response.getHostConfigSourceUrl()).isEqualTo("https://example.com/host1");
    assertThat(response.getGeneratedSourcePath()).isEqualTo("//example/pool.gcl");
    assertThat(response.getCuratedDimensionsList())
        .isEqualTo(batchDeviceConfigPolicy.getCuratedDimensions());
    assertThat(response.getBlockedDimensionNamesList())
        .isEqualTo(batchDeviceConfigPolicy.getSortedBlockedDimensionNames());
  }

  @Test
  public void getDeviceConfig_notStoredAndUnsupportedIdAndUnavailable_setsOriginAndEditAccess()
      throws Exception {
    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(true);
    when(iamPermissionChecker.canConfigDevice(
            "test", DeviceConfig.getDefaultInstance(), SELF_UNIVERSE))
        .thenReturn(immediateFuture(true));
    GetDeviceConfigResponse notStored =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();
    assertThat(notStored.getOrigin()).isEqualTo(DeviceConfigOrigin.DEVICE_CONFIG_ORIGIN_NOT_STORED);
    assertThat(notStored.getHasHostDefaultConfig()).isFalse();
    assertThat(notStored.getHostConfigPusherScope())
        .isEqualTo(ConfigPusherScope.CONFIG_PUSHER_SCOPE_NONE);
    assertThat(notStored.getEditAccess().getEditable()).isTrue();

    GetDeviceConfigResponse badId =
        getDeviceConfigHandler
            .getDeviceConfig(
                GetDeviceConfigRequest.newBuilder().setId("bad id").build(),
                SELF_UNIVERSE,
                Optional.of("alice"))
            .get();
    assertThat(badId.getEditAccess().getReason())
        .isEqualTo(ConfigBlockedReason.CONFIG_BLOCKED_REASON_UNSUPPORTED_DEVICE_ID);

    when(configurationProvider.getLabConfig("", SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.unavailable()));
    GetDeviceConfigResponse unavailable =
        getDeviceConfigHandler
            .getDeviceConfig(TEST_REQUEST, SELF_UNIVERSE, Optional.of("alice"))
            .get();
    assertThat(unavailable.getOrigin())
        .isEqualTo(DeviceConfigOrigin.DEVICE_CONFIG_ORIGIN_UNSPECIFIED);
    assertThat(unavailable.getEditAccess().getReason())
        .isEqualTo(ConfigBlockedReason.CONFIG_BLOCKED_REASON_LOAD_FAILED);
    assertThat(unavailable.getHostConfigPusherScope())
        .isEqualTo(ConfigPusherScope.CONFIG_PUSHER_SCOPE_UNSPECIFIED);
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

  private void stubHostManagedWifi(LabConfig labConfig) {
    String hostName = labConfig.getHostName();
    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(true);
    stubDeviceInfo(hostName, /* uuidVolatile= */ false);
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(labConfig))));
  }

  private static LabConfig hostManagedWifiLabConfig(String hostName) {
    return LabConfig.newBuilder()
        .setHostName(hostName)
        .setHostProperties(
            HostProperties.newBuilder()
                .addHostProperty(
                    HostProperty.newBuilder().setKey("device_config_mode").setValue("host")))
        .setDefaultDeviceConfig(basicConfigWithWifi("host-wifi", "host-psk"))
        .build();
  }

  private void stubDeviceInfo(String hostName, boolean uuidVolatile) {
    DeviceInfo.Builder deviceInfo =
        DeviceInfo.newBuilder()
            .setDeviceLocator(
                DeviceLocator.newBuilder()
                    .setId("test")
                    .setLabLocator(LabLocator.newBuilder().setHostName(hostName)));
    if (uuidVolatile) {
      deviceInfo.setDeviceFeature(
          DeviceFeature.newBuilder()
              .setCompositeDimension(
                  DeviceCompositeDimension.newBuilder()
                      .addSupportedDimension(
                          DeviceDimension.newBuilder().setName("uuid_volatile").setValue("true"))));
    }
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
  }

  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  private static BasicDeviceConfig basicConfigWithWifi(String ssid, String psk) {
    return BasicDeviceConfig.newBuilder()
        .setDefaultWifi(WifiConfig.newBuilder().setSsid(ssid).setPsk(psk))
        .build();
  }
}
