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
import static com.google.common.primitives.Ints.saturatedCast;
import static com.google.devtools.mobileharness.shared.util.time.TimeUtils.toJavaDuration;
import static java.util.stream.Collectors.joining;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.collect.ArrayListMultimap;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ListMultimap;
import com.google.common.collect.Sets;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.api.model.error.ErrorId;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessExceptionFactory;
import com.google.devtools.mobileharness.infra.ats.common.SessionHandlerHelper;
import com.google.devtools.mobileharness.infra.ats.common.SessionRequestHandlerUtil;
import com.google.devtools.mobileharness.infra.ats.common.SessionRequestHandlerUtil.TradefedJobInfo;
import com.google.devtools.mobileharness.infra.ats.common.proto.SessionRequestInfo;
import com.google.devtools.mobileharness.infra.ats.console.result.proto.IncrementalSessionMetadata;
import com.google.devtools.mobileharness.platform.android.xts.common.util.XtsDirUtil;
import com.google.devtools.mobileharness.platform.android.xts.config.ConfigurationUtil;
import com.google.devtools.mobileharness.platform.android.xts.config.ConfigurationXmlParser;
import com.google.devtools.mobileharness.platform.android.xts.config.ModuleConfigurationHelper;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.ConfigurationProto.Configuration;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.ConfigurationProto.TargetPreparer;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsPropertyName;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsPropertyName.Job;
import com.google.devtools.mobileharness.platform.android.xts.suite.TestReportPropertiesUtil;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.RetryArgs;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.RetryCommandLineArgsPreserver;
import com.google.devtools.mobileharness.platform.android.xts.suite.retry.RetryGenerator;
import com.google.devtools.mobileharness.platform.android.xts.suite.subplan.SubPlan;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import com.google.devtools.mobileharness.shared.util.jobconfig.JobInfoCreator;
import com.google.devtools.mobileharness.shared.util.system.SystemUtil;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.wireless.qa.mobileharness.shared.api.decorator.constant.PhaseSkippableDecoratorConstants;
import com.google.wireless.qa.mobileharness.shared.api.metadata.DriverDecoratorMetadata;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.proto.Job.Priority;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig.DeviceList;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig.Driver;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig.StringList;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import javax.annotation.Nullable;

/** A creator to create XTS tradefed jobs and non tradefed jobs. */
public abstract class XtsJobCreator {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final Gson GSON = new Gson();

  private static final ImmutableSet<ErrorId> SKIPPABLE_ERROR_IDS =
      ImmutableSet.of(
          InfraErrorId.ATSC_TF_RETRY_WITHOUT_TF_MODULE,
          InfraErrorId.ATS_SERVER_TF_RETRY_WITHOUT_TF_MODULE,
          InfraErrorId.OLCS_NO_CORRESPONDING_FILTER_FOUND_IN_SUBPLAN,
          InfraErrorId.OLCS_NO_FILTER_FOUND_IN_RETRY_SUBPLAN,
          InfraErrorId.XTS_NO_MATCHED_NON_TRADEFED_MODULES,
          InfraErrorId.XTS_NO_MATCHED_TRADEFED_MODULES,
          InfraErrorId.XTS_NO_MATCHED_NON_TF_MODULES_TO_RETRY);

  private static final ImmutableSet<String> DYNAMIC_MCTS_SUPPORTED_CTS_TEST_PLANS =
      ImmutableSet.of(
          "cts", "cts-desktop", "cts-sim", "cts-system", "cts-validation", "incremental-deqp");

  /**
   * Shared library directories under testcases that published MCTS test lists include starting with
   * 2026-08, but that are not test modules.
   */
  private static final ImmutableSet<String> NON_MODULE_TESTCASES_DIRS =
      ImmutableSet.of("lib", "lib64");

  private final SessionRequestHandlerUtil sessionRequestHandlerUtil;
  protected final LocalFileUtil localFileUtil;
  private final RetryGenerator retryGenerator;
  private final ModuleShardingArgsGenerator moduleShardingArgsGenerator;
  private final SystemUtil systemUtil;

  /** Retry contexts keyed by session requests. */
  private final ConcurrentHashMap<SessionRequestInfo, RetryContext> retryContexts =
      new ConcurrentHashMap<>();

  protected XtsJobCreator(
      SessionRequestHandlerUtil sessionRequestHandlerUtil,
      LocalFileUtil localFileUtil,
      RetryGenerator retryGenerator,
      ModuleShardingArgsGenerator moduleShardingArgsGenerator,
      SystemUtil systemUtil) {
    this.sessionRequestHandlerUtil = sessionRequestHandlerUtil;
    this.localFileUtil = localFileUtil;
    this.retryGenerator = retryGenerator;
    this.moduleShardingArgsGenerator = moduleShardingArgsGenerator;
    this.systemUtil = systemUtil;
  }

  public static boolean isSkippableException(MobileHarnessException e) {
    return SKIPPABLE_ERROR_IDS.contains(e.getErrorId());
  }

