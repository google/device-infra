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

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;
import static java.util.concurrent.TimeUnit.MILLISECONDS;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Supplier;
import com.google.common.base.Ticker;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.AsyncFunction;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.ListeningScheduledExecutorService;
import com.google.common.util.concurrent.UncheckedExecutionException;
import com.google.common.util.concurrent.UncheckedTimeoutException;
import com.google.common.util.concurrent.Uninterruptibles;
import com.google.devtools.common.metrics.stability.rpc.RpcExceptionWithErrorId;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabLocator;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabPort;
import com.google.devtools.mobileharness.api.model.proto.Lab.PortType;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.LabFilter;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.LabFilter.LabMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.LabFilter.LabMatchCondition.LabHostNameMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.FilterProto.StringMatchCondition;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQuery;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.infra.client.api.util.stub.StubUtils;
import com.google.devtools.mobileharness.infra.lab.rpc.stub.DeviceOpsStub;
import com.google.devtools.mobileharness.infra.lab.rpc.stub.grpc.DeviceOpsGrpcStub;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.devtools.mobileharness.shared.util.comm.stub.ChannelManager;
import com.google.devtools.mobileharness.shared.util.comm.stub.ManagedChannelSupplier;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceDebugInfoRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceDebugInfoResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceLogRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.GetDeviceLogResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.RunTroubleshootScriptRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.RunTroubleshootScriptResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.TakeScreenshotRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.TakeScreenshotResponse;
import io.grpc.Context;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeoutException;
import java.util.function.Function;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import javax.inject.Inject;

/**
 * {@link DeviceOpsStubProvider} for the open-source FE, which talks to lab servers directly over
 * gRPC.
 *
 * <p>The gRPC address of a lab server comes from its lab info: the {@code LAB_SERVER_GRPC} port
 * that the lab server reports when it signs up, or the default lab server gRPC port if it reports
 * none. The address follows the same flags as other clients that connect to lab servers directly
 * (for example, {@code --connect_to_lab_server_using_ip}).
 *
 * <p>Each RPC gets the same deadline as in google3, and runs in the gRPC {@link Context} of the
 * caller, so it also stops when the caller's RPC is cancelled or its deadline passes. The lab info
 * lookup runs in the same context.
 */
public final class OssDeviceOpsStubProvider implements DeviceOpsStubProvider {

  /** Default value of the lab server flag {@code --grpc_port}. */
  @VisibleForTesting static final int DEFAULT_LAB_SERVER_GRPC_PORT = 9994;

  /** Deadline of DeviceOpsService RPCs, the same as in device_ops_serv.proto in google3. */
  @VisibleForTesting static final Duration RPC_DEADLINE = Duration.ofSeconds(60);

  /**
   * Deadline of RunTroubleshootScript, the same as in device_ops_serv.proto in google3. The lab
   * server runs a troubleshoot script for up to 3 minutes.
   */
  @VisibleForTesting static final Duration RUN_TROUBLESHOOT_SCRIPT_DEADLINE = Duration.ofMinutes(3);

  /** How long the gRPC address of a lab server is reused before its lab info is queried again. */
  private static final Duration GRPC_TARGET_CACHE_TTL = Duration.ofMinutes(1);

  /** Max number of lab servers whose gRPC addresses are cached. */
  private static final int GRPC_TARGET_CACHE_MAX_SIZE = 1000;

  private static final int MIN_PORT = 1;
  private static final int MAX_PORT = 65535;

  private final LabInfoProvider labInfoProvider;
  private final Function<String, DeviceOpsStub> grpcStubCreator;

  /** Runs the code after the lab info lookup, which mustn't run on gRPC I/O threads. */
  private final Executor executor;

  /** Schedules RPC deadlines. */
  private final ScheduledExecutorService scheduler;

  /** gRPC targets of lab servers, keyed by lab host name. */
  private final Cache<String, String> grpcTargets;

  @Inject
  OssDeviceOpsStubProvider(
      LabInfoProvider labInfoProvider,
      ListeningExecutorService executor,
      ListeningScheduledExecutorService scheduler) {
    this(
        labInfoProvider,
        OssDeviceOpsStubProvider::createGrpcStub,
        Ticker.systemTicker(),
        executor,
        scheduler);
  }

  @VisibleForTesting
  OssDeviceOpsStubProvider(
      LabInfoProvider labInfoProvider,
      Function<String, DeviceOpsStub> grpcStubCreator,
      Ticker ticker,
      Executor executor,
      ScheduledExecutorService scheduler) {
    this.labInfoProvider = labInfoProvider;
    this.grpcStubCreator = grpcStubCreator;
    this.executor = executor;
    this.scheduler = scheduler;
    this.grpcTargets =
        CacheBuilder.newBuilder()
            .maximumSize(GRPC_TARGET_CACHE_MAX_SIZE)
            .expireAfterWrite(GRPC_TARGET_CACHE_TTL)
            .ticker(ticker)
            .build();
  }

