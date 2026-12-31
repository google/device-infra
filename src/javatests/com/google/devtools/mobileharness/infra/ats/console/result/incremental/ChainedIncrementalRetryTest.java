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

import static com.google.common.truth.Truth.assertThat;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.devtools.mobileharness.infra.ats.common.AtsMasterUtil;
import com.google.devtools.mobileharness.infra.ats.common.DeviceDetails;
import com.google.devtools.mobileharness.infra.ats.common.DeviceDetailsRetriever;
import com.google.devtools.mobileharness.infra.ats.common.LocalDeviceUtil;
import com.google.devtools.mobileharness.infra.ats.common.LocalDeviceUtilImpl;
import com.google.devtools.mobileharness.infra.ats.common.SessionHandlerHelper;
import com.google.devtools.mobileharness.infra.ats.common.SessionRequestHandlerUtil;
import com.google.devtools.mobileharness.infra.ats.common.SessionRequestInfoUtil;
import com.google.devtools.mobileharness.infra.ats.common.SessionResultHandlerUtil;
import com.google.devtools.mobileharness.infra.ats.common.jobcreator.ConsoleJobCreator;
import com.google.devtools.mobileharness.infra.ats.common.proto.SessionRequestInfo;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Attribute;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Module;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportModule;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportParser;
import com.google.devtools.mobileharness.infra.ats.console.result.xml.XmlConstants;
import com.google.devtools.mobileharness.infra.ats.console.util.result.ResultListerHelper;
import com.google.devtools.mobileharness.infra.ats.console.util.result.ResultListerHelper.ResultBundle;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.TestRecordProto.TestStatus;
import com.google.devtools.mobileharness.infra.client.longrunningservice.Annotations.SessionGenDir;
import com.google.devtools.mobileharness.infra.client.longrunningservice.Annotations.SessionTempDir;
import com.google.devtools.mobileharness.infra.client.longrunningservice.model.SessionInfo;
import com.google.devtools.mobileharness.platform.android.sdktool.adb.AndroidAdbUtil;
import com.google.devtools.mobileharness.platform.android.xts.common.util.MoblyTestLoader;
import com.google.devtools.mobileharness.platform.android.xts.common.util.XtsDirUtil;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.suite.SuiteCommon;
import com.google.devtools.mobileharness.platform.android.xts.suite.subplan.SubPlan;
import com.google.devtools.mobileharness.shared.util.flags.core.SetFlags;
import com.google.devtools.mobileharness.shared.util.inject.CommonModule;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfo;
import com.google.wireless.qa.mobileharness.shared.proto.query.DeviceQuery.DeviceInfo;
import com.google.wireless.qa.mobileharness.shared.proto.query.DeviceQuery.Dimension;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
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
public final class ChainedIncrementalRetryTest {

  private static final String TEST_FINGERPRINT =
      "google/husky/husky:16/BP2A.250605.031/12999999:user/release-keys";
  private static final String MCTS_MODULE = "CtsAdExtServicesDeviceTestCases";

  @Rule public final MockitoRule mockito = MockitoJUnit.rule();
  @Rule public final TemporaryFolder folder = new TemporaryFolder();
  @Rule public final SetFlags flags = new SetFlags();

  @Bind @SessionGenDir private Path sessionGenDir;
  @Bind @SessionTempDir private Path sessionTempDir;
  @Bind @Mock private SessionInfo sessionInfo;
  @Bind @Mock private AtsMasterUtil atsMasterUtil;
  @Bind @Mock private DeviceDetailsRetriever deviceDetailsRetriever;
  @Bind @Mock private AndroidAdbUtil androidAdbUtil;
  @Bind @Mock private MoblyTestLoader moblyTestLoader;

  @Inject private SessionRequestHandlerUtil sessionRequestHandlerUtil;
  @Inject private ConsoleJobCreator consoleJobCreator;
  @Inject private SessionResultHandlerUtil sessionResultHandlerUtil;
  @Inject private ResultListerHelper resultListerHelper;
  @Inject private CompatibilityReportParser compatibilityReportParser;

