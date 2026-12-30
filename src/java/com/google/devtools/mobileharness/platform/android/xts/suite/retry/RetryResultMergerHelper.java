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

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.lang.Math.min;
import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.mapping;

import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.SetMultimap;
import com.google.common.flogger.FluentLogger;
import com.google.common.primitives.Longs;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Attribute;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.BuildInfo;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Metric;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Module;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Run;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.RunHistory;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Summary;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Test;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.TestCase;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CompatibilityReportUtil;
import com.google.devtools.mobileharness.infra.ats.console.result.xml.XmlConstants;
import com.google.devtools.mobileharness.platform.android.xts.common.util.AbiUtil;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import javax.annotation.Nullable;

/**
 * Stateless helper for merging a baseline (previous) {@link Result} with a delta (retry) {@link
 * Result} in memory.
 */
public final class RetryResultMergerHelper {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  /** Extracted {@code SubPlan} filter view for legacy {@code RetryReportMerger} delegation. */
  record SubPlanFilters(
      SetMultimap<String, String> tfIncludeFilters,
      SetMultimap<String, String> nonTfIncludeFilters,
      SetMultimap<String, String> tfExcludeFilters,
      SetMultimap<String, String> nonTfExcludeFilters,
      String allTestsInModuleMarker) {}

  /**
   * Merges an incremental {@code baseline} result and a {@code delta} result without requiring a
   * {@code SubPlan} or {@code RetryArgs}.
   *
   * <p>For per-test conflicts, {@code delta} wins. Untouched {@code baseline} tests are retained
   * and tagged with {@code cached="true"}. Newly planned {@code done=false, total_tests=0} modules
   * in {@code delta} absent from {@code baseline} are retained, interrupted {@code done=false}
   * modules are merged per-test, and a {@code done=false, total_tests=0} module in {@code delta}
   * never replaces or downgrades a {@code baseline} module with {@code done=true}.
   *
   * <p>If {@code delta} finished a module in {@code fullyRetriedModules} and has tests for it, the
   * module is taken from {@code delta} as is. Otherwise a failure that no longer exists, for
   * example {@code initializationError}, could never be cleared.
   *
   * @param fullyRetriedModules IDs of the modules that the retry reran with all their tests
   */
  public static Result mergeBaselineAndDelta(
      Result baseline, @Nullable Result delta, List<String> fullyRetriedModules) {
    return mergeResults(
        baseline,
        delta,
        /* subPlanFilters= */ null,
        MergePolicy.INCREMENTAL,
        ImmutableSet.copyOf(fullyRetriedModules));
  }

  /**
   * Returns a copy of {@code result} with every test tagged with metric {@code cached="true"} if
   * not already present, without modifying {@code RunHistory} or {@code is_retry_result}.
   */
  public static Result markTestsCached(Result result) {
    Result.Builder builder = result.toBuilder().clearModuleInfo();
    for (Module module : result.getModuleInfoList()) {
      builder.addModuleInfo(markTestsInModuleCached(module));
    }
    return builder.build();
  }

  static Result mergeWithSubPlan(
      Result previousResult,
      @Nullable SubPlanFilters subPlanFilters,
      @Nullable Result retryResult,
      boolean useTfRetry) {
    return mergeResults(
        previousResult,
        retryResult,
        subPlanFilters,
        MergePolicy.legacyRetry(useTfRetry),
        /* fullyRetriedModules= */ ImmutableSet.of());
  }

  private RetryResultMergerHelper() {}

  private enum MergeMode {
    INCREMENTAL,
    LEGACY_RETRY,
  }

  private record MergePolicy(MergeMode mode, boolean useTfRetry) {
    static final MergePolicy INCREMENTAL = new MergePolicy(MergeMode.INCREMENTAL, false);

    static MergePolicy legacyRetry(boolean useTfRetry) {
      return new MergePolicy(MergeMode.LEGACY_RETRY, useTfRetry);
    }

    boolean isLegacyRetry() {
      return mode == MergeMode.LEGACY_RETRY;
    }

