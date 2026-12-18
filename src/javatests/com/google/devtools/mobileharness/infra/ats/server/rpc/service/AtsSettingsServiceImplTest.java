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
import com.google.devtools.mobileharness.infra.ats.server.proto.ResetFileCleanerSettingsRequest;
import com.google.devtools.mobileharness.infra.ats.server.proto.UpdateFileCleanerSettingsRequest;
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
