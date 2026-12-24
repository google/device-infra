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

package com.google.devtools.mobileharness.shared.util.database;

import static com.google.common.truth.Truth.assertThat;
import static org.junit.Assert.assertThrows;

import com.google.common.collect.ImmutableMap;
import com.google.common.reflect.AbstractInvocationHandler;
import com.google.common.reflect.Reflection;
import com.google.devtools.mobileharness.api.model.error.BasicErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.mchange.v2.c3p0.C3P0Registry;
import com.mchange.v2.c3p0.DataSources;
import java.lang.reflect.Method;
import java.sql.Connection;
import java.sql.Driver;
import java.sql.DriverManager;
import java.sql.DriverPropertyInfo;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class DatabaseConnectionsTest {

  private static final String FAKE_URL_PREFIX = "jdbc:fake-db-connections-test:";
  private static final String FAKE_URL = FAKE_URL_PREFIX + "//localhost/test_db";
  private static final String FAKE_FAILING_URL_PREFIX = "jdbc:fake-db-connections-failing:";
  private static final String FAKE_FAILING_URL = FAKE_FAILING_URL_PREFIX + "//localhost/test_db";

  private final List<Driver> registeredDrivers = new ArrayList<>();

  @After
  public void tearDown() throws Exception {
    SQLException firstException = null;
    for (Object dataSource : C3P0Registry.getPooledDataSources()) {
      if (dataSource instanceof DataSource ds) {
        try {
          DataSources.destroy(ds);
        } catch (SQLException e) {
          if (firstException == null) {
            firstException = e;
          } else {
            firstException.addSuppressed(e);
          }
        }
      }
    }
    for (Driver driver : registeredDrivers) {
      try {
        DriverManager.deregisterDriver(driver);
      } catch (SQLException e) {
        if (firstException == null) {
          firstException = e;
        } else {
          firstException.addSuppressed(e);
        }
      }
    }
    registeredDrivers.clear();
    if (firstException != null) {
      throw firstException;
    }
  }

  @Test
  public void initialize_unregisteredDriverScheme_throwsInitializeError() {
    DatabaseConnections databaseConnections = new DatabaseConnections();

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class,
            () ->
                databaseConnections.initialize(
                    "jdbc:invalid://test", new Properties(), /* statementCacheSize= */ 100));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.DATABASE_CONNECTIONS_INITIALIZE_ERROR);
    assertThat(thrown).hasMessageThat().contains("jdbc:invalid://test");
    assertThat(thrown).hasCauseThat().isInstanceOf(SQLException.class);
    assertThat(C3P0Registry.getNumPooledDataSources()).isEqualTo(0);
    assertThrows(IllegalStateException.class, databaseConnections::getConnection);
  }

  @Test
  public void initialize_emptyJdbcUrl_throwsInitializeError() {
    DatabaseConnections databaseConnections = new DatabaseConnections();

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class,
            () ->
                databaseConnections.initialize(
                    "", new Properties(), /* statementCacheSize= */ 100));

    assertThat(thrown.getErrorId()).isEqualTo(BasicErrorId.DATABASE_CONNECTIONS_INITIALIZE_ERROR);
    assertThat(thrown).hasCauseThat().isInstanceOf(SQLException.class);
    assertThat(C3P0Registry.getNumPooledDataSources()).isEqualTo(0);
  }

  @Test
  public void initialize_nullJdbcUrl_throwsNullPointerException() throws Exception {
    FakeDriver fakeDriver = new FakeDriver(FAKE_URL_PREFIX, /* failOnConnect= */ false);
    registerDriver(fakeDriver);
    DatabaseConnections databaseConnections = new DatabaseConnections();
    Properties properties = new Properties();

    assertThrows(
        NullPointerException.class,
        () ->
            databaseConnections.initialize(
                /* jdbcUrl= */ null, properties, /* statementCacheSize= */ 100));
    assertThat(fakeDriver.acceptsUrlCallCount.get()).isEqualTo(0);
    assertThat(C3P0Registry.getNumPooledDataSources()).isEqualTo(0);
    assertThrows(IllegalStateException.class, databaseConnections::getConnection);
  }

  @Test
  public void initialize_nullProperties_throwsNullPointerException() {
    DatabaseConnections databaseConnections = new DatabaseConnections();

    assertThrows(
        NullPointerException.class,
        () ->
            databaseConnections.initialize(
                "jdbc:invalid://test", /* properties= */ null, /* statementCacheSize= */ 100));
    assertThat(C3P0Registry.getNumPooledDataSources()).isEqualTo(0);
    assertThrows(IllegalStateException.class, databaseConnections::getConnection);
  }

  @Test
  public void initialize_afterFailedInitialize_succeedsWithValidUrl() throws Exception {
    registerDriver(new FakeDriver(FAKE_URL_PREFIX, /* failOnConnect= */ false));
    DatabaseConnections databaseConnections = new DatabaseConnections();

    assertThrows(
        MobileHarnessException.class,
        () ->
            databaseConnections.initialize(
                "jdbc:invalid://test", new Properties(), /* statementCacheSize= */ 100));
    assertThat(C3P0Registry.getNumPooledDataSources()).isEqualTo(0);

    databaseConnections.initialize(FAKE_URL, new Properties(), /* statementCacheSize= */ 100);
    try (Connection connection = databaseConnections.getConnection()) {
      assertThat(connection).isNotNull();
    }
  }

  @Test
  public void initialize_registeredDriverWithFailingConnect_succeedsWithoutConnecting()
      throws Exception {
    FakeDriver failingDriver = new FakeDriver(FAKE_FAILING_URL_PREFIX, /* failOnConnect= */ true);
    registerDriver(failingDriver);
    DatabaseConnections databaseConnections = new DatabaseConnections();

    databaseConnections.initialize(
        FAKE_FAILING_URL, new Properties(), /* statementCacheSize= */ 100);

    assertThat(failingDriver.connectCallCount.get()).isEqualTo(0);
    assertThat(C3P0Registry.getNumPooledDataSources()).isEqualTo(1);
  }

  @Test
  public void initialize_registeredDriver_getConnectionReturnsPooledConnection() throws Exception {
    FakeDriver fakeDriver = new FakeDriver(FAKE_URL_PREFIX, /* failOnConnect= */ false);
    registerDriver(fakeDriver);
    DatabaseConnections databaseConnections = new DatabaseConnections();
    Properties properties = new Properties();
    properties.setProperty("user", "test_user");

    databaseConnections.initialize(FAKE_URL, properties, /* statementCacheSize= */ 100);

    try (Connection connection = databaseConnections.getConnection()) {
      assertThat(connection).isNotNull();
    }
    assertThat(fakeDriver.lastConnectedUrl.get()).isEqualTo(FAKE_URL);
    assertThat(fakeDriver.lastConnectedProperties.get().getProperty("user")).isEqualTo("test_user");
  }

  @Test
  public void initialize_alreadyInitialized_throwsIllegalStateException() throws Exception {
    registerDriver(new FakeDriver(FAKE_URL_PREFIX, /* failOnConnect= */ false));
    DatabaseConnections databaseConnections = new DatabaseConnections();
    databaseConnections.initialize(FAKE_URL, new Properties(), /* statementCacheSize= */ 100);
    Properties properties = new Properties();

    IllegalStateException thrown =
        assertThrows(
            IllegalStateException.class,
            () ->
                databaseConnections.initialize(
                    FAKE_URL, properties, /* statementCacheSize= */ 100));

    assertThat(thrown).hasMessageThat().contains("has been initialized");
  }

  @Test
  public void getConnection_beforeInitialize_throwsIllegalStateException() {
    DatabaseConnections databaseConnections = new DatabaseConnections();

    IllegalStateException thrown =
        assertThrows(IllegalStateException.class, databaseConnections::getConnection);

    assertThat(thrown).hasMessageThat().contains("has not been initialized");
  }

  private void registerDriver(Driver driver) throws SQLException {
    DriverManager.registerDriver(driver);
    registeredDrivers.add(driver);
  }

  private static final class FakeDriver implements Driver {

    private final String urlPrefix;
    private final boolean failOnConnect;
    private final AtomicInteger acceptsUrlCallCount = new AtomicInteger();
    private final AtomicInteger connectCallCount = new AtomicInteger();
    private final AtomicReference<String> lastConnectedUrl = new AtomicReference<>();
    private final AtomicReference<Properties> lastConnectedProperties = new AtomicReference<>();

    private FakeDriver(String urlPrefix, boolean failOnConnect) {
      this.urlPrefix = urlPrefix;
      this.failOnConnect = failOnConnect;
    }

    @Override
    public Connection connect(String url, Properties info) throws SQLException {
      if (!acceptsURL(url)) {
        return null;
      }
      connectCallCount.incrementAndGet();
      lastConnectedUrl.set(url);
      Properties copy = new Properties();
      if (info != null) {
        copy.putAll(info);
      }
      lastConnectedProperties.set(copy);
      if (failOnConnect) {
        throw new SQLException("Simulated database connection failure");
      }
      return newFakeConnection();
    }

    @Override
    public boolean acceptsURL(String url) {
      acceptsUrlCallCount.incrementAndGet();
      return url != null && url.startsWith(urlPrefix);
    }

    @Override
    public DriverPropertyInfo[] getPropertyInfo(String url, Properties info) {
      return new DriverPropertyInfo[0];
    }

    @Override
    public int getMajorVersion() {
      return 1;
    }

    @Override
    public int getMinorVersion() {
      return 0;
    }

    @Override
    public boolean jdbcCompliant() {
      return false;
    }

    @Override
    public Logger getParentLogger() throws SQLFeatureNotSupportedException {
      throw new SQLFeatureNotSupportedException();
    }
  }

  private static Connection newFakeConnection() {
    AtomicBoolean closed = new AtomicBoolean(false);
    return Reflection.newProxy(
        Connection.class,
        new AbstractInvocationHandler() {
          @Override
          protected Object handleInvocation(Object proxy, Method method, Object[] args) {
            if (method.getName().equals("close")) {
              closed.set(true);
              return null;
            }
            return switch (method.getName()) {
              case "isClosed" -> closed.get();
              case "isValid" -> !closed.get();
              case "getAutoCommit" -> true;
              case "getHoldability" -> ResultSet.CLOSE_CURSORS_AT_COMMIT;
              case "getTransactionIsolation" -> Connection.TRANSACTION_READ_COMMITTED;
              case "getTypeMap" -> ImmutableMap.of();
              default -> defaultValue(method.getReturnType());
            };
          }

          @Override
          public String toString() {
            return "FakeConnection@" + Integer.toHexString(hashCode());
          }
        });
  }

  private static Object defaultValue(Class<?> returnType) {
    if (returnType == boolean.class) {
      return false;
    }
    if (returnType == byte.class) {
      return (byte) 0;
    }
    if (returnType == short.class) {
      return (short) 0;
    }
    if (returnType == int.class) {
      return 0;
    }
    if (returnType == long.class) {
      return 0L;
    }
    if (returnType == float.class) {
      return 0f;
    }
    if (returnType == double.class) {
      return 0d;
    }
    if (returnType == char.class) {
      return '\0';
    }
    return null;
  }
}
