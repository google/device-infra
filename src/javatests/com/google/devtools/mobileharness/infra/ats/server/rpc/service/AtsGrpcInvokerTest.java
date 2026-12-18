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

package com.google.devtools.mobileharness.infra.ats.server.rpc.service;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.grpc.MethodDescriptor;
import io.grpc.MethodDescriptor.Marshaller;
import io.grpc.MethodDescriptor.MethodType;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import java.io.InputStream;
import java.sql.SQLException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.ArgumentCaptor;

@RunWith(JUnit4.class)
public final class AtsGrpcInvokerTest {

  private static final Marshaller<String> NOOP_MARSHALLER =
      new Marshaller<>() {
        @Override
        public InputStream stream(String value) {
          return InputStream.nullInputStream();
        }

        @Override
        public String parse(InputStream stream) {
          return "";
        }
      };

  @Test
  @SuppressWarnings("unchecked") // Mockito.mock(Class) returns raw StreamObserver for generics.
  public void grpcInvoker_mapsErrorsAndSanitizesInternalDetails() {
    StreamObserver<String> okObserver = mock(StreamObserver.class);
    AtsGrpcInvoker.invoke(testMethod("Ok"), okObserver, () -> "ok");
    verify(okObserver).onNext("ok");
    verify(okObserver).onCompleted();

    StreamObserver<String> invalidObserver = mock(StreamObserver.class);
    AtsGrpcInvoker.invoke(
        testMethod("Invalid"),
        invalidObserver,
        () -> {
          throw AtsServiceException.invalidArgument("bad field");
        });
    ArgumentCaptor<Throwable> invalidCaptor = ArgumentCaptor.forClass(Throwable.class);
    verify(invalidObserver).onError(invalidCaptor.capture());
    StatusRuntimeException invalidStatus = (StatusRuntimeException) invalidCaptor.getValue();
    assertThat(invalidStatus.getStatus().getCode()).isEqualTo(Code.INVALID_ARGUMENT);
    assertThat(invalidStatus.getStatus().getDescription()).isEqualTo("bad field");

    StreamObserver<String> notFoundObserver = mock(StreamObserver.class);
    AtsGrpcInvoker.invoke(
        testMethod("NotFound"),
        notFoundObserver,
        () -> {
          throw AtsServiceException.notFound("missing test");
        });
    ArgumentCaptor<Throwable> notFoundCaptor = ArgumentCaptor.forClass(Throwable.class);
    verify(notFoundObserver).onError(notFoundCaptor.capture());
    StatusRuntimeException notFoundStatus = (StatusRuntimeException) notFoundCaptor.getValue();
    assertThat(notFoundStatus.getStatus().getCode()).isEqualTo(Code.NOT_FOUND);
    assertThat(notFoundStatus.getStatus().getDescription()).isEqualTo("missing test");

    StreamObserver<String> existsObserver = mock(StreamObserver.class);
    AtsGrpcInvoker.invoke(
        testMethod("AlreadyExists"),
        existsObserver,
        () -> {
          throw AtsServiceException.alreadyExists("duplicate test");
        });
    ArgumentCaptor<Throwable> existsCaptor = ArgumentCaptor.forClass(Throwable.class);
    verify(existsObserver).onError(existsCaptor.capture());
    StatusRuntimeException existsStatus = (StatusRuntimeException) existsCaptor.getValue();
    assertThat(existsStatus.getStatus().getCode()).isEqualTo(Code.ALREADY_EXISTS);
    assertThat(existsStatus.getStatus().getDescription()).isEqualTo("duplicate test");

    StreamObserver<String> internalObserver = mock(StreamObserver.class);
    AtsGrpcInvoker.invoke(
        testMethod("Internal"),
        internalObserver,
        () -> {
          throw AtsServiceException.internal("raw sql secret", new SQLException("secret"));
        });
    ArgumentCaptor<Throwable> internalCaptor = ArgumentCaptor.forClass(Throwable.class);
    verify(internalObserver).onError(internalCaptor.capture());
    StatusRuntimeException internalStatus = (StatusRuntimeException) internalCaptor.getValue();
    assertThat(internalStatus.getStatus().getCode()).isEqualTo(Code.INTERNAL);
    assertThat(internalStatus.getStatus().getDescription()).isEqualTo("Internal server error");
  }

  @Test
  public void serviceException_rejectsNullAndOkCodeAndSanitizesInternalStatus() {
    assertThrows(NullPointerException.class, () -> new AtsServiceException(null, "msg"));
    assertThrows(
        NullPointerException.class,
        () -> new AtsServiceException(null, "msg", new RuntimeException("cause")));
    assertThrows(IllegalArgumentException.class, () -> new AtsServiceException(Code.OK, "ok"));
    assertThrows(
        IllegalArgumentException.class,
        () -> new AtsServiceException(Code.OK, "ok", new RuntimeException("cause")));

    StatusRuntimeException sanitized =
        AtsServiceException.internal("raw sql secret", new SQLException("secret"))
            .toStatusRuntimeException();
    assertThat(sanitized.getStatus().getCode()).isEqualTo(Code.INTERNAL);
    assertThat(sanitized.getStatus().getDescription()).isEqualTo("Internal server error");
    assertThat(sanitized.getStatus().getCause()).isNull();
  }

  @Test
  @SuppressWarnings("unchecked") // Mockito.mock(Class) returns raw StreamObserver for generics.
  public void grpcInvoker_propagatesObserverFailureWithoutCallingOnError() {
    StreamObserver<String> failingObserver = mock(StreamObserver.class);
    doThrow(new IllegalStateException("call already closed")).when(failingObserver).onNext("ok");

    MethodDescriptor<String, String> method = testMethod("Ok");
    IllegalStateException thrown =
        assertThrows(
            IllegalStateException.class,
            () -> AtsGrpcInvoker.invoke(method, failingObserver, () -> "ok"));
    assertThat(thrown).hasMessageThat().isEqualTo("call already closed");
    verify(failingObserver, never()).onError(any());
    verify(failingObserver, never()).onCompleted();
  }

  private static MethodDescriptor<String, String> testMethod(String methodName) {
    return MethodDescriptor.newBuilder(NOOP_MARSHALLER, NOOP_MARSHALLER)
        .setType(MethodType.UNARY)
        .setFullMethodName(MethodDescriptor.generateFullMethodName("Test", methodName))
        .build();
  }
}