    boolean dropUnexecutedNewModules() {
      return isLegacyRetry();
    }

    boolean replaceFullModuleOnAllTestsInclude() {
      return isLegacyRetry();
    }

    boolean preventDoneModuleDowngradeOnEmptyDelta() {
      return !isLegacyRetry();
    }
  }

  private static Result mergeResults(
      Result baseline,
      @Nullable Result delta,
      @Nullable SubPlanFilters subPlanFilters,
      MergePolicy policy,
      Set<String> fullyRetriedModules) {
    if (policy.isLegacyRetry() && (delta == null || subPlanFilters == null)) {
      logger.atInfo().log("No tests were retried, marking all tests as cached");
      Result.Builder mergedResult = markTestsCached(baseline).toBuilder().setIsRetryResult(true);
      addRunHistoryForRetry(mergedResult, baseline);
      return mergedResult.build();
    }

    if (!policy.isLegacyRetry() && isEmptyDeltaResult(delta)) {
      Result.Builder mergedResult = markTestsCached(baseline).toBuilder();
      if (isNonEmptyResult(baseline)) {
        mergedResult.setIsRetryResult(true);
        addRunHistoryForRetry(mergedResult, baseline);
      } else if (delta != null) {
        if (delta.getIsRetryResult()) {
          mergedResult.setIsRetryResult(true);
        }
        if (delta.hasRunHistory()) {
          mergedResult.setRunHistory(delta.getRunHistory());
        }
      }
      return mergedResult
          .setSummary(
              CompatibilityReportUtil.buildSummaryFromModules(mergedResult.getModuleInfoList()))
          .build();
    }

    Result.Builder mergedResult = Result.newBuilder();
    // Reflect filters from the baseline report in the merged report.
    if (!baseline.getModuleFilterList().isEmpty()) {
      mergedResult.addAllModuleFilter(baseline.getModuleFilterList());
    }
    if (!baseline.getTestFilter().isEmpty()) {
      mergedResult.setTestFilter(baseline.getTestFilter());
    }
    if (!baseline.getIncludeFilterList().isEmpty()) {
      mergedResult.addAllIncludeFilter(baseline.getIncludeFilterList());
    }
    if (!baseline.getStrictIncludeFilterList().isEmpty()) {
      mergedResult.addAllStrictIncludeFilter(baseline.getStrictIncludeFilterList());
    }
    if (!baseline.getExcludeFilterList().isEmpty()) {
      mergedResult.addAllExcludeFilter(baseline.getExcludeFilterList());
    }

    List<Attribute> attributes = mergeResultAttributes(baseline, delta, !policy.isLegacyRetry());
    BuildInfo mergedBuildInfo = mergeBuildInfo(baseline, delta);
    mergedResult.setBuild(mergedBuildInfo).addAllAttribute(attributes);
    if (policy.isLegacyRetry() || isNonEmptyResult(baseline)) {
      mergedResult.setIsRetryResult(true);
      addRunHistoryForRetry(mergedResult, baseline);
    } else if (delta != null) {
      if (delta.getIsRetryResult()) {
        mergedResult.setIsRetryResult(true);
      }
      if (delta.hasRunHistory()) {
        mergedResult.setRunHistory(delta.getRunHistory());
      }
    }

    ImmutableMap<String, Module> modulesFromDelta =
        delta == null
            ? ImmutableMap.of()
            : delta.getModuleInfoList().stream()
                .collect(
                    toImmutableMap(
                        module -> AbiUtil.createId(module.getAbi(), module.getName()),
                        Function.identity()));

    ImmutableSet<String> baselineModuleIds =
        baseline.getModuleInfoList().stream()
            .map(module -> AbiUtil.createId(module.getAbi(), module.getName()))
            .collect(toImmutableSet());

    for (Module moduleFromBaseline : baseline.getModuleInfoList()) {
      mergedResult.addModuleInfo(
          createMergedModule(
              moduleFromBaseline, modulesFromDelta, subPlanFilters, policy, fullyRetriedModules));
    }

    // Add modules present in delta but absent from baseline (subject to policy).
    modulesFromDelta.values().stream()
        .filter(module ->
            !baselineModuleIds.contains(AbiUtil.createId(module.getAbi(), module.getName())))
        .filter(module ->
            !policy.dropUnexecutedNewModules() || module.getDone() || module.getTotalTests() > 0)
        .forEach(mergedResult::addModuleInfo);

    return mergedResult
        .setSummary(
            CompatibilityReportUtil.buildSummaryFromModules(mergedResult.getModuleInfoList()))
        .build();
  }

