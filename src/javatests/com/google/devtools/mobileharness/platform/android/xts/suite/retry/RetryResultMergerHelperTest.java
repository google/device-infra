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

import com.google.common.collect.ImmutableList;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Attribute;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.BuildInfo;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Metric;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Module;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Reason;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Run;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.RunHistory;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Summary;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.TestCase;
import com.google.devtools.mobileharness.infra.ats.console.result.xml.XmlConstants;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

@RunWith(JUnit4.class)
public final class RetryResultMergerHelperTest {

  private static final Metric CACHED_METRIC =
      Metric.newBuilder().setKey(XmlConstants.METRIC_CACHED_KEY).setContent("true").build();
  private static final ImmutableList<String> NO_MODULES = ImmutableList.of();

  @Test
  public void markTestsCached_tagsAllTestsIdempotentlyWithoutMutatingMetadata() {
    Result input =
        Result.newBuilder()
            .setSummary(Summary.newBuilder().setPassed(2).setModulesDone(1).setModulesTotal(1))
            .addModuleInfo(
                tfModule("CtsModA", /* done= */ true)
                    .addTestCase(
                        testCase(
                            "FooTest",
                            test("testUncached", "pass"),
                            test("testAlreadyCached", "pass", CACHED_METRIC))))
            .build();

    Result cached = RetryResultMergerHelper.markTestsCached(input);

    assertThat(cached.getIsRetryResult()).isFalse();
    assertThat(cached.hasRunHistory()).isFalse();
    TestCase mergedCase = cached.getModuleInfo(0).getTestCase(0);
    assertThat(mergedCase.getTest(0).getMetricList()).containsExactly(CACHED_METRIC);
    assertThat(mergedCase.getTest(1).getMetricList()).containsExactly(CACHED_METRIC);
  }

  @Test
  public void mergeBaselineAndDelta_perTestMerge_deltaWinsAndPreservesBaselineTests() {
    Result baseline =
        Result.newBuilder()
            .addModuleInfo(
                tfModule("CtsConflict", /* done= */ true)
                    .addTestCase(
                        testCase(
                            "FooTest", test("t1", "pass"), test("t2", "fail"), test("t3", "fail"))))
            .addModuleInfo(
                tfModule("CtsStillInterrupted", /* done= */ false)
                    .setRuntimeMillis(100L)
                    .addTestCase(testCase("CaseA", test("t1", "pass"))))
            .addModuleInfo(
                tfModule("CtsNowDone", /* done= */ false)
                    .setRuntimeMillis(80L)
                    .addTestCase(testCase("CaseB", test("t1", "pass"))))
            .build();
    Result delta =
        Result.newBuilder()
            .addModuleInfo(
                tfModule("CtsConflict", /* done= */ true)
                    .addTestCase(testCase("FooTest", test("t2", "pass"), test("t4", "pass")))
                    .addTestCase(testCase("BarTest", test("t5", "fail"))))
            .addModuleInfo(
                tfModule("CtsStillInterrupted", /* done= */ false)
                    .setRuntimeMillis(50L)
                    .addTestCase(testCase("CaseA", test("t2", "pass"))))
            .addModuleInfo(
                tfModule("CtsNowDone", /* done= */ true)
                    .setRuntimeMillis(20L)
                    .addTestCase(testCase("CaseB", test("t2", "pass"))))
            .build();

    Result merged = RetryResultMergerHelper.mergeBaselineAndDelta(baseline, delta, NO_MODULES);

    Module conflict = merged.getModuleInfo(0);
    assertThat(conflict.getDone()).isTrue();
    assertThat(conflict.getPassed()).isEqualTo(3);
    assertThat(conflict.getFailedTests()).isEqualTo(2);
    assertThat(conflict.getTotalTests()).isEqualTo(5);
    assertThat(conflict.getTestCase(0).getTestList())
        .containsExactly(
            test("t1", "pass", CACHED_METRIC),
            test("t2", "pass"),
            test("t3", "fail", CACHED_METRIC),
            test("t4", "pass"))
        .inOrder();
    assertThat(conflict.getTestCase(1).getName()).isEqualTo("BarTest");

    Module stillInterrupted = merged.getModuleInfo(1);
    assertThat(stillInterrupted.getDone()).isFalse();
    assertThat(stillInterrupted.getRuntimeMillis()).isEqualTo(150L);
    assertThat(stillInterrupted.getTestCase(0).getTestList())
        .containsExactly(test("t1", "pass", CACHED_METRIC), test("t2", "pass"))
        .inOrder();

    Module nowDone = merged.getModuleInfo(2);
    assertThat(nowDone.getDone()).isTrue();
    assertThat(nowDone.getRuntimeMillis()).isEqualTo(100L);
    assertThat(nowDone.getTestCase(0).getTestList())
        .containsExactly(test("t1", "pass", CACHED_METRIC), test("t2", "pass"))
        .inOrder();

    assertThat(merged.getSummary())
        .isEqualTo(
            Summary.newBuilder()
                .setPassed(7)
                .setFailed(2)
                .setWarning(0)
                .setModulesDone(2)
                .setModulesTotal(3)
                .build());
  }