  /**
   * Creates Tradefed jobs based on the given {@link SessionRequestInfo}.
   *
   * @param sessionRequestInfo info about the session request
   * @return a list of Tradefed jobs based on the sharding mode
   */
  public ImmutableList<JobInfo> createXtsTradefedTestJob(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException, InterruptedException {
    return createXtsTradefedTestJob(sessionRequestInfo, ImmutableSet.of());
  }

  /**
   * Creates Tradefed jobs based on the given {@link SessionRequestInfo} and dynamic MCTS modules.
   *
   * @param sessionRequestInfo info about the session request
   * @param dynamicMctsModules canonical set of dynamic MCTS module names downloaded during the
   *     setup job, or empty to fallback to static MCTS modules
   * @return a list of Tradefed jobs based on the sharding mode
   */
  public ImmutableList<JobInfo> createXtsTradefedTestJob(
      SessionRequestInfo sessionRequestInfo, ImmutableSet<String> dynamicMctsModules)
      throws MobileHarnessException, InterruptedException {
    return createXtsTradefedTestJob(
        sessionRequestInfo, dynamicMctsModules, /* skipDynamicMctsJob= */ false);
  }

  /**
   * Creates Tradefed jobs based on the given {@link SessionRequestInfo}, dynamic MCTS modules, and
   * whether the dynamic MCTS job should be skipped.
   *
   * @param sessionRequestInfo info about the session request
   * @param dynamicMctsModules canonical set of dynamic MCTS module names downloaded during the
   *     setup job, or empty to fallback to static MCTS modules
   * @param skipDynamicMctsJob when {@code true} (e.g. the device has no preloaded Mainline modules,
   *     so there is nothing to dynamically download), the dynamic MCTS job is not created and the
   *     jobs are created as if dynamic MCTS were disabled, so all modules (including MCTS modules)
   *     run from the bundled testcases
   * @return a list of Tradefed jobs based on the sharding mode
   */
  public ImmutableList<JobInfo> createXtsTradefedTestJob(
      SessionRequestInfo sessionRequestInfo,
      ImmutableSet<String> dynamicMctsModules,
      boolean skipDynamicMctsJob)
      throws MobileHarnessException, InterruptedException {
    if (sessionRequestInfo.getExcludeRunnersList().stream()
        .anyMatch(runner -> ConfigurationUtil.getSimpleClassName(runner).equals("TradefedTest"))) {
      return ImmutableList.of();
    }

    // Drop shared library directories that published MCTS test lists include under testcases/
    // (starting with 2026-08) so they are not treated as test modules for filtering or routing.
    // XtsRunStrategy links them into both jobs separately.
    ImmutableSet<String> filteredDynamicMctsModules =
        dynamicMctsModules.stream()
            .filter(module -> !NON_MODULE_TESTCASES_DIRS.contains(module))
            .collect(toImmutableSet());

    Optional<ResolvedSubPlan> subPlan = resolveSubPlan(sessionRequestInfo);

    // When dynamic MCTS modules are provided (e.g. after the setup job downloads the canonical
    // test list), filter against those modules; otherwise, fallback to the static MCTS module list.
    // Skip module filtering for NOOP plans, which do not execute xTS test modules.
    ImmutableList<String> tfModules =
        SessionHandlerHelper.isNoopTestPlan(sessionRequestInfo.getTestPlan())
            ? ImmutableList.of()
            : getFilteredTradefedModules(sessionRequestInfo, filteredDynamicMctsModules, subPlan);

    // If the dynamic MCTS job is skipped (e.g. the device has no preloaded Mainline modules),
    // create
    // jobs as if dynamic MCTS were disabled. Otherwise the static xTS job would exclude the MCTS
    // modules (expecting the dynamic MCTS job to run them), and those modules would never run.
    if (!isDynamicMctsEnabled(sessionRequestInfo) || skipDynamicMctsJob) {
      ImmutableList<TradefedJobInfo> tradefedJobInfoList =
          createXtsTradefedTestJobInfo(sessionRequestInfo, tfModules, subPlan);
      ImmutableList.Builder<JobInfo> jobInfos = ImmutableList.builder();
      for (TradefedJobInfo tradefedJobInfo : tradefedJobInfoList) {
        JobInfo jobInfo =
            sessionRequestHandlerUtil.createXtsTradefedTestJob(sessionRequestInfo, tradefedJobInfo);
        configureTradefedJobInfo(sessionRequestInfo, jobInfo);
        jobInfos.add(jobInfo);
      }
      return jobInfos.build();
    }

    ImmutableSet<String> effectiveMctsModules =
        filteredDynamicMctsModules.isEmpty()
            ? Optional.ofNullable(sessionRequestHandlerUtil.getStaticMctsModules())
                .orElse(ImmutableSet.of())
            : filteredDynamicMctsModules;
    // Propagate the downloaded MCTS modules onto the Tradefed jobs so XtsRunStrategy splits test
    // cases with the same list used to route modules here. When no list was downloaded (e.g.
    // Mainline initial release or sessions without a setup job), leave the property unset so
    // XtsRunStrategy keeps its existing fallbacks.
    String dynamicMctsModulesProperty =
        filteredDynamicMctsModules.isEmpty() ? null : String.join(",", filteredDynamicMctsModules);
    ImmutableList.Builder<JobInfo> jobInfos = ImmutableList.builder();

    if (SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo)) {
      // In MODULE sharding mode, each module job runs independently. Create exactly ONE job
      // per module: a DYNAMIC_MCTS job if the module is in effectiveMctsModules, or a STATIC_XTS
      // job otherwise.
      ImmutableList<TradefedJobInfo> tradefedJobInfoList =
          createXtsTradefedTestJobInfo(sessionRequestInfo, tfModules, subPlan);
      for (TradefedJobInfo tradefedJobInfo : tradefedJobInfoList) {
        String moduleName =
            tradefedJobInfo.extraJobProperties().get(XtsPropertyName.Job.FILTERED_TRADEFED_MODULES);
        String jobName =
            moduleName != null && effectiveMctsModules.contains(moduleName)
                ? XtsConstants.DYNAMIC_MCTS_JOB_NAME
                : XtsConstants.STATIC_XTS_JOB_NAME;
        jobInfos.add(
            createDynamicJobInfo(
                sessionRequestInfo, tradefedJobInfo, jobName, dynamicMctsModulesProperty));
      }
    } else if (!sessionRequestInfo.getModuleNamesList().isEmpty()) {
      // When module filters (-m) are specified in RUNNER sharding mode, partition the matched
      // Tradefed modules into static xTS modules and dynamic MCTS modules so each job only passes
      // the -m flags that exist in its testcases directory. Skip creating a job when its module
      // partition is empty to avoid Tradefed throwing HarnessRuntimeException ("No modules found
      // matching <module>").
      ImmutableList<String> staticTfModules =
          tfModules.stream()
              .filter(module -> !effectiveMctsModules.contains(module))
              .collect(toImmutableList());
      ImmutableList<String> dynamicTfModules =
          tfModules.stream().filter(effectiveMctsModules::contains).collect(toImmutableList());
      if (!Flags.runDynamicDownloadMctsOnly.getNonNull() && !staticTfModules.isEmpty()) {
        for (TradefedJobInfo tradefedJobInfo :
            createXtsTradefedTestJobInfo(sessionRequestInfo, staticTfModules, subPlan)) {
          jobInfos.add(
              createDynamicJobInfo(
                  sessionRequestInfo,
                  tradefedJobInfo,
                  XtsConstants.STATIC_XTS_JOB_NAME,
                  dynamicMctsModulesProperty));
        }
      }
      if (!dynamicTfModules.isEmpty()) {
        for (TradefedJobInfo tradefedJobInfo :
            createXtsTradefedTestJobInfo(sessionRequestInfo, dynamicTfModules, subPlan)) {
          jobInfos.add(
              createDynamicJobInfo(
                  sessionRequestInfo,
                  tradefedJobInfo,
                  XtsConstants.DYNAMIC_MCTS_JOB_NAME,
                  dynamicMctsModulesProperty));
        }
      }
    } else {
      // In RUNNER sharding mode, create the static xTS job first (so it runs first) and the dynamic
      // MCTS job across all modules. AtsServerSessionPlugin triggers these jobs one by one,
      // ensuring the static job completes before the dynamic jobs and skipping the dynamic jobs if
      // the static job failed.
      ImmutableList<TradefedJobInfo> tradefedJobInfoList =
          createXtsTradefedTestJobInfo(sessionRequestInfo, tfModules, subPlan);
      ImmutableList<String> dynamicDownloadJobNames;
      if (Flags.runDynamicDownloadMctsOnly.getNonNull()) {
        dynamicDownloadJobNames = ImmutableList.of(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
      } else {
        dynamicDownloadJobNames =
            ImmutableList.of(XtsConstants.STATIC_XTS_JOB_NAME, XtsConstants.DYNAMIC_MCTS_JOB_NAME);
      }
      for (TradefedJobInfo tradefedJobInfo : tradefedJobInfoList) {
        for (String jobName : dynamicDownloadJobNames) {
          jobInfos.add(
              createDynamicJobInfo(
                  sessionRequestInfo, tradefedJobInfo, jobName, dynamicMctsModulesProperty));
        }
      }
    }

    return jobInfos.build();
  }

  private ImmutableList<String> getFilteredTradefedModules(
      SessionRequestInfo sessionRequestInfo,
      ImmutableSet<String> dynamicMctsModules,
      Optional<ResolvedSubPlan> subPlan)
      throws MobileHarnessException {
    if (subPlan.isPresent() && subPlan.get().subPlan().hasAnyTfStrictIncludeFilters()) {
      return sessionRequestHandlerUtil.getFilteredTradefedModules(
          sessionRequestInfo, dynamicMctsModules, subPlan.get().subPlan());
    }
    return sessionRequestHandlerUtil.getFilteredTradefedModules(
        sessionRequestInfo, dynamicMctsModules);
  }

  @VisibleForTesting
  ImmutableList<TradefedJobInfo> createXtsTradefedTestJobInfo(
      SessionRequestInfo sessionRequestInfo, ImmutableList<String> tfModules)
      throws MobileHarnessException, InterruptedException {
    return createXtsTradefedTestJobInfo(
        sessionRequestInfo, tfModules, resolveSubPlan(sessionRequestInfo));
  }

  private ImmutableList<TradefedJobInfo> createXtsTradefedTestJobInfo(
      SessionRequestInfo sessionRequestInfo,
      ImmutableList<String> tfModules,
      Optional<ResolvedSubPlan> subPlan)
      throws MobileHarnessException, InterruptedException {
    String testPlan = sessionRequestInfo.getTestPlan();
    Path xtsRootDir = Path.of(sessionRequestInfo.getXtsRootDir());
    String xtsType = sessionRequestInfo.getXtsType();
    ImmutableMap.Builder<XtsPropertyName, String> extraJobProperties = ImmutableMap.builder();

    String filteredTradefedModules =
        SessionHandlerHelper.isNoopTestPlan(testPlan)
            ? ""
            : subPlan
                .map(sp -> filterTradefedModulesBySubPlan(tfModules, sp.subPlan()))
                .orElseGet(() -> String.join(",", tfModules));

    extraJobProperties
        .put(Job.FILTERED_TRADEFED_MODULES, filteredTradefedModules)
        .put(
            Job.DEVICE_SUPPORTED_ABI_LIST,
            sessionRequestInfo.hasDeviceInfo()
                ? sessionRequestInfo.getDeviceInfo().getSupportedAbiList()
                : "");
    if (sessionRequestInfo.hasSessionId()) {
      extraJobProperties.put(Job.SESSION_ID, sessionRequestInfo.getSessionId());
    }
    injectSuiteVersion(sessionRequestInfo, extraJobProperties);
    if (sessionRequestInfo.hasAndroidXtsZipPassword()
        && !sessionRequestInfo.getAndroidXtsZipPassword().isEmpty()) {
      extraJobProperties.put(
          Job.XTS_ZIP_FILE_PASSWORD, sessionRequestInfo.getAndroidXtsZipPassword());
    }

    Map<String, String> driverParams = new HashMap<>();
    ListMultimap<String, String> jobFiles = ArrayListMultimap.create();
    driverParams.put("xts_type", xtsType);
    driverParams.put(
        "xts_test_plan", SessionHandlerHelper.isSvrTestPlan(testPlan) ? xtsType : testPlan);
    extraJobProperties.put(Job.XTS_TEST_PLAN, testPlan);
    boolean shouldSkipDeviceInfoForRetry = false;
    boolean useTfRetry =
        SessionHandlerHelper.useTfRetry(
            sessionRequestInfo.getIsAtsServerRequest(),
            xtsType,
            sessionRequestInfo.getTestSuiteInfo().hasTestSuiteVersion()
                ? sessionRequestInfo.getTestSuiteInfo().getTestSuiteVersion()
                : null);
    if (SessionHandlerHelper.isRunRetry(testPlan)) {
      extraJobProperties.put(Job.IS_RUN_RETRY, "true");
      Optional<PrevSessionProperties> prevSessionProperties =
          addPrevSessionPropertiesForRetry(sessionRequestInfo, extraJobProperties);
      if (useTfRetry) {
        logger.atInfo().log("Preparing for TF retry...");
        prepareTfRetry(sessionRequestInfo, driverParams, jobFiles, prevSessionProperties);
      } else {
        RetryContext retryContext = getRetryContext(sessionRequestInfo, /* forTf= */ true);
        sessionRequestInfo = retryContext.sessionRequestInfo();
        SubPlan runRetryTfSubPlan = retryContext.subPlan();
        String prevSessionXtsTestPlan = runRetryTfSubPlan.getPreviousSessionXtsTestPlan();
        driverParams.put("prev_session_xts_test_plan", prevSessionXtsTestPlan);
        injectBuildFingerprint(extraJobProperties, runRetryTfSubPlan);
        Path runRetryTfSubPlanXmlFile =
            prepareRunRetryTfSubPlanXmlFile(sessionRequestInfo, runRetryTfSubPlan);
        driverParams.put("subplan_xml", runRetryTfSubPlanXmlFile.toAbsolutePath().toString());
        shouldSkipDeviceInfoForRetry =
            !runRetryTfSubPlan.getPreviousSessionDeviceBuildFingerprint().orElse("").isEmpty();
      }
    } else if (subPlan.isPresent()) {
      Path tfSubPlan =
          prepareTfSubPlan(
              subPlan.get(),
              xtsRootDir,
              sessionRequestInfo.getXtsType(),
              sessionRequestInfo.getSubPlanName());
      driverParams.put("subplan_xml", tfSubPlan.toAbsolutePath().toString());
    } else if (sessionRequestInfo.hasSubPlanName()) {
      throw MobileHarnessExceptionFactory.createUserFacingException(
          InfraErrorId.ATSC_RUN_SUBPLAN_COMMAND_SUBPLAN_XML_NOT_FOUND,
          String.format("Subplan [%s] not found", sessionRequestInfo.getSubPlanName()),
          /* cause= */ null);
    }

    if (!sessionRequestInfo.getEnvVarsMap().isEmpty()) {
      driverParams.put("env_vars", GSON.toJson(sessionRequestInfo.getEnvVarsMap()));
    }

    boolean enableModuleSharding =
        SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo);
    ImmutableList<JobConfig.SubDeviceSpec> subDeviceSpecList =
        sessionRequestHandlerUtil.getSessionSubDeviceSpecList(
            sessionRequestInfo, /* forMultiDeviceJob= */ !enableModuleSharding);
    logger.atInfo().log("Get the sub device spec list: %s", subDeviceSpecList);

    injectEnvSpecificProperties(sessionRequestInfo, driverParams, subDeviceSpecList.size());

    ImmutableList.Builder<TradefedJobInfo> tradefedJobInfos = ImmutableList.builder();
    if (SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo)) {
      // In MODULE sharding mode, generate shard command args mapped by target module name so that
      // each module-level job can be created with its corresponding module name attached in extra
      // job properties.
      // TODO: Split subplan_xml per module under MODULE sharding when a
      // strict_include subplan covers multiple modules (or -m narrows tfModules) so each sharded
      // job only runs its own module.
      ImmutableListMultimap<String, String> shardingArgsMap =
          subPlan.isPresent() && subPlan.get().subPlan().hasAnyTfStrictIncludeFilters()
              ? moduleShardingArgsGenerator.generateShardingArgsMap(
                  sessionRequestInfo, tfModules, subPlan.get().subPlan())
              : moduleShardingArgsGenerator.generateShardingArgsMap(sessionRequestInfo, tfModules);

      if (shardingArgsMap.isEmpty()) {
        throw MobileHarnessExceptionFactory.createUserFacingException(
            InfraErrorId.XTS_EMPTY_RUN_COMMAND_ARGS,
            "Failed to generate run command args to create jobs",
            /* cause= */ null);
      }
      for (Map.Entry<String, String> entry : shardingArgsMap.entries()) {
        String moduleName = entry.getKey();
        String runCommandArgs = entry.getValue();
        Map<String, String> driverParamsCopy = new HashMap<>(driverParams);
        if (!runCommandArgs.isEmpty()) {
          driverParamsCopy.put("run_command_args", runCommandArgs);
        }
        JobConfig jobConfig =
            sessionRequestHandlerUtil.initializeJobConfig(
                sessionRequestInfo,
                driverParamsCopy,
                subDeviceSpecList,
                ImmutableMultimap.copyOf(jobFiles));
        Map<XtsPropertyName, String> jobProps = new HashMap<>(extraJobProperties.buildOrThrow());
        if (!moduleName.isEmpty()) {
          jobProps.put(XtsPropertyName.Job.FILTERED_TRADEFED_MODULES, moduleName);
        }
        tradefedJobInfos.add(TradefedJobInfo.of(jobConfig, ImmutableMap.copyOf(jobProps)));
      }
    } else {
      String sessionRequestInfoArgs =
          TradefedCommandArgsBuilder.builder()
              .setSessionRequestInfo(sessionRequestInfo)
              .setTfModules(tfModules)
              .setUseTfRetry(useTfRetry)
              .setShouldSkipDeviceInfoForRetry(shouldSkipDeviceInfoForRetry)
              .build();

      Map<String, String> driverParamsCopy = new HashMap<>(driverParams);
      if (!sessionRequestInfoArgs.isEmpty()) {
        driverParamsCopy.put("run_command_args", sessionRequestInfoArgs);
      }
      JobConfig jobConfig =
          sessionRequestHandlerUtil.initializeJobConfig(
              sessionRequestInfo,
              driverParamsCopy,
              subDeviceSpecList,
              ImmutableMultimap.copyOf(jobFiles));
      tradefedJobInfos.add(TradefedJobInfo.of(jobConfig, extraJobProperties.buildOrThrow()));
    }