  private static List<Attribute> mergeResultAttributes(
      Result baseline, @Nullable Result delta, boolean incrementalMode) {
    if (delta == null) {
      return baseline.getAttributeList();
    }
    if (!incrementalMode) {
      List<Attribute> attributes = new ArrayList<>();
      // Keep attributes from delta except COMMAND_LINE_ARGS, which is inherited from baseline.
      delta.getAttributeList().stream()
          .filter(attribute -> !attribute.getKey().equals(XmlConstants.COMMAND_LINE_ARGS))
          .forEach(attributes::add);
      baseline.getAttributeList().stream()
          .filter(attribute -> attribute.getKey().equals(XmlConstants.COMMAND_LINE_ARGS))
          .findFirst()
          .ifPresent(attributes::add);
      return attributes;
    }
    if (delta.getAttributeList().isEmpty()) {
      return baseline.getAttributeList();
    }
    Map<String, Attribute> baselineAttrsByKey = new LinkedHashMap<>();
    for (Attribute baseAttr : baseline.getAttributeList()) {
      baselineAttrsByKey.putIfAbsent(baseAttr.getKey(), baseAttr);
    }
    List<Attribute> attributes = new ArrayList<>();
    Set<String> addedKeys = new LinkedHashSet<>();
    for (Attribute deltaAttr : delta.getAttributeList()) {
      String key = deltaAttr.getKey();
      if (key.equals(XmlConstants.COMMAND_LINE_ARGS)) {
        continue;
      }
      Attribute baselineAttr = baselineAttrsByKey.get(key);
      if (deltaAttr.getValue().isBlank()
          && baselineAttr != null
          && !baselineAttr.getValue().isBlank()) {
        attributes.add(baselineAttr);
      } else {
        attributes.add(deltaAttr);
      }
      addedKeys.add(key);
    }
    for (Attribute baseAttr : baseline.getAttributeList()) {
      if (addedKeys.add(baseAttr.getKey())) {
        attributes.add(baseAttr);
      }
    }
    if (!addedKeys.contains(XmlConstants.COMMAND_LINE_ARGS)) {
      delta.getAttributeList().stream()
          .filter(attribute -> attribute.getKey().equals(XmlConstants.COMMAND_LINE_ARGS))
          .findFirst()
          .ifPresent(attributes::add);
    }
    return attributes;
  }

  private static boolean isEmptyDeltaResult(@Nullable Result delta) {
    return delta == null
        || (delta.getModuleInfoList().isEmpty()
            && !delta.hasBuild()
            && delta.getAttributeList().isEmpty());
  }

  private static boolean isNonEmptyResult(Result result) {
    return result.hasBuild()
        || result.hasSummary()
        || result.hasRunHistory()
        || result.getModuleInfoCount() > 0
        || result.getAttributeCount() > 0;
  }

  private static void addRunHistoryForRetry(Result.Builder resultBuilder, Result baseline) {
    Run runFromBaseline = createOneRunHistory(baseline);
    if (baseline.hasRunHistory()) {
      resultBuilder.setRunHistory(baseline.getRunHistory().toBuilder().addRun(runFromBaseline));
    } else {
      resultBuilder.setRunHistory(RunHistory.newBuilder().addRun(runFromBaseline));
    }
  }