  @Test
  public void mergeBaselineAndDelta_replacesOnlyFinishedFullyRetriedModules() {
    Result.Builder baseline = Result.newBuilder();
    for (String name : ImmutableList.of("CtsFull", "CtsFullKilled", "CtsFullEmpty", "CtsPartial")) {
      baseline.addModuleInfo(
          tfModule(name, /* done= */ true)
              .addTestCase(testCase("FooTest", test("initializationError", "fail"))));
    }
    TestCase retried = testCase("FooTest", test("t1", "pass"));
    Result delta =
        Result.newBuilder()
            .addModuleInfo(tfModule("CtsFull", /* done= */ true).addTestCase(retried))
            .addModuleInfo(tfModule("CtsFullKilled", /* done= */ false).addTestCase(retried))
            .addModuleInfo(tfModule("CtsFullEmpty", /* done= */ true))
            .addModuleInfo(tfModule("CtsPartial", /* done= */ true).addTestCase(retried))
            .build();

    Result merged =
        RetryResultMergerHelper.mergeBaselineAndDelta(
            baseline.build(),
            delta,
            ImmutableList.of(
                "arm64-v8a CtsFull", "arm64-v8a CtsFullKilled", "arm64-v8a CtsFullEmpty"));

    ReportProto.Test staleFailure = test("initializationError", "fail", CACHED_METRIC);
    assertThat(merged.getModuleInfo(0)).isEqualTo(delta.getModuleInfo(0));
    assertThat(merged.getModuleInfo(1).getTestCase(0).getTestList()).contains(staleFailure);
    assertThat(merged.getModuleInfo(2).getTestCase(0).getTestList()).contains(staleFailure);
    assertThat(merged.getModuleInfo(3).getTestCase(0).getTestList()).contains(staleFailure);
  }

  @Test
  public void mergeBaselineAndDelta_retainsNewlyPlannedUnexecutedModuleFromDelta() {
    Result baseline =
        Result.newBuilder()
            .addModuleInfo(
                tfModule("CtsStaticMod", /* done= */ true)
                    .setPassed(1)
                    .setTotalTests(1)
                    .addTestCase(testCase("StaticTest", test("t1", "pass"))))
            .build();
    Result delta =
        Result.newBuilder()
            .addModuleInfo(tfModule("CtsMctsMod", /* done= */ false).setTotalTests(0))
            .build();

    Result merged = RetryResultMergerHelper.mergeBaselineAndDelta(baseline, delta, NO_MODULES);

    assertThat(merged.getModuleInfoList().stream().map(Module::getName))
        .containsExactly("CtsStaticMod", "CtsMctsMod")
        .inOrder();
    assertThat(merged.getSummary())
        .isEqualTo(
            Summary.newBuilder()
                .setPassed(1)
                .setFailed(0)
                .setWarning(0)
                .setModulesDone(1)
                .setModulesTotal(2)
                .build());
  }

