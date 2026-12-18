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

package com.google.devtools.mobileharness.infra.ats.server;

import static com.google.common.base.Preconditions.checkState;
import static java.util.concurrent.TimeUnit.SECONDS;

import com.google.common.collect.ImmutableMap;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.infra.ats.server.AtsServerModule.Config;
import com.google.devtools.mobileharness.infra.ats.server.rpc.service.AtsSettingsServiceImpl;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import com.google.devtools.mobileharness.shared.util.flags.core.FlagsManager;
import com.google.inject.Guice;
import com.google.inject.Injector;
import io.grpc.Server;
import io.grpc.netty.NettyServerBuilder;
import io.grpc.protobuf.services.ProtoReflectionServiceV1;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import javax.annotation.concurrent.GuardedBy;
import javax.inject.Inject;

/**
 * Standalone Java gRPC backend binary exposing {@code AtsSettingsService} (transcoded via Envoy
 * under {@code /ats/v1/}).
 */
public final class AtsServer implements AutoCloseable {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private final Config config;
  private final AtsSettingsServiceImpl settingsService;
  private final Object lock = new Object();

  @GuardedBy("lock")
  private Server publicServer;

  @GuardedBy("lock")
  private boolean closed;

  @Inject
  AtsServer(Config config, AtsSettingsServiceImpl settingsService) {
    this.config = config;
    this.settingsService = settingsService;
  }

  /** Binds the gRPC server on loopback {@code publicPort}. */
  public void start(int publicPort) throws IOException {
    int boundPort;
    synchronized (lock) {
      checkState(!closed, "AtsServer has already been closed");
      checkState(publicServer == null, "AtsServer has already been started");
      Server started =
          NettyServerBuilder.forAddress(
                  new InetSocketAddress(InetAddress.getLoopbackAddress(), publicPort))
              .addService(settingsService)
              .addService(ProtoReflectionServiceV1.newInstance())
              .build()
              .start();
      publicServer = started;
      boundPort = started.getPort();
    }

    logger.atInfo().log(
        "AtsServer started: public gRPC port=%d, inMemory=%s",
        boundPort, config.useInMemoryStore());
  }

  /** Returns the bound public gRPC port, or {@code -1} if the server is not running. */
  public int getPublicPort() {
    synchronized (lock) {
      return publicServer == null ? -1 : publicServer.getPort();
    }
  }

  /** Blocks until the public gRPC server terminates. */
  public void awaitTermination() throws InterruptedException {
    Server server;
    synchronized (lock) {
      server = publicServer;
    }
    if (server != null) {
      server.awaitTermination();
    }
  }

  @Override
  public void close() {
    Server serverToStop;
    synchronized (lock) {
      if (closed) {
        return;
      }
      closed = true;
      serverToStop = publicServer;
      publicServer = null;
    }
    shutdownServer(serverToStop);
  }

  private static void shutdownServer(Server server) {
    if (server == null) {
      return;
    }
    server.shutdown();
    try {
      if (!server.awaitTermination(5, SECONDS)) {
        logger.atWarning().log(
            "Timed out waiting for public AtsServer gRPC endpoint to shut down; forcing stop");
        server.shutdownNow();
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      server.shutdownNow();
    }
    logger.atInfo().log("Stopped public AtsServer gRPC endpoint");
  }

  /** Creates a wired {@link AtsServer} instance from {@code config}. */
  public static AtsServer create(Config config) {
    Injector injector = Guice.createInjector(new AtsServerModule(config));
    return injector.getInstance(AtsServer.class);
  }

  public static void main(String[] args) throws IOException, InterruptedException {
    FlagsManager.parse(args);
    Config config =
        new Config(
            Flags.atsServerUseInMemoryStore.getNonNull(),
            Flags.atsServerDatabaseJdbcUrl.getNonNull(),
            ImmutableMap.copyOf(Flags.atsServerDatabaseJdbcProperty.getNonNull()));
    AtsServer server = create(config);
    server.start(Flags.atsServerGrpcPort.getNonNull());
    Runtime.getRuntime().addShutdownHook(new Thread(server::close, "ats-server-shutdown"));
    server.awaitTermination();
  }
}
