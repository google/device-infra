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

package com.google.devtools.mobileharness.infra.ats.tradefed;

import static com.google.common.base.Preconditions.checkNotNull;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static com.google.devtools.mobileharness.shared.util.base.ProtoTextFormat.shortDebugString;
import static java.util.stream.Collectors.joining;

import com.google.common.annotations.VisibleForTesting;
import com.google.common.base.Joiner;
import com.google.common.base.Splitter;
import com.google.common.base.Strings;
import com.google.common.collect.ArrayListMultimap;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.ListMultimap;
import com.google.common.flogger.FluentLogger;
import com.google.devtools.mobileharness.api.model.error.AndroidErrorId;
import com.google.devtools.mobileharness.api.model.error.MobileHarnessException;
import com.google.devtools.mobileharness.infra.ats.common.proto.XtsCommonProto.DeviceInfo;
import com.google.devtools.mobileharness.platform.android.shared.emulator.AndroidJitEmulatorUtil;
import com.google.devtools.mobileharness.platform.android.xts.common.util.XtsChunkedTestCasesRestorer;
import com.google.devtools.mobileharness.platform.android.xts.common.util.XtsCommandUtil;
import com.google.devtools.mobileharness.platform.android.xts.common.util.XtsDirUtil;
import com.google.devtools.mobileharness.platform.android.xts.common.util.XtsPackageUnzipCache;
import com.google.devtools.mobileharness.platform.android.xts.config.proto.ConfigurationProto.Configuration;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsConstants;
import com.google.devtools.mobileharness.platform.android.xts.constant.XtsPropertyName.Job;
import com.google.devtools.mobileharness.platform.android.xts.suite.TestSuiteHelper;
import com.google.devtools.mobileharness.shared.util.error.MoreThrowables;
import com.google.devtools.mobileharness.shared.util.file.local.LocalFileUtil;
import com.google.devtools.mobileharness.shared.util.file.local.ResUtil;
import com.google.devtools.mobileharness.shared.util.flags.Flags;
import com.google.devtools.mobileharness.shared.util.path.PathUtil;
import com.google.devtools.mobileharness.shared.util.shell.ShellUtils;
import com.google.devtools.mobileharness.shared.util.shell.ShellUtils.TokenizationException;
import com.google.devtools.mobileharness.shared.util.system.SystemUtil;
import com.google.errorprone.annotations.CanIgnoreReturnValue;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.google.wireless.qa.mobileharness.shared.api.device.Device;
import com.google.wireless.qa.mobileharness.shared.api.spec.TradefedTestSpec;
import com.google.wireless.qa.mobileharness.shared.constant.Dimension;
import com.google.wireless.qa.mobileharness.shared.model.job.TestInfo;
import com.google.wireless.qa.mobileharness.shared.proto.spec.driver.TradefedTestDriverSpec;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** An implementation of {@link TradefedRunStrategy} for xTS runs. */
public final class XtsRunStrategy implements TradefedRunStrategy {

  private static final FluentLogger logger = FluentLogger.forEnclosingClass();

  private static final ImmutableSet<String> EXCLUDED_JAR_FILES =
      ImmutableSet.of(
          "ats_console_deploy.jar",
          "ats_olc_server_deploy.jar",
          "ats_olc_server_local_mode_deploy.jar");
  private static final ImmutableList<String> EXCLUDED_JAR_FILE_PATTERNS =
      ImmutableList.of("art-run-test.*", "art-gtest-jars.*");
  private static final ImmutableSet<String> DYNAMIC_JOB_TEST_DEPENDENCIES =
      ImmutableSet.of("CtsPreconditions", "CtsDeviceInfo", "ReportIntegrityInfo");

  // Shared host library dirs under testcases. Published MCTS test lists include them starting with
  // 2026-08, but they are not test modules, so XtsJobCreator strips them from the job property.
  private static final ImmutableSet<String> TEST_CASES_LIB_DIRS = ImmutableSet.of("lib", "lib64");

  // Will remove these cases from MCTS. Also keep testcases/lib and lib64 in the static xTS job
  // even if a downloaded MCTS test list includes them, as published lists do starting with
  // 2026-08.
  private static final ImmutableSet<String> STATIC_JOB_TEST_DEPENDENCIES =
      ImmutableSet.of(
          "cts-dalvik-host-test-runner",
          "net-tests-utils-host-common",
          "CtsBackupHostTestCases",
          "compatibility-host-provider-preconditions",
          "lib",
          "lib64");

  private static final String TF_PATH_KEY = "TF_PATH";
  private static final String TF_JVM_OPTIONS_KEY = "TF_JVM_OPTIONS";

