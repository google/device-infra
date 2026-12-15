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

package com.google.devtools.mobileharness.shared.util.file.remote;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.util.concurrent.MoreExecutors.directExecutor;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.concurrent.TimeUnit.SECONDS;

import com.google.api.client.http.InputStreamContent;
import com.google.api.services.storage.model.StorageObject;
import com.google.auto.value.AutoOneOf;
import com.google.auto.value.AutoValue;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Strings;
import com.google.common.base.Throwables;
import com.google.common.flogger.FluentLogger;
import com.google.common.hash.HashCode;
import com.google.common.hash.Hashing;
import com.google.common.io.BaseEncoding;
import com.google.common.primitives.Bytes;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.model.error.BasicErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessExceptions;
import com.google.devtools.mobileharness.shared.util.concurrent.ThreadPools;
import com.google.devtools.mobileharness.shared.util.file.checksum.ChecksumUtil;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import com.google.devtools.mobileharness.shared.util.path.PathValidator;
import com.google.devtools.mobileharness.shared.util.system.SystemUtil;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.protobuf.ByteString;
import java.io.BufferedOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import javax.annotation.Nullable;

/** Utility class for operating with files using Google Cloud Storage. */
public abstract class GcsUtil {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /**
   * Maximum numbers of shards. It's a limitation of Google Cloud Storage. {@code
   * https://cloud.google.com/storage/docs/gsutil/commands/compose}.
   */
  protected static final int MAX_SHARD_COUNT = 32;

  /** Largest shard size used when auto-sizing a file to fit {@link #MAX_SHARD_COUNT} shards. */
  private static final long MAX_AUTO_SHARD_SIZE_BYTES = 2000L << 20;

  /**
   * Buffer and per-write chunk cap for positional shard downloads (256 KiB). Aggregates small
   * stream writes to cut syscalls and caps OpenJDK's thread-local temporary direct buffer cache
   * used by {@link FileChannel#write(ByteBuffer, long)} for heap buffers.
   */
  private static final int POSITIONAL_WRITE_BUFFER_BYTES = 256 * 1024;

  /**
   * Max number of metadata refreshes when an unpinned parallel download observes {@code NOT_FOUND}
   * on its auto-pinned generation (for example, an in-place rewrite or concurrent re-upload on an
   * unversioned bucket).
   */
  private static final int MAX_GENERATION_REFRESH_ATTEMPTS = 2;

  /** Opens a fresh {@link BufferedOutputStream} for one download attempt. */
  @FunctionalInterface
  protected interface OutputStreamOpener {
    BufferedOutputStream open() throws IOException, InterruptedException;
  }

  /** Receives a content stream of an exact byte length to upload to a GCS object or shard. */
  @FunctionalInterface
  public interface StreamSink {
    void accept(InputStream stream, long length) throws MobileHarnessException;
  }

  /** Opens a source stream (full object or byte range) and passes it to a {@link StreamSink}. */
  @FunctionalInterface
  public interface RangeStreamOpener {
    /**
     * Opens the byte range {@code [offset, offset + length)} of a {@code totalLength}-byte source
     * and passes its {@link InputStream} to {@code sink}.
     *
     * <p>When {@code offset == 0 && length == totalLength}, the implementation may open a full
     * stream without a byte-range header. Implementations must be safe to call concurrently for
     * disjoint ranges and repeatedly on retry, and must propagate {@link MobileHarnessException}
     * thrown by {@code sink} unchanged unless replacing it with a source read error so GCS retry
     * logic only retries genuine GCS sink failures.
     */
    void openRange(long offset, long length, long totalLength, StreamSink sink)
        throws MobileHarnessException, InterruptedException;
  }

  /** Carries a non-GCS {@link RangeStreamOpener} failure past GCS quota/network retry logic. */
  private static final class OpenerFailureException extends RuntimeException {
    private final MobileHarnessException cause;

    OpenerFailureException(MobileHarnessException cause) {
      super(cause);
      this.cause = cause;
    }

    MobileHarnessException cause() {
      return cause;
    }
  }

  /** Maximum attempts while meet network issue. */
  protected static final int MAX_ATTEMPTS = 5;

  /** Output signal when lab server has no space left. */
  protected static final String OUTPUT_NO_SPACE = "No space left on device";

  /**
   * Custom metadata key that {@link #renewIfOlderThan} stamps with the rewrite time, so every
   * renewal changes the metadata of the object and the rewrite never asks GCS for a no-op copy.
   */
  protected static final String RENEWED_AT_METADATA_KEY = "mh_renewed_at";

  /** Most rewrite calls made for one object before giving up. */
  protected static final int MAX_REWRITE_CALLS = 100;

  /** What {@link #renewIfOlderThan} did to an object. */
  public enum RenewResult {
    /** The object is not older than the threshold and was left untouched. */
    FRESH,
    /** The object was rewritten onto itself, so its lifecycle age restarts. */
    RENEWED,
    /**
     * Another writer replaced the generation read first, which renews the object as well, so it was
     * left untouched.
     */
    LOST_RACE,
    /** No such object. */
    MISSING,
  }

  /** What {@link #copyFromGcs} did. */
  public enum ServerCopyResult {
    /** GCS copied the source, so the object holds its bytes. */
    COPIED,
    /** No such source object. */
    SOURCE_MISSING,
    /**
     * The stored bytes of the source cannot be safely copied as an upload would send them: the
     * source has no generation, has a content encoding, differs in size or checksum from the local
     * copy, or was replaced during the copy.
     */
    SOURCE_UNSUITABLE,
    /** This implementation cannot have GCS copy an object. */
    UNSUPPORTED,
  }

  /**
   * The live version of an object, as {@link #getObjectVersion} reads it.
   *
   * @param generation identifies this version among all versions the object has had
   * @param size number of bytes the object stores
   * @param hasContentEncoding whether the object has a content encoding, in which case a reader can
   *     get it decoded, so neither {@code size} nor a byte range has to match the bytes read
   */
  public record ObjectVersion(long generation, long size, boolean hasContentEncoding) {}

  /** Thread pools for uploading/downloading GCS files in parallel. */
  protected static final class Holder {
    // Daemon threads do not block JVM exit; do not shut these pools down in a JVM shutdown hook,
    // which runs on SIGTERM while graceful server drain still needs in-flight shard transfers.
    static final ListeningExecutorService copyFileToCloudThreadpool =
        ThreadPools.createStandardThreadPoolWithMaxSize(
            "gcs-util-copy-file-to-cloud", Flags.gcsUtilThreads.getNonNull());
    static final ListeningExecutorService copyFileToLocalThreadpool =
        ThreadPools.createStandardThreadPoolWithMaxSize(
            "gcs-util-copy-file-to-local", Flags.gcsUtilThreads.getNonNull());

    private Holder() {}
  }

  /** Random number generator for creating temporary file. */
  protected static final Random random = new Random();

  /** File attribute view to save file attribute to. */
  private static final String ATTR_VIEW = "user";

  /** File attribute name to save file md5hash to. */
  private static final String MD5_ATTR_NAME = "md5hash";

  /** Credential type for GCS. */
  @AutoOneOf(CredentialType.Type.class)
  public abstract static class CredentialType {
    /** Type of credential. */
    public enum Type {
      NONE,
      ANONYMOUS,
      CREDENTIAL_FILE,
      APP_DEFAULT,
    }

    public abstract Type getType();

    public abstract void none();

    public abstract String credentialFile();

    public abstract void appDefault();

    public abstract void anonymous();

    public static CredentialType ofNone() {
      return AutoOneOf_GcsUtil_CredentialType.none();
    }

    public static CredentialType ofCredentialFile(String credentialFile) {
      return AutoOneOf_GcsUtil_CredentialType.credentialFile(credentialFile);
    }

    public static CredentialType ofAppDefault() {
      return AutoOneOf_GcsUtil_CredentialType.appDefault();
    }

    public static CredentialType ofAnonymous() {
      return AutoOneOf_GcsUtil_CredentialType.anonymous();
    }
  }

  /** Parameters about the Google Cloud Storage the client used. */
  public static class GcsParams {
    /**
     * Default application name for using GCS.
     *
     * <p>The application name is to be sent in the User-Agent header of Google API requests.
     */
    private static final String DEFAULT_APPLICATION_NAME = "mobile-harness-labserver";

    /** access scope of the client to the bucket. */
    public enum Scope {
      READ_ONLY("https://www.googleapis.com/auth/devstorage.read_only"),
      READ_WRITE("https://www.googleapis.com/auth/devstorage.read_write"),
      FULL_CONTROL("https://www.googleapis.com/auth/devstorage.full_control"),
      CLOUDPLATFORM_READ_ONLY("https://www.googleapis.com/auth/cloud-platform.read-only"),
      CLOUDPLATFORM("https://www.googleapis.com/auth/cloud-platform");
      public final String uri;

      Scope(String uri) {
        this.uri = uri;
      }
    }

    final String applicationName;
    final String bucketName;
    final CredentialType credentialType;
    final Scope scope;

    /**
     * Constructs CloudStorage Params given parameters about the storage.
     *
     * @param bucketName name of the bucket containing files
     * @param scope access scope of the service account
     * @param credentialType credential type of the service account
     */
    public GcsParams(String bucketName, Scope scope, CredentialType credentialType) {
      this(DEFAULT_APPLICATION_NAME, bucketName, scope, credentialType);
    }

    /**
     * Constructs CloudStorage Params given parameters about the storage.
     *
     * @param applicationName name of the Google Cloud application to send in the User-Agent header
     *     of Google API requests.
     * @param bucketName name of the bucket containing files
     * @param scope access scope of the service account
     * @param credentialType credential type of the service account
     */
    public GcsParams(
        String applicationName, String bucketName, Scope scope, CredentialType credentialType) {
      this.applicationName = applicationName;
      this.bucketName = bucketName;
      this.scope = scope;
      this.credentialType = credentialType;
    }
  }

  /**
   * Object used for making get, copy, and delete requests.
   *
   * <p>See https://cloud.google.com/storage/docs/json_api/v1/objects for details on how parameters
   * are used.
   */
  @AutoValue
  public abstract static class GcsApiObject {
    abstract Path path();

    abstract Optional<Long> generationNumber();

    public static GcsApiObject create(GcsUri gcsUri) {
      return create(gcsUri.objectPath());
    }

    public static GcsApiObject create(Path path) {
      return new AutoValue_GcsUtil_GcsApiObject(path, Optional.empty());
    }

