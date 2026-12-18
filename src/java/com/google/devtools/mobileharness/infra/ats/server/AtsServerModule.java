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

import static com.google.common.base.Preconditions.checkNotNull;

import com.google.common.collect.ImmutableMap;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.ats.server.rpc.service.AtsSettingsServiceImpl;
import com.google.devtools.mobileharness.infra.ats.server.storage.Annotations.AtsDatabaseConnections;
import com.google.devtools.mobileharness.infra.ats.server.storage.AtsDatabaseSchema;
import com.google.devtools.mobileharness.infra.ats.server.storage.AtsSettingsStore;
import com.google.devtools.mobileharness.infra.ats.server.storage.InMemoryAtsSettingsStore;
import com.google.devtools.mobileharness.infra.ats.server.storage.JdbcAtsSettingsStore;
import com.google.devtools.mobileharness.shared.util.database.DatabaseConnections;
import com.google.inject.AbstractModule;
import com.google.inject.Provides;
import com.google.inject.Singleton;
import java.sql.SQLException;
import java.util.Properties;

/**
 * Reusable Guice module wiring ATS backend storage and {@link AtsSettingsServiceImpl}.
 *
 * <p>Can be installed in the standalone {@link AtsServer} binary or co-hosted inside another gRPC
 * server without modifying service implementations.
 */
public final class AtsServerModule extends AbstractModule {

  private static final int STATEMENT_CACHE_SIZE = 100;

  /** Configuration options for instantiating {@link AtsServerModule}. */
  public record Config(
      boolean useInMemoryStore, String jdbcUrl, ImmutableMap<String, String> jdbcProperties) {

    public Config {
      checkNotNull(jdbcUrl);
      checkNotNull(jdbcProperties);
    }
  }

  private final Config config;

  public AtsServerModule(Config config) {
    this.config = checkNotNull(config);
  }

  @Override
  protected void configure() {
    bind(Config.class).toInstance(config);
    if (config.useInMemoryStore()) {
      bind(AtsSettingsStore.class).to(InMemoryAtsSettingsStore.class);
    } else {
      install(new JdbcStorageModule(config));
    }
    bind(AtsSettingsServiceImpl.class).in(Singleton.class);
  }

  /**
   * Installs JDBC-backed storage bindings only when MySQL persistence is enabled so Guice {@code
   * Stage.PRODUCTION} does not eagerly initialize the pool in in-memory mode.
   */
  private static final class JdbcStorageModule extends AbstractModule {

    private final Config config;

    private JdbcStorageModule(Config config) {
      this.config = config;
    }

    @Override
    protected void configure() {
      bind(AtsSettingsStore.class).to(JdbcAtsSettingsStore.class);
    }

    @Provides
    @Singleton
    @AtsDatabaseConnections
    DatabaseConnections provideDatabaseConnections() {
      Properties properties = new Properties();
      config.jdbcProperties().forEach(properties::setProperty);

      DatabaseConnections connections = new DatabaseConnections();
      try {
        connections.initialize(config.jdbcUrl(), properties, STATEMENT_CACHE_SIZE);
        AtsDatabaseSchema.initialize(connections);
      } catch (MobileHarnessException | SQLException e) {
        throw new IllegalStateException("Failed initializing ATS MySQL connection pool", e);
      }
      return connections;
    }
  }
}
