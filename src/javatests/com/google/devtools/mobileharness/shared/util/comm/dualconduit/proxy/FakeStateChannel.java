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

package com.google.devtools.mobileharness.shared.util.comm.dualconduit.proxy;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;

import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.errorprone.annotations.concurrent.GuardedBy;
import io.grpc.CallOptions;
import io.grpc.ClientCall;
import io.grpc.ConnectivityState;
import io.grpc.ManagedChannel;
import io.grpc.MethodDescriptor;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.annotation.Nullable;

/**
 * A channel whose connectivity state is set by the test, so that the test decides when the channel
 * is seen to reconnect. It starts connected. Its calls go to {@code delegate}, which stays
 * connected.
 *
 * <p>The test and the watcher of the channel use it from two threads. A callback that waits for a
 * change of the state runs on the thread that changes the state, or on the thread that registers it
 * if the state has changed already.
 */
final class FakeStateChannel extends ManagedChannel {

  /** How often {@link #getState} was called. */
  final AtomicInteger getStateCount = new AtomicInteger();

  /** How often {@link #notifyWhenStateChanged} was called. */
  final AtomicInteger notifyWhenStateChangedCount = new AtomicInteger();

  /** How often {@link #resetConnectBackoff} was called. */
  final AtomicInteger connectBackoffResetCount = new AtomicInteger();

  private final ManagedChannel delegate;

  private final Object monitor = new Object();

  @GuardedBy("monitor")
  private ConnectivityState state = ConnectivityState.READY;

  /** The callback that waits for the state to change. It was registered for the current state. */
  @GuardedBy("monitor")
  @Nullable
  private Runnable stateCallback;

  FakeStateChannel(ManagedChannel delegate) {
    this.delegate = delegate;
  }

  /** Loses the connection and gets it back, once the channel is watched. */
  void reconnect() throws InterruptedException {
    awaitWatched();
    setState(ConnectivityState.IDLE);
    setState(ConnectivityState.READY);
  }

  /** Loses the connection, and then fails to connect for good, once the channel is watched. */
  void disconnect() throws InterruptedException {
    awaitWatched();
    setState(ConnectivityState.TRANSIENT_FAILURE);
  }

  /**
   * Changes the state, and runs the callback that waits for a change on the calling thread. It does
   * not wait for the channel to be watched.
   */
  void setState(ConnectivityState newState) {
    Runnable callback;
    synchronized (monitor) {
      state = newState;
      callback = stateCallback;
      stateCallback = null;
    }
    if (callback != null) {
      callback.run();
    }
  }

  /**
   * Waits until a callback is registered for the current state, and fails if none is in time. A
   * watcher registers its callback after it has handled the state, so it has handled the current
   * state when this returns.
   */
  void awaitWatched() throws InterruptedException {
    for (int i = 0; i < 1000 && !isWatched(); i++) {
      Sleeper.defaultSleeper().sleep(Duration.ofMillis(10));
    }
    assertWithMessage("a callback is registered for the current state").that(isWatched()).isTrue();
  }

  private boolean isWatched() {
    synchronized (monitor) {
      return stateCallback != null;
    }
  }

  /** Waits until {@link #getState} was called {@code count} times. */
  void waitForGetStateCalls(int count) throws InterruptedException {
    for (int i = 0; i < 1000 && getStateCount.get() < count; i++) {
      Sleeper.defaultSleeper().sleep(Duration.ofMillis(10));
    }
    assertThat(getStateCount.get()).isAtLeast(count);
  }

  /** Waits until {@link #resetConnectBackoff} was called {@code count} times. */
  void waitForConnectBackoffResets(int count) throws InterruptedException {
    for (int i = 0; i < 1000 && connectBackoffResetCount.get() < count; i++) {
      Sleeper.defaultSleeper().sleep(Duration.ofMillis(10));
    }
    assertThat(connectBackoffResetCount.get()).isAtLeast(count);
  }

  /** Asserts that {@link #resetConnectBackoff} is no longer called. */
  void assertNoMoreConnectBackoffResets() throws InterruptedException {
    // A reset that was running when the calls were stopped may still end.
    Sleeper.defaultSleeper().sleep(Duration.ofMillis(100));
    int count = connectBackoffResetCount.get();
    Sleeper.defaultSleeper().sleep(Duration.ofMillis(300));
    assertThat(connectBackoffResetCount.get()).isEqualTo(count);
  }

  @Override
  public ConnectivityState getState(boolean requestConnection) {
    synchronized (monitor) {
      // Counted with the read, so that a caller that was counted has read the state of that time.
      getStateCount.incrementAndGet();
      return state;
    }
  }

  @Override
  public void resetConnectBackoff() {
    connectBackoffResetCount.incrementAndGet();
  }

  @Override
  public void notifyWhenStateChanged(ConnectivityState source, Runnable callback) {
    notifyWhenStateChangedCount.incrementAndGet();
    synchronized (monitor) {
      if (source == state) {
        stateCallback = callback;
        return;
      }
    }
    callback.run();
  }

  @Override
  public <RequestT, ResponseT> ClientCall<RequestT, ResponseT> newCall(
      MethodDescriptor<RequestT, ResponseT> methodDescriptor, CallOptions callOptions) {
    return delegate.newCall(methodDescriptor, callOptions);
  }

  @Override
  public String authority() {
    return delegate.authority();
  }

  @Override
  public ManagedChannel shutdown() {
    return delegate.shutdown();
  }

  @Override
  public boolean isShutdown() {
    return delegate.isShutdown();
  }

  @Override
  public boolean isTerminated() {
    return delegate.isTerminated();
  }

  @Override
  public ManagedChannel shutdownNow() {
    return delegate.shutdownNow();
  }

  @Override
  public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
    return delegate.awaitTermination(timeout, unit);
  }
}
