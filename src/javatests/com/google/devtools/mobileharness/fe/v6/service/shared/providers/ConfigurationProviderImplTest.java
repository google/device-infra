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

package com.google.devtools.mobileharness.fe.v6.service.shared.providers;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableMap;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.DeleteGlobalConfigRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.DeleteGlobalConfigResponse;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.GetDeviceConfigsResponse;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.GetGlobalConfigRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.GetGlobalConfigResponse;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.GetLabConfigResponse;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.UpdateDeviceConfigsRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.UpdateDeviceConfigsResponse;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.UpdateGlobalConfigRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.UpdateGlobalConfigResponse;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.UpdateLabConfigRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.UpdateLabConfigResponse;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.UpdateLabConfigsRequest;
import com.google.devtools.mobileharness.api.deviceconfig.proto.DeviceConfigServiceProto.UpdateLabConfigsResponse;
import com.google.devtools.mobileharness.api.deviceconfig.proto.GlobalConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapability;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.service.deviceconfig.rpc.stub.DeviceConfigStub;
import com.google.protobuf.FieldMask;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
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
public final class ConfigurationProviderImplTest {

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Mock private DeviceConfigStub deviceConfigStub;
  @Mock private ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  @Mock private ConfigServiceCapability configServiceCapability;
  @Mock private Environment environment;

  private final ListeningExecutorService executor = newDirectExecutorService();

  private ConfigurationProviderImpl configurationProvider;

  private static final UniverseScope UNIVERSE = new UniverseScope.SelfUniverse();

  @Before
  public void setUp() {
    when(configServiceCapabilityFactory.create(any(UniverseScope.class)))
        .thenReturn(configServiceCapability);
    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(true);
    when(environment.isGoogleInternal()).thenReturn(false);

    configurationProvider =
        new ConfigurationProviderImpl(
            deviceConfigStub, executor, configServiceCapabilityFactory, environment);
  }

  @Test
  public void getDeviceConfig_success() throws Exception {
    DeviceConfig deviceConfig = DeviceConfig.newBuilder().setUuid("device_id").build();
    GetDeviceConfigsResponse response =
        GetDeviceConfigsResponse.newBuilder().addDeviceConfig(deviceConfig).build();
    when(deviceConfigStub.getDeviceConfigsAsync(any(), eq(false)))
        .thenReturn(immediateFuture(response));

    ConfigResult<DeviceConfig> result =
        configurationProvider.getDeviceConfig("device_id", UNIVERSE).get();

    assertThat(result.isAvailable()).isTrue();
    assertThat(result.config()).hasValue(deviceConfig);
  }

  @Test
  public void getLabConfig_success() throws Exception {
    LabConfig labConfig = LabConfig.getDefaultInstance();
    GetLabConfigResponse response =
        GetLabConfigResponse.newBuilder().setLabConfig(labConfig).build();
    when(deviceConfigStub.getLabConfigAsync(any(), eq(false)))
        .thenReturn(immediateFuture(response));

    ConfigResult<LabConfig> result =
        configurationProvider.getLabConfig("host_name", UNIVERSE).get();

    assertThat(result.isAvailable()).isTrue();
    assertThat(result.config()).hasValue(labConfig);
  }

  @Test
  public void getLabConfig_noConfigOnServer_returnsEmptyConfig() throws Exception {
    GetLabConfigResponse response = GetLabConfigResponse.getDefaultInstance();
    when(deviceConfigStub.getLabConfigAsync(any(), eq(false)))
        .thenReturn(immediateFuture(response));

    ConfigResult<LabConfig> result =
        configurationProvider.getLabConfig("host_name", UNIVERSE).get();

    assertThat(result.isAvailable()).isTrue();
    assertThat(result.config()).isEmpty();
  }

  @Test
  public void updateDeviceConfig_success() throws Exception {
    DeviceConfig deviceConfig = DeviceConfig.newBuilder().setUuid("device_id").build();
    UpdateDeviceConfigsResponse response = UpdateDeviceConfigsResponse.getDefaultInstance();
    when(deviceConfigStub.updateDeviceConfigsAsync(any(), eq(false)))
        .thenReturn(immediateFuture(response));

    configurationProvider.updateDeviceConfig("device_id", deviceConfig, UNIVERSE).get();

    ArgumentCaptor<UpdateDeviceConfigsRequest> captor =
        ArgumentCaptor.forClass(UpdateDeviceConfigsRequest.class);
    verify(deviceConfigStub).updateDeviceConfigsAsync(captor.capture(), eq(false));
    assertThat(captor.getValue().getClient()).isEqualTo("mobileharness-fe");
  }

