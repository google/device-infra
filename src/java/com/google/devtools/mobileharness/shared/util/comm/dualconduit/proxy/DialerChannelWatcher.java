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

import static java.util.concurrent.TimeUnit.MILLISECONDS;

import com.google.devtools.mobileharness.shared.util.concurrent.ThreadFactoryUtil;
import io.grpc.ConnectivityState;
import io.grpc.ManagedChannel;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;

/**
 * Keeps a channel connecting, and reports each time it is connected again. Sends no RPC.
 *
 * <p>{@code onConnected} runs after a change of the state of the channel after which the channel is
 * connected. It does not run for a channel that is connected already when the watcher starts. The
 * watcher does not see every state in between, so a channel that is reported as connected was not
 * connected for a moment, and its peer may be a new one.
 *
 * <p>The watcher does all its work on one thread of its own. {@code onConnected} runs on that
 * thread, never on a thread of the channel. While it runs, the watcher does nothing else, so it
 * should return soon.
 *
 * <p>While the channel is not connected, the watcher makes it try to connect at a fixed interval.
 * Left alone, gRPC waits longer after each failed attempt, up to 2 minutes, and a peer that is back
 * would be noticed only after that wait.
 *
 * <p>After {@link #stop}, the watcher takes no new work and no longer calls the channel. The one
 * task that is running when {@link #stop} is called still ends: it may call {@code onConnected}
 * once and register one callback at the channel, which does nothing when it runs. A {@link #start}
 * after {@link #stop} does nothing, and so does a second {@link #stop}.
 */
final class DialerChannelWatcher {

  /** How often the channel is made to connect while it is not connected. */
  static final Duration CONNECT_RETRY_INTERVAL = Duration.ofSeconds(5);

  private final ManagedChannel channel;
  private final Duration connectRetryInterval;
  private final Runnable onConnected;

  /**
   * The one thread that does the work of the watcher: it watches the channel, handles each change
   * of its state, and makes it connect. It is a thread of this class, because the executor of the
   * channel belongs to the caller and may be stopped earlier. It is shut down when the watcher is
   * stopped, and that is the only stopped state of the watcher: a stopped executor takes no task.
   * The watcher has no lock.
   */
  private final ScheduledExecutorService executor =
      Executors.newSingleThreadScheduledExecutor(
          ThreadFactoryUtil.createThreadFactory("dialer-channel-watcher", /* daemon= */ true));

  DialerChannelWatcher(
      ManagedChannel channel, Duration connectRetryInterval, Runnable onConnected) {
    this.channel = channel;
    this.connectRetryInterval = connectRetryInterval;
    this.onConnected = onConnected;
  }

  /** Starts to watch the channel and to make it connect. */
  void start() {
    try {
      // Asking for the state with requestConnection makes an idle channel connect, so that a
      // change of the state follows also if the connection is lost already.
      executor.execute(() -> watch(channel.getState(/* requestConnection= */ true)));
      var unused =
          executor.scheduleWithFixedDelay(
              this::connectIfNotConnected,
              connectRetryInterval.toMillis(),
              connectRetryInterval.toMillis(),
              MILLISECONDS);
    } catch (RejectedExecutionException e) {
      // The watcher was stopped already.
    }
  }

  /** Stops reporting, and stops making the channel connect. */
  void stop() {
    executor.shutdownNow();
  }

  /** Calls {@link #handOverStateChange} once the channel is no longer in {@code state}. */
  private void watch(ConnectivityState state) {
    channel.notifyWhenStateChanged(state, this::handOverStateChange);
  }

  /**
   * Hands a change of the state of the channel over to the thread of the watcher.
   *
   * <p>This is the one method that runs on a thread of the channel. With a direct executor that is
   * inside the channel, where a callback that blocks stops the channel and one that throws breaks
   * it for good. So it does nothing else, and it does not throw.
   */
  private void handOverStateChange() {
    try {
      executor.execute(this::onStateChanged);
    } catch (RejectedExecutionException e) {
      // The watcher was stopped, and the channel is no longer watched.
    }
  }

  /** Reports the channel if it is connected, and goes on watching it. */
  private void onStateChanged() {
    // A channel that lost its connection stays idle until it is asked to connect.
    ConnectivityState state = channel.getState(/* requestConnection= */ true);
    if (state == ConnectivityState.SHUTDOWN) {
      return;
    }
    if (state == ConnectivityState.READY) {
      onConnected.run();
    }
    watch(state);
  }

  /**
   * Makes the channel connect now if it is not connected.
   *
   * <p>After a failed attempt the channel waits before the next one, and gRPC makes that wait
   * longer each time, up to 2 minutes. {@link ManagedChannel#resetConnectBackoff} ends the wait,
   * and does nothing to a channel that is connecting. This runs at a fixed interval and not on a
   * change of the state of the channel: the channel may report no change between two failed
   * attempts.
   */
  private void connectIfNotConnected() {
    // Asking for the state with requestConnection also makes an idle channel connect.
    if (channel.getState(/* requestConnection= */ true) != ConnectivityState.READY) {
      channel.resetConnectBackoff();
    }
  }
}