  // The max zip file is around 20GB, disk write speed is 100MB/s, and normally no more than 10
  // tests are doing unzip operation at the same time, therefore each test can unzip at 10MB/s speed
  // on average, and each test takes on average 34 minutes to finish unzipping. Adding some buffer
  // so that most tests can finish within timeout limit.
  private static final Duration ANDROID_XTS_ZIP_UNCOMPRESS_TIMEOUT = Duration.ofHours(2L);

  private static final String STATIC_MCTS_LIST_FILE_PATH =
      "/devtools/mobileharness/infra/controller/test/util/xtsdownloader/configs/mcts_list.txt";

  private final LocalFileUtil localFileUtil;
  private final SystemUtil systemUtil;
  private final ResUtil resUtil;
  private final Clock clock;
  private final String xtsType;
  private final XtsCommandUtil xtsCommandUtil;
  private final XtsChunkedTestCasesRestorer xtsChunkedTestCasesRestorer;
  private final XtsPackageUnzipCache xtsPackageUnzipCache;
  private ImmutableSet<String> previousResultDirNames = ImmutableSet.of();
  private String cachedUnzippedPath = "";

  public XtsRunStrategy(
      LocalFileUtil localFileUtil,
      ResUtil resUtil,
      SystemUtil systemUtil,
      Clock clock,
      String xtsType,
      XtsCommandUtil xtsCommandUtil,
      XtsChunkedTestCasesRestorer xtsChunkedTestCasesRestorer) {
    this.localFileUtil = localFileUtil;
    this.systemUtil = systemUtil;
    this.resUtil = resUtil;
    this.clock = clock;
    this.xtsType = checkNotNull(xtsType, "xtsType cannot be null for XtsRunStrategy");
    this.xtsCommandUtil = xtsCommandUtil;
    this.xtsChunkedTestCasesRestorer = xtsChunkedTestCasesRestorer;
    this.xtsPackageUnzipCache =
        XtsPackageUnzipCache.forWorker(
            localFileUtil, xtsChunkedTestCasesRestorer, clock, ANDROID_XTS_ZIP_UNCOMPRESS_TIMEOUT);
  }

  private boolean isJarFileIncluded(
      String fileName, ImmutableList<Pattern> excludedJarFilePatterns) {
    return excludedJarFilePatterns.stream()
        .map(pattern -> pattern.matcher(fileName))
        .noneMatch(Matcher::matches);
  }

  @Override
  public String getConcatenatedJarPath(Path workDir, TradefedTestDriverSpec spec)
      throws MobileHarnessException {
    ImmutableList<Pattern> excludedJarFilePatterns =
        EXCLUDED_JAR_FILE_PATTERNS.stream().map(Pattern::compile).collect(toImmutableList());
    Set<String> leadingJarsSet = getLeadingJarsInClasspath(spec);

    ListMultimap<String, Path> foundLeadingJars = ArrayListMultimap.create();
    ImmutableList.Builder<Path> restOfJars = ImmutableList.builder();
    try {
      Path linkXtsToolsDir = XtsDirUtil.getXtsToolsDir(workDir, xtsType);
      Path linkXtsToolsDirRealPath = linkXtsToolsDir.toRealPath();
      Path linkXtsTestcasesDir = XtsDirUtil.getXtsTestCasesDir(workDir, xtsType);
      Path linkXtsTestcasesDirRealPath = linkXtsTestcasesDir.toRealPath();

      localFileUtil
          .listFilePaths(
              linkXtsToolsDirRealPath,
              /* recursively= */ false,
              path ->
                  path.getFileName().toString().endsWith(".jar")
                      && !EXCLUDED_JAR_FILES.contains(path.getFileName().toString()))
          .forEach(jar -> {
            Path newJarPath = replacePathPrefix(jar, linkXtsToolsDirRealPath, linkXtsToolsDir);
            if (leadingJarsSet.contains(jar.getFileName().toString())) {
              foundLeadingJars.put(jar.getFileName().toString(), newJarPath);
            } else {
              restOfJars.add(newJarPath);
            }
          });
      // In setUpWorkDir, it created symlinks for files and directories directly under the
      // "testcases" folder.
      // Currently we cannot list files within a symlinked sub-directory, so we handle sub-files and
      // sub-directories separately.
      localFileUtil
          .listFilesOrDirs(
              linkXtsTestcasesDirRealPath,
              fileOrDir ->
                  Files.isRegularFile(fileOrDir)
                      && fileOrDir.getFileName().toString().endsWith(".jar")
                      && isJarFileIncluded(
                          fileOrDir.getFileName().toString(), excludedJarFilePatterns))
          .forEach(jar -> {
            if (leadingJarsSet.contains(jar.getFileName().toString())) {
              foundLeadingJars.put(jar.getFileName().toString(), jar);
            } else {
              restOfJars.add(jar);
            }
          });

      List<Path> linkXtsTestcasesSubDirPaths = localFileUtil.listDirs(linkXtsTestcasesDirRealPath);
      for (Path linkXtsTestcasesSubDirPath : linkXtsTestcasesSubDirPaths) {
        Path linkXtsTestcasesSubDirRealPath = linkXtsTestcasesSubDirPath.toRealPath();
        localFileUtil
            .listFilePaths(
                linkXtsTestcasesSubDirRealPath,
                /* recursively= */ true,
                path ->
                    path.getFileName().toString().endsWith(".jar")
                        && isJarFileIncluded(
                            path.getFileName().toString(), excludedJarFilePatterns))
            .forEach(jar -> {
              Path newJarPath =
                  replacePathPrefix(
                      jar, linkXtsTestcasesSubDirRealPath.getParent(), linkXtsTestcasesDir);
              if (leadingJarsSet.contains(jar.getFileName().toString())) {
                foundLeadingJars.put(jar.getFileName().toString(), newJarPath);
              } else {
                restOfJars.add(newJarPath);
              }
            });
      }

      ImmutableList.Builder<Path> result = ImmutableList.builder();
      for (String leadingJar : leadingJarsSet) {
        result.addAll(foundLeadingJars.get(leadingJar));
      }
      result.addAll(restOfJars.build());

      return Joiner.on(':').join(result.build());
    } catch (IOException e) {
      throw new MobileHarnessException(
          AndroidErrorId.XTS_TRADEFED_LIST_JARS_ERROR,
          "Failed to list jars in tools and testcases directories.",
          e);
    }
  }