  @Test
  public void updateLabConfig_success() throws Exception {
    LabConfig labConfig = LabConfig.getDefaultInstance();
    UpdateLabConfigResponse response = UpdateLabConfigResponse.getDefaultInstance();
    when(deviceConfigStub.updateLabConfigAsync(any(), eq(false)))
        .thenReturn(immediateFuture(response));

    configurationProvider.updateLabConfig("host_name", labConfig, UNIVERSE).get();

    ArgumentCaptor<UpdateLabConfigRequest> captor =
        ArgumentCaptor.forClass(UpdateLabConfigRequest.class);
    verify(deviceConfigStub).updateLabConfigAsync(captor.capture(), eq(false));
    assertThat(captor.getValue().getClient()).isEqualTo("mobileharness-fe");
  }

  @Test
  public void getDeviceConfig_configServiceUnavailable_returnsUnavailable() throws Exception {
    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(false);

    ConfigResult<DeviceConfig> result =
        configurationProvider.getDeviceConfig("device_id", UNIVERSE).get();

    assertThat(result.isAvailable()).isFalse();
  }

  @Test
  public void getLabConfig_configServiceUnavailable_returnsUnavailable() throws Exception {
    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(false);

    ConfigResult<LabConfig> result =
        configurationProvider.getLabConfig("host_name", UNIVERSE).get();

    assertThat(result.isAvailable()).isFalse();
  }

  @Test
  public void updateDeviceConfig_configServiceUnavailable_returnsVoid() throws Exception {
    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(false);

    assertThat(
            configurationProvider
                .updateDeviceConfig("device_id", DeviceConfig.getDefaultInstance(), UNIVERSE)
                .get())
        .isNull();
  }

  @Test
  public void updateLabConfig_configServiceUnavailable_returnsVoid() throws Exception {
    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(false);

    assertThat(
            configurationProvider
                .updateLabConfig("host_name", LabConfig.getDefaultInstance(), UNIVERSE)
                .get())
        .isNull();
  }

  @Test
  public void updateDeviceConfig_errorMessageInResponse_futureFailsWithException()
      throws Exception {
    String deviceId = "device_id";
    DeviceConfig deviceConfig = DeviceConfig.newBuilder().setUuid(deviceId).build();
    UpdateDeviceConfigsResponse response =
        UpdateDeviceConfigsResponse.newBuilder()
            .putErrorMessage(deviceId, "invalid owner: bad_user")
            .build();
    when(deviceConfigStub.updateDeviceConfigsAsync(any(), eq(false)))
        .thenReturn(immediateFuture(response));

    ExecutionException thrown =
        assertThrows(
            ExecutionException.class,
            () -> configurationProvider.updateDeviceConfig(deviceId, deviceConfig, UNIVERSE).get());

    assertThat(thrown).hasCauseThat().isInstanceOf(IllegalStateException.class);
    assertThat(thrown).hasCauseThat().hasMessageThat().contains(deviceId);
    assertThat(thrown).hasCauseThat().hasMessageThat().contains("invalid owner: bad_user");
  }

  @Test
  public void updateDeviceConfigs_returnsErrorMessageMap() throws Exception {
    DeviceConfig config1 = DeviceConfig.newBuilder().setUuid("dev1").build();
    DeviceConfig config2 = DeviceConfig.newBuilder().setUuid("dev2").build();
    UpdateDeviceConfigsResponse response =
        UpdateDeviceConfigsResponse.newBuilder().putErrorMessage("dev2", "failed to save").build();
    when(deviceConfigStub.updateDeviceConfigsAsync(any(), eq(false)))
        .thenReturn(immediateFuture(response));

    Map<String, String> errors =
        configurationProvider
            .updateDeviceConfigs(ImmutableMap.of("dev1", config1, "dev2", config2), UNIVERSE)
            .get();

    assertThat(errors).containsExactly("dev2", "failed to save");
    ArgumentCaptor<UpdateDeviceConfigsRequest> captor =
        ArgumentCaptor.forClass(UpdateDeviceConfigsRequest.class);
    verify(deviceConfigStub).updateDeviceConfigsAsync(captor.capture(), eq(false));
    assertThat(captor.getValue().getDeviceLocatorConfigList()).hasSize(2);
    assertThat(captor.getValue().getClient()).isEqualTo("mobileharness-fe");
  }

  @Test
  public void updateDeviceConfigs_emptyOrUnavailable_returnsEmptyMap() throws Exception {
    assertThat(configurationProvider.updateDeviceConfigs(ImmutableMap.of(), UNIVERSE).get())
        .isEmpty();

    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(false);
    DeviceConfig config1 = DeviceConfig.newBuilder().setUuid("dev1").build();
    assertThat(
            configurationProvider
                .updateDeviceConfigs(ImmutableMap.of("dev1", config1), UNIVERSE)
                .get())
        .isEmpty();
  }