  private static Module createMergedModule(
      Module moduleFromBaseline,
      Map<String, Module> modulesFromDelta,
      @Nullable SubPlanFilters subPlanFilters,
      MergePolicy policy,
      Set<String> fullyRetriedModules) {
    String moduleId = AbiUtil.createId(moduleFromBaseline.getAbi(), moduleFromBaseline.getName());
    boolean moduleFoundInDelta = modulesFromDelta.containsKey(moduleId);
    if (!moduleFromBaseline.getIsNonTfModule() && policy.useTfRetry() && moduleFoundInDelta) {
      return modulesFromDelta.get(moduleId);
    }

    if (policy.isLegacyRetry() && subPlanFilters != null) {
      SetMultimap<String, String> includeFilters =
          moduleFromBaseline.getIsNonTfModule()
              ? subPlanFilters.nonTfIncludeFilters()
              : subPlanFilters.tfIncludeFilters();
      SetMultimap<String, String> excludeFilters =
          moduleFromBaseline.getIsNonTfModule()
              ? subPlanFilters.nonTfExcludeFilters()
              : subPlanFilters.tfExcludeFilters();
      boolean moduleNotRetried = false;
      if (excludeFilters.containsEntry(moduleId, subPlanFilters.allTestsInModuleMarker())
          || !includeFilters.containsKey(moduleId)) {
        moduleNotRetried = true;
      } else if (!moduleFoundInDelta) {
        logger.atInfo().log("Module %s was not retried", moduleId);
        moduleNotRetried = true;
      }
      if (moduleNotRetried) {
        return markTestsInModuleCached(moduleFromBaseline);
      }

      Module moduleFromDelta = modulesFromDelta.get(moduleId);
      Set<String> matchedIncludeFilters = includeFilters.get(moduleId);
      Set<String> matchedExcludeFilters = excludeFilters.get(moduleId);
      if ((policy.replaceFullModuleOnAllTestsInclude()
              && matchedIncludeFilters.contains(subPlanFilters.allTestsInModuleMarker())
              && matchedIncludeFilters.size() == 1
              && matchedExcludeFilters.isEmpty())
          || moduleFromDelta.getSkipped()) {
        return moduleFromDelta;
      }
      return doMergeModule(moduleId, moduleFromBaseline, moduleFromDelta, matchedExcludeFilters);
    }

    if (!moduleFoundInDelta) {
      return markTestsInModuleCached(moduleFromBaseline);
    }
    Module moduleFromDelta = modulesFromDelta.get(moduleId);
    if (policy.preventDoneModuleDowngradeOnEmptyDelta()
        && !moduleFromDelta.getDone()
        && isEmptyDeltaModule(moduleFromDelta)
        && (moduleFromBaseline.getDone() || !moduleFromDelta.hasReason())) {
      if (moduleFromBaseline.getDone() && moduleFromDelta.hasReason()) {
        logger.atWarning().log(
            "Keeping done module %s done after empty incomplete retry, dropping retry reason [%s]",
            moduleId, moduleFromDelta.getReason().getMsg());
      }
      return markTestsInModuleCached(moduleFromBaseline);
    }
    boolean fullyRetried =
        fullyRetriedModules.contains(moduleId)
            && moduleFromDelta.getDone()
            && !isEmptyDeltaModule(moduleFromDelta);
    if (fullyRetried || moduleFromDelta.getSkipped()) {
      return moduleFromDelta;
    }
    return doMergeModule(
        moduleId,
        moduleFromBaseline,
        moduleFromDelta,
        /* matchedExcludeFilters= */ ImmutableSet.of());
  }

  private static boolean isEmptyDeltaModule(Module module) {
    return module.getTotalTests() == 0
        && module.getPassed() == 0
        && module.getFailedTests() == 0
        && module.getWarningTests() == 0
        && module.getTestCaseList().stream().allMatch(testCase -> testCase.getTestList().isEmpty());
  }

  private static Module markTestsInModuleCached(Module module) {
    Module.Builder moduleBuilder = module.toBuilder();
    moduleBuilder
        .getTestCaseBuilderList()
        .forEach(RetryResultMergerHelper::markTestsInTestCaseCached);
    return moduleBuilder.build();
  }

  private static void markTestsInTestCaseCached(TestCase.Builder testCaseBuilder) {
    testCaseBuilder.getTestBuilderList().forEach(RetryResultMergerHelper::markTestCached);
  }

