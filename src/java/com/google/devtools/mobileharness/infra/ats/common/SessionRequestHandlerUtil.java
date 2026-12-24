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

package com.google.devtools.mobileharness.infra.ats.common;

import static com.google.common.base.Ascii.toLowerCase;
import static com.google.common.base.Enums.getIfPresent;
import static com.google.common.base.Strings.isNullOrEmpty;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableListMultimap.toImmutableListMultimap;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static com.google.common.primitives.Ints.saturatedCast;
import static com.google.devtools.mobileharness.shared.constant.LogRecordImportance.IMPORTANCE;
import static com.google.devtools.mobileharness.shared.constant.LogRecordImportance.Importance.IMPORTANT;
import static com.google.devtools.mobileharness.shared.util.base.ProtoTextFormat.shortDebugString;
import static java.lang.Math.max;
import static java.lang.Math.min;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;

import com.google.auto.value.AutoValue;
import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Ascii;
import com.google.common.base.Joiner;
import com.google.common.base.Splitter;
import com.google.common.collect.ArrayListMultimap;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableListMultimap;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableMultimap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ImmutableSetMultimap;
import com.google.common.collect.ListMultimap;
import com.google.common.collect.Maps;
import com.google.common.collect.Streams;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.deviceinfra.ext.devicemanagement.device.platform.android.realdevice.AndroidRealDeviceConstants;
import com.google.devtools.deviceinfra.shared.util.file.remote.constant.RemoteFileType;
import com.google.devtools.mobileharness.api.model.error.InfraErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessExceptionFactory;
import com.google.devtools.mobileharness.api.model.proto.Device.DeviceStatus;
import com.google.devtools.mobileharness.api.model.proto.Job.AllocationExitStrategy;
import com.google.devtools.mobileharness.infra.ats.common.plan.TestPlanParser;
import com.google.devtools.mobileharness.infra.ats.common.plan.TestPlanParser.TestPlanFilter;
import com.google.devtools.mobileharness.infra.ats.common.proto.SessionRequestInfo;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.DeviceInfo;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.ShardingMode;
import com.google.devtools.mobileharness.infra.ats.console.result.report.CertificationSuiteInfoFactory;
import com.google.devtools.mobileharness.infra.client.longrunningservice.Annotations.SessionGenDir;
import com.google.devtools.mobileharness.infra.client.longrunningservice.Annotations.SessionTempDir;
import com.google.devtools.mobileharness.platform.android.sdktool.adb.AndroidProperty;
import com.google.devtools.mobileharness.platform.android.xts.common.util.AbiUtil;
import com.google.devtools.mobileharness.platform.android.xts.common.util.MoblyTestLoader;
import com.google.devtools.mobileharness.platform.android.xts.common.util.XtsDirUtil;
import com.google.devtools.mobileharness.platform.android.xts.config.ConfigurationUtil;
import com.google.devtools.mobileharness.platform.android.xts.config.ModuleConfigurationHelper;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.ConfigurationProto.Configuration;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.ConfigurationProto.Device;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.DeviceConfigurationProto.DeviceConfigurations;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.DeviceConfigurationProto.ModuleDeviceConfiguration;
import com.google.devtools.mobileharness.platform.android.xts.constant.NonTradefedReportGeneratorConstants;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsPropertyName;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsPropertyName.Job;
import com.google.devtools.mobileharness.platform.android.xts.suite.ModuleArg;
import com.google.devtools.mobileharness.platform.android.xts.suite.SuiteCommon;
import com.google.devtools.mobileharness.platform.android.xts.suite.SuiteTestFilter;
import com.google.devtools.mobileharness.platform.android.xts.suite.TestSuiteHelper;
import com.google.devtools.mobileharness.platform.android.xts.suite.subplan.SubPlan;
import com.google.devtools.mobileharness.shared.util.base.ProtoTextFormat;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.file.local.ResUtil;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import com.google.devtools.mobileharness.shared.util.jobconfig.JobInfoCreator;
import com.google.devtools.mobileharness.shared.util.time.Sleeper;
import com.google.gson.Gson;
import com.google.inject.Provider;
import com.google.protobuf.TextFormat.ParseException;
import com.google.wireless.qa.mobileharness.shared.api.spec.MoblyAospTestSpec;
import com.google.wireless.qa.mobileharness.shared.api.spec.MoblyTestSpec;
import com.google.wireless.qa.mobileharness.shared.api.step.android.InstallApkStepConstants;
import com.google.wireless.qa.mobileharness.shared.constant.Dimension;
import com.google.wireless.qa.mobileharness.shared.constant.Dimension.Name;
import com.google.wireless.qa.mobileharness.shared.constant.Dimension.Value;
import com.google.wireless.qa.mobileharness.shared.model.job.JobInfo;
import com.google.wireless.qa.mobileharness.shared.proto.Job.Priority;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig.DeviceList;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig.Driver;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig.FileConfigList;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig.FileConfigList.FileConfig;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig.StringList;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig.StringMap;
import com.google.wireless.qa.mobileharness.shared.proto.JobConfig.SubDeviceSpec;
import com.google.wireless.qa.mobileharness.shared.proto.query.DeviceQuery;
import java.io.File;
import java.net.URLEncoder;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import javax.inject.Inject;

/** Helper class for ATS applications to create job config. */
public class SessionRequestHandlerUtil {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  public static final String ANDROID_REAL_DEVICE_TYPE = "AndroidRealDevice";
  public static final String ANDROID_LOCAL_EMULATOR_TYPE = "AndroidLocalEmulator";
  public static final String ANDROID_DEVICE_TYPE = "AndroidDevice";

  private static final String COMPATIBILITY_TEST_SUITE_CLASS_NAME =
      "com.android.compatibility.common.tradefed.testtype.suite.CompatibilityTestSuite";

  private static final Pattern MODULE_PARAMETER_PATTERN =
      Pattern.compile(".*\\[(?<moduleParam>.*)]$");

  private static final Duration JOB_TEST_TIMEOUT_DIFF = Duration.ofMinutes(1L);
  public static final Duration DEFAULT_TRADEFED_JOB_TIMEOUT = Duration.ofDays(15L);
  public static final Duration DEFAULT_TRADEFED_START_TIMEOUT = Duration.ofDays(14L);
  private static final Duration DEFAULT_NON_TRADEFED_JOB_TIMEOUT = Duration.ofDays(5L);
  private static final Duration DEFAULT_NON_TRADEFED_START_TIMEOUT = Duration.ofDays(4L);

  // Max waiting time for device to be ready is 30s * 40 = 20 minutes.
  private static final Duration GET_DEVICE_FOR_ATS_SERVER_RETRY_INTERVAL = Duration.ofSeconds(30);
  private static final int GET_DEVICE_FOR_ATS_SERVER_MAX_RETRY_ATTEMPTS = 40;

  private static final ImmutableList<String> XTS_TYPE_THAT_NEED_TEST_HARNESS_PROPERTY_FALSE =
      ImmutableList.of("cts", "mcts");

  private final LocalFileUtil localFileUtil;
  private final ConfigurationUtil configurationUtil;
  private final ModuleConfigurationHelper moduleConfigurationHelper;
  private final CertificationSuiteInfoFactory certificationSuiteInfoFactory;
  private final Path sessionGenDir;
  private final Path sessionTempDir;
  private final Provider<ResUtil> resUtilProvider;
  private final LocalDeviceUtil localDeviceUtil;
  private final MoblyTestLoader moblyTestLoader;
  private final TestPlanParser testPlanParser;
  private final Sleeper sleeper;
  private final AtsMasterUtil atsMasterUtil;

  @Inject
  SessionRequestHandlerUtil(
      LocalFileUtil localFileUtil,
      ConfigurationUtil configurationUtil,
      ModuleConfigurationHelper moduleConfigurationHelper,
      CertificationSuiteInfoFactory certificationSuiteInfoFactory,
      @SessionGenDir Path sessionGenDir,
      @SessionTempDir Path sessionTempDir,
      Provider<ResUtil> resUtilProvider,
      LocalDeviceUtil localDeviceUtil,
      MoblyTestLoader moblyTestLoader,
      TestPlanParser testPlanParser,
      Sleeper sleeper,
      AtsMasterUtil atsMasterUtil) {
    this.localFileUtil = localFileUtil;
    this.configurationUtil = configurationUtil;
    this.moduleConfigurationHelper = moduleConfigurationHelper;
    this.certificationSuiteInfoFactory = certificationSuiteInfoFactory;
    this.sessionGenDir = sessionGenDir;
    this.sessionTempDir = sessionTempDir;
    this.resUtilProvider = resUtilProvider;
    this.localDeviceUtil = localDeviceUtil;
    this.moblyTestLoader = moblyTestLoader;
    this.testPlanParser = testPlanParser;
    this.sleeper = sleeper;
    this.atsMasterUtil = atsMasterUtil;
  }

  /** Information used to create the Tradefed job. */
  @AutoValue
  public abstract static class TradefedJobInfo {

    /** Creates a {@link TradefedJobInfo}. */
    public static TradefedJobInfo of(
        JobConfig jobConfig, ImmutableMap<XtsPropertyName, String> extraJobProperties) {
      return new AutoValue_SessionRequestHandlerUtil_TradefedJobInfo(jobConfig, extraJobProperties);
    }

    /** The job config. */
    public abstract JobConfig jobConfig();

    /** Extra properties to set in the created job. */
    public abstract ImmutableMap<XtsPropertyName, String> extraJobProperties();
  }

