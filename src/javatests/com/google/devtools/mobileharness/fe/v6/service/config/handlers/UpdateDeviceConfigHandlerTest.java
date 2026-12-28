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
import static com.google.common.util.concurrent.Futures.immediateVoidFuture;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabLocator;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapability;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.common.PermissionInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig.Dimensions;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfigSection;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.StabilitySettings;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateError;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateOptions;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.WifiConfig;
import com.google.devtools.mobileharness.fe.v6.service.shared.DeviceDataLoader;
import com.google.devtools.mobileharness.fe.v6.service.shared.DeviceDataLoader.DeviceData;
import com.google.devtools.mobileharness.fe.v6.service.shared.DeviceDataLoader.ManagementMode;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.GroupMembershipProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.IamPermissionChecker;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigResult;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import com.google.protobuf.Int32Value;
import io.grpc.Status;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import javax.inject.Inject;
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
public final class UpdateDeviceConfigHandlerTest {

  private static final UniverseScope SELF_UNIVERSE = new UniverseScope.SelfUniverse();

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Bind @Mock private ConfigurationProvider configurationProvider;
  @Bind @Mock private DeviceDataLoader deviceDataLoader;
  @Bind @Mock private GroupMembershipProvider groupMembershipProvider;
  @Bind @Mock private IamPermissionChecker iamPermissionChecker;
  @Mock private ConfigServiceCapability configServiceCapability;
  @Bind @Mock private ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  @Bind @Mock private Environment environment;
  @Bind private ListeningExecutorService executorService = newDirectExecutorService();

  @Inject private UpdateDeviceConfigHandler updateDeviceConfigHandler;

  @Before
  public void setUp() {
    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
    when(configServiceCapabilityFactory.create(any(UniverseScope.class)))
        .thenReturn(configServiceCapability);
    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(true);
    when(environment.isAts()).thenReturn(false);
  }