  private static Set<String> getLeadingJarsInClasspath(TradefedTestDriverSpec spec) {
    LinkedHashSet<String> leadingJarsSet = new LinkedHashSet<>();
    // Always put tradefed.jar at the beginning
    leadingJarsSet.add("tradefed.jar");
    if (!spec.getLeadingJarsInClasspathList().isEmpty()) {
      leadingJarsSet.addAll(spec.getLeadingJarsInClasspathList());
    }
    return leadingJarsSet;
  }

  private static Path replacePathPrefix(Path path, Path currentPrefix, Path newPrefix) {
    return Path.of(path.toString().replaceFirst(currentPrefix.toString(), newPrefix.toString()));
  }

  @VisibleForTesting
  Path getXtsRootDir(TradefedTestDriverSpec spec, TestInfo testInfo)
      throws MobileHarnessException, InterruptedException {
    if (spec.hasXtsRootDir()) {
      // The dir is prepared by the client (ATS console or OLCS in local mode), which has already
      // restored the test cases if the xTS package is chunked.
      return Path.of(spec.getXtsRootDir());
    } else if (spec.hasAndroidXtsZip()) {
      // Unzip android-xts zip file and return the xts root dir
      Path androidXtsZip = Path.of(spec.getAndroidXtsZip());
      String unzippedPath =
          PathUtil.join(
              testInfo.getTmpFileDir(), androidXtsZip.toString().replace('.', '_') + "_unzipped");
      String password =
          testInfo.jobInfo().properties().getOptional(Job.XTS_ZIP_FILE_PASSWORD).orElse(null);
      if (Flags.atsXtsUnzipCacheEnabled.getNonNull()) {
        long startTime = clock.instant().toEpochMilli();
        try {
          xtsPackageUnzipCache.acquire(
              testInfo.locator().getId(),
              androidXtsZip.toString(),
              unzippedPath,
              Strings.nullToEmpty(password),
              dir -> xtsType);
          cachedUnzippedPath = unzippedPath;
          return Path.of(unzippedPath);
        } catch (MobileHarnessException e) {
          if (e.getErrorId().equals(AndroidErrorId.XTS_RESTORE_CHUNKED_TEST_CASES_ERROR)) {
            throw e;
          }
          throw new MobileHarnessException(
              AndroidErrorId.XTS_TRADEFED_GET_XTS_ROOT_DIR_ERROR,
              "Failed to unzip " + androidXtsZip,
              e);
        } finally {
          logger.atInfo().log(
              "Acquiring cached unzipped xTS package %s took %d seconds",
              androidXtsZip,
              Duration.between(Instant.ofEpochMilli(startTime), clock.instant()).toSeconds());
        }
      }
      long startTime = clock.instant().toEpochMilli();
      try {
        localFileUtil.prepareDir(unzippedPath);
        localFileUtil.unzipFile(
            androidXtsZip.toString(), unzippedPath, ANDROID_XTS_ZIP_UNCOMPRESS_TIMEOUT, password);
      } catch (MobileHarnessException | InterruptedException e) {
        if (MoreThrowables.isInterruption(e)) {
          Thread.currentThread().interrupt();
        }
        throw new MobileHarnessException(
            AndroidErrorId.XTS_TRADEFED_GET_XTS_ROOT_DIR_ERROR,
            "Failed to unzip " + androidXtsZip,
            e);
      } finally {
        logger.atInfo().log(
            "Unzipping %s took %d seconds",
            androidXtsZip,
            Duration.between(Instant.ofEpochMilli(startTime), clock.instant()).toSeconds());
      }
      // The zip is the original package uploaded by the user, so if it is chunked the test cases
      // still need to be restored here, even if the client already restored its own copy. Left
      // outside the try block above so that the user facing restore error isn't masked as an
      // unzip failure.
      xtsChunkedTestCasesRestorer.restoreTestCases(unzippedPath, xtsType);
      return Path.of(unzippedPath);
    }
    throw new MobileHarnessException(
        AndroidErrorId.XTS_TRADEFED_GET_XTS_ROOT_DIR_ERROR,
        "Failed to get the xts root dir. Full spec: " + shortDebugString(spec));
  }

