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

package com.google.devtools.mobileharness.platform.android.xts.suite.retry;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.devtools.mobileharness.api.model.error.ExtErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalSessionMetadataUtil;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata.PlannedModule;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Attribute;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Module;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.TestCase;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportParser;
import com.google.devtools.mobileharness.infra.ats.console.result.xml.XmlConstants;
import com.google.devtools.mobileharness.infra.ats.console.util.result.ResultListerHelper;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.BuildInformation;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.ConfigurationDescription.Metadata;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.InvocationContext.Context;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.TestRecordProto.ChildReference;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.TestRecordProto.TestRecord;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.TestRecordProto.TestStatus;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.suite.SuiteCommon;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.RetryReportMerger.MergedResult;
import com.google.devtools.mobileharness.platform.android.xts.suite.subplan.SubPlan;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import com.google.protobuf.Any;
import com.google.protobuf.Timestamp;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Optional;
import javax.annotation.Nullable;
import javax.inject.Inject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class PreviousResultLoaderTest {

  private static final String TEST_FINGERPRINT =
      "google/husky/husky:16/BP2A.250605.031/12999999:user/release-keys";

  @Rule public final TemporaryFolder tmpFolder = new TemporaryFolder();

  @Rule public final MockitoRule mockito = MockitoJUnit.rule();

  @Bind private LocalFileUtil localFileUtil;
  @Bind @Mock private ResultListerHelper resultListerHelper;
  @Bind @Mock private CompatibilityReportParser compatibilityReportParser;

  @Inject private PreviousResultLoader previousResultLoader;

  @Before
  public void setUp() {
    localFileUtil = new LocalFileUtil();
    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
  }

  @Test
  public void loadPreviousResult_useLegacyResult_byPreviousSessionIndex() throws Exception {
    Path resultsDir =
        prepareResultsDir(/* numOfResultDirs= */ 3, /* skipCreatingTestResultProtoFile= */ true);

    assertThat(
            previousResultLoader.loadPreviousResult(
                resultsDir,
                /* previousSessionIndex= */ 0,
                /* previousSessionResultDirName= */ null))
        .isEqualTo(Result.getDefaultInstance());
  }

  @Test
  public void loadPreviousResult_useLegacyResult_byPreviousSessionResultDirName() throws Exception {
    Path resultsDir =
        prepareResultsDir(/* numOfResultDirs= */ 3, /* skipCreatingTestResultProtoFile= */ true);

    assertThat(
            previousResultLoader.loadPreviousResult(
                resultsDir, /* previousSessionIndex= */ null, "result_dir_1"))
        .isEqualTo(Result.getDefaultInstance());
  }

  @Test
  public void loadPreviousResult_testResultPbPresentWithIncompleteStore_prefersTestResultPb()
      throws Exception {
    Path resultsDir = prepareSingleSessionResultsDir("session_0");
    Path sessionDir = resultsDir.resolve("session_0");
    Result expectedProtoResult =
        Result.newBuilder().addModuleInfo(Module.newBuilder().setName("CtsFromPb")).build();
    try (OutputStream out =
        Files.newOutputStream(sessionDir.resolve(SuiteCommon.TEST_RESULT_PB_FILE_NAME))) {
      expectedProtoResult.writeTo(out);
    }
    // Incomplete incremental store missing complete.pb, session_end.pb, and session_metadata.pb.
    Path jobStoreDir =
        sessionDir
            .resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME)
            .resolve(XtsConstants.STATIC_XTS_JOB_NAME);
    Files.createDirectories(jobStoreDir);
    writeInvocationPb(jobStoreDir, TEST_FINGERPRINT, "arm64-v8a CtsFromIncremental:1");

    Result loaded =
        previousResultLoader.loadPreviousResult(
            resultsDir, /* previousSessionIndex= */ 0, /* previousSessionResultDirName= */ null);

    assertThat(loaded).isEqualTo(expectedProtoResult);
  }

  @Test
  public void loadPreviousResult_missingSessionMetadata_throwsNotResumableNoFallback()
      throws Exception {
    Path resultsDir = prepareSingleSessionResultsDir("session_missing_meta");
    Path sessionDir = resultsDir.resolve("session_missing_meta");
    Files.writeString(sessionDir.resolve(SuiteCommon.TEST_RESULT_XML_FILE_NAME), "<Result/>");
    Path jobStoreDir =
        sessionDir
            .resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME)
            .resolve(XtsConstants.STATIC_XTS_JOB_NAME);
    Files.createDirectories(jobStoreDir);
    writeInvocationPb(jobStoreDir, TEST_FINGERPRINT, "arm64-v8a CtsMod1:1");

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class,
            () ->
                previousResultLoader.loadPreviousResult(
                    resultsDir,
                    /* previousSessionIndex= */ 0,
                    /* previousSessionResultDirName= */ null));

    assertThat(thrown.getErrorId())
        .isEqualTo(ExtErrorId.PREV_RESULT_LOADER_INCREMENTAL_SESSION_NOT_RESUMABLE);
    verify(compatibilityReportParser, never()).parse(any(), anyBoolean());
  }

  @Test
  public void loadPreviousResult_missingBuildFingerprint_throwsNotResumableNoFallback()
      throws Exception {
    Path resultsDir = prepareSingleSessionResultsDir("session_no_fp");
    Path sessionDir = resultsDir.resolve("session_no_fp");
    Files.writeString(sessionDir.resolve(SuiteCommon.TEST_RESULT_XML_FILE_NAME), "<Result/>");
    Path storeDir = sessionDir.resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    Path jobStoreDir = storeDir.resolve(XtsConstants.STATIC_XTS_JOB_NAME);
    Files.createDirectories(jobStoreDir);
    // Simulates an OLC-killed retry run where --skip-device-info omitted build_fingerprint.
    writeInvocationPb(jobStoreDir, /* buildFingerprint= */ null, "arm64-v8a CtsMod1:1");
    writeSessionMetadata(
        storeDir,
        IncrementalSessionMetadata.newBuilder().setCommandLineArgs("retry --retry 0").build());

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class,
            () ->
                previousResultLoader.loadPreviousResult(
                    resultsDir,
                    /* previousSessionIndex= */ 0,
                    /* previousSessionResultDirName= */ null));

    assertThat(thrown.getErrorId())
        .isEqualTo(ExtErrorId.PREV_RESULT_LOADER_INCREMENTAL_SESSION_NOT_RESUMABLE);
    verify(compatibilityReportParser, never()).parse(any(), anyBoolean());
  }

  @Test
  public void loadPreviousResult_commandLineWithSubplanForms_stripsSubplanAndAppendsSavedFilters()
      throws Exception {
    String originalArgs =
        "cts --subplan \"my subplan\" --subplan=other_plan"
            + " --include-filter \"arm64-v8a CtsMod1 TestA#test1\""
            + " --exclude-filter \"arm64-v8a CtsMod1 TestA#testSkip\"";
    Path resultsDir =
        createIncrementalStoreWithMetadata(
            "session_subplan",
            IncrementalSessionMetadata.newBuilder()
                .setCommandLineArgs(originalArgs)
                .addSubplanTfIncludeFilters("arm64-v8a CtsSubTfMod")
                .addSubplanNonTfIncludeFilters("arm64-v8a MoblySubMod")
                .addSubplanTfExcludeFilters("arm64-v8a CtsSubTfMod TestB#ex")
                .addSubplanNonTfExcludeFilters("arm64-v8a MoblySubMod TestB#skip")
                .build());

    Result loaded =
        previousResultLoader.loadPreviousResult(
            resultsDir, /* previousSessionIndex= */ 0, /* previousSessionResultDirName= */ null);

    assertThat(loaded.getAttributeList())
        .contains(
            Attribute.newBuilder()
                .setKey(XmlConstants.COMMAND_LINE_ARGS)
                .setValue(originalArgs)
                .build());
    assertThat(loaded.getIncludeFilterList())
        .containsExactly(
            "arm64-v8a CtsMod1 TestA#test1", "arm64-v8a CtsSubTfMod", "arm64-v8a MoblySubMod")
        .inOrder();
    assertThat(loaded.getExcludeFilterList())
        .containsExactly(
            "arm64-v8a CtsMod1 TestA#testSkip",
            "arm64-v8a CtsSubTfMod TestB#ex",
            "arm64-v8a MoblySubMod TestB#skip")
        .inOrder();
  }

  @Test
  public void loadPreviousResult_invalidCliOptions_toleratesParseErrorAndLoadsResult()
      throws Exception {
    // -m and --include-filter together cause RunCommandOptions validation error.
    String invalidArgs = "cts -m CtsMod1 --include-filter CtsMod2";
    Path resultsDir =
        createIncrementalStoreWithMetadata(
            "session_invalid_cli",
            IncrementalSessionMetadata.newBuilder().setCommandLineArgs(invalidArgs).build());

    Result loaded =
        previousResultLoader.loadPreviousResult(
            resultsDir, /* previousSessionIndex= */ 0, /* previousSessionResultDirName= */ null);

    assertThat(loaded.getAttributeList())
        .contains(
            Attribute.newBuilder()
                .setKey(XmlConstants.COMMAND_LINE_ARGS)
                .setValue(invalidArgs)
                .build());
    assertThat(loaded.getIncludeFilterList()).isEmpty();
    assertThat(loaded.getModuleFilterList()).isEmpty();
  }

  @Test
  public void loadPreviousResult_emptyIncrementalStoreWithMetadataAndTmpFiles_usesLegacyXml()
      throws Exception {
    Path resultsDir = prepareSingleSessionResultsDir("session_empty_store");
    Path sessionDir = resultsDir.resolve("session_empty_store");
    Path testResultXmlFile = sessionDir.resolve(SuiteCommon.TEST_RESULT_XML_FILE_NAME);
    Files.writeString(testResultXmlFile, "<Result/>");
    Path storeDir = sessionDir.resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    Path jobStoreDir = storeDir.resolve(XtsConstants.STATIC_XTS_JOB_NAME);
    Files.createDirectories(jobStoreDir);
    writeSessionMetadata(
        storeDir, IncrementalSessionMetadata.newBuilder().setCommandLineArgs("cts").build());
    Files.write(
        jobStoreDir.resolve(XtsConstants.INCREMENTAL_INVOCATION_FILE_NAME + ".tmp"),
        new byte[] {1, 2, 3});
    Result legacyResult =
        Result.newBuilder()
            .addModuleInfo(Module.newBuilder().setName("LegacyMod").setDone(true))
            .build();
    when(compatibilityReportParser.parse(testResultXmlFile, /* shallow= */ false))
        .thenReturn(Optional.of(legacyResult));

    Result loaded =
        previousResultLoader.loadPreviousResult(
            resultsDir, /* previousSessionIndex= */ 0, /* previousSessionResultDirName= */ null);

    assertThat(loaded).isEqualTo(legacyResult);
  }

  @Test
  public void getPrevSessionIncrementalMetadata_present_returnsMetadata() throws Exception {
    Path resultsDir = prepareSingleSessionResultsDir("session_meta_present");
    IncrementalSessionMetadata expected =
        IncrementalSessionMetadata.newBuilder().setTestPlan("cts").setHasTfModule(true).build();
    Path storeDir =
        resultsDir.resolve("session_meta_present").resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    Files.createDirectories(storeDir);
    writeSessionMetadata(storeDir, expected);

    assertThat(
            previousResultLoader.getPrevSessionIncrementalMetadata(
                resultsDir,
                /* previousSessionIndex= */ 0,
                /* previousSessionResultDirName= */ null))
        .hasValue(expected);
  }

  @Test
  public void retryGeneratorAndMerger_olcKilledMixedTfAndMoblyStore_generatesRetrySubPlanAndMerges()
      throws Exception {
    Path resultsDir = prepareSingleSessionResultsDir("session_olc_killed");
    Path storeDir =
        resultsDir.resolve("session_olc_killed").resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    Path jobStoreDir = storeDir.resolve(XtsConstants.STATIC_XTS_JOB_NAME);
    Files.createDirectories(jobStoreDir);

    writeInvocationPb(
        jobStoreDir,
        TEST_FINGERPRINT,
        "arm64-v8a CtsDoneMod:1",
        "arm64-v8a CtsFailedMod:1",
        "arm64-v8a CtsPendingTfMod:1");
    writeModuleRecord(jobStoreDir, "arm64-v8a", "CtsDoneMod", /* includeFailTest= */ false);
    writeModuleRecord(jobStoreDir, "arm64-v8a", "CtsFailedMod", /* includeFailTest= */ true);
    writeSessionMetadata(
        storeDir,
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts --shard-count 2")
            .addExpectedNonTfModules(
                PlannedModule.newBuilder().setAbi("arm64-v8a").setName("MoblyPendingMod"))
            .build());

    RetryGenerator retryGenerator = new RetryGenerator(previousResultLoader);
    RetryArgs retryArgs =
        RetryArgs.builder()
            .setResultsDir(resultsDir)
            .setPreviousSessionIndex(0)
            .setAllNonTfModules(ImmutableSet.of("MoblyPendingMod"))
            .build();
    SubPlan retrySubPlan = retryGenerator.generateRetrySubPlan(retryArgs);

    assertThat(retrySubPlan.getPreviousSessionDeviceBuildFingerprint()).hasValue(TEST_FINGERPRINT);
    assertThat(retrySubPlan.getPreviousSessionCommandLineArgs()).hasValue("cts --shard-count 2");
    assertThat(retrySubPlan.getIncludeFiltersMultimap())
        .valuesForKey("arm64-v8a CtsFailedMod")
        .contains("android.test.SampleTest#testFail");
    assertThat(retrySubPlan.getIncludeFiltersMultimap())
        .valuesForKey("arm64-v8a CtsPendingTfMod")
        .containsExactly(SubPlan.ALL_TESTS_IN_MODULE);
    assertThat(retrySubPlan.getExcludeFiltersMultimap())
        .valuesForKey("arm64-v8a CtsDoneMod")
        .containsExactly(SubPlan.ALL_TESTS_IN_MODULE);
    assertThat(retrySubPlan.getNonTfIncludeFiltersMultimap())
        .valuesForKey("arm64-v8a MoblyPendingMod")
        .containsExactly(SubPlan.ALL_TESTS_IN_MODULE);

    Result retryResult =
        Result.newBuilder()
            .addModuleInfo(passedModule("CtsFailedMod", "arm64-v8a", "testFail"))
            .addModuleInfo(passedModule("CtsPendingTfMod", "arm64-v8a", "testPending"))
            .addModuleInfo(
                passedModule("MoblyPendingMod", "arm64-v8a", "testMobly").toBuilder()
                    .setIsNonTfModule(true)
                    .build())
            .build();
    RetryReportMerger merger =
        new RetryReportMerger(previousResultLoader, retryGenerator, Clock.systemUTC());
    MergedResult mergedResult =
        merger.mergeReports(
            resultsDir,
            /* previousSessionIndex= */ 0,
            /* previousSessionResultDirName= */ null,
            /* retryType= */ null,
            retryResult,
            /* passedInModules= */ ImmutableList.of());

    Result merged = mergedResult.mergedResult();
    assertThat(merged.getBuild().getBuildFingerprint()).isEqualTo(TEST_FINGERPRINT);
    assertThat(merged.getModuleInfoList().stream().map(Module::getName))
        .containsExactly("CtsDoneMod", "CtsFailedMod", "CtsPendingTfMod", "MoblyPendingMod");
    assertThat(merged.getModuleInfoList().stream().allMatch(Module::getDone)).isTrue();
    assertThat(merged.getSummary().getModulesDone()).isEqualTo(4);
    assertThat(merged.getSummary().getModulesTotal()).isEqualTo(4);
    assertThat(merged.getSummary().getPassed()).isEqualTo(5);
    assertThat(merged.getSummary().getFailed()).isEqualTo(0);
  }

  private Path createIncrementalStoreWithMetadata(
      String sessionDirName, IncrementalSessionMetadata metadata) throws Exception {
    Path resultsDir = prepareSingleSessionResultsDir(sessionDirName);
    Path storeDir =
        resultsDir.resolve(sessionDirName).resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    Path jobStoreDir = storeDir.resolve(XtsConstants.STATIC_XTS_JOB_NAME);
    Files.createDirectories(jobStoreDir);
    writeInvocationPb(jobStoreDir, TEST_FINGERPRINT, "arm64-v8a CtsMod1:1");
    writeSessionMetadata(storeDir, metadata);
    return resultsDir;
  }

  private Path prepareSingleSessionResultsDir(String sessionDirName) throws Exception {
    Path resultsDir = tmpFolder.newFolder("results_" + sessionDirName).toPath();
    Path sessionDir = resultsDir.resolve(sessionDirName);
    Files.createDirectories(sessionDir);
    when(resultListerHelper.listResultDirsInOrder(resultsDir.toAbsolutePath().toString()))
        .thenReturn(ImmutableList.of(sessionDir.toFile()));
    return resultsDir;
  }

  private Path prepareResultsDir(int numOfResultDirs, boolean skipCreatingTestResultProtoFile)
      throws Exception {
    Path resultsDir = tmpFolder.newFolder("results").toPath();
    ImmutableList.Builder<File> resultDirs = ImmutableList.builder();
    for (int i = 0; i < numOfResultDirs; i++) {
      Path resultDir = resultsDir.resolve(String.format("result_dir_%s", i));
      resultDirs.add(resultDir.toFile());
      resultDir.toFile().mkdirs();
      Path testResultXmlFile = resultDir.resolve(SuiteCommon.TEST_RESULT_XML_FILE_NAME);
      testResultXmlFile.toFile().createNewFile();
      when(compatibilityReportParser.parse(testResultXmlFile, /* shallow= */ false))
          .thenReturn(Optional.of(Result.getDefaultInstance()));
      if (!skipCreatingTestResultProtoFile) {
        resultsDir.resolve(SuiteCommon.TEST_RESULT_PB_FILE_NAME).toFile().createNewFile();
      }
    }

    when(resultListerHelper.listResultDirsInOrder(resultsDir.toAbsolutePath().toString()))
        .thenReturn(resultDirs.build());

    return resultsDir;
  }

  private static void writeSessionMetadata(Path storeDir, IncrementalSessionMetadata metadata)
      throws IOException {
    IncrementalSessionMetadataUtil.writeIfAbsent(
        metadata, storeDir.resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME));
  }

  private static void writeInvocationPb(
      Path jobStoreDir, @Nullable String buildFingerprint, String... plannedEntries)
      throws IOException {
    Metadata.Builder planned = Metadata.newBuilder().setKey(XtsConstants.PLANNED_MODULES_ATTR);
    for (String entry : plannedEntries) {
      planned.addValue(entry);
    }
    BuildInformation.BuildInfo.Builder buildInfo =
        BuildInformation.BuildInfo.newBuilder()
            .putAttributes("SUITE_NAME", "CTS")
            .putAttributes("SUITE_PLAN", "cts");
    if (buildFingerprint != null) {
      buildInfo.putAttributes("cts:build_fingerprint", buildFingerprint);
    }
    Context invCtx =
        Context.newBuilder()
            .setTestTag("cts")
            .putNameBuildInfo("DEFAULT_DEVICE", buildInfo.build())
            .addMetadata(planned)
            .build();
    writeDelimitedRecord(
        jobStoreDir.resolve(XtsConstants.INCREMENTAL_INVOCATION_FILE_NAME),
        TestRecord.newBuilder()
            .setTestRecordId("inv-test")
            .setStartTime(Timestamp.newBuilder().setSeconds(100L))
            .setDescription(Any.pack(invCtx))
            .build());
  }

  private static void writeModuleRecord(
      Path jobStoreDir, String abi, String moduleName, boolean includeFailTest) throws IOException {
    String moduleId = abi + " " + moduleName;
    String fileName = abi + "_" + moduleName + "_0.pb";
    Context modCtx =
        Context.newBuilder()
            .setTestTag("cts")
            .addMetadata(Metadata.newBuilder().setKey("module-id").addValue(moduleId))
            .addMetadata(Metadata.newBuilder().setKey("module-name").addValue(moduleName))
            .addMetadata(Metadata.newBuilder().setKey("module-abi").addValue(abi))
            .addMetadata(
                Metadata.newBuilder().setKey(XtsConstants.MODULE_UNITS_RUN_ATTR).addValue("1"))
            .build();
    TestRecord passRecord =
        TestRecord.newBuilder()
            .setTestRecordId("android.test.SampleTest#testPass")
            .setStatus(TestStatus.PASS)
            .build();
    TestStatus status = includeFailTest ? TestStatus.FAIL : TestStatus.PASS;
    TestRecord.Builder runRecord =
        TestRecord.newBuilder()
            .setTestRecordId(moduleId)
            .setParentTestRecordId(moduleId)
            .setNumExpectedChildren(includeFailTest ? 2 : 1)
            .setStatus(status)
            .setStartTime(Timestamp.newBuilder().setSeconds(101L))
            .setEndTime(Timestamp.newBuilder().setSeconds(102L))
            .addChildren(ChildReference.newBuilder().setInlineTestRecord(passRecord));
    if (includeFailTest) {
      runRecord.addChildren(
          ChildReference.newBuilder()
              .setInlineTestRecord(
                  TestRecord.newBuilder()
                      .setTestRecordId("android.test.SampleTest#testFail")
                      .setStatus(TestStatus.FAIL)));
    }
    TestRecord moduleRecord =
        TestRecord.newBuilder()
            .setTestRecordId(moduleId)
            .setStatus(status)
            .setDescription(Any.pack(modCtx))
            .addChildren(ChildReference.newBuilder().setInlineTestRecord(runRecord.build()))
            .build();
    writeDelimitedRecord(jobStoreDir.resolve(fileName), moduleRecord);
  }

  private static Module passedModule(String name, String abi, String testName) {
    return Module.newBuilder()
        .setName(name)
        .setAbi(abi)
        .setDone(true)
        .setPassed(1)
        .setTotalTests(1)
        .addTestCase(
            TestCase.newBuilder()
                .setName("android.test.SampleTest")
                .addTest(ReportProto.Test.newBuilder().setName(testName).setResult("pass")))
        .build();
  }

  private static void writeDelimitedRecord(Path targetFile, TestRecord record) throws IOException {
    try (OutputStream out = Files.newOutputStream(targetFile)) {
      record.writeDelimitedTo(out);
    }
  }
}
