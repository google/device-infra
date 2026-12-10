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
import static java.util.concurrent.TimeUnit.MINUTES;
import static java.util.concurrent.TimeUnit.NANOSECONDS;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.flogger.FluentLogger;
import com.google.common.net.HostAndPort;
import com.google.devtools.mobileharness.shared.util.comm.dualconduit.proto.DualConduitProto.EstablishConduitRequest;
import com.google.devtools.mobileharness.shared.util.comm.dualconduit.proto.DualConduitProto.EstablishConduitRequest.ConduitType;
import com.google.devtools.mobileharness.shared.util.comm.dualconduit.proto.DualConduitProto.EstablishConduitRequest.Protocol;
import com.google.devtools.mobileharness.shared.util.comm.dualconduit.proto.DualConduitProto.EstablishSessionRequest;
import com.google.devtools.mobileharness.shared.util.comm.dualconduit.proto.DualConduitProto.EstablishSessionResponse;
import com.google.devtools.mobileharness.shared.util.comm.dualconduit.proto.DualConduitProto.TeardownSessionRequest;
import com.google.devtools.mobileharness.shared.util.comm.dualconduit.proto.DualConduitServiceGrpc;
import com.google.devtools.mobileharness.shared.util.concurrent.ThreadFactoryUtil;
import com.google.devtools.mobileharness.shared.util.system.ShutdownHookManager;
import com.google.devtools.mobileharness.shared.util.system.ShutdownHookManager.Priority;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.errorprone.annotations.concurrent.GuardedBy;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.ServerServiceDefinition;
import io.grpc.Status;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.annotation.Nullable;

/**
 * A decorator for {@link io.grpc.Server} that establishes a DualConduit to proxy the server.
 *
 * <p>The session is asked for when the server starts, and again each time the channel to the dialer
 * is connected again, because a dialer that was restarted has lost the session. A dialer that kept
 * running returns the session it has, if it keeps one session per server name (DualConduit 0.3.1
 * and later); an older dialer adds a session.
 *
 * <p>Example usage:
 *
 * <pre>{@code
 * Server grpcServer = ServerBuilder.forPort(0)
 *     .addService(myService)
 *     .build();
 * ManagedChannel channel = ChannelFactory.createChannel("dcon-dialer-address", executor);
 * new ReverseProxiedServer(
 *         grpcServer, channel, "my-server", "instance-id", "localhost")
 *     .startWithTeardown(() -> channel.shutdown());
 * }</pre>
 */
public class ReverseProxiedServer extends Server {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /**
   * The log line that is written each time the session was established again. Its text up to the
   * server name is meant to be matched in the log of the server by a tool that restarts the dialer,
   * to learn that the server gets its session back by itself. Do not change that part.
   */
  @VisibleForTesting
  static final String SESSION_REESTABLISHED_LOG_FORMAT =
      "DualConduit session re-established: server=%s, sessionId=%s";

  /** How long the dialer may take to answer a request for the session. */
  private static final Duration ESTABLISH_TIMEOUT = Duration.ofSeconds(30);

  /** How long to wait after a request for the session failed, before it is sent again. */
  private static final Duration REESTABLISH_RETRY_DELAY = Duration.ofSeconds(5);

  // The shutdown hook takes at most the drain timeout plus the teardown timeout, and then the
  // teardown callback. That is less than the 10 s that `docker stop` gives a container.

  /** How long the shutdown waits for a request for the session that is in flight. */
  private static final Duration SHUTDOWN_REQUEST_TIMEOUT = Duration.ofSeconds(3);

  /**
   * How long the shutdown waits for the active RPCs of the server. The wait for a request in flight
   * is part of this time.
   */
  private static final Duration SHUTDOWN_DRAIN_TIMEOUT = Duration.ofSeconds(5);

  /** How long the request that tears the session down may take. */
  private static final Duration TEARDOWN_TIMEOUT = Duration.ofSeconds(2);

  private final Server delegate;

  /** Sends the requests to the dialer. */
  private final DualConduitServiceGrpc.DualConduitServiceBlockingStub dialerStub;

  /** Watches the channel to the dialer that {@link #dialerStub} sends its requests on. */
  private final DialerChannelWatcher dialerChannelWatcher;

