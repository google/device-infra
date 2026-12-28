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

package com.google.devtools.mobileharness.infra.ats.console.controller.sessionplugin;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.truth.Truth.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.api.model.error.BasicErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.proto.Test.TestResult;
import com.google.devtools.mobileharness.infra.ats.common.LocalDeviceUtil;
import com.google.devtools.mobileharness.infra.ats.common.SessionHandlerHelper;
import com.google.devtools.mobileharness.infra.ats.common.SessionRequestHandlerUtil;
import com.google.devtools.mobileharness.infra.ats.common.SessionResultHandlerUtil;
import com.google.devtools.mobileharness.infra.ats.common.jobcreator.XtsJobCreator;
import com.google.devtools.mobileharness.infra.ats.common.proto.SessionRequestInfo;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.RetryType;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.ShardingMode;
import com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto.DeviceType;
import com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto.RunCommand;
import com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto.RunCommandState;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalSessionMetadataUtil;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata.PlannedModule;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportCreator;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportMerger;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportMerger.ParseResult;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportParser;
import com.google.devtools.mobileharness.infra.ats.console.util.verifier.VerifierResultHelper;
import com.google.devtools.mobileharness.infra.client.api.controller.device.DeviceQuerier;
import com.google.devtools.mobileharness.infra.client.longrunningservice.Annotations.SessionGenDir;
import com.google.devtools.mobileharness.infra.client.longrunningservice.Annotations.SessionTempDir;
import com.google.devtools.mobileharness.infra.client.longrunningservice.model.SessionInfo;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsPropertyName.Job;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.PreviousResultLoader;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.flags.core.SetFlags;
import com.google.devtools.mobileharness.shared.util.runfiles.RunfilesUtil;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.Injector;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.JobLocator;
import com.google.wireless.qa.mobileharness.shared.model.job.JobSetting;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Timing;
import com.google.wireless.qa.mobileharness.shared.proto.Job.JobType;
import com.google.wireless.qa.mobileharness.shared.proto.Job.TestStatus;
import java.io.File;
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
public final class RunCommandHandlerTest {

  private static final String XTS_ROOT_DIR_NAME = "xts_root_dir";

  // For tradefed job
  private static final Path JOB_1_GEN_DIR =
      Path.of(
          RunfilesUtil.getRunfilesLocation(
              "javatests/com/google/devtools/mobileharness/infra/ats/console/controller/sessionplugin/testdata/runcommand/resultprocessing/job-1_gen/"));
  // For non-tradefed job
  private static final Path JOB_2_GEN_DIR =
      Path.of(
          RunfilesUtil.getRunfilesLocation(
              "javatests/com/google/devtools/mobileharness/infra/ats/console/controller/sessionplugin/testdata/runcommand/resultprocessing/job-2_gen/"));

  private final LocalFileUtil localFileUtil = new LocalFileUtil();

  @Rule public MockitoRule mockito = MockitoJUnit.rule();
  @Rule public TemporaryFolder folder = new TemporaryFolder();
  @Rule public final SetFlags flags = new SetFlags();

  @Bind @Mock private DeviceQuerier deviceQuerier;
  @Bind @Mock private CompatibilityReportMerger compatibilityReportMerger;
  @Bind @Mock private CompatibilityReportParser compatibilityReportParser;
  @Bind @Mock private CompatibilityReportCreator reportCreator;
  @Bind @SessionGenDir private Path sessionGenDir;
  @Bind @SessionTempDir private Path sessionTempDir;
  @Bind @Mock private SessionInfo sessionInfo;
  @Bind @Mock private XtsJobCreator xtsJobCreator;
  @Bind @Mock private PreviousResultLoader previousResultLoader;
  @Bind @Mock private VerifierResultHelper verifierResultHelper;
  @Bind @Mock private Sleeper sleeper;
  @Bind @Mock private LocalDeviceUtil localDeviceUtil;

  private RunCommandHandler runCommandHandler;
  @Inject private SessionRequestHandlerUtil sessionRequestHandlerUtil;
  private SessionResultHandlerUtil sessionResultHandlerUtil;

