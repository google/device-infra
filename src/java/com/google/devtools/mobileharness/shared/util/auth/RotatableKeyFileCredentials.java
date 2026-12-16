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

import com.google.auth.RequestMetadataCallback;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.ServiceAccountCredentials;
import com.google.auth.oauth2.ServiceAccountJwtAccessCredentials;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Ticker;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import com.google.errorprone.annotations.concurrent.GuardedBy;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.annotation.Nullable;

/**
 * {@link GoogleCredentials} loaded from a service account JSON key file that is read again when the
 * file changes.
 *
 * <p>Writing a rotated key to the file switches the process to the new key within {@link
 * #DEFAULT_CHECK_INTERVAL}, without restarting it. If the changed file can't be read or parsed (for
 * example while it is being written), the previous credentials stay in use and the file is checked
 * again after the next interval. Writers should still replace the file atomically.
 *
 * <p>Only {@code service_account} key files are accepted, so an untrusted file can't make this
 * class run external-account flows. Tokens are cached in the current key's credentials, not in this
 * object, so {@link #getAccessToken()} (final in {@code OAuth2Credentials}) always returns null
 * here; use {@link #getRequestMetadata} instead. {@link #createDelegated} is not supported and
 * returns this object unchanged, like the {@code GoogleCredentials} default.
 *
 * <p>Thread-safe: concurrent {@code getRequestMetadata}, {@code refresh} and {@code createScoped}
 * calls are safe, and at most one thread checks the file at a time.
 */
@SuppressWarnings("serial") // Never serialized; holds a Path and a Ticker.
public final class RotatableKeyFileCredentials extends GoogleCredentials {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  @VisibleForTesting static final Duration DEFAULT_CHECK_INTERVAL = Duration.ofMinutes(1);

  /** Token endpoints a key file may name; any other {@code token_uri} is rejected. */
  private static final ImmutableSet<URI> ALLOWED_TOKEN_SERVER_URIS =
      ImmutableSet.of(
          URI.create("https://oauth2.googleapis.com/token"),
          URI.create("https://accounts.google.com/o/oauth2/token"));

  /** Credentials built from one version of the key file. */
  private static final class LoadedKey {
    /** The key with this object's scopes applied. */
    private final ServiceAccountCredentials credentials;

    /**
     * For unscoped keys, a JWT credential that caches signed tokens per audience and uses the full
     * request URI as the audience, as gRPC does when it sees {@code ServiceAccountCredentials}.
     */
    @Nullable private final ServiceAccountJwtAccessCredentials jwtCredentials;

    private LoadedKey(
        ServiceAccountCredentials credentials,
        @Nullable ServiceAccountJwtAccessCredentials jwtCredentials) {
      this.credentials = credentials;
      this.jwtCredentials = jwtCredentials;
    }
  }

  private final Path path;
  private final ImmutableList<String> scopes;
  private final ImmutableList<String> defaultScopes;
  private final Ticker ticker;
  private final long checkIntervalNanos;

  private final Object lock = new Object();

  /** File attributes of the version that {@link #loadedKey} was built from. */
  @GuardedBy("lock")
  private FileVersion loadedFileVersion;

  /** Unscoped credentials parsed from the file. */
  @GuardedBy("lock")
  private ServiceAccountCredentials baseCredentials;

  private volatile LoadedKey loadedKey;

  private volatile long lastCheckNanos;

  /** Loads credentials from {@code path}. Fails if the file can't be read or parsed now. */
  public static RotatableKeyFileCredentials create(Path path) throws IOException {
    return create(path, DEFAULT_CHECK_INTERVAL, Ticker.systemTicker());
  }

  @VisibleForTesting
  static RotatableKeyFileCredentials create(Path path, Duration checkInterval, Ticker ticker)
      throws IOException {
    FileVersion fileVersion = FileVersion.read(path);
    return new RotatableKeyFileCredentials(
        path,
        ImmutableList.of(),
        ImmutableList.of(),
        checkInterval.toNanos(),
        ticker,
        fileVersion,
        load(path),
        ticker.read());
  }

  private RotatableKeyFileCredentials(
      Path path,
      ImmutableList<String> scopes,
      ImmutableList<String> defaultScopes,
      long checkIntervalNanos,
      Ticker ticker,
      FileVersion loadedFileVersion,
      ServiceAccountCredentials baseCredentials,
      long lastCheckNanos) {
    this.path = path;
    this.scopes = scopes;
    this.defaultScopes = defaultScopes;
    this.checkIntervalNanos = checkIntervalNanos;
    this.ticker = ticker;
    this.loadedFileVersion = loadedFileVersion;
    this.baseCredentials = baseCredentials;
    this.loadedKey = buildLoadedKey(baseCredentials);
    this.lastCheckNanos = lastCheckNanos;
  }

  // The next four results don't change across reloads, so they skip the file check.
  @Override
  public boolean createScopedRequired() {
    return loadedKey.credentials.createScopedRequired();
  }

