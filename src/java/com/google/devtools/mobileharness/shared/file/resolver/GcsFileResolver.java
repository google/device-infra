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

import static java.nio.charset.StandardCharsets.UTF_8;

import com.google.auto.value.AutoValue;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.cache.CacheBuilder;
import com.google.common.cache.CacheLoader;
import com.google.common.cache.LoadingCache;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.flogger.FluentLogger;
import com.google.common.hash.Hashing;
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
import com.google.devtools.mobileharness.shared.util.file.remote.GcsUtil.GcsApiObject;
import com.google.devtools.mobileharness.shared.util.file.remote.GcsUtil.GcsParams;
import com.google.devtools.mobileharness.shared.util.file.remote.GcsUtil.ObjectVersion;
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

  /**
   * The resolving parameter which has the fingerprint of a single object name the version of the
   * object that was resolved: a hash of its bucket, name and generation, which no other object and
   * no other version of it has. Without it the fingerprint is the CRC32C of the bytes, which
   * different files can share.
   */
  public static final String PARAM_VERSION_FINGERPRINT = "version_fingerprint";

  /**
   * The resolving parameter which leaves a single object where it is, resolved to its own path and
   * the fingerprint of {@link #PARAM_VERSION_FINGERPRINT}, for a caller that reads it with {@link
   * #resolveStreamableObject}. A directory, and an object that cannot be streamed, is downloaded.
   */
  public static final String PARAM_LAZY_RESOLVE = "lazy_resolve";

  /** Tells the fingerprint of a version from the checksums other resolvers report. */
  private static final String VERSION_FINGERPRINT_PREFIX = "gcs_";

  /** Downloads of an object that is replaced while each of them runs, before giving up. */
  private static final int MAX_VERSION_DOWNLOAD_ATTEMPTS = 2;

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

  /**
   * A single object whose bytes can be read as streams, as {@link #resolveStreamableObject} finds
   * it.
   *
   * @param description names the object and its version, for logs
   * @param size number of bytes of the object
   * @param fingerprint the fingerprint of the version that {@code opener} reads, as {@link
   *     #PARAM_VERSION_FINGERPRINT} has it
   * @param opener streams byte ranges of that version, and fails once the object is replaced
   */
  public record StreamableObject(
      String description, long size, String fingerprint, GcsUtil.RangeStreamOpener opener) {}

  /** A single object and the version of it that was live when it was looked up. */
  private record VersionedObject(String bucket, Path objectPath, ObjectVersion version) {

    String fingerprint() {
      return versionFingerprint(bucket, objectPath.toString(), version.generation());
    }

    GcsApiObject pinned() {
      return GcsApiObject.create(objectPath, version.generation());
    }

    /** Returns whether byte ranges of the object are the bytes its {@code size} counts. */
    boolean isStreamable() {
      return version.size() > 0 && !version.hasContentEncoding();
    }

    @Override
    public String toString() {
      return String.format("gs://%s/%s#%d", bucket, objectPath, version.generation());
    }
  }

  /**
   * Returns the parameters to resolve a GCS file with.
   *
   * @param serviceAccount the service account to read the file as, null or empty for the default
   * @param versionFingerprint see {@link #PARAM_VERSION_FINGERPRINT}
   * @param lazyResolve see {@link #PARAM_LAZY_RESOLVE}
   */
  public static ImmutableMap<String, String> createParameters(
      @Nullable String serviceAccount, boolean versionFingerprint, boolean lazyResolve) {
    ImmutableMap.Builder<String, String> parameters = ImmutableMap.builder();
    if (serviceAccount != null && !serviceAccount.isEmpty()) {
      parameters.put(PARAM_GCS_SERVICE_ACCOUNT, serviceAccount);
    }
    if (versionFingerprint) {
      parameters.put(PARAM_VERSION_FINGERPRINT, "true");
    }
    if (lazyResolve) {
      parameters.put(PARAM_LAZY_RESOLVE, "true");
    }
    return parameters.buildOrThrow();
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

    boolean lazyResolve = isSet(resolveSource, PARAM_LAZY_RESOLVE);
    if (lazyResolve || isSet(resolveSource, PARAM_VERSION_FINGERPRINT)) {
      Optional<VersionedObject> object = findSingleObject(gcsUtil, parseResult, gcsPath);
      if (object.isPresent()) {
        if (lazyResolve && object.get().isStreamable()) {
          logger.atInfo().log("Leaving GCS file %s where it is", object.get());
          return ResolveResult.of(
              ImmutableList.of(
                  ResolvedFile.create(
                      resolveSource.path(), object.get().fingerprint(), resolveSource.path())),
              ImmutableMap.of(),
              resolveSource);
        }
        String fingerprint = downloadVersion(gcsUtil, object.get(), localFilePath);
        return ResolveResult.of(
            ImmutableList.of(ResolvedFile.create(localPath, fingerprint, resolveSource.path())),
            ImmutableMap.of(),
            resolveSource);
      }
    }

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

  /**
   * Returns the generation of the object under {@link #PARAM_VERSION_FINGERPRINT} or {@link
   * #PARAM_LAZY_RESOLVE}, so that a cached result is not served for an object replaced since.
   */
  @Override
  protected Optional<String> computeVersion(ResolveSource resolveSource)
      throws MobileHarnessException, InterruptedException {
    if (!isSet(resolveSource, PARAM_VERSION_FINGERPRINT)
        && !isSet(resolveSource, PARAM_LAZY_RESOLVE)) {
      return Optional.empty();
    }
    ParseResult parseResult = parseGcsPath(resolveSource);
    return findObject(getGcsUtil(parseResult.gcsKey()), parseResult)
        .map(object -> Long.toString(object.version().generation()));
  }

  /**
   * Returns the object that {@code resolveSource} names, with an opener that streams its bytes
   * without writing them to local disk, or empty if there is no such object or it cannot be
   * streamed, in which case the caller is to resolve it instead.
   *
   * <p>The object is not told from a directory of its name. A caller that streams what {@link
   * #PARAM_LAZY_RESOLVE} left where it is has the fingerprint of a single object, and is to stream
   * the object only if this is still its fingerprint.
   */
  public Optional<StreamableObject> resolveStreamableObject(ResolveSource resolveSource)
      throws MobileHarnessException, InterruptedException {
    ParseResult parseResult = parseGcsPath(resolveSource);
    GcsUtil gcsUtil = getGcsUtil(parseResult.gcsKey());
    return findObject(gcsUtil, parseResult)
        .filter(VersionedObject::isStreamable)
        .map(object ->
            new StreamableObject(
                object.toString(),
                object.version().size(),
                object.fingerprint(),
                (offset, length, totalLength, sink) ->
                    gcsUtil.streamFileRange(object.pinned(), offset, length, sink)));
  }

  /**
   * Returns a fingerprint that only version {@code generation} of object {@code objectName} of
   * {@code bucket} has. A version never changes, so the fingerprint stands for its bytes.
   */
  @VisibleForTesting
  static String versionFingerprint(String bucket, String objectName, long generation) {
    return VERSION_FINGERPRINT_PREFIX
        + Hashing.sha256()
            .hashString(String.format("%s/%s#%d", bucket, objectName, generation), UTF_8);
  }

  private static boolean isSet(ResolveSource resolveSource, String parameter) {
    return Boolean.parseBoolean(resolveSource.parameters().get(parameter));
  }

  /**
   * Returns the object {@code gcsPath} names and its live version if it is resolved as a single
   * object rather than as a directory, or empty.
   */
  private static Optional<VersionedObject> findSingleObject(
      GcsUtil gcsUtil, ParseResult parseResult, String gcsPath)
      throws MobileHarnessException, InterruptedException {
    return toObjectPath(parseResult).isPresent() && gcsUtil.isSingleFile(gcsPath)
        ? findObject(gcsUtil, parseResult)
        : Optional.empty();
  }

  /**
   * Returns the object {@code parseResult} names and its live version, or empty if there is no such
   * object, or its name or version cannot be pinned.
   */
  private static Optional<VersionedObject> findObject(GcsUtil gcsUtil, ParseResult parseResult)
      throws MobileHarnessException, InterruptedException {
    Optional<Path> objectPath = toObjectPath(parseResult);
    if (objectPath.isEmpty()) {
      return Optional.empty();
    }
    return gcsUtil
        .getObjectVersion(objectPath.get())
        .map(version ->
            new VersionedObject(parseResult.gcsKey().bucket(), objectPath.get(), version));
  }

  /**
   * Returns the name of the object as a path, or empty if a path does not keep the name as it is,
   * e.g. "a//b", and so would be read as another object.
   */
  private static Optional<Path> toObjectPath(ParseResult parseResult) {
    Path objectPath = Path.of(parseResult.objectPath());
    return objectPath.toString().equals(parseResult.objectPath())
        ? Optional.of(objectPath)
        : Optional.empty();
  }

  /**
   * Downloads {@code object} to {@code localFile} and returns the fingerprint of the version
   * downloaded, which is a later one if the object is replaced while it is downloaded.
   */
  private static String downloadVersion(GcsUtil gcsUtil, VersionedObject object, Path localFile)
      throws MobileHarnessException, InterruptedException {
    VersionedObject current = object;
    for (int attempt = 1; ; attempt++) {
      logger.atInfo().log("Downloading GCS file %s to %s", current, localFile);
      try {
        gcsUtil.copyFileToLocal(current.pinned(), localFile);
        return current.fingerprint();
      } catch (MobileHarnessException e) {
        if (attempt >= MAX_VERSION_DOWNLOAD_ATTEMPTS || !gcsUtil.isCausedByObjectNotFound(e)) {
          throw e;
        }
        Optional<ObjectVersion> live;
        try {
          live = gcsUtil.getObjectVersion(current.objectPath());
        } catch (MobileHarnessException versionFailure) {
          e.addSuppressed(versionFailure);
          throw e;
        }
        if (live.isEmpty() || live.get().generation() == current.version().generation()) {
          throw e;
        }
        logger.atInfo().withCause(e).log(
            "GCS file %s was replaced while it was downloaded", current);
        current = new VersionedObject(current.bucket(), current.objectPath(), live.get());
      }
    }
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