  /**
   * Returns a stub that looks up the lab server address (from the cache if possible) for each RPC
   * it sends, so this method doesn't block.
   */
  @Override
  public DeviceOpsStub createStub(String hostName, UniverseScope universe) {
    if (!(universe instanceof UniverseScope.SelfUniverse)) {
      throw new UnsupportedOperationException(
          "DeviceOps only supports the self universe in OSS, got " + universe);
    }
    return new LazyDeviceOpsStub(() -> getGrpcStub(hostName, universe), executor, scheduler);
  }

  /**
   * Returns the gRPC stub of the lab server, looking up its address if it isn't cached. Never
   * throws: failures are returned as a failed future.
   */
  private ListenableFuture<DeviceOpsStub> getGrpcStub(String hostName, UniverseScope universe) {
    try {
      String cachedTarget = grpcTargets.getIfPresent(hostName);
      if (cachedTarget != null) {
        return immediateFuture(grpcStubCreator.apply(cachedTarget));
      }
      return Futures.transform(
          labInfoProvider.getLabInfoAsync(createGetLabInfoRequest(hostName), universe),
          response -> {
            String target = StubUtils.getLabServerGrpcTarget(getLabLocator(hostName, response));
            // Caches the target only after a stub is created for it, so an invalid target is
            // looked up again by the next RPC instead of failing RPCs until it expires.
            DeviceOpsStub stub = grpcStubCreator.apply(target);
            grpcTargets.put(hostName, target);
            return stub;
          },
          executor);
    } catch (RuntimeException e) {
      return immediateFailedFuture(e);
    }
  }

  /**
   * Returns the locator of the lab server in the response, with a {@code LAB_SERVER_GRPC} port.
   *
   * <p>Only a lab whose host name is exactly {@code hostName} is used, because the lab info query
   * matches host names case-insensitively.
   *
   * @throws IllegalStateException if the response has no or more than one lab with the host name,
   *     or the lab reports an invalid gRPC port
   */
  @VisibleForTesting
  static LabLocator getLabLocator(String hostName, GetLabInfoResponse response) {
    ImmutableList<LabData> labs =
        response.getLabQueryResult().getLabView().getLabDataList().stream()
            .filter(lab -> lab.getLabInfo().getLabLocator().getHostName().equals(hostName))
            .collect(toImmutableList());
    if (labs.isEmpty()) {
      throw new IllegalStateException("Lab server " + hostName + " is not found");
    }
    if (labs.size() > 1) {
      throw new IllegalStateException(
          "Found " + labs.size() + " lab servers with host name " + hostName);
    }
    LabData labData = labs.get(0);
    LabLocator labLocator = labData.getLabInfo().getLabLocator();
    // Other clients that connect to lab servers directly take the port from the lab locator (see
    // StubUtils), so a port there wins. The lab server setting is checked if the locator has none.
    int grpcPort =
        Stream.concat(
                labLocator.getPortList().stream(),
                labData.getLabInfo().getLabServerSetting().getPortList().stream())
            .filter(port -> port.getType() == PortType.LAB_SERVER_GRPC)
            .map(LabPort::getNum)
            .findFirst()
            .orElse(DEFAULT_LAB_SERVER_GRPC_PORT);
    if (grpcPort < MIN_PORT || grpcPort > MAX_PORT) {
      throw new IllegalStateException(
          "Lab server " + hostName + " reports an invalid gRPC port " + grpcPort);
    }
    return labLocator.toBuilder()
        .clearPort()
        .addPort(LabPort.newBuilder().setType(PortType.LAB_SERVER_GRPC).setNum(grpcPort))
        .build();
  }

  private static GetLabInfoRequest createGetLabInfoRequest(String hostName) {
    return GetLabInfoRequest.newBuilder()
        .setLabQuery(
            LabQuery.newBuilder()
                .setFilter(
                    LabQuery.Filter.newBuilder()
                        .setLabFilter(
                            LabFilter.newBuilder()
                                .addLabMatchCondition(
                                    LabMatchCondition.newBuilder()
                                        .setLabHostNameMatchCondition(
                                            LabHostNameMatchCondition.newBuilder()
                                                .setCondition(
                                                    StringMatchCondition.newBuilder()
                                                        .setInclude(
                                                            StringMatchCondition.Include
                                                                .newBuilder()
                                                                .addExpected(hostName))))))))
        .build();
  }

