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
import com.google.common.base.Strings;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Collection;
import java.util.Optional;
import javax.annotation.Nullable;

/** Utility for resolving and loading credential files and Application Default Credentials. */
public class CredentialFileUtil {
  private static final FluentLogger logger = FluentLogger.forEnclosingClass();
  private static final LocalFileUtil localFileUtil = new LocalFileUtil();

  /** Supplies Application Default Credentials (overridable in tests). */
  @FunctionalInterface
  public interface ApplicationDefaultCredentialsSupplier {
    GoogleCredentials get() throws IOException;
  }

  private CredentialFileUtil() {}

  /**
   * Validates that {@code credFilePath} is a readable regular file and returns its {@link Path}, or
   * empty when {@code credFilePath} is null or empty.
   *
   * @throws IOException if the path syntax is invalid or does not refer to a readable regular file
   */
  public static Optional<Path> validateReadableFile(@Nullable String credFilePath)
      throws IOException {
    if (Strings.isNullOrEmpty(credFilePath)) {
      return Optional.empty();
    }
    Path credPath;
    try {
      credPath = Path.of(credFilePath);
    } catch (InvalidPathException e) {
      throw new IOException("Invalid credential file path: " + credFilePath, e);
    }
    if (!localFileUtil.isFileExist(credPath) || !Files.isReadable(credPath)) {
      throw new IOException("Credential file is not a readable regular file: " + credFilePath);
    }
    return Optional.of(credPath);
  }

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
        validateReadableFile(credFilePath)
            .orElseThrow(() -> new IOException("Empty credential file path"));
    return loadRotatableKeyFileCredentials(path, scopes);
  }

  private static GoogleCredentials loadRotatableKeyFileCredentials(
      Path path, Collection<String> scopes) throws IOException {
    logger.atInfo().log("Using local credential file: %s", path);
    RotatableKeyFileCredentials credentials = RotatableKeyFileCredentials.create(path);
    return scopes.isEmpty() ? credentials : credentials.createScoped(scopes);
  }

  /**
   * Loads Application Default Credentials, applying {@code scopes} when non-empty.
   *
   * @throws IOException if Application Default Credentials cannot be loaded
   */
  public static GoogleCredentials loadApplicationDefaultCredentials(Collection<String> scopes)
      throws IOException {
    return loadApplicationDefaultCredentials(scopes, GoogleCredentials::getApplicationDefault);
  }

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
    Optional<Path> path = validateReadableFile(credFilePath);
    if (path.isPresent()) {
      return loadRotatableKeyFileCredentials(path.get(), keyFileScopes);
    }
    return loadApplicationDefaultCredentials(adcScopes, adcSupplier);
  }

  private static void logApplicationDefaultCredentials(GoogleCredentials credentials) {
    logger.atInfo().log(
        "Using Application Default Credentials (%s).", credentials.getClass().getSimpleName());
  }

  /** Returns the credential file. */
  public static Optional<String> getInternalServiceCredentialFile() {
    String internalServiceCredFile = Flags.internalServiceCredentialFile.get();
    if (internalServiceCredFile != null && localFileUtil.isFileExist(internalServiceCredFile)) {
      logger.atInfo().log(
          "Using local file from --internal_service_cred_file as internal service credential: %s",
          internalServiceCredFile);
      return Optional.of(internalServiceCredFile);
    }
    return Optional.empty();
  }

  /** Returns the credential file for file transfer. */
  public static Optional<String> getFileTransferCredentialFile(String bucket) {
    if (bucket.equals(Flags.fileTransferBucket.get())) {
      return getDefaultGcsCredentialFile();
    }
    return Optional.empty();
  }

  /** Returns the default GCS credential file. */
  public static Optional<String> getDefaultGcsCredentialFile() {
    String fileTransferCredFile = Flags.fileTransferCredFile.get();
    if (fileTransferCredFile != null && localFileUtil.isFileExist(fileTransferCredFile)) {
      logger.atInfo().log(
          "Using local file from --file_transfer_cred_file as default GCS credential: %s",
          fileTransferCredFile);
      return Optional.of(fileTransferCredFile);
    }
    return Optional.empty();
  }

  /** Returns the credential file for GCS file resolver. */
  public static Optional<String> getGcsResolverCredentialFile() {
    if (Flags.gcsResolverCredentialFile.get() != null) {
      return Optional.of(Flags.gcsResolverCredentialFile.get());
    }

    return getDefaultGcsCredentialFile();
  }
}
