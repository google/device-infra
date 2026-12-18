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

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.truth.Truth.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.RetryType;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Attribute;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.BuildInfo;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Module;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Reason;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.TestCase;
import com.google.devtools.mobileharness.platform.android.xts.suite.SuiteTestFilter;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.RetryReportMerger.MergedResult;
import com.google.devtools.mobileharness.platform.android.xts.suite.subplan.SubPlan;
import com.google.devtools.mobileharness.platform.android.xts.suite.subplan.SubPlanHelper;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.flags.core.SetFlags;
import com.google.devtools.mobileharness.shared.util.runfiles.RunfilesUtil;
import com.google.inject.AbstractModule;
import com.google.inject.Guice;
import com.google.inject.testing.fieldbinder.Bind;
import com.google.inject.testing.fieldbinder.BoundFieldModule;
import com.google.protobuf.TextFormat;
import java.nio.file.Path;
import java.time.Clock;
import javax.inject.Inject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;
import org.mockito.Mock;
import org.mockito.junit.MockitoJUnit;
import org.mockito.junit.MockitoRule;

@RunWith(JUnit4.class)
public final class RetryReportMergerTest {

  private static final String TEST_DATA_DIR =
      "javatests/com/google/devtools/mobileharness/platform/android/xts/suite/retry/testdata/";

  private static final String PREV_REPORT_ALL_PASSED_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(TEST_DATA_DIR + "prev_report_all_passed.textproto");
  private static final String MERGED_REPORT_FOR_ALL_PASSED_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(TEST_DATA_DIR + "merged_report_for_all_passed.textproto");

  private static final String PREV_REPORT_SOME_FAILED_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(TEST_DATA_DIR + "prev_report_some_failed.textproto");
  private static final String RETRY_REPORT_FOR_SOME_FAILED_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(TEST_DATA_DIR + "retry_report_for_some_failed.textproto");
  private static final String MERGED_REPORT_FOR_SOME_FAILED_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(TEST_DATA_DIR + "merged_report_for_some_failed.textproto");

  private static final String PREV_REPORT_ALL_FAILED_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(TEST_DATA_DIR + "prev_report_all_failed.textproto");
  private static final String RETRY_REPORT_FOR_ALL_FAILED_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(TEST_DATA_DIR + "retry_report_for_all_failed.textproto");
  private static final String MERGED_REPORT_FOR_ALL_FAILED_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(TEST_DATA_DIR + "merged_report_for_all_failed.textproto");

  private static final String PREV_REPORT_ALL_ASSUMPTION_FAILURE_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(
          TEST_DATA_DIR + "prev_report_all_assumption_failure.textproto");
  private static final String RETRY_REPORT_FOR_ALL_ASSUMPTION_FAILURE_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(
          TEST_DATA_DIR + "retry_report_for_all_assumption_failure.textproto");
  private static final String MERGED_REPORT_FOR_ALL_ASSUMPTION_FAILURE_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(
          TEST_DATA_DIR + "merged_report_for_all_assumption_failure.textproto");

  private static final String PREV_REPORT_MODULE_FAILURE_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(TEST_DATA_DIR + "prev_report_module_failure.textproto");
  private static final String RETRY_REPORT_MODULE_FAILURE_FIXED_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(
          TEST_DATA_DIR + "retry_report_module_failure_fixed.textproto");
  private static final String MERGED_REPORT_MODULE_FAILURE_FIXED_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(
          TEST_DATA_DIR + "merged_report_module_failure_fixed.textproto");
  private static final String RETRY_REPORT_MODULE_FAILURE_SKIPPED_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(
          TEST_DATA_DIR + "retry_report_module_failure_skipped.textproto");
  private static final String MERGED_REPORT_MODULE_FAILURE_SKIPPED_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(
          TEST_DATA_DIR + "merged_report_module_failure_skipped.textproto");

  private static final String PREV_REPORT_NOT_EXECUTED_TESTS_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(TEST_DATA_DIR + "prev_report_not_executed_tests.textproto");
  private static final String RETRY_REPORT_NOT_EXECUTED_TESTS_FIXED_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(
          TEST_DATA_DIR + "retry_report_not_executed_tests_fixed.textproto");
  private static final String MERGED_REPORT_NOT_EXECUTED_TESTS_FIXED_TEXTPROTO =
      RunfilesUtil.getRunfilesLocation(
          TEST_DATA_DIR + "merged_report_not_executed_tests_fixed.textproto");

