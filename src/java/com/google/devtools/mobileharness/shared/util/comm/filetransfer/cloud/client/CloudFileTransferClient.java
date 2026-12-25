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

package com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.client;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.grpc.Status.Code.DEADLINE_EXCEEDED;
import static java.util.Arrays.stream;
import static java.util.concurrent.TimeUnit.MILLISECONDS;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Throwables;
import com.google.common.collect.Comparators;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.common.metrics.stability.rpc.RpcExceptionWithErrorId;
import com.google.devtools.deviceinfra.shared.util.file.remote.constant.RemoteFileType;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.shared.util.base.StrUtil;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.common.FileTransferConstant;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.proto.CloudFileTransfer.CompressOptions;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.proto.CloudFileTransfer.DownloadGcsFileRequest;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.proto.CloudFileTransfer.GetFileRequest;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.proto.CloudFileTransfer.GetFileResponse;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.proto.CloudFileTransfer.GetProcessStatusResponse;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.proto.CloudFileTransfer.GetProcessStatusResponse.ProcessStatus;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.proto.CloudFileTransfer.ListFilesRequest;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.proto.CloudFileTransfer.SaveFileRequest;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.proto.CloudFileTransfer.StartDownloadingGcsFileResponse;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.proto.CloudFileTransfer.StartUploadingFileResponse;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.proto.CloudFileTransfer.UploadFileRequest;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.proto.CloudFileTransfer.UploadFileResponse;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.rpc.stub.CloudFileTransferStubInterface;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.common.factory.FileTransferParameters;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.common.proto.FileInfoProto.FileInfo;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.common.proto.TaggedFileMetadataProto.TaggedFileMetadata;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.common.watcher.FileTransferEvent;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.common.watcher.FileTransferEvent.ExecutionType;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.common.watcher.WatchableFileTransferClient;
import com.google.devtools.mobileharness.shared.util.command.Timeout;
import com.google.devtools.mobileharness.shared.util.concurrent.ThreadPools;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.file.remote.CacheInfo;
import com.google.devtools.mobileharness.shared.util.file.remote.GcsCredentialUtil;
import com.google.devtools.mobileharness.shared.util.file.remote.GcsFileManager;
import com.google.devtools.mobileharness.shared.util.file.remote.GcsFileManager.ExecutionInfo;
import com.google.devtools.mobileharness.shared.util.file.remote.GcsUtil;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.protobuf.Any;
import com.google.protobuf.ByteString;
import io.grpc.Status;
import io.grpc.StatusException;
import io.grpc.StatusRuntimeException;
import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeoutException;
import javax.annotation.Nullable;
import javax.annotation.concurrent.GuardedBy;

/** FileTransfer Client based on {@code mobileharness.shared.CloudFileTransferService}. */
public class CloudFileTransferClient extends WatchableFileTransferClient {

  private enum ReceivedFileCleanup {
    KEEP,
    DELETE_IN_FINALLY,
    DELETE_COMPRESSED_BEFORE_MOVE,
  }

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /**
   * Cap of the wait after an unfinished status check, which doubles after each check when {@link
   * FileTransferParameters#initialProcessStatusPollInterval} is below this cap.
   */
  private static final Duration MAX_GET_PROCESS_STATUS_INTERVAL =
      FileTransferParameters.DEFAULT_PROCESS_STATUS_POLL_INTERVAL;

  /** Non local file types that is writable. */
  private static final ImmutableSet<RemoteFileType> NON_LOCAL_WRITABLE_FILE_TYPE =
      ImmutableSet.of();

  /**
   * Thread pool for sending and receiving files from the peer.
   *
   * <p>Shared by all clients, since callers create a client per test and a pool per client starts
   * new threads for every one of them. Unbounded, since a task holds its thread until the peer
   * finishes the file, and time spent in a queue would count against the transfer timeout.
   */
  private static final ExecutorService threadPool =
      ThreadPools.createStandardThreadPool("cloud-file-transfer-client");

  /** Random generator for creating tmp files. */
  private final Random random = new Random();

  private final LocalFileUtil localFileUtil;

  private final CloudFileTransferStubInterface stub;

  private final GcsFileManager gcsFileManager;

  /** Timeout of starting to send/receive a file. */
  private final Duration initialTimeout;

  /** Waits before the checks of a process status. */
  private final Sleeper sleeper;

  private final Path tmpDir;

  private final FileTransferParameters params;

  /** The impersonation user for the file transfer stub. */
  @Nullable private final String impersonationUser;

  private final Object shutdownLock = new Object();

  @GuardedBy("shutdownLock")
  private final Set<Future<?>> inFlightFutures = new HashSet<>();

  @GuardedBy("shutdownLock")
  private boolean isShutdown = false;

  /**
   * Creates a file transfer client based on cloud file transfer stub {@code stub}.
   *
   * @param stub for talking to the server in peer side
   */
  public CloudFileTransferClient(CloudFileTransferStubInterface stub, FileTransferParameters params)
      throws MobileHarnessException, InterruptedException {
    this(stub, params, null);
  }

