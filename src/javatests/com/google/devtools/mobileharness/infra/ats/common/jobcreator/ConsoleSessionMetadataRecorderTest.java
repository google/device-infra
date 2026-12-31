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

package com.google.devtools.mobileharness.infra.ats.common.jobcreator;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.api.model.error.ExtErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.ats.common.SessionHandlerHelper;
import com.google.devtools.mobileharness.infra.ats.common.SessionRequestInfoUtil;
import com.google.devtools.mobileharness.infra.ats.common.proto.SessionRequestInfo;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalSessionMetadataUtil;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata.PlannedModule;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.suite.subplan.SubPlan;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Properties;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Timing;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class ConsoleSessionMetadataRecorderTest {

  private static final String XTS_ROOT_DIR_PATH = "/path/to/xts_root_dir";

  @Rule public final TemporaryFolder folder = new TemporaryFolder();

  @Test
  public void recordIfEnabled_noIncrementalStoreDir_doesNothing() throws Exception {
    Path xtsRootDir = folder.newFolder("unused_xts_root").toPath();
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("retry")
                .setRetrySessionResultDirName("2026.01.01_00.00.00")
                .setCommandLineArgs("retry --retry 0")
                .setXtsType("cts")
                .setXtsRootDir(xtsRootDir.toString()));

    ConsoleSessionMetadataRecorder.recordIfEnabled(
        sessionRequestInfo,
        ImmutableList.of(mockJobWithProperties()),
        ImmutableList.of(),
        Optional.empty());

    try (var entries = Files.list(xtsRootDir)) {
      assertThat(entries).isEmpty();
    }
  }

  @Test
  public void recordIfEnabled_firstRunStaticAndMctsAndMoblyWithSubplan_writesMetadataOnce()
      throws Exception {
    Path xtsRootDir = folder.newFolder("xts_root_metadata").toPath();
    Path subplansDir = xtsRootDir.resolve("android-cts/subplans");
    Files.createDirectories(subplansDir);
    Files.writeString(
        subplansDir.resolve("my_subplan_backup.xml"),
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <subPlan>
            <Entry include="arm64-v8a CtsFooTestCases"/>
            <Entry exclude="arm64-v8a CtsBarTestCases TestOne#skip"/>
            <Entry include="arm64-v8a CtsMoblyMod[instant]" isNonTf="true"/>
            <Entry exclude="CtsHostMoblyMod TestTwo#skip" isNonTf="true"/>
            <Entry strict_include="arm64-v8a CtsStrictTestCases TestThree#only"/>
        </subPlan>
        """);
    // Original subplan intentionally has different filters to verify backup name takes precedence.
    Files.writeString(
        subplansDir.resolve("my_subplan.xml"),
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <subPlan>
            <Entry include="arm64-v8a WrongModule"/>
        </subPlan>
        """);

    Path storeDir = folder.newFolder("session_result").toPath().resolve("incremental");
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts")
                .setCommandLineArgs("cts --subplan my_subplan --shard-count 2")
                .setXtsType("cts")
                .setXtsRootDir(xtsRootDir.toString())
                .setSubPlanName("my_subplan")
                .setSubPlanNameBackup("my_subplan_backup")
                .setIncrementalResultStoreDir(storeDir.toString()));

    JobInfo unnamedTfJob = mockJobWithProperties();
    JobInfo mctsTfJob =
        mockJobWithProperties(XtsConstants.XTS_JOB_NAME, XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    JobInfo abiParamMoblyJob =
        mockJobWithProperties(
            SessionHandlerHelper.XTS_MODULE_NAME_PROP,
            "CtsMoblyMod",
            SessionHandlerHelper.XTS_MODULE_ABI_PROP,
            "arm64-v8a",
            SessionHandlerHelper.XTS_MODULE_PARAMETER_PROP,
            "instant");
    JobInfo hostMoblyJob =
        mockJobWithProperties(SessionHandlerHelper.XTS_MODULE_NAME_PROP, "CtsHostMoblyMod");

    ConsoleSessionMetadataRecorder.recordIfEnabled(
        sessionRequestInfo,
        ImmutableList.of(unnamedTfJob, mctsTfJob),
        ImmutableList.of(abiParamMoblyJob, hostMoblyJob),
        Optional.empty());

    Path metadataPath = storeDir.resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME);
    IncrementalSessionMetadata expected =
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts --subplan my_subplan --shard-count 2")
            .setTestPlan("cts")
            .addExpectedTfJobNames(XtsConstants.STATIC_XTS_JOB_NAME)
            .addExpectedTfJobNames(XtsConstants.DYNAMIC_MCTS_JOB_NAME)
            .addPendingTfJobNames(XtsConstants.STATIC_XTS_JOB_NAME)
            .addPendingTfJobNames(XtsConstants.DYNAMIC_MCTS_JOB_NAME)
            .addExpectedNonTfModules(
                PlannedModule.newBuilder()
                    .setAbi("arm64-v8a")
                    .setName("CtsMoblyMod[instant]")
                    .build())
            .addExpectedNonTfModules(PlannedModule.newBuilder().setName("CtsHostMoblyMod").build())
            .setHasTfModule(true)
            .setHasNonTfModule(true)
            .addSubplanTfIncludeFilters("arm64-v8a CtsFooTestCases")
            .addSubplanTfExcludeFilters("arm64-v8a CtsBarTestCases TestOne#skip")
            .addSubplanNonTfIncludeFilters("arm64-v8a CtsMoblyMod[instant]")
            .addSubplanNonTfExcludeFilters("CtsHostMoblyMod TestTwo#skip")
            .addSubplanTfStrictIncludeFilters("arm64-v8a CtsStrictTestCases TestThree#only")
            .build();
    assertThat(IncrementalSessionMetadataUtil.readFromFile(metadataPath)).isEqualTo(expected);

    // Calling again does not overwrite existing metadata.
    SessionRequestInfo differentRequest =
        SessionRequestInfoUtil.buildAndValidate(
            sessionRequestInfo.toBuilder().setTestPlan("cts-on-gsi").setCommandLineArgs("other"));
    ConsoleSessionMetadataRecorder.recordIfEnabled(
        differentRequest,
        ImmutableList.of(mockJobWithProperties()),
        ImmutableList.of(),
        Optional.empty());
    assertThat(IncrementalSessionMetadataUtil.readFromFile(metadataPath)).isEqualTo(expected);
  }

  @Test
  public void recordIfEnabled_writeFailure_throwsMobileHarnessException() throws Exception {
    Path storeDir = folder.newFolder("write_fail_store").toPath();
    // Create a directory at session_metadata.pb so writing fails fast.
    Files.createDirectory(storeDir.resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME));
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts")
                .setCommandLineArgs("cts")
                .setXtsType("cts")
                .setXtsRootDir(XTS_ROOT_DIR_PATH)
                .setIncrementalResultStoreDir(storeDir.toString()));

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                ConsoleSessionMetadataRecorder.recordIfEnabled(
                    sessionRequestInfo,
                    ImmutableList.of(mockJobWithProperties()),
                    ImmutableList.of(),
                    Optional.empty()));
    assertThat(exception.getErrorId()).isEqualTo(ExtErrorId.TEST_RECORD_WRITE_PROTO_FILE_ERROR);
  }

  @Test
  public void recordIfEnabled_retryWithParentMetadata_inheritsLineageAndMergesModuleFlags()
      throws Exception {
    Path xtsRootDir = folder.newFolder("xts_root_retry").toPath();
    Path resultsDir = xtsRootDir.resolve("android-cts/results");
    Path parentResultDir = resultsDir.resolve("2026.01.01_00.00.00");
    IncrementalSessionMetadata parentMetadata =
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts --subplan foo")
            .setTestPlan("cts")
            .addExpectedTfJobNames(XtsConstants.STATIC_XTS_JOB_NAME)
            .addExpectedNonTfModules(PlannedModule.newBuilder().setName("CtsMoblyMod").build())
            .setHasTfModule(false)
            .setHasNonTfModule(true)
            .addSubplanTfIncludeFilters("arm64-v8a CtsFoo")
            .addSubplanTfExcludeFilters("arm64-v8a CtsFoo Test#a")
            .addSubplanNonTfIncludeFilters("CtsMoblyMod")
            .addSubplanNonTfExcludeFilters("CtsMoblyMod Test#b")
            .addSubplanTfStrictIncludeFilters("arm64-v8a CtsStrict")
            .build();
    IncrementalSessionMetadataUtil.writeIfAbsent(
        parentMetadata, IncrementalSessionMetadataUtil.sessionMetadataPath(parentResultDir));

    Path childStoreDir = resultsDir.resolve("2026.01.01_01.00.00/incremental");
    SessionRequestInfo retryRequest =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("retry")
                .setCommandLineArgs("retry --retry 0")
                .setRetrySessionResultDirName("2026.01.01_00.00.00")
                .setXtsType("cts")
                .setXtsRootDir(xtsRootDir.toString())
                .setIncrementalResultStoreDir(childStoreDir.toString()));

    // Child schedules only TF job while parent had has_non_tf_module=true -> both become true.
    ConsoleSessionMetadataRecorder.recordIfEnabled(
        retryRequest,
        ImmutableList.of(
            mockJobWithProperties(XtsConstants.XTS_JOB_NAME, XtsConstants.STATIC_XTS_JOB_NAME)),
        ImmutableList.of(),
        Optional.empty());

    IncrementalSessionMetadata actual =
        IncrementalSessionMetadataUtil.readFromFile(
            childStoreDir.resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME));
    assertThat(actual)
        .isEqualTo(
            IncrementalSessionMetadata.newBuilder()
                .setCommandLineArgs("cts --subplan foo")
                .setTestPlan("cts")
                .addExpectedTfJobNames(XtsConstants.STATIC_XTS_JOB_NAME)
                .setHasTfModule(true)
                .setHasNonTfModule(true)
                .addSubplanTfIncludeFilters("arm64-v8a CtsFoo")
                .addSubplanTfExcludeFilters("arm64-v8a CtsFoo Test#a")
                .addSubplanNonTfIncludeFilters("CtsMoblyMod")
                .addSubplanNonTfExcludeFilters("CtsMoblyMod Test#b")
                .addSubplanTfStrictIncludeFilters("arm64-v8a CtsStrict")
                .build());
  }

  @Test
  public void recordIfEnabled_retryWithMissingParentMetadata_throwsMobileHarnessException()
      throws Exception {
    Path xtsRootDir = folder.newFolder("xts_root_retry_missing_meta").toPath();
    Path resultsDir = xtsRootDir.resolve("android-cts/results");
    Files.createDirectories(resultsDir.resolve("2026.01.01_00.00.00"));

    Path childStoreDir = resultsDir.resolve("2026.01.01_01.00.00/incremental");
    SessionRequestInfo retryRequest =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("retry")
                .setCommandLineArgs("retry --retry 0")
                .setRetrySessionResultDirName("2026.01.01_00.00.00")
                .setXtsType("cts")
                .setXtsRootDir(xtsRootDir.toString())
                .setIncrementalResultStoreDir(childStoreDir.toString()));

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                ConsoleSessionMetadataRecorder.recordIfEnabled(
                    retryRequest,
                    ImmutableList.of(mockJobWithProperties()),
                    ImmutableList.of(),
                    Optional.empty()));
    assertThat(exception.getErrorId()).isEqualTo(ExtErrorId.TEST_RECORD_READ_PROTO_FILE_ERROR);
    assertThat(
            Files.exists(
                childStoreDir.resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME)))
        .isFalse();
  }

  @Test
  public void recordIfEnabled_retryWithCorruptParentMetadata_throwsMobileHarnessException()
      throws Exception {
    Path xtsRootDir = folder.newFolder("xts_root_retry_corrupt_meta").toPath();
    Path resultsDir = xtsRootDir.resolve("android-cts/results");
    Path parentMetadataPath =
        IncrementalSessionMetadataUtil.sessionMetadataPath(
            resultsDir.resolve("2026.01.01_00.00.00"));
    Files.createDirectories(parentMetadataPath.getParent());
    Files.write(parentMetadataPath, new byte[] {(byte) 0xFF, (byte) 0xFF, 0x01});

    Path childStoreDir = resultsDir.resolve("2026.01.01_01.00.00/incremental");
    SessionRequestInfo retryRequest =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("retry")
                .setCommandLineArgs("retry --retry 0")
                .setRetrySessionResultDirName("2026.01.01_00.00.00")
                .setXtsType("cts")
                .setXtsRootDir(xtsRootDir.toString())
                .setIncrementalResultStoreDir(childStoreDir.toString()));

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                ConsoleSessionMetadataRecorder.recordIfEnabled(
                    retryRequest,
                    ImmutableList.of(mockJobWithProperties()),
                    ImmutableList.of(),
                    Optional.empty()));
    assertThat(exception.getErrorId()).isEqualTo(ExtErrorId.TEST_RECORD_READ_PROTO_FILE_ERROR);
    assertThat(
            Files.exists(
                childStoreDir.resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME)))
        .isFalse();
  }

  @Test
  public void recordIfEnabled_retry_recordsOnlyModulesRetriedWithAllTests() throws Exception {
    SubPlan subPlan = new SubPlan();
    subPlan.addIncludeFilter("arm64-v8a CtsFull");
    subPlan.addStrictIncludeFilter("arm64-v8a CtsFullStrict");
    subPlan.addIncludeFilter("arm64-v8a CtsSomeTests");
    subPlan.addIncludeFilter("arm64-v8a CtsSomeTests FooTest#t1");
    subPlan.addIncludeFilter("arm64-v8a CtsExcluded");
    subPlan.addExcludeFilter("arm64-v8a CtsExcluded");
    subPlan.addNonTfIncludeFilter("arm64-v8a MoblyFull");

    assertThat(recordRetry(SessionRequestInfo.newBuilder(), subPlan).getFullyRetriedModulesList())
        .containsExactly("arm64-v8a CtsFull", "arm64-v8a CtsFullStrict", "arm64-v8a MoblyFull");
  }

  @Test
  public void recordIfEnabled_retryCommandWithExcludeFilterOrModuleArg_recordsNoFullyRetriedModule()
      throws Exception {
    SubPlan subPlan = new SubPlan();
    subPlan.addIncludeFilter("arm64-v8a CtsFull");

    IncrementalSessionMetadata withFilter =
        recordRetry(
            SessionRequestInfo.newBuilder().addExcludeFilters("CtsFull FooTest#t1"), subPlan);
    IncrementalSessionMetadata withModuleArg =
        recordRetry(
            SessionRequestInfo.newBuilder().addModuleArgs("CtsFull:include-annotation:Foo"),
            subPlan);

    assertThat(withFilter.getFullyRetriedModulesList()).isEmpty();
    assertThat(withModuleArg.getFullyRetriedModulesList()).isEmpty();
  }

  /** Records a retry whose parent has a fully retried module, and returns the metadata. */
  private IncrementalSessionMetadata recordRetry(
      SessionRequestInfo.Builder retryRequest, SubPlan subPlan) throws Exception {
    Path xtsRootDir = folder.newFolder().toPath();
    Path resultsDir = xtsRootDir.resolve("android-cts/results");
    IncrementalSessionMetadataUtil.writeIfAbsent(
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts")
            .setTestPlan("cts")
            .addFullyRetriedModules("arm64-v8a CtsRetriedByParent")
            .build(),
        IncrementalSessionMetadataUtil.sessionMetadataPath(
            resultsDir.resolve("2026.01.01_00.00.00")));
    Path storeDir = resultsDir.resolve("2026.01.01_01.00.00/incremental");

    ConsoleSessionMetadataRecorder.recordIfEnabled(
        SessionRequestInfoUtil.buildAndValidate(
            retryRequest
                .setTestPlan("retry")
                .setCommandLineArgs("retry --retry 0")
                .setRetrySessionResultDirName("2026.01.01_00.00.00")
                .setXtsType("cts")
                .setXtsRootDir(xtsRootDir.toString())
                .setIncrementalResultStoreDir(storeDir.toString())),
        ImmutableList.of(mockJobWithProperties()),
        ImmutableList.of(),
        Optional.of(subPlan));

    return IncrementalSessionMetadataUtil.readFromFile(
        storeDir.resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME));
  }

  private static JobInfo mockJobWithProperties(String... keyValues) {
    JobInfo jobInfo = mock(JobInfo.class);
    Properties properties = new Properties(new Timing());
    for (int i = 0; i < keyValues.length; i += 2) {
      properties.add(keyValues[i], keyValues[i + 1]);
    }
    when(jobInfo.properties()).thenReturn(properties);
    return jobInfo;
  }
}
