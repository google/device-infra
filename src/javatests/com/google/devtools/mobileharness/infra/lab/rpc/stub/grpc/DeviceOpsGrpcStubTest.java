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

package com.google.devtools.mobileharness.infra.lab.rpc.stub.grpc;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.devtools.common.metrics.stability.rpc.grpc.GrpcExceptionWithErrorId;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.DevicePrepareResult;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesResponse;
import io.grpc.Metadata;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

/** Unit tests for {@link DeviceOpsGrpcStub}. */
@RunWith(JUnit4.class)
public final class DeviceOpsGrpcStubTest {

  private static final PrepareDevicesRequest REQUEST =
      PrepareDevicesRequest.newBuilder().addDeviceIds("device1").build();
  private static final PrepareDevicesResponse RESPONSE =
      PrepareDevicesResponse.newBuilder()
          .addResults(
              DevicePrepareResult.newBuilder()
                  .setDeviceId("device1")
                  .setStatus(DevicePrepareResult.Status.ACCEPTED))
          .build();

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();

  @Mock private DeviceOpsGrpcStub.BlockingInterface blockingInterface;
  @Mock private DeviceOpsGrpcStub.FutureInterface futureInterface;

  private DeviceOpsGrpcStub deviceOpsGrpcStub;

  @Before
  public void setUp() {
    deviceOpsGrpcStub = new DeviceOpsGrpcStub(blockingInterface, futureInterface);
  }

  @Test
  public void prepareDevices_success() throws Exception {
    when(blockingInterface.prepareDevices(REQUEST)).thenReturn(RESPONSE);

    PrepareDevicesResponse response = deviceOpsGrpcStub.prepareDevices(REQUEST);

    assertThat(response).isEqualTo(RESPONSE);
  }

  @Test
  public void prepareDevices_nullImpersonationUser_sent() throws Exception {
    when(blockingInterface.prepareDevices(REQUEST)).thenReturn(RESPONSE);

    PrepareDevicesResponse response =
        deviceOpsGrpcStub.prepareDevices(REQUEST, /* impersonationUser= */ null);

    assertThat(response).isEqualTo(RESPONSE);
  }

  @Test
  public void prepareDevices_impersonationUser_throwsUnsupportedOperationException() {
    assertThrows(
        UnsupportedOperationException.class,
        () -> deviceOpsGrpcStub.prepareDevices(REQUEST, "impersonated_user"));

    verifyNoInteractions(blockingInterface);
  }

  @Test
  public void prepareDevices_rpcError_throwsGrpcErrorId() {
    when(blockingInterface.prepareDevices(REQUEST))
        .thenThrow(new StatusRuntimeException(Status.INTERNAL, new Metadata()));

    GrpcExceptionWithErrorId thrown =
        assertThrows(
            GrpcExceptionWithErrorId.class, () -> deviceOpsGrpcStub.prepareDevices(REQUEST));

    assertThat(thrown.getErrorId())
        .isEqualTo(InfraErrorId.LAB_RPC_DEVICE_OPS_PREPARE_DEVICES_GRPC_ERROR);
  }

  @Test
  public void prepareDevicesAsync_success() throws Exception {
    when(futureInterface.prepareDevices(REQUEST)).thenReturn(immediateFuture(RESPONSE));

    PrepareDevicesResponse response = deviceOpsGrpcStub.prepareDevicesAsync(REQUEST).get();
    PrepareDevicesResponse responseWithoutClientRpcAuthority =
        deviceOpsGrpcStub.prepareDevicesAsync(REQUEST, /* useClientRpcAuthority= */ false).get();

    assertThat(response).isEqualTo(RESPONSE);
    assertThat(responseWithoutClientRpcAuthority).isEqualTo(RESPONSE);
  }

  @Test
  public void prepareDevicesAsync_useClientRpcAuthority_throwsUnsupportedOperationException() {
    assertThrows(
        UnsupportedOperationException.class,
        () -> deviceOpsGrpcStub.prepareDevicesAsync(REQUEST, /* useClientRpcAuthority= */ true));

    verifyNoInteractions(futureInterface);
  }
}