  /**
   * Creates a file transfer client based on cloud file transfer stub {@code stub}.
   *
   * @param stub for talking to the server in peer side
   * @param impersonationUser the impersonated user for the file transfer stub
   */
  public CloudFileTransferClient(
      CloudFileTransferStubInterface stub,
      FileTransferParameters params,
      @Nullable String impersonationUser)
      throws MobileHarnessException, InterruptedException {
    this(
        stub,
        new GcsFileManager(
            params.homeDir().resolve("gcs"),
            params.cloudFileTransferBucket(),
            params.cloudCacheTtl(),
            FileTransferConstant.getLocalCacheTtl(),
            Optional.of(params.uploadShardSize()),
            Optional.of(params.downloadShardSize()),
            GcsCredentialUtil.getFileTransferCredentialType(params.cloudFileTransferBucket())),
        params.homeDir().resolve("tmp"),
        params,
        new LocalFileUtil(),
        FileTransferConstant.getInitialTimeout(),
        Sleeper.defaultSleeper(),
        impersonationUser);
  }

  @VisibleForTesting
  CloudFileTransferClient(
      CloudFileTransferStubInterface stub,
      GcsFileManager gcsFileManager,
      Path tmpDir,
      FileTransferParameters params,
      LocalFileUtil localFileUtil,
      Duration initialTimeout,
      Sleeper sleeper,
      @Nullable String impersonationUser) {
    this.stub = stub;
    this.gcsFileManager = gcsFileManager;
    this.tmpDir = tmpDir;
    this.params = params;
    this.localFileUtil = localFileUtil;
    this.initialTimeout = initialTimeout;
    this.sleeper = sleeper;
    this.impersonationUser = impersonationUser;
  }

  /** Sends file {@code local} to remote side with {@code metadata}. */
  @VisibleForTesting
  void sendFile(Any metadata, String local, @Nullable String checksum, String relativePath)
      throws MobileHarnessException, InterruptedException {
    FileTransferEvent.Builder event =
        FileTransferEvent.builder().setStart(Instant.now()).setType(ExecutionType.SEND);
    logger.atInfo().log(
        "Sending file: %s, checksum: %s, relative path: %s", local, checksum, relativePath);
    long fileSize;
    boolean isCached;
    if (checksum != null && gcsFileManager.fileExistAndFresh(Path.of(checksum))) {
      logger.atInfo().log(
          "Remote file %s is already cached as %s in GCS. Let lab server download it directly.",
          local, checksum);
      fileSize = gcsFileManager.getGcsFileSize(Path.of(checksum));
      isCached = true;
      downloadGcsFileToServer(
          metadata,
          checksum,
          relativePath,
          /* isCompressed= */ gcsFileManager.isCompressed(Path.of(checksum)));
    } else if (gcsFileManager.canUpload(Path.of(local))) {
      FileOperationStatus result =
          sendDirectlyIfSmall(metadata, Path.of(local), checksum, relativePath);
      if (result.isFinished()) {
        fileSize = result.fileSize();
        isCached = false;
      } else {
        ExecutionInfo executionInfo =
            gcsFileManager.upload(
                Path.of(local),
                params.zipStoreOnly(),
                Optional.of(params.zipTimeout()),
                Optional.ofNullable(checksum));
        fileSize = executionInfo.fileSize();
        isCached = executionInfo.isCached();
        downloadGcsFileToServer(
            metadata, executionInfo.checksum(), relativePath, /* isCompressed= */ dirExists(local));
      }
    } else {
      throw new MobileHarnessException(
          InfraErrorId.FT_FILE_NOT_EXIST,
          "File Or directory doesn't exist and not cached: " + local);
    }
    publishEvent(event.setEnd(Instant.now()).setFileSize(fileSize).setIsCached(isCached).build());
    logger.atInfo().log("Sent file: %s with size %s", local, prettySize(fileSize));
  }

  /** {@inheritDoc} */
  @Override
  public void sendFile(
      String fileId, String tag, String srcPath, @Nullable String checksum, String relativePath)
      throws MobileHarnessException, InterruptedException {
    TaggedFileMetadata metadata =
        TaggedFileMetadata.newBuilder()
            .setFileId(fileId)
            .setTag(tag)
            .setOriginalPath(relativePath)
            .build();
    sendFile(Any.pack(metadata), srcPath, checksum, relativePath);
  }

  @Override
  public boolean isSendable(String path, @Nullable String checksum)
      throws MobileHarnessException, InterruptedException {
    return (checksum != null && gcsFileManager.fileExistAndFresh(Path.of(checksum)))
        || gcsFileManager.canUpload(Path.of(path));
  }