  @Override
  public ImmutableMap<String, String> getEnvironment(
      Path workDir, TradefedTestDriverSpec spec, Device device, String envPath)
      throws MobileHarnessException {
    Map<String, String> environmentToTradefedConsole = new HashMap<>();
    environmentToTradefedConsole.put("LD_LIBRARY_PATH", getConcatenatedLdLibraryPath(workDir));
    environmentToTradefedConsole.put("PATH", envPath);
    environmentToTradefedConsole.put("TF_WORK_DIR", workDir.toString());
    // Only virtual devices launched by Tradefed need the host config. Those launched through Cloud
    // Orchestration are regular adb devices to Tradefed, and the host config may reference classes
    // which don't exist in the xTS package.
    if (device.hasDimension(Dimension.Name.DEVICE_CLASS_NAME, "AndroidJitEmulator")
        && Flags.noopJitEmulator.getNonNull()) {
      environmentToTradefedConsole.put(
          "TF_GLOBAL_CONFIG", AndroidJitEmulatorUtil.getHostConfigPath());
    }
    if (!spec.getEnvVars().isEmpty()) {
      String envVarJson = spec.getEnvVars();
      Map<String, String> envVar =
          new Gson().fromJson(envVarJson, new TypeToken<Map<String, String>>() {}.getType());
      for (Map.Entry<String, String> entry : envVar.entrySet()) {
        if (entry.getKey().isEmpty() || entry.getValue().isEmpty()) {
          continue;
        }
        if (entry.getKey().equals(TF_PATH_KEY)) {
          // Override TF_PATH since the original TF_PATH may be unavailable due to symlink
          environmentToTradefedConsole.put(TF_PATH_KEY, getConcatenatedJarPath(workDir, spec));
        } else {
          String value = entry.getValue().replace("${TF_WORK_DIR}", workDir.toString());
          // This will override the existing entry if it exists.
          environmentToTradefedConsole.put(entry.getKey(), value);
        }
      }
    }

    return ImmutableMap.copyOf(environmentToTradefedConsole);
  }

  private String getConcatenatedLdLibraryPath(Path tmpXtsRootDir) {
    List<String> libPathSegments = new ArrayList<>();
    libPathSegments.add(XtsDirUtil.getXtsLibDir(tmpXtsRootDir, xtsType).toString());
    libPathSegments.add(XtsDirUtil.getXtsLib64Dir(tmpXtsRootDir, xtsType).toString());
    String existingLdLibraryPath = systemUtil.getEnv("LD_LIBRARY_PATH");
    if (existingLdLibraryPath != null) {
      libPathSegments.add(existingLdLibraryPath);
    }
    return Joiner.on(':').join(libPathSegments);
  }

