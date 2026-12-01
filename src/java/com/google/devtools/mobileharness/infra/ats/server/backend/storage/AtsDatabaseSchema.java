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

package com.google.devtools.mobileharness.infra.ats.server.backend.storage;

import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.shared.util.database.DatabaseConnections;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/**
 * Self-managed idempotent MySQL DDL for ATS backend tables.
 *
 * <p>Uses {@code ROW_FORMAT=DYNAMIC} and {@code utf8mb4_bin} so index definitions stay within
 * InnoDB's 3072-byte key limit under 4-byte {@code utf8mb4}.
 */
public final class AtsDatabaseSchema {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final ImmutableList<String> DDL_STATEMENTS =
      ImmutableList.of(
          """
          CREATE TABLE IF NOT EXISTS ats_config_entity (
            kind VARCHAR(64) NOT NULL,
            id VARCHAR(640) NOT NULL,
            config_set VARCHAR(512) NULL,
            payload LONGBLOB NOT NULL,
            update_time TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6)
              ON UPDATE CURRENT_TIMESTAMP(6),
            PRIMARY KEY (kind, id),
            INDEX idx_ats_config_set (config_set)
          ) ENGINE=InnoDB ROW_FORMAT=DYNAMIC DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin
          """);

  private AtsDatabaseSchema() {}

  /** Returns the ordered list of idempotent DDL statements. */
  public static ImmutableList<String> getDdlStatements() {
    return DDL_STATEMENTS;
  }

  /** Ensures all ATS backend tables exist on the configured MySQL database. */
  public static void initialize(DatabaseConnections databaseConnections)
      throws MobileHarnessException, SQLException {
    try (Connection connection = databaseConnections.getConnection();
        Statement statement = connection.createStatement()) {
      for (String ddl : DDL_STATEMENTS) {
        statement.execute(ddl);
      }
      logger.atInfo().log("Initialized %d ATS MySQL tables", DDL_STATEMENTS.size());
    }
  }
}
