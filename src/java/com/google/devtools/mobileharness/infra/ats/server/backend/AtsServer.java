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

package com.google.devtools.mobileharness.infra.ats.server.backend;

import static java.util.concurrent.TimeUnit.SECONDS;

import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.infra.ats.server.backend.AtsBackendModule.Config;
import com.google.devtools.mobileharness.infra.ats.server.backend.settings.AtsSettingsServiceImpl;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import com.google.devtools.mobileharness.shared.util.flags.core.FlagsManager;
import com.google.inject.Guice;
import com.google.inject.Injector;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.protobuf.services.ProtoReflectionService;
import java.io.IOException;
import javax.inject.Inject;

/**
 * Standalone Java gRPC backend binary exposing {@code AtsSettingsService} (transcoded via Envoy
 * under {@code /ats/v1/}).
 */
public final class AtsServer implements AutoCloseable {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private final Config config;
  private final AtsSettingsServiceImpl settingsService;

  private volatile Server publicServer;

  @Inject
  AtsServer(Config config, AtsSettingsServiceImpl settingsService) {
    this.config = config;
    this.settingsService = settingsService;
  }

  /** Binds the public gRPC server on {@code publicPort}. */
  public void start(int publicPort) throws IOException {
    publicServer =
        ServerBuilder.forPort(publicPort)
            .addService(settingsService)
            .addService(ProtoReflectionService.newInstance())
            .build()
            .start();

    logger.atInfo().log(
        "AtsServer started: public gRPC port=%d, inMemory=%s",
        publicServer.getPort(), config.useInMemoryStore());
  }

  /** Returns the bound public gRPC port, or {@code -1} if the server has not started. */
  public int getPublicPort() {
    return publicServer == null ? -1 : publicServer.getPort();
  }

  /** Blocks until the public gRPC server terminates. */
  public void awaitTermination() throws InterruptedException {
    if (publicServer != null) {
      publicServer.awaitTermination();
    }
  }

  @Override
  public void close() {
    shutdownServer(publicServer);
  }

  private static void shutdownServer(Server server) {
    if (server == null) {
      return;
    }
    server.shutdown();
    try {
      if (!server.awaitTermination(5, SECONDS)) {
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
    Injector injector = Guice.createInjector(new AtsBackendModule(config));
    return injector.getInstance(AtsServer.class);
  }

  public static void main(String[] args) throws IOException, InterruptedException {
    FlagsManager.parse(args);
    Config config =
        new Config(
            Flags.atsServerUseInMemoryStore.getNonNull(),
            Flags.atsServerDatabaseJdbcUrl.getNonNull(),
            Flags.atsServerDatabaseJdbcProperty.getNonNull());
    AtsServer server = create(config);
    server.start(Flags.atsServerGrpcPort.getNonNull());
    Runtime.getRuntime().addShutdownHook(new Thread(server::close, "ats-server-shutdown"));
    server.awaitTermination();
  }
}
