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

package com.google.devtools.mobileharness.infra.ats.server.rpc.service;

import com.google.devtools.mobileharness.infra.ats.server.controller.settings.DefaultFileCleanerSettings;
import com.google.devtools.mobileharness.infra.ats.server.proto.AtsSettingsServiceGrpc;
import com.google.devtools.mobileharness.infra.ats.server.proto.AtsSettingsServiceGrpc.AtsSettingsServiceImplBase;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerConfig;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerCriterion;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerOperation;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerPolicy;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerPolicy.Target;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerSettings;
import com.google.devtools.mobileharness.infra.ats.server.proto.GetFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.ResetFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.UpdateFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.storage.AtsSettingsStore;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.protobuf.Duration;
import com.google.protobuf.util.Durations;
import io.grpc.stub.StreamObserver;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import javax.inject.Inject;
import javax.inject.Singleton;

/** gRPC implementation of {@code AtsSettingsService} for file cleaner settings CRUD. */
@Singleton
public final class AtsSettingsServiceImpl extends AtsSettingsServiceImplBase {

  private static final int MAX_REGEX_PATTERN_LENGTH = 1024;

  private final AtsSettingsStore store;

  @Inject
  AtsSettingsServiceImpl(AtsSettingsStore store) {
    this.store = store;
  }

  @Override
  public void getFileCleanerSettings(
      GetFileCleanerSettingsRequest request, StreamObserver<FileCleanerSettings> responseObserver) {
    AtsGrpcInvoker.invoke(
        AtsSettingsServiceGrpc.getGetFileCleanerSettingsMethod(),
        responseObserver,
        () -> store.getFileCleanerSettings().orElseGet(DefaultFileCleanerSettings::getDefault));
  }

  @Override
  public void updateFileCleanerSettings(
      UpdateFileCleanerSettingsRequest request,
      StreamObserver<FileCleanerSettings> responseObserver) {
    AtsGrpcInvoker.invoke(
        AtsSettingsServiceGrpc.getUpdateFileCleanerSettingsMethod(),
        responseObserver,
        () -> {
          if (!request.hasSettings()) {
            throw AtsServiceException.invalidArgument("settings is required");
          }
          FileCleanerSettings settings = request.getSettings();
          validateFileCleanerSettings(settings);
          store.putFileCleanerSettings(settings);
          return settings;
        });
  }

  @Override
  public void resetFileCleanerSettings(
      ResetFileCleanerSettingsRequest request,
      StreamObserver<FileCleanerSettings> responseObserver) {
    AtsGrpcInvoker.invoke(
        AtsSettingsServiceGrpc.getResetFileCleanerSettingsMethod(),
        responseObserver,
        () -> {
          store.deleteFileCleanerSettings();
          return DefaultFileCleanerSettings.getDefault();
        });
  }