    public static GcsApiObject create(Path path, Long generationNumber) {
      return new AutoValue_GcsUtil_GcsApiObject(path, Optional.of(generationNumber));
    }

    @Override
    public final String toString() {
      String toString = path().toString();
      if (generationNumber().isPresent()) {
        toString += "#" + generationNumber().get();
      }
      return toString;
    }
  }

  protected final GcsParams storageParams;

  protected final ChecksumUtil checksumUtil;

  protected final ChecksumUtil crc32cChecksumUtil;

  protected final LocalFileUtil localFileUtil;

  protected final SystemUtil systemUtil;

  private final Sleeper sleeper;

  /** Constructs a CloudStorageUtil given the related parameters about the storage. */
  protected GcsUtil(GcsParams storageParams) {
    this(
        storageParams,
        new ChecksumUtil(Hashing.murmur3_128()),
        new ChecksumUtil(Hashing.crc32c()),
        new LocalFileUtil(),
        new SystemUtil());
  }

  protected GcsUtil(
      GcsParams storageParams,
      ChecksumUtil checksumUtil,
      ChecksumUtil crc32cChecksumUtil,
      LocalFileUtil localFileUtil,
      SystemUtil systemUtil) {
    this(
        storageParams,
        checksumUtil,
        crc32cChecksumUtil,
        localFileUtil,
        systemUtil,
        Sleeper.defaultSleeper());
  }

  protected GcsUtil(
      GcsParams storageParams,
      ChecksumUtil checksumUtil,
      ChecksumUtil crc32cChecksumUtil,
      LocalFileUtil localFileUtil,
      SystemUtil systemUtil,
      Sleeper sleeper) {
    this.storageParams = storageParams;
    this.checksumUtil = checksumUtil;
    this.crc32cChecksumUtil = crc32cChecksumUtil;
    this.localFileUtil = localFileUtil;
    this.systemUtil = systemUtil;
    this.sleeper = sleeper;
  }

  /**
   * Makes sure the directory or file exists.
   *
   * @throws MobileHarnessException if the file or directory does not exist
   */
  public boolean fileOrDirExist(String fileOrDirPath) throws MobileHarnessException {
    return listFiles(fileOrDirPath).contains(fileOrDirPath);
  }

