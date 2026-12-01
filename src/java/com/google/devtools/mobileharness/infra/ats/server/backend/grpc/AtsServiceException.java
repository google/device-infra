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

import io.grpc.Status;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;

/**
 * Unchecked domain exception mapped to canonical gRPC status codes by {@link AtsGrpcInvoker}.
 *
 * <p>Envoy's gRPC-JSON transcoder converts the resulting gRPC status code directly to HTTP 4xx/5xx
 * responses without exposing internal stack traces.
 */
public final class AtsServiceException extends RuntimeException {

  private final Code code;

  public AtsServiceException(Code code, String message) {
    super(message);
    this.code = code;
  }

  public AtsServiceException(Code code, String message, Throwable cause) {
    super(message, cause);
    this.code = code;
  }

  /** Returns the canonical gRPC status code for this exception. */
  public Code getCode() {
    return code;
  }

  /** Converts this exception into a gRPC {@link StatusRuntimeException}. */
  public StatusRuntimeException toStatusRuntimeException() {
    return Status.fromCode(code)
        .withDescription(getMessage())
        .withCause(getCause())
        .asRuntimeException();
  }

  public static AtsServiceException invalidArgument(String message) {
    return new AtsServiceException(Code.INVALID_ARGUMENT, message);
  }

  public static AtsServiceException internal(String message, Throwable cause) {
    return new AtsServiceException(Code.INTERNAL, message, cause);
  }
}
