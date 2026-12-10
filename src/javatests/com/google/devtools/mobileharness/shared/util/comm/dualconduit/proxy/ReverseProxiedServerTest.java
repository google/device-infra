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
import static com.google.common.util.concurrent.Uninterruptibles.awaitUninterruptibly;
import static java.util.concurrent.TimeUnit.MILLISECONDS;
import static java.util.concurrent.TimeUnit.NANOSECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.devtools.mobileharness.shared.util.comm.dualconduit.proto.DualConduitProto.EstablishConduitRequest;
import com.google.devtools.mobileharness.shared.util.comm.dualconduit.proto.DualConduitProto.EstablishConduitRequest.ConduitType;
import com.google.devtools.mobileharness.shared.util.comm.dualconduit.proto.DualConduitProto.EstablishConduitRequest.Protocol;
import com.google.devtools.mobileharness.shared.util.comm.dualconduit.proto.DualConduitProto.EstablishSessionRequest;
import com.google.devtools.mobileharness.shared.util.comm.dualconduit.proto.DualConduitProto.EstablishSessionResponse;
import com.google.devtools.mobileharness.shared.util.comm.dualconduit.proto.DualConduitProto.TeardownSessionRequest;
import com.google.devtools.mobileharness.shared.util.comm.dualconduit.proto.DualConduitProto.TeardownSessionResponse;
import com.google.devtools.mobileharness.shared.util.comm.dualconduit.proto.DualConduitServiceGrpc;
import com.google.devtools.mobileharness.shared.util.junit.rule.CaptureLogs;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import io.grpc.Context;
import io.grpc.Deadline;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class ReverseProxiedServerTest {

  private static final DualConduitProxyConfig CONFIG =
      DualConduitProxyConfig.of("localhost", "backend");

  /** The log line of a session that was established again, without the session ID. */
  private static final String REESTABLISHED_LOG =
      "DualConduit session re-established: server=my-server, sessionId=";

  @Rule public final MockitoRule mockito = MockitoJUnit.rule();
  @Rule public final CaptureLogs captureLogs = new CaptureLogs();

  @Mock private Server delegate;

  private final FakeDialer fakeDialer = new FakeDialer();
  private final String dialerName = InProcessServerBuilder.generateName();
  private Server dialer;
  private ManagedChannel dialerChannel;

  private ReverseProxiedServer proxyServer;

  @After
  public void tearDown() {
    // Ends a request for the session that a test has left in flight or failing.
    fakeDialer.establishGate.countDown();
    var unused = proxyServer.shutdownNow();
    dialerChannel.shutdownNow();
    dialer.shutdownNow();
  }

  @Test
  public void start_success() throws Exception {
    proxyServer = createServer(createDialerChannel());

    var unused = proxyServer.start();

    verify(delegate).start();
    assertThat(fakeDialer.establishRequests.poll(10, SECONDS))
        .isEqualTo(establishSessionRequest("backend:50051"));
    // The dialer has 30 s to answer.
    Deadline deadline = fakeDialer.lastEstablishContext.getDeadline();
    assertThat(deadline).isNotNull();
    assertThat(deadline.timeRemaining(MILLISECONDS)).isAtMost(30_000L);
    assertThat(deadline.timeRemaining(MILLISECONDS)).isAtLeast(15_000L);
  }

  @Test
  public void start_withIpv6Backend_formatsBracketedEndpoint() throws Exception {
    proxyServer =
        createServer(createDialerChannel(), DualConduitProxyConfig.of("localhost", "2001:db8::1"));

    var unused = proxyServer.start();

    assertThat(fakeDialer.establishRequests.poll(10, SECONDS))
        .isEqualTo(establishSessionRequest("[2001:db8::1]:50051"));
  }

  @Test
  public void start_establishConduitFailed_shutdownDelegateAndTriggerCallbacks() throws Exception {
    proxyServer = createServer(createDialerChannel());
    fakeDialer.failingEstablishRequests.set(1);

    AtomicBoolean callbackCalled = new AtomicBoolean(false);

    assertThrows(
        IOException.class, () -> proxyServer.startWithTeardown(() -> callbackCalled.set(true)));

    verify(delegate).start();
    verify(delegate).shutdown();
    assertThat(callbackCalled.get()).isTrue();
  }

  @Test
  public void start_sendsOneRequestAndWritesNoReestablishedLog() throws Exception {
    proxyServer = createServer(createDialerChannel());

    var unused = proxyServer.start();

    waitForUnwantedRequests();
    assertThat(fakeDialer.establishRequestCount.get()).isEqualTo(1);
    assertThat(captureLogs.getLogs()).doesNotContain("re-established");
  }

  @Test
  public void dialerRestarted_establishesSessionAgain() throws Exception {
    proxyServer = createServer(createDialerChannel());
    var unused = proxyServer.start();
    EstablishSessionRequest firstRequest = fakeDialer.establishRequests.poll(10, SECONDS);
    assertThat(firstRequest).isNotNull();

    restartDialer();

    assertThat(fakeDialer.establishRequests.poll(10, SECONDS)).isEqualTo(firstRequest);
    waitForLog(REESTABLISHED_LOG + "session-2");
    // The session of the new dialer is the one that is torn down.
    proxyServer.shutdownAndTearDownSession();
    assertThat(fakeDialer.teardownRequests.poll(10, SECONDS))
        .isEqualTo(TeardownSessionRequest.newBuilder().setSessionId("session-2").build());
  }

  @Test
  public void dialerRestartedTwice_establishesSessionEachTime() throws Exception {
    proxyServer = createServer(createDialerChannel());
    var unused = proxyServer.start();

    restartDialer();
    waitForLog(REESTABLISHED_LOG + "session-2");
    restartDialer();
    waitForLog(REESTABLISHED_LOG + "session-3");

    proxyServer.shutdownAndTearDownSession();
    assertThat(fakeDialer.teardownRequests.poll(10, SECONDS))
        .isEqualTo(TeardownSessionRequest.newBuilder().setSessionId("session-3").build());
  }

  @Test
  public void dialerRestarted_requestFails_sendsRequestAgain() throws Exception {
    proxyServer = createServer(createDialerChannel());
    var unused = proxyServer.start();
    fakeDialer.failingEstablishRequests.set(1);

    restartDialer();

    waitForLog(REESTABLISHED_LOG + "session-2");
    // The request at the start, the one that failed and the one that succeeded.
    assertThat(fakeDialer.establishRequestCount.get()).isEqualTo(3);
    // The request that failed has not written the line.
    assertThat(countInLogs(REESTABLISHED_LOG)).isEqualTo(1);
  }

  @Test
  public void reconnectsWhileRequestKeepsFailing_establishesOneSession() throws Exception {
    FakeStateChannel channel = new FakeStateChannel(createDialerChannel());
    proxyServer = createServer(channel);
    var unused = proxyServer.start();
    fakeDialer.failingEstablishRequests.set(Integer.MAX_VALUE);
    channel.reconnect();
    waitForEstablishRequests(2);

    channel.reconnect();
    // The second reconnect has been reported.
    channel.awaitWatched();
    // Two more requests, so that the second of them was sent after the second reconnect.
    waitForEstablishRequests(fakeDialer.establishRequestCount.get() + 2);
    fakeDialer.failingEstablishRequests.set(0);

    waitForLog(REESTABLISHED_LOG + "session-2");
    waitForUnwantedRequests();
    assertThat(fakeDialer.sessionCount.get()).isEqualTo(2);
    assertThat(countInLogs(REESTABLISHED_LOG)).isEqualTo(1);
  }

  @Test
  public void reconnectDuringRequest_sendsOneMoreRequest() throws Exception {
    FakeStateChannel channel = new FakeStateChannel(createDialerChannel());
    proxyServer = createServer(channel);
    var unused = proxyServer.start();
    fakeDialer.establishGate = new CountDownLatch(1);
    channel.reconnect();
    waitForEstablishRequests(2);

    // The request in flight may have reached the dialer of before.
    channel.reconnect();
    // The reconnect has been reported, while the request is still in flight.
    channel.awaitWatched();
    fakeDialer.establishGate.countDown();

    waitForLog(REESTABLISHED_LOG + "session-3");
    waitForUnwantedRequests();
    // The request at the start, the one in flight and one more for the reconnect during it.
    assertThat(fakeDialer.establishRequestCount.get()).isEqualTo(3);
    assertThat(countInLogs(REESTABLISHED_LOG)).isEqualTo(2);
  }

  @Test
  public void shutdown_stopsMakingChannelConnect() throws Exception {
    FakeStateChannel channel = new FakeStateChannel(createDialerChannel());
    proxyServer = createServer(channel);
    var unused = proxyServer.start();
    channel.disconnect();
    channel.waitForConnectBackoffResets(2);

    unused = proxyServer.shutdown();

    channel.assertNoMoreConnectBackoffResets();
  }

  @Test
  public void shutdownHook_stopsMakingChannelConnect() throws Exception {
    FakeStateChannel channel = new FakeStateChannel(createDialerChannel());
    proxyServer = createServer(channel);
    var unused = proxyServer.start();
    channel.disconnect();
    channel.waitForConnectBackoffResets(2);

    proxyServer.shutdownAndTearDownSession();

    channel.assertNoMoreConnectBackoffResets();
  }

  @Test
  public void shutdown_stopsAskingForSession() throws Exception {
    FakeStateChannel channel = new FakeStateChannel(createDialerChannel());
    proxyServer = createServer(channel);
    var unused = proxyServer.start();
    // Otherwise the shutdown may come before the channel is watched at all.
    channel.awaitWatched();

    unused = proxyServer.shutdown();
    channel.reconnect();

    waitForUnwantedRequests();
    assertThat(fakeDialer.establishRequestCount.get()).isEqualTo(1);
  }

  @Test
  public void reportAfterShutdown_isIgnored() throws Exception {
    proxyServer = createServer(createDialerChannel());
    var unused = proxyServer.start();
    unused = proxyServer.shutdown();

    // The watcher may report once more after it was stopped.
    proxyServer.onDialerConnected();

    waitForUnwantedRequests();
    assertThat(fakeDialer.establishRequestCount.get()).isEqualTo(1);
  }

  @Test
  public void shutdownHook_whileRequestKeepsFailing_stopsSendingRequests() throws Exception {
    FakeStateChannel channel = new FakeStateChannel(createDialerChannel());
    proxyServer = createServer(channel);
    var unused = proxyServer.start();
    fakeDialer.failingEstablishRequests.set(Integer.MAX_VALUE);
    channel.reconnect();
    // The request is sent again and again.
    waitForEstablishRequests(4);

    proxyServer.shutdownAndTearDownSession();

    int requestCount = fakeDialer.establishRequestCount.get();
    waitForUnwantedRequests();
    assertThat(fakeDialer.establishRequestCount.get()).isEqualTo(requestCount);
    assertThat(fakeDialer.teardownRequests.poll(10, SECONDS))
        .isEqualTo(TeardownSessionRequest.newBuilder().setSessionId("session-1").build());
  }

  @Test
  public void shutdownHook_requestInFlight_tearsDownItsSession() throws Exception {
    FakeStateChannel channel = new FakeStateChannel(createDialerChannel());
    proxyServer = createServer(channel);
    var unused = proxyServer.start();
    fakeDialer.establishGate = new CountDownLatch(1);
    channel.reconnect();
    waitForEstablishRequests(2);

    Thread shutdownHook = new Thread(proxyServer::shutdownAndTearDownSession);
    shutdownHook.start();
    // The hook has begun and waits for the request, which the dialer answers only now.
    verify(delegate, timeout(10_000)).shutdown();
    fakeDialer.establishGate.countDown();
    shutdownHook.join(10_000);

    assertThat(fakeDialer.teardownRequests.poll(10, SECONDS))
        .isEqualTo(TeardownSessionRequest.newBuilder().setSessionId("session-2").build());
  }

  @Test
  public void shutdownHook_requestDoesNotEnd_cancelsIt() throws Exception {
    FakeStateChannel channel = new FakeStateChannel(createDialerChannel());
    proxyServer = createServer(channel);
    var unused = proxyServer.start();
    // The dialer does not answer the next request.
    fakeDialer.establishGate = new CountDownLatch(1);
    channel.reconnect();
    waitForEstablishRequests(2);

    proxyServer.shutdownAndTearDownSession();

    // The dialer sees that the caller gave the request up.
    for (int i = 0; i < 1000 && !fakeDialer.lastEstablishContext.isCancelled(); i++) {
      Sleeper.defaultSleeper().sleep(Duration.ofMillis(10));
    }
    assertThat(fakeDialer.lastEstablishContext.isCancelled()).isTrue();
    assertThat(fakeDialer.teardownRequests.poll(10, SECONDS))
        .isEqualTo(TeardownSessionRequest.newBuilder().setSessionId("session-1").build());
    assertThat(captureLogs.getLogs()).doesNotContain("the request is sent again");
  }

  @Test
  public void shutdownHook_shutsDelegateDownThenTearsSessionDown() throws Exception {
    proxyServer = createServer(createDialerChannel());
    var unused = proxyServer.start();
    AtomicBoolean tornDownBeforeDelegateEnded = new AtomicBoolean();
    when(delegate.awaitTermination(anyLong(), any()))
        .thenAnswer(invocation -> {
          tornDownBeforeDelegateEnded.set(!fakeDialer.teardownRequests.isEmpty());
          return true;
        });

    proxyServer.shutdownAndTearDownSession();

    InOrder inOrder = inOrder(delegate);
    inOrder.verify(delegate).shutdown();
    inOrder.verify(delegate).awaitTermination(anyLong(), eq(NANOSECONDS));
    verify(delegate, never()).shutdownNow();
    assertThat(tornDownBeforeDelegateEnded.get()).isFalse();
    assertThat(fakeDialer.teardownRequests.poll())
        .isEqualTo(TeardownSessionRequest.newBuilder().setSessionId("session-1").build());
    // The dialer has 2 s to answer.
    Deadline deadline = fakeDialer.lastTeardownContext.getDeadline();
    assertThat(deadline).isNotNull();
    assertThat(deadline.timeRemaining(MILLISECONDS)).isAtMost(2_000L);
  }

  @Test
  public void shutdownHook_activeRpcsDoNotEnd_forcesDelegateDown() throws Exception {
    proxyServer = createServer(createDialerChannel());
    var unused = proxyServer.start();
    when(delegate.awaitTermination(anyLong(), any())).thenReturn(false);
    AtomicBoolean tornDownBeforeDelegateForcedDown = new AtomicBoolean();
    when(delegate.shutdownNow())
        .thenAnswer(invocation -> {
          tornDownBeforeDelegateForcedDown.set(!fakeDialer.teardownRequests.isEmpty());
          return delegate;
        });

    proxyServer.shutdownAndTearDownSession();

    InOrder inOrder = inOrder(delegate);
    inOrder.verify(delegate).awaitTermination(anyLong(), eq(NANOSECONDS));
    inOrder.verify(delegate).shutdownNow();
    assertThat(tornDownBeforeDelegateForcedDown.get()).isFalse();
    assertThat(fakeDialer.teardownRequests.poll())
        .isEqualTo(TeardownSessionRequest.newBuilder().setSessionId("session-1").build());
  }

  @Test
  public void shutdownHook_sessionNotFound_isNotAFailure() throws Exception {
    proxyServer = createServer(createDialerChannel());
    AtomicBoolean callbackCalled = new AtomicBoolean(false);
    var unused = proxyServer.startWithTeardown(() -> callbackCalled.set(true));
    fakeDialer.teardownStatus = Status.NOT_FOUND;

    proxyServer.shutdownAndTearDownSession();

    assertThat(captureLogs.getLogs()).contains("Session session-1 is already gone from the dialer");
    assertThat(callbackCalled.get()).isTrue();
  }

  /** Starts {@link #fakeDialer} and returns a channel to it. */
  private ManagedChannel createDialerChannel() throws IOException {
    startDialer();
    dialerChannel = InProcessChannelBuilder.forName(dialerName).build();
    return dialerChannel;
  }

  /**
   * Creates a server that watches {@code channel}, sends a failed request again at once, and makes
   * a channel that is not connected connect every 10 ms.
   */
  private ReverseProxiedServer createServer(ManagedChannel channel) throws IOException {
    return createServer(channel, CONFIG);
  }

  private ReverseProxiedServer createServer(ManagedChannel channel, DualConduitProxyConfig config)
      throws IOException {
    when(delegate.start()).thenReturn(delegate);
    when(delegate.getPort()).thenReturn(50051);
    return new ReverseProxiedServer(
        delegate,
        channel,
        "my-server",
        config,
        /* reestablishRetryDelay= */ Duration.ofMillis(10),
        /* connectRetryInterval= */ Duration.ofMillis(10));
  }

  /**
   * The complete request for the session that a server sends whose config has the instance ID and
   * the conduit count of {@link #CONFIG}.
   */
  private static EstablishSessionRequest establishSessionRequest(String destinationEndpoint) {
    return EstablishSessionRequest.newBuilder()
        .setEstablishConduitRequest(
            EstablishConduitRequest.newBuilder()
                .setType(ConduitType.CONDUIT_TYPE_REVERSE)
                .setProtocol(Protocol.PROTOCOL_GRPC)
                .setAutoReconnect(false)
                .setServerName("my-server")
                .setInstanceId("localhost")
                .setDestinationEndpoint(destinationEndpoint))
        .setReverseConduitCount(1)
        .setAutoReconnect(true)
        .build();
  }

  private void startDialer() throws IOException {
    dialer = InProcessServerBuilder.forName(dialerName).addService(fakeDialer).build().start();
  }

  /** Stops the dialer and starts a new one. The server makes the channel connect to it. */
  private void restartDialer() throws IOException, InterruptedException {
    dialer.shutdownNow().awaitTermination();
    startDialer();
  }

  private void waitForLog(String text) throws InterruptedException {
    for (int i = 0; i < 1000 && !captureLogs.getLogs().contains(text); i++) {
      Sleeper.defaultSleeper().sleep(Duration.ofMillis(10));
    }
    assertThat(captureLogs.getLogs()).contains(text);
  }

  private void waitForEstablishRequests(int count) throws InterruptedException {
    for (int i = 0; i < 1000 && fakeDialer.establishRequestCount.get() < count; i++) {
      Sleeper.defaultSleeper().sleep(Duration.ofMillis(10));
    }
    assertThat(fakeDialer.establishRequestCount.get()).isAtLeast(count);
  }

  /** Gives a request that must not be sent the time to reach the dialer. */
  private static void waitForUnwantedRequests() throws InterruptedException {
    Sleeper.defaultSleeper().sleep(Duration.ofMillis(300));
  }

  private int countInLogs(String text) {
    return captureLogs.getLogs().split(text, -1).length - 1;
  }

  /** A dialer that records its requests. Its sessions are named session-1, session-2, ... */
  private static final class FakeDialer extends DualConduitServiceGrpc.DualConduitServiceImplBase {

    final BlockingQueue<EstablishSessionRequest> establishRequests = new LinkedBlockingQueue<>();
    final BlockingQueue<TeardownSessionRequest> teardownRequests = new LinkedBlockingQueue<>();
    final AtomicInteger establishRequestCount = new AtomicInteger();

    /** How many sessions were created. */
    final AtomicInteger sessionCount = new AtomicInteger();

    /** How many of the next EstablishSession requests fail. */
    final AtomicInteger failingEstablishRequests = new AtomicInteger();

    /** An EstablishSession request is answered only once this is released. */
    volatile CountDownLatch establishGate = new CountDownLatch(0);

    /** The context of the last EstablishSession request, which is cancelled with the request. */
    volatile Context lastEstablishContext;

    /** The context of the last TeardownSession request. */
    volatile Context lastTeardownContext;

    /** What a TeardownSession request returns. */
    volatile Status teardownStatus = Status.OK;

    @Override
    public void establishSession(
        EstablishSessionRequest request,
        StreamObserver<EstablishSessionResponse> responseObserver) {
      lastEstablishContext = Context.current();
      establishRequests.add(request);
      establishRequestCount.incrementAndGet();
      awaitUninterruptibly(establishGate);
      if (failingEstablishRequests.getAndUpdate(count -> Math.max(count - 1, 0)) > 0) {
        responseObserver.onError(Status.UNAVAILABLE.asRuntimeException());
        return;
      }
      responseObserver.onNext(
          EstablishSessionResponse.newBuilder()
              .setSessionId("session-" + sessionCount.incrementAndGet())
              .build());
      responseObserver.onCompleted();
    }

    @Override
    public void teardownSession(
        TeardownSessionRequest request, StreamObserver<TeardownSessionResponse> responseObserver) {
      lastTeardownContext = Context.current();
      teardownRequests.add(request);
      if (!teardownStatus.isOk()) {
        responseObserver.onError(teardownStatus.asRuntimeException());
        return;
      }
      responseObserver.onNext(TeardownSessionResponse.getDefaultInstance());
      responseObserver.onCompleted();
    }
  }
}
