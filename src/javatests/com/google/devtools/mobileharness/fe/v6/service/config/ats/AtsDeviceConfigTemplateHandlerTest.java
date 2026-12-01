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
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigDimensionKey;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfiguredDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateDriftRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateDriftResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceConfigTemplateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ReadOnlyDevice;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimensionApply;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimensionApplyResult;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimensionChange;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimensionDrift;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDimensionTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TemplateDriftGroup;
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
import java.util.Arrays;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import javax.inject.Inject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;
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
    saveTemplate(
        DeviceCompositeDimension.newBuilder()
            .addSupportedDimension(dim("recovery", "test_harness"))
            .addSupportedDimension(dim("skip_suw_app", "app1"))
            .addSupportedDimension(dim("skip_suw_app", "app2"))
            .addSupportedDimension(dim("subdevice_dimensions", "ignored"))
            .addSupportedDimension(dim("model", "detected"))
            .addRequiredDimension(dim("pool", "shared"))
            .build());
    fleet.addDevice(
        "dev-1",
        "host-a",
        Optional.of(
            deviceConfig(
                "dev-1",
                DeviceCompositeDimension.newBuilder()
                    .addSupportedDimension(dim("recovery", "test_harness"))
                    .addSupportedDimension(dim("skip_suw_app", "app2"))
                    .addSupportedDimension(dim("skip_suw_app", "app1"))
                    .addRequiredDimension(dim("pool", "shared"))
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
                    .addSupportedDimension(dim("custom_rack", "r1"))
                    .addRequiredDimension(dim("pool", "special"))
                    .build())));
    fleet.addDevice("dev-3", "host-b", Optional.empty());
    fleet.setFleetQueryResponse(
        labViewResponse(labData("host-a", "dev-1", "dev-2"), labData("host-b", "dev-3")));

    GetDeviceConfigTemplateResponse response =
        handler.getDeviceConfigTemplate(GetDeviceConfigTemplateRequest.getDefaultInstance()).get();

    assertThat(response.getDeviceCount()).isEqualTo(3);
    assertThat(response.getDeviceConfigTemplate().getDimensionsList())
        .containsExactly(
            templateDimension(
                "recovery", DimensionList.DIMENSION_LIST_SUPPORTED, 1, "test_harness"),
            templateDimension(
                "skip_suw_app", DimensionList.DIMENSION_LIST_SUPPORTED, 2, "app1", "app2"),
            templateDimension("pool", DimensionList.DIMENSION_LIST_REQUIRED, 2, "shared"))
        .inOrder();
    assertThat(response.getCuratedDimensionsList()).isEqualTo(policy.getCuratedDimensions());
    assertThat(response.getBlockedDimensionNamesList())
        .isEqualTo(policy.getSortedBlockedDimensionNames());
    assertThat(response.getBlockedDimensionNamesList()).contains("subdevice_dimensions");
    assertThat(response.getCandidateKeysList())
        .containsAtLeast(
            ConfigDimensionKey.newBuilder()
                .setDimensionName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .setDeviceCount(2)
                .build(),
            ConfigDimensionKey.newBuilder()
                .setDimensionName("custom_rack")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .setDeviceCount(1)
                .build());
  }

  @Test
  public void getDeviceConfigTemplate_countsDevicesByEffectiveConfigLikeDrift() throws Exception {
    saveTemplate(
        DeviceCompositeDimension.newBuilder().addRequiredDimension(dim("pool", "shared")).build());
    // The host default matches the template; the device's own stale config is not in effect.
    fleet.addDevice(
        "dev-host-managed",
        "host-shared",
        Optional.of(
            deviceConfig(
                "dev-host-managed",
                DeviceCompositeDimension.newBuilder()
                    .addRequiredDimension(dim("pool", "stale"))
                    .build())));
    fleet.setLabConfig(
        "host-shared",
        hostManagedLabConfig("host-shared").toBuilder()
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addRequiredDimension(dim("pool", "shared"))))
            .build());
    fleet.addDevice(
        "dev-own",
        "host-a",
        Optional.of(
            deviceConfig(
                "dev-own",
                DeviceCompositeDimension.newBuilder()
                    .addRequiredDimension(dim("pool", "special"))
                    .build())));
    fleet.addDevice("dev-unreadable", "host-broken", Optional.empty());
    fleet.failLabConfig("host-broken");
    fleet.setFleetQueryResponse(
        labViewResponse(
            labData("host-shared", "dev-host-managed"),
            labData("host-a", "dev-own"),
            labData("host-broken", "dev-unreadable")));

    GetDeviceConfigTemplateResponse response =
        handler.getDeviceConfigTemplate(GetDeviceConfigTemplateRequest.getDefaultInstance()).get();
    TemplateDimensionDrift drift =
        handler
            .getDeviceConfigTemplateDrift(
                GetDeviceConfigTemplateDriftRequest.newBuilder()
                    .addDimensions(driftTarget("pool", DimensionList.DIMENSION_LIST_REQUIRED))
                    .build())
            .get()
            .getDrifts(0);

    assertThat(response.getDeviceConfigTemplate().getDimensionsList())
        .containsExactly(
            templateDimension("pool", DimensionList.DIMENSION_LIST_REQUIRED, 2, "shared"));
    assertThat(
            drift.getGroupsList().stream().mapToInt(TemplateDriftGroup::getDevicesCount).sum()
                + drift.getReadOnlyDevicesCount())
        .isEqualTo(2);
    assertThat(response.getCandidateKeysList())
        .containsExactly(
            ConfigDimensionKey.newBuilder()
                .setDimensionName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .setDeviceCount(2)
                .build());
  }

  @Test
  public void
      getDeviceConfigTemplateDrift_deviceDisappearsBeforeEvaluation_countsAsDifferingReadOnly()
          throws Exception {
    // Empty template (pool target is unset); dev-gone appears in the controller list but is absent
    // when evaluateDevices runs, so it must be reported as differing read-only instead of matching.
    saveTemplate(DeviceCompositeDimension.getDefaultInstance());
    fleet.setFleetQueryResponse(labViewResponse(labData("host-a", "dev-gone")));

    TemplateDimensionDrift drift =
        handler
            .getDeviceConfigTemplateDrift(
                GetDeviceConfigTemplateDriftRequest.newBuilder()
                    .addDimensions(driftTarget("pool", DimensionList.DIMENSION_LIST_REQUIRED))
                    .build())
            .get()
            .getDrifts(0);

    assertThat(drift.getGroupsList()).isEmpty();
    assertThat(drift.getAlreadyMatchesCount()).isEqualTo(0);
    assertThat(drift.getReadOnlyDevicesList())
        .containsExactly(
            ReadOnlyDevice.newBuilder()
                .setDeviceId("dev-gone")
                .setHostName("host-a")
                .setReadOnlyReason("Device not found")
                .build());
  }

  @Test
  public void updateDeviceConfigTemplate_savesAndReturnsChangesWithDifferingCounts()
      throws Exception {
    when(configurationProvider.getGlobalConfig(UniverseScope.SELF))
        .thenReturn(
            immediateFuture(
                ConfigResult.available(
                    Optional.of(
                        GlobalConfig.newBuilder()
                            .setDeviceConfigTemplate(
                                BasicDeviceConfig.newBuilder()
                                    .setMaxConsecutiveTest(Int32Value.of(5))
                                    .setCompositeDimension(
                                        DeviceCompositeDimension.newBuilder()
                                            .addSupportedDimension(dim("recovery", "test_harness"))
                                            .addSupportedDimension(dim("skip_suw_app", "app1"))
                                            .addSupportedDimension(dim("skip_suw_app", "old_app"))
                                            .addRequiredDimension(dim("pool", "old_pool"))))
                            .build()))));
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

    UpdateDeviceConfigTemplateResponse response =
        handler
            .updateDeviceConfigTemplate(
                UpdateDeviceConfigTemplateRequest.newBuilder()
                    // Unchanged dimension (same values in another order).
                    .addDimensions(
                        configured(
                            "recovery", DimensionList.DIMENSION_LIST_SUPPORTED, "test_harness"))
                    // Modified dimension.
                    .addDimensions(
                        configured(
                            "skip_suw_app", DimensionList.DIMENSION_LIST_SUPPORTED, "app1", "app2"))
                    // Added dimension; pool is omitted, so it is removed.
                    .addDimensions(configured("rack", DimensionList.DIMENSION_LIST_REQUIRED, "r1"))
                    .build())
            .get();

    ArgumentCaptor<GlobalConfig> savedCaptor = ArgumentCaptor.forClass(GlobalConfig.class);
    verify(configurationProvider).updateGlobalConfig(savedCaptor.capture(), eq(UniverseScope.SELF));
    verify(configurationProvider, never()).deleteGlobalConfig(any());
    BasicDeviceConfig savedTemplate = savedCaptor.getValue().getDeviceConfigTemplate();
    assertThat(savedTemplate.getMaxConsecutiveTest().getValue()).isEqualTo(5);
    assertThat(savedTemplate.getCompositeDimension().getRequiredDimensionList())
        .containsExactly(dim("rack", "r1"));

    assertThat(response.getChangesList())
        .containsExactly(
            TemplateDimensionChange.newBuilder()
                .setName("skip_suw_app")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .addKeptValues("app1")
                .addRemovedValues("old_app")
                .addAddedValues("app2")
                .setDifferingDeviceCount(1)
                .build(),
            TemplateDimensionChange.newBuilder()
                .setName("rack")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .addAddedValues("r1")
                .setDifferingDeviceCount(1)
                .build(),
            TemplateDimensionChange.newBuilder()
                .setName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .addRemovedValues("old_pool")
                .setDifferingDeviceCount(1)
                .build())
        .inOrder();
    assertThat(response.getChangeDifferingDeviceCount()).isEqualTo(1);
    assertThat(response.getDeviceConfigTemplate().getDimensionsList())
        .containsExactly(
            templateDimension(
                "recovery", DimensionList.DIMENSION_LIST_SUPPORTED, 0, "test_harness"),
            templateDimension(
                "skip_suw_app", DimensionList.DIMENSION_LIST_SUPPORTED, 1, "app1", "app2"),
            templateDimension("rack", DimensionList.DIMENSION_LIST_REQUIRED, 1, "r1"))
        .inOrder();
  }

  @Test
  public void updateDeviceConfigTemplate_emptyDimensionsWithoutOtherFields_deletesGlobalConfig()
      throws Exception {
    saveTemplate(
        DeviceCompositeDimension.newBuilder()
            .addSupportedDimension(dim("recovery", "test_harness"))
            .build());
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
            TemplateDimensionChange.newBuilder()
                .setName("recovery")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .addRemovedValues("test_harness")
                .build());
  }

  @Test
  public void updateDeviceConfigTemplate_emptyDimensionsWithOtherFields_preservesOtherFields()
      throws Exception {
    when(configurationProvider.getGlobalConfig(UniverseScope.SELF))
        .thenReturn(
            immediateFuture(
                ConfigResult.available(
                    Optional.of(
                        GlobalConfig.newBuilder()
                            .setDeviceConfigTemplate(
                                BasicDeviceConfig.newBuilder()
                                    .setMaxConsecutiveTest(Int32Value.of(10))
                                    .setCompositeDimension(
                                        DeviceCompositeDimension.newBuilder()
                                            .addSupportedDimension(
                                                dim("recovery", "test_harness"))))
                            .build()))));
    fleet.setFleetQueryResponse(labViewResponse());

    UpdateDeviceConfigTemplateResponse response =
        handler
            .updateDeviceConfigTemplate(UpdateDeviceConfigTemplateRequest.getDefaultInstance())
            .get();

    assertThat(response.getDeviceConfigTemplate().getDimensionsList()).isEmpty();
    ArgumentCaptor<GlobalConfig> captor = ArgumentCaptor.forClass(GlobalConfig.class);
    verify(configurationProvider).updateGlobalConfig(captor.capture(), eq(UniverseScope.SELF));
    verify(configurationProvider, never()).deleteGlobalConfig(any());
    assertThat(captor.getValue().getDeviceConfigTemplate().getMaxConsecutiveTest().getValue())
        .isEqualTo(10);
    assertThat(captor.getValue().getDeviceConfigTemplate().hasCompositeDimension()).isFalse();
  }

  @Test
  public void updateDeviceConfigTemplate_clearingTemplate_keepsEntriesOperatorsCannotConfigure()
      throws Exception {
    saveTemplate(
        DeviceCompositeDimension.newBuilder()
            .addSupportedDimension(dim("subdevice_dimensions", "sub1"))
            .addSupportedDimension(dim("recovery", "test_harness"))
            .addRequiredDimension(dim("model", "detected"))
            .build());
    fleet.setFleetQueryResponse(labViewResponse());

    UpdateDeviceConfigTemplateResponse response =
        handler
            .updateDeviceConfigTemplate(UpdateDeviceConfigTemplateRequest.getDefaultInstance())
            .get();

    ArgumentCaptor<GlobalConfig> captor = ArgumentCaptor.forClass(GlobalConfig.class);
    verify(configurationProvider).updateGlobalConfig(captor.capture(), eq(UniverseScope.SELF));
    verify(configurationProvider, never()).deleteGlobalConfig(any());
    assertThat(captor.getValue().getDeviceConfigTemplate().getCompositeDimension())
        .isEqualTo(
            DeviceCompositeDimension.newBuilder()
                .addSupportedDimension(dim("subdevice_dimensions", "sub1"))
                .addRequiredDimension(dim("model", "detected"))
                .build());
    assertThat(response.getDeviceConfigTemplate().getDimensionsList()).isEmpty();
    assertThat(response.getChangesList())
        .containsExactly(
            TemplateDimensionChange.newBuilder()
                .setName("recovery")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .addRemovedValues("test_harness")
                .build());
  }

  @Test
  public void updateDeviceConfigTemplate_deviceScanFails_leavesTemplateUntouched() {
    saveTemplate(
        DeviceCompositeDimension.newBuilder().addRequiredDimension(dim("pool", "shared")).build());
    fleet.failLabInfo();

    assertThrows(
        ExecutionException.class,
        () ->
            handler
                .updateDeviceConfigTemplate(
                    UpdateDeviceConfigTemplateRequest.newBuilder()
                        .addDimensions(
                            configured("pool", DimensionList.DIMENSION_LIST_REQUIRED, "special"))
                        .build())
                .get());

    verify(configurationProvider, never()).updateGlobalConfig(any(), any());
    verify(configurationProvider, never()).deleteGlobalConfig(any());
  }

  @Test
  public void updateDeviceConfigTemplate_rejectsInvalidKeysAndReservedValues() {
    assertInvalidArgument(() ->
        handler
            .updateDeviceConfigTemplate(
                UpdateDeviceConfigTemplateRequest.newBuilder()
                    .addDimensions(
                        configured(
                            "subdevice_dimensions", DimensionList.DIMENSION_LIST_SUPPORTED, "x"))
                    .build())
            .get());
    assertInvalidArgument(() ->
        handler
            .updateDeviceConfigTemplate(
                UpdateDeviceConfigTemplateRequest.newBuilder()
                    .addDimensions(
                        configured("pool", DimensionList.DIMENSION_LIST_REQUIRED, "regex:.*"))
                    .build())
            .get());
    assertInvalidArgument(() ->
        handler
            .updateDeviceConfigTemplate(
                UpdateDeviceConfigTemplateRequest.newBuilder()
                    .addDimensions(configured("pool", DimensionList.DIMENSION_LIST_REQUIRED))
                    .build())
            .get());
  }

  @Test
  public void updateDeviceConfigTemplate_unavailableGlobalConfig_returnsFailedPrecondition() {
    when(configurationProvider.getGlobalConfig(UniverseScope.SELF))
        .thenReturn(immediateFuture(ConfigResult.unavailable()));

    assertFailedPrecondition(() ->
        handler
            .updateDeviceConfigTemplate(UpdateDeviceConfigTemplateRequest.getDefaultInstance())
            .get());
    verify(configurationProvider, never()).updateGlobalConfig(any(), any());
    verify(configurationProvider, never()).deleteGlobalConfig(any());
  }

  @Test
  public void getDeviceConfigTemplateDrift_hostManagedDeviceMatchingTemplate_notListedAsReadOnly()
      throws Exception {
    saveTemplate(
        DeviceCompositeDimension.newBuilder().addRequiredDimension(dim("pool", "shared")).build());
    fleet.addDevice("dev-matching-shared", "host-match", Optional.empty());
    fleet.setLabConfig(
        "host-match",
        hostManagedLabConfig("host-match").toBuilder()
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addRequiredDimension(dim("pool", "shared"))))
            .build());
    fleet.addDevice("dev-differing-shared", "host-diff", Optional.empty());
    fleet.setLabConfig("host-diff", hostManagedLabConfig("host-diff"));
    fleet.setFleetQueryResponse(
        labViewResponse(
            labData("host-match", "dev-matching-shared"),
            labData("host-diff", "dev-differing-shared")));

    GetDeviceConfigTemplateDriftResponse response =
        handler
            .getDeviceConfigTemplateDrift(
                GetDeviceConfigTemplateDriftRequest.newBuilder()
                    .addDimensions(driftTarget("pool", DimensionList.DIMENSION_LIST_REQUIRED))
                    .build())
            .get();

    assertThat(response.getDriftsCount()).isEqualTo(1);
    TemplateDimensionDrift drift = response.getDrifts(0);
    assertThat(drift.getName()).isEqualTo("pool");
    assertThat(drift.getDimensionList()).isEqualTo(DimensionList.DIMENSION_LIST_REQUIRED);
    assertThat(drift.getGroupsList()).isEmpty();
    assertThat(drift.getAlreadyMatchesCount()).isEqualTo(0);
    assertThat(drift.getReadOnlyDevicesList())
        .containsExactly(
            ReadOnlyDevice.newBuilder()
                .setDeviceId("dev-differing-shared")
                .setHostName("host-diff")
                .setReadOnlyReason("Managed by host shared config")
                .build());
  }

  @Test
  public void getDeviceConfigTemplateDrift_unreadableDeviceWhenDimensionAbsent_listedAsReadOnly()
      throws Exception {
    fleet.addDevice("dev-unreadable", "host-broken", Optional.empty());
    fleet.failLabConfig("host-broken");
    fleet.addDevice("dev-ok", "host-ok", Optional.empty());
    fleet.setFleetQueryResponse(
        labViewResponse(labData("host-broken", "dev-unreadable"), labData("host-ok", "dev-ok")));

    GetDeviceConfigTemplateDriftResponse response =
        handler
            .getDeviceConfigTemplateDrift(
                GetDeviceConfigTemplateDriftRequest.newBuilder()
                    .addDimensions(driftTarget("pool", DimensionList.DIMENSION_LIST_REQUIRED))
                    .build())
            .get();

    assertThat(response.getDriftsCount()).isEqualTo(1);
    TemplateDimensionDrift drift = response.getDrifts(0);
    assertThat(drift.getTemplateValuesList()).isEmpty();
    assertThat(drift.getGroupsList()).isEmpty();
    assertThat(drift.getAlreadyMatchesCount()).isEqualTo(1);
    assertThat(drift.getReadOnlyDevicesList())
        .containsExactly(
            ReadOnlyDevice.newBuilder()
                .setDeviceId("dev-unreadable")
                .setHostName("host-broken")
                .setReadOnlyReason("Failed to load host configuration")
                .build());
  }

  @Test
  public void getDeviceConfigTemplateDrift_groupsDifferingDevicesLargestFirst() throws Exception {
    saveTemplate(
        DeviceCompositeDimension.newBuilder()
            .addSupportedDimension(dim("skip_suw_app", "app1"))
            .addSupportedDimension(dim("skip_suw_app", "app2"))
            .build());
    fleet.addDevice("dev-1", "host-a", Optional.of(skipSuwConfig("dev-1", "app1")));
    fleet.addDevice("dev-3", "host-a", Optional.of(skipSuwConfig("dev-3", "app2", "app1")));
    fleet.addDevice("dev-5", "host-a", Optional.of(skipSuwConfig("dev-5", "app3", "app1")));
    fleet.addDevice("dev-6", "host-a", Optional.empty());
    fleet.addDevice("dev-2", "host-b", Optional.of(skipSuwConfig("dev-2", "app1")));
    fleet.addDevice("dev-4", "host-shared", Optional.empty());
    fleet.setLabConfig("host-shared", hostManagedLabConfig("host-shared"));
    fleet.setFleetQueryResponse(
        labViewResponse(
            labData("host-a", "dev-1", "dev-3", "dev-5", "dev-6"),
            labData("host-b", "dev-2"),
            labData("host-shared", "dev-4")));

    GetDeviceConfigTemplateDriftResponse response =
        handler
            .getDeviceConfigTemplateDrift(
                GetDeviceConfigTemplateDriftRequest.newBuilder()
                    .addDimensions(
                        driftTarget("skip_suw_app", DimensionList.DIMENSION_LIST_SUPPORTED))
                    .build())
            .get();

    assertThat(response.getDriftsCount()).isEqualTo(1);
    TemplateDimensionDrift drift = response.getDrifts(0);
    assertThat(drift.getTemplateValuesList()).containsExactly("app1", "app2").inOrder();
    assertThat(drift.getGroupsList())
        .containsExactly(
            TemplateDriftGroup.newBuilder()
                .addKeptValues("app1")
                .addAddedValues("app2")
                .setHostCount(2)
                .addDevices(target("dev-1", "host-a"))
                .addDevices(target("dev-2", "host-b"))
                .build(),
            TemplateDriftGroup.newBuilder()
                .addKeptValues("app1")
                .addRemovedValues("app3")
                .addAddedValues("app2")
                .setHostCount(1)
                .addDevices(target("dev-5", "host-a"))
                .build(),
            TemplateDriftGroup.newBuilder()
                .addAddedValues("app1")
                .addAddedValues("app2")
                .setHostCount(1)
                .addDevices(target("dev-6", "host-a"))
                .build())
        .inOrder();
    assertThat(drift.getAlreadyMatchesCount()).isEqualTo(1);
    assertThat(drift.getReadOnlyDevicesList())
        .containsExactly(
            ReadOnlyDevice.newBuilder()
                .setDeviceId("dev-4")
                .setHostName("host-shared")
                .setReadOnlyReason("Managed by host shared config")
                .build());
  }

  @Test
  public void getDeviceConfigTemplateDrift_dimensionNotInTemplate_targetsNotSet() throws Exception {
    fleet.addDevice(
        "dev-1",
        "host-a",
        Optional.of(
            deviceConfig(
                "dev-1",
                DeviceCompositeDimension.newBuilder()
                    .addRequiredDimension(dim("pool", "shared"))
                    .build())));
    fleet.addDevice("dev-2", "host-a", Optional.empty());
    fleet.setFleetQueryResponse(labViewResponse(labData("host-a", "dev-1", "dev-2")));

    GetDeviceConfigTemplateDriftResponse response =
        handler
            .getDeviceConfigTemplateDrift(
                GetDeviceConfigTemplateDriftRequest.newBuilder()
                    .addDimensions(driftTarget("pool", DimensionList.DIMENSION_LIST_REQUIRED))
                    .build())
            .get();

    assertThat(response.getDriftsCount()).isEqualTo(1);
    TemplateDimensionDrift drift = response.getDrifts(0);
    assertThat(drift.getTemplateValuesList()).isEmpty();
    assertThat(drift.getGroupsList())
        .containsExactly(
            TemplateDriftGroup.newBuilder()
                .addRemovedValues("shared")
                .setHostCount(1)
                .addDevices(target("dev-1", "host-a"))
                .build());
    assertThat(drift.getAlreadyMatchesCount()).isEqualTo(1);
    assertThat(drift.getReadOnlyDevicesList()).isEmpty();
  }

  @Test
  public void getDeviceConfigTemplateDrift_templateSetsKeyOnlyInOtherList_targetsNotSet()
      throws Exception {
    saveTemplate(
        DeviceCompositeDimension.newBuilder()
            .addSupportedDimension(dim("pool", "shared"))
            .addRequiredDimension(dim("rack", "r1"))
            .build());
    fleet.addDevice(
        "dev-1",
        "host-a",
        Optional.of(
            deviceConfig(
                "dev-1",
                DeviceCompositeDimension.newBuilder()
                    .addRequiredDimension(dim("pool", "shared"))
                    .build())));
    fleet.setFleetQueryResponse(labViewResponse(labData("host-a", "dev-1")));

    TemplateDimensionDrift drift =
        handler
            .getDeviceConfigTemplateDrift(
                GetDeviceConfigTemplateDriftRequest.newBuilder()
                    .addDimensions(driftTarget("pool", DimensionList.DIMENSION_LIST_REQUIRED))
                    .build())
            .get()
            .getDrifts(0);

    assertThat(drift.getTemplateValuesList()).isEmpty();
    assertThat(drift.getGroupsList())
        .containsExactly(
            TemplateDriftGroup.newBuilder()
                .addRemovedValues("shared")
                .setHostCount(1)
                .addDevices(target("dev-1", "host-a"))
                .build());
  }

  @Test
  public void getDeviceConfigTemplateDrift_multipleDimensions_scansControllerOnceAndPreservesOrder()
      throws Exception {
    saveTemplate(
        DeviceCompositeDimension.newBuilder()
            .addSupportedDimension(dim("skip_suw_app", "app1"))
            .addSupportedDimension(dim("skip_suw_app", "app2"))
            .addRequiredDimension(dim("pool", "shared"))
            .build());
    fleet.addDevice(
        "dev-1",
        "host-a",
        Optional.of(
            deviceConfig(
                "dev-1",
                DeviceCompositeDimension.newBuilder()
                    .addSupportedDimension(dim("skip_suw_app", "app1"))
                    .addRequiredDimension(dim("pool", "special"))
                    .build())));
    fleet.addDevice(
        "dev-2",
        "host-a",
        Optional.of(
            deviceConfig(
                "dev-2",
                DeviceCompositeDimension.newBuilder()
                    .addSupportedDimension(dim("skip_suw_app", "app1"))
                    .addSupportedDimension(dim("skip_suw_app", "app2"))
                    .addRequiredDimension(dim("pool", "shared"))
                    .build())));
    fleet.setFleetQueryResponse(labViewResponse(labData("host-a", "dev-1", "dev-2")));

    GetDeviceConfigTemplateDriftResponse response =
        handler
            .getDeviceConfigTemplateDrift(
                GetDeviceConfigTemplateDriftRequest.newBuilder()
                    .addDimensions(
                        driftTarget("skip_suw_app", DimensionList.DIMENSION_LIST_SUPPORTED))
                    .addDimensions(driftTarget("pool", DimensionList.DIMENSION_LIST_REQUIRED))
                    .build())
            .get();

    assertThat(response.getDriftsList())
        .containsExactly(
            TemplateDimensionDrift.newBuilder()
                .setName("skip_suw_app")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .addTemplateValues("app1")
                .addTemplateValues("app2")
                .addGroups(
                    TemplateDriftGroup.newBuilder()
                        .addKeptValues("app1")
                        .addAddedValues("app2")
                        .setHostCount(1)
                        .addDevices(target("dev-1", "host-a")))
                .setAlreadyMatchesCount(1)
                .build(),
            TemplateDimensionDrift.newBuilder()
                .setName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .addTemplateValues("shared")
                .addGroups(
                    TemplateDriftGroup.newBuilder()
                        .addRemovedValues("special")
                        .addAddedValues("shared")
                        .setHostCount(1)
                        .addDevices(target("dev-1", "host-a")))
                .setAlreadyMatchesCount(1)
                .build())
        .inOrder();
    verify(configurationProvider).getGlobalConfig(UniverseScope.SELF);
    verify(configurationProvider).getDeviceConfigs(any(), eq(UniverseScope.SELF));
  }

  @Test
  public void getDeviceConfigTemplateDrift_invalidDimension_returnsInvalidArgument() {
    assertInvalidArgument(() ->
        handler
            .getDeviceConfigTemplateDrift(GetDeviceConfigTemplateDriftRequest.getDefaultInstance())
            .get());
    assertInvalidArgument(() ->
        handler
            .getDeviceConfigTemplateDrift(
                GetDeviceConfigTemplateDriftRequest.newBuilder()
                    .addDimensions(driftTarget("model", DimensionList.DIMENSION_LIST_SUPPORTED))
                    .build())
            .get());
    assertInvalidArgument(() ->
        handler
            .getDeviceConfigTemplateDrift(
                GetDeviceConfigTemplateDriftRequest.newBuilder()
                    .addDimensions(TemplateDimensionTarget.newBuilder().setName("pool").build())
                    .build())
            .get());
    assertInvalidArgument(() ->
        handler
            .getDeviceConfigTemplateDrift(
                GetDeviceConfigTemplateDriftRequest.newBuilder()
                    .addDimensions(driftTarget("pool", DimensionList.DIMENSION_LIST_REQUIRED))
                    .addDimensions(driftTarget("pool", DimensionList.DIMENSION_LIST_REQUIRED))
                    .build())
            .get());
  }

  @Test
  // ArgumentCaptor requires raw Map.class; verifies legacy default_wifi is preserved.
  @SuppressWarnings({"unchecked", "deprecation"})
  public void applyDeviceConfigTemplate_writesEachDeviceOnceAcrossDimensions() throws Exception {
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
    fleet.addDevice(
        "dev-2",
        "host-a",
        Optional.of(
            deviceConfig(
                "dev-2",
                DeviceCompositeDimension.newBuilder()
                    .addSupportedDimension(dim("recovery", "old"))
                    .build())));
    fleet.setFleetQueryResponse(labViewResponse(labData("host-a", "dev-1", "dev-2")));
    when(configurationProvider.updateDeviceConfigs(anyMap(), eq(UniverseScope.SELF)))
        .thenReturn(immediateFuture(ImmutableMap.of()));

    ApplyDeviceConfigTemplateResponse response =
        handler
            .applyDeviceConfigTemplate(
                ApplyDeviceConfigTemplateRequest.newBuilder()
                    .addApplies(
                        TemplateDimensionApply.newBuilder()
                            .setName("recovery")
                            .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                            .addValues("test_harness")
                            .addDevices(target("dev-1", "host-a"))
                            .addDevices(target("dev-2", "host-a")))
                    .addApplies(
                        TemplateDimensionApply.newBuilder()
                            .setName("drop_me")
                            .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                            .addDevices(target("dev-1", "host-a"))
                            .addDevices(target("missing", "host-a")))
                    .build())
            .get();

    assertThat(response.getResultsCount()).isEqualTo(2);
    assertThat(response.getResults(0))
        .isEqualTo(
            TemplateDimensionApplyResult.newBuilder()
                .setName("recovery")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .addUpdatedDeviceIds("dev-1")
                .addUpdatedDeviceIds("dev-2")
                .build());
    assertThat(response.getResults(1).getName()).isEqualTo("drop_me");
    assertThat(response.getResults(1).getUpdatedDeviceIdsList()).containsExactly("dev-1");
    assertThat(response.getResults(1).getErrorsMap()).containsKey("missing");

    ArgumentCaptor<Map<String, DeviceConfig>> captor = ArgumentCaptor.forClass(Map.class);
    verify(configurationProvider).updateDeviceConfigs(captor.capture(), eq(UniverseScope.SELF));
    assertThat(captor.getValue().keySet()).containsExactly("dev-1", "dev-2");
    DeviceConfig written = captor.getValue().get("dev-1");
    assertThat(written.getBasicConfig().getDefaultWifi().getSsid()).isEqualTo("LabWifi");
    assertThat(written.getBasicConfig().getCompositeDimension().getSupportedDimensionList())
        .containsExactly(
            dim("keep_me", "yes"),
            dim("subdevice_dimensions", "sub1"),
            dim("recovery", "test_harness"));
    assertThat(written.getBasicConfig().getCompositeDimension().getRequiredDimensionList())
        .isEmpty();
    assertThat(
            captor
                .getValue()
                .get("dev-2")
                .getBasicConfig()
                .getCompositeDimension()
                .getSupportedDimensionList())
        .containsExactly(dim("recovery", "test_harness"));
  }

  @Test
  public void applyDeviceConfigTemplate_invalidRequests_returnInvalidArgument() {
    assertInvalidArgument(() ->
        handler
            .applyDeviceConfigTemplate(ApplyDeviceConfigTemplateRequest.getDefaultInstance())
            .get());
    assertInvalidArgument(() ->
        handler
            .applyDeviceConfigTemplate(
                ApplyDeviceConfigTemplateRequest.newBuilder()
                    .addApplies(
                        TemplateDimensionApply.newBuilder()
                            .setName("pool")
                            .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                            .addValues("   ")
                            .addDevices(target("dev-1", "host-a")))
                    .build())
            .get());
    assertInvalidArgument(() ->
        handler
            .applyDeviceConfigTemplate(
                ApplyDeviceConfigTemplateRequest.newBuilder()
                    .addApplies(
                        TemplateDimensionApply.newBuilder()
                            .setName("pool")
                            .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                            .addValues("shared"))
                    .build())
            .get());
  }

  @Test
  public void templateRpcs_unavailableConfigService_returnFailedPrecondition() {
    doThrow(new UnsupportedOperationException("Config service disabled"))
        .when(configServiceCapability)
        .checkConfigServiceAvailability();

    assertFailedPrecondition(() ->
        handler.getDeviceConfigTemplate(GetDeviceConfigTemplateRequest.getDefaultInstance()).get());
    assertFailedPrecondition(() ->
        handler
            .updateDeviceConfigTemplate(UpdateDeviceConfigTemplateRequest.getDefaultInstance())
            .get());
    assertFailedPrecondition(() ->
        handler
            .getDeviceConfigTemplateDrift(GetDeviceConfigTemplateDriftRequest.getDefaultInstance())
            .get());
    assertFailedPrecondition(() ->
        handler
            .applyDeviceConfigTemplate(ApplyDeviceConfigTemplateRequest.getDefaultInstance())
            .get());
  }

  private void saveTemplate(DeviceCompositeDimension composite) {
    when(configurationProvider.getGlobalConfig(UniverseScope.SELF))
        .thenReturn(
            immediateFuture(
                ConfigResult.available(
                    Optional.of(
                        GlobalConfig.newBuilder()
                            .setDeviceConfigTemplate(
                                BasicDeviceConfig.newBuilder().setCompositeDimension(composite))
                            .build()))));
  }

  private static void assertInvalidArgument(ThrowingRunnable runnable) {
    ExecutionException thrown = assertThrows(ExecutionException.class, runnable);
    assertThat(((FeServiceException) thrown.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);
  }

  private static void assertFailedPrecondition(ThrowingRunnable runnable) {
    ExecutionException thrown = assertThrows(ExecutionException.class, runnable);
    assertThat(((FeServiceException) thrown.getCause()).getCode())
        .isEqualTo(Status.Code.FAILED_PRECONDITION);
  }

  private static LabConfig hostManagedLabConfig(String hostName) {
    return LabConfig.newBuilder()
        .setHostName(hostName)
        .setHostProperties(
            HostProperties.newBuilder()
                .addHostProperty(
                    HostProperty.newBuilder().setKey("device_config_mode").setValue("host")))
        .build();
  }

  private static DeviceTarget target(String deviceId, String hostName) {
    return DeviceTarget.newBuilder().setDeviceId(deviceId).setHostName(hostName).build();
  }

  private static TemplateDimensionTarget driftTarget(String name, DimensionList dimensionList) {
    return TemplateDimensionTarget.newBuilder()
        .setName(name)
        .setDimensionList(dimensionList)
        .build();
  }

  private static ConfiguredDimension configured(
      String name, DimensionList dimensionList, String... values) {
    return ConfiguredDimension.newBuilder()
        .setName(name)
        .setDimensionList(dimensionList)
        .addAllValues(Arrays.asList(values))
        .build();
  }

  private static TemplateDimension templateDimension(
      String name, DimensionList dimensionList, int differingDeviceCount, String... values) {
    return TemplateDimension.newBuilder()
        .setName(name)
        .setDimensionList(dimensionList)
        .addAllValues(Arrays.asList(values))
        .setDifferingDeviceCount(differingDeviceCount)
        .build();
  }

  private static DeviceConfig skipSuwConfig(String uuid, String... values) {
    DeviceCompositeDimension.Builder composite = DeviceCompositeDimension.newBuilder();
    for (String value : values) {
      composite.addSupportedDimension(dim("skip_suw_app", value));
    }
    return deviceConfig(uuid, composite.build());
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
