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

import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.SettableFuture;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Adapters between {@link CompletableFuture} and {@link ListenableFuture}. */
public final class FutureAdapters {

  private FutureAdapters() {}

  /**
   * Adapts a {@link CompletableFuture}, propagating cancellation and failing with the cause of a
   * wrapping {@link CompletionException}.
   */
  @SuppressWarnings("FutureReturnValueIgnored") // The callback relays the outcome to `result`.
  public static <T> ListenableFuture<T> toListenableFuture(CompletableFuture<T> future) {
    SettableFuture<T> result = SettableFuture.create();
    future.whenComplete((value, error) -> {
      if (error == null) {
        result.set(value);
        return;
      }
      Throwable unwrapped =
          error instanceof CompletionException && error.getCause() != null
              ? error.getCause()
              : error;
      if (unwrapped instanceof CancellationException) {
        result.cancel(/* mayInterruptIfRunning= */ false);
      } else {
        result.setException(unwrapped);
      }
    });
    return result;
  }
}
