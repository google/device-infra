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

import static com.google.common.base.Strings.isNullOrEmpty;
import static com.google.common.collect.ImmutableList.toImmutableList;

import com.google.devtools.mobileharness.infra.ats.server.controller.settings.DefaultFileCleanerSettings;
import com.google.devtools.mobileharness.infra.ats.server.proto.AtsSettingsServiceGrpc;
import com.google.devtools.mobileharness.infra.ats.server.proto.AtsSettingsServiceGrpc.AtsSettingsServiceImplBase;
import com.google.devtools.mobileharness.infra.ats.server.proto.CreateDeviceActionRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.CreateTestRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.DeleteDeviceActionRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.DeleteDeviceActionResponse;
import com.google.devtools.mobileharness.infra.ats.server.proto.DeleteTestRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.DeleteTestResponse;
import com.google.devtools.mobileharness.infra.ats.server.proto.DeviceAction;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerConfig;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerCriterion;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerOperation;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerPolicy;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerPolicy.Target;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerSettings;
import com.google.devtools.mobileharness.infra.ats.server.proto.GetDeviceActionRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.GetFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.GetNodeConfigRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.GetTestRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.ListDeviceActionsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.ListDeviceActionsResponse;
import com.google.devtools.mobileharness.infra.ats.server.proto.ListTestsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.ListTestsResponse;
import com.google.devtools.mobileharness.infra.ats.server.proto.NodeConfig;
import com.google.devtools.mobileharness.infra.ats.server.proto.ResetFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestDefinition;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestResourceDef;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestResourceType;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestRunParameters;
import com.google.devtools.mobileharness.infra.ats.server.proto.TradefedConfigObject;
import com.google.devtools.mobileharness.infra.ats.server.proto.UpdateDeviceActionRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.UpdateFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.UpdateNodeConfigRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.UpdateTestRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.VisibilityType;
import com.google.devtools.mobileharness.infra.ats.server.storage.AtsSettingsStore;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.protobuf.Duration;
import com.google.protobuf.util.Durations;
import io.grpc.stub.StreamObserver;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import javax.inject.Inject;
import javax.inject.Singleton;

/** gRPC implementation of {@code AtsSettingsService} for ATS backend settings CRUD. */
@Singleton
public final class AtsSettingsServiceImpl extends AtsSettingsServiceImplBase {

  private static final int MAX_REGEX_PATTERN_LENGTH = 1024;
  private static final String CONFIG_SET_NAMESPACE_SEPARATOR = "::";

  private final AtsSettingsStore store;
  private final Object mutationLock = new Object();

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

  // ---- Test definitions ----

  @Override
  public void listTests(
      ListTestsRequest request, StreamObserver<ListTestsResponse> responseObserver) {
    AtsGrpcInvoker.invoke(
        AtsSettingsServiceGrpc.getListTestsMethod(),
        responseObserver,
        () ->
            ListTestsResponse.newBuilder()
                .addAllTests(
                    store.listTests().stream()
                        .filter(test ->
                            request.getIncludeHidden()
                                || test.getVisibilityType() != VisibilityType.HIDDEN)
                        .collect(toImmutableList()))
                .build());
  }

  @Override
  public void getTest(GetTestRequest request, StreamObserver<TestDefinition> responseObserver) {
    AtsGrpcInvoker.invoke(
        AtsSettingsServiceGrpc.getGetTestMethod(),
        responseObserver,
        () -> {
          String id = requireTrimmedNonBlank(request.getTestId(), "test_id");
          return store
              .getTest(id)
              .orElseThrow(() -> AtsServiceException.notFound("Test not found: " + id));
        });
  }

  @Override
  public void createTest(
      CreateTestRequest request, StreamObserver<TestDefinition> responseObserver) {
    AtsGrpcInvoker.invoke(
        AtsSettingsServiceGrpc.getCreateTestMethod(),
        responseObserver,
        () ->
            executeMutation(() -> {
              TestDefinition input = request.getTest();
              validateTest(input);
              String id = resolveNewEntityId(input.getId(), "test.id");
              if (store.getTest(id).isPresent()) {
                throw AtsServiceException.alreadyExists("Test already exists: " + id);
              }
              TestDefinition toStore = input.toBuilder().setId(id).build();
              store.putTest(toStore, /* configSetUrl= */ null);
              return toStore;
            }));
  }