  @Override
  public GoogleCredentials createScoped(@Nullable Collection<String> newScopes) {
    return createScoped(newScopes, /* newDefaultScopes= */ null);
  }

  @Override
  public GoogleCredentials createScoped(
      @Nullable Collection<String> newScopes, @Nullable Collection<String> newDefaultScopes) {
    synchronized (lock) {
      return new RotatableKeyFileCredentials(
          path,
          newScopes == null ? ImmutableList.of() : ImmutableList.copyOf(newScopes),
          newDefaultScopes == null ? ImmutableList.of() : ImmutableList.copyOf(newDefaultScopes),
          checkIntervalNanos,
          ticker,
          loadedFileVersion,
          baseCredentials,
          // Keep the parent's schedule, so a copy of a stale key checks the file when due.
          lastCheckNanos);
    }
  }

  @Override
  public String getAuthenticationType() {
    return loadedKey.credentials.getAuthenticationType();
  }

  @Override
  public boolean hasRequestMetadata() {
    return loadedKey.credentials.hasRequestMetadata();
  }

  @Override
  public boolean hasRequestMetadataOnly() {
    return loadedKey.credentials.hasRequestMetadataOnly();
  }

  /**
   * Blocking path, used by HTTP callers. Unscoped keys sign a JWT whose audience is {@code
   * https://{host}/}, as {@code ServiceAccountCredentials} does.
   */
  @Override
  public Map<String, List<String>> getRequestMetadata(URI uri) throws IOException {
    return currentKey().credentials.getRequestMetadata(uri);
  }

  /**
   * Async path, used by gRPC. Unscoped keys sign a cached JWT whose audience is the full request
   * URI, as gRPC does for {@code ServiceAccountCredentials}.
   */
  @Override
  public void getRequestMetadata(URI uri, Executor executor, RequestMetadataCallback callback) {
    OnceCallback onceCallback = new OnceCallback(callback);
    if (!isCheckDue()) {
      requestMetadata(loadedKey, uri, executor, onceCallback);
      return;
    }
    // The check reads the file system, and callers may be on a gRPC transport thread.
    try {
      executor.execute(() -> requestMetadata(currentKey(), uri, executor, onceCallback));
    } catch (RuntimeException e) {
      // Without an answer, gRPC never finishes applying metadata and calls without a deadline hang.
      onceCallback.failIfUnanswered(e);
    }
  }

  @Override
  public void refresh() throws IOException {
    LoadedKey key = currentKey();
    if (key.jwtCredentials != null) {
      // Clears the cached JWTs; an OAuth refresh of an unscoped key would ask for an empty scope.
      key.jwtCredentials.refresh();
    } else {
      key.credentials.refresh();
    }
  }

  @Override
  public void refreshIfExpired() throws IOException {
    LoadedKey key = currentKey();
    // Cached JWTs are re-signed before they expire, so unscoped keys need no refresh here.
    if (key.jwtCredentials == null) {
      key.credentials.refreshIfExpired();
    }
  }

  @Override
  public AccessToken refreshAccessToken() throws IOException {
    return currentKey().credentials.refreshAccessToken();
  }

  @Override
  @Nullable
  public String getQuotaProjectId() {
    return currentKey().credentials.getQuotaProjectId();
  }

  @Override
  public String getUniverseDomain() throws IOException {
    return currentKey().credentials.getUniverseDomain();
  }

  /** Returns the scopes applied to the credentials loaded from the file. */
  public ImmutableList<String> getScopes() {
    return scopes;
  }

  /**
   * Not supported: a builder copy would carry neither the key nor the reloading, and would only
   * fail on its first refresh. Inherited helpers such as {@code createWithQuotaProject} use it.
   */
  @Override
  public Builder toBuilder() {
    throw new UnsupportedOperationException("RotatableKeyFileCredentials cannot be copied");
  }

  @Override
  public String toString() {
    return "RotatableKeyFileCredentials{path=" + path + ", scopes=" + scopes + "}";
  }

  @Override
  public boolean equals(@Nullable Object obj) {
    return this == obj;
  }

  @Override
  public int hashCode() {
    return System.identityHashCode(this);
  }

  /** Returns the scoped credentials of the current key, reloading the file if it changed. */
  @VisibleForTesting
  ServiceAccountCredentials currentDelegate() {
    return currentKey().credentials;
  }

  private static void requestMetadata(
      LoadedKey key, URI uri, Executor executor, OnceCallback callback) {
    try {
      if (key.jwtCredentials != null) {
        key.jwtCredentials.getRequestMetadata(uri, executor, callback);
      } else {
        key.credentials.getRequestMetadata(uri, executor, callback);
      }
    } catch (RuntimeException e) {
      // For example RejectedExecutionException when scheduling a token refresh.
      callback.failIfUnanswered(e);
    }
  }

