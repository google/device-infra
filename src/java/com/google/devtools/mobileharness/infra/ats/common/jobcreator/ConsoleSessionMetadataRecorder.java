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

import static com.google.common.collect.ImmutableList.toImmutableList;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.SetMultimap;
import com.google.devtools.mobileharness.api.model.error.ExtErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.ats.common.SessionHandlerHelper;
import com.google.devtools.mobileharness.infra.ats.common.proto.SessionRequestInfo;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalSessionMetadataJobUtil;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalSessionMetadataUtil;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata.PlannedModule;
import com.google.devtools.mobileharness.platform.android.xts.common.util.XtsDirUtil;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.suite.subplan.SubPlan;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.stream.Stream;

/** Builds and atomically persists {@link IncrementalSessionMetadata} for ATS Console sessions. */
final class ConsoleSessionMetadataRecorder {

  private ConsoleSessionMetadataRecorder() {}

  static void recordIfEnabled(
      SessionRequestInfo sessionRequestInfo,
      ImmutableList<JobInfo> tradefedJobs,
      ImmutableList<JobInfo> nonTradefedJobs,
      Optional<SubPlan> retrySubPlan)
      throws MobileHarnessException {
    if (!sessionRequestInfo.hasIncrementalResultStoreDir()) {
      return;
    }
    Path metadataPath =
        Path.of(sessionRequestInfo.getIncrementalResultStoreDir())
            .resolve(XtsConstants.INCREMENTAL_SESSION_METADATA_FILE_NAME);
    IncrementalSessionMetadata metadata =
        buildSessionMetadata(sessionRequestInfo, tradefedJobs, nonTradefedJobs, retrySubPlan);
    try {
      IncrementalSessionMetadataUtil.writeIfAbsent(metadata, metadataPath);
    } catch (IOException e) {
      throw new MobileHarnessException(
          ExtErrorId.TEST_RECORD_WRITE_PROTO_FILE_ERROR,
          String.format("Failed to write incremental session metadata to [%s]", metadataPath),
          e);
    }
  }

  private static IncrementalSessionMetadata buildSessionMetadata(
      SessionRequestInfo sessionRequestInfo,
      ImmutableList<JobInfo> tradefedJobs,
      ImmutableList<JobInfo> nonTradefedJobs,
      Optional<SubPlan> retrySubPlan)
      throws MobileHarnessException {
    ImmutableList<String> expectedTfJobNames =
        IncrementalSessionMetadataJobUtil.resolveExpectedTfJobNames(tradefedJobs);
    ImmutableList<PlannedModule> expectedNonTfModules =
        IncrementalSessionMetadataJobUtil.resolveExpectedNonTfModules(nonTradefedJobs);
    boolean thisHasTfModule = !expectedTfJobNames.isEmpty();
    boolean thisHasNonTfModule = !expectedNonTfModules.isEmpty();

    IncrementalSessionMetadata.Builder builder =
        IncrementalSessionMetadata.newBuilder()
            .addAllExpectedTfJobNames(expectedTfJobNames)
            .addAllExpectedNonTfModules(expectedNonTfModules);

    if (!SessionHandlerHelper.isRunRetry(sessionRequestInfo.getTestPlan())) {
      builder
          .setCommandLineArgs(sessionRequestInfo.getCommandLineArgs())
          .setTestPlan(sessionRequestInfo.getTestPlan())
          .setHasTfModule(thisHasTfModule)
          .setHasNonTfModule(thisHasNonTfModule)
          .addAllPendingTfJobNames(expectedTfJobNames);
      populateSubPlanFilters(sessionRequestInfo, builder);
      return builder.build();
    }

    Path parentResultDir =
        XtsDirUtil.getXtsResultsDir(
                Path.of(sessionRequestInfo.getXtsRootDir()), sessionRequestInfo.getXtsType())
            .resolve(sessionRequestInfo.getRetrySessionResultDirName());
    IncrementalSessionMetadata parentMetadata = readParentMetadata(parentResultDir);
    return builder
        .setCommandLineArgs(parentMetadata.getCommandLineArgs())
        .setTestPlan(parentMetadata.getTestPlan())
        .setHasTfModule(thisHasTfModule || parentMetadata.getHasTfModule())
        .setHasNonTfModule(thisHasNonTfModule || parentMetadata.getHasNonTfModule())
        .addAllSubplanTfIncludeFilters(parentMetadata.getSubplanTfIncludeFiltersList())
        .addAllSubplanTfExcludeFilters(parentMetadata.getSubplanTfExcludeFiltersList())
        .addAllSubplanNonTfIncludeFilters(parentMetadata.getSubplanNonTfIncludeFiltersList())
        .addAllSubplanNonTfExcludeFilters(parentMetadata.getSubplanNonTfExcludeFiltersList())
        .addAllSubplanTfStrictIncludeFilters(parentMetadata.getSubplanTfStrictIncludeFiltersList())
        .addAllPendingTfJobNames(
            IncrementalSessionMetadataUtil.resolvePendingTfJobNames(
                parentMetadata, parentResultDir))
        .addAllFullyRetriedModules(
            retrySubPlan
                .filter(subPlan -> !mayLimitTestsInModule(sessionRequestInfo))
                .map(ConsoleSessionMetadataRecorder::getFullyRetriedModules)
                .orElse(ImmutableList.of()))
        .build();
  }