  private static void markTestCached(Test.Builder testBuilder) {
    boolean isCached =
        testBuilder.getMetricList().stream()
            .anyMatch(metric -> metric.getKey().equals(XmlConstants.METRIC_CACHED_KEY));
    if (!isCached) {
      testBuilder.addMetric(
          Metric.newBuilder().setKey(XmlConstants.METRIC_CACHED_KEY).setContent("true"));
    }
  }

  private static Module doMergeModule(
      String moduleId,
      Module moduleFromBaseline,
      Module moduleFromDelta,
      Set<String> matchedExcludeFilters) {
    // Keeps a done non-TF module done after an interrupted partial retry, since all its tests still
    // have results. Otherwise it can never be done again: unlike TF, a non-TF module without tests
    // to run gets no job in a NOT_EXECUTED retry.
    boolean keepDoneFromPrevSession =
        moduleFromBaseline.getIsNonTfModule()
            && moduleFromBaseline.getDone()
            && !moduleFromDelta.getDone();
    if (keepDoneFromPrevSession) {
      logger.atInfo().log(
          "Keeping non-TF module %s done after its partial retry, dropping retry reason [%s]",
          moduleId, moduleFromDelta.getReason().getMsg());
    }
    Module.Builder mergedModuleBuilder =
        Module.newBuilder()
            .setName(moduleFromDelta.getName())
            .setDone(moduleFromDelta.getDone() || keepDoneFromPrevSession)
            .setRuntimeMillis(
                moduleFromBaseline.getRuntimeMillis() + moduleFromDelta.getRuntimeMillis())
            .setPrepTimeMillis(moduleFromDelta.getPrepTimeMillis())
            .setTeardownTimeMillis(moduleFromDelta.getTeardownTimeMillis());

    if (moduleFromDelta.hasAbi()) {
      mergedModuleBuilder.setAbi(moduleFromDelta.getAbi());
    } else if (moduleFromBaseline.hasAbi()) {
      mergedModuleBuilder.setAbi(moduleFromBaseline.getAbi());
    }
    if (moduleFromDelta.hasReason() && !keepDoneFromPrevSession) {
      mergedModuleBuilder.setReason(moduleFromDelta.getReason());
    }
    if (moduleFromDelta.hasIsNonTfModule()) {
      mergedModuleBuilder.setIsNonTfModule(moduleFromDelta.getIsNonTfModule());
    } else if (moduleFromBaseline.hasIsNonTfModule()) {
      mergedModuleBuilder.setIsNonTfModule(moduleFromBaseline.getIsNonTfModule());
    }

    ImmutableMap<String, TestCase> testCasesFromDelta =
        moduleFromDelta.getTestCaseList().stream()
            .collect(toImmutableMap(TestCase::getName, Function.identity()));

    Map<String, ImmutableSet<String>> excludedTestCaseNamesAndTestNames =
        matchedExcludeFilters.stream()
            .map(TestCaseNameAndTestName::parse)
            .collect(
                groupingBy(
                    TestCaseNameAndTestName::testCaseName,
                    LinkedHashMap::new,
                    mapping(TestCaseNameAndTestName::testName, toImmutableSet())));

    Set<String> notCheckedTestCasesFromDelta = new LinkedHashSet<>(testCasesFromDelta.keySet());
    for (TestCase testCaseFromBaseline : moduleFromBaseline.getTestCaseList()) {
      notCheckedTestCasesFromDelta.remove(testCaseFromBaseline.getName());
    }

    if (Flags.xtsRetryReportMergerParallelTestCaseMerge.getNonNull()) {
      moduleFromBaseline.getTestCaseList().parallelStream()
          .map(testCaseFromBaseline ->
              createMergedTestCase(
                  moduleId,
                  testCaseFromBaseline,
                  testCasesFromDelta,
                  excludedTestCaseNamesAndTestNames.getOrDefault(
                      testCaseFromBaseline.getName(), ImmutableSet.of())))
          .forEachOrdered(mergedModuleBuilder::addTestCase);
    } else {
      for (TestCase testCaseFromBaseline : moduleFromBaseline.getTestCaseList()) {
        mergedModuleBuilder.addTestCase(
            createMergedTestCase(
                moduleId,
                testCaseFromBaseline,
                testCasesFromDelta,
                excludedTestCaseNamesAndTestNames.getOrDefault(
                    testCaseFromBaseline.getName(), ImmutableSet.of())));
      }
    }

    if (!notCheckedTestCasesFromDelta.isEmpty()) {
      logger.atInfo().log(
          "Found %d test cases in retry result (module %s) but not in previous result",
          notCheckedTestCasesFromDelta.size(), moduleId);
      for (String testCaseName : notCheckedTestCasesFromDelta) {
        mergedModuleBuilder.addTestCase(testCasesFromDelta.get(testCaseName));
      }
    }

    CompatibilityReportUtil.populateModuleTestCounts(mergedModuleBuilder);
    return mergedModuleBuilder.build();
  }