  @Before
  public void setUp() throws Exception {
    sessionGenDir = folder.newFolder("session_gen_dir").toPath();
    sessionTempDir = folder.newFolder("session_temp_dir").toPath();

    // Sets flags.
    File tmpDir = folder.newFolder("lab_server_tmp_dir");
    flags.set("tmp_dir_root", tmpDir.getAbsolutePath());

    Injector injector =
        Guice.createInjector(
            BoundFieldModule.of(this),
            new AbstractModule() {
              @Override
              protected void configure() {
                bind(Clock.class).toInstance(Clock.systemUTC());
              }
            });
    injector.injectMembers(this);

    // Disable sessionResultHandlerUtil.cleanUpJobGenDirs(...), or we will get "Permission denied"
    // when removing testdata files.
    sessionResultHandlerUtil = spy(injector.getInstance(SessionResultHandlerUtil.class));
    doNothing().when(sessionResultHandlerUtil).cleanUpJobGenDirs(any());

    when(sessionInfo.getSessionId()).thenReturn("session_id");

    when(compatibilityReportMerger.mergeResultBundles(anyList(), anyBoolean()))
        .thenReturn(ParseResult.of(Optional.empty(), Optional.empty()));

    runCommandHandler =
        new RunCommandHandler(
            localFileUtil,
            sessionRequestHandlerUtil,
            sessionResultHandlerUtil,
            sessionInfo,
            verifierResultHelper);
  }

  @Test
  public void generateSessionRequestInfo_success() throws Exception {
    RunCommand command =
        RunCommand.newBuilder()
            .setTestPlan("test")
            .setXtsRootDir("xts_root_dir")
            .setXtsType("cts")
            .setInitialState(RunCommandState.newBuilder().setCommandLineArgs("run cts xxx"))
            .addAllDeviceSerial(ImmutableList.of("device_1", "device_2"))
            .addAllModuleName(ImmutableList.of("module_1", "module_2"))
            .setHtmlInZip(true)
            .addAllIncludeFilter(ImmutableList.of("filter_1", "filter_2"))
            .addAllExcludeFilter(ImmutableList.of("exclude_filter_1", "exclude_filter_2"))
            .addAllModuleArg(ImmutableList.of("module:arg_1:value_1", "module:arg_2:value_2"))
            .addAllExtraArg(ImmutableList.of("arg1", "arg2"))
            .setTestName("test_name")
            .setShardCount(10)
            .setPythonPkgIndexUrl("python_pkg_index_url")
            .setRetrySessionIndex(1)
            .setRetryType("FAILED")
            .setSubPlanName("sub_plan_name")
            .setDeviceType(DeviceType.EMULATOR)
            .setMaxBatteryLevel(99)
            .setMinBatteryLevel(1)
            .setMaxBatteryTemperature(30)
            .setMinSdkLevel(32)
            .setMaxSdkLevel(35)
            .setEnableTokenSharding(true)
            .setBusinessLogicUrl("business_logic_url")
            .setShardingMode(ShardingMode.MODULE)
            .build();

    SessionRequestInfo sessionRequestInfo = runCommandHandler.generateSessionRequestInfo(command);

    assertThat(sessionRequestInfo.getSessionId()).isEqualTo("session_id");
    assertThat(sessionRequestInfo.getTestPlan()).isEqualTo("test");
    assertThat(sessionRequestInfo.getXtsRootDir()).isEqualTo("xts_root_dir");
    assertThat(sessionRequestInfo.getXtsType()).isEqualTo("cts");
    assertThat(sessionRequestInfo.getEnableModuleParameter()).isTrue();
    assertThat(sessionRequestInfo.getEnableModuleOptionalParameter()).isFalse();
    assertThat(sessionRequestInfo.getCommandLineArgs()).isEqualTo("run cts xxx");
    assertThat(sessionRequestInfo.getDeviceSerialsList()).containsExactly("device_1", "device_2");
    assertThat(sessionRequestInfo.getModuleNamesList()).containsExactly("module_1", "module_2");
    assertThat(sessionRequestInfo.getHtmlInZip()).isTrue();
    assertThat(sessionRequestInfo.getIncludeFiltersList()).containsExactly("filter_1", "filter_2");
    assertThat(sessionRequestInfo.getExcludeFiltersList())
        .containsExactly("exclude_filter_1", "exclude_filter_2");
    assertThat(sessionRequestInfo.getModuleArgsList())
        .containsExactly("module:arg_1:value_1", "module:arg_2:value_2");
    assertThat(sessionRequestInfo.getExtraArgsList()).containsExactly("arg1", "arg2");
    assertThat(
            sessionRequestInfo.hasTestName()
                ? Optional.of(sessionRequestInfo.getTestName())
                : Optional.empty())
        .hasValue("test_name");
    assertThat(
            sessionRequestInfo.hasShardCount()
                ? Optional.of(sessionRequestInfo.getShardCount())
                : Optional.empty())
        .hasValue(10);
    assertThat(
            sessionRequestInfo.hasPythonPkgIndexUrl()
                ? Optional.of(sessionRequestInfo.getPythonPkgIndexUrl())
                : Optional.empty())
        .hasValue("python_pkg_index_url");
    assertThat(
            sessionRequestInfo.hasRetrySessionIndex()
                ? Optional.of(sessionRequestInfo.getRetrySessionIndex())
                : Optional.empty())
        .hasValue(1);
    assertThat(
            sessionRequestInfo.hasRetryType()
                ? Optional.of(sessionRequestInfo.getRetryType())
                : Optional.empty())
        .hasValue(RetryType.FAILED);
    assertThat(
            sessionRequestInfo.hasSubPlanName()
                ? Optional.of(sessionRequestInfo.getSubPlanName())
                : Optional.empty())
        .hasValue("sub_plan_name");
    assertThat(
            sessionRequestInfo.hasDeviceType()
                ? Optional.of(sessionRequestInfo.getDeviceType())
                : Optional.empty())
        .hasValue(SessionRequestHandlerUtil.ANDROID_LOCAL_EMULATOR_TYPE);
    assertThat(
            sessionRequestInfo.hasMaxBatteryLevel()
                ? Optional.of(sessionRequestInfo.getMaxBatteryLevel())
                : Optional.empty())
        .hasValue(99);
    assertThat(
            sessionRequestInfo.hasMinBatteryLevel()
                ? Optional.of(sessionRequestInfo.getMinBatteryLevel())
                : Optional.empty())
        .hasValue(1);
    assertThat(
            sessionRequestInfo.hasMaxBatteryTemperature()
                ? Optional.of(sessionRequestInfo.getMaxBatteryTemperature())
                : Optional.empty())
        .hasValue(30);
    assertThat(
            sessionRequestInfo.hasMinSdkLevel()
                ? Optional.of(sessionRequestInfo.getMinSdkLevel())
                : Optional.empty())
        .hasValue(32);
    assertThat(
            sessionRequestInfo.hasMaxSdkLevel()
                ? Optional.of(sessionRequestInfo.getMaxSdkLevel())
                : Optional.empty())
        .hasValue(35);
    assertThat(sessionRequestInfo.getEnableTokenSharding()).isTrue();
    assertThat(
            sessionRequestInfo.hasBusinessLogicUrl()
                ? Optional.of(sessionRequestInfo.getBusinessLogicUrl())
                : Optional.empty())
        .hasValue("business_logic_url");
    assertThat(sessionRequestInfo.getShardingMode()).isEqualTo(ShardingMode.MODULE);
  }

