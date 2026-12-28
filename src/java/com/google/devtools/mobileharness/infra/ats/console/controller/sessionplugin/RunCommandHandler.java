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

package com.google.devtools.mobileharness.infra.ats.console.controller.sessionplugin;

import static com.google.common.base.Ascii.toUpperCase;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static com.google.devtools.mobileharness.shared.constant.LogRecordImportance.IMPORTANCE;
import static com.google.devtools.mobileharness.shared.constant.LogRecordImportance.Importance.IMPORTANT;
import static com.google.devtools.mobileharness.shared.util.time.TimeUtils.toProtoDuration;
import static java.util.Arrays.stream;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Ascii;
import com.google.common.collect.ArrayListMultimap;
import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ListMultimap;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.ats.common.SessionHandlerHelper;
import com.google.devtools.mobileharness.infra.ats.common.SessionRequestHandlerUtil;
import com.google.devtools.mobileharness.infra.ats.common.SessionRequestInfoUtil;
import com.google.devtools.mobileharness.infra.ats.common.SessionResultHandlerUtil;
import com.google.devtools.mobileharness.infra.ats.common.proto.FilterValues;
import com.google.devtools.mobileharness.infra.ats.common.proto.SessionRequestInfo;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.DeviceInfo;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.RetryType;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.ShardingMode;
import com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto.AtsSessionPluginOutput;
import com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto.AtsSessionPluginOutput.Failure;
import com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto.AtsSessionPluginOutput.Success;
import com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto.DeviceType;
import com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto.RunCommand;
import com.google.devtools.mobileharness.infra.ats.console.controller.proto.SessionPluginProto.RunCommandState;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalSessionMetadataJobUtil;
import com.google.devtools.mobileharness.infra.ats.console.result.incremental.IncrementalSessionMetadataUtil;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata.PlannedModule;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.ReportProto.Result;
import com.google.devtools.mobileharness.infra.ats.console.util.verifier.VerifierResultHelper;
import com.google.devtools.mobileharness.infra.client.longrunningservice.constant.SessionProperties;
import com.google.devtools.mobileharness.infra.client.longrunningservice.model.SessionInfo;
import com.google.devtools.mobileharness.platform.android.xts.common.util.XtsDirUtil;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsPropertyName.Job;
import com.google.devtools.mobileharness.platform.android.xts.suite.TestSuiteInfoProvider;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.time.TimeUtils;
import com.google.wireless.qa.mobileharness.shared.constant.PropertyName.Test;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.proto.Job.TestStatus;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map.Entry;
import java.util.Optional;
import javax.inject.Inject;

/** Handler for "run" commands. */
class RunCommandHandler {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private final SessionRequestHandlerUtil sessionRequestHandlerUtil;
  private final SessionResultHandlerUtil sessionResultHandlerUtil;
  private final LocalFileUtil localFileUtil;
  private final SessionInfo sessionInfo;
  private final VerifierResultHelper verifierResultHelper;

  /** Set in {@link #initialize}. */
  private volatile boolean initialized;

  /** Set in {@link #initialize}. Present if {@link #initialized} is true. */
  private volatile SessionRequestInfo sessionRequestInfo;

  /** Set in {@link #initialize}. Present if {@link #initialized} is true. */
  private volatile String timestampDirName;

  @Inject
  RunCommandHandler(
      LocalFileUtil localFileUtil,
      SessionRequestHandlerUtil sessionRequestHandlerUtil,
      SessionResultHandlerUtil sessionResultHandlerUtil,
      SessionInfo sessionInfo,
      VerifierResultHelper verifierResultHelper) {
    this.localFileUtil = localFileUtil;
    this.sessionRequestHandlerUtil = sessionRequestHandlerUtil;
    this.sessionResultHandlerUtil = sessionResultHandlerUtil;
    this.sessionInfo = sessionInfo;
    this.verifierResultHelper = verifierResultHelper;
  }

  void initialize(RunCommand command) throws MobileHarnessException, InterruptedException {
    timestampDirName = XtsDirUtil.generateTimestampDirName();
    sessionRequestInfo = generateSessionRequestInfo(command);
    initialized = true;
  }

  /** Returns the prepared {@link SessionRequestInfo} for the current run command. */
  SessionRequestInfo getSessionRequestInfo() {
    return sessionRequestInfo;
  }