  private final String serverName;
  private final DualConduitProxyConfig dconConfig;
  private final Duration reestablishRetryDelay;

  /** Sends the requests that establish the session again. */
  private final ExecutorService reestablishExecutor =
      Executors.newSingleThreadExecutor(
          ThreadFactoryUtil.createThreadFactory(
              "reverse-proxied-server-session", /* daemon= */ true));

  /**
   * Released when the server stops asking for the session: at {@link #shutdown}, {@link
   * #shutdownNow} or the shutdown hook.
   */
  private final CountDownLatch stopped = new CountDownLatch(1);

  private final Object lock = new Object();

  /** Whether the channel was connected again after the last request for the session was sent. */
  @GuardedBy("lock")
  private boolean reconnected;

  /** Whether {@link #reestablishSession} runs or is about to run. */
  @GuardedBy("lock")
  private boolean reestablishing;

  /** The request for the session. {@link #start} creates it; it does not change afterwards. */
  private volatile EstablishSessionRequest establishSessionRequest;

  private volatile String sessionId;
  @Nullable private Runnable teardownCallback;

  /**
   * Constructs a new ReverseProxiedServer.
   *
   * <p>The server watches {@code channel} to ask for its session again. The channel must support
   * {@link ManagedChannel#getState}, {@link ManagedChannel#notifyWhenStateChanged} and {@link
   * ManagedChannel#resetConnectBackoff}, and its idle timeout must be turned off, as for the
   * channels of {@code ChannelFactory}: a channel that leaves the idle state counts as connected
   * again. The server keeps the channel connected, and makes it try to connect every 5 s while it
   * is not.
   *
   * @param delegate the actual gRPC server to be proxied
   * @param channel the externally created channel to the DualConduit dialer
   * @param serverName the name of the server registered in the DualConduit dialer
   * @param dconConfig the DualConduit proxy configuration
   */
  public ReverseProxiedServer(
      Server delegate,
      ManagedChannel channel,
      String serverName,
      DualConduitProxyConfig dconConfig) {
    this(
        delegate,
        channel,
        serverName,
        dconConfig,
        REESTABLISH_RETRY_DELAY,
        DialerChannelWatcher.CONNECT_RETRY_INTERVAL);
  }

  public ReverseProxiedServer(
      Server delegate,
      ManagedChannel channel,
      String serverName,
      String instanceId,
      String delegateHostname) {
    this(delegate, channel, serverName, DualConduitProxyConfig.of(instanceId, delegateHostname));
  }

  public ReverseProxiedServer(
      Server delegate,
      ManagedChannel channel,
      String serverName,
      String instanceId,
      String delegateHostname,
      int dconReverseConduitCount) {
    this(
        delegate,
        channel,
        serverName,
        DualConduitProxyConfig.of(instanceId, delegateHostname, dconReverseConduitCount));
  }

  /**
   * A constructor for tests, which set the time between two requests for the session and the time
   * between two attempts to connect.
   */
  @VisibleForTesting
  ReverseProxiedServer(
      Server delegate,
      ManagedChannel dialerChannel,
      String serverName,
      DualConduitProxyConfig dconConfig,
      Duration reestablishRetryDelay,
      Duration connectRetryInterval) {
    this.delegate = delegate;
    this.dialerStub = DualConduitServiceGrpc.newBlockingStub(dialerChannel);
    this.dialerChannelWatcher =
        new DialerChannelWatcher(dialerChannel, connectRetryInterval, this::onDialerConnected);
    this.serverName = serverName;
    this.dconConfig = dconConfig;
    this.reestablishRetryDelay = reestablishRetryDelay;
  }

  private void triggerTeardownCallback() {
    if (teardownCallback != null) {
      try {
        teardownCallback.run();
      } catch (RuntimeException e) {
        logger.atWarning().withCause(e).log("Failed to execute teardown callback");
      }
    }
  }

  @CanIgnoreReturnValue
  public Server startWithTeardown(Runnable teardownCallback) throws IOException {
    this.teardownCallback = teardownCallback;
    return start();
  }

