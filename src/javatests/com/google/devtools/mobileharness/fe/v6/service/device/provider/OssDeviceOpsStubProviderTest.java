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

package com.google.devtools.mobileharness.fe.v6.service.device.provider;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.common.base.Ticker;
import com.google.common.collect.Range;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.SettableFuture;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabLocator;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabPort;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabServerSetting;
import com.google.devtools.mobileharness.api.model.proto.Lab.PortType;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult.LabView;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.infra.lab.rpc.stub.DeviceOpsStub;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceDebugInfoRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceDebugInfoResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.RunTroubleshootScriptRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.RunTroubleshootScriptResponse;
import io.grpc.Context;
import io.grpc.Deadline;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class OssDeviceOpsStubProviderTest {

  private static final String HOST_NAME = "lab-host";
  private static final UniverseScope SELF_UNIVERSE = new UniverseScope.SelfUniverse();
  private static final PrepareDevicesRequest PREPARE_REQUEST =
      PrepareDevicesRequest.newBuilder().addDeviceIds("device_id").build();
  private static final PrepareDevicesResponse PREPARE_RESPONSE =
      PrepareDevicesResponse.getDefaultInstance();

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Mock private LabInfoProvider labInfoProvider;
  @Mock private DeviceOpsStub grpcStub;

  private final List<String> grpcTargets = new ArrayList<>();
  private final FakeTicker ticker = new FakeTicker();
  private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

  private OssDeviceOpsStubProvider provider;

  @Before
  public void setUp() {
    provider =
        new OssDeviceOpsStubProvider(
            labInfoProvider,
            target -> {
              grpcTargets.add(target);
              return grpcStub;
            },
            ticker,
            directExecutor(),
            scheduler);
    when(grpcStub.prepareDevicesAsync(PREPARE_REQUEST))
        .thenReturn(immediateFuture(PREPARE_RESPONSE));
  }

  @After
  public void tearDown() {
    scheduler.shutdownNow();
  }

  @Test
  public void createStub_routedUniverse_throws() {
    UniverseScope routedUniverse = new UniverseScope.RoutedUniverse("ats_id");

    assertThrows(
        UnsupportedOperationException.class, () -> provider.createStub(HOST_NAME, routedUniverse));
  }

  @Test
  public void createStub_doesNotQueryLabInfoBeforeRpc() {
    DeviceOpsStub unused = provider.createStub(HOST_NAME, SELF_UNIVERSE);

    verifyNoInteractions(labInfoProvider);
  }

  @Test
  public void prepareDevicesAsync_usesGrpcPortOfLabLocator() throws Exception {
    mockLabInfo(
        LabInfo.newBuilder()
            .setLabLocator(LabLocator.newBuilder().setHostName(HOST_NAME).addPort(grpcPort(1234)))
            .build());

    PrepareDevicesResponse response =
        provider.createStub(HOST_NAME, SELF_UNIVERSE).prepareDevicesAsync(PREPARE_REQUEST).get();

    assertThat(response).isEqualTo(PREPARE_RESPONSE);
    assertThat(grpcTargets).containsExactly("dns:///lab-host:1234");
  }

  @Test
  public void prepareDevicesAsync_usesGrpcPortOfLabServerSetting() throws Exception {
    mockLabInfo(
        LabInfo.newBuilder()
            .setLabLocator(LabLocator.newBuilder().setHostName(HOST_NAME))
            .setLabServerSetting(LabServerSetting.newBuilder().addPort(grpcPort(5678)))
            .build());

    var unused =
        provider.createStub(HOST_NAME, SELF_UNIVERSE).prepareDevicesAsync(PREPARE_REQUEST).get();

    assertThat(grpcTargets).containsExactly("dns:///lab-host:5678");
  }

  @Test
  public void prepareDevicesAsync_noGrpcPort_usesDefaultPort() throws Exception {
    mockLabInfo(
        LabInfo.newBuilder()
            .setLabLocator(
                LabLocator.newBuilder()
                    .setHostName(HOST_NAME)
                    .addPort(LabPort.newBuilder().setType(PortType.LAB_SERVER_RPC).setNum(9999)))
            .build());

    var unused =
        provider.createStub(HOST_NAME, SELF_UNIVERSE).prepareDevicesAsync(PREPARE_REQUEST).get();

    assertThat(grpcTargets).containsExactly("dns:///lab-host:9994");
  }

  @Test
  public void prepareDevicesAsync_labNotFound_fails() {
    when(labInfoProvider.getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class)))
        .thenReturn(immediateFuture(GetLabInfoResponse.getDefaultInstance()));

    ListenableFuture<PrepareDevicesResponse> response =
        provider.createStub(HOST_NAME, SELF_UNIVERSE).prepareDevicesAsync(PREPARE_REQUEST);

    ExecutionException e = assertThrows(ExecutionException.class, response::get);

    assertThat(e).hasCauseThat().isInstanceOf(IllegalStateException.class);
    assertThat(grpcTargets).isEmpty();
  }

  @Test
  public void prepareDevicesAsync_onlyLabWithOtherCase_fails() {
    mockLabInfo(labInfo("LAB-HOST", 1234));

    ListenableFuture<PrepareDevicesResponse> response =
        provider.createStub(HOST_NAME, SELF_UNIVERSE).prepareDevicesAsync(PREPARE_REQUEST);

    ExecutionException e = assertThrows(ExecutionException.class, response::get);

    assertThat(e).hasCauseThat().isInstanceOf(IllegalStateException.class);
    assertThat(grpcTargets).isEmpty();
  }

  @Test
  public void prepareDevicesAsync_labsWithDifferentCases_usesExactHostName() throws Exception {
    mockLabInfo(labInfo("LAB-HOST", 1111), labInfo(HOST_NAME, 2222), labInfo("Lab-Host", 3333));

    var unused =
        provider.createStub(HOST_NAME, SELF_UNIVERSE).prepareDevicesAsync(PREPARE_REQUEST).get();

    assertThat(grpcTargets).containsExactly("dns:///lab-host:2222");
  }

  @Test
  public void prepareDevicesAsync_invalidGrpcPort_fails() {
    mockLabInfo(labInfo(HOST_NAME, 65536));

    ListenableFuture<PrepareDevicesResponse> response =
        provider.createStub(HOST_NAME, SELF_UNIVERSE).prepareDevicesAsync(PREPARE_REQUEST);

    ExecutionException e = assertThrows(ExecutionException.class, response::get);

    assertThat(e).hasCauseThat().isInstanceOf(IllegalStateException.class);
    assertThat(grpcTargets).isEmpty();
  }

  @Test
  public void prepareDevicesAsync_queriesLabInfoForTheHost() throws Exception {
    mockLabInfo(defaultLabInfo());

    var unused =
        provider.createStub(HOST_NAME, SELF_UNIVERSE).prepareDevicesAsync(PREPARE_REQUEST).get();

    verify(labInfoProvider)
        .getLabInfoAsync(
            argThat(request ->
                request
                    .getLabQuery()
                    .getFilter()
                    .getLabFilter()
                    .getLabMatchCondition(0)
                    .getLabHostNameMatchCondition()
                    .getCondition()
                    .getInclude()
                    .getExpectedList()
                    .contains(HOST_NAME)),
            eq(SELF_UNIVERSE));
  }

  @Test
  public void grpcTarget_cachedUntilTtlExpires() throws Exception {
    mockLabInfo(defaultLabInfo());

    var unused =
        provider.createStub(HOST_NAME, SELF_UNIVERSE).prepareDevicesAsync(PREPARE_REQUEST).get();
    ticker.advance(Duration.ofSeconds(59));
    unused =
        provider.createStub(HOST_NAME, SELF_UNIVERSE).prepareDevicesAsync(PREPARE_REQUEST).get();

    verify(labInfoProvider, times(1))
        .getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class));

    ticker.advance(Duration.ofSeconds(2));
    unused =
        provider.createStub(HOST_NAME, SELF_UNIVERSE).prepareDevicesAsync(PREPARE_REQUEST).get();

    verify(labInfoProvider, times(2))
        .getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class));
    assertThat(grpcTargets).hasSize(3);
  }

  @Test
  public void sameStub_lookupFails_nextRpcLooksUpAgain() throws Exception {
    // The 1st lookup (1st RPC) fails and the 2nd lookup (2nd RPC) succeeds.
    when(labInfoProvider.getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class)))
        .thenReturn(
            immediateFailedFuture(new IllegalStateException("lookup failed")),
            immediateFuture(labInfoResponse(defaultLabInfo())));
    DeviceOpsStub stub = provider.createStub(HOST_NAME, SELF_UNIVERSE);

    ExecutionException e =
        assertThrows(
            ExecutionException.class, () -> stub.prepareDevicesAsync(PREPARE_REQUEST).get());
    PrepareDevicesResponse response = stub.prepareDevicesAsync(PREPARE_REQUEST).get();

    assertThat(e).hasCauseThat().isInstanceOf(IllegalStateException.class);
    assertThat(response).isEqualTo(PREPARE_RESPONSE);
    verify(labInfoProvider, times(2))
        .getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class));
  }

  @Test
  public void sameStub_targetCacheExpires_looksUpAgain() throws Exception {
    mockLabInfo(defaultLabInfo());
    DeviceOpsStub stub = provider.createStub(HOST_NAME, SELF_UNIVERSE);

    var unused = stub.prepareDevicesAsync(PREPARE_REQUEST).get();
    ticker.advance(Duration.ofSeconds(61));
    unused = stub.prepareDevicesAsync(PREPARE_REQUEST).get();

    verify(labInfoProvider, times(2))
        .getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class));
  }

  @Test
  public void getDeviceDebugInfoAsync_useClientRpcAuthority_failsWithoutLookup() {
    GetDeviceDebugInfoRequest request = GetDeviceDebugInfoRequest.getDefaultInstance();

    ListenableFuture<GetDeviceDebugInfoResponse> response =
        provider
            .createStub(HOST_NAME, SELF_UNIVERSE)
            .getDeviceDebugInfoAsync(request, /* useClientRpcAuthority= */ true);

    ExecutionException e = assertThrows(ExecutionException.class, response::get);

    assertThat(e).hasCauseThat().isInstanceOf(UnsupportedOperationException.class);
    verifyNoInteractions(labInfoProvider);
    assertThat(grpcTargets).isEmpty();
  }

  @Test
  public void getDeviceDebugInfoAsync_noClientRpcAuthority_callsPlainMethod() throws Exception {
    mockLabInfo(defaultLabInfo());
    GetDeviceDebugInfoRequest request = GetDeviceDebugInfoRequest.getDefaultInstance();
    GetDeviceDebugInfoResponse expectedResponse = GetDeviceDebugInfoResponse.getDefaultInstance();
    when(grpcStub.getDeviceDebugInfoAsync(request)).thenReturn(immediateFuture(expectedResponse));

    GetDeviceDebugInfoResponse response =
        provider
            .createStub(HOST_NAME, SELF_UNIVERSE)
            .getDeviceDebugInfoAsync(request, /* useClientRpcAuthority= */ false)
            .get();

    assertThat(response).isEqualTo(expectedResponse);
  }

  @Test
  public void prepareDevices_impersonationUser_throwsWithoutLookup() {
    DeviceOpsStub stub = provider.createStub(HOST_NAME, SELF_UNIVERSE);

    assertThrows(
        UnsupportedOperationException.class, () -> stub.prepareDevices(PREPARE_REQUEST, "user"));

    verifyNoInteractions(labInfoProvider);
    assertThat(grpcTargets).isEmpty();
  }

  @Test
  public void prepareDevices_noImpersonationUser_callsPlainMethod() throws Exception {
    mockLabInfo(defaultLabInfo());
    when(grpcStub.prepareDevices(PREPARE_REQUEST)).thenReturn(PREPARE_RESPONSE);

    PrepareDevicesResponse response =
        provider
            .createStub(HOST_NAME, SELF_UNIVERSE)
            .prepareDevices(PREPARE_REQUEST, /* impersonationUser= */ null);

    assertThat(response).isEqualTo(PREPARE_RESPONSE);
  }

  @Test
  public void prepareDevicesAsync_lookupThrows_failsAndCancelsRpcContext() {
    RuntimeException exception = new RuntimeException("lookup failed");
    List<Context> contexts = new ArrayList<>();
    when(labInfoProvider.getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class)))
        .thenAnswer(invocation -> {
          contexts.add(Context.current());
          throw exception;
        });
    DeviceOpsStub stub = provider.createStub(HOST_NAME, SELF_UNIVERSE);

    ListenableFuture<PrepareDevicesResponse> response = stub.prepareDevicesAsync(PREPARE_REQUEST);

    ExecutionException e = assertThrows(ExecutionException.class, response::get);
    assertThat(e).hasCauseThat().isSameInstanceAs(exception);
    assertThat(contexts).hasSize(1);
    assertThat(contexts.get(0).isCancelled()).isTrue();
  }

  @Test
  public void sameStub_stubCreationFails_targetNotCached() throws Exception {
    mockLabInfo(defaultLabInfo());
    IllegalArgumentException exception = new IllegalArgumentException("invalid target");
    AtomicBoolean failNextCreation = new AtomicBoolean(true);
    OssDeviceOpsStubProvider failingProvider =
        new OssDeviceOpsStubProvider(
            labInfoProvider,
            target -> {
              if (failNextCreation.getAndSet(false)) {
                throw exception;
              }
              return grpcStub;
            },
            ticker,
            directExecutor(),
            scheduler);
    DeviceOpsStub stub = failingProvider.createStub(HOST_NAME, SELF_UNIVERSE);

    ListenableFuture<PrepareDevicesResponse> failedResponse =
        stub.prepareDevicesAsync(PREPARE_REQUEST);
    PrepareDevicesResponse response = stub.prepareDevicesAsync(PREPARE_REQUEST).get();

    ExecutionException e = assertThrows(ExecutionException.class, failedResponse::get);
    assertThat(e).hasCauseThat().isSameInstanceAs(exception);
    assertThat(response).isEqualTo(PREPARE_RESPONSE);
    // The target that failed to create a stub isn't cached, so the 2nd RPC looks it up again.
    verify(labInfoProvider, times(2))
        .getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class));
  }

  @Test
  public void prepareDevicesAsync_rpcHasDeadline() throws Exception {
    mockLabInfo(defaultLabInfo());
    List<Deadline> deadlines = new ArrayList<>();
    when(grpcStub.prepareDevicesAsync(PREPARE_REQUEST))
        .thenAnswer(invocation -> {
          deadlines.add(Context.current().getDeadline());
          return immediateFuture(PREPARE_RESPONSE);
        });

    var unused =
        provider.createStub(HOST_NAME, SELF_UNIVERSE).prepareDevicesAsync(PREPARE_REQUEST).get();

    assertThat(deadlines).hasSize(1);
    assertThat(deadlines.get(0).timeRemaining(MILLISECONDS))
        .isIn(Range.openClosed(0L, OssDeviceOpsStubProvider.RPC_DEADLINE.toMillis()));
  }

  @Test
  public void runTroubleshootScriptAsync_rpcHasTroubleshootScriptDeadline() throws Exception {
    mockLabInfo(defaultLabInfo());
    RunTroubleshootScriptRequest request = RunTroubleshootScriptRequest.getDefaultInstance();
    List<Deadline> deadlines = new ArrayList<>();
    when(grpcStub.runTroubleshootScriptAsync(request))
        .thenAnswer(invocation -> {
          deadlines.add(Context.current().getDeadline());
          return immediateFuture(RunTroubleshootScriptResponse.getDefaultInstance());
        });

    var unused =
        provider.createStub(HOST_NAME, SELF_UNIVERSE).runTroubleshootScriptAsync(request).get();

    assertThat(deadlines).hasSize(1);
    assertThat(deadlines.get(0).timeRemaining(MILLISECONDS))
        .isIn(
            Range.openClosed(
                OssDeviceOpsStubProvider.RPC_DEADLINE.toMillis(),
                OssDeviceOpsStubProvider.RUN_TROUBLESHOOT_SCRIPT_DEADLINE.toMillis()));
  }

  @Test
  public void prepareDevices_rpcHasDeadline() throws Exception {
    mockLabInfo(defaultLabInfo());
    List<Deadline> deadlines = new ArrayList<>();
    when(grpcStub.prepareDevices(PREPARE_REQUEST))
        .thenAnswer(invocation -> {
          deadlines.add(Context.current().getDeadline());
          return PREPARE_RESPONSE;
        });

    var unused = provider.createStub(HOST_NAME, SELF_UNIVERSE).prepareDevices(PREPARE_REQUEST);

    assertThat(deadlines).hasSize(1);
    assertThat(deadlines.get(0).timeRemaining(MILLISECONDS))
        .isIn(Range.openClosed(0L, OssDeviceOpsStubProvider.RPC_DEADLINE.toMillis()));
  }

  @Test
  public void prepareDevicesAsync_labInfoCompletesInOtherContext_rpcRunsInCallerContext()
      throws Exception {
    SettableFuture<GetLabInfoResponse> labInfo = SettableFuture.create();
    when(labInfoProvider.getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class)))
        .thenReturn(labInfo);
    Context.Key<String> key = Context.key("caller");
    List<String> values = new ArrayList<>();
    when(grpcStub.prepareDevicesAsync(PREPARE_REQUEST))
        .thenAnswer(invocation -> {
          values.add(key.get());
          return immediateFuture(PREPARE_RESPONSE);
        });

    ListenableFuture<PrepareDevicesResponse> response =
        Context.current()
            .withValue(key, "value")
            .call(() ->
                provider.createStub(HOST_NAME, SELF_UNIVERSE).prepareDevicesAsync(PREPARE_REQUEST));
    // Completes the lookup outside the caller's context, like a gRPC callback thread.
    labInfo.set(labInfoResponse(defaultLabInfo()));

    assertThat(response.get()).isEqualTo(PREPARE_RESPONSE);
    assertThat(values).containsExactly("value");
  }

  @Test
  public void prepareDevicesAsync_resultCancelled_cancelsRpcContext() {
    mockLabInfo(defaultLabInfo());
    List<Context> contexts = new ArrayList<>();
    when(grpcStub.prepareDevicesAsync(PREPARE_REQUEST))
        .thenAnswer(invocation -> {
          contexts.add(Context.current());
          return SettableFuture.create();
        });

    ListenableFuture<PrepareDevicesResponse> response =
        provider.createStub(HOST_NAME, SELF_UNIVERSE).prepareDevicesAsync(PREPARE_REQUEST);
    response.cancel(/* mayInterruptIfRunning= */ false);

    assertThat(contexts).hasSize(1);
    assertThat(contexts.get(0).isCancelled()).isTrue();
  }

  @Test
  public void prepareDevicesAsync_callerCancelled_cancelsRpcContext() throws Exception {
    mockLabInfo(defaultLabInfo());
    List<Context> contexts = new ArrayList<>();
    when(grpcStub.prepareDevicesAsync(PREPARE_REQUEST))
        .thenAnswer(invocation -> {
          contexts.add(Context.current());
          return SettableFuture.create();
        });
    Context.CancellableContext caller = Context.current().withCancellation();

    var unused =
        caller.call(() ->
            provider.createStub(HOST_NAME, SELF_UNIVERSE).prepareDevicesAsync(PREPARE_REQUEST));
    caller.cancel(/* cause= */ null);

    assertThat(contexts).hasSize(1);
    assertThat(contexts.get(0).isCancelled()).isTrue();
  }

  @Test
  public void sameStub_cachedTargetStubCreationFails_returnsFailedFuture() throws Exception {
    mockLabInfo(defaultLabInfo());
    IllegalArgumentException exception = new IllegalArgumentException("invalid target");
    AtomicInteger creations = new AtomicInteger();
    OssDeviceOpsStubProvider failingProvider =
        new OssDeviceOpsStubProvider(
            labInfoProvider,
            target -> {
              // The 1st creation (1st RPC, after the lookup) succeeds and caches the target; the
              // 2nd one (2nd RPC, from the cached target) fails.
              if (creations.incrementAndGet() == 2) {
                throw exception;
              }
              return grpcStub;
            },
            ticker,
            directExecutor(),
            scheduler);
    DeviceOpsStub stub = failingProvider.createStub(HOST_NAME, SELF_UNIVERSE);

    var unused = stub.prepareDevicesAsync(PREPARE_REQUEST).get();
    ListenableFuture<PrepareDevicesResponse> response = stub.prepareDevicesAsync(PREPARE_REQUEST);

    ExecutionException e = assertThrows(ExecutionException.class, response::get);
    assertThat(e).hasCauseThat().isSameInstanceAs(exception);
    verify(labInfoProvider, times(1))
        .getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class));
  }

  private void mockLabInfo(LabInfo... labInfos) {
    when(labInfoProvider.getLabInfoAsync(any(GetLabInfoRequest.class), any(UniverseScope.class)))
        .thenReturn(immediateFuture(labInfoResponse(labInfos)));
  }

  private static GetLabInfoResponse labInfoResponse(LabInfo... labInfos) {
    LabView.Builder labView = LabView.newBuilder();
    for (LabInfo labInfo : labInfos) {
      labView.addLabData(LabData.newBuilder().setLabInfo(labInfo));
    }
    return GetLabInfoResponse.newBuilder()
        .setLabQueryResult(LabQueryResult.newBuilder().setLabView(labView))
        .build();
  }

  private static LabInfo labInfo(String hostName, int grpcPort) {
    return LabInfo.newBuilder()
        .setLabLocator(LabLocator.newBuilder().setHostName(hostName).addPort(grpcPort(grpcPort)))
        .build();
  }

  private static LabInfo defaultLabInfo() {
    return labInfo(HOST_NAME, 1234);
  }

  private static LabPort grpcPort(int num) {
    return LabPort.newBuilder().setType(PortType.LAB_SERVER_GRPC).setNum(num).build();
  }

  private static final class FakeTicker extends Ticker {
    private long nanos;

    @Override
    public long read() {
      return nanos;
    }

    void advance(Duration duration) {
      nanos += duration.toNanos();
    }
  }
}
