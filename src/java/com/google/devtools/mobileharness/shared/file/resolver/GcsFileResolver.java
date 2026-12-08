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

package com.google.devtools.mobileharness.shared.file.resolver;

import com.google.auto.value.AutoValue;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.flogger.FluentLogger;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.deviceinfra.shared.util.file.remote.constant.RemoteFileType;
import com.google.devtools.mobileharness.api.model.error.BasicErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.shared.file.resolver.FileResolver.ResolveResult;
import com.google.devtools.mobileharness.shared.file.resolver.FileResolver.ResolveSource;
import com.google.devtools.mobileharness.shared.util.file.checksum.proto.ChecksumProto.Algorithm;
import com.google.devtools.mobileharness.shared.util.file.checksum.proto.ChecksumProto.Checksum;
import com.google.devtools.mobileharness.shared.util.file.remote.GcsCredentialUtil;
import com.google.devtools.mobileharness.shared.util.file.remote.GcsUri;
import com.google.devtools.mobileharness.shared.util.file.remote.GcsUtil;
import com.google.devtools.mobileharness.shared.util.file.remote.GcsUtil.GcsParams;
import com.google.devtools.mobileharness.shared.util.file.remote.GcsUtilFactory;
import com.google.devtools.mobileharness.shared.util.path.PathUtil;
import com.google.devtools.mobileharness.shared.util.path.PathValidator;
import com.google.devtools.mobileharness.shared.util.system.SystemUtil;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.annotation.Nullable;
import javax.inject.Inject;

/** File resolver for resolving GCS file. */
public class GcsFileResolver extends AbstractFileResolver {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  public static final String PARAM_GCS_SERVICE_ACCOUNT = "gcs_service_account";

  private static final Pattern GCS_PATH_PATTERN =
      Pattern.compile("^gs://(?<bucket>[^/]+)/(?<path>.+)$");

  private final LoadingCache<GcsKey, GcsUtil> gcsUtilCache;

  @AutoValue
  abstract static class GcsKey {
    abstract String bucket();

    abstract GcsUtil.CredentialType credentialType();

    static GcsKey create(String bucket, GcsUtil.CredentialType credentialType) {
      return new AutoValue_GcsFileResolver_GcsKey(bucket, credentialType);
    }
  }

  @AutoValue
  abstract static class ParseResult {
    abstract GcsKey gcsKey();

    // The object path in GCS relative to the bucket.
    abstract String objectPath();

    static ParseResult create(GcsKey gcsKey, String objectPath) {
      return new AutoValue_GcsFileResolver_ParseResult(gcsKey, objectPath);
    }
  }

  @Inject
  public GcsFileResolver(
      @Nullable ListeningExecutorService executorService, SystemUtil systemUtil) {
    super(executorService);
    CacheLoader<GcsKey, GcsUtil> cacheLoader =
        new CacheLoader<>() {
          @Override
          public GcsUtil load(GcsKey key) throws MobileHarnessException {
            return createGcsUtil(key.bucket(), key.credentialType());
          }
        };
    gcsUtilCache = CacheBuilder.newBuilder().build(cacheLoader);
  }

  @Override
  protected boolean shouldActuallyResolve(ResolveSource resolveSource) {
    return resolveSource.path().startsWith(RemoteFileType.GCS.prefix());
  }

  @Override
  protected ResolveResult actuallyResolve(ResolveSource resolveSource)
      throws MobileHarnessException, InterruptedException {
    ParseResult parseResult = parseGcsPath(resolveSource);
    String bucket = parseResult.gcsKey().bucket();
    String filePath = parseResult.objectPath();
    String localPath = PathUtil.join(resolveSource.targetDir(), bucket, filePath);
    Path localFilePath =
        validateLocalPath(resolveSource.targetDir(), bucket, localPath, resolveSource.path());
    String gcsPath = String.format("gs://%s/%s", bucket, filePath);
    GcsUtil gcsUtil = getGcsUtil(parseResult.gcsKey());

    logger.atInfo().log("Downloading GCS file %s to %s", gcsPath, localPath);
    gcsUtil.copyFileOrDirectoryToLocal(gcsPath, localFilePath);
    Optional<String> checksum = gcsUtil.getDecodedCrc32c(Path.of(filePath));
    return ResolveResult.of(
        ImmutableList.of(
            ResolvedFile.create(localPath, checksum.orElse(null), resolveSource.path())),
        ImmutableMap.of(),
        resolveSource);
  }