  @Override
  public void updateTest(
      UpdateTestRequest request, StreamObserver<TestDefinition> responseObserver) {
    AtsGrpcInvoker.invoke(
        AtsSettingsServiceGrpc.getUpdateTestMethod(),
        responseObserver,
        () ->
            executeMutation(() -> {
              String id = requireTrimmedNonBlank(request.getTestId(), "test_id");
              TestDefinition input = request.getTest();
              if (!input.getId().isEmpty() && !input.getId().equals(id)) {
                throw AtsServiceException.invalidArgument(
                    "test.id must match test_id when provided");
              }
              validateTest(input);
              if (store.getTest(id).isEmpty()) {
                throw AtsServiceException.notFound("Test not found: " + id);
              }
              TestDefinition toStore = input.toBuilder().setId(id).build();
              // Preserve config set ownership when updating an imported test definition.
              String configSetUrl =
                  store.getEntityConfigSet(AtsSettingsStore.KIND_TEST, id).orElse(null);
              store.putTest(toStore, configSetUrl);
              return toStore;
            }));
  }

  @Override
  public void deleteTest(
      DeleteTestRequest request, StreamObserver<DeleteTestResponse> responseObserver) {
    AtsGrpcInvoker.invoke(
        AtsSettingsServiceGrpc.getDeleteTestMethod(),
        responseObserver,
        () ->
            executeMutation(() -> {
              String id = requireTrimmedNonBlank(request.getTestId(), "test_id");
              if (!store.deleteTest(id)) {
                throw AtsServiceException.notFound("Test not found: " + id);
              }
              return DeleteTestResponse.getDefaultInstance();
            }));
  }

  // ---- Device actions ----

  @Override
  public void listDeviceActions(
      ListDeviceActionsRequest request,
      StreamObserver<ListDeviceActionsResponse> responseObserver) {
    AtsGrpcInvoker.invoke(
        AtsSettingsServiceGrpc.getListDeviceActionsMethod(),
        responseObserver,
        () ->
            ListDeviceActionsResponse.newBuilder()
                .addAllDeviceActions(store.listDeviceActions())
                .build());
  }

  @Override
  public void getDeviceAction(
      GetDeviceActionRequest request, StreamObserver<DeviceAction> responseObserver) {
    AtsGrpcInvoker.invoke(
        AtsSettingsServiceGrpc.getGetDeviceActionMethod(),
        responseObserver,
        () -> {
          String id = requireTrimmedNonBlank(request.getDeviceActionId(), "device_action_id");
          return store
              .getDeviceAction(id)
              .orElseThrow(() -> AtsServiceException.notFound("DeviceAction not found: " + id));
        });
  }

  @Override
  public void createDeviceAction(
      CreateDeviceActionRequest request, StreamObserver<DeviceAction> responseObserver) {
    AtsGrpcInvoker.invoke(
        AtsSettingsServiceGrpc.getCreateDeviceActionMethod(),
        responseObserver,
        () ->
            executeMutation(() -> {
              if (!request.hasDeviceAction()) {
                throw AtsServiceException.invalidArgument("device_action is required");
              }
              DeviceAction input = request.getDeviceAction();
              validateDeviceAction(input);
              String id = resolveNewEntityId(input.getId(), "device_action.id");
              if (store.getDeviceAction(id).isPresent()) {
                throw AtsServiceException.alreadyExists("DeviceAction already exists: " + id);
              }
              DeviceAction toStore = input.toBuilder().setId(id).build();
              store.putDeviceAction(toStore, /* configSetUrl= */ null);
              return toStore;
            }));
  }

  @Override
  public void updateDeviceAction(
      UpdateDeviceActionRequest request, StreamObserver<DeviceAction> responseObserver) {
    AtsGrpcInvoker.invoke(
        AtsSettingsServiceGrpc.getUpdateDeviceActionMethod(),
        responseObserver,
        () ->
            executeMutation(() -> {
              String id = requireTrimmedNonBlank(request.getDeviceActionId(), "device_action_id");
              if (!request.hasDeviceAction()) {
                throw AtsServiceException.invalidArgument("device_action is required");
              }
              DeviceAction input = request.getDeviceAction();
              if (!input.getId().isEmpty() && !input.getId().equals(id)) {
                throw AtsServiceException.invalidArgument(
                    "device_action.id must match device_action_id when provided");
              }
              validateDeviceAction(input);
              if (store.getDeviceAction(id).isEmpty()) {
                throw AtsServiceException.notFound("DeviceAction not found: " + id);
              }
              DeviceAction toStore = input.toBuilder().setId(id).build();
              // Preserve config set ownership when updating an imported device action.
              String configSetUrl =
                  store.getEntityConfigSet(AtsSettingsStore.KIND_DEVICE_ACTION, id).orElse(null);
              store.putDeviceAction(toStore, configSetUrl);
              return toStore;
            }));
  }