  @Override
  public void setUpWorkDir(TradefedTestDriverSpec spec, Path workDir, TestInfo testInfo)
      throws MobileHarnessException, InterruptedException {
    Path sourceXtsRootDir = getXtsRootDir(spec, testInfo);
    Path dir = workDir.resolve(String.format("android-%s", xtsType));
    // We need to prepare /tradefed-root-dir/android-xts/testcases since we create symlink to all
    // the sub test case directories.
    localFileUtil.prepareDir(Path.of(dir.toString(), "testcases"));
    localFileUtil.grantFileOrDirFullAccess(workDir);

    Path sourceXtsBundledJdkDir = XtsDirUtil.getXtsJdkDir(sourceXtsRootDir, xtsType);
    Path sourceXtsBundledTestcasesDir = XtsDirUtil.getXtsTestCasesDir(sourceXtsRootDir, xtsType);
    Path sourceXtsBundledToolsDir = XtsDirUtil.getXtsToolsDir(sourceXtsRootDir, xtsType);
    Path sourceXtsBundledLibDir = XtsDirUtil.getXtsLibDir(sourceXtsRootDir, xtsType);
    Path sourceXtsBundledLib64Dir = XtsDirUtil.getXtsLib64Dir(sourceXtsRootDir, xtsType);

    Path linkJdkDir = XtsDirUtil.getXtsJdkDir(workDir, xtsType);
    Path linkTestcasesDir = XtsDirUtil.getXtsTestCasesDir(workDir, xtsType);
    Path linkToolsDir = XtsDirUtil.getXtsToolsDir(workDir, xtsType);
    Path linkLibDir = XtsDirUtil.getXtsLibDir(workDir, xtsType);
    Path linkLib64Dir = XtsDirUtil.getXtsLib64Dir(workDir, xtsType);

    boolean isDynamicMctsJob =
        testInfo
            .jobInfo()
            .properties()
            .getOptional(XtsConstants.XTS_JOB_NAME)
            .orElse("")
            .equals(XtsConstants.DYNAMIC_MCTS_JOB_NAME);
    String sessionId =
        isDynamicMctsJob
            ? testInfo
                .jobInfo()
                .properties()
                .getOptional(Job.SESSION_ID)
                .filter(id -> !id.isEmpty())
                .orElseThrow(() ->
                    new MobileHarnessException(
                        AndroidErrorId.XTS_DYNAMIC_DOWNLOADER_PROPERTY_NOT_FOUND,
                        String.format("Job property %s is not set or empty.", Job.SESSION_ID)))
            : null;

    if (Flags.xtsJdkDir.getNonNull().isEmpty()) {
      // Create symlinks for the downloaded JDK for dynamic download jobs when available, falling
      // back to the bundled JDK otherwise.
      if (isDynamicMctsJob) {
        Path downloadedJdkPath = XtsDirUtil.getXtsDynamicDownloadJdkDir(sessionId);
        if (localFileUtil.isDirExist(downloadedJdkPath)) {
          createSymlink(linkJdkDir, downloadedJdkPath);
          logger.atInfo().log("Use the downloaded JDK files from %s", downloadedJdkPath);
        } else {
          logger.atInfo().log(
              "Downloaded JDK dir %s does not exist, falling back to bundled JDK %s",
              downloadedJdkPath, sourceXtsBundledJdkDir);
          createSymlink(linkJdkDir, sourceXtsBundledJdkDir);
        }
      } else {
        createSymlink(linkJdkDir, sourceXtsBundledJdkDir);
      }
    } else {
      // Create symlinks for the JDK passed in via the flag by the user.
      logger.atInfo().log(
          "Use the JDK files from %s passed in via the flag --xts_jdk_dir",
          Flags.xtsJdkDir.getNonNull());
      Path jdkDir = Path.of(Flags.xtsJdkDir.getNonNull());
      localFileUtil.grantFileOrDirFullAccess(jdkDir);
      createSymlink(linkJdkDir, jdkDir);
    }

    // Create symlinks for the test cases.
    // For dynamic download jobs, create symlinks to the dynamic downloaded test cases.
    // For non dynamic download jobs, create symlinks to the original static test cases.
    if (isXtsDynamicDownloaderEnabled(testInfo)) {
      Set<String> xtsDynamicDownloadTestList = new HashSet<>();
      Set<String> missingTestList = new HashSet<>(DYNAMIC_JOB_TEST_DEPENDENCIES);
      // Prefer the downloaded MCTS modules propagated onto the job by XtsJobCreator so both the
      // static xTS job and the dynamic MCTS job split test cases with the same list used for
      // routing. Fall back to the test property (if MctsDynamicDownloadPlugin ran on this test) and
      // then the bundled static MCTS list.
      String testModulesProperty =
          testInfo
              .jobInfo()
              .properties()
              .get(XtsConstants.XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY);
      if (Strings.isNullOrEmpty(testModulesProperty)) {
        testModulesProperty =
            testInfo.properties().get(XtsConstants.XTS_DYNAMIC_DOWNLOAD_TEST_MODULES_PROPERTY_KEY);
      }
      if (!Strings.isNullOrEmpty(testModulesProperty)) {
        xtsDynamicDownloadTestList.addAll(
            Splitter.on(',').trimResults().omitEmptyStrings().splitToList(testModulesProperty));
      } else {
        xtsDynamicDownloadTestList.addAll(
            getStringSetFromResourceFile(getStaticMctsListFilePath()));
      }

      if (isDynamicMctsJob) {
        // Link the downloaded shared host libraries that downloaded MCTS host tests use (for
        // example, the UWB multi-device tests), and fall back to the bundled ones.
        xtsDynamicDownloadTestList.addAll(TEST_CASES_LIB_DIRS);
        // Integrates the dynamic downloaded test cases with the temp XTS workspace.
        Path dynamicDownloadTestcasesDir = XtsDirUtil.getXtsDynamicDownloadTestCasesDir(sessionId);
        missingTestList.addAll(
            createSymlinksForDynamicDownloadTestCases(
                linkTestcasesDir,
                dynamicDownloadTestcasesDir,
                /* isDynamicDownload= */ true,
                xtsDynamicDownloadTestList));
        // Also include the test dependencies for dynamic download test cases.
        logger.atInfo().log("Missing dynamic download test list: %s", missingTestList);
        createSymlinksForDynamicDownloadTestCases(
            linkTestcasesDir,
            sourceXtsBundledTestcasesDir,
            /* isDynamicDownload= */ true,
            missingTestList);
      }

      if (testInfo
          .jobInfo()
          .properties()
          .getOptional(XtsConstants.XTS_JOB_NAME)
          .orElse("")
          .equals(XtsConstants.STATIC_XTS_JOB_NAME)) {
        // Integrates the static test cases with the temp XTS workspace.
        createSymlinksForDynamicDownloadTestCases(
            linkTestcasesDir,
            sourceXtsBundledTestcasesDir,
            /* isDynamicDownload= */ false,
            xtsDynamicDownloadTestList);
      }
    } else {
      createSymlinksForTestCases(linkTestcasesDir, sourceXtsBundledTestcasesDir);
    }

    // Create symlinks for the tools and libs.
    createSymlink(linkToolsDir, sourceXtsBundledToolsDir);
    createSymlink(linkLibDir, sourceXtsBundledLibDir);
    createSymlink(linkLib64Dir, sourceXtsBundledLib64Dir);

    if (useTfRunRetry(spec, testInfo)) {
      // When using TF "run retry", TF looks for the corresponding previous result dir per given
      // session index. So it needs to link the previous session's result dir to the work dir so TF
      // can locate the prev result to complete the retry.
      Path resultsDirInTmpXtsWorkDir = XtsDirUtil.getXtsResultsDir(workDir, xtsType);

      String prevSessionResultDirName = "0";
      Path linkPrevSessionResultDir = resultsDirInTmpXtsWorkDir.resolve(prevSessionResultDirName);
      previousResultDirNames = ImmutableSet.of(prevSessionResultDirName);

      localFileUtil.prepareDir(resultsDirInTmpXtsWorkDir);
      // Link the result dir so TF can load prev results and merge files
      createSymlink(
          linkPrevSessionResultDir, Path.of(spec.getPrevSessionTestResultXml()).getParent());

      // Link subplan dir so TF can use the subplan for retry
      Path sourceXtsSubPlansDir = XtsDirUtil.getXtsSubPlansDir(sourceXtsRootDir, xtsType);
      if (localFileUtil.isDirExist(sourceXtsSubPlansDir)) {
        Path linkSubPlansDir = XtsDirUtil.getXtsSubPlansDir(workDir, xtsType);
        createSymlink(linkSubPlansDir, sourceXtsSubPlansDir);
      }
    }

    if (isRunWithSubPlan(spec)) {
      Path subplansDirInTmpXtsWorkDir = XtsDirUtil.getXtsSubPlansDir(workDir, xtsType);
      localFileUtil.prepareDir(subplansDirInTmpXtsWorkDir);
      localFileUtil.grantFileOrDirFullAccess(subplansDirInTmpXtsWorkDir);
      localFileUtil.copyFileOrDir(
          spec.getSubplanXml(), subplansDirInTmpXtsWorkDir.toAbsolutePath().toString());
      // Also copy the subplan xml file the test GenFileDir for debugging if needed
      localFileUtil.copyFileOrDir(spec.getSubplanXml(), testInfo.getGenFileDir());
    }
  }