  /**
   * Copies xTS tradefed and non-tradefed generated logs/results into proper locations within the
   * given xts root dir.
   */
  void handleResultProcessing(
      RunCommand command, RunCommandState runCommandState, boolean sessionCancelled)
      throws MobileHarnessException, InterruptedException {
    if (!initialized) {
      return;
    }
    logger
        .atInfo()
        .with(IMPORTANCE, IMPORTANT)
        .log(
            "Command [%s] is done and start to handle result which may take several minutes"
                + " based on the session scale.",
            runCommandState.getCommandId());

    List<JobInfo> allJobs = sessionInfo.getAllJobs();
    Path resultDir = null;
    Path logDir = null;
    Result result = null;
    Path xtsRootDir = Path.of(command.getXtsRootDir());
    String xtsType = command.getXtsType();
    Path resultsDir = XtsDirUtil.getXtsResultsDir(xtsRootDir, xtsType);
    try {
      if (!localFileUtil.isDirExist(command.getXtsRootDir())) {
        logger.atInfo().log(
            "xTS root dir [%s] doesn't exist, skip processing result.", command.getXtsRootDir());
        return;
      }
      resultDir = resultsDir.resolve(timestampDirName);
      Path logsDir = XtsDirUtil.getXtsLogsDir(xtsRootDir, xtsType);
      logDir = logsDir.resolve(timestampDirName);
      result =
          sessionResultHandlerUtil
              .processResult(
                  resultDir,
                  logDir,
                  resultsDir.resolve("latest"),
                  logsDir.resolve("latest"),
                  allJobs,
                  sessionRequestInfo)
              .orElse(null);
      if (command.getEnableCtsVerifierResultReporter() && result != null) {
        ImmutableSet<String> serials =
            allJobs.stream()
                .flatMap(jobInfo -> jobInfo.tests().getAll().values().stream())
                .map(testInfo -> testInfo.properties().getOptional(Test.DEVICE_ID_LIST))
                .filter(Optional::isPresent)
                .flatMap(ids -> stream(ids.get().split(",")))
                .collect(toImmutableSet());
        logger.atInfo().with(IMPORTANCE, IMPORTANT).log("Push cts-v-host results to %s", serials);
        verifierResultHelper.pushResults(serials, result, xtsRootDir, resultDir);
      }
      maybeWriteSessionEndMarker(allJobs, sessionCancelled);
    } finally {
      sessionResultHandlerUtil.cleanUpJobGenDirs(allJobs);
      if (sessionRequestInfo.hasSubPlanNameBackup()) {
        Path subPlanBackupPath =
            SessionHandlerHelper.getSubPlanFilePath(
                xtsRootDir, xtsType, sessionRequestInfo.getSubPlanNameBackup());
        logger.atInfo().log("Deleting subplan backup file %s", subPlanBackupPath);
        localFileUtil.removeFileOrDir(subPlanBackupPath);
      }

      String invocationSummaryText = "";
      boolean foundInvocationSummaryFile = false;
      if (resultDir != null && localFileUtil.isDirExist(resultDir)) {
        String invocationSummaryFile =
            resultDir
                .resolve(XtsConstants.INVOCATION_SUMMARY_FILE_NAME)
                .toAbsolutePath()
                .toString();
        if (localFileUtil.isFileExist(invocationSummaryFile)) {
          foundInvocationSummaryFile = true;
          invocationSummaryText = localFileUtil.readFile(invocationSummaryFile);
          int startIndex = invocationSummaryText.indexOf("==");
          if (startIndex > -1) {
            invocationSummaryText = invocationSummaryText.substring(startIndex);
          }
        }
      }
      if (!foundInvocationSummaryFile) {
        logger.atInfo().log(
            "Not found existing invocation summary file under result dir [%s]", resultDir);
        invocationSummaryText =
            sessionResultHandlerUtil.createXtsInvocationSummaryText(
                allJobs, result, resultDir, logDir, /* previousResult= */ null);
      }
      boolean isSessionCompleted = sessionResultHandlerUtil.isSessionCompleted(allJobs);
      String sessionSummary =
          String.format(
              "run_command session_id: [%s], command_id: [%s], result: %s.\n"
                  + "command_line_args: %s\n\n%s",
              sessionInfo.getSessionId(),
              runCommandState.getCommandId(),
              isSessionCompleted ? "COMPLETED" : "ERROR",
              command.getInitialState().getCommandLineArgs(),
              invocationSummaryText);

      sessionInfo.setSessionPluginOutput(
          oldOutput -> {
            AtsSessionPluginOutput.Builder builder =
                oldOutput == null ? AtsSessionPluginOutput.newBuilder() : oldOutput.toBuilder();
            if (isSessionCompleted) {
              builder.setSuccess(Success.newBuilder().setOutputMessage(sessionSummary).build());
            } else {
              builder.setFailure(Failure.newBuilder().setErrorMessage(sessionSummary).build());
            }
            return builder.build();
          },
          AtsSessionPluginOutput.class);
    }
  }

