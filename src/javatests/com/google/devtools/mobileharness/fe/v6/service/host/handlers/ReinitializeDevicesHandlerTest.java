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

/*
 * Copyright 2026 Google LLC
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

package com.google.devtools.mobileharness.fe.v6.service.host.handlers;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.SettableFuture;
import com.google.devtools.common.metrics.stability.rpc.grpc.GrpcExceptionUtil;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.fe.v6.service.device.provider.DeviceOpsStubProvider;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceReinitializeResult;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.ReinitializeDevicesRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.ReinitializeDevicesResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.ReinitializeFailure;
import com.google.devtools.mobileharness.fe.v6.service.shared.ManualScheduledExecutor;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.devtools.mobileharness.infra.lab.rpc.stub.DeviceOpsStub;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.DevicePrepareResult;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesResponse;
import io.grpc.Status;
import java.net.ConnectException;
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
public final class ReinitializeDevicesHandlerTest {

  private static final UniverseScope UNIVERSE = UniverseScope.SELF;
  private static final String HOST = "ats-worker-1";

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Mock private DeviceOpsStubProvider deviceOpsStubProvider;
  @Mock private DeviceOpsStub deviceOpsStub;

  private ManualScheduledExecutor scheduledExecutor;
  private ReinitializeDevicesHandler handler;

  @Before
  public void setUp() {
    scheduledExecutor = new ManualScheduledExecutor();
    handler =
        new ReinitializeDevicesHandler(
            deviceOpsStubProvider, newDirectExecutorService(), scheduledExecutor);
    when(deviceOpsStubProvider.createStubAsync(eq(HOST), eq(UNIVERSE)))
        .thenReturn(immediateFuture(deviceOpsStub));
  }

  @Test
  public void reinitializeDevices_blankHostName_throwsInvalidArgument() {
    ReinitializeDevicesRequest request =
        ReinitializeDevicesRequest.newBuilder().setHostName("  ").addDeviceIds("dev-1").build();
    ListenableFuture<ReinitializeDevicesResponse> future =
        handler.reinitializeDevices(request, UNIVERSE);

    ExecutionException thrown = assertThrows(ExecutionException.class, future::get);
    assertThat(thrown).hasCauseThat().isInstanceOf(FeServiceException.class);
    assertThat(((FeServiceException) thrown.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);
  }

  @Test
  public void reinitializeDevices_emptyOrBlankDeviceIds_throwsInvalidArgument() {
    ReinitializeDevicesRequest request =
        ReinitializeDevicesRequest.newBuilder()
            .setHostName(HOST)
            .addDeviceIds("")
            .addDeviceIds("   ")
            .build();
    ListenableFuture<ReinitializeDevicesResponse> future =
        handler.reinitializeDevices(request, UNIVERSE);

    ExecutionException thrown = assertThrows(ExecutionException.class, future::get);
    assertThat(thrown).hasCauseThat().isInstanceOf(FeServiceException.class);
    assertThat(((FeServiceException) thrown.getCause()).getCode())
        .isEqualTo(Status.Code.INVALID_ARGUMENT);
  }

  @Test
  public void reinitializeDevices_deduplicatesAndMapsAllResultStatuses() throws Exception {
    when(deviceOpsStub.prepareDevicesAsync(any()))
        .thenReturn(
            immediateFuture(
                PrepareDevicesResponse.newBuilder()
                    .addResults(
                        DevicePrepareResult.newBuilder()
                            .setDeviceId("dev-1")
                            .setStatus(DevicePrepareResult.Status.ACCEPTED))
                    .addResults(
                        DevicePrepareResult.newBuilder()
                            .setDeviceId("dev-2")
                            .setStatus(DevicePrepareResult.Status.SKIPPED)
                            .setMessage("A FailedDevice cannot be prepared on request"))
                    .addResults(
                        DevicePrepareResult.newBuilder()
                            .setDeviceId("dev-3")
                            .setStatus(DevicePrepareResult.Status.SKIPPED)
                            .setMessage("The lab server is draining"))
                    .addResults(
                        DevicePrepareResult.newBuilder()
                            .setDeviceId("dev-4")
                            .setStatus(DevicePrepareResult.Status.SKIPPED)
                            .setMessage("Some other skip reason"))
                    .addResults(
                        DevicePrepareResult.newBuilder()
                            .setDeviceId("dev-5")
                            .setStatus(DevicePrepareResult.Status.NOT_FOUND)
                            .setMessage("Device not found on this lab"))
                    .build()));

    ReinitializeDevicesRequest request =
        ReinitializeDevicesRequest.newBuilder()
            .setHostName(HOST)
            .addDeviceIds("dev-1")
            .addDeviceIds("")
            .addDeviceIds("dev-2")
            .addDeviceIds("dev-1")
            .addDeviceIds("dev-3")
            .addDeviceIds("dev-4")
            .addDeviceIds("dev-5")
            .build();

    ReinitializeDevicesResponse response = handler.reinitializeDevices(request, UNIVERSE).get();

    ArgumentCaptor<PrepareDevicesRequest> captor =
        ArgumentCaptor.forClass(PrepareDevicesRequest.class);
    verify(deviceOpsStub).prepareDevicesAsync(captor.capture());
    assertThat(captor.getValue().getDeviceIdsList())
        .containsExactly("dev-1", "dev-2", "dev-3", "dev-4", "dev-5")
        .inOrder();

    assertThat(response)
        .isEqualTo(
            ReinitializeDevicesResponse.newBuilder()
                .addResults(
                    DeviceReinitializeResult.newBuilder()
                        .setDeviceId("dev-1")
                        .setStatus(DeviceReinitializeResult.Status.ACCEPTED))
                .addResults(
                    DeviceReinitializeResult.newBuilder()
                        .setDeviceId("dev-2")
                        .setStatus(DeviceReinitializeResult.Status.SKIPPED)
                        .setMessage(
                            "The device failed to initialize. The lab server retries it on its"
                                + " own."))
                .addResults(
                    DeviceReinitializeResult.newBuilder()
                        .setDeviceId("dev-3")
                        .setStatus(DeviceReinitializeResult.Status.SKIPPED)
                        .setMessage(
                            "The lab server is draining and can't reinitialize devices now."))
                .addResults(
                    DeviceReinitializeResult.newBuilder()
                        .setDeviceId("dev-4")
                        .setStatus(DeviceReinitializeResult.Status.SKIPPED)
                        .setMessage("The lab server skipped this device."))
                .addResults(
                    DeviceReinitializeResult.newBuilder()
                        .setDeviceId("dev-5")
                        .setStatus(DeviceReinitializeResult.Status.NOT_FOUND)
                        .setMessage(
                            "The lab server can't find this device. It may be disconnected."))
                .build());
  }

  @Test
  public void reinitializeDevices_labErrorId40497InTrailer_returnsNoDeviceConfigFailure()
      throws Exception {
    MobileHarnessException labException =
        new MobileHarnessException(
            InfraErrorId.LAB_RPC_DEVICE_OPS_PREPARE_DEVICES_PRECONDITION_FAILED,
            "Cannot prepare devices on request: this lab server doesn't pull device configs");
    when(deviceOpsStub.prepareDevicesAsync(any()))
        .thenReturn(
            immediateFailedFuture(GrpcExceptionUtil.toStatusRuntimeException(labException)));

    ReinitializeDevicesResponse response =
        handler
            .reinitializeDevices(
                ReinitializeDevicesRequest.newBuilder()
                    .setHostName(HOST)
                    .addDeviceIds("dev-1")
                    .build(),
                UNIVERSE)
            .get();

    assertThat(response)
        .isEqualTo(
            ReinitializeDevicesResponse.newBuilder()
                .setFailure(
                    ReinitializeFailure.newBuilder()
                        .setReason(ReinitializeFailure.Reason.LAB_SERVER_NO_DEVICE_CONFIG)
                        .setMessage(
                            "The lab server on ats-worker-1 was started without device config, so"
                                + " it can't reinitialize devices."))
                .build());
  }

  @Test
  public void reinitializeDevices_grpcUnimplemented_returnsOutdatedFailure() throws Exception {
    when(deviceOpsStub.prepareDevicesAsync(any()))
        .thenReturn(immediateFailedFuture(Status.UNIMPLEMENTED.asRuntimeException()));

    ReinitializeDevicesResponse response =
        handler
            .reinitializeDevices(
                ReinitializeDevicesRequest.newBuilder()
                    .setHostName(HOST)
                    .addDeviceIds("dev-1")
                    .build(),
                UNIVERSE)
            .get();

    assertThat(response)
        .isEqualTo(
            ReinitializeDevicesResponse.newBuilder()
                .setFailure(
                    ReinitializeFailure.newBuilder()
                        .setReason(ReinitializeFailure.Reason.LAB_SERVER_OUTDATED)
                        .setMessage(
                            "The lab server on ats-worker-1 doesn't support reinitializing devices."
                                + " Update it, then try again."))
                .build());
  }

  @Test
  public void reinitializeDevices_stubMissingGrpcPort_returnsOutdatedFailure() throws Exception {
    when(deviceOpsStubProvider.createStubAsync(eq(HOST), eq(UNIVERSE)))
        .thenReturn(
            immediateFailedFuture(
                FeServiceException.failedPrecondition(
                    "Lab server ats-worker-1 does not advertise a gRPC port.")));

    ReinitializeDevicesResponse response =
        handler
            .reinitializeDevices(
                ReinitializeDevicesRequest.newBuilder()
                    .setHostName(HOST)
                    .addDeviceIds("dev-1")
                    .build(),
                UNIVERSE)
            .get();

    assertThat(response.getFailure().getReason())
        .isEqualTo(ReinitializeFailure.Reason.LAB_SERVER_OUTDATED);
    assertThat(response.getFailure().getMessage())
        .isEqualTo(
            "The lab server on ats-worker-1 doesn't support reinitializing devices. Update it, then"
                + " try again.");
  }

  @Test
  public void reinitializeDevices_stubHostNotFound_returnsUnreachableFailure() throws Exception {
    when(deviceOpsStubProvider.createStubAsync(eq(HOST), eq(UNIVERSE)))
        .thenReturn(immediateFailedFuture(FeServiceException.notFound("Host not found: " + HOST)));

    ReinitializeDevicesResponse response =
        handler
            .reinitializeDevices(
                ReinitializeDevicesRequest.newBuilder()
                    .setHostName(HOST)
                    .addDeviceIds("dev-1")
                    .build(),
                UNIVERSE)
            .get();

    assertThat(response)
        .isEqualTo(
            ReinitializeDevicesResponse.newBuilder()
                .setFailure(
                    ReinitializeFailure.newBuilder()
                        .setReason(ReinitializeFailure.Reason.LAB_SERVER_UNREACHABLE)
                        .setMessage(
                            "The lab server on ats-worker-1 can't be reached. Make sure it's"
                                + " running, then try again."))
                .build());
  }

  @Test
  public void reinitializeDevices_grpcUnavailableAndDeadlineExceeded_returnsUnreachableFailure()
      throws Exception {
    for (Status status : new Status[] {Status.UNAVAILABLE, Status.DEADLINE_EXCEEDED}) {
      when(deviceOpsStub.prepareDevicesAsync(any()))
          .thenReturn(immediateFailedFuture(status.asRuntimeException()));

      ReinitializeDevicesResponse response =
          handler
              .reinitializeDevices(
                  ReinitializeDevicesRequest.newBuilder()
                      .setHostName(HOST)
                      .addDeviceIds("dev-1")
                      .build(),
                  UNIVERSE)
              .get();

      assertThat(response.getFailure().getReason())
          .isEqualTo(ReinitializeFailure.Reason.LAB_SERVER_UNREACHABLE);
      assertThat(response.getFailure().getMessage())
          .isEqualTo(
              "The lab server on ats-worker-1 can't be reached. Make sure it's running, then try"
                  + " again.");
    }
  }

  @Test
  public void reinitializeDevices_timeoutAfter20Seconds_returnsUnreachableFailure()
      throws Exception {
    SettableFuture<PrepareDevicesResponse> hangingCall = SettableFuture.create();
    when(deviceOpsStub.prepareDevicesAsync(any())).thenReturn(hangingCall);

    ListenableFuture<ReinitializeDevicesResponse> future =
        handler.reinitializeDevices(
            ReinitializeDevicesRequest.newBuilder().setHostName(HOST).addDeviceIds("dev-1").build(),
            UNIVERSE);

    assertThat(scheduledExecutor.scheduledDelays())
        .contains(ReinitializeDevicesHandler.RPC_TIMEOUT);
    scheduledExecutor.fireMatching(ReinitializeDevicesHandler.RPC_TIMEOUT);

    ReinitializeDevicesResponse response = future.get();
    assertThat(response.getFailure().getReason())
        .isEqualTo(ReinitializeFailure.Reason.LAB_SERVER_UNREACHABLE);
  }

  @Test
  public void reinitializeDevices_connectException_returnsUnreachableFailure() throws Exception {
    when(deviceOpsStub.prepareDevicesAsync(any()))
        .thenReturn(immediateFailedFuture(new ConnectException("Connection refused")));

    ReinitializeDevicesResponse response =
        handler
            .reinitializeDevices(
                ReinitializeDevicesRequest.newBuilder()
                    .setHostName(HOST)
                    .addDeviceIds("dev-1")
                    .build(),
                UNIVERSE)
            .get();

    assertThat(response.getFailure().getReason())
        .isEqualTo(ReinitializeFailure.Reason.LAB_SERVER_UNREACHABLE);
  }

  @Test
  public void reinitializeDevices_otherGrpcInternalWithoutErrorId_throwsInternal() {
    when(deviceOpsStub.prepareDevicesAsync(any()))
        .thenReturn(
            immediateFailedFuture(Status.INTERNAL.withDescription("boom").asRuntimeException()));
    ListenableFuture<ReinitializeDevicesResponse> future =
        handler.reinitializeDevices(
            ReinitializeDevicesRequest.newBuilder().setHostName(HOST).addDeviceIds("dev-1").build(),
            UNIVERSE);

    ExecutionException thrown = assertThrows(ExecutionException.class, future::get);
    assertThat(thrown).hasCauseThat().isInstanceOf(FeServiceException.class);
    assertThat(((FeServiceException) thrown.getCause()).getCode()).isEqualTo(Status.Code.INTERNAL);
  }
}
