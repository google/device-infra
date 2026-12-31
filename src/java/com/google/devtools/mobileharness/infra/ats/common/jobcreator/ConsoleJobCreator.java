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
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static com.google.devtools.mobileharness.shared.constant.LogRecordImportance.IMPORTANCE;
import static com.google.devtools.mobileharness.shared.constant.LogRecordImportance.Importance.IMPORTANT;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ListMultimap;
import com.google.common.flogger.FluentLogger;
import com.google.common.io.Files;
import com.google.devtools.mobileharness.api.model.error.ExtErrorId;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.ats.common.SessionHandlerHelper;
import com.google.devtools.mobileharness.infra.ats.common.SessionRequestHandlerUtil;
import com.google.devtools.mobileharness.infra.ats.common.proto.SessionRequestInfo;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.RetryType;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalSessionMetadataJobUtil;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalSessionMetadataUtil;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.platform.android.xts.common.util.XtsDirUtil;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsPropertyName;
import com.google.devtools.mobileharness.platform.android.xts.suite.SuiteTestFilter;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.PreviousResultLoader;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.PreviousResultLoader.TradefedResultFilesBundle;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.RetryArgs;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.RetryCommandLineArgsPreserver;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.RetryGenerator;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.RetryResultMergerHelper;
import com.google.devtools.mobileharness.platform.android.xts.suite.subplan.SubPlan;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import com.google.devtools.mobileharness.shared.util.system.SystemUtil;
import com.google.wireless.qa.mobileharness.shared.api.spec.TradefedTestSpec;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import javax.annotation.Nullable;
import javax.inject.Inject;

/** A creator to create XTS jobs for XTS console only. */
public class ConsoleJobCreator extends XtsJobCreator {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();
  private static final ImmutableList<XtsPropertyName.Job> RETRY_JOB_PROPERTIES =
      ImmutableList.of(
          XtsPropertyName.Job.IS_RUN_RETRY,
          XtsPropertyName.Job.PREV_SESSION_HAS_TF_MODULE,
          XtsPropertyName.Job.PREV_SESSION_HAS_NON_TF_MODULE,
          XtsPropertyName.Job.PREV_SESSION_DEVICE_BUILD_FINGERPRINT,
          XtsPropertyName.Job.PREV_SESSION_DEVICE_BUILD_FINGERPRINT_UNALTERED,
          XtsPropertyName.Job.PREV_SESSION_DEVICE_VENDOR_BUILD_FINGERPRINT);

  private final PreviousResultLoader previousResultLoader;

  @Inject
  ConsoleJobCreator(
      SessionRequestHandlerUtil sessionRequestHandlerUtil,
      LocalFileUtil localFileUtil,
      PreviousResultLoader previousResultLoader,
      RetryGenerator retryGenerator,
      ModuleShardingArgsGenerator moduleShardingArgsGenerator,
      SystemUtil systemUtil) {
    super(
        sessionRequestHandlerUtil,
        localFileUtil,
        retryGenerator,
        moduleShardingArgsGenerator,
        systemUtil);

    this.previousResultLoader = previousResultLoader;
  }

  @Override
  public ImmutableList<JobInfo> createXtsTradefedTestJob(
      SessionRequestInfo sessionRequestInfo,
      ImmutableSet<String> dynamicMctsModules,
      boolean skipDynamicMctsJob)
      throws MobileHarnessException, InterruptedException {
    ImmutableList<JobInfo> retryJobs =
        super.createXtsTradefedTestJob(sessionRequestInfo, dynamicMctsModules, skipDynamicMctsJob);
    if (!SessionHandlerHelper.isRunRetry(sessionRequestInfo.getTestPlan())
        || !sessionRequestInfo.hasIncrementalResultStoreDir()) {
      return retryJobs;
    }
    Optional<IncrementalSessionMetadata> parentMetadata =
        getPrevSessionMetadata(sessionRequestInfo);
    if (parentMetadata.isEmpty()) {
      return retryJobs;
    }
    Path parentResultDir =
        XtsDirUtil.getXtsResultsDir(
                Path.of(sessionRequestInfo.getXtsRootDir()), sessionRequestInfo.getXtsType())
            .resolve(sessionRequestInfo.getRetrySessionResultDirName());
    ImmutableList<String> pendingTfJobNames =
        IncrementalSessionMetadataUtil.resolvePendingTfJobNames(
            parentMetadata.get(), parentResultDir);
    if (pendingTfJobNames.isEmpty()) {
      return retryJobs;
    }
    if (!isPlainRetry(sessionRequestInfo)) {
      logger
          .atInfo()
          .with(IMPORTANCE, IMPORTANT)
          .log(
              "Tradefed job(s) %s have not run yet and are not part of this retry. Run \"retry\""
                  + " without filters or --retry-type failed to run them.",
              pendingTfJobNames);
      return retryJobs;
    }
    // A pending job never wrote invocation.pb, so its modules are unknown and omitted from the
    // retry subplan. Re-create it from the parent's original command line so Tradefed plans those
    // modules itself.
    Optional<SessionRequestInfo> restoredRequest =
        buildRestoredFirstRunRequest(sessionRequestInfo, parentMetadata.get());
    if (restoredRequest.isEmpty()) {
      return retryJobs;
    }
    ImmutableList<JobInfo> firstRunJobs =
        super.createXtsTradefedTestJob(
            restoredRequest.get(), dynamicMctsModules, skipDynamicMctsJob);
    return replacePendingJobs(retryJobs, firstRunJobs, pendingTfJobNames);
  }

