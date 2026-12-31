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

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.util.concurrent.Futures.immediateFailedFuture;
import static com.google.common.util.concurrent.Futures.immediateFuture;
import static java.util.stream.Collectors.counting;
import static java.util.stream.Collectors.groupingBy;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Ascii;
import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.FluentFuture;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.common.util.concurrent.ListeningScheduledExecutorService;
import com.google.devtools.common.metrics.stability.model.proto.ExceptionProto.ExceptionDetail;
import com.google.devtools.common.metrics.stability.rpc.RpcErrorUtil;
import com.google.devtools.common.metrics.stability.rpc.grpc.GrpcExceptionUtil;
import com.google.devtools.common.metrics.stability.rpc.proto.RpcErrorPayloadProto.RpcErrorPayload;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.fe.v6.service.device.provider.DeviceOpsStubProvider;
import com.google.devtools.mobileharness.fe.v6.service.errors.FeServiceException;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.DeviceReinitializeResult;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.ReinitializeDevicesRequest;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.ReinitializeDevicesResponse;
import com.google.devtools.mobileharness.fe.v6.service.proto.host.ReinitializeFailure;
import com.google.devtools.mobileharness.fe.v6.service.util.UniverseScope;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.DevicePrepareResult;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesRequest;
import com.google.wireless.qa.mobileharness.lab.proto.DeviceOpsServ.PrepareDevicesResponse;
import io.grpc.Status;
import io.grpc.StatusException;
import io.grpc.StatusRuntimeException;
import java.io.IOException;
import java.net.ConnectException;
import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import javax.inject.Inject;
import javax.inject.Singleton;

/** Handler for the ATS {@code HostService.ReinitializeDevices} RPC. */
@Singleton
public final class ReinitializeDevicesHandler {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  @VisibleForTesting static final Duration RPC_TIMEOUT = Duration.ofSeconds(20);

  private static final String MSG_SKIPPED_FAILED_DEVICE =
      "The device failed to initialize. The lab server retries it on its own.";
  private static final String MSG_SKIPPED_DRAINING =
      "The lab server is draining and can't reinitialize devices now.";
  private static final String MSG_SKIPPED_GENERIC = "The lab server skipped this device.";
  private static final String MSG_NOT_FOUND =
      "The lab server can't find this device. It may be disconnected.";

  private static final String MSG_FAILURE_UNREACHABLE_FMT =
      "The lab server on %s can't be reached. Make sure it's running, then try again.";
  private static final String MSG_FAILURE_OUTDATED_FMT =
      "The lab server on %s doesn't support reinitializing devices. Update it, then try again.";

  private final DeviceOpsStubProvider deviceOpsStubProvider;
  private final ListeningExecutorService executor;
  private final ListeningScheduledExecutorService scheduledExecutor;

  @Inject
  ReinitializeDevicesHandler(
      DeviceOpsStubProvider deviceOpsStubProvider,
      ListeningExecutorService executor,
      ListeningScheduledExecutorService scheduledExecutor) {
    this.deviceOpsStubProvider = deviceOpsStubProvider;
    this.executor = executor;
    this.scheduledExecutor = scheduledExecutor;
  }

  /** Asks the host's lab server to refresh config and reinitialize the given devices. */
  public ListenableFuture<ReinitializeDevicesResponse> reinitializeDevices(
      ReinitializeDevicesRequest request, UniverseScope universe) {
    String hostName = request.getHostName();
    if (hostName.isBlank()) {
      return immediateFailedFuture(
          FeServiceException.invalidArgument("Host name must not be empty."));
    }

    ImmutableList<String> deviceIds =
        request.getDeviceIdsList().stream()
            .filter(id -> !id.isBlank())
            .distinct()
            .collect(toImmutableList());
    if (deviceIds.isEmpty()) {
      return immediateFailedFuture(
          FeServiceException.invalidArgument("At least one device ID is required."));
    }

    PrepareDevicesRequest labRequest =
        PrepareDevicesRequest.newBuilder().addAllDeviceIds(deviceIds).build();
    ListenableFuture<PrepareDevicesResponse> prepareFuture =
        Futures.transformAsync(
            deviceOpsStubProvider.createStubAsync(hostName, universe),
            stub -> stub.prepareDevicesAsync(labRequest),
            executor);
    ListenableFuture<PrepareDevicesResponse> timedFuture =
        Futures.withTimeout(prepareFuture, RPC_TIMEOUT, scheduledExecutor);

    return FluentFuture.from(timedFuture)
        .transform(response -> mapResponse(hostName, response), executor)
        .catchingAsync(Throwable.class, t -> handleFailure(hostName, t), executor);
  }

