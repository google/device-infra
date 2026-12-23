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
import static com.google.common.util.concurrent.Futures.immediateVoidFuture;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.BasicDeviceConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Basic.WifiConfig;
import com.google.devtools.mobileharness.api.deviceconfig.proto.Lab.LabConfig;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabLocator;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult.LabView;
import com.google.devtools.mobileharness.fe.v6.service.config.handlers.FakeBatchFleet;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapability;
import com.google.devtools.mobileharness.fe.v6.service.config.util.ConfigServiceCapabilityFactory;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetHostWifiConfigsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchGetHostWifiConfigsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateHostWifiConfigsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.BatchUpdateHostWifiConfigsResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.CandidateHostWifi;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.ClearDeviceWifi;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.DeviceWifi;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostWifiConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.GetHostWifiConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostWifiChangeGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.HostWifiGroup;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewBatchHostWifiConfigUpdateRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.PreviewBatchHostWifiConfigUpdateResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.TargetDeviceWifi;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateHostWifiConfigRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.config.UpdateHostWifiConfigResponse;
import com.google.devtools.mobileharness.fe.v6.service.shared.auth.IamPermissionChecker;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.ConfigurationProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import io.grpc.Status;
import java.util.Arrays;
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
public final class AtsHostWifiHandlerTest {

  private static final DeviceWifi LAB_A =
      DeviceWifi.newBuilder().setSsid("LabA").setPsk("p1").build();
  private static final DeviceWifi LAB_B =
      DeviceWifi.newBuilder().setSsid("LabB").setScanSsid(true).build();

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Bind @Mock private LabInfoProvider labInfoProvider;
  @Bind @Mock private ConfigurationProvider configurationProvider;
  @Bind @Mock private ConfigServiceCapabilityFactory configServiceCapabilityFactory;
  @Mock private IamPermissionChecker iamPermissionChecker;
  @Mock private ConfigServiceCapability configServiceCapability;

  @Bind private final ListeningExecutorService executor = newDirectExecutorService();

  @Inject private AtsHostWifiHandler handler;

  private FakeBatchFleet fleet;

  @Before
  public void setUp() {
    when(configServiceCapabilityFactory.create(any(UniverseScope.class)))
        .thenReturn(configServiceCapability);
    when(configurationProvider.updateLabConfig(any(), any(), eq(UniverseScope.SELF)))
        .thenReturn(immediateVoidFuture());

    fleet =
        new FakeBatchFleet(
                labInfoProvider, configurationProvider, iamPermissionChecker, UniverseScope.SELF)
            .install();

    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
  }

  @Test
  // Explicitly verifies legacy BasicDeviceConfig.default_wifi is ignored for host Wi-Fi.
  @SuppressWarnings("deprecation")
  public void getHostWifiConfig_returnsCurrentWifiAndNetworksOnOtherHosts() throws Exception {
    fleet.setFleetQueryResponse(
        labViewResponse("host-1", "host-2", "host-3", "host-4", "host-fail"));
    fleet.setLabConfig("host-1", labConfigWithWifi("host-1", LAB_A));
    fleet.setLabConfig("host-2", labConfigWithWifi("host-2", LAB_A));
    fleet.setLabConfig("host-3", labConfigWithWifi("host-3", LAB_B));
    // host-4 has only the legacy default_device_config.default_wifi, not LabConfig.wifi_config.
    fleet.setLabConfig(
        "host-4",
        LabConfig.newBuilder()
            .setHostName("host-4")
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder()
                    .setDefaultWifi(WifiConfig.newBuilder().setSsid("LegacyOnly")))
            .build());
    fleet.failLabConfig("host-fail");

    GetHostWifiConfigResponse host1 =
        handler
            .getHostWifiConfig(GetHostWifiConfigRequest.newBuilder().setHostName("host-1").build())
            .get();
    assertThat(host1)
        .isEqualTo(
            GetHostWifiConfigResponse.newBuilder()
                .setHostName("host-1")
                .setCurrentWifi(LAB_A)
                .addCandidateWifis(candidate(LAB_A, 1))
                .addCandidateWifis(candidate(LAB_B, 1))
                .build());