  @Test
  public void generateSessionRequestInfo_defaultShardingMode_isRunner() throws Exception {
    RunCommand command =
        RunCommand.newBuilder().setXtsType("cts").setXtsRootDir("xts_root_dir").build();

    SessionRequestInfo sessionRequestInfo = runCommandHandler.generateSessionRequestInfo(command);

    assertThat(sessionRequestInfo.getShardingMode()).isEqualTo(ShardingMode.RUNNER);
  }

  @Test
  public void generateSessionRequestInfo_strictIncludeFilter() throws Exception {
    RunCommand command =
        RunCommand.newBuilder()
            .setXtsType("cts")
            .setXtsRootDir("xts_root_dir")
            .addAllStrictIncludeFilter(ImmutableList.of("strict_1", "strict_2"))
            .build();

    SessionRequestInfo sessionRequestInfo = runCommandHandler.generateSessionRequestInfo(command);

    assertThat(sessionRequestInfo.getStrictIncludeFiltersList())
        .containsExactly("strict_1", "strict_2");
  }

  @Test
  public void generateSessionRequestInfo_svrTestPlan_setsSessionScopedSubPlanName()
      throws Exception {
    when(sessionInfo.getSessionId()).thenReturn("session_abc_123");
    RunCommand command =
        RunCommand.newBuilder()
            .setTestPlan("cts-svr")
            .setXtsType("cts")
            .setXtsRootDir("xts_root_dir")
            .build();

    SessionRequestInfo sessionRequestInfo = runCommandHandler.generateSessionRequestInfo(command);

    assertThat(sessionRequestInfo.getSubPlanName()).isEqualTo("svr_session_abc_123");
  }