  private static final Path RESULTS_DIR_PATH = Path.of("/path/to/xts-root/android-cts/results");

  private static final String MODULE_NAME = "CtsFooTestCases";
  private static final Reason RETRY_REASON =
      Reason.newBuilder().setMsg("adb: device 'serial' not found").build();

  @Rule public final MockitoRule mocks = MockitoJUnit.rule();
  @Rule public final SetFlags flags = new SetFlags();

  @Bind @Mock private PreviousResultLoader previousResultLoader;
  @Bind @Mock private RetryGenerator retryGenerator;

  private LocalFileUtil localFileUtil;

  @Inject private RetryReportMerger retryReportMerger;

  @Before
  public void setUp() {
    flags.set("use_tf_retry", "false");
    Guice.createInjector(
            BoundFieldModule.of(this),
            new AbstractModule() {
              @Override
              protected void configure() {
                bind(Clock.class).toInstance(Clock.systemUTC());
              }
            })
        .injectMembers(this);
    this.localFileUtil = new LocalFileUtil();
  }

  @Test
  public void mergeReports_prevReportAllPassedTests() throws Exception {
    Result prevReport =
        TextFormat.parse(localFileUtil.readFile(PREV_REPORT_ALL_PASSED_TEXTPROTO), Result.class);

    Result expectedMergedReport =
        TextFormat.parse(
            localFileUtil.readFile(MERGED_REPORT_FOR_ALL_PASSED_TEXTPROTO), Result.class);
    when(previousResultLoader.loadPreviousResult(
            RESULTS_DIR_PATH, 0, /* previousSessionResultDirName= */ null))
        .thenReturn(prevReport);
    SubPlan subPlan = new SubPlan();
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);

    MergedResult mergedResult =
        retryReportMerger.mergeReports(
            RESULTS_DIR_PATH,
            0,
            /* previousSessionResultDirName= */ null,
            /* retryType= */ null,
            /* retryResult= */ null,
            /* passedInModules= */ ImmutableList.of());