  @CanIgnoreReturnValue
  private static Path createSymlink(Path link, Path target) throws MobileHarnessException {
    try {
      // if the link already existed, we have to remove it before creating
      Files.deleteIfExists(link);
      Files.createSymbolicLink(link, target);
    } catch (IOException ioe) {
      throw new MobileHarnessException(
          AndroidErrorId.XTS_TRADEFED_CREATE_SYMLINK_ERROR,
          String.format("Failed to create symbolic link [%s] to [%s]", link, target),
          ioe);
    } catch (UnsupportedOperationException uoe) {
      throw new MobileHarnessException(
          AndroidErrorId.XTS_TRADEFED_CREATE_SYMLINK_UNSUPPORTED_ERROR,
          String.format(
              "Failed to create symbolic link [%s] to [%s] - unsupported operation", link, target),
          uoe);
    }
    return link;
  }

  private void createSymlinksForTestCases(Path link, Path target) throws MobileHarnessException {
    try {
      localFileUtil.checkFileOrDir(target);
    } catch (MobileHarnessException e) {
      // File does not exist, no need to integrate.
      logger.atWarning().log("%s does not exist.", target);
      return;
    }

    // Create symlink to the immediate subfiles and subdirectories of the xts test cases
    List<String> subTestCases = localFileUtil.listFileOrDirPaths(target.toString());
    for (String subTestCase : subTestCases) {
      Path subTestCasePath = Path.of(subTestCase);
      Path tmpXtsTestcasePath = link.resolve(subTestCasePath.getFileName().toString());
      createSymlink(tmpXtsTestcasePath, subTestCasePath);
    }
    logger.atInfo().log(
        "Finished integrating the test cases [%s] with the temp XTS workspace [%s].", target, link);
  }

