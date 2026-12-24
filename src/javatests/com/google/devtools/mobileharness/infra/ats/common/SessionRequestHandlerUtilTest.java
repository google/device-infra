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

import static com.google.common.truth.Truth.assertThat;
import static com.google.devtools.mobileharness.platform.android.xts.constant.NonTradefedReportGeneratorConstants.PARAM_XTS_SUITE_INFO;
import static com.google.devtools.mobileharness.shared.util.time.TimeUtils.toProtoDuration;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSetMultimap;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.proto.Job.AllocationExitStrategy;
import com.google.devtools.mobileharness.infra.ats.common.plan.TestPlanParser;
import com.google.devtools.mobileharness.infra.ats.common.plan.TestPlanParser.TestPlanFilter;
import com.google.devtools.mobileharness.infra.ats.common.proto.FilterValues;
import com.google.devtools.mobileharness.infra.ats.common.proto.SessionRequestInfo;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.ShardingMode;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CertificationSuiteInfoFactory;
import com.google.devtools.mobileharness.infra.client.longrunningservice.Annotations.SessionGenDir;
import com.google.devtools.mobileharness.infra.client.longrunningservice.Annotations.SessionTempDir;
import com.google.devtools.mobileharness.infra.client.longrunningservice.model.SessionInfo;
import com.google.devtools.mobileharness.platform.android.xts.common.util.MoblyTestLoader;
import com.google.devtools.mobileharness.platform.android.xts.config.ConfigurationUtil;
import com.google.devtools.mobileharness.platform.android.xts.config.ModuleConfigurationHelper;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.ConfigurationProto.Configuration;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.ConfigurationProto.ConfigurationDescriptor;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.ConfigurationProto.ConfigurationDescriptorMetadata;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.ConfigurationProto.ConfigurationMetadata;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.ConfigurationProto.Device;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.ConfigurationProto.Option;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.suite.TestSuiteHelper;
import com.google.devtools.mobileharness.platform.android.xts.suite.subplan.SubPlan;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.flags.core.SetFlags;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import com.google.wireless.qa.mobileharness.shared.api.spec.MoblyAospTestSpec;
import com.google.wireless.qa.mobileharness.shared.api.spec.MoblyTestSpec;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig.StringMap;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig.SubDeviceSpec;
import com.google.wireless.qa.mobileharness.shared.proto.query.DeviceQuery.DeviceInfo;
import com.google.wireless.qa.mobileharness.shared.proto.query.DeviceQuery.Dimension;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class SessionRequestHandlerUtilTest {

  private static final String XTS_ROOT_DIR_PATH = "/path/to/xts_root_dir";
  private static final String TRADEFED_TEST_DRIVER_NAME = "TradefedTest";

  @Rule public final MockitoRule mockito = MockitoJUnit.rule();
  @Rule public final TemporaryFolder folder = new TemporaryFolder();
  @Rule public final SetFlags flags = new SetFlags();

  @Bind @Mock private LocalFileUtil localFileUtil;
  @Bind @Mock private ModuleConfigurationHelper moduleConfigurationHelper;
  @Bind @Mock private ConfigurationUtil configurationUtil;
  @Bind @Mock private CertificationSuiteInfoFactory certificationSuiteInfoFactory;
  @Mock private TestSuiteHelper testSuiteHelper;
  @Bind @SessionGenDir private Path sessionGenDir;
  @Bind @SessionTempDir private Path sessionTempDir;
  @Bind @Mock private SessionInfo sessionInfo;
  @Bind @Mock private MoblyTestLoader moblyTestLoader;
  @Bind @Mock private TestPlanParser testPlanParser;
  @Bind @Mock private Sleeper sleeper;
  @Bind @Mock private AtsMasterUtil atsMasterUtil;
  @Bind @Mock private DeviceDetailsRetriever deviceDetailsRetriever;

  private SessionRequestHandlerUtil sessionRequestHandlerUtil;

  private final TestPlanFilter testPlanFilter =
      TestPlanFilter.create(
          ImmutableSet.of(),
          ImmutableSet.of(),
          ImmutableMultimap.of(),
          ImmutableMultimap.of(),
          ImmutableSet.of(
              "com.android.compatibility.common.tradefed.testtype.suite.CompatibilityTestSuite"));

  @Before
  public void setUp() throws Exception {
    flags.setAll(ImmutableMap.of("enable_ats_mode", "true", "use_tf_retry", "false"));

    sessionGenDir = folder.newFolder("session_gen_dir").toPath();
    sessionTempDir = folder.newFolder("session_temp_dir").toPath();

    sessionRequestHandlerUtil =
        Guice.createInjector(
                BoundFieldModule.of(this),
                new AbstractModule() {
                  @Override
                  protected void configure() {
                    bind(LocalDeviceUtil.class).to(LocalDeviceUtilImpl.class);
                  }
                })
            .getInstance(SessionRequestHandlerUtil.class);

    when(testPlanParser.parseFilters(any(), anyString(), anyString())).thenReturn(testPlanFilter);
    when(atsMasterUtil.queryAndroidDevicesFromMaster())
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("device_id_1")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("device_id_1"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("IDLE")
                    .build(),
                DeviceInfo.newBuilder()
                    .setId("device_id_2")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("device_id_2"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("IDLE")
                    .build()));
    when(deviceDetailsRetriever.getAllLocalAndroidDevicesWithNeededDetails(any()))
        .thenReturn(
            ImmutableMap.of(
                "device_id_1",
                DeviceDetails.builder().setId("device_id_1").setUuid("device_id_1").build(),
                "device_id_2",
                DeviceDetails.builder().setId("device_id_2").setUuid("device_id_2").build()));
  }

  private SessionRequestInfo.Builder defaultSessionRequestInfoBuilder() {
    return SessionRequestInfo.newBuilder()
        .setTestPlan("cts")
        .setCommandLineArgs("cts")
        .setXtsType("cts")
        .setXtsRootDir(XTS_ROOT_DIR_PATH);
  }

  private Configuration.Builder defaultConfigurationBuilder() {
    return Configuration.newBuilder()
        .addDevices(Device.newBuilder().setName("AndroidDevice"))
        .addDevices(Device.newBuilder().setName("AndroidDevice2"))
        .setTest(
            com.google.devtools.mobileharness.platform.android.xts.config.proto.ConfigurationProto
                .Test.newBuilder()
                .setClazz("Driver"));
  }

  /** Returns SubDeviceSpec of "AndroidDevice" type with given dimension name-value pair. */
  private SubDeviceSpec subDeviceSpecWithDimension(String dimensionName, String dimensionValue) {
    return SubDeviceSpec.newBuilder()
        .setType("AndroidDevice")
        .setDimensions(StringMap.newBuilder().putContent(dimensionName, dimensionValue))
        .build();
  }

  @Test
  public void createXtsNonTradefedJobs_enableTokenSharding_setsSimCardTypeDimension()
      throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .setEnableTokenSharding(true)
                    .addAllModuleNames(ImmutableList.of("module1", "module2"))));

    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());

    assertThat(jobInfos).hasSize(2);
    // Module 1 requires SIM card (through configuration metadata).
    assertThat(jobInfos.get(0).subDeviceSpecs().getAllSubDevices().get(0).dimensions().getAll())
        .containsEntry("sim_card_type", "SIM_CARD");
    assertThat(jobInfos.get(1).subDeviceSpecs().getAllSubDevices().get(0).dimensions().getAll())
        .doesNotContainKey("sim_card_type");
  }

  @Test
  public void createXtsTradefedTestJob_persistentCache_preservesCommaContainingEntries()
      throws Exception {
    flags.setAll(
        ImmutableMap.of(
            "enable_persistent_cache", "true", "transfer_resources_from_controller", "true"));
    String existingFileList =
        "ab://git_main/cf_x86_64_phone-userdebug/123/a.zip,b.zip|gs://bucket/c,d.zip";
    JobConfig jobConfig =
        JobConfig.newBuilder()
            .setName("xts-tradefed-job")
            .setExecMode("local")
            .setDevice(
                JobConfig.DeviceList.newBuilder()
                    .addSubDeviceSpec(SubDeviceSpec.newBuilder().setType("AndroidDevice")))
            .setDriver(JobConfig.Driver.newBuilder().setName(TRADEFED_TEST_DRIVER_NAME))
            .setGenFileDir(folder.newFolder("job_gen_dir").toString())
            .setParams(
                StringMap.newBuilder()
                    .putContent(JobInfo.PARAM_PERSISTENT_CACHE_FILE_LIST, existingFileList))
            .build();
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder().setAndroidXtsZip("/path/to/android-cts.zip"));

    JobInfo jobInfo =
        sessionRequestHandlerUtil.createXtsTradefedTestJob(
            sessionRequestInfo,
            SessionRequestHandlerUtil.TradefedJobInfo.of(jobConfig, ImmutableMap.of()));

    assertThat(jobInfo.params().get(JobInfo.PARAM_PERSISTENT_CACHE_FILE_LIST))
        .isEqualTo(existingFileList + "|/path/to/android-cts.zip");
    assertThat(
            jobInfo
                .params()
                .getList(
                    JobInfo.PARAM_PERSISTENT_CACHE_FILE_LIST,
                    JobInfo.PERSISTENT_CACHE_FILE_LIST_SEPARATOR,
                    ImmutableList.of()))
        .containsExactly(
            "ab://git_main/cf_x86_64_phone-userdebug/123/a.zip,b.zip",
            "gs://bucket/c,d.zip",
            "/path/to/android-cts.zip")
        .inOrder();
  }

  @Test
  public void initializeJobConfig_calculateTimeout() throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setJobTimeout(toProtoDuration(Duration.ofSeconds(3000L)))
                .setStartTimeout(toProtoDuration(Duration.ofSeconds(1000L))));
    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));
    JobConfig jobConfig =
        sessionRequestHandlerUtil.initializeJobConfig(
            sessionRequestInfo, ImmutableMap.of(), subDeviceSpecs, ImmutableMultimap.of());

    assertThat(jobConfig.getJobTimeoutSec()).isEqualTo(3000L);
    assertThat(jobConfig.getTestTimeoutSec()).isEqualTo(2940L);
    assertThat(jobConfig.getStartTimeoutSec()).isEqualTo(1000L);
  }

  @Test
  public void initializeJobConfig_pickOneDevice() throws Exception {
    ImmutableMap<String, String> driverParams =
        ImmutableMap.of(
            "xts_type", "cts", "xts_root_dir", XTS_ROOT_DIR_PATH, "xts_test_plan", "cts");
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(defaultSessionRequestInfoBuilder());
    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));
    JobConfig jobConfig =
        sessionRequestHandlerUtil.initializeJobConfig(
            sessionRequestInfo, driverParams, subDeviceSpecs, ImmutableMultimap.of());

    assertThat(jobConfig.getDevice().getSubDeviceSpecList())
        .containsExactly(subDeviceSpecWithDimension("id", "regex:(device_id_1|device_id_2)"));

    assertThat(jobConfig.getDriver().getName()).isEqualTo(TRADEFED_TEST_DRIVER_NAME);
    String driverParamsStr = jobConfig.getDriver().getParam();
    Map<String, String> driverParamsMap =
        new Gson().fromJson(driverParamsStr, new TypeToken<>() {});
    assertThat(driverParamsMap).containsExactlyEntriesIn(driverParams);
  }

  @Test
  public void initializeJobConfig_atsServerNoDeviceRequirement_throwsException() throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder().setIsAtsServerRequest(true));

    assertThrows(
        MobileHarnessException.class,
        () ->
            sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
                sessionRequestInfo,
                !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo)));
  }

  @Test
  public void initializeJobConfig_atsServerSpecifyOneDevice_createJobWithThatDevice()
      throws Exception {
    checkInitializeJobConfigWithOneDevice();
  }

  @Test
  public void initializeJobConfig_atsServerSpecifyNotAvailableDevice_createJobWithLeftDevice()
      throws Exception {
    when(atsMasterUtil.queryAndroidDevicesFromMaster())
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("device_id_1")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("device_id_1"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("IDLE")
                    .build()));
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setIsAtsServerRequest(true)
                .setAllowPartialDeviceMatch(true)
                .addAllDeviceSerials(ImmutableList.of("device_id_1", "device_id_2")));
    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));
    JobConfig jobConfig =
        sessionRequestHandlerUtil.initializeJobConfig(
            sessionRequestInfo, ImmutableMap.of(), subDeviceSpecs, ImmutableMultimap.of());
    assertThat(jobConfig.getDevice().getSubDeviceSpecList())
        .containsExactly(subDeviceSpecWithDimension("uuid", "device_id_1"));

    checkInitializeJobConfigWithOneDevice();
  }

  private void checkInitializeJobConfigWithOneDevice() throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setIsAtsServerRequest(true)
                .addAllDeviceSerials(ImmutableList.of("device_id_1")));
    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));
    JobConfig jobConfig =
        sessionRequestHandlerUtil.initializeJobConfig(
            sessionRequestInfo, ImmutableMap.of(), subDeviceSpecs, ImmutableMultimap.of());
    assertThat(jobConfig.getDevice().getSubDeviceSpecList())
        .containsExactly(subDeviceSpecWithDimension("uuid", "device_id_1"));
  }

  @Test
  public void
      getSessionSubDeviceSpecList_atsServerRequestWithDeviceSerials_retryAndSucceedsOnThirdAttempt()
          throws Exception {
    when(atsMasterUtil.queryAndroidDevicesFromMaster())
        .thenReturn(ImmutableList.of()) // First call, no devices
        .thenReturn(ImmutableList.of()) // Second call, no devices
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("device_id_1")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("device_id_1"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("IDLE")
                    .build())); // Third call, one device

    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setIsAtsServerRequest(true)
                .addAllDeviceSerials(ImmutableList.of("device_id_1")));

    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));

    assertThat(subDeviceSpecs).hasSize(1);
    assertThat(subDeviceSpecs.get(0).getDimensions().getContentMap())
        .containsEntry("uuid", "device_id_1");
    verify(sleeper, times(2)).sleep(Duration.ofSeconds(30));
  }

  @Test
  public void
      getSessionSubDeviceSpecList_atsServerRequestWithDeviceSerials_retryUntilRequestedIsFound()
          throws Exception {
    when(atsMasterUtil.queryAndroidDevicesFromMaster())
        .thenReturn(ImmutableList.of()) // First call, no devices
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("device_id_2")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("device_id_2"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("IDLE")
                    .build())) // Second call, one device that is not the one requested
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("device_id_1")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("device_id_1"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("IDLE")
                    .build(),
                DeviceInfo.newBuilder()
                    .setId("device_id_2")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("device_id_2"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("IDLE")
                    .build())); // Third call, All devices are found

    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setIsAtsServerRequest(true)
                .addAllDeviceSerials(ImmutableList.of("device_id_1")));

    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));

    assertThat(subDeviceSpecs).hasSize(1);
    assertThat(subDeviceSpecs.get(0).getDimensions().getContentMap())
        .containsEntry("uuid", "device_id_1");
    verify(sleeper, times(2)).sleep(Duration.ofSeconds(30));
  }

  @Test
  public void getSessionSubDeviceSpecList_atsServerRequestWithDeviceSerials_retryAndFail()
      throws Exception {
    when(atsMasterUtil.queryAndroidDevicesFromMaster()).thenReturn(ImmutableList.of());

    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setIsAtsServerRequest(true)
                .setAllowPartialDeviceMatch(true)
                .addAllDeviceSerials(ImmutableList.of("device_id_1")));

    MobileHarnessException exception =
        assertThrows(
            MobileHarnessException.class,
            () ->
                sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
                    sessionRequestInfo,
                    !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo)));

    assertThat(exception).hasMessageThat().contains("none of the selected devices are ready");
    verify(sleeper, times(39)).sleep(Duration.ofSeconds(30));
  }

  @Test
  public void
      getSessionSubDeviceSpecList_atsServerRequestWithPartialDeviceMatch_allowPartialDeviceMatch_filterNotAvailableDevices()
          throws Exception {
    when(atsMasterUtil.queryAndroidDevicesFromMaster())
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("device_id_1")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("device_id_1"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("IDLE")
                    .build()));

    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setIsAtsServerRequest(true)
                .setAllowPartialDeviceMatch(true)
                .addAllDeviceSerials(ImmutableList.of("device_id_1", "device_id_2")));

    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));

    assertThat(subDeviceSpecs).hasSize(1);
    assertThat(subDeviceSpecs.get(0).getDimensions().getContentMap())
        .containsEntry("uuid", "device_id_1");
  }

  @Test
  public void
      getSessionSubDeviceSpecList_atsServerRequestWithPartialDeviceMatch_notAllowPartialDeviceMatch_notFilterNotAvailableDevices()
          throws Exception {
    when(atsMasterUtil.queryAndroidDevicesFromMaster())
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("device_id_1")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("device_id_1"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("IDLE")
                    .build()));

    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setIsAtsServerRequest(true)
                .setAllowPartialDeviceMatch(false)
                .addAllDeviceSerials(ImmutableList.of("device_id_1", "device_id_2")));

    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));

    assertThat(subDeviceSpecs).hasSize(2);
    assertThat(subDeviceSpecs.get(0).getDimensions().getContentMap())
        .containsEntry("uuid", "device_id_1");
    assertThat(subDeviceSpecs.get(1).getDimensions().getContentMap())
        .containsEntry("uuid", "device_id_2");
  }

  @Test
  public void initializeJobConfig_pickOneRealDevice() throws Exception {
    ImmutableMap<String, String> driverParams =
        ImmutableMap.of(
            "xts_type", "cts", "xts_root_dir", XTS_ROOT_DIR_PATH, "xts_test_plan", "cts");
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setDeviceType(SessionRequestHandlerUtil.ANDROID_REAL_DEVICE_TYPE));
    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));
    JobConfig jobConfig =
        sessionRequestHandlerUtil.initializeJobConfig(
            sessionRequestInfo, driverParams, subDeviceSpecs, ImmutableMultimap.of());

    // subDeviceSpecWithDimension uses "AndroidDevice" type, and cannot be used here.
    assertThat(jobConfig.getDevice().getSubDeviceSpecList())
        .containsExactly(
            SubDeviceSpec.newBuilder()
                .setType("AndroidRealDevice")
                .setDimensions(
                    StringMap.newBuilder().putContent("id", "regex:(device_id_1|device_id_2)"))
                .build());

    assertThat(jobConfig.getDriver().getName()).isEqualTo(TRADEFED_TEST_DRIVER_NAME);
    String driverParamsStr = jobConfig.getDriver().getParam();
    Map<String, String> driverParamsMap =
        new Gson().fromJson(driverParamsStr, new TypeToken<>() {});
    assertThat(driverParamsMap).containsExactlyEntriesIn(driverParams);
  }

  @Test
  public void initializeJobConfig_excludeDevice() throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .addAllExcludeDeviceSerials(ImmutableList.of("device_id_1")));
    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));
    JobConfig jobConfig =
        sessionRequestHandlerUtil.initializeJobConfig(
            sessionRequestInfo, ImmutableMap.of(), subDeviceSpecs, ImmutableMultimap.of());

    assertThat(jobConfig.getDevice().getSubDeviceSpecList())
        .containsExactly(subDeviceSpecWithDimension("id", "regex:(device_id_2)"));
  }

  @Test
  public void initializeJobConfig_multiDevice_pick2Devices() throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder().setTestPlan("cts-multidevice"));
    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));
    JobConfig jobConfig =
        sessionRequestHandlerUtil.initializeJobConfig(
            sessionRequestInfo, ImmutableMap.of(), subDeviceSpecs, ImmutableMultimap.of());
    SubDeviceSpec subDeviceSpec =
        subDeviceSpecWithDimension("id", "regex:(device_id_1|device_id_2)");
    assertThat(jobConfig.getDevice().getSubDeviceSpecList())
        .containsExactly(subDeviceSpec, subDeviceSpec);
  }

  @Test
  public void initializeJobConfig_multiDevice_pick2Emulators() throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setTestPlan("cts-multidevice")
                .setDeviceType(SessionRequestHandlerUtil.ANDROID_LOCAL_EMULATOR_TYPE));
    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));
    JobConfig jobConfig =
        sessionRequestHandlerUtil.initializeJobConfig(
            sessionRequestInfo, ImmutableMap.of(), subDeviceSpecs, ImmutableMultimap.of());

    // subDeviceSpecWithDimension uses "AndroidDevice" type, and cannot be used here.
    SubDeviceSpec subDeviceSpec =
        SubDeviceSpec.newBuilder()
            .setType("AndroidLocalEmulator")
            .setDimensions(
                StringMap.newBuilder().putContent("id", "regex:(device_id_1|device_id_2)"))
            .build();
    assertThat(jobConfig.getDevice().getSubDeviceSpecList())
        .containsExactly(subDeviceSpec, subDeviceSpec);
  }

  @Test
  public void initializeJobConfig_multiDevice_noEnoughDevices() throws Exception {
    when(deviceDetailsRetriever.getAllLocalAndroidDevicesWithNeededDetails(any()))
        .thenReturn(
            ImmutableMap.of(
                "device_id_1",
                DeviceDetails.builder().setId("device_id_1").setUuid("device_id_1").build()));
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder().setTestPlan("cts-multi-device"));
    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));
    assertThrows(
        MobileHarnessException.class,
        () ->
            sessionRequestHandlerUtil.initializeJobConfig(
                sessionRequestInfo, ImmutableMap.of(), subDeviceSpecs, ImmutableMultimap.of()));
  }

  @Test
  public void initializeJobConfig_shardCount2_pick2Devices() throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setCommandLineArgs("cts --shard-count 2")
                .setShardCount(2));
    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));
    JobConfig jobConfig =
        sessionRequestHandlerUtil.initializeJobConfig(
            sessionRequestInfo, ImmutableMap.of(), subDeviceSpecs, ImmutableMultimap.of());

    SubDeviceSpec subDeviceSpec =
        subDeviceSpecWithDimension("id", "regex:(device_id_1|device_id_2)");
    assertThat(jobConfig.getDevice().getSubDeviceSpecList())
        .containsExactly(subDeviceSpec, subDeviceSpec);
  }

  @Test
  public void initializeJobConfig_shardCount3_only2OnlineDevices_pick2Devices() throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setCommandLineArgs("cts --shard-count 3")
                .setShardCount(3));
    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));
    JobConfig jobConfig =
        sessionRequestHandlerUtil.initializeJobConfig(
            sessionRequestInfo, ImmutableMap.of(), subDeviceSpecs, ImmutableMultimap.of());

    SubDeviceSpec subDeviceSpec =
        subDeviceSpecWithDimension("id", "regex:(device_id_1|device_id_2)");
    assertThat(jobConfig.getDevice().getSubDeviceSpecList())
        .containsExactly(subDeviceSpec, subDeviceSpec);
  }

  @Test
  public void initializeJobConfig_noOnlineDevices_noJobConfig() throws Exception {
    when(deviceDetailsRetriever.getAllLocalAndroidDevicesWithNeededDetails(any()))
        .thenReturn(ImmutableMap.of());
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(defaultSessionRequestInfoBuilder());
    assertThrows(
        MobileHarnessException.class,
        () ->
            sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
                sessionRequestInfo,
                !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo)));
  }

  @Test
  public void initializeJobConfig_withGivenSerial() throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .putAllEnvVars(ImmutableMap.of("env_key1", "env_value1"))
                .addAllDeviceSerials(ImmutableList.of("device_id_1"))
                .addAllModuleNames(ImmutableList.of("module1"))
                .setShardCount(2)
                .addAllExtraArgs(ImmutableList.of("--logcat-on-failure")));
    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));
    JobConfig jobConfig =
        sessionRequestHandlerUtil.initializeJobConfig(
            sessionRequestInfo, ImmutableMap.of(), subDeviceSpecs, ImmutableMultimap.of());

    assertThat(jobConfig.getDevice().getSubDeviceSpecList())
        .containsExactly(subDeviceSpecWithDimension("id", "device_id_1"));
  }

  @Test
  public void initializeJobConfig_someGivenSerialsNotExist_pickExistingDevicesOnly()
      throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .addAllDeviceSerials(
                    ImmutableList.of("device_id_1", "not_exist_device", "device_id_2")));
    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));
    JobConfig jobConfig =
        sessionRequestHandlerUtil.initializeJobConfig(
            sessionRequestInfo, ImmutableMap.of(), subDeviceSpecs, ImmutableMultimap.of());

    assertThat(jobConfig.getDevice().getSubDeviceSpecList())
        .containsExactly(
            subDeviceSpecWithDimension("id", "device_id_1"),
            subDeviceSpecWithDimension("id", "device_id_2"));
  }

  @Test
  public void getSessionSubDeviceSpecList_consoleRequest_forSingleDeviceJob_allocatesSingleDevice()
      throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .addAllDeviceSerials(ImmutableList.of("device_id_1", "device_id_2"))
                .setShardingMode(ShardingMode.MODULE));
    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo, /* forMultiDeviceJob= */ false);
    JobConfig jobConfig =
        sessionRequestHandlerUtil.initializeJobConfig(
            sessionRequestInfo, ImmutableMap.of(), subDeviceSpecs, ImmutableMultimap.of());

    assertThat(jobConfig.getDevice().getSubDeviceSpecList())
        .containsExactly(
            SubDeviceSpec.newBuilder()
                .setType("AndroidDevice")
                .setDimensions(
                    StringMap.newBuilder()
                        .putContent("id", "regex:(device_id_1|device_id_2)")
                        .putContent("offline_in_cache", "exclude"))
                .build());
  }

  @Test
  public void
      getSessionSubDeviceSpecList_atsServerRequest_forSingleDeviceJob_excludesOfflineInCache()
          throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setIsAtsServerRequest(true)
                .addAllDeviceSerials(ImmutableList.of("device_id_1", "device_id_2"))
                .setShardingMode(ShardingMode.MODULE));

    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo, /* forMultiDeviceJob= */ false);

    assertThat(subDeviceSpecs)
        .containsExactly(
            SubDeviceSpec.newBuilder()
                .setType("AndroidDevice")
                .setDimensions(
                    StringMap.newBuilder()
                        .putContent("uuid", "regex:(device_id_1|device_id_2)")
                        .putContent("offline_in_cache", "exclude"))
                .build());
  }

  @Test
  public void
      getSessionSubDeviceSpecList_consoleModuleSharding_forMultiDeviceJobWithoutShardCount_allocatesAllAvailableDevices()
          throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder().setShardingMode(ShardingMode.MODULE));

    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo, /* forMultiDeviceJob= */ true);

    SubDeviceSpec expectedSpec =
        subDeviceSpecWithDimension("id", "regex:(device_id_1|device_id_2)");
    assertThat(subDeviceSpecs).containsExactly(expectedSpec, expectedSpec);
  }

  @Test
  public void
      getSessionSubDeviceSpecList_consoleModuleSharding_forMultiDeviceJobWithShardCount1_respectsShardCount()
          throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setShardingMode(ShardingMode.MODULE)
                .setShardCount(1));

    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo, /* forMultiDeviceJob= */ true);

    assertThat(subDeviceSpecs)
        .containsExactly(subDeviceSpecWithDimension("id", "regex:(device_id_1|device_id_2)"));
  }

  @Test
  public void getSessionSubDeviceSpecList_allGivenSerialsNotExist_noJobConfig() throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .addAllDeviceSerials(ImmutableList.of("device_id_4", "device_id_5")));
    assertThrows(
        MobileHarnessException.class,
        () ->
            sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
                sessionRequestInfo,
                !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo)));
  }

  @Test
  public void getFilteredTradefedModules_testFilters() throws Exception {
    Configuration config1 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module1").setIsConfigV2(false))
            .build();
    Configuration config2 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module2").setIsConfigV2(false))
            .build();
    when(configurationUtil.getConfigsFromDirs(any()))
        .thenReturn(ImmutableMap.of("/path/to/config1", config1, "/path/to/config2", config2));
    when(localFileUtil.isDirExist(Path.of(XTS_ROOT_DIR_PATH))).thenReturn(true);

    assertThrows(
        MobileHarnessException.class,
        () ->
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder()
                        .addAllIncludeFilters(ImmutableList.of("module3 TestClass#TestCase"))),
                /* dynamicMctsModules= */ ImmutableSet.of()));
    assertThrows(
        MobileHarnessException.class,
        () ->
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder()
                        .addAllExcludeFilters(ImmutableList.of("module1", "module2"))),
                /* dynamicMctsModules= */ ImmutableSet.of()));
    assertThat(
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder()
                        .addAllIncludeFilters(ImmutableList.of("module1"))
                        .addAllExcludeFilters(ImmutableList.of("module2"))),
                /* dynamicMctsModules= */ ImmutableSet.of()))
        .containsExactly("module1");

    assertThat(
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder()
                        .addAllIncludeFilters(
                            ImmutableList.of("arm64-v8a module1 TestClass#TestCase"))),
                /* dynamicMctsModules= */ ImmutableSet.of()))
        .containsExactly("module1");

    assertThat(
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder()
                        .addAllExcludeFilters(ImmutableList.of("module1", "arm64-v8a module2"))),
                /* dynamicMctsModules= */ ImmutableSet.of()))
        .containsExactly("module2");

    assertThat(
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder()
                        .addAllIncludeFilters(
                            ImmutableList.of("arm64-v8a module1[instant] TestClass#TestCase"))),
                /* dynamicMctsModules= */ ImmutableSet.of()))
        .containsExactly("module1");

    assertThat(
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder()
                        .addAllModuleNames(ImmutableList.of("module1"))),
                /* dynamicMctsModules= */ ImmutableSet.of()))
        .hasSize(1);

    assertThat(
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder()
                        .addAllModuleNames(ImmutableList.of("module1", "module2", "module3"))),
                /* dynamicMctsModules= */ ImmutableSet.of()))
        .hasSize(2);

    assertThrows(
        MobileHarnessException.class,
        () ->
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder()
                        .addAllModuleNames(ImmutableList.of("module3"))),
                /* dynamicMctsModules= */ ImmutableSet.of()));
  }

  @Test
  public void getFilteredTradefedModules_testFilters_tfRetryWithModules() throws Exception {
    flags.setAll(ImmutableMap.of("enable_ats_mode", "true", "use_tf_retry", "true"));
    Configuration config1 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module1").setIsConfigV2(false))
            .build();
    Configuration config2 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module2").setIsConfigV2(false))
            .build();
    when(configurationUtil.getConfigsFromDirs(any()))
        .thenReturn(ImmutableMap.of("/path/to/config1", config1, "/path/to/config2", config2));
    when(localFileUtil.isDirExist(Path.of(XTS_ROOT_DIR_PATH))).thenReturn(true);

    assertThat(
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder()
                        .setTestPlan("retry")
                        .setRetrySessionIndex(0)
                        .addAllModuleNames(ImmutableList.of("module1"))),
                /* dynamicMctsModules= */ ImmutableSet.of()))
        .hasSize(1);
    assertThat(
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder()
                        .setTestPlan("retry")
                        .setRetrySessionIndex(0)
                        .addAllModuleNames(ImmutableList.of("module2[instant]"))),
                /* dynamicMctsModules= */ ImmutableSet.of()))
        .hasSize(1);
    assertThrows(
        MobileHarnessException.class,
        () ->
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder()
                        .setTestPlan("retry")
                        .setRetrySessionIndex(0)
                        .addAllModuleNames(ImmutableList.of("module3"))),
                /* dynamicMctsModules= */ ImmutableSet.of()));
  }

  @Test
  public void getFilteredTradefedModules_testPlanFilters() throws Exception {
    Configuration config1 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module1").setIsConfigV2(false))
            .build();
    Configuration config2 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module2").setIsConfigV2(false))
            .build();
    when(configurationUtil.getConfigsFromDirs(any()))
        .thenReturn(ImmutableMap.of("/path/to/config1", config1, "/path/to/config2", config2));
    when(localFileUtil.isDirExist(Path.of(XTS_ROOT_DIR_PATH))).thenReturn(true);

    when(testPlanParser.parseFilters(any(), anyString(), eq("plan_with_include")))
        .thenReturn(
            TestPlanFilter.create(
                ImmutableSet.of("module1"),
                ImmutableSet.of(),
                ImmutableMultimap.of(),
                ImmutableMultimap.of(),
                ImmutableSet.of()));
    when(testPlanParser.parseFilters(any(), anyString(), eq("plan_with_exclude")))
        .thenReturn(
            TestPlanFilter.create(
                ImmutableSet.of(),
                ImmutableSet.of("module1"),
                ImmutableMultimap.of(),
                ImmutableMultimap.of(),
                ImmutableSet.of()));
    when(testPlanParser.parseFilters(any(), anyString(), eq("plan_with_non_matched_include")))
        .thenReturn(
            TestPlanFilter.create(
                ImmutableSet.of("module3"),
                ImmutableSet.of(),
                ImmutableMultimap.of(),
                ImmutableMultimap.of(),
                ImmutableSet.of()));

    assertThat(
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder().setTestPlan("plan_with_include")),
                /* dynamicMctsModules= */ ImmutableSet.of()))
        .containsExactly("module1");

    assertThat(
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder().setTestPlan("plan_with_exclude")),
                /* dynamicMctsModules= */ ImmutableSet.of()))
        .containsExactly("module2");

    assertThrows(
        MobileHarnessException.class,
        () ->
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder()
                        .setTestPlan("plan_with_non_matched_include")),
                /* dynamicMctsModules= */ ImmutableSet.of()));
  }

  @Test
  public void getFilteredTradefedModules_subPlanStrictInclude_replacesPlanAndCliIncludeFilters()
      throws Exception {
    Configuration config1 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module1").setIsConfigV2(false))
            .build();
    Configuration config2 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module2").setIsConfigV2(false))
            .build();
    Configuration config3 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module3").setIsConfigV2(false))
            .build();
    when(configurationUtil.getConfigsFromDirs(any()))
        .thenReturn(
            ImmutableMap.of(
                "/path/to/config1", config1,
                "/path/to/config2", config2,
                "/path/to/config3", config3));
    when(localFileUtil.isDirExist(Path.of(XTS_ROOT_DIR_PATH))).thenReturn(true);
    when(testPlanParser.parseFilters(any(), anyString(), eq("plan_with_include_and_exclude")))
        .thenReturn(
            TestPlanFilter.create(
                ImmutableSet.of("module1"),
                ImmutableSet.of("module3"),
                ImmutableMultimap.of(),
                ImmutableMultimap.of(),
                ImmutableSet.of()));

    SubPlan subPlan = new SubPlan();
    subPlan.addStrictIncludeFilter("arm64-v8a module2 TestClass#test1");
    subPlan.addIncludeFilter("module3");

    assertThat(
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder()
                        .setTestPlan("plan_with_include_and_exclude")
                        .addIncludeFilters("module1")),
                /* dynamicMctsModules= */ ImmutableSet.of(),
                subPlan))
        .containsExactly("module2");
  }

  @Test
  public void getFilteredTradefedModules_testPlanMetadataFilters() throws Exception {
    Configuration config1 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module1").setIsConfigV2(false))
            .setConfigDescriptor(
                ConfigurationDescriptor.newBuilder()
                    .putMetadata(
                        "component",
                        ConfigurationDescriptorMetadata.newBuilder()
                            .setKey("component")
                            .addValue("gts-root")
                            .build()))
            .build();
    Configuration config2 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module2").setIsConfigV2(false))
            .build();
    when(configurationUtil.getConfigsFromDirs(any()))
        .thenReturn(ImmutableMap.of("/path/to/config1", config1, "/path/to/config2", config2));
    when(localFileUtil.isDirExist(Path.of(XTS_ROOT_DIR_PATH))).thenReturn(true);

    when(testPlanParser.parseFilters(any(), anyString(), eq("plan_with_metadata_exclude")))
        .thenReturn(
            TestPlanFilter.create(
                ImmutableSet.of(),
                ImmutableSet.of(),
                ImmutableMultimap.of(),
                ImmutableMultimap.of("component", "gts-root"),
                ImmutableSet.of()));
    when(testPlanParser.parseFilters(any(), anyString(), eq("plan_with_metadata_include")))
        .thenReturn(
            TestPlanFilter.create(
                ImmutableSet.of(),
                ImmutableSet.of(),
                ImmutableMultimap.of("component", "gts-root"),
                ImmutableMultimap.of(),
                ImmutableSet.of()));

    assertThat(
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder().setTestPlan("plan_with_metadata_exclude")),
                /* dynamicMctsModules= */ ImmutableSet.of()))
        .containsExactly("module2");

    assertThat(
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder().setTestPlan("plan_with_metadata_include")),
                /* dynamicMctsModules= */ ImmutableSet.of()))
        .containsExactly("module1");
  }

  @Test
  public void getFilteredTradefedModules_sessionRequestMetadataFilters() throws Exception {
    Configuration config1 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module1").setIsConfigV2(false))
            .setConfigDescriptor(
                ConfigurationDescriptor.newBuilder()
                    .putMetadata(
                        "component",
                        ConfigurationDescriptorMetadata.newBuilder()
                            .setKey("component")
                            .addValue("gts-root")
                            .build()))
            .build();
    Configuration config2 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module2").setIsConfigV2(false))
            .build();
    when(configurationUtil.getConfigsFromDirs(any()))
        .thenReturn(ImmutableMap.of("/path/to/config1", config1, "/path/to/config2", config2));
    when(localFileUtil.isDirExist(Path.of(XTS_ROOT_DIR_PATH))).thenReturn(true);

    assertThat(
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder()
                        .putModuleMetadataExcludeFilters(
                            "component", FilterValues.newBuilder().addValues("gts-root").build())),
                /* dynamicMctsModules= */ ImmutableSet.of()))
        .containsExactly("module2");

    assertThat(
            sessionRequestHandlerUtil.getFilteredTradefedModules(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder()
                        .putModuleMetadataIncludeFilters(
                            "component", FilterValues.newBuilder().addValues("gts-root").build())),
                /* dynamicMctsModules= */ ImmutableSet.of()))
        .containsExactly("module1");
  }

  /** Common setUp for createXtsNonTradefedJobs... tests */
  private void setUpForCreateXtsNonTradefedJobs() throws Exception {
    Configuration config1 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module1").setIsConfigV2(true))
            .setConfigDescriptor(
                ConfigurationDescriptor.newBuilder()
                    .putMetadata(
                        "token",
                        ConfigurationDescriptorMetadata.newBuilder()
                            .setKey("token")
                            .addValue("SIM_CARD")
                            .build()))
            .build();
    Configuration config2 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module2").setIsConfigV2(true))
            .build();
    when(configurationUtil.getConfigsV2FromDirs(any()))
        .thenReturn(ImmutableMap.of("/path/to/config1", config1, "/path/to/config2", config2));

    sessionRequestHandlerUtil = Mockito.spy(sessionRequestHandlerUtil);
    doReturn(testSuiteHelper)
        .when(sessionRequestHandlerUtil)
        .getTestSuiteHelper(any(), any(), any());
    when(testSuiteHelper.loadTests(any()))
        .thenReturn(ImmutableMap.of("arm64-v8a module1", config1, "arm64-v8a module2", config2));

    when(localFileUtil.isDirExist(Path.of(XTS_ROOT_DIR_PATH))).thenReturn(true);
    when(localFileUtil.isFileExist(any(Path.class))).thenReturn(true);
    when(localFileUtil.readFile(any(Path.class))).thenReturn("");
  }

  @Test
  public void createXtsNonTradefedJobs() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(defaultSessionRequestInfoBuilder()));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());

    assertThat(jobInfos).hasSize(2);
    verify(moduleConfigurationHelper, times(2)).updateJobInfo(any(), any(), any(), any());
    assertThat(jobInfos.get(0).setting().getAllocationExitStrategy())
        .isEqualTo(AllocationExitStrategy.FAIL_FAST_NO_MATCH);
    assertThat(jobInfos.get(1).setting().getAllocationExitStrategy())
        .isEqualTo(AllocationExitStrategy.FAIL_FAST_NO_MATCH);
  }

  @Test
  public void canCreateNonTradefedJobs_noMatchedNonTradefedModules() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    assertThat(
            sessionRequestHandlerUtil.canCreateNonTradefedJobs(
                sessionRequestHandlerUtil.addXtsModuleInfo(
                    SessionRequestInfoUtil.buildAndValidate(
                        defaultSessionRequestInfoBuilder()
                            .addAllModuleNames(ImmutableList.of("TfModule1"))))))
        .isFalse();
  }

  @Test
  public void canCreateNonTradefedJobs_noopTestPlan_returnsFalse() {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder().setTestPlan(XtsConstants.NOOP_TEST_PLAN));

    assertThat(sessionRequestHandlerUtil.canCreateNonTradefedJobs(sessionRequestInfo)).isFalse();
  }

  @Test
  public void shouldEnableModuleSharding_noopTestPlan_returnsFalse() {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setTestPlan(XtsConstants.NOOP_TEST_PLAN)
                .setShardingMode(ShardingMode.MODULE));

    assertThat(SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo)).isFalse();
  }

  @Test
  public void createXtsNonTradefedJobs_partialMatchedNonTradefedModules() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllModuleNames(ImmutableList.of("TfModule1", "module2"))));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());

    assertThat(jobInfos).hasSize(1);
  }

  @Test
  public void createXtsNonTradefedJobs_withDeviceSerials() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    when(deviceDetailsRetriever.getAllLocalAndroidDevicesWithNeededDetails(any()))
        .thenReturn(
            ImmutableMap.of(
                "device_id_1",
                DeviceDetails.builder().setId("device_id_1").setUuid("device_id_1").build(),
                "device_id_2",
                DeviceDetails.builder().setId("device_id_2").setUuid("device_id_2").build(),
                "device_id_3",
                DeviceDetails.builder().setId("device_id_3").setUuid("device_id_3").build(),
                "device_id_4",
                DeviceDetails.builder().setId("device_id_4").setUuid("device_id_4").build()));
    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllDeviceSerials(ImmutableList.of("device_id_2", "device_id_3"))));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());

    assertThat(jobInfos).hasSize(2);
    assertThat(getJobInfoDeviceDimensionValue(jobInfos.get(0), "id"))
        .hasValue("regex:(device_id_2|device_id_3)");
    assertThat(getJobInfoDeviceDimensionValue(jobInfos.get(1), "id"))
        .hasValue("regex:(device_id_2|device_id_3)");

    sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllExcludeDeviceSerials(ImmutableList.of("device_id_2"))));
    jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());

    assertThat(jobInfos).hasSize(2);
    assertThat(getJobInfoDeviceDimensionValue(jobInfos.get(0), "id"))
        .hasValue("regex:(device_id_1|device_id_3|device_id_4)");
  }

  private static Optional<String> getJobInfoDeviceDimensionValue(
      JobInfo jobInfo, String dimensionName) {
    return jobInfo
        .subDeviceSpecs()
        .getSubDevice(0)
        .deviceRequirement()
        .dimensions()
        .get(dimensionName);
  }

  /** Special setUp for some createXtsNonTradefedJobs... tests */
  private Configuration[] setUpForCreateXtsNonTradefedJobsCreate3Config() throws Exception {
    Configuration config1 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module1").setIsConfigV2(true))
            .build();
    Configuration config2 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module2").setIsConfigV2(true))
            .build();
    Configuration config3 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module3").setIsConfigV2(true))
            .build();
    when(configurationUtil.getConfigsV2FromDirs(any()))
        .thenReturn(
            ImmutableMap.of(
                "/path/to/config1",
                config1,
                "/path/to/config2",
                config2,
                "/path/to/config3",
                config3));

    when(testSuiteHelper.loadTests(any()))
        .thenReturn(
            ImmutableMap.of(
                "arm64-v8a module1",
                config1,
                "arm64-v8a module2",
                config2,
                "arm64-v8a module3",
                config3));

    return new Configuration[] {config1, config2, config3};
  }

  @Test
  public void createXtsNonTradefedJobs_testFilters() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    Configuration[] config = setUpForCreateXtsNonTradefedJobsCreate3Config();
    when(testSuiteHelper.loadTests(any()))
        .thenReturn(
            ImmutableMap.of("module1", config[0], "module2", config[1], "module3", config[2]));
    // Include the whole module
    when(moblyTestLoader.getTestNamesInModule(Path.of("/path/to/config1"), config[0]))
        .thenReturn(ImmutableSetMultimap.of());
    // Include 1 test class (with 1 cases) and 2 test cases, run 3 test cases
    when(moblyTestLoader.getTestNamesInModule(Path.of("/path/to/config2"), config[1]))
        .thenReturn(
            ImmutableSetMultimap.of(
                "test_class1",
                "test_class1.test1",
                "test_class2",
                "test_class2.test2",
                "test_class2",
                "test_class2.test3"));
    // Exclude 1 test class (with 1 cases) and 1 test cases, run 1 test cases
    when(moblyTestLoader.getTestNamesInModule(Path.of("/path/to/config3"), config[2]))
        .thenReturn(
            ImmutableSetMultimap.of(
                "test_class1",
                "test_class1.test1",
                "test_class2",
                "test_class2.test2",
                "test_class2",
                "test_class2.test3"));
    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllIncludeFilters(
                        ImmutableList.of(
                            "module1",
                            "module2 test_class1",
                            "module2 test_class2#test2",
                            "module2 test_class2#test3",
                            "module3"))
                    .addAllExcludeFilters(
                        ImmutableList.of("module3 test_class1", "module3 test_class2#test2"))));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());

    assertThat(jobInfos).hasSize(3);
    assertThat(jobInfos.get(0).params().get(MoblyTestSpec.TEST_SELECTOR_KEY)).isNull();
    assertThat(jobInfos.get(1).params().get(MoblyTestSpec.TEST_SELECTOR_KEY).split(" "))
        .asList()
        .containsExactly("test_class1.test1", "test_class2.test2", "test_class2.test3");
    assertThat(jobInfos.get(2).params().get(MoblyTestSpec.TEST_SELECTOR_KEY))
        .isEqualTo("test_class2.test3");
  }

  @Test
  public void createXtsNonTradefedJobs_configMissingDriverName_throwsException() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    Configuration config1 =
        Configuration.newBuilder()
            .addDevices(Device.newBuilder().setName("AndroidDevice"))
            .setTest(
                com.google.devtools.mobileharness.platform.android.xts.config.proto
                    .ConfigurationProto.Test.getDefaultInstance())
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module1").setIsConfigV2(true))
            .build();
    when(configurationUtil.getConfigsV2FromDirs(any()))
        .thenReturn(ImmutableMap.of("/path/to/config1", config1));
    when(testSuiteHelper.loadTests(any())).thenReturn(ImmutableMap.of("module1", config1));
    when(moblyTestLoader.getTestNamesInModule(any(), any()))
        .thenReturn(ImmutableSetMultimap.of("test_class1", "test_class1.test1"));

    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(defaultSessionRequestInfoBuilder()));

    assertThat(
            assertThrows(
                    MobileHarnessException.class,
                    () ->
                        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
                            sessionRequestInfo, null, ImmutableMap.of()))
                .getErrorId())
        .isEqualTo(InfraErrorId.XTS_MODULE_CONFIG_MISSING_DRIVER_NAME);
  }

  @Test
  public void createXtsNonTradefedJobs_testFilters_override() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    Configuration config1 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module1").setIsConfigV2(true))
            .build();
    when(configurationUtil.getConfigsV2FromDirs(any()))
        .thenReturn(ImmutableMap.of("/path/to/config1", config1));
    when(testSuiteHelper.loadTests(any())).thenReturn(ImmutableMap.of("module1", config1));
    when(moblyTestLoader.getTestNamesInModule(any(), any()))
        .thenReturn(
            ImmutableSetMultimap.of(
                "test_class1",
                "test_class1.test1",
                "test_class2",
                "test_class2.test2",
                "test_class2",
                "test_class2.test3"));

    // When include filters for test cases are specified, test class filters are ignored.
    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllIncludeFilters(
                        ImmutableList.of(
                            "module1 test_class1#test1",
                            "module1 test_class2",
                            "module1 test_class2#test3"))));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());
    assertThat(jobInfos).hasSize(1);
    assertThat(jobInfos.get(0).params().get(MoblyTestSpec.TEST_SELECTOR_KEY).split(" "))
        .asList()
        .containsExactly("test_class1.test1", "test_class2.test3");

    // When exclude filters for test classes are specified, test case filters are ignored
    sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllExcludeFilters(
                        ImmutableList.of(
                            "module1 test_class1#test1",
                            "module1 test_class2",
                            "module1 test_class2#test3"))));
    jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());
    assertThat(jobInfos).isEmpty();

    // Exclude filters have higher priority than include filters
    sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllIncludeFilters(
                        ImmutableList.of("module1 test_class1#test1", "module1 test_class2#test2"))
                    .addAllExcludeFilters(
                        ImmutableList.of("module1 test_class1#test1", "module1 test_class2"))));
    jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());
    assertThat(jobInfos).isEmpty();
  }

  @Test
  public void createXtsNonTradefedJobs_withGivenTest() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    Configuration config1 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module1").setIsConfigV2(true))
            .build();
    when(configurationUtil.getConfigsV2FromDirs(any()))
        .thenReturn(ImmutableMap.of("/path/to/config1", config1));
    when(testSuiteHelper.loadTests(any())).thenReturn(ImmutableMap.of("module1", config1));
    when(moblyTestLoader.getTestNamesInModule(any(), any()))
        .thenReturn(ImmutableSetMultimap.of("test_class1", "test_class1.test1"));

    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllModuleNames(ImmutableList.of("module1"))
                    .setTestName("test_class1#test1")));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());
    assertThat(jobInfos).hasSize(1);
    assertThat(jobInfos.get(0).params().get(MoblyTestSpec.TEST_SELECTOR_KEY))
        .isEqualTo("test_class1.test1");

    // Test invalid class name
    sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllModuleNames(ImmutableList.of("module1"))
                    .setTestName("test_class2")));
    jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());
    assertThat(jobInfos).isEmpty();
  }

  @Test
  public void createXtsNonTradefedJobs_retry_nonTfFailedTests() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    Configuration[] unused = setUpForCreateXtsNonTradefedJobsCreate3Config();

    SubPlan subPlan = new SubPlan();
    subPlan.setPreviousSessionXtsTestPlan("cts");
    subPlan.addNonTfIncludeFilter("arm64-v8a module1 FooTest#test1");
    subPlan.addNonTfIncludeFilter("arm64-v8a module1 FooTest#test2");
    subPlan.addNonTfIncludeFilter("arm64-v8a module2"); // retry entire module
    doCallRealMethod()
        .when(certificationSuiteInfoFactory)
        .generateSuiteInfoMap(any(), any(), any());
    doCallRealMethod().when(certificationSuiteInfoFactory).getSuiteVariant(any(), any());
    when(moblyTestLoader.getTestNamesInModule(any(), any()))
        .thenReturn(
            ImmutableSetMultimap.of("FooTest", "FooTest.test1", "FooTest", "FooTest.test2"));

    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .setTestPlan("retry")
                    .setCommandLineArgs("retry")
                    .setRetrySessionId("previous_session_id")
                    .setRetryResultDir("/retry/result/dir")));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, subPlan, ImmutableMap.of());
    assertThat(jobInfos).hasSize(2);
    assertThat(jobInfos.get(0).params().get(MoblyTestSpec.TEST_SELECTOR_KEY).split(" "))
        .asList()
        .containsExactly("FooTest.test1", "FooTest.test2");
    assertThat(jobInfos.get(0).params().get(PARAM_XTS_SUITE_INFO)).contains("suite_plan=cts");
    assertThat(jobInfos.get(1).params().get(MoblyTestSpec.TEST_SELECTOR_KEY)).isNull();
    assertThat(jobInfos.get(1).params().get(PARAM_XTS_SUITE_INFO)).contains("suite_plan=cts");

    // Same result as above
    sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .setTestPlan("retry")
                    .setCommandLineArgs("retry")
                    .setRetrySessionIndex(0)));
    jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, subPlan, ImmutableMap.of());
    assertThat(jobInfos).hasSize(2);
    assertThat(jobInfos.get(0).params().get(MoblyTestSpec.TEST_SELECTOR_KEY).split(" "))
        .asList()
        .containsExactly("FooTest.test1", "FooTest.test2");
    assertThat(jobInfos.get(0).params().get(PARAM_XTS_SUITE_INFO)).contains("suite_plan=cts");
    assertThat(jobInfos.get(1).params().get(MoblyTestSpec.TEST_SELECTOR_KEY)).isNull();
    assertThat(jobInfos.get(1).params().get(PARAM_XTS_SUITE_INFO)).contains("suite_plan=cts");
  }

  @Test
  public void createXtsNonTradefedJobs_subPlanCmd() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    Configuration config1 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder()
                    .setXtsModule("HelloWorldTest")
                    .setIsConfigV2(true))
            .build();
    when(configurationUtil.getConfigsV2FromDirs(any()))
        .thenReturn(ImmutableMap.of("/path/to/config1", config1));
    when(testSuiteHelper.loadTests(any()))
        .thenReturn(
            ImmutableMap.of(
                "arm64-v8a HelloWorldTest", config1, "arm64-v8a HelloWorldTest[instant]", config1));

    SubPlan subPlan = new SubPlan();
    subPlan.addNonTfIncludeFilter("arm64-v8a HelloWorldTest");
    subPlan.addNonTfIncludeFilter("arm64-v8a HelloWorldTest[instant]");
    subPlan.addNonTfIncludeFilter("armeabi-v7a HelloWorldTest");

    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .setCommandLineArgs("cts --subplan subplan1")
                    .setSubPlanName("subplan1")));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, subPlan, ImmutableMap.of());

    assertThat(jobInfos).hasSize(2);
    assertThat(jobInfos.get(0).locator().getName()).endsWith("HelloWorldTest");
    assertThat(jobInfos.get(1).locator().getName()).endsWith("HelloWorldTest[instant]");
  }

  @Test
  public void createXtsNonTradefedJobs_subPlanCmdWithExcludeFilter() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    Configuration config1 =
        defaultConfigurationBuilder()
            .setMetadata(
                ConfigurationMetadata.newBuilder()
                    .setXtsModule("HelloWorldTest")
                    .setIsConfigV2(true))
            .build();
    when(configurationUtil.getConfigsV2FromDirs(any()))
        .thenReturn(ImmutableMap.of("/path/to/config1", config1));
    when(testSuiteHelper.loadTests(any()))
        .thenReturn(
            ImmutableMap.of(
                "arm64-v8a HelloWorldTest", config1, "arm64-v8a HelloWorldTest[instant]", config1));

    SubPlan subPlan = new SubPlan();
    subPlan.addNonTfIncludeFilter("arm64-v8a HelloWorldTest");
    subPlan.addNonTfIncludeFilter("arm64-v8a HelloWorldTest[instant]");
    subPlan.addNonTfIncludeFilter("armeabi-v7a HelloWorldTest");
    subPlan.addNonTfExcludeFilter("arm64-v8a HelloWorldTest");

    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .setCommandLineArgs("cts --subplan subplan3")
                    .setSubPlanName("subplan3")));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, subPlan, ImmutableMap.of());

    assertThat(jobInfos).hasSize(1);

    // The exclude filter in subplan excluded "arm64-v8a HelloWorldTest".
    assertThat(jobInfos.get(0).locator().getName()).endsWith("HelloWorldTest[instant]");
  }

  @Test
  public void createXtsNonTradefedJobs_subPlanFilterMergeWithCommandFilter() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    Configuration[] config = setUpForCreateXtsNonTradefedJobsCreate3Config();
    when(testSuiteHelper.loadTests(any()))
        .thenReturn(
            ImmutableMap.of("module1", config[0], "module2", config[1], "module3", config[2]));
    when(moblyTestLoader.getTestNamesInModule(Path.of("/path/to/config1"), config[0]))
        .thenReturn(
            ImmutableSetMultimap.of(
                "test_class1",
                "test_class1.test1",
                "test_class2",
                "test_class2.test2",
                "test_class3",
                "test_class3.test3"));

    SubPlan subPlan = new SubPlan();
    subPlan.addNonTfExcludeFilter("module1 test_class1#test1");
    subPlan.addNonTfIncludeFilter("module1");

    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllExcludeFilters(ImmutableList.of("module1 test_class2#test2"))
                    .setSubPlanName("subplan3")));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, subPlan, ImmutableMap.of());

    assertThat(jobInfos).hasSize(1);
    assertThat(jobInfos.get(0).params().get(MoblyTestSpec.TEST_SELECTOR_KEY))
        .isEqualTo("test_class3.test3");
  }

  @Test
  public void createXtsNonTradefedJobs_withModuleArgs() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    String file1 = folder.newFile().getAbsolutePath();
    String file2 = folder.newFile().getAbsolutePath();
    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllModuleArgs(
                        ImmutableList.of(
                            "module1:option:value",
                            "module1:config:file:=" + file1,
                            "arm64-v8a module1:config:file:=" + file2))));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());

    assertThat(jobInfos).hasSize(2);
    assertThat(jobInfos.get(0).params().get("option")).isEqualTo("value");
    assertThat(jobInfos.get(1).params().get("option")).isNull();
    assertThat(jobInfos.get(0).inputFiles().get("config")).containsExactly(file1, file2);
    assertThat(jobInfos.get(1).inputFiles().get("config")).isEmpty();
    assertThat(jobInfos.get(0).params().get(MoblyTestSpec.CLI_ARG_OVERRIDE_KEY_PREFIX + "option"))
        .isEqualTo("value");
    assertThat(jobInfos.get(1).params().get(MoblyTestSpec.CLI_ARG_OVERRIDE_KEY_PREFIX + "option"))
        .isNull();
  }

  @Test
  public void createXtsNonTradefedJobs_withTestPathOption_ignoreExcludeFilters() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    Configuration config1 =
        defaultConfigurationBuilder()
            .addOptions(Option.newBuilder().setName("test_path").setValue("path/to/test"))
            .setMetadata(
                ConfigurationMetadata.newBuilder().setXtsModule("module1").setIsConfigV2(true))
            .build();
    when(configurationUtil.getConfigsV2FromDirs(any()))
        .thenReturn(ImmutableMap.of("/path/to/config1", config1));
    when(testSuiteHelper.loadTests(any())).thenReturn(ImmutableMap.of("module1", config1));

    // With include filters for one test class and one test case.
    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllIncludeFilters(
                        ImmutableList.of("module1 test_class1", "module1 test_class2#test2"))));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());

    assertThat(jobInfos).hasSize(1);
    assertThat(jobInfos.get(0).params().get(MoblyTestSpec.TEST_SELECTOR_KEY).split(" "))
        .asList()
        .containsExactly("test_class1", "test_class2.test2");

    // With exclude filters, they should be ignored, result should be same.
    sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllIncludeFilters(
                        ImmutableList.of("module1 test_class1", "module1 test_class2#test2"))
                    .addAllExcludeFilters(ImmutableList.of("module1 test_class1"))));
    jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());

    assertThat(jobInfos).hasSize(1);
    assertThat(jobInfos.get(0).params().get(MoblyTestSpec.TEST_SELECTOR_KEY).split(" "))
        .asList()
        .containsExactly("test_class1", "test_class2.test2");

    // Without include filters, MoblyTestSpec.TEST_SELECTOR_KEY should not be set.
    sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllExcludeFilters(ImmutableList.of("module1 test_class1"))));
    jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());
    assertThat(jobInfos).hasSize(1);
    assertThat(jobInfos.get(0).params().get(MoblyTestSpec.TEST_SELECTOR_KEY)).isNull();
  }

  @Test
  public void createXtsNonTradefedJobs_noAvailableDevices() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(defaultSessionRequestInfoBuilder()));
    when(deviceDetailsRetriever.getAllLocalAndroidDevicesWithNeededDetails(any()))
        .thenReturn(ImmutableMap.of());

    assertThrows(
        MobileHarnessException.class,
        () ->
            sessionRequestHandlerUtil.createXtsNonTradefedJobs(
                sessionRequestInfo, null, ImmutableMap.of()));
  }

  @Test
  public void createXtsNonTradefedJobs_retry_loadTestPlanFilters() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    Configuration[] unused = setUpForCreateXtsNonTradefedJobsCreate3Config();

    SubPlan subPlan = new SubPlan();
    subPlan.setPreviousSessionXtsTestPlan("cts");
    subPlan.addNonTfIncludeFilter("arm64-v8a module1 FooTest#test1");
    subPlan.addNonTfIncludeFilter("arm64-v8a module1 FooTest#test2");
    subPlan.addNonTfIncludeFilter("arm64-v8a module2"); // retry entire module
    doCallRealMethod()
        .when(certificationSuiteInfoFactory)
        .generateSuiteInfoMap(any(), any(), any());
    doCallRealMethod().when(certificationSuiteInfoFactory).getSuiteVariant(any(), any());
    when(moblyTestLoader.getTestNamesInModule(any(), any()))
        .thenReturn(
            ImmutableSetMultimap.of(
                "FooTest",
                "FooTest.test1",
                "FooTest",
                "FooTest.test2",
                "FooTest",
                "FooTest.test3"));
    when(testPlanParser.parseFilters(any(), any(), eq("cts")))
        .thenReturn(
            TestPlanFilter.create(
                ImmutableSet.of(),
                ImmutableSet.of("module1 FooTest#test1", "module2 FooTest#test2"),
                ImmutableMultimap.of(),
                ImmutableMultimap.of(),
                ImmutableSet.of(
                    "com.android.compatibility.common.tradefed.testtype.suite.CompatibilityTestSuite")));

    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .setTestPlan("retry")
                    .setCommandLineArgs("retry")
                    .setRetrySessionIndex(0)));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, subPlan, ImmutableMap.of());
    assertThat(jobInfos).hasSize(2);
    assertThat(jobInfos.get(0).params().get(MoblyTestSpec.TEST_SELECTOR_KEY).split(" "))
        .asList()
        .containsExactly("FooTest.test2");
    assertThat(jobInfos.get(0).params().get(PARAM_XTS_SUITE_INFO)).contains("suite_plan=cts");
    assertThat(jobInfos.get(1).params().get(MoblyTestSpec.TEST_SELECTOR_KEY).split(" "))
        .asList()
        .containsExactly("FooTest.test1", "FooTest.test3");
    assertThat(jobInfos.get(1).params().get(PARAM_XTS_SUITE_INFO)).contains("suite_plan=cts");
  }

  @Test
  public void createXtsNonTradefedJobs_withVenvPath() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllModuleArgs(ImmutableList.of("module1:venv_path:/path/to/custom/venv"))));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());

    assertThat(jobInfos).hasSize(2);
    assertThat(jobInfos.get(0).params().getOptional(MoblyAospTestSpec.PARAM_VENV_PATH))
        .hasValue(Path.of("/path/to/custom/venv").toString()); // module arg takes precedence
    assertThat(jobInfos.get(1).params().getOptional(MoblyAospTestSpec.PARAM_VENV_PATH))
        .hasValue(Path.of("/path/to/venv").toString()); // default venv path
  }

  @Test
  public void createXtsNonTradefedJobs_atsServerRequest_noVenvPath() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder().setIsAtsServerRequest(true)));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());

    assertThat(jobInfos).hasSize(2);
    assertThat(jobInfos.get(0).params().getOptional(MoblyAospTestSpec.PARAM_VENV_PATH)).isEmpty();
    assertThat(jobInfos.get(1).params().getOptional(MoblyAospTestSpec.PARAM_VENV_PATH)).isEmpty();
  }

  @Test
  public void filterModuleByConfigMetadata_success() throws Exception {
    ImmutableListMultimap<String, String> moduleMetadata =
        ImmutableListMultimap.of(
            "key1", "value1", "key1", "value2", "key2", "value3", "key2", "value4");

    // Include filter partially matched.
    assertThat(
            SessionRequestHandlerUtil.filterModuleByConfigMetadata(
                moduleMetadata,
                ImmutableMultimap.of("key1", "value1", "key1", "value2"),
                ImmutableMultimap.of("key2", "value5")))
        .isTrue();
    // Include filter fully match.
    assertThat(
            SessionRequestHandlerUtil.filterModuleByConfigMetadata(
                moduleMetadata,
                ImmutableMultimap.of(
                    "key1", "value1", "key1", "value2", "key2", "value3", "key2", "value4"),
                ImmutableMultimap.of("key1", "value5", "key2", "value5")))
        .isTrue();
    // Include filter unmatched.
    assertThat(
            SessionRequestHandlerUtil.filterModuleByConfigMetadata(
                moduleMetadata,
                ImmutableMultimap.of("key1", "value1", "key1", "value2", "key1", "value3"),
                ImmutableMultimap.of()))
        .isFalse();
    // Exclude filter partially matched.
    assertThat(
            SessionRequestHandlerUtil.filterModuleByConfigMetadata(
                moduleMetadata,
                ImmutableMultimap.of("key1", "value1", "key1", "value2"),
                ImmutableMultimap.of("key2", "value3")))
        .isFalse();
    // Exclude filter fully match.
    assertThat(
            SessionRequestHandlerUtil.filterModuleByConfigMetadata(
                moduleMetadata,
                ImmutableMultimap.of("key1", "value1", "key1", "value2"),
                ImmutableMultimap.of("key2", "value3", "key2", "value4")))
        .isFalse();
    // Exclude filter unmatched.
    assertThat(
            SessionRequestHandlerUtil.filterModuleByConfigMetadata(
                moduleMetadata, ImmutableMultimap.of(), ImmutableMultimap.of("key2", "value5")))
        .isTrue();
  }

  @Test
  public void excludeNonTfModuleByRunner_simpleClassName() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllExcludeRunners(ImmutableSet.of("Driver"))));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());

    assertThat(jobInfos).isEmpty();
  }

  @Test
  public void excludeNonTfModuleByRunner_fullClassName() throws Exception {
    setUpForCreateXtsNonTradefedJobs();
    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(
                defaultSessionRequestInfoBuilder()
                    .addAllExcludeRunners(ImmutableSet.of("com.google.Driver"))));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());

    assertThat(jobInfos).isEmpty();
  }

  @Test
  public void excludeNonTfModuleByTestPlan() throws Exception {
    when(testPlanParser.parseFilters(any(), any(), eq("cts")))
        .thenReturn(
            TestPlanFilter.create(
                ImmutableSet.of(),
                ImmutableSet.of("module1 FooTest#test1", "module2 FooTest#test2"),
                ImmutableMultimap.of(),
                ImmutableMultimap.of(),
                ImmutableSet.of()));
    setUpForCreateXtsNonTradefedJobs();
    SessionRequestInfo sessionRequestInfo =
        sessionRequestHandlerUtil.addXtsModuleInfo(
            SessionRequestInfoUtil.buildAndValidate(defaultSessionRequestInfoBuilder()));
    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            sessionRequestInfo, null, ImmutableMap.of());

    assertThat(jobInfos).isEmpty();
  }

  @Test
  public void needTestHarnessPropertyFalse_expected() {
    assertThat(
            SessionRequestHandlerUtil.needTestHarnessPropertyFalse(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder().setXtsType("cts"))))
        .isTrue();
    assertThat(
            SessionRequestHandlerUtil.needTestHarnessPropertyFalse(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder().setXtsType("cts-on-gts-on-s"))))
        .isTrue();
    assertThat(
            SessionRequestHandlerUtil.needTestHarnessPropertyFalse(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder().setXtsType("mcts"))))
        .isTrue();
    assertThat(
            SessionRequestHandlerUtil.needTestHarnessPropertyFalse(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder().setXtsType("CTS"))))
        .isTrue();
    assertThat(
            SessionRequestHandlerUtil.needTestHarnessPropertyFalse(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder().setXtsType("CTS-on-gts-on-s"))))
        .isTrue();
    assertThat(
            SessionRequestHandlerUtil.needTestHarnessPropertyFalse(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder().setXtsType("MCTS"))))
        .isTrue();
    assertThat(
            SessionRequestHandlerUtil.needTestHarnessPropertyFalse(
                SessionRequestInfoUtil.buildAndValidate(
                    defaultSessionRequestInfoBuilder().setXtsType("gts"))))
        .isFalse();
  }

  @Test
  public void getHostIp_success() throws Exception {
    when(atsMasterUtil.queryAndroidDevicesFromMaster())
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("device_id_1")
                    .addDimension(Dimension.newBuilder().setName("host_ip").setValue("192.168.1.1"))
                    .build()));

    assertThat(sessionRequestHandlerUtil.getHostIp("device_id_1")).isEqualTo("192.168.1.1");
  }

  @Test
  public void getHostIp_deviceNotFound() throws Exception {
    when(atsMasterUtil.queryAndroidDevicesFromMaster())
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("device_id_2")
                    .addDimension(Dimension.newBuilder().setName("host_ip").setValue("192.168.1.1"))
                    .build()));

    assertThat(sessionRequestHandlerUtil.getHostIp("device_id_1")).isEmpty();
  }

  @Test
  public void getHostIp_hostIpNotFound() throws Exception {
    when(atsMasterUtil.queryAndroidDevicesFromMaster())
        .thenReturn(ImmutableList.of(DeviceInfo.newBuilder().setId("device_id_1").build()));

    assertThat(sessionRequestHandlerUtil.getHostIp("device_id_1")).isEmpty();
  }

  @Test
  public void getSimCardTypeDimensionValue_noTokenKey_returnsEmpty() {
    ImmutableListMultimap<String, String> moduleMetadata =
        ImmutableListMultimap.of("other_key", "value");
    assertThat(SessionRequestHandlerUtil.getSimCardTypeDimensionValue(moduleMetadata)).isEmpty();
  }

  @Test
  public void getSimCardTypeDimensionValue_tokenKeyWithNoMatchingValue_returnsEmpty() {
    ImmutableListMultimap<String, String> moduleMetadata =
        ImmutableListMultimap.of("token", "NOT_A_SIM_TYPE");
    assertThat(SessionRequestHandlerUtil.getSimCardTypeDimensionValue(moduleMetadata)).isEmpty();
  }

  @Test
  public void getSimCardTypeDimensionValue_tokenKeyWithMatchingValue_returnsValue() {
    ImmutableListMultimap<String, String> moduleMetadata =
        ImmutableListMultimap.of("token", "SIM_CARD", "token", "OTHER_VALUE");
    assertThat(SessionRequestHandlerUtil.getSimCardTypeDimensionValue(moduleMetadata))
        .hasValue("SIM_CARD");
  }

  @Test
  public void getSimCardTypeDimensionValue_tokenKeyWithMultipleMatchingValues_returnsFirst() {
    ImmutableListMultimap<String, String> moduleMetadata =
        ImmutableListMultimap.of("token", "UICC_SIM_CARD", "token", "SIM_CARD");
    assertThat(SessionRequestHandlerUtil.getSimCardTypeDimensionValue(moduleMetadata))
        .hasValue("UICC_SIM_CARD");
  }

  @Test
  public void getDeviceInfo_atsServerRequest_waitForDevices() throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setIsAtsServerRequest(true)
                .addAllDeviceSerials(ImmutableList.of("device_id_1")));

    when(atsMasterUtil.queryAndroidDevicesFromMaster())
        .thenReturn(ImmutableList.of()) // First call, no devices
        .thenReturn(ImmutableList.of()) // Second call, no devices
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("device_id_1")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("device_id_1"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("IDLE")
                    .build())); // Third call, device found

    var unused = sessionRequestHandlerUtil.getDeviceInfo(sessionRequestInfo);

    verify(sleeper, times(2)).sleep(Duration.ofSeconds(30));
    // Verify that deviceQuerier.queryDevice(any()) is called 4 times: 3 times in
    // waitForRequestedDevicesToBeReady and 1 time in getDeviceInfoFromMaster.
    verify(atsMasterUtil, times(4)).queryAndroidDevicesFromMaster();
  }

  @Test
  public void getDeviceInfo_atsServerRequest_deviceDying_waitForDevices() throws Exception {
    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setIsAtsServerRequest(true)
                .addAllDeviceSerials(ImmutableList.of("device_id_1")));

    when(atsMasterUtil.queryAndroidDevicesFromMaster())
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("device_id_1")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("device_id_1"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("DYING")
                    .build())) // First call, device is DYING
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("device_id_1")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("device_id_1"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("DYING")
                    .build())) // Second call, device is still DYING
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("device_id_1")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("device_id_1"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("IDLE")
                    .build())); // Third call, device is IDLE

    var unused = sessionRequestHandlerUtil.getDeviceInfo(sessionRequestInfo);

    verify(sleeper, times(2)).sleep(Duration.ofSeconds(30));
    verify(atsMasterUtil, times(4)).queryAndroidDevicesFromMaster();
  }

  @Test
  public void
      getSessionSubDeviceSpecList_atsServerRequestWithDeviceSerials_deviceDying_retryAndSucceedsOnThirdAttempt()
          throws Exception {
    when(atsMasterUtil.queryAndroidDevicesFromMaster())
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("device_id_1")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("device_id_1"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("DYING")
                    .build())) // First call, device is DYING
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("device_id_1")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("device_id_1"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("DYING")
                    .build())) // Second call, device is still DYING
        .thenReturn(
            ImmutableList.of(
                DeviceInfo.newBuilder()
                    .setId("device_id_1")
                    .addDimension(Dimension.newBuilder().setName("uuid").setValue("device_id_1"))
                    .addType("AndroidOnlineDevice")
                    .setStatus("IDLE")
                    .build())); // Third call, device is IDLE

    SessionRequestInfo sessionRequestInfo =
        SessionRequestInfoUtil.buildAndValidate(
            defaultSessionRequestInfoBuilder()
                .setIsAtsServerRequest(true)
                .addAllDeviceSerials(ImmutableList.of("device_id_1")));

    ImmutableList<SubDeviceSpec> subDeviceSpecs =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo,
            !SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo));

    assertThat(subDeviceSpecs).hasSize(1);
    assertThat(subDeviceSpecs.get(0).getDimensions().getContentMap())
        .containsEntry("uuid", "device_id_1");
    verify(sleeper, times(2)).sleep(Duration.ofSeconds(30));
  }
}
