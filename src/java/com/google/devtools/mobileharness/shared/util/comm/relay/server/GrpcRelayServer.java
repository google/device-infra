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

package com.google.devtools.mobileharness.shared.util.comm.relay.server;

import static com.google.common.base.Strings.isNullOrEmpty;
import static java.util.concurrent.TimeUnit.MILLISECONDS;

import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.shared.util.comm.dualconduit.proxy.DualConduitUtil;
import com.google.devtools.mobileharness.shared.util.comm.relay.DestinationUtils;
import com.google.devtools.mobileharness.shared.util.comm.relay.service.DirectConnectionManager;
import com.google.devtools.mobileharness.shared.util.comm.relay.service.RelayRegistry;
import com.google.devtools.mobileharness.shared.util.comm.server.ServerBuilderFactory;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import com.google.devtools.mobileharness.shared.util.flags.core.FlagsManager;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import java.io.IOException;
import java.time.Duration;

/**
 * A standalone gRPC relay server that runs outside the OLC server.
 *
 * <p>It relays:
 *
 * <ul>
 *   <li>calls with a relay destination header to their destinations, same as the relay embedded in
 *       the OLC server;
 *   <li>calls without a relay destination header to the OLC server ({@code
 *       --grpc_relay_olc_backend}).
 * </ul>
 *
 * <p>With {@code --use_alts=true}, it terminates ALTS from the gRPC router and accepts only the
 * users in {@code --restrict_olc_service_to_users}, if set. Without it, the server is plaintext;
 * setting {@code --restrict_olc_service_to_users} without {@code --use_alts=true} is an error.
 *
 * <p>The OLC server behind it must run without ALTS and without its embedded relay.
 */
public final class GrpcRelayServer {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final Duration SHUTDOWN_GRACE_PERIOD = Duration.ofSeconds(30L);

  public static void main(String[] args) throws IOException, InterruptedException {
    FlagsManager.parse(args);

    String olcBackend = Flags.grpcRelayOlcBackend.get();
    if (isNullOrEmpty(olcBackend)) {
      logger.atSevere().log("Flag --grpc_relay_olc_backend must be set.");
      System.exit(1);
    }
    if (Flags.useDconXdsAddress.getNonNull() && !DualConduitUtil.isXdsBootstrapped()) {
      logger.atSevere().log(
          "Flag --use_dcon_xds_address is set but gRPC xDS is not bootstrapped. Set the env var"
              + " GRPC_XDS_BOOTSTRAP=/etc/grpc/bootstrap.json.");
      System.exit(1);
    }

    int port = Flags.grpcRelayPort.getNonNull();
    Server server =
        createServerBuilder(port)
            .fallbackHandlerRegistry(
                new RelayRegistry(
                    DirectConnectionManager.getInstance(),
                    DestinationUtils.createDestination(olcBackend)))
            .build()
            .start();
    logger.atInfo().log(
        "gRPC relay server started, port=%d, alts=%s, olc_backend=%s, use_dcon_xds_address=%s",
        port, Flags.useAlts.getNonNull(), olcBackend, Flags.useDconXdsAddress.getNonNull());

    Runtime.getRuntime().addShutdownHook(new Thread(() -> shutdown(server)));
    server.awaitTermination();
  }

  private static ServerBuilder<?> createServerBuilder(int port) {
    return Flags.useAlts.getNonNull()
        ? ServerBuilderFactory.createAltsServerBuilder(
            port, ImmutableSet.copyOf(Flags.restrictOlcServiceToUsers.getNonNull()))
        : ServerBuilderFactory.createNettyServerBuilder(port, /* localhost= */ false);
  }

  private static void shutdown(Server server) {
    logger.atInfo().log("Shutting down gRPC relay server...");
    server.shutdown();
    try {
      if (!server.awaitTermination(SHUTDOWN_GRACE_PERIOD.toMillis(), MILLISECONDS)) {
        server.shutdownNow();
      }
    } catch (InterruptedException e) {
      server.shutdownNow();
      Thread.currentThread().interrupt();
    }
  }

  private GrpcRelayServer() {}
}