  private ReinitializeDevicesResponse mapResponse(
      String hostName, PrepareDevicesResponse labResponse) {
    ImmutableList<DeviceReinitializeResult> results =
        labResponse.getResultsList().stream()
            .map(ReinitializeDevicesHandler::mapResult)
            .collect(toImmutableList());

    Map<DeviceReinitializeResult.Status, Long> counts =
        results.stream()
            .collect(
                groupingBy(
                    DeviceReinitializeResult::getStatus,
                    () -> new EnumMap<>(DeviceReinitializeResult.Status.class),
                    counting()));
    logger.atInfo().log("ReinitializeDevices on host %s completed: %s", hostName, counts);

    return ReinitializeDevicesResponse.newBuilder().addAllResults(results).build();
  }

  private static DeviceReinitializeResult mapResult(DevicePrepareResult labResult) {
    DeviceReinitializeResult.Builder builder =
        DeviceReinitializeResult.newBuilder().setDeviceId(labResult.getDeviceId());
    return switch (labResult.getStatus()) {
      case ACCEPTED -> builder.setStatus(DeviceReinitializeResult.Status.ACCEPTED).build();
      case SKIPPED ->
          builder
              .setStatus(DeviceReinitializeResult.Status.SKIPPED)
              .setMessage(mapSkippedMessage(labResult.getMessage()))
              .build();
      case NOT_FOUND ->
          builder
              .setStatus(DeviceReinitializeResult.Status.NOT_FOUND)
              .setMessage(MSG_NOT_FOUND)
              .build();
      default ->
          builder
              .setStatus(DeviceReinitializeResult.Status.SKIPPED)
              .setMessage(MSG_SKIPPED_GENERIC)
              .build();
    };
  }

  private static String mapSkippedMessage(String labMessage) {
    if (labMessage.contains("FailedDevice")) {
      return MSG_SKIPPED_FAILED_DEVICE;
    }
    if (Ascii.toLowerCase(labMessage).contains("draining")) {
      return MSG_SKIPPED_DRAINING;
    }
    return MSG_SKIPPED_GENERIC;
  }