  @CanIgnoreReturnValue
  @Override
  public Server start() throws IOException {
    delegate.start();
    logger.atInfo().log("Delegate server started, establishing session...");
    try {
      establishSessionRequest = createEstablishSessionRequest();
      EstablishSessionResponse response = establishSession();
      this.sessionId = response.getSessionId();
      logger.atInfo().log(
          "Session established, sessionId: %s, and service is provided at serviceLocator: %s",
          sessionId,
          response.getEstablishConduitResponsesList().isEmpty()
              ? "unknown"
              : response.getEstablishConduitResponses(0).getServiceLocator());
    } catch (RuntimeException e) {
      delegate.shutdown();
      triggerTeardownCallback();
      throw new IOException("Failed to establish session", e);
    }
    // The session is only torn down via a shutdown hook because in our deviceinfra use cases,
    // the lifecycle of the proxied server is expected to be the same as the server process.
    // The hook runs before the hooks that stop the application, so that the server can still
    // finish its active RPCs.
    ShutdownHookManager.getInstance()
        .addShutdownHook(
            this::shutdownAndTearDownSession,
            "teardown-reverse-proxied-server-session",
            Priority.TRAFFIC);
    // Does nothing if the server has stopped asking already.
    dialerChannelWatcher.start();
    return this;
  }

  /**
   * Creates the request for a session of reverse gRPC conduits to the delegate server. The delegate
   * server must have started, so that its port is known.
   */
  private EstablishSessionRequest createEstablishSessionRequest() {
    return EstablishSessionRequest.newBuilder()
        .setEstablishConduitRequest(
            EstablishConduitRequest.newBuilder()
                .setType(ConduitType.CONDUIT_TYPE_REVERSE)
                .setProtocol(Protocol.PROTOCOL_GRPC)
                // Deprecated. The auto_reconnect of the session, below, is the one in use.
                .setAutoReconnect(false)
                .setServerName(serverName)
                .setInstanceId(dconConfig.dconInstanceId())
                .setDestinationEndpoint(
                    HostAndPort.fromParts(dconConfig.dconHostname(), delegate.getPort())
                        .toString()))
        .setReverseConduitCount(dconConfig.dconReverseConduitCount())
        .setAutoReconnect(true)
        .build();
  }

  /** Sends the request for the session. The dialer has {@link #ESTABLISH_TIMEOUT} to answer. */
  private EstablishSessionResponse establishSession() {
    return dialerStub
        .withDeadlineAfter(ESTABLISH_TIMEOUT)
        .establishSession(establishSessionRequest);
  }

  /**
   * Notes that the session has to be asked for again, because the channel to the dialer is
   * connected again and its dialer may be a new one that has no session.
   *
   * <p>{@link #dialerChannelWatcher} calls this on its thread and does nothing else meanwhile, so
   * this does not block. The watcher may call it once more after it was stopped; a server that has
   * stopped asking ignores the call.
   */
  @VisibleForTesting
  void onDialerConnected() {
    synchronized (lock) {
      if (stopped.getCount() == 0) {
        return;
      }
      reconnected = true;
      if (!reestablishing) {
        reestablishing = true;
        // The request blocks, so it is not sent from this thread.
        reestablishExecutor.execute(this::reestablishSession);
      }
    }
  }

  /**
   * Sends the request for the session until one that was sent after the last reconnect has
   * succeeded, or until the server stops asking.
   *
   * <p>A reconnect during a request leads to one more request, because the request may have reached
   * the dialer of before. Several reconnects while a request keeps failing lead to one request that
   * succeeds, not to one for each.
   */
  private void reestablishSession() {
    while (true) {
      synchronized (lock) {
        if (!reconnected || stopped.getCount() == 0) {
          reestablishing = false;
          return;
        }
        reconnected = false;
      }
      try {
        EstablishSessionResponse response = establishSession();
        sessionId = response.getSessionId();
        logger.atInfo().log(SESSION_REESTABLISHED_LOG_FORMAT, serverName, response.getSessionId());
        continue;
      } catch (RuntimeException e) {
        // A request that the shutdown cancelled is not sent again.
        if (stopped.getCount() > 0) {
          logger.atWarning().atMostEvery(1, MINUTES).withCause(e).log(
              "Failed to re-establish the session of server %s; the request is sent again every"
                  + " %s ms",
              serverName, reestablishRetryDelay.toMillis());
        }
      }
      synchronized (lock) {
        // The request failed, so the session is still to be asked for.
        reconnected = true;
      }
      try {
        // Returns at once when the server stops asking.
        var unused = stopped.await(reestablishRetryDelay.toMillis(), MILLISECONDS);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        synchronized (lock) {
          reestablishing = false;
        }
        return;
      }
    }
  }