  private static DeviceOpsStub createGrpcStub(String target) {
    return ChannelManager.getInstance()
        .createStub(
            target,
            () -> ManagedChannelSupplier.getInstance().apply(target),
            DeviceOpsGrpcStub::new);
  }

  /**
   * {@link DeviceOpsStub} that sends each RPC through a gRPC stub created after the lab server
   * address is looked up for the RPC. A failed lookup only fails its own RPC.
   *
   * <p>Methods with an impersonation user or {@code useClientRpcAuthority} reject them before
   * looking up the address, because the open-source FE has no such identities to forward (the gRPC
   * stub rejects {@code useClientRpcAuthority} too). Without them, they call the plain methods.
   *
   * <p>Each method creates a child of the caller's gRPC {@link Context} with the RPC deadline, and
   * looks up the address and sends the RPC in it. The synchronous methods wait for the address for
   * at most the RPC deadline, and throw an unchecked exception if the lookup fails or times out.
   */
  private static final class LazyDeviceOpsStub implements DeviceOpsStub {

    private final Supplier<ListenableFuture<DeviceOpsStub>> grpcStub;
    private final Executor executor;
    private final ScheduledExecutorService scheduler;

    private LazyDeviceOpsStub(
        Supplier<ListenableFuture<DeviceOpsStub>> grpcStub,
        Executor executor,
        ScheduledExecutorService scheduler) {
      this.grpcStub = grpcStub;
      this.executor = executor;
      this.scheduler = scheduler;
    }

    private Context.CancellableContext createContext(Duration deadline) {
      return Context.current().withDeadlineAfter(deadline.toMillis(), MILLISECONDS, scheduler);
    }

    private <T> T callSync(SyncCall<T> call, Duration deadline) throws RpcExceptionWithErrorId {
      Context.CancellableContext context = createContext(deadline);
      Context previous = context.attach();
      try {
        return call.call(getGrpcStubNow(deadline));
      } finally {
        context.detach(previous);
        context.cancel(null);
      }
    }

    private DeviceOpsStub getGrpcStubNow(Duration timeout) {
      try {
        return Uninterruptibles.getUninterruptibly(grpcStub.get(), timeout);
      } catch (ExecutionException e) {
        throw new UncheckedExecutionException(e.getCause());
      } catch (TimeoutException e) {
        throw new UncheckedTimeoutException("Timed out looking up the lab server address", e);
      }
    }

    private <T> ListenableFuture<T> callAsync(
        AsyncFunction<DeviceOpsStub, T> call, Duration deadline) {
      Context.CancellableContext context = createContext(deadline);
      Context previous = context.attach();
      ListenableFuture<T> result;
      try {
        result =
            Futures.transformAsync(grpcStub.get(), call, context.fixedContextExecutor(executor));
      } catch (RuntimeException e) {
        // Defensive: getGrpcStub() returns failures as a failed future, but an async method must
        // never throw.
        context.cancel(e);
        return immediateFailedFuture(e);
      } finally {
        context.detach(previous);
      }
      // Cancels the RPC if the caller cancels the result, and releases the deadline timer.
      result.addListener(() -> context.cancel(null), directExecutor());
      return result;
    }

    private static void checkNoImpersonationUser(@Nullable String impersonationUser) {
      if (impersonationUser != null) {
        throw new UnsupportedOperationException(
            "Impersonation users are not supported by DeviceOps in OSS");
      }
    }

    private static <T> ListenableFuture<T> clientRpcAuthorityNotSupported() {
      return immediateFailedFuture(
          new UnsupportedOperationException(
              "useClientRpcAuthority is not supported by DeviceOps in OSS"));
    }

    @Override
    public TakeScreenshotResponse takeScreenshot(TakeScreenshotRequest request)
        throws RpcExceptionWithErrorId {
      return callSync(stub -> stub.takeScreenshot(request), RPC_DEADLINE);
    }

    @Override
    public TakeScreenshotResponse takeScreenshot(
        TakeScreenshotRequest request, @Nullable String impersonationUser)
        throws RpcExceptionWithErrorId {
      checkNoImpersonationUser(impersonationUser);
      return takeScreenshot(request);
    }

    @Override
    public ListenableFuture<TakeScreenshotResponse> takeScreenshotAsync(
        TakeScreenshotRequest request) {
      return callAsync(stub -> stub.takeScreenshotAsync(request), RPC_DEADLINE);
    }

    @Override
    public ListenableFuture<TakeScreenshotResponse> takeScreenshotAsync(
        TakeScreenshotRequest request, boolean useClientRpcAuthority) {
      return useClientRpcAuthority
          ? clientRpcAuthorityNotSupported()
          : takeScreenshotAsync(request);
    }

