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

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkNotNull;
import static com.google.common.base.Strings.isNullOrEmpty;

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.ats.server.proto.DeviceAction;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerSettings;
import com.google.devtools.mobileharness.infra.ats.server.proto.NodeConfig;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestDefinition;
import com.google.devtools.mobileharness.infra.ats.server.rpc.service.AtsServiceException;
import com.google.devtools.mobileharness.infra.ats.server.storage.Annotations.AtsDatabaseConnections;
import com.google.devtools.mobileharness.shared.util.database.DatabaseConnections;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.protobuf.ExtensionRegistry;
import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;
import com.google.protobuf.Parser;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.Optional;
import javax.annotation.Nullable;
import javax.inject.Inject;
import javax.inject.Singleton;

/** MySQL JDBC implementation of {@link AtsSettingsStore}. */
@Singleton
public final class JdbcAtsSettingsStore implements AtsSettingsStore {

  private static final String SQL_UPSERT_ENTITY =
      "INSERT INTO ats_config_entity (kind, id, config_set, payload) VALUES (?, ?, ?, ?) "
          + "ON DUPLICATE KEY UPDATE config_set = ?, payload = ?";

  private static final String SQL_GET_ENTITY =
      "SELECT payload FROM ats_config_entity WHERE kind = ? AND id = ?";

  private static final String SQL_GET_ENTITY_CONFIG_SET =
      "SELECT config_set FROM ats_config_entity WHERE kind = ? AND id = ?";

  private static final String SQL_LIST_ENTITIES =
      "SELECT payload FROM ats_config_entity WHERE kind = ? ORDER BY id ASC";

  private static final String SQL_DELETE_ENTITY =
      "DELETE FROM ats_config_entity WHERE kind = ? AND id = ?";

  @FunctionalInterface
  private interface SqlWork<T> {
    T run(Connection connection) throws SQLException, InvalidProtocolBufferException;
  }

  private final DatabaseConnections databaseConnections;

  @Inject
  JdbcAtsSettingsStore(@AtsDatabaseConnections DatabaseConnections databaseConnections) {
    this.databaseConnections = databaseConnections;
  }

  @Override
  public Optional<String> getEntityConfigSet(String kind, String id) {
    return withConnection(
        connection -> {
          try (PreparedStatement ps = connection.prepareStatement(SQL_GET_ENTITY_CONFIG_SET)) {
            ps.setString(1, kind);
            ps.setString(2, id);
            try (ResultSet rs = ps.executeQuery()) {
              if (!rs.next()) {
                return Optional.empty();
              }
              String configSet = rs.getString(1);
              return isNullOrEmpty(configSet) ? Optional.empty() : Optional.of(configSet);
            }
          }
        },
        "Failed to load config_set for entity " + kind + "/" + id);
  }

  @CanIgnoreReturnValue
  private <T> T withConnection(SqlWork<T> work, String errorMessage) {
    try (Connection connection = databaseConnections.getConnection()) {
      return work.run(connection);
    } catch (MobileHarnessException | SQLException | InvalidProtocolBufferException e) {
      throw AtsServiceException.internal(errorMessage, e);
    }
  }

  private static void validateEntityKeys(String id, @Nullable String configSet) {
    checkNotNull(id, "Entity ID must not be null");
    checkArgument(!id.isEmpty(), "Entity ID must not be empty");
    checkArgument(id.equals(id.trim()), "Entity ID must not have leading or trailing whitespace");
    checkArgument(
        id.length() <= MAX_ENTITY_ID_LENGTH,
        "Entity ID length %s exceeds max %s",
        id.length(),
        MAX_ENTITY_ID_LENGTH);
    if (!isNullOrEmpty(configSet)) {
      checkArgument(
          configSet.equals(configSet.trim()),
          "configSetUrl must not have leading or trailing whitespace");
      checkArgument(
          configSet.length() <= MAX_CONFIG_SET_URL_LENGTH,
          "configSetUrl length %s exceeds max %s",
          configSet.length(),
          MAX_CONFIG_SET_URL_LENGTH);
    }
  }

