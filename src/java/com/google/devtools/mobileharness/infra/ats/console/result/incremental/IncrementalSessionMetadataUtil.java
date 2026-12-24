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

import static com.google.common.base.Preconditions.checkArgument;

import com.google.common.base.Strings;
import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.infra.ats.common.SessionHandlerHelper;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata.PlannedModule;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Attribute;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Module;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.infra.ats.console.result.xml.XmlConstants;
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
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Utilities for reading, writing, and constructing {@link IncrementalSessionMetadata}. */
public final class IncrementalSessionMetadataUtil {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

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
   * Reads {@link IncrementalSessionMetadata} from {@code <storeDir>/session_metadata.pb} if present
   * and readable, returning empty without throwing if absent, non-regular, or unreadable.
   */
  public static Optional<IncrementalSessionMetadata> readFromStoreDirIfPresent(Path storeDir) {
    Path metadataPath = storeDir.resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME);
    if (!Files.isRegularFile(metadataPath, LinkOption.NOFOLLOW_LINKS)) {
      return Optional.empty();
    }
    try {
      return Optional.of(readFromFile(metadataPath));
    } catch (IOException e) {
      logger.atWarning().withCause(e).log(
          "Failed to read incremental session metadata from [%s], ignoring it.", metadataPath);
      return Optional.empty();
    }
  }

  /**
   * Returns the incremental store subdirectory name for {@code tradefedJob}, falling back to {@link
   * XtsConstants#STATIC_XTS_JOB_NAME} when {@link XtsConstants#XTS_JOB_NAME} is unset or empty.
   */
  public static String tfJobStoreName(JobInfo tradefedJob) {
    return tradefedJob
        .properties()
        .getOptional(XtsConstants.XTS_JOB_NAME)
        .filter(name -> !name.isEmpty())
        .orElse(XtsConstants.STATIC_XTS_JOB_NAME);
  }

  /**
   * Builds the {@link PlannedModule} for {@code nonTradefedJob}, including {@code [parameter]} in
   * {@code name} and omitting empty {@code abi}.
   */
  public static PlannedModule plannedModule(JobInfo nonTradefedJob) {
    String moduleName = nonTradefedJob.properties().get(SessionHandlerHelper.XTS_MODULE_NAME_PROP);
    checkArgument(
        !Strings.isNullOrEmpty(moduleName),
        "Missing %s property on non-Tradefed job",
        SessionHandlerHelper.XTS_MODULE_NAME_PROP);
    String parameter =
        nonTradefedJob.properties().get(SessionHandlerHelper.XTS_MODULE_PARAMETER_PROP);
    if (!Strings.isNullOrEmpty(parameter)) {
      moduleName = String.format("%s[%s]", moduleName, parameter);
    }
    PlannedModule.Builder moduleBuilder = PlannedModule.newBuilder().setName(moduleName);
    String abi = nonTradefedJob.properties().get(SessionHandlerHelper.XTS_MODULE_ABI_PROP);
    if (!Strings.isNullOrEmpty(abi)) {
      moduleBuilder.setAbi(abi);
    }
    return moduleBuilder.build();
  }

  /**
   * Resolves scheduled Tradefed job store names from {@code tradefedJobs}, recording an unnamed job
   * as {@link XtsConstants#STATIC_XTS_JOB_NAME} and deduplicating while preserving order.
   */
  public static ImmutableList<String> resolveExpectedTfJobNames(List<JobInfo> tradefedJobs) {
    Set<String> jobNames = new LinkedHashSet<>();
    for (JobInfo jobInfo : tradefedJobs) {
      jobNames.add(tfJobStoreName(jobInfo));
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
      modules.add(plannedModule(jobInfo));
    }
    return ImmutableList.copyOf(modules);
  }

  /**
   * Returns {@code report} with its {@code command_line_args} attribute set from {@code metadata},
   * removing any existing {@code command_line_args} attribute (and omitting it if empty).
   */
  public static Result applyCommandLineArgs(Result report, IncrementalSessionMetadata metadata) {
    Result.Builder builder = report.toBuilder();
    List<Attribute> attributes = new ArrayList<>();
    for (Attribute attribute : builder.getAttributeList()) {
      if (!attribute.getKey().equals(XmlConstants.COMMAND_LINE_ARGS)) {
        attributes.add(attribute);
      }
    }
    if (!metadata.getCommandLineArgs().isEmpty()) {
      attributes.add(
          Attribute.newBuilder()
              .setKey(XmlConstants.COMMAND_LINE_ARGS)
              .setValue(metadata.getCommandLineArgs())
              .build());
    }
    return builder.clearAttribute().addAllAttribute(attributes).build();
  }

  /**
   * Creates unexecuted non-Tradefed {@link Module} entries ({@code done=false}, {@code
   * is_non_tf_module=true}) for any expected module in {@code metadata} absent from {@code
   * existingModules}.
   */
  public static ImmutableList<Module> createUnexecutedNonTfModules(
      Collection<Module> existingModules, IncrementalSessionMetadata metadata) {
    Set<ModuleKey> seenModules = new HashSet<>();
    for (Module module : existingModules) {
      seenModules.add(new ModuleKey(module.getAbi(), module.getName()));
    }
    ImmutableList.Builder<Module> unexecutedModules = ImmutableList.builder();
    for (PlannedModule plannedModule : metadata.getExpectedNonTfModulesList()) {
      if (!seenModules.add(new ModuleKey(plannedModule.getAbi(), plannedModule.getName()))) {
        continue;
      }
      Module.Builder moduleBuilder =
          Module.newBuilder()
              .setName(plannedModule.getName())
              .setDone(false)
              .setIsNonTfModule(true)
              .setPassed(0)
              .setTotalTests(0);
      if (!plannedModule.getAbi().isEmpty()) {
        moduleBuilder.setAbi(plannedModule.getAbi());
      }
      unexecutedModules.add(moduleBuilder.build());
    }
    return unexecutedModules.build();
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

  private record ModuleKey(String abi, String name) {}
}