    return tradefedJobInfos.build();
  }

  private String filterTradefedModulesBySubPlan(ImmutableList<String> tfModules, SubPlan subPlan) {
    // Strict include filters replace other include filters in TF, but their modules still run.
    Set<String> includeFilters =
        Sets.union(
            subPlan.getIncludeFiltersMultimap().keySet(),
            subPlan.getStrictIncludeFiltersMultimap().keySet());
    Set<String> excludeFilters = subPlan.getExcludeFiltersMultimap().keySet();
    return tfModules.stream()
        .filter(module ->
            includeFilters.isEmpty()
                || includeFilters.stream()
                    .anyMatch(includeFilter -> includeFilter.contains(module)))
        .filter(module ->
            excludeFilters.stream().noneMatch(excludeFilter -> excludeFilter.contains(module)))
        .collect(joining(","));
  }

  private Path prepareSubPlanPath(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException, InterruptedException {
    Path xtsRootDir = Path.of(sessionRequestInfo.getXtsRootDir());
    String xtsType = sessionRequestInfo.getXtsType();
    Path subPlanPath =
        SessionHandlerHelper.getSubPlanFilePath(
            xtsRootDir, xtsType, sessionRequestInfo.getSubPlanName());
    SessionHandlerHelper.checkSubPlanFileExist(subPlanPath.toFile());
    Path subPlanBackupPath = null;
    // Prepares and uses the subplan backup file in case the original subplan file is modified
    // during the test.
    if (sessionRequestInfo.hasSubPlanNameBackup()) {
      subPlanBackupPath =
          SessionHandlerHelper.getSubPlanFilePath(
              xtsRootDir, xtsType, sessionRequestInfo.getSubPlanNameBackup());
      if (!subPlanBackupPath.toFile().exists()) {
        logger.atInfo().log("Creating subplan backup file %s", subPlanBackupPath);
        localFileUtil.copyFileOrDirWithOverridingCopyOptions(
            subPlanPath, subPlanBackupPath, ImmutableList.of("-rf"));
      } else {
        logger.atInfo().log("Uses existing subplan backup file %s", subPlanBackupPath);
      }
    }
    return subPlanBackupPath == null ? subPlanPath : subPlanBackupPath;
  }

  private Optional<ResolvedSubPlan> resolveSubPlan(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException, InterruptedException {
    if (!sessionRequestInfo.hasSubPlanName()) {
      return Optional.empty();
    }
    Path subPlanPath =
        SessionHandlerHelper.getSubPlanFilePath(
            Path.of(sessionRequestInfo.getXtsRootDir()),
            sessionRequestInfo.getXtsType(),
            sessionRequestInfo.getSubPlanName());
    // For SVR test plans, the subplan file is generated dynamically by the synthetic setup job
    // (SystemVendorReusePlugin) and does not exist on disk prior to setup job completion.
    if (SessionHandlerHelper.isSvrTestPlan(sessionRequestInfo.getTestPlan())
        && !subPlanPath.toFile().exists()) {
      return Optional.empty();
    }
    subPlanPath = prepareSubPlanPath(sessionRequestInfo);
    SubPlan subPlan = SessionHandlerHelper.loadSubPlan(subPlanPath.toFile());
    return Optional.of(ResolvedSubPlan.of(subPlanPath, subPlan));
  }

  /** Prepares a sub plan file for a tradefed job. */
  private Path prepareTfSubPlan(
      ResolvedSubPlan resolvedSubPlan, Path xtsRootDir, String xtsType, String subPlanName)
      throws MobileHarnessException, InterruptedException {
    SubPlan subPlan = resolvedSubPlan.subPlan();
    if (!subPlan.hasAnyTfFilters()) {
      throw MobileHarnessExceptionFactory.createUserFacingException(
          InfraErrorId.OLCS_NO_CORRESPONDING_FILTER_FOUND_IN_SUBPLAN,
          "No include or exclude filters found for TF modules and tests",
          /* cause= */ null);
    }

    // If the subplan only includes TF modules and tests, use the subplan file directly
    if (!subPlan.hasAnyNonTfIncludeFilters() && !subPlan.hasAnyNonTfExcludeFilters()) {
      return resolvedSubPlan.path();
    }

    Path tfOnlySubPlanPath =
        XtsDirUtil.getXtsSubPlansDir(xtsRootDir, xtsType)
            .resolve(
                String.format("%s_tf_auto_gen_%s.xml", subPlanName, Instant.now().toEpochMilli()));
    if (localFileUtil.isFileExist(tfOnlySubPlanPath)) {
      localFileUtil.removeFileOrDir(tfOnlySubPlanPath);
    }
    try (OutputStream outputStream = new FileOutputStream(tfOnlySubPlanPath.toFile())) {
      subPlan.serialize(outputStream, /* tfFiltersOnly= */ true);
    } catch (IOException e) {
      throw new MobileHarnessException(
          InfraErrorId.ATSC_RUN_SUBPLAN_COMMAND_WRITE_SUBPLAN_XML_ERROR,
          String.format("Failed to write the TF subplan xml file at %s", tfOnlySubPlanPath),
          e);
    }

    return tfOnlySubPlanPath;
  }

  /**
   * Creates non-tradefed jobs based on the {@code SessionRequestInfo}.
   *
   * @return a list of added non-tradefed jobInfos.
   */
  public ImmutableList<JobInfo> createXtsNonTradefedJobs(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException, InterruptedException {
    if (!sessionRequestHandlerUtil.canCreateNonTradefedJobs(sessionRequestInfo)) {
      throw MobileHarnessExceptionFactory.createUserFacingException(
          InfraErrorId.XTS_NO_MATCHED_NON_TRADEFED_MODULES,
          "No matched non-tradefed modules to create jobs",
          /* cause= */ null);
    }
    String testPlan = sessionRequestInfo.getTestPlan();
    Path xtsRootDir = Path.of(sessionRequestInfo.getXtsRootDir());
    if (!localFileUtil.isDirExist(xtsRootDir)) {
      throw MobileHarnessExceptionFactory.createUserFacingException(
          InfraErrorId.OLCS_INEXISTENT_XTS_ROOT_DIR,
          String.format("xTS root dir [%s] doesn't exist", xtsRootDir),
          /* cause= */ null);
    }

    ImmutableMap.Builder<XtsPropertyName, String> extraJobProperties = ImmutableMap.builder();
    if (sessionRequestInfo.hasSessionId()) {
      extraJobProperties.put(Job.SESSION_ID, sessionRequestInfo.getSessionId());
    }
    injectSuiteVersion(sessionRequestInfo, extraJobProperties);
    SubPlan subPlan = null;
    SessionRequestInfo effectiveSessionRequestInfo = sessionRequestInfo;
    if (SessionHandlerHelper.isRunRetry(testPlan)) {
      extraJobProperties.put(Job.IS_RUN_RETRY, "true");
      Optional<PrevSessionProperties> prevSessionProperties =
          addPrevSessionPropertiesForRetry(sessionRequestInfo, extraJobProperties);
      validateNonTfModuleForRetry(prevSessionProperties);
      RetryContext retryContext = getRetryContext(sessionRequestInfo, /* forTf= */ false);
      effectiveSessionRequestInfo = retryContext.sessionRequestInfo();
      subPlan = retryContext.subPlan();
      injectBuildFingerprint(extraJobProperties, subPlan);
    } else if (sessionRequestInfo.hasSubPlanName()) {
      subPlan = resolveSubPlan(sessionRequestInfo).map(ResolvedSubPlan::subPlan).orElse(null);
      if (subPlan != null) {
        validateNonTfSubPlan(subPlan);
      }
    }

    ImmutableList<JobInfo> jobInfos =
        sessionRequestHandlerUtil.createXtsNonTradefedJobs(
            effectiveSessionRequestInfo, subPlan, extraJobProperties.buildOrThrow());
    for (JobInfo jobInfo : jobInfos) {
      configureNonTradefedJobInfo(effectiveSessionRequestInfo, jobInfo);
    }
    return jobInfos;
  }

  /**
   * Creates a synthetic job responsible for running all precondition decorators in setup mode
   * (equivalent to Tradefed's target preparers setUp) if needed.
   */
  public Optional<JobInfo> createXtsSetupJob(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException, InterruptedException {
    if (!shouldCreatePreconditionJobs(sessionRequestInfo)) {
      return Optional.empty();
    }
    ImmutableList<PreconditionDecorator> preconditionDecorators =
        shouldAttachPreconditionDecorators(sessionRequestInfo)
            ? parsePreconditionDecorators(sessionRequestInfo).stream()
                .filter(d -> !DriverDecoratorMetadata.isTeardownOnlyDecorator(d.getDecoratorName()))
                .collect(toImmutableList())
            : ImmutableList.of();
    boolean isDynamicMctsEnabled = isDynamicMctsEnabled(sessionRequestInfo);
    boolean isSvrEnabled = SessionHandlerHelper.isSvrTestPlan(sessionRequestInfo.getTestPlan());
    if (preconditionDecorators.isEmpty() && !isDynamicMctsEnabled && !isSvrEnabled) {
      return Optional.empty();
    }
    return Optional.of(
        createSetUpJob(sessionRequestInfo, preconditionDecorators, isDynamicMctsEnabled));
  }

  /**
   * Creates a synthetic job responsible for running all precondition decorators in teardown mode
   * (equivalent to Tradefed's target preparers tearDown) if needed.
   */
  public Optional<JobInfo> createXtsTearDownJob(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException, InterruptedException {
    if (!shouldCreatePreconditionJobs(sessionRequestInfo)) {
      return Optional.empty();
    }
    ImmutableList<PreconditionDecorator> preconditionDecorators =
        shouldAttachPreconditionDecorators(sessionRequestInfo)
            ? parsePreconditionDecorators(sessionRequestInfo).stream()
                .filter(d -> !DriverDecoratorMetadata.isSetupOnlyDecorator(d.getDecoratorName()))
                .collect(toImmutableList())
            : ImmutableList.of();
    boolean isDynamicMctsEnabled = isDynamicMctsEnabled(sessionRequestInfo);
    if (preconditionDecorators.isEmpty() && !isDynamicMctsEnabled) {
      return Optional.empty();
    }
    return Optional.of(
        createTearDownJob(sessionRequestInfo, preconditionDecorators, isDynamicMctsEnabled));
  }

  /**
   * Whether to create synthetic setup and teardown jobs for the session.
   *
   * <p>Precondition (setup and teardown) jobs are created when:
   * <li>Module sharding is enabled
   * <li>or the session contains only non-Tradefed (e.g., Mobly) jobs
   * <li>or dynamic MCTS is enabled.
   */
  private boolean shouldCreatePreconditionJobs(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException, InterruptedException {
    return SessionHandlerHelper.isSvrTestPlan(sessionRequestInfo.getTestPlan())
        || isDynamicMctsEnabled(sessionRequestInfo)
        || shouldAttachPreconditionDecorators(sessionRequestInfo);
  }

  private boolean shouldAttachPreconditionDecorators(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException, InterruptedException {
    if (SessionRequestHandlerUtil.shouldEnableModuleSharding(sessionRequestInfo)) {
      return true;
    }
    if (!sessionRequestHandlerUtil.canCreateNonTradefedJobs(sessionRequestInfo)) {
      return false;
    }
    return !hasTradefedJobs(sessionRequestInfo);
  }

  private boolean hasTradefedJobs(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException, InterruptedException {
    if (sessionRequestInfo.getExcludeRunnersList().stream()
        .anyMatch(runner -> ConfigurationUtil.getSimpleClassName(runner).equals("TradefedTest"))) {
      return false;
    }
    try {
      Optional<ResolvedSubPlan> subPlan = resolveSubPlan(sessionRequestInfo);
      ImmutableList<String> tfModules =
          getFilteredTradefedModules(
              sessionRequestInfo, /* dynamicMctsModules= */ ImmutableSet.of(), subPlan);
      if (subPlan.isPresent()) {
        if (!subPlan.get().subPlan().hasAnyTfFilters()) {
          return false;
        }
        String filteredTradefedModules =
            filterTradefedModulesBySubPlan(tfModules, subPlan.get().subPlan());
        return !filteredTradefedModules.isEmpty();
      }
      // If no subplan is present (or an SVR subplan has not yet been generated prior to setup job
      // execution), determine Tradefed job availability based on whether the suite contains TF
      // modules.
      return tfModules != null && !tfModules.isEmpty();
    } catch (MobileHarnessException e) {
      if (e.getErrorId() == InfraErrorId.XTS_NO_MATCHED_TRADEFED_MODULES
          || e.getErrorId() == InfraErrorId.OLCS_NO_CORRESPONDING_FILTER_FOUND_IN_SUBPLAN) {
        return false;
      }
      throw e;
    }
  }

  /**
   * Creates a synthetic job responsible for running all precondition decorators in teardown mode
   * (equivalent to Tradefed's target preparers tearDown).
   */
  private JobInfo createTearDownJob(
      SessionRequestInfo sessionRequestInfo,
      ImmutableList<PreconditionDecorator> decorators,
      boolean isDynamicMctsEnabled)
      throws MobileHarnessException, InterruptedException {
    return createPreconditionJob(
        sessionRequestInfo,
        decorators,
        XtsConstants.TEARDOWN_JOB_NAME,
        PhaseSkippableDecoratorConstants.ExecutionMode.TEARDOWN_ONLY,
        isDynamicMctsEnabled);
  }

  /**
   * Creates a synthetic job responsible for running all precondition decorators in setup mode
   * (equivalent to Tradefed's target preparers setUp).
   */
  private JobInfo createSetUpJob(
      SessionRequestInfo sessionRequestInfo,
      ImmutableList<PreconditionDecorator> decorators,
      boolean isDynamicMctsEnabled)
      throws MobileHarnessException, InterruptedException {
    return createPreconditionJob(
        sessionRequestInfo,
        decorators,
        XtsConstants.SETUP_JOB_NAME,
        PhaseSkippableDecoratorConstants.ExecutionMode.SETUP_ONLY,
        isDynamicMctsEnabled);
  }

  private JobInfo createPreconditionJob(
      SessionRequestInfo sessionRequestInfo,
      ImmutableList<PreconditionDecorator> decorators,
      String name,
      PhaseSkippableDecoratorConstants.ExecutionMode executionMode,
      boolean isDynamicMctsEnabled)
      throws MobileHarnessException, InterruptedException {
    ImmutableList<JobConfig.SubDeviceSpec> subDeviceSpecList =
        sessionRequestHandlerUtil
            .getSessionSubDeviceSpecList(sessionRequestInfo, /* forMultiDeviceJob= */ true)
            .stream()
            .map(spec ->
                spec.toBuilder()
                    .setDecorators(
                        spec.getDecorators().toBuilder()
                            .addAllContent(
                                decorators.stream()
                                    .map(d ->
                                        Driver.newBuilder().setName(d.getDecoratorName()).build())
                                    .collect(toImmutableList())))
                    .build())
            .collect(toImmutableList());

    // Dynamic MCTS downloads large artifacts, requiring standard Tradefed timeouts.
    Duration jobTimeout;
    Duration testTimeout;
    Duration startTimeout;
    if (isDynamicMctsEnabled) {
      jobTimeout =
          (sessionRequestInfo.getJobTimeout().getSeconds() == 0
                  && sessionRequestInfo.getJobTimeout().getNanos() == 0)
              ? SessionRequestHandlerUtil.DEFAULT_TRADEFED_JOB_TIMEOUT
              : toJavaDuration(sessionRequestInfo.getJobTimeout());
      testTimeout = SessionRequestHandlerUtil.calculateTestTimeout(jobTimeout);
      startTimeout =
          (sessionRequestInfo.getStartTimeout().getSeconds() == 0
                  && sessionRequestInfo.getStartTimeout().getNanos() == 0)
              ? SessionRequestHandlerUtil.DEFAULT_TRADEFED_START_TIMEOUT
              : toJavaDuration(sessionRequestInfo.getStartTimeout());
    } else {
      jobTimeout = Duration.ofMinutes(5);
      testTimeout = Duration.ofMinutes(5);
      startTimeout = Duration.ofMinutes(5);
    }

    Path jobGenDir = sessionRequestHandlerUtil.createJobGenDir(name);
    Path jobTmpDir = sessionRequestHandlerUtil.createJobTmpDir(name);
    JobConfig jobConfig =
        JobConfig.newBuilder()
            .setName(name)
            .setExecMode("local")
            .setJobTimeoutSec(saturatedCast(jobTimeout.toSeconds()))
            .setTestTimeoutSec(saturatedCast(testTimeout.toSeconds()))
            .setStartTimeoutSec(startTimeout.toSeconds())
            .setPriority(Priority.HIGH)
            .setTestAttempts(1)
            .setTests(StringList.newBuilder().addContent(name))
            .setDevice(DeviceList.newBuilder().addAllSubDeviceSpec(subDeviceSpecList))
            .setDriver(Driver.newBuilder().setName("NoOpDriver"))
            .setGenFileDir(jobGenDir.toString())
            .build();

    JobInfo jobInfo =
        JobInfoCreator.createJobInfo(
            jobConfig,
            /* nonstandardFlags= */ ImmutableList.of(),
            jobGenDir.toString(),
            jobTmpDir.toString(),
            systemUtil);

    if (decorators.stream()
        .anyMatch(d -> DriverDecoratorMetadata.isPhaseSkippableDecorator(d.getDecoratorName()))) {
      jobInfo
          .properties()
          .add(PhaseSkippableDecoratorConstants.PROP_EXECUTION_MODE, executionMode.name());
    }

    jobInfo
        .subDeviceSpecs()
        .getAllSubDevices()
        .forEach(subDevice ->
            decorators.stream()
                .filter(d -> d.getSpecName().isPresent() && d.getSpecJson().isPresent())
                .forEach(d ->
                    subDevice.scopedSpecs().add(d.getSpecName().get(), d.getSpecJson().get())));

    jobInfo.properties().add(SessionHandlerHelper.XTS_MODULE_NAME_PROP, name);
    jobInfo.properties().add(Job.IS_XTS_NON_TF_JOB, "true");
    jobInfo.properties().add(XtsConstants.XTS_JOB_NAME, name);
    if (isDynamicMctsEnabled) {
      jobInfo.properties().add(XtsConstants.IS_XTS_DYNAMIC_DOWNLOAD_ENABLED, "true");
    }
    if (SessionHandlerHelper.isSvrTestPlan(sessionRequestInfo.getTestPlan())
        && Objects.equals(name, XtsConstants.SETUP_JOB_NAME)) {
      jobInfo.properties().add(XtsConstants.IS_SYSTEM_VENDOR_REUSE_ENABLED, "true");
      Path svrSubPlanPath =
          SessionHandlerHelper.getSvrSubPlanFilePath(
              Path.of(sessionRequestInfo.getXtsRootDir()),
              sessionRequestInfo.getXtsType(),
              sessionRequestInfo.getSessionId());
      jobInfo.properties().add(Job.SVR_SUBPLAN_FILE_PATH, svrSubPlanPath.toString());
    }
    if (sessionRequestInfo.hasSessionId()) {
      jobInfo.properties().add(Job.SESSION_ID, sessionRequestInfo.getSessionId());
    }
    configureNonTradefedJobInfo(sessionRequestInfo, jobInfo);

    return jobInfo;
  }

  private ImmutableList<PreconditionDecorator> parsePreconditionDecorators(
      SessionRequestInfo sessionRequestInfo) {
    String xtsType = sessionRequestInfo.getXtsType().toLowerCase(Locale.ROOT);
    Path toolsDir =
        XtsDirUtil.getXtsToolsDir(
            Path.of(sessionRequestInfo.getXtsRootDir()), sessionRequestInfo.getXtsType());
    Path tradefedJar = toolsDir.resolve(xtsType + "-tradefed.jar");
    if (!localFileUtil.isFileExist(tradefedJar)) {
      logger.atWarning().log(
          "Tradefed jar not found for %s at %s", xtsType, tradefedJar.toAbsolutePath());
      return ImmutableList.of();
    }

    String configFileName = xtsType + "-preconditions.configv2";
    try (JarFile jarFile = new JarFile(tradefedJar.toFile())) {
      Optional<JarEntry> entryOpt =
          jarFile.stream()
              .filter(e ->
                  e.getName().equals(configFileName) || e.getName().endsWith("/" + configFileName))
              .findFirst();
      if (entryOpt.isEmpty()) {
        logger.atWarning().log(
            "Config file %s not found in %s", configFileName, tradefedJar.toAbsolutePath());
        return ImmutableList.of();
      }
      JarEntry entry = entryOpt.get();

      try (InputStream is = jarFile.getInputStream(entry)) {
        Configuration configuration = ConfigurationXmlParser.parse(is, configFileName);
        ImmutableList.Builder<PreconditionDecorator> decorators = ImmutableList.builder();
        for (TargetPreparer preparer : configuration.getTargetPreparersList()) {
          decorators.add(toPreconditionDecorator(sessionRequestInfo, preparer));
        }
        return decorators.build();
      }
    } catch (Exception e) {
      logger.atWarning().withCause(e).log(
          "Failed to parse %s from %s", configFileName, tradefedJar);
    }

    logger.atWarning().log("Failed to parse precondition decorators from %s", tradefedJar);
    return ImmutableList.of();
  }

  private static PreconditionDecorator toPreconditionDecorator(
      SessionRequestInfo sessionRequestInfo, TargetPreparer preparer)
      throws MobileHarnessException {
    String decoratorName = ConfigurationUtil.getSimpleClassName(preparer.getClazz());
    Optional<Map.Entry<String, JsonObject>> scopedSpec =
        ModuleConfigurationHelper.convertOptionsToScopedSpec(
            decoratorName, preparer.getOptionsList());
    String specKey = scopedSpec.map(Map.Entry::getKey).orElse(null);
    JsonObject specJson = scopedSpec.map(Map.Entry::getValue).orElse(null);

    // For certain decorators, we need to manually set up some additional properties that
    // can't be statically configured in the config file.
    if ((decoratorName.equals("DeviceInfoCollectorDecorator")
            || decoratorName.equals("AndroidAtsDynamicConfigPusherDecorator")
            || decoratorName.equals("ApkPreconditionCheckDecorator")
            || decoratorName.equals("ReportIntegrityCollectorDecorator"))
        && specJson != null) {
      specJson.addProperty(
          "xts_test_dir",
          XtsDirUtil.getXtsTestCasesDir(
                  Path.of(sessionRequestInfo.getXtsRootDir()), sessionRequestInfo.getXtsType())
              .toString());
    }
    if (decoratorName.equals("DeviceInfoCollectorDecorator")
        && specJson != null
        && sessionRequestInfo.hasSkipDeviceInfo()) {
      specJson.addProperty("skip_device_info", sessionRequestInfo.getSkipDeviceInfo());
    }
    if (decoratorName.equals("AndroidAtsDynamicConfigPusherDecorator") && specJson != null) {
      specJson.addProperty(
          "xts_suite_info",
          String.format(
              "suite_name=%s,suite_version=%s",
              sessionRequestInfo.getTestSuiteInfo().getXtsType(),
              sessionRequestInfo.getTestSuiteInfo().getVersion()));
    }
    return new PreconditionDecorator(decoratorName, specKey, specJson);
  }

  /** Validates a sub plan for a non-tradefed job. */
  private void validateNonTfSubPlan(SubPlan subPlan) throws MobileHarnessException {
    if (!subPlan.hasAnyNonTfIncludeFilters() && !subPlan.hasAnyNonTfExcludeFilters()) {
      throw MobileHarnessExceptionFactory.createUserFacingException(
          InfraErrorId.OLCS_NO_CORRESPONDING_FILTER_FOUND_IN_SUBPLAN,
          "No include or exclude filters found for non-TF modules and tests",
          /* cause= */ null);
    }
  }

  /**
   * Adds properties from the previous session's test report (or incremental session metadata
   * fallback) to {@code extraJobProperties} for a retry run.
   */
  @CanIgnoreReturnValue
  private Optional<PrevSessionProperties> addPrevSessionPropertiesForRetry(
      SessionRequestInfo sessionRequestInfo,
      ImmutableMap.Builder<XtsPropertyName, String> extraJobProperties)
      throws MobileHarnessException {
    Optional<PrevSessionProperties> prevSessionProperties =
        getPrevSessionProperties(sessionRequestInfo);
    if (prevSessionProperties.isEmpty()) {
      return Optional.empty();
    }
    extraJobProperties
        .put(
            Job.PREV_SESSION_HAS_TF_MODULE,
            String.valueOf(prevSessionProperties.get().hasTfModule()))
        .put(
            Job.PREV_SESSION_HAS_NON_TF_MODULE,
            String.valueOf(prevSessionProperties.get().hasNonTfModule()));
    return prevSessionProperties;
  }

  private void validateNonTfModuleForRetry(Optional<PrevSessionProperties> prevSessionProperties)
      throws MobileHarnessException {
    if (prevSessionProperties.isPresent() && !prevSessionProperties.get().hasNonTfModule()) {
      // If previous session doesn't have Non-TF module, throw exception to skip the retry.
      throw MobileHarnessExceptionFactory.createUserFacingException(
          InfraErrorId.XTS_NO_MATCHED_NON_TF_MODULES_TO_RETRY,
          "Previous session doesn't have non-tradefed module",
          /* cause= */ null);
    }
  }

  private void injectBuildFingerprint(
      ImmutableMap.Builder<XtsPropertyName, String> extraJobPropertiesBuilder,
      SubPlan runRetrySubPlan) {
    String prevSessionDeviceBuildFingerprint =
        runRetrySubPlan.getPreviousSessionDeviceBuildFingerprint().orElse("");
    extraJobPropertiesBuilder.put(
        Job.PREV_SESSION_DEVICE_BUILD_FINGERPRINT, prevSessionDeviceBuildFingerprint);
    String prevSessionDeviceBuildFingerprintUnaltered =
        runRetrySubPlan.getPreviousSessionDeviceBuildFingerprintUnaltered().orElse("");
    extraJobPropertiesBuilder.put(
        Job.PREV_SESSION_DEVICE_BUILD_FINGERPRINT_UNALTERED,
        prevSessionDeviceBuildFingerprintUnaltered);
    String prevSessionDeviceVendorBuildFingerprint =
        runRetrySubPlan.getPreviousSessionDeviceVendorBuildFingerprint().orElse("");
    extraJobPropertiesBuilder.put(
        Job.PREV_SESSION_DEVICE_VENDOR_BUILD_FINGERPRINT, prevSessionDeviceVendorBuildFingerprint);
  }

  private boolean isDynamicMctsEnabled(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException {
    return sessionRequestInfo.getIsXtsDynamicDownloadEnabled()
        // Only enable dynamic download for CTS test plan currently.
        && isDynamicMctsSupportedCtsTestPlan(sessionRequestInfo);
  }

  /**
   * Revises the given {@link SessionRequestInfo} for a dynamic job.
   *
   * <p>Subclasses can override this method to customize the session request info for dynamic jobs.
   * Currently this method is mainly used for removing the device actions in the dynamic download
   * jobs.
   *
   * @param sessionRequestInfo the original session request info
   * @return the revised session request info for the dynamic job
   */
  protected SessionRequestInfo reviseRequestInfoForDynamicJob(
      SessionRequestInfo sessionRequestInfo) {
    return sessionRequestInfo;
  }

  /**
   * Configures environment-specific properties, parameters, or files on a newly created Tradefed
   * {@link JobInfo}.
   */
  protected void configureTradefedJobInfo(SessionRequestInfo sessionRequestInfo, JobInfo jobInfo)
      throws MobileHarnessException, InterruptedException {}

  /**
   * Configures environment-specific properties, parameters, or files on a newly created
   * non-Tradefed or precondition {@link JobInfo}.
   */
  protected void configureNonTradefedJobInfo(SessionRequestInfo sessionRequestInfo, JobInfo jobInfo)
      throws MobileHarnessException, InterruptedException {}

  /**
   * Lifecycle hook invoked after creating non-empty main jobs and before adding them to the
   * session.
   *
   * <p>Subclasses may override this to perform pre-dispatch persistence or validation; throwing an
   * exception aborts job dispatch. Default is a no-op.
   */
  public void onMainJobsCreated(
      SessionRequestInfo sessionRequestInfo,
      ImmutableList<JobInfo> tradefedJobs,
      ImmutableList<JobInfo> nonTradefedJobs)
      throws MobileHarnessException, InterruptedException {}

  private JobInfo createDynamicJobInfo(
      SessionRequestInfo sessionRequestInfo,
      TradefedJobInfo tradefedJobInfo,
      String jobName,
      @Nullable String dynamicMctsModulesProperty)
      throws MobileHarnessException, InterruptedException {
    if (jobName.contains(XtsConstants.DYNAMIC_MCTS_JOB_NAME)) {
      sessionRequestInfo = reviseRequestInfoForDynamicJob(sessionRequestInfo);
    }
    String updatedJobName = tradefedJobInfo.jobConfig().getName() + "_" + jobName;
    Path newJobGenDir = sessionRequestHandlerUtil.createJobGenDir(updatedJobName);
    TradefedJobInfo updatedTradefedJobInfo =
        TradefedJobInfo.of(
            tradefedJobInfo.jobConfig().toBuilder()
                .setName(updatedJobName)
                .setGenFileDir(newJobGenDir.toString())
                .build(),
            tradefedJobInfo.extraJobProperties());
    JobInfo dynamicDownloadJobInfo =
        sessionRequestHandlerUtil.createXtsTradefedTestJob(
            sessionRequestInfo, updatedTradefedJobInfo);

    dynamicDownloadJobInfo.properties().add(XtsConstants.IS_XTS_DYNAMIC_DOWNLOAD_ENABLED, "true");
    dynamicDownloadJobInfo.properties().add(XtsConstants.XTS_JOB_NAME, jobName);
    if (dynamicMctsModulesProperty != null) {
      dynamicDownloadJobInfo
          .properties()
          .add(
              XtsConstants.XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY,
              dynamicMctsModulesProperty);
    }
    configureTradefedJobInfo(sessionRequestInfo, dynamicDownloadJobInfo);
    return dynamicDownloadJobInfo;
  }

  private boolean isDynamicMctsSupportedCtsTestPlan(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException {
    String testPlan = sessionRequestInfo.getTestPlan();
    if (SessionHandlerHelper.isRunRetry(testPlan)) {
      return getPrevSessionTestPlan(sessionRequestInfo)
          .map(DYNAMIC_MCTS_SUPPORTED_CTS_TEST_PLANS::contains)
          .orElse(false);
    }
    return DYNAMIC_MCTS_SUPPORTED_CTS_TEST_PLANS.contains(testPlan);
  }

  private Optional<String> getPrevSessionTestPlan(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException {
    return getPrevSessionProperties(sessionRequestInfo).flatMap(PrevSessionProperties::testPlan);
  }

  private Optional<PrevSessionProperties> getPrevSessionProperties(
      SessionRequestInfo sessionRequestInfo) throws MobileHarnessException {
    Optional<Path> testReportPropertiesFile =
        getPrevSessionTestReportProperties(sessionRequestInfo);
    if (testReportPropertiesFile.isPresent()) {
      Properties testReportProperties =
          TestReportPropertiesUtil.loadTestReportProperties(testReportPropertiesFile.get());
      return Optional.of(
          new PrevSessionProperties(
              TestReportPropertiesUtil.getTestPlan(testReportProperties),
              TestReportPropertiesUtil.hasTfModule(testReportProperties),
              TestReportPropertiesUtil.hasNonTfModule(testReportProperties)));
    }
    return getPrevSessionMetadata(sessionRequestInfo)
        .map(metadata ->
            new PrevSessionProperties(
                Optional.of(metadata.getTestPlan()),
                metadata.getHasTfModule(),
                metadata.getHasNonTfModule()));
  }

  private void injectSuiteVersion(
      SessionRequestInfo sessionRequestInfo,
      ImmutableMap.Builder<XtsPropertyName, String> extraJobProperties) {
    if (sessionRequestInfo.hasTestSuiteInfo()) {
      extraJobProperties.put(
          Job.XTS_SUITE_VERSION, sessionRequestInfo.getTestSuiteInfo().getVersion());
    }
  }

  protected Path serializeRetrySubPlan(
      Path xtsSubPlansDir, SubPlan subPlan, String formattedPreviousSessionIdentifier)
      throws MobileHarnessException {
    localFileUtil.prepareDir(xtsSubPlansDir);
    Path subPlanPath =
        xtsSubPlansDir.resolve(
            String.format(
                "tf_retry_session_%s_%d.xml",
                formattedPreviousSessionIdentifier, Instant.now().toEpochMilli()));
    try (OutputStream outputStream = new FileOutputStream(subPlanPath.toFile())) {
      subPlan.serialize(outputStream, /* tfFiltersOnly= */ true);
    } catch (IOException e) {
      throw new MobileHarnessException(
          InfraErrorId.ATSC_RUN_RETRY_COMMAND_PREPARE_SUBPLAN_ERROR,
          String.format(
              "Failed to write the subplan xml file when retrying session %s",
              formattedPreviousSessionIdentifier),
          e);
    }
    return subPlanPath;
  }

  protected SubPlan generateRetrySubPlan(RetryArgs retryArgs) throws MobileHarnessException {
    return retryGenerator.generateRetrySubPlan(retryArgs);
  }

  /**
   * Returns the retry context of the session request. It is generated once per session request and
   * shared by the TF and non-TF jobs, so the previous session result is only loaded once.
   */
  private RetryContext getRetryContext(SessionRequestInfo sessionRequestInfo, boolean forTf)
      throws MobileHarnessException {
    RetryContext retryContext = retryContexts.get(sessionRequestInfo);
    if (retryContext == null) {
      SubPlan subPlan = prepareRunRetrySubPlan(sessionRequestInfo);
      retryContext =
          new RetryContext(
              subPlan,
              RetryCommandLineArgsPreserver.preservePreviousSessionArgs(
                  sessionRequestInfo, subPlan.getPreviousSessionCommandLineArgs()));
      retryContexts.put(sessionRequestInfo, retryContext);
    }
    SubPlan subPlan = retryContext.subPlan();
    if ((forTf && !subPlan.hasAnyTfFilters())
        || (!forTf
            && !subPlan.hasAnyNonTfIncludeFilters()
            && !subPlan.hasAnyNonTfExcludeFilters())) {
      throw MobileHarnessExceptionFactory.createUserFacingException(
          InfraErrorId.OLCS_NO_FILTER_FOUND_IN_RETRY_SUBPLAN,
          String.format(
              "No include or exclude filters found for %s retry session %s with retry type %s",
              forTf ? "TF" : "Non-TF",
              sessionRequestInfo.hasRetrySessionId()
                  ? sessionRequestInfo.getRetrySessionId()
                  : sessionRequestInfo.hasRetrySessionIndex()
                      ? String.valueOf(sessionRequestInfo.getRetrySessionIndex())
                      : sessionRequestInfo.getRetrySessionResultDirName(),
              sessionRequestInfo.hasRetryType() ? sessionRequestInfo.getRetryType() : "UNKNOWN"),
          /* cause= */ null);
    }
    return retryContext;
  }

  /** Returns the retry subplan the jobs of the session request were created from, if any. */
  protected Optional<SubPlan> getRetrySubPlan(SessionRequestInfo sessionRequestInfo) {
    return Optional.ofNullable(retryContexts.get(sessionRequestInfo)).map(RetryContext::subPlan);
  }

  protected static ImmutableSet<String> getNonTfModules(Map<String, Configuration> configsMap) {
    return configsMap.values().stream()
        .map(config -> config.getMetadata().getXtsModule())
        .collect(toImmutableSet());
  }

  /** Prepares retry parameters/properties for Tradefed. */
  private void prepareTfRetry(
      SessionRequestInfo sessionRequestInfo,
      Map<String, String> driverParams,
      ListMultimap<String, String> jobFiles,
      Optional<PrevSessionProperties> prevSessionProperties)
      throws MobileHarnessException {
    validateTfModuleForRetry(sessionRequestInfo, prevSessionProperties);
    injectTfRunRetryFiles(sessionRequestInfo, driverParams, jobFiles);
    if (sessionRequestInfo.hasRetryType()) {
      driverParams.put("retry_type", sessionRequestInfo.getRetryType().toString());
    }
  }

  private void validateTfModuleForRetry(
      SessionRequestInfo sessionRequestInfo, Optional<PrevSessionProperties> prevSessionProperties)
      throws MobileHarnessException {
    if (prevSessionProperties.isPresent() && !prevSessionProperties.get().hasTfModule()) {
      throw MobileHarnessExceptionFactory.createUserFacingException(
          sessionRequestInfo.getIsAtsServerRequest()
              ? InfraErrorId.ATS_SERVER_TF_RETRY_WITHOUT_TF_MODULE
              : InfraErrorId.ATSC_TF_RETRY_WITHOUT_TF_MODULE,
          "Previous session doesn't have tradefed module",
          /* cause= */ null);
    }
  }

  protected abstract void injectTfRunRetryFiles(
      SessionRequestInfo sessionRequestInfo,
      Map<String, String> driverParams,
      ListMultimap<String, String> jobFiles)
      throws MobileHarnessException;

  protected abstract Optional<Path> getPrevSessionTestReportProperties(
      SessionRequestInfo sessionRequestInfo) throws MobileHarnessException;

  protected Optional<IncrementalSessionMetadata> getPrevSessionMetadata(
      SessionRequestInfo sessionRequestInfo) throws MobileHarnessException {
    return Optional.empty();
  }

  protected abstract void injectEnvSpecificProperties(
      SessionRequestInfo sessionRequestInfo, Map<String, String> driverParams, int jobDeviceCount)
      throws InterruptedException, MobileHarnessException;

  protected abstract Path prepareRunRetryTfSubPlanXmlFile(
      SessionRequestInfo sessionRequestInfo, SubPlan subPlan) throws MobileHarnessException;

  protected abstract SubPlan prepareRunRetrySubPlan(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException;

  /** The retry subplan and the session request with the previous session's args preserved. */
  private record RetryContext(SubPlan subPlan, SessionRequestInfo sessionRequestInfo) {}

  private record PrevSessionProperties(
      Optional<String> testPlan, boolean hasTfModule, boolean hasNonTfModule) {}

  private static class ResolvedSubPlan {
    private final Path path;
    private final SubPlan subPlan;

    private ResolvedSubPlan(Path path, SubPlan subPlan) {
      this.path = path;
      this.subPlan = subPlan;
    }

    Path path() {
      return path;
    }

    SubPlan subPlan() {
      return subPlan;
    }

    static ResolvedSubPlan of(Path path, SubPlan subPlan) {
      return new ResolvedSubPlan(path, subPlan);
    }
  }

  private static class PreconditionDecorator {
    private final String decoratorName;
    @Nullable private final String specName;
    @Nullable private final JsonObject specJson;

    PreconditionDecorator(
        String decoratorName, @Nullable String specName, @Nullable JsonObject specJson) {
      this.decoratorName = decoratorName;
      this.specName = specName;
      this.specJson = specJson;
    }

    String getDecoratorName() {
      return decoratorName;
    }

    Optional<String> getSpecName() {
      return Optional.ofNullable(specName);
    }

    Optional<JsonObject> getSpecJson() {
      return Optional.ofNullable(specJson);
    }
  }
}