  private void maybeWriteSessionEndMarker(List<JobInfo> allJobs, boolean sessionCancelled) {
    if (!sessionRequestInfo.hasIncrementalResultStoreDir() || sessionCancelled) {
      return;
    }
    Path storeDir = Path.of(sessionRequestInfo.getIncrementalResultStoreDir());
    Optional<IncrementalSessionMetadata> metadata =
        IncrementalSessionMetadataUtil.readFromStoreDirIfPresent(storeDir);
    if (metadata.isEmpty() || !shouldWriteSessionEndMarker(storeDir, metadata.get(), allJobs)) {
      return;
    }
    writeSessionEndMarker(storeDir.resolve(XtsConstants.INCREMENTAL_SESSION_END_FILE_NAME));
  }

  private static boolean shouldWriteSessionEndMarker(
      Path storeDir, IncrementalSessionMetadata metadata, List<JobInfo> allJobs) {
    ListMultimap<String, JobInfo> tfJobsByName = ArrayListMultimap.create();
    ListMultimap<PlannedModule, JobInfo> nonTfJobsByModule = ArrayListMultimap.create();
    for (JobInfo jobInfo : allJobs) {
      if (jobInfo.properties().getBoolean(Job.IS_XTS_TF_JOB).orElse(false)) {
        tfJobsByName.put(IncrementalSessionMetadataJobUtil.tfJobStoreName(jobInfo), jobInfo);
      } else if (jobInfo.properties().getBoolean(Job.IS_XTS_NON_TF_JOB).orElse(false)
          && jobInfo.properties().has(SessionHandlerHelper.XTS_MODULE_NAME_PROP)) {
        nonTfJobsByModule.put(IncrementalSessionMetadataJobUtil.plannedModule(jobInfo), jobInfo);
      }
    }

    for (String expectedTfJobName : metadata.getExpectedTfJobNamesList()) {
      List<JobInfo> jobs = tfJobsByName.get(expectedTfJobName);
      if (jobs.isEmpty() || jobs.stream().anyMatch(job -> job.status().get() != TestStatus.DONE)) {
        return false;
      }
      boolean hasInvocationFile =
          Files.isRegularFile(
              storeDir
                  .resolve(expectedTfJobName)
                  .resolve(XtsConstants.INCREMENTAL_INVOCATION_FILE_NAME),
              LinkOption.NOFOLLOW_LINKS);
      boolean hasCompletedTestResult =
          jobs.stream()
              .flatMap(job -> job.tests().getAll().values().stream())
              .anyMatch(test ->
                  SessionResultHandlerUtil.COMPLETED_RESULTS.contains(
                      test.resultWithCause().get().type()));
      if (!hasInvocationFile && !hasCompletedTestResult) {
        return false;
      }
    }

    for (PlannedModule expectedModule : metadata.getExpectedNonTfModulesList()) {
      List<JobInfo> jobs = nonTfJobsByModule.get(expectedModule);
      if (jobs.isEmpty() || jobs.stream().anyMatch(job -> job.status().get() != TestStatus.DONE)) {
        return false;
      }
    }
    return true;
  }

  private static void writeSessionEndMarker(Path sessionEndPath) {
    try {
      Files.createFile(sessionEndPath);
    } catch (FileAlreadyExistsException e) {
      // Already written by an earlier attempt.
    } catch (IOException e) {
      logger.atWarning().withCause(e).log(
          "Failed to write incremental session end marker to [%s].", sessionEndPath);
    }
  }

  /** Handles post-processing when a non-Tradefed xTS job completes. */
  void handleNonTradefedJobEnd(JobInfo jobInfo) throws MobileHarnessException {
    sessionResultHandlerUtil.handleNonTradefedJobEnd(jobInfo);
  }

