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

package com.google.devtools.mobileharness.infra.ats.common;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;
import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalStoreTestHelper.writeSessionMetadata;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMap;
import com.google.common.util.concurrent.ListeningExecutorService;
import com.google.devtools.mobileharness.api.model.error.ExtErrorId;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.job.out.Result.ResultTypeWithCause;
import com.google.devtools.mobileharness.api.model.proto.Test.TestResult;
import com.google.devtools.mobileharness.infra.ats.common.proto.SessionRequestInfo;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalResultConverter;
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
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Summary;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.TestCase;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportCreator;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportFormat;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportMerger;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportMerger.ParseResult;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportMerger.TradefedResultBundle;
import com.google.devtools.mobileharness.infra.ats.console.result.report.MoblyReportParser.MoblyReportInfo;
import com.google.devtools.mobileharness.infra.ats.console.result.xml.XmlConstants;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.TestRecordProto.TestStatus;
import com.google.devtools.mobileharness.infra.client.longrunningservice.model.SessionInfo;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.ConfigurationProto.Configuration;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.ConfigurationProto.ConfigurationDescriptor;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.ConfigurationProto.ConfigurationDescriptorMetadata;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.ConfigurationProto.ConfigurationMetadata;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsPropertyName.Job;
import com.google.devtools.mobileharness.platform.android.xts.suite.SuiteCommon;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.PreviousResultLoader;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.RetryReportMerger;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.RetryReportMerger.MergedResult;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.flags.core.SetFlags;
import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.Provides;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfos;
import com.google.wireless.qa.mobileharness.shared.model.job.TestLocator;
import com.google.wireless.qa.mobileharness.shared.model.job.in.Params;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Properties;
import com.google.wireless.qa.mobileharness.shared.proto.Job.JobType;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.annotation.Nullable;
import javax.inject.Inject;
import javax.xml.stream.XMLInputFactory;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.ArgumentCaptor;
import org.mockito.Captor;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class SessionResultHandlerUtilTest {
  @Rule public MockitoRule mockito = MockitoJUnit.rule();
  @Rule public final SetFlags flags = new SetFlags();

  @Rule public TemporaryFolder folder = new TemporaryFolder();

  @Bind @Mock CompatibilityReportMerger compatibilityReportMerger;
  @Bind @Mock CompatibilityReportCreator reportCreator;
  @Bind @Mock RetryReportMerger retryReportMerger;
  @Bind @Mock PreviousResultLoader previousResultLoader;
  @Bind @Mock SessionInfo sessionInfo;
  @Bind @Mock IncrementalResultConverter incrementalResultConverter;
  @Bind @Spy LocalFileUtil localFileUtil = new LocalFileUtil();

  @Mock private JobInfo jobInfo;
  @Mock private TestInfo testInfo;
  @Mock private TestLocator testLocator;
  @Mock private Properties jobProperties;
  @Mock private Properties testProperties;
  @Captor private ArgumentCaptor<List<Result>> reportListCaptor;
  @Captor private ArgumentCaptor<Map<String, String>> reportPropsCaptor;

  private final JobType jobType =
      JobType.newBuilder().setDevice("AndroidRealDevice").setDriver("TradefedTest").build();
  @Inject private SessionResultHandlerUtil sessionResultHandlerUtil;

  @Before
  public void setup() {
    when(testInfo.jobInfo()).thenReturn(jobInfo);
    when(testInfo.locator()).thenReturn(testLocator);
    when(testInfo.properties()).thenReturn(testProperties);
    when(jobInfo.properties()).thenReturn(jobProperties);
    when(jobInfo.type()).thenReturn(jobType);
    when(testLocator.getId()).thenReturn("test_id");
    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
  }

  @Test
  public void copyRetryFiles_success() throws Exception {
    Path oldDir = folder.newFolder("old_dir").toPath();
    Path newDir = folder.newFolder("new_dir").toPath();
    oldDir.resolve("file1.txt").toFile().createNewFile();
    oldDir.resolve("file2.txt").toFile().createNewFile();
    oldDir.resolve("dir1").toFile().mkdir();
    oldDir.resolve("dir1").resolve("file3.txt").toFile().createNewFile();
    oldDir.resolve("dir1").resolve("file4.txt").toFile().createNewFile();
    oldDir.resolve("dir2").toFile().mkdir();
    oldDir.resolve("dir2").resolve("file5.txt").toFile().createNewFile();
    oldDir.resolve("module_reports").toFile().mkdir();

    newDir.resolve("file1.txt").toFile().createNewFile();
    newDir.resolve("dir1").toFile().mkdir();
    newDir.resolve("dir1").resolve("file3.txt").toFile().createNewFile();
    newDir.resolve("dir2").toFile().mkdir();
    newDir.resolve("dir2").resolve("file5.txt").toFile().createNewFile();

    sessionResultHandlerUtil.copyRetryFiles(oldDir.toString(), newDir.toString());
    assertThat(newDir.resolve("file1.txt").toFile().exists()).isTrue();
    assertThat(newDir.resolve("file2.txt").toFile().exists()).isTrue();
    assertThat(newDir.resolve("dir1").toFile().exists()).isTrue();
    assertThat(newDir.resolve("dir1").resolve("file3.txt").toFile().exists()).isTrue();
    assertThat(newDir.resolve("dir1").resolve("file4.txt").toFile().exists()).isTrue();
    assertThat(newDir.resolve("dir2").toFile().exists()).isTrue();
    assertThat(newDir.resolve("dir2").resolve("file5.txt").toFile().exists()).isTrue();
    // The "module_reports" directory is not copied.
    assertThat(newDir.resolve("module_reports").toFile().exists()).isFalse();
  }

  @Test
  public void copyRetryFiles_skipsIncrementalResultStore() throws Exception {
    Path oldDir = folder.newFolder("old_incremental_dir").toPath();
    Path newDir = folder.newFolder("new_incremental_dir").toPath();
    oldDir.resolve("incremental").toFile().mkdir();
    oldDir.resolve("incremental").resolve("complete.pb").toFile().createNewFile();

    sessionResultHandlerUtil.copyRetryFiles(oldDir.toString(), newDir.toString());

    assertThat(newDir.resolve("incremental").toFile().exists()).isFalse();
  }

  @Test
  public void copyRetryFiles_mergesExistingReportLogFiles() throws Exception {
    Path oldDir = folder.newFolder("old_dir_report_log").toPath();
    Path newDir = folder.newFolder("new_dir_report_log").toPath();
    Path oldReportLogDir = oldDir.resolve("report-log-files");
    Path newReportLogDir = newDir.resolve("report-log-files");
    oldReportLogDir.toFile().mkdirs();
    newReportLogDir.toFile().mkdirs();
    String unretriedModuleContent = "{\"stream\": [{\"v\": 1}]}";
    localFileUtil.writeToFile(
        oldReportLogDir.resolve("UnretriedModule.reportlog.json").toString(),
        unretriedModuleContent);
    localFileUtil.writeToFile(
        oldReportLogDir.resolve("RetriedModule.reportlog.json").toString(),
        "{\"test_classes\": [{\"key\": \"OldClass\", \"value\": {\"v\": 1}}, {\"key\":"
            + " \"RetriedClass\", \"value\": {\"v\": 1}}], \"wifi_chipset\": \"WCN7861\"}");
    localFileUtil.writeToFile(
        newReportLogDir.resolve("RetriedModule.reportlog.json").toString(),
        "{\"test_classes\": [{\"key\": \"RetriedClass\", \"value\": {\"v\": 2}}],"
            + " \"wifi_chipset\": \"NA\"}");

    sessionResultHandlerUtil.copyRetryFiles(oldDir.toString(), newDir.toString());

    assertThat(localFileUtil.readFile(newReportLogDir.resolve("UnretriedModule.reportlog.json")))
        .isEqualTo(unretriedModuleContent);
    assertThat(localFileUtil.readFile(newReportLogDir.resolve("RetriedModule.reportlog.json")))
        .isEqualTo(
            """
            {
              "test_classes": [
                {
                  "key": "OldClass",
                  "value": {
                    "v": 1
                  }
                },
                {
                  "key": "RetriedClass",
                  "value": {
                    "v": 2
                  }
                }
              ],
              "wifi_chipset": "NA"
            }\
            """);
  }

  @Test
  public void cleanUpLabGenFileDir_success() throws Exception {
    flags.set("ats_storage_path", "/tmp/ats_storage_path");
    doReturn(true).when(localFileUtil).isDirExist(eq("/tmp/ats_storage_path/genfiles/test_id"));
    // when(localFileUtil.isFileExist(eq("/tmp/ats_storage_path/genfiles/test_id"))).thenReturn(true);
    doNothing().when(localFileUtil).removeFileOrDir(anyString());
    sessionResultHandlerUtil.cleanUpLabGenFileDir(testInfo);
    verify(localFileUtil).removeFileOrDir("/tmp/ats_storage_path/genfiles/test_id");
  }

  @Test
  public void getTradefedInvocationLogDir_withInvocationDirNameProperty() throws Exception {
    when(testProperties.has(XtsConstants.TRADEFED_INVOCATION_DIR_NAME)).thenReturn(true);
    when(testProperties.get(XtsConstants.TRADEFED_INVOCATION_DIR_NAME)).thenReturn("inv_123");
    Path logRootDir = folder.getRoot().toPath();

    Path result = sessionResultHandlerUtil.getTradefedInvocationLogDir(testInfo, logRootDir);

    assertThat(result.toString())
        .isEqualTo(logRootDir.resolve("inv_123/TradefedTest_test_test_id").toString());
  }

  @Test
  public void getTradefedInvocationLogDir_withoutInvocationDirNameProperty() throws Exception {
    when(testProperties.has(XtsConstants.TRADEFED_INVOCATION_DIR_NAME)).thenReturn(false);
    when(jobProperties.getOptional(XtsConstants.XTS_JOB_NAME)).thenReturn(Optional.empty());
    Path logRootDir = folder.getRoot().toPath();

    Path result = sessionResultHandlerUtil.getTradefedInvocationLogDir(testInfo, logRootDir);

    assertThat(result.toString())
        .isEqualTo(logRootDir.resolve("inv_test_id/TradefedTest_test_test_id").toString());
  }

  @Test
  public void getTradefedInvocationLogDir_withXtsJobNameProperty() throws Exception {
    when(testProperties.has(XtsConstants.TRADEFED_INVOCATION_DIR_NAME)).thenReturn(false);
    when(jobProperties.getOptional(XtsConstants.XTS_JOB_NAME)).thenReturn(Optional.of("MCTS"));
    Path logRootDir = folder.getRoot().toPath();

    Path result = sessionResultHandlerUtil.getTradefedInvocationLogDir(testInfo, logRootDir);

    assertThat(result.toString())
        .isEqualTo(logRootDir.resolve("inv_mcts_test_id/TradefedTest_test_test_id").toString());
  }

  @Test
  public void preprocessReport_withFailureLevels() throws Exception {
    Configuration module1Config = createModuleConfigWithFailureLevel("module1", Optional.empty());
    Configuration module2Config =
        createModuleConfigWithFailureLevel("module2", Optional.of("PASSED"));
    Configuration module3Config =
        createModuleConfigWithFailureLevel("module3", Optional.of("WARNING"));
    Configuration module4Config =
        createModuleConfigWithFailureLevel("module4", Optional.of("FAILURE"));
    Configuration module5Config =
        createModuleConfigWithFailureLevel("module5", Optional.of("IGNORED"));
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("testPlan")
                .setCommandLineArgs("commandLineArgs")
                .setXtsRootDir("xtsRootDir")
                .setXtsType("xtsType")
                .putAllExpandedModules(
                    ImmutableMap.of(
                        "module1",
                        module1Config,
                        "module2",
                        module2Config,
                        "module3",
                        module3Config,
                        "module4",
                        module4Config,
                        "module5",
                        module5Config)));

    Module.Builder defaultModuleBuilder =
        Module.newBuilder()
            .setPassed(1)
            .setFailedTests(2)
            .addTestCase(
                TestCase.newBuilder()
                    .addTest(ReportProto.Test.newBuilder().setName("test1").setResult("pass"))
                    .addTest(ReportProto.Test.newBuilder().setName("test2").setResult("fail")))
            .addTestCase(
                TestCase.newBuilder()
                    .addTest(ReportProto.Test.newBuilder().setName("test3").setResult("fail")));
    Result originalReport =
        Result.newBuilder()
            .addModuleInfo(defaultModuleBuilder.setName("module1").build())
            .addModuleInfo(defaultModuleBuilder.setName("module2").build())
            .addModuleInfo(defaultModuleBuilder.setName("module3").build())
            .addModuleInfo(defaultModuleBuilder.setName("module4").build())
            .addModuleInfo(defaultModuleBuilder.setName("module5").build())
            .setSummary(Summary.newBuilder().setPassed(5).setFailed(10).setWarning(0))
            .build();

    Result userfacingReport =
        sessionResultHandlerUtil.preprocessReport(originalReport, sessionRequestInfo);

    assertModuleResultAfterFormat(
        userfacingReport.getModuleInfo(0), "module1", 1, 2, 0, "fail", "fail");
    assertModuleResultAfterFormat(
        userfacingReport.getModuleInfo(1), "module2", 3, 0, 0, "pass", "pass");
    assertModuleResultAfterFormat(
        userfacingReport.getModuleInfo(2), "module3", 1, 0, 2, "warning", "warning");
    assertModuleResultAfterFormat(
        userfacingReport.getModuleInfo(3), "module4", 1, 2, 0, "fail", "fail");
    assertModuleResultAfterFormat(
        userfacingReport.getModuleInfo(4), "module5", 1, 0, 0, "IGNORED", "IGNORED");

    assertThat(userfacingReport.getSummary().getPassed()).isEqualTo(7);
    assertThat(userfacingReport.getSummary().getFailed()).isEqualTo(4);
    assertThat(userfacingReport.getSummary().getWarning()).isEqualTo(2);
  }

  @Test
  public void preprocessReport_withWarningForApproval() throws Exception {
    Configuration module1Config = createModuleConfigWithFailureLevel("module1", Optional.empty());
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("testPlan")
                .setCommandLineArgs("commandLineArgs")
                .setXtsRootDir("xtsRootDir")
                .setXtsType("xtsType")
                .putAllExpandedModules(ImmutableMap.of("module1", module1Config)));

    Module module =
        Module.newBuilder()
            .setName("module1")
            .setPassed(1)
            .setFailedTests(2)
            .setWarningTests(0)
            .addTestCase(
                TestCase.newBuilder()
                    .addTest(ReportProto.Test.newBuilder().setName("test1").setResult("pass"))
                    .addTest(
                        ReportProto.Test.newBuilder()
                            .setName("test2")
                            .setResult("fail")
                            .addMetric(
                                Metric.newBuilder()
                                    .setKey(
                                        CompatibilityReportFormat.WARNING_FOR_APPROVAL_METRIC_KEY)
                                    .build())))
            .addTestCase(
                TestCase.newBuilder()
                    .addTest(ReportProto.Test.newBuilder().setName("test3").setResult("fail")))
            .build();

    Result originalReport =
        Result.newBuilder()
            .addModuleInfo(module)
            .setSummary(Summary.newBuilder().setPassed(1).setFailed(2).setWarning(0))
            .build();

    Result userfacingReport =
        sessionResultHandlerUtil.preprocessReport(originalReport, sessionRequestInfo);

    assertModuleResultAfterFormat(
        userfacingReport.getModuleInfo(0), "module1", 1, 1, 1, "warning", "fail");

    assertThat(userfacingReport.getSummary().getPassed()).isEqualTo(1);
    assertThat(userfacingReport.getSummary().getFailed()).isEqualTo(1);
    assertThat(userfacingReport.getSummary().getWarning()).isEqualTo(1);
  }

  private Configuration createModuleConfigWithFailureLevel(
      String moduleName, Optional<String> failureLevel) {
    Configuration.Builder builder =
        Configuration.newBuilder()
            .setMetadata(ConfigurationMetadata.newBuilder().setXtsModule(moduleName));
    failureLevel.ifPresent(level ->
        builder.setConfigDescriptor(
            ConfigurationDescriptor.newBuilder()
                .putMetadata(
                    "failure_level",
                    ConfigurationDescriptorMetadata.newBuilder().addValue(level).build())));
    return builder.build();
  }

  private void assertModuleResultAfterFormat(
      Module moduleInfo,
      String expectedModuleName,
      int expectedPassed,
      int expectedFailed,
      int expectedWarning,
      String expectedTest2Result,
      String expectedTest3Result) {
    assertThat(moduleInfo.getName()).isEqualTo(expectedModuleName);
    assertThat(moduleInfo.getPassed()).isEqualTo(expectedPassed);
    assertThat(moduleInfo.getFailedTests()).isEqualTo(expectedFailed);
    assertThat(moduleInfo.getWarningTests()).isEqualTo(expectedWarning);
    assertThat(moduleInfo.getTestCase(0).getTest(1).getResult()).isEqualTo(expectedTest2Result);
    assertThat(moduleInfo.getTestCase(1).getTest(0).getResult()).isEqualTo(expectedTest3Result);
  }

  @Test
  public void getExpandedNonTfModuleId_withAbi_withoutParameter() {
    when(jobProperties.getOptional(SessionHandlerHelper.XTS_MODULE_NAME_PROP))
        .thenReturn(Optional.of("module_name"));
    when(jobProperties.get(SessionHandlerHelper.XTS_MODULE_ABI_PROP)).thenReturn("x86_64");
    when(jobProperties.get(SessionHandlerHelper.XTS_MODULE_PARAMETER_PROP)).thenReturn("");

    String result = SessionResultHandlerUtil.getExpandedNonTfModuleId(jobInfo);

    assertThat(result).isEqualTo("x86_64 module_name");
  }

  @Test
  public void getExpandedNonTfModuleId_withoutAbi_withParameter() {
    when(jobProperties.getOptional(SessionHandlerHelper.XTS_MODULE_NAME_PROP))
        .thenReturn(Optional.of("module_name"));
    when(jobProperties.get(SessionHandlerHelper.XTS_MODULE_ABI_PROP)).thenReturn("");
    when(jobProperties.get(SessionHandlerHelper.XTS_MODULE_PARAMETER_PROP)).thenReturn("param1");

    String result = SessionResultHandlerUtil.getExpandedNonTfModuleId(jobInfo);

    assertThat(result).isEqualTo("module_name[param1]");
  }

  @Test
  public void copyTradefedTestLogFiles_skipsRedundantClusterLogs() throws Exception {
    Path genFileDir = folder.newFolder("gen_file_dir").toPath();
    when(testInfo.getGenFileDir()).thenReturn(genFileDir.toString());

    // Create android-<xtsType>-gen-files/logs
    Path genFilesSubDir = genFileDir.resolve("android-cts-gen-files").resolve("logs");
    genFilesSubDir.toFile().mkdirs();
    genFilesSubDir.resolve("latest").toFile().createNewFile();

    // Create a regular timestamped directory under logs
    Path timestampedDir = genFilesSubDir.resolve("2025.01.01_12.00.00");
    timestampedDir.toFile().mkdirs();
    timestampedDir.resolve("inv_1234").toFile().mkdirs();
    timestampedDir.resolve("tradefed.log").toFile().createNewFile();

    // Create redundant ClusterLogSaver items
    Path toolLogsDir = genFileDir.resolve("tool-logs");
    toolLogsDir.toFile().mkdirs();
    toolLogsDir.resolve("stdout.txt").toFile().createNewFile();
    toolLogsDir.resolve("module-configuration_123.xml").toFile().createNewFile();
    toolLogsDir.resolve("subprocess-device_logcat_test_123.txt").toFile().createNewFile();
    toolLogsDir
        .resolve("subprocess-PackageDeviceInfo.deviceinfo.json_123.txt")
        .toFile()
        .createNewFile();

    // Create some other valid non-gen file
    genFileDir.resolve("valid_other_file.txt").toFile().createNewFile();

    Path logRootDir = folder.newFolder("log_root_dir").toPath();

    sessionResultHandlerUtil.copyTradefedTestLogFiles(testInfo, logRootDir, true);

    Path invocationDir = logRootDir.resolve("inv_test_id");
    Path testLogDir = invocationDir.resolve("TradefedTest_test_test_id");

    // Verify tool-logs contents were selectively skipped
    assertThat(testLogDir.resolve("tool-logs").toFile().exists()).isTrue();
    assertThat(testLogDir.resolve("tool-logs").resolve("stdout.txt").toFile().exists()).isTrue();
    assertThat(
            testLogDir
                .resolve("tool-logs")
                .resolve("module-configuration_123.xml")
                .toFile()
                .exists())
        .isFalse();
    assertThat(
            testLogDir
                .resolve("tool-logs")
                .resolve("subprocess-device_logcat_test_123.txt")
                .toFile()
                .exists())
        .isFalse();
    assertThat(
            testLogDir
                .resolve("tool-logs")
                .resolve("subprocess-PackageDeviceInfo.deviceinfo.json_123.txt")
                .toFile()
                .exists())
        .isFalse();

    // Verify valid non-gen file was copied to testLogDir
    assertThat(testLogDir.resolve("valid_other_file.txt").toFile().exists()).isTrue();

    // Verify standard gen-files contents were copied to invocationDir
    assertThat(invocationDir.resolve("tradefed.log").toFile().exists()).isTrue();
  }

  @Test
  public void copyTradefedTestLogFiles_doesNotSkipRedundantClusterLogs() throws Exception {
    Path genFileDir = folder.newFolder("gen_file_dir_2").toPath();
    when(testInfo.getGenFileDir()).thenReturn(genFileDir.toString());

    // Create android-<xtsType>-gen-files/logs
    Path genFilesSubDir = genFileDir.resolve("android-cts-gen-files").resolve("logs");
    genFilesSubDir.toFile().mkdirs();
    Path timestampedDir = genFilesSubDir.resolve("2025.01.01_12.00.00");
    timestampedDir.toFile().mkdirs();
    timestampedDir.resolve("tradefed.log").toFile().createNewFile();

    // Create redundant ClusterLogSaver items
    Path toolLogsDir = genFileDir.resolve("tool-logs");
    toolLogsDir.toFile().mkdirs();
    toolLogsDir.resolve("stdout.txt").toFile().createNewFile();
    toolLogsDir.resolve("module-configuration_123.xml").toFile().createNewFile();

    Path logRootDir = folder.newFolder("log_root_dir_2").toPath();

    sessionResultHandlerUtil.copyTradefedTestLogFiles(testInfo, logRootDir, false);

    Path invocationDir = logRootDir.resolve("inv_test_id");
    Path testLogDir = invocationDir.resolve("TradefedTest_test_test_id");

    // Verify tool-logs contents were NOT skipped
    assertThat(testLogDir.resolve("tool-logs").toFile().exists()).isTrue();
    assertThat(testLogDir.resolve("tool-logs").resolve("stdout.txt").toFile().exists()).isTrue();
    assertThat(
            testLogDir
                .resolve("tool-logs")
                .resolve("module-configuration_123.xml")
                .toFile()
                .exists())
        .isTrue();
    assertThat(invocationDir.resolve("tradefed.log").toFile().exists()).isTrue();
  }

  @Test
  public void handleNonTradefedJobEnd_nonTradefedJobPass_atsModuleRunResultFileWritten()
      throws Exception {
    TestInfos testInfos = mock(TestInfos.class);
    com.google.devtools.mobileharness.api.model.job.out.Result result =
        mock(com.google.devtools.mobileharness.api.model.job.out.Result.class);
    when(jobProperties.getBoolean(Job.IS_XTS_NON_TF_JOB)).thenReturn(Optional.of(true));
    when(jobInfo.tests()).thenReturn(testInfos);
    when(testInfos.getAll()).thenReturn(ImmutableListMultimap.of("test_id", testInfo));
    when(testInfo.resultWithCause()).thenReturn(result);
    when(result.get()).thenReturn(ResultTypeWithCause.create(TestResult.PASS, /* cause= */ null));
    when(testInfo.getGenFileDir()).thenReturn("/tmp/test_gen_file_dir");

    sessionResultHandlerUtil.handleNonTradefedJobEnd(jobInfo);

    verify(localFileUtil)
        .writeToFile("/tmp/test_gen_file_dir/ats_module_run_result.textproto", "result: PASS\n");
  }

  @Test
  public void handleNonTradefedJobEnd_nonTradefedJobErrorWithCause_atsModuleRunResultFileWritten()
      throws Exception {
    TestInfos testInfos = mock(TestInfos.class);
    com.google.devtools.mobileharness.api.model.job.out.Result result =
        mock(com.google.devtools.mobileharness.api.model.job.out.Result.class);
    when(jobProperties.getBoolean(Job.IS_XTS_NON_TF_JOB)).thenReturn(Optional.of(true));
    when(jobInfo.tests()).thenReturn(testInfos);
    when(testInfos.getAll()).thenReturn(ImmutableListMultimap.of("test_id", testInfo));
    when(testInfo.resultWithCause()).thenReturn(result);
    when(result.get())
        .thenReturn(
            ResultTypeWithCause.create(
                TestResult.ERROR,
                new MobileHarnessException(
                    InfraErrorId.DM_RESERVE_BUSY_DEVICE, "Device is not available.")));
    when(testInfo.getGenFileDir()).thenReturn("/tmp/test_gen_file_dir");

    sessionResultHandlerUtil.handleNonTradefedJobEnd(jobInfo);

    verify(localFileUtil)
        .writeToFile(
            eq("/tmp/test_gen_file_dir/ats_module_run_result.textproto"),
            startsWith(
                "result: ERROR\n"
                    + "cause: \"ERROR[cause=MobileHarnessException: Device is not available."));
  }

  @Test
  public void handleNonTradefedJobEnd_notNonTradefedJob_doesNothing() throws Exception {
    when(jobProperties.getBoolean(Job.IS_XTS_NON_TF_JOB)).thenReturn(Optional.of(false));

    sessionResultHandlerUtil.handleNonTradefedJobEnd(jobInfo);

    verify(localFileUtil, never())
        .writeToFile(eq("/tmp/test_gen_file_dir/ats_module_run_result.textproto"), anyString());
  }

  @Test
  public void copyNonTradefedTestResultFiles_filtersDeviceInfoFiles() throws Exception {
    Path testGenFileDir = folder.newFolder("non_tf_test_gen_files").toPath();
    when(testInfo.getGenFileDir()).thenReturn(testGenFileDir.toString());

    // Create device-info-files containing .deviceinfo.json and .xml files.
    Path deviceInfoDir = testGenFileDir.resolve("device-info-files");
    deviceInfoDir.toFile().mkdirs();
    deviceInfoDir.resolve("PackageDeviceInfo.deviceinfo.json").toFile().createNewFile();
    deviceInfoDir.resolve("VintfDeviceInfo.deviceinfo.json").toFile().createNewFile();
    deviceInfoDir.resolve("device_compatibility_matrix.xml").toFile().createNewFile();
    deviceInfoDir.resolve("device_manifest.xml").toFile().createNewFile();
    deviceInfoDir.resolve("framework_compatibility_matrix.xml").toFile().createNewFile();
    deviceInfoDir.resolve("framework_manifest.xml").toFile().createNewFile();

    // Create report-log-files directory.
    Path reportLogDir = testGenFileDir.resolve("report-log-files");
    reportLogDir.toFile().mkdirs();
    reportLogDir.resolve("report.txt").toFile().createNewFile();

    Path nonTradefedResultDir = folder.newFolder("non_tf_result_dir").toPath();
    Path rootResultDir = folder.newFolder("root_result_dir").toPath();

    sessionResultHandlerUtil.copyNonTradefedTestResultFiles(
        testInfo,
        nonTradefedResultDir,
        rootResultDir,
        "CtsNpuManagerMoblyTestCases",
        /* moduleAbi= */ null,
        /* moduleParameter= */ null);

    // Verify rootResultDir/device-info-files only has *.deviceinfo.json
    Path resultDeviceInfoDir = rootResultDir.resolve("device-info-files");
    assertThat(resultDeviceInfoDir.toFile().exists()).isTrue();
    assertThat(resultDeviceInfoDir.resolve("PackageDeviceInfo.deviceinfo.json").toFile().exists())
        .isTrue();
    assertThat(resultDeviceInfoDir.resolve("VintfDeviceInfo.deviceinfo.json").toFile().exists())
        .isTrue();
    assertThat(resultDeviceInfoDir.resolve("device_compatibility_matrix.xml").toFile().exists())
        .isFalse();
    assertThat(resultDeviceInfoDir.resolve("device_manifest.xml").toFile().exists()).isFalse();
    assertThat(resultDeviceInfoDir.resolve("framework_compatibility_matrix.xml").toFile().exists())
        .isFalse();
    assertThat(resultDeviceInfoDir.resolve("framework_manifest.xml").toFile().exists()).isFalse();

    // Verify other root result dirs (e.g. report-log-files) are copied as-is
    Path resultReportLogDir = rootResultDir.resolve("report-log-files");
    assertThat(resultReportLogDir.toFile().exists()).isTrue();
    assertThat(resultReportLogDir.resolve("report.txt").toFile().exists()).isTrue();
  }

  @Test
  public void copyTradefedTestResultFiles_filtersDeviceInfoFiles() throws Exception {
    Path testGenFileDir = folder.newFolder("tf_test_gen_files").toPath();
    when(testInfo.getGenFileDir()).thenReturn(testGenFileDir.toString());

    // Create device-info-files containing .deviceinfo.json and .xml files in testGenFileDir.
    Path deviceInfoDir = testGenFileDir.resolve("device-info-files");
    deviceInfoDir.toFile().mkdirs();
    deviceInfoDir.resolve("PackageDeviceInfo.deviceinfo.json").toFile().createNewFile();
    deviceInfoDir.resolve("device_compatibility_matrix.xml").toFile().createNewFile();

    Path tmpResultDir = folder.newFolder("tmp_result_dir").toPath();
    Path resultDirInZip = folder.newFolder("result_dir_in_zip").toPath();

    sessionResultHandlerUtil.copyTradefedTestResultFiles(
        testInfo, tmpResultDir, resultDirInZip, /* isRunRetry= */ false);

    Path resultDeviceInfoDir = resultDirInZip.resolve("device-info-files");
    assertThat(resultDeviceInfoDir.toFile().exists()).isTrue();
    assertThat(resultDeviceInfoDir.resolve("PackageDeviceInfo.deviceinfo.json").toFile().exists())
        .isTrue();
    assertThat(resultDeviceInfoDir.resolve("device_compatibility_matrix.xml").toFile().exists())
        .isFalse();
  }

  @Test
  public void processResult_tradefedJobFailedWithoutResultFiles_withOtherReport_insertsModules()
      throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_1").toString());
    Path resultDir = folder.newFolder("tf_fail_result_dir").toPath();
    Path logDir = folder.newFolder("tf_fail_log_dir").toPath();

    JobInfo failedTfJob =
        createTradefedJob(
            "test_id_failed",
            TestResult.ERROR,
            folder.newFolder("test_gen_files_1").toPath(),
            /* createResultXml= */ false,
            "arm64-v8a CtsModule1,arm64-v8a CtsModule2");
    JobInfo completedTfJob =
        createTradefedJob(
            "test_id_completed",
            TestResult.PASS,
            folder.newFolder("test_gen_files_1_completed").toPath(),
            /* createResultXml= */ true,
            "arm64-v8a MctsModule1");
    Result otherTfReport =
        Result.newBuilder()
            .addAttribute(Attribute.newBuilder().setKey("suite_plan").setValue("cts"))
            .addModuleInfo(
                Module.newBuilder()
                    .setName("MctsModule1")
                    .setAbi("arm64-v8a")
                    .setDone(true)
                    .setPassed(1)
                    .setTotalTests(1))
            .build();
    when(compatibilityReportMerger.mergeResultBundles(anyList(), anyBoolean()))
        .thenReturn(ParseResult.of(Optional.empty(), Optional.of(otherTfReport)));
    when(sessionInfo.getSessionId()).thenReturn("session_id");

    sessionResultHandlerUtil.processResult(
        resultDir,
        logDir,
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(failedTfJob, completedTfJob),
        newCtsSessionRequestInfo());

    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<List<Result>> reportListCaptor = ArgumentCaptor.forClass(List.class);
    verify(compatibilityReportMerger)
        .mergeReports(reportListCaptor.capture(), eq(true), anyBoolean());

    List<Result> reportList = reportListCaptor.getValue();
    assertThat(reportList).hasSize(2);
    ImmutableList<Module> modules =
        reportList.stream().flatMap(r -> r.getModuleInfoList().stream()).collect(toImmutableList());
    assertThat(modules)
        .containsExactly(
            otherTfReport.getModuleInfo(0),
            Module.newBuilder()
                .setName("CtsModule1")
                .setAbi("arm64-v8a")
                .setRuntimeMillis(0L)
                .setDone(false)
                .setPassed(0)
                .setTotalTests(0)
                .build(),
            Module.newBuilder()
                .setName("CtsModule2")
                .setAbi("arm64-v8a")
                .setRuntimeMillis(0L)
                .setDone(false)
                .setPassed(0)
                .setTotalTests(0)
                .build())
        .inOrder();
  }

  @Test
  public void processResult_tradefedJobPassedWithoutResultFiles_withMoblyReport_insertsModules()
      throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_2").toString());
    Path resultDir = folder.newFolder("tf_pass_result_dir").toPath();
    Path logDir = folder.newFolder("tf_pass_log_dir").toPath();

    JobInfo passedTfJobWithoutXml =
        createTradefedJob(
            "test_id_tf_pass",
            TestResult.PASS,
            folder.newFolder("test_gen_files_2").toPath(),
            /* createResultXml= */ false,
            "arm64-v8a CtsModule1,arm64-v8a CtsModule2");
    setUpNonTradefedJob(
        /* xtsJobName= */ null,
        TestResult.PASS,
        /* cause= */ null,
        folder.newFolder("mobly_gen_files_2").toString());
    when(jobProperties.get(SessionHandlerHelper.XTS_MODULE_NAME_PROP)).thenReturn("MoblyModule1");
    Result moblyReport =
        Result.newBuilder()
            .addAttribute(Attribute.newBuilder().setKey("suite_plan").setValue("cts"))
            .addModuleInfo(
                Module.newBuilder()
                    .setName("MoblyModule1")
                    .setAbi("arm64-v8a")
                    .setIsNonTfModule(true)
                    .setDone(true)
                    .setPassed(1)
                    .setTotalTests(1))
            .build();
    when(compatibilityReportMerger.mergeMoblyReports(anyList(), anyBoolean()))
        .thenReturn(Optional.of(moblyReport));

    sessionResultHandlerUtil.processResult(
        resultDir,
        logDir,
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(passedTfJobWithoutXml, jobInfo),
        newCtsSessionRequestInfo());

    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<List<Result>> reportListCaptor = ArgumentCaptor.forClass(List.class);
    verify(compatibilityReportMerger)
        .mergeReports(reportListCaptor.capture(), eq(true), anyBoolean());

    List<Result> reportList = reportListCaptor.getValue();
    assertThat(reportList).hasSize(2);
    ImmutableList<Module> modules =
        reportList.stream().flatMap(r -> r.getModuleInfoList().stream()).collect(toImmutableList());
    assertThat(modules)
        .containsExactly(
            moblyReport.getModuleInfo(0),
            Module.newBuilder()
                .setName("CtsModule1")
                .setAbi("arm64-v8a")
                .setRuntimeMillis(0L)
                .setDone(false)
                .setPassed(0)
                .setTotalTests(0)
                .build(),
            Module.newBuilder()
                .setName("CtsModule2")
                .setAbi("arm64-v8a")
                .setRuntimeMillis(0L)
                .setDone(false)
                .setPassed(0)
                .setTotalTests(0)
                .build())
        .inOrder();
  }

  @Test
  public void processResult_singleTradefedJobWithoutResultFiles_doesNotInsertUnexecutedModules()
      throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_single_tf").toString());
    Path resultDir = folder.newFolder("single_tf_result_dir").toPath();
    Path logDir = folder.newFolder("single_tf_log_dir").toPath();

    JobInfo tfJobWithoutXml =
        createTradefedJob(
            "test_id_single",
            TestResult.PASS,
            folder.newFolder("test_gen_files_single").toPath(),
            /* createResultXml= */ false,
            "arm64-v8a CtsModule1,arm64-v8a CtsModule2");
    when(compatibilityReportMerger.mergeReports(anyList(), anyBoolean(), anyBoolean()))
        .thenReturn(Optional.empty());
    when(sessionInfo.getSessionId()).thenReturn("session_id");

    Optional<Result> result =
        sessionResultHandlerUtil.processResult(
            resultDir,
            logDir,
            /* latestResultLink= */ null,
            /* latestLogLink= */ null,
            ImmutableList.of(tfJobWithoutXml),
            newCtsSessionRequestInfo());

    assertThat(result).isEmpty();
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<List<Result>> reportListCaptor = ArgumentCaptor.forClass(List.class);
    verify(compatibilityReportMerger)
        .mergeReports(reportListCaptor.capture(), eq(true), anyBoolean());
    assertThat(reportListCaptor.getValue()).isEmpty();
    verify(reportCreator, never())
        .createReport(any(), any(), any(), any(), anyBoolean(), any(), any(), any());
  }

  @Test
  public void
      processResult_tradefedJobWithoutResultFilesAndMoblyReportWithoutAttributes_skipsModules()
          throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_mobly_no_attr").toString());
    Path resultDir = folder.newFolder("mobly_no_attr_result_dir").toPath();
    Path logDir = folder.newFolder("mobly_no_attr_log_dir").toPath();

    JobInfo tfJobWithoutXml =
        createTradefedJob(
            "test_id_tf_no_xml",
            TestResult.PASS,
            folder.newFolder("test_gen_files_mobly_no_attr").toPath(),
            /* createResultXml= */ false,
            "arm64-v8a CtsModule1,arm64-v8a CtsModule2");
    setUpNonTradefedJob(
        /* xtsJobName= */ null,
        TestResult.ERROR,
        new MobileHarnessException(InfraErrorId.DM_RESERVE_BUSY_DEVICE, "No device"),
        folder.newFolder("mobly_gen_files_no_attr").toString());
    when(jobProperties.get(SessionHandlerHelper.XTS_MODULE_NAME_PROP)).thenReturn("MoblyModule1");
    Result moblyReportWithoutAttributes =
        Result.newBuilder()
            .addModuleInfo(
                Module.newBuilder()
                    .setName("MoblyModule1")
                    .setIsNonTfModule(true)
                    .setDone(false)
                    .setPassed(0)
                    .setTotalTests(0))
            .build();
    when(compatibilityReportMerger.mergeMoblyReports(anyList(), anyBoolean()))
        .thenReturn(Optional.of(moblyReportWithoutAttributes));

    sessionResultHandlerUtil.processResult(
        resultDir,
        logDir,
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(tfJobWithoutXml, jobInfo),
        newCtsSessionRequestInfo());

    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<List<Result>> reportListCaptor = ArgumentCaptor.forClass(List.class);
    verify(compatibilityReportMerger)
        .mergeReports(reportListCaptor.capture(), eq(true), anyBoolean());
    assertThat(reportListCaptor.getValue()).containsExactly(moblyReportWithoutAttributes);
  }

  @Test
  public void processResult_retryTradefedJobWithoutResultFiles_passesNullDeltaToRetryReportMerger()
      throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_retry_no_xml").toString());
    flags.set("use_tf_retry", "false");
    Path resultDir = folder.newFolder("retry_no_xml_result_dir").toPath();
    Path logDir = folder.newFolder("retry_no_xml_log_dir").toPath();

    JobInfo retryTfJob =
        createTradefedJob(
            "test_id_retry_no_xml",
            TestResult.PASS,
            folder.newFolder("test_gen_files_retry_no_xml").toPath(),
            /* createResultXml= */ false,
            "arm64-v8a CtsModule1,arm64-v8a CtsModule2");
    Result baselineReport =
        Result.newBuilder()
            .addAttribute(Attribute.newBuilder().setKey("suite_plan").setValue("cts-on-gsi"))
            .setSummary(Summary.newBuilder().setPassed(10).setFailed(2).setModulesTotal(1))
            .build();
    when(compatibilityReportMerger.mergeReports(anyList(), anyBoolean(), anyBoolean()))
        .thenReturn(Optional.empty());
    when(retryReportMerger.mergeReports(
            eq(Path.of("/retry/results")),
            eq("prev_session_id"),
            eq(null),
            eq(null),
            eq(ImmutableList.of())))
        .thenReturn(MergedResult.of(baselineReport, baselineReport, /* retryResult= */ null));
    when(sessionInfo.getSessionId()).thenReturn("session_id");

    SessionRequestInfo retryRequestInfo =
        SessionRequestInfo.newBuilder()
            .setTestPlan("retry")
            .setCommandLineArgs("retry --retry 0")
            .setXtsRootDir("xtsRootDir")
            .setXtsType("cts")
            .setRetryResultDir("/retry/results")
            .setRetrySessionId("prev_session_id")
            .build();

    Optional<Result> result =
        sessionResultHandlerUtil.processResult(
            resultDir,
            logDir,
            /* latestResultLink= */ null,
            /* latestLogLink= */ null,
            ImmutableList.of(retryTfJob),
            retryRequestInfo);

    assertThat(result).hasValue(baselineReport);
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<List<Result>> reportListCaptor = ArgumentCaptor.forClass(List.class);
    verify(compatibilityReportMerger)
        .mergeReports(reportListCaptor.capture(), eq(true), anyBoolean());
    assertThat(reportListCaptor.getValue()).isEmpty();
    verify(retryReportMerger)
        .mergeReports(
            eq(Path.of("/retry/results")),
            eq("prev_session_id"),
            eq(null),
            eq(null),
            eq(ImmutableList.of()));
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> testReportPropertiesCaptor =
        ArgumentCaptor.forClass(Map.class);
    verify(reportCreator)
        .createReport(
            eq(baselineReport),
            any(),
            eq(resultDir),
            eq(null),
            anyBoolean(),
            eq("cts-on-gsi"),
            testReportPropertiesCaptor.capture(),
            any());
    assertThat(testReportPropertiesCaptor.getValue())
        .containsEntry(SuiteCommon.TEST_REPORT_PROPERTY_TEST_PLAN, "cts-on-gsi");
  }

  @Test
  public void processResult_tfRetryTradefedJobWithoutResultFiles_returnsEmptyWithoutCreatingReport()
      throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_tf_retry_no_xml").toString());
    flags.set("use_tf_retry", "true");
    Path resultDir = folder.newFolder("tf_retry_no_xml_result_dir").toPath();
    Path logDir = folder.newFolder("tf_retry_no_xml_log_dir").toPath();

    JobInfo retryTfJob =
        createTradefedJob(
            "test_id_tf_retry_no_xml",
            TestResult.PASS,
            folder.newFolder("test_gen_files_tf_retry_no_xml").toPath(),
            /* createResultXml= */ false,
            "arm64-v8a CtsModule1,arm64-v8a CtsModule2");
    when(compatibilityReportMerger.mergeReports(anyList(), anyBoolean(), anyBoolean()))
        .thenReturn(Optional.empty());
    when(sessionInfo.getSessionId()).thenReturn("session_id");

    SessionRequestInfo retryRequestInfo =
        SessionRequestInfo.newBuilder()
            .setTestPlan("retry")
            .setCommandLineArgs("retry --retry 0")
            .setXtsRootDir("xtsRootDir")
            .setXtsType("cts")
            .setRetryResultDir("/retry/results")
            .setRetrySessionId("prev_session_id")
            .build();

    Optional<Result> result =
        sessionResultHandlerUtil.processResult(
            resultDir,
            logDir,
            /* latestResultLink= */ null,
            /* latestLogLink= */ null,
            ImmutableList.of(retryTfJob),
            retryRequestInfo);

    assertThat(result).isEmpty();
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<List<Result>> reportListCaptor = ArgumentCaptor.forClass(List.class);
    verify(compatibilityReportMerger)
        .mergeReports(reportListCaptor.capture(), eq(true), anyBoolean());
    assertThat(reportListCaptor.getValue()).isEmpty();
    verify(retryReportMerger, never()).mergeReports(any(), anyString(), any(), any(), any());
    verify(reportCreator, never())
        .createReport(any(), any(), any(), any(), anyBoolean(), any(), any(), any());
  }

  @Test
  public void processResult_retryTradefedJobWithoutResultFilesWithOtherReport_skipsModules()
      throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_retry_mixed").toString());
    flags.set("use_tf_retry", "false");
    Path resultDir = folder.newFolder("retry_mixed_result_dir").toPath();
    Path logDir = folder.newFolder("retry_mixed_log_dir").toPath();

    JobInfo abortedRetryTfJob =
        createTradefedJob(
            "test_id_retry_aborted",
            TestResult.PASS,
            folder.newFolder("test_gen_files_retry_aborted").toPath(),
            /* createResultXml= */ false,
            "arm64-v8a CtsModule1,arm64-v8a CtsModule2");
    JobInfo completedRetryTfJob =
        createTradefedJob(
            "test_id_retry_completed",
            TestResult.PASS,
            folder.newFolder("test_gen_files_retry_completed").toPath(),
            /* createResultXml= */ true,
            "arm64-v8a MctsModule1");
    Result completedRetryReport =
        Result.newBuilder()
            .addAttribute(Attribute.newBuilder().setKey("suite_plan").setValue("cts"))
            .addModuleInfo(
                Module.newBuilder()
                    .setName("MctsModule1")
                    .setAbi("arm64-v8a")
                    .setDone(true)
                    .setPassed(1)
                    .setTotalTests(1))
            .build();
    when(compatibilityReportMerger.mergeResultBundles(anyList(), anyBoolean()))
        .thenReturn(ParseResult.of(Optional.empty(), Optional.of(completedRetryReport)));
    when(compatibilityReportMerger.mergeReports(anyList(), anyBoolean(), anyBoolean()))
        .thenReturn(Optional.of(completedRetryReport));
    when(retryReportMerger.mergeReports(
            eq(Path.of("/retry/results")),
            eq("prev_session_id"),
            eq(null),
            eq(completedRetryReport),
            eq(ImmutableList.of())))
        .thenReturn(
            MergedResult.of(completedRetryReport, completedRetryReport, completedRetryReport));
    when(sessionInfo.getSessionId()).thenReturn("session_id");

    SessionRequestInfo retryRequestInfo =
        SessionRequestInfo.newBuilder()
            .setTestPlan("retry")
            .setCommandLineArgs("retry --retry 0")
            .setXtsRootDir("xtsRootDir")
            .setXtsType("cts")
            .setRetryResultDir("/retry/results")
            .setRetrySessionId("prev_session_id")
            .build();

    sessionResultHandlerUtil.processResult(
        resultDir,
        logDir,
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(abortedRetryTfJob, completedRetryTfJob),
        retryRequestInfo);

    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<List<Result>> reportListCaptor = ArgumentCaptor.forClass(List.class);
    verify(compatibilityReportMerger)
        .mergeReports(reportListCaptor.capture(), eq(true), anyBoolean());
    assertThat(reportListCaptor.getValue()).containsExactly(completedRetryReport);
  }

  @Test
  public void processResult_retryTradefedJobWithResultXml_omitsAssignedModulesFromBundle()
      throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_retry_xml").toString());
    flags.set("use_tf_retry", "false");
    Path resultDir = folder.newFolder("retry_xml_result_dir").toPath();
    Path logDir = folder.newFolder("retry_xml_log_dir").toPath();

    JobInfo retryTfJobWithXml =
        createTradefedJob(
            "test_id_retry_xml",
            TestResult.PASS,
            folder.newFolder("test_gen_files_retry_xml").toPath(),
            /* createResultXml= */ true,
            "arm64-v8a CtsModule1,arm64-v8a CtsModule2");
    Result emptyDeltaReport =
        Result.newBuilder()
            .addAttribute(Attribute.newBuilder().setKey("suite_plan").setValue("cts-on-gsi"))
            .build();
    when(compatibilityReportMerger.mergeResultBundles(anyList(), anyBoolean()))
        .thenReturn(ParseResult.of(Optional.empty(), Optional.of(emptyDeltaReport)));
    when(compatibilityReportMerger.mergeReports(anyList(), anyBoolean(), anyBoolean()))
        .thenReturn(Optional.of(emptyDeltaReport));
    when(retryReportMerger.mergeReports(any(), eq("prev_session_id"), eq(null), any(), any()))
        .thenReturn(MergedResult.of(emptyDeltaReport, emptyDeltaReport, emptyDeltaReport));
    when(sessionInfo.getSessionId()).thenReturn("session_id");

    SessionRequestInfo retryRequestInfo =
        SessionRequestInfo.newBuilder()
            .setTestPlan("retry")
            .setCommandLineArgs("retry --retry 0")
            .setXtsRootDir("xtsRootDir")
            .setXtsType("cts")
            .setRetryResultDir("/retry/results")
            .setRetrySessionId("prev_session_id")
            .build();

    sessionResultHandlerUtil.processResult(
        resultDir,
        logDir,
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(retryTfJobWithXml),
        retryRequestInfo);

    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<List<TradefedResultBundle>> bundlesCaptor = ArgumentCaptor.forClass(List.class);
    verify(compatibilityReportMerger).mergeResultBundles(bundlesCaptor.capture(), anyBoolean());
    assertThat(bundlesCaptor.getValue()).hasSize(1);
    assertThat(bundlesCaptor.getValue().get(0).modules()).isEmpty();
  }

  @Test
  public void processResult_freshTradefedJobWithResultXml_includesAssignedModulesInBundle()
      throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_fresh_xml").toString());
    Path resultDir = folder.newFolder("fresh_xml_result_dir").toPath();
    Path logDir = folder.newFolder("fresh_xml_log_dir").toPath();

    JobInfo freshTfJobWithXml =
        createTradefedJob(
            "test_id_fresh_xml",
            TestResult.PASS,
            folder.newFolder("test_gen_files_fresh_xml").toPath(),
            /* createResultXml= */ true,
            "arm64-v8a CtsModule1,arm64-v8a CtsModule2");
    when(compatibilityReportMerger.mergeResultBundles(anyList(), anyBoolean()))
        .thenReturn(ParseResult.of(Optional.empty(), Optional.empty()));
    when(compatibilityReportMerger.mergeReports(anyList(), anyBoolean(), anyBoolean()))
        .thenReturn(Optional.empty());
    when(sessionInfo.getSessionId()).thenReturn("session_id");

    sessionResultHandlerUtil.processResult(
        resultDir,
        logDir,
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(freshTfJobWithXml),
        newCtsSessionRequestInfo());

    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<List<TradefedResultBundle>> bundlesCaptor = ArgumentCaptor.forClass(List.class);
    verify(compatibilityReportMerger).mergeResultBundles(bundlesCaptor.capture(), anyBoolean());
    assertThat(bundlesCaptor.getValue()).hasSize(1);
    assertThat(bundlesCaptor.getValue().get(0).modules())
        .containsExactly(
            TradefedResultBundle.ModuleInfo.of("arm64-v8a", "CtsModule1"),
            TradefedResultBundle.ModuleInfo.of("arm64-v8a", "CtsModule2"))
        .inOrder();
  }

  @Test
  public void processResult_tradefedWithoutXmlAndMultipleMoblyJobsWithoutAttributes_skipsModules()
      throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_real_multi_mobly").toString());
    Path resultDir = folder.newFolder("real_multi_mobly_result_dir").toPath();
    Path logDir = folder.newFolder("real_multi_mobly_log_dir").toPath();

    JobInfo tfJobWithoutXml =
        createTradefedJob(
            "test_id_real_tf",
            TestResult.PASS,
            folder.newFolder("test_gen_files_real_tf").toPath(),
            /* createResultXml= */ false,
            "arm64-v8a CtsModule1,arm64-v8a CtsModule2");
    Path moblyGenDir1 = folder.newFolder("mobly_gen_files_real_1").toPath();
    Files.writeString(
        moblyGenDir1.resolve("ats_module_run_result.textproto"),
        "result: ERROR\ncause: \"No device\"\n");
    Path moblyGenDir2 = folder.newFolder("mobly_gen_files_real_2").toPath();
    Files.writeString(
        moblyGenDir2.resolve("ats_module_run_result.textproto"),
        "result: ERROR\ncause: \"No device\"\n");
    JobInfo moblyJob1 =
        createNonTradefedJob(
            "mobly_test_1",
            "MoblyModule1",
            TestResult.ERROR,
            new MobileHarnessException(InfraErrorId.DM_RESERVE_BUSY_DEVICE, "No device"),
            moblyGenDir1);
    JobInfo moblyJob2 =
        createNonTradefedJob(
            "mobly_test_2",
            "MoblyModule2",
            TestResult.ERROR,
            new MobileHarnessException(InfraErrorId.DM_RESERVE_BUSY_DEVICE, "No device"),
            moblyGenDir2);
    when(sessionInfo.getSessionId()).thenReturn("session_id");

    // Uses real CompatibilityReportMerger: merging 2 Mobly reports without result attribute files
    // produces 5 empty-string attributes (start/end/start_display/end_display/devices = ""), which
    // must not trick SessionResultHandlerUtil into appending unexecuted Tradefed modules.
    SessionResultHandlerUtil realUtil = createSessionResultHandlerUtilWithRealMergers();
    Optional<Result> result =
        realUtil.processResult(
            resultDir,
            logDir,
            /* latestResultLink= */ null,
            /* latestLogLink= */ null,
            ImmutableList.of(tfJobWithoutXml, moblyJob1, moblyJob2),
            newCtsSessionRequestInfo());

    assertThat(result).isPresent();
    assertThat(result.get().getModuleInfoList().stream().map(Module::getName))
        .containsExactly("MoblyModule1", "MoblyModule2");
  }

  @Test
  public void
      processResult_tradefedWithoutXmlAndMoblyWithResultAttributes_realMergerInsertsModules()
          throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_real_mobly_with_attr").toString());
    Path resultDir = folder.newFolder("real_mobly_with_attr_result_dir").toPath();
    Path logDir = folder.newFolder("real_mobly_with_attr_log_dir").toPath();

    JobInfo tfJobWithoutXml =
        createTradefedJob(
            "test_id_real_tf_missing",
            TestResult.PASS,
            folder.newFolder("test_gen_files_real_tf_missing").toPath(),
            /* createResultXml= */ false,
            "arm64-v8a CtsModule1,arm64-v8a CtsModule2");
    Path moblyGenDir = folder.newFolder("mobly_gen_files_real_with_attr").toPath();
    Files.writeString(
        moblyGenDir.resolve("mobly_run_result_attributes.textproto"),
        """
        attribute { key: "suite_plan" value: "cts" }
        attribute { key: "start" value: "1000" }
        attribute { key: "end" value: "2000" }
        """);
    Files.writeString(
        moblyGenDir.resolve("ats_module_run_result.textproto"),
        "result: ERROR\ncause: \"Mobly failed\"\n");
    JobInfo moblyJob =
        createNonTradefedJob(
            "mobly_test_with_attr",
            "MoblyModule1",
            TestResult.ERROR,
            new MobileHarnessException(InfraErrorId.DM_RESERVE_BUSY_DEVICE, "Mobly failed"),
            moblyGenDir);
    when(sessionInfo.getSessionId()).thenReturn("session_id");

    SessionResultHandlerUtil realUtil = createSessionResultHandlerUtilWithRealMergers();
    Optional<Result> result =
        realUtil.processResult(
            resultDir,
            logDir,
            /* latestResultLink= */ null,
            /* latestLogLink= */ null,
            ImmutableList.of(tfJobWithoutXml, moblyJob),
            newCtsSessionRequestInfo());

    assertThat(result).isPresent();
    assertThat(result.get().getModuleInfoList().stream().map(Module::getName))
        .containsExactly("MoblyModule1", "CtsModule1", "CtsModule2")
        .inOrder();
    assertThat(result.get().getAttributeList())
        .contains(Attribute.newBuilder().setKey("suite_plan").setValue("cts").build());
  }

  @Test
  public void processResult_freshEarlyAbortWithoutResultFiles_realMergerReturnsEmpty()
      throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_real_fresh_abort").toString());
    Path resultDir = folder.newFolder("real_fresh_abort_result_dir").toPath();
    Path logDir = folder.newFolder("real_fresh_abort_log_dir").toPath();

    JobInfo tfJobWithoutXml =
        createTradefedJob(
            "test_id_real_fresh_abort",
            TestResult.PASS,
            folder.newFolder("test_gen_files_real_fresh_abort").toPath(),
            /* createResultXml= */ false,
            "arm64-v8a CtsModule1,armeabi-v7a OutOfPlanModule");
    when(sessionInfo.getSessionId()).thenReturn("session_id");

    SessionResultHandlerUtil realUtil = createSessionResultHandlerUtilWithRealMergers();
    Optional<Result> result =
        realUtil.processResult(
            resultDir,
            logDir,
            /* latestResultLink= */ null,
            /* latestLogLink= */ null,
            ImmutableList.of(tfJobWithoutXml),
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts-on-gsi")
                .setCommandLineArgs("cts-on-gsi")
                .setXtsRootDir("xtsRootDir")
                .setXtsType("cts")
                .build());

    assertThat(result).isEmpty();
    verify(reportCreator, never())
        .createReport(any(), any(), any(), any(), anyBoolean(), any(), any(), any());
  }

  @Test
  public void
      processResult_retryEarlyAbortWithoutResultFiles_realMergersPreserveBaselineHeadersAndModules()
          throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_real_retry_abort").toString());
    flags.set("use_tf_retry", "false");
    Path resultDir = folder.newFolder("real_retry_abort_result_dir").toPath();
    Path logDir = folder.newFolder("real_retry_abort_log_dir").toPath();

    Result baselineReport =
        Result.newBuilder()
            .addAttribute(Attribute.newBuilder().setKey("suite_plan").setValue("cts-on-gsi"))
            .addAttribute(Attribute.newBuilder().setKey("suite_name").setValue("CTS"))
            .addAttribute(Attribute.newBuilder().setKey("suite_version").setValue("15_r10"))
            .addAttribute(Attribute.newBuilder().setKey("start").setValue("1000"))
            .addAttribute(Attribute.newBuilder().setKey("end").setValue("2000"))
            .addAttribute(Attribute.newBuilder().setKey("command_line_args").setValue("cts-on-gsi"))
            .setBuild(BuildInfo.newBuilder().setBuildFingerprint("moto/test/device:15/1/user"))
            .addModuleInfo(
                Module.newBuilder()
                    .setName("SignedCtsModule")
                    .setAbi("arm64-v8a")
                    .setDone(true)
                    .setPassed(0)
                    .setFailedTests(2)
                    .setTotalTests(2)
                    .addTestCase(
                        TestCase.newBuilder()
                            .setName("com.example.SignedTest")
                            .addTest(
                                ReportProto.Test.newBuilder()
                                    .setName("testFail1")
                                    .setResult("fail"))
                            .addTest(
                                ReportProto.Test.newBuilder()
                                    .setName("testFail2")
                                    .setResult("fail"))))
            .addModuleInfo(
                Module.newBuilder()
                    .setName("PartialFailModule")
                    .setAbi("arm64-v8a")
                    .setDone(true)
                    .setPassed(1)
                    .setFailedTests(1)
                    .setTotalTests(2)
                    .addTestCase(
                        TestCase.newBuilder()
                            .setName("com.example.PartialTest")
                            .addTest(
                                ReportProto.Test.newBuilder().setName("testPass").setResult("pass"))
                            .addTest(
                                ReportProto.Test.newBuilder()
                                    .setName("testFail")
                                    .setResult("fail"))))
            .setSummary(
                Summary.newBuilder().setPassed(1).setFailed(3).setModulesDone(2).setModulesTotal(2))
            .build();
    when(previousResultLoader.loadPreviousResult(Path.of("/retry/results"), "prev_session_id"))
        .thenReturn(baselineReport);
    when(sessionInfo.getSessionId()).thenReturn("session_id");

    JobInfo retryTfJob =
        createTradefedJob(
            "test_id_real_retry_abort",
            TestResult.PASS,
            folder.newFolder("test_gen_files_real_retry_abort").toPath(),
            /* createResultXml= */ false,
            "arm64-v8a SignedCtsModule,arm64-v8a PartialFailModule,armeabi-v7a OutOfPlanModule");
    SessionRequestInfo retryRequestInfo =
        SessionRequestInfo.newBuilder()
            .setTestPlan("retry")
            .setCommandLineArgs("retry --retry 0")
            .setXtsRootDir("xtsRootDir")
            .setXtsType("cts")
            .setRetryResultDir("/retry/results")
            .setRetrySessionId("prev_session_id")
            .build();

    SessionResultHandlerUtil realUtil = createSessionResultHandlerUtilWithRealMergers();
    Optional<Result> result =
        realUtil.processResult(
            resultDir,
            logDir,
            /* latestResultLink= */ null,
            /* latestLogLink= */ null,
            ImmutableList.of(retryTfJob),
            retryRequestInfo);

    assertThat(result).isPresent();
    Result merged = result.get();
    assertThat(merged.getAttributeList())
        .containsAtLeast(
            Attribute.newBuilder().setKey("suite_plan").setValue("cts-on-gsi").build(),
            Attribute.newBuilder().setKey("suite_name").setValue("CTS").build(),
            Attribute.newBuilder().setKey("suite_version").setValue("15_r10").build(),
            Attribute.newBuilder().setKey("command_line_args").setValue("cts-on-gsi").build());
    assertThat(merged.getModuleInfoList()).hasSize(2);
    Module signedModule = merged.getModuleInfo(0);
    assertThat(signedModule.getName()).isEqualTo("SignedCtsModule");
    assertThat(signedModule.getDone()).isTrue();
    assertThat(signedModule.getFailedTests()).isEqualTo(2);
    assertThat(signedModule.getTotalTests()).isEqualTo(2);
    Module partialModule = merged.getModuleInfo(1);
    assertThat(partialModule.getName()).isEqualTo("PartialFailModule");
    assertThat(partialModule.getDone()).isTrue();
    assertThat(partialModule.getPassed()).isEqualTo(1);
    assertThat(partialModule.getFailedTests()).isEqualTo(1);
    assertThat(partialModule.getTotalTests()).isEqualTo(2);

    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> testReportPropertiesCaptor =
        ArgumentCaptor.forClass(Map.class);
    verify(reportCreator)
        .createReport(
            eq(merged),
            any(),
            eq(resultDir),
            eq(null),
            anyBoolean(),
            eq("cts-on-gsi"),
            testReportPropertiesCaptor.capture(),
            any());
    assertThat(testReportPropertiesCaptor.getValue())
        .containsEntry(SuiteCommon.TEST_REPORT_PROPERTY_TEST_PLAN, "cts-on-gsi");
  }

  @Test
  public void processResult_noopTradefedJobWithoutResultFiles_doesNotInsertUnexecutedModules()
      throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_noop").toString());
    Path resultDir = folder.newFolder("tf_noop_result_dir").toPath();
    Path logDir = folder.newFolder("tf_noop_log_dir").toPath();

    TestInfos testInfos = mock(TestInfos.class);
    when(jobProperties.getBoolean(Job.IS_XTS_TF_JOB)).thenReturn(Optional.of(true));
    when(jobInfo.tests()).thenReturn(testInfos);
    when(testInfos.getAll()).thenReturn(ImmutableListMultimap.of("test_id", testInfo));
    when(testProperties.getOptional(
            XtsConstants.TRADEFED_FILTERED_EXPANDED_MODULES_FOR_TEST_PROPERTY_KEY))
        .thenReturn(Optional.of("arm64-v8a WMShellFlickerTestsPipAppsCSuite"));
    when(testInfo.getGenFileDir()).thenReturn(folder.newFolder("test_gen_files_noop").toString());
    when(sessionInfo.getSessionId()).thenReturn("session_id");

    SessionRequestInfo noopRequestInfo =
        SessionRequestInfo.newBuilder()
            .setTestPlan(XtsConstants.NOOP_TEST_PLAN)
            .setCommandLineArgs("util/timewaster --invocation-data mtt=1")
            .setXtsRootDir("xtsRootDir")
            .setXtsType("csuite")
            .build();

    sessionResultHandlerUtil.processResult(
        resultDir,
        logDir,
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(jobInfo),
        noopRequestInfo);

    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<List<Result>> reportListCaptor = ArgumentCaptor.forClass(List.class);
    verify(compatibilityReportMerger)
        .mergeReports(reportListCaptor.capture(), eq(true), anyBoolean());
    assertThat(reportListCaptor.getValue()).isEmpty();
    verify(reportCreator, never())
        .createReport(any(), any(), any(), any(), anyBoolean(), any(), any(), any());
  }

  @Test
  public void processResult_onlyPreconditionJob_contributesNothingButCopiesDeviceInfoFiles()
      throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_3").toString());
    Path resultDir = folder.newFolder("setup_only_result_dir").toPath();
    Path logDir = folder.newFolder("setup_only_log_dir").toPath();
    Path testGenFileDir = folder.newFolder("setup_only_test_gen_files").toPath();

    // The SETUP job still produces device-info-files/vintf-files that must reach the result dir.
    Path deviceInfoDir = testGenFileDir.resolve("device-info-files");
    deviceInfoDir.toFile().mkdirs();
    deviceInfoDir.resolve("PackageDeviceInfo.deviceinfo.json").toFile().createNewFile();
    Path vintfDir = testGenFileDir.resolve("vintf-files");
    vintfDir.toFile().mkdirs();
    vintfDir.resolve("device_manifest.xml").toFile().createNewFile();

    setUpNonTradefedJob(
        XtsConstants.SETUP_JOB_NAME, TestResult.PASS, /* cause= */ null, testGenFileDir.toString());
    // Precondition jobs use the job name as their module name.
    when(jobProperties.get(SessionHandlerHelper.XTS_MODULE_NAME_PROP))
        .thenReturn(XtsConstants.SETUP_JOB_NAME);
    // In production a SETUP-only run creates no report at all (mergeReports returns empty for an
    // empty report list), so stub a report here purely to reach createReport and inspect the test
    // report properties it would receive.
    when(compatibilityReportMerger.mergeReports(anyList(), anyBoolean(), anyBoolean()))
        .thenReturn(Optional.of(Result.getDefaultInstance()));

    sessionResultHandlerUtil.processResult(
        resultDir,
        logDir,
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(jobInfo),
        newCtsSessionRequestInfo());

    // The synthetic SETUP job must not contribute any report, otherwise an empty test_result.xml
    // with no build/suite metadata is generated when no module matched.
    verify(compatibilityReportMerger, never()).mergeMoblyReports(anyList(), anyBoolean());

    // Nor may it mark the report as having a non-Tradefed module, otherwise a later "run retry"
    // would try to retry modules that never existed.
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> testReportPropertiesCaptor =
        ArgumentCaptor.forClass(Map.class);
    verify(reportCreator)
        .createReport(
            any(),
            any(),
            any(),
            any(),
            anyBoolean(),
            anyString(),
            testReportPropertiesCaptor.capture(),
            any());
    assertThat(testReportPropertiesCaptor.getValue())
        .containsEntry(SuiteCommon.TEST_REPORT_PROPERTY_HAS_NON_TF_MODULE, "false");

    // device-info-files and vintf-files are still copied into the result dir.
    assertThat(
            resultDir
                .resolve("device-info-files")
                .resolve("PackageDeviceInfo.deviceinfo.json")
                .toFile()
                .exists())
        .isTrue();
    assertThat(resultDir.resolve("vintf-files").resolve("device_manifest.xml").toFile().exists())
        .isTrue();
  }

  @Test
  public void processResult_withSubPlan_addsSubPlanFiltersToReport() throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_subplan").toString());
    Path resultDir = folder.newFolder("subplan_result_dir").toPath();
    Path logDir = folder.newFolder("subplan_log_dir").toPath();
    Path xtsRootDir = folder.newFolder("subplan_xts_root_dir").toPath();
    Path subPlansDir = Files.createDirectories(xtsRootDir.resolve("android-cts/subplans"));
    Files.writeString(
        subPlansDir.resolve("strict_include_sub_plan.xml"),
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <SubPlan version="2.0">
          <Entry include="arm64-v8a CtsModule1"/>
          <Entry strict_include="arm64-v8a CtsModule2 android.test.Foo#test1"/>
          <Entry exclude="arm64-v8a CtsModule3"/>
        </SubPlan>
        """);
    setUpNonTradefedJob(
        XtsConstants.SETUP_JOB_NAME,
        TestResult.PASS,
        /* cause= */ null,
        folder.newFolder("subplan_test_gen_files").toString());
    when(jobProperties.get(SessionHandlerHelper.XTS_MODULE_NAME_PROP))
        .thenReturn(XtsConstants.SETUP_JOB_NAME);
    when(compatibilityReportMerger.mergeReports(anyList(), anyBoolean(), anyBoolean()))
        .thenReturn(Optional.of(Result.getDefaultInstance()));

    sessionResultHandlerUtil.processResult(
        resultDir,
        logDir,
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(jobInfo),
        newCtsSessionRequestInfo().toBuilder()
            .setXtsRootDir(xtsRootDir.toString())
            .setSubPlanName("strict_include_sub_plan")
            .build());

    ArgumentCaptor<Result> reportCaptor = ArgumentCaptor.forClass(Result.class);
    verify(reportCreator)
        .createReport(
            reportCaptor.capture(), any(), any(), any(), anyBoolean(), anyString(), any(), any());
    Result report = reportCaptor.getValue();
    assertThat(report.getIncludeFilterList()).containsExactly("arm64-v8a CtsModule1");
    assertThat(report.getStrictIncludeFilterList())
        .containsExactly("arm64-v8a CtsModule2 android.test.Foo#test1");
    assertThat(report.getExcludeFilterList()).containsExactly("arm64-v8a CtsModule3");
  }

  @Test
  public void processResult_withStrictIncludeSubPlan_omitsCommandLineIncludeFilters()
      throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_strict_subplan").toString());
    Path resultDir = folder.newFolder("strict_subplan_result_dir").toPath();
    Path logDir = folder.newFolder("strict_subplan_log_dir").toPath();
    Path xtsRootDir = folder.newFolder("strict_subplan_xts_root_dir").toPath();
    Path subPlansDir = Files.createDirectories(xtsRootDir.resolve("android-cts/subplans"));
    Files.writeString(
        subPlansDir.resolve("strict_include_sub_plan.xml"),
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <SubPlan version="2.0">
          <Entry include="arm64-v8a CtsModule1"/>
          <Entry strict_include="arm64-v8a CtsModule2 android.test.Foo#test1"/>
        </SubPlan>
        """);
    setUpNonTradefedJob(
        XtsConstants.SETUP_JOB_NAME,
        TestResult.PASS,
        /* cause= */ null,
        folder.newFolder("strict_subplan_test_gen_files").toString());
    when(jobProperties.get(SessionHandlerHelper.XTS_MODULE_NAME_PROP))
        .thenReturn(XtsConstants.SETUP_JOB_NAME);
    when(compatibilityReportMerger.mergeReports(anyList(), anyBoolean(), anyBoolean()))
        .thenReturn(Optional.of(Result.getDefaultInstance()));

    sessionResultHandlerUtil.processResult(
        resultDir,
        logDir,
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(jobInfo),
        newCtsSessionRequestInfo().toBuilder()
            .setXtsRootDir(xtsRootDir.toString())
            .setSubPlanName("strict_include_sub_plan")
            .addIncludeFilters("arm64-v8a CtsModule3")
            .addExcludeFilters("arm64-v8a CtsModule4")
            .build());

    ArgumentCaptor<Result> reportCaptor = ArgumentCaptor.forClass(Result.class);
    verify(reportCreator)
        .createReport(
            reportCaptor.capture(), any(), any(), any(), anyBoolean(), anyString(), any(), any());
    Result report = reportCaptor.getValue();
    // The strict include filters of the subplan replace the include filters of the command line.
    assertThat(report.getIncludeFilterList()).containsExactly("arm64-v8a CtsModule1");
    assertThat(report.getStrictIncludeFilterList())
        .containsExactly("arm64-v8a CtsModule2 android.test.Foo#test1");
    assertThat(report.getExcludeFilterList()).containsExactly("arm64-v8a CtsModule4");
  }

  @Test
  public void processResult_withSubPlanWithoutStrictInclude_keepsCommandLineIncludeFilters()
      throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_plain_subplan").toString());
    Path resultDir = folder.newFolder("plain_subplan_result_dir").toPath();
    Path logDir = folder.newFolder("plain_subplan_log_dir").toPath();
    Path xtsRootDir = folder.newFolder("plain_subplan_xts_root_dir").toPath();
    Path subPlansDir = Files.createDirectories(xtsRootDir.resolve("android-cts/subplans"));
    Files.writeString(
        subPlansDir.resolve("plain_sub_plan.xml"),
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <SubPlan version="2.0">
          <Entry include="arm64-v8a CtsModule1"/>
          <Entry exclude="arm64-v8a CtsModule2"/>
        </SubPlan>
        """);
    setUpNonTradefedJob(
        XtsConstants.SETUP_JOB_NAME,
        TestResult.PASS,
        /* cause= */ null,
        folder.newFolder("plain_subplan_test_gen_files").toString());
    when(jobProperties.get(SessionHandlerHelper.XTS_MODULE_NAME_PROP))
        .thenReturn(XtsConstants.SETUP_JOB_NAME);
    when(compatibilityReportMerger.mergeReports(anyList(), anyBoolean(), anyBoolean()))
        .thenReturn(Optional.of(Result.getDefaultInstance()));

    sessionResultHandlerUtil.processResult(
        resultDir,
        logDir,
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(jobInfo),
        newCtsSessionRequestInfo().toBuilder()
            .setXtsRootDir(xtsRootDir.toString())
            .setSubPlanName("plain_sub_plan")
            .addIncludeFilters("arm64-v8a CtsModule3")
            .addExcludeFilters("arm64-v8a CtsModule4")
            .build());

    ArgumentCaptor<Result> reportCaptor = ArgumentCaptor.forClass(Result.class);
    verify(reportCreator)
        .createReport(
            reportCaptor.capture(), any(), any(), any(), anyBoolean(), anyString(), any(), any());
    Result report = reportCaptor.getValue();
    assertThat(report.getIncludeFilterList())
        .containsExactly("arm64-v8a CtsModule3", "arm64-v8a CtsModule1");
    assertThat(report.getStrictIncludeFilterList()).isEmpty();
    assertThat(report.getExcludeFilterList())
        .containsExactly("arm64-v8a CtsModule4", "arm64-v8a CtsModule2");
  }

  @Test
  public void processResult_allNonTradefedModulesSkipped_stillAddsSkippedModulesToReport()
      throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_4").toString());
    Path resultDir = folder.newFolder("all_skipped_result_dir").toPath();
    Path logDir = folder.newFolder("all_skipped_log_dir").toPath();
    Path testGenFileDir = folder.newFolder("all_skipped_test_gen_files").toPath();

    setUpNonTradefedJob(
        /* xtsJobName= */ null,
        TestResult.SKIP,
        new MobileHarnessException(
            InfraErrorId.DM_RESERVE_BUSY_DEVICE, "Module is skipped by feature checker."),
        testGenFileDir.toString());
    when(jobProperties.getOptional(SessionHandlerHelper.XTS_MODULE_NAME_PROP))
        .thenReturn(Optional.of("CtsNpuManagerMoblyTestCases"));
    when(jobProperties.get(SessionHandlerHelper.XTS_MODULE_NAME_PROP))
        .thenReturn("CtsNpuManagerMoblyTestCases");
    when(jobProperties.get(SessionHandlerHelper.XTS_MODULE_ABI_PROP)).thenReturn("arm64-v8a");

    sessionResultHandlerUtil.processResult(
        resultDir,
        logDir,
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(jobInfo),
        newCtsSessionRequestInfo());

    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<List<Result>> reportListCaptor = ArgumentCaptor.forClass(List.class);
    verify(compatibilityReportMerger)
        .mergeReports(reportListCaptor.capture(), eq(true), anyBoolean());

    ImmutableList<Module> modules =
        reportListCaptor.getValue().stream()
            .flatMap(r -> r.getModuleInfoList().stream())
            .collect(toImmutableList());
    assertThat(modules).hasSize(1);
    assertThat(modules.get(0).getName()).isEqualTo("CtsNpuManagerMoblyTestCases");
    assertThat(modules.get(0).getAbi()).isEqualTo("arm64-v8a");
    assertThat(modules.get(0).getSkipped()).isTrue();

    // The skipped module is a real module, so its parsed report is still merged. That report is
    // what carries the build/suite metadata (suite name, plan, fingerprint, start/end); the
    // skipped-module entries asserted above carry none of it.
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<List<MoblyReportInfo>> moblyReportInfosCaptor =
        ArgumentCaptor.forClass(List.class);
    verify(compatibilityReportMerger)
        .mergeMoblyReports(moblyReportInfosCaptor.capture(), anyBoolean());
    assertThat(moblyReportInfosCaptor.getValue()).hasSize(1);
  }

  @Test
  public void processResult_skippedNonTradefedModuleWithoutAbi_addsSkippedModuleWithoutAbi()
      throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp_dir_root_5").toString());
    Path resultDir = folder.newFolder("skipped_no_abi_result_dir").toPath();
    Path logDir = folder.newFolder("skipped_no_abi_log_dir").toPath();
    Path testGenFileDir = folder.newFolder("skipped_no_abi_test_gen_files").toPath();

    setUpNonTradefedJob(
        /* xtsJobName= */ null,
        TestResult.SKIP,
        new MobileHarnessException(
            InfraErrorId.DM_RESERVE_BUSY_DEVICE, "Module is skipped by feature checker."),
        testGenFileDir.toString());
    when(jobProperties.getOptional(SessionHandlerHelper.XTS_MODULE_NAME_PROP))
        .thenReturn(Optional.of("CtsHostMoblyTestCases"));
    when(jobProperties.get(SessionHandlerHelper.XTS_MODULE_NAME_PROP))
        .thenReturn("CtsHostMoblyTestCases");
    // SessionRequestHandlerUtil only sets XTS_MODULE_ABI_PROP for modules with an ABI.
    when(jobProperties.get(SessionHandlerHelper.XTS_MODULE_ABI_PROP)).thenReturn(null);

    sessionResultHandlerUtil.processResult(
        resultDir,
        logDir,
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(jobInfo),
        newCtsSessionRequestInfo());

    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<List<Result>> reportListCaptor = ArgumentCaptor.forClass(List.class);
    verify(compatibilityReportMerger)
        .mergeReports(reportListCaptor.capture(), eq(true), anyBoolean());

    ImmutableList<Module> modules =
        reportListCaptor.getValue().stream()
            .flatMap(r -> r.getModuleInfoList().stream())
            .collect(toImmutableList());
    assertThat(modules).hasSize(1);
    assertThat(modules.get(0).getName()).isEqualTo("CtsHostMoblyTestCases");
    assertThat(modules.get(0).hasAbi()).isFalse();
    assertThat(modules.get(0).getSkipped()).isTrue();
    assertThat(modules.get(0).getDone()).isTrue();
  }

  @Test
  public void isSessionCompleted_onlyPreconditionJobPassed_returnsFalse() throws Exception {
    for (String jobName :
        ImmutableList.of(XtsConstants.SETUP_JOB_NAME, XtsConstants.TEARDOWN_JOB_NAME)) {
      setUpNonTradefedJob(jobName, TestResult.PASS, /* cause= */ null, /* genFileDir= */ null);

      assertThat(sessionResultHandlerUtil.isSessionCompleted(ImmutableList.of(jobInfo))).isFalse();
    }
  }

  @Test
  public void isSessionCompleted_realModuleJobPassed_returnsTrue() throws Exception {
    setUpNonTradefedJob(
        /* xtsJobName= */ null, TestResult.PASS, /* cause= */ null, /* genFileDir= */ null);

    assertThat(sessionResultHandlerUtil.isSessionCompleted(ImmutableList.of(jobInfo))).isTrue();
  }

  /**
   * Stubs {@link #jobInfo} as a non-Tradefed job whose single test ends with {@code testResult}.
   *
   * @param xtsJobName value of the {@code xts_job_name} property, or {@code null} if unset (i.e. a
   *     real module job rather than a SETUP/TEARDOWN precondition job)
   * @param genFileDir the test gen file dir, or {@code null} if the test doesn't need one
   */
  private void setUpNonTradefedJob(
      @Nullable String xtsJobName,
      TestResult testResult,
      @Nullable MobileHarnessException cause,
      @Nullable String genFileDir)
      throws MobileHarnessException {
    TestInfos testInfos = mock(TestInfos.class);
    com.google.devtools.mobileharness.api.model.job.out.Result result =
        mock(com.google.devtools.mobileharness.api.model.job.out.Result.class);
    when(jobProperties.getBoolean(Job.IS_XTS_NON_TF_JOB)).thenReturn(Optional.of(true));
    when(jobProperties.get(XtsConstants.XTS_JOB_NAME)).thenReturn(xtsJobName);
    when(jobInfo.params()).thenReturn(mock(Params.class));
    when(jobInfo.tests()).thenReturn(testInfos);
    when(testInfos.getAll()).thenReturn(ImmutableListMultimap.of("test_id", testInfo));
    when(testInfo.resultWithCause()).thenReturn(result);
    when(jobInfo.resultWithCause()).thenReturn(result);
    when(result.get()).thenReturn(ResultTypeWithCause.create(testResult, cause));
    if (genFileDir != null) {
      when(testInfo.getGenFileDir()).thenReturn(genFileDir);
    }
    when(sessionInfo.getSessionId()).thenReturn("session_id");
  }

  /**
   * Creates a mocked Tradefed {@link JobInfo} with a single test and optional {@code
   * test_result.xml} and expanded Tradefed modules property.
   */
  private JobInfo createTradefedJob(
      String testId,
      TestResult testResult,
      Path genFileDir,
      boolean createResultXml,
      String expandedModules)
      throws Exception {
    if (createResultXml) {
      Path tfResultDir =
          Files.createDirectories(
              genFileDir.resolve("android-cts-gen-files/results/2025.01.01_12.00.00"));
      Files.createFile(tfResultDir.resolve(SessionHandlerHelper.TEST_RESULT_XML_FILE_NAME));
    }
    JobInfo tfJobInfo = mock(JobInfo.class);
    TestInfo tfTestInfo = mock(TestInfo.class);
    TestLocator tfTestLocator = mock(TestLocator.class);
    TestInfos tfTestInfos = mock(TestInfos.class);
    Properties tfJobProperties = mock(Properties.class);
    Properties tfTestProperties = mock(Properties.class);
    com.google.devtools.mobileharness.api.model.job.out.Result result =
        mock(com.google.devtools.mobileharness.api.model.job.out.Result.class);
    ResultTypeWithCause resultTypeWithCause =
        ResultTypeWithCause.create(
            testResult,
            testResult == TestResult.ERROR
                ? new MobileHarnessException(
                    InfraErrorId.DM_RESERVE_BUSY_DEVICE, "Device is not available.")
                : null);

    when(tfJobInfo.properties()).thenReturn(tfJobProperties);
    when(tfJobInfo.type()).thenReturn(jobType);
    when(tfJobInfo.tests()).thenReturn(tfTestInfos);
    when(tfJobInfo.resultWithCause()).thenReturn(result);
    when(tfJobProperties.getBoolean(Job.IS_XTS_TF_JOB)).thenReturn(Optional.of(true));
    when(tfJobProperties.getBoolean(Job.IS_XTS_NON_TF_JOB)).thenReturn(Optional.of(false));
    when(tfTestInfos.getAll()).thenReturn(ImmutableListMultimap.of(testId, tfTestInfo));
    when(tfTestInfo.jobInfo()).thenReturn(tfJobInfo);
    when(tfTestInfo.locator()).thenReturn(tfTestLocator);
    when(tfTestLocator.getId()).thenReturn(testId);
    when(tfTestInfo.properties()).thenReturn(tfTestProperties);
    when(tfTestInfo.resultWithCause()).thenReturn(result);
    when(result.get()).thenReturn(resultTypeWithCause);
    when(tfTestInfo.getGenFileDir()).thenReturn(genFileDir.toString());
    when(tfTestProperties.getOptional(
            XtsConstants.TRADEFED_FILTERED_EXPANDED_MODULES_FOR_TEST_PROPERTY_KEY))
        .thenReturn(Optional.of(expandedModules));
    return tfJobInfo;
  }

  /**
   * Creates a {@link SessionResultHandlerUtil} wired with real {@link CompatibilityReportMerger}
   * and {@link RetryReportMerger} instances to verify end-to-end report merging behavior.
   */
  private SessionResultHandlerUtil createSessionResultHandlerUtilWithRealMergers() {
    return Guice.createInjector(
            new AbstractModule() {
              @Override
              protected void configure() {
                bind(CompatibilityReportCreator.class).toInstance(reportCreator);
                bind(PreviousResultLoader.class).toInstance(previousResultLoader);
                bind(SessionInfo.class).toInstance(sessionInfo);
                bind(LocalFileUtil.class).toInstance(localFileUtil);
                bind(Clock.class).toInstance(Clock.systemUTC());
                bind(ListeningExecutorService.class).toInstance(newDirectExecutorService());
              }

              @Provides
              XMLInputFactory provideXmlInputFactory() {
                return XMLInputFactory.newInstance();
              }
            })
        .getInstance(SessionResultHandlerUtil.class);
  }

  /**
   * Creates a mocked non-Tradefed (Mobly) {@link JobInfo} with a single test and its own {@code
   * genFileDir}.
   */
  private JobInfo createNonTradefedJob(
      String testId,
      String moduleName,
      TestResult testResult,
      @Nullable MobileHarnessException cause,
      Path genFileDir)
      throws Exception {
    JobInfo nonTfJobInfo = mock(JobInfo.class);
    TestInfo nonTfTestInfo = mock(TestInfo.class);
    TestLocator nonTfTestLocator = mock(TestLocator.class);
    TestInfos nonTfTestInfos = mock(TestInfos.class);
    Properties nonTfJobProperties = mock(Properties.class);
    Properties nonTfTestProperties = mock(Properties.class);
    com.google.devtools.mobileharness.api.model.job.out.Result result =
        mock(com.google.devtools.mobileharness.api.model.job.out.Result.class);

    when(nonTfJobInfo.properties()).thenReturn(nonTfJobProperties);
    when(nonTfJobInfo.type()).thenReturn(jobType);
    when(nonTfJobInfo.params()).thenReturn(mock(Params.class));
    when(nonTfJobInfo.tests()).thenReturn(nonTfTestInfos);
    when(nonTfJobInfo.resultWithCause()).thenReturn(result);
    when(nonTfJobProperties.getBoolean(Job.IS_XTS_TF_JOB)).thenReturn(Optional.of(false));
    when(nonTfJobProperties.getBoolean(Job.IS_XTS_NON_TF_JOB)).thenReturn(Optional.of(true));
    when(nonTfJobProperties.get(XtsConstants.XTS_JOB_NAME)).thenReturn(null);
    when(nonTfJobProperties.get(SessionHandlerHelper.XTS_MODULE_NAME_PROP)).thenReturn(moduleName);
    when(nonTfJobProperties.getOptional(SessionHandlerHelper.XTS_MODULE_NAME_PROP))
        .thenReturn(Optional.of(moduleName));
    when(nonTfTestInfos.getAll()).thenReturn(ImmutableListMultimap.of(testId, nonTfTestInfo));
    when(nonTfTestInfo.jobInfo()).thenReturn(nonTfJobInfo);
    when(nonTfTestInfo.locator()).thenReturn(nonTfTestLocator);
    when(nonTfTestLocator.getId()).thenReturn(testId);
    when(nonTfTestInfo.properties()).thenReturn(nonTfTestProperties);
    when(nonTfTestInfo.resultWithCause()).thenReturn(result);
    when(result.get()).thenReturn(ResultTypeWithCause.create(testResult, cause));
    when(nonTfTestInfo.getGenFileDir()).thenReturn(genFileDir.toString());
    return nonTfJobInfo;
  }

  private static SessionRequestInfo newCtsSessionRequestInfo() {
    return SessionRequestInfo.newBuilder()
        .setTestPlan("cts")
        .setCommandLineArgs("cts")
        .setXtsRootDir("xtsRootDir")
        .setXtsType("cts")
        .build();
  }

  @Test
  public void processResult_incrementalStoreWithoutXml_convertsStoreAndCopiesDeviceInfoAndSetsArgs()
      throws Exception {
    IncrementalDirs dirs = newIncrementalDirs();
    Path latestResultLink = folder.getRoot().toPath().resolve("latest_1");
    String rawTfArgs = "cts --incremental-proto-result:store-dir " + dirs.storeDir();
    Result storeResult =
        newTfStoreResult("CtsMod1", /* done= */ true).toBuilder()
            .addAttribute(
                Attribute.newBuilder()
                    .setKey(XmlConstants.COMMAND_LINE_ARGS)
                    .setValue(rawTfArgs)
                    .build())
            .build();
    when(incrementalResultConverter.convert(dirs.storeDir(), /* skipDeviceInfo= */ false))
        .thenReturn(Optional.of(storeResult));
    when(compatibilityReportMerger.mergeReports(anyList(), eq(true), eq(false)))
        .thenReturn(Optional.of(storeResult));

    Path deviceInfoDir = dirs.testGenDir().resolve("device-info-files");
    Files.createDirectories(deviceInfoDir);
    Files.createFile(deviceInfoDir.resolve("PackageDeviceInfo.deviceinfo.json"));
    Path reportLogDir =
        dirs.testGenDir().resolve("android-cts-gen-files/results/2026.01.01/report-log-files");
    Files.createDirectories(reportLogDir);
    Files.createFile(reportLogDir.resolve("Sample.reportlog.json"));
    setUpTradefedJob(TestResult.PASS, dirs.testGenDir(), "arm64-v8a CtsMod1");

    Optional<Result> result =
        sessionResultHandlerUtil.processResult(
            dirs.resultDir(),
            dirs.logDir(),
            latestResultLink,
            /* latestLogLink= */ null,
            ImmutableList.of(jobInfo),
            newIncrementalCtsRequest(dirs.storeDir()).toBuilder()
                .setCommandLineArgs("cts -m CtsMod1")
                .build());

    assertThat(result).isPresent();
    assertThat(result.get().getModuleInfoList()).hasSize(1);
    assertThat(result.get().getModuleInfo(0).getName()).isEqualTo("CtsMod1");
    assertThat(result.get().getModuleInfo(0).getDone()).isTrue();
    assertThat(result.get().getAttributeList())
        .contains(
            Attribute.newBuilder()
                .setKey(XmlConstants.COMMAND_LINE_ARGS)
                .setValue("cts -m CtsMod1")
                .build());
    assertThat(result.get().getAttributeList())
        .doesNotContain(
            Attribute.newBuilder()
                .setKey(XmlConstants.COMMAND_LINE_ARGS)
                .setValue(rawTfArgs)
                .build());
    assertThat(
            Files.exists(
                dirs.resultDir().resolve("device-info-files/PackageDeviceInfo.deviceinfo.json")))
        .isTrue();
    assertThat(Files.exists(dirs.resultDir().resolve("report-log-files/Sample.reportlog.json")))
        .isTrue();
    assertThat(Files.readSymbolicLink(latestResultLink)).isEqualTo(dirs.resultDir());
    verify(incrementalResultConverter).convert(dirs.storeDir(), /* skipDeviceInfo= */ false);
    verify(compatibilityReportMerger, never()).mergeResultBundles(anyList(), anyBoolean());
  }

  @Test
  public void processResult_noIncrementalStoreAndNoReport_stillUpdatesLatestLink()
      throws Exception {
    IncrementalDirs dirs = newIncrementalDirs();
    Path prevResultDir = folder.newFolder("prev_result_no_inc").toPath();
    Path latestResultLink = folder.getRoot().toPath().resolve("latest_no_inc");
    Files.createSymbolicLink(latestResultLink, prevResultDir);

    Optional<Result> result =
        sessionResultHandlerUtil.processResult(
            dirs.resultDir(),
            dirs.logDir(),
            latestResultLink,
            /* latestLogLink= */ null,
            ImmutableList.of(),
            newCtsSessionRequestInfo());

    assertThat(result).isEmpty();
    assertThat(Files.readSymbolicLink(latestResultLink)).isEqualTo(dirs.resultDir());
  }

  @Test
  public void processResult_corruptSessionMetadataWithValidStore_stillWritesReportWithoutSynthesis()
      throws Exception {
    IncrementalDirs dirs = newIncrementalDirs();
    Result storeResult = newTfStoreResult("CtsMod1", /* done= */ true);
    when(incrementalResultConverter.convert(dirs.storeDir(), /* skipDeviceInfo= */ false))
        .thenReturn(Optional.of(storeResult));
    when(compatibilityReportMerger.mergeReports(anyList(), eq(true), eq(false)))
        .thenReturn(Optional.of(storeResult));
    Files.createDirectories(dirs.storeDir());
    Files.write(
        dirs.storeDir().resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME),
        new byte[] {(byte) 0xFF, (byte) 0xFF, 0x01});
    setUpTradefedJob(TestResult.PASS, dirs.testGenDir(), "arm64-v8a CtsMod1");

    Optional<Result> result =
        sessionResultHandlerUtil.processResult(
            dirs.resultDir(),
            dirs.logDir(),
            /* latestResultLink= */ null,
            /* latestLogLink= */ null,
            ImmutableList.of(jobInfo),
            newIncrementalCtsRequest(dirs.storeDir()));

    assertThat(result).isPresent();
    verify(compatibilityReportMerger).mergeReports(reportListCaptor.capture(), eq(true), eq(false));
    assertThat(reportListCaptor.getValue()).containsExactly(storeResult);
    verify(reportCreator)
        .createReport(
            any(), any(), eq(dirs.resultDir()), any(), anyBoolean(), anyString(), any(), any());
  }

  @Test
  public void processResult_dualOutputXmlAndStore_prefersStoreWithoutDoubleCounting()
      throws Exception {
    IncrementalDirs dirs = newIncrementalDirs();
    Result storeResult = newTfStoreResult("CtsFromStore", /* done= */ true);
    when(incrementalResultConverter.convert(dirs.storeDir(), /* skipDeviceInfo= */ false))
        .thenReturn(Optional.of(storeResult));
    writeSessionMetadata(
        dirs.storeDir(),
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts")
            .setHasTfModule(true)
            .build());
    Path xmlDir = dirs.testGenDir().resolve("android-cts-gen-files/results/2026.01.01");
    Files.createDirectories(xmlDir);
    Files.writeString(xmlDir.resolve("test_result.xml"), "<Result/>");
    setUpTradefedJob(TestResult.PASS, dirs.testGenDir(), "arm64-v8a CtsFromStore");

    sessionResultHandlerUtil.processResult(
        dirs.resultDir(),
        dirs.logDir(),
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(jobInfo),
        newIncrementalCtsRequest(dirs.storeDir()));

    verify(compatibilityReportMerger, never()).mergeResultBundles(anyList(), anyBoolean());
    verify(compatibilityReportMerger)
        .mergeReports(reportListCaptor.capture(), eq(true), anyBoolean());
    assertThat(reportListCaptor.getValue()).containsExactly(storeResult);
  }

  @Test
  public void processResult_emptyPlanPassTfJobWithoutInvocationPb_skipsUnexecutedModules()
      throws Exception {
    IncrementalDirs dirs = newIncrementalDirs();
    Result otherJobResult = newOtherJobStoreResult();
    when(incrementalResultConverter.convert(dirs.storeDir(), /* skipDeviceInfo= */ false))
        .thenReturn(Optional.of(otherJobResult));
    writeSessionMetadata(
        dirs.storeDir(),
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts")
            .setHasTfModule(true)
            .build());
    setUpTradefedJob(TestResult.PASS, dirs.testGenDir(), "arm64-v8a CtsMod1");

    sessionResultHandlerUtil.processResult(
        dirs.resultDir(),
        dirs.logDir(),
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(jobInfo),
        newIncrementalCtsRequest(dirs.storeDir()));

    verify(compatibilityReportMerger)
        .mergeReports(reportListCaptor.capture(), eq(true), anyBoolean());
    assertThat(reportListCaptor.getValue()).containsExactly(otherJobResult);
  }

  @Test
  public void processResult_firstRunNonPassTfJobWithoutInvocationPb_includesUnexecutedModules()
      throws Exception {
    IncrementalDirs dirs = newIncrementalDirs();
    Result otherJobResult = newOtherJobStoreResult();
    when(incrementalResultConverter.convert(dirs.storeDir(), /* skipDeviceInfo= */ false))
        .thenReturn(Optional.of(otherJobResult));
    writeSessionMetadata(
        dirs.storeDir(),
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts")
            .setHasTfModule(true)
            .build());
    setUpTradefedJob(TestResult.ERROR, dirs.testGenDir(), "arm64-v8a CtsMod1");

    sessionResultHandlerUtil.processResult(
        dirs.resultDir(),
        dirs.logDir(),
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(jobInfo),
        newIncrementalCtsRequest(dirs.storeDir()));

    verify(compatibilityReportMerger)
        .mergeReports(reportListCaptor.capture(), eq(true), anyBoolean());
    assertThat(reportListCaptor.getValue()).hasSize(2);
    assertThat(reportListCaptor.getValue().get(0)).isEqualTo(otherJobResult);
    assertThat(reportListCaptor.getValue().get(1).getModuleInfo(0).getName()).isEqualTo("CtsMod1");
    assertThat(reportListCaptor.getValue().get(1).getModuleInfo(0).getDone()).isFalse();
  }

  @Test
  public void processResult_incrementalRetryNonPassWithoutInvocationPb_skipsUnexecutedAndSetsArgs()
      throws Exception {
    IncrementalDirs dirs = newIncrementalDirs();
    writeSessionMetadata(
        dirs.storeDir(),
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts -m CtsOrig")
            .setHasTfModule(true)
            .build());
    setUpTradefedJob(TestResult.ERROR, dirs.testGenDir(), "arm64-v8a CtsMod1");

    Result previousResult =
        Result.newBuilder()
            .addAttribute(
                Attribute.newBuilder()
                    .setKey(XmlConstants.COMMAND_LINE_ARGS)
                    .setValue("old_args")
                    .build())
            .addAttribute(
                Attribute.newBuilder().setKey(XmlConstants.SUITE_PLAN_ATTR).setValue("cts").build())
            .build();
    when(retryReportMerger.mergeReports(any(), any(), any(), any(), any(), any()))
        .thenReturn(MergedResult.of(previousResult, previousResult, /* retryResult= */ null));

    Optional<Result> result =
        sessionResultHandlerUtil.processResult(
            dirs.resultDir(),
            dirs.logDir(),
            /* latestResultLink= */ null,
            /* latestLogLink= */ null,
            ImmutableList.of(jobInfo),
            newIncrementalRetryRequest(dirs.storeDir()));

    verify(incrementalResultConverter).convert(dirs.storeDir(), /* skipDeviceInfo= */ true);
    verify(compatibilityReportMerger)
        .mergeReports(reportListCaptor.capture(), eq(true), anyBoolean());
    assertThat(reportListCaptor.getValue()).isEmpty();
    assertThat(result).isPresent();
    assertThat(result.get().getAttributeList())
        .contains(
            Attribute.newBuilder()
                .setKey(XmlConstants.COMMAND_LINE_ARGS)
                .setValue("cts -m CtsOrig")
                .build());
    assertThat(result.get().getAttributeList())
        .doesNotContain(
            Attribute.newBuilder()
                .setKey(XmlConstants.COMMAND_LINE_ARGS)
                .setValue("old_args")
                .build());
  }

  @Test
  public void
      processResult_incrementalRetryWithExpectedNonTfModule_doesNotSynthesizeUnexecutedMobly()
          throws Exception {
    IncrementalDirs dirs = newIncrementalDirs();
    Result storeResult =
        newTfStoreResult("CtsMod1", /* done= */ true).toBuilder().clearBuild().build();
    when(incrementalResultConverter.convert(dirs.storeDir(), /* skipDeviceInfo= */ true))
        .thenReturn(Optional.of(storeResult));
    when(compatibilityReportMerger.mergeReports(anyList(), eq(true), eq(false)))
        .thenReturn(Optional.of(storeResult));
    writeSessionMetadata(
        dirs.storeDir(),
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts")
            .setHasTfModule(true)
            .setHasNonTfModule(true)
            .addExpectedNonTfModules(
                PlannedModule.newBuilder().setAbi("arm64-v8a").setName("MoblyFailedInPrev"))
            .build());
    setUpTradefedJob(TestResult.PASS, dirs.testGenDir(), "arm64-v8a CtsMod1");

    Result previousResult =
        Result.newBuilder()
            .addAttribute(
                Attribute.newBuilder().setKey(XmlConstants.SUITE_PLAN_ATTR).setValue("cts").build())
            .build();
    when(retryReportMerger.mergeReports(any(), any(), any(), any(), any(), any()))
        .thenReturn(MergedResult.of(previousResult, previousResult, /* retryResult= */ null));

    sessionResultHandlerUtil.processResult(
        dirs.resultDir(),
        dirs.logDir(),
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(jobInfo),
        newIncrementalRetryRequest(dirs.storeDir()));

    verify(incrementalResultConverter).convert(dirs.storeDir(), /* skipDeviceInfo= */ true);
    verify(compatibilityReportMerger).mergeReports(reportListCaptor.capture(), eq(true), eq(false));
    assertThat(reportListCaptor.getValue()).containsExactly(storeResult);
    verify(retryReportMerger).mergeReports(any(), any(), any(), any(), eq(storeResult), any());
  }

  @Test
  public void processResult_killedTfWithPartialStore_writesIncompleteReport() throws Exception {
    IncrementalDirs dirs = newIncrementalDirs();
    Path latestResultLink = folder.getRoot().toPath().resolve("latest_killed");
    Path jobStoreDir = dirs.storeDir().resolve(XtsConstants.STATIC_XTS_JOB_NAME);
    Files.createDirectories(jobStoreDir);
    Files.createFile(jobStoreDir.resolve(XtsConstants.INCREMENTAL_INVOCATION_FILE_NAME));
    Result incompleteResult = newTfStoreResult("CtsMod1", /* done= */ false);
    when(incrementalResultConverter.convert(dirs.storeDir(), /* skipDeviceInfo= */ false))
        .thenReturn(Optional.of(incompleteResult));
    when(compatibilityReportMerger.mergeReports(anyList(), eq(true), eq(false)))
        .thenReturn(Optional.of(incompleteResult));
    writeSessionMetadata(
        dirs.storeDir(),
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts")
            .setHasTfModule(true)
            .build());
    setUpTradefedJob(TestResult.ERROR, dirs.testGenDir(), "arm64-v8a CtsMod1");

    Optional<Result> result =
        sessionResultHandlerUtil.processResult(
            dirs.resultDir(),
            dirs.logDir(),
            latestResultLink,
            /* latestLogLink= */ null,
            ImmutableList.of(jobInfo),
            newIncrementalCtsRequest(dirs.storeDir()));

    assertThat(result).isPresent();
    assertThat(result.get().getModuleInfoList()).hasSize(1);
    assertThat(result.get().getModuleInfo(0).getDone()).isFalse();
    verify(compatibilityReportMerger).mergeReports(reportListCaptor.capture(), eq(true), eq(false));
    assertThat(reportListCaptor.getValue()).containsExactly(incompleteResult);
    verify(reportCreator)
        .createReport(
            any(), any(), eq(dirs.resultDir()), any(), anyBoolean(), anyString(), any(), any());
    assertThat(Files.readSymbolicLink(latestResultLink)).isEqualTo(dirs.resultDir());
  }

  @Test
  public void
      processResult_gracefulCancelDuringStaticXts_synthesizesMoblyModulesAndSetsReportProperties()
          throws Exception {
    IncrementalDirs dirs = newIncrementalDirs();
    Result storeResult = newTfStoreResult("CtsMod1", /* done= */ true);
    when(incrementalResultConverter.convert(dirs.storeDir(), /* skipDeviceInfo= */ false))
        .thenReturn(Optional.of(storeResult));
    when(compatibilityReportMerger.mergeReports(anyList(), eq(true), eq(false)))
        .thenReturn(Optional.of(storeResult));
    writeSessionMetadata(
        dirs.storeDir(),
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts")
            .setHasTfModule(true)
            .setHasNonTfModule(true)
            .addExpectedNonTfModules(
                PlannedModule.newBuilder().setAbi("arm64-v8a").setName("MoblyWithAbi"))
            .addExpectedNonTfModules(PlannedModule.newBuilder().setName("MoblyHost[instant]"))
            .build());
    setUpTradefedJob(TestResult.PASS, dirs.testGenDir(), "arm64-v8a CtsMod1");

    sessionResultHandlerUtil.processResult(
        dirs.resultDir(),
        dirs.logDir(),
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(jobInfo),
        newIncrementalCtsRequest(dirs.storeDir()));

    verify(compatibilityReportMerger).mergeReports(reportListCaptor.capture(), eq(true), eq(false));
    assertThat(reportListCaptor.getValue()).hasSize(2);
    assertThat(reportListCaptor.getValue().get(0)).isEqualTo(storeResult);
    assertThat(reportListCaptor.getValue().get(1).getModuleInfoList())
        .containsExactly(
            Module.newBuilder()
                .setName("MoblyWithAbi")
                .setAbi("arm64-v8a")
                .setDone(false)
                .setIsNonTfModule(true)
                .setPassed(0)
                .setTotalTests(0)
                .build(),
            Module.newBuilder()
                .setName("MoblyHost[instant]")
                .setDone(false)
                .setIsNonTfModule(true)
                .setPassed(0)
                .setTotalTests(0)
                .build())
        .inOrder();

    verify(reportCreator)
        .createReport(
            any(),
            any(),
            eq(dirs.resultDir()),
            any(),
            anyBoolean(),
            anyString(),
            reportPropsCaptor.capture(),
            any());
    assertThat(reportPropsCaptor.getValue())
        .containsEntry(SuiteCommon.TEST_REPORT_PROPERTY_HAS_NON_TF_MODULE, "true");
    assertThat(reportPropsCaptor.getValue())
        .containsEntry(SuiteCommon.TEST_REPORT_PROPERTY_HAS_TF_MODULE, "true");
  }

  @Test
  public void processResult_earlyKillMissingBuildInfo_leavesReportNullAndLatestUntouched()
      throws Exception {
    IncrementalDirs dirs = newIncrementalDirs();
    Path prevResultDir = folder.newFolder("prev_result_dir").toPath();
    Path latestResultLink = folder.getRoot().toPath().resolve("latest_preserved");
    Files.createSymbolicLink(latestResultLink, prevResultDir);
    Path jobStoreDir = dirs.storeDir().resolve(XtsConstants.STATIC_XTS_JOB_NAME);
    Files.createDirectories(jobStoreDir);
    Files.createFile(jobStoreDir.resolve(XtsConstants.INCREMENTAL_INVOCATION_FILE_NAME));
    // The converter drops stores without a device build fingerprint when skipDeviceInfo is false
    // (see IncrementalResultConverter#convert).
    when(incrementalResultConverter.convert(dirs.storeDir(), /* skipDeviceInfo= */ false))
        .thenReturn(Optional.empty());
    writeSessionMetadata(
        dirs.storeDir(),
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts")
            .setHasTfModule(true)
            .setHasNonTfModule(true)
            .addExpectedNonTfModules(
                PlannedModule.newBuilder().setAbi("arm64-v8a").setName("MoblyMod1"))
            .build());
    setUpTradefedJob(TestResult.PASS, dirs.testGenDir(), "arm64-v8a CtsMod1");

    Optional<Result> result =
        sessionResultHandlerUtil.processResult(
            dirs.resultDir(),
            dirs.logDir(),
            latestResultLink,
            /* latestLogLink= */ null,
            ImmutableList.of(jobInfo),
            newIncrementalCtsRequest(dirs.storeDir()));

    verify(compatibilityReportMerger).mergeReports(reportListCaptor.capture(), eq(true), eq(false));
    assertThat(reportListCaptor.getValue()).isEmpty();
    assertThat(result).isEmpty();
    verify(reportCreator, never())
        .createReport(any(), any(), any(), any(), anyBoolean(), anyString(), any(), any());
    assertThat(Files.readSymbolicLink(latestResultLink)).isEqualTo(prevResultDir);
  }

  @Test
  public void processResult_skipDeviceInfoWithExpectedMobly_synthesizesMoblyModules()
      throws Exception {
    IncrementalDirs dirs = newIncrementalDirs();
    writeSessionMetadata(
        dirs.storeDir(),
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts")
            .setHasNonTfModule(true)
            .addExpectedNonTfModules(PlannedModule.newBuilder().setName("MoblySkipDev"))
            .build());

    sessionResultHandlerUtil.processResult(
        dirs.resultDir(),
        dirs.logDir(),
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(),
        newIncrementalCtsRequest(dirs.storeDir()).toBuilder().setSkipDeviceInfo(true).build());

    verify(compatibilityReportMerger).mergeReports(reportListCaptor.capture(), eq(true), eq(true));
    assertThat(reportListCaptor.getValue()).hasSize(1);
    Result synthesizedReport = reportListCaptor.getValue().get(0);
    assertThat(synthesizedReport.getModuleInfoList())
        .containsExactly(
            Module.newBuilder()
                .setName("MoblySkipDev")
                .setDone(false)
                .setIsNonTfModule(true)
                .setPassed(0)
                .setTotalTests(0)
                .build());
    assertThat(synthesizedReport.getSummary().getModulesTotal()).isEqualTo(1);
    assertThat(synthesizedReport.getSummary().getModulesDone()).isEqualTo(0);
  }

  @Test
  public void processResult_expectedMoblyAlreadyReported_synthesizesOnlyMissingMoblyModule()
      throws Exception {
    IncrementalDirs dirs = newIncrementalDirs();
    writeSessionMetadata(
        dirs.storeDir(),
        IncrementalSessionMetadata.newBuilder()
            .setHasNonTfModule(true)
            .addExpectedNonTfModules(
                PlannedModule.newBuilder().setAbi("arm64-v8a").setName("MoblySkipped"))
            .addExpectedNonTfModules(
                PlannedModule.newBuilder().setAbi("arm64-v8a").setName("MoblyNotStarted"))
            .build());
    setUpNonTradefedJob(
        /* xtsJobName= */ null,
        TestResult.SKIP,
        new MobileHarnessException(
            InfraErrorId.DM_RESERVE_BUSY_DEVICE, "Module is skipped by feature checker."),
        dirs.testGenDir().toString());
    when(jobProperties.getOptional(SessionHandlerHelper.XTS_MODULE_NAME_PROP))
        .thenReturn(Optional.of("MoblySkipped"));
    when(jobProperties.get(SessionHandlerHelper.XTS_MODULE_NAME_PROP)).thenReturn("MoblySkipped");
    when(jobProperties.get(SessionHandlerHelper.XTS_MODULE_ABI_PROP)).thenReturn("arm64-v8a");

    sessionResultHandlerUtil.processResult(
        dirs.resultDir(),
        dirs.logDir(),
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(jobInfo),
        newIncrementalCtsRequest(dirs.storeDir()).toBuilder().setSkipDeviceInfo(true).build());

    verify(compatibilityReportMerger).mergeReports(reportListCaptor.capture(), eq(true), eq(true));
    assertThat(
            reportListCaptor.getValue().stream()
                .flatMap(report -> report.getModuleInfoList().stream())
                .map(Module::getName))
        .containsExactly("MoblySkipped", "MoblyNotStarted");
  }

  @Test
  public void processResult_moblyOnlySessionWithoutStore_reportsNoTfModule() throws Exception {
    IncrementalDirs dirs = newIncrementalDirs();
    setUpNonTradefedJob(
        /* xtsJobName= */ null, TestResult.PASS, /* cause= */ null, dirs.testGenDir().toString());
    when(compatibilityReportMerger.mergeReports(anyList(), eq(true), anyBoolean()))
        .thenReturn(Optional.of(Result.getDefaultInstance()));

    sessionResultHandlerUtil.processResult(
        dirs.resultDir(),
        dirs.logDir(),
        /* latestResultLink= */ null,
        /* latestLogLink= */ null,
        ImmutableList.of(jobInfo),
        newCtsSessionRequestInfo());

    verify(reportCreator)
        .createReport(
            any(),
            any(),
            any(),
            any(),
            anyBoolean(),
            anyString(),
            reportPropsCaptor.capture(),
            any());
    assertThat(reportPropsCaptor.getValue())
        .containsAtLeast(
            SuiteCommon.TEST_REPORT_PROPERTY_HAS_NON_TF_MODULE, "true",
            SuiteCommon.TEST_REPORT_PROPERTY_HAS_TF_MODULE, "false");
  }

  @Test
  public void processResult_incrementalRetryWithBaseline_mergesStoreAndComputesStats()
      throws Exception {
    IncrementalDirs dirs = newIncrementalDirs();
    Path jobStoreDir = dirs.storeDir().resolve(XtsConstants.STATIC_XTS_JOB_NAME);

    // Retry TF invocation runs with --skip-device-info true, so invocation.pb has no build
    // fingerprint and no device serial. CtsKilledNoPassMod is planned but killed before writing
    // its module record.
    IncrementalStoreTestHelper.writeInvocationPb(
        jobStoreDir,
        /* buildFingerprint= */ null,
        "arm64-v8a CtsPartialFailMod:1",
        "arm64-v8a CtsKilledNoPassMod:1");
    IncrementalStoreTestHelper.writeModuleRecord(
        jobStoreDir,
        "arm64-v8a",
        "CtsPartialFailMod",
        ImmutableMap.of("android.test.SampleTest#testFail", TestStatus.PASS));
    writeSessionMetadata(
        dirs.storeDir(),
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts --shard-count 2")
            .setTestPlan("cts")
            .setHasTfModule(true)
            .build());

    Result baseline =
        Result.newBuilder()
            .setBuild(BuildInfo.newBuilder().setBuildFingerprint("fp-parent"))
            .addAttribute(attr(XmlConstants.DEVICES_ATTR, "dev-parent"))
            .addAttribute(attr(XmlConstants.SUITE_PLAN_ATTR, "cts"))
            .addAttribute(attr(XmlConstants.COMMAND_LINE_ARGS, "stale_parent_args"))
            .addModuleInfo(
                Module.newBuilder()
                    .setName("CtsPartialFailMod")
                    .setAbi("arm64-v8a")
                    .setDone(false)
                    .setPassed(1)
                    .setFailedTests(1)
                    .setTotalTests(2)
                    .addTestCase(
                        TestCase.newBuilder()
                            .setName("android.test.SampleTest")
                            .addTest(
                                ReportProto.Test.newBuilder().setName("testPass").setResult("pass"))
                            .addTest(
                                ReportProto.Test.newBuilder()
                                    .setName("testFail")
                                    .setResult("fail"))))
            .addModuleInfo(
                Module.newBuilder()
                    .setName("CtsKilledNoPassMod")
                    .setAbi("arm64-v8a")
                    .setDone(false)
                    .setFailedTests(2)
                    .setTotalTests(2)
                    .addTestCase(
                        TestCase.newBuilder()
                            .setName("android.test.FailOnlyTest")
                            .addTest(
                                ReportProto.Test.newBuilder()
                                    .setName("testFail1")
                                    .setResult("fail"))
                            .addTest(
                                ReportProto.Test.newBuilder()
                                    .setName("testFail2")
                                    .setResult("fail"))))
            .build();
    IncrementalSessionMetadataUtil.writeIfAbsent(
        baseline, dirs.storeDir().resolve(XtsConstants.INCREMENTAL_BASELINE_FILE_NAME));
    setUpTradefedJob(
        TestResult.ERROR,
        dirs.testGenDir(),
        "arm64-v8a CtsPartialFailMod,arm64-v8a CtsKilledNoPassMod");

    SessionResultHandlerUtil realUtil = createSessionResultHandlerUtilWithRealMergers();
    Optional<Result> result =
        realUtil.processResult(
            dirs.resultDir(),
            dirs.logDir(),
            /* latestResultLink= */ null,
            /* latestLogLink= */ null,
            ImmutableList.of(jobInfo),
            newIncrementalRetryRequest(dirs.storeDir()));

    assertThat(result).isPresent();
    Result merged = result.get();
    assertThat(merged.getBuild().getBuildFingerprint()).isEqualTo("fp-parent");
    assertThat(merged.getIsRetryResult()).isTrue();
    assertThat(merged.getRunHistory().getRunCount()).isEqualTo(1);
    assertThat(merged.getAttributeList())
        .containsAtLeast(
            attr(XmlConstants.DEVICES_ATTR, "dev-parent"),
            attr(XmlConstants.COMMAND_LINE_ARGS, "cts --shard-count 2"));

    assertThat(merged.getModuleInfoList().stream().map(Module::getName))
        .containsExactly("CtsPartialFailMod", "CtsKilledNoPassMod")
        .inOrder();
    assertThat(merged.getModuleInfo(0).getDone()).isTrue();
    assertThat(merged.getModuleInfo(0).getPassed()).isEqualTo(2);
    assertThat(merged.getModuleInfo(0).getFailedTests()).isEqualTo(0);
    // CtsKilledNoPassMod preserves its 2 baseline failures instead of dropping them.
    assertThat(merged.getModuleInfo(1).getDone()).isFalse();
    assertThat(merged.getModuleInfo(1).getFailedTests()).isEqualTo(2);

    String summaryText =
        Files.readString(dirs.resultDir().resolve(XtsConstants.INVOCATION_SUMMARY_FILE_NAME));
    assertThat(summaryText).contains("Total Retry Success (Failed test became Pass) = 1");
    assertThat(summaryText).contains("Total Retry Failure (Failed test stayed Failed) = 2");
    verify(previousResultLoader, never()).loadPreviousResult(any(), any(), any());
  }

  @Test
  public void processResult_corruptBaseline_throwsWithoutFallback() throws Exception {
    IncrementalDirs dirs = newIncrementalDirs();
    Files.createDirectories(dirs.storeDir());
    Files.write(
        dirs.storeDir().resolve(XtsConstants.INCREMENTAL_BASELINE_FILE_NAME),
        new byte[] {(byte) 0xFF, (byte) 0xFF, 0x01});
    SessionResultHandlerUtil realUtil = createSessionResultHandlerUtilWithRealMergers();

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class,
            () ->
                realUtil.processResult(
                    dirs.resultDir(),
                    dirs.logDir(),
                    /* latestResultLink= */ null,
                    /* latestLogLink= */ null,
                    ImmutableList.of(),
                    newIncrementalRetryRequest(dirs.storeDir())));

    assertThat(thrown.getErrorId()).isEqualTo(ExtErrorId.TEST_RECORD_READ_PROTO_FILE_ERROR);
  }

  private record IncrementalDirs(Path resultDir, Path logDir, Path storeDir, Path testGenDir) {}

  private IncrementalDirs newIncrementalDirs() throws Exception {
    flags.set("tmp_dir_root", folder.newFolder("tmp").toString());
    Path resultDir = folder.newFolder("result").toPath();
    Path logDir = folder.newFolder("log").toPath();
    Path testGenDir = folder.newFolder("tf_gen").toPath();
    return new IncrementalDirs(
        resultDir, logDir, resultDir.resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME), testGenDir);
  }

  private static SessionRequestInfo newIncrementalCtsRequest(Path storeDir) {
    return newCtsSessionRequestInfo().toBuilder()
        .setIncrementalResultStoreDir(storeDir.toString())
        .build();
  }

  private static SessionRequestInfo newIncrementalRetryRequest(Path storeDir) {
    return SessionRequestInfo.newBuilder()
        .setTestPlan("retry")
        .setRetrySessionIndex(0)
        .setCommandLineArgs("retry --retry 0")
        .setXtsRootDir("xtsRootDir")
        .setXtsType("cts")
        .setIncrementalResultStoreDir(storeDir.toString())
        .build();
  }

  /**
   * Returns a report from another job's store. Unexecuted modules are only added next to a real
   * report with {@code <Result>} attributes.
   */
  private static Result newOtherJobStoreResult() {
    return newTfStoreResult("MctsMod1", /* done= */ true).toBuilder()
        .addAttribute(Attribute.newBuilder().setKey(XmlConstants.SUITE_PLAN_ATTR).setValue("cts"))
        .build();
  }

  private static Result newTfStoreResult(String moduleName, boolean done) {
    return Result.newBuilder()
        .setBuild(
            BuildInfo.newBuilder()
                .setBuildFingerprint("google/husky/husky:16/test:user/release-keys")
                .build())
        .addModuleInfo(
            Module.newBuilder().setName(moduleName).setAbi("arm64-v8a").setDone(done).build())
        .build();
  }

  private static Attribute attr(String key, String value) {
    return Attribute.newBuilder().setKey(key).setValue(value).build();
  }

  private void setUpTradefedJob(
      TestResult testResult, Path genFileDir, String filteredExpandedModules)
      throws MobileHarnessException {
    TestInfos testInfos = mock(TestInfos.class);
    com.google.devtools.mobileharness.api.model.job.out.Result result =
        mock(com.google.devtools.mobileharness.api.model.job.out.Result.class);
    when(jobProperties.getBoolean(Job.IS_XTS_TF_JOB)).thenReturn(Optional.of(true));
    when(jobProperties.getOptional(XtsConstants.XTS_JOB_NAME))
        .thenReturn(Optional.of(XtsConstants.STATIC_XTS_JOB_NAME));
    when(jobInfo.tests()).thenReturn(testInfos);
    when(testInfos.getAll()).thenReturn(ImmutableListMultimap.of("test_id", testInfo));
    when(testInfo.resultWithCause()).thenReturn(result);
    when(jobInfo.resultWithCause()).thenReturn(result);
    when(result.get())
        .thenReturn(
            ResultTypeWithCause.create(
                testResult,
                testResult == TestResult.PASS
                    ? null
                    : new MobileHarnessException(InfraErrorId.DM_RESERVE_BUSY_DEVICE, "Error")));
    when(testProperties.getOptional(
            XtsConstants.TRADEFED_FILTERED_EXPANDED_MODULES_FOR_TEST_PROPERTY_KEY))
        .thenReturn(Optional.of(filteredExpandedModules));
    when(testInfo.getGenFileDir()).thenReturn(genFileDir.toString());
    when(sessionInfo.getSessionId()).thenReturn("session_id");
  }
}
