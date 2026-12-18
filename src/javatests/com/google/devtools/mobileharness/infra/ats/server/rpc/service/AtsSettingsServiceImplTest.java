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

import static com.google.common.truth.Truth.assertThat;
import static com.google.devtools.mobileharness.shared.util.time.TimeUtils.toProtoDuration;
import static org.junit.Assert.assertThrows;

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.infra.ats.server.controller.settings.DefaultFileCleanerSettings;
import com.google.devtools.mobileharness.infra.ats.server.proto.AtsSettingsServiceGrpc;
import com.google.devtools.mobileharness.infra.ats.server.proto.CreateTestRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.DeleteTestRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.DeleteTestResponse;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerConfig;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerCriterion;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerCriterion.LastAccessTimeCriterion;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerCriterion.LastModifiedTimeCriterion;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerCriterion.NameMatchCriterion;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerCriterion.SystemAvailableSpaceCriterion;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerOperation;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerOperation.ArchiveOperation;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerOperation.DeleteOperation;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerPolicy;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerPolicy.Target;
import com.google.devtools.mobileharness.infra.ats.server.proto.FileCleanerSettings;
import com.google.devtools.mobileharness.infra.ats.server.proto.GetFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.GetTestRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.ListTestsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.ListTestsResponse;
import com.google.devtools.mobileharness.infra.ats.server.proto.ResetFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestDefinition;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestResourceDef;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestResourceParameters;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestResourceType;
import com.google.devtools.mobileharness.infra.ats.server.proto.TestRunParameters;
import com.google.devtools.mobileharness.infra.ats.server.proto.UpdateFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.UpdateTestRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.VisibilityType;
import com.google.devtools.mobileharness.infra.ats.server.storage.AtsSettingsStore;
import com.google.devtools.mobileharness.infra.ats.server.storage.InMemoryAtsSettingsStore;
import com.google.devtools.mobileharness.shared.util.flags.core.SetFlags;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status.Code;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class AtsSettingsServiceImplTest {

  @Rule public final SetFlags flags = new SetFlags();

  private InMemoryAtsSettingsStore store;
  private Server server;
  private ManagedChannel channel;
  private AtsSettingsServiceGrpc.AtsSettingsServiceBlockingStub settingsStub;

  @Before
  public void setUp() throws Exception {
    store = new InMemoryAtsSettingsStore();
    String serverName = InProcessServerBuilder.generateName();
    server =
        InProcessServerBuilder.forName(serverName)
            .directExecutor()
            .addService(new AtsSettingsServiceImpl(store))
            .build()
            .start();
    channel = InProcessChannelBuilder.forName(serverName).directExecutor().build();
    settingsStub = AtsSettingsServiceGrpc.newBlockingStub(channel);
  }

  @After
  public void tearDown() {
    if (channel != null) {
      channel.shutdownNow();
    }
    if (server != null) {
      server.shutdownNow();
    }
  }

  @Test
  public void fileCleanerSettings_getUpdateAndResetRoundTrip() {
    FileCleanerSettings defaults =
        settingsStub.getFileCleanerSettings(GetFileCleanerSettingsRequest.getDefaultInstance());
    assertThat(defaults).isEqualTo(DefaultFileCleanerSettings.getDefault());

    FileCleanerSettings custom =
        FileCleanerSettings.newBuilder()
            .addPolicies(validDeletePolicy("CleanTmp"))
            .addPolicies(
                FileCleanerPolicy.newBuilder()
                    .setName("ArchiveLogs")
                    .setTarget(Target.DIRECTORY)
                    .setOperation(
                        FileCleanerOperation.newBuilder()
                            .setArchiveOperation(
                                ArchiveOperation.newBuilder().setKeepOriginal(true)))
                    .addCriteria(
                        FileCleanerCriterion.newBuilder()
                            .setLastAccessTime(
                                LastAccessTimeCriterion.newBuilder()
                                    .setTtl(toProtoDuration(Duration.ofDays(3)))))
                    .addCriteria(
                        FileCleanerCriterion.newBuilder()
                            .setNameMatch(NameMatchCriterion.newBuilder().setPattern("foo\\ ")))
                    .addCriteria(
                        FileCleanerCriterion.newBuilder()
                            .setSystemAvailableSpace(
                                SystemAvailableSpaceCriterion.newBuilder()
                                    .setThresholdBytes(1024L))))
            .addConfigs(
                FileCleanerConfig.newBuilder()
                    .setName("TmpCfg")
                    .addDirectories("/data/tmp")
                    .addPolicyNames("CleanTmp")
                    .addPolicyNames("ArchiveLogs"))
            .build();
    assertThat(
            settingsStub.updateFileCleanerSettings(
                UpdateFileCleanerSettingsRequest.newBuilder().setSettings(custom).build()))
        .isEqualTo(custom);
    assertThat(
            settingsStub.getFileCleanerSettings(GetFileCleanerSettingsRequest.getDefaultInstance()))
        .isEqualTo(custom);

    FileCleanerSettings reset =
        settingsStub.resetFileCleanerSettings(ResetFileCleanerSettingsRequest.getDefaultInstance());
    assertThat(reset).isEqualTo(DefaultFileCleanerSettings.getDefault());
    assertThat(store.getFileCleanerSettings()).isEmpty();
  }

  @Test
  public void updateFileCleanerSettings_rejectsMissingSettingsAndAllowsExplicitEmpty() {
    StatusRuntimeException missing =
        assertThrows(
            StatusRuntimeException.class,
            () ->
                settingsStub.updateFileCleanerSettings(
                    UpdateFileCleanerSettingsRequest.getDefaultInstance()));
    assertThat(missing.getStatus().getCode()).isEqualTo(Code.INVALID_ARGUMENT);
    assertThat(store.getFileCleanerSettings()).isEmpty();

    FileCleanerSettings empty = FileCleanerSettings.getDefaultInstance();
    assertThat(
            settingsStub.updateFileCleanerSettings(
                UpdateFileCleanerSettingsRequest.newBuilder().setSettings(empty).build()))
        .isEqualTo(empty);
    assertThat(store.getFileCleanerSettings()).hasValue(empty);
    assertThat(
            settingsStub.getFileCleanerSettings(GetFileCleanerSettingsRequest.getDefaultInstance()))
        .isEqualTo(empty);
  }

  @Test
  public void updateFileCleanerSettings_rejectsInvalidPoliciesAndConfigs() {
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(validDeletePolicy("P1"))
            .addPolicies(validDeletePolicy("P1"))
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder().addPolicies(validDeletePolicy("  ")).build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder().addPolicies(validDeletePolicy(" P1 ")).build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(validDeletePolicy("NoTarget").toBuilder().clearTarget())
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(validDeletePolicy("UnknownTarget").toBuilder().setTargetValue(99))
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(validDeletePolicy("NoOp").toBuilder().clearOperation())
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(validDeletePolicy("NoCriteria").toBuilder().clearCriteria())
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(
                validDeletePolicy("ZeroModTtl").toBuilder()
                    .clearCriteria()
                    .addCriteria(
                        FileCleanerCriterion.newBuilder()
                            .setLastModifiedTime(
                                LastModifiedTimeCriterion.newBuilder()
                                    .setTtl(toProtoDuration(Duration.ZERO)))))
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(
                validDeletePolicy("NegAccessTtl").toBuilder()
                    .clearCriteria()
                    .addCriteria(
                        FileCleanerCriterion.newBuilder()
                            .setLastAccessTime(
                                LastAccessTimeCriterion.newBuilder()
                                    .setTtl(toProtoDuration(Duration.ofSeconds(-1))))))
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(
                validDeletePolicy("OutOfRangeModTtl").toBuilder()
                    .clearCriteria()
                    .addCriteria(
                        FileCleanerCriterion.newBuilder()
                            .setLastModifiedTime(
                                LastModifiedTimeCriterion.newBuilder()
                                    .setTtl(
                                        com.google.protobuf.Duration.newBuilder()
                                            .setSeconds(315_576_000_001L)))))
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(
                validDeletePolicy("NonCanonicalAccessTtl").toBuilder()
                    .clearCriteria()
                    .addCriteria(
                        FileCleanerCriterion.newBuilder()
                            .setLastAccessTime(
                                LastAccessTimeCriterion.newBuilder()
                                    .setTtl(
                                        com.google.protobuf.Duration.newBuilder()
                                            .setSeconds(1L)
                                            .setNanos(-500_000_000)))))
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(
                validDeletePolicy("BadRegex").toBuilder()
                    .clearCriteria()
                    .addCriteria(
                        FileCleanerCriterion.newBuilder()
                            .setNameMatch(NameMatchCriterion.newBuilder().setPattern("[unclosed"))))
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(
                validDeletePolicy("TooLongRegex").toBuilder()
                    .clearCriteria()
                    .addCriteria(
                        FileCleanerCriterion.newBuilder()
                            .setNameMatch(
                                NameMatchCriterion.newBuilder().setPattern("a".repeat(1025)))))
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(
                validDeletePolicy("ZeroSpace").toBuilder()
                    .clearCriteria()
                    .addCriteria(
                        FileCleanerCriterion.newBuilder()
                            .setSystemAvailableSpace(
                                SystemAvailableSpaceCriterion.newBuilder().setThresholdBytes(0L))))
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(
                validDeletePolicy("EmptyCrit").toBuilder()
                    .clearCriteria()
                    .addCriteria(FileCleanerCriterion.getDefaultInstance()))
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(validDeletePolicy("P1"))
            .addConfigs(
                FileCleanerConfig.newBuilder()
                    .setName(" Cfg ")
                    .addDirectories("/data/tmp")
                    .addPolicyNames("P1"))
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(validDeletePolicy("P1"))
            .addConfigs(
                FileCleanerConfig.newBuilder()
                    .setName("DupCfg")
                    .addDirectories("/data/tmp")
                    .addPolicyNames("P1"))
            .addConfigs(
                FileCleanerConfig.newBuilder()
                    .setName("DupCfg")
                    .addDirectories("/data/tmp")
                    .addPolicyNames("P1"))
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(validDeletePolicy("P1"))
            .addConfigs(FileCleanerConfig.newBuilder().setName("NoDirs").addPolicyNames("P1"))
            .build());
    for (String badDir :
        ImmutableList.of(
            "", "  ", " /data/tmp ", "/data/tmp\0bad", "data/tmp", "/data/../etc", "/", "/.")) {
      assertInvalidArgument(
          FileCleanerSettings.newBuilder()
              .addPolicies(validDeletePolicy("P1"))
              .addConfigs(
                  FileCleanerConfig.newBuilder()
                      .setName("BadDir")
                      .addDirectories(badDir)
                      .addPolicyNames("P1"))
              .build());
    }
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(validDeletePolicy("P1"))
            .addConfigs(
                FileCleanerConfig.newBuilder()
                    .setName("DupDir")
                    .addDirectories("/data/tmp")
                    .addDirectories("/data/tmp/")
                    .addPolicyNames("P1"))
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addPolicies(validDeletePolicy("P1"))
            .addConfigs(
                FileCleanerConfig.newBuilder()
                    .setName("DupPolicyRef")
                    .addDirectories("/data/tmp")
                    .addPolicyNames("P1")
                    .addPolicyNames("P1"))
            .build());
    assertInvalidArgument(
        FileCleanerSettings.newBuilder()
            .addConfigs(
                FileCleanerConfig.newBuilder()
                    .setName("MissingRef")
                    .addDirectories("/data/tmp")
                    .addPolicyNames("MissingPolicy"))
            .build());
  }

  @Test
  public void defaultFileCleanerSettings_doesNotAttachDeletePolicyToTestRuns() {
    FileCleanerSettings defaults = DefaultFileCleanerSettings.getDefault();
    AtsSettingsServiceImpl.validateFileCleanerSettings(defaults);

    Map<String, FileCleanerPolicy> policiesByName = new LinkedHashMap<>();
    defaults.getPoliciesList().forEach(p -> policiesByName.put(p.getName(), p));

    boolean foundTestRunsConfig = false;
    boolean foundTmpDeleteConfig = false;
    for (FileCleanerConfig cfg : defaults.getConfigsList()) {
      if (cfg.getDirectoriesList().stream().anyMatch(d -> d.contains("test_runs"))) {
        foundTestRunsConfig = true;
        assertThat(cfg.getPolicyNamesList()).isNotEmpty();
        for (String policyName : cfg.getPolicyNamesList()) {
          FileCleanerPolicy policy = policiesByName.get(policyName);
          assertThat(policy).isNotNull();
          assertThat(policy.getOperation().getOperationCase())
              .isEqualTo(FileCleanerOperation.OperationCase.ARCHIVE_OPERATION);
          assertThat(policy.getOperation().getArchiveOperation().getKeepOriginal()).isFalse();
        }
      }
      if (cfg.getDirectoriesList().contains("/data/tmp")) {
        foundTmpDeleteConfig =
            cfg.getPolicyNamesList().stream()
                .map(policiesByName::get)
                .anyMatch(p ->
                    p != null
                        && p.getOperation().getOperationCase()
                            == FileCleanerOperation.OperationCase.DELETE_OPERATION);
      }
    }
    assertThat(foundTestRunsConfig).isTrue();
    assertThat(foundTmpDeleteConfig).isTrue();
  }

  @Test
  public void defaultFileCleanerSettings_derivesDirectoriesFromAtsStoragePathFlag() {
    flags.set("ats_storage_path", "/custom/storage/");

    FileCleanerSettings defaults =
        settingsStub.getFileCleanerSettings(GetFileCleanerSettingsRequest.getDefaultInstance());
    AtsSettingsServiceImpl.validateFileCleanerSettings(defaults);

    ImmutableList<String> directories =
        defaults.getConfigsList().stream()
            .flatMap(config -> config.getDirectoriesList().stream())
            .collect(ImmutableList.toImmutableList());
    assertThat(directories)
        .containsExactly("/custom/storage/app_default_bucket/test_runs", "/custom/storage/tmp");
  }

  @Test
  public void testDefinitions_crudVisibilityAndPasswordRoundTrip() {
    TestDefinition cts =
        TestDefinition.newBuilder()
            .setId("android.cts")
            .setName("CTS")
            .setDescription("Compatibility Test Suite")
            .setCommand("cts-suite")
            .putEnvVars("TF_PATH", "/opt/cts")
            .putJavaProperties("CTS_ROOT", "/opt/cts")
            .putBuildAttributes("suite", "cts")
            .setDefaultTestRunParameters(
                TestRunParameters.newBuilder()
                    .setMaxRetryOnTestFailures(2)
                    .setInvocationTimeout(toProtoDuration(Duration.ofHours(6)))
                    .setOutputIdleTimeout(toProtoDuration(Duration.ofMinutes(15)))
                    .setQueueTimeout(toProtoDuration(Duration.ZERO)))
            .addTestResourceDefs(
                TestResourceDef.newBuilder()
                    .setName("android-cts.zip")
                    .setTestResourceType(TestResourceType.TEST_PACKAGE)
                    .setDecompress(true)
                    .setDecompressDir("cts/tools")
                    .setParams(
                        TestResourceParameters.newBuilder().addDecompressFiles("tools/cts.jar"))
                    .setPassword("secret-pass"))
            .addTestResourceDefs(
                TestResourceDef.newBuilder()
                    .setName("public-img.zip")
                    .setTestResourceType(TestResourceType.DEVICE_IMAGE))
            .build();

    TestDefinition created =
        settingsStub.createTest(CreateTestRequest.newBuilder().setTest(cts).build());
    assertThat(created).isEqualTo(cts);
    assertThat(created.getTestResourceDefs(0).getPassword()).isEqualTo("secret-pass");
    assertThat(created.getTestResourceDefs(1).getPassword()).isEmpty();
    assertThat(store.getTest("android.cts").orElseThrow().getTestResourceDefs(0).getPassword())
        .isEqualTo("secret-pass");

    // Auto-generate UUID when id is omitted.
    TestDefinition autoId =
        settingsStub.createTest(
            CreateTestRequest.newBuilder()
                .setTest(
                    TestDefinition.newBuilder()
                        .setName("Noop")
                        .setCommand("util/timewaster")
                        .setVisibilityType(VisibilityType.PUBLIC))
                .build());
    assertThat(autoId.getId()).isNotEmpty();

    // Hidden test is excluded by default and included when requested.
    TestDefinition hidden =
        settingsStub.createTest(
            CreateTestRequest.newBuilder()
                .setTest(
                    TestDefinition.newBuilder()
                        .setId("hidden-test")
                        .setName("Hidden")
                        .setCommand("noop")
                        .setVisibilityType(VisibilityType.HIDDEN))
                .build());
    assertThat(hidden.getVisibilityType()).isEqualTo(VisibilityType.HIDDEN);

    ListTestsResponse publicOnly = settingsStub.listTests(ListTestsRequest.getDefaultInstance());
    assertThat(publicOnly.getTestsList()).containsExactly(created, autoId);
    assertThat(
            settingsStub
                .listTests(ListTestsRequest.newBuilder().setIncludeHidden(true).build())
                .getTestsList())
        .containsExactly(created, autoId, hidden);

    TestDefinition fetched =
        settingsStub.getTest(GetTestRequest.newBuilder().setTestId("android.cts").build());
    assertThat(fetched).isEqualTo(created);

    // Seed config_set ownership and verify update preserves config_set and round-trips password.
    store.putTest(store.getTest("android.cts").orElseThrow(), "gs://bucket/cts.yaml");
    TestDefinition updated =
        settingsStub.updateTest(
            UpdateTestRequest.newBuilder()
                .setTestId("android.cts")
                .setTest(created.toBuilder().clearId().setName("CTS Updated"))
                .build());
    assertThat(updated.getId()).isEqualTo("android.cts");
    assertThat(updated.getName()).isEqualTo("CTS Updated");
    assertThat(updated.getTestResourceDefs(0).getPassword()).isEqualTo("secret-pass");
    assertThat(store.getEntityConfigSet(AtsSettingsStore.KIND_TEST, "android.cts"))
        .hasValue("gs://bucket/cts.yaml");

    // Supplying a new password replaces it, and clearing it removes the stored password.
    TestDefinition updatedWithNewPassword =
        settingsStub.updateTest(
            UpdateTestRequest.newBuilder()
                .setTestId("android.cts")
                .setTest(
                    updated.toBuilder()
                        .setTestResourceDefs(
                            0,
                            updated.getTestResourceDefs(0).toBuilder().setPassword("rotated-pass")))
                .build());
    assertThat(updatedWithNewPassword.getTestResourceDefs(0).getPassword())
        .isEqualTo("rotated-pass");

    TestDefinition clearedPassword =
        settingsStub.updateTest(
            UpdateTestRequest.newBuilder()
                .setTestId("android.cts")
                .setTest(
                    updatedWithNewPassword.toBuilder()
                        .setTestResourceDefs(
                            0,
                            updatedWithNewPassword.getTestResourceDefs(0).toBuilder()
                                .clearPassword()))
                .build());
    assertThat(clearedPassword.getTestResourceDefs(0).getPassword()).isEmpty();
    assertThat(store.getTest("android.cts").orElseThrow().getTestResourceDefs(0).getPassword())
        .isEmpty();

    DeleteTestRequest deleteCtsRequest =
        DeleteTestRequest.newBuilder().setTestId("android.cts").build();
    assertThat(settingsStub.deleteTest(deleteCtsRequest))
        .isEqualTo(DeleteTestResponse.getDefaultInstance());
    GetTestRequest getCtsRequest = GetTestRequest.newBuilder().setTestId("android.cts").build();
    StatusRuntimeException notFoundAfterDelete =
        assertThrows(StatusRuntimeException.class, () -> settingsStub.getTest(getCtsRequest));
    assertThat(notFoundAfterDelete.getStatus().getCode()).isEqualTo(Code.NOT_FOUND);
    StatusRuntimeException deleteAgain =
        assertThrows(StatusRuntimeException.class, () -> settingsStub.deleteTest(deleteCtsRequest));
    assertThat(deleteAgain.getStatus().getCode()).isEqualTo(Code.NOT_FOUND);
  }

  @Test
  public void testDefinitions_rejectsInvalidInputsAndConflicts() {
    TestDefinition valid = validTest("cts-1");
    CreateTestRequest createValidRequest = CreateTestRequest.newBuilder().setTest(valid).build();
    assertThat(settingsStub.createTest(createValidRequest)).isEqualTo(valid);

    StatusRuntimeException duplicate =
        assertThrows(
            StatusRuntimeException.class, () -> settingsStub.createTest(createValidRequest));
    assertThat(duplicate.getStatus().getCode()).isEqualTo(Code.ALREADY_EXISTS);

    for (String badId :
        ImmutableList.of(
            "   ",
            " cts ",
            "cfg::cts",
            "bad\0id",
            "a".repeat(AtsSettingsStore.MAX_ENTITY_ID_LENGTH + 1))) {
      assertCreateTestInvalidArgument(validTest(badId));
    }

    assertCreateTestInvalidArgument(validTest("bad-name").toBuilder().setName("  ").build());
    assertCreateTestInvalidArgument(validTest("padded-name").toBuilder().setName(" CTS ").build());
    assertCreateTestInvalidArgument(validTest("bad-cmd").toBuilder().setCommand("  ").build());
    assertCreateTestInvalidArgument(
        validTest("bad-vis").toBuilder().setVisibilityTypeValue(99).build());
    assertCreateTestInvalidArgument(
        validTest("neg-retry").toBuilder()
            .setDefaultTestRunParameters(
                TestRunParameters.newBuilder().setMaxRetryOnTestFailures(-1))
            .build());
    assertCreateTestInvalidArgument(
        validTest("neg-inv-timeout").toBuilder()
            .setDefaultTestRunParameters(
                TestRunParameters.newBuilder()
                    .setInvocationTimeout(toProtoDuration(Duration.ofSeconds(-1))))
            .build());
    assertCreateTestInvalidArgument(
        validTest("bad-idle-timeout").toBuilder()
            .setDefaultTestRunParameters(
                TestRunParameters.newBuilder()
                    .setOutputIdleTimeout(
                        com.google.protobuf.Duration.newBuilder().setSeconds(315_576_000_001L)))
            .build());
    assertCreateTestInvalidArgument(
        validTest("neg-queue-timeout").toBuilder()
            .setDefaultTestRunParameters(
                TestRunParameters.newBuilder()
                    .setQueueTimeout(toProtoDuration(Duration.ofSeconds(-5))))
            .build());
    assertCreateTestInvalidArgument(
        validTest("blank-res").toBuilder()
            .addTestResourceDefs(TestResourceDef.newBuilder().setName(" "))
            .build());
    assertCreateTestInvalidArgument(
        validTest("padded-res").toBuilder()
            .addTestResourceDefs(TestResourceDef.newBuilder().setName(" zip "))
            .build());
    assertCreateTestInvalidArgument(
        validTest("dup-res").toBuilder()
            .addTestResourceDefs(TestResourceDef.newBuilder().setName("zip"))
            .addTestResourceDefs(TestResourceDef.newBuilder().setName("zip"))
            .build());
    assertCreateTestInvalidArgument(
        validTest("bad-res-type").toBuilder()
            .addTestResourceDefs(
                TestResourceDef.newBuilder().setName("zip").setTestResourceTypeValue(99))
            .build());
    for (String badDecompressDir :
        ImmutableList.of(" ", " dir ", "/abs/path", "../escape", "sub/../escape", "bad\0dir")) {
      assertCreateTestInvalidArgument(
          validTest("bad-decompress").toBuilder()
              .addTestResourceDefs(
                  TestResourceDef.newBuilder().setName("zip").setDecompressDir(badDecompressDir))
              .build());
    }

    UpdateTestRequest mismatchedUpdateRequest =
        UpdateTestRequest.newBuilder().setTestId("cts-1").setTest(validTest("other-id")).build();
    StatusRuntimeException mismatchedUpdateId =
        assertThrows(
            StatusRuntimeException.class, () -> settingsStub.updateTest(mismatchedUpdateRequest));
    assertThat(mismatchedUpdateId.getStatus().getCode()).isEqualTo(Code.INVALID_ARGUMENT);

    UpdateTestRequest missingUpdateRequest =
        UpdateTestRequest.newBuilder().setTestId("missing").setTest(validTest("missing")).build();
    StatusRuntimeException missingUpdate =
        assertThrows(
            StatusRuntimeException.class, () -> settingsStub.updateTest(missingUpdateRequest));
    assertThat(missingUpdate.getStatus().getCode()).isEqualTo(Code.NOT_FOUND);

    for (String badPathId : ImmutableList.of("", "  ", " cts-1 ")) {
      GetTestRequest badGetRequest = GetTestRequest.newBuilder().setTestId(badPathId).build();
      StatusRuntimeException badGet =
          assertThrows(StatusRuntimeException.class, () -> settingsStub.getTest(badGetRequest));
      assertThat(badGet.getStatus().getCode()).isEqualTo(Code.INVALID_ARGUMENT);

      DeleteTestRequest badDeleteRequest =
          DeleteTestRequest.newBuilder().setTestId(badPathId).build();
      StatusRuntimeException badDelete =
          assertThrows(
              StatusRuntimeException.class, () -> settingsStub.deleteTest(badDeleteRequest));
      assertThat(badDelete.getStatus().getCode()).isEqualTo(Code.INVALID_ARGUMENT);
    }
  }

  private void assertCreateTestInvalidArgument(TestDefinition invalid) {
    CreateTestRequest request = CreateTestRequest.newBuilder().setTest(invalid).build();
    StatusRuntimeException ex =
        assertThrows(StatusRuntimeException.class, () -> settingsStub.createTest(request));
    assertThat(ex.getStatus().getCode()).isEqualTo(Code.INVALID_ARGUMENT);
  }

  private static TestDefinition validTest(String id) {
    return TestDefinition.newBuilder().setId(id).setName("CTS").setCommand("cts-suite").build();
  }

  private void assertInvalidArgument(FileCleanerSettings invalid) {
    UpdateFileCleanerSettingsRequest request =
        UpdateFileCleanerSettingsRequest.newBuilder().setSettings(invalid).build();
    StatusRuntimeException ex =
        assertThrows(
            StatusRuntimeException.class, () -> settingsStub.updateFileCleanerSettings(request));
    assertThat(ex.getStatus().getCode()).isEqualTo(Code.INVALID_ARGUMENT);
  }

  private static FileCleanerPolicy validDeletePolicy(String name) {
    return FileCleanerPolicy.newBuilder()
        .setName(name)
        .setTarget(Target.FILE)
        .setOperation(
            FileCleanerOperation.newBuilder()
                .setDeleteOperation(DeleteOperation.getDefaultInstance()))
        .addCriteria(
            FileCleanerCriterion.newBuilder()
                .setLastModifiedTime(
                    LastModifiedTimeCriterion.newBuilder()
                        .setTtl(toProtoDuration(Duration.ofHours(12)))))
        .build();
  }
}
