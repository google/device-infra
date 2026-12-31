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

import static com.google.common.collect.ImmutableList.toImmutableList;

import com.google.common.collect.ImmutableList;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata.PlannedModule;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Attribute;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Module;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.infra.ats.console.result.xml.XmlConstants;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.protobuf.ExtensionRegistryLite;
import com.google.protobuf.MessageLite;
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
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Utilities for the session metadata and retry baseline files of an incremental store. */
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
   * Writes {@code proto} atomically to {@code targetPath} only if no file exists there yet.
   *
   * @throws IOException if the target path is non-regular (e.g., directory or symlink) or writing
   *     fails
   */
  public static void writeIfAbsent(MessageLite proto, Path targetPath) throws IOException {
    if (!Files.notExists(targetPath, LinkOption.NOFOLLOW_LINKS)) {
      if (Files.isRegularFile(targetPath, LinkOption.NOFOLLOW_LINKS)) {
        return;
      }
      throw new IOException(
          String.format("Existing proto path [%s] is not a regular file", targetPath));
    }
    writeToFile(proto, targetPath);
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
    if (!Files.isDirectory(storeDir, LinkOption.NOFOLLOW_LINKS)) {
      return Optional.empty();
    }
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
   * Reads {@code <storeDir>/baseline.pb} if it exists, returning empty when absent and throwing
   * {@link IOException} if it exists as a non-regular file or cannot be read.
   */
  public static Optional<Result> readBaselineIfPresent(Path storeDir) throws IOException {
    Path baselinePath = storeDir.resolve(XtsConstants.INCREMENTAL_BASELINE_FILE_NAME);
    if (Files.notExists(baselinePath, LinkOption.NOFOLLOW_LINKS)) {
      return Optional.empty();
    }
    if (!Files.isRegularFile(baselinePath, LinkOption.NOFOLLOW_LINKS)) {
      throw new IOException(
          String.format("Incremental baseline path [%s] is not a regular file", baselinePath));
    }
    try (InputStream in =
        new BufferedInputStream(Files.newInputStream(baselinePath, LinkOption.NOFOLLOW_LINKS))) {
      return Optional.of(Result.parseFrom(in, ExtensionRegistryLite.getEmptyRegistry()));
    }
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
   * Returns the subset of {@code parentMetadata}'s {@code pending_tf_job_names} that still lack an
   * {@code invocation.pb} in {@code parentResultDir}'s incremental store.
   */
  public static ImmutableList<String> resolvePendingTfJobNames(
      IncrementalSessionMetadata parentMetadata, Path parentResultDir) {
    Path parentStoreDir = parentResultDir.resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    // A finished first run (session_end.pb without baseline.pb) ran every job the device needed,
    // even if an unused job (e.g. MCTS) had no matching modules and wrote no invocation.pb. A
    // narrowed retry also writes session_end.pb, so baseline.pb keeps its unstarted jobs pending.
    if (Files.isRegularFile(
            parentStoreDir.resolve(XtsConstants.INCREMENTAL_SESSION_END_FILE_NAME),
            LinkOption.NOFOLLOW_LINKS)
        && !Files.isRegularFile(
            parentStoreDir.resolve(XtsConstants.INCREMENTAL_BASELINE_FILE_NAME),
            LinkOption.NOFOLLOW_LINKS)) {
      return ImmutableList.of();
    }
    return parentMetadata.getPendingTfJobNamesList().stream()
        .filter(jobName ->
            !Files.isRegularFile(
                parentStoreDir
                    .resolve(jobName)
                    .resolve(XtsConstants.INCREMENTAL_INVOCATION_FILE_NAME),
                LinkOption.NOFOLLOW_LINKS))
        .collect(toImmutableList());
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

  private static void writeToFile(MessageLite proto, Path targetFile) throws IOException {
    Path parent = targetFile.getParent();
    if (parent != null) {
      Files.createDirectories(parent);
    }
    Path tmpFile = targetFile.resolveSibling(targetFile.getFileName() + ".tmp");
    try {
      try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(tmpFile))) {
        proto.writeTo(out);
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