  @Override
  public void deleteDeviceAction(
      DeleteDeviceActionRequest request,
      StreamObserver<DeleteDeviceActionResponse> responseObserver) {
    AtsGrpcInvoker.invoke(
        AtsSettingsServiceGrpc.getDeleteDeviceActionMethod(),
        responseObserver,
        () ->
            executeMutation(() -> {
              String id = requireTrimmedNonBlank(request.getDeviceActionId(), "device_action_id");
              if (!store.deleteDeviceAction(id)) {
                throw AtsServiceException.notFound("DeviceAction not found: " + id);
              }
              return DeleteDeviceActionResponse.getDefaultInstance();
            }));
  }

  // ---- Node config ----

  @Override
  public void getNodeConfig(
      GetNodeConfigRequest request, StreamObserver<NodeConfig> responseObserver) {
    AtsGrpcInvoker.invoke(
        AtsSettingsServiceGrpc.getGetNodeConfigMethod(),
        responseObserver,
        () -> store.getNodeConfig().orElse(NodeConfig.getDefaultInstance()));
  }

  @Override
  public void updateNodeConfig(
      UpdateNodeConfigRequest request, StreamObserver<NodeConfig> responseObserver) {
    AtsGrpcInvoker.invoke(
        AtsSettingsServiceGrpc.getUpdateNodeConfigMethod(),
        responseObserver,
        () ->
            executeMutation(() -> {
              if (!request.hasNodeConfig()) {
                throw AtsServiceException.invalidArgument("node_config is required");
              }
              NodeConfig config = request.getNodeConfig();
              validateNodeConfig(config);
              store.putNodeConfig(config);
              return config;
            }));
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

  /** Validates a {@link TestDefinition} before persisting it. */
  private static void validateTest(TestDefinition test) {
    requireTrimmedNonBlank(test.getName(), "test.name");
    requireNonBlank(test.getCommand(), "test.command");
    if (test.getVisibilityType() == VisibilityType.UNRECOGNIZED) {
      throw AtsServiceException.invalidArgument("test.visibility_type is unrecognized");
    }
    if (test.hasDefaultTestRunParameters()) {
      TestRunParameters params = test.getDefaultTestRunParameters();
      if (params.getMaxRetryOnTestFailures() < 0) {
        throw AtsServiceException.invalidArgument(
            "test.default_test_run_parameters.max_retry_on_test_failures must be non-negative");
      }
      if (params.hasInvocationTimeout()) {
        validateNonNegativeDuration(
            params.getInvocationTimeout(), "test.default_test_run_parameters.invocation_timeout");
      }
      if (params.hasOutputIdleTimeout()) {
        validateNonNegativeDuration(
            params.getOutputIdleTimeout(), "test.default_test_run_parameters.output_idle_timeout");
      }
      if (params.hasQueueTimeout()) {
        validateNonNegativeDuration(
            params.getQueueTimeout(), "test.default_test_run_parameters.queue_timeout");
      }
    }
    validateTestResourceDefs(test.getTestResourceDefsList());
  }

  /** Validates a {@link DeviceAction} before persisting it. */
  private static void validateDeviceAction(DeviceAction action) {
    requireTrimmedNonBlank(action.getName(), "device_action.name");
    for (TradefedConfigObject preparer : action.getTradefedTargetPreparersList()) {
      requireTrimmedNonBlank(preparer.getClassName(), "tradefed_target_preparer.class_name");
      preparer
          .getOptionValuesMap()
          .keySet()
          .forEach(
              key -> requireTrimmedNonBlank(key, "tradefed_target_preparer.option_values key"));
    }
    action
        .getTradefedOptionsMap()
        .keySet()
        .forEach(key -> requireTrimmedNonBlank(key, "device_action.tradefed_options key"));
    validateTestResourceDefs(action.getTestResourceDefsList());
    String deviceSpec = action.getDeviceSpec();
    if (!deviceSpec.isEmpty()) {
      if (deviceSpec.isBlank()) {
        throw AtsServiceException.invalidArgument("device_action.device_spec must not be blank");
      }
      if (deviceSpec.length() > MAX_REGEX_PATTERN_LENGTH) {
        throw AtsServiceException.invalidArgument(
            "device_action.device_spec exceeds max length " + MAX_REGEX_PATTERN_LENGTH);
      }
      try {
        Pattern unusedCompiled = Pattern.compile(deviceSpec);
      } catch (PatternSyntaxException e) {
        throw AtsServiceException.invalidArgument(
            "device_action.device_spec is not a valid regex: " + e.getMessage());
      }
    }
  }

  /** Validates a {@link NodeConfig} before persisting it. */
  private static void validateNodeConfig(NodeConfig config) {
    config
        .getEnvVarsMap()
        .keySet()
        .forEach(key -> requireTrimmedNonBlank(key, "node_config.env_vars key"));
    config
        .getTestResourceDefaultDownloadUrlsMap()
        .keySet()
        .forEach(key ->
            requireTrimmedNonBlank(key, "node_config.test_resource_default_download_urls key"));
  }

  /** Validates uniqueness, enum values, and safe relative decompress paths for resource defs. */
  private static void validateTestResourceDefs(List<TestResourceDef> resourceDefs) {
    Set<String> resourceNames = new HashSet<>();
    for (TestResourceDef def : resourceDefs) {
      String resourceName = requireTrimmedNonBlank(def.getName(), "test_resource_def.name");
      if (!resourceNames.add(resourceName)) {
        throw AtsServiceException.invalidArgument(
            "Duplicate test_resource_def.name: " + resourceName);
      }
      if (def.getTestResourceType() == TestResourceType.UNRECOGNIZED) {
        throw AtsServiceException.invalidArgument(
            "Test resource '" + resourceName + "' has unrecognized test_resource_type");
      }
      if (!def.getDecompressDir().isEmpty()) {
        validateRelativeDecompressDir(def.getDecompressDir(), resourceName);
      }
    }
  }

  private static void validateNonNegativeDuration(Duration duration, String fieldName) {
    if (!Durations.isValid(duration) || Durations.compare(duration, Durations.ZERO) < 0) {
      throw AtsServiceException.invalidArgument(fieldName + " must be valid and non-negative");
    }
  }

  /** Ensures {@code decompressDir} is a relative path without {@code ..} traversal segments. */
  private static void validateRelativeDecompressDir(String decompressDir, String resourceName) {
    requireTrimmedNonBlank(decompressDir, "test_resource_def.decompress_dir");
    Path path;
    try {
      path = Path.of(decompressDir);
    } catch (InvalidPathException e) {
      throw AtsServiceException.invalidArgument(
          "Test resource '" + resourceName + "' has invalid decompress_dir: " + e.getMessage());
    }
    if (path.isAbsolute()) {
      throw AtsServiceException.invalidArgument(
          "Test resource '" + resourceName + "' decompress_dir must be a relative path");
    }
    for (Path segment : path) {
      if (segment.toString().equals("..")) {
        throw AtsServiceException.invalidArgument(
            "Test resource '" + resourceName + "' decompress_dir must not contain '..' segments");
      }
    }
  }

  /** Resolves an optional caller-supplied entity ID or generates a random UUID when omitted. */
  private static String resolveNewEntityId(String rawId, String fieldName) {
    if (isNullOrEmpty(rawId)) {
      return UUID.randomUUID().toString();
    }
    String id = requireTrimmedNonBlank(rawId, fieldName);
    if (id.length() > AtsSettingsStore.MAX_ENTITY_ID_LENGTH) {
      throw AtsServiceException.invalidArgument(
          fieldName + " exceeds max length " + AtsSettingsStore.MAX_ENTITY_ID_LENGTH);
    }
    if (id.indexOf('\0') >= 0) {
      throw AtsServiceException.invalidArgument(fieldName + " must not contain NUL characters");
    }
    if (id.contains(CONFIG_SET_NAMESPACE_SEPARATOR)) {
      throw AtsServiceException.invalidArgument(
          fieldName
              + " must not contain reserved config set separator '"
              + CONFIG_SET_NAMESPACE_SEPARATOR
              + "'");
    }
    return id;
  }

  @CanIgnoreReturnValue
  private <T> T executeMutation(Supplier<T> work) {
    synchronized (mutationLock) {
      return work.get();
    }
  }
}