  @Test
  public void updateDeviceConfig_unsupportedUniverse_returnsError() throws Exception {
    doThrow(new UnsupportedOperationException("Universe not currently supported"))
        .when(configServiceCapability)
        .checkConfigServiceAvailability();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId("test_device")
            .setUniverse("unsupported")
            .build();

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getCode()).isEqualTo(UpdateError.Code.VALIDATION_ERROR);
    assertThat(response.getError().getMessage()).contains("Universe not currently supported");
  }

  @Test
  public void updateDeviceConfig_success() throws Exception {
    String deviceId = "test_device";
    String universe = "google_1p";
    DeviceConfig feConfig =
        DeviceConfig.newBuilder()
            .setWifi(WifiConfig.newBuilder().setSsid("new_ssid").build())
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setSection(DeviceConfigSection.WIFI)
            .build();

    Device.DeviceConfig existingConfig =
        Device.DeviceConfig.newBuilder()
            .setUuid(deviceId)
            .setBasicConfig(
                BasicDeviceConfig.newBuilder().addAllOwner(ImmutableList.of("owner1")).build())
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    existingConfig,
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.of(existingConfig))));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<Device.DeviceConfig> captor = ArgumentCaptor.forClass(Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq(deviceId), captor.capture(), eq(SELF_UNIVERSE));
    Device.DeviceConfig updatedConfig = captor.getValue();
    assertThat(updatedConfig.getBasicConfig().getOwnerList()).containsExactly("owner1");
    assertThat(updatedConfig.getBasicConfig().getDefaultWifi().getSsid()).isEqualTo("new_ssid");
  }

  @Test
  public void updateDeviceConfig_ats_invalidSection_fail() throws Exception {
    when(environment.isAts()).thenReturn(true);
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId("test_device")
            .setUniverse("google_1p")
            .setSection(DeviceConfigSection.PERMISSIONS)
            .build();

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getMessage())
        .contains("Configuration section 'PERMISSIONS' is not supported in the ATS environment.");
  }

  @Test
  public void updateDeviceConfig_ats_allSection_onlyUpdatesAtsSections() throws Exception {
    when(environment.isAts()).thenReturn(true);
    String deviceId = "test_device";
    String universe = "google_1p";
    DeviceConfig feConfig =
        DeviceConfig.newBuilder()
            .setWifi(WifiConfig.newBuilder().setSsid("new_ssid").build())
            .setPermissions(PermissionInfo.newBuilder().addOwners("new_owner").build())
            .setDimensions(
                Dimensions.newBuilder()
                    .addSupported(DeviceDimension.newBuilder().setName("n").setValue("v").build())
                    .build())
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setSection(DeviceConfigSection.ALL)
            .build();

    Device.DeviceConfig existingConfig =
        Device.DeviceConfig.newBuilder()
            .setUuid(deviceId)
            .setBasicConfig(
                BasicDeviceConfig.newBuilder().addAllOwner(ImmutableList.of("owner1")).build())
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    existingConfig,
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.of(existingConfig))));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<Device.DeviceConfig> captor = ArgumentCaptor.forClass(Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq(deviceId), captor.capture(), eq(SELF_UNIVERSE));
    Device.DeviceConfig updatedConfig = captor.getValue();
    // Owners should NOT be updated in ATS when section is ALL
    assertThat(updatedConfig.getBasicConfig().getOwnerList()).containsExactly("owner1");
    // Wifi SHOULD be updated
    assertThat(updatedConfig.getBasicConfig().getDefaultWifi().getSsid()).isEqualTo("new_ssid");
    // Dimensions SHOULD be updated
    assertThat(updatedConfig.getBasicConfig().getCompositeDimension().getSupportedDimensionList())
        .containsExactly(
            com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension.newBuilder()
                .setName("n")
                .setValue("v")
                .build());
  }

  @Test
  public void updateDeviceConfig_hostManagedDevice_returnsError() throws Exception {
    String deviceId = "test_device";
    String universe = "google_1p";
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setUniverse(universe)
            .setSection(DeviceConfigSection.WIFI)
            .build();

    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig
                        .getDefaultInstance(),
                    ManagementMode.HOST_MANAGED,
                    Optional.empty(),
                    Optional.empty())));

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getCode()).isEqualTo(UpdateError.Code.VALIDATION_ERROR);
    assertThat(response.getError().getMessage()).contains("host-managed device");
  }

  @Test
  public void updateDeviceConfig_selfLockout_detected() throws Exception {
    String deviceId = "test_device";
    String universe = "google_1p";
    com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig feConfig =
        com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig.newBuilder()
            .setPermissions(PermissionInfo.newBuilder().addOwners("other_user").build())
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setSection(DeviceConfigSection.PERMISSIONS)
            .build();

    Device.DeviceConfig existingConfig = Device.DeviceConfig.getDefaultInstance();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    existingConfig,
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.of(existingConfig))));
    when(groupMembershipProvider.isMemberOfAny("user1", ImmutableList.of("other_user")))
        .thenReturn(immediateFuture(false));

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("user1"))
            .get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getCode()).isEqualTo(UpdateError.Code.SELF_LOCKOUT_DETECTED);
  }

  @Test
  public void updateDeviceConfig_selfLockout_override_success() throws Exception {
    String deviceId = "test_device";
    String universe = "google_1p";
    com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig feConfig =
        com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig.newBuilder()
            .setPermissions(PermissionInfo.newBuilder().addOwners("other_user").build())
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setSection(DeviceConfigSection.PERMISSIONS)
            .setOptions(UpdateOptions.newBuilder().setOverrideSelfLockout(true).build())
            .build();

    Device.DeviceConfig existingConfig = Device.DeviceConfig.getDefaultInstance();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    existingConfig,
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.of(existingConfig))));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("user1"))
            .get();

    assertThat(response.getSuccess()).isTrue();
  }

  @Test
  public void updateDeviceConfig_stabilitySection_success() throws Exception {
    String deviceId = "test_device";
    String universe = "google_1p";
    com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig feConfig =
        com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig.newBuilder()
            .setSettings(
                StabilitySettings.newBuilder()
                    .setMaxConsecutiveTest(10)
                    .setMaxConsecutiveFail(5)
                    .build())
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setSection(DeviceConfigSection.STABILITY)
            .build();

    Device.DeviceConfig existingConfig = Device.DeviceConfig.getDefaultInstance();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    existingConfig,
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.of(existingConfig))));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<Device.DeviceConfig> captor = ArgumentCaptor.forClass(Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq(deviceId), captor.capture(), eq(SELF_UNIVERSE));
    Device.DeviceConfig updatedConfig = captor.getValue();
    assertThat(updatedConfig.getBasicConfig().getMaxConsecutiveTest()).isEqualTo(Int32Value.of(10));
    assertThat(updatedConfig.getBasicConfig().getMaxConsecutiveFail()).isEqualTo(Int32Value.of(5));
  }

  @Test
  public void updateDeviceConfig_stabilitySection_unsetFieldsClearExistingLimits()
      throws Exception {
    String deviceId = "test_device";
    String universe = "google_1p";
    DeviceConfig feConfig =
        DeviceConfig.newBuilder().setSettings(StabilitySettings.getDefaultInstance()).build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setSection(DeviceConfigSection.STABILITY)
            .build();

    Device.DeviceConfig existingConfig =
        Device.DeviceConfig.newBuilder()
            .setUuid(deviceId)
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .setMaxConsecutiveTest(Int32Value.of(10))
                    .setMaxConsecutiveFail(Int32Value.of(5))
                    .build())
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    existingConfig,
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.of(existingConfig))));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<Device.DeviceConfig> captor = ArgumentCaptor.forClass(Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq(deviceId), captor.capture(), eq(SELF_UNIVERSE));
    Device.DeviceConfig updatedConfig = captor.getValue();
    assertThat(updatedConfig.getBasicConfig().hasMaxConsecutiveTest()).isFalse();
    assertThat(updatedConfig.getBasicConfig().hasMaxConsecutiveFail()).isFalse();
  }

  @Test
  public void updateDeviceConfig_stabilitySection_zeroLimitsPreserved() throws Exception {
    String deviceId = "test_device";
    String universe = "google_1p";
    DeviceConfig feConfig =
        DeviceConfig.newBuilder()
            .setSettings(
                StabilitySettings.newBuilder()
                    .setMaxConsecutiveTest(0)
                    .setMaxConsecutiveFail(0)
                    .build())
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setSection(DeviceConfigSection.STABILITY)
            .build();

    Device.DeviceConfig existingConfig = Device.DeviceConfig.getDefaultInstance();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    existingConfig,
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.of(existingConfig))));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<Device.DeviceConfig> captor = ArgumentCaptor.forClass(Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq(deviceId), captor.capture(), eq(SELF_UNIVERSE));
    Device.DeviceConfig updatedConfig = captor.getValue();
    assertThat(updatedConfig.getBasicConfig().hasMaxConsecutiveTest()).isTrue();
    assertThat(updatedConfig.getBasicConfig().getMaxConsecutiveTest()).isEqualTo(Int32Value.of(0));
    assertThat(updatedConfig.getBasicConfig().hasMaxConsecutiveFail()).isTrue();
    assertThat(updatedConfig.getBasicConfig().getMaxConsecutiveFail()).isEqualTo(Int32Value.of(0));
  }

  @Test
  public void updateDeviceConfig_dimensions_success() throws Exception {
    String deviceId = "test_device";
    String universe = "google_1p";
    com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig feConfig =
        com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig.newBuilder()
            .setDimensions(
                Dimensions.newBuilder()
                    .addSupported(
                        DeviceDimension.newBuilder().setName("label").setValue("value").build()))
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setSection(DeviceConfigSection.DIMENSIONS)
            .build();

    Device.DeviceConfig existingConfig = Device.DeviceConfig.getDefaultInstance();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    existingConfig,
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.of(existingConfig))));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<Device.DeviceConfig> captor = ArgumentCaptor.forClass(Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq(deviceId), captor.capture(), eq(SELF_UNIVERSE));
    Device.DeviceConfig updatedConfig = captor.getValue();
    assertThat(updatedConfig.getBasicConfig().getCompositeDimension().getSupportedDimensionList())
        .hasSize(1);
    assertThat(
            updatedConfig
                .getBasicConfig()
                .getCompositeDimension()
                .getSupportedDimension(0)
                .getName())
        .isEqualTo("label");
  }

  @Test
  public void updateDeviceConfig_selfLockout_userInOwners_returnsSuccess() throws Exception {
    String deviceId = "test_device";
    String universe = "google_1p";
    com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig feConfig =
        com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig.newBuilder()
            .setPermissions(PermissionInfo.newBuilder().addOwners("user1").build())
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setSection(DeviceConfigSection.PERMISSIONS)
            .build();

    Device.DeviceConfig existingConfig = Device.DeviceConfig.getDefaultInstance();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    existingConfig,
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.of(existingConfig))));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("user1"))
            .get();

    assertThat(response.getSuccess()).isTrue();
  }

  @Test
  public void updateDeviceConfig_selfLockout_notPermissionsSection_returnsSuccess()
      throws Exception {
    String deviceId = "test_device";
    String universe = "google_1p";
    com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig feConfig =
        com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig.newBuilder()
            .setWifi(WifiConfig.newBuilder().setSsid("ssid").build())
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setSection(DeviceConfigSection.WIFI)
            .build();

    Device.DeviceConfig existingConfig = Device.DeviceConfig.getDefaultInstance();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    existingConfig,
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.of(existingConfig))));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("user1"))
            .get();

    assertThat(response.getSuccess()).isTrue();
  }

  @Test
  public void updateDeviceConfig_nonAts_sectionAll_success() throws Exception {
    when(environment.isAts()).thenReturn(false);
    String deviceId = "test_device";
    String universe = "google_1p";
    com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig feConfig =
        com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig.newBuilder()
            .setWifi(WifiConfig.newBuilder().setSsid("new_ssid").build())
            .setPermissions(PermissionInfo.newBuilder().addOwners("new_owner").build())
            .setSettings(StabilitySettings.newBuilder().setMaxConsecutiveTest(20).build())
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setSection(DeviceConfigSection.ALL)
            .build();

    com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig existingConfig =
        com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig.newBuilder()
            .setBasicConfig(
                BasicDeviceConfig.newBuilder().setMaxConsecutiveFail(Int32Value.of(5)).build())
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    existingConfig,
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.of(existingConfig))));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig>
        captor =
            ArgumentCaptor.forClass(
                com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq(deviceId), captor.capture(), eq(SELF_UNIVERSE));
    com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig updatedConfig =
        captor.getValue();
    assertThat(updatedConfig.getBasicConfig().getOwnerList()).containsExactly("new_owner");
    assertThat(updatedConfig.getBasicConfig().getDefaultWifi().getSsid()).isEqualTo("new_ssid");
    assertThat(updatedConfig.getBasicConfig().hasMaxConsecutiveTest()).isTrue();
    assertThat(updatedConfig.getBasicConfig().getMaxConsecutiveTest()).isEqualTo(Int32Value.of(20));
    assertThat(updatedConfig.getBasicConfig().hasMaxConsecutiveFail()).isFalse();
  }

  @Test
  public void updateDeviceConfig_clearWifi_success() throws Exception {
    String deviceId = "test_device";
    String universe = "google_1p";
    com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig feConfig =
        com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig
            .getDefaultInstance();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setSection(DeviceConfigSection.WIFI)
            .build();

    com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig existingConfig =
        com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig.newBuilder()
            .setUuid(deviceId)
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .setDefaultWifi(
                        com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig
                            .newBuilder()
                            .setSsid("old_ssid")
                            .build())
                    .build())
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    existingConfig,
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.of(existingConfig))));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig>
        captor =
            ArgumentCaptor.forClass(
                com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq(deviceId), captor.capture(), eq(SELF_UNIVERSE));
    com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig updatedConfig =
        captor.getValue();
    assertThat(updatedConfig.getBasicConfig().hasDefaultWifi()).isFalse();
  }

  @Test
  public void updateDeviceConfig_providerFails_returnsValidationError() throws Exception {
    String deviceId = "test_device";
    DeviceConfig feConfig =
        DeviceConfig.newBuilder()
            .setPermissions(PermissionInfo.newBuilder().addOwners("owner1").addExecutors("exec1"))
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setConfig(feConfig)
            .setSection(DeviceConfigSection.PERMISSIONS)
            .build();

    Device.DeviceConfig existingConfig =
        Device.DeviceConfig.newBuilder()
            .setUuid(deviceId)
            .setBasicConfig(BasicDeviceConfig.newBuilder().addOwner("owner1"))
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    existingConfig,
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.of(existingConfig))));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(
            immediateFailedFuture(new IllegalStateException("Failed to update config: IAM error")));

    ExecutionException e =
        assertThrows(
            ExecutionException.class,
            () ->
                updateDeviceConfigHandler
                    .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("owner1"))
                    .get());

    assertThat(e).hasCauseThat().isInstanceOf(FeServiceException.class);
    FeServiceException fe = (FeServiceException) e.getCause();
    assertThat(fe.getCode()).isEqualTo(Status.Code.INTERNAL);
    assertThat(fe.getMessage()).contains("Failed to update config: IAM error");
  }

  @Test
  public void updateDeviceConfig_invalidUserError_returnsTailoredMessage() throws Exception {
    String deviceId = "test_device";
    DeviceConfig feConfig =
        DeviceConfig.newBuilder()
            .setPermissions(PermissionInfo.newBuilder().addOwners("invalid_user"))
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setConfig(feConfig)
            .setSection(DeviceConfigSection.PERMISSIONS)
            .build();

    Device.DeviceConfig existingConfig =
        Device.DeviceConfig.newBuilder()
            .setUuid(deviceId)
            .setBasicConfig(BasicDeviceConfig.newBuilder().addOwner("owner1"))
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    existingConfig,
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.of(existingConfig))));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));

    // Simulate an IAM_SET_DEVICE_POLICY_ERROR from the backend
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(
            immediateFailedFuture(
                new RuntimeException("Some backend error: IAM_SET_DEVICE_POLICY_ERROR")));

    ExecutionException e =
        assertThrows(
            ExecutionException.class,
            () ->
                updateDeviceConfigHandler
                    .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
                    .get());

    assertThat(e).hasCauseThat().isInstanceOf(FeServiceException.class);
    FeServiceException fe = (FeServiceException) e.getCause();
    assertThat(fe.getCode()).isEqualTo(Status.Code.INTERNAL);
    assertThat(fe.getMessage())
        .contains("please make sure the provided user IDs in owner/executor fields are correct");
  }

  @Test
  public void updateDeviceConfig_providerFailsWithUnexpectedException_returnsUnknownError()
      throws Exception {
    String deviceId = "test_device";
    DeviceConfig feConfig =
        DeviceConfig.newBuilder()
            .setPermissions(PermissionInfo.newBuilder().addOwners("owner1").addExecutors("exec1"))
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setConfig(feConfig)
            .setSection(DeviceConfigSection.PERMISSIONS)
            .build();

    Device.DeviceConfig existingConfig =
        Device.DeviceConfig.newBuilder()
            .setUuid(deviceId)
            .setBasicConfig(BasicDeviceConfig.newBuilder().addOwner("owner1"))
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    existingConfig,
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.of(existingConfig))));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateFailedFuture(new RuntimeException("Unexpected backend failure")));

    ExecutionException e =
        assertThrows(
            ExecutionException.class,
            () ->
                updateDeviceConfigHandler
                    .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("owner1"))
                    .get());

    assertThat(e).hasCauseThat().isInstanceOf(FeServiceException.class);
    FeServiceException fe = (FeServiceException) e.getCause();
    assertThat(fe.getCode()).isEqualTo(Status.Code.INTERNAL);
    assertThat(fe.getMessage()).contains("Unexpected backend failure");
  }

  @Test
  public void updateDeviceConfig_configLoadFailed_throwsUnavailable() {
    String deviceId = "test_device";
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setConfig(
                DeviceConfig.newBuilder().setWifi(WifiConfig.newBuilder().setSsid("new_ssid")))
            .setSection(DeviceConfigSection.WIFI)
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    Device.DeviceConfig.getDefaultInstance(),
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.empty(),
                    /* configLoadFailed= */ true)));

    ExecutionException thrown =
        assertThrows(
            ExecutionException.class,
            () ->
                updateDeviceConfigHandler
                    .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
                    .get());

    assertThat(thrown).hasCauseThat().isInstanceOf(FeServiceException.class);
    FeServiceException cause = (FeServiceException) thrown.getCause();
    assertThat(cause.getCode()).isEqualTo(Status.Code.UNAVAILABLE);
    assertThat(cause).hasMessageThat().contains(deviceId);
    verify(configurationProvider, never()).updateDeviceConfig(any(), any(), any());
  }

  @Test
  public void updateDeviceConfig_configNotSupported_throwsUnavailable() {
    String deviceId = "test_device";
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setConfig(
                DeviceConfig.newBuilder().setWifi(WifiConfig.newBuilder().setSsid("new_ssid")))
            .setSection(DeviceConfigSection.WIFI)
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    Device.DeviceConfig.getDefaultInstance(),
                    ManagementMode.NOT_SUPPORTED,
                    Optional.empty(),
                    Optional.empty())));

    ExecutionException thrown =
        assertThrows(
            ExecutionException.class,
            () ->
                updateDeviceConfigHandler
                    .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
                    .get());

    assertThat(thrown).hasCauseThat().isInstanceOf(FeServiceException.class);
    FeServiceException cause = (FeServiceException) thrown.getCause();
    assertThat(cause.getCode()).isEqualTo(Status.Code.UNAVAILABLE);
    assertThat(cause).hasMessageThat().contains(deviceId);
    verify(configurationProvider, never()).updateDeviceConfig(any(), any(), any());
  }

  @Test
  public void updateDeviceConfig_saveConfigUnavailable_throwsUnavailable() {
    String deviceId = "test_device";
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setConfig(
                DeviceConfig.newBuilder().setWifi(WifiConfig.newBuilder().setSsid("new_ssid")))
            .setSection(DeviceConfigSection.WIFI)
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    Device.DeviceConfig.getDefaultInstance(),
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.empty())));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.unavailable()));

    ExecutionException thrown =
        assertThrows(
            ExecutionException.class,
            () ->
                updateDeviceConfigHandler
                    .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
                    .get());

    assertThat(thrown).hasCauseThat().isInstanceOf(FeServiceException.class);
    FeServiceException cause = (FeServiceException) thrown.getCause();
    assertThat(cause.getCode()).isEqualTo(Status.Code.UNAVAILABLE);
    assertThat(cause).hasMessageThat().contains(deviceId);
    verify(configurationProvider, never()).updateDeviceConfig(any(), any(), any());
  }

  @Test
  public void updateDeviceConfig_unstored1p_seedsFromHostDefaultDeviceConfig() throws Exception {
    String deviceId = "test_device";
    LabConfig labConfig =
        LabConfig.newBuilder()
            .setHostName("host1")
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder()
                    .addOwner("host_owner")
                    .addExecutor("host_exec")
                    .setMaxConsecutiveFail(Int32Value.of(3))
                    .setDefaultWifi(Basic.WifiConfig.newBuilder().setSsid("host_ssid")))
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setConfig(
                DeviceConfig.newBuilder()
                    .setWifi(WifiConfig.newBuilder().setType("custom").setSsid("new_ssid")))
            .setSection(DeviceConfigSection.WIFI)
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    Device.DeviceConfig.getDefaultInstance(),
                    ManagementMode.PER_DEVICE,
                    Optional.of(labConfig),
                    Optional.empty())));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<Device.DeviceConfig> captor = ArgumentCaptor.forClass(Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq(deviceId), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue())
        .isEqualTo(
            Device.DeviceConfig.newBuilder()
                .setUuid(deviceId)
                .setBasicConfig(
                    BasicDeviceConfig.newBuilder()
                        .addOwner("host_owner")
                        .addExecutor("host_exec")
                        .setMaxConsecutiveFail(Int32Value.of(3))
                        .setDefaultWifi(Basic.WifiConfig.newBuilder().setSsid("new_ssid")))
                .build());
  }

  @Test
  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  public void updateDeviceConfig_unstored1pEmptyHostDefaults_addsDefaultPlaceholders()
      throws Exception {
    String deviceId = "test_device";
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setConfig(
                DeviceConfig.newBuilder()
                    .setWifi(WifiConfig.newBuilder().setType("custom").setSsid("new_ssid")))
            .setSection(DeviceConfigSection.WIFI)
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    Device.DeviceConfig.getDefaultInstance(),
                    ManagementMode.PER_DEVICE,
                    Optional.empty(),
                    Optional.empty())));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<Device.DeviceConfig> captor = ArgumentCaptor.forClass(Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq(deviceId), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getBasicConfig().getOwnerList())
        .containsExactly("mobileharness-device-default-owner");
    assertThat(captor.getValue().getBasicConfig().getExecutorList())
        .containsExactly("mobileharness-device-default-executor");
    assertThat(captor.getValue().getBasicConfig().getDefaultWifi().getSsid()).isEqualTo("new_ssid");
  }

  @Test
  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  public void updateDeviceConfig_unstored1pExecutorOnlyHostDefault_omitsPlaceholders()
      throws Exception {
    String deviceId = "test_device";
    LabConfig labConfig =
        LabConfig.newBuilder()
            .setHostName("host1")
            .setDefaultDeviceConfig(BasicDeviceConfig.newBuilder().addExecutor("host_exec"))
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setConfig(
                DeviceConfig.newBuilder()
                    .setWifi(WifiConfig.newBuilder().setType("custom").setSsid("new_ssid")))
            .setSection(DeviceConfigSection.WIFI)
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    Device.DeviceConfig.getDefaultInstance(),
                    ManagementMode.PER_DEVICE,
                    Optional.of(labConfig),
                    Optional.empty())));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<Device.DeviceConfig> captor = ArgumentCaptor.forClass(Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq(deviceId), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getBasicConfig().getOwnerList()).isEmpty();
    assertThat(captor.getValue().getBasicConfig().getExecutorList()).containsExactly("host_exec");
    assertThat(captor.getValue().getBasicConfig().getDefaultWifi().getSsid()).isEqualTo("new_ssid");
  }

  @Test
  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  public void updateDeviceConfig_unstored1pAllSection_appliesIncomingFields() throws Exception {
    String deviceId = "test_device";
    LabConfig labConfig =
        LabConfig.newBuilder()
            .setHostName("host1")
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder()
                    .addOwner("host_owner")
                    .addExecutor("host_exec")
                    .setMaxConsecutiveFail(Int32Value.of(3))
                    .setDefaultWifi(Basic.WifiConfig.newBuilder().setSsid("host_ssid")))
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setConfig(
                DeviceConfig.newBuilder()
                    .setPermissions(PermissionInfo.newBuilder().addOwners("new_owner"))
                    .setSettings(StabilitySettings.newBuilder().setMaxConsecutiveFail(7))
                    .setWifi(WifiConfig.newBuilder().setType("custom").setSsid("new_ssid")))
            .setSection(DeviceConfigSection.ALL)
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    Device.DeviceConfig.getDefaultInstance(),
                    ManagementMode.PER_DEVICE,
                    Optional.of(labConfig),
                    Optional.empty())));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<Device.DeviceConfig> captor = ArgumentCaptor.forClass(Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq(deviceId), captor.capture(), eq(SELF_UNIVERSE));
    BasicDeviceConfig saved = captor.getValue().getBasicConfig();
    assertThat(saved.getOwnerList()).containsExactly("new_owner");
    assertThat(saved.getExecutorList()).isEmpty();
    assertThat(saved.getMaxConsecutiveFail()).isEqualTo(Int32Value.of(7));
    assertThat(saved.getDefaultWifi().getSsid()).isEqualTo("new_ssid");
  }

  @Test
  public void updateDeviceConfig_unstoredAts_startsFromEmptyConfig() throws Exception {
    when(environment.isAts()).thenReturn(true);
    String deviceId = "test_device";
    LabConfig labConfig =
        LabConfig.newBuilder()
            .setHostName("host1")
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder()
                    .addOwner("host_owner")
                    .addExecutor("host_exec")
                    .setMaxConsecutiveFail(Int32Value.of(3)))
            .build();
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setConfig(
                DeviceConfig.newBuilder()
                    .setWifi(WifiConfig.newBuilder().setType("custom").setSsid("new_ssid")))
            .setSection(DeviceConfigSection.WIFI)
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    DeviceInfo.getDefaultInstance(),
                    Device.DeviceConfig.getDefaultInstance(),
                    ManagementMode.PER_DEVICE,
                    Optional.of(labConfig),
                    Optional.empty())));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<Device.DeviceConfig> captor = ArgumentCaptor.forClass(Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq(deviceId), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue())
        .isEqualTo(
            Device.DeviceConfig.newBuilder()
                .setUuid(deviceId)
                .setBasicConfig(
                    BasicDeviceConfig.newBuilder()
                        .setDefaultWifi(Basic.WifiConfig.newBuilder().setSsid("new_ssid")))
                .build());
  }

  @Test
  public void updateDeviceConfig_unstoredOwnerChangeWithHostWifiPassword_emptyUser_returnsError()
      throws Exception {
    when(environment.isGoogleInternal()).thenReturn(true);
    stubUnstoredDeviceWithHostWifiPassword("test_device", "host1");
    UpdateDeviceConfigRequest request = permissionsRequest("test_device", "alice");

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getCode()).isEqualTo(UpdateError.Code.PERMISSION_DENIED);
    verifyNoInteractions(iamPermissionChecker);
    verify(configurationProvider, never()).updateDeviceConfig(any(), any(), any());
  }

  @Test
  public void updateDeviceConfig_unstoredOwnerChangeWithHostWifiPassword_notHostAdmin_returnsError()
      throws Exception {
    when(environment.isGoogleInternal()).thenReturn(true);
    stubUnstoredDeviceWithHostWifiPassword("test_device", "host1");
    when(iamPermissionChecker.canConfigHost("host1", SELF_UNIVERSE))
        .thenReturn(immediateFuture(false));
    UpdateDeviceConfigRequest request = permissionsRequest("test_device", "alice");

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getCode()).isEqualTo(UpdateError.Code.PERMISSION_DENIED);
    verify(configurationProvider, never()).updateDeviceConfig(any(), any(), any());
  }

  @Test
  public void updateDeviceConfig_unstoredOwnerChangeWithHostWifiPassword_checkFails_returnsError()
      throws Exception {
    when(environment.isGoogleInternal()).thenReturn(true);
    stubUnstoredDeviceWithHostWifiPassword("test_device", "host1");
    when(iamPermissionChecker.canConfigHost("host1", SELF_UNIVERSE))
        .thenReturn(immediateFailedFuture(new RuntimeException("iam unavailable")));
    UpdateDeviceConfigRequest request = permissionsRequest("test_device", "alice");

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getCode()).isEqualTo(UpdateError.Code.PERMISSION_DENIED);
    verify(configurationProvider, never()).updateDeviceConfig(any(), any(), any());
  }

  @Test
  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  public void updateDeviceConfig_unstoredOwnerChangeWithHostWifiPassword_hostAdmin_savesConfig()
      throws Exception {
    when(environment.isGoogleInternal()).thenReturn(true);
    stubUnstoredDeviceWithHostWifiPassword("test_device", "host1");
    when(iamPermissionChecker.canConfigHost("host1", SELF_UNIVERSE))
        .thenReturn(immediateFuture(true));
    when(configurationProvider.updateDeviceConfig(eq("test_device"), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());
    UpdateDeviceConfigRequest request = permissionsRequest("test_device", "alice");

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<Device.DeviceConfig> captor = ArgumentCaptor.forClass(Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq("test_device"), captor.capture(), eq(SELF_UNIVERSE));
    BasicDeviceConfig saved = captor.getValue().getBasicConfig();
    assertThat(saved.getOwnerList()).containsExactly("alice");
    assertThat(saved.getDefaultWifi().getPsk()).isEqualTo("host-psk");
  }

  @Test
  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  public void updateDeviceConfig_unstoredAllSectionWithHostWifiPassword_skipsHostCheck()
      throws Exception {
    when(environment.isGoogleInternal()).thenReturn(true);
    stubUnstoredDeviceWithHostWifiPassword("test_device", "host1");
    when(configurationProvider.updateDeviceConfig(eq("test_device"), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId("test_device")
            .setSection(DeviceConfigSection.ALL)
            .setConfig(
                DeviceConfig.newBuilder()
                    .setPermissions(PermissionInfo.newBuilder().addOwners("alice"))
                    .setWifi(WifiConfig.newBuilder().setType("custom").setSsid("new_ssid")))
            .build();

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getSuccess()).isTrue();
    verifyNoInteractions(iamPermissionChecker);
    ArgumentCaptor<Device.DeviceConfig> captor = ArgumentCaptor.forClass(Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq("test_device"), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getBasicConfig().getDefaultWifi().getSsid()).isEqualTo("new_ssid");
    assertThat(captor.getValue().getBasicConfig().getDefaultWifi().getPsk()).isEmpty();
  }

  @Test
  public void updateDeviceConfig_unstoredSameOwnersWithHostWifiPassword_skipsHostCheck()
      throws Exception {
    when(environment.isGoogleInternal()).thenReturn(true);
    stubUnstoredDeviceWithHostWifiPassword("test_device", "host1");
    when(configurationProvider.updateDeviceConfig(eq("test_device"), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId("test_device")
            .setSection(DeviceConfigSection.PERMISSIONS)
            .setOptions(UpdateOptions.newBuilder().setOverrideSelfLockout(true))
            .setConfig(
                DeviceConfig.newBuilder()
                    .setPermissions(
                        PermissionInfo.newBuilder()
                            .addOwners("host_owner")
                            .addExecutors("new_exec")))
            .build();

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getSuccess()).isTrue();
    verifyNoInteractions(iamPermissionChecker);
    verify(configurationProvider).updateDeviceConfig(eq("test_device"), any(), eq(SELF_UNIVERSE));
  }

  @Test
  public void updateDeviceConfig_saveFailure_redactsInheritedAndIncomingWifiPasswords() {
    when(environment.isGoogleInternal()).thenReturn(true);
    stubUnstoredDeviceWithHostWifiPassword("test_device", "host1");
    when(configurationProvider.updateDeviceConfig(eq("test_device"), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateFailedFuture(new RuntimeException("write failed: host-psk")))
        .thenReturn(immediateFailedFuture(new RuntimeException("write failed: incoming-psk")));

    UpdateDeviceConfigRequest stabilityRequest =
        UpdateDeviceConfigRequest.newBuilder()
            .setId("test_device")
            .setSection(DeviceConfigSection.STABILITY)
            .setConfig(
                DeviceConfig.newBuilder()
                    .setSettings(StabilitySettings.newBuilder().setMaxConsecutiveFail(3)))
            .build();
    ListenableFuture<UpdateDeviceConfigResponse> inheritedFailure =
        updateDeviceConfigHandler.updateDeviceConfig(
            stabilityRequest, SELF_UNIVERSE, Optional.of("alice"));
    ExecutionException inheritedThrown =
        assertThrows(ExecutionException.class, inheritedFailure::get);
    assertThat(inheritedThrown).hasCauseThat().hasMessageThat().doesNotContain("host-psk");
    assertThat(inheritedThrown).hasCauseThat().hasMessageThat().contains("[redacted]");

    UpdateDeviceConfigRequest wifiRequest =
        UpdateDeviceConfigRequest.newBuilder()
            .setId("test_device")
            .setSection(DeviceConfigSection.WIFI)
            .setConfig(
                DeviceConfig.newBuilder()
                    .setWifi(
                        WifiConfig.newBuilder()
                            .setType("custom")
                            .setSsid("new_ssid")
                            .setPsk("incoming-psk")))
            .build();
    ListenableFuture<UpdateDeviceConfigResponse> incomingFailure =
        updateDeviceConfigHandler.updateDeviceConfig(
            wifiRequest, SELF_UNIVERSE, Optional.of("alice"));
    ExecutionException incomingThrown =
        assertThrows(ExecutionException.class, incomingFailure::get);
    assertThat(incomingThrown).hasCauseThat().hasMessageThat().doesNotContain("incoming-psk");
    assertThat(incomingThrown).hasCauseThat().hasMessageThat().contains("[redacted]");
  }

  private static UpdateDeviceConfigRequest permissionsRequest(String deviceId, String owner) {
    return UpdateDeviceConfigRequest.newBuilder()
        .setId(deviceId)
        .setSection(DeviceConfigSection.PERMISSIONS)
        .setConfig(
            DeviceConfig.newBuilder().setPermissions(PermissionInfo.newBuilder().addOwners(owner)))
        .build();
  }

  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  private void stubUnstoredDeviceWithHostWifiPassword(String deviceId, String hostName) {
    LabConfig labConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder()
                    .addOwner("host_owner")
                    .setDefaultWifi(
                        Basic.WifiConfig.newBuilder().setSsid("host_ssid").setPsk("host-psk")))
            .build();
    DeviceInfo deviceInfo =
        DeviceInfo.newBuilder()
            .setDeviceLocator(
                DeviceLocator.newBuilder()
                    .setId(deviceId)
                    .setLabLocator(LabLocator.newBuilder().setHostName(hostName)))
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                DeviceData.create(
                    deviceInfo,
                    Device.DeviceConfig.getDefaultInstance(),
                    ManagementMode.PER_DEVICE,
                    Optional.of(labConfig),
                    Optional.empty())));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));
  }
}
