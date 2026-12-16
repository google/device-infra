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
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.GlobalConfig;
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
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult.LabView;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigPusherHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.config.util.FakeBatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchDimensionChangeGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchDimensionSharedValues;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchDimensionValueGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ClearDimensionValues;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionValueList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionValueSuggestion;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigDimensionStateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigDimensionStateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewBatchDeviceDimensionConfigUpdateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewBatchDeviceDimensionConfigUpdateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ReadOnlyDevice;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TargetDimensionValues;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.IamPermissionChecker;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.devtools.mobileharness.shared.util.flags.core.SetFlags;
import com.google.inject.Guice;
import com.google.inject.assistedinject.FactoryModuleBuilder;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import io.grpc.Status;
import java.util.Arrays;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.stream.IntStream;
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
public final class BatchConfigDimensionStateAndPreviewHandlersTest {

  private static final UniverseScope SELF_UNIVERSE = UniverseScope.SELF;

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  @Rule public final SetFlags flags = new SetFlags();

  @Bind @Mock private LabInfoProvider labInfoProvider;
  @Bind @Mock private ConfigurationProvider configurationProvider;
  @Bind @Mock private ConfigPusherHelper configPusherHelper;
  @Bind @Mock private IamPermissionChecker iamPermissionChecker;
  @Bind @Mock private Environment environment;
  @Bind private final ListeningExecutorService executor = newDirectExecutorService();

  private final FakeBatchDeviceConfigPolicy switchablePolicy = new FakeBatchDeviceConfigPolicy();
  @Bind private final BatchDeviceConfigPolicy policy = switchablePolicy;

  @Inject private GetBatchConfigDimensionStateHandler stateHandler;
  @Inject private PreviewBatchDeviceDimensionConfigUpdateHandler previewHandler;

  private FakeBatchFleet fleet;

  @Before
  public void setUp() {
    flags.set("fe_connect_to_config_server", "true");
    switchablePolicy.useCustomAllowingPolicy();
    Guice.createInjector(
            BoundFieldModule.of(this),
            new FactoryModuleBuilder().build(ConfigServiceCapabilityFactory.class))
        .injectMembers(this);
    when(environment.isGoogleInternal()).thenReturn(true);
    when(environment.isAts()).thenReturn(false);
    fleet =
        new FakeBatchFleet(
            labInfoProvider, configurationProvider, iamPermissionChecker, SELF_UNIVERSE);
  }

  private void enterAtsMode() {
    when(environment.isGoogleInternal()).thenReturn(false);
    when(environment.isAts()).thenReturn(true);
    switchablePolicy.useOssPolicy();
  }