  /**
   * Answers a {@link RequestMetadataCallback} at most once. gRPC fails with {@code
   * IllegalStateException} on a second answer, which would hide the original error.
   */
  private static final class OnceCallback implements RequestMetadataCallback {
    private final RequestMetadataCallback delegate;
    private final AtomicBoolean answered = new AtomicBoolean();

    private OnceCallback(RequestMetadataCallback delegate) {
      this.delegate = delegate;
    }

    @Override
    public void onSuccess(Map<String, List<String>> metadata) {
      if (!answered.getAndSet(true)) {
        delegate.onSuccess(metadata);
      }
    }

    @Override
    public void onFailure(Throwable exception) {
      if (!answered.getAndSet(true)) {
        delegate.onFailure(exception);
      }
    }

    /** Reports {@code e} if nothing answered yet; otherwise rethrows it to the caller. */
    private void failIfUnanswered(RuntimeException e) {
      if (answered.getAndSet(true)) {
        throw e;
      }
      delegate.onFailure(e);
    }
  }

  private boolean isCheckDue() {
    return ticker.read() - lastCheckNanos >= checkIntervalNanos;
  }

  /** Returns the current key, reloading the file if it changed since the last load. */
  private LoadedKey currentKey() {
    if (!isCheckDue()) {
      return loadedKey;
    }
    synchronized (lock) {
      long now = ticker.read();
      if (now - lastCheckNanos < checkIntervalNanos) {
        return loadedKey;
      }
      lastCheckNanos = now;
      try {
        FileVersion fileVersion = FileVersion.read(path);
        if (!fileVersion.equals(loadedFileVersion)) {
          ServiceAccountCredentials reloaded = load(path);
          // Build everything before publishing, so a failure leaves all state on the old key.
          LoadedKey reloadedKey = buildLoadedKey(reloaded);
          baseCredentials = reloaded;
          loadedKey = reloadedKey;
          loadedFileVersion = fileVersion;
          logger.atInfo().log("Reloaded credentials from changed file %s", path);
        }
      } catch (IOException | RuntimeException e) {
        logger.atWarning().withCause(e).log(
            "Failed to reload credentials from %s, keeping the previous credentials", path);
      }
      return loadedKey;
    }
  }

  private LoadedKey buildLoadedKey(ServiceAccountCredentials base) {
    ServiceAccountCredentials scoped =
        scopes.isEmpty() && defaultScopes.isEmpty()
            ? base
            : (ServiceAccountCredentials) base.createScoped(scopes, defaultScopes);
    if (!scoped.createScopedRequired()) {
      return new LoadedKey(scoped, /* jwtCredentials= */ null);
    }
    return new LoadedKey(
        scoped,
        ServiceAccountJwtAccessCredentials.newBuilder()
            .setClientId(scoped.getClientId())
            .setClientEmail(scoped.getClientEmail())
            .setPrivateKey(scoped.getPrivateKey())
            .setPrivateKeyId(scoped.getPrivateKeyId())
            .setQuotaProjectId(scoped.getQuotaProjectId())
            .build());
  }

  private static ServiceAccountCredentials load(Path path) throws IOException {
    ServiceAccountCredentials credentials;
    try (InputStream stream = Files.newInputStream(path)) {
      // Rejects every type other than service_account with IOException.
      credentials = ServiceAccountCredentials.fromStream(stream);
    } catch (RuntimeException e) {
      // Malformed JSON or wrong-typed fields surface as unchecked exceptions.
      throw new IOException("Malformed credential file " + path, e);
    }
    // A token refresh posts a signed assertion to token_uri, so only allow Google's endpoints.
    if (!ALLOWED_TOKEN_SERVER_URIS.contains(credentials.getTokenServerUri())) {
      throw new IOException(
          "Credential file "
              + path
              + " names an untrusted token_uri "
              + credentials.getTokenServerUri());
    }
    return credentials;
  }

  /**
   * Identifies one version of the key file. The file key (inode) also catches an atomic replacement
   * that keeps the modification time or lands within the same timestamp tick.
   */
  private static final class FileVersion {
    private final FileTime lastModifiedTime;
    private final long size;
    @Nullable private final Object fileKey;

    private FileVersion(FileTime lastModifiedTime, long size, @Nullable Object fileKey) {
      this.lastModifiedTime = lastModifiedTime;
      this.size = size;
      this.fileKey = fileKey;
    }

    private static FileVersion read(Path path) throws IOException {
      BasicFileAttributes attributes = Files.readAttributes(path, BasicFileAttributes.class);
      return new FileVersion(
          attributes.lastModifiedTime(), attributes.size(), attributes.fileKey());
    }

    @Override
    public boolean equals(@Nullable Object obj) {
      if (!(obj instanceof FileVersion other)) {
        return false;
      }
      return lastModifiedTime.equals(other.lastModifiedTime)
          && size == other.size
          && Objects.equals(fileKey, other.fileKey);
    }

    @Override
    public int hashCode() {
      return Objects.hash(lastModifiedTime, size, fileKey);
    }
  }
}