  /**
   * Gets a list of SubDeviceSpec for the job. One SubDeviceSpec maps to one sub device used for
   * running the job as the job may need multiple devices to run the test.
   */
  public ImmutableList<SubDeviceSpec> getSessionSubDeviceSpecList(
      SessionRequestInfo sessionRequestInfo, boolean forMultiDeviceJob)
      throws MobileHarnessException, InterruptedException {

    // ATS UI solely rely on user handpicked devices, and don't need CLI param
    // to filter devices. In the future, will use MH native dimensions for advanced filtering.
    if (sessionRequestInfo.getIsAtsServerRequest()) {
      return getSubDeviceSpecListForAtsServerRequest(sessionRequestInfo, forMultiDeviceJob);
    }

    String testPlan = sessionRequestInfo.getTestPlan();
    String xtsType = sessionRequestInfo.getXtsType();
    ImmutableSet<DeviceDetails> availableDevices =
        localDeviceUtil.getLocalAvailableDevices(sessionRequestInfo);
    // In MODULE sharding mode without an explicit --shard-count, default multi-device jobs to all
    // available devices (while single-device jobs below still request 1 device each).
    int requestedShardCount =
        sessionRequestInfo.hasShardCount()
            ? sessionRequestInfo.getShardCount()
            : shouldEnableModuleSharding(sessionRequestInfo) ? availableDevices.size() : 0;
    int minDeviceCount = testPlan.matches(xtsType + "-multi-?device") ? 2 : 1;
    int shardCount = max(requestedShardCount, minDeviceCount);
    // For single-device jobs (e.g. MODULE sharding mode), allocate exactly one device matching
    // any of the available devices so multiple shards can run concurrently on separate devices.
    // Exclude cached offline devices (e.g., disconnected or in recovery/fastboot) so shards only
    // run on online devices and resume on a cached device once it is detected online again.
    if (!forMultiDeviceJob) {
      return pickAndroidOnlineDevices(
          sessionRequestInfo,
          availableDevices.stream().map(DeviceDetails::id).collect(toImmutableSet()),
          /* shardCount= */ 1,
          /* excludeOfflineInCache= */ true);
    }
    if (sessionRequestInfo.getDeviceSerialsList().isEmpty()) {
      return pickAndroidOnlineDevices(
          sessionRequestInfo,
          availableDevices.stream().map(DeviceDetails::id).collect(toImmutableSet()),
          shardCount,
          /* excludeOfflineInCache= */ false);
    }

    return availableDevices.stream()
        .map(deviceDetails ->
            SubDeviceSpec.newBuilder()
                .setType(getTradefedRequiredDeviceType(sessionRequestInfo))
                .setDimensions(
                    StringMap.newBuilder().putContent(Name.ID.lowerCaseName(), deviceDetails.id()))
                .build())
        .collect(toImmutableList());
  }

  private ImmutableList<SubDeviceSpec> getSubDeviceSpecListForAtsServerRequest(
      SessionRequestInfo sessionRequestInfo, boolean forMultiDeviceJob)
      throws MobileHarnessException, InterruptedException {
    if (sessionRequestInfo.getDeviceSerialsList().isEmpty()) {
      throw MobileHarnessExceptionFactory.createUserFacingException(
          InfraErrorId.OLCS_NO_AVAILABLE_DEVICE,
          "Device serials are required for ATS server requests.",
          /* cause= */ null);
    }

    // TODO: Wait when session is just started.
    waitForRequestedDevicesToBeReady(sessionRequestInfo);

    Map<String, String> extraDimensions = new HashMap<>();
    if (Flags.isOmniMode.getNonNull() && needTestHarnessPropertyFalse(sessionRequestInfo)) {
      extraDimensions.put(toLowerCase(AndroidProperty.PERSIST_TEST_HARNESS.name()), Value.FALSE);
    }
    if (!forMultiDeviceJob) {
      // Exclude cached offline devices (e.g., disconnected or in recovery/fastboot) so
      // single-device
      // jobs only run on online devices and resume on a cached device once it is detected online.
      StringMap dimensions =
          StringMap.newBuilder()
              .putContent(
                  Name.UUID.lowerCaseName(),
                  String.format(
                      "%s(%s)",
                      Value.PREFIX_REGEX,
                      Joiner.on('|').join(sessionRequestInfo.getDeviceSerialsList())))
              .putContent(Name.OFFLINE_IN_CACHE.lowerCaseName(), Value.EXCLUDE)
              .putAllContent(extraDimensions)
              .build();
      return ImmutableList.of(
          SubDeviceSpec.newBuilder()
              .setType(getTradefedRequiredDeviceType(sessionRequestInfo))
              .setDimensions(dimensions)
              .build());
    } else {

      Stream<String> deviceSerials = sessionRequestInfo.getDeviceSerialsList().stream();
      // TODO: replace the allowPartialDeviceMatch with a enum for more device match
      // strategy.
      if (sessionRequestInfo.getAllowPartialDeviceMatch()) {
        ImmutableList<
                com.google.wireless.qa.mobileharness.shared.proto.query.DeviceQuery.DeviceInfo>
            allOnlineAndroidDevices = atsMasterUtil.queryAndroidDevicesFromMaster();
        // Use UUID instead of id because the id is not unique for virtual devices on different
        // hosts, but UUID is for them. Example: the id is 0.0.0.0:6520 and is same for those from
        // different hosts, and UUID is hostname:6520 which is unique.
        ImmutableSet<String> availableDeviceUuids =
            allOnlineAndroidDevices.stream()
                .filter(deviceInfo ->
                    Ascii.equalsIgnoreCase(deviceInfo.getStatus(), DeviceStatus.IDLE.name()))
                .map(deviceInfo ->
                    deviceInfo.getDimensionList().stream()
                        .filter(dimension ->
                            dimension.getName().equals(Ascii.toLowerCase(Name.UUID.name())))
                        .findFirst()
                        .map(DeviceQuery.Dimension::getValue))
                .filter(Optional::isPresent)
                .map(Optional::get)
                .collect(toImmutableSet());
        ImmutableList<String> onlineDeviceSerials =
            deviceSerials.filter(availableDeviceUuids::contains).collect(toImmutableList());
        if (onlineDeviceSerials.isEmpty()) {
          throw MobileHarnessExceptionFactory.createUserFacingException(
              InfraErrorId.OLCS_NO_AVAILABLE_DEVICE,
              "Although partial device match is allowed, none of the selected devices are ready"
                  + " (IDLE) to run the test. If this is unexpected, you may need to increase"
                  + " the device recovery timeout to allow longer recovery time before creating"
                  + " the job.",
              /* cause= */ null);
        }
        deviceSerials = onlineDeviceSerials.stream();
      }
      return deviceSerials
          .map(deviceSerial ->
              SubDeviceSpec.newBuilder()
                  .setType(getTradefedRequiredDeviceType(sessionRequestInfo))
                  .setDimensions(
                      StringMap.newBuilder()
                          .putContent(Name.UUID.lowerCaseName(), deviceSerial)
                          .putAllContent(extraDimensions))
                  .build())
          .collect(toImmutableList());
    }
  }

