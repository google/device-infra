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

package com.google.devtools.mobileharness.fe.v6.service.config.ats;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.Futures.immediateVoidFuture;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableMap;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.GlobalConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperties;
import com.google.devtools.mobileharness.api.model.proto.Lab.HostProperty;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabLocator;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceList;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult.LabView;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.FakeBatchFleet;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigPusherHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapability;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.config.util.NoOpConfigPusherHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.util.OssBatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ApplyDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ApplyDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsCandidateDimensionKey;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsDeviceConfigTemplate;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsTemplateApplyDeviceEntry;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsTemplateDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.AtsTemplateDimensionChange;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfigChangeStatus;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewDeviceConfigTemplateApplyRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewDeviceConfigTemplateApplyResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceConfigTemplateResponse;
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
import com.google.protobuf.Int32Value;
import io.grpc.Status;
import java.util.Map;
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
public final class AtsDeviceConfigTemplateHandlerTest {

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Bind @Mock private LabInfoProvider labInfoProvider;
  @Bind @Mock private ConfigurationProvider configurationProvider;
  @Bind @Mock private ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  @Bind @Mock private IamPermissionChecker iamPermissionChecker;
  @Bind @Mock private Environment environment;
  @Mock private ConfigServiceCapability configServiceCapability;

  @Bind private final ConfigPusherHelper configPusherHelper = new NoOpConfigPusherHelper();
  @Bind private final BatchDeviceConfigPolicy policy = new OssBatchDeviceConfigPolicy();
  @Bind private final ListeningExecutorService executor = newDirectExecutorService();

  @Inject private AtsDeviceConfigTemplateHandler handler;

  private FakeBatchFleet fleet;

