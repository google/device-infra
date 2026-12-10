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
import static org.mockito.Mockito.verifyNoInteractions;

import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import io.grpc.ConnectivityState;
import io.grpc.ManagedChannel;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class DialerChannelWatcherTest {

  /** An interval so long that the watcher makes no attempt to connect during a test. */
  private static final Duration NO_CONNECT_ATTEMPTS = Duration.ofHours(1);

  @Rule public final MockitoRule mockito = MockitoJUnit.rule();

  /**
   * The channel that the calls on {@link #channel} would go to. The watcher must leave it alone: it
   * sends no RPC, and it does not shut the channel down.
   */
  @Mock private ManagedChannel unusedChannel;

  /** How often the watcher has reported that the channel is connected again. */
  private final AtomicInteger connectedCount = new AtomicInteger();

  /** The thread of the last report. */
  private volatile Thread connectedThread;

  private FakeStateChannel channel;
  private DialerChannelWatcher watcher;

  @Before
  public void setUp() {
    channel = new FakeStateChannel(unusedChannel);
    // The watcher makes a channel that is not connected connect every 10 ms.
    watcher = createWatcher(Duration.ofMillis(10));
  }

  @After
  public void tearDown() {
    watcher.stop();
    verifyNoInteractions(unusedChannel);
  }

  @Test
  public void start_channelConnected_doesNotReport() throws Exception {
    watcher.start();

    channel.awaitWatched();
    assertThat(connectedCount.get()).isEqualTo(0);
  }

  @Test
  public void stateChanges_reportsEachChangeToReady() throws Exception {
    watcher.start();
    channel.awaitWatched();

    channel.setState(ConnectivityState.IDLE);
    channel.awaitWatched();
    assertThat(connectedCount.get()).isEqualTo(0);
    channel.setState(ConnectivityState.READY);
    channel.awaitWatched();
    assertThat(connectedCount.get()).isEqualTo(1);

    channel.setState(ConnectivityState.TRANSIENT_FAILURE);
    channel.awaitWatched();
    channel.setState(ConnectivityState.CONNECTING);
    channel.awaitWatched();
    assertThat(connectedCount.get()).isEqualTo(1);
    channel.setState(ConnectivityState.READY);
    channel.awaitWatched();
    assertThat(connectedCount.get()).isEqualTo(2);
  }

  @Test
  public void onConnected_runsOnThreadOfWatcher() throws Exception {
    watcher.start();

    // This thread changes the state, so the callback of the channel runs on it.
    channel.reconnect();
    channel.awaitWatched();

    assertThat(connectedThread).isNotNull();
    assertThat(connectedThread).isNotSameInstanceAs(Thread.currentThread());
  }

  @Test
  public void channelNotConnected_makesItConnectAgainAndAgain() throws Exception {
    watcher.start();
    // A channel that is connected is left alone.
    Sleeper.defaultSleeper().sleep(Duration.ofMillis(300));
    assertThat(channel.connectBackoffResetCount.get()).isEqualTo(0);

    channel.disconnect();

    // The state of the channel does not change anymore, and it is still made to connect.
    channel.waitForConnectBackoffResets(5);
  }

  @Test
  public void stop_stopsReportingAndCallingChannel() throws Exception {
    watcher = createWatcher(NO_CONNECT_ATTEMPTS);
    watcher.start();
    channel.awaitWatched();

    watcher.stop();
    // A second stop does nothing.
    watcher.stop();
    int getStateCount = channel.getStateCount.get();
    int notifyWhenStateChangedCount = channel.notifyWhenStateChangedCount.get();
    // The callback that is still registered runs on this thread. It must not throw.
    channel.setState(ConnectivityState.IDLE);
    channel.setState(ConnectivityState.READY);

    assertThat(connectedCount.get()).isEqualTo(0);
    assertThat(channel.getStateCount.get()).isEqualTo(getStateCount);
    assertThat(channel.notifyWhenStateChangedCount.get()).isEqualTo(notifyWhenStateChangedCount);
  }

  @Test
  public void stop_stopsMakingChannelConnect() throws Exception {
    watcher.start();
    channel.disconnect();
    channel.waitForConnectBackoffResets(2);

    watcher.stop();

    channel.assertNoMoreConnectBackoffResets();
  }

  @Test
  public void startAfterStop_doesNothing() {
    watcher.stop();

    watcher.start();

    assertThat(channel.getStateCount.get()).isEqualTo(0);
    assertThat(channel.notifyWhenStateChangedCount.get()).isEqualTo(0);
  }

  @Test
  public void channelShutDown_isNoLongerWatched() throws Exception {
    // Without attempts to connect, only the handling of a change asks for the state.
    watcher = createWatcher(NO_CONNECT_ATTEMPTS);
    watcher.start();
    channel.awaitWatched();
    int getStateCount = channel.getStateCount.get();
    int notifyWhenStateChangedCount = channel.notifyWhenStateChangedCount.get();

    channel.setState(ConnectivityState.SHUTDOWN);
    // The watcher has seen that the channel is shut down.
    channel.waitForGetStateCalls(getStateCount + 1);

    // It does not register again. There is nothing to wait for, so give it the time to do so.
    Sleeper.defaultSleeper().sleep(Duration.ofMillis(300));
    assertThat(channel.notifyWhenStateChangedCount.get()).isEqualTo(notifyWhenStateChangedCount);
    assertThat(connectedCount.get()).isEqualTo(0);
  }

  private DialerChannelWatcher createWatcher(Duration connectRetryInterval) {
    return new DialerChannelWatcher(channel, connectRetryInterval, this::onConnected);
  }

  private void onConnected() {
    connectedThread = Thread.currentThread();
    connectedCount.incrementAndGet();
  }
}