  private static TestCase createMergedTestCase(
      String moduleId,
      TestCase testCaseFromBaseline,
      Map<String, TestCase> testCasesFromDelta,
      ImmutableSet<String> excludedTestNamesInTestCase) {
    String testCaseName = testCaseFromBaseline.getName();
    boolean testCaseFoundInDelta = testCasesFromDelta.containsKey(testCaseName);
    boolean testCaseNotRetried = false;
    if (excludedTestNamesInTestCase.contains("")) {
      testCaseNotRetried = true;
    } else if (!testCaseFoundInDelta) {
      logger.atFine().log("TestCase %s %s was not retried", moduleId, testCaseName);
      testCaseNotRetried = true;
    }
    if (testCaseNotRetried) {
      TestCase.Builder testCaseBuilder = testCaseFromBaseline.toBuilder();
      markTestsInTestCaseCached(testCaseBuilder);
      return testCaseBuilder.build();
    }

    return doMergeTestCase(
        moduleId,
        testCaseFromBaseline,
        testCasesFromDelta.get(testCaseName),
        excludedTestNamesInTestCase);
  }

  private static TestCase doMergeTestCase(
      String moduleId,
      TestCase testCaseFromBaseline,
      TestCase testCaseFromDelta,
      ImmutableSet<String> excludedTestNamesInTestCase) {
    String testCaseName = testCaseFromDelta.getName();
    TestCase.Builder mergedTestCaseBuilder = TestCase.newBuilder().setName(testCaseName);

    ImmutableMap<String, Test> testsFromDelta =
        testCaseFromDelta.getTestList().stream()
            .collect(toImmutableMap(Test::getName, Function.identity()));

    Set<String> notCheckedTestsFromDelta = new LinkedHashSet<>(testsFromDelta.keySet());
    for (Test testFromBaseline : testCaseFromBaseline.getTestList()) {
      notCheckedTestsFromDelta.remove(testFromBaseline.getName());
      mergedTestCaseBuilder.addTest(
          createMergedTest(
              moduleId,
              testCaseName,
              testFromBaseline,
              testsFromDelta,
              excludedTestNamesInTestCase.contains(testFromBaseline.getName())));
    }
    if (!notCheckedTestsFromDelta.isEmpty()) {
      logger.atInfo().log(
          "Found %d tests in retry result (module %s, test case %s) but not in previous result",
          notCheckedTestsFromDelta.size(), moduleId, testCaseName);
      for (String testName : notCheckedTestsFromDelta) {
        mergedTestCaseBuilder.addTest(testsFromDelta.get(testName));
      }
    }

    return mergedTestCaseBuilder.build();
  }

  private static Test createMergedTest(
      String moduleId,
      String testCaseName,
      Test testFromBaseline,
      Map<String, Test> testsFromDelta,
      boolean excludedInRetry) {
    String testName = testFromBaseline.getName();
    boolean testFoundInDelta = testsFromDelta.containsKey(testName);
    boolean testNotRetried = false;
    if (excludedInRetry) {
      testNotRetried = true;
    } else if (!testFoundInDelta) {
      logger.atFine().log("Test %s %s#%s was not retried ", moduleId, testCaseName, testName);
      testNotRetried = true;
    }
    if (testNotRetried) {
      Test.Builder testBuilder = testFromBaseline.toBuilder();
      markTestCached(testBuilder);
      return testBuilder.build();
    }

    return testsFromDelta.get(testName);
  }