    GetHostWifiConfigResponse host4 =
        handler
            .getHostWifiConfig(
                GetHostWifiConfigRequest.newBuilder().setHostName(" host-4 ").build())
            .get();
    assertThat(host4.getCurrentWifi()).isEqualTo(DeviceWifi.getDefaultInstance());
    assertThat(host4.getCandidateWifisList())
        .containsExactly(candidate(LAB_A, 2), candidate(LAB_B, 1))
        .inOrder();

    // A load failure for the requested host fails the RPC instead of returning an empty form.
    assertCode(
        Status.Code.INTERNAL,
        () ->
            handler
                .getHostWifiConfig(
                    GetHostWifiConfigRequest.newBuilder().setHostName("host-fail").build())
                .get());
  }

  @Test
  public void getHostWifiConfig_unknownOrEmptyHostOrUnavailableService_fails() {
    fleet.setFleetQueryResponse(labViewResponse("host-1"));

    assertCode(
        Status.Code.NOT_FOUND,
        () ->
            handler
                .getHostWifiConfig(
                    GetHostWifiConfigRequest.newBuilder().setHostName("host-missing").build())
                .get());
    assertCode(
        Status.Code.INVALID_ARGUMENT,
        () -> handler.getHostWifiConfig(GetHostWifiConfigRequest.getDefaultInstance()).get());

    fleet.failLabInfo();
    assertCode(
        Status.Code.INTERNAL,
        () ->
            handler
                .getHostWifiConfig(
                    GetHostWifiConfigRequest.newBuilder().setHostName("host-1").build())
                .get());

    doThrow(new UnsupportedOperationException("Config unavailable"))
        .when(configServiceCapability)
        .checkConfigServiceAvailability();
    assertCode(
        Status.Code.FAILED_PRECONDITION,
        () ->
            handler
                .getHostWifiConfig(
                    GetHostWifiConfigRequest.newBuilder().setHostName("host-1").build())
                .get());
  }

  @Test
  public void batchGetHostWifiConfigs_groupsSelectedHostsAndListsNetworksOutsideSelection()
      throws Exception {
    fleet.setFleetQueryResponse(
        labViewResponse("host-1", "host-2", "host-3", "host-4", "host-5", "host-6", "host-7"));
    fleet.setLabConfig("host-1", labConfigWithWifi("host-1", LAB_A));
    fleet.setLabConfig("host-2", LabConfig.newBuilder().setHostName("host-2").build());
    fleet.setLabConfig("host-3", labConfigWithWifi("host-3", LAB_A));
    fleet.setLabConfig("host-4", labConfigWithWifi("host-4", LAB_B));
    // Non-selected failing host is skipped from suggestions without failing the selected read.
    fleet.failLabConfig("host-5");
    fleet.setLabConfig("host-6", LabConfig.newBuilder().setHostName("host-6").build());
    fleet.setLabConfig("host-7", LabConfig.newBuilder().setHostName("host-7").build());

    BatchGetHostWifiConfigsResponse response =
        handler
            .batchGetHostWifiConfigs(
                BatchGetHostWifiConfigsRequest.newBuilder()
                    .addHostNames("host-2")
                    .addHostNames("host-6")
                    .addHostNames("host-7")
                    .addHostNames("host-1")
                    .addHostNames("host-3")
                    .addHostNames("host-1")
                    .build())
            .get();

    // Even when the no-Wi-Fi group is the largest (3 hosts vs 2), configured Wi-Fi comes first.
    assertThat(response.getGroupsList())
        .containsExactly(
            group(LAB_A, "host-1", "host-3"),
            group(DeviceWifi.getDefaultInstance(), "host-2", "host-6", "host-7"))
        .inOrder();
    assertThat(response.getCandidateWifisList()).containsExactly(candidate(LAB_B, 1));

    // Equal-sized configured groups tie-break by SSID, PSK, and scan_ssid, with no-Wi-Fi last.
    DeviceWifi labAHidden = LAB_A.toBuilder().setScanSsid(true).build();
    DeviceWifi labAPsk2 = LAB_A.toBuilder().setPsk("p2").build();
    fleet.setFleetQueryResponse(labViewResponse("host-1", "host-2", "host-4", "host-8", "host-9"));
    fleet.setLabConfig("host-8", labConfigWithWifi("host-8", labAHidden));
    fleet.setLabConfig("host-9", labConfigWithWifi("host-9", labAPsk2));

    BatchGetHostWifiConfigsResponse tieBreak =
        handler
            .batchGetHostWifiConfigs(
                BatchGetHostWifiConfigsRequest.newBuilder()
                    .addHostNames("host-2")
                    .addHostNames("host-4")
                    .addHostNames("host-9")
                    .addHostNames("host-8")
                    .addHostNames("host-1")
                    .build())
            .get();
    assertThat(tieBreak.getGroupsList())
        .containsExactly(
            group(LAB_A, "host-1"),
            group(labAHidden, "host-8"),
            group(labAPsk2, "host-9"),
            group(LAB_B, "host-4"),
            group(DeviceWifi.getDefaultInstance(), "host-2"))
        .inOrder();
  }

  @Test
  public void batchGetHostWifiConfigs_selectedHostMissingOrLoadFails_failsTheRpc() {
    fleet.setFleetQueryResponse(labViewResponse("host-1", "host-fail"));
    fleet.setLabConfig("host-1", labConfigWithWifi("host-1", LAB_A));
    fleet.failLabConfig("host-fail");

    assertCode(
        Status.Code.NOT_FOUND,
        () ->
            handler
                .batchGetHostWifiConfigs(
                    BatchGetHostWifiConfigsRequest.newBuilder()
                        .addHostNames("host-1")
                        .addHostNames("host-missing")
                        .build())
                .get());
    assertCode(
        Status.Code.INTERNAL,
        () ->
            handler
                .batchGetHostWifiConfigs(
                    BatchGetHostWifiConfigsRequest.newBuilder()
                        .addHostNames("host-1")
                        .addHostNames("host-fail")
                        .build())
                .get());
    assertCode(
        Status.Code.INVALID_ARGUMENT,
        () ->
            handler
                .batchGetHostWifiConfigs(
                    BatchGetHostWifiConfigsRequest.newBuilder().addHostNames(" ").build())
                .get());

    fleet.failLabInfo();
    assertCode(
        Status.Code.INTERNAL,
        () ->
            handler
                .batchGetHostWifiConfigs(
                    BatchGetHostWifiConfigsRequest.newBuilder().addHostNames("host-1").build())
                .get());
  }

  @Test
  public void batchGetHostWifiConfigs_noHosts_returnsEmptyResponseWithoutLoadingHosts()
      throws Exception {
    fleet.setFleetQueryResponse(labViewResponse("host-1"));
    fleet.setLabConfig("host-1", labConfigWithWifi("host-1", LAB_A));

    assertThat(
            handler
                .batchGetHostWifiConfigs(BatchGetHostWifiConfigsRequest.getDefaultInstance())
                .get())
        .isEqualTo(BatchGetHostWifiConfigsResponse.getDefaultInstance());
    verify(labInfoProvider, never()).getLabInfoAsync(any(), any());
  }

  @Test
  public void previewBatchHostWifiConfigUpdate_returnsServerComputedChangeGroups()
      throws Exception {
    fleet.setFleetQueryResponse(labViewResponse("host-1", "host-2", "host-3", "host-4", "host-5"));
    fleet.setLabConfig("host-1", labConfigWithWifi("host-1", LAB_A));
    fleet.setLabConfig("host-2", LabConfig.newBuilder().setHostName("host-2").build());
    fleet.setLabConfig("host-3", labConfigWithWifi("host-3", LAB_A));
    fleet.setLabConfig("host-4", labConfigWithWifi("host-4", LAB_B));
    fleet.setLabConfig("host-5", labConfigWithWifi("host-5", LAB_A));

    PreviewBatchHostWifiConfigUpdateResponse setLabA =
        handler
            .previewBatchHostWifiConfigUpdate(
                PreviewBatchHostWifiConfigUpdateRequest.newBuilder()
                    .addHostNames("host-1")
                    .addHostNames("host-2")
                    .addHostNames("host-3")
                    .addHostNames("host-4")
                    .addHostNames("host-5")
                    .setTarget(TargetDeviceWifi.newBuilder().setWifi(LAB_A))
                    .build())
            .get();
    assertThat(setLabA)
        .isEqualTo(
            PreviewBatchHostWifiConfigUpdateResponse.newBuilder()
                .addGroups(
                    HostWifiChangeGroup.newBuilder().addAddedValues("LabA").addHostNames("host-2"))
                .addGroups(
                    HostWifiChangeGroup.newBuilder()
                        .addRemovedValues("LabB")
                        .addAddedValues("LabA")
                        .addHostNames("host-4"))
                .setAlreadyMatchesCount(3)
                .build());

    // Setting a hidden network on an unset host adds both the SSID and "Hidden".
    PreviewBatchHostWifiConfigUpdateResponse setHidden =
        handler
            .previewBatchHostWifiConfigUpdate(
                PreviewBatchHostWifiConfigUpdateRequest.newBuilder()
                    .addHostNames("host-2")
                    .setTarget(TargetDeviceWifi.newBuilder().setWifi(LAB_B))
                    .build())
            .get();
    assertThat(setHidden.getGroupsList())
        .containsExactly(
            HostWifiChangeGroup.newBuilder()
                .addAddedValues("LabB")
                .addAddedValues("Hidden")
                .addHostNames("host-2")
                .build());
    assertThat(setHidden.getAlreadyMatchesCount()).isEqualTo(0);

    PreviewBatchHostWifiConfigUpdateResponse clear =
        handler
            .previewBatchHostWifiConfigUpdate(
                PreviewBatchHostWifiConfigUpdateRequest.newBuilder()
                    .addHostNames("host-1")
                    .addHostNames("host-2")
                    .addHostNames("host-3")
                    .setTarget(
                        TargetDeviceWifi.newBuilder()
                            .setClearWifi(ClearDeviceWifi.getDefaultInstance()))
                    .build())
            .get();
    assertThat(clear.getGroupsList())
        .containsExactly(
            HostWifiChangeGroup.newBuilder()
                .addRemovedValues("LabA")
                .addHostNames("host-1")
                .addHostNames("host-3")
                .build());
    assertThat(clear.getAlreadyMatchesCount()).isEqualTo(1);
  }

  @Test
  public void
      previewBatchHostWifiConfigUpdate_sameSsidPasswordAndHiddenChanges_mergeIdenticalDiffs()
          throws Exception {
    fleet.setFleetQueryResponse(labViewResponse("host-1", "host-2", "host-3", "host-4"));
    // host-1 and host-2 have different old passwords on LabA -> both produce [LabA] [+ New
    // password].
    fleet.setLabConfig(
        "host-1",
        labConfigWithWifi(
            "host-1", DeviceWifi.newBuilder().setSsid("LabA").setPsk("old1").build()));
    fleet.setLabConfig(
        "host-2",
        labConfigWithWifi(
            "host-2", DeviceWifi.newBuilder().setSsid("LabA").setPsk("old2").build()));
    // host-3 is open + hidden -> adding password and turning off hidden.
    fleet.setLabConfig(
        "host-3",
        labConfigWithWifi(
            "host-3", DeviceWifi.newBuilder().setSsid("LabA").setScanSsid(true).build()));
    // host-4 already matches target.
    DeviceWifi target = DeviceWifi.newBuilder().setSsid("LabA").setPsk("new-secret").build();
    fleet.setLabConfig("host-4", labConfigWithWifi("host-4", target));

    PreviewBatchHostWifiConfigUpdateResponse updatePassword =
        handler
            .previewBatchHostWifiConfigUpdate(
                PreviewBatchHostWifiConfigUpdateRequest.newBuilder()
                    .addHostNames("host-1")
                    .addHostNames("host-2")
                    .addHostNames("host-3")
                    .addHostNames("host-4")
                    .setTarget(TargetDeviceWifi.newBuilder().setWifi(target))
                    .build())
            .get();
    assertThat(updatePassword.getGroupsList())
        .containsExactly(
            HostWifiChangeGroup.newBuilder()
                .addKeptValues("LabA")
                .addAddedValues("New password")
                .addHostNames("host-1")
                .addHostNames("host-2")
                .build(),
            HostWifiChangeGroup.newBuilder()
                .addKeptValues("LabA")
                .addRemovedValues("Hidden")
                .addAddedValues("Password")
                .addHostNames("host-3")
                .build())
        .inOrder();
    assertThat(updatePassword.getAlreadyMatchesCount()).isEqualTo(1);

    // Removing password and enabling hidden on host-1.
    PreviewBatchHostWifiConfigUpdateResponse removePasswordAndHide =
        handler
            .previewBatchHostWifiConfigUpdate(
                PreviewBatchHostWifiConfigUpdateRequest.newBuilder()
                    .addHostNames("host-1")
                    .setTarget(
                        TargetDeviceWifi.newBuilder()
                            .setWifi(
                                DeviceWifi.newBuilder().setSsid("LabA").setScanSsid(true).build()))
                    .build())
            .get();
    assertThat(removePasswordAndHide.getGroupsList())
        .containsExactly(
            HostWifiChangeGroup.newBuilder()
                .addKeptValues("LabA")
                .addRemovedValues("Password")
                .addAddedValues("Hidden")
                .addHostNames("host-1")
                .build());
  }

  @Test
  public void previewBatchHostWifiConfigUpdate_missingHostOrLoadFailure_failsTheRpc() {
    fleet.setFleetQueryResponse(labViewResponse("host-1", "host-fail"));
    fleet.setLabConfig("host-1", labConfigWithWifi("host-1", LAB_A));
    fleet.failLabConfig("host-fail");
    TargetDeviceWifi clearTarget =
        TargetDeviceWifi.newBuilder().setClearWifi(ClearDeviceWifi.getDefaultInstance()).build();

    assertCode(
        Status.Code.NOT_FOUND,
        () ->
            handler
                .previewBatchHostWifiConfigUpdate(
                    PreviewBatchHostWifiConfigUpdateRequest.newBuilder()
                        .addHostNames("host-missing")
                        .setTarget(clearTarget)
                        .build())
                .get());
    assertCode(
        Status.Code.INTERNAL,
        () ->
            handler
                .previewBatchHostWifiConfigUpdate(
                    PreviewBatchHostWifiConfigUpdateRequest.newBuilder()
                        .addHostNames("host-fail")
                        .setTarget(clearTarget)
                        .build())
                .get());
  }

  @Test
  // Verifies legacy default_wifi is preserved when updating LabConfig.wifi_config.
  @SuppressWarnings("deprecation")
  public void updateHostWifiConfig_setsAndClearsWifiWhilePreservingOtherFields() throws Exception {
    fleet.setFleetQueryResponse(labViewResponse("host-1"));
    LabConfig original =
        LabConfig.newBuilder()
            .setHostName("host-1")
            .addOverTcpIp("10.0.0.1")
            .setDefaultDeviceConfig(
                BasicDeviceConfig.newBuilder()
                    .setDefaultWifi(WifiConfig.newBuilder().setSsid("LegacyDeviceDefault")))
            .build();
    fleet.setLabConfig("host-1", original);
    DeviceWifi newWifi =
        DeviceWifi.newBuilder().setSsid("NewLabWifi").setPsk("secret").setScanSsid(true).build();

    UpdateHostWifiConfigResponse setResponse =
        handler
            .updateHostWifiConfig(
                UpdateHostWifiConfigRequest.newBuilder()
                    .setHostName("host-1")
                    .setTarget(
                        TargetDeviceWifi.newBuilder()
                            .setWifi(newWifi.toBuilder().setSsid(" NewLabWifi ")))
                    .build())
            .get();

    assertThat(setResponse.getCurrentWifi()).isEqualTo(newWifi);
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq("host-1"), captor.capture(), eq(UniverseScope.SELF));
    LabConfig written = captor.getValue();
    assertThat(written.getOverTcpIpList()).containsExactly("10.0.0.1");
    assertThat(written.getDefaultDeviceConfig().getDefaultWifi().getSsid())
        .isEqualTo("LegacyDeviceDefault");
    assertThat(written.getWifiConfig())
        .isEqualTo(
            WifiConfig.newBuilder()
                .setSsid("NewLabWifi")
                .setPsk("secret")
                .setScanSsid(true)
                .build());

    fleet.setLabConfig("host-1", written);
    UpdateHostWifiConfigResponse clearResponse =
        handler
            .updateHostWifiConfig(
                UpdateHostWifiConfigRequest.newBuilder()
                    .setHostName("host-1")
                    .setTarget(
                        TargetDeviceWifi.newBuilder()
                            .setClearWifi(ClearDeviceWifi.getDefaultInstance()))
                    .build())
            .get();

    assertThat(clearResponse.getCurrentWifi()).isEqualTo(DeviceWifi.getDefaultInstance());
    ArgumentCaptor<LabConfig> clearCaptor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider, times(2))
        .updateLabConfig(eq("host-1"), clearCaptor.capture(), eq(UniverseScope.SELF));
    assertThat(clearCaptor.getValue().hasWifiConfig()).isFalse();
    assertThat(clearCaptor.getValue().getOverTcpIpList()).containsExactly("10.0.0.1");
  }

  @Test
  public void updateHostWifiConfig_missingLoadAndWriteFailures_failTheRpc() {
    fleet.setFleetQueryResponse(labViewResponse("host-1", "host-fail"));
    fleet.setLabConfig("host-1", labConfigWithWifi("host-1", LAB_A));
    fleet.failLabConfig("host-fail");
    when(configurationProvider.updateLabConfig(eq("host-1"), any(), eq(UniverseScope.SELF)))
        .thenReturn(immediateFailedFuture(new IllegalStateException("disk full")));
    TargetDeviceWifi target = TargetDeviceWifi.newBuilder().setWifi(LAB_B).build();

    assertCode(
        Status.Code.NOT_FOUND,
        () ->
            handler
                .updateHostWifiConfig(
                    UpdateHostWifiConfigRequest.newBuilder()
                        .setHostName("host-missing")
                        .setTarget(target)
                        .build())
                .get());
    assertCode(
        Status.Code.INTERNAL,
        () ->
            handler
                .updateHostWifiConfig(
                    UpdateHostWifiConfigRequest.newBuilder()
                        .setHostName("host-fail")
                        .setTarget(target)
                        .build())
                .get());
    ExecutionException writeFailure =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .updateHostWifiConfig(
                        UpdateHostWifiConfigRequest.newBuilder()
                            .setHostName("host-1")
                            .setTarget(target)
                            .build())
                    .get());
    assertThat(writeFailure).hasCauseThat().hasMessageThat().isEqualTo("disk full");
  }

  @Test
  public void updateHostWifiConfig_emptyHostOrUnavailableService_failsWithoutWriting() {
    fleet.setFleetQueryResponse(labViewResponse("host-1"));
    fleet.setLabConfig("host-1", labConfigWithWifi("host-1", LAB_A));
    TargetDeviceWifi target = TargetDeviceWifi.newBuilder().setWifi(LAB_B).build();

    ExecutionException emptyHost =
        assertThrows(
            ExecutionException.class,
            () ->
                handler
                    .updateHostWifiConfig(
                        UpdateHostWifiConfigRequest.newBuilder()
                            .setHostName(" ")
                            .setTarget(target)
                            .build())
                    .get());
    assertThat(((FeServiceException) emptyHost.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);
    assertThat(emptyHost).hasCauseThat().hasMessageThat().isEqualTo("host_name must not be empty.");

    doThrow(new UnsupportedOperationException("Config unavailable"))
        .when(configServiceCapability)
        .checkConfigServiceAvailability();
    assertCode(
        Status.Code.FAILED_PRECONDITION,
        () ->
            handler
                .updateHostWifiConfig(
                    UpdateHostWifiConfigRequest.newBuilder()
                        .setHostName("host-1")
                        .setTarget(target)
                        .build())
                .get());
    verify(configurationProvider, never()).updateLabConfig(any(), any(), any());
  }

  @Test
  public void batchUpdateHostWifiConfigs_returnsUpdatedHostsAndErrorsByHost() throws Exception {
    fleet.setFleetQueryResponse(labViewResponse("host-1", "host-2", "host-fail"));
    fleet.setLabConfig("host-1", LabConfig.newBuilder().setHostName("host-1").build());
    fleet.setLabConfig("host-2", labConfigWithWifi("host-2", LAB_B));
    fleet.failLabConfig("host-fail");
    when(configurationProvider.updateLabConfig(eq("host-2"), any(), eq(UniverseScope.SELF)))
        .thenReturn(immediateFailedFuture(new IllegalStateException("disk full")));

    BatchUpdateHostWifiConfigsResponse response =
        handler
            .batchUpdateHostWifiConfigs(
                BatchUpdateHostWifiConfigsRequest.newBuilder()
                    .addHostNames("host-1")
                    .addHostNames("host-2")
                    .addHostNames("host-fail")
                    .addHostNames("unknown-host")
                    .setTarget(TargetDeviceWifi.newBuilder().setWifi(LAB_A))
                    .build())
            .get();

    assertThat(response.getUpdatedHostNamesList()).containsExactly("host-1");
    assertThat(response.getErrorsMap().keySet())
        .containsExactly("unknown-host", "host-fail", "host-2");
    assertThat(response.getErrorsMap().get("host-2").getMessage()).isEqualTo("disk full");
    assertThat(response.getErrorsMap().get("host-fail").getMessage())
        .isEqualTo("Failed to load host configuration");
    assertThat(response.getErrorsMap().get("unknown-host").getMessage())
        .isEqualTo("Host not found");
    ArgumentCaptor<LabConfig> captor = ArgumentCaptor.forClass(LabConfig.class);
    verify(configurationProvider)
        .updateLabConfig(eq("host-1"), captor.capture(), eq(UniverseScope.SELF));
    assertThat(captor.getValue().getWifiConfig())
        .isEqualTo(WifiConfig.newBuilder().setSsid("LabA").setPsk("p1").build());
  }

  @Test
  public void batchUpdateHostWifiConfigs_firstHostWriteFails_reportsOnlyThatHost()
      throws Exception {
    fleet.setFleetQueryResponse(labViewResponse("host-1", "host-2"));
    fleet.setLabConfig("host-1", labConfigWithWifi("host-1", LAB_B));
    fleet.setLabConfig("host-2", labConfigWithWifi("host-2", LAB_B));
    when(configurationProvider.updateLabConfig(eq("host-1"), any(), eq(UniverseScope.SELF)))
        .thenReturn(immediateFailedFuture(new IllegalStateException()));

    BatchUpdateHostWifiConfigsResponse response =
        handler
            .batchUpdateHostWifiConfigs(
                BatchUpdateHostWifiConfigsRequest.newBuilder()
                    .addHostNames("host-1")
                    .addHostNames("host-2")
                    .setTarget(TargetDeviceWifi.newBuilder().setWifi(LAB_A))
                    .build())
            .get();

    assertThat(response.getUpdatedHostNamesList()).containsExactly("host-2");
    assertThat(response.getErrorsMap().keySet()).containsExactly("host-1");
    assertThat(response.getErrorsMap().get("host-1").getMessage())
        .isEqualTo("Failed to update host Wi-Fi configuration.");
  }

  @Test
  public void getHostWifiConfig_wifiWithoutSsid_isNotSet() throws Exception {
    fleet.setFleetQueryResponse(labViewResponse("host-1"));
    fleet.setLabConfig(
        "host-1",
        LabConfig.newBuilder()
            .setHostName("host-1")
            .setWifiConfig(WifiConfig.newBuilder().setPsk("orphan").setScanSsid(true))
            .build());

    GetHostWifiConfigResponse response =
        handler
            .getHostWifiConfig(GetHostWifiConfigRequest.newBuilder().setHostName("host-1").build())
            .get();

    assertThat(response.getCurrentWifi()).isEqualTo(DeviceWifi.getDefaultInstance());
  }

  @Test
  public void batchGetHostWifiConfigs_moreHostsThanAllowed_returnsInvalidArgument() {
    BatchGetHostWifiConfigsRequest.Builder request = BatchGetHostWifiConfigsRequest.newBuilder();
    for (int i = 0; i <= AtsHostWifiHandler.MAX_BATCH_HOST_NAMES; i++) {
      request.addHostNames("host-" + i);
    }

    assertCode(
        Status.Code.INVALID_ARGUMENT, () -> handler.batchGetHostWifiConfigs(request.build()).get());
    verify(labInfoProvider, never()).getLabInfoAsync(any(), any());
  }

  @Test
  public void hostWifiWrites_rejectUnsetOrBlankTargets() {
    assertCode(
        Status.Code.INVALID_ARGUMENT,
        () ->
            handler
                .batchUpdateHostWifiConfigs(
                    BatchUpdateHostWifiConfigsRequest.newBuilder().addHostNames("host-1").build())
                .get());
    assertCode(
        Status.Code.INVALID_ARGUMENT,
        () ->
            handler
                .batchUpdateHostWifiConfigs(
                    BatchUpdateHostWifiConfigsRequest.newBuilder()
                        .addHostNames("host-1")
                        .setTarget(
                            TargetDeviceWifi.newBuilder()
                                .setWifi(DeviceWifi.newBuilder().setSsid("   ")))
                        .build())
                .get());
    assertCode(
        Status.Code.INVALID_ARGUMENT,
        () ->
            handler
                .previewBatchHostWifiConfigUpdate(
                    PreviewBatchHostWifiConfigUpdateRequest.newBuilder()
                        .addHostNames("host-1")
                        .build())
                .get());
    assertCode(
        Status.Code.INVALID_ARGUMENT,
        () ->
            handler
                .updateHostWifiConfig(
                    UpdateHostWifiConfigRequest.newBuilder().setHostName("host-1").build())
                .get());
    verify(configurationProvider, never()).updateLabConfig(any(), any(), any());
  }

  private static void assertCode(Status.Code code, ThrowingRunnable runnable) {
    ExecutionException thrown = assertThrows(ExecutionException.class, runnable);
    assertThat(((FeServiceException) thrown.getCause()).getCode()).isEqualTo(code);
  }

  private static LabConfig labConfigWithWifi(String hostName, DeviceWifi wifi) {
    return LabConfig.newBuilder()
        .setHostName(hostName)
        .setWifiConfig(
            WifiConfig.newBuilder()
                .setSsid(wifi.getSsid())
                .setPsk(wifi.getPsk())
                .setScanSsid(wifi.getScanSsid()))
        .build();
  }

  private static CandidateHostWifi candidate(DeviceWifi wifi, int usedOnOtherHostsCount) {
    return CandidateHostWifi.newBuilder()
        .setWifi(wifi)
        .setUsedOnOtherHostsCount(usedOnOtherHostsCount)
        .build();
  }

  private static HostWifiGroup group(DeviceWifi currentWifi, String... hostNames) {
    return HostWifiGroup.newBuilder()
        .setCurrentWifi(currentWifi)
        .addAllHostNames(Arrays.asList(hostNames))
        .build();
  }

  private static GetLabInfoResponse labViewResponse(String... hostNames) {
    LabView.Builder view = LabView.newBuilder();
    for (String host : hostNames) {
      view.addLabData(
          LabData.newBuilder()
              .setLabInfo(
                  LabInfo.newBuilder().setLabLocator(LabLocator.newBuilder().setHostName(host))));
    }
    return GetLabInfoResponse.newBuilder()
        .setLabQueryResult(LabQueryResult.newBuilder().setLabView(view))
        .build();
  }
}
