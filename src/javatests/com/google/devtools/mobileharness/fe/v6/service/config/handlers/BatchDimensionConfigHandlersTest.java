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

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.truth.Truth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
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
import com.google.devtools.mobileharness.api.query.proto.FilterProto.DeviceFilter.DeviceMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceList;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult.LabView;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigPusherHelper;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.config.util.FakeBatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchDimensionFailure;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetDeviceDimensionConfigsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetDeviceDimensionConfigsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateDeviceDimensionConfigsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateDeviceDimensionConfigsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ClearDimensionValues;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceConfigChangeStatus;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionValueList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigDimensionKeySuggestionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigDimensionKeySuggestionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigDimensionKeySuggestionsResponse.DimensionKeySuggestion;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigOptionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetBatchConfigOptionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDimensionValueSuggestionsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDimensionValueSuggestionsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDimensionValueSuggestionsResponse.CandidateDimensionValue;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostConfigSection;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TargetDimensionValues;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateError;
import com.google.devtools.mobileharness.fe.v6.service.proto.search.Fleet;
import com.google.devtools.mobileharness.fe.v6.service.search.refresh.DimensionCatalogStore;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.IamPermissionChecker;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.DeviceDimensionSummary;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetAllDeviceDimensionsRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetAllDeviceDimensionsResponse;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.devtools.mobileharness.shared.util.flags.core.SetFlags;
import com.google.inject.Guice;
import com.google.inject.assistedinject.FactoryModuleBuilder;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import io.grpc.Status;
import java.util.Arrays;
import java.util.Map;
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
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class BatchDimensionConfigHandlersTest {

  private static final UniverseScope SELF_UNIVERSE = UniverseScope.SELF;

  private static final GetDimensionValueSuggestionsRequest POOL_SUGGESTIONS =
      GetDimensionValueSuggestionsRequest.newBuilder()
          .setDimensionName("pool")
          .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
          .build();

  private static final GetDimensionValueSuggestionsRequest LABEL_SUGGESTIONS =
      GetDimensionValueSuggestionsRequest.newBuilder()
          .setDimensionName("label")
          .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
          .build();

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

  @Inject private GetBatchConfigOptionsHandler getBatchConfigOptionsHandler;

  @Inject
  private GetBatchConfigDimensionKeySuggestionsHandler getBatchConfigDimensionKeySuggestionsHandler;

  @Inject private GetDimensionValueSuggestionsHandler getDimensionValueSuggestionsHandler;
  @Inject private BatchGetDeviceDimensionConfigsHandler batchGetDeviceDimensionConfigsHandler;

  @Inject private BatchUpdateDeviceDimensionConfigsHandler batchUpdateDeviceDimensionConfigsHandler;

  @Inject private DimensionCatalogStore dimensionCatalogStore;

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
  public void getBatchConfigOptions_returnsCuratedWithDescriptionsAndGatesDisabledServer()
      throws Exception {
    GetBatchConfigOptionsResponse internalResponse =
        getBatchConfigOptionsHandler
            .getBatchConfigOptions(GetBatchConfigOptionsRequest.getDefaultInstance())
            .get();

    assertThat(internalResponse.getEnabled()).isTrue();
    assertThat(internalResponse.getAllowCustomDimensions()).isTrue();
    assertThat(internalResponse.getDimensionsList()).hasSize(3);
    assertThat(internalResponse.getDimensions(0).getDimensionName()).isEqualTo("pool");
    assertThat(internalResponse.getDimensions(0).getDimensionList())
        .isEqualTo(DimensionList.DIMENSION_LIST_REQUIRED);
    assertThat(internalResponse.getDimensions(0).getDescription())
        .isEqualTo("Restricts the device to jobs that request this pool");
    assertThat(internalResponse.getDimensions(1).getDimensionName()).isEqualTo("label");
    assertThat(internalResponse.getDimensions(1).getDescription()).isNotEmpty();
    assertThat(internalResponse.getDimensions(2).getDimensionName()).isEqualTo("cluster");

    enterAtsMode();
    GetBatchConfigOptionsResponse atsResponse =
        getBatchConfigOptionsHandler
            .getBatchConfigOptions(GetBatchConfigOptionsRequest.getDefaultInstance())
            .get();

    assertThat(atsResponse.getEnabled()).isTrue();
    assertThat(atsResponse.getAllowCustomDimensions()).isTrue();
    assertThat(atsResponse.getDimensionsList()).hasSize(4);
    assertThat(atsResponse.getDimensions(0).getDimensionName()).isEqualTo("recovery");
    assertThat(atsResponse.getDimensions(0).getDescription())
        .isEqualTo("Recovery action between tests, such as wipe or test_harness");
    assertThat(atsResponse.getDimensions(1).getDimensionName()).isEqualTo("skip_suw_app");
    assertThat(atsResponse.getDimensions(2).getDimensionName()).isEqualTo("pool");
    assertThat(atsResponse.getDimensions(3).getDimensionName()).isEqualTo("persist_test_harness");
    assertThat(atsResponse.getDimensions(3).getDescription())
        .isEqualTo(
            "Only accepts jobs that keep persistent test harness mode off (value must be false)");

    flags.set("fe_connect_to_config_server", "false");
    GetBatchConfigOptionsResponse disabledResponse =
        getBatchConfigOptionsHandler
            .getBatchConfigOptions(GetBatchConfigOptionsRequest.getDefaultInstance())
            .get();
    assertThat(disabledResponse.getEnabled()).isFalse();
    assertThat(disabledResponse.getDimensionsList()).isEmpty();
    assertThat(disabledResponse.getAllowCustomDimensions()).isFalse();
  }

  @Test
  public void getBatchConfigDimensionKeySuggestions_returnsDescriptionsAndBlockedNames()
      throws Exception {
    dimensionCatalogStore.setDimensionCounts(
        Fleet.FLEET_SELF, ImmutableMap.of("label", 4, "custom_team_tag", 2, "model", 100));
    fleet
        .install()
        .addDevice(
            "dev1",
            "host1",
            Optional.of(
                DeviceConfig.newBuilder()
                    .setUuid("dev1")
                    .setBasicConfig(
                        BasicDeviceConfig.newBuilder()
                            .setCompositeDimension(
                                DeviceCompositeDimension.newBuilder()
                                    .addSupportedDimension(
                                        DeviceDimension.newBuilder()
                                            .setName("custom_team_tag")
                                            .setValue("team_a"))
                                    .addSupportedDimension(
                                        DeviceDimension.newBuilder()
                                            .setName("pool")
                                            .setValue("custom_pool"))))
                    .build()));

    GetBatchConfigDimensionKeySuggestionsResponse response =
        getBatchConfigDimensionKeySuggestionsHandler
            .getBatchConfigDimensionKeySuggestions(
                GetBatchConfigDimensionKeySuggestionsRequest.newBuilder()
                    .addDevices(target("dev1", "host1"))
                    .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                    .build())
            .get();

    assertThat(response.getBlockedDimensionNamesList())
        .containsAtLeast("model", "subdevice_dimensions");
    assertThat(response.getBlockedDimensionNamesList()).isInOrder();
    assertThat(response.getSuggestionsList())
        .containsExactly(
            DimensionKeySuggestion.newBuilder()
                .setDimensionName("custom_team_tag")
                .setSelectedDeviceCount(1)
                .setFleetDeviceCount(2)
                .build(),
            // "pool" is curated only in DIMENSION_LIST_REQUIRED, so it carries no description here.
            DimensionKeySuggestion.newBuilder()
                .setDimensionName("pool")
                .setSelectedDeviceCount(1)
                .setFleetDeviceCount(1)
                .build(),
            DimensionKeySuggestion.newBuilder()
                .setDimensionName("label")
                .setSelectedDeviceCount(0)
                .setFleetDeviceCount(4)
                .setDescription("Tags the device for test selection and grouping")
                .build(),
            DimensionKeySuggestion.newBuilder()
                .setDimensionName("cluster")
                .setSelectedDeviceCount(0)
                .setFleetDeviceCount(0)
                .setDescription("Identifies the cluster the device belongs to")
                .build())
        .inOrder();

    enterAtsMode();
    when(labInfoProvider.getLabInfoAsync(any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateFuture(GetLabInfoResponse.getDefaultInstance()));
    GetBatchConfigDimensionKeySuggestionsResponse atsResponse =
        getBatchConfigDimensionKeySuggestionsHandler
            .getBatchConfigDimensionKeySuggestions(
                GetBatchConfigDimensionKeySuggestionsRequest.newBuilder()
                    .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                    .build())
            .get();
    assertThat(atsResponse.getBlockedDimensionNamesList())
        .containsAtLeast("model", "subdevice_dimensions");
    assertThat(atsResponse.getSuggestionsList())
        .containsExactly(
            DimensionKeySuggestion.newBuilder()
                .setDimensionName("recovery")
                .setSelectedDeviceCount(0)
                .setFleetDeviceCount(0)
                .setDescription("Recovery action between tests, such as wipe or test_harness")
                .build(),
            DimensionKeySuggestion.newBuilder()
                .setDimensionName("skip_suw_app")
                .setSelectedDeviceCount(0)
                .setFleetDeviceCount(0)
                .setDescription("Setup wizard packages disabled on the device during preparation")
                .build())
        .inOrder();
  }

  @Test
  public void getBatchConfigDimensionKeySuggestions_internalSupported_usesGetAllDeviceDimensions()
      throws Exception {
    switchablePolicy.addExtraSystemDetectedDimension("custom_blocked_dim");
    DeviceConfig dev1Config =
        DeviceConfig.newBuilder()
            .setUuid("dev1")
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName("custom_team_tag")
                                    .setValue("team_a"))
                            .addSupportedDimension(
                                DeviceDimension.newBuilder().setName("model").setValue("Pixel 8"))))
            .build();
    when(configurationProvider.getDeviceConfigs(ImmutableList.of("dev1"), SELF_UNIVERSE))
        .thenReturn(immediateFuture(ImmutableList.of(dev1Config)));

    GetAllDeviceDimensionsResponse allDimensions =
        GetAllDeviceDimensionsResponse.newBuilder()
            .addDimensions(DeviceDimensionSummary.newBuilder().setName("model").setDeviceCount(100))
            .addDimensions(
                DeviceDimensionSummary.newBuilder().setName("custom_blocked_dim").setDeviceCount(9))
            .addDimensions(DeviceDimensionSummary.newBuilder().setName("pool").setDeviceCount(50))
            .addDimensions(DeviceDimensionSummary.newBuilder().setName("label").setDeviceCount(2))
            .addDimensions(
                DeviceDimensionSummary.newBuilder().setName("dim::label").setDeviceCount(5))
            .addDimensions(
                DeviceDimensionSummary.newBuilder().setName("custom_team_tag").setDeviceCount(1))
            .addDimensions(DeviceDimensionSummary.newBuilder().setName("unused").setDeviceCount(0))
            .build();
    when(labInfoProvider.getAllDeviceDimensionsAsync(
            GetAllDeviceDimensionsRequest.getDefaultInstance(), SELF_UNIVERSE))
        .thenReturn(immediateFuture(allDimensions));

    // Include an unrecognizable device ID alongside dev1; only valid UUIDs hit getDeviceConfigs.
    GetBatchConfigDimensionKeySuggestionsRequest request =
        GetBatchConfigDimensionKeySuggestionsRequest.newBuilder()
            .addDevices(target("dev1", "host1"))
            .addDevices(target("unrecognizable device", "host1"))
            .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
            .build();

    GetBatchConfigDimensionKeySuggestionsResponse response =
        getBatchConfigDimensionKeySuggestionsHandler
            .getBatchConfigDimensionKeySuggestions(request)
            .get();

    verify(labInfoProvider)
        .getAllDeviceDimensionsAsync(
            GetAllDeviceDimensionsRequest.getDefaultInstance(), SELF_UNIVERSE);
    verify(labInfoProvider, never()).getLabInfoAsync(any(), any());

    // "pool" (curated required-only), "custom_blocked_dim" (policy system-detected), and
    // "dim::label" (invalid ':' key) are excluded from DIMENSION_LIST_SUPPORTED fleet counts
    // without double-counting "label".
    assertThat(response.getBlockedDimensionNamesList())
        .containsAtLeast("model", "custom_blocked_dim", "subdevice_dimensions");
    assertThat(response.getSuggestionsList()).hasSize(3);
    assertThat(response.getSuggestions(0).getDimensionName()).isEqualTo("custom_team_tag");
    assertThat(response.getSuggestions(0).getSelectedDeviceCount()).isEqualTo(1);
    assertThat(response.getSuggestions(0).getFleetDeviceCount()).isEqualTo(1);
    assertThat(response.getSuggestions(1).getDimensionName()).isEqualTo("label");
    assertThat(response.getSuggestions(1).getSelectedDeviceCount()).isEqualTo(0);
    assertThat(response.getSuggestions(1).getFleetDeviceCount()).isEqualTo(2);
    assertThat(response.getSuggestions(2).getDimensionName()).isEqualTo("cluster");
    assertThat(response.getSuggestions(2).getSelectedDeviceCount()).isEqualTo(0);
    assertThat(response.getSuggestions(2).getFleetDeviceCount()).isEqualTo(0);
  }

  @Test
  public void getBatchConfigDimensionKeySuggestions_internalRequiredAtsDefaultsAndValidation()
      throws Exception {
    // 1. Internal REQUIRED with GetAllDeviceDimensions excludes supported-only curated keys
    // ("label", "cluster") while keeping custom keys and curated "pool".
    GetAllDeviceDimensionsResponse requiredDimensions =
        GetAllDeviceDimensionsResponse.newBuilder()
            .addDimensions(DeviceDimensionSummary.newBuilder().setName("label").setDeviceCount(10))
            .addDimensions(DeviceDimensionSummary.newBuilder().setName("cluster").setDeviceCount(8))
            .addDimensions(
                DeviceDimensionSummary.newBuilder().setName("custom_req").setDeviceCount(1))
            .build();
    when(labInfoProvider.getAllDeviceDimensionsAsync(
            GetAllDeviceDimensionsRequest.getDefaultInstance(), SELF_UNIVERSE))
        .thenReturn(immediateFuture(requiredDimensions));

    GetBatchConfigDimensionKeySuggestionsResponse reqResponse =
        getBatchConfigDimensionKeySuggestionsHandler
            .getBatchConfigDimensionKeySuggestions(
                GetBatchConfigDimensionKeySuggestionsRequest.newBuilder()
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .build())
            .get();
    assertThat(reqResponse.getSuggestionsList()).hasSize(2);
    assertThat(reqResponse.getSuggestions(0).getDimensionName()).isEqualTo("custom_req");
    assertThat(reqResponse.getSuggestions(0).getFleetDeviceCount()).isEqualTo(1);
    assertThat(reqResponse.getSuggestions(1).getDimensionName()).isEqualTo("pool");
    assertThat(reqResponse.getSuggestions(1).getFleetDeviceCount()).isEqualTo(0);
    verify(labInfoProvider)
        .getAllDeviceDimensionsAsync(
            GetAllDeviceDimensionsRequest.getDefaultInstance(), SELF_UNIVERSE);

    // 2. ATS mode returns ATS curated keys plus custom keys present in stored ATS DeviceConfigs,
    // never 1P curated defaults.
    when(labInfoProvider.getLabInfoAsync(any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateFuture(GetLabInfoResponse.getDefaultInstance()));
    enterAtsMode();
    GetBatchConfigDimensionKeySuggestionsResponse atsSupportedEmpty =
        getBatchConfigDimensionKeySuggestionsHandler
            .getBatchConfigDimensionKeySuggestions(
                GetBatchConfigDimensionKeySuggestionsRequest.newBuilder()
                    .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                    .build())
            .get();
    assertThat(
            atsSupportedEmpty.getSuggestionsList().stream()
                .map(DimensionKeySuggestion::getDimensionName))
        .containsExactly("recovery", "skip_suw_app")
        .inOrder();

    DeviceConfig atsConfig =
        DeviceConfig.newBuilder()
            .setUuid("dev1")
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addRequiredDimension(
                                DeviceDimension.newBuilder().setName("pool").setValue("ats_pool"))
                            .addRequiredDimension(
                                DeviceDimension.newBuilder()
                                    .setName("non_curated_custom")
                                    .setValue("v1"))))
            .build();
    when(configurationProvider.getDeviceConfigs(ImmutableList.of("dev1"), SELF_UNIVERSE))
        .thenReturn(immediateFuture(ImmutableList.of(atsConfig)));
    GetBatchConfigDimensionKeySuggestionsResponse atsPopulatedResponse =
        getBatchConfigDimensionKeySuggestionsHandler
            .getBatchConfigDimensionKeySuggestions(
                GetBatchConfigDimensionKeySuggestionsRequest.newBuilder()
                    .addDevices(target("dev1", "host1"))
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .build())
            .get();
    assertThat(atsPopulatedResponse.getSuggestionsList()).hasSize(3);
    assertThat(atsPopulatedResponse.getSuggestions(0).getDimensionName())
        .isEqualTo("non_curated_custom");
    assertThat(atsPopulatedResponse.getSuggestions(0).getSelectedDeviceCount()).isEqualTo(1);
    assertThat(atsPopulatedResponse.getSuggestions(1).getDimensionName()).isEqualTo("pool");
    assertThat(atsPopulatedResponse.getSuggestions(1).getSelectedDeviceCount()).isEqualTo(1);
    assertThat(atsPopulatedResponse.getSuggestions(2).getDimensionName())
        .isEqualTo("persist_test_harness");
    assertThat(atsPopulatedResponse.getSuggestions(2).getSelectedDeviceCount()).isEqualTo(0);

    // 3. Unspecified dimensionList and >1000 devices -> INVALID_ARGUMENT
    assertInvalidArgument(
        getBatchConfigDimensionKeySuggestionsHandler.getBatchConfigDimensionKeySuggestions(
            GetBatchConfigDimensionKeySuggestionsRequest.getDefaultInstance()),
        "Dimension list must be");
    assertInvalidArgument(
        getBatchConfigDimensionKeySuggestionsHandler.getBatchConfigDimensionKeySuggestions(
            GetBatchConfigDimensionKeySuggestionsRequest.newBuilder()
                .addAllDevices(tooManyTargets())
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .build()),
        "at most 1000 devices");

    // 4. Disabled config server in ATS -> FAILED_PRECONDITION
    flags.set("fe_connect_to_config_server", "false");
    assertFailedPrecondition(
        getBatchConfigDimensionKeySuggestionsHandler.getBatchConfigDimensionKeySuggestions(
            GetBatchConfigDimensionKeySuggestionsRequest.newBuilder()
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .build()));
  }

  @Test
  public void getBatchConfigDimensionKeySuggestions_internal_readsFleetCountsFromDimensionCatalog()
      throws Exception {
    dimensionCatalogStore.setDimensionCounts(
        Fleet.FLEET_SELF,
        ImmutableMap.of(
            "model", 100, "pool", 50, "label", 2, "dim::label", 5, "custom_team_tag", 3));
    fleet
        .install()
        .addDevice(
            "dev1",
            "host1",
            Optional.of(
                DeviceConfig.newBuilder()
                    .setUuid("dev1")
                    .setBasicConfig(
                        BasicDeviceConfig.newBuilder()
                            .setCompositeDimension(
                                DeviceCompositeDimension.newBuilder()
                                    .addSupportedDimension(
                                        DeviceDimension.newBuilder()
                                            .setName("custom_team_tag")
                                            .setValue("team_a"))))
                    .build()));

    GetBatchConfigDimensionKeySuggestionsResponse response =
        getBatchConfigDimensionKeySuggestionsHandler
            .getBatchConfigDimensionKeySuggestions(
                GetBatchConfigDimensionKeySuggestionsRequest.newBuilder()
                    .addDevices(target("dev1", "host1"))
                    .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                    .build())
            .get();

    // The catalog replaces the fleet-wide master call; the selected devices are still read live.
    verify(labInfoProvider, never()).getAllDeviceDimensionsAsync(any(), any());
    verify(configurationProvider).getDeviceConfigs(ImmutableList.of("dev1"), SELF_UNIVERSE);
    assertThat(response.getSuggestionsList())
        .containsExactly(
            dimensionKeySuggestion(
                "custom_team_tag", /* selectedCount= */ 1, /* fleetCount= */ 3, ""),
            dimensionKeySuggestion(
                "label",
                /* selectedCount= */ 0,
                /* fleetCount= */ 2,
                "Tags the device for test selection and grouping"),
            dimensionKeySuggestion(
                "cluster",
                /* selectedCount= */ 0,
                /* fleetCount= */ 0,
                "Identifies the cluster the device belongs to"))
        .inOrder();
  }

  @Test
  public void getDimensionValueSuggestions_preFiltersByDimensionAndRanksByDeviceCount()
      throws Exception {
    GetLabInfoResponse labInfoResponse =
        GetLabInfoResponse.newBuilder()
            .setLabQueryResult(
                LabQueryResult.newBuilder()
                    .setLabView(
                        LabView.newBuilder()
                            .addLabData(
                                LabData.newBuilder()
                                    .setDeviceList(
                                        DeviceList.newBuilder()
                                            .addDeviceInfo(
                                                DeviceInfo.newBuilder()
                                                    .setDeviceLocator(
                                                        DeviceLocator.newBuilder().setId("dev1"))
                                                    .setDeviceFeature(
                                                        DeviceFeature.newBuilder()
                                                            .setCompositeDimension(
                                                                DeviceCompositeDimension
                                                                    .newBuilder()
                                                                    .addRequiredDimension(
                                                                        DeviceDimension.newBuilder()
                                                                            .setName("pool")
                                                                            .setValue("shared")))))
                                            .addDeviceInfo(
                                                DeviceInfo.newBuilder()
                                                    .setDeviceLocator(
                                                        DeviceLocator.newBuilder().setId("dev2"))
                                                    .setDeviceFeature(
                                                        DeviceFeature.newBuilder()
                                                            .setCompositeDimension(
                                                                DeviceCompositeDimension
                                                                    .newBuilder()
                                                                    .addRequiredDimension(
                                                                        DeviceDimension.newBuilder()
                                                                            .setName("pool")
                                                                            .setValue("shared")))))
                                            .addDeviceInfo(
                                                DeviceInfo.newBuilder()
                                                    .setDeviceLocator(
                                                        DeviceLocator.newBuilder().setId("dev3")))
                                            .addDeviceInfo(
                                                DeviceInfo.newBuilder()
                                                    .setDeviceLocator(
                                                        DeviceLocator.newBuilder().setId("dev4"))
                                                    .setDeviceFeature(
                                                        DeviceFeature.newBuilder()
                                                            .setCompositeDimension(
                                                                DeviceCompositeDimension
                                                                    .newBuilder()
                                                                    .addSupportedDimension(
                                                                        DeviceDimension.newBuilder()
                                                                            .setName("pool")
                                                                            .setValue(
                                                                                "supported_only")))))
                                            .addDeviceInfo(
                                                DeviceInfo.newBuilder()
                                                    .setDeviceLocator(
                                                        DeviceLocator.newBuilder().setId("dev5"))
                                                    .setDeviceFeature(
                                                        DeviceFeature.newBuilder()
                                                            .setCompositeDimension(
                                                                DeviceCompositeDimension
                                                                    .newBuilder()
                                                                    .addRequiredDimension(
                                                                        DeviceDimension.newBuilder()
                                                                            .setName("pool")
                                                                            .setValue("Shared")))))
                                            .addDeviceInfo(
                                                DeviceInfo.newBuilder()
                                                    .setDeviceLocator(
                                                        DeviceLocator.newBuilder().setId("dev6"))
                                                    .setDeviceFeature(
                                                        DeviceFeature.newBuilder()
                                                            .setCompositeDimension(
                                                                DeviceCompositeDimension
                                                                    .newBuilder()
                                                                    .addRequiredDimension(
                                                                        DeviceDimension.newBuilder()
                                                                            .setName("pool")
                                                                            .setValue(
                                                                                "Dedicated")))))))))
            .build();
    fleet.install().setFleetQueryResponse(labInfoResponse);

    GetDimensionValueSuggestionsRequest request =
        GetDimensionValueSuggestionsRequest.newBuilder()
            .setDimensionName("pool")
            .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
            .build();

    GetDimensionValueSuggestionsResponse response =
        getDimensionValueSuggestionsHandler.getDimensionValueSuggestions(request).get();

    ArgumentCaptor<GetLabInfoRequest> reqCaptor = ArgumentCaptor.forClass(GetLabInfoRequest.class);
    verify(labInfoProvider).getLabInfoAsync(reqCaptor.capture(), eq(SELF_UNIVERSE));
    assertThat(reqCaptor.getValue().getPage().getLimit()).isEqualTo(0);
    assertThat(reqCaptor.getValue().getUseRealtimeData()).isFalse();
    DeviceMatchCondition filterCondition =
        reqCaptor.getValue().getLabQuery().getFilter().getDeviceFilter().getDeviceMatchCondition(0);
    assertThat(filterCondition.getDimensionMatchCondition().getCondition().getKey())
        .isEqualTo("pool");
    assertThat(
            filterCondition
                .getDimensionMatchCondition()
                .getCondition()
                .getValueCondition()
                .getLengthMatch()
                .getGreaterThanOrEqual()
                .getMinValue())
        .isEqualTo(1);
    assertThat(
            reqCaptor
                .getValue()
                .getLabQuery()
                .getMask()
                .getDeviceInfoMask()
                .getRequiredDimensionsMask()
                .getDimensionNamesList())
        .containsExactly("pool");

    // dev3 has no pool value, dev4 carries pool only in supported_dimension, dev5's "Shared"
    // stays case-distinct from "shared", and equal-count suggestions ("Dedicated" and "Shared")
    // break ties lexicographically.
    assertThat(response.getCandidateValuesList()).hasSize(3);
    assertThat(response.getCandidateValues(0).getValuesList()).containsExactly("shared");
    assertThat(response.getCandidateValues(0).getDeviceCount()).isEqualTo(2);
    assertThat(response.getCandidateValues(1).getValuesList()).containsExactly("Dedicated");
    assertThat(response.getCandidateValues(1).getDeviceCount()).isEqualTo(1);
    assertThat(response.getCandidateValues(2).getValuesList()).containsExactly("Shared");
    assertThat(response.getCandidateValues(2).getDeviceCount()).isEqualTo(1);
  }

  @Test
  public void getDimensionValueSuggestions_handlesEmptyNameSupportedListAtsAndValidation()
      throws Exception {
    // 1. Empty dimension name returns INVALID_ARGUMENT without touching backends
    assertInvalidArgument(
        getDimensionValueSuggestionsHandler.getDimensionValueSuggestions(
            GetDimensionValueSuggestionsRequest.getDefaultInstance()),
        "Dimension name must not be empty");
    verify(labInfoProvider, never()).getLabInfoAsync(any(), any());

    // 2. Internal SUPPORTED with missing LabView
    when(labInfoProvider.getLabInfoAsync(any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateFuture(GetLabInfoResponse.getDefaultInstance()));
    assertThat(
            getDimensionValueSuggestionsHandler
                .getDimensionValueSuggestions(
                    GetDimensionValueSuggestionsRequest.newBuilder()
                        .setDimensionName("label")
                        .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                        .build())
                .get()
                .getCandidateValuesList())
        .isEmpty();

    ArgumentCaptor<GetLabInfoRequest> reqCaptor = ArgumentCaptor.forClass(GetLabInfoRequest.class);
    verify(labInfoProvider).getLabInfoAsync(reqCaptor.capture(), eq(SELF_UNIVERSE));
    assertThat(
            reqCaptor
                .getValue()
                .getLabQuery()
                .getMask()
                .getDeviceInfoMask()
                .getSupportedDimensionsMask()
                .getDimensionNamesList())
        .containsExactly("label");

    // 3. ATS mode with populated fleet and curated policy check
    enterAtsMode();
    GetLabInfoResponse atsLabInfo =
        GetLabInfoResponse.newBuilder()
            .setLabQueryResult(
                LabQueryResult.newBuilder()
                    .setLabView(
                        LabView.newBuilder()
                            .addLabData(
                                LabData.newBuilder()
                                    .setDeviceList(
                                        DeviceList.newBuilder()
                                            .addDeviceInfo(
                                                DeviceInfo.newBuilder()
                                                    .setDeviceLocator(
                                                        DeviceLocator.newBuilder().setId("dev1")))
                                            .addDeviceInfo(
                                                DeviceInfo.newBuilder()
                                                    .setDeviceLocator(
                                                        DeviceLocator.newBuilder().setId("dev1")))
                                            .addDeviceInfo(
                                                DeviceInfo.newBuilder()
                                                    .setDeviceLocator(
                                                        DeviceLocator.newBuilder()
                                                            .setId("unrecognizable device")))
                                            .addDeviceInfo(
                                                DeviceInfo.newBuilder()
                                                    .setDeviceLocator(
                                                        DeviceLocator.newBuilder()
                                                            .setId("dev2")))))))
            .build();
    when(labInfoProvider.getLabInfoAsync(any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateFuture(atsLabInfo));
    DeviceConfig dev1Cfg =
        DeviceConfig.newBuilder()
            .setUuid("dev1")
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(
                                DeviceDimension.newBuilder()
                                    .setName("recovery")
                                    .setValue("fastboot"))))
            .build();
    when(configurationProvider.getDeviceConfigs(ImmutableList.of("dev1", "dev2"), SELF_UNIVERSE))
        .thenReturn(immediateFuture(ImmutableList.of(dev1Cfg)));

    GetDimensionValueSuggestionsResponse atsResp =
        getDimensionValueSuggestionsHandler
            .getDimensionValueSuggestions(
                GetDimensionValueSuggestionsRequest.newBuilder()
                    .setDimensionName("recovery")
                    .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                    .build())
            .get();
    assertThat(atsResp.getCandidateValuesList()).hasSize(1);
    assertThat(atsResp.getCandidateValues(0).getValuesList()).containsExactly("fastboot");

    // Custom dimension in ATS -> suggestions from stored DeviceConfigs (none hold "label")
    assertThat(
            getDimensionValueSuggestionsHandler
                .getDimensionValueSuggestions(
                    GetDimensionValueSuggestionsRequest.newBuilder()
                        .setDimensionName("label")
                        .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                        .build())
                .get()
                .getCandidateValuesList())
        .isEmpty();

    // System-detected dimension in ATS -> INVALID_ARGUMENT
    assertInvalidArgument(
        getDimensionValueSuggestionsHandler.getDimensionValueSuggestions(
            GetDimensionValueSuggestionsRequest.newBuilder()
                .setDimensionName("model")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .build()),
        "automatically detected by OmniLab");

    // Unspecified dimensionList -> INVALID_ARGUMENT
    assertInvalidArgument(
        getDimensionValueSuggestionsHandler.getDimensionValueSuggestions(
            GetDimensionValueSuggestionsRequest.newBuilder().setDimensionName("pool").build()),
        "Dimension list must be");

    // 4. Disabled config server in ATS -> FAILED_PRECONDITION
    flags.set("fe_connect_to_config_server", "false");
    assertFailedPrecondition(
        getDimensionValueSuggestionsHandler.getDimensionValueSuggestions(
            GetDimensionValueSuggestionsRequest.newBuilder()
                .setDimensionName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .build()));
  }

  @Test
  public void getDimensionValueSuggestions_ats_targetDeviceLeavesItsOwnValuesOut()
      throws Exception {
    enterAtsMode();
    fleet
        .install()
        .addDevice("dev0", "host1", Optional.of(poolConfig("dev0", "shared")))
        .addDevice("dev1", "host1", Optional.of(poolConfig("dev1", "shared")))
        .addDevice("dev2", "host1", Optional.of(poolConfig("dev2", "dedicated")))
        .setFleetQueryResponse(fleetWithRequiredPools("shared", "shared", "dedicated"));

    assertThat(
            getDimensionValueSuggestionsHandler
                .getDimensionValueSuggestions(
                    POOL_SUGGESTIONS.toBuilder().setTargetDeviceId("dev2").build())
                .get()
                .getCandidateValuesList())
        .containsExactly(candidate(2, 2, "shared"));
    assertThat(
            getDimensionValueSuggestionsHandler
                .getDimensionValueSuggestions(
                    POOL_SUGGESTIONS.toBuilder().setTargetDeviceId("dev0").build())
                .get()
                .getCandidateValuesList())
        .containsExactly(candidate(1, 1, "dedicated"), candidate(2, 1, "shared"))
        .inOrder();
    assertThat(
            getDimensionValueSuggestionsHandler
                .getDimensionValueSuggestions(POOL_SUGGESTIONS)
                .get()
                .getCandidateValuesList())
        .containsExactly(candidate(2, 2, "shared"), candidate(1, 1, "dedicated"))
        .inOrder();
  }

  @Test
  public void getDimensionValueSuggestions_internal_ignoresTargetDevice() throws Exception {
    fleet.install().setFleetQueryResponse(fleetWithRequiredPools("shared", "shared", "dedicated"));

    assertThat(
            getDimensionValueSuggestionsHandler
                .getDimensionValueSuggestions(
                    POOL_SUGGESTIONS.toBuilder().setTargetDeviceId("dev2").build())
                .get()
                .getCandidateValuesList())
        .containsExactly(candidate(2, 2, "shared"), candidate(1, 1, "dedicated"))
        .inOrder();
    verify(configurationProvider, never()).getDeviceConfig(any(), any());
  }

  @Test
  public void getDimensionValueSuggestions_internal_servesRepeatedRequestsFromCache()
      throws Exception {
    fleet.install().setFleetQueryResponse(fleetWithRequiredPools("shared", "shared", "dedicated"));

    GetDimensionValueSuggestionsResponse first =
        getDimensionValueSuggestionsHandler.getDimensionValueSuggestions(POOL_SUGGESTIONS).get();
    GetDimensionValueSuggestionsResponse second =
        getDimensionValueSuggestionsHandler.getDimensionValueSuggestions(POOL_SUGGESTIONS).get();

    assertThat(first.getCandidateValuesList()).hasSize(2);
    assertThat(second).isEqualTo(first);
    verify(labInfoProvider).getLabInfoAsync(any(), eq(SELF_UNIVERSE));

    // Another dimension is cached separately.
    assertThat(
            getDimensionValueSuggestionsHandler
                .getDimensionValueSuggestions(LABEL_SUGGESTIONS)
                .get()
                .getCandidateValuesList())
        .isEmpty();
    verify(labInfoProvider, times(2)).getLabInfoAsync(any(), eq(SELF_UNIVERSE));
  }

  @Test
  public void getDimensionValueSuggestions_internal_doesNotCacheFailures() throws Exception {
    when(labInfoProvider.getLabInfoAsync(any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateFailedFuture(new IllegalStateException("master unavailable")))
        .thenReturn(immediateFuture(fleetWithRequiredPools("shared")));

    ExecutionException e =
        assertThrows(
            ExecutionException.class,
            () ->
                getDimensionValueSuggestionsHandler
                    .getDimensionValueSuggestions(POOL_SUGGESTIONS)
                    .get());
    assertThat(e).hasCauseThat().isInstanceOf(IllegalStateException.class);
    assertThat(e).hasCauseThat().hasMessageThat().isEqualTo("master unavailable");

    assertThat(
            getDimensionValueSuggestionsHandler
                .getDimensionValueSuggestions(POOL_SUGGESTIONS)
                .get()
                .getCandidateValues(0)
                .getValuesList())
        .containsExactly("shared");
    verify(labInfoProvider, times(2)).getLabInfoAsync(any(), eq(SELF_UNIVERSE));
  }

  @Test
  public void getDimensionValueSuggestions_internal_providerThrows_failsTheFuture() {
    when(labInfoProvider.getLabInfoAsync(any(), eq(SELF_UNIVERSE)))
        .thenThrow(new IllegalStateException("no lab info stub"));

    ExecutionException e =
        assertThrows(
            ExecutionException.class,
            () ->
                getDimensionValueSuggestionsHandler
                    .getDimensionValueSuggestions(POOL_SUGGESTIONS)
                    .get());

    assertThat(e).hasCauseThat().isInstanceOf(IllegalStateException.class);
    assertThat(e).hasCauseThat().hasMessageThat().isEqualTo("no lab info stub");
  }

  @Test
  public void refreshCuratedDimensionSuggestions_internal_preloadsEveryCuratedDimension()
      throws Exception {
    fleet.install().setFleetQueryResponse(fleetWithRequiredPools("shared"));

    getDimensionValueSuggestionsHandler.refreshCuratedDimensionSuggestions();

    ArgumentCaptor<GetLabInfoRequest> requests = ArgumentCaptor.forClass(GetLabInfoRequest.class);
    verify(labInfoProvider, times(3)).getLabInfoAsync(requests.capture(), eq(SELF_UNIVERSE));
    assertThat(
            requests.getAllValues().stream()
                .map(request ->
                    request
                        .getLabQuery()
                        .getFilter()
                        .getDeviceFilter()
                        .getDeviceMatchCondition(0)
                        .getDimensionMatchCondition()
                        .getCondition()
                        .getKey()))
        .containsExactly("pool", "label", "cluster");

    // The dialog of a curated dimension is then served from memory.
    assertThat(
            getDimensionValueSuggestionsHandler
                .getDimensionValueSuggestions(POOL_SUGGESTIONS)
                .get()
                .getCandidateValues(0)
                .getValuesList())
        .containsExactly("shared");
    verify(labInfoProvider, times(3)).getLabInfoAsync(any(), eq(SELF_UNIVERSE));
  }

  @Test
  public void refreshCuratedDimensionSuggestions_failedReloadKeepsPreviousSuggestions()
      throws Exception {
    when(labInfoProvider.getLabInfoAsync(any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateFuture(fleetWithRequiredPools("shared")))
        .thenReturn(immediateFailedFuture(new IllegalStateException("master unavailable")));
    GetDimensionValueSuggestionsResponse loaded =
        getDimensionValueSuggestionsHandler.getDimensionValueSuggestions(POOL_SUGGESTIONS).get();

    getDimensionValueSuggestionsHandler.refreshCuratedDimensionSuggestions();

    assertThat(
            getDimensionValueSuggestionsHandler
                .getDimensionValueSuggestions(POOL_SUGGESTIONS)
                .get())
        .isEqualTo(loaded);
    verify(labInfoProvider, times(4)).getLabInfoAsync(any(), eq(SELF_UNIVERSE));
  }

  @Test
  public void refreshCuratedDimensionSuggestions_deviceConfigPolicy_doesNothing() {
    enterAtsMode();

    getDimensionValueSuggestionsHandler.refreshCuratedDimensionSuggestions();

    verify(labInfoProvider, never()).getLabInfoAsync(any(), any());
    verify(configurationProvider, never()).getDeviceConfigs(any(), any());
  }

  @Test
  public void batchGetDeviceDimensionConfigs_computesThreeStateReviewStatusesAndHostNames()
      throws Exception {
    fleet
        .install()
        .addDevice("dev_update", "host1", Optional.of(poolConfig("dev_update", "shared")))
        .addDevice("dev_match", "host1", Optional.of(poolConfig("dev_match", "dedicated")))
        .addDevice("dev_host_managed", "host_shared", Optional.empty())
        .addDevice("dev_no_perm", "host1", Optional.of(poolConfig("dev_no_perm", "shared")))
        .setLabConfig("host_shared", hostManagedLab("host_shared", "host_pool"))
        .allowConfig("dev_update", true)
        .allowConfig("dev_match", true)
        .allowConfig("dev_no_perm", false);

    BatchGetDeviceDimensionConfigsResponse response =
        batchGetDeviceDimensionConfigsHandler
            .batchGetDeviceDimensionConfigs(
                poolGetRequest("dev_update", "dev_match", "dev_host_managed", "dev_no_perm")
                    .setTarget(
                        TargetDimensionValues.newBuilder()
                            .setValueList(DimensionValueList.newBuilder().addValues("dedicated")))
                    .build(),
                Optional.of("user1"))
            .get();

    assertThat(response.getEntriesList()).hasSize(4);
    assertThat(response.getEntries(0).getDeviceId()).isEqualTo("dev_update");
    assertThat(response.getEntries(0).getHostName()).isEqualTo("host1");
    assertThat(response.getEntries(0).getValuesList()).containsExactly("shared");
    assertThat(response.getEntries(0).getStatus())
        .isEqualTo(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE);
    assertThat(response.getEntries(1).getDeviceId()).isEqualTo("dev_match");
    assertThat(response.getEntries(1).getHostName()).isEqualTo("host1");
    assertThat(response.getEntries(1).getStatus())
        .isEqualTo(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES);
    assertThat(response.getEntries(2).getDeviceId()).isEqualTo("dev_host_managed");
    assertThat(response.getEntries(2).getHostName()).isEqualTo("host_shared");
    assertThat(response.getEntries(2).getValuesList()).containsExactly("host_pool");
    assertThat(response.getEntries(2).getStatus())
        .isEqualTo(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY);
    assertThat(response.getEntries(2).getReadOnlyReason())
        .isEqualTo("Managed by host shared config");
    assertThat(response.getEntries(3).getDeviceId()).isEqualTo("dev_no_perm");
    assertThat(response.getEntries(3).getStatus())
        .isEqualTo(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY);
    assertThat(response.getEntries(3).getReadOnlyReason()).isEqualTo("No permission");

    verify(iamPermissionChecker)
        .canConfigDevice("dev_update", poolConfig("dev_update", "shared"), SELF_UNIVERSE);
    verify(iamPermissionChecker, never()).canConfigDevice(any(), any(UniverseScope.class));
    verify(labInfoProvider).getLabInfoAsync(any(), eq(SELF_UNIVERSE));
    verify(configurationProvider).getDeviceConfigs(any(), eq(SELF_UNIVERSE));
    verify(configurationProvider).getLabConfig("host1", SELF_UNIVERSE);
    verify(configurationProvider).getLabConfig("host_shared", SELF_UNIVERSE);
  }

  @Test
  public void batchGetDeviceDimensionConfigs_orderInsensitiveAndCaseSensitiveValueComparison()
      throws Exception {
    DeviceConfig devReordered =
        DeviceConfig.newBuilder()
            .setUuid("dev_reordered")
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(
                                DeviceDimension.newBuilder().setName("label").setValue("beta"))
                            .addSupportedDimension(
                                DeviceDimension.newBuilder().setName("label").setValue("alpha"))))
            .build();
    DeviceConfig devCaseMismatch =
        DeviceConfig.newBuilder()
            .setUuid("dev_case_mismatch")
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(
                                DeviceDimension.newBuilder().setName("label").setValue("Alpha"))
                            .addSupportedDimension(
                                DeviceDimension.newBuilder().setName("label").setValue("beta"))))
            .build();
    fleet
        .install()
        .addDevice("dev_reordered", "host1", Optional.of(devReordered))
        .addDevice("dev_case_mismatch", "host1", Optional.of(devCaseMismatch))
        .allowConfig("dev_reordered", true)
        .allowConfig("dev_case_mismatch", true);

    BatchGetDeviceDimensionConfigsResponse response =
        batchGetDeviceDimensionConfigsHandler
            .batchGetDeviceDimensionConfigs(
                BatchGetDeviceDimensionConfigsRequest.newBuilder()
                    .addDevices(target("dev_reordered", "host1"))
                    .addDevices(target("dev_case_mismatch", "host1"))
                    .setDimensionName("label")
                    .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                    .setTarget(
                        TargetDimensionValues.newBuilder()
                            .setValueList(
                                DimensionValueList.newBuilder()
                                    .addValues("alpha")
                                    .addValues("beta")))
                    .build(),
                Optional.of("user1"))
            .get();

    assertThat(response.getEntriesList()).hasSize(2);
    assertThat(response.getEntries(0).getStatus())
        .isEqualTo(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_ALREADY_MATCHES);
    assertThat(response.getEntries(1).getStatus())
        .isEqualTo(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE);
  }

  @Test
  public void batchGetDeviceDimensionConfigs_reportsLoadFailuresAsReadOnly() throws Exception {
    fleet
        .install()
        .addDevice("dev_writable", "host1", Optional.of(poolConfig("dev_writable", "shared")))
        .addDevice("dev_host_down", "host_broken", Optional.of(poolConfig("dev_host_down", "x")))
        .addDevice("dev_iam_error", "host1", Optional.of(poolConfig("dev_iam_error", "shared")))
        .failLabConfig("host_broken")
        .allowConfig("dev_writable", true)
        .failPermissionCheck("dev_iam_error");

    BatchGetDeviceDimensionConfigsResponse response =
        batchGetDeviceDimensionConfigsHandler
            .batchGetDeviceDimensionConfigs(
                poolGetRequest("dev_writable", "dev_missing", "dev_host_down", "dev_iam_error")
                    .build(),
                Optional.of("user1"))
            .get();

    assertThat(response.getEntries(0).getStatus())
        .isEqualTo(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WRITABLE);
    assertThat(response.getEntries(1).getReadOnlyReason()).isEqualTo("Device not found");
    assertThat(response.getEntries(2).getReadOnlyReason())
        .isEqualTo("Failed to load host configuration");
    assertThat(response.getEntries(3).getReadOnlyReason()).isEqualTo("No permission");

    fleet.failDeviceConfigs();
    BatchGetDeviceDimensionConfigsResponse configReadFailed =
        batchGetDeviceDimensionConfigsHandler
            .batchGetDeviceDimensionConfigs(
                poolGetRequest("dev_writable").build(), Optional.of("user1"))
            .get();
    assertThat(configReadFailed.getEntries(0).getStatus())
        .isEqualTo(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_READ_ONLY);
    assertThat(configReadFailed.getEntries(0).getReadOnlyReason())
        .isEqualTo("Failed to load device configuration");

    fleet.failLabInfo();
    assertThat(
            batchGetDeviceDimensionConfigsHandler
                .batchGetDeviceDimensionConfigs(
                    poolGetRequest("dev_writable").build(), Optional.of("user1"))
                .get()
                .getEntries(0)
                .getReadOnlyReason())
        .isEqualTo("Failed to load device information");
  }

  @Test
  public void batchGetDeviceDimensionConfigs_emptyUsernameAtsAndDuplicateTargets()
      throws Exception {
    fleet
        .install()
        .addDevice("dev1", "host1", Optional.of(poolConfig("dev1", "shared")))
        .allowConfig("dev1", true);

    // Empty username in 1P is never writable.
    assertThat(
            batchGetDeviceDimensionConfigsHandler
                .batchGetDeviceDimensionConfigs(poolGetRequest("dev1").build(), Optional.empty())
                .get()
                .getEntries(0)
                .getReadOnlyReason())
        .isEqualTo("No permission");

    // ATS allows empty username; duplicate targets collapse into one entry.
    enterAtsMode();
    BatchGetDeviceDimensionConfigsResponse clearResp =
        batchGetDeviceDimensionConfigsHandler
            .batchGetDeviceDimensionConfigs(
                poolGetRequest("dev1", "dev1")
                    .setTarget(
                        TargetDimensionValues.newBuilder()
                            .setClearValues(ClearDimensionValues.getDefaultInstance()))
                    .build(),
                Optional.empty())
            .get();
    assertThat(clearResp.getEntriesList()).hasSize(1);
    assertThat(clearResp.getEntries(0).getStatus())
        .isEqualTo(DeviceConfigChangeStatus.DEVICE_CONFIG_CHANGE_STATUS_WILL_UPDATE);
  }

  @Test
  public void batchGetDeviceDimensionConfigs_rejectsInvalidRequestsAndDisabledConfigServer()
      throws Exception {
    assertInvalidArgument(
        batchGetDeviceDimensionConfigsHandler.batchGetDeviceDimensionConfigs(
            poolGetRequest("dev1").setDimensionName("model").build(), Optional.of("user1")),
        "automatically detected by OmniLab");
    assertInvalidArgument(
        batchGetDeviceDimensionConfigsHandler.batchGetDeviceDimensionConfigs(
            poolGetRequest("dev1").setDimensionName("  ").build(), Optional.of("user1")),
        "must not be empty");
    assertInvalidArgument(
        batchGetDeviceDimensionConfigsHandler.batchGetDeviceDimensionConfigs(
            poolGetRequest("dev1").setDimensionName("bad key").build(), Optional.of("user1")),
        "Invalid dimension name");
    assertInvalidArgument(
        batchGetDeviceDimensionConfigsHandler.batchGetDeviceDimensionConfigs(
            poolGetRequest("dev1").clearDimensionList().build(), Optional.of("user1")),
        "Dimension list must be");
    assertInvalidArgument(
        batchGetDeviceDimensionConfigsHandler.batchGetDeviceDimensionConfigs(
            poolGetRequest()
                .addDevices(target("dev1"))
                .setTarget(
                    TargetDimensionValues.newBuilder()
                        .setValueList(DimensionValueList.newBuilder().addValues("  ")))
                .build(),
            Optional.of("user1")),
        "at least one non-blank value");
    assertInvalidArgument(
        batchGetDeviceDimensionConfigsHandler.batchGetDeviceDimensionConfigs(
            poolGetRequest("dev1")
                .setTarget(
                    TargetDimensionValues.newBuilder()
                        .setValueList(DimensionValueList.newBuilder().addValues("regex:.*")))
                .build(),
            Optional.of("user1")),
        "must not start with \"regex:\"");
    assertInvalidArgument(
        batchGetDeviceDimensionConfigsHandler.batchGetDeviceDimensionConfigs(
            poolGetRequest().addAllDevices(tooManyTargets()).build(), Optional.of("user1")),
        "at most 1000 devices");

    enterAtsMode();
    assertInvalidArgument(
        batchGetDeviceDimensionConfigsHandler.batchGetDeviceDimensionConfigs(
            poolGetRequest("dev1")
                .setDimensionName("model")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .build(),
            Optional.empty()),
        "automatically detected by OmniLab");

    flags.set("fe_connect_to_config_server", "false");
    assertFailedPrecondition(
        batchGetDeviceDimensionConfigsHandler.batchGetDeviceDimensionConfigs(
            poolGetRequest("dev1").build(), Optional.empty()));
  }

  @Test
  // BasicDeviceConfig.default_wifi is the active storage field for device Wi-Fi configuration.
  @SuppressWarnings("deprecation")
  public void batchUpdateDeviceDimensionConfigs_updatesWritableAndReportsReadOnlyError()
      throws Exception {
    DeviceConfig dev1Config =
        poolConfig("dev1", "shared").toBuilder()
            .setBasicConfig(
                poolConfig("dev1", "shared").getBasicConfig().toBuilder()
                    .addOwner("owner_a")
                    .setDefaultWifi(WifiConfig.newBuilder().setSsid("LabWifi")))
            .build();
    LabConfig restrictedLab = LabConfig.newBuilder().setHostName("host2").build();
    fleet
        .install()
        .addDevice("dev1", "host1", Optional.of(dev1Config))
        .addDevice("dev2", "host2", Optional.of(poolConfig("dev2", "shared")))
        .setLabConfig("host2", restrictedLab)
        .allowConfig("dev1", true);
    when(configPusherHelper.isSectionRestricted(HostConfigSection.DEVICE_CONFIG, restrictedLab))
        .thenReturn(true);
    when(configurationProvider.updateDeviceConfigs(any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateFuture(ImmutableMap.of()));

    BatchUpdateDeviceDimensionConfigsResponse response =
        batchUpdateDeviceDimensionConfigsHandler
            .batchUpdateDeviceDimensionConfigs(
                poolUpdateRequest("dedicated", "dev1", "dev2"), Optional.of("user1"))
            .get();

    UpdateError expectedError =
        UpdateError.newBuilder()
            .setCode(UpdateError.Code.VALIDATION_ERROR)
            .setMessage("Managed by Config Pusher")
            .build();
    assertThat(response.getErrorsMap()).containsExactly("dev2", expectedError);
    assertThat(response.getUpdatedCount()).isEqualTo(1);
    assertThat(response.getFailuresList())
        .containsExactly(
            BatchDimensionFailure.newBuilder()
                .setDevice(target("dev2", "host2"))
                .setError(expectedError)
                .build());
    DeviceConfig written = captureSingleWrite().get("dev1");
    assertThat(written.getBasicConfig().getCompositeDimension().getRequiredDimensionList())
        .containsExactly(
            DeviceDimension.newBuilder().setName("pool").setValue("dedicated").build());
    assertThat(written.getBasicConfig().getOwnerList()).containsExactly("owner_a");
    assertThat(written.getBasicConfig().getDefaultWifi().getSsid()).isEqualTo("LabWifi");
  }

  @Test
  public void batchUpdateDeviceDimensionConfigs_configReadFailure_neverOverwritesDevice()
      throws Exception {
    fleet
        .install()
        .addDevice("dev1", "host1", Optional.of(poolConfig("dev1", "shared")))
        .allowConfig("dev1", true)
        .failDeviceConfigs();

    BatchUpdateDeviceDimensionConfigsResponse response =
        batchUpdateDeviceDimensionConfigsHandler
            .batchUpdateDeviceDimensionConfigs(
                poolUpdateRequest("dedicated", "dev1"), Optional.of("user1"))
            .get();

    assertThat(response.getErrorsMap().get("dev1").getMessage())
        .isEqualTo("Failed to load device configuration");
    verify(configurationProvider, never()).updateDeviceConfigs(any(), any());
  }

  @Test
  public void batchUpdateDeviceDimensionConfigs_deviceWithoutStoredConfig_writesNewConfig()
      throws Exception {
    fleet.install().addDevice("dev_new", "host1", Optional.empty()).allowConfig("dev_new", true);
    when(configurationProvider.updateDeviceConfigs(any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateFuture(ImmutableMap.of()));

    BatchUpdateDeviceDimensionConfigsResponse response =
        batchUpdateDeviceDimensionConfigsHandler
            .batchUpdateDeviceDimensionConfigs(
                poolUpdateRequest("dedicated", "dev_new"), Optional.of("user1"))
            .get();

    assertThat(response.getErrorsMap()).isEmpty();
    DeviceConfig.Builder expected = poolConfig("dev_new", "dedicated").toBuilder();
    expected
        .getBasicConfigBuilder()
        .addOwner("mobileharness-device-default-owner")
        .addExecutor("mobileharness-device-default-executor");
    assertThat(captureSingleWrite()).containsExactly("dev_new", expected.build());
  }

  @Test
  public void batchUpdateDeviceDimensionConfigs_rejectsInvalidRequests() throws Exception {
    TargetDimensionValues clearTarget =
        TargetDimensionValues.newBuilder()
            .setClearValues(ClearDimensionValues.getDefaultInstance())
            .build();
    BatchUpdateDeviceDimensionConfigsRequest valid =
        BatchUpdateDeviceDimensionConfigsRequest.newBuilder()
            .addDevices(target("dev1", "host1"))
            .setDimensionName("pool")
            .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
            .setTarget(clearTarget)
            .build();

    assertInvalidArgument(
        batchUpdateDeviceDimensionConfigsHandler.batchUpdateDeviceDimensionConfigs(
            valid.toBuilder().clearTarget().build(), Optional.of("user1")),
        "Target dimension values must be set");
    assertInvalidArgument(
        batchUpdateDeviceDimensionConfigsHandler.batchUpdateDeviceDimensionConfigs(
            valid.toBuilder()
                .setTarget(
                    TargetDimensionValues.newBuilder()
                        .setValueList(DimensionValueList.newBuilder().addValues("   ")))
                .build(),
            Optional.of("user1")),
        "at least one non-blank value");
    assertInvalidArgument(
        batchUpdateDeviceDimensionConfigsHandler.batchUpdateDeviceDimensionConfigs(
            valid.toBuilder()
                .setTarget(
                    TargetDimensionValues.newBuilder()
                        .setValueList(DimensionValueList.newBuilder().addValues("exclude")))
                .build(),
            Optional.of("user1")),
        "must not be \"exclude\"");
    assertInvalidArgument(
        batchUpdateDeviceDimensionConfigsHandler.batchUpdateDeviceDimensionConfigs(
            valid.toBuilder().setDimensionName("").build(), Optional.of("user1")),
        "must not be empty");
    assertInvalidArgument(
        batchUpdateDeviceDimensionConfigsHandler.batchUpdateDeviceDimensionConfigs(
            valid.toBuilder().setDimensionName("model").clearDevices().build(),
            Optional.of("user1")),
        "automatically detected by OmniLab");
    assertInvalidArgument(
        batchUpdateDeviceDimensionConfigsHandler.batchUpdateDeviceDimensionConfigs(
            valid.toBuilder().setDimensionName("invalid space").clearDevices().build(),
            Optional.of("user1")),
        "Invalid dimension name");
    assertInvalidArgument(
        batchUpdateDeviceDimensionConfigsHandler.batchUpdateDeviceDimensionConfigs(
            valid.toBuilder().clearDimensionList().build(), Optional.of("user1")),
        "Dimension list must be");
    assertInvalidArgument(
        batchUpdateDeviceDimensionConfigsHandler.batchUpdateDeviceDimensionConfigs(
            valid.toBuilder().clearDevices().addAllDevices(tooManyTargets()).build(),
            Optional.of("user1")),
        "at most 1000 devices");

    enterAtsMode();
    assertInvalidArgument(
        batchUpdateDeviceDimensionConfigsHandler.batchUpdateDeviceDimensionConfigs(
            valid.toBuilder()
                .setDimensionName("subdevice_dimensions")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .clearDevices()
                .build(),
            Optional.empty()),
        "Invalid dimension name");

    verify(configurationProvider, never()).updateDeviceConfigs(any(), any());
  }

  @Test
  public void batchUpdateDeviceDimensionConfigs_handlesReadOnlyCollidingIdsAndDisabledConfigServer()
      throws Exception {
    fleet
        .install()
        .addDevice("dup", "host1", Optional.of(poolConfig("dup", "shared")))
        .addDevice("dup", "host_shared", Optional.empty())
        .addDevice("dev1", "host1", Optional.of(poolConfig("dev1", "shared")))
        .setLabConfig("host_shared", hostManagedLab("host_shared", "host_pool"))
        .allowConfig("dup", true)
        .allowConfig("dev1", true);

    // Colliding deviceId where a sibling host in LabInfo is read-only never mutates the shared
    // DeviceConfig, even when Step 3 sends only the standalone host target.
    assertThat(
            batchUpdateDeviceDimensionConfigsHandler
                .batchUpdateDeviceDimensionConfigs(
                    BatchUpdateDeviceDimensionConfigsRequest.newBuilder()
                        .addDevices(target("dup", "host1"))
                        .setDimensionName("pool")
                        .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                        .setTarget(
                            TargetDimensionValues.newBuilder()
                                .setValueList(
                                    DimensionValueList.newBuilder().addValues("dedicated")))
                        .build(),
                    Optional.of("user1"))
                .get()
                .getErrorsMap()
                .get("dup")
                .getMessage())
        .isEqualTo("Managed by host shared config on colliding host host_shared");
    verify(configurationProvider, never()).updateDeviceConfigs(any(), any());

    // Backend per-device error with an empty message.
    when(configurationProvider.updateDeviceConfigs(any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateFuture(ImmutableMap.of("dev1", "")));
    assertThat(
            batchUpdateDeviceDimensionConfigsHandler
                .batchUpdateDeviceDimensionConfigs(
                    poolUpdateRequest("dedicated", "dev1"), Optional.of("user1"))
                .get()
                .getErrorsMap()
                .get("dev1")
                .getMessage())
        .isEqualTo("Failed to update device configuration.");

    // Backend RPC failure.
    when(configurationProvider.updateDeviceConfigs(any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateFailedFuture(new RuntimeException("Backend unavailable")));
    assertThat(
            batchUpdateDeviceDimensionConfigsHandler
                .batchUpdateDeviceDimensionConfigs(
                    poolUpdateRequest("dedicated", "dev1"), Optional.of("user1"))
                .get()
                .getErrorsMap()
                .get("dev1")
                .getMessage())
        .isEqualTo("Backend unavailable");

    // Disabled config server in ATS rejects with FAILED_PRECONDITION.
    enterAtsMode();
    flags.set("fe_connect_to_config_server", "false");
    assertFailedPrecondition(
        batchUpdateDeviceDimensionConfigsHandler.batchUpdateDeviceDimensionConfigs(
            poolUpdateRequest("dedicated", "dev1"), Optional.empty()));
  }

  @Test
  public void batchUpdateDeviceDimensionConfigs_sameDeviceIdOnTwoHosts_countsOnceAndOmitsHost()
      throws Exception {
    fleet
        .install()
        .addDevice("dup", "host1", Optional.of(poolConfig("dup", "shared")))
        .addDevice("dup", "host2", Optional.empty())
        .allowConfig("dup", true);
    BatchUpdateDeviceDimensionConfigsRequest request =
        poolUpdateRequest("dedicated").toBuilder()
            .addDevices(target("dup", "host1"))
            .addDevices(target("dup", "host2"))
            .build();

    when(configurationProvider.updateDeviceConfigs(any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateFuture(ImmutableMap.of()));
    BatchUpdateDeviceDimensionConfigsResponse updated =
        batchUpdateDeviceDimensionConfigsHandler
            .batchUpdateDeviceDimensionConfigs(request, Optional.of("user1"))
            .get();

    assertThat(updated.getUpdatedCount()).isEqualTo(1);
    assertThat(updated.getFailuresList()).isEmpty();

    when(configurationProvider.updateDeviceConfigs(any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateFuture(ImmutableMap.of("dup", "write failed")));
    BatchUpdateDeviceDimensionConfigsResponse failed =
        batchUpdateDeviceDimensionConfigsHandler
            .batchUpdateDeviceDimensionConfigs(request, Optional.of("user1"))
            .get();

    assertThat(failed.hasUpdatedCount()).isTrue();
    assertThat(failed.getUpdatedCount()).isEqualTo(0);
    assertThat(failed.getFailuresList())
        .containsExactly(
            BatchDimensionFailure.newBuilder()
                .setDevice(target("dup"))
                .setError(failed.getErrorsMap().get("dup"))
                .build());
  }

  @Test
  public void batchUpdateDeviceDimensionConfigs_atsUpdatesDirectlyWithoutLabConfig()
      throws Exception {
    enterAtsMode();
    fleet
        .install()
        .addDevice("dev1", "host1", Optional.of(poolConfig("dev1", "shared")))
        .setFleetQueryResponse(
            GetLabInfoResponse.newBuilder()
                .setLabQueryResult(
                    LabQueryResult.newBuilder()
                        .setLabView(
                            LabView.newBuilder()
                                .addLabData(
                                    LabData.newBuilder()
                                        .setDeviceList(
                                            DeviceList.newBuilder()
                                                .addDeviceInfo(
                                                    DeviceInfo.newBuilder()
                                                        .setDeviceLocator(
                                                            DeviceLocator.newBuilder()
                                                                .setId("dev1")))))))
                .build());
    when(configurationProvider.updateDeviceConfigs(any(), eq(SELF_UNIVERSE)))
        .thenReturn(immediateFuture(ImmutableMap.of()));

    BatchUpdateDeviceDimensionConfigsResponse response =
        batchUpdateDeviceDimensionConfigsHandler
            .batchUpdateDeviceDimensionConfigs(
                poolUpdateRequest("dedicated", "dev1", "dev-missing"), Optional.empty())
            .get();

    verify(configurationProvider, never()).getLabConfig(any(), any());
    assertThat(response.getErrorsMap())
        .containsExactly(
            "dev-missing",
            UpdateError.newBuilder()
                .setCode(UpdateError.Code.VALIDATION_ERROR)
                .setMessage("Device not found")
                .build());
    assertThat(response.getUpdatedCount()).isEqualTo(1);
    assertThat(response.getFailuresList())
        .containsExactly(
            BatchDimensionFailure.newBuilder()
                .setDevice(target("dev-missing"))
                .setError(response.getErrorsMap().get("dev-missing"))
                .build());
    assertThat(captureSingleWrite()).containsExactly("dev1", poolConfig("dev1", "dedicated"));

    assertInvalidArgument(
        batchUpdateDeviceDimensionConfigsHandler.batchUpdateDeviceDimensionConfigs(
            poolUpdateRequest("dedicated").toBuilder()
                .addDevices(target("dev1", "host-a"))
                .addDevices(target("dev1", "host-b"))
                .build(),
            Optional.empty()),
        "Duplicate device ID dev1 across different hosts");

    fleet.failLabInfo();
    ExecutionException ex =
        assertThrows(
            ExecutionException.class,
            () ->
                batchUpdateDeviceDimensionConfigsHandler
                    .batchUpdateDeviceDimensionConfigs(
                        poolUpdateRequest("dedicated", "dev1"), Optional.empty())
                    .get());
    assertThat(ex).hasCauseThat().isInstanceOf(FeServiceException.class);
    assertThat(((FeServiceException) ex.getCause()).getCode()).isEqualTo(Status.Code.INTERNAL);
  }

  private static DeviceTarget target(String deviceId) {
    return DeviceTarget.newBuilder().setDeviceId(deviceId).build();
  }

  private static DeviceTarget target(String deviceId, String hostName) {
    return DeviceTarget.newBuilder().setDeviceId(deviceId).setHostName(hostName).build();
  }

  private static CandidateDimensionValue candidate(
      int deviceCount, int usedOnOtherDevicesCount, String... values) {
    return CandidateDimensionValue.newBuilder()
        .addAllValues(ImmutableList.copyOf(values))
        .setDeviceCount(deviceCount)
        .setUsedOnOtherDevicesCount(usedOnOtherDevicesCount)
        .build();
  }

  private static DeviceConfig poolConfig(String deviceId, String poolValue) {
    return DeviceConfig.newBuilder()
        .setUuid(deviceId)
        .setBasicConfig(
            BasicDeviceConfig.newBuilder()
                .setCompositeDimension(
                    DeviceCompositeDimension.newBuilder()
                        .addRequiredDimension(
                            DeviceDimension.newBuilder().setName("pool").setValue(poolValue))))
        .build();
  }

  private static LabConfig hostManagedLab(String hostName, String poolValue) {
    return LabConfig.newBuilder()
        .setHostName(hostName)
        .setHostProperties(
            HostProperties.newBuilder()
                .addHostProperty(
                    HostProperty.newBuilder().setKey("device_config_mode").setValue("host")))
        .setDefaultDeviceConfig(poolConfig("", poolValue).getBasicConfig())
        .build();
  }

  private static BatchGetDeviceDimensionConfigsRequest.Builder poolGetRequest(String... deviceIds) {
    return BatchGetDeviceDimensionConfigsRequest.newBuilder()
        .addAllDevices(
            Arrays.stream(deviceIds).map(BatchDimensionConfigHandlersTest::target).toList())
        .setDimensionName("pool")
        .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED);
  }

  private static BatchUpdateDeviceDimensionConfigsRequest poolUpdateRequest(
      String value, String... deviceIds) {
    return BatchUpdateDeviceDimensionConfigsRequest.newBuilder()
        .addAllDevices(
            Arrays.stream(deviceIds).map(BatchDimensionConfigHandlersTest::target).toList())
        .setDimensionName("pool")
        .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
        .setTarget(
            TargetDimensionValues.newBuilder()
                .setValueList(DimensionValueList.newBuilder().addValues(value)))
        .build();
  }

  private static ImmutableList<DeviceTarget> tooManyTargets() {
    return IntStream.rangeClosed(0, BatchDeviceConfigHelper.MAX_BATCH_DEVICE_IDS)
        .mapToObj(i -> target("dev" + i, "host1"))
        .collect(toImmutableList());
  }

  private static DimensionKeySuggestion dimensionKeySuggestion(
      String dimensionName, int selectedCount, int fleetCount, String description) {
    return DimensionKeySuggestion.newBuilder()
        .setDimensionName(dimensionName)
        .setSelectedDeviceCount(selectedCount)
        .setFleetDeviceCount(fleetCount)
        .setDescription(description)
        .build();
  }

  /** Returns a fleet with one device per given value, which the device has as its required pool. */
  private static GetLabInfoResponse fleetWithRequiredPools(String... pools) {
    DeviceList.Builder devices = DeviceList.newBuilder();
    for (int i = 0; i < pools.length; i++) {
      devices.addDeviceInfo(
          DeviceInfo.newBuilder()
              .setDeviceLocator(DeviceLocator.newBuilder().setId("dev" + i))
              .setDeviceFeature(
                  DeviceFeature.newBuilder()
                      .setCompositeDimension(
                          DeviceCompositeDimension.newBuilder()
                              .addRequiredDimension(
                                  DeviceDimension.newBuilder()
                                      .setName("pool")
                                      .setValue(pools[i])))));
    }
    return GetLabInfoResponse.newBuilder()
        .setLabQueryResult(
            LabQueryResult.newBuilder()
                .setLabView(
                    LabView.newBuilder().addLabData(LabData.newBuilder().setDeviceList(devices))))
        .build();
  }

  private Map<String, DeviceConfig> captureSingleWrite() {
    @SuppressWarnings("unchecked") // Safe cast for generic Map ArgumentCaptor.
    ArgumentCaptor<Map<String, DeviceConfig>> captor = ArgumentCaptor.forClass(Map.class);
    verify(configurationProvider).updateDeviceConfigs(captor.capture(), eq(SELF_UNIVERSE));
    return captor.getValue();
  }

  private static void assertInvalidArgument(Future<?> future, String messageFragment) {
    ExecutionException e = assertThrows(ExecutionException.class, future::get);
    assertThat(e).hasCauseThat().isInstanceOf(FeServiceException.class);
    assertThat(((FeServiceException) e.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);
    assertThat(e).hasCauseThat().hasMessageThat().contains(messageFragment);
  }

  private static void assertFailedPrecondition(Future<?> future) {
    ExecutionException e = assertThrows(ExecutionException.class, future::get);
    assertThat(e).hasCauseThat().isInstanceOf(FeServiceException.class);
    assertThat(((FeServiceException) e.getCause()).getCode())
        .isEqualTo(Status.Code.FAILED_PRECONDITION);
  }
}