  /**
   * Stops asking for the session, and stops making the channel connect. A request that is in flight
   * is not interrupted here: the dialer may already have created its session, and the server has to
   * learn the ID of that session to tear it down. The shutdown hook cancels a request that takes
   * too long.
   */
  private void stopReestablishing() {
    synchronized (lock) {
      stopped.countDown();
      reestablishExecutor.shutdown();
    }
    dialerChannelWatcher.stop();
  }

  /**
   * Stops asking for the session, shuts the server down and waits for its active RPCs, and then
   * tears the session down. The server is forced down if its RPCs do not end in time.
   */
  @VisibleForTesting
  void shutdownAndTearDownSession() {
    long drainEndNanos = System.nanoTime() + SHUTDOWN_DRAIN_TIMEOUT.toNanos();
    stopReestablishing();
    delegate.shutdown();
    boolean interrupted = false;
    boolean requestEnded = false;
    try {
      // The session that a request in flight creates is the one to tear down.
      requestEnded =
          reestablishExecutor.awaitTermination(SHUTDOWN_REQUEST_TIMEOUT.toNanos(), NANOSECONDS);
    } catch (InterruptedException e) {
      interrupted = true;
    }
    if (!requestEnded) {
      // The request is given up. Cancelling it makes the dialer drop it, and lets the channel
      // close without waiting for it.
      logger.atWarning().log(
          "A request for the session of server %s has not ended and is cancelled. A session that"
              + " the dialer has already created for it is not torn down.",
          serverName);
      reestablishExecutor.shutdownNow();
    }
    try {
      // Wait for active RPCs to drain before closing conduit transport.
      if (!delegate.awaitTermination(drainEndNanos - System.nanoTime(), NANOSECONDS)) {
        delegate.shutdownNow();
      }
    } catch (InterruptedException e) {
      logger.atWarning().withCause(e).log(
          "Interrupted while waiting for delegate server termination");
      interrupted = true;
      delegate.shutdownNow();
    }
    String sessionId = this.sessionId;
    if (sessionId != null) {
      try {
        logger.atInfo().log("Tearing down session %s", sessionId);
        var unused =
            dialerStub
                .withDeadlineAfter(TEARDOWN_TIMEOUT)
                .teardownSession(
                    TeardownSessionRequest.newBuilder().setSessionId(sessionId).build());
      } catch (RuntimeException e) {
        if (Status.fromThrowable(e).getCode() == Status.Code.NOT_FOUND) {
          // The dialer was restarted, or it has replaced the session.
          logger.atInfo().log("Session %s is already gone from the dialer", sessionId);
        } else {
          logger.atWarning().withCause(e).log("Failed to teardown session %s", sessionId);
        }
      }
    }
    triggerTeardownCallback();
    if (interrupted) {
      Thread.currentThread().interrupt();
    }
  }

  /**
   * Shuts the server down, and stops asking for the session. The session is torn down by the
   * shutdown hook only.
   */
  @CanIgnoreReturnValue
  @Override
  public Server shutdown() {
    stopReestablishing();
    delegate.shutdown();
    return this;
  }

  /**
   * Shuts the server down now, and stops asking for the session. The session is torn down by the
   * shutdown hook only.
   */
  @CanIgnoreReturnValue
  @Override
  public Server shutdownNow() {
    stopReestablishing();
    delegate.shutdownNow();
    return this;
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
  public void awaitTermination() throws InterruptedException {
    delegate.awaitTermination();
  }

  @Override
  public boolean awaitTermination(long timeout, TimeUnit unit) throws InterruptedException {
    return delegate.awaitTermination(timeout, unit);
  }

  @Override
  public int getPort() {
    return delegate.getPort();
  }

  @Override
  public List<ServerServiceDefinition> getServices() {
    return delegate.getServices();
  }

  @Override
  public List<ServerServiceDefinition> getImmutableServices() {
    return delegate.getImmutableServices();
  }
}