  /**
   * Sends file {@code local} directly to server if its size is less than {@link
   * FileTransferParameters#smallFileSize} used when constructing this instance.
   *
   * @return {@link FileOperationStatus} of the send operation.
   */
  private FileOperationStatus sendDirectlyIfSmall(
      Any metadata, Path local, @Nullable String checksum, String relativePath)
      throws MobileHarnessException, InterruptedException {
    try {
      if (!fileOrDirExists(local.toString())) {
        throw new MobileHarnessException(
            InfraErrorId.FT_FILE_NOT_EXIST, "File Or directory doesn't exist: " + local);
      }

      if (params.smallFileSize() < 0) {
        return FileOperationStatus.create(false, -1L);
      }

      SaveFileRequest.Builder request =
          SaveFileRequest.newBuilder().setMetadata(metadata).setOriginalPath(relativePath);
      if (checksum != null) {
        request.setChecksum(checksum);
      }
      if (dirExists(local.toString())) {
        long totalSize = 0;
        for (Path file : listFilesForPath(local)) {
          totalSize += getFileSize(file);
          if (totalSize > params.smallFileSize()) {
            return FileOperationStatus.create(false, totalSize);
          }
        }

        Path tmpZipFile =
            tmpDir.resolve(String.format("%s.zip", Long.toUnsignedString(random.nextLong())));
        try {
          localFileUtil.prepareParentDir(tmpZipFile);
          localFileUtil.zipDir(
              local.toString(),
              tmpZipFile.toString(),
              /* sortFile= */ false,
              params.zipStoreOnly(),
              /* compressionLevel= */ 1,
              Timeout.fixed(params.zipTimeout()),
              /* keepLocalSourceRootBaseName= */ false,
              /* keepFileMetadata= */ false);
          request
              .setIsCompressed(true)
              .setCompressOptions(toCompressOptions(params))
              .setContent(ByteString.copyFrom(localFileUtil.readBinaryFile(tmpZipFile.toString())));
        } finally {
          if (localFileUtil.isFileOrDirExist(tmpZipFile)) {
            localFileUtil.removeFileOrDir(tmpZipFile);
          }
        }
      } else {
        long totalSize = getFileSize(local);
        if (totalSize > params.smallFileSize()) {
          return FileOperationStatus.create(false, totalSize);
        }
        request.setContent(ByteString.copyFrom(readBytes(local)));
      }
      logger.atInfo().log(
          "File %s size %s is less than %s, send directly to server",
          local, prettySize(request.getContent().size()), prettySize(params.smallFileSize()));
      stub.saveFile(request.build(), impersonationUser);
      return FileOperationStatus.create(true, (long) request.getContent().size());
    } catch (MobileHarnessException e) {
      if (isMethodNonFound(e)) {
        logger.atInfo().log(
            "Skip sending file %s directly, because lab server doesn't support it yet.", local);
        return FileOperationStatus.create(false, -1L);
      }
      throw e;
    }
  }

  /**
   * @return true if {@code e} is a method not found exception.
   */
  private boolean isMethodNonFound(MobileHarnessException e) {
    return e.getMessage().contains("Method not found");
  }

  private void downloadGcsFileToServer(
      Any metadata, String checksum, String relativePath, boolean isCompressed)
      throws MobileHarnessException, InterruptedException {
    withTimeout(
        () -> {
          StartDownloadingGcsFileResponse response =
              withRetry(
                  () ->
                      stub.startDownloadingGcsFile(
                          DownloadGcsFileRequest.newBuilder()
                              .setGcsFile(checksum)
                              .setChecksum(checksum)
                              .setBucket(gcsFileManager.getBucketName())
                              .setIsCompressed(isCompressed)
                              .setCompressOptions(toCompressOptions(params))
                              .setOriginalPath(relativePath)
                              .setMetadata(metadata)
                              .build(),
                          initialTimeout,
                          impersonationUser),
                  String.format(
                      "trigger server download gcs file %s; original path: %s",
                      checksum, relativePath));
          String processId = response.getProcessId();
          boolean success = false;
          try {
            if (response.hasResponse()) {
              logger.atInfo().log(
                  "[%s] Finish downloading gcs file %s without waiting.", processId, relativePath);
              success = true;
              return response.getResponse();
            }

            Any finalResponse =
                waitUntilProcessFinished(
                    processId,
                    String.format(
                        "[%s] get status of downloading gcs file %s; original path: %s",
                        processId, checksum, relativePath));
            success = true;
            return finalResponse;
          } finally {
            if (!success) {
              try {
                logger.atInfo().log("[%s] Canceling downloading process", processId);
                var unused = stub.cancelProcess(processId);
              } catch (MobileHarnessException e) {
                logger.atWarning().withCause(e).log(
                    "[%s] Failed to abort downloading from peer side! Proceeding as-is.",
                    processId);
              }
            }
          }
        },
        String.format(
            "let server downloading gcs file %s; original path: %s", checksum, relativePath),
        /* isUploadFile= */ false);
  }