  @Before
  public void setUp() throws Exception {
    flags.set("enable_ats_mode", "true");
    flags.set("use_tf_retry", "false");
    flags.set("tmp_dir_root", folder.newFolder("tmp").getAbsolutePath());
    flags.set("xts_res_dir_root", folder.newFolder("xts_res").getAbsolutePath());

    sessionGenDir = folder.newFolder("session_gen_dir").toPath();
    sessionTempDir = folder.newFolder("session_temp_dir").toPath();

    Injector injector =
        Guice.createInjector(
            new CommonModule(ImmutableList.of(), ImmutableMap.of(), ImmutableMap.of()),
            new CompatibilityReportModule(),
            BoundFieldModule.of(this),
            new AbstractModule() {
              @Override
              protected void configure() {
                bind(LocalDeviceUtil.class).to(LocalDeviceUtilImpl.class);
              }
            });
    injector.injectMembers(this);

    when(sessionInfo.getSessionId()).thenReturn("test_session");
    when(atsMasterUtil.queryAndroidDevicesFromMaster())
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("dev-1")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("dev-1"))
                    .addDimension(Dimension.newBuilder().setName("abilist").setValue("arm64-v8a"))
                    .addDimension(Dimension.newBuilder().setName("abi").setValue("arm64-v8a"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("IDLE")
                    .build()));
    when(deviceDetailsRetriever.getAllLocalAndroidDevicesWithNeededDetails(any()))
        .thenReturn(
            ImmutableMap.of(
                "dev-1", DeviceDetails.builder().setId("dev-1").setUuid("dev-1").build()));
  }

  @Test
  public void chainedKilledRetries_mergesAllDeltasAndSchedulesRemainingWork() throws Exception {
    Path xtsRootDir =
        prepareXtsRoot(
            ImmutableList.of("CtsModDone", "CtsModInitError", "CtsModRetry", "CtsModUntouched"),
            ImmutableList.of("MoblyPending"));
    Path resultsDir = XtsDirUtil.getXtsResultsDir(xtsRootDir, "cts");

    // Session 1: killed mid-TF after CtsModDone and CtsModRetry (with testB failure), leaving
    // CtsModUntouched and MoblyPending unexecuted.
    String s1Dir = "2026.01.01_00.00.01_0001";
    Path s1StoreDir = resultsDir.resolve(s1Dir).resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    SessionRequestInfo s1Req =
        addModules(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts")
                .setCommandLineArgs("cts")
                .setXtsType("cts")
                .setXtsRootDir(xtsRootDir.toString())
                .setIncrementalResultStoreDir(s1StoreDir.toString()));
    ImmutableList<JobInfo> s1TfJobs = consoleJobCreator.createXtsTradefedTestJob(s1Req);
    ImmutableList<JobInfo> s1NonTfJobs = consoleJobCreator.createXtsNonTradefedJobs(s1Req);
    consoleJobCreator.onMainJobsCreated(s1Req, s1TfJobs, s1NonTfJobs);

    Path s1TfStore = s1StoreDir.resolve(XtsConstants.STATIC_XTS_JOB_NAME);
    IncrementalStoreTestHelper.writeInvocationPb(
        s1TfStore,
        TEST_FINGERPRINT,
        "arm64-v8a CtsModDone:1",
        "arm64-v8a CtsModInitError:1",
        "arm64-v8a CtsModRetry:1",
        "arm64-v8a CtsModUntouched:1");
    IncrementalStoreTestHelper.writeModuleRecord(
        s1TfStore,
        "arm64-v8a",
        "CtsModDone",
        ImmutableMap.of("android.test.DoneTest#testDone", TestStatus.PASS));
    // Fails before its tests run. S2 reruns the whole module, so S3 must not see this failure.
    IncrementalStoreTestHelper.writeModuleRecord(
        s1TfStore,
        "arm64-v8a",
        "CtsModInitError",
        ImmutableMap.of("android.test.InitTest#initializationError", TestStatus.FAIL));
    IncrementalStoreTestHelper.writeModuleRecord(
        s1TfStore,
        "arm64-v8a",
        "CtsModRetry",
        ImmutableMap.of(
            "android.test.RetryTest#testA",
            TestStatus.PASS,
            "android.test.RetryTest#testB",
            TestStatus.FAIL));

    // Session 2: retries S1, runs TF with --skip-device-info true (null fingerprint), fixes testB,
    // and is killed before CtsModUntouched and MoblyPending run.
    String s2Dir = "2026.01.01_00.00.02_0001";
    Path s2StoreDir = resultsDir.resolve(s2Dir).resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    SessionRequestInfo s2Req = addModules(retryRequest(xtsRootDir, s1Dir, s2StoreDir));
    ImmutableList<JobInfo> s2TfJobs = consoleJobCreator.createXtsTradefedTestJob(s2Req);
    ImmutableList<JobInfo> s2NonTfJobs = consoleJobCreator.createXtsNonTradefedJobs(s2Req);
    consoleJobCreator.onMainJobsCreated(s2Req, s2TfJobs, s2NonTfJobs);

    SubPlan s2SubPlan = loadTfSubPlan(s2TfJobs);
    assertThat(s2SubPlan.getExcludeFiltersMultimap())
        .valuesForKey("arm64-v8a CtsModDone")
        .containsExactly(SubPlan.ALL_TESTS_IN_MODULE);
    assertThat(s2SubPlan.getIncludeFiltersMultimap())
        .valuesForKey("arm64-v8a CtsModRetry")
        .contains("android.test.RetryTest#testB");
    assertThat(s2SubPlan.getIncludeFiltersMultimap())
        .valuesForKey("arm64-v8a CtsModUntouched")
        .containsExactly(SubPlan.ALL_TESTS_IN_MODULE);
    assertThat(s2TfJobs.get(0).params().get("incremental_result_store_dir"))
        .isEqualTo(s2StoreDir.toString());
    assertThat(
            s2NonTfJobs.stream()
                .map(j -> j.properties().get(SessionHandlerHelper.XTS_MODULE_NAME_PROP)))
        .containsExactly("MoblyPending");

    Path s2TfStore = s2StoreDir.resolve(XtsConstants.STATIC_XTS_JOB_NAME);
    IncrementalStoreTestHelper.writeInvocationPb(
        s2TfStore,
        null,
        "arm64-v8a CtsModInitError:1",
        "arm64-v8a CtsModRetry:1",
        "arm64-v8a CtsModUntouched:1");
    IncrementalStoreTestHelper.writeModuleRecord(
        s2TfStore,
        "arm64-v8a",
        "CtsModInitError",
        ImmutableMap.of("android.test.InitTest#testInit", TestStatus.PASS));
    IncrementalStoreTestHelper.writeModuleRecord(
        s2TfStore,
        "arm64-v8a",
        "CtsModRetry",
        ImmutableMap.of("android.test.RetryTest#testB", TestStatus.PASS));

    ImmutableList<ResultBundle> interruptedSessions =
        resultListerHelper.listResults(resultsDir.toString());
    assertThat(interruptedSessions).hasSize(2);
    assertThat(interruptedSessions.stream().allMatch(ResultBundle::interrupted)).isTrue();

    // Session 3: retries S2 using S2's baseline + S2's delta, skips CtsModDone and fixed
    // CtsModRetry, runs CtsModUntouched + MoblyPending, and writes final report.
    String s3Dir = "2026.01.01_00.00.03_0001";
    Path s3ResultDir = resultsDir.resolve(s3Dir);
    Path s3StoreDir = s3ResultDir.resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    SessionRequestInfo s3Req =
        addModules(
            retryRequest(xtsRootDir, s2Dir, s3StoreDir)
                .setCommandLineArgs("retry --retry 1")
                .setRetrySessionIndex(1));
    ImmutableList<JobInfo> s3TfJobs = consoleJobCreator.createXtsTradefedTestJob(s3Req);
    ImmutableList<JobInfo> s3NonTfJobs = consoleJobCreator.createXtsNonTradefedJobs(s3Req);
    consoleJobCreator.onMainJobsCreated(s3Req, s3TfJobs, s3NonTfJobs);

    SubPlan s3SubPlan = loadTfSubPlan(s3TfJobs);
    assertThat(s3SubPlan.getExcludeFiltersMultimap())
        .valuesForKey("arm64-v8a CtsModDone")
        .containsExactly(SubPlan.ALL_TESTS_IN_MODULE);
    assertThat(s3SubPlan.getExcludeFiltersMultimap())
        .valuesForKey("arm64-v8a CtsModInitError")
        .containsExactly(SubPlan.ALL_TESTS_IN_MODULE);
    assertThat(s3SubPlan.getExcludeFiltersMultimap())
        .valuesForKey("arm64-v8a CtsModRetry")
        .containsExactly(SubPlan.ALL_TESTS_IN_MODULE);
    assertThat(s3SubPlan.getIncludeFiltersMultimap())
        .valuesForKey("arm64-v8a CtsModUntouched")
        .containsExactly(SubPlan.ALL_TESTS_IN_MODULE);
    assertThat(
            s3NonTfJobs.stream()
                .map(j -> j.properties().get(SessionHandlerHelper.XTS_MODULE_NAME_PROP)))
        .containsExactly("MoblyPending");

    Path s3TfStore = s3StoreDir.resolve(XtsConstants.STATIC_XTS_JOB_NAME);
    IncrementalStoreTestHelper.writeInvocationPb(s3TfStore, null, "arm64-v8a CtsModUntouched:1");
    IncrementalStoreTestHelper.writeModuleRecord(
        s3TfStore,
        "arm64-v8a",
        "CtsModUntouched",
        ImmutableMap.of("android.test.UntouchedTest#testU", TestStatus.PASS));
    markJobCompleted(s3TfJobs.get(0));

    writePassedMoblyResult(s3NonTfJobs.get(0));
    processResult(
        s3Req, ImmutableList.<JobInfo>builder().addAll(s3TfJobs).addAll(s3NonTfJobs).build());

    Path resultXml = s3ResultDir.resolve(SuiteCommon.TEST_RESULT_XML_FILE_NAME);
    assertThat(Files.isRegularFile(resultXml)).isTrue();
    Result parsedXml =
        compatibilityReportParser.parse(resultXml, /* shallow= */ false).orElseThrow();
    assertThat(parsedXml.getBuild().getBuildFingerprint()).isEqualTo(TEST_FINGERPRINT);
    assertThat(parsedXml.getIsRetryResult()).isTrue();
    assertThat(parsedXml.getModuleInfoList().stream().map(Module::getName))
        .containsExactly(
            "CtsModDone", "CtsModInitError", "CtsModRetry", "CtsModUntouched", "MoblyPending");
    assertThat(parsedXml.getModuleInfoList().stream().allMatch(Module::getDone)).isTrue();
    assertThat(parsedXml.getSummary().getPassed()).isEqualTo(6);
    assertThat(parsedXml.getSummary().getFailed()).isEqualTo(0);

    Module retryMod =
        parsedXml.getModuleInfoList().stream()
            .filter(m -> m.getName().equals("CtsModRetry"))
            .findFirst()
            .orElseThrow();
    assertThat(retryMod.getPassed()).isEqualTo(2);

    String summaryText =
        Files.readString(s3ResultDir.resolve(XtsConstants.INVOCATION_SUMMARY_FILE_NAME));
    assertThat(summaryText).contains("Total Retry Success (Failed test became Pass) = 0");
    assertThat(summaryText).contains("Total Retry Failure (Failed test stayed Failed) = 0");
  }

  @Test
  public void killedFirstRunWithSubplanAndDynamicMcts_preservesSubplanMctsAndIsolatesStore()
      throws Exception {
    Path xtsRootDir =
        prepareXtsRoot(
            ImmutableList.of("CtsFilterMod", "CtsOtherMod", MCTS_MODULE), ImmutableList.of());
    SubPlan initialSubPlan = new SubPlan();
    initialSubPlan.addIncludeFilter("arm64-v8a CtsFilterMod android.test.FilterTest#testPass");
    initialSubPlan.addIncludeFilter("arm64-v8a CtsFilterMod android.test.FilterTest#testFail");
    initialSubPlan.addIncludeFilter("arm64-v8a " + MCTS_MODULE);
    Path subPlanPath = XtsDirUtil.getXtsSubPlansDir(xtsRootDir, "cts").resolve("custom_sub.xml");
    Files.createDirectories(subPlanPath.getParent());
    try (FileOutputStream out = new FileOutputStream(subPlanPath.toFile())) {
      initialSubPlan.serialize(out, /* tfFiltersOnly= */ false);
    }

    Path resultsDir = XtsDirUtil.getXtsResultsDir(xtsRootDir, "cts");

    // Session 1: store-only kill (no test_result.xml / test-report.properties) with --subplan and
    // dynamic MCTS enabled.
    String s1CommandLine =
        String.format(
            "cts --subplan custom_sub -m CtsFilterMod -m %s --enable-xts-dynamic-download",
            MCTS_MODULE);
    String s1Dir = "2026.01.01_00.00.10_0001";
    Path s1StoreDir = resultsDir.resolve(s1Dir).resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    SessionRequestInfo s1Req =
        addModules(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts")
                .setCommandLineArgs(s1CommandLine)
                .setSubPlanName("custom_sub")
                .addAllModuleNames(ImmutableList.of("CtsFilterMod", MCTS_MODULE))
                .setIsXtsDynamicDownloadEnabled(true)
                .setXtsType("cts")
                .setXtsRootDir(xtsRootDir.toString())
                .setIncrementalResultStoreDir(s1StoreDir.toString()));
    ImmutableList<JobInfo> s1TfJobs = consoleJobCreator.createXtsTradefedTestJob(s1Req);
    consoleJobCreator.onMainJobsCreated(s1Req, s1TfJobs, ImmutableList.of());

    Path s1StaticStore = s1StoreDir.resolve(XtsConstants.STATIC_XTS_JOB_NAME);
    IncrementalStoreTestHelper.writeInvocationPb(
        s1StaticStore, TEST_FINGERPRINT, "arm64-v8a CtsFilterMod:1");
    IncrementalStoreTestHelper.writeModuleRecord(
        s1StaticStore,
        "arm64-v8a",
        "CtsFilterMod",
        ImmutableMap.of(
            "android.test.FilterTest#testPass",
            TestStatus.PASS,
            "android.test.FilterTest#testFail",
            TestStatus.FAIL));
    Path s1DynamicStore = s1StoreDir.resolve(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    IncrementalStoreTestHelper.writeInvocationPb(
        s1DynamicStore, TEST_FINGERPRINT, "arm64-v8a " + MCTS_MODULE + ":1");
    // Fails before its tests run. S2 reruns the whole module, so its report must not have this
    // failure.
    IncrementalStoreTestHelper.writeModuleRecord(
        s1DynamicStore,
        "arm64-v8a",
        MCTS_MODULE,
        ImmutableMap.of("android.test.MctsTest#initializationError", TestStatus.FAIL));

    // Session 2: retries S1 without test-report.properties. Dynamic MCTS must stay enabled via
    // session_metadata.pb fallback, subplan test filters must remain scoped, and S1's store
    // must remain untouched.
    String s2Dir = "2026.01.01_00.00.20_0001";
    Path s2StoreDir = resultsDir.resolve(s2Dir).resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    SessionRequestInfo s2Req =
        addModules(
            retryRequest(xtsRootDir, s1Dir, s2StoreDir).setIsXtsDynamicDownloadEnabled(true));
    assertThat(consoleJobCreator.createXtsSetupJob(s2Req)).isPresent();
    ImmutableList<JobInfo> s2TfJobs = consoleJobCreator.createXtsTradefedTestJob(s2Req);
    consoleJobCreator.onMainJobsCreated(s2Req, s2TfJobs, ImmutableList.of());

    assertThat(s2TfJobs.stream().map(IncrementalSessionMetadataJobUtil::tfJobStoreName))
        .containsExactly(XtsConstants.STATIC_XTS_JOB_NAME, XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    for (JobInfo job : s2TfJobs) {
      assertThat(job.params().get("incremental_result_store_dir")).isEqualTo(s2StoreDir.toString());
    }
    SubPlan s2SubPlan = loadTfSubPlan(s2TfJobs);
    assertThat(s2SubPlan.getIncludeFiltersMultimap())
        .valuesForKey("arm64-v8a CtsFilterMod")
        .containsExactly("android.test.FilterTest#testFail");
    assertThat(s2SubPlan.getIncludeFiltersMultimap())
        .valuesForKey("arm64-v8a " + MCTS_MODULE)
        .containsExactly(SubPlan.ALL_TESTS_IN_MODULE);
    assertThat(s2SubPlan.getIncludeFiltersMultimap()).doesNotContainKey("arm64-v8a CtsOtherMod");

    Path s2StaticStore = s2StoreDir.resolve(XtsConstants.STATIC_XTS_JOB_NAME);
    IncrementalStoreTestHelper.writeInvocationPb(s2StaticStore, null, "arm64-v8a CtsFilterMod:1");
    IncrementalStoreTestHelper.writeModuleRecord(
        s2StaticStore,
        "arm64-v8a",
        "CtsFilterMod",
        ImmutableMap.of("android.test.FilterTest#testFail", TestStatus.PASS));

    Path s2DynamicStore = s2StoreDir.resolve(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    IncrementalStoreTestHelper.writeInvocationPb(
        s2DynamicStore, null, "arm64-v8a " + MCTS_MODULE + ":1");
    IncrementalStoreTestHelper.writeModuleRecord(
        s2DynamicStore,
        "arm64-v8a",
        MCTS_MODULE,
        ImmutableMap.of("android.test.MctsTest#testMcts", TestStatus.PASS));

    for (JobInfo job : s2TfJobs) {
      markJobCompleted(job);
    }
    assertThat(Files.exists(s1StoreDir.resolve(XtsConstants.INCREMENTAL_BASELINE_FILE_NAME)))
        .isFalse();

    Result merged = processResult(s2Req, s2TfJobs);
    assertThat(merged.getModuleInfoList().stream().map(Module::getName))
        .containsExactly("CtsFilterMod", MCTS_MODULE);
    assertThat(merged.getSummary().getPassed()).isEqualTo(3);
    assertThat(merged.getSummary().getFailed()).isEqualTo(0);
    assertThat(merged.getAttributeList())
        .contains(
            Attribute.newBuilder()
                .setKey(XmlConstants.COMMAND_LINE_ARGS)
                .setValue(s1CommandLine)
                .build());
    assertThat(merged.getIncludeFilterList())
        .containsExactly(
            "arm64-v8a CtsFilterMod android.test.FilterTest#testPass",
            "arm64-v8a CtsFilterMod android.test.FilterTest#testFail",
            "arm64-v8a " + MCTS_MODULE);
  }

  @Test
  public void gracefulCancelThenKilledRetryBeforeMcts_recoversMctsAndMobly() throws Exception {
    Path xtsRootDir =
        prepareXtsRoot(
            ImmutableList.of("CtsStaticDone", "CtsStaticFail", MCTS_MODULE),
            ImmutableList.of("MoblyPending"));
    Path resultsDir = XtsDirUtil.getXtsResultsDir(xtsRootDir, "cts");

    // Session 1: finishes STATIC_XTS (1 pass, 1 fail), then gracefully cancelled before MCTS and
    // Mobly start (writes test_result.pb while MCTS has no invocation.pb).
    String s1Dir = "2026.01.01_00.00.30_0001";
    Path s1StoreDir = resultsDir.resolve(s1Dir).resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    SessionRequestInfo s1Req =
        addModules(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts")
                .setCommandLineArgs("cts --enable-xts-dynamic-download")
                .setIsXtsDynamicDownloadEnabled(true)
                .setXtsType("cts")
                .setXtsRootDir(xtsRootDir.toString())
                .setIncrementalResultStoreDir(s1StoreDir.toString()));
    ImmutableList<JobInfo> s1TfJobs = consoleJobCreator.createXtsTradefedTestJob(s1Req);
    ImmutableList<JobInfo> s1NonTfJobs = consoleJobCreator.createXtsNonTradefedJobs(s1Req);
    consoleJobCreator.onMainJobsCreated(s1Req, s1TfJobs, s1NonTfJobs);

    Path s1StaticStore = s1StoreDir.resolve(XtsConstants.STATIC_XTS_JOB_NAME);
    IncrementalStoreTestHelper.writeInvocationPb(
        s1StaticStore, TEST_FINGERPRINT, "arm64-v8a CtsStaticDone:1", "arm64-v8a CtsStaticFail:1");
    IncrementalStoreTestHelper.writeModuleRecord(
        s1StaticStore,
        "arm64-v8a",
        "CtsStaticDone",
        ImmutableMap.of("android.test.StaticTest#testDone", TestStatus.PASS));
    IncrementalStoreTestHelper.writeModuleRecord(
        s1StaticStore,
        "arm64-v8a",
        "CtsStaticFail",
        ImmutableMap.of("android.test.StaticTest#testFail", TestStatus.FAIL));
    markJobCompleted(s1TfJobs.get(0));
    processResult(s1Req, ImmutableList.of(s1TfJobs.get(0)));

    // Session 2: plain retry loads S1's test_result.pb + session_metadata.pb; MCTS gets original
    // first-run scope while STATIC_XTS gets the retry subplan. Killed during STATIC_XTS after
    // fixing CtsStaticFail, before MCTS and Mobly run.
    String s2Dir = "2026.01.01_00.00.40_0001";
    Path s2StoreDir = resultsDir.resolve(s2Dir).resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    SessionRequestInfo s2Req =
        addModules(
            retryRequest(xtsRootDir, s1Dir, s2StoreDir).setIsXtsDynamicDownloadEnabled(true));
    ImmutableList<JobInfo> s2TfJobs = consoleJobCreator.createXtsTradefedTestJob(s2Req);
    ImmutableList<JobInfo> s2NonTfJobs = consoleJobCreator.createXtsNonTradefedJobs(s2Req);
    consoleJobCreator.onMainJobsCreated(s2Req, s2TfJobs, s2NonTfJobs);

    assertThat(getTradefedParam(s2TfJobs.get(0), "xts_test_plan")).isEqualTo("retry");
    assertThat(getTradefedParam(s2TfJobs.get(1), "xts_test_plan")).isEqualTo("cts");

    Path s2StaticStore = s2StoreDir.resolve(XtsConstants.STATIC_XTS_JOB_NAME);
    IncrementalStoreTestHelper.writeInvocationPb(s2StaticStore, null, "arm64-v8a CtsStaticFail:1");
    IncrementalStoreTestHelper.writeModuleRecord(
        s2StaticStore,
        "arm64-v8a",
        "CtsStaticFail",
        ImmutableMap.of("android.test.StaticTest#testFail", TestStatus.PASS));

    // Session 3: plain retry of killed S2 still restores MCTS and runs it along with Mobly.
    String s3Dir = "2026.01.01_00.00.50_0001";
    Path s3ResultDir = resultsDir.resolve(s3Dir);
    Path s3StoreDir = s3ResultDir.resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    SessionRequestInfo s3Req =
        addModules(
            retryRequest(xtsRootDir, s2Dir, s3StoreDir)
                .setCommandLineArgs("retry --retry 1")
                .setRetrySessionIndex(1)
                .setIsXtsDynamicDownloadEnabled(true));
    ImmutableList<JobInfo> s3TfJobs = consoleJobCreator.createXtsTradefedTestJob(s3Req);
    ImmutableList<JobInfo> s3NonTfJobs = consoleJobCreator.createXtsNonTradefedJobs(s3Req);
    consoleJobCreator.onMainJobsCreated(s3Req, s3TfJobs, s3NonTfJobs);

    assertThat(getTradefedParam(s3TfJobs.get(1), "xts_test_plan")).isEqualTo("cts");

    Path s3DynamicStore = s3StoreDir.resolve(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    IncrementalStoreTestHelper.writeInvocationPb(
        s3DynamicStore, null, "arm64-v8a " + MCTS_MODULE + ":1");
    IncrementalStoreTestHelper.writeModuleRecord(
        s3DynamicStore,
        "arm64-v8a",
        MCTS_MODULE,
        ImmutableMap.of("android.test.MctsTest#testMcts", TestStatus.PASS));
    markJobCompleted(s3TfJobs.get(0));
    markJobCompleted(s3TfJobs.get(1));
    writePassedMoblyResult(s3NonTfJobs.get(0));
    processResult(
        s3Req, ImmutableList.<JobInfo>builder().addAll(s3TfJobs).addAll(s3NonTfJobs).build());

    Path resultXml = s3ResultDir.resolve(SuiteCommon.TEST_RESULT_XML_FILE_NAME);
    Result parsedXml =
        compatibilityReportParser.parse(resultXml, /* shallow= */ false).orElseThrow();
    assertThat(parsedXml.getModuleInfoList().stream().map(Module::getName))
        .containsExactly("CtsStaticDone", "CtsStaticFail", MCTS_MODULE, "MoblyPending");
    assertThat(parsedXml.getModuleInfoList().stream().allMatch(Module::getDone)).isTrue();
    assertThat(parsedXml.getSummary().getPassed()).isEqualTo(4);
    assertThat(parsedXml.getSummary().getFailed()).isEqualTo(0);

    // Session 4 after MCTS ran clears pending_tf_job_names.
    Path s4StoreDir =
        resultsDir
            .resolve("2026.01.01_00.01.00_0001")
            .resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    SessionRequestInfo s4Req =
        addModules(
            retryRequest(xtsRootDir, s3Dir, s4StoreDir)
                .setCommandLineArgs("retry --retry 2")
                .setRetrySessionIndex(2)
                .setIsXtsDynamicDownloadEnabled(true));
    ImmutableList<JobInfo> s4TfJobs = consoleJobCreator.createXtsTradefedTestJob(s4Req);
    consoleJobCreator.onMainJobsCreated(s4Req, s4TfJobs, ImmutableList.of());
    assertThat(
            IncrementalSessionMetadataUtil.readFromStoreDirIfPresent(s4StoreDir)
                .orElseThrow()
                .getPendingTfJobNamesList())
        .isEmpty();
  }

  private static SessionRequestInfo.Builder retryRequest(
      Path xtsRootDir, String parentDirName, Path storeDir) {
    return SessionRequestInfo.newBuilder()
        .setTestPlan("retry")
        .setCommandLineArgs("retry --retry 0")
        .setRetrySessionIndex(0)
        .setRetrySessionResultDirName(parentDirName)
        .setXtsType("cts")
        .setXtsRootDir(xtsRootDir.toString())
        .setIncrementalResultStoreDir(storeDir.toString());
  }

  private SessionRequestInfo addModules(SessionRequestInfo.Builder builder) throws Exception {
    sessionRequestHandlerUtil
        .getDeviceInfo(SessionRequestInfoUtil.buildAndValidate(builder))
        .ifPresent(builder::setDeviceInfo);
    return sessionRequestHandlerUtil.addXtsModuleInfo(
        SessionRequestInfoUtil.buildAndValidate(builder));
  }

  private Path prepareXtsRoot(List<String> tfModules, List<String> moblyModules) throws Exception {
    Path xtsRootDir = folder.newFolder("xts_root").toPath();
    Path toolsDir = XtsDirUtil.getXtsToolsDir(xtsRootDir, "cts");
    Files.createDirectories(toolsDir);
    Path tfJar = toolsDir.resolve("cts-tradefed.jar");
    try (ZipOutputStream zipOut = new ZipOutputStream(new FileOutputStream(tfJar.toFile()))) {
      zipOut.putNextEntry(new ZipEntry("config/cts.xml"));
      zipOut.write(
          ("<configuration>"
                  + "<test class=\"com.android.compatibility.common.tradefed.testtype.suite."
                  + "CompatibilityTestSuite\" />"
                  + "</configuration>")
              .getBytes(UTF_8));
      zipOut.closeEntry();
    }

    Path testCasesDir = XtsDirUtil.getXtsTestCasesDir(xtsRootDir, "cts");
    Files.createDirectories(testCasesDir);
    for (String module : tfModules) {
      Files.writeString(
          testCasesDir.resolve(module + ".config"),
          "<configuration><option name=\"test-suite-tag\" value=\"cts\" /></configuration>");
    }
    for (String moblyModule : moblyModules) {
      Path modDir = Files.createDirectories(testCasesDir.resolve(moblyModule));
      Files.writeString(modDir.resolve("hello-world-test"), "");
      Files.writeString(
          modDir.resolve(moblyModule + ".configv2"),
          "<configuration description=\"Mobly Test\">"
              + "<device name=\"AndroidRealDevice\"></device>"
              + "<option name=\"mobly_pkg\" key=\"file\" value=\"hello-world-test\" />"
              + "<option name=\"certification_suite_type\" value=\"cts\" />"
              + "<test class=\"MoblyAospTest\" />"
              + "</configuration>");
    }
    Files.createDirectories(XtsDirUtil.getXtsResultsDir(xtsRootDir, "cts"));
    Files.createDirectories(XtsDirUtil.getXtsLogsDir(xtsRootDir, "cts"));
    return xtsRootDir;
  }

  private static SubPlan loadTfSubPlan(ImmutableList<JobInfo> tfJobs) throws Exception {
    return SessionHandlerHelper.loadSubPlan(
        new File(getTradefedParam(tfJobs.get(0), "subplan_xml")));
  }

  private static String getTradefedParam(JobInfo job, String key) {
    return job.scopedSpecs().getAll().values().stream()
        .filter(obj -> obj.has(key))
        .map(obj -> obj.get(key).getAsString())
        .findFirst()
        .orElseThrow();
  }

  /** Processes the session result as at session end, into the parent of the request's store dir. */
  @CanIgnoreReturnValue
  private Result processResult(SessionRequestInfo request, ImmutableList<JobInfo> jobs)
      throws Exception {
    Path resultDir = Path.of(request.getIncrementalResultStoreDir()).getParent();
    Path logsDir = XtsDirUtil.getXtsLogsDir(Path.of(request.getXtsRootDir()), "cts");
    return sessionResultHandlerUtil
        .processResult(
            resultDir,
            logsDir.resolve(resultDir.getFileName()),
            /* latestResultLink= */ null,
            /* latestLogLink= */ null,
            jobs,
            request)
        .orElseThrow();
  }

  private static void writePassedMoblyResult(JobInfo moblyJob) throws Exception {
    Path genDir = Files.createDirectories(Path.of(moblyJob.tests().getOnly().getGenFileDir()));
    Files.writeString(
        genDir.resolve("mobly_run_result_attributes.textproto"),
        """
        attribute { key: "suite_plan" value: "cts" }
        attribute { key: "devices" value: "dev-1" }
        """);
    Files.writeString(
        genDir.resolve("test_summary.yaml"),
        """
        ---
        Begin Time: 100
        End Time: 200
        Result: PASS
        Test Class: MoblyPendingTest
        Test Name: testM
        Type: Record
        ---
        Error: 0
        Executed: 1
        Failed: 0
        Passed: 1
        Requested: 1
        Skipped: 0
        Type: Summary
        """);
    markJobCompleted(moblyJob);
  }

  private static void markJobCompleted(JobInfo jobInfo) {
    TestInfo test = jobInfo.tests().getOnly();
    test.resultWithCause().setPass();
    jobInfo.resultWithCause().setPass();
  }
}