  /** Validates strongly typed {@link FileCleanerSettings} policies and config references. */
  public static void validateFileCleanerSettings(FileCleanerSettings settings) {
    Set<String> policyNames = new HashSet<>();
    for (FileCleanerPolicy policy : settings.getPoliciesList()) {
      String name = requireTrimmedNonBlank(policy.getName(), "policy.name");
      if (!policyNames.add(name)) {
        throw AtsServiceException.invalidArgument("Duplicate file cleaner policy name: " + name);
      }
      Target target = policy.getTarget();
      if (target != Target.FILE && target != Target.DIRECTORY) {
        throw AtsServiceException.invalidArgument(
            "File cleaner policy '" + name + "' must specify target (FILE or DIRECTORY)");
      }
      if (policy.getOperation().getOperationCase()
          == FileCleanerOperation.OperationCase.OPERATION_NOT_SET) {
        throw AtsServiceException.invalidArgument(
            "File cleaner policy '" + name + "' must specify an operation");
      }
      if (policy.getCriteriaList().isEmpty()) {
        throw AtsServiceException.invalidArgument(
            "File cleaner policy '" + name + "' must specify at least one criterion");
      }
      for (FileCleanerCriterion criterion : policy.getCriteriaList()) {
        switch (criterion.getCriterionCase()) {
          case LAST_ACCESS_TIME -> {
            Duration ttl = criterion.getLastAccessTime().getTtl();
            if (!Durations.isValid(ttl) || !Durations.isPositive(ttl)) {
              throw AtsServiceException.invalidArgument(
                  "Policy '" + name + "' last_access_time.ttl must be valid and positive");
            }
          }
          case LAST_MODIFIED_TIME -> {
            Duration ttl = criterion.getLastModifiedTime().getTtl();
            if (!Durations.isValid(ttl) || !Durations.isPositive(ttl)) {
              throw AtsServiceException.invalidArgument(
                  "Policy '" + name + "' last_modified_time.ttl must be valid and positive");
            }
          }
          case NAME_MATCH -> {
            String pattern = requireNonBlank(criterion.getNameMatch().getPattern(), "pattern");
            if (pattern.length() > MAX_REGEX_PATTERN_LENGTH) {
              throw AtsServiceException.invalidArgument(
                  "Policy '"
                      + name
                      + "' regex pattern exceeds max length "
                      + MAX_REGEX_PATTERN_LENGTH);
            }
            try {
              Pattern unusedCompiled = Pattern.compile(pattern);
            } catch (PatternSyntaxException e) {
              throw AtsServiceException.invalidArgument(
                  "Policy '" + name + "' has invalid regex pattern: " + e.getMessage());
            }
          }
          case SYSTEM_AVAILABLE_SPACE -> {
            if (criterion.getSystemAvailableSpace().getThresholdBytes() <= 0L) {
              throw AtsServiceException.invalidArgument(
                  "Policy '" + name + "' system_available_space.threshold_bytes must be > 0");
            }
          }
          case CRITERION_NOT_SET ->
              throw AtsServiceException.invalidArgument(
                  "Policy '" + name + "' contains an empty criterion");
        }
      }
    }

    Set<String> configNames = new HashSet<>();
    for (FileCleanerConfig config : settings.getConfigsList()) {
      String name = requireTrimmedNonBlank(config.getName(), "config.name");
      if (!configNames.add(name)) {
        throw AtsServiceException.invalidArgument("Duplicate file cleaner config name: " + name);
      }
      if (config.getDirectoriesList().isEmpty()) {
        throw AtsServiceException.invalidArgument(
            "File cleaner config '" + name + "' must specify at least one directory");
      }
      Set<Path> seenDirectories = new HashSet<>();
      for (String directory : config.getDirectoriesList()) {
        Path normalized = validateDirectory(directory, name);
        if (!seenDirectories.add(normalized)) {
          throw AtsServiceException.invalidArgument(
              "File cleaner config '"
                  + name
                  + "' contains duplicate directory '"
                  + directory
                  + "'");
        }
      }
      Set<String> seenPolicyNames = new HashSet<>();
      for (String policyName : config.getPolicyNamesList()) {
        if (!policyNames.contains(policyName)) {
          throw AtsServiceException.invalidArgument(
              "File cleaner config '" + name + "' references unknown policy '" + policyName + "'");
        }
        if (!seenPolicyNames.add(policyName)) {
          throw AtsServiceException.invalidArgument(
              "File cleaner config '"
                  + name
                  + "' references duplicate policy '"
                  + policyName
                  + "'");
        }
      }
    }
  }

  /** Validates that {@code directory} is a clean non-root absolute path without {@code ..}. */
  private static Path validateDirectory(String directory, String configName) {
    requireTrimmedNonBlank(directory, "config.directory");
    Path path;
    try {
      path = Path.of(directory);
    } catch (InvalidPathException e) {
      throw AtsServiceException.invalidArgument(
          "File cleaner config '" + configName + "' has invalid directory path: " + e.getMessage());
    }
    if (!path.isAbsolute()) {
      throw AtsServiceException.invalidArgument(
          "File cleaner config '"
              + configName
              + "' directory '"
              + directory
              + "' must be an absolute path");
    }
    for (Path segment : path) {
      if (segment.toString().equals("..")) {
        throw AtsServiceException.invalidArgument(
            "File cleaner config '"
                + configName
                + "' directory '"
                + directory
                + "' must not contain '..' segments");
      }
    }
    Path normalized = path.normalize();
    if (normalized.getNameCount() == 0) {
      throw AtsServiceException.invalidArgument(
          "File cleaner config '" + configName + "' must not target filesystem root");
    }
    return normalized;
  }

  @CanIgnoreReturnValue
  private static String requireNonBlank(String value, String fieldName) {
    if (value == null || value.isBlank()) {
      throw AtsServiceException.invalidArgument(fieldName + " is required");
    }
    return value;
  }

  @CanIgnoreReturnValue
  private static String requireTrimmedNonBlank(String value, String fieldName) {
    String nonBlank = requireNonBlank(value, fieldName);
    if (!nonBlank.equals(nonBlank.trim())) {
      throw AtsServiceException.invalidArgument(
          fieldName + " must not have leading or trailing whitespace");
    }
    return nonBlank;
  }
}
