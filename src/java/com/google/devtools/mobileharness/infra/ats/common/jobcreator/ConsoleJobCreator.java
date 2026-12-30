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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ListMultimap;
import com.google.devtools.mobileharness.api.model.error.ExtErrorId;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.ats.common.SessionHandlerHelper;
import com.google.devtools.mobileharness.infra.ats.common.SessionRequestHandlerUtil;
import com.google.devtools.mobileharness.infra.ats.common.proto.SessionRequestInfo;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.RetryType;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalSessionMetadataUtil;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.platform.android.xts.common.util.XtsDirUtil;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.suite.SuiteTestFilter;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.PreviousResultLoader;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.PreviousResultLoader.TradefedResultFilesBundle;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.RetryArgs;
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
import java.util.Map;
import java.util.Optional;
import javax.annotation.Nullable;
import javax.inject.Inject;

/** A creator to create XTS jobs for XTS console only. */
public class ConsoleJobCreator extends XtsJobCreator {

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
