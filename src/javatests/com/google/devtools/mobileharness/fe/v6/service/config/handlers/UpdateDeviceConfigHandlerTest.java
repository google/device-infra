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
  public void updateDeviceConfig_selfLockout_userPrefixedOwner_returnsSuccess() throws Exception {
    String deviceId = "test_device";
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setConfig(
                DeviceConfig.newBuilder()
                    .setPermissions(PermissionInfo.newBuilder().addOwners("user:user1")))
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
    verifyNoInteractions(groupMembershipProvider);
  }

  @Test
  public void updateDeviceConfig_selfLockout_mdbPrefixedGroup_stripsPrefix() throws Exception {
    String deviceId = "test_device";
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setConfig(
                DeviceConfig.newBuilder()
                    .setPermissions(PermissionInfo.newBuilder().addOwners("mdb:team1")))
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
    when(groupMembershipProvider.isMemberOfAny("user1", ImmutableList.of("team1")))
        .thenReturn(immediateFuture(true));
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
  public void updateDeviceConfig_selfLockout_userPrefixedOtherAccount_skipsGroupLookup()
      throws Exception {
    String deviceId = "test_device";
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setConfig(
                DeviceConfig.newBuilder()
                    .setPermissions(PermissionInfo.newBuilder().addOwners("user:team1")))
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

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("user1"))
            .get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getCode()).isEqualTo(UpdateError.Code.SELF_LOCKOUT_DETECTED);
    verifyNoInteractions(groupMembershipProvider);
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
  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  public void updateDeviceConfig_sectionsAndHostName_updatesSelectedAndRejectsUnknown()
      throws Exception {
    String deviceId = "dev-1";
    Device.DeviceConfig existing =
        Device.DeviceConfig.newBuilder()
            .setUuid(deviceId)
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .addOwner("alice")
                    .setMaxConsecutiveFail(Int32Value.of(5)))
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, "host-1", SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                perDeviceData(deviceId, "host-1", Optional.of(existing), Optional.empty())));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existing))));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setHostName("host-1")
            .setSection(DeviceConfigSection.PERMISSIONS)
            .addSections(DeviceConfigSection.WIFI)
            .addSections(DeviceConfigSection.STABILITY)
            .addSections(DeviceConfigSection.WIFI)
            .setConfig(
                DeviceConfig.newBuilder()
                    .setPermissions(PermissionInfo.newBuilder().addOwners("ignored"))
                    .setWifi(WifiConfig.newBuilder().setType("custom").setSsid("new-net"))
                    .setSettings(StabilitySettings.newBuilder().setMaxConsecutiveFail(2)))
            .build();

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("alice"))
            .get();
    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<Device.DeviceConfig> captor = ArgumentCaptor.forClass(Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq(deviceId), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getBasicConfig().getOwnerList()).containsExactly("alice");
    assertThat(captor.getValue().getBasicConfig().getDefaultWifi().getSsid()).isEqualTo("new-net");
    assertThat(captor.getValue().getBasicConfig().getMaxConsecutiveFail().getValue()).isEqualTo(2);

    UpdateDeviceConfigResponse unknown =
        updateDeviceConfigHandler
            .updateDeviceConfig(
                UpdateDeviceConfigRequest.newBuilder()
                    .setId(deviceId)
                    .addSections(DeviceConfigSection.WIFI)
                    .addSections(DeviceConfigSection.DEVICE_CONFIG_SECTION_UNKNOWN)
                    .build(),
                SELF_UNIVERSE,
                Optional.of("alice"))
            .get();
    assertThat(unknown.getError().getCode()).isEqualTo(UpdateError.Code.VALIDATION_ERROR);
  }

  @Test
  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  public void updateDeviceConfig_copyHostDefaultWifi_gatesOnHostPermissionAndScrubsPsk()
      throws Exception {
    when(environment.isGoogleInternal()).thenReturn(true);
    String deviceId = "dev-1";
    LabConfig labConfig = labConfigWithDefaultWifi("host-1", "host-net", "host-psk", "team-a");
    Device.DeviceConfig existing =
        Device.DeviceConfig.newBuilder()
            .setUuid(deviceId)
            .setBasicConfig(BasicDeviceConfig.newBuilder().addOwner("alice"))
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                perDeviceData(deviceId, "host-1", Optional.of(existing), Optional.of(labConfig))));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existing))));
    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .addSections(DeviceConfigSection.WIFI)
            .setCopyHostDefaultWifi(true)
            .setConfig(
                DeviceConfig.newBuilder()
                    .setWifi(WifiConfig.newBuilder().setType("custom").setSsid("ignored")))
            .build();

    // Empty username, denied, and IAM error all return PERMISSION_DENIED without writing.
    assertThat(
            updateDeviceConfigHandler
                .updateDeviceConfig(request, SELF_UNIVERSE, Optional.empty())
                .get()
                .getError()
                .getCode())
        .isEqualTo(UpdateError.Code.PERMISSION_DENIED);
    when(iamPermissionChecker.canConfigHost("host-1", Optional.of(labConfig), SELF_UNIVERSE))
        .thenReturn(immediateFuture(false))
        .thenReturn(immediateFailedFuture(new RuntimeException("iam down")))
        .thenReturn(immediateFuture(true))
        .thenReturn(immediateFuture(true));
    assertThat(
            updateDeviceConfigHandler
                .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("alice"))
                .get()
                .getError()
                .getCode())
        .isEqualTo(UpdateError.Code.PERMISSION_DENIED);
    assertThat(
            updateDeviceConfigHandler
                .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("alice"))
                .get()
                .getError()
                .getCode())
        .isEqualTo(UpdateError.Code.PERMISSION_DENIED);
    verify(configurationProvider, never()).updateDeviceConfig(any(), any(), any());

    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture())
        .thenReturn(immediateFailedFuture(new RuntimeException("write failed: host-psk")));
    assertThat(
            updateDeviceConfigHandler
                .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("alice"))
                .get()
                .getSuccess())
        .isTrue();
    ArgumentCaptor<Device.DeviceConfig> captor = ArgumentCaptor.forClass(Device.DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq(deviceId), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getBasicConfig().getDefaultWifi().getSsid()).isEqualTo("host-net");
    assertThat(captor.getValue().getBasicConfig().getDefaultWifi().getPsk()).isEqualTo("host-psk");

    ListenableFuture<UpdateDeviceConfigResponse> failedFuture =
        updateDeviceConfigHandler.updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("alice"));
    ExecutionException thrown = assertThrows(ExecutionException.class, failedFuture::get);
    assertThat(thrown).hasCauseThat().hasMessageThat().doesNotContain("host-psk");
  }

  @Test
  public void updateDeviceConfig_unstoredWithProtectedHostWifi_requiresHostPermToChangeOwners()
      throws Exception {
    when(environment.isGoogleInternal()).thenReturn(true);
    String deviceId = "dev-new";
    LabConfig labConfig = labConfigWithDefaultWifi("host-1", "host-net", "host-psk", "team-a");
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                perDeviceData(deviceId, "host-1", Optional.empty(), Optional.of(labConfig))));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());
    when(iamPermissionChecker.canConfigHost("host-1", Optional.of(labConfig), SELF_UNIVERSE))
        .thenReturn(immediateFuture(false));

    UpdateDeviceConfigRequest changeOwners =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .addSections(DeviceConfigSection.PERMISSIONS)
            .setConfig(
                DeviceConfig.newBuilder()
                    .setPermissions(PermissionInfo.newBuilder().addOwners("alice")))
            .build();
    assertThat(
            updateDeviceConfigHandler
                .updateDeviceConfig(changeOwners, SELF_UNIVERSE, Optional.of("alice"))
                .get()
                .getError()
                .getCode())
        .isEqualTo(UpdateError.Code.PERMISSION_DENIED);
    verify(configurationProvider, never()).updateDeviceConfig(any(), any(), any());

    // Replacing Wi-Fi in the same save does not retain the host default Wi-Fi password.
    UpdateDeviceConfigRequest replaceWifiToo =
        changeOwners.toBuilder().addSections(DeviceConfigSection.WIFI).build();
    assertThat(
            updateDeviceConfigHandler
                .updateDeviceConfig(replaceWifiToo, SELF_UNIVERSE, Optional.of("alice"))
                .get()
                .getSuccess())
        .isTrue();

    // Keeping the host default owners does not require host permission.
    UpdateDeviceConfigRequest keepOwners =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .addSections(DeviceConfigSection.PERMISSIONS)
            .setOptions(UpdateOptions.newBuilder().setOverrideSelfLockout(true))
            .setConfig(
                DeviceConfig.newBuilder()
                    .setPermissions(
                        PermissionInfo.newBuilder().addOwners("team-a").addExecutors("bob")))
            .build();
    assertThat(
            updateDeviceConfigHandler
                .updateDeviceConfig(keepOwners, SELF_UNIVERSE, Optional.of("alice"))
                .get()
                .getSuccess())
        .isTrue();

    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateFailedFuture(new RuntimeException("write failed: host-psk")));
    ListenableFuture<UpdateDeviceConfigResponse> failedKeepOwners =
        updateDeviceConfigHandler.updateDeviceConfig(
            keepOwners, SELF_UNIVERSE, Optional.of("alice"));
    ExecutionException thrown = assertThrows(ExecutionException.class, failedKeepOwners::get);
    assertThat(thrown).hasCauseThat().hasMessageThat().doesNotContain("host-psk");
  }

  @Test
  public void updateDeviceConfig_checkPublicAccess_isOptInAndCombinesWithSelfLockout()
      throws Exception {
    String deviceId = "dev-1";
    Device.DeviceConfig owned =
        Device.DeviceConfig.newBuilder()
            .setUuid(deviceId)
            .setBasicConfig(BasicDeviceConfig.newBuilder().addOwner("alice"))
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                perDeviceData(deviceId, "host-1", Optional.of(owned), Optional.empty())));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(owned))));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigRequest.Builder clearOwners =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setSection(DeviceConfigSection.PERMISSIONS)
            .setConfig(DeviceConfig.getDefaultInstance());

    // Opt-in disabled preserves v1 behavior.
    assertThat(
            updateDeviceConfigHandler
                .updateDeviceConfig(
                    clearOwners
                        .setOptions(UpdateOptions.newBuilder().setOverrideSelfLockout(true))
                        .build(),
                    SELF_UNIVERSE,
                    Optional.of("alice"))
                .get()
                .getSuccess())
        .isTrue();

    // Opt-in enabled requires both overrides when clearing the caller's ownership.
    assertThat(
            updateDeviceConfigHandler
                .updateDeviceConfig(
                    clearOwners
                        .setOptions(UpdateOptions.newBuilder().setCheckPublicAccess(true))
                        .build(),
                    SELF_UNIVERSE,
                    Optional.of("alice"))
                .get()
                .getError()
                .getCode())
        .isEqualTo(UpdateError.Code.CONFIRMATION_REQUIRED);
    assertThat(
            updateDeviceConfigHandler
                .updateDeviceConfig(
                    clearOwners
                        .setOptions(
                            UpdateOptions.newBuilder()
                                .setCheckPublicAccess(true)
                                .setOverrideSelfLockout(true))
                        .build(),
                    SELF_UNIVERSE,
                    Optional.of("alice"))
                .get()
                .getError()
                .getCode())
        .isEqualTo(UpdateError.Code.PUBLIC_ACCESS_DETECTED);
    assertThat(
            updateDeviceConfigHandler
                .updateDeviceConfig(
                    clearOwners
                        .setOptions(
                            UpdateOptions.newBuilder()
                                .setCheckPublicAccess(true)
                                .setOverrideSelfLockout(true)
                                .setOverridePublicAccess(true))
                        .build(),
                    SELF_UNIVERSE,
                    Optional.of("alice"))
                .get()
                .getSuccess())
        .isTrue();

    // Clearing the last executor on an ownerless device returns PUBLIC_ACCESS_DETECTED alone.
    Device.DeviceConfig ownerless =
        Device.DeviceConfig.newBuilder()
            .setUuid(deviceId)
            .setBasicConfig(BasicDeviceConfig.newBuilder().addExecutor("bob"))
            .build();
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                perDeviceData(deviceId, "host-1", Optional.of(ownerless), Optional.empty())));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(ownerless))));
    assertThat(
            updateDeviceConfigHandler
                .updateDeviceConfig(
                    clearOwners
                        .setOptions(UpdateOptions.newBuilder().setCheckPublicAccess(true))
                        .build(),
                    SELF_UNIVERSE,
                    Optional.of("alice"))
                .get()
                .getError()
                .getCode())
        .isEqualTo(UpdateError.Code.PUBLIC_ACCESS_DETECTED);
    assertThat(
            updateDeviceConfigHandler
                .updateDeviceConfig(
                    clearOwners
                        .setOptions(
                            UpdateOptions.newBuilder()
                                .setCheckPublicAccess(true)
                                .setOverridePublicAccess(true))
                        .build(),
                    SELF_UNIVERSE,
                    Optional.of("alice"))
                .get()
                .getSuccess())
        .isTrue();
  }

  @Test
  public void updateDeviceConfig_checkPublicAccess_unstoredUnclaimedAddingExecutor_succeeds()
      throws Exception {
    String deviceId = "dev-unclaimed";
    when(deviceDataLoader.loadDeviceData(deviceId, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(perDeviceData(deviceId, "host-1", Optional.empty(), Optional.empty())));
    when(configurationProvider.getDeviceConfig(deviceId, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));
    when(configurationProvider.updateDeviceConfig(eq(deviceId), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateDeviceConfigRequest request =
        UpdateDeviceConfigRequest.newBuilder()
            .setId(deviceId)
            .setSection(DeviceConfigSection.PERMISSIONS)
            .setOptions(UpdateOptions.newBuilder().setCheckPublicAccess(true))
            .setConfig(
                DeviceConfig.newBuilder()
                    .setPermissions(
                        PermissionInfo.newBuilder()
                            .addOwners("mobileharness-device-default-owner")
                            .addExecutors("bob")))
            .build();

    UpdateDeviceConfigResponse response =
        updateDeviceConfigHandler
            .updateDeviceConfig(request, SELF_UNIVERSE, Optional.of("alice"))
            .get();

    assertThat(response.getSuccess()).isTrue();
    verifyNoInteractions(groupMembershipProvider);
  }

  private static DeviceData perDeviceData(
      String deviceId,
      String hostName,
      Optional<Device.DeviceConfig> stored,
      Optional<LabConfig> labConfig) {
    DeviceInfo info =
        DeviceInfo.newBuilder()
            .setDeviceLocator(
                DeviceLocator.newBuilder()
                    .setId(deviceId)
                    .setLabLocator(LabLocator.newBuilder().setHostName(hostName)))
            .build();
    return DeviceData.create(
        info,
        stored.orElse(Device.DeviceConfig.getDefaultInstance()),
        ManagementMode.PER_DEVICE,
        labConfig,
        stored);
  }

  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  private static LabConfig labConfigWithDefaultWifi(
      String hostName, String ssid, String psk, String owner) {
    return LabConfig.newBuilder()
        .setHostName(hostName)
        .setDefaultDeviceConfig(
            BasicDeviceConfig.newBuilder()
                .addOwner(owner)
                .setDefaultWifi(
                    com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig
                        .newBuilder()
                        .setSsid(ssid)
                        .setPsk(psk)))
        .build();
  }
}