  @Test
  public void googleInternalWrites_propagateClientRpcAuthorityAndChunkLargeBatches()
      throws Exception {
    when(environment.isGoogleInternal()).thenReturn(true);
    ConfigurationProviderImpl internalProvider =
        new ConfigurationProviderImpl(
            deviceConfigStub, executor, configServiceCapabilityFactory, environment);

    int totalDevices = ConfigurationProviderImpl.MAX_UPDATE_BATCH_SIZE + 5;
    Map<String, DeviceConfig> largeBatch = new LinkedHashMap<>();
    for (int i = 0; i < totalDevices; i++) {
      String id = "dev" + i;
      largeBatch.put(id, DeviceConfig.newBuilder().setUuid(id).build());
    }
    when(deviceConfigStub.updateDeviceConfigsAsync(any(), eq(true)))
        .thenAnswer(invocation -> {
          UpdateDeviceConfigsRequest req = invocation.getArgument(0);
          UpdateDeviceConfigsResponse.Builder builder = UpdateDeviceConfigsResponse.newBuilder();
          if (req.getDeviceLocatorConfigCount() == 5) {
            builder.putErrorMessage("dev104", "second chunk failure");
          }
          return immediateFuture(builder.build());
        });
    when(deviceConfigStub.updateLabConfigAsync(any(), eq(true)))
        .thenReturn(immediateFuture(UpdateLabConfigResponse.getDefaultInstance()));

    Map<String, String> errors = internalProvider.updateDeviceConfigs(largeBatch, UNIVERSE).get();
    internalProvider.updateLabConfig("host1", LabConfig.getDefaultInstance(), UNIVERSE).get();

    assertThat(errors).containsExactly("dev104", "second chunk failure");
    ArgumentCaptor<UpdateDeviceConfigsRequest> captor =
        ArgumentCaptor.forClass(UpdateDeviceConfigsRequest.class);
    verify(deviceConfigStub, times(2)).updateDeviceConfigsAsync(captor.capture(), eq(true));
    assertThat(captor.getAllValues().get(0).getDeviceLocatorConfigCount())
        .isEqualTo(ConfigurationProviderImpl.MAX_UPDATE_BATCH_SIZE);
    assertThat(captor.getAllValues().get(1).getDeviceLocatorConfigCount()).isEqualTo(5);
    verify(deviceConfigStub).updateLabConfigAsync(any(), eq(true));
  }

  @Test
  public void updateDeviceConfigs_chunkRpcFailure_preservesEarlierAndContinuesLaterChunks()
      throws Exception {
    int chunkSize = ConfigurationProviderImpl.MAX_UPDATE_BATCH_SIZE;
    int totalDevices = 2 * chunkSize + 3;
    Map<String, DeviceConfig> largeBatch = new LinkedHashMap<>();
    for (int i = 0; i < totalDevices; i++) {
      String id = "dev" + i;
      largeBatch.put(id, DeviceConfig.newBuilder().setUuid(id).build());
    }
    when(deviceConfigStub.updateDeviceConfigsAsync(any(), eq(false)))
        .thenAnswer(invocation -> {
          UpdateDeviceConfigsRequest req = invocation.getArgument(0);
          String firstUuid = req.getDeviceLocatorConfig(0).getDeviceLocator().getDeviceUuid();
          if (firstUuid.equals("dev" + chunkSize)) {
            return immediateFailedFuture(new RuntimeException("chunk 2 deadline exceeded"));
          }
          if (firstUuid.equals("dev0")) {
            return immediateFuture(
                UpdateDeviceConfigsResponse.newBuilder()
                    .putErrorMessage("dev0", "chunk 1 validation error")
                    .build());
          }
          return immediateFuture(
              UpdateDeviceConfigsResponse.newBuilder()
                  .putErrorMessage("dev" + (2 * chunkSize + 2), "chunk 3 storage error")
                  .build());
        });

    Map<String, String> errors =
        configurationProvider.updateDeviceConfigs(largeBatch, UNIVERSE).get();

    verify(deviceConfigStub, times(3)).updateDeviceConfigsAsync(any(), eq(false));
    Map<String, String> expectedErrors = new LinkedHashMap<>();
    expectedErrors.put("dev0", "chunk 1 validation error");
    for (int i = chunkSize; i < 2 * chunkSize; i++) {
      expectedErrors.put("dev" + i, "chunk 2 deadline exceeded");
    }
    expectedErrors.put("dev" + (2 * chunkSize + 2), "chunk 3 storage error");
    assertThat(errors).containsExactlyEntriesIn(expectedErrors);
  }

