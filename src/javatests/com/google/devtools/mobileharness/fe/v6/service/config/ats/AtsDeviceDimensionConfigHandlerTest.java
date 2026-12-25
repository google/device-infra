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
import com.google.common.collect.ImmutableMap;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Device.DeviceConfig;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceCompositeDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceDimension;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceLocator;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabLocator;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.DeviceList;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult.LabView;
import com.google.devtools.mobileharness.fe.v6.service.config.ats.AtsConfigSupport.BatchUpdateResult;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.FakeBatchFleet;
import com.google.devtools.mobileharness.fe.v6.service.config.util.BatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapability;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.config.util.OssBatchDeviceConfigPolicy;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchDimensionFailure;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfigDimensionKey;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ConfiguredDimension;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceTarget;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DimensionList;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceDimensionConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetDeviceDimensionConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceDimensionConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateDeviceDimensionConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateError;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.IamPermissionChecker;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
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
public final class AtsDeviceDimensionConfigHandlerTest {

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Bind @Mock private LabInfoProvider labInfoProvider;
  @Bind @Mock private ConfigurationProvider configurationProvider;
  @Bind @Mock private ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  @Mock private IamPermissionChecker iamPermissionChecker;
  @Mock private ConfigServiceCapability configServiceCapability;

  @Bind private final BatchDeviceConfigPolicy policy = new OssBatchDeviceConfigPolicy();
  @Bind private final ListeningExecutorService executor = newDirectExecutorService();

  @Inject private AtsDeviceDimensionConfigHandler handler;
  @Inject private AtsConfigSupport atsConfigSupport;

  private FakeBatchFleet fleet;

  @Before
  public void setUp() {
    when(configServiceCapabilityFactory.create(any(UniverseScope.class)))
        .thenReturn(configServiceCapability);
    when(configurationProvider.updateDeviceConfig(any(), any(), eq(UniverseScope.SELF)))
        .thenReturn(immediateVoidFuture());

    fleet =
        new FakeBatchFleet(
                labInfoProvider, configurationProvider, iamPermissionChecker, UniverseScope.SELF)
            .install();

    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
  }

