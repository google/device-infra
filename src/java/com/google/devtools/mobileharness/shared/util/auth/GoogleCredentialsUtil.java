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

import com.google.auth.oauth2.GoogleCredentials;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.flogger.FluentLogger;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Optional;
import javax.annotation.Nullable;

/** Utility for loading rotatable service account key-file credentials and ADC. */
public final class GoogleCredentialsUtil {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /** Supplies Application Default Credentials (overridable in tests). */
  @FunctionalInterface
  public interface ApplicationDefaultCredentialsSupplier {
    GoogleCredentials get() throws IOException;
  }

  private GoogleCredentialsUtil() {}

  /**
   * Loads {@link RotatableKeyFileCredentials} from {@code credFilePath}, applying {@code scopes}
   * when non-empty.
   *
   * @throws IOException if the path is empty, invalid, unreadable, or not a valid service account
   *     key file
   */
  public static GoogleCredentials loadRotatableKeyFileCredentials(
      String credFilePath, Collection<String> scopes) throws IOException {
    Path path =
        CredentialFileUtil.validateReadableFile(credFilePath)
            .orElseThrow(() -> new IOException("Empty credential file path"));
    return loadRotatableKeyFileCredentials(path, scopes);
  }

  /**
   * Loads {@link RotatableKeyFileCredentials} from an already-validated {@code path}, applying
   * {@code scopes} when non-empty.
   *
   * @throws IOException if the file cannot be read or is not a valid service account key file
   */
  public static GoogleCredentials loadRotatableKeyFileCredentials(
      Path path, Collection<String> scopes) throws IOException {
    RotatableKeyFileCredentials credentials = RotatableKeyFileCredentials.create(path);
    logger.atInfo().log("Using local credential file: %s", path);
    return scopes.isEmpty() ? credentials : credentials.createScoped(scopes);
  }

  /**
   * Loads Application Default Credentials from {@code adcSupplier}, applying {@code scopes} when
   * non-empty.
   *
   * @throws IOException if Application Default Credentials cannot be loaded
   */
  public static GoogleCredentials loadApplicationDefaultCredentials(
      Collection<String> scopes, ApplicationDefaultCredentialsSupplier adcSupplier)
      throws IOException {
    GoogleCredentials credentials = adcSupplier.get();
    logApplicationDefaultCredentials(credentials);
    return scopes.isEmpty() ? credentials : credentials.createScoped(scopes);
  }

  /** Returns whether Application Default Credentials can be loaded in this environment. */
  public static boolean hasApplicationDefaultCredentials() {
    return hasApplicationDefaultCredentials(GoogleCredentials::getApplicationDefault);
  }

  @VisibleForTesting
  static boolean hasApplicationDefaultCredentials(
      ApplicationDefaultCredentialsSupplier adcSupplier) {
    try {
      return adcSupplier.get() != null;
    } catch (IOException e) {
      logger.atInfo().withCause(e).log("Failed to get Application Default Credentials");
      return false;
    }
  }

  /**
   * Loads {@link RotatableKeyFileCredentials} from {@code credFilePath} when set (scoped to {@code
   * keyFileScopes} if non-empty), or Application Default Credentials from {@code adcSupplier}
   * otherwise (scoped to {@code adcScopes} if non-empty).
   */
  public static GoogleCredentials loadCredentials(
      @Nullable String credFilePath,
      Collection<String> keyFileScopes,
      Collection<String> adcScopes,
      ApplicationDefaultCredentialsSupplier adcSupplier)
      throws IOException {
    Optional<Path> path = CredentialFileUtil.validateReadableFile(credFilePath);
    if (path.isPresent()) {
      return loadRotatableKeyFileCredentials(path.get(), keyFileScopes);
    }
    return loadApplicationDefaultCredentials(adcScopes, adcSupplier);
  }

  private static void logApplicationDefaultCredentials(GoogleCredentials credentials) {
    logger.atInfo().log(
        "Using Application Default Credentials (%s).", credentials.getClass().getSimpleName());
  }
}