  private ListenableFuture<ReinitializeDevicesResponse> handleFailure(
      String hostName, Throwable throwable) {
    Throwable cause = unwrap(throwable);

    if (cause instanceof TimeoutException) {
      return failureResponse(
          hostName,
          ReinitializeFailure.Reason.LAB_SERVER_UNREACHABLE,
          String.format(MSG_FAILURE_UNREACHABLE_FMT, hostName),
          cause);
    }

    if (cause instanceof FeServiceException feEx) {
      if (feEx.getCode() == Status.Code.NOT_FOUND) {
        return failureResponse(
            hostName,
            ReinitializeFailure.Reason.LAB_SERVER_UNREACHABLE,
            String.format(MSG_FAILURE_UNREACHABLE_FMT, hostName),
            cause);
      }
      if (feEx.getCode() == Status.Code.FAILED_PRECONDITION) {
        return failureResponse(
            hostName,
            ReinitializeFailure.Reason.LAB_SERVER_OUTDATED,
            String.format(MSG_FAILURE_OUTDATED_FMT, hostName),
            cause);
      }
      return immediateFailedFuture(feEx);
    }

    if (hasLabErrorCode(
        cause, InfraErrorId.LAB_RPC_DEVICE_OPS_PREPARE_DEVICES_PRECONDITION_FAILED.code())) {
      return failureResponse(
          hostName,
          ReinitializeFailure.Reason.LAB_SERVER_NO_DEVICE_CONFIG,
          String.format(
              "The lab server on %s was started without device config, so it can't reinitialize"
                  + " devices.",
              hostName),
          cause);
    }

    Optional<Status.Code> grpcCode = findGrpcStatusCode(cause);
    if (grpcCode.isPresent()) {
      return switch (grpcCode.get()) {
        case UNIMPLEMENTED ->
            failureResponse(
                hostName,
                ReinitializeFailure.Reason.LAB_SERVER_OUTDATED,
                String.format(MSG_FAILURE_OUTDATED_FMT, hostName),
                cause);
        case UNAVAILABLE, DEADLINE_EXCEEDED ->
            failureResponse(
                hostName,
                ReinitializeFailure.Reason.LAB_SERVER_UNREACHABLE,
                String.format(MSG_FAILURE_UNREACHABLE_FMT, hostName),
                cause);
        default -> {
          logger.atWarning().withCause(cause).log(
              "ReinitializeDevices on host %s failed with unexpected gRPC status %s",
              hostName, grpcCode.get());
          yield immediateFailedFuture(
              FeServiceException.internal("Failed to reinitialize devices on " + hostName + "."));
        }
      };
    }

    if (hasCauseOfType(cause, ConnectException.class)) {
      return failureResponse(
          hostName,
          ReinitializeFailure.Reason.LAB_SERVER_UNREACHABLE,
          String.format(MSG_FAILURE_UNREACHABLE_FMT, hostName),
          cause);
    }

    logger.atWarning().withCause(cause).log("ReinitializeDevices on host %s failed", hostName);
    return immediateFailedFuture(
        FeServiceException.internal("Failed to reinitialize devices on " + hostName + "."));
  }

  private static ListenableFuture<ReinitializeDevicesResponse> failureResponse(
      String hostName, ReinitializeFailure.Reason reason, String message, Throwable cause) {
    logger.atWarning().withCause(cause).log(
        "ReinitializeDevices on host %s failed with reason %s", hostName, reason);
    return immediateFuture(
        ReinitializeDevicesResponse.newBuilder()
            .setFailure(ReinitializeFailure.newBuilder().setReason(reason).setMessage(message))
            .build());
  }

  private static Throwable unwrap(Throwable throwable) {
    Throwable current = throwable;
    while ((current instanceof ExecutionException || current instanceof CompletionException)
        && current.getCause() != null) {
      current = current.getCause();
    }
    return current;
  }

  private static boolean hasLabErrorCode(Throwable throwable, int targetCode) {
    if (Status.trailersFromThrowable(throwable) == null) {
      return false;
    }
    Optional<RpcErrorPayload> payload = GrpcExceptionUtil.getPayload(throwable);
    if (payload.isEmpty() || !payload.get().hasRpcError()) {
      return false;
    }
    try {
      Optional<ExceptionDetail> detailOpt =
          RpcErrorUtil.toExceptionDetail(payload.get().getRpcError());
      if (detailOpt.isEmpty()) {
        return false;
      }
      ExceptionDetail detail = detailOpt.get();
      while (true) {
        if (detail.getSummary().getErrorId().getCode() == targetCode) {
          return true;
        }
        if (!detail.hasCause()) {
          return false;
        }
        detail = detail.getCause();
      }
    } catch (IOException e) {
      logger.atWarning().withCause(e).log(
          "Failed to decode RpcErrorPayload from lab server failure");
      return false;
    }
  }

  private static Optional<Status.Code> findGrpcStatusCode(Throwable throwable) {
    Throwable current = throwable;
    while (current != null) {
      if (current instanceof StatusRuntimeException sre) {
        return Optional.of(sre.getStatus().getCode());
      }
      if (current instanceof StatusException se) {
        return Optional.of(se.getStatus().getCode());
      }
      current = current.getCause();
    }
    return Optional.empty();
  }

  private static boolean hasCauseOfType(Throwable throwable, Class<? extends Throwable> type) {
    Throwable current = throwable;
    while (current != null) {
      if (type.isInstance(current)) {
        return true;
      }
      current = current.getCause();
    }
    return false;
  }
}
