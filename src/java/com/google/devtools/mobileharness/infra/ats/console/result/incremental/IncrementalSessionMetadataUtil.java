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

package com.google.devtools.mobileharness.infra.ats.console.result.incremental;

import com.google.common.base.Strings;
import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.infra.ats.common.SessionHandlerHelper;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata.PlannedModule;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.protobuf.ExtensionRegistryLite;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Utilities for reading, writing, and constructing {@link IncrementalSessionMetadata}. */
public final class IncrementalSessionMetadataUtil {

  private IncrementalSessionMetadataUtil() {}

  /** Returns {@code <resultDir>/incremental/session_metadata.pb}. */
  public static Path sessionMetadataPath(Path resultDir) {
    return resultDir
        .resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME)
        .resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME);
  }

  /**
   * Writes {@code metadata} atomically to {@code metadataPath} only if no file exists there yet.
   *
   * @throws IOException if the target path is non-regular (e.g., directory or symlink) or writing
   *     fails
   */
  public static void writeIfAbsent(IncrementalSessionMetadata metadata, Path metadataPath)
      throws IOException {
    if (!Files.notExists(metadataPath, LinkOption.NOFOLLOW_LINKS)) {
      if (Files.isRegularFile(metadataPath, LinkOption.NOFOLLOW_LINKS)) {
        return;
      }
      throw new IOException(
          String.format("Existing metadata path [%s] is not a regular file", metadataPath));
    }
    writeToFile(metadata, metadataPath);
  }

  /**
   * Reads {@link IncrementalSessionMetadata} from {@code metadataPath} without following symlinks.
   */
  public static IncrementalSessionMetadata readFromFile(Path metadataPath) throws IOException {
    if (!Files.isRegularFile(metadataPath, LinkOption.NOFOLLOW_LINKS)) {
      throw new IOException(
          String.format(
              "Incremental session metadata path [%s] is not a regular file", metadataPath));
    }
    try (InputStream in =
        new BufferedInputStream(Files.newInputStream(metadataPath, LinkOption.NOFOLLOW_LINKS))) {
      return IncrementalSessionMetadata.parseFrom(in, ExtensionRegistryLite.getEmptyRegistry());
    }
  }

  /**
   * Resolves scheduled Tradefed job store names from {@code tradefedJobs}, recording an unnamed job
   * as {@link XtsConstants#STATIC_XTS_JOB_NAME} and deduplicating while preserving order.
   */
  public static ImmutableList<String> resolveExpectedTfJobNames(List<JobInfo> tradefedJobs) {
    Set<String> jobNames = new LinkedHashSet<>();
    for (JobInfo jobInfo : tradefedJobs) {
      String jobName =
          jobInfo
              .properties()
              .getOptional(XtsConstants.XTS_JOB_NAME)
              .filter(name -> !name.isEmpty())
              .orElse(XtsConstants.STATIC_XTS_JOB_NAME);
      jobNames.add(jobName);
    }
    return ImmutableList.copyOf(jobNames);
  }

  /**
   * Resolves expected non-Tradefed {@link PlannedModule} entries from {@code nonTradefedJobs},
   * including {@code [parameter]} in {@code name}, omitting empty {@code abi}, and deduplicating
   * while preserving order.
   */
  public static ImmutableList<PlannedModule> resolveExpectedNonTfModules(
      List<JobInfo> nonTradefedJobs) {
    Set<PlannedModule> modules = new LinkedHashSet<>();
    for (JobInfo jobInfo : nonTradefedJobs) {
      String moduleName = jobInfo.properties().get(SessionHandlerHelper.XTS_MODULE_NAME_PROP);
      String parameter = jobInfo.properties().get(SessionHandlerHelper.XTS_MODULE_PARAMETER_PROP);
      if (!Strings.isNullOrEmpty(parameter)) {
        moduleName = String.format("%s[%s]", moduleName, parameter);
      }
      PlannedModule.Builder moduleBuilder = PlannedModule.newBuilder().setName(moduleName);
      String abi = jobInfo.properties().get(SessionHandlerHelper.XTS_MODULE_ABI_PROP);
      if (!Strings.isNullOrEmpty(abi)) {
        moduleBuilder.setAbi(abi);
      }
      modules.add(moduleBuilder.build());
    }
    return ImmutableList.copyOf(modules);
  }

  private static void writeToFile(IncrementalSessionMetadata metadata, Path targetFile)
      throws IOException {
    Path parent = targetFile.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    Path tmpFile = targetFile.resolveSibling(targetFile.getFileName() + ".tmp");
    try {
      try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(tmpFile))) {
        metadata.writeTo(out);
      }
      Files.move(
          tmpFile, targetFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    } catch (IOException e) {
      try {
        Files.deleteIfExists(tmpFile);
      } catch (IOException cleanupEx) {
        e.addSuppressed(cleanupEx);
      }
      throw e;
    }
  }
}