  /**
   * Gets remote file {@code remote} and saves to {@code local}.
   *
   * @return downloaded file size; note that it is just an estimate, it is only the size of
   *     (compressed) caches, use File APIs (such as {@link LocalFileUtil}) to get the accurate size
   *     if you really care about it
   */
  @CanIgnoreReturnValue
  public long getFile(Path remote, Path local) throws MobileHarnessException, InterruptedException {
    if (!isWritableFileType(local)) {
      throw new MobileHarnessException(
          InfraErrorId.FT_LOCAL_FILE_NOT_WRITABLE, "Doesn't support to write to file " + local);
    }
    FileTransferEvent.Builder event =
        FileTransferEvent.builder().setStart(Instant.now()).setType(ExecutionType.GET);
    logger.atInfo().log("Getting file: %s", local);
    // Only deleting existing dst single file but not directory
    if (isFileExists(local)) {
      removeLocalFileOrDir(local);
    }

    if (params.enableDirectGetFile()) {
      FileOperationStatus result = getFileDirectlyIfSmall(remote, local);
      if (result.isFinished()) {
        publishEvent(
            event.setEnd(Instant.now()).setIsCached(false).setFileSize(result.fileSize()).build());
        logger.atInfo().log("Got file: %s with size %s", local, prettySize(result.fileSize()));
        return result.fileSize();
      }
    }

    UploadFileResponse response =
        uploadFileToGcsFromServer(
            UploadFileRequest.newBuilder()
                .setPath(remote.toString())
                .setBucket(gcsFileManager.getBucketName())
                .setCompressOptions(toCompressOptions(params))
                .build(),
            local);

    GcsUtil.GcsApiObject gcsObject = GcsUtil.GcsApiObject.create(Path.of(response.getGcsFile()));
    boolean bypassLocalCache =
        response.getIsCompressed() && params.deleteDownloadedCompressedCache();
    boolean isCached;
    long receivedFileSize;
    if (bypassLocalCache) {
      Path normalizedTmpDir = tmpDir.normalize();
      if (Files.isSymbolicLink(tmpDir)
          || (!normalizedTmpDir.toString().isEmpty() && Files.isSymbolicLink(normalizedTmpDir))) {
        throw new MobileHarnessException(
            InfraErrorId.FT_LOCAL_FILE_NOT_WRITABLE,
            String.format("Temporary directory %s must not be a symbolic link", tmpDir));
      }
      localFileUtil.prepareDir(tmpDir);
      // Canonicalize tmpDir before createTempDir so dot-segment tmpDir paths satisfy
      // GcsFileManager.downloadGcsFileTo's validation while keeping workingDir un-dereferenced.
      Path realTmpDir = localFileUtil.getFileOrDirRealPath(tmpDir);
      // Isolate both the downloaded archive (and its parallel shards) and extracted files inside a
      // fresh per-call 0700 directory so pre-existing permissive tmpDir modes never expose them.
      Path workingDir = localFileUtil.createTempDir(realTmpDir, "gcs_");
      Path receivedFile = workingDir.resolve("archive.zip");
      try {
        gcsFileManager.downloadGcsFileTo(gcsObject, receivedFile);
        receivedFileSize = getFileSize(receivedFile);
        saveReceivedFile(
            receivedFile,
            local,
            remote,
            /* isCompressed= */ true,
            ReceivedFileCleanup.DELETE_COMPRESSED_BEFORE_MOVE);
      } finally {
        removeTempPathBestEffort(workingDir, /* grantRecursiveAccess= */ false);
      }
      isCached = false;
    } else {
      CacheInfo localCacheInfo = gcsFileManager.getCacheInfo(gcsObject);
      Path receivedFile = localCacheInfo.localCachePath();
      receivedFileSize = getFileSize(receivedFile);
      isCached = localCacheInfo.isCached();
      saveReceivedFile(
          receivedFile, local, remote, response.getIsCompressed(), ReceivedFileCleanup.KEEP);
    }
    logger.atInfo().log("Got file: %s with size %s", local, prettySize(receivedFileSize));
    publishEvent(
        event.setEnd(Instant.now()).setIsCached(isCached).setFileSize(receivedFileSize).build());
    return receivedFileSize;
  }