  @VisibleForTesting
  SessionRequestInfo generateSessionRequestInfo(RunCommand runCommand)
      throws MobileHarnessException, InterruptedException {
    SessionRequestInfo.Builder builder =
        SessionRequestInfo.newBuilder()
            .setTestPlan(runCommand.getTestPlan())
            .setXtsRootDir(runCommand.getXtsRootDir())
            .setXtsType(runCommand.getXtsType())
            .setEnableModuleParameter(true)
            .setEnableModuleOptionalParameter(false)
            .setCommandLineArgs(runCommand.getInitialState().getCommandLineArgs())
            .addAllDeviceSerials(runCommand.getDeviceSerialList())
            .addAllExcludeDeviceSerials(runCommand.getExcludeDeviceSerialList())
            .addAllProductTypes(runCommand.getProductTypeList())
            .putAllDeviceProperties(runCommand.getDevicePropertyMap())
            .addAllModuleNames(runCommand.getModuleNameList())
            .setHtmlInZip(runCommand.getHtmlInZip())
            .setReportSystemCheckers(runCommand.getReportSystemCheckers())
            .addAllIncludeFilters(runCommand.getIncludeFilterList())
            .addAllExcludeFilters(runCommand.getExcludeFilterList())
            .addAllStrictIncludeFilters(runCommand.getStrictIncludeFilterList())
            .addAllModuleArgs(runCommand.getModuleArgList())
            .addAllExtraArgs(runCommand.getExtraArgList())
            .putAllXtsSuiteInfo(runCommand.getXtsSuiteInfoMap())
            .setTestSuiteInfo(
                TestSuiteInfoProvider.getTestSuiteInfo(
                    runCommand.getXtsRootDir(), runCommand.getXtsType()))
            .addAllExcludeRunners(runCommand.getExcludeRunnerList())
            .setStartTimeout(
                toProtoDuration(TimeUtils.toJavaDuration(runCommand.getJobStartTimeout())));
    ImmutableMultimap.Builder<String, String> moduleMetadataIncludeFilters =
        ImmutableMultimap.builder();
    runCommand
        .getModuleMetadataIncludeFilterList()
        .forEach(entry -> moduleMetadataIncludeFilters.put(entry.getKey(), entry.getValue()));
    builder.putAllModuleMetadataIncludeFilters(
        moduleMetadataIncludeFilters.build().asMap().entrySet().stream()
            .collect(
                toImmutableMap(
                    Entry::getKey,
                    e -> FilterValues.newBuilder().addAllValues(e.getValue()).build())));
    ImmutableMultimap.Builder<String, String> moduleMetadataExcludeFilters =
        ImmutableMultimap.builder();
    runCommand
        .getModuleMetadataExcludeFilterList()
        .forEach(entry -> moduleMetadataExcludeFilters.put(entry.getKey(), entry.getValue()));
    builder.putAllModuleMetadataExcludeFilters(
        moduleMetadataExcludeFilters.build().asMap().entrySet().stream()
            .collect(
                toImmutableMap(
                    Entry::getKey,
                    e -> FilterValues.newBuilder().addAllValues(e.getValue()).build())));
    if (runCommand.hasSkipDeviceInfo()) {
      builder.setSkipDeviceInfo(runCommand.getSkipDeviceInfo());
    }
    if (runCommand.hasTestName()) {
      builder.setTestName(runCommand.getTestName());
    }
    if (runCommand.hasShardCount()) {
      builder.setShardCount(runCommand.getShardCount());
    }
    if (runCommand.hasPythonPkgIndexUrl()) {
      builder.setPythonPkgIndexUrl(runCommand.getPythonPkgIndexUrl());
    }
    if (runCommand.hasRetrySessionIndex()) {
      builder.setRetrySessionIndex(runCommand.getRetrySessionIndex());
    }
    if (runCommand.hasRetrySessionResultDirName()) {
      builder.setRetrySessionResultDirName(runCommand.getRetrySessionResultDirName());
    }
    if (runCommand.hasRetryType()) {
      builder.setRetryType(RetryType.valueOf(toUpperCase(runCommand.getRetryType())));
    }
    if (runCommand.hasSubPlanName()) {
      builder
          .setSubPlanName(runCommand.getSubPlanName())
          .setSubPlanNameBackup(
              String.format(
                  "%s_backup_%s", runCommand.getSubPlanName(), Instant.now().toEpochMilli()));
    } else if (SessionHandlerHelper.isSvrTestPlan(runCommand.getTestPlan())) {
      builder.setSubPlanName(
          SessionHandlerHelper.getSvrSubPlanFileName(sessionInfo.getSessionId()));
    }
    if (runCommand.getDeviceType() != DeviceType.DEVICE_TYPE_UNSPECIFIED) {
      builder.setDeviceType(
          runCommand.getDeviceType() == DeviceType.EMULATOR
              ? SessionRequestHandlerUtil.ANDROID_LOCAL_EMULATOR_TYPE
              : SessionRequestHandlerUtil.ANDROID_REAL_DEVICE_TYPE);
    }
    if (runCommand.hasMaxBatteryLevel()) {
      builder.setMaxBatteryLevel(runCommand.getMaxBatteryLevel());
    }
    if (runCommand.hasMinBatteryLevel()) {
      builder.setMinBatteryLevel(runCommand.getMinBatteryLevel());
    }
    if (runCommand.hasMaxBatteryTemperature()) {
      builder.setMaxBatteryTemperature(runCommand.getMaxBatteryTemperature());
    }
    if (runCommand.hasMinSdkLevel()) {
      builder.setMinSdkLevel(runCommand.getMinSdkLevel());
    }
    if (runCommand.hasMaxSdkLevel()) {
      builder.setMaxSdkLevel(runCommand.getMaxSdkLevel());
    }
    if (runCommand.getEnableXtsDynamicDownload()) {
      builder.setIsXtsDynamicDownloadEnabled(true);
    }
    if (runCommand.getEnableMoblyResultstoreUpload()) {
      builder.setIsMoblyResultstoreUploadEnabled(true);
    }
    if (runCommand.hasBusinessLogicUrl()) {
      builder.setBusinessLogicUrl(runCommand.getBusinessLogicUrl());
    }
    builder
        .setEnableDefaultLogs(runCommand.getEnableDefaultLogs())
        .setEnableTokenSharding(runCommand.getEnableTokenSharding())
        .setIgnoreBusinessLogicFailure(runCommand.getIgnoreBusinessLogicFailure())
        .setSessionId(sessionInfo.getSessionId())
        .setShardingMode(
            runCommand.hasShardingMode()
                    && runCommand.getShardingMode() != ShardingMode.SHARDING_MODE_UNSPECIFIED
                ? runCommand.getShardingMode()
                : ShardingMode.RUNNER);
    if (timestampDirName != null) {
      builder.setXtsLogRootPath(
          XtsDirUtil.getXtsLogsDir(Path.of(runCommand.getXtsRootDir()), runCommand.getXtsType())
              .resolve(timestampDirName)
              .toString());
      if (shouldEnableIncrementalResultReporting(runCommand)) {
        setIncrementalResultStoreDirIfSupported(runCommand, builder);
      }
    }

    sessionInfo
        .getSessionProperty(SessionProperties.PROPERTY_KEY_SESSION_CLIENT_ID)
        .ifPresent(builder::setSessionClientId);

    Optional<DeviceInfo> deviceInfo =
        sessionRequestHandlerUtil.getDeviceInfo(SessionRequestInfoUtil.buildAndValidate(builder));
    deviceInfo.ifPresent(builder::setDeviceInfo);
    return sessionRequestHandlerUtil.addXtsModuleInfo(
        SessionRequestInfoUtil.buildAndValidate(builder));
  }

