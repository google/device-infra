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
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.DetectorSpecs;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.model.error.BasicErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.proto.Lab;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperties;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigPusherHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapability;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.common.DeviceDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.common.PermissionInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfig;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfigMode;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceDiscoverySettings;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostConfig;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostConfigSection;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostConfigUpdateScope;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostPermissions;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostProperty;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ManekiSpec;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.StabilitySettings;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateError;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateHostConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateHostConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateOptions;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.WifiConfig;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.GroupMembershipProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigResult;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import com.google.protobuf.FieldMask;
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
public final class UpdateHostConfigHandlerTest {

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Bind @Mock private ConfigurationProvider configurationProvider;
  @Bind @Mock private GroupMembershipProvider groupMembershipProvider;
  @Mock private ConfigServiceCapability configServiceCapability;
  @Bind @Mock private ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  @Bind @Mock private ConfigPusherHelper configPusherHelper;
  @Bind @Mock private Environment environment;
  @Bind private ListeningExecutorService executorService = newDirectExecutorService();

  private static final UniverseScope SELF_UNIVERSE = new UniverseScope.SelfUniverse();
  private static final UniverseScope UNSUPPORTED_UNIVERSE =
      new UniverseScope.RoutedUniverse("unsupported");

  @Inject private UpdateHostConfigHandler updateHostConfigHandler;

  @Before
  public void setUp() {
    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
    when(configPusherHelper.isSectionRestricted(any(), any())).thenReturn(false);
    when(configServiceCapabilityFactory.create(any(UniverseScope.class)))
        .thenReturn(configServiceCapability);
    when(environment.isAts()).thenReturn(false);
    when(configurationProvider.getLabConfig(anyString(), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));
    when(configurationProvider.updateLabConfig(
            anyString(), any(LabConfig.class), any(UniverseScope.class)))
        .thenReturn(immediateVoidFuture());
  }