  /** Saves {@code receivedFile} to {@code local}. */
  private void saveReceivedFile(
      Path receivedFile,
      Path local,
      Path remote,
      boolean isCompressed,
      ReceivedFileCleanup receivedFileCleanup)
      throws MobileHarnessException, InterruptedException {
    Path finalizedReceivedFileOrDir;
    @Nullable Path tmpUnzippedFile = null;
    boolean deleteSrcFile = receivedFileCleanup != ReceivedFileCleanup.KEEP;
    try {
      if (isCompressed) {
        // Decompress the file if it is compressed
        tmpUnzippedFile =
            localFileUtil.createTempFile(
                receivedFile.getParent(), receivedFile.getFileName().toString(), "_UNZIP");
        decompressDirectory(receivedFile, tmpUnzippedFile);
        if (receivedFileCleanup == ReceivedFileCleanup.DELETE_COMPRESSED_BEFORE_MOVE) {
          // Drop the compressed archive before moving or merging so disk and page cache do not
          // hold it alongside the extracted directory.
          removeReceivedFileBestEffort(receivedFile);
        }
        finalizedReceivedFileOrDir = tmpUnzippedFile;
      } else {
        finalizedReceivedFileOrDir = receivedFile;
      }

      if (localFileUtil.isFileExist(finalizedReceivedFileOrDir)) {
        prepareParentDir(local);
        if (dirExists(local.toString())) {
          // If |local| has already existed and is a directory, copy received files to the
          // directory with the same relative path as |remote|.
          Path localFile = join(local, remote);
          prepareParentDir(localFile);
          replaceFile(finalizedReceivedFileOrDir, localFile, deleteSrcFile);
        } else {
          replaceFile(finalizedReceivedFileOrDir, local, deleteSrcFile);
        }
      } else if (localFileUtil.isDirExist(finalizedReceivedFileOrDir)) {
        if (tmpUnzippedFile != null
            && params.moveUnzippedLocalDir()
            && isLocalMoveTarget(local)
            && tryMoveLocalDir(tmpUnzippedFile, local)) {
          return;
        }
        mergeDir(finalizedReceivedFileOrDir, local);
      } else {
        // Should never reach here but just in case the received file is not found.
        throw new MobileHarnessException(
            InfraErrorId.FT_RECEIVED_FILE_NOT_FOUND, "Received file not found.");
      }
    } finally {
      if (receivedFileCleanup == ReceivedFileCleanup.DELETE_COMPRESSED_BEFORE_MOVE) {
        // Clean up the unzipped directory best-effort so failures here never mask the primary
        // error; the caller's workingDir cleanup removes any remaining archive.
        if (tmpUnzippedFile != null) {
          removeTempPathBestEffort(tmpUnzippedFile, /* grantRecursiveAccess= */ true);
        }
      } else {
        // Cleanup the unzipped caches as soon as possible as zipped file for directory could be
        // large.
        if (tmpUnzippedFile != null && localFileUtil.isFileOrDirExist(tmpUnzippedFile)) {
          localFileUtil.grantFileOrDirFullAccess(tmpUnzippedFile);
          localFileUtil.removeFileOrDir(tmpUnzippedFile);
        }
        if (receivedFileCleanup == ReceivedFileCleanup.DELETE_IN_FINALLY
            && localFileUtil.isFileOrDirExist(receivedFile)) {
          localFileUtil.removeFileOrDir(receivedFile);
        }
      }
    }
  }

  private void removeReceivedFileBestEffort(Path receivedFile) throws InterruptedException {
    try {
      if (Files.exists(receivedFile, LinkOption.NOFOLLOW_LINKS)) {
        localFileUtil.removeFileOrDir(receivedFile);
      }
    } catch (MobileHarnessException e) {
      logger.atWarning().withCause(e).log("Failed to remove received file %s", receivedFile);
    }
  }

