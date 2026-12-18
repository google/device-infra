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

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.infra.ats.server.proto.DeviceAction;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerConfig;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerSettings;
import com.google.devtools.mobileharness.infra.ats.server.proto.NodeConfig;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestDefinition;
import com.google.devtools.mobileharness.shared.util.database.DatabaseConnections;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.sql.Types;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class AtsSettingsStoreTest {

  private static final int MAX_INNODB_DYNAMIC_KEY_BYTES = 3072;
  private static final Pattern COLUMN_TYPE_PATTERN =
      Pattern.compile(
          "^\\s*(\\w+)\\s+(?:(VARCHAR|CHAR|VARBINARY)\\((\\d+)\\)"
              + "|(BIGINT|INT|BOOLEAN|TIMESTAMP\\(\\d+\\)))",
          Pattern.MULTILINE);
  private static final Pattern INDEX_DEF_PATTERN =
      Pattern.compile(
          "(?:PRIMARY KEY|(?:UNIQUE\\s+)?(?:INDEX|KEY)\\s+\\w+)\\s*\\(((?:[^()]+|\\(\\d+\\))+)\\)");
  private static final Pattern INDEX_COL_PATTERN = Pattern.compile("(\\w+)(?:\\((\\d+)\\))?");

  private static final FileCleanerSettings SAMPLE_SETTINGS =
      FileCleanerSettings.newBuilder()
          .addConfigs(
              FileCleanerConfig.newBuilder()
                  .setName("CleanTmp")
                  .addDirectories("/data/tmp")
                  .addPolicyNames("DeleteOld"))
          .build();

  private static final TestDefinition TEST_ALPHA =
      TestDefinition.newBuilder().setId("alpha").setName("Alpha").setCommand("cts-alpha").build();

  private static final TestDefinition TEST_BETA =
      TestDefinition.newBuilder().setId("beta").setName("Beta").setCommand("cts-beta").build();

  private static final DeviceAction ACTION_ALPHA =
      DeviceAction.newBuilder().setId("alpha").setName("Flash Alpha").build();

  private static final DeviceAction ACTION_BETA =
      DeviceAction.newBuilder().setId("beta").setName("Flash Beta").build();

  @Test
  public void databaseSchema_executesAllDdlStatements() throws Exception {
    DatabaseConnections db = mock(DatabaseConnections.class);
    Connection conn = mock(Connection.class);
    Statement stmt = mock(Statement.class);
    when(db.getConnection()).thenReturn(conn);
    when(conn.createStatement()).thenReturn(stmt);

    AtsDatabaseSchema.initialize(db);

    verify(stmt, times(AtsDatabaseSchema.getDdlStatements().size())).execute(anyString());
  }

  @Test
  public void databaseSchema_enforcesCollationRowFormatAndInnoDbKeyLimits() {
    ImmutableList<String> ddls = AtsDatabaseSchema.getDdlStatements();
    assertThat(ddls).hasSize(1);

    String ddl = ddls.get(0);
    assertThat(ddl).contains("CREATE TABLE IF NOT EXISTS ats_config_entity");
    assertThat(ddl).contains("ENGINE=InnoDB ROW_FORMAT=DYNAMIC");
    assertThat(ddl).contains("DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin");
    assertThat(ddl).contains("id VARCHAR(640) NOT NULL");

    Map<String, Integer> colMaxBytes = new HashMap<>();
    Matcher colMatcher = COLUMN_TYPE_PATTERN.matcher(ddl);
    while (colMatcher.find()) {
      String colName = colMatcher.group(1);
      String sizedType = colMatcher.group(2);
      if (sizedType != null) {
        int len = Integer.parseInt(colMatcher.group(3));
        colMaxBytes.put(colName, sizedType.equals("VARBINARY") ? len : len * 4);
      } else {
        String fixedType = colMatcher.group(4);
        int fixedBytes =
            switch (fixedType) {
              case "BIGINT" -> 8;
              case "INT" -> 4;
              case "BOOLEAN" -> 1;
              default -> 8; // TIMESTAMP(n)
            };
        colMaxBytes.put(colName, fixedBytes);
      }
    }

    int checkedIndexes = 0;
    Matcher indexMatcher = INDEX_DEF_PATTERN.matcher(ddl);
    while (indexMatcher.find()) {
      checkedIndexes++;
      int totalKeyBytes = 0;
      for (String part : Splitter.on(',').trimResults().split(indexMatcher.group(1))) {
        Matcher partMatcher = INDEX_COL_PATTERN.matcher(part);
        assertThat(partMatcher.matches()).isTrue();
        String col = partMatcher.group(1);
        String prefixLen = partMatcher.group(2);
        if (prefixLen != null) {
          totalKeyBytes += Integer.parseInt(prefixLen) * 4;
        } else {
          assertThat(colMaxBytes).containsKey(col);
          totalKeyBytes += colMaxBytes.get(col);
        }
      }
      assertThat(totalKeyBytes).isAtMost(MAX_INNODB_DYNAMIC_KEY_BYTES);
    }
    assertThat(checkedIndexes).isAtLeast(1);
  }

  @Test
  public void inMemoryStore_supportsCrud() {
    InMemoryAtsSettingsStore store = new InMemoryAtsSettingsStore();
    assertThat(store.getFileCleanerSettings()).isEmpty();

    store.putFileCleanerSettings(SAMPLE_SETTINGS);
    assertThat(store.getFileCleanerSettings()).hasValue(SAMPLE_SETTINGS);

    assertThrows(NullPointerException.class, () -> store.putFileCleanerSettings(null));
    assertThat(store.getFileCleanerSettings()).hasValue(SAMPLE_SETTINGS);

    store.deleteFileCleanerSettings();
    assertThat(store.getFileCleanerSettings()).isEmpty();
  }

  @Test
  public void inMemoryStore_testDefinitionCrudAndConfigSet() {
    InMemoryAtsSettingsStore store = new InMemoryAtsSettingsStore();
    assertThat(store.listTests()).isEmpty();
    assertThat(store.getTest("alpha")).isEmpty();
    assertThat(store.getEntityConfigSet(AtsSettingsStore.KIND_TEST, "alpha")).isEmpty();
    assertThat(store.deleteTest("alpha")).isFalse();

    store.putTest(TEST_BETA, /* configSetUrl= */ null);
    store.putTest(TEST_ALPHA, "gs://bucket/suite.yaml");
    store.putFileCleanerSettings(SAMPLE_SETTINGS);

    assertThat(store.listTests()).containsExactly(TEST_ALPHA, TEST_BETA).inOrder();
    assertThat(store.getTest("alpha")).hasValue(TEST_ALPHA);
    assertThat(store.getEntityConfigSet(AtsSettingsStore.KIND_TEST, "alpha"))
        .hasValue("gs://bucket/suite.yaml");
    assertThat(store.getEntityConfigSet(AtsSettingsStore.KIND_TEST, "beta")).isEmpty();

    assertThat(store.deleteTest("alpha")).isTrue();
    assertThat(store.deleteTest("alpha")).isFalse();
    assertThat(store.listTests()).containsExactly(TEST_BETA);
    assertThat(store.getFileCleanerSettings()).hasValue(SAMPLE_SETTINGS);
  }

  @Test
  public void jdbcStore_rejectsNullFileCleanerSettingsWithoutOpeningConnection() {
    DatabaseConnections db = mock(DatabaseConnections.class);
    JdbcAtsSettingsStore store = new JdbcAtsSettingsStore(db);

    assertThrows(NullPointerException.class, () -> store.putFileCleanerSettings(null));
    verifyNoInteractions(db);
  }

  @Test
  public void jdbcStore_putGetAndDeleteFileCleanerSettings() throws Exception {
    DatabaseConnections db = mock(DatabaseConnections.class);
    Connection conn = mock(Connection.class);
    PreparedStatement upsertPs = mock(PreparedStatement.class);
    PreparedStatement getPs = mock(PreparedStatement.class);
    PreparedStatement deletePs = mock(PreparedStatement.class);
    ResultSet rs = mock(ResultSet.class);
    when(db.getConnection()).thenReturn(conn);
    when(conn.prepareStatement(contains("INSERT INTO ats_config_entity"))).thenReturn(upsertPs);
    when(conn.prepareStatement(
            contains("SELECT payload FROM ats_config_entity WHERE kind = ? AND id = ?")))
        .thenReturn(getPs);
    when(conn.prepareStatement(contains("DELETE FROM ats_config_entity"))).thenReturn(deletePs);
    when(getPs.executeQuery()).thenReturn(rs);
    when(rs.next()).thenReturn(true, false);
    when(rs.getBytes(1)).thenReturn(SAMPLE_SETTINGS.toByteArray());

    JdbcAtsSettingsStore store = new JdbcAtsSettingsStore(db);
    store.putFileCleanerSettings(SAMPLE_SETTINGS);
    verify(upsertPs).setString(1, AtsSettingsStore.KIND_FILE_CLEANER_SETTINGS);
    verify(upsertPs).setString(2, AtsSettingsStore.SINGLETON_ID);
    verify(upsertPs).setNull(3, Types.VARCHAR);
    verify(upsertPs).setBytes(4, SAMPLE_SETTINGS.toByteArray());
    verify(upsertPs).setNull(5, Types.VARCHAR);
    verify(upsertPs).setBytes(6, SAMPLE_SETTINGS.toByteArray());
    verify(upsertPs).executeUpdate();

    assertThat(store.getFileCleanerSettings()).hasValue(SAMPLE_SETTINGS);

    store.deleteFileCleanerSettings();
    verify(deletePs).setString(1, AtsSettingsStore.KIND_FILE_CLEANER_SETTINGS);
    verify(deletePs).setString(2, AtsSettingsStore.SINGLETON_ID);
    verify(deletePs).executeUpdate();
    assertThat(store.getFileCleanerSettings()).isEmpty();
  }

  @Test
  public void jdbcStore_testDefinitionCrudAndConfigSet() throws Exception {
    DatabaseConnections db = mock(DatabaseConnections.class);
    Connection conn = mock(Connection.class);
    PreparedStatement upsertPs = mock(PreparedStatement.class);
    PreparedStatement getPs = mock(PreparedStatement.class);
    PreparedStatement listPs = mock(PreparedStatement.class);
    PreparedStatement configSetPs = mock(PreparedStatement.class);
    PreparedStatement deletePs = mock(PreparedStatement.class);
    ResultSet getRs = mock(ResultSet.class);
    ResultSet listRs = mock(ResultSet.class);
    ResultSet configSetRs = mock(ResultSet.class);
    when(db.getConnection()).thenReturn(conn);
    when(conn.prepareStatement(contains("INSERT INTO ats_config_entity"))).thenReturn(upsertPs);
    when(conn.prepareStatement(
            contains("SELECT payload FROM ats_config_entity WHERE kind = ? AND id = ?")))
        .thenReturn(getPs);
    when(conn.prepareStatement(contains("ORDER BY id ASC"))).thenReturn(listPs);
    when(conn.prepareStatement(contains("SELECT config_set FROM ats_config_entity")))
        .thenReturn(configSetPs);
    when(conn.prepareStatement(contains("DELETE FROM ats_config_entity"))).thenReturn(deletePs);
    when(getPs.executeQuery()).thenReturn(getRs);
    when(getRs.next()).thenReturn(true, false);
    when(getRs.getBytes(1)).thenReturn(TEST_ALPHA.toByteArray());
    when(listPs.executeQuery()).thenReturn(listRs);
    when(listRs.next()).thenReturn(true, true, false);
    when(listRs.getBytes(1)).thenReturn(TEST_ALPHA.toByteArray(), TEST_BETA.toByteArray());
    when(configSetPs.executeQuery()).thenReturn(configSetRs);
    when(configSetRs.next()).thenReturn(true, true, false);
    when(configSetRs.getString(1)).thenReturn("gs://bucket/suite.yaml", (String) null);
    when(deletePs.executeUpdate()).thenReturn(1, 0);

    JdbcAtsSettingsStore store = new JdbcAtsSettingsStore(db);
    store.putTest(TEST_ALPHA, "gs://bucket/suite.yaml");
    verify(upsertPs).setString(1, AtsSettingsStore.KIND_TEST);
    verify(upsertPs).setString(2, "alpha");
    verify(upsertPs).setString(3, "gs://bucket/suite.yaml");
    verify(upsertPs).setBytes(4, TEST_ALPHA.toByteArray());
    verify(upsertPs).setString(5, "gs://bucket/suite.yaml");
    verify(upsertPs).setBytes(6, TEST_ALPHA.toByteArray());
    verify(upsertPs).executeUpdate();

    assertThat(store.getTest("alpha")).hasValue(TEST_ALPHA);
    assertThat(store.getTest("missing")).isEmpty();
    assertThat(store.listTests()).containsExactly(TEST_ALPHA, TEST_BETA).inOrder();
    verify(listPs).setString(1, AtsSettingsStore.KIND_TEST);

    assertThat(store.getEntityConfigSet(AtsSettingsStore.KIND_TEST, "alpha"))
        .hasValue("gs://bucket/suite.yaml");
    assertThat(store.getEntityConfigSet(AtsSettingsStore.KIND_TEST, "beta")).isEmpty();
    assertThat(store.getEntityConfigSet(AtsSettingsStore.KIND_TEST, "missing")).isEmpty();

    assertThat(store.deleteTest("alpha")).isTrue();
    assertThat(store.deleteTest("alpha")).isFalse();
  }

  @Test
  public void stores_rejectInvalidEntityIdAndConfigSetUrl() {
    InMemoryAtsSettingsStore inMemoryStore = new InMemoryAtsSettingsStore();
    DatabaseConnections db = mock(DatabaseConnections.class);
    JdbcAtsSettingsStore jdbcStore = new JdbcAtsSettingsStore(db);

    TestDefinition emptyId = TEST_ALPHA.toBuilder().setId("").build();
    TestDefinition untrimmedId = TEST_ALPHA.toBuilder().setId("alpha ").build();
    TestDefinition overlongId =
        TEST_ALPHA.toBuilder().setId("a".repeat(AtsSettingsStore.MAX_ENTITY_ID_LENGTH + 1)).build();
    String untrimmedConfigSet = " gs://bucket/suite.yaml";
    String overlongConfigSet = "a".repeat(AtsSettingsStore.MAX_CONFIG_SET_URL_LENGTH + 1);

    for (AtsSettingsStore store : ImmutableList.of(inMemoryStore, jdbcStore)) {
      assertThrows(NullPointerException.class, () -> store.putTest(null, null));
      assertThrows(IllegalArgumentException.class, () -> store.putTest(emptyId, null));
      assertThrows(IllegalArgumentException.class, () -> store.putTest(untrimmedId, null));
      assertThrows(IllegalArgumentException.class, () -> store.putTest(overlongId, null));
      assertThrows(
          IllegalArgumentException.class, () -> store.putTest(TEST_ALPHA, untrimmedConfigSet));
      assertThrows(
          IllegalArgumentException.class, () -> store.putTest(TEST_ALPHA, overlongConfigSet));
    }
    assertThat(inMemoryStore.listTests()).isEmpty();
    verifyNoInteractions(db);
  }

  @Test
  public void inMemoryStore_deviceActionCrudAndConfigSet() {
    InMemoryAtsSettingsStore store = new InMemoryAtsSettingsStore();
    assertThat(store.listDeviceActions()).isEmpty();
    assertThat(store.getDeviceAction("alpha")).isEmpty();
    assertThat(store.deleteDeviceAction("alpha")).isFalse();

    store.putDeviceAction(ACTION_BETA, /* configSetUrl= */ null);
    store.putDeviceAction(ACTION_ALPHA, "gs://bucket/suite.yaml");
    store.putTest(TEST_ALPHA, /* configSetUrl= */ null);

    assertThat(store.listDeviceActions()).containsExactly(ACTION_ALPHA, ACTION_BETA).inOrder();
    assertThat(store.getDeviceAction("alpha")).hasValue(ACTION_ALPHA);
    assertThat(store.getEntityConfigSet(AtsSettingsStore.KIND_DEVICE_ACTION, "alpha"))
        .hasValue("gs://bucket/suite.yaml");
    assertThat(store.getEntityConfigSet(AtsSettingsStore.KIND_DEVICE_ACTION, "beta")).isEmpty();
    assertThrows(
        NullPointerException.class,
        () -> store.putDeviceAction(/* action= */ null, /* configSetUrl= */ null));

    assertThat(store.deleteDeviceAction("alpha")).isTrue();
    assertThat(store.deleteDeviceAction("alpha")).isFalse();
    assertThat(store.listDeviceActions()).containsExactly(ACTION_BETA);
    assertThat(store.getTest("alpha")).hasValue(TEST_ALPHA);
  }

  @Test
  public void jdbcStore_deviceActionCrudAndConfigSet() throws Exception {
    DatabaseConnections db = mock(DatabaseConnections.class);
    Connection conn = mock(Connection.class);
    PreparedStatement upsertPs = mock(PreparedStatement.class);
    PreparedStatement getPs = mock(PreparedStatement.class);
    PreparedStatement listPs = mock(PreparedStatement.class);
    PreparedStatement deletePs = mock(PreparedStatement.class);
    ResultSet getRs = mock(ResultSet.class);
    ResultSet listRs = mock(ResultSet.class);
    when(db.getConnection()).thenReturn(conn);
    when(conn.prepareStatement(contains("INSERT INTO ats_config_entity"))).thenReturn(upsertPs);
    when(conn.prepareStatement(
            contains("SELECT payload FROM ats_config_entity WHERE kind = ? AND id")))
        .thenReturn(getPs);
    when(conn.prepareStatement(contains("ORDER BY id"))).thenReturn(listPs);
    when(conn.prepareStatement(contains("DELETE FROM ats_config_entity"))).thenReturn(deletePs);
    when(getPs.executeQuery()).thenReturn(getRs);
    when(getRs.next()).thenReturn(true, false);
    when(getRs.getBytes(1)).thenReturn(ACTION_ALPHA.toByteArray());
    when(listPs.executeQuery()).thenReturn(listRs);
    when(listRs.next()).thenReturn(true, true, false);
    when(listRs.getBytes(1)).thenReturn(ACTION_ALPHA.toByteArray(), ACTION_BETA.toByteArray());
    when(deletePs.executeUpdate()).thenReturn(1, 0);

    JdbcAtsSettingsStore store = new JdbcAtsSettingsStore(db);
    assertThrows(
        NullPointerException.class,
        () -> store.putDeviceAction(/* action= */ null, /* configSetUrl= */ null));
    verifyNoInteractions(db);

    store.putDeviceAction(ACTION_ALPHA, "gs://bucket/suite.yaml");
    verify(upsertPs).setString(1, AtsSettingsStore.KIND_DEVICE_ACTION);
    verify(upsertPs).setString(2, "alpha");
    verify(upsertPs).setString(3, "gs://bucket/suite.yaml");
    verify(upsertPs).setBytes(4, ACTION_ALPHA.toByteArray());
    verify(upsertPs).setString(5, "gs://bucket/suite.yaml");
    verify(upsertPs).setBytes(6, ACTION_ALPHA.toByteArray());
    verify(upsertPs).executeUpdate();

    assertThat(store.getDeviceAction("alpha")).hasValue(ACTION_ALPHA);
    assertThat(store.getDeviceAction("missing")).isEmpty();
    assertThat(store.listDeviceActions()).containsExactly(ACTION_ALPHA, ACTION_BETA).inOrder();
    verify(listPs).setString(1, AtsSettingsStore.KIND_DEVICE_ACTION);

    assertThat(store.deleteDeviceAction("alpha")).isTrue();
    assertThat(store.deleteDeviceAction("alpha")).isFalse();
  }

  @Test
  public void inMemoryStore_nodeConfigGetPutAndReplace() {
    InMemoryAtsSettingsStore store = new InMemoryAtsSettingsStore();
    assertThat(store.getNodeConfig()).isEmpty();
    store.putFileCleanerSettings(SAMPLE_SETTINGS);

    NodeConfig initial =
        NodeConfig.newBuilder()
            .putEnvVars("FOO", "bar")
            .putTestResourceDefaultDownloadUrls("cts.zip", "file:///cts.zip")
            .build();
    store.putNodeConfig(initial);
    assertThat(store.getNodeConfig()).hasValue(initial);
    assertThat(store.getFileCleanerSettings()).hasValue(SAMPLE_SETTINGS);

    NodeConfig updated = NodeConfig.newBuilder().putEnvVars("EMPTY", "").build();
    store.putNodeConfig(updated);
    assertThat(store.getNodeConfig()).hasValue(updated);

    assertThrows(NullPointerException.class, () -> store.putNodeConfig(/* config= */ null));
  }

  @Test
  public void jdbcStore_nodeConfigGetAndPut() throws Exception {
    DatabaseConnections db = mock(DatabaseConnections.class);
    Connection conn = mock(Connection.class);
    PreparedStatement upsertPs = mock(PreparedStatement.class);
    PreparedStatement getPs = mock(PreparedStatement.class);
    ResultSet getRs = mock(ResultSet.class);
    NodeConfig config =
        NodeConfig.newBuilder()
            .putEnvVars("FOO", "bar")
            .putTestResourceDefaultDownloadUrls("cts.zip", "file:///cts.zip")
            .build();
    when(db.getConnection()).thenReturn(conn);
    when(conn.prepareStatement(contains("INSERT INTO ats_config_entity"))).thenReturn(upsertPs);
    when(conn.prepareStatement(
            contains("SELECT payload FROM ats_config_entity WHERE kind = ? AND id")))
        .thenReturn(getPs);
    when(getPs.executeQuery()).thenReturn(getRs);
    when(getRs.next()).thenReturn(true, false);
    when(getRs.getBytes(1)).thenReturn(config.toByteArray());

    JdbcAtsSettingsStore store = new JdbcAtsSettingsStore(db);
    assertThrows(NullPointerException.class, () -> store.putNodeConfig(/* config= */ null));
    verifyNoInteractions(db);

    store.putNodeConfig(config);
    verify(upsertPs).setString(1, AtsSettingsStore.KIND_NODE_CONFIG);
    verify(upsertPs).setString(2, AtsSettingsStore.SINGLETON_ID);
    verify(upsertPs).setNull(3, Types.VARCHAR);
    verify(upsertPs).setBytes(4, config.toByteArray());
    verify(upsertPs).setNull(5, Types.VARCHAR);
    verify(upsertPs).setBytes(6, config.toByteArray());
    verify(upsertPs).executeUpdate();

    assertThat(store.getNodeConfig()).hasValue(config);
    assertThat(store.getNodeConfig()).isEmpty();
  }
}