  /** Whether an option on the command itself may limit a module to some of its tests. */
  private static boolean mayLimitTestsInModule(SessionRequestInfo sessionRequestInfo) {
    return sessionRequestInfo.hasTestName()
        || sessionRequestInfo.getExcludeFiltersCount() > 0
        || sessionRequestInfo.getModuleArgsCount() > 0
        || sessionRequestInfo.getExtraArgsCount() > 0;
  }

  private static ImmutableList<String> getFullyRetriedModules(SubPlan subPlan) {
    SetMultimap<String, String> tfIncludeFilters = subPlan.getIncludeFiltersMultimap();
    tfIncludeFilters.putAll(subPlan.getStrictIncludeFiltersMultimap());
    return Stream.concat(
            getFullyIncludedModules(tfIncludeFilters, subPlan.getExcludeFiltersMultimap()),
            getFullyIncludedModules(
                subPlan.getNonTfIncludeFiltersMultimap(), subPlan.getNonTfExcludeFiltersMultimap()))
        .collect(toImmutableList());
  }

  private static Stream<String> getFullyIncludedModules(
      SetMultimap<String, String> includeFilters, SetMultimap<String, String> excludeFilters) {
    return includeFilters.keySet().stream()
        .filter(module ->
            includeFilters.get(module).equals(ImmutableSet.of(SubPlan.ALL_TESTS_IN_MODULE))
                && !excludeFilters.containsKey(module))
        .sorted();
  }

  private static IncrementalSessionMetadata readParentMetadata(Path parentResultDir)
      throws MobileHarnessException {
    Path parentMetadataPath = IncrementalSessionMetadataUtil.sessionMetadataPath(parentResultDir);
    try {
      return IncrementalSessionMetadataUtil.readFromFile(parentMetadataPath);
    } catch (IOException e) {
      throw new MobileHarnessException(
          ExtErrorId.TEST_RECORD_READ_PROTO_FILE_ERROR,
          String.format(
              "Failed to read parent incremental session metadata from [%s]", parentMetadataPath),
          e);
    }
  }

  private static void populateSubPlanFilters(
      SessionRequestInfo sessionRequestInfo, IncrementalSessionMetadata.Builder builder)
      throws MobileHarnessException {
    if (!sessionRequestInfo.hasSubPlanName()) {
      return;
    }
    Path subPlanPath =
        SessionHandlerHelper.getSubPlanFilePath(
            Path.of(sessionRequestInfo.getXtsRootDir()),
            sessionRequestInfo.getXtsType(),
            sessionRequestInfo.hasSubPlanNameBackup()
                ? sessionRequestInfo.getSubPlanNameBackup()
                : sessionRequestInfo.getSubPlanName());
    if (!Files.isRegularFile(subPlanPath)) {
      return;
    }
    SubPlan subPlan = SessionHandlerHelper.loadSubPlan(subPlanPath.toFile());
    builder
        .addAllSubplanTfIncludeFilters(subPlan.getTfIncludeFilters())
        .addAllSubplanTfExcludeFilters(subPlan.getTfExcludeFilters())
        .addAllSubplanNonTfIncludeFilters(subPlan.getNonTfIncludeFilters())
        .addAllSubplanNonTfExcludeFilters(subPlan.getNonTfExcludeFilters())
        .addAllSubplanTfStrictIncludeFilters(subPlan.getAllStrictIncludeFilters());
  }
}
