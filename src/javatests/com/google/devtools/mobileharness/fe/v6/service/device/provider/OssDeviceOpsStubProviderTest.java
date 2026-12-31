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
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.testing.TestingExecutors;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabLocator;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabPort;
import com.google.devtools.mobileharness.api.model.proto.Lab.LabServerSetting;
import com.google.devtools.mobileharness.api.model.proto.Lab.PortType;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabData;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabInfo;
import com.google.devtools.mobileharness.api.query.proto.LabQueryProto.LabQueryResult;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.shared.providers.LabInfoProvider;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.infra.lab.rpc.stub.DeviceOpsStub;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoRequest;
import com.google.devtools.mobileharness.shared.labinfo.proto.LabInfoServiceProto.GetLabInfoResponse;
import com.google.devtools.mobileharness.shared.util.comm.stub.ChannelFactory;
import com.google.devtools.mobileharness.shared.util.comm.stub.ChannelManager;
import com.google.devtools.mobileharness.shared.util.flags.core.SetFlags;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.DevicePrepareResult;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesResponse;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServiceGrpc.DeviceOpsServiceImplBase;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.netty.NettyServerBuilder;
import io.grpc.stub.StreamObserver;
import io.grpc.testing.GrpcCleanupRule;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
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
public final class OssDeviceOpsStubProviderTest {

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  @Rule public final SetFlags setFlags = new SetFlags();
  @Rule public final GrpcCleanupRule grpcCleanup = new GrpcCleanupRule();

  @Mock private LabInfoProvider labInfoProvider;

  private final List<String> requestedTargets = new ArrayList<>();
  private ChannelManager channelManager;
  private OssDeviceOpsStubProvider provider;

  @Before
  public void setUp() {
    channelManager =
        new ChannelManager(
            Duration.ofHours(1),
            TestingExecutors.noOpScheduledExecutor(),
            TestingExecutors.noOpScheduledExecutor());
    provider =
        new OssDeviceOpsStubProvider(
            labInfoProvider,
            newDirectExecutorService(),
            channelManager,
            target -> {
              requestedTargets.add(target);
              return grpcCleanup.register(InProcessChannelBuilder.forName(target).build());
            });
  }

  @Test
  public void createStub_syncByHostName_throwsUnsupportedOperation() {
    assertThrows(
        UnsupportedOperationException.class,
        () -> provider.createStub("lab-host", UniverseScope.SELF));
  }

  @Test
  public void createStub_byLabLocator_usesHostnameTargetByDefault() {
    LabLocator labLocator =
        LabLocator.newBuilder()
            .setHostName("lab-host")
            .setIp("10.0.0.5")
            .addPort(LabPort.newBuilder().setType(PortType.LAB_SERVER_GRPC).setNum(9994))
            .build();

    DeviceOpsStub stub = provider.createStub(labLocator, UniverseScope.SELF);

    assertThat(stub).isNotNull();
    assertThat(requestedTargets).containsExactly("dns:///lab-host:9994");
  }

  @Test
  public void createStub_byLabLocator_connectUsingMasterDetectedIp() {
    setFlags.set("connect_to_lab_server_using_ip", "true");
    setFlags.set("connect_to_lab_server_using_master_detected_ip", "true");
    LabLocator labLocator =
        LabLocator.newBuilder()
            .setHostName("lab-host")
            .setIp("10.0.0.5")
            .setMasterDetectedIp("192.168.1.20")
            .addPort(LabPort.newBuilder().setType(PortType.LAB_SERVER_GRPC).setNum(9994))
            .build();

    DeviceOpsStub stub = provider.createStub(labLocator, UniverseScope.SELF);

    assertThat(stub).isNotNull();
    assertThat(requestedTargets).containsExactly("192.168.1.20:9994");
  }

  @Test
  public void createStub_missingGrpcPort_throwsFailedPrecondition() {
    LabLocator labLocator = LabLocator.newBuilder().setHostName("lab-host").build();

    FeServiceException thrown =
        assertThrows(
            FeServiceException.class, () -> provider.createStub(labLocator, UniverseScope.SELF));
    assertThat(thrown.getCode()).isEqualTo(Status.Code.FAILED_PRECONDITION);
    assertThat(thrown).hasMessageThat().contains("lab-host");
  }

  @Test
  public void createStub_routedUniverse_throwsUnsupportedOperation() {
    LabLocator labLocator =
        LabLocator.newBuilder()
            .setHostName("lab-host")
            .addPort(LabPort.newBuilder().setType(PortType.LAB_SERVER_GRPC).setNum(9994))
            .build();
    UniverseScope routedUniverse = new UniverseScope.RoutedUniverse("other");

    assertThrows(
        UnsupportedOperationException.class, () -> provider.createStub(labLocator, routedUniverse));
  }