  @Test
  public void updateLabConfigs_emptyOrUnavailable_returnsEmptyMap() throws Exception {
    FieldMask mask = FieldMask.newBuilder().addPaths("host_properties").build();
    assertThat(configurationProvider.updateLabConfigs(ImmutableMap.of(), mask, UNIVERSE).get())
        .isEmpty();

    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(false);
    assertThat(
            configurationProvider
                .updateLabConfigs(
                    ImmutableMap.of("host1", LabConfig.getDefaultInstance()), mask, UNIVERSE)
                .get())
        .isEmpty();
    verifyNoInteractions(deviceConfigStub);
  }

  @Test
  public void updateLabConfigs_googleInternal_chunksSetsHostNameMaskAndAuthority()
      throws Exception {
    when(environment.isGoogleInternal()).thenReturn(true);
    ConfigurationProviderImpl internalProvider =
        new ConfigurationProviderImpl(
            deviceConfigStub, executor, configServiceCapabilityFactory, environment);

    int totalHosts = ConfigurationProviderImpl.MAX_UPDATE_BATCH_SIZE + 5;
    Map<String, LabConfig> largeBatch = new LinkedHashMap<>();
    for (int i = 0; i < totalHosts; i++) {
      largeBatch.put("host" + i, LabConfig.newBuilder().setHostName("stale").build());
    }
    FieldMask mask = FieldMask.newBuilder().addPaths("default_device_config.owner").build();
    when(deviceConfigStub.updateLabConfigsAsync(any(), eq(true)))
        .thenAnswer(invocation -> {
          UpdateLabConfigsRequest req = invocation.getArgument(0);
          UpdateLabConfigsResponse.Builder builder = UpdateLabConfigsResponse.newBuilder();
          if (req.getLabConfigCount() == 5) {
            builder.putErrorMessage("host104", "second chunk failure");
          }
          return immediateFuture(builder.build());
        });

    Map<String, String> errors =
        internalProvider.updateLabConfigs(largeBatch, mask, UNIVERSE).get();

    assertThat(errors).containsExactly("host104", "second chunk failure");
    ArgumentCaptor<UpdateLabConfigsRequest> captor =
        ArgumentCaptor.forClass(UpdateLabConfigsRequest.class);
    verify(deviceConfigStub, times(2)).updateLabConfigsAsync(captor.capture(), eq(true));
    UpdateLabConfigsRequest first = captor.getAllValues().get(0);
    UpdateLabConfigsRequest second = captor.getAllValues().get(1);
    assertThat(first.getLabConfigCount())
        .isEqualTo(ConfigurationProviderImpl.MAX_UPDATE_BATCH_SIZE);
    assertThat(first.getLabConfig(0).getHostName()).isEqualTo("host0");
    assertThat(first.getClient()).isEqualTo("mobileharness-fe");
    assertThat(first.getUpdateMask()).isEqualTo(mask);
    assertThat(second.getLabConfigCount()).isEqualTo(5);
    assertThat(second.getLabConfig(4).getHostName()).isEqualTo("host104");
    assertThat(second.getUpdateMask()).isEqualTo(mask);
  }

  @Test
  public void updateLabConfigs_emptyMask_omitsUpdateMask() throws Exception {
    when(deviceConfigStub.updateLabConfigsAsync(any(), eq(false)))
        .thenReturn(immediateFuture(UpdateLabConfigsResponse.getDefaultInstance()));

    Map<String, String> errors =
        configurationProvider
            .updateLabConfigs(
                ImmutableMap.of("host1", LabConfig.getDefaultInstance()),
                FieldMask.getDefaultInstance(),
                UNIVERSE)
            .get();

    assertThat(errors).isEmpty();
    ArgumentCaptor<UpdateLabConfigsRequest> captor =
        ArgumentCaptor.forClass(UpdateLabConfigsRequest.class);
    verify(deviceConfigStub).updateLabConfigsAsync(captor.capture(), eq(false));
    assertThat(captor.getValue().hasUpdateMask()).isFalse();
    assertThat(captor.getValue().getLabConfig(0).getHostName()).isEqualTo("host1");
  }

