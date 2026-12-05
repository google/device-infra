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
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Supplier;
import com.google.common.base.Suppliers;
import com.google.common.base.Ticker;
import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.ImmutableList;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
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
import java.time.Duration;
import java.util.function.Function;
import java.util.stream.Stream;
import javax.inject.Inject;

/**
 * {@link DeviceOpsStubProvider} for the open-source FE, which talks to lab servers directly over
 * gRPC.
 *
 * <p>The gRPC address of a lab server comes from its lab info: the {@code LAB_SERVER_GRPC} port
 * that the lab server reports when it signs up, or the default lab server gRPC port if it reports
 * none. The address follows the same flags as other clients that connect to lab servers directly
 * (for example, {@code --connect_to_lab_server_using_ip}).
 */
public final class OssDeviceOpsStubProvider implements DeviceOpsStubProvider {

  /** Default value of the lab server flag {@code --grpc_port}. */
  @VisibleForTesting static final int DEFAULT_LAB_SERVER_GRPC_PORT = 9994;

  /** How long the gRPC address of a lab server is reused before its lab info is queried again. */
  private static final Duration GRPC_TARGET_CACHE_TTL = Duration.ofMinutes(1);

  /** Max number of lab servers whose gRPC addresses are cached. */
  private static final int GRPC_TARGET_CACHE_MAX_SIZE = 1000;

  private static final int MIN_PORT = 1;
  private static final int MAX_PORT = 65535;

  private final LabInfoProvider labInfoProvider;
  private final Function<String, DeviceOpsStub> grpcStubCreator;

  /** gRPC targets of lab servers, keyed by lab host name. */
  private final Cache<String, String> grpcTargets;

  @Inject
  OssDeviceOpsStubProvider(LabInfoProvider labInfoProvider) {
    this(labInfoProvider, OssDeviceOpsStubProvider::createGrpcStub, Ticker.systemTicker());
  }

  @VisibleForTesting
  OssDeviceOpsStubProvider(
      LabInfoProvider labInfoProvider,
      Function<String, DeviceOpsStub> grpcStubCreator,
      Ticker ticker) {
    this.labInfoProvider = labInfoProvider;
    this.grpcStubCreator = grpcStubCreator;
    this.grpcTargets =
        CacheBuilder.newBuilder()
            .maximumSize(GRPC_TARGET_CACHE_MAX_SIZE)
            .expireAfterWrite(GRPC_TARGET_CACHE_TTL)
            .ticker(ticker)
            .build();
  }

  /**
   * Returns a stub that looks up the lab server address when it sends its first RPC, so this method
   * doesn't block.
   */
  @Override
  public DeviceOpsStub createStub(String hostName, UniverseScope universe) {
    if (!(universe instanceof UniverseScope.SelfUniverse)) {
      throw new UnsupportedOperationException(
          "DeviceOps only supports the self universe in OSS, got " + universe);
    }
    return new LazyDeviceOpsStub(Suppliers.memoize(() -> getGrpcStub(hostName, universe)));
  }

  private ListenableFuture<DeviceOpsStub> getGrpcStub(String hostName, UniverseScope universe) {
    String cachedTarget = grpcTargets.getIfPresent(hostName);
    if (cachedTarget != null) {
      return immediateFuture(grpcStubCreator.apply(cachedTarget));
    }
    return Futures.transform(
        labInfoProvider.getLabInfoAsync(createGetLabInfoRequest(hostName), universe),
        response -> {
          String target = StubUtils.getLabServerGrpcTarget(getLabLocator(hostName, response));
          grpcTargets.put(hostName, target);
          return grpcStubCreator.apply(target);
        },
        directExecutor());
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
   * {@link DeviceOpsStub} that sends RPCs through a gRPC stub created after the lab server address
   * is looked up.
   *
   * <p>It doesn't override the methods with an impersonation user or {@code useClientRpcAuthority},
   * so they fall back to the plain methods: the open-source FE has no such identities to forward,
   * and the gRPC stub rejects {@code useClientRpcAuthority}.
   *
   * <p>The synchronous methods block until the address is looked up, and throw an unchecked
   * exception if the lookup fails.
   */
  private static final class LazyDeviceOpsStub implements DeviceOpsStub {

    private final Supplier<ListenableFuture<DeviceOpsStub>> grpcStub;

    private LazyDeviceOpsStub(Supplier<ListenableFuture<DeviceOpsStub>> grpcStub) {
      this.grpcStub = grpcStub;
    }

    private DeviceOpsStub getGrpcStubNow() {
      return Futures.getUnchecked(grpcStub.get());
    }

    private <T> ListenableFuture<T> callAsync(Function<DeviceOpsStub, ListenableFuture<T>> call) {
      return Futures.transformAsync(grpcStub.get(), call::apply, directExecutor());
    }

    @Override
    public TakeScreenshotResponse takeScreenshot(TakeScreenshotRequest request)
        throws RpcExceptionWithErrorId {
      return getGrpcStubNow().takeScreenshot(request);
    }

    @Override
    public ListenableFuture<TakeScreenshotResponse> takeScreenshotAsync(
        TakeScreenshotRequest request) {
      return callAsync(stub -> stub.takeScreenshotAsync(request));
    }

    @Override
    public GetDeviceLogResponse getDeviceLog(GetDeviceLogRequest request)
        throws RpcExceptionWithErrorId {
      return getGrpcStubNow().getDeviceLog(request);
    }

    @Override
    public ListenableFuture<GetDeviceLogResponse> getDeviceLogAsync(GetDeviceLogRequest request) {
      return callAsync(stub -> stub.getDeviceLogAsync(request));
    }

    @Override
    public GetDeviceDebugInfoResponse getDeviceDebugInfo(GetDeviceDebugInfoRequest request)
        throws RpcExceptionWithErrorId {
      return getGrpcStubNow().getDeviceDebugInfo(request);
    }

    @Override
    public ListenableFuture<GetDeviceDebugInfoResponse> getDeviceDebugInfoAsync(
        GetDeviceDebugInfoRequest request) {
      return callAsync(stub -> stub.getDeviceDebugInfoAsync(request));
    }

    @Override
    public RunTroubleshootScriptResponse runTroubleshootScript(RunTroubleshootScriptRequest request)
        throws RpcExceptionWithErrorId {
      return getGrpcStubNow().runTroubleshootScript(request);
    }

    @Override
    public ListenableFuture<RunTroubleshootScriptResponse> runTroubleshootScriptAsync(
        RunTroubleshootScriptRequest request) {
      return callAsync(stub -> stub.runTroubleshootScriptAsync(request));
    }

    @Override
    public PrepareDevicesResponse prepareDevices(PrepareDevicesRequest request)
        throws RpcExceptionWithErrorId {
      return getGrpcStubNow().prepareDevices(request);
    }

    @Override
    public ListenableFuture<PrepareDevicesResponse> prepareDevicesAsync(
        PrepareDevicesRequest request) {
      return callAsync(stub -> stub.prepareDevicesAsync(request));
    }

    @Override
    public void close() {
      // The gRPC stub doesn't own its channel, which ChannelManager shuts down when unused.
    }
  }
}