    @Override
    public GetDeviceLogResponse getDeviceLog(GetDeviceLogRequest request)
        throws RpcExceptionWithErrorId {
      return callSync(stub -> stub.getDeviceLog(request), RPC_DEADLINE);
    }

    @Override
    public GetDeviceLogResponse getDeviceLog(
        GetDeviceLogRequest request, @Nullable String impersonationUser)
        throws RpcExceptionWithErrorId {
      checkNoImpersonationUser(impersonationUser);
      return getDeviceLog(request);
    }

    @Override
    public ListenableFuture<GetDeviceLogResponse> getDeviceLogAsync(GetDeviceLogRequest request) {
      return callAsync(stub -> stub.getDeviceLogAsync(request), RPC_DEADLINE);
    }

    @Override
    public ListenableFuture<GetDeviceLogResponse> getDeviceLogAsync(
        GetDeviceLogRequest request, boolean useClientRpcAuthority) {
      return useClientRpcAuthority ? clientRpcAuthorityNotSupported() : getDeviceLogAsync(request);
    }

    @Override
    public GetDeviceDebugInfoResponse getDeviceDebugInfo(GetDeviceDebugInfoRequest request)
        throws RpcExceptionWithErrorId {
      return callSync(stub -> stub.getDeviceDebugInfo(request), RPC_DEADLINE);
    }

    @Override
    public GetDeviceDebugInfoResponse getDeviceDebugInfo(
        GetDeviceDebugInfoRequest request, @Nullable String impersonationUser)
        throws RpcExceptionWithErrorId {
      checkNoImpersonationUser(impersonationUser);
      return getDeviceDebugInfo(request);
    }

    @Override
    public ListenableFuture<GetDeviceDebugInfoResponse> getDeviceDebugInfoAsync(
        GetDeviceDebugInfoRequest request) {
      return callAsync(stub -> stub.getDeviceDebugInfoAsync(request), RPC_DEADLINE);
    }

    @Override
    public ListenableFuture<GetDeviceDebugInfoResponse> getDeviceDebugInfoAsync(
        GetDeviceDebugInfoRequest request, boolean useClientRpcAuthority) {
      return useClientRpcAuthority
          ? clientRpcAuthorityNotSupported()
          : getDeviceDebugInfoAsync(request);
    }

    @Override
    public RunTroubleshootScriptResponse runTroubleshootScript(RunTroubleshootScriptRequest request)
        throws RpcExceptionWithErrorId {
      return callSync(
          stub -> stub.runTroubleshootScript(request), RUN_TROUBLESHOOT_SCRIPT_DEADLINE);
    }

    @Override
    public RunTroubleshootScriptResponse runTroubleshootScript(
        RunTroubleshootScriptRequest request, @Nullable String impersonationUser)
        throws RpcExceptionWithErrorId {
      checkNoImpersonationUser(impersonationUser);
      return runTroubleshootScript(request);
    }

    @Override
    public ListenableFuture<RunTroubleshootScriptResponse> runTroubleshootScriptAsync(
        RunTroubleshootScriptRequest request) {
      return callAsync(
          stub -> stub.runTroubleshootScriptAsync(request), RUN_TROUBLESHOOT_SCRIPT_DEADLINE);
    }

    @Override
    public PrepareDevicesResponse prepareDevices(PrepareDevicesRequest request)
        throws RpcExceptionWithErrorId {
      return callSync(stub -> stub.prepareDevices(request), RPC_DEADLINE);
    }

    @Override
    public PrepareDevicesResponse prepareDevices(
        PrepareDevicesRequest request, @Nullable String impersonationUser)
        throws RpcExceptionWithErrorId {
      checkNoImpersonationUser(impersonationUser);
      return prepareDevices(request);
    }

    @Override
    public ListenableFuture<PrepareDevicesResponse> prepareDevicesAsync(
        PrepareDevicesRequest request) {
      return callAsync(stub -> stub.prepareDevicesAsync(request), RPC_DEADLINE);
    }

    @Override
    public ListenableFuture<PrepareDevicesResponse> prepareDevicesAsync(
        PrepareDevicesRequest request, boolean useClientRpcAuthority) {
      return useClientRpcAuthority
          ? clientRpcAuthorityNotSupported()
          : prepareDevicesAsync(request);
    }

    @Override
    public void close() {
      // The gRPC stub doesn't own its channel, which ChannelManager shuts down when unused.
    }

    /** A synchronous RPC of {@link DeviceOpsStub}. */
    @FunctionalInterface
    private interface SyncCall<T> {
      T call(DeviceOpsStub stub) throws RpcExceptionWithErrorId;
    }
  }
}
