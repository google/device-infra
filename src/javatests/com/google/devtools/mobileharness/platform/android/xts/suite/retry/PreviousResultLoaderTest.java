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
import static com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalStoreTestHelper.writeInvocationPb;
import static com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalStoreTestHelper.writeSessionMetadata;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.devtools.mobileharness.api.model.error.ExtErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalSessionMetadataUtil;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalStoreTestHelper;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata.PlannedModule;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Attribute;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.BuildInfo;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Metric;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Module;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.TestCase;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportParser;
import com.google.devtools.mobileharness.infra.ats.console.result.xml.XmlConstants;
import com.google.devtools.mobileharness.infra.ats.console.util.result.ResultListerHelper;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.TestRecordProto.TestStatus;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.suite.SuiteCommon;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.RetryReportMerger.MergedResult;
import com.google.devtools.mobileharness.platform.android.xts.suite.subplan.SubPlan;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Optional;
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
  public void loadPreviousResult_olcKilledRetryWithBaselineAndNoFingerprint_mergesStoreAndBaseline()
      throws Exception {
    Path resultsDir = prepareSingleSessionResultsDir("session_killed_retry");
    Path storeDir =
        resultsDir.resolve("session_killed_retry").resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    Path jobStoreDir = storeDir.resolve(XtsConstants.STATIC_XTS_JOB_NAME);

    // Retry TF invocation runs with --skip-device-info true, so invocation.pb has no build
    // fingerprint and no device serial.
    writeInvocationPb(jobStoreDir, /* buildFingerprint= */ null, "arm64-v8a CtsPartialMod:1");
    writeModuleRecord(jobStoreDir, "arm64-v8a", "CtsPartialMod", /* includeFailTest= */ false);
    writeSessionMetadata(
        storeDir,
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts -m CtsPartialMod")
            .setTestPlan("cts")
            .addSubplanTfIncludeFilters("arm64-v8a CtsSubplanFilter")
            .addExpectedNonTfModules(
                PlannedModule.newBuilder().setAbi("arm64-v8a").setName("MoblyDoneInParent"))
            .addExpectedNonTfModules(
                PlannedModule.newBuilder().setAbi("arm64-v8a").setName("MoblyPending"))
            .build());
    Result baseline =
        Result.newBuilder()
            .setBuild(BuildInfo.newBuilder().setBuildFingerprint(TEST_FINGERPRINT))
            .addAttribute(
                Attribute.newBuilder().setKey(XmlConstants.DEVICES_ATTR).setValue("dev-1"))
            .addAttribute(
                Attribute.newBuilder()
                    .setKey(XmlConstants.COMMAND_LINE_ARGS)
                    .setValue("stale_args"))
            .addIncludeFilter("arm64-v8a CtsFilterFromParent")
            .addModuleInfo(
                passedModule("CtsPartialMod", "arm64-v8a", "testPrevPass").toBuilder()
                    .setDone(false))
            .addModuleInfo(
                passedModule("MoblyDoneInParent", "arm64-v8a", "testMobly").toBuilder()
                    .setIsNonTfModule(true))
            .addModuleInfo(
                Module.newBuilder()
                    .setName("MoblyPending")
                    .setAbi("arm64-v8a")
                    .setDone(false)
                    .setIsNonTfModule(true))
            .build();
    IncrementalSessionMetadataUtil.writeIfAbsent(
        baseline, storeDir.resolve(XtsConstants.INCREMENTAL_BASELINE_FILE_NAME));

    Result loaded =
        previousResultLoader.loadPreviousResult(
            resultsDir, /* previousSessionIndex= */ 0, /* previousSessionResultDirName= */ null);

    assertThat(loaded.getBuild().getBuildFingerprint()).isEqualTo(TEST_FINGERPRINT);
    assertThat(loaded.getAttributeList())
        .containsAtLeast(
            Attribute.newBuilder().setKey(XmlConstants.DEVICES_ATTR).setValue("dev-1").build(),
            Attribute.newBuilder()
                .setKey(XmlConstants.COMMAND_LINE_ARGS)
                .setValue("cts -m CtsPartialMod")
                .build());
    assertThat(loaded.getIncludeFilterList()).containsExactly("arm64-v8a CtsFilterFromParent");
    assertThat(loaded.getModuleInfoList().stream().map(Module::getName))
        .containsExactly("CtsPartialMod", "MoblyDoneInParent", "MoblyPending")
        .inOrder();
    assertThat(loaded.getModuleInfo(0).getDone()).isTrue();
    assertThat(loaded.getModuleInfo(0).getPassed()).isEqualTo(2);
    assertThat(loaded.getModuleInfo(0).getFailedTests()).isEqualTo(0);
    assertThat(loaded.getModuleInfo(1).getDone()).isTrue();
    assertThat(loaded.getModuleInfo(1).getTestCase(0).getTest(0).getMetricList())
        .containsExactly(
            Metric.newBuilder().setKey(XmlConstants.METRIC_CACHED_KEY).setContent("true").build());
    assertThat(loaded.getModuleInfo(2).getDone()).isFalse();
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
  public void loadPreviousResult_strictIncludeSubplan_omitsCliIncludeAndGeneratesStrictRetry()
      throws Exception {
    Path resultsDir =
        createIncrementalStoreWithMetadata(
            "session_strict_subplan",
            IncrementalSessionMetadata.newBuilder()
                .setCommandLineArgs(
                    "cts --subplan my_plan --include-filter \"arm64-v8a CtsMod1 TestB#fromCli\"")
                .addSubplanTfIncludeFilters("arm64-v8a CtsMod1 TestC#fromSubplan")
                .addSubplanTfStrictIncludeFilters("arm64-v8a CtsMod1 TestA#strict")
                .build());

    Result loaded =
        previousResultLoader.loadPreviousResult(
            resultsDir, /* previousSessionIndex= */ 0, /* previousSessionResultDirName= */ null);

    assertThat(loaded.getStrictIncludeFilterList())
        .containsExactly("arm64-v8a CtsMod1 TestA#strict");
    assertThat(loaded.getIncludeFilterList())
        .containsExactly("arm64-v8a CtsMod1 TestC#fromSubplan");

    SubPlan retrySubPlan =
        new RetryGenerator(previousResultLoader)
            .generateRetrySubPlan(
                RetryArgs.builder().setResultsDir(resultsDir).setPreviousSessionIndex(0).build());

    assertThat(retrySubPlan.hasAnyTfIncludeFilters()).isFalse();
    assertThat(retrySubPlan.getAllStrictIncludeFilters())
        .containsExactly("arm64-v8a CtsMod1 TestA#strict", "arm64-v8a CtsMod1 TestC#fromSubplan");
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

  private static void writeModuleRecord(
      Path jobStoreDir, String abi, String moduleName, boolean includeFailTest) throws IOException {
    ImmutableMap.Builder<String, TestStatus> tests = ImmutableMap.builder();
    tests.put("android.test.SampleTest#testPass", TestStatus.PASS);
    if (includeFailTest) {
      tests.put("android.test.SampleTest#testFail", TestStatus.FAIL);
    }
    IncrementalStoreTestHelper.writeModuleRecord(
        jobStoreDir, abi, moduleName, tests.buildOrThrow());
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
}