  @Test
  public void updateLabConfigs_chunkRpcFailure_preservesEarlierAndContinuesLaterChunks()
      throws Exception {
    int chunkSize = ConfigurationProviderImpl.MAX_UPDATE_BATCH_SIZE;
    int totalHosts = 2 * chunkSize + 3;
    Map<String, LabConfig> largeBatch = new LinkedHashMap<>();
    for (int i = 0; i < totalHosts; i++) {
      largeBatch.put("host" + i, LabConfig.getDefaultInstance());
    }
    when(deviceConfigStub.updateLabConfigsAsync(any(), eq(false)))
        .thenAnswer(invocation -> {
          UpdateLabConfigsRequest req = invocation.getArgument(0);
          String firstHost = req.getLabConfig(0).getHostName();
          if (firstHost.equals("host" + chunkSize)) {
            return immediateFailedFuture(new RuntimeException("chunk 2 deadline exceeded"));
          }
          if (firstHost.equals("host0")) {
            return immediateFuture(
                UpdateLabConfigsResponse.newBuilder()
                    .putErrorMessage("host0", "chunk 1 validation error")
                    .build());
          }
          return immediateFuture(
              UpdateLabConfigsResponse.newBuilder()
                  .putErrorMessage("host" + (2 * chunkSize + 2), "chunk 3 storage error")
                  .build());
        });

    Map<String, String> errors =
        configurationProvider
            .updateLabConfigs(
                largeBatch, FieldMask.newBuilder().addPaths("host_properties").build(), UNIVERSE)
            .get();

    verify(deviceConfigStub, times(3)).updateLabConfigsAsync(any(), eq(false));
    Map<String, String> expectedErrors = new LinkedHashMap<>();
    expectedErrors.put("host0", "chunk 1 validation error");
    for (int i = chunkSize; i < 2 * chunkSize; i++) {
      expectedErrors.put("host" + i, "chunk 2 deadline exceeded");
    }
    expectedErrors.put("host" + (2 * chunkSize + 2), "chunk 3 storage error");
    assertThat(errors).containsExactlyEntriesIn(expectedErrors);
  }

  @Test
  public void getGlobalConfig_success() throws Exception {
    GlobalConfig globalConfig = GlobalConfig.getDefaultInstance();
    when(deviceConfigStub.getGlobalConfigAsync(GetGlobalConfigRequest.getDefaultInstance(), false))
        .thenReturn(
            immediateFuture(
                GetGlobalConfigResponse.newBuilder().setGlobalConfig(globalConfig).build()));

    ConfigResult<GlobalConfig> result = configurationProvider.getGlobalConfig(UNIVERSE).get();

    assertThat(result.isAvailable()).isTrue();
    assertThat(result.config()).hasValue(globalConfig);
  }

  @Test
  public void getGlobalConfig_absentOrUnavailable() throws Exception {
    when(deviceConfigStub.getGlobalConfigAsync(GetGlobalConfigRequest.getDefaultInstance(), false))
        .thenReturn(immediateFuture(GetGlobalConfigResponse.getDefaultInstance()));

    ConfigResult<GlobalConfig> emptyResult = configurationProvider.getGlobalConfig(UNIVERSE).get();
    assertThat(emptyResult.isAvailable()).isTrue();
    assertThat(emptyResult.config()).isEmpty();

    when(configServiceCapability.isConfigServiceAvailable()).thenReturn(false);
    ConfigResult<GlobalConfig> unavailable = configurationProvider.getGlobalConfig(UNIVERSE).get();
    assertThat(unavailable.isAvailable()).isFalse();
  }

  @Test
  public void updateAndDeleteGlobalConfig_success() throws Exception {
    GlobalConfig globalConfig = GlobalConfig.getDefaultInstance();
    when(deviceConfigStub.updateGlobalConfigAsync(any(), eq(false)))
        .thenReturn(immediateFuture(UpdateGlobalConfigResponse.getDefaultInstance()));
    when(deviceConfigStub.deleteGlobalConfigAsync(
            DeleteGlobalConfigRequest.getDefaultInstance(), false))
        .thenReturn(immediateFuture(DeleteGlobalConfigResponse.getDefaultInstance()));

    configurationProvider.updateGlobalConfig(globalConfig, UNIVERSE).get();
    configurationProvider.deleteGlobalConfig(UNIVERSE).get();

    ArgumentCaptor<UpdateGlobalConfigRequest> captor =
        ArgumentCaptor.forClass(UpdateGlobalConfigRequest.class);
    verify(deviceConfigStub).updateGlobalConfigAsync(captor.capture(), eq(false));
    assertThat(captor.getValue().getGlobalConfig()).isEqualTo(globalConfig);
    assertThat(captor.getValue().getClient()).isEqualTo("mobileharness-fe");
    verify(deviceConfigStub)
        .deleteGlobalConfigAsync(DeleteGlobalConfigRequest.getDefaultInstance(), false);
  }
}