  private static boolean isPlainRetry(SessionRequestInfo sessionRequestInfo) {
    return (!sessionRequestInfo.hasRetryType()
            || sessionRequestInfo.getRetryType() == RetryType.NOT_EXECUTED)
        && sessionRequestInfo.getModuleNamesList().isEmpty()
        && !sessionRequestInfo.hasTestName()
        && sessionRequestInfo.getIncludeFiltersList().isEmpty()
        && sessionRequestInfo.getExcludeFiltersList().isEmpty()
        && sessionRequestInfo.getStrictIncludeFiltersList().isEmpty()
        && sessionRequestInfo.getModuleMetadataIncludeFiltersMap().isEmpty()
        && sessionRequestInfo.getModuleMetadataExcludeFiltersMap().isEmpty()
        && sessionRequestInfo.getExcludeRunnersList().isEmpty();
  }

  private Optional<SessionRequestInfo> buildRestoredFirstRunRequest(
      SessionRequestInfo retryRequest, IncrementalSessionMetadata parentMetadata)
      throws MobileHarnessException {
    Optional<SessionRequestInfo.Builder> restoredOpt =
        RetryCommandLineArgsPreserver.restoreFirstRunScopeAndArgs(
            retryRequest, parentMetadata.getCommandLineArgs());
    if (restoredOpt.isEmpty()) {
      return Optional.empty();
    }
    SessionRequestInfo.Builder restored = restoredOpt.get();
    if (!restored.hasSkipDeviceInfo()) {
      restored.setSkipDeviceInfo(true);
    }
    if (!parentMetadata.getSubplanTfIncludeFiltersList().isEmpty()
        || !parentMetadata.getSubplanTfExcludeFiltersList().isEmpty()
        || !parentMetadata.getSubplanTfStrictIncludeFiltersList().isEmpty()) {
      SubPlan savedSubPlan = new SubPlan();
      parentMetadata.getSubplanTfIncludeFiltersList().forEach(savedSubPlan::addIncludeFilter);
      parentMetadata.getSubplanTfExcludeFiltersList().forEach(savedSubPlan::addExcludeFilter);
      parentMetadata
          .getSubplanTfStrictIncludeFiltersList()
          .forEach(savedSubPlan::addStrictIncludeFilter);
      Path subPlanPath =
          serializeRetrySubPlan(
              XtsDirUtil.getXtsSubPlansDir(
                  Path.of(retryRequest.getXtsRootDir()), retryRequest.getXtsType()),
              savedSubPlan,
              "orig");
      restored.setSubPlanName(Files.getNameWithoutExtension(subPlanPath.getFileName().toString()));
    }
    return Optional.of(restored.build());
  }

  private static ImmutableList<JobInfo> replacePendingJobs(
      ImmutableList<JobInfo> retryJobs,
      ImmutableList<JobInfo> firstRunJobs,
      ImmutableList<String> pendingTfJobNames) {
    Map<String, JobInfo> firstRunByName = new HashMap<>();
    firstRunJobs.forEach(job ->
        firstRunByName.putIfAbsent(IncrementalSessionMetadataJobUtil.tfJobStoreName(job), job));
    ImmutableList.Builder<JobInfo> combined = ImmutableList.builder();
    for (JobInfo retryJob : retryJobs) {
      String storeName = IncrementalSessionMetadataJobUtil.tfJobStoreName(retryJob);
      JobInfo firstRunJob =
          pendingTfJobNames.contains(storeName) ? firstRunByName.get(storeName) : null;
      if (firstRunJob != null) {
        RETRY_JOB_PROPERTIES.forEach(key ->
            retryJob
                .properties()
                .getOptional(key)
                .ifPresent(v -> firstRunJob.properties().add(key, v)));
        combined.add(firstRunJob);
      } else {
        combined.add(retryJob);
      }
    }
    return combined.build();
  }

