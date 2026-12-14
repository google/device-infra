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

package com.google.devtools.mobileharness.fe.v6.service.util;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;

import com.google.common.util.concurrent.ListenableFuture;
import java.io.IOException;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class FutureAdaptersTest {

  @Test
  public void toListenableFuture_success_completesWithValue() throws Exception {
    CompletableFuture<String> source = new CompletableFuture<>();
    ListenableFuture<String> adapted = FutureAdapters.toListenableFuture(source);

    source.complete("ok");

    assertThat(adapted.get()).isEqualTo("ok");
  }

  @Test
  public void toListenableFuture_plainFailure_failsWithException() {
    CompletableFuture<String> source = new CompletableFuture<>();
    ListenableFuture<String> adapted = FutureAdapters.toListenableFuture(source);
    IOException cause = new IOException("io failure");

    source.completeExceptionally(cause);

    ExecutionException error = assertThrows(ExecutionException.class, adapted::get);
    assertThat(error).hasCauseThat().isSameInstanceAs(cause);
  }

  @Test
  public void toListenableFuture_completionExceptionWithCause_unwrapsCause() {
    CompletableFuture<String> source = new CompletableFuture<>();
    ListenableFuture<String> adapted = FutureAdapters.toListenableFuture(source);
    IllegalStateException cause = new IllegalStateException("boom");

    source.completeExceptionally(new CompletionException(cause));

    ExecutionException error = assertThrows(ExecutionException.class, adapted::get);
    assertThat(error).hasCauseThat().isSameInstanceAs(cause);
  }

  @Test
  public void toListenableFuture_completionExceptionWithoutCause_failsWithCompletionException() {
    CompletableFuture<String> source = new CompletableFuture<>();
    ListenableFuture<String> adapted = FutureAdapters.toListenableFuture(source);
    CompletionException exception = new CompletionException("no cause", null);

    source.completeExceptionally(exception);

    ExecutionException error = assertThrows(ExecutionException.class, adapted::get);
    assertThat(error).hasCauseThat().isSameInstanceAs(exception);
  }

  @Test
  public void toListenableFuture_cancelled_cancelsResultFuture() {
    CompletableFuture<String> source = new CompletableFuture<>();
    ListenableFuture<String> adapted = FutureAdapters.toListenableFuture(source);

    source.cancel(/* mayInterruptIfRunning= */ false);

    assertThat(adapted.isCancelled()).isTrue();
    assertThrows(CancellationException.class, adapted::get);
  }

  @Test
  public void toListenableFuture_completionExceptionWrappingCancellation_cancelsResultFuture() {
    CompletableFuture<String> source = new CompletableFuture<>();
    ListenableFuture<String> adapted = FutureAdapters.toListenableFuture(source);

    source.completeExceptionally(new CompletionException(new CancellationException("cancelled")));

    assertThat(adapted.isCancelled()).isTrue();
    assertThrows(CancellationException.class, adapted::get);
  }
}