  @Test
  public void getDeviceDimensionConfig_returnsDimensionsCandidatesAndBlockedNames()
      throws Exception {
    DeviceConfig dev1 =
        DeviceConfig.newBuilder()
            .setUuid("dev-1")
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dim("skip_suw_app", "app1"))
                            .addSupportedDimension(dim("skip_suw_app", "app2"))
                            .addSupportedDimension(dim("subdevice_dimensions", "hidden"))
                            .addSupportedDimension(dim("model", "detected"))
                            .addRequiredDimension(dim("pool", "shared"))))
            .build();
    DeviceConfig dev2 =
        DeviceConfig.newBuilder()
            .setUuid("dev-2")
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addRequiredDimension(dim("pool", "special"))))
            .build();
    fleet.addDevice("dev-1", "host-a", Optional.of(dev1));
    fleet.addDevice("dev-2", "host-b", Optional.of(dev2));
    fleet.setFleetQueryResponse(
        labViewResponse(labData("host-a", "dev-1"), labData("host-b", "dev-2")));

    GetDeviceDimensionConfigResponse response =
        handler
            .getDeviceDimensionConfig(
                GetDeviceDimensionConfigRequest.newBuilder().setDeviceId("dev-1").build())
            .get();

    assertThat(response.getDeviceId()).isEqualTo("dev-1");
    assertThat(response.getHostName()).isEqualTo("host-a");
    assertThat(response.getDimensionsList())
        .containsExactly(
            ConfiguredDimension.newBuilder()
                .setName("skip_suw_app")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .addValues("app1")
                .addValues("app2")
                .build(),
            ConfiguredDimension.newBuilder()
                .setName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .addValues("shared")
                .build())
        .inOrder();
    assertThat(response.getCuratedDimensionsList()).isEqualTo(policy.getCuratedDimensions());
    assertThat(
            response.getCuratedDimensionsList().stream()
                .allMatch(dimension -> !dimension.getDescription().isEmpty()))
        .isTrue();
    assertThat(response.getBlockedDimensionNamesList())
        .isEqualTo(policy.getSortedBlockedDimensionNames());
    assertThat(response.getBlockedDimensionNamesList()).contains("subdevice_dimensions");
    assertThat(response.getCandidateKeysList())
        .containsExactly(
            ConfigDimensionKey.newBuilder()
                .setDimensionName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .setDeviceCount(2)
                .build(),
            ConfigDimensionKey.newBuilder()
                .setDimensionName("skip_suw_app")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .setDeviceCount(1)
                .build())
        .inOrder();
    verify(configurationProvider, never()).getLabConfig(anyString(), any());
  }

  @Test
  public void getDeviceDimensionConfig_unreadableDeviceConfigs_failsWithInternalError() {
    fleet.addDevice("dev-1", "host-a", Optional.empty());
    fleet.failDeviceConfigs();
    fleet.setFleetQueryResponse(labViewResponse(labData("host-a", "dev-1")));

    ExecutionException thrown =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .getDeviceDimensionConfig(
                        GetDeviceDimensionConfigRequest.newBuilder().setDeviceId("dev-1").build())
                    .get());

    FeServiceException cause = (FeServiceException) thrown.getCause();
    assertThat(cause.getCode()).isEqualTo(Status.Code.INTERNAL);
    assertThat(cause).hasMessageThat().isEqualTo("Failed to load device configuration.");
  }

  @Test
  public void getDeviceDimensionConfig_deviceNotFound_returnsNotFound() {
    fleet.setFleetQueryResponse(labViewResponse(labData("host-a", "dev-1")));

    ExecutionException thrown =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .getDeviceDimensionConfig(
                        GetDeviceDimensionConfigRequest.newBuilder().setDeviceId("missing").build())
                    .get());

    assertThat(((FeServiceException) thrown.getCause()).getCode()).isEqualTo(Status.Code.NOT_FOUND);
  }

  @Test
  public void getDeviceDimensionConfig_hostNameDisambiguatesCollidingDeviceId() throws Exception {
    fleet.addDevice("dup-dev", "host-a", Optional.empty());
    fleet.addDevice("dup-dev", "host-b", Optional.empty());
    fleet.setFleetQueryResponse(
        labViewResponse(labData("host-a", "dup-dev"), labData("host-b", "dup-dev")));

    GetDeviceDimensionConfigResponse response =
        handler
            .getDeviceDimensionConfig(
                GetDeviceDimensionConfigRequest.newBuilder()
                    .setDeviceId("dup-dev")
                    .setHostName("host-b")
                    .build())
            .get();

    assertThat(response.getHostName()).isEqualTo("host-b");
  }

  @Test
  public void getDeviceDimensionConfig_invalidRequestOrUnavailableService_fails() {
    ExecutionException emptyId =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .getDeviceDimensionConfig(GetDeviceDimensionConfigRequest.getDefaultInstance())
                    .get());
    assertThat(((FeServiceException) emptyId.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);

    doThrow(new UnsupportedOperationException("Config service disabled"))
        .when(configServiceCapability)
        .checkConfigServiceAvailability();
    ExecutionException unavailable =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .getDeviceDimensionConfig(
                        GetDeviceDimensionConfigRequest.newBuilder().setDeviceId("dev-1").build())
                    .get());
    assertThat(((FeServiceException) unavailable.getCause()).getCode())
        .isEqualTo(Status.Code.FAILED_PRECONDITION);
  }

  @Test
  // Verifies legacy default_wifi is preserved when updating dimensions.
  @SuppressWarnings("deprecation")
  public void updateDeviceDimensionConfig_preservesNonConfigurableEntriesAndUnrelatedFields()
      throws Exception {
    DeviceConfig existing =
        DeviceConfig.newBuilder()
            .setUuid("dev-1")
            .setBasicConfig(
                BasicDeviceConfig.newBuilder()
                    .addOwner("alice")
                    .setDefaultWifi(WifiConfig.newBuilder().setSsid("LabWifi"))
                    .setCompositeDimension(
                        DeviceCompositeDimension.newBuilder()
                            .addSupportedDimension(dim("subdevice_dimensions", "sub-sup"))
                            .addSupportedDimension(dim("old_key", "old_val"))
                            .addSupportedDimension(dim("model", "detected"))
                            .addRequiredDimension(dim("subdevice_dimensions", "sub-req"))
                            .addRequiredDimension(dim("pool", "old_pool"))))
            .build();
    fleet.addDevice("dev-1", "host-a", Optional.of(existing));
    fleet.setFleetQueryResponse(labViewResponse(labData("host-a", "dev-1")));

    UpdateDeviceDimensionConfigRequest request =
        UpdateDeviceDimensionConfigRequest.newBuilder()
            .setDeviceId("dev-1")
            .setHostName("host-a")
            .addDimensions(
                ConfiguredDimension.newBuilder()
                    .setName("recovery")
                    .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                    .addValues(" test_harness "))
            .addDimensions(
                ConfiguredDimension.newBuilder()
                    .setName("pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .addValues("shared"))
            .build();

    UpdateDeviceDimensionConfigResponse response =
        handler.updateDeviceDimensionConfig(request).get();

    assertThat(response.getDimensionsList())
        .containsExactly(
            ConfiguredDimension.newBuilder()
                .setName("recovery")
                .setDimensionList(DimensionList.DIMENSION_LIST_SUPPORTED)
                .addValues("test_harness")
                .build(),
            ConfiguredDimension.newBuilder()
                .setName("pool")
                .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                .addValues("shared")
                .build())
        .inOrder();
    ArgumentCaptor<DeviceConfig> captor = ArgumentCaptor.forClass(DeviceConfig.class);
    verify(configurationProvider)
        .updateDeviceConfig(eq("dev-1"), captor.capture(), eq(UniverseScope.SELF));
    DeviceConfig written = captor.getValue();
    assertThat(written.getBasicConfig().getOwnerList()).containsExactly("alice");
    assertThat(written.getBasicConfig().getDefaultWifi().getSsid()).isEqualTo("LabWifi");
    assertThat(written.getBasicConfig().getCompositeDimension().getSupportedDimensionList())
        .containsExactly(
            dim("subdevice_dimensions", "sub-sup"),
            dim("model", "detected"),
            dim("recovery", "test_harness"))
        .inOrder();
    assertThat(written.getBasicConfig().getCompositeDimension().getRequiredDimensionList())
        .containsExactly(dim("subdevice_dimensions", "sub-req"), dim("pool", "shared"))
        .inOrder();
  }

  @Test
  public void updateDeviceDimensionConfig_notFoundAndLoadFailure_mapToCanonicalErrors() {
    fleet.addDevice("dev-1", "host-a", Optional.empty());
    fleet.setFleetQueryResponse(labViewResponse(labData("host-a", "dev-1")));

    ExecutionException notFound =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .updateDeviceDimensionConfig(
                        UpdateDeviceDimensionConfigRequest.newBuilder()
                            .setDeviceId("missing")
                            .build())
                    .get());
    assertThat(((FeServiceException) notFound.getCause()).getCode())
        .isEqualTo(Status.Code.NOT_FOUND);

    fleet.failDeviceConfigs();
    ExecutionException loadFailure =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .updateDeviceDimensionConfig(
                        UpdateDeviceDimensionConfigRequest.newBuilder()
                            .setDeviceId("dev-1")
                            .setHostName("host-a")
                            .build())
                    .get());
    assertThat(((FeServiceException) loadFailure.getCause()).getCode())
        .isEqualTo(Status.Code.INTERNAL);
    verify(configurationProvider, never()).getLabConfig(anyString(), any());
  }

  @Test
  public void updateDeviceDimensionConfig_rejectsInvalidDeviceIdDuplicateKeyAndReservedValue() {
    ExecutionException badId =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .updateDeviceDimensionConfig(
                        UpdateDeviceDimensionConfigRequest.newBuilder()
                            .setDeviceId("invalid device id")
                            .build())
                    .get());
    assertThat(((FeServiceException) badId.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);

    UpdateDeviceDimensionConfigRequest duplicateKeyReq =
        UpdateDeviceDimensionConfigRequest.newBuilder()
            .setDeviceId("dev-1")
            .addDimensions(
                ConfiguredDimension.newBuilder()
                    .setName("pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .addValues("a"))
            .addDimensions(
                ConfiguredDimension.newBuilder()
                    .setName("pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .addValues("b"))
            .build();
    ExecutionException dupErr =
        assertThrows(
            ExecutionException.class,
            () -> handler.updateDeviceDimensionConfig(duplicateKeyReq).get());
    assertThat(((FeServiceException) dupErr.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);

    UpdateDeviceDimensionConfigRequest excludeValReq =
        UpdateDeviceDimensionConfigRequest.newBuilder()
            .setDeviceId("dev-1")
            .addDimensions(
                ConfiguredDimension.newBuilder()
                    .setName("pool")
                    .setDimensionList(DimensionList.DIMENSION_LIST_REQUIRED)
                    .addValues("exclude"))
            .build();
    ExecutionException excludeErr =
        assertThrows(
            ExecutionException.class,
            () -> handler.updateDeviceDimensionConfig(excludeValReq).get());
    assertThat(((FeServiceException) excludeErr.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);

    ExecutionException emptyId =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .updateDeviceDimensionConfig(
                        UpdateDeviceDimensionConfigRequest.getDefaultInstance())
                    .get());
    assertThat(((FeServiceException) emptyId.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);
    assertThat(emptyId).hasCauseThat().hasMessageThat().isEqualTo("device_id must not be empty.");
  }

  @Test
  public void commitDeviceConfigUpdatesWithDetails_duplicateDeviceIdAcrossHosts_rejects() {
    DeviceTarget hostA =
        DeviceTarget.newBuilder().setDeviceId("dev-1").setHostName("host-a").build();
    DeviceTarget hostB =
        DeviceTarget.newBuilder().setDeviceId("dev-1").setHostName("host-b").build();
    fleet.setFleetQueryResponse(
        labViewResponse(labData("host-a", "dev-1"), labData("host-b", "dev-1")));

    ExecutionException error =
        assertThrows(
            ExecutionException.class,
            () ->
                atsConfigSupport
                    .commitDeviceConfigUpdatesWithDetails(
                        ImmutableList.of(hostA, hostB), config -> config, "Failed")
                    .get());

    assertThat(((FeServiceException) error.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);
    assertThat(error)
        .hasCauseThat()
        .hasMessageThat()
        .contains("Duplicate device ID dev-1 across different hosts");
    verify(configurationProvider, never()).updateDeviceConfigs(any(), any());
  }

  @Test
  public void commitDeviceConfigUpdatesWithDetails_missingDeviceWithAndWithoutHost_isNotFound()
      throws Exception {
    DeviceTarget withoutHost = DeviceTarget.newBuilder().setDeviceId("dev-missing").build();
    DeviceTarget withHost = withoutHost.toBuilder().setHostName("host-a").build();
    fleet.setFleetQueryResponse(labViewResponse(labData("host-a", "dev-1")));

    BatchUpdateResult result =
        atsConfigSupport
            .commitDeviceConfigUpdatesWithDetails(
                ImmutableList.of(withoutHost, withHost), config -> config, "Failed")
            .get();

    UpdateError notFound =
        UpdateError.newBuilder()
            .setCode(UpdateError.Code.VALIDATION_ERROR)
            .setMessage("Device not found")
            .build();
    assertThat(result.updatedCount()).isEqualTo(0);
    assertThat(result.errors()).containsExactly("dev-missing", notFound);
    assertThat(result.failures())
        .containsExactly(
            BatchDimensionFailure.newBuilder().setDevice(withHost).setError(notFound).build());
    verify(configurationProvider, never()).updateDeviceConfigs(any(), any());
  }

  @Test
  public void resolveAndValidateTargets_resolvesUniqueAliasAndRejectsAmbiguousMultiHost() {
    DeviceTarget knownA =
        DeviceTarget.newBuilder().setDeviceId("dev-1").setHostName("host-a").build();
    DeviceTarget emptyAlias = DeviceTarget.newBuilder().setDeviceId("dev-1").build();
    DeviceTarget knownB =
        DeviceTarget.newBuilder().setDeviceId("dev-1").setHostName("host-b").build();

    assertThat(
            AtsConfigSupport.resolveAndValidateTargets(
                ImmutableList.of(emptyAlias, knownA), ImmutableList.of(knownA)))
        .containsExactly(knownA);

    FeServiceException ambiguous =
        assertThrows(
            FeServiceException.class,
            () ->
                AtsConfigSupport.resolveAndValidateTargets(
                    ImmutableList.of(emptyAlias), ImmutableList.of(knownA, knownB)));
    assertThat(ambiguous.getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
    assertThat(ambiguous).hasMessageThat().contains("Ambiguous device ID dev-1");

    FeServiceException conflict =
        assertThrows(
            FeServiceException.class,
            () ->
                AtsConfigSupport.resolveAndValidateTargets(
                    ImmutableList.of(knownA, knownB), ImmutableList.of(knownA, knownB)));
    assertThat(conflict.getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
    assertThat(conflict)
        .hasMessageThat()
        .contains("Duplicate device ID dev-1 across different hosts");
  }

  @Test
  public void commitDeviceConfigUpdatesWithDetails_emptyTargets_returnsZeroResult()
      throws Exception {
    ListenableFuture<BatchUpdateResult> future =
        atsConfigSupport.commitDeviceConfigUpdatesWithDetails(
            ImmutableList.of(), config -> config, "Failed");

    assertThat(future.isDone()).isTrue();
    BatchUpdateResult result = future.get();
    assertThat(result.updatedCount()).isEqualTo(0);
    assertThat(result.failures()).isEmpty();
    assertThat(result.errors()).isEmpty();
    verify(labInfoProvider, never()).getLabInfoAsync(any(), any());
    verify(configurationProvider, never()).updateDeviceConfigs(any(), any());
  }

  @Test
  public void commitDeviceConfigUpdatesWithDetails_failedFuture_reportsAllResolvedTargets()
      throws Exception {
    DeviceTarget first = DeviceTarget.newBuilder().setDeviceId("dev-1").build();
    DeviceTarget second =
        DeviceTarget.newBuilder().setDeviceId("dev-2").setHostName("host-b").build();
    fleet.setFleetQueryResponse(
        labViewResponse(labData("host-a", "dev-1"), labData("host-b", "dev-2")));
    when(configurationProvider.updateDeviceConfigs(any(), eq(UniverseScope.SELF)))
        .thenReturn(immediateFailedFuture(new IllegalStateException("Backend unavailable")));

    BatchUpdateResult result =
        atsConfigSupport
            .commitDeviceConfigUpdatesWithDetails(
                ImmutableList.of(first, second), config -> config, "Failed")
            .get();

    UpdateError error =
        UpdateError.newBuilder()
            .setCode(UpdateError.Code.UNKNOWN)
            .setMessage("Backend unavailable")
            .build();
    assertThat(result.updatedCount()).isEqualTo(0);
    assertThat(result.errors()).containsExactly("dev-1", error, "dev-2", error);
    assertThat(result.failures())
        .containsExactly(
            BatchDimensionFailure.newBuilder()
                .setDevice(first.toBuilder().setHostName("host-a"))
                .setError(error)
                .build(),
            BatchDimensionFailure.newBuilder().setDevice(second).setError(error).build());
  }

  @Test
  public void commitDeviceConfigUpdatesWithDetails_invalidDeviceId_returnsValidationFailure()
      throws Exception {
    DeviceTarget invalid =
        DeviceTarget.newBuilder().setDeviceId("bad id!").setHostName("host-a").build();
    fleet.setFleetQueryResponse(labViewResponse(labData("host-a", "dev-1")));

    BatchUpdateResult result =
        atsConfigSupport
            .commitDeviceConfigUpdatesWithDetails(
                ImmutableList.of(invalid), config -> config, "Failed")
            .get();

    UpdateError expectedError =
        UpdateError.newBuilder()
            .setCode(UpdateError.Code.VALIDATION_ERROR)
            .setMessage("Invalid device ID")
            .build();
    assertThat(result.updatedCount()).isEqualTo(0);
    assertThat(result.failures())
        .containsExactly(
            BatchDimensionFailure.newBuilder().setDevice(invalid).setError(expectedError).build());
    assertThat(result.errors()).containsExactly("bad id!", expectedError);
    verify(configurationProvider, never()).updateDeviceConfigs(any(), any());
  }

  @Test
  public void commitDeviceConfigUpdatesWithDetails_allSucceeded_returnsUpdatedCount()
      throws Exception {
    DeviceTarget targetA =
        DeviceTarget.newBuilder().setDeviceId("dev-1").setHostName("host-a").build();
    DeviceTarget targetB =
        DeviceTarget.newBuilder().setDeviceId("dev-2").setHostName("host-b").build();
    fleet.setFleetQueryResponse(
        labViewResponse(labData("host-a", "dev-1"), labData("host-b", "dev-2")));
    when(configurationProvider.updateDeviceConfigs(any(), eq(UniverseScope.SELF)))
        .thenReturn(immediateFuture(ImmutableMap.of()));

    BatchUpdateResult result =
        atsConfigSupport
            .commitDeviceConfigUpdatesWithDetails(
                ImmutableList.of(targetA, targetB), config -> config, "Failed")
            .get();

    assertThat(result.updatedCount()).isEqualTo(2);
    assertThat(result.failures()).isEmpty();
    assertThat(result.errors()).isEmpty();
  }

  @Test
  public void
      commitDeviceConfigUpdatesWithDetails_partialBackendError_recordsHostQualifiedFailureAndCount()
          throws Exception {
    DeviceTarget targetA =
        DeviceTarget.newBuilder().setDeviceId("dev-1").setHostName("host-a").build();
    DeviceTarget targetB =
        DeviceTarget.newBuilder().setDeviceId("dev-2").setHostName("host-b").build();
    fleet.setFleetQueryResponse(
        labViewResponse(labData("host-a", "dev-1"), labData("host-b", "dev-2")));
    when(configurationProvider.updateDeviceConfigs(any(), eq(UniverseScope.SELF)))
        .thenReturn(immediateFuture(ImmutableMap.of("dev-1", "write failed")));

    BatchUpdateResult result =
        atsConfigSupport
            .commitDeviceConfigUpdatesWithDetails(
                ImmutableList.of(targetA, targetB), config -> config, "Failed")
            .get();

    UpdateError expectedError =
        UpdateError.newBuilder()
            .setCode(UpdateError.Code.UNKNOWN)
            .setMessage("write failed")
            .build();
    assertThat(result.updatedCount()).isEqualTo(1);
    assertThat(result.failures())
        .containsExactly(
            BatchDimensionFailure.newBuilder().setDevice(targetA).setError(expectedError).build());
    assertThat(result.errors()).containsExactly("dev-1", expectedError);
  }

  private static DeviceDimension dim(String name, String value) {
    return DeviceDimension.newBuilder().setName(name).setValue(value).build();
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