  private static ImmutableList<JobInfo> createJobInfos() throws MobileHarnessException {
    JobInfo tradefedJobInfo =
        JobInfo.newBuilder()
            .setLocator(new JobLocator("job_id", "job_name"))
            .setType(
                JobType.newBuilder()
                    .setDevice("AndroidRealDevice")
                    .setDriver("TradefedTest")
                    .build())
            .setSetting(
                JobSetting.newBuilder()
                    .setGenFileDir(JOB_1_GEN_DIR.toAbsolutePath().toString())
                    .build())
            .setTiming(new Timing())
            .build();
    tradefedJobInfo.properties().add(Job.IS_XTS_TF_JOB, "true");
    tradefedJobInfo.tests().add("1", "test_name");
    tradefedJobInfo
        .tests()
        .getOnly()
        .properties()
        .add(XtsConstants.TRADEFED_INVOCATION_DIR_NAME, "inv_123456");

    JobInfo nonTradefedJobInfo =
        JobInfo.newBuilder()
            .setLocator(new JobLocator("job_id_non_tf", "job_name_non_tf"))
            .setType(
                JobType.newBuilder()
                    .setDevice("AndroidRealDevice")
                    .setDriver("MoblyAospTest")
                    .build())
            .setSetting(
                JobSetting.newBuilder()
                    .setGenFileDir(JOB_2_GEN_DIR.toAbsolutePath().toString())
                    .build())
            .setTiming(new Timing())
            .build();
    nonTradefedJobInfo.properties().add(Job.IS_XTS_NON_TF_JOB, "true");
    nonTradefedJobInfo
        .properties()
        .add(SessionHandlerHelper.XTS_MODULE_NAME_PROP, "mobly_test_module_name");
    nonTradefedJobInfo.tests().add("2", "test_name");

    return ImmutableList.of(tradefedJobInfo, nonTradefedJobInfo);
  }

  private ImmutableList<String> listFilePathsForNames(Path dir) throws MobileHarnessException {
    return localFileUtil.listFilePaths(dir, /* recursively= */ false).stream()
        .map(f -> f.getFileName().toString())
        .collect(toImmutableList());
  }

  @Test
  public void handleResultProcessing_copyResultsAndLogsIntoXtsRootDir() throws Exception {
    File xtsRootDir = folder.newFolder(XTS_ROOT_DIR_NAME);
    // run cts
    RunCommand command =
        RunCommand.newBuilder()
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .build();

    when(sessionInfo.getAllJobs()).thenReturn(createJobInfos());
    when(sessionResultHandlerUtil.isSessionCompleted(anyList())).thenReturn(true);

    runCommandHandler.initialize(command);
    runCommandHandler.handleResultProcessing(
        command, RunCommandState.getDefaultInstance(), /* sessionCancelled= */ false);

    Path resultsDir = xtsRootDir.toPath().resolve("android-cts/results");
    Path logsDir = xtsRootDir.toPath().resolve("android-cts/logs");
    Path resultDir =
        localFileUtil.listDirs(resultsDir).stream()
            .filter(path -> !path.endsWith("latest"))
            .findFirst()
            .orElseThrow();
    Path logDir =
        localFileUtil.listDirs(logsDir).stream()
            .filter(path -> !path.endsWith("latest"))
            .findFirst()
            .orElseThrow();

    assertThat(resultDir.toFile().isDirectory()).isTrue();

    // Lists tradefed test result/log files
    assertThat(listFilePathsForNames(resultDir)).contains("invocation_summary.txt");
    assertThat(listFilePathsForNames(logDir.resolve("inv_123456")))
        .containsExactly("host_adb_log.txt");
    assertThat(listFilePathsForNames(logDir.resolve("inv_123456/TradefedTest_test_1")))
        .containsExactly("xts_tf_output.log", "command_history.txt");

    // Lists non-tradefed test result/log files
    assertThat(
            listFilePathsForNames(
                resultDir.resolve("non-tradefed_results/mobly_test_module_name_test_2")))
        .containsExactly(
            "ats_module_run_result.textproto",
            "device_build_fingerprint.txt",
            "mobly_run_build_attributes.textproto",
            "mobly_run_result_attributes.textproto",
            "test_summary.yaml");
    assertThat(
            listFilePathsForNames(
                logDir.resolve("non-tradefed_logs/mobly_test_module_name_test_2")))
        .containsExactly(
            "ats_module_run_result.textproto",
            "command_history.txt",
            "mobly_command_output.log",
            "device_build_fingerprint.txt",
            "mobly_run_build_attributes.textproto",
            "mobly_run_result_attributes.textproto");
    assertThat(
            listFilePathsForNames(
                logDir.resolve("non-tradefed_logs/mobly_test_module_name_test_2/raw_mobly_logs")))
        .containsExactly("test_summary.yaml");
  }