  @CanIgnoreReturnValue
  private Set<String> createSymlinksForDynamicDownloadTestCases(
      Path link, Path target, boolean isDynamicDownload, Set<String> dynamicDownloadTestList)
      throws MobileHarnessException {
    try {
      localFileUtil.checkFileOrDir(target);
    } catch (MobileHarnessException e) {
      // File does not exist, no need to integrate.
      logger.atWarning().log("%s does not exist.", target);
      return dynamicDownloadTestList;
    }

    // Create symlink to the immediate subfiles and subdirectories of the xts test cases.
    // For dynamic download jobs, only create symlinks for the test cases in the test list.
    // For non dynamic download jobs, create symlinks for the test cases not in the test list.
    List<String> subTestCases = localFileUtil.listFileOrDirPaths(target.toString());
    Set<String> foundTests = new HashSet<>();
    for (String subTestCase : subTestCases) {
      Path subTestCasePath = Path.of(subTestCase);
      String subTestCaseName = subTestCasePath.getFileName().toString();
      foundTests.add(subTestCaseName);
      boolean shouldCreateSymlink =
          isDynamicDownload
              ? dynamicDownloadTestList.contains(subTestCaseName)
              : !dynamicDownloadTestList.contains(subTestCaseName)
                  || STATIC_JOB_TEST_DEPENDENCIES.contains(subTestCaseName);

      if (shouldCreateSymlink) {
        Path tmpXtsTestcasePath = link.resolve(subTestCasePath.getFileName().toString());
        createSymlink(tmpXtsTestcasePath, subTestCasePath);
      }
    }

    logger.atInfo().log(
        "Finished integrating the test cases [%s] with the temp XTS workspace [%s].", target, link);

    // Return the test cases that are present in the test list but are missing in the dynamic
    // download folder.
    dynamicDownloadTestList.removeAll(foundTests);
    return dynamicDownloadTestList;
  }

  /** Returns {@code true} if xts dynamic downloader is enabled. */
  private static boolean isXtsDynamicDownloaderEnabled(TestInfo testInfo) {
    return testInfo
        .jobInfo()
        .properties()
        .getBoolean(XtsConstants.IS_XTS_DYNAMIC_DOWNLOAD_ENABLED)
        .orElse(false);
  }

  private ImmutableSet<String> getStringSetFromResourceFile(String filePath)
      throws MobileHarnessException {
    return localFileUtil.readLineListFromFile(filePath).stream()
        .map(String::trim)
        .filter(line -> !line.isEmpty())
        .collect(toImmutableSet());
  }

  private static boolean useTfRunRetry(TradefedTestDriverSpec spec, TestInfo testInfo) {
    return !spec.getXtsType().isEmpty()
        && spec.getXtsTestPlan().equals("retry")
        && !spec.getPrevSessionTestResultXml().isEmpty()
        && testInfo
            .jobInfo()
            .inputFiles()
            .isTagNotEmpty(TradefedTestSpec.TAG_PREV_SESSION_TEST_RECORD_PB_FILES);
  }

  /**
   * Checks if it's passed with a subplan xml file to run the tradefed.
   *
   * <p>There are two cases that a subplan xml file passed to this driver. #1 is "run retry" which
   * creates a subplan xml file and passes it to the driver and its test plan is "retry". #2 is
   * running with a given subplan name, which may create a modified subplan xml file and pass it to
   * the driver.
   */
  private static boolean isRunWithSubPlan(TradefedTestDriverSpec spec) {
    return !spec.getSubplanXml().isEmpty();
  }

  @Override
  public String getJavaPath(Path workDir) {
    return xtsCommandUtil.getJavaBinary(xtsType, workDir).toString();
  }

  @Override
  public String getMainClass() {
    return XtsCommandUtil.getConsoleClassName();
  }

  @Override
  public ImmutableList<String> getJvmDefines(Path workDir) {
    return ImmutableList.of(XtsCommandUtil.getXtsRootJavaProperty(xtsType, workDir));
  }