  @Test
  public void mergeBaselineAndDelta_emptyIncompleteDelta_handlesDoneAndIncompleteBaselineModules() {
    Reason baselineReason = Reason.newBuilder().setMsg("session 1 killed").build();
    Reason retryReason = Reason.newBuilder().setMsg("TargetSetupError in retry").build();
    Result baseline =
        Result.newBuilder()
            .addModuleInfo(
                tfModule("CtsDoneMod", /* done= */ true)
                    .setRuntimeMillis(200L)
                    .setPassed(1)
                    .setFailedTests(1)
                    .setTotalTests(2)
                    .addTestCase(testCase("FooTest", test("t1", "pass"), test("t2", "fail"))))
            .addModuleInfo(
                tfModule("CtsIncompleteNoRetryReason", /* done= */ false)
                    .setRuntimeMillis(120L)
                    .setPrepTimeMillis(30L)
                    .setTeardownTimeMillis(20L)
                    .setReason(baselineReason)
                    .setPassed(1)
                    .setTotalTests(1)
                    .addTestCase(testCase("FooTest", test("t1", "pass"))))
            .addModuleInfo(
                tfModule("CtsIncompleteWithRetryReason", /* done= */ false)
                    .setReason(baselineReason)
                    .setPassed(1)
                    .setTotalTests(1)
                    .addTestCase(testCase("FooTest", test("t1", "pass"))))
            .build();
    Result delta =
        Result.newBuilder()
            .addModuleInfo(
                tfModule("CtsDoneMod", /* done= */ false).setTotalTests(0).setReason(retryReason))
            .addModuleInfo(
                tfModule("CtsIncompleteNoRetryReason", /* done= */ false).setTotalTests(0))
            .addModuleInfo(
                tfModule("CtsIncompleteWithRetryReason", /* done= */ false)
                    .setTotalTests(0)
                    .setReason(retryReason))
            .build();

    Result merged = RetryResultMergerHelper.mergeBaselineAndDelta(baseline, delta, NO_MODULES);

    // Done baseline module is never downgraded by an empty incomplete delta.
    Module doneMod = merged.getModuleInfo(0);
    assertThat(doneMod.getDone()).isTrue();
    assertThat(doneMod.hasReason()).isFalse();
    assertThat(doneMod.getRuntimeMillis()).isEqualTo(200L);
    assertThat(doneMod.getTestCase(0).getTestList())
        .containsExactly(test("t1", "pass", CACHED_METRIC), test("t2", "fail", CACHED_METRIC))
        .inOrder();

    // Incomplete baseline + unexecuted delta without reason preserves baseline metadata.
    Module preservedIncomplete = merged.getModuleInfo(1);
    assertThat(preservedIncomplete.getDone()).isFalse();
    assertThat(preservedIncomplete.getReason()).isEqualTo(baselineReason);
    assertThat(preservedIncomplete.getRuntimeMillis()).isEqualTo(120L);
    assertThat(preservedIncomplete.getPrepTimeMillis()).isEqualTo(30L);
    assertThat(preservedIncomplete.getTeardownTimeMillis()).isEqualTo(20L);
    assertThat(preservedIncomplete.getTestCase(0).getTest(0).getMetricList())
        .containsExactly(CACHED_METRIC);

    // Incomplete baseline + empty delta with fresh reason updates reason and caches tests.
    Module updatedIncomplete = merged.getModuleInfo(2);
    assertThat(updatedIncomplete.getDone()).isFalse();
    assertThat(updatedIncomplete.getReason()).isEqualTo(retryReason);
    assertThat(updatedIncomplete.getTestCase(0).getTest(0).getMetricList())
        .containsExactly(CACHED_METRIC);
  }