  @Override
  protected Optional<Checksum> computeChecksum(ResolveSource resolveSource)
      throws MobileHarnessException, InterruptedException {
    ParseResult parseResult = parseGcsPath(resolveSource);
    GcsUtil gcsUtil = getGcsUtil(parseResult.gcsKey());
    return gcsUtil
        .getCrc32cBytes(Path.of(parseResult.objectPath()))
        .map(crc32c ->
            Checksum.newBuilder().setAlgorithm(Algorithm.GCS_CRC32C).setData(crc32c).build());
  }

  private ParseResult parseGcsPath(ResolveSource resolveSource) throws MobileHarnessException {
    String fileOrDirPath = resolveSource.path();
    Matcher matcher = GCS_PATH_PATTERN.matcher(fileOrDirPath);
    if (!matcher.matches()) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_ILLEGAL_PATH_ERROR,
          String.format("Illegal GCS file path: %s", fileOrDirPath));
    }

    String bucket = matcher.group("bucket");
    String filePath = matcher.group("path");
    if (!GcsUri.isValidBucketName(bucket)) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_ILLEGAL_PATH_ERROR,
          String.format("Illegal GCS bucket name in path: %s", fileOrDirPath));
    }
    Path parsedObjectPath;
    try {
      parsedObjectPath = Path.of(filePath);
    } catch (InvalidPathException e) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_ILLEGAL_PATH_ERROR,
          String.format("Illegal GCS file path: %s", fileOrDirPath),
          e);
    }
    if (parsedObjectPath.getNameCount() == 0 || PathValidator.hasDotSegment(filePath)) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_ILLEGAL_PATH_ERROR,
          String.format("Illegal GCS file path: %s", fileOrDirPath));
    }
    GcsUtil.CredentialType credentialType =
        GcsCredentialUtil.getGcsResolverCredentialType(
            resolveSource.parameters().get(PARAM_GCS_SERVICE_ACCOUNT));

    return ParseResult.create(GcsKey.create(bucket, credentialType), filePath);
  }

  @VisibleForTesting
  static Path validateLocalPath(String targetDir, String bucket, String localPath, String gcsUri)
      throws MobileHarnessException {
    Path targetDirPath;
    Path bucketDirPath;
    Path rawLocalPath;
    try {
      targetDirPath = Path.of(targetDir).toAbsolutePath().normalize();
      bucketDirPath = targetDirPath.resolve(bucket).normalize();
      rawLocalPath = Path.of(localPath);
    } catch (InvalidPathException e) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_ILLEGAL_PATH_ERROR,
          String.format("Illegal local path %s for GCS file %s", localPath, gcsUri),
          e);
    }
    Path normalizedLocalPath = rawLocalPath.toAbsolutePath().normalize();
    if (!PathValidator.isStrictlyWithin(targetDirPath, bucketDirPath)
        || !PathValidator.isStrictlyWithin(bucketDirPath, normalizedLocalPath)) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_ILLEGAL_PATH_ERROR,
          String.format(
              "Resolved local path %s escapes target directory %s for GCS file %s",
              localPath, targetDir, gcsUri));
    }
    // Return rawLocalPath so relative targetDir values stay consistent with ResolvedFile's
    // localPath; parseGcsPath already rejected dot segments and normalizedLocalPath is verified.
    return rawLocalPath;
  }

  private GcsUtil getGcsUtil(GcsKey gcsKey) throws MobileHarnessException {
    try {
      return gcsUtilCache.get(gcsKey);
    } catch (ExecutionException e) {
      if (e.getCause() instanceof MobileHarnessException mhe) {
        throw mhe;
      } else {
        throw new AssertionError("Should not happen.", e);
      }
    }
  }

  @VisibleForTesting
  GcsUtil createGcsUtil(String bucket, GcsUtil.CredentialType credentialType)
      throws MobileHarnessException {
    return GcsUtilFactory.create(
        new GcsParams(
            "mobile-harness-file-resolver", bucket, GcsParams.Scope.READ_ONLY, credentialType));
  }
}