  /**
   * Copies the file or directory to local.
   *
   * @param gcsFileOrDir the file or directory to copy
   * @param localFileOrDir the local file or directory to copy to
   * @throws MobileHarnessException if failed to copy
   * @throws InterruptedException if interrupted
   */
  public void copyFileOrDirectoryToLocal(String gcsFileOrDir, Path localFileOrDir)
      throws MobileHarnessException, InterruptedException {
    GcsUri gcsUri = GcsUri.parseUri(gcsFileOrDir);
    Path gcsPath = gcsUri.objectPath();
    String gcsPathStr = gcsPath.toString();
    if (gcsPathStr.isEmpty()
        || PathValidator.hasDotSegment(gcsFileOrDir)
        || gcsPath.getNameCount() == 0) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_ILLEGAL_PATH_ERROR,
          String.format("Illegal GCS file path: %s", gcsFileOrDir));
    }
    if (isSingleFile(gcsFileOrDir)) {
      copyFileToLocal(gcsPath, localFileOrDir);
    } else {
      copyDirectoryToLocal(gcsPath, localFileOrDir);
    }
  }

  /**
   * Returns whether {@link #copyFileOrDirectoryToLocal} copies {@code gcsFileOrDir} as one object
   * rather than as a directory of objects.
   */
  public boolean isSingleFile(String gcsFileOrDir) throws MobileHarnessException {
    return !gcsFileOrDir.endsWith("/")
        && isFile(GcsUri.parseUri(gcsFileOrDir).objectPath().toString());
  }

  /**
   * Returns true if {@code fileOrDirPath} exists as a file object and has no child objects under
   * {@code fileOrDirPath + "/"}, or false if it is a directory or does not exist.
   */
  private boolean isFile(String fileOrDirPath) throws MobileHarnessException {
    List<String> files = listFiles(fileOrDirPath, "/");
    String dirPrefix = fileOrDirPath + "/";
    return files.contains(fileOrDirPath) && files.stream().noneMatch(f -> f.startsWith(dirPrefix));
  }

  /**
   * Copies the directory to local.
   *
   * @param gcsDirectory the directory to copy
   * @param localDirectory the local directory to copy to
   * @throws MobileHarnessException if failed to copy
   * @throws InterruptedException if interrupted
   */
  private void copyDirectoryToLocal(Path gcsDirectory, Path localDirectory)
      throws MobileHarnessException, InterruptedException {
    logger.atInfo().log("Copying directory from %s to %s", gcsDirectory, localDirectory);
    String dirPrefix = gcsDirectory + "/";

    Path normalizedLocalDir = localDirectory.toAbsolutePath().normalize();
    List<String> files = listFiles(dirPrefix);
    // Validate listed entries before preparing or writing local files to avoid partial downloads
    // on invalid names or lexical path collisions (containment is lexical without symlink
    // resolution, and conflict keys are case-sensitive).
    Map<Path, Path> downloads = new LinkedHashMap<>();
    for (String file : files) {
      if (file.endsWith("/")) { // Skip directories
        continue;
      }
      if (!file.startsWith(dirPrefix)) {
        throw new MobileHarnessException(
            BasicErrorId.GCS_ILLEGAL_PATH_ERROR,
            String.format(
                "Listed GCS object %s does not start with directory prefix %s", file, dirPrefix));
      }
      String relativePathStr = file.substring(dirPrefix.length());
      if (PathValidator.hasDotSegment(relativePathStr)) {
        logger.atWarning().atMostEvery(60, SECONDS).log(
            "Skipping listed GCS object %s under directory %s containing '.' or '..' segment",
            file, gcsDirectory);
        continue;
      }
      Path gcsObjectPath;
      Path relativePath;
      try {
        gcsObjectPath = Path.of(file);
        relativePath = Path.of(relativePathStr);
      } catch (InvalidPathException e) {
        throw new MobileHarnessException(
            BasicErrorId.GCS_ILLEGAL_PATH_ERROR,
            String.format("Illegal GCS object path %s under directory %s", file, gcsDirectory),
            e);
      }
      // Path.of collapses consecutive slashes on POSIX; reject keys that cannot be addressed
      // losslessly via Path-based GcsApiObject (e.g. "dir//file" -> "dir/file").
      if (!gcsObjectPath.toString().equals(file)) {
        throw new MobileHarnessException(
            BasicErrorId.GCS_ILLEGAL_PATH_ERROR,
            String.format(
                "Illegal GCS object path %s under directory %s: consecutive slashes are not"
                    + " representable",
                file, gcsDirectory));
      }
      Path dest = normalizedLocalDir.resolve(relativePath).normalize();
      if (!PathValidator.isStrictlyWithin(normalizedLocalDir, dest)
          || downloads.containsKey(dest)) {
        throw new MobileHarnessException(
            BasicErrorId.GCS_ILLEGAL_PATH_ERROR,
            String.format(
                "Illegal or conflicting destination path %s for GCS object %s under directory %s",
                dest, file, gcsDirectory));
      }
      downloads.put(dest, gcsObjectPath);
    }
    for (Map.Entry<Path, Path> entry : downloads.entrySet()) {
      for (Path ancestor = entry.getKey().getParent();
          ancestor != null && !ancestor.equals(normalizedLocalDir);
          ancestor = ancestor.getParent()) {
        if (downloads.containsKey(ancestor)) {
          throw new MobileHarnessException(
              BasicErrorId.GCS_ILLEGAL_PATH_ERROR,
              String.format(
                  "Conflicting GCS object paths %s and %s under directory %s",
                  downloads.get(ancestor), entry.getValue(), gcsDirectory));
        }
      }
    }

    localFileUtil.prepareDir(normalizedLocalDir);
    localFileUtil.grantFileOrDirFullAccess(normalizedLocalDir);
    for (Map.Entry<Path, Path> entry : downloads.entrySet()) {
      copyFileToLocal(entry.getValue(), entry.getKey());
    }
  }

  /**
   * Copy file from GCS to local, replace destination file with atomic move. Save md5hash as file
   * attribute.
   *
   * @param gcsFile gcs path to remote file.
   * @param localFile destination path to local file.
   * @throws MobileHarnessException when failed to download.
   * @throws InterruptedException when interrupted.
   */
  public void copyFileToLocalIfNotExist(String gcsFile, Path localFile)
      throws MobileHarnessException, InterruptedException {
    if (localFileUtil.isFileExist(localFile)) {
      logger.atInfo().log("Skip copy from %s to %s, file exist!", gcsFile, localFile);
    }
    try {
      logger.atInfo().log("Copying from %s to %s", gcsFile, localFile);
      localFileUtil.prepareDir(localFile.getParent());
      localFileUtil.grantFileOrDirFullAccess(localFile.getParent());
      Path tempLocalPath =
          Files.createTempFile(localFile.getParent(), localFile.getFileName().toString(), null);
      Path gcsPath = GcsUri.parseUri(gcsFile).objectPath();
      this.copyFileToLocal(gcsPath, tempLocalPath);
      localFileUtil.moveFileOrDir(tempLocalPath, localFile);
      localFileUtil.grantFileOrDirFullAccess(localFile);

      String md5 = this.getMd5Hash(gcsPath).orElse("");
      if (!md5.isEmpty()) {
        Files.setAttribute(localFile, ATTR_VIEW + ":" + MD5_ATTR_NAME, UTF_8.encode(md5));
      }
    } catch (IOException e) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_DOWNLOAD_FILE_ERROR,
          String.format("Fail to download file from %s to %s", gcsFile, localFile),
          e);
    }
  }

  /** Copies {@code gcsFile} from Google Cloud Storage to local {@code localFile}. */
  public void copyFileToLocal(GcsApiObject gcsFile, Path localFile)
      throws MobileHarnessException, InterruptedException {
    copyFileToLocal(gcsFile, localFile, 0, -1);
  }

  /** Copies {@code gcsFile} from Google Cloud Storage to local {@code localFile}. */
  public void copyFileToLocal(String gcsFile, String localFile)
      throws MobileHarnessException, InterruptedException {
    copyFileToLocal(GcsApiObject.create(Path.of(gcsFile)), Path.of(localFile));
  }

  /** Copies {@code gcsFile} from Google Cloud Storage to local {@code localFile}. */
  public void copyFileToLocal(Path gcsFile, Path localFile)
      throws MobileHarnessException, InterruptedException {
    logger.atInfo().log("Copying GCS file %s to local %s", gcsFile, localFile);
    copyFileToLocal(GcsApiObject.create(gcsFile), localFile);
  }

  /**
   * Copies bytes [from, from + size) from {@code gcsFile} to {@code localFile}.
   *
   * @param gcsFile file to download from GCS
   * @param localFile file to save in local
   * @param from byte offset to start; it should large or equal to 0
   * @param size size to download; -1 means no limitation;
   */
  protected void copyFileToLocal(GcsApiObject gcsFile, Path localFile, long from, long size)
      throws MobileHarnessException, InterruptedException {
    MobileHarnessExceptions.check(
        from >= 0,
        BasicErrorId.GCS_ILLEGAL_OFFSET,
        () -> "file offset should be a non negative position, but get " + from);
    localFileUtil.prepareParentDir(localFile);
    copyFileRangeToStream(
        gcsFile, localFile.toString(), from, size, () -> getOutputStream(localFile));
  }

  /**
   * Copies bytes {@code [from, from + size)} (or {@code [from, EOF)} when {@code size <= 0}) from
   * {@code gcsFile} into a fresh stream opened by {@code outputStreamOpener} on each attempt.
   */
  protected abstract void copyFileRangeToStream(
      GcsApiObject gcsFile,
      String targetInfo,
      long from,
      long size,
      OutputStreamOpener outputStreamOpener)
      throws MobileHarnessException, InterruptedException;

  /** Formats a byte-range download description for logs and error messages. */
  protected final String formatDownloadRangeInfo(
      GcsApiObject gcsFile, String targetInfo, long from, long size) {
    String rangeEnd = size > 0 ? Long.toString(from + size) : "EOF";
    return String.format(
        "file gs://%s/%s [%d, %s) to %s",
        storageParams.bucketName, gcsFile, from, rangeEnd, targetInfo);
  }

  /**
   * Returns the error to throw for {@code e}, which a download failed with: {@link
   * BasicErrorId#GCS_DOWNLOAD_FILE_NO_SPACE_ERROR} when the local disk is full, otherwise {@link
   * BasicErrorId#GCS_DOWNLOAD_FILE_ERROR} with {@code message}.
   */
  protected static MobileHarnessException toDownloadError(IOException e, String message) {
    if (Strings.nullToEmpty(e.getMessage()).contains(OUTPUT_NO_SPACE)) {
      return new MobileHarnessException(
          BasicErrorId.GCS_DOWNLOAD_FILE_NO_SPACE_ERROR,
          "Please clean the lab machine to make space for GCS file downloading",
          e);
    }
    return new MobileHarnessException(BasicErrorId.GCS_DOWNLOAD_FILE_ERROR, message, e);
  }

  /** Returns an {@link InterruptedException} with {@code message} and {@code cause}. */
  protected static InterruptedException toInterruptedException(String message, Throwable cause) {
    InterruptedException interrupted = new InterruptedException(message);
    interrupted.initCause(cause);
    return interrupted;
  }

  /**
   * Copies {@code gcsFile} from Google Cloud Storage to local {@code localFile}. file {@code
   * gcsFile} will be split into shards with size {@code shardSize} and copied in parallel.
   */
  public void copyFileToLocalInParallel(Path gcsFile, Path localFile, long shardSize)
      throws MobileHarnessException, InterruptedException {
    copyFileToLocalInParallel(GcsApiObject.create(gcsFile), localFile, shardSize);
  }

  /**
   * Copies {@code gcsFile} from Google Cloud Storage to local {@code localFile}. file {@code
   * gcsFile} will be split into shards with size {@code shardSize} and copied in parallel.
   *
   * <p>When {@code --gcs_util_parallel_download_use_pwrite} is enabled, a file of more than one
   * shard is downloaded to a private temporary file next to {@code localFile} ({@link
   * Files#createTempFile}) and moved over it once complete, so a failed download leaves an existing
   * {@code localFile} as it was.
   */
  public void copyFileToLocalInParallel(GcsApiObject gcsFile, Path localFile, long shardSize)
      throws MobileHarnessException, InterruptedException {
    if (Flags.gcsUtilParallelDownloadUsePwrite.getNonNull()) {
      copyFileToLocalInParallelWithPwrite(gcsFile, localFile, shardSize);
      return;
    }
    copyFileToLocalInParallelByMergingShards(gcsFile, localFile, shardSize);
  }

  // Interrupts shard download futures on failure or cancellation.
  @SuppressWarnings("Interruption")
  private void copyFileToLocalInParallelByMergingShards(
      GcsApiObject gcsFile, Path localFile, long shardSize)
      throws MobileHarnessException, InterruptedException {
    long fileSize = getGcsFileSize(gcsFile.path());
    if (shardSize <= 0) {
      logger.atWarning().log(
          "The shard size %s should not be a negative value. So copy with only one shard",
          shardSize);
      copyFileToLocal(gcsFile, localFile, 0, -1);
      return;
    }

    if (fileSize <= shardSize) {
      copyFileToLocal(gcsFile, localFile, 0, -1);
      return;
    }

    int shardCount = (int) Math.ceil(fileSize * 1.0 / shardSize);
    logger.atInfo().log(
        "Copying GCS file gs://%s/%s(size %d) to local %s in %s shards,",
        storageParams.bucketName, gcsFile.path(), fileSize, localFile, shardCount);

    String shardNamePrefix =
        String.format(".%s.%s", localFile.getFileName(), Integer.toUnsignedLong(random.nextInt()));
    Instant startTime = currentTime();
    List<ListenableFuture<?>> results = new ArrayList<>();
    List<Path> shards = new ArrayList<>();
    for (int i = 0; i < shardCount; i++) {
      Path localFileShard = localFile.resolveSibling(String.format("%s.%s", shardNamePrefix, i));
      long from = (long) i * shardSize;
      long size = i < shardCount - 1 ? shardSize : -1;
      shards.add(localFileShard);

      results.add(
          Holder.copyFileToLocalThreadpool.submit(() -> {
            try {
              copyFileToLocal(gcsFile, localFileShard, from, size);
            } catch (InterruptedException e) {
              // Restore the interrupt flag because throwing InterruptedException clears it,
              // which would cause the cleanup check in the finally block to fail.
              Thread.currentThread().interrupt();
              throw e;
            } finally {
              // Even if the blocking I/O in copyFileToLocal ignores the interrupt and finishes
              // the download, the thread's interrupt flag will still be set by
              // future.cancel(true).
              // We check the flag here to delete the orphaned shard if the task was cancelled.
              if (Thread.currentThread().isInterrupted()) {
                tryRemoveFile(localFileShard);
              }
            }
            return null;
          }));
    }

    ListenableFuture<?> future = Futures.whenAllSucceed(results).call(() -> null, directExecutor());
    try {
      future.get();
      logger.atInfo().log(
          "Downloaded the gcs file %s with %s shards to %s in %s",
          gcsFile, shards.size(), localFile, Duration.between(startTime, currentTime()));

      for (int i = 1; i < shards.size(); i++) {
        localFileUtil.appendToFile(shards.get(i), shards.get(0));
        // Removes each merged shard right away so the peak disk and page-cache usage stays around
        // the file size plus one shard instead of twice the file size.
        tryRemoveFile(shards.get(i));
        // tryRemoveFile() restores but does not throw on interruption, so stop merging here.
        if (Thread.interrupted()) {
          throw new InterruptedException("Interrupted while merging the split gcs file");
        }
      }
      logger.atInfo().log("Merged the split gcs file %s to one", gcsFile);

      if (localFileUtil.isFileOrDirExist(localFile)) {
        localFileUtil.removeFileOrDir(localFile);
      }
      localFileUtil.moveFileOrDir(shards.get(0), localFile);
      logger.atInfo().log("Moved the merged gcs file %s to %s", gcsFile, localFile);
    } catch (Throwable e) {
      future.cancel(true);
      for (ListenableFuture<?> res : results) {
        res.cancel(true);
      }
      tryRemoveFile(localFile);
      if (e instanceof InterruptedException interruptedException) {
        throw interruptedException;
      }
      throw new MobileHarnessException(
          BasicErrorId.GCS_DOWNLOAD_FILE_ERROR,
          String.format(
              "Failed to download GCS file gs://%s/%s to %s in parallel",
              storageParams.bucketName, gcsFile, localFile),
          e);
    } finally {
      // Remove all temporary files at last
      for (Path shard : shards) {
        tryRemoveFile(shard);
      }
    }
  }

  private void copyFileToLocalInParallelWithPwrite(
      GcsApiObject gcsFile, Path localFile, long shardSize)
      throws MobileHarnessException, InterruptedException {
    StorageObject metadata =
        getMetadata(gcsFile)
            .orElseThrow(() ->
                new MobileHarnessException(
                    BasicErrorId.GCS_NO_METADATA,
                    String.format(
                        "GCS file gs://%s/%s doesn't exist.", storageParams.bucketName, gcsFile)));
    if (shardSize <= 0) {
      logger.atWarning().log(
          "The shard size %s should not be a negative value. So copy with only one shard",
          shardSize);
      copyFileToLocal(gcsFile, localFile, 0, -1);
      return;
    }

    for (int generationRefresh = 0; ; generationRefresh++) {
      if (!Strings.isNullOrEmpty(metadata.getContentEncoding())) {
        // Transcoded objects can deliver a decoded byte length that differs from stored size or
        // ignore Range headers, so download them in a single stream.
        logger.atInfo().log(
            "GCS file gs://%s/%s has content-encoding %s; downloading in a single stream",
            storageParams.bucketName, gcsFile, metadata.getContentEncoding());
        copyFileToLocal(gcsFile, localFile, 0, -1);
        return;
      }
      long fileSize = metadata.getSize() != null ? metadata.getSize().longValue() : -1L;
      if (fileSize <= shardSize) {
        copyFileToLocal(gcsFile, localFile, 0, -1);
        return;
      }

      GcsApiObject pinnedGcsFile = pinGeneration(gcsFile, metadata);
      boolean autoPinnedGeneration =
          gcsFile.generationNumber().isEmpty() && pinnedGcsFile.generationNumber().isPresent();
      try {
        downloadShardsToLocal(pinnedGcsFile, localFile, fileSize, shardSize);
        return;
      } catch (MobileHarnessException e) {
        if (!autoPinnedGeneration || !isCausedByObjectNotFound(e)) {
          throw e;
        }
        StorageObject refreshedMetadata =
            getMetadata(gcsFile)
                .orElseThrow(() ->
                    new MobileHarnessException(
                        BasicErrorId.GCS_NO_METADATA,
                        String.format(
                            "GCS file gs://%s/%s doesn't exist.",
                            storageParams.bucketName, gcsFile),
                        e));
        Long failedGeneration = pinnedGcsFile.generationNumber().get();
        Long refreshedGeneration = refreshedMetadata.getGeneration();
        if (failedGeneration.equals(refreshedGeneration)) {
          throw e;
        }
        if (generationRefresh >= MAX_GENERATION_REFRESH_ATTEMPTS) {
          // The object exists and a later download can succeed, so the error is not the shard's
          // not-found error, which reads as a missing object.
          MobileHarnessException replaced =
              retryableDownloadError(
                  String.format(
                      "GCS file gs://%s/%s was replaced during each of %d parallel downloads",
                      storageParams.bucketName, gcsFile, generationRefresh + 1));
          replaced.addSuppressed(e);
          throw replaced;
        }
        logger.atInfo().log(
            "GCS file gs://%s/%s generation %d was replaced (now %s) during parallel download;"
                + " restarting download (refresh %d/%d)",
            storageParams.bucketName,
            gcsFile,
            failedGeneration,
            refreshedGeneration,
            generationRefresh + 1,
            MAX_GENERATION_REFRESH_ATTEMPTS);
        metadata = refreshedMetadata;
      }
    }
  }

  // Interrupts the combined shard future on failure or cancellation before unlinking the temp file.
  @SuppressWarnings("Interruption")
  private void downloadShardsToLocal(
      GcsApiObject pinnedGcsFile, Path localFile, long fileSize, long shardSize)
      throws MobileHarnessException, InterruptedException {
    long shardCountLong = (fileSize - 1) / shardSize + 1;
    if (shardCountLong > Integer.MAX_VALUE) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_DOWNLOAD_FILE_ERROR,
          String.format(
              "Too many shards (%d) to download gs://%s/%s (size %d, shardSize %d)",
              shardCountLong, storageParams.bucketName, pinnedGcsFile, fileSize, shardSize));
    }
    int shardCount = (int) shardCountLong;
    logger.atInfo().log(
        "Copying GCS file gs://%s/%s(size %d) to local %s in %s shards,",
        storageParams.bucketName, pinnedGcsFile, fileSize, localFile, shardCount);

    localFileUtil.prepareParentDir(localFile);
    Path tempFile = createParallelDownloadTempFile(localFile);
    Instant startTime = currentTime();
    AtomicBoolean cancelled = new AtomicBoolean(false);
    List<ListenableFuture<?>> results = new ArrayList<>(shardCount);
    ListenableFuture<?> future = null;
    boolean moved = false;
    try {
      for (int i = 0; i < shardCount; i++) {
        long from = (long) i * shardSize;
        long shardLen = i < shardCount - 1 ? shardSize : fileSize - from;
        results.add(
            Holder.copyFileToLocalThreadpool.submit(() -> {
              downloadShardToFile(pinnedGcsFile, tempFile, from, shardLen, cancelled);
              return null;
            }));
      }

      future = Futures.whenAllSucceed(results).call(() -> null, directExecutor());
      future.get();
      logger.atInfo().log(
          "Downloaded the gcs file %s with %d shards to %s in %s",
          pinnedGcsFile, shardCount, localFile, Duration.between(startTime, currentTime()));

      if (Thread.interrupted()) {
        throw new InterruptedException(
            "Interrupted before moving downloaded GCS file " + pinnedGcsFile);
      }
      moveTempFileAtomically(tempFile, localFile);
      moved = true;
      logger.atInfo().log("Moved the downloaded gcs file %s to %s", pinnedGcsFile, localFile);
    } catch (ExecutionException e) {
      // A shard that ran out of local disk space keeps its error ID, as a single-stream download
      // reports it.
      boolean diskFull =
          e.getCause() instanceof MobileHarnessException shardFailure
              && shardFailure.getErrorId() == BasicErrorId.GCS_DOWNLOAD_FILE_NO_SPACE_ERROR;
      throw new MobileHarnessException(
          diskFull
              ? BasicErrorId.GCS_DOWNLOAD_FILE_NO_SPACE_ERROR
              : BasicErrorId.GCS_DOWNLOAD_FILE_ERROR,
          String.format(
              "Failed to download GCS file gs://%s/%s to %s in parallel",
              storageParams.bucketName, pinnedGcsFile, localFile),
          e.getCause());
    } catch (RuntimeException e) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_DOWNLOAD_FILE_ERROR,
          String.format(
              "Failed to download GCS file gs://%s/%s to %s in parallel",
              storageParams.bucketName, pinnedGcsFile, localFile),
          e);
    } finally {
      if (!moved) {
        cancelled.set(true);
        if (future != null && !future.isDone()) {
          future.cancel(true);
        }
        cancelIncompleteFutures(results);
        tryDeleteTempFile(tempFile);
      }
    }
  }

  /**
   * Returns whether {@code throwable} or any of its causes reports that the object was not found.
   */
  public boolean isCausedByObjectNotFound(Throwable throwable) {
    for (Throwable cause : Throwables.getCausalChain(throwable)) {
      if (isObjectNotFound(cause)) {
        return true;
      }
    }
    return false;
  }

  private static GcsApiObject pinGeneration(GcsApiObject gcsFile, StorageObject metadata) {
    if (gcsFile.generationNumber().isPresent()) {
      return gcsFile;
    }
    Long generation = metadata.getGeneration();
    return generation != null ? GcsApiObject.create(gcsFile.path(), generation) : gcsFile;
  }

  private Path createParallelDownloadTempFile(Path localFile) throws MobileHarnessException {
    Path absolutePath = localFile.toAbsolutePath();
    Path parentDir = absolutePath.getParent();
    if (parentDir == null) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_DOWNLOAD_FILE_ERROR,
          String.format("Local destination path %s has no parent directory", localFile));
    }
    // Use Files.createTempFile for SecureRandom naming, exclusive creation (O_EXCL), and
    // owner-only permissions.
    try {
      return createTempFile(parentDir, "." + absolutePath.getFileName() + ".", ".tmp");
    } catch (IOException e) {
      throw toDownloadError(e, String.format("Failed to create temporary file for %s", localFile));
    }
  }

  @VisibleForTesting
  Path createTempFile(Path parentDir, String prefix, String suffix) throws IOException {
    return Files.createTempFile(parentDir, prefix, suffix);
  }

  private void downloadShardToFile(
      GcsApiObject gcsFile, Path tempFile, long from, long expectedLength, AtomicBoolean cancelled)
      throws MobileHarnessException, InterruptedException {
    AtomicReference<PositionalFileChannelOutputStream> lastAttemptStream = new AtomicReference<>();
    copyFileRangeToStream(
        gcsFile,
        tempFile.toString(),
        from,
        expectedLength,
        () -> {
          if (Thread.interrupted() || cancelled.get()) {
            throw new InterruptedException("Cancelled before opening shard at offset " + from);
          }
          return openPositionalOutputStream(tempFile, from, expectedLength, lastAttemptStream);
        });
    PositionalFileChannelOutputStream completedStream = lastAttemptStream.get();
    long actualBytes = completedStream != null ? completedStream.bytesWritten() : 0L;
    if (actualBytes != expectedLength) {
      throw retryableDownloadError(
          String.format(
              "Incomplete shard download for gs://%s/%s [%d, %d): expected %d bytes, wrote %d",
              storageParams.bucketName,
              gcsFile,
              from,
              from + expectedLength,
              expectedLength,
              actualBytes));
    }
  }

  /**
   * Returns a {@link BasicErrorId#GCS_DOWNLOAD_FILE_ERROR} for a download that is worth trying
   * again. Callers tell that by its {@link IOException} cause, as for a stream that a backend
   * failed to read.
   */
  private static MobileHarnessException retryableDownloadError(String detail) {
    return new MobileHarnessException(
        BasicErrorId.GCS_DOWNLOAD_FILE_ERROR, detail, new IOException(detail));
  }

  private static BufferedOutputStream openPositionalOutputStream(
      Path tempFile,
      long from,
      long expectedLength,
      AtomicReference<PositionalFileChannelOutputStream> lastAttemptStream)
      throws IOException {
    PositionalFileChannelOutputStream positionalStream =
        new PositionalFileChannelOutputStream(tempFile, from, expectedLength);
    lastAttemptStream.set(positionalStream);
    return new BufferedOutputStream(positionalStream, POSITIONAL_WRITE_BUFFER_BYTES);
  }

  // Interrupts remaining shard download futures on failure or cancellation.
  @SuppressWarnings("Interruption")
  private static void cancelIncompleteFutures(List<? extends Future<?>> futures) {
    for (Future<?> future : futures) {
      if (!future.isDone()) {
        future.cancel(true);
      }
    }
  }

  private static void moveTempFileAtomically(Path tempFile, Path localFile)
      throws MobileHarnessException {
    try {
      try {
        Files.move(
            tempFile,
            localFile,
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING);
      } catch (AtomicMoveNotSupportedException e) {
        Files.move(tempFile, localFile, StandardCopyOption.REPLACE_EXISTING);
      }
    } catch (IOException e) {
      throw toDownloadError(
          e, String.format("Failed to move temporary file %s to %s", tempFile, localFile));
    }
  }

  /** Gets the size of the GCS file {@code gcsFile}. */
  public long getGcsFileSize(Path gcsFile) throws MobileHarnessException, InterruptedException {
    StorageObject metadata =
        getMetadata(GcsApiObject.create(gcsFile))
            .orElseThrow(() ->
                new MobileHarnessException(
                    BasicErrorId.GCS_NO_METADATA,
                    String.format(
                        "GCS file gs://%s/%s doesn't exist.", storageParams.bucketName, gcsFile)));
    return metadata.getSize().longValue();
  }

  /** Remove {@code file} without throwing an exception. */
  private void tryRemoveFile(Path file) {
    // Clear the interrupt flag so that removeFileOrDir can execute without immediately
    // throwing an InterruptedException. We restore the interrupt flag in the finally block.
    boolean interrupted = Thread.interrupted();
    try {
      if (localFileUtil.isFileOrDirExist(file)) {
        localFileUtil.removeFileOrDir(file);
      }
    } catch (MobileHarnessException e) {
      logger.atWarning().withCause(e).log("Failed to remove temporary file: %s", file);
    } catch (InterruptedException e) {
      logger.atWarning().withCause(e).log("Interrupted when removing temporary file: %s", file);
      interrupted = true;
    } finally {
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }

  /** Deletes {@code file} without throwing an exception. */
  private static void tryDeleteTempFile(Path file) {
    try {
      Files.deleteIfExists(file);
    } catch (IOException e) {
      logger.atWarning().withCause(e).log("Failed to remove temporary file: %s", file);
    }
  }

  /**
   * {@link OutputStream} that writes a single shard sequentially into {@code [startPosition,
   * startPosition + maxBytes)} of an independent {@link FileChannel} via positional writes ({@code
   * pwrite}).
   */
  private static final class PositionalFileChannelOutputStream extends OutputStream {
    private final FileChannel channel;
    private final long startPosition;
    private final long maxBytes;
    private long bytesWritten;

    PositionalFileChannelOutputStream(Path file, long startPosition, long maxBytes)
        throws IOException {
      // Open without CREATE so a late shard cannot recreate an unlinked temp file, and give each
      // shard its own channel so interrupting one shard cannot close another's channel.
      this.channel = FileChannel.open(file, StandardOpenOption.WRITE);
      this.startPosition = startPosition;
      this.maxBytes = maxBytes;
    }

    long bytesWritten() {
      return bytesWritten;
    }

    @Override
    public void write(int b) throws IOException {
      write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(byte[] b, int off, int len) throws IOException {
      Objects.checkFromIndexSize(off, len, b.length);
      if (len == 0) {
        return;
      }
      if (len > maxBytes - bytesWritten) {
        throw new IOException(
            String.format(
                "Shard write overflow at offset %d: attempted to write %d bytes with %d of %d"
                    + " bytes remaining",
                startPosition + bytesWritten, len, maxBytes - bytesWritten, maxBytes));
      }
      int offset = off;
      int remaining = len;
      while (remaining > 0) {
        int chunkLen = Math.min(remaining, POSITIONAL_WRITE_BUFFER_BYTES);
        ByteBuffer buffer = ByteBuffer.wrap(b, offset, chunkLen);
        while (buffer.hasRemaining()) {
          int written = channel.write(buffer, startPosition + bytesWritten);
          if (written <= 0) {
            throw new IOException(
                "FileChannel.write made no progress at offset " + (startPosition + bytesWritten));
          }
          bytesWritten += written;
        }
        offset += chunkLen;
        remaining -= chunkLen;
      }
    }

    @Override
    public void close() throws IOException {
      channel.close();
    }
  }

  /** Gets name of bucket this util is connecting to. */
  public String getBucketName() {
    return storageParams.bucketName;
  }

  /** Checks if the GCS file {@code gcsFile} is compressed. */
  public boolean isCompressed(Path gcsFile) throws MobileHarnessException, InterruptedException {
    return getMetadata(GcsApiObject.create(gcsFile))
        .map(StorageObject::getContentType)
        .map(contentType -> contentType.equals("application/zip"))
        .orElse(false);
  }

  /**
   * Gets MD5 Hash of GCS file {@code gscFile}. Go to
   * https://cloud.google.com/storage/docs/composite-objects for more details.
   *
   * @return md5 of file {@code file}; or empty if {@code file} doesn't exist
   */
  public Optional<String> getMd5Hash(Path gcsFile)
      throws MobileHarnessException, InterruptedException {
    return getMd5Hash(GcsApiObject.create(gcsFile));
  }

  public Optional<String> getMd5Hash(GcsApiObject gcsFile)
      throws MobileHarnessException, InterruptedException {
    return getMetadata(gcsFile).map(StorageObject::getMd5Hash);
  }

  /**
   * Gets Crc32c of GCS file {@code gscFile}. Go to
   * https://cloud.google.com/storage/docs/composite-objects for more details.
   *
   * @return crc32c of file {@code file}; or empty if {@code file} doesn't exist
   */
  public Optional<String> getCrc32c(Path gcsFile)
      throws MobileHarnessException, InterruptedException {
    return getCrc32c(GcsApiObject.create(gcsFile));
  }

  /**
   * Gets Crc32c of GCS file {@code gscFile}. Go to
   * https://cloud.google.com/storage/docs/composite-objects for more details.
   *
   * @return crc32c of file {@code file}; or empty if {@code file} doesn't exist
   */
  public Optional<String> getCrc32c(GcsApiObject gcsFile)
      throws MobileHarnessException, InterruptedException {
    return getMetadata(gcsFile).map(StorageObject::getCrc32c);
  }

  /**
   * Gets the live version of GCS file {@code gcsFile}.
   *
   * @return empty if there is no such object, or its metadata carries no generation or no size
   */
  public Optional<ObjectVersion> getObjectVersion(Path gcsFile)
      throws MobileHarnessException, InterruptedException {
    Optional<StorageObject> metadata = getMetadata(GcsApiObject.create(gcsFile));
    if (metadata.isEmpty()
        || metadata.get().getGeneration() == null
        || metadata.get().getSize() == null) {
      return Optional.empty();
    }
    return Optional.of(
        new ObjectVersion(
            metadata.get().getGeneration(),
            metadata.get().getSize().longValue(),
            !Strings.isNullOrEmpty(metadata.get().getContentEncoding())));
  }

  /**
   * Gets Crc32c of GCS file {@code gscFile} in bytes. Go to
   * https://cloud.google.com/storage/docs/composite-objects for more details.
   *
   * @return crc32c of file {@code file}; or empty if {@code file} doesn't exist
   */
  public Optional<ByteString> getCrc32cBytes(Path gcsFile)
      throws MobileHarnessException, InterruptedException {
    return getCrc32c(gcsFile).map(s -> ByteString.copyFrom(BaseEncoding.base64().decode(s)));
  }

  /**
   * Gets Decoded crc32c of GCS file {@code gscFile}. Default crc32c of a GCS file is encoded by
   * base64 in big-endian byte order. Go to https://cloud.google.com/storage/docs/hashes-etags for
   * more details.
   *
   * @return crc32c of file {@code file}; or empty if {@code file} doesn't exist
   */
  public Optional<String> getDecodedCrc32c(Path gcsFile)
      throws MobileHarnessException, InterruptedException {
    return getCrc32c(gcsFile).map(this::decodeCrc32c);
  }

  /**
   * Decodes GCS {@code crc32c} into a standard one. Default crc32c of a GCS file is encoded by
   * base64 in big-endian byte order. Go to https://cloud.google.com/storage/docs/hashes-etags for
   * more details.
   */
  public String decodeCrc32c(String crc32c) {
    byte[] bytes = BaseEncoding.base64().decode(crc32c);
    Bytes.reverse(bytes);
    return HashCode.fromBytes(bytes).toString();
  }

  /** Encodes a standard {@code crc32c} into GCS compatible one. */
  public String encodeCrc32c(String crc32c) {
    byte[] bytes = HashCode.fromString(crc32c).asBytes();
    Bytes.reverse(bytes);
    return BaseEncoding.base64().encode(bytes);
  }

  /**
   * Calculates GCS compatible crc32c of {@code file}. GCS is using base64 encoded crc32c bytes in
   * big-endian order.,
   */
  public String calculateCrc32c(Path localFile) throws MobileHarnessException {
    byte[] bytes = crc32cChecksumUtil.fingerprintHashCode(localFile).asBytes();
    Bytes.reverse(bytes);
    return BaseEncoding.base64().encode(bytes);
  }

  /**
   * Calculates GCS compatible crc32c of {@code bytes}. GCS is using base64 encoded crc32c bytes in
   * big-endian order.,
   */
  public String calculateCrc32cOfBytes(byte[] bytes) {
    byte[] checksumBytes = crc32cChecksumUtil.fingerprintBytesHashCode(bytes).asBytes();
    Bytes.reverse(checksumBytes);
    return BaseEncoding.base64().encode(checksumBytes);
  }

  /**
   * Calculates the checksum of {@code localFile}.
   *
   * <p>The checksum algorithm is murmur3_128 now.
   */
  public String calculateChecksum(Path localFile) throws MobileHarnessException {
    return checksumUtil.fingerprint(localFile);
  }

  /** Return all the objects names beginning with this prefix. */
  public List<String> listFiles(String prefix) throws MobileHarnessException {
    return listFiles(prefix, "");
  }

  /**
   * Return the objects names beginning with this prefix in directory-like mode. Items will contain
   * only objects whose names, aside from the prefix, do not contain delimiter. Objects whose names,
   * aside from the prefix, contain delimiter will have their name, truncated after the delimiter,
   * returned in prefixes. Duplicate prefixes are omitted.
   *
   * @param prefix name of the objects' prefix
   * @param delimiter name of the objects' delimiter
   */
  public List<String> listFiles(String prefix, String delimiter) throws MobileHarnessException {
    return listFiles(prefix, delimiter, false);
  }

  /**
   * Return the objects names beginning with this prefix in directory-like mode. Items will contain
   * only objects whose names, aside from the prefix, do not contain delimiter. Objects whose names,
   * aside from the prefix, contain delimiter will have their name, truncated after the delimiter,
   * returned in prefixes. Duplicate prefixes are omitted.
   *
   * @param prefix name of the objects' prefix
   * @param delimiter name of the objects' delimiter
   * @param recursively whether to recursively list files
   */
  public abstract List<String> listFiles(String prefix, String delimiter, boolean recursively)
      throws MobileHarnessException;

  /**
   * Copies {@code localFile} to Google Cloud Storage file {@code gcsFile}.
   *
   * @param localFile path of source file
   * @param gcsFile name of the object in the cloud
   * @param contentType content type of the object in the cloud
   * @throws MobileHarnessException if failed to copy file
   */
  public void copyFileToCloud(String localFile, String gcsFile, String contentType)
      throws MobileHarnessException, InterruptedException {
    copyFileToCloud(Path.of(localFile), Path.of(gcsFile), contentType);
  }

  /**
   * Copies {@code localFile} to Google Cloud Storage file {@code gcsFile}.
   *
   * @param localFile path of source file
   * @param gcsFile name of the object in the cloud
   * @param contentType content type of the object in the cloud
   * @throws MobileHarnessException if failed to copy file
   */
  public void copyFileToCloud(Path localFile, Path gcsFile, String contentType)
      throws MobileHarnessException, InterruptedException {
    String fileInfo =
        String.format("local %s to gs://%s/%s", localFile, storageParams.bucketName, gcsFile);

    Instant startTime = currentTime();
    logger.atInfo().log("Uploading %s", fileInfo);
    retryIfMeetQuotaOrNetworkIssue(
        () -> {
          StorageObject metadata =
              new StorageObject().setName(gcsFile.toString()).setContentType(contentType);

          try (InputStream in = getInputStream(localFile)) {
            InputStreamContent contentStream = new InputStreamContent(contentType, in);
            contentStream.setLength(getFileSize(localFile));
            copyContentStreamToCloud(contentStream, metadata);
          } catch (IOException e) {
            logger.atWarning().withCause(e).log(
                "Failed to close input stream after uploading %s", fileInfo);
          }
          return null;
        },
        "copy " + fileInfo);
    logger.atInfo().log("Uploaded %s in %s", fileInfo, Duration.between(startTime, currentTime()));
  }

  /**
   * Copies {@code [from, from + size)} in {@code localFile} to {@code gcsFile}.
   *
   * @param localFile local file to copy
   * @param from byte offset to start
   * @param size byte size of copy
   * @param gcsFile GCS file to copy to
   */
  public void partialCopyFileToCloud(Path localFile, long from, long size, Path gcsFile)
      throws MobileHarnessException, InterruptedException {
    MobileHarnessExceptions.check(
        from >= 0, BasicErrorId.GCS_ILLEGAL_OFFSET, () -> "from %s must not be negative.");
    MobileHarnessExceptions.check(
        size > 0, BasicErrorId.GCS_ILLEGAL_SIZE, () -> "size %s must be positive.");

    String fileInfo =
        String.format(
            "%s [%s, %s) to gs://%s/%s",
            localFile, from, from + size, storageParams.bucketName, gcsFile);
    Instant startTime = currentTime();
    logger.atInfo().log("Uploading %s", fileInfo);
    retryIfMeetQuotaOrNetworkIssue(
        () -> {
          StorageObject metadata = new StorageObject();
          metadata.setName(gcsFile.toString());

          try (InputStream in = getInputStream(localFile)) {
            if (from > 0) {
              long skipped = in.skip(from);
              if (skipped != from) {
                throw new MobileHarnessException(
                    BasicErrorId.GCS_UPLOAD_FILE_ERROR,
                    String.format(
                        "Failed to upload %s : Expected skip %s, but skipped %s",
                        fileInfo, from, skipped));
              }
            }

            InputStreamContent contentStream = new InputStreamContent("text/plain", in);
            contentStream.setLength(size);
            copyContentStreamToCloud(contentStream, metadata);
            return null;
          } catch (IOException e) {
            throw new MobileHarnessException(
                BasicErrorId.GCS_UPLOAD_FILE_ERROR,
                String.format(
                    "Failed to upload %s after %s",
                    fileInfo, Duration.between(startTime, currentTime())),
                e);
          }
        },
        "upload " + fileInfo);
    logger.atInfo().log("Uploaded %s in %s", fileInfo, Duration.between(startTime, currentTime()));
  }

  // TODO: Make it private.
  /**
   * Copies content from {@code contentStream} to cloud as an object with default ACL.
   *
   * @param contentStream the content to upload
   * @param objectMetadata metaData of the object in the cloud, including the name of object
   * @throws MobileHarnessException if fails to copy file.
   */
  public abstract void copyContentStreamToCloud(
      InputStreamContent contentStream, StorageObject objectMetadata) throws MobileHarnessException;

  /** Composes gcs files in list {@code srcGcsFiles} to {@code dstGcsFile}. */
  public abstract void compose(
      Path dstGcsFile, boolean removeSources, List<Path> srcGcsFiles, String contentType)
      throws MobileHarnessException, InterruptedException;

  /**
   * Copies {@code localFile} to Google Cloud Storage {@code gcsFile} in shards with size {@code
   * shardSize} in parallel.
   *
   * @param localFile path of source file
   * @param gcsFile name of the object in the cloud
   * @throws MobileHarnessException if failed to copy file
   */
  @SuppressWarnings("Interruption")
  public void copyFileToCloudInParallel(
      Path localFile, Path gcsFile, long shardSize, String contentType)
      throws MobileHarnessException, InterruptedException {
    long fileSize = getFileSize(localFile);
    if (shardSize <= 0) {
      logger.atWarning().log(
          "The shard size %s should be positive. Uploading with a single stream", shardSize);
      copyFileToCloud(localFile, gcsFile, contentType);
      return;
    }
    if (fileSize <= shardSize) {
      copyFileToCloud(localFile, gcsFile, contentType);
      return;
    }

    int shardCount = (int) Math.ceil(fileSize * 1.0 / shardSize);
    if (shardCount > MAX_SHARD_COUNT) {
      if (fileSize / MAX_SHARD_COUNT < (2000 << 20)) {
        // If the file size is smaller than 2000MB * 32, will automatically change the shard size to
        // reduce the failure rate.
        shardSize = (int) Math.ceil(fileSize * 1.0 / MAX_SHARD_COUNT);
        logger.atWarning().log(
            "Shard count %s is larger than requirements, try to increase the shard size to %s",
            shardCount, shardSize);
        shardCount = (int) Math.ceil(fileSize * 1.0 / shardSize);
      } else {
        throw new MobileHarnessException(
            BasicErrorId.GCS_UPLOAD_FILE_ERROR,
            String.format(
                "File size %s it too large, please try to reduce the file size", fileSize));
      }
    }
    logger.atInfo().log(
        "Uploading local %s to gs://%s/%s in %s shards,",
        localFile, storageParams.bucketName, gcsFile, shardCount);
    Instant startTime = currentTime();
    String gcsShardNamePrefix =
        String.format(".%s.%s", gcsFile.getFileName(), Long.toUnsignedString(random.nextLong()));

    List<ListenableFuture<?>> results = new ArrayList<>();
    List<Path> gcsShards = new ArrayList<>();
    Set<Path> startedShards = ConcurrentHashMap.newKeySet();
    AtomicBoolean cancelled = new AtomicBoolean();
    boolean shardsUploaded = false;
    try {
      for (int i = 0; i < shardCount; i++) {
        long from = (long) i * shardSize;
        long size = i < shardCount - 1 ? shardSize : fileSize - from;
        Path gcsShard = gcsFile.resolveSibling(String.format("%s.%s", gcsShardNamePrefix, i));

        gcsShards.add(gcsShard);

        long finalShardSize = size;
        results.add(
            Holder.copyFileToCloudThreadpool.submit(() -> {
              if (cancelled.get() || Thread.currentThread().isInterrupted()) {
                return null;
              }
              startedShards.add(gcsShard);
              try {
                if (cancelled.get()) {
                  return null;
                }
                partialCopyFileToCloud(localFile, from, finalShardSize, gcsShard);
              } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw e;
              } finally {
                // Blocking I/O in partialCopyFileToCloud may finish after cancellation
                // interrupts the worker thread, so clean up any shard finalized late.
                if (cancelled.get() || Thread.currentThread().isInterrupted()) {
                  tryDeleteCloudFile(gcsShard);
                }
              }
              return null;
            }));
      }

      ListenableFuture<?> future =
          Futures.whenAllSucceed(results).call(() -> null, directExecutor());
      future.get();
      shardsUploaded = true;

      compose(gcsFile, true, gcsShards, contentType);
      logger.atInfo().log(
          "Uploaded local %s to gs://%s/%s in %s shards in %s",
          localFile,
          storageParams.bucketName,
          gcsFile,
          shardCount,
          Duration.between(startTime, currentTime()));
    } catch (InterruptedException e) {
      if (!shardsUploaded) {
        cancelAndCleanupShards(results, gcsShards, startedShards, cancelled);
      }
      throw e;
    } catch (ExecutionException e) {
      if (!shardsUploaded) {
        cancelAndCleanupShards(results, gcsShards, startedShards, cancelled);
      }
      if (e.getCause() instanceof Error error) {
        throw error;
      }
      throw wrapParallelUploadException(localFile, gcsFile, shardCount, startTime, e);
    } catch (MobileHarnessException | RuntimeException e) {
      if (!shardsUploaded) {
        cancelAndCleanupShards(results, gcsShards, startedShards, cancelled);
      }
      throw wrapParallelUploadException(localFile, gcsFile, shardCount, startTime, e);
    } catch (Error e) {
      if (!shardsUploaded) {
        cancelAndCleanupShards(results, gcsShards, startedShards, cancelled);
      }
      throw e;
    }
  }

  /**
   * Streams {@code fileSize} bytes from {@code opener} to Google Cloud Storage object {@code
   * gcsFile} in a single stream.
   */
  public void copyStreamToCloud(
      String sourceInfo, long fileSize, RangeStreamOpener opener, Path gcsFile, String contentType)
      throws MobileHarnessException, InterruptedException {
    MobileHarnessExceptions.check(
        fileSize > 0,
        BasicErrorId.GCS_ILLEGAL_SIZE,
        () -> "size " + fileSize + " must be positive.");
    uploadRangeStream(
        sourceInfo, /* offset= */ 0L, fileSize, fileSize, opener, gcsFile, contentType);
  }

  /**
   * Streams {@code fileSize} bytes from {@code opener} to Google Cloud Storage object {@code
   * gcsFile} in shards of up to {@code shardSize} bytes, uploading at most {@code
   * maxConcurrentShards} shards at once on {@code executor} and composing them into {@code
   * gcsFile}.
   */
  // TODO: Consolidate copyFileToCloudInParallel onto copyStreamToCloudInParallel
  // with a local-file RangeStreamOpener once direct streaming stabilizes.
  @SuppressWarnings("Interruption")
  public void copyStreamToCloudInParallel(
      String sourceInfo,
      long fileSize,
      RangeStreamOpener opener,
      Path gcsFile,
      long shardSize,
      int maxConcurrentShards,
      Executor executor,
      String contentType)
      throws MobileHarnessException, InterruptedException {
    MobileHarnessExceptions.check(
        fileSize > 0,
        BasicErrorId.GCS_ILLEGAL_SIZE,
        () -> "size " + fileSize + " must be positive.");
    checkArgument(
        maxConcurrentShards > 0, "maxConcurrentShards must be positive: %s", maxConcurrentShards);
    if (Thread.interrupted()) {
      throw new InterruptedException("Interrupted before streaming " + sourceInfo);
    }
    if (shardSize <= 0) {
      logger.atWarning().log(
          "The shard size %s should be positive. Streaming with a single stream", shardSize);
      uploadRangeStream(
          sourceInfo, /* offset= */ 0L, fileSize, fileSize, opener, gcsFile, contentType);
      return;
    }
    if (fileSize <= shardSize) {
      uploadRangeStream(
          sourceInfo, /* offset= */ 0L, fileSize, fileSize, opener, gcsFile, contentType);
      return;
    }

    long shardCountLong = (fileSize - 1) / shardSize + 1;
    if (shardCountLong > MAX_SHARD_COUNT) {
      long adjustedShardSize = (fileSize - 1) / MAX_SHARD_COUNT + 1;
      if (adjustedShardSize <= MAX_AUTO_SHARD_SIZE_BYTES) {
        logger.atWarning().log(
            "Shard count %s is larger than requirements, increasing the shard size to %s",
            shardCountLong, adjustedShardSize);
        shardSize = adjustedShardSize;
        shardCountLong = (fileSize - 1) / shardSize + 1;
      } else {
        throw new MobileHarnessException(
            BasicErrorId.GCS_UPLOAD_FILE_ERROR,
            String.format(
                "File size %s is too large, please try to reduce the file size", fileSize));
      }
    }
    int shardCount = (int) shardCountLong;
    logger.atInfo().log(
        "Streaming %s (%d bytes) to gs://%s/%s in %d shards (max %d concurrent)",
        sourceInfo,
        fileSize,
        storageParams.bucketName,
        gcsFile,
        shardCount,
        Math.min(maxConcurrentShards, shardCount));
    Instant startTime = currentTime();
    String gcsShardNamePrefix =
        String.format(".%s.%s", gcsFile.getFileName(), Long.toUnsignedString(random.nextLong()));

    List<Path> gcsShards = new ArrayList<>(shardCount);
    for (int i = 0; i < shardCount; i++) {
      gcsShards.add(gcsFile.resolveSibling(String.format("%s.%s", gcsShardNamePrefix, i)));
    }
    List<Future<Void>> submittedFutures = new ArrayList<>(shardCount);
    Set<Path> startedShards = ConcurrentHashMap.newKeySet();
    AtomicBoolean cancelled = new AtomicBoolean();
    ExecutorCompletionService<Void> completionService = new ExecutorCompletionService<>(executor);
    boolean shardsUploaded = false;
    try {
      int nextShardToSubmit = 0;
      int initialBatch = Math.min(maxConcurrentShards, shardCount);
      while (nextShardToSubmit < initialBatch) {
        submittedFutures.add(
            submitStreamShard(
                completionService,
                sourceInfo,
                fileSize,
                shardSize,
                shardCount,
                nextShardToSubmit,
                gcsShards.get(nextShardToSubmit),
                opener,
                startedShards,
                cancelled));
        nextShardToSubmit++;
      }

      for (int completed = 0; completed < shardCount; completed++) {
        Future<Void> finished = completionService.take();
        finished.get();
        if (nextShardToSubmit < shardCount) {
          submittedFutures.add(
              submitStreamShard(
                  completionService,
                  sourceInfo,
                  fileSize,
                  shardSize,
                  shardCount,
                  nextShardToSubmit,
                  gcsShards.get(nextShardToSubmit),
                  opener,
                  startedShards,
                  cancelled));
          nextShardToSubmit++;
        }
      }
      shardsUploaded = true;

      compose(gcsFile, true, gcsShards, contentType);
      logger.atInfo().log(
          "Streamed %s to gs://%s/%s in %d shards in %s",
          sourceInfo,
          storageParams.bucketName,
          gcsFile,
          shardCount,
          Duration.between(startTime, currentTime()));
    } catch (InterruptedException e) {
      if (!shardsUploaded) {
        cancelAndCleanupShards(submittedFutures, gcsShards, startedShards, cancelled);
      }
      throw e;
    } catch (ExecutionException e) {
      if (!shardsUploaded) {
        cancelAndCleanupShards(submittedFutures, gcsShards, startedShards, cancelled);
      }
      if (e.getCause() instanceof Error) {
        throw (Error) e.getCause();
      }
      if (e.getCause() instanceof InterruptedException) {
        throw (InterruptedException) e.getCause();
      }
      if (e.getCause() instanceof MobileHarnessException) {
        MobileHarnessException mhe = (MobileHarnessException) e.getCause();
        throw new MobileHarnessException(
            mhe.getErrorId(),
            String.format(
                "Failed to stream %s to GCS file gs://%s/%s in %d shards after %s",
                sourceInfo,
                storageParams.bucketName,
                gcsFile,
                shardCount,
                Duration.between(startTime, currentTime())),
            mhe);
      }
      throw new MobileHarnessException(
          BasicErrorId.GCS_UPLOAD_FILE_ERROR,
          String.format(
              "Failed to stream %s to GCS file gs://%s/%s in %d shards after %s",
              sourceInfo,
              storageParams.bucketName,
              gcsFile,
              shardCount,
              Duration.between(startTime, currentTime())),
          e.getCause());
    } catch (MobileHarnessException | RuntimeException e) {
      if (!shardsUploaded) {
        cancelAndCleanupShards(submittedFutures, gcsShards, startedShards, cancelled);
      }
      throw new MobileHarnessException(
          e instanceof MobileHarnessException mobileHarnessException
              ? mobileHarnessException.getErrorId()
              : BasicErrorId.GCS_UPLOAD_FILE_ERROR,
          String.format(
              "Failed to stream %s to GCS file gs://%s/%s in %d shards after %s",
              sourceInfo,
              storageParams.bucketName,
              gcsFile,
              shardCount,
              Duration.between(startTime, currentTime())),
          e);
    } catch (Error e) {
      if (!shardsUploaded) {
        cancelAndCleanupShards(submittedFutures, gcsShards, startedShards, cancelled);
      }
      throw e;
    }
  }

  private Future<Void> submitStreamShard(
      ExecutorCompletionService<Void> completionService,
      String sourceInfo,
      long fileSize,
      long shardSize,
      int shardCount,
      int shardIndex,
      Path gcsShard,
      RangeStreamOpener opener,
      Set<Path> startedShards,
      AtomicBoolean cancelled) {
    long from = (long) shardIndex * shardSize;
    long size = shardIndex < shardCount - 1 ? shardSize : fileSize - from;
    return completionService.submit(() -> {
      if (cancelled.get()) {
        return null;
      }
      if (Thread.interrupted()) {
        throw new InterruptedException("Interrupted before streaming shard " + gcsShard);
      }
      startedShards.add(gcsShard);
      boolean interrupted = false;
      try {
        if (cancelled.get()) {
          return null;
        }
        uploadRangeStream(
            sourceInfo, from, size, fileSize, opener, gcsShard, /* contentType= */ null);
      } catch (InterruptedException e) {
        interrupted = true;
        throw e;
      } finally {
        // Blocking I/O in uploadRangeStream may finish after cancellation interrupts the worker
        // thread, so clean up any shard finalized late.
        if (cancelled.get() || interrupted || Thread.currentThread().isInterrupted()) {
          tryDeleteCloudFile(gcsShard);
        }
      }
      return null;
    });
  }

  private void uploadRangeStream(
      String sourceInfo,
      long offset,
      long length,
      long totalLength,
      RangeStreamOpener opener,
      Path gcsFile,
      @Nullable String contentType)
      throws MobileHarnessException, InterruptedException {
    String rangeInfo =
        offset == 0 && length == totalLength
            ? String.format("%s to gs://%s/%s", sourceInfo, storageParams.bucketName, gcsFile)
            : String.format(
                "%s [%d, %d) to gs://%s/%s",
                sourceInfo, offset, offset + length, storageParams.bucketName, gcsFile);
    Instant startTime = currentTime();
    logger.atInfo().log("Streaming %s", rangeInfo);
    try {
      retryIfMeetQuotaOrNetworkIssue(
          () -> {
            AtomicReference<MobileHarnessException> sinkFailure = new AtomicReference<>();
            AtomicBoolean sinkCompleted = new AtomicBoolean(false);
            try {
              opener.openRange(
                  offset,
                  length,
                  totalLength,
                  (in, streamLength) -> {
                    sinkFailure.set(null);
                    StorageObject metadata = new StorageObject().setName(gcsFile.toString());
                    if (contentType != null) {
                      metadata.setContentType(contentType);
                    }
                    InputStreamContent contentStream =
                        new InputStreamContent(
                            contentType != null ? contentType : "text/plain", in);
                    contentStream.setLength(streamLength);
                    try {
                      copyContentStreamToCloud(contentStream, metadata);
                    } catch (MobileHarnessException e) {
                      sinkFailure.set(e);
                      throw e;
                    }
                    sinkCompleted.set(true);
                  });
            } catch (MobileHarnessException e) {
              // Only retry genuine GCS sink failures here; opener errors (such as signed-URL RPC
              // quota or HTTP stream IOErrors) already applied their own retry policies and must
              // preserve their original ErrorId.
              MobileHarnessException recordedSinkFailure = sinkFailure.get();
              if (!isOrCausedBy(e, recordedSinkFailure)) {
                throw new OpenerFailureException(e);
              }
              throw recordedSinkFailure;
            }
            if (!sinkCompleted.get()) {
              throw new OpenerFailureException(
                  new MobileHarnessException(
                      BasicErrorId.GCS_UPLOAD_FILE_ERROR,
                      "Stream opener returned without writing " + rangeInfo));
            }
            return null;
          },
          "stream " + rangeInfo);
    } catch (OpenerFailureException e) {
      throw e.cause();
    }
    logger.atInfo().log("Streamed %s in %s", rangeInfo, Duration.between(startTime, currentTime()));
  }

  private static boolean isOrCausedBy(Throwable thrown, @Nullable Throwable target) {
    if (target == null) {
      return false;
    }
    for (Throwable current = thrown; current != null; current = current.getCause()) {
      if (current.equals(target)) {
        return true;
      }
    }
    return false;
  }

  // Interrupts shard upload tasks submitted by parallel upload methods on failure or abort.
  @SuppressWarnings("Interruption")
  private void cancelAndCleanupShards(
      List<? extends Future<?>> results,
      List<Path> gcsShards,
      Set<Path> startedShards,
      AtomicBoolean cancelled) {
    cancelled.set(true);
    for (Future<?> res : results) {
      res.cancel(true);
    }
    for (Path gcsShard : gcsShards) {
      if (startedShards.contains(gcsShard)) {
        tryDeleteCloudFile(gcsShard);
      }
    }
  }

  private MobileHarnessException wrapParallelUploadException(
      Path localFile, Path gcsFile, int shardCount, Instant startTime, Exception cause) {
    return new MobileHarnessException(
        BasicErrorId.GCS_UPLOAD_FILE_ERROR,
        String.format(
            "Failed to upload local %s to GCS file gs://%s/%s in %s shards after %s",
            localFile,
            storageParams.bucketName,
            gcsFile,
            shardCount,
            Duration.between(startTime, currentTime())),
        cause);
  }

  private void tryDeleteCloudFile(Path gcsShard) {
    boolean interrupted = Thread.interrupted();
    try {
      deleteCloudFile(gcsShard.toString());
    } catch (MobileHarnessException | RuntimeException e) {
      logger.atWarning().withCause(e).log("Failed to remove temporary GCS shard: %s", gcsShard);
    } finally {
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }

  /**
   * Gets ages of {@code gcsFile}.
   *
   * @return age of file {@code file}; or empty if {@code file} doesn't exist
   */
  public Optional<Duration> getAge(Path gcsFile)
      throws MobileHarnessException, InterruptedException {
    return getMetadata(GcsApiObject.create(gcsFile))
        .map(m ->
            Duration.between(Instant.ofEpochMilli(m.getTimeCreated().getValue()), Instant.now()));
  }

  /**
   * Gets metadata of {@code gcsFile}.
   *
   * @return metadata of file {@code gcsFile}; or empty if {@code file} doesn't exit
   */
  protected abstract Optional<StorageObject> getMetadata(GcsApiObject gcsFile)
      throws MobileHarnessException, InterruptedException;

  /**
   * Rewrites {@code gcsFile} onto itself if it is older than {@code threshold}, which restarts the
   * age that bucket lifecycle rules count from. The rewrite stays on the server and copies only
   * metadata when the bucket and the storage class do not change.
   *
   * <p>A retry after a lost reply reports {@link RenewResult#LOST_RACE} for the rewrite the first
   * attempt made, so the object is renewed then as well.
   *
   * @param gcsFile name of the object in the bucket of this util
   * @param threshold the age the object has to exceed to be rewritten
   * @throws MobileHarnessException if the metadata read or the rewrite fails, or is not done after
   *     {@link #MAX_REWRITE_CALLS} calls
   */
  public abstract RenewResult renewIfOlderThan(Path gcsFile, Duration threshold)
      throws MobileHarnessException, InterruptedException;

  /**
   * Has GCS copy {@code source} to {@code gcsFile}, so the bytes do not pass through this process.
   * The copy gets {@code contentType} and none of the metadata of the source, and copies only
   * metadata when the two buckets share a location and a storage class.
   *
   * @param source the object to copy, in any bucket the credential can read
   * @param gcsFile name of the object in the bucket of this util, replaced if it exists
   * @param localCopy a local file whose bytes the object is to hold, in which case the source is
   *     copied only if its size (when present in metadata) and CRC32C match (hashed only after the
   *     source is found copyable and matches size)
   * @throws MobileHarnessException if reading the metadata of the source, hashing {@code
   *     localCopy}, or the copy fails, or the copy is not done after {@link #MAX_REWRITE_CALLS}
   *     calls
   */
  public ServerCopyResult copyFromGcs(
      GcsUri source, Path gcsFile, String contentType, Optional<Path> localCopy)
      throws MobileHarnessException, InterruptedException {
    return ServerCopyResult.UNSUPPORTED;
  }

  /**
   * Passes bytes {@code [offset, offset + length)} of {@code gcsFile} to {@code sink} as one
   * stream, so they are not written to local disk. {@code sink} has to read all of them, and is
   * called again with a new stream of them if reading one fails in a way worth a retry.
   *
   * <p>Safe to call concurrently for disjoint ranges. Pin {@code gcsFile} to a generation for the
   * ranges to come from one version of the object.
   *
   * @throws MobileHarnessException with {@link BasicErrorId#GCS_DOWNLOAD_FILE_ERROR} if {@code
   *     gcsFile} cannot be read, also when {@code sink} wrapped the failed read into a failure of
   *     its own, or if this implementation cannot stream an object. Any other failure of {@code
   *     sink} is thrown unchanged.
   */
  public void streamFileRange(GcsApiObject gcsFile, long offset, long length, StreamSink sink)
      throws MobileHarnessException, InterruptedException {
    throw new MobileHarnessException(
        BasicErrorId.GCS_DOWNLOAD_FILE_ERROR,
        String.format(
            "Cannot stream GCS file gs://%s/%s: not supported by this implementation",
            storageParams.bucketName, gcsFile));
  }

  /** Returns whether an object created at {@code createdTime} is older than {@code threshold}. */
  protected final boolean isOlderThan(Instant createdTime, Duration threshold) {
    return Duration.between(createdTime, currentTime()).compareTo(threshold) > 0;
  }

  /** Returns {@code generation}, or throws if the object metadata carried no generation. */
  protected final long requireGeneration(Path gcsFile, @Nullable Long generation)
      throws MobileHarnessException {
    if (generation == null) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_REWRITE_FILE_ERROR,
          String.format(
              "GCS file gs://%s/%s has no generation to rewrite",
              storageParams.bucketName, gcsFile));
    }
    return generation;
  }

  /**
   * Runs {@code func} with retry if it failed on Quota or Network issue.
   *
   * <p>{@code https://cloud.google.com/storage/docs/request-rate#ramp-up}
   *
   * <p>{@code https://cloud.google.com/storage/docs/exponential-backoff}
   *
   * @param m method to run
   * @param actionInfo action information for logging
   * @return attempts that is taken to run {@code func}
   */
  @CanIgnoreReturnValue
  protected <R> R retryIfMeetQuotaOrNetworkIssue(GcsMethod<R> m, String actionInfo)
      throws MobileHarnessException, InterruptedException {
    return retryIfMeetQuotaOrNetworkIssue(m, actionInfo, sleeper);
  }

  @CanIgnoreReturnValue
  @VisibleForTesting
  <R> R retryIfMeetQuotaOrNetworkIssue(GcsMethod<R> m, String actionInfo, Sleeper sleeper)
      throws MobileHarnessException, InterruptedException {
    ArrayList<String> exceptions = new ArrayList<>();
    int sleepSecond = 1;
    MobileHarnessException lastException = null;
    Instant startTime = currentTime();
    for (int i = 0; i < MAX_ATTEMPTS; i++) {
      try {
        R response = m.call();
        if (i > 0) {
          logger.atInfo().log(
              "Finish to %s in %d attempts in %s",
              actionInfo, i + 1, Duration.between(startTime, currentTime()));
        }
        return response;
      } catch (MobileHarnessException e) {
        if (isQuotaIssue(e)) {
          logger.atWarning().log("Failed on quota issue, will retry: %s", actionInfo);
          lastException = e;
          exceptions.add(
              String.format(
                  "attempt #%s [%s]: %s",
                  i + 1, currentTime(), Throwables.getStackTraceAsString(e)));
        } else if (isNetworkIssue(e)) {
          logger.atWarning().log("Failed on network issue, will retry: %s", actionInfo);
          lastException = e;
          exceptions.add(
              String.format(
                  "attempt #%s [%s]: %s",
                  i + 1, currentTime(), Throwables.getStackTraceAsString(e)));
        } else {
          throw e;
        }
      }

      // https://cloud.google.com/storage/docs/exponential-backoff
      sleeper.sleep(Duration.ofMillis(sleepSecond * 1000 + random.nextInt(10)));
      sleepSecond *= 2;
    }
    if (lastException != null && isQuotaIssue(lastException)) {
      throw new MobileHarnessException(
          BasicErrorId.GCS_MEET_QUOTA_ISSUE,
          String.format(
              "Failed in %s attempts. Exceptions from all tries:\n%s",
              MAX_ATTEMPTS, String.join(",", exceptions)));
    } else {
      throw new MobileHarnessException(
          BasicErrorId.GCS_MEET_NETWORK_ISSUE,
          String.format(
              "Failed in %s attempts. Exceptions from all tries:\n%s",
              MAX_ATTEMPTS, String.join(",", exceptions)));
    }
  }

  interface GcsMethod<R> {
    R call() throws MobileHarnessException, InterruptedException;
  }

  /**
   * Returns true if {@code e} is caused by GCS quota issue.
   *
   * <p>{@code https://cloud.google.com/storage/docs/request-rate#ramp-up}
   */
  protected abstract boolean isQuotaIssue(MobileHarnessException e);

  /** Returns true if {@code e} is caused by GCS network issue. */
  protected abstract boolean isNetworkIssue(MobileHarnessException e);

  /** Returns true if {@code cause} indicates GCS reported that the object was not found. */
  protected boolean isObjectNotFound(Throwable cause) {
    return false;
  }

  /**
   * Deletes a file on the cloud.
   *
   * @param targetFilePath the name of GCS object to delete
   * @throws MobileHarnessException if fails to delete the file
   */
  public abstract void deleteCloudFile(String targetFilePath) throws MobileHarnessException;

  /**
   * Checks if an object named {@code gcsFile} exists. This method is faster than fileOrDirExist(),
   * especially when there is a large amount of objects in the bucket. Because Google Cloud Storage
   * doesn't have native directory support, it won't have the performance of a native filesystem
   * listing deeply nested sub-directories.
   */
  public boolean fileExist(Path gcsFile) throws MobileHarnessException, InterruptedException {
    return fileExist(GcsApiObject.create(gcsFile));
  }

  /**
   * Checks if an object named {@code gcsFile} exists. This method is faster than fileOrDirExist(),
   * especially when there is a large amount of objects in the bucket. Because Google Cloud Storage
   * doesn't have native directory support, it won't have the performance of a native filesystem
   * listing deeply nested sub-directories.
   */
  public boolean fileExist(GcsApiObject gcsFile)
      throws MobileHarnessException, InterruptedException {
    return getMetadata(gcsFile).isPresent();
  }

  protected BufferedOutputStream getOutputStream(Path localFile) throws IOException {
    return getOutputStreamFromLocalFile(localFile);
  }

  private static BufferedOutputStream getOutputStreamFromLocalFile(Path localFile)
      throws IOException {
    return new BufferedOutputStream(new FileOutputStream(localFile.toFile()));
  }

  private InputStream getInputStream(Path localFile) throws MobileHarnessException {
    return localFileUtil.newInputStream(localFile);
  }

  long getFileSize(Path localFile) throws MobileHarnessException {
    return localFileUtil.getFileSize(localFile);
  }

  protected static Instant currentTime() {
    return currentInstant();
  }

  private static Instant currentInstant() {
    return Clock.systemUTC().instant();
  }
}