  @Test
  public void mergeBaselineAndDelta_partialDeltaOnDoneModules_handlesTfAndAbiLessNonTf() {
    Reason interrupted = Reason.newBuilder().setMsg("device disconnected").build();
    Result baseline =
        Result.newBuilder()
            .addModuleInfo(
                tfModule("CtsTfMod", /* done= */ true)
                    .setIsNonTfModule(false)
                    .addTestCase(
                        testCase(
                            "FooTest", test("t1", "pass"), test("t2", "fail"), test("t3", "fail"))))
            .addModuleInfo(
                Module.newBuilder()
                    .setName("MoblyMod")
                    .setIsNonTfModule(true)
                    .setDone(true)
                    .addTestCase(testCase("MoblyCase", test("t1", "pass"), test("t2", "fail"))))
            .build();
    Result delta =
        Result.newBuilder()
            .addModuleInfo(
                tfModule("CtsTfMod", /* done= */ false)
                    .setIsNonTfModule(false)
                    .setReason(interrupted)
                    .addTestCase(testCase("FooTest", test("t2", "pass"))))
            .addModuleInfo(
                Module.newBuilder()
                    .setName("MoblyMod")
                    .setDone(false)
                    .setReason(interrupted)
                    .addTestCase(testCase("MoblyCase", test("t2", "pass"))))
            .build();

    Result merged = RetryResultMergerHelper.mergeBaselineAndDelta(baseline, delta, NO_MODULES);

    Module tfMod = merged.getModuleInfo(0);
    assertThat(tfMod.getDone()).isFalse();
    assertThat(tfMod.getIsNonTfModule()).isFalse();
    assertThat(tfMod.getReason()).isEqualTo(interrupted);
    assertThat(tfMod.getPassed()).isEqualTo(2);
    assertThat(tfMod.getFailedTests()).isEqualTo(1);

    Module moblyMod = merged.getModuleInfo(1);
    assertThat(moblyMod.hasAbi()).isFalse();
    assertThat(moblyMod.getIsNonTfModule()).isTrue();
    assertThat(moblyMod.getDone()).isTrue();
    assertThat(moblyMod.hasReason()).isFalse();
    assertThat(moblyMod.getPassed()).isEqualTo(2);
    assertThat(moblyMod.getFailedTests()).isEqualTo(0);
  }

  @Test
  public void mergeBaselineAndDelta_summaryExcludesModuleCheckersAndSkippedModules() {
    Result baseline =
        Result.newBuilder()
            .addModuleInfo(
                tfModule("PreModuleChecker_Storage", /* done= */ true)
                    .setPassed(1)
                    .setTotalTests(1))
            .addModuleInfo(
                tfModule("CtsSkipped", /* done= */ false).setFailedTests(1).setTotalTests(1))
            .addModuleInfo(
                tfModule("CtsDone", /* done= */ true)
                    .setPassed(2)
                    .setFailedTests(1)
                    .setTotalTests(3))
            .build();
    Result delta =
        Result.newBuilder()
            .addModuleInfo(tfModule("CtsSkipped", /* done= */ true).setSkipped(true))
            .addModuleInfo(
                tfModule("CtsIncomplete", /* done= */ false)
                    .setPassed(1)
                    .setWarningTests(1)
                    .setTotalTests(2))
            .addModuleInfo(
                tfModule("PostModuleChecker_Battery", /* done= */ true)
                    .setPassed(1)
                    .setTotalTests(1))
            .build();

    Result merged = RetryResultMergerHelper.mergeBaselineAndDelta(baseline, delta, NO_MODULES);

    assertThat(merged.getSummary())
        .isEqualTo(
            Summary.newBuilder()
                .setPassed(3)
                .setFailed(1)
                .setWarning(1)
                .setModulesDone(1)
                .setModulesTotal(2)
                .build());
  }