  /**
   * Returns extra JVM flags for xTS Tradefed runs, configured via the {@code TF_JVM_OPTIONS}
   * environment variable (from xts-tradefed script).
   */
  @Override
  public ImmutableList<String> getExtraJvmFlags(Path workDir) {
    ImmutableList.Builder<String> extraJvmFlags = ImmutableList.builder();
    String tfJvmOptions = systemUtil.getEnv(TF_JVM_OPTIONS_KEY);
    if (!Strings.isNullOrEmpty(tfJvmOptions)) {
      try {
        extraJvmFlags.addAll(ShellUtils.tokenize(tfJvmOptions));
      } catch (TokenizationException e) {
        logger.atWarning().withCause(e).log("Failed to parse TF_JVM_OPTIONS: %s", tfJvmOptions);
      }
    }
    return extraJvmFlags.build();
  }

  @Override
  public Predicate<Path> getCurrentSessionResultFilter() {
    return path ->
        !previousResultDirNames.contains(path.getFileName().toString())
            && !Objects.equals(path.getFileName().toString(), "latest");
  }

  private String getStaticMctsListFilePath() throws MobileHarnessException {
    return resUtil.getResourceFile(getClass(), STATIC_MCTS_LIST_FILE_PATH);
  }

  /**
   * Saves the filtered expanded module names (e.g. `arm64-v8a CtsBatteryHealthTestCases`) to the
   * test properties.
   *
   * <p>This is done so that the result processing logic later may use this list to genearte the
   * result files with correct module info when it's not available from tradefed generated result
   * files (due to errors encountered by the tf process etc.).
   */
  public void saveFilteredExpandedModuleNames(TestInfo testInfo, Path workDir, Device device)
      throws MobileHarnessException, InterruptedException {
    // Filtered by include/exclude filters, the given module names, and subplan.
    // Non-expanded, e.g. `CtsBatteryHealthTestCases`.
    List<String> filteredTradefedModules =
        Splitter.on(",")
            .omitEmptyStrings()
            .splitToList(
                testInfo
                    .jobInfo()
                    .properties()
                    .getOptional(Job.FILTERED_TRADEFED_MODULES)
                    .orElse(""));
    if (filteredTradefedModules.isEmpty()) {
      return;
    }

    TestSuiteHelper suiteHelper = new TestSuiteHelper(workDir.toString(), xtsType);
    // It's a map of expanded module names (e.g. `arm64-v8a CtsBatteryHealthTestCases`) to their
    // configurations. Note this includes both TradeFed and non-TradeFed (Mobly) modules.
    Map<String, Configuration> configs =
        suiteHelper.loadTests(
            DeviceInfo.newBuilder()
                .setDeviceId(device.getDeviceId())
                .setSupportedAbiList(
                    testInfo
                        .jobInfo()
                        .properties()
                        .getOptional(Job.DEVICE_SUPPORTED_ABI_LIST)
                        .orElse(""))
                .build());

    // List of expanded module names (e.g. `arm64-v8a CtsBatteryHealthTestCases`), separated by
    // comma.
    String filteredExpandedTradefedModules =
        configs.entrySet().stream()
            // Filter out non-TradeFed modules (config v2 is used by Mobly modules).
            .filter(entry -> !entry.getValue().getMetadata().getIsConfigV2())
            .filter(entry ->
                filteredTradefedModules.contains(entry.getValue().getMetadata().getXtsModule()))
            .map(Entry::getKey)
            .collect(joining(","));

    testInfo
        .properties()
        .add(
            XtsConstants.TRADEFED_FILTERED_EXPANDED_MODULES_FOR_TEST_PROPERTY_KEY,
            filteredExpandedTradefedModules);
  }

  @Override
  public Path getResultsDirInWorkDir(Path workDir) {
    return XtsDirUtil.getXtsResultsDir(workDir, xtsType);
  }

  @Override
  public Path getLogsDirInWorkDir(Path workDir) {
    return XtsDirUtil.getXtsLogsDir(workDir, xtsType);
  }

  @Override
  public Path getGenFileDir(TestInfo testInfo) throws MobileHarnessException {
    return Path.of(testInfo.getGenFileDir(), String.format("android-%s-gen-files", xtsType));
  }

  @Override
  public void cleanUp(TestInfo testInfo) {
    if (!Flags.atsXtsUnzipCacheEnabled.getNonNull() || cachedUnzippedPath.isEmpty()) {
      return;
    }
    try {
      xtsPackageUnzipCache.release(testInfo.locator().getId(), cachedUnzippedPath);
    } catch (MobileHarnessException e) {
      logger.atWarning().withCause(e).log(
          "Failed to release cached unzipped xTS package [%s] for test [%s]",
          cachedUnzippedPath, testInfo.locator().getId());
    } catch (InterruptedException e) {
      logger.atWarning().withCause(e).log(
          "Interrupted while releasing cached unzipped xTS package [%s] for test [%s]",
          cachedUnzippedPath, testInfo.locator().getId());
      Thread.currentThread().interrupt();
    }
  }
}