  @Test
  public void getState_atsSharedValuesMatchingTemplate_countsOtherEffectiveConfigs()
      throws Exception {
    enterAtsMode();
    fleet
        .install()
        .setGlobalConfig(
            GlobalConfig.newBuilder()
                .setDeviceConfigTemplate(
                    BasicDeviceConfig.newBuilder()
                        .setCompositeDimension(requiredDims("pool", "a", "b")))
                .build())
        .addDevice("dev1", "host1", Optional.of(deviceWithRequired("dev1", "pool", "b", "a")))
        .addDevice("dev2", "host2", Optional.of(deviceWithRequired("dev2", "pool", "a", "b")))
        .addDevice("dev3", "host1", Optional.of(deviceWithRequired("dev3", "pool", "other-indiv")))
        .addDevice("dev4", "host-managed", Optional.empty())
        .setLabConfig(
            "host-managed",
            hostManagedLabConfig("host-managed", requiredDims("pool", "other-host")))
        .allowConfig("dev1", true)
        .allowConfig("dev2", true)
        .allowConfig("dev3", true)
        .setFleetQueryResponse(
            atsLabView(
                labData("host1", deviceLocatorInfo("dev1", "host1"), deviceLocatorInfo("dev3", "")),
                labData("host2", deviceLocatorInfo("dev2", "host2")),
                labData("host-managed", deviceLocatorInfo("dev4", "host-managed"))));

    GetBatchConfigDimensionStateResponse response =
        stateHandler
            .getBatchConfigDimensionState(
                GetBatchConfigDimensionStateRequest.newBuilder()
                    .addDevices(target("dev1", "host1"))
                    .addDevices(target("dev2", "host2"))
                    .setDimensionName("dim::pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .build(),
                Optional.empty())
            .get();

    assertThat(response.hasSharedValues()).isTrue();
    assertThat(response.getSharedValues())
        .isEqualTo(
            BatchDimensionSharedValues.newBuilder()
                .addValues("b")
                .addValues("a")
                .setMatchesTemplate(true)
                .setDeviceCount(2)
                .build());
    assertThat(response.getCanRemove()).isTrue();
    assertThat(response.hasTemplateSuggestion()).isFalse();
    assertThat(response.getOtherValueSuggestionsList())
        .containsExactly(
            DimensionValueSuggestion.newBuilder()
                .addValues("other-host")
                .setUsedOnOtherDevicesCount(1)
                .build(),
            DimensionValueSuggestion.newBuilder()
                .addValues("other-indiv")
                .setUsedOnOtherDevicesCount(1)
                .build())
        .inOrder();
    assertThat(response.getReadOnlyDevicesList()).isEmpty();
  }

  @Test
  public void getState_atsMixedGroups_ordersTemplateFirstThenSizeDescThenUnset_andTracksReadOnly()
      throws Exception {
    enterAtsMode();
    fleet
        .install()
        .setGlobalConfig(
            GlobalConfig.newBuilder()
                .setDeviceConfigTemplate(
                    BasicDeviceConfig.newBuilder()
                        .setCompositeDimension(requiredDims("pool", "tpl")))
                .build())
        .addDevice("dev-big1", "host1", Optional.of(deviceWithRequired("dev-big1", "pool", "big")))
        .addDevice("dev-big2", "host2", Optional.of(deviceWithRequired("dev-big2", "pool", "big")))
        .addDevice("dev-tpl", "host1", Optional.of(deviceWithRequired("dev-tpl", "pool", "tpl")))
        .addDevice("dev-unset", "host2", Optional.empty())
        .addDevice("dev-ro", "host-ro", Optional.empty())
        .addDevice(
            "dev-other1", "host3", Optional.of(deviceWithRequired("dev-other1", "pool", "big")))
        .addDevice(
            "dev-other2", "host3", Optional.of(deviceWithRequired("dev-other2", "pool", "ro-val")))
        .setLabConfig("host-ro", hostManagedLabConfig("host-ro", requiredDims("pool", "ro-val")))
        .allowConfig("dev-big1", true)
        .allowConfig("dev-big2", true)
        .allowConfig("dev-tpl", true)
        .allowConfig("dev-unset", true)
        .allowConfig("dev-other1", true)
        .allowConfig("dev-other2", true)
        .setFleetQueryResponse(
            atsLabView(
                labData(
                    "host1",
                    deviceLocatorInfo("dev-big1", "host1"),
                    deviceLocatorInfo("dev-tpl", "host1")),
                labData(
                    "host2",
                    deviceLocatorInfo("dev-big2", "host2"),
                    deviceLocatorInfo("dev-unset", "host2")),
                labData("host-ro", deviceLocatorInfo("dev-ro", "host-ro")),
                labData(
                    "host3",
                    deviceLocatorInfo("dev-other1", "host3"),
                    deviceLocatorInfo("dev-other2", "host3"))));

    GetBatchConfigDimensionStateResponse response =
        stateHandler
            .getBatchConfigDimensionState(
                GetBatchConfigDimensionStateRequest.newBuilder()
                    .addDevices(target("dev-big1", "host1"))
                    .addDevices(target("dev-big2", "host2"))
                    .addDevices(target("dev-tpl", "host1"))
                    .addDevices(target("dev-unset", "host2"))
                    .addDevices(target("dev-ro", "host-ro"))
                    .setDimensionName("pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .build(),
                Optional.empty())
            .get();

    assertThat(response.hasValueGroups()).isTrue();
    assertThat(response.getValueGroups().getGroupsList())
        .containsExactly(
            BatchDimensionValueGroup.newBuilder()
                .addValues("tpl")
                .setMatchesTemplate(true)
                .setHostCount(1)
                .addDevices(target("dev-tpl", "host1"))
                .build(),
            BatchDimensionValueGroup.newBuilder()
                .addValues("big")
                .setMatchesTemplate(false)
                .setHostCount(2)
                .addDevices(target("dev-big1", "host1"))
                .addDevices(target("dev-big2", "host2"))
                .build(),
            BatchDimensionValueGroup.newBuilder()
                .setMatchesTemplate(false)
                .setHostCount(1)
                .addDevices(target("dev-unset", "host2"))
                .build())
        .inOrder();
    assertThat(response.getCanRemove()).isTrue();
    assertThat(response.hasTemplateSuggestion()).isFalse();
    // "big" is already in current groups; "ro-val" counts only dev-other2 (excludes selected
    // dev-ro).
    assertThat(response.getOtherValueSuggestionsList())
        .containsExactly(
            DimensionValueSuggestion.newBuilder()
                .addValues("ro-val")
                .setUsedOnOtherDevicesCount(1)
                .build());
    assertThat(response.getReadOnlyDevicesList())
        .containsExactly(
            ReadOnlyDevice.newBuilder()
                .setDeviceId("dev-ro")
                .setHostName("host-ro")
                .setReadOnlyReason(BatchDeviceConfigHelper.REASON_HOST_MANAGED)
                .build());
  }

  @Test
  public void getState_atsTemplateSuggestionOfferedWhenNotOnWritableSelection_andDeduped()
      throws Exception {
    enterAtsMode();
    fleet
        .install()
        .setGlobalConfig(
            GlobalConfig.newBuilder()
                .setDeviceConfigTemplate(
                    BasicDeviceConfig.newBuilder()
                        .setCompositeDimension(supportedDims("recovery", "wipe")))
                .build())
        .addDevice("dev1", "host1", Optional.empty())
        .addDevice("dev2", "host1", Optional.empty())
        .addDevice("dev3", "host2", Optional.of(deviceWithSupported("dev3", "recovery", "wipe")))
        .addDevice("dev4", "host2", Optional.of(deviceWithSupported("dev4", "recovery", "wipe")))
        .addDevice("dev5", "host2", Optional.of(deviceWithSupported("dev5", "recovery", "reboot")))
        .allowConfig("dev1", true)
        .allowConfig("dev2", true)
        .allowConfig("dev3", true)
        .allowConfig("dev4", true)
        .allowConfig("dev5", true)
        .setFleetQueryResponse(
            atsLabView(
                labData(
                    "host1",
                    deviceLocatorInfo("dev1", "host1"),
                    deviceLocatorInfo("dev2", "host1")),
                labData(
                    "host2",
                    deviceLocatorInfo("dev3", "host2"),
                    deviceLocatorInfo("dev4", "host2"),
                    deviceLocatorInfo("dev5", "host2"))));

    GetBatchConfigDimensionStateResponse response =
        stateHandler
            .getBatchConfigDimensionState(
                GetBatchConfigDimensionStateRequest.newBuilder()
                    .addDevices(target("dev1", ""))
                    .addDevices(target("dev2", "host1"))
                    .setDimensionName("recovery")
                    .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                    .build(),
                Optional.empty())
            .get();

    assertThat(response.getSharedValues())
        .isEqualTo(
            BatchDimensionSharedValues.newBuilder()
                .setMatchesTemplate(false)
                .setDeviceCount(2)
                .build());
    assertThat(response.getCanRemove()).isFalse();
    assertThat(response.getTemplateSuggestion())
        .isEqualTo(
            DimensionValueSuggestion.newBuilder()
                .addValues("wipe")
                .setUsedOnOtherDevicesCount(2)
                .build());
    assertThat(response.getOtherValueSuggestionsList())
        .containsExactly(
            DimensionValueSuggestion.newBuilder()
                .addValues("reboot")
                .setUsedOnOtherDevicesCount(1)
                .build());
  }

  @Test
  public void getState_atsAllReadOnlyAndZeroOtherTemplateUsers_leavesCurrentUnset()
      throws Exception {
    enterAtsMode();
    fleet
        .install()
        .setGlobalConfig(
            GlobalConfig.newBuilder()
                .setDeviceConfigTemplate(
                    BasicDeviceConfig.newBuilder()
                        .setCompositeDimension(supportedDims("recovery", "wipe")))
                .build())
        .addDevice("dev1", "host-ro", Optional.empty())
        .setLabConfig("host-ro", hostManagedLabConfig("host-ro", supportedDims("recovery", "wipe")))
        .setFleetQueryResponse(
            atsLabView(labData("host-ro", deviceLocatorInfo("dev1", "host-ro"))));

    GetBatchConfigDimensionStateResponse response =
        stateHandler
            .getBatchConfigDimensionState(
                GetBatchConfigDimensionStateRequest.newBuilder()
                    .addDevices(target("dev1", "host-ro"))
                    .setDimensionName("recovery")
                    .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                    .build(),
                Optional.empty())
            .get();

    assertThat(response.getCurrentCase())
        .isEqualTo(GetBatchConfigDimensionStateResponse.CurrentCase.CURRENT_NOT_SET);
    assertThat(response.getCanRemove()).isFalse();
    assertThat(response.getTemplateSuggestion())
        .isEqualTo(
            DimensionValueSuggestion.newBuilder()
                .addValues("wipe")
                .setUsedOnOtherDevicesCount(0)
                .build());
    assertThat(response.getOtherValueSuggestionsList()).isEmpty();
    assertThat(response.getReadOnlyDevicesList())
        .containsExactly(
            ReadOnlyDevice.newBuilder()
                .setDeviceId("dev1")
                .setHostName("host-ro")
                .setReadOnlyReason(BatchDeviceConfigHelper.REASON_HOST_MANAGED)
                .build());
  }

  @Test
  public void getState_atsGlobalConfigFailure_degradesWithoutFailingRpc() throws Exception {
    enterAtsMode();
    fleet
        .install()
        .failGlobalConfig()
        .addDevice("dev1", "host1", Optional.of(deviceWithRequired("dev1", "pool", "shared")))
        .allowConfig("dev1", true)
        .setFleetQueryResponse(atsLabView(labData("host1", deviceLocatorInfo("dev1", "host1"))));

    GetBatchConfigDimensionStateResponse response =
        stateHandler
            .getBatchConfigDimensionState(
                GetBatchConfigDimensionStateRequest.newBuilder()
                    .addDevices(target("dev1", "host1"))
                    .setDimensionName("pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .build(),
                Optional.empty())
            .get();

    assertThat(response.getSharedValues().getValuesList()).containsExactly("shared");
    assertThat(response.getSharedValues().getMatchesTemplate()).isFalse();
    assertThat(response.hasTemplateSuggestion()).isFalse();
  }

  @Test
  public void getState_atsEqualSizedGroups_tieBreakAlphabetically() throws Exception {
    enterAtsMode();
    fleet
        .install()
        .addDevice("dev1", "host1", Optional.of(deviceWithRequired("dev1", "pool", "zebra")))
        .addDevice("dev2", "host1", Optional.of(deviceWithRequired("dev2", "pool", "alpha")))
        .allowConfig("dev1", true)
        .allowConfig("dev2", true)
        .setFleetQueryResponse(
            atsLabView(
                labData(
                    "host1",
                    deviceLocatorInfo("dev1", "host1"),
                    deviceLocatorInfo("dev2", "host1"))));

    GetBatchConfigDimensionStateResponse response =
        stateHandler
            .getBatchConfigDimensionState(
                GetBatchConfigDimensionStateRequest.newBuilder()
                    .addDevices(target("dev1", "host1"))
                    .addDevices(target("dev2", "host1"))
                    .setDimensionName("pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .build(),
                Optional.empty())
            .get();

    assertThat(response.getValueGroups().getGroupsList())
        .containsExactly(
            BatchDimensionValueGroup.newBuilder()
                .addValues("alpha")
                .setHostCount(1)
                .addDevices(target("dev2", "host1"))
                .build(),
            BatchDimensionValueGroup.newBuilder()
                .addValues("zebra")
                .setHostCount(1)
                .addDevices(target("dev1", "host1"))
                .build())
        .inOrder();
  }

  @Test
  public void getState_labInfoFailure_returnsReadOnlyDevicesAndEmptySuggestions() throws Exception {
    enterAtsMode();
    fleet.install().failLabInfo();

    GetBatchConfigDimensionStateResponse atsResponse =
        stateHandler
            .getBatchConfigDimensionState(
                GetBatchConfigDimensionStateRequest.newBuilder()
                    .addDevices(target("dev1", "host1"))
                    .setDimensionName("pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .build(),
                Optional.empty())
            .get();

    assertThat(atsResponse.getCurrentCase())
        .isEqualTo(GetBatchConfigDimensionStateResponse.CurrentCase.CURRENT_NOT_SET);
    assertThat(atsResponse.getOtherValueSuggestionsList()).isEmpty();
    assertThat(atsResponse.getReadOnlyDevicesList())
        .containsExactly(
            ReadOnlyDevice.newBuilder()
                .setDeviceId("dev1")
                .setHostName("host1")
                .setReadOnlyReason(BatchDeviceConfigHelper.REASON_DEVICE_INFO_LOAD_FAILED)
                .build());
  }

  @Test
  public void getState_1pSuggestionQueryFailure_stillReturnsSelectedState() throws Exception {
    fleet
        .install()
        .addDevice("dev1", "host1", Optional.of(deviceWithRequired("dev1", "pool", "shared")))
        .allowConfig("dev1", true);
    when(labInfoProvider.getLabInfoAsync(
            argThat(req ->
                req.getLabQuery().getFilter().getDeviceFilter().getDeviceMatchConditionCount() > 0
                    && req.getLabQuery()
                        .getFilter()
                        .getDeviceFilter()
                        .getDeviceMatchCondition(0)
                        .hasDimensionMatchCondition()),
            eq(SELF_UNIVERSE)))
        .thenReturn(immediateFailedFuture(new IllegalStateException("LabInfo suggestions failed")));

    GetBatchConfigDimensionStateResponse response =
        stateHandler
            .getBatchConfigDimensionState(
                GetBatchConfigDimensionStateRequest.newBuilder()
                    .addDevices(target("dev1", "host1"))
                    .setDimensionName("pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .build(),
                Optional.of("alice"))
            .get();

    assertThat(response.getSharedValues().getValuesList()).containsExactly("shared");
    assertThat(response.getOtherValueSuggestionsList()).isEmpty();
  }

  @Test
  public void getState_1pSubtractsSelectedReadOnlyCounts_andNeverLoadsGlobalConfig()
      throws Exception {
    fleet
        .install()
        .addDevice("dev1", "host1", Optional.of(deviceWithRequired("dev1", "pool", "shared")))
        .addDevice("dev2", "host1", Optional.of(deviceWithRequired("dev2", "pool", "only-on-ro")))
        .addDevice("dev3", "host2", Optional.of(deviceWithRequired("dev3", "pool", "ro-shared")))
        .allowConfig("dev1", true)
        .allowConfig("dev2", false)
        .allowConfig("dev3", false)
        .setFleetQueryResponse(
            labInfoWithDimensions(
                requiredDims("pool", "shared"),
                requiredDims("pool", "shared"),
                requiredDims("pool", "only-on-ro"),
                requiredDims("pool", "ro-shared"),
                requiredDims("pool", "ro-shared"),
                requiredDims("pool", "ro-shared"),
                requiredDims("pool", "popular"),
                requiredDims("pool", "popular"),
                requiredDims("pool", "popular"),
                requiredDims("pool", "alpha"),
                requiredDims("pool", "alpha")));

    GetBatchConfigDimensionStateResponse response =
        stateHandler
            .getBatchConfigDimensionState(
                GetBatchConfigDimensionStateRequest.newBuilder()
                    .addDevices(target("dev1", "host1"))
                    .addDevices(target("dev2", "host1"))
                    .addDevices(target("dev3", "host2"))
                    .setDimensionName("pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .build(),
                Optional.of("alice"))
            .get();

    verify(configurationProvider, never()).getGlobalConfig(any());
    assertThat(response.getSharedValues())
        .isEqualTo(
            BatchDimensionSharedValues.newBuilder()
                .addValues("shared")
                .setMatchesTemplate(false)
                .setDeviceCount(1)
                .build());
    assertThat(response.getCanRemove()).isTrue();
    assertThat(response.hasTemplateSuggestion()).isFalse();
    assertThat(response.getOtherValueSuggestionsList())
        .containsExactly(
            DimensionValueSuggestion.newBuilder()
                .addValues("popular")
                .setUsedOnOtherDevicesCount(3)
                .build(),
            DimensionValueSuggestion.newBuilder()
                .addValues("alpha")
                .setUsedOnOtherDevicesCount(2)
                .build(),
            DimensionValueSuggestion.newBuilder()
                .addValues("ro-shared")
                .setUsedOnOtherDevicesCount(2)
                .build())
        .inOrder();
    assertThat(response.getReadOnlyDevicesList())
        .containsExactly(
            ReadOnlyDevice.newBuilder()
                .setDeviceId("dev2")
                .setHostName("host1")
                .setReadOnlyReason(BatchDeviceConfigHelper.REASON_NO_PERMISSION)
                .build(),
            ReadOnlyDevice.newBuilder()
                .setDeviceId("dev3")
                .setHostName("host2")
                .setReadOnlyReason(BatchDeviceConfigHelper.REASON_NO_PERMISSION)
                .build())
        .inOrder();
  }

  @Test
  public void getState_validationAndAvailabilityErrors() {
    assertFeStatus(
        Status.Code.INVALID_ARGUMENT,
        stateHandler.getBatchConfigDimensionState(
            GetBatchConfigDimensionStateRequest.newBuilder()
                .setDimensionName("model")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .build(),
            Optional.of("alice")));

    GetBatchConfigDimensionStateRequest.Builder tooMany =
        GetBatchConfigDimensionStateRequest.newBuilder()
            .setDimensionName("pool")
            .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED);
    IntStream.range(0, BatchDeviceConfigHelper.MAX_BATCH_DEVICE_IDS + 1)
        .forEach(i -> tooMany.addDevices(target("dev-" + i, "host1")));
    assertFeStatus(
        Status.Code.INVALID_ARGUMENT,
        stateHandler.getBatchConfigDimensionState(tooMany.build(), Optional.of("alice")));

    enterAtsMode();
    flags.set("fe_connect_to_config_server", "false");
    assertFeStatus(
        Status.Code.FAILED_PRECONDITION,
        stateHandler.getBatchConfigDimensionState(
            GetBatchConfigDimensionStateRequest.newBuilder()
                .setDimensionName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .build(),
            Optional.of("alice")));
  }

  @Test
  public void preview_setValues_groupsDiffsLargestFirst_alreadyMatches_andReadOnly()
      throws Exception {
    fleet
        .install()
        .addDevice("dev-unset", "host1", Optional.empty())
        .addDevice(
            "dev-change1",
            "host1",
            Optional.of(deviceWithRequired("dev-change1", "pool", "keep", "drop")))
        .addDevice(
            "dev-change2",
            "host2",
            Optional.of(deviceWithRequired("dev-change2", "pool", "drop", "keep")))
        .addDevice(
            "dev-match",
            "host1",
            Optional.of(deviceWithRequired("dev-match", "pool", "add", "keep")))
        .addDevice("dev-ro", "host3", Optional.of(deviceWithRequired("dev-ro", "pool", "drop")))
        .allowConfig("dev-unset", true)
        .allowConfig("dev-change1", true)
        .allowConfig("dev-change2", true)
        .allowConfig("dev-match", true)
        .allowConfig("dev-ro", false);

    PreviewBatchDeviceDimensionConfigUpdateResponse response =
        previewHandler
            .previewBatchDeviceDimensionConfigUpdate(
                PreviewBatchDeviceDimensionConfigUpdateRequest.newBuilder()
                    .addDevices(target("dev-unset", "host1"))
                    .addDevices(target("dev-change1", "host1"))
                    .addDevices(target("dev-change2", "host2"))
                    .addDevices(target("dev-match", "host1"))
                    .addDevices(target("dev-ro", "host3"))
                    .setDimensionName("pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .setTarget(
                        TargetDimensionValues.newBuilder()
                            .setValueList(
                                DimensionValueList.newBuilder().addValues("keep").addValues("add")))
                    .build(),
                Optional.of("alice"))
            .get();

    assertThat(response.getGroupsList())
        .containsExactly(
            BatchDimensionChangeGroup.newBuilder()
                .addKeptValues("keep")
                .addRemovedValues("drop")
                .addAddedValues("add")
                .setHostCount(2)
                .addDevices(target("dev-change1", "host1"))
                .addDevices(target("dev-change2", "host2"))
                .build(),
            BatchDimensionChangeGroup.newBuilder()
                .addAddedValues("keep")
                .addAddedValues("add")
                .setHostCount(1)
                .addDevices(target("dev-unset", "host1"))
                .build())
        .inOrder();
    assertThat(response.getAlreadyMatchesCount()).isEqualTo(1);
    assertThat(response.getReadOnlyDevicesList())
        .containsExactly(
            ReadOnlyDevice.newBuilder()
                .setDeviceId("dev-ro")
                .setHostName("host3")
                .setReadOnlyReason(BatchDeviceConfigHelper.REASON_NO_PERMISSION)
                .build());
  }

  @Test
  public void preview_clearValues_removesCurrentValues_andCountsUnsetAsAlreadyMatches()
      throws Exception {
    fleet
        .install()
        .addDevice("dev1", "host1", Optional.of(deviceWithSupported("dev1", "label", "a", "b")))
        .addDevice("dev2", "host1", Optional.empty())
        .addDevice("dev3", "host2", Optional.of(deviceWithSupported("dev3", "label", "a")))
        .allowConfig("dev1", true)
        .allowConfig("dev2", true)
        .allowConfig("dev3", false);

    PreviewBatchDeviceDimensionConfigUpdateResponse response =
        previewHandler
            .previewBatchDeviceDimensionConfigUpdate(
                PreviewBatchDeviceDimensionConfigUpdateRequest.newBuilder()
                    .addDevices(target("dev1", "host1"))
                    .addDevices(target("dev2", "host1"))
                    .addDevices(target("dev3", "host2"))
                    .setDimensionName("label")
                    .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                    .setTarget(
                        TargetDimensionValues.newBuilder()
                            .setClearValues(ClearDimensionValues.getDefaultInstance()))
                    .build(),
                Optional.of("alice"))
            .get();

    assertThat(response.getGroupsList())
        .containsExactly(
            BatchDimensionChangeGroup.newBuilder()
                .addRemovedValues("a")
                .addRemovedValues("b")
                .setHostCount(1)
                .addDevices(target("dev1", "host1"))
                .build());
    assertThat(response.getAlreadyMatchesCount()).isEqualTo(1);
    assertThat(response.getReadOnlyDevicesList())
        .containsExactly(
            ReadOnlyDevice.newBuilder()
                .setDeviceId("dev3")
                .setHostName("host2")
                .setReadOnlyReason(BatchDeviceConfigHelper.REASON_NO_PERMISSION)
                .build());
  }

  @Test
  public void preview_validationAndAvailabilityErrors() {
    assertFeStatus(
        Status.Code.INVALID_ARGUMENT,
        previewHandler.previewBatchDeviceDimensionConfigUpdate(
            PreviewBatchDeviceDimensionConfigUpdateRequest.newBuilder()
                .setDimensionName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .build(),
            Optional.of("alice")));

    assertFeStatus(
        Status.Code.INVALID_ARGUMENT,
        previewHandler.previewBatchDeviceDimensionConfigUpdate(
            PreviewBatchDeviceDimensionConfigUpdateRequest.newBuilder()
                .setDimensionName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .setTarget(
                    TargetDimensionValues.newBuilder()
                        .setValueList(DimensionValueList.newBuilder().addValues("  ")))
                .build(),
            Optional.of("alice")));

    assertFeStatus(
        Status.Code.INVALID_ARGUMENT,
        previewHandler.previewBatchDeviceDimensionConfigUpdate(
            PreviewBatchDeviceDimensionConfigUpdateRequest.newBuilder()
                .setDimensionName("model")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .setTarget(
                    TargetDimensionValues.newBuilder()
                        .setClearValues(ClearDimensionValues.getDefaultInstance()))
                .build(),
            Optional.of("alice")));

    PreviewBatchDeviceDimensionConfigUpdateRequest.Builder tooMany =
        PreviewBatchDeviceDimensionConfigUpdateRequest.newBuilder()
            .setDimensionName("pool")
            .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
            .setTarget(
                TargetDimensionValues.newBuilder()
                    .setClearValues(ClearDimensionValues.getDefaultInstance()));
    IntStream.range(0, BatchDeviceConfigHelper.MAX_BATCH_DEVICE_IDS + 1)
        .forEach(i -> tooMany.addDevices(target("dev-" + i, "host1")));
    assertFeStatus(
        Status.Code.INVALID_ARGUMENT,
        previewHandler.previewBatchDeviceDimensionConfigUpdate(
            tooMany.build(), Optional.of("alice")));

    enterAtsMode();
    flags.set("fe_connect_to_config_server", "false");
    assertFeStatus(
        Status.Code.FAILED_PRECONDITION,
        previewHandler.previewBatchDeviceDimensionConfigUpdate(
            PreviewBatchDeviceDimensionConfigUpdateRequest.newBuilder()
                .setDimensionName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .setTarget(
                    TargetDimensionValues.newBuilder()
                        .setClearValues(ClearDimensionValues.getDefaultInstance()))
                .build(),
            Optional.of("alice")));
  }

  private static DeviceTarget target(String deviceId, String hostName) {
    return DeviceTarget.newBuilder().setDeviceId(deviceId).setHostName(hostName).build();
  }

  private static DeviceCompositeDimension requiredDims(String name, String... values) {
    DeviceCompositeDimension.Builder builder = DeviceCompositeDimension.newBuilder();
    Arrays.stream(values)
        .forEach(value ->
            builder.addRequiredDimension(
                DeviceDimension.newBuilder().setName(name).setValue(value)));
    return builder.build();
  }

  private static DeviceCompositeDimension supportedDims(String name, String... values) {
    DeviceCompositeDimension.Builder builder = DeviceCompositeDimension.newBuilder();
    Arrays.stream(values)
        .forEach(value ->
            builder.addSupportedDimension(
                DeviceDimension.newBuilder().setName(name).setValue(value)));
    return builder.build();
  }

  private static DeviceConfig deviceWithRequired(String id, String name, String... values) {
    return DeviceConfig.newBuilder()
        .setUuid(id)
        .setBasicConfig(
            BasicDeviceConfig.newBuilder().setCompositeDimension(requiredDims(name, values)))
        .build();
  }

  private static DeviceConfig deviceWithSupported(String id, String name, String... values) {
    return DeviceConfig.newBuilder()
        .setUuid(id)
        .setBasicConfig(
            BasicDeviceConfig.newBuilder().setCompositeDimension(supportedDims(name, values)))
        .build();
  }

  private static LabConfig hostManagedLabConfig(
      String hostName, DeviceCompositeDimension defaultDims) {
    return LabConfig.newBuilder()
        .setHostName(hostName)
        .setHostProperties(
            HostProperties.newBuilder()
                .addHostProperty(
                    HostProperty.newBuilder().setKey("device_config_mode").setValue("host")))
        .setDefaultDeviceConfig(BasicDeviceConfig.newBuilder().setCompositeDimension(defaultDims))
        .build();
  }

  private static DeviceInfo deviceLocatorInfo(String deviceId, String hostName) {
    return DeviceInfo.newBuilder()
        .setDeviceLocator(
            DeviceLocator.newBuilder()
                .setId(deviceId)
                .setLabLocator(LabLocator.newBuilder().setHostName(hostName)))
        .build();
  }

  private static LabData labData(String hostName, DeviceInfo... devices) {
    return LabData.newBuilder()
        .setLabInfo(
            LabInfo.newBuilder().setLabLocator(LabLocator.newBuilder().setHostName(hostName)))
        .setDeviceList(DeviceList.newBuilder().addAllDeviceInfo(Arrays.asList(devices)))
        .build();
  }

  private static GetLabInfoResponse atsLabView(LabData... labs) {
    return GetLabInfoResponse.newBuilder()
        .setLabQueryResult(
            LabQueryResult.newBuilder()
                .setLabView(LabView.newBuilder().addAllLabData(Arrays.asList(labs))))
        .build();
  }

  private static GetLabInfoResponse labInfoWithDimensions(DeviceCompositeDimension... composites) {
    DeviceList.Builder devices = DeviceList.newBuilder();
    Arrays.stream(composites)
        .forEach(composite ->
            devices.addDeviceInfo(
                DeviceInfo.newBuilder()
                    .setDeviceFeature(
                        DeviceFeature.newBuilder().setCompositeDimension(composite))));
    return GetLabInfoResponse.newBuilder()
        .setLabQueryResult(
            LabQueryResult.newBuilder()
                .setLabView(
                    LabView.newBuilder().addLabData(LabData.newBuilder().setDeviceList(devices))))
        .build();
  }

  private static void assertFeStatus(Status.Code expectedCode, Future<?> future) {
    ExecutionException ex = assertThrows(ExecutionException.class, future::get);
    assertThat(ex).hasCauseThat().isInstanceOf(FeServiceException.class);
    assertThat(((FeServiceException) ex.getCause()).getCode()).isEqualTo(expectedCode);
  }
}
