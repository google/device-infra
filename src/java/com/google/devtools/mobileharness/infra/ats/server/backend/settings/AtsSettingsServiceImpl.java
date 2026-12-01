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

package com.google.devtools.mobileharness.infra.ats.server.backend.settings;

import static com.google.devtools.mobileharness.shared.util.time.TimeUtils.isDurationPositive;
import static com.google.devtools.mobileharness.shared.util.time.TimeUtils.toJavaDuration;

import com.google.devtools.mobileharness.infra.ats.server.backend.grpc.AtsGrpcInvoker;
import com.google.devtools.mobileharness.infra.ats.server.backend.grpc.AtsServiceException;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.AtsSettingsServiceGrpc;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.AtsSettingsServiceGrpc.AtsSettingsServiceImplBase;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerConfig;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerCriterion;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerOperation;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerPolicy;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerPolicy.Target;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerSettings;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.GetFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.ResetFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.UpdateFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.backend.storage.AtsSettingsStore;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import io.grpc.stub.StreamObserver;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import javax.inject.Inject;
import javax.inject.Singleton;

/** gRPC implementation of {@code AtsSettingsService} for file cleaner settings CRUD. */
@Singleton
public final class AtsSettingsServiceImpl extends AtsSettingsServiceImplBase {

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
      String name = requireNonBlank(policy.getName(), "policy.name");
      if (!policyNames.add(name)) {
        throw AtsServiceException.invalidArgument("Duplicate file cleaner policy name: " + name);
      }
      if (policy.getTarget() == Target.TARGET_UNSPECIFIED) {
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
            if (!isDurationPositive(toJavaDuration(criterion.getLastAccessTime().getTtl()))) {
              throw AtsServiceException.invalidArgument(
                  "Policy '" + name + "' last_access_time.ttl must be positive");
            }
          }
          case LAST_MODIFIED_TIME -> {
            if (!isDurationPositive(toJavaDuration(criterion.getLastModifiedTime().getTtl()))) {
              throw AtsServiceException.invalidArgument(
                  "Policy '" + name + "' last_modified_time.ttl must be positive");
            }
          }
          case NAME_MATCH -> {
            String pattern = requireNonBlank(criterion.getNameMatch().getPattern(), "pattern");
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
      String name = requireNonBlank(config.getName(), "config.name");
      if (!configNames.add(name)) {
        throw AtsServiceException.invalidArgument("Duplicate file cleaner config name: " + name);
      }
      if (config.getDirectoriesList().isEmpty()) {
        throw AtsServiceException.invalidArgument(
            "File cleaner config '" + name + "' must specify at least one directory");
      }
      for (String policyName : config.getPolicyNamesList()) {
        if (!policyNames.contains(policyName)) {
          throw AtsServiceException.invalidArgument(
              "File cleaner config '" + name + "' references unknown policy '" + policyName + "'");
        }
      }
    }
  }

  @CanIgnoreReturnValue
  private static String requireNonBlank(String value, String fieldName) {
    if (value == null || value.isBlank()) {
      throw AtsServiceException.invalidArgument(fieldName + " is required");
    }
    return value.trim();
  }
}