  private void removeTempPathBestEffort(Path path, boolean grantRecursiveAccess) {
    boolean interrupted = Thread.interrupted();
    try {
      if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
        if (grantRecursiveAccess && Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
          try {
            localFileUtil.grantFileOrDirFullAccessRecursively(path);
          } catch (MobileHarnessException e) {
            logger.atWarning().withCause(e).log(
                "Failed to grant full access to temporary path %s before removal", path);
          }
        }
        localFileUtil.removeFileOrDir(path);
      }
    } catch (MobileHarnessException e) {
      logger.atWarning().withCause(e).log("Failed to remove temporary path %s", path);
    } catch (InterruptedException e) {
      logger.atWarning().withCause(e).log("Interrupted while removing temporary path %s", path);
      interrupted = true;
    } finally {
      if (interrupted) {
        Thread.currentThread().interrupt();
      }
    }
  }

  /** Copies file {@code src} to {@code dest} in force. */
  private void replaceFile(Path src, Path dest, boolean deleteSrc)
      throws MobileHarnessException, InterruptedException {
    if (isLocalFileType(dest)) {
      if (localFileUtil.isFileOrDirExist(dest)) {
        localFileUtil.removeFileOrDir(dest);
      }
      if (deleteSrc) {
        localFileUtil.moveFileOrDir(src, dest);
      } else {
        localFileUtil.copyFileOrDir(src, dest);
      }
      return;
    }
  }

  /** Merges {@code srcDir} into {@code destDir}. */
  private void mergeDir(Path srcDir, Path destDir)
      throws MobileHarnessException, InterruptedException {
    if (isLocalFileType(destDir)) {
      localFileUtil.mergeDir(srcDir, destDir);
      return;
    }
  }

  /**
   * Moves {@code srcDir} onto {@code destDir} via a single atomic rename when {@code destDir} is
   * absent or an empty local directory on the same filesystem. Grants full permissions on {@code
   * srcDir} first so {@code destDir} is never replaced with unnormalized entries. Leaves {@code
   * destDir} intact and returns {@code false} if {@code destDir} is a symlink, a non-empty
   * directory, or on another filesystem.
   */
  private boolean tryMoveLocalDir(Path srcDir, Path destDir) throws InterruptedException {
    Path fileName = destDir.getFileName();
    if (fileName == null || fileName.toString().equals(".")) {
      return false;
    }
    for (Path segment : destDir) {
      if (segment.toString().equals("..")) {
        return false;
      }
    }
    boolean destExists;
    try {
      if (Files.isSymbolicLink(destDir)) {
        return false;
      }
      destExists = Files.exists(destDir, LinkOption.NOFOLLOW_LINKS);
      if (destExists) {
        if (!Files.isDirectory(destDir, LinkOption.NOFOLLOW_LINKS)) {
          return false;
        }
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(destDir)) {
          if (entries.iterator().hasNext()) {
            return false;
          }
        }
      }
    } catch (IOException | DirectoryIteratorException | SecurityException e) {
      logger.atInfo().withCause(e).log(
          "Could not inspect %s before atomic move; falling back to mergeDir", destDir);
      return false;
    }
    try {
      localFileUtil.grantFileOrDirFullAccessRecursively(srcDir);
    } catch (MobileHarnessException | SecurityException e) {
      logger.atInfo().withCause(e).log(
          "Could not grant full access to %s before atomic move; falling back to mergeDir", srcDir);
      return false;
    }
    if (!destExists) {
      try {
        localFileUtil.prepareParentDir(destDir);
      } catch (MobileHarnessException | SecurityException e) {
        logger.atInfo().withCause(e).log(
            "Could not prepare parent dir of %s before atomic move; falling back to mergeDir",
            destDir);
        return false;
      }
    }
    try {
      Files.move(
          srcDir, destDir, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
      return true;
    } catch (IOException | UnsupportedOperationException | SecurityException e) {
      logger.atInfo().withCause(e).log(
          "Could not atomically move %s to %s; falling back to mergeDir", srcDir, destDir);
      return false;
    }
  }

  /**
   * Returns true if {@code file} targets a local filesystem path eligible for an atomic directory
   * move. Unlike {@link #isLocalFileType}, this avoids {@code Path.startsWith("//")}, which
   * collapses to root {@code "/"} and matches every absolute local path.
   */
  private static boolean isLocalMoveTarget(Path file) {
    if (!file.getFileSystem().equals(FileSystems.getDefault())) {
      return false;
    }
    Path normalized = file.normalize();
    String pathString = normalized.toString();
    Path absNormalized =
        normalized.isAbsolute() ? normalized : normalized.toAbsolutePath().normalize();
    for (RemoteFileType type : RemoteFileType.values()) {
      String prefix = type.prefix();
      if (prefix.equals("//")) {
        continue;
      }
      if (pathString.startsWith(prefix)) {
        return false;
      }
      int schemeSeparatorIndex = prefix.indexOf("://");
      if (schemeSeparatorIndex >= 0) {
        String collapsedPrefix = prefix.replace("://", ":/");
        String bareScheme = prefix.substring(0, schemeSeparatorIndex + 1);
        if (pathString.startsWith(collapsedPrefix) || pathString.equals(bareScheme)) {
          return false;
        }
        continue;
      }
      if (prefix.contains(":")) {
        continue;
      }
      Path prefixPath = Path.of(prefix);
      if (prefixPath.getNameCount() > 0) {
        if (normalized.startsWith(prefixPath)
            || (prefixPath.isAbsolute() && absNormalized.startsWith(prefixPath))) {
          return false;
        }
      }
    }
    return true;
  }

  private static CompressOptions toCompressOptions(FileTransferParameters params) {
    return CompressOptions.newBuilder()
        .setStoreOnly(params.zipStoreOnly())
        .setTimeoutMs(params.zipTimeout().toMillis())
        .build();
  }

  /**
   * Gets file {@code remote} from server and saves to {@code local} if size of {@code remote} is
   * less than {@link FileTransferParameters#smallFileSize} used when constructing this instance.
   *
   * @return {@link FileOperationStatus} for get operation.
   */
  private FileOperationStatus getFileDirectlyIfSmall(Path remote, Path local)
      throws MobileHarnessException, InterruptedException {
    if (params.smallFileSize() < 0) {
      return FileOperationStatus.create(false, -1L);
    }
    try {
      GetFileResponse response =
          stub.getFile(
              GetFileRequest.newBuilder()
                  .setFileSizeByteLimit(params.smallFileSize())
                  .setPath(remote.toString())
                  .setCompressOptions(toCompressOptions(params))
                  .build(),
              impersonationUser);
      if (response.getSizeExceed()) {
        return FileOperationStatus.create(false, 0L);
      }
      Path tmpReceivedFile = tmpDir.resolve(Long.toUnsignedString(random.nextLong()));
      localFileUtil.prepareParentDir(tmpReceivedFile);
      localFileUtil.writeToFile(tmpReceivedFile.toString(), response.getContent().toByteArray());

      saveReceivedFile(
          tmpReceivedFile,
          local,
          remote,
          response.getIsCompressed(),
          ReceivedFileCleanup.DELETE_IN_FINALLY);
      logger.atInfo().log(
          "File %s size %s is less than %s, got directly from server",
          remote, prettySize(response.getContent().size()), prettySize(params.smallFileSize()));
      return FileOperationStatus.create(true, (long) response.getContent().size());
    } catch (MobileHarnessException e) {
      if (isMethodNonFound(e)) {
        logger.atInfo().log(
            "Skip getting file %s directly, because lab server doesn't support it yet.", remote);
        return FileOperationStatus.create(false, -1L);
      }
      throw e;
    }
  }

  private String prettySize(long size) {
    return StrUtil.getHumanReadableSize(size);
  }

  private UploadFileResponse uploadFileToGcsFromServer(UploadFileRequest request, Path local)
      throws MobileHarnessException, InterruptedException {
    return withTimeout(
        () -> {
          StartUploadingFileResponse response =
              withRetry(
                  () -> stub.startUploadingFile(request, initialTimeout, impersonationUser),
                  "trigger server uploading file " + local);
          if (response.hasResponse()) {
            return response.getResponse();
          }

          String processId = response.getProcessId();
          boolean success = false;
          try {
            Any finalResponse =
                waitUntilProcessFinished(
                    processId,
                    String.format("get status of uploading file [%s] %s", processId, local));
            success = true;
            return finalResponse.unpack(UploadFileResponse.class);
          } finally {
            if (!success) {
              try {
                logger.atInfo().log("[%s] Canceling uploading process", processId);
                var unused = stub.cancelProcess(processId);
              } catch (MobileHarnessException e) {
                logger.atWarning().withCause(e).log(
                    "[%s] Failed to abort uploading process from peer side! Proceeding as-is.",
                    processId);
              }
            }
          }
        },
        "let server uploading file " + local,
        /* isUploadFile= */ true);
  }

  /**
   * Waits until the peer has finished process {@code processId}. Starts with {@link
   * FileTransferParameters#initialProcessStatusPollInterval} and doubles the wait after each
   * unfinished check up to {@link #MAX_GET_PROCESS_STATUS_INTERVAL} (or the initial interval if
   * larger).
   *
   * @param statusMsg what a status check does, for logging
   * @return the response the process finished with
   */
  private Any waitUntilProcessFinished(String processId, String statusMsg)
      throws MobileHarnessException, InterruptedException {
    Duration interval = params.initialProcessStatusPollInterval();
    Duration maxInterval = Comparators.max(interval, MAX_GET_PROCESS_STATUS_INTERVAL);
    while (!Thread.interrupted()) {
      GetProcessStatusResponse statusResponse =
          withRetry(() -> stub.getProcessStatus(processId, impersonationUser), statusMsg);
      if (statusResponse.getStatus() == ProcessStatus.FINISHED) {
        return statusResponse.getResponse();
      }
      sleeper.sleep(interval);
      interval = Comparators.min(interval.multipliedBy(2), maxInterval);
    }
    throw new InterruptedException("Interrupted while waiting for process " + processId);
  }

  private Path join(Path dir, Path sub) {
    if (sub.isAbsolute()) {
      sub = sub.getRoot().relativize(sub);
    }
    return dir.resolve(sub);
  }

  /** Decompress directory {@code zipPath}, and saves output in {@code outputDir}. */
  private void decompressDirectory(Path zipPath, Path outputDir)
      throws MobileHarnessException, InterruptedException {
    localFileUtil.removeFileOrDir(outputDir);
    localFileUtil.prepareParentDir(outputDir);
    logger.atInfo().log(
        "Start to unzip the file %s to %s; timeout: %s ms",
        zipPath, outputDir, params.zipTimeout().toMillis());
    localFileUtil.unzipFile(
        zipPath.toAbsolutePath().toString(),
        outputDir.toAbsolutePath().toString(),
        params.zipTimeout());
    logger.atInfo().log(
        "Unzipped file: %s to %s; timeout: %s ms",
        zipPath, outputDir, params.zipTimeout().toMillis());
  }

  /**
   * Executes {@code func} and attempts at most {@link FileTransferParameters#attempts} times if
   * failed.
   */
  private <ResponseT> ResponseT withRetry(Callable<ResponseT> func, String msg)
      throws MobileHarnessException, InterruptedException {
    logger.atInfo().log("Start to %s", msg);
    ArrayList<String> exceptions = new ArrayList<>();
    for (int i = 0; i < params.attempts(); i++) {
      try {
        ResponseT response = func.call();
        if (i > 0) {
          logger.atInfo().log("Finish to %s in %d retries", msg, i);
        } else {
          logger.atInfo().log("Finish to %s", msg);
        }
        return response;
      } catch (InterruptedException e) {
        throw e;
      } catch (MobileHarnessException e) {
        Optional<String> deadlineExceededStackTrace = lookForDeadlineExceededStackTrace(e);
        if (deadlineExceededStackTrace.isPresent()) {
          exceptions.add(Instant.now() + ":" + deadlineExceededStackTrace.get());
          continue;
        }
        throw e;
      } catch (Throwable e) {
        throw new MobileHarnessException(InfraErrorId.FT_GENERAL_ERROR, "Failed to " + msg, e);
      }
    }
    throw new MobileHarnessException(
        InfraErrorId.FT_GENERAL_ERROR,
        String.format(
            "Failed to %s after %s attempts. Exceptions from all tries:\n%s",
            msg, params.attempts(), String.join(",", exceptions)));
  }

  private static Optional<String> lookForDeadlineExceededStackTrace(MobileHarnessException e) {
    Optional<Status> status =
        lookForRpcStatus(e.getCause()).filter(s -> Objects.equals(s.getCode(), DEADLINE_EXCEEDED));
    return status.isPresent() ? Optional.of(Throwables.getStackTraceAsString(e)) : Optional.empty();
  }

  private static Optional<Status> lookForRpcStatus(Throwable cause) {
    while (cause != null) {
      if (cause instanceof StatusException statusException) {
        return Optional.of(statusException.getStatus());
      } else if (cause instanceof RpcExceptionWithErrorId rpcExceptionWithErrorId
          && rpcExceptionWithErrorId.getUnderlyingRpcException()
              instanceof StatusRuntimeException statusRuntimeException) {
        return Optional.of(statusRuntimeException.getStatus());
      } else {
        cause = cause.getCause();
      }
    }
    return Optional.empty();
  }

  /**
   * Executes {@code func} in with timeout {@link FileTransferParameters#timeout}.
   *
   * @throws MobileHarnessException if failed to execute {@code func} or timeout
   */
  @SuppressWarnings("Interruption")
  @CanIgnoreReturnValue
  private <ResponseT> ResponseT withTimeout(
      Callable<ResponseT> func, String msg, boolean isUploadFile)
      throws InterruptedException, MobileHarnessException {
    logger.atInfo().log("Start to %s", msg);
    Future<ResponseT> future;
    synchronized (shutdownLock) {
      if (isShutdown) {
        throw new MobileHarnessException(
            InfraErrorId.FT_GENERAL_ERROR, String.format("Client is shut down; cannot %s", msg));
      }
      future = threadPool.submit(func);
      inFlightFutures.add(future);
    }
    try {
      ResponseT response = future.get(params.timeout().toMillis(), MILLISECONDS);
      logger.atInfo().log("Finish to %s", msg);
      return response;
    } catch (ExecutionException | CancellationException e) {
      throw new MobileHarnessException(InfraErrorId.FT_GENERAL_ERROR, "Failed to " + msg, e);
    } catch (TimeoutException e) {
      // Cancel the worker future on timeout to prevent the thread from leaking.
      future.cancel(true);
      throw new MobileHarnessException(
          isUploadFile
              ? InfraErrorId.LAB_UPLOAD_FILE_TIMEOUT
              : InfraErrorId.LAB_DOWNLOAD_FILE_TIMEOUT,
          String.format("Timeout to %s", msg),
          e);
    } catch (InterruptedException e) {
      // Propagate interruption to the worker thread to stop the task immediately.
      future.cancel(true);
      throw e;
    } finally {
      synchronized (shutdownLock) {
        inFlightFutures.remove(future);
      }
    }
  }

  /** Returns true if {@code file} is a writable file type. */
  private boolean isWritableFileType(Path file) {
    boolean isNonLocal =
        stream(RemoteFileType.values()).anyMatch(t -> file.toString().startsWith(t.prefix()));
    if (isNonLocal) {
      return NON_LOCAL_WRITABLE_FILE_TYPE.stream()
          .anyMatch(t -> file.toString().startsWith(t.prefix()));
    }
    // Local file.
    return true;
  }

  /** Returns true if {@code file} is a writable file type. */
  private boolean isLocalFileType(Path file) {
    return stream(RemoteFileType.values()).noneMatch(t -> file.startsWith(t.prefix()));
  }

  /** {@inheritDoc} */
  @Override
  public long downloadFile(String remote, String local)
      throws MobileHarnessException, InterruptedException {
    return getFile(Path.of(remote), Path.of(local));
  }

  /** {@inheritDoc} */
  @Override
  public List<FileInfo> listFiles(String dir) throws MobileHarnessException {
    return stub.listFiles(ListFilesRequest.newBuilder().setDirPath(dir).build(), impersonationUser)
        .getFileList();
  }

  /** {@inheritDoc} */
  @Override
  @SuppressWarnings("Interruption")
  public void shutdown() {
    ImmutableList<Future<?>> futuresToCancel;
    synchronized (shutdownLock) {
      isShutdown = true;
      futuresToCancel = ImmutableList.copyOf(inFlightFutures);
      inFlightFutures.clear();
    }
    for (Future<?> future : futuresToCancel) {
      future.cancel(true);
    }
    stub.shutdown();
  }

  private boolean fileOrDirExists(String path) {
    return localFileUtil.isFileOrDirExist(path);
  }

  private boolean dirExists(String local) {
    return localFileUtil.isDirExist(local);
  }

  private long getFileSize(Path file) throws MobileHarnessException {
    return localFileUtil.getFileSize(file);
  }

  private List<Path> listFilesForPath(Path local) throws MobileHarnessException {
    return listFilesForLocalPath(local);
  }

  private ImmutableList<Path> listFilesForLocalPath(Path local) throws MobileHarnessException {
    return localFileUtil.listFiles(local.toString(), true).stream()
        .map(File::toPath)
        .collect(toImmutableList());
  }

  private byte[] readBytes(Path local) throws MobileHarnessException {
    return readLocalBytes(local);
  }

  private byte[] readLocalBytes(Path local) throws MobileHarnessException {
    return localFileUtil.readBinaryFile(local.toString());
  }

  private void removeLocalFileOrDir(Path local)
      throws InterruptedException, MobileHarnessException {
    localFileUtil.removeFileOrDir(local);
  }

  private boolean isFileExists(Path local) {
    return localFileUtil.isFileExist(local);
  }

  private void prepareParentDir(Path local) throws MobileHarnessException {
    localFileUtil.prepareParentDir(local);
  }
}
