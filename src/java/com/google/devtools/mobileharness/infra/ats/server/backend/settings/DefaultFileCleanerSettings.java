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

import static com.google.devtools.mobileharness.shared.util.time.TimeUtils.toProtoDuration;

import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerConfig;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerCriterion;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerCriterion.LastAccessTimeCriterion;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerCriterion.LastModifiedTimeCriterion;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerOperation;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerOperation.ArchiveOperation;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerOperation.DeleteOperation;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerPolicy;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerPolicy.Target;
import com.google.devtools.mobileharness.infra.ats.server.backend.proto.FileCleanerSettings;
import java.time.Duration;

/** Provides default strongly typed {@link FileCleanerSettings} when none are persisted yet. */
public final class DefaultFileCleanerSettings {

  private static final String DEFAULT_TEST_RUNS_DIR = "/data/app_default_bucket/test_runs";
  private static final String DEFAULT_TMP_DIR = "/data/tmp";

  private static final FileCleanerSettings DEFAULT_SETTINGS = buildDefaults();

  private DefaultFileCleanerSettings() {}

  /** Returns the immutable default file cleaner settings. */
  public static FileCleanerSettings getDefault() {
    return DEFAULT_SETTINGS;
  }

  private static FileCleanerSettings buildDefaults() {
    FileCleanerPolicy archiveResultsPolicy =
        FileCleanerPolicy.newBuilder()
            .setName("Archive directories not modified")
            .setTarget(Target.DIRECTORY)
            .setOperation(
                FileCleanerOperation.newBuilder()
                    .setArchiveOperation(ArchiveOperation.newBuilder().setRemoveFile(true)))
            .addCriteria(
                FileCleanerCriterion.newBuilder()
                    .setLastModifiedTime(
                        LastModifiedTimeCriterion.newBuilder()
                            .setTtl(toProtoDuration(Duration.ofDays(7)))))
            .build();

    FileCleanerPolicy deleteWorkDirsPolicy =
        FileCleanerPolicy.newBuilder()
            .setName("Delete directories not modified and accessed")
            .setTarget(Target.DIRECTORY)
            .setOperation(
                FileCleanerOperation.newBuilder()
                    .setDeleteOperation(DeleteOperation.getDefaultInstance()))
            .addCriteria(
                FileCleanerCriterion.newBuilder()
                    .setLastModifiedTime(
                        LastModifiedTimeCriterion.newBuilder()
                            .setTtl(toProtoDuration(Duration.ofDays(7)))))
            .addCriteria(
                FileCleanerCriterion.newBuilder()
                    .setLastAccessTime(
                        LastAccessTimeCriterion.newBuilder()
                            .setTtl(toProtoDuration(Duration.ofDays(7)))))
            .build();

    // Test run output directories are archived rather than deleted so historical reports remain
    // available after 7 days; only temporary work directories are bound to the delete policy.
    FileCleanerConfig testResultsConfig =
        FileCleanerConfig.newBuilder()
            .setName("Clean up test results")
            .setDescription("Clean up test results")
            .addDirectories(DEFAULT_TEST_RUNS_DIR)
            .addPolicyNames(archiveResultsPolicy.getName())
            .build();

    FileCleanerConfig testWorkFilesConfig =
        FileCleanerConfig.newBuilder()
            .setName("Clean up test work files")
            .setDescription("Clean up test work files")
            .addDirectories(DEFAULT_TMP_DIR)
            .addPolicyNames(deleteWorkDirsPolicy.getName())
            .build();

    return FileCleanerSettings.newBuilder()
        .addPolicies(archiveResultsPolicy)
        .addPolicies(deleteWorkDirsPolicy)
        .addConfigs(testResultsConfig)
        .addConfigs(testWorkFilesConfig)
        .build();
  }
}
