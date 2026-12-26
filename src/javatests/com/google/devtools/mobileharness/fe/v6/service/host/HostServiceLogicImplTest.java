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

package com.google.devtools.mobileharness.fe.v6.service.host;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.ListeningScheduledExecutorService;
import com.google.common.util.concurrent.testing.TestingExecutors;
import com.google.devtools.mobileharness.fe.v6.service.device.provider.DeviceOpsStubProvider;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.host.builder.RemoteControlUrlBuilder;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.BatchPreflightLabServerReleaseActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.BatchReleaseLabServersActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.DeviceSummaryCustomizer;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.PreflightLabServerLifecycleActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.PreflightLabServerReleaseActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.ReleaseLabServerActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.RestartLabServerActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.StartLabServerActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.StopLabServerActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.TroubleshootScriptHandler;
import com.google.devtools.mobileharness.fe.v6.service.host.handlers.UpdatePassThroughFlagsActionHelper;
import com.google.devtools.mobileharness.fe.v6.service.host.provider.HostAuxiliaryInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.host.provider.HostLatestVersionProvider;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.BatchPreflightLabServerReleaseRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.BatchPreflightLabServerReleaseResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.BatchReleaseLabServersRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.BatchReleaseLabServersResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.CommandResult;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DecommissionHostRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DecommissionHostResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.GetHostDebugInfoRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.GetHostDebugInfoResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.GetHostHeaderInfoRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.HostHeaderInfo;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.PreflightLabServerReleaseRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.PreflightLabServerReleaseResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.RunTroubleshootScriptRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.RunTroubleshootScriptRequest.TroubleshootScript;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.RunTroubleshootScriptResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.UpdatePassThroughFlagsRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.UpdatePassThroughFlagsResponse;
import com.google.devtools.mobileharness.fe.v6.service.shared.SubDeviceInfoListFactory;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.shared.remotecontrol.RemoteControlEligibilityChecker;
import com.google.devtools.mobileharness.fe.v6.service.util.Environment;
import com.google.devtools.mobileharness.fe.v6.service.util.FeatureManager;
import com.google.devtools.mobileharness.fe.v6.service.util.FeatureManagerFactory;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseFactory;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.infra.lab.rpc.stub.DeviceOpsStub;
import com.google.devtools.mobileharness.infra.master.rpc.proto.LabSyncServiceProto.RemoveMissingHostResponse;
import com.google.devtools.mobileharness.infra.master.rpc.stub.LabSyncStub;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import com.google.protobuf.util.Timestamps;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ;
import io.grpc.Status;
import java.time.InstantSource;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.function.ThrowingRunnable;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class HostServiceLogicImplTest {

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Bind @Mock private LabInfoProvider labInfoProvider;
  @Bind @Mock private HostAuxiliaryInfoProvider hostAuxiliaryInfoProvider;
  @Bind @Mock private HostLatestVersionProvider hostLatestVersionProvider;
  @Bind @Mock private SubDeviceInfoListFactory subDeviceInfoListFactory;
  @Bind @Mock private RemoteControlEligibilityChecker remoteControlEligibilityChecker;
  @Bind @Mock private RemoteControlUrlBuilder remoteControlUrlBuilder;

  @Bind
  private final ListeningScheduledExecutorService scheduledExecutor =
      TestingExecutors.noOpScheduledExecutor();

  @Bind private final ListeningExecutorService executor = newDirectExecutorService();
  @Bind @Mock private UniverseFactory universeFactory;
  @Bind @Mock private InstantSource instantSource;
  @Bind @Mock private FeatureManagerFactory featureManagerFactory;
  @Bind @Mock private Environment environment;
  @Bind @Mock private LabSyncStub labSyncStub;

  @Bind @Mock
  private PreflightLabServerLifecycleActionHelper preflightLabServerLifecycleActionHelper;

  @Bind @Mock private PreflightLabServerReleaseActionHelper preflightLabServerReleaseActionHelper;

  @Bind @Mock
  private BatchPreflightLabServerReleaseActionHelper batchPreflightLabServerReleaseActionHelper;

  @Bind @Mock private ReleaseLabServerActionHelper releaseLabServerActionHelper;
  @Bind @Mock private BatchReleaseLabServersActionHelper batchReleaseLabServersActionHelper;
  @Bind @Mock private RestartLabServerActionHelper restartLabServerActionHelper;
  @Bind @Mock private StartLabServerActionHelper startLabServerActionHelper;
  @Bind @Mock private StopLabServerActionHelper stopLabServerActionHelper;
  @Bind @Mock private UpdatePassThroughFlagsActionHelper updatePassThroughFlagsActionHelper;
  @Bind @Mock private TroubleshootScriptHandler troubleshootScriptHandler;
  @Bind @Mock private DeviceOpsStubProvider deviceOpsStubProvider;
  @Bind @Mock private DeviceSummaryCustomizer deviceSummaryCustomizer;
  @Mock private DeviceOpsStub deviceOpsStub;
  @Mock private FeatureManager featureManager;

  private HostServiceLogicImpl hostServiceLogicImpl;

  @Before
  public void setUp() {
    when(universeFactory.create(anyString())).thenReturn(new UniverseScope.SelfUniverse());
    when(featureManagerFactory.create(any())).thenReturn(featureManager);
    when(labInfoProvider.getLabInfoAsync(any(), any()))
        .thenReturn(immediateFuture(GetLabInfoResponse.getDefaultInstance()));
    when(hostAuxiliaryInfoProvider.getHostReleaseInfo(anyString(), any()))
        .thenReturn(immediateFuture(Optional.empty()));
    when(deviceOpsStubProvider.createStub(anyString(), any())).thenReturn(deviceOpsStub);
    when(environment.isAts()).thenReturn(false);
    hostServiceLogicImpl =
        Guice.createInjector(BoundFieldModule.of(this)).getInstance(HostServiceLogicImpl.class);
  }

  @Test
  public void getHostHeaderInfo_success() throws Exception {
    GetHostHeaderInfoRequest request =
        GetHostHeaderInfoRequest.newBuilder().setHostName("host").build();

    HostHeaderInfo response = hostServiceLogicImpl.getHostHeaderInfo(request).get();

    assertThat(response.getHostName()).isEqualTo("host");
    assertThat(response.getActions().hasConfiguration()).isTrue();
    assertThat(response.getActions().hasDebug()).isTrue();
    assertThat(response.getActions().hasDecommission()).isTrue();
  }

  @Test
  public void getHostHeaderInfo_invalidUniverse_fails() throws Exception {
    GetHostHeaderInfoRequest request =
        GetHostHeaderInfoRequest.newBuilder().setHostName("host").setUniverse("invalid").build();

    when(universeFactory.create("invalid")).thenThrow(new IllegalArgumentException("invalid"));

    ExecutionException e =
        assertThrows(
            ExecutionException.class, () -> hostServiceLogicImpl.getHostHeaderInfo(request).get());
    assertThat(e).hasCauseThat().isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  public void preflightLabServerRelease_success() throws Exception {
    PreflightLabServerReleaseRequest request =
        PreflightLabServerReleaseRequest.newBuilder().setUniverse("universe").build();
    PreflightLabServerReleaseResponse response =
        PreflightLabServerReleaseResponse.getDefaultInstance();

    when(preflightLabServerReleaseActionHelper.preflightLabServerRelease(any(), any(), any()))
        .thenReturn(immediateFuture(response));

    PreflightLabServerReleaseResponse actualResponse =
        hostServiceLogicImpl.preflightLabServerRelease(request, Optional.of("user")).get();

    assertThat(actualResponse).isEqualTo(response);
  }

  @Test
  public void preflightLabServerRelease_invalidUniverse_fails() throws Exception {
    PreflightLabServerReleaseRequest request =
        PreflightLabServerReleaseRequest.newBuilder().setUniverse("invalid").build();

    when(universeFactory.create("invalid")).thenThrow(new IllegalArgumentException("invalid"));

    ExecutionException e =
        assertThrows(
            ExecutionException.class,
            () ->
                hostServiceLogicImpl.preflightLabServerRelease(request, Optional.of("user")).get());
    assertThat(e).hasCauseThat().isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  public void updatePassThroughFlags_success() throws Exception {
    UpdatePassThroughFlagsRequest request =
        UpdatePassThroughFlagsRequest.newBuilder().setUniverse("universe").build();
    UpdatePassThroughFlagsResponse response = UpdatePassThroughFlagsResponse.getDefaultInstance();

    when(updatePassThroughFlagsActionHelper.updatePassThroughFlags(any(), any()))
        .thenReturn(immediateFuture(response));

    UpdatePassThroughFlagsResponse actualResponse =
        hostServiceLogicImpl.updatePassThroughFlags(request).get();

    assertThat(actualResponse).isEqualTo(response);
  }

  @Test
  public void updatePassThroughFlags_invalidUniverse_fails() throws Exception {
    UpdatePassThroughFlagsRequest request =
        UpdatePassThroughFlagsRequest.newBuilder().setUniverse("invalid").build();

    when(universeFactory.create("invalid")).thenThrow(new IllegalArgumentException("invalid"));

    ExecutionException e =
        assertThrows(
            ExecutionException.class,
            () -> hostServiceLogicImpl.updatePassThroughFlags(request).get());
    assertThat(e).hasCauseThat().isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  public void runTroubleshootScript_delegatesToHandler() throws Exception {
    RunTroubleshootScriptRequest request =
        RunTroubleshootScriptRequest.newBuilder()
            .setUniverse("universe")
            .setHostName("host")
            .setScript(TroubleshootScript.RESET_USB_HUB)
            .build();

    RunTroubleshootScriptResponse expected =
        RunTroubleshootScriptResponse.newBuilder().setExitCode(0).build();
    when(troubleshootScriptHandler.runTroubleshootScript(any(), any()))
        .thenReturn(immediateFuture(expected));

    RunTroubleshootScriptResponse response =
        hostServiceLogicImpl.runTroubleshootScript(request).get();

    assertThat(response.getExitCode()).isEqualTo(0);
  }

  @Test
  public void runTroubleshootScript_invalidUniverse_fails() throws Exception {
    RunTroubleshootScriptRequest request =
        RunTroubleshootScriptRequest.newBuilder().setUniverse("invalid").build();

    when(universeFactory.create("invalid")).thenThrow(new IllegalArgumentException("invalid"));

    ExecutionException e =
        assertThrows(
            ExecutionException.class,
            () -> hostServiceLogicImpl.runTroubleshootScript(request).get());
    assertThat(e).hasCauseThat().isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  public void getHostDebugInfo_success() throws Exception {
    GetHostDebugInfoRequest request =
        GetHostDebugInfoRequest.newBuilder().setHostName("host").setUniverse("universe").build();

    DeviceOpsServ.GetDeviceDebugInfoResponse labResponse =
        DeviceOpsServ.GetDeviceDebugInfoResponse.newBuilder()
            .addDeviceDebugInfo(
                DeviceOpsServ.CommandExecutionResult.newBuilder()
                    .setCommand("lsusb")
                    .setStdout("stdout")
                    .setStderr("stderr")
                    .build())
            .build();

    when(deviceOpsStub.getDeviceDebugInfoAsync(any(), eq(true)))
        .thenReturn(immediateFuture(labResponse));
    when(instantSource.millis()).thenReturn(123456L);

    GetHostDebugInfoResponse actualResponse = hostServiceLogicImpl.getHostDebugInfo(request).get();

    GetHostDebugInfoResponse expectedResponse =
        GetHostDebugInfoResponse.newBuilder()
            .addResults(
                CommandResult.newBuilder()
                    .setCommand("lsusb")
                    .setStdout("stdout")
                    .setStderr("stderr")
                    .build())
            .setTimestamp(Timestamps.fromMillis(123456L))
            .build();

    assertThat(actualResponse).isEqualTo(expectedResponse);
  }

  @Test
  public void getHostDebugInfo_invalidUniverse_fails() throws Exception {
    GetHostDebugInfoRequest request =
        GetHostDebugInfoRequest.newBuilder().setUniverse("invalid").build();

    when(universeFactory.create("invalid")).thenThrow(new IllegalArgumentException("invalid"));

    ExecutionException e =
        assertThrows(
            ExecutionException.class, () -> hostServiceLogicImpl.getHostDebugInfo(request).get());
    assertThat(e).hasCauseThat().isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  public void decommissionHost_success() throws Exception {
    DecommissionHostRequest request =
        DecommissionHostRequest.newBuilder().setHostName("host").setUniverse("universe").build();

    when(labSyncStub.removeMissingHost(any(), eq(true)))
        .thenReturn(immediateFuture(RemoveMissingHostResponse.getDefaultInstance()));

    DecommissionHostResponse actualResponse = hostServiceLogicImpl.decommissionHost(request).get();

    assertThat(actualResponse).isEqualTo(DecommissionHostResponse.getDefaultInstance());
  }

  @Test
  public void decommissionHost_invalidUniverse_fails() throws Exception {
    DecommissionHostRequest request =
        DecommissionHostRequest.newBuilder().setUniverse("invalid").build();

    when(universeFactory.create("invalid")).thenThrow(new IllegalArgumentException("invalid"));

    ExecutionException e =
        assertThrows(
            ExecutionException.class, () -> hostServiceLogicImpl.decommissionHost(request).get());
    assertThat(e).hasCauseThat().isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  public void batchPreflightLabServerRelease_delegatesToHelper() throws Exception {
    BatchPreflightLabServerReleaseRequest request =
        BatchPreflightLabServerReleaseRequest.newBuilder()
            .addHostNames("host-1")
            .setUniverse("google_1p")
            .build();
    BatchPreflightLabServerReleaseResponse expected =
        BatchPreflightLabServerReleaseResponse.newBuilder().setEnabled(true).build();
    when(batchPreflightLabServerReleaseActionHelper.batchPreflightLabServerRelease(
            eq(request), any(), eq(Optional.of("user"))))
        .thenReturn(immediateFuture(expected));

    BatchPreflightLabServerReleaseResponse actual =
        hostServiceLogicImpl.batchPreflightLabServerRelease(request, Optional.of("user")).get();

    assertThat(actual).isEqualTo(expected);
  }

  @Test
  public void batchReleaseLabServers_delegatesToHelper() throws Exception {
    BatchReleaseLabServersRequest request =
        BatchReleaseLabServersRequest.newBuilder()
            .addHostNames("host-1")
            .setVersion("4.395.0")
            .setUniverse("google_1p")
            .build();
    BatchReleaseLabServersResponse expected =
        BatchReleaseLabServersResponse.newBuilder()
            .setTrackingUrl("https://example.com/rollouts/op")
            .build();
    when(batchReleaseLabServersActionHelper.batchReleaseLabServers(
            eq(request), any(), eq(Optional.of("user"))))
        .thenReturn(immediateFuture(expected));

    BatchReleaseLabServersResponse actual =
        hostServiceLogicImpl.batchReleaseLabServers(request, Optional.of("user")).get();

    assertThat(actual).isEqualTo(expected);
  }

  @Test
  public void batchPreflightLabServerRelease_invalidUniverse_returnsInvalidArgument() {
    when(universeFactory.create("invalid")).thenThrow(new IllegalArgumentException("invalid"));

    assertInvalidArgument(() ->
        hostServiceLogicImpl
            .batchPreflightLabServerRelease(
                BatchPreflightLabServerReleaseRequest.newBuilder().setUniverse("invalid").build(),
                Optional.empty())
            .get());
  }

  @Test
  public void batchReleaseLabServers_invalidUniverse_returnsInvalidArgument() {
    when(universeFactory.create("invalid")).thenThrow(new IllegalArgumentException("invalid"));

    assertInvalidArgument(() ->
        hostServiceLogicImpl
            .batchReleaseLabServers(
                BatchReleaseLabServersRequest.newBuilder().setUniverse("invalid").build(),
                Optional.empty())
            .get());
  }

  private static void assertInvalidArgument(ThrowingRunnable runnable) {
    ExecutionException thrown = assertThrows(ExecutionException.class, runnable);
    assertThat(thrown).hasCauseThat().isInstanceOf(FeServiceException.class);
    assertThat(((FeServiceException) thrown.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);
  }
}