  @Test
  public void handleResultProcessing_retrySession() throws Exception {
    File xtsRootDir = folder.newFolder(XTS_ROOT_DIR_NAME);
    // run retry --retry 0
    RunCommand command =
        RunCommand.newBuilder()
            .setXtsType("cts")
            .setTestPlan("retry")
            .setRetrySessionIndex(0)
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .build();

    when(sessionInfo.getAllJobs()).thenReturn(createJobInfos());
    when(sessionResultHandlerUtil.isSessionCompleted(anyList())).thenReturn(true);

    Result previousResult = Result.getDefaultInstance();
    when(previousResultLoader.getPrevSessionResultDir(any(), anyInt(), any()))
        .thenReturn(Path.of("/path/to/prev_result_dir"));
    when(previousResultLoader.loadPreviousResult(any(), anyInt(), any()))
        .thenReturn(previousResult);

    runCommandHandler.initialize(command);
    runCommandHandler.handleResultProcessing(
        command, RunCommandState.getDefaultInstance(), /* sessionCancelled= */ false);

    Path resultsDir = xtsRootDir.toPath().resolve("android-cts/results");
    Path resultDir =
        localFileUtil.listDirs(resultsDir).stream()
            .filter(path -> !path.endsWith("latest"))
            .findFirst()
            .orElseThrow();

    assertThat(resultDir.toFile().isDirectory()).isTrue();
  }

  @Test
  public void initialize_setsXtsLogRootPathInSessionRequestInfo() throws Exception {
    File xtsRootDir = folder.newFolder("create_jobs_" + XTS_ROOT_DIR_NAME);
    RunCommand command =
        RunCommand.newBuilder()
            .setTestPlan("cts")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .build();

    runCommandHandler.initialize(command);

    Path xtsLogsDir = xtsRootDir.toPath().resolve("android-cts/logs");
    SessionRequestInfo sessionRequestInfo = runCommandHandler.getSessionRequestInfo();
    assertThat(Path.of(sessionRequestInfo.getXtsLogRootPath()).getParent()).isEqualTo(xtsLogsDir);
    assertThat(Path.of(sessionRequestInfo.getXtsLogRootPath()).getFileName().toString())
        .isNotEmpty();
  }

  @Test
  public void initialize_incrementalResultReportingEnabled_setsStoreDirUnderSessionResultDir()
      throws Exception {
    File xtsRootDir = folder.newFolder("incremental_" + XTS_ROOT_DIR_NAME);
    RunCommand command =
        RunCommand.newBuilder()
            .setTestPlan("cts")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .setEnableIncrementalResultReporting(true)
            .build();

    runCommandHandler.initialize(command);

    SessionRequestInfo sessionRequestInfo = runCommandHandler.getSessionRequestInfo();
    Path storeDir = Path.of(sessionRequestInfo.getIncrementalResultStoreDir());
    String timestampDirName =
        Path.of(sessionRequestInfo.getXtsLogRootPath()).getFileName().toString();
    assertThat(storeDir)
        .isEqualTo(
            xtsRootDir
                .toPath()
                .resolve("android-cts/results")
                .resolve(timestampDirName)
                .resolve("incremental"));
  }

  @Test
  public void initialize_incrementalResultReportingDisabled_doesNotSetStoreDir() throws Exception {
    File xtsRootDir = folder.newFolder("no_incremental_" + XTS_ROOT_DIR_NAME);
    RunCommand command =
        RunCommand.newBuilder()
            .setTestPlan("cts")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .build();

    runCommandHandler.initialize(command);

    assertThat(runCommandHandler.getSessionRequestInfo().hasIncrementalResultStoreDir()).isFalse();
  }

