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

package com.google.devtools.mobileharness.infra.ats.server.backend.grpc;

import com.google.common.flogger.FluentLogger;
import io.grpc.MethodDescriptor;
import io.grpc.Status;
import io.grpc.Status.Code;
import io.grpc.stub.StreamObserver;
import java.util.function.Supplier;

/** Invokes unary gRPC handlers with consistent error mapping and sanitization. */
public final class AtsGrpcInvoker {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();
  private static final String INTERNAL_ERROR_DESCRIPTION = "Internal server error";

  private AtsGrpcInvoker() {}

  /** Executes {@code handler} and delivers either the response or a mapped gRPC status error. */
  public static <T> void invoke(
      MethodDescriptor<?, T> methodDescriptor,
      StreamObserver<T> responseObserver,
      Supplier<T> handler) {
    try {
      responseObserver.onNext(handler.get());
      responseObserver.onCompleted();
    } catch (AtsServiceException e) {
      logger.atWarning().withCause(e).log(
          "RPC [%s] failed with status %s: %s",
          methodDescriptor.getFullMethodName(), e.getCode(), e.getMessage());
      if (e.getCode() == Code.INTERNAL) {
        responseObserver.onError(
            Status.INTERNAL.withDescription(INTERNAL_ERROR_DESCRIPTION).asRuntimeException());
      } else {
        responseObserver.onError(e.toStatusRuntimeException());
      }
    } catch (Throwable t) {
      logger.atSevere().withCause(t).log(
          "RPC [%s] failed unexpectedly", methodDescriptor.getFullMethodName());
      responseObserver.onError(
          Status.INTERNAL.withDescription(INTERNAL_ERROR_DESCRIPTION).asRuntimeException());
      if (t instanceof Error err) {
        throw err;
      }
    }
  }
}