    assertThat(mergedResult.mergedResult()).isEqualTo(expectedMergedReport);
  }

  @Test
  public void mergeReports_prevReportAllPassedTestsForAtsServer() throws Exception {
    Result prevReport =
        TextFormat.parse(localFileUtil.readFile(PREV_REPORT_ALL_PASSED_TEXTPROTO), Result.class);

    Result expectedMergedReport =
        TextFormat.parse(
            localFileUtil.readFile(MERGED_REPORT_FOR_ALL_PASSED_TEXTPROTO), Result.class);
    when(previousResultLoader.loadPreviousResult(RESULTS_DIR_PATH, "session_id"))
        .thenReturn(prevReport);
    SubPlan subPlan = new SubPlan();
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);

    MergedResult mergedResult =
        retryReportMerger.mergeReports(
            RESULTS_DIR_PATH,
            "session_id",
            /* retryType= */ null,
            /* retryResult= */ null,
            /* passedInModules= */ ImmutableList.of());

    assertThat(mergedResult.mergedResult()).isEqualTo(expectedMergedReport);
  }

  @Test
  public void mergeReports_prevReportHasSomeFailedTests() throws Exception {
    Result prevReport =
        TextFormat.parse(localFileUtil.readFile(PREV_REPORT_SOME_FAILED_TEXTPROTO), Result.class);
    Result retryReport =
        TextFormat.parse(
            localFileUtil.readFile(RETRY_REPORT_FOR_SOME_FAILED_TEXTPROTO), Result.class);
    Result expectedMergedReport =
        TextFormat.parse(
            localFileUtil.readFile(MERGED_REPORT_FOR_SOME_FAILED_TEXTPROTO), Result.class);
    when(previousResultLoader.loadPreviousResult(
            RESULTS_DIR_PATH, 0, /* previousSessionResultDirName= */ null))
        .thenReturn(prevReport);
    SubPlan subPlan = new SubPlan();
    subPlan.addIncludeFilter(
        "arm64-v8a CtsAccelerationTestCases"
            + " android.acceleration.cts.HardwareAccelerationTest#testIsHardwareAccelerated");
    subPlan.addIncludeFilter(
        "arm64-v8a CtsAccelerationTestCases"
            + " android.acceleration.cts.SoftwareAccelerationTest#testIsHardwareAccelerated");
    subPlan.addIncludeFilter(
        "arm64-v8a CtsAccelerationTestCases"
            + " android.acceleration.cts.SoftwareAccelerationTest#testNotAttachedView");
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);

    MergedResult mergedResult =
        retryReportMerger.mergeReports(
            RESULTS_DIR_PATH,
            0,
            /* previousSessionResultDirName= */ null,
            /* retryType= */ null,
            retryReport,
            /* passedInModules= */ ImmutableList.of());

    assertThat(mergedResult.mergedResult()).isEqualTo(expectedMergedReport);
  }

  @Test
  public void mergeReports_retrySubPlanWithStrictIncludeFilters() throws Exception {
    String strictIncludeFilter = "arm64-v8a CtsAccelerationTestCases";
    Result prevReport =
        TextFormat.parse(localFileUtil.readFile(PREV_REPORT_SOME_FAILED_TEXTPROTO), Result.class)
            .toBuilder()
            .addStrictIncludeFilter(strictIncludeFilter)
            .build();
    Result retryReport =
        TextFormat.parse(
            localFileUtil.readFile(RETRY_REPORT_FOR_SOME_FAILED_TEXTPROTO), Result.class);
    Result expectedMergedReport =
        TextFormat.parse(
                localFileUtil.readFile(MERGED_REPORT_FOR_SOME_FAILED_TEXTPROTO), Result.class)
            .toBuilder()
            .addStrictIncludeFilter(strictIncludeFilter)
            .build();
    when(previousResultLoader.loadPreviousResult(
            RESULTS_DIR_PATH, 0, /* previousSessionResultDirName= */ null))
        .thenReturn(prevReport);
    SubPlan subPlan = new SubPlan();
    subPlan.addStrictIncludeFilter(
        "arm64-v8a CtsAccelerationTestCases"
            + " android.acceleration.cts.HardwareAccelerationTest#testIsHardwareAccelerated");
    subPlan.addStrictIncludeFilter(
        "arm64-v8a CtsAccelerationTestCases"
            + " android.acceleration.cts.SoftwareAccelerationTest#testIsHardwareAccelerated");
    subPlan.addStrictIncludeFilter(
        "arm64-v8a CtsAccelerationTestCases"
            + " android.acceleration.cts.SoftwareAccelerationTest#testNotAttachedView");
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);

    MergedResult mergedResult =
        retryReportMerger.mergeReports(
            RESULTS_DIR_PATH,
            0,
            /* previousSessionResultDirName= */ null,
            /* retryType= */ null,
            retryReport,
            /* passedInModules= */ ImmutableList.of());

    assertThat(mergedResult.mergedResult()).isEqualTo(expectedMergedReport);
  }

  @Test
  public void mergeReports_prevReportAllFailedTests() throws Exception {
    Result prevReport =
        TextFormat.parse(localFileUtil.readFile(PREV_REPORT_ALL_FAILED_TEXTPROTO), Result.class);
    Result retryReport =
        TextFormat.parse(
            localFileUtil.readFile(RETRY_REPORT_FOR_ALL_FAILED_TEXTPROTO), Result.class);
    Result expectedMergedReport =
        TextFormat.parse(
            localFileUtil.readFile(MERGED_REPORT_FOR_ALL_FAILED_TEXTPROTO), Result.class);
    when(previousResultLoader.loadPreviousResult(
            RESULTS_DIR_PATH, 0, /* previousSessionResultDirName= */ null))
        .thenReturn(prevReport);
    SubPlan subPlan = new SubPlan();
    subPlan.addIncludeFilter("arm64-v8a CtsAccelerationTestCases");
    subPlan.addIncludeFilter("arm64-v8a CtsAccelerationTestCases[instant]");
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);

    MergedResult mergedResult =
        retryReportMerger.mergeReports(
            RESULTS_DIR_PATH,
            0,
            /* previousSessionResultDirName= */ null,
            /* retryType= */ null,
            retryReport,
            /* passedInModules= */ ImmutableList.of());

    assertThat(mergedResult.mergedResult()).isEqualTo(expectedMergedReport);
  }

  @Test
  public void mergeReports_prevReportAllAssumptionFailureTests_retryNotExecuted() throws Exception {
    Result prevReport =
        TextFormat.parse(
            localFileUtil.readFile(PREV_REPORT_ALL_ASSUMPTION_FAILURE_TEXTPROTO), Result.class);
    Result retryReport =
        TextFormat.parse(
            localFileUtil.readFile(RETRY_REPORT_FOR_ALL_ASSUMPTION_FAILURE_TEXTPROTO),
            Result.class);
    Result expectedMergedReport =
        TextFormat.parse(
            localFileUtil.readFile(MERGED_REPORT_FOR_ALL_ASSUMPTION_FAILURE_TEXTPROTO),
            Result.class);
    when(previousResultLoader.loadPreviousResult(
            RESULTS_DIR_PATH, 0, /* previousSessionResultDirName= */ null))
        .thenReturn(prevReport);

    SubPlan subPlan =
        SubPlanHelper.createSubPlanForPreviousResult(
            prevReport,
            ImmutableSet.of("not_executed"),
            /* addSubPlanCmd= */ false,
            /* prevResultIncludeFilters= */ ImmutableSet.of(),
            /* prevResultExcludeFilters= */ ImmutableSet.of(),
            /* passedInModules= */ ImmutableSet.of());
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);

    MergedResult mergedResult =
        retryReportMerger.mergeReports(
            RESULTS_DIR_PATH,
            0,
            /* previousSessionResultDirName= */ null,
            RetryType.NOT_EXECUTED,
            retryReport,
            /* passedInModules= */ ImmutableList.of());

    assertThat(mergedResult.mergedResult()).isEqualTo(expectedMergedReport);
  }

  @Test
  public void mergeReports_prevReportHasModuleFailure_modulePassedInRetry() throws Exception {
    Result prevReport =
        TextFormat.parse(
            localFileUtil.readFile(PREV_REPORT_MODULE_FAILURE_TEXTPROTO), Result.class);
    Result retryReport =
        TextFormat.parse(
            localFileUtil.readFile(RETRY_REPORT_MODULE_FAILURE_FIXED_TEXTPROTO), Result.class);
    Result expectedMergedReport =
        TextFormat.parse(
            localFileUtil.readFile(MERGED_REPORT_MODULE_FAILURE_FIXED_TEXTPROTO), Result.class);
    when(previousResultLoader.loadPreviousResult(
            RESULTS_DIR_PATH, 0, /* previousSessionResultDirName= */ null))
        .thenReturn(prevReport);

    SubPlan subPlan =
        SubPlanHelper.createSubPlanForPreviousResult(
            prevReport,
            ImmutableSet.of("not_executed", "failed"),
            /* addSubPlanCmd= */ false,
            // Previous run ran with a subplan that has include filters.
            /* prevResultIncludeFilters= */ ImmutableSet.of(
                SuiteTestFilter.create(
                    "arm64-v8a CtsVcnTestCases"
                        + " android.net.vcn.cts.VcnManagerTest#testClearVcnConfig_withCarrierPrivileges")),
            /* prevResultExcludeFilters= */ ImmutableSet.of(),
            // The retry run was triggered with a passed-in module.
            /* passedInModules= */ ImmutableSet.of("CtsVcnTestCases"));
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);

    MergedResult mergedResult =
        retryReportMerger.mergeReports(
            RESULTS_DIR_PATH,
            0,
            /* previousSessionResultDirName= */ null,
            /* retryType= */ null,
            retryReport,
            /* passedInModules= */ ImmutableList.of("CtsVcnTestCases"));

    assertThat(mergedResult.mergedResult()).isEqualTo(expectedMergedReport);
  }

  @Test
  public void mergeReports_prevReportHasModuleFailure_moduleSkippedInRetry() throws Exception {
    Result prevReport =
        TextFormat.parse(
            localFileUtil.readFile(PREV_REPORT_MODULE_FAILURE_TEXTPROTO), Result.class);
    Result retryReport =
        TextFormat.parse(
            localFileUtil.readFile(RETRY_REPORT_MODULE_FAILURE_SKIPPED_TEXTPROTO), Result.class);
    Result expectedMergedReport =
        TextFormat.parse(
            localFileUtil.readFile(MERGED_REPORT_MODULE_FAILURE_SKIPPED_TEXTPROTO), Result.class);
    when(previousResultLoader.loadPreviousResult(
            RESULTS_DIR_PATH, 0, /* previousSessionResultDirName= */ null))
        .thenReturn(prevReport);

    SubPlan subPlan =
        SubPlanHelper.createSubPlanForPreviousResult(
            prevReport,
            ImmutableSet.of("not_executed", "failed"),
            /* addSubPlanCmd= */ false,
            // Previous run ran with a subplan that has include filters.
            /* prevResultIncludeFilters= */ ImmutableSet.of(
                SuiteTestFilter.create(
                    "arm64-v8a CtsVcnTestCases"
                        + " android.net.vcn.cts.VcnManagerTest#testClearVcnConfig_withCarrierPrivileges")),
            /* prevResultExcludeFilters= */ ImmutableSet.of(),
            // The retry run was triggered with a passed-in module.
            /* passedInModules= */ ImmutableSet.of("CtsVcnTestCases"));
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);

    MergedResult mergedResult =
        retryReportMerger.mergeReports(
            RESULTS_DIR_PATH,
            0,
            /* previousSessionResultDirName= */ null,
            /* retryType= */ null,
            retryReport,
            /* passedInModules= */ ImmutableList.of("CtsVcnTestCases"));

    assertThat(mergedResult.mergedResult()).isEqualTo(expectedMergedReport);
  }

  @Test
  public void mergeReports_prevReportHasNotExecutedTests_testPassedInRetry() throws Exception {
    Result prevReport =
        TextFormat.parse(
            localFileUtil.readFile(PREV_REPORT_NOT_EXECUTED_TESTS_TEXTPROTO), Result.class);
    Result retryReport =
        TextFormat.parse(
            localFileUtil.readFile(RETRY_REPORT_NOT_EXECUTED_TESTS_FIXED_TEXTPROTO), Result.class);
    Result expectedMergedReport =
        TextFormat.parse(
            localFileUtil.readFile(MERGED_REPORT_NOT_EXECUTED_TESTS_FIXED_TEXTPROTO), Result.class);
    when(previousResultLoader.loadPreviousResult(
            RESULTS_DIR_PATH, 0, /* previousSessionResultDirName= */ null))
        .thenReturn(prevReport);

    SubPlan subPlan =
        SubPlanHelper.createSubPlanForPreviousResult(
            prevReport,
            ImmutableSet.of("not_executed"),
            /* addSubPlanCmd= */ false,
            // Previous run ran with a subplan that has include filters.
            /* prevResultIncludeFilters= */ ImmutableSet.of(
                SuiteTestFilter.create(
                    "arm64-v8a CtsPackageSettingHostTestCases"
                        + " com.android.tests.packagesetting.host.PackageSettingTest#testAppInstallsWithReboot"),
                SuiteTestFilter.create(
                    "arm64-v8a CtsPackageSettingHostTestCases"
                        + " com.android.tests.packagesetting.host.PackageSettingTest#testFirstInstallTimeWithReboot")),
            /* prevResultExcludeFilters= */ ImmutableSet.of(),
            /* passedInModules= */ ImmutableSet.of());
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);

    MergedResult mergedResult =
        retryReportMerger.mergeReports(
            RESULTS_DIR_PATH,
            0,
            /* previousSessionResultDirName= */ null,
            /* retryType= */ null,
            retryReport,
            /* passedInModules= */ ImmutableList.of(""));

    assertThat(mergedResult.mergedResult()).isEqualTo(expectedMergedReport);
  }

  @Test
  public void mergeReports_emptyRetryResultBuildInfo_inheritsPreviousBuildInfo() throws Exception {
    Result prevReport =
        TextFormat.parse(localFileUtil.readFile(PREV_REPORT_SOME_FAILED_TEXTPROTO), Result.class);
    Result retryReport =
        TextFormat.parse(
                localFileUtil.readFile(RETRY_REPORT_FOR_SOME_FAILED_TEXTPROTO), Result.class)
            .toBuilder()
            .setBuild(BuildInfo.getDefaultInstance())
            .build();
    when(previousResultLoader.loadPreviousResult(
            RESULTS_DIR_PATH, 0, /* previousSessionResultDirName= */ null))
        .thenReturn(prevReport);

    SubPlan subPlan = new SubPlan();
    subPlan.addIncludeFilter(
        "arm64-v8a CtsAccelerationTestCases"
            + " android.acceleration.cts.HardwareAccelerationTest#testIsHardwareAccelerated");
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);

    MergedResult mergedResult =
        retryReportMerger.mergeReports(
            RESULTS_DIR_PATH,
            0,
            /* previousSessionResultDirName= */ null,
            /* retryType= */ null,
            retryReport,
            /* passedInModules= */ ImmutableList.of());

    assertThat(mergedResult.mergedResult().getBuild()).isEqualTo(prevReport.getBuild());
  }

  @Test
  public void mergeReports_partialRetryResultBuildInfo_mergesWithPreviousBuildInfo()
      throws Exception {
    Result prevReport =
        TextFormat.parse(localFileUtil.readFile(PREV_REPORT_SOME_FAILED_TEXTPROTO), Result.class);
    BuildInfo partialRetryBuild =
        BuildInfo.newBuilder()
            .addAttribute(
                Attribute.newBuilder().setKey("system_img_info").setValue("new_system_img").build())
            .addAttribute(
                Attribute.newBuilder().setKey("custom_extra_info").setValue("extra_value").build())
            .build();
    Result retryReport =
        TextFormat.parse(
                localFileUtil.readFile(RETRY_REPORT_FOR_SOME_FAILED_TEXTPROTO), Result.class)
            .toBuilder()
            .setBuild(partialRetryBuild)
            .build();
    when(previousResultLoader.loadPreviousResult(
            RESULTS_DIR_PATH, 0, /* previousSessionResultDirName= */ null))
        .thenReturn(prevReport);

    SubPlan subPlan = new SubPlan();
    subPlan.addIncludeFilter(
        "arm64-v8a CtsAccelerationTestCases"
            + " android.acceleration.cts.HardwareAccelerationTest#testIsHardwareAccelerated");
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);

    MergedResult mergedResult =
        retryReportMerger.mergeReports(
            RESULTS_DIR_PATH,
            0,
            /* previousSessionResultDirName= */ null,
            /* retryType= */ null,
            retryReport,
            /* passedInModules= */ ImmutableList.of());

    BuildInfo mergedBuild = mergedResult.mergedResult().getBuild();
    // Inherited build_fingerprint from previous report
    assertThat(mergedBuild.getBuildFingerprint())
        .isEqualTo(prevReport.getBuild().getBuildFingerprint());
    // Updated system_img_info from retry report
    assertThat(
            mergedBuild.getAttributeList().stream()
                .filter(attr -> attr.getKey().equals("system_img_info"))
                .map(Attribute::getValue)
                .findFirst()
                .orElse(""))
        .isEqualTo("new_system_img");
    // Preserved adb_version from previous report
    assertThat(
            mergedBuild.getAttributeList().stream()
                .filter(attr -> attr.getKey().equals("adb_version"))
                .map(Attribute::getValue)
                .findFirst()
                .orElse(""))
        .isEqualTo(
            prevReport.getBuild().getAttributeList().stream()
                .filter(attr -> attr.getKey().equals("adb_version"))
                .map(Attribute::getValue)
                .findFirst()
                .orElse(""));
    // New custom_extra_info from retry report
    assertThat(
            mergedBuild.getAttributeList().stream()
                .filter(attr -> attr.getKey().equals("custom_extra_info"))
                .map(Attribute::getValue)
                .findFirst()
                .orElse(""))
        .isEqualTo("extra_value");
  }

  @Test
  public void mergeReports_retryReportHasNewModulesNotInPreviousReport_addsNewModules()
      throws Exception {
    Result prevReport =
        Result.newBuilder()
            .setBuild(BuildInfo.newBuilder().setBuildFingerprint("fingerprint_1").build())
            .addModuleInfo(
                Module.newBuilder()
                    .setAbi("arm64-v8a")
                    .setName("CtsNpuManagerMoblyTestCases")
                    .setDone(true)
                    .setPassed(0)
                    .setFailedTests(3)
                    .setIsNonTfModule(true)
                    .build())
            .build();
    Result retryReport =
        Result.newBuilder()
            .setBuild(BuildInfo.newBuilder().setBuildFingerprint("fingerprint_1").build())
            .addModuleInfo(
                Module.newBuilder()
                    .setAbi("arm64-v8a")
                    .setName("CtsNpuManagerMoblyTestCases")
                    .setDone(true)
                    .setPassed(0)
                    .setFailedTests(3)
                    .setIsNonTfModule(true)
                    .build())
            .addModuleInfo(
                Module.newBuilder()
                    .setAbi("arm64-v8a")
                    .setName("CtsAccelerationTestCases")
                    .setDone(true)
                    .setPassed(2)
                    .setFailedTests(0)
                    .setIsNonTfModule(false)
                    .build())
            .build();
    when(previousResultLoader.loadPreviousResult(
            RESULTS_DIR_PATH, 0, /* previousSessionResultDirName= */ null))
        .thenReturn(prevReport);

    SubPlan subPlan = new SubPlan();
    subPlan.addIncludeFilter("arm64-v8a CtsAccelerationTestCases");
    subPlan.addNonTfIncludeFilter("arm64-v8a CtsNpuManagerMoblyTestCases");
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);

    MergedResult mergedResult =
        retryReportMerger.mergeReports(
            RESULTS_DIR_PATH,
            0,
            /* previousSessionResultDirName= */ null,
            /* retryType= */ null,
            retryReport,
            /* passedInModules= */ ImmutableList.of());

    Result merged = mergedResult.mergedResult();
    assertThat(merged.getModuleInfoList().stream().map(Module::getName).collect(toImmutableList()))
        .containsExactly("CtsNpuManagerMoblyTestCases", "CtsAccelerationTestCases");
    assertThat(merged.getSummary().getPassed()).isEqualTo(2);
    assertThat(merged.getSummary().getFailed()).isEqualTo(3);
    assertThat(merged.getSummary().getModulesTotal()).isEqualTo(2);
    assertThat(merged.getSummary().getModulesDone()).isEqualTo(2);
  }

  @Test
  public void
      mergeReports_retryReportHasUnexecutedModulesNotInPreviousReport_dropsUnexecutedModules()
          throws Exception {
    Result prevReport =
        Result.newBuilder()
            .setBuild(BuildInfo.newBuilder().setBuildFingerprint("fingerprint_1").build())
            .addModuleInfo(
                Module.newBuilder()
                    .setAbi("arm64-v8a")
                    .setName("GtsAssistIntentTestCases")
                    .setDone(true)
                    .setPassed(2)
                    .setFailedTests(1)
                    .setIsNonTfModule(false)
                    .build())
            .addModuleInfo(
                Module.newBuilder()
                    .setAbi("arm64-v8a")
                    .setName("GtsCalendarTests")
                    .setDone(true)
                    .setPassed(2)
                    .setFailedTests(0)
                    .setIsNonTfModule(false)
                    .build())
            .build();
    Result retryReport =
        Result.newBuilder()
            .setBuild(BuildInfo.newBuilder().setBuildFingerprint("fingerprint_1").build())
            .addModuleInfo(
                Module.newBuilder()
                    .setAbi("arm64-v8a")
                    .setName("GtsAssistIntentTestCases")
                    .setDone(false)
                    .setPassed(0)
                    .setFailedTests(0)
                    .setTotalTests(0)
                    .setIsNonTfModule(false)
                    .build())
            // Unexecuted dummy module dumped by Tradefed on abort, not present in previous report
            .addModuleInfo(
                Module.newBuilder()
                    .setAbi("arm64-v8a")
                    .setName("GtsUnrelatedModule")
                    .setDone(false)
                    .setPassed(0)
                    .setFailedTests(0)
                    .setTotalTests(0)
                    .setIsNonTfModule(false)
                    .build())
            .build();
    when(previousResultLoader.loadPreviousResult(
            RESULTS_DIR_PATH, 0, /* previousSessionResultDirName= */ null))
        .thenReturn(prevReport);

    SubPlan subPlan = new SubPlan();
    subPlan.addIncludeFilter("arm64-v8a GtsAssistIntentTestCases");
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);

    MergedResult mergedResult =
        retryReportMerger.mergeReports(
            RESULTS_DIR_PATH,
            0,
            /* previousSessionResultDirName= */ null,
            /* retryType= */ null,
            retryReport,
            /* passedInModules= */ ImmutableList.of());

    Result merged = mergedResult.mergedResult();
    assertThat(merged.getModuleInfoList().stream().map(Module::getName))
        .containsExactly("GtsAssistIntentTestCases", "GtsCalendarTests");
    assertThat(merged.getSummary().getModulesTotal()).isEqualTo(2);
  }

  @Test
  public void mergeReports_nonTfModuleDoneBeforePartialRetryInterrupted_keepsModuleDone()
      throws Exception {
    Module prevModule = createModule(/* isNonTfModule= */ true, /* done= */ true);

    Result merged =
        mergeConsoleRetry(
            createReport(prevModule),
            createPartialRetrySubPlan(/* isNonTfModule= */ true),
            createReport(createRetryModule(/* isNonTfModule= */ true)));

    Module mergedModule = merged.getModuleInfo(0);
    assertThat(mergedModule.getDone()).isTrue();
    assertThat(mergedModule.hasReason()).isFalse();
    // Both tests keep their previous results.
    assertThat(mergedModule.getPassed()).isEqualTo(1);
    assertThat(mergedModule.getFailedTests()).isEqualTo(1);
    assertThat(mergedModule.getTotalTests()).isEqualTo(2);
    assertThat(merged.getSummary().getModulesDone()).isEqualTo(1);
  }

  @Test
  public void mergeReports_tfModuleDoneBeforePartialRetryInterrupted_keepsModuleNotDone()
      throws Exception {
    Result merged =
        mergeConsoleRetry(
            createReport(createModule(/* isNonTfModule= */ false, /* done= */ true)),
            createPartialRetrySubPlan(/* isNonTfModule= */ false),
            createReport(createRetryModule(/* isNonTfModule= */ false)));

    Module mergedModule = merged.getModuleInfo(0);
    assertThat(mergedModule.getDone()).isFalse();
    assertThat(mergedModule.getReason()).isEqualTo(RETRY_REASON);
  }

  @Test
  public void mergeReports_nonTfModuleNotDoneBeforePartialRetryInterrupted_keepsModuleNotDone()
      throws Exception {
    Result merged =
        mergeConsoleRetry(
            createReport(createModule(/* isNonTfModule= */ true, /* done= */ false)),
            createPartialRetrySubPlan(/* isNonTfModule= */ true),
            createReport(createRetryModule(/* isNonTfModule= */ true)));

    Module mergedModule = merged.getModuleInfo(0);
    assertThat(mergedModule.getDone()).isFalse();
    assertThat(mergedModule.getReason()).isEqualTo(RETRY_REASON);
  }

  /** Stubs the previous result and the retry subplan, and merges them with the console retry. */
  private Result mergeConsoleRetry(Result prevReport, SubPlan subPlan, Result retryReport)
      throws Exception {
    when(previousResultLoader.loadPreviousResult(
            RESULTS_DIR_PATH, 0, /* previousSessionResultDirName= */ null))
        .thenReturn(prevReport);
    when(retryGenerator.generateRetrySubPlan(any())).thenReturn(subPlan);
    return retryReportMerger
        .mergeReports(
            RESULTS_DIR_PATH,
            0,
            /* previousSessionResultDirName= */ null,
            /* retryType= */ null,
            retryReport,
            /* passedInModules= */ ImmutableList.of())
        .mergedResult();
  }

  private static Result createReport(Module module) {
    return Result.newBuilder()
        .setBuild(BuildInfo.newBuilder().setBuildFingerprint("fingerprint_1"))
        .addModuleInfo(module)
        .build();
  }

  /** Creates a module whose test case FooTest has a passed test and a failed test. */
  private static Module createModule(boolean isNonTfModule, boolean done) {
    return Module.newBuilder()
        .setAbi("arm64-v8a")
        .setName(MODULE_NAME)
        .setIsNonTfModule(isNonTfModule)
        .setDone(done)
        .setPassed(1)
        .setFailedTests(1)
        .setTotalTests(2)
        .addTestCase(
            TestCase.newBuilder()
                .setName("FooTest")
                .addTest(ReportProto.Test.newBuilder().setName("testPassed").setResult("pass"))
                .addTest(ReportProto.Test.newBuilder().setName("testFailed").setResult("fail")))
        .build();
  }

  /** Creates a not-done retry module without test, as if the retry was interrupted early. */
  private static Module createRetryModule(boolean isNonTfModule) {
    return Module.newBuilder()
        .setAbi("arm64-v8a")
        .setName(MODULE_NAME)
        .setIsNonTfModule(isNonTfModule)
        .setDone(false)
        .setReason(RETRY_REASON)
        .build();
  }

  /** Creates a subplan which retries only the failed test of the module. */
  private static SubPlan createPartialRetrySubPlan(boolean isNonTfModule) {
    SubPlan subPlan = new SubPlan();
    String moduleFilter = "arm64-v8a " + MODULE_NAME;
    String testFilter = moduleFilter + " FooTest#testFailed";
    if (isNonTfModule) {
      subPlan.addNonTfIncludeFilter(moduleFilter);
      subPlan.addNonTfIncludeFilter(testFilter);
    } else {
      subPlan.addIncludeFilter(moduleFilter);
      subPlan.addIncludeFilter(testFilter);
    }
    return subPlan;
  }
}