  @Test
  public void initialize_incrementalResultReportingForNonCts_doesNotSetStoreDir() throws Exception {
    File xtsRootDir = folder.newFolder("incremental_gts_" + XTS_ROOT_DIR_NAME);
    RunCommand command =
        RunCommand.newBuilder()
            .setTestPlan("gts")
            .setXtsType("gts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .setEnableIncrementalResultReporting(true)
            .build();

    runCommandHandler.initialize(command);

    assertThat(runCommandHandler.getSessionRequestInfo().hasIncrementalResultStoreDir()).isFalse();
  }

  @Test
  public void initialize_incrementalResultReportingWithModuleSharding_doesNotSetStoreDir()
      throws Exception {
    File xtsRootDir = folder.newFolder("incremental_module_sharding_" + XTS_ROOT_DIR_NAME);
    RunCommand command =
        RunCommand.newBuilder()
            .setTestPlan("cts")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .setShardingMode(ShardingMode.MODULE)
            .setEnableIncrementalResultReporting(true)
            .build();

    runCommandHandler.initialize(command);

    assertThat(runCommandHandler.getSessionRequestInfo().hasIncrementalResultStoreDir()).isFalse();
  }

  @Test
  public void initialize_incrementalResultReportingWithModuleShardingAndTestName_setsStoreDir()
      throws Exception {
    File xtsRootDir = folder.newFolder("incremental_module_sharding_test_" + XTS_ROOT_DIR_NAME);
    RunCommand command =
        RunCommand.newBuilder()
            .setTestPlan("cts")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .setShardingMode(ShardingMode.MODULE)
            .setTestName("testMethod")
            .setEnableIncrementalResultReporting(true)
            .build();

    runCommandHandler.initialize(command);

    assertThat(runCommandHandler.getSessionRequestInfo().hasIncrementalResultStoreDir()).isTrue();
  }

  @Test
  public void initialize_retryWithParentSessionMetadata_autoEnablesIncrementalReporting()
      throws Exception {
    File xtsRootDir = folder.newFolder("incremental_retry_auto_" + XTS_ROOT_DIR_NAME);
    Path parentMetadataPath =
        xtsRootDir
            .toPath()
            .resolve("android-cts/results/2026.01.01_00.00.00")
            .resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME)
            .resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME);
    Files.createDirectories(parentMetadataPath.getParent());
    Files.write(parentMetadataPath, new byte[0]);

    RunCommand command =
        RunCommand.newBuilder()
            .setTestPlan("retry")
            .setRetrySessionResultDirName("2026.01.01_00.00.00")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .setShardingMode(ShardingMode.MODULE)
            .build();

    runCommandHandler.initialize(command);