  @Test
  public void createStubAsync_resolvesHostAndCallsPrepareDevices() throws Exception {
    PrepareDevicesResponse expectedResponse =
        PrepareDevicesResponse.newBuilder()
            .addResults(
                DevicePrepareResult.newBuilder()
                    .setDeviceId("dev-1")
                    .setStatus(DevicePrepareResult.Status.ACCEPTED))
            .build();
    Server server =
        grpcCleanup.register(
            NettyServerBuilder.forPort(0)
                .addService(
                    new DeviceOpsServiceImplBase() {
                      @Override
                      public void prepareDevices(
                          PrepareDevicesRequest request,
                          StreamObserver<PrepareDevicesResponse> responseObserver) {
                        responseObserver.onNext(expectedResponse);
                        responseObserver.onCompleted();
                      }
                    })
                .build()
                .start());

    setFlags.set("connect_to_lab_server_using_ip", "true");
    OssDeviceOpsStubProvider realChannelProvider =
        new OssDeviceOpsStubProvider(
            labInfoProvider,
            newDirectExecutorService(),
            channelManager,
            target -> {
              ManagedChannel channel = ChannelFactory.createChannel(target, directExecutor());
              return grpcCleanup.register(channel);
            });

    GetLabInfoResponse labInfoResponse =
        GetLabInfoResponse.newBuilder()
            .setLabQueryResult(
                LabQueryResult.newBuilder()
                    .setLabView(
                        LabQueryResult.LabView.newBuilder()
                            .addLabData(
                                LabData.newBuilder()
                                    .setLabInfo(
                                        LabInfo.newBuilder()
                                            .setLabLocator(
                                                LabLocator.newBuilder()
                                                    .setHostName("lab-host")
                                                    .setIp("127.0.0.1"))
                                            .setLabServerSetting(
                                                LabServerSetting.newBuilder()
                                                    .addPort(
                                                        LabPort.newBuilder()
                                                            .setType(PortType.LAB_SERVER_GRPC)
                                                            .setNum(server.getPort())))))))
            .build();
    when(labInfoProvider.getLabInfoAsync(any(), eq(UniverseScope.SELF)))
        .thenReturn(immediateFuture(labInfoResponse));

    DeviceOpsStub stub = realChannelProvider.createStubAsync("lab-host", UniverseScope.SELF).get();
    PrepareDevicesResponse actual =
        stub.prepareDevicesAsync(PrepareDevicesRequest.newBuilder().addDeviceIds("dev-1").build())
            .get();

    assertThat(actual).isEqualTo(expectedResponse);
    ArgumentCaptor<GetLabInfoRequest> requestCaptor =
        ArgumentCaptor.forClass(GetLabInfoRequest.class);
    verify(labInfoProvider).getLabInfoAsync(requestCaptor.capture(), eq(UniverseScope.SELF));
    assertThat(
            requestCaptor
                .getValue()
                .getLabQuery()
                .getMask()
                .getLabInfoMask()
                .getFieldMask()
                .getPathsList())
        .containsExactly("lab_locator", "lab_server_setting");
  }

  @Test
  public void createStubAsync_hostNotFound_throwsNotFound() {
    when(labInfoProvider.getLabInfoAsync(any(), eq(UniverseScope.SELF)))
        .thenReturn(immediateFuture(GetLabInfoResponse.getDefaultInstance()));
    ListenableFuture<DeviceOpsStub> stubFuture =
        provider.createStubAsync("missing-host", UniverseScope.SELF);

    ExecutionException thrown = assertThrows(ExecutionException.class, stubFuture::get);
    assertThat(thrown).hasCauseThat().isInstanceOf(FeServiceException.class);
    assertThat(((FeServiceException) thrown.getCause()).getCode()).isEqualTo(Status.Code.NOT_FOUND);
  }

  @Test
  public void createStubAsync_blankHostName_throwsInvalidArgument() {
    ListenableFuture<DeviceOpsStub> stubFuture = provider.createStubAsync("  ", UniverseScope.SELF);

    ExecutionException thrown = assertThrows(ExecutionException.class, stubFuture::get);
    assertThat(thrown).hasCauseThat().isInstanceOf(FeServiceException.class);
    assertThat(((FeServiceException) thrown.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);
  }

  @Test
  public void createStubAsync_routedUniverse_throwsUnsupportedOperation() {
    ListenableFuture<DeviceOpsStub> stubFuture =
        provider.createStubAsync("lab-host", new UniverseScope.RoutedUniverse("other"));

    ExecutionException thrown = assertThrows(ExecutionException.class, stubFuture::get);
    assertThat(thrown).hasCauseThat().isInstanceOf(UnsupportedOperationException.class);
  }
}