  @Before
  public void setUp() {
    when(configServiceCapabilityFactory.create(any(UniverseScope.class)))
        .thenReturn(configServiceCapability);
    when(environment.isGoogleInternal()).thenReturn(false);
    when(environment.isAts()).thenReturn(true);
    when(iamPermissionChecker.canConfigDevice(any(), any(), any()))
        .thenReturn(immediateFuture(true));
    when(configurationProvider.getGlobalConfig(UniverseScope.SELF))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.empty())));
    when(configurationProvider.updateGlobalConfig(any(), eq(UniverseScope.SELF)))
        .thenReturn(immediateVoidFuture());
    when(configurationProvider.deleteGlobalConfig(UniverseScope.SELF))
        .thenReturn(immediateVoidFuture());

    fleet =
        new FakeBatchFleet(
                labInfoProvider, configurationProvider, iamPermissionChecker, UniverseScope.SELF)
            .install();

    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
  }

  @Test
  public void getDeviceConfigTemplate_returnsTemplateCandidatesBlockedNamesAndDifferingCounts()
      throws Exception {
    GlobalConfig savedGlobal =
        GlobalConfig.newBuilder()
            .setDeviceConfigTemplate(
                BasicDeviceConfig.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dim("recovery", "test_harness"))
                            .addSupportedDimension(dim("skip_suw_app", "app1"))
                            .addSupportedDimension(dim("skip_suw_app", "app2"))
                            .addSupportedDimension(dim("subdevice_dimensions", "ignored"))
                            .addRequiredDimension(dim("pool", "shared"))))
            .build();
    when(configurationProvider.getGlobalConfig(UniverseScope.SELF))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(savedGlobal))));

    DeviceConfig d1Config =
        deviceConfig(
            "dev-1",
            DeviceCompositeDimension.newBuilder()
                .addSupportedDimension(dim("recovery", "test_harness"))
                .addSupportedDimension(dim("skip_suw_app", "app2"))
                .addSupportedDimension(dim("skip_suw_app", "app1"))
                .addRequiredDimension(dim("pool", "shared"))
                .build());
    DeviceConfig d2Config =
        deviceConfig(
            "dev-2",
            DeviceCompositeDimension.newBuilder()
                .addSupportedDimension(dim("recovery", "test_harness"))
                .addSupportedDimension(dim("skip_suw_app", "app1"))
                .addSupportedDimension(dim("custom_rack", "r1"))
                .addRequiredDimension(dim("pool", "special"))
                .build());
    fleet.addDevice("dev-1", "host-a", Optional.of(d1Config));
    fleet.addDevice("dev-2", "host-a", Optional.of(d2Config));
    fleet.addDevice("dev-3", "host-b", Optional.empty());
    fleet.setFleetQueryResponse(
        labViewResponse(labData("host-a", "dev-1", "dev-2"), labData("host-b", "dev-3")));

    GetDeviceConfigTemplateResponse response =
        handler.getDeviceConfigTemplate(GetDeviceConfigTemplateRequest.getDefaultInstance()).get();

    assertThat(response.getDeviceCount()).isEqualTo(3);
    assertThat(response.getDifferingDeviceCount()).isEqualTo(2);
    assertThat(response.getDeviceConfigTemplate().getDimensionsList())
        .containsExactly(
            AtsTemplateDimension.newBuilder()
                .setName("recovery")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .addValues("test_harness")
                .setDifferingDeviceCount(1)
                .build(),
            AtsTemplateDimension.newBuilder()
                .setName("skip_suw_app")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .addValues("app1")
                .addValues("app2")
                .setDifferingDeviceCount(2)
                .build(),
            AtsTemplateDimension.newBuilder()
                .setName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .addValues("shared")
                .setDifferingDeviceCount(2)
                .build())
        .inOrder();
    assertThat(response.getCuratedDimensionsList()).hasSize(4);
    assertThat(response.getSystemDimensionNamesList()).contains("model");
    assertThat(response.getSystemDimensionNamesList()).contains("subdevice_dimensions");
    assertThat(response.getCandidateKeysList())
        .containsAtLeast(
            AtsCandidateDimensionKey.newBuilder()
                .setDimensionName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .setDeviceCount(2)
                .build(),
            AtsCandidateDimensionKey.newBuilder()
                .setDimensionName("custom_rack")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .setDeviceCount(1)
                .build());
  }

  @Test
  public void updateDeviceConfigTemplate_savesComputesChangesAndPreservesNonDimensionFields()
      throws Exception {
    GlobalConfig existingGlobal =
        GlobalConfig.newBuilder()
            .setDeviceConfigTemplate(
                BasicDeviceConfig.newBuilder()
                    .setMaxConsecutiveTest(Int32Value.of(5))
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dim("recovery", "test_harness"))
                            .addSupportedDimension(dim("skip_suw_app", "app1"))
                            .addRequiredDimension(dim("pool", "old_pool"))))
            .build();
    when(configurationProvider.getGlobalConfig(UniverseScope.SELF))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingGlobal))));

    fleet.addDevice(
        "dev-1",
        "host-a",
        Optional.of(
            deviceConfig(
                "dev-1",
                DeviceCompositeDimension.newBuilder()
                    .addSupportedDimension(dim("recovery", "test_harness"))
                    .addSupportedDimension(dim("skip_suw_app", "app1"))
                    .addRequiredDimension(dim("pool", "old_pool"))
                    .build())));
    fleet.addDevice(
        "dev-2",
        "host-a",
        Optional.of(
            deviceConfig(
                "dev-2",
                DeviceCompositeDimension.newBuilder()
                    .addSupportedDimension(dim("recovery", "test_harness"))
                    .addSupportedDimension(dim("skip_suw_app", "app1"))
                    .addSupportedDimension(dim("skip_suw_app", "app2"))
                    .addRequiredDimension(dim("rack", "r1"))
                    .build())));
    fleet.setFleetQueryResponse(labViewResponse(labData("host-a", "dev-1", "dev-2")));

    UpdateDeviceConfigTemplateRequest request =
        UpdateDeviceConfigTemplateRequest.newBuilder()
            .setDeviceConfigTemplate(
                AtsDeviceConfigTemplate.newBuilder()
                    // Unchanged key (same canonical values)
                    .addDimensions(
                        AtsTemplateDimension.newBuilder()
                            .setName("recovery")
                            .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                            .addValues("test_harness"))
                    // Modified key
                    .addDimensions(
                        AtsTemplateDimension.newBuilder()
                            .setName("skip_suw_app")
                            .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                            .addValues("app1")
                            .addValues("app2"))
                    // Added key (pool is omitted -> removed)
                    .addDimensions(
                        AtsTemplateDimension.newBuilder()
                            .setName("rack")
                            .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                            .addValues("r1")))
            .build();

    UpdateDeviceConfigTemplateResponse response = handler.updateDeviceConfigTemplate(request).get();

    ArgumentCaptor<GlobalConfig> savedCaptor = ArgumentCaptor.forClass(GlobalConfig.class);
    verify(configurationProvider).updateGlobalConfig(savedCaptor.capture(), eq(UniverseScope.SELF));
    verify(configurationProvider, never()).deleteGlobalConfig(any());
    assertThat(savedCaptor.getValue().getDeviceConfigTemplate().getMaxConsecutiveTest().getValue())
        .isEqualTo(5);

    assertThat(response.getChangesList())
        .containsExactly(
            AtsTemplateDimensionChange.newBuilder()
                .setName("skip_suw_app")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .addPreviousValues("app1")
                .addValues("app1")
                .addValues("app2")
                .build(),
            AtsTemplateDimensionChange.newBuilder()
                .setName("rack")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .addValues("r1")
                .build(),
            AtsTemplateDimensionChange.newBuilder()
                .setName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .addPreviousValues("old_pool")
                .build())
        .inOrder();
    assertThat(response.getChangeDifferingDeviceCount()).isEqualTo(1);
    assertThat(response.getDifferingDeviceCount()).isEqualTo(1);
  }

  @Test
  public void updateDeviceConfigTemplate_emptyDimensionsWithoutOtherFields_deletesGlobalConfig()
      throws Exception {
    GlobalConfig existingGlobal =
        GlobalConfig.newBuilder()
            .setDeviceConfigTemplate(
                BasicDeviceConfig.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dim("recovery", "test_harness"))))
            .build();
    when(configurationProvider.getGlobalConfig(UniverseScope.SELF))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingGlobal))));
    fleet.setFleetQueryResponse(labViewResponse());

    UpdateDeviceConfigTemplateResponse response =
        handler
            .updateDeviceConfigTemplate(UpdateDeviceConfigTemplateRequest.getDefaultInstance())
            .get();

    verify(configurationProvider).deleteGlobalConfig(UniverseScope.SELF);
    verify(configurationProvider, never()).updateGlobalConfig(any(), any());
    assertThat(response.getDeviceConfigTemplate().getDimensionsList()).isEmpty();
    assertThat(response.getChangesList())
        .containsExactly(
            AtsTemplateDimensionChange.newBuilder()
                .setName("recovery")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .addPreviousValues("test_harness")
                .build());
  }

  @Test
  public void updateDeviceConfigTemplate_rejectsInvalidKeysAndReservedValues() {
    UpdateDeviceConfigTemplateRequest subdeviceReq =
        UpdateDeviceConfigTemplateRequest.newBuilder()
            .setDeviceConfigTemplate(
                AtsDeviceConfigTemplate.newBuilder()
                    .addDimensions(
                        AtsTemplateDimension.newBuilder()
                            .setName("subdevice_dimensions")
                            .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                            .addValues("x")))
            .build();
    ExecutionException subdeviceErr =
        assertThrows(
            ExecutionException.class, () -> handler.updateDeviceConfigTemplate(subdeviceReq).get());
    assertThat(((FeServiceException) subdeviceErr.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);

    UpdateDeviceConfigTemplateRequest reservedValueReq =
        UpdateDeviceConfigTemplateRequest.newBuilder()
            .setDeviceConfigTemplate(
                AtsDeviceConfigTemplate.newBuilder()
                    .addDimensions(
                        AtsTemplateDimension.newBuilder()
                            .setName("pool")
                            .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                            .addValues("regex:.*")))
            .build();
    ExecutionException reservedErr =
        assertThrows(
            ExecutionException.class,
            () -> handler.updateDeviceConfigTemplate(reservedValueReq).get());
    assertThat(((FeServiceException) reservedErr.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);
  }

  @Test
  public void previewDeviceConfigTemplateApply_classifiesPreselectionAndDifferingOnly()
      throws Exception {
    // dev-1 still matches previous template -> WILL_UPDATE, preselected=true
    fleet.addDevice(
        "dev-1",
        "host-a",
        Optional.of(
            deviceConfig(
                "dev-1",
                DeviceCompositeDimension.newBuilder()
                    .addRequiredDimension(dim("pool", "old_pool"))
                    .build())));
    // dev-2 has custom value -> WILL_UPDATE, preselected=false
    fleet.addDevice(
        "dev-2",
        "host-a",
        Optional.of(
            deviceConfig(
                "dev-2",
                DeviceCompositeDimension.newBuilder()
                    .addRequiredDimension(dim("pool", "custom"))
                    .build())));
    // dev-3 already matches target -> ALREADY_MATCHES
    fleet.addDevice(
        "dev-3",
        "host-a",
        Optional.of(
            deviceConfig(
                "dev-3",
                DeviceCompositeDimension.newBuilder()
                    .addRequiredDimension(dim("pool", "new_pool"))
                    .build())));
    // dev-4 on host-managed host -> READ_ONLY
    fleet.addDevice("dev-4", "host-shared", Optional.empty());
    fleet.setLabConfig(
        "host-shared",
        LabConfig.newBuilder()
            .setHostName("host-shared")
            .setHostProperties(
                HostProperties.newBuilder()
                    .addHostProperty(
                        HostProperty.newBuilder().setKey("device_config_mode").setValue("host")))
            .build());
    fleet.setFleetQueryResponse(
        labViewResponse(
            labData("host-a", "dev-1", "dev-2", "dev-3"), labData("host-shared", "dev-4")));

    AtsTemplateDimensionChange change =
        AtsTemplateDimensionChange.newBuilder()
            .setName("pool")
            .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
            .addPreviousValues("old_pool")
            .addValues("new_pool")
            .build();

    PreviewDeviceConfigTemplateApplyResponse postSave =
        handler
            .previewDeviceConfigTemplateApply(
                PreviewDeviceConfigTemplateApplyRequest.newBuilder()
                    .addChanges(change)
                    .setDifferingOnly(false)
                    .build())
            .get();

    assertThat(postSave.getWillUpdateCount()).isEqualTo(2);
    assertThat(postSave.getPreselectedCount()).isEqualTo(1);
    assertThat(postSave.getAlreadyMatchesCount()).isEqualTo(1);
    assertThat(postSave.getReadOnlyCount()).isEqualTo(1);
    assertThat(postSave.getDevicesList()).hasSize(4);
    assertThat(postSave.getDevices(0).getPreselected()).isTrue();
    assertThat(postSave.getDevices(1).getPreselected()).isFalse();
    assertThat(postSave.getDevices(2).getStatus())
        .isEqualTo(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES);
    assertThat(postSave.getDevices(3).getStatus())
        .isEqualTo(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY);

    PreviewDeviceConfigTemplateApplyResponse overview =
        handler
            .previewDeviceConfigTemplateApply(
                PreviewDeviceConfigTemplateApplyRequest.newBuilder()
                    .addChanges(change)
                    .setDifferingOnly(true)
                    .build())
            .get();

    assertThat(overview.getWillUpdateCount()).isEqualTo(2);
    assertThat(overview.getPreselectedCount()).isEqualTo(0);
    assertThat(overview.getAlreadyMatchesCount()).isEqualTo(1);
    assertThat(overview.getDevicesList().stream().map(AtsTemplateApplyDeviceEntry::getDeviceId))
        .containsExactly("dev-1", "dev-2", "dev-4")
        .inOrder();
    assertThat(
            overview.getDevicesList().stream()
                .noneMatch(AtsTemplateApplyDeviceEntry::getPreselected))
        .isTrue();
  }

  @Test
  // ArgumentCaptor requires raw Map.class; verifies legacy default_wifi is preserved.
  @SuppressWarnings({"unchecked", "deprecation"})
  public void applyDeviceConfigTemplate_updatesChangedKeysAndPreservesUnrelatedFields()
      throws Exception {
    DeviceConfig dev1 =
        DeviceConfig.newBuilder()
            .setUuid("dev-1")
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .setDefaultWifi(WifiConfig.newBuilder().setSsid("LabWifi"))
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dim("recovery", "old"))
                            .addSupportedDimension(dim("keep_me", "yes"))
                            .addSupportedDimension(dim("subdevice_dimensions", "sub1"))
                            .addRequiredDimension(dim("drop_me", "bye"))))
            .build();
    fleet.addDevice("dev-1", "host-a", Optional.of(dev1));
    fleet.setFleetQueryResponse(labViewResponse(labData("host-a", "dev-1")));
    when(configurationProvider.updateDeviceConfigs(anyMap(), eq(UniverseScope.SELF)))
        .thenReturn(immediateFuture(ImmutableMap.of()));

    ApplyDeviceConfigTemplateRequest request =
        ApplyDeviceConfigTemplateRequest.newBuilder()
            .addDevices(DeviceTarget.newBuilder().setDeviceId("dev-1").setHostName("host-a"))
            .addDevices(DeviceTarget.newBuilder().setDeviceId("missing").setHostName("host-a"))
            .addChanges(
                AtsTemplateDimensionChange.newBuilder()
                    .setName("recovery")
                    .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                    .addValues("test_harness"))
            .addChanges(
                AtsTemplateDimensionChange.newBuilder()
                    .setName("drop_me")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED))
            .build();

    ApplyDeviceConfigTemplateResponse response = handler.applyDeviceConfigTemplate(request).get();

    assertThat(response.getUpdatedDeviceIdsList()).containsExactly("dev-1");
    assertThat(response.getErrorsMap()).containsKey("missing");

    ArgumentCaptor<Map<String, DeviceConfig>> captor = ArgumentCaptor.forClass(Map.class);
    verify(configurationProvider).updateDeviceConfigs(captor.capture(), eq(UniverseScope.SELF));
    DeviceConfig written = captor.getValue().get("dev-1");
    assertThat(written.getBasicConfig().getDefaultWifi().getSsid()).isEqualTo("LabWifi");
    assertThat(written.getBasicConfig().getCompositeDimension().getSupportedDimensionList())
        .containsExactly(
            dim("keep_me", "yes"),
            dim("subdevice_dimensions", "sub1"),
            dim("recovery", "test_harness"));
    assertThat(written.getBasicConfig().getCompositeDimension().getRequiredDimensionList())
        .isEmpty();
  }

  @Test
  public void updateDeviceConfigTemplate_emptyDimensionsWithOtherFields_preservesOtherFields()
      throws Exception {
    GlobalConfig existingGlobal =
        GlobalConfig.newBuilder()
            .setDeviceConfigTemplate(
                BasicDeviceConfig.newBuilder()
                    .setMaxConsecutiveTest(Int32Value.of(10))
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dim("recovery", "test_harness"))))
            .build();
    when(configurationProvider.getGlobalConfig(UniverseScope.SELF))
        .thenReturn(immediateFuture(ConfigResult.available(Optional.of(existingGlobal))));
    fleet.setFleetQueryResponse(labViewResponse());

    handler
        .updateDeviceConfigTemplate(UpdateDeviceConfigTemplateRequest.getDefaultInstance())
        .get();

    ArgumentCaptor<GlobalConfig> captor = ArgumentCaptor.forClass(GlobalConfig.class);
    verify(configurationProvider).updateGlobalConfig(captor.capture(), eq(UniverseScope.SELF));
    verify(configurationProvider, never()).deleteGlobalConfig(any());
    assertThat(captor.getValue().getDeviceConfigTemplate().getMaxConsecutiveTest().getValue())
        .isEqualTo(10);
    assertThat(captor.getValue().getDeviceConfigTemplate().hasCompositeDimension()).isFalse();
  }

  @Test
  public void previewDeviceConfigTemplateApply_invalidRequests_returnInvalidArgument() {
    ExecutionException emptyErr =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .previewDeviceConfigTemplateApply(
                        PreviewDeviceConfigTemplateApplyRequest.getDefaultInstance())
                    .get());
    assertThat(((FeServiceException) emptyErr.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);

    PreviewDeviceConfigTemplateApplyRequest blankValuesReq =
        PreviewDeviceConfigTemplateApplyRequest.newBuilder()
            .addChanges(
                AtsTemplateDimensionChange.newBuilder()
                    .setName("pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .addValues("   "))
            .build();
    ExecutionException blankErr =
        assertThrows(
            ExecutionException.class,
            () -> handler.previewDeviceConfigTemplateApply(blankValuesReq).get());
    assertThat(((FeServiceException) blankErr.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);
  }

  @Test
  public void getDeviceConfigTemplate_unavailableConfigService_returnsFailedPrecondition() {
    doThrow(new UnsupportedOperationException("Config service disabled"))
        .when(configServiceCapability)
        .checkConfigServiceAvailability();

    ExecutionException thrown =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .getDeviceConfigTemplate(GetDeviceConfigTemplateRequest.getDefaultInstance())
                    .get());

    assertThat(((FeServiceException) thrown.getCause()).getCode())
        .isEqualTo(Status.Code.FAILED_PRECONDITION);
  }

  private static DeviceDimension dim(String name, String value) {
    return DeviceDimension.newBuilder().setName(name).setValue(value).build();
  }

  private static DeviceConfig deviceConfig(String uuid, DeviceCompositeDimension composite) {
    return DeviceConfig.newBuilder()
        .setUuid(uuid)
        .setBasicConfig(BasicDeviceConfig.newBuilder().setCompositeDimension(composite))
        .build();
  }

  private static LabData labData(String hostName, String... deviceIds) {
    DeviceList.Builder devices = DeviceList.newBuilder();
    for (String id : deviceIds) {
      devices.addDeviceInfo(
          DeviceInfo.newBuilder()
              .setDeviceLocator(
                  DeviceLocator.newBuilder()
                      .setId(id)
                      .setLabLocator(LabLocator.newBuilder().setHostName(hostName))));
    }
    return LabData.newBuilder()
        .setLabInfo(
            LabInfo.newBuilder().setLabLocator(LabLocator.newBuilder().setHostName(hostName)))
        .setDeviceList(devices)
        .build();
  }

  private static GetLabInfoResponse labViewResponse(LabData... labs) {
    LabView.Builder view = LabView.newBuilder();
    for (LabData lab : labs) {
      view.addLabData(lab);
    }
    return GetLabInfoResponse.newBuilder()
        .setLabQueryResult(LabQueryResult.newBuilder().setLabView(view))
        .build();
  }
}
