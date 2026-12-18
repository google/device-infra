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

package com.google.devtools.mobileharness.infra.ats.server.storage;

import static com.google.common.base.Preconditions.checkNotNull;

import com.google.common.annotations.VisibleForTesting;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerSettings;
import com.google.devtools.mobileharness.infra.ats.server.rpc.service.AtsServiceException;
import com.google.devtools.mobileharness.infra.ats.server.storage.Annotations.AtsDatabaseConnections;
import com.google.devtools.mobileharness.shared.util.database.DatabaseConnections;
import com.google.protobuf.ExtensionRegistry;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;
import com.google.protobuf.Parser;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import javax.inject.Inject;
import javax.inject.Singleton;

/** MySQL JDBC implementation of {@link AtsSettingsStore}. */
@Singleton
public final class JdbcAtsSettingsStore implements AtsSettingsStore {

  @VisibleForTesting static final String KIND_FILE_CLEANER_SETTINGS = "FILE_CLEANER_SETTINGS";
  @VisibleForTesting static final String SINGLETON_ID = "default";

  private static final String SQL_UPSERT_ENTITY =
      "INSERT INTO ats_config_entity (kind, id, payload) VALUES (?, ?, ?) "
          + "ON DUPLICATE KEY UPDATE payload = ?";

  private static final String SQL_GET_ENTITY =
      "SELECT payload FROM ats_config_entity WHERE kind = ? AND id = ?";

  private static final String SQL_DELETE_ENTITY =
      "DELETE FROM ats_config_entity WHERE kind = ? AND id = ?";

  private final DatabaseConnections databaseConnections;

  @Inject
  JdbcAtsSettingsStore(@AtsDatabaseConnections DatabaseConnections databaseConnections) {
    this.databaseConnections = databaseConnections;
  }

  private void put(String kind, String id, MessageLite message) {
    checkNotNull(message);
    byte[] payload = message.toByteArray();
    try (Connection connection = databaseConnections.getConnection();
        PreparedStatement ps = connection.prepareStatement(SQL_UPSERT_ENTITY)) {
      ps.setString(1, kind);
      ps.setString(2, id);
      ps.setBytes(3, payload);
      ps.setBytes(4, payload);
      ps.executeUpdate();
    } catch (MobileHarnessException | SQLException e) {
      throw AtsServiceException.internal("Failed to store entity " + kind + "/" + id, e);
    }
  }

  private <T extends MessageLite> Optional<T> get(String kind, String id, Parser<T> parser) {
    try (Connection connection = databaseConnections.getConnection();
        PreparedStatement ps = connection.prepareStatement(SQL_GET_ENTITY)) {
      ps.setString(1, kind);
      ps.setString(2, id);
      try (ResultSet rs = ps.executeQuery()) {
        if (!rs.next()) {
          return Optional.empty();
        }
        return Optional.of(parser.parseFrom(rs.getBytes(1), ExtensionRegistry.getEmptyRegistry()));
      }
    } catch (MobileHarnessException | SQLException | InvalidProtocolBufferException e) {
      throw AtsServiceException.internal("Failed to load entity " + kind + "/" + id, e);
    }
  }

  private void delete(String kind, String id) {
    try (Connection connection = databaseConnections.getConnection();
        PreparedStatement ps = connection.prepareStatement(SQL_DELETE_ENTITY)) {
      ps.setString(1, kind);
      ps.setString(2, id);
      ps.executeUpdate();
    } catch (MobileHarnessException | SQLException e) {
      throw AtsServiceException.internal("Failed to delete entity " + kind + "/" + id, e);
    }
  }

  @Override
  public Optional<FileCleanerSettings> getFileCleanerSettings() {
    return get(KIND_FILE_CLEANER_SETTINGS, SINGLETON_ID, FileCleanerSettings.parser());
  }

  @Override
  public void putFileCleanerSettings(FileCleanerSettings settings) {
    put(KIND_FILE_CLEANER_SETTINGS, SINGLETON_ID, settings);
  }

  @Override
  public void deleteFileCleanerSettings() {
    delete(KIND_FILE_CLEANER_SETTINGS, SINGLETON_ID);
  }
}