  @Test
  public void mergeBaselineAndDelta_mergesRunHistoryBuildInfoFiltersAndPartialAttributes() {
    Run priorRun =
        Run.newBuilder()
            .setStartTimeMillis(1000L)
            .setEndTimeMillis(2000L)
            .setPassedTests(5)
            .setFailedTests(1)
            .setWarningTests(0)
            .setCommandLineArgs("cts -m CtsModA")
            .setHostName("host-0")
            .build();
    Result baseline =
        Result.newBuilder()
            .setBuild(
                BuildInfo.newBuilder()
                    .setBuildFingerprint("fp-base")
                    .addAttribute(attr("adb_version", "1.0"))
                    .addAttribute(attr("system_img_info", "old")))
            .setRunHistory(RunHistory.newBuilder().addRun(priorRun))
            .setSummary(
                Summary.newBuilder()
                    .setPassed(6)
                    .setFailed(1)
                    .setWarning(0)
                    .setModulesDone(1)
                    .setModulesTotal(1))
            .addAttribute(attr(XmlConstants.START_TIME_ATTR, "3000"))
            .addAttribute(attr(XmlConstants.END_TIME_ATTR, "4000"))
            .addAttribute(attr(XmlConstants.DEVICES_ATTR, "serial1"))
            .addAttribute(attr(XmlConstants.HOST_NAME_ATTR, "host-1"))
            .addAttribute(attr(XmlConstants.SUITE_NAME_ATTR, "CTS"))
            .addAttribute(attr(XmlConstants.SUITE_PLAN_ATTR, "cts"))
            .addAttribute(attr(XmlConstants.COMMAND_LINE_ARGS, "cts -m CtsModA"))
            .addModuleFilter("CtsModA")
            .addIncludeFilter("arm64-v8a CtsModA")
            .addModuleInfo(
                tfModule("CtsModA", /* done= */ true)
                    .addTestCase(testCase("FooTest", test("tFail", "fail"))))
            .build();
    Result delta =
        Result.newBuilder()
            .setBuild(
                BuildInfo.newBuilder()
                    .addAttribute(attr("system_img_info", "new"))
                    .addAttribute(attr("custom_key", "val")))
            .addAttribute(attr(XmlConstants.START_TIME_ATTR, "5000"))
            .addAttribute(attr(XmlConstants.END_TIME_ATTR, "6000"))
            .addAttribute(attr(XmlConstants.DEVICES_ATTR, ""))
            .addAttribute(attr(XmlConstants.HOST_NAME_ATTR, "host-2"))
            .addAttribute(
                attr(
                    XmlConstants.COMMAND_LINE_ARGS,
                    "cts --incremental-proto-result:store-dir /old/store"))
            .addModuleInfo(
                tfModule("CtsModA", /* done= */ true)
                    .addTestCase(testCase("FooTest", test("tFail", "pass"))))
            .build();

    Result merged = RetryResultMergerHelper.mergeBaselineAndDelta(baseline, delta, NO_MODULES);

    assertThat(merged.getIsRetryResult()).isTrue();
    assertThat(merged.getModuleFilterList()).containsExactly("CtsModA");
    assertThat(merged.getIncludeFilterList()).containsExactly("arm64-v8a CtsModA");
    assertThat(merged.getBuild().getBuildFingerprint()).isEqualTo("fp-base");
    assertThat(merged.getBuild().getAttributeList())
        .containsExactly(
            attr("adb_version", "1.0"), attr("system_img_info", "new"), attr("custom_key", "val"))
        .inOrder();
    assertThat(merged.getAttributeList())
        .containsExactly(
            attr(XmlConstants.START_TIME_ATTR, "5000"),
            attr(XmlConstants.END_TIME_ATTR, "6000"),
            attr(XmlConstants.DEVICES_ATTR, "serial1"),
            attr(XmlConstants.HOST_NAME_ATTR, "host-2"),
            attr(XmlConstants.SUITE_NAME_ATTR, "CTS"),
            attr(XmlConstants.SUITE_PLAN_ATTR, "cts"),
            attr(XmlConstants.COMMAND_LINE_ARGS, "cts -m CtsModA"))
        .inOrder();
    assertThat(merged.getRunHistory().getRunList())
        .containsExactly(
            priorRun,
            Run.newBuilder()
                .setStartTimeMillis(3000L)
                .setEndTimeMillis(4000L)
                .setPassedTests(6)
                .setFailedTests(1)
                .setWarningTests(0)
                .setCommandLineArgs("cts -m CtsModA")
                .setHostName("host-1")
                .build())
        .inOrder();
  }