  private void put(String kind, String id, @Nullable String configSet, MessageLite message) {
    checkNotNull(message);
    validateEntityKeys(id, configSet);
    byte[] payload = message.toByteArray();
    withConnection(
        connection -> {
          try (PreparedStatement ps = connection.prepareStatement(SQL_UPSERT_ENTITY)) {
            ps.setString(1, kind);
            ps.setString(2, id);
            if (isNullOrEmpty(configSet)) {
              ps.setNull(3, Types.VARCHAR);
              ps.setNull(5, Types.VARCHAR);
            } else {
              ps.setString(3, configSet);
              ps.setString(5, configSet);
            }
            ps.setBytes(4, payload);
            ps.setBytes(6, payload);
            ps.executeUpdate();
          }
          return null;
        },
        "Failed to store entity " + kind + "/" + id);
  }

  private <T extends MessageLite> Optional<T> get(String kind, String id, Parser<T> parser) {
    return withConnection(
        connection -> {
          try (PreparedStatement ps = connection.prepareStatement(SQL_GET_ENTITY)) {
            ps.setString(1, kind);
            ps.setString(2, id);
            try (ResultSet rs = ps.executeQuery()) {
              if (!rs.next()) {
                return Optional.empty();
              }
              return Optional.of(
                  parser.parseFrom(rs.getBytes(1), ExtensionRegistry.getEmptyRegistry()));
            }
          }
        },
        "Failed to load entity " + kind + "/" + id);
  }

  private <T extends MessageLite> ImmutableList<T> list(String kind, Parser<T> parser) {
    return withConnection(
        connection -> {
          try (PreparedStatement ps = connection.prepareStatement(SQL_LIST_ENTITIES)) {
            ps.setString(1, kind);
            ImmutableList.Builder<T> results = ImmutableList.builder();
            try (ResultSet rs = ps.executeQuery()) {
              while (rs.next()) {
                results.add(parser.parseFrom(rs.getBytes(1), ExtensionRegistry.getEmptyRegistry()));
              }
            }
            return results.build();
          }
        },
        "Failed to list entities of kind " + kind);
  }

  @CanIgnoreReturnValue
  private boolean delete(String kind, String id) {
    return withConnection(
        connection -> {
          try (PreparedStatement ps = connection.prepareStatement(SQL_DELETE_ENTITY)) {
            ps.setString(1, kind);
            ps.setString(2, id);
            return ps.executeUpdate() > 0;
          }
        },
        "Failed to delete entity " + kind + "/" + id);
  }

  @Override
  public Optional<NodeConfig> getNodeConfig() {
    return get(KIND_NODE_CONFIG, SINGLETON_ID, NodeConfig.parser());
  }

  @Override
  public void putNodeConfig(NodeConfig config) {
    put(KIND_NODE_CONFIG, SINGLETON_ID, /* configSet= */ null, config);
  }

  @Override
  public Optional<FileCleanerSettings> getFileCleanerSettings() {
    return get(KIND_FILE_CLEANER_SETTINGS, SINGLETON_ID, FileCleanerSettings.parser());
  }

  @Override
  public void putFileCleanerSettings(FileCleanerSettings settings) {
    put(KIND_FILE_CLEANER_SETTINGS, SINGLETON_ID, /* configSet= */ null, settings);
  }

  @Override
  public void deleteFileCleanerSettings() {
    delete(KIND_FILE_CLEANER_SETTINGS, SINGLETON_ID);
  }

  @Override
  public ImmutableList<TestDefinition> listTests() {
    return list(KIND_TEST, TestDefinition.parser());
  }

  @Override
  public Optional<TestDefinition> getTest(String id) {
    return get(KIND_TEST, id, TestDefinition.parser());
  }

  @Override
  public void putTest(TestDefinition test, @Nullable String configSetUrl) {
    put(KIND_TEST, checkNotNull(test).getId(), configSetUrl, test);
  }

  @Override
  public boolean deleteTest(String id) {
    return delete(KIND_TEST, id);
  }

  @Override
  public ImmutableList<DeviceAction> listDeviceActions() {
    return list(KIND_DEVICE_ACTION, DeviceAction.parser());
  }

  @Override
  public Optional<DeviceAction> getDeviceAction(String id) {
    return get(KIND_DEVICE_ACTION, id, DeviceAction.parser());
  }

  @Override
  public void putDeviceAction(DeviceAction action, @Nullable String configSetUrl) {
    put(KIND_DEVICE_ACTION, checkNotNull(action).getId(), configSetUrl, action);
  }

  @Override
  public boolean deleteDeviceAction(String id) {
    return delete(KIND_DEVICE_ACTION, id);
  }
}