  private static boolean shouldEnableIncrementalResultReporting(RunCommand runCommand) {
    if (SessionHandlerHelper.isRunRetry(runCommand.getTestPlan())) {
      Path parentResultDir =
          XtsDirUtil.getXtsResultsDir(Path.of(runCommand.getXtsRootDir()), runCommand.getXtsType())
              .resolve(runCommand.getRetrySessionResultDirName());
      return Files.isRegularFile(
          IncrementalSessionMetadataUtil.sessionMetadataPath(parentResultDir),
          LinkOption.NOFOLLOW_LINKS);
    }
    return runCommand.getEnableIncrementalResultReporting();
  }

  /** Sets the incremental result store dir if supported, or warns otherwise. */
  private void setIncrementalResultStoreDirIfSupported(
      RunCommand runCommand, SessionRequestInfo.Builder builder) {
    String xtsType = runCommand.getXtsType();
    boolean isTfRetry =
        SessionHandlerHelper.isRunRetry(runCommand.getTestPlan())
            && SessionHandlerHelper.useTfRetry(
                /* isAtsServerRequest= */ false, xtsType, /* testSuiteVersion= */ null);
    boolean isModuleSharding =
        SessionRequestHandlerUtil.shouldEnableModuleSharding(builder.build());
    if (!XtsConstants.INCREMENTAL_RESULT_REPORTING_XTS_TYPES.contains(Ascii.toLowerCase(xtsType))
        || isModuleSharding
        || isTfRetry) {
      logger
          .atWarning()
          .with(IMPORTANCE, IMPORTANT)
          .log(
              "Incremental result reporting supports only CTS without MODULE sharding or"
                  + " Tradefed retry. Ignoring it (xTS type [%s], sharding mode [%s], Tradefed"
                  + " retry [%s]).",
              xtsType, builder.getShardingMode(), isTfRetry);
      return;
    }
    // In the session result dir, so that it outlives the Tradefed work dir.
    builder.setIncrementalResultStoreDir(
        XtsDirUtil.getXtsResultsDir(Path.of(runCommand.getXtsRootDir()), xtsType)
            .resolve(timestampDirName)
            .resolve(XtsConstants.INCREMENTAL_STORE_DIR_NAME)
            .toString());
  }
}