  @Test
  public void mergeBaselineAndDelta_emptyDelta_cachesBaselineAndAppendsRunHistory() {
    Result baseline =
        Result.newBuilder()
            .setBuild(BuildInfo.newBuilder().setBuildFingerprint("fp-base"))
            .setSummary(
                Summary.newBuilder()
                    .setPassed(1)
                    .setFailed(0)
                    .setWarning(0)
                    .setModulesDone(1)
                    .setModulesTotal(1))
            .addAttribute(attr(XmlConstants.START_TIME_ATTR, "100"))
            .addAttribute(attr(XmlConstants.COMMAND_LINE_ARGS, "cts -m CtsModA"))
            .addModuleInfo(
                tfModule("CtsModA", /* done= */ true)
                    .setPassed(1)
                    .setTotalTests(1)
                    .addTestCase(testCase("FooTest", test("t1", "pass"))))
            .build();

    Result mergedFromNull =
        RetryResultMergerHelper.mergeBaselineAndDelta(baseline, null, NO_MODULES);
    Result mergedFromDefault =
        RetryResultMergerHelper.mergeBaselineAndDelta(
            baseline, Result.getDefaultInstance(), NO_MODULES);

    assertThat(mergedFromDefault).isEqualTo(mergedFromNull);
    assertThat(mergedFromNull.getIsRetryResult()).isTrue();
    assertThat(mergedFromNull.getModuleInfo(0).getTestCase(0).getTest(0).getMetricList())
        .containsExactly(CACHED_METRIC);
    assertThat(mergedFromNull.getRunHistory().getRunList())
        .containsExactly(
            Run.newBuilder()
                .setStartTimeMillis(100L)
                .setPassedTests(1)
                .setFailedTests(0)
                .setWarningTests(0)
                .setCommandLineArgs("cts -m CtsModA")
                .build());
    assertThat(mergedFromNull.getSummary().getPassed()).isEqualTo(1);
  }

  @Test
  public void mergeBaselineAndDelta_emptyBaseline_retainsDeltaWithoutDummyRunHistory() {
    Result delta =
        Result.newBuilder()
            .setBuild(BuildInfo.newBuilder().setBuildFingerprint("fp-delta"))
            .addAttribute(attr(XmlConstants.START_TIME_ATTR, "500"))
            .addAttribute(attr(XmlConstants.COMMAND_LINE_ARGS, "cts -m CtsNewMod"))
            .addModuleInfo(tfModule("CtsNewMod", /* done= */ false).setTotalTests(0))
            .build();

    Result merged =
        RetryResultMergerHelper.mergeBaselineAndDelta(
            Result.getDefaultInstance(), delta, NO_MODULES);

    assertThat(merged.getIsRetryResult()).isFalse();
    assertThat(merged.hasRunHistory()).isFalse();
    assertThat(merged.getBuild().getBuildFingerprint()).isEqualTo("fp-delta");
    assertThat(merged.getAttributeList())
        .containsExactly(
            attr(XmlConstants.START_TIME_ATTR, "500"),
            attr(XmlConstants.COMMAND_LINE_ARGS, "cts -m CtsNewMod"))
        .inOrder();
    assertThat(merged.getModuleInfoCount()).isEqualTo(1);
    assertThat(merged.getModuleInfo(0).getName()).isEqualTo("CtsNewMod");
    assertThat(merged.getSummary().getModulesTotal()).isEqualTo(1);
    assertThat(merged.getSummary().getModulesDone()).isEqualTo(0);
  }

  private static Attribute attr(String key, String value) {
    return Attribute.newBuilder().setKey(key).setValue(value).build();
  }

  private static ReportProto.Test test(String name, String result, Metric... metrics) {
    ReportProto.Test.Builder builder =
        ReportProto.Test.newBuilder().setName(name).setResult(result);
    for (Metric metric : metrics) {
      builder.addMetric(metric);
    }
    return builder.build();
  }

  private static TestCase testCase(String name, ReportProto.Test... tests) {
    TestCase.Builder builder = TestCase.newBuilder().setName(name);
    for (ReportProto.Test test : tests) {
      builder.addTest(test);
    }
    return builder.build();
  }

  private static Module.Builder tfModule(String name, boolean done) {
    return Module.newBuilder().setAbi("arm64-v8a").setName(name).setDone(done);
  }
}
