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

package com.google.devtools.mobileharness.infra.ats.console.result.report;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.extensions.proto.ProtoTruth.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.devtools.mobileharness.api.model.error.ExtErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Attribute;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.BuildInfo;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Module;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Reason;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Summary;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportMerger.ParseResult;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportMerger.TradefedResultBundle;
import com.google.devtools.mobileharness.infra.ats.console.result.report.MoblyReportParser.MoblyReportInfo;
import com.google.devtools.mobileharness.infra.ats.console.util.TestRunfilesUtil;
import com.google.devtools.mobileharness.infra.ats.console.util.tradefed.TestRecordWriter;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.MetricMeasurement.Measurements;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.MetricMeasurement.Metric;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.TestRecordProto.DebugInfo;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.TestRecordProto.DebugInfoContext;
import com.google.devtools.mobileharness.infra.ats.tradefed.proto.TestRecordProto.TestRecord;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.inject.CommonModule;
import com.google.devtools.mobileharness.shared.util.system.SystemUtil;
import com.google.inject.Guice;
import com.google.protobuf.TextFormat;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import javax.inject.Inject;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class CompatibilityReportMergerTest {

  private static final String CTS_TEST_RESULT_XML =
      TestRunfilesUtil.getRunfilesLocation("result/report/testdata/xml/cts_test_result.xml");

  private static final String CTS_TEST_RESULT_XML_2 =
      TestRunfilesUtil.getRunfilesLocation("result/report/testdata/xml/cts_test_result_2.xml");

  private static final String CTS_TEST_RESULT_XML_3 =
      TestRunfilesUtil.getRunfilesLocation("result/report/testdata/xml/cts_test_result_3.xml");

  private static final String CTS_TEST_RESULT_WITH_SKIPPED_MODULES_XML =
      TestRunfilesUtil.getRunfilesLocation(
          "result/report/testdata/xml/cts_test_result_with_skipped_modules.xml");

  private static final String CTS_TEST_RECORD_PB_FILE =
      TestRunfilesUtil.getRunfilesLocation("result/report/testdata/xml/cts_test_record.pb");

  private static final String CTS_SKIPPED_MODULES_TEST_RECORD_PB_FILE =
      TestRunfilesUtil.getRunfilesLocation(
          "result/report/testdata/xml/skipped_modules_test_record.pb");

  private static final String MOBLY_TEST_SUMMARY_FILE_1 =
      TestRunfilesUtil.getRunfilesLocation("result/report/testdata/mobly/pass/test_summary.yaml");

  private static final String MOBLY_RESULT_ATTR_FILE_1 =
      TestRunfilesUtil.getRunfilesLocation(
          "result/report/testdata/mobly/pass/result_attrs.textproto");

  private static final String MOBLY_BUILD_ATTR_FILE_1 =
      TestRunfilesUtil.getRunfilesLocation(
          "result/report/testdata/mobly/pass/build_attrs.textproto");

  private static final String MOBLY_TEST_SUMMARY_FILE_2 =
      TestRunfilesUtil.getRunfilesLocation("result/report/testdata/mobly/fail/test_summary.yaml");

  private static final String MOBLY_RESULT_ATTR_FILE_2 =
      TestRunfilesUtil.getRunfilesLocation(
          "result/report/testdata/mobly/fail/result_attrs.textproto");

  private static final String MOBLY_BUILD_ATTR_FILE_2 =
      TestRunfilesUtil.getRunfilesLocation(
          "result/report/testdata/mobly/fail/build_attrs.textproto");

  private static final String MODULE_RESULT_FILE_1 =
      TestRunfilesUtil.getRunfilesLocation(
          "result/report/testdata/mobly/pass/ats_module_run_result.textproto");

  private static final String MODULE_RESULT_FILE_2 =
      TestRunfilesUtil.getRunfilesLocation(
          "result/report/testdata/mobly/fail/ats_module_run_result.textproto");

  private static final String DEVICE_BUILD_FINGERPRINT =
      "google/bramble/bramble:UpsideDownCake/UP1A.220722.002/8859461:userdebug/dev-keys";
  private static final String DEVICE_BUILD_FINGERPRINT_2 =
      "google/panther/panther:UpsideDownCake/UP1A.220722.003/8859462:userdebug/dev-keys";

  @Rule public final TemporaryFolder temporaryFolder = new TemporaryFolder();

  @Inject private CompatibilityReportMerger reportMerger;
  @Inject private CompatibilityReportParser reportParser;

  @Before
  public void setUp() {
    Guice.createInjector(
            new CompatibilityReportModule(),
            new CommonModule(ImmutableList.of(), ImmutableMap.of(), ImmutableMap.of()))
        .injectMembers(this);
  }

  @Test
  public void generateTestRecordMetricsMap_success() throws Exception {
    Map<String, Map<String, Metric>> metricsMap = new LinkedHashMap<>();
    TestRecord testRecord =
        TextFormat.parse(Files.readString(Path.of(CTS_TEST_RECORD_PB_FILE)), TestRecord.class);
    CompatibilityReportMerger.generateTestRecordMetricsMap(testRecord, metricsMap);

    assertThat(metricsMap).hasSize(2);
    assertThat(metricsMap.get("arm64-v8a Module1"))
        .containsExactly(
            "PREP_TIME", createBasicMetric(123456), "TEARDOWN_TIME", createBasicMetric(654321));
    assertThat(metricsMap.get("arm64-v8a Module2"))
        .containsExactly(
            "PREP_TIME", createBasicMetric(321), "TEARDOWN_TIME", createBasicMetric(123));
  }

  @Test
  public void insertDataFromTestRecord_metadata_success() throws Exception {
    List<ParseResult> res =
        reportMerger.parseResultBundles(
            ImmutableList.of(
                TradefedResultBundle.of(
                    Path.of(CTS_TEST_RESULT_XML),
                    /* testRecordFile= */ Optional.empty(),
                    /* modules= */ ImmutableList.of())));
    Result report = res.get(0).report().get();
    TestRecord testRecord =
        TextFormat.parse(Files.readString(Path.of(CTS_TEST_RECORD_PB_FILE)), TestRecord.class);

    Result updatedReport = CompatibilityReportMerger.insertDataFromTestRecord(report, testRecord);

    assertThat(updatedReport.getModuleInfoList().get(0).getPrepTimeMillis()).isEqualTo(123456);
    assertThat(updatedReport.getModuleInfoList().get(0).getTeardownTimeMillis()).isEqualTo(654321);
    assertThat(updatedReport.getModuleInfoList().get(1).getPrepTimeMillis()).isEqualTo(321);
    assertThat(updatedReport.getModuleInfoList().get(1).getTeardownTimeMillis()).isEqualTo(123);
  }

  @Test
  public void insertDataFromTestRecord_skippedModules_success() throws Exception {
    List<ParseResult> res =
        reportMerger.parseResultBundles(
            ImmutableList.of(
                TradefedResultBundle.of(
                    Path.of(CTS_TEST_RESULT_WITH_SKIPPED_MODULES_XML),
                    /* testRecordFile= */ Optional.empty(),
                    /* modules= */ ImmutableList.of())));
    Result report = res.get(0).report().get();
    Optional<TestRecord> testRecord =
        CompatibilityReportMerger.readTestRecord(Path.of(CTS_SKIPPED_MODULES_TEST_RECORD_PB_FILE));

    Result updatedReport =
        CompatibilityReportMerger.insertDataFromTestRecord(report, testRecord.get());

    assertThat(updatedReport.getModuleInfoList()).hasSize(6);

    // Original modules are not changed.
    assertThat(updatedReport.getModuleInfoList().subList(0, 3))
        .isEqualTo(report.getModuleInfoList());
    // Skipped modules are added.
    assertThat(updatedReport.getModuleInfoList().subList(3, 6))
        .containsExactly(
            Module.newBuilder()
                .setSkipped(true)
                .setDone(true)
                .setName("CtsCarTestCases")
                .setAbi("armeabi-v7a")
                .setReason(
                    Reason.newBuilder()
                        .setMsg("Module CtsCarTestCases is skipped by module controller.")
                        .build())
                .build(),
            Module.newBuilder()
                .setSkipped(true)
                .setDone(true)
                .setName("CtsCarBuiltinApiTestCases")
                .setAbi("arm64-v8a")
                .setReason(
                    Reason.newBuilder()
                        .setMsg("Module CtsCarBuiltinApiTestCases is skipped by module controller.")
                        .build())
                .build(),
            Module.newBuilder()
                .setSkipped(true)
                .setDone(true)
                .setName("CtsCarBuiltinApiTestCases")
                .setAbi("armeabi-v7a")
                .setReason(
                    Reason.newBuilder()
                        .setMsg("Module CtsCarBuiltinApiTestCases is skipped by module controller.")
                        .build())
                .build());
  }

  @Test
  public void parseXmlReports() throws Exception {
    List<ParseResult> res =
        reportMerger.parseResultBundles(
            ImmutableList.of(
                TradefedResultBundle.of(
                    Path.of(CTS_TEST_RESULT_XML),
                    /* testRecordFile= */ Optional.empty(),
                    /* modules= */ ImmutableList.of()),
                TradefedResultBundle.of(
                    Path.of(CTS_TEST_RESULT_XML_2),
                    /* testRecordFile= */ Optional.empty(),
                    /* modules= */ ImmutableList.of())));

    assertThat(res).hasSize(2);
    assertThat(res.get(0).report().get().getModuleInfoList()).hasSize(2);
    assertThat(res.get(1).report().get().getModuleInfoList()).hasSize(3);
  }

  @Test
  public void mergeXmlReports() throws Exception {
    Optional<Result> res =
        reportMerger.mergeXmlReports(
            ImmutableList.of(Path.of(CTS_TEST_RESULT_XML_2), Path.of(CTS_TEST_RESULT_XML)),
            /* skipDeviceInfo= */ false);

    assertThat(res).isPresent();
    Result result = res.get();

    assertThat(result.getAttributeList())
        .containsExactly(
            Attribute.newBuilder().setKey("start").setValue("1678951330449").build(),
            Attribute.newBuilder().setKey("end").setValue("1680772548260").build(),
            Attribute.newBuilder()
                .setKey("start_display")
                .setValue("Thu Mar 16 00:22:10 PDT 2023")
                .build(),
            Attribute.newBuilder()
                .setKey("end_display")
                .setValue("Thu Apr 06 17:15:48 CST 2023")
                .build(),
            Attribute.newBuilder().setKey("devices").setValue("12241FDD4002Z6").build());
    assertThat(result.getBuild())
        .isEqualTo(
            BuildInfo.newBuilder()
                .setBuildFingerprint(
                    "google/bramble/bramble:UpsideDownCake/UP1A.220722.002/8859461:userdebug/dev-keys")
                .addAttribute(
                    Attribute.newBuilder()
                        .setKey("adb_version")
                        .setValue("1.0.41 install path: /usr/bin/adb"))
                .addAttribute(
                    Attribute.newBuilder()
                        .setKey("device_kernel_info")
                        .setValue(
                            "Linux localhost 5.10.149-android13-4-693040-g6422af733678-ab9739629 #1"
                                + " SMP PREEMPT Fri Mar 10 01:44:38 UTC 2023 aarch64 Toybox"))
                .addAttribute(
                    Attribute.newBuilder()
                        .setKey("build_fingerprint")
                        .setValue(
                            "google/bramble/bramble:UpsideDownCake/UP1A.220722.002/8859461:userdebug/dev-keys"))
                .build());
    assertThat(result.getRunHistory().getRunCount()).isEqualTo(4);
    assertThat(result.getSummary())
        .isEqualTo(
            Summary.newBuilder()
                .setPassed(20)
                .setFailed(2)
                .setWarning(0)
                .setModulesDone(3)
                .setModulesTotal(3)
                .build());
    assertThat(result.getModuleInfoCount()).isEqualTo(3);

    // Assert module merging result.
    Module module1 = result.getModuleInfoList().get(0);
    assertThat(module1.getName()).isEqualTo("Module1");
    assertThat(module1.getRuntimeMillis()).isEqualTo(7495 + 7495);
    assertThat(module1.getPassed()).isEqualTo(3);
    assertThat(module1.getFailedTests()).isEqualTo(1);
    assertThat(module1.getWarningTests()).isEqualTo(0);
    assertThat(module1.getTotalTests()).isEqualTo(4);
    assertThat(module1.getTestCaseCount()).isEqualTo(2);
    assertThat(module1.getTestCase(0).getTestCount()).isEqualTo(2);
    assertThat(module1.getTestCase(1).getTestCount()).isEqualTo(2);
    Module module2 = result.getModuleInfoList().get(1);
    assertThat(module2.getName()).isEqualTo("Module2");
    assertThat(module2.getRuntimeMillis()).isEqualTo(7495 + 7495);
    assertThat(module2.getPassed()).isEqualTo(6);
    assertThat(module2.getFailedTests()).isEqualTo(0);
    assertThat(module2.getWarningTests()).isEqualTo(0);
    assertThat(module2.getTotalTests()).isEqualTo(6);
    assertThat(module2.getTestCaseCount()).isEqualTo(3);
    assertThat(module2.getTestCase(0).getTestCount()).isEqualTo(2);
    assertThat(module2.getTestCase(1).getTestCount()).isEqualTo(2);
    assertThat(module2.getTestCase(2).getTestCount()).isEqualTo(2);
    Module module3 = result.getModuleInfoList().get(2);
    assertThat(module3.getName()).isEqualTo("Module3");
    assertThat(module3.getRuntimeMillis()).isEqualTo(7495);
    assertThat(module3.getPassed()).isEqualTo(2);
    assertThat(module3.getFailedTests()).isEqualTo(0);
    assertThat(module3.getWarningTests()).isEqualTo(0);
    assertThat(module3.getTotalTests()).isEqualTo(2);
    assertThat(module3.getTestCaseCount()).isEqualTo(1);
    assertThat(module3.getTestCase(0).getTestCount()).isEqualTo(2);
  }

  @Test
  public void mergeXmlReports_differentBuildFingerprintFound_throwException() throws Exception {
    assertThat(
            assertThrows(
                    MobileHarnessException.class,
                    () ->
                        reportMerger.mergeXmlReports(
                            ImmutableList.of(
                                Path.of(CTS_TEST_RESULT_XML_2), Path.of(CTS_TEST_RESULT_XML_3)),
                            /* skipDeviceInfo= */ false))
                .getErrorId())
        .isEqualTo(ExtErrorId.REPORT_MERGER_DIFF_DEVICE_BUILD_FINGERPRINT_FOUND);
  }

  @Test
  public void parseMoblyReports() throws Exception {
    List<ParseResult> res =
        reportMerger.parseMoblyReports(
            ImmutableList.of(
                MoblyReportInfo.of(
                    "mobly-package-1",
                    "module-abi",
                    "module-parameter",
                    Optional.of(Path.of(MOBLY_TEST_SUMMARY_FILE_1)),
                    Optional.of(Path.of(MOBLY_RESULT_ATTR_FILE_1)),
                    Optional.of(DEVICE_BUILD_FINGERPRINT),
                    Optional.of(Path.of(MOBLY_BUILD_ATTR_FILE_1)),
                    Optional.of(Path.of(MODULE_RESULT_FILE_1)),
                    Optional.empty()),
                MoblyReportInfo.of(
                    "mobly-package-2",
                    "module-abi",
                    "module-parameter",
                    Optional.of(Path.of(MOBLY_TEST_SUMMARY_FILE_2)),
                    Optional.of(Path.of(MOBLY_RESULT_ATTR_FILE_2)),
                    Optional.of(DEVICE_BUILD_FINGERPRINT),
                    Optional.of(Path.of(MOBLY_BUILD_ATTR_FILE_2)),
                    Optional.of(Path.of(MODULE_RESULT_FILE_2)),
                    Optional.empty())));

    assertThat(res).hasSize(2);
    assertThat(res.get(0).report().get().getModuleInfoList()).hasSize(1);
    assertThat(res.get(1).report().get().getModuleInfoList()).hasSize(1);
  }

  @Test
  public void mergeMoblyReports() throws Exception {
    Optional<Result> res =
        reportMerger.mergeMoblyReports(
            ImmutableList.of(
                MoblyReportInfo.of(
                    "mobly-package-1",
                    "module-abi",
                    "module-parameter",
                    Optional.of(Path.of(MOBLY_TEST_SUMMARY_FILE_1)),
                    Optional.of(Path.of(MOBLY_RESULT_ATTR_FILE_1)),
                    Optional.of(DEVICE_BUILD_FINGERPRINT),
                    Optional.of(Path.of(MOBLY_BUILD_ATTR_FILE_1)),
                    Optional.of(Path.of(MODULE_RESULT_FILE_1)),
                    Optional.empty()),
                MoblyReportInfo.of(
                    "mobly-package-2",
                    "module-abi",
                    "module-parameter",
                    Optional.of(Path.of(MOBLY_TEST_SUMMARY_FILE_2)),
                    Optional.of(Path.of(MOBLY_RESULT_ATTR_FILE_2)),
                    Optional.of(DEVICE_BUILD_FINGERPRINT),
                    Optional.of(Path.of(MOBLY_BUILD_ATTR_FILE_2)),
                    Optional.of(Path.of(MODULE_RESULT_FILE_2)),
                    Optional.empty())),
            /* skipDeviceInfo= */ false);

    assertThat(res).isPresent();
    Result result = res.get();

    assertThat(result.getAttributeList())
        .containsExactly(
            Attribute.newBuilder()
                .setKey("result_attr1_key")
                .setValue("result_attr1_value")
                .build(),
            Attribute.newBuilder()
                .setKey("result_attr2_key")
                .setValue("result_attr2_value")
                .build(),
            Attribute.newBuilder().setKey("start").setValue("").build(),
            Attribute.newBuilder().setKey("end").setValue("").build(),
            Attribute.newBuilder().setKey("start_display").setValue("").build(),
            Attribute.newBuilder().setKey("end_display").setValue("").build(),
            Attribute.newBuilder().setKey("devices").setValue("").build());
    assertThat(result.getBuild())
        .isEqualTo(
            BuildInfo.newBuilder()
                .setBuildFingerprint(DEVICE_BUILD_FINGERPRINT)
                .addAttribute(
                    Attribute.newBuilder().setKey("build_attr1_key").setValue("build_attr1_value"))
                .addAttribute(
                    Attribute.newBuilder().setKey("build_attr2_key").setValue("build_attr2_value"))
                .build());
    assertThat(result.getSummary())
        .isEqualTo(
            Summary.newBuilder()
                .setPassed(1)
                .setFailed(3)
                .setWarning(0)
                .setModulesDone(2)
                .setModulesTotal(2)
                .build());
    assertThat(result.getModuleInfoCount()).isEqualTo(2);
  }

  @Test
  public void validateReportsWithSameBuildFingerprint_success() throws Exception {
    ImmutableList<Result> res =
        ImmutableList.of(
            Result.newBuilder()
                .setBuild(
                    BuildInfo.newBuilder().setBuildFingerprint(DEVICE_BUILD_FINGERPRINT).build())
                .build(),
            Result.newBuilder()
                .setBuild(
                    BuildInfo.newBuilder()
                        .setBuildFingerprint(DEVICE_BUILD_FINGERPRINT_2)
                        .setBuildFingerprintUnaltered(DEVICE_BUILD_FINGERPRINT)
                        .build())
                .build());

    assertThat(CompatibilityReportMerger.validateReportsWithSameBuildFingerprint(res)).isTrue();
  }

  @Test
  public void validateReportsWithSameBuildFingerprint_notMatch_throwException() throws Exception {
    ImmutableList<Result> res =
        ImmutableList.of(
            Result.newBuilder()
                .setBuild(
                    BuildInfo.newBuilder().setBuildFingerprint(DEVICE_BUILD_FINGERPRINT).build())
                .build(),
            Result.newBuilder()
                .setBuild(
                    BuildInfo.newBuilder().setBuildFingerprint(DEVICE_BUILD_FINGERPRINT_2).build())
                .build());
    assertThat(
            assertThrows(
                    MobileHarnessException.class,
                    () -> CompatibilityReportMerger.validateReportsWithSameBuildFingerprint(res))
                .getErrorId())
        .isEqualTo(ExtErrorId.REPORT_MERGER_DIFF_DEVICE_BUILD_FINGERPRINT_FOUND);

    ImmutableList<Result> res2 =
        ImmutableList.of(
            Result.newBuilder()
                .setBuild(
                    BuildInfo.newBuilder().setBuildFingerprint(DEVICE_BUILD_FINGERPRINT).build())
                .build(),
            Result.newBuilder()
                .setBuild(
                    BuildInfo.newBuilder()
                        .setBuildFingerprintUnaltered(DEVICE_BUILD_FINGERPRINT_2)
                        .build())
                .build());
    assertThat(
            assertThrows(
                    MobileHarnessException.class,
                    () -> CompatibilityReportMerger.validateReportsWithSameBuildFingerprint(res2))
                .getErrorId())
        .isEqualTo(ExtErrorId.REPORT_MERGER_DIFF_DEVICE_BUILD_FINGERPRINT_FOUND);
  }

  private Metric createBasicMetric(long value) {
    return Metric.newBuilder()
        .setMeasurements(Measurements.newBuilder().setSingleInt(value))
        .build();
  }

  @Test
  public void mergeReports_withSkippedModules() throws Exception {
    Result report1 =
        Result.newBuilder()
            .setSummary(
                Summary.newBuilder()
                    .setPassed(10)
                    .setFailed(1)
                    .setModulesDone(1)
                    .setModulesTotal(1))
            .addModuleInfo(
                Module.newBuilder()
                    .setName("Module1")
                    .setAbi("arm64-v8a")
                    .setDone(true)
                    .setPassed(10)
                    .setFailedTests(1)
                    .setTotalTests(11))
            .build();
    Result report2 =
        Result.newBuilder()
            .addModuleInfo(
                Module.newBuilder()
                    .setName("Module1")
                    .setAbi("arm64-v8a")
                    .setDone(true)
                    .setSkipped(true))
            .addModuleInfo(
                Module.newBuilder()
                    .setName("Module2")
                    .setAbi("arm64-v8a")
                    .setSkipped(true)
                    .setDone(true))
            .build();

    Optional<Result> mergedReport =
        reportMerger.mergeReports(
            ImmutableList.of(report1, report2),
            /* validateReports= */ false,
            /* skipDeviceInfo= */ true);

    assertThat(mergedReport).isPresent();
    assertThat(mergedReport.get().getSummary().getModulesDone()).isEqualTo(1);
    assertThat(mergedReport.get().getSummary().getModulesTotal()).isEqualTo(1);
    assertThat(mergedReport.get().getModuleInfoList()).hasSize(2);
    assertThat(mergedReport.get().getModuleInfo(1).getSkipped()).isTrue();
  }

  @Test
  public void mergeReports_noReportHasBuildInfo_success() throws Exception {
    Result report1 = Result.newBuilder().setBuild(BuildInfo.getDefaultInstance()).build();
    Result report2 = Result.newBuilder().setBuild(BuildInfo.getDefaultInstance()).build();
    Result report3 = Result.getDefaultInstance();

    Optional<Result> mergedReport =
        reportMerger.mergeReports(
            ImmutableList.of(report1, report2, report3),
            /* validateReports= */ true,
            /* skipDeviceInfo= */ false);

    assertThat(mergedReport).isPresent();
    assertThat(mergedReport.get().getBuild()).isEqualTo(BuildInfo.getDefaultInstance());
  }

  @Test
  public void mergeReports_withOneReport_keepsSelectedAttributes() throws Exception {
    Optional<Result> res =
        reportMerger.mergeXmlReports(
            ImmutableList.of(Path.of(CTS_TEST_RESULT_XML)), /* skipDeviceInfo= */ false);

    assertThat(res).isPresent();
    assertThat(res.get().getBuild().getAttributeList())
        .containsExactly(
            Attribute.newBuilder()
                .setKey("adb_version")
                .setValue("1.0.41 install path: /usr/bin/adb")
                .build(),
            Attribute.newBuilder().setKey("csr_default").setValue("default").build(),
            Attribute.newBuilder().setKey("csr_strongbox").setValue("strongbox").build(),
            Attribute.newBuilder()
                .setKey("keymint_key_attestation.root_of_trust.verified_boot_hash")
                .setValue("nGavg1HGnOPjtqhKowj5WMnUnPe/HnRugrGb6qFH03o=")
                .build(),
            Attribute.newBuilder()
                .setKey("strong_box_key_attestation.root_of_trust.verified_boot_hash")
                .setValue("nGavg1HGnOPjtqhKowj5WMnUnPe/HnRugrGb6qFH03o=")
                .build(),
            Attribute.newBuilder()
                .setKey("device_kernel_info")
                .setValue(
                    "Linux localhost 5.10.149-android13-4-693040-g6422af733678-ab9739629 #1"
                        + " SMP PREEMPT Fri Mar 10 01:44:38 UTC 2023 aarch64 Toybox")
                .build(),
            Attribute.newBuilder()
                .setKey("build_fingerprint")
                .setValue(
                    "google/bramble/bramble:UpsideDownCake/UP1A.220722.002/8859461:userdebug/dev-keys")
                .build());
  }

  @Test
  public void insertUnexecutedModulesIntoResult_success() {
    Result result = Result.getDefaultInstance();
    ImmutableList<TradefedResultBundle.ModuleInfo> modules =
        ImmutableList.of(
            TradefedResultBundle.ModuleInfo.of("abi1", "module1"),
            TradefedResultBundle.ModuleInfo.of("abi2", "module2"));
    DebugInfo debugInfo =
        DebugInfo.newBuilder()
            .setErrorMessage("Device 49301JEBF1BA1O not found")
            .setDebugInfoContext(
                DebugInfoContext.newBuilder()
                    .setErrorName("DEVICE_UNAVAILABLE")
                    .setErrorCode(520750L))
            .build();
    Reason expectedReason =
        Reason.newBuilder()
            .setMsg("Device 49301JEBF1BA1O not found")
            .setErrorName("DEVICE_UNAVAILABLE")
            .setErrorCode("520750")
            .build();

    Result updatedResult =
        CompatibilityReportMerger.insertUnexecutedModulesIntoResult(result, modules, debugInfo);

    assertThat(updatedResult.getModuleInfoList())
        .containsExactly(
            Module.newBuilder()
                .setName("module1")
                .setAbi("abi1")
                .setRuntimeMillis(0L)
                .setDone(false)
                .setPassed(0)
                .setTotalTests(0)
                .setReason(expectedReason)
                .build(),
            Module.newBuilder()
                .setName("module2")
                .setAbi("abi2")
                .setRuntimeMillis(0L)
                .setDone(false)
                .setPassed(0)
                .setTotalTests(0)
                .setReason(expectedReason)
                .build())
        .inOrder();
    assertThat(updatedResult.getSummary())
        .isEqualTo(
            Summary.newBuilder()
                .setPassed(0)
                .setFailed(0)
                .setWarning(0)
                .setModulesDone(0)
                .setModulesTotal(2)
                .build());
  }

  @Test
  public void insertUnexecutedModulesIntoResult_emptyModules_returnsOriginalResult() {
    Result result =
        Result.newBuilder()
            .addAttribute(Attribute.newBuilder().setKey("suite_plan").setValue("cts"))
            .build();
    DebugInfo debugInfo =
        DebugInfo.newBuilder().setErrorMessage("DeviceNotAvailableException").build();

    Result updatedResult =
        CompatibilityReportMerger.insertUnexecutedModulesIntoResult(
            result, ImmutableList.of(), debugInfo);

    assertThat(updatedResult).isEqualTo(result);
    assertThat(updatedResult.hasSummary()).isFalse();
  }

  @Test
  public void insertUnexecutedModulesIntoResult_blankErrorMessage_fallsBackToFirstTraceLine() {
    DebugInfo debugInfo =
        DebugInfo.newBuilder()
            .setErrorMessage("   ")
            .setTrace("\n  com.android.tradefed.device.DeviceNotAvailableException\n\tat Foo.bar\n")
            .build();

    Result updatedResult =
        CompatibilityReportMerger.insertUnexecutedModulesIntoResult(
            Result.getDefaultInstance(),
            ImmutableList.of(TradefedResultBundle.ModuleInfo.of("arm64-v8a", "Module1")),
            debugInfo);

    Reason reason = updatedResult.getModuleInfo(0).getReason();
    assertThat(reason)
        .isEqualTo(
            Reason.newBuilder()
                .setMsg("com.android.tradefed.device.DeviceNotAvailableException")
                .build());
    assertThat(reason.hasErrorName()).isFalse();
    assertThat(reason.hasErrorCode()).isFalse();
  }

  @Test
  public void insertUnexecutedModulesIntoResult_emptyDebugInfo_usesDefaultIncompleteReason() {
    Result updatedResult =
        CompatibilityReportMerger.insertUnexecutedModulesIntoResult(
            Result.getDefaultInstance(),
            ImmutableList.of(TradefedResultBundle.ModuleInfo.of("arm64-v8a", "Module1")),
            DebugInfo.getDefaultInstance());

    assertThat(updatedResult.getModuleInfo(0).getReason())
        .isEqualTo(
            Reason.newBuilder()
                .setMsg(CompatibilityReportUtil.INCOMPLETE_MODULE_DEFAULT_REASON)
                .build());
  }

  @Test
  public void insertUnexecutedModulesIntoResult_escapesXmlAndTruncatesLongMessage() {
    int maxLen = CompatibilityReportMerger.SYNTHESIZED_REASON_MAX_LENGTH;
    // Place XML-special chars and an illegal XML 1.0 control char '\u0001' in the retained prefix,
    // and align a UTF-16 surrogate pair across the truncation boundary [maxLen - 1, maxLen].
    String prefix = "err <a & b> \u0001 ";
    String rawMsg = prefix + "x".repeat(maxLen - 1 - prefix.length()) + "\uD83D\uDE00overflow";
    DebugInfo debugInfo = DebugInfo.newBuilder().setErrorMessage(rawMsg).build();

    Result updatedResult =
        CompatibilityReportMerger.insertUnexecutedModulesIntoResult(
            Result.getDefaultInstance(),
            ImmutableList.of(TradefedResultBundle.ModuleInfo.of("arm64-v8a", "Module1")),
            debugInfo);

    String escapedMsg = updatedResult.getModuleInfo(0).getReason().getMsg();
    assertThat(escapedMsg).startsWith("err &lt;a &amp; b&gt; \uFFFD ");
    // '<' (+3), '&' (+4), '>' (+3) expand by 10 chars after truncating the split high surrogate.
    assertThat(escapedMsg).hasLength(maxLen - 1 + 10);
    assertThat(escapedMsg).endsWith("x");
    assertThat(escapedMsg).doesNotContain("overflow");
    assertThat(escapedMsg).doesNotContain("\uD83D");
    assertThat(escapedMsg).doesNotContain("\u0001");
  }

  @Test
  public void parseResultBundles_harnessRuntimeException_insertsUnexecutedModules()
      throws Exception {
    String xmlContent =
        "<?xml version='1.0' encoding='UTF-8' standalone='no' ?>\n"
            + "<Result start=\"1678951330449\" end=\"1678951395733\">\n"
            + "  <Summary pass=\"0\" failed=\"0\" warning=\"0\" modules_done=\"0\""
            + " modules_total=\"0\" />\n"
            + "</Result>";
    Path xmlReportFile = Files.createTempFile("empty_cts_test_result", ".xml");
    xmlReportFile.toFile().deleteOnExit();
    Files.writeString(xmlReportFile, xmlContent);

    TestRecord testRecord =
        TestRecord.newBuilder()
            .setDebugInfo(
                DebugInfo.newBuilder()
                    .setErrorMessage(
                        "com.android.tradefed.error.HarnessRuntimeException[OPTION_CONFIGURATION_ERROR]")
                    .setTrace(
                        "com.android.tradefed.error.HarnessRuntimeException: Failed to parse"
                            + " options"))
            .build();
    Path testRecordFile = Files.createTempFile("test_record", ".pb");
    testRecordFile.toFile().deleteOnExit();
    try (OutputStream outputStream = Files.newOutputStream(testRecordFile)) {
      testRecord.writeDelimitedTo(outputStream);
    }

    List<ParseResult> res =
        reportMerger.parseResultBundles(
            ImmutableList.of(
                TradefedResultBundle.of(
                    xmlReportFile,
                    Optional.of(testRecordFile),
                    ImmutableList.of(
                        TradefedResultBundle.ModuleInfo.of("arm64-v8a", "Module1"),
                        TradefedResultBundle.ModuleInfo.of("armeabi-v7a", "Module2")))));

    assertThat(res).hasSize(1);
    assertThat(res.get(0).report()).isPresent();
    Result report = res.get(0).report().get();
    Reason expectedReason =
        Reason.newBuilder()
            .setMsg(
                "com.android.tradefed.error.HarnessRuntimeException[OPTION_CONFIGURATION_ERROR]")
            .build();
    assertThat(report.getModuleInfoList())
        .containsExactly(
            Module.newBuilder()
                .setName("Module1")
                .setAbi("arm64-v8a")
                .setRuntimeMillis(0L)
                .setDone(false)
                .setPassed(0)
                .setTotalTests(0)
                .setReason(expectedReason)
                .build(),
            Module.newBuilder()
                .setName("Module2")
                .setAbi("armeabi-v7a")
                .setRuntimeMillis(0L)
                .setDone(false)
                .setPassed(0)
                .setTotalTests(0)
                .setReason(expectedReason)
                .build())
        .inOrder();
    assertThat(report.getSummary().getModulesDone()).isEqualTo(0);
    assertThat(report.getSummary().getModulesTotal()).isEqualTo(2);
  }

  @Test
  public void parseResultBundles_deviceUnresponsiveException_insertsUnexecutedModules()
      throws Exception {
    String xmlContent =
        "<?xml version='1.0' encoding='UTF-8' standalone='no' ?>\n"
            + "<Result start=\"1678951330449\" end=\"1678951395733\">\n"
            + "  <Summary pass=\"0\" failed=\"0\" warning=\"0\" modules_done=\"0\""
            + " modules_total=\"0\" />\n"
            + "</Result>";
    Path xmlReportFile = Files.createTempFile("empty_cts_test_result", ".xml");
    xmlReportFile.toFile().deleteOnExit();
    Files.writeString(xmlReportFile, xmlContent);

    TestRecord testRecord =
        TestRecord.newBuilder()
            .setDebugInfo(
                DebugInfo.newBuilder()
                    .setErrorMessage(
                        "com.android.tradefed.device.DeviceUnresponsiveException: Device"
                            + " 4B182JEBF04342 is online but unresponsive")
                    .setTrace(
                        "com.android.tradefed.device.DeviceUnresponsiveException: Device"
                            + " 4B182JEBF04342 is online but unresponsive\n"
                            + "\tat com.android.tradefed.device.TestDevice.waitForDeviceOnline"))
            .build();
    Path testRecordFile = Files.createTempFile("test_record", ".pb");
    testRecordFile.toFile().deleteOnExit();
    try (OutputStream outputStream = Files.newOutputStream(testRecordFile)) {
      testRecord.writeDelimitedTo(outputStream);
    }

    List<ParseResult> res =
        reportMerger.parseResultBundles(
            ImmutableList.of(
                TradefedResultBundle.of(
                    xmlReportFile,
                    Optional.of(testRecordFile),
                    ImmutableList.of(
                        TradefedResultBundle.ModuleInfo.of("arm64-v8a", "Module1"),
                        TradefedResultBundle.ModuleInfo.of("armeabi-v7a", "Module2")))));

    assertThat(res).hasSize(1);
    assertThat(res.get(0).report()).isPresent();
    Result report = res.get(0).report().get();
    Reason expectedReason =
        Reason.newBuilder()
            .setMsg(
                "com.android.tradefed.device.DeviceUnresponsiveException: Device"
                    + " 4B182JEBF04342 is online but unresponsive")
            .build();
    assertThat(report.getModuleInfoList())
        .containsExactly(
            Module.newBuilder()
                .setName("Module1")
                .setAbi("arm64-v8a")
                .setRuntimeMillis(0L)
                .setDone(false)
                .setPassed(0)
                .setTotalTests(0)
                .setReason(expectedReason)
                .build(),
            Module.newBuilder()
                .setName("Module2")
                .setAbi("armeabi-v7a")
                .setRuntimeMillis(0L)
                .setDone(false)
                .setPassed(0)
                .setTotalTests(0)
                .setReason(expectedReason)
                .build())
        .inOrder();
    assertThat(report.getSummary().getModulesDone()).isEqualTo(0);
    assertThat(report.getSummary().getModulesTotal()).isEqualTo(2);
  }

  @Test
  public void parseResultBundles_deviceRuntimeException_insertsUnexecutedModules()
      throws Exception {
    String xmlContent =
        "<?xml version='1.0' encoding='UTF-8' standalone='no' ?>\n"
            + "<Result start=\"1678951330449\" end=\"1678951395733\">\n"
            + "  <Summary pass=\"0\" failed=\"0\" warning=\"0\" modules_done=\"0\""
            + " modules_total=\"0\" />\n"
            + "</Result>";
    Path xmlReportFile = Files.createTempFile("empty_cts_test_result", ".xml");
    xmlReportFile.toFile().deleteOnExit();
    Files.writeString(xmlReportFile, xmlContent);

    TestRecord testRecord =
        TestRecord.newBuilder()
            .setDebugInfo(
                DebugInfo.newBuilder()
                    .setErrorMessage(
                        "com.android.tradefed.device.DeviceRuntimeException: 'adb -s"
                            + " 4B182JEBF04342 shell pm list users' failed: 'adb: device"
                            + " 4B182JEBF04342 not found'")
                    .setTrace(
                        "com.android.tradefed.device.DeviceRuntimeException: 'adb -s 4B182JEBF04342"
                            + " shell pm list users' failed: 'adb: device 4B182JEBF04342 not"
                            + " found'\n"
                            + "\tat com.android.tradefed.device.TestDevice.tokenizeListUserPostT\n"
                            + "\tat com.android.tradefed.device.TestDevice.listUsers\n"
                            + "\tat com.android.compatibility.common.tradefed.targetprep.DeviceInfoCollector.setUp"))
            .build();
    Path testRecordFile = Files.createTempFile("test_record", ".pb");
    testRecordFile.toFile().deleteOnExit();
    try (OutputStream outputStream = Files.newOutputStream(testRecordFile)) {
      testRecord.writeDelimitedTo(outputStream);
    }

    List<ParseResult> res =
        reportMerger.parseResultBundles(
            ImmutableList.of(
                TradefedResultBundle.of(
                    xmlReportFile,
                    Optional.of(testRecordFile),
                    ImmutableList.of(
                        TradefedResultBundle.ModuleInfo.of("arm64-v8a", "Module1"),
                        TradefedResultBundle.ModuleInfo.of("armeabi-v7a", "Module2")))));

    assertThat(res).hasSize(1);
    assertThat(res.get(0).report()).isPresent();
    Result report = res.get(0).report().get();
    Reason expectedReason =
        Reason.newBuilder()
            .setMsg(
                "com.android.tradefed.device.DeviceRuntimeException: 'adb -s"
                    + " 4B182JEBF04342 shell pm list users' failed: 'adb: device"
                    + " 4B182JEBF04342 not found'")
            .build();
    assertThat(report.getModuleInfoList())
        .containsExactly(
            Module.newBuilder()
                .setName("Module1")
                .setAbi("arm64-v8a")
                .setRuntimeMillis(0L)
                .setDone(false)
                .setPassed(0)
                .setTotalTests(0)
                .setReason(expectedReason)
                .build(),
            Module.newBuilder()
                .setName("Module2")
                .setAbi("armeabi-v7a")
                .setRuntimeMillis(0L)
                .setDone(false)
                .setPassed(0)
                .setTotalTests(0)
                .setReason(expectedReason)
                .build())
        .inOrder();
    assertThat(report.getSummary().getModulesDone()).isEqualTo(0);
    assertThat(report.getSummary().getModulesTotal()).isEqualTo(2);
  }

  @Test
  public void mergeResultBundles_singleBundleFatalError_rendersReasonAndIncompleteModulesHtml()
      throws Exception {
    Path inputDir = temporaryFolder.newFolder("single_bundle_input").toPath();
    Path xmlReportFile = inputDir.resolve("test_result.xml");
    Files.writeString(
        xmlReportFile,
        "<?xml version='1.0' encoding='UTF-8' standalone='no' ?>\n"
            + "<Result start=\"1678951330449\" end=\"1678951395733\" devices=\"test-device\">\n"
            + "  <Build build_fingerprint=\""
            + DEVICE_BUILD_FINGERPRINT
            + "\" />\n"
            + "  <Summary pass=\"0\" failed=\"0\" warning=\"0\" modules_done=\"0\""
            + " modules_total=\"0\" />\n"
            + "</Result>");

    TestRecord testRecord =
        TestRecord.newBuilder()
            .setDebugInfo(
                DebugInfo.newBuilder()
                    .setErrorMessage(
                        """
                        DeviceNotAvailableException: adb "<err>" & \u0001 disconnected
                        \tdetails
                        """)
                    .setDebugInfoContext(
                        DebugInfoContext.newBuilder()
                            .setErrorName("DEVICE_UNAVAILABLE")
                            .setErrorCode(520750L)))
            .build();
    Path testRecordFile = inputDir.resolve("test_record.pb");
    try (OutputStream outputStream = Files.newOutputStream(testRecordFile)) {
      testRecord.writeDelimitedTo(outputStream);
    }

    // Single-bundle merge hits the reports.size() == 1 fast path in mergeReports().
    ParseResult merged =
        reportMerger.mergeResultBundles(
            ImmutableList.of(
                TradefedResultBundle.of(
                    xmlReportFile,
                    Optional.of(testRecordFile),
                    ImmutableList.of(
                        TradefedResultBundle.ModuleInfo.of(
                            "arm64-v8a", "MctsMediaMiscTestCases")))),
            /* skipDeviceInfo= */ false);

    assertThat(merged.report()).isPresent();
    Result mergedReport = merged.report().get();
    assertThat(mergedReport.getSummary())
        .isEqualTo(
            Summary.newBuilder()
                .setPassed(0)
                .setFailed(0)
                .setWarning(0)
                .setModulesDone(0)
                .setModulesTotal(1)
                .build());

    Path outputDir = temporaryFolder.newFolder("single_bundle_output").toPath();
    CompatibilityReportCreator reportCreator =
        new CompatibilityReportCreator(
            new LocalFileUtil(), mock(TestRecordWriter.class), new SystemUtil(), Clock.systemUTC());
    reportCreator.createReport(
        mergedReport,
        mergedReport,
        outputDir,
        /* testRecord= */ null,
        /* includeHtmlInZip= */ false,
        /* testPlan= */ "cts",
        /* testReportProperties= */ ImmutableMap.of(),
        /* extraFilesOrDirsToZip= */ ImmutableList.of());

    Path generatedXml = outputDir.resolve(CompatibilityReportCreator.TEST_RESULT_FILE_NAME);
    String xmlText = Files.readString(generatedXml);
    assertThat(xmlText).contains("runtime=\"0\"");
    assertThat(xmlText).contains("done=\"false\"");
    assertThat(xmlText).contains("pass=\"0\"");
    assertThat(xmlText).contains("total_tests=\"0\"");
    assertThat(xmlText).contains("modules_done=\"0\"");
    assertThat(xmlText).contains("modules_total=\"1\"");
    assertThat(xmlText).contains("error_name=\"DEVICE_UNAVAILABLE\"");
    assertThat(xmlText).contains("error_code=\"520750\"");

    // Verify generated XML is well-formed XML 1.0 and round-trips cleanly.
    Result reparsed = reportParser.parse(generatedXml, /* shallow= */ false).orElseThrow();
    assertThat(reparsed.getSummary().getModulesDone()).isEqualTo(0);
    assertThat(reparsed.getSummary().getModulesTotal()).isEqualTo(1);
    Module reparsedModule = reparsed.getModuleInfo(0);
    assertThat(reparsedModule.getRuntimeMillis()).isEqualTo(0L);
    assertThat(reparsedModule.getDone()).isFalse();
    assertThat(reparsedModule.getPassed()).isEqualTo(0);
    assertThat(reparsedModule.getTotalTests()).isEqualTo(0);
    assertThat(reparsedModule.getReason())
        .isEqualTo(
            Reason.newBuilder()
                .setMsg(
                    "DeviceNotAvailableException: adb \"&lt;err&gt;\" &amp; \uFFFD disconnected\n"
                        + "\tdetails")
                .setErrorName("DEVICE_UNAVAILABLE")
                .setErrorCode("520750")
                .build());

    // Verify XSLT HTML reports render the reason and the Incomplete Modules table.
    String htmlReport =
        Files.readString(outputDir.resolve(CompatibilityReportCreator.HTML_REPORT_NAME));
    assertThat(htmlReport).contains("DeviceNotAvailableException");
    String failureHtmlReport =
        Files.readString(outputDir.resolve(CompatibilityReportCreator.FAILURE_REPORT_NAME));
    assertThat(failureHtmlReport).contains("Incomplete Modules");
    assertThat(failureHtmlReport).contains("MctsMediaMiscTestCases");
  }

  @Test
  public void mergeResultBundles_executedAndFatalErrorBundles_preservesReasonAndSummary()
      throws Exception {
    Path inputDir = temporaryFolder.newFolder("multi_bundle_input").toPath();
    Path executedXml = inputDir.resolve("executed_test_result.xml");
    Files.writeString(
        executedXml,
        "<?xml version='1.0' encoding='UTF-8' standalone='no' ?>\n"
            + "<Result start=\"1678951330449\" end=\"1678951395733\">\n"
            + "  <Build build_fingerprint=\""
            + DEVICE_BUILD_FINGERPRINT
            + "\" />\n"
            + "  <Summary pass=\"2\" failed=\"0\" warning=\"0\" modules_done=\"1\""
            + " modules_total=\"1\" />\n"
            + "  <Module name=\"ExecutedModule\" abi=\"arm64-v8a\" runtime=\"1234\" done=\"true\""
            + " pass=\"2\" total_tests=\"2\">\n"
            + "    <TestCase name=\"android.cts.SampleTest\">\n"
            + "      <Test result=\"pass\" name=\"testOne\" />\n"
            + "      <Test result=\"pass\" name=\"testTwo\" />\n"
            + "    </TestCase>\n"
            + "  </Module>\n"
            + "</Result>");

    Path abortedXml = inputDir.resolve("aborted_test_result.xml");
    Files.writeString(
        abortedXml,
        "<?xml version='1.0' encoding='UTF-8' standalone='no' ?>\n"
            + "<Result start=\"1678951396000\" end=\"1678951399000\">\n"
            + "  <Build build_fingerprint=\""
            + DEVICE_BUILD_FINGERPRINT
            + "\" />\n"
            + "  <Summary pass=\"0\" failed=\"0\" warning=\"0\" modules_done=\"0\""
            + " modules_total=\"0\" />\n"
            + "</Result>");
    TestRecord abortedRecord =
        TestRecord.newBuilder()
            .setDebugInfo(
                DebugInfo.newBuilder()
                    .setErrorMessage("Device 49301JEBF1BA1O not found")
                    .setTrace("com.android.tradefed.device.DeviceNotAvailableException")
                    .setDebugInfoContext(
                        DebugInfoContext.newBuilder()
                            .setErrorName("DEVICE_UNAVAILABLE")
                            .setErrorCode(520750L)))
            .build();
    Path abortedRecordFile = inputDir.resolve("aborted_test_record.pb");
    try (OutputStream outputStream = Files.newOutputStream(abortedRecordFile)) {
      abortedRecord.writeDelimitedTo(outputStream);
    }

    ParseResult merged =
        reportMerger.mergeResultBundles(
            ImmutableList.of(
                TradefedResultBundle.of(
                    executedXml, /* testRecordFile= */ Optional.empty(), ImmutableList.of()),
                TradefedResultBundle.of(
                    abortedXml,
                    Optional.of(abortedRecordFile),
                    ImmutableList.of(
                        TradefedResultBundle.ModuleInfo.of("arm64-v8a", "AbortedModule")))),
            /* skipDeviceInfo= */ false);

    assertThat(merged.report()).isPresent();
    Result mergedReport = merged.report().get();
    assertThat(mergedReport.getSummary())
        .isEqualTo(
            Summary.newBuilder()
                .setPassed(2)
                .setFailed(0)
                .setWarning(0)
                .setModulesDone(1)
                .setModulesTotal(2)
                .build());
    assertThat(mergedReport.getModuleInfoCount()).isEqualTo(2);
    assertThat(mergedReport.getModuleInfo(0).getName()).isEqualTo("ExecutedModule");
    assertThat(mergedReport.getModuleInfo(0).getDone()).isTrue();
    assertThat(mergedReport.getModuleInfo(1))
        .isEqualTo(
            Module.newBuilder()
                .setName("AbortedModule")
                .setAbi("arm64-v8a")
                .setRuntimeMillis(0L)
                .setDone(false)
                .setPassed(0)
                .setTotalTests(0)
                .setReason(
                    Reason.newBuilder()
                        .setMsg("Device 49301JEBF1BA1O not found")
                        .setErrorName("DEVICE_UNAVAILABLE")
                        .setErrorCode("520750")
                        .build())
                .build());
  }

  @Test
  public void mergeReports_preservesIsNonTfModule() throws Exception {
    Result report1 =
        Result.newBuilder()
            .addModuleInfo(
                Module.newBuilder()
                    .setName("MoblyWithAbi")
                    .setAbi("arm64-v8a")
                    .setIsNonTfModule(true)
                    .setDone(false))
            .addModuleInfo(
                Module.newBuilder().setName("TfModule").setAbi("arm64-v8a").setDone(false))
            .build();
    Result report2 =
        Result.newBuilder()
            .addModuleInfo(
                Module.newBuilder().setName("MoblyWithAbi").setAbi("arm64-v8a").setDone(true))
            .addModuleInfo(
                Module.newBuilder().setName("TfModule").setAbi("arm64-v8a").setDone(true))
            .build();

    Optional<Result> merged =
        reportMerger.mergeReports(
            ImmutableList.of(report1, report2),
            /* validateReports= */ false,
            /* skipDeviceInfo= */ true);

    assertThat(merged).isPresent();
    assertThat(merged.get().getModuleInfoList()).hasSize(2);
    Module mergedMobly = merged.get().getModuleInfo(0);
    assertThat(mergedMobly.getName()).isEqualTo("MoblyWithAbi");
    assertThat(mergedMobly.getIsNonTfModule()).isTrue();
    Module mergedTf = merged.get().getModuleInfo(1);
    assertThat(mergedTf.getName()).isEqualTo("TfModule");
    assertThat(mergedTf.hasIsNonTfModule()).isFalse();
  }
}