  @Test
  public void updateHostConfig_unsupportedUniverse_fail() throws Exception {
    String universe = "unsupported";
    doThrow(new UnsupportedOperationException("Universe not currently supported"))
        .when(configServiceCapability)
        .checkConfigServiceAvailability();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder().setHostName("host").setUniverse(universe).build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler
            .updateHostConfig(request, UNSUPPORTED_UNIVERSE, Optional.empty())
            .get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getCode()).isEqualTo(UpdateError.Code.VALIDATION_ERROR);
    assertThat(response.getError().getMessage()).contains("Universe not currently supported");
  }

  @Test
  public void updateHostConfig_success() throws Exception {
    String hostName = "test_host";
    String universe = "google_1p";
    HostConfig feConfig =
        HostConfig.newBuilder()
            .addHostProperties(
                HostProperty.newBuilder().setKey("new_key").setValue("new_value").build())
            .build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setScope(createScope("host_properties"))
            .build();

    LabConfig existingConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setHostProperties(
                HostProperties.newBuilder()
                    .addHostProperty(
                        Lab.HostProperty.newBuilder()
                            .setKey("old_key")
                            .setValue("old_value")
                            .build())
                    .build())
            .build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateLabConfig(eq(hostName), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getHostProperties())
        .isEqualTo(
            HostProperties.newBuilder()
                .addHostProperty(
                    Lab.HostProperty.newBuilder().setKey("new_key").setValue("new_value").build())
                .build());
  }

  @Test
  public void updateHostConfig_restrictedSection_returnsPermissionDenied() throws Exception {
    String hostName = "test_host";
    String universe = "google_1p";
    HostConfig feConfig = HostConfig.getDefaultInstance();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setScope(createScope("host_properties"))
            .build();

    LabConfig existingConfig = LabConfig.newBuilder().setHostName(hostName).build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));

    doThrow(
            new MobileHarnessException(
                BasicErrorId.NON_MH_EXCEPTION, "Section is managed by Config Pusher"))
        .when(configPusherHelper)
        .validateUpdate(eq(HostConfigSection.HOST_PROPERTIES), any(), eq(existingConfig));

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getCode()).isEqualTo(UpdateError.Code.PERMISSION_DENIED);
    assertThat(response.getError().getMessage()).contains("Section is managed by Config Pusher");
  }

  @Test
  public void updateHostConfig_fullUpdateOnConfigPusherHost_filtersRestrictedSections()
      throws Exception {
    String hostName = "test_host";
    String universe = "google_1p";

    // New incoming config (trying to update everything)
    HostConfig incomingConfig =
        HostConfig.newBuilder()
            .setPermissions(HostPermissions.newBuilder().addHostAdmins("new_admin").build())
            .setDeviceConfigMode(DeviceConfigMode.SHARED)
            .addHostProperties(
                HostProperty.newBuilder().setKey("new_key").setValue("new_val").build())
            .setDeviceDiscovery(
                DeviceDiscoverySettings.newBuilder().addMonitoredDeviceUuids("new_uuid").build())
            .build();

    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setUniverse(universe)
            .setConfig(incomingConfig)
            .setScope(HostConfigUpdateScope.newBuilder().build())
            .build();

    // Old existing config in DB
    LabConfig existingConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setDefaultDeviceConfig(BasicDeviceConfig.newBuilder().addOwner("old_admin").build())
            .setHostProperties(
                HostProperties.newBuilder()
                    .addHostProperty(
                        Lab.HostProperty.newBuilder()
                            .setKey("device_config_mode")
                            .setValue("per_device")
                            .build())
                    .addHostProperty(
                        Lab.HostProperty.newBuilder().setKey("old_key").setValue("old_val").build())
                    .build())
            .build();

    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateLabConfig(eq(hostName), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    // Mock ConfigPusherHelper to restrict hostAdmins, deviceConfigMode, and hostProperties, but NOT
    // deviceDiscovery
    when(configPusherHelper.isSectionRestricted(
            eq(HostConfigSection.HOST_PERMISSIONS), eq(existingConfig)))
        .thenReturn(true);
    when(configPusherHelper.isSectionRestricted(
            eq(HostConfigSection.DEVICE_CONFIG_MODE), eq(existingConfig)))
        .thenReturn(true);
    when(configPusherHelper.isSectionRestricted(
            eq(HostConfigSection.HOST_PROPERTIES), eq(existingConfig)))
        .thenReturn(true);
    when(configPusherHelper.isSectionRestricted(
            eq(HostConfigSection.DEVICE_CONFIG), eq(existingConfig)))
        .thenReturn(true);
    when(configPusherHelper.isSectionRestricted(
            eq(HostConfigSection.DEVICE_DISCOVERY), eq(existingConfig)))
        .thenReturn(false);

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getSuccess()).isTrue();

    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    LabConfig updatedConfig = captor.getValue();

    // Restricted fields must remain unchanged (preserve old values)
    assertThat(updatedConfig.getDefaultDeviceConfig().getOwnerList()).containsExactly("old_admin");

    // host_properties is restricted, so both properties are preserved
    assertThat(updatedConfig.getHostProperties().getHostPropertyList())
        .containsExactly(
            Lab.HostProperty.newBuilder()
                .setKey("device_config_mode")
                .setValue("per_device")
                .build(),
            Lab.HostProperty.newBuilder().setKey("old_key").setValue("old_val").build());

    // Allowed fields must be updated (contain new values)
    assertThat(updatedConfig.getMonitoredDeviceUuidList()).containsExactly("new_uuid");
  }

  @Test
  public void updateHostConfig_hostProperties_preservesDeviceConfigMode() throws Exception {
    String hostName = "test_host";
    String universe = "google_1p";
    HostConfig feConfig =
        HostConfig.newBuilder()
            .addHostProperties(
                HostProperty.newBuilder().setKey("new_key").setValue("new_value").build())
            .build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setScope(createScope("host_properties"))
            .build();

    LabConfig existingConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setHostProperties(
                HostProperties.newBuilder()
                    .addHostProperty(
                        Lab.HostProperty.newBuilder()
                            .setKey("device_config_mode")
                            .setValue("host")
                            .build())
                    .addHostProperty(
                        Lab.HostProperty.newBuilder()
                            .setKey("old_key")
                            .setValue("old_value")
                            .build())
                    .build())
            .build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));

    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getHostProperties().getHostPropertyList())
        .containsExactly(
            Lab.HostProperty.newBuilder().setKey("device_config_mode").setValue("host").build(),
            Lab.HostProperty.newBuilder().setKey("new_key").setValue("new_value").build());
  }

  @Test
  public void updateHostConfig_hostProperties_preservesOmittedConfigPusherProperties()
      throws Exception {
    String hostName = "test_host";
    LabConfig existingConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setHostProperties(
                HostProperties.newBuilder()
                    .addHostProperty(
                        Lab.HostProperty.newBuilder()
                            .setKey("host_config_mode")
                            .setValue("config_pusher"))
                    .addHostProperty(
                        Lab.HostProperty.newBuilder()
                            .setKey("config_pusher_mode")
                            .setValue("SSH_ONLY"))
                    .addHostProperty(
                        Lab.HostProperty.newBuilder().setKey("old_key").setValue("old_value")))
            .build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("host_properties"))
            .setConfig(
                HostConfig.newBuilder()
                    .addHostProperties(
                        HostProperty.newBuilder().setKey("new_key").setValue("new_value")))
            .build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getHostProperties().getHostPropertyList())
        .containsExactly(
            Lab.HostProperty.newBuilder()
                .setKey("host_config_mode")
                .setValue("config_pusher")
                .build(),
            Lab.HostProperty.newBuilder().setKey("config_pusher_mode").setValue("SSH_ONLY").build(),
            Lab.HostProperty.newBuilder().setKey("new_key").setValue("new_value").build());
  }

  @Test
  public void updateHostConfig_hostProperties_replacesExplicitConfigPusherModeWithoutDuplicating()
      throws Exception {
    String hostName = "test_host";
    LabConfig existingConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setHostProperties(
                HostProperties.newBuilder()
                    .addHostProperty(
                        Lab.HostProperty.newBuilder()
                            .setKey("host_config_mode")
                            .setValue("config_pusher"))
                    .addHostProperty(
                        Lab.HostProperty.newBuilder()
                            .setKey("config_pusher_mode")
                            .setValue("DEFAULTT")))
            .build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("host_properties"))
            .setConfig(
                HostConfig.newBuilder()
                    .addHostProperties(
                        HostProperty.newBuilder().setKey("config_pusher_mode").setValue("DEFAULT"))
                    .addHostProperties(
                        HostProperty.newBuilder().setKey("new_key").setValue("new_value")))
            .build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getHostProperties().getHostPropertyList())
        .containsExactly(
            Lab.HostProperty.newBuilder()
                .setKey("host_config_mode")
                .setValue("config_pusher")
                .build(),
            Lab.HostProperty.newBuilder().setKey("config_pusher_mode").setValue("DEFAULT").build(),
            Lab.HostProperty.newBuilder().setKey("new_key").setValue("new_value").build());
  }

  @Test
  public void updateHostConfig_hostProperties_ignoresIncomingDeviceConfigMode() throws Exception {
    String hostName = "test_host";
    LabConfig existingConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setHostProperties(
                HostProperties.newBuilder()
                    .addHostProperty(
                        Lab.HostProperty.newBuilder()
                            .setKey("device_config_mode")
                            .setValue("host")))
            .build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("host_properties"))
            .setConfig(
                HostConfig.newBuilder()
                    .addHostProperties(
                        HostProperty.newBuilder()
                            .setKey("device_config_mode")
                            .setValue("per_device"))
                    .addHostProperties(
                        HostProperty.newBuilder().setKey("new_key").setValue("new_value")))
            .build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getHostProperties().getHostPropertyList())
        .containsExactly(
            Lab.HostProperty.newBuilder().setKey("device_config_mode").setValue("host").build(),
            Lab.HostProperty.newBuilder().setKey("new_key").setValue("new_value").build());
  }

  @Test
  public void updateHostConfig_hostProperties_stripsIncomingDeviceConfigModeOnPerDeviceHost()
      throws Exception {
    String hostName = "test_host";
    LabConfig existingConfig = LabConfig.newBuilder().setHostName(hostName).build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("host_properties"))
            .setConfig(
                HostConfig.newBuilder()
                    .addHostProperties(
                        HostProperty.newBuilder().setKey("device_config_mode").setValue("host"))
                    .addHostProperties(
                        HostProperty.newBuilder().setKey("new_key").setValue("new_value")))
            .build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getHostProperties().getHostPropertyList())
        .containsExactly(
            Lab.HostProperty.newBuilder().setKey("new_key").setValue("new_value").build());
  }

  @Test
  public void updateHostConfig_atsEnvironment_unsupportedSection_fail() throws Exception {
    when(environment.isAts()).thenReturn(true);
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName("test_host")
            .setUniverse("oss")
            .setScope(createScope("host_properties"))
            .build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getMessage())
        .contains("Configuration path 'host_properties' is not supported in the ATS environment.");
  }

  @Test
  public void updateHostConfig_atsEnvironment_allSection_success() throws Exception {
    when(environment.isAts()).thenReturn(true);
    String hostName = "test_host";
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(HostConfigUpdateScope.newBuilder().build())
            .build();

    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                ConfigResult.available(
                    Optional.of(LabConfig.newBuilder().setHostName(hostName).build()))));
    when(configurationProvider.updateLabConfig(eq(hostName), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getSuccess()).isTrue();
  }

  @Test
  public void updateHostConfig_atsEnvironment_deviceConfigModeSection_success() throws Exception {
    when(environment.isAts()).thenReturn(true);
    String hostName = "test_host";
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("device_config_mode"))
            .build();

    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                ConfigResult.available(
                    Optional.of(LabConfig.newBuilder().setHostName(hostName).build()))));
    when(configurationProvider.updateLabConfig(eq(hostName), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getSuccess()).isTrue();
  }

  @Test
  public void updateHostConfig_atsEnvironment_deviceConfigSection_success() throws Exception {
    when(environment.isAts()).thenReturn(true);
    String hostName = "test_host";
    String universe = "oss";
    HostConfig feConfig =
        HostConfig.newBuilder()
            .setDeviceConfig(
                DeviceConfig.newBuilder()
                    .setWifi(WifiConfig.newBuilder().setSsid("new_wifi").build())
                    .setDimensions(
                        DeviceConfig.Dimensions.newBuilder()
                            .addSupported(
                                DeviceDimension.newBuilder()
                                    .setName("dimension_name")
                                    .setValue("new_dimension")
                                    .build())
                            .build())
                    .setPermissions(PermissionInfo.newBuilder().addOwners("new_owner").build())
                    .build())
            .build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setScope(
                createScope(
                    "device_config.permissions",
                    "device_config.wifi",
                    "device_config.dimensions",
                    "device_config.settings"))
            .build();

    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                ConfigResult.available(
                    Optional.of(LabConfig.newBuilder().setHostName(hostName).build()))));
    when(configurationProvider.updateLabConfig(eq(hostName), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    LabConfig updatedConfig = captor.getValue();
    BasicDeviceConfig deviceConfig = updatedConfig.getDefaultDeviceConfig();
    assertThat(deviceConfig.getDefaultWifi().getSsid()).isEqualTo("new_wifi");
    assertThat(deviceConfig.getCompositeDimension().toString()).contains("new_dimension");
    // In ATS, ALL only updates WIFI and DIMENSIONS
    assertThat(deviceConfig.getOwnerList()).isEmpty();
  }

  @Test
  public void updateHostConfig_atsEnvironment_unsupportedDeviceConfigSection_ignored()
      throws Exception {
    when(environment.isAts()).thenReturn(true);
    String hostName = "test_host";
    String universe = "oss";
    HostConfig feConfig =
        HostConfig.newBuilder()
            .setDeviceConfig(
                DeviceConfig.newBuilder()
                    .setPermissions(PermissionInfo.newBuilder().addOwners("new_owner").build())
                    .build())
            .build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setScope(createScope("device_config.permissions"))
            .build();

    LabConfig existingConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setDefaultDeviceConfig(BasicDeviceConfig.newBuilder().addOwner("old_owner").build())
            .build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateLabConfig(eq(hostName), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    LabConfig updatedConfig = captor.getValue();
    // PERMISSIONS is not supported in ATS for DeviceConfig, so it should be ignored (not updated)
    assertThat(updatedConfig.getDefaultDeviceConfig().getOwnerList()).containsExactly("old_owner");
  }

  @Test
  public void updateHostConfig_selfLockout_fail() throws Exception {
    String hostName = "test_host";
    String user = "test_user";
    HostConfig feConfig =
        HostConfig.newBuilder()
            .setPermissions(HostPermissions.newBuilder().addHostAdmins("other_user").build())
            .build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setConfig(feConfig)
            .setScope(createScope("permissions"))
            .build();

    when(groupMembershipProvider.isMemberOfAny(eq(user), any())).thenReturn(immediateFuture(false));

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.of(user)).get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getCode()).isEqualTo(UpdateError.Code.SELF_LOCKOUT_DETECTED);
  }

  @Test
  public void updateHostConfig_selfLockout_allSection_fail() throws Exception {
    String hostName = "test_host";
    String user = "test_user";
    HostConfig feConfig =
        HostConfig.newBuilder()
            .setPermissions(HostPermissions.newBuilder().addHostAdmins("other_user").build())
            .build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setConfig(feConfig)
            .setScope(HostConfigUpdateScope.newBuilder().build())
            .build();

    when(groupMembershipProvider.isMemberOfAny(eq(user), any())).thenReturn(immediateFuture(false));

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.of(user)).get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getCode()).isEqualTo(UpdateError.Code.SELF_LOCKOUT_DETECTED);
  }

  @Test
  public void updateHostConfig_selfLockout_unspecifiedSection_fail() throws Exception {
    String hostName = "test_host";
    String user = "test_user";
    HostConfig feConfig =
        HostConfig.newBuilder()
            .setPermissions(HostPermissions.newBuilder().addHostAdmins("other_user").build())
            .build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setConfig(feConfig)
            .setScope(HostConfigUpdateScope.newBuilder().build())
            .build();

    when(groupMembershipProvider.isMemberOfAny(eq(user), any())).thenReturn(immediateFuture(false));

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.of(user)).get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getCode()).isEqualTo(UpdateError.Code.SELF_LOCKOUT_DETECTED);
  }

  @Test
  public void updateHostConfig_selfLockout_override_success() throws Exception {
    String hostName = "test_host";
    String user = "test_user";
    HostConfig feConfig =
        HostConfig.newBuilder()
            .setPermissions(HostPermissions.newBuilder().addHostAdmins("other_user").build())
            .build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setConfig(feConfig)
            .setScope(createScope("permissions"))
            .setOptions(UpdateOptions.newBuilder().setOverrideSelfLockout(true).build())
            .build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.of(user)).get();

    assertThat(response.getSuccess()).isTrue();
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), any(LabConfig.class), any(UniverseScope.class));
  }

  @Test
  public void updateHostConfig_deviceConfig_mode_success() throws Exception {
    String hostName = "test_host";
    HostConfig feConfig =
        HostConfig.newBuilder().setDeviceConfigMode(DeviceConfigMode.SHARED).build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setConfig(feConfig)
            .setScope(createScope("device_config_mode"))
            .build();

    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), any(UniverseScope.class));
    assertThat(captor.getValue().getHostProperties().getHostPropertyList())
        .contains(
            Lab.HostProperty.newBuilder().setKey("device_config_mode").setValue("host").build());
  }

  @Test
  public void updateHostConfig_deviceDiscovery_success() throws Exception {
    String hostName = "test_host";
    DeviceDiscoverySettings discovery =
        DeviceDiscoverySettings.newBuilder().addMonitoredDeviceUuids("uuid1").build();
    HostConfig feConfig = HostConfig.newBuilder().setDeviceDiscovery(discovery).build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setConfig(feConfig)
            .setScope(createScope("device_discovery"))
            .build();

    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), any(UniverseScope.class));
    assertThat(captor.getValue().getMonitoredDeviceUuidList()).containsExactly("uuid1");
  }

  @Test
  public void updateHostConfig_deviceConfig_stability_success() throws Exception {
    String hostName = "test_host";
    DeviceConfig feDeviceConfig =
        DeviceConfig.newBuilder()
            .setWifi(WifiConfig.getDefaultInstance())
            .setSettings(
                StabilitySettings.newBuilder()
                    .setMaxConsecutiveFail(5)
                    .setMaxConsecutiveTest(10)
                    .build())
            .build();
    HostConfig feConfig = HostConfig.newBuilder().setDeviceConfig(feDeviceConfig).build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setConfig(feConfig)
            .setScope(createScope("device_config.settings"))
            .build();

    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), any(UniverseScope.class));
    assertThat(captor.getValue().getDefaultDeviceConfig().getMaxConsecutiveFail())
        .isEqualTo(Int32Value.of(5));
    assertThat(captor.getValue().getDefaultDeviceConfig().getMaxConsecutiveTest())
        .isEqualTo(Int32Value.of(10));
  }

  @Test
  public void updateHostConfig_deviceConfig_stability_unsetFieldsClearExistingLimits()
      throws Exception {
    String hostName = "test_host";
    LabConfig existingLabConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder()
                    .setMaxConsecutiveFail(Int32Value.of(5))
                    .setMaxConsecutiveTest(Int32Value.of(10))
                    .build())
            .build();
    when(configurationProvider.getLabConfig(eq(hostName), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingLabConfig))));

    DeviceConfig feDeviceConfig =
        DeviceConfig.newBuilder().setSettings(StabilitySettings.getDefaultInstance()).build();
    HostConfig feConfig = HostConfig.newBuilder().setDeviceConfig(feDeviceConfig).build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setConfig(feConfig)
            .setScope(createScope("device_config.settings"))
            .build();

    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), any(UniverseScope.class));
    assertThat(captor.getValue().getDefaultDeviceConfig().hasMaxConsecutiveFail()).isFalse();
    assertThat(captor.getValue().getDefaultDeviceConfig().hasMaxConsecutiveTest()).isFalse();
  }

  @Test
  public void updateHostConfig_deviceConfig_stability_zeroLimitsPreserved() throws Exception {
    String hostName = "test_host";
    DeviceConfig feDeviceConfig =
        DeviceConfig.newBuilder()
            .setSettings(
                StabilitySettings.newBuilder()
                    .setMaxConsecutiveFail(0)
                    .setMaxConsecutiveTest(0)
                    .build())
            .build();
    HostConfig feConfig = HostConfig.newBuilder().setDeviceConfig(feDeviceConfig).build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setConfig(feConfig)
            .setScope(createScope("device_config.settings"))
            .build();

    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), any(UniverseScope.class));
    assertThat(captor.getValue().getDefaultDeviceConfig().hasMaxConsecutiveFail()).isTrue();
    assertThat(captor.getValue().getDefaultDeviceConfig().getMaxConsecutiveFail())
        .isEqualTo(Int32Value.of(0));
    assertThat(captor.getValue().getDefaultDeviceConfig().hasMaxConsecutiveTest()).isTrue();
    assertThat(captor.getValue().getDefaultDeviceConfig().getMaxConsecutiveTest())
        .isEqualTo(Int32Value.of(0));
  }

  @Test
  public void updateHostConfig_deviceConfig_all_nonAts_success() throws Exception {
    when(environment.isAts()).thenReturn(false);
    String hostName = "host";
    LabConfig existingLabConfig =
        LabConfig.newBuilder()
            .setDefaultDeviceConfig(BasicDeviceConfig.newBuilder().addOwner("old_owner").build())
            .build();
    when(configurationProvider.getLabConfig(eq(hostName), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingLabConfig))));

    DeviceConfig feDeviceConfig =
        DeviceConfig.newBuilder()
            .setPermissions(PermissionInfo.newBuilder().addOwners("new_owner").build())
            .setWifi(WifiConfig.newBuilder().setSsid("wifi").build())
            .setSettings(StabilitySettings.newBuilder().setMaxConsecutiveTest(10).build())
            .build();
    HostConfig feConfig = HostConfig.newBuilder().setDeviceConfig(feDeviceConfig).build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setConfig(feConfig)
            .setScope(
                createScope(
                    "device_config.permissions",
                    "device_config.wifi",
                    "device_config.dimensions",
                    "device_config.settings"))
            .build();

    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), any(UniverseScope.class));
    BasicDeviceConfig result = captor.getValue().getDefaultDeviceConfig();
    assertThat(result.getOwnerList()).containsExactly("new_owner");
    assertThat(result.getDefaultWifi().getSsid()).isEqualTo("wifi");
    assertThat(result.getMaxConsecutiveTest().getValue()).isEqualTo(10);
  }

  @Test
  public void updateHostConfig_deviceDiscovery_detailed_success() throws Exception {
    String hostName = "host";
    LabConfig existingLabConfig = LabConfig.getDefaultInstance();
    when(configurationProvider.getLabConfig(eq(hostName), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingLabConfig))));

    DeviceDiscoverySettings discovery =
        DeviceDiscoverySettings.newBuilder()
            .addOverSshDevices(
                DeviceDiscoverySettings.OverSshDevice.newBuilder()
                    .setIpAddress("1.2.3.4")
                    .setUsername("admin")
                    .setPassword("pass")
                    .build())
            .addManekiSpecs(
                ManekiSpec.newBuilder()
                    .setType("android")
                    .setMacAddress("00:11:22:33:44:55")
                    .build())
            .build();
    HostConfig feConfig = HostConfig.newBuilder().setDeviceDiscovery(discovery).build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setConfig(feConfig)
            .setScope(createScope("device_discovery"))
            .build();

    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), any(UniverseScope.class));
    LabConfig result = captor.getValue();
    assertThat(result.getOverSshCount()).isEqualTo(1);
    assertThat(result.getOverSsh(0).getIpAddress()).isEqualTo("1.2.3.4");
    assertThat(
            result
                .getDetectorSpecs()
                .getManekiDetectorSpecs()
                .getManekiAndroidDeviceDiscoverySpecCount())
        .isEqualTo(1);
    assertThat(
            result
                .getDetectorSpecs()
                .getManekiDetectorSpecs()
                .getManekiAndroidDeviceDiscoverySpec(0)
                .getMacAddress())
        .isEqualTo("00:11:22:33:44:55");
  }

  @Test
  public void updateHostConfig_deviceDiscovery_clearManekiSpecs_success() throws Exception {
    String hostName = "host";
    LabConfig existingLabConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setDetectorSpecs(
                DetectorSpecs.newBuilder()
                    .setManekiDetectorSpecs(
                        DetectorSpecs.ManekiDetectorSpecs.newBuilder()
                            .addManekiAndroidDeviceDiscoverySpec(
                                DetectorSpecs.ManekiDetectorSpecs.ManekiAndroidDeviceDiscoverySpec
                                    .newBuilder()
                                    .setMacAddress("00:11:22:33:44:55")
                                    .build())
                            .build())
                    .build())
            .build();
    when(configurationProvider.getLabConfig(eq(hostName), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingLabConfig))));

    DeviceDiscoverySettings discovery = DeviceDiscoverySettings.newBuilder().build();
    HostConfig feConfig = HostConfig.newBuilder().setDeviceDiscovery(discovery).build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setConfig(feConfig)
            .setScope(createScope("device_discovery"))
            .build();

    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), any(UniverseScope.class));
    LabConfig result = captor.getValue();
    assertThat(result.hasDetectorSpecs()).isFalse();
  }

  @Test
  public void updateHostConfig_isSelfLockout_nonPermissionSection_success() throws Exception {
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName("host")
            .setScope(createScope("host_properties"))
            .build();
    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.of("user")).get();
    verify(configurationProvider)
        .updateLabConfig(eq("host"), any(LabConfig.class), any(UniverseScope.class));
  }

  @Test
  public void updateHostConfig_isSelfLockout_userInAdmins_success() throws Exception {
    String user = "user";
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName("host")
            .setScope(createScope("permissions"))
            .setConfig(
                HostConfig.newBuilder()
                    .setPermissions(HostPermissions.newBuilder().addHostAdmins(user).build())
                    .build())
            .build();
    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.of(user)).get();
    verify(configurationProvider)
        .updateLabConfig(eq("host"), any(LabConfig.class), any(UniverseScope.class));
  }

  @Test
  public void updateHostConfig_emptyScope_success() throws Exception {
    String hostName = "host";
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(HostConfigUpdateScope.newBuilder().build())
            .setConfig(
                HostConfig.newBuilder()
                    .setDeviceConfigMode(DeviceConfigMode.SHARED)
                    .addHostProperties(HostProperty.newBuilder().setKey("k").setValue("v").build())
                    .build())
            .build();
    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), any(LabConfig.class), any(UniverseScope.class));
  }

  @Test
  public void updateHostConfig_updateHostPermissions_noPermissionsInConfig_success()
      throws Exception {
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName("host")
            .setScope(createScope("permissions"))
            .setConfig(HostConfig.getDefaultInstance())
            .build();
    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();
    verify(configurationProvider)
        .updateLabConfig(eq("host"), any(LabConfig.class), any(UniverseScope.class));
  }

  @Test
  public void updateHostConfig_deviceConfig_permissions_success() throws Exception {
    when(environment.isAts()).thenReturn(false);
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName("host")
            .setScope(createScope("device_config.permissions"))
            .setConfig(
                HostConfig.newBuilder()
                    .setDeviceConfig(
                        DeviceConfig.newBuilder()
                            .setPermissions(PermissionInfo.newBuilder().addOwners("owner1").build())
                            .build())
                    .build())
            .build();
    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq("host"), captor.capture(), any(UniverseScope.class));
    assertThat(captor.getValue().getDefaultDeviceConfig().getOwnerList()).containsExactly("owner1");
  }

  @Test
  public void updateHostConfig_deviceConfig_wifi_success() throws Exception {
    when(environment.isAts()).thenReturn(false);
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName("host")
            .setScope(createScope("device_config.wifi"))
            .setConfig(
                HostConfig.newBuilder()
                    .setDeviceConfig(
                        DeviceConfig.newBuilder()
                            .setWifi(WifiConfig.newBuilder().setSsid("ssid").build())
                            .build())
                    .build())
            .build();
    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq("host"), captor.capture(), any(UniverseScope.class));
    assertThat(captor.getValue().getDefaultDeviceConfig().getDefaultWifi().getSsid())
        .isEqualTo("ssid");
  }

  @Test
  public void updateHostConfig_deviceConfig_dimensions_success() throws Exception {
    when(environment.isAts()).thenReturn(false);
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName("host")
            .setScope(createScope("device_config.dimensions"))
            .setConfig(
                HostConfig.newBuilder()
                    .setDeviceConfig(
                        DeviceConfig.newBuilder()
                            .setDimensions(
                                DeviceConfig.Dimensions.newBuilder()
                                    .addSupported(
                                        DeviceDimension.newBuilder()
                                            .setName("n")
                                            .setValue("v")
                                            .build())
                                    .build())
                            .build())
                    .build())
            .build();
    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq("host"), captor.capture(), any(UniverseScope.class));
    assertThat(captor.getValue().getDefaultDeviceConfig().getCompositeDimension().toString())
        .contains("v");
  }

  @Test
  public void updateHostConfig_deviceConfigMode_preservesOtherProperties() throws Exception {
    String hostName = "host";
    LabConfig existingLabConfig =
        LabConfig.newBuilder()
            .setHostProperties(
                HostProperties.newBuilder()
                    .addHostProperty(
                        Lab.HostProperty.newBuilder().setKey("other_key").setValue("val").build())
                    .addHostProperty(
                        Lab.HostProperty.newBuilder()
                            .setKey("device_config_mode")
                            .setValue("host")
                            .build())
                    .build())
            .build();
    when(configurationProvider.getLabConfig(eq(hostName), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingLabConfig))));

    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setConfig(HostConfig.newBuilder().setDeviceConfigMode(DeviceConfigMode.SHARED).build())
            .setScope(createScope("device_config_mode"))
            .build();

    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), any(UniverseScope.class));
    assertThat(captor.getValue().getHostProperties().getHostPropertyList())
        .containsExactly(
            Lab.HostProperty.newBuilder().setKey("other_key").setValue("val").build(),
            Lab.HostProperty.newBuilder().setKey("device_config_mode").setValue("host").build());
  }

  @Test
  public void updateHostConfig_deviceConfigMode_toPerDevice_removesProperty() throws Exception {
    String hostName = "host";
    LabConfig existingLabConfig =
        LabConfig.newBuilder()
            .setHostProperties(
                HostProperties.newBuilder()
                    .addHostProperty(
                        Lab.HostProperty.newBuilder()
                            .setKey("device_config_mode")
                            .setValue("host")
                            .build())
                    .build())
            .build();
    when(configurationProvider.getLabConfig(eq(hostName), any(UniverseScope.class)))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingLabConfig))));

    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setConfig(
                HostConfig.newBuilder().setDeviceConfigMode(DeviceConfigMode.PER_DEVICE).build())
            .setScope(createScope("device_config_mode"))
            .build();

    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), any(UniverseScope.class));
    assertThat(captor.getValue().getHostProperties().getHostPropertyList()).isEmpty();
  }

  @Test
  public void updateHostConfig_hostPermissions_syncsToDeviceOwner() throws Exception {
    String hostName = "host";
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("permissions"))
            .setConfig(
                HostConfig.newBuilder()
                    .setPermissions(HostPermissions.newBuilder().addHostAdmins("admin1").build())
                    .build())
            .build();

    updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), any(UniverseScope.class));
    assertThat(captor.getValue().getDefaultDeviceConfig().getOwnerList()).containsExactly("admin1");
  }

  @Test
  public void updateHostConfig_fullUpdate_success() throws Exception {
    String hostName = "test_host";
    String universe = "google_1p";
    HostConfig feConfig =
        HostConfig.newBuilder()
            .setDeviceConfigMode(DeviceConfigMode.SHARED)
            .addHostProperties(HostProperty.newBuilder().setKey("k").setValue("v").build())
            .setDeviceConfig(
                DeviceConfig.newBuilder()
                    .setWifi(WifiConfig.newBuilder().setType("custom").setSsid("w").build())
                    .build())
            .build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setScope(HostConfigUpdateScope.newBuilder().build())
            .build();

    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(
            immediateFuture(
                ConfigResult.available(
                    Optional.of(LabConfig.newBuilder().setHostName(hostName).build()))));
    when(configurationProvider.updateLabConfig(eq(hostName), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    LabConfig updatedConfig = captor.getValue();
    assertThat(updatedConfig.getDefaultDeviceConfig().getDefaultWifi().getSsid()).isEqualTo("w");
  }

  @Test
  public void updateHostConfig_clearWifi_success() throws Exception {
    String hostName = "test_host";
    String universe = "google_1p";
    HostConfig feConfig =
        HostConfig.newBuilder().setDeviceConfig(DeviceConfig.getDefaultInstance()).build();
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setUniverse(universe)
            .setConfig(feConfig)
            .setScope(createScope("device_config.wifi"))
            .build();

    LabConfig existingConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder()
                    .setDefaultWifi(
                        com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig
                            .newBuilder()
                            .setSsid("old_ssid")
                            .build())
                    .build())
            .build();

    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(configurationProvider.updateLabConfig(eq(hostName), any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateVoidFuture());

    UpdateHostConfigResponse response =
        updateHostConfigHandler.updateHostConfig(request, SELF_UNIVERSE, Optional.empty()).get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    LabConfig updatedConfig = captor.getValue();
    assertThat(updatedConfig.getDefaultDeviceConfig().hasDefaultWifi()).isFalse();
  }

  private static HostConfigUpdateScope createScope(String... paths) {
    return HostConfigUpdateScope.newBuilder()
        .setUpdateMask(FieldMask.newBuilder().addAllPaths(ImmutableList.copyOf(paths)).build())
        .build();
  }

  @Test
  public void updateHostConfig_invalidUserError_hostPermissionsScope_returnsTailoredMessage()
      throws Exception {
    String hostName = "test_host";
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("permissions"))
            .build();

    when(configurationProvider.updateLabConfig(eq(hostName), any(), eq(SELF_UNIVERSE)))
        .thenReturn(
            immediateFailedFuture(
                new RuntimeException("Backend error: IAM_SET_DEVICE_POLICY_ERROR")));

    ExecutionException e =
        assertThrows(
            ExecutionException.class,
            () ->
                updateHostConfigHandler
                    .updateHostConfig(request, SELF_UNIVERSE, Optional.empty())
                    .get());

    assertThat(e).hasCauseThat().isInstanceOf(FeServiceException.class);
    FeServiceException fe = (FeServiceException) e.getCause();
    assertThat(fe.getCode()).isEqualTo(Status.Code.INTERNAL);
    assertThat(fe.getMessage())
        .contains("please make sure the provided user IDs in Host Permissions are correct");
  }

  @Test
  public void updateHostConfig_invalidUserError_deviceExecutorsScope_returnsTailoredMessage()
      throws Exception {
    String hostName = "test_host";
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("device_config.permissions"))
            .build();

    when(configurationProvider.updateLabConfig(eq(hostName), any(), eq(SELF_UNIVERSE)))
        .thenReturn(
            immediateFailedFuture(
                new RuntimeException("Backend error: " + "IAM_SET_DEVICE_POLICY_ERROR")));

    ExecutionException e =
        assertThrows(
            ExecutionException.class,
            () ->
                updateHostConfigHandler
                    .updateHostConfig(request, SELF_UNIVERSE, Optional.empty())
                    .get());

    assertThat(e).hasCauseThat().isInstanceOf(FeServiceException.class);
    FeServiceException fe = (FeServiceException) e.getCause();
    assertThat(fe.getCode()).isEqualTo(Status.Code.INTERNAL);
    assertThat(fe.getMessage())
        .contains("please make sure the provided user IDs in Device Executors are correct");
  }

  @Test
  public void updateHostConfig_invalidUserError_allScope_returnsTailoredMessage() throws Exception {
    String hostName = "test_host";
    // Empty scope implies ALL
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(HostConfigUpdateScope.getDefaultInstance())
            .build();

    when(configurationProvider.updateLabConfig(eq(hostName), any(), eq(SELF_UNIVERSE)))
        .thenReturn(
            immediateFailedFuture(
                new RuntimeException(
                    "Backend error: " + "IAM_SET_LAB_DEFAULT_DEVICE_POLICY_ERROR")));

    ExecutionException e =
        assertThrows(
            ExecutionException.class,
            () ->
                updateHostConfigHandler
                    .updateHostConfig(request, SELF_UNIVERSE, Optional.empty())
                    .get());

    assertThat(e).hasCauseThat().isInstanceOf(FeServiceException.class);
    FeServiceException fe = (FeServiceException) e.getCause();
    assertThat(fe.getCode()).isEqualTo(Status.Code.INTERNAL);
    assertThat(fe.getMessage())
        .contains(
            "please make sure the provided user IDs in Host Permissions or Device Executors are"
                + " correct");
  }

  @Test
  public void updateHostConfig_labConfigUnavailable_throwsUnavailable() {
    String hostName = "test_host";
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("host_properties"))
            .setConfig(
                HostConfig.newBuilder()
                    .addHostProperties(
                        HostProperty.newBuilder().setKey("new_key").setValue("new_value")))
            .build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.unavailable()));

    ExecutionException thrown =
        assertThrows(
            ExecutionException.class,
            () ->
                updateHostConfigHandler
                    .updateHostConfig(request, SELF_UNIVERSE, Optional.empty())
                    .get());

    assertThat(thrown).hasCauseThat().isInstanceOf(FeServiceException.class);
    FeServiceException cause = (FeServiceException) thrown.getCause();
    assertThat(cause.getCode()).isEqualTo(Status.Code.UNAVAILABLE);
    assertThat(cause).hasMessageThat().contains(hostName);
    verify(configurationProvider, never()).updateLabConfig(any(), any(), any());
  }

  @Test
  public void updateHostConfig_labConfigUnavailable_withPermissionUpdate_throwsUnavailable() {
    String hostName = "test_host";
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("permissions"))
            .setConfig(
                HostConfig.newBuilder()
                    .setPermissions(HostPermissions.newBuilder().addHostAdmins("other_user")))
            .build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.unavailable()));

    ExecutionException thrown =
        assertThrows(
            ExecutionException.class,
            () ->
                updateHostConfigHandler
                    .updateHostConfig(request, SELF_UNIVERSE, Optional.of("test_user"))
                    .get());

    assertThat(thrown).hasCauseThat().isInstanceOf(FeServiceException.class);
    assertThat(((FeServiceException) thrown.getCause()).getCode())
        .isEqualTo(Status.Code.UNAVAILABLE);
    verify(groupMembershipProvider, never()).isMemberOfAny(anyString(), any());
    verify(configurationProvider, never()).updateLabConfig(any(), any(), any());
  }

  @Test
  public void updateHostConfig_deviceConfigExecutorsOnly_preservesOwnersAndSkipsSelfLockout()
      throws Exception {
    String hostName = "test_host";
    LabConfig existingConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder().addOwner("existing_admin").addExecutor("old_exec"))
            .build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("device_config.permissions.executors"))
            .setConfig(
                HostConfig.newBuilder()
                    .setDeviceConfig(
                        DeviceConfig.newBuilder()
                            .setPermissions(PermissionInfo.newBuilder().addExecutors("new_exec"))))
            .build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler
            .updateHostConfig(request, SELF_UNIVERSE, Optional.of("test_user"))
            .get();

    assertThat(response.getSuccess()).isTrue();
    verify(groupMembershipProvider, never()).isMemberOfAny(anyString(), any());
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getDefaultDeviceConfig().getOwnerList())
        .containsExactly("existing_admin");
    assertThat(captor.getValue().getDefaultDeviceConfig().getExecutorList())
        .containsExactly("new_exec");
  }

  @Test
  public void updateHostConfig_deviceConfigOwnersOnly_preservesExecutors() throws Exception {
    String hostName = "test_host";
    LabConfig existingConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder().addOwner("old_admin").addExecutor("existing_exec"))
            .build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("device_config.permissions.owners"))
            .setConfig(
                HostConfig.newBuilder()
                    .setDeviceConfig(
                        DeviceConfig.newBuilder()
                            .setPermissions(PermissionInfo.newBuilder().addOwners("test_user"))))
            .build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler
            .updateHostConfig(request, SELF_UNIVERSE, Optional.of("test_user"))
            .get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getDefaultDeviceConfig().getOwnerList())
        .containsExactly("test_user");
    assertThat(captor.getValue().getDefaultDeviceConfig().getExecutorList())
        .containsExactly("existing_exec");
  }

  @Test
  public void updateHostConfig_deviceConfigOwnersOnly_selfLockout_fail() throws Exception {
    String hostName = "test_host";
    LabConfig existingConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setDefaultDeviceConfig(BasicDeviceConfig.newBuilder().addOwner("test_user"))
            .build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    when(groupMembershipProvider.isMemberOfAny(eq("test_user"), any()))
        .thenReturn(immediateFuture(false));
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("device_config.permissions.owners"))
            .setConfig(
                HostConfig.newBuilder()
                    .setDeviceConfig(
                        DeviceConfig.newBuilder()
                            .setPermissions(PermissionInfo.newBuilder().addOwners("other_user"))))
            .build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler
            .updateHostConfig(request, SELF_UNIVERSE, Optional.of("test_user"))
            .get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getCode()).isEqualTo(UpdateError.Code.SELF_LOCKOUT_DETECTED);
    verify(configurationProvider, never()).updateLabConfig(any(), any(), any());
  }

  @Test
  public void updateHostConfig_deviceConfigPermissions_unchangedEmptyOwners_skipsSelfLockout()
      throws Exception {
    String hostName = "test_host";
    LabConfig existingConfig = LabConfig.newBuilder().setHostName(hostName).build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("device_config.permissions"))
            .setConfig(
                HostConfig.newBuilder()
                    .setDeviceConfig(
                        DeviceConfig.newBuilder()
                            .setPermissions(PermissionInfo.newBuilder().addExecutors("new_exec"))))
            .build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler
            .updateHostConfig(request, SELF_UNIVERSE, Optional.of("test_user"))
            .get();

    assertThat(response.getSuccess()).isTrue();
    verify(groupMembershipProvider, never()).isMemberOfAny(anyString(), any());
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getDefaultDeviceConfig().getOwnerList()).isEmpty();
    assertThat(captor.getValue().getDefaultDeviceConfig().getExecutorList())
        .containsExactly("new_exec");
  }

  @Test
  public void updateHostConfig_permissionsAndDeviceConfigPermissions_hostAdminsTakesPrecedence()
      throws Exception {
    String hostName = "test_host";
    LabConfig existingConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder().addOwner("stale_admin").addExecutor("old_exec"))
            .build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("permissions", "device_config.permissions"))
            .setConfig(
                HostConfig.newBuilder()
                    .setPermissions(HostPermissions.newBuilder().addHostAdmins("test_user"))
                    .setDeviceConfig(
                        DeviceConfig.newBuilder()
                            .setPermissions(
                                PermissionInfo.newBuilder()
                                    .addOwners("stale_admin")
                                    .addExecutors("new_exec"))))
            .build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler
            .updateHostConfig(request, SELF_UNIVERSE, Optional.of("test_user"))
            .get();

    assertThat(response.getSuccess()).isTrue();
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getDefaultDeviceConfig().getOwnerList())
        .containsExactly("test_user");
    assertThat(captor.getValue().getDefaultDeviceConfig().getExecutorList())
        .containsExactly("new_exec");
  }

  @Test
  public void updateHostConfig_permissionsAndDeviceConfigPermissions_checksHostAdminsForLockout()
      throws Exception {
    String hostName = "test_host";
    when(groupMembershipProvider.isMemberOfAny(eq("test_user"), any()))
        .thenReturn(immediateFuture(false));
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("permissions", "device_config.permissions"))
            .setConfig(
                HostConfig.newBuilder()
                    .setPermissions(HostPermissions.newBuilder().addHostAdmins("other_user"))
                    .setDeviceConfig(
                        DeviceConfig.newBuilder()
                            .setPermissions(PermissionInfo.newBuilder().addOwners("test_user"))))
            .build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler
            .updateHostConfig(request, SELF_UNIVERSE, Optional.of("test_user"))
            .get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getCode()).isEqualTo(UpdateError.Code.SELF_LOCKOUT_DETECTED);
    verify(configurationProvider, never()).updateLabConfig(any(), any(), any());
  }

  @Test
  public void updateHostConfig_permissionsWithoutPayload_skipsSelfLockoutAndPreservesOwners()
      throws Exception {
    String hostName = "test_host";
    LabConfig existingConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setDefaultDeviceConfig(BasicDeviceConfig.newBuilder().addOwner("test_user"))
            .build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("permissions"))
            .setConfig(HostConfig.getDefaultInstance())
            .build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler
            .updateHostConfig(request, SELF_UNIVERSE, Optional.of("test_user"))
            .get();

    assertThat(response.getSuccess()).isTrue();
    verify(groupMembershipProvider, never()).isMemberOfAny(anyString(), any());
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getDefaultDeviceConfig().getOwnerList())
        .containsExactly("test_user");
  }

  @Test
  public void updateHostConfig_fullUpdateWithoutPermissionsPayload_checksDeviceConfigOwners()
      throws Exception {
    String hostName = "test_host";
    when(groupMembershipProvider.isMemberOfAny(eq("test_user"), any()))
        .thenReturn(immediateFuture(false));
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(HostConfigUpdateScope.getDefaultInstance())
            .setConfig(
                HostConfig.newBuilder()
                    .setDeviceConfig(
                        DeviceConfig.newBuilder()
                            .setPermissions(PermissionInfo.newBuilder().addOwners("other_user"))))
            .build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler
            .updateHostConfig(request, SELF_UNIVERSE, Optional.of("test_user"))
            .get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getCode()).isEqualTo(UpdateError.Code.SELF_LOCKOUT_DETECTED);
    verify(configurationProvider, never()).updateLabConfig(any(), any(), any());
  }

  @Test
  public void updateHostConfig_permissionsSubPathRestrictedByConfigPusher_returnsPermissionDenied()
      throws Exception {
    String hostName = "test_host";
    LabConfig existingConfig = LabConfig.newBuilder().setHostName(hostName).build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    doThrow(
            new MobileHarnessException(
                BasicErrorId.NON_MH_EXCEPTION, "Section is managed by Config Pusher"))
        .when(configPusherHelper)
        .validateUpdate(eq(HostConfigSection.HOST_PERMISSIONS), any(), eq(existingConfig));
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("permissions.host_admins"))
            .setConfig(
                HostConfig.newBuilder()
                    .setPermissions(HostPermissions.newBuilder().addHostAdmins("test_user")))
            .build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler
            .updateHostConfig(request, SELF_UNIVERSE, Optional.of("test_user"))
            .get();

    assertThat(response.getSuccess()).isFalse();
    assertThat(response.getError().getCode()).isEqualTo(UpdateError.Code.PERMISSION_DENIED);
    verify(configurationProvider, never()).updateLabConfig(any(), any(), any());
  }

  @Test
  public void updateHostConfig_atsEnvironment_deviceConfigOwnersOnly_ignored() throws Exception {
    when(environment.isAts()).thenReturn(true);
    String hostName = "test_host";
    LabConfig existingConfig =
        LabConfig.newBuilder()
            .setHostName(hostName)
            .setDefaultDeviceConfig(BasicDeviceConfig.newBuilder().addOwner("old_owner"))
            .build();
    when(configurationProvider.getLabConfig(hostName, SELF_UNIVERSE))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingConfig))));
    UpdateHostConfigRequest request =
        UpdateHostConfigRequest.newBuilder()
            .setHostName(hostName)
            .setScope(createScope("device_config.permissions.owners"))
            .setConfig(
                HostConfig.newBuilder()
                    .setDeviceConfig(
                        DeviceConfig.newBuilder()
                            .setPermissions(PermissionInfo.newBuilder().addOwners("other_user"))))
            .build();

    UpdateHostConfigResponse response =
        updateHostConfigHandler
            .updateHostConfig(request, SELF_UNIVERSE, Optional.of("test_user"))
            .get();

    assertThat(response.getSuccess()).isTrue();
    verify(groupMembershipProvider, never()).isMemberOfAny(anyString(), any());
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq(hostName), captor.capture(), eq(SELF_UNIVERSE));
    assertThat(captor.getValue().getDefaultDeviceConfig().getOwnerList())
        .containsExactly("old_owner");
  }
}