  /**
   * Merges {@link BuildInfo} from {@code baseline} and {@code delta}, preserving {@code baseline}
   * fingerprints unless {@code delta} provides non-empty ones and allowing {@code delta} attributes
   * to override or add new ones.
   */
  private static BuildInfo mergeBuildInfo(Result baseline, @Nullable Result delta) {
    BuildInfo prevBuild =
        baseline.hasBuild() ? baseline.getBuild() : BuildInfo.getDefaultInstance();
    if (delta == null || !delta.hasBuild()) {
      return prevBuild;
    }
    BuildInfo deltaBuild = delta.getBuild();
    BuildInfo.Builder mergedBuild = prevBuild.toBuilder();

    if (!deltaBuild.getBuildFingerprint().isEmpty()) {
      mergedBuild.setBuildFingerprint(deltaBuild.getBuildFingerprint());
    }
    if (!deltaBuild.getBuildFingerprintUnaltered().isEmpty()) {
      mergedBuild.setBuildFingerprintUnaltered(deltaBuild.getBuildFingerprintUnaltered());
    }
    if (!deltaBuild.getBuildVendorFingerprint().isEmpty()) {
      mergedBuild.setBuildVendorFingerprint(deltaBuild.getBuildVendorFingerprint());
    }

    Map<String, String> mergedAttributes = new LinkedHashMap<>();
    prevBuild
        .getAttributeList()
        .forEach(attr -> mergedAttributes.put(attr.getKey(), attr.getValue()));
    deltaBuild
        .getAttributeList()
        .forEach(attr -> mergedAttributes.put(attr.getKey(), attr.getValue()));

    mergedBuild.clearAttribute();
    mergedAttributes.forEach((key, value) ->
        mergedBuild.addAttribute(Attribute.newBuilder().setKey(key).setValue(value).build()));

    return mergedBuild.build();
  }

  private static Run createOneRunHistory(Result result) {
    Run.Builder runBuilder = Run.newBuilder();
    for (Attribute attr : result.getAttributeList()) {
      if (attr.getKey().equals(XmlConstants.START_TIME_ATTR)) {
        Long startTime = Longs.tryParse(attr.getValue());
        if (startTime != null) {
          runBuilder.setStartTimeMillis(startTime);
        }
      } else if (attr.getKey().equals(XmlConstants.END_TIME_ATTR)) {
        Long endTime = Longs.tryParse(attr.getValue());
        if (endTime != null) {
          runBuilder.setEndTimeMillis(endTime);
        }
      } else if (attr.getKey().equals(XmlConstants.COMMAND_LINE_ARGS)) {
        runBuilder.setCommandLineArgs(attr.getValue());
      } else if (attr.getKey().equals(XmlConstants.HOST_NAME_ATTR)) {
        runBuilder.setHostName(attr.getValue());
      }
    }
    Summary summary =
        result.hasSummary()
            ? result.getSummary()
            : CompatibilityReportUtil.buildSummaryFromModules(result.getModuleInfoList());
    return runBuilder
        .setPassedTests(summary.getPassed())
        .setFailedTests(summary.getFailed())
        .setWarningTests(summary.getWarning())
        .build();
  }

  private record TestCaseNameAndTestName(String testCaseName, String testName) {
    private static TestCaseNameAndTestName parse(String originalString) {
      int testCaseNameLength = originalString.indexOf('#');
      if (testCaseNameLength == -1) {
        testCaseNameLength = originalString.length();
      }

      String testCaseName = originalString.substring(0, testCaseNameLength);
      String testName =
          originalString.substring(min(testCaseNameLength + 1, originalString.length()));

      return new TestCaseNameAndTestName(testCaseName, testName);
    }
  }
}