  @Override
  public void onMainJobsCreated(
      SessionRequestInfo sessionRequestInfo,
      ImmutableList<JobInfo> tradefedJobs,
      ImmutableList<JobInfo> nonTradefedJobs)
      throws MobileHarnessException {
    ConsoleSessionMetadataRecorder.recordIfEnabled(
        sessionRequestInfo, tradefedJobs, nonTradefedJobs, getRetrySubPlan(sessionRequestInfo));
    seedBaselineIfRetry(sessionRequestInfo);
  }

  private void seedBaselineIfRetry(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException {
    if (!sessionRequestInfo.hasIncrementalResultStoreDir()
        || !SessionHandlerHelper.isRunRetry(sessionRequestInfo.getTestPlan())) {
      return;
    }
    Result previousResult =
        previousResultLoader.loadPreviousResult(
            XtsDirUtil.getXtsResultsDir(
                Path.of(sessionRequestInfo.getXtsRootDir()), sessionRequestInfo.getXtsType()),
            /* previousSessionIndex= */ null,
            sessionRequestInfo.getRetrySessionResultDirName());
    Result baseline = RetryResultMergerHelper.markTestsCached(previousResult);
    Path baselinePath =
        Path.of(sessionRequestInfo.getIncrementalResultStoreDir())
            .resolve(XtsConstants.INCREMENTAL_BASELINE_FILE_NAME);
    try {
      IncrementalSessionMetadataUtil.writeIfAbsent(baseline, baselinePath);
    } catch (IOException e) {
      throw new MobileHarnessException(
          ExtErrorId.TEST_RECORD_WRITE_PROTO_FILE_ERROR,
          String.format("Failed to write incremental baseline to [%s]", baselinePath),
          e);
    }
  }

  @Override
  protected void configureTradefedJobInfo(SessionRequestInfo sessionRequestInfo, JobInfo jobInfo) {
    if (sessionRequestInfo.hasXtsLogRootPath()) {
      jobInfo.params().add("xts_log_root_path", sessionRequestInfo.getXtsLogRootPath());
    }
    if (sessionRequestInfo.hasIncrementalResultStoreDir()) {
      jobInfo
          .params()
          .add("incremental_result_store_dir", sessionRequestInfo.getIncrementalResultStoreDir());
    }
    jobInfo
        .params()
        .add("disable_tf_result_log", Boolean.toString(Flags.xtsDisableTfResultLog.getNonNull()));
  }

  @Override
  protected void injectEnvSpecificProperties(
      SessionRequestInfo sessionRequestInfo, Map<String, String> driverParams, int jobDeviceCount) {
    driverParams.put("xts_root_dir", sessionRequestInfo.getXtsRootDir());
  }

  @Override
  protected Optional<Path> getPrevSessionTestReportProperties(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException {
    return previousResultLoader.getPrevSessionTestReportProperties(
        XtsDirUtil.getXtsResultsDir(
            Path.of(sessionRequestInfo.getXtsRootDir()), sessionRequestInfo.getXtsType()),
        sessionRequestInfo.hasRetrySessionIndex()
            ? sessionRequestInfo.getRetrySessionIndex()
            : null,
        sessionRequestInfo.hasRetrySessionResultDirName()
            ? sessionRequestInfo.getRetrySessionResultDirName()
            : null);
  }

  @Override
  protected Optional<IncrementalSessionMetadata> getPrevSessionMetadata(
      SessionRequestInfo sessionRequestInfo) throws MobileHarnessException {
    return previousResultLoader.getPrevSessionIncrementalMetadata(
        XtsDirUtil.getXtsResultsDir(
            Path.of(sessionRequestInfo.getXtsRootDir()), sessionRequestInfo.getXtsType()),
        sessionRequestInfo.hasRetrySessionIndex()
            ? sessionRequestInfo.getRetrySessionIndex()
            : null,
        sessionRequestInfo.hasRetrySessionResultDirName()
            ? sessionRequestInfo.getRetrySessionResultDirName()
            : null);
  }

  @Override
  protected SubPlan prepareRunRetrySubPlan(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException {
    return prepareRunRetrySubPlan(
        Path.of(sessionRequestInfo.getXtsRootDir()),
        sessionRequestInfo.getXtsType(),
        sessionRequestInfo.hasRetrySessionIndex()
            ? sessionRequestInfo.getRetrySessionIndex()
            : null,
        sessionRequestInfo.hasRetrySessionResultDirName()
            ? sessionRequestInfo.getRetrySessionResultDirName()
            : null,
        sessionRequestInfo.hasRetryType() ? sessionRequestInfo.getRetryType() : null,
        ImmutableList.copyOf(sessionRequestInfo.getIncludeFiltersList()),
        ImmutableList.copyOf(sessionRequestInfo.getExcludeFiltersList()),
        getNonTfModules(sessionRequestInfo.getV2ConfigsMapMap()),
        ImmutableList.copyOf(sessionRequestInfo.getModuleNamesList()));
  }

  private SubPlan prepareRunRetrySubPlan(
      Path xtsRootDir,
      String xtsType,
      @Nullable Integer previousSessionIndex,
      @Nullable String previousSessionResultDirName,
      @Nullable RetryType retryType,
      ImmutableList<String> passedInIncludeFilters,
      ImmutableList<String> passedInExcludeFilters,
      ImmutableSet<String> allNonTradefedModules,
      ImmutableList<String> passedInModules)
      throws MobileHarnessException {
    RetryArgs.Builder retryArgs =
        RetryArgs.builder()
            .setResultsDir(XtsDirUtil.getXtsResultsDir(xtsRootDir, xtsType))
            .setPassedInExcludeFilters(
                passedInExcludeFilters.stream()
                    .map(SuiteTestFilter::create)
                    .collect(toImmutableSet()))
            .setPassedInIncludeFilters(
                passedInIncludeFilters.stream()
                    .map(SuiteTestFilter::create)
                    .collect(toImmutableSet()))
            .setAllNonTfModules(allNonTradefedModules);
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
    return generateRetrySubPlan(retryArgs.build());
  }

  @Override
  protected void injectTfRunRetryFiles(
      SessionRequestInfo sessionRequestInfo,
      Map<String, String> driverParams,
      ListMultimap<String, String> jobFiles)
      throws MobileHarnessException {
    TradefedResultFilesBundle tfRunRetryFilesBundle =
        findTfRunRetryFilesBundle(
            Path.of(sessionRequestInfo.getXtsRootDir()),
            sessionRequestInfo.getXtsType(),
            sessionRequestInfo.hasRetrySessionIndex()
                ? sessionRequestInfo.getRetrySessionIndex()
                : null,
            sessionRequestInfo.hasRetrySessionResultDirName()
                ? sessionRequestInfo.getRetrySessionResultDirName()
                : null);
    driverParams.put(
        "prev_session_test_result_xml",
        tfRunRetryFilesBundle.testResultXml().toAbsolutePath().toString());
    // It uses jobFiles here instead of driverParams as driverParams doesn't work well with list of
    // files.
    jobFiles.putAll(
        TradefedTestSpec.TAG_PREV_SESSION_TEST_RECORD_PB_FILES,
        tfRunRetryFilesBundle.testRecordProtoFiles().stream()
            .map(Path::toAbsolutePath)
            .map(Path::toString)
            .collect(toImmutableList()));
  }

  private TradefedResultFilesBundle findTfRunRetryFilesBundle(
      Path xtsRootDir,
      String xtsType,
      @Nullable Integer previousSessionIndex,
      @Nullable String previousSessionResultDirName)
      throws MobileHarnessException {
    return previousResultLoader
        .getPrevSessionResultFilesBundle(
            XtsDirUtil.getXtsResultsDir(xtsRootDir, xtsType),
            previousSessionIndex,
            previousSessionResultDirName)
        .orElseThrow(() ->
            new MobileHarnessException(
                InfraErrorId.ATSC_RUN_RETRY_COMMAND_PREV_SESSION_MISS_RESULT_FILES,
                String.format(
                    "Session %s misses test-record proto files and the test_result.xml file,"
                        + " not able to retry it",
                    previousSessionIndex)));
  }

  @Override
  protected Path prepareRunRetryTfSubPlanXmlFile(
      SessionRequestInfo sessionRequestInfo, SubPlan subPlan) throws MobileHarnessException {
    Path xtsSubPlansDir =
        XtsDirUtil.getXtsSubPlansDir(
            Path.of(sessionRequestInfo.getXtsRootDir()), sessionRequestInfo.getXtsType());

    return serializeRetrySubPlan(
        xtsSubPlansDir,
        subPlan,
        String.format(
            "#%s",
            sessionRequestInfo.hasRetrySessionResultDirName()
                ? sessionRequestInfo.getRetrySessionResultDirName()
                : String.valueOf(
                    Optional.ofNullable(
                            sessionRequestInfo.hasRetrySessionIndex()
                                ? sessionRequestInfo.getRetrySessionIndex()
                                : null)
                        .orElseThrow())));
  }
}
