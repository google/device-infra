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

import com.google.auto.value.AutoValue;
import com.google.common.base.Preconditions;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.SetMultimap;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.RetryType;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.RetryResultMergerHelper.SubPlanFilters;
import com.google.devtools.mobileharness.platform.android.xts.suite.subplan.SubPlan;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import javax.annotation.Nullable;
import javax.inject.Inject;

/** Merger to merge report from the retry run and report from the previous session. */
public class RetryReportMerger {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private final PreviousResultLoader previousResultLoader;
  private final RetryGenerator retryGenerator;
  private final Clock clock;

  @Inject
  RetryReportMerger(
      PreviousResultLoader previousResultLoader, RetryGenerator retryGenerator, Clock clock) {
    this.previousResultLoader = previousResultLoader;
    this.retryGenerator = retryGenerator;
    this.clock = clock;
  }

  /** The merged result. */
  @AutoValue
  public abstract static class MergedResult {

    /** Creates a {@link MergedResult}. */
    public static MergedResult of(
        Result mergedResult, Result previousResult, @Nullable Result retryResult) {
      return new AutoValue_RetryReportMerger_MergedResult(
          mergedResult, previousResult, Optional.ofNullable(retryResult));
    }

    /** The merged result. */
    public abstract Result mergedResult();

    /** The previous result. */
    public abstract Result previousResult();

    /** The retry result. */
    public abstract Optional<Result> retryResult();
  }

  /**
   * Merges result from the previous session and the result from the retry.
   *
   * <p>Either {@code previousSessionIndex} or {@code previousSessionResultDirName} must be
   * provided.
   *
   * @param resultsDir the path to the "results" directory which stores the results for the previous
   *     sessions
   * @param previousSessionIndex index of the previous session being retried
   * @param previousSessionResultDirName name of the previous session result dir
   * @param retryType test statuses for retry
   * @param retryResult the result report for the "retry" run
   * @param passedInModules passed in module names from the command
   */
  public MergedResult mergeReports(
      Path resultsDir,
      @Nullable Integer previousSessionIndex,
      @Nullable String previousSessionResultDirName,
      @Nullable RetryType retryType,
      @Nullable Result retryResult,
      ImmutableList<String> passedInModules)
      throws MobileHarnessException {
    Preconditions.checkState(previousSessionIndex != null || previousSessionResultDirName != null);
    // Loads the previous session result and its subplan used for the retry
    Result previousResult =
        previousResultLoader.loadPreviousResult(
            resultsDir, previousSessionIndex, previousSessionResultDirName);
    RetryArgs.Builder retryArgs = RetryArgs.builder().setResultsDir(resultsDir);
    if (previousSessionIndex != null) {
      retryArgs.setPreviousSessionIndex(previousSessionIndex);
    }
    if (previousSessionResultDirName != null) {
      retryArgs.setPreviousSessionResultDirName(previousSessionResultDirName);
    }
    if (retryType != null) {
      retryArgs.setRetryType(retryType);
    }
    if (!passedInModules.isEmpty()) {
      retryArgs.setPassedInModules(ImmutableSet.copyOf(passedInModules));
    }
    return mergeReportsHelper(retryArgs.build(), previousResult, retryResult);
  }

  /**
   * Merges result from the previous session and the result from the retry. This is for ATS Server's
   * sessions.
   *
   * @param resultsDir the path to the "results" directory which stores the results for the previous
   *     sessions
   * @param previousSessionId id of the previous session being retried
   * @param retryType test statuses for retry
   * @param retryResult the result report for the "retry" run
   * @param passedInModules passed in module names from the command
   */
  public MergedResult mergeReports(
      Path resultsDir,
      String previousSessionId,
      @Nullable RetryType retryType,
      @Nullable Result retryResult,
      ImmutableList<String> passedInModules)
      throws MobileHarnessException {
    // Loads the previous session result and its subplan used for the retry
    Result previousResult = previousResultLoader.loadPreviousResult(resultsDir, previousSessionId);
    RetryArgs.Builder retryArgs =
        RetryArgs.builder().setResultsDir(resultsDir).setPreviousSessionId(previousSessionId);
    if (retryType != null) {
      retryArgs.setRetryType(retryType);
    }
    if (!passedInModules.isEmpty()) {
      retryArgs.setPassedInModules(ImmutableSet.copyOf(passedInModules));
    }
    return mergeReportsHelper(retryArgs.build(), previousResult, retryResult);
  }

  private MergedResult mergeReportsHelper(
      RetryArgs retryArgs, Result previousResult, @Nullable Result retryResult)
      throws MobileHarnessException {
    SubPlan subPlan = retryGenerator.generateRetrySubPlan(retryArgs);
    logger.atInfo().log("Merging previous result and retry result [RetryArgs: %s]", retryArgs);
    long startTime = clock.instant().toEpochMilli();
    try {
      SubPlanFilters subPlanFilters =
          retryResult == null
                  || (!subPlan.hasAnyTfIncludeFilters()
                      && !subPlan.hasAnyTfStrictIncludeFilters()
                      && !subPlan.hasAnyNonTfIncludeFilters())
              ? null
              : new SubPlanFilters(
                  getTfIncludeFilters(subPlan),
                  subPlan.getNonTfIncludeFiltersMultimap(),
                  subPlan.getExcludeFiltersMultimap(),
                  subPlan.getNonTfExcludeFiltersMultimap(),
                  SubPlan.ALL_TESTS_IN_MODULE);
      return MergedResult.of(
          RetryResultMergerHelper.mergeWithSubPlan(
              previousResult, subPlanFilters, retryResult, Flags.useTfRetry.getNonNull()),
          previousResult,
          retryResult);
    } finally {
      logger.atInfo().log(
          "Done merging previous result and retry result, took %s [RetryArgs: %s]",
          Duration.between(Instant.ofEpochMilli(startTime), clock.instant()), retryArgs);
    }
  }

  /**
   * Returns the include filters and the strict include filters of TF tests in the retry subplan.
   * Strict include filters select the retried TF tests in the same way as include filters.
   */
  private static SetMultimap<String, String> getTfIncludeFilters(SubPlan subPlan) {
    SetMultimap<String, String> tfIncludeFilters = subPlan.getIncludeFiltersMultimap();
    tfIncludeFilters.putAll(subPlan.getStrictIncludeFiltersMultimap());
    return tfIncludeFilters;
  }
}
