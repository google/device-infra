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

package com.google.devtools.mobileharness.shared.util.auth;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertThrows;

import com.google.auth.RequestMetadataCallback;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.common.base.Splitter;
import com.google.common.base.Strings;
import com.google.common.base.Supplier;
import com.google.common.base.Suppliers;
import com.google.common.base.Ticker;
import com.google.common.base.Utf8;
import com.google.common.collect.ImmutableList;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public final class RotatableKeyFileCredentialsTest {

  private static final Duration CHECK_INTERVAL = Duration.ofMinutes(1);
  private static final String SCOPE = "https://www.googleapis.com/auth/logging.write";

  /** What gRPC passes for a call to {@code google.logging.v2.LoggingServiceV2}. */
  private static final URI SERVICE_URI =
      URI.create("https://logging.googleapis.com/google.logging.v2.LoggingServiceV2");

  /** Generated once because RSA key generation is slow; not tied to any real account. */
  private static final Supplier<String> PRIVATE_KEY_PEM =
      Suppliers.memoize(RotatableKeyFileCredentialsTest::generatePrivateKeyPem);

  @Rule public final TemporaryFolder tempFolder = new TemporaryFolder();

  private final FakeTicker ticker = new FakeTicker();
  private Path keyFile;

  @Before
  public void setUp() throws Exception {
    keyFile = tempFolder.getRoot().toPath().resolve("key.json");
    writeKey("key-1", Instant.ofEpochSecond(1_000));
  }

  @Test
  public void create_loadsKeyFromFile() throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();

    assertThat(keyId(credentials)).isEqualTo("key-1");
    assertThat(credentials.createScopedRequired()).isTrue();
  }

  @Test
  public void create_missingFile_throwsIoException() {
    Path missing = tempFolder.getRoot().toPath().resolve("missing.json");

    assertThrows(
        IOException.class,
        () -> RotatableKeyFileCredentials.create(missing, CHECK_INTERVAL, ticker));
  }

  @Test
  public void create_malformedFile_throwsIoException() throws Exception {
    Files.writeString(keyFile, "{");

    assertThrows(IOException.class, this::createCredentials);
  }

  @Test
  public void create_wrongTypedField_throwsIoException() throws Exception {
    Files.writeString(keyFile, "{\"type\": 123}");

    assertThrows(IOException.class, this::createCredentials);
  }

  @Test
  public void create_nonServiceAccountKey_throwsIoException() throws Exception {
    writeExternalAccountFile();

    assertThrows(IOException.class, this::createCredentials);
  }

  @Test
  public void create_untrustedTokenUri_throwsIoException() throws Exception {
    JsonObject json = serviceAccountJson("key-1");
    json.addProperty("token_uri", "http://169.254.169.254/token");
    Files.writeString(keyFile, json.toString());

    assertThrows(IOException.class, this::createCredentials);
  }

  @Test
  public void currentDelegate_fileChangedAfterInterval_usesNewKey() throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();

    writeKey("key-2", Instant.ofEpochSecond(2_000));
    ticker.advance(CHECK_INTERVAL);

    assertThat(keyId(credentials)).isEqualTo("key-2");
  }

  @Test
  public void currentDelegate_fileChangedWithinInterval_keepsPreviousKey() throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();

    writeKey("key-2", Instant.ofEpochSecond(2_000));
    ticker.advance(CHECK_INTERVAL.minusSeconds(1));

    assertThat(keyId(credentials)).isEqualTo("key-1");
  }

  @Test
  public void currentDelegate_invalidFile_keepsPreviousKeyUntilFileIsValid() throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();
    // Same length as the key-2 file below, so only a recorded version could explain a reload.
    String malformed =
        Strings.padEnd("{", Utf8.encodedLength(serviceAccountJson("key-2").toString()), ' ');

    Files.writeString(keyFile, malformed);
    Files.setLastModifiedTime(keyFile, FileTime.from(Instant.ofEpochSecond(2_000)));
    ticker.advance(CHECK_INTERVAL);
    assertThat(keyId(credentials)).isEqualTo("key-1");

    // Same modification time and size as the failed load, so this also checks that the failed
    // load did not record the new file version.
    writeKey("key-2", Instant.ofEpochSecond(2_000));
    ticker.advance(CHECK_INTERVAL);
    assertThat(keyId(credentials)).isEqualTo("key-2");
  }

  @Test
  public void currentDelegate_fileChangedToNonServiceAccountKey_keepsPreviousKey()
      throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();

    writeExternalAccountFile();
    Files.setLastModifiedTime(keyFile, FileTime.from(Instant.ofEpochSecond(2_000)));
    ticker.advance(CHECK_INTERVAL);

    assertThat(keyId(credentials)).isEqualTo("key-1");
  }

  @Test
  public void currentDelegate_fileDeleted_keepsPreviousKey() throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();

    Files.delete(keyFile);
    ticker.advance(CHECK_INTERVAL);

    assertThat(keyId(credentials)).isEqualTo("key-1");
  }

  @Test
  public void currentDelegate_inPlaceWriteWithSameModifiedTimeAndSize_keepsPreviousKey()
      throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();

    writeKey("key-2", Instant.ofEpochSecond(1_000));
    ticker.advance(CHECK_INTERVAL);

    assertThat(keyId(credentials)).isEqualTo("key-1");
  }

  @Test
  public void currentDelegate_atomicReplaceWithSameModifiedTime_usesNewKey() throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();
    Path newFile = tempFolder.getRoot().toPath().resolve("key.json.tmp");
    Files.writeString(newFile, serviceAccountJson("key-2").toString());
    Files.setLastModifiedTime(newFile, FileTime.from(Instant.ofEpochSecond(1_000)));

    Files.move(
        newFile, keyFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    ticker.advance(CHECK_INTERVAL);

    assertThat(keyId(credentials)).isEqualTo("key-2");
  }

  @Test
  public void getRequestMetadataSync_unscopedKey_signsJwtWithCurrentKeyAndHostAudience()
      throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();

    Map<String, List<String>> metadata = credentials.getRequestMetadata(SERVICE_URI);
    assertThat(jwtField(metadata, /* part= */ 0, "kid")).isEqualTo("key-1");
    assertThat(jwtField(metadata, /* part= */ 1, "aud"))
        .isEqualTo("https://logging.googleapis.com/");

    writeKey("key-2", Instant.ofEpochSecond(2_000));
    ticker.advance(CHECK_INTERVAL);

    metadata = credentials.getRequestMetadata(SERVICE_URI);
    assertThat(jwtField(metadata, /* part= */ 0, "kid")).isEqualTo("key-2");
  }

  @Test
  public void getRequestMetadataAsync_executorRejects_reportsFailure() throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();
    ticker.advance(CHECK_INTERVAL);
    AtomicReference<Throwable> failure = new AtomicReference<>();

    credentials.getRequestMetadata(
        SERVICE_URI,
        task -> {
          throw new RejectedExecutionException("shut down");
        },
        new RequestMetadataCallback() {
          @Override
          public void onSuccess(Map<String, List<String>> metadata) {
            throw new AssertionError("Unexpected success");
          }

          @Override
          public void onFailure(Throwable exception) {
            failure.set(exception);
          }
        });

    assertThat(failure.get()).isInstanceOf(RejectedExecutionException.class);
  }

  @Test
  public void getRequestMetadataAsync_unscopedKey_signsJwtWithCurrentKeyAndFullAudience()
      throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();

    Map<String, List<String>> metadata = requestMetadataAsync(credentials, directExecutor());
    assertThat(jwtField(metadata, /* part= */ 0, "kid")).isEqualTo("key-1");
    assertThat(jwtField(metadata, /* part= */ 1, "aud")).isEqualTo(SERVICE_URI.toString());

    writeKey("key-2", Instant.ofEpochSecond(2_000));
    ticker.advance(CHECK_INTERVAL);

    metadata = requestMetadataAsync(credentials, directExecutor());
    assertThat(jwtField(metadata, /* part= */ 0, "kid")).isEqualTo("key-2");
  }

  @Test
  public void getRequestMetadataAsync_checkNotDue_answersOnCallerThread() throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();
    List<Runnable> queuedTasks = new ArrayList<>();

    Map<String, List<String>> metadata = requestMetadataAsync(credentials, queuedTasks::add);

    assertThat(queuedTasks).isEmpty();
    assertThat(jwtField(metadata, /* part= */ 0, "kid")).isEqualTo("key-1");
  }

  @Test
  public void getRequestMetadataAsync_checkDue_reloadsOnExecutor() throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();
    writeKey("key-2", Instant.ofEpochSecond(2_000));
    ticker.advance(CHECK_INTERVAL);
    List<Runnable> queuedTasks = new ArrayList<>();
    AtomicReference<Map<String, List<String>>> result = new AtomicReference<>();

    credentials.getRequestMetadata(SERVICE_URI, queuedTasks::add, recordingCallback(result));

    // The file check runs on the executor, not on the (possibly gRPC transport) caller thread.
    assertThat(result.get()).isNull();
    assertThat(queuedTasks).hasSize(1);

    queuedTasks.get(0).run();

    assertThat(jwtField(result.get(), /* part= */ 0, "kid")).isEqualTo("key-2");
  }

  @Test
  public void createScoped_appliesScopesAndKeepsReloading() throws Exception {
    RotatableKeyFileCredentials scoped =
        (RotatableKeyFileCredentials) createCredentials().createScoped(ImmutableList.of(SCOPE));

    assertThat(scoped.createScopedRequired()).isFalse();
    assertThat(scoped.getScopes()).containsExactly(SCOPE);
    assertThat(scoped.currentDelegate().getScopes()).containsExactly(SCOPE);

    writeKey("key-2", Instant.ofEpochSecond(2_000));
    ticker.advance(CHECK_INTERVAL);

    assertThat(keyId(scoped)).isEqualTo("key-2");
    assertThat(scoped.currentDelegate().getScopes()).containsExactly(SCOPE);
  }

  @Test
  public void getRequestMetadataAsync_scopedKeyCheckNotDueExecutorRejects_reportsFailure()
      throws Exception {
    RotatableKeyFileCredentials scoped =
        (RotatableKeyFileCredentials) createCredentials().createScoped(ImmutableList.of(SCOPE));
    AtomicReference<Throwable> failure = new AtomicReference<>();
    AtomicInteger answers = new AtomicInteger();

    // The scoped key schedules its token fetch on the executor, which rejects it.
    scoped.getRequestMetadata(
        SERVICE_URI,
        task -> {
          throw new RejectedExecutionException("shut down");
        },
        new RequestMetadataCallback() {
          @Override
          public void onSuccess(Map<String, List<String>> metadata) {
            answers.incrementAndGet();
          }

          @Override
          public void onFailure(Throwable exception) {
            answers.incrementAndGet();
            failure.set(exception);
          }
        });

    assertThat(failure.get()).isInstanceOf(RejectedExecutionException.class);
    assertThat(answers.get()).isEqualTo(1);
  }

  @Test
  public void createScoped_afterIdleParent_checksFileWhenDue() throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();
    writeKey("key-2", Instant.ofEpochSecond(2_000));
    ticker.advance(CHECK_INTERVAL);

    RotatableKeyFileCredentials scoped =
        (RotatableKeyFileCredentials) credentials.createScoped(ImmutableList.of(SCOPE));

    assertThat(keyId(scoped)).isEqualTo("key-2");
  }

  @Test
  public void createScoped_onlyDefaultScopes_appliesDefaultScopes() throws Exception {
    RotatableKeyFileCredentials scoped =
        (RotatableKeyFileCredentials)
            createCredentials().createScoped(ImmutableList.of(), ImmutableList.of(SCOPE));

    assertThat(scoped.createScopedRequired()).isFalse();
  }

  @Test
  public void createScoped_nullScopes_treatedAsEmpty() throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();

    RotatableKeyFileCredentials oneArg =
        (RotatableKeyFileCredentials) credentials.createScoped((List<String>) null);
    RotatableKeyFileCredentials twoArg =
        (RotatableKeyFileCredentials) credentials.createScoped(null, null);

    assertThat(oneArg.getScopes()).isEmpty();
    assertThat(oneArg.createScopedRequired()).isTrue();
    assertThat(twoArg.getScopes()).isEmpty();
    assertThat(twoArg.createScopedRequired()).isTrue();
  }

  @Test
  public void getQuotaProjectId_returnsCurrentKeyValue() throws Exception {
    JsonObject json = serviceAccountJson("key-1");
    json.addProperty("quota_project_id", "fake-quota-project");
    Files.writeString(keyFile, json.toString());

    assertThat(createCredentials().getQuotaProjectId()).isEqualTo("fake-quota-project");
  }

  @Test
  public void refresh_unscopedKey_refreshesJwtWithoutTokenExchange() throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();

    // An OAuth token exchange would need the network and fail here.
    credentials.refresh();
    credentials.refreshIfExpired();

    Map<String, List<String>> metadata = requestMetadataAsync(credentials, directExecutor());
    assertThat(jwtField(metadata, /* part= */ 0, "kid")).isEqualTo("key-1");
  }

  @Test
  public void toBuilder_throwsUnsupportedOperationException() throws Exception {
    RotatableKeyFileCredentials credentials = createCredentials();

    assertThrows(UnsupportedOperationException.class, credentials::toBuilder);
  }

  private RotatableKeyFileCredentials createCredentials() throws IOException {
    return RotatableKeyFileCredentials.create(keyFile, CHECK_INTERVAL, ticker);
  }

  private void writeKey(String keyId, Instant modifiedTime) throws IOException {
    Files.writeString(keyFile, serviceAccountJson(keyId).toString());
    Files.setLastModifiedTime(keyFile, FileTime.from(modifiedTime));
  }

  /** Writes a workload identity federation file, a type this class must reject. */
  private void writeExternalAccountFile() throws IOException {
    JsonObject credentialSource = new JsonObject();
    credentialSource.addProperty("file", "/tmp/token");
    JsonObject json = new JsonObject();
    json.addProperty("type", "external_account");
    json.addProperty("audience", "//iam.googleapis.com/projects/1/locations/global/fake");
    json.addProperty("subject_token_type", "urn:ietf:params:oauth:token-type:jwt");
    json.addProperty("token_url", "https://sts.googleapis.com/v1/token");
    json.add("credential_source", credentialSource);
    Files.writeString(keyFile, json.toString());
  }

  private static JsonObject serviceAccountJson(String keyId) {
    JsonObject json = new JsonObject();
    json.addProperty("type", "service_account");
    json.addProperty("project_id", "fake-project");
    json.addProperty("private_key_id", keyId);
    json.addProperty("private_key", PRIVATE_KEY_PEM.get());
    json.addProperty("client_email", "fake-sa@fake-project.iam.gserviceaccount.com");
    json.addProperty("client_id", "1234567890");
    return json;
  }

  private static String keyId(RotatableKeyFileCredentials credentials) {
    ServiceAccountCredentials delegate = credentials.currentDelegate();
    return delegate.getPrivateKeyId();
  }

  /** Gets request metadata through the async path that gRPC uses. */
  private static Map<String, List<String>> requestMetadataAsync(
      RotatableKeyFileCredentials credentials, Executor executor) {
    AtomicReference<Map<String, List<String>>> result = new AtomicReference<>();
    credentials.getRequestMetadata(SERVICE_URI, executor, recordingCallback(result));
    assertThat(result.get()).isNotNull();
    return result.get();
  }

  private static RequestMetadataCallback recordingCallback(
      AtomicReference<Map<String, List<String>>> result) {
    return new RequestMetadataCallback() {
      @Override
      public void onSuccess(Map<String, List<String>> metadata) {
        result.set(metadata);
      }

      @Override
      public void onFailure(Throwable exception) {
        throw new AssertionError("Unexpected failure", exception);
      }
    };
  }

  /**
   * Returns a string field of the bearer JWT: part 0 is the header, part 1 the payload. Only a
   * locally signed JWT has these fields; an OAuth access token does not.
   */
  private static String jwtField(Map<String, List<String>> metadata, int part, String field) {
    String authorization = metadata.get("Authorization").get(0);
    assertThat(authorization).startsWith("Bearer ");
    String encoded =
        Splitter.on('.').splitToList(authorization.substring("Bearer ".length())).get(part);
    return JsonParser.parseString(new String(Base64.getUrlDecoder().decode(encoded), UTF_8))
        .getAsJsonObject()
        .get(field)
        .getAsString();
  }

  private static String generatePrivateKeyPem() {
    KeyPairGenerator generator;
    try {
      generator = KeyPairGenerator.getInstance("RSA");
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("RSA is not supported", e);
    }
    generator.initialize(2048);
    return "-----BEGIN PRIVATE KEY-----\n"
        + Base64.getMimeEncoder(64, "\n".getBytes(UTF_8))
            .encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
        + "\n-----END PRIVATE KEY-----\n";
  }

  /** A manual ticker; guava-testlib's FakeTicker is not available in the open-source build. */
  private static final class FakeTicker extends Ticker {
    private long nanos;

    @Override
    public long read() {
      return nanos;
    }

    private void advance(Duration duration) {
      nanos += duration.toNanos();
    }
  }
}