  /**
   * Waits for all devices specified in the {@code sessionRequestInfo} to become available.
   *
   * <p>This method repeatedly queries for device details until all requested device serials are
   * present. It will retry up to {@link #GET_DEVICE_FOR_ATS_SERVER_MAX_RETRY_ATTEMPTS} times,
   * waiting for {@link #GET_DEVICE_FOR_ATS_SERVER_RETRY_INTERVAL} between each attempt.
   *
   * <p>If any of the requested devices are still not found after all retry attempts, this method
   * will log a warning but will not throw an exception. The caller is responsible for handling the
   * case where some devices might be missing.
   *
   * @param sessionRequestInfo Information about the session request, including the list of
   *     requested device serials.
   * @throws MobileHarnessException if there's an error while retrieving device details.
   * @throws InterruptedException if the thread is interrupted while sleeping between retries.
   */
  private void waitForRequestedDevicesToBeReady(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException, InterruptedException {
    ImmutableSet<String> requestedSerials =
        ImmutableSet.copyOf(sessionRequestInfo.getDeviceSerialsList());
    Set<String> missingSerials = new HashSet<>(requestedSerials);
    int attempt = 0;

    while (!missingSerials.isEmpty() && attempt < GET_DEVICE_FOR_ATS_SERVER_MAX_RETRY_ATTEMPTS) {
      ImmutableSet<String> onlineDeviceIds =
          atsMasterUtil.queryAndroidDevicesFromMaster().stream()
              .filter(deviceInfo ->
                  Ascii.equalsIgnoreCase(deviceInfo.getStatus(), DeviceStatus.BUSY.name())
                      || Ascii.equalsIgnoreCase(deviceInfo.getStatus(), DeviceStatus.IDLE.name()))
              .map(
                  com.google.wireless.qa.mobileharness.shared.proto.query.DeviceQuery.DeviceInfo
                      ::getId)
              .collect(toImmutableSet());
      missingSerials.clear();
      missingSerials.addAll(requestedSerials);
      missingSerials.removeAll(onlineDeviceIds);

      if (!missingSerials.isEmpty()) {
        attempt++;
        if (attempt < GET_DEVICE_FOR_ATS_SERVER_MAX_RETRY_ATTEMPTS) {
          logger.atWarning().log(
              "Devices %s not found or not ready, retry attempt %d/%d in %s...",
              missingSerials,
              attempt,
              GET_DEVICE_FOR_ATS_SERVER_MAX_RETRY_ATTEMPTS,
              GET_DEVICE_FOR_ATS_SERVER_RETRY_INTERVAL);
          sleeper.sleep(GET_DEVICE_FOR_ATS_SERVER_RETRY_INTERVAL);
        }
      }
    }

    if (!missingSerials.isEmpty()) {
      logger.atWarning().log(
          "Devices %s are still missing or not ready after %d attempts.",
          missingSerials, GET_DEVICE_FOR_ATS_SERVER_MAX_RETRY_ATTEMPTS);
    }
  }

  private ImmutableList<SubDeviceSpec> pickAndroidOnlineDevices(
      SessionRequestInfo sessionRequestInfo,
      Set<String> allMatchAndroidOnlineDevices,
      int shardCount,
      boolean excludeOfflineInCache) {
    StringMap.Builder dimensions =
        StringMap.newBuilder()
            .putContent(
                Name.ID.lowerCaseName(),
                String.format(
                    "%s(%s)",
                    Value.PREFIX_REGEX, Joiner.on('|').join(allMatchAndroidOnlineDevices)));
    if (excludeOfflineInCache) {
      dimensions.putContent(Name.OFFLINE_IN_CACHE.lowerCaseName(), Value.EXCLUDE);
    }
    SubDeviceSpec subDeviceSpec =
        SubDeviceSpec.newBuilder()
            .setType(getTradefedRequiredDeviceType(sessionRequestInfo))
            .setDimensions(dimensions.build())
            .build();
    if (shardCount <= 1 && !allMatchAndroidOnlineDevices.isEmpty()) {
      return ImmutableList.of(subDeviceSpec);
    }
    int numOfNeededDevices = min(allMatchAndroidOnlineDevices.size(), shardCount);
    return ImmutableList.copyOf(Collections.nCopies(numOfNeededDevices, subDeviceSpec));
  }

  private static String getTradefedRequiredDeviceType(SessionRequestInfo info) {
    if (Flags.atsRunTfOnAndroidRealDevice.getNonNull()) {
      return ANDROID_REAL_DEVICE_TYPE;
    }
    return info.hasDeviceType() ? info.getDeviceType() : ANDROID_DEVICE_TYPE;
  }

  public JobInfo createXtsTradefedTestJob(
      SessionRequestInfo sessionRequestInfo, TradefedJobInfo tradefedJobInfo)
      throws MobileHarnessException, InterruptedException {
    JobInfo jobInfo =
        JobInfoCreator.createJobInfo(
            tradefedJobInfo.jobConfig(),
            ImmutableList.of(),
            tradefedJobInfo.jobConfig().getGenFileDir(),
            createJobTmpDir(tradefedJobInfo.jobConfig().getName()).toString());
    addSessionClientIdToJobInfo(jobInfo, sessionRequestInfo);
    jobInfo.properties().add(Job.IS_XTS_TF_JOB, "true");
    injectCommonParams(jobInfo);
    if (Flags.enablePersistentCache.getNonNull()) {
      urlForWorkerResolve(sessionRequestInfo)
          .ifPresent(url -> addUrlToPersistentCacheList(jobInfo, url));
    }
    tradefedJobInfo
        .extraJobProperties()
        .forEach((key, value) -> jobInfo.properties().add(key, value));
    printCreatedJobInfo(jobInfo, /* isTf= */ true);
    return jobInfo;
  }

  public static Optional<String> urlForWorkerResolve(SessionRequestInfo sessionRequestInfo) {
    if (Flags.transferResourcesFromController.getNonNull()) {
      return sessionRequestInfo.hasAndroidXtsZip()
          ? Optional.of(sessionRequestInfo.getAndroidXtsZip())
          : Optional.empty(); // Local url in controller.
    } else {
      if (sessionRequestInfo.hasAndroidXtsZipDownloadUrl()
          && isDownloadUrlSupported(sessionRequestInfo.getAndroidXtsZipDownloadUrl())) {
        return Optional.of(sessionRequestInfo.getAndroidXtsZipDownloadUrl());
      }
      return sessionRequestInfo.hasAndroidXtsZip()
          ? Optional.of(sessionRequestInfo.getAndroidXtsZip())
          : Optional.empty();
    }
  }

  private static boolean isDownloadUrlSupported(String url) {
    return url.startsWith(RemoteFileType.GCS.prefix());
  }

  private void addUrlToPersistentCacheList(JobInfo jobInfo, String url) {
    List<String> urls =
        new ArrayList<>(
            jobInfo
                .params()
                .getList(
                    JobInfo.PARAM_PERSISTENT_CACHE_FILE_LIST,
                    JobInfo.PERSISTENT_CACHE_FILE_LIST_SEPARATOR,
                    ImmutableList.of()));
    urls.add(url);
    jobInfo
        .params()
        .addList(
            JobInfo.PARAM_PERSISTENT_CACHE_FILE_LIST,
            urls,
            JobInfo.PERSISTENT_CACHE_FILE_LIST_SEPARATOR);
  }

  /** Gets all local tradefed configs. */
  private ImmutableMap<String, Configuration> getLocalTradefedConfigs(
      SessionRequestInfo sessionRequestInfo) {
    Path xtsRootDir = Path.of(sessionRequestInfo.getXtsRootDir());
    if (!localFileUtil.isDirExist(xtsRootDir)) {
      logger.atInfo().log(
          "xTS root dir [%s] doesn't exist, skip getting all TF modules.", xtsRootDir);
      return ImmutableMap.of();
    }
    String xtsType = sessionRequestInfo.getXtsType();
    return configurationUtil.getConfigsFromDirs(
        ImmutableList.of(XtsDirUtil.getXtsTestCasesDir(xtsRootDir, xtsType).toFile()));
  }

  /** Gets all local tradefed modules which doesn't include the mcts modules. */
  public ImmutableSet<String> getAllLocalTradefedModules(SessionRequestInfo sessionRequestInfo) {
    return getLocalTradefedConfigs(sessionRequestInfo).values().stream()
        .map(config -> config.getMetadata().getXtsModule())
        .collect(toImmutableSet());
  }

  private static ImmutableListMultimap<String, String> getModuleMetadata(Configuration config) {
    return config.getConfigDescriptor().getMetadataMap().values().stream()
        .flatMap(metadata ->
            metadata.getValueList().stream()
                .map(value -> Maps.immutableEntry(metadata.getKey(), value)))
        .collect(toImmutableListMultimap(Entry::getKey, Entry::getValue));
  }

  private TestPlanFilter getTestPlanFilter(
      Path xtsRootDir, SessionRequestInfo sessionRequestInfo, String testPlan)
      throws MobileHarnessException {
    return testPlan.isEmpty()
        ? TestPlanFilter.create(
            ImmutableSet.of(),
            ImmutableSet.of(),
            ImmutableMultimap.of(),
            ImmutableMultimap.of(),
            ImmutableSet.of())
        : testPlanParser.parseFilters(xtsRootDir, sessionRequestInfo.getXtsType(), testPlan);
  }

  private TestPlanFilter getTestPlanFilter(Path xtsRootDir, SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException {
    return getTestPlanFilter(xtsRootDir, sessionRequestInfo, sessionRequestInfo.getTestPlan());
  }

  private static ImmutableMultimap<String, String> getModuleMetadataIncludeFilters(
      SessionRequestInfo sessionRequestInfo, TestPlanFilter testPlanFilter) {
    ImmutableMultimap.Builder<String, String> moduleMetadataIncludeFiltersBuilder =
        ImmutableMultimap.builder();
    sessionRequestInfo
        .getModuleMetadataIncludeFiltersMap()
        .forEach((key, filterValues) ->
            moduleMetadataIncludeFiltersBuilder.putAll(key, filterValues.getValuesList()));
    return moduleMetadataIncludeFiltersBuilder
        .putAll(testPlanFilter.moduleMetadataIncludeFilters())
        .build();
  }

  private static ImmutableMultimap<String, String> getModuleMetadataExcludeFilters(
      SessionRequestInfo sessionRequestInfo, TestPlanFilter testPlanFilter) {
    ImmutableMultimap.Builder<String, String> moduleMetadataExcludeFiltersBuilder =
        ImmutableMultimap.builder();
    sessionRequestInfo
        .getModuleMetadataExcludeFiltersMap()
        .forEach((key, filterValues) ->
            moduleMetadataExcludeFiltersBuilder.putAll(key, filterValues.getValuesList()));
    return moduleMetadataExcludeFiltersBuilder
        .putAll(testPlanFilter.moduleMetadataExcludeFilters())
        .build();
  }

  private ImmutableSet<String> getStringSetFromResourceFile(String resPathInJar)
      throws MobileHarnessException {
    String filePath = resUtilProvider.get().getResourceFile(getClass(), resPathInJar);
    return localFileUtil.readLineListFromFile(filePath).stream()
        .map(String::trim)
        .filter(line -> !line.isEmpty())
        .collect(toImmutableSet());
  }

  /** Gets all local tradefed modules including the mcts modules from the static list. */
  public ImmutableSet<String> getStaticFullTradefedModules() throws MobileHarnessException {
    return getStringSetFromResourceFile(
        "/devtools/mobileharness/infra/controller/test/util/xtsdownloader/configs/cts_list.txt");
  }

  /** Gets all mcts modules from the static list. */
  public ImmutableSet<String> getStaticMctsModules() throws MobileHarnessException {
    return getStringSetFromResourceFile(
        "/devtools/mobileharness/infra/controller/test/util/xtsdownloader/configs/mcts_list.txt");
  }

  /**
   * Gets a list of filtered tradefed modules.
   *
   * <p>The list of modules is filtered by include/exclude filters and the given module names.
   *
   * @param sessionRequestInfo info about the session request
   * @param dynamicMctsModules canonical set of dynamic MCTS module names downloaded during the
   *     setup job, or empty to fallback to static MCTS modules
   * @return a list of filtered tradefed modules.
   * @throws MobileHarnessException if no tradefed modules could satisfy the given filters.
   */
  public ImmutableList<String> getFilteredTradefedModules(
      SessionRequestInfo sessionRequestInfo, ImmutableSet<String> dynamicMctsModules)
      throws MobileHarnessException {
    return getFilteredTradefedModules(sessionRequestInfo, dynamicMctsModules, /* subPlan= */ null);
  }

  /**
   * Gets a list of filtered tradefed modules.
   *
   * <p>The list of modules is filtered by include/exclude filters and the given module names. When
   * {@code subPlan} declares TF strict include filters, its TF include and strict include filters
   * replace the include filters from the test plan and command line while exclude filters still
   * apply.
   */
  public ImmutableList<String> getFilteredTradefedModules(
      SessionRequestInfo sessionRequestInfo,
      ImmutableSet<String> dynamicMctsModules,
      @Nullable SubPlan subPlan)
      throws MobileHarnessException {
    Path xtsRootDir = Path.of(sessionRequestInfo.getXtsRootDir());
    if (!localFileUtil.isDirExist(xtsRootDir)) {
      throw MobileHarnessExceptionFactory.createUserFacingException(
          InfraErrorId.OLCS_INEXISTENT_XTS_ROOT_DIR,
          String.format("Inexistent xTS root dir: %s", xtsRootDir),
          /* cause= */ null);
    }

    TestPlanFilter testPlanFilter = getTestPlanFilter(xtsRootDir, sessionRequestInfo);
    ImmutableMultimap<String, String> moduleMetadataIncludeFilters =
        getModuleMetadataIncludeFilters(sessionRequestInfo, testPlanFilter);
    ImmutableMultimap<String, String> moduleMetadataExcludeFilters =
        getModuleMetadataExcludeFilters(sessionRequestInfo, testPlanFilter);

    ImmutableSet<String> localTfModules =
        getLocalTradefedConfigs(sessionRequestInfo).values().stream()
            .filter(config ->
                filterModuleByConfigMetadata(
                    getModuleMetadata(config),
                    moduleMetadataIncludeFilters,
                    moduleMetadataExcludeFilters))
            .map(config -> config.getMetadata().getXtsModule())
            .collect(toImmutableSet());
    ImmutableSet<String> mctsModules =
        dynamicMctsModules.isEmpty() ? getStaticMctsModules() : dynamicMctsModules;
    ImmutableSet<String> allTfModules =
        Stream.concat(localTfModules.stream(), mctsModules.stream()).collect(toImmutableSet());

    // For "run retry" command handled by TF, consider the module filter as include filter.
    boolean isTfRetryWithModules =
        SessionHandlerHelper.isRunRetry(sessionRequestInfo.getTestPlan())
            && SessionHandlerHelper.useTfRetry(
                sessionRequestInfo.getIsAtsServerRequest(),
                sessionRequestInfo.getXtsType(),
                sessionRequestInfo.getTestSuiteInfo().hasTestSuiteVersion()
                    ? sessionRequestInfo.getTestSuiteInfo().getTestSuiteVersion()
                    : null)
            && !sessionRequestInfo.getModuleNamesList().isEmpty();

    ImmutableList<String> modules =
        isTfRetryWithModules
            ? ImmutableList.of()
            : ImmutableList.copyOf(sessionRequestInfo.getModuleNamesList());
    ImmutableSet<String> givenMatchedTfModules =
        modules.isEmpty() ? allTfModules : matchModules(modules, allTfModules);
    // Filter modules by include/exclude filters.
    // For "run with strict include filters" (--strict-include-filter set), the include filters
    // and exclude filters will be ignored.
    // For a subplan with strict_include entries, the include filters from the test plan and
    // command line are replaced by the subplan's TF include and strict_include filters while
    // exclude filters still apply.
    ImmutableList<SuiteTestFilter> includeFilters;
    if (!sessionRequestInfo.getStrictIncludeFiltersList().isEmpty()) {
      includeFilters =
          sessionRequestInfo.getStrictIncludeFiltersList().stream()
              .map(SuiteTestFilter::create)
              .collect(toImmutableList());
    } else if (subPlan != null && subPlan.hasAnyTfStrictIncludeFilters()) {
      includeFilters =
          Stream.concat(
                  subPlan.getStrictIncludeFiltersMultimap().keySet().stream(),
                  subPlan.getIncludeFiltersMultimap().keySet().stream())
              .map(SuiteTestFilter::create)
              .collect(toImmutableList());
    } else {
      includeFilters =
          Streams.concat(
                  sessionRequestInfo.getIncludeFiltersList().stream(),
                  isTfRetryWithModules
                      ? sessionRequestInfo.getModuleNamesList().stream()
                      : Stream.empty(),
                  testPlanFilter.includeFilters().stream())
              .map(SuiteTestFilter::create)
              .collect(toImmutableList());
    }
    ImmutableList<SuiteTestFilter> excludeFilters =
        sessionRequestInfo.getStrictIncludeFiltersList().isEmpty()
            ? Stream.concat(
                    sessionRequestInfo.getExcludeFiltersList().stream(),
                    testPlanFilter.excludeFilters().stream())
                .map(SuiteTestFilter::create)
                .collect(toImmutableList())
            : ImmutableList.of();

    ImmutableList.Builder<String> filteredModulesBuilder = ImmutableList.builder();
    for (String module : givenMatchedTfModules) {
      if (excludeFilters.stream()
          .anyMatch(
              filter -> filter.testName().isEmpty() && filter.matchModule(module, null, null))) {
        continue;
      }
      if (!includeFilters.isEmpty()
          && includeFilters.stream().noneMatch(filter -> filter.matchModuleName(module))) {
        continue;
      }
      filteredModulesBuilder.add(module);
    }
    ImmutableList<String> filteredModules = filteredModulesBuilder.build();

    if (filteredModules.isEmpty()) {
      throw MobileHarnessExceptionFactory.createUserFacingException(
          InfraErrorId.XTS_NO_MATCHED_TRADEFED_MODULES,
          String.format("No matched tradefed modules from the given modules: %s", modules),
          /* cause= */ null);
    }

    return filteredModules;
  }

  /** Initializes a {@link JobConfig} for a tradefed job. */
  public JobConfig initializeJobConfig(
      SessionRequestInfo sessionRequestInfo,
      Map<String, String> driverParams,
      ImmutableList<SubDeviceSpec> subDeviceSpecList,
      ImmutableMultimap<String, String> jobFiles)
      throws InterruptedException, MobileHarnessException {
    String testPlan = sessionRequestInfo.getTestPlan();
    String xtsType = sessionRequestInfo.getXtsType();

    // TODO: migrate multi-device tests to non-TF
    int minDeviceCount = testPlan.matches(xtsType + "-multi-?device") ? 2 : 1;
    if (subDeviceSpecList.size() < minDeviceCount) {
      throw MobileHarnessExceptionFactory.createUserFacingException(
          InfraErrorId.OLCS_NO_ENOUGH_MATCHED_DEVICES,
          "Found no enough devices to create the job config.",
          /* cause= */ null);
    }

    Duration jobTimeout =
        (sessionRequestInfo.getJobTimeout().getSeconds() == 0
                && sessionRequestInfo.getJobTimeout().getNanos() == 0)
            ? DEFAULT_TRADEFED_JOB_TIMEOUT
            : Duration.ofSeconds(
                sessionRequestInfo.getJobTimeout().getSeconds(),
                sessionRequestInfo.getJobTimeout().getNanos());
    Duration testTimeout = calculateTestTimeout(jobTimeout);
    Duration startTimeout =
        (sessionRequestInfo.getStartTimeout().getSeconds() == 0
                && sessionRequestInfo.getStartTimeout().getNanos() == 0)
            ? DEFAULT_TRADEFED_START_TIMEOUT
            : Duration.ofSeconds(
                sessionRequestInfo.getStartTimeout().getSeconds(),
                sessionRequestInfo.getStartTimeout().getNanos());

    String name = "xts-tradefed-test-job";
    Path jobGenDir = createJobGenDir(name);
    JobConfig.Builder jobConfigBuilder =
        JobConfig.newBuilder()
            .setName(name)
            .setExecMode("local")
            .setJobTimeoutSec(saturatedCast(jobTimeout.toSeconds()))
            .setTestTimeoutSec(saturatedCast(testTimeout.toSeconds()))
            .setStartTimeoutSec(startTimeout.toSeconds())
            .setPriority(Priority.HIGH)
            .setTestAttempts(1)
            .setTests(
                StringList.newBuilder().addContent(String.format("xts-tradefed-test-%s", testPlan)))
            .setDevice(DeviceList.newBuilder().addAllSubDeviceSpec(subDeviceSpecList))
            .setDriver(
                Driver.newBuilder()
                    .setName("TradefedTest")
                    .setParam(new Gson().toJson(driverParams)))
            .setGenFileDir(jobGenDir.toString());
    if (!jobFiles.isEmpty()) {
      jobConfigBuilder.setFiles(
          FileConfigList.newBuilder()
              .addAllContent(
                  jobFiles.asMap().entrySet().stream()
                      .map(entry ->
                          FileConfig.newBuilder()
                              .setTag(entry.getKey())
                              .addAllPath(entry.getValue())
                              .build())
                      .collect(toImmutableList())));
    }
    JobConfig jobConfig = jobConfigBuilder.build();
    logger.atInfo().log("TradefedTest job config: %s", shortDebugString(jobConfig));
    return jobConfig;
  }

  /**
   * Adds xts module info to the {@code SessionRequestInfo}. This is required step before creating
   * non-tradefed jobs or checking if it can do so. And the info is needed for result processing.
   *
   * @return an updated {@code SessionRequestInfo}
   */
  public SessionRequestInfo addXtsModuleInfo(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException, InterruptedException {
    SessionRequestInfo.Builder updatedSessionRequestInfo = sessionRequestInfo.toBuilder();

    Path xtsRootDir = Path.of(sessionRequestInfo.getXtsRootDir());
    if (!localFileUtil.isDirExist(xtsRootDir)) {
      logger.atInfo().log(
          "xTS root dir [%s] doesn't exist, skip creating non-tradefed jobs.", xtsRootDir);
      return SessionRequestInfoUtil.buildAndValidate(updatedSessionRequestInfo);
    }

    String xtsType = sessionRequestInfo.getXtsType();
    ImmutableMap<String, Configuration> configsMap =
        configurationUtil.getConfigsV2FromDirs(
            ImmutableList.of(XtsDirUtil.getXtsTestCasesDir(xtsRootDir, xtsType).toFile()));
    updatedSessionRequestInfo.clearV2ConfigsMap().putAllV2ConfigsMap(configsMap);

    // Gets expanded modules with abi and module parameters (if any).
    TestSuiteHelper testSuiteHelper =
        getTestSuiteHelper(xtsRootDir.toString(), xtsType, sessionRequestInfo);
    updatedSessionRequestInfo
        .clearExpandedModules()
        .putAllExpandedModules(
            ImmutableMap.copyOf(
                testSuiteHelper.loadTests(
                    sessionRequestInfo.hasDeviceInfo()
                        ? sessionRequestInfo.getDeviceInfo()
                        : null)));

    List<String> modules = sessionRequestInfo.getModuleNamesList();
    ImmutableSet<String> allNonTfModules = getNonTfModules(configsMap);
    updatedSessionRequestInfo
        .clearGivenMatchedNonTfModules()
        .addAllGivenMatchedNonTfModules(matchModules(modules, allNonTfModules));
    return SessionRequestInfoUtil.buildAndValidate(updatedSessionRequestInfo);
  }

  public static boolean shouldEnableModuleSharding(SessionRequestInfo sessionRequestInfo) {
    return sessionRequestInfo.getShardingMode().equals(ShardingMode.MODULE)
        && sessionRequestInfo.getTestName().isEmpty()
        && !SessionHandlerHelper.isRunRetry(sessionRequestInfo.getTestPlan())
        && !SessionHandlerHelper.isNoopTestPlan(sessionRequestInfo.getTestPlan());
  }

  public Optional<DeviceInfo> getDeviceInfo(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException, InterruptedException {
    // TODO: Wait when session is just started.
    if (sessionRequestInfo.getIsAtsServerRequest()
        && !sessionRequestInfo.getDeviceSerialsList().isEmpty()) {
      waitForRequestedDevicesToBeReady(sessionRequestInfo);
    }
    Optional<DeviceInfo> deviceInfo =
        Flags.enableAtsMode.getNonNull()
            ? getDeviceInfoFromMaster(sessionRequestInfo)
            : localDeviceUtil.getDeviceInfoFromLocal(sessionRequestInfo);

    logger.atInfo().log("Obtained device info: %s", deviceInfo.orElse(null));
    return deviceInfo;
  }

  private Optional<DeviceInfo> getDeviceInfoFromMaster(SessionRequestInfo sessionRequestInfo)
      throws MobileHarnessException, InterruptedException {
    Optional<com.google.wireless.qa.mobileharness.shared.proto.query.DeviceQuery.DeviceInfo>
        queryDeviceInfo =
            atsMasterUtil.queryAndroidDevicesFromMaster().stream()
                .filter(deviceInfo ->
                    Ascii.equalsIgnoreCase(deviceInfo.getStatus(), DeviceStatus.BUSY.name())
                        || Ascii.equalsIgnoreCase(
                            deviceInfo.getStatus(), DeviceStatus.IDLE.name())) // in healthy state.
                .filter(deviceInfo -> {
                  if (sessionRequestInfo.getDeviceSerialsList().isEmpty()) {
                    return true;
                  } else {
                    return sessionRequestInfo.getDeviceSerialsList().contains(deviceInfo.getId());
                  }
                })
                .findFirst();
    if (queryDeviceInfo.isEmpty()) {
      logger
          .atInfo()
          .with(IMPORTANCE, IMPORTANT)
          .log("No match Android devices, return empty device info.");
      return Optional.empty();
    }

    return Optional.of(
        DeviceInfo.newBuilder()
            .setDeviceId(queryDeviceInfo.get().getId())
            .setSupportedAbiList(
                queryDeviceInfo.get().getDimensionList().stream()
                    .filter(dimension ->
                        dimension
                            .getName()
                            .equals(Ascii.toLowerCase(AndroidProperty.ABILIST.name())))
                    .map(DeviceQuery.Dimension::getValue)
                    .findFirst()
                    .orElse(""))
            .setSupportedAbi(
                queryDeviceInfo.get().getDimensionList().stream()
                    .filter(dimension ->
                        dimension.getName().equals(Ascii.toLowerCase(AndroidProperty.ABI.name())))
                    .map(DeviceQuery.Dimension::getValue)
                    .findFirst()
                    .orElse(""))
            .build());
  }

  /**
   * Checks if non-tradefed jobs can be created based on the {@code SessionRequestInfo}.
   *
   * <p>Non-tradefed jobs can be created if:
   *
   * <ul>
   *   <li>The test plan is a retry.
   *   <li>Or, no specific modules were requested.
   *   <li>Or, at least one of the requested modules is a non-tradefed module.
   * </ul>
   *
   * @return true if non-tradefed jobs can be created.
   */
  public boolean canCreateNonTradefedJobs(SessionRequestInfo sessionRequestInfo) {
    if (SessionHandlerHelper.isNoopTestPlan(sessionRequestInfo.getTestPlan())) {
      return false;
    }
    if (SessionHandlerHelper.isRunRetry(sessionRequestInfo.getTestPlan())) {
      return true;
    }
    return sessionRequestInfo.getModuleNamesList().isEmpty()
        || !sessionRequestInfo.getGivenMatchedNonTfModulesList().isEmpty();
  }

  /**
   * Creates non-tradefed jobs based on the {@code SessionRequestInfo}.
   *
   * @return a list of added non-tradefed jobInfos.
   */
  public ImmutableList<JobInfo> createXtsNonTradefedJobs(
      SessionRequestInfo sessionRequestInfo,
      @Nullable SubPlan subPlan,
      Map<XtsPropertyName, String> extraJobProperties)
      throws MobileHarnessException, InterruptedException {
    ImmutableSet<String> givenMatchedNonTfModules =
        ImmutableSet.copyOf(sessionRequestInfo.getGivenMatchedNonTfModulesList());
    ImmutableList.Builder<JobInfo> jobInfos = ImmutableList.builder();

    ImmutableSet<String> availableDeviceSerials;
    if (sessionRequestInfo.getIsAtsServerRequest()
        && !sessionRequestInfo.getDeviceSerialsList().isEmpty()) {
      availableDeviceSerials = ImmutableSet.copyOf(sessionRequestInfo.getDeviceSerialsList());
    } else {
      availableDeviceSerials =
          localDeviceUtil.getLocalAvailableDevices(sessionRequestInfo).stream()
              .map(DeviceDetails::id)
              .collect(toImmutableSet());
    }
    final String deviceSerialsDimensionValue =
        availableDeviceSerials.isEmpty()
            ? null
            : String.format(
                "%s(%s)", Value.PREFIX_REGEX, Joiner.on('|').join(availableDeviceSerials));

    ImmutableMap<String, String> moduleNameToConfigFilePathMap =
        sessionRequestInfo.getV2ConfigsMapMap().entrySet().stream()
            .collect(toImmutableMap(e -> e.getValue().getMetadata().getXtsModule(), Entry::getKey));

    String testPlan =
        (SessionHandlerHelper.isRunRetry(sessionRequestInfo.getTestPlan()) && subPlan != null)
            ? subPlan.getPreviousSessionXtsTestPlan()
            : sessionRequestInfo.getTestPlan();
    TestPlanFilter testPlanFilter =
        getTestPlanFilter(
            Path.of(sessionRequestInfo.getXtsRootDir()), sessionRequestInfo, testPlan);

    if (!testPlanFilter.tests().contains(COMPATIBILITY_TEST_SUITE_CLASS_NAME)) {
      logger
          .atInfo()
          .with(IMPORTANCE, IMPORTANT)
          .log(
              "The test plan %s is not for compatibility test suite. Skip creating non-tradefed"
                  + " jobs. Plan includes tests: %s.",
              testPlan, testPlanFilter.tests());
      return ImmutableList.of();
    }

    ImmutableList<SuiteTestFilter> includeFilters;
    if (subPlan == null) {
      includeFilters =
          sessionRequestInfo.getStrictIncludeFiltersList().isEmpty()
              ? Stream.concat(
                      sessionRequestInfo.getIncludeFiltersList().stream(),
                      testPlanFilter.includeFilters().stream())
                  .map(SuiteTestFilter::create)
                  .collect(toImmutableList())
              : sessionRequestInfo.getStrictIncludeFiltersList().stream()
                  .map(SuiteTestFilter::create)
                  .collect(toImmutableList());
    } else {
      includeFilters =
          subPlan.getNonTfIncludeFiltersMultimap().entries().stream()
              .map(e ->
                  SuiteTestFilter.create(
                      e.getKey()
                          + (e.getValue().equals(SubPlan.ALL_TESTS_IN_MODULE)
                              ? ""
                              : " " + e.getValue())))
              .collect(toImmutableList());
      logger.atInfo().log("Include filters for Non-TF retry/subplan run: %s", includeFilters);
    }

    ImmutableList<SuiteTestFilter> excludeFilters =
        sessionRequestInfo.getStrictIncludeFiltersList().isEmpty()
            ? Stream.concat(
                    sessionRequestInfo.getExcludeFiltersList().stream(),
                    testPlanFilter.excludeFilters().stream())
                .map(SuiteTestFilter::create)
                .collect(toImmutableList())
            : ImmutableList.of();
    if (subPlan != null) {
      ImmutableList<SuiteTestFilter> subplanExcludeFilters =
          subPlan.getNonTfExcludeFiltersMultimap().entries().stream()
              .map(e ->
                  e.getKey()
                      + (e.getValue().equals(SubPlan.ALL_TESTS_IN_MODULE)
                          ? ""
                          : " " + e.getValue()))
              .map(SuiteTestFilter::create)
              .collect(toImmutableList());
      excludeFilters =
          Stream.concat(excludeFilters.stream(), subplanExcludeFilters.stream())
              .collect(toImmutableList());
    }
    logger.atInfo().log("Exclude filters for Non-TF run: %s", excludeFilters);

    ImmutableMultimap<String, String> moduleMetadataIncludeFilters =
        getModuleMetadataIncludeFilters(sessionRequestInfo, testPlanFilter);
    ImmutableMultimap<String, String> moduleMetadataExcludeFilters =
        getModuleMetadataExcludeFilters(sessionRequestInfo, testPlanFilter);

    Duration jobTimeout =
        (sessionRequestInfo.getJobTimeout().getSeconds() == 0
                && sessionRequestInfo.getJobTimeout().getNanos() == 0)
            ? DEFAULT_NON_TRADEFED_JOB_TIMEOUT
            : Duration.ofSeconds(
                sessionRequestInfo.getJobTimeout().getSeconds(),
                sessionRequestInfo.getJobTimeout().getNanos());
    Duration testTimeout = calculateTestTimeout(jobTimeout);
    Duration startTimeout =
        (sessionRequestInfo.getStartTimeout().getSeconds() == 0
                && sessionRequestInfo.getStartTimeout().getNanos() == 0)
            ? DEFAULT_NON_TRADEFED_START_TIMEOUT
            : Duration.ofSeconds(
                sessionRequestInfo.getStartTimeout().getSeconds(),
                sessionRequestInfo.getStartTimeout().getNanos());

    Path xtsRootDir = Path.of(sessionRequestInfo.getXtsRootDir());
    String xtsType = sessionRequestInfo.getXtsType();
    // Reads DeviceConfigurations text proto.
    Path xtsDeviceConfigFile = getXtsDeviceConfigFilePath(xtsRootDir, xtsType);
    DeviceConfigurations xtsDeviceConfig = readXtsDeviceConfigFile(xtsDeviceConfigFile);
    ImmutableMap<String, ModuleDeviceConfiguration> moduleDeviceConfigurations =
        groupXtsDeviceConfig(xtsDeviceConfig);
    ImmutableListMultimap.Builder<String, ModuleArg> moduleArgMapBuilder =
        ImmutableListMultimap.builder();
    for (String moduleArgStr : sessionRequestInfo.getModuleArgsList()) {
      ModuleArg moduleArg = ModuleArg.create(moduleArgStr);
      moduleArgMapBuilder.put(moduleArg.moduleName(), moduleArg);
    }
    ImmutableListMultimap<String, ModuleArg> moduleArgMap = moduleArgMapBuilder.build();
    ImmutableSet<String> simpleExcludeRunners =
        sessionRequestInfo.getExcludeRunnersList().stream()
            .map(ConfigurationUtil::getSimpleClassName)
            .collect(toImmutableSet());

    for (Entry<String, Configuration> entry :
        sessionRequestInfo.getExpandedModulesMap().entrySet().stream()
            .filter(e -> e.getValue().getMetadata().getIsConfigV2())
            .collect(toImmutableList())) {
      String originalModuleName = entry.getValue().getMetadata().getXtsModule();
      String expandedModuleName = entry.getKey();

      String runner = entry.getValue().getTest().getClazz();
      // Skip the module if the runner is excluded
      if (simpleExcludeRunners.contains(ConfigurationUtil.getSimpleClassName(runner))) {
        logger.atInfo().log(
            "Skipping module %s because the runner %s is excluded", expandedModuleName, runner);
        continue;
      }

      // If it has a subplan(either from the retry command or the subplan command), do a early check
      // for whether the module should be run
      if (subPlan != null
          && !subPlan.getNonTfIncludeFiltersMultimap().containsKey(expandedModuleName)) {
        continue;
      }
      if (givenMatchedNonTfModules.isEmpty()
          || givenMatchedNonTfModules.contains(originalModuleName)) {
        // Gets module abi
        String moduleAbi = getModuleAbi(expandedModuleName).orElse(null);
        // Gets module parameter
        String moduleParameter = getModuleParameter(expandedModuleName).orElse(null);

        // Filters the module by metadata include-filter and exclude-filter.
        ImmutableListMultimap<String, String> moduleMetadata = getModuleMetadata(entry.getValue());
        if (!filterModuleByConfigMetadata(
            moduleMetadata, moduleMetadataIncludeFilters, moduleMetadataExcludeFilters)) {
          continue;
        }

        // Handles exclude-filter.
        Map<String, Collection<String>> excludeTestCaseMap = new HashMap<>();
        if (excludeFilters.stream()
            .filter(excludeFilter ->
                excludeFilter.matchModule(originalModuleName, moduleAbi, moduleParameter))
            .anyMatch(excludeFilter -> {
              if (excludeFilter.testName().isPresent()) {
                parseExcludeTestNames(excludeFilter.testName().get(), excludeTestCaseMap);
                return false;
              }
              return true;
            })) {
          // Excludes the whole module.
          continue;
        }

        // Handles include-filter.
        Map<String, Collection<String>> includeTestCaseMap = new HashMap<>();
        if (sessionRequestInfo.hasTestName()) {
          parseIncludeTestNames(sessionRequestInfo.getTestName(), includeTestCaseMap);
        } else if (!includeFilters.isEmpty()) {
          boolean matched = false;
          for (SuiteTestFilter filter : includeFilters) {
            if (filter.matchModule(originalModuleName, moduleAbi, moduleParameter)) {
              matched = true;
              if (filter.testName().isPresent()) {
                parseIncludeTestNames(filter.testName().get(), includeTestCaseMap);
              }
            }
          }
          if (!matched) {
            continue;
          }
        }

        ImmutableList.Builder<String> matchedTestCases = ImmutableList.builder();
        if (entry.getValue().getOptionsList().stream()
            .anyMatch(option -> option.getName().equals("test_path"))) {
          // TODO: remove once exclude filter is supported.
          if (!excludeTestCaseMap.isEmpty()) {
            logger.atWarning().log(
                "Ignore exclude filter as it is not supported for modules with \"test_path\""
                    + " option.");
          }
          for (Entry<String, Collection<String>> testCaseEntry : includeTestCaseMap.entrySet()) {
            if (testCaseEntry.getValue().isEmpty()) {
              matchedTestCases.add(testCaseEntry.getKey());
            } else {
              matchedTestCases.addAll(testCaseEntry.getValue());
            }
          }
        } else if (!includeTestCaseMap.isEmpty() || !excludeTestCaseMap.isEmpty()) {
          try {
            ImmutableSetMultimap<String, String> allTestCases =
                moblyTestLoader.getTestNamesInModule(
                    Path.of(requireNonNull(moduleNameToConfigFilePathMap.get(originalModuleName))),
                    entry.getValue());
            if (includeTestCaseMap.isEmpty()) {
              includeTestCaseMap = allTestCases.asMap();
            }
            for (Entry<String, Collection<String>> testCaseEntry : includeTestCaseMap.entrySet()) {
              String testClass = testCaseEntry.getKey();
              if (!allTestCases.containsKey(testClass)) {
                logger
                    .atWarning()
                    .with(IMPORTANCE, IMPORTANT)
                    .log("Test class %s not found in module %s", testClass, originalModuleName);
                continue;
              }
              Collection<String> includeTestCases =
                  testCaseEntry.getValue().isEmpty()
                      ? allTestCases.get(testClass)
                      : testCaseEntry.getValue();
              if (excludeTestCaseMap.containsKey(testClass)) {
                Collection<String> excludeTestCases = excludeTestCaseMap.get(testClass);
                // Exclude all test cases in the test class
                if (excludeTestCases.isEmpty()) {
                  continue;
                }
                matchedTestCases.addAll(
                    includeTestCases.stream()
                        .filter(testName -> !excludeTestCases.contains(testName))
                        .collect(toImmutableList()));
              } else {
                matchedTestCases.addAll(includeTestCases);
              }
            }
            if (matchedTestCases.build().isEmpty()) {
              logger
                  .atWarning()
                  .with(IMPORTANCE, IMPORTANT)
                  .log(
                      "No test cases left after filtering.\nIncludes: %s.\nExcludes: %s\n"
                          + "No job created for this module: %s.",
                      includeTestCaseMap, excludeTestCaseMap, expandedModuleName);
              continue;
            }
          } catch (MobileHarnessException e) {
            logger
                .atWarning()
                .with(IMPORTANCE, IMPORTANT)
                .withCause(e)
                .log(
                    "Failed to get all test names from module %s. Will run all test cases in the"
                        + " module",
                    originalModuleName);
          }
        }

        JobInfo jobInfo =
            createXtsNonTradefedJob(
                xtsRootDir,
                xtsType,
                sessionRequestInfo.getTestPlan(),
                subPlan == null ? null : subPlan.getPreviousSessionXtsTestPlan(),
                Path.of(requireNonNull(moduleNameToConfigFilePathMap.get(originalModuleName))),
                entry.getValue(),
                moduleDeviceConfigurations.getOrDefault(
                    originalModuleName, /* defaultValue= */ null),
                originalModuleName,
                expandedModuleName,
                moduleAbi,
                moduleParameter,
                moduleArgMap,
                matchedTestCases.build(),
                jobTimeout,
                testTimeout,
                startTimeout,
                shouldSkipDeviceInfo(sessionRequestInfo, subPlan),
                ImmutableMap.copyOf(sessionRequestInfo.getXtsSuiteInfoMap()),
                sessionRequestInfo.getIsAtsServerRequest(),
                sessionRequestInfo.hasBusinessLogicUrl()
                    ? Optional.of(sessionRequestInfo.getBusinessLogicUrl())
                    : Optional.empty(),
                sessionRequestInfo.getIgnoreBusinessLogicFailure());

        if (sessionRequestInfo.getEnableTokenSharding()) {
          getSimCardTypeDimensionValue(moduleMetadata)
              .ifPresent(simCardTypeDimensionValue ->
                  jobInfo
                      .subDeviceSpecs()
                      .getAllSubDevices()
                      .forEach(subDeviceSpec ->
                          subDeviceSpec
                              .deviceRequirement()
                              .dimensions()
                              .add(Name.SIM_CARD_TYPE, simCardTypeDimensionValue)));
        }

        if (deviceSerialsDimensionValue != null) {
          jobInfo
              .subDeviceSpecs()
              .getAllSubDevices()
              .forEach(subDeviceSpec ->
                  subDeviceSpec
                      .deviceRequirement()
                      .dimensions()
                      .add(Name.ID, deviceSerialsDimensionValue));
        }
        addSessionClientIdToJobInfo(jobInfo, sessionRequestInfo);
        extraJobProperties.forEach((key, value) -> jobInfo.properties().add(key, value));
        if (sessionRequestInfo.hasIsMoblyResultstoreUploadEnabled()
            ? sessionRequestInfo.getIsMoblyResultstoreUploadEnabled()
            : false) {
          jobInfo.properties().add(XtsConstants.IS_MOBLY_RESULTSTORE_UPLOAD_ENABLED, "true");
        }
        printCreatedJobInfo(jobInfo, /* isTf= */ false);
        jobInfos.add(jobInfo);
      }
    }

    return jobInfos.build();
  }

  /**
   * Applies the metadata filter to see if the module should run.
   *
   * @param includeFilters the metadata include filter
   * @param excludeFilters the metadata exclude filter
   * @return True if the module should run, false otherwise.
   */
  @VisibleForTesting
  static boolean filterModuleByConfigMetadata(
      ImmutableListMultimap<String, String> moduleMetadata,
      ImmutableMultimap<String, String> includeFilters,
      ImmutableMultimap<String, String> excludeFilters) {
    if (!includeFilters.isEmpty()
        && !includeFilters.entries().stream()
            .allMatch(filter -> moduleMetadata.containsEntry(filter.getKey(), filter.getValue()))) {
      return false;
    }
    if (!excludeFilters.isEmpty()
        && excludeFilters.entries().stream()
            .anyMatch(filter -> moduleMetadata.containsEntry(filter.getKey(), filter.getValue()))) {
      return false;
    }
    return true;
  }

  /**
   * Gets the sim card type dimension value from the module's configuration descriptor metadata.
   *
   * @param moduleMetadata the module metadata
   * @return the sim card type dimension value, or empty if not found
   */
  @VisibleForTesting
  static Optional<String> getSimCardTypeDimensionValue(
      ImmutableListMultimap<String, String> moduleMetadata) {
    return moduleMetadata.get("token").stream()
        .filter(
            tokenValue -> getIfPresent(Dimension.SimCardTypeValue.class, tokenValue).isPresent())
        .findFirst();
  }

  private DeviceConfigurations readXtsDeviceConfigFile(Path xtsDeviceConfigFile)
      throws MobileHarnessException {
    if (!localFileUtil.isFileExist(xtsDeviceConfigFile)) {
      logger.atWarning()
          // TODO: Enables with(IMPORTANCE, IMPORTANT) after the feature is ready
          .log("Device config file [%s] not found", xtsDeviceConfigFile);
      return DeviceConfigurations.getDefaultInstance();
    }
    try {
      String fileContent = localFileUtil.readFile(xtsDeviceConfigFile);
      return ProtoTextFormat.parse(fileContent, DeviceConfigurations.class);
    } catch (MobileHarnessException | ParseException e) {
      throw MobileHarnessExceptionFactory.createUserFacingException(
          InfraErrorId.XTS_DEVICE_CONFIG_FILE_PARSE_ERROR,
          String.format("Failed to read device config file [%s]", xtsDeviceConfigFile),
          e);
    }
  }

  /** Key is original module name. Value is configured but unvalidated module device config. */
  private static ImmutableMap<String, ModuleDeviceConfiguration> groupXtsDeviceConfig(
      DeviceConfigurations xtsDeviceConfig) throws MobileHarnessException {
    ImmutableMap.Builder<String, ModuleDeviceConfiguration> result = ImmutableMap.builder();
    for (ModuleDeviceConfiguration moduleDeviceConfiguration : xtsDeviceConfig.getModuleList()) {
      result.put(moduleDeviceConfiguration.getName(), moduleDeviceConfiguration);
    }
    try {
      return result.buildOrThrow();
    } catch (IllegalArgumentException e) {
      throw MobileHarnessExceptionFactory.createUserFacingException(
          InfraErrorId.XTS_DEVICE_CONFIG_FILE_VALIDATE_ERROR, "Invalid device config", e);
    }
  }

  private static Path getXtsDeviceConfigFilePath(Path xtsRootDir, String xtsType) {
    // TODO: Support specifying path from ATS console.
    return XtsDirUtil.getXtsToolsDir(xtsRootDir, xtsType)
        .resolve("device_configurations.textproto");
  }

  private void parseIncludeTestNames(String testName, Map<String, Collection<String>> filterMap) {
    parseTestName(testName, filterMap, /* isExcluded= */ false);
  }

  private void parseExcludeTestNames(String testName, Map<String, Collection<String>> filterMap) {
    parseTestName(testName, filterMap, /* isExcluded= */ true);
  }

  /**
   * Parses the test name and adds it to the filter map.
   *
   * <p>The key of the filter map is the test class name. The value is a collection of specific test
   * case names in the format "TestClassName.TestCaseName". An empty collection indicates that the
   * entire test class is included or excluded.
   *
   * <p>For include filter, includes specified test cases if test class and test case are both
   * specified. For exclude filter, excludes the whole test class if test class and test case are
   * both specified.
   *
   * <p>TestName is set with pattern "TestClassName#TestCaseName" while Mobly needs the pattern
   * "TestClassName.TestCaseName".
   */
  private void parseTestName(
      String testName, Map<String, Collection<String>> filterMap, boolean isExcluded) {
    List<String> list =
        Splitter.on('#').limit(2).trimResults().omitEmptyStrings().splitToList(testName);
    String testClass = list.get(0);
    if (list.size() == 1) {
      if (isExcluded) {
        filterMap.put(testClass, new HashSet<>());
      } else {
        filterMap.putIfAbsent(testClass, new HashSet<>());
      }
    } else if (list.size() == 2) {
      if (isExcluded && filterMap.containsKey(testClass) && filterMap.get(testClass).isEmpty()) {
        return;
      }
      filterMap
          .computeIfAbsent(testClass, unused -> new HashSet<>())
          .add(Joiner.on('.').join(list));
    }
  }

  private JobInfo createXtsNonTradefedJob(
      Path xtsRootDir,
      String xtsType,
      String testPlan,
      @Nullable String previousSessionTestPlan,
      Path moduleConfigPath,
      Configuration moduleConfig,
      @Nullable ModuleDeviceConfiguration moduleDeviceConfig,
      String originalModuleName,
      String expandedModuleName,
      @Nullable String moduleAbi,
      @Nullable String moduleParameter,
      ImmutableMultimap<String, ModuleArg> moduleArgMap,
      ImmutableList<String> matchedTestCases,
      Duration jobTimeout,
      Duration testTimeout,
      Duration startTimeout,
      boolean skipDeviceInfo,
      ImmutableMap<String, String> xtsSuiteInfo,
      boolean isAtsServerRequest,
      Optional<String> businessLogicUrl,
      boolean ignoreBusinessLogicFailure)
      throws MobileHarnessException, InterruptedException {
    JobInfo jobInfo =
        createBaseXtsNonTradefedJob(
            moduleConfig, expandedModuleName, jobTimeout, testTimeout, startTimeout);

    Path moduleDir = moduleConfigPath.getParent();
    ImmutableList<File> fileDepDirs =
        ImmutableList.of(
            moduleDir.toFile(), XtsDirUtil.getXtsTestCasesDir(xtsRootDir, xtsType).toFile());

    moduleConfigurationHelper.updateJobInfo(jobInfo, moduleConfig, moduleDeviceConfig, fileDepDirs);

    // Add job params and files from module args. Support module name with abi and parameter.
    Map<String, String> params = new HashMap<>();
    ListMultimap<String, String> files = ArrayListMultimap.create();
    getModuleArgs(originalModuleName, moduleArgMap, params, files);
    if (!isNullOrEmpty(moduleParameter)) {
      getModuleArgs(
          String.format("%s[%s]", originalModuleName, moduleParameter),
          moduleArgMap,
          params,
          files);
    }
    if (!isNullOrEmpty(moduleAbi)) {
      getModuleArgs(
          String.format("%s %s", moduleAbi, originalModuleName), moduleArgMap, params, files);
    }
    if (!isNullOrEmpty(moduleAbi) && !isNullOrEmpty(moduleParameter)) {
      getModuleArgs(expandedModuleName, moduleArgMap, params, files);
    }
    jobInfo.params().addAll(params);
    for (Map.Entry<String, String> entry : params.entrySet()) {
      jobInfo
          .params()
          .add(MoblyTestSpec.CLI_ARG_OVERRIDE_KEY_PREFIX + entry.getKey(), entry.getValue());
    }
    for (Entry<String, Collection<String>> file : files.asMap().entrySet()) {
      jobInfo.inputFiles().replaceAll(file.getKey(), file.getValue());
    }

    jobInfo.properties().add(Job.IS_XTS_NON_TF_JOB, "true");
    jobInfo
        .properties()
        .add(SessionHandlerHelper.XTS_MODULE_NAME_PROP, moduleConfig.getMetadata().getXtsModule());
    if (moduleAbi != null) {
      jobInfo.properties().add(SessionHandlerHelper.XTS_MODULE_ABI_PROP, moduleAbi);
    }
    if (moduleParameter != null) {
      jobInfo.properties().add(SessionHandlerHelper.XTS_MODULE_PARAMETER_PROP, moduleParameter);
    }
    jobInfo.properties().add(Job.SKIP_COLLECTING_DEVICE_INFO, Boolean.toString(skipDeviceInfo));
    if (!matchedTestCases.isEmpty()) {
      jobInfo.params().add(MoblyTestSpec.TEST_SELECTOR_KEY, Joiner.on(" ").join(matchedTestCases));
    }
    if (businessLogicUrl.isPresent()) {
      jobInfo.params().add("business_logic_url", businessLogicUrl.get());
    }
    if (ignoreBusinessLogicFailure) {
      jobInfo.params().add("ignore_business_logic_failure", "true");
    }
    if (!isAtsServerRequest
        && jobInfo.params().getOptional(MoblyAospTestSpec.PARAM_VENV_PATH).isEmpty()) {
      // Use the venv in the module directory if it's not specified by users. The venv will be
      // created by the test driver if it doesn't exist.
      jobInfo.params().add(MoblyAospTestSpec.PARAM_VENV_PATH, moduleDir.resolve("venv").toString());
    }
    jobInfo
        .params()
        .add(NonTradefedReportGeneratorConstants.PARAM_RUN_CERTIFICATION_TEST_SUITE, "true");
    jobInfo
        .params()
        .add(
            NonTradefedReportGeneratorConstants.PARAM_XTS_SUITE_INFO,
            generateXtsSuiteInfoMap(
                xtsRootDir.toAbsolutePath().toString(),
                xtsType,
                previousSessionTestPlan != null ? previousSessionTestPlan : testPlan,
                SessionHandlerHelper.isRunRetry(testPlan),
                xtsSuiteInfo));

    // TODO: Add multi hosts mode support.
    jobInfo
        .params()
        .add("xts_test_dir", XtsDirUtil.getXtsTestCasesDir(xtsRootDir, xtsType).toString());
    injectCommonParams(jobInfo);
    return jobInfo;
  }

  /** Injects common params to the job info for both tradefed and non-tradefed jobs. */
  private void injectCommonParams(JobInfo jobInfo) {
    // Skip to clear gservice flag overrides.
    jobInfo.params().add(AndroidRealDeviceConstants.PARAM_CLEAR_GSERVICES_OVERRIDES, "false");
    // Skip to check installed gms core version.
    jobInfo.params().add(InstallApkStepConstants.PARAM_CHECK_INSTALLED_GMS_CORE_VERSION, "false");
  }

  private String generateXtsSuiteInfoMap(
      String xtsRootDir,
      String xtsType,
      String testPlan,
      boolean isRunRetry,
      ImmutableMap<String, String> xtsSuiteInfoFromClient) {
    Map<String, String> xtsSuiteInfoMap = new HashMap<>();
    if (xtsSuiteInfoFromClient.isEmpty()) {
      logger.atInfo().log("No xTS suite info from client, regenerating xTS suite info.");
      xtsSuiteInfoMap =
          certificationSuiteInfoFactory.generateSuiteInfoMap(xtsRootDir, xtsType, testPlan);
    } else {
      xtsSuiteInfoMap.putAll(xtsSuiteInfoFromClient);
      if (isRunRetry) {
        // Overwrite the suite plan and suite variant if it's run retry
        xtsSuiteInfoMap.put(SuiteCommon.SUITE_PLAN, testPlan);
        xtsSuiteInfoMap.put(
            SuiteCommon.SUITE_VARIANT,
            certificationSuiteInfoFactory.getSuiteVariant(
                testPlan, xtsSuiteInfoFromClient.getOrDefault(SuiteCommon.SUITE_NAME, "")));
      }
    }
    return Joiner.on(",").withKeyValueSeparator("=").join(xtsSuiteInfoMap);
  }

  private JobInfo createBaseXtsNonTradefedJob(
      Configuration moduleConfig,
      String expandedModuleName,
      Duration jobTimeout,
      Duration testTimeout,
      Duration startTimeout)
      throws MobileHarnessException, InterruptedException {
    List<Device> moduleDevices = moduleConfig.getDevicesList();
    if (moduleDevices.isEmpty()) {
      throw MobileHarnessExceptionFactory.createUserFacingException(
          InfraErrorId.XTS_NO_DEVICE_SPEC_DEFINED,
          String.format(
              "Found no devices to create the job config for xts non-tradefed job with module"
                  + " '%s'.",
              expandedModuleName),
          /* cause= */ null);
    }

    List<SubDeviceSpec> subDeviceSpecList = new ArrayList<>();
    for (Device device : moduleDevices) {
      if (device.getName().isEmpty()) {
        throw MobileHarnessExceptionFactory.createUserFacingException(
            InfraErrorId.XTS_ILLEGAL_DEVICE_SPEC,
            String.format(
                "Device name is missing in a <device> in module '%s'", expandedModuleName),
            /* cause= */ null);
      } else {
        subDeviceSpecList.add(SubDeviceSpec.newBuilder().setType(device.getName()).build());
      }
    }

    String driverName = moduleConfig.getTest().getClazz();
    if (isNullOrEmpty(driverName)) {
      throw MobileHarnessExceptionFactory.createUserFacingException(
          InfraErrorId.XTS_MODULE_CONFIG_MISSING_DRIVER_NAME,
          String.format("Found no driver name in <test> in module '%s'.", expandedModuleName),
          /* cause= */ null);
    }
    String name = String.format("xts-mobly-aosp-job-%s", expandedModuleName.replace(' ', '_'));
    Path jobGenDir = createJobGenDir(name);
    Path jobTmpDir = createJobTmpDir(name);
    JobConfig jobConfig =
        JobConfig.newBuilder()
            .setName(name)
            .setExecMode("local")
            .setJobTimeoutSec(saturatedCast(jobTimeout.toSeconds()))
            .setTestTimeoutSec(saturatedCast(testTimeout.toSeconds()))
            .setStartTimeoutSec(startTimeout.toSeconds())
            .setPriority(Priority.HIGH)
            .setTestAttempts(1)
            .setTests(
                StringList.newBuilder()
                    .addContent(
                        String.format(
                            "xts-mobly-aosp-test-%s", expandedModuleName.replace(' ', '_'))))
            .setDevice(DeviceList.newBuilder().addAllSubDeviceSpec(subDeviceSpecList))
            .setDriver(Driver.newBuilder().setName(driverName))
            .setGenFileDir(jobGenDir.toString())
            .setAllocationExitStrategy(AllocationExitStrategy.FAIL_FAST_NO_MATCH)
            .build();
    logger.atInfo().log(
        "Non-tradefed job base config for module '%s': %s",
        expandedModuleName, shortDebugString(jobConfig));

    return JobInfoCreator.createJobInfo(
        jobConfig, ImmutableList.of(), jobGenDir.toString(), jobTmpDir.toString());
  }

  public String getHostIp(String deviceSerial) throws MobileHarnessException, InterruptedException {
    Optional<com.google.wireless.qa.mobileharness.shared.proto.query.DeviceQuery.DeviceInfo>
        queryDeviceInfo =
            atsMasterUtil.queryAndroidDevicesFromMaster().stream()
                .filter(deviceInfo -> deviceInfo.getId().equals(deviceSerial))
                .findFirst();
    if (queryDeviceInfo.isEmpty()) {
      logger.atWarning().log(
          "Cannot find device info from master for device serial: %s", deviceSerial);
      return "";
    }
    Optional<String> hostIp =
        queryDeviceInfo.get().getDimensionList().stream()
            .filter(dimension -> dimension.getName().equals(Ascii.toLowerCase(Name.HOST_IP.name())))
            .findFirst()
            .map(DeviceQuery.Dimension::getValue);
    if (hostIp.isEmpty() || hostIp.get().isEmpty()) {
      logger.atWarning().log("Cannot find host ip from master for device serial: %s", deviceSerial);
      return "";
    }
    return hostIp.get();
  }

  public Path createJobGenDir(String jobName) {
    return sessionGenDir.resolve(
        String.format("job_gen_%s_%s", encodeJobName(jobName), UUID.randomUUID()));
  }

  public Path createJobTmpDir(String jobName) {
    return sessionTempDir.resolve(
        String.format("job_tmp_%s_%s", encodeJobName(jobName), UUID.randomUUID()));
  }

  private static String encodeJobName(String jobName) {
    return URLEncoder.encode(jobName, UTF_8);
  }

  @VisibleForTesting
  TestSuiteHelper getTestSuiteHelper(
      String xtsRootDir, String xtsType, SessionRequestInfo sessionRequestInfo) {
    TestSuiteHelper testSuiteHelper = new TestSuiteHelper(xtsRootDir, xtsType);
    if (sessionRequestInfo.hasEnableModuleParameter()) {
      testSuiteHelper.setParameterizedModules(sessionRequestInfo.getEnableModuleParameter());
    }
    if (sessionRequestInfo.hasEnableModuleOptionalParameter()) {
      testSuiteHelper.setOptionalParameterizedModules(
          sessionRequestInfo.getEnableModuleOptionalParameter());
    }
    return testSuiteHelper;
  }

  private Optional<String> getModuleAbi(String expandedModuleName) {
    String abi = AbiUtil.parseAbi(expandedModuleName);
    return isNullOrEmpty(abi) ? Optional.empty() : Optional.of(abi);
  }

  private Optional<String> getModuleParameter(String expandedModuleName) {
    Matcher matcher = MODULE_PARAMETER_PATTERN.matcher(expandedModuleName);
    return matcher.find() ? Optional.of(matcher.group("moduleParam")) : Optional.empty();
  }

  private static ImmutableSet<String> matchModules(List<String> filters, Set<String> allModules)
      throws MobileHarnessException {
    ImmutableSet.Builder<String> modules = ImmutableSet.builder();
    for (String filter : filters) {
      matchModule(filter, allModules).ifPresent(modules::add);
    }
    return modules.build();
  }

  private static Optional<String> matchModule(String filter, Set<String> allModules)
      throws MobileHarnessException {
    // Do exact match first
    if (allModules.contains(filter)) {
      return Optional.of(filter);
    }

    Pattern pattern = Pattern.compile(filter);
    ImmutableList<String> modules =
        allModules.stream()
            .filter(module -> pattern.matcher(module).find())
            .collect(toImmutableList());
    if (modules.isEmpty()) {
      return Optional.empty();
    } else if (modules.size() == 1) {
      return Optional.of(modules.get(0));
    } else {
      throw new MobileHarnessException(
          InfraErrorId.ATSC_RUN_COMMAND_MULTIPLE_MODULES_FOUND_ERROR,
          String.format(
              "Multiple modules found matching %s:\n%s\nWhich one did you mean?\n",
              filter, String.join("\n", modules)));
    }
  }

  /** Gets all the non-tradefed modules from the config map. */
  public static ImmutableSet<String> getNonTfModules(
      ImmutableMap<String, Configuration> configsMap) {
    return configsMap.values().stream()
        .map(config -> config.getMetadata().getXtsModule())
        .collect(toImmutableSet());
  }

  private static void addSessionClientIdToJobInfo(
      JobInfo jobInfo, SessionRequestInfo sessionRequestInfo) {
    if (sessionRequestInfo.hasSessionClientId()) {
      jobInfo.params().add("olc_session_client_id", sessionRequestInfo.getSessionClientId());
    }
  }

  private static void printCreatedJobInfo(JobInfo jobInfo, boolean isTf) {
    logger.atInfo().log(
        "%s job info for %s:\n\"params\": %s\n\"subDeviceSpecs\": %s\n\"files\": %s",
        isTf ? "Tradefed" : "Non-tradefed",
        jobInfo.locator().getName(),
        jobInfo.params().getAll(),
        jobInfo.subDeviceSpecs(),
        jobInfo.inputFiles().getAll());
  }

  public static Duration calculateTestTimeout(Duration jobTimeout) {
    return jobTimeout.compareTo(JOB_TEST_TIMEOUT_DIFF.multipliedBy(2L)) < 0
        ? jobTimeout.dividedBy(2L)
        : jobTimeout.minus(JOB_TEST_TIMEOUT_DIFF);
  }

  private static boolean shouldSkipDeviceInfo(
      SessionRequestInfo sessionRequestInfo, @Nullable SubPlan subPlan) {
    return (sessionRequestInfo.hasSkipDeviceInfo() ? sessionRequestInfo.getSkipDeviceInfo() : false)
        || (SessionHandlerHelper.isRunRetry(sessionRequestInfo.getTestPlan())
            && subPlan != null
            && !subPlan.getPreviousSessionDeviceBuildFingerprint().orElse("").isEmpty());
  }

  private static void getModuleArgs(
      String moduleIdentifier,
      ImmutableMultimap<String, ModuleArg> moduleArgMap,
      Map<String, String> params,
      ListMultimap<String, String> files) {
    for (ModuleArg moduleArg : moduleArgMap.get(moduleIdentifier)) {
      if (moduleArg.isFile()) {
        files.put(moduleArg.argName(), moduleArg.argValue());
      } else {
        params.put(moduleArg.argName(), moduleArg.argValue());
      }
    }
  }

  @VisibleForTesting
  static boolean needTestHarnessPropertyFalse(SessionRequestInfo sessionRequestInfo) {
    return XTS_TYPE_THAT_NEED_TEST_HARNESS_PROPERTY_FALSE.stream()
        .anyMatch(toLowerCase(sessionRequestInfo.getXtsType())::startsWith);
  }
}