    SessionRequestInfo sessionRequestInfo = runCommandHandler.getSessionRequestInfo();
    assertThat(sessionRequestInfo.hasIncrementalResultStoreDir()).isTrue();
    String timestampDirName =
        Path.of(sessionRequestInfo.getXtsLogRootPath()).getFileName().toString();
    assertThat(Path.of(sessionRequestInfo.getIncrementalResultStoreDir()))
        .isEqualTo(
            xtsRootDir
                .toPath()
                .resolve("android-cts/results")
                .resolve(timestampDirName)
                .resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME));
  }

  @Test
  public void initialize_retryWithExplicitFlagWithoutParentSessionMetadata_doesNotSetStoreDir()
      throws Exception {
    File xtsRootDir = folder.newFolder("incremental_retry_no_meta_" + XTS_ROOT_DIR_NAME);
    Path parentResultDir = xtsRootDir.toPath().resolve("android-cts/results/2026.01.01_00.00.00");
    Files.createDirectories(parentResultDir.resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME));

    RunCommand command =
        RunCommand.newBuilder()
            .setTestPlan("retry")
            .setRetrySessionResultDirName("2026.01.01_00.00.00")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .setEnableIncrementalResultReporting(true)
            .build();

    runCommandHandler.initialize(command);

    assertThat(runCommandHandler.getSessionRequestInfo().hasIncrementalResultStoreDir()).isFalse();
  }

  @Test
  public void initialize_retryWithParentSessionMetadataAndTfRetry_doesNotSetStoreDir()
      throws Exception {
    flags.set("use_tf_retry", "true");
    File xtsRootDir = folder.newFolder("incremental_retry_tf_auto_" + XTS_ROOT_DIR_NAME);
    Path parentMetadataPath =
        xtsRootDir
            .toPath()
            .resolve("android-cts/results/2026.01.01_00.00.00")
            .resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME)
            .resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME);
    Files.createDirectories(parentMetadataPath.getParent());
    Files.write(parentMetadataPath, new byte[0]);

    RunCommand command =
        RunCommand.newBuilder()
            .setTestPlan("retry")
            .setRetrySessionResultDirName("2026.01.01_00.00.00")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .build();

    runCommandHandler.initialize(command);

    assertThat(runCommandHandler.getSessionRequestInfo().hasIncrementalResultStoreDir()).isFalse();
  }

  @Test
  public void handleNonTradefedJobEnd_callsSessionResultHandlerUtil() throws Exception {
    JobInfo jobInfo = mock(JobInfo.class);
    doNothing().when(sessionResultHandlerUtil).handleNonTradefedJobEnd(jobInfo);

    runCommandHandler.handleNonTradefedJobEnd(jobInfo);

    verify(sessionResultHandlerUtil).handleNonTradefedJobEnd(jobInfo);
  }

  @Test
  public void handleResultProcessing_incrementalCompleted_writesSessionEndMarker()
      throws Exception {
    IncrementalRun run =
        initializeIncrementalRun(
            IncrementalSessionMetadata.newBuilder()
                .addExpectedTfJobNames(XtsConstants.STATIC_XTS_JOB_NAME)
                .addExpectedNonTfModules(PlannedModule.newBuilder().setName("MoblyErrorMod"))
                .build());
    Files.createDirectories(run.storeDir().resolve(XtsConstants.STATIC_XTS_JOB_NAME));
    Files.write(
        run.storeDir()
            .resolve(XtsConstants.STATIC_XTS_JOB_NAME)
            .resolve(XtsConstants.INCREMENTAL_INVOCATION_FILE_NAME),
        new byte[] {1});

    JobInfo tfJob = createEndedTfJob(XtsConstants.STATIC_XTS_JOB_NAME, TestResult.PASS);
    // Mobly ERROR must not suppress session_end.pb once the job ended.
    JobInfo nonTfJob = createEndedNonTfJob("MoblyErrorMod", TestResult.ERROR);
    when(sessionInfo.getAllJobs()).thenReturn(ImmutableList.of(tfJob, nonTfJob));

    runCommandHandler.handleResultProcessing(
        run.command(), RunCommandState.getDefaultInstance(), /* sessionCancelled= */ false);

    assertThat(Files.isRegularFile(run.sessionEndPath())).isTrue();
  }

  @Test
  public void handleResultProcessing_emptyPlanPassTfJobWithoutInvocationPb_writesSessionEndMarker()
      throws Exception {
    IncrementalRun run =
        initializeIncrementalRun(
            IncrementalSessionMetadata.newBuilder()
                .addExpectedTfJobNames(XtsConstants.STATIC_XTS_JOB_NAME)
                .build());
    when(sessionInfo.getAllJobs())
        .thenReturn(
            ImmutableList.of(createEndedTfJob(XtsConstants.STATIC_XTS_JOB_NAME, TestResult.PASS)));

    runCommandHandler.handleResultProcessing(
        run.command(), RunCommandState.getDefaultInstance(), /* sessionCancelled= */ false);

    assertThat(Files.isRegularFile(run.sessionEndPath())).isTrue();
  }

  @Test
  public void handleResultProcessing_cancelledSession_doesNotWriteSessionEndMarker()
      throws Exception {
    IncrementalRun run =
        initializeIncrementalRun(
            IncrementalSessionMetadata.newBuilder()
                .addExpectedTfJobNames(XtsConstants.STATIC_XTS_JOB_NAME)
                .build());
    when(sessionInfo.getAllJobs())
        .thenReturn(
            ImmutableList.of(createEndedTfJob(XtsConstants.STATIC_XTS_JOB_NAME, TestResult.PASS)));

    runCommandHandler.handleResultProcessing(
        run.command(), RunCommandState.getDefaultInstance(), /* sessionCancelled= */ true);

    assertThat(Files.exists(run.sessionEndPath())).isFalse();
  }

  @Test
  public void handleResultProcessing_missingScheduledJob_doesNotWriteSessionEndMarker()
      throws Exception {
    IncrementalRun run =
        initializeIncrementalRun(
            IncrementalSessionMetadata.newBuilder()
                .addExpectedTfJobNames(XtsConstants.STATIC_XTS_JOB_NAME)
                .addExpectedTfJobNames(XtsConstants.DYNAMIC_MCTS_JOB_NAME)
                .build());
    when(sessionInfo.getAllJobs())
        .thenReturn(
            ImmutableList.of(createEndedTfJob(XtsConstants.STATIC_XTS_JOB_NAME, TestResult.PASS)));

    runCommandHandler.handleResultProcessing(
        run.command(), RunCommandState.getDefaultInstance(), /* sessionCancelled= */ false);

    assertThat(Files.exists(run.sessionEndPath())).isFalse();
  }

  @Test
  public void handleResultProcessing_missingScheduledMoblyJob_doesNotWriteSessionEndMarker()
      throws Exception {
    IncrementalRun run =
        initializeIncrementalRun(
            IncrementalSessionMetadata.newBuilder()
                .addExpectedTfJobNames(XtsConstants.STATIC_XTS_JOB_NAME)
                .addExpectedNonTfModules(PlannedModule.newBuilder().setName("MoblyNotStarted"))
                .build());
    when(sessionInfo.getAllJobs())
        .thenReturn(
            ImmutableList.of(createEndedTfJob(XtsConstants.STATIC_XTS_JOB_NAME, TestResult.PASS)));

    runCommandHandler.handleResultProcessing(
        run.command(), RunCommandState.getDefaultInstance(), /* sessionCancelled= */ false);

    assertThat(Files.exists(run.sessionEndPath())).isFalse();
  }

  @Test
  public void handleResultProcessing_runningMoblyJob_doesNotWriteSessionEndMarker()
      throws Exception {
    IncrementalRun run =
        initializeIncrementalRun(
            IncrementalSessionMetadata.newBuilder()
                .addExpectedNonTfModules(PlannedModule.newBuilder().setName("MoblyRunning"))
                .build());
    JobInfo moblyJob = createEndedNonTfJob("MoblyRunning", TestResult.PASS);
    moblyJob.status().set(TestStatus.RUNNING);
    when(sessionInfo.getAllJobs()).thenReturn(ImmutableList.of(moblyJob));

    runCommandHandler.handleResultProcessing(
        run.command(), RunCommandState.getDefaultInstance(), /* sessionCancelled= */ false);

    assertThat(Files.exists(run.sessionEndPath())).isFalse();
  }

  @Test
  public void
      handleResultProcessing_uncompletedTfJobWithoutInvocationPb_doesNotWriteSessionEndMarker()
          throws Exception {
    IncrementalRun run =
        initializeIncrementalRun(
            IncrementalSessionMetadata.newBuilder()
                .addExpectedTfJobNames(XtsConstants.STATIC_XTS_JOB_NAME)
                .build());
    when(sessionInfo.getAllJobs())
        .thenReturn(
            ImmutableList.of(createEndedTfJob(XtsConstants.STATIC_XTS_JOB_NAME, TestResult.ERROR)));

    runCommandHandler.handleResultProcessing(
        run.command(), RunCommandState.getDefaultInstance(), /* sessionCancelled= */ false);

    assertThat(Files.exists(run.sessionEndPath())).isFalse();
  }

  private record IncrementalRun(RunCommand command, Path storeDir) {
    Path sessionEndPath() {
      return storeDir.resolve(XtsConstants.INCREMENTAL_SESSION_END_FILE_NAME);
    }
  }

  private IncrementalRun initializeIncrementalRun(IncrementalSessionMetadata metadata)
      throws Exception {
    File xtsRootDir = folder.newFolder(XTS_ROOT_DIR_NAME);
    RunCommand command =
        RunCommand.newBuilder()
            .setTestPlan("cts")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .setEnableIncrementalResultReporting(true)
            .build();
    runCommandHandler.initialize(command);
    Path storeDir =
        Path.of(runCommandHandler.getSessionRequestInfo().getIncrementalResultStoreDir());
    IncrementalSessionMetadataUtil.writeIfAbsent(
        metadata, storeDir.resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME));
    return new IncrementalRun(command, storeDir);
  }

  private JobInfo createEndedTfJob(String xtsJobName, TestResult testResult) throws Exception {
    return createEndedJob(
        "tf_" + xtsJobName,
        "TradefedTest",
        Job.IS_XTS_TF_JOB,
        XtsConstants.XTS_JOB_NAME,
        xtsJobName,
        testResult);
  }

  private JobInfo createEndedNonTfJob(String moduleName, TestResult testResult) throws Exception {
    return createEndedJob(
        "nontf_" + moduleName,
        "MoblyAospTest",
        Job.IS_XTS_NON_TF_JOB,
        SessionHandlerHelper.XTS_MODULE_NAME_PROP,
        moduleName,
        testResult);
  }

  private JobInfo createEndedJob(
      String jobId,
      String driver,
      Job jobFlagProp,
      String idProp,
      String idValue,
      TestResult testResult)
      throws Exception {
    File genDir = folder.newFolder("gen_" + jobId);
    JobInfo jobInfo =
        JobInfo.newBuilder()
            .setLocator(new JobLocator(jobId, jobId))
            .setType(JobType.newBuilder().setDevice("AndroidRealDevice").setDriver(driver).build())
            .setSetting(JobSetting.newBuilder().setGenFileDir(genDir.getAbsolutePath()).build())
            .setTiming(new Timing())
            .build();
    jobInfo.status().set(TestStatus.DONE);
    jobInfo.properties().add(jobFlagProp, "true");
    jobInfo.properties().add(idProp, idValue);
    jobInfo.tests().add("test_" + jobId, "test_name");
    var test = jobInfo.tests().getOnly();
    if (testResult == TestResult.PASS) {
      test.resultWithCause().setPass();
    } else {
      test.resultWithCause()
          .setNonPassing(
              testResult,
              new MobileHarnessException(
                  BasicErrorId.USER_PLUGIN_ERROR, "Test error " + testResult));
    }
    return jobInfo;
  }
}
