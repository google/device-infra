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

import static com.google.common.collect.Comparators.min;
import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;
import static com.google.devtools.mobileharness.shared.util.time.TimeUtils.toProtoDuration;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.ImmutableSet;
import com.google.devtools.mobileharness.api.model.error.ExtErrorId;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.job.in.Timeout;
import com.google.devtools.mobileharness.infra.ats.common.SessionHandlerHelper;
import com.google.devtools.mobileharness.infra.ats.common.SessionRequestHandlerUtil;
import com.google.devtools.mobileharness.infra.ats.common.SessionRequestHandlerUtil.TradefedJobInfo;
import com.google.devtools.mobileharness.infra.ats.common.SessionRequestInfoUtil;
import com.google.devtools.mobileharness.infra.ats.common.plan.TestPlanParser;
import com.google.devtools.mobileharness.infra.ats.common.proto.SessionRequestInfo;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.DeviceInfo;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.RetryType;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.ShardingMode;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalSessionMetadataUtil;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Metric;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Module;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Run;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.RunHistory;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.TestCase;
import com.google.devtools.mobileharness.infra.ats.console.result.xml.XmlConstants;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsPropertyName.Job;
import com.google.devtools.mobileharness.platform.android.xts.suite.SuiteCommon;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.PreviousResultLoader;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.PreviousResultLoader.TradefedResultFilesBundle;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.RetryArgs;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.RetryGenerator;
import com.google.devtools.mobileharness.platform.android.xts.suite.subplan.SubPlan;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.flags.core.SetFlags;
import com.google.devtools.mobileharness.shared.util.system.SystemUtil;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import com.google.protobuf.ExtensionRegistryLite;
import com.google.wireless.qa.mobileharness.shared.api.decorator.constant.PhaseSkippableDecoratorConstants;
import com.google.wireless.qa.mobileharness.shared.api.spec.TradefedTestSpec;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.model.job.JobLocator;
import com.google.wireless.qa.mobileharness.shared.model.job.in.Params;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Properties;
import com.google.wireless.qa.mobileharness.shared.model.job.out.Timing;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig.StringMap;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig.SubDeviceSpec;
import com.google.wireless.qa.mobileharness.shared.proto.spec.decorator.AndroidFilePullerDecoratorSpec;
import com.google.wireless.qa.mobileharness.shared.proto.spec.decorator.DeviceInfoCollectorDecoratorSpec;
import com.google.wireless.qa.mobileharness.shared.proto.spec.decorator.ReportIntegrityCollectorDecoratorSpec;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.inject.Inject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class ConsoleJobCreatorTest {

  private static final String XTS_ROOT_DIR_PATH = "/path/to/xts_root_dir";
  private static final String PENDING_PARENT_DIR = "2026.01.01_00.00.00";
  private static final ImmutableList<SubDeviceSpec> MOCK_SUB_DEVICE_SPEC_LIST =
      ImmutableList.of(
          SubDeviceSpec.newBuilder()
              .setType("AndroidRealDevice")
              .setDimensions(StringMap.newBuilder().putContent("id", "device_id_1"))
              .build(),
          SubDeviceSpec.newBuilder()
              .setType("AndroidRealDevice")
              .setDimensions(StringMap.newBuilder().putContent("id", "device_id_2"))
              .build());

  @Rule public MockitoRule mockito = MockitoJUnit.rule();
  @Rule public TemporaryFolder folder = new TemporaryFolder();
  @Rule public final SetFlags flags = new SetFlags();

  @Bind @Mock private SessionRequestHandlerUtil sessionRequestHandlerUtil;
  @Bind @Mock private LocalFileUtil localFileUtil;
  @Bind @Mock private TestPlanParser testPlanParser;
  @Bind @Mock private PreviousResultLoader previousResultLoader;
  @Bind @Mock private RetryGenerator retryGenerator;
  @Bind @Mock private ModuleShardingArgsGenerator moduleShardingArgsGenerator;
  @Bind @Mock private SystemUtil systemUtil;

  @Inject private ConsoleJobCreator jobCreator;

  @Before
  public void setUp() throws Exception {
    flags.setAll(ImmutableMap.of("enable_ats_mode", "true", "use_tf_retry", "false"));

    Guice.createInjector(BoundFieldModule.of(this)).injectMembers(this);
    when(systemUtil.isBlazeTest()).thenReturn(false);
    when(sessionRequestHandlerUtil.getSessionSubDeviceSpecList(any(), anyBoolean()))
        .thenReturn(MOCK_SUB_DEVICE_SPEC_LIST);
    when(sessionRequestHandlerUtil.createXtsNonTradefedJobs(any(), any(), any()))
        .thenReturn(ImmutableList.of());
  }

  @Test
  public void createXtsTradefedTestJob() throws Exception {
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("cts")
            .setCommandLineArgs("cts")
            .setXtsType("cts")
            .setXtsRootDir(XTS_ROOT_DIR_PATH)
            .addAllModuleNames(ImmutableList.of("mock_module"))
            .setDeviceInfo(
                DeviceInfo.newBuilder()
                    .setDeviceId("mock_device_id")
                    .setSupportedAbiList("arm64-v8a,armeabi-v7a")
                    .build())
            .setEnableDefaultLogs(false);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> driverParamsCaptor = ArgumentCaptor.forClass(Map.class);

    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, ImmutableList.of("mock_module"));

    assertThat(tradefedJobInfoList).hasSize(1);
    verify(sessionRequestHandlerUtil)
        .initializeJobConfig(
            eq(sessionRequestInfo),
            driverParamsCaptor.capture(),
            eq(MOCK_SUB_DEVICE_SPEC_LIST),
            any());
    assertThat(driverParamsCaptor.getValue())
        .containsExactly(
            "run_command_args",
            "-m mock_module --enable-default-logs false",
            "xts_type",
            "cts",
            "xts_root_dir",
            XTS_ROOT_DIR_PATH,
            "xts_test_plan",
            "cts");
    assertThat(tradefedJobInfoList.get(0).extraJobProperties())
        .containsExactly(
            Job.XTS_TEST_PLAN,
            "cts",
            Job.FILTERED_TRADEFED_MODULES,
            "mock_module",
            Job.DEVICE_SUPPORTED_ABI_LIST,
            "arm64-v8a,armeabi-v7a");
  }

  @Test
  public void createXtsTradefedTestJob_withSubPlan() throws Exception {
    File xtsRootDir = folder.newFolder("xts_root_dir");
    File subplansDir = folder.newFolder("xts_root_dir", "android-cts", "subplans");
    Path subPlanPath = new File(subplansDir, "sub_plan_name.xml").toPath();
    Files.writeString(
        subPlanPath,
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <subPlan>
            <Entry include="armeabi-v7a MockModule2 TestName"/>
        </subPlan>
        """);

    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("cts")
            .setCommandLineArgs("cts")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .setSubPlanName("sub_plan_name")
            .setDeviceInfo(
                DeviceInfo.newBuilder()
                    .setDeviceId("mock_device_id")
                    .setSupportedAbiList("arm64-v8a,armeabi-v7a")
                    .build())
            .setEnableDefaultLogs(false);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> driverParamsCaptor = ArgumentCaptor.forClass(Map.class);

    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, ImmutableList.of("MockModule1", "MockModule2"));

    assertThat(tradefedJobInfoList).hasSize(1);
    verify(sessionRequestHandlerUtil)
        .initializeJobConfig(
            eq(sessionRequestInfo),
            driverParamsCaptor.capture(),
            eq(MOCK_SUB_DEVICE_SPEC_LIST),
            any());
    Map<String, String> driverParams = driverParamsCaptor.getValue();
    assertThat(driverParams).containsEntry("xts_type", "cts");
    assertThat(driverParams).containsEntry("xts_root_dir", xtsRootDir.getAbsolutePath());
    assertThat(driverParams).containsEntry("xts_test_plan", "cts");
    assertThat(driverParams).containsEntry("run_command_args", "--enable-default-logs false");
    assertThat(driverParams.get("subplan_xml")).endsWith("sub_plan_name.xml");
    assertThat(tradefedJobInfoList.get(0).extraJobProperties())
        .containsExactly(
            Job.XTS_TEST_PLAN,
            "cts",
            Job.FILTERED_TRADEFED_MODULES,
            "MockModule2",
            Job.DEVICE_SUPPORTED_ABI_LIST,
            "arm64-v8a,armeabi-v7a");
  }

  @Test
  public void createXtsTradefedTestJob_withSubPlanOnlyExcludeFilters() throws Exception {
    File xtsRootDir = folder.newFolder("xts_root_dir_exclude");
    File subplansDir = folder.newFolder("xts_root_dir_exclude", "android-cts", "subplans");
    Path subPlanPath = new File(subplansDir, "exclude_sub_plan.xml").toPath();
    Files.writeString(
        subPlanPath,
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <subPlan>
            <Entry exclude="armeabi-v7a MockModule2 TestName"/>
        </subPlan>
        """);

    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("cts")
            .setCommandLineArgs("cts")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .setSubPlanName("exclude_sub_plan")
            .setDeviceInfo(
                DeviceInfo.newBuilder()
                    .setDeviceId("mock_device_id")
                    .setSupportedAbiList("arm64-v8a,armeabi-v7a")
                    .build())
            .setEnableDefaultLogs(false);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);

    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, ImmutableList.of("MockModule1", "MockModule2"));

    assertThat(tradefedJobInfoList).hasSize(1);
    assertThat(tradefedJobInfoList.get(0).extraJobProperties())
        .containsEntry(Job.FILTERED_TRADEFED_MODULES, "MockModule1");
  }

  @Test
  public void createXtsTradefedTestJob_withSubPlanOnlyStrictIncludeFilters() throws Exception {
    File xtsRootDir = folder.newFolder("xts_root_dir_strict_include");
    File subplansDir = folder.newFolder("xts_root_dir_strict_include", "android-cts", "subplans");
    Path subPlanPath = new File(subplansDir, "strict_include_sub_plan.xml").toPath();
    Files.writeString(
        subPlanPath,
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <subPlan>
            <Entry strict_include="armeabi-v7a MockModule2 TestName"/>
        </subPlan>
        """);

    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("cts")
            .setCommandLineArgs("cts")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .setSubPlanName("strict_include_sub_plan")
            .setDeviceInfo(
                DeviceInfo.newBuilder()
                    .setDeviceId("mock_device_id")
                    .setSupportedAbiList("arm64-v8a,armeabi-v7a")
                    .build())
            .setEnableDefaultLogs(false);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> driverParamsCaptor = ArgumentCaptor.forClass(Map.class);

    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, ImmutableList.of("MockModule1", "MockModule2"));

    assertThat(tradefedJobInfoList).hasSize(1);
    verify(sessionRequestHandlerUtil)
        .initializeJobConfig(
            eq(sessionRequestInfo),
            driverParamsCaptor.capture(),
            eq(MOCK_SUB_DEVICE_SPEC_LIST),
            any());
    assertThat(driverParamsCaptor.getValue().get("subplan_xml"))
        .endsWith("strict_include_sub_plan.xml");
    assertThat(tradefedJobInfoList.get(0).extraJobProperties())
        .containsEntry(Job.FILTERED_TRADEFED_MODULES, "MockModule2");
  }

  @Test
  public void createXtsTradefedTestJob_withStrictIncludeAndNonTfFilters_keepsStrictIncludeForTf()
      throws Exception {
    File xtsRootDir = folder.newFolder("xts_root_dir_strict_include_non_tf");
    File subplansDir =
        folder.newFolder("xts_root_dir_strict_include_non_tf", "android-cts", "subplans");
    Files.writeString(
        new File(subplansDir, "strict_include_non_tf_sub_plan.xml").toPath(),
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <subPlan>
            <Entry strict_include="armeabi-v7a MockModule2 TestName"/>
            <Entry include="armeabi-v7a NonTfModule" isNonTf="true"/>
        </subPlan>
        """);

    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("cts")
            .setCommandLineArgs("cts")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .setSubPlanName("strict_include_non_tf_sub_plan")
            .setEnableDefaultLogs(false);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> driverParamsCaptor = ArgumentCaptor.forClass(Map.class);

    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, ImmutableList.of("MockModule1", "MockModule2"));

    assertThat(tradefedJobInfoList).hasSize(1);
    verify(sessionRequestHandlerUtil)
        .initializeJobConfig(
            eq(sessionRequestInfo),
            driverParamsCaptor.capture(),
            eq(MOCK_SUB_DEVICE_SPEC_LIST),
            any());
    String tfSubPlanXml = driverParamsCaptor.getValue().get("subplan_xml");
    assertThat(tfSubPlanXml).contains("strict_include_non_tf_sub_plan_tf_auto_gen_");
    String tfSubPlanContent = Files.readString(Path.of(tfSubPlanXml));
    assertThat(tfSubPlanContent).contains("strict_include=\"armeabi-v7a MockModule2 TestName\"");
    assertThat(tfSubPlanContent).doesNotContain("NonTfModule");
  }

  @Test
  public void createXtsTradefedTestJob_withStrictIncludeSubPlan_passesSubPlanToModuleFiltering()
      throws Exception {
    File xtsRootDir = folder.newFolder("xts_root_dir_strict_include_job");
    File subplansDir =
        folder.newFolder("xts_root_dir_strict_include_job", "android-cts", "subplans");
    Files.writeString(
        new File(subplansDir, "strict_sub_plan.xml").toPath(),
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <subPlan>
            <Entry strict_include="armeabi-v7a MockModule2 TestName"/>
        </subPlan>
        """);

    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts-system")
                .setCommandLineArgs("cts-system --subplan strict_sub_plan")
                .setXtsType("cts")
                .setXtsRootDir(xtsRootDir.getAbsolutePath())
                .setSubPlanName("strict_sub_plan")
                .setEnableDefaultLogs(false));

    when(sessionRequestHandlerUtil.getFilteredTradefedModules(
            eq(sessionRequestInfo), any(), any(SubPlan.class)))
        .thenReturn(ImmutableList.of("MockModule2"));
    stubCreateXtsTradefedTestJob(sessionRequestInfo);

    ImmutableList<JobInfo> jobInfos = jobCreator.createXtsTradefedTestJob(sessionRequestInfo);

    assertThat(jobInfos).hasSize(1);
    ArgumentCaptor<SubPlan> subPlanCaptor = ArgumentCaptor.forClass(SubPlan.class);
    verify(sessionRequestHandlerUtil)
        .getFilteredTradefedModules(eq(sessionRequestInfo), any(), subPlanCaptor.capture());
    assertThat(subPlanCaptor.getValue().getAllStrictIncludeFilters())
        .containsExactly("armeabi-v7a MockModule2 TestName");
  }

  @Test
  public void createXtsTradefedTestJob_moduleShardingWithStrictIncludeSubPlan_passesSubPlan()
      throws Exception {
    File xtsRootDir = folder.newFolder("xts_root_dir_strict_include_module_sharding");
    File subplansDir =
        folder.newFolder("xts_root_dir_strict_include_module_sharding", "android-cts", "subplans");
    Files.writeString(
        new File(subplansDir, "strict_sub_plan.xml").toPath(),
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <subPlan>
            <Entry strict_include="armeabi-v7a MockModule2 TestName"/>
        </subPlan>
        """);

    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts")
                .setCommandLineArgs("cts --include-filter MockModule1 --subplan strict_sub_plan")
                .setXtsType("cts")
                .setXtsRootDir(xtsRootDir.getAbsolutePath())
                .setShardingMode(ShardingMode.MODULE)
                .addIncludeFilters("MockModule1")
                .setSubPlanName("strict_sub_plan")
                .setEnableDefaultLogs(false));

    when(sessionRequestHandlerUtil.getFilteredTradefedModules(
            eq(sessionRequestInfo), any(), any(SubPlan.class)))
        .thenReturn(ImmutableList.of("MockModule2"));
    when(moduleShardingArgsGenerator.generateShardingArgsMap(
            eq(sessionRequestInfo), eq(ImmutableList.of("MockModule2")), any(SubPlan.class)))
        .thenReturn(
            ImmutableListMultimap.of(
                "MockModule2", "--include-filter \"armeabi-v7a MockModule2 TestName\""));
    stubCreateXtsTradefedTestJob(sessionRequestInfo);

    ImmutableList<JobInfo> jobInfos = jobCreator.createXtsTradefedTestJob(sessionRequestInfo);

    assertThat(jobInfos).hasSize(1);
    ArgumentCaptor<SubPlan> subPlanCaptor = ArgumentCaptor.forClass(SubPlan.class);
    verify(moduleShardingArgsGenerator)
        .generateShardingArgsMap(
            eq(sessionRequestInfo), eq(ImmutableList.of("MockModule2")), subPlanCaptor.capture());
    assertThat(subPlanCaptor.getValue().getAllStrictIncludeFilters())
        .containsExactly("armeabi-v7a MockModule2 TestName");
  }

  @Test
  public void createXtsTradefedTestJob_withModuleSharding() throws Exception {
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("cts")
            .setCommandLineArgs("cts")
            .setXtsType("cts")
            .setXtsRootDir(XTS_ROOT_DIR_PATH)
            .setShardingMode(ShardingMode.MODULE);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);

    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());
    when(moduleShardingArgsGenerator.generateShardingArgsMap(eq(sessionRequestInfo), any()))
        .thenReturn(ImmutableListMultimap.of("", "arg1", "", "arg2"));

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, ImmutableList.of("mock_module"));

    assertThat(tradefedJobInfoList).hasSize(2);
  }

  @Test
  public void createXtsTradefedTestJob_withModuleShardingAndDynamicMcts() throws Exception {
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("cts")
            .setCommandLineArgs("cts")
            .setXtsType("cts")
            .setXtsRootDir(XTS_ROOT_DIR_PATH)
            .setShardingMode(ShardingMode.MODULE)
            .setIsXtsDynamicDownloadEnabled(true);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);

    when(sessionRequestHandlerUtil.getFilteredTradefedModules(eq(sessionRequestInfo), any()))
        .thenReturn(ImmutableList.of("static_module", "mcts_module"));
    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.newBuilder().setName("mock_job").build());
    when(sessionRequestHandlerUtil.createJobGenDir(any())).thenReturn(Path.of("/tmp/gen"));
    when(moduleShardingArgsGenerator.generateShardingArgsMap(eq(sessionRequestInfo), any()))
        .thenReturn(
            ImmutableListMultimap.of(
                "static_module", "arg1",
                "mcts_module", "arg2"));
    when(sessionRequestHandlerUtil.createXtsTradefedTestJob(eq(sessionRequestInfo), any()))
        .thenAnswer(invocation -> {
          TradefedJobInfo tradefedJobInfo = invocation.getArgument(1);
          JobInfo jobInfo = mock(JobInfo.class);
          when(jobInfo.locator())
              .thenReturn(
                  new JobLocator(
                      tradefedJobInfo.jobConfig().getName(),
                      tradefedJobInfo.jobConfig().getName()));
          when(jobInfo.params()).thenReturn(new Params(new Timing()));
          when(jobInfo.properties()).thenReturn(new Properties(new Timing()));
          return jobInfo;
        });

    ImmutableList<JobInfo> jobInfos =
        jobCreator.createXtsTradefedTestJob(sessionRequestInfo, ImmutableSet.of("mcts_module"));

    assertThat(jobInfos).hasSize(2);
    assertThat(jobInfos.get(0).properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.STATIC_XTS_JOB_NAME);
    assertThat(jobInfos.get(1).properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    for (JobInfo jobInfo : jobInfos) {
      assertThat(
              jobInfo.properties().get(XtsConstants.XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY))
          .isEqualTo("mcts_module");
    }
  }

  @Test
  public void createXtsTradefedTestJob_noPreloadedMainlineModules_skipsDynamicMctsJob()
      throws Exception {
    SessionRequestInfo sessionRequestInfo = dynamicDownloadSessionRequestInfo();
    stubDynamicDownloadTradefedJob(sessionRequestInfo);

    ImmutableList<JobInfo> jobInfos =
        jobCreator.createXtsTradefedTestJob(
            sessionRequestInfo, ImmutableSet.of("mcts_module"), /* skipDynamicMctsJob= */ true);

    // No preloaded Mainline modules -> a single job is created as if dynamic MCTS were disabled.
    // The job must not be marked as a dynamic download job, otherwise XtsRunStrategy would exclude
    // the MCTS modules from its testcases dir and they would never run.
    assertThat(jobInfos).hasSize(1);
    assertThat(jobInfos.get(0).properties().get(XtsConstants.XTS_JOB_NAME)).isNull();
    assertThat(jobInfos.get(0).properties().get(XtsConstants.IS_XTS_DYNAMIC_DOWNLOAD_ENABLED))
        .isNull();
    assertThat(
            jobInfos
                .get(0)
                .properties()
                .get(XtsConstants.XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY))
        .isNull();
  }

  @Test
  public void createXtsTradefedTestJob_noPreloadedMainlineModulesWithMctsModuleFilter_createsJob()
      throws Exception {
    // Regression test: requesting an MCTS module on a device with no preloaded Mainline modules
    // (e.g. AAOS / AOSP) must still create a job that runs it from the bundled testcases.
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts")
                .setCommandLineArgs("cts -m CtsHostsideNetworkTests")
                .setXtsType("cts")
                .setXtsRootDir(XTS_ROOT_DIR_PATH)
                .addModuleNames("CtsHostsideNetworkTests")
                .setIsXtsDynamicDownloadEnabled(true));
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(eq(sessionRequestInfo), any()))
        .thenReturn(ImmutableList.of("CtsHostsideNetworkTests"));
    stubCreateXtsTradefedTestJob(sessionRequestInfo);

    ImmutableList<JobInfo> jobInfos =
        jobCreator.createXtsTradefedTestJob(
            sessionRequestInfo,
            ImmutableSet.of("CtsHostsideNetworkTests"),
            /* skipDynamicMctsJob= */ true);

    assertThat(jobInfos).hasSize(1);
    assertThat(jobInfos.get(0).properties().get(XtsConstants.IS_XTS_DYNAMIC_DOWNLOAD_ENABLED))
        .isNull();
  }

  @Test
  public void createXtsTradefedTestJob_hasPreloadedMainlineModules_createsDynamicMctsJob()
      throws Exception {
    SessionRequestInfo sessionRequestInfo = dynamicDownloadSessionRequestInfo();
    stubDynamicDownloadTradefedJob(sessionRequestInfo);

    ImmutableList<JobInfo> jobInfos =
        jobCreator.createXtsTradefedTestJob(
            sessionRequestInfo, ImmutableSet.of("mcts_module"), /* skipDynamicMctsJob= */ false);

    // Preloaded Mainline modules present -> both the static and dynamic MCTS jobs are created.
    assertThat(jobInfos).hasSize(2);
    assertThat(jobInfos.get(0).properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.STATIC_XTS_JOB_NAME);
    assertThat(jobInfos.get(1).properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
  }

  @Test
  public void
      createXtsTradefedTestJob_ctsDesktopPlanWithPreloadedMainlineModules_createsDynamicMctsJob()
          throws Exception {
    SessionRequestInfo sessionRequestInfo = dynamicDownloadSessionRequestInfo("cts-desktop");
    stubDynamicDownloadTradefedJob(sessionRequestInfo);

    ImmutableList<JobInfo> jobInfos =
        jobCreator.createXtsTradefedTestJob(
            sessionRequestInfo, ImmutableSet.of("mcts_module"), /* skipDynamicMctsJob= */ false);

    assertThat(jobInfos).hasSize(2);
    assertThat(jobInfos.get(0).properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.STATIC_XTS_JOB_NAME);
    assertThat(jobInfos.get(1).properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
  }

  @Test
  public void createXtsTradefedTestJob_runnerShardingWithStaticModuleOnly_skipsDynamicMctsJob()
      throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts")
                .setCommandLineArgs("cts -m CtsWidgetTestCases29")
                .setXtsType("cts")
                .setXtsRootDir(XTS_ROOT_DIR_PATH)
                .addModuleNames("CtsWidgetTestCases29")
                .setIsXtsDynamicDownloadEnabled(true));
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(eq(sessionRequestInfo), any()))
        .thenReturn(ImmutableList.of("CtsWidgetTestCases29"));
    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.newBuilder().setName("mock_job").build());
    when(sessionRequestHandlerUtil.createJobGenDir(any())).thenReturn(Path.of("/tmp/gen"));
    when(sessionRequestHandlerUtil.createXtsTradefedTestJob(eq(sessionRequestInfo), any()))
        .thenAnswer(invocation -> {
          TradefedJobInfo tradefedJobInfo = invocation.getArgument(1);
          JobInfo jobInfo = mock(JobInfo.class);
          when(jobInfo.locator())
              .thenReturn(
                  new JobLocator(
                      tradefedJobInfo.jobConfig().getName(),
                      tradefedJobInfo.jobConfig().getName()));
          when(jobInfo.params()).thenReturn(new Params(new Timing()));
          when(jobInfo.properties()).thenReturn(new Properties(new Timing()));
          return jobInfo;
        });

    ImmutableList<JobInfo> jobInfos =
        jobCreator.createXtsTradefedTestJob(
            sessionRequestInfo, ImmutableSet.of("mcts_module"), /* skipDynamicMctsJob= */ false);

    assertThat(jobInfos).hasSize(1);
    assertThat(jobInfos.get(0).properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.STATIC_XTS_JOB_NAME);
  }

  @Test
  public void
      createXtsTradefedTestJob_withDownloadedMctsModules_propagatesFilteredModulesToAllJobs()
          throws Exception {
    SessionRequestInfo sessionRequestInfo = dynamicDownloadSessionRequestInfo();
    stubDynamicDownloadTradefedJob(sessionRequestInfo);

    ImmutableList<JobInfo> jobInfos =
        jobCreator.createXtsTradefedTestJob(
            sessionRequestInfo,
            ImmutableSet.of("mcts_module", "lib", "lib64"),
            /* skipDynamicMctsJob= */ false);

    // Shared library dirs (lib/lib64) are stripped before filtering and before propagating the
    // downloaded MCTS module list onto both jobs.
    verify(sessionRequestHandlerUtil)
        .getFilteredTradefedModules(sessionRequestInfo, ImmutableSet.of("mcts_module"));
    assertThat(jobInfos).hasSize(2);
    assertThat(jobInfos.get(0).properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.STATIC_XTS_JOB_NAME);
    assertThat(jobInfos.get(1).properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    for (JobInfo jobInfo : jobInfos) {
      assertThat(
              jobInfo.properties().get(XtsConstants.XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY))
          .isEqualTo("mcts_module");
    }
  }

  @Test
  public void createXtsTradefedTestJob_withoutDownloadedMctsModules_doesNotSetDynamicMctsProperty()
      throws Exception {
    SessionRequestInfo sessionRequestInfo = dynamicDownloadSessionRequestInfo();
    stubDynamicDownloadTradefedJob(sessionRequestInfo);
    when(sessionRequestHandlerUtil.getStaticMctsModules())
        .thenReturn(ImmutableSet.of("mcts_module"));

    ImmutableList<JobInfo> jobInfos =
        jobCreator.createXtsTradefedTestJob(
            sessionRequestInfo, ImmutableSet.of(), /* skipDynamicMctsJob= */ false);

    // Without a downloaded MCTS test list (e.g. Mainline initial release), leave the property
    // unset so XtsRunStrategy keeps its existing fallbacks.
    assertThat(jobInfos).hasSize(2);
    for (JobInfo jobInfo : jobInfos) {
      assertThat(
              jobInfo.properties().get(XtsConstants.XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY))
          .isNull();
    }
  }

  @Test
  public void createXtsTradefedTestJob_onlyNonModuleDownloadedDirs_fallsBackToStaticMctsModules()
      throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts")
                .setCommandLineArgs("cts -m CtsAppSearchHostTestCases")
                .setXtsType("cts")
                .setXtsRootDir(XTS_ROOT_DIR_PATH)
                .addModuleNames("CtsAppSearchHostTestCases")
                .setIsXtsDynamicDownloadEnabled(true));
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(eq(sessionRequestInfo), any()))
        .thenReturn(ImmutableList.of("CtsAppSearchHostTestCases"));
    when(sessionRequestHandlerUtil.getStaticMctsModules())
        .thenReturn(ImmutableSet.of("CtsAppSearchHostTestCases"));
    stubCreateXtsTradefedTestJob(sessionRequestInfo);

    ImmutableList<JobInfo> jobInfos =
        jobCreator.createXtsTradefedTestJob(
            sessionRequestInfo, ImmutableSet.of("lib", "lib64"), /* skipDynamicMctsJob= */ false);

    verify(sessionRequestHandlerUtil)
        .getFilteredTradefedModules(sessionRequestInfo, ImmutableSet.of());
    assertThat(jobInfos).hasSize(1);
    assertThat(jobInfos.get(0).properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    assertThat(
            jobInfos
                .get(0)
                .properties()
                .get(XtsConstants.XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY))
        .isNull();
  }

  @Test
  public void
      createXtsTradefedTestJob_runnerShardingWithDownloadedMctsModules_propagatesModulesPerJob()
          throws Exception {
    // Regression test for b/592395411: modules routed by the downloaded MCTS list must carry that
    // same list onto both jobs so XtsRunStrategy splits test cases identically.
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts")
                .setCommandLineArgs("cts -m CtsAppSearchHostTestCases -m CtsRangingTestCases")
                .setXtsType("cts")
                .setXtsRootDir(XTS_ROOT_DIR_PATH)
                .addAllModuleNames(
                    ImmutableList.of("CtsAppSearchHostTestCases", "CtsRangingTestCases"))
                .setIsXtsDynamicDownloadEnabled(true));
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(eq(sessionRequestInfo), any()))
        .thenReturn(ImmutableList.of("CtsAppSearchHostTestCases", "CtsRangingTestCases"));
    when(sessionRequestHandlerUtil.getStaticMctsModules())
        .thenReturn(ImmutableSet.of("CtsAppSearchHostTestCases"));
    stubCreateXtsTradefedTestJob(sessionRequestInfo);
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> driverParamsCaptor = ArgumentCaptor.forClass(Map.class);

    ImmutableList<JobInfo> jobInfos =
        jobCreator.createXtsTradefedTestJob(
            sessionRequestInfo,
            ImmutableSet.of("CtsRangingTestCases", "lib", "lib64"),
            /* skipDynamicMctsJob= */ false);

    assertThat(jobInfos).hasSize(2);
    assertThat(jobInfos.get(0).properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.STATIC_XTS_JOB_NAME);
    assertThat(jobInfos.get(1).properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    for (JobInfo jobInfo : jobInfos) {
      assertThat(
              jobInfo.properties().get(XtsConstants.XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY))
          .isEqualTo("CtsRangingTestCases");
    }
    verify(sessionRequestHandlerUtil, times(2))
        .initializeJobConfig(eq(sessionRequestInfo), driverParamsCaptor.capture(), any(), any());
    String staticJobArgs = driverParamsCaptor.getAllValues().get(0).get("run_command_args");
    String dynamicJobArgs = driverParamsCaptor.getAllValues().get(1).get("run_command_args");
    assertThat(staticJobArgs).contains("-m CtsAppSearchHostTestCases");
    assertThat(staticJobArgs).doesNotContain("CtsRangingTestCases");
    assertThat(dynamicJobArgs).contains("-m CtsRangingTestCases");
    assertThat(dynamicJobArgs).doesNotContain("CtsAppSearchHostTestCases");
  }

  private static SessionRequestInfo dynamicDownloadSessionRequestInfo() throws Exception {
    return dynamicDownloadSessionRequestInfo("cts");
  }

  private static SessionRequestInfo dynamicDownloadSessionRequestInfo(String testPlan)
      throws Exception {
    return SessionRequestInfoUtil.buildAndValidate(
        SessionRequestInfo.newBuilder()
            .setTestPlan(testPlan)
            .setCommandLineArgs(testPlan)
            .setXtsType("cts")
            .setXtsRootDir(XTS_ROOT_DIR_PATH)
            .setIsXtsDynamicDownloadEnabled(true));
  }

  private void stubDynamicDownloadTradefedJob(SessionRequestInfo sessionRequestInfo)
      throws Exception {
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(eq(sessionRequestInfo), any()))
        .thenReturn(ImmutableList.of("mcts_module"));
    stubCreateXtsTradefedTestJob(sessionRequestInfo);
  }

  private void stubCreateXtsTradefedTestJob(SessionRequestInfo sessionRequestInfo)
      throws Exception {
    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.newBuilder().setName("mock_job").build());
    when(sessionRequestHandlerUtil.createJobGenDir(any())).thenReturn(Path.of("/tmp/gen"));
    when(sessionRequestHandlerUtil.createXtsTradefedTestJob(eq(sessionRequestInfo), any()))
        .thenAnswer(invocation -> {
          TradefedJobInfo tradefedJobInfo = invocation.getArgument(1);
          JobInfo jobInfo = mock(JobInfo.class);
          when(jobInfo.locator())
              .thenReturn(
                  new JobLocator(
                      tradefedJobInfo.jobConfig().getName(),
                      tradefedJobInfo.jobConfig().getName()));
          when(jobInfo.params()).thenReturn(new Params(new Timing()));
          when(jobInfo.properties()).thenReturn(new Properties(new Timing()));
          return jobInfo;
        });
  }

  @Test
  public void createXtsTradefedTestJob_withTfModules() throws Exception {
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("cts")
            .setCommandLineArgs("cts")
            .setXtsType("cts")
            .setXtsRootDir(XTS_ROOT_DIR_PATH)
            .putAllEnvVars(ImmutableMap.of("env_key1", "env_value1"))
            .addAllDeviceSerials(ImmutableList.of("device_id_1"))
            .addAllModuleNames(ImmutableList.of("module1"))
            .setShardCount(2)
            .addAllExtraArgs(ImmutableList.of("--logcat-on-failure"))
            .setEnableDefaultLogs(false);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> driverParamsCaptor = ArgumentCaptor.forClass(Map.class);

    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(sessionRequestInfo, ImmutableList.of("module1"));

    assertThat(tradefedJobInfoList).hasSize(1);
    verify(sessionRequestHandlerUtil)
        .initializeJobConfig(
            eq(sessionRequestInfo),
            driverParamsCaptor.capture(),
            eq(MOCK_SUB_DEVICE_SPEC_LIST),
            any());
    assertThat(driverParamsCaptor.getValue())
        .containsExactly(
            "xts_type",
            "cts",
            "xts_root_dir",
            XTS_ROOT_DIR_PATH,
            "xts_test_plan",
            "cts",
            "env_vars",
            "{\"env_key1\":\"env_value1\"}",
            "run_command_args",
            "-m module1 --shard-count 2 --enable-default-logs false --logcat-on-failure");
    assertThat(tradefedJobInfoList.get(0).extraJobProperties())
        .containsExactly(
            Job.XTS_TEST_PLAN,
            "cts",
            Job.FILTERED_TRADEFED_MODULES,
            "module1",
            Job.DEVICE_SUPPORTED_ABI_LIST,
            "");
  }

  @Test
  public void createXtsTradefedTestJob_strictIncludeFilters() throws Exception {
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("cts")
            .setCommandLineArgs("cts")
            .setXtsType("cts")
            .setXtsRootDir(XTS_ROOT_DIR_PATH)
            .addAllModuleNames(ImmutableList.of("mock_module"))
            .addAllStrictIncludeFilters(ImmutableList.of("strict_filter_1", "strict_filter_2"))
            .setEnableDefaultLogs(false);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> driverParamsCaptor = ArgumentCaptor.forClass(Map.class);

    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, /* tfModules= */ ImmutableList.of("mock_module"));

    assertThat(tradefedJobInfoList).hasSize(1);
    verify(sessionRequestHandlerUtil)
        .initializeJobConfig(
            eq(sessionRequestInfo),
            driverParamsCaptor.capture(),
            eq(MOCK_SUB_DEVICE_SPEC_LIST),
            any());
    assertThat(driverParamsCaptor.getValue())
        .containsEntry(
            "run_command_args",
            "-m mock_module --strict-include-filter \"strict_filter_1\" --strict-include-filter"
                + " \"strict_filter_2\" --enable-default-logs false");
  }

  @Test
  public void createXtsTradefedTestJob_strictIncludeFilters_ignoreOtherFilters() throws Exception {
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("cts")
            .setCommandLineArgs("cts")
            .setXtsType("cts")
            .setXtsRootDir(XTS_ROOT_DIR_PATH)
            .addAllModuleNames(ImmutableList.of("mock_module"))
            .addAllStrictIncludeFilters(ImmutableList.of("strict_filter"))
            .addAllIncludeFilters(ImmutableList.of("include_filter"))
            .addAllExcludeFilters(ImmutableList.of("exclude_filter"))
            .setEnableDefaultLogs(false);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> driverParamsCaptor = ArgumentCaptor.forClass(Map.class);

    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, ImmutableList.of("mock_module"));

    assertThat(tradefedJobInfoList).hasSize(1);
    verify(sessionRequestHandlerUtil)
        .initializeJobConfig(eq(sessionRequestInfo), driverParamsCaptor.capture(), any(), any());
    assertThat(driverParamsCaptor.getValue())
        .containsEntry(
            "run_command_args",
            "-m mock_module --strict-include-filter \"strict_filter\" --enable-default-logs false");
  }

  @Test
  public void createXtsTradefedTestJob_withGivenTest() throws Exception {
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("cts")
            .setCommandLineArgs("cts")
            .setXtsType("cts")
            .setXtsRootDir(XTS_ROOT_DIR_PATH)
            .putAllEnvVars(ImmutableMap.of("env_key1", "env_value1"))
            .addAllModuleNames(ImmutableList.of("module1"))
            .setTestName("test1")
            .setShardCount(2)
            .addAllExtraArgs(ImmutableList.of("--logcat-on-failure"))
            .setEnableDefaultLogs(false);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> driverParamsCaptor = ArgumentCaptor.forClass(Map.class);

    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(sessionRequestInfo, ImmutableList.of("module1"));

    assertThat(tradefedJobInfoList).hasSize(1);
    verify(sessionRequestHandlerUtil)
        .initializeJobConfig(eq(sessionRequestInfo), driverParamsCaptor.capture(), any(), any());
    assertThat(driverParamsCaptor.getValue())
        .containsExactly(
            "xts_type",
            "cts",
            "xts_root_dir",
            XTS_ROOT_DIR_PATH,
            "xts_test_plan",
            "cts",
            "env_vars",
            "{\"env_key1\":\"env_value1\"}",
            "run_command_args",
            "-m module1 -t \"test1\" --shard-count 2 --enable-default-logs false"
                + " --logcat-on-failure");
    assertThat(tradefedJobInfoList.get(0).extraJobProperties())
        .containsExactly(
            Job.XTS_TEST_PLAN,
            "cts",
            Job.FILTERED_TRADEFED_MODULES,
            "module1",
            Job.DEVICE_SUPPORTED_ABI_LIST,
            "");
  }

  @Test
  public void createXtsTradefedTestJob_enableDefaultLogsTrue() throws Exception {
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("cts")
            .setCommandLineArgs("cts")
            .setXtsType("cts")
            .setXtsRootDir(XTS_ROOT_DIR_PATH)
            .addAllModuleNames(ImmutableList.of("module1"))
            .setEnableDefaultLogs(true);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> driverParamsCaptor = ArgumentCaptor.forClass(Map.class);

    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(sessionRequestInfo, ImmutableList.of("module1"));

    assertThat(tradefedJobInfoList).hasSize(1);
    verify(sessionRequestHandlerUtil)
        .initializeJobConfig(eq(sessionRequestInfo), driverParamsCaptor.capture(), any(), any());
    assertThat(driverParamsCaptor.getValue())
        .containsEntry("run_command_args", "-m module1 --enable-default-logs true");
  }

  @Test
  public void createTfAndNonTfJobs_retry_generatesRetrySubPlanOnce() throws Exception {
    SubPlan subPlan = new SubPlan();
    subPlan.setPreviousSessionCommandLineArgs("cts --module-arg ModuleA:arg:value --shard-count 2");
    subPlan.addIncludeFilter("armeabi-v7a ModuleA android.test.Foo#test1");
    subPlan.addNonTfIncludeFilter("armeabi-v7a ModuleB");
    File xtsRootDir = folder.newFolder("xts_root_dir_retry_once");
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("retry")
                .setCommandLineArgs("retry --retry 0")
                .setXtsType("cts")
                .setXtsRootDir(xtsRootDir.getAbsolutePath())
                .setRetrySessionIndex(0));
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);
    when(previousResultLoader.getPrevSessionTestReportProperties(any(Path.class), anyInt(), any()))
        .thenReturn(Optional.empty());
    when(sessionRequestHandlerUtil.initializeJobConfig(any(), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());
    when(localFileUtil.isDirExist(xtsRootDir.toPath())).thenReturn(true);
    doCallRealMethod().when(localFileUtil).prepareDir(any(Path.class));
    doCallRealMethod()
        .when(sessionRequestHandlerUtil)
        .canCreateNonTradefedJobs(any(SessionRequestInfo.class));
    when(sessionRequestHandlerUtil.createXtsNonTradefedJobs(any(), any(), any()))
        .thenReturn(ImmutableList.of());

    ImmutableList<TradefedJobInfo> unusedTfJobs =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, ImmutableList.of("mock_module"));
    ImmutableList<JobInfo> unusedNonTfJobs =
        jobCreator.createXtsNonTradefedJobs(sessionRequestInfo);

    verify(retryGenerator).generateRetrySubPlan(any());
    ArgumentCaptor<SessionRequestInfo> tfRequest =
        ArgumentCaptor.forClass(SessionRequestInfo.class);
    ArgumentCaptor<SessionRequestInfo> nonTfRequest =
        ArgumentCaptor.forClass(SessionRequestInfo.class);
    verify(sessionRequestHandlerUtil).initializeJobConfig(tfRequest.capture(), any(), any(), any());
    verify(sessionRequestHandlerUtil)
        .createXtsNonTradefedJobs(nonTfRequest.capture(), eq(subPlan), any());
    // The previous session's args are preserved for both TF and non-TF jobs.
    for (SessionRequestInfo request :
        ImmutableList.of(tfRequest.getValue(), nonTfRequest.getValue())) {
      assertThat(request.getModuleArgsList()).containsExactly("ModuleA:arg:value");
      assertThat(request.hasShardCount()).isFalse();
    }
  }

  @Test
  public void createXtsTradefedTestJob_addSubPlanXmlPathForRetry() throws Exception {
    SubPlan subPlan = new SubPlan();
    subPlan.setPreviousSessionXtsTestPlan("cts");
    subPlan.setPreviousSessionDeviceBuildFingerprint("[fake device build fingerprint]");
    subPlan.addIncludeFilter("armeabi-v7a ModuleA android.test.Foo#test1");
    File xtsRootDir = folder.newFolder("xts_root_dir");
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("retry")
            .setCommandLineArgs("retry --retry 0")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .setRetrySessionIndex(0)
            .setEnableDefaultLogs(false);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> driverParamsCaptor = ArgumentCaptor.forClass(Map.class);

    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);
    doCallRealMethod().when(localFileUtil).prepareDir(any(Path.class));

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, ImmutableList.of("mock_module"));

    assertThat(tradefedJobInfoList).hasSize(1);
    verify(sessionRequestHandlerUtil)
        .initializeJobConfig(eq(sessionRequestInfo), driverParamsCaptor.capture(), any(), any());

    Map<String, String> driverParamsMap = driverParamsCaptor.getValue();
    assertThat(driverParamsMap).hasSize(6);
    assertThat(driverParamsMap)
        .containsAtLeast(
            "xts_type",
            "cts",
            "run_command_args",
            "--skip-device-info true --enable-default-logs false",
            "xts_root_dir",
            xtsRootDir.getAbsolutePath(),
            "xts_test_plan",
            "retry",
            "prev_session_xts_test_plan",
            "cts");
    assertThat(driverParamsMap.get("subplan_xml")).startsWith(xtsRootDir.getAbsolutePath());
  }

  @Test
  public void
      createXtsTradefedTestJob_retryWithoutPrevSessionDeviceBuildFingerprint_doesNotSkipDeviceInfo()
          throws Exception {
    SubPlan subPlan = new SubPlan();
    subPlan.setPreviousSessionXtsTestPlan("cts");
    // No previous session device build fingerprint set.
    subPlan.addIncludeFilter("armeabi-v7a ModuleA android.test.Foo#test1");
    File xtsRootDir = folder.newFolder("xts_root_dir_no_fp");
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("retry")
            .setCommandLineArgs("retry --retry 0")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .setRetrySessionIndex(0)
            .setEnableDefaultLogs(false);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> driverParamsCaptor = ArgumentCaptor.forClass(Map.class);

    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);
    doCallRealMethod().when(localFileUtil).prepareDir(any(Path.class));

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, ImmutableList.of("mock_module"));

    assertThat(tradefedJobInfoList).hasSize(1);
    verify(sessionRequestHandlerUtil)
        .initializeJobConfig(eq(sessionRequestInfo), driverParamsCaptor.capture(), any(), any());

    Map<String, String> driverParamsMap = driverParamsCaptor.getValue();
    assertThat(driverParamsMap).hasSize(6);
    assertThat(driverParamsMap)
        .containsAtLeast(
            "xts_type",
            "cts",
            "run_command_args",
            "--enable-default-logs false",
            "xts_root_dir",
            xtsRootDir.getAbsolutePath(),
            "xts_test_plan",
            "retry",
            "prev_session_xts_test_plan",
            "cts");
    assertThat(driverParamsMap.get("subplan_xml")).startsWith(xtsRootDir.getAbsolutePath());
  }

  @Test
  public void createXtsTradefedTestJobInfo_retrySubplanWithFilters() throws Exception {
    SubPlan subPlan = new SubPlan();
    subPlan.setPreviousSessionXtsTestPlan("cts");
    subPlan.setPreviousSessionDeviceBuildFingerprint("[fake device build fingerprint]");
    subPlan.addIncludeFilter("armeabi-v7a ModuleA android.test.Foo#test1");
    subPlan.addExcludeFilter("armeabi-v7a ModuleB android.test.Foo#test1");
    File xtsRootDir = folder.newFolder("xts_root_dir");
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("retry")
            .setCommandLineArgs("retry --retry 0")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .setRetrySessionIndex(0)
            .addAllIncludeFilters(ImmutableList.of("armeabi-v7a ModuleA android.test.Foo#test1"))
            .addAllExcludeFilters(ImmutableList.of("armeabi-v7a ModuleB android.test.Foo#test1"))
            .setEnableDefaultLogs(false);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> driverParamsCaptor = ArgumentCaptor.forClass(Map.class);
    ArgumentCaptor<RetryArgs> retryArgsCaptor = ArgumentCaptor.forClass(RetryArgs.class);

    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);
    doCallRealMethod().when(localFileUtil).prepareDir(any(Path.class));
    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, ImmutableList.of("mock_module"));

    assertThat(tradefedJobInfoList).hasSize(1);
    // Verify generator got correct input.
    verify(retryGenerator).generateRetrySubPlan(retryArgsCaptor.capture());
    assertThat(retryArgsCaptor.getValue().passedInIncludeFilters()).hasSize(1);
    assertThat(retryArgsCaptor.getValue().passedInIncludeFilters().iterator().next().filterString())
        .isEqualTo("armeabi-v7a ModuleA android.test.Foo#test1");
    assertThat(retryArgsCaptor.getValue().passedInExcludeFilters()).hasSize(1);
    assertThat(retryArgsCaptor.getValue().passedInExcludeFilters().iterator().next().filterString())
        .isEqualTo("armeabi-v7a ModuleB android.test.Foo#test1");

    verify(sessionRequestHandlerUtil)
        .initializeJobConfig(eq(sessionRequestInfo), driverParamsCaptor.capture(), any(), any());
    Map<String, String> driverParamsMap = driverParamsCaptor.getValue();
    assertThat(driverParamsMap).hasSize(6);
    assertThat(driverParamsMap)
        .containsAtLeast(
            "xts_type",
            "cts",
            "run_command_args",
            "--skip-device-info true --enable-default-logs false",
            "xts_root_dir",
            xtsRootDir.getAbsolutePath(),
            "xts_test_plan",
            "retry",
            "prev_session_xts_test_plan",
            "cts");
    assertThat(driverParamsMap.get("subplan_xml")).startsWith(xtsRootDir.getAbsolutePath());
  }

  @Test
  public void createXtsTradefedTestJobInfo_retrySubPlanWithOnlyStrictIncludeFilters()
      throws Exception {
    SubPlan subPlan = new SubPlan();
    subPlan.setPreviousSessionXtsTestPlan("cts");
    subPlan.addStrictIncludeFilter("armeabi-v7a ModuleA android.test.Foo#test1");
    File xtsRootDir = folder.newFolder("xts_root_dir_strict_include_retry");
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("retry")
            .setCommandLineArgs("retry --retry 0")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .setRetrySessionIndex(0)
            .setEnableDefaultLogs(false);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> driverParamsCaptor = ArgumentCaptor.forClass(Map.class);

    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);
    doCallRealMethod().when(localFileUtil).prepareDir(any(Path.class));
    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, ImmutableList.of("mock_module"));

    assertThat(tradefedJobInfoList).hasSize(1);
    verify(sessionRequestHandlerUtil)
        .initializeJobConfig(eq(sessionRequestInfo), driverParamsCaptor.capture(), any(), any());
    assertThat(Files.readString(Path.of(driverParamsCaptor.getValue().get("subplan_xml"))))
        .contains("strict_include=\"armeabi-v7a ModuleA android.test.Foo#test1\"");
  }

  @Test
  public void createXtsTradefedTestJobInfo_withPrevSessionTestPlanInTestReportProperties()
      throws Exception {
    SubPlan subPlan = new SubPlan();
    subPlan.setPreviousSessionDeviceBuildFingerprint("[fake device build fingerprint]");
    subPlan.addIncludeFilter("armeabi-v7a ModuleA android.test.Foo#test1");
    File xtsRootDir = folder.newFolder("xts_root_dir_test_report_prop");
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("retry")
            .setCommandLineArgs("retry --retry 0")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.getAbsolutePath())
            .setRetrySessionIndex(0)
            .setIsXtsDynamicDownloadEnabled(true)
            .setEnableDefaultLogs(false);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);

    Path testReportPropertiesFile = folder.newFile("test-report-prev-plan.properties").toPath();
    java.util.Properties testReportProperties = new java.util.Properties();
    testReportProperties.setProperty(SuiteCommon.TEST_REPORT_PROPERTY_HAS_TF_MODULE, "true");
    testReportProperties.setProperty(SuiteCommon.TEST_REPORT_PROPERTY_HAS_NON_TF_MODULE, "false");
    testReportProperties.setProperty(SuiteCommon.TEST_REPORT_PROPERTY_TEST_PLAN, "cts");
    try (FileOutputStream outputStream = new FileOutputStream(testReportPropertiesFile.toFile())) {
      testReportProperties.store(outputStream, null);
    }
    when(previousResultLoader.getPrevSessionTestReportProperties(any(Path.class), anyInt(), any()))
        .thenReturn(Optional.of(testReportPropertiesFile));
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);
    doCallRealMethod().when(localFileUtil).prepareDir(any(Path.class));
    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, ImmutableList.of("mock_module"));

    assertThat(tradefedJobInfoList).hasSize(1);
    assertThat(tradefedJobInfoList.get(0).extraJobProperties())
        .containsEntry(Job.IS_RUN_RETRY, "true");
  }

  @Test
  public void createXtsTradefedTestJob_tfRetryWithoutTfModule_throwsException() throws Exception {
    flags.set("use_tf_retry", "true");
    File xtsRootDir = folder.newFolder("xts_root_dir_tf_retry_no_tf");
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("retry")
                .setCommandLineArgs("retry --retry 0")
                .setXtsType("cts")
                .setXtsRootDir(xtsRootDir.getAbsolutePath())
                .setRetrySessionIndex(0));

    Path testReportPropertiesFile =
        folder.newFile("test-report-prev-plan-no-tf.properties").toPath();
    java.util.Properties testReportProperties = new java.util.Properties();
    testReportProperties.setProperty(SuiteCommon.TEST_REPORT_PROPERTY_HAS_TF_MODULE, "false");
    testReportProperties.setProperty(SuiteCommon.TEST_REPORT_PROPERTY_HAS_NON_TF_MODULE, "true");
    testReportProperties.setProperty(SuiteCommon.TEST_REPORT_PROPERTY_TEST_PLAN, "cts");
    try (FileOutputStream outputStream = new FileOutputStream(testReportPropertiesFile.toFile())) {
      testReportProperties.store(outputStream, null);
    }
    when(previousResultLoader.getPrevSessionTestReportProperties(any(Path.class), anyInt(), any()))
        .thenReturn(Optional.of(testReportPropertiesFile));

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                jobCreator.createXtsTradefedTestJobInfo(
                    sessionRequestInfo, ImmutableList.of("mock_module")));
    assertThat(exception.getErrorId()).isEqualTo(InfraErrorId.ATSC_TF_RETRY_WITHOUT_TF_MODULE);
  }

  @Test
  public void createXtsNonTradefedJobs_retry_noNonTfFailedTestsFound_throwException()
      throws Exception {
    when(localFileUtil.isDirExist(Path.of(XTS_ROOT_DIR_PATH))).thenReturn(true);
    doCallRealMethod()
        .when(sessionRequestHandlerUtil)
        .canCreateNonTradefedJobs(any(SessionRequestInfo.class));
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(new SubPlan());
    when(previousResultLoader.getPrevSessionTestReportProperties(any(Path.class), anyInt(), any()))
        .thenReturn(Optional.empty());

    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("retry")
            .setCommandLineArgs("retry")
            .setXtsType("cts")
            .setXtsRootDir(XTS_ROOT_DIR_PATH)
            .setRetrySessionIndex(0);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);
    assertThrows(
        MobileHarnessException.class,
        () -> jobCreator.createXtsNonTradefedJobs(sessionRequestInfo));
  }

  @Test
  public void createXtsTradefedTestJob_tfRetryWithModules() throws Exception {
    flags.setAll(ImmutableMap.of("enable_ats_mode", "true", "use_tf_retry", "true"));
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("retry")
            .setCommandLineArgs("retry --retry 0")
            .setXtsType("cts")
            .setXtsRootDir(XTS_ROOT_DIR_PATH)
            .setRetrySessionIndex(0)
            .addAllModuleNames(ImmutableList.of("mock_module[instant]"))
            .setEnableDefaultLogs(false);
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(builder);
    when(previousResultLoader.getPrevSessionTestReportProperties(any(Path.class), anyInt(), any()))
        .thenReturn(Optional.empty());
    Path testResultPath = folder.newFile("test_result.xml").toPath();
    Path testRecordPath = folder.newFile("test_record.pb").toPath();
    when(previousResultLoader.getPrevSessionResultFilesBundle(any(Path.class), anyInt(), any()))
        .thenReturn(
            Optional.of(
                TradefedResultFilesBundle.of(testResultPath, ImmutableList.of(testRecordPath))));
    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());

    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<Map<String, String>> driverParamsCaptor = ArgumentCaptor.forClass(Map.class);
    @SuppressWarnings("unchecked") // safe by specification
    ArgumentCaptor<ImmutableMultimap<String, String>> jobFilesCaptor =
        ArgumentCaptor.forClass(ImmutableMultimap.class);

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, ImmutableList.of("mock_module"));

    assertThat(tradefedJobInfoList).hasSize(1);
    verify(sessionRequestHandlerUtil)
        .initializeJobConfig(
            eq(sessionRequestInfo), driverParamsCaptor.capture(), any(), jobFilesCaptor.capture());
    assertThat(driverParamsCaptor.getValue())
        .containsExactly(
            "run_command_args",
            "-m mock_module[instant] --enable-default-logs false",
            "xts_type",
            "cts",
            "xts_root_dir",
            XTS_ROOT_DIR_PATH,
            "xts_test_plan",
            "retry",
            "prev_session_test_result_xml",
            testResultPath.toString());
    assertThat(jobFilesCaptor.getValue())
        .containsExactly(
            TradefedTestSpec.TAG_PREV_SESSION_TEST_RECORD_PB_FILES, testRecordPath.toString());
    assertThat(tradefedJobInfoList.get(0).extraJobProperties())
        .containsEntry(Job.IS_RUN_RETRY, "true");
  }

  @Test
  public void createXtsNonTradefedJobs_moblyOnly_setupAndTeardownJobsInjected() throws Exception {
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("cts")
            .setCommandLineArgs("cts")
            .setXtsType("cts")
            .setXtsRootDir(XTS_ROOT_DIR_PATH)
            .addAllModuleNames(ImmutableList.of("mock_mobly_module"));

    when(localFileUtil.isDirExist(any(Path.class))).thenReturn(true);
    when(sessionRequestHandlerUtil.canCreateNonTradefedJobs(any())).thenReturn(true);
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(any(), any()))
        .thenReturn(ImmutableList.of());
    when(sessionRequestHandlerUtil.createJobGenDir(any())).thenReturn(Path.of("/tmp/gen"));
    when(sessionRequestHandlerUtil.createJobTmpDir(any())).thenReturn(Path.of("/tmp/tmp"));

    // Create dummy jar with config
    File toolsDir = folder.newFolder("android-cts", "tools");
    File jarFile = new File(toolsDir, "cts-tradefed.jar");
    try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(jarFile))) {
      zos.putNextEntry(new ZipEntry("cts-preconditions.configv2"));
      String xml =
          "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
              + "<configuration description=\"CTS precondition v2 configs\">\n"
              + "    <target_preparer"
              + " class=\"com.google.wireless.qa.mobileharness.shared.api.decorator.AndroidCleanAppsDecorator\"/>\n"
              + "    <target_preparer"
              + " class=\"com.google.wireless.qa.mobileharness.shared.api.decorator.DeviceInfoCollectorDecorator\">\n"
              + "        <option name=\"apk\" value=\"CtsDeviceInfo.apk\"/>\n"
              + "        <option name=\"package_name\""
              + " value=\"com.android.compatibility.common.deviceinfo\"/>\n"
              + "        <option name=\"src_dir\" value=\"/sdcard/device-info-files/\"/>\n"
              + "        <option name=\"dest_dir\" value=\"device-info-files/\"/>\n"
              + "    </target_preparer>\n"
              + "    <target_preparer"
              + " class=\"com.google.wireless.qa.mobileharness.shared.api.decorator.ReportIntegrityCollectorDecorator\">\n"
              + "        <option name=\"apk\" value=\"ReportIntegrityInfo.apk\"/>\n"
              + "        <option name=\"package_name\""
              + " value=\"com.android.compatibility.common.reportintegrityinfo\"/>\n"
              + "        <option name=\"src_dir\" value=\"/sdcard/device-info-files/\"/>\n"
              + "    </target_preparer>\n"
              + "    <target_preparer"
              + " class=\"com.google.wireless.qa.mobileharness.shared.api.decorator.AndroidFilePullerDecorator\">\n"
              + "        <option name=\"file_path_on_device\" value=\"/sys/fs/selinux/policy\"/>\n"
              + "        <option name=\"pulled_file_dir\" value=\"vintf-files/sepolicy\"/>\n"
              + "    </target_preparer>\n"
              + "    <target_preparer"
              + " class=\"com.google.wireless.qa.mobileharness.shared.api.decorator.AndroidDumpSysDecorator\"/>\n"
              + "</configuration>";
      zos.write(xml.getBytes(UTF_8));
      zos.closeEntry();
    }
    when(localFileUtil.isFileExist(eq(jarFile.toPath()))).thenReturn(true);
    // Replace XTS_ROOT_DIR_PATH with the temp folder's root
    SessionRequestInfo.Builder newBuilder =
        builder.setXtsRootDir(folder.getRoot().getAbsolutePath()).setSessionId("session_id");
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(newBuilder);

    JobInfo mockJobInfo = Mockito.mock(JobInfo.class);
    when(mockJobInfo.locator()).thenReturn(new JobLocator("job_id", "mobly_job"));
    when(sessionRequestHandlerUtil.createXtsNonTradefedJobs(eq(sessionRequestInfo), any(), any()))
        .thenReturn(ImmutableList.of(mockJobInfo));

    ImmutableList<JobInfo> jobs = jobCreator.createXtsNonTradefedJobs(sessionRequestInfo);

    assertThat(jobs).containsExactly(mockJobInfo);

    Optional<JobInfo> setupJobOpt = jobCreator.createXtsSetupJob(sessionRequestInfo);
    assertThat(setupJobOpt).isPresent();
    JobInfo setupJob = setupJobOpt.get();
    assertThat(setupJob.locator().getName()).isEqualTo(XtsConstants.SETUP_JOB_NAME);
    assertThat(setupJob.properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.SETUP_JOB_NAME);
    assertThat(setupJob.properties().get("session_id")).isEqualTo("session_id");
    assertThat(setupJob.properties().get(PhaseSkippableDecoratorConstants.PROP_EXECUTION_MODE))
        .isEqualTo(PhaseSkippableDecoratorConstants.ExecutionMode.SETUP_ONLY.name());
    assertThat(setupJob.type().getDriver()).isEqualTo("NoOpDriver");
    assertThat(setupJob.setting().getNewTimeout().jobTimeout()).isEqualTo(Duration.ofMinutes(5));
    assertThat(setupJob.setting().getGenFileDir()).isEqualTo("/tmp/gen");
    verify(sessionRequestHandlerUtil).createJobGenDir(XtsConstants.SETUP_JOB_NAME);
    verify(sessionRequestHandlerUtil).createJobTmpDir(XtsConstants.SETUP_JOB_NAME);
    assertThat(setupJob.subDeviceSpecs().getAllSubDevices().get(0).decorators().getAll())
        .containsExactly(
            "AndroidCleanAppsDecorator",
            "DeviceInfoCollectorDecorator",
            "ReportIntegrityCollectorDecorator",
            "AndroidFilePullerDecorator")
        .inOrder();
    DeviceInfoCollectorDecoratorSpec spec =
        setupJob
            .subDeviceSpecs()
            .getAllSubDevices()
            .get(0)
            .scopedSpecs()
            .get("DeviceInfoCollectorDecoratorSpec")
            .asMessage(DeviceInfoCollectorDecoratorSpec.class);
    assertThat(spec).isNotNull();
    assertThat(spec.getApk()).isEqualTo("CtsDeviceInfo.apk");
    ReportIntegrityCollectorDecoratorSpec reportIntegritySpec =
        setupJob
            .subDeviceSpecs()
            .getAllSubDevices()
            .get(0)
            .scopedSpecs()
            .get("ReportIntegrityCollectorDecoratorSpec")
            .asMessage(ReportIntegrityCollectorDecoratorSpec.class);
    assertThat(reportIntegritySpec).isNotNull();
    assertThat(reportIntegritySpec.getApk()).isEqualTo("ReportIntegrityInfo.apk");
    assertThat(reportIntegritySpec.getPackageName())
        .isEqualTo("com.android.compatibility.common.reportintegrityinfo");
    assertThat(reportIntegritySpec.getSrcDir()).isEqualTo("/sdcard/device-info-files/");
    // xts_test_dir can't be statically configured in the config file so it is injected.
    assertThat(reportIntegritySpec.getXtsTestDir())
        .isEqualTo(folder.getRoot().toPath().resolve("android-cts/testcases").toString());
    AndroidFilePullerDecoratorSpec pullerSpec =
        setupJob
            .subDeviceSpecs()
            .getAllSubDevices()
            .get(0)
            .scopedSpecs()
            .get("AndroidFilePullerDecoratorSpec")
            .asMessage(AndroidFilePullerDecoratorSpec.class);
    assertThat(pullerSpec).isNotNull();
    assertThat(pullerSpec.getFilePathOnDevice()).isEqualTo("/sys/fs/selinux/policy");
    assertThat(pullerSpec.getPulledFileDir()).isEqualTo("vintf-files/sepolicy");

    Optional<JobInfo> teardownJobOpt = jobCreator.createXtsTearDownJob(sessionRequestInfo);
    assertThat(teardownJobOpt).isPresent();
    JobInfo teardownJob = teardownJobOpt.get();
    assertThat(teardownJob.locator().getName()).isEqualTo(XtsConstants.TEARDOWN_JOB_NAME);
    assertThat(teardownJob.properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.TEARDOWN_JOB_NAME);
    assertThat(teardownJob.properties().get("session_id")).isEqualTo("session_id");
    assertThat(teardownJob.properties().get(PhaseSkippableDecoratorConstants.PROP_EXECUTION_MODE))
        .isEqualTo(PhaseSkippableDecoratorConstants.ExecutionMode.TEARDOWN_ONLY.name());
    assertThat(teardownJob.type().getDriver()).isEqualTo("NoOpDriver");
    assertThat(teardownJob.subDeviceSpecs().getAllSubDevices().get(0).decorators().getAll())
        .containsExactly(
            "DeviceInfoCollectorDecorator", "AndroidFilePullerDecorator", "AndroidDumpSysDecorator")
        .inOrder();
  }

  @Test
  public void createXtsSetupAndTearDownJob_setupOnlyDecorators_createsOnlySetupJob()
      throws Exception {
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("cts")
            .setCommandLineArgs("cts")
            .setXtsType("cts")
            .setXtsRootDir(XTS_ROOT_DIR_PATH)
            .addAllModuleNames(ImmutableList.of("mock_mobly_module"));
    when(localFileUtil.isDirExist(any(Path.class))).thenReturn(true);
    when(sessionRequestHandlerUtil.canCreateNonTradefedJobs(any())).thenReturn(true);
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(any(), any()))
        .thenReturn(ImmutableList.of());
    when(sessionRequestHandlerUtil.getSessionSubDeviceSpecList(any(), anyBoolean()))
        .thenReturn(MOCK_SUB_DEVICE_SPEC_LIST);
    when(sessionRequestHandlerUtil.createJobGenDir(any())).thenReturn(Path.of("/tmp/gen"));
    when(sessionRequestHandlerUtil.createJobTmpDir(any())).thenReturn(Path.of("/tmp/tmp"));

    File xtsRootDir = folder.newFolder("xts_root_setup_only");
    File toolsDir = folder.newFolder("xts_root_setup_only", "android-cts", "tools");
    File jarFile = new File(toolsDir, "cts-tradefed.jar");
    try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(jarFile))) {
      zos.putNextEntry(new ZipEntry("cts-preconditions.configv2"));
      String xml =
          "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
              + "<configuration description=\"CTS precondition v2 configs\">\n"
              + "    <target_preparer"
              + " class=\"com.google.wireless.qa.mobileharness.shared.api.decorator.AndroidCleanAppsDecorator\"/>\n"
              + "</configuration>";
      zos.write(xml.getBytes(UTF_8));
      zos.closeEntry();
    }
    when(localFileUtil.isFileExist(eq(jarFile.toPath()))).thenReturn(true);
    SessionRequestInfo.Builder newBuilder =
        builder.setXtsRootDir(xtsRootDir.getAbsolutePath()).setXtsType("cts");
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(newBuilder);

    Optional<JobInfo> setupJobOpt = jobCreator.createXtsSetupJob(sessionRequestInfo);
    assertThat(setupJobOpt).isPresent();
    assertThat(setupJobOpt.get().subDeviceSpecs().getAllSubDevices().get(0).decorators().getAll())
        .containsExactly("AndroidCleanAppsDecorator");
    assertThat(
            setupJobOpt
                .get()
                .properties()
                .getOptional(PhaseSkippableDecoratorConstants.PROP_EXECUTION_MODE))
        .isEmpty();

    Optional<JobInfo> teardownJobOpt = jobCreator.createXtsTearDownJob(sessionRequestInfo);
    assertThat(teardownJobOpt).isEmpty();
  }

  @Test
  public void createXtsSetupAndTearDownJob_teardownOnlyDecorators_createsOnlyTeardownJob()
      throws Exception {
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan("cts")
            .setCommandLineArgs("cts")
            .setXtsType("cts")
            .setXtsRootDir(XTS_ROOT_DIR_PATH)
            .addAllModuleNames(ImmutableList.of("mock_mobly_module"));
    when(localFileUtil.isDirExist(any(Path.class))).thenReturn(true);
    when(sessionRequestHandlerUtil.canCreateNonTradefedJobs(any())).thenReturn(true);
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(any(), any()))
        .thenReturn(ImmutableList.of());
    when(sessionRequestHandlerUtil.getSessionSubDeviceSpecList(any(), anyBoolean()))
        .thenReturn(MOCK_SUB_DEVICE_SPEC_LIST);
    when(sessionRequestHandlerUtil.createJobGenDir(any())).thenReturn(Path.of("/tmp/gen"));
    when(sessionRequestHandlerUtil.createJobTmpDir(any())).thenReturn(Path.of("/tmp/tmp"));

    File xtsRootDir = folder.newFolder("xts_root_teardown_only");
    File toolsDir = folder.newFolder("xts_root_teardown_only", "android-cts", "tools");
    File jarFile = new File(toolsDir, "cts-tradefed.jar");
    try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(jarFile))) {
      zos.putNextEntry(new ZipEntry("cts-preconditions.configv2"));
      String xml =
          "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
              + "<configuration description=\"CTS precondition v2 configs\">\n"
              + "    <target_preparer"
              + " class=\"com.google.wireless.qa.mobileharness.shared.api.decorator.AndroidDumpSysDecorator\"/>\n"
              + "</configuration>";
      zos.write(xml.getBytes(UTF_8));
      zos.closeEntry();
    }
    when(localFileUtil.isFileExist(eq(jarFile.toPath()))).thenReturn(true);
    SessionRequestInfo.Builder newBuilder =
        builder.setXtsRootDir(xtsRootDir.getAbsolutePath()).setXtsType("cts");
    SessionRequestInfo sessionRequestInfo = SessionRequestInfoUtil.buildAndValidate(newBuilder);

    Optional<JobInfo> setupJobOpt = jobCreator.createXtsSetupJob(sessionRequestInfo);
    assertThat(setupJobOpt).isEmpty();

    Optional<JobInfo> teardownJobOpt = jobCreator.createXtsTearDownJob(sessionRequestInfo);
    assertThat(teardownJobOpt).isPresent();
    assertThat(
            teardownJobOpt.get().subDeviceSpecs().getAllSubDevices().get(0).decorators().getAll())
        .containsExactly("AndroidDumpSysDecorator");
    assertThat(
            teardownJobOpt
                .get()
                .properties()
                .getOptional(PhaseSkippableDecoratorConstants.PROP_EXECUTION_MODE))
        .isEmpty();
  }

  @Test
  public void createXtsSetupJob_subPlanWithNonTfOnly_createsSetupJob() throws Exception {
    File xtsRootDir = folder.newFolder("xts_root_subplan_non_tf");
    File subplansDir = folder.newFolder("xts_root_subplan_non_tf", "android-cts", "subplans");
    Path subPlanPath = new File(subplansDir, "npu.xml").toPath();
    Files.writeString(
        subPlanPath,
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <subPlan>
            <Entry include="arm64-v8a CtsNpuManagerMoblyTestCases CtsNpuManagerTest#test_foreground_app_finishes_first"/>
        </subPlan>
        """);

    File toolsDir = folder.newFolder("xts_root_subplan_non_tf", "android-cts", "tools");
    File jarFile = new File(toolsDir, "cts-tradefed.jar");
    try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(jarFile))) {
      zos.putNextEntry(new ZipEntry("cts-preconditions.configv2"));
      String xml =
          """
          <?xml version="1.0" encoding="utf-8"?>
          <configuration description="CTS precondition v2 configs">
              <target_preparer class="com.google.wireless.qa.mobileharness.shared.api.decorator.AndroidCleanAppsDecorator"/>
          </configuration>
          """;
      zos.write(xml.getBytes(UTF_8));
      zos.closeEntry();
    }
    when(localFileUtil.isFileExist(eq(jarFile.toPath()))).thenReturn(true);
    when(localFileUtil.isDirExist(any(Path.class))).thenReturn(true);

    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts-system")
                .setCommandLineArgs("cts-system --subplan npu")
                .setXtsRootDir(xtsRootDir.getAbsolutePath())
                .setXtsType("cts")
                .setSubPlanName("npu"));

    when(sessionRequestHandlerUtil.canCreateNonTradefedJobs(sessionRequestInfo)).thenReturn(true);
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(eq(sessionRequestInfo), any()))
        .thenReturn(ImmutableList.of("CtsSampleDeviceTestCases"));
    when(sessionRequestHandlerUtil.getSessionSubDeviceSpecList(any(), anyBoolean()))
        .thenReturn(MOCK_SUB_DEVICE_SPEC_LIST);
    when(sessionRequestHandlerUtil.createJobGenDir(any())).thenReturn(Path.of("/tmp/gen"));
    when(sessionRequestHandlerUtil.createJobTmpDir(any())).thenReturn(Path.of("/tmp/tmp"));

    Optional<JobInfo> setupJobOpt = jobCreator.createXtsSetupJob(sessionRequestInfo);
    assertThat(setupJobOpt).isPresent();
    assertThat(setupJobOpt.get().subDeviceSpecs().getAllSubDevices().get(0).decorators().getAll())
        .containsExactly("AndroidCleanAppsDecorator");
  }

  @Test
  public void createXtsSetupJob_subPlanWithTradefedExcludeFilters_doesNotCreateSetupJob()
      throws Exception {
    File xtsRootDir = folder.newFolder("xts_root_subplan_tf_exclude");
    File subplansDir = folder.newFolder("xts_root_subplan_tf_exclude", "android-cts", "subplans");
    Path subPlanPath = new File(subplansDir, "tf_exclude.xml").toPath();
    Files.writeString(
        subPlanPath,
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <subPlan>
            <Entry exclude="arm64-v8a ExcludedModule TestName"/>
        </subPlan>
        """);

    File toolsDir = folder.newFolder("xts_root_subplan_tf_exclude", "android-cts", "tools");
    File jarFile = new File(toolsDir, "cts-tradefed.jar");
    try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(jarFile))) {
      zos.putNextEntry(new ZipEntry("cts-preconditions.configv2"));
      String xml =
          """
          <?xml version="1.0" encoding="utf-8"?>
          <configuration description="CTS precondition v2 configs">
              <target_preparer class="com.google.wireless.qa.mobileharness.shared.api.decorator.AndroidCleanAppsDecorator"/>
          </configuration>
          """;
      zos.write(xml.getBytes(UTF_8));
      zos.closeEntry();
    }
    when(localFileUtil.isFileExist(eq(jarFile.toPath()))).thenReturn(true);
    when(localFileUtil.isDirExist(any(Path.class))).thenReturn(true);

    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts-system")
                .setCommandLineArgs("cts-system --subplan tf_exclude")
                .setXtsRootDir(xtsRootDir.getAbsolutePath())
                .setXtsType("cts")
                .setSubPlanName("tf_exclude"));

    when(sessionRequestHandlerUtil.canCreateNonTradefedJobs(sessionRequestInfo)).thenReturn(true);
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(eq(sessionRequestInfo), any()))
        .thenReturn(ImmutableList.of("ActiveModule", "ExcludedModule"));

    Optional<JobInfo> setupJobOpt = jobCreator.createXtsSetupJob(sessionRequestInfo);
    assertThat(setupJobOpt).isEmpty();
  }

  @Test
  public void createXtsSetupJob_subPlanWithStrictInclude_passesSubPlanAndSkipsSetupJob()
      throws Exception {
    File xtsRootDir = folder.newFolder("xts_root_subplan_tf_strict");
    File subplansDir = folder.newFolder("xts_root_subplan_tf_strict", "android-cts", "subplans");
    Files.writeString(
        new File(subplansDir, "tf_strict.xml").toPath(),
        """
        <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
        <subPlan>
            <Entry strict_include="arm64-v8a StrictModule TestName"/>
        </subPlan>
        """);

    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts-system")
                .setCommandLineArgs("cts-system --subplan tf_strict")
                .setXtsRootDir(xtsRootDir.getAbsolutePath())
                .setXtsType("cts")
                .setSubPlanName("tf_strict"));

    when(sessionRequestHandlerUtil.canCreateNonTradefedJobs(sessionRequestInfo)).thenReturn(true);
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(
            eq(sessionRequestInfo), any(), any(SubPlan.class)))
        .thenReturn(ImmutableList.of("StrictModule"));

    Optional<JobInfo> setupJobOpt = jobCreator.createXtsSetupJob(sessionRequestInfo);

    assertThat(setupJobOpt).isEmpty();
    verify(sessionRequestHandlerUtil)
        .getFilteredTradefedModules(eq(sessionRequestInfo), any(), any(SubPlan.class));
  }

  @Test
  public void createXtsSetupAndTearDownJob_dynamicMctsEnabled_createsJobsWithoutDecorators()
      throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts")
                .setCommandLineArgs("cts")
                .setXtsRootDir(XTS_ROOT_DIR_PATH)
                .setXtsType("cts")
                .setIsXtsDynamicDownloadEnabled(true));

    when(sessionRequestHandlerUtil.canCreateNonTradefedJobs(sessionRequestInfo)).thenReturn(false);
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(eq(sessionRequestInfo), any()))
        .thenReturn(ImmutableList.of("CtsSampleDeviceTestCases"));
    when(sessionRequestHandlerUtil.createJobGenDir(any())).thenReturn(Path.of("/tmp/gen"));
    when(sessionRequestHandlerUtil.createJobTmpDir(any())).thenReturn(Path.of("/tmp/tmp"));

    Optional<JobInfo> setupJobOpt = jobCreator.createXtsSetupJob(sessionRequestInfo);
    assertThat(setupJobOpt).isPresent();
    JobInfo setupJob = setupJobOpt.get();
    assertThat(setupJob.locator().getName()).isEqualTo(XtsConstants.SETUP_JOB_NAME);
    assertThat(setupJob.properties().get(XtsConstants.IS_XTS_DYNAMIC_DOWNLOAD_ENABLED))
        .isEqualTo("true");
    assertThat(setupJob.properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.SETUP_JOB_NAME);
    Duration expectedJobTimeout =
        min(SessionRequestHandlerUtil.DEFAULT_TRADEFED_JOB_TIMEOUT, Timeout.MAX_JOB_TIMEOUT);
    Duration expectedTestTimeout =
        min(
            SessionRequestHandlerUtil.calculateTestTimeout(
                SessionRequestHandlerUtil.DEFAULT_TRADEFED_JOB_TIMEOUT),
            Timeout.MAX_TEST_TIMEOUT);
    Duration expectedStartTimeout =
        min(
            SessionRequestHandlerUtil.DEFAULT_TRADEFED_START_TIMEOUT,
            expectedJobTimeout.minusMinutes(1));

    assertThat(setupJob.setting().getNewTimeout().jobTimeout()).isEqualTo(expectedJobTimeout);
    assertThat(setupJob.setting().getNewTimeout().testTimeout()).isEqualTo(expectedTestTimeout);
    assertThat(setupJob.setting().getNewTimeout().startTimeout()).isEqualTo(expectedStartTimeout);

    Optional<JobInfo> teardownJobOpt = jobCreator.createXtsTearDownJob(sessionRequestInfo);
    assertThat(teardownJobOpt).isPresent();
    JobInfo teardownJob = teardownJobOpt.get();
    assertThat(teardownJob.locator().getName()).isEqualTo(XtsConstants.TEARDOWN_JOB_NAME);
    assertThat(teardownJob.properties().get(XtsConstants.IS_XTS_DYNAMIC_DOWNLOAD_ENABLED))
        .isEqualTo("true");
    assertThat(teardownJob.properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.TEARDOWN_JOB_NAME);
    assertThat(teardownJob.subDeviceSpecs().getAllSubDevices().get(0).decorators().getAll())
        .isEmpty();
    assertThat(teardownJob.setting().getNewTimeout().jobTimeout()).isEqualTo(expectedJobTimeout);
    assertThat(teardownJob.setting().getNewTimeout().testTimeout()).isEqualTo(expectedTestTimeout);
    assertThat(teardownJob.setting().getNewTimeout().startTimeout())
        .isEqualTo(expectedStartTimeout);
  }

  @Test
  public void createXtsSetupAndTearDownJob_dynamicMctsEnabledWithCustomTimeout_usesCustomTimeout()
      throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts")
                .setCommandLineArgs("cts")
                .setXtsRootDir(XTS_ROOT_DIR_PATH)
                .setXtsType("cts")
                .setIsXtsDynamicDownloadEnabled(true)
                .setJobTimeout(toProtoDuration(Duration.ofHours(2)))
                .setStartTimeout(toProtoDuration(Duration.ofHours(1))));

    when(sessionRequestHandlerUtil.canCreateNonTradefedJobs(sessionRequestInfo)).thenReturn(false);
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(eq(sessionRequestInfo), any()))
        .thenReturn(ImmutableList.of("CtsSampleDeviceTestCases"));
    when(sessionRequestHandlerUtil.createJobGenDir(any())).thenReturn(Path.of("/tmp/gen"));
    when(sessionRequestHandlerUtil.createJobTmpDir(any())).thenReturn(Path.of("/tmp/tmp"));

    Optional<JobInfo> setupJobOpt = jobCreator.createXtsSetupJob(sessionRequestInfo);
    assertThat(setupJobOpt).isPresent();
    JobInfo setupJob = setupJobOpt.get();
    assertThat(setupJob.setting().getNewTimeout().jobTimeout()).isEqualTo(Duration.ofHours(2));
    assertThat(setupJob.setting().getNewTimeout().testTimeout())
        .isEqualTo(Duration.ofHours(2).minusMinutes(1));
    assertThat(setupJob.setting().getNewTimeout().startTimeout()).isEqualTo(Duration.ofHours(1));
  }

  @Test
  public void createXtsSetupAndTearDownJob_retryCtsPlan_createsJobs() throws Exception {
    Path testReportPropertiesFile = folder.newFile("test-report-retry-cts.properties").toPath();
    java.util.Properties testReportProperties = new java.util.Properties();
    testReportProperties.setProperty(SuiteCommon.TEST_REPORT_PROPERTY_TEST_PLAN, "cts");
    try (FileOutputStream outputStream = new FileOutputStream(testReportPropertiesFile.toFile())) {
      testReportProperties.store(outputStream, null);
    }
    when(previousResultLoader.getPrevSessionTestReportProperties(any(Path.class), anyInt(), any()))
        .thenReturn(Optional.of(testReportPropertiesFile));

    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("retry")
                .setCommandLineArgs("retry --retry 0")
                .setXtsRootDir(XTS_ROOT_DIR_PATH)
                .setXtsType("cts")
                .setRetrySessionIndex(0)
                .setIsXtsDynamicDownloadEnabled(true));

    when(sessionRequestHandlerUtil.canCreateNonTradefedJobs(sessionRequestInfo)).thenReturn(false);
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(eq(sessionRequestInfo), any()))
        .thenReturn(ImmutableList.of("ModuleA"));
    when(sessionRequestHandlerUtil.createJobGenDir(any())).thenReturn(Path.of("/tmp/gen"));
    when(sessionRequestHandlerUtil.createJobTmpDir(any())).thenReturn(Path.of("/tmp/tmp"));

    Optional<JobInfo> setupJobOpt = jobCreator.createXtsSetupJob(sessionRequestInfo);
    assertThat(setupJobOpt).isPresent();
    assertThat(setupJobOpt.get().properties().get(XtsConstants.IS_XTS_DYNAMIC_DOWNLOAD_ENABLED))
        .isEqualTo("true");

    Optional<JobInfo> teardownJobOpt = jobCreator.createXtsTearDownJob(sessionRequestInfo);
    assertThat(teardownJobOpt).isPresent();
    assertThat(teardownJobOpt.get().properties().get(XtsConstants.IS_XTS_DYNAMIC_DOWNLOAD_ENABLED))
        .isEqualTo("true");
  }

  @Test
  public void
      createXtsSetupAndTearDownJob_moduleShardingWithDynamicMcts_createsJobsWithDynamicDownload()
          throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts")
                .setCommandLineArgs("cts")
                .setXtsRootDir(XTS_ROOT_DIR_PATH)
                .setXtsType("cts")
                .setShardingMode(ShardingMode.MODULE)
                .setIsXtsDynamicDownloadEnabled(true));

    when(sessionRequestHandlerUtil.canCreateNonTradefedJobs(sessionRequestInfo)).thenReturn(false);
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(eq(sessionRequestInfo), any()))
        .thenReturn(ImmutableList.of("CtsSampleDeviceTestCases"));
    when(sessionRequestHandlerUtil.createJobGenDir(any())).thenReturn(Path.of("/tmp/gen"));
    when(sessionRequestHandlerUtil.createJobTmpDir(any())).thenReturn(Path.of("/tmp/tmp"));

    Optional<JobInfo> setupJobOpt = jobCreator.createXtsSetupJob(sessionRequestInfo);
    assertThat(setupJobOpt).isPresent();
    JobInfo setupJob = setupJobOpt.get();
    assertThat(setupJob.locator().getName()).isEqualTo(XtsConstants.SETUP_JOB_NAME);
    assertThat(setupJob.properties().get(XtsConstants.IS_XTS_DYNAMIC_DOWNLOAD_ENABLED))
        .isEqualTo("true");
    Duration expectedJobTimeout =
        min(SessionRequestHandlerUtil.DEFAULT_TRADEFED_JOB_TIMEOUT, Timeout.MAX_JOB_TIMEOUT);
    Duration expectedTestTimeout =
        min(
            SessionRequestHandlerUtil.calculateTestTimeout(
                SessionRequestHandlerUtil.DEFAULT_TRADEFED_JOB_TIMEOUT),
            Timeout.MAX_TEST_TIMEOUT);
    Duration expectedStartTimeout =
        min(
            SessionRequestHandlerUtil.DEFAULT_TRADEFED_START_TIMEOUT,
            expectedJobTimeout.minusMinutes(1));
    assertThat(setupJob.setting().getNewTimeout().jobTimeout()).isEqualTo(expectedJobTimeout);
    assertThat(setupJob.setting().getNewTimeout().testTimeout()).isEqualTo(expectedTestTimeout);
    assertThat(setupJob.setting().getNewTimeout().startTimeout()).isEqualTo(expectedStartTimeout);

    Optional<JobInfo> teardownJobOpt = jobCreator.createXtsTearDownJob(sessionRequestInfo);
    assertThat(teardownJobOpt).isPresent();
    JobInfo teardownJob = teardownJobOpt.get();
    assertThat(teardownJob.locator().getName()).isEqualTo(XtsConstants.TEARDOWN_JOB_NAME);
    assertThat(teardownJob.properties().get(XtsConstants.IS_XTS_DYNAMIC_DOWNLOAD_ENABLED))
        .isEqualTo("true");
    assertThat(teardownJob.setting().getNewTimeout().jobTimeout()).isEqualTo(expectedJobTimeout);
    assertThat(teardownJob.setting().getNewTimeout().testTimeout()).isEqualTo(expectedTestTimeout);
    assertThat(teardownJob.setting().getNewTimeout().startTimeout())
        .isEqualTo(expectedStartTimeout);
  }

  @Test
  public void createXtsSetupAndTearDownJob_retryNonCtsPlan_doesNotCreateJobs() throws Exception {
    Path testReportPropertiesFile = folder.newFile("test-report-retry-non-cts.properties").toPath();
    java.util.Properties testReportProperties = new java.util.Properties();
    testReportProperties.setProperty(SuiteCommon.TEST_REPORT_PROPERTY_TEST_PLAN, "cts-camera");
    try (FileOutputStream outputStream = new FileOutputStream(testReportPropertiesFile.toFile())) {
      testReportProperties.store(outputStream, null);
    }
    when(previousResultLoader.getPrevSessionTestReportProperties(any(Path.class), anyInt(), any()))
        .thenReturn(Optional.of(testReportPropertiesFile));

    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("retry")
                .setCommandLineArgs("retry --retry 0")
                .setXtsRootDir(XTS_ROOT_DIR_PATH)
                .setXtsType("cts")
                .setRetrySessionIndex(0)
                .setIsXtsDynamicDownloadEnabled(true));

    when(sessionRequestHandlerUtil.canCreateNonTradefedJobs(sessionRequestInfo)).thenReturn(false);
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(eq(sessionRequestInfo), any()))
        .thenReturn(ImmutableList.of("ModuleA"));

    Optional<JobInfo> setupJobOpt = jobCreator.createXtsSetupJob(sessionRequestInfo);
    assertThat(setupJobOpt).isEmpty();

    Optional<JobInfo> teardownJobOpt = jobCreator.createXtsTearDownJob(sessionRequestInfo);
    assertThat(teardownJobOpt).isEmpty();
  }

  @Test
  public void createXtsSetupJob_svrEnabled_setsSvrProperties() throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts-svr")
                .setSessionId("session_123")
                .setCommandLineArgs("cts-svr")
                .setXtsRootDir(XTS_ROOT_DIR_PATH)
                .setXtsType("cts"));

    when(sessionRequestHandlerUtil.createJobGenDir(any())).thenReturn(Path.of("/tmp/gen"));
    when(sessionRequestHandlerUtil.createJobTmpDir(any())).thenReturn(Path.of("/tmp/tmp"));

    Optional<JobInfo> setupJobOpt = jobCreator.createXtsSetupJob(sessionRequestInfo);
    assertThat(setupJobOpt).isPresent();
    JobInfo setupJob = setupJobOpt.get();
    assertThat(setupJob.properties().get(XtsConstants.IS_SYSTEM_VENDOR_REUSE_ENABLED))
        .isEqualTo("true");
    Path expectedSubPlanPath =
        SessionHandlerHelper.getSvrSubPlanFilePath(
            Path.of(XTS_ROOT_DIR_PATH), "cts", sessionRequestInfo.getSessionId());
    assertThat(setupJob.properties().get(Job.SVR_SUBPLAN_FILE_PATH))
        .isEqualTo(expectedSubPlanPath.toString());
    assertThat(setupJob.properties().get(Job.SESSION_ID))
        .isEqualTo(sessionRequestInfo.getSessionId());
  }

  @Test
  public void createXtsTradefedTestJobInfo_svrEnabledWithoutSubplan_throwsException() {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts-svr")
                .setSessionId("session_123")
                .setSubPlanName(SessionHandlerHelper.getSvrSubPlanFileName("session_123"))
                .setCommandLineArgs("cts-svr")
                .setXtsRootDir(XTS_ROOT_DIR_PATH)
                .setXtsType("cts"));

    assertThrows(
        MobileHarnessException.class,
        () ->
            jobCreator.createXtsTradefedTestJobInfo(
                sessionRequestInfo, ImmutableList.of("mock_module")));
  }

  @Test
  public void createXtsTradefedTestJob_setsConsoleTradefedJobParams() throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts")
                .setCommandLineArgs("cts")
                .setXtsType("cts")
                .setXtsRootDir(XTS_ROOT_DIR_PATH)
                .setXtsLogRootPath("/path/to/xts_logs/2026.10.09_12.00.00")
                .setIncrementalResultStoreDir(
                    "/path/to/xts_results/2026.10.09_12.00.00/incremental"));
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(eq(sessionRequestInfo), any()))
        .thenReturn(ImmutableList.of("mock_module"));
    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.newBuilder().setName("mock_job").build());
    when(sessionRequestHandlerUtil.createXtsTradefedTestJob(eq(sessionRequestInfo), any()))
        .thenAnswer(invocation -> {
          JobInfo jobInfo = mock(JobInfo.class);
          when(jobInfo.params()).thenReturn(new Params(new Timing()));
          when(jobInfo.properties()).thenReturn(new Properties(new Timing()));
          return jobInfo;
        });

    ImmutableList<JobInfo> jobInfos = jobCreator.createXtsTradefedTestJob(sessionRequestInfo);

    assertThat(jobInfos).hasSize(1);
    assertThat(jobInfos.get(0).params().get("xts_log_root_path"))
        .isEqualTo("/path/to/xts_logs/2026.10.09_12.00.00");
    assertThat(jobInfos.get(0).params().get("incremental_result_store_dir"))
        .isEqualTo("/path/to/xts_results/2026.10.09_12.00.00/incremental");
    assertThat(jobInfos.get(0).params().get("disable_tf_result_log")).isEqualTo("true");
  }

  @Test
  public void createXtsSetupJob_moduleShardingWithSkipDeviceInfo_setsSkipDeviceInfoInSpec()
      throws Exception {
    when(sessionRequestHandlerUtil.createJobGenDir(any())).thenReturn(Path.of("/tmp/gen"));
    when(sessionRequestHandlerUtil.createJobTmpDir(any())).thenReturn(Path.of("/tmp/tmp"));

    File toolsDir = folder.newFolder("android-cts", "tools");
    File jarFile = new File(toolsDir, "cts-tradefed.jar");
    try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(jarFile))) {
      zos.putNextEntry(new ZipEntry("cts-preconditions.configv2"));
      String xml =
          "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
              + "<configuration description=\"CTS precondition v2 configs\">\n"
              + "    <target_preparer"
              + " class=\"com.google.wireless.qa.mobileharness.shared.api.decorator.DeviceInfoCollectorDecorator\">\n"
              + "        <option name=\"apk\" value=\"CtsDeviceInfo.apk\"/>\n"
              + "        <option name=\"package_name\""
              + " value=\"com.android.compatibility.common.deviceinfo\"/>\n"
              + "    </target_preparer>\n"
              + "</configuration>";
      zos.write(xml.getBytes(UTF_8));
      zos.closeEntry();
    }
    when(localFileUtil.isFileExist(eq(jarFile.toPath()))).thenReturn(true);

    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts")
                .setCommandLineArgs("cts --sharding-mode MODULE -d")
                .setXtsType("cts")
                .setXtsRootDir(folder.getRoot().getAbsolutePath())
                .setShardingMode(ShardingMode.MODULE)
                .setSkipDeviceInfo(true));

    Optional<JobInfo> setupJobOpt = jobCreator.createXtsSetupJob(sessionRequestInfo);

    assertThat(setupJobOpt).isPresent();
    DeviceInfoCollectorDecoratorSpec spec =
        setupJobOpt
            .get()
            .subDeviceSpecs()
            .getAllSubDevices()
            .get(0)
            .scopedSpecs()
            .get("DeviceInfoCollectorDecoratorSpec")
            .asMessage(DeviceInfoCollectorDecoratorSpec.class);
    assertThat(spec).isNotNull();
    assertThat(spec.getSkipDeviceInfo()).isTrue();
  }

  @Test
  public void onMainJobsCreated_firstRun_writesMetadataToIncrementalStoreDir() throws Exception {
    Path storeDir = folder.newFolder("session_result").toPath().resolve("incremental");
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("cts")
                .setCommandLineArgs("cts --shard-count 2")
                .setXtsType("cts")
                .setXtsRootDir(XTS_ROOT_DIR_PATH)
                .setIncrementalResultStoreDir(storeDir.toString()));

    jobCreator.onMainJobsCreated(
        sessionRequestInfo, ImmutableList.of(mockJobWithProperties()), ImmutableList.of());

    Path metadataPath = storeDir.resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME);
    assertThat(IncrementalSessionMetadataUtil.readFromFile(metadataPath))
        .isEqualTo(
            IncrementalSessionMetadata.newBuilder()
                .setCommandLineArgs("cts --shard-count 2")
                .setTestPlan("cts")
                .addExpectedTfJobNames(XtsConstants.STATIC_XTS_JOB_NAME)
                .addPendingTfJobNames(XtsConstants.STATIC_XTS_JOB_NAME)
                .setHasTfModule(true)
                .setHasNonTfModule(false)
                .build());
    assertThat(Files.exists(storeDir.resolve(XtsConstants.INCREMENTAL_BASELINE_FILE_NAME)))
        .isFalse();
  }

  @Test
  public void onMainJobsCreated_retry_writesCachedBaselineWithoutAppendingRunHistory()
      throws Exception {
    Run existingRun = Run.newBuilder().setPassedTests(1).setFailedTests(1).build();
    Result parentResult =
        Result.newBuilder()
            .setRunHistory(RunHistory.newBuilder().addRun(existingRun))
            .addModuleInfo(
                Module.newBuilder()
                    .setName("CtsMod1")
                    .setAbi("arm64-v8a")
                    .addTestCase(
                        TestCase.newBuilder()
                            .setName("SampleTest")
                            .addTest(
                                ReportProto.Test.newBuilder()
                                    .setName("testPass")
                                    .setResult("pass"))))
            .build();
    Path retryStoreDir = folder.newFolder("retry_session_result").toPath().resolve("incremental");
    SessionRequestInfo sessionRequestInfo =
        prepareIncrementalRetryRequest(parentResult, retryStoreDir);

    jobCreator.onMainJobsCreated(
        sessionRequestInfo, ImmutableList.of(mockJobWithProperties()), ImmutableList.of());

    Path baselinePath = retryStoreDir.resolve(XtsConstants.INCREMENTAL_BASELINE_FILE_NAME);
    assertThat(Files.isRegularFile(baselinePath)).isTrue();
    Result writtenBaseline =
        Result.parseFrom(
            Files.readAllBytes(baselinePath), ExtensionRegistryLite.getEmptyRegistry());
    assertThat(writtenBaseline.getRunHistory().getRunList()).containsExactly(existingRun);
    assertThat(writtenBaseline.getModuleInfo(0).getTestCase(0).getTest(0).getMetricList())
        .containsExactly(
            Metric.newBuilder().setKey(XmlConstants.METRIC_CACHED_KEY).setContent("true").build());
  }

  @Test
  public void onMainJobsCreated_retryBaselineWriteFails_throwsMobileHarnessException()
      throws Exception {
    Path retryStoreDir = folder.newFolder("retry_fail_result").toPath().resolve("incremental");
    // Occupy baseline.pb with a directory so writeIfAbsent fails.
    Files.createDirectories(retryStoreDir.resolve(XtsConstants.INCREMENTAL_BASELINE_FILE_NAME));
    SessionRequestInfo sessionRequestInfo =
        prepareIncrementalRetryRequest(Result.getDefaultInstance(), retryStoreDir);

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class,
            () ->
                jobCreator.onMainJobsCreated(
                    sessionRequestInfo,
                    ImmutableList.of(mockJobWithProperties()),
                    ImmutableList.of()));
    assertThat(thrown.getErrorId()).isEqualTo(ExtErrorId.TEST_RECORD_WRITE_PROTO_FILE_ERROR);
  }

  private SessionRequestInfo prepareIncrementalRetryRequest(Result parentResult, Path retryStoreDir)
      throws Exception {
    Path xtsRootDir = folder.newFolder("xts_root").toPath();
    String parentDirName = "2026.01.01_00.00.00";
    Path parentStoreDir =
        Files.createDirectories(
            xtsRootDir
                .resolve("android-cts/results")
                .resolve(parentDirName)
                .resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME));
    IncrementalSessionMetadataUtil.writeIfAbsent(
        IncrementalSessionMetadata.newBuilder()
            .setCommandLineArgs("cts")
            .setTestPlan("cts")
            .setHasTfModule(true)
            .build(),
        parentStoreDir.resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME));
    when(previousResultLoader.loadPreviousResult(
            xtsRootDir.resolve("android-cts/results"), null, parentDirName))
        .thenReturn(parentResult);
    return SessionRequestInfoUtil.buildAndValidate(
        SessionRequestInfo.newBuilder()
            .setTestPlan("retry")
            .setCommandLineArgs("retry --retry 0")
            .setXtsType("cts")
            .setXtsRootDir(xtsRootDir.toString())
            .setRetrySessionResultDirName(parentDirName)
            .setIncrementalResultStoreDir(retryStoreDir.toString()));
  }

  @Test
  public void createXtsSetupAndTearDownJob_retryWithMetadataFallbackCtsPlan_createsJobs()
      throws Exception {
    when(previousResultLoader.getPrevSessionTestReportProperties(any(Path.class), anyInt(), any()))
        .thenReturn(Optional.empty());
    when(previousResultLoader.getPrevSessionIncrementalMetadata(any(Path.class), anyInt(), any()))
        .thenReturn(
            Optional.of(IncrementalSessionMetadata.newBuilder().setTestPlan("cts").build()));

    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("retry")
                .setCommandLineArgs("retry --retry 0")
                .setXtsRootDir(XTS_ROOT_DIR_PATH)
                .setXtsType("cts")
                .setRetrySessionIndex(0)
                .setIsXtsDynamicDownloadEnabled(true));

    when(sessionRequestHandlerUtil.canCreateNonTradefedJobs(sessionRequestInfo)).thenReturn(false);
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(eq(sessionRequestInfo), any()))
        .thenReturn(ImmutableList.of("ModuleA"));
    when(sessionRequestHandlerUtil.createJobGenDir(any())).thenReturn(Path.of("/tmp/gen"));
    when(sessionRequestHandlerUtil.createJobTmpDir(any())).thenReturn(Path.of("/tmp/tmp"));

    Optional<JobInfo> setupJobOpt = jobCreator.createXtsSetupJob(sessionRequestInfo);
    assertThat(setupJobOpt).isPresent();
    assertThat(setupJobOpt.get().properties().get(XtsConstants.IS_XTS_DYNAMIC_DOWNLOAD_ENABLED))
        .isEqualTo("true");

    Optional<JobInfo> teardownJobOpt = jobCreator.createXtsTearDownJob(sessionRequestInfo);
    assertThat(teardownJobOpt).isPresent();
    assertThat(teardownJobOpt.get().properties().get(XtsConstants.IS_XTS_DYNAMIC_DOWNLOAD_ENABLED))
        .isEqualTo("true");
  }

  @Test
  public void createXtsTradefedTestJobInfo_metadataFallback_setsPrevSessionHasTfAndNonTfProperties()
      throws Exception {
    SubPlan subPlan = new SubPlan();
    subPlan.setPreviousSessionDeviceBuildFingerprint("[fake device build fingerprint]");
    subPlan.addIncludeFilter("armeabi-v7a ModuleA android.test.Foo#test1");
    File xtsRootDir = folder.newFolder("xts_root_dir_metadata_props");
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("retry")
                .setCommandLineArgs("retry --retry 0")
                .setXtsType("cts")
                .setXtsRootDir(xtsRootDir.getAbsolutePath())
                .setRetrySessionIndex(0)
                .setEnableDefaultLogs(false));

    when(previousResultLoader.getPrevSessionTestReportProperties(any(Path.class), anyInt(), any()))
        .thenReturn(Optional.empty());
    when(previousResultLoader.getPrevSessionIncrementalMetadata(any(Path.class), anyInt(), any()))
        .thenReturn(
            Optional.of(
                IncrementalSessionMetadata.newBuilder()
                    .setHasTfModule(true)
                    .setHasNonTfModule(true)
                    .build()));
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);
    doCallRealMethod().when(localFileUtil).prepareDir(any(Path.class));
    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, ImmutableList.of("mock_module"));

    assertThat(tradefedJobInfoList).hasSize(1);
    assertThat(tradefedJobInfoList.get(0).extraJobProperties())
        .containsAtLeast(
            Job.IS_RUN_RETRY,
            "true",
            Job.PREV_SESSION_HAS_TF_MODULE,
            "true",
            Job.PREV_SESSION_HAS_NON_TF_MODULE,
            "true");
  }

  @Test
  public void createXtsTradefedTestJobInfo_testReportPropertiesPresent_skipsMetadataFallback()
      throws Exception {
    SubPlan subPlan = new SubPlan();
    subPlan.setPreviousSessionDeviceBuildFingerprint("[fake device build fingerprint]");
    subPlan.addIncludeFilter("armeabi-v7a ModuleA android.test.Foo#test1");
    File xtsRootDir = folder.newFolder("xts_root_dir_props_precedence");
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("retry")
                .setCommandLineArgs("retry --retry 0")
                .setXtsType("cts")
                .setXtsRootDir(xtsRootDir.getAbsolutePath())
                .setRetrySessionIndex(0)
                .setEnableDefaultLogs(false));

    Path testReportPropertiesFile = folder.newFile("test-report-precedence.properties").toPath();
    java.util.Properties testReportProperties = new java.util.Properties();
    testReportProperties.setProperty(SuiteCommon.TEST_REPORT_PROPERTY_HAS_TF_MODULE, "true");
    testReportProperties.setProperty(SuiteCommon.TEST_REPORT_PROPERTY_HAS_NON_TF_MODULE, "false");
    testReportProperties.setProperty(SuiteCommon.TEST_REPORT_PROPERTY_TEST_PLAN, "cts");
    try (FileOutputStream outputStream = new FileOutputStream(testReportPropertiesFile.toFile())) {
      testReportProperties.store(outputStream, null);
    }
    when(previousResultLoader.getPrevSessionTestReportProperties(any(Path.class), anyInt(), any()))
        .thenReturn(Optional.of(testReportPropertiesFile));
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);
    doCallRealMethod().when(localFileUtil).prepareDir(any(Path.class));
    when(sessionRequestHandlerUtil.initializeJobConfig(eq(sessionRequestInfo), any(), any(), any()))
        .thenReturn(JobConfig.getDefaultInstance());

    ImmutableList<TradefedJobInfo> tradefedJobInfoList =
        jobCreator.createXtsTradefedTestJobInfo(
            sessionRequestInfo, ImmutableList.of("mock_module"));

    assertThat(tradefedJobInfoList).hasSize(1);
    assertThat(tradefedJobInfoList.get(0).extraJobProperties())
        .containsAtLeast(
            Job.PREV_SESSION_HAS_TF_MODULE, "true", Job.PREV_SESSION_HAS_NON_TF_MODULE, "false");
    verify(previousResultLoader, never()).getPrevSessionIncrementalMetadata(any(), any(), any());
  }

  @Test
  public void createXtsNonTradefedJobs_metadataFallbackWithoutNonTfModule_throwsException()
      throws Exception {
    when(localFileUtil.isDirExist(Path.of(XTS_ROOT_DIR_PATH))).thenReturn(true);
    doCallRealMethod()
        .when(sessionRequestHandlerUtil)
        .canCreateNonTradefedJobs(any(SessionRequestInfo.class));
    when(previousResultLoader.getPrevSessionTestReportProperties(any(Path.class), anyInt(), any()))
        .thenReturn(Optional.empty());
    when(previousResultLoader.getPrevSessionIncrementalMetadata(any(Path.class), anyInt(), any()))
        .thenReturn(
            Optional.of(IncrementalSessionMetadata.newBuilder().setHasNonTfModule(false).build()));

    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            SessionRequestInfo.newBuilder()
                .setTestPlan("retry")
                .setCommandLineArgs("retry --retry 0")
                .setXtsType("cts")
                .setXtsRootDir(XTS_ROOT_DIR_PATH)
                .setRetrySessionIndex(0));

    MobileHarnessException thrown =
        assertThrows(
            MobileHarnessException.class,
            () -> jobCreator.createXtsNonTradefedJobs(sessionRequestInfo));
    assertThat(thrown.getErrorId()).isEqualTo(InfraErrorId.XTS_NO_MATCHED_NON_TF_MODULES_TO_RETRY);
  }

  @Test
  public void createXtsTradefedTestJob_retryWithPendingMcts_restoresPendingJobScopeAndRetryProps()
      throws Exception {
    IncrementalSessionMetadata parentMetadata =
        pendingMctsMetadata(
                "cts -m CtsStaticMod -m CtsMctsMod"
                    + " --module-metadata-include-filter component \"media\""
                    + " --subplan orig_sub")
            .setHasNonTfModule(true)
            .addSubplanTfStrictIncludeFilters("arm64-v8a CtsMctsMod Test#strict")
            .build();
    SubPlan retrySubPlan = new SubPlan();
    retrySubPlan.setPreviousSessionXtsTestPlan("cts");
    retrySubPlan.setPreviousSessionDeviceBuildFingerprint("[fake device build fingerprint]");
    retrySubPlan.addIncludeFilter("arm64-v8a CtsStaticMod");
    Path xtsRootDir = setUpPendingMctsParent(parentMetadata, retrySubPlan);
    SessionRequestInfo retryRequest =
        pendingMctsRetryRequest(xtsRootDir).setEnableDefaultLogs(false).build();

    JobInfo mctsJob =
        jobCreator
            .createXtsTradefedTestJob(
                retryRequest, ImmutableSet.of("CtsMctsMod"), /* skipDynamicMctsJob= */ false)
            .get(1);

    assertThat(mctsJob.params().getOptional("prev_session_xts_test_plan")).isEmpty();
    String subPlanXml = mctsJob.params().get("subplan_xml");
    assertThat(subPlanXml).contains("tf_retry_session_orig_");
    assertThat(SessionHandlerHelper.loadSubPlan(new File(subPlanXml)).getAllStrictIncludeFilters())
        .containsExactly("arm64-v8a CtsMctsMod Test#strict");
    assertThat(mctsJob.params().get("run_command_args")).contains("-m CtsMctsMod");
    assertThat(mctsJob.params().get("run_command_args")).doesNotContain("CtsStaticMod");
    assertThat(mctsJob.params().get("run_command_args"))
        .contains("--module-metadata-include-filter \"component\" \"media\"");
    assertThat(mctsJob.params().get("run_command_args")).contains("--skip-device-info true");
    assertThat(mctsJob.properties().get(Job.IS_RUN_RETRY)).isEqualTo("true");
    assertThat(mctsJob.properties().get(Job.PREV_SESSION_HAS_TF_MODULE)).isEqualTo("true");
    assertThat(mctsJob.properties().get(Job.PREV_SESSION_HAS_NON_TF_MODULE)).isEqualTo("true");
    assertThat(mctsJob.properties().get(Job.PREV_SESSION_DEVICE_BUILD_FINGERPRINT))
        .isEqualTo("[fake device build fingerprint]");

    // Include-only subplan filters are also restored when strict_include is absent.
    when(previousResultLoader.getPrevSessionIncrementalMetadata(any(Path.class), any(), any()))
        .thenReturn(
            Optional.of(
                parentMetadata.toBuilder()
                    .clearSubplanTfStrictIncludeFilters()
                    .addSubplanTfIncludeFilters("arm64-v8a CtsMctsMod")
                    .build()));
    String includeSubPlanXml =
        jobCreator
            .createXtsTradefedTestJob(
                retryRequest, ImmutableSet.of("CtsMctsMod"), /* skipDynamicMctsJob= */ false)
            .get(1)
            .params()
            .get("subplan_xml");
    assertThat(
            SessionHandlerHelper.loadSubPlan(new File(includeSubPlanXml)).getAllTfIncludeFilters())
        .containsExactly("arm64-v8a CtsMctsMod");
  }

  @Test
  public void createXtsTradefedTestJob_narrowedRetryWithPendingMcts_keepsRetryJobsAndPendingName()
      throws Exception {
    IncrementalSessionMetadata parentMetadata = pendingMctsMetadata("cts").build();
    SubPlan retrySubPlan = new SubPlan();
    retrySubPlan.setPreviousSessionXtsTestPlan("cts");
    retrySubPlan.addIncludeFilter("arm64-v8a CtsStaticMod Test#fail");
    Path xtsRootDir = setUpPendingMctsParent(parentMetadata, retrySubPlan);
    when(previousResultLoader.loadPreviousResult(any(Path.class), any(), eq(PENDING_PARENT_DIR)))
        .thenReturn(Result.getDefaultInstance());

    SessionRequestInfo failedRetryRequest =
        pendingMctsRetryRequest(xtsRootDir)
            .setCommandLineArgs("retry --retry 0 --retry-type failed")
            .setRetryType(RetryType.FAILED)
            .build();
    Path failedRetryStoreDir = Path.of(failedRetryRequest.getIncrementalResultStoreDir());

    ImmutableList<JobInfo> failedJobs =
        jobCreator.createXtsTradefedTestJob(
            failedRetryRequest, ImmutableSet.of("CtsMctsMod"), /* skipDynamicMctsJob= */ false);
    assertThat(failedJobs).hasSize(2);
    for (JobInfo job : failedJobs) {
      assertThat(job.params().get("xts_test_plan")).isEqualTo("retry");
    }
    jobCreator.onMainJobsCreated(failedRetryRequest, failedJobs, ImmutableList.of());
    IncrementalSessionMetadata failedRetryMetadata =
        IncrementalSessionMetadataUtil.readFromStoreDirIfPresent(failedRetryStoreDir).orElseThrow();
    assertThat(failedRetryMetadata.getPendingTfJobNamesList())
        .containsExactly(XtsConstants.DYNAMIC_MCTS_JOB_NAME);

    // Narrowed retry ended normally (writes session_end.pb alongside baseline.pb written at job
    // creation); MCTS must remain pending for a later plain retry.
    Files.createFile(failedRetryStoreDir.resolve(XtsConstants.INCREMENTAL_SESSION_END_FILE_NAME));
    assertThat(
            IncrementalSessionMetadataUtil.resolvePendingTfJobNames(
                failedRetryMetadata, failedRetryStoreDir.getParent()))
        .containsExactly(XtsConstants.DYNAMIC_MCTS_JOB_NAME);

    SessionRequestInfo moduleRetryRequest =
        pendingMctsRetryRequest(xtsRootDir)
            .setCommandLineArgs("retry --retry 0 -m CtsMctsMod")
            .addModuleNames("CtsMctsMod")
            .build();
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(eq(moduleRetryRequest), any()))
        .thenReturn(ImmutableList.of("CtsMctsMod"));
    ImmutableList<JobInfo> moduleJobs =
        jobCreator.createXtsTradefedTestJob(
            moduleRetryRequest, ImmutableSet.of("CtsMctsMod"), /* skipDynamicMctsJob= */ false);
    assertThat(moduleJobs).hasSize(1);
    assertThat(moduleJobs.get(0).properties().get(XtsConstants.XTS_JOB_NAME))
        .isEqualTo(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    assertThat(moduleJobs.get(0).params().get("xts_test_plan")).isEqualTo("retry");

    // Finished first run (session_end.pb without baseline.pb) clears unused pending jobs.
    Path parentStoreDir =
        xtsRootDir
            .resolve("android-cts/results")
            .resolve(PENDING_PARENT_DIR)
            .resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME);
    Files.createFile(parentStoreDir.resolve(XtsConstants.INCREMENTAL_SESSION_END_FILE_NAME));
    assertThat(
            IncrementalSessionMetadataUtil.resolvePendingTfJobNames(
                parentMetadata, parentStoreDir.getParent()))
        .isEmpty();
  }

  private static IncrementalSessionMetadata.Builder pendingMctsMetadata(String commandLineArgs) {
    return IncrementalSessionMetadata.newBuilder()
        .setCommandLineArgs(commandLineArgs)
        .setTestPlan("cts")
        .addExpectedTfJobNames(XtsConstants.STATIC_XTS_JOB_NAME)
        .addExpectedTfJobNames(XtsConstants.DYNAMIC_MCTS_JOB_NAME)
        .addPendingTfJobNames(XtsConstants.STATIC_XTS_JOB_NAME)
        .addPendingTfJobNames(XtsConstants.DYNAMIC_MCTS_JOB_NAME)
        .setHasTfModule(true);
  }

  private SessionRequestInfo.Builder pendingMctsRetryRequest(Path xtsRootDir) throws Exception {
    return SessionRequestInfo.newBuilder()
        .setTestPlan("retry")
        .setCommandLineArgs("retry --retry 0")
        .setXtsType("cts")
        .setXtsRootDir(xtsRootDir.toString())
        .setRetrySessionResultDirName(PENDING_PARENT_DIR)
        .setIncrementalResultStoreDir(folder.newFolder().toPath().resolve("incremental").toString())
        .setIsXtsDynamicDownloadEnabled(true);
  }

  private Path setUpPendingMctsParent(
      IncrementalSessionMetadata parentMetadata, SubPlan retrySubPlan) throws Exception {
    Path xtsRootDir = folder.newFolder().toPath();
    Path parentStoreDir =
        Files.createDirectories(
            xtsRootDir
                .resolve("android-cts/results")
                .resolve(PENDING_PARENT_DIR)
                .resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME));
    Files.createFile(
        Files.createDirectories(parentStoreDir.resolve(XtsConstants.STATIC_XTS_JOB_NAME))
            .resolve(XtsConstants.INCREMENTAL_INVOCATION_FILE_NAME));
    IncrementalSessionMetadataUtil.writeIfAbsent(
        parentMetadata,
        parentStoreDir.resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME));

    ImmutableList<String> modules = ImmutableList.of("CtsStaticMod", "CtsMctsMod");
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(retrySubPlan);
    when(previousResultLoader.getPrevSessionIncrementalMetadata(any(Path.class), any(), any()))
        .thenReturn(Optional.of(parentMetadata));
    doCallRealMethod().when(localFileUtil).prepareDir(any(Path.class));
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(any(), any(), any()))
        .thenReturn(modules);
    when(sessionRequestHandlerUtil.getFilteredTradefedModules(any(), any())).thenReturn(modules);
    when(sessionRequestHandlerUtil.createJobGenDir(any())).thenReturn(Path.of("/tmp/gen"));
    Map<String, Map<?, ?>> driverParamsByTag = new HashMap<>();
    when(sessionRequestHandlerUtil.initializeJobConfig(any(), any(), any(), any()))
        .thenAnswer(invocation -> {
          String tag = "tag_" + driverParamsByTag.size();
          driverParamsByTag.put(tag, invocation.getArgument(1));
          return JobConfig.newBuilder().setName("job_" + tag).setExecMode(tag).build();
        });
    when(sessionRequestHandlerUtil.createXtsTradefedTestJob(any(), any()))
        .thenAnswer(invocation -> {
          TradefedJobInfo tfJobInfo = invocation.getArgument(1);
          JobInfo jobInfo = mock(JobInfo.class);
          Params params = new Params(new Timing());
          driverParamsByTag
              .get(tfJobInfo.jobConfig().getExecMode())
              .forEach((k, v) -> params.add((String) k, (String) v));
          when(jobInfo.params()).thenReturn(params);
          Properties props = new Properties(new Timing());
          tfJobInfo.extraJobProperties().forEach(props::add);
          when(jobInfo.properties()).thenReturn(props);
          return jobInfo;
        });
    return xtsRootDir;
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
