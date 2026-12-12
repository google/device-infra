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

package com.google.devtools.mobileharness.shared.util.comm.filetransfer.common.factory;

import com.google.auto.value.AutoValue;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.shared.util.comm.filetransfer.cloud.common.FileTransferConstant;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Optional;

/** Parameters to create a file transfer client. */
@AutoValue
public abstract class FileTransferParameters {

  /** Default zip timeout. */
  public static final Duration DEFAULT_ZIP_TIMEOUT = Duration.ofMinutes(10);

  /** Default interval between status checks for an async peer file transfer. */
  public static final Duration DEFAULT_PROCESS_STATUS_POLL_INTERVAL = Duration.ofSeconds(5);

  /** Default value of parameters. */
  public static final FileTransferParameters DEFAULT = builder().build();

  /** Whether compress files during zip. Its default value is true. */
  public abstract boolean zipStoreOnly();

  /** Size of shard during file uploading. */
  public abstract long uploadShardSize();

  /** Size of shard during file downloading. */
  public abstract long downloadShardSize();

  /** Timeout of zipping a file. It is {@link #DEFAULT_ZIP_TIMEOUT} by default. */
  public abstract Duration zipTimeout();

  /** Size limitation of a *small* file, which will be transferred between server and client. */
  public abstract long smallFileSize();

  /** Attempts of transferring a file if failed. */
  public abstract int attempts();

  /** Timeout of transferring a file. */
  public abstract Duration timeout();

  public abstract boolean enableCloudFileTransfer();

  /** Home directory of the file transfer client. */
  public abstract Path homeDir();

  public abstract String cloudFileTransferBucket();

  /**
   * How long a staged object counts as usable, if the client is to care.
   *
   * <p>Within it, an object is sent by telling the peer to download it. Past it, a client holding
   * the file uploads it again, which both serves the peer and renews the object.
   *
   * <p>Absent, age is not considered and any object that exists is used. That suits a client with
   * nothing to upload, as one sending what an earlier job staged has only the object, and failing
   * over its age would strand a file the peer can still read.
   */
  public abstract Optional<Duration> cloudCacheTtl();

  /**
   * Wait after the first unfinished process status check. Doubles on each subsequent unfinished
   * check up to {@link #DEFAULT_PROCESS_STATUS_POLL_INTERVAL} (or this value if larger).
   */
  public abstract Duration initialProcessStatusPollInterval();

  /**
   * Whether {@code CloudFileTransferClient#getFile} tries a direct RPC before uploading to GCS when
   * the remote path fits within {@link #smallFileSize}. Defaults to {@code true}.
   */
  public abstract boolean enableDirectGetFile();

  /**
   * Whether {@code CloudFileTransferClient} moves an unzipped directory onto a local target with an
   * atomic filesystem rename before falling back to merging its contents. Defaults to {@code
   * false}.
   */
  public abstract boolean moveUnzippedLocalDir();

  /**
   * Whether {@code CloudFileTransferClient#getFile} bypasses the local GCS cache for compressed
   * archives, downloading to a per-call temporary file and deleting it right after unzipping.
   * Defaults to {@code false}.
   */
  public abstract boolean deleteDownloadedCompressedCache();

  /** Returns a builder holding these parameters, for a caller overriding one of them. */
  public abstract Builder toBuilder();

  public static Builder builder() {
    return new AutoValue_FileTransferParameters.Builder()
        .setZipStoreOnly(false)
        .setZipTimeout(DEFAULT_ZIP_TIMEOUT)
        .setUploadShardSize(FileTransferConstant.uploadShardSize())
        .setDownloadShardSize(FileTransferConstant.downloadShardSize())
        .setSmallFileSize(FileTransferConstant.getSmallFileSize())
        .setAttempts(FileTransferConstant.getMaximumAttempts())
        .setTimeout(FileTransferConstant.getTimeout())
        .setEnableCloudFileTransfer(true)
        .setCloudFileTransferBucket(FileTransferConstant.getBucket())
        .setCloudCacheTtl(Optional.of(FileTransferConstant.getCloudCacheTtl()))
        .setInitialProcessStatusPollInterval(DEFAULT_PROCESS_STATUS_POLL_INTERVAL)
        .setEnableDirectGetFile(true)
        .setMoveUnzippedLocalDir(false)
        .setDeleteDownloadedCompressedCache(false)
        .setHomeDir(createHomeDir());
  }

  private static Path createHomeDir() {
    try {
      LocalFileUtil localFileUtil = new LocalFileUtil();
      return Path.of(localFileUtil.createTempDir("/tmp"));
    } catch (MobileHarnessException e) {
      throw new IllegalStateException("Failed to create home dir", e);
    }
  }

  /** Builder of {@link FileTransferParameters}. */
  @AutoValue.Builder
  public abstract static class Builder {

    public abstract Builder setZipStoreOnly(boolean storeOnly);

    public abstract Builder setZipTimeout(Duration timeout);

    public abstract Builder setEnableCloudFileTransfer(boolean enable);

    public abstract Builder setUploadShardSize(long uploadShardSize);

    public abstract Builder setDownloadShardSize(long downloadShardSize);

    public abstract Builder setSmallFileSize(long smallFileSize);

    public abstract Builder setAttempts(int attempts);

    public abstract Builder setTimeout(Duration timeout);

    public abstract Builder setHomeDir(Path homeDir);

    public abstract Builder setCloudFileTransferBucket(String bucket);

    public abstract Builder setCloudCacheTtl(Optional<Duration> cloudCacheTtl);

    public abstract Builder setInitialProcessStatusPollInterval(Duration interval);

    public abstract Builder setEnableDirectGetFile(boolean enable);

    public abstract Builder setMoveUnzippedLocalDir(boolean move);

    public abstract Builder setDeleteDownloadedCompressedCache(boolean delete);

    abstract FileTransferParameters autoBuild();

    public final FileTransferParameters build() {
      FileTransferParameters params = autoBuild();
      if (params.initialProcessStatusPollInterval().compareTo(Duration.ZERO) <= 0) {
        throw new IllegalArgumentException(
            "initialProcessStatusPollInterval must be positive: "
                + params.initialProcessStatusPollInterval());
      }
      return params;
    }
  }
}
